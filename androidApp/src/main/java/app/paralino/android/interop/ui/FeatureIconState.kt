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
 * 功能图标深浅状态（仿手机快捷开关，圆形图标）：未使用一律浅色，
 * 只有真正在使用才深色——授权后不再全排深红，看不出谁在用。
 * - [NORMAL] 未授权、未使用：浅灰粉底、灰色图标；
 * - [AUTHORIZED] 已授权但未使用（对方已同意全部功能，或本项在
 *   常设授权内）：浅粉底（roseLight）、深玫红图标，只比未授权
 *   多一层粉，不抢眼；
 * - [ACTIVE] 正在查看/共享中：深玫红底（accentDark）呼吸 +
 *   白图标 + 右上角角标点，调用处再配一行小字（正在查看谁 /
 *   正在向谁共享），一眼认出在用哪项。
 *
 * 功能宫格（HomeFeatureGrid）与互通面板（InteropPanelScreen）共用本组件，
 * 状态口径统一；点图标仍走原有发起/进入查看/停止流程，本组件只管样子。
 * 状态文字只进无障碍描述，界面上不再用大段文字说明权限（安全边界不变：
 * 共享中常驻通知、随时停止/撤销、审计、敏感打码都不受影响）。
 */
enum class FeatureIconState(val label: String) {
    NORMAL("未授权，未使用"),
    AUTHORIZED("已授权，未使用"),
    ACTIVE("使用中"),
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
    // 使用中呼吸：深红底透明度 0.72↔1 缓慢往返，不闪烁刺眼。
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
        // 未使用浅色：未授权浅灰粉，已授权浅粉；使用中才深红。
        FeatureIconState.NORMAL ->
            MaterialTheme.colors.onSurface.copy(alpha = 0.06f)
        FeatureIconState.AUTHORIZED -> AppColors.roseLight
        FeatureIconState.ACTIVE ->
            AppColors.accentDark.copy(alpha = breathAlpha)
    }
    val tint = when (state) {
        FeatureIconState.NORMAL ->
            MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
        FeatureIconState.AUTHORIZED -> AppColors.accentDark
        FeatureIconState.ACTIVE -> Color.White
    }
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .then(
                    if (state != FeatureIconState.ACTIVE) {
                        Modifier.border(
                            width = 1.dp,
                            color = if (state == FeatureIconState.AUTHORIZED) {
                                AppColors.accent.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.12f)
                            },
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
            // 使用中角标：白边小圆点，呼吸之外再给一个静态可辨标记。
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
