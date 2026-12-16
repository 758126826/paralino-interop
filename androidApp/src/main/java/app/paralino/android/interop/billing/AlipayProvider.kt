package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import android.app.Activity

/**
 * 支付宝 App 支付骨架。当前未接入支付宝 SDK、商户未开通，
 * [BillingConfig.officialPaymentEnabled] 默认关，launch 一律返回
 * [PayLaunchResult.NotConfigured]，不假装成功。
 *
 * 商户开通后的接入步骤（详见 BILLING_ANDROID.md）：
 * 1. 支付宝开放平台创建移动应用，开通「APP 支付」产品，配置应用公钥
 *    （RSA2），应用私钥只放服务器，绝不进 App；
 * 2. 引入支付宝 SDK 依赖（坐标见 BILLING_ANDROID.md），Manifest 的
 *    SDK Activity（H5PayActivity 等）由 SDK 的 manifest 合并带入，
 *    按官方文档核对 exported 与 queries（支付宝包名）声明；
 * 3. 服务器拼 orderString 并用应用私钥 RSA2 签名后下发，
 *    客户端原样传给 PayTask(activity).payV2(orderString, true)；
 * 4. payV2 是同步阻塞调用，必须在子线程执行、结果切回主线程；
 *    返回 Map 的 resultStatus 按 [mapResultStatus] 映射，
 *    9000 成功提示 / 8000 处理中轮询查单 / 6001 用户取消 / 其他失败。
 *    同步结果同样不是到账证明，异步通知与查单在服务器。
 */
class AlipayProvider(
    private val billingConfig: BillingConfig = BillingConfig.DEFAULT,
    private val officialConfig: OfficialPaymentConfig = OfficialPaymentConfig(),
    /**
     * 真实 SDK 调起注入点。未接入支付宝 SDK 前为 null，launch 返回 NotConfigured。
     * 接入后注入实现：子线程 payV2，结果经回调转 [PayCallbackResult]，
     * 调起成功返回 Launched。注入实现负责线程切换，不要阻塞主线程。
     */
    private val sdkLauncher: ((
        Activity,
        OrderState,
        AlipayPayParams,
        (PayCallbackResult) -> Unit,
    ) -> PayLaunchResult)? = null,
) : PaymentProvider {

    override val provider: PayProvider = PayProvider.ALIPAY

    override val isAvailable: Boolean
        get() = billingConfig.officialPaymentEnabled &&
            sdkLauncher != null

    override fun launch(
        activity: Activity,
        order: OrderState,
        onResult: (PayCallbackResult) -> Unit,
    ): PayLaunchResult {
        if (!billingConfig.officialPaymentEnabled) {
            return PayLaunchResult.NotConfigured(
                L10n.t("支付宝官方支付暂未开通，请使用激活码兑换"),
            )
        }
        if (order.provider != PayProvider.ALIPAY) {
            return PayLaunchResult.InvalidParams(L10n.t("订单渠道不是支付宝"))
        }
        val params = order.payParams as? AlipayPayParams
            ?: return PayLaunchResult.NotConfigured(
                L10n.t("服务器未下发支付宝支付参数，官方支付可能未配置"),
            )
        params.validate()?.let { return PayLaunchResult.InvalidParams(it) }
        val launcher = sdkLauncher
            ?: return PayLaunchResult.NotConfigured(
                L10n.t("支付宝 SDK 未接入，请使用激活码兑换"),
            )
        BillingCallbackRegistry.register(order.orderId, onResult)
        val result = runCatching {
            launcher(activity, order, params) { callbackResult ->
                BillingCallbackRegistry.dispatch(callbackResult)
            }
        }.getOrElse { error ->
            PayLaunchResult.Failed("sdk_exception", error.message ?: L10n.t("支付宝调起异常"))
        }
        if (result !is PayLaunchResult.Launched) {
            BillingCallbackRegistry.clear()
        }
        return result
    }

    companion object {
        /**
         * 支付宝 payV2 同步结果 resultStatus 映射：
         * 9000 成功提示（仍须查单）、8000 处理中（轮询查单）、
         * 6001 用户取消、6002 网络错误、4000 订单支付失败、5000 重复请求。
         */
        fun mapResultStatus(resultStatus: String?, memo: String?): PayCallbackResult =
            when (resultStatus) {
                "9000" -> PayCallbackResult.SuccessHint(PayProvider.ALIPAY, "9000")
                "8000" -> PayCallbackResult.Failed(
                    provider = PayProvider.ALIPAY,
                    code = "8000",
                    message = L10n.t("支付宝处理中，正在确认订单状态"),
                    processing = true,
                )
                "6001" -> PayCallbackResult.Cancelled(PayProvider.ALIPAY)
                else -> PayCallbackResult.Failed(
                    provider = PayProvider.ALIPAY,
                    code = resultStatus ?: "unknown",
                    message = memo?.takeIf { it.isNotBlank() }
                        ?: L10n.tp(L10n.t("支付宝支付失败（"), (resultStatus ?: L10n.t("未知")), "）"),
                )
            }
    }
}
