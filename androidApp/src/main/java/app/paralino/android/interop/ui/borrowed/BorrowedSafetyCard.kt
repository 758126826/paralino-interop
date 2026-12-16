package app.paralino.android.interop.ui.borrowed

import app.paralino.android.utils.L10n

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.RadioButton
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
import app.paralino.android.interop.borrowed.GroupEventClient
import app.paralino.android.interop.borrowed.GroupEventReceiver
import app.paralino.android.interop.borrowed.GroupEventResult
import app.paralino.android.interop.borrowed.SafetyUploadTarget
import app.paralino.android.interop.borrowed.SosAlertStore
import app.paralino.android.interop.borrowed.SosEvidenceRecorder
import app.paralino.android.interop.borrowed.SosEvidenceText
import app.paralino.android.interop.borrowed.SosInfo
import app.paralino.android.interop.borrowed.SosHistoryRecord
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.borrowed.PlaceFence
import app.paralino.android.interop.borrowed.SosTrackController
import app.paralino.android.interop.borrowed.SosTrackState
import app.paralino.android.interop.borrowed.TrackRecorder
import app.paralino.android.interop.borrowed.TrackSession
import app.paralino.android.interop.borrowed.TrackPoint
import app.paralino.android.interop.extras.DeviceStatusProvider
import app.paralino.android.interop.extras.DeviceStatusSnapshot
import app.paralino.android.interop.parity.ParityClient
import app.paralino.android.interop.parity.ParityDeviceStatus
import app.paralino.android.interop.parity.ParityKind
import app.paralino.android.interop.parity.ParityResult
import app.paralino.android.interop.ui.CopyableText
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.launch

/**
 * 第二十七阶段 G 入口卡片：轨迹回放 / 围栏到达离开 / 设备状态 / SOS /
 * 到达提醒。嵌在原「更多功能」页（FeatureParityScreen），白玉嫩粉样式
 * 与原页一致。来源与许可见 BORROWED_IDEAS.md，均为概念借鉴后自研。
 *
 * 同意门禁：只用本机自己的位置；位置共享开启时自动记录轨迹
 * （默认开、本卡可关，常驻通知+本卡状态明示，共享没开不记），
 * 手动记录由本机用户点开；SOS 要二次确认，确认即同意自动开启
 * 实时轨迹记录并同步到选的上传目标群组（默认全部、可指定
 * 一个群），直到点「结束 SOS」才停止
 * （SosTrackController，本卡明示进行中/已同步点数/结束按钮）。
 * 事件先落本机发件箱，再经
 * relay 群事件信箱投递到目标群组成员（GroupEventReceiver 轮询加
 * WebSocket 双通道收取）；服务器确认前文案如实写「待上传」。
 * 上传目标可选：默认全部群组，也可指定一个群组（SOS 事件、
 * SOS 实时轨迹、到达/离开事件都只投该群），选择记住上次的；
 * 上传后明示上传到了哪个群（群名），不只报群组个数。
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
    var showDeviceStatusConfirm by remember { mutableStateOf(false) }
    var deviceStatus by remember {
        mutableStateOf<DeviceStatusSnapshot?>(null)
    }
    var groupStatuses by remember {
        mutableStateOf<List<ParityDeviceStatus>>(emptyList())
    }
    var pendingAction by remember { mutableStateOf<String?>(null) }
    // 上传目标群组：默认全部，记住上次选择（BorrowedStore）。
    var uploadTarget by remember {
        mutableStateOf(store.safetyUploadTarget())
    }
    var joinedGroups by remember { mutableStateOf<List<OwnGroup>>(emptyList()) }
    var groupsLoaded by remember { mutableStateOf(false) }
    var groupsLoading by remember { mutableStateOf(false) }
    var groupsError by remember { mutableStateOf<String?>(null) }
    var viewingEvent by remember { mutableStateOf<BorrowedEvent?>(null) }
    var viewingReceivedSos by remember {
        mutableStateOf<SosHistoryRecord?>(null)
    }
    var deletingEvent by remember { mutableStateOf<BorrowedEvent?>(null) }
    var deletingReceived by remember { mutableStateOf(false) }
    // 警方信息包采集状态（正在拍什么/传没传成/下次几点），
    // SOS 进行中区明示，发送方看得见，不静默采集。
    val evidenceStatus by SosEvidenceRecorder.status.collectAsState()
    // 刚发出、还在等摄像头/截屏授权的 SOS；结束 SOS 后清掉，
    // 迟到的授权结果不再启动采集。
    var pendingEvidenceSosId by remember { mutableStateOf<String?>(null) }

    // 截屏系统授权：SOS 确认后申请一次，同意后保持 projection
    // 每 5 分钟截一张（先打码）；拒绝只跳过截图，SOS 与拍照照常。
    val screenshotConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val sosId = pendingEvidenceSosId
        val data: Intent? = result.data
        if (sosId != null && result.resultCode == Activity.RESULT_OK &&
            data != null
        ) {
            SosEvidenceRecorder.attachScreenshotConsent(
                context.applicationContext, sosId, result.resultCode, data,
            )
            message = L10n.t("截图已授权：SOS 没结束期间每 5 分钟截一张屏幕") +
                L10n.t("（先按本机屏蔽设置打码）随警方信息包发送；") +
                L10n.t("点「结束 SOS」或通知栏停止按钮即停。")
        } else if (sosId != null) {
            SosEvidenceRecorder.noteScreenshotDenied(sosId)
            message = L10n.t("截图没授权：本次 SOS 只拍前置、后置照片，") +
                L10n.t("不影响 SOS 本身。")
        }
    }

    fun requestScreenshotConsent(sosId: String) {
        val manager = context.getSystemService(
            Context.MEDIA_PROJECTION_SERVICE,
        ) as? MediaProjectionManager
        if (manager == null) {
            SosEvidenceRecorder.noteScreenshotDenied(sosId)
            return
        }
        runCatching {
            screenshotConsentLauncher.launch(
                manager.createScreenCaptureIntent(),
            )
        }.onFailure {
            SosEvidenceRecorder.noteScreenshotDenied(sosId)
            message = L10n.t("截图授权没拉起来：本次 SOS 只拍照片，不影响 SOS 本身。")
        }
    }

    // 摄像头权限：SOS 先发、随后申请；授权后补拍发送时照片，
    // 拒绝明示没拍成但 SOS 已发。随后无论如何再申请截屏授权。
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val sosId = pendingEvidenceSosId
        if (sosId != null) {
            if (granted) {
                SosEvidenceRecorder.startImmediatePhotos(
                    context.applicationContext, sosId,
                )
                message = L10n.t("摄像头已授权，正在拍发送时的前置、后置照片；") +
                    L10n.t("SOS 已经发出。")
            } else {
                SosEvidenceRecorder.noteCameraPermissionDenied(sosId)
                message = L10n.t("没给摄像头权限：发送时照片没拍成，") +
                    L10n.t("但 SOS 已经发出，不影响求助；") +
                    L10n.t("之后在系统设置里允许摄像头，下一轮周期拍照会自动恢复。")
            }
            requestScreenshotConsent(sosId)
        }
    }

    fun chooseUploadTarget(target: SafetyUploadTarget) {
        uploadTarget = target
        store.setSafetyUploadTarget(target)
    }

    // 拉已加入群组供选择/明示群名；上次选的指定群已不在群组
    // 里时明示并改回全部（SOS 不能卡在一个已退出的群上，
    // 也不能悄悄改投——改回全部会写进提示文案）。
    suspend fun loadJoinedGroups() {
        if (groupsLoading) return
        groupsLoading = true
        groupsError = null
        try {
            val result = runCatching {
                GroupEventClient(context.applicationContext).listGroups()
            }.getOrElse {
                groupsError = L10n.t("群组列表加载失败，请检查网络后点「重新加载群组」。")
                return
            }
            when (result) {
                is GroupEventResult.Failed -> {
                    // 加载失败不能一直显示「读取中」：明示原因并给重试。
                    groupsError = result.message +
                        L10n.t("。点「重新加载群组」再试。")
                }
                is GroupEventResult.Success -> {
                    val groups = result.data
                        .filter { it.groupId.isNotBlank() }
                        .distinctBy { it.groupId }
                    joinedGroups = groups
                    groupsLoaded = true
                    groupsError = null
                    val current = uploadTarget
                    if (!current.isAllGroups &&
                        groups.none { it.groupId == current.groupId }
                    ) {
                        chooseUploadTarget(SafetyUploadTarget.ALL)
                        message = L10n.t("上次选的上传目标群组「") +
                            displayGroupName(
                                current.groupName,
                                current.groupId,
                            ) + L10n.t("」已不在你的群组里，上传目标已改回全部群组；") +
                            L10n.t("需要指定群组请点 SOS 或上报设备状态时重新选。")
                    } else if (!current.isAllGroups) {
                        val freshName = groups
                            .firstOrNull { it.groupId == current.groupId }
                            ?.name
                        if (freshName != null &&
                            freshName != current.groupName
                        ) {
                            chooseUploadTarget(
                                current.copy(groupName = freshName),
                            )
                        }
                    }
                }
            }
        } finally {
            groupsLoading = false
        }
    }

    fun reloadGroups() {
        scope.launch { loadJoinedGroups() }
    }

    fun refreshLocal() {
        sessions = store.loadTrackSessions()
        events = store.loadEvents()
        receivedEvents = store.loadReceived()
        presence = store.loadFencePresence()
    }

    // 家人动态点开 SOS 即已读（全部副本落盘+撤通知），与
    // 主页红卡同一口径；旧实现只打开详情不记已读，看过后
    // 未读/通知下次登录照样出现。
    fun openReceivedSos(event: BorrowedEvent, sourceGroup: String) {
        val copies = store.loadReceived()
            .filter { it.sosKey() == event.sosKey() }
        SosAlertStore(context.applicationContext).markRead(
            copies.flatMap { listOf(it.sosKey(), it.id) } +
                listOf(event.sosKey(), event.id),
        )
        BorrowedNotifier.cancelReceivedSos(
            context.applicationContext, copies,
        )
        viewingReceivedSos = SosHistoryRecord(
            event = event,
            handledAtMs = 0L,
            groupNames = listOf(sourceGroup),
            copyEventIds = copies.map { it.id }
                .ifEmpty { listOf(event.id) },
        )
    }

    // 把发件箱按每条事件的目标群组投递（指定群只投该群、
    // 没指定投全部）并拉一轮家人动态，完成后刷新列表。
    // onDone 收到逐群投递报告，供 SOS/到达文案如实汇报
    // 上传到了哪个群（群名/部分/无群组/失败原因，不冒充）。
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
                    failureMessage = L10n.t("投递时出错，请检查网络后重试"),
                )
            }
            runCatching {
                GroupEventReceiver.syncOnce(context.applicationContext)
            }
            loadJoinedGroups()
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
    fun lastKnownLocation(): Location? {
        if (!hasLocationPermission()) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager ?: return null
        return listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
    }

    fun lastKnownPoint(): TrackPoint? =
        lastKnownLocation()?.toTrackPoint()?.copy(
            batteryPercent = deviceStatus?.batteryPercent
                ?.takeIf { it in 0..100 },
        )

    fun evaluateFences(point: TrackPoint) {
        // 只判定监测我自己的围栏：成员围栏由 FenceWatchMonitor
        // 用对方位置判定，绝不用本机位置误判对方进出。
        val ownFences = fences.filter { !it.isWatchingMember }
        if (ownFences.isEmpty()) return
        val previous = store.loadFencePresence()
        val transitions = GeofenceEngine.evaluateAll(ownFences, point, previous)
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
                targetGroupId = uploadTarget.groupId,
                targetGroupName = uploadTarget.groupName,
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
            message = L10n.tp(L10n.t("检测到 "), (newEvents), L10n.t(" 条到达/离开事件，")) +
                L10n.tp(L10n.t("正在上传到"), (uploadTarget.text()), "…")
            syncMailbox { report ->
                val firstId = newEventIds.firstOrNull().orEmpty()
                message = report.userMessage(firstId, L10n.t("到达/离开事件"))
            }
        }
    }

    fun startRecording() {
        if (!hasLocationPermission()) {
            pendingAction = "record"
            return
        }
        if (TrackRecorder.startManual(context.applicationContext)) {
            message = L10n.t("正在手动记录我的轨迹（只存本机），") +
                L10n.t("通知栏会常驻显示；点「停止手动记录」即停。")
        } else {
            message = L10n.t("轨迹没有开始记录：请确认定位权限与定位开关。")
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
            message = L10n.t("暂时取不到本机位置：请确认定位开关已打开，到窗边再试。")
            return
        }
        evaluateFences(point)
        refreshLocal()
        if (fences.isEmpty()) {
            message = L10n.t("还没有可检测的地点：先在上面「地点围栏」里添加家/公司等地点。")
        } else if (message == null || message!!.startsWith("暂时")) {
            message = L10n.tp(L10n.t("已按当前位置检测 "), (fences.count { !it.isWatchingMember }), L10n.t(" 个地点")) +
                if (fences.any { it.isWatchingMember }) L10n.t("（成员围栏由监测自动判定）") else "。"
        }
    }

    fun sendSos() {
        // 发送前选的目标（默认全部、记住上次选择）：SOS 事件与
        // 实时轨迹都只投这个目标，发出时快照进事件/轨迹状态。
        val target = uploadTarget
        val location = lastKnownLocation()
        val point = location?.toTrackPoint()
        // 警方信息包用发出当刻的新鲜快照组装（不用页面打开时
        // 的旧状态）；读不到的字段留空，接收方明示未知。
        val freshStatus = runCatching {
            DeviceStatusProvider.snapshot(context.applicationContext)
        }.getOrNull() ?: deviceStatus
        if (freshStatus != null) deviceStatus = freshStatus
        val nowMs = System.currentTimeMillis()
        val sosInfo = SosInfo(
            deviceBrand = freshStatus?.brand?.takeIf { it.isNotBlank() }
                ?: freshStatus?.manufacturer?.takeIf { it.isNotBlank() },
            deviceModel = freshStatus?.model?.takeIf { it.isNotBlank() },
            androidRelease = freshStatus?.androidRelease
                ?.takeIf { it.isNotBlank() },
            appVersion = freshStatus?.appVersionName
                ?.takeIf { it.isNotBlank() }?.let { name ->
                    val code = freshStatus.appVersionCode
                    if (code > 0) "$name ($code)" else name
                },
            networkText = freshStatus?.networkText
                ?.takeIf { it.isNotBlank() },
            wifiSsid = freshStatus?.wifiSsid
                ?.takeIf { it.isNotBlank() && it != "<unknown ssid>" },
            timeZoneId = TimeZone.getDefault().id,
            charging = freshStatus?.charging,
            speedMps = point?.speedMps?.toDouble(),
            altitudeMeters = point?.altitudeMeters,
            headingDeg = location?.takeIf { it.hasBearing() }
                ?.bearing?.toDouble(),
            locationAgeSec = location?.takeIf { it.time > 0 }
                ?.let { ((nowMs - it.time) / 1000).coerceAtLeast(0L) },
        )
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
            batteryPercent = freshStatus?.batteryPercent
                ?.takeIf { it in 0..100 },
            createdAtMs = nowMs,
            delivered = false,
            targetGroupId = target.groupId,
            targetGroupName = target.groupName,
            sosInfo = sosInfo,
        )
        store.appendEvent(event)
        BorrowedNotifier.notifyEvent(context, event)
        // 确认发出即自动开启实时轨迹记录并同步到同一目标
        // （同意文案在确认框与下方 SOS 区明示）；点「结束 SOS」才停止。
        SosTrackController.start(
            context.applicationContext, sosId,
            target.groupId, target.groupName,
        )
        // 警方信息包采集立即启动（不等待 SOS 投递结果，失败不
        // 阻断 SOS）：先拍发送时前+后照片并排 5 分钟周期；
        // 没摄像头权限时 SOS 照发，随后申请权限，授权补拍、
        // 拒绝明示；之后再申请一次截屏系统授权。
        pendingEvidenceSosId = sosId
        SosEvidenceRecorder.start(context.applicationContext, sosId)
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            requestScreenshotConsent(sosId)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
        events = store.loadEvents()
        message = if (point == null) {
            L10n.tp(L10n.t("SOS 已记录在本机（没取到位置），正在上传到"), (target.text()), "；") +
                L10n.t("实时轨迹记录已开启，取到位置后自动同步到同一目标。") +
                L10n.t("请同时用电话或微信联系家人，不要只等这个按钮。")
        } else {
            L10n.tp(L10n.t("SOS 已记录在本机（含当前位置），正在上传到"), (target.text()), "；") +
                L10n.t("实时轨迹记录已开启并同步到同一目标，点下方「结束 SOS」停止。") +
                L10n.t("请同时用电话或微信联系家人，不要只等这个按钮。")
        }
        syncMailbox { report ->
            val alreadyDelivered = store.loadEvents()
                .firstOrNull { it.id == event.id }?.delivered == true
            message = report.userMessage(
                event.id, "SOS", alreadyDelivered,
            ) + L10n.t("实时轨迹同步中，点下方「结束 SOS」停止记录与同步。") +
                L10n.t("紧急情况请同时打电话或发微信给家人。")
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
                "sos" -> {
                    reloadGroups()
                    showSosConfirm = true
                }
            }
        } else {
            message = L10n.t("没有定位权限就不能记录轨迹/检测围栏；") +
                L10n.t("不允许也可以继续用其他功能。")
            if (action == "sos") {
                reloadGroups()
                showSosConfirm = true
            }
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
        // 警方信息包周期拍照同步恢复（截图授权随进程失效，
        // status 明示只拍照片，见 SosEvidenceRecorder）。
        SosEvidenceRecorder.resumeIfActive(context.applicationContext)
        autoTrack = store.autoTrackEnabled()
        sampleIntervalSec = store.trackSampleIntervalSec()
        uploadTarget = store.safetyUploadTarget()
        refreshLocal()
        loadJoinedGroups()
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
            title = { Text(L10n.t("发出 SOS 求助？")) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        L10n.t("先选发到哪个群组（默认全部群组，会记住这次选择，") +
                            L10n.t("下次打开还是这个）："),
                    )
                    UploadTargetSelector(
                        groups = joinedGroups,
                        groupsLoaded = groupsLoaded,
                        groupsLoading = groupsLoading,
                        groupsError = groupsError,
                        onReloadGroups = { reloadGroups() },
                        target = uploadTarget,
                        onChoose = { chooseUploadTarget(it) },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (uploadTarget.isAllGroups) {
                            L10n.t("会把你当前的位置和电量发到你加入的全部群组") +
                                allGroupsNamesSuffix(joinedGroups) +
                                L10n.t("的信箱，通知全部群组成员。")
                        } else {
                            L10n.t("会把你当前的位置和电量只发到指定群组") +
                                "「${uploadTarget.groupName ?: L10n.t("所选群组")}」" +
                                L10n.t("的信箱，只通知这个群的成员，") +
                                L10n.t("其它群组不会收到。")
                        } +
                            L10n.t("确认发出即表示同意：从现在起自动记录你的实时轨迹") +
                            L10n.t("（位置、速度、海拔、电量）并同步到同一目标") +
                            "（${uploadTarget.text()}），" +
                            L10n.t("直到你点「结束 SOS」才停止记录和同步；") +
                            L10n.t("已同步出去的轨迹对方已经能看到，结束不会撤回。"),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        SosEvidenceText.disclosureText(uploadTarget.text()) +
                            L10n.t("紧急情况请同时打电话或发微信给家人，不要只等这个按钮。"),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSosConfirm = false
                    sendSos()
                }) {
                    Text(
                        L10n.tp(L10n.t("确认发出 SOS 到"), (uploadTarget.text())),
                        color = AppColors.roseStrong,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showSosConfirm = false }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    if (showDeviceStatusConfirm) {
        AlertDialog(
            onDismissRequest = { showDeviceStatusConfirm = false },
            title = { Text(L10n.t("上报设备状态到哪个群组？")) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        L10n.t("先选上报到哪个群组（默认全部群组，会记住这次选择，") +
                            L10n.t("下次打开还是这个；与 SOS 共用同一个目标选择）："),
                    )
                    UploadTargetSelector(
                        groups = joinedGroups,
                        groupsLoaded = groupsLoaded,
                        groupsLoading = groupsLoading,
                        groupsError = groupsError,
                        onReloadGroups = { reloadGroups() },
                        target = uploadTarget,
                        onChoose = { chooseUploadTarget(it) },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        (deviceStatus?.summaryText() ?: "") + "\n" +
                            if (uploadTarget.isAllGroups) {
                                L10n.t("确认后把电量和网络上报到自己的服务器，") +
                                    L10n.t("全部已加入群组") +
                                    allGroupsNamesSuffix(joinedGroups) +
                                    L10n.t("的成员都能看到。")
                            } else {
                                L10n.t("确认后把电量和网络上报到自己的服务器，") +
                                    L10n.tp(L10n.t("只指定群组「"), (uploadTarget.groupName ?: L10n.t("所选群组")), "」") +
                                    L10n.t("的成员能看到，其它群组看不到。")
                            },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeviceStatusConfirm = false
                    val snapshot = deviceStatus
                    val target = uploadTarget
                    if (snapshot == null) {
                        message = L10n.t("还没读到本机状态，请先点「刷新本机状态」。")
                    } else {
                        scope.launch {
                            when (
                                val result = parityClient.reportDeviceStatus(
                                    batteryLevel = snapshot.batteryPercent
                                        .takeIf { it in 0..100 },
                                    isCharging = snapshot.charging,
                                    statusType = "ACTIVE",
                                    network = snapshot.networkText,
                                    targetGroupId = target.groupId,
                                )
                            ) {
                                is ParityResult.Success ->
                                    message = if (target.isAllGroups) {
                                        L10n.t("设备状态已上报到全部群组") +
                                            allGroupsNamesSuffix(joinedGroups) +
                                            L10n.t("，这些群的成员都能看到电量和网络。")
                                    } else {
                                        L10n.t("设备状态已上报到指定群组") +
                                            "「${target.groupName ?: L10n.t("所选群组")}」" +
                                            L10n.t("，只这个群的成员能看到电量和网络，") +
                                            L10n.t("其它群组看不到。")
                                    }
                                is ParityResult.Failed ->
                                    message = result.message
                            }
                        }
                    }
                }) {
                    Text(
                        L10n.tp(L10n.t("确认上报到"), (uploadTarget.text())),
                        color = AppColors.roseStrong,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeviceStatusConfirm = false }) {
                    Text(L10n.t("取消"))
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
            title = { Text(L10n.t("删除这段轨迹？")) },
            text = {
                Text(
                    L10n.tp(L10n.t("将删除 "), (formatTime(session.startedAtMs)), L10n.t(" 的一段轨迹")) +
                        L10n.tp("（", (session.points.size), L10n.t(" 个点），删后不能恢复。")),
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
                    message = L10n.t("这段轨迹已删除。")
                }) {
                    Text(L10n.t("确定删除"), color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingSession = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }
    if (confirmClearAllTracks) {
        AlertDialog(
            onDismissRequest = { confirmClearAllTracks = false },
            title = { Text(L10n.t("删除全部轨迹？")) },
            text = {
                Text(
                    L10n.tp(L10n.t("将删除本机全部 "), (sessions.size), L10n.t(" 段轨迹，删后不能恢复。")) +
                        L10n.t("正在记录的段也会一并清除。"),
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
                    message = L10n.t("本机全部轨迹已删除。")
                }) {
                    Text(L10n.t("确定全部删除"), color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAllTracks = false }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    viewingEvent?.let { event ->
        AlertDialog(
            onDismissRequest = { viewingEvent = null },
            title = { Text(event.titleText()) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(L10n.tp(L10n.t("时间："), (formatTime(event.createdAtMs))))
                    event.senderDisplayName?.takeIf { it.isNotBlank() }
                        ?.let { Text(L10n.tp(L10n.t("发送人："), (it))) }
                    val groupLabel = displayGroupName(
                        event.groupName ?: joinedGroups.firstOrNull {
                            it.groupId == event.groupId
                        }?.name,
                        event.groupId,
                    )
                    if (event.groupId != null || event.groupName != null) {
                        Text(L10n.tp(L10n.t("来源群组："), (groupLabel)))
                    }
                    event.placeName?.takeIf { it.isNotBlank() }
                        ?.let {
                            CopyableText(
                                text = L10n.tp(L10n.t("地点："), (it)),
                                copyText = it,
                                copyLabel = L10n.t("地点"),
                            )
                        }
                    if (event.lat != null && event.lng != null) {
                        // 长按复制纯坐标，不带「位置：」前缀。
                        CopyableText(
                            text = L10n.tp(L10n.t("位置："), ("%.6f".format(event.lat)), ", ") +
                                "%.6f".format(event.lng),
                            copyText = "%.6f, %.6f".format(
                                event.lat,
                                event.lng,
                            ),
                            copyLabel = L10n.t("经纬度"),
                        )
                    }
                    event.batteryPercent?.let { Text(L10n.tp(L10n.t("电量："), (it), "%")) }
                    Text(
                        when {
                            event.isReceived -> L10n.t("状态：家人发来的记录")
                            event.delivered -> L10n.t("状态：已上传到目标群组")
                            else -> L10n.t("状态：待上传，联网后自动重试")
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingEvent = null }) {
                    Text(L10n.t("关闭"))
                }
            },
        )
    }
    viewingReceivedSos?.let { record ->
        val alertStore = SosAlertStore(context.applicationContext)
        val alreadyDismissed = alertStore.isDismissed(record.event.id) ||
            (record.event.sosId?.let { alertStore.isDismissed(it) } == true)
        SosHistoryDetail(
            record = record,
            onClose = { viewingReceivedSos = null },
            // 未处理时详情带已处理/已确认关闭：持久化归档，
            // 下次登录主页不再挂红卡、同步不复活。
            onDismissSos = if (alreadyDismissed) {
                null
            } else {
                {
                    val copies = store.loadReceived()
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
                    viewingReceivedSos = null
                    refreshLocal()
                }
            },
        )
    }
    deletingEvent?.let { event ->
        AlertDialog(
            onDismissRequest = { deletingEvent = null },
            title = { Text(L10n.t("删除这条记录？")) },
            text = {
                Text(
                    L10n.tp(L10n.t("将删除本机这条「"), (event.titleText()), L10n.t("」记录，删后不能恢复；")) +
                        L10n.t("已经发到群组的内容不会撤回，") +
                        L10n.t("正在进行的 SOS 也不会因此结束。"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (deletingReceived) {
                        if (event.kind == BorrowedEventKind.SOS) {
                            val ids = listOfNotNull(event.id, event.sosId)
                            val alertStore = SosAlertStore(
                                context.applicationContext,
                            )
                            alertStore.markDismissed(ids)
                            alertStore.deleteHistory(ids)
                        }
                        store.deleteReceivedEvent(event.id, event.groupId)
                    } else {
                        store.deleteOwnEvent(event.id)
                    }
                    deletingEvent = null
                    refreshLocal()
                    message = L10n.t("这条记录已删除。")
                }) {
                    Text(L10n.t("确定删除"), color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingEvent = null }) {
                    Text(L10n.t("取消"))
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
                L10n.t("安全与轨迹"),
                style = MaterialTheme.typography.subtitle1
                    .copy(fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                L10n.t("轨迹记录与回放、到达/离开提醒、设备状态和 SOS。") +
                    L10n.t("只用你自己的位置：位置共享开启时自动记录轨迹") +
                    L10n.t("（默认开，下面可关；记录时通知栏常驻明示），") +
                    L10n.t("轨迹只存本机，唯一例外是 SOS：确认发出后实时轨迹") +
                    L10n.t("同步到发送前选的目标群组，点「结束 SOS」才停。") +
                    L10n.t("到达/SOS 事件经群组信箱通知成员；点 SOS 或上报设备状态时") +
                    L10n.t("才弹出选择目标群组（默认全部、记住上次选择），") +
                    L10n.t("上传后会明示上传到了哪个群；") +
                    L10n.t("还没上传成功的会如实显示「待上传」。"),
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
            SectionTitle(L10n.t("设备状态（电量 / 网络）"))
            Text(
                deviceStatus?.summaryText() ?: L10n.t("正在读取本机状态…"),
                style = MaterialTheme.typography.body2,
            )
            groupStatuses.forEach { status ->
                Text(
                    L10n.tp(L10n.t("· 成员 "), (status.deviceId.take(12)), "：") +
                        L10n.tp(L10n.t("电量 "), (status.batteryLevel?.let { "$it%" } ?: L10n.t("未知"))) +
                        (if (status.isCharging == true) L10n.t(" · 充电中") else "") +
                        L10n.tp(L10n.t(" · 网络 "), (status.network ?: L10n.t("未知"))) +
                        (if (status.lowBattery) L10n.t(" · 电量低") else ""),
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
                ) { Text(L10n.t("刷新本机状态")) }
                Spacer(Modifier.padding(horizontal = 4.dp))
                OutlinedButton(
                    onClick = {
                        // 与 SOS 一致：点击上报才弹出选择目标群组，
                        // 页面上方不再常驻显示群组选择。
                        if (deviceStatus == null) {
                            message = L10n.t("还没读到本机状态，请先点「刷新本机状态」。")
                        } else {
                            reloadGroups()
                            showDeviceStatusConfirm = true
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text(L10n.t("上报设备状态")) }
            }

            // ---------------- 轨迹记录 ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle(L10n.t("我的轨迹记录"))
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
                    L10n.t("位置共享时自动记录轨迹（默认开）"),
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
                            L10n.t("已开启：位置共享开启时自动记录轨迹，") +
                                L10n.t("记录时通知栏常驻明示，只存本机。")
                        } else {
                            L10n.t("已关闭自动记录：位置共享时也不再记录轨迹；") +
                                L10n.t("手动记录仍可点开。")
                        }
                        refreshLocal()
                    },
                )
            }
            Text(
                L10n.t("采样间隔（越短越细、越耗电）"),
                style = MaterialTheme.typography.body2,
            )
            Row {
                listOf(5, 10, 30, 60).forEach { seconds ->
                    val selected = sampleIntervalSec == seconds
                    OutlinedButton(
                        onClick = {
                            sampleIntervalSec = seconds
                            store.setTrackSampleIntervalSec(seconds)
                            message = L10n.tp(L10n.t("采样间隔已改为 "), (seconds), L10n.t(" 秒")) +
                                L10n.t("（下次开始记录时生效）。")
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
                    ) { Text(L10n.tp((seconds), L10n.t(" 秒"))) }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (sessions.isEmpty()) {
                Text(
                    L10n.t("还没有轨迹。开启位置共享后会自动记录；") +
                        L10n.t("也可以点下面「开始手动记录」走一段。轨迹只存本机。"),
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
                                        if (session.isOpen) L10n.t(" · 正在记录") else "",
                                    style = MaterialTheme.typography.body2
                                        .copy(fontWeight = FontWeight.Bold),
                                )
                                Text(
                                    L10n.t("里程 ") + GeoTrack.humanDistance(
                                        session.distanceMeters,
                                    ) + L10n.t(" · 时长 ") + GeoTrack.humanDuration(
                                        session.durationMs,
                                    ) + L10n.tp(" · ", (session.points.size), L10n.t(" 个点")),
                                    style = MaterialTheme.typography.body2,
                                )
                            }
                            TextButton(
                                onClick = { viewingSession = session },
                            ) { Text(L10n.t("看地图")) }
                            TextButton(
                                onClick = { deletingSession = session },
                            ) {
                                Text(
                                    L10n.t("删除"),
                                    color = MaterialTheme.colors.error,
                                )
                            }
                        }
                    }
                if (sessions.size > 20) {
                    Text(
                        L10n.tp(L10n.t("只显示最近 20 段，共 "), (sessions.size), L10n.t(" 段")) +
                            L10n.t("（最多保留 60 段，超限自动删最旧）。"),
                        style = MaterialTheme.typography.body2,
                    )
                }
                TextButton(onClick = { confirmClearAllTracks = true }) {
                    Text(
                        L10n.t("删除全部轨迹"),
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
                        message = L10n.t("已停止手动记录轨迹。")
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
                        sosRecording -> L10n.t("SOS 实时轨迹记录中（下方可结束）")
                        manualRecording -> L10n.t("停止手动记录")
                        else -> L10n.t("开始手动记录我的轨迹")
                    },
                )
            }

            // ---------------- 围栏 / 到达提醒 ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle(L10n.t("到达 / 离开提醒"))
            if (fences.isEmpty()) {
                Text(
                    L10n.t("还没有可检测的地点。先在上面「地点围栏」在地图上") +
                        L10n.t("标记或手画家、公司等地点，再回来点「立即检测」；") +
                        L10n.t("位置共享/记录轨迹期间会自动检测进出。"),
                    style = MaterialTheme.typography.body2,
                )
            } else {
                fences.forEach { fence ->
                    val stateText = when (presence[fence.recordId]) {
                        GeofenceEngine.Presence.INSIDE -> L10n.t("在范围内")
                        GeofenceEngine.Presence.OUTSIDE -> L10n.t("不在范围内")
                        else -> L10n.t("还没检测")
                    }
                    Text(
                        "· ${fence.name}（${fence.shapeText()}）$stateText" +
                            (if (fence.isArrivalPlace) L10n.t(" · 到达提醒地点") else "") +
                            (if (!fence.enabled) L10n.t(" · 已关闭") else "") +
                            (if (fence.pendingSync) {
                                L10n.t(" · 待同步到服务器")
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
            ) { Text(L10n.t("立即检测我是否到达")) }

            // ---------------- SOS ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle(L10n.t("SOS 求助"))
            val activeSos = sosTrack
            if (activeSos == null) {
                Text(
                    L10n.t("遇到紧急情况点下面按钮，发送前先选发到哪个群组") +
                        L10n.t("（默认全部群组、记住上次选择；选指定群组则只") +
                        L10n.t("通知那个群），确认后把当前位置和电量发到目标") +
                        L10n.t("群组信箱，并自动开启实时轨迹记录、同步到同一") +
                        L10n.t("目标，直到你点「结束 SOS」才停止记录和同步；") +
                        L10n.t("已同步的轨迹结束不会撤回。") +
                        L10n.t("紧急情况请同时打电话或发微信给家人。"),
                    style = MaterialTheme.typography.body2,
                )
                Text(
                    SosEvidenceText.disclosureText(uploadTarget.text()),
                    style = MaterialTheme.typography.body2,
                )
                Text(
                    L10n.t("当前 SOS 发送目标：") + uploadTarget.text() +
                        if (uploadTarget.isAllGroups) {
                            allGroupsNamesSuffix(joinedGroups)
                        } else {
                            L10n.t("（只这个群能收到）")
                        },
                    style = MaterialTheme.typography.body2
                        .copy(fontWeight = FontWeight.Bold),
                    color = AppColors.roseStrong,
                )
                if (groupsError != null) {
                    Text(
                        groupsError!!,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                    OutlinedButton(
                        onClick = { reloadGroups() },
                        enabled = !groupsLoading,
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            if (groupsLoading) {
                                L10n.t("正在加载群组…")
                            } else {
                                L10n.t("重新加载群组")
                            },
                        )
                    }
                } else if (!groupsLoaded) {
                    Text(
                        if (groupsLoading) {
                            L10n.t("群组列表加载中，加载完点 SOS 可选指定群组。")
                        } else {
                            L10n.t("群组列表还没加载，点 SOS 时会自动加载。")
                        },
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.72f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (hasLocationPermission()) {
                            reloadGroups()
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
                        L10n.t("SOS 求助"),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else if (!activeSos.pendingEnd) {
                // SOS 进行中：状态、已同步点数、结束按钮必须明示。
                Text(
                    L10n.tp(L10n.t("SOS 进行中 · 开始于 "), (formatTime(activeSos.startedAtMs))),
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
                    L10n.t("同步目标：") + sosTargetText(activeSos, joinedGroups),
                    style = MaterialTheme.typography.body2
                        .copy(fontWeight = FontWeight.Bold),
                    color = AppColors.roseStrong,
                )
                Text(
                    L10n.tp(L10n.t("实时轨迹记录中：本段已记录 "), (sosSegmentPoints), L10n.t(" 个点，")) +
                        L10n.tp(L10n.t("已同步 "), (activeSos.syncedPointCount), L10n.t(" 个点到")) +
                        sosTargetText(activeSos, joinedGroups) +
                        if (sosUiState?.syncing == true) L10n.t("（正在同步…）") else "。",
                    style = MaterialTheme.typography.body2,
                )
                if (!recorderState.recording ||
                    recorderState.source !=
                    app.paralino.android.interop.borrowed.TrackSource.SOS
                ) {
                    Text(
                        L10n.t("轨迹还没有开始记录：请确认定位权限与定位开关，") +
                            L10n.t("授权后会自动开始记录并同步。"),
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
                activeSos.lastError?.let { error ->
                    Text(
                        L10n.tp(L10n.t("同步暂未成功："), (error), L10n.t("。轨迹先存本机，联网后自动补传。")),
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
                evidenceStatus?.let { status ->
                    Text(
                        status,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
                Text(
                    L10n.t("危险解除后要亲手点下面「结束 SOS」关闭，不然 SOS ") +
                        L10n.t("不关闭期间每隔 5 分钟会继续发送前置、后置照片、") +
                        L10n.t("屏幕截图和位置等信息，用于家人/警方找人。") +
                        L10n.t("发送 SOS 时已立即发前置、后置照片各一张（不录视频）。"),
                    style = MaterialTheme.typography.body2
                        .copy(fontWeight = FontWeight.Bold),
                    color = AppColors.roseStrong,
                )
                Text(
                    L10n.t("停止规则：点下面「结束 SOS」立即停止记录、拍照和截图；") +
                        L10n.t("剩余轨迹点同步完后通知") +
                        sosTargetText(activeSos, joinedGroups) + L10n.t("结束。") +
                        L10n.t("已同步出去的轨迹和照片对方已经能看到，结束不会撤回。"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.72f),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        // 结束 SOS 立即停周期拍照/截图（正在传的
                        // 这一张可传完），迟到的授权不再启动采集。
                        pendingEvidenceSosId = null
                        SosEvidenceRecorder.stopEarly()
                        SosTrackController.end(
                            context.applicationContext,
                        )
                        message = L10n.t("已停止 SOS 实时轨迹记录，正在把剩余") +
                            L10n.t("轨迹同步完并通知") +
                            sosTargetText(activeSos, joinedGroups) +
                            L10n.t("结束…")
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
                        L10n.t("结束 SOS（停止记录与同步）"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else {
                // 已点结束：记录已停，补传与结束通知确认前如实展示。
                Text(
                    L10n.t("SOS 已停止记录，正在收尾同步"),
                    style = MaterialTheme.typography.body1
                        .copy(fontWeight = FontWeight.Bold),
                    color = AppColors.accentDark,
                )
                Text(
                    L10n.t("同步目标：") + sosTargetText(activeSos, joinedGroups),
                    style = MaterialTheme.typography.body2
                        .copy(fontWeight = FontWeight.Bold),
                    color = AppColors.accentDark,
                )
                Text(
                    L10n.tp(L10n.t("已同步 "), (activeSos.syncedPointCount), L10n.t(" 个轨迹点到")) +
                        sosTargetText(activeSos, joinedGroups) +
                        L10n.tp(L10n.t("（共记录约 "), (activeSos.recordedPointCount), L10n.t(" 个点）；")) +
                        L10n.t("剩余点补传完并通知目标群组结束后，这里自动恢复。") +
                        if (sosUiState?.syncing == true) L10n.t("正在同步…") else "",
                    style = MaterialTheme.typography.body2,
                )
                activeSos.lastError?.let { error ->
                    Text(
                        L10n.tp(L10n.t("收尾暂未成功："), (error), L10n.t("。会自动重试，也可以点下面立即重试。")),
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
                evidenceStatus?.let { status ->
                    Text(
                        status,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        SosTrackController.retryNow(
                            context.applicationContext,
                        )
                        message = L10n.t("正在重试 SOS 收尾同步…")
                    },
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text(L10n.t("立即重试结束同步")) }
            }

            // ---------------- 家人动态 ----------------
            Spacer(Modifier.height(12.dp))
            SectionTitle(L10n.t("家人动态"))
            if (receivedEvents.isEmpty()) {
                Text(
                    L10n.t("还没收到家人的到达/SOS 动态。成员发出后，") +
                        L10n.t("联网时会自动收到并弹通知。"),
                    style = MaterialTheme.typography.body2,
                )
            } else {
                receivedEvents.take(10).forEach { event ->
                    val sender = event.senderDisplayName
                        ?.takeIf { it.isNotBlank() } ?: L10n.t("家人")
                    val sourceGroup = displayGroupName(
                        event.groupName ?: joinedGroups.firstOrNull {
                            it.groupId == event.groupId
                        }?.name,
                        event.groupId,
                    )
                    Row(
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (event.kind == BorrowedEventKind.SOS) {
                                    openReceivedSos(event, sourceGroup)
                                } else {
                                    viewingEvent = event
                                }
                            }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(
                            "· ${formatTime(event.createdAtMs)} $sender " +
                                event.titleText() +
                                L10n.tp(L10n.t("（来自群组「"), (sourceGroup), "」）"),
                            style = MaterialTheme.typography.body2,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            if (event.kind == BorrowedEventKind.SOS) {
                                openReceivedSos(event, sourceGroup)
                            } else {
                                viewingEvent = event
                            }
                        }) { Text(L10n.t("查看")) }
                        TextButton(onClick = {
                            deletingReceived = true
                            deletingEvent = event
                        }) {
                            Text(
                                L10n.t("删除"),
                                color = MaterialTheme.colors.error,
                            )
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    message = L10n.t("正在收取家人动态并上传发件箱事件…")
                    syncMailbox {
                        message = L10n.t("已同步：家人动态收完了，待上传事件") +
                            L10n.t("已按各自目标群组处理（结果看下面事件记录）。")
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text(L10n.t("立即收取家人动态")) }

            // ---------------- 事件记录 ----------------
            if (events.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                SectionTitle(L10n.t("事件记录"))
                events.take(10).forEach { event ->
                    // 上传后明示群名：优先落盘的已确认群名，
                    // 旧事件按当前群组列表映射 id。
                    val deliveredNames = event.deliveredGroupNames
                        .ifEmpty {
                            event.deliveredGroupIds.mapNotNull { id ->
                                joinedGroups.firstOrNull {
                                    it.groupId == id
                                }?.name
                            }
                        }
                    val deliveredText = deliveredNames
                        .joinToString("、") {
                            "「${displayGroupName(it, null)}」"
                        }
                    Row(
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewingEvent = event }
                            .padding(vertical = 4.dp),
                    ) {
                    Text(
                        "· ${formatTime(event.createdAtMs)} ${event.titleText()}" +
                            when {
                                event.isReceived ->
                                    L10n.t("（本机监测提醒，不上传群组）")
                                event.recipientCount == 0 ->
                                    L10n.t("（已上传到") +
                                        (deliveredText.ifEmpty {
                                            event.uploadTargetText()
                                        }) +
                                        L10n.t("的信箱，群里只有你，没人能收到）")
                                event.delivered &&
                                    deliveredText.isNotEmpty() ->
                                    L10n.tp(L10n.t("（已上传到"), (deliveredText)) +
                                        (event.recipientCount
                                            ?.let { L10n.tp(L10n.t("，共 "), (it), L10n.t(" 位收件人")) }
                                            ?: "") + "）"
                                event.delivered &&
                                    event.deliveredGroupIds.isNotEmpty() ->
                                    L10n.tp(L10n.t("（已上传到 "), (event.deliveredGroupIds.size), L10n.t(" 个群组")) +
                                        (event.recipientCount
                                            ?.let { L10n.tp(L10n.t("，共 "), (it), L10n.t(" 位收件人")) }
                                            ?: "") + "）"
                                event.delivered ->
                                    L10n.tp(L10n.t("（已上传到"), (event.uploadTargetText()), "）")
                                else ->
                                    L10n.tp(L10n.t("（待上传到"), (event.uploadTargetText()), "，") +
                                        L10n.t("联网后自动重试）")
                            },
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { viewingEvent = event },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(L10n.t("查看"))
                    }
                    TextButton(onClick = {
                        deletingReceived = false
                        deletingEvent = event
                    }) {
                        Text(L10n.t("删除"), color = MaterialTheme.colors.error)
                    }
                    }
                }
                TextButton(onClick = {
                    store.clearEvents()
                    events = emptyList()
                    receivedEvents = emptyList()
                    message = L10n.t("本机事件记录和家人动态已清除。")
                }) { Text(L10n.t("清除事件记录")) }
            }
        }
    }
}


/**
 * 上传目标选择器：全部群组（默认）/ 指定一个群组单选。
 * 群组列表还没拉到时只显示「全部群组」与上次记住的指定
 * 群组（群名快照），不编造群名；拉到后逐群列出群名与人数。
 */
@Composable
private fun UploadTargetSelector(
    groups: List<OwnGroup>,
    groupsLoaded: Boolean,
    groupsLoading: Boolean,
    groupsError: String?,
    onReloadGroups: () -> Unit,
    target: SafetyUploadTarget,
    onChoose: (SafetyUploadTarget) -> Unit,
) {
    Column {
        UploadTargetRow(
            selected = target.isAllGroups,
            title = L10n.t("全部群组（默认）"),
            subtitle = when {
                groups.isNotEmpty() ->
                    L10n.tp(L10n.t("上传到全部 "), (groups.size), L10n.t(" 个群组：")) +
                        groups.joinToString("、") {
                            "「${displayGroupName(it.name, it.groupId)}」"
                        }
                groupsLoaded -> L10n.t("还没加入任何群组，加入后自动上传到全部群组")
                groupsError != null -> groupsError
                groupsLoading -> L10n.t("群组列表读取中…")
                else -> L10n.t("群组列表还没加载，点下面重新加载")
            },
            onClick = { onChoose(SafetyUploadTarget.ALL) },
        )
        groups.forEach { group ->
            UploadTargetRow(
                selected = target.groupId == group.groupId,
                title = L10n.tp(L10n.t("只上传到「"), (displayGroupName(group.name, group.groupId)), "」"),
                subtitle = L10n.tp(L10n.t("指定群组 · "), (group.memberCount), L10n.t(" 位成员，")) +
                    L10n.t("其它群组收不到"),
                onClick = {
                    onChoose(
                        SafetyUploadTarget(
                            groupId = group.groupId,
                            groupName = group.name,
                        ),
                    )
                },
            )
        }
        // 群组列表没拉到/已退出时，上次记住的指定群组仍要
        // 明示可选（选中状态不丢），不悄悄变成全部。
        if (!target.isAllGroups &&
            groups.none { it.groupId == target.groupId }
        ) {
            UploadTargetRow(
                selected = true,
                title = L10n.t("只上传到「") +
                    displayGroupName(target.groupName, target.groupId) + "」",
                subtitle = if (groupsLoaded) {
                    L10n.t("指定群组 · 这个群已不在你的群组里，上传会留在") +
                        L10n.t("本机等重新加入；改选上面其它选项可换目标")
                } else {
                    L10n.t("指定群组 · 上次的选择（群组列表读取中…）")
                },
                onClick = { onChoose(target) },
            )
        }
        if (groupsError != null || (!groupsLoaded && !groupsLoading)) {
            OutlinedButton(
                onClick = onReloadGroups,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text(L10n.t("重新加载群组")) }
        } else if (groupsLoading && groups.isEmpty()) {
            Text(
                L10n.t("正在加载群组…"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            )
        }
    }
}

@Composable
private fun UploadTargetRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 4.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = if (selected) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Normal
                    },
                ),
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            )
        }
    }
}

/**
 * 群名可读化：空名或只有标点符号的群名（如「。」「、」）
 * 在列表里无法辨认，显示为未命名群组加群号尾号；
 * 正常群名原样显示，不改服务器数据。
 */
internal fun displayGroupName(name: String?, groupId: String?): String {
    val clean = name?.trim().orEmpty()
    val readable = clean.any { it.isLetterOrDigit() }
    if (readable) return clean
    val tail = groupId?.takeLast(6)?.takeIf { it.isNotBlank() }
    return if (tail == null) L10n.t("未命名群组") else L10n.tp(L10n.t("未命名群组·"), (tail))
}

/** 全部群组的群名后缀：「（「A」、「B」）」；没拉到列表时为空。 */
private fun allGroupsNamesSuffix(groups: List<OwnGroup>): String =
    if (groups.isEmpty()) {
        ""
    } else {
        "（" + groups.joinToString("、") {
            "「${displayGroupName(it.name, it.groupId)}」"
        } + "）"
    }

/**
 * 进行中 SOS 的同步目标明示：指定群组报群名；全部群组报
 * 已解析到的群名清单（还没解析到时直说全部群组）。
 */
private fun sosTargetText(
    activeSos: SosTrackState,
    groups: List<OwnGroup>,
): String {
    val targetId = activeSos.targetGroupId?.takeIf { it.isNotBlank() }
    if (targetId != null) {
        val name = displayGroupName(
            groups.firstOrNull { it.groupId == targetId }?.name
                ?: activeSos.targetGroupName,
            targetId,
        )
        return L10n.tp(L10n.t("指定群组「"), (name), L10n.t("」（只这个群能收到）"))
    }
    val names = activeSos.groupIds.map { id ->
        displayGroupName(
            groups.firstOrNull { it.groupId == id }?.name,
            id,
        )
    }
    return if (names.isNotEmpty()) {
        L10n.t("全部群组（") + names.joinToString("、") { "「$it」" } + "）"
    } else {
        L10n.t("全部群组")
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
