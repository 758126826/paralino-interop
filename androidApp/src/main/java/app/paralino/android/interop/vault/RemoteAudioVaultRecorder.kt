package app.paralino.android.interop.vault

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import app.paralino.android.utils.L10n
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * 远端声音采样旁路：WebRTC ADM 的 PlaybackSamplesReadyCallback
 * 把正在播放的远端声音 PCM 送到这里（工厂创建 ADM 时挂载）。
 * 平时无录制器挂载时直接丢弃，不存任何声音；只有观看端点
 * 录制（且对方已同意保存）时才有录制器接采样。
 * 全局只允许一个录制器（ADM 全局一份），并发录制由会话层拦。
 */
object RemoteAudioTap {
    @Volatile
    var sink: RemoteAudioVaultRecorder? = null

    fun onPlaybackSamples(sampleRate: Int, channelCount: Int, data: ByteArray) {
        sink?.onPcm(sampleRate, channelCount, data)
    }
}

/**
 * 远端声音录制器：PCM 先落临时文件，停录时编码 AAC 封 m4a。
 * - 麦克风会话录音：产物 m4a 直接进保险库 AUDIO_RECORD；
 * - 摄像头/屏幕录制带声音：产物 m4a 与画面 MP4 经
 *   [mergeVideoWithAudio] 合并成带声音的 MP4 再入库。
 * 单次最长 5 分钟（与画面录制一致），到时回调上层停录。
 * 同意门禁不在本类：上层启动前核对 saveAllowed 与票据，
 * 入库时 FileVaultRepository 再复核。
 */
class RemoteAudioVaultRecorder(
    private val pcmFile: File,
    private val onLimitReached: () -> Unit,
) {
    data class Result(
        val file: File,
        val durationMs: Long,
        val sampleRate: Int,
        val channelCount: Int,
    )

    private val lock = Any()
    private var output: FileOutputStream? = null
    private var sampleRate = 0
    private var channelCount = 0
    private var pcmBytes = 0L
    private var firstSampleAtMs = 0L
    private var stopped = false
    private var limitNotified = false

    fun onPcm(rate: Int, channels: Int, data: ByteArray) {
        var pendingLimit = false
        synchronized(lock) {
            if (stopped || data.isEmpty()) return
            try {
                if (output == null) {
                    pcmFile.parentFile?.mkdirs()
                    if (pcmFile.exists()) pcmFile.delete()
                    output = FileOutputStream(pcmFile)
                    sampleRate = rate
                    channelCount = channels.coerceIn(1, 2)
                    firstSampleAtMs = System.currentTimeMillis()
                }
                // 采样率/声道中途变化（切设备）：本段保持首段参数，
                // 不同参数的采样丢弃，防编码出变速怪声。
                if (rate != sampleRate || channels != channelCount) return
                output?.write(data)
                pcmBytes += data.size
                val durationMs = pcmDurationMsLocked()
                if (durationMs > MAX_DURATION_MS && !limitNotified) {
                    limitNotified = true
                    pendingLimit = true
                }
            } catch (error: Throwable) {
                // 写盘失败：停录并删临时文件，上层看产物为空明示。
                stopped = true
                runCatching { output?.close() }
                output = null
                runCatching { pcmFile.delete() }
            }
        }
        if (pendingLimit) onLimitReached()
    }

    private fun pcmDurationMsLocked(): Long {
        val bytesPerSecond = sampleRate.toLong() * channelCount * 2
        return if (bytesPerSecond > 0) pcmBytes * 1000 / bytesPerSecond else 0L
    }

    /**
     * 停录并编码 m4a。无采样/失败返回 null（临时文件已删）；
     * 成功返回产物，上层入库后负责删临时文件。
     */
    fun stop(): Result? {
        val rate: Int
        val channels: Int
        val durationMs: Long
        synchronized(lock) {
            if (stopped && output == null) return null
            stopped = true
            runCatching { output?.flush() }
            runCatching { output?.close() }
            output = null
            rate = sampleRate
            channels = channelCount
            durationMs = pcmDurationMsLocked()
        }
        if (rate <= 0 || channels <= 0 || !pcmFile.isFile ||
            pcmFile.length() < rate // 不足约 0.5 秒不算录到
        ) {
            runCatching { pcmFile.delete() }
            return null
        }
        val m4aFile = File(pcmFile.parentFile, pcmFile.nameWithoutExtension + ".m4a")
        val encoded = runCatching {
            encodePcmToAac(pcmFile, m4aFile, rate, channels)
        }.getOrDefault(false)
        runCatching { pcmFile.delete() }
        if (!encoded || !m4aFile.isFile || m4aFile.length() == 0L) {
            runCatching { m4aFile.delete() }
            return null
        }
        return Result(m4aFile, durationMs, rate, channels)
    }

    /** 放弃录制：释放并删临时文件，不入库。 */
    fun discard() {
        synchronized(lock) {
            stopped = true
            runCatching { output?.close() }
            output = null
        }
        runCatching { pcmFile.delete() }
    }

    private fun encodePcmToAac(
        pcm: File,
        m4a: File,
        sampleRate: Int,
        channelCount: Int,
    ): Boolean {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount,
        ).apply {
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000 * channelCount)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            if (m4a.exists()) m4a.delete()
            muxer = MediaMuxer(
                m4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            var trackIndex = -1
            var muxerStarted = false
            val info = MediaCodec.BufferInfo()
            val bytesPerSecond = sampleRate.toLong() * channelCount * 2
            var fedBytes = 0L
            var inputDone = false
            val inputStream = pcm.inputStream()
            val chunk = ByteArray(16 * 1024)
            val deadline = System.currentTimeMillis() + 60_000L
            while (System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val read = inputStream.read(chunk)
                        if (read < 0) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0,
                                fedBytes * 1_000_000 / bytesPerSecond,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            val buffer = codec.getInputBuffer(inputIndex)
                            buffer?.clear()
                            buffer?.put(chunk, 0, read)
                            codec.queueInputBuffer(
                                inputIndex, 0, read,
                                fedBytes * 1_000_000 / bytesPerSecond, 0,
                            )
                            fedBytes += read
                        }
                    }
                }
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    outputIndex >= 0 -> {
                        val isConfig =
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        val isEos =
                            info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (!isConfig && info.size > 0 && muxerStarted) {
                            val out = codec.getOutputBuffer(outputIndex)
                            if (out != null) {
                                out.position(info.offset)
                                out.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, out, info)
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (isEos) {
                            inputStream.close()
                            return muxerStarted
                        }
                    }
                }
            }
            inputStream.close()
            return false
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    companion object {
        const val MAX_DURATION_MS: Long = 5 * 60 * 1000L
    }
}

/**
 * 把画面 MP4 与声音 m4a 合并成带声音的 MP4（样本拷贝，不重编码）。
 * 任一步失败返回 null，调用方回退只存画面并明示无声音。
 */
fun mergeVideoWithAudio(videoFile: File, audioFile: File, outputFile: File): File? {
    val videoExtractor = MediaExtractor()
    val audioExtractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    return try {
        videoExtractor.setDataSource(videoFile.absolutePath)
        audioExtractor.setDataSource(audioFile.absolutePath)
        val videoTrack = (0 until videoExtractor.trackCount).firstOrNull {
            videoExtractor.getTrackFormat(it)
                .getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: return null
        val audioTrack = (0 until audioExtractor.trackCount).firstOrNull {
            audioExtractor.getTrackFormat(it)
                .getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return null
        if (outputFile.exists()) outputFile.delete()
        outputFile.parentFile?.mkdirs()
        muxer = MediaMuxer(
            outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        val outVideo = muxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
        val outAudio = muxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
        muxer.start()
        copySamples(videoExtractor, videoTrack, muxer, outVideo)
        copySamples(audioExtractor, audioTrack, muxer, outAudio)
        muxer.stop()
        if (outputFile.isFile && outputFile.length() > 0) outputFile else null
    } catch (error: Throwable) {
        runCatching { outputFile.delete() }
        null
    } finally {
        runCatching { muxer?.release() }
        runCatching { videoExtractor.release() }
        runCatching { audioExtractor.release() }
    }
}

private fun copySamples(
    extractor: MediaExtractor,
    track: Int,
    muxer: MediaMuxer,
    outTrack: Int,
) {
    extractor.selectTrack(track)
    val buffer = ByteBuffer.allocate(1024 * 1024)
    val info = MediaCodec.BufferInfo()
    while (true) {
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) break
        info.offset = 0
        info.size = size
        info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0)
        info.flags = if (extractor.sampleFlags and
            MediaExtractor.SAMPLE_FLAG_SYNC != 0
        ) {
            MediaCodec.BUFFER_FLAG_KEY_FRAME
        } else {
            0
        }
        muxer.writeSampleData(outTrack, buffer, info)
        extractor.advance()
    }
    extractor.unselectTrack(track)
}
