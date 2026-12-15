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
 * 白玉洁白毛玻璃卡片：近不透明洁白磨砂渐变 + 粉调细描边 +
 * 柔和阴影。洁白约 92%–97%，压在不透明白玉底或背景图+遮罩
 * 上只透一丝底色成毛玻璃感，不透出其下地图界面，墨色文字可读。
 *
 * 主题 surface 已是同色系玻璃色（见 Theme.kt），凡用
 * MaterialTheme.colors.surface 作底的项目框自动同风格；
 * 本修饰器给显式写卡片底的调用点用，渐变上深下浅带磨砂厚度感。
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
                AppColors.glassJade.copy(alpha = 0.97f),
                AppColors.glassJade.copy(alpha = 0.94f),
                AppColors.lightBackgroundSoft.copy(alpha = 0.92f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                AppColors.darkSurface.copy(alpha = 0.97f),
                AppColors.darkSurface.copy(alpha = 0.94f),
                AppColors.darkBackground.copy(alpha = 0.92f),
            ),
        )
    }
    return this
        .shadow(
            elevation = 6.dp,
            shape = shape,
            spotColor = Color.Black.copy(alpha = if (isLight) 0.14f else 0.60f),
        )
        .clip(shape)
        .background(brush = brush)
        .border(
            width = 1.dp,
            color = if (isLight) AppColors.glassBorderLight else AppColors.glassBorderDark,
            shape = shape,
        )
}
