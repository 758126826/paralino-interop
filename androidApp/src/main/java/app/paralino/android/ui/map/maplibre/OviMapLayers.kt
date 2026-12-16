package app.paralino.android.ui.map.maplibre

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.paralino.core.models.location.LatLng
import app.paralino.core.ui.theme.AppColors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Position
import org.maplibre.spatialk.geojson.toJson

/**
 * 奥维式工具在地图上的渲染层：收藏星标、标绘点/线/面、轨迹线、
 * 正在标绘/测量的草稿线面。坐标入参 WGS-84，上图统一转 GCJ-02。
 * 图层叠加开关（收藏/标绘/轨迹显隐）由调用方传 show* 控制，
 * 本文件只画、不管状态。白玉嫩粉点缀：线面用嫩红/深玫红，
 * 卫星图上加白描边衬底保证看得清。
 */

fun oviSketchColor(colorHex: String): Color =
    runCatching {
        Color(android.graphics.Color.parseColor(colorHex))
    }.getOrDefault(AppColors.roseStrong)

private fun LatLng.pos(): Position =
    toMapLatLng().let { Position(longitude = it.lng, latitude = it.lat) }

@Composable
fun OviMapContentLayers(
    favorites: List<OviFavorite>,
    sketches: List<OviSketch>,
    tracks: List<OviTrack>,
    draftPoints: List<LatLng>,
    draftKind: OviSketchKind?,
    showFavorites: Boolean,
    showSketches: Boolean,
    showTracks: Boolean,
    onFavoriteClick: (OviFavorite) -> Unit,
) {
    if (showTracks) {
        tracks.forEach { track ->
            if (track.points.size >= 2) {
                val source = rememberGeoJsonSource(
                    data = remember(track) {
                        GeoJsonData.Features(
                            LineString(track.points.map { it.latLng.pos() }),
                        )
                    },
                )
                // 白衬底 + 嫩红芯：卫星图上轨迹不糊进地物。
                LineLayer(
                    id = "ovi-track-halo-${track.id}",
                    source = source,
                    color = const(Color.White.copy(alpha = 0.85f)),
                    width = const(7.dp),
                    cap = const(LineCap.Round),
                    join = const(LineJoin.Round),
                    sortKey = const(12f),
                )
                LineLayer(
                    id = "ovi-track-${track.id}",
                    source = source,
                    color = const(AppColors.roseStrong),
                    width = const(4.dp),
                    cap = const(LineCap.Round),
                    join = const(LineJoin.Round),
                    sortKey = const(13f),
                )
            }
        }
    }

    if (showSketches) {
        sketches.forEach { sketch ->
            when (sketch.kind) {
                OviSketchKind.POINT -> sketch.points.firstOrNull()?.let { point ->
                    val source = rememberGeoJsonSource(
                        data = remember(sketch) { GeoJsonData.Features(Point(point.pos())) },
                    )
                    SymbolLayer(
                        id = "ovi-sketch-point-${sketch.id}",
                        source = source,
                        iconImage = image(
                            rememberComposeImageBitmap(
                                "ovi-sketch-dot-${sketch.colorHex}",
                            ) { OviDotContent(oviSketchColor(sketch.colorHex)) },
                        ),
                        iconAllowOverlap = const(true),
                        iconIgnorePlacement = const(true),
                        sortKey = const(18f),
                        iconAnchor = const(SymbolAnchor.Center),
                    )
                }
                OviSketchKind.LINE -> if (sketch.points.size >= 2) {
                    val source = rememberGeoJsonSource(
                        data = remember(sketch) {
                            GeoJsonData.Features(
                                LineString(sketch.points.map { it.pos() }),
                            )
                        },
                    )
                    LineLayer(
                        id = "ovi-sketch-line-halo-${sketch.id}",
                        source = source,
                        color = const(Color.White.copy(alpha = 0.85f)),
                        width = const(6.dp),
                        cap = const(LineCap.Round),
                        join = const(LineJoin.Round),
                        sortKey = const(14f),
                    )
                    LineLayer(
                        id = "ovi-sketch-line-${sketch.id}",
                        source = source,
                        color = const(oviSketchColor(sketch.colorHex)),
                        width = const(3.5.dp),
                        cap = const(LineCap.Round),
                        join = const(LineJoin.Round),
                        sortKey = const(15f),
                    )
                }
                OviSketchKind.POLYGON -> if (sketch.points.size >= 3) {
                    val ring: List<Position> = sketch.points.map { it.pos() } +
                        listOf(sketch.points.first().pos())
                    val source = rememberGeoJsonSource(
                        data = remember(sketch) {
                            GeoJsonData.Features(Polygon(coordinates = listOf(ring)))
                        },
                    )
                    FillLayer(
                        id = "ovi-sketch-poly-fill-${sketch.id}",
                        source = source,
                        color = const(oviSketchColor(sketch.colorHex).copy(alpha = 0.28f)),
                        outlineColor = const(Color.Transparent),
                        sortKey = const(11f),
                    )
                    LineLayer(
                        id = "ovi-sketch-poly-line-${sketch.id}",
                        source = source,
                        color = const(oviSketchColor(sketch.colorHex)),
                        width = const(3.dp),
                        cap = const(LineCap.Round),
                        join = const(LineJoin.Round),
                        sortKey = const(15f),
                    )
                }
            }
        }
    }

    // 草稿（标绘/测距/测面积进行中）：虚线感靠白衬底+嫩粉芯区分已保存。
    if (draftPoints.isNotEmpty()) {
        if (draftKind == OviSketchKind.POLYGON && draftPoints.size >= 3) {
            val ring: List<Position> =
                draftPoints.map { it.pos() } + listOf(draftPoints.first().pos())
            val source = rememberGeoJsonSource(
                data = remember(draftPoints) {
                    GeoJsonData.Features(Polygon(coordinates = listOf(ring)))
                },
            )
            FillLayer(
                id = "ovi-draft-fill",
                source = source,
                color = const(AppColors.rose.copy(alpha = 0.22f)),
                outlineColor = const(Color.Transparent),
                sortKey = const(16f),
            )
        }
        if (draftPoints.size >= 2) {
            val linePoints = if (draftKind == OviSketchKind.POLYGON &&
                draftPoints.size >= 3
            ) {
                draftPoints + draftPoints.first()
            } else {
                draftPoints
            }
            val source = rememberGeoJsonSource(
                data = remember(linePoints) {
                    GeoJsonData.Features(LineString(linePoints.map { it.pos() }))
                },
            )
            LineLayer(
                id = "ovi-draft-line-halo",
                source = source,
                color = const(Color.White.copy(alpha = 0.9f)),
                width = const(6.dp),
                cap = const(LineCap.Round),
                join = const(LineJoin.Round),
                sortKey = const(16f),
            )
            LineLayer(
                id = "ovi-draft-line",
                source = source,
                color = const(AppColors.roseStrong),
                width = const(3.5.dp),
                cap = const(LineCap.Round),
                join = const(LineJoin.Round),
                sortKey = const(17f),
            )
        }
        val vertexSource = rememberGeoJsonSource(
            data = remember(draftPoints) {
                GeoJsonData.JsonString(
                    FeatureCollection(
                        draftPoints.mapIndexed { index, point ->
                            Feature(
                                id = JsonPrimitive("draft-$index"),
                                geometry = Point(point.pos()),
                                properties = JsonObject(emptyMap()),
                            )
                        },
                    ).toJson(),
                )
            },
        )
        SymbolLayer(
            id = "ovi-draft-vertices",
            source = vertexSource,
            iconImage = image(
                rememberComposeImageBitmap("ovi-draft-dot") { OviDotContent() },
            ),
            iconAllowOverlap = const(true),
            iconIgnorePlacement = const(true),
            sortKey = const(19f),
            iconAnchor = const(SymbolAnchor.Center),
        )
    }

    if (showFavorites) {
        favorites.forEach { favorite ->
            val source = rememberGeoJsonSource(
                data = remember(favorite) {
                    GeoJsonData.Features(Point(favorite.latLng.pos()))
                },
            )
            SymbolLayer(
                id = "ovi-favorite-${favorite.id}",
                source = source,
                iconImage = image(
                    rememberComposeImageBitmap("ovi-favorite-star") { OviStarContent() },
                ),
                iconAllowOverlap = const(true),
                textAllowOverlap = const(true),
                iconIgnorePlacement = const(true),
                textIgnorePlacement = const(true),
                sortKey = const(20f),
                iconAnchor = const(SymbolAnchor.Center),
                onClick = {
                    onFavoriteClick(favorite)
                    ClickResult.Consume
                },
            )
        }
    }
}

@Composable
private fun OviDotContent(dotColor: Color = AppColors.roseStrong) {
    Canvas(modifier = Modifier.size(22.dp)) {
        drawCircle(color = Color.White, radius = size.minDimension * 0.42f)
        drawCircle(color = dotColor, radius = size.minDimension * 0.30f)
        drawCircle(color = Color.White, radius = size.minDimension * 0.12f)
    }
}

@Composable
private fun OviStarContent() {
    Canvas(modifier = Modifier.size(36.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outer = size.minDimension * 0.44f
        val inner = outer * 0.45f
        val star = Path()
        for (i in 0 until 10) {
            val radius = if (i % 2 == 0) outer else inner
            val angle = -Math.PI / 2 + i * Math.PI / 5
            val x = cx + (radius * kotlin.math.cos(angle)).toFloat()
            val y = cy + (radius * kotlin.math.sin(angle)).toFloat()
            if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
        }
        star.close()
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = size.minDimension * 0.48f,
            center = Offset(cx, cy),
        )
        drawPath(path = star, color = AppColors.accentDark)
        drawPath(
            path = star,
            color = AppColors.accent,
            style = Stroke(width = size.minDimension * 0.05f),
        )
    }
}
