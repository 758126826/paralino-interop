package app.paralino.android.interop.ui.borrowed

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import app.paralino.android.ui.map.maplibre.fromMapLatLng
import app.paralino.core.models.location.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.spatialk.geojson.Position

class FenceScreenOffsetTest {

    // 北京附近 GCJ-02 展示坐标作相机中心。
    private val camera = CameraPosition(
        center = Position(latitude = 39.916, longitude = 116.416),
        zoom = 15.0,
        bearing = 0.0,
        pitch = 0.0,
    )

    @Test fun centerTouchIsCameraCenter() {
        val point = screenOffsetToWgs84(
            offset = Offset(540f, 1200f),
            mapSize = IntSize(1080, 2400),
            density = 2.75f,
            camera = camera,
        )
        assertNotNull(point)
        val expected = LatLng(39.916, 116.416).fromMapLatLng()
        assertEquals(expected.lat, point!!.lat, 1e-9)
        assertEquals(expected.lng, point.lng, 1e-9)
    }

    @Test fun sameDpOffsetSamePointAtAnyDensity() {
        // 2026-12-15 真机手画围栏偏移根因：触摸是物理像素，
        // 反算漏除密度。同一 dp 位移在不同密度下必须得到同一
        // 坐标；旧公式在密度 2.75 时离中心距离放大 2.75 倍。
        val atDensity1 = screenOffsetToWgs84(
            offset = Offset(200f + 100f, 400f - 50f),
            mapSize = IntSize(400, 800),
            density = 1f,
            camera = camera,
        )
        val atDensity275 = screenOffsetToWgs84(
            offset = Offset(550f + 275f, 1100f - 137.5f),
            mapSize = IntSize(1100, 2200),
            density = 2.75f,
            camera = camera,
        )
        assertNotNull(atDensity1)
        assertNotNull(atDensity275)
        assertEquals(atDensity1!!.lat, atDensity275!!.lat, 1e-9)
        assertEquals(atDensity1.lng, atDensity275.lng, 1e-9)
        // 右上位移：纬度变大、经度变大（相对 WGS-84 中心）。
        val center = LatLng(39.916, 116.416).fromMapLatLng()
        assertEquals(true, atDensity1.lat > center.lat)
        assertEquals(true, atDensity1.lng > center.lng)
    }

    @Test fun bearing90ScreenUpIsEast() {
        // 相机朝东（bearing=90）：屏幕上方是东，点在中心正上方
        // 应得到经度变大、纬度约不变。
        val eastCamera = CameraPosition(
            center = camera.center,
            zoom = 15.0,
            bearing = 90.0,
            pitch = 0.0,
        )
        val point = screenOffsetToWgs84(
            offset = Offset(200f, 300f),
            mapSize = IntSize(400, 800),
            density = 1f,
            camera = eastCamera,
        )
        assertNotNull(point)
        val center = LatLng(39.916, 116.416).fromMapLatLng()
        assertEquals(true, point!!.lng > center.lng)
        assertEquals(center.lat, point.lat, 1e-4)
    }
}
