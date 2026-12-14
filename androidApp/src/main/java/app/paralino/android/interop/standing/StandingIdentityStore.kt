package app.paralino.android.interop.standing

import android.content.Context
import android.util.Base64
import app.paralino.android.interop.billing.ParasodiumEntitlementVerifier
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.parasodium.ParasodiumAndroid
import app.paralino.parasodium.Sign

/**
 * 长期授权专用 Ed25519 身份（第二十七阶段 B）。
 *
 * 为什么单独一把钥匙：relay 的 /standing/verify、/standing/revoke
 * 只验 Ed25519（SPKI DER 公钥），而互通请求/会话票据用的是
 * DeviceIdentityStore 的 EC P-256（对方按群组登记公钥验签）。
 * 长期授权此前从未落盘过（设置 UI 未接线），没有旧授权要兼容，
 * 故长期授权统一用本 Ed25519 身份签名：本机判定验签与 relay
 * 同步验签同一把钥匙、同一份签名，不做双签。
 *
 * 私钥（libsodium 64B secret key）经 Android Keystore AES-256-GCM
 * 包裹后存应用私有 prefs（独立别名，与保存库/权益隔离）；
 * 明文只在签名时短暂解出并清零副本。包裹密钥失效/数据损坏时
 * 抛错，绝不静默换新身份——换身份会让已签授权全部验不过，
 * 必须由主人重新设置授权（判定侧 fail-closed 回到逐次确认）。
 */
class StandingIdentityStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val parasodium = ParasodiumAndroid()
    private val wrapper = KeystoreVaultCrypto(KEY_ALIAS)

    /** 本机长期授权公钥（32B raw）；首次调用生成密钥对并包裹落盘。 */
    @Synchronized
    fun publicKeyRaw(): ByteArray {
        prefs.getString(KEY_PUBLIC_KEY, null)?.let { encoded ->
            val raw = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
            if (raw != null && raw.size == Sign.PUBLICKEYBYTES) return raw
        }
        return createIdentity().first
    }

    /** SPKI DER Base64 公钥（relay /standing/ 的 ownerPublicKey 口径）。 */
    fun publicKeySpkiBase64(): String =
        Base64.encodeToString(SPKI_PREFIX + publicKeyRaw(), Base64.NO_WRAP)

    /** 对 canonical 字节做 Ed25519 detached 签名，返回 Base64（64B）。 */
    @Synchronized
    fun signBase64(canonicalBytes: ByteArray): String {
        val secretKey = loadSecretKey()
        try {
            val signedMessage = ByteArray(Sign.BYTES + canonicalBytes.size)
            val ok = parasodium.cryptoSign(
                signedMessage = signedMessage,
                message = canonicalBytes,
                messageLen = canonicalBytes.size.toLong(),
                secretKey = secretKey,
            )
            check(ok) { "长期授权签名失败，请重启应用后再试" }
            return Base64.encodeToString(
                signedMessage.copyOfRange(0, Sign.BYTES),
                Base64.NO_WRAP,
            )
        } finally {
            secretKey.fill(0)
        }
    }

    /**
     * 验本机签发的长期授权（防本地文件篡改）。
     * 任何异常/格式问题返回 false（fail-closed，回到逐次确认窗）。
     */
    fun verify(grant: StandingGrant): Boolean = runCatching {
        val signature = Base64.decode(grant.signatureBase64, Base64.DEFAULT)
        ParasodiumEntitlementVerifier(parasodium).verify(
            payloadBytes = StandingCanonical.standingGrantBytes(grant),
            signature = signature,
            publicKeyRaw = publicKeyRaw(),
        )
    }.getOrDefault(false)

    /**
     * 自检探针：对固定探针字节签名再验签，确认私钥解包、签名、
     * 公钥三者一致。返回失败原因（中文），成功返回 null。
     */
    fun probeSignVerify(): String? = runCatching {
        val probe = "standing-selfcheck-probe".toByteArray(Charsets.UTF_8)
        val signature = Base64.decode(signBase64(probe), Base64.DEFAULT)
        val ok = ParasodiumEntitlementVerifier(parasodium).verify(
            payloadBytes = probe,
            signature = signature,
            publicKeyRaw = publicKeyRaw(),
        )
        if (ok) null else "签名后验签不过，长期授权身份可能已损坏"
    }.getOrElse { error ->
        "签名失败：${error.message ?: error.javaClass.simpleName}"
    }

    @Synchronized
    private fun loadSecretKey(): ByteArray {
        val wrapped = prefs.getString(KEY_WRAPPED_SECRET, null)
        if (wrapped == null) {
            // 还没有身份：先生成（公钥与私钥同批落盘），再走解包路径。
            createIdentity()
        }
        val wrappedBytes = Base64.decode(
            prefs.getString(KEY_WRAPPED_SECRET, null)
                ?: throw IllegalStateException("长期授权身份不可用，请重新设置长期授权"),
            Base64.DEFAULT,
        )
        val secretKey = wrapper.decrypt(wrappedBytes)
        check(secretKey.size == Sign.SECRETKEYBYTES) {
            "长期授权身份已损坏，请重新设置长期授权"
        }
        return secretKey
    }

    /** 生成密钥对并落盘（私钥包裹、公钥明文），返回 raw 公钥 to 占位。 */
    @Synchronized
    private fun createIdentity(): Pair<ByteArray, Unit> {
        val keyPair = parasodium.cryptoSignKeypair()
        val publicKey = keyPair.publicKey.getAsBytes().copyOf()
        val secretKey = keyPair.secretKey.getAsBytes().copyOf()
        try {
            check(publicKey.size == Sign.PUBLICKEYBYTES) { "长期授权身份生成失败" }
            check(secretKey.size == Sign.SECRETKEYBYTES) { "长期授权身份生成失败" }
            val wrapped = wrapper.encrypt(secretKey)
            prefs.edit()
                .putString(
                    KEY_WRAPPED_SECRET,
                    Base64.encodeToString(wrapped, Base64.NO_WRAP),
                )
                .putString(
                    KEY_PUBLIC_KEY,
                    Base64.encodeToString(publicKey, Base64.NO_WRAP),
                )
                .apply()
            return publicKey to Unit
        } finally {
            secretKey.fill(0)
        }
    }

    private companion object {
        const val PREFS_NAME = "interop_standing_identity"
        const val KEY_WRAPPED_SECRET = "wrapped_secret_key_v1"
        const val KEY_PUBLIC_KEY = "public_key_raw_v1"
        const val KEY_ALIAS = "interop_standing_key_wrap"

        /** SPKI DER 前缀（Ed25519 OID 1.3.101.112），44B = 12 前缀 + 32 公钥。 */
        val SPKI_PREFIX = byteArrayOf(
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
        )
    }
}
