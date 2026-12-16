package app.paralino.android.interop.ui.standing

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.standing.StandingSelfCheckReport
import app.paralino.android.interop.ui.InteropSecondaryButton

/**
 * 长期授权状态 + 自检卡（设置页与管理页共用，第二十八阶段问题 2）：
 * 显示当前状态、最近同步、最近自检结果，一键重新自检。
 * 自检逐项查签名/验签、落盘读回、免弹判定、服务器同步，
 * 结果弹窗逐项展示，失败写明卡在哪一步，不静默。
 */
@Composable
internal fun StandingSelfCheckCard(
    statusText: String,
    lastSyncText: String?,
    lastReport: StandingSelfCheckReport?,
    checking: Boolean,
    onSelfCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
    ) {
        Text(
            text = L10n.t("长期授权状态"),
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = statusText,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 13.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                lineHeight = 19.sp,
            ),
        )
        if (lastSyncText != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = L10n.t("同步：") + lastSyncText,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 13.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                    lineHeight = 19.sp,
                ),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("最近自检：") + (lastReport?.summaryText ?: L10n.t("还没自检过")),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.85f),
                lineHeight = 19.sp,
            ),
        )
        if (lastReport != null && !lastReport.allOk) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = lastReport.detailText,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                    lineHeight = 18.sp,
                ),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            InteropSecondaryButton(
                text = if (checking) L10n.t("自检中…") else L10n.t("立即自检"),
                onClick = onSelfCheck,
                enabled = !checking,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = L10n.t("查签名、落盘、免弹判定、服务器同步"),
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
                modifier = Modifier.weight(1.2f),
            )
        }
    }
}
