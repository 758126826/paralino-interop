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
import javax.crypto.spec.SecretKeySpec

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

    private val appContext = context.applicationContext
    private val prefs = appContext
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
            .putLong(KEY_CREATED_AT, System.currentTimeMillis())
            .commit()
        check(committed) { "device encryption key persist failed" }
    }

    // ---------------- 修复轮8：轮换 / 归档 / 备份 ----------------

    /** 当前密钥生成时间；旧版本没记录返回 0（按已到期处理）。 */
    fun createdAtMs(): Long = prefs.getLong(KEY_CREATED_AT, 0L)

    /**
     * 会话密钥轮换（前向保密可行版）：当前密钥用满
     * [maxAgeMs]（默认 30 天）或 [force] 时，把旧私钥归档
     * （仍可解旧消息）并生成新密钥对。调用方轮换后须重新
     * 登记设备把新公钥发给服务器（GroupClient
     * .refreshedDeviceToken），之后新消息都用新钥；旧钥
     * 即使日后泄露，也只能解轮换前的消息。返回是否轮换。
     */
    @Synchronized
    fun rotateIfNeeded(
        maxAgeMs: Long = DEFAULT_ROTATE_AGE_MS,
        force: Boolean = false,
    ): Boolean = synchronized(LOCK) {
        publicKeyBase64()
        val age = System.currentTimeMillis() - createdAtMs()
        if (!force && createdAtMs() > 0L && age < maxAgeMs) {
            return@synchronized false
        }
        archiveCurrentLocked()
        generateLocked()
        true
    }

    /** 把当前密钥对归档（轮换/导入覆盖前调用，防旧消息解不开）。 */
    private fun archiveCurrentLocked() {
        val public = prefs.getString(KEY_PUBLIC, null) ?: return
        val wrapped = prefs.getString(KEY_WRAPPED_PRIVATE, null)
            ?: return
        val archive = loadArchiveLocked().toMutableList()
        if (archive.none { it.first == public }) {
            archive.add(public to wrapped)
        }
        saveArchiveLocked(archive.takeLast(MAX_ARCHIVED_KEYS))
    }

    /** 全部私钥（当前在前、归档在后）：解密逐把试。 */
    @Synchronized
    fun allPrivateKeys(): List<PrivateKey> = synchronized(LOCK) {
        val keys = mutableListOf<PrivateKey>()
        runCatching { privateKey() }.getOrNull()?.let { keys.add(it) }
        for ((_, wrapped) in loadArchiveLocked()) {
            runCatching {
                val plain = unwrapLocal(
                    Base64.decode(wrapped, Base64.NO_WRAP),
                )
                try {
                    KeyFactory.getInstance("EC")
                        .generatePrivate(PKCS8EncodedKeySpec(plain))
                } finally {
                    plain.fill(0)
                }
            }.getOrNull()?.let { keys.add(it) }
        }
        keys
    }

    /** 归档的旧公钥列表（界面显示保留了几把旧钥）。 */
    fun archivedPublicKeys(): List<String> =
        synchronized(LOCK) { loadArchiveLocked().map { it.first } }

    private fun loadArchiveLocked(): List<Pair<String, String>> {
        val raw = prefs.getString(KEY_ARCHIVE, null) ?: return emptyList()
        return runCatching {
            val array = org.json.JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val public = obj.optString("public")
                val wrapped = obj.optString("wrapped")
                if (public.isBlank() || wrapped.isBlank()) {
                    null
                } else {
                    public to wrapped
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveArchiveLocked(archive: List<Pair<String, String>>) {
        val array = org.json.JSONArray()
        for ((public, wrapped) in archive) {
            array.put(
                org.json.JSONObject()
                    .put("public", public)
                    .put("wrapped", wrapped),
            )
        }
        prefs.edit().putString(KEY_ARCHIVE, array.toString()).commit()
    }

    /**
     * 导出密钥备份码（换机恢复）：当前+归档私钥用用户密码
     * 加密（PBKDF2-HMAC-SHA256 21 万轮 + AES-256-GCM），
     * 备份码 = "MLKEY1:" + base64(JSON)。没有密码解不开，
     * 服务器不参与；密码忘了备份码作废（明示给用户）。
     * 失败返回 null。
     */
    fun exportBackupCode(password: CharArray): String? =
        runCatching {
            require(password.size >= 8) { "password too short" }
            val plain = synchronized(LOCK) {
                publicKeyBase64()
                val archive = org.json.JSONArray()
                for ((public, wrapped) in loadArchiveLocked()) {
                    val privatePlain = unwrapLocal(
                        Base64.decode(wrapped, Base64.NO_WRAP),
                    )
                    archive.put(
                        org.json.JSONObject()
                            .put("public", public)
                            .put(
                                "private",
                                Base64.encodeToString(
                                    privatePlain, Base64.NO_WRAP,
                                ),
                            ),
                    )
                    privatePlain.fill(0)
                }
                val currentPlain = unwrapLocal(
                    Base64.decode(
                        prefs.getString(KEY_WRAPPED_PRIVATE, null)
                            ?: error("no key"),
                        Base64.NO_WRAP,
                    ),
                )
                val json = org.json.JSONObject()
                    .put("public", publicKeyBase64())
                    .put(
                        "private",
                        Base64.encodeToString(
                            currentPlain, Base64.NO_WRAP,
                        ),
                    )
                    .put("archive", archive)
                    .put("createdAt", createdAtMs())
                currentPlain.fill(0)
                json.toString().toByteArray(Charsets.UTF_8)
            }
            try {
                val salt = ByteArray(16).also {
                    java.security.SecureRandom().nextBytes(it)
                }
                val key = deriveBackupKey(password, salt, BACKUP_ITERATIONS)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.ENCRYPT_MODE, key,
                    GCMParameterSpec(TAG_BITS, ByteArray(12).also {
                        java.security.SecureRandom().nextBytes(it)
                    }),
                )
                val envelope = org.json.JSONObject()
                    .put("v", 1)
                    .put("kdf", "PBKDF2WithHmacSHA256")
                    .put("iter", BACKUP_ITERATIONS)
                    .put(
                        "salt",
                        Base64.encodeToString(salt, Base64.NO_WRAP),
                    )
                    .put(
                        "iv",
                        Base64.encodeToString(cipher.iv, Base64.NO_WRAP),
                    )
                    .put(
                        "ct",
                        Base64.encodeToString(
                            cipher.doFinal(plain), Base64.NO_WRAP,
                        ),
                    )
                BACKUP_PREFIX + Base64.encodeToString(
                    envelope.toString().toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP,
                )
            } finally {
                plain.fill(0)
            }
        }.getOrNull()

    /**
     * 导入密钥备份码：密码解开后校验公私钥配对（签名验签），
     * 当前密钥先归档再覆盖，旧消息仍能解。成功返回 true；
     * 密码错/备份码坏返回 false，不动现有密钥。
     * 导入后调用方须重新登记设备发布公钥。
     */
    fun importBackupCode(code: String, password: CharArray): Boolean =
        runCatching {
            val trimmed = code.trim().replace("\\s".toRegex(), "")
            require(trimmed.startsWith(BACKUP_PREFIX)) { "bad prefix" }
            val envelope = org.json.JSONObject(
                String(
                    Base64.decode(
                        trimmed.removePrefix(BACKUP_PREFIX),
                        Base64.DEFAULT,
                    ),
                    Charsets.UTF_8,
                ),
            )
            val salt = Base64.decode(
                envelope.getString("salt"), Base64.DEFAULT,
            )
            val iv = Base64.decode(
                envelope.getString("iv"), Base64.DEFAULT,
            )
            val iterations = envelope.optInt("iter", BACKUP_ITERATIONS)
            require(iterations in 10_000..2_000_000) { "bad iter" }
            val key = deriveBackupKey(password, salt, iterations)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, key,
                GCMParameterSpec(TAG_BITS, iv),
            )
            val plain = cipher.doFinal(
                Base64.decode(envelope.getString("ct"), Base64.DEFAULT),
            )
            try {
                val json = org.json.JSONObject(
                    plain.toString(Charsets.UTF_8),
                )
                val public = json.getString("public")
                val privatePlain = Base64.decode(
                    json.getString("private"), Base64.DEFAULT,
                )
                // 公私钥配对校验：私钥签名、公钥验签，不过不导入。
                val privateKey = KeyFactory.getInstance("EC")
                    .generatePrivate(PKCS8EncodedKeySpec(privatePlain))
                val publicKey = KeyFactory.getInstance("EC")
                    .generatePublic(
                        java.security.spec.X509EncodedKeySpec(
                            Base64.decode(public, Base64.DEFAULT),
                        ),
                    )
                val probe = "mylove-key-backup-probe"
                    .toByteArray(Charsets.UTF_8)
                val signer = java.security.Signature
                    .getInstance("SHA256withECDSA")
                signer.initSign(privateKey)
                signer.update(probe)
                val signature = signer.sign()
                val verifier = java.security.Signature
                    .getInstance("SHA256withECDSA")
                verifier.initVerify(publicKey)
                verifier.update(probe)
                require(verifier.verify(signature)) { "key mismatch" }
                synchronized(LOCK) {
                    // 先归档本机现有密钥（含备份里的旧归档合并），
                    // 再覆盖当前，任何一把旧钥都不丢。
                    runCatching { publicKeyBase64() }
                    archiveCurrentLocked()
                    val merged = loadArchiveLocked().toMutableList()
                    val archiveArray = json.optJSONArray("archive")
                    if (archiveArray != null) {
                        for (i in 0 until archiveArray.length()) {
                            val item = archiveArray.optJSONObject(i)
                                ?: continue
                            val itemPublic = item.optString("public")
                            val itemPrivate = Base64.decode(
                                item.optString("private"),
                                Base64.DEFAULT,
                            )
                            if (itemPublic.isNotBlank() &&
                                itemPublic != public &&
                                merged.none { it.first == itemPublic }
                            ) {
                                merged.add(
                                    itemPublic to Base64.encodeToString(
                                        wrapLocal(itemPrivate),
                                        Base64.NO_WRAP,
                                    ),
                                )
                            }
                            itemPrivate.fill(0)
                        }
                    }
                    saveArchiveLocked(merged.takeLast(MAX_ARCHIVED_KEYS))
                    val committed = prefs.edit()
                        .putString(KEY_PUBLIC, public)
                        .putString(
                            KEY_WRAPPED_PRIVATE,
                            Base64.encodeToString(
                                wrapLocal(privatePlain),
                                Base64.NO_WRAP,
                            ),
                        )
                        .putLong(
                            KEY_CREATED_AT,
                            json.optLong(
                                "createdAt",
                                System.currentTimeMillis(),
                            ),
                        )
                        .commit()
                    check(committed) { "import persist failed" }
                }
                privatePlain.fill(0)
                true
            } finally {
                plain.fill(0)
            }
        }.getOrDefault(false)

    private fun deriveBackupKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): SecretKey {
        val spec = javax.crypto.spec.PBEKeySpec(
            password, salt, iterations, 256,
        )
        val factory = javax.crypto.SecretKeyFactory
            .getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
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
        const val KEY_CREATED_AT = "enc_created_at"
        const val KEY_ARCHIVE = "enc_archive"
        const val MAX_ARCHIVED_KEYS = 8
        const val DEFAULT_ROTATE_AGE_MS = 30L * 24 * 60 * 60 * 1000
        const val BACKUP_PREFIX = "MLKEY1:"
        const val BACKUP_ITERATIONS = 210_000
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
