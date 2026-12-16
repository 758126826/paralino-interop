package app.paralino.android.ui.map.maplibre

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import app.paralino.android.ui.map.GenericMapLoadingStatePlaceholder
import app.paralino.core.models.location.LatLng
import app.paralino.core.models.settings.MapsSDKProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.compose.camera.CameraMoveReason
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.map.LocalMapState
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.AttributionDefaults
import org.maplibre.compose.overlay.AttributionDefaults.contentDescription
import org.maplibre.compose.overlay.AttributionLinks
import org.maplibre.compose.overlay.DisappearingCompassButton
import org.maplibre.compose.overlay.MaplibreLogo
import org.maplibre.compose.overlay.attributions
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.MaplibreComposable
import org.maplibre.spatialk.geojson.Position

@Composable
fun rememberMapLibreMapState(
    mapsSDKProvider: MapsSDKProvider?,
    isSatelliteMode: Boolean,
    isSystemInDarkTheme: Boolean,
    // 图层（标准/高德卫星/谷歌可选/路况）入口：非空时以它为准，isSatelliteMode 只作
    // 标记样式参考；为空走旧布尔口径（主页/选点页）。图层变化即换样式
    // JSON，MapLibre 立即重载底图，相机与标记不动。
    mapLayer: MapLayer? = null,
    // 路况防缓存时间戳：切到路况时传新值拿最新路况，见 AmapMapStyle。
    trafficTimestampMs: Long = 0L,
    // 瓦片源：探活失败时页面切到备用源（换域名族），见 MapTileProbe。
    tileSource: TileSource = TileSource.PRIMARY,
    // 重试重建地图时传入上次相机，避免视角跳回中国全境；为空用中国默认视角。
    initialCameraPosition: CameraPosition? = null,
    // 样式覆盖（奥维离线模式 file:// 本机瓦片）：非空时以它为准，
    // 图层/瓦片源参数只作标记样式参考；为空走在线模板不变。
    styleJsonOverride: String? = null,
    content: @Composable @MaplibreComposable () -> Unit,
): MapState {
    val mapProvider = remember(mapsSDKProvider) {
        (mapsSDKProvider as? MapsSDKProvider.MAPLIBRE)
            ?: MapsSDKProvider.MAPLIBRE.MAPLIBRE_FREE()
    }

    // 国内直连：默认高德卫星，谷歌镜像只作可选层/备用（中文标注、
    // GCJ-02），图源与备用切换见 AmapMapStyle/MapTileProbe。
    // mapProvider 仅保留设置兼容，样式统一走 AmapMapStyle。
    // 样式对象必须 remember：每次重组新建 BaseStyle 可能被当成换样式，
    // 反复重载底图、瓦片永远加载不完、Idle 不触发（真机空白主因之一）。
    val mapStyle = remember(
        mapLayer,
        isSatelliteMode,
        isSystemInDarkTheme,
        trafficTimestampMs,
        tileSource,
        styleJsonOverride,
    ) {
        BaseStyle.Json(
            styleJsonOverride ?: if (mapLayer != null) {
                AmapMapStyle.styleJson(
                    layer = mapLayer,
                    dark = isSystemInDarkTheme,
                    trafficTimestampMs = trafficTimestampMs,
                    source = tileSource,
                )
            } else {
                AmapMapStyle.styleJson(satellite = isSatelliteMode, dark = isSystemInDarkTheme)
            },
        )
    }

    return rememberMapState(
        baseStyle = mapStyle,
        initialCameraPosition = initialCameraPosition ?: CameraPosition(
            center = Position(
                latitude = Gcj02.CHINA_CENTER.lat,
                longitude = Gcj02.CHINA_CENTER.lng,
            ),
            zoom = Gcj02.CHINA_ZOOM,
            bearing = 0.0,
            pitch = 0.0,
        ),
        content = content,
    )
}

@Composable
fun GenericMapLibreMapWrapper(
    modifier: Modifier = Modifier,
    mapData: MapLibreMapUiControlledData,
    onMapClick: (LatLng) -> Unit,
    onMapLongClick: (LatLng) -> Unit,
    onMapLoaded: () -> Unit,
    onMapAttributionExpanded: (Boolean) -> Unit,
    // 超时未等到 Idle（瓦片慢/失败）时回调，页面据此切备用源或
    // 显示中文重试；遮罩同时撤掉，已加载的部分地图照常可见可拖。
    onMapLoadTimeout: () -> Unit = {},
    // 本轮加载标识（图层+瓦片源+重试次数）：变化即重新武装 Idle
    // 超时。此前超时只武装一次，切到备用源后备用源再挂死也不会
    // 继续切标准图/报失败，地图一直灰空白（2026-12-15 真机）。
    loadAttemptKey: Any? = null,
    // 等 Idle 上限：谷歌等慢源由页面按 AmapMapStyle.loadTimeoutMs
    // 传更长值，加载中不提前回调超时误报失败；默认 10 秒。
    loadTimeoutMs: Long = MAP_LOAD_TIMEOUT_MS,
    placeholder: @Composable BoxScope.() -> Unit = {
        GenericMapLoadingStatePlaceholder(modifier = Modifier.fillMaxSize())
    },
) {
    var mapOverlayShown by rememberSaveable { mutableStateOf(true) }

    val currentOnMapClick by rememberUpdatedState(onMapClick)
    val currentOnMapLongClick by rememberUpdatedState(onMapLongClick)
    val currentOnMapLoaded by rememberUpdatedState(onMapLoaded)
    val currentOnMapLoadTimeout by rememberUpdatedState(onMapLoadTimeout)

    val interactions = remember {
        MapInteractions {
            callbacks {
                click {
                    onEvent { event ->
                        event.position?.let { currentOnMapClick(it.toLatLng()) }
                        ClickResult.Pass
                    }
                }
                longClick {
                    onEvent { event ->
                        event.position?.let { currentOnMapLongClick(it.toLatLng()) }
                        ClickResult.Pass
                    }
                }
            }
        }
    }

    // Style load state does not wait when tiles are loaded, so we block until first idle event
    // this is when map is drawn. But never block forever: if tiles are slow or
    // failing, Idle may not fire and the opaque placeholder would cover the
    // (partially) loaded map indefinitely — the real-device blank-map bug.
    // After the timeout, drop the overlay, report the timeout so the page can
    // offer a retry, and still report loaded if Idle arrives later.
    LaunchedEffect(mapData.mapState, loadAttemptKey, loadTimeoutMs) {
        val loaded = withTimeoutOrNull(loadTimeoutMs) {
            mapData.mapState.events.first { it is MapEvent.Idle }
            true
        }
        mapOverlayShown = false
        if (loaded == true) {
            currentOnMapLoaded()
        } else {
            currentOnMapLoadTimeout()
            mapData.mapState.events.first { it is MapEvent.Idle }
            currentOnMapLoaded()
        }
    }

    MaplibreMap(
        modifier = modifier.fillMaxSize(),
        state = mapData.mapState,
        interactions = interactions,
        overlay = {
            MapLibreMapOverlayContent(
                overlayPadding = PaddingValues(
                    top = mapData.contentPadding.calculateTopPadding(),
                    bottom = mapData.contentPadding.calculateBottomPadding().minus(6.dp)
                        .coerceAtLeast(0.dp),
                    start = mapData.contentPadding.calculateStartPadding(LayoutDirection.Ltr),
                    end = mapData.contentPadding.calculateEndPadding(LayoutDirection.Ltr),
                ),
                isCompact = mapData.isCompactAttribution,
                onMapAttributionExpanded = onMapAttributionExpanded
            )
        }
    )

    AnimatedVisibility(
        visible = mapOverlayShown,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        // 只撤遮罩，不冒充已加载：此前点遮罩就回调 onMapLoaded，
                        // 相机与探活都误以为瓦片已到，空白图被当成正常地图。
                        mapOverlayShown = false
                    }
                ),
            contentAlignment = Alignment.Center,
        ) {
            placeholder()
        }
    }
}

@Composable
private fun MapLibreMapOverlayContent(
    overlayPadding: PaddingValues,
    isCompact: Boolean,
    onMapAttributionExpanded: (Boolean) -> Unit
) {
    val mapState = checkNotNull(LocalMapState.current)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(overlayPadding)
    ) {
        DisappearingCompassButton(
            modifier = Modifier.align(Alignment.TopStart),
        )

        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = if (isCompact) 0.dp else 8.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            var expanded by remember { mutableStateOf(false) }
            LaunchedEffect(mapState.isCameraMoving, mapState.cameraMoveReason) {
                if (mapState.isCameraMoving && mapState.cameraMoveReason == CameraMoveReason.Gesture) {
                    expanded = false
                    onMapAttributionExpanded(false)
                }
            }

            MapLibreAttributionButton(
                mapState = mapState,
                expanded = expanded,
                isCompact = isCompact,
                onClick = {
                    onMapAttributionExpanded(!expanded)
                    expanded = !expanded
                }
            )

            MaplibreLogo(
                modifier = Modifier.height(height = if (isCompact) 18.dp else 22.dp),
            )
        }
    }
}

@Composable
private fun MapLibreAttributionButton(
    mapState: MapState,
    expanded: Boolean,
    isCompact: Boolean,
    onClick: () -> Unit
) {
    val attributions by remember(mapState) { derivedStateOf { mapState.style.attributions() } }

    val attributionStyle = if (expanded) {
        AttributionDefaults.expandedStyle()
    } else {
        AttributionDefaults.collapsedStyle()
    }
    val containerColor by animateColorAsState(attributionStyle.containerColor)
    val contentColor by animateColorAsState(attributionStyle.contentColor)

    Row(
        modifier = Modifier
            .background(containerColor, attributionStyle.shape)
            .clip(attributionStyle.shape)
            // Without this, a drag across the attribution pans the map underneath it.
            .pointerInput(Unit) {}
            .semantics { isTraversalGroup = true },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = expanded,
            enter = AttributionDefaults.expand(Alignment.CenterEnd),
            exit = AttributionDefaults.collapse(Alignment.CenterEnd),
        ) {
            AttributionLinks(
                attributions = attributions,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                textStyle = attributionStyle.textStyle.copy(color = contentColor),
            )
        }

        Box(
            Modifier
                .size(if (isCompact) 26.dp else 32.dp)
                .clip(RoundedCornerShape(percent = 50))
                .clickable(onClick = onClick, role = Role.Button),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = AttributionDefaults.icon(),
                contentDescription = contentDescription(),
                modifier = Modifier.size(if (isCompact) 18.dp else 22.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colors.onSurface.copy(alpha = 0.55f)),
            )
        }
    }
}

// Since 0.16, map clicks report the tapped world copy (new world copy is created when panning map),
// so longitude can fall outside of ±180 after panning across the antimeridian
private fun Position.toLatLng(): LatLng {
    val wrappedLongitude = if (longitude in -180.0..180.0) {
        longitude
    } else {
        (longitude + 180.0).mod(360.0) - 180.0
    }
    return LatLng(lat = latitude, lng = wrappedLongitude).fromMapLatLng()
}

@Stable
class MapLibreMapUiControlledData(
    val mapState: MapState,
    val contentPadding: PaddingValues,
    val isCompactAttribution: Boolean
)
/** 等首个 Idle 的默认上限；慢源页面传更长值，见 loadTimeoutMs 参数。 */
private const val MAP_LOAD_TIMEOUT_MS = 10_000L
