package app.paralino.android.interop.ui

import android.content.res.Configuration
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.masking.MaskedStatusHint
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 共享中常驻状态条。
 *
 * 铁律落地：只要有一项共享在进行，这条就必须常驻可见（挂在主界面 / 成员页顶部），
 * 写清正在共享什么、和谁、已持续多久，并带红色一键停止。不许做成可滑走、
 * 可隐藏、或只在通知栏里才看得到。多个共享时用 [SharingStatusBarStack] 逐条列出，
 * 每条单独停止，互不影响。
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
 * 单条共享状态条（紧凑小字版）。accentDark 渐变底 + 白字，深浅色下都醒目；
 * 主文案单行小字（12.5sp），时长 / 同步可见 / 屏蔽提示为 11sp 小字行，
 * 不抢画面；停止按钮红色胶囊保持 ≥48dp 可点区域，是整条里最醒目的元素。
 *
 * @param maskedHint 屏蔽生效中：小字行追加「敏感内容已屏蔽」，
 *   被看端主人由此知道对方看到的是打码画面。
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
    /** 点击状态条主体（如跳到查看页），可空；停止按钮点击不会触发它。 */
    onClick: (() -> Unit)? = null,
) {
    val pulse = rememberInfiniteTransition(label = "sharingPulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "sharingDotAlpha",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 8.dp, shape = RoundedCornerShape(16.dp), spotColor = AppColors.accentDark)
            .clip(RoundedCornerShape(16.dp))
            .background(
                brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                    listOf(AppColors.accentDark, AppColors.accent),
                ),
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 呼吸圆点：表示正在进行，不可关
        Box(
            modifier = Modifier
                .size(8.dp)
                .alpha(dotAlpha)
                .clip(CircleShape)
                .background(Color.White),
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color.White.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = feature.iconPainter(),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = Color.White,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isOutgoing) {
                    "正在向${memberName}共享${feature.title}"
                } else {
                    "正在查看${memberName}的${feature.title}"
                },
                style = MaterialTheme.typography.caption.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = CoreAppIcons.AccessTime.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                    tint = Color.White.copy(alpha = 0.85f),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = formatInteropDuration(elapsedSeconds),
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.92f),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "对方同步可见",
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (maskedHint) {
                Spacer(Modifier.height(1.dp))
                MaskedStatusHint(contentColor = Color.White.copy(alpha = 0.92f))
            }
        }
        Spacer(Modifier.width(8.dp))
        // 一键停止：红色胶囊，整条最醒目；小字化不牺牲可点区域（≥48dp）
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(AppColors.redMain)
                .semantics { contentDescription = "停止共享" }
                .clickable(onClick = onStop)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = CoreAppIcons.StopCircle.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = Color.White,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "停止",
                style = MaterialTheme.typography.button.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                ),
                maxLines = 1,
            )
        }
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
    Column(modifier = modifier.fillMaxWidth()) {
        items.forEachIndexed { index, item ->
            if (index > 0) Spacer(Modifier.height(8.dp))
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

@Preview(name = "共享状态条 · 浅色", showBackground = true)
@Composable
private fun SharingStatusBarPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(modifier = Modifier.padding(20.dp)) {
                SharingStatusBarStack(
                    items = listOf(
                        ActiveSharingItem(InteropFeature.SCREEN_LIVE, "妈妈", isOutgoing = true, elapsedSeconds = 754, maskedHint = true),
                        ActiveSharingItem(InteropFeature.LOCATION, "妈妈", isOutgoing = true, elapsedSeconds = 3725),
                    ),
                    onStop = {},
                )
            }
        }
    }
}

@Preview(
    name = "共享状态条 · 深色",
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
                    memberName = "小明",
                    isOutgoing = true,
                    elapsedSeconds = 125,
                    onStop = {},
                )
            }
        }
    }
}
