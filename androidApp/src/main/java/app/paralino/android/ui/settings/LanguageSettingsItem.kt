package app.paralino.android.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.paralino.android.utils.AppLanguageManager
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.SettingsActionItem

/**
 * 设置页「语言」入口：默认简体中文，可改选全部已打包语言或跟随系统。
 * 与法律告知页、操作引导页顶部的语言选择是同一份状态
 * （[LanguageSelectorButton] / [LanguagePickerDialog]），
 * 任一处改选，另一处同步显示，改选后持久化并立即生效。
 */
@Composable
fun LanguageSettingsItem() {
    val context = LocalContext.current
    var showDialog by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf(AppLanguageManager.current(context)) }

    SettingsActionItem(
        name = "语言",
        description = current.label,
        icon = CoreAppIcons.Settings.asPainterResource(),
        onClick = { showDialog = true }
    )

    if (showDialog) {
        LanguagePickerDialog(
            current = current,
            onDismiss = { showDialog = false },
            onSelect = { language ->
                current = language
                showDialog = false
                AppLanguageManager.set(context, language)
            },
        )
    }
}
