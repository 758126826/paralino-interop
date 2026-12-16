package app.paralino.android.interop.ui.billing

import app.paralino.android.utils.L10n

import app.paralino.android.interop.billing.BillingFeatureSwitch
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
 * - 硬锁定只有麦克风（与核心组 `DEFAULT_PAID_SCOPES` 一致）；
 *   相册前6张、摄像头/屏幕流畅档为分档限制；截屏完整显示不收费。
 *
 * 铁律（文案与逻辑都不得违背）：
 * - 付费解锁的是「功能使用权」，不等于对方同意查看；对方授权 / 屏蔽规则不变，
 *   对方首次申请弹窗点同意一次开通全部 12 项 + 保存，之后直接进入
 *   不再逐项弹应用同意窗，逐项关闭/撤销后需重新授权，截屏/实时屏幕
 *   仍每次安卓系统确认、通话每次亲手接听，敏感内容屏蔽照常生效。
 * - 价格 ¥50 一次性解锁（默认永久有效）；不做倒计时、原价划线等虚假紧迫营销。
 * - 支付成功只认服务端回调 / 查单确认（[PaywallOrderState.Success]），
 *   不认客户端拉起支付的返回码单独判定成功。
 *
 * 主方案（第七阶段 B 组定版，Young 无营业执照、个人收款码收款）：
 * 扫码付 ¥50 → 在微信 / 支付宝账单复制交易单号 → 付费墙提交单号 →
 * 提交后自动开通（Young 定版：先自动开通、事后核查，虚假单号查实
 * 封禁权益；个人码无官方验单接口，文案不得声称服务器向微信 / 支付宝
 * 核实真伪，须如实提示虚假单号封禁后果）。
 * 激活码兑换保留为并行入口。微信 / 支付宝官方支付保留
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
const val PAYWALL_PRODUCT_NAME: String = "完整功能解锁（一次性）"

/** 分转展示文案：整元「¥40」，带角分「¥40.50」。金额一律以服务器返回分为准。 */
fun formatFenText(fen: Long): String =
    if (fen % 100L == 0L) "¥${fen / 100}" else "¥${fen / 100}.${(fen % 100).toString().padStart(2, '0')}"

/**
 * 邀请减免展示状态（GET /invite/status 映射，上层打开付费墙时拉取后填入）。
 * 规则：邀请一人减 ¥2，减免不封顶，邀满 25 人减 ¥50、应付为 0
 * 免费开通，一机一码，被邀请人完成配对后计入（见 billing/InviteClient、
 * ui/invite/InviteScreen）。应付钳制到 0..5000 分。
 * 付费墙始终显示明细「原价 ¥50 - 邀请减免 ¥X = 应付 ¥Y」
 * （无减免时 X=0、应付即原价），应付随邀请人数自动减免。
 * [loadFailed] 时只按原价展示并提示可去邀请页查看，不得按猜测的减免收款。
 * 应付为 0 时付费墙只展示「免费开通」按钮，隐藏收款码与单号提交区。
 */
data class InviteDiscountUiState(
    /** 已达标人数（完成配对、每人减 ¥2）；「已邀 N/25 人」进度用此值。 */
    val invitedCount: Int = 0,
    /** 绑定总数（含待配对与不计入），明细条数口径。 */
    val totalInvitedCount: Int = 0,
    /** 已注册待完成配对人数（暂未减免，达标后应付再减 ¥2）。 */
    val pendingCount: Int = 0,
    /** 不计入人数（如已付费后才绑定）。 */
    val disqualifiedCount: Int = 0,
    /** 脱敏邀请明细（新注册在前），充值页展示用。 */
    val details: List<InviteDetailUiItem> = emptyList(),
    val availableDiscountFen: Long = 0L,
    val payableFen: Long = PAYWALL_PRICE_FEN.toLong(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
) {
    val hasDiscount: Boolean get() = availableDiscountFen > 0
    val baseText: String get() = PAYWALL_PRICE_TEXT

    /** 可用减免钳制到 0..原价（超过原价部分不展示为可抵扣金额）。 */
    val clampedDiscountFen: Long
        get() = availableDiscountFen.coerceIn(0L, PAYWALL_PRICE_FEN.toLong())
    val discountText: String get() = formatFenText(clampedDiscountFen)

    /** 应付钳制到 0..5000 分；扫码 / 单号 / 官方支付金额都用本值。 */
    val clampedPayableFen: Long
        get() = payableFen.coerceIn(0L, PAYWALL_PRICE_FEN.toLong())
    val payableText: String get() = formatFenText(clampedPayableFen)

    /** 应付为 0（邀满 25 人）：展示「免费开通」，隐藏收款码 / 单号区。 */
    val isFreeActivate: Boolean get() = clampedPayableFen == 0L && !loadFailed

    /** 进度展示人数：达标数钳制到 25（超过 25 人进度仍显示 25/25）。 */
    val progressCount: Int get() = invitedCount.coerceIn(0, INVITE_FREE_COUNT)

    /**
     * 还差几位达标好友可免费开通：按当前应付推算（每人减 ¥2），
     * 应付为 0 时为 0；加载中/失败时不展示推算值（界面据此隐藏）。
     */
    val invitesToFree: Int
        get() = if (clampedPayableFen <= 0L) {
            0
        } else {
            ((clampedPayableFen + INVITE_DISCOUNT_PER_PERSON_FEN - 1) /
                INVITE_DISCOUNT_PER_PERSON_FEN).toInt()
        }

    /** 邀请减免数据是否可信可用（加载完成且未失败）；提交单号前置条件。 */
    val isReady: Boolean get() = !isLoading && !loadFailed
}

/** 每邀请一位达标好友减免分：¥2。 */
const val INVITE_DISCOUNT_PER_PERSON_FEN: Long = 200L

/** 邀满免费开通人数：25 人 × ¥2 = ¥50。 */
const val INVITE_FREE_COUNT: Int = 25

/**
 * 一条脱敏邀请明细（充值页/邀请页展示）：服务器生成的脱敏标签，
 * 不含被邀请人设备、账号、手机号或 IP。
 * status 取值 bound（已注册待配对）/ qualified（已达标）/
 * disqualified_paid（不计入）。
 */
data class InviteDetailUiItem(
    val maskedLabel: String,
    val status: String,
    val boundAtMs: Long? = null,
    val qualifiedAtMs: Long? = null,
    val rewardFen: Long = 0L,
) {
    val statusText: String
        get() = when (status) {
            "qualified" -> L10n.tp(L10n.t("已达标，减 "), (formatFenText(rewardFen.coerceAtLeast(0L))))
            "disqualified_paid" -> L10n.t("不计入减免")
            else -> L10n.t("已注册，待完成配对")
        }
}

/**
 * 免费开通状态机（应付为 0 时点「免费开通」→ POST /invite/free-activate）。
 * 流转：Idle → Activating → Success（随后 entitlement 转 Owned）/
 * Failed（通俗文案，可重试）。成功只认服务器签发并验签保存的权益。
 */
sealed interface FreeActivateUiState {
    data object Idle : FreeActivateUiState
    data object Activating : FreeActivateUiState
    data object Success : FreeActivateUiState
    data class Failed(val message: String) : FreeActivateUiState
}

/**
 * 硬锁定项（阶段44-2）：只有麦克风未付费不能发起、面板显示锁。
 * 相册（前6张）、摄像头/实时屏幕（流畅档）是分档限制不锁定，
 * 只在受限处小字提示，入口保持低调；截屏完整显示不收费。
 */
val PAID_FEATURES: List<InteropFeature> = listOf(
    InteropFeature.MIC,
)

/** 付费墙展示的解锁项：麦克风 + 相册全量 + 自由选档（截屏不收费不在此列）。 */
val PAYWALL_UNLOCK_FEATURES: List<InteropFeature> = listOf(
    InteropFeature.MIC,
    InteropFeature.ALBUM,
    InteropFeature.CAMERA_FRONT,
    InteropFeature.CAMERA_BACK,
    InteropFeature.SCREEN_LIVE,
)

/** 该入口是否属于付费功能。面板锁标识与点击分流统一用本函数判定。 */
fun InteropFeature.isPaidFeature(): Boolean =
    BillingFeatureSwitch.ENABLED && this in PAID_FEATURES

/** 支付渠道。wireName 供核心组与服务端约定，UI 只展示 [label]。 */
enum class PayProvider(val label: String, val wireName: String) {
    WECHAT(L10n.t("微信支付"), "wechat"),
    ALIPAY(L10n.t("支付宝"), "alipay"),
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
    /** 交易单号提交渠道（与收款码切换独立；上层可按收款码选择同步初值）。 */
    val claimChannel: PayProvider = PayProvider.WECHAT,
    /** 交易单号输入框文本（粘贴友好，上层只去空白不改大小写）。 */
    val claimTradeNoInput: String = "",
    /** 付款时间 epoch 毫秒；null 表示「现在」，提交时上层取当前时间。 */
    val claimPaidAtMs: Long? = null,
    /** 交易单号提交状态机（提交自动开通 / 处理中兜底 / 已拒绝等）。 */
    val claimState: ClaimUiState = ClaimUiState.Idle,
    /** 邀请减免（原价 / 减免 / 应付展示与单号提交金额提示用）。 */
    val inviteDiscount: InviteDiscountUiState = InviteDiscountUiState(),
    /** 免费开通状态机（应付为 0 时用）。 */
    val freeActivateState: FreeActivateUiState = FreeActivateUiState.Idle,
    val config: PaywallConfig = PaywallConfig(),
) {
    /** 兑换按钮是否可用：码长足够 + 未购/已撤销 + 非兑换中/限速中。 */
    val canRedeem: Boolean
        get() = (entitlement is PaywallEntitlement.NotOwned ||
            entitlement is PaywallEntitlement.Revoked) &&
            normalizeActivationCode(codeInput).length == ACTIVATION_CODE_LENGTH &&
            codeState !is ActivationCodeState.Redeeming &&
            codeState !is ActivationCodeState.RateLimited
    /** 提交单号按钮是否可用：未购/已撤销 + 单号长度足够 + 非提交/查状态中。 */
    val canSubmitClaim: Boolean
        get() = (entitlement is PaywallEntitlement.NotOwned ||
            entitlement is PaywallEntitlement.Revoked) &&
            normalizeTradeNoInput(claimTradeNoInput).length >= TRADE_NO_MIN_LENGTH &&
            claimState !is ClaimUiState.Submitting &&
            claimState !is ClaimUiState.Checking &&
            claimState !is ClaimUiState.Pending &&
            claimState !is ClaimUiState.Confirmed &&
            // 应付为 0 走免费开通，不走单号提交（amountFen 范围 1..5000）
            !inviteDiscount.isFreeActivate &&
            // 邀请减免未加载完/加载失败时应付不可信，禁止按猜测金额提交
            inviteDiscount.isReady

    /** 支付按钮是否可用：未购（或已撤销）+ 已勾协议 + 无进行中订单 + 非恢复中。 */
    val canPay: Boolean
        get() = (entitlement is PaywallEntitlement.NotOwned ||
            entitlement is PaywallEntitlement.Revoked) &&
            agreementChecked &&
            !orderState.isInProgress &&
            !isRestoring &&
            // 应付为 0 走免费开通，不拉起官方支付
            !inviteDiscount.isFreeActivate &&
            inviteDiscount.isReady

    /** 「免费开通」按钮可用：应付为 0 + 未购/已撤销 + 非开通中。 */
    val canFreeActivate: Boolean
        get() = (entitlement is PaywallEntitlement.NotOwned ||
            entitlement is PaywallEntitlement.Revoked) &&
            inviteDiscount.isFreeActivate &&
            freeActivateState !is FreeActivateUiState.Activating &&
            freeActivateState !is FreeActivateUiState.Success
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

    /** 切换交易单号提交渠道（微信 / 支付宝）。 */
    fun onClaimChannelSelected(channel: PayProvider)

    /** 交易单号输入变化（粘贴整段也可，上层去空白后回填）。 */
    fun onClaimTradeNoChange(raw: String)

    /** 修改付款时间（epoch 毫秒，日期时间选择器选定后回调）。 */
    fun onClaimPaidAtChange(paidAtMs: Long)

    /**
     * 打开邀请好友减免页（ui/invite/InviteScreen）。默认空实现：
     * 未接线时配合 [PaywallConfig.inviteEntryEnabled]=false 隐藏入口，不放死按钮。
     */
    fun onOpenInvite() {}

    /**
     * 刷新邀请减免（重新拉邀请状态，应付随新达标好友同步减少）。
     * 默认空实现；接线层覆盖后充值页展示「刷新邀请减免」入口。
     * 提交交易单号前接线层还会再刷新一次并与展示应付比对，
     * 金额已变化时不提交旧金额（见 PaywallEntry）。
     */
    fun onRefreshInviteDiscount() {}

    /**
     * 点击「免费开通」（应付为 0、邀满 25 人时展示）：上层调
     * InviteClient.freeActivate（POST /invite/free-activate）验签保存
     * 权益，结果经 [FreeActivateUiState] 回流，成功后 entitlement 转
     * Owned。默认空实现，未接线时按钮无动作（接线后须覆盖）。
     */
    fun onFreeActivate() {}

    /**
     * 提交交易单号：POST /claim/submit（金额为应付分，范围 1..5000，
     * 原价 ¥50 减邀请减免；应付为 0 走免费开通不走单号；服务器按
     * 自身邀请记录复核），本地保存 claimId；
     * 结果经 [ClaimUiState] 回流；正常提交成功即 confirmed 自动开通。
     */
    fun onSubmitClaim()

    /**
     * 刷新 claim 状态：GET /claim/status（pending 异常兜底时用）；
     * confirmed 时上层保存权益令牌并把 entitlement 转 Owned。打开付费墙
     * 时上层应自动调一次（本地有未终结 claim 时），本回调供手动刷新。
     */
    fun onRefreshClaimStatus()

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
    XIANYU(L10n.t("闲鱼")),
    AFDIAN(L10n.t("爱发电")),
}

/**
 * 付费墙渠道配置，由上层注入（远程配置或本地常量均可）。
 *
 * @param officialPaymentEnabled 是否展示微信/支付宝官方商户支付。
 *   默认 false（方案一定版：激活码 + 个人收款码手动发码）：关时官方支付
 *   按钮完全不渲染；办个体户执照开通商户后置 true 才展示官方支付区。
 * @param wechatId 作者微信号（Young 2026-12-14 提供：JL39023）。
 * @param qqNumber 作者 QQ 号占位，待 Young 提供；为空时不展示复制行。
 * @param xianyuUrl 闲鱼商品链接占位，Young 上架后填入；为空时不展示该入口。
 * @param afdianUrl 爱发电链接占位，Young 上架后填入；为空时不展示该入口。
 * @param authorContactText 联系作者的说明文案（联系方式由 Young 填入，
 *   联系方式默认值见 [wechatId]。
 * @param claimAutoUnlockNoticeText 自动开通与虚假单号封禁提示文案。
 */
data class PaywallConfig(
    val officialPaymentEnabled: Boolean = false,
    /**
     * 是否展示「邀请好友减免」入口。默认 false（邀请页接线后置 true）；
     * 减免金额行不受此开关影响，有减免数据即展示。
     */
    val inviteEntryEnabled: Boolean = false,
    val wechatId: String? = "JL39023",
    val qqNumber: String? = null,
    val xianyuUrl: String? = null,
    val afdianUrl: String? = null,
    val authorContactText: String =
        L10n.t("提交后未自动开通，或付款遇到问题，请联系作者并提供付款时间与交易单号后四位核对。"),
    /**
     * 自动开通提示（定版文案）：提交即开通 + 虚假单号封禁警告。
     * 不得改写为服务器向微信 / 支付宝核实真伪（个人码无此接口）。
     */
    val claimAutoUnlockNoticeText: String =
        L10n.t("提交交易单号后自动开通；请勿提交虚假单号，查实将封禁权益。"),
) {
    /** 该渠道链接是否已配置（未配置不展示入口，不放死链接）。 */
    fun urlOf(link: PurchaseLink): String? = when (link) {
        PurchaseLink.XIANYU -> xianyuUrl
        PurchaseLink.AFDIAN -> afdianUrl
    }
}

/** 作者联系方式类型（付款后联系领取激活码）。 */
enum class ContactKind(val label: String) {
    WECHAT_ID(L10n.t("微信号")),
    QQ("QQ"),
}

/** 交易单号本地预检最小长度（与 billing ClaimClient.isWellFormedTradeNo 对齐）。 */
const val TRADE_NO_MIN_LENGTH: Int = 6

/** 交易单号输入规范化：去全部空白（含全角），不改大小写（与 ClaimClient 一致）。 */
fun normalizeTradeNoInput(raw: String): String =
    raw.replace(Regex("[\\s\\u3000]"), "")

/**
 * 交易单号提交状态机。流转：Idle → Submitting → Confirmed（提交成功
 * 即自动开通，正常路径）/ Rejected（带原因，可改后重新提交）/
 * Failed（网络等，可重试）；Pending 仅为服务器返回 pending 的异常
 * 兜底（处理中，可刷新查状态）。打开付费墙时上层按本地保存的 claimId
 * 自动查一次未终结状态，防用户以为提交丢失而重复付款。
 */
sealed interface ClaimUiState {
    /** 未提交 / 可填写提交。 */
    data object Idle : ClaimUiState

    /** 正在提交单号到服务器。 */
    data object Submitting : ClaimUiState

    /** 正在查询开通状态（pending 兜底刷新）。 */
    data object Checking : ClaimUiState

    /**
     * 异常兜底：服务器返回 pending（处理中），非正常路径。
     * 正常提交成功直接 Confirmed 自动开通，不进本状态。
     * [claimId] 受理编号，[tradeNoMasked] 打码单号（如「…123456」），
     * [submittedAtText] 提交时间展示文案，可空。
     */
    data class Pending(
        val claimId: String,
        val tradeNoMasked: String,
        val submittedAtText: String? = null,
    ) : ClaimUiState

    /** 已自动开通（随后 entitlement 转 Owned）。 */
    data object Confirmed : ClaimUiState

    /**
     * 提交未通过。[reason] 为可直接展示的原因（如单号重复 / 格式不对）；
     * 表单保持可编辑，用户改对后可重新提交。
     */
    data class Rejected(val reason: String) : ClaimUiState

    /** 提交 / 查询失败（网络、限速、重复单号等）。[message] 通俗文案，可重试。 */
    data class Failed(val message: String) : ClaimUiState
}
