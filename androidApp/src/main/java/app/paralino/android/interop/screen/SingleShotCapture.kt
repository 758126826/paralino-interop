package app.paralino.android.interop.screen

import app.paralino.android.utils.L10n

import android.app.Activity
import app.paralino.android.interop.billing.CaptureQuality
import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import app.paralino.android.interop.masking.MaskingGate
import app.paralino.android.interop.masking.MaskingSettings
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 单帧截屏（SCREEN_CAPTURE）。
 *
 * 明确禁止的做法：不用无障碍服务截屏、不静默截屏、不复用旧授权。
 * 唯一路径：对方发起请求 → 本机弹窗同意 → 系统 MediaProjection 弹窗同意 →
 * 截一帧 → 立即停止 projection → JPEG 经端到端加密通道回传 → 双方记审计 CAPTURED。
 *
 * 实现复用 [ScreenShareService] 的单帧模式，因为 Android 14+ 要求
 * getMediaProjection() 前已有 mediaProjection 类型前台服务在运行；
 * 截帧期间同样有常驻通知提示。
 *
 * 屏蔽（第五阶段）：截到的帧在被看手机源头经 MaskingGate 打码后才编码回传
 * （见 ScreenShareService.maskAndEncodeScreenshot），原文不传输/不保存/不进日志。
 * 阶段45-A：截屏不收费，未付费也完整显示，不再左半马赛克；
 * [captureQualityProvider] 等旧注入参数仅兼容保留，不再生效。
 * 结果见 [ScreenshotCaptureResult]。
 * [maskingGate] 可空注入：未注入且屏蔽启用（默认）时 fail-closed——
 * 截屏失败报错、不发送任何画面；只有主人自己关闭屏蔽才发送未打码画面。
 */
class SingleShotCapture(
    activity: AppCompatActivity,
    private val maskingGate: MaskingGate? = null,
    private val maskingSettingsProvider: (() -> MaskingSettings)? = null,
    private val foregroundPackageProvider: ForegroundPackageProvider? = null,
    private val captureQualityProvider: (() -> CaptureQuality)? = null,
    private val saveAllowedProvider: (() -> Boolean)? = null,
    private val keyEscrower: ScreenshotKeyEscrower? = null,
) {
    private val appContext: Context = activity.applicationContext
    private var pendingPeerDeviceId: String? = null
    private var pendingCallback: ((Result<ScreenshotCaptureResult>) -> Unit)? = null

    private val launcher: ActivityResultLauncher<Intent> =
        activity.registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            val peerDeviceId = pendingPeerDeviceId
            val callback = pendingCallback
            pendingPeerDeviceId = null
            pendingCallback = null
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null &&
                peerDeviceId != null && callback != null
            ) {
                ScreenShareRuntime.singleShotCallback = callback
                ScreenShareService.captureOnce(appContext, result.resultCode, data, peerDeviceId)
            } else {
                callback?.invoke(
                    Result.failure(SecurityException(L10n.t("暂未同意系统屏幕捕获授权"))),
                )
            }
        }

    /**
     * 发起一次单帧截屏。调用前上层必须已完成应用内弹窗同意并签发 ConsentGrant。
     * [onResult] 返回截屏结果（敏感屏蔽后的完整图）或失败
     * 原因（含屏蔽不可用/打码失败的 fail-closed 失败，此时没有任何画面
     * 发出）；成功后上层负责加密回传并记审计，保存时带密文走保险库
     * saveWithFullImageCipher（saveAllowed=false 时结果必无密文）。
     */
    fun capture(
        peerDeviceId: String,
        onResult: (Result<ScreenshotCaptureResult>) -> Unit,
    ) {
        check(pendingCallback == null) { L10n.t("已有单帧截屏进行中") }
        // 注入屏蔽依赖到 Service 运行时（骨架阶段静态注入，正式版换 Koin）。
        // 只在传了非空值时覆盖，避免把实时共享已注入的 gate 冲掉。
        if (maskingGate != null) ScreenShareRuntime.maskingGate = maskingGate
        if (maskingSettingsProvider != null) {
            ScreenShareRuntime.maskingSettingsProvider = maskingSettingsProvider
        }
        if (foregroundPackageProvider != null) {
            ScreenShareRuntime.foregroundPackageProvider = foregroundPackageProvider
        }
        // 阶段45-A 截屏恒完整显示；旧注入参数兼容保留，不再生效。
        if (captureQualityProvider != null) {
            ScreenShareRuntime.captureQualityProvider = captureQualityProvider
        }
        // 保存同意只认本次票据；未注入时 Service 按未同意处理（不产密文）。
        if (saveAllowedProvider != null) {
            ScreenShareRuntime.screenshotSaveAllowedProvider = saveAllowedProvider
        }
        if (keyEscrower != null) {
            ScreenShareRuntime.screenshotKeyEscrower = keyEscrower
        }
        pendingPeerDeviceId = peerDeviceId
        pendingCallback = onResult
        launcher.launch(ScreenShareController.createScreenCaptureIntent(appContext))
    }

    /** 协程版本：取消协程不会取消已拉起的系统弹窗，但结果会被丢弃。 */
    suspend fun captureSuspend(peerDeviceId: String): ScreenshotCaptureResult =
        suspendCancellableCoroutine { continuation ->
            capture(peerDeviceId) { result ->
                if (!continuation.isActive) return@capture
                result.fold(
                    onSuccess = { continuation.resume(it) },
                    onFailure = { continuation.resumeWithException(it) },
                )
            }
        }
}
