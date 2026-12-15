package app.paralino.android.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.AlertDialog
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paralino.android.utils.AppLanguage
import app.paralino.android.utils.AppLanguageManager
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.SettingsActionItem

/**
 * 设置页「语言」入口：默认简体中文，可改选全部已打包语言或跟随系统。
 * 文案写死中文（不走 moko）：语言选择本身必须在任何当前语言下都可读，
 * 且默认中文用户第一眼能找到。改选后持久化并立即生效
 * （AppCompat 重建 Activity，moko 资源随 Configuration locale 切换）。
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
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(text = "选择语言") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AppLanguage.entries.forEach { language ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    current = language
                                    showDialog = false
                                    AppLanguageManager.set(context, language)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = language == current,
                                onClick = {
                                    current = language
                                    showDialog = false
                                    AppLanguageManager.set(context, language)
                                }
                            )
                            Text(
                                text = language.label,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(text = "取消")
                }
            }
        )
    }
}
