package app.paralino.android.interop.applock

/**
 * 应用锁核心模型（第四阶段 A 组）。
 *
 * 与 vault 的关系（保存写入与查看解锁分离，务必不要混淆）：
 * - 本包只做「查看门禁」：打开保存库界面、查看/导出/删除已保存内容、修改应用锁设置前验人。
 * - 保存写入路径（已同意会话在后台把内容落盘，见 vault.KeystoreVaultCrypto，
 *   Keystore 别名 interop_vault_key、不绑生物识别）不经过本包、也不得被本包拦截：
 *   应用处于锁定态时后台保存照常写入加密文件，用户下次解锁后才能查看。
 *   若在保存路径上加 isUnlocked 检查，后台保存会静默失败，属于破坏现有流程。
 * - 因此默认模式是 UI 门禁，文件加密强度由 vault 层负责；可选的严格模式
 *   （密钥绑认证）见 VaultKeyWrapper.kt 的取舍说明，默认不启用。
 */

/** 解锁方式。PASSWORD 含数字 PIN 与字母密码（同一存储，见 CredentialStore）。 */
enum class UnlockMethod {
    PASSWORD,
    PATTERN,
    BIOMETRIC,
}

/** 自动上锁策略：应用退到后台后多久重新锁定。 */
enum class AutoLockPolicy {
    /** 一退后台立即锁定。 */
    IMMEDIATE,

    /** 后台满 1 分钟锁定。 */
    AFTER_1_MIN,

    /** 后台满 5 分钟锁定。 */
    AFTER_5_MIN,

    /** 不自动锁定，仅手动 lock() 或进程重启时锁定。 */
    MANUAL,
}

/**
 * 应用锁设置（持久化见 CredentialStore.kt 中的 AppLockSettingsStore）。
 *
 * 默认值取向：未开启；一旦开启，导出/删除/改设置默认要求二次验证，
 * 自动上锁默认退后台立即锁定——宁可多验一次，不默认放宽。
 */
data class AppLockSettings(
    /** 是否开启应用锁。false 时查看不设门禁（与 vault.VaultAppLock 语义一致）。 */
    val enabled: Boolean = false,
    /** 已启用的解锁方式集合；开启应用锁时至少应有一种可用方式。 */
    val methods: Set<UnlockMethod> = emptySet(),
    /** 自动上锁策略。 */
    val autoLock: AutoLockPolicy = AutoLockPolicy.IMMEDIATE,
    /** 导出已保存内容前是否要求新鲜的二次验证（即使当前已解锁）。 */
    val requireAuthForExport: Boolean = true,
    /** 删除已保存内容前是否要求新鲜的二次验证。 */
    val requireAuthForDelete: Boolean = true,
    /** 修改应用锁设置（开关、换密码/图案、改策略）前是否要求新鲜的二次验证。 */
    val requireAuthForSettingsChange: Boolean = true,
)

/** 需要二次验证判定（AppLockManager.requiresReauth）的敏感动作。 */
enum class SensitiveAction {
    EXPORT,
    DELETE,
    SETTINGS_CHANGE,
}

/**
 * 一次验证（密码/图案/生物识别接入后）的结果。
 *
 * 注意：生物识别的单次不匹配（手指没对上、脸没识别）由系统弹窗内部重试，
 * 不产生 [Failed]，也不计入密码错误次数；只有系统弹窗最终报错/取消才回
 * [Error]。密码/图案的 [Failed]/[LockedOut] 由 CredentialStore 的限流产生。
 */
sealed interface AuthResult {

    /** 验证成功。调用方（AppLockManager）据此置为已解锁。 */
    data object Success : AuthResult

    /**
     * 验证失败（密码/图案不对）。
     *
     * @param attemptsLeft 距离触发阶梯锁定的剩余尝试次数；为 0 表示下一次
     * 失败（或本次失败后）将进入锁定，详见 CredentialStore 限流阶梯。
     */
    data class Failed(val attemptsLeft: Int) : AuthResult

    /**
     * 处于限流锁定中，本次未做校验（即使输入正确也拒绝，防在线猜测）。
     *
     * @param remainingMs 距离可再次尝试的剩余毫秒数，UI 应据此倒计时并禁用输入。
     */
    data class LockedOut(val remainingMs: Long) : AuthResult

    /** 该解锁方式尚未设置（如未设密码就调用验证），UI 应引导去设置。 */
    data object NotConfigured : AuthResult

    /**
     * 系统/内部错误：生物识别弹窗报错、用户取消、存储读写异常等。
     *
     * @param message 可直接展示的中文说明。
     * @param code 可选的系统错误码（如 BiometricPrompt.BIOMETRIC_ERROR_*），
     * 供 UI 区分「用户取消」（静默回锁定页）与真错误（提示）。
     */
    data class Error(val message: String, val code: Int? = null) : AuthResult
}

/**
 * 生物识别可用性（BiometricAuth.availability 的返回值）。
 *
 * 铁律：人脸/指纹只能调系统 BiometricPrompt，系统只回成功/失败，
 * 应用拿不到任何生物特征数据；禁止自采人脸模板、禁止用相机自研识别。
 */
enum class BiometricAvailability {
    /** 可用：有硬件且已录入（若允许设备凭据兜底，含已设锁屏密码/PIN/图案）。 */
    AVAILABLE,

    /** 设备没有生物识别硬件。 */
    NO_HARDWARE,

    /** 硬件暂时不可用（如传感器被占用、系统暂时禁用）。 */
    HARDWARE_UNAVAILABLE,

    /** 有硬件但用户未录入指纹/人脸。 */
    NONE_ENROLLED,

    /** 允许设备凭据兜底时，设备未设置锁屏密码/PIN/图案。 */
    NO_DEVICE_CREDENTIAL,

    /** 传感器需要安全更新后才能用（API 30+ 系统返回）。 */
    SECURITY_UPDATE_REQUIRED,

    /** 当前请求的认证组合在本设备/API 级别不受支持。 */
    UNSUPPORTED,

    /** 状态未知（API 30+ 系统返回或无法判定），按不可用处理并回退密码/图案。 */
    UNKNOWN,
}
