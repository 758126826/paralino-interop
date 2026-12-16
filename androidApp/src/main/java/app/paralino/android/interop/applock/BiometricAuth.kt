package app.paralino.android.interop.applock

import app.paralino.android.utils.L10n

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/**
 * 系统生物识别认证封装：只调框架 [BiometricPrompt]（API 28+，minSdk 29
 * 无需为类本身做守卫），不新增 AndroidX 生物识别库 依赖。
 *
 * 铁律：人脸/指纹只能走系统弹窗。系统只回成功/失败/错误码，应用拿不到
 * 任何生物特征数据；禁止自采人脸模板、禁止用相机自研识别、禁止无障碍/
 * 悬浮窗仿冒系统弹窗。本类不接触相机与传感器。
 *
 * 接入前置：AndroidManifest 须声明普通权限
 * `android.permission.USE_BIOMETRIC`（安装时授予，无运行时弹窗）。
 * 本阶段只新增本包文件，权限声明由接入方在清单中补上（见 APPLOCK.md）。
 *
 * 版本与组合限制（框架 API 的硬约束，已在实现中做守卫）：
 * - `setAllowedAuthenticators(...)` 与 `BiometricManager.canAuthenticate(Int)`
 *   是 API 30+；API 29 只能用 `setDeviceCredentialAllowed(Boolean)` +
 *   无参 `canAuthenticate()`（两者 API 30 起标记 deprecated）。
 * - `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` 组合要求 API 30+；
 *   API 29 的 setDeviceCredentialAllowed(true) 等价于「弱生物识别或设备
 *   凭据」，无法在 API 29 上强制强生物识别（Class 3）——这是框架限制，
 *   API 29 设备上弹窗可能接受弱人脸（Class 2）。产品若要求全版本强
 *   生物识别，只能在 API 29 上禁用生物识别解锁、回退密码/图案。
 * - 允许设备凭据兜底时不能再设负按钮（系统已提供「使用锁屏密码」入口），
 *   同时设置会抛 IllegalArgumentException；本类自动二选一。
 * - CryptoObject 与 DEVICE_CREDENTIAL 不能组合：设备凭据无法解锁绑
 *   认证的 Keystore 密钥。传入 cryptoObject 时本类强制关闭设备凭据兜底，
 *   只允许强生物识别（API 30+）；API 29 上绑认证密钥本身也只认强生物
 *   识别授权，弱生物识别即使弹窗通过也解不开 Cipher。
 *
 * 强生物识别优先：API 30+ 一律请求 BIOMETRIC_STRONG（指纹/3D 人脸等
 * Class 3），不用 BIOMETRIC_WEAK。
 */
class BiometricAuth(context: Context) {

    private val appContext: Context = context.applicationContext

    /** 生物识别回调。所有回调都在主线程（Activity.mainExecutor）触发。 */
    interface Callback {
        /**
         * 认证成功。[cryptoObject] 为传入的 CryptoObject（未传时为 null
         * 或系统回传的同一对象）；严格模式下用其中的 Cipher 解包裹密钥，
         * 见 VaultKeyWrapper。默认 UI 门禁模式忽略该参数即可。
         */
        fun onSuccess(cryptoObject: BiometricPrompt.CryptoObject?)

        /**
         * 单次不匹配（手指没对上/脸没识别）。系统弹窗保持打开并可重试，
         * 这不是最终失败：不要关闭弹窗、不要计入密码错误次数，
         * 至多给一句轻提示。
         */
        fun onFailedAttempt()

        /**
         * 弹窗结束且未成功：用户取消、系统锁定、硬件错误等。
         *
         * @param code BiometricPrompt.BIOMETRIC_ERROR_* 错误码。
         * @param message 中文说明，可直接展示。
         * @param userCancelled true 表示用户主动取消/点了负按钮，
         * UI 应静默留在锁定页，不弹错误提示。
         */
        fun onError(code: Int, message: String, userCancelled: Boolean)
    }

    /**
     * 查询生物识别可用性。
     *
     * @param allowDeviceCredential 是否允许锁屏密码/PIN/图案兜底；
     * 为 true 时「未录入生物识别但已设锁屏凭据」也算 [BiometricAvailability.AVAILABLE]。
     */
    fun availability(allowDeviceCredential: Boolean): BiometricAvailability {
        val manager = appContext.getSystemService(BiometricManager::class.java)
            ?: return BiometricAvailability.UNKNOWN

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // API 30+：可指定强生物识别，并可与设备凭据组合查询。
            val authenticators = if (allowDeviceCredential) {
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            } else {
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            }
            return mapCanAuthenticate(manager.canAuthenticate(authenticators))
        }

        // API 29：无参 canAuthenticate 只反映（弱）生物识别状态，
        // 设备凭据是否已设置改查 KeyguardManager.isDeviceSecure。
        @Suppress("DEPRECATION")
        val biometricResult = mapCanAuthenticate(manager.canAuthenticate())
        if (biometricResult == BiometricAvailability.AVAILABLE) return biometricResult
        if (allowDeviceCredential && isDeviceSecure()) {
            return BiometricAvailability.AVAILABLE
        }
        if (allowDeviceCredential &&
            biometricResult == BiometricAvailability.NONE_ENROLLED &&
            !isDeviceSecure()
        ) {
            // 生物识别未录入且锁屏凭据也没设：两种兜底都没有。
            return BiometricAvailability.NO_DEVICE_CREDENTIAL
        }
        return biometricResult
    }

    /** 设备是否已设置锁屏密码/PIN/图案（设备凭据兜底的前提）。 */
    fun isDeviceSecure(): Boolean {
        val keyguard = appContext.getSystemService(KeyguardManager::class.java)
        return keyguard?.isDeviceSecure == true
    }

    /**
     * 拉起系统生物识别弹窗。须在主线程调用，[activity] 须处于前台。
     *
     * @param title 弹窗标题，如「解锁保存库」。
     * @param subtitle 副标题，如「验证指纹或人脸以继续」，可为 null。
     * @param allowDeviceCredential 允许锁屏凭据兜底；传 [cryptoObject]
     * 时被强制视为 false（见类注释组合限制）。
     * @param cryptoObject 严格模式下绑认证密钥的 Cipher 载体；默认模式传 null。
     * @param negativeButtonText 不允许设备凭据时的负按钮文案，如「取消」
     * 或「使用密码」（点了走 [Callback.onError]，code 为
     * BIOMETRIC_ERROR_NEGATIVE_BUTTON，UI 据此切到密码输入）。
     * @return 可用于主动取消弹窗的 [CancellationSignal]（如页面销毁时 cancel）。
     */
    fun authenticate(
        activity: Activity,
        title: String,
        subtitle: String? = null,
        allowDeviceCredential: Boolean = true,
        cryptoObject: BiometricPrompt.CryptoObject? = null,
        negativeButtonText: String = L10n.t("取消"),
        callback: Callback,
    ): CancellationSignal {
        val cancellationSignal = CancellationSignal()

        if (activity.isFinishing || activity.isDestroyed) {
            callback.onError(
                BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                L10n.t("页面已关闭，认证取消"),
                userCancelled = true,
            )
            return cancellationSignal
        }

        // CryptoObject 只能由强生物识别解锁，设备凭据兜底必须关闭。
        val deviceCredentialAllowed = allowDeviceCredential && cryptoObject == null
        val executor = activity.mainExecutor

        val builder = BiometricPrompt.Builder(activity)
            .setTitle(title)
        if (!subtitle.isNullOrBlank()) {
            builder.setSubtitle(subtitle)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // API 30+：强生物识别优先；组合设备凭据亦为 API 30+ 能力。
            val authenticators = if (deviceCredentialAllowed) {
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            } else {
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            }
            builder.setAllowedAuthenticators(authenticators)
        } else {
            // API 29：只能开关设备凭据，无法强制强生物识别（见类注释）。
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(deviceCredentialAllowed)
        }

        if (!deviceCredentialAllowed) {
            // 允许设备凭据时系统自带入口，再设负按钮会抛异常，故二选一。
            builder.setNegativeButton(negativeButtonText, executor) { _, _ ->
                // 实际结果经 onAuthenticationError(BIOMETRIC_ERROR_NEGATIVE_BUTTON)
                // 回调，这里无需处理；监听器仅为满足框架 API 要求。
            }
        }

        val prompt = builder.build()
        val authenticationCallback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(
                result: BiometricPrompt.AuthenticationResult,
            ) {
                callback.onSuccess(result.cryptoObject ?: cryptoObject)
            }

            override fun onAuthenticationFailed() {
                callback.onFailedAttempt()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                callback.onError(
                    code = errorCode,
                    message = errorMessage(errorCode, errString),
                    userCancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                        errorCode == ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                )
            }

            override fun onAuthenticationHelp(helpCode: Int, helpString: CharSequence) {
                // 传感器提示（如「手指移动太快」）由系统弹窗自行展示，
                // 应用无需处理；保留覆写仅为完整性。
            }
        }

        if (cryptoObject != null) {
            prompt.authenticate(
                cryptoObject,
                cancellationSignal,
                executor,
                authenticationCallback,
            )
        } else {
            prompt.authenticate(cancellationSignal, executor, authenticationCallback)
        }
        return cancellationSignal
    }

    /** BiometricManager.canAuthenticate 返回码 → [BiometricAvailability]。 */
    private fun mapCanAuthenticate(code: Int): BiometricAvailability = when (code) {
        BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricAvailability.NO_HARDWARE
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
            BiometricAvailability.HARDWARE_UNAVAILABLE
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
            BiometricAvailability.NONE_ENROLLED
        // 以下两个码 API 30+ 才可能返回；常量在编译期已内联，
        // API 29 运行时不会走到，引用本身安全。
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
            BiometricAvailability.SECURITY_UPDATE_REQUIRED
        else -> BiometricAvailability.UNKNOWN
    }

    companion object {
        /** 框架 BiometricPrompt 无此常量；负按钮错误码与 AndroidX 一致为 13。 */
        const val ERROR_NEGATIVE_BUTTON = 13

        /**
         * BiometricPrompt.BIOMETRIC_ERROR_* → 中文说明。
         * 系统 errString 可能是英文或厂商文案，仅在未知码时作兜底。
         */
        fun errorMessage(code: Int, systemMessage: CharSequence? = null): String = when (code) {
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                L10n.t("生物识别硬件暂时不可用，请稍后再试或使用密码")
            BiometricPrompt.BIOMETRIC_ERROR_UNABLE_TO_PROCESS ->
                L10n.t("未能识别，请重试")
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT ->
                L10n.t("认证超时，请重试")
            BiometricPrompt.BIOMETRIC_ERROR_NO_SPACE ->
                L10n.t("设备存储空间不足，无法完成认证")
            BiometricPrompt.BIOMETRIC_ERROR_CANCELED ->
                L10n.t("认证已取消")
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT ->
                L10n.t("尝试次数过多，生物识别已被系统暂时锁定，请稍后再试或使用密码")
            BiometricPrompt.BIOMETRIC_ERROR_VENDOR ->
                L10n.t("生物识别出现厂商错误，请重试或使用密码")
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT ->
                L10n.t("生物识别已被系统锁定，请先用锁屏密码解锁设备后再试")
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ->
                L10n.t("认证已取消")
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS ->
                L10n.t("尚未录入指纹或人脸，请先在系统设置中录入")
            BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT ->
                L10n.t("此设备没有生物识别硬件")
            ERROR_NEGATIVE_BUTTON ->
                L10n.t("已切换到其他解锁方式")
            BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL ->
                L10n.t("设备未设置锁屏密码、PIN 或图案")
            // API 30+ 错误码，常量编译期内联，旧系统不会返回。
            BiometricPrompt.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
                L10n.t("生物识别传感器需要安全更新后才能使用")
            else -> systemMessage?.toString()?.takeIf { it.isNotBlank() }
                ?: L10n.t("生物识别认证失败，请重试或使用密码")
        }
    }
}
