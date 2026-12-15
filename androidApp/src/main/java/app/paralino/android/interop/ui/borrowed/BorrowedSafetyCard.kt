package app.paralino.android.interop.ui.borrowed

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.paralino.android.interop.borrowed.BorrowedEvent
import app.paralino.android.interop.borrowed.BorrowedEventKind
import app.paralino.android.interop.borrowed.BorrowedNotifier
import app.paralino.android.interop.borrowed.BorrowedStore
import app.paralino.android.interop.borrowed.FencePayload
import app.paralino.android.interop.borrowed.GeoTrack
import app.paralino.android.interop.borrowed.GeofenceEngine
import app.paralino.android.interop.borrowed.GroupEventReceiver
import app.paralino.android.interop.borrowed.PlaceFence
import app.paralino.android.interop.borrowed.SosTrackController
import app.paralino.android.interop.borrowed.TrackRecorder
import app.paralino.android.interop.borrowed.TrackSession
import app.paralino.android.interop.borrowed.TrackPoint
import app.paralino.android.interop.extras.DeviceStatusProvider
import app.paralino.android.interop.extras.DeviceStatusSnapshot
import app.paralino.android.interop.parity.ParityClient
import app.paralino.android.interop.parity.ParityDeviceStatus
import app.paralino.android.interop.parity.ParityKind
import app.paralino.android.interop.parity.ParityResult
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 第二十七阶段 G 入口卡片：轨迹回放 / 围栏到达离开 / 设备状态 / SOS /
 * 到达提醒。嵌在原「更多功能」页（FeatureParityScreen），白玉嫩粉样式
 * 与原页一致。来源与许可见 BORROWED_IDEAS.md，均为概念借鉴后自研。
 *
 * 同意门禁：只用本机自己的位置；位置共享开启时自动记录轨迹
 * （默认开、本卡可关，常驻通知+本卡状态明示，共享没开不记），
 * 手动记录由本机用户点开；SOS 要二次确认，确认即同意自动开启
 * 实时轨迹记录并同步给群组成员，直到点「结束 SOS」才停止
 * （SosTrackController，本卡明示进行中/已同步点数/结束按钮）。
 * 事件先落本机发件箱，再经
 * relay 群事件信箱投递给群组成员（GroupEventReceiver 轮询加
 * WebSocket 双通道收取）；服务器确认前文案如实写「待投递」。
 */
@SuppressLint("MissingPermission")
@Composable
fun BorrowedSafetyCard(
    groupId: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = remember(context) { BorrowedStore(context.applicationContext) }
    val parityClient = remember(context) { ParityClient(context.applicationContext) }
    val scope = rememberCoroutineScope()

    var fences by remember { mutableStateOf<List<PlaceFence>>(emptyList()) }
    var presence by remember {
        mutableStateOf<Map<String, GeofenceEngine.Presence>>(emptyMap())
    }
    var sessions by remember { mutableStateOf<List<TrackSession>>(emptyList()) }
    var autoTrack by remember { mutableStateOf(store.autoTrackEnabled()) }
    var sampleIntervalSec by remember {
        mutableStateOf(store.trackSampleIntervalSec())
    }
    var viewingSession by remember { mutableStateOf<TrackSession?>(null) }
    var deletingSession by remember { mutableStateOf<TrackSession?>(null) }
    var confirmClearAllTracks by remember { mutableStateOf(false) }
    val recorderState by TrackRecorder.state.collectAsState()
    val sosUiState by SosTrackController.state.collectAsState()
    val sosTrack = sosUiState?.track
    var events by remember { mutableStateOf<List<BorrowedEvent>>(emptyList()) }
    var receivedEvents by remember {
        mutableStateOf<List<BorrowedEvent>>(emptyList())
    }
    var message by remember { mutableStateOf<String?>(null) }
    var showSosConfirm by remember { mutableStateOf(false) }
    var deviceStatus by remember {
        mutableStateOf<DeviceStatusSnapshot?>(null)
    }
    var groupStatuses by remember {
        mutableStateOf<List<ParityDeviceStatus>>(emptyList())
    }
    var pendingAction by remember { mutableStateOf<String?>(null) }

    fun refreshLocal() {
        sessions = store.loadTrackSessions()
        events = store.loadEvents()
        receivedEvents = store.loadReceived()
        presence = store.loadFencePresence()
    }

    // 把发件箱投递到全部已加入群组信箱并拉一轮家人动态，
    // 完成后刷新列表。onDone 收到逐群投递报告，供 SOS/到达
    // 文案如实汇报（全送达/部分/无群组/失败原因，不冒充）。
    fun syncMailbox(
        onDone: ((app.paralino.android.interop.borrowed.OutboxReport) -> Unit)? = null,
    ) {
        scope.launch {
            val report = runCatching {
                GroupEventReceiver.flushOutbox(context.applicationContext)
            }.getOrElse {
                app.paralino.android.interop.borrowed.OutboxReport(
                    groupsKnown = false,
                    totalGroups = 0,
                    failureMessage = "投递时出错，请检查网络后重试",
                )
            }
            runCatching {
                GroupEventReceiver.syncOnce(context.applicationContext)
            }
            refreshLocal()
            onDone?.invoke(report)
        }
    }

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun lastKnownPoint(): TrackPoint? {
        if (!hasLocationPermission()) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager ?: return null
        val location = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time } ?: return null
        return location.toTrackPoint().copy(
            batteryPercent = deviceStatus?.batteryPercent
                ?.takeIf { it in 0..100 },
        )
    }

    fun evaluateFences(point: TrackPoint) {
        if (fences.isEmpty()) return
        val previous = store.loadFencePresence()
        val transitions = GeofenceEngine.evaluateAll(fences, point, previous)
        val nextPresence = previous.toMutableMap()
        val battery = deviceStatus?.batteryPercent?.takeIf { it in 0..100 }
        var newEvents = 0
        val newEventIds = mutableListOf<String>()
        transitions.forEach { transition ->
            if (transition.presence != GeofenceEngine.Presence.UNKNOWN) {
                nextPresence[transition.fence.recordId] = transition.presence
            }
            val event = GeofenceEngine.eventFor(
                transition = transition,
                point = point,
                batteryPercent = battery,
                nowMs = System.currentTimeMillis(),
                eventId = store.newEventId(),
            )
            if (event != null) {
                store.appendEvent(event)
                BorrowedNotifier.notifyEvent(context, event)
                newEvents += 1
                newEventIds += event.id
            }
        }
        store.saveFencePresence(nextPresence)
        presence = nextPresence
        if (newEvents > 0) {
            events = store.loadEvents()
            message = "检测到 $newEvents 条到达/离开事件，正在投递给群组成员…"
            syncMailbox { report ->
                val firstId = newEventIds.firstOrNull().orEmpty()
                message = report.userMessage(firstId, "到达/离开事件")
            }
        }
    }

    fun startRecording() {
        if (!hasLocationPermission()) {
            pendingAction = "record"
            return
        }
        if (TrackRecorder.startManual(context.applicationContext)) {
            message = "正在手动记录我的轨迹（只存本机），" +
                "通知栏会常驻显示；点「停止手动记录」即停。"
        } else {
            message = "轨迹没有开始记录：请确认定位权限与定位开关。"
        }
        refreshLocal()
    }

    fun checkNow() {
        if (!hasLocationPermission()) {
            pendingAction = "check"
            return
        }
        val point = lastKnownPoint()
        if (point == null) {
            message = "暂时取不到本机位置：请确认定位开关已打开，到窗边再试。"
            return
        }
        evaluateFences(point)
        refreshLocal()
        if (fences.isEmpty()) {
            message = "还没有可检测的地点：先在上面「地点围栏」里添加家/公司等地点。"
        } else if (message == null || message!!.startsWith("暂时")) {
            message = "已按当前位置检测 ${fences.size} 个地点。"
        }
    }

    fun sendSos() {
        val point = lastKnownPoint()
        // sosId 与事件 id 相同：接收方按事件 id 拉轨迹
        // （GET /group/sos/track?sosId=<事件id>），两边天然对齐，
        // 不依赖服务器再做一层 sosId 映射。
        val sosId = store.newEventId()
        val event = BorrowedEvent(
            id = sosId,
            kind = BorrowedEventKind.SOS,
            sosId = sosId,
            lat = point?.lat,
            lng = point?.lng,
            accuracyMeters = point?.accuracyMeters?.takeIf { it > 0f },
            batteryPercent = deviceStatus?.batteryPercent
                ?.takeIf { it in 0..100 },
            createdAtMs = System.currentTimeMillis(),
            delivered = false,
        )
        store.appendEvent(event)
        BorrowedNotifier.notifyEvent(context, event)
        // 确认发出即自动开启实时轨迹记录并同步（同意文案在确认框
        // 与下方 SOS 区明示）；点「结束 SOS」才停止。
        SosTrackController.start(
            context.applicationContext, sosId, groupId,
        )
        events = store.loadEvents()
        message = if (point == null) {
            "SOS 已记录在本机（没取到位置），正在投递给群组成员；" +
                "实时轨迹记录已开启，取到位置后自动同步。" +
                "请同时用电话或微信联系家人，不要只等这个按钮。"
        } else {
            "SOS 已记录在本机（含当前位置），正在投递给群组成员；" +
                "实时轨迹记录已开启并同步中，点下方「结束 SOS」停止。" +
                "请同时用电话或微信联系家人，不要只等这个按钮。"
        }
        syncMailbox { report ->
            val alreadyDelivered = store.loadEvents()
                .firstOrNull { it.id == event.id }?.delivered == true
            message = report.userMessage(
                event.id, "SOS", alreadyDelivered,
            ) + "实时轨迹同步中，点下方「结束 SOS」停止记录与同步。" +
                "紧急情况请同时打电话或发微信给家人。"
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val action = pendingAction
        pendingAction = null
        if (grants.values.any { it }) {
            when (action) {
                "record" -> startRecording()
                "check" -> checkNow()
                "sos" -> showSosConfirm = true
            }
        } else {
            message = "没有定位权限就不能记录轨迹/检测围栏；" +
                "不允许也可以继续用其他功能。"
            if (action == "sos") showSosConfirm = true
        }
    }

    fun requestPermissionsThen(action: String) {
        pendingAction = action
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.POST_NOTIFICATIONS
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    LaunchedEffect(groupId) {
        // 启动信箱接收器（轮询加 WebSocket，进程内一份）并立即
        // 同步一轮：投递发件箱、补收离线期间的家人事件。
        GroupEventReceiver.start(context.applicationContext)
        TrackRecorder.start(context.applicationContext)
        // 未结束的 SOS（进程重启/重开页面）恢复记录与同步状态展示。
        SosTrackController.resumeIfActive(context.applicationContext)
        autoTrack = store.autoTrackEnabled()
        sampleIntervalSec = store.trackSampleIntervalSec()
        refreshLocal()
        syncMailbox()
        deviceStatus = runCatching {
            DeviceStatusProvider.snapshot(context.applicationContext)
        }.getOrNull()
        val loaded = mutableListOf<PlaceFence>()
        val personal = parityClient.listRecords(ParityKind.PLACE, "personal")
        if (personal is ParityResult.Success) {
            loaded += personal.data.mapNotNull { FencePayload.fromRecord(it) }
        }
        if (groupId != null) {
            val group = parityClient.listRecords(
                ParityKind.PLACE, "group", groupId,
            )
            if (group is ParityResult.Success) {
                loaded += group.data.mapNotNull { FencePayload.fromRecord(it) }
            }
            val statuses = parityClient.deviceStatuses(groupId)
            if (statuses is ParityResult.Success) {
                groupStatuses = statuses.data
            }
        }
        val serverFences = loaded.distinctBy { it.recordId }
        // 本机缓存里断网建/改、还没同步到 relay 的围栏保留展示并参与判定；
        // 服务器已有的以服务器为准，随后回写本机缓存供共享期间判定。
        val pendingLocal = store.loadLocalFences().filter { local ->
            local.pendingSync &&
                serverFences.none { it.recordId == local.recordId }
        }
        fences = serverFences + pendingLocal
        store.saveLocalFences(fences)
    }

    if (showSosConfirm) {
        AlertDialog(
            onDismissRequest = { showSosConfirm = false },
            title = { Text("发出 SOS 求助？") },
            text = {
                Text(
                    "会把你当前的位置和电量发到你加入的全部群组的信箱，" +
                        "通知全部群组成员（不用选群）。" +
                        "确认发出即表示同意：从现在起自动记录你的实时轨迹" +
                        "（位置、速度、海拔、电量）并同步给群组成员，" +
                        "直到你点「结束 SOS」才停止记录和同步；" +
                        "已同步出去的轨迹对方已经能看到，结束不会撤回。" +
                        "紧急情况请同时打电话或发微信给家人，不要只等这个按钮。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showSosConfirm = false
                    sendSos()
                }) { Text("确认发出 SOS", color = AppColors.roseStrong) }
            },
            dismissButton = {
                TextButton(onClick = { showSosConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }

    viewingSession?.let { session ->
        TrackMapDialog(
            session = session,
            onDismiss = { viewingSession = null },
            onDeleteRequest = {
                viewingSession = null
                deletingSession = session
            },
        )
    }
    deletingSession?.let { session ->
        AlertDialog(
            onDismissRequest = { deletingSession = null },
            title = { Text("删除这段轨迹？") },
            text = {
                Text(
                    "将删除 ${formatTime(session.startedAtMs)} 的一段轨迹" +
                        "（${session.points.size} 个点），删后不能恢复。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.deleteTrackSession(session.id)
                    TrackRecorder.onTracksChangedExternally(
                        context.applicationContext,
                    )
                    deletingSession = null
                    refreshLocal()
                    message = "这段轨迹已删除。"
                }) {
                    Text("确定删除", color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingSession = null }) {
                    Text("取消")
                }
            },
        )
    }
    if (confirmClearAllTracks) {
        AlertDialog(
            onDismissRequest = { confirmClearAllTracks = false },
            title = { Text("删除全部轨迹？") },
            text = {
                Text(
                    "将删除本机全部 ${sessions.size} 段轨迹，删后不能恢复。" +
                        "正在记录的段也会一并清除。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    TrackRecorder.stopManual()
                    store.clearTrack()
                    TrackRecorder.onTracksChangedExternally(
                        context.applicationContext,
                    )
                    confirmClearAllTracks = false
                    refreshLocal()
                    message = "本机全部轨迹已删除。"
                }) {
                    Text("确定全部删除", color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAllTracks = false }) {
                    Text("取消")
                }
            },
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = 2.dp,
        backgroundColor = MaterialTheme.colors.surface,
    ) {
        Column(
            modifier = Modifier
                .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
                .padding(16.dp),
        ) {
            Text(
                "安全与轨迹",
                style = MaterialTheme.typography.subtitle1
                    .copy(fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "轨迹记录与回放、到达/离开提醒、设备状态和 SOS。" +
                    "只用你自己的位置：位置共享开启时自动记录轨迹" +
                    "（默认开，下面可关；记录时通知栏常驻明示），" +
                    "轨迹只存本机，唯一例外是 SOS：确认发出后实时轨迹" +
                    "同步给群组成员，点「结束 SOS」才停。到达/SOS 事件" +
                    "经群组信箱通知成员，还没投递成功的会如实显示「待投递」。",
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            )
            message?.let { text ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text,
                    style = MaterialTheme.typography.body2,
                    color = AppColors.accentDark,
                )
            }

            // ---------------- 设备状态 ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle("设备状态（电量 / 网络）")
            Text(
                deviceStatus?.summaryText() ?: "正在读取本机状态…",
                style = MaterialTheme.typography.body2,
            )
            groupStatuses.forEach { status ->
                Text(
                    "· 成员 ${status.deviceId.take(12)}：" +
                        "电量 ${status.batteryLevel?.let { "$it%" } ?: "未知"}" +
                        (if (status.isCharging == true) " · 充电中" else "") +
                        " · 网络 ${status.network ?: "未知"}" +
                        (if (status.lowBattery) " · 电量低" else ""),
                    style = MaterialTheme.typography.body2,
                )
            }
            Row {
                OutlinedButton(
                    onClick = {
                        deviceStatus = runCatching {
                            DeviceStatusProvider.snapshot(
                                context.applicationContext,
                            )
                        }.getOrNull()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("刷新本机状态") }
                Spacer(Modifier.padding(horizontal = 4.dp))
                OutlinedButton(
                    onClick = {
                        val snapshot = deviceStatus
                        if (snapshot == null) {
                            message = "还没读到本机状态，请先点「刷新本机状态」。"
                        } else {
                            scope.launch {
                                when (
                                    val result = parityClient.reportDeviceStatus(
                                        batteryLevel = snapshot.batteryPercent
                                            .takeIf { it in 0..100 },
                                        isCharging = snapshot.charging,
                                        statusType = "ACTIVE",
                                        network = snapshot.networkText,
                                    )
                                ) {
                                    is ParityResult.Success ->
                                        message = "设备状态已上报到自己的服务器，" +
                                            "群组成员能看到电量和网络。"
                                    is ParityResult.Failed ->
                                        message = result.message
                                }
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("上报到群组") }
            }

            // ---------------- 轨迹记录 ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle("我的轨迹记录")
            // 正在记录必须明示：状态行 + 常驻通知，绝不静默。
            Text(
                recorderState.statusText(),
                style = MaterialTheme.typography.body2,
                color = if (recorderState.recording) {
                    AppColors.accentDark
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
                },
                fontWeight = if (recorderState.recording) {
                    FontWeight.Bold
                } else {
                    FontWeight.Normal
                },
            )
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(
                    "位置共享时自动记录轨迹（默认开）",
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = autoTrack,
                    onCheckedChange = { enabled ->
                        autoTrack = enabled
                        store.setAutoTrackEnabled(enabled)
                        TrackRecorder.onAutoTrackSettingChanged(
                            context.applicationContext,
                        )
                        message = if (enabled) {
                            "已开启：位置共享开启时自动记录轨迹，" +
                                "记录时通知栏常驻明示，只存本机。"
                        } else {
                            "已关闭自动记录：位置共享时也不再记录轨迹；" +
                                "手动记录仍可点开。"
                        }
                        refreshLocal()
                    },
                )
            }
            Text(
                "采样间隔（越短越细、越耗电）",
                style = MaterialTheme.typography.body2,
            )
            Row {
                listOf(5, 10, 30, 60).forEach { seconds ->
                    val selected = sampleIntervalSec == seconds
                    OutlinedButton(
                        onClick = {
                            sampleIntervalSec = seconds
                            store.setTrackSampleIntervalSec(seconds)
                            message = "采样间隔已改为 $seconds 秒" +
                                "（下次开始记录时生效）。"
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .padding(horizontal = 2.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = androidx.compose.material.ButtonDefaults
                            .outlinedButtonColors(
                                backgroundColor = if (selected) {
                                    AppColors.accent.copy(alpha = 0.25f)
                                } else {
                                    Color.Transparent
                                },
                            ),
                    ) { Text("$seconds 秒") }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (sessions.isEmpty()) {
                Text(
                    "还没有轨迹。开启位置共享后会自动记录；" +
                        "也可以点下面「开始手动记录」走一段。轨迹只存本机。",
                    style = MaterialTheme.typography.body2,
                )
            } else {
                sessions.sortedByDescending { it.startedAtMs }
                    .take(20)
                    .forEach { session ->
                        Row(
                            verticalAlignment =
                                androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${formatTime(session.startedAtMs)} · " +
                                        session.sourceText() +
                                        if (session.isOpen) " · 正在记录" else "",
                                    style = MaterialTheme.typography.body2
                                        .copy(fontWeight = FontWeight.Bold),
                                )
                                Text(
                                    "里程 " + GeoTrack.humanDistance(
                                        session.distanceMeters,
                                    ) + " · 时长 " + GeoTrack.humanDuration(
                                        session.durationMs,
                                    ) + " · ${session.points.size} 个点",
                                    style = MaterialTheme.typography.body2,
                                )
                            }
                            TextButton(
                                onClick = { viewingSession = session },
                            ) { Text("看地图") }
                            TextButton(
                                onClick = { deletingSession = session },
                            ) {
                                Text(
                                    "删除",
                                    color = MaterialTheme.colors.error,
                                )
                            }
                        }
                    }
                if (sessions.size > 20) {
                    Text(
                        "只显示最近 20 段，共 ${sessions.size} 段" +
                            "（最多保留 60 段，超限自动删最旧）。",
                        style = MaterialTheme.typography.body2,
                    )
                }
                TextButton(onClick = { confirmClearAllTracks = true }) {
                    Text(
                        "删除全部轨迹",
                        color = MaterialTheme.colors.error,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val manualRecording = recorderState.recording &&
                recorderState.source ==
                app.paralino.android.interop.borrowed.TrackSource.MANUAL
            val sosRecording = sosTrack != null && !sosTrack.pendingEnd
            Button(
                enabled = !sosRecording,
                onClick = {
                    if (manualRecording) {
                        TrackRecorder.stopManual()
                        message = "已停止手动记录轨迹。"
                        refreshLocal()
                    } else if (hasLocationPermission()) {
                        startRecording()
                    } else {
                        requestPermissionsThen("record")
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    when {
                        sosRecording -> "SOS 实时轨迹记录中（下方可结束）"
                        manualRecording -> "停止手动记录"
                        else -> "开始手动记录我的轨迹"
                    },
                )
            }

            // ---------------- 围栏 / 到达提醒 ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle("到达 / 离开提醒")
            if (fences.isEmpty()) {
                Text(
                    "还没有可检测的地点。先在上面「地点围栏」在地图上" +
                        "标记或手画家、公司等地点，再回来点「立即检测」；" +
                        "位置共享/记录轨迹期间会自动检测进出。",
                    style = MaterialTheme.typography.body2,
                )
            } else {
                fences.forEach { fence ->
                    val stateText = when (presence[fence.recordId]) {
                        GeofenceEngine.Presence.INSIDE -> "在范围内"
                        GeofenceEngine.Presence.OUTSIDE -> "不在范围内"
                        else -> "还没检测"
                    }
                    Text(
                        "· ${fence.name}（${fence.shapeText()}）$stateText" +
                            (if (fence.isArrivalPlace) " · 到达提醒地点" else "") +
                            (if (!fence.enabled) " · 已关闭" else "") +
                            (if (fence.pendingSync) {
                                " · 待同步到服务器"
                            } else {
                                ""
                            }),
                        style = MaterialTheme.typography.body2,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    if (hasLocationPermission()) {
                        checkNow()
                    } else {
                        requestPermissionsThen("check")
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("立即检测我是否到达") }

            // ---------------- SOS ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle("SOS 求助")
            val activeSos = sosTrack
            if (activeSos == null) {
                Text(
                    "遇到紧急情况点下面按钮并确认，会把当前位置和电量" +
                        "发到群组信箱通知成员，并自动开启实时轨迹记录、" +
                        "同步给群组成员，直到你点「结束 SOS」才停止" +
                        "记录和同步；已同步的轨迹结束不会撤回。" +
                        "紧急情况请同时打电话或发微信给家人。",
                    style = MaterialTheme.typography.body2,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (hasLocationPermission()) {
                            showSosConfirm = true
                        } else {
                            requestPermissionsThen("sos")
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(AppColors.roseStrong),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = AppColors.roseStrong,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        "SOS 求助",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else if (!activeSos.pendingEnd) {
                // SOS 进行中：状态、已同步点数、结束按钮必须明示。
                Text(
                    "SOS 进行中 · 开始于 ${formatTime(activeSos.startedAtMs)}",
                    style = MaterialTheme.typography.body1
                        .copy(fontWeight = FontWeight.Bold),
                    color = AppColors.roseStrong,
                )
                val sosSegmentPoints = if (
                    recorderState.source ==
                    app.paralino.android.interop.borrowed.TrackSource.SOS
                ) {
                    recorderState.pointCount
                } else {
                    0
                }
                Text(
                    "实时轨迹记录中：本段已记录 $sosSegmentPoints 个点，" +
                        "已同步 ${activeSos.syncedPointCount} 个点给群组成员" +
                        if (sosUiState?.syncing == true) "（正在同步…）" else "。",
                    style = MaterialTheme.typography.body2,
                )
                if (!recorderState.recording ||
                    recorderState.source !=
                    app.paralino.android.interop.borrowed.TrackSource.SOS
                ) {
                    Text(
                        "轨迹还没有开始记录：请确认定位权限与定位开关，" +
                            "授权后会自动开始记录并同步。",
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
                activeSos.lastError?.let { error ->
                    Text(
                        "同步暂未成功：$error。轨迹先存本机，联网后自动补传。",
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
                Text(
                    "停止规则：点下面「结束 SOS」立即停止记录；" +
                        "剩余轨迹点同步完后通知群组结束。" +
                        "已同步出去的轨迹对方已经能看到，结束不会撤回。",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.72f),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        SosTrackController.end(
                            context.applicationContext,
                        )
                        message = "已停止 SOS 实时轨迹记录，正在把剩余" +
                            "轨迹同步完并通知群组结束…"
                        refreshLocal()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(AppColors.roseStrong),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = AppColors.roseStrong,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        "结束 SOS（停止记录与同步）",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else {
                // 已点结束：记录已停，补传与结束通知确认前如实展示。
                Text(
                    "SOS 已停止记录，正在收尾同步",
                    style = MaterialTheme.typography.body1
                        .copy(fontWeight = FontWeight.Bold),
                    color = AppColors.accentDark,
                )
                Text(
                    "已同步 ${activeSos.syncedPointCount} 个轨迹点" +
                        "（共记录约 ${activeSos.recordedPointCount} 个点）；" +
                        "剩余点补传完并通知群组结束后，这里自动恢复。" +
                        if (sosUiState?.syncing == true) "正在同步…" else "",
                    style = MaterialTheme.typography.body2,
                )
                activeSos.lastError?.let { error ->
                    Text(
                        "收尾暂未成功：$error。会自动重试，也可以点下面立即重试。",
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        SosTrackController.retryNow(
                            context.applicationContext,
                        )
                        message = "正在重试 SOS 收尾同步…"
                    },
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("立即重试结束同步") }
            }

            // ---------------- 家人动态 ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle("家人动态")
            if (receivedEvents.isEmpty()) {
                Text(
                    "还没收到家人的到达/SOS 动态。成员发出后，" +
                        "联网时会自动收到并弹通知。",
                    style = MaterialTheme.typography.body2,
                )
            } else {
                receivedEvents.take(10).forEach { event ->
                    val sender = event.senderDisplayName
                        ?.takeIf { it.isNotBlank() } ?: "家人"
                    Text(
                        "· ${formatTime(event.createdAtMs)} $sender " +
                            event.titleText(),
                        style = MaterialTheme.typography.body2,
                    )
                }
            }
            OutlinedButton(
                onClick = {
                    message = "正在收取家人动态并投递发件箱…"
                    syncMailbox {
                        message = "已同步：家人动态和待投递事件都处理完了。"
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("立即收取家人动态") }

            // ---------------- 事件记录 ----------------
            if (events.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                SectionTitle("事件记录")
                events.take(10).forEach { event ->
                    Text(
                        "· ${formatTime(event.createdAtMs)} ${event.titleText()}" +
                            when {
                                event.recipientCount == 0 ->
                                    "（已存入信箱，群里只有你，没人能收到）"
                                event.delivered &&
                                    event.deliveredGroupIds.isNotEmpty() ->
                                    "（已投递到 ${event.deliveredGroupIds.size} 个群组" +
                                        (event.recipientCount
                                            ?.let { "，共 $it 位收件人" }
                                            ?: "") + "）"
                                event.delivered -> "（已投递）"
                                else -> "（待投递，联网后自动重试）"
                            },
                        style = MaterialTheme.typography.body2,
                    )
                }
                TextButton(onClick = {
                    store.clearEvents()
                    events = emptyList()
                    receivedEvents = emptyList()
                    message = "本机事件记录和家人动态已清除。"
                }) { Text("清除事件记录") }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.subtitle2
            .copy(fontWeight = FontWeight.Bold),
        color = AppColors.accentDark,
    )
    Spacer(Modifier.height(4.dp))
}

private fun Location.toTrackPoint(): TrackPoint = TrackPoint(
    lat = latitude,
    lng = longitude,
    capturedAtMs = if (time > 0) time else System.currentTimeMillis(),
    accuracyMeters = if (hasAccuracy()) accuracy else 0f,
    speedMps = if (hasSpeed()) speed else null,
    altitudeMeters = if (hasAltitude()) altitude else null,
)

private fun formatTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
