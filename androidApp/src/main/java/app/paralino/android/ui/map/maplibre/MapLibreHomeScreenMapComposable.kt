package app.paralino.android.ui.map.maplibre

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.ui.map.MyLocationResult
import app.paralino.android.ui.map.OneShotMyLocationLocator
import app.paralino.android.ui.map.hasMyLocationPermission
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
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

@Composable
fun HomeScreenMapLibreMapComposable(
    modifier: Modifier = Modifier,
    uiState: MapHomeScreenState,
    readyState: MapHomeScreenState.Ready?,
    historyUiState: LocationHistoryScreenUiState?,
    mapContentPadding: PaddingValues,
    onMainEvent: (MapHomeScreenUiEvent) -> Unit,
    onHistoryEvent: (LocationHistoryUiEvent) -> Unit
) {
    var isMapLoaded by remember { mutableStateOf(false) }
    val isDarkTheme = isSystemInDarkTheme()
    val context = LocalContext.current
    // 主界面地图图层四选一（标准/卫星/谷歌/路况）：与共享位置、
    // 围栏、轨迹地图共用同一持久化选择（MapLayerStore），没选过
    // 默认高德卫星；点选立即生效并记住，切路况刷新时间戳拿最新
    // 路况（已在路况再点一次同样刷新）。
    val mapLayerStore = remember(context) { MapLayerStore(context) }
    var selectedLayer by remember { mutableStateOf(mapLayerStore.load()) }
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

    fun selectLayer(layer: MapLayer) {
        if (tileFallback.failed) {
            isMapLoaded = false
        }
        selectedLayer = layer
        mapLayerStore.save(layer)
        if (layer == MapLayer.TRAFFIC) {
            trafficTimestampMs = System.currentTimeMillis()
        }
    }

    // 原右上卫星缩略图钮仍是快捷开关：它翻转 isSatelliteModeActive
    // 时同步切到卫星/标准图，与四选一不打架。只响应进入页面后的
    // 翻转，初始值不覆盖用户上次选的图层（如谷歌/路况）。
    var lastSatelliteToggle by remember {
        mutableStateOf(uiState.isSatelliteModeActive)
    }
    LaunchedEffect(uiState.isSatelliteModeActive) {
        if (uiState.isSatelliteModeActive != lastSatelliteToggle) {
            lastSatelliteToggle = uiState.isSatelliteModeActive
            selectLayer(
                if (uiState.isSatelliteModeActive) {
                    MapLayer.SATELLITE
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
        myLocationStatus = "正在定位…"
        locator.fetch { result ->
            locating = false
            when (result) {
                is MyLocationResult.Success -> {
                    myLocation = result.latLng
                    myAccuracy = result.accuracyMeters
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

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            fetchMyLocation()
        } else {
            myLocationStatus = "你拒绝了定位权限，地图仍可自由浏览；" +
                "想看自己的位置时再点「我的位置」允许即可。"
        }
    }

    val myLocationForMarker = myLocation
    val myAccuracyForMarker = myAccuracy
    val mapState = key(reloadNonce) {
        rememberMapLibreMapState(
            mapsSDKProvider = uiState.androidMapSDKProvider,
            isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
            isSystemInDarkTheme = isDarkTheme,
            mapLayer = tileFallback.effectiveLayer,
            trafficTimestampMs = trafficTimestampMs,
            tileSource = tileFallback.source,
            initialCameraPosition = savedCamera,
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
                                        "圆圈是定位精度范围，位置只在本机显示。"
                                },
                            )
                        }
                        val myLocationSource = rememberGeoJsonSource(
                            data = remember(myLocationForMarker) {
                                GeoJsonData.Features(
                                    myLocationForMarker.toMapLatLng().let {
                                        Point(longitude = it.lng, latitude = it.lat)
                                    },
                                )
                            },
                        )
                        MapLibreMyLocationMarker(
                            source = myLocationSource,
                            onClick = {
                                myLocationStatus =
                                    "这是你的位置（只在本机显示，不上传）。"
                            },
                        )
                    }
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
            onMapClick = {
                onMainEvent(MapHomeScreenUiEvent.OnMapClick(it))
            },
            onMapLongClick = {
                onMainEvent(MapHomeScreenUiEvent.OnMapLongPress(it))
            },
            onMapLoaded = {
                isMapLoaded = true
                tileFallback.onMapLoaded()
            },
            onMapLoadTimeout = {
                // 探活已通只是 Idle 没等到：按已加载处理，不误报
                // 「地图还没加载出来」，定位居中也不干等。
                if (tileFallback.onLoadTimeout(tileFallback.loadTimeoutMs())) {
                    isMapLoaded = true
                }
            },
            loadAttemptKey = tileFallback.effectiveLayer.name +
                tileFallback.source.name + reloadNonce + trafficTimestampMs,
            // 谷歌慢源延长 Idle 超时，加载中不误报失败。
            loadTimeoutMs = tileFallback.loadTimeoutMs(),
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
        // 「我的位置」按钮 + 状态提示：右下、底部抽屉与分享行之上
        // （随抽屉高度上移），不遮顶部群组栏 / 设置 / 地图类型钮，
        // 也不压左下署名。位置历史模式隐藏，避免打乱历史查看。
        if (historyUiState == null) {
            val layoutDirection = LocalLayoutDirection.current
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = mapContentPadding.calculateEndPadding(layoutDirection) + 8.dp,
                        bottom = mapContentPadding.calculateBottomPadding() + 64.dp,
                    ),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val status = myLocationStatus
                if (status != null) {
                    Card(
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .clickable(enabled = !locating) {
                                myLocationStatus = null
                            },
                        shape = RoundedCornerShape(14.dp),
                        elevation = 4.dp,
                    ) {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.body2,
                            modifier = Modifier.padding(
                                horizontal = 12.dp,
                                vertical = 8.dp,
                            ),
                        )
                    }
                }
                HomeMyLocationButton(
                    locating = locating,
                    onClick = {
                        if (hasMyLocationPermission(context)) {
                            fetchMyLocation()
                        } else {
                            myLocationStatus = "需要定位权限才能显示你的位置，" +
                                "位置只在本机显示、不上传。"
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                ),
                            )
                        }
                    },
                )
            }
        }

        // 图层切换（标准/卫星/谷歌/路况）：顶部栏下方一排，右侧
        // 留出原卫星缩略图钮的位置不遮挡；位置历史模式隐藏，
        // 避免盖住历史查看的顶部控件。
        if (historyUiState == null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(
                        top = mapContentPadding.calculateTopPadding() + 8.dp,
                        start = 8.dp,
                        end = 56.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapLayer.entries.forEach { layer ->
                    val selected = layer == selectedLayer
                    Button(
                        onClick = { selectLayer(layer) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp),
                        shape = RoundedCornerShape(10.dp),
                        elevation = ButtonDefaults.elevation(
                            defaultElevation = 4.dp,
                            pressedElevation = 4.dp,
                        ),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = if (selected) {
                                AppColors.accentDark
                            } else {
                                MaterialTheme.colors.surface
                                    .copy(alpha = 0.92f)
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
        }

        // 瓦片状态中文提示：已切备用源、已落标准图或全部失败时显示，
        // 失败时给重试（重建地图并保留相机视角）。
        val tileStatus = tileFallback.statusText
        if (tileStatus != null) {
            Card(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        top = mapContentPadding.calculateTopPadding() + 56.dp,
                        start = 24.dp,
                        end = 24.dp,
                    )
                    .fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                elevation = 4.dp,
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = tileStatus,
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
                            Text("重试加载地图", fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 主页地图「我的位置」按钮：白玉底 + 嫩粉描边 + 深玫红字，
 * 与白玉嫩粉主题一致；定位中显示转圈并禁用（最长 15 秒，
 * 超时由定位器回中文提示，不无限转圈）。
 */
@Composable
private fun HomeMyLocationButton(
    locating: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .shadow(elevation = 6.dp, shape = RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.55f),
                shape = RoundedCornerShape(24.dp),
            )
            .clickable(enabled = !locating, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = if (locating) "正在定位" else "我的位置"
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (locating) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = AppColors.accentDark,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                painter = CoreAppIcons.TargetCircles.asPainterResource(),
                contentDescription = null,
                tint = AppColors.accentDark,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (locating) "定位中…" else "我的位置",
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
    }
}
