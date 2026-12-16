package app.paralino.android.interop.ui.billing

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.ui.ContactWechatLink
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource

/**
 * 自有收费说明页（第十六阶段 A 组）：上游订阅付费墙全部入口的落点。
 *
 * 本 App 只有一个收费项：完整功能 ¥50 一次性解锁
 * （截屏不收费完整显示、邀请一人减 ¥2、邀满 25 人免费）。
 * 没有订阅、没有年费、没有群组/地点数量等 Pro 限制；
 * 实际付款走互通面板内的付费墙（ui/billing/PaywallScreen），
 * 本页只说明，不收钱、不跳任何外部订阅页面。
 * 颜色只走主题（MaterialTheme），不硬编码色值。
 */
@Composable
fun OwnChargeInfoScreen(
    onBack: () -> Unit,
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .clickable(onClick = onBack),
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
            Text(
                text = L10n.t("收费说明"),
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            )
        }

        Spacer(Modifier.height(20.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colors.surface)
                .padding(20.dp),
        ) {
            Text(
                text = L10n.t("¥50 一次性解锁"),
                style = MaterialTheme.typography.h5.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.primary,
                ),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = L10n.t("只有这一项收费：麦克风、相册全部照片、摄像头/屏幕") +
                    L10n.t("自由选清晰度。付一次，长期使用，不是订阅、") +
                    L10n.t("没有年费、不会自动扣款。"),
                style = MaterialTheme.typography.body1,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = L10n.t("未付费可用：相册只显示前6张、解锁后显示全部照片，") +
                    L10n.t("摄像头/屏幕") +
                    L10n.t("流畅档、截屏完整显示；位置、群组、地点等其它功能免费。"),
                style = MaterialTheme.typography.body1,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = L10n.t("邀请减免：邀请好友注册并完成配对，每人减 ¥2，") +
                    L10n.t("邀满 25 人免费解锁。邀请码只用于减免，与设备绑定无关。"),
                style = MaterialTheme.typography.body1,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = L10n.t("开通入口：互通面板下方小卡「完整功能 ¥50」，或点带锁") +
                    L10n.t("的麦克风，按页面提示付款并提交交易单号即可自动开通。"),
                style = MaterialTheme.typography.body1,
            )
        }

        Spacer(Modifier.height(16.dp))

        // 收费/退款问题联系作者微信（可点击行，点 JL39023 才弹窗二维码，不常驻显示图片）
        ContactWechatLink()
    }
}
