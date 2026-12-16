package app.paralino.android.ui.map.maplibre

import app.paralino.android.utils.L10n

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateBottomPadding
import androidx.compose.foundation.layout.calculateTopPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.ui.map.hasMyLocationPermission
import app.paralino.core.models.location.LatLng
import app.paralino.core.ui.theme.AppColors
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.map.MapState
import org.maplibre.spatialk.geojson.Position
import kotlin.time.Duration.Companion.milliseconds

/**
 * 奥维式主页地图工具的状态与面板（编辑/收藏/更多/路线/扫一扫/
 * 我在这/指南针/比例尺/离线/导入导出）。主页地图文件只负责
 * 挂载：地图内渲染走 [OviMapContentLayers]，点选先经
 * [OviToolsState.handleMapClick]，外壳走 [OviToolsOverlay]。
 * 数据全在本机（[OviMapStore]），不上传、不碰社交/relay。
 */
class OviToolsState(private val store: OviMapStore) {
    var data by mutableStateOf(store.load())
        private set
    var panel by mutableStateOf(OviPanel.NONE)
    var editMode by mutableStateOf(OviEditMode.NONE)
    val draftPoints = mutableStateListOf<LatLng>()
    var searchExpanded by mutableStateOf(false)
    var showFavorites by mutableStateOf(true)
    var showSketches by mutableStateOf(true)
    var showTracks by mutableStateOf(true)
    var offlineMode by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)

    // 轨迹记录中（前台记录，离开主页不保证继续，面板明示）。
    var recording by mutableStateOf(false)
    val currentTrackPoints = mutableStateListOf<OviTrackPoint>()
    internal var trackListener: LocationListener? = null
    internal var trackStartedAtMs: Long = 0L

    // 待命名收藏（坐标 + 默认名）、路线终点、我在这弹窗。
    var pendingFavorite by mutableStateOf<Pair<LatLng, String>?>(null)
    var routeDest by mutableStateOf<Pair<LatLng, String>?>(null)
    var imHereVisible by mutableStateOf(false)
    var imHerePending by mutableStateOf(false)
    var scanVisible by mutableStateOf(false)

    fun update(transform: (OviMapData) -> OviMapData) {
        data = transform(data)
        store.save(data)
    }

    fun togglePanel(target: OviPanel) {
        panel = if (panel == target) OviPanel.NONE else target
    }

    fun setEditMode(mode: OviEditMode) {
        editMode = mode
        draftPoints.clear()
        if (mode != OviEditMode.NONE) panel = OviPanel.NONE
    }

    /** 地图点选：编辑模式下消费点击（返回 true），否则放行原逻辑。 */
    fun handleMapClick(latLng: LatLng): Boolean {
        return when (editMode) {
            OviEditMode.NONE -> false
            OviEditMode.SKETCH_POINT -> {
                val name = defaultName(L10n.t("标绘点"), data.sketches.size + 1)
                update {
                    it.copy(
                        sketches = it.sketches + OviSketch(
                            id = oviNewId("sketch"),
                            name = name,
                            kind = OviSketchKind.POINT,
                            points = listOf(latLng),
                            createdAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
                status = L10n.tp(L10n.t("已标绘「"), name, L10n.t("」，继续点地图可再标，点「编辑」结束。"))
                true
            }
            else -> {
                draftPoints.add(latLng)
                true
            }
        }
    }

    fun draftKind(): OviSketchKind? = when (editMode) {
        OviEditMode.SKETCH_POLYGON, OviEditMode.MEASURE_AREA -> OviSketchKind.POLYGON
        OviEditMode.SKETCH_LINE, OviEditMode.MEASURE_DISTANCE -> OviSketchKind.LINE
        else -> null
    }

    /** 草稿实时读数：测距/标绘线给长度，测面积/标绘面给面积+周长。 */
    fun draftReadout(): String? {
        if (draftPoints.isEmpty()) return null
        val english = L10n.isEnglish()
        return when (editMode) {
            OviEditMode.MEASURE_DISTANCE, OviEditMode.SKETCH_LINE -> {
                val length = OviGeo.pathLengthMeters(draftPoints)
                L10n.tp(
                    L10n.t("已点 "), draftPoints.size, L10n.t(" 个点 · 长度 "),
                    OviGeo.formatDistance(length, english),
                )
            }
            OviEditMode.MEASURE_AREA, OviEditMode.SKETCH_POLYGON -> {
                val area = OviGeo.polygonAreaSqMeters(draftPoints)
                val perimeter = OviGeo.pathLengthMeters(draftPoints, closeRing = true)
                L10n.tp(
                    L10n.t("已点 "), draftPoints.size, L10n.t(" 个点 · 面积 "),
                    OviGeo.formatArea(area, english),
                    L10n.t(" · 周长 "), OviGeo.formatDistance(perimeter, english),
                )
            }
            else -> null
        }
    }

    /** 完成草稿：标绘直接保存；测量可选择存为标绘或只看读数后清除。 */
    fun finishDraft(saveAsSketch: Boolean) {
        val kind = draftKind() ?: return
        val minPoints = if (kind == OviSketchKind.POLYGON) 3 else 2
        if (draftPoints.size < minPoints) {
            status = if (kind == OviSketchKind.POLYGON) {
                L10n.t("至少点 3 个点才能围成面，再点地图补点。")
            } else {
                L10n.t("至少点 2 个点才能连成线，再点地图补点。")
            }
            return
        }
        if (saveAsSketch) {
            val label = if (kind == OviSketchKind.POLYGON) {
                L10n.t("标绘面")
            } else {
                L10n.t("标绘线")
            }
            val name = defaultName(label, data.sketches.size + 1)
            val points = draftPoints.toList()
            update {
                it.copy(
                    sketches = it.sketches + OviSketch(
                        id = oviNewId("sketch"),
                        name = name,
                        kind = kind,
                        points = points,
                        createdAtMs = System.currentTimeMillis(),
                    ),
                )
            }
            status = L10n.tp(L10n.t("已保存「"), name, L10n.t("」。"))
        }
        draftPoints.clear()
        editMode = OviEditMode.NONE
    }

    fun cancelDraft() {
        draftPoints.clear()
        editMode = OviEditMode.NONE
    }

    private fun defaultName(prefix: String, index: Int): String {
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
        return "$prefix$index $time"
    }
}

@Composable
fun rememberOviToolsState(): OviToolsState {
    val context = LocalContext.current
    return remember(context) { OviToolsState(OviMapStore(context)) }
}

/** 主页地图外壳回调：定位/标记/导航/个人等仍由主页文件实现。 */
class OviHomeCallbacks(
    val onLocate: () -> Unit,
    val onDropMarker: (title: String, latLng: LatLng, moveCamera: Boolean) -> Unit,
    val onNavigate: (dest: LatLng, name: String) -> Unit,
    val onPersonal: () -> Unit,
    val onSelectLayer: (MapLayer) -> Unit,
)

@Composable
fun OviToolsOverlay(
    state: OviToolsState,
    mapState: MapState,
    mapContentPadding: PaddingValues,
    selectedLayer: MapLayer,
    locating: Boolean,
    myLocation: LatLng?,
    myAltitudeMeters: Double?,
    myAccuracyMeters: Float,
    marker: HomeMapMarker?,
    callbacks: OviHomeCallbacks,
    searchContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val english = L10n.isEnglish()

    // 指南针朝向：旋转矢量传感器，无传感器时退回地图 bearing。
    var heading by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val matrix = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val orientation = FloatArray(3)
                SensorManager.getOrientation(matrix, orientation)
                heading = (Math.toDegrees(orientation[0].toDouble()).toFloat() + 360f) % 360f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (manager != null && sensor != null) {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { manager?.unregisterListener(listener) }
    }

    // 「我在这」：定位回来后自动弹信息卡。
    LaunchedEffect(myLocation, state.imHerePending) {
        if (state.imHerePending && myLocation != null) {
            state.imHerePending = false
            state.imHereVisible = true
        }
    }

    val camera = runCatching { mapState.cameraPosition }.getOrNull()
    val centerGcj = camera?.center?.let { LatLng(it.latitude, it.longitude) }
    val centerWgs = centerGcj?.fromMapLatLng()
    val zoom = camera?.zoom ?: 0.0
    val metersPerDp = runCatching { mapState.viewport?.metersPerDpAtCenter }
        .getOrNull() ?: 0.0
    val scale = OviGeo.scaleBar(metersPerDp, english = english)

    fun centerCameraOn(latLngWgs: LatLng, targetZoom: Double = 16.0) {
        val display = latLngWgs.toMapLatLng()
        scope.launch {
            runCatching {
                mapState.animateCamera(
                    update = CameraPosition(
                        center = Position(latitude = display.lat, longitude = display.lng),
                        zoom = targetZoom,
                        bearing = 0.0,
                        pitch = 0.0,
                    ).toCameraUpdate(),
                    animation = CameraAnimation.Fly { duration = 700.milliseconds },
                )
            }
        }
    }

    fun resetNorth() {
        val current = camera ?: return
        scope.launch {
            runCatching {
                mapState.animateCamera(
                    update = CameraPosition(
                        center = current.center,
                        zoom = current.zoom,
                        bearing = 0.0,
                        pitch = current.pitch,
                    ).toCameraUpdate(),
                    animation = CameraAnimation.Fly { duration = 400.milliseconds },
                )
            }
        }
    }

    // ---- 导入 / 导出（系统文件选择器，用户自选位置） ----
    var pendingExport by remember { mutableStateOf<Pair<String, String>?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val export = pendingExport
        pendingExport = null
        if (uri != null && export != null) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(export.second.toByteArray(Charsets.UTF_8))
                    } ?: error("no stream")
                }.isSuccess
                withContext(Dispatchers.Main) {
                    state.status = if (ok) {
                        L10n.tp(L10n.t("已导出 "), export.first, L10n.t("。"))
                    } else {
                        L10n.t("导出失败：选的位置写不了，换个位置再试。")
                    }
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    }
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    val imported = text?.let { OviExchange.importAny(it) }
                    if (imported == null ||
                        (imported.favorites.isEmpty() && imported.sketches.isEmpty() &&
                            imported.tracks.isEmpty())
                    ) {
                        state.status = L10n.t(
                            "没导入到内容：请选择 GPX 或 KML 文件（奥维/谷歌地球导出的都可以）。",
                        )
                    } else {
                        state.update {
                            it.copy(
                                favorites = it.favorites + imported.favorites,
                                sketches = it.sketches + imported.sketches,
                                tracks = it.tracks + imported.tracks,
                            )
                        }
                        state.status = L10n.tp(
                            L10n.t("导入完成：收藏 "), imported.favorites.size,
                            L10n.t(" 个、标绘 "), imported.sketches.size,
                            L10n.t(" 个、轨迹 "), imported.tracks.size, L10n.t(" 条。"),
                        )
                    }
                }
            }
        }
    }

    // ---- 离线瓦片下载 ----
    var downloading by remember { mutableStateOf(false) }
    var offlineStatus by remember { mutableStateOf<String?>(null) }
    var offlineJob by remember { mutableStateOf<Job?>(null) }
    val offlineDir = remember(context) { File(context.filesDir, "ovi-offline") }
    var offlineSizeMb by remember { mutableStateOf(0.0) }
    fun refreshOfflineSize() {
        scope.launch(Dispatchers.IO) {
            val bytes = offlineDir.walkTopDown().filter { it.isFile }
                .sumOf { it.length() }
            withContext(Dispatchers.Main) { offlineSizeMb = bytes / 1024.0 / 1024.0 }
        }
    }
    LaunchedEffect(state.panel) {
        if (state.panel == OviPanel.MORE) refreshOfflineSize()
    }

    fun downloadOfflineArea() {
        val center = centerGcj ?: run {
            offlineStatus = L10n.t("地图还没加载好，稍等再下载离线区域。")
            return
        }
        if (downloading) return
        downloading = true
        val minZoom = (zoom.toInt() - 2).coerceIn(3, 18)
        val maxZoom = (zoom.toInt() + 2).coerceIn(minZoom, 18)
        val tiles = OviGeo.offlineTiles(center, minZoom, maxZoom, radiusTiles = 2)
        offlineStatus = L10n.tp(
            L10n.t("正在下载当前区域离线瓦片（缩放 "), minZoom, "-", maxZoom,
            L10n.t(" 级，共 "), tiles.size, L10n.t(" 块）…"),
        )
        offlineJob = scope.launch(Dispatchers.IO) {
            var done = 0
            var failed = 0
            for ((z, x, y) in tiles) {
                for ((url, relPath) in AmapMapStyle.offlineTileFiles(selectedLayer, z, x, y)) {
                    val target = File(offlineDir, relPath)
                    if (target.exists() && target.length() > 0) continue
                    val ok = runCatching {
                        target.parentFile?.mkdirs()
                        val connection = URL(url).openConnection() as HttpURLConnection
                        connection.connectTimeout = 8_000
                        connection.readTimeout = 12_000
                        connection.setRequestProperty("User-Agent", "MyLove-Android")
                        try {
                            if (connection.responseCode !in 200..299) error("http")
                            connection.inputStream.use { input ->
                                target.outputStream().use { input.copyTo(it) }
                            }
                        } finally {
                            connection.disconnect()
                        }
                    }.isSuccess
                    if (!ok) {
                        failed += 1
                        target.delete()
                    }
                }
                done += 1
                if (done % 20 == 0) {
                    withContext(Dispatchers.Main) {
                        offlineStatus = L10n.tp(
                            L10n.t("离线下载中 "), done, "/", tiles.size,
                            L10n.t(" 块，失败 "), failed, L10n.t(" 张…"),
                        )
                    }
                }
            }
            withContext(Dispatchers.Main) {
                downloading = false
                offlineStatus = L10n.tp(
                    L10n.t("离线区域下载完成："), tiles.size, L10n.t(" 块，失败 "),
                    failed, L10n.t(" 张。打开下方「离线模式」即可用本机瓦片看图。"),
                )
                refreshOfflineSize()
            }
        }
    }

    // ---- 轨迹记录（前台） ----
    @SuppressLint("MissingPermission")
    fun startRecording() {
        if (!hasMyLocationPermission(context)) {
            state.status = L10n.t("记录轨迹需要定位权限，先点「定位」允许后再开始记录。")
            callbacks.onLocate()
            return
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager ?: run {
            state.status = L10n.t("这台手机暂时取不到定位服务，轨迹记录不了。")
            return
        }
        state.currentTrackPoints.clear()
        state.trackStartedAtMs = System.currentTimeMillis()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val point = OviTrackPoint(
                    latLng = LatLng(location.latitude, location.longitude),
                    altitudeMeters = if (location.hasAltitude()) {
                        location.altitude
                    } else {
                        null
                    },
                    timeMs = location.time,
                    speedMps = if (location.hasSpeed()) location.speed else null,
                )
                val last = state.currentTrackPoints.lastOrNull()
                val farEnough = last == null ||
                    OviGeo.distanceMeters(last.latLng, point.latLng) >= 3.0
                if (farEnough) state.currentTrackPoints.add(point)
            }

            @Deprecated("旧系统回调，保留空实现兼容")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        state.trackListener = listener
        var started = false
        for (provider in listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        )) {
            runCatching {
                if (manager.isProviderEnabled(provider)) {
                    manager.requestLocationUpdates(provider, 2_000L, 3f, listener)
                    started = true
                }
            }
        }
        if (started) {
            state.recording = true
            state.status = L10n.t("正在记录轨迹（只在本机，前台记录；切后台可能暂停）。")
        } else {
            state.trackListener = null
            state.status = L10n.t("手机定位开关没打开，打开后再开始记录轨迹。")
        }
    }

    fun stopRecording(save: Boolean) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager
        state.trackListener?.let { listener ->
            runCatching { manager?.removeUpdates(listener) }
        }
        state.trackListener = null
        state.recording = false
        val points = state.currentTrackPoints.toList()
        state.currentTrackPoints.clear()
        if (!save) {
            state.status = L10n.t("已放弃这条轨迹。")
            return
        }
        if (points.size < 2) {
            state.status = L10n.t("轨迹点太少（不到 2 个），没有保存；走动一段再记录。")
            return
        }
        val name = L10n.t("轨迹") +
            SimpleDateFormat(" MM-dd HH:mm", Locale.US).format(Date(state.trackStartedAtMs))
        state.update {
            it.copy(
                tracks = it.tracks + OviTrack(
                    id = oviNewId("track"),
                    name = name,
                    points = points,
                    createdAtMs = state.trackStartedAtMs,
                ),
            )
        }
        val length = OviGeo.pathLengthMeters(points.map { it.latLng })
        state.status = L10n.tp(
            L10n.t("轨迹已保存："), points.size, L10n.t(" 个点 · "),
            OviGeo.formatDistance(length, english), L10n.t("。"),
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            if (state.recording) stopRecording(save = true)
            offlineJob?.cancel()
        }
    }

    val bottomBarBottom = mapContentPadding.calculateBottomPadding() + 84.dp
    val topBarTop = mapContentPadding.calculateTopPadding() + 2.dp

    Box(modifier = modifier.fillMaxSize()) {
        // 顶部半透明栏（右侧给原卫星缩略图钮留位，左右对齐不重叠）。
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(top = topBarTop, start = 8.dp, end = 56.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OviTopBar(
                searchActive = state.searchExpanded,
                routeActive = state.panel == OviPanel.ROUTE,
                onPersonal = callbacks.onPersonal,
                onSearch = {
                    state.searchExpanded = !state.searchExpanded
                    if (state.searchExpanded) state.panel = OviPanel.NONE
                },
                onScan = { state.scanVisible = true },
                onRoute = {
                    state.togglePanel(OviPanel.ROUTE)
                    state.searchExpanded = false
                },
                onHome = {
                    state.panel = OviPanel.NONE
                    state.searchExpanded = false
                    state.cancelDraft()
                    val target = myLocation
                    if (target != null) {
                        centerCameraOn(target, targetZoom = 15.0)
                    } else {
                        scope.launch {
                            runCatching {
                                mapState.animateCamera(
                                    update = CameraPosition(
                                        center = Position(
                                            latitude = Gcj02.CHINA_CENTER.lat,
                                            longitude = Gcj02.CHINA_CENTER.lng,
                                        ),
                                        zoom = Gcj02.CHINA_ZOOM,
                                        bearing = 0.0,
                                        pitch = 0.0,
                                    ).toCameraUpdate(),
                                    animation = CameraAnimation.Fly {
                                        duration = 700.milliseconds
                                    },
                                )
                            }
                        }
                    }
                },
            )
            if (state.searchExpanded) {
                searchContent()
            }
        }

        // 指南针（左上，顶部栏下方）。
        OviCompass(
            headingDegrees = heading ?: (camera?.bearing?.toFloat() ?: 0f),
            onClick = { resetNorth() },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(
                    top = topBarTop + if (state.searchExpanded) 128.dp else 64.dp,
                    start = 12.dp,
                ),
        )

        // 草稿/记录浮动读数（面板关着也能看测距结果）。
        val floatingReadout = when {
            state.recording -> {
                val length = OviGeo.pathLengthMeters(
                    state.currentTrackPoints.map { it.latLng },
                )
                L10n.tp(
                    L10n.t("● 记录中 "), state.currentTrackPoints.size,
                    L10n.t(" 个点 · "), OviGeo.formatDistance(length, english),
                )
            }
            state.editMode != OviEditMode.NONE -> state.draftReadout()
                ?: when (state.editMode) {
                    OviEditMode.SKETCH_POINT -> L10n.t("点地图任意位置标绘点")
                    OviEditMode.SKETCH_LINE -> L10n.t("点地图逐个加点，连成标绘线")
                    OviEditMode.SKETCH_POLYGON -> L10n.t("点地图逐个加点，围成标绘面")
                    OviEditMode.MEASURE_DISTANCE -> L10n.t("点地图逐个加点，测总长度")
                    OviEditMode.MEASURE_AREA -> L10n.t("点地图逐个加点，测围成面积")
                    OviEditMode.NONE -> null
                }
            else -> null
        }
        if (floatingReadout != null && state.panel == OviPanel.NONE) {
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = bottomBarBottom + 72.dp,
                    ),
                shape = RoundedCornerShape(14.dp),
                elevation = 4.dp,
                backgroundColor = MaterialTheme.colors.surface.copy(alpha = 0.96f),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        text = floatingReadout,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.accentDark,
                    )
                    if (state.editMode != OviEditMode.NONE &&
                        state.editMode != OviEditMode.SKETCH_POINT
                    ) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OviToolButton(
                                label = L10n.t("撤销一点"),
                                enabled = state.draftPoints.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                            ) {
                                if (state.draftPoints.isNotEmpty()) {
                                    state.draftPoints.removeAt(
                                        state.draftPoints.lastIndex,
                                    )
                                }
                            }
                            OviToolButton(
                                label = if (state.editMode ==
                                    OviEditMode.MEASURE_DISTANCE ||
                                    state.editMode == OviEditMode.MEASURE_AREA
                                ) {
                                    L10n.t("存为标绘")
                                } else {
                                    L10n.t("完成保存")
                                },
                                active = true,
                                modifier = Modifier.weight(1f),
                            ) { state.finishDraft(saveAsSketch = true) }
                            OviToolButton(
                                label = L10n.t("结束"),
                                modifier = Modifier.weight(1f),
                            ) { state.finishDraft(saveAsSketch = false) }
                        }
                    }
                    if (state.editMode == OviEditMode.SKETCH_POINT) {
                        Spacer(Modifier.height(8.dp))
                        OviToolButton(
                            label = L10n.t("结束标绘"),
                            active = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) { state.cancelDraft() }
                    }
                }
            }
        }

        // 状态提示（工具操作结果，点按关闭）。
        val statusText = state.status
        if (statusText != null) {
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = bottomBarBottom +
                            if (floatingReadout != null &&
                                state.panel == OviPanel.NONE
                            ) {
                                150.dp
                            } else {
                                72.dp
                            },
                    )
                    .clickable { state.status = null },
                shape = RoundedCornerShape(14.dp),
                elevation = 3.dp,
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        // 左下读数 + 右下比例尺（同一行左右对齐，底栏上方）。
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = bottomBarBottom + 64.dp,
                ),
            verticalAlignment = Alignment.Bottom,
        ) {
            OviMapReadout(
                text = L10n.tp(
                    selectedLayer.label,
                    if (state.offlineMode) L10n.t("·离线") else "",
                    " · z", String.format(Locale.US, "%.1f", zoom),
                    centerGcj?.let {
                        String.format(Locale.US, " · %.5f, %.5f", it.lat, it.lng)
                    } ?: "",
                ),
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.weight(1f))
            OviScaleBar(scale = scale)
        }

        // 底部半透明栏。
        OviBottomBar(
            locating = locating,
            panel = state.panel,
            recording = state.recording,
            onLocate = callbacks.onLocate,
            onEdit = { state.togglePanel(OviPanel.EDIT) },
            onFavorites = { state.togglePanel(OviPanel.FAVORITES) },
            onImHere = {
                if (myLocation != null) {
                    state.imHereVisible = true
                    centerCameraOn(myLocation, targetZoom = 16.0)
                } else {
                    state.imHerePending = true
                    callbacks.onLocate()
                }
            },
            onMore = { state.togglePanel(OviPanel.MORE) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 8.dp, end = 8.dp, bottom = bottomBarBottom),
        )

        // 工具面板（底栏上方展开）。
        if (state.panel != OviPanel.NONE) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        bottom = bottomBarBottom + 64.dp,
                    ),
            ) {
                when (state.panel) {
                    OviPanel.EDIT -> OviEditPanel(
                        state = state,
                        english = english,
                        onStartRecording = { startRecording() },
                        onStopRecording = { save -> stopRecording(save) },
                        onLocateSketch = { sketch ->
                            sketch.points.firstOrNull()?.let {
                                centerCameraOn(it)
                                callbacks.onDropMarker(sketch.name, it, false)
                            }
                            state.panel = OviPanel.NONE
                        },
                        onLocateTrack = { track ->
                            track.points.firstOrNull()?.let {
                                centerCameraOn(it.latLng, targetZoom = 15.0)
                            }
                            state.panel = OviPanel.NONE
                        },
                    )
                    OviPanel.FAVORITES -> OviFavoritesPanel(
                        state = state,
                        marker = marker,
                        centerWgs = centerWgs,
                        myLocation = myLocation,
                        onLocateFavorite = { favorite ->
                            centerCameraOn(favorite.latLng)
                            callbacks.onDropMarker(
                                favorite.name,
                                favorite.latLng,
                                false,
                            )
                            state.panel = OviPanel.NONE
                        },
                        onNavigateFavorite = { favorite ->
                            callbacks.onNavigate(favorite.latLng, favorite.name)
                        },
                    )
                    OviPanel.MORE -> OviMorePanel(
                        state = state,
                        selectedLayer = selectedLayer,
                        onSelectLayer = callbacks.onSelectLayer,
                        centerWgs = centerWgs,
                        centerGcj = centerGcj,
                        downloading = downloading,
                        offlineStatus = offlineStatus,
                        offlineSizeMb = offlineSizeMb,
                        onDownloadOffline = { downloadOfflineArea() },
                        onCancelOffline = {
                            offlineJob?.cancel()
                            downloading = false
                            offlineStatus = L10n.t("已取消离线下载，已下载的瓦片保留。")
                            refreshOfflineSize()
                        },
                        onClearOffline = {
                            scope.launch(Dispatchers.IO) {
                                offlineDir.deleteRecursively()
                                withContext(Dispatchers.Main) {
                                    state.offlineMode = false
                                    offlineStatus = L10n.t("离线瓦片已清除。")
                                    refreshOfflineSize()
                                }
                            }
                        },
                        onImport = {
                            importLauncher.launch(arrayOf("*/*"))
                        },
                        onExport = { isGpx ->
                            val fileName = if (isGpx) {
                                "mylove-map.gpx"
                            } else {
                                "mylove-map.kml"
                            }
                            pendingExport = fileName to if (isGpx) {
                                OviExchange.exportGpx(state.data)
                            } else {
                                OviExchange.exportKml(state.data)
                            }
                            exportLauncher.launch(fileName)
                        },
                        onCoordinateLocate = { latLngWgs, title ->
                            callbacks.onDropMarker(title, latLngWgs, true)
                            state.panel = OviPanel.NONE
                        },
                    )
                    OviPanel.ROUTE -> OviRoutePanel(
                        state = state,
                        marker = marker,
                        myLocation = myLocation,
                        centerWgs = centerWgs,
                        english = english,
                        onNavigate = callbacks.onNavigate,
                    )
                    OviPanel.NONE -> {}
                }
            }
        }
    }

    // 收藏命名弹窗。
    val pendingFavorite = state.pendingFavorite
    if (pendingFavorite != null) {
        var name by remember(pendingFavorite) { mutableStateOf(pendingFavorite.second) }
        AlertDialog(
            onDismissRequest = { state.pendingFavorite = null },
            title = { Text(L10n.t("收藏这个位置")) },
            text = {
                Column {
                    Text(
                        text = String.format(
                            Locale.US,
                            "%.6f, %.6f",
                            pendingFavorite.first.toMapLatLng().lat,
                            pendingFavorite.first.toMapLatLng().lng,
                        ),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(L10n.t("收藏名称")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val finalName = name.trim().ifBlank { pendingFavorite.second }
                    state.update {
                        it.copy(
                            favorites = it.favorites + OviFavorite(
                                id = oviNewId("fav"),
                                name = finalName,
                                latLng = pendingFavorite.first,
                                createdAtMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                    state.pendingFavorite = null
                    state.status = L10n.tp(
                        L10n.t("已收藏「"), finalName, L10n.t("」，在「收藏」里查看。"),
                    )
                }) { Text(L10n.t("收藏")) }
            },
            dismissButton = {
                TextButton(onClick = { state.pendingFavorite = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    // 我在这信息卡：坐标/海拔/精度，复制与收藏。
    if (state.imHereVisible && myLocation != null) {
        val display = myLocation.toMapLatLng()
        AlertDialog(
            onDismissRequest = { state.imHereVisible = false },
            title = { Text(L10n.t("我在这")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = String.format(
                            Locale.US,
                            L10n.t("纬度 %.6f · 经度 %.6f（地图坐标）"),
                            display.lat,
                            display.lng,
                        ),
                    )
                    Text(
                        text = if (myAltitudeMeters != null) {
                            String.format(
                                Locale.US,
                                L10n.t("海拔约 %.0f 米（GPS 估算）"),
                                myAltitudeMeters,
                            )
                        } else {
                            L10n.t("海拔：这台手机这次定位没提供海拔数据。")
                        },
                    )
                    if (myAccuracyMeters > 0f) {
                        Text(
                            text = String.format(
                                Locale.US,
                                L10n.t("定位精度约 %.0f 米"),
                                myAccuracyMeters,
                            ),
                        )
                    }
                    OviPanelNote(
                        L10n.t("位置只在本机显示，不上传。海拔为 GPS 原始值，与地图高程可能有偏差。"),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(
                        AnnotatedString(
                            String.format(Locale.US, "%.6f,%.6f", display.lat, display.lng),
                        ),
                    )
                    state.imHereVisible = false
                    state.status = L10n.t("已复制我的坐标。")
                }) { Text(L10n.t("复制坐标")) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        state.imHereVisible = false
                        state.pendingFavorite = myLocation to L10n.t("我的位置")
                    }) { Text(L10n.t("收藏此处")) }
                    TextButton(onClick = { state.imHereVisible = false }) {
                        Text(L10n.t("关闭"))
                    }
                }
            },
        )
    }

    // 扫一扫：无内置扫码库时走外部扫码 App + 粘贴坐标/链接兜底。
    if (state.scanVisible) {
        var pasted by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { state.scanVisible = false },
            title = { Text(L10n.t("扫一扫")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OviPanelNote(
                        L10n.t(
                            "本应用暂无内置扫码相机：可调用手机里已装的扫码应用，" +
                                "或把扫到的坐标/地图链接粘贴到下面定位。",
                        ),
                    )
                    OutlinedTextField(
                        value = pasted,
                        onValueChange = { pasted = it },
                        label = { Text(L10n.t("粘贴坐标或地图链接")) },
                        placeholder = { Text("39.90,116.40") },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = parseScannedCoordinate(pasted)
                    if (parsed != null) {
                        state.scanVisible = false
                        callbacks.onDropMarker(
                            L10n.t("扫码位置"),
                            parsed.fromMapLatLng(),
                            true,
                        )
                    } else {
                        state.status = L10n.t(
                            "没认出坐标：请粘贴「纬度,经度」或带坐标的地图链接。",
                        )
                    }
                }) { Text(L10n.t("定位")) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val intent = Intent("com.google.zxing.client.android.SCAN")
                        val launched = runCatching {
                            context.startActivity(intent)
                        }.isSuccess
                        if (!launched) {
                            state.status = L10n.t(
                                "手机里没装可调用的扫码应用，请用粘贴坐标定位。",
                            )
                        }
                    }) { Text(L10n.t("外部扫码")) }
                    TextButton(onClick = { state.scanVisible = false }) {
                        Text(L10n.t("关闭"))
                    }
                }
            },
        )
    }
}

/** 扫码/粘贴文本里提取坐标：geo:、q=lat,lng、裸经纬度都认（地图坐标口径）。 */
internal fun parseScannedCoordinate(text: String): LatLng? {
    HomeMapCoordinateParser.parse(text.trim())?.let { return it }
    val match = Regex("(-?\\d{1,3}\\.\\d+)\\s*[,，]\\s*(-?\\d{1,3}\\.\\d+)")
        .find(text) ?: return null
    val first = match.groupValues[1].toDoubleOrNull() ?: return null
    val second = match.groupValues[2].toDoubleOrNull() ?: return null
    return HomeMapCoordinateParser.parse("$first,$second")
}
