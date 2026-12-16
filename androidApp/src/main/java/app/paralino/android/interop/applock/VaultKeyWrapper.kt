package app.paralino.android.interop.applock

import app.paralino.android.utils.L10n

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 主密钥包裹方案（可选二次包裹，默认不启用、不改变现有保存路径）。
 *
 * 现状（默认模式，仅 UI 门禁）：
 * - vault 文件由 vault.KeystoreVaultCrypto 加密，Keystore 密钥别名
 *   interop_vault_key，AES-256-GCM，setUserAuthenticationRequired(false)。
 * - 不绑认证的原因：已同意会话在后台保存时应用未必在前台解锁，
 *   密钥若绑生物识别，后台落盘会失败。访问控制靠应用锁 UI 门禁 +
 *   应用私有目录 + 审计。保存写入与查看解锁分离，见 AppLockModels 注释。
 * - 本文件不触碰 interop_vault_key，不改变上述路径。
 *
 * 严格模式（可选，本文件提供骨架，未接入）：
 * - 另生成随机 32 字节数据密钥 DEK，由 DEK 加密文件（需 vault 层新增
 *   「外部 DEK」版 VaultCrypto 实现，本阶段不改 vault 代码）。
 * - DEK 本身不明文落盘，只存包裹后的 [WrappedKey]，两种包裹并存：
 *   1. 密码包裹：密码经 PBKDF2（参数同 CredentialStore）派生 KEK，
 *      AES-256-GCM 包裹 DEK。作为兜底必须存在：生物识别录入变更会
 *      使绑认证密钥失效，没有密码包裹就会永久丢数据。
 *   2. 生物识别包裹：独立 Keystore 密钥（别名 [BIOMETRIC_KEY_ALIAS]，
 *      setUserAuthenticationRequired(true)、每次使用都须强生物识别、
 *      录入变更即失效），经 BiometricPrompt 的 CryptoObject 授权后
 *      用其 Cipher 包裹/解包裹 DEK。系统只回成功/失败，应用不接触
 *      生物特征数据（铁律，同 BiometricAuth）。
 * - 取舍（启用前必须由产品确认，不能默认打开）：
 *   * 收益：绕过 UI 门禁也拿不到 DEK，未解锁状态下密文不可解，
 *     防「拿到应用私有目录文件即可离线解密」这一层。
 *   * 代价：锁定状态下 DEK 不在内存，后台保存无法加密新文件。
 *     可选缓解：(a) 解锁期间把 DEK 缓存在内存、锁定时清零，后台保存
 *     在锁定期间排队或失败——可能丢已同意保存的内容；
 *     (b) 后台先用现有 interop_vault_key 加密暂存，解锁后转加密为
 *     DEK——实现复杂且暂存期强度回落到默认模式。
 *     两者都改变现有保存语义，故严格模式只能作为用户显式开启的选项，
 *     并在开启界面写清「锁定期间后台保存可能延迟/失败」。
 *   * 密码遗忘且生物识别失效（换指纹录入、传感器损坏）时数据不可
 *     恢复，这是严格模式的固有结果，开启前必须明示。
 *
 * 解锁方式变更时的重包裹流程（严格模式下）：
 * 1. 先用任一现有方式解出 DEK（旧密码包裹，或生物识别 CryptoObject）。
 * 2. 用新方式重新包裹 DEK，得到新 [WrappedKey] 并持久化。
 * 3. 确认新包裹可解（可选自检：立即解一次比对）后，再删除旧包裹；
 *    任一步失败保留旧包裹，避免把自己锁在外面。
 * 4. 关闭生物识别解锁时删除生物识别包裹并删除 [BIOMETRIC_KEY_ALIAS]
 *    密钥（[DefaultVaultKeyWrapper.deleteBiometricKey]）；
 *    关闭应用锁/退回默认模式时须先解出 DEK 并把文件转回
 *    interop_vault_key 加密，再删全部包裹——该迁移不在本阶段范围。
 *
 * 接入步骤（将来启用严格模式时）：
 * 1. vault 层新增接受外部 DEK 的 VaultCrypto 实现，默认仍用现有实现。
 * 2. 设置页开启严格模式时：生成 DEK → 密码包裹 +（可选）生物识别
 *    包裹 → 持久化 WrappedKey 存储串 → 文件转加密。
 * 3. 解锁流程：密码路径走 [VaultKeyWrapper.unwrapWithPassword]；
 *    生物识别路径先取 [VaultKeyWrapper.biometricUnwrapCipher]，
 *    包进 BiometricPrompt.CryptoObject 交 BiometricAuth.authenticate
 *    （allowDeviceCredential 必须为 false，见 BiometricAuth 组合限制），
 *    成功回调里用授权后的 Cipher 调 [VaultKeyWrapper.unwrapWithBiometric]。
 * 4. lock() 时清零内存中的 DEK；后台保存按上面取舍选定的策略处理。
 */

/** DEK 的包裹方式。 */
enum class WrapMethod {
    PASSWORD,
    BIOMETRIC,
}

/**
 * 包裹后的数据密钥（可落盘：其中只有盐/IV/密文，无明文密钥材料）。
 *
 * 字段含 ByteArray，故不用 data class（其 equals/hashCode 对数组按引用，
 * 易误用）；需要比对时自行用 MessageDigest.isEqual。
 * [salt] 仅密码包裹有值；[iv] 为 AES-GCM 的 12 字节 IV；
 * [ciphertext] 为 GCM 密文+认证标签。
 */
class WrappedKey(
    val method: WrapMethod,
    /** 包裹算法标识，预留迁移（如将来 KEK 改 Argon2id）。 */
    val algo: String,
    val salt: ByteArray?,
    val iv: ByteArray,
    val ciphertext: ByteArray,
) {
    /** 序列化为单行存储串：v1|方式|算法|盐Base64或-|IV Base64|密文Base64。 */
    fun toStorageString(): String = listOf(
        STORAGE_VERSION,
        method.name,
        algo,
        salt?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: "-",
        Base64.encodeToString(iv, Base64.NO_WRAP),
        Base64.encodeToString(ciphertext, Base64.NO_WRAP),
    ).joinToString("|")

    /** 清零内部字节数组（删除包裹或不再使用时调用）。 */
    fun clear() {
        salt?.fill(0)
        iv.fill(0)
        ciphertext.fill(0)
    }

    companion object {
        private const val STORAGE_VERSION = "v1"

        /** 解析 [toStorageString] 的产物；格式不合规抛 IllegalArgumentException。 */
        fun fromStorageString(value: String): WrappedKey {
            val parts = value.split("|")
            require(parts.size == 6 && parts[0] == STORAGE_VERSION) {
                L10n.t("包裹密钥存储串格式不受支持")
            }
            val method = WrapMethod.entries.firstOrNull { it.name == parts[1] }
                ?: throw IllegalArgumentException(L10n.tp(L10n.t("包裹方式不受支持："), (parts[1])))
            return WrappedKey(
                method = method,
                algo = parts[2],
                salt = if (parts[3] == "-") null
                else Base64.decode(parts[3], Base64.NO_WRAP),
                iv = Base64.decode(parts[4], Base64.NO_WRAP),
                ciphertext = Base64.decode(parts[5], Base64.NO_WRAP),
            )
        }
    }
}

/**
 * 数据密钥包裹接口。所有方法均为阻塞调用（含慢哈希/Keystore 操作），
 * 在后台线程执行；生物识别两步（取 Cipher → 系统弹窗授权 → 用 Cipher）
 * 中间须经 BiometricAuth，见文件头接入步骤。
 *
 * 清零约定：入参 password CharArray 所有权转移给实现，返回前清零；
 * 返回的 DEK ByteArray 由调用方保管，锁定/用完时清零。
 */
interface VaultKeyWrapper {

    /** 生成随机 32 字节数据密钥（严格模式首次开启时）。 */
    fun generateDataKey(): ByteArray

    /** 用密码派生 KEK 包裹 [dataKey]。不修改 [dataKey] 本身。 */
    fun wrapWithPassword(dataKey: ByteArray, password: CharArray): WrappedKey

    /**
     * 用密码解包裹。
     * @throws AEADBadTagException 密码错误或包裹数据被篡改（两者不区分，
     * 避免给猜测者额外信息）。失败次数应计入 CredentialStore 同一限流，
     * 由上层在调用前查 lockoutRemainingMs、失败后走密码验证失败路径，
     * 不能让包裹解包成为绕过限流的离线猜测入口——注意：拿到包裹串的
     * 攻击者本就可离线猜密码，强度靠 PBKDF2 迭代与密码本身，见 APPLOCK.md。
     */
    fun unwrapWithPassword(wrapped: WrappedKey, password: CharArray): ByteArray

    /**
     * 取生物识别包裹用的加密 Cipher（尚未授权）。
     * 调用方把它包进 BiometricPrompt.CryptoObject 拉起系统弹窗，
     * 成功后用同一 Cipher 调 [wrapWithBiometric]。
     * @throws KeyPermanentlyInvalidatedException 生物识别录入已变更，
     * 旧密钥失效；须改走密码包裹解出 DEK 后重新包裹。
     */
    fun biometricWrapCipher(): Cipher

    /** 用已授权的 [cipher] 包裹 [dataKey]。不修改 [dataKey] 本身。 */
    fun wrapWithBiometric(dataKey: ByteArray, cipher: Cipher): WrappedKey

    /**
     * 取生物识别解包裹用的解密 Cipher（尚未授权，IV 取自 [wrapped]）。
     * 后续步骤同 [biometricWrapCipher]，成功后调 [unwrapWithBiometric]。
     * @throws KeyPermanentlyInvalidatedException 同 [biometricWrapCipher]。
     */
    fun biometricUnwrapCipher(wrapped: WrappedKey): Cipher

    /**
     * 用已授权的 [cipher] 解包裹。
     * @throws AEADBadTagException 包裹数据被篡改或密钥不匹配。
     */
    fun unwrapWithBiometric(wrapped: WrappedKey, cipher: Cipher): ByteArray
}

/**
 * [VaultKeyWrapper] 的可运行实现骨架：密码包裹用 PBKDF2+AES-256-GCM，
 * 生物识别包裹用绑认证的 Keystore AES-256-GCM 密钥。
 * 默认模式下本类不会被调用；它不触碰 vault 的 interop_vault_key。
 */
class DefaultVaultKeyWrapper : VaultKeyWrapper {

    private val secureRandom = SecureRandom()

    override fun generateDataKey(): ByteArray =
        ByteArray(DATA_KEY_LENGTH_BYTES).also { secureRandom.nextBytes(it) }

    override fun wrapWithPassword(dataKey: ByteArray, password: CharArray): WrappedKey {
        try {
            val salt = Pbkdf2.newSalt(secureRandom)
            val kek = Pbkdf2.derive(password, salt, Pbkdf2.DEFAULT_ITERATIONS)
            try {
                val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(kek, KeyProperties.KEY_ALGORITHM_AES),
                    GCMParameterSpec(TAG_LENGTH_BITS, iv),
                )
                return WrappedKey(
                    method = WrapMethod.PASSWORD,
                    algo = Pbkdf2.ALGO_ID,
                    salt = salt,
                    iv = iv,
                    ciphertext = cipher.doFinal(dataKey),
                )
            } finally {
                kek.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    override fun unwrapWithPassword(wrapped: WrappedKey, password: CharArray): ByteArray {
        try {
            require(wrapped.method == WrapMethod.PASSWORD) { L10n.t("不是密码包裹") }
            require(wrapped.algo == Pbkdf2.ALGO_ID) { L10n.tp(L10n.t("包裹算法不受支持："), (wrapped.algo)) }
            val salt = requireNotNull(wrapped.salt) { L10n.t("密码包裹缺少盐") }
            // 迭代次数与 CredentialStore 新记录一致；若将来调整默认值，
            // 须把迭代数写入 WrappedKey（新增字段并升存储串版本），
            // 否则旧包裹将解不开——调整前先做这一步。
            val kek = Pbkdf2.derive(password, salt, Pbkdf2.DEFAULT_ITERATIONS)
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(kek, KeyProperties.KEY_ALGORITHM_AES),
                    GCMParameterSpec(TAG_LENGTH_BITS, wrapped.iv),
                )
                return cipher.doFinal(wrapped.ciphertext)
            } finally {
                kek.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * 换密码重包裹：旧密码解出 DEK → 新密码包裹 → 清零 DEK。
     * 新包裹持久化成功前不要删旧包裹（见文件头流程）。
     * 两个密码数组都会被清零。
     */
    fun rewrapPassword(
        wrapped: WrappedKey,
        oldPassword: CharArray,
        newPassword: CharArray,
    ): WrappedKey {
        val dataKey = unwrapWithPassword(wrapped, oldPassword)
        try {
            return wrapWithPassword(dataKey, newPassword)
        } finally {
            dataKey.fill(0)
        }
    }

    override fun biometricWrapCipher(): Cipher {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // 绑认证密钥：init 可先行，doFinal 须等系统弹窗授权该 Cipher。
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateBiometricKey())
        return cipher
    }

    override fun wrapWithBiometric(dataKey: ByteArray, cipher: Cipher): WrappedKey {
        val iv = cipher.iv ?: throw IllegalStateException(L10n.t("包裹 Cipher 无 IV"))
        return WrappedKey(
            method = WrapMethod.BIOMETRIC,
            algo = BIOMETRIC_ALGO_ID,
            salt = null,
            iv = iv.copyOf(),
            ciphertext = cipher.doFinal(dataKey),
        )
    }

    override fun biometricUnwrapCipher(wrapped: WrappedKey): Cipher {
        require(wrapped.method == WrapMethod.BIOMETRIC) { L10n.t("不是生物识别包裹") }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getExistingBiometricKey(),
            GCMParameterSpec(TAG_LENGTH_BITS, wrapped.iv),
        )
        return cipher
    }

    override fun unwrapWithBiometric(wrapped: WrappedKey, cipher: Cipher): ByteArray {
        require(wrapped.method == WrapMethod.BIOMETRIC) { L10n.t("不是生物识别包裹") }
        return cipher.doFinal(wrapped.ciphertext)
    }

    /**
     * 删除生物识别包裹密钥（关闭生物识别解锁/重置严格模式时）。
     * 删除后已有生物识别包裹永久不可解，调用前须确认密码包裹可用。
     */
    fun deleteBiometricKey() {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (keyStore.containsAlias(BIOMETRIC_KEY_ALIAS)) {
            keyStore.deleteEntry(BIOMETRIC_KEY_ALIAS)
        }
    }

    @Synchronized
    private fun getOrCreateBiometricKey(): SecretKey {
        loadBiometricKey()?.let { return it }
        val builder = KeyGenParameterSpec.Builder(
            BIOMETRIC_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            // 与 interop_vault_key 相反：此密钥专为严格模式而绑认证。
            .setUserAuthenticationRequired(true)
            // 生物识别录入变更（新增指纹等）后密钥失效，防他人录入后解锁；
            // 失效后靠密码包裹兜底并重新包裹（见文件头）。
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // API 30+：每次使用都须强生物识别（超时 0 = 逐次授权），
            // 不接受设备凭据授权此密钥。
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG,
            )
        } else {
            // API 29：有效期 -1 表示每次使用都须生物识别授权。
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE_PROVIDER,
        )
        generator.init(builder.build())
        return generator.generateKey()
    }

    private fun getExistingBiometricKey(): SecretKey =
        loadBiometricKey() ?: throw IllegalStateException(
            L10n.t("生物识别包裹密钥不存在，请改用密码解锁后重新设置"),
        )

    private fun loadBiometricKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val entry = keyStore.getEntry(BIOMETRIC_KEY_ALIAS, null)
            as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    companion object {
        /** 严格模式生物识别包裹密钥别名（与 vault 的 interop_vault_key 互不干扰）。 */
        const val BIOMETRIC_KEY_ALIAS: String = "interop_applock_wrap_key"

        private const val BIOMETRIC_ALGO_ID = "keystore-aes256-gcm-biometric"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val DATA_KEY_LENGTH_BYTES = 32
        private const val IV_LENGTH_BYTES = 12
        private const val TAG_LENGTH_BITS = 128
    }
}
