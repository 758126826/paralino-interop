package app.paralino.android.interop.ui.notification

import app.paralino.android.utils.L10n

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.notification.QuietHours
import app.paralino.android.interop.notification.QuietHoursPrefs

/**
 * 通知勿扰时段设置卡（任务 F）：嵌在通知设置独立页里，
 * 开关与起止时间拨动即落本机 QuietHoursPrefs 立刻生效，
 * 不等页面底部保存（与出圈警报铃同口径，不进服务器备份）。
 * 时间用加减按钮按半小时调，不用滚轮，老人好操作。
 */
@Composable
fun QuietHoursCard() {
    val context = LocalContext.current
    var quietHours by remember {
        mutableStateOf(QuietHoursPrefs.load(context.applicationContext))
    }

    fun update(next: QuietHours) {
        quietHours = next
        QuietHoursPrefs.save(context.applicationContext, next)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("勿扰时段（夜间免打扰）"),
                    style = MaterialTheme.typography.body2,
                )
                Text(
                    text = L10n.t("时段内群聊、到达离开、低电量等普通通知不弹，") +
                        L10n.t("消息与未读照常保留，打开应用能看到。") +
                        L10n.t("SOS 求助与家人首次共享请求不受勿扰影响，照常提醒。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
            }
            Switch(
                checked = quietHours.enabled,
                onCheckedChange = { update(quietHours.copy(enabled = it)) },
            )
        }
        if (quietHours.enabled) {
            Spacer(Modifier.height(6.dp))
            QuietTimeRow(
                label = L10n.t("开始"),
                minute = quietHours.startMinute,
                onChange = { update(quietHours.copy(startMinute = it)) },
            )
            QuietTimeRow(
                label = L10n.t("结束"),
                minute = quietHours.endMinute,
                onChange = { update(quietHours.copy(endMinute = it)) },
            )
            Text(
                text = when {
                    quietHours.startMinute == quietHours.endMinute ->
                        L10n.t("开始和结束相同，勿扰不生效，请改一下时间。")
                    QuietHoursPrefs.isQuietNow(context.applicationContext) ->
                        L10n.t("现在正在勿扰时段内，普通通知暂时不弹。")
                    else ->
                        L10n.t("每天 ") + QuietHours.format(quietHours.startMinute) +
                            L10n.t(" 到 ") + QuietHours.format(quietHours.endMinute) +
                            L10n.t(" 安静，拨动立刻生效。")
                },
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
private fun QuietTimeRow(
    label: String,
    minute: Int,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.body2,
            modifier = Modifier.width(44.dp),
        )
        OutlinedButton(
            onClick = {
                onChange(
                    (minute - 30).mod(QuietHours.MINUTES_PER_DAY),
                )
            },
            modifier = Modifier.heightIn(min = 44.dp),
        ) { Text(L10n.t("－半小时")) }
        Spacer(Modifier.width(10.dp))
        Text(
            text = QuietHours.format(minute),
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(Modifier.width(10.dp))
        OutlinedButton(
            onClick = {
                onChange(
                    (minute + 30).mod(QuietHours.MINUTES_PER_DAY),
                )
            },
            modifier = Modifier.heightIn(min = 44.dp),
        ) { Text(L10n.t("＋半小时")) }
    }
}
