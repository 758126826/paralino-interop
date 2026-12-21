package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Build
import android.provider.MediaStore
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Slider
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.paralino.core.ui.theme.AppColors
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 短视频编辑（大修复A-2/3/4）：美颜/滤镜/裁剪/贴纸文字/配乐
 * 全部真写入成片，不再是预览色罩假生效。
 *
 * 实现：平台 MediaCodec + OpenGL ES（无第三方依赖）——
 * 解码帧经 GL 滤镜/美颜 shader + 贴纸文字纹理叠加后编码；
 * 配乐把原声与本地音乐解码 PCM 混音后 AAC 编码；
 * 只裁剪时走 MediaMuxer 直通拷贝（快、不损画质）。
 * 处理在发布前完成，失败明示原因、原视频保留可重试。
 */

data class VideoEditSpec(
    val trimStartMs: Long = 0,
    /** null = 到结尾。 */
    val trimEndMs: Long? = null,
    val filterIndex: Int = 0,
    val beauty: Boolean = false,
    val stickerText: String = "",
    /** 0 底部 / 1 中间 / 2 顶部。 */
    val stickerPosition: Int = 0,
    val musicUri: Uri? = null,
    val musicName: String = "",
    val musicVolume: Float = 0.6f,
    val originalVolume: Float = 1f,
) {
    fun needsProcessing(durationMs: Long?): Boolean {
        if (filterIndex != 0 || beauty || stickerText.isNotBlank() ||
            musicUri != null
        ) {
            return true
        }
        if (trimStartMs > 0) return true
        val end = trimEndMs
        if (end != null && durationMs != null && end < durationMs - 200) {
            return true
        }
        return false
    }

    fun summary(): String {
        val parts = mutableListOf<String>()
        if (trimStartMs > 0 || trimEndMs != null) {
            parts.add(L10n.t("已裁剪"))
        }
        if (filterIndex != 0) {
            parts.add(VideoFilters.names.getOrElse(filterIndex) { "" })
        }
        if (beauty) parts.add(L10n.t("美颜"))
        if (stickerText.isNotBlank()) parts.add(L10n.t("贴纸文字"))
        if (musicUri != null) parts.add(L10n.t("配乐"))
        return if (parts.isEmpty()) {
            L10n.t("裁剪/滤镜/美颜/贴纸/配乐")
        } else {
            parts.joinToString(" · ")
        }
    }
}

object VideoFilters {
    val names: List<String>
        get() = listOf(
            L10n.t("原图"), L10n.t("清新"), L10n.t("暖阳"),
            L10n.t("胶片"), L10n.t("黑白"), L10n.t("粉嫩"),
        )

    /** brightness, contrast, saturation, warmth, smooth。 */
    fun params(index: Int, beauty: Boolean): FloatArray {
        val base = when (index) {
            1 -> floatArrayOf(0.03f, 1.05f, 1.15f, -0.03f, 0f)
            2 -> floatArrayOf(0.02f, 1.03f, 1.10f, 0.08f, 0f)
            3 -> floatArrayOf(-0.02f, 1.12f, 0.85f, 0.04f, 0f)
            4 -> floatArrayOf(0f, 1.08f, 0f, 0f, 0f)
            5 -> floatArrayOf(0.05f, 0.98f, 1.08f, 0.03f, 0.25f)
            else -> floatArrayOf(0f, 1f, 1f, 0f, 0f)
        }
        if (beauty) {
            // 美颜：磨皮平滑 + 提亮 + 轻微提饱和，真写入成片。
            base[0] += 0.03f
            base[2] *= 1.05f
            base[4] = maxOf(base[4], 0.55f)
        }
        return base
    }
}

private data class VideoProbe(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val videoMime: String,
    val hasAudio: Boolean,
    val audioMime: String?,
)

private fun probeVideo(context: Context, uri: Uri): VideoProbe {
    val retriever = MediaMetadataRetriever()
    var durationMs = 0L
    var width = 0
    var height = 0
    var rotation = 0
    try {
        retriever.setDataSource(context, uri)
        durationMs = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_DURATION,
        )?.toLongOrNull() ?: 0L
        width = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,
        )?.toIntOrNull() ?: 0
        height = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
        )?.toIntOrNull() ?: 0
        rotation = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,
        )?.toIntOrNull() ?: 0
    } finally {
        retriever.release()
    }
    val extractor = MediaExtractor()
    var videoMime = ""
    var audioMime: String? = null
    try {
        extractor.setDataSource(context, uri, null)
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i)
                .getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") && videoMime.isEmpty()) {
                videoMime = mime
                val format = extractor.getTrackFormat(i)
                if (width <= 0 && format.containsKey(MediaFormat.KEY_WIDTH)) {
                    width = format.getInteger(MediaFormat.KEY_WIDTH)
                }
                if (height <= 0 &&
                    format.containsKey(MediaFormat.KEY_HEIGHT)
                ) {
                    height = format.getInteger(MediaFormat.KEY_HEIGHT)
                }
                if (durationMs <= 0 &&
                    format.containsKey(MediaFormat.KEY_DURATION)
                ) {
                    durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
                }
            }
            if (mime.startsWith("audio/") && audioMime == null) {
                audioMime = mime
            }
        }
    } finally {
        extractor.release()
    }
    if (videoMime.isEmpty() || width <= 0 || height <= 0) {
        throw IllegalStateException(
            L10n.t("这个视频读不了（格式不支持），换一个视频再试"),
        )
    }
    return VideoProbe(
        durationMs, width, height, rotation, videoMime,
        audioMime != null, audioMime,
    )
}

/**
 * 按 [spec] 处理视频，返回成片文件（cacheDir/social-edit/）。
 * 失败抛带中文原因的异常；调用方明示并保留原视频。
 */
suspend fun processVideoEdit(
    context: Context,
    input: Uri,
    spec: VideoEditSpec,
    onProgress: (Float) -> Unit = {},
): File = withContext(Dispatchers.Default) {
    val probe = probeVideo(context, input)
    val trimStartMs = spec.trimStartMs.coerceIn(
        0, maxOf(0, probe.durationMs - 500),
    )
    val trimEndMs = (spec.trimEndMs ?: probe.durationMs)
        .coerceIn(trimStartMs + 500, maxOf(probe.durationMs, trimStartMs + 500))
    val dir = File(context.cacheDir, "social-edit").apply { mkdirs() }
    val output = File(dir, "edit_${System.currentTimeMillis()}.mp4")
    val needsTranscode = spec.filterIndex != 0 || spec.beauty ||
        spec.stickerText.isNotBlank() || spec.musicUri != null
    try {
        if (!needsTranscode) {
            // 只裁剪：直通拷贝；容器不支持直通时回退转码。
            val copied = runCatching {
                trimCopy(
                    context, input, output, probe,
                    trimStartMs, trimEndMs, onProgress,
                )
            }
            if (copied.isFailure) {
                output.delete()
                transcode(
                    context, input, output, probe, spec,
                    trimStartMs, trimEndMs, onProgress,
                )
            }
        } else {
            transcode(
                context, input, output, probe, spec,
                trimStartMs, trimEndMs, onProgress,
            )
        }
    } catch (error: Throwable) {
        output.delete()
        if (error is kotlinx.coroutines.CancellationException) throw error
        throw IllegalStateException(
            error.message?.takeIf { it.isNotBlank() }
                ?: L10n.t("视频处理失败，换个视频或去掉滤镜/配乐再试"),
            error,
        )
    }
    if (!output.exists() || output.length() == 0L) {
        output.delete()
        throw IllegalStateException(L10n.t("视频处理失败：没有生成成片，请重试"))
    }
    onProgress(1f)
    output
}

/** 只裁剪直通：音视频样本按时间戳交错拷贝，不重编码。 */
private suspend fun trimCopy(
    context: Context,
    input: Uri,
    output: File,
    probe: VideoProbe,
    trimStartMs: Long,
    trimEndMs: Long,
    onProgress: (Float) -> Unit,
) {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    try {
        extractor.setDataSource(context, input, null)
        muxer = MediaMuxer(
            output.absolutePath,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        if (probe.rotation != 0) muxer!!.setOrientationHint(probe.rotation)
        val trackMap = HashMap<Int, Int>()
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                extractor.selectTrack(i)
                trackMap[i] = muxer!!.addTrack(format)
            }
        }
        if (trackMap.isEmpty()) {
            throw IllegalStateException(L10n.t("这个视频没有可用的音视频轨"))
        }
        muxer!!.start()
        extractor.seekTo(
            trimStartMs * 1000,
            MediaExtractor.SEEK_TO_PREVIOUS_SYNC,
        )
        val buffer = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        val spanUs = maxOf(1L, (trimEndMs - trimStartMs) * 1000)
        var wroteAny = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val track = extractor.sampleTrackIndex
            if (track < 0) break
            val ptsUs = extractor.sampleTime
            if (ptsUs > trimEndMs * 1000) break
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            val outTrack = trackMap[track]
            if (outTrack != null && ptsUs >= trimStartMs * 1000 - 500_000) {
                info.offset = 0
                info.size = size
                info.presentationTimeUs =
                    maxOf(0L, ptsUs - trimStartMs * 1000)
                info.flags = if (
                    extractor.sampleFlags and
                    MediaExtractor.SAMPLE_FLAG_SYNC != 0
                ) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer!!.writeSampleData(outTrack, buffer, info)
                wroteAny = true
                onProgress(
                    ((ptsUs - trimStartMs * 1000).toFloat() / spanUs)
                        .coerceIn(0f, 1f),
                )
            }
            extractor.advance()
        }
        if (!wroteAny) {
            throw IllegalStateException(L10n.t("裁剪范围里没有视频内容"))
        }
    } finally {
        runCatching { muxer?.stop() }
        runCatching { muxer?.release() }
        extractor.release()
    }
}

// ---------------- 配乐混音：PCM 解码/重采样/混音/AAC 编码 ----------------

private const val MIX_SAMPLE_RATE = 44100
private const val MIX_CHANNELS = 2

/** 环形 Short 队列（混音流式缓冲，不整段进内存）。 */
private class ShortQueue {
    private var data = ShortArray(1 shl 16)
    private var head = 0
    private var size = 0
    val available: Int get() = size

    fun push(value: Short) {
        if (size == data.size) grow()
        data[(head + size) % data.size] = value
        size += 1
    }

    fun read(dst: ShortArray, offset: Int, length: Int): Int {
        val count = minOf(length, size)
        for (i in 0 until count) {
            dst[offset + i] = data[(head + i) % data.size]
        }
        head = (head + count) % data.size
        size -= count
        return count
    }

    private fun grow() {
        val next = ShortArray(data.size * 2)
        for (i in 0 until size) next[i] = data[(head + i) % data.size]
        data = next
        head = 0
    }
}

/**
 * 把一条音频轨流式解码成 44100Hz 立体声 PCM16。
 * [read] 拉取式填充，解码/重采样按需推进，长视频不爆内存。
 */
private class PcmDecoder(
    context: Context,
    uri: Uri,
    startMs: Long,
    private val endMs: Long,
) {
    private val extractor = MediaExtractor()
    private val decoder: MediaCodec
    private val queue = ShortQueue()
    private var srcRate = MIX_SAMPLE_RATE
    private var srcChannels = MIX_CHANNELS
    private var inputDone = false
    private var outputDone = false
    private var leftover = FloatArray(0)
    private var resamplePos = 0.0
    private var released = false

    init {
        extractor.setDataSource(context, uri, null)
        var track = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val candidate = extractor.getTrackFormat(i)
            val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                track = i
                format = candidate
                break
            }
        }
        val audioFormat = format ?: run {
            extractor.release()
            throw IllegalStateException(L10n.t("选的音乐文件里没有音频轨，换一首"))
        }
        extractor.selectTrack(track)
        if (startMs > 0) {
            extractor.seekTo(
                startMs * 1000,
                MediaExtractor.SEEK_TO_CLOSEST_SYNC,
            )
        }
        srcRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            MIX_SAMPLE_RATE
        }
        srcChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            MIX_CHANNELS
        }
        val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
        decoder = MediaCodec.createDecoderByType(mime)
        val decodeFormat = MediaFormat(audioFormat)
        decodeFormat.setInteger(
            MediaFormat.KEY_PCM_ENCODING,
            android.media.AudioFormat.ENCODING_PCM_16BIT,
        )
        decoder.configure(decodeFormat, null, null, 0)
        decoder.start()
    }

    /** 填充 [length] 个 short，返回实际数（0 = 已结束）。 */
    fun read(dst: ShortArray, offset: Int, length: Int): Int {
        var filled = 0
        var idlePumps = 0
        while (filled < length) {
            if (queue.available > 0) {
                filled += queue.read(dst, offset + filled, length - filled)
                idlePumps = 0
                continue
            }
            if (outputDone) break
            // 解码器卡死兜底：连续约 10 秒无产出按结束处理，
            // 不让配乐处理无限挂住。
            if (++idlePumps > 500) {
                outputDone = true
                break
            }
            pumpOnce()
        }
        return filled
    }

    private fun pumpOnce() {
        if (!inputDone) {
            val inputIndex = decoder.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) {
                val buffer = decoder.getInputBuffer(inputIndex)
                val ptsUs = extractor.sampleTime
                val size = if (buffer == null || ptsUs < 0 ||
                    ptsUs > endMs * 1000
                ) {
                    -1
                } else {
                    extractor.readSampleData(buffer, 0)
                }
                if (size < 0) {
                    decoder.queueInputBuffer(
                        inputIndex, 0, 0, 0,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                    )
                    inputDone = true
                } else {
                    decoder.queueInputBuffer(
                        inputIndex, 0, size, maxOf(0L, ptsUs), 0,
                    )
                    extractor.advance()
                }
            }
        }
        val info = MediaCodec.BufferInfo()
        val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)
        when {
            outputIndex >= 0 -> {
                if (info.size > 0) {
                    val buffer = decoder.getOutputBuffer(outputIndex)
                    if (buffer != null) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        convert(buffer.asShortBuffer())
                    }
                }
                decoder.releaseOutputBuffer(outputIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    flushLeftover()
                    outputDone = true
                }
            }
            outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                val format = decoder.outputFormat
                if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    srcChannels =
                        format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
        }
    }

    /** 源 PCM（任意采样率/声道）→ 44100 立体声，线性重采样。 */
    private fun convert(shorts: java.nio.ShortBuffer) {
        val frames = shorts.remaining() / maxOf(1, srcChannels)
        if (frames <= 0) return
        val stereo = FloatArray(frames * 2)
        for (frame in 0 until frames) {
            val base = frame * srcChannels
            val left = shorts.get(base) / 32768f
            val right = if (srcChannels >= 2) {
                shorts.get(base + 1) / 32768f
            } else {
                left
            }
            stereo[frame * 2] = left
            stereo[frame * 2 + 1] = right
        }
        val all = leftover + stereo
        val totalFrames = all.size / 2
        val step = srcRate.toDouble() / MIX_SAMPLE_RATE
        var pos = resamplePos
        while (pos < totalFrames - 1) {
            val index = pos.toInt()
            val fraction = (pos - index).toFloat()
            for (channel in 0..1) {
                val a = all[index * 2 + channel]
                val b = all[(index + 1) * 2 + channel]
                val value = a + (b - a) * fraction
                queue.push(
                    (value * 32767f).toInt()
                        .coerceIn(-32768, 32767).toShort(),
                )
            }
            pos += step
        }
        val consumed = pos.toInt().coerceAtMost(totalFrames)
        leftover = all.copyOfRange(consumed * 2, all.size)
        resamplePos = pos - consumed
    }

    private fun flushLeftover() {
        val frames = leftover.size / 2
        for (frame in 0 until frames) {
            for (channel in 0..1) {
                queue.push(
                    (leftover[frame * 2 + channel] * 32767f).toInt()
                        .coerceIn(-32768, 32767).toShort(),
                )
            }
        }
        leftover = FloatArray(0)
    }

    fun release() {
        if (released) return
        released = true
        runCatching { decoder.stop() }
        runCatching { decoder.release() }
        extractor.release()
    }
}

/**
 * 原声 + 配乐混音编码成临时 AAC（.m4a），时长 = 裁剪后时长。
 * 配乐比视频短时循环播放；原声缺失/静音时只留配乐。
 */
private suspend fun mixAudioToTemp(
    context: Context,
    input: Uri,
    probe: VideoProbe,
    spec: VideoEditSpec,
    trimStartMs: Long,
    trimEndMs: Long,
    tempFile: File,
) {
    val durationMs = trimEndMs - trimStartMs
    val totalFrames = durationMs * MIX_SAMPLE_RATE / 1000
    var original: PcmDecoder? = null
    var music: PcmDecoder? = null
    var encoder: MediaCodec? = null
    var muxer: MediaMuxer? = null
    try {
        if (probe.hasAudio && spec.originalVolume > 0.01f) {
            original = runCatching {
                PcmDecoder(context, input, trimStartMs, trimEndMs)
            }.getOrNull()
        }
        if (spec.musicUri != null && spec.musicVolume > 0.01f) {
            music = PcmDecoder(
                context, spec.musicUri, 0, Long.MAX_VALUE / 2000,
            )
        }
        if (original == null && music == null) {
            throw IllegalStateException(
                L10n.t("原视频没有声音，配乐也读不了，换一首音乐再试"),
            )
        }
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC, MIX_SAMPLE_RATE, MIX_CHANNELS,
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC,
            )
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        encoder = MediaCodec.createEncoderByType(
            MediaFormat.MIMETYPE_AUDIO_AAC,
        )
        encoder!!.configure(
            format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
        )
        encoder!!.start()
        muxer = MediaMuxer(
            tempFile.absolutePath,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        var trackIndex = -1
        var muxerStarted = false
        val pendingSamples = mutableListOf<Triple<ByteArray, Long, Int>>()
        val info = MediaCodec.BufferInfo()

        fun drainEncoder(endOfStream: Boolean): Boolean {
            while (true) {
                val index = encoder!!.dequeueOutputBuffer(
                    info, if (endOfStream) 10_000 else 0,
                )
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer!!.addTrack(encoder!!.outputFormat)
                        muxer!!.start()
                        muxerStarted = true
                        for ((bytes, pts, flags) in pendingSamples) {
                            val buffer = ByteBuffer.wrap(bytes)
                            val sampleInfo = MediaCodec.BufferInfo().apply {
                                offset = 0
                                size = bytes.size
                                presentationTimeUs = pts
                                this.flags = flags
                            }
                            muxer!!.writeSampleData(
                                trackIndex, buffer, sampleInfo,
                            )
                        }
                        pendingSamples.clear()
                    }
                    index >= 0 -> {
                        val buffer = encoder!!.getOutputBuffer(index)
                        if (buffer != null && info.size > 0 &&
                            info.flags and
                            MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                        ) {
                            if (muxerStarted) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer!!.writeSampleData(
                                    trackIndex, buffer, info,
                                )
                            } else {
                                val bytes = ByteArray(info.size)
                                buffer.position(info.offset)
                                buffer.get(bytes)
                                pendingSamples.add(
                                    Triple(
                                        bytes,
                                        info.presentationTimeUs,
                                        info.flags,
                                    ),
                                )
                            }
                        }
                        val eos = info.flags and
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder!!.releaseOutputBuffer(index, false)
                        if (eos) return true
                    }
                    else -> return false
                }
            }
        }

        val chunkFrames = 4096
        val originalChunk = ShortArray(chunkFrames * 2)
        val musicChunk = ShortArray(chunkFrames * 2)
        val mixed = ShortArray(chunkFrames * 2)
        var framesWritten = 0L
        var musicUsable = music != null
        while (framesWritten < totalFrames) {
            currentCoroutineContext().ensureActive()
            val frames = minOf(
                chunkFrames.toLong(), totalFrames - framesWritten,
            ).toInt()
            val samples = frames * 2
            originalChunk.fill(0, 0, samples)
            musicChunk.fill(0, 0, samples)
            original?.read(originalChunk, 0, samples)
            if (musicUsable) {
                var got = music!!.read(musicChunk, 0, samples)
                if (got == 0 && framesWritten == 0L) {
                    musicUsable = false
                } else {
                    // 配乐循环：读完从头再来，补齐本块。
                    var guard = 0
                    while (got < samples && guard < 4) {
                        guard += 1
                        music?.release()
                        music = runCatching {
                            PcmDecoder(
                                context, spec.musicUri!!, 0,
                                Long.MAX_VALUE / 2000,
                            )
                        }.getOrNull()
                        if (music == null) break
                        val more = music!!.read(
                            musicChunk, got, samples - got,
                        )
                        if (more == 0) break
                        got += more
                    }
                }
            }
            for (i in 0 until samples) {
                val value = originalChunk[i] * spec.originalVolume +
                    musicChunk[i] * spec.musicVolume
                mixed[i] = value.toInt()
                    .coerceIn(-32768, 32767).toShort()
            }
            // 喂编码器（输入缓冲不够时先排空输出再重试）。
            var fed = false
            while (!fed) {
                val inputIndex = encoder!!.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val buffer = encoder!!.getInputBuffer(inputIndex)!!
                    buffer.clear()
                    buffer.order(ByteOrder.LITTLE_ENDIAN)
                    buffer.asShortBuffer().put(mixed, 0, samples)
                    val ptsUs = framesWritten * 1_000_000L / MIX_SAMPLE_RATE
                    encoder!!.queueInputBuffer(
                        inputIndex, 0, samples * 2, ptsUs, 0,
                    )
                    fed = true
                } else {
                    drainEncoder(false)
                }
            }
            framesWritten += frames
            drainEncoder(false)
        }
        // EOS
        var eosQueued = false
        while (!eosQueued) {
            val inputIndex = encoder!!.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) {
                encoder!!.queueInputBuffer(
                    inputIndex, 0, 0,
                    framesWritten * 1_000_000L / MIX_SAMPLE_RATE,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                eosQueued = true
            } else {
                drainEncoder(false)
            }
        }
        var drainRetries = 0
        while (!drainEncoder(true) && drainRetries < 200) {
            drainRetries += 1
        }
    } finally {
        original?.release()
        music?.release()
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        runCatching { muxer?.stop() }
        runCatching { muxer?.release() }
    }
}

// ---------------- GL 滤镜/美颜/贴纸渲染 ----------------

private fun renderStickerBitmap(text: String): Bitmap {
    val width = 1024
    val height = 256
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    // 字号自适应：太长自动缩小，单行显示。
    var textSize = 110f
    paint.textSize = textSize
    while (paint.measureText(text) > width - 80 && textSize > 36f) {
        textSize -= 6f
        paint.textSize = textSize
    }
    val x = width / 2f
    val y = height / 2f - (paint.descent() + paint.ascent()) / 2f
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = textSize / 9f
    paint.color = android.graphics.Color.argb(200, 90, 20, 45)
    canvas.drawText(text, x, y, paint)
    paint.style = Paint.Style.FILL
    paint.color = android.graphics.Color.WHITE
    canvas.drawText(text, x, y, paint)
    return bitmap
}

private class GlFilterRenderer(
    encoderSurface: Surface,
    private val outputWidth: Int,
    private val outputHeight: Int,
    private val filterParams: FloatArray,
    sticker: Bitmap?,
    private val stickerPosition: Int,
    /** 非 0 时把旋转烘进画面（贴纸才正），否则靠方向标记。 */
    private val bakeRotation: Int,
) {
    private var eglDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var overlayProgram = 0
    private var textureId = 0
    private var overlayTextureId = 0
    private var hasOverlay = false
    val surfaceTexture: SurfaceTexture
    val decoderSurface: Surface
    private val frameLock = Object()
    private var frameAvailable = false
    private val stMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val quadVertices: FloatBuffer
    private val quadTexCoords: FloatBuffer

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(
            EGL14.eglInitialize(eglDisplay, version, 0, version, 1),
        ) { L10n.t("视频处理初始化失败（EGL）") }
        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(
            EGL14.eglChooseConfig(
                eglDisplay, configAttribs, 0, configs, 0, 1,
                numConfigs, 0,
            ) && numConfigs[0] > 0,
        ) { L10n.t("视频处理初始化失败（EGL 配置）") }
        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(
            eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT,
            contextAttribs, 0,
        )
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(
            eglDisplay, configs[0], encoderSurface, surfaceAttribs, 0,
        )
        check(
            EGL14.eglMakeCurrent(
                eglDisplay, eglSurface, eglSurface, eglContext,
            ),
        ) { L10n.t("视频处理初始化失败（EGL 上下文）") }

        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        overlayProgram = buildProgram(OVERLAY_VERTEX_SHADER, OVERLAY_FRAGMENT_SHADER)

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        textureId = textures[0]
        overlayTextureId = textures[1]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE,
        )
        surfaceTexture = SurfaceTexture(textureId)
        surfaceTexture.setOnFrameAvailableListener {
            synchronized(frameLock) {
                frameAvailable = true
                frameLock.notifyAll()
            }
        }
        decoderSurface = Surface(surfaceTexture)

        if (sticker != null) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR,
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR,
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE,
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE,
            )
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, sticker, 0)
            hasOverlay = true
        }

        quadVertices = floatBuffer(
            floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f),
        )
        quadTexCoords = floatBuffer(
            floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f),
        )
        Matrix.setIdentityM(mvpMatrix, 0)
        if (bakeRotation != 0) {
            // 元数据旋转为顺时针角度，GL 正角为逆时针，故取负。
            Matrix.rotateM(mvpMatrix, 0, -bakeRotation.toFloat(), 0f, 0f, 1f)
        }
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(values)
                position(0)
            }

    private fun buildProgram(vertex: String, fragment: String): Int {
        fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] != 0) {
                L10n.t("视频滤镜初始化失败，请去掉滤镜再试")
            }
            return shader
        }
        val programId = GLES20.glCreateProgram()
        GLES20.glAttachShader(
            programId, compile(GLES20.GL_VERTEX_SHADER, vertex),
        )
        GLES20.glAttachShader(
            programId, compile(GLES20.GL_FRAGMENT_SHADER, fragment),
        )
        GLES20.glLinkProgram(programId)
        val status = IntArray(1)
        GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { L10n.t("视频滤镜初始化失败，请去掉滤镜再试") }
        return programId
    }

    /** 等解码帧到达 SurfaceTexture（releaseOutputBuffer(true) 后）。 */
    fun awaitFrame() {
        synchronized(frameLock) {
            var waited = 0
            while (!frameAvailable && waited < 2000) {
                frameLock.wait(100)
                waited += 100
            }
            frameAvailable = false
        }
    }

    fun drawFrame(presentationTimeUs: Long) {
        surfaceTexture.updateTexImage()
        surfaceTexture.getTransformMatrix(stMatrix)
        GLES20.glViewport(0, 0, outputWidth, outputHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_BLEND)

        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(
            GLES20.glGetUniformLocation(program, "sTexture"), 0,
        )
        GLES20.glUniformMatrix4fv(
            GLES20.glGetUniformLocation(program, "uMVPMatrix"),
            1, false, mvpMatrix, 0,
        )
        GLES20.glUniformMatrix4fv(
            GLES20.glGetUniformLocation(program, "uSTMatrix"),
            1, false, stMatrix, 0,
        )
        GLES20.glUniform4f(
            GLES20.glGetUniformLocation(program, "uParams"),
            filterParams[0], filterParams[1],
            filterParams[2], filterParams[3],
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uSmooth"),
            filterParams[4],
        )
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(program, "uTexel"),
            1.5f / outputWidth, 1.5f / outputHeight,
        )
        bindQuad(program)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        unbindQuad(program)

        if (hasOverlay) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
            )
            GLES20.glUseProgram(overlayProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
            GLES20.glUniform1i(
                GLES20.glGetUniformLocation(overlayProgram, "sTexture"), 0,
            )
            val rectWidth = 1.8f
            val rectHeight = (rectWidth *
                (outputWidth.toFloat() / outputHeight) * 0.25f)
                .coerceAtMost(0.55f)
            val rectY = when (stickerPosition) {
                1 -> -rectHeight / 2f
                2 -> 0.95f - rectHeight
                else -> -0.95f
            }
            GLES20.glUniform4f(
                GLES20.glGetUniformLocation(overlayProgram, "uRect"),
                -0.9f, rectY, rectWidth, rectHeight,
            )
            bindQuad(overlayProgram)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            unbindQuad(overlayProgram)
            GLES20.glDisable(GLES20.GL_BLEND)
        }

        EGLExt.eglPresentationTimeANDROID(
            eglDisplay, eglSurface, presentationTimeUs * 1000,
        )
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun bindQuad(programId: Int) {
        val position = GLES20.glGetAttribLocation(programId, "aPosition")
        val texCoord = GLES20.glGetAttribLocation(programId, "aTextureCoord")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(
            position, 2, GLES20.GL_FLOAT, false, 0, quadVertices,
        )
        GLES20.glEnableVertexAttribArray(texCoord)
        GLES20.glVertexAttribPointer(
            texCoord, 2, GLES20.GL_FLOAT, false, 0, quadTexCoords,
        )
    }

    private fun unbindQuad(programId: Int) {
        GLES20.glDisableVertexAttribArray(
            GLES20.glGetAttribLocation(programId, "aPosition"),
        )
        GLES20.glDisableVertexAttribArray(
            GLES20.glGetAttribLocation(programId, "aTextureCoord"),
        )
    }

    fun release() {
        runCatching { decoderSurface.release() }
        runCatching { surfaceTexture.release() }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay, EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
            }
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uMVPMatrix;
            uniform mat4 uSTMatrix;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = uMVPMatrix * aPosition;
                vTextureCoord = (uSTMatrix * aTextureCoord).xy;
            }
        """
        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform samplerExternalOES sTexture;
            uniform vec4 uParams;
            uniform float uSmooth;
            uniform vec2 uTexel;
            void main() {
                vec4 center = texture2D(sTexture, vTextureCoord);
                vec3 color = center.rgb;
                if (uSmooth > 0.001) {
                    vec3 blur = (
                        texture2D(sTexture, vTextureCoord + vec2(uTexel.x, 0.0)).rgb +
                        texture2D(sTexture, vTextureCoord - vec2(uTexel.x, 0.0)).rgb +
                        texture2D(sTexture, vTextureCoord + vec2(0.0, uTexel.y)).rgb +
                        texture2D(sTexture, vTextureCoord - vec2(0.0, uTexel.y)).rgb
                    ) * 0.25;
                    float skin = clamp((color.r - color.g) * 3.0, 0.0, 1.0)
                        * clamp((color.g - color.b) * 3.0 + 0.35, 0.0, 1.0);
                    color = mix(color, blur, uSmooth * (0.35 + 0.65 * skin));
                }
                color = (color - 0.5) * uParams.y + 0.5 + uParams.x;
                float gray = dot(color, vec3(0.299, 0.587, 0.114));
                color = mix(vec3(gray), color, uParams.z);
                color.r += uParams.w;
                color.b -= uParams.w;
                gl_FragColor = vec4(clamp(color, 0.0, 1.0), center.a);
            }
        """
        private const val OVERLAY_VERTEX_SHADER = """
            uniform vec4 uRect;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                vec2 pos = uRect.xy + (aPosition.xy * 0.5 + 0.5) * uRect.zw;
                gl_Position = vec4(pos, 0.0, 1.0);
                vTextureCoord = vec2(aTextureCoord.x, 1.0 - aTextureCoord.y);
            }
        """
        private const val OVERLAY_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform sampler2D sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTextureCoord);
            }
        """
    }
}

// ---------------- 转码主循环 ----------------

private suspend fun transcode(
    context: Context,
    input: Uri,
    output: File,
    probe: VideoProbe,
    spec: VideoEditSpec,
    trimStartMs: Long,
    trimEndMs: Long,
    onProgress: (Float) -> Unit,
) {
    val hasSticker = spec.stickerText.isNotBlank()
    val bakeRotation = if (hasSticker) probe.rotation else 0
    // 输出尺寸：长边封顶 1280、偶数；烘旋转时宽高互换。
    val swap = bakeRotation == 90 || bakeRotation == 270
    var outWidth = if (swap) probe.height else probe.width
    var outHeight = if (swap) probe.width else probe.height
    val longSide = maxOf(outWidth, outHeight)
    if (longSide > 1280) {
        val scale = 1280f / longSide
        outWidth = (outWidth * scale).toInt()
        outHeight = (outHeight * scale).toInt()
    }
    outWidth = maxOf(2, outWidth / 2 * 2)
    outHeight = maxOf(2, outHeight / 2 * 2)

    // 音频准备：配乐/非 AAC 原声先混音成临时 AAC；
    // AAC 原声无配乐时直通拷贝样本。
    val tempAudio = File(
        context.cacheDir,
        "social-edit/audio_${System.currentTimeMillis()}.m4a",
    ).apply { parentFile?.mkdirs() }
    var audioExtractor: MediaExtractor? = null
    var audioTrackFormat: MediaFormat? = null
    var audioPtsOffsetUs = 0L
    val needsMix = spec.musicUri != null ||
        (probe.hasAudio && probe.audioMime != MediaFormat.MIMETYPE_AUDIO_AAC)
    try {
        if (needsMix) {
            onProgress(0.02f)
            mixAudioToTemp(
                context, input, probe, spec,
                trimStartMs, trimEndMs, tempAudio,
            )
            audioExtractor = MediaExtractor().apply {
                setDataSource(tempAudio.absolutePath)
            }
        } else if (probe.hasAudio) {
            audioExtractor = MediaExtractor().apply {
                setDataSource(context, input, null)
            }
            audioPtsOffsetUs = -trimStartMs * 1000
        }
        audioExtractor?.let { extractor ->
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    audioTrackFormat = format
                    break
                }
            }
            if (audioTrackFormat == null) {
                extractor.release()
                audioExtractor = null
            } else if (!needsMix && trimStartMs > 0) {
                extractor.seekTo(
                    trimStartMs * 1000,
                    MediaExtractor.SEEK_TO_CLOSEST_SYNC,
                )
            }
        }

        val videoExtractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var renderer: GlFilterRenderer? = null
        var muxer: MediaMuxer? = null
        try {
            videoExtractor.setDataSource(context, input, null)
            var videoTrack = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val format = videoExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    videoFormat = format
                    break
                }
            }
            val sourceFormat = videoFormat ?: throw IllegalStateException(
                L10n.t("这个视频没有视频轨，换一个视频"),
            )
            videoExtractor.selectTrack(videoTrack)
            if (trimStartMs > 0) {
                videoExtractor.seekTo(
                    trimStartMs * 1000,
                    MediaExtractor.SEEK_TO_PREVIOUS_SYNC,
                )
            }

            val encodeFormat = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, outWidth, outHeight,
            ).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                val bitRate = (outWidth.toLong() * outHeight * 4)
                    .coerceIn(1_000_000L, 4_000_000L).toInt()
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            encoder = MediaCodec.createEncoderByType(
                MediaFormat.MIMETYPE_VIDEO_AVC,
            )
            encoder!!.configure(
                encodeFormat, null, null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            val encoderSurface = encoder!!.createInputSurface()
            encoder!!.start()

            val stickerBitmap = if (hasSticker) {
                renderStickerBitmap(spec.stickerText.trim())
            } else {
                null
            }
            renderer = GlFilterRenderer(
                encoderSurface = encoderSurface,
                outputWidth = outWidth,
                outputHeight = outHeight,
                filterParams = VideoFilters.params(
                    spec.filterIndex, spec.beauty,
                ),
                sticker = stickerBitmap,
                stickerPosition = spec.stickerPosition,
                bakeRotation = bakeRotation,
            )
            stickerBitmap?.recycle()
            renderer!!.surfaceTexture.setDefaultBufferSize(
                probe.width, probe.height,
            )

            decoder = MediaCodec.createDecoderByType(probe.videoMime)
            decoder!!.configure(
                sourceFormat, renderer!!.decoderSurface, null, 0,
            )
            decoder!!.start()

            muxer = MediaMuxer(
                output.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            if (bakeRotation == 0 && probe.rotation != 0) {
                muxer!!.setOrientationHint(probe.rotation)
            }
            var audioTrackIndex = -1
            if (audioTrackFormat != null) {
                audioTrackIndex = muxer!!.addTrack(audioTrackFormat!!)
            }
            var videoTrackIndex = -1
            var muxerStarted = false
            val pendingAudio = mutableListOf<Triple<ByteArray, Long, Int>>()
            val audioBuffer = ByteBuffer.allocate(512 * 1024)
            var audioDone = audioExtractor == null

            fun writeAudioSample(bytes: ByteArray, ptsUs: Long, flags: Int) {
                if (audioTrackIndex < 0) return
                if (!muxerStarted) {
                    pendingAudio.add(Triple(bytes, ptsUs, flags))
                    return
                }
                val info = MediaCodec.BufferInfo().apply {
                    offset = 0
                    size = bytes.size
                    presentationTimeUs = ptsUs
                    this.flags = flags
                }
                muxer!!.writeSampleData(
                    audioTrackIndex, ByteBuffer.wrap(bytes), info,
                )
            }

            /** 把 pts 不晚于 [upToUs] 的音频样本交错写入。 */
            fun pumpAudio(upToUs: Long) {
                val extractor = audioExtractor ?: return
                while (!audioDone) {
                    val ptsUs = extractor.sampleTime
                    if (ptsUs < 0) {
                        audioDone = true
                        break
                    }
                    val adjustedPts = ptsUs + audioPtsOffsetUs
                    if (adjustedPts > upToUs) break
                    if (ptsUs > trimEndMs * 1000 && !needsMix) {
                        audioDone = true
                        break
                    }
                    val size = extractor.readSampleData(audioBuffer, 0)
                    if (size < 0) {
                        audioDone = true
                        break
                    }
                    if (adjustedPts >= -200_000) {
                        val bytes = ByteArray(size)
                        audioBuffer.position(0)
                        audioBuffer.get(bytes)
                        val flags = if (
                            extractor.sampleFlags and
                            MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        ) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                        writeAudioSample(
                            bytes, maxOf(0L, adjustedPts), flags,
                        )
                    }
                    extractor.advance()
                }
            }

            val encoderInfo = MediaCodec.BufferInfo()
            fun drainEncoder(endOfStream: Boolean): Boolean {
                while (true) {
                    val index = encoder!!.dequeueOutputBuffer(
                        encoderInfo, if (endOfStream) 10_000 else 0,
                    )
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            videoTrackIndex =
                                muxer!!.addTrack(encoder!!.outputFormat)
                            muxer!!.start()
                            muxerStarted = true
                            for ((bytes, pts, flags) in pendingAudio) {
                                writeAudioSample(bytes, pts, flags)
                            }
                            pendingAudio.clear()
                        }
                        index >= 0 -> {
                            val buffer = encoder!!.getOutputBuffer(index)
                            if (buffer != null && encoderInfo.size > 0 &&
                                encoderInfo.flags and
                                MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                                muxerStarted
                            ) {
                                buffer.position(encoderInfo.offset)
                                buffer.limit(
                                    encoderInfo.offset + encoderInfo.size,
                                )
                                muxer!!.writeSampleData(
                                    videoTrackIndex, buffer, encoderInfo,
                                )
                            }
                            val eos = encoderInfo.flags and
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            encoder!!.releaseOutputBuffer(index, false)
                            if (eos) return true
                        }
                        else -> return false
                    }
                }
            }

            var inputDone = false
            var outputDone = false
            var wroteFrame = false
            var stallIterations = 0
            val decoderInfo = MediaCodec.BufferInfo()
            val spanUs = maxOf(1L, (trimEndMs - trimStartMs) * 1000)
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                // 解码卡死兜底：长时间无帧产出明示失败，不无限转。
                if (++stallIterations > 3000) {
                    throw IllegalStateException(
                        L10n.t("视频处理超时（解码无响应），换个视频或去掉效果再试"),
                    )
                }
                if (!inputDone) {
                    val inputIndex = decoder!!.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val buffer = decoder!!.getInputBuffer(inputIndex)
                        val ptsUs = videoExtractor.sampleTime
                        val size = if (buffer == null || ptsUs < 0 ||
                            ptsUs > trimEndMs * 1000
                        ) {
                            -1
                        } else {
                            videoExtractor.readSampleData(buffer, 0)
                        }
                        if (size < 0) {
                            decoder!!.queueInputBuffer(
                                inputIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            decoder!!.queueInputBuffer(
                                inputIndex, 0, size, maxOf(0L, ptsUs), 0,
                            )
                            videoExtractor.advance()
                        }
                    }
                }
                val outputIndex = decoder!!.dequeueOutputBuffer(
                    decoderInfo, 10_000,
                )
                when {
                    outputIndex >= 0 -> {
                        val ptsUs = decoderInfo.presentationTimeUs
                        val inRange = ptsUs >= trimStartMs * 1000 &&
                            ptsUs <= trimEndMs * 1000
                        val render = inRange && decoderInfo.size > 0
                        decoder!!.releaseOutputBuffer(outputIndex, render)
                        if (render) {
                            stallIterations = 0
                            renderer!!.awaitFrame()
                            val adjustedPts =
                                maxOf(0L, ptsUs - trimStartMs * 1000)
                            renderer!!.drawFrame(adjustedPts)
                            wroteFrame = true
                            pumpAudio(adjustedPts)
                            onProgress(
                                (0.05f + 0.9f *
                                    (adjustedPts.toFloat() / spanUs))
                                    .coerceIn(0f, 0.98f),
                            )
                        }
                        drainEncoder(false)
                        if (decoderInfo.flags and
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        ) {
                            encoder!!.signalEndOfInputStream()
                            var drainRetries = 0
                            while (!drainEncoder(true) &&
                                drainRetries < 200
                            ) {
                                drainRetries += 1
                            }
                            outputDone = true
                        }
                    }
                    outputIndex ==
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    else -> drainEncoder(false)
                }
            }
            pumpAudio(Long.MAX_VALUE)
            if (!wroteFrame) {
                throw IllegalStateException(
                    L10n.t("裁剪范围里没有视频内容，调整裁剪再试"),
                )
            }
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            renderer?.release()
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            videoExtractor.release()
        }
    } finally {
        runCatching { audioExtractor?.release() }
        tempAudio.delete()
    }
}

// ---------------- 音乐库（本地音乐 + 免版权占位明示） ----------------

data class LocalMusic(
    val title: String,
    val artist: String,
    val durationMs: Long,
    val uri: Uri,
)

private fun queryLocalMusic(context: Context): List<LocalMusic> {
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.DURATION,
    )
    val result = mutableListOf<LocalMusic>()
    runCatching {
        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            null,
            "${MediaStore.Audio.Media.TITLE} ASC",
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media._ID,
            )
            val titleCol = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media.TITLE,
            )
            val artistCol = cursor.getColumnIndex(
                MediaStore.Audio.Media.ARTIST,
            )
            val durationCol = cursor.getColumnIndex(
                MediaStore.Audio.Media.DURATION,
            )
            while (cursor.moveToNext() && result.size < 300) {
                val id = cursor.getLong(idCol)
                result.add(
                    LocalMusic(
                        title = cursor.getString(titleCol)
                            ?: L10n.t("未知歌曲"),
                        artist = if (artistCol >= 0) {
                            cursor.getString(artistCol) ?: ""
                        } else {
                            ""
                        },
                        durationMs = if (durationCol >= 0) {
                            cursor.getLong(durationCol)
                        } else {
                            0L
                        },
                        uri = ContentUris.withAppendedId(collection, id),
                    ),
                )
            }
        }
    }
    return result
}

private fun formatDurationText(durationMs: Long): String {
    if (durationMs <= 0) return ""
    val totalSec = durationMs / 1000
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

/**
 * 音乐库入口：本地音乐列表（可试听、点选作配乐）+
 * 从文件选择 + 免版权曲目区（暂无内置曲目，明示不假装）。
 */
@Composable
fun MusicLibraryDialog(
    onDismiss: () -> Unit,
    onPick: (Uri, String) -> Unit,
) {
    val context = LocalContext.current
    var musicList by remember { mutableStateOf<List<LocalMusic>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var previewUri by remember { mutableStateOf<Uri?>(null) }
    val playerRef = remember { mutableStateOf<MediaPlayer?>(null) }
    fun hasAudioPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_MEDIA_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
    var permissionGranted by remember { mutableStateOf(hasAudioPermission()) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionGranted = granted || hasAudioPermission()
        if (permissionGranted) {
            musicList = queryLocalMusic(context)
            loaded = true
        }
    }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            var name = L10n.t("本地音乐")
            runCatching {
                context.contentResolver.query(
                    uri, null, null, null, null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(
                            android.provider.OpenableColumns.DISPLAY_NAME,
                        )
                        if (index >= 0) {
                            cursor.getString(index)?.let { name = it }
                        }
                    }
                }
            }
            onPick(uri, name)
        }
    }
    LaunchedEffect(permissionGranted) {
        if (permissionGranted && !loaded) {
            musicList = queryLocalMusic(context)
            loaded = true
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { playerRef.value?.stop() }
            runCatching { playerRef.value?.release() }
            playerRef.value = null
        }
    }
    fun togglePreview(music: LocalMusic) {
        if (previewUri == music.uri) {
            runCatching { playerRef.value?.pause() }
            previewUri = null
            return
        }
        runCatching {
            playerRef.value?.release()
            playerRef.value = MediaPlayer().apply {
                setDataSource(context, music.uri)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { previewUri = null }
                prepareAsync()
            }
            previewUri = music.uri
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("🎵 音乐库 · 选配乐")) },
        text = {
            Column {
                Text(
                    L10n.t("选一首作视频配乐，发布时和原声混音写入成片；音乐比视频短会自动循环。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.65f),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    L10n.t("本地音乐"),
                    fontWeight = FontWeight.Bold,
                    color = socialAccentTextColor(),
                )
                Spacer(Modifier.height(6.dp))
                when {
                    !permissionGranted -> Column {
                        Text(
                            L10n.t("还没给读取音乐的权限，授权后能列出手机里的歌；也可以直接从文件选择。"),
                            style = MaterialTheme.typography.caption,
                        )
                        Spacer(Modifier.height(8.dp))
                        SocialPrimaryButton(
                            text = L10n.t("允许读取本地音乐"),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (Build.VERSION.SDK_INT >=
                                Build.VERSION_CODES.TIRAMISU
                            ) {
                                permissionLauncher.launch(
                                    Manifest.permission.READ_MEDIA_AUDIO,
                                )
                            }
                        }
                    }
                    loaded && musicList.isEmpty() -> Text(
                        L10n.t("手机里没找到本地音乐文件，可从文件选择一首。"),
                        style = MaterialTheme.typography.caption,
                    )
                    else -> LazyColumn(
                        modifier = Modifier.heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(musicList, key = { it.uri.toString() }) { music ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(socialInsetColor())
                                    .border(
                                        1.dp, socialBorderColor(),
                                        RoundedCornerShape(12.dp),
                                    )
                                    .clickable {
                                        onPick(music.uri, music.title)
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        music.title,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                    Text(
                                        listOf(
                                            music.artist,
                                            formatDurationText(music.durationMs),
                                        ).filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        style = MaterialTheme.typography.caption,
                                        color = MaterialTheme.colors.onSurface
                                            .copy(alpha = 0.6f),
                                        maxLines = 1,
                                    )
                                }
                                TextButton(
                                    onClick = { togglePreview(music) },
                                ) {
                                    Text(
                                        if (previewUri == music.uri) {
                                            L10n.t("⏸ 暂停")
                                        } else {
                                            L10n.t("▶ 试听")
                                        },
                                        color = socialAccentTextColor(),
                                    )
                                }
                                Text(
                                    L10n.t("选用"),
                                    color = AppColors.roseStrong,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SocialPrimaryButton(
                    text = L10n.t("从文件选择音乐"),
                    modifier = Modifier.fillMaxWidth(),
                ) { filePicker.launch("audio/*") }
                Spacer(Modifier.height(14.dp))
                Text(
                    L10n.t("免版权曲目"),
                    fontWeight = FontWeight.Bold,
                    color = socialAccentTextColor(),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    L10n.t("暂无内置免版权曲目：目前没有可合法内置的曲目文件，不拿占位歌名糊弄。先用上方本地音乐作配乐；以后有了免版权曲目会在这里列出。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.65f),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(L10n.t("取消"), color = socialAccentTextColor())
            }
        },
    )
}

// ---------------- 编辑器弹窗 ----------------

/**
 * 视频编辑器：裁剪时长 / 滤镜 / 美颜 / 贴纸文字 / 配乐。
 * 点「应用编辑」由发布页立即处理写入成片（带进度），
 * 不是只改预览。
 */
@Composable
fun VideoEditorDialog(
    durationMs: Long?,
    initialSpec: VideoEditSpec,
    onDismiss: () -> Unit,
    onApply: (VideoEditSpec) -> Unit,
) {
    val totalSec = ((durationMs ?: 0L) / 1000f).coerceAtLeast(1f)
    var startSec by remember {
        mutableStateOf(initialSpec.trimStartMs / 1000f)
    }
    var endSec by remember {
        mutableStateOf(
            (initialSpec.trimEndMs ?: durationMs ?: 0L) / 1000f,
        )
    }
    var filterIndex by remember { mutableStateOf(initialSpec.filterIndex) }
    var beauty by remember { mutableStateOf(initialSpec.beauty) }
    var stickerText by remember { mutableStateOf(initialSpec.stickerText) }
    var stickerPosition by remember {
        mutableStateOf(initialSpec.stickerPosition)
    }
    var musicUri by remember { mutableStateOf(initialSpec.musicUri) }
    var musicName by remember { mutableStateOf(initialSpec.musicName) }
    var musicVolume by remember { mutableStateOf(initialSpec.musicVolume) }
    var originalVolume by remember {
        mutableStateOf(initialSpec.originalVolume)
    }
    var showMusicLibrary by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("✂️ 编辑视频")) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    L10n.tp(
                        L10n.t("裁剪时长（全长 "),
                        formatDurationText(durationMs ?: 0L)
                            .ifBlank { "?" },
                        L10n.t("）"),
                    ),
                    fontWeight = FontWeight.Bold,
                    color = socialAccentTextColor(),
                )
                Text(
                    L10n.tp(
                        L10n.t("开始 "),
                        formatDurationText((startSec * 1000).toLong()),
                        L10n.t(" · 结束 "),
                        formatDurationText((endSec * 1000).toLong()),
                        L10n.t(" · 保留 "),
                        formatDurationText(
                            ((endSec - startSec).coerceAtLeast(0f) * 1000)
                                .toLong(),
                        ),
                    ),
                    style = MaterialTheme.typography.caption,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L10n.t("开始"), fontSize = 12.sp)
                    Slider(
                        value = startSec,
                        onValueChange = {
                            startSec = it.coerceIn(
                                0f, maxOf(0f, endSec - 0.5f),
                            )
                        },
                        valueRange = 0f..totalSec,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L10n.t("结束"), fontSize = 12.sp)
                    Slider(
                        value = endSec,
                        onValueChange = {
                            endSec = it.coerceIn(
                                minOf(totalSec, startSec + 0.5f), totalSec,
                            )
                        },
                        valueRange = 0f..totalSec,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    L10n.t("滤镜（写入成片）"),
                    fontWeight = FontWeight.Bold,
                    color = socialAccentTextColor(),
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    VideoFilters.names.forEachIndexed { index, name ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (filterIndex == index) {
                                        socialSelectedColor()
                                    } else {
                                        socialInsetColor()
                                    },
                                )
                                .border(
                                    1.dp, socialBorderColor(),
                                    RoundedCornerShape(50),
                                )
                                .clickable { filterIndex = index }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(name, fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            L10n.t("✨ 美颜"),
                            fontWeight = FontWeight.Bold,
                            color = socialAccentTextColor(),
                        )
                        Text(
                            L10n.t("磨皮提亮，处理时写入成片"),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.6f),
                        )
                    }
                    Switch(
                        checked = beauty,
                        onCheckedChange = { beauty = it },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    L10n.t("贴纸文字"),
                    fontWeight = FontWeight.Bold,
                    color = socialAccentTextColor(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = stickerText,
                    onValueChange = { stickerText = it.take(30) },
                    placeholder = {
                        Text(L10n.t("写一句贴在画面上，可加表情，如：生日快乐 🎂"))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                if (stickerText.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            L10n.t("底部"), L10n.t("中间"), L10n.t("顶部"),
                        ).forEachIndexed { index, name ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (stickerPosition == index) {
                                            socialSelectedColor()
                                        } else {
                                            socialInsetColor()
                                        },
                                    )
                                    .border(
                                        1.dp, socialBorderColor(),
                                        RoundedCornerShape(50),
                                    )
                                    .clickable { stickerPosition = index }
                                    .padding(
                                        horizontal = 12.dp, vertical = 6.dp,
                                    ),
                            ) {
                                Text(name, fontSize = 13.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    L10n.t("🎵 配乐"),
                    fontWeight = FontWeight.Bold,
                    color = socialAccentTextColor(),
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        musicName.ifBlank { L10n.t("还没选配乐") },
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    TextButton(onClick = { showMusicLibrary = true }) {
                        Text(
                            L10n.t("音乐库"),
                            color = socialAccentTextColor(),
                        )
                    }
                    if (musicUri != null) {
                        TextButton(onClick = {
                            musicUri = null
                            musicName = ""
                        }) {
                            Text(
                                L10n.t("去掉"),
                                color = AppColors.roseStrong,
                            )
                        }
                    }
                }
                if (musicUri != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(L10n.t("音乐音量"), fontSize = 12.sp)
                        Slider(
                            value = musicVolume,
                            onValueChange = { musicVolume = it },
                            valueRange = 0f..1f,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${(musicVolume * 100).toInt()}%",
                            fontSize = 12.sp,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(L10n.t("原声音量"), fontSize = 12.sp)
                        Slider(
                            value = originalVolume,
                            onValueChange = { originalVolume = it },
                            valueRange = 0f..1f,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${(originalVolume * 100).toInt()}%",
                            fontSize = 12.sp,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    L10n.t("点「应用编辑」立即处理并写入成片（长视频要等一会儿，进度会显示）；不点应用直接发布时也会先按这里的设置处理再上传。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.6f),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onApply(
                    VideoEditSpec(
                        trimStartMs = (startSec * 1000).toLong(),
                        trimEndMs = if (endSec >= totalSec - 0.05f) {
                            null
                        } else {
                            (endSec * 1000).toLong()
                        },
                        filterIndex = filterIndex,
                        beauty = beauty,
                        stickerText = stickerText.trim(),
                        stickerPosition = stickerPosition,
                        musicUri = musicUri,
                        musicName = musicName,
                        musicVolume = musicVolume,
                        originalVolume = originalVolume,
                    ),
                )
            }) {
                Text(
                    L10n.t("应用编辑"),
                    color = AppColors.roseStrong,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(L10n.t("取消"), color = socialAccentTextColor())
            }
        },
    )
    if (showMusicLibrary) {
        MusicLibraryDialog(
            onDismiss = { showMusicLibrary = false },
            onPick = { uri, name ->
                musicUri = uri
                musicName = name
                showMusicLibrary = false
            },
        )
    }
}
