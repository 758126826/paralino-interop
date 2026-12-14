package app.paralino.android.interop.ui.billing

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme
import app.paralino.android.interop.ui.InteropErrorBanner
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.iconPainter
import app.paralino.android.interop.ui.interopAccentContent

/**
* 付费墙页（第六阶段 C 组）：摄像头 / 屏幕四项功能 ¥50 一次性解锁。
*
* 无状态 Composable：状态经 [PaywallUiState] 下发，动作经 [PaywallActions]
* 上报；下单、拉起微信 / 支付宝、服务端回调确认、权益开通均由 billing
* 核心组完成（契约见 PaywallUiModels.kt）。
*
* 文案铁律：
* - 明示付费解锁的是功能使用权，不等于对方同意查看；对方授权与敏感内容
* 屏蔽规则不变（见 [ConsentHonestyCard]，不可删改弱化）；
* - 价格 ¥50 一次性、默认永久有效，不做倒计时 / 原价划线等虚假紧迫营销；
* - 退款文案为占位，须 Young 确认后替换（见 [REFUND_POLICY_PLACEHOLDER]）。
*
* 注意：与原作者设置页 `ui/settings/billing/PaywallScreen.kt` 同名不同包，
* 本文件包名为 `interop.ui.billing`，引用时注意区分。
*/

/**
* 退款政策文案占位。⚠️ 须 Young 确认退款规则后替换为正式文案，
* 确认前不得对外发布本页（建议见 interop/BILLING.md 退款一节）。
*/
internal const val REFUND_POLICY_PLACEHOLDER: String =
"退款说明：如支付成功但功能未能开通，可联系我们核实后退款；" +
"已正常开通使用的，退款规则以正式发布版本为准。"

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
contentDescription = "返回",
modifier = Modifier.size(22.dp),
tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
)
}
Spacer(Modifier.width(12.dp))
Column(modifier = Modifier.weight(1f)) {
Text(
text = "摄像头与屏幕功能",
style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
maxLines = 1,
overflow = TextOverflow.Ellipsis,
)
Text(
text = "付费解锁 · 一次购买，长期使用",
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
PaywallLoadingCard(text = "正在查询解锁状态…")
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
text = PAYWALL_PRODUCT_NAME,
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
text = PAYWALL_PRICE_YUAN.toString(),
style = MaterialTheme.typography.h3.copy(
fontSize = 44.sp,
fontWeight = FontWeight.Bold,
color = interopAccentContent(),
),
)
Spacer(Modifier.width(8.dp))
Text(
text = "一次性",
style = MaterialTheme.typography.body2.copy(
fontWeight = FontWeight.SemiBold,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
modifier = Modifier.padding(bottom = 8.dp),
)
}
Spacer(Modifier.height(6.dp))
Text(
text = "一次付款，长期有效（默认永久解锁），没有自动续费。",
style = MaterialTheme.typography.body2.copy(
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
}

Spacer(Modifier.height(20.dp))

Text(
text = "解锁后可用的四项功能",
style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
)
Spacer(Modifier.height(4.dp))
Text(
text = "位置、相册、麦克风、应用情况四项仍为免费，不受影响。",
style = MaterialTheme.typography.body2.copy(
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
Spacer(Modifier.height(14.dp))

// 四项付费功能说明（名称 + 对方同意后能看到什么，与面板文案一致）
Column(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(20.dp))
.background(MaterialTheme.colors.surface)
.padding(horizontal = 16.dp, vertical = 6.dp),
) {
PAID_FEATURES.forEachIndexed { index, feature ->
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
app.paralino.android.interop.ui.InteropFeature.SCREEN_LIVE -> "实时屏幕"
app.paralino.android.interop.ui.InteropFeature.SCREEN_CAPTURE -> "截屏录制"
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
if (index < PAID_FEATURES.lastIndex) {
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
PaywallLoadingCard(text = "正在创建订单…请勿重复点击")
is PaywallOrderState.Paying ->
PaywallLoadingCard(
text = "正在打开${orderState.provider.label}…\n请在${orderState.provider.label}内完成付款，完成后回到本页。",
)
is PaywallOrderState.Verifying ->
PaywallLoadingCard(text = "正在确认支付结果…\n如已扣款请勿重复付款，确认成功后自动解锁。")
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
text = "已取消付款，没有产生扣款。需要时再购买即可。",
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
text = "如长时间无结果，可返回后点「恢复权益」查询，不会重复扣款。",
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
return
}

// 官方商户支付：开关默认关，关时完全不渲染官方支付按钮（方案一定版）
if (!state.config.officialPaymentEnabled) {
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
text = "选择支付方式",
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
text = "我已阅读并同意以下协议，知晓付费解锁的是功能使用权，查看内容仍须对方同意：",
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
lineHeight = 18.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
),
modifier = Modifier.padding(top = 4.dp),
)
Row {
AgreementLink(text = "《用户协议》", onClick = actions::onOpenTerms)
AgreementLink(text = "《隐私政策》", onClick = actions::onOpenPrivacy)
}
}
}

Spacer(Modifier.height(10.dp))

InteropPrimaryButton(
text = "用${state.selectedProvider.label}支付 $PAYWALL_PRICE_TEXT",
onClick = { actions.onPay(state.selectedProvider)},
enabled = state.canPay,
modifier = Modifier.fillMaxWidth(),
)
if (!state.agreementChecked) {
Spacer(Modifier.height(8.dp))
Text(
text = "请先勾选同意用户协议与隐私政策，再进行支付。",
style = MaterialTheme.typography.body2.copy(
fontSize = 12.5.sp,
color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
),
)
}

Spacer(Modifier.height(18.dp))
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
                text = "已解锁",
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            PaidUnlockedBadge()
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "前置摄像头、后置摄像头、实时屏幕、截屏录制四项功能已可使用，" +
                "一次购买长期有效，没有自动续费。",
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
            text = "开始使用",
            onClick = actions::onStartUsing,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        InteropSecondaryButton(
            text = "刷新权益状态",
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
            text = "支付成功，已解锁",
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "四项功能现在可以使用。每次查看仍须对方在弹窗中同意。",
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
        Spacer(Modifier.height(16.dp))
        OrderInfoCard(order = order)
        Spacer(Modifier.height(18.dp))
        InteropPrimaryButton(
            text = "开始使用",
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
        OrderInfoRow(label = "商品", value = order.productName)
        OrderInfoRow(label = "实付金额", value = order.amountText)
        OrderInfoRow(label = "支付方式", value = order.provider.label)
        if (order.paidAtText != null) {
            OrderInfoRow(label = "支付时间", value = order.paidAtText)
        }
        OrderInfoRow(label = "订单号", value = order.orderId)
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
            text = "请注意：付费解锁的是你使用这四项功能的权利，不等于对方同意被查看。" +
                "每次查看摄像头或屏幕，仍须对方在弹窗中点「同意」才会开始；" +
                "对方可随时停止，验证码等敏感内容屏蔽规则不变。",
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
                    PayProvider.WECHAT -> "跳转微信完成付款"
                    PayProvider.ALIPAY -> "跳转支付宝完成付款"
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
                    contentDescription = "已选择",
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
            text = "已经买过？",
            style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "同一台手机重新输入同一个激活码不会重复消耗。换手机或重装后未解锁时，点这里恢复权益；恢复不了请联系作者核对付款记录，不会再次收费。",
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
            text = if (state.isRestoring) "正在查询…" else "恢复权益",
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

@Preview(name = "付费墙 · 未购浅色", showBackground = true, heightDp = 1100)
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
    name = "付费墙 · 未购深色",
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

@Preview(name = "付费墙 · 支付中", showBackground = true, heightDp = 900)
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

@Preview(name = "付费墙 · 失败可重试", showBackground = true, heightDp = 1100)
@Composable
private fun PaywallPreviewFailed() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            PaywallScreen(
                state = PaywallUiState(
                    entitlement = PaywallEntitlement.NotOwned,
                    orderState = PaywallOrderState.Failed(
                        reason = "支付未完成：网络连接中断。如已扣款，点「恢复权益」即可解锁，不会重复收费。",
                    ),
                    agreementChecked = true,
                ),
                actions = previewActions,
            )
        }
    }
}

@Preview(name = "付费墙 · 已购", showBackground = true, heightDp = 800)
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
    name = "付费墙 · 成功深色",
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
            text = "已有激活码？在此兑换",
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "付款后作者会发你一串激活码，输入后点「兑换解锁」即可自动开通。",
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
            label = { Text("激活码") },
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
                        text = "正在校验激活码…",
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.Success -> {
                CodeStateBanner(
                    text = "兑换成功，已解锁四项功能。每次查看仍须对方在弹窗中同意。",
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
                    text = "这个激活码已被兑换，不能重复使用。如是你本人买的，请点下方「恢复权益」或联系作者核对。",
                    isError = true,
                )
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.RateLimited -> {
                CodeStateBanner(
                    text = "输错次数过多，请${codeState.retryAfterText}再试。激活码请直接复制粘贴，避免手输出错。",
                    isError = true,
                )
                Spacer(Modifier.height(12.dp))
            }
            is ActivationCodeState.Idle -> Unit
        }

        InteropPrimaryButton(
            text = if (codeState is ActivationCodeState.Redeeming) "正在兑换…" else "兑换解锁",
            onClick = actions::onRedeemCode,
            enabled = state.canRedeem,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.codeInput.isNotEmpty() &&
            normalizeActivationCode(state.codeInput).length < ACTIVATION_CODE_LENGTH
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "激活码还没输完整（共 $ACTIVATION_CODE_LENGTH 位），可直接粘贴整串激活码。",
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

@Preview(name = "付费墙 · 激活码兑换失败", showBackground = true, heightDp = 1200)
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
 * 购买区（方案一定版）：微信 / 支付宝个人收款码占位图（可切换）、
 * 步骤引导、联系方式一键复制、防诈骗提醒。
 *
 * 收款码图片替换点：Young 提供真实收款码图片后，把 [QrPlaceholderCard]
 * 换成 Image(painterResource(R.drawable.pay_qr_wechat / pay_qr_alipay))，
 * 图片放 androidApp/src/main/res/drawable-nodpi/；或由配置下发图片 URL
 * 后用既有图片加载方式展示。替换前占位卡明示「待替换」，不可扫码付款，
 * 不得把占位图当真实收款码发布。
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
            text = "还没有激活码？扫码付款购买",
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(12.dp))

        // 步骤引导：1 扫码付款 2 联系作者发付款截图 3 输入激活码解锁
        PurchaseStepRow(step = "1", text = "扫下方收款码，付款 $PAYWALL_PRICE_TEXT。")
        PurchaseStepRow(step = "2", text = "联系作者，把付款截图发给作者领取激活码。")
        PurchaseStepRow(step = "3", text = "回到上方输入激活码，点「兑换解锁」自动开通。")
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
                            PayProvider.WECHAT -> "微信收款码"
                            PayProvider.ALIPAY -> "支付宝收款码"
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

        QrPlaceholderCard(provider = state.selectedProvider)
        Spacer(Modifier.height(14.dp))

        Text(
            text = "扫码付款 $PAYWALL_PRICE_TEXT 后，联系作者领取激活码",
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
                color = interopAccentContent(),
            ),
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "一次性解锁四项功能，长期有效，没有自动续费。付款前请核对金额为 $PAYWALL_PRICE_TEXT。",
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )

        Spacer(Modifier.height(18.dp))

        // 联系方式占位：微信号 / QQ 待 Young 提供，配置后展示一键复制
        Text(
            text = "付款后联系作者",
            style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(8.dp))
        val contacts = listOfNotNull(
            state.config.wechatId?.let { ContactKind.WECHAT_ID to it },
            state.config.qqNumber?.let { ContactKind.QQ to it },
        )
        if (contacts.isEmpty()) {
            Text(
                text = "作者联系方式待公布（微信号 / QQ）。公布前请勿向任何自称作者的人付款。",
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
                        Text(
                            text = value,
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
                                text = "复制",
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

        // 闲鱼 / 爱发电入口（占位配置，未配置不展示，不放死链接）
        val configuredLinks = PurchaseLink.entries.filter { state.config.urlOf(it) != null }
        if (configuredLinks.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            configuredLinks.forEach { link ->
                InteropSecondaryButton(
                    text = "也可以去${link.label}购买（$PAYWALL_PRICE_TEXT）",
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
 * 收款码占位卡：Compose 绘制的二维码样式占位（不可扫），
 * 明示「待替换」。Young 提供图片后按 [PurchaseQrSection] 注释替换。
 */
@Composable
private fun QrPlaceholderCard(provider: PayProvider) {
    val label = when (provider) {
        PayProvider.WECHAT -> "微信收款码（待替换）"
        PayProvider.ALIPAY -> "支付宝收款码（待替换）"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(
                width = 1.dp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.14f),
                shape = RoundedCornerShape(16.dp),
            )
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 占位二维码图案：固定伪随机方块，仅示意位置，不可扫码
        Canvas(modifier = Modifier.size(200.dp)) {
            val cells = 21
            val cell = size.width / cells
            val ink = Color(0xFF263238)
            for (x in 0 until cells) {
                for (y in 0 until cells) {
                    val inCorner = (x < 7 && y < 7) || (x >= cells - 7 && y < 7) ||
                        (x < 7 && y >= cells - 7)
                    val filled = if (inCorner) {
                        val cx = if (x < 7) x else x - (cells - 7)
                        val cy = if (y < 7) y else y - (cells - 7)
                        cx == 0 || cx == 6 || cy == 0 || cy == 6 ||
                            (cx in 2..4 && cy in 2..4)
                    } else {
                        (x * 31 + y * 17 + x * y) % 3 == 0
                    }
                    if (filled) {
                        drawRect(
                            color = ink,
                            topLeft = Offset(x * cell, y * cell),
                            size = Size(cell, cell),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.subtitle2.copy(
                fontWeight = FontWeight.Bold,
                color = Color(0xFF263238),
            ),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "金额 $PAYWALL_PRICE_TEXT · 占位图不可扫，正式版替换为作者收款码",
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = Color(0xFF607D8B),
            ),
        )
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
            text = "防诈骗提醒：只认本软件内展示的收款码和联系方式，" +
                "不要向软件外自称作者的人付款；激活码相当于钥匙，不要发给任何人，" +
                "作者不会向你索要激活码或验证码。",
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
            ),
        )
    }
}
