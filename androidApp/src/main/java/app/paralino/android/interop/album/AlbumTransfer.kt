package app.paralino.android.interop.album

import app.paralino.android.utils.L10n

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 端到端加密接口，由上层注入（例如基于既有 parasodium 的会话密钥）。
 * 相册索引、缩略图、原图分片、单帧截屏结果都必须先经此加密再上通道；
 * 中继服务器与信令层只能看到密文。本模块不实现密码学，避免自创算法。
 */
interface InteropCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(cipherText: ByteArray): ByteArray
}

/**
 * 原图分片。data 为密文字节（已加密），[sha256Hex] 是对密文的校验，
 * 接收方先校验再解密，校验失败要求重传该分片。
 * 不用 data class，避免 ByteArray 的 equals/hashCode 误用。
 */
class AlbumChunk(
    val transferId: String,
    /** 分片序号，从 0 开始。 */
    val index: Int,
    /** 本分片在原文件中的字节偏移（明文偏移），用于断点续传定位。 */
    val offset: Long,
    val totalSize: Long,
    val sha256Hex: String,
    val data: ByteArray,
)

/**
 * 原图分片传输接口。通道可以是 WebRTC DataChannel，
 * 也可以是中继 /blob 的分片上传（见 INTEGRATION.md 对接表）。
 */
interface AlbumTransfer {
    /**
     * 发送一张原图。[resumeFromOffset] 为对方已确认收到的字节数，
     * 断点续传时从该偏移继续；必须是分片大小的整数倍（最后一片除外）。
     * 每片经 [onChunk] 发出；返回实际发送的明文字节数。
     */
    suspend fun send(
        transferId: String,
        input: InputStream,
        totalSize: Long,
        resumeFromOffset: Long = 0,
        onChunk: suspend (AlbumChunk) -> Unit,
    ): Long

    /** 接收一个分片：校验 SHA-256 后解密写入目标文件对应偏移。校验失败抛异常。 */
    suspend fun receive(chunk: AlbumChunk)

    /** 已连续收到的字节数（断点续传时告诉发送方从这里继续）。 */
    fun nextExpectedOffset(transferId: String): Long
}

object AlbumTransferDefaults {
    /** 分片大小 64KB：兼顾 DataChannel 消息上限与重传成本。 */
    const val CHUNK_SIZE_BYTES = 64 * 1024

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }
}

/** 发送端实现骨架：逐片读取、加密、校验、发出。 */
class AlbumChunkSender(private val cipher: InteropCipher) {

    suspend fun send(
        transferId: String,
        input: InputStream,
        totalSize: Long,
        resumeFromOffset: Long = 0,
        onChunk: suspend (AlbumChunk) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        require(resumeFromOffset in 0..totalSize) { L10n.t("resumeFromOffset 超出范围") }
        var offset = 0L
        // 跳过已确认部分（断点续传）。
        var toSkip = resumeFromOffset
        while (toSkip > 0) {
            val skipped = input.skip(toSkip)
            if (skipped <= 0) break
            toSkip -= skipped
            offset += skipped
        }
        var sent = 0L
        val buffer = ByteArray(AlbumTransferDefaults.CHUNK_SIZE_BYTES)
        while (true) {
            val read = readFully(input, buffer)
            if (read <= 0) break
            val plain = buffer.copyOf(read)
            val cipherText = cipher.encrypt(plain)
            onChunk(
                AlbumChunk(
                    transferId = transferId,
                    index = (offset / AlbumTransferDefaults.CHUNK_SIZE_BYTES).toInt(),
                    offset = offset,
                    totalSize = totalSize,
                    sha256Hex = AlbumTransferDefaults.sha256Hex(cipherText),
                    data = cipherText,
                ),
            )
            offset += read
            sent += read
            if (read < buffer.size) break
        }
        sent
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }
}

/**
 * 接收端实现骨架：校验后解密，按偏移写入文件，支持乱序与断点续传。
 * 目标文件应放在应用私有目录；传输完成且整文件校验通过后再对外可见。
 */
class AlbumChunkReceiver(
    private val targetFile: File,
    private val cipher: InteropCipher,
) {
    private val receivedRanges = mutableListOf<LongRange>()
    private var totalSize: Long = -1

    suspend fun receive(chunk: AlbumChunk) {
        withContext(Dispatchers.IO) {
            val actualSha = AlbumTransferDefaults.sha256Hex(chunk.data)
            require(actualSha == chunk.sha256Hex) {
                L10n.tp(L10n.t("分片 "), (chunk.index), L10n.t(" SHA-256 校验失败，要求重传"))
            }
            val plain = cipher.decrypt(chunk.data)
            targetFile.parentFile?.mkdirs()
            RandomAccessFile(targetFile, "rw").use { file ->
                file.seek(chunk.offset)
                file.write(plain)
            }
            synchronized(receivedRanges) {
                totalSize = chunk.totalSize
                receivedRanges.add(chunk.offset until (chunk.offset + plain.size))
            }
        }
    }

    /** 从 0 开始连续收到的字节数，即断点续传的 resume offset。 */
    fun nextExpectedOffset(): Long = synchronized(receivedRanges) {
        var expected = 0L
        val sorted = receivedRanges.sortedBy { it.first }
        for (range in sorted) {
            if (range.first > expected) break
            if (range.last + 1 > expected) expected = range.last + 1
        }
        expected
    }

    fun isComplete(): Boolean =
        totalSize > 0 && nextExpectedOffset() >= totalSize

    /** 整文件 SHA-256 校验（与发送方在 album.request 中声明的哈希比对）。 */
    suspend fun verifyWholeFile(expectedSha256Hex: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!targetFile.exists()) return@withContext false
            val digest = MessageDigest.getInstance("SHA-256")
            targetFile.inputStream().use { input ->
                val buffer = ByteArray(AlbumTransferDefaults.CHUNK_SIZE_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) } == expectedSha256Hex
        }
}
