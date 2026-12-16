package app.paralino.android.interop.group

import app.paralino.android.utils.L10n

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.UUID

/**
 * 本机设备身份（第二十四阶段）：relay /group/ 只认设备令牌
 * （/device/register 签发），不认账号令牌。此前客户端没有现成的
 * 设备注册/令牌注入（ScreenshotKeyClient 注释亦注明待接线），
 * 这里补最小实现：
 *
 * - deviceId：首次生成随机 id 存应用私有 prefs，之后不变
 *   （格式满足 relay DEVICE_ID_RE：字母数字与 _.:-）。
 *   写入用 commit 同步落盘（任务 D）：覆盖安装保留应用数据，
 *   deviceId 不变、群组不丢；apply 异步写在进程被杀时可能
 *   丢失导致换 deviceId，故不用。卸载重装数据被清会生成新
 *   deviceId，此时靠登录后 relay 按账号恢复群组。
 * - 已绑定账号：设备成功登记到账号后把 accountId 存本机
 *   （[rememberBoundAccount]），供换账号检测与诊断；只是本机
 *   记录，群组归属以 relay 上账号绑定为准。
 * - 公钥：Android Keystore EC P-256 密钥对（别名 [KEY_ALIAS]），
 *   私钥不出 Keystore；公钥 SPKI DER base64 发给 relay。
 *   同 deviceId + 同公钥重复注册是幂等的（relay 返回新令牌），
 *   但须带私钥对一次性挑战的签名（阶段44-4，见 GroupClient
 *   fetchKeyProof）：公钥公开，只报 deviceId+公钥领不到令牌。
 *   换公钥无旧令牌/账号恢复会被 relay 拒绝，防冒充。
 * - 设备令牌本身不落盘：只在 [GroupClient] 内存里缓存，
 *   过期/401 时重新走 /device/register 取得。
 *
 * 任一步失败抛 [DeviceIdentityException]（中文文案），由上层
 * 转成页面提示，绝不崩溃、绝不伪造公钥凑数。
 */
class DeviceIdentityStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 本机 deviceId；首次调用生成并持久化。
     *
     * 根因修复（长期授权「未保存成功」）：旧代码 @Synchronized 只锁
     * 单实例，本类被会话/群组/授权仓储各建一份，首次并发调用会各
     * 生成一个 deviceId 互相覆盖；commit() 返回值也不校验，落盘
     * 失败时每次调用都生成新 id——授权保存时 draft.owner 与落盘
     * store 的 localDeviceId 对不上被 RejectedNotOwner 拒绝，
     * 每次同意都保存失败。现在：进程级全局锁 + 进程内缓存 +
     * commit 校验读回；即使落盘失败，本进程内也恒定同一 id，
     * 授权保存/判定口径一致，下次进程启动再重试落盘。
     */
    fun deviceId(): String = synchronized(ID_LOCK) {
        cachedDeviceId?.let { return@synchronized it }
        prefs.getString(KEY_DEVICE_ID, null)
            ?.takeIf { it.isNotBlank() }
            ?.let {
                cachedDeviceId = it
                return@synchronized it
            }
        val created = "dev-" + UUID.randomUUID().toString().replace("-", "")
        // 同步落盘并读回校验：进程随即被杀/覆盖安装也不能丢 deviceId。
        val committed = prefs.edit().putString(KEY_DEVICE_ID, created).commit()
        val persisted = prefs.getString(KEY_DEVICE_ID, null)
            ?.takeIf { it.isNotBlank() }
        val result = if (committed && persisted != null) persisted else created
        cachedDeviceId = result
        result
    }

    /**
     * 冲突自愈（任务 B）：服务器上旧 deviceId 记录与本机公钥对不上、
     * 且账号恢复也走不通（旧设备属于其他账号/未登录/旧服务器）时，
     * 换一个新 deviceId 重新登记，绝不再死循环提示重启。公钥沿用
     * 本机现行密钥；已登录时新设备登记绑回账号，群组按账号恢复；
     * 未登录时旧群组需登录后恢复或重新输邀请码（上层明示）。
     */
    fun rotateDeviceId(): String = synchronized(ID_LOCK) {
        val created = "dev-" + UUID.randomUUID().toString().replace("-", "")
        prefs.edit()
            .putString(KEY_DEVICE_ID, created)
            .remove(KEY_BOUND_ACCOUNT_ID)
            .commit()
        cachedDeviceId = created
        created
    }

    /** 本机设备上次成功绑定的账号 id；未绑定过为 null。 */
    fun boundAccountId(): String? =
        prefs.getString(KEY_BOUND_ACCOUNT_ID, null)?.takeIf { it.isNotBlank() }

    /** 记录设备已绑定账号（relay 登记成功后调用）；null 表示解绑。 */
    @Synchronized
    fun rememberBoundAccount(accountId: String?) {
        val editor = prefs.edit()
        if (accountId.isNullOrBlank()) {
            editor.remove(KEY_BOUND_ACCOUNT_ID)
        } else {
            editor.putString(KEY_BOUND_ACCOUNT_ID, accountId)
        }
        editor.commit()
    }

    /**
     * 待展示的身份恢复说明（任务 B）：自愈可能发生在任意
     * GroupClient 实例（会话管理器/群组页各一份），落盘后由
     * 群组页读一次展示，不静默、也不重复弹。
     */
    @Synchronized
    fun rememberRecoveryMessage(message: String) {
        prefs.edit().putString(KEY_RECOVERY_MESSAGE, message).commit()
    }

    @Synchronized
    fun consumeRecoveryMessage(): String? {
        val message = prefs.getString(KEY_RECOVERY_MESSAGE, null)
            ?.takeIf { it.isNotBlank() } ?: return null
        prefs.edit().remove(KEY_RECOVERY_MESSAGE).commit()
        return message
    }

    /** 本机公钥（SPKI DER，base64 标准编码）；无密钥时在 Keystore 生成。 */
    @Synchronized
    fun publicKeyBase64(): String {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getCertificate(KEY_ALIAS)?.publicKey
            val publicKey = existing ?: run {
                val generator = KeyPairGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_EC,
                    ANDROID_KEYSTORE,
                )
                generator.initialize(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
                    )
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build(),
                )
                generator.generateKeyPair().public
            }
            Base64.encodeToString(publicKey.encoded, Base64.NO_WRAP)
        } catch (error: Exception) {
            throw DeviceIdentityException(
                L10n.t("本机设备身份生成失败，请重启应用后再试"),
                error,
            )
        }
    }

    /**
     * 用本机 EC 私钥对 [bytes] 签名（SHA256withECDSA，签名 Base64）。
     * 互通请求/授权票据的发送方认证靠它：对方用群组成员列表里
     * 本机登记的公钥验签，冒充者没有私钥签不出来。私钥不出 Keystore。
     */
    @Synchronized
    fun signBase64(bytes: ByteArray): String {
        // 确保密钥已生成（与公钥同一别名）。
        publicKeyBase64()
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val privateKey = keyStore.getKey(KEY_ALIAS, null) as? PrivateKey
                ?: throw DeviceIdentityException(L10n.t("本机设备身份不可用，请重启应用后再试"))
            val signature = Signature.getInstance("SHA256withECDSA").apply {
                initSign(privateKey)
                update(bytes)
            }.sign()
            Base64.encodeToString(signature, Base64.NO_WRAP)
        } catch (error: DeviceIdentityException) {
            throw error
        } catch (error: Exception) {
            throw DeviceIdentityException(L10n.t("本机设备签名失败，请重启应用后再试"), error)
        }
    }

    private companion object {
        /** 进程级全局锁 + 缓存：多实例共用，deviceId 全进程恒定。 */
        val ID_LOCK = Any()

        @Volatile
        var cachedDeviceId: String? = null

        const val PREFS_NAME = "interop_device_identity"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_BOUND_ACCOUNT_ID = "bound_account_id"
        const val KEY_RECOVERY_MESSAGE = "recovery_message"
        const val KEY_ALIAS = "mylove_device_identity_ec"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}

/** 设备身份不可用（Keystore 异常等）；[message] 为可直接展示的中文提示。 */
class DeviceIdentityException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
