package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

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
 * 功能图标与设置项目图标共用的同一套红系配色（唯一口径，
 * 两处都走 [UnifiedRedIcon]，不许各写一份颜色）：
 * - 闲置/未选中：浅粉底（roseLight #FFE0E6）+ 深玫红图标
 *   （accentDark #C9184A）+ 嫩粉细描边；
 * - 加深（功能使用中 / 设置项目已选中）：深玫红底 + 白图标。
 * 功能使用中在此基础上再加呼吸（底色透明度往返）与右上角
 * 角标，调用处配一行小字，一眼认出在用哪项；设置选中只
 * 加深、不呼吸不带角标，不与「使用中」混淆。
 */
object UnifiedRedIconColors {
    val idleBackground = AppColors.roseLight
    val idleTint = AppColors.accentDark
    val idleBorder = AppColors.accent.copy(alpha = 0.45f)
    val deepBackground = AppColors.accentDark
    val deepTint = Color.White
}

/**
 * 统一红系圆形图标：功能宫格/互通面板/共享指示（经
 * [FeatureStateIcon]）与设置项目宫格（MoreSettingsGridBox）
 * 共用本组件，底色/图标色/描边/尺寸口径完全一致，
 * 无渐变、无高光、无阴影的扁平圆底。
 *
 * @param deepened true 为加深档（深玫红底白图标），
 *   false 为闲置档（浅粉底深玫红图标）。
 * @param breathing 使用中呼吸，仅功能 ACTIVE 传 true。
 * @param showBadge 使用中角标，仅功能 ACTIVE 传 true。
 */
@Composable
fun UnifiedRedIcon(
    painter: Painter,
    deepened: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 24.dp,
    breathing: Boolean = false,
    showBadge: Boolean = false,
    /** 无障碍描述；为空不设（外层格子已带描述时用）。 */
    accessibilityDescription: String = "",
) {
    // 使用中呼吸：深红底透明度 0.72↔1 缓慢往返，不闪烁刺眼。
    val breathAlpha = if (breathing) {
        val transition = rememberInfiniteTransition(label = "unifiedRedIconBreath")
        val alpha by transition.animateFloat(
            initialValue = 0.72f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "unifiedRedIconBreathAlpha",
        )
        alpha
    } else {
        1f
    }
    val background = if (deepened) {
        UnifiedRedIconColors.deepBackground.copy(alpha = breathAlpha)
    } else {
        UnifiedRedIconColors.idleBackground
    }
    val tint = if (deepened) {
        UnifiedRedIconColors.deepTint
    } else {
        UnifiedRedIconColors.idleTint
    }
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .then(
                    if (!deepened) {
                        Modifier.border(
                            width = 1.dp,
                            color = UnifiedRedIconColors.idleBorder,
                            shape = CircleShape,
                        )
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (accessibilityDescription.isNotBlank()) {
                        Modifier.semantics {
                            contentDescription = accessibilityDescription
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                tint = tint,
            )
        }
        if (showBadge) {
            // 使用中角标：白边小圆点，呼吸之外再给一个静态可辨标记。
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 1.dp, y = (-1).dp)
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(2.dp, UnifiedRedIconColors.deepBackground, CircleShape),
            )
        }
    }
}

/**
 * 功能图标状态：颜色与设置项目图标同一套红系（见
 * [UnifiedRedIconColors]），只按「在不在使用」分深浅——
 * - [NORMAL] 未授权、未使用：闲置档（浅粉底深玫红图标）；
 * - [AUTHORIZED] 已授权但未使用：同闲置档，与未授权同色，
 *   授权与否看面板文字/流程，不靠图标颜色区分；
 * - [ACTIVE] 正在查看/共享中：加深档（深玫红底白图标）
 *   + 呼吸 + 角标，调用处再配一行小字。
 *
 * 功能宫格（HomeFeatureGrid）、互通面板（InteropPanelScreen）
 * 与共享指示（SharingStatusBar）共用；点图标仍走原有发起/
 * 进入查看/停止流程，本组件只管样子。状态文字只进无障碍
 * 描述（安全边界不变：共享中常驻通知、随时停止/撤销、
 * 审计、敏感打码都不受影响）。
 */
enum class FeatureIconState(val label: String) {
    NORMAL(L10n.t("未授权，未使用")),
    AUTHORIZED(L10n.t("已授权，未使用")),
    ACTIVE(L10n.t("使用中")),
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
    val active = state == FeatureIconState.ACTIVE
    UnifiedRedIcon(
        painter = painter,
        deepened = active,
        modifier = modifier,
        size = size,
        iconSize = iconSize,
        breathing = active,
        showBadge = active,
        accessibilityDescription =
            (if (featureTitle.isBlank()) "" else "$featureTitle，") + state.label,
    )
}
