package app.paralino.android.interop.screen

import app.paralino.android.utils.L10n

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import app.paralino.android.interop.masking.MaskingGate
import app.paralino.android.interop.masking.MaskingSettings

/**
 * 屏幕共享发起控制器（被共享方一侧）。
 *
 * 时序（必须按此顺序，任一步失败都停止并记审计）：
 * 1. 收到对方 ConsentRequest(SCREEN_LIVE)，本机弹窗展示对方与理由，用户点同意；
 * 2. 本机签发 ConsentGrant 并经信令回传；
 * 3. 调用 [launchScreenCaptureConsent] 拉起系统 MediaProjection 弹窗；
 * 4. 用户在系统弹窗再次同意后，ActivityResult 回调里启动 [ScreenShareService]；
 * 5. 共享期间常驻通知可见，用户点停止或对方发 session.stop 都立即结束。
 *
 * Android 14+ 要求：每次会话重新走系统弹窗授权，授权结果 Intent 只能用一次，
 * 不得缓存、不得跨会话复用。本类因此不保存 resultCode/data。
 *
 * 用法（Activity）：
 * ```
 * private val screenShare = ScreenShareController(
 *     activity = this,
 *     onConsentDenied = { /* 记审计 REJECTED，通知对方 */ },
 * )
 * // 用户在应用内弹窗同意后：
 * screenShare.launchScreenCaptureConsent(peerDeviceId)
 * ```
 * Compose 中可用 rememberLauncherForActivityResult(StartActivityForResult()) 等价实现，
 * 契约 Intent 由 [createScreenCaptureIntent] 提供。
 *
 * 屏蔽（第五阶段）：实时帧经帧接收端打码挂钩处理（[LiveFrameMaskingHook]，
 * 节流见 [ScreenMaskingPolicy]）。[maskingGate] 可空注入：未注入且屏蔽启用
 * （默认）时 Service 丢弃全部帧（fail-closed），对方看到画面暂停提示，
 * 原文帧不进 WebRTC 视频轨；帧接收端还须声明 supportsMasking=true。
 */
class ScreenShareController(
    activity: AppCompatActivity,
    private val onConsentDenied: () -> Unit = {},
    private val onSharingStarted: (peerDeviceId: String) -> Unit = {},
    private val maskingGate: MaskingGate? = null,
    private val maskingSettingsProvider: (() -> MaskingSettings)? = null,
    private val foregroundPackageProvider: ForegroundPackageProvider? = null,
) {
    private var pendingPeerDeviceId: String? = null
    private val appContext: Context = activity.applicationContext

    private val launcher: ActivityResultLauncher<Intent> =
        activity.registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            val peerDeviceId = pendingPeerDeviceId
            pendingPeerDeviceId = null
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null && peerDeviceId != null) {
                val started = ScreenShareService.start(
                    appContext,
                    result.resultCode,
                    data,
                    peerDeviceId,
                )
                if (started) {
                    runCatching { onSharingStarted(peerDeviceId) }
                } else {
                    runCatching { onConsentDenied() }
                }
            } else {
                // 用户在系统弹窗拒绝：不启动任何采集，通知上层记审计并回对方。
                runCatching { onConsentDenied() }
            }
        }

    /** 拉起系统屏幕共享授权弹窗。必须在用户已在应用内弹窗同意之后调用。 */
    fun launchScreenCaptureConsent(peerDeviceId: String) {
        // 注入屏蔽依赖到 Service 运行时（只覆盖非空值，同 SingleShotCapture）。
        if (maskingGate != null) ScreenShareRuntime.maskingGate = maskingGate
        if (maskingSettingsProvider != null) {
            ScreenShareRuntime.maskingSettingsProvider = maskingSettingsProvider
        }
        if (foregroundPackageProvider != null) {
            ScreenShareRuntime.foregroundPackageProvider = foregroundPackageProvider
        }
        pendingPeerDeviceId = peerDeviceId
        runCatching {
            launcher.launch(createScreenCaptureIntent(appContext))
        }.onFailure {
            pendingPeerDeviceId = null
            runCatching { onConsentDenied() }
        }
    }

    fun stopSharing() {
        ScreenShareService.stop(appContext)
    }

    companion object {
        /**
         * 系统授权 Intent。Android 14+ 可选传 MediaProjectionConfig
         * 限定只共享单个应用窗口（createConfigForUserChoice /
         * createConfigForDefaultDisplay），接入时按产品决定；
         * 默认全屏共享时系统弹窗也会让用户选择。
         */
        fun createScreenCaptureIntent(context: Context): Intent {
            val manager =
                context.getSystemService(MediaProjectionManager::class.java)
                    ?: throw IllegalStateException(L10n.t("屏幕共享服务不可用（系统未提供）"))
            return manager.createScreenCaptureIntent()
        }
    }
}

/** Fragment 版本的等价注册说明：契约相同，只是 registerForActivityResult 挂在 Fragment 上。 */
fun Fragment.registerScreenCaptureLauncher(
    onResult: (resultCode: Int, data: Intent?) -> Unit,
): ActivityResultLauncher<Intent> =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onResult(result.resultCode, result.data)
    }
