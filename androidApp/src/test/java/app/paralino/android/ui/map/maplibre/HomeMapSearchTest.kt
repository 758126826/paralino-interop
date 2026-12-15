package app.paralino.android.ui.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.paralino.core.models.location.LatLng

/**
 * 主页地图搜索口径锁定（任务 4）：经纬度输入按地图坐标
 * （国内 GCJ-02）解析，纬度,经度与经度,纬度（高德复制口径）
 * 都要认；地名（含数字）不能误判成坐标；Nominatim 结果
 * lat/lon 是 WGS-84 字符串、display_name 第一段作标题。
 */
class HomeMapSearchTest {

    @Test fun parsesLatLngComma() {
        val result = HomeMapCoordinateParser.parse("39.9042,116.4074")
        assertEquals(39.9042, result!!.lat, 1e-9)
        assertEquals(116.4074, result.lng, 1e-9)
    }

    @Test fun parsesLngLatOrderFromAmapCopy() {
        // 第一个数超出纬度范围：按经度,纬度识别。
        val result = HomeMapCoordinateParser.parse("116.4074,39.9042")
        assertEquals(39.9042, result!!.lat, 1e-9)
        assertEquals(116.4074, result.lng, 1e-9)
    }

    @Test fun parsesChineseSeparatorsAndFullWidth() {
        val result = HomeMapCoordinateParser.parse("３９．９０４２，１１６．４０７４")
        assertEquals(39.9042, result!!.lat, 1e-9)
        assertEquals(116.4074, result.lng, 1e-9)
        val spaced = HomeMapCoordinateParser.parse("39.9042 116.4074")
        assertEquals(116.4074, spaced!!.lng, 1e-9)
    }

    @Test fun parsesLabelsInEitherOrder() {
        val latFirst = HomeMapCoordinateParser.parse("纬度39.9042 经度116.4074")
        assertEquals(39.9042, latFirst!!.lat, 1e-9)
        assertEquals(116.4074, latFirst.lng, 1e-9)
        val lngFirst = HomeMapCoordinateParser.parse("经度116.4074,纬度39.9042")
        assertEquals(39.9042, lngFirst!!.lat, 1e-9)
        assertEquals(116.4074, lngFirst.lng, 1e-9)
        val english = HomeMapCoordinateParser.parse("lat 39.9042 lng 116.4074")
        assertEquals(39.9042, english!!.lat, 1e-9)
    }

    @Test fun parsesHemispheres() {
        val northEast = HomeMapCoordinateParser.parse("北纬39.9042 东经116.4074")
        assertEquals(39.9042, northEast!!.lat, 1e-9)
        assertEquals(116.4074, northEast.lng, 1e-9)
        val south = HomeMapCoordinateParser.parse("33.8688S 151.2093E")
        assertEquals(-33.8688, south!!.lat, 1e-9)
        assertEquals(151.2093, south.lng, 1e-9)
        val west = HomeMapCoordinateParser.parse("西经122.4194 北纬37.7749")
        assertEquals(37.7749, west!!.lat, 1e-9)
        assertEquals(-122.4194, west.lng, 1e-9)
    }

    @Test fun placeNamesAreNotCoordinates() {
        assertNull(HomeMapCoordinateParser.parse("北京天安门"))
        assertNull(HomeMapCoordinateParser.parse("建国路88号"))
        assertNull(HomeMapCoordinateParser.parse("北京市朝阳区建国路88号3号楼"))
        assertNull(HomeMapCoordinateParser.parse(""))
        assertNull(HomeMapCoordinateParser.parse("39.9042"))
    }

    @Test fun rejectsOutOfRangeAndZero() {
        assertNull(HomeMapCoordinateParser.parse("91.0,200.0"))
        assertNull(HomeMapCoordinateParser.parse("0,0"))
        assertNull(HomeMapCoordinateParser.parse("39.9042,181.0"))
    }

    @Test fun parsesNominatimResults() {
        val body = """
            [{"lat":"39.9087","lon":"116.3975",
              "display_name":"天安门, 东长安街, 东城区, 北京市, 中国"},
             {"lat":"bad","lon":"116.4","display_name":"坏数据"}]
        """.trimIndent()
        val results = parseNominatimResults(body)
        assertEquals(1, results.size)
        assertEquals("天安门", results[0].title)
        assertTrue(results[0].subtitle!!.contains("东城区"))
        assertEquals(39.9087, results[0].latLngWgs.lat, 1e-9)
        assertEquals(116.3975, results[0].latLngWgs.lng, 1e-9)
    }

    @Test fun copyFormatRoundTripsThroughParser() {
        val text = HomeMapCoordinateParser.formatForCopy(
            LatLng(lat = 39.9042, lng = 116.4074),
        )
        assertEquals("39.904200,116.407400", text)
        val parsed = HomeMapCoordinateParser.parse(text)
        assertEquals(39.9042, parsed!!.lat, 1e-9)
        assertEquals(116.4074, parsed.lng, 1e-9)
    }

    @Test fun parsesNominatimReverseAddress() {
        val body = """{"display_name":"东长安街, 东城区, 北京市, 中国"}"""
        assertEquals(
            "东长安街，东城区，北京市，中国",
            parseNominatimReverse(body),
        )
        assertNull(parseNominatimReverse("{\"error\":\"Unable to geocode\"}"))
        assertNull(parseNominatimReverse("not json"))
    }

    @Test fun nominatimBadJsonReturnsEmpty() {
        assertTrue(parseNominatimResults("not json").isEmpty())
        assertTrue(parseNominatimResults("[]").isEmpty())
        assertTrue(parseNominatimResults("{}").isEmpty())
    }
}
