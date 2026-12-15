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
 * 功能图标深浅状态（毛玻璃圆形图标，借鉴锁屏手电筒/相机按钮）：
 * 半透明磨砂圆底 + 细白描边 + 柔和阴影 + 白色图标 + 顶部高光，
 * 白玉嫩粉基调。未使用一律浅色，只有真正在使用才深色——
 * 授权后不再全排深红，看不出谁在用。
 * - [NORMAL] 未授权、未使用：浅粉灰磨砂玻璃（半透明），
 *   白图标略透，低调不抢眼；
 * - [AUTHORIZED] 已授权但未使用（对方已同意全部功能，或本项在
 *   常设授权内）：嫩粉磨砂玻璃，比未授权多一层粉色，仍属浅色；
 * - [ACTIVE] 正在查看/共享中：深玫红磨砂玻璃呼吸 + 纯白图标 +
 *   右上角角标点，调用处再配一行小字（正在查看谁 /
 *   正在向谁共享），一眼认出在用哪项。
 *
 * 磨砂感用半透明多层渐变 + 高光模拟，不依赖系统背景模糊
 * （低版本安卓无实时模糊，这样各版本观感一致、不掉帧）。
 * 功能宫格（HomeFeatureGrid）与互通面板（InteropPanelScreen）、
 * 共享指示（SharingStatusBar）共用本组件，状态口径统一；
 * 点图标仍走原有发起/进入查看/停止流程，本组件只管样子。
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
    // 使用中呼吸：深红磨砂底透明度 0.78↔1 缓慢往返，不闪烁刺眼。
    val breathAlpha = if (state == FeatureIconState.ACTIVE) {
        val transition = rememberInfiniteTransition(label = "featureIconBreath")
        val alpha by transition.animateFloat(
            initialValue = 0.78f,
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
    // 磨砂玻璃底：半透明斜向渐变，上浅下深模拟光线穿过磨砂面。
    // 未使用浅色（未授权粉灰、已授权嫩粉），使用中才深玫红，
    // 深浅区分不靠图标颜色，图标统一白色（未使用略透）。
    val glassBrush = when (state) {
        FeatureIconState.NORMAL -> Brush.linearGradient(
            colors = listOf(
                Color(0xFFCBB4BE).copy(alpha = 0.52f),
                Color(0xFFB79AA6).copy(alpha = 0.42f),
                AppColors.accentLight.copy(alpha = 0.30f),
            ),
        )
        FeatureIconState.AUTHORIZED -> Brush.linearGradient(
            colors = listOf(
                AppColors.accentLight.copy(alpha = 0.72f),
                AppColors.accent.copy(alpha = 0.58f),
                AppColors.rose.copy(alpha = 0.50f),
            ),
        )
        FeatureIconState.ACTIVE -> Brush.linearGradient(
            colors = listOf(
                AppColors.roseStrong.copy(alpha = 0.92f * breathAlpha),
                AppColors.accentDark.copy(alpha = breathAlpha),
                Color(0xFF8E0E38).copy(alpha = breathAlpha),
            ),
        )
    }
    val tint = when (state) {
        FeatureIconState.NORMAL -> Color.White.copy(alpha = 0.88f)
        FeatureIconState.AUTHORIZED -> Color.White.copy(alpha = 0.96f)
        FeatureIconState.ACTIVE -> Color.White
    }
    // 细白描边：锁屏毛玻璃按钮的标志性一圈亮边，使用中更亮。
    val borderColor = when (state) {
        FeatureIconState.NORMAL -> Color.White.copy(alpha = 0.55f)
        FeatureIconState.AUTHORIZED -> Color.White.copy(alpha = 0.70f)
        FeatureIconState.ACTIVE -> Color.White.copy(alpha = 0.85f)
    }
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                // 柔和阴影：使用中粉色光晕更明显，未使用只一层淡淡投影。
                .shadow(
                    elevation = if (state == FeatureIconState.ACTIVE) 8.dp else 4.dp,
                    shape = CircleShape,
                    spotColor = if (state == FeatureIconState.ACTIVE) {
                        AppColors.accentDark
                    } else {
                        Color(0xFF8A6D78).copy(alpha = 0.45f)
                    },
                )
                .clip(CircleShape)
                .background(brush = glassBrush)
                .border(width = 1.dp, color = borderColor, shape = CircleShape)
                .semantics {
                    contentDescription =
                        (if (featureTitle.isBlank()) "" else "$featureTitle，") + state.label
                },
            contentAlignment = Alignment.Center,
        ) {
            // 顶部高光：左上到中部的一层白色渐隐，模拟磨砂面反光，
            // 让半透明底在白玉卡片上也有玻璃厚度感。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(
                                    alpha = if (state == FeatureIconState.ACTIVE) {
                                        0.34f
                                    } else {
                                        0.42f
                                    },
                                ),
                                Color.White.copy(alpha = 0.10f),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = Float.POSITIVE_INFINITY,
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
