package app.paralino.android.interop.ui.borrowed

import app.paralino.android.utils.L10n

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Slider
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import app.paralino.android.interop.borrowed.FenceShape
import app.paralino.android.interop.borrowed.FenceVertex
import app.paralino.android.interop.borrowed.GeoTrack
import app.paralino.android.interop.borrowed.PlaceFence
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.group.OwnGroupMember
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.ui.map.MyLocationResult
import app.paralino.android.ui.map.OneShotMyLocationLocator
import app.paralino.android.ui.map.hasMyLocationPermission
import app.paralino.android.ui.map.maplibre.GenericMapLibreMapWrapper
import app.paralino.android.ui.map.maplibre.MapLayer
import app.paralino.android.ui.map.maplibre.MapLayerStore
import app.paralino.android.ui.map.maplibre.MapLibreMapUiControlledData
import app.paralino.android.ui.map.maplibre.fromMapLatLng
import app.paralino.android.ui.map.maplibre.rememberMapLibreMapState
import app.paralino.android.ui.map.maplibre.rememberMapTileFallback
import app.paralino.android.ui.map.maplibre.toMapLatLng
import app.paralino.core.models.location.LatLng
import app.paralino.core.ui.theme.AppColors
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Position

/**
 * 地点围栏地图编辑器（全屏对话框）：直接在高德地图上建/改围栏。
 *
 * - 圆形：点地图放标记点，半径滑杆/输入（50–2000 米），地图实时画圆预览；
 * - 手画：手指在地图上描多边形（描画模式下拖动即描，地图不平移），
 *   也可逐点点选；≥3 点后「闭合围栏」预览填充，保存。
 * - 坐标口径：地图点选回来的已是 WGS-84（GenericMapLibreMapWrapper
 *   内转回），手描的屏幕点先按墨卡托反算出 GCJ-02 展示坐标再转回
 *   WGS-84；上图预览统一转 GCJ-02。存储永远 WGS-84。手描反算必须
 *   把触摸的物理像素除以屏幕密度换成 dp（MapLibre 缩放口径是
 *   512dp 世界宽），漏除会把离中心距离放大密度倍、围栏与手指
 *   位置对不上（2026-12-15 真机）；进入描画先把地图回正北、去
 *   倾斜，透视下屏幕点无法用平面墨卡托反算。
 * - 监测对象可选我自己或指定群组的某一位成员（先选群再选人，
 *   排除自己）；选中成员即按 LOCATION_SHARE 向他请求一次位置
 *   （常设授权命中免弹，否则对方手机弹窗明示理由），收到位置后
 *   地图移到他那里、圆形围栏标记直接放到他位置；他进出围栏的
 *   提醒检测不在本页（任务 B）。监测对象随草稿 watch* 一并保存。
 * - 「定位到我」走 OneShotMyLocationLocator 现场新定位（不再只读
 *   lastKnown 旧位置），定位中按钮禁用，失败原因明示在顶部卡片。
 * - 保存只回交草稿给调用方（更多功能页），由调用方写 relay parity
 *   记录 + 本机缓存；本页除成员定位请求外不直接联网。
 */
private enum class EditorInteraction { MOVE, TAP, DRAW }

@Composable
fun FenceMapEditorDialog(
    initial: PlaceFence?,
    hasGroup: Boolean,
    startWithPolygon: Boolean = false,
    /** 可选监测对象的群组列表（调用方已拉到的群组）。 */
    groups: List<OwnGroup> = emptyList(),
    /** 按群组拉成员（调用方接 ParityClient.members）；抛错时本页明示。 */
    onLoadMembers: suspend (String) -> List<OwnGroupMember> =
        { emptyList() },
    onDismiss: () -> Unit,
    onSave: (PlaceFence) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        FenceMapEditorScreen(
            initial = initial,
            hasGroup = hasGroup,
            startWithPolygon = startWithPolygon,
            groups = groups,
            onLoadMembers = onLoadMembers,
            onDismiss = onDismiss,
            onSave = onSave,
        )
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun FenceMapEditorScreen(
    initial: PlaceFence?,
    hasGroup: Boolean,
    startWithPolygon: Boolean,
    groups: List<OwnGroup>,
    onLoadMembers: suspend (String) -> List<OwnGroupMember>,
    onDismiss: () -> Unit,
    onSave: (PlaceFence) -> Unit,
) {
    val context = LocalContext.current
    var settingsPanelExpanded by remember { mutableStateOf(true) }
    var shape by remember {
        mutableStateOf(
            initial?.shape
                ?: if (startWithPolygon) FenceShape.POLYGON else FenceShape.CIRCLE,
        )
    }
    var interaction by remember {
        mutableStateOf(
            if (startWithPolygon && initial == null) {
                EditorInteraction.DRAW
            } else {
                EditorInteraction.TAP
            },
        )
    }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var center by remember {
        mutableStateOf(
            initial?.takeIf { it.shape == FenceShape.CIRCLE }
                ?.let { LatLng(it.lat, it.lng) },
        )
    }
    var radiusMeters by remember {
        mutableStateOf(
            (initial?.takeIf { it.shape == FenceShape.CIRCLE }
                ?.radiusMeters ?: 200).toFloat(),
        )
    }
    var radiusText by remember {
        mutableStateOf(radiusMeters.toInt().toString())
    }
    var vertices by remember {
        mutableStateOf(initial?.polygon ?: emptyList())
    }
    var polygonClosed by remember {
        mutableStateOf(initial?.isPolygon == true)
    }
    var notifyEnter by remember {
        mutableStateOf(initial?.notifyOnEnter ?: true)
    }
    var notifyExit by remember {
        mutableStateOf(initial?.notifyOnExit ?: true)
    }
    var groupScope by remember {
        mutableStateOf(initial?.scopeType == "group")
    }
    // 监测对象：false = 我自己；true = 指定群组成员（编辑已有回填）。
    var watchMemberMode by remember {
        mutableStateOf(initial?.isWatchingMember == true)
    }
    var watchDeviceId by remember { mutableStateOf(initial?.watchDeviceId) }
    var watchName by remember { mutableStateOf(initial?.watchName) }
    var watchGroupId by remember { mutableStateOf(initial?.watchGroupId) }
    var watchGroupName by remember {
        mutableStateOf(initial?.watchGroupName)
    }
    // 同账号合并成员的全部设备 id：对方实际回位置的设备可能不是
    // 代表 deviceId，匹配 peerLocation 时一并认。
    var watchDeviceIds by remember {
        mutableStateOf(
            listOfNotNull(initial?.watchDeviceId),
        )
    }
    var watchPickerExpanded by remember { mutableStateOf(false) }
    var watchMembers by remember {
        mutableStateOf<List<OwnGroupMember>>(emptyList())
    }
    var watchMembersLoading by remember { mutableStateOf(false) }
    var watchMessage by remember { mutableStateOf<String?>(null) }
    // 已向哪位成员发了定位请求、还没把地图移到他那里；收到
    // peerLocation 后只移一次，不跟随后续更新抢地图。
    var pendingWatchLocateDeviceId by remember {
        mutableStateOf<String?>(null)
    }
    // 本次请求发出时刻：区分旧会话的拒绝/旧位置，避免误判本次结果。
    var pendingWatchLocateSinceMs by remember { mutableLongStateOf(0L) }
    // 「定位到我」状态与顶部明示文案（底部 message 容易被面板挡住）。
    var locatingMe by remember { mutableStateOf(false) }
    var locateMessage by remember { mutableStateOf<String?>(null) }
    var message by remember {
        mutableStateOf(
            when {
                initial != null -> L10n.tp(L10n.t("正在编辑「"), (initial.name), L10n.t("」：改完点保存。"))
                startWithPolygon -> L10n.t("手指在地图上描出围栏范围，描完点「闭合围栏」。")
                else -> L10n.t("点地图放标记点，再调半径，圆圈就是围栏范围。")
            },
        )
    }
    var mapLoaded by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    // 触摸坐标是物理像素，手描反算要除以密度换 dp，见文件头注释。
    val density = LocalDensity.current.density
    var cameraTarget by remember {
        mutableStateOf(
            initial?.let { LatLng(it.lat, it.lng) }
                ?: lastKnownLatLng(context),
        )
    }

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

    val myLocator = remember(context) { OneShotMyLocationLocator(context) }
    DisposableEffect(myLocator) {
        onDispose { myLocator.cancel() }
    }

    fun startLocateMe() {
        if (locatingMe) return
        locatingMe = true
        locateMessage = L10n.t("正在定位你的位置…")
        myLocator.fetch { result ->
            locatingMe = false
            when (result) {
                is MyLocationResult.Success -> {
                    cameraTarget = result.latLng
                    if (shape == FenceShape.CIRCLE) {
                        center = result.latLng
                    }
                    val text = buildString {
                        append(L10n.t("已定位到你的位置"))
                        if (shape == FenceShape.CIRCLE) {
                            append(L10n.t("，圆形标记已放到这里，可点地图改位置"))
                        } else {
                            append(L10n.t("，可手指描出围栏范围"))
                        }
                        append("。")
                        result.staleNote?.let { append(it) }
                    }
                    locateMessage = text
                    message = text
                }
                is MyLocationResult.Failure -> {
                    val text = result.message +
                        L10n.t("也可以手动拖动地图点选围栏。")
                    locateMessage = text
                    message = text
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            startLocateMe()
        } else {
            val text = L10n.t("没有定位权限，定不到你的位置；") +
                L10n.t("也可以手动拖动地图点选围栏。")
            locateMessage = text
            message = text
        }
    }

    fun locateMe() {
        if (locatingMe) return
        if (!hasMyLocationPermission(context)) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
            return
        }
        startLocateMe()
    }

    // 选中监测成员后向他请求一次位置：常设授权命中免弹，否则
    // 对方手机弹窗明示理由，同意后 peerLocation 回到这里移地图。
    fun requestWatchLocation(member: OwnGroupMember) {
        val memberName = member.displayName?.takeIf { it.isNotBlank() }
            ?: L10n.t("群成员")
        pendingWatchLocateDeviceId = member.deviceId
        pendingWatchLocateSinceMs = System.currentTimeMillis()
        watchMessage = L10n.tp(L10n.t("正在向「"), (memberName), L10n.t("」请求位置：")) +
            L10n.t("对方已授权会直接回位置；第一次申请对方手机会弹窗，同意一次开通全部功能，之后直接进入，") +
            L10n.t("他同意后地图自动移到他那里。互惠共享：他同意后也有权") +
            L10n.t("查看你的全部已授权功能，可在共享设置逐项关闭。")
        InteropSessionManager.sendRequest(
            peerDeviceId = member.deviceId,
            peerName = memberName,
            scope = ConsentScope.LOCATION_SHARE,
            reason = L10n.t("围栏监测定位：为「") +
                name.trim().ifBlank { L10n.t("新围栏") } +
                L10n.t("」定位到你当前位置，确认围栏范围"),
            saveRequested = false,
        )
    }

    fun selectWatchSelf() {
        watchMemberMode = false
        watchPickerExpanded = false
        watchDeviceId = null
        watchName = null
        watchGroupId = null
        watchGroupName = null
        watchDeviceIds = emptyList()
        pendingWatchLocateDeviceId = null
        watchMessage = L10n.t("监测对象：我自己，我进出围栏时提醒。")
    }

    fun selectWatchGroup(group: OwnGroup) {
        if (group.groupId != watchGroupId) {
            // 换了群，原来选的人不算数，必须在新群里重新选。
            watchDeviceId = null
            watchName = null
            watchDeviceIds = emptyList()
            pendingWatchLocateDeviceId = null
        }
        watchGroupId = group.groupId
        watchGroupName = group.name
        watchMessage = L10n.tp(L10n.t("已选群组「"), (group.name), L10n.t("」，再选要监测的成员。"))
    }

    fun selectWatchMember(member: OwnGroupMember) {
        watchDeviceId = member.deviceId
        watchName = member.displayName?.takeIf { it.isNotBlank() }
            ?: L10n.t("群成员")
        watchDeviceIds = member.deviceIds.ifEmpty {
            listOf(member.deviceId)
        }
        watchPickerExpanded = false
        requestWatchLocation(member)
    }

    // 选了群就拉该群成员（排除自己）；拉取失败明示，不假装没人。
    LaunchedEffect(watchMemberMode, watchGroupId) {
        val gid = watchGroupId
        if (!watchMemberMode || gid == null) {
            watchMembers = emptyList()
            watchMembersLoading = false
            return@LaunchedEffect
        }
        watchMembersLoading = true
        try {
            watchMembers = onLoadMembers(gid).filter { !it.isMe }
        } catch (error: Exception) {
            watchMembers = emptyList()
            watchMessage = L10n.t("拉取群成员失败：") +
                (error.message ?: L10n.t("网络异常")) + L10n.t("，请稍后重新选群重试。")
        } finally {
            watchMembersLoading = false
        }
    }

    // 对方位置回来（或拒绝/失败）时处理：只在本次请求未落点时
    // 移一次相机，圆形时把标记直接放到他位置。
    val interopState by InteropSessionManager.state.collectAsState()
    val watchUi = interopState.outgoing.values.firstOrNull { ui ->
        ui.scope == ConsentScope.LOCATION_SHARE &&
            (ui.peerDeviceId in watchDeviceIds ||
                ui.peerLocation?.deviceId in watchDeviceIds)
    }
    LaunchedEffect(
        watchUi?.phase,
        watchUi?.peerLocation?.capturedAtMs,
        pendingWatchLocateDeviceId,
        pendingWatchLocateSinceMs,
    ) {
        pendingWatchLocateDeviceId ?: return@LaunchedEffect
        val ui = watchUi ?: return@LaunchedEffect
        val location = ui.peerLocation
        // 旧会话留下的过时位置不算本次结果，等新位置回来再落点；
        // 1 分钟内的位置够新（常设授权/已在共享时直接用）。
        if (location != null &&
            location.capturedAtMs >= pendingWatchLocateSinceMs - 60_000L
        ) {
            val target = LatLng(location.lat, location.lng)
            cameraTarget = target
            if (shape == FenceShape.CIRCLE) {
                center = target
            }
            pendingWatchLocateDeviceId = null
            val memberName = watchName ?: L10n.t("群成员")
            val ageSeconds = location.ageSeconds()
            val text = buildString {
                append(L10n.tp(L10n.t("已定位到「"), (memberName), "」"))
                if (ageSeconds > 60) {
                    append(L10n.tp(L10n.t("（这是约 "), (ageSeconds / 60), L10n.t(" 分钟前的位置）")))
                }
                if (shape == FenceShape.CIRCLE) {
                    append(L10n.t("，圆形标记已放到他位置，可点地图微调"))
                } else {
                    append(L10n.t("，地图已移到他位置，可手指描围栏"))
                }
                append("。")
            }
            watchMessage = text
            message = text
            return@LaunchedEffect
        }
        when (ui.phase) {
            OutgoingPhase.REJECTED,
            OutgoingPhase.EXPIRED,
            OutgoingPhase.FAILED,
            -> {
                // 旧会话的终态不算本次失败，等本次请求的新会话替换。
                if (ui.startedAtMs < pendingWatchLocateSinceMs) {
                    return@LaunchedEffect
                }
                pendingWatchLocateDeviceId = null
                val memberName = watchName ?: L10n.t("群成员")
                val text = L10n.tp(L10n.t("定位到「"), (memberName), L10n.t("」没成功：")) +
                    ui.detail.ifBlank {
                        when (ui.phase) {
                            OutgoingPhase.REJECTED -> L10n.t("对方已明确拒绝")
                            OutgoingPhase.EXPIRED ->
                                L10n.t("对方暂未同意，请求已过期") +
                                    L10n.t("（不是对方明确拒绝）")
                            else -> L10n.t("未接通（不是对方拒绝）")
                        }
                    } +
                    L10n.t("。围栏仍可手动在地图上标记后保存，") +
                    L10n.t("也可点「重新定位到他」再试。")
                watchMessage = text
                message = text
            }
            else -> Unit
        }
    }

    fun addVertex(point: LatLng) {
        if (polygonClosed) {
            message = L10n.t("围栏已闭合。想改形状点「重新描画」。")
            return
        }
        val vertex = FenceVertex(point.lat, point.lng)
        // 点回起点附近自动闭合（≥3 点时）。
        val first = vertices.firstOrNull()
        if (first != null && vertices.size >= 3 &&
            GeoTrack.distanceMeters(first.lat, first.lng, point.lat, point.lng) < 30.0
        ) {
            polygonClosed = true
            message = L10n.tp(L10n.t("围栏已闭合，共 "), (vertices.size), L10n.t(" 个点，填名称后保存。"))
            return
        }
        val next = GeoTrack.simplifyPolygon(vertices + vertex)
        if (next.size == vertices.size && vertices.isNotEmpty()) return
        vertices = next
        message = L10n.tp(L10n.t("已描 "), (vertices.size), L10n.t(" 个点")) +
            if (vertices.size >= 3) {
                L10n.t("，可点「闭合围栏」，或继续描。")
            } else {
                L10n.t("，至少描 3 个点围成范围。")
            }
    }

    fun save() {
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            message = L10n.t("请先填围栏名称（如：家、公司、学校）。")
            return
        }
        if (watchMemberMode && watchDeviceId.isNullOrBlank()) {
            message = L10n.t("监测对象选了群组成员但还没选人：") +
                L10n.t("先选群组再选成员，或改回监测我自己。")
            watchPickerExpanded = true
            return
        }
        val draft = when (shape) {
            FenceShape.CIRCLE -> {
                val c = center
                if (c == null) {
                    message = L10n.t("还没放标记点：先点一下地图选中心位置。")
                    return
                }
                PlaceFence(
                    recordId = initial?.recordId ?: "",
                    name = cleanName,
                    lat = c.lat,
                    lng = c.lng,
                    radiusMeters = radiusMeters.toInt().coerceIn(50, 2000),
                    notifyOnEnter = notifyEnter,
                    notifyOnExit = notifyExit,
                    enabled = initial?.enabled ?: true,
                    shape = FenceShape.CIRCLE,
                    scopeType = if (groupScope && hasGroup) "group" else "personal",
                    groupId = if (groupScope && hasGroup) {
                        initial?.groupId
                    } else {
                        null
                    },
                    watchDeviceId = if (watchMemberMode) {
                        watchDeviceId
                    } else {
                        null
                    },
                    watchName = if (watchMemberMode) watchName else null,
                    watchGroupId = if (watchMemberMode) {
                        watchGroupId
                    } else {
                        null
                    },
                    watchGroupName = if (watchMemberMode) {
                        watchGroupName
                    } else {
                        null
                    },
                )
            }
            FenceShape.POLYGON -> {
                if (vertices.size < 3) {
                    message = L10n.t("手画围栏至少要 3 个点，请继续描。")
                    return
                }
                if (!polygonClosed) {
                    message = L10n.t("请先点「闭合围栏」确认范围，再保存。")
                    return
                }
                PlaceFence.polygonFence(
                    recordId = initial?.recordId ?: "",
                    name = cleanName,
                    vertices = vertices,
                    notifyOnEnter = notifyEnter,
                    notifyOnExit = notifyExit,
                    enabled = initial?.enabled ?: true,
                    scopeType = if (groupScope && hasGroup) "group" else "personal",
                    groupId = if (groupScope && hasGroup) {
                        initial?.groupId
                    } else {
                        null
                    },
                    watchDeviceId = if (watchMemberMode) {
                        watchDeviceId
                    } else {
                        null
                    },
                    watchName = if (watchMemberMode) watchName else null,
                    watchGroupId = if (watchMemberMode) {
                        watchGroupId
                    } else {
                        null
                    },
                    watchGroupName = if (watchMemberMode) {
                        watchGroupName
                    } else {
                        null
                    },
                )
            }
        }
        if (!draft.isValid()) {
            message = L10n.t("围栏数据不完整，请检查名称和范围后再保存。")
            return
        }
        onSave(draft)
    }

    // 草稿预览图层数据（WGS-84 → GCJ-02 上图）。
    val draftCenter = center
    val draftRadius = radiusMeters
    val draftVertices = vertices
    val draftShape = shape
    val draftClosed = polygonClosed
    val mapState = key(reloadNonce) {
        rememberMapLibreMapState(
            mapsSDKProvider = null,
            isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
            isSystemInDarkTheme = darkTheme,
            mapLayer = tileFallback.effectiveLayer,
            trafficTimestampMs = trafficTimestampMs,
            tileSource = tileFallback.source,
            content = {
                if (draftShape == FenceShape.CIRCLE && draftCenter != null) {
                    FenceDraftCircle(
                        center = draftCenter,
                        radiusMeters = draftRadius.toDouble(),
                    )
                }
                if (draftShape == FenceShape.POLYGON &&
                    draftVertices.isNotEmpty()
                ) {
                    FenceDraftPolygon(
                        vertices = draftVertices,
                        closed = draftClosed,
                    )
                }
            },
        )
    }

    // 进入手指描画：先把地图回正北、去倾斜（中心与缩放不变）。
    // 旋转靠反算公式处理，倾斜是透视投影、平面反算对不上手指，
    // 必须归零，否则描出的围栏与地图实际位置不一致。
    fun enterDrawMode() {
        interaction = EditorInteraction.DRAW
        runCatching {
            val camera = mapState.cameraPosition
            if (camera.bearing != 0.0 || camera.pitch != 0.0) {
                mapState.setCameraPosition(
                    CameraPosition(
                        center = camera.center,
                        zoom = camera.zoom,
                        bearing = 0.0,
                        pitch = 0.0,
                    ),
                )
            }
        }
    }

    LaunchedEffect(cameraTarget, mapLoaded) {
        val target = cameraTarget ?: return@LaunchedEffect
        if (!mapLoaded) return@LaunchedEffect
        val display = target.toMapLatLng()
        runCatching {
            mapState.setCameraPosition(
                CameraPosition(
                    center = Position(
                        latitude = display.lat,
                        longitude = display.lng,
                    ),
                    zoom = 15.0,
                    bearing = 0.0,
                    pitch = 0.0,
                ),
            )
        }
        cameraTarget = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { mapSize = it },
        ) {
            GenericMapLibreMapWrapper(
                modifier = Modifier.fillMaxSize(),
                mapData = MapLibreMapUiControlledData(
                    mapState = mapState,
                    contentPadding = PaddingValues(
                        top = 118.dp,
                        bottom = 252.dp,
                        start = 16.dp,
                        end = 16.dp,
                    ),
                    isCompactAttribution = true,
                ),
                onMapClick = { tapped ->
                    // tapped 已是 WGS-84（地图层转回）。
                    when {
                        interaction == EditorInteraction.MOVE -> Unit
                        shape == FenceShape.CIRCLE -> {
                            center = tapped
                            message = L10n.t("标记点已放好，拖动滑杆调半径") +
                                L10n.tp(L10n.t("（当前 "), (radiusMeters.toInt()), L10n.t(" 米）。"))
                        }
                        interaction == EditorInteraction.TAP ->
                            addVertex(tapped)
                        else -> Unit
                    }
                },
                onMapLongClick = { tapped ->
                    if (shape == FenceShape.CIRCLE) {
                        center = tapped
                        message = L10n.t("标记点已放到长按位置。")
                    }
                },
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

            // 手指描画层：描画模式下盖住地图接管拖动，屏幕点反算经纬度。
            if (shape == FenceShape.POLYGON &&
                interaction == EditorInteraction.DRAW &&
                !polygonClosed
            ) {
                var lastScreenPoint by remember { mutableStateOf<Offset?>(null) }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(mapState, mapSize, density) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    lastScreenPoint = offset
                                    screenOffsetToWgs84(
                                        offset = offset,
                                        mapSize = mapSize,
                                        density = density,
                                        camera = mapState.cameraPosition,
                                    )?.let { addVertex(it) }
                                },
                                onDrag = { change, _ ->
                                    val last = lastScreenPoint
                                    if (last == null ||
                                        (change.position - last).getDistance() >= 28f
                                    ) {
                                        lastScreenPoint = change.position
                                        screenOffsetToWgs84(
                                            offset = change.position,
                                            mapSize = mapSize,
                                            density = density,
                                            camera = mapState.cameraPosition,
                                        )?.let { addVertex(it) }
                                    }
                                    change.consume()
                                },
                                onDragEnd = { lastScreenPoint = null },
                                onDragCancel = { lastScreenPoint = null },
                            )
                        },
                )
            }
        }

        // 顶部：标题 + 图层切换
        Card(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            shape = RoundedCornerShape(16.dp),
            elevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) {
                        Text(L10n.t("← 返回"), fontSize = 15.sp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (initial == null) {
                                L10n.t("在地图上建围栏")
                            } else {
                                L10n.t("编辑围栏")
                            },
                            style = MaterialTheme.typography.subtitle1
                                .copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = L10n.tp(L10n.t("高德地图 · "), (mapLayer.label), L10n.t("图")),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.65f),
                        )
                    }
                    TextButton(
                        onClick = { locateMe() },
                        enabled = !locatingMe,
                    ) {
                        Text(
                            if (locatingMe) L10n.t("定位中…") else L10n.t("定位到我"),
                            fontSize = 15.sp,
                        )
                    }
                }
                locateMessage?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                        modifier = Modifier.padding(
                            horizontal = 8.dp,
                            vertical = 4.dp,
                        ),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MapLayer.entries.forEach { layer ->
                        val selected = layer == mapLayer
                        Button(
                            onClick = {
                                mapLayer = layer
                                mapLayerStore.save(layer)
                                if (layer == MapLayer.TRAFFIC) {
                                    trafficTimestampMs =
                                        System.currentTimeMillis()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 36.dp),
                            shape = RoundedCornerShape(10.dp),
                            elevation = ButtonDefaults.elevation(
                                defaultElevation = 0.dp,
                                pressedElevation = 0.dp,
                            ),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = if (selected) {
                                    AppColors.accentDark
                                } else {
                                    MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.07f)
                                },
                                contentColor = if (selected) {
                                    Color.White
                                } else {
                                    MaterialTheme.colors.onSurface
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
                tileFallback.statusText?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                        modifier = Modifier.padding(
                            horizontal = 8.dp,
                            vertical = 4.dp,
                        ),
                    )
                }
            }
        }

        if (tileFallback.failed) {
            Card(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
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
                            L10n.t("检查网络后点重试。"),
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

        // 底部控制面板
        Card(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            shape = RoundedCornerShape(16.dp),
            elevation = 3.dp,
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = if (settingsPanelExpanded) 300.dp else 76.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            settingsPanelExpanded = !settingsPanelExpanded
                        },
                    ) {
                        Text(
                            if (settingsPanelExpanded) {
                                L10n.t("收起设置")
                            } else {
                                L10n.t("展开设置")
                            },
                        )
                    }
                }
                if (!settingsPanelExpanded) {
                    Text(
                        L10n.t("地图已放大：可移动、点选标记或手指描画；") +
                            L10n.t("点「展开设置」继续选对象、调半径和保存。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.72f),
                    )
                }
                if (settingsPanelExpanded) {
                Spacer(Modifier.height(6.dp))

                // 形状二选一
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceButton(
                        label = L10n.t("圆形围栏"),
                        selected = shape == FenceShape.CIRCLE,
                        modifier = Modifier.weight(1f),
                    ) {
                        shape = FenceShape.CIRCLE
                        if (interaction == EditorInteraction.DRAW) {
                            interaction = EditorInteraction.TAP
                        }
                        message = L10n.t("点地图放标记点，再调半径。")
                    }
                    ChoiceButton(
                        label = L10n.t("手画围栏"),
                        selected = shape == FenceShape.POLYGON,
                        modifier = Modifier.weight(1f),
                    ) {
                        shape = FenceShape.POLYGON
                        enterDrawMode()
                        message = L10n.t("手指在地图上描出范围，描完点「闭合围栏」。")
                    }
                }
                Spacer(Modifier.height(8.dp))

                // 交互方式
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceButton(
                        label = L10n.t("移动地图"),
                        selected = interaction == EditorInteraction.MOVE,
                        modifier = Modifier.weight(1f),
                    ) { interaction = EditorInteraction.MOVE }
                    ChoiceButton(
                        label = if (shape == FenceShape.CIRCLE) {
                            L10n.t("点选标记")
                        } else {
                            L10n.t("逐点点选")
                        },
                        selected = interaction == EditorInteraction.TAP,
                        modifier = Modifier.weight(1f),
                    ) { interaction = EditorInteraction.TAP }
                    if (shape == FenceShape.POLYGON) {
                        ChoiceButton(
                            label = L10n.t("手指描画"),
                            selected = interaction == EditorInteraction.DRAW,
                            modifier = Modifier.weight(1f),
                        ) { enterDrawMode() }
                    }
                }
                if (interaction == EditorInteraction.DRAW) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        L10n.t("描画中地图不会平移；想挪地图先点「移动地图」。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.65f),
                    )
                }

                // 监测对象：我自己 / 指定群组成员（先选群再选人）
                Spacer(Modifier.height(12.dp))
                Text(
                    text = L10n.t("监测对象（谁进出这个围栏时提醒）"),
                    style = MaterialTheme.typography.subtitle2
                        .copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        !watchMemberMode -> L10n.t("监测：我自己")
                        watchDeviceId.isNullOrBlank() ->
                            L10n.t("监测：还没选人（先选群组再选成员）")
                        else -> L10n.t("监测：") +
                            (watchGroupName?.takeIf { it.isNotBlank() }
                                ?: L10n.t("群组")) +
                            "·" +
                            (watchName?.takeIf { it.isNotBlank() }
                                ?: L10n.t("群成员"))
                    },
                    style = MaterialTheme.typography.body2,
                    color = AppColors.accentDark,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceButton(
                        label = L10n.t("我自己"),
                        selected = !watchMemberMode,
                        modifier = Modifier.weight(1f),
                    ) { selectWatchSelf() }
                    ChoiceButton(
                        label = L10n.t("群组成员"),
                        selected = watchMemberMode,
                        modifier = Modifier.weight(1f),
                    ) {
                        watchMemberMode = true
                        watchPickerExpanded = true
                        if (groups.isEmpty()) {
                            watchMessage = L10n.t("还没有群组：先到「群组」页") +
                                L10n.t("创建或加入群组，才能选成员监测；") +
                                L10n.t("也可以先监测我自己。")
                        } else if (watchGroupId == null) {
                            watchMessage = L10n.t("先选群组，再选要监测的成员。")
                        }
                    }
                }
                if (watchMemberMode && watchPickerExpanded) {
                    if (groups.isEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            L10n.t("还没有群组，暂时选不了成员。"),
                            style = MaterialTheme.typography.body2,
                        )
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            L10n.t("1. 选群组"),
                            style = MaterialTheme.typography.body2,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        groups.forEach { group ->
                            ChoiceButton(
                                label = group.name +
                                    L10n.tp("（", (group.memberCount), L10n.t(" 人）")),
                                selected = group.groupId == watchGroupId,
                                modifier = Modifier.fillMaxWidth(),
                            ) { selectWatchGroup(group) }
                            Spacer(Modifier.height(6.dp))
                        }
                        if (watchGroupId != null) {
                            Text(
                                L10n.t("2. 选成员（选中后自动定位到他）"),
                                style = MaterialTheme.typography.body2,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                            when {
                                watchMembersLoading -> Text(
                                    L10n.t("正在拉取群成员…"),
                                    style = MaterialTheme.typography.body2,
                                )
                                watchMembers.isEmpty() -> Text(
                                    L10n.t("这个群里除你之外还没有其他成员。"),
                                    style = MaterialTheme.typography.body2,
                                )
                                else -> watchMembers.forEach { member ->
                                    val memberName = member.displayName
                                        ?.takeIf { it.isNotBlank() }
                                        ?: L10n.t("群成员")
                                    ChoiceButton(
                                        label = memberName +
                                            if (member.online) {
                                                L10n.t("（在线）")
                                            } else {
                                                ""
                                            },
                                        selected = member.deviceId ==
                                            watchDeviceId,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { selectWatchMember(member) }
                                    Spacer(Modifier.height(6.dp))
                                }
                            }
                        }
                    }
                }
                if (watchMemberMode && !watchPickerExpanded &&
                    !watchDeviceId.isNullOrBlank()
                ) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val member = watchMembers.firstOrNull {
                                    it.deviceId == watchDeviceId
                                }
                                if (member != null) {
                                    requestWatchLocation(member)
                                } else {
                                    // 成员列表还没拉到（编辑回填）：
                                    // 用已存的设备 id 直接再请求。
                                    requestWatchLocation(
                                        OwnGroupMember(
                                            deviceId = watchDeviceId!!,
                                            displayName = watchName,
                                            role = null,
                                            joinedAtMs = null,
                                            isMe = false,
                                            deviceIds = watchDeviceIds
                                                .ifEmpty {
                                                    listOf(watchDeviceId!!)
                                                },
                                        ),
                                    )
                                }
                            },
                            enabled = pendingWatchLocateDeviceId == null,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(
                                if (pendingWatchLocateDeviceId != null) {
                                    L10n.t("定位他中…")
                                } else {
                                    L10n.t("重新定位到他")
                                },
                            )
                        }
                        OutlinedButton(
                            onClick = { watchPickerExpanded = true },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(L10n.t("更换监测对象")) }
                    }
                }
                watchMessage?.let { text ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                    )
                }

                if (shape == FenceShape.CIRCLE) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (center == null) {
                            L10n.t("还没放标记点")
                        } else {
                            L10n.tp(L10n.t("标记点已放好 · 半径 "), (radiusMeters.toInt()), L10n.t(" 米"))
                        },
                        style = MaterialTheme.typography.body2,
                    )
                    Slider(
                        value = radiusMeters,
                        onValueChange = {
                            radiusMeters = it
                            radiusText = it.toInt().toString()
                        },
                        valueRange = 50f..2000f,
                        steps = 38,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = radiusText,
                            onValueChange = { text ->
                                radiusText = text.filter { it.isDigit() }
                                    .take(4)
                                radiusText.toFloatOrNull()?.let { value ->
                                    radiusMeters = value.coerceIn(50f, 2000f)
                                }
                            },
                            label = { Text(L10n.t("半径（米，50–2000）")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.padding(horizontal = 4.dp))
                        Text(
                            L10n.tp(L10n.t("周围 "), (radiusMeters.toInt()), L10n.t(" 米内算到达")),
                            style = MaterialTheme.typography.body2,
                        )
                    }
                } else {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = when {
                            vertices.isEmpty() -> L10n.t("还没描点")
                            polygonClosed ->
                                L10n.tp(L10n.t("已闭合 · "), (vertices.size), L10n.t(" 个点 · ")) +
                                    L10n.tp(L10n.t("约 "), (GeoTrack.humanDistance(
                                        GeoTrack.polygonEquivalentRadiusMeters(
                                            vertices,
                                        ) * 2,
                                    )), L10n.t(" 宽"))
                            else -> L10n.tp(L10n.t("已描 "), (vertices.size), L10n.t(" 个点")) +
                                if (vertices.size < 3) {
                                    L10n.t("（至少 3 个）")
                                } else {
                                    L10n.t("，可闭合")
                                }
                        },
                        style = MaterialTheme.typography.body2,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (vertices.isNotEmpty()) {
                                    vertices = vertices.dropLast(1)
                                    polygonClosed = false
                                    message = L10n.t("已撤销一点，还剩 ") +
                                        L10n.tp((vertices.size), L10n.t(" 个点。"))
                                }
                            },
                            enabled = vertices.isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(L10n.t("撤销一点")) }
                        OutlinedButton(
                            onClick = {
                                vertices = emptyList()
                                polygonClosed = false
                                message = L10n.t("已清空，重新描画。")
                            },
                            enabled = vertices.isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(L10n.t("重新描画")) }
                        Button(
                            onClick = {
                                if (vertices.size >= 3) {
                                    polygonClosed = true
                                    message = L10n.t("围栏已闭合，填名称后保存。")
                                } else {
                                    message = L10n.t("至少描 3 个点才能闭合。")
                                }
                            },
                            enabled = vertices.size >= 3 && !polygonClosed,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = AppColors.accentDark,
                                contentColor = Color.White,
                            ),
                        ) { Text(L10n.t("闭合围栏")) }
                    }
                }

                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(64) },
                    label = { Text(L10n.t("围栏名称（如：家、公司、学校）")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRowEditor(L10n.t("到达时提醒"), notifyEnter) { notifyEnter = it }
                SwitchRowEditor(L10n.t("离开时提醒"), notifyExit) { notifyExit = it }
                if (hasGroup) {
                    SwitchRowEditor(
                        L10n.t("群组围栏（成员都能看到）"),
                        groupScope,
                    ) { groupScope = it }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { save() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = AppColors.accentDark,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        if (initial == null) L10n.t("保存围栏") else L10n.t("保存修改"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                }
            }
        }
    }
}

@Composable
private fun ChoiceButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 40.dp),
        shape = RoundedCornerShape(10.dp),
        elevation = ButtonDefaults.elevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
        ),
        colors = ButtonDefaults.buttonColors(
            backgroundColor = if (selected) {
                AppColors.accentDark
            } else {
                MaterialTheme.colors.onSurface.copy(alpha = 0.07f)
            },
            contentColor = if (selected) {
                Color.White
            } else {
                MaterialTheme.colors.onSurface
            },
        ),
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun SwitchRowEditor(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.body2,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ------------------------------------------------------------ 草稿图层

/** 圆形预览：嫩粉填充 + 深玫红描边 + 中心点。坐标转 GCJ-02 上图。 */
@Composable
private fun FenceDraftCircle(center: LatLng, radiusMeters: Double) {
    val polygon = remember(center, radiusMeters) {
        fenceCirclePolygon(center.toMapLatLng(), radiusMeters)
    }
    val source = rememberGeoJsonSource(
        data = remember(polygon) { GeoJsonData.Features(polygon) },
    )
    FillLayer(
        id = "fence-editor-circle-fill",
        source = source,
        color = const(AppColors.rose.copy(alpha = 0.20f)),
        outlineColor = const(Color.Transparent),
        sortKey = const(12f),
    )
    LineLayer(
        id = "fence-editor-circle-stroke",
        source = source,
        color = const(AppColors.roseStrong),
        width = const(3.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
        sortKey = const(13f),
    )
    val centerDot = remember(center) {
        fenceCirclePolygon(center.toMapLatLng(), 12.0)
    }
    val centerSource = rememberGeoJsonSource(
        data = remember(centerDot) { GeoJsonData.Features(centerDot) },
    )
    FillLayer(
        id = "fence-editor-center-dot",
        source = centerSource,
        color = const(AppColors.accentDark),
        outlineColor = const(Color.White),
        sortKey = const(14f),
    )
}

/** 多边形预览：描画中画折线+顶点，闭合后加填充。坐标转 GCJ-02 上图。 */
@Composable
private fun FenceDraftPolygon(vertices: List<FenceVertex>, closed: Boolean) {
    val displayPoints: List<Position> = remember(vertices) {
        vertices.map {
            val display = LatLng(it.lat, it.lng).toMapLatLng()
            Position(longitude = display.lng, latitude = display.lat)
        }
    }
    if (closed && displayPoints.size >= 3) {
        val polygon: Polygon = remember(displayPoints) {
            Polygon(coordinates = listOf<List<Position>>(displayPoints + listOf(displayPoints.first())))
        }
        val fillSource = rememberGeoJsonSource(
            data = remember(polygon) { GeoJsonData.Features(polygon) },
        )
        FillLayer(
            id = "fence-editor-polygon-fill",
            source = fillSource,
            color = const(AppColors.rose.copy(alpha = 0.20f)),
            outlineColor = const(Color.Transparent),
            sortKey = const(12f),
        )
    }
    if (displayPoints.size >= 2) {
        val linePoints: List<Position> = if (closed) {
            displayPoints + listOf(displayPoints.first())
        } else {
            displayPoints
        }
        val line: LineString = remember(linePoints) {
            LineString(coordinates = linePoints)
        }
        val lineSource = rememberGeoJsonSource(
            data = remember(line) { GeoJsonData.Features(line) },
        )
        LineLayer(
            id = "fence-editor-polygon-line",
            source = lineSource,
            color = const(AppColors.roseStrong),
            width = const(3.dp),
            cap = const(LineCap.Round),
            join = const(LineJoin.Round),
            sortKey = const(13f),
        )
    }
    vertices.forEachIndexed { index, vertex ->
        val dot = remember(vertex) {
            fenceCirclePolygon(
                LatLng(vertex.lat, vertex.lng).toMapLatLng(),
                if (index == 0) 16.0 else 10.0,
            )
        }
        val dotSource = rememberGeoJsonSource(
            data = remember(dot) { GeoJsonData.Features(dot) },
        )
        FillLayer(
            id = "fence-editor-vertex-$index",
            source = dotSource,
            color = const(
                if (index == 0) AppColors.accentDark else AppColors.roseStrong,
            ),
            outlineColor = const(Color.White),
            sortKey = const(14f),
        )
    }
}

/** 以展示坐标为圆心生成圆多边形（64 边形近似）。 */
internal fun fenceCirclePolygon(centerDisplay: LatLng, radiusMeters: Double): Polygon {
    val ring = mutableListOf<Position>()
    val latRad = Math.toRadians(centerDisplay.lat)
    repeat(64) { index ->
        val heading = Math.toRadians(index * 360.0 / 64)
        val dLat = radiusMeters * cos(heading) / 111_320.0
        val dLng = radiusMeters * sin(heading) /
            (111_320.0 * cos(latRad).coerceAtLeast(0.01))
        ring += Position(
            longitude = centerDisplay.lng + dLng,
            latitude = centerDisplay.lat + dLat,
        )
    }
    ring += ring.first()
    return Polygon(coordinates = listOf(ring))
}

/**
 * 手描屏幕点 → WGS-84：按 Web 墨卡托以相机中心/缩放反算出
 * GCJ-02 展示坐标，再转回 WGS-84。
 *
 * 单位是关键：[offset] 与 [mapSize] 是 Compose 的物理像素，
 * MapLibre 缩放口径是 512dp 世界宽（zoom 0 时世界宽 512dp），
 * 必须先除以 [density] 换成 dp 再反算。此前直接拿像素除以
 * 512×2^zoom，离屏幕中心的地理距离被放大密度倍（真机密度
 * 约 2.75 即偏 2.75 倍），描出的围栏与手指位置对不上。
 *
 * 地图旋转（bearing≠0）时先把屏幕位移旋回正北坐标系再反算；
 * 倾斜（pitch）是透视投影无法平面反算，进入描画时已归零
 * （见 enterDrawMode），这里按 pitch=0 处理。
 */
internal fun screenOffsetToWgs84(
    offset: Offset,
    mapSize: IntSize,
    density: Float,
    camera: CameraPosition,
): LatLng? {
    if (mapSize.width <= 0 || mapSize.height <= 0 || density <= 0f) {
        return null
    }
    val centerLat = camera.center.latitude
    val centerLng = camera.center.longitude
    val worldSizeDp = 512.0 * 2.0.pow(camera.zoom)
    // 像素 → dp，再取相对地图正中心的位移（右/下为正）。
    val dxDp = offset.x / density - mapSize.width / density / 2.0
    val dyDp = offset.y / density - mapSize.height / density / 2.0
    // bearing 为相机朝向（顺时针离北角度）：屏幕右向在正北坐标系
    // 为 (cos, -sin)、屏幕下向为 (-sin, -cos)（东/北分量）。
    val bearingRad = Math.toRadians(camera.bearing)
    val eastDp = dxDp * cos(bearingRad) - dyDp * sin(bearingRad)
    val northDp = -dxDp * sin(bearingRad) - dyDp * cos(bearingRad)
    val lng = centerLng + eastDp / worldSizeDp * 360.0
    val centerMercatorY = asinh(
        kotlin.math.tan(Math.toRadians(centerLat)),
    ) / (2 * PI)
    val mercatorY = centerMercatorY + northDp / worldSizeDp
    val lat = Math.toDegrees(atan(sinh(2 * PI * mercatorY)))
    if (lat !in -85.0..85.0 || lng !in -180.0..180.0) return null
    return LatLng(lat = lat, lng = lng).fromMapLatLng()
}

@SuppressLint("MissingPermission")
private fun lastKnownLatLng(context: Context): LatLng? {
    val granted = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    val manager = context.getSystemService(Context.LOCATION_SERVICE)
        as? LocationManager ?: return null
    val location = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        LocationManager.PASSIVE_PROVIDER,
    ).mapNotNull { provider ->
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }.maxByOrNull { it.time } ?: return null
    return LatLng(location.latitude, location.longitude)
}
