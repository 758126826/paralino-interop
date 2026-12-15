package app.paralino.android.interop.billing

import app.paralino.android.interop.model.ConsentScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段44-2 分档口径锁定（静态新增，未运行，本阶段不编译）：
 * 麦克风硬门禁；相册前10张；摄像头/屏幕不拦截只分档；
 * 截屏不收费、未付费也完整显示（阶段45-A）。付费判定只认权益令牌 covers。
 */
class PaywallGateTest {

    private fun entitlement(features: List<String>) = Entitlement(
        accountId = "acct",
        deviceId = "dev",
        productId = Product.PAID_FEATURES_V1_ID,
        orderId = "order",
        featuresWireNames = features,
        issuedAt = 1L,
        expiresAt = 0L,
    )

    private val fullFeatures =
        PaidFeatureConfig.ENTITLEMENT_FEATURES.map { it.wireName }

    @Test fun unpaidMicBlockedOthersAllowed() {
        val gate = PaywallGate(entitlementProvider = { null })
        assertTrue(
            gate.check(ConsentScope.MIC_LIVE)
                is PaywallDecision.NeedsPayment,
        )
        assertTrue(
            gate.check(ConsentScope.ALBUM_READ)
                is PaywallDecision.Allowed,
        )
        assertTrue(
            gate.check(ConsentScope.CAMERA_FRONT)
                is PaywallDecision.Allowed,
        )
        assertTrue(
            gate.check(ConsentScope.SCREEN_LIVE)
                is PaywallDecision.Allowed,
        )
        assertEquals(10, gate.albumPhotoLimit())
        assertEquals(CaptureQuality.FULL_PAID, gate.captureQuality())
        assertFalse(gate.isFullyUnlocked())
        assertTrue(gate.isPaidFeature(ConsentScope.MIC_LIVE))
        assertFalse(gate.isPaidFeature(ConsentScope.CAMERA_FRONT))
    }

    @Test fun paidUnlocksEverything() {
        val gate = PaywallGate(
            entitlementProvider = { entitlement(fullFeatures) },
        )
        assertTrue(
            gate.check(ConsentScope.MIC_LIVE)
                is PaywallDecision.Allowed,
        )
        assertNull(gate.albumPhotoLimit())
        assertEquals(CaptureQuality.FULL_PAID, gate.captureQuality())
        assertTrue(gate.isFullyUnlocked())
        assertTrue(gate.hasEntitlement(ConsentScope.ALBUM_READ))
        assertTrue(gate.hasEntitlement(ConsentScope.SCREEN_LIVE))
    }

    @Test fun oldFourFeatureTokenDoesNotUnlockMicOrAlbum() {
        // 旧四项令牌须经 relay 补齐重签才含 album.read/mic.live；
        // 未补齐前按未付费受限（fail-safe），不误放开。
        val gate = PaywallGate(
            entitlementProvider = {
                entitlement(
                    listOf(
                        "camera.back", "camera.front",
                        "screen.capture", "screen.live",
                    ),
                )
            },
        )
        assertFalse(gate.hasEntitlement(ConsentScope.MIC_LIVE))
        assertEquals(10, gate.albumPhotoLimit())
        assertTrue(gate.hasEntitlement(ConsentScope.SCREEN_LIVE))
    }
}
