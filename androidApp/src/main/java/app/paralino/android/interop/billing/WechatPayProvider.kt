package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import android.app.Activity

/**
 * 微信 App 支付骨架。当前未接入 OpenSDK、商户未开通，
 * [BillingConfig.officialPaymentEnabled] 默认关，launch 一律返回
 * [PayLaunchResult.NotConfigured]，不假装成功。
 *
 * 商户开通后的接入步骤（详见 BILLING_ANDROID.md）：
 * 1. 微信开放平台注册移动应用，填包名 + 应用签名 MD5（签名以发布 keystore
 *    为准，填错会报「签名错误 / 应用未注册」），开通微信支付商户号并绑定 AppID；
 * 2. 引入 OpenSDK 依赖（坐标见 BILLING_ANDROID.md），不要把商户 APIv3 密钥、
 *    商户证书私钥放进 App——下单与调起签名都在服务器；
 * 3. Manifest 增加 queries（com.tencent.mm）让 App 能检测微信是否安装；
 * 4. 新建回调 Activity：包名必须是「应用包名.wxapi.WXEntryActivity」
 *    （微信写死规则，改名收不到回调），Manifest 声明 exported=true、
 *    launchMode=singleTop、taskAffinity 与主包一致、主题半透明；
 *    onCreate / onNewIntent 里用 IWXAPI.handleIntent 解析 BaseResp，
 *    errCode 0 成功提示 / -2 用户取消 / 其他失败，转成 [PayCallbackResult]
 *    经 [BillingCallbackRegistry.dispatch] 回传，并 finish()；
 * 5. 把真实调起逻辑注入 [sdkLauncher]（或直接在本类实现）：
 *    WXAPIFactory.createWXAPI(context, appId).registerApp(appId)，
 *    isWXAppInstalled 检查，未装返回 Failed 提示安装微信或改用激活码；
 *    PayReq 逐字段赋值（见 [WechatPayParams] 注释），sendReq 返回 false
 *    按 Failed 处理。sendReq 成功只表示已拉起微信，不表示已付款。
 */
class WechatPayProvider(
    private val billingConfig: BillingConfig = BillingConfig.DEFAULT,
    private val officialConfig: OfficialPaymentConfig = OfficialPaymentConfig(),
    /**
     * 真实 SDK 调起注入点。未接入 OpenSDK 前为 null，launch 返回 NotConfigured。
     * 接入后注入实现：组装 PayReq 并 sendReq，回调经 BillingCallbackRegistry 回传。
     */
    private val sdkLauncher: ((Activity, OrderState, WechatPayParams) -> PayLaunchResult)? = null,
) : PaymentProvider {

    override val provider: PayProvider = PayProvider.WECHAT

    override val isAvailable: Boolean
        get() = billingConfig.officialPaymentEnabled &&
            officialConfig.wechatAppId.isNotBlank() &&
            sdkLauncher != null

    override fun launch(
        activity: Activity,
        order: OrderState,
        onResult: (PayCallbackResult) -> Unit,
    ): PayLaunchResult {
        if (!billingConfig.officialPaymentEnabled) {
            return PayLaunchResult.NotConfigured(
                L10n.t("微信官方支付暂未开通，请使用激活码兑换"),
            )
        }
        if (order.provider != PayProvider.WECHAT) {
            return PayLaunchResult.InvalidParams(L10n.t("订单渠道不是微信支付"))
        }
        val params = order.payParams as? WechatPayParams
            ?: return PayLaunchResult.NotConfigured(
                L10n.t("服务器未下发微信支付参数，官方支付可能未配置"),
            )
        params.validate()?.let { return PayLaunchResult.InvalidParams(it) }
        if (officialConfig.wechatAppId.isNotBlank() &&
            params.appId != officialConfig.wechatAppId
        ) {
            // 服务器下发的 AppID 与本机配置不一致，多为环境串了（测试/正式），
            // 调起必然失败且难排查，直接拦下报错。
            return PayLaunchResult.InvalidParams(L10n.t("微信 AppID 与配置不一致，请联系客服"))
        }
        val launcher = sdkLauncher
            ?: return PayLaunchResult.NotConfigured(
                L10n.t("微信支付 SDK 未接入，请使用激活码兑换"),
            )
        BillingCallbackRegistry.register(order.orderId, onResult)
        val result = runCatching { launcher(activity, order, params) }
            .getOrElse { error ->
                PayLaunchResult.Failed("sdk_exception", error.message ?: L10n.t("微信支付调起异常"))
            }
        if (result !is PayLaunchResult.Launched) {
            BillingCallbackRegistry.clear()
        }
        return result
    }

    companion object {
        /**
         * 微信 BaseResp.errCode 映射（WXEntryActivity 接入时调用）。
         * 0 成功提示（仍须查单）、-2 用户取消、-1 一般错误、-4 授权拒绝、-5 不支持。
         */
        fun mapErrCode(errCode: Int, errStr: String?): PayCallbackResult = when (errCode) {
            0 -> PayCallbackResult.SuccessHint(PayProvider.WECHAT, errCode.toString())
            -2 -> PayCallbackResult.Cancelled(PayProvider.WECHAT)
            else -> PayCallbackResult.Failed(
                provider = PayProvider.WECHAT,
                code = errCode.toString(),
                message = errStr?.takeIf { it.isNotBlank() } ?: L10n.tp(L10n.t("微信支付失败（"), (errCode), "）"),
            )
        }
    }
}
