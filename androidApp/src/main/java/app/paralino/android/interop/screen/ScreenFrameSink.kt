package app.paralino.android.interop.screen

import android.media.Image

/**
 * 屏幕帧接收接口：ScreenShareService 把 ImageReader 的帧交给 WebRTC 层。
 *
 * 约定：
 * - [onFrame] 在采集线程同步调用，实现必须在返回前完成拷贝/转换，
 *   不得持有 [Image] 引用（返回后 Service 会立即 close 它）。
 * - 实现应快速返回；处理不过来时丢帧，不要阻塞采集线程。
 * - 帧数据只能送往已授权会话的 WebRTC 视频轨，不得落盘或转发给第三方。
 */
interface ScreenFrameSink {
    fun onFrame(image: Image, timestampNs: Long)

    /** 共享停止（用户点停止、系统收回授权、服务销毁）时回调。 */
    fun onStopped(reason: String?)
}

/**
 * Service 与上层之间的运行时注入点。
 * 正式接入时应改为 Koin 注入（见 INTEGRATION.md），
 * 这里用静态持有仅为骨架阶段避免改动现有 DI 文件。
 * 注意：不要把 MediaProjection 授权结果 Intent 存进这里跨会话复用——
 * Android 14+ 明确禁止，每次会话必须重新弹窗授权。
 */
object ScreenShareRuntime {
    @Volatile
    var frameSink: ScreenFrameSink? = null

    /** 共享开始/停止时回调上层写审计（双方各记一份）。 */
    @Volatile
    var onSharingStateChanged: ((sharing: Boolean, peerDeviceId: String?, reason: String?) -> Unit)? =
        null

    /** 单帧截屏结果回调（JPEG 字节），由 SingleShotCapture 注册，截完即清空。 */
    @Volatile
    var singleShotCallback: ((Result<ByteArray>) -> Unit)? = null
}
