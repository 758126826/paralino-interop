package app.paralino.android.interop.ui.map

import app.paralino.android.utils.L10n

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.paralino.android.ui.map.maplibre.rememberMapTileFallback
import app.paralino.android.ui.map.maplibre.GenericMapLibreMapWrapper
import app.paralino.android.ui.map.maplibre.MapLayer
import app.paralino.android.ui.map.maplibre.MapLayerStore
import app.paralino.android.ui.map.maplibre.MapLibreMapCircle
import app.paralino.android.ui.map.maplibre.MapLibreMapUiControlledData
import app.paralino.android.ui.map.maplibre.MapLibreMyLocationMarker
import app.paralino.android.ui.map.maplibre.rememberMapLibreMapState
import app.paralino.android.ui.map.maplibre.toMapLatLng
import app.paralino.android.interop.parity.LocationHistoryReporter
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.presence.MotionClassifier
import app.paralino.android.interop.presence.MotionState
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.android.interop.contact.ContactProfileStore
import app.paralino.android.interop.ui.contact.ContactAvatar
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.core.models.location.LatLng
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.ui.theme.AppColors
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import java.net.URL

/**
 * 对方状态一行文案：名字 · 状态 label · 速度 · x 秒前（过期明示）。
 * 状态未知不编造（label 缺失只写名字与时间），速度未知不显示。
 * 小人物点击、位置到达、底部状态卡共用，保证三处口径一致。
 */
private fun peerStatusText(marker: PeerMapMarker, motionState: MotionState?): String {
    if (marker.masked) {
        return marker.title + " · " +
            (marker.maskMessage?.ifBlank { null } ?: L10n.t("在隐私区内")) +
            L10n.t("（准确位置已遮蔽）· ") +
            L10n.tp((marker.ageSeconds()), L10n.t(" 秒前"))
    }
    val parts = mutableListOf(marker.title)
    if (marker.blurred) parts += L10n.t("位置已模糊（约数）")
    motionState?.label?.takeIf { it.isNotBlank() }?.let { parts += it }
    // MotionState.label 已含有效速度（如「走路 5km/h」），不重复拼；
    // 尚无判定结果时才用原始速度补上。
    if (motionState == null) {
        marker.speedText()?.let { parts += it }
    }
    parts += L10n.tp((marker.ageSeconds()), L10n.t(" 秒前")) +
        if (marker.isStale()) L10n.t("（已过期）") else ""
    return parts.joinToString(" · ")
}

/**
 * 自有位置共享地图页（第二十四阶段）：真实高德瓦片地图
 * （复用 [GenericMapLibreMapWrapper] + AmapMapStyle，默认中国
 * 全境视角、中文标注、GCJ-02 展示坐标）。
 *
 * - 游客与登录用户都可进：游客只浏览，不要求账号、不上传位置。
 * - 「我的位置」按钮：无定位权限先请求权限（拒绝给中文提示，
 *   地图仍可浏览）；有权限取本机位置、打个人标记并移动相机。
 *   位置只在本机显示，本页不上传任何坐标。
 * - 家人位置标记：互通位置会话回传的 PeerLocationData 经
 *   [PeerMapMarker] 约定（WGS-84 原始坐标，渲染层转 GCJ-02）
 *   在此叠加精度圈+小人物标记（第三十阶段 B：性别形象、运动
 *   姿态动画、交通徽章、上下箭头、状态小字，见
 *   [PersonPresenceMarker]）；每台设备一个 MotionClassifier
 *   判定状态，底部状态卡同步显示 label+速度。[peerMarkers]
 *   为 null 时自动从 InteropSessionManager 取正在查看的位置
 *   会话，无数据不伪造。
 *
 * - 「导航」按钮（任务 C）：每位家人状态行右侧一个，跳高德
 *   地图导航到对方位置（GCJ-02，见 AmapNavigation 回退链）；
 *   对方位置过期（>60 秒）先中文警告、再点一次才按最后位置走。
 *
 * 每个按钮都有反馈：返回、我的位置（权限/定位中/失败提示）、导航。
 */
@Composable
fun OwnMapScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    isGuest: Boolean = false,
    /** 对方标记；null=自动取互通位置会话，空列表=明确无标记。 */
    peerMarkers: List<PeerMapMarker>? = null,
) {
    val interopState by InteropSessionManager.state.collectAsState()
    // 本地备注/头像（任务 2）：标记标题按设备键查备注优先，
    // 底部卡与小人物名字牌共用同一显示名与头像文件。
    val mapContext = LocalContext.current
    val contactStore = remember(mapContext) {
        ContactProfileStore(mapContext.applicationContext)
    }
    val contactVersion by ContactProfileStore.versionFlow.collectAsState()
    val rawPeerMarkers = peerMarkers ?: interopState.outgoing.values
        .filter {
            it.scope == ConsentScope.LOCATION_SHARE &&
                (it.phase == OutgoingPhase.WAITING ||
                    it.phase == OutgoingPhase.ACTIVE)
        }
        .mapNotNull { ui -> ui.peerLocation?.toPeerMapMarker() }
    val effectivePeerMarkers = run {
        check(contactVersion >= 0) // 读版本号，备注改完触发重组
        rawPeerMarkers.map { marker ->
            marker.copy(
                title = ContactDisplay.resolveName(
                    contactStore.remark(
                        listOf(ContactDisplay.deviceKey(marker.deviceId)),
                    ),
                    marker.title,
                ),
            )
        }
    }

    // 小人物运动状态（第三十阶段 B）：每台设备一个 MotionClassifier
    // 跨位置更新保留（判状态要看速度/海拔趋势，不能每报新建）。
    // marker 列表变化时只把新样本（capturedAtMs 变了的）喂给分类器，
    // 同一样本不重复喂，避免趋势被同一数据刷歪。
    val motionClassifiers = remember { mutableMapOf<String, MotionClassifier>() }
    val lastClassifiedAtMs = remember { mutableMapOf<String, Long>() }
    // 上一轮判定结果的普通持有者（非 snapshot 状态，组合期读写安全）。
    val motionStatesHolder = remember {
        object { var value: Map<String, MotionState> = emptyMap() }
    }
    val motionStates: Map<String, MotionState> = remember(effectivePeerMarkers) {
        val next = motionStatesHolder.value.toMutableMap()
        effectivePeerMarkers.forEach { marker ->
            if (lastClassifiedAtMs[marker.deviceId] != marker.capturedAtMs) {
                val classifier = motionClassifiers.getOrPut(marker.deviceId) {
                    MotionClassifier()
                }
                next[marker.deviceId] = classifier.update(
                    marker.speedMps,
                    marker.altitudeM,
                    marker.capturedAtMs,
                    marker.accuracyMeters,
                    marker.speedAccuracyMps,
                    marker.lat,
                    marker.lng,
                )
                lastClassifiedAtMs[marker.deviceId] = marker.capturedAtMs
            }
        }
        // 已不在地图上的设备清掉状态与分类器，下次出现重新判定。
        val aliveIds = effectivePeerMarkers.map { it.deviceId }.toSet()
        next.keys.retainAll(aliveIds)
        motionClassifiers.keys.retainAll(aliveIds)
        lastClassifiedAtMs.keys.retainAll(aliveIds)
        motionStatesHolder.value = next
        next
    }
    // 静止标记吸附：判定静止时显示坐标钉住锚点，漂移不乱飘；
    // 移动/位移超半径自动跟随（见 stabilizePeerMarker）。
    val markerAnchors = remember {
        mutableMapOf<String, Pair<Double, Double>>()
    }
    val displayPeerMarkers = remember(effectivePeerMarkers, motionStates) {
        val alive = effectivePeerMarkers.map { it.deviceId }.toSet()
        markerAnchors.keys.retainAll(alive)
        effectivePeerMarkers.map { marker ->
            val still = motionStates[marker.deviceId]?.transport ==
                app.paralino.android.interop.presence.TransportMode.STILL
            val (display, newAnchor) = stabilizePeerMarker(
                markerAnchors[marker.deviceId], marker, still,
            )
            markerAnchors[marker.deviceId] = newAnchor
            display
        }
    }
    val context = LocalContext.current
    var myLocation by remember { mutableStateOf<LatLng?>(null) }
    var myAccuracy by remember { mutableStateOf(0f) }
    var statusText by remember {
        mutableStateOf(
            if (isGuest) {
                L10n.t("游客模式：可自由浏览地图，不上传你的位置。点「我的位置」只在本机显示。")
            } else {
                L10n.t("地图默认显示中国范围。点「我的位置」查看本机位置；") +
                    L10n.t("互相确认的家人位置接通后会显示在这里。")
            },
        )
    }
    var locating by remember { mutableStateOf(false) }
    // 过期位置导航二次确认：记下已警告过的设备，再点一次才走。
    var staleNavWarnedFor by remember { mutableStateOf<String?>(null) }
    // 图层四选一（标准/高德卫星/谷歌可选/路况）：恢复上次选择（没选过默认高德卫星），
    // 点选立即生效并持久化；切到路况时刷新时间戳绕过瓦片缓存拿最新路况，
    // 已在路况时再点一次「路况」同样刷新。
    val mapLayerStore = remember(context) { MapLayerStore(context) }
    var mapLayer by remember { mutableStateOf(mapLayerStore.load()) }
    var trafficTimestampMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var mapLoaded by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var savedCamera by remember { mutableStateOf<CameraPosition?>(null) }
    // 瓦片探活与自动切备用源（换域名族、卫星落标准图、中文状态）；
    // 全部失败才显示中文重试卡，不无限空白。见 MapTileProbe。
    val tileFallback = rememberMapTileFallback(
        requestedLayer = mapLayer,
        reloadNonce = reloadNonce,
    )
    val mapLoadFailed = tileFallback.failed

    fun selectMapLayer(layer: MapLayer) {
        if (tileFallback.failed) {
            mapLoaded = false
        }
        mapLayer = layer
        mapLayerStore.save(layer)
        if (layer == MapLayer.TRAFFIC) {
            trafficTimestampMs = System.currentTimeMillis()
        }
        statusText = when (layer) {
            MapLayer.STANDARD -> L10n.t("已切换到标准图。")
            MapLayer.SATELLITE -> L10n.t("已切换到高德卫星图。")
            MapLayer.GOOGLE_SATELLITE -> L10n.t("正在加载谷歌卫星图，请稍候…")
            MapLayer.TRAFFIC -> L10n.t("已切换到路况图：绿畅通、黄缓行、红拥堵、深红严重拥堵；") +
                L10n.t("再点一次「路况」可刷新。")
        }
    }

    // 一次性定位监听：拿到位置或页面离开时移除，避免后台持续定位。
    val locationListener = remember {
        object : LocationListener {
            var onResult: ((Location?) -> Unit)? = null

            override fun onLocationChanged(location: Location) {
                onResult?.invoke(location)
            }

            @Deprecated("旧系统回调，保留空实现兼容")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }

            override fun onProviderEnabled(provider: String) {
            }

            override fun onProviderDisabled(provider: String) {
                onResult?.invoke(null)
            }
        }
    }
    // 「我的位置」一次性定位超时（15 秒）：无新定位时回退最近位置
    // 并明示其年龄，不让「定位中…」无限挂着。
    val locateTimeout = remember {
        object { var runnable: Runnable? = null }
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    DisposableEffect(context) {
        onDispose {
            locateTimeout.runnable?.let { mainHandler.removeCallbacks(it) }
            locateTimeout.runnable = null
            val manager = context.getSystemService(Context.LOCATION_SERVICE)
                as? LocationManager
            runCatching { manager?.removeUpdates(locationListener) }
        }
    }

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

    // 相机移动在 mapState 就绪后由下方 LaunchedEffect 式回调处理：
    // 这里只保存目标位置，mapState 声明后用 rememberUpdatedState 桥接。
    var pendingCameraTarget by remember { mutableStateOf<LatLng?>(null) }

    @SuppressLint("MissingPermission")
    fun fetchMyLocation() {
        if (!hasLocationPermission()) {
            statusText = L10n.t("还没有定位权限，点「我的位置」允许后才能显示本机位置；") +
                L10n.t("不允许也可以继续浏览地图。")
            return
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager
        if (manager == null) {
            statusText = L10n.t("这台手机暂时取不到定位服务，地图仍可浏览。")
            return
        }
        locating = true
        statusText = L10n.t("正在定位…")
        val lastKnown = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).filter { provider ->
            runCatching { manager.isProviderEnabled(provider) }
                .getOrDefault(false)
        }

        fun applyLocation(location: Location, staleNote: String?) {
            locating = false
            myLocation = LatLng(location.latitude, location.longitude)
            // 位置历史真上报（内部按群合同变换/节流/离线队列；
            // 隐私区/假位置/关共享样本不进历史）。
            if (staleNote == null) {
                LocationHistoryReporter.onLocationSample(
                    context.applicationContext,
                    lat = location.latitude, lng = location.longitude,
                    accuracyMeters = if (location.hasAccuracy()) {
                        location.accuracy
                    } else {
                        null
                    },
                    speedMps = if (location.hasSpeed()) location.speed else null,
                    altitudeMeters = if (location.hasAltitude()) {
                        location.altitude
                    } else {
                        null
                    },
                    capturedAtMs = location.time,
                    provider = location.provider,
                )
            }
            myAccuracy = if (location.hasAccuracy()) location.accuracy else 0f
            pendingCameraTarget = myLocation
            // 定位成功默认不弹提示；只有用的是旧位置才明示年龄。
            statusText = staleNote ?: ""
        }

        fun staleNote(location: Location): String {
            val ageMin = ((System.currentTimeMillis() - location.time) / 60_000)
                .coerceAtLeast(0)
            return L10n.tp(L10n.t("这是约 "), (ageMin), L10n.t(" 分钟前的位置，暂时定不到新位置；")) +
                L10n.t("到窗边或打开定位开关后再点「我的位置」刷新。")
        }

        // 2 分钟内的最近位置够新，直接居中，不等新定位。
        if (lastKnown != null &&
            System.currentTimeMillis() - lastKnown.time <= 120_000
        ) {
            applyLocation(lastKnown, staleNote = null)
            return
        }
        if (providers.isEmpty()) {
            if (lastKnown != null) {
                applyLocation(lastKnown, staleNote(lastKnown))
            } else {
                locating = false
                statusText = L10n.t("手机定位开关没打开，打开后再点「我的位置」。地图仍可浏览。")
            }
            return
        }
        // 请求新定位（GPS+网络谁先到用谁），15 秒超时回退旧位置/明示失败。
        locationListener.onResult = { location ->
            locateTimeout.runnable?.let { mainHandler.removeCallbacks(it) }
            locateTimeout.runnable = null
            runCatching { manager.removeUpdates(locationListener) }
            if (location != null) {
                applyLocation(location, staleNote = null)
            } else if (lastKnown != null) {
                applyLocation(lastKnown, staleNote(lastKnown))
            } else {
                locating = false
                statusText = L10n.t("暂时定不到位：请确认手机定位开关已打开，到窗边再试。") +
                    L10n.t("地图仍可浏览。")
            }
        }
        val timeout = Runnable {
            locateTimeout.runnable = null
            runCatching { manager.removeUpdates(locationListener) }
            if (lastKnown != null) {
                applyLocation(lastKnown, staleNote(lastKnown))
            } else {
                locating = false
                statusText = L10n.t("定位超时：请确认手机定位开关已打开，到窗边再点") +
                    L10n.t("「我的位置」重试。地图仍可浏览。")
            }
        }
        locateTimeout.runnable = timeout
        mainHandler.postDelayed(timeout, 15_000)
        var started = false
        for (provider in providers) {
            runCatching {
                manager.requestLocationUpdates(provider, 0L, 0f, locationListener)
                started = true
            }
        }
        if (!started) {
            mainHandler.removeCallbacks(timeout)
            locateTimeout.runnable = null
            locating = false
            statusText = L10n.t("定位启动失败，请稍后再试。地图仍可浏览。")
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            fetchMyLocation()
        } else {
            statusText = L10n.t("你拒绝了定位权限，地图仍可自由浏览；") +
                L10n.t("想看自己的位置时再点「我的位置」允许即可。")
        }
    }

    val darkTheme = isSystemInDarkTheme()
    val locationForMarker = myLocation
    val accuracyForMarker = myAccuracy
    val mapState = key(reloadNonce) {
        rememberMapLibreMapState(
            mapsSDKProvider = null,
            initialCameraPosition = savedCamera,
            isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
            isSystemInDarkTheme = darkTheme,
            mapLayer = tileFallback.effectiveLayer,
            trafficTimestampMs = trafficTimestampMs,
            tileSource = tileFallback.source,
            content = {
            if (locationForMarker != null) {
                if (accuracyForMarker > 0f) {
                    MapLibreMapCircle(
                        markerId = "own-my-location",
                        lat = locationForMarker.lat,
                        lng = locationForMarker.lng,
                        accuracy = accuracyForMarker,
                        pinType = MapPinType.MEMBER,
                        isFocused = true,
                        isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
                        onClick = {
                            statusText = L10n.t("圆圈是定位精度范围，位置只在本机显示。")
                        },
                    )
                }
                val source = rememberGeoJsonSource(
                    data = remember(locationForMarker) {
                        GeoJsonData.Features(
                            locationForMarker.toMapLatLng().let {
                                Point(longitude = it.lng, latitude = it.lat)
                            },
                        )
                    },
                )
                // 导航箭头（嫩红+精度圈），不再用无头像占位图（感叹号）
                MapLibreMyLocationMarker(
                    source = source,
                    onClick = {
                        statusText = L10n.t("这是你的位置（只在本机显示，不上传）。")
                    },
                )
            }
            // 对方位置标记（同意后回传）：精度圈 + 小人物标记
            // （第三十阶段 B，姿态/状态小字见 PersonPresenceMarker），
            // 坐标在此转 GCJ-02。key 按设备固定，动画帧与图层不串位。
            displayPeerMarkers.forEach { marker ->
                key(marker.markerId) {
                    val accuracy = marker.accuracyMeters ?: 0f
                    val motionState = motionStates[marker.deviceId]
                    if (accuracy > 0f) {
                        MapLibreMapCircle(
                            markerId = marker.markerId,
                            lat = marker.lat,
                            lng = marker.lng,
                            accuracy = accuracy,
                            pinType = MapPinType.MEMBER,
                            isFocused = true,
                            isSatelliteMode =
                                tileFallback.effectiveLayer.isSatellite,
                            onClick = {
                                statusText = L10n.tp((marker.title), L10n.t("的位置精度范围")) +
                                    L10n.tp("（", (marker.ageSeconds()), L10n.t(" 秒前）"))
                            },
                        )
                    }
                    val peerSource = rememberGeoJsonSource(
                        data = remember(marker.lat, marker.lng) {
                            GeoJsonData.Features(
                                LatLng(marker.lat, marker.lng).toMapLatLng().let {
                                    Point(longitude = it.lng, latitude = it.lat)
                                },
                            )
                        },
                    )
                    PersonPresenceMarker(
                        marker = marker,
                        avatarFile = contactStore.avatarFile(
                            listOf(
                                ContactDisplay.deviceKey(marker.deviceId),
                            ),
                        ),
                        motionState = motionState,
                        source = peerSource,
                        onClick = {
                            statusText = peerStatusText(marker, motionState)
                        },
                    )
                }
            }
            },
        )
    }

    // 对方位置到达后把相机移到对方标记（每台设备只自动移一次，
    // 之后用户可自由拖动，不被 5 秒一报的位置拽走视角）。
    var peerCameraMovedFor by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(displayPeerMarkers, mapLoaded) {
        val marker = displayPeerMarkers.firstOrNull() ?: return@LaunchedEffect
        if (!mapLoaded || peerCameraMovedFor == marker.markerId) {
            return@LaunchedEffect
        }
        val display = LatLng(marker.lat, marker.lng).toMapLatLng()
        runCatching {
            mapState.setCameraPosition(
                CameraPosition(
                    center = Position(latitude = display.lat, longitude = display.lng),
                    zoom = 15.0,
                    bearing = 0.0,
                    pitch = 0.0,
                ),
            )
        }
        peerCameraMovedFor = marker.markerId
        statusText = peerStatusText(marker, motionStates[marker.deviceId])
    }

    // 定位成功后把相机移到本机位置（GCJ-02 展示坐标）。
    androidx.compose.runtime.LaunchedEffect(pendingCameraTarget, mapLoaded) {
        val target = pendingCameraTarget ?: return@LaunchedEffect
        if (!mapLoaded) return@LaunchedEffect
        val display = target.toMapLatLng()
        runCatching {
            mapState.setCameraPosition(
                CameraPosition(
                    center = Position(latitude = display.lat, longitude = display.lng),
                    zoom = 15.0,
                    bearing = 0.0,
                    pitch = 0.0,
                ),
            )
        }
        pendingCameraTarget = null
    }

    Box(modifier = modifier.fillMaxSize()) {
        GenericMapLibreMapWrapper(
            modifier = Modifier.fillMaxSize(),
            mapData = MapLibreMapUiControlledData(
                mapState = mapState,
                contentPadding = PaddingValues(
                    top = 176.dp,
                    bottom = 120.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
                isCompactAttribution = true,
            ),
            onMapClick = {
                statusText = if (myLocation != null) {
                    L10n.t("拖动、缩放可自由浏览地图。")
                } else {
                    L10n.t("拖动、缩放可自由浏览地图；点「我的位置」显示本机位置。")
                }
            },
            onMapLongClick = {
                statusText = L10n.t("长按位置暂不保存；家人位置需互相确认后才显示。")
            },
            onMapLoaded = {
                mapLoaded = true
                tileFallback.onMapLoaded()
            },
            onMapAttributionExpanded = {},
            onMapLoadTimeout = {
                // 探活已通只是 Idle 没等到：按已加载处理，不误报。
                if (tileFallback.onLoadTimeout(tileFallback.loadTimeoutMs())) mapLoaded = true
            },
            loadAttemptKey = tileFallback.effectiveLayer.name +
                tileFallback.source.name + reloadNonce + trafficTimestampMs,
            // 谷歌慢源延长 Idle 超时，加载中不误报失败。
            loadTimeoutMs = tileFallback.loadTimeoutMs(),
        )

        // 顶部栏：返回 + 标题
        Card(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            shape = RoundedCornerShape(16.dp),
            elevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onBack) { Text(L10n.t("← 返回"), fontSize = 15.sp) }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = L10n.t("位置共享"),
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Text(
                            text = (if (isGuest) L10n.t("游客浏览 · 高德地图") else L10n.t("高德地图 · 中国默认视角")) +
                                L10n.tp(" · ", (mapLayer.label), L10n.t("图")),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                // 图层切换按钮组：标准 / 卫星 / 谷歌 / 路况，选中高亮，点选即时生效并记住
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MapLayer.entries.forEach { layer ->
                        val selected = layer == mapLayer
                        Button(
                            onClick = { selectMapLayer(layer) },
                            modifier = Modifier.weight(1f).heightIn(min = 40.dp),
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
                                text = layer.label,
                                fontSize = 15.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
                val tileStatus = tileFallback.statusText
                if (tileStatus != null) {
                    Text(
                        text = L10n.t(tileStatus),
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(2.dp))
            }
        }

        // 底部：状态说明 + 我的位置按钮
        Card(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            shape = RoundedCornerShape(16.dp),
            elevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                // 底部状态卡：每位家人一行「名字 · 状态 · 速度 · x 秒前」，
                // 与小人物下方小字互为备份（小字看不清时看这里）。
                displayPeerMarkers.forEach { marker ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ContactAvatar(
                            displayName = marker.title,
                            avatarFile = contactStore.avatarFile(
                                listOf(
                                    ContactDisplay.deviceKey(
                                        marker.deviceId,
                                    ),
                                ),
                            ),
                            size = 32.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = peerStatusText(
                                marker,
                                motionStates[marker.deviceId],
                            ),
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = AppColors.accentDark,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (marker.isStale() &&
                                    staleNavWarnedFor != marker.deviceId
                                ) {
                                    staleNavWarnedFor = marker.deviceId
                                    statusText = L10n.tp((marker.title), L10n.t("的位置已过期")) +
                                        L10n.tp("（", (marker.ageSeconds()), L10n.t(" 秒前），")) +
                                        L10n.t("再点一次「导航」按最后位置走；") +
                                        L10n.t("或等对方位置刷新后再导航。")
                                } else {
                                    staleNavWarnedFor = null
                                    statusText = when (
                                        navigateToPeerInAmap(
                                            context,
                                            marker,
                                            myLocation,
                                        )
                                    ) {
                                        AmapNavResult.AMAP_NAVI ->
                                            L10n.tp(L10n.t("已打开高德地图导航到"), (marker.title), L10n.t("的位置。"))
                                        AmapNavResult.AMAP_ROUTE ->
                                            L10n.tp(L10n.t("已打开高德地图路线规划到"), (marker.title), L10n.t("的位置。"))
                                        AmapNavResult.AMAP_WEB ->
                                            L10n.t("没装高德地图，已打开高德网页导航到") +
                                                L10n.tp((marker.title), L10n.t("的位置。"))
                                        AmapNavResult.SYSTEM_CHOOSER ->
                                            L10n.t("没装高德地图，请选择地图 App 导航到") +
                                                L10n.tp((marker.title), L10n.t("的位置。"))
                                        AmapNavResult.FAILED ->
                                            L10n.t("打不开地图导航：请确认已装高德地图") +
                                                L10n.t("或浏览器可用，再点「导航」重试。")
                                    }
                                }
                            },
                            modifier = Modifier.heightIn(min = 44.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = AppColors.accentDark,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(L10n.t("导航"), fontSize = 15.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                // 点击小人物时 statusText 与上面状态行相同，不重复显示。
                val peerLines = displayPeerMarkers.map {
                    peerStatusText(it, motionStates[it.deviceId])
                }
                if (statusText.isNotBlank() && statusText !in peerLines) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.height(12.dp))
                } else if (displayPeerMarkers.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                }
                Button(
                    onClick = {
                        if (hasLocationPermission()) {
                            fetchMyLocation()
                        } else {
                            statusText = L10n.t("需要定位权限才能显示你的位置，") +
                                L10n.t("位置只在本机显示、不上传。")
                            permissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                ),
                            )
                        }
                    },
                    enabled = !locating,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = AppColors.accentDark,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        if (locating) L10n.t("定位中…") else L10n.t("我的位置"),
                        fontSize = 15.sp,
                    )
                }
            }
        }

        if (!mapLoaded && !mapLoadFailed) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colors.surface.copy(alpha = 0.92f))
                    .border(
                        1.dp,
                        AppColors.accent.copy(alpha = 0.4f),
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L10n.t("地图加载中…"), style = MaterialTheme.typography.body2)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        L10n.t("高德地图"),
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                    )
                }
            }
        }

        // 加载失败/瓦片不可达：中文说明 + 重试（重建地图、保留相机视角）
        if (mapLoadFailed) {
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
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = (tileFallback.failureReason?.let {
                            L10n.t("失败原因：") + it + "。"
                        } ?: L10n.t("可能是网络慢，或地图瓦片暂时连不上。")) +
                            L10n.t("检查网络后点重试；也可以先切换标准/卫星图试试。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = {
                            savedCamera = runCatching { mapState.cameraPosition }
                                .getOrNull()
                            mapLoaded = false
                            tileFallback.prepareRetry()
                            reloadNonce += 1
                            statusText = L10n.t("正在重新加载地图…")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = AppColors.accentDark,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(L10n.t("重试加载地图"), fontSize = 15.sp)
                    }
                }
            }
        }
    }
}
