package app.paralino.android.interop.camera

import app.paralino.android.utils.L10n

/**
 * 摄像头视频源接口层（仅抽象，未接真实采集）。
 *
 * TODO(接入时，二选一，不要同时引入两套)：
 * 1. org.webrtc 路线（与 webrtc/WebRtcPeer.kt 同一依赖，推荐）：
 *    引入 org.webrtc:google-webrtc 后，用 Camera2Capturer（或 Camera1Capturer 兜底）
 *    + SurfaceTextureHelper + VideoSource/VideoTrack 实现本接口，
 *    帧直接进 WebRTC 视频轨，不必经 [VideoFrameSink] 的字节拷贝；
 *    切换朝向用 VideoCapturer.switchCamera()，停止用 stopCapture()+dispose()。
 *    注意 WebRTC 的摄像头采集同样受系统 CAMERA 权限与系统摄像头指示器约束，
 *    接入时不得做任何绕过处理。
 * 2. CameraX 路线：引入 androidx.camera:camera-core/camera-camera2/camera-lifecycle 后，
 *    用 ImageAnalysis（OUTPUT_IMAGE_FORMAT_YUV_420_888）取帧转 I420 再喂 WebRTC
 *    的自定义 VideoCapturer，或用 Preview 的 SurfaceProvider 对接 SurfaceTextureHelper；
 *    切换朝向用 CameraSelector.DEFAULT_FRONT_CAMERA / DEFAULT_BACK_CAMERA 重新 bind。
 *
 * 在真实实现接入前，[PlaceholderVideoSource] 明确抛错，不假装已实现。
 * 本文件不引入任何新依赖。
 */

/** 采集参数。分辨率/帧率由上层按网络与设备能力决定，默认值仅为骨架占位。 */
data class VideoCaptureConfig(
    val width: Int = 1280,
    val height: Int = 720,
    val fps: Int = 30,
)

/**
 * 帧接收接口：采集实现把帧交给 WebRTC 层（与 screen/ScreenFrameSink 同约定）。
 *
 * 约定：
 * - [onVideoFrame] 在采集线程同步调用，[data] 为 NV21 字节（宽*高*3/2），
 *   实现必须在返回前完成拷贝/转换，不得持有 [data] 引用跨线程复用。
 * - 实现应快速返回；处理不过来时丢帧，不要阻塞采集线程。
 * - 帧数据只能送往已授权会话的 WebRTC 视频轨，不得落盘或转发给第三方。
 * - 若走 org.webrtc Camera2Capturer 直连视频轨路线，本接口可不使用，
 *   但停止/错误回调语义（[onStopped]/[onError]）仍须保留。
 */
interface VideoFrameSink {
    fun onVideoFrame(
        data: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        timestampNs: Long,
    )

    /** 采集停止（用户点停止、权限被收回、服务销毁）时回调。 */
    fun onStopped(reason: String?)

    /** 采集出错（摄像头被占用、硬件错误等）时回调，上层应结束会话并记审计。 */
    fun onError(error: Throwable)
}

/**
 * 一次摄像头共享的视频源。生命周期：start →（switchFacing）→ stop。
 * 任一方停止共享、票据过期、权限被收回时都必须调用 [stop]。
 */
interface VideoSource {

    val isRunning: Boolean

    /** 当前朝向；未启动时为 null。 */
    val currentFacing: CameraFacing?

    /**
     * 开始采集。调用前上层必须已完成：对方本次会话明确同意（票据校验通过）、
     * 系统 CAMERA 权限已授予、camera 类型前台服务已启动（见 CameraShareService）。
     * 本接口的实现不得自行绕过上述任一步。
     */
    fun start(facing: CameraFacing, config: VideoCaptureConfig, sink: VideoFrameSink)

    /**
     * 会话中切换前/后置。目标朝向的授权校验由 CameraShareController 在调用前完成；
     * 设备缺少目标朝向摄像头时应经 [VideoFrameSink.onError] 报告并保持原朝向，
     * 不要直接结束整个会话（除非上层决定停止）。
     */
    fun switchFacing(facing: CameraFacing)

    /** 停止采集并释放摄像头；重复调用应无副作用。 */
    fun stop()
}

/**
 * 占位实现：CameraX/org.webrtc 未接入前使用，start/switch 明确失败，
 * 避免上层误以为摄像头共享已可用。stop 为空操作，保证停止路径永远可走。
 */
class PlaceholderVideoSource : VideoSource {
    override val isRunning: Boolean = false
    override val currentFacing: CameraFacing? = null

    private fun notImplemented(): Nothing = throw NotImplementedError(
        L10n.t("摄像头采集未接入：需先引入 org.webrtc:google-webrtc（Camera2Capturer）") +
            L10n.t("或 CameraX 并实现 VideoSource，见本文件 TODO 与 INTEGRATION.md"),
    )

    override fun start(
        facing: CameraFacing,
        config: VideoCaptureConfig,
        sink: VideoFrameSink,
    ): Unit = notImplemented()

    override fun switchFacing(facing: CameraFacing): Unit = notImplemented()

    override fun stop() = Unit
}
