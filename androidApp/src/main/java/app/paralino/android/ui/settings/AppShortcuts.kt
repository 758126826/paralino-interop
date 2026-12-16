package app.paralino.android.ui.settings

import app.paralino.android.utils.L10n

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.R
import app.paralino.android.ui.main.MainActivity
import app.paralino.core.ui.theme.glassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 桌面快捷方式（任务 G 第 11 条，借鉴微信扫一扫/支付宝付款码
 * 长按图标快捷入口）：长按桌面图标有「SOS 求助」「打开好友」
 * 两个静态快捷方式（res/xml/shortcuts.xml），设置页也可把
 * 它们钉到桌面（requestPinShortcut，桌面不支持时明示改用长按）。
 *
 * 安全口径：SOS 快捷方式只直达「安全与轨迹」页，仍须在页内
 * 点 SOS 并二次确认才发送，绝不点快捷方式就直接发 SOS，
 * 防口袋误触。游客/未登录点快捷方式先走原登录/注册拦截；
 * 法律告知未同意时先看告知页，同意后才跳目标页。
 */
object ShortcutRequestStore {
    const val EXTRA_TARGET = "shortcut_target"
    const val TARGET_SOS = "sos"
    const val TARGET_FRIENDS = "friends"

    private val _pendingTarget = MutableStateFlow<String?>(null)
    val pendingTarget: StateFlow<String?> = _pendingTarget.asStateFlow()

    fun postFromIntent(intent: Intent?) {
        val target = intent?.getStringExtra(EXTRA_TARGET) ?: return
        if (target == TARGET_SOS || target == TARGET_FRIENDS) {
            _pendingTarget.value = target
        }
    }

    fun consume(): String? {
        val target = _pendingTarget.value
        _pendingTarget.value = null
        return target
    }
}

private fun pinShortcut(context: Context, target: String): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        return L10n.t("这台手机系统较旧，不支持钉到桌面；长按桌面图标也能用快捷方式。")
    }
    val manager = context.getSystemService(ShortcutManager::class.java)
        ?: return L10n.t("这台手机不支持桌面快捷方式；长按桌面图标试试。")
    if (!manager.isRequestPinShortcutSupported) {
        return L10n.t("当前桌面不支持钉快捷方式；长按桌面图标也能用。")
    }
    val isSos = target == ShortcutRequestStore.TARGET_SOS
    val label = if (isSos) L10n.t("SOS 求助") else L10n.t("打开好友")
    val intent = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        putExtra(ShortcutRequestStore.EXTRA_TARGET, target)
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val info = ShortcutInfo.Builder(context, "pin-$target")
        .setShortLabel(label)
        .setLongLabel(if (isSos) L10n.t("打开 SOS 求助页（确认后才发送）") else L10n.t("打开好友列表"))
        .setIcon(
            Icon.createWithResource(
                context,
                if (isSos) R.drawable.ic_shortcut_sos else R.drawable.ic_shortcut_friends,
            ),
        )
        .setIntent(intent)
        .build()
    val requested = runCatching {
        manager.requestPinShortcut(info, null)
    }.getOrDefault(false)
    return if (requested) {
        L10n.tp(L10n.t("已请求把「"), (label), L10n.t("」放到桌面，桌面弹确认时点添加。"))
    } else {
        L10n.t("没能钉到桌面；长按桌面图标也能用快捷方式。")
    }
}

@Composable
fun ShortcutSettingsCard() {
    val context = LocalContext.current
    var statusText by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = L10n.t("桌面快捷方式"),
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = L10n.t("长按桌面上的软件图标，有「SOS 求助」和「打开好友」；") +
                L10n.t("也可以把它们单独放到桌面。SOS 快捷方式只打开求助页，") +
                L10n.t("确认后才发送，不会误触直接发。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            ),
        )
        Row {
            TextButton(onClick = {
                statusText = pinShortcut(
                    context,
                    ShortcutRequestStore.TARGET_SOS,
                )
            }) {
                Text(text = L10n.t("SOS 放到桌面"))
            }
            TextButton(onClick = {
                statusText = pinShortcut(
                    context,
                    ShortcutRequestStore.TARGET_FRIENDS,
                )
            }) {
                Text(text = L10n.t("好友放到桌面"))
            }
        }
        statusText?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                ),
            )
        }
    }
}
