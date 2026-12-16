package app.paralino.android.interop.ui.billing

import app.paralino.android.utils.L10n

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ContentValues
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.R
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme
import app.paralino.android.interop.ui.ContactWechatLink
import app.paralino.android.interop.ui.CopyableText
import app.paralino.android.interop.ui.InteropErrorBanner
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.iconPainter
import app.paralino.android.interop.ui.interopAccentContent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
* 付费墙页（第六阶段 C 组）：完整功能 ¥50 一次性解锁（截屏不收费、完整显示）。
*
* 无状态 Composable：状态经 [PaywallUiState] 下发，动作经 [PaywallActions]
* 上报；主开通路径为个人收款码 + 交易单号提交自动开通（事后核查、
* 虚假单号封禁权益，billing/ClaimClient），激活码兑换保留，官方支付
* 默认关（契约见 PaywallUiModels.kt）。文案不得声称服务器向微信 /
* 支付宝核实单号真伪。
*
* 文案铁律：
* - 明示付费解锁的是功能使用权，不等于对方同意查看；对方授权口径：
* 首次申请弹窗点同意一次开通全部 12 项 + 保存，之后直接进入不再
* 逐项弹应用同意窗，逐项关闭/撤销后需重新授权，截屏/实时屏幕仍
* 每次安卓系统确认、通话每次亲手接听；敏感内容屏蔽规则不变
* （见 [ConsentHonestyCard]，不可删改弱化）；
* - 价格 ¥50 一次性、默认永久有效，不做倒计时 / 原价划线等虚假紧迫营销；
* - 退款文案为占位，须 Young 确认后替换（见 [REFUND_POLICY_PLACEHOLDER]）。
*
* 注意：与原作者设置页 `ui/settings/billing/PaywallScreen.kt` 同名不同包，
* 本文件包名为 `interop.ui.billing`，引用时注意区分。
*/

/**
* 退款政策正式文案（Young 2026-12-14 确认采用通用规则）。
*/
internal val REFUND_POLICY_PLACEHOLDER: String get() =
L10n.t("退款说明：付款后功能未能开通、重复付款或因系统故障无法使用的，可全额退款；") +
L10n.t("已开通使用的虚拟商品不支持无理由退款；") +
L10n.t("提交虚假交易单号被封禁的，不予退款。退款原路返回微信/支付宝，一般 3-7 个工作日到账。") +
L10n.t("申请退款请联系 JL39023 并提供交易单号。")

@Composable
fun PaywallScreen(
state: PaywallUiState,
actions: PaywallActions,
modifier: Modifier = Modifier,
) {
Column(
modifier = modifier
.fillMaxSize()
.background(MaterialTheme.colors.background)
.verticalScroll(rememberScrollState())
.padding(horizontal = 20.dp)
.padding(top = 16.dp, bottom = 32.dp),
) {
// 顶部：返回 + 标题
Row(verticalAlignment = Alignment.CenterVertically) {
Box(
modifier = Modifier
.size(48.dp)
.clip(CircleShape)
.background(MaterialTheme.colors.surface)
.clickable(onClick = actions::onClose),
contentAlignment = Alignment.Center,
) {
Icon(
painter = CoreAppIcons.ChevronLeft.asPainterResource(),
contentDescription = L10n.t("返回"),
modifier = Modifier.size(22.dp),
tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
)
}
Spacer(Modifier.width(12.dp))
Column(modifier = Modifier.weight(1f)) {
Text(
text = L10n.t("完整功能"),
style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
maxLines = 1,
overflow = TextOverflow.Ellipsis,
)
Text(
text = L10n.t("付费解锁 · 一次购买，长期使用"),
style = MaterialTheme.typography.body2.copy(
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
}
}

Spacer(Modifier.height(20.dp))

when (val entitlement = state.entitlement) {
is PaywallEntitlement.Unknown -> {
// 权益查询中：不先展示付费墙，避免已购用户被误导重复付款
PaywallLoadingCard(text = L10n.t("正在查询解锁状态…"))
}
is PaywallEntitlement.Owned -> {
OwnedContent(order = entitlement.order, actions = actions)
}
is PaywallEntitlement.NotOwned, is PaywallEntitlement.Revoked -> {
if (entitlement is PaywallEntitlement.Revoked) {
InteropErrorBanner(text = entitlement.reason)
Spacer(Modifier.height(16.dp))
}
PurchaseContent(state = state, actions = actions)
}
}
}
}

/** 未购 / 已撤销时的购买区：价格卡 + 四项说明 + 诚实说明 + 渠道 + 协议 + 支付。 */
@Composable
private fun PurchaseContent(state: PaywallUiState, actions: PaywallActions) {
val orderState = state.orderState

// 价格卡：¥50 大字，一次性解锁，无划线原价、无倒计时
Column(
modifier = Modifier
.fillMaxWidth()
.shadow(
elevation = 8.dp,
shape = RoundedCornerShape(20.dp),
spotColor = AppColors.accent,
)
.clip(RoundedCornerShape(20.dp))
.background(MaterialTheme.colors.surface)
.border(
width = 1.5.dp,
color = AppColors.accent.copy(alpha = 0.55f),
shape = RoundedCornerShape(20.dp),
)
.padding(20.dp),
horizontalAlignment = Alignment.CenterHorizontally,
) {
Text(
text = L10n.t(PAYWALL_PRODUCT_NAME),
style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
)
Spacer(Modifier.height(10.dp))
Row(verticalAlignment = Alignment.Bottom) {
Text(
text = "¥",
style = MaterialTheme.typography.h5.copy(
fontWeight = FontWeight.Bold,
color = interopAccentContent(),
),
modifier = Modifier.padding(bottom = 6.dp),
)
Text(
text = state.inviteDiscount.payableText.removePrefix("¥"),
style = MaterialTheme.typography.h3.copy(
fontSize = 44.sp,
fontWeight = FontWeight.Bold,
color = interopAccentContent(),
),
)
Spacer(Modifier.width(8.dp))
Text(
text = L10n.t("一次性"),
style = MaterialTheme.typography.body2.copy(
fontWeight = FontWeight.SemiBold,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
modifier = Modifier.padding(bottom = 8.dp),
)
}
Spacer(Modifier.height(6.dp))
Text(
text = if (state.inviteDiscount.isFreeActivate) {
L10n.t("已邀满 25 人，免费开通，长期有效（默认永久解锁），没有自动续费。")
} else {
L10n.t("一次付款，长期有效（默认永久解锁），没有自动续费。")
},
style = MaterialTheme.typography.body2.copy(
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
// 邀请减免明细：始终显示原价 - 邀请减免 = 应付（无减免显示减 ¥0），
// 应付随邀请人数自动减免；加载失败才不显示明细、按原价并提示刷新。
if (state.inviteDiscount.loadFailed) {
Spacer(Modifier.height(10.dp))
Text(
text = L10n.tp(L10n.t("邀请减免加载失败，暂按原价 "), (PAYWALL_PRICE_TEXT), L10n.t(" 显示；如已有减免，请稍后刷新或去邀请页查看后再付款。")),
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
lineHeight = 18.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
 } else {
Spacer(Modifier.height(14.dp))
InvitePriceBreakdown(discount = state.inviteDiscount, actions = actions)
}
if (state.config.inviteEntryEnabled) {
Spacer(Modifier.height(14.dp))
Row(
modifier = Modifier
.fillMaxWidth()
.heightIn(min = 48.dp)
.clip(RoundedCornerShape(14.dp))
.background(AppColors.accent.copy(alpha = 0.12f))
.clickable(onClick = actions::onOpenInvite)
.padding(horizontal = 14.dp),
verticalAlignment = Alignment.CenterVertically,
) {
Icon(
painter = CoreAppIcons.PersonAdd.asPainterResource(),
contentDescription = null,
modifier = Modifier.size(20.dp),
tint = interopAccentContent(),
)
Spacer(Modifier.width(10.dp))
Column(modifier = Modifier.weight(1f)) {
Text(
text = L10n.t("邀请好友减免（邀请码 ML 开头）"),
style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
)
Text(
text = if (state.inviteDiscount.isFreeActivate) {
L10n.tp(L10n.t("已邀 "), (state.inviteDiscount.progressCount), L10n.t("/25 人，已减满 ¥50，可免费开通"))
} else if (state.inviteDiscount.hasDiscount) {
L10n.tp(L10n.t("已邀 "), (state.inviteDiscount.progressCount), L10n.t("/25 人，已减 ")) +
L10n.tp((state.inviteDiscount.discountText), L10n.t("，还差 "), (state.inviteDiscount.invitesToFree), L10n.t(" 人免费开通"))
} else {
L10n.t("邀请一人减 ¥2，邀满 25 人免费开通")
},
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
}
Icon(
painter = CoreAppIcons.ChevronRight.asPainterResource(),
contentDescription = null,
modifier = Modifier.size(20.dp),
tint = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
)
}
}
}

Spacer(Modifier.height(20.dp))

Text(
text = L10n.t("解锁后可用的功能"),
style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
)
Spacer(Modifier.height(4.dp))
Text(
text = L10n.t("未付费：相册只显示前6张、解锁后显示全部照片，摄像头/屏幕流畅档、麦克风锁定；截屏完整显示，位置、应用情况免费。付费后全部放开。"),
style = MaterialTheme.typography.body2.copy(
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
Spacer(Modifier.height(14.dp))

// 解锁项说明（麦克风/相册全量/自由选档，文案与面板一致）
Column(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(20.dp))
.background(MaterialTheme.colors.surface)
.padding(horizontal = 16.dp, vertical = 6.dp),
) {
PAYWALL_UNLOCK_FEATURES.forEachIndexed { index, feature ->
Row(
modifier = Modifier
.fillMaxWidth()
.padding(vertical = 12.dp),
verticalAlignment = Alignment.Top,
) {
Box(
modifier = Modifier
.size(42.dp)
.clip(RoundedCornerShape(12.dp))
.background(AppColors.accent.copy(alpha = 0.16f)),
contentAlignment = Alignment.Center,
) {
Icon(
painter = feature.iconPainter(),
contentDescription = null,
modifier = Modifier.size(23.dp),
tint = interopAccentContent(),
)
}
Spacer(Modifier.width(12.dp))
Column(modifier = Modifier.weight(1f)) {
Text(
text = when (feature) {
app.paralino.android.interop.ui.InteropFeature.SCREEN_LIVE -> L10n.t("实时屏幕")
else -> feature.title
},
style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
)
Spacer(Modifier.height(2.dp))
Text(
text = feature.consentDetail,
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
lineHeight = 18.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
}
}
if (index < PAYWALL_UNLOCK_FEATURES.lastIndex) {
Box(
modifier = Modifier
.fillMaxWidth()
.height(1.dp)
.background(MaterialTheme.colors.onSurface.copy(alpha = 0.08f)),
)
}
}
}

Spacer(Modifier.height(16.dp))
ConsentHonestyCard()
Spacer(Modifier.height(20.dp))

// 订单状态区：进行中 / 成功 / 失败 / 取消，成功与进行中时隐藏渠道与支付区
when (orderState) {
is PaywallOrderState.CreatingOrder ->
PaywallLoadingCard(text = L10n.t("正在创建订单…请勿重复点击"))
is PaywallOrderState.Paying ->
PaywallLoadingCard(
text = L10n.tp(L10n.t("正在打开"), (orderState.provider.label), L10n.t("…\n请在"), (orderState.provider.label), L10n.t("内完成付款，完成后回到本页。")),
)
is PaywallOrderState.Verifying ->
PaywallLoadingCard(text = L10n.t("正在确认支付结果…\n如已扣款请勿重复付款，确认成功后自动解锁。"))
is PaywallOrderState.Success -> {
SuccessContent(order = orderState.order, actions = actions)
return
}
is PaywallOrderState.Failed -> {
InteropErrorBanner(
text = orderState.reason,
onRetry = if (orderState.canRetry && state.canPay) actions::onRetry else null,
)
Spacer(Modifier.height(16.dp))
}
is PaywallOrderState.Cancelled -> {
Row(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(16.dp))
.background(MaterialTheme.colors.surface)
.padding(16.dp),
verticalAlignment = Alignment.CenterVertically,
) {
Icon(
painter = CoreAppIcons.InfoCircle.asPainterResource(),
contentDescription = null,
modifier = Modifier.size(20.dp),
tint = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
)
Spacer(Modifier.width(10.dp))
Text(
text = L10n.t("已取消付款，没有产生扣款。需要时再购买即可。"),
style = MaterialTheme.typography.body2.copy(
color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
lineHeight = 20.sp,
),
)
}
Spacer(Modifier.height(16.dp))
}
is PaywallOrderState.Idle -> Unit
}

if (orderState.isInProgress) {
Spacer(Modifier.height(12.dp))
Text(
text = L10n.t("如长时间无结果，可返回后点「恢复权益」查询，不会重复扣款。"),
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
return
}

// 官方商户支付：开关默认关，关时完全不渲染官方支付按钮（方案一定版）
if (!state.config.officialPaymentEnabled) {
// 主路径：真实收款码（扫码付应付）→ 提交交易单号 → 自动开通；
// 激活码兑换保留为并行入口。应付为 0（邀满 25 人）时只展示
// 「免费开通」，隐藏收款码与单号提交区（单号金额范围 1..5000）。
if (state.inviteDiscount.isFreeActivate) {
FreeActivateSection(state = state, actions = actions)
} else {
PurchaseQrSection(state = state, actions = actions)
Spacer(Modifier.height(16.dp))
ClaimSubmitSection(state = state, actions = actions)
}
Spacer(Modifier.height(16.dp))
ActivationCodeSection(state = state, actions = actions)
Spacer(Modifier.height(16.dp))
RestorePurchaseSection(state = state, actions = actions)
Spacer(Modifier.height(16.dp))
Text(
text = REFUND_POLICY_PLACEHOLDER,
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
lineHeight = 18.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
return
}

// 应付为 0 时不拉起官方支付，只展示「免费开通」
if (state.inviteDiscount.isFreeActivate) {
FreeActivateSection(state = state, actions = actions)
Spacer(Modifier.height(18.dp))
ActivationCodeSection(state = state, actions = actions)
Spacer(Modifier.height(16.dp))
RestorePurchaseSection(state = state, actions = actions)
Spacer(Modifier.height(16.dp))
Text(
text = REFUND_POLICY_PLACEHOLDER,
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
lineHeight = 18.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
return
}

// 支付方式选择：微信支付 / 支付宝，整行可点（≥56dp）
Text(
text = L10n.t("选择支付方式"),
style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
)
Spacer(Modifier.height(12.dp))
PayProvider.entries.forEach { provider ->
ProviderOptionRow(
provider = provider,
selected = state.selectedProvider == provider,
enabled =!state.isRestoring,
onClick = { actions.onProviderSelected(provider)},
)
Spacer(Modifier.height(10.dp))
}

Spacer(Modifier.height(6.dp))

// 协议勾选：未勾禁用支付；协议 / 隐私可点开全文（各自 ≥48dp 点击区）
Row(
modifier = Modifier.fillMaxWidth(),
verticalAlignment = Alignment.Top,
) {
Box(
modifier = Modifier
.size(48.dp)
.clip(CircleShape)
.clickable {
actions.onAgreementCheckedChange(!state.agreementChecked)
},
contentAlignment = Alignment.Center,
) {
Checkbox(
checked = state.agreementChecked,
onCheckedChange = actions::onAgreementCheckedChange,
colors = CheckboxDefaults.colors(
checkedColor = if (MaterialTheme.colors.isLight) {
AppColors.accentDark
} else {
AppColors.accent
},
uncheckedColor = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
checkmarkColor = Color.White,
),
)
}
Spacer(Modifier.width(2.dp))
Column(modifier = Modifier.weight(1f)) {
Text(
text = L10n.t("我已阅读并同意以下协议，知晓付费解锁的是功能使用权，不等于对方同意查看；对方首次申请弹窗点「同意」一次开通全部 12 项功能和保存，之后直接进入、不再逐项弹应用同意窗："),
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
lineHeight = 18.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
),
modifier = Modifier.padding(top = 4.dp),
)
Row {
AgreementLink(text = L10n.t("《用户协议》"), onClick = actions::onOpenTerms)
AgreementLink(text = L10n.t("《隐私政策》"), onClick = actions::onOpenPrivacy)
}
}
}

Spacer(Modifier.height(10.dp))

InteropPrimaryButton(
text = L10n.tp(L10n.t("用"), (state.selectedProvider.label), L10n.t("支付 "), (state.inviteDiscount.payableText)),
onClick = { actions.onPay(state.selectedProvider)},
enabled = state.canPay,
modifier = Modifier.fillMaxWidth(),
)
if (!state.agreementChecked) {
Spacer(Modifier.height(8.dp))
Text(
text = L10n.t("请先勾选同意用户协议与隐私政策，再进行支付。"),
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
}

Spacer(Modifier.height(18.dp))
ActivationCodeSection(state = state, actions = actions)
Spacer(Modifier.height(16.dp))
RestorePurchaseSection(state = state, actions = actions)

Spacer(Modifier.height(16.dp))
Text(
text = REFUND_POLICY_PLACEHOLDER,
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
lineHeight = 18.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
}

/** 已购状态：已解锁标识 + 四项清单 + 订单信息 + 恢复权益（刷新权益）。 */
@Composable
private fun OwnedContent(order: PaywallOrderInfo?, actions: PaywallActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.CheckCircle.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = L10n.t("已解锁"),
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            PaidUnlockedBadge()
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = L10n.t("麦克风已解锁，相册可看全部，摄像头/屏幕可自由选") +
                L10n.t("清晰度，截屏完整显示；一次购买长期有效，没有自动续费。"),
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 20.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
        Spacer(Modifier.height(14.dp))
        ConsentHonestyCard()
        if (order != null) {
            Spacer(Modifier.height(16.dp))
            OrderInfoCard(order = order)
        }
        Spacer(Modifier.height(18.dp))
        InteropPrimaryButton(
            text = L10n.t("开始使用"),
            onClick = actions::onStartUsing,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        InteropSecondaryButton(
            text = L10n.t("刷新权益状态"),
            onClick = actions::onRestorePurchase,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 支付成功：对勾 + 订单信息 + 开始使用。成功只由服务端确认后展示。 */
@Composable
private fun SuccessContent(order: PaywallOrderInfo, actions: PaywallActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(AppColors.accent.copy(alpha = 0.12f))
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.45f),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = CoreAppIcons.CheckCircle.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = interopAccentContent(),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = L10n.t("支付成功，已解锁"),
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("付费功能现在可以使用，截屏完整显示。付费不等于对方同意：对方首次申请时弹窗点「同意」一次开通全部 12 项功能和保存，之后申请直接进入、不再逐项弹应用同意窗；逐项关闭或撤销后该项需重新授权，截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
        Spacer(Modifier.height(16.dp))
        OrderInfoCard(order = order)
        Spacer(Modifier.height(18.dp))
        InteropPrimaryButton(
            text = L10n.t("开始使用"),
            onClick = actions::onStartUsing,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 订单信息卡：商品 / 金额 / 渠道 / 时间 / 订单号，缺失项不展示。 */
@Composable
private fun OrderInfoCard(order: PaywallOrderInfo) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OrderInfoRow(label = L10n.t("商品"), value = order.productName)
        OrderInfoRow(label = L10n.t("实付金额"), value = order.amountText)
        OrderInfoRow(label = L10n.t("支付方式"), value = order.provider.label)
        if (order.paidAtText != null) {
            OrderInfoRow(label = L10n.t("支付时间"), value = order.paidAtText)
        }
        OrderInfoRow(label = L10n.t("订单号"), value = order.orderId)
    }
}

@Composable
private fun OrderInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
            modifier = Modifier.width(76.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 诚实说明卡（铁律，不可删）：付费 ≠ 对方同意。
 * 付费墙、已购页均展示，防止用户误以为付了钱就能直接看对方。
 */
@Composable
private fun ConsentHonestyCard() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .padding(16.dp),
    ) {
        Icon(
            painter = CoreAppIcons.ShieldLock.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = interopAccentContent(),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = L10n.t("请注意：付费解锁的是你使用这些功能的权利，不等于对方同意被查看。") +
                L10n.t("第一次使用、首次申请时对方手机弹窗授权，点「同意」一次开通") +
                L10n.t("全部 12 项功能和保存；之后申请直接进入功能、不再逐项弹应用") +
                L10n.t("同意窗。对方逐项关闭或撤销后，该项需重新授权；截屏/实时屏幕") +
                L10n.t("仍每次弹安卓系统确认，通话仍每次亲手接听。对方可随时停止，") +
                L10n.t("验证码等敏感内容屏蔽规则不变。"),
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 20.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
    }
}

/** 支付渠道选择行：单选语义，整行 ≥56dp 可点，选中态 accent 描边 + 淡底。 */
@Composable
private fun ProviderOptionRow(
    provider: PayProvider,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) {
                    AppColors.accent.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colors.surface
                },
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) {
                    AppColors.accent.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.14f)
                },
                shape = RoundedCornerShape(16.dp),
            )
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = when (provider) {
                // 无微信 / 支付宝品牌图标（零新增依赖）：用语义接近的已有图标 + 文字标签
                PayProvider.WECHAT -> CoreAppIcons.Communication.asPainterResource()
                PayProvider.ALIPAY -> CoreAppIcons.LicenseTicket.asPainterResource()
            },
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = if (selected) {
                interopAccentContent()
            } else {
                MaterialTheme.colors.onSurface.copy(alpha = 0.62f)
            },
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = provider.label,
                style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
            )
            Text(
                text = when (provider) {
                    PayProvider.WECHAT -> L10n.t("跳转微信完成付款")
                    PayProvider.ALIPAY -> L10n.t("跳转支付宝完成付款")
                },
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        }
        Spacer(Modifier.width(12.dp))
        // 单选圈：选中填 accent + 白勾，未选空心圈
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    if (selected) {
                        if (MaterialTheme.colors.isLight) AppColors.accentDark else AppColors.accent
                    } else {
                        Color.Transparent
                    },
                )
                .border(
                    width = 1.5.dp,
                    color = if (selected) {
                        Color.Transparent
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.35f)
                    },
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    painter = CoreAppIcons.Check.asPainterResource(),
                    contentDescription = L10n.t("已选择"),
                    modifier = Modifier.size(15.dp),
                    tint = Color.White,
                )
            }
        }
    }
}

/** 协议链接：文字 + ≥48dp 点击区。 */
@Composable
private fun AgreementLink(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = interopAccentContent(),
            ),
        )
    }
}

/** 恢复权益入口：同设备重兑幂等；换机 / 重装时查权益或联系作者，不重复收费。 */
@Composable
private fun RestorePurchaseSection(state: PaywallUiState, actions: PaywallActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .padding(16.dp),
    ) {
        Text(
            text = L10n.t("已经买过？"),
            style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("同一台手机重新输入同一个激活码不会重复消耗。换手机或重装后未解锁时，点这里恢复权益；恢复不了请联系作者核对付款记录，不会再次收费。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        if (state.restoreMessage != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = state.restoreMessage,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = interopAccentContent(),
                ),
            )
        }
        Spacer(Modifier.height(12.dp))
        InteropSecondaryButton(
            text = if (state.isRestoring) L10n.t("正在查询…") else L10n.t("恢复权益"),
            onClick = actions::onRestorePurchase,
            enabled = !state.isRestoring && !state.orderState.isInProgress,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 进行中加载卡：转圈 + 说明文案（可多行，大字体不截断）。 */
@Composable
private fun PaywallLoadingCard(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(26.dp),
            color = interopAccentContent(),
            strokeWidth = 3.dp,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
                lineHeight = 20.sp,
            ),
        )
    }
}

private val previewActions = object : PaywallActions {
    override fun onPay(provider: PayProvider) = Unit
    override fun onProviderSelected(provider: PayProvider) = Unit
    override fun onAgreementCheckedChange(checked: Boolean) = Unit
    override fun onRetry() = Unit
    override fun onCodeInputChange(raw: String) = Unit
    override fun onRedeemCode() = Unit
    override fun onClaimChannelSelected(channel: PayProvider) = Unit
    override fun onClaimTradeNoChange(raw: String) = Unit
    override fun onClaimPaidAtChange(paidAtMs: Long) = Unit
    override fun onSubmitClaim() = Unit
    override fun onRefreshClaimStatus() = Unit
    override fun onOpenPurchaseLink(link: PurchaseLink) = Unit
    override fun onCopyContact(kind: ContactKind) = Unit
    override fun onRestorePurchase() = Unit
    override fun onOpenTerms() = Unit
    override fun onOpenPrivacy() = Unit
    override fun onStartUsing() = Unit
    override fun onClose() = Unit
}

private fun previewOrder() = PaywallOrderInfo(
    orderId = "202612140001",
    provider = PayProvider.WECHAT,
    paidAtText = "2026-12-14 10:30",
)

@Preview(name = L10n.t("付费墙 · 未购浅色"), showBackground = true, heightDp = 1100)
@Composable
private fun PaywallPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    agreementChecked = true,
                ),
                actions = previewActions,
            )
        }
    }
}

@Preview(
    name = L10n.t("付费墙 · 未购深色"),
    showBackground = true,
    heightDp = 1100,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PaywallPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(entitlement = PaywallEntitlement.NotOwned),
                actions = previewActions,
            )
        }
    }
}

@Preview(name = L10n.t("付费墙 · 支付中"), showBackground = true, heightDp = 900)
@Composable
private fun PaywallPreviewPaying() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    orderState = PaywallOrderState.Paying(PayProvider.WECHAT),
                    agreementChecked = true,
                ),
                actions = previewActions,
            )
        }
    }
}

@Preview(name = L10n.t("付费墙 · 失败可重试"), showBackground = true, heightDp = 1100)
@Composable
private fun PaywallPreviewFailed() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    orderState = PaywallOrderState.Failed(
                        reason = L10n.t("支付未完成：网络连接中断。如已扣款，点「恢复权益」即可解锁，不会重复收费。"),
                    ),
                    agreementChecked = true,
                ),
                actions = previewActions,
            )
        }
    }
}

@Preview(name = L10n.t("付费墙 · 已购"), showBackground = true, heightDp = 800)
@Composable
private fun PaywallPreviewOwned() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.Owned(order = previewOrder()),
                ),
                actions = previewActions,
            )
        }
    }
}

@Preview(
    name = L10n.t("付费墙 · 成功深色"),
    showBackground = true,
    heightDp = 900,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PaywallPreviewSuccessDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    orderState = PaywallOrderState.Success(order = previewOrder()),
                    agreementChecked = true,
                ),
                actions = previewActions,
            )
        }
    }
}

/**
 * 激活码兑换区（主入口）：输入框自动大写、4 位分组格式化、粘贴识别
 * （格式化在上层经 formatActivationCode 完成，见 PaywallUiModels.kt）；
 * 成功 / 失败 / 已兑换 / 限速状态均明确展示，不静默失败。
 */
@Composable
private fun ActivationCodeSection(state: PaywallUiState, actions: PaywallActions) {
    val codeState = state.codeState
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.5.dp,
                color = AppColors.accent.copy(alpha = 0.55f),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(20.dp),
    ) {
        Text(
            text = L10n.t("已有激活码？在此兑换"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("如作者另外发了你激活码，输入后点「兑换解锁」即可开通（与提交交易单号二选一，勿重复付款）。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = state.codeInput,
            onValueChange = actions::onCodeInputChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            enabled = codeState !is ActivationCodeState.Redeeming &&
                codeState !is ActivationCodeState.RateLimited,
            singleLine = true,
            label = { Text(L10n.t("激活码")) },
            placeholder = { Text("XXXX-XXXX-XXXX-XXXX") },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                keyboardType = KeyboardType.Ascii,
                autoCorrect = false,
            ),
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                focusedBorderColor = interopAccentContent(),
                focusedLabelColor = interopAccentContent(),
                cursorColor = interopAccentContent(),
            ),
            textStyle = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            ),
        )
        Spacer(Modifier.height(12.dp))

        when (codeState) {
            is ActivationCodeState.Redeeming -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = interopAccentContent(),
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = L10n.t("正在校验激活码…"),
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.Success -> {
                CodeStateBanner(
                    text = L10n.t("兑换成功，已解锁付费功能，截屏完整显示。对方首次申请弹窗点「同意」一次开通全部 12 项功能和保存，之后直接进入、不再逐项弹应用同意窗；逐项关闭或撤销后该项需重新授权，截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。"),
                    isError = false,
                )
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.Failed -> {
                CodeStateBanner(text = codeState.reason, isError = true)
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.AlreadyRedeemed -> {
                CodeStateBanner(
                    text = L10n.t("这个激活码已被兑换，不能重复使用。如是你本人买的，请点下方「恢复权益」或联系作者核对。"),
                    isError = true,
                )
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.RateLimited -> {
                CodeStateBanner(
                    text = L10n.tp(L10n.t("输错次数过多，请"), (codeState.retryAfterText), L10n.t("再试。激活码请直接复制粘贴，避免手输出错。")),
                    isError = true,
                )
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.Idle -> Unit
        }

        InteropPrimaryButton(
            text = if (codeState is ActivationCodeState.Redeeming) L10n.t("正在兑换…") else L10n.t("兑换解锁"),
            onClick = actions::onRedeemCode,
            enabled = state.canRedeem,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.codeInput.isNotEmpty() &&
            normalizeActivationCode(state.codeInput).length < ACTIVATION_CODE_LENGTH
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.tp(L10n.t("激活码还没输完整（共 "), (ACTIVATION_CODE_LENGTH), L10n.t(" 位），可直接粘贴整串激活码。")),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        }
    }
}

/** 兑换结果横幅：成功绿淡底，失败红淡底，文案通俗不施压。 */
@Composable
private fun CodeStateBanner(text: String, isError: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isError) {
                    AppColors.redMain.copy(alpha = 0.10f)
                } else {
                    AppColors.accent.copy(alpha = 0.14f)
                },
            )
            .padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = if (isError) {
                CoreAppIcons.Warning.asPainterResource()
            } else {
                CoreAppIcons.CheckCircle.asPainterResource()
            },
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (isError) AppColors.redMain else interopAccentContent(),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
                lineHeight = 20.sp,
                color = if (isError) AppColors.redMain else interopAccentContent(),
            ),
        )
    }
}

@Composable
private fun PurchaseStepRow(step: String, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(AppColors.accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = step,
                style = MaterialTheme.typography.caption.copy(
                    fontWeight = FontWeight.Bold,
                    color = interopAccentContent(),
                ),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(lineHeight = 20.sp),
            modifier = Modifier.weight(1f),
        )
    }
}

@Preview(name = L10n.t("付费墙 · 激活码兑换失败"), showBackground = true, heightDp = 1200)
@Composable
private fun PaywallPreviewCodeFailed() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    codeInput = "ABCD-1234-EFGH-5678",
                    codeState = ActivationCodeState.AlreadyRedeemed,
                    config = PaywallConfig(
                        xianyuUrl = "https://example.invalid/xianyu",
                        afdianUrl = "https://example.invalid/afdian",
                    ),
                ),
                actions = previewActions,
            )
        }
    }
}

/**
 * 购买区（第七阶段 B 组定版）：微信 / 支付宝真实个人收款码（可切换、
 * 点击放大、长按保存到相册）、四步引导、联系方式一键复制、防诈骗提醒。
 *
 * 收款码图片为 Young 提供的真实图片（drawable-nodpi/pay_qr_wechat.png、
 * pay_qr_alipay.png，完整二维码带白边），展示时白底、等比不变形；
 * 换码须换图发版，不得在代码里改绘 / 裁切二维码。
 */
@Composable
private fun PurchaseQrSection(state: PaywallUiState, actions: PaywallActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Text(
            text = L10n.tp(L10n.t("扫码付款购买（应付 "), (state.inviteDiscount.payableText), "）"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(12.dp))

        // 四步引导（定版文案）：扫码 → 复制单号 → 提交 → 自动开通
        PurchaseStepRow(
            step = "1",
            text = if (state.inviteDiscount.hasDiscount) {
                L10n.tp(L10n.t("扫下方收款码，付款金额改为应付 "), (state.inviteDiscount.payableText)) +
                    L10n.tp(L10n.t("（原价 "), (PAYWALL_PRICE_TEXT), L10n.t("，邀请减免 "), (state.inviteDiscount.discountText), "；") +
                    L10n.t("付款前核对金额与收款人）。")
            } else {
                L10n.tp(L10n.t("扫下方收款码，付款 "), (PAYWALL_PRICE_TEXT), L10n.t("（付款前核对金额与收款人）。"))
            },
        )
        PurchaseStepRow(step = "2", text = L10n.t("在微信 / 支付宝账单里找到这笔付款，复制交易单号。"))
        PurchaseStepRow(step = "3", text = L10n.t("在下方「提交交易单号」处粘贴单号并提交。"))
        PurchaseStepRow(step = "4", text = L10n.t("提交后自动开通。"))
        Spacer(Modifier.height(16.dp))

        // 微信 / 支付宝切换（复用 selectedProvider 状态，整行 ≥48dp 可点）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colors.background)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PayProvider.entries.forEach { provider ->
                val selected = state.selectedProvider == provider
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            if (selected) {
                                if (MaterialTheme.colors.isLight) {
                                    AppColors.accentDark
                                } else {
                                    AppColors.accent
                                }
                            } else {
                                Color.Transparent
                            },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { actions.onProviderSelected(provider) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when (provider) {
                            PayProvider.WECHAT -> L10n.t("微信收款码")
                            PayProvider.ALIPAY -> L10n.t("支付宝收款码")
                        },
                        style = MaterialTheme.typography.button.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (selected) {
                                Color.White
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
                            },
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))

        QrImageCard(provider = state.selectedProvider, payableText = state.inviteDiscount.payableText)
        Spacer(Modifier.height(14.dp))

        Text(
            text = L10n.tp(L10n.t("扫码付款 "), (state.inviteDiscount.payableText), L10n.t(" 后，在下方提交交易单号")),
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
                color = interopAccentContent(),
            ),
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("一次性解锁完整功能：麦克风、相册全部照片、摄像头/屏幕自由选清晰度，长期有效，没有自动续费。") +
                L10n.tp(L10n.t("付款前请核对金额为应付 "), (state.inviteDiscount.payableText), "。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )

        Spacer(Modifier.height(18.dp))

        // TODO(Young)：提供微信号 / QQ 后经 PaywallConfig 注入，配置后展示一键复制
        Text(
            text = L10n.t("遇到问题联系作者"),
            style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(8.dp))
        val contacts = listOfNotNull(
            state.config.wechatId?.let { ContactKind.WECHAT_ID to it },
            state.config.qqNumber?.let { ContactKind.QQ to it },
        )
        if (contacts.isEmpty()) {
            // 长按整句只复制微信号本身，不带说明文字。
            CopyableText(
                text = L10n.t("作者联系方式：JL39023（微信）。付款或退款问题请通过此方式联系，请勿向其他自称作者的人付款。"),
                copyText = "JL39023",
                copyLabel = L10n.t("微信号"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        } else {
            contacts.forEach { (kind, value) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = kind.label,
                            style = MaterialTheme.typography.body2.copy(
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                            ),
                        )
                        // 联系方式长按复制本身，与右侧「复制」按钮同值。
                        CopyableText(
                            text = value,
                            copyLabel = kind.label,
                            style = MaterialTheme.typography.subtitle2.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(AppColors.accent.copy(alpha = 0.16f))
                            .clickable { actions.onCopyContact(kind) }
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = CoreAppIcons.ContentCopy.asPainterResource(),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = interopAccentContent(),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = L10n.t("复制"),
                                style = MaterialTheme.typography.button.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = interopAccentContent(),
                                ),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = state.config.authorContactText,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )

        // 联系微信可点击行（点 JL39023 才弹窗二维码，不常驻显示图片；本屏仅此一处弹窗入口）
        Spacer(Modifier.height(6.dp))
        ContactWechatLink()

        // 闲鱼 / 爱发电入口（占位配置，未配置不展示，不放死链接）
        val configuredLinks = PurchaseLink.entries.filter { state.config.urlOf(it) != null }
        if (configuredLinks.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            configuredLinks.forEach { link ->
                InteropSecondaryButton(
                    text = L10n.tp(L10n.t("也可以去"), (link.label), L10n.t("购买（"), (PAYWALL_PRICE_TEXT), "）"),
                    onClick = { actions.onOpenPurchaseLink(link) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        Spacer(Modifier.height(14.dp))
        AntiFraudCard()
    }
}

/**
 * 真实收款码卡：白底、等比完整展示（图片自带白边，不裁切不变形）。
 * 点击放大查看（对话框大图，方便另一台手机扫码 / 截图识别）；
 * 长按保存到相册（可用微信 / 支付宝扫一扫从相册识别）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QrImageCard(provider: PayProvider, payableText: String = PAYWALL_PRICE_TEXT) {
    var showEnlarged by remember(provider) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val label = when (provider) {
        PayProvider.WECHAT -> L10n.t("微信收款码")
        PayProvider.ALIPAY -> L10n.t("支付宝收款码")
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppColors.qrCardBackground)
            .border(
                width = 1.dp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.14f),
                shape = RoundedCornerShape(16.dp),
            )
            .combinedClickable(
                onClick = { showEnlarged = true },
                onLongClick = {
                    scope.launch { saveQrImageToGallery(context, provider) }
                },
            )
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(
                when (provider) {
                    PayProvider.WECHAT -> R.drawable.pay_qr_wechat
                    PayProvider.ALIPAY -> R.drawable.pay_qr_alipay
                },
            ),
            contentDescription = L10n.tp((label), L10n.t("，应付金额 "), (payableText), L10n.t("，点击放大，长按保存到相册")),
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .aspectRatio(1f),
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.subtitle2.copy(
                fontWeight = FontWeight.Bold,
                color = AppColors.qrCardText,
            ),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.tp(L10n.t("应付金额 "), (payableText), L10n.t(" · 点击放大 · 长按保存到相册")),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = AppColors.qrCardSubText,
            ),
        )
    }
    if (showEnlarged) {
        QrEnlargeDialog(provider = provider, payableText = payableText, onDismiss = { showEnlarged = false })
    }
}

/** 收款码放大对话框：大图白底完整展示 + 保存到相册 + 关闭。 */
@Composable
private fun QrEnlargeDialog(provider: PayProvider, payableText: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val label = when (provider) {
        PayProvider.WECHAT -> L10n.t("微信收款码")
        PayProvider.ALIPAY -> L10n.t("支付宝收款码")
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(AppColors.qrCardBackground)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = L10n.tp((label), L10n.t(" · 应付 "), (payableText)),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                    color = AppColors.qrCardText,
                ),
            )
            Spacer(Modifier.height(14.dp))
            Image(
                painter = painterResource(
                    when (provider) {
                        PayProvider.WECHAT -> R.drawable.pay_qr_wechat
                        PayProvider.ALIPAY -> R.drawable.pay_qr_alipay
                    },
                ),
                contentDescription = L10n.tp((label), L10n.t("大图，应付金额 "), (payableText)),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                contentScale = ContentScale.Fit,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.tp(L10n.t("用另一台手机扫码，或保存到相册后用微信 / 支付宝扫一扫识别。付款金额请改为应付 "), (payableText), L10n.t("，付款前核对金额与收款人。")),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = AppColors.qrCardSubText,
                ),
            )
            Spacer(Modifier.height(16.dp))
            InteropPrimaryButton(
                text = L10n.t("保存到相册"),
                onClick = { scope.launch { saveQrImageToGallery(context, provider) } },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            InteropSecondaryButton(
                text = L10n.t("关闭"),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 保存收款码原图到相册（MediaStore，minSdk 29 无需存储权限）。
 * 保存的是资源原图字节重编码 PNG，二维码内容不变；失败 Toast 明示，不静默。
 */
private suspend fun saveQrImageToGallery(context: Context, provider: PayProvider) {
    val resId = when (provider) {
        PayProvider.WECHAT -> R.drawable.pay_qr_wechat
        PayProvider.ALIPAY -> R.drawable.pay_qr_alipay
    }
    val fileName = when (provider) {
        PayProvider.WECHAT -> "pay_qr_wechat.png"
        PayProvider.ALIPAY -> "pay_qr_alipay.png"
    }
    val saved = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = BitmapFactory.decodeResource(context.resources, resId)
                ?: error("decode failed")
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/My Love",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values,
            ) ?: error("insert failed")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
            } ?: error("openOutputStream failed")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            true
        }.getOrDefault(false)
    }
    Toast.makeText(
        context,
        if (saved) L10n.t("收款码已保存到相册") else L10n.t("保存失败，请截图保存收款码"),
        Toast.LENGTH_SHORT,
    ).show()
}

/**
 * 交易单号提交区（主开通路径）：渠道选择、单号粘贴输入、应付金额
 * （原价 ¥50 减邀请减免，应付 1..5000 分；应付为 0 时本区隐藏、走免费开通）、
 * 付款时间默认现在可改、提交与状态展示（提交成功即自动开通；
 * pending 仅异常兜底显示处理中可刷新；已拒绝带原因可重新提交）。
 * 诚实文案：自动开通 + 虚假单号查实封禁，不声称向渠道核实真伪。
 */
@Composable
private fun ClaimSubmitSection(state: PaywallUiState, actions: PaywallActions) {
    val claimState = state.claimState
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.5.dp,
                color = AppColors.accent.copy(alpha = 0.55f),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(20.dp),
    ) {
        Text(
            text = L10n.t("已付款？提交交易单号开通"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.config.claimAutoUnlockNoticeText,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(14.dp))

        // 状态区：处理中兜底 / 已开通时表单让位给状态卡，避免重复提交
        when (claimState) {
            is ClaimUiState.Pending, is ClaimUiState.Checking -> {
                val pending = claimState as? ClaimUiState.Pending
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = interopAccentContent(),
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (claimState is ClaimUiState.Checking) {
                                L10n.t("正在查询开通状态…")
                            } else {
                                L10n.t("已提交，处理中")
                            },
                            style = MaterialTheme.typography.subtitle2.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        if (pending != null) {
                            Text(
                                text = L10n.tp(L10n.t("受理编号 "), (pending.claimId), L10n.t(" · 单号 "), (pending.tradeNoMasked)) +
                                    (pending.submittedAtText?.let { L10n.tp(" · ", (it), L10n.t(" 提交")) } ?: ""),
                                style = MaterialTheme.typography.body2.copy(
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                                ),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = L10n.t("处理完成后会自动开通，请勿重复付款或重复提交。") +
                        L10n.t("可以先离开本页，之后打开付费墙会自动查询状态。"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
                Spacer(Modifier.height(12.dp))
                InteropSecondaryButton(
                    text = if (claimState is ClaimUiState.Checking) L10n.t("正在查询…") else L10n.t("刷新状态"),
                    onClick = actions::onRefreshClaimStatus,
                    enabled = claimState !is ClaimUiState.Checking,
                    modifier = Modifier.fillMaxWidth(),
                )
                return@Column
            }
            is ClaimUiState.Confirmed -> {
                CodeStateBanner(
                    text = L10n.t("已自动开通付费功能，截屏完整显示。对方首次申请弹窗点「同意」一次开通全部 12 项功能和保存，之后直接进入、不再逐项弹应用同意窗；逐项关闭或撤销后该项需重新授权，截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。虚假单号查实将封禁权益。"),
                    isError = false,
                )
                return@Column
            }
            is ClaimUiState.Rejected -> {
                CodeStateBanner(
                    text = L10n.tp(L10n.t("提交未通过："), (claimState.reason), L10n.t("。请核对单号、金额与付款时间，改对后可重新提交；确已付款请联系作者。")),
                    isError = true,
                )
                Spacer(Modifier.height(14.dp))
            }
            is ClaimUiState.Failed -> {
                CodeStateBanner(text = claimState.message, isError = true)
                Spacer(Modifier.height(14.dp))
            }
            is ClaimUiState.Submitting, is ClaimUiState.Idle -> Unit
        }

        // 渠道选择：微信 / 支付宝（与收款码切换独立，按实际付款渠道选）
        Text(
            text = L10n.t("付款渠道"),
            style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PayProvider.entries.forEach { provider ->
                val selected = state.claimChannel == provider
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            if (selected) {
                                if (MaterialTheme.colors.isLight) {
                                    AppColors.accentDark
                                } else {
                                    AppColors.accent
                                }
                            } else {
                                MaterialTheme.colors.background
                            },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { actions.onClaimChannelSelected(provider) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when (provider) {
                            PayProvider.WECHAT -> L10n.t("微信")
                            PayProvider.ALIPAY -> L10n.t("支付宝")
                        },
                        style = MaterialTheme.typography.button.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (selected) {
                                Color.White
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
                            },
                        ),
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // 应付金额展示（不可改：原价 ¥50 减邀请减免，与服务器应付分一致，
        // 提交时 amountFen 传应付分，服务器按自身邀请记录复核）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("应付金额"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
                if (state.inviteDiscount.hasDiscount) {
                    Text(
                        text = L10n.tp(L10n.t("原价 "), (state.inviteDiscount.baseText), " · ") +
                            L10n.tp(L10n.t("邀请减免 -"), (state.inviteDiscount.discountText)),
                        style = MaterialTheme.typography.body2.copy(
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                    )
                }
            }
            Text(
                text = state.inviteDiscount.payableText,
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                    color = interopAccentContent(),
                ),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.tp(L10n.t("请确认这笔付款的金额为应付 "), (state.inviteDiscount.payableText), "；") +
                L10n.t("金额对不上时提交不会开通，请勿重复付款，联系作者 JL39023 核对。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(14.dp))

        OutlinedTextField(
            value = state.claimTradeNoInput,
            onValueChange = actions::onClaimTradeNoChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            enabled = claimState !is ClaimUiState.Submitting,
            singleLine = true,
            label = { Text(L10n.t("交易单号")) },
            placeholder = { Text(L10n.t("粘贴账单里的交易单号")) },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                autoCorrect = false,
            ),
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                focusedBorderColor = interopAccentContent(),
                focusedLabelColor = interopAccentContent(),
                cursorColor = interopAccentContent(),
            ),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when (state.claimChannel) {
                PayProvider.WECHAT ->
                    L10n.t("单号位置：微信「我 → 服务 → 钱包 → 账单」点开这笔付款，复制「交易单号」整串粘贴到这里。")
                PayProvider.ALIPAY ->
                    L10n.t("单号位置：支付宝「我的 → 账单」点开这笔付款，复制订单号 / 交易号整串粘贴到这里。")
            },
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(14.dp))

        // 付款时间：默认现在，可改（先选日期再选时间）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("付款时间"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
                Text(
                    text = state.claimPaidAtMs?.let { formatClaimPaidAt(it) } ?: L10n.t("现在"),
                    style = MaterialTheme.typography.subtitle2.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppColors.accent.copy(alpha = 0.16f))
                    .clickable(enabled = claimState !is ClaimUiState.Submitting) {
                        showPaidAtPicker(
                            context = context,
                            initialMs = state.claimPaidAtMs ?: System.currentTimeMillis(),
                            onPicked = actions::onClaimPaidAtChange,
                        )
                    }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("修改"),
                    style = MaterialTheme.typography.button.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = interopAccentContent(),
                    ),
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        if (claimState is ClaimUiState.Submitting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = interopAccentContent(),
                    strokeWidth = 2.5.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = L10n.t("正在提交…"),
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        InteropPrimaryButton(
            text = if (claimState is ClaimUiState.Submitting) {
                L10n.t("正在提交…")
            } else if (claimState is ClaimUiState.Rejected) {
                L10n.t("重新提交")
            } else {
                L10n.t("提交交易单号")
            },
            onClick = actions::onSubmitClaim,
            enabled = state.canSubmitClaim,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!state.inviteDiscount.isReady) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (state.inviteDiscount.isLoading) {
                    L10n.t("正在刷新邀请减免，确认最新应付后才能提交交易单号。")
                } else {
                    L10n.t("邀请减免加载失败，应付金额未确认，暂不能提交交易单号；") +
                        L10n.t("请点上方「刷新邀请减免」重试，勿按猜测金额付款。")
                },
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        }
        if (state.claimTradeNoInput.isNotEmpty() &&
            normalizeTradeNoInput(state.claimTradeNoInput).length < TRADE_NO_MIN_LENGTH
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("交易单号还没粘贴完整，请复制账单里的整串单号再粘贴。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        }
    }
}

/** 付款时间展示格式，如「2026-12-14 10:30」。 */
private fun formatClaimPaidAt(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(epochMs))

/** 付款时间选择：先日期后时间，选定回调 epoch 毫秒；取消任一步不改原值。 */
private fun showPaidAtPicker(
    context: Context,
    initialMs: Long,
    onPicked: (Long) -> Unit,
) {
    val calendar = Calendar.getInstance().apply { timeInMillis = initialMs }
    DatePickerDialog(
        context,
        { _, year, month, day ->
            TimePickerDialog(
                context,
                { _, hour, minute ->
                    val picked = Calendar.getInstance().apply {
                        set(year, month, day, hour, minute, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    onPicked(picked.timeInMillis)
                },
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                true,
            ).show()
        },
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH),
        calendar.get(Calendar.DAY_OF_MONTH),
    ).show()
}

/**
 * 免费开通区：应付为 0（邀满 25 人减 ¥50）时展示，替代收款码与
 * 单号提交区。点击经 [PaywallActions.onFreeActivate] 调服务器
 * POST /invite/free-activate，成功只认服务器签发并验签保存的权益。
 */
@Composable
private fun FreeActivateSection(state: PaywallUiState, actions: PaywallActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Text(
            text = L10n.t("已邀满 25 人，免费开通"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.tp(L10n.t("邀请减免已减满 "), (PAYWALL_PRICE_TEXT), L10n.t("，应付 ¥0，不用付款、")) +
                L10n.t("不用提交交易单号。点下方按钮即可开通，长期有效。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(14.dp))
        when (val freeState = state.freeActivateState) {
            is FreeActivateUiState.Failed -> {
                InteropErrorBanner(text = freeState.message)
                Spacer(Modifier.height(12.dp))
            }
            is FreeActivateUiState.Success -> {
                Text(
                    text = L10n.t("已免费开通，正在刷新解锁状态…"),
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = interopAccentContent(),
                    ),
                )
                Spacer(Modifier.height(12.dp))
            }
            else -> Unit
        }
        InteropPrimaryButton(
            text = when (state.freeActivateState) {
                is FreeActivateUiState.Activating -> L10n.t("正在免费开通…")
                is FreeActivateUiState.Success -> L10n.t("已免费开通")
                else -> L10n.t("免费开通")
            },
            onClick = actions::onFreeActivate,
            enabled = state.canFreeActivate,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 价格明细：原价 - 邀请减免 = 应付（真实减免，不做划线原价营销）。
 * 应付随邀请人数自动减免（邀请一人减 ¥2），邀满 25 人减 ¥50、应付 ¥0
 * 免费开通；无减免时减免行显示 ¥0，公式同样成立。
 */
@Composable
private fun InvitePriceBreakdown(
    discount: InviteDiscountUiState,
    actions: PaywallActions,
) {
    var detailsExpanded by remember(discount.details.size) {
        mutableStateOf(discount.details.size in 1..5)
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = L10n.tp(L10n.t("原价 "), (discount.baseText), L10n.t(" - 邀请减免 "), (discount.discountText)) +
                L10n.tp(L10n.t(" = 应付 "), (discount.payableText)) +
                if (discount.isFreeActivate) {
                    L10n.t("（已邀满 25 人，免费开通）")
                } else {
                    L10n.tp(L10n.t("（已邀 "), (discount.progressCount), L10n.t("/25 人，")) +
                        L10n.tp(L10n.t("还差 "), (discount.invitesToFree), L10n.t(" 人免费）"))
                },
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
                color = interopAccentContent(),
            ),
        )
        Spacer(Modifier.height(6.dp))
        InvitePriceRow(label = L10n.t("原价"), value = discount.baseText)
        InvitePriceRow(
            label = L10n.t("已邀达标好友（每人减 ¥2）"),
            value = L10n.tp((discount.invitedCount), L10n.t(" 人")),
        )
        if (discount.pendingCount > 0) {
            InvitePriceRow(
                label = L10n.t("已注册待完成配对（达标后每人再减 ¥2）"),
                value = L10n.tp((discount.pendingCount), L10n.t(" 人")),
            )
        }
        if (discount.disqualifiedCount > 0) {
            InvitePriceRow(
                label = L10n.t("不计入减免"),
                value = L10n.tp((discount.disqualifiedCount), L10n.t(" 人")),
            )
        }
        InvitePriceRow(label = L10n.t("已减金额"), value = "-${discount.discountText}")
        InvitePriceRow(label = L10n.t("应付金额"), value = discount.payableText, bold = true)
        InvitePriceRow(
            label = L10n.t("还差几人免费开通"),
            value = if (discount.isFreeActivate) {
                L10n.t("已可免费开通")
            } else {
                L10n.tp(L10n.t("还差 "), (discount.invitesToFree), L10n.t(" 人"))
            },
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (discount.details.isEmpty()) {
                    L10n.t("邀请明细：暂无好友通过你的邀请码注册")
                } else {
                    L10n.tp(L10n.t("邀请明细（脱敏，共 "), (discount.totalInvitedCount), L10n.t(" 人）"))
                },
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                ),
                modifier = Modifier.weight(1f),
            )
            if (discount.details.isNotEmpty()) {
                Text(
                    text = if (detailsExpanded) L10n.t("收起") else L10n.t("查看"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = interopAccentContent(),
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { detailsExpanded = !detailsExpanded }
                        .padding(horizontal = 8.dp),
                )
            }
            Text(
                text = if (discount.isLoading) L10n.t("刷新中…") else L10n.t("刷新邀请减免"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = interopAccentContent(),
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !discount.isLoading) {
                        actions.onRefreshInviteDiscount()
                    }
                    .padding(horizontal = 8.dp),
            )
        }
        if (detailsExpanded) {
            discount.details.forEach { detail ->
                InviteDetailRow(detail = detail)
            }
            if (discount.totalInvitedCount > discount.details.size) {
                Text(
                    text = L10n.tp(L10n.t("明细只显示最近 "), (discount.details.size), L10n.t(" 条，")) +
                        L10n.tp(L10n.t("共 "), (discount.totalInvitedCount), L10n.t(" 人，人数与减免以服务器统计为准。")),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Text(
            text = L10n.t("好友填你的邀请码注册并完成配对后计入达标，每增加一位应付同步减少 ¥2；") +
                L10n.t("提交交易单号前会再刷新一次，付款金额须等于最新应付才能开通。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
    }
}

/** 一条脱敏邀请明细：脱敏标签 + 状态 + 注册/达标日期，不含对方账号信息。 */
@Composable
private fun InviteDetailRow(detail: InviteDetailUiItem) {
    val dateMs = detail.qualifiedAtMs ?: detail.boundAtMs
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = detail.maskedLabel,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            if (dateMs != null) {
                Text(
                    text = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(dateMs)),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Text(
            text = detail.statusText,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = interopAccentContent(),
            ),
        )
    }
}

@Composable
private fun InvitePriceRow(label: String, value: String, bold: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.Bold,
                color = if (bold) {
                    interopAccentContent()
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.82f)
                },
            ),
        )
    }
}

@Preview(name = L10n.t("付费墙 · 邀请减免"), showBackground = true, heightDp = 1500)
@Composable
private fun PaywallPreviewInviteDiscount() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    inviteDiscount = InviteDiscountUiState(
                        invitedCount = 5,
                        totalInvitedCount = 6,
                        pendingCount = 1,
                        details = listOf(
                            InviteDetailUiItem(
                                maskedLabel = L10n.t("好友 A1B2"),
                                status = "bound",
                                boundAtMs = 1765670400000L,
                            ),
                            InviteDetailUiItem(
                                maskedLabel = L10n.t("好友 C3D4"),
                                status = "qualified",
                                boundAtMs = 1765584000000L,
                                qualifiedAtMs = 1765670400000L,
                                rewardFen = 200L,
                            ),
                        ),
                        availableDiscountFen = 1000L,
                        payableFen = 4000L,
                    ),
                    config = PaywallConfig(inviteEntryEnabled = true),
                ),
                actions = previewActions,
            )
        }
    }
}

@Preview(name = L10n.t("付费墙 · 邀满25人免费开通"), showBackground = true, heightDp = 1500)
@Composable
private fun PaywallPreviewFreeActivate() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    inviteDiscount = InviteDiscountUiState(
                        invitedCount = 25,
                        availableDiscountFen = 5000L,
                        payableFen = 0L,
                    ),
                    config = PaywallConfig(inviteEntryEnabled = true),
                ),
                actions = previewActions,
            )
        }
    }
}

/** 防诈骗提醒（铁律展示）：只认软件内收款码与联系方式，激活码勿泄露。 */
@Composable
private fun AntiFraudCard() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AppColors.highlightGold.copy(alpha = 0.16f))
            .padding(14.dp),
    ) {
        Icon(
            painter = CoreAppIcons.Warning.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = app.paralino.android.interop.ui.interopGoldContent(),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = L10n.t("防诈骗提醒：只认本软件内展示的收款码和联系方式，") +
                L10n.t("不要向软件外自称作者的人付款；交易单号与激活码相当于钥匙，不要发给任何人，") +
                L10n.t("作者不会向你索要验证码。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
            ),
        )
    }
}

@Preview(name = L10n.t("付费墙 · 单号处理中兜底"), showBackground = true, heightDp = 1400)
@Composable
private fun PaywallPreviewClaimProcessing() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    claimState = ClaimUiState.Pending(
                        claimId = "clm_preview",
                        tradeNoMasked = "…123456",
                        submittedAtText = "2026-12-14 10:35",
                    ),
                ),
                actions = previewActions,
            )
        }
    }
}

@Preview(name = L10n.t("付费墙 · 单号已拒绝深色"), showBackground = true, heightDp = 1400,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PaywallPreviewClaimRejectedDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    claimChannel = PayProvider.ALIPAY,
                    claimTradeNoInput = "202612142200123456",
                    claimState = ClaimUiState.Rejected(reason = L10n.t("账单里查不到这笔 ¥50 付款")),
                ),
                actions = previewActions,
            )
        }
    }
}
