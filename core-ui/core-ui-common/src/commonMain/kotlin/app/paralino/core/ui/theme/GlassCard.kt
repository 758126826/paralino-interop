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
 * 深色毛玻璃卡片（锁屏手电筒/相机按钮式）：深暖灰半透明磨砂
 * 渐变 + 细白描边 + 柔和阴影，透出根部背景层（默认白玉嫩粉
 * 渐变，或设置里选的相册背景图）。深色约 44%–58%，压在白玉底
 * 或加了淡遮罩的背景图上成烟熏玻璃，墨色文字仍可读。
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
                AppColors.glassSmoked.copy(alpha = 0.58f),
                AppColors.glassSmoked.copy(alpha = 0.50f),
                AppColors.glassSmoked.copy(alpha = 0.44f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                AppColors.darkSurface.copy(alpha = 0.82f),
                AppColors.darkSurface.copy(alpha = 0.72f),
                AppColors.darkBackground.copy(alpha = 0.64f),
            ),
        )
    }
    return this
        .shadow(
            elevation = 6.dp,
            shape = shape,
            spotColor = Color.Black.copy(alpha = if (isLight) 0.35f else 0.60f),
        )
        .clip(shape)
        .background(brush = brush)
        .border(
            width = 1.dp,
            color = if (isLight) AppColors.glassBorderLight else AppColors.glassBorderDark,
            shape = shape,
        )
}
