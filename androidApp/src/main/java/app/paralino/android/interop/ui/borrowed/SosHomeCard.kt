package app.paralino.android.interop.ui.borrowed

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import app.paralino.android.interop.borrowed.GeoTrack
import app.paralino.android.interop.borrowed.GroupEventReceiver
import app.paralino.android.interop.borrowed.GroupEventResult
import app.paralino.android.interop.borrowed.SosAlertStore
import app.paralino.android.interop.borrowed.SosEvidenceClient
import app.paralino.android.interop.borrowed.SosEvidenceKind
import app.paralino.android.interop.borrowed.SosEvidenceMeta
import app.paralino.android.interop.borrowed.SosEvidencePhoto
import app.paralino.android.interop.borrowed.SosEvidenceRecorder
import app.paralino.android.interop.borrowed.SosEvidenceText
import app.paralino.android.interop.borrowed.SosTrackClient
import app.paralino.android.interop.borrowed.SosTrackParser
import app.paralino.android.interop.borrowed.SosTrackPoint
import app.paralino.android.interop.borrowed.TrackSession
import app.paralino.android.interop.ui.CopyableText
import app.paralino.android.interop.ui.map.AmapNavResult
import app.paralino.android.interop.ui.map.PeerMapMarker
import app.paralino.android.interop.ui.map.navigateToPeerInAmap
import app.paralino.android.ui.map.maplibre.GenericMapLibreMapWrapper
import app.paralino.android.ui.map.maplibre.MapLayer
import app.paralino.android.ui.map.maplibre.MapLayerStore
import app.paralino.android.ui.map.maplibre.MapLibreMapUiControlledData
import app.paralino.android.ui.map.maplibre.rememberMapLibreMapState
import app.paralino.android.ui.map.maplibre.rememberMapTileFallback
import app.paralino.android.ui.map.maplibre.toMapLatLng
import app.paralino.core.models.location.LatLng
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.Position

/**
 * 接收方主页 SOS 区（第三十五阶段）：挂在登录后主页顶部
 * （OwnMainShellScreen 已登录分支、群组卡上方），不改原地图/
 * 群组页结构。
 *
 * - 群成员 SOS 后：主页顶部显眼红色卡（谁 / 时间 / 位置 /
 *   电量 / 未读数），24 小时内、未点「已处理」的 SOS 都挂，
 *   同一条发到多个群组只算一条；点开详情标已读。
 * - 详情：全屏地图标记（最新位置红点 + 精度圈 + SOS 轨迹线）、
 *   高德导航按钮（复用 navigateToPeerInAmap，WGS-84 入参）、
 *   多条 SOS 可切换。
 * - 关闭口径：点开详情即已读（未读清零、撤通知，红卡保留）；
 *   亲手点「已确认关闭，不再提醒」/「已处理，不再显示」/
 *   红卡「确认关闭（不再提醒）」任一确认动作，都同步落盘
 *   已处理（sosId+全部副本 id）+归档+撤通知，下次登录/
 *   同步重投都不再出现。仅返回键/点弹窗外关闭详情不算
 *   确认，红卡保留防误触把求助清掉。
 * - 轨迹实时更新：主页可见期间每 10 秒轮询 relay
 *   GET /group/sos/track?sosId=&after= 增量合并（契约与容错
 *   解析见 SosTrackClient）；拉不到如实明示并保留上次位置，
 *   服务器说已结束就停轮询。卡片位置/电量随最新轨迹点更新。
 * - 主页轨迹入口：常驻一张白玉嫩粉小卡；有 SOS 时直达 SOS
 *   实时轨迹，没有时打开本机轨迹记录（复用 TrackMapDialog）。
 *
 * 数据来源只读既有信箱落盘（BorrowedStore 家人动态）+
 * GroupEventReceiver 同步，不新增上送；游客不挂（调用方控制）。
 */
@Composable
fun SosHomeSection(
    modifier: Modifier = Modifier,
    /**
     * 紧凑模式（地图主页叠加）：只挂 SOS 红卡，没有 SOS 时
     * 不占地图；常驻轨迹入口只在非紧凑（主壳页）显示。
     * 两种模式都启动信箱接收器并同步——地图主页是登录后
     * 真实落点，接收方不进更多功能也能收到 SOS。
     */
    compact: Boolean = false,
) {
    val context = LocalContext.current
    val store = remember(context) { BorrowedStore(context.applicationContext) }
    val alertStore = remember(context) {
        SosAlertStore(context.applicationContext)
    }
    val trackClient = remember(context) {
        SosTrackClient(context.applicationContext)
    }

    var sosList by remember { mutableStateOf<List<BorrowedEvent>>(emptyList()) }
    var readIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var ownSessions by remember {
        mutableStateOf<List<TrackSession>>(emptyList())
    }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var detailOpen by remember { mutableStateOf(false) }
    var showOwnTracks by remember { mutableStateOf(false) }
    var viewingSession by remember { mutableStateOf<TrackSession?>(null) }
    var deletingSession by remember { mutableStateOf<TrackSession?>(null) }
    var navMessage by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun refreshLocal() {
        val dismissed = alertStore.dismissedIds()
        // 自己发出的 SOS 永不在本机挂接收红卡/未读数量：
        // 本机发件箱里的事件 id/sosId 命中即排除（设备 id
        // 变更后旧副本被拉回本机时也认得出），只有接收端
        // 提醒收到了几条。
        val ownIds = store.loadEvents()
            .filter { !it.isReceived }
            .flatMap { listOfNotNull(it.id, it.sosId) }
            .toSet()
        val cutoff = System.currentTimeMillis() - SOS_ACTIVE_WINDOW_MS
        sosList = store.loadReceived()
            .filter {
                it.kind == BorrowedEventKind.SOS &&
                    it.createdAtMs >= cutoff &&
                    it.sosKey() !in ownIds &&
                    it.id !in ownIds &&
                    // 已处理按 sosId 与事件 id 双口径过滤：同一条
                    // SOS 多群副本 / relay 生成 sosId 时 id 与
                    // sosId 不相等，只查 id 会让红卡清不掉。
                    it.sosKey() !in dismissed &&
                    it.id !in dismissed
            }
            .distinctBy { it.sosKey() }
            .sortedByDescending { it.createdAtMs }
        readIds = alertStore.readIds()
        ownSessions = store.loadTrackSessions()
        nowMs = System.currentTimeMillis()
    }

    // 主页可见期间：先同步一轮信箱，之后每 5 秒读本机落盘
    // （WS 提示收到的 SOS 立刻上卡），每 60 秒再同步一轮兜底。
    LaunchedEffect(Unit) {
        // 旧版本已处理 SOS 回填历史归档（只在有新增时写盘）：
        // 趁本体还在家人动态里补齐，之后被裁剪/清除也不丢历史。
        runCatching { alertStore.backfillHistory(store.loadReceived()) }
        // 先显本机已落盘的 SOS（不等网络），再启动接收器同步补收。
        refreshLocal()
        GroupEventReceiver.start(context.applicationContext)
        // 本机自己有未结束 SOS 时恢复警方信息包周期拍照
        // （主页是登录后落点，不进安全卡也要恢复；幂等）。
        SosEvidenceRecorder.resumeIfActive(context.applicationContext)
        runCatching { GroupEventReceiver.syncOnce(context.applicationContext) }
        refreshLocal()
        var tick = 0
        while (true) {
            delay(5_000L)
            tick += 1
            if (tick % 12 == 0) {
                runCatching {
                    GroupEventReceiver.syncOnce(context.applicationContext)
                }
            }
            refreshLocal()
        }
    }

    val effective = sosList.firstOrNull { it.sosKey() == selectedId }
        ?: sosList.firstOrNull()
    // 未读按 sosId 与事件 id 双口径：任一口径记过已读/
    // 已处理都不再计未读，跨版本更新后不复活。
    val unreadCount = sosList.count {
        it.sosKey() !in readIds && it.id !in readIds
    }

    // ---- 当前 SOS 的轨迹状态（切换 SOS 自动重置，增量游标保留在本状态）----
    var trackPoints by remember(effective?.sosKey()) {
        mutableStateOf<List<SosTrackPoint>>(emptyList())
    }
    var trackAfter by remember(effective?.sosKey()) { mutableLongStateOf(0L) }
    var trackEnded by remember(effective?.sosKey()) { mutableStateOf(false) }
    var trackStatus by remember(effective?.sosKey()) {
        mutableStateOf<String?>(null)
    }
    var trackBattery by remember(effective?.sosKey()) {
        mutableStateOf<Int?>(null)
    }
    var trackError by remember(effective?.sosKey()) {
        mutableStateOf<String?>(null)
    }
    var trackUpdatedAtMs by remember(effective?.sosKey()) {
        mutableStateOf<Long?>(null)
    }
    var refreshNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(effective?.sosKey(), refreshNonce) {
        val sos = effective ?: return@LaunchedEffect
        var after = trackAfter
        while (true) {
            var failed = false
            when (val result = trackClient.fetchTrack(sos.sosKey(), after, sos.groupId)) {
                is GroupEventResult.Success -> {
                    val page = result.data
                    trackPoints = SosTrackParser.mergePoints(
                        trackPoints,
                        page.points,
                    )
                    page.nextAfter?.let { next ->
                        if (next > after) after = next
                        trackAfter = after
                    }
                    trackEnded = page.ended
                    trackStatus = page.status
                    page.latestBatteryPercent?.let { trackBattery = it }
                    trackError = null
                    trackUpdatedAtMs = System.currentTimeMillis()
                    // 还有下一页且游标真推进了：立刻续拉，不等 10 秒；
                    // 游标没动就走正常间隔，防服务器异常时空转。
                    if (page.hasMore && page.nextAfter != null &&
                        page.points.isNotEmpty() && !page.ended
                    ) {
                        continue
                    }
                }
                is GroupEventResult.Failed -> {
                    trackError = result.message
                    failed = true
                }
            }
            if (trackEnded) break
            delay(if (failed) TRACK_RETRY_MS else TRACK_POLL_MS)
        }
    }

    val latestPoint = trackPoints.lastOrNull()
    val displayLat = latestPoint?.lat ?: effective?.lat
    val displayLng = latestPoint?.lng ?: effective?.lng
    val displayBattery = trackBattery ?: latestPoint?.batteryPercent
        ?: effective?.batteryPercent

    fun openDetail(event: BorrowedEvent) {
        selectedId = event.sosKey()
        // 已读双口径同步落盘：确认后立刻更新版本也不丢，
        // 升级后未读数不复活、迟到副本不再弹通知。
        // 全部群组副本 id 一并记已读：无 sosId 的旧事件各副本
        // id 不同，只记当前副本会让迟到副本再弹通知/计未读。
        alertStore.markRead(
            store.loadReceived()
                .filter { it.sosKey() == event.sosKey() }
                .flatMap { listOf(it.sosKey(), it.id) } +
                listOf(event.sosKey(), event.id),
        )
        // 查看即撤系统通知（全部群组副本）：只清未读数字
        // 不撤通知，通知栏那条会一直挂着像没看过，点它
        // 回来还会以为是新求助。未处理红卡仍保留提醒，
        // 彻底消除只认「已处理」。
        BorrowedNotifier.cancelReceivedSos(
            context.applicationContext,
            store.loadReceived().filter { it.sosKey() == event.sosKey() },
        )
        readIds = alertStore.readIds()
        navMessage = null
        detailOpen = true
    }

    fun navigateToSos() {
        val event = effective ?: return
        val lat = displayLat
        val lng = displayLng
        if (lat == null || lng == null) {
            navMessage = L10n.t("对方还没上报位置，暂时没法导航；轨迹到了会自动显示。")
            return
        }
        val result = navigateToPeerInAmap(
            context = context,
            marker = PeerMapMarker(
                markerId = "sos-${event.sosKey()}",
                deviceId = event.senderDeviceId ?: "",
                title = L10n.tp((sosSenderName(event)), L10n.t(" SOS位置")),
                lat = lat,
                lng = lng,
                accuracyMeters = latestPoint?.accuracyMeters
                    ?: event.accuracyMeters,
                capturedAtMs = latestPoint?.capturedAtMs ?: event.createdAtMs,
            ),
            myLocationWgs = null,
        )
        navMessage = when (result) {
            AmapNavResult.AMAP_NAVI -> L10n.t("已打开高德导航，终点是对方最新位置。")
            AmapNavResult.AMAP_ROUTE -> L10n.t("已打开高德路线规划，终点是对方最新位置。")
            AmapNavResult.AMAP_WEB -> L10n.t("没装高德 App，已打开高德网页导航。")
            AmapNavResult.SYSTEM_CHOOSER -> L10n.t("已打开系统地图选择，请选一个地图导航。")
            AmapNavResult.FAILED -> L10n.t("没能打开地图导航，请检查手机里有没有地图 App。")
        }
    }

    // 确认关闭/已处理同一持久化口径：先归档、再同步落盘
    // 已处理（全部副本）、撤通知、刷新列表。落盘在关界面
    // 之前完成，紧接着退出登录/杀进程/同步重投都不复活。
    fun confirmDismiss(event: BorrowedEvent) {
        val copies = store.loadReceived()
            .filter { it.sosKey() == event.sosKey() }
        alertStore.archiveHandled(copies.ifEmpty { listOf(event) })
        alertStore.markDismissed(
            copies.map { it.id } + event.sosKey() + event.id,
        )
        BorrowedNotifier.cancelReceivedSos(
            context.applicationContext, copies,
        )
        detailOpen = false
        selectedId = null
        navMessage = null
        refreshLocal()
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (effective != null) {
            SosAlertCard(
                event = effective,
                otherCount = sosList.size - 1,
                unreadCount = unreadCount,
                ended = trackEnded,
                lat = displayLat,
                lng = displayLng,
                accuracyMeters = latestPoint?.accuracyMeters
                    ?: effective.accuracyMeters,
                batteryPercent = displayBattery,
                trackPointCount = trackPoints.size,
                latestPointAtMs = latestPoint?.capturedAtMs,
                trackError = trackError,
                nowMs = nowMs,
                onClick = { openDetail(effective) },
                onNavigate = { navigateToSos() },
                onCollapse = { confirmDismiss(effective) },
            )
            Spacer(Modifier.height(12.dp))
        }

        // 主页轨迹入口（常驻，非紧凑模式）：有 SOS 直达实时轨迹，
        // 否则本机记录。地图主页紧凑模式不挂，避免遮地图。
        if (!compact) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
                    .clickable {
                        if (effective != null) {
                            openDetail(effective)
                        } else {
                            refreshLocal()
                            showOwnTracks = true
                        }
                    },
                shape = RoundedCornerShape(16.dp),
                elevation = 1.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = L10n.t("轨迹"),
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                effective != null && !trackEnded ->
                                    L10n.tp((sosSenderName(effective)), L10n.t(" 的 SOS 轨迹")) +
                                        L10n.t("正在实时更新，点这里看地图")
                                effective != null ->
                                    L10n.tp((sosSenderName(effective)), L10n.t(" 的 SOS 已结束，")) +
                                        L10n.t("点这里看轨迹")
                                ownSessions.isNotEmpty() ->
                                    L10n.tp(L10n.t("查看我的轨迹记录（"), (ownSessions.size), L10n.t(" 段）"))
                                else -> L10n.t("查看我的轨迹记录")
                            },
                            style = MaterialTheme.typography.body2,
                            color = if (effective != null) {
                                AppColors.roseStrong
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.75f)
                            },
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
        }

        navMessage?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.body2,
                color = AppColors.accentDark,
            )
        }
    }

    if (detailOpen && effective != null) {
        SosDetailDialog(
            event = effective,
            allSos = sosList,
            readIds = readIds,
            trackPoints = trackPoints,
            ended = trackEnded,
            status = trackStatus,
            batteryPercent = displayBattery,
            trackError = trackError,
            trackUpdatedAtMs = trackUpdatedAtMs,
            navMessage = navMessage,
            nowMs = nowMs,
            onSelect = { openDetail(it) },
            onNavigate = { navigateToSos() },
            onRefreshTrack = { refreshNonce += 1 },
            onDismissSos = { confirmDismiss(effective) },
            // 亲手点确认关闭：与已处理同口径持久化，下次登录
            // 不再出现；返回键/点弹窗外走 onClose 只关详情。
            onConfirmClose = { confirmDismiss(effective) },
            onClose = { detailOpen = false },
        )
    }

    if (showOwnTracks) {
        AlertDialog(
            onDismissRequest = { showOwnTracks = false },
            title = { Text(L10n.t("我的轨迹记录")) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (ownSessions.isEmpty()) {
                        Text(
                            L10n.t("还没有轨迹记录。位置共享开启时会自动记录") +
                                L10n.t("（默认开），也可以在「更多功能」里手动记录；") +
                                L10n.t("轨迹只存本机。"),
                            style = MaterialTheme.typography.body2,
                        )
                    } else {
                        ownSessions.asReversed().take(20).forEach { session ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        showOwnTracks = false
                                        viewingSession = session
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = formatSosTime(session.startedAtMs) +
                                        " · ${session.sourceText()}" +
                                        if (session.isOpen) L10n.t(" · 正在记录") else "",
                                    style = MaterialTheme.typography.body1.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                                Text(
                                    text = L10n.t("里程 ") +
                                        GeoTrack.humanDistance(
                                            session.distanceMeters,
                                        ) +
                                        L10n.t(" · 时长 ") +
                                        GeoTrack.humanDuration(session.durationMs) +
                                        L10n.tp(" · ", (session.points.size), L10n.t(" 个点")),
                                    style = MaterialTheme.typography.body2,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.72f),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showOwnTracks = false }) {
                    Text(L10n.t("关闭"))
                }
            },
        )
    }

    viewingSession?.let { session ->
        TrackMapDialog(
            session = session,
            onDismiss = { viewingSession = null },
            onDeleteRequest = { deletingSession = session },
        )
    }
    deletingSession?.let { session ->
        AlertDialog(
            onDismissRequest = { deletingSession = null },
            title = { Text(L10n.t("删除这段轨迹？")) },
            text = { Text(L10n.t("删了就找不回来了，只删本机这一段记录。")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.deleteTrackSession(session.id)
                        deletingSession = null
                        viewingSession = null
                        refreshLocal()
                    },
                ) { Text(L10n.t("删除"), color = MaterialTheme.colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingSession = null }) {
                    Text(L10n.t("先不删"))
                }
            },
        )
    }
}

// ---------------------------------------------------------------- 主页红卡

@Composable
private fun SosAlertCard(
    event: BorrowedEvent,
    otherCount: Int,
    unreadCount: Int,
    ended: Boolean,
    lat: Double?,
    lng: Double?,
    accuracyMeters: Float?,
    batteryPercent: Int?,
    trackPointCount: Int,
    latestPointAtMs: Long?,
    trackError: String?,
    nowMs: Long,
    onClick: () -> Unit,
    onNavigate: () -> Unit,
    onCollapse: () -> Unit,
) {
    // SOS 卡固定浅红底 + 深墨字：深浅主题下都显眼可读。
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(2.dp, AppColors.roseStrong, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        elevation = 4.dp,
        backgroundColor = Color(0xF2FFF1F2), // 白玉毛玻璃：嫩粉近不透明，不透地图
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(AppColors.roseStrong)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "SOS",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = L10n.tp((sosSenderName(event)), L10n.t(" 发出求助")),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = AppColors.ink,
                    modifier = Modifier.weight(1f),
                )
                if (unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(percent = 50))
                            .background(AppColors.roseStrong)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = L10n.tp(L10n.t("未读 "), (unreadCount)),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.tp(L10n.t("时间："), (formatSosTime(event.createdAtMs))) +
                    "（${relativeSosTime(event.createdAtMs, nowMs)}）" +
                    if (ended) L10n.t(" · 已结束") else L10n.t(" · 求助中"),
                style = MaterialTheme.typography.body2,
                color = AppColors.ink,
            )
            // SOS 坐标长按复制纯坐标，方便粘贴到地图/发给救援；
            // 没带位置时不复制提示文案。
            CopyableText(
                text = L10n.t("位置：") + if (lat != null && lng != null) {
                    formatCoords(lat, lng) +
                        (accuracyMeters?.takeIf { it > 0f }
                            ?.let { L10n.tp(L10n.t(" · 精度约 "), (it.toInt()), L10n.t(" 米")) } ?: "")
                } else {
                    L10n.t("对方求助时没带位置，轨迹到了会自动显示")
                },
                copyText = if (lat != null && lng != null) {
                    formatCoords(lat, lng)
                } else {
                    ""
                },
                copyLabel = L10n.t("经纬度"),
                style = MaterialTheme.typography.body2,
                color = AppColors.ink,
            )
            Text(
                text = L10n.t("电量：") + (batteryPercent?.let { "$it%" } ?: L10n.t("未知")) +
                    when {
                        trackPointCount > 0 ->
                            L10n.tp(L10n.t(" · 轨迹 "), (trackPointCount), L10n.t(" 个点")) +
                                (latestPointAtMs?.let {
                                    L10n.tp(L10n.t("，最新位置 "), (relativeSosTime(it, nowMs)))
                                } ?: "")
                        trackError != null -> L10n.t(" · 轨迹还没拉到，先显示求助时位置")
                        else -> L10n.t(" · 正在拉取实时轨迹…")
                    },
                style = MaterialTheme.typography.body2,
                color = AppColors.ink,
            )
            if (otherCount > 0) {
                Text(
                    text = L10n.tp(L10n.t("另外还有 "), (otherCount), L10n.t(" 条 SOS，点开详情可切换查看。")),
                    style = MaterialTheme.typography.body2,
                    color = AppColors.accentDark,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onClick,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = AppColors.roseStrong,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        L10n.t("查看详情和轨迹"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                OutlinedButton(
                    onClick = onNavigate,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        L10n.t("高德导航去找TA"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.roseStrong,
                    )
                }
            }
            // 确认关闭即持久化已处理：下次登录不再挂红卡，
            // 内容归档到消息与 SOS 记录可重看。
            TextButton(
                onClick = onCollapse,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(
                    L10n.t("确认关闭（不再提醒）"),
                    color = AppColors.roseStrong,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 详情

/**
 * SOS 详情（主页与历史记录共用）：[onDismissSos] 为 null 时
 * 是已处理历史重看模式——不显示已处理/确认关闭按钮，关闭
 * 只关窗口；未处理时两按钮都走持久化已处理口径。
 */
@Composable
internal fun SosDetailDialog(
    event: BorrowedEvent,
    allSos: List<BorrowedEvent>,
    readIds: Set<String>,
    trackPoints: List<SosTrackPoint>,
    ended: Boolean,
    status: String?,
    batteryPercent: Int?,
    trackError: String?,
    trackUpdatedAtMs: Long?,
    navMessage: String?,
    nowMs: Long,
    onSelect: (BorrowedEvent) -> Unit,
    onNavigate: () -> Unit,
    onRefreshTrack: () -> Unit,
    onDismissSos: (() -> Unit)?,
    onClose: () -> Unit,
    onConfirmClose: (() -> Unit)? = null,
) {
    var followLatest by remember(event.sosKey()) { mutableStateOf(true) }
    val latestPoint = trackPoints.lastOrNull()
    val displayLat = latestPoint?.lat ?: event.lat
    val displayLng = latestPoint?.lng ?: event.lng
    val mapPoints = trackPoints.ifEmpty {
        if (event.lat != null && event.lng != null) {
            listOf(
                SosTrackPoint(
                    lat = event.lat,
                    lng = event.lng,
                    capturedAtMs = event.createdAtMs,
                    accuracyMeters = event.accuracyMeters,
                    batteryPercent = event.batteryPercent,
                ),
            )
        } else {
            emptyList()
        }
    }
    val distanceMeters = GeoTrack.totalDistanceMeters(
        trackPoints.map { it.toTrackPoint() },
    )

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background),
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(16.dp),
                elevation = 3.dp,
                backgroundColor = Color(0xF2FFF1F2), // 白玉毛玻璃：嫩粉近不透明，不透地图
            ) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = onClose,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(L10n.t("← 返回"), fontSize = 15.sp, color = AppColors.ink)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = L10n.tp(L10n.t("SOS 详情 · "), (sosSenderName(event))),
                                style = MaterialTheme.typography.subtitle1
                                    .copy(fontWeight = FontWeight.Bold),
                                color = AppColors.ink,
                            )
                            Text(
                                text = formatSosTime(event.createdAtMs) +
                                    "（${relativeSosTime(event.createdAtMs, nowMs)}）" +
                                    if (ended) {
                                        L10n.t(" · 已结束")
                                    } else {
                                        L10n.t(" · 求助中，轨迹每 10 秒更新")
                                    },
                                style = MaterialTheme.typography.body2,
                                color = AppColors.inkSecondary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (ended) {
                                        AppColors.inkSecondary
                                    } else {
                                        AppColors.roseStrong
                                    },
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = if (ended) L10n.t("已结束") else "SOS",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (allSos.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            allSos.take(4).forEach { other ->
                                val selected = other.sosKey() == event.sosKey()
                                Button(
                                    onClick = { onSelect(other) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    elevation = ButtonDefaults.elevation(
                                        defaultElevation = 0.dp,
                                        pressedElevation = 0.dp,
                                    ),
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = if (selected) {
                                            AppColors.roseStrong
                                        } else {
                                            Color.White
                                        },
                                        contentColor = if (selected) {
                                            Color.White
                                        } else {
                                            AppColors.ink
                                        },
                                    ),
                                ) {
                                    Text(
                                        text = sosSenderName(other) +
                                            if (other.sosKey() !in readIds &&
                                                other.id !in readIds
                                            ) {
                                                L10n.t(" ·未读")
                                            } else {
                                                ""
                                            },
                                        fontSize = 14.sp,
                                        fontWeight = if (selected) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp),
            ) {
                if (mapPoints.isEmpty()) {
                    Card(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        elevation = 2.dp,
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = L10n.t("还没有位置"),
                                style = MaterialTheme.typography.subtitle1
                                    .copy(fontWeight = FontWeight.Bold),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = L10n.t("对方求助时没带位置。") +
                                    (trackError ?: L10n.t("正在等对方上报轨迹，到了会自动显示在地图上。")),
                                style = MaterialTheme.typography.body2,
                            )
                        }
                    }
                } else {
                    SosTrackMap(
                        points = mapPoints,
                        hasTrackLine = trackPoints.size >= 2,
                        followLatest = followLatest,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(16.dp),
                elevation = 3.dp,
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    CopyableText(
                        text = L10n.t("最新位置：") + if (displayLat != null &&
                            displayLng != null
                        ) {
                            formatCoords(displayLat, displayLng)
                        } else {
                            L10n.t("未知")
                        },
                        copyText = if (displayLat != null &&
                            displayLng != null
                        ) {
                            formatCoords(displayLat, displayLng)
                        } else {
                            ""
                        },
                        copyLabel = L10n.t("经纬度"),
                        style = MaterialTheme.typography.body1
                            .copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = L10n.t("电量：") +
                            (batteryPercent?.let { "$it%" } ?: L10n.t("未知")) +
                            L10n.tp(L10n.t(" · 轨迹 "), (trackPoints.size), L10n.t(" 个点")) +
                            if (trackPoints.size >= 2) {
                                L10n.t(" · 里程 ") + GeoTrack.humanDistance(distanceMeters)
                            } else {
                                ""
                            } +
                            (latestPoint?.let {
                                L10n.tp(L10n.t(" · 最新位置 "), (relativeSosTime(it.capturedAtMs, nowMs)))
                            } ?: ""),
                        style = MaterialTheme.typography.body2,
                    )
                    Text(
                        text = when {
                            ended -> L10n.t("这条 SOS 已结束") +
                                (status?.let { "（$it）" } ?: "") +
                                L10n.t("，轨迹停在最后上报的位置。")
                            trackError != null ->
                                L10n.tp((trackError), L10n.t("。地图上是上次拿到的位置，")) +
                                    L10n.t("不是实时位置，请留意时间。")
                            trackUpdatedAtMs != null ->
                                L10n.tp(L10n.t("轨迹已更新（"), (relativeSosTime(trackUpdatedAtMs, nowMs)), L10n.t("拉取），")) +
                                    L10n.t("红点是对方最新位置，深玫红点是轨迹起点。")
                            else -> L10n.t("正在拉取实时轨迹…")
                        },
                        style = MaterialTheme.typography.body2,
                        color = if (trackError != null && !ended) {
                            AppColors.roseStrong
                        } else {
                            MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
                        },
                    )
                    navMessage?.let { message ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.body2,
                            color = AppColors.accentDark,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    // 警方信息包：设备/网络信息 + 发送时与每 5 分钟
                    // 的前/后照片、屏幕截图。历史记录复用同一详情，
                    // 自动受益；信息只来自事件 sosInfo 与 relay
                    // 证据元数据，缺失明示未知。
                    SosEvidenceSection(
                        event = event,
                        batteryPercent = batteryPercent,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = L10n.t("地图跟随最新位置"),
                            style = MaterialTheme.typography.body2,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = followLatest,
                            onCheckedChange = { followLatest = it },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onNavigate,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = AppColors.roseStrong,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                L10n.t("高德导航去找TA"),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        OutlinedButton(
                            onClick = onRefreshTrack,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(L10n.t("立即刷新轨迹")) }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 两确认动作纵排全宽：大字号下不挤压截断，
                    // 文案明示点了就不再提醒（返回键才保留红卡）。
                    if (onDismissSos != null) {
                        OutlinedButton(
                            onClick = onDismissSos,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(L10n.t("已处理，不再显示")) }
                        Spacer(Modifier.height(4.dp))
                    }
                    TextButton(
                        onClick = onConfirmClose ?: onClose,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            if (onConfirmClose != null) {
                                L10n.t("已确认关闭，不再提醒")
                            } else {
                                L10n.t("关闭")
                            },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 警方信息包

/**
 * SOS 详情「警方信息包」区：sosInfo 信息行 + 证据照片/截图清单。
 * 元数据按 event.groupId + sosKey 拉 relay；照片点击下载到缓存
 * 后弹窗看大图。还没上传/拉不到都明示原因并给刷新，不编造。
 */
@Composable
private fun SosEvidenceSection(
    event: BorrowedEvent,
    batteryPercent: Int?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember(context) {
        SosEvidenceClient(context.applicationContext)
    }
    var meta by remember(event.sosKey(), event.groupId) {
        mutableStateOf<SosEvidenceMeta?>(null)
    }
    var loading by remember(event.sosKey(), event.groupId) {
        mutableStateOf(false)
    }
    var error by remember(event.sosKey(), event.groupId) {
        mutableStateOf<String?>(null)
    }
    var refreshNonce by remember(event.sosKey()) { mutableIntStateOf(0) }
    var downloadingId by remember(event.sosKey()) {
        mutableStateOf<String?>(null)
    }
    var viewingPhoto by remember(event.sosKey()) {
        mutableStateOf<Pair<SosEvidencePhoto, Bitmap>?>(null)
    }

    LaunchedEffect(event.sosKey(), event.groupId, refreshNonce) {
        val groupId = event.groupId?.takeIf { it.isNotBlank() }
        if (groupId == null) {
            error = L10n.t("这条 SOS 没带群组信息，拉不到照片和截图清单。")
            return@LaunchedEffect
        }
        loading = true
        when (val result = client.fetchEvidence(groupId, event.sosKey())) {
            is GroupEventResult.Success -> {
                meta = result.data
                error = null
            }
            is GroupEventResult.Failed -> error = result.message
        }
        loading = false
    }

    // sosInfo 优先认 relay 证据元数据（盖章最全），拉不到时
    // 用事件自带的；都没有明示没带信息包。
    val info = meta?.sosInfo ?: event.sosInfo
    Text(
        text = L10n.t("警方信息包（家人确认安危、必要时提供给警方找人）"),
        style = MaterialTheme.typography.body1
            .copy(fontWeight = FontWeight.Bold),
        color = AppColors.roseStrong,
    )
    SosEvidenceText.infoLines(info, batteryPercent).forEach { line ->
        Text(text = line, style = MaterialTheme.typography.body2)
    }
    meta?.expiresAtMs?.let { expiresAt ->
        Text(
            text = L10n.t("照片和截图在服务器保留到 ") +
                SosEvidenceText.formatClock(expiresAt) + L10n.t("，之后删除。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
    }
    Spacer(Modifier.height(4.dp))
    when {
        loading && meta == null -> Text(
            text = L10n.t("正在拉取照片和截图清单…"),
            style = MaterialTheme.typography.body2,
        )
        meta == null -> Text(
            text = (error ?: L10n.t("照片和截图清单还没拉到。")) +
                L10n.t("对方发送时会拍前置、后置照片各一张，之后每 5 分钟") +
                L10n.t("再拍照片加屏幕截图；可能还没上传或对方没授权摄像头/截图，") +
                L10n.t("稍后点下面刷新再看。"),
            style = MaterialTheme.typography.body2,
            color = AppColors.roseStrong,
        )
        meta!!.photos.isEmpty() -> Text(
            text = L10n.t("还没收到照片/截图：对方发送时会拍前置、后置照片各一张，") +
                L10n.t("之后每 5 分钟再拍照片加屏幕截图；可能还没上传完成，") +
                L10n.t("或对方没授权摄像头/截图，稍后点下面刷新再看。"),
            style = MaterialTheme.typography.body2,
            color = AppColors.roseStrong,
        )
        else -> {
            if (error != null) {
                Text(
                    text = L10n.tp(L10n.t("清单刷新没成功（"), (error), L10n.t("），下面是上次拉到的。")),
                    style = MaterialTheme.typography.body2,
                    color = AppColors.roseStrong,
                )
            }
            meta!!.photos.forEach { photo ->
                OutlinedButton(
                    onClick = {
                        val groupId = event.groupId
                            ?.takeIf { it.isNotBlank() }
                            ?: return@OutlinedButton
                        if (downloadingId != null) return@OutlinedButton
                        downloadingId = photo.id
                        scope.launch {
                            when (
                                val result = client.downloadPhoto(
                                    groupId, event.sosKey(), photo.id,
                                )
                            ) {
                                is GroupEventResult.Success -> {
                                    val bitmap = withContext(Dispatchers.IO) {
                                        decodeEvidenceBitmap(result.data)
                                    }
                                    if (bitmap != null) {
                                        viewingPhoto = photo to bitmap
                                    } else {
                                        error = L10n.t("这张照片下载到了但打不开") +
                                            L10n.t("（文件可能损坏），可刷新后重试。")
                                    }
                                }
                                is GroupEventResult.Failed ->
                                    error = result.message
                            }
                            downloadingId = null
                        }
                    },
                    enabled = downloadingId == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(vertical = 2.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = if (downloadingId == photo.id) {
                            L10n.tp(L10n.t("正在下载"), (SosEvidenceKind.label(photo.kind)), "…")
                        } else {
                            SosEvidenceText.photoButtonText(photo)
                        },
                    )
                }
            }
        }
    }
    OutlinedButton(
        onClick = { refreshNonce += 1 },
        enabled = !loading,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(if (loading) L10n.t("正在刷新警方信息包…") else L10n.t("刷新警方信息包"))
    }

    viewingPhoto?.let { (photo, bitmap) ->
        AlertDialog(
            onDismissRequest = { viewingPhoto = null },
            title = {
                Text(
                    SosEvidenceKind.label(photo.kind) +
                        (photo.capturedAtMs?.let {
                            " · " + SosEvidenceText.formatClock(it)
                        } ?: ""),
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 560.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription =
                            SosEvidenceKind.label(photo.kind),
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = L10n.t("这是对方 SOS 警方信息包里的") +
                            SosEvidenceKind.label(photo.kind) +
                            L10n.t("，必要时可提供给警方找人。"),
                        style = MaterialTheme.typography.body2,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingPhoto = null }) {
                    Text(L10n.t("关闭"))
                }
            },
        )
    }
}

/** 解码证据照片（长边超过 2048 先降采样，防大图爆内存）。 */
private fun decodeEvidenceBitmap(file: java.io.File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}

// ---------------------------------------------------------------- SOS 地图

/**
 * SOS 轨迹地图：轨迹线（嫩红）+ 起点 + 最新位置红点/精度圈。
 * 坐标 WGS-84 入参，上图转 GCJ-02。跟随开启时新点到达自动
 * 移镜头到最新位置；关掉后只在首次定位，不抢用户拖动。
 */
@Composable
private fun SosTrackMap(
    points: List<SosTrackPoint>,
    hasTrackLine: Boolean,
    followLatest: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var mapLoaded by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var cameraMoved by remember { mutableStateOf(false) }
    val mapLayerStore = remember(context) { MapLayerStore(context) }
    var mapLayer by remember { mutableStateOf(mapLayerStore.load()) }
    var trafficTimestampMs by remember {
        mutableLongStateOf(System.currentTimeMillis())
    }
    val tileFallback = rememberMapTileFallback(
        requestedLayer = mapLayer,
        reloadNonce = reloadNonce,
    )
    val darkTheme = isSystemInDarkTheme()
    val latest = points.lastOrNull()

    val mapState = key(reloadNonce) {
        rememberMapLibreMapState(
            mapsSDKProvider = null,
            isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
            isSystemInDarkTheme = darkTheme,
            mapLayer = tileFallback.effectiveLayer,
            trafficTimestampMs = trafficTimestampMs,
            tileSource = tileFallback.source,
            content = {
                if (hasTrackLine) SosTrackPolyline(points = points)
                if (points.size >= 2) {
                    SosTrackDot(
                        id = "sos-track-start",
                        point = points.first(),
                        color = AppColors.accentDark,
                        radiusMeters = 16.0,
                    )
                }
                latest?.let { point ->
                    point.accuracyMeters?.takeIf { it > 0f }?.let { accuracy ->
                        SosTrackDot(
                            id = "sos-accuracy",
                            point = point,
                            color = AppColors.roseStrong.copy(alpha = 0.22f),
                            radiusMeters = accuracy.toDouble()
                                .coerceIn(24.0, 600.0),
                        )
                    }
                    SosTrackDot(
                        id = "sos-latest-ring",
                        point = point,
                        color = Color.White,
                        radiusMeters = 24.0,
                    )
                    SosTrackDot(
                        id = "sos-latest",
                        point = point,
                        color = AppColors.roseStrong,
                        radiusMeters = 15.0,
                    )
                }
            },
        )
    }

    LaunchedEffect(mapLoaded, latest?.capturedAtMs, followLatest) {
        if (!mapLoaded) return@LaunchedEffect
        if (!followLatest && cameraMoved) return@LaunchedEffect
        val point = latest ?: return@LaunchedEffect
        val display = LatLng(point.lat, point.lng).toMapLatLng()
        runCatching {
            mapState.setCameraPosition(
                CameraPosition(
                    center = Position(
                        latitude = display.lat,
                        longitude = display.lng,
                    ),
                    zoom = 16.0,
                    bearing = 0.0,
                    pitch = 0.0,
                ),
            )
        }
        cameraMoved = true
    }

    Box(modifier = modifier.clip(RoundedCornerShape(16.dp))) {
        GenericMapLibreMapWrapper(
            modifier = Modifier.fillMaxSize(),
            mapData = MapLibreMapUiControlledData(
                mapState = mapState,
                contentPadding = PaddingValues(16.dp),
                isCompactAttribution = true,
            ),
            onMapClick = {},
            onMapLongClick = {},
            onMapLoaded = {
                mapLoaded = true
                tileFallback.onMapLoaded()
            },
            onMapAttributionExpanded = {},
            onMapLoadTimeout = {
                if (tileFallback.onLoadTimeout(tileFallback.loadTimeoutMs())) mapLoaded = true
            },
            loadAttemptKey = tileFallback.effectiveLayer.name +
                tileFallback.source.name + reloadNonce + trafficTimestampMs,
            // 谷歌慢源延长 Idle 超时，加载中不误报失败。
            loadTimeoutMs = tileFallback.loadTimeoutMs(),
        )

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapLayer.entries.forEach { layer ->
                val selected = layer == mapLayer
                Button(
                    onClick = {
                        mapLayer = layer
                        mapLayerStore.save(layer)
                        if (layer == MapLayer.TRAFFIC) {
                            trafficTimestampMs = System.currentTimeMillis()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp),
                    shape = RoundedCornerShape(10.dp),
                    elevation = ButtonDefaults.elevation(
                        defaultElevation = 0.dp,
                        pressedElevation = 0.dp,
                    ),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = if (selected) {
                            AppColors.accentDark
                        } else {
                            Color.White.copy(alpha = 0.92f)
                        },
                        contentColor = if (selected) {
                            Color.White
                        } else {
                            AppColors.ink
                        },
                    ),
                ) {
                    Text(
                        text = layer.label,
                        fontSize = 15.sp,
                        fontWeight = if (selected) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                    )
                }
            }
        }

        if (tileFallback.failed) {
            Card(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
                shape = RoundedCornerShape(16.dp),
                elevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = L10n.t("地图还没加载出来"),
                        style = MaterialTheme.typography.subtitle1
                            .copy(fontWeight = FontWeight.Bold),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = (tileFallback.failureReason?.let {
                            L10n.t("失败原因：") + it + "。"
                        } ?: L10n.t("可能是网络慢，或地图瓦片暂时连不上。")) +
                            L10n.t("轨迹点还在，检查网络后点重试；") +
                            L10n.t("也可以直接点下面「高德导航去找TA」。"),
                        style = MaterialTheme.typography.body2,
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = {
                            mapLoaded = false
                            tileFallback.prepareRetry()
                            reloadNonce += 1
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = AppColors.accentDark,
                            contentColor = Color.White,
                        ),
                    ) { Text(L10n.t("重试加载地图")) }
                }
            }
        }
    }
}

@Composable
private fun SosTrackPolyline(points: List<SosTrackPoint>) {
    if (points.size < 2) return
    val line = remember(points) {
        LineString(
            coordinates = points.map { point ->
                val display = LatLng(point.lat, point.lng).toMapLatLng()
                Position(longitude = display.lng, latitude = display.lat)
            },
        )
    }
    val source = rememberGeoJsonSource(
        data = remember(line) { GeoJsonData.Features(line) },
    )
    LineLayer(
        id = "sos-track-polyline",
        source = source,
        color = const(AppColors.roseStrong),
        width = const(5.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
        sortKey = const(12f),
    )
}

@Composable
private fun SosTrackDot(
    id: String,
    point: SosTrackPoint,
    color: Color,
    radiusMeters: Double,
) {
    val polygon = remember(point.lat, point.lng, radiusMeters) {
        fenceCirclePolygon(
            LatLng(point.lat, point.lng).toMapLatLng(),
            radiusMeters,
        )
    }
    val source = rememberGeoJsonSource(
        data = remember(polygon) { GeoJsonData.Features(polygon) },
    )
    FillLayer(
        id = id,
        source = source,
        color = const(color),
        outlineColor = const(Color.White),
        sortKey = const(14f),
    )
}

// ---------------------------------------------------------------- 文案工具

private const val SOS_ACTIVE_WINDOW_MS = 24L * 60L * 60L * 1000L
private const val TRACK_POLL_MS = 10_000L
private const val TRACK_RETRY_MS = 20_000L

/**
 * 这次 SOS 的标识：优先事件自带 sosId（发送方与事件 id 相同，
 * 见 BorrowedSafetyCard.sendSos），旧事件没 sosId 时用事件 id。
 * 已读/已处理/轨迹拉取都按这个键，同一条发多群只算一条。
 */
internal fun BorrowedEvent.sosKey(): String =
    sosId?.takeIf { it.isNotBlank() } ?: id

internal fun sosSenderName(event: BorrowedEvent): String =
    event.senderDisplayName?.takeIf { it.isNotBlank() } ?: L10n.t("家人")

internal fun formatCoords(lat: Double, lng: Double): String =
    "%.5f, %.5f".format(Locale.US, lat, lng)

internal fun formatSosTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ms))

internal fun relativeSosTime(ms: Long, nowMs: Long): String {
    val diffSec = ((nowMs - ms) / 1000).coerceAtLeast(0)
    return when {
        diffSec < 10 -> L10n.t("刚刚")
        diffSec < 60 -> L10n.tp((diffSec), L10n.t(" 秒前"))
        diffSec < 3600 -> L10n.tp((diffSec / 60), L10n.t(" 分钟前"))
        diffSec < 86_400 -> L10n.tp((diffSec / 3600), L10n.t(" 小时前"))
        else -> formatSosTime(ms)
    }
}
