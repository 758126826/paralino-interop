package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import app.paralino.android.interop.model.ConsentScope
import kotlinx.serialization.Serializable

/**
 * 付费核心模型（第六阶段 B 组，阶段44-2 分档）：¥50 一次性权益。
 * 当前主方案为激活码兑换（用户无营业执照，官方商户暂不开通）；
 * 微信 / 支付宝官方支付保留骨架，[BillingConfig.officialPaymentEnabled]
 * 默认关，商户开通后启用。两种来源共用同一套令牌 / 验签 / 门禁。
 *
 * 铁律（不可违背）：
 * - 付费不等于对方同意。付费只决定「本机账号有没有使用付费功能的权益」，
 *   互通确认 / 常设授权 / 敏感内容屏蔽 / 保存同意（saveAllowed）全部照常，
 *   买了也不能跳过对方弹窗，见 [PaywallGate]。
 * - 权益以服务器签发的 Ed25519 签名令牌为准（见 EntitlementStore.kt）。
 *   本文件只有数据模型，没有任何「已购 = true」的明文开关；
 *   [Entitlement] 只能由验签通过的令牌解析得到，禁止在别处手工构造后放行。
 * - 商户密钥（微信 APIv3 密钥 / 商户证书私钥、支付宝应用私钥）绝不进客户端。
 *   客户端只拿服务器下发的订单参数（[PayParams]）调起支付 SDK，
 *   下单签名、回调验签、查单都在服务器（A 组中继）完成。
 * - 金额一律用「分」（Long）表示，避免浮点误差；¥50 = 5000 分。
 * - 时间一律 epoch 毫秒（Long），与 model/ConsentModels.kt 口径一致。
 */

/** 支付渠道。wireName 与服务器契约 provider 字段一致（"wechat" / "alipay"）。 */
@Serializable
enum class PayProvider(val wireName: String, val label: String) {
    WECHAT("wechat", L10n.t("微信支付")),
    ALIPAY("alipay", L10n.t("支付宝"));

    companion object {
        fun fromWireName(wireName: String?): PayProvider? =
            entries.firstOrNull { it.wireName == wireName }
    }
}

/**
 * 付费范围配置（阶段44-2 分档，Young 定版）：
 * - 硬门禁（未付费不能发起）：只有麦克风（mic.live）；
 * - 分档限制（未付费可用但受限，付费放开）：相册只显示前
 *   [FREE_ALBUM_PHOTO_LIMIT] 张；前置/后置摄像头、实时屏幕
 *   只能流畅档（最低像素），付费后默认清晰度并可自由选档；
 * - 截屏（screen.capture）不收费，未付费也完整显示
 *   （阶段45-A 取消半屏方案，见 [CaptureQuality]）。
 * 免费：位置、应用情况、保存库动作本身（vault.save）等其余功能。
 * 注意录制画面按会话 scope 判定，不是按 vault.save 判定，
 * 见 [PaywallGate.checkRecording]；摄像头/屏幕录制随会话档位走，
 * 未付费即流畅档录制，不另设硬门禁。
 *
 * [paidScopes] 只表示「硬门禁」集合；分档项不在此列，
 * 其放开判定走 [PaywallGate.hasEntitlement]。
 * 改集合只影响客户端判定，不能改已售令牌里 features 的含义——
 * 令牌 features 是服务器签发的权益快照，判定以令牌为准。
 */
data class PaidFeatureConfig(
    val paidScopes: Set<ConsentScope> = DEFAULT_PAID_SCOPES,
) {
    fun isPaid(scope: ConsentScope): Boolean = scope in paidScopes

    companion object {
        /** 硬门禁集：未付费直接拦下、进付费页的只有麦克风。 */
        val DEFAULT_PAID_SCOPES: Set<ConsentScope> = setOf(
            ConsentScope.MIC_LIVE,
        )

        /** 未付费相册最多显示张数；付费后不限（仍受授权范围与索引上限约束）。 */
        const val FREE_ALBUM_PHOTO_LIMIT: Int = 6

        /**
         * 权益令牌 features 全集（与 relay PRODUCTS 同步，排序后签发）：
         * 相册全量、摄像头/屏幕自由选档、麦克风；screen.capture
         * 保留在令牌里兼容旧令牌，截屏本身已不收费、不靠它放行。
         * 旧令牌只有其中四项时，relay 在权益状态查询时按当前商品
         * 补齐 features 并重签（已购不重复收费），客户端判定仍只认
         * 验签通过的令牌 covers 结果。
         */
        val ENTITLEMENT_FEATURES: Set<ConsentScope> = setOf(
            ConsentScope.ALBUM_READ,
            ConsentScope.CAMERA_FRONT,
            ConsentScope.CAMERA_BACK,
            ConsentScope.SCREEN_LIVE,
            ConsentScope.SCREEN_CAPTURE,
            ConsentScope.MIC_LIVE,
        )

        val DEFAULT = PaidFeatureConfig()

        /** 从 wireName 列表构造（远程配置下发时用）；未知 wireName 忽略不崩溃。 */
        fun fromWireNames(wireNames: Collection<String>): PaidFeatureConfig =
            PaidFeatureConfig(
                wireNames.mapNotNull { ConsentScope.fromWireName(it) }.toSet(),
            )
    }
}

/**
 * 截屏完整度：阶段45-A 取消半屏方案，截屏不收费，未付费也
 * 完整显示（敏感内容屏蔽照常）。新代码恒用 [FULL_PAID]；
 * [HALF_FREE] 仅保留兼容旧保险库半屏条目与旧调用方，
 * 源头处理不再按它做左半马赛克。
 */
enum class CaptureQuality(val label: String) {
    /** 旧版半屏标记（兼容保留，新截屏不再产生）。 */
    HALF_FREE(L10n.t("旧版半屏")),

    /** 完整截屏（敏感内容屏蔽照常生效），未付费同样适用。 */
    FULL_PAID(L10n.t("完整截屏")),
}

/**
 * 商品定义。当前只有一个一次性买断商品：付费功能包 ¥50 永久
 * （令牌 expiresAt = 0 表示永久，见 [Entitlement]）。
 * 若将来改订阅制，新增 productId（如 paid_features_sub_v1），不要复用本 ID 改含义。
 */
data class Product(
    val productId: String,
    /** 价格，单位分。5000 = ¥50.00。 */
    val amountFen: Long,
    val currency: String,
    /** 本商品解锁的功能集（购买时写入令牌 features）。 */
    val features: Set<ConsentScope>,
    val title: String,
) {
    /** 展示用价格文案，如「¥50.00」。只用于 UI，不参与判定。 */
    val priceText: String
        get() = "¥${amountFen / 100}.${(amountFen % 100).toString().padStart(2, '0')}"

    companion object {
        /** 服务器契约 productId，勿改：改名等于新商品，老订单 / 老令牌对不上。 */
        const val PAID_FEATURES_V1_ID: String = "paid_features_v1"

        val PAID_FEATURES_V1 = Product(
            productId = PAID_FEATURES_V1_ID,
            amountFen = 5000L,
            currency = "CNY",
            features = PaidFeatureConfig.ENTITLEMENT_FEATURES,
            title = L10n.t("完整功能包"),
        )
    }
}

/**
 * 权益状态。注意：状态是「令牌 + 服务器撤销信息 + 当前时间」的综合判定结果，
 * 不是本地存的一个布尔。判定入口是 [PaywallGate.check] 与 EntitlementStore。
 */
enum class EntitlementStatus(val label: String) {
    /** 未购：本机没有验签通过的令牌。 */
    NOT_PURCHASED(L10n.t("未购")),

    /** 已购且有效。 */
    ACTIVE(L10n.t("已购")),

    /** 已过期：令牌 expiresAt 非 0 且已过（买断商品不会出现，订阅预留）。 */
    EXPIRED(L10n.t("已过期")),

    /** 退款 / 撤销：服务器确认退款或撤销后立即失效（见 EntitlementStore）。 */
    REVOKED(L10n.t("已退款撤销")),
}

/**
 * 权益来源：官方支付订单，或激活码兑换（当前主方案，用户无营业执照，
 * 微信 / 支付宝官方商户暂不开通）。两种来源的令牌格式、验签、存储完全一致，
 * 来源只记在本地加密元数据里供展示 / 客服排查，不进令牌、不参与放行判定——
 * 放行只认签名令牌本身，来源标注改了也不能变出权益。
 */
enum class EntitlementSource(val label: String) {
    ORDER(L10n.t("官方支付")),
    LICENSE(L10n.t("激活码")),

    /** 个人收款码付款 + 提交交易单号自动开通（事后核查封禁，第七阶段 B 组主路径）。 */
    CLAIM(L10n.t("付款单号确认")),
    /** 邀请满 25 人减 ¥50、应付为 0 免费开通（POST /invite/free-activate）。 */
    INVITE_FREE(L10n.t("邀请免费开通")),
    UNKNOWN(L10n.t("未知来源")),
}

/**
 * 付费总配置。当前主方案是激活码兑换：用户线下付款后由 Young 发激活码，
 * App 内兑换换权益令牌（见 LicenseRedeemClient）。
 *
 * [officialPaymentEnabled] 默认 false：微信 / 支付宝官方支付骨架保留，
 * 但商户未开通时 PaymentProvider 一律返回未开通，UI 只显示激活码兑换 +
 * 购买指引，不显示微信 / 支付宝付款按钮，避免用户点了付不了。
 * 将来商户开通（营业执照 / 个体户 + 微信支付商户号 + 支付宝商家账号）后，
 * 服务器配置与客户端开关同时打开再启用，步骤见 BILLING_ANDROID.md。
 */
data class BillingConfig(
    val officialPaymentEnabled: Boolean = false,
    val licenseRedeemEnabled: Boolean = true,
    /** 交易单号提交自动开通开关，默认开，为当前主开通路径。 */
    val claimSubmitEnabled: Boolean = true,
    val paidFeatureConfig: PaidFeatureConfig = PaidFeatureConfig.DEFAULT,
    val product: Product = Product.PAID_FEATURES_V1,
) {
    companion object {
        /** 当前默认：激活码主方案，官方支付关闭。 */
        val DEFAULT = BillingConfig()
    }
}

/**
 * 一份已验签的权益。只能由 EntitlementStore 解析服务器签名令牌得到，
 * 字段与令牌 payload 一一对应（键序固定，见 EntitlementStore 的 canonical 约定）：
 * `{accountId, deviceId, features, issuedAt, orderId, productId, expiresAt}`。
 *
 * @param featuresWireNames 令牌里 features 的原始 wireName 列表（已排序去重）。
 *   保留原始字符串是为了将来服务器新增功能名时旧客户端不丢信息；
 *   判定用 [features]（能映射到 [ConsentScope] 的子集）。
 * @param expiresAt epoch 毫秒；0 = 永久（买断）。
 * @param status 服务器侧状态叠加（退款撤销）。令牌本身不带 status：
 *   撤销是服务器事后决定，靠在线校验获知并记录（见 EntitlementStore 的
 *   recordServerStatus）；离线时以最后一次服务器结论为准。
 */
data class Entitlement(
    val accountId: String,
    val deviceId: String,
    val productId: String,
    val orderId: String,
    val featuresWireNames: List<String>,
    val issuedAt: Long,
    val expiresAt: Long,
    val status: EntitlementStatus = EntitlementStatus.ACTIVE,
    /** 来源标注（订单 / 激活码），仅展示与排查用，不参与判定。 */
    val source: EntitlementSource = EntitlementSource.UNKNOWN,
) {
    /** 能映射到已知 [ConsentScope] 的功能集。 */
    val features: Set<ConsentScope>
        get() = featuresWireNames.mapNotNull { ConsentScope.fromWireName(it) }.toSet()

    val isPermanent: Boolean
        get() = expiresAt == 0L

    fun isExpiredAt(now: Long): Boolean = expiresAt != 0L && now >= expiresAt

    fun covers(scope: ConsentScope): Boolean = scope.wireName in featuresWireNames

    /** 综合状态：撤销优先，其次过期，最后看令牌本身状态。 */
    fun statusAt(now: Long): EntitlementStatus = when {
        status == EntitlementStatus.REVOKED -> EntitlementStatus.REVOKED
        isExpiredAt(now) -> EntitlementStatus.EXPIRED
        else -> status
    }
}

/** 订单状态，wireName 与服务器契约 status 字段一致。 */
enum class OrderStatus(val wireName: String, val label: String) {
    PENDING("pending", L10n.t("待支付")),
    PAID("paid", L10n.t("已支付")),
    EXPIRED("expired", L10n.t("订单已过期")),
    REFUNDED("refunded", L10n.t("已退款")),
    REVOKED("revoked", L10n.t("已撤销")),

    /** 服务器返回了客户端不认识的状态：不放行、不假装成功，提示稍后重试 / 联系客服。 */
    UNKNOWN("unknown", L10n.t("状态未知"));

    /** 终态：轮询到这里就停。PAID 也是终态（之后看权益令牌，不再轮询订单）。 */
    val isFinal: Boolean
        get() = this != PENDING && this != UNKNOWN

    companion object {
        fun fromWireName(wireName: String?): OrderStatus =
            entries.firstOrNull { it.wireName == wireName } ?: UNKNOWN
    }
}

/**
 * 服务器下发的调起支付参数。全部由服务器签名生成，客户端只透传给支付 SDK，
 * 不在本地拼签名、不保存商户密钥。参数含一次性签名（sign / orderString 内的 sign），
 * 不要写日志、不要落盘、不要上报埋点。
 */
sealed interface PayParams {
    val provider: PayProvider
}

/**
 * 微信 App 支付调起参数，对应 OpenSDK 的 PayReq 字段（接入时逐字段赋值）：
 * appId / partnerId（商户号 mchid）/ prepayId / packageValue（固定 "Sign=WXPay"）/
 * nonceStr / timeStamp（秒级字符串）/ sign（服务器用商户私钥签的调起签名）。
 * 注意 timeStamp 是字符串且为秒，与本模块 epoch 毫秒口径不同，透传不转换。
 */
data class WechatPayParams(
    val appId: String,
    val partnerId: String,
    val prepayId: String,
    val packageValue: String = "Sign=WXPay",
    val nonceStr: String,
    val timeStamp: String,
    val sign: String,
) : PayParams {
    override val provider: PayProvider = PayProvider.WECHAT

    /** 字段完整性检查；不完整直接报错，不调起 SDK 免得微信侧报晦涩错误。 */
    fun validate(): String? = when {
        appId.isBlank() -> L10n.t("微信支付参数缺 appId")
        partnerId.isBlank() -> L10n.t("微信支付参数缺 partnerId（商户号）")
        prepayId.isBlank() -> L10n.t("微信支付参数缺 prepayId")
        packageValue != "Sign=WXPay" -> L10n.t("微信支付参数 packageValue 应为 Sign=WXPay")
        nonceStr.isBlank() -> L10n.t("微信支付参数缺 nonceStr")
        timeStamp.isBlank() -> L10n.t("微信支付参数缺 timeStamp")
        sign.isBlank() -> L10n.t("微信支付参数缺 sign（服务器调起签名）")
        else -> null
    }
}

/**
 * 支付宝 App 支付调起参数：服务器拼好并签名的 orderString，
 * 客户端原样传给 PayTask.payV2(orderString, true)，不解析、不改动。
 */
data class AlipayPayParams(
    val orderString: String,
) : PayParams {
    override val provider: PayProvider = PayProvider.ALIPAY

    fun validate(): String? =
        if (orderString.isBlank()) L10n.t("支付宝支付参数缺 orderString") else null
}

/**
 * 一笔订单的客户端视图，来自服务器 /order/create 与 /order/status。
 *
 * @param payParams 仅 create 响应带（status 响应一般为 null）；为 null 且订单
 *   pending 时说明服务器未配置商户 / 下单失败，客户端不得假装能支付，
 *   应提示「支付暂未开通」并停在付费页（见 PaymentProvider 的 NotConfigured）。
 * @param entitlementToken 订单 paid 后服务器签发的权益令牌（可能在 status
 *   响应里带，也可能要另查 /entitlement/status）。拿到后必须经
 *   EntitlementStore 验签保存才算已购，订单 paid 本身不直接放行功能。
 */
data class OrderState(
    val orderId: String,
    val provider: PayProvider,
    val productId: String = Product.PAID_FEATURES_V1_ID,
    val amountFen: Long,
    val currency: String = "CNY",
    val status: OrderStatus,
    /** 订单过期时间 epoch 毫秒；服务器未给时为 null。过期未付需重新下单。 */
    val expiresAt: Long? = null,
    val payParams: PayParams? = null,
    val entitlementToken: String? = null,
) {
    fun isExpiredAt(now: Long): Boolean =
        status == OrderStatus.PENDING && expiresAt != null && now >= expiresAt
}
