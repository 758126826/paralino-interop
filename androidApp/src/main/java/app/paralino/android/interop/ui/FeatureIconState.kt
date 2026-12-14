package app.paralino.android.interop.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.paralino.core.ui.theme.AppColors

/**
 * 功能图标明亮状态（仿手机快捷开关，圆形图标）：
 * - [NORMAL] 未授权/未查看：灰色底、正常色图标；
 * - [AUTHORIZED] 已授权（对方已同意全部功能，或本项在常设授权内）：
 *   明显粉红色底（accentDark 深玫红）、白图标；
 * - [ACTIVE] 正在查看/共享中：更亮的嫩粉底（accent）呼吸 + 右上角角标点，
 *   一眼区分「已授权」与「正在看」。
 *
 * 功能宫格（HomeFeatureGrid）与互通面板（InteropPanelScreen）共用本组件，
 * 状态口径统一；点图标仍走原有发起/进入查看/停止流程，本组件只管样子。
 * 状态文字只进无障碍描述，界面上不再用大段文字说明权限（安全边界不变：
 * 共享中常驻通知、随时停止/撤销、审计、敏感打码都不受影响）。
 */
enum class FeatureIconState(val label: String) {
    NORMAL("未授权"),
    AUTHORIZED("已授权"),
    ACTIVE("查看中"),
}

@Composable
fun FeatureStateIcon(
    painter: Painter,
    state: FeatureIconState,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 24.dp,
    /** 无障碍描述前缀，如功能名；为空只读状态。 */
    featureTitle: String = "",
) {
    // 查看中呼吸：底色透明度 0.72↔1 缓慢往返，不闪烁刺眼。
    val breathAlpha = if (state == FeatureIconState.ACTIVE) {
        val transition = rememberInfiniteTransition(label = "featureIconBreath")
        val alpha by transition.animateFloat(
            initialValue = 0.72f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "featureIconBreathAlpha",
        )
        alpha
    } else {
        1f
    }
    val background = when (state) {
        FeatureIconState.NORMAL ->
            MaterialTheme.colors.onSurface.copy(alpha = 0.08f)
        FeatureIconState.AUTHORIZED -> AppColors.accentDark
        FeatureIconState.ACTIVE -> AppColors.accent.copy(alpha = breathAlpha)
    }
    val tint = when (state) {
        FeatureIconState.NORMAL ->
            MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
        FeatureIconState.AUTHORIZED, FeatureIconState.ACTIVE -> Color.White
    }
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .then(
                    if (state == FeatureIconState.NORMAL) {
                        Modifier.border(
                            width = 1.dp,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.14f),
                            shape = CircleShape,
                        )
                    } else {
                        Modifier
                    },
                )
                .semantics {
                    contentDescription =
                        (if (featureTitle.isBlank()) "" else "$featureTitle，") + state.label
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                tint = tint,
            )
        }
        if (state == FeatureIconState.ACTIVE) {
            // 查看中角标：白边小圆点，呼吸之外再给一个静态可辨标记。
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 1.dp, y = (-1).dp)
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(2.dp, AppColors.accentDark, CircleShape),
            )
        }
    }
}
