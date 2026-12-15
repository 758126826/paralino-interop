package app.paralino.android.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.R
import app.paralino.android.utils.AppLanguageManager
import app.paralino.core.ui.theme.glassCard

/**
 * 设置页「语言」入口：设置页顶部显眼卡片（进入设置
 * 第一眼可见，不必往下找）。默认简体中文，可改选全部已打包
 * 语言或跟随系统；与法律告知页、操作引导页顶部的语言选择
 * 是同一份状态（[LanguageSelectorButton] /
 * [LanguagePickerDialog]），任一处改选，另一处同步显示，
 * 改选后持久化并立即生效（Activity 重建，资源真切换）。
 * 标题中英并列，任何当前语言下都能认出这是改语言的地方。
 */
@Composable
fun LanguageSettingsItem() {
    val context = LocalContext.current
    var showDialog by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf(AppLanguageManager.current(context)) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .clickable { showDialog = true }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.mylove_language_title) +
                    " / Language",
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.mylove_language_desc,
                    current.label,
                ),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.82f),
                ),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "\u203a",
            style = MaterialTheme.typography.h6.copy(
                color = MaterialTheme.colors.onSurface
                    .copy(alpha = 0.45f),
            ),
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
