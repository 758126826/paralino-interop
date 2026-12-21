package app.paralino.android.ui.map.maplibre

import app.paralino.android.utils.L10n

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.map.AmapNavResult
import app.paralino.android.interop.ui.map.navigateToLatLngInAmap
import app.paralino.android.ui.map.MyLocationResult
import app.paralino.android.ui.map.OneShotMyLocationLocator
import app.paralino.android.ui.map.hasMyLocationPermission
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.ui.theme.AppColors
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.spatialk.geojson.Point
import app.paralino.android.ui.map.maplibre.history.MapLibreLocationHistoryMapContent
import app.paralino.android.ui.map.maplibre.history.rememberMapLibreLocationHistoryMapController
import app.paralino.core.presentation.history.LocationHistoryScreenUiState
import app.paralino.core.presentation.history.LocationHistoryUiEvent
import app.paralino.core.presentation.map.MapHomeScreenState
import app.paralino.core.presentation.map.MapHomeScreenUiEvent
import app.paralino.core.models.location.LatLng
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun HomeScreenMapLibreMapComposable(
    modifier: Modifier = Modifier,
    uiState: MapHomeScreenState,
    readyState: MapHomeScreenState.Ready?,
    historyUiState: LocationHistoryScreenUiState?,
    mapContentPadding: PaddingValues,
    onMainEvent: (MapHomeScreenUiEvent) -> Unit,
    onHistoryEvent: (LocationHistoryUiEvent) -> Unit,
    // 顶部「共享」入口：直达功能按钮里「位置」的全部功能
    // （选成员→位置共享面板，与功能宫格点「位置」同一路由）。
    onShareLocation: () -> Unit = {},
) {
    var isMapLoaded by remember { mutableStateOf(false) }
    val isDarkTheme = isSystemInDarkTheme()
    val context = LocalContext.current
    // 主页地图图层四选一（标准/卫星/谷歌/路况，任务 4）：主页
    // 单独持久化（MapLayerStore.loadHome），没选过默认谷歌地图；
    // 功能里位置地图（位置共享/围栏/轨迹/SOS）仍用原来的选择
    // 与高德卫星默认，互不影响。点选立即生效并记住，切路况刷新
    // 时间戳拿最新路况（已在路况再点一次同样刷新）。谷歌源探活
    // 失败时 tileFallback 自动切回高德卫星并中文明示，不空白。
    val mapLayerStore = remember(context) { MapLayerStore(context) }
    var selectedLayer by remember { mutableStateOf(mapLayerStore.loadHome()) }
    // 搜索框旁地图切换按钮展开的图层菜单。
    var layerMenuExpanded by remember { mutableStateOf(false) }
    var trafficTimestampMs by remember {
        mutableLongStateOf(System.currentTimeMillis())
    }
    // 瓦片探活与自动切备用源：此前主页既不探活也不接超时回调，
    // 瓦片连不上时遮罩撤掉后只剩空白、没有任何中文说明或重试。
    // 探活失败先换域名族，卫星仍失败自动落标准图，全部失败
    // 显示中文重试。
    var reloadNonce by remember { mutableIntStateOf(0) }
    var savedCamera by remember { mutableStateOf<CameraPosition?>(null) }
    val tileFallback = rememberMapTileFallback(
        requestedLayer = selectedLayer,
        reloadNonce = reloadNonce,
    )

    // 自定义地图源（奥维式粘贴添加）：选中时主页底图用自定义
    // 模板，内置探活/自动切源不介入；选内置图层即退出自定义。
    val customSourceStore = remember(context) { CustomMapSourceStore(context) }
    var customSources by remember { mutableStateOf(customSourceStore.loadAll()) }
    var selectedCustomId by remember {
        mutableStateOf(
            customSourceStore.loadSelectedId()
                ?.takeIf { id -> customSources.any { it.id == id } },
        )
    }
    val selectedCustomSource =
        customSources.firstOrNull { it.id == selectedCustomId }

    // 当前瓦片坐标系同步展示层：自定义源按其坐标系纠偏，
    // 内置图层 GCJ-02；离开主页恢复 GCJ-02 不影响围栏/轨迹地图。
    LaunchedEffect(selectedCustomSource?.coordSystem) {
        HomeMapCoordSystem.current =
            selectedCustomSource?.coordSystem ?: MapCoordSystem.GCJ02
    }
    DisposableEffect(Unit) {
        onDispose { HomeMapCoordSystem.current = MapCoordSystem.GCJ02 }
    }

    fun selectCustomSource(source: CustomMapSource?) {
        selectedCustomId = source?.id
        customSourceStore.saveSelectedId(source?.id)
        if (source != null) {
            isMapLoaded = false
            reloadNonce += 1
        }
    }

    fun addCustomSource(
        name: String,
        rawTemplate: String,
        coordSystem: MapCoordSystem,
    ): String? {
        return when (val parsed = CustomMapSourceValidator.parse(rawTemplate)) {
            is CustomMapSourceParse.Failed -> parsed.message
            is CustomMapSourceParse.Ok -> {
                val existing = customSources.firstOrNull {
                    it.template == parsed.template
                }
                if (existing != null) {
                    // 同一模板重新添加 = 改坐标系（选错偏移时用）。
                    val updated = existing.copy(coordSystem = coordSystem)
                    customSources = customSources.map {
                        if (it.id == existing.id) updated else it
                    }
                    customSourceStore.saveAll(customSources)
                    selectCustomSource(updated)
                    null
                } else {
                    val source = CustomMapSource(
                        id = "custom-" + System.currentTimeMillis(),
                        name = name.trim().ifBlank {
                            CustomMapSourceValidator.defaultName(parsed.template)
                        },
                        template = parsed.template,
                        coordSystem = coordSystem,
                    )
                    customSources = customSources + source
                    customSourceStore.saveAll(customSources)
                    selectCustomSource(source)
                    null
                }
            }
        }
    }

    fun deleteCustomSource(source: CustomMapSource) {
        customSources = customSources.filterNot { it.id == source.id }
        customSourceStore.saveAll(customSources)
        if (selectedCustomId == source.id) {
            // 删的是使用中的源：回内置图层，不留空白底图。
            selectCustomSource(null)
            reloadNonce += 1
        }
    }

    fun selectLayer(layer: MapLayer) {
        if (tileFallback.failed) {
            isMapLoaded = false
        }
        // 选内置图层即退出自定义源，两处选择不打架。
        if (selectedCustomId != null) {
            selectedCustomId = null
            customSourceStore.saveSelectedId(null)
        }
        selectedLayer = layer
        mapLayerStore.saveHome(layer)
        if (layer == MapLayer.TRAFFIC) {
            trafficTimestampMs = System.currentTimeMillis()
        }
    }

    // 原右上卫星缩略图钮仍是快捷开关：它翻转 isSatelliteModeActive
    // 时同步切到谷歌卫星/标准图（主页默认谷歌，与四选一不打架）。
    // 只响应进入页面后的翻转，初始值不覆盖用户上次选的图层
    // （如高德卫星/路况）。
    var lastSatelliteToggle by remember {
        mutableStateOf(uiState.isSatelliteModeActive)
    }
    LaunchedEffect(uiState.isSatelliteModeActive) {
        if (uiState.isSatelliteModeActive != lastSatelliteToggle) {
            lastSatelliteToggle = uiState.isSatelliteModeActive
            selectLayer(
                if (uiState.isSatelliteModeActive) {
                    MapLayer.GOOGLE_SATELLITE
                } else {
                    MapLayer.STANDARD
                },
            )
        }
    }

    // 「我的位置」（主页地图）：一次性定位只在本机显示箭头标记并
    // 居中，不上传坐标；权限拒绝 / 定位失败 / 超时一律中文提示，
    // 定位中状态最长 15 秒（见 OneShotMyLocationLocator），不无限转圈。
    val scope = rememberCoroutineScope()
    var myLocation by remember { mutableStateOf<LatLng?>(null) }
    var myAccuracy by remember { mutableStateOf(0f) }
    var myAltitude by remember { mutableStateOf<Double?>(null) }
    var locating by remember { mutableStateOf(false) }
    var myLocationStatus by remember { mutableStateOf<String?>(null) }
    var pendingCameraTarget by remember { mutableStateOf<LatLng?>(null) }
    val locator = remember(context) { OneShotMyLocationLocator(context) }
    DisposableEffect(locator) {
        onDispose { locator.cancel() }
    }

    fun fetchMyLocation() {
        if (locating) return
        locating = true
        myLocationStatus = L10n.t("正在定位…")
        locator.fetch(onProgress = { progress ->
            // 首个定位先上图,精修结果随后覆盖,不等最优才显示
            myLocation = progress.latLng
            myAccuracy = progress.accuracyMeters
            myAltitude = progress.altitudeMeters
            pendingCameraTarget = progress.latLng
        }) { result ->
            locating = false
            when (result) {
                is MyLocationResult.Success -> {
                    myLocation = result.latLng
                    myAccuracy = result.accuracyMeters
                    myAltitude = result.altitudeMeters
                    pendingCameraTarget = result.latLng
                    // 成功默认不弹提示；只有旧位置才明示年龄。
                    myLocationStatus = result.staleNote
                }

                is MyLocationResult.Failure -> {
                    myLocationStatus = result.message
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        // 进地图即预热定位(有权限才),点定位时位置已就绪
        if (hasMyLocationPermission(context)) fetchMyLocation()
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            fetchMyLocation()
        } else {
            myLocationStatus = L10n.t("你拒绝了定位权限，地图仍可自由浏览；") +
                L10n.t("想看自己的位置时再点「我的位置」允许即可。")
        }
    }

    fun requestMyLocation() {
        if (hasMyLocationPermission(context)) {
            fetchMyLocation()
        } else {
            myLocationStatus = L10n.t("需要定位权限才能显示你的位置，") +
                L10n.t("位置只在本机显示、不上传。")
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    // 主页地图搜索与标记（任务 4，只主页；位置历史模式不挂）：
    // 搜索框输入地名走在线地理编码、输入经纬度本机解析定位
    // （见 HomeMapSearch 坐标口径）；点选（「编辑」标绘）
    // / 长按地图 / 搜到结果都放同一个标记，标记卡可直接高德
    // 导航。标记只在本机显示，不上传、不保存。
    var searchQuery by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchResults by remember {
        mutableStateOf<List<HomeMapSearchResult>>(emptyList())
    }
    var searchStatus by remember { mutableStateOf<String?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var homeMarker by remember { mutableStateOf<HomeMapMarker?>(null) }
    var markerCardVisible by remember { mutableStateOf(false) }
    var markerStatus by remember { mutableStateOf<String?>(null) }

    // 奥维式工具（标绘/测量/收藏/轨迹/离线/导入导出）：状态与
    // 面板在 OviHomeMapTools，本文件只挂载与转发定位/标记/导航。
    val ovi = rememberOviToolsState()

    fun dropMarker(latLngWgs: LatLng, title: String, moveCamera: Boolean) {
        homeMarker = HomeMapMarker(title = title, latLngWgs = latLngWgs)
        markerCardVisible = true
        markerStatus = null
        if (moveCamera) {
            // 复用定位居中通道（缩放 15、避开顶部栏与底部抽屉）。
            pendingCameraTarget = latLngWgs
        }
    }

    fun submitSearch() {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            searchStatus = L10n.t("先输入地名，或直接输入经纬度（纬度,经度，如 39.90,116.40）。")
            return
        }
        layerMenuExpanded = false
        // 经纬度输入：本机解析（地图坐标 GCJ-02 转 WGS-84 存标记），
        // 不联网；不是坐标形状才按地名在线搜索。
        val coordinate = HomeMapCoordinateParser.parse(query)
        if (coordinate != null) {
            searchJob?.cancel()
            searching = false
            searchResults = emptyList()
            val latLngWgs = coordinate.fromDisplayLatLng()
            dropMarker(
                latLngWgs = latLngWgs,
                title = L10n.t("经纬度标记"),
                moveCamera = true,
            )
            // 粘贴坐标直接显示地址：反查（坐标会发给地址查询
            // 服务，状态行明示）；查不到标记照常显示。
            markerStatus = L10n.t("正在反查这个坐标的地址") +
                L10n.t("（坐标会发给地址查询服务）…")
            searchJob = scope.launch {
                val address = reverseHomeMapAddress(context, latLngWgs)
                // 期间用户已换标记/清标记则不回填，避免串位。
                if (homeMarker?.latLngWgs == latLngWgs) {
                    if (address != null) {
                        homeMarker = homeMarker?.copy(address = address)
                        markerStatus = null
                    } else {
                        markerStatus = L10n.t("没查到这个坐标的地址") +
                            L10n.t("（网络或该处无地址数据），坐标标记照常可用。")
                    }
                }
            }
            searchStatus = null
            return
        }
        searching = true
        searchStatus = null
        searchResults = emptyList()
        searchJob?.cancel()
        searchJob = scope.launch {
            when (val outcome = searchHomeMapPlace(context, query)) {
                is HomeMapSearchOutcome.Results -> {
                    searching = false
                    searchResults = outcome.results
                    searchStatus = if (outcome.results.isEmpty()) {
                        L10n.tp(L10n.t("没找到「"), (query), L10n.t("」：换个写法试试（如带上城市名），")) +
                            L10n.t("或直接输入经纬度（纬度,经度）定位。")
                    } else {
                        null
                    }
                }

                is HomeMapSearchOutcome.Failure -> {
                    searching = false
                    searchStatus = outcome.message
                }
            }
        }
    }

    // POI 周边搜索：以我的位置为中心搜分类（医院/药店等），
    // 结果复用搜索结果列表，点一条放标记并可导航。
    fun submitPoi(category: String) {
        val center = myLocation
        if (center == null) {
            searchStatus = L10n.t("还没定到我的位置：先点底栏「定位」，定到位置后再搜周边。")
            requestMyLocation()
            return
        }
        layerMenuExpanded = false
        searching = true
        searchStatus = L10n.tp(
            L10n.t("正在搜附近的"), (category),
            L10n.t("（分类和我附近范围会发给搜索服务）…"),
        )
        searchResults = emptyList()
        searchJob?.cancel()
        searchJob = scope.launch {
            when (val outcome = searchNearbyPoi(context, category, center)) {
                is HomeMapSearchOutcome.Results -> {
                    searching = false
                    searchResults = outcome.results
                    searchStatus = if (outcome.results.isEmpty()) {
                        L10n.tp(L10n.t("附近没找到「"), (category), L10n.t("」。"))
                    } else {
                        null
                    }
                }
                is HomeMapSearchOutcome.Failure -> {
                    searching = false
                    searchStatus = outcome.message
                }
            }
        }
    }

    fun navigateToDest(destWgs: LatLng, destName: String): String = when (
        navigateToLatLngInAmap(
            context = context,
            destWgs = destWgs,
            destName = destName,
            originWgs = myLocation,
        )
    ) {
        AmapNavResult.AMAP_NAVI ->
            L10n.tp(L10n.t("已打开高德地图导航到"), destName, "。")
        AmapNavResult.AMAP_ROUTE ->
            L10n.tp(L10n.t("已打开高德地图路线规划到"), destName, "。")
        AmapNavResult.AMAP_WEB ->
            L10n.tp(L10n.t("没装高德地图，已打开高德网页导航到"), destName, "。")
        AmapNavResult.SYSTEM_CHOOSER ->
            L10n.tp(L10n.t("没装高德地图，请选择地图 App 导航到"), destName, "。")
        AmapNavResult.FAILED ->
            L10n.t("打不开地图导航：请确认已装高德地图或浏览器可用，再点「高德导航」重试。")
    }

    fun navigateToMarker() {
        val marker = homeMarker ?: return
        markerStatus = navigateToDest(marker.latLngWgs, marker.title)
    }

    val myLocationForMarker = myLocation
    val myAccuracyForMarker = myAccuracy
    val homeMarkerForMap = homeMarker
    val mapState = key(reloadNonce) {
        rememberMapLibreMapState(
            mapsSDKProvider = uiState.androidMapSDKProvider,
            isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
            isSystemInDarkTheme = isDarkTheme,
            mapLayer = tileFallback.effectiveLayer,
            trafficTimestampMs = trafficTimestampMs,
            tileSource = tileFallback.source,
            initialCameraPosition = savedCamera,
            styleJsonOverride = when {
                ovi.offlineMode -> AmapMapStyle.offlineStyleJson(
                    layer = selectedLayer,
                    baseDirPath = File(context.filesDir, "ovi-offline").absolutePath,
                )
                selectedCustomSource != null ->
                    CustomMapSourceValidator.styleJson(
                        selectedCustomSource, isDarkTheme,
                    )
                else -> null
            },
            content = {
                if (historyUiState != null) {
                    MapLibreLocationHistoryMapContent(
                        uiState = historyUiState,
                        isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
                        onEvent = onHistoryEvent
                    )
                } else {
                    MapLibreMainHomeMapContent(
                        uiState = readyState,
                        onEvent = onMainEvent
                    )
                    // 本人箭头标记 + 精度圈（复用 OwnMapScreen 同款）：
                    // 点过「我的位置」才出现，历史模式不叠加。
                    if (myLocationForMarker != null) {
                        if (myAccuracyForMarker > 0f) {
                            MapLibreMapCircle(
                                markerId = "home-my-location",
                                lat = myLocationForMarker.lat,
                                lng = myLocationForMarker.lng,
                                accuracy = myAccuracyForMarker,
                                pinType = MapPinType.MEMBER,
                                isFocused = true,
                                isSatelliteMode =
                                    tileFallback.effectiveLayer.isSatellite,
                                onClick = {
                                    myLocationStatus =
                                        L10n.t("圆圈是定位精度范围，位置只在本机显示。")
                                },
                            )
                        }
                        val myLocationSource = rememberGeoJsonSource(
                            data = remember(myLocationForMarker) {
                                GeoJsonData.Features(
                                    myLocationForMarker.toDisplayLatLng().let {
                                        Point(longitude = it.lng, latitude = it.lat)
                                    },
                                )
                            },
                        )
                        MapLibreMyLocationMarker(
                            source = myLocationSource,
                            onClick = {
                                myLocationStatus =
                                    L10n.t("这是你的位置（只在本机显示，不上传）。")
                            },
                        )
                    }
                    // 搜索/点选/长按标记图钉：WGS-84 转 GCJ-02 上图，
                    // 点图钉重新打开标记卡（导航/建地点/清除）。
                    if (homeMarkerForMap != null) {
                        val pinSource = rememberGeoJsonSource(
                            data = remember(homeMarkerForMap) {
                                GeoJsonData.Features(
                                    homeMarkerForMap.latLngWgs.toDisplayLatLng().let {
                                        Point(longitude = it.lng, latitude = it.lat)
                                    },
                                )
                            },
                        )
                        HomeMapPinMarker(
                            source = pinSource,
                            onClick = { markerCardVisible = true },
                        )
                    }
                    // 奥维图层叠加：收藏星标/标绘/轨迹/草稿，
                    // 显隐开关在「更多」面板，记录中的轨迹实时上图。
                    OviMapContentLayers(
                        favorites = ovi.data.favorites,
                        sketches = ovi.data.sketches,
                        tracks = ovi.data.tracks + if (
                            ovi.recording && ovi.currentTrackPoints.size >= 2
                        ) {
                            listOf(
                                OviTrack(
                                    id = "recording",
                                    name = L10n.t("记录中"),
                                    points = ovi.currentTrackPoints.toList(),
                                    createdAtMs = ovi.trackStartedAtMs,
                                ),
                            )
                        } else {
                            emptyList()
                        },
                        draftPoints = ovi.draftPoints.toList(),
                        draftKind = ovi.draftKind(),
                        showFavorites = ovi.showFavorites,
                        showSketches = ovi.showSketches,
                        showTracks = ovi.showTracks,
                        onFavoriteClick = { favorite ->
                            dropMarker(favorite.latLng, favorite.name, moveCamera = false)
                        },
                    )
                }
            },
        )
    }

    val homeMapController = rememberMapLibreHomeMapController(
        uiState = uiState,
        mapState = mapState,
        mapContentPadding = mapContentPadding,
        isMapLoaded = isMapLoaded,
        onMapTouch = {
            onMainEvent(MapHomeScreenUiEvent.OnMapTouch)
        }
    )

    val mapController = if (historyUiState != null) {
        rememberMapLibreLocationHistoryMapController(
            uiState = historyUiState,
            mapState = mapState,
            mapContentPadding = mapContentPadding,
            isMapLoaded = isMapLoaded,
            animateFirstContent = true,
            onMapTouch = {
                onHistoryEvent(LocationHistoryUiEvent.OnMapTouch)
            }
        )
    } else {
        homeMapController
    }

    // 定位成功后居中到本机位置（可用区正中，避开底部抽屉）；
    // 地图还没加载完先等，加载好再移，不丢这次定位。
    val currentMapContentPadding by rememberUpdatedState(mapContentPadding)
    LaunchedEffect(pendingCameraTarget, isMapLoaded) {
        val target = pendingCameraTarget ?: return@LaunchedEffect
        if (!isMapLoaded) return@LaunchedEffect
        mapState.centerOnMyLocation(
            scope = scope,
            latLng = target,
            padding = currentMapContentPadding,
        )
        pendingCameraTarget = null
    }

    Box(modifier = modifier) {
        GenericMapLibreMapWrapper(
            modifier = Modifier.fillMaxSize(),
            mapData = mapController,
            onMapClick = { latLng ->
                // 奥维编辑模式（标绘/测量）先消费点选（坐标已是
                // WGS-84，见
                // GenericMapLibreMapWrapper 点击转换）；其余情况
                // 原样交给 VM（收起顶部栏/取消聚焦等不变）。
                if (historyUiState == null && ovi.handleMapClick(latLng)) {
                    // 已消费：标绘/测量加点
                } else {
                    onMainEvent(MapHomeScreenUiEvent.OnMapClick(latLng))
                }
            },
            onMapLongClick = { latLng ->
                // 主页长按直接放标记，标记卡带原长按气泡的建地点/
                // 隐私区入口，不丢原功能；位置历史模式长按行为不变。
                if (historyUiState == null) {
                    dropMarker(latLng, L10n.t("标记位置"), moveCamera = false)
                } else {
                    onMainEvent(MapHomeScreenUiEvent.OnMapLongPress(latLng))
                }
            },
            onMapLoaded = {
                isMapLoaded = true
                tileFallback.onMapLoaded()
            },
            onMapLoadTimeout = {
                if (selectedCustomSource != null) {
                    // 自定义源无探活：超时只撤加载态，不切源不报错，
                    // 瓦片到了自然显示；真不显示用户可切回内置图。
                    isMapLoaded = true
                }
                // 探活已通只是 Idle 没等到：按已加载处理，不误报
                // 「地图还没加载出来」，定位居中也不干等。
                if (tileFallback.onLoadTimeout(tileFallback.loadTimeoutMs())) {
                    isMapLoaded = true
                }
            },
            loadAttemptKey = tileFallback.effectiveLayer.name +
                tileFallback.source.name + reloadNonce + trafficTimestampMs +
                (selectedCustomId ?: ""),
            // 谷歌慢源延长 Idle 超时，加载中不误报失败；
            // 自定义源速度未知，给足 30 秒不误报。
            loadTimeoutMs = if (selectedCustomSource != null) {
                30_000L
            } else {
                tileFallback.loadTimeoutMs()
            },
            onMapAttributionExpanded = {
                onMainEvent(MapHomeScreenUiEvent.OnMapAttributionExpanded(it))
            }
        )

        when {
            historyUiState?.tappedCoordinateState != null -> {
                val tappedState = historyUiState.tappedCoordinateState!!
                MapLibreTapActionOverlay(
                    modifier = Modifier.fillMaxSize(),
                    tappedState = tappedState,
                    mapState = mapState,
                    showPrivacyZoneButton = !historyUiState.isPersonalHistory,
                    onCreatePlace = {
                        onHistoryEvent(
                            LocationHistoryUiEvent.OnOpenCreatePlaceScreen(
                                location = LatLng(lat = tappedState.lat, lng = tappedState.lng)
                            )
                        )
                    },
                    onCreatePrivacyZone = {
                        onHistoryEvent(
                            LocationHistoryUiEvent.OnOpenCreatePrivacyZoneScreen(
                                location = LatLng(lat = tappedState.lat, lng = tappedState.lng)
                            )
                        )
                    }
                )
            }

            readyState?.tappedCoordinateState != null -> {
                val tappedState = readyState.tappedCoordinateState!!
                MapLibreTapActionOverlay(
                    modifier = Modifier.fillMaxSize(),
                    tappedState = tappedState,
                    mapState = mapState,
                    showPrivacyZoneButton = !readyState.isPersonalSpace,
                    onCreatePlace = {
                        onMainEvent(
                            MapHomeScreenUiEvent.OnOpenCreatePlaceScreen(
                                location = LatLng(lat = tappedState.lat, lng = tappedState.lng)
                            )
                        )
                    },
                    onCreatePrivacyZone = {
                        onMainEvent(
                            MapHomeScreenUiEvent.OnOpenCreatePrivacyZoneScreen(
                                location = LatLng(lat = tappedState.lat, lng = tappedState.lng)
                            )
                        )
                    }
                )
            }
        }
        // 奥维式外壳：顶部半透明栏（个人/搜索/扫一扫/路线/主页）
        // + 底部栏（定位/编辑/收藏/我在这/更多）+ 比例尺/指南针/
        // 工具面板，卫星全屏不遮。原「我的位置/标记」药丸按钮已由
        // 底栏「定位」与「编辑」面板取代；搜索行收进顶部栏「搜索」
        // 展开区。位置历史模式不挂，避免打乱历史查看。
        if (historyUiState == null) {
            OviToolsOverlay(
                state = ovi,
                mapState = mapState,
                mapContentPadding = mapContentPadding,
                selectedLayer = selectedLayer,
                customSources = customSources,
                selectedCustomId = selectedCustomId,
                locating = locating,
                myLocation = myLocation,
                myAltitudeMeters = myAltitude,
                myAccuracyMeters = myAccuracy,
                marker = homeMarker,
                callbacks = OviHomeCallbacks(
                    onLocate = { requestMyLocation() },
                    onDropMarker = { title, latLng, moveCamera ->
                        dropMarker(latLng, title, moveCamera)
                    },
                    onNavigate = { dest, name ->
                        ovi.status = navigateToDest(dest, name)
                    },
                    onPersonal = {
                        onMainEvent(MapHomeScreenUiEvent.SwitchToPersonalSpace)
                        ovi.status = L10n.t("已切到个人空间。")
                    },
                    onSelectLayer = { layer -> selectLayer(layer) },
                    onShareLocation = onShareLocation,
                    onSelectCustomSource = { selectCustomSource(it) },
                    onAddCustomSource = { name, raw, coord ->
                        addCustomSource(name, raw, coord)
                    },
                    onDeleteCustomSource = { deleteCustomSource(it) },
                ),
                searchContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HomeMapSearchRow(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            searching = searching,
                            onSearch = { submitSearch() },
                            selectedLayer = selectedLayer,
                            layerMenuExpanded = layerMenuExpanded,
                            onLayerButtonClick = {
                                layerMenuExpanded = !layerMenuExpanded
                            },
                        )
                        // POI 周边快捷分类：点一个就以我的位置为中心搜。
                        androidx.compose.foundation.lazy.LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(HOME_MAP_POI_CATEGORIES) { category ->
                                Card(
                                    modifier = Modifier.clickable {
                                        submitPoi(category)
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    elevation = 2.dp,
                                ) {
                                    Text(
                                        text = L10n.tp(L10n.t("附近"), (category)),
                                        style = MaterialTheme.typography.body2,
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp, vertical = 7.dp,
                                        ),
                                    )
                                }
                            }
                        }
                        if (layerMenuExpanded) {
                            HomeMapLayerMenu(
                                selectedLayer = selectedLayer,
                                onSelectLayer = { layer ->
                                    selectLayer(layer)
                                    layerMenuExpanded = false
                                },
                                customActive = selectedCustomId != null,
                            )
                        }
                        if (searchResults.isNotEmpty()) {
                            HomeMapSearchResults(
                                results = searchResults,
                                onResultClick = { result ->
                                    searchResults = emptyList()
                                    searchStatus = null
                                    dropMarker(
                                        latLngWgs = result.latLngWgs,
                                        title = result.title,
                                        moveCamera = true,
                                    )
                                },
                            )
                        }
                        val status = searchStatus
                        if (status != null) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { searchStatus = null },
                                shape = RoundedCornerShape(16.dp),
                                elevation = 3.dp,
                            ) {
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.body2,
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp,
                                        vertical = 10.dp,
                                    ),
                                )
                            }
                        }
                    }
                },
            )

            // 定位状态提示（失败/旧位置说明）：底栏上方居中，点按关闭。
            val locateStatus = myLocationStatus
            if (locateStatus != null) {
                Card(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = 20.dp,
                            end = 20.dp,
                            bottom = mapContentPadding.calculateBottomPadding() +
                                236.dp,
                        )
                        .clickable(enabled = !locating) {
                            myLocationStatus = null
                        },
                    shape = RoundedCornerShape(14.dp),
                    elevation = 3.dp,
                ) {
                    Text(
                        text = locateStatus,
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.padding(
                            horizontal = 14.dp,
                            vertical = 10.dp,
                        ),
                    )
                }
            }
        }

        // 标记卡：标记后出现在底部（抽屉与右下按钮之上），可直接
        // 高德导航，也保留建地点/隐私区入口；收起后图钉保留，
        // 点图钉重新打开。位置历史模式不显示。
        val marker = homeMarker
        if (historyUiState == null && marker != null && markerCardVisible) {
            HomeMapMarkerCard(
                marker = marker,
                statusText = markerStatus,
                showCreatePlace = readyState != null,
                showCreatePrivacyZone = readyState != null &&
                    !readyState.isPersonalSpace,
                onNavigate = { navigateToMarker() },
                onAddFavorite = {
                    ovi.pendingFavorite = marker.latLngWgs to marker.title
                },
                onCreatePlace = {
                    onMainEvent(
                        MapHomeScreenUiEvent.OnOpenCreatePlaceScreen(
                            location = marker.latLngWgs,
                        ),
                    )
                },
                onCreatePrivacyZone = {
                    onMainEvent(
                        MapHomeScreenUiEvent.OnOpenCreatePrivacyZoneScreen(
                            location = marker.latLngWgs,
                        ),
                    )
                },
                onClear = {
                    homeMarker = null
                    markerCardVisible = false
                    markerStatus = null
                },
                onClose = { markerCardVisible = false },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = mapContentPadding.calculateBottomPadding() +
                            176.dp,
                    ),
            )
        }

        // 瓦片状态中文提示：已切备用源、已落标准图或全部失败时显示，
        // 失败时给重试（重建地图并保留相机视角）。
        val tileStatus = tileFallback.statusText
        if (tileStatus != null && !ovi.offlineMode && selectedCustomSource == null) {
            Card(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        top = mapContentPadding.calculateTopPadding() + 72.dp,
                        start = 20.dp,
                        end = 20.dp,
                    )
                    .fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                elevation = 3.dp,
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = L10n.t(tileStatus),
                        style = MaterialTheme.typography.body2,
                        fontWeight = FontWeight.Bold,
                    )
                    if (tileFallback.failed) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                savedCamera = runCatching { mapState.cameraPosition }
                                    .getOrNull()
                                isMapLoaded = false
                                tileFallback.prepareRetry()
                                reloadNonce += 1
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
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
}
