package app.paralino.android.interop.ui.account

import app.paralino.android.utils.L10n

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import app.paralino.android.interop.audit.AuditDisplayEntry
import app.paralino.android.interop.audit.AuditTrail
import app.paralino.android.interop.audit.FileAuditLog
import app.paralino.android.interop.audit.PeerAuditClient
import app.paralino.android.interop.audit.PeerAuditReporter
import app.paralino.android.interop.audit.mergeAuditDisplay
import app.paralino.android.interop.audit.toDisplay
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.android.interop.contact.ContactProfileStore
import app.paralino.android.interop.model.AuditAction
import app.paralino.core.ui.theme.glassCard
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 设置页「个人授权信息」板块（位于个人账户卡下方）：
 * 对方所有操作痕迹可查——谁（本机备注优先，其次对方昵称，
 * 账号只露脱敏尾号、设备只露尾号）、何时、什么功能、什么
 * 动作、什么结果、保存了什么内容标识，逐条明示；可按
 * 查看/保存/停止/拒绝/申请筛选。
 *
 * 数据两路合并去重：
 * - 本机审计 filesDir/interop-audit.jsonl（对方申请/查看/
 *   保存回告/本机同意拒绝停止等，离线也在）；
 * - 中继审计 GET /audit/mine（对方上报的查看/保存/停止/
 *   拒绝/保险库查看导出删除 + 服务端记录的好友/绑定/群组/
 *   长期授权动作，会话结束、当时离线也查得到）。
 * 中继拉不到时明示并只显示本机记录，不冒充完整。
 *
 * 隐私口径：只展示文字标识，绝不展示/加载照片原图、缩略图、
 * 截屏图或剪贴板内容；账号只露尾号/打码邮箱，备注只存本机。
 */
@Composable
fun PersonalAuthorizationInfoCard(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<AuditDisplayEntry>?>(null) }
    var relayFailed by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }
    var category by remember { mutableStateOf(AuditTrail.Category.ALL) }

    LaunchedEffect(expanded, reloadKey) {
        if (!expanded) return@LaunchedEffect
        loading = true
        loadFailed = false
        relayFailed = false
        PeerAuditReporter.init(context.applicationContext)
        val result = runCatching {
            val local = withContext(Dispatchers.IO) {
                FileAuditLog(
                    File(context.filesDir, "interop-audit.jsonl"),
                ).query(limit = 200).map { it.toDisplay() }
            }
            val client = PeerAuditClient(context.applicationContext)
            // 打开即补发本机待上报痕迹，再拉对方痕迹。
            runCatching { client.flushQueue() }
            val relay = client.fetchMine(limit = 200)
            if (relay == null) relayFailed = true
            mergeAuditDisplay(local, relay.orEmpty(), limit = 200)
        }
        loading = false
        result.fold(
            onSuccess = { entries = it },
            onFailure = { loadFailed = true },
        )
    }

    val all = entries.orEmpty()
    val filtered = if (category == AuditTrail.Category.ALL) {
        all
    } else {
        all.filter { AuditTrail.categoryOf(it.action) == category }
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
                    text = L10n.t("个人授权信息"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = L10n.t("对方操作记录 · 谁何时查看/保存/停止/拒绝了什么"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.82f),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = L10n.t("对方账号脱敏显示（手机号/邮箱掩码），保存明示内容标识，不显示原图"),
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
                Text(
                    text = when {
                        loading -> L10n.t("正在读取操作记录…")
                        loadFailed -> L10n.t("读取失败，请点刷新重试")
                        entries == null -> ""
                        all.isEmpty() ->
                            L10n.t("暂无记录：对方查看/保存后这里会出现")
                        else -> L10n.tp(L10n.t("最近 "), (all.size), L10n.t(" 条 · 查看 ")) +
                            L10n.tp((all.count { AuditTrail.categoryOf(it.action) == AuditTrail.Category.VIEW }), L10n.t(" · 保存 ")) +
                            L10n.tp((all.count { it.action == AuditAction.VAULT_SAVED }), L10n.t(" · 停止 ")) +
                            L10n.tp((all.count { AuditTrail.categoryOf(it.action) == AuditTrail.Category.STOP }), L10n.t(" · 拒绝 ")) +
                            "${all.count { AuditTrail.categoryOf(it.action) == AuditTrail.Category.REJECT }}"
                    },
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.72f),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { reloadKey += 1 }) {
                    Text(L10n.t("刷新"))
                }
            }
            if (relayFailed && !loading) {
                Text(
                    text = L10n.t("服务器记录暂时拉不到（网络/未登录），") +
                        L10n.t("下面只有本机记录，可能不完整"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.62f),
                )
                Spacer(Modifier.height(6.dp))
            }
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            if (all.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    AuditTrail.Category.entries.forEach { item ->
                        TextButton(onClick = { category = item }) {
                            Text(
                                text = item.title,
                                fontWeight = if (item == category) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                            )
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    Text(
                        text = L10n.t("这类记录暂无"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.62f),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        filtered.forEach { entry ->
                            AuthorizationAuditRow(entry)
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthorizationAuditRow(entry: AuditDisplayEntry) {
    val context = LocalContext.current
    val timeText = remember(entry.timestamp) {
        SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", Locale.CHINA,
        ).format(Date(entry.timestamp))
    }
    // 对方称呼：本机备注优先（设备键/账号键），其次对方昵称；
    // 账号只露脱敏尾号，设备只露尾号。
    val peerLabel = remember(
        entry.peerDeviceId, entry.peerAccountId,
        entry.peerDisplayName, entry.peerAccountMasked,
    ) {
        val keys = buildList {
            if (entry.peerDeviceId.isNotBlank()) {
                add(ContactDisplay.deviceKey(entry.peerDeviceId))
            }
            if (entry.peerAccountId.isNotBlank()) {
                add(ContactDisplay.accountKey(entry.peerAccountId))
            }
        }
        val remark = if (keys.isEmpty()) {
            null
        } else {
            runCatching {
                ContactProfileStore(context.applicationContext)
                    .remark(keys)
            }.getOrNull()
        }
        val name = remark?.takeIf { it.isNotBlank() }
            ?: entry.peerDisplayName.takeIf { it.isNotBlank() }
        buildString {
            append(L10n.t("对方："))
            if (name != null) append(name).append(" · ")
            // 账号必显：有脱敏账号显掩码，没有明示未提供，
            // 不只剩设备尾号让人对不上是谁。
            if (entry.peerAccountMasked.isNotBlank()) {
                append(L10n.t("账号 ")).append(entry.peerAccountMasked)
            } else {
                append(L10n.t("账号未提供（旧记录/对方未绑定账号）"))
            }
            append(L10n.t(" · 设备尾号 ")).append(entry.deviceTail)
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$timeText · ${entry.scopeTitle} · " +
                L10n.tp((entry.actionTitle), L10n.t(" · 结果："), (entry.result)),
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = peerLabel,
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
        )
        if (entry.contentRef.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = L10n.tp(L10n.t("内容标识："), (entry.contentRef.take(140))),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface
                    .copy(alpha = 0.82f),
            )
        }
        if (entry.detail.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                // 只露文字说明并截断；审计 detail 本身不含原图/
                // 剪贴板内容（写入侧与中继侧双重清洗口径）。
                text = entry.detail.take(180),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface
                    .copy(alpha = 0.72f),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = when (entry.actor) {
                AuditTrail.ACTOR_PEER -> L10n.t("方向：对方对本机")
                AuditTrail.ACTOR_SELF -> L10n.t("方向：本机对对方")
                AuditTrail.ACTOR_SYSTEM -> L10n.t("方向：系统自动")
                else -> L10n.t("方向：未标注（旧记录）")
            } + L10n.t(" · 来源：") + if (entry.source == "relay") {
                L10n.t("服务器记录")
            } else {
                L10n.t("本机记录")
            },
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
        )
    }
}
