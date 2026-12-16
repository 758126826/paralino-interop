package app.paralino.android.ui.settings

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.paralino.android.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.utils.AppLanguage
import app.paralino.android.utils.AppLanguageManager
import app.paralino.core.ui.theme.AppColors

/**
 * 顶部语言选择（法律告知页、操作引导页共用；设置页保留同款入口）。
 *
 * 放在首次进入的法律页与引导页顶部，看不懂中文的人不必先进
 * 软件找设置：点开选自己的语言，立即生效（AppCompat 重建
 * Activity，资源随 per-app locale 切换），选择持久化，
 * 与设置页「语言」是同一份状态、互相同步。
 *
 * 按钮文案用多语种并列（语言 / Language），任何当前语言下
 * 都能认出这是改语言的地方；列表每种语言用其本名展示。
 * 法律告知与引导页正文已接 strings_mylove.xml（全部 26 种
 * 已打包语言各一份），切换后这两页正文随资源真切换，
 * 原界面按所选语言的 moko 翻译显示，不再回退英文。
 */
@Composable
fun LanguageSelectorButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var showDialog by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf(AppLanguageManager.current(context)) }

    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(AppColors.lightGlassSurface)
            .border(1.dp, AppColors.jadeBorder, shape)
            .clickable { showDialog = true }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = L10n.tp(L10n.t("语言 / Language · "), (current.label)),
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.Bold,
            ),
            color = AppColors.accentDark,
        )
    }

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

/** 语言列表弹窗：全部已打包语言 + 跟随系统，可滚动，点选立即生效。 */
@Composable
fun LanguagePickerDialog(
    current: AppLanguage,
    onDismiss: () -> Unit,
    onSelect: (AppLanguage) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.mylove_language_select)) },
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
                            .heightIn(min = 48.dp)
                            .clickable { onSelect(language) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = language == current,
                            onClick = { onSelect(language) },
                        )
                        Text(
                            text = language.label,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.mylove_cancel))
            }
        },
    )
}
