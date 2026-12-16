package app.paralino.android.interop.extras

import app.paralino.android.utils.L10n

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * 语音消息录制/播放（voice.message）。
 * 录制只在对方已同意接收、且本机用户按住/点开始后进行，
 * 需要系统 RECORD_AUDIO 权限（清单已有，运行时仍须用户允许）；
 * 最长 [ExtrasLimits.VOICE_MAX_SECONDS] 秒自动停。
 * 文件存应用缓存，发送后由调用方删除，不进相册/公共目录。
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs: Long = 0L

    val isRecording: Boolean get() = recorder != null

    fun start(): File {
        check(recorder == null) { L10n.t("正在录音") }
        val dir = File(context.cacheDir, "interop-voice").apply { mkdirs() }
        val file = File(dir, "voice-${System.currentTimeMillis()}.m4a")
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        rec.setAudioSource(MediaRecorder.AudioSource.MIC)
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        rec.setAudioEncodingBitRate(32_000)
        rec.setAudioSamplingRate(16_000)
        rec.setMaxDuration(ExtrasLimits.VOICE_MAX_SECONDS * 1000)
        rec.setOutputFile(file.absolutePath)
        rec.prepare()
        rec.start()
        recorder = rec
        outputFile = file
        startedAtMs = System.currentTimeMillis()
        return file
    }

    /** 停止并返回 (文件, 秒数)；太短（<1 秒）视为误触，删文件抛错。 */
    fun stop(): Pair<File, Int> {
        val rec = recorder ?: throw IllegalStateException(L10n.t("没有正在进行的录音"))
        val file = outputFile ?: throw IllegalStateException(L10n.t("录音文件丢失"))
        val seconds = ((System.currentTimeMillis() - startedAtMs) / 1000)
            .toInt().coerceAtLeast(0)
        runCatching { rec.stop() }
        runCatching { rec.release() }
        recorder = null
        outputFile = null
        if (seconds < 1 || !file.exists() || file.length() == 0L) {
            file.delete()
            throw IllegalStateException(L10n.t("录音太短，请重录"))
        }
        if (file.length() > ExtrasLimits.VOICE_MAX_BYTES) {
            file.delete()
            throw IllegalStateException(L10n.t("语音文件过大，请缩短后重录"))
        }
        return file to seconds.coerceAtMost(ExtrasLimits.VOICE_MAX_SECONDS)
    }

    fun cancel() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        outputFile?.delete()
        outputFile = null
    }
}

/** 语音播放（接收方手动点播放，不自动外放）。 */
class VoicePlayer {
    private var player: MediaPlayer? = null

    val isPlaying: Boolean get() = player?.isPlaying == true

    fun play(file: File, onDone: () -> Unit) {
        stop()
        val mp = MediaPlayer()
        mp.setDataSource(file.absolutePath)
        mp.setOnCompletionListener {
            stop()
            onDone()
        }
        mp.setOnErrorListener { _, _, _ ->
            stop()
            onDone()
            true
        }
        mp.prepare()
        mp.start()
        player = mp
    }

    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }
}

/** 接收文件落盘：应用私有目录 + 清洗文件名，不写公共下载目录。 */
object ReceivedFileStore {
    fun save(context: Context, rawName: String, bytes: ByteArray): File {
        val dir = File(context.filesDir, "interop-files").apply { mkdirs() }
        val safe = ExtrasLimits.sanitizeFileName(rawName)
        var target = File(dir, safe)
        if (target.exists()) {
            val stem = safe.substringBeforeLast('.', safe)
            val ext = safe.substringAfterLast('.', "")
            target = File(
                dir,
                stem + "-" + System.currentTimeMillis() +
                    if (ext.isNotBlank()) ".$ext" else "",
            )
        }
        target.writeBytes(bytes)
        return target
    }

    fun saveVoice(context: Context, bytes: ByteArray): File {
        val dir = File(context.filesDir, "interop-voice").apply { mkdirs() }
        val target = File(dir, "voice-${System.currentTimeMillis()}.m4a")
        target.writeBytes(bytes)
        return target
    }
}
