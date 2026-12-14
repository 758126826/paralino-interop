package app.paralino.android.ui.map.maplibre

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmapMapStyleTest {
    @Test fun noScale2Tiles() {
        // 2026-12-14 curl 实测：webrd style=7 scale=2 一律 404（底图空白），
        // webst scale=2 仍是 256px 不高清；高清走 wprd 与 webst 的 scl=2。
        for (layer in MapLayer.entries) {
            for (source in TileSource.entries) {
                val json = AmapMapStyle.styleJson(
                    layer = layer,
                    dark = false,
                    trafficTimestampMs = 1L,
                    source = source,
                )
                assertFalse(json.contains("scale=2"))
                assertFalse(json.contains("size=2"))
            }
        }
    }

    @Test fun hdTilesUseScl2() {
        // 标准图主源 wprd scl=2 实测 512px；卫星标注 scl=2 实测 512px。
        val standard = AmapMapStyle.styleJson(MapLayer.STANDARD, dark = false)
        assertTrue(standard.contains("wprd01.is.autonavi.com"))
        assertTrue(standard.contains("scl=2&style=7"))
        val satellite = AmapMapStyle.styleJson(MapLayer.SATELLITE, dark = false)
        assertTrue(satellite.contains("webst01.is.autonavi.com"))
        assertTrue(satellite.contains("scale=1&style=6"))
        assertTrue(satellite.contains("scl=2&style=8"))
    }

    @Test fun backupSourceUsesOtherHostFamily() {
        // 备用源与主源换域名族：标准 webrd、卫星 wprd。
        val standard = AmapMapStyle.styleJson(
            MapLayer.STANDARD,
            dark = false,
            source = TileSource.BACKUP,
        )
        assertTrue(standard.contains("webrd01.is.autonavi.com"))
        assertTrue(standard.contains("scale=1&style=7"))
        val satellite = AmapMapStyle.styleJson(
            MapLayer.SATELLITE,
            dark = false,
            source = TileSource.BACKUP,
        )
        assertTrue(satellite.contains("wprd01.is.autonavi.com"))
        assertFalse(satellite.contains("webst"))
    }

    @Test fun trafficSourceMinzoom6() {
        // 实测路况瓦片 z4、z5 为 404，z6 起 200。
        val traffic = AmapMapStyle.styleJson(
            MapLayer.TRAFFIC,
            dark = false,
            trafficTimestampMs = 1L,
        )
        assertTrue(traffic.contains("\"minzoom\":6"))
        assertTrue(traffic.contains("tm.amap.com"))
    }

    @Test fun probeTileUrlsAreDomestic() {
        for (layer in MapLayer.entries) {
            for (source in TileSource.entries) {
                val urls = AmapMapStyle.probeTileUrls(layer, source)
                assertTrue(urls.size == 2)
                assertTrue(urls.all { it.contains(".is.autonavi.com") })
                assertTrue(urls.none { it.contains("scale=2") })
            }
        }
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.SATELLITE).contains("webst02"))
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.STANDARD).contains("wprd02"))
        assertTrue(AmapMapStyle.trafficProbeTileUrl(1L).contains("z=12"))
    }
}
