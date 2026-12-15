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
// 任务3毛玻璃定版：background 全透明、surface 半透明玻璃色——
// 页面底由根部背景层统一绘制（默认白玉嫩粉渐变 / 设置里选的相册图），
// 所有卡片透出背景成毛玻璃；colors.background 全仓只作页面底使用
// （已核查无文字/图标色用途），透明化不伤可读性。
private val LightThemeColors = lightColors(
	background = Color.Transparent,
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
	background = Color.Transparent,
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
	background = Color.Transparent,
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

private val shapes = Shapes(
	small = RoundedCornerShape(percent = 25),
	medium = RoundedCornerShape(20.dp),
	large = RoundedCornerShape(percent = 0)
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