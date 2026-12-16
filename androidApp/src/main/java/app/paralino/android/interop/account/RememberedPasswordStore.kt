package app.paralino.android.interop.account

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.android.interop.vault.VaultCrypto
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 已记住的密码（与账号标识绑定，自动填入前必须核对标识一致，
 * 防把 A 账号的密码填进 B 账号）。[password] 只存在于内存与
 * 登录页输入框状态，调用方不得写日志、不得进异常文案。
 */
data class RememberedPassword(
    val type: AccountIdentifierType,
    /** 规范化后的账号标识（邮箱小写去空白 / 11 位手机号）。 */
    val identifier: String,
    val password: String,
) {
    /** 当前输入的标识是否就是这份密码所属的账号（规范化后比较）。 */
    fun matches(type: AccountIdentifierType, rawIdentifier: String): Boolean =
        this.type == type &&
            identifier == RememberedPasswordStore.normalizeIdentifier(
                type,
                rawIdentifier,
            )
}

/**
 * 「记住密码」加密存储（任务 A）。
 *
 * 只在用户勾选「记住密码」且登录/注册成功后保存；退出登录不清
 * 本存储（记住密码的本意就是退出后回登录页自动填账号+密码）；
 * 用户取消勾选时上层立即调用 [clear] + [setOptedOut] 彻底清除
 * 并记住这次拒绝，下次进登录页不再默认勾选，直到用户重新勾选。
 *
 * 加密口径（与 [RememberedAccountStore] 的关键区别）：密码只走
 * Android Keystore AES-256-GCM（独立别名 [KEY_ALIAS]，密钥材料
 * 不出系统密钥库），绝不降级到「随机密钥存私有 prefs」的备用
 * 方式——那种降级密钥与密文同在应用私有目录，对密码等于混淆
 * 而非加密。Keystore 加密失败（删别名重试一次仍失败）就放弃
 * 保存并清掉旧记录防过期密码回填，本次登录不受影响，下次登录
 * 成功时再重试保存。密码不明文落盘、不写日志；解密失败/格式
 * 不对按「没记住」处理，不抛异常给 UI。
 *
 * 存储位置是应用私有 SharedPreferences（只存密文 + 一个
 * opt-out 布尔标记）：覆盖安装不清除，卸载重装/清数据后密文
 * 与 Keystore 密钥一并消失，旧密文不可恢复（预期行为，重新
 * 登录勾选即可再保存）。
 */
class RememberedPasswordStore(
    context: Context,
    private val crypto: VaultCrypto = KeystoreVaultCrypto(KEY_ALIAS),
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class StoredRememberedPassword(
        val type: String,
        val identifier: String,
        val password: String,
        val savedAtMs: Long = 0,
    )

    /**
     * 保存已验证通过的密码（登录/注册成功且勾选时调用）。
     * 标识先规范化并校验格式，密码为空或超长不存。永不抛异常，
     * 返回是否保存成功；失败只影响下次自动填入，不影响本次登录
     * 成立，且会清掉旧记录，避免下次回填已过期的旧密码。
     */
    @Synchronized
    fun save(
        type: AccountIdentifierType,
        rawIdentifier: String,
        password: String,
    ): Boolean {
        val identifier = normalizeIdentifier(type, rawIdentifier)
        if (password.isEmpty() || password.length > MAX_STORED_PASSWORD_LENGTH ||
            AccountClient.validateIdentifier(type, identifier) != null
        ) {
            clear()
            return false
        }
        val plain = runCatching {
            json.encodeToString(
                StoredRememberedPassword(
                    type = type.name,
                    identifier = identifier,
                    password = password,
                    savedAtMs = System.currentTimeMillis(),
                ),
            ).toByteArray(Charsets.UTF_8)
        }.getOrNull()
        if (plain == null) {
            clear()
            return false
        }
        try {
            // 主路径：Keystore 加密。无降级备用（见类注释）。
            runCatching {
                commit(Base64.getEncoder().encodeToString(crypto.encrypt(plain)))
                setOptedOut(false)
                return true
            }
            // Keystore 密钥失效自愈：删别名重试一次（本存储可重建，
            // 重新登录即可；删别名后旧密文不可解，故失败必须清旧记录）。
            val keystoreCrypto = crypto as? KeystoreVaultCrypto
            if (keystoreCrypto != null) {
                runCatching {
                    keystoreCrypto.deleteKey()
                    commit(
                        Base64.getEncoder()
                            .encodeToString(keystoreCrypto.encrypt(plain)),
                    )
                    setOptedOut(false)
                    return true
                }
            }
            clear()
            return false
        } finally {
            plain.fill(0)
        }
    }

    /** 读取已记住密码；无记录/已拒绝/损坏/格式不对返回 null。 */
    @Synchronized
    fun load(): RememberedPassword? {
        // 已明确拒绝记住密码却还有密文残留（状态不一致）：清掉再返回，
        // 绝不在用户拒绝后还回填密码。
        if (isOptedOut()) {
            clear()
            return null
        }
        val encoded = prefs.getString(KEY_REMEMBERED_PASSWORD, null) ?: return null
        val plain = runCatching {
            crypto.decrypt(Base64.getDecoder().decode(encoded))
        }.getOrNull() ?: return null
        try {
            val stored = runCatching {
                json.decodeFromString<StoredRememberedPassword>(
                    plain.toString(Charsets.UTF_8),
                )
            }.getOrNull() ?: return null
            val type = runCatching {
                AccountIdentifierType.valueOf(stored.type)
            }.getOrNull() ?: return null
            if (stored.password.isEmpty() ||
                stored.password.length > MAX_STORED_PASSWORD_LENGTH ||
                AccountClient.validateIdentifier(type, stored.identifier) != null
            ) {
                return null
            }
            return RememberedPassword(
                type = type,
                identifier = stored.identifier,
                password = stored.password,
            )
        } finally {
            plain.fill(0)
        }
    }

    /** 彻底清除已记住密码密文；取消勾选时立即调用（另配 [setOptedOut]）。 */
    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_REMEMBERED_PASSWORD).commit()
    }

    /**
     * 用户是否已明确拒绝记住密码（取消过勾选）。拒绝状态单独记
     * 一个布尔标记（非秘密信息），下次进登录页「记住密码」默认
     * 不勾选；用户重新勾选时上层调用 [setOptedOut] 清除拒绝。
     * 从未操作过返回 false，登录页按默认勾选处理。
     */
    @Synchronized
    fun isOptedOut(): Boolean = prefs.getBoolean(KEY_OPTED_OUT, false)

    /** 记录/清除拒绝状态；取消勾选传 true，重新勾选传 false。 */
    @Synchronized
    fun setOptedOut(optedOut: Boolean) {
        prefs.edit().putBoolean(KEY_OPTED_OUT, optedOut).commit()
    }

    private fun commit(encoded: String) {
        check(prefs.edit().putString(KEY_REMEMBERED_PASSWORD, encoded).commit()) {
            L10n.t("本地存储写入失败")
        }
    }

    companion object {
        private const val PREFS_NAME = "interop_remembered_password"
        private const val KEY_REMEMBERED_PASSWORD = "remembered_password_enc"
        private const val KEY_OPTED_OUT = "remember_password_opted_out"

        /** 与注册新密码上限一致（防误粘贴整段文字被存下来回填）。 */
        private const val MAX_STORED_PASSWORD_LENGTH =
            AccountClient.MAX_PASSWORD_LENGTH

        /** Keystore 别名，与账号标识/会话/vault/billing 密钥分离。 */
        const val KEY_ALIAS: String = "interop_remembered_password_key"

        /** 标识规范化口径与 [RememberedAccountStore] 一致。 */
        fun normalizeIdentifier(
            type: AccountIdentifierType,
            rawIdentifier: String,
        ): String = when (type) {
            AccountIdentifierType.PHONE -> BindClient.normalizePhone(rawIdentifier)
            AccountIdentifierType.EMAIL -> AccountClient.normalizeEmail(rawIdentifier)
        }
    }
}
