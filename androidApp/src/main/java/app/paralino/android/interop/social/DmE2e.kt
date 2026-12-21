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
import kotlinx.serialization.json.JsonArray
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
 * - 修复轮9 多设备：每台设备独立密钥（登记在各自设备
 *   条目下）。对方有多台带加密钥的设备时发 v2 信封：
 *   随机内容钥加密正文，再为对方每台设备（+本机，方便
 *   自己回看历史）各包裹一份内容钥，任一台都能解。
 *   对方只有一台时仍发 v1，兼容还没升级的旧版客户端。
 *   指纹核验按「设备指纹集合」记：集合变了（新增/换钥）
 *   状态=CHANGED，发送前拦截、用户确认后才发。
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
     * 多设备加密（修复轮9）：[recipientPublicKeysBase64] 是
     * 对方全部设备的加密公钥（调用方去重，并可附带本机
     * 公钥让自己能回看）。只有一把时退回 v1 单设备信封
     * 兼容旧版；多把时发 v2：内容钥加密正文，每把公钥
     * 各包裹一份内容钥（临时 ECDH + HKDF + AES-GCM），
     * 信封里带收件指纹，接收方挑自己那份解。
     * 全部失败返回 null；个别公钥坏掉跳过那台（调用方
     * 按返回的覆盖数明示，见 [encryptForDevicesResult]）。
     */
    fun encryptForDevices(
        recipientPublicKeysBase64: List<String>,
        text: String,
    ): String? = encryptForDevicesResult(
        recipientPublicKeysBase64, text,
    )?.first

    /** 同上，另回实际覆盖的收件指纹集（坏公钥不算覆盖）。 */
    fun encryptForDevicesResult(
        recipientPublicKeysBase64: List<String>,
        text: String,
    ): Pair<String, Set<String>>? {
        val keys = recipientPublicKeysBase64
            .filter { it.isNotBlank() }.distinct()
        if (keys.isEmpty()) return null
        if (keys.size == 1) {
            return encrypt(keys[0], text)?.let {
                it to setOfNotNull(fingerprint(keys[0]))
            }
        }
        return runCatching {
            val contentKey = ByteArray(32).also {
                secureRandom.nextBytes(it)
            }
            try {
                val iv = ByteArray(12).also {
                    secureRandom.nextBytes(it)
                }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(contentKey, "AES"),
                    GCMParameterSpec(128, iv),
                )
                val ct = iv + cipher.doFinal(
                    text.toByteArray(Charsets.UTF_8),
                )
                val wrapped = mutableListOf<JsonObject>()
                for (recipient in keys) {
                    val entry = runCatching {
                        val generator = KeyPairGenerator
                            .getInstance("EC")
                        generator.initialize(
                            ECGenParameterSpec("secp256r1"),
                            secureRandom,
                        )
                        val ephemeral = generator.generateKeyPair()
                        val kek = deriveKey(
                            ephemeral.private,
                            decodePublicKey(recipient),
                        )
                        val wrapIv = ByteArray(12).also {
                            secureRandom.nextBytes(it)
                        }
                        val wrapCipher = Cipher
                            .getInstance("AES/GCM/NoPadding")
                        wrapCipher.init(
                            Cipher.ENCRYPT_MODE, kek,
                            GCMParameterSpec(128, wrapIv),
                        )
                        val wk = wrapIv +
                            wrapCipher.doFinal(contentKey)
                        buildJsonObject {
                            put("fp", fingerprint(recipient) ?: "")
                            put(
                                "epk",
                                Base64.encodeToString(
                                    ephemeral.public.encoded,
                                    Base64.NO_WRAP,
                                ),
                            )
                            put(
                                "wk",
                                Base64.encodeToString(
                                    wk, Base64.NO_WRAP,
                                ),
                            )
                        }
                    }.getOrNull()
                    if (entry != null) wrapped.add(entry)
                }
                if (wrapped.isEmpty()) return null
                // 只剩一把能用时也发 v2（已生成），覆盖数如实回。
                val envelope = buildJsonObject {
                    put("v", 2)
                    put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
                    put("keys", JsonArray(wrapped))
                }.toString()
                Base64.encodeToString(
                    envelope.toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP,
                ) to wrapped.mapNotNull {
                    (it["fp"] as? JsonPrimitive)?.content
                        ?.takeIf { fp -> fp.isNotBlank() }
                }.toSet()
            } finally {
                contentKey.fill(0)
            }
        }.getOrNull()
    }

    /**
     * 解密收到的密文（v1 单设备 / v2 多设备都认）；
     * 失败（换机/密钥不对/不在收件设备里）返回 null。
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
            val ctB64 = (envelope["ct"] as? JsonPrimitive)?.content
                ?: return null
            val raw = Base64.decode(ctB64, Base64.DEFAULT)
            require(raw.size > 12) { "ciphertext too short" }
            val deviceKey = DeviceEncryptionKey(context.applicationContext)
            val privateKeys = deviceKey.allPrivateKeys()
            fun openWith(key: SecretKeySpec): String? = runCatching {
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
            val version = (envelope["v"] as? JsonPrimitive)
                ?.content?.toIntOrNull() ?: 1
            if (version >= 2) {
                // v2：逐份包裹试解内容钥（本机当前+归档旧钥
                // 都试，轮换前发的也能解），解出再开正文。
                val entries = envelope["keys"] as? JsonArray
                    ?: return null
                for (element in entries) {
                    val entry = element as? JsonObject ?: continue
                    val epk = (entry["epk"] as? JsonPrimitive)
                        ?.content ?: continue
                    val wkB64 = (entry["wk"] as? JsonPrimitive)
                        ?.content ?: continue
                    val wk = runCatching {
                        Base64.decode(wkB64, Base64.DEFAULT)
                    }.getOrNull() ?: continue
                    if (wk.size <= 12) continue
                    val peerPublic = runCatching {
                        decodePublicKey(epk)
                    }.getOrNull() ?: continue
                    for (privateKey in privateKeys) {
                        val contentKey = runCatching {
                            val kek = deriveKey(privateKey, peerPublic)
                            val cipher = Cipher
                                .getInstance("AES/GCM/NoPadding")
                            cipher.init(
                                Cipher.DECRYPT_MODE, kek,
                                GCMParameterSpec(
                                    128, wk.copyOfRange(0, 12),
                                ),
                            )
                            cipher.doFinal(
                                wk.copyOfRange(12, wk.size),
                            )
                        }.getOrNull() ?: continue
                        try {
                            if (contentKey.size == 32) {
                                openWith(
                                    SecretKeySpec(contentKey, "AES"),
                                )?.let { return it }
                            }
                        } finally {
                            contentKey.fill(0)
                        }
                    }
                }
                return null
            }
            val epk = (envelope["epk"] as? JsonPrimitive)?.content
                ?: return null
            val peerPublic = decodePublicKey(epk)
            for (privateKey in privateKeys) {
                val plain = runCatching {
                    openWith(deriveKey(privateKey, peerPublic))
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
 * 公钥核验标记（修复轮8 单指纹；修复轮9 改设备指纹集合）：
 * 用户当面/电话对过指纹后标记已核验，存的是当时对方
 * 全部设备的指纹集合。对方新增设备/换机/轮换导致集合
 * 变了，状态=CHANGED：界面明示、发送前拦截需用户确认，
 * 不悄悄沿用旧标记。只存本机，不上服务器。
 * 旧版存的单指纹字符串按单元素集合读，兼容迁移。
 */
object E2eVerifiedStore {

    private const val PREFS = "e2e_verified_keys"
    private const val SEPARATOR = ","

    enum class Status { NOT_VERIFIED, VERIFIED, CHANGED }

    /** 单指纹口径（旧调用兼容）：等价于单元素集合。 */
    fun status(
        context: Context,
        peerAccountId: String,
        currentFingerprint: String?,
    ): Status = statusForSet(
        context,
        peerAccountId,
        listOfNotNull(currentFingerprint?.takeIf { it.isNotBlank() }),
    )

    /**
     * 集合口径：没核验过=NOT_VERIFIED；当前集合与核验时
     * 完全一致=VERIFIED；只要增/减/换任何一把=CHANGED
     * （新增设备同样要重新核对，防服务器塞假设备）。
     */
    fun statusForSet(
        context: Context,
        peerAccountId: String,
        currentFingerprints: Collection<String>,
    ): Status {
        val current = currentFingerprints
            .filter { it.isNotBlank() }.toSet()
        if (current.isEmpty()) return Status.NOT_VERIFIED
        val saved = savedFingerprints(context, peerAccountId)
        if (saved.isEmpty()) return Status.NOT_VERIFIED
        return if (saved == current) {
            Status.VERIFIED
        } else {
            Status.CHANGED
        }
    }

    fun savedFingerprints(
        context: Context,
        peerAccountId: String,
    ): Set<String> = prefs(context)
        .getString(peerAccountId, null)
        ?.split(SEPARATOR)
        ?.map { it.trim() }
        ?.filter { it.isNotBlank() }
        ?.toSet()
        ?: emptySet()

    fun markVerified(
        context: Context,
        peerAccountId: String,
        fingerprint: String,
    ) = markVerifiedSet(context, peerAccountId, listOf(fingerprint))

    fun markVerifiedSet(
        context: Context,
        peerAccountId: String,
        fingerprints: Collection<String>,
    ) {
        val value = fingerprints.filter { it.isNotBlank() }
            .distinct().sorted().joinToString(SEPARATOR)
        if (value.isBlank()) return
        prefs(context).edit()
            .putString(peerAccountId, value)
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
