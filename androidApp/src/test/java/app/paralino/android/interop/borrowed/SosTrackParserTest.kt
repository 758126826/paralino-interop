package app.paralino.android.interop.borrowed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SOS 轨迹容错解析锁定（第三十五阶段）：relay 契约未定版前，
 * 常见响应形态与字段别名都要认；游标绝不拿时间戳冒充 seq。
 */
class SosTrackParserTest {

    @Test fun standardPointsWithNextAfter() {
        val page = SosTrackParser.parse(
            """
            {"points":[
              {"seq":2,"lat":39.91,"lng":116.40,"capturedAtMs":1760000010000,
               "accuracyMeters":12.5,"batteryPercent":63},
              {"seq":1,"lat":39.90,"lng":116.39,"capturedAtMs":1760000000000}
            ],"nextAfter":2,"status":"active","hasMore":false}
            """.trimIndent(),
        )!!
        assertEquals(2, page.points.size)
        // 按时间排序，最新点在最后。
        assertEquals(2L, page.points.last().seq)
        assertEquals(63, page.latestBatteryPercent)
        assertEquals(2L, page.nextAfter)
        assertFalse(page.ended)
    }

    @Test fun wrapperAndAliasesAndSecondsAndBatteryLevel() {
        val page = SosTrackParser.parse(
            """
            {"data":{"track":[
              {"latitude":31.23,"longitude":121.47,"ts":1760000000,
               "accuracy":20,"batteryLevel":0.42,"speed":1.5}
            ],"state":"ended"}}
            """.trimIndent(),
        )!!
        assertEquals(1, page.points.size)
        assertEquals(1760000000000L, page.points.first().capturedAtMs)
        assertEquals(42, page.points.first().batteryPercent)
        assertTrue(page.ended)
        // 没 seq 也没 nextAfter：游标保持 null，调用方不推进 after。
        assertNull(page.nextAfter)
    }

    @Test fun bareArrayAndIsoTimeAndInvalidPointsFiltered() {
        val page = SosTrackParser.parse(
            """
            [
              {"lat":0,"lng":0,"capturedAt":"2025-10-09T00:00:00Z"},
              {"lat":22.54,"lon":114.05,"capturedAt":"2025-10-09T00:00:10Z"},
              {"lat":999,"lng":114.05,"capturedAtMs":1760000000000}
            ]
            """.trimIndent(),
        )!!
        assertEquals(1, page.points.size)
        assertEquals(22.54, page.points.first().lat, 0.0001)
    }

    @Test fun statusOnlyEmptyPageAndGarbage() {
        val page = SosTrackParser.parse("""{"status":"cancelled"}""")!!
        assertTrue(page.points.isEmpty())
        assertTrue(page.ended)
        assertNull(SosTrackParser.parse("not json"))
        assertNull(SosTrackParser.parse("""{"hello":1}"""))
    }

    @Test fun mergeDedupesBySeqAndSorts() {
        val a = SosTrackPoint(seq = 1, lat = 39.90, lng = 116.39, capturedAtMs = 1000)
        val b = SosTrackPoint(seq = 2, lat = 39.91, lng = 116.40, capturedAtMs = 2000)
        val merged = SosTrackParser.mergePoints(listOf(b), listOf(a, b))
        assertEquals(listOf(1L, 2L), merged.map { it.seq })
    }
}
