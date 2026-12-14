package app.paralino.android.interop.session

import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 互通会话加密（第 3 项真实流程）：
 *
 * - 发送方认证：请求 / 授权票据 / 停止消息用本机设备 EC 私钥
 *   （DeviceIdentityStore，Keystore 内）SHA256withECDSA 签名；
 *   对方用群组成员列表里登记的公钥验签。没有私钥冒充不了。
 * - 会话保密：双方各生成一对临时 ECDH（P-256）密钥，公钥随
 *   签名消息交换（签名防中间人替换），ECDH 共享秘密经
 *   HKDF-SHA256 派生 AES-256-GCM 会话密钥；之后所有会话数据
 *   （截屏/相册/应用情况/位置/WebRTC SDP·ICE）都以密文经
 *   relay 信令转发，relay 只看到密文。临时私钥只在内存，
 *   会话结束即丢弃。
 * - 房间名由双方 deviceId 排序后 SHA-256 派生，双方独立算出
 *   同一房间；relay 侧另有设备令牌 + 同群/绑定校验。
 */
object InteropSessionCrypto {

    private val secureRandom = SecureRandom()

    /** 双方共用的信令房间名（确定性派生，不含明文 deviceId）。 */
    fun roomId(deviceA: String, deviceB: String): String {
        val joined = listOf(deviceA, deviceB).sorted().joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("mylove-interop-room-v1\n$joined".toByteArray(Charsets.UTF_8))
        return "interop-" + digest.joinToString("") { "%02x".format(it) }.take(40)
    }

    /** 验 EC 签名；[publicKeyBase64] 为 SPKI DER Base64（群组成员登记值）。 */
    fun verifyBase64(
        publicKeyBase64: String,
        bytes: ByteArray,
        signatureBase64: String,
    ): Boolean = runCatching {
        val publicKey = decodePublicKey(publicKeyBase64)
        val signature = Base64.decode(signatureBase64, Base64.DEFAULT)
        Signature.getInstance("SHA256withECDSA").apply {
            initVerify(publicKey)
            update(bytes)
        }.verify(signature)
    }.getOrDefault(false)

    fun decodePublicKey(publicKeyBase64: String): PublicKey {
        val der = Base64.decode(publicKeyBase64, Base64.DEFAULT)
        return KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(der))
    }

    fun encodePublicKey(publicKey: PublicKey): String =
        Base64.encodeToString(publicKey.encoded, Base64.NO_WRAP)

    /** 生成临时 ECDH 密钥对（软件实现，只活在本次会话内存里）。 */
    fun generateEphemeralKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        return generator.generateKeyPair()
    }

    /**
     * ECDH + HKDF-SHA256 派生 AES-256 会话密钥。
     * [sessionId] 作 HKDF info 绑定本次会话，防跨会话复用。
     */
    fun deriveSessionKey(
        ownEphemeral: KeyPair,
        peerEphemeralPublicKeyBase64: String,
        sessionId: String,
    ): SecretKeySpec {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(ownEphemeral.private)
        agreement.doPhase(decodePublicKey(peerEphemeralPublicKeyBase64), true)
        val shared = agreement.generateSecret()
        try {
            val derived = hkdfSha256(
                ikm = shared,
                salt = "mylove-interop-session-v1".toByteArray(Charsets.UTF_8),
                info = sessionId.toByteArray(Charsets.UTF_8),
                length = 32,
            )
            return SecretKeySpec(derived, "AES")
        } finally {
            shared.fill(0)
        }
    }

    /** AES-256-GCM 加密，输出 Base64(IV || 密文+标签)。 */
    fun encryptToBase64(key: SecretKeySpec, plain: ByteArray): String {
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val cipherText = cipher.doFinal(plain)
        return Base64.encodeToString(iv + cipherText, Base64.NO_WRAP)
    }

    /** 解密 [encryptToBase64] 的输出；认证失败抛异常（调用方丢弃）。 */
    fun decryptFromBase64(key: SecretKeySpec, encoded: String): ByteArray {
        val raw = Base64.decode(encoded, Base64.DEFAULT)
        require(raw.size > 12) { "ciphertext too short" }
        val iv = raw.copyOfRange(0, 12)
        val cipherText = raw.copyOfRange(12, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(cipherText)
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
