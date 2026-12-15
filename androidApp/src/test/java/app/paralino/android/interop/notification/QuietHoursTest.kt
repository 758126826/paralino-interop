package app.paralino.android.interop.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 F 勿扰时段纯逻辑锁定：跨午夜、同日、关闭、
 * 起止相同不生效。发出点豁免（SOS 与互通首次请求）
 * 在 QuietHoursPrefs.shouldNotify，真机清单覆盖。
 */
class QuietHoursTest {

    @Test fun overnightWindowContainsNightOnly() {
        val quiet = QuietHours(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60)
        assertTrue(quiet.contains(22 * 60))
        assertTrue(quiet.contains(23 * 60 + 59))
        assertTrue(quiet.contains(0))
        assertTrue(quiet.contains(6 * 60 + 59))
        assertFalse(quiet.contains(7 * 60))
        assertFalse(quiet.contains(12 * 60))
        assertFalse(quiet.contains(21 * 60 + 59))
    }

    @Test fun sameDayWindow() {
        val quiet = QuietHours(enabled = true, startMinute = 13 * 60, endMinute = 14 * 60)
        assertTrue(quiet.contains(13 * 60 + 30))
        assertFalse(quiet.contains(14 * 60))
        assertFalse(quiet.contains(12 * 60 + 59))
    }

    @Test fun disabledOrEqualBoundsNeverQuiet() {
        assertFalse(
            QuietHours(enabled = false, startMinute = 22 * 60, endMinute = 7 * 60)
                .contains(23 * 60),
        )
        assertFalse(
            QuietHours(enabled = true, startMinute = 22 * 60, endMinute = 22 * 60)
                .contains(22 * 60),
        )
    }

    @Test fun formatMinuteOfDay() {
        assertEquals("22:00", QuietHours.format(22 * 60))
        assertEquals("07:30", QuietHours.format(7 * 60 + 30))
        assertEquals("00:00", QuietHours.format(24 * 60))
    }
}
