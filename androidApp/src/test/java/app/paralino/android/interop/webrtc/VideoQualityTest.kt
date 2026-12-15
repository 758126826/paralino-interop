package app.paralino.android.interop.webrtc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 清晰度档位口径锁定（未运行，本阶段不编译）：
 * 默认档 = 加档位前写死参数；未知 wireName 回默认；
 * 档位越高分辨率/帧率/码率上限不降。
 */
class VideoQualityTest {

    @Test fun defaultTierMatchesLegacyHardcodedParams() {
        val screen = VideoQualityTier.DEFAULT.screenSpec
        assertEquals(720, screen.width)
        assertEquals(1280, screen.height)
        assertEquals(15, screen.fps)
        assertNull(screen.maxBitrateBps)

        val camera = VideoQualityTier.DEFAULT.cameraSpec
        assertEquals(720, camera.width)
        assertEquals(1280, camera.height)
        assertEquals(24, camera.fps)
        assertNull(camera.maxBitrateBps)
    }

    @Test fun smoothCameraIsLowestFreeTier() {
        val camera = VideoQualityTier.SMOOTH.cameraSpec
        assertEquals(360, camera.width)
        assertEquals(640, camera.height)
        assertEquals(10, camera.fps)
        assertEquals(300_000, camera.maxBitrateBps)
    }

    @Test fun unknownWireNameFallsBackToDefault() {
        assertEquals(
            VideoQualityTier.DEFAULT,
            VideoQualityTier.fromWireName(null),
        )
        assertEquals(
            VideoQualityTier.DEFAULT,
            VideoQualityTier.fromWireName(""),
        )
        assertEquals(
            VideoQualityTier.DEFAULT,
            VideoQualityTier.fromWireName("8k"),
        )
        assertEquals(
            VideoQualityTier.HD,
            VideoQualityTier.fromWireName("hd"),
        )
    }

    @Test fun tiersIncreaseMonotonically() {
        val tiers = VideoQualityTier.entries
        for (group in VideoQualityGroup.entries) {
            val specs = tiers.map { it.specFor(group) }
            for (i in 1 until specs.size) {
                assertTrue(specs[i].width >= specs[i - 1].width)
                assertTrue(specs[i].fps >= specs[i - 1].fps)
            }
        }
        // 非默认档都必须有码率上限（流畅限流量、高清/超清限发热）。
        for (tier in tiers - VideoQualityTier.DEFAULT) {
            assertTrue((tier.screenSpec.maxBitrateBps ?: 0) > 0)
            assertTrue((tier.cameraSpec.maxBitrateBps ?: 0) > 0)
        }
    }
}
