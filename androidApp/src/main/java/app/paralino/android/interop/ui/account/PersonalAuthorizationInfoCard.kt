package app.paralino.android.interop.ui.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.audit.FileAuditLog
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.core.ui.theme.glassCard
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 设置页「个人授权信息」板块（位于个人账户卡下方）：
 * 本机审计记录可查——对方何时申请/查看/保存了什么、
 * 本机何时同意/拒绝/停止，逐条明示时间、功能、动作与
 * 内容标识（保存类记录带文件名/截屏时间等标识）。
 *
 * 隐私口径：
 * - 只读本机 filesDir/interop-audit.jsonl（与会话管理器
 *   同一份 append-only 审计），不联网、不上传。
 * - 只展示文字标识，绝不展示/加载照片原图、缩略图、
 *   截屏图或剪贴板内容；detail 超长截断，设备只露尾号。
 * - 展开才加载（IO 线程读最近 100 条），收起不占设置页。
 */
@Composable
fun PersonalAuthorizationInfoCard(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<AuditEntry>?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(expanded, reloadKey) {
        if (!expanded) return@LaunchedEffect
        loading = true
        loadFailed = false
        val result = runCatching {
            withContext(Dispatchers.IO) {
                FileAuditLog(
                    File(context.filesDir, "interop-audit.jsonl"),
                ).query(limit = 100)
            }
        }
        loading = false
        result.fold(
            onSuccess = { entries = it },
            onFailure = { loadFailed = true },
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "个人授权信息",
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "对方操作记录 · 本机审计" +
                        "（谁何时查看/保存了什么，只存本机）",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.82f),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "保存记录明示文件名/时间/功能，不显示原图",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.62f),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (expanded) "⌄" else "›",
                style = MaterialTheme.typography.h6,
                color = MaterialTheme.colors.onSurface
                    .copy(alpha = 0.45f),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val list = entries
                Text(
                    text = when {
                        loading -> "正在读取本机记录…"
                        loadFailed -> "读取失败，请点刷新重试"
                        list == null -> ""
                        list.isEmpty() ->
                            "暂无记录：对方查看/保存后这里会出现"
                        else -> "最近 ${list.size} 条 · 其中保存 " +
                            "${list.count { it.action == AuditAction.VAULT_SAVED }} 条"
                    },
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.72f),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { reloadKey += 1 }) {
                    Text("刷新")
                }
            }
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            val list = entries
            if (!list.isNullOrEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    list.forEach { entry ->
                        AuthorizationAuditRow(entry)
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthorizationAuditRow(entry: AuditEntry) {
    val timeText = remember(entry.timestamp) {
        SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", Locale.CHINA,
        ).format(Date(entry.timestamp))
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$timeText · " +
                InteropSessionManager.scopeTitle(entry.scope) +
                " · " + auditActionTitle(entry.action),
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        if (entry.detail.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                // 只露文字标识并截断，防异常长 detail 撑爆页面；
                // 审计 detail 本身不含原图/剪贴板内容（写入侧口径）。
                text = entry.detail.take(180),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface
                    .copy(alpha = 0.82f),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = "对方设备尾号 " +
                entry.peerDeviceId.takeLast(6).ifBlank { "未知" },
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
        )
    }
}

private fun auditActionTitle(action: AuditAction): String = when (action) {
    AuditAction.REQUESTED -> "发起申请"
    AuditAction.GRANTED -> "已同意/已授权"
    AuditAction.REJECTED -> "已拒绝"
    AuditAction.STARTED -> "开始共享/查看"
    AuditAction.STOPPED -> "已停止"
    AuditAction.VIEWED -> "查看"
    AuditAction.CAPTURED -> "截屏"
    AuditAction.VAULT_SAVED -> "保存到保险库"
    AuditAction.VAULT_VIEWED -> "查看保险库"
    AuditAction.VAULT_DELETED -> "删除保险库内容"
    AuditAction.VAULT_EXPORTED -> "导出保险库内容"
}
