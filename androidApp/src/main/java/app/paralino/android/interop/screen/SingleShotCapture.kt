package app.paralino.android.interop.screen

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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
 */
class SingleShotCapture(
    activity: AppCompatActivity,
) {
    private val appContext: Context = activity.applicationContext
    private var pendingPeerDeviceId: String? = null
    private var pendingCallback: ((Result<ByteArray>) -> Unit)? = null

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
                    Result.failure(SecurityException("用户未同意系统屏幕捕获授权")),
                )
            }
        }

    /**
     * 发起一次单帧截屏。调用前上层必须已完成应用内弹窗同意并签发 ConsentGrant。
     * [onResult] 返回 JPEG 字节或失败原因；成功后上层负责加密回传并记审计。
     */
    fun capture(peerDeviceId: String, onResult: (Result<ByteArray>) -> Unit) {
        check(pendingCallback == null) { "已有单帧截屏进行中" }
        pendingPeerDeviceId = peerDeviceId
        pendingCallback = onResult
        launcher.launch(ScreenShareController.createScreenCaptureIntent(appContext))
    }

    /** 协程版本：取消协程不会取消已拉起的系统弹窗，但结果会被丢弃。 */
    suspend fun captureSuspend(peerDeviceId: String): ByteArray =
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
