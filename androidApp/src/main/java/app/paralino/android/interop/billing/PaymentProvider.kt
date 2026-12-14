package app.paralino.android.interop.billing

import android.app.Activity

/**
 * 官方支付调起接口（微信 / 支付宝骨架，第六阶段 B 组）。
 *
 * 现状定版：用户无营业执照，微信 / 支付宝官方商户暂不开通，
 * 主方案是「个人收款码 + 手动发激活码 + App 内兑换」（LicenseRedeemClient）。
 * 本接口与两个实现是预留骨架：[BillingConfig.officialPaymentEnabled] 默认
 * false，关时一律返回 [PayLaunchResult.NotConfigured]，UI 隐藏官方支付入口、
 * 只显示激活码兑换与购买指引。商户开通后按 BILLING_ANDROID.md 接 SDK 再启用。
 *
 * 铁律：
 * - 商户密钥绝不进客户端。客户端只拿服务器下发的 [PayParams] 调起 SDK；
 *   下单签名、支付回调验签、查单、退款都在服务器。
 * - SDK 回调「成功」只是提示，不是到账证明。必须回服务器查订单状态
 *   （OrderClient.pollOrderUntilFinal）并拿到权益令牌验签后才算已购。
 *   用户取消 / SDK 报错也不等于没付钱（可能已扣款但回调丢失），
 *   一律以服务器订单状态为准，付费页提供「我已付款，刷新状态」入口。
 * - 未接入 SDK / 未配置商户时明确返回 NotConfigured，不假装成功、
 *   不生成假订单、不本地直接发权益。
 */
interface PaymentProvider {
    val provider: PayProvider

    /** 当前是否可调起（配置开关开 + SDK 已接入 + 商户参数齐全）。UI 据此显隐入口。 */
    val isAvailable: Boolean

    /**
     * 调起支付。[order] 必须来自服务器 /order/create 且带 [OrderState.payParams]。
     * 返回 [PayLaunchResult.Launched] 只表示 SDK 已调起，最终结果经 [onResult]
     * 回调（微信经 WXEntryActivity、支付宝经 payV2 返回），且仍须服务器确认。
     * 进程被杀时回调会丢，恢复靠回前台时查订单状态，不要只等回调。
     */
    fun launch(
        activity: Activity,
        order: OrderState,
        onResult: (PayCallbackResult) -> Unit,
    ): PayLaunchResult
}

/** 调起结果（同步部分）。 */
sealed interface PayLaunchResult {
    /** SDK 已调起，等异步回调 + 服务器查单。 */
    data object Launched : PayLaunchResult

    /**
     * 未开通 / 未配置：官方支付开关关、SDK 未接入、或服务器未下发支付参数。
     * UI 提示「官方支付暂未开通，请用激活码兑换」，不要重试调起。
     */
    data class NotConfigured(val reason: String) : PayLaunchResult

    /** 参数不完整 / 不匹配（渠道对不上、金额不对、字段缺失）。不调起，提示重新下单。 */
    data class InvalidParams(val reason: String) : PayLaunchResult

    /** SDK 调起失败（如未安装微信 / 支付宝、SDK 返回错误）。可提示换渠道 / 激活码。 */
    data class Failed(val code: String, val message: String) : PayLaunchResult
}

/** SDK 异步回调结果。SuccessHint 不是到账证明，必须查服务器订单。 */
sealed interface PayCallbackResult {
    /** SDK 提示支付成功。立即查服务器订单状态确认并取权益令牌。 */
    data class SuccessHint(val provider: PayProvider, val rawCode: String) : PayCallbackResult

    /** 用户取消。仍建议查一次订单（防已扣款回调错位），确认未付再提示重新支付。 */
    data class Cancelled(val provider: PayProvider) : PayCallbackResult

    /** SDK 提示失败 / 处理中。处理中（支付宝 8000）要轮询查单，不要直接判失败。 */
    data class Failed(
        val provider: PayProvider,
        val code: String,
        val message: String,
        /** true = 结果未知处理中，必须轮询服务器查单定性。 */
        val processing: Boolean = false,
    ) : PayCallbackResult
}

/**
 * 支付回调注册表：微信回调走独立的 WXEntryActivity（见 WechatPayProvider 注释），
 * 与发起支付的页面不在同一调用栈，靠本注册表把结果转回等待中的回调。
 *
 * 注意：注册表是进程内状态，进程被杀即丢。丢了不丢钱——订单在服务器，
 * 回前台 / 重新打开付费页时查订单状态即可恢复（OrderClient）。
 * 同一时间只允许一笔待回调订单，新调起覆盖旧的（付费页应防重复点击）。
 */
object BillingCallbackRegistry {

    @Volatile
    private var pendingOrderId: String? = null

    @Volatile
    private var pendingCallback: ((PayCallbackResult) -> Unit)? = null

    fun register(orderId: String, callback: (PayCallbackResult) -> Unit) {
        pendingOrderId = orderId
        pendingCallback = callback
    }

    /** WXEntryActivity / 支付宝回调处调用。无等待回调时静默丢弃（靠查单恢复）。 */
    fun dispatch(result: PayCallbackResult) {
        val callback = pendingCallback
        pendingCallback = null
        pendingOrderId = null
        callback?.invoke(result)
    }

    fun clear() {
        pendingCallback = null
        pendingOrderId = null
    }

    val hasPending: Boolean
        get() = pendingCallback != null
}

/**
 * 官方支付配置。商户开通前全部留空即可，[BillingConfig.officialPaymentEnabled]
 * 关时本配置不生效。appId 是公开标识不是密钥，可以进客户端；
 * 商户号只在服务器下发的 PayParams 里出现，客户端不写死商户密钥类信息。
 */
data class OfficialPaymentConfig(
    /** 微信开放平台移动应用 AppID（wx 开头）。未开通为空。 */
    val wechatAppId: String = "",
    /** 支付宝开放平台应用 APPID。未开通为空。 */
    val alipayAppId: String = "",
)
