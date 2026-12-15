package app.paralino.android.interop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 阶段64 录制计时锁定：摄像头/屏幕录制时长由开始时间戳
 * 现算并逐秒增加，不再停在 00:00；时间戳未知用兜底值，
 * 时钟回拨不显示负数。
 */
class ViewerRecordingTimerTest {

    @Test fun elapsedGrowsWithNow() {
        val startedAtMs = 1_000_000L
        assertEquals(
            0L,
            elapsedSecondsSince(startedAtMs, startedAtMs, 0L),
        )
        assertEquals(
            1L,
            elapsedSecondsSince(startedAtMs, startedAtMs + 1_000L, 0L),
        )
        assertEquals(
            65L,
            elapsedSecondsSince(startedAtMs, startedAtMs + 65_400L, 0L),
        )
        assertEquals(
            "01:05",
            formatInteropDuration(
                elapsedSecondsSince(startedAtMs, startedAtMs + 65_400L, 0L),
            ),
        )
    }

    @Test fun unknownStartUsesFallback() {
        assertEquals(42L, elapsedSecondsSince(0L, 9_999_999L, 42L))
        assertEquals(0L, elapsedSecondsSince(-1L, 9_999_999L, -5L))
    }

    @Test fun clockRollbackNeverNegative() {
        assertEquals(
            0L,
            elapsedSecondsSince(2_000_000L, 1_000_000L, 42L),
        )
    }
}
