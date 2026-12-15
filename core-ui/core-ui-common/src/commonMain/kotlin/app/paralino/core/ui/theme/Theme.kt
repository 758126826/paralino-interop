package app.paralino.core.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.LocalContentColor
import androidx.compose.material.LocalRippleConfiguration
import androidx.compose.material.MaterialTheme
import androidx.compose.material.RippleConfiguration
import androidx.compose.material.RippleDefaults
import androidx.compose.material.Shapes
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.paralino.core.db.AppPrefs
import app.paralino.core.models.settings.DarkThemeStyleType
import app.paralino.core.provider.ComposeLocalUriHandler
import app.paralino.core.provider.ComposeUriHandler

// 白玉浅色主题（默认）：白玉底 + 嫩粉主色 + 嫩红强调（按钮底深玫红配白字）。
// background 不透明（白玉底）：页面/底部抽屉/弹窗压在地图上时
// 绝不透出地图界面重合；surface 为白玉洁白毛玻璃（近不透明，
// 见 Color.kt）。根部背景层（默认白玉嫩粉渐变 / 设置里选的
// 相册图+遮罩）本身不透明，只在未自绘页面底的界面透出。
private val LightThemeColors = lightColors(
	background = AppColors.lightBackground,
	surface = AppColors.lightGlassSurface,
	primary = AppColors.lightThemePrimary,
	secondary = AppColors.lightThemeSecondary,
	error = AppColors.redMain,
	primaryVariant = AppColors.lightThemePrimaryVariant,
	secondaryVariant = AppColors.roseStrong,
	onPrimary = AppColors.lightSurface,
	onSecondary = AppColors.lightSurface,
	onError = AppColors.lightSurface,
	onBackground = AppColors.ink,
	onSurface = AppColors.ink
)

private val DarkThemeColors = darkColors(
	background = AppColors.darkBackground,
	surface = AppColors.darkGlassSurface,
	primary = AppColors.darkThemePrimary,
	secondary = AppColors.darkThemeSecondary,
	error = AppColors.redMain,
	primaryVariant = AppColors.accentLight,
	secondaryVariant = AppColors.rose,
	onPrimary = AppColors.ink,
	onSecondary = AppColors.ink,
	onError = AppColors.lightSurface,
	onBackground = AppColors.lightBackground,
	onSurface = AppColors.lightBackground
)

private val PitchBlackThemeColors = darkColors(
	background = AppColors.pitchBlackBackground,
	surface = AppColors.pitchBlackGlassSurface,
	primary = AppColors.pitchBlackThemePrimary,
	secondary = AppColors.darkThemeSecondary,
	error = AppColors.redMain,
	primaryVariant = AppColors.accentLight,
	secondaryVariant = AppColors.rose,
	onPrimary = AppColors.ink,
	onSecondary = AppColors.pitchBlackOnBackground,
	onError = AppColors.pitchBlackOnBackground,
	onBackground = AppColors.pitchBlackOnBackground,
	onSurface = AppColors.pitchBlackOnBackground
)

// 全局圆角阶梯：小控件 12 / 卡片 18 / 大面板 24，替代原
// 25% / 20 / 直角混排，全仓 Material 组件一处统一。
private val shapes = Shapes(
	small = RoundedCornerShape(12.dp),
	medium = RoundedCornerShape(18.dp),
	large = RoundedCornerShape(24.dp)
)

sealed interface ButtonStyle {

	val defaultModifier: Modifier
	val paddingValues: PaddingValues
	val shape: Shape
	val iconSize: Dp
	val iconSpacing: Dp
	val minContentHeight: Dp

	companion object {
		val BIG = BIG()
		val SMALL = SMALL()
		val ICON = ICON()
		val SMALL_ACTION = SMALL_ACTION()
	}

	data class BIG(
		override val defaultModifier: Modifier = Modifier.fillMaxWidth(),
		override val paddingValues: PaddingValues = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
		override val shape: CornerBasedShape = shapes.small,
		override val iconSize: Dp = 18.dp,
		override val iconSpacing: Dp = 8.dp,
		override val minContentHeight: Dp = 24.dp,
	): ButtonStyle

	data class SMALL(
		override val defaultModifier: Modifier = Modifier,
		override val paddingValues: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
		override val shape: CornerBasedShape = RoundedCornerShape(percent = 50),
		override val iconSize: Dp = 18.dp,
		override val iconSpacing: Dp = 8.dp,
		override val minContentHeight: Dp = 24.dp,
	): ButtonStyle

	data class ICON(
		override val defaultModifier: Modifier = Modifier,
		override val paddingValues: PaddingValues = PaddingValues(),
		override val shape: CornerBasedShape = RoundedCornerShape(percent = 50),
		override val iconSize: Dp = 18.dp,
		override val iconSpacing: Dp = 0.dp,
		override val minContentHeight: Dp = 20.dp,
	): ButtonStyle

	data class SMALL_ACTION(
		override val defaultModifier: Modifier = Modifier,
		override val paddingValues: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
		override val shape: CornerBasedShape = RoundedCornerShape(percent = 50),
		override val iconSize: Dp = 12.dp,
		override val iconSpacing: Dp = 4.dp,
		override val minContentHeight: Dp = 14.dp,
	): ButtonStyle
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun AppTheme(
    useDarkTheme: Boolean = isSystemInDarkTheme(),
    darkThemeStyle: DarkThemeStyleType = currentDarkThemeStyle(),
    content: @Composable() () -> Unit
) {
    val colors = when {
        !useDarkTheme -> LightThemeColors
        darkThemeStyle == DarkThemeStyleType.PITCH_BLACK -> PitchBlackThemeColors
        else -> DarkThemeColors
    }

	CompositionLocalProvider(LocalRippleConfiguration provides AppRippleTheme.RippleConfig()) {
		MaterialTheme(
			colors = colors,
			typography = AppTypography.Montserrat,
			shapes = shapes
		){
			BoxWithConstraints {
				CompositionLocalProvider(
					LocalIndication provides ScaleIndication,
					ComposeLocalUriHandler provides remember { ComposeUriHandler() },
					LocalScreenDimensionType provides screenDimensionFromScope(),
					content = content
				)
			}
		}
	}
}

@Composable
private fun currentDarkThemeStyle(): DarkThemeStyleType {
	// No prefs in previews
	if (LocalInspectionMode.current) {
		return DarkThemeStyleType.PARALINO
	}
	val darkThemeStyle by AppPrefs.instance.darkThemeStyleFlow.collectAsState()
	return darkThemeStyle
}

private object AppRippleTheme  {
	@OptIn(ExperimentalMaterialApi::class)
	@Composable
	fun RippleConfig(): RippleConfiguration {
		val contentLuminance = LocalContentColor.current.luminance()
		val lightTheme = MaterialTheme.colors.isLight
		val contentColor = LocalContentColor.current

		val rippleColor = remember (contentLuminance, lightTheme) {
			when {
				!lightTheme && contentLuminance < 0.3 -> {
					Color.Black
				}
				else -> {
					Color.Unspecified
				}
			}
		}

		return remember (contentLuminance, lightTheme, contentColor) {
			RippleConfiguration(
				color = rippleColor,
				rippleAlpha = RippleDefaults.rippleAlpha(contentColor = contentColor, lightTheme = false)
			)
		}
	}
}