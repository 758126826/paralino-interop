package app.paralino.android.interop.screen

import android.media.Image
import app.paralino.android.interop.billing.CaptureQuality
import app.paralino.android.interop.masking.MaskingGate
import app.paralino.android.interop.masking.MaskingSettings

/**
 * 屏幕帧接收接口：ScreenShareService 把 ImageReader 的帧交给 WebRTC 层。
 *
 * 约定：
 * - [onFrame] 在采集线程同步调用，实现必须在返回前完成拷贝/转换，
 *   不得持有 [Image] 引用（返回后 Service 会立即 close 它）。
 * - 实现应快速返回；处理不过来时丢帧，不要阻塞采集线程。
 * - 帧数据只能送往已授权会话的 WebRTC 视频轨，不得落盘或转发给第三方。
 * - 屏蔽（第五阶段）：帧在进入 WebRTC 视频轨前必须经打码挂钩
 *   （见 [LiveFrameMaskingHook] / [ScreenMaskingPolicy]）。能保证打码的
 *   实现把 [supportsMasking] 置 true；否则屏蔽启用时 Service 直接丢帧
 *   （fail-closed），原文帧不进视频轨。
 */
interface ScreenFrameSink {

    /**
     * 本实现是否已接入帧打码（每帧经 [LiveFrameMaskingHook] 或等价的
     * MaskingGate SCREEN_LIVE 路径，失败丢帧/整帧占位）。
     * 默认 false：未接入打码的旧实现不假装已屏蔽。
     */
    val supportsMasking: Boolean get() = false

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

    /**
     * 单帧截屏结果回调，由 SingleShotCapture 注册，截完即清空。
     * 第十一阶段结果含半屏预览 + 可选完整图密文（见 ScreenshotCaptureResult）。
     */
    @Volatile
    var singleShotCallback: ((Result<ScreenshotCaptureResult>) -> Unit)? = null

    /**
     * 本次截屏对方是否同意保存（ConsentGrant.saveAllowed）。
     * 未注入/判定失败一律 false：不生成完整图密文、不托管密钥，
     * 只发半屏预览。接入层须按本次会话票据注入，不得预置为 true。
     */
    @Volatile
    var screenshotSaveAllowedProvider: (() -> Boolean)? = null

    /**
     * 完整图密钥托管器（被截方直传 relay，见 ScreenshotKeyEscrower）。
     * 未注入时免费截屏只发半屏预览，不产无密钥密文。
     */
    @Volatile
    var screenshotKeyEscrower: ScreenshotKeyEscrower? = null

    /**
     * 截屏完整度提供者（第十阶段）：接入层以验签通过的请求方权益令牌
     * 判定（PaywallGate.captureQuality 口径）后注入。
     * 未注入/判定失败一律 HALF_FREE（免费半屏），绝不默认给完整图。
     */
    @Volatile
    var captureQualityProvider: (() -> CaptureQuality)? = null

    /**
     * 屏蔽门（A 组 masking/ 实现），截屏/实时帧发送前打码。
     * 可空注入：为 null 且屏蔽启用（默认）时 fail-closed——
     * 截屏失败报错不发送、实时帧丢弃，绝不发送原文。
     * 正式接入由 Koin 注入真实实现；骨架阶段由上层在启动会话前赋值。
     */
    @Volatile
    var maskingGate: MaskingGate? = null

    /**
     * 屏蔽设置读取（接 MaskingSettingsStore.load()）。
     * 未注入时按 [MaskingSettings] 默认值（启用屏蔽、fail-closed），
     * 不因设置没接上就默认关闭屏蔽。
     */
    @Volatile
    var maskingSettingsProvider: (() -> MaskingSettings)? = null

    /**
     * 前台包名提供者（敏感 App 判断用，只在本机决策，不发送不记日志）。
     * 未注入时 Service 用 [UsageStatsForegroundPackageProvider] 默认实现；
     * 无使用情况访问权限时返回 null，降级纯 OCR。
     */
    @Volatile
    var foregroundPackageProvider: ForegroundPackageProvider? = null

    /**
     * 屏蔽不可用导致实时帧被丢弃时回调（每会话至多一次），
     * 上层据此在状态条提示「屏蔽不可用，画面已暂停」并记审计，
     * 不要让对方只看到冻结画面却不知道原因。参数为原因文案（不含画面内容）。
     */
    @Volatile
    var onMaskingUnavailable: ((reason: String) -> Unit)? = null

    /** 当前屏蔽设置（未注入 provider 时为默认启用）。 */
    fun maskingSettings(): MaskingSettings =
        maskingSettingsProvider?.invoke() ?: MaskingSettings()
}
