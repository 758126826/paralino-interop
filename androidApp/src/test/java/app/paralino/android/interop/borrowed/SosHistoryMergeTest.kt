package app.paralino.android.interop.borrowed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 已处理 SOS 历史归档与家人动态裁剪纯口径：
 * 弹窗消除后历史可重看、多群副本合并一条、裁剪不吞 SOS。
 */
class SosHistoryMergeTest {

    private fun sos(
        id: String,
        sosId: String? = id,
        groupId: String? = "g1",
        groupName: String? = "家人群",
        createdAtMs: Long = 1_000L,
        lat: Double? = 30.0,
    ) = BorrowedEvent(
        id = id,
        kind = BorrowedEventKind.SOS,
        lat = lat,
        lng = lat?.plus(90.0),
        batteryPercent = 55,
        createdAtMs = createdAtMs,
        senderDeviceId = "dev-other",
        senderDisplayName = "妈妈",
        groupId = groupId,
        groupName = groupName,
        sosId = sosId,
    )

    @Test
    fun copiesAcrossGroupsMergeIntoOneRecord() {
        val merged = SosHistoryMerge.merge(
            existing = emptyList(),
            incoming = listOf(
                SosHistoryRecord(
                    event = sos("e1", groupId = "g1", groupName = "家人群"),
                    handledAtMs = 2_000L,
                    groupNames = listOf("家人群"),
                    copyEventIds = listOf("e1"),
                ),
                SosHistoryRecord(
                    event = sos(
                        "e1", groupId = "g2", groupName = "亲戚群",
                        lat = null,
                    ),
                    handledAtMs = 3_000L,
                    groupNames = listOf("亲戚群"),
                    copyEventIds = listOf("e1"),
                ),
            ),
        )
        assertEquals(1, merged.size)
        assertEquals(setOf("家人群", "亲戚群"), merged[0].groupNames.toSet())
        // 处理时间取最早一次，重复处理不刷新。
        assertEquals(2_000L, merged[0].handledAtMs)
        // 本体取信息更全的一份（有位置）。
        assertEquals(30.0, merged[0].event.lat!!, 0.0)
    }

    @Test
    fun legacyBackfillKeepsUnknownHandledTimeUntilRealDismiss() {
        val legacy = SosHistoryRecord(
            event = sos("e-old"),
            handledAtMs = 0L,
            copyEventIds = listOf("e-old"),
        )
        val merged = SosHistoryMerge.merge(
            existing = listOf(legacy),
            incoming = listOf(
                SosHistoryRecord(
                    event = sos("e-old"),
                    handledAtMs = 5_000L,
                    copyEventIds = listOf("e-old"),
                ),
            ),
        )
        assertEquals(1, merged.size)
        assertEquals(5_000L, merged[0].handledAtMs)
    }

    @Test
    fun distinctSosStaySeparateNewestFirst() {
        val merged = SosHistoryMerge.merge(
            existing = listOf(
                SosHistoryRecord(sos("e1", createdAtMs = 1_000L), 2_000L),
            ),
            incoming = listOf(
                SosHistoryRecord(sos("e2", createdAtMs = 9_000L), 9_500L),
            ),
        )
        assertEquals(listOf("e2", "e1"), merged.map { it.event.id })
    }

    @Test
    fun trimKeepsSosWhenOtherEventsOverflow() {
        val others = (1..250).map { i ->
            BorrowedEvent(
                id = "arr-$i",
                kind = BorrowedEventKind.ARRIVED,
                createdAtMs = 10_000L - i,
                senderDeviceId = "dev-other",
            )
        }
        val kept = ReceivedEventTrim.trim(others + sos("e-sos"))
        assertTrue(kept.any { it.id == "e-sos" })
        assertEquals(
            ReceivedEventTrim.MAX_OTHER_EVENTS,
            kept.count { it.kind != BorrowedEventKind.SOS },
        )
    }

    @Test
    fun trimCapsSosSeparately() {
        val many = (1..400).map { i ->
            sos("e-$i", createdAtMs = 100_000L - i)
        }
        val kept = ReceivedEventTrim.trim(many)
        assertEquals(ReceivedEventTrim.MAX_SOS_EVENTS, kept.size)
        // 新→旧保留最新的一批。
        assertEquals("e-1", kept.first().id)
    }
}
