package app.paralino.android.interop.social

import android.content.Context
import android.util.Base64
import app.paralino.android.interop.crypto.DeviceEncryptionKey
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 私聊文字端到端加密（修复轮7 最小可行版）：
 *
 * - 发送：生成一次性临时 P-256 ECDH 密钥对，与对方设备加密
 *   公钥（好友列表下发的 encPublicKey，登记在 relay 的
 *   /device/register）做 ECDH，HKDF-SHA256 派生 AES-256-GCM
 *   密钥加密正文。密文信封 = base64(JSON{v, epk, ct})，
 *   epk 是临时公钥（SPKI DER base64），ct = base64(IV||密文)。
 * - 接收：用本机设备加密私钥（DeviceEncryptionKey，永不出
 *   本机）与 epk 做 ECDH 解开。自己发的消息本机没有留临时
 *   私钥，历史里解不开——发送成功时 UI 用本地明文回填，
 *   刷新后自己发的加密消息显示占位（明示，不假装）。
 * - 服务器只透传 ciphertext（e2e=true 时拒绝明文同行），
 *   看不到正文；但能看到谁和谁聊、时间、长度等元数据。
 * - 修复轮8：公钥指纹显示+核验标记（[E2eVerifiedStore]，
 *   指纹变了明示重新核对）；设备加密钥 30 天定期轮换、
 *   旧钥归档（前向保密可行版，见 DeviceEncryptionKey）；
 *   密码加密的密钥备份码换机恢复。
 * - 局限（明示）：没有双棘轮的逐条前向保密；没核对指纹
 *   前，relay 若被攻破仍可替换公钥做中间人；图片/文件/
 *   语音仍走原通道，未加密。
 */
object DmE2e {

    private const val INFO = "mylove-dm-e2e-v1"
    private val secureRandom = SecureRandom()

    /** 加密正文给对方；失败返回 null（调用方明示后走明文或放弃）。 */
    fun encrypt(peerEncPublicKeyBase64: String, text: String): String? =
        runCatching {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
            val ephemeral = generator.generateKeyPair()
            val key = deriveKey(
                ephemeral.private,
                decodePublicKey(peerEncPublicKeyBase64),
            )
            val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val ct = iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
            val envelope = buildJsonObject {
                put("v", 1)
                put(
                    "epk",
                    Base64.encodeToString(
                        ephemeral.public.encoded, Base64.NO_WRAP,
                    ),
                )
                put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            }.toString()
            Base64.encodeToString(
                envelope.toByteArray(Charsets.UTF_8), Base64.NO_WRAP,
            )
        }.getOrNull()

    /**
     * 解密收到的密文；失败（换机/密钥不对）返回 null。
     * 修复轮8：逐把试当前+归档旧私钥，密钥轮换前的
     * 消息仍能解开。
     */
    fun decrypt(context: Context, ciphertext: String): String? =
        runCatching {
            val envelope = Json.parseToJsonElement(
                String(
                    Base64.decode(ciphertext, Base64.DEFAULT),
                    Charsets.UTF_8,
                ),
            ) as? JsonObject ?: return null
            val epk = (envelope["epk"] as? JsonPrimitive)?.content
                ?: return null
            val ctB64 = (envelope["ct"] as? JsonPrimitive)?.content
                ?: return null
            val raw = Base64.decode(ctB64, Base64.DEFAULT)
            require(raw.size > 12) { "ciphertext too short" }
            val peerPublic = decodePublicKey(epk)
            val deviceKey = DeviceEncryptionKey(context.applicationContext)
            for (privateKey in deviceKey.allPrivateKeys()) {
                val plain = runCatching {
                    val key = deriveKey(privateKey, peerPublic)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(
                        Cipher.DECRYPT_MODE, key,
                        GCMParameterSpec(128, raw.copyOfRange(0, 12)),
                    )
                    String(
                        cipher.doFinal(raw.copyOfRange(12, raw.size)),
                        Charsets.UTF_8,
                    )
                }.getOrNull()
                if (plain != null) return plain
            }
            null
        }.getOrNull()

    /**
     * 公钥指纹（修复轮8 核验用）：SPKI DER 的 SHA-256，
     * 8 组 4 位十六进制。两人当面/电话对一遍一致，就能
     * 确认服务器没把公钥换成中间人的。失败返回 null。
     */
    fun fingerprint(publicKeyBase64: String?): String? {
        if (publicKeyBase64.isNullOrBlank()) return null
        return runCatching {
            val der = Base64.decode(publicKeyBase64, Base64.DEFAULT)
            val hash = java.security.MessageDigest
                .getInstance("SHA-256").digest(der)
            hash.take(16).joinToString("") { "%02X".format(it) }
                .chunked(4).joinToString(" ")
        }.getOrNull()
    }

    /** 本机加密公钥指纹。 */
    fun myFingerprint(context: Context): String? = fingerprint(
        runCatching {
            DeviceEncryptionKey(context.applicationContext)
                .publicKeyBase64()
        }.getOrNull(),
    )

    private fun decodePublicKey(base64: String): PublicKey {
        val der = Base64.decode(base64, Base64.DEFAULT)
        return KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(der))
    }

    private fun deriveKey(
        ownPrivate: PrivateKey,
        peerPublic: PublicKey,
    ): SecretKeySpec {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(ownPrivate)
        agreement.doPhase(peerPublic, true)
        val shared = agreement.generateSecret()
        try {
            return SecretKeySpec(
                hkdfSha256(
                    ikm = shared,
                    salt = INFO.toByteArray(Charsets.UTF_8),
                    info = INFO.toByteArray(Charsets.UTF_8),
                    length = 32,
                ),
                "AES",
            )
        } finally {
            shared.fill(0)
        }
    }

    private fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int,
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            val take = minOf(previous.size, length - offset)
            previous.copyInto(out, offset, 0, take)
            offset += take
            counter += 1
        }
        return out
    }
}

/**
 * 公钥核验标记（修复轮8）：用户当面/电话对过指纹后标记
 * 已核验，存的是当时那把公钥的指纹。对方换机/轮换导致
 * 指纹变了，界面明示「指纹已变化，请重新核对」，不悄悄
 * 沿用旧标记。只存本机，不上服务器。
 */
object E2eVerifiedStore {

    private const val PREFS = "e2e_verified_keys"

    enum class Status { NOT_VERIFIED, VERIFIED, CHANGED }

    fun status(
        context: Context,
        peerAccountId: String,
        currentFingerprint: String?,
    ): Status {
        if (currentFingerprint.isNullOrBlank()) {
            return Status.NOT_VERIFIED
        }
        val saved = prefs(context).getString(peerAccountId, null)
            ?: return Status.NOT_VERIFIED
        return if (saved == currentFingerprint) {
            Status.VERIFIED
        } else {
            Status.CHANGED
        }
    }

    fun markVerified(
        context: Context,
        peerAccountId: String,
        fingerprint: String,
    ) {
        prefs(context).edit()
            .putString(peerAccountId, fingerprint)
            .apply()
    }

    fun clearVerified(context: Context, peerAccountId: String) {
        prefs(context).edit().remove(peerAccountId).apply()
    }

    fun verifiedCount(context: Context): Int =
        prefs(context).all.size

    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
