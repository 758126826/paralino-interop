package app.paralino.android.interop.extras

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段46-B 锁定：后台满 6 分钟才自动关闭（6 分钟内回前台
 * 不触发），身份缓存陈旧窗口先用后刷新、超窗必须重查。
 */
class SpeedPolicyBackgroundTest {

    @Test fun backgroundAutoStopDueOnlyAfterSixMinutes() {
        assertEquals(360_000L, SpeedPolicy.BACKGROUND_AUTO_STOP_MS)
        val since = 1_000_000L
        assertFalse(SpeedPolicy.backgroundAutoStopDue(0L, since))
        assertFalse(
            SpeedPolicy.backgroundAutoStopDue(since, since + 359_999L),
        )
        assertTrue(
            SpeedPolicy.backgroundAutoStopDue(since, since + 360_000L),
        )
        assertTrue(
            SpeedPolicy.backgroundAutoStopDue(since, since + 600_000L),
        )
    }

    @Test fun staleIdentityWindowBoundaries() {
        assertFalse(SpeedPolicy.shouldUseStaleIdentity(0L))
        assertFalse(
            SpeedPolicy.shouldUseStaleIdentity(
                SpeedPolicy.IDENTITY_CACHE_TTL_MS - 1L,
            ),
        )
        assertTrue(
            SpeedPolicy.shouldUseStaleIdentity(
                SpeedPolicy.IDENTITY_CACHE_TTL_MS,
            ),
        )
        assertTrue(
            SpeedPolicy.shouldUseStaleIdentity(
                SpeedPolicy.IDENTITY_CACHE_STALE_MS - 1L,
            ),
        )
        assertFalse(
            SpeedPolicy.shouldUseStaleIdentity(
                SpeedPolicy.IDENTITY_CACHE_STALE_MS,
            ),
        )
    }
}
