package app.paralino.core.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * My Love 色板（第十六阶段 B 组定版：白玉洁白 + 嫩粉/嫩红，少女受众）。
 *
 * 浅色（默认主题）：主背景白玉暖白 [lightBackground] #FAF7F2，卡片纯白
 * [lightSurface] #FFFFFF（微阴影 + [jadeBorder] 粉调细边框区分）；
 * 嫩粉主色 [accent] #FF8FAB / [accentLight] #FFB3C6 作填充、渐变、图标点缀，
 * 嫩红强调 [rose] #FF5D73 / [roseStrong] #F43F5E；
 * 文字与按钮底用深玫红 [accentDark] #C9184A——白字压其上对比度约 5.7:1、
 * 其作文字压白玉底约 5.3:1，保证可读（嫩粉本身压白字仅约 2.2:1，不作按钮底/正文色）。
 * 主文字暖墨 [ink]（白玉底上约 15.5:1），次要文字 [inkSecondary]（约 6.4:1）不发灰。
 * 深色模式同步粉调深底（[darkBackground]/[darkSurface]），设置里可切换。
 * 上游青绿/深绿已全量替换（图标靛蓝底除外，图标不改）。
 */
object AppColors {
    // 嫩粉主色
    val accent = Color(0xFFFF8FAB)
    val accentLight = Color(0xFFFFB3C6)
    val accentDark = Color(0xFFC9184A) // 深玫红：按钮底（白字）/ 粉色文字

    // 嫩红强调
    val rose = Color(0xFFFF5D73)
    val roseStrong = Color(0xFFF43F5E)
    val roseLight = Color(0xFFFFE0E6)

    // 白玉浅色主题
    val lightBackground = Color(0xFFFAF7F2) // 白玉主背景（暖白）
    val lightBackgroundSoft = Color(0xFFFFF9F6) // 更浅一档（次级底/渐变端）
    val lightSurface = Color(0xFFFFFFFF) // 卡片纯白
    val jadeInset = Color(0xFFFFF0F3) // 白卡内的嫩粉内嵌底（输入框/分段底）
    val jadeBorder = Color(0xFFF3DDE3) // 卡片粉调细边框/分隔线
    val ink = Color(0xFF2B1A20) // 主文字（白玉底上约 15.5:1）
    val inkSecondary = Color(0xFF6B5560) // 次要文字（白玉底上约 6.4:1）
    val lightThemePrimary = Color(0xFFC9184A) // 主按钮/通知色（白字约 5.7:1）
    val lightThemePrimaryVariant = Color(0xFFA4133C)

    // M2 secondary 在上游用作弱化/禁用图标色：粉调暖灰，白玉底上约 4.3:1，
    // 禁用态再叠 alpha 仍可辨认（原 #CCCCCC 仅约 1.5:1）。
    val lightThemeSecondary = Color(0xFF8A6D78)

    val errorBackground = Color(0x33F44336)
    val redMain = Color(0xFFB3261E)
    val highlightGold = Color(0xFFFFC107)
    val highlightGoldDark = Color(0xFF8D6E00) // 金色在浅色底上的可读版

    // 收款码卡：深浅主题下都必须纯白底深字，保证扫码识别（勿随主题变色）
    val qrCardBackground = Color(0xFFFFFFFF)
    val qrCardText = Color(0xFF2B1A20)
    val qrCardSubText = Color(0xFF6B5560)

    // 深色模式（粉调深底，保留，设置里可切换）
    val darkBackground = Color(0xFF1A0F14)
    val darkSurface = Color(0xFF2A1822)
    val darkThemePrimary = Color(0xFFFF8FAB) // 深底上嫩粉（配深墨字）

    val darkThemeSecondary = Color(0xFFC4A3B0)

    val pitchBlackBackground = Color(0xFF000000)
    val pitchBlackOnBackground = Color(0xFFF3DDE3)
    val pitchBlackSurface = Color(0xFF1F1219)
    val pitchBlackThemePrimary = Color(0xFFFF8FAB)

    // 白玉洁白毛玻璃：近不透明洁白磨砂 + 粉调细描边。
    // 卡片约 95% 白，压在不透明白玉底/背景图+遮罩上只透一丝
    // 底色成毛玻璃感，绝不透出其下地图界面重合，墨色文字可读；
    // 功能图标不用玻璃底，恢复红色配色（见 FeatureIconState）。
    // 主题 surface 直接取玻璃色，全仓项目框一处改、全量生效。
    // 磨砂靠近不透明多层渐变 + 高光 + 细描边模拟，不依赖系统实时模糊。
    // 例外：收款码卡 [qrCardBackground] 必须纯白不透明保扫码，不玻璃化。
    val glassJade = Color(0xFFFFFFFF) // 洁白磨砂基色
    val lightGlassSurface = Color(0xF2FFFFFF) // 洁白 95% 不透明
    val darkGlassSurface = Color(0xF22A1822) // 深色主题粉调深底 95% 不透明
    val pitchBlackGlassSurface = Color(0xF21F1219)
    val glassBorderLight = Color(0xFFF0CBD6) // 粉调细描边（浅色主题，白卡上可见）
    val glassBorderDark = Color(0x73FFFFFF) // 细白描边（深色主题）
}
