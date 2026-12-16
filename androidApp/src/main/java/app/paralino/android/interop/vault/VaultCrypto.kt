package app.paralino.android.interop.vault

import app.paralino.android.utils.L10n

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * vault 文件加密接口。实现必须保证：同一明文两次加密结果不同（随机 IV），
 * 且密文被篡改时 decrypt 抛异常而不是返回脏数据（AEAD 认证）。
 */
interface VaultCrypto {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(cipher: ByteArray): ByteArray
}

/**
 * AES-256-GCM 实现，密钥存 AndroidKeyStore（别名 [KEY_ALIAS]），密钥材料不出安全硬件/系统密钥库。
 *
 * 密文格式：`IV(12 字节) || GCM 密文+认证标签(16 字节)`，IV 每次加密随机生成并前置存储。
 *
 * setUserAuthenticationRequired(false) 的原因：应用锁（生物识别/PIN）是 UI 层门禁
 * （见 VaultAppLock），负责「打开保存库前先验人」；密钥本身若绑定用户认证，
 * 后台会话中对方已同意保存时（应用未在前台解锁）将无法落盘，与互通保存流程冲突。
 * 因此密钥不绑生物识别，访问控制靠应用锁 + 应用私有目录 + 审计三层。
 *
 * API 级别：minSdk 29，本类用到的 KeyGenParameterSpec / GCMParameterSpec 均为 API 23+，
 * 无需版本守卫；若将来下调 minSdk 需重新评估。
 *
 * 注意：卸载应用或清除数据后 KeyStore 密钥消失，旧密文不可恢复——这是预期行为，
 * vault 本就是本机私有保存，不做跨设备同步。密钥失效（KeyPermanentlyInvalidatedException
 * 等）时异常向上抛，由上层提示用户，不静默生成新密钥覆盖（否则旧数据无声变砖）。
 */
class KeystoreVaultCrypto(
    private val keyAlias: String = KEY_ALIAS,
) : VaultCrypto {


    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Keystore AES-GCM 密钥默认 randomizedEncryptionRequired=true，
        // 加密时自带 IV 会抛 Caller-provided IV not permitted（长期授权
        // 保存失败根因）。不传 IV、由系统生成，再读 cipher.iv 前置存储；
        // 解密时传 IV 是允许的，旧密文格式 IV||密文 完全兼容。
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        require(iv != null && iv.size == IV_LENGTH_BYTES) { L10n.t("系统未生成有效 IV") }
        val encrypted = cipher.doFinal(plain)
        return iv + encrypted
    }

    override fun decrypt(cipherBytes: ByteArray): ByteArray {
        require(cipherBytes.size > IV_LENGTH_BYTES) { L10n.t("密文过短，文件可能已损坏") }
        val iv = cipherBytes.copyOfRange(0, IV_LENGTH_BYTES)
        val encrypted = cipherBytes.copyOfRange(IV_LENGTH_BYTES, cipherBytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getExistingKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        // GCM 认证失败（篡改/错密钥）在此抛 AEADBadTagException，不返回任何明文。
        return cipher.doFinal(encrypted)
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        loadKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            // 见类注释：应用锁在 UI 层，密钥不绑用户认证，以便后台保存。
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    /**
     * 删除本别名密钥（密钥失效 / 加密持续失败时由上层调用后重试，
     * 下次 encrypt 会经 [getOrCreateKey] 重新生成）。注意：删除后
     * 旧密文不可再解密——只许用于可重建数据（如登录会话，重新登录
     * 即可），vault 保存库等不可重建数据不得调用本方法。
     */
    @Synchronized
    fun deleteKey() {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (keyStore.containsAlias(keyAlias)) {
            keyStore.deleteEntry(keyAlias)
        }
    }

    private fun getExistingKey(): SecretKey =
        loadKey() ?: throw IllegalStateException(
            L10n.t("vault 密钥不存在（可能已清除应用数据），已保存内容无法解密"),
        )

    private fun loadKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val entry = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    companion object {
        const val KEY_ALIAS: String = "interop_vault_key"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val TAG_LENGTH_BITS = 128
    }
}
