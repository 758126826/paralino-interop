package app.paralino.android.interop.crypto

import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 三层加密信封（第71阶段）：
 *
 * - 第一层（内容钥）：每条消息 / 每个 SOS 会话一把随机
 *   AES-256-GCM 钥，内容在发送手机上加密，服务器只存密文。
 * - 第二层（用户数据钥）：内容钥逐收件设备用临时 ECDH
 *   （P-256）+ HKDF-SHA256 派生包裹钥后 AES-GCM 包裹；只有
 *   经同意的收件设备（私钥只在本机，见 [DeviceEncryptionKey]）
 *   能解开。服务器不持任何用户数据钥。
 * - 第三层（落盘/传输）：TLS + relay 落盘加密（服务器持有，
 *   只防文件被拷走；攻破它仍是第一、二层密文）。
 *
 * 信封格式 base64(JSON{v,alg,ctx,iv,ct,wraps{deviceId:{eph,wk}}})，
 * ctx 是上下文串（如 chat\n<groupId>\n<messageId>），同时作
 * 内容加密 AAD 与包裹 HKDF info 绑定，防跨消息/跨群组挪用。
 *
 * 性能分级：小数据（聊天/SOS 信息包/轨迹点/请求理由）走完整
 * 信封；大文件（SOS 照片）只用会话内容钥 AES-GCM 全量加密
 * 一次（硬件加速），内容钥本身走信封包裹——等效三层，不对
 * 大文件做三重全量加密；实时音视频走既有 ECDH 会话钥 +
 * WebRTC DTLS-SRTP，不叠加本信封。
 */
object E2eEnvelope {

    data class Recipient(
        val deviceId: String,
        val encPublicKeyBase64: String,
    )

    private const val ALG = "ECIES-P256-HKDF-SHA256-AES256GCM"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private val secureRandom = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    fun randomContentKey(): ByteArray =
        ByteArray(32).also { secureRandom.nextBytes(it) }

    /**
     * 加密并逐收件人包裹。[contentKey] 不传则随机生成（聊天/
     * 事件）；SOS 传会话钥以便轨迹/照片共用同一把第一层钥。
     * 收件人为空抛异常——绝不生成没人能解的密文冒充已加密。
     */
    fun encrypt(
        plain: ByteArray,
        recipients: List<Recipient>,
        context: String,
        contentKey: ByteArray = randomContentKey(),
    ): String {
        require(recipients.isNotEmpty()) { "no e2e recipients" }
        require(contentKey.size == 32) { "content key must be 32 bytes" }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(contentKey, "AES"),
            GCMParameterSpec(TAG_BITS, iv),
        )
        cipher.updateAAD(context.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(plain)
        val wraps = buildJsonObject {
            for (recipient in recipients.distinctBy { it.deviceId }) {
                val ephemeral = generateEphemeral()
                val wrapKey = deriveWrapKey(
                    ephemeral.private,
                    recipient.encPublicKeyBase64,
                    context,
                    recipient.deviceId,
                )
                val wrapIv = ByteArray(IV_BYTES)
                    .also { secureRandom.nextBytes(it) }
                val wrapCipher = Cipher.getInstance("AES/GCM/NoPadding")
                wrapCipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(wrapKey, "AES"),
                    GCMParameterSpec(TAG_BITS, wrapIv),
                )
                val wrapped = wrapCipher.doFinal(contentKey)
                wrapKey.fill(0)
                put(recipient.deviceId, buildJsonObject {
                    put(
                        "eph",
                        Base64.encodeToString(
                            ephemeral.public.encoded,
                            Base64.NO_WRAP,
                        ),
                    )
                    put(
                        "wk",
                        Base64.encodeToString(
                            wrapIv + wrapped,
                            Base64.NO_WRAP,
                        ),
                    )
                })
            }
        }
        val envelope = buildJsonObject {
            put("v", 1)
            put("alg", ALG)
            put("ctx", context)
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            put("wraps", wraps)
        }
        return Base64.encodeToString(
            envelope.toString().toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP,
        )
    }

    /**
     * 解信封：用本机加密私钥解出内容钥再解内容。上下文对不上、
     * 本机不在收件人里、密文被篡改一律返回 null（调用方明示
     * 无法解密，绝不猜测内容）。
     */
    fun decrypt(
        envelopeBase64: String,
        context: String,
        myDeviceId: String,
        myPrivateKey: PrivateKey,
    ): ByteArray? = runCatching {
        val root = json.parseToJsonElement(
            String(
                Base64.decode(envelopeBase64, Base64.NO_WRAP),
                Charsets.UTF_8,
            ),
        ).jsonObject
        require(root["v"]?.jsonPrimitive?.contentOrNull == "1")
        require(root["ctx"]?.jsonPrimitive?.contentOrNull == context)
        val wrap = (root["wraps"] as? JsonObject)
            ?.get(myDeviceId) as? JsonObject ?: return null
        val eph = wrap["eph"]?.jsonPrimitive?.contentOrNull ?: return null
        val wk = Base64.decode(
            wrap["wk"]?.jsonPrimitive?.contentOrNull ?: return null,
            Base64.NO_WRAP,
        )
        require(wk.size > IV_BYTES)
        val wrapKey = deriveWrapKey(myPrivateKey, eph, context, myDeviceId)
        val contentKey = try {
            val wrapCipher = Cipher.getInstance("AES/GCM/NoPadding")
            wrapCipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(wrapKey, "AES"),
                GCMParameterSpec(TAG_BITS, wk.copyOfRange(0, IV_BYTES)),
            )
            wrapCipher.doFinal(wk.copyOfRange(IV_BYTES, wk.size))
        } finally {
            wrapKey.fill(0)
        }
        try {
            val iv = Base64.decode(
                root["iv"]?.jsonPrimitive?.contentOrNull ?: return null,
                Base64.NO_WRAP,
            )
            val ct = Base64.decode(
                root["ct"]?.jsonPrimitive?.contentOrNull ?: return null,
                Base64.NO_WRAP,
            )
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(contentKey, "AES"),
                GCMParameterSpec(TAG_BITS, iv),
            )
            cipher.updateAAD(context.toByteArray(Charsets.UTF_8))
            cipher.doFinal(ct)
        } finally {
            contentKey.fill(0)
        }
    }.getOrNull()

    /** 是否本信封格式（旧明文 base64 载荷区分用）。 */
    fun isEnvelope(value: String): Boolean = runCatching {
        val root = json.parseToJsonElement(
            String(Base64.decode(value, Base64.NO_WRAP), Charsets.UTF_8),
        ).jsonObject
        root["v"]?.jsonPrimitive?.contentOrNull == "1" &&
            root["alg"]?.jsonPrimitive?.contentOrNull == ALG
    }.getOrDefault(false)

    /** 会话内容钥直加密（轨迹点/照片）：iv 前置，AAD 绑定用途。 */
    fun encryptWithKey(
        contentKey: ByteArray,
        plain: ByteArray,
        aad: String,
    ): ByteArray {
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(contentKey, "AES"),
            GCMParameterSpec(TAG_BITS, iv),
        )
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return iv + cipher.doFinal(plain)
    }

    fun decryptWithKey(
        contentKey: ByteArray,
        encrypted: ByteArray,
        aad: String,
    ): ByteArray? = runCatching {
        require(encrypted.size > IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(contentKey, "AES"),
            GCMParameterSpec(
                TAG_BITS,
                encrypted.copyOfRange(0, IV_BYTES),
            ),
        )
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        cipher.doFinal(encrypted.copyOfRange(IV_BYTES, encrypted.size))
    }.getOrNull()

    private fun generateEphemeral() =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        }.generateKeyPair()

    private fun deriveWrapKey(
        ownPrivate: PrivateKey,
        peerPublicKeyBase64: String,
        context: String,
        recipientDeviceId: String,
    ): ByteArray {
        val peerPublic = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(
                Base64.decode(peerPublicKeyBase64, Base64.NO_WRAP),
            ),
        )
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(ownPrivate)
        agreement.doPhase(peerPublic, true)
        val shared = agreement.generateSecret()
        try {
            return hkdfSha256(
                ikm = shared,
                salt = "mylove-e2e-wrap-v1".toByteArray(Charsets.UTF_8),
                info = "wrap\n$context\n$recipientDeviceId"
                    .toByteArray(Charsets.UTF_8),
                length = 32,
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
        prk.fill(0)
        return out
    }
}
