package app.paralino.android.interop.ui.billing

import app.paralino.android.interop.ui.InteropFeature

/**
 * 付费墙 UI 层状态机与回调契约（第六阶段 C 组）。
 *
 * 契约说明：UI 层自有状态机，与 billing 核心组（interop/billing/
 * BillingModels.kt）映射如下，UI 不感知商户号、密钥、签名等服务端细节：
 * - [PayProvider] 与核心组 `billing.PayProvider` 同名同 wireName
 *   （wechat / alipay），接入层直接按 wireName 转换；
 * - [PaywallOrderState] 对应核心组 `OrderState` + `OrderStatus`
 *   （pending→Paying/Verifying，paid→Success，expired/refunded/revoked→
 *   Failed/Revoked 展示）；
 * - [PaywallEntitlement] 对应核心组 `Entitlement` + `EntitlementStatus`
 *   （NOT_PURCHASED→NotOwned，ACTIVE→Owned，REVOKED→Revoked）；
 * - [PaywallConfig.officialPaymentEnabled] 与核心组
 *   `BillingConfig.officialPaymentEnabled` 同名同义，默认关；
 * - 付费四项与核心组 `PaidFeatureConfig.DEFAULT_PAID_SCOPES` 一致。
 *
 * 铁律（文案与逻辑都不得违背）：
 * - 付费解锁的是「功能使用权」，不等于对方同意查看；对方授权 / 屏蔽规则不变，
 *   付费后每次查看仍须对方在弹窗中同意，敏感内容屏蔽照常生效。
 * - 价格 ¥50 一次性解锁（默认永久有效）；不做倒计时、原价划线等虚假紧迫营销。
 * - 支付成功只认服务端回调 / 查单确认（[PaywallOrderState.Success]），
 *   不认客户端拉起支付的返回码单独判定成功。
 *
 * 主方案（2026-12-14 调整，Young 无营业执照）：激活码兑换为主入口——
 * 用户经个人收款码 / 闲鱼 / 爱发电付款 ¥50，Young 手动发码，用户在
 * 付费墙输入激活码，服务端校验后自动解锁。微信 / 支付宝官方支付保留
 * 但由 [PaywallConfig.officialPaymentEnabled] 控制，默认隐藏，待办个体户
 * 执照开通商户后再打开。办理路径对比见 interop/BILLING.md。
 */

/** 一次性解锁价格（元）。改价只改这里，UI 全部引用本常量。 */
const val PAYWALL_PRICE_YUAN: Int = 50

/** 一次性解锁价格（分），下单金额以服务端为准，此处仅供展示核对。 */
const val PAYWALL_PRICE_FEN: Int = PAYWALL_PRICE_YUAN * 100

/** 价格展示文案，如「¥50」。 */
const val PAYWALL_PRICE_TEXT: String = "¥$PAYWALL_PRICE_YUAN"

/** 商品名（订单信息展示用，须与服务端下单商品名一致）。 */
const val PAYWALL_PRODUCT_NAME: String = "摄像头与屏幕功能解锁（一次性）"

/**
 * 付费功能四项：前置摄像头 / 后置摄像头 / 实时屏幕 / 截屏。
 * 其余入口（位置 / 相册 / 麦克风 / 应用情况）免费，付费墙不得误导为收费。
 */
val PAID_FEATURES: List<InteropFeature> = listOf(
    InteropFeature.CAMERA_FRONT,
    InteropFeature.CAMERA_BACK,
    InteropFeature.SCREEN_LIVE,
    InteropFeature.SCREEN_CAPTURE,
)

/** 该入口是否属于付费功能。面板锁标识与点击分流统一用本函数判定。 */
fun InteropFeature.isPaidFeature(): Boolean = this in PAID_FEATURES

/** 支付渠道。wireName 供核心组与服务端约定，UI 只展示 [label]。 */
enum class PayProvider(val label: String, val wireName: String) {
    WECHAT("微信支付", "wechat"),
    ALIPAY("支付宝", "alipay"),
}

/**
 * 已确认订单的展示信息。只放可展示字段；商户号、交易号全量等敏感信息
 * 不进 UI 层（订单号可展示后四位或完整订单号由核心组决定后填入）。
 *
 * @param orderId 本地订单号（服务端生成）。
 * @param provider 支付渠道。
 * @param amountText 实付金额展示文案，如「¥50.00」，以服务端查单结果为准。
 * @param paidAtText 支付时间展示文案，如「2026-12-14 10:30」，可空。
 * @param productName 商品名，默认 [PAYWALL_PRODUCT_NAME]。
 */
data class PaywallOrderInfo(
    val orderId: String,
    val provider: PayProvider,
    val amountText: String = "¥$PAYWALL_PRICE_YUAN.00",
    val paidAtText: String? = null,
    val productName: String = PAYWALL_PRODUCT_NAME,
)

/**
 * 订单状态机。流转：Idle → CreatingOrder → Paying → Verifying →
 * Success / Failed / Cancelled；Failed / Cancelled 可重试回 CreatingOrder。
 * 防重复点击：CreatingOrder / Paying / Verifying 期间 UI 禁用支付按钮，
 * 核心组同时须做下单幂等（同一用户未支付订单复用或关单后重下）。
 */
sealed interface PaywallOrderState {
    /** 未开始 / 已回到初始态，可选渠道并支付。 */
    data object Idle : PaywallOrderState

    /** 正在向服务端下单（尚未拉起微信 / 支付宝）。 */
    data object CreatingOrder : PaywallOrderState

    /** 已拉起渠道支付，等待用户在微信 / 支付宝内完成付款。 */
    data class Paying(val provider: PayProvider) : PaywallOrderState

    /** 用户已从渠道返回，正在等服务端回调 / 主动查单确认结果。 */
    data object Verifying : PaywallOrderState

    /** 服务端已确认支付成功，权益已开通。 */
    data class Success(val order: PaywallOrderInfo) : PaywallOrderState

    /**
     * 支付失败。[reason] 为可直接展示的通俗文案（核心组映射错误码，
     * 不把原始错误码 / 签名信息抛给用户）；[canRetry] 为 false 时
     * 只展示原因与恢复权益入口，不展示重试按钮。
     */
    data class Failed(val reason: String, val canRetry: Boolean = true) : PaywallOrderState

    /** 用户在渠道内主动取消付款。不是错误，文案不施压、不挽留营销。 */
    data object Cancelled : PaywallOrderState

    /** 是否处于不可重复点击的进行中状态。 */
    val isInProgress: Boolean
        get() = this is CreatingOrder || this is Paying || this is Verifying
}

/**
 * 权益（是否已购）状态。以服务端查询为准；[Unknown] 时 UI 显示加载态，
 * 不得先按未购展示付费墙再跳变（避免已购用户被误导重复付款）。
 */
sealed interface PaywallEntitlement {
    /** 正在查询权益。 */
    data object Unknown : PaywallEntitlement

    /** 未购买，展示付费墙。 */
    data object NotOwned : PaywallEntitlement

    /** 已购买并生效，展示已购状态与订单信息。 */
    data class Owned(val order: PaywallOrderInfo?) : PaywallEntitlement

    /**
     * 权益已被撤销（如退款成功后回收）。展示原因与重新购买入口；
     * 撤销只影响付费功能使用权，不影响免费功能与历史保存库内容。
     */
    data class Revoked(val reason: String) : PaywallEntitlement
}

/**
 * 付费墙完整 UI 状态，由上层（ViewModel）持有并下发，界面无状态。
 *
 * @param agreementChecked 用户协议与隐私政策勾选，默认未勾；
 *   未勾时支付按钮禁用。不得预勾选、不得记住上次勾选冒充本次同意。
 * @param selectedProvider 当前选中渠道，默认微信支付。
 * @param isRestoring 是否正在恢复权益（查权益），期间禁用相关按钮。
 * @param restoreMessage 恢复权益结果文案（成功 / 未找到记录 / 失败原因），可空。
 * @param codeInput 激活码输入框当前文本（已格式化，见 [formatActivationCode]）。
 * @param codeState 激活码兑换状态机。
 * @param config 渠道配置（官方支付开关、购买链接占位），由上层注入。
 */
data class PaywallUiState(
    val entitlement: PaywallEntitlement = PaywallEntitlement.Unknown,
    val orderState: PaywallOrderState = PaywallOrderState.Idle,
    val selectedProvider: PayProvider = PayProvider.WECHAT,
    val agreementChecked: Boolean = false,
    val isRestoring: Boolean = false,
    val restoreMessage: String? = null,
    val codeInput: String = "",
    val codeState: ActivationCodeState = ActivationCodeState.Idle,
    val config: PaywallConfig = PaywallConfig(),
) {
    /** 兑换按钮是否可用：码长足够 + 未购/已撤销 + 非兑换中/限速中。 */
    val canRedeem: Boolean
        get() = (entitlement is PaywallEntitlement.NotOwned ||
            entitlement is PaywallEntitlement.Revoked) &&
            normalizeActivationCode(codeInput).length == ACTIVATION_CODE_LENGTH &&
            codeState !is ActivationCodeState.Redeeming &&
            codeState !is ActivationCodeState.RateLimited
    /** 支付按钮是否可用：未购（或已撤销）+ 已勾协议 + 无进行中订单 + 非恢复中。 */
    val canPay: Boolean
        get() = (entitlement is PaywallEntitlement.NotOwned ||
            entitlement is PaywallEntitlement.Revoked) &&
            agreementChecked &&
            !orderState.isInProgress &&
            !isRestoring
}

/**
 * 付费墙回调接口，核心组 / ViewModel 实现。
 * 所有回调只表达用户意图；下单、拉起 SDK、查单、开通权益均在核心组完成，
 * 结果经 [PaywallUiState] 回流 UI。
 */
interface PaywallActions {
    /** 点击支付：按 [provider] 下单并拉起对应渠道。调用前 UI 已保证协议已勾选。 */
    fun onPay(provider: PayProvider)

    /** 切换支付渠道。 */
    fun onProviderSelected(provider: PayProvider)

    /** 勾选 / 取消勾选用户协议与隐私政策。 */
    fun onAgreementCheckedChange(checked: Boolean)

    /** 失败后重试（重新下单；核心组须防重复扣款，先查旧单状态）。 */
    fun onRetry()

    /** 激活码输入变化：上层用 [formatActivationCode] 格式化后回填 codeInput。 */
    fun onCodeInputChange(raw: String)

    /** 点击兑换：服务端校验激活码并开通权益（同设备重兑须幂等，不重复消耗）。 */
    fun onRedeemCode()

    /** 打开购买渠道链接（闲鱼 / 爱发电），链接来自 [PaywallConfig] 占位配置。 */
    fun onOpenPurchaseLink(link: PurchaseLink)

    /** 一键复制作者联系方式（微信号 / QQ）到剪贴板，并给用户已复制反馈。 */
    fun onCopyContact(kind: ContactKind)

    /** 恢复权益：向服务端查询本账号/设备权益（换机 / 重装 / 已付款未解锁时用）。 */
    fun onRestorePurchase()

    /** 打开用户协议全文。 */
    fun onOpenTerms()

    /** 打开隐私政策全文。 */
    fun onOpenPrivacy()

    /** 支付成功后点击「开始使用」：关闭付费墙，回到互通面板。 */
    fun onStartUsing()

    /** 返回 / 关闭付费墙。进行中状态下关闭不取消已付款订单，权益以服务端为准。 */
    fun onClose()
}

/** 激活码有效字符数（不含分隔符）。核心组生成批次时与此对齐，改长度只改这里。 */
const val ACTIVATION_CODE_LENGTH: Int = 16

/** 激活码分组大小，展示为 XXXX-XXXX-XXXX-XXXX。 */
const val ACTIVATION_CODE_GROUP_SIZE: Int = 4

/** 去掉分隔符/空格并转大写，只留字母数字。校验与提交统一用规范化结果。 */
fun normalizeActivationCode(raw: String): String =
    raw.uppercase().filter { it.isLetterOrDigit() }.take(ACTIVATION_CODE_LENGTH)

/**
 * 激活码输入格式化：自动大写、去杂字符、每 4 位一组以「-」分隔。
 * 粘贴整段文字（含空格、换行、小写）也能识别出其中的码字符；
 * 超长截断到 [ACTIVATION_CODE_LENGTH] 位。
 */
fun formatActivationCode(raw: String): String =
    normalizeActivationCode(raw)
        .chunked(ACTIVATION_CODE_GROUP_SIZE)
        .joinToString("-")

/**
 * 激活码兑换状态机。流转：Idle → Redeeming →
 * Success / Failed / AlreadyRedeemed / RateLimited。
 * 防刷：服务端对兑换接口限速，连续输错触发 [RateLimited]；
 * UI 同步禁用兑换按钮并明示等待时长，不给猜码留口子。
 */
sealed interface ActivationCodeState {
    /** 未开始 / 可输入兑换。 */
    data object Idle : ActivationCodeState

    /** 正在向服务端校验激活码。 */
    data object Redeeming : ActivationCodeState

    /** 兑换成功，权益已开通（随后 entitlement 转 Owned）。 */
    data object Success : ActivationCodeState

    /** 码无效 / 不存在。[reason] 为可直接展示的通俗文案。 */
    data class Failed(val reason: String) : ActivationCodeState

    /**
     * 该码已被兑换（他人已用，或本人在其他设备已用）。
     * 同一设备重复兑换同一码应走幂等成功，不进本状态。
     */
    data object AlreadyRedeemed : ActivationCodeState

    /** 输错次数过多被限速。[retryAfterText] 如「5 分钟后」。 */
    data class RateLimited(val retryAfterText: String) : ActivationCodeState
}

/** 购买渠道链接类型（闲鱼 / 爱发电卖码，见 BILLING.md）。 */
enum class PurchaseLink(val label: String) {
    XIANYU("闲鱼"),
    AFDIAN("爱发电"),
}

/**
 * 付费墙渠道配置，由上层注入（远程配置或本地常量均可）。
 *
 * @param officialPaymentEnabled 是否展示微信/支付宝官方商户支付。
 *   默认 false（方案一定版：激活码 + 个人收款码手动发码）：关时官方支付
 *   按钮完全不渲染；办个体户执照开通商户后置 true 才展示官方支付区。
 * @param wechatId 作者微信号占位，待 Young 提供；为空时不展示复制行。
 * @param qqNumber 作者 QQ 号占位，待 Young 提供；为空时不展示复制行。
 * @param xianyuUrl 闲鱼商品链接占位，Young 上架后填入；为空时不展示该入口。
 * @param afdianUrl 爱发电链接占位，Young 上架后填入；为空时不展示该入口。
 * @param authorContactText 联系作者购买的说明文案（联系方式由 Young 填入，
 *   不写死在代码里，避免换号改版）。
 */
data class PaywallConfig(
    val officialPaymentEnabled: Boolean = false,
    val wechatId: String? = null,
    val qqNumber: String? = null,
    val xianyuUrl: String? = null,
    val afdianUrl: String? = null,
    val authorContactText: String = "联系作者购买：付款 ¥50 后把付款截图发给作者，作者发你激活码。",
) {
    /** 该渠道链接是否已配置（未配置不展示入口，不放死链接）。 */
    fun urlOf(link: PurchaseLink): String? = when (link) {
        PurchaseLink.XIANYU -> xianyuUrl
        PurchaseLink.AFDIAN -> afdianUrl
    }
}

/** 作者联系方式类型（付款后联系领取激活码）。 */
enum class ContactKind(val label: String) {
    WECHAT_ID("微信号"),
    QQ("QQ"),
}
