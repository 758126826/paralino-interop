package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 共享中常驻状态条。
 *
 * 铁律落地：只要有一项共享在进行，指示必须常驻可见（图标 ACTIVE 色 +
 * 图标下方小字「正在向xxx共享」+「点击关闭共享」），不做全宽横幅/大停止按钮占屏，
 * 也不许隐藏到只剩通知栏。多个共享时用 [SharingStatusBarStack] 并排，
 * 每条点按单独停止，互不影响。
 *
 * 无状态：时长由调用方每秒刷新传入（elapsedSeconds），停止经回调上报。
 */

/** 一条进行中的共享，供 [SharingStatusBarStack] 使用。 */
data class ActiveSharingItem(
    val feature: InteropFeature,
    val memberName: String,
    /** true = 我正在把内容共享给对方；false = 我正在查看对方共享的内容。 */
    val isOutgoing: Boolean,
    val elapsedSeconds: Long,
    /** 敏感内容屏蔽正在生效时为 true，状态条小字提示「敏感内容已屏蔽」。 */
    val maskedHint: Boolean = false,
)

/**
 * 状态条点击结果明示文案（阶段61）：本机共享中明示「点击
 * 关闭共享」，点击经 onStop 直接关闭对应共享；查看对方中
 * 明示「点击停止查看」，不误称关闭共享。可见小字与无障碍
 * 描述共用同一句，永不脱节。
 */
internal fun sharingStatusBarActionText(isOutgoing: Boolean): String =
    if (isOutgoing) L10n.t("点击关闭共享") else L10n.t("点击停止查看")

/**
 * 单条共享指示（紧凑版）：图标 ACTIVE 色（更亮嫩粉+呼吸+角标）+
 * 图标下方小字「正在向xxx共享」+「点击关闭共享」，不再全宽
 * 横幅、不再大停止按钮占屏。点指示本身经 onStop 直接关闭
 * 对应共享（无障碍描述同步明示），通知栏停止 action 保留；
 * 申请方退出功能会自动停止（见 InteropPanelHostScreen
 * 与 InteropSessionManager.stopOutgoingForMember），本指示只是
 * 共享期间的常驻可见提示 + 主人手动停止入口。查看对方时
 * 文案为「点击停止查看」，保留原 onStop 行为、不误停共享。
 */
@Composable
fun SharingStatusBar(
    feature: InteropFeature,
    memberName: String,
    isOutgoing: Boolean,
    elapsedSeconds: Long,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    maskedHint: Boolean = false,
    /** 保留兼容旧调用方；紧凑指示点击即停止，不再单独跳转。 */
    onClick: (() -> Unit)? = null,
) {
    val caption = if (isOutgoing) {
        L10n.tp(L10n.t("正在向"), (memberName), L10n.t("共享"))
    } else {
        L10n.tp(L10n.t("正在查看"), (memberName), L10n.t("的"), (feature.title))
    }
    val actionText = sharingStatusBarActionText(isOutgoing)
    Column(
        modifier = modifier
            .widthIn(max = 132.dp)
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(16.dp),
                spotColor = AppColors.accentDark,
            )
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.45f),
                shape = RoundedCornerShape(16.dp),
            )
            .semantics { contentDescription = "$caption，$actionText" }
            .clickable(
                onClickLabel = if (isOutgoing) L10n.t("关闭共享") else L10n.t("停止查看"),
                onClick = onStop,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FeatureStateIcon(
            painter = feature.iconPainter(),
            state = FeatureIconState.ACTIVE,
            size = 40.dp,
            iconSize = 22.dp,
            featureTitle = feature.title,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = caption,
            style = MaterialTheme.typography.caption.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                color = interopAccentContent(),
            ),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // 阶段61：明示点击结果，共享中「点击关闭共享」。
        Text(
            text = actionText,
            style = MaterialTheme.typography.caption.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = interopAccentContent(),
            ),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        Text(
            text = formatInteropDuration(elapsedSeconds) +
                if (maskedHint) L10n.t(" · 敏感内容已屏蔽") else "",
            style = MaterialTheme.typography.caption.copy(
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            ),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** 多条共享堆叠展示，每条独立停止。items 为空时不渲染任何东西。 */
@Composable
fun SharingStatusBarStack(
    items: List<ActiveSharingItem>,
    onStop: (InteropFeature) -> Unit,
    modifier: Modifier = Modifier,
    onItemClick: ((InteropFeature) -> Unit)? = null,
) {
    if (items.isEmpty()) return
    Row(modifier = modifier) {
        items.forEachIndexed { index, item ->
            if (index > 0) Spacer(Modifier.width(8.dp))
            SharingStatusBar(
                feature = item.feature,
                memberName = item.memberName,
                isOutgoing = item.isOutgoing,
                elapsedSeconds = item.elapsedSeconds,
                maskedHint = item.maskedHint,
                onStop = { onStop(item.feature) },
                onClick = onItemClick?.let { click -> { click(item.feature) } },
            )
        }
    }
}

@Preview(name = L10n.t("共享状态条 · 浅色"), showBackground = true)
@Composable
private fun SharingStatusBarPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(modifier = Modifier.padding(20.dp)) {
                SharingStatusBarStack(
                    items = listOf(
                        ActiveSharingItem(InteropFeature.SCREEN_LIVE, L10n.t("妈妈"), isOutgoing = true, elapsedSeconds = 754, maskedHint = true),
                        ActiveSharingItem(InteropFeature.LOCATION, L10n.t("妈妈"), isOutgoing = true, elapsedSeconds = 3725),
                    ),
                    onStop = {},
                )
            }
        }
    }
}

@Preview(
    name = L10n.t("共享状态条 · 深色"),
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun SharingStatusBarPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Column(modifier = Modifier.padding(20.dp)) {
                SharingStatusBar(
                    feature = InteropFeature.CAMERA_FRONT,
                    memberName = L10n.t("小明"),
                    isOutgoing = true,
                    elapsedSeconds = 125,
                    onStop = {},
                )
            }
        }
    }
}
