package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.android.interop.vault.VaultCrypto
import app.paralino.parasodium.Parasodium
import app.paralino.parasodium.Sign
import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * 权益令牌验签与本地存储（第六阶段 B 组）。
 *
 * 令牌格式（与服务器 A 组契约，订单与激活码兑换共用同一格式）：
 * ```
 * base64url(canonicalJsonPayload) + "." + base64url(ed25519Signature)
 * canonicalJsonPayload 固定键序、无空格、UTF-8：
 * {"accountId":...,"deviceId":...,"features":["camera.back",...],
 *  "issuedAt":...,"orderId":...,"productId":"paid_features_v1","expiresAt":0}
 * ```
 * - features 为 wireName 数组，按字典序排序、去重；
 * - expiresAt = 0 表示永久（¥50 买断）；非 0 为 epoch 毫秒；
 * - issuedAt 为 epoch 毫秒；
 * - 签名对象是 canonical JSON 的 UTF-8 字节本身（不是 base64url 段）。
 *   这是与 A 组对接的关键假设，联调时必须确认；若服务器签的是
 *   base64url 段字符串，只改 [EntitlementTokenCodec] 一处并同步测试向量。
 * - 激活码兑换的令牌 orderId 字段由服务器填兑换记录 ID（或激活码批次 ID），
 *   客户端不区分来源判读，来源另记元数据（[EntitlementSource]）。
 *
 * 验签选型（minSdk 29）：
 * - java.security 的 Ed25519（KeyFactory/Signature "Ed25519"）要 API 33+，
 *   不能作为唯一路径，否则 Android 10–12 设备无法验签；
 * - 项目已带 parasodium（libsodium），其 crypto_sign_* 就是 Ed25519，
 *   [Parasodium.cryptoSignOpen] 在全部支持版本可用，故优先复用，
 *   不新增 BouncyCastle 依赖（体积大、与系统 BC provider 易冲突）。
 * - parasodium 目前只有 combined 形式 crypto_sign_open（签名||消息），
 *   没有 detached 的 crypto_sign_verify_detached；本文件用
 *   「拼签名||payload 调 cryptoSignOpen，再比对还原出的消息」实现验签，
 *   效果等价。将来给 parasodium 补 detached 绑定时只换
 *   [ParasodiumEntitlementVerifier] 内部实现，接口不变。
 * - 服务器公钥为 32 字节 raw Ed25519 公钥；若服务器给 SPKI DER（44 字节，
 *   前缀 302a300506032b6570032100），[EntitlementPublicKey.normalize] 自动剥前缀。
 *
 * 存储与防篡改（如实说明边界）：
 * - 令牌与元数据经 Android Keystore AES-256-GCM 加密后存 SharedPreferences
 *   （复用 vault 的 [KeystoreVaultCrypto]，独立别名 interop_billing_key）；
 * - 每次加载都重新验签，绝不存、绝不读「已购=true」明文开关；
 *   改 prefs、换令牌、伪造令牌都会在验签或 GCM 认证处失败 → 按未购处理；
 * - 令牌哈希、包签名指纹校验只是辅助（提高改包成本、便于发现异常），
 *   客户端破解无法绝对防住：攻击者改掉验签代码本身即可绕过本地门禁。
 *   真正兜底是服务器侧：激活码一次性兑换、权益与账号/设备绑定、撤销名单、
 *   异常兑换监控。付费功能是本机 P2P 能力，服务器无法逐帧拦截，
 *   这一点产品上要心里有数，不要宣传「绝对防破解」。
 *
 * 公钥 pinning：
 * - 首选公钥内置：发布前把服务器 Ed25519 公钥填入
 *   [EntitlementPublicKey.BUILT_IN_BASE64URL]（公钥不是密钥，可以进代码），
 *   之后服务器拉取的公钥必须与内置一致，不一致拒绝验签并报错；
 * - 内置为空（开发期）时走 TOFU：首次从服务器拉取后加密固定（pin），
 *   后续拉取不一致拒绝并提示联系客服 / 更新 App，绝不静默换钥。
 *   TOFU 弱于内置（首次拉取若被中间人替换就 pin 错），正式版必须内置。
 * - 服务器换钥流程：新版 App 内置新公钥（或双公钥过渡）→ 服务器切换签名钥 →
 *   老令牌在过渡期用旧公钥仍可验。不要只在服务器换钥不发版。
 *
 * 离线与撤销：
 * - 永久令牌离线可用，不因没网把已付费用户锁在门外；
 * - 在线撤销校验：App 启动 / 进入付费功能前，若距上次服务器校验超过
 *   [EntitlementStoreConfig.recheckIntervalMs]（默认 24h）且有网，
 *   查一次 /entitlement/status；查到 refunded/revoked 立即记录并失效；
 * - 联系不上服务器不失效：超过 [EntitlementStoreConfig.offlineGraceMs]
 *   （默认 7 天）只提示「联网确认权益状态」，默认不硬锁
 *   （[EntitlementStoreConfig.hardBlockAfterGrace] = false）。
 *   理由：¥50 买断用户可能长期离线，硬锁误伤正常用户；
 *   退款撤销在下次联网时生效。若将来改订阅制，靠令牌 expiresAt 本身过期，
 *   不靠离线硬锁。
 */

/** Ed25519 验签接口。实现必须真验签，任何异常返回 false（fail-closed）。 */
interface EntitlementVerifier {
    /**
     * 校验 [signature]（64 字节）确为 [publicKeyRaw]（32 字节 raw 公钥）
     * 对应私钥对 [payloadBytes]（canonical JSON 字节）的 Ed25519 签名。
     */
    fun verify(payloadBytes: ByteArray, signature: ByteArray, publicKeyRaw: ByteArray): Boolean
}

/**
 * parasodium 实现：crypto_sign_open 是 combined 形式，
 * 输入「签名(64) || 消息」，成功时输出还原的消息。
 * 故拼 signedMessage = signature + payload 调之，再逐字节比对输出与 payload，
 * 两步都过才算验签成功（只看返回值不够，必须比对消息防实现差异）。
 */
class ParasodiumEntitlementVerifier(
    private val parasodium: Parasodium,
) : EntitlementVerifier {

    override fun verify(
        payloadBytes: ByteArray,
        signature: ByteArray,
        publicKeyRaw: ByteArray,
    ): Boolean {
        if (signature.size != Sign.BYTES) return false
        if (publicKeyRaw.size != Sign.PUBLICKEYBYTES) return false
        if (payloadBytes.isEmpty()) return false
        return runCatching {
            val signedMessage = signature + payloadBytes
            val opened = ByteArray(payloadBytes.size)
            val ok = parasodium.cryptoSignOpen(
                message = opened,
                signedMessage = signedMessage,
                signedMessageLen = signedMessage.size.toLong(),
                publicKey = publicKeyRaw,
            )
            ok && MessageDigest.isEqual(opened, payloadBytes)
        }.getOrDefault(false)
    }
}

/** 服务器公钥的规范化与指纹。 */
object EntitlementPublicKey {

    /**
     * 内置公钥（base64url，32 字节 raw 或 44 字节 SPKI DER 均可）。
     * TODO(发布前必填)：填入服务器 Ed25519 公钥。为空时走 TOFU pinning，
     * 正式版不允许为空发布——发布检查清单见 BILLING_ANDROID.md。
     * 这是公钥不是私钥，进代码、进日志指纹都安全；私钥只在服务器。
     */
    const val BUILT_IN_BASE64URL: String = ""

    /** SPKI DER 前缀（Ed25519 OID 1.3.101.112），44 字节 = 12 前缀 + 32 公钥。 */
    private val SPKI_PREFIX = byteArrayOf(
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
    )

    /**
     * 把服务器给的公钥字符串规范化为 32 字节 raw。
     * 接受 base64url / 标准 base64，接受 raw / SPKI DER；其余返回 null。
     */
    fun normalize(encoded: String): ByteArray? {
        val decoded = decodeBase64Lenient(encoded.trim()) ?: return null
        return when {
            decoded.size == Sign.PUBLICKEYBYTES -> decoded
            decoded.size == SPKI_PREFIX.size + Sign.PUBLICKEYBYTES &&
                decoded.copyOfRange(0, SPKI_PREFIX.size).contentEquals(SPKI_PREFIX) ->
                decoded.copyOfRange(SPKI_PREFIX.size, decoded.size)
            else -> null
        }
    }

    /** 内置公钥规范化结果；未填或填错为 null（开发期走 TOFU）。 */
    fun builtIn(): ByteArray? =
        BUILT_IN_BASE64URL.takeIf { it.isNotBlank() }?.let { normalize(it) }

    /** 公钥指纹（SHA-256 十六进制），供 pinning 比对、客服排查、发布核对。 */
    fun fingerprint(publicKeyRaw: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKeyRaw)
            .joinToString("") { "%02x".format(it) }

    internal fun decodeBase64Lenient(value: String): ByteArray? {
        if (value.isEmpty()) return null
        // 先按 base64url 解，失败再按标准 base64 解；补齐缺失的 padding。
        val padded = value + "=".repeat((4 - value.length % 4) % 4)
        return runCatching { Base64.getUrlDecoder().decode(padded) }
            .recoverCatching { Base64.getDecoder().decode(padded) }
            .getOrNull()
    }
}

/** 令牌解析 / 验签结果。失败原因只给粗分类，不回显令牌内容。 */
sealed interface EntitlementTokenResult {
    data class Valid(val entitlement: Entitlement) : EntitlementTokenResult
    data class Invalid(val reason: Reason) : EntitlementTokenResult

    enum class Reason(val label: String) {
        MALFORMED(L10n.t("令牌格式错误")),
        NON_CANONICAL(L10n.t("令牌内容不规范")),
        BAD_SIGNATURE(L10n.t("令牌签名无效")),
        WRONG_ACCOUNT(L10n.t("令牌不属于当前账号")),
        WRONG_DEVICE(L10n.t("令牌不属于当前设备")),
        UNKNOWN_PRODUCT(L10n.t("令牌商品未知")),
    }
}

/**
 * 令牌编解码与验签。纯逻辑（除注入的 [EntitlementVerifier]），可单测。
 *
 * 严格性（防「改字段不改签名」类篡改）：
 * - payload 必须能按固定键序重新 canonical 化且与原字节逐字节相等，
 *   多字段、少字段、键序不对、features 未排序、数字带小数等一律拒绝；
 * - 签名必须 64 字节且验签通过；
 * - accountId / deviceId 若传入期望值必须匹配（防把别人令牌拷过来用）；
 * - productId 必须是已知商品。
 */
class EntitlementTokenCodec(
    private val verifier: EntitlementVerifier,
    private val knownProductIds: Set<String> = setOf(Product.PAID_FEATURES_V1_ID),
) {

    fun parseAndVerify(
        token: String,
        publicKeyRaw: ByteArray,
        expectedAccountId: String? = null,
        expectedDeviceId: String? = null,
        source: EntitlementSource = EntitlementSource.UNKNOWN,
    ): EntitlementTokenResult {
        val parts = token.trim().split(".")
        if (parts.size != 2) return invalid(EntitlementTokenResult.Reason.MALFORMED)
        val payloadBytes = EntitlementPublicKey.decodeBase64Lenient(parts[0])
            ?: return invalid(EntitlementTokenResult.Reason.MALFORMED)
        val signature = EntitlementPublicKey.decodeBase64Lenient(parts[1])
            ?: return invalid(EntitlementTokenResult.Reason.MALFORMED)
        if (signature.size != Sign.BYTES) {
            return invalid(EntitlementTokenResult.Reason.MALFORMED)
        }

        val payload = parsePayload(payloadBytes)
            ?: return invalid(EntitlementTokenResult.Reason.MALFORMED)

        // canonical 逐字节比对：解析出的字段重新拼 canonical，必须与原文一致。
        if (!canonicalBytes(payload).contentEquals(payloadBytes)) {
            return invalid(EntitlementTokenResult.Reason.NON_CANONICAL)
        }
        if (payload.productId !in knownProductIds) {
            return invalid(EntitlementTokenResult.Reason.UNKNOWN_PRODUCT)
        }
        if (expectedAccountId != null && payload.accountId != expectedAccountId) {
            return invalid(EntitlementTokenResult.Reason.WRONG_ACCOUNT)
        }
        if (expectedDeviceId != null && payload.deviceId != expectedDeviceId) {
            return invalid(EntitlementTokenResult.Reason.WRONG_DEVICE)
        }
        if (!verifier.verify(payloadBytes, signature, publicKeyRaw)) {
            return invalid(EntitlementTokenResult.Reason.BAD_SIGNATURE)
        }
        return EntitlementTokenResult.Valid(
            Entitlement(
                accountId = payload.accountId,
                deviceId = payload.deviceId,
                productId = payload.productId,
                orderId = payload.orderId,
                featuresWireNames = payload.features,
                issuedAt = payload.issuedAt,
                expiresAt = payload.expiresAt,
                status = EntitlementStatus.ACTIVE,
                source = source,
            ),
        )
    }

    private fun invalid(reason: EntitlementTokenResult.Reason) =
        EntitlementTokenResult.Invalid(reason)

    /** 令牌 payload 字段（键序见 canonicalBytes，勿改序）。 */
    data class Payload(
        val accountId: String,
        val deviceId: String,
        val features: List<String>,
        val issuedAt: Long,
        val orderId: String,
        val productId: String,
        val expiresAt: Long,
    )

    private fun parsePayload(payloadBytes: ByteArray): Payload? = runCatching {
        val root = Json.parseToJsonElement(payloadBytes.toString(Charsets.UTF_8)).jsonObject
        // 字段集合必须恰好是契约七键，多一个少一个都拒绝（防塞私货字段）。
        if (root.keys != EXPECTED_KEYS) return null
        val featuresElement = root["features"] as? JsonArray ?: return null
        val features = featuresElement.map { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        }
        // features 必须已排序去重且非空，否则 canonical 比对也会失败，这里先明确拒绝。
        if (features.isEmpty() || features != features.sorted().distinct()) return null
        Payload(
            accountId = root.stringField("accountId") ?: return null,
            deviceId = root.stringField("deviceId") ?: return null,
            features = features,
            issuedAt = root.longField("issuedAt") ?: return null,
            orderId = root.stringField("orderId") ?: return null,
            productId = root.stringField("productId") ?: return null,
            expiresAt = root.longField("expiresAt") ?: return null,
        ).takeIf {
            it.accountId.isNotBlank() && it.deviceId.isNotBlank() &&
                it.orderId.isNotBlank() && it.productId.isNotBlank() &&
                it.issuedAt > 0 && it.expiresAt >= 0 &&
                (it.expiresAt == 0L || it.expiresAt > it.issuedAt)
        }
    }.getOrNull()

    private fun JsonObject.stringField(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.longField(name: String): Long? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        // 只接受整数十进制（拒绝 1e12、1.0 等写法，canonical 比对的第二道防线）。
        return primitive.content.toLongOrNull()
    }

    companion object {
        private val EXPECTED_KEYS = setOf(
            "accountId", "deviceId", "features", "issuedAt",
            "orderId", "productId", "expiresAt",
        )

        /**
         * canonical JSON 字节，固定键序：
         * accountId, deviceId, features, issuedAt, orderId, productId, expiresAt。
         * 手写拼接保证与服务器 JSON.stringify 逐字节一致（转义规则同
         * standing/StandingGrantCrypto.kt）。服务器实现必须用同一键序与转义。
         */
        fun canonicalBytes(payload: Payload): ByteArray {
            val sb = StringBuilder()
            sb.append('{')
            sb.append("\"accountId\":").append(jsonString(payload.accountId))
            sb.append(",\"deviceId\":").append(jsonString(payload.deviceId))
            sb.append(",\"features\":[")
            sb.append(payload.features.joinToString(",") { jsonString(it) })
            sb.append(']')
            sb.append(",\"issuedAt\":").append(payload.issuedAt)
            sb.append(",\"orderId\":").append(jsonString(payload.orderId))
            sb.append(",\"productId\":").append(jsonString(payload.productId))
            sb.append(",\"expiresAt\":").append(payload.expiresAt)
            sb.append('}')
            return sb.toString().toByteArray(Charsets.UTF_8)
        }

        private fun jsonString(value: String): String {
            val sb = StringBuilder(value.length + 2)
            sb.append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\b' -> sb.append("\\b")
                    '\u000C' -> sb.append("\\f")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch < ' ') {
                        sb.append("\\u")
                        sb.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
            sb.append('"')
            return sb.toString()
        }
    }
}

/** 离线 / 撤销校验节奏配置，见文件头「离线与撤销」。 */
data class EntitlementStoreConfig(
    /** 距上次服务器校验超过此时长且有网时，触发一次在线撤销校验。默认 24h。 */
    val recheckIntervalMs: Long = 24L * 60 * 60 * 1000,
    /** 联系不上服务器的宽限期。默认 7 天：期内无提示，超期提示联网确认。 */
    val offlineGraceMs: Long = 7L * 24 * 60 * 60 * 1000,
    /** 超过宽限是否硬锁付费功能。买断默认 false（不误伤离线用户）。 */
    val hardBlockAfterGrace: Boolean = false,
)

/** 本地权益加载结果。Tampered 与 None 对门禁等价（按未购），但 UI 文案不同。 */
sealed interface EntitlementLoadResult {
    /** 本机无令牌（从未购买 / 已清除）。 */
    data object None : EntitlementLoadResult

    /** 令牌验签通过。[needsServerRecheck] / [offlineGraceExceeded] 供 UI 决定是否联网校验 / 提示。 */
    data class Valid(
        val entitlement: Entitlement,
        val lastServerCheckAt: Long?,
        val needsServerRecheck: Boolean,
        val offlineGraceExceeded: Boolean,
    ) : EntitlementLoadResult

    /** 本地数据被篡改或损坏（GCM 认证失败 / 验签失败 / 哈希不符）。按未购处理并提示恢复购买。 */
    data class Tampered(val detail: String) : EntitlementLoadResult
}

/**
 * 包签名完整性辅助检查接口。只是提高改包成本的辅助手段，不是放行依据：
 * 检查失败时建议记录异常并提示从官方渠道重装，不要单独凭它锁死正版用户
 * （渠道包签名不同、调试包等都会误报）。期望指纹为空时不强制。
 */
interface PackageIntegrityChecker {
    /** 返回 true = 包签名与期望一致，或未配置期望指纹（不强制）。 */
    fun isPackageSignatureExpected(): Boolean

    /** 当前包签名证书 SHA-256 指纹（十六进制），取不到为 null。供发布核对。 */
    fun currentSignatureFingerprint(): String?
}

/**
 * Android 实现：读自身签名证书指纹与期望值比对。
 * GET_SIGNING_CERTIFICATES 为 API 28+，minSdk 29 可直接用，无需版本守卫；
 * 旧版 GET_SIGNATURES 已废弃不用。
 */
class AndroidPackageIntegrityChecker(
    private val context: Context,
    /** 期望的发布签名指纹（SHA-256 十六进制，无冒号）。发布前填入；为空不强制。 */
    private val expectedFingerprint: String = "",
) : PackageIntegrityChecker {

    override fun currentSignatureFingerprint(): String? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNATURES,
            )
        }
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        val first = signatures?.firstOrNull() ?: return null
        MessageDigest.getInstance("SHA-256").digest(first.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }.getOrNull()

    override fun isPackageSignatureExpected(): Boolean {
        if (expectedFingerprint.isBlank()) return true
        val current = currentSignatureFingerprint() ?: return false
        return current.equals(expectedFingerprint.replace(":", ""), ignoreCase = true)
    }
}

/**
 * 权益本地存储：加密落盘 + 每次加载重验签 + 公钥 pinning + 撤销状态记录。
 *
 * 线程：SharedPreferences 本身线程安全；本类方法同步 IO 轻量（小数据），
 * 但验签与解密不要在主线程频繁调用——进入付费功能前调用一次即可，
 * 结果由上层缓存到 ViewModel，不要每帧查。
 */
class EntitlementStore(
    context: Context,
    private val codec: EntitlementTokenCodec,
    private val config: EntitlementStoreConfig = EntitlementStoreConfig(),
    private val crypto: VaultCrypto = KeystoreVaultCrypto(KEY_ALIAS),
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    /** 加密元数据：来源、保存时间、上次服务器校验、服务器状态、令牌哈希。 */
    @Serializable
    private data class StoredMeta(
        val source: String = EntitlementSource.UNKNOWN.name,
        val savedAt: Long = 0,
        val lastServerCheckAt: Long? = null,
        /** 服务器确认的状态名（ACTIVE / REVOKED）；null = 从未在线校验过。 */
        val serverStatus: String? = null,
        /** 令牌 SHA-256 十六进制，辅助篡改检测（与令牌分开加密存储）。 */
        val tokenHash: String = "",
    )

    /**
     * 验签并保存一份新令牌（订单 paid / 激活码兑换 / 恢复购买后调用）。
     * 验签不过不落盘，直接返回 Invalid，绝不先存后验。
     *
     * @param publicKeyRaw 已 pinning 校验过的服务器公钥（见 [resolvePublicKey]）。
     */
    @Synchronized
    fun saveVerifiedToken(
        token: String,
        publicKeyRaw: ByteArray,
        source: EntitlementSource,
        expectedAccountId: String? = null,
        expectedDeviceId: String? = null,
    ): EntitlementTokenResult {
        val result = codec.parseAndVerify(
            token = token,
            publicKeyRaw = publicKeyRaw,
            expectedAccountId = expectedAccountId,
            expectedDeviceId = expectedDeviceId,
            source = source,
        )
        if (result !is EntitlementTokenResult.Valid) return result
        // 保存前确保公钥已固定：与已有 pin / 内置不一致的公钥验出的令牌不落盘；
        // 尚无 pin 时把这把公钥固定下来，保证之后离线 load 能重验签。
        val existingPin = pinnedPublicKey()
        if (existingPin != null && !existingPin.contentEquals(publicKeyRaw)) {
            return EntitlementTokenResult.Invalid(EntitlementTokenResult.Reason.BAD_SIGNATURE)
        }
        if (existingPin == null) {
            prefs.edit()
                .putString(KEY_PINNED_PUBLIC_KEY, encryptToBase64(publicKeyRaw))
                .commit()
        }
        val meta = StoredMeta(
            source = source.name,
            savedAt = nowProvider(),
            lastServerCheckAt = nowProvider(),
            serverStatus = EntitlementStatus.ACTIVE.name,
            tokenHash = tokenHash(token),
        )
        val committed = prefs.edit()
            .putString(KEY_TOKEN, encryptToBase64(token.trim().toByteArray(Charsets.UTF_8)))
            .putString(KEY_META, encryptToBase64(json.encodeToString(meta).toByteArray(Charsets.UTF_8)))
            .commit()
        check(committed) { L10n.t("权益令牌保存失败（本地存储写入失败）") }
        return result
    }

    /**
     * 加载并重验签本地权益。公钥取 pinning 结果（内置优先，其次已 pin 的）；
     * 两者都没有（从未联网拉过公钥且未内置）时无法验签，按 Tampered 处理并
     * 提示联网恢复——正常流程保存令牌前已 pin 公钥，不应走到这里。
     */
    @Synchronized
    fun load(expectedAccountId: String? = null, expectedDeviceId: String? = null): EntitlementLoadResult {
        val encryptedToken = prefs.getString(KEY_TOKEN, null)
            ?: return EntitlementLoadResult.None
        val token = decryptFromBase64(encryptedToken)?.toString(Charsets.UTF_8)
            ?: return EntitlementLoadResult.Tampered(L10n.t("权益数据损坏或被篡改"))
        val meta = loadMeta()
        if (meta != null && meta.tokenHash.isNotEmpty() && meta.tokenHash != tokenHash(token)) {
            return EntitlementLoadResult.Tampered(L10n.t("权益数据校验不符"))
        }
        val publicKey = pinnedPublicKey()
            ?: return EntitlementLoadResult.Tampered(L10n.t("缺少验签公钥，请联网恢复购买"))
        val source = meta?.source?.let { name ->
            EntitlementSource.entries.firstOrNull { it.name == name }
        } ?: EntitlementSource.UNKNOWN
        return when (
            val result = codec.parseAndVerify(
                token = token,
                publicKeyRaw = publicKey,
                expectedAccountId = expectedAccountId,
                expectedDeviceId = expectedDeviceId,
                source = source,
            )
        ) {
            is EntitlementTokenResult.Invalid ->
                EntitlementLoadResult.Tampered(L10n.tp(L10n.t("权益令牌无效（"), (result.reason.label), "）"))
            is EntitlementTokenResult.Valid -> {
                val now = nowProvider()
                val lastCheck = meta?.lastServerCheckAt
                // 服务器已确认撤销：叠加到权益状态，门禁立即失效。
                val entitlement = if (meta?.serverStatus == EntitlementStatus.REVOKED.name) {
                    result.entitlement.copy(status = EntitlementStatus.REVOKED)
                } else {
                    result.entitlement
                }
                val sinceCheck = if (lastCheck == null) Long.MAX_VALUE else now - lastCheck
                EntitlementLoadResult.Valid(
                    entitlement = entitlement,
                    lastServerCheckAt = lastCheck,
                    needsServerRecheck = sinceCheck >= config.recheckIntervalMs,
                    offlineGraceExceeded = sinceCheck >= config.offlineGraceMs,
                )
            }
        }
    }

    /** 门禁便捷入口：有效权益或 null（未购 / 篡改 / 无公钥都为 null，按未购走付费页）。 */
    fun loadEntitlementOrNull(
        expectedAccountId: String? = null,
        expectedDeviceId: String? = null,
    ): Entitlement? =
        (load(expectedAccountId, expectedDeviceId) as? EntitlementLoadResult.Valid)?.entitlement

    /**
     * 取验签通过的权益令牌原文，供向服务器出示（第十一阶段完整图密钥
     * 释放 POST /screenshot/key/release 的 entitlementToken）。
     * 仅当本地令牌重验签通过、未撤销、未过期且含完整截屏功能
     * （screen.capture）时返回；否则返回 null，调用方按未付费处理、
     * 不得向服务器申请。令牌只许放 POST body 走 https，
     * 不写日志、不落盘、不进审计。
     */
    @Synchronized
    fun loadRawTokenForServerCall(
        expectedAccountId: String? = null,
        expectedDeviceId: String? = null,
    ): String? {
        val valid = load(expectedAccountId, expectedDeviceId)
            as? EntitlementLoadResult.Valid ?: return null
        val entitlement = valid.entitlement
        if (entitlement.status == EntitlementStatus.REVOKED ||
            entitlement.isExpiredAt(nowProvider()) ||
            !entitlement.covers(app.paralino.android.interop.model.ConsentScope.SCREEN_CAPTURE)
        ) {
            return null
        }
        val encryptedToken = prefs.getString(KEY_TOKEN, null) ?: return null
        return decryptFromBase64(encryptedToken)?.toString(Charsets.UTF_8)
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * 记录一次在线校验结论（/entitlement/status 或订单状态查到退款撤销时调用）。
     * [revoked] true 立即失效（下次 load 即 REVOKED）；false 更新校验时间。
     * 只更新元数据，不动令牌本身——撤销是服务器状态叠加，令牌签名仍然有效，
     * 这样客服解除误撤销后联网校验一次即可恢复，不必重新发令牌。
     */
    @Synchronized
    fun recordServerStatus(revoked: Boolean) {
        val meta = loadMeta() ?: return
        val updated = meta.copy(
            lastServerCheckAt = nowProvider(),
            serverStatus = if (revoked) {
                EntitlementStatus.REVOKED.name
            } else {
                EntitlementStatus.ACTIVE.name
            },
        )
        prefs.edit()
            .putString(KEY_META, encryptToBase64(json.encodeToString(updated).toByteArray(Charsets.UTF_8)))
            .commit()
    }

    /** 清除本地权益（退出账号 / 换账号时调用；不影响服务器侧权益，可恢复购买找回）。 */
    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_META).commit()
    }

    // ---- 公钥 pinning ----

    /**
     * 解析并固定服务器公钥：内置公钥存在时必须与服务器给的一致；
     * 无内置时首次拉取即 pin（TOFU），之后不一致拒绝。
     * 返回可用公钥 raw；不一致 / 格式错误返回 null，调用方不得继续验签放行。
     */
    @Synchronized
    fun resolvePublicKey(serverEncodedKey: String): ByteArray? {
        val serverKey = EntitlementPublicKey.normalize(serverEncodedKey) ?: return null
        val builtIn = EntitlementPublicKey.builtIn()
        if (builtIn != null) {
            return if (builtIn.contentEquals(serverKey)) serverKey else null
        }
        val pinned = pinnedPublicKey()
        if (pinned != null) {
            return if (pinned.contentEquals(serverKey)) serverKey else null
        }
        // TOFU 首次固定：加密存储，之后只认这一把。
        val committed = prefs.edit()
            .putString(KEY_PINNED_PUBLIC_KEY, encryptToBase64(serverKey))
            .commit()
        return if (committed) serverKey else null
    }

    /** 当前应使用的公钥：内置优先，其次已 pin 的 TOFU 公钥，都没有为 null。 */
    fun pinnedPublicKey(): ByteArray? {
        EntitlementPublicKey.builtIn()?.let { return it }
        val encrypted = prefs.getString(KEY_PINNED_PUBLIC_KEY, null) ?: return null
        return decryptFromBase64(encrypted)?.takeIf { it.size == Sign.PUBLICKEYBYTES }
    }

    /**
     * 清除 TOFU pin（仅客服 / 换钥流程用，正常 UI 不暴露）。
     * 清除后下次拉公钥重新 TOFU；已有令牌在重新 pin 前无法验签。
     */
    @Synchronized
    fun clearPinnedPublicKey() {
        prefs.edit().remove(KEY_PINNED_PUBLIC_KEY).commit()
    }

    // ---- 内部 ----

    private fun loadMeta(): StoredMeta? {
        val encrypted = prefs.getString(KEY_META, null) ?: return null
        val plain = decryptFromBase64(encrypted) ?: return null
        return runCatching {
            json.decodeFromString<StoredMeta>(plain.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun encryptToBase64(plain: ByteArray): String =
        Base64.getEncoder().encodeToString(crypto.encrypt(plain))

    private fun decryptFromBase64(encoded: String): ByteArray? = runCatching {
        crypto.decrypt(Base64.getDecoder().decode(encoded))
    }.getOrNull()

    private fun tokenHash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val PREFS_NAME = "interop_billing"
        private const val KEY_TOKEN = "entitlement_token_enc"
        private const val KEY_META = "entitlement_meta_enc"
        private const val KEY_PINNED_PUBLIC_KEY = "pinned_public_key_enc"

        /** Keystore 别名，与 vault 密钥分离，互不影响。 */
        const val KEY_ALIAS: String = "interop_billing_key"
    }
}
