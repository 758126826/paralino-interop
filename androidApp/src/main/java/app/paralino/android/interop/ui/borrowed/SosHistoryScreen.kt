package app.paralino.android.interop.ui.borrowed

import app.paralino.android.utils.L10n

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.android.interop.borrowed.BorrowedEvent
import app.paralino.android.interop.borrowed.BorrowedEventKind
import app.paralino.android.interop.borrowed.BorrowedNotifier
import app.paralino.android.interop.borrowed.BorrowedStore
import app.paralino.android.interop.borrowed.GroupEventResult
import app.paralino.android.interop.borrowed.SosAlertStore
import app.paralino.android.interop.borrowed.SosHistoryRecord
import app.paralino.android.interop.borrowed.SosTrackClient
import app.paralino.android.interop.borrowed.SosTrackParser
import app.paralino.android.interop.borrowed.SosTrackPoint
import app.paralino.android.interop.chat.ChatSendState
import app.paralino.android.interop.chat.GroupChatClient
import app.paralino.android.interop.chat.GroupChatMessage
import app.paralino.android.interop.chat.GroupChatResult
import app.paralino.android.interop.chat.GroupChatStore
import app.paralino.android.interop.ui.CopyableText
import app.paralino.android.interop.ui.map.AmapNavResult
import app.paralino.android.interop.ui.map.PeerMapMarker
import app.paralino.android.interop.ui.map.navigateToPeerInAmap
import app.paralino.core.ui.theme.AppColors

/**
 * 消息与 SOS 记录（历史入口）：已处理 SOS 弹窗消失后，在这里
 * 重新查看内容；已读群聊消息也可回看。
 *
 * 口径（防未读语义被记录页破坏）：
 * - 已处理 SOS：读 SosAlertStore 历史归档，打开记录页时先把
 *   旧版本已处理但未归档的从家人动态回填；点开复用主页
 *   SOS 详情（地图/轨迹/导航），历史模式无「已处理」按钮，
 *   关闭只关窗口，不改变已读/已处理状态、不会让红卡复活。
 * - 已读未处理 SOS：单列并明示仍在主页提醒；点开后亲手
 *   点已处理/已确认关闭即持久化归档，下次登录不再提醒。
 * - 群聊只列已读与自己发的消息；未读消息不在这里展开
 *   正文（否则看过正文未读数还在，像提醒复活），只提示
 *   条数并引导去群聊查看，查看后徽标清零的口径不变。
 * 记录只读本机落盘，不新增上送；轨迹按需向 relay 拉取。
 */
@Composable
fun MessageSosHistoryEntry(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    val counts = remember(context, refreshNonce) {
        val alertStore = SosAlertStore(context.applicationContext)
        val borrowedStore = BorrowedStore(context.applicationContext)
        runCatching { alertStore.backfillHistory(borrowedStore.loadReceived()) }
        alertStore.historyRecords().size
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
            .clickable { open = true },
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("消息与 SOS 记录"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (counts > 0) {
                        L10n.tp(L10n.t("已处理 SOS "), (counts), L10n.t(" 条，点这里重新查看详情与轨迹；")) +
                            L10n.t("已读消息也可回看")
                    } else {
                        L10n.t("处理过的 SOS 与已读消息在这里重新查看")
                    },
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
                )
            }
            Text(
                text = L10n.t("点这里进入 ›"),
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = AppColors.accentDark,
            )
        }
    }

    if (open) {
        MessageSosHistoryDialog(
            onClose = {
                open = false
                refreshNonce += 1
            },
        )
    }
}

private data class HistoryChatRow(
    val groupName: String,
    val message: GroupChatMessage,
    val mine: Boolean,
)

@Composable
private fun MessageSosHistoryDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val borrowedStore = remember(context) {
        BorrowedStore(context.applicationContext)
    }
    val alertStore = remember(context) {
        SosAlertStore(context.applicationContext)
    }
    val chatStore = remember(context) {
        GroupChatStore(context.applicationContext)
    }
    val chatClient = remember(context) {
        GroupChatClient(context.applicationContext)
    }
    val myDeviceId = remember(context) {
        runCatching { chatClient.myDeviceId() }.getOrNull()
    }

    var handled by remember { mutableStateOf<List<SosHistoryRecord>>(emptyList()) }
    var readUnhandled by remember { mutableStateOf<List<BorrowedEvent>>(emptyList()) }
    var chatRows by remember { mutableStateOf<List<HistoryChatRow>>(emptyList()) }
    var unreadChatCount by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<SosHistoryRecord?>(null) }
    var selectedUnhandled by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<BorrowedEvent?>(null) }
    var groupNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun reload() {
        runCatching { alertStore.backfillHistory(borrowedStore.loadReceived()) }
        handled = alertStore.historyRecords()
        val dismissed = alertStore.dismissedIds()
        val read = alertStore.readIds()
        val handledKeys = handled.map { it.event.sosKey() }.toSet()
        readUnhandled = borrowedStore.loadReceived()
            .filter {
                it.kind == BorrowedEventKind.SOS &&
                    it.sosKey() !in dismissed && it.id !in dismissed &&
                    it.sosKey() !in handledKeys &&
                    (it.sosKey() in read || it.id in read)
            }
            .distinctBy { it.sosKey() }
            .sortedByDescending { it.createdAtMs }
        val rows = mutableListOf<HistoryChatRow>()
        var unread = 0
        for (groupId in chatStore.knownGroupIds()) {
            val readSeq = chatStore.readSeq(groupId)
            for (message in chatStore.loadMessages(groupId)) {
                val mine = message.isMine(myDeviceId)
                when {
                    mine || (message.seq in 1..readSeq &&
                        message.state == ChatSendState.SENT) ->
                        rows += HistoryChatRow(
                            groupName = groupNames[groupId]
                                ?: L10n.tp(L10n.t("群组 "), (groupId.takeLast(6))),
                            message = message,
                            mine = mine,
                        )
                    // 未读与群聊徽标同一口径（seq>已读水位）：
                    // seq=0 的旧消息不冒充未读，查看后不复活。
                    message.state == ChatSendState.SENT &&
                        message.seq > readSeq -> unread += 1
                }
            }
        }
        chatRows = rows
            .sortedByDescending { it.message.createdAtMs }
            .take(30)
        unreadChatCount = unread
    }

    LaunchedEffect(Unit) {
        reload()
        when (val result = chatClient.listGroups()) {
            is GroupChatResult.Success -> {
                groupNames = result.data.associate { it.groupId to it.name }
                reload()
            }
            is GroupChatResult.Failed -> Unit
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(L10n.t("← 返回"), fontSize = 15.sp) }
                Text(
                    text = L10n.t("消息与 SOS 记录"),
                    style = MaterialTheme.typography.h6.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = L10n.t("已处理 SOS 的弹窗已消失，内容保存在这里可重新查看；") +
                    L10n.t("在这里查看不会让提醒再次弹出。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            )

            Spacer(Modifier.height(16.dp))
            HistorySectionTitle(L10n.tp(L10n.t("已处理 SOS（"), (handled.size), L10n.t(" 条）")))
            if (handled.isEmpty()) {
                HistoryEmptyText(
                    L10n.t("还没有已处理的 SOS。主页 SOS 详情里点「已处理，") +
                        L10n.t("不再显示」后，那条求助会出现在这里。"),
                )
            } else {
                handled.forEach { record ->
                    HistorySosRow(
                        event = record.event,
                        statusText = if (record.handledAtMs > 0L) {
                            L10n.tp(L10n.t("已处理 · "), (formatSosTime(record.handledAtMs)))
                        } else {
                            L10n.t("已处理 · 旧记录，处理时间未知")
                        },
                        groupText = record.groupNames
                            .takeIf { it.isNotEmpty() }
                            ?.joinToString("、") { "「$it」" },
                        onClick = {
                            selected = record
                            selectedUnhandled = false
                        },
                        onDelete = { deleting = record.event },
                    )
                }
            }

            if (readUnhandled.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                HistorySectionTitle(L10n.tp(L10n.t("已读但未处理 SOS（"), (readUnhandled.size), L10n.t(" 条）")))
                Text(
                    text = L10n.t("这些求助你看过但还没确认关闭/处理，主页红卡仍在提醒；") +
                        L10n.t("点开确认后移到已处理记录，下次登录不再提醒。"),
                    style = MaterialTheme.typography.body2,
                    color = AppColors.roseStrong,
                )
                readUnhandled.forEach { event ->
                    HistorySosRow(
                        event = event,
                        statusText = L10n.t("已读未处理"),
                        groupText = event.groupName
                            ?.takeIf { it.isNotBlank() }
                            ?.let { "「$it」" },
                        onDelete = { deleting = event },
                        onClick = {
                            selectedUnhandled = true
                            selected = SosHistoryRecord(
                                event = event,
                                handledAtMs = 0L,
                                groupNames = listOfNotNull(event.groupName),
                                copyEventIds = listOf(event.id),
                            )
                        },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            HistorySectionTitle(L10n.tp(L10n.t("已读消息记录（最近 "), (chatRows.size), L10n.t(" 条）")))
            if (unreadChatCount > 0) {
                Text(
                    text = L10n.tp(L10n.t("另有 "), (unreadChatCount), L10n.t(" 条未读消息不在这里展开，")) +
                        L10n.t("请到群聊里查看，查看后未读数字清零。"),
                    style = MaterialTheme.typography.body2,
                    color = AppColors.roseStrong,
                )
                Spacer(Modifier.height(4.dp))
            }
            if (chatRows.isEmpty()) {
                HistoryEmptyText(L10n.t("还没有已读的群聊消息记录。"))
            } else {
                chatRows.forEach { row ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                    ) {
                        Text(
                            text = "${row.groupName} · " +
                                if (row.mine) {
                                    L10n.t("我")
                                } else {
                                    row.message.senderName
                                } +
                                " · ${formatSosTime(row.message.createdAtMs)}",
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.72f),
                        )
                        Text(
                            text = row.message.text,
                            style = MaterialTheme.typography.body1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    deleting?.let { event ->
        androidx.compose.material.AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(L10n.t("删除这条 SOS 记录？")) },
            text = {
                Text(
                    L10n.t("将删除本机这条 SOS 记录与历史归档，删后不能恢复；") +
                        L10n.t("不会撤回对方已经发出的求助，也不会让提醒再次弹出。"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val ids = listOfNotNull(event.id, event.sosId)
                    alertStore.markDismissed(ids)
                    alertStore.deleteHistory(ids)
                    borrowedStore.deleteReceivedEvent(event.id, event.groupId)
                    deleting = null
                    if (selected?.event?.id == event.id) selected = null
                    reload()
                }) {
                    Text(L10n.t("确定删除"), color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(L10n.t("取消")) }
            },
        )
    }

    selected?.let { record ->
        SosHistoryDetail(
            record = record,
            onClose = { selected = null },
            onDismissSos = if (selectedUnhandled) {
                {
                    val copies = borrowedStore.loadReceived()
                        .filter { it.sosKey() == record.event.sosKey() }
                    alertStore.archiveHandled(
                        copies.ifEmpty { listOf(record.event) },
                    )
                    alertStore.markDismissed(
                        copies.map { it.id } +
                            record.event.sosKey() + record.event.id,
                    )
                    BorrowedNotifier.cancelReceivedSos(
                        context.applicationContext, copies,
                    )
                    selected = null
                    selectedUnhandled = false
                    reload()
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun HistorySectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.subtitle1.copy(
            fontWeight = FontWeight.Bold,
        ),
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun HistoryEmptyText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.body2,
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
    )
}

@Composable
private fun HistorySosRow(
    event: BorrowedEvent,
    statusText: String,
    groupText: String?,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        elevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = L10n.tp((sosSenderName(event)), L10n.t(" 发出求助")),
                    style = MaterialTheme.typography.body1.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onClick,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(L10n.t("查看")) }
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(L10n.t("删除"), color = MaterialTheme.colors.error)
                }
            }
            Text(
                text = L10n.tp(L10n.t("求助时间 "), (formatSosTime(event.createdAtMs)), " · ", (statusText)) +
                    (groupText?.let { L10n.tp(L10n.t(" · 来自群组"), (it)) } ?: ""),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            )
            // 历史 SOS 坐标长按复制纯坐标；没带位置时不复制文案。
            CopyableText(
                text = L10n.t("位置：") + if (event.lat != null && event.lng != null) {
                    formatCoords(event.lat, event.lng)
                } else {
                    L10n.t("求助时没带位置")
                } + L10n.t(" · 电量：") +
                    (event.batteryPercent?.let { "$it%" } ?: L10n.t("未知")),
                copyText = if (event.lat != null && event.lng != null) {
                    formatCoords(event.lat, event.lng)
                } else {
                    ""
                },
                copyLabel = L10n.t("经纬度"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            )
        }
    }
}

/**
 * 历史 SOS 详情：复用主页详情组件（地图/轨迹/导航），
 * 历史模式不显示「已处理」；轨迹打开时向 relay 拉一轮
 * 全量分页，拉不到如实明示并保留求助时位置。
 */
@Composable
internal fun SosHistoryDetail(
    record: SosHistoryRecord,
    onClose: () -> Unit,
    onDismissSos: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val event = record.event
    val trackClient = remember(context) {
        SosTrackClient(context.applicationContext)
    }
    var trackPoints by remember(event.sosKey()) {
        mutableStateOf<List<SosTrackPoint>>(emptyList())
    }
    var trackEnded by remember(event.sosKey()) { mutableStateOf(false) }
    var trackStatus by remember(event.sosKey()) {
        mutableStateOf<String?>(null)
    }
    var trackBattery by remember(event.sosKey()) {
        mutableStateOf<Int?>(null)
    }
    var trackError by remember(event.sosKey()) {
        mutableStateOf<String?>(null)
    }
    var trackUpdatedAtMs by remember(event.sosKey()) {
        mutableStateOf<Long?>(null)
    }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var navMessage by remember(event.sosKey()) {
        mutableStateOf<String?>(null)
    }

    LaunchedEffect(event.sosKey(), refreshNonce) {
        var after = 0L
        var points = emptyList<SosTrackPoint>()
        repeat(10) {
            when (val result = trackClient.fetchTrack(
                event.sosKey(), after, event.groupId,
            )) {
                is GroupEventResult.Success -> {
                    val page = result.data
                    points = SosTrackParser.mergePoints(points, page.points)
                    trackPoints = points
                    trackEnded = page.ended
                    trackStatus = page.status
                    page.latestBatteryPercent?.let { trackBattery = it }
                    trackError = null
                    trackUpdatedAtMs = System.currentTimeMillis()
                    val next = page.nextAfter
                    if (!page.hasMore || next == null || next <= after ||
                        page.points.isEmpty()
                    ) {
                        return@LaunchedEffect
                    }
                    after = next
                }
                is GroupEventResult.Failed -> {
                    trackError = result.message
                    return@LaunchedEffect
                }
            }
        }
    }

    val latestPoint = trackPoints.lastOrNull()
    SosDetailDialog(
        event = event,
        allSos = listOf(event),
        readIds = setOf(event.sosKey(), event.id),
        trackPoints = trackPoints,
        ended = trackEnded,
        status = trackStatus,
        batteryPercent = trackBattery ?: latestPoint?.batteryPercent
            ?: event.batteryPercent,
        trackError = trackError,
        trackUpdatedAtMs = trackUpdatedAtMs,
        navMessage = navMessage,
        nowMs = System.currentTimeMillis(),
        onSelect = {},
        onNavigate = {
            val lat = latestPoint?.lat ?: event.lat
            val lng = latestPoint?.lng ?: event.lng
            navMessage = if (lat == null || lng == null) {
                L10n.t("这条 SOS 没有位置，暂时没法导航。")
            } else {
                val result = navigateToPeerInAmap(
                    context = context,
                    marker = PeerMapMarker(
                        markerId = "sos-history-${event.sosKey()}",
                        deviceId = event.senderDeviceId ?: "",
                        title = L10n.tp((sosSenderName(event)), L10n.t(" SOS位置")),
                        lat = lat,
                        lng = lng,
                        accuracyMeters = latestPoint?.accuracyMeters
                            ?: event.accuracyMeters,
                        capturedAtMs = latestPoint?.capturedAtMs
                            ?: event.createdAtMs,
                    ),
                    myLocationWgs = null,
                )
                when (result) {
                    AmapNavResult.AMAP_NAVI ->
                        L10n.t("已打开高德导航，终点是这条 SOS 的最新位置。")
                    AmapNavResult.AMAP_ROUTE ->
                        L10n.t("已打开高德路线规划，终点是这条 SOS 的最新位置。")
                    AmapNavResult.AMAP_WEB ->
                        L10n.t("没装高德 App，已打开高德网页导航。")
                    AmapNavResult.SYSTEM_CHOOSER ->
                        L10n.t("已打开系统地图选择，请选一个地图导航。")
                    AmapNavResult.FAILED ->
                        L10n.t("没能打开地图导航，请检查手机里有没有地图 App。")
                }
            }
        },
        onRefreshTrack = { refreshNonce += 1 },
        onDismissSos = onDismissSos,
        onClose = onClose,
        onConfirmClose = onDismissSos,
    )
}
