package app.paralino.android.interop.account

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.android.interop.vault.VaultCrypto
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 已记住的账号标识（只有类型 + 手机号/邮箱，本存储永远不存
 * 密码；密码在独立的 [RememberedPasswordStore]，勾选「记住
 * 密码」才 Keystore 加密保存）。
 */
data class RememberedAccount(
    val type: AccountIdentifierType,
    val identifier: String,
)

/**
 * 「记住账号」加密存储（任务 D）。
 *
 * 只存账号标识（手机号或邮箱 + 类型），不存密码、不存验证码
 * （密码另见 [RememberedPasswordStore]：勾选「记住密码」才
 * Keystore 加密保存，退出后与本存储的账号一起自动填入）；
 * 登录令牌的加密存储与自动登录在 [AccountSessionStore]（勾选时
 * 会话 rememberMe=true，冷启动/覆盖安装后门控直接进主界面；
 * 令牌过期或退出登录后回登录页，本存储负责自动填入账号标识）。
 *
 * 存储位置是应用私有 SharedPreferences：覆盖安装（同包名同签名
 * 更新）不清除应用数据，记住的账号与会话都不丢；卸载重装会清
 * 本机数据，此时靠重新登录后 relay 按账号恢复群组（见
 * group/GroupClient 与 relay restoreAccountGroups）。
 *
 * 加密与 [AccountSessionStore] 同模式但独立别名/独立 prefs：
 * Android Keystore AES-256-GCM 为主，失败删别名重试一次，仍
 * 失败降级应用私有目录 AES-256-GCM（fb1: 前缀、随机密钥存
 * 独立私有 prefs）。标识不明文落盘；解密失败/格式不对按
 * 「没记住」处理，不抛异常给 UI。退出登录不清本存储（记住
 * 账号的本意就是下次预填）；用户在登录页取消勾选时上层立即
 * 调用 [clear] 彻底清除。
 */
class RememberedAccountStore(
    context: Context,
    private val crypto: VaultCrypto = KeystoreVaultCrypto(KEY_ALIAS),
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val fallbackPrefs =
        context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val secureRandom = SecureRandom()

    @Serializable
    private data class StoredRemembered(
        val type: String,
        val identifier: String,
        val savedAtMs: Long = 0,
    )

    /**
     * 保存已验证通过的账号标识（登录/注册成功且勾选时调用）。
     * 标识先规范化（邮箱小写去空白、手机号只留规范号码）并校验
     * 格式，格式不对不存。永不抛异常，返回是否保存成功；失败
     * 只影响下次预填，不影响本次登录成立。
     */
    @Synchronized
    fun save(type: AccountIdentifierType, rawIdentifier: String): Boolean {
        val identifier = when (type) {
            AccountIdentifierType.PHONE -> BindClient.normalizePhone(rawIdentifier)
            AccountIdentifierType.EMAIL -> AccountClient.normalizeEmail(rawIdentifier)
        }
        if (AccountClient.validateIdentifier(type, identifier) != null) return false
        val plain = runCatching {
            json.encodeToString(
                StoredRemembered(
                    type = type.name,
                    identifier = identifier,
                    savedAtMs = System.currentTimeMillis(),
                ),
            ).toByteArray(Charsets.UTF_8)
        }.getOrNull() ?: return false
        // 主路径：Keystore 加密，旧格式无前缀。
        runCatching {
            commit(Base64.getEncoder().encodeToString(crypto.encrypt(plain)))
            return true
        }
        // Keystore 密钥失效自愈：删别名重试一次（本存储可重建）。
        val keystoreCrypto = crypto as? KeystoreVaultCrypto
        if (keystoreCrypto != null) {
            runCatching {
                keystoreCrypto.deleteKey()
                commit(Base64.getEncoder().encodeToString(keystoreCrypto.encrypt(plain)))
                return true
            }
        }
        // 降级：应用私有目录 AES-256-GCM，fb1: 前缀区分格式。
        return runCatching {
            commit(FALLBACK_PREFIX + fallbackEncrypt(plain))
            true
        }.getOrDefault(false)
    }

    /** 读取已记住账号；无记录/损坏/格式不对返回 null。 */
    @Synchronized
    fun load(): RememberedAccount? {
        val encoded = prefs.getString(KEY_REMEMBERED, null) ?: return null
        val plain = runCatching {
            if (encoded.startsWith(FALLBACK_PREFIX)) {
                fallbackDecrypt(encoded.removePrefix(FALLBACK_PREFIX))
            } else {
                crypto.decrypt(Base64.getDecoder().decode(encoded))
            }
        }.getOrNull() ?: return null
        val stored = runCatching {
            json.decodeFromString<StoredRemembered>(plain.toString(Charsets.UTF_8))
        }.getOrNull() ?: return null
        val type = runCatching {
            AccountIdentifierType.valueOf(stored.type)
        }.getOrNull() ?: return null
        if (AccountClient.validateIdentifier(type, stored.identifier) != null) {
            return null
        }
        return RememberedAccount(type = type, identifier = stored.identifier)
    }

    /** 彻底清除已记住账号（含降级密钥）；取消勾选时立即调用。 */
    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_REMEMBERED).commit()
        fallbackPrefs.edit().remove(KEY_FALLBACK_KEY).commit()
    }

    private fun commit(encoded: String) {
        check(prefs.edit().putString(KEY_REMEMBERED, encoded).commit()) {
            L10n.t("本地存储写入失败")
        }
    }

    /** 降级加密：IV(12) || GCM 密文，Base64 后由调用方加 fb1: 前缀。 */
    private fun fallbackEncrypt(plain: ByteArray): String {
        val iv = ByteArray(FALLBACK_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(FALLBACK_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(getOrCreateFallbackKey(), "AES"),
            GCMParameterSpec(FALLBACK_TAG_BITS, iv),
        )
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain))
    }

    private fun fallbackDecrypt(encoded: String): ByteArray {
        val key = loadFallbackKey()
            ?: throw IllegalStateException(L10n.t("备用保存密钥不存在"))
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.size > FALLBACK_IV_BYTES) { L10n.t("备用密文过短") }
        val cipher = Cipher.getInstance(FALLBACK_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(
                FALLBACK_TAG_BITS,
                bytes.copyOfRange(0, FALLBACK_IV_BYTES),
            ),
        )
        return cipher.doFinal(bytes.copyOfRange(FALLBACK_IV_BYTES, bytes.size))
    }

    /** 降级密钥：随机 32 字节，Base64 存独立私有 prefs；损坏则重建。 */
    private fun getOrCreateFallbackKey(): ByteArray {
        loadFallbackKey()?.let { return it }
        val key = ByteArray(FALLBACK_KEY_BYTES).also { secureRandom.nextBytes(it) }
        check(
            fallbackPrefs.edit()
                .putString(KEY_FALLBACK_KEY, Base64.getEncoder().encodeToString(key))
                .commit(),
        ) { L10n.t("备用保存密钥写入失败") }
        return key
    }

    private fun loadFallbackKey(): ByteArray? {
        val encoded = fallbackPrefs.getString(KEY_FALLBACK_KEY, null) ?: return null
        val key = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
            ?: return null
        return key.takeIf { it.size == FALLBACK_KEY_BYTES }
    }

    companion object {
        private const val PREFS_NAME = "interop_remembered_account"
        private const val KEY_REMEMBERED = "remembered_account_enc"
        private const val FALLBACK_PREFS_NAME = "interop_remembered_account_fallback"
        private const val KEY_FALLBACK_KEY = "fallback_key_b64"
        private const val FALLBACK_PREFIX = "fb1:"
        private const val FALLBACK_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FALLBACK_KEY_BYTES = 32
        private const val FALLBACK_IV_BYTES = 12
        private const val FALLBACK_TAG_BITS = 128

        /** Keystore 别名，与会话/vault/billing 密钥分离，互不影响。 */
        const val KEY_ALIAS: String = "interop_remembered_account_key"
    }
}
