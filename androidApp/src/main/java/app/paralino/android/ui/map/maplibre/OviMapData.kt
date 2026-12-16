package app.paralino.android.ui.map.maplibre

import android.content.Context
import app.paralino.core.models.location.LatLng
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import org.json.JSONArray
import org.json.JSONObject

/**
 * 奥维式主页地图工具的数据层（只主页地图，本机存储、不上传）：
 * 收藏夹、标绘（点/线/面）、轨迹记录的模型与 JSON 持久化，
 * 测距/测面积的球面计算，比例尺刻度选择，GPX/KML 导入导出，
 * 离线瓦片的坐标换算。所有坐标一律 WGS-84 存储，上图时由
 * 渲染层转 GCJ-02（见 Gcj02 铁律），导出 GPX/KML 也是 WGS-84，
 * 与奥维/谷歌地球等外部软件口径一致。
 */

enum class OviSketchKind { POINT, LINE, POLYGON }

data class OviSketch(
    val id: String,
    val name: String,
    val kind: OviSketchKind,
    val points: List<LatLng>,
    val createdAtMs: Long,
    /** 标绘颜色 #RRGGBB（可改名改色，旧数据默认深玫红）。 */
    val colorHex: String = OVI_SKETCH_DEFAULT_COLOR,
)

/** 标绘可选颜色（名称走 L10n，色值存盘）。 */
val OVI_SKETCH_COLORS: List<Pair<String, String>> = listOf(
    "#C2185B" to "深玫红",
    "#E75480" to "嫩粉",
    "#2E7D32" to "翠绿",
    "#1565C0" to "湖蓝",
    "#6A1B9A" to "紫色",
    "#EF6C00" to "橙色",
    "#00838F" to "青色",
    "#212121" to "黑色",
)
const val OVI_SKETCH_DEFAULT_COLOR = "#C2185B"

data class OviFavorite(
    val id: String,
    val name: String,
    val latLng: LatLng,
    val note: String = "",
    val createdAtMs: Long,
)

data class OviTrackPoint(
    val latLng: LatLng,
    val altitudeMeters: Double? = null,
    val timeMs: Long = 0L,
    val speedMps: Float? = null,
)

data class OviTrack(
    val id: String,
    val name: String,
    val points: List<OviTrackPoint>,
    val createdAtMs: Long,
)

data class OviMapData(
    val favorites: List<OviFavorite> = emptyList(),
    val sketches: List<OviSketch> = emptyList(),
    val tracks: List<OviTrack> = emptyList(),
)

fun oviNewId(prefix: String): String =
    prefix + "-" + System.currentTimeMillis().toString(36) + "-" +
        (0..9999).random().toString(36)

/** 本机 JSON 存储：filesDir/ovi-map/data.json，损坏时回空数据不崩。 */
class OviMapStore(context: Context) {
    private val file: File = File(context.applicationContext.filesDir, "ovi-map/data.json")

    fun load(): OviMapData = runCatching {
        if (!file.exists()) return OviMapData()
        val root = JSONObject(file.readText())
        OviMapData(
            favorites = root.optJSONArray("favorites").mapObjects { o ->
                OviFavorite(
                    id = o.optString("id", oviNewId("fav")),
                    name = o.optString("name"),
                    latLng = LatLng(o.optDouble("lat"), o.optDouble("lng")),
                    note = o.optString("note"),
                    createdAtMs = o.optLong("createdAtMs"),
                )
            },
            sketches = root.optJSONArray("sketches").mapObjects { o ->
                OviSketch(
                    id = o.optString("id", oviNewId("sketch")),
                    name = o.optString("name"),
                    kind = runCatching {
                        OviSketchKind.valueOf(o.optString("kind"))
                    }.getOrDefault(OviSketchKind.POINT),
                    points = o.optJSONArray("points").mapObjects { p ->
                        LatLng(p.optDouble("lat"), p.optDouble("lng"))
                    },
                    createdAtMs = o.optLong("createdAtMs"),
                    colorHex = o.optString("colorHex")
                        .takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) }
                        ?: OVI_SKETCH_DEFAULT_COLOR,
                )
            },
            tracks = root.optJSONArray("tracks").mapObjects { o ->
                OviTrack(
                    id = o.optString("id", oviNewId("track")),
                    name = o.optString("name"),
                    points = o.optJSONArray("points").mapObjects { p ->
                        OviTrackPoint(
                            latLng = LatLng(p.optDouble("lat"), p.optDouble("lng")),
                            altitudeMeters = if (p.has("alt") && !p.isNull("alt")) {
                                p.optDouble("alt")
                            } else {
                                null
                            },
                            timeMs = p.optLong("timeMs"),
                            speedMps = if (p.has("speed") && !p.isNull("speed")) {
                                p.optDouble("speed").toFloat()
                            } else {
                                null
                            },
                        )
                    },
                    createdAtMs = o.optLong("createdAtMs"),
                )
            },
        )
    }.getOrDefault(OviMapData())

    fun save(data: OviMapData) {
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject()
            root.put("favorites", JSONArray().apply {
                data.favorites.forEach { f ->
                    put(JSONObject().apply {
                        put("id", f.id); put("name", f.name)
                        put("lat", f.latLng.lat); put("lng", f.latLng.lng)
                        put("note", f.note); put("createdAtMs", f.createdAtMs)
                    })
                }
            })
            root.put("sketches", JSONArray().apply {
                data.sketches.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id); put("name", s.name)
                        put("kind", s.kind.name); put("createdAtMs", s.createdAtMs)
                        put("colorHex", s.colorHex)
                        put("points", JSONArray().apply {
                            s.points.forEach { p ->
                                put(JSONObject().apply {
                                    put("lat", p.lat); put("lng", p.lng)
                                })
                            }
                        })
                    })
                }
            })
            root.put("tracks", JSONArray().apply {
                data.tracks.forEach { t ->
                    put(JSONObject().apply {
                        put("id", t.id); put("name", t.name)
                        put("createdAtMs", t.createdAtMs)
                        put("points", JSONArray().apply {
                            t.points.forEach { p ->
                                put(JSONObject().apply {
                                    put("lat", p.latLng.lat); put("lng", p.latLng.lng)
                                    p.altitudeMeters?.let { put("alt", it) }
                                    put("timeMs", p.timeMs)
                                    p.speedMps?.let { put("speed", it.toDouble()) }
                                })
                            }
                        })
                    })
                }
            })
            val tmp = File(file.parentFile, "data.json.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    private fun <T> JSONArray?.mapObjects(transform: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { i ->
            optJSONObject(i)?.let { runCatching { transform(it) }.getOrNull() }
        }
    }
}

/** 球面距离/面积/比例尺等纯计算，单测锁定（OviMapDataTest）。 */
object OviGeo {
    private const val EARTH_RADIUS_M = 6_371_009.0

    fun distanceMeters(a: LatLng, b: LatLng): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h).coerceIn(0.0, 1.0))
    }

    fun pathLengthMeters(points: List<LatLng>, closeRing: Boolean = false): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        for (i in 1 until points.size) total += distanceMeters(points[i - 1], points[i])
        if (closeRing && points.size >= 3) total += distanceMeters(points.last(), points.first())
        return total
    }

    /** 球面多边形面积（Chamberlain–Duquette 公式），单位平方米。 */
    fun polygonAreaSqMeters(points: List<LatLng>): Double {
        if (points.size < 3) return 0.0
        var total = 0.0
        for (i in points.indices) {
            val p1 = points[i]
            val p2 = points[(i + 1) % points.size]
            total += Math.toRadians(p2.lng - p1.lng) *
                (2.0 + sin(Math.toRadians(p1.lat)) + sin(Math.toRadians(p2.lat)))
        }
        return abs(total * EARTH_RADIUS_M * EARTH_RADIUS_M / 2.0)
    }

    fun bearingDegrees(from: LatLng, to: LatLng): Double {
        val dLng = Math.toRadians(to.lng - from.lng)
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** 距离文案：<1km 用米，>=1km 用公里；english 时用 m/km。 */
    fun formatDistance(meters: Double, english: Boolean): String = when {
        meters < 1000.0 -> if (english) {
            String.format(Locale.US, "%.0f m", meters)
        } else {
            String.format(Locale.US, "%.0f 米", meters)
        }
        else -> if (english) {
            String.format(Locale.US, "%.2f km", meters / 1000.0)
        } else {
            String.format(Locale.US, "%.2f 公里", meters / 1000.0)
        }
    }

    /** 面积文案：平方米 + 亩（农村常用，1 亩≈666.67㎡）；英文用 m²/ha。 */
    fun formatArea(sqMeters: Double, english: Boolean): String = if (english) {
        if (sqMeters < 10_000.0) {
            String.format(Locale.US, "%.0f m²", sqMeters)
        } else {
            String.format(Locale.US, "%.2f ha (%.0f m²)", sqMeters / 10_000.0, sqMeters)
        }
    } else {
        String.format(
            Locale.US,
            "%.0f 平方米（约 %.2f 亩）",
            sqMeters,
            sqMeters / 666.6667,
        )
    }

    data class ScaleBar(val distanceMeters: Double, val widthDp: Float, val label: String)

    /**
     * 比例尺：从 1/2/5×10ⁿ 里挑一个在 [maxWidthDp] 内最宽的整距，
     * 宽度按每 dp 米数换算，与奥维右下角「200米」同口径。
     */
    fun scaleBar(metersPerDp: Double, maxWidthDp: Float = 110f, english: Boolean): ScaleBar? {
        if (metersPerDp <= 0.0 || !metersPerDp.isFinite()) return null
        val maxMeters = metersPerDp * maxWidthDp
        var best = 1.0
        var power = 0.0
        while (power <= 7.0) {
            for (base in listOf(1.0, 2.0, 5.0)) {
                val candidate = base * 10.0.pow(power)
                if (candidate <= maxMeters) best = candidate
            }
            power += 1.0
        }
        val width = (best / metersPerDp).toFloat()
        if (width < 24f) return null
        val label = when {
            best >= 1000.0 -> {
                val km = best / 1000.0
                val text = if (km == floor(km)) km.toInt().toString() else km.toString()
                if (english) "$text km" else "$text 公里"
            }
            else -> if (english) "${best.toInt()} m" else "${best.toInt()}米"
        }
        return ScaleBar(best, width, label)
    }

    /** Web Mercator 瓦片坐标（离线下载用，输入展示坐标 GCJ-02）。 */
    fun tileXY(lat: Double, lng: Double, zoom: Int): Pair<Int, Int> {
        val n = 2.0.pow(zoom)
        val x = floor((lng + 180.0) / 360.0 * n).toInt()
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt()
        val max = n.toInt() - 1
        return x.coerceIn(0, max) to y.coerceIn(0, max)
    }

    /**
     * 离线区域瓦片清单：以中心瓦片为心、半径 [radiusTiles] 的方形
     * 区域，覆盖 [minZoom]..[maxZoom]。返回 (z,x,y) 列表，调用方
     * 按图层模板拼 URL 下载并计数封顶。
     */
    fun offlineTiles(
        center: LatLng,
        minZoom: Int,
        maxZoom: Int,
        radiusTiles: Int,
    ): List<Triple<Int, Int, Int>> {
        val result = mutableListOf<Triple<Int, Int, Int>>()
        for (z in minZoom..maxZoom) {
            val (cx, cy) = tileXY(center.lat, center.lng, z)
            val max = (1 shl z) - 1
            for (dx in -radiusTiles..radiusTiles) {
                for (dy in -radiusTiles..radiusTiles) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0..max && y in 0..max) result.add(Triple(z, x, y))
                }
            }
        }
        return result
    }
}

/** GPX / KML 导出与导入（WGS-84）。解析容错：坏文件返回空数据。 */
object OviExchange {

    private fun esc(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun unesc(text: String): String = text
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&").trim()

    fun exportGpx(data: OviMapData): String = buildString {
        appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        appendLine(
            "<gpx version=\"1.1\" creator=\"My Love\" " +
                "xmlns=\"http://www.topografix.com/GPX/1/1\">",
        )
        data.favorites.forEach { f ->
            appendLine(
                "  <wpt lat=\"${f.latLng.lat}\" lon=\"${f.latLng.lng}\">" +
                    "<name>${esc(f.name)}</name>" +
                    (if (f.note.isNotBlank()) "<desc>${esc(f.note)}</desc>" else "") +
                    "</wpt>",
            )
        }
        data.sketches.filter { it.kind == OviSketchKind.POINT }.forEach { s ->
            s.points.firstOrNull()?.let { p ->
                appendLine(
                    "  <wpt lat=\"${p.lat}\" lon=\"${p.lng}\">" +
                        "<name>${esc(s.name)}</name></wpt>",
                )
            }
        }
        data.tracks.forEach { t ->
            appendLine("  <trk><name>${esc(t.name)}</name><trkseg>")
            t.points.forEach { p ->
                append("    <trkpt lat=\"${p.latLng.lat}\" lon=\"${p.latLng.lng}\">")
                p.altitudeMeters?.let { append("<ele>$it</ele>") }
                if (p.timeMs > 0) {
                    append("<time>${java.time.Instant.ofEpochMilli(p.timeMs)}</time>")
                }
                appendLine("</trkpt>")
            }
            appendLine("  </trkseg></trk>")
        }
        data.sketches.filter { it.kind != OviSketchKind.POINT }.forEach { s ->
            val pts = if (s.kind == OviSketchKind.POLYGON && s.points.size >= 3) {
                s.points + s.points.first()
            } else {
                s.points
            }
            appendLine("  <trk><name>${esc(s.name)}</name><trkseg>")
            pts.forEach { p ->
                appendLine("    <trkpt lat=\"${p.lat}\" lon=\"${p.lng}\"/>")
            }
            appendLine("  </trkseg></trk>")
        }
        appendLine("</gpx>")
    }

    fun exportKml(data: OviMapData): String = buildString {
        appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        appendLine("<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>")
        appendLine("  <name>My Love</name>")
        fun coords(points: List<LatLng>): String =
            points.joinToString(" ") { "${it.lng},${it.lat},0" }
        data.favorites.forEach { f ->
            appendLine(
                "  <Placemark><name>${esc(f.name)}</name>" +
                    (if (f.note.isNotBlank()) {
                        "<description>${esc(f.note)}</description>"
                    } else {
                        ""
                    }) +
                    "<Point><coordinates>${coords(listOf(f.latLng))}</coordinates>" +
                    "</Point></Placemark>",
            )
        }
        data.sketches.forEach { s ->
            when (s.kind) {
                OviSketchKind.POINT -> s.points.firstOrNull()?.let { p ->
                    appendLine(
                        "  <Placemark><name>${esc(s.name)}</name><Point>" +
                            "<coordinates>${coords(listOf(p))}</coordinates>" +
                            "</Point></Placemark>",
                    )
                }
                OviSketchKind.LINE -> appendLine(
                    "  <Placemark><name>${esc(s.name)}</name><LineString>" +
                        "<coordinates>${coords(s.points)}</coordinates>" +
                        "</LineString></Placemark>",
                )
                OviSketchKind.POLYGON -> {
                    val ring = if (s.points.size >= 3) s.points + s.points.first() else s.points
                    appendLine(
                        "  <Placemark><name>${esc(s.name)}</name><Polygon>" +
                            "<outerBoundaryIs><LinearRing>" +
                            "<coordinates>${coords(ring)}</coordinates>" +
                            "</LinearRing></outerBoundaryIs></Polygon></Placemark>",
                    )
                }
            }
        }
        data.tracks.forEach { t ->
            val pts = t.points.joinToString(" ") {
                "${it.latLng.lng},${it.latLng.lat},${it.altitudeMeters ?: 0.0}"
            }
            appendLine(
                "  <Placemark><name>${esc(t.name)}</name><LineString>" +
                    "<coordinates>$pts</coordinates></LineString></Placemark>",
            )
        }
        appendLine("</Document></kml>")
    }

    /** 按内容嗅探 GPX/KML 并解析；都不是返回空数据。 */
    fun importAny(text: String): OviMapData = when {
        text.contains("<gpx", ignoreCase = true) -> parseGpx(text)
        text.contains("<kml", ignoreCase = true) -> parseKml(text)
        else -> OviMapData()
    }

    private val nameRegex = Regex("<name>(.*?)</name>", RegexOption.DOT_MATCHES_ALL)
    private val wptRegex = Regex(
        "<wpt[^>]*lat=\"([\\-0-9.]+)\"[^>]*lon=\"([\\-0-9.]+)\"[^>]*(/>|>(.*?)</wpt>)",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val trkRegex = Regex("<trk>(.*?)</trk>", RegexOption.DOT_MATCHES_ALL)
    private val trkptRegex = Regex(
        "<trkpt[^>]*lat=\"([\\-0-9.]+)\"[^>]*lon=\"([\\-0-9.]+)\"[^>]*(/>|>(.*?)</trkpt>)",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val eleRegex = Regex("<ele>([\\-0-9.]+)</ele>")
    private val timeRegex = Regex("<time>([^<]+)</time>")

    fun parseGpx(text: String): OviMapData {
        val now = System.currentTimeMillis()
        val favorites = wptRegex.findAll(text).mapNotNull { m ->
            val lat = m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            val lng = m.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            val inner = m.groupValues.getOrNull(4).orEmpty()
            val name = nameRegex.find(inner)?.groupValues?.get(1)?.let { unesc(it) }
                ?.ifBlank { null } ?: "导入标记"
            val note = Regex("<desc>(.*?)</desc>", RegexOption.DOT_MATCHES_ALL)
                .find(inner)?.groupValues?.get(1)?.let { unesc(it) }.orEmpty()
            OviFavorite(oviNewId("fav"), name, LatLng(lat, lng), note, now)
        }.toList()
        val tracks = trkRegex.findAll(text).mapNotNull { trk ->
            val body = trk.groupValues[1]
            val name = nameRegex.find(body)?.groupValues?.get(1)?.let { unesc(it) }
                ?.ifBlank { null } ?: "导入轨迹"
            val points = trkptRegex.findAll(body).mapNotNull { m ->
                val lat = m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                val lng = m.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
                val inner = m.groupValues.getOrNull(4).orEmpty()
                OviTrackPoint(
                    latLng = LatLng(lat, lng),
                    altitudeMeters = eleRegex.find(inner)?.groupValues?.get(1)
                        ?.toDoubleOrNull(),
                    timeMs = timeRegex.find(inner)?.groupValues?.get(1)?.let {
                        runCatching { java.time.Instant.parse(it.trim()).toEpochMilli() }
                            .getOrNull()
                    } ?: 0L,
                )
            }.toList()
            if (points.size < 2) null else OviTrack(oviNewId("track"), name, points, now)
        }.toList()
        return OviMapData(favorites = favorites, tracks = tracks)
    }

    private val placemarkRegex =
        Regex("<Placemark>(.*?)</Placemark>", RegexOption.DOT_MATCHES_ALL)
    private val coordinatesRegex =
        Regex("<coordinates>(.*?)</coordinates>", RegexOption.DOT_MATCHES_ALL)

    fun parseKml(text: String): OviMapData {
        val now = System.currentTimeMillis()
        val favorites = mutableListOf<OviFavorite>()
        val sketches = mutableListOf<OviSketch>()
        val tracks = mutableListOf<OviTrack>()
        placemarkRegex.findAll(text).forEach { pm ->
            val body = pm.groupValues[1]
            val name = nameRegex.find(body)?.groupValues?.get(1)?.let { unesc(it) }
                ?.ifBlank { null } ?: "导入标记"
            val coordText = coordinatesRegex.find(body)?.groupValues?.get(1).orEmpty()
            val points = coordText.trim().split(Regex("\\s+")).mapNotNull { tuple ->
                val parts = tuple.split(",")
                if (parts.size < 2) return@mapNotNull null
                val lng = parts[0].toDoubleOrNull() ?: return@mapNotNull null
                val lat = parts[1].toDoubleOrNull() ?: return@mapNotNull null
                LatLng(lat, lng)
            }
            if (points.isEmpty()) return@forEach
            when {
                body.contains("<Polygon>") -> {
                    val ring = if (points.size >= 2 && points.first() == points.last()) {
                        points.dropLast(1)
                    } else {
                        points
                    }
                    if (ring.size >= 3) {
                        sketches.add(
                            OviSketch(
                                oviNewId("sketch"), name, OviSketchKind.POLYGON, ring, now,
                            ),
                        )
                    }
                }
                body.contains("<LineString>") -> {
                    if (points.size >= 2) {
                        tracks.add(
                            OviTrack(
                                oviNewId("track"), name,
                                points.map { OviTrackPoint(it) }, now,
                            ),
                        )
                    }
                }
                else -> favorites.add(
                    OviFavorite(oviNewId("fav"), name, points.first(), "", now),
                )
            }
        }
        return OviMapData(favorites = favorites, sketches = sketches, tracks = tracks)
    }
}
