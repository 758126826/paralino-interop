package app.paralino.android.ui.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmapMapStyleTest {
    @Test fun satelliteDefaultIsAmapNotGoogle() {
        // 2026-12-15 真机灰空白后：默认卫星必须是高德 webst 影像
        // 加 scl=2 标注，谷歌镜像不再作默认。
        val satellite = AmapMapStyle.styleJson(MapLayer.SATELLITE, dark = false)
        assertTrue(satellite.contains("webst02.is.autonavi.com"))
        assertTrue(satellite.contains("webst04.is.autonavi.com"))
        assertTrue(satellite.contains("scale=1&style=6"))
        assertTrue(satellite.contains("scl=2&style=8"))
        assertTrue(satellite.contains("\"tileSize\":256"))
        assertFalse(satellite.contains("bosim"))
    }

    @Test fun googleIsOptionalLayerAndSatelliteBackup() {
        // 谷歌只在用户点选谷歌层（主源）或高德卫星失败切备用时出现；
        // 镜像单主机、tileSize=512 等价 x/2、y/2、z-1 大字体模板。
        val googleLayer = AmapMapStyle.styleJson(
            MapLayer.GOOGLE_SATELLITE,
            dark = false,
        )
        assertTrue(googleLayer.contains("ggmap01.bosim.top:8880"))
        assertTrue(googleLayer.contains("lyrs=s,h@900000000"))
        assertTrue(googleLayer.contains("hl=zh-CN&gl=CN"))
        assertTrue(googleLayer.contains("s=Galileo&scale=2"))
        assertTrue(googleLayer.contains("\"tileSize\":512"))
        assertFalse(googleLayer.contains("autonavi"))

        val satelliteBackup = AmapMapStyle.styleJson(
            MapLayer.SATELLITE,
            dark = false,
            source = TileSource.BACKUP,
        )
        assertTrue(satelliteBackup.contains("bosim"))

        val googleBackup = AmapMapStyle.styleJson(
            MapLayer.GOOGLE_SATELLITE,
            dark = false,
            source = TileSource.BACKUP,
        )
        assertTrue(googleBackup.contains("webst02.is.autonavi.com"))
        assertFalse(googleBackup.contains("bosim"))
    }

    @Test fun standardPrimaryIsAmapLargeFont() {
        // 高德大字体：wprd http、scl=1&ltype=7（scl=2 时 ltype
        // 被忽略，大字体必须 scl=1，2026-12-15 实测）。
        val standard = AmapMapStyle.styleJson(MapLayer.STANDARD, dark = false)
        assertTrue(standard.contains("http://wprd02.is.autonavi.com"))
        assertTrue(standard.contains("http://wprd04.is.autonavi.com"))
        assertTrue(standard.contains("style=7&x={x}&y={y}&z={z}&scl=1&ltype=7"))
        assertTrue(standard.contains("\"tileSize\":256"))

        val backup = AmapMapStyle.styleJson(
            MapLayer.STANDARD,
            dark = false,
            source = TileSource.BACKUP,
        )
        assertTrue(backup.contains("https://webrd02.is.autonavi.com"))
        assertTrue(backup.contains("https://webrd04.is.autonavi.com"))
        assertTrue(backup.contains("scale=1&style=7"))
        assertFalse(backup.contains("ltype"))
    }

    @Test fun templatesOnlyUseProbedHosts() {
        // 模板子域必须与探活覆盖一致：只用 02/04，01/03 不进模板
        // （MapLibre 每瓦片只选一个域名、失败不换域名，死子域
        // 瓦片永远灰着；webst01 实测曾间歇性超时）。
        for (layer in MapLayer.entries) {
            for (source in TileSource.entries) {
                val json = AmapMapStyle.styleJson(
                    layer = layer,
                    dark = false,
                    trafficTimestampMs = 1L,
                    source = source,
                )
                assertFalse(json.contains("webst01"))
                assertFalse(json.contains("webst03"))
                assertFalse(json.contains("wprd01"))
                assertFalse(json.contains("wprd03"))
                assertFalse(json.contains("webrd01"))
                assertFalse(json.contains("webrd03"))
            }
        }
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
        // 路况：标准大字体底图加 tm.amap.com 透明层，minzoom=6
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

    @Test fun probeTileUrlsCoverTemplateHosts() {
        // 默认卫星探高德 02/04 两个子域；谷歌层探镜像单主机；
        // 标准探 wprd02/04。探活要求全部通过才算源可用。
        val satellite = AmapMapStyle.probeTileUrls(
            MapLayer.SATELLITE,
            TileSource.PRIMARY,
        )
        assertEquals(2, satellite.size)
        assertTrue(satellite.any { it.contains("webst02") })
        assertTrue(satellite.any { it.contains("webst04") })
        assertTrue(satellite.all { it.contains("style=6") })

        val google = AmapMapStyle.probeTileUrls(
            MapLayer.GOOGLE_SATELLITE,
            TileSource.PRIMARY,
        )
        assertEquals(1, google.size)
        assertTrue(google.single().contains("ggmap01.bosim.top:8880"))
        assertTrue(google.single().contains("x=6&y=3&z=3"))

        val satelliteBackup = AmapMapStyle.probeTileUrls(
            MapLayer.SATELLITE,
            TileSource.BACKUP,
        )
        assertEquals(google, satelliteBackup)

        val standard = AmapMapStyle.probeTileUrls(
            MapLayer.STANDARD,
            TileSource.PRIMARY,
        )
        assertEquals(2, standard.size)
        assertTrue(standard.all { it.contains("wprd") && it.contains("ltype=7") })
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.SATELLITE).contains("webst02"))
        assertTrue(AmapMapStyle.probeTileUrl(MapLayer.STANDARD).contains("wprd02"))
        assertTrue(AmapMapStyle.trafficProbeTileUrl(1L).contains("z=12"))
    }

    @Test fun googleProbeTimeoutIsRelaxed() {
        // 谷歌镜像单瓦片实测可达数秒，探活放宽到 12 秒防误判；
        // 高德源保持 6 秒，死源尽快切备用。
        assertEquals(
            12_000L,
            AmapMapStyle.probeTimeoutMs(
                MapLayer.GOOGLE_SATELLITE,
                TileSource.PRIMARY,
            ),
        )
        assertEquals(
            12_000L,
            AmapMapStyle.probeTimeoutMs(MapLayer.SATELLITE, TileSource.BACKUP),
        )
        assertEquals(
            6_000L,
            AmapMapStyle.probeTimeoutMs(MapLayer.SATELLITE, TileSource.PRIMARY),
        )
        assertEquals(
            6_000L,
            AmapMapStyle.probeTimeoutMs(MapLayer.STANDARD, TileSource.PRIMARY),
        )
    }

    @Test fun googleLoadTimeoutExceedsProbeTimeout() {
        // 谷歌慢源：Idle 上限 25 秒必须大于探活 12 秒，加载中
        // 不提前超时误报失败；高德源保持 10 秒尽快切备用。
        assertEquals(
            25_000L,
            AmapMapStyle.loadTimeoutMs(
                MapLayer.GOOGLE_SATELLITE,
                TileSource.PRIMARY,
            ),
        )
        assertEquals(
            25_000L,
            AmapMapStyle.loadTimeoutMs(MapLayer.SATELLITE, TileSource.BACKUP),
        )
        assertEquals(
            10_000L,
            AmapMapStyle.loadTimeoutMs(MapLayer.SATELLITE, TileSource.PRIMARY),
        )
        assertEquals(
            10_000L,
            AmapMapStyle.loadTimeoutMs(MapLayer.STANDARD, TileSource.BACKUP),
        )
    }

    @Test fun defaultLayerIsAmapSatellite() {
        assertEquals(MapLayer.SATELLITE, MapLayer.fromStorage(null))
        assertEquals(MapLayer.SATELLITE, MapLayer.fromStorage("unknown"))
        assertEquals(
            MapLayer.GOOGLE_SATELLITE,
            MapLayer.fromStorage("google_satellite"),
        )
        assertTrue(MapLayer.SATELLITE.isSatellite)
        assertTrue(MapLayer.GOOGLE_SATELLITE.isSatellite)
        assertFalse(MapLayer.STANDARD.isSatellite)
    }
}
