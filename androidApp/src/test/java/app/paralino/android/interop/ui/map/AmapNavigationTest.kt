package app.paralino.android.interop.ui.map

import app.paralino.core.models.location.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 高德导航 URI 口径锁定（任务 C）：坐标入参已是 GCJ-02，
 * dev=0=已加偏；navi 是 lat/lon、网页 to= 是 lon,lat，
 * 顺序写反终点会跑偏到海上，必须测住。
 */
class AmapNavigationTest {

    // 北京 GCJ-02 示例坐标（由 WGS-84 39.915,116.404 转换而来）。
    private val dest = LatLng(lat = 39.916404, lng = 116.410244)

    @Test fun naviUriUsesGcjLatLonAndDev0() {
        val uri = AmapNavUris.naviUri(dest, "家人")
        assertTrue(uri.startsWith("androidamap://navi?"))
        assertTrue(uri.contains("lat=39.916404"))
        assertTrue(uri.contains("lon=116.410244"))
        assertTrue(uri.contains("dev=0"))
        assertTrue(uri.contains("poiname=%E5%AE%B6%E4%BA%BA"))
    }

    @Test fun routeUriWithOrigin() {
        val uri = AmapNavUris.routeUri(
            dest,
            "家人",
            LatLng(lat = 39.9, lng = 116.4),
        )
        assertTrue(uri.startsWith("androidamap://route/plan/?"))
        assertTrue(uri.contains("slat=39.9"))
        assertTrue(uri.contains("slon=116.4"))
        assertTrue(uri.contains("dlat=39.916404"))
        assertTrue(uri.contains("dlon=116.410244"))
        assertTrue(uri.contains("dev=0"))
    }

    @Test fun routeUriWithoutOriginOmitsStart() {
        val uri = AmapNavUris.routeUri(dest, "家人", null)
        assertTrue(!uri.contains("slat="))
        assertTrue(uri.contains("dlat=39.916404"))
    }

    @Test fun webUriToIsLngThenLat() {
        val uri = AmapNavUris.webUri(dest, "家人")
        assertTrue(
            uri.startsWith(
                "https://uri.amap.com/navigation?to=116.410244,39.916404,",
            ),
        )
        assertTrue(uri.contains("coordinate=gaode"))
        assertTrue(uri.contains("callnative=0"))
    }

    @Test fun geoUriCarriesDestination() {
        val uri = AmapNavUris.geoUri(dest, "家人")
        assertTrue(uri.startsWith("geo:39.916404,116.410244?q=39.916404,116.410244("))
    }

    @Test fun encodeEscapesSpaceAndReserved() {
        assertEquals("a%20b%26c%3Dd", AmapNavUris.encode("a b&c=d"))
        assertEquals("MyLove-1_2.3~", AmapNavUris.encode("MyLove-1_2.3~"))
    }
}
