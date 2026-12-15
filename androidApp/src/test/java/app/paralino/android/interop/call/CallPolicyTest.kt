package app.paralino.android.interop.call

import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.standing.StandingGrant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPolicyTest {

    @Test
    fun callScopesAreRecognisedAndOthersAreNot() {
        assertTrue(ConsentScope.CALL_AUDIO.isCall)
        assertTrue(ConsentScope.CALL_VIDEO.isCall)
        assertFalse(ConsentScope.MIC_LIVE.isCall)
        assertFalse(ConsentScope.CAMERA_FRONT.isCall)
        assertFalse(ConsentScope.VOICE_MESSAGE.isCall)
        assertEquals(ConsentScope.CALL_AUDIO, CallPolicy.scopeFor(video = false))
        assertEquals(ConsentScope.CALL_VIDEO, CallPolicy.scopeFor(video = true))
        assertTrue(CallPolicy.isVideo(ConsentScope.CALL_VIDEO))
        assertFalse(CallPolicy.isVideo(ConsentScope.CALL_AUDIO))
    }

    @Test
    fun callScopesNeverEnterStandingGrant() {
        // 长期授权永不自动接听：通话范围不在常设授权十二项内，
        // 接听也不会开通长期授权。
        assertFalse(ConsentScope.CALL_AUDIO in StandingGrant.STANDING_SCOPES)
        assertFalse(ConsentScope.CALL_VIDEO in StandingGrant.STANDING_SCOPES)
        assertEquals(12, StandingGrant.STANDING_SCOPES.size)
    }

    @Test
    fun glareResolutionIsConsistentOnBothSides() {
        // A/B 同时互拨：恰好一边拒绝来电保留拨打，
        // 另一边取消拨打改接听，不会双拒绝或双等待。
        val aRejects = CallPolicy.rejectIncomingOnGlare("device-a", "device-b")
        val bRejects = CallPolicy.rejectIncomingOnGlare("device-b", "device-a")
        assertTrue(aRejects)
        assertFalse(bRejects)
        assertTrue(aRejects xor bRejects)
    }

    @Test
    fun ringTimeoutAndTicketDuration() {
        assertEquals(60_000L, CallPolicy.RING_TIMEOUT_MS)
        assertEquals(4 * 60 * 60 * 1000L, CallPolicy.CALL_TICKET_MS)
    }

    @Test
    fun durationFormatting() {
        assertEquals("00:00", CallPolicy.formatCallDuration(0))
        assertEquals("01:05", CallPolicy.formatCallDuration(65))
        assertEquals("59:59", CallPolicy.formatCallDuration(3599))
        assertEquals("1:00:00", CallPolicy.formatCallDuration(3600))
        assertEquals("00:00", CallPolicy.formatCallDuration(-5))
    }

    @Test
    fun wireNamesAreStable() {
        assertEquals("call.audio", ConsentScope.CALL_AUDIO.wireName)
        assertEquals("call.video", ConsentScope.CALL_VIDEO.wireName)
        assertEquals(
            ConsentScope.CALL_VIDEO,
            ConsentScope.fromWireName("call.video"),
        )
    }
}
