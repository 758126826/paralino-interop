package app.paralino.core.ui.theme

import androidx.compose.material.MaterialTheme
import androidx.compose.material.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.paralino.core.resources.moko.*
import dev.icerock.moko.resources.compose.asFont

object AppTypography {
	private val FontMontserrat @Composable get() = FontFamily(
		MR.fonts.font_montserrat_light.asFont(weight = FontWeight.Light)!!,
		MR.fonts.font_montserrat_regular.asFont(weight = FontWeight.Normal)!!,
		MR.fonts.font_montserrat_medium.asFont(weight = FontWeight.Medium)!!,
		MR.fonts.font_montserrat_semibold.asFont(weight = FontWeight.SemiBold)!!,
		MR.fonts.font_montserrat_bold.asFont(weight = FontWeight.Bold)!!,
		MR.fonts.font_montserrat_extrabold.asFont(weight = FontWeight.ExtraBold)!!,
	)

	private val FontCatamaran @Composable get() = FontFamily(
		MR.fonts.font_catamaran_semibold.asFont(weight = FontWeight.SemiBold)!!,
	)

	// 全局字阶：标题半粗、正文 1.5 倍行高、按钮半粗微字距，
	// 层级靠字号+字重+行高拉开，不靠堆颜色；字号设置四档
	// 在根部以 fontScale 等比缩放，与此处不冲突。
	val Montserrat @Composable get() = Typography(
		defaultFontFamily = FontMontserrat,
		h5 = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
		h6 = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
		subtitle1 = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
		subtitle2 = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
		body1 = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
		body2 = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
		button = TextStyle(
			fontSize = 15.sp,
			lineHeight = 20.sp,
			fontWeight = FontWeight.SemiBold,
			letterSpacing = 0.2.sp,
		),
		caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
		overline = TextStyle(
			fontSize = 11.sp,
			lineHeight = 16.sp,
			fontWeight = FontWeight.SemiBold,
			letterSpacing = 1.sp,
		),
	)
	val Catamaran @Composable get() = Typography(defaultFontFamily = FontCatamaran)
}

val Typography.featureItemTitle @Composable get() = MaterialTheme.typography.subtitle2.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
