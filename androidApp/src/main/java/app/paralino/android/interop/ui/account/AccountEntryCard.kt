package app.paralino.android.interop.ui.account

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.account.AccountIdentifierType
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 账号入口卡（第十五阶段 B 组）：互通面板 / 宿主共用。
 *
 * 未登录：显示「登录 / 注册」入口，点击打开 ui/account 登录注册页。
 * 已登录：显示脱敏账号（138****1234 / a***@example.com）+ 退出按钮，
 * 退出二次确认后回调上层清本机加密会话（AccountSessionStore.clear）。
 * 完整手机号 / 邮箱永不进本卡。触控目标 ≥48dp，深浅主题沿用 AppColors。
 */
@Composable
fun AccountEntryCard(
    state: AccountEntryUiState,
    onAccountClick: () -> Unit,
    onLogoutClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmLogout by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp),
            )
            .clickable(onClick = onAccountClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(AppColors.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.AccountCircle.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = interopAccentContent(),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            when (state) {
                AccountEntryUiState.LoggedOut -> {
                    Text(
                        text = L10n.t("登录 / 注册"),
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = L10n.t("手机号或邮箱登录 · 绑定与邀请自动关联"),
                        style = MaterialTheme.typography.body2.copy(
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                is AccountEntryUiState.LoggedIn -> {
                    Text(
                        text = L10n.tp(L10n.t("已登录 "), (state.maskedIdentifier)),
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = L10n.tp((state.identifierType.label), L10n.t("账号 · 绑定手机号可自动预填")),
                        style = MaterialTheme.typography.body2.copy(
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (state is AccountEntryUiState.LoggedIn) {
            TextButton(
                onClick = { confirmLogout = true },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = L10n.t("退出"),
                    style = MaterialTheme.typography.button.copy(
                        fontWeight = FontWeight.Bold,
                        color = AppColors.redMain,
                    ),
                )
            }
        } else {
            Icon(
                painter = CoreAppIcons.ChevronRight.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
            )
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(L10n.t("退出登录？")) },
            text = {
                Text(
                    L10n.t("退出后本机登录状态会被清除，绑定与邀请需要重新登录后") +
                        L10n.t("才能继续；已绑定的设备和已开通的权益不受影响。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmLogout = false
                        onLogoutClick()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(L10n.t("退出"), color = AppColors.redMain)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmLogout = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }
}

@Preview(name = L10n.t("账号入口 · 未登录浅色"), showBackground = true)
@Composable
private fun AccountEntryLoggedOutPreview() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            AccountEntryCard(
                state = AccountEntryUiState.LoggedOut,
                onAccountClick = {},
                onLogoutClick = {},
                modifier = Modifier.padding(20.dp),
            )
        }
    }
}

@Preview(
    name = L10n.t("账号入口 · 已登录深色"),
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun AccountEntryLoggedInPreview() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            AccountEntryCard(
                state = AccountEntryUiState.LoggedIn(
                    maskedIdentifier = "138****1234",
                    identifierType = AccountIdentifierType.PHONE,
                ),
                onAccountClick = {},
                onLogoutClick = {},
                modifier = Modifier.padding(20.dp),
            )
        }
    }
}
