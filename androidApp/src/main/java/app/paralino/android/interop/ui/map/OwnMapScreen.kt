package app.paralino.android.interop.ui.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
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
import androidx.compose.runtime.getValue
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
import app.paralino.android.ui.map.maplibre.GenericMapLibreMapWrapper
import app.paralino.android.ui.map.maplibre.MapLayer
import app.paralino.android.ui.map.maplibre.MapLayerStore
import app.paralino.android.ui.map.maplibre.MapLibreMapCircle
import app.paralino.android.ui.map.maplibre.MapLibreMapUiControlledData
import app.paralino.android.ui.map.maplibre.MapLibreMyLocationMarker
import app.paralino.android.ui.map.maplibre.rememberMapLibreMapState
import app.paralino.android.ui.map.maplibre.toMapLatLng
import app.paralino.core.models.location.LatLng
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.ui.theme.AppColors
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position

/**
 * 自有位置共享地图页（第二十四阶段）：真实高德瓦片地图
 * （复用 [GenericMapLibreMapWrapper] + AmapMapStyle，默认中国
 * 全境视角、中文标注、GCJ-02 展示坐标）。
 *
 * - 游客与登录用户都可进：游客只浏览，不要求账号、不上传位置。
 * - 「我的位置」按钮：无定位权限先请求权限（拒绝给中文提示，
 *   地图仍可浏览）；有权限取本机位置、打个人标记并移动相机。
 *   位置只在本机显示，本页不上传任何坐标。
 * - 家人位置标记待位置共享数据层（/location/ 密文）接通后
 *   在此叠加；本页不伪造他人位置。
 *
 * 每个按钮都有反馈：返回、我的位置（权限/定位中/失败提示）。
 */
@Composable
fun OwnMapScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    isGuest: Boolean = false,
) {
    val context = LocalContext.current
    var myLocation by remember { mutableStateOf<LatLng?>(null) }
    var myAccuracy by remember { mutableStateOf(0f) }
    var statusText by remember {
        mutableStateOf(
            if (isGuest) {
                "游客模式：可自由浏览地图，不上传你的位置。点「我的位置」只在本机显示。"
            } else {
                "地图默认显示中国范围。点「我的位置」查看本机位置；" +
                    "互相确认的家人位置接通后会显示在这里。"
            },
        )
    }
    var locating by remember { mutableStateOf(false) }
    // 图层三选一（标准/卫星/路况）：恢复上次选择（没选过默认卫星），
    // 点选立即生效并持久化；切到路况时刷新时间戳绕过瓦片缓存拿最新路况，
    // 已在路况时再点一次「路况」同样刷新。
    val mapLayerStore = remember(context) { MapLayerStore(context) }
    var mapLayer by remember { mutableStateOf(mapLayerStore.load()) }
    var trafficTimestampMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var mapLoaded by remember { mutableStateOf(false) }

    fun selectMapLayer(layer: MapLayer) {
        mapLayer = layer
        mapLayerStore.save(layer)
        if (layer == MapLayer.TRAFFIC) {
            trafficTimestampMs = System.currentTimeMillis()
        }
        statusText = when (layer) {
            MapLayer.STANDARD -> "已切换到标准图。"
            MapLayer.SATELLITE -> "已切换到卫星图。"
            MapLayer.TRAFFIC -> "已切换到路况图：绿畅通、黄缓行、红拥堵、深红严重拥堵；" +
                "再点一次「路况」可刷新。"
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
    DisposableEffect(context) {
        onDispose {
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
            statusText = "还没有定位权限，点「我的位置」允许后才能显示本机位置；" +
                "不允许也可以继续浏览地图。"
            return
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager
        if (manager == null) {
            statusText = "这台手机暂时取不到定位服务，地图仍可浏览。"
            return
        }
        locating = true
        statusText = "正在定位…"
        val lastKnown = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
        if (lastKnown != null) {
            locating = false
            myLocation = LatLng(lastKnown.latitude, lastKnown.longitude)
            myAccuracy = if (lastKnown.hasAccuracy()) lastKnown.accuracy else 0f
            pendingCameraTarget = myLocation
            statusText = "" // 定位成功不弹提示，只有失败才提示
            return
        }
        locationListener.onResult = { location ->
            runCatching { manager.removeUpdates(locationListener) }
            locating = false
            if (location != null) {
                myLocation = LatLng(location.latitude, location.longitude)
                myAccuracy = if (location.hasAccuracy()) location.accuracy else 0f
                pendingCameraTarget = myLocation
                statusText = "" // 定位成功不弹提示，只有失败才提示
            } else {
                statusText = "暂时定不到位：请确认手机定位开关已打开，到窗边再试。" +
                    "地图仍可浏览。"
            }
        }
        val provider = when {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ->
                LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ->
                LocationManager.NETWORK_PROVIDER
            else -> null
        }
        if (provider == null) {
            locating = false
            statusText = "手机定位开关没打开，打开后再点「我的位置」。地图仍可浏览。"
            return
        }
        runCatching {
            manager.requestLocationUpdates(provider, 0L, 0f, locationListener)
        }.onFailure {
            locating = false
            statusText = "定位启动失败，请稍后再试。地图仍可浏览。"
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) {
            fetchMyLocation()
        } else {
            statusText = "你拒绝了定位权限，地图仍可自由浏览；" +
                "想看自己的位置时再点「我的位置」允许即可。"
        }
    }

    val darkTheme = isSystemInDarkTheme()
    val locationForMarker = myLocation
    val accuracyForMarker = myAccuracy
    val mapState = rememberMapLibreMapState(
        mapsSDKProvider = null,
        isSatelliteMode = mapLayer == MapLayer.SATELLITE,
        isSystemInDarkTheme = darkTheme,
        mapLayer = mapLayer,
        trafficTimestampMs = trafficTimestampMs,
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
                        isSatelliteMode = mapLayer == MapLayer.SATELLITE,
                        onClick = {
                            statusText = "圆圈是定位精度范围，位置只在本机显示。"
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
                        statusText = "这是你的位置（只在本机显示，不上传）。"
                    },
                )
            }
        },
    )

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
                    "拖动、缩放可自由浏览地图。"
                } else {
                    "拖动、缩放可自由浏览地图；点「我的位置」显示本机位置。"
                }
            },
            onMapLongClick = {
                statusText = "长按位置暂不保存；家人位置需互相确认后才显示。"
            },
            onMapLoaded = { mapLoaded = true },
            onMapAttributionExpanded = {},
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
                    TextButton(onClick = onBack) { Text("← 返回", fontSize = 15.sp) }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "位置共享",
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Text(
                            text = (if (isGuest) "游客浏览 · 高德地图" else "高德地图 · 中国默认视角") +
                                " · ${mapLayer.label}图",
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                // 图层切换按钮组：标准 / 卫星 / 路况，选中高亮，点选即时生效并记住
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
                if (statusText.isNotBlank()) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.height(12.dp))
                }
                Button(
                    onClick = {
                        if (hasLocationPermission()) {
                            fetchMyLocation()
                        } else {
                            statusText = "需要定位权限才能显示你的位置，" +
                                "位置只在本机显示、不上传。"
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
                        if (locating) "定位中…" else "我的位置",
                        fontSize = 15.sp,
                    )
                }
            }
        }

        if (!mapLoaded) {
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
                    Text("地图加载中…", style = MaterialTheme.typography.body2)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "高德地图",
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                    )
                }
            }
        }
    }
}
