package app.paralino.android.ui.map.maplibre

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmapMapStyleTest {
    @Test fun noScale2Tiles() {
        // 2026-12-14 curl 实测：webrd style=7 scale=2 一律 404（底图空白），
        // webst scale=2 仍是 256px 不高清；三图层统一 scale=1。
        for (layer in MapLayer.entries) {
            val json = AmapMapStyle.styleJson(layer = layer, dark = false, trafficTimestampMs = 1L)
            assertFalse(json.contains("scale=2"))
            assertTrue(json.contains("scale=1"))
            assertTrue(json.contains("\"minzoom\":0"))
        }
    }

    @Test fun probeTileUrlsAreDomestic() {
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.SATELLITE).contains("webst02.is.autonavi.com"))
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.STANDARD).contains("webrd02.is.autonavi.com"))
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.TRAFFIC).contains("webrd02.is.autonavi.com"))
    }
}
