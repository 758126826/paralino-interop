package app.paralino.android.interop.standing

import app.paralino.android.utils.L10n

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
 * 明文只在签名时短暂解出并清零副本。
 *
 * 根因修复（授权「未保存成功」/验签不过/同步 SIGNATURE_INVALID）：
 * - 全局锁：本类被多处各建一份实例（仓储、判定侧、界面），旧代码
 *   @Synchronized 只锁单实例，首次并发创建会生成两把身份互相覆盖，
 *   先签的授权随即验不过。现在所有实例共用一把进程级锁。
 * - 同步落盘：旧代码 prefs.apply() 异步写，进程随即被杀就丢身份，
 *   而授权文件已落盘，重启后签名永远验不过。现在 commit() 并校验
 *   返回值 + 读回，落盘失败直接抛错、不签发。
 * - 半损坏不静默换钥：只有公钥没有私钥（或反之）时旧代码会生成
 *   新身份覆盖另一半。现抛 [StandingIdentityCorruptException]，
 *   由主人本机重新保存流程显式 [resetIdentity] 后重签新版本；
 *   判定/验签路径绝不自动换钥（fail-closed 回到逐次确认）。
 *   只有私钥时可从 secret key 末 32 字节恢复公钥，不必换钥。
 */
class StandingIdentityCorruptException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/** 长期授权 Ed25519 身份存储（见文件头根因修复说明）。 */
class StandingIdentityStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val parasodium = ParasodiumAndroid()
    private val wrapper = KeystoreVaultCrypto(KEY_ALIAS)

    /** 本机长期授权公钥（32B raw）；首次调用生成密钥对并同步落盘。 */
    fun publicKeyRaw(): ByteArray = synchronized(LOCK) {
        val storedPublic = prefs.getString(KEY_PUBLIC_KEY, null)?.let { encoded ->
            runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
                ?.takeIf { it.size == Sign.PUBLICKEYBYTES }
        }
        val hasSecret = prefs.getString(KEY_WRAPPED_SECRET, null) != null
        when {
            storedPublic != null && hasSecret -> storedPublic
            storedPublic != null -> throw StandingIdentityCorruptException(
                L10n.t("长期授权身份只剩公钥、私钥丢失，请重新开通长期授权"),
            )
            hasSecret -> {
                // libsodium secret key = seed(32) || public key(32)，可恢复公钥。
                val secretKey = loadSecretKeyLocked()
                try {
                    val recovered = secretKey.copyOfRange(
                        Sign.SECRETKEYBYTES - Sign.PUBLICKEYBYTES,
                        Sign.SECRETKEYBYTES,
                    )
                    check(
                        prefs.edit().putString(
                            KEY_PUBLIC_KEY,
                            Base64.encodeToString(recovered, Base64.NO_WRAP),
                        ).commit(),
                    ) { L10n.t("长期授权身份保存失败，请重试") }
                    recovered
                } finally {
                    secretKey.fill(0)
                }
            }
            else -> createIdentityLocked().first
        }
    }

    /**
     * 主人本机显式重置身份：仅供重新保存/撤销流程在身份损坏时调用
     * （见 StandingGrantRepository），随后重签新版本授权。远程命令、
     * 判定、验签路径永远不得调用——静默换钥会让已签授权全部失效。
     */
    fun resetIdentity() {
        synchronized(LOCK) {
            check(prefs.edit().clear().commit()) {
                L10n.t("长期授权身份重置失败，请重试")
            }
            runCatching { wrapper.deleteKey() }
        }
    }

    /** SPKI DER Base64 公钥（relay /standing/ 的 ownerPublicKey 口径）。 */
    fun publicKeySpkiBase64(): String =
        Base64.encodeToString(SPKI_PREFIX + publicKeyRaw(), Base64.NO_WRAP)

    /** 对 canonical 字节做 Ed25519 detached 签名，返回 Base64（64B）。 */
    fun signBase64(canonicalBytes: ByteArray): String = synchronized(LOCK) {
        val secretKey = loadSecretKeyLocked()
        try {
            val signedMessage = ByteArray(Sign.BYTES + canonicalBytes.size)
            val ok = parasodium.cryptoSign(
                signedMessage = signedMessage,
                message = canonicalBytes,
                messageLen = canonicalBytes.size.toLong(),
                secretKey = secretKey,
            )
            check(ok) { L10n.t("长期授权签名失败，请重启应用后再试") }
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
        if (ok) null else L10n.t("签名后验签不过，长期授权身份可能已损坏")
    }.getOrElse { error ->
        L10n.tp(L10n.t("签名失败："), (error.message ?: error.javaClass.simpleName))
    }

    /** 调用方必须已持 [LOCK]。 */
    private fun loadSecretKeyLocked(): ByteArray {
        if (prefs.getString(KEY_WRAPPED_SECRET, null) == null) {
            if (prefs.getString(KEY_PUBLIC_KEY, null) != null) {
                throw StandingIdentityCorruptException(
                    L10n.t("长期授权身份只剩公钥、私钥丢失，请重新开通长期授权"),
                )
            }
            // 还没有身份：先生成（公钥与私钥同批同步落盘），再走解包路径。
            createIdentityLocked()
        }
        val wrappedBytes = try {
            Base64.decode(
                prefs.getString(KEY_WRAPPED_SECRET, null)
                    ?: throw StandingIdentityCorruptException(
                        L10n.t("长期授权身份不可用，请重新开通长期授权"),
                    ),
                Base64.DEFAULT,
            )
        } catch (error: StandingIdentityCorruptException) {
            throw error
        } catch (error: Exception) {
            throw StandingIdentityCorruptException(
                L10n.t("长期授权身份已损坏，请重新开通长期授权"), error,
            )
        }
        val secretKey = try {
            wrapper.decrypt(wrappedBytes)
        } catch (error: Exception) {
            // 包裹密钥失效（清数据/备份恢复到新机等）：明确报损坏，
            // 由主人重新保存时重置身份重签，不在此静默换钥。
            throw StandingIdentityCorruptException(
                L10n.t("长期授权身份已损坏，请重新开通长期授权"), error,
            )
        }
        if (secretKey.size != Sign.SECRETKEYBYTES) {
            secretKey.fill(0)
            throw StandingIdentityCorruptException(
                L10n.t("长期授权身份已损坏，请重新开通长期授权"),
            )
        }
        return secretKey
    }

    /** 生成密钥对并同步落盘（私钥包裹、公钥明文）。调用方必须已持 [LOCK]。 */
    private fun createIdentityLocked(): Pair<ByteArray, Unit> {
        val keyPair = parasodium.cryptoSignKeypair()
        val publicKey = keyPair.publicKey.getAsBytes().copyOf()
        val secretKey = keyPair.secretKey.getAsBytes().copyOf()
        try {
            check(publicKey.size == Sign.PUBLICKEYBYTES) { L10n.t("长期授权身份生成失败") }
            check(secretKey.size == Sign.SECRETKEYBYTES) { L10n.t("长期授权身份生成失败") }
            val wrapped = wrapper.encrypt(secretKey)
            // commit 同步落盘并读回校验：apply 异步写在进程被杀时会丢
            // 身份、留下验不过的授权文件，是「未保存成功」根因之一。
            val committed = prefs.edit()
                .putString(
                    KEY_WRAPPED_SECRET,
                    Base64.encodeToString(wrapped, Base64.NO_WRAP),
                )
                .putString(
                    KEY_PUBLIC_KEY,
                    Base64.encodeToString(publicKey, Base64.NO_WRAP),
                )
                .commit()
            check(
                committed &&
                    prefs.getString(KEY_WRAPPED_SECRET, null) != null &&
                    prefs.getString(KEY_PUBLIC_KEY, null) != null,
            ) { L10n.t("长期授权身份保存失败，请重试") }
            return publicKey to Unit
        } finally {
            secretKey.fill(0)
        }
    }

    private companion object {
        /** 进程级全局锁：多实例共用，防首次创建身份互相覆盖。 */
        val LOCK = Any()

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
