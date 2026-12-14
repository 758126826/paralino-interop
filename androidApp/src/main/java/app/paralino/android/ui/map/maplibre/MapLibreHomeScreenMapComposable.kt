package app.paralino.android.ui.map.maplibre

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.ui.theme.AppColors
import org.maplibre.compose.camera.CameraPosition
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
    // 瓦片探活与自动切备用源：此前主页既不探活也不接超时回调，
    // 瓦片连不上时遮罩撤掉后只剩空白、没有任何中文说明或重试。
    // 默认卫星（isSatelliteModeActive），开关切标准；探活失败先换
    // 域名族，卫星仍失败自动落标准图，全部失败显示中文重试。
    val requestedLayer = if (uiState.isSatelliteModeActive) {
        MapLayer.SATELLITE
    } else {
        MapLayer.STANDARD
    }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var savedCamera by remember { mutableStateOf<CameraPosition?>(null) }
    val tileFallback = rememberMapTileFallback(
        requestedLayer = requestedLayer,
        reloadNonce = reloadNonce,
    )
    val mapState = key(reloadNonce) {
        rememberMapLibreMapState(
            mapsSDKProvider = uiState.androidMapSDKProvider,
            isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
            isSystemInDarkTheme = isDarkTheme,
            mapLayer = tileFallback.effectiveLayer,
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
                tileFallback.onLoadTimeout()
            },
            loadAttemptKey = tileFallback.effectiveLayer.name +
                tileFallback.source.name + reloadNonce,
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
        // 瓦片状态中文提示：已切备用源、已落标准图或全部失败时显示，
        // 失败时给重试（重建地图并保留相机视角）。
        val tileStatus = tileFallback.statusText
        if (tileStatus != null) {
            Card(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 108.dp, start = 24.dp, end = 24.dp)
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
