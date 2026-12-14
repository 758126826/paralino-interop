package app.paralino.android.interop.ui.billing

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent

/**
 * 付费锁标识组件（第六阶段 C 组）。
 *
 * 用法：互通面板付费入口卡片（前置 / 后置摄像头、实时屏幕）
 * 右上角放 [PaidLockBadge]；未购点击整卡跳付费墙（接法见
 * UI_INTEGRATION.md 第 9 节）。已购后不显示锁标识，卡片恢复常态；
 * 如需在设置页等处明示已解锁，用 [PaidUnlockedBadge]。
 *
 * 文案诚实：角标只写价格，不写「限时」「特价」等虚假紧迫营销。
 */

/**
 * 未购锁角标：小锁图标 + 「¥50」胶囊。放在卡片右上角，
 * 替代原卡片的 ChevronRight 箭头，避免「能直接进入」的误导。
 * 本组件不可单独点击，点击区域是整张卡片（≥48dp 由卡片保证）。
 */
@Composable
fun PaidLockBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .semantics { contentDescription = "付费功能，$PAYWALL_PRICE_TEXT 一次性解锁" }
            .clip(RoundedCornerShape(percent = 50))
            .background(AppColors.highlightGold.copy(alpha = 0.20f))
            .border(
                width = 1.dp,
                color = AppColors.highlightGold.copy(alpha = 0.55f),
                shape = RoundedCornerShape(percent = 50),
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = CoreAppIcons.Lock.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = interopGoldContent(),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = PAYWALL_PRICE_TEXT,
            style = MaterialTheme.typography.caption.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = interopGoldContent(),
            ),
            maxLines = 1,
        )
    }
}

/** 免费半屏角标：截屏未付费不锁定，标注「免费半屏」（右半显示、左半马赛克）。 */
@Composable
fun FreeHalfCaptureBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .semantics { contentDescription = "免费半屏截屏，付费解锁完整截屏" }
            .clip(RoundedCornerShape(percent = 50))
            .background(AppColors.accent.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "免费半屏",
            style = MaterialTheme.typography.caption.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = interopAccentContent(),
            ),
            maxLines = 1,
        )
    }
}

/**
 * 已购标识：对勾 + 「已解锁」胶囊。用于付费墙已购状态、设置页入口等
 * 需要明示权益生效的位置；面板卡片已购后不强制展示（保持原样）。
 */
@Composable
fun PaidUnlockedBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .semantics { contentDescription = "已解锁，可正常使用" }
            .clip(RoundedCornerShape(percent = 50))
            .background(AppColors.accent.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = CoreAppIcons.CheckCircle.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = interopAccentContent(),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "已解锁",
            style = MaterialTheme.typography.caption.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = interopAccentContent(),
            ),
            maxLines = 1,
        )
    }
}

/** 圆形小锁（无价格），供入口行等窄位置使用；价格须在同屏文案中明示。 */
@Composable
fun PaidLockIcon(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .semantics { contentDescription = "付费功能" }
            .size(26.dp)
            .clip(CircleShape)
            .background(AppColors.highlightGold.copy(alpha = 0.20f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = CoreAppIcons.Lock.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = interopGoldContent(),
        )
    }
}

@Preview(name = "付费锁标识 · 浅色", showBackground = true)
@Composable
private fun PaidLockBadgePreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PaidLockBadge()
                Spacer(Modifier.width(12.dp))
                PaidUnlockedBadge()
                Spacer(Modifier.width(12.dp))
                PaidLockIcon()
            }
        }
    }
}

@Preview(
    name = "付费锁标识 · 深色",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PaidLockBadgePreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PaidLockBadge()
                Spacer(Modifier.width(12.dp))
                PaidUnlockedBadge()
                Spacer(Modifier.width(12.dp))
                PaidLockIcon()
            }
        }
    }
}
