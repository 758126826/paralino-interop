package app.paralino.android.interop.ui.borrowed

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Slider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.android.interop.borrowed.GeoTrack
import app.paralino.android.interop.borrowed.TrackPoint
import app.paralino.android.interop.borrowed.TrackSession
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
import kotlinx.coroutines.delay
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
 * 一段轨迹的地图查看（全屏对话框）：高德地图上画轨迹线（嫩红）、
 * 起点/终点、回放滑杆与播放（复用 borrowed 的 GeoTrack 回放取点）。
 * 坐标 WGS-84 存储，上图转 GCJ-02。删除由调用方二次确认后执行，
 * 本页只回交意图。
 */
@Composable
fun TrackMapDialog(
    session: TrackSession,
    onDismiss: () -> Unit,
    onDeleteRequest: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        TrackMapScreen(
            session = session,
            onDismiss = onDismiss,
            onDeleteRequest = onDeleteRequest,
        )
    }
}

@Composable
private fun TrackMapScreen(
    session: TrackSession,
    onDismiss: () -> Unit,
    onDeleteRequest: () -> Unit,
) {
    val context = LocalContext.current
    val points = remember(session) { GeoTrack.normalize(session.points) }
    var replayFraction by remember(session.id) { mutableStateOf(0f) }
    var replayPlaying by remember(session.id) { mutableStateOf(false) }
    var mapLoaded by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var cameraMoved by remember(session.id) { mutableStateOf(false) }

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
    val replayPoint = GeoTrack.pointAtFraction(points, replayFraction)

    val mapState = key(reloadNonce) {
        rememberMapLibreMapState(
            mapsSDKProvider = null,
            isSatelliteMode = tileFallback.effectiveLayer.isSatellite,
            isSystemInDarkTheme = darkTheme,
            mapLayer = tileFallback.effectiveLayer,
            trafficTimestampMs = trafficTimestampMs,
            tileSource = tileFallback.source,
            content = {
                TrackPolyline(points = points)
                points.firstOrNull()?.let { start ->
                    TrackDot(
                        id = "track-start",
                        point = start,
                        color = AppColors.accentDark,
                        radiusMeters = 16.0,
                    )
                }
                points.lastOrNull()?.takeIf { points.size >= 2 }?.let { end ->
                    TrackDot(
                        id = "track-end",
                        point = end,
                        color = AppColors.roseStrong,
                        radiusMeters = 16.0,
                    )
                }
                replayPoint?.let { point ->
                    TrackDot(
                        id = "track-replay",
                        point = point,
                        color = Color.White,
                        radiusMeters = 22.0,
                    )
                    TrackDot(
                        id = "track-replay-core",
                        point = point,
                        color = AppColors.accentDark,
                        radiusMeters = 12.0,
                    )
                }
            },
        )
    }

    LaunchedEffect(mapLoaded, points) {
        if (!mapLoaded || cameraMoved) return@LaunchedEffect
        val first = points.firstOrNull() ?: return@LaunchedEffect
        val display = LatLng(first.lat, first.lng).toMapLatLng()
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
        cameraMoved = true
    }

    LaunchedEffect(replayPlaying) {
        while (replayPlaying) {
            delay(120L)
            replayFraction += 0.01f
            if (replayFraction >= 1f) {
                replayFraction = 1f
                replayPlaying = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        GenericMapLibreMapWrapper(
            modifier = Modifier.fillMaxSize(),
            mapData = MapLibreMapUiControlledData(
                mapState = mapState,
                contentPadding = PaddingValues(
                    top = 140.dp,
                    bottom = 260.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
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
                    TextButton(onClick = onDismiss) {
                        Text(L10n.t("← 返回"), fontSize = 15.sp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = L10n.tp(L10n.t("轨迹 · "), (formatTrackTime(session.startedAtMs))),
                            style = MaterialTheme.typography.subtitle1
                                .copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = L10n.tp((session.sourceText()), L10n.t(" · 高德地图 · ")) +
                                L10n.tp((mapLayer.label), L10n.t("图")),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.65f),
                        )
                    }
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
                            L10n.t("检查网络后点重试；轨迹数据还在本机。"),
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

        Card(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            shape = RoundedCornerShape(16.dp),
            elevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = L10n.tp(L10n.t("里程 "), (GeoTrack.humanDistance(session.distanceMeters))) +
                        L10n.tp(L10n.t(" · 时长 "), (GeoTrack.humanDuration(session.durationMs))) +
                        L10n.tp(" · ", (points.size), L10n.t(" 个点")) +
                        if (session.isOpen) L10n.t(" · 正在记录") else "",
                    style = MaterialTheme.typography.body1
                        .copy(fontWeight = FontWeight.Bold),
                )
                Text(
                    text = L10n.tp(L10n.t("开始 "), (formatTrackTime(session.startedAtMs))) +
                        (session.endedAtMs?.let {
                            L10n.tp(L10n.t(" · 结束 "), (formatTrackTime(it)))
                        } ?: "") +
                        L10n.t(" · 深玫红点为起点，嫩红点为终点"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                )
                // 海拔剖面（点带海拔时画，无海拔明示不画假线）
                Spacer(Modifier.height(8.dp))
                ElevationProfileChart(
                    elevationSamples(
                        points.map { Triple(it.lat, it.lng, it.altitudeMeters) },
                    ),
                )
                if (points.size >= 2) {
                    Slider(
                        value = replayFraction,
                        onValueChange = {
                            replayFraction = it
                            replayPlaying = false
                        },
                        valueRange = 0f..1f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    replayPoint?.let { point ->
                        Text(
                            text = L10n.tp(L10n.t("回放位置："), (formatTrackTime(point.capturedAtMs))),
                            style = MaterialTheme.typography.body2,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (replayFraction >= 1f) replayFraction = 0f
                                replayPlaying = !replayPlaying
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(if (replayPlaying) L10n.t("暂停回放") else L10n.t("播放回放"))
                        }
                        OutlinedButton(
                            onClick = onDeleteRequest,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(
                                L10n.t("删除这段轨迹"),
                                color = MaterialTheme.colors.error,
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = L10n.t("这段轨迹点太少，还画不出轨迹线。"),
                        style = MaterialTheme.typography.body2,
                    )
                    OutlinedButton(
                        onClick = onDeleteRequest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            L10n.t("删除这段轨迹"),
                            color = MaterialTheme.colors.error,
                        )
                    }
                }
            }
        }
    }
}

/** 轨迹线：WGS-84 点转 GCJ-02 后连线，嫩红粗线。 */
@Composable
private fun TrackPolyline(points: List<TrackPoint>) {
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
        id = "track-polyline",
        source = source,
        color = const(AppColors.roseStrong),
        width = const(5.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
        sortKey = const(12f),
    )
}

@Composable
private fun TrackDot(
    id: String,
    point: TrackPoint,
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

internal fun formatTrackTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
