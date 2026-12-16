package app.paralino.android.ui.settings

import app.paralino.android.utils.L10n

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.utils.extensions.applyAsNightMode
import app.paralino.core.db.AppPrefs
import app.paralino.core.models.settings.AppThemeType
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.glassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 外观设置（任务 G 第 7、8 条）：字体大小调节 + 深色模式跟随系统/手动切换。
 *
 * 字体大小：本机偏好（SharedPreferences），四档倍率叠加在系统字体
 * 缩放之上（MainActivity 根部用 LocalDensity 注入 fontScale），
 * 全应用 sp 文字即时生效、杀进程重启保留；不改 dp 布局尺寸，
 * 地图瓦片/图标大小不变。默认标准档（1.0）与改版前一致。
 *
 * 深色模式：复用既有 AppPrefs.appTheme 三档（跟随系统/浅色/深色）
 * 与 applyAsNightMode（AppCompat 夜间模式，AppClass 启动时已按
 * 保存值应用）；本卡只是把原通用设置深处的三档提到应用设置页
 * 显眼处一键切换，选中即保存+立即生效。默认仍为浅色（白玉
 * 主题口径不变），选「跟随系统」后随手机深色开关自动切换。
 */
enum class FontScaleOption(val label: String, val scale: Float) {
    SMALL(L10n.t("小"), 0.85f),
    STANDARD(L10n.t("标准"), 1.0f),
    LARGE(L10n.t("大"), 1.15f),
    EXTRA_LARGE(L10n.t("特大"), 1.3f);

    companion object {
        fun fromName(name: String?): FontScaleOption =
            entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

object FontScaleStore {
    private const val PREFS_NAME = "appearance_settings"
    private const val KEY_FONT_SCALE = "font_scale_option"

    private val _optionFlow = MutableStateFlow(FontScaleOption.STANDARD)
    val optionFlow: StateFlow<FontScaleOption> = _optionFlow.asStateFlow()

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _optionFlow.value = FontScaleOption.fromName(prefs.getString(KEY_FONT_SCALE, null))
    }

    fun set(context: Context, option: FontScaleOption) {
        init(context)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FONT_SCALE, option.name)
            .apply()
        _optionFlow.value = option
    }
}

@Composable
fun AppearanceSettingsCard() {
    val context = LocalContext.current
    FontScaleStore.init(context)
    val fontOption by FontScaleStore.optionFlow.collectAsState()
    var themeType by remember { mutableStateOf(AppPrefs.instance.appTheme) }

    Column(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = L10n.t("外观"),
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = L10n.t("字体大小"),
            style = MaterialTheme.typography.body1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FontScaleOption.entries.forEach { option ->
                AppearanceChip(
                    label = option.label,
                    selected = option == fontOption,
                    modifier = Modifier.weight(1f),
                ) {
                    FontScaleStore.set(context, option)
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = L10n.tp(L10n.t("示例：家人位置共享中，点这里查看。当前「"), (fontOption.label), L10n.t("」档，")) +
                L10n.t("全应用文字立即变大小，重启后仍记住。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            ),
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = L10n.t("深色模式"),
            style = MaterialTheme.typography.body1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                AppThemeType.SYSTEM to L10n.t("跟随系统"),
                AppThemeType.LIGHT to L10n.t("浅色"),
                AppThemeType.DARK to L10n.t("深色"),
            ).forEach { (type, label) ->
                AppearanceChip(
                    label = label,
                    selected = type == themeType,
                    modifier = Modifier.weight(1f),
                ) {
                    themeType = type
                    AppPrefs.instance.appTheme = type
                    type.applyAsNightMode(context)
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = when (themeType) {
                AppThemeType.SYSTEM ->
                    L10n.t("正在跟随手机系统：手机开深色模式，本软件自动变深色；关掉自动变浅色。")
                AppThemeType.LIGHT ->
                    L10n.t("固定浅色（白玉嫩粉），不随手机系统变化。")
                AppThemeType.DARK ->
                    L10n.t("固定深色，晚上看不刺眼，不随手机系统变化。")
            },
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            ),
        )
    }
}

@Composable
private fun AppearanceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Text(
        text = label,
        style = MaterialTheme.typography.body2.copy(
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) {
                AppColors.lightSurface
            } else {
                MaterialTheme.colors.onSurface
            },
        ),
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) {
                    AppColors.accentDark
                } else {
                    AppColors.accentLight.copy(alpha = 0.45f)
                },
            )
            .border(1.dp, AppColors.accent.copy(alpha = 0.55f), shape)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}
