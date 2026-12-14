package app.paralino.android.interop.vault

/**
 * 保存库应用锁门禁：打开 vault 界面/查看已保存内容前，UI 层先过此锁。
 *
 * 接入点说明（本文件不引入任何生物识别依赖）：
 * - 生物识别/PIN 验证在 UI 层用 AndroidX BiometricPrompt 完成（需接入时评估
 *   androidx.biometric 依赖，当前 androidApp 未引入）；验证成功后 UI 调用实现类的
 *   unlock()，失败/取消保持锁定，不展示任何条目内容（连标题/缩略图也不展示）。
 * - 退到后台、锁屏、或超时后 UI 应调用 [lock] 重新上锁。
 * - 锁是访问门禁，不是加密层：文件加密由 VaultCrypto 负责，密钥不绑用户认证
 *   （原因见 KeystoreVaultCrypto 注释）。两者不要互相替代。
 * - [isEnabled] 为 false 时 UI 可直接进入（用户未开启应用锁）；
 *   是否强制开启由产品策略决定，UI 设置页负责开关与 PIN 设置。
 */
interface VaultAppLock {
    /** 用户是否开启了应用锁。 */
    fun isEnabled(): Boolean

    /** 当前是否已解锁。未开启应用锁时恒为 true。 */
    fun isUnlocked(): Boolean

    /** 重新上锁（退后台/锁屏/超时时由 UI 调用）。 */
    fun lock()
}

/**
 * 内存实现骨架：状态只存进程内，进程被杀后回到锁定态（开启应用锁时），符合预期。
 * [enabled] 的持久化（用户设置）由上层设置存储负责，构造时注入当前值，
 * 设置变更时重建或通过 [setEnabled] 同步。
 */
class InMemoryVaultAppLock(enabled: Boolean = false) : VaultAppLock {

    @Volatile
    private var enabled: Boolean = enabled

    @Volatile
    private var unlocked: Boolean = !enabled

    override fun isEnabled(): Boolean = enabled

    override fun isUnlocked(): Boolean = !enabled || unlocked

    override fun lock() {
        unlocked = false
    }

    /** UI 层 BiometricPrompt/PIN 验证成功后调用。验证本身不在此实现。 */
    fun unlock() {
        unlocked = true
    }

    /** 用户在设置页开关应用锁时同步；关闭时视为已解锁，开启时立即上锁待验证。 */
    fun setEnabled(value: Boolean) {
        enabled = value
        unlocked = !value
    }
}
