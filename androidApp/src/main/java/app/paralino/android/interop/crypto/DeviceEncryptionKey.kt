package app.paralino.android.interop.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 设备加密钥（第71阶段三层加密的第二层「用户数据钥」）：
 *
 * - 每台设备一对 P-256 ECDH 密钥。公钥（SPKI DER base64）随
 *   /device/register 登记到 relay（encPublicKey），家人设备用它
 *   包裹第一层内容钥；私钥永不出本机、永不上服务器。
 * - 私钥是软件密钥（minSdk 29 的 Keystore 不支持
 *   PURPOSE_AGREE_KEY），PKCS8 字节用 Android Keystore 里的
 *   AES-256-GCM 密钥包裹后存应用私有 prefs；抄走 prefs 文件
 *   解不开（包裹钥在 Keystore 硬件/系统里）。
 * - 与签名钥（DeviceIdentityStore，PURPOSE_SIGN）是两把独立钥：
 *   签名钥只证明身份，加密钥只解内容，互不替代。
 * - 换机/卸载重装会生成新加密钥：旧密文（聊天/SOS）新设备解
 *   不开，这是端到端加密的固有代价，不做服务器托管找回——
 *   服务器不持用户数据钥，运营者无用户授权同样只有密文。
 */
class DeviceEncryptionKey(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 本机加密公钥（SPKI DER base64）；无密钥时生成并落盘。 */
    @Synchronized
    fun publicKeyBase64(): String = synchronized(LOCK) {
        prefs.getString(KEY_PUBLIC, null)?.takeIf { it.isNotBlank() }
            ?.let { return@synchronized it }
        generateLocked()
        prefs.getString(KEY_PUBLIC, null)
            ?: throw IllegalStateException("device encryption key unavailable")
    }

    /** 本机加密私钥（解包裹第一层内容钥用）；失败抛异常由调用方降级明示。 */
    @Synchronized
    fun privateKey(): PrivateKey = synchronized(LOCK) {
        val wrapped = prefs.getString(KEY_WRAPPED_PRIVATE, null)
        if (wrapped.isNullOrBlank()) {
            generateLocked()
        }
        val raw = Base64.decode(
            prefs.getString(KEY_WRAPPED_PRIVATE, null)
                ?: throw IllegalStateException("device encryption key missing"),
            Base64.NO_WRAP,
        )
        val plain = unwrapLocal(raw)
        try {
            KeyFactory.getInstance("EC")
                .generatePrivate(PKCS8EncodedKeySpec(plain))
        } finally {
            plain.fill(0)
        }
    }

    /** 本机小秘密包裹（SOS 会话钥等落盘用）：AES-256-GCM，iv 前置。 */
    fun wrapLocal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    fun unwrapLocal(wrapped: ByteArray): ByteArray {
        require(wrapped.size > IV_BYTES) { "wrapped blob too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            wrapKey(),
            GCMParameterSpec(TAG_BITS, wrapped.copyOfRange(0, IV_BYTES)),
        )
        return cipher.doFinal(wrapped.copyOfRange(IV_BYTES, wrapped.size))
    }

    private fun generateLocked() {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val wrapped = wrapLocal(pair.private.encoded)
        val committed = prefs.edit()
            .putString(
                KEY_PUBLIC,
                Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP),
            )
            .putString(
                KEY_WRAPPED_PRIVATE,
                Base64.encodeToString(wrapped, Base64.NO_WRAP),
            )
            .commit()
        check(committed) { "device encryption key persist failed" }
    }

    private fun wrapKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply {
            load(null)
        }
        (keyStore.getEntry(WRAP_ALIAS, null) as? KeyStore.SecretKeyEntry)
            ?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                WRAP_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or
                    KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        val LOCK = Any()
        const val PREFS_NAME = "interop_device_encryption"
        const val KEY_PUBLIC = "enc_public_key"
        const val KEY_WRAPPED_PRIVATE = "enc_wrapped_private"
        const val WRAP_ALIAS = "mylove_device_enc_wrap_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/**
 * 本机 E2E 辅助存储（应用私有 prefs）：
 * - SOS 会话钥（第一层内容钥）：按 sosId 存，Keystore 包裹；
 *   发送方生成、接收方从 SOS 事件信封解出后存入，轨迹点与
 *   证据照片都用它加解密。24 小时后随 SOS 过期无用，封顶清理。
 * - 信封缓存：同一 messageId/eventId 重试必须发逐字节相同的
 *   密文（relay 幂等判定比对密文），缓存首次生成的信封复用。
 */
class E2eLocalStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val deviceKey = DeviceEncryptionKey(appContext)

    @Synchronized
    fun putSosSessionKey(sosId: String, key: ByteArray) {
        val wrapped = deviceKey.wrapLocal(key)
        val editor = prefs.edit().putString(
            KEY_SOS_PREFIX + sosId,
            Base64.encodeToString(wrapped, Base64.NO_WRAP),
        )
        // 封顶：SOS 钥只留最近若干个，旧的删掉防无限增长。
        val sosKeys = prefs.all.keys.filter { it.startsWith(KEY_SOS_PREFIX) }
        if (sosKeys.size >= MAX_SOS_KEYS) {
            sosKeys.take(sosKeys.size - MAX_SOS_KEYS + 1)
                .forEach { editor.remove(it) }
        }
        editor.commit()
    }

    @Synchronized
    fun sosSessionKey(sosId: String): ByteArray? {
        val wrapped = prefs.getString(KEY_SOS_PREFIX + sosId, null)
            ?: return null
        return runCatching {
            deviceKey.unwrapLocal(Base64.decode(wrapped, Base64.NO_WRAP))
        }.getOrNull()?.takeIf { it.size == 32 }
    }

    @Synchronized
    fun cachedEnvelope(cacheKey: String): String? =
        prefs.getString(KEY_ENVELOPE_PREFIX + cacheKey, null)
            ?.takeIf { it.isNotBlank() }

    @Synchronized
    fun cacheEnvelope(cacheKey: String, envelope: String) {
        val editor = prefs.edit()
            .putString(KEY_ENVELOPE_PREFIX + cacheKey, envelope)
        val keys = prefs.all.keys.filter {
            it.startsWith(KEY_ENVELOPE_PREFIX)
        }
        if (keys.size >= MAX_ENVELOPES) {
            keys.take(keys.size - MAX_ENVELOPES + 1)
                .forEach { editor.remove(it) }
        }
        editor.commit()
    }

    private companion object {
        const val PREFS_NAME = "interop_e2e_local"
        const val KEY_SOS_PREFIX = "sos_key_"
        const val KEY_ENVELOPE_PREFIX = "envelope_"
        const val MAX_SOS_KEYS = 20
        const val MAX_ENVELOPES = 100
    }
}
