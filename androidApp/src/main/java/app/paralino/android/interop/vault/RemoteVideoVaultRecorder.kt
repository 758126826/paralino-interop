package app.paralino.android.interop.vault

import app.paralino.android.utils.L10n

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/**
 * 远端画面录制器（阶段44-3 补接）：观看端把 WebRTC 远端视频轨的帧
 * 另挂一个 [VideoSink] 到这里，逐帧转 I420 后经 MediaCodec 编 H.264、
 * MediaMuxer 封 MP4，停录后由上层读文件字节加密存入保险库
 * （SCREEN_RECORD / CAMERA_RECORD 分类文件夹）。
 *
 * 此前状态：VaultRecorder 只有占位实现、RecordingToggle 无人嵌入、
 * 没有任何代码生产录制类条目——录制保存链路未接通。本类 + 会话层
 * start/stopVaultRecording + 观看页录制按钮把屏幕/摄像头画面录制接通。
 *
 * 诚实边界：
 * - 只录画面、不录声音：远端音频轨在 google-webrtc 里没有 sink 接口
 *   （由 ADM 直接播放），录声音需自研 ADM 播放采样旁路，未做；
 *   麦克风会话录音（AUDIO_RECORD）同样未接通，保险库音频文件夹
 *   目前不会有新条目。界面文案明示「录制画面（无声音）」。
 * - 屏蔽：录的是对方采集端发出的帧，本机不再二次打码。屏幕画面
 *   在源头已打码（整帧/区域屏蔽，见 masking 链路），录到的就是
 *   屏蔽后的画面；摄像头画面源头不打码（阶段44-5 诚实边界，
 *   见 masking/MASKING.md），摄像头录像即原文保存，界面/同意
 *   文案不得宣称摄像头录像已打码。
 * - 同意门禁不在本类：上层启动前必须核对 saveAllowed 与票据，
 *   入库时 FileVaultRepository 再强制复核（双重门禁，同 VaultRecorder
 *   契约）。未同意保存禁止创建/挂载本录制器。
 * - 单次最长 [MAX_DURATION_MS]（5 分钟），到时经 [onLimitReached]
 *   通知上层停录保存：保险库加密是整文件入内存（VaultCrypto
 *   ByteArray 口径），码率上限 1.6Mbps 下 5 分钟约 60MB，
 *   再长有内存风险；要更长须先把保险库改流式加密。
 * - 产物先写应用私有临时文件（上层传 cacheDir 下路径），入库成功
 *   或失败后上层删除明文临时文件，不进共享存储。
 *
 * 线程：onFrame 在 WebRTC 解码/渲染线程回调，stop 在上层线程调用，
 * 内部一把锁串行；回调（onError/onLimitReached）在锁外触发，
 * 上层可在回调里直接调 stop 保存，不死锁。
 */
class RemoteVideoVaultRecorder(
    private val outputFile: File,
    private val onError: (String) -> Unit,
    private val onLimitReached: () -> Unit,
) : VideoSink {

    /** 停录产物：文件 + 时长 + 帧数 + 画面尺寸（入库 detail 用）。 */
    data class Result(
        val file: File,
        val durationMs: Long,
        val frameCount: Int,
        val width: Int,
        val height: Int,
    )

    private val lock = Any()
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var muxerTrackIndex = -1
    private var muxerStarted = false
    private var encoderWidth = 0
    private var encoderHeight = 0
    private var firstFrameAtNs = 0L
    private var lastPtsUs = -1L
    private var lastAcceptedAtNs = 0L
    private var frameCount = 0
    private var stopped = false
    private var failed = false
    private var limitNotified = false

    val isRecording: Boolean
        get() = synchronized(lock) { !stopped && !failed }

    override fun onFrame(frame: VideoFrame) {
        var pendingError: String? = null
        var pendingLimit = false
        synchronized(lock) {
            if (stopped || failed) return
            try {
                val nowNs = System.nanoTime()
                if (firstFrameAtNs == 0L) {
                    // 首帧定编码尺寸（旋转后宽高，偶数化）；建编码器失败
                    // 直接报错停录，不假装在录。
                    initEncoderLocked(frame)
                    firstFrameAtNs = nowNs
                } else if (nowNs - firstFrameAtNs > MAX_DURATION_MS * 1_000_000L) {
                    if (!limitNotified) {
                        limitNotified = true
                        pendingLimit = true
                    }
                    return@synchronized
                }
                // 限帧：录制最高 20fps，超出的帧丢弃（观看不受影响）。
                if (frameCount > 0 &&
                    nowNs - lastAcceptedAtNs < MIN_FRAME_INTERVAL_NS
                ) {
                    return@synchronized
                }
                if (encodeFrameLocked(frame, nowNs)) {
                    lastAcceptedAtNs = nowNs
                    frameCount += 1
                }
                drainEncoderLocked(endOfStream = false)
            } catch (error: Throwable) {
                failed = true
                pendingError = L10n.tp(L10n.t("录制失败："), (error.message ?: error.javaClass.simpleName))
                releaseLocked(deleteOutput = true)
            }
        }
        pendingError?.let(onError)
        if (pendingLimit) onLimitReached()
    }

    /**
     * 停录并封口 MP4。无帧/已失败/重复调用返回 null（临时文件已删）；
     * 成功返回产物，上层入库后负责删临时明文文件。
     */
    fun stop(): Result? {
        synchronized(lock) {
            if (stopped) return null
            stopped = true
            if (failed || frameCount == 0 || codec == null) {
                releaseLocked(deleteOutput = true)
                return null
            }
            return try {
                signalEndOfStreamLocked()
                drainEncoderLocked(endOfStream = true)
                val durationMs = if (lastPtsUs > 0) lastPtsUs / 1000 else 0L
                val result = Result(
                    file = outputFile,
                    durationMs = durationMs,
                    frameCount = frameCount,
                    width = encoderWidth,
                    height = encoderHeight,
                )
                releaseLocked(deleteOutput = false)
                if (outputFile.isFile && outputFile.length() > 0L) {
                    result
                } else {
                    outputFile.delete()
                    null
                }
            } catch (error: Throwable) {
                releaseLocked(deleteOutput = true)
                null
            }
        }
    }

    /** 放弃录制（会话异常/未同意等）：释放并删临时文件，不入库。 */
    fun discard() {
        synchronized(lock) {
            if (stopped) return
            stopped = true
            releaseLocked(deleteOutput = true)
        }
    }

    private fun initEncoderLocked(frame: VideoFrame) {
        val rotated = frame.rotation == 90 || frame.rotation == 270
        val rawWidth = if (rotated) frame.buffer.height else frame.buffer.width
        val rawHeight = if (rotated) frame.buffer.width else frame.buffer.height
        // H.264 要求偶数尺寸：奇数边裁掉 1 像素。
        encoderWidth = rawWidth - rawWidth % 2
        encoderHeight = rawHeight - rawHeight % 2
        check(encoderWidth >= 16 && encoderHeight >= 16) {
            L10n.tp(L10n.t("画面尺寸异常 "), (rawWidth), "x", (rawHeight), L10n.t("，不能录制"))
        }
        val pixels = encoderWidth.toLong() * encoderHeight
        // 码率随分辨率走并封顶：720p 约 1.2Mbps，封顶 1.6Mbps
        // （5 分钟约 60MB，见类注释内存口径）。
        val bitRate = (pixels * 13 / 10).coerceIn(600_000L, 1_600_000L).toInt()
        val format = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC, encoderWidth, encoderHeight,
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, MAX_FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()
        muxer = MediaMuxer(
            outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            .apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
    }

    /** 编一帧；尺寸中途变化/编码器忙时丢帧返回 false，不报错停录。 */
    private fun encodeFrameLocked(frame: VideoFrame, nowNs: Long): Boolean {
        val activeCodec = codec ?: return false
        val rotated = frame.rotation == 90 || frame.rotation == 270
        val frameWidth = if (rotated) frame.buffer.height else frame.buffer.width
        val frameHeight = if (rotated) frame.buffer.width else frame.buffer.height
        if (frameWidth - frameWidth % 2 != encoderWidth ||
            frameHeight - frameHeight % 2 != encoderHeight
        ) {
            // 会话中切换清晰度/旋转方向导致尺寸变化：本段录制保持
            // 首帧尺寸，新尺寸帧丢弃（停录后重新录即按新尺寸）。
            return false
        }
        val inputIndex = activeCodec.dequeueInputBuffer(0)
        if (inputIndex < 0) return false
        val i420 = frame.buffer.toI420() ?: run {
            // 拿不到 I420（如纹理帧回读失败）：把空输入缓冲还回去丢帧，
            // 连续失败由上层看帧数/时长发现，不静默录黑屏文件。
            activeCodec.queueInputBuffer(inputIndex, 0, 0, ptsUs(nowNs), 0)
            return false
        }
        try {
            val image = runCatching { activeCodec.getInputImage(inputIndex) }
                .getOrNull()
            if (image != null) {
                copyI420ToImage(i420, frame.rotation, image)
            } else {
                val buffer = activeCodec.getInputBuffer(inputIndex)
                if (buffer == null) {
                    // 输入缓冲必须还回去，否则编码器输入池耗尽假死。
                    activeCodec.queueInputBuffer(inputIndex, 0, 0, ptsUs(nowNs), 0)
                    return false
                }
                copyI420ToNv12Buffer(i420, frame.rotation, buffer)
            }
        } finally {
            i420.release()
        }
        activeCodec.queueInputBuffer(
            inputIndex, 0, encoderWidth * encoderHeight * 3 / 2, ptsUs(nowNs), 0,
        )
        return true
    }

    private fun ptsUs(nowNs: Long): Long {
        val pts = (nowNs - firstFrameAtNs) / 1000
        // MediaMuxer 要求 PTS 严格递增。
        val monotonic = if (pts > lastPtsUs) pts else lastPtsUs + 1
        lastPtsUs = monotonic
        return monotonic
    }

    private fun signalEndOfStreamLocked() {
        val activeCodec = codec ?: return
        val deadline = System.nanoTime() + 2_000_000_000L
        while (System.nanoTime() < deadline) {
            val inputIndex = activeCodec.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) {
                activeCodec.queueInputBuffer(
                    inputIndex, 0, 0, ptsUs(System.nanoTime()),
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                return
            }
            drainEncoderLocked(endOfStream = false)
        }
    }

    private fun drainEncoderLocked(endOfStream: Boolean) {
        val activeCodec = codec ?: return
        val info = MediaCodec.BufferInfo()
        val deadline = System.nanoTime() + 3_000_000_000L
        while (true) {
            val outputIndex = activeCodec.dequeueOutputBuffer(
                info, if (endOfStream) 10_000 else 0,
            )
            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || System.nanoTime() > deadline) return
                }
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val activeMuxer = muxer ?: return
                    check(!muxerStarted) { L10n.t("编码器输出格式重复变化") }
                    muxerTrackIndex = activeMuxer.addTrack(activeCodec.outputFormat)
                    activeMuxer.start()
                    muxerStarted = true
                }
                outputIndex >= 0 -> {
                    val isConfig =
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val isEos =
                        info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (!isConfig && info.size > 0 && muxerStarted) {
                        val outputBuffer = activeCodec.getOutputBuffer(outputIndex)
                        if (outputBuffer != null) {
                            outputBuffer.position(info.offset)
                            outputBuffer.limit(info.offset + info.size)
                            muxer?.writeSampleData(muxerTrackIndex, outputBuffer, info)
                        }
                    }
                    activeCodec.releaseOutputBuffer(outputIndex, false)
                    if (isEos) return
                }
                else -> if (!endOfStream) return
            }
        }
    }

    private fun releaseLocked(deleteOutput: Boolean) {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        if (muxerStarted) runCatching { muxer?.stop() }
        runCatching { muxer?.release() }
        muxer = null
        muxerStarted = false
        muxerTrackIndex = -1
        if (deleteOutput) runCatching { outputFile.delete() }
    }

    // ------------------------------------------------------------ I420 拷贝

    /**
     * I420 → 编码器输入 Image。平面布局两种都兼容：三平面 I420
     * （pixelStride=1）与双平面 NV12（第二平面 UV 交织，pixelStride=2）。
     */
    private fun copyI420ToImage(
        i420: VideoFrame.I420Buffer,
        rotation: Int,
        image: android.media.Image,
    ) {
        val planes = image.planes
        val chromaWidth = encoderWidth / 2
        val chromaHeight = encoderHeight / 2
        copyPlane(
            src = i420.dataY, srcStride = i420.strideY,
            srcWidth = i420.width, srcHeight = i420.height,
            dest = planes[0].buffer.duplicate().apply { position(0) },
            destRowStride = planes[0].rowStride,
            destPixelStride = planes[0].pixelStride,
            destWidth = encoderWidth, destHeight = encoderHeight,
            rotation = rotation, destByteOffset = 0,
        )
        if (planes.size >= 3) {
            copyPlane(
                src = i420.dataU, srcStride = i420.strideU,
                srcWidth = (i420.width + 1) / 2, srcHeight = (i420.height + 1) / 2,
                dest = planes[1].buffer.duplicate().apply { position(0) },
                destRowStride = planes[1].rowStride,
                destPixelStride = planes[1].pixelStride,
                destWidth = chromaWidth, destHeight = chromaHeight,
                rotation = rotation, destByteOffset = 0,
            )
            copyPlane(
                src = i420.dataV, srcStride = i420.strideV,
                srcWidth = (i420.width + 1) / 2, srcHeight = (i420.height + 1) / 2,
                dest = planes[2].buffer.duplicate().apply { position(0) },
                destRowStride = planes[2].rowStride,
                destPixelStride = planes[2].pixelStride,
                destWidth = chromaWidth, destHeight = chromaHeight,
                rotation = rotation, destByteOffset = 0,
            )
        } else {
            // NV12：U 在偶数位、V 在奇数位（pixelStride 应为 2）。
            val uvPlane = planes[1]
            copyPlane(
                src = i420.dataU, srcStride = i420.strideU,
                srcWidth = (i420.width + 1) / 2, srcHeight = (i420.height + 1) / 2,
                dest = uvPlane.buffer.duplicate().apply { position(0) },
                destRowStride = uvPlane.rowStride,
                destPixelStride = uvPlane.pixelStride,
                destWidth = chromaWidth, destHeight = chromaHeight,
                rotation = rotation, destByteOffset = 0,
            )
            copyPlane(
                src = i420.dataV, srcStride = i420.strideV,
                srcWidth = (i420.width + 1) / 2, srcHeight = (i420.height + 1) / 2,
                dest = uvPlane.buffer.duplicate().apply { position(0) },
                destRowStride = uvPlane.rowStride,
                destPixelStride = uvPlane.pixelStride,
                destWidth = chromaWidth, destHeight = chromaHeight,
                rotation = rotation, destByteOffset = 1,
            )
        }
    }

    /** getInputImage 不可用时的兜底：按紧凑 NV12 布局写输入 ByteBuffer。 */
    private fun copyI420ToNv12Buffer(
        i420: VideoFrame.I420Buffer,
        rotation: Int,
        buffer: ByteBuffer,
    ) {
        buffer.clear()
        copyPlane(
            src = i420.dataY, srcStride = i420.strideY,
            srcWidth = i420.width, srcHeight = i420.height,
            dest = buffer, destRowStride = encoderWidth, destPixelStride = 1,
            destWidth = encoderWidth, destHeight = encoderHeight,
            rotation = rotation, destByteOffset = 0,
        )
        val uvOffset = encoderWidth * encoderHeight
        val uvBuffer = buffer.duplicate().apply { position(uvOffset) }
        // copyPlane 以 dest 相对 0 写：用 slice 把 UV 区当独立平面。
        val uvSlice = uvBuffer.slice()
        copyPlane(
            src = i420.dataU, srcStride = i420.strideU,
            srcWidth = (i420.width + 1) / 2, srcHeight = (i420.height + 1) / 2,
            dest = uvSlice, destRowStride = encoderWidth, destPixelStride = 2,
            destWidth = encoderWidth / 2, destHeight = encoderHeight / 2,
            rotation = rotation, destByteOffset = 0,
        )
        copyPlane(
            src = i420.dataV, srcStride = i420.strideV,
            srcWidth = (i420.width + 1) / 2, srcHeight = (i420.height + 1) / 2,
            dest = uvSlice, destRowStride = encoderWidth, destPixelStride = 2,
            destWidth = encoderWidth / 2, destHeight = encoderHeight / 2,
            rotation = rotation, destByteOffset = 1,
        )
    }

    /**
     * 单平面拷贝并按 [rotation]（0/90/180/270，顺时针）旋转。
     * dest 尺寸已偶数化，可能比旋转后源尺寸小 1 像素（裁边）。
     * rotation=0 且像素步长 1 时整行批量拷（屏幕帧常见路径）。
     */
    private fun copyPlane(
        src: ByteBuffer,
        srcStride: Int,
        srcWidth: Int,
        srcHeight: Int,
        dest: ByteBuffer,
        destRowStride: Int,
        destPixelStride: Int,
        destWidth: Int,
        destHeight: Int,
        rotation: Int,
        destByteOffset: Int,
    ) {
        val srcView = src.duplicate().apply { position(0) }
        if (rotation == 0 && destPixelStride == 1 && destByteOffset == 0) {
            val row = ByteArray(destWidth)
            for (y in 0 until destHeight) {
                srcView.position(y * srcStride)
                srcView.get(row, 0, destWidth)
                dest.position(y * destRowStride)
                dest.put(row, 0, destWidth)
            }
            return
        }
        for (y in 0 until destHeight) {
            var destIndex = y * destRowStride + destByteOffset
            for (x in 0 until destWidth) {
                val srcX: Int
                val srcY: Int
                when (rotation) {
                    90 -> { srcX = y; srcY = srcHeight - 1 - x }
                    180 -> { srcX = srcWidth - 1 - x; srcY = srcHeight - 1 - y }
                    270 -> { srcX = srcWidth - 1 - y; srcY = x }
                    else -> { srcX = x; srcY = y }
                }
                if (srcX in 0 until srcWidth && srcY in 0 until srcHeight) {
                    dest.put(destIndex, srcView.get(srcY * srcStride + srcX))
                }
                destIndex += destPixelStride
            }
        }
    }

    companion object {
        /** 单次录制最长 5 分钟，到时自动停录保存（内存口径见类注释）。 */
        const val MAX_DURATION_MS: Long = 5 * 60 * 1000L
        private const val MAX_FPS = 20
        private const val MIN_FRAME_INTERVAL_NS = 1_000_000_000L / MAX_FPS
    }
}
