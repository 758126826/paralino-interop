package app.paralino.core.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * 透明毛玻璃卡片（任务3定版）：所有项目框/卡片统一此效果——
 * 半透明磨砂渐变底 + 细白（深色主题嫩粉）描边 + 柔和阴影，
 * 透出根部背景层（默认白玉嫩粉渐变，或设置里选的相册背景图）。
 *
 * 主题 surface 已是玻璃色（见 Theme.kt），凡用
 * MaterialTheme.colors.surface 作底的卡片自动毛玻璃；
 * 本修饰器给显式写卡片底的调用点用，渐变上浅下深多一层磨砂厚度感。
 * 磨砂靠半透明多层渐变模拟，不依赖系统实时背景模糊
 * （低版本安卓无此能力，各版本观感一致、不掉帧）。
 * 例外：收款码卡必须纯白不透明保扫码识别，不用本修饰器。
 */
@Composable
fun Modifier.glassCard(shape: Shape = RoundedCornerShape(16.dp)): Modifier {
    val isLight = MaterialTheme.colors.isLight
    val brush = if (isLight) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.72f),
                Color.White.copy(alpha = 0.55f),
                AppColors.roseLight.copy(alpha = 0.45f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                AppColors.darkSurface.copy(alpha = 0.72f),
                AppColors.darkSurface.copy(alpha = 0.58f),
                AppColors.darkBackground.copy(alpha = 0.50f),
            ),
        )
    }
    return this
        .shadow(
            elevation = 6.dp,
            shape = shape,
            spotColor = if (isLight) {
                AppColors.accent.copy(alpha = 0.35f)
            } else {
                Color.Black.copy(alpha = 0.60f)
            },
        )
        .clip(shape)
        .background(brush = brush)
        .border(
            width = 1.dp,
            color = if (isLight) AppColors.glassBorderLight else AppColors.glassBorderDark,
            shape = shape,
        )
}
