package app.paralino.android.ui.map.maplibre

import app.paralino.core.models.location.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 奥维式工具纯计算与 GPX/KML 互通口径锁定。 */
class OviMapDataTest {

    @Test fun distanceAndPathLength() {
        val a = LatLng(39.9042, 116.4074)
        val b = LatLng(39.9142, 116.4074) // 正北约 1.11km
        val distance = OviGeo.distanceMeters(a, b)
        assertTrue(distance in 1080.0..1140.0)
        assertEquals(distance, OviGeo.pathLengthMeters(listOf(a, b)), 0.001)
        assertEquals(0.0, OviGeo.pathLengthMeters(listOf(a)), 0.001)
    }

    @Test fun polygonAreaSquareKilometer() {
        // 赤道附近 0.009 度见方 ≈ 1km x 1km。
        val square = listOf(
            LatLng(0.0, 0.0), LatLng(0.0, 0.009),
            LatLng(0.009, 0.009), LatLng(0.009, 0.0),
        )
        val area = OviGeo.polygonAreaSqMeters(square)
        assertTrue("area=$area", area in 950_000.0..1_050_000.0)
        assertEquals(0.0, OviGeo.polygonAreaSqMeters(square.take(2)), 0.001)
    }

    @Test fun scaleBarPicksNiceDistance() {
        // 每 dp 2 米、最大宽 110dp -> 最大 220 米，挑 200 米。
        val scale = OviGeo.scaleBar(metersPerDp = 2.0, english = false)
        assertNotNull(scale)
        assertEquals(200.0, scale!!.distanceMeters, 0.001)
        assertEquals(100f, scale.widthDp, 0.01f)
        assertEquals("200米", scale.label)
        val km = OviGeo.scaleBar(metersPerDp = 50.0, english = true)
        assertEquals("5 km", km!!.label)
        assertNull(OviGeo.scaleBar(metersPerDp = 0.0, english = false))
    }

    @Test fun tileMathAndOfflineList() {
        val (x, y) = OviGeo.tileXY(39.9042, 116.4074, 12)
        assertTrue(x in 0 until 4096 && y in 0 until 4096)
        val tiles = OviGeo.offlineTiles(LatLng(39.9042, 116.4074), 10, 12, 2)
        assertEquals(3 * 25, tiles.size)
        assertTrue(tiles.all { (z, tx, ty) -> tx in 0 until (1 shl z) && ty in 0 until (1 shl z) })
    }

    @Test fun gpxRoundTrip() {
        val data = OviMapData(
            favorites = listOf(
                OviFavorite("f1", "家 & 田", LatLng(39.9, 116.4), "备注", 1L),
            ),
            sketches = listOf(
                OviSketch(
                    "s1", "地块", OviSketchKind.POLYGON,
                    listOf(
                        LatLng(39.9, 116.4), LatLng(39.91, 116.4),
                        LatLng(39.91, 116.41),
                    ),
                    1L,
                ),
            ),
            tracks = listOf(
                OviTrack(
                    "t1", "晨跑",
                    listOf(
                        OviTrackPoint(LatLng(39.9, 116.4), 50.0, 1_700_000_000_000L),
                        OviTrackPoint(LatLng(39.901, 116.401), 52.0, 1_700_000_060_000L),
                    ),
                    1L,
                ),
            ),
        )
        val gpx = OviExchange.exportGpx(data)
        assertTrue(gpx.contains("家 &amp; 田"))
        val parsed = OviExchange.importAny(gpx)
        assertEquals(1, parsed.favorites.size)
        assertEquals("家 & 田", parsed.favorites[0].name)
        assertEquals(39.9, parsed.favorites[0].latLng.lat, 1e-9)
        // 轨迹 + 面（闭合线）共 2 条 trk。
        assertEquals(2, parsed.tracks.size)
        val run = parsed.tracks.first { it.name == "晨跑" }
        assertEquals(50.0, run.points[0].altitudeMeters!!, 0.001)
        assertEquals(1_700_000_000_000L, run.points[0].timeMs)
    }

    @Test fun kmlRoundTrip() {
        val data = OviMapData(
            favorites = listOf(OviFavorite("f1", "学校", LatLng(39.9, 116.4), "", 1L)),
            sketches = listOf(
                OviSketch(
                    "s1", "地块", OviSketchKind.POLYGON,
                    listOf(
                        LatLng(39.9, 116.4), LatLng(39.91, 116.4),
                        LatLng(39.91, 116.41),
                    ),
                    1L,
                ),
                OviSketch(
                    "s2", "水渠", OviSketchKind.LINE,
                    listOf(LatLng(39.9, 116.4), LatLng(39.92, 116.42)),
                    1L,
                ),
            ),
        )
        val parsed = OviExchange.importAny(OviExchange.exportKml(data))
        assertEquals(1, parsed.favorites.size)
        assertEquals(1, parsed.sketches.size)
        assertEquals(OviSketchKind.POLYGON, parsed.sketches[0].kind)
        assertEquals(3, parsed.sketches[0].points.size)
        assertEquals(1, parsed.tracks.size)
    }

    @Test fun importRejectsGarbage() {
        val parsed = OviExchange.importAny("not a map file")
        assertTrue(parsed.favorites.isEmpty() && parsed.tracks.isEmpty())
    }

    @Test fun scannedCoordinateParsing() {
        assertNotNull(parseScannedCoordinate("39.9042,116.4074"))
        assertNotNull(parseScannedCoordinate("geo:39.9042,116.4074?q=place"))
        assertNotNull(
            parseScannedCoordinate("https://uri.amap.com/marker?position=116.4074,39.9042"),
        )
        assertNull(parseScannedCoordinate("hello world"))
    }

    @Test fun offlineTileFilesAndStyle() {
        val satellite = AmapMapStyle.offlineTileFiles(MapLayer.SATELLITE, 15, 27000, 12400)
        assertEquals(2, satellite.size)
        assertEquals("satellite/15/27000/12400.jpg", satellite[0].second)
        val style = AmapMapStyle.offlineStyleJson(MapLayer.SATELLITE, "/data/ovi-offline")
        assertTrue(style.contains("file:///data/ovi-offline/satellite/{z}/{x}/{y}.jpg"))
    }
}
