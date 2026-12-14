package app.paralino.android.ui.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmapMapStyleTest {
    @Test fun satellitePrimaryIsGoogleMirror512() {
        // Young 指定谷歌卫星混合大字体：镜像单主机、tileSize=512 使
        // MapLibre 按显示缩放减 1 请求，等价用户模板 x/2、y/2、z-1；
        // 影像与标注已混合，不叠高德标注层。
        val satellite = AmapMapStyle.styleJson(MapLayer.SATELLITE, dark = false)
        assertTrue(satellite.contains("ggmap01.bosim.top:8880"))
        assertTrue(satellite.contains("lyrs=s,h@900000000"))
        assertTrue(satellite.contains("hl=zh-CN&gl=CN"))
        assertTrue(satellite.contains("s=Galileo&scale=2"))
        assertTrue(satellite.contains("\"tileSize\":512"))
        assertFalse(satellite.contains("autonavi"))
    }

    @Test fun standardPrimaryIsAmapLargeFont() {
        // Young 指定高德大字体：wprd http、scl=1&ltype=7（scl=2 时
        // ltype 被忽略，大字体必须 scl=1，2026-12-15 实测）。
        val standard = AmapMapStyle.styleJson(MapLayer.STANDARD, dark = false)
        assertTrue(standard.contains("http://wprd01.is.autonavi.com"))
        assertTrue(standard.contains("http://wprd04.is.autonavi.com"))
        assertTrue(standard.contains("style=7&x={x}&y={y}&z={z}&scl=1&ltype=7"))
        assertTrue(standard.contains("\"tileSize\":256"))
    }

    @Test fun backupSourceIsAmapSatelliteAndWebrd() {
        // 备用源：卫星高德 webst 影像加 scl=2 标注，标准 webrd。
        val satellite = AmapMapStyle.styleJson(
            MapLayer.SATELLITE,
            dark = false,
            source = TileSource.BACKUP,
        )
        assertTrue(satellite.contains("webst01.is.autonavi.com"))
        assertTrue(satellite.contains("scale=1&style=6"))
        assertTrue(satellite.contains("scl=2&style=8"))
        assertFalse(satellite.contains("bosim"))
        val standard = AmapMapStyle.styleJson(
            MapLayer.STANDARD,
            dark = false,
            source = TileSource.BACKUP,
        )
        assertTrue(standard.contains("webrd01.is.autonavi.com"))
        assertTrue(standard.contains("scale=1&style=7"))
        assertFalse(standard.contains("ltype"))
    }

    @Test fun noBrokenAmapParams() {
        // 2026-12-14 实测：高德 webrd style=7 scale=2、size=2 一律 404；
        // 谷歌模板的 scale=2 是其 512 大字体参数，不在此列，只查高德串。
        for (layer in MapLayer.entries) {
            for (source in TileSource.entries) {
                val json = AmapMapStyle.styleJson(
                    layer = layer,
                    dark = false,
                    trafficTimestampMs = 1L,
                    source = source,
                )
                assertFalse(json.contains("size=2"))
                assertFalse(json.contains("autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2"))
            }
        }
    }

    @Test fun trafficKeepsAmapOverlayOnStandardBase() {
        // 路况保留现有：标准大字体底图加 tm.amap.com 透明层，minzoom=6
        // （实测 z4、z5 路况瓦片 404，z6 起 200）。
        val traffic = AmapMapStyle.styleJson(
            MapLayer.TRAFFIC,
            dark = false,
            trafficTimestampMs = 1L,
        )
        assertTrue(traffic.contains("ltype=7"))
        assertTrue(traffic.contains("tm.amap.com"))
        assertTrue(traffic.contains("\"minzoom\":6"))
    }

    @Test fun probeTileUrlsMatchSources() {
        // 谷歌单主机只探一张（canonical z3，等价显示 z4 的 x/2、y/2、z-1）；
        // 高德两子域并行探。
        val google = AmapMapStyle.probeTileUrls(MapLayer.SATELLITE, TileSource.PRIMARY)
        assertEquals(1, google.size)
        assertTrue(google.single().contains("ggmap01.bosim.top:8880"))
        assertTrue(google.single().contains("x=6&y=3&z=3"))
        val backupSat = AmapMapStyle.probeTileUrls(MapLayer.SATELLITE, TileSource.BACKUP)
        assertEquals(2, backupSat.size)
        assertTrue(backupSat.all { it.contains("webst") && it.contains("style=6") })
        val standard = AmapMapStyle.probeTileUrls(MapLayer.STANDARD, TileSource.PRIMARY)
        assertEquals(2, standard.size)
        assertTrue(standard.all { it.contains("wprd") && it.contains("ltype=7") })
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.SATELLITE).contains("bosim"))
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.STANDARD).contains("wprd02"))
        assertTrue(AmapMapStyle.trafficProbeTileUrl(1L).contains("z=12"))
    }

    @Test fun googleProbeTimeoutIsRelaxed() {
        // 谷歌镜像单瓦片实测可达 8.2 秒，探活放宽到 12 秒防误判切走；
        // 高德源保持 6 秒，死源尽快切备用。
        assertEquals(
            12_000L,
            AmapMapStyle.probeTimeoutMs(MapLayer.SATELLITE, TileSource.PRIMARY),
        )
        assertEquals(
            6_000L,
            AmapMapStyle.probeTimeoutMs(MapLayer.SATELLITE, TileSource.BACKUP),
        )
        assertEquals(
            6_000L,
            AmapMapStyle.probeTimeoutMs(MapLayer.STANDARD, TileSource.PRIMARY),
        )
    }
}
