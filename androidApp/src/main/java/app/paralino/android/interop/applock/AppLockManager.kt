package app.paralino.android.interop.applock

import app.paralino.android.utils.L10n

import android.app.Activity
import android.content.Context
import android.os.CancellationSignal
import android.os.SystemClock
import app.paralino.android.interop.vault.VaultAppLock

/**
 * 应用锁统一门面：实现 vault 的 [VaultAppLock] 接口，组合
 * [CredentialStore]（密码/图案校验与限流）、[BiometricAuth]（系统生物
 * 识别弹窗）与 [AppLockSettingsStore]（设置持久化）。
 *
 * 保存写入与查看解锁分离（与 vault 对接的铁律）：
 * - 本类只管「查看门禁」：打开保存库、查看/导出/删除内容、改应用锁
 *   设置前验人。vault 的保存写入路径（已同意会话后台落盘，
 *   KeystoreVaultCrypto / interop_vault_key 不绑生物识别）不查本类
 *   状态，锁定期间照常加密写入；接入方不得在保存路径上加 isUnlocked
 *   检查，否则后台保存会静默失败。
 * - UI 层职责：进入 vault 界面前查 [isEnabled]/[isUnlocked]，锁定时
 *   只展示锁定页（连标题/缩略图都不展示），验证成功后再展示内容；
 *   退后台/进前台时调 [onAppBackgrounded]/[onAppForegrounded]；
 *   敏感动作前查 [requiresReauth]。
 *
 * 状态语义：
 * - 进程重启默认锁定：解锁状态只存内存，构造时 unlocked=false；
 *   开启应用锁时新进程必须重新验证。设置与凭据、失败限流持久化，
 *   重启不能绕过限流（见 CredentialStore）。
 * - 未开启应用锁时 [isUnlocked] 恒为 true（与 VaultAppLock 约定一致）。
 * - 二次验证：已解锁不等于可做敏感动作。[requiresReauth] 按设置判定，
 *   且要求最近 [REAUTH_WINDOW_MS] 内有过成功验证（新鲜度），超时或
 *   刚 lock 过都要重新验。验证成功（任一方式）刷新新鲜度。
 * - methods 字段是 UI 呈现与启用意图；校验时以「凭据是否已配置」为准，
 *   即使 methods 标志与凭据存储不一致（如旧版本数据），已配置的密码/
 *   图案仍可解锁——避免标志丢失把机主锁在外面，安全性不降（仍须
 *   输入正确凭据并受限流约束）。
 *
 * 线程：unlockWithPassword/unlockWithPattern 含慢哈希，是阻塞调用，
 * 必须在后台线程执行，结果回主线程更新 UI；其余方法可主线程调用。
 * 入参 CharArray/IntArray 所有权转移给本类，返回前清零。
 */
class AppLockManager(
    context: Context,
    private val credentialStore: CredentialStore = CredentialStore(context),
    private val settingsStore: AppLockSettingsStore = AppLockSettingsStore(context),
    private val biometricAuth: BiometricAuth = BiometricAuth(context),
) : VaultAppLock {

    private val stateLock = Any()

    @Volatile
    private var settings: AppLockSettings = settingsStore.load()

    /** 内存解锁态；进程重启回到 false（开启应用锁时即锁定）。 */
    @Volatile
    private var unlocked: Boolean = false

    /** 最近一次成功验证的单调时钟时刻（elapsedRealtime），-1 表示无。 */
    @Volatile
    private var lastAuthenticatedAtMs: Long = -1L

    /** 最近一次退后台的单调时钟时刻，null 表示当前在前台/未记录。 */
    @Volatile
    private var backgroundedAtMs: Long? = null

    // ------------------------------------------------------------ VaultAppLock

    override fun isEnabled(): Boolean = settings.enabled

    override fun isUnlocked(): Boolean = !settings.enabled || unlocked

    override fun lock() {
        synchronized(stateLock) {
            unlocked = false
            lastAuthenticatedAtMs = -1L
        }
    }

    // ------------------------------------------------------------ 设置读取

    fun settings(): AppLockSettings = settings

    /**
     * 当前实际可用的解锁方式（供锁定页决定展示哪些入口）：
     * 密码/图案以凭据已配置为准；生物识别须已启用且系统可用
     * （含设备凭据兜底可用）。
     */
    fun availableMethods(): Set<UnlockMethod> {
        val result = mutableSetOf<UnlockMethod>()
        if (credentialStore.hasPassword()) result += UnlockMethod.PASSWORD
        if (credentialStore.hasPattern()) result += UnlockMethod.PATTERN
        if (UnlockMethod.BIOMETRIC in settings.methods &&
            biometricAuth.availability(allowDeviceCredential = true) ==
            BiometricAvailability.AVAILABLE
        ) {
            result += UnlockMethod.BIOMETRIC
        }
        return result
    }

    /** 限流锁定剩余毫秒数，锁定页进入时先查以禁用输入并倒计时。 */
    fun lockoutRemainingMs(): Long = credentialStore.lockoutRemainingMs()

    // ------------------------------------------------------------ 解锁验证

    /**
     * 用密码/PIN 解锁。阻塞调用，后台线程执行；入参会被清零。
     * 未开启应用锁时直接成功（仍清零入参）。
     */
    fun unlockWithPassword(password: CharArray): AuthResult {
        if (!settings.enabled) {
            password.fill('\u0000')
            return AuthResult.Success
        }
        return applyAuthResult(credentialStore.verifyPassword(password))
    }

    /** 用手势图案解锁。阻塞调用，后台线程执行；入参会被清零。 */
    fun unlockWithPattern(nodes: IntArray): AuthResult {
        if (!settings.enabled) {
            nodes.fill(0)
            return AuthResult.Success
        }
        return applyAuthResult(credentialStore.verifyPattern(nodes))
    }

    /**
     * 接入生物识别成功结果：UI 自行调 BiometricAuth 时，在其
     * onSuccess 回调里调本方法置为已解锁。系统弹窗已完成验人，
     * 这里只做状态落地，不再二次校验。
     */
    fun onBiometricSuccess(): AuthResult {
        markAuthenticated()
        return AuthResult.Success
    }

    /**
     * 接入生物识别错误结果：保持锁定，透传为 [AuthResult.Error]。
     * 单次不匹配（BiometricAuth.Callback.onFailedAttempt）不要调本方法，
     * 那时系统弹窗还开着。
     */
    fun onBiometricError(code: Int, message: String): AuthResult.Error =
        AuthResult.Error(message = message, code = code)

    /**
     * 便捷入口：直接拉起系统生物识别弹窗并把最终结果回调给 UI。
     * 单次不匹配不回调（弹窗保持打开）；成功/最终错误各回调一次，
     * 回调在主线程。返回的 [CancellationSignal] 可主动取消弹窗。
     *
     * 严格模式（CryptoObject）不走本入口，见 VaultKeyWrapper 接入步骤。
     */
    fun authenticateWithBiometric(
        activity: Activity,
        title: String,
        subtitle: String? = null,
        allowDeviceCredential: Boolean = true,
        negativeButtonText: String = L10n.t("取消"),
        onResult: (AuthResult) -> Unit,
    ): CancellationSignal = biometricAuth.authenticate(
        activity = activity,
        title = title,
        subtitle = subtitle,
        allowDeviceCredential = allowDeviceCredential,
        cryptoObject = null,
        negativeButtonText = negativeButtonText,
        callback = object : BiometricAuth.Callback {
            override fun onSuccess(
                cryptoObject: android.hardware.biometrics.BiometricPrompt.CryptoObject?,
            ) {
                onResult(onBiometricSuccess())
            }

            override fun onFailedAttempt() {
                // 系统弹窗内部重试中，不打扰 UI。
            }

            override fun onError(code: Int, message: String, userCancelled: Boolean) {
                onResult(onBiometricError(code, message))
            }
        },
    )

    // ------------------------------------------------------------ 设置与开关

    /**
     * 设置/更换密码。阻塞调用，后台线程执行；入参会被清零。
     * 已开启应用锁且设置要求二次验证时，须先在 [REAUTH_WINDOW_MS] 内
     * 验证成功，否则返回 [AuthResult.Error] 且不改动原凭据。
     * 设置成功后把 PASSWORD 记入 methods（不自动开启应用锁，
     * 开启走 [enable]，UI 流程：设凭据 → enable → 锁定页验证一次）。
     */
    fun setupPassword(password: CharArray): AuthResult {
        settingsChangeGate()?.let { gate ->
            password.fill('\u0000')
            return gate
        }
        return try {
            credentialStore.setPassword(password)
            addMethod(UnlockMethod.PASSWORD)
            markAuthenticated()
            AuthResult.Success
        } catch (e: IllegalArgumentException) {
            AuthResult.Error(e.message ?: L10n.t("密码不合规"))
        }
    }

    /** 设置/更换手势图案。约定同 [setupPassword]。 */
    fun setupPattern(nodes: IntArray): AuthResult {
        settingsChangeGate()?.let { gate ->
            nodes.fill(0)
            return gate
        }
        return try {
            credentialStore.setPattern(nodes)
            addMethod(UnlockMethod.PATTERN)
            markAuthenticated()
            AuthResult.Success
        } catch (e: IllegalArgumentException) {
            AuthResult.Error(e.message ?: L10n.t("图案不合规"))
        }
    }

    /**
     * 开启应用锁。须已有至少一种可用方式（已配置密码/图案，或生物识别
     * 已启用且系统可用），否则返回 [AuthResult.NotConfigured]，防止
     * 开启后无路可解。开启后立即上锁，用户须验证一次进入，
     * 与 vault.InMemoryVaultAppLock.setEnabled(true) 语义一致。
     */
    fun enable(): AuthResult {
        if (availableMethods().isEmpty()) return AuthResult.NotConfigured
        synchronized(stateLock) {
            settings = settings.copy(enabled = true)
            settingsStore.save(settings)
            unlocked = false
            lastAuthenticatedAtMs = -1L
        }
        return AuthResult.Success
    }

    /**
     * 关闭应用锁。已开启且要求二次验证时须先新鲜验证。
     * 凭据保留（再开启时可复用）；要连凭据一起清走 [clearCredentials]。
     */
    fun disable(): AuthResult {
        settingsChangeGate()?.let { return it }
        synchronized(stateLock) {
            settings = settings.copy(enabled = false)
            settingsStore.save(settings)
            unlocked = true
        }
        return AuthResult.Success
    }

    /**
     * 更新设置（自动上锁策略、二次验证开关、methods 等）。
     * 已开启且要求二次验证时须先新鲜验证；把 enabled 改为 true 时
     * 同样校验可用方式，校验不过返回 [AuthResult.NotConfigured]
     * 且不保存。由 true 改 false 等价于 [disable]（凭据保留）。
     */
    fun updateSettings(newSettings: AppLockSettings): AuthResult {
        settingsChangeGate()?.let { return it }
        if (newSettings.enabled && availableMethods().isEmpty() &&
            !(
                UnlockMethod.BIOMETRIC in newSettings.methods &&
                    biometricAuth.availability(allowDeviceCredential = true) ==
                    BiometricAvailability.AVAILABLE
                )
        ) {
            return AuthResult.NotConfigured
        }
        synchronized(stateLock) {
            val wasEnabled = settings.enabled
            settings = newSettings
            settingsStore.save(settings)
            when {
                !newSettings.enabled -> unlocked = true
                !wasEnabled && newSettings.enabled -> {
                    unlocked = false
                    lastAuthenticatedAtMs = -1L
                }
            }
        }
        return AuthResult.Success
    }

    /**
     * 清除全部凭据并关闭应用锁（重置应用锁）。已开启且要求二次验证时
     * 须先新鲜验证。清除后 methods 置空，重新使用须重新设置。
     * 注意：严格模式下清凭据前还须处理包裹密钥，见 VaultKeyWrapper。
     */
    fun clearCredentials(): AuthResult {
        settingsChangeGate()?.let { return it }
        credentialStore.clearPassword()
        credentialStore.clearPattern()
        synchronized(stateLock) {
            settings = settings.copy(enabled = false, methods = emptySet())
            settingsStore.save(settings)
            unlocked = true
            lastAuthenticatedAtMs = -1L
        }
        return AuthResult.Success
    }

    // ------------------------------------------------------------ 自动上锁与二次验证

    /**
     * 应用退到后台时由 UI/生命周期回调。记录单调时钟时刻；
     * 策略为 IMMEDIATE 时立即锁定。后台保存写入不受影响（见类注释）。
     */
    fun onAppBackgrounded() {
        backgroundedAtMs = SystemClock.elapsedRealtime()
        if (settings.enabled && settings.autoLock == AutoLockPolicy.IMMEDIATE) {
            lock()
        }
    }

    /**
     * 应用回到前台时调用：按自动上锁策略判定是否锁定。
     * @return true 表示当前处于锁定态，UI 应展示锁定页。
     */
    fun onAppForegrounded(): Boolean {
        val backgroundedAt = backgroundedAtMs
        backgroundedAtMs = null
        if (settings.enabled && backgroundedAt != null) {
            val awayMs = SystemClock.elapsedRealtime() - backgroundedAt
            val thresholdMs = when (settings.autoLock) {
                AutoLockPolicy.IMMEDIATE -> 0L
                AutoLockPolicy.AFTER_1_MIN -> 60_000L
                AutoLockPolicy.AFTER_5_MIN -> 5 * 60_000L
                AutoLockPolicy.MANUAL -> Long.MAX_VALUE
            }
            if (awayMs >= thresholdMs) lock()
        }
        return settings.enabled && !unlocked
    }

    /**
     * 敏感动作前判定是否需要新鲜的二次验证：
     * 未开启应用锁 → 不需要；该动作未开启二次验证且当前已解锁 → 不需要；
     * 当前锁定、或最近成功验证已超过 [REAUTH_WINDOW_MS] → 需要。
     * UI 拿到 true 后走任一解锁方式验证，成功（刷新新鲜度）再执行动作。
     */
    fun requiresReauth(action: SensitiveAction): Boolean {
        val current = settings
        if (!current.enabled) return false
        val requiredBySetting = when (action) {
            SensitiveAction.EXPORT -> current.requireAuthForExport
            SensitiveAction.DELETE -> current.requireAuthForDelete
            SensitiveAction.SETTINGS_CHANGE -> current.requireAuthForSettingsChange
        }
        if (!requiredBySetting && unlocked) return false
        if (!unlocked) return true
        val last = lastAuthenticatedAtMs
        if (last < 0L) return true
        return SystemClock.elapsedRealtime() - last > REAUTH_WINDOW_MS
    }

    // ------------------------------------------------------------ 内部

    /** 把校验结果落地为解锁状态；只有 Success 才解锁并刷新新鲜度。 */
    private fun applyAuthResult(result: AuthResult): AuthResult {
        if (result is AuthResult.Success) markAuthenticated()
        return result
    }

    private fun markAuthenticated() {
        synchronized(stateLock) {
            unlocked = true
            lastAuthenticatedAtMs = SystemClock.elapsedRealtime()
        }
    }

    /**
     * 改设置类操作（设凭据/开关/清凭据）的门禁：
     * 未开启应用锁时放行（首次设置）；已开启且要求二次验证时，
     * 须满足新鲜度，否则返回 Error。返回 null 表示放行。
     */
    private fun settingsChangeGate(): AuthResult.Error? {
        if (!settings.enabled) return null
        return if (requiresReauth(SensitiveAction.SETTINGS_CHANGE)) {
            AuthResult.Error(L10n.t("请先验证身份再修改应用锁设置"))
        } else {
            null
        }
    }

    private fun addMethod(method: UnlockMethod) {
        synchronized(stateLock) {
            if (method !in settings.methods) {
                settings = settings.copy(methods = settings.methods + method)
                settingsStore.save(settings)
            }
        }
    }

    companion object {
        /** 二次验证新鲜度窗口：成功验证后 60 秒内敏感动作免重复验证。 */
        const val REAUTH_WINDOW_MS: Long = 60_000L
    }
}
