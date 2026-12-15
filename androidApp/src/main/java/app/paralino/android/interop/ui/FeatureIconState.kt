package app.paralino.android.interop.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.paralino.core.ui.theme.AppColors

/**
 * 功能图标深色毛玻璃（仿锁屏手电筒/相机按钮）：深暖灰半透明
 * 磨砂圆底 + 细白描边 + 白色图标 + 顶部高光，透出其下背景。
 * 状态仍一眼可分：
 * - [NORMAL] 未授权、未使用：最透的深磨砂，白图标略透；
 * - [AUTHORIZED] 已授权但未使用：深一档带玫红调，白图标；
 * - [ACTIVE] 正在查看/共享中：深玫红磨砂呼吸 + 纯白图标 +
 *   右上角角标点，调用处再配一行小字（正在查看谁 /
 *   正在向谁共享），一眼认出在用哪项。
 *
 * 功能宫格（HomeFeatureGrid）与互通面板（InteropPanelScreen）共用本组件，
 * 状态口径统一；点图标仍走原有发起/进入查看/停止流程，本组件只管样子。
 * 状态文字只进无障碍描述，界面上不再用大段文字说明权限（安全边界不变：
 * 共享中常驻通知、随时停止/撤销、审计、敏感打码都不受影响）。
 * 磨砂靠半透明渐变 + 高光模拟，不依赖系统实时背景模糊。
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
    // 使用中呼吸：深玫红磨砂透明度 0.72↔0.95 缓慢往返，不闪烁刺眼。
    val breathAlpha = if (state == FeatureIconState.ACTIVE) {
        val transition = rememberInfiniteTransition(label = "featureIconBreath")
        val alpha by transition.animateFloat(
            initialValue = 0.72f,
            targetValue = 0.95f,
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
    val glassBrush = when (state) {
        FeatureIconState.NORMAL -> Brush.linearGradient(
            colors = listOf(
                AppColors.glassSmoked.copy(alpha = 0.48f),
                AppColors.glassSmoked.copy(alpha = 0.40f),
                AppColors.glassSmoked.copy(alpha = 0.34f),
            ),
        )
        FeatureIconState.AUTHORIZED -> Brush.linearGradient(
            colors = listOf(
                Color(0xFF5A3540).copy(alpha = 0.62f),
                Color(0xFF4A2C36).copy(alpha = 0.54f),
                AppColors.glassSmoked.copy(alpha = 0.46f),
            ),
        )
        FeatureIconState.ACTIVE -> Brush.linearGradient(
            colors = listOf(
                AppColors.accentDark.copy(alpha = breathAlpha),
                AppColors.accentDark.copy(alpha = breathAlpha * 0.88f),
                Color(0xFF7A0E2E).copy(alpha = breathAlpha * 0.92f),
            ),
        )
    }
    val tint = when (state) {
        FeatureIconState.NORMAL -> Color.White.copy(alpha = 0.88f)
        FeatureIconState.AUTHORIZED -> Color.White.copy(alpha = 0.96f)
        FeatureIconState.ACTIVE -> Color.White
    }
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .shadow(
                    elevation = 4.dp,
                    shape = CircleShape,
                    spotColor = Color.Black.copy(alpha = 0.35f),
                )
                .clip(CircleShape)
                .background(brush = glassBrush)
                .border(
                    width = 1.dp,
                    color = Color.White.copy(
                        alpha = if (state == FeatureIconState.ACTIVE) 0.75f else 0.60f,
                    ),
                    shape = CircleShape,
                )
                .semantics {
                    contentDescription =
                        (if (featureTitle.isBlank()) "" else "$featureTitle，") + state.label
                },
            contentAlignment = Alignment.Center,
        ) {
            // 顶部高光渐隐，模拟玻璃反光厚度（锁屏按钮同款）。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.30f),
                                Color.White.copy(alpha = 0.08f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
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
