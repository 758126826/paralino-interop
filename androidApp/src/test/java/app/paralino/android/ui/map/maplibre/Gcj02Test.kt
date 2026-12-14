package app.paralino.android.ui.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Test

class Gcj02Test {
    @Test fun beijingWgsToGcj() {
        val r = Gcj02.wgs84ToGcj02(39.915, 116.404)
        assertEquals(39.916404, r.lat, 1e-5)
        assertEquals(116.410244, r.lng, 1e-5)
    }
    @Test fun shanghaiWgsToGcj() {
        val r = Gcj02.wgs84ToGcj02(31.2304, 121.4737)
        assertEquals(31.228458, r.lat, 1e-5)
        assertEquals(121.478223, r.lng, 1e-5)
    }
    @Test fun outsideChinaUnchanged() {
        val r = Gcj02.wgs84ToGcj02(51.5074, -0.1278)
        assertEquals(51.5074, r.lat, 0.0)
        assertEquals(-0.1278, r.lng, 0.0)
    }
    @Test fun roundTrip() {
        val gcj = Gcj02.wgs84ToGcj02(35.15, 114.19)
        val back = Gcj02.gcj02ToWgs84(gcj.lat, gcj.lng)
        assertEquals(35.15, back.lat, 1e-7)
        assertEquals(114.19, back.lng, 1e-7)
    }
}
