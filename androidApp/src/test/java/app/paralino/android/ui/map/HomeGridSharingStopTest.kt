package app.paralino.android.ui.map

import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.SharingUi
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.sharingStatusBarActionText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段61 点击关闭共享纯逻辑锁定：宫格/置顶功能在本机正
 * 共享时点击直停该功能全部本机共享（摄像头含前后置、
 * 多个对方全停），不进选成员；无本机共享（含只是查看
 * 对方）名单为空，保留原点击行为；已过期条目不算共享。
 * 左下角状态条文案共享/查看分明，不误称关闭共享。
 */
class HomeGridSharingStopTest {

    private val now = 1_000_000L

    private fun sharing(
        peerDeviceId: String,
        peerName: String,
        scope: ConsentScope,
        expiresAtMs: Long = now + 60_000L,
    ) = SharingUi(
        peerDeviceId = peerDeviceId,
        peerName = peerName,
        scope = scope,
        expiresAtMs = expiresAtMs,
        saveAllowed = false,
        startedAtMs = now - 60_000L,
    )

    @Test fun cameraStopsFrontAndBackForAllPeers() {
        val sharing = listOf(
            sharing("peer1", "妈妈", ConsentScope.CAMERA_FRONT),
            sharing("peer1", "妈妈", ConsentScope.CAMERA_BACK),
            sharing("peer2", "爸爸", ConsentScope.CAMERA_BACK),
            sharing("peer2", "爸爸", ConsentScope.MIC_LIVE),
        )
        val toStop = homeGridSharingToStop(
            sharing, InteropFeature.CAMERA_FRONT, now,
        )
        assertEquals(sharing.take(3), toStop)
    }

    @Test fun featureStopsOnlyItsOwnScopeAllPeers() {
        val sharing = listOf(
            sharing("peer1", "妈妈", ConsentScope.SCREEN_LIVE),
            sharing("peer2", "爸爸", ConsentScope.SCREEN_LIVE),
            sharing("peer1", "妈妈", ConsentScope.SCREEN_CAPTURE),
        )
        val toStop = homeGridSharingToStop(
            sharing, InteropFeature.SCREEN_LIVE, now,
        )
        assertEquals(sharing.take(2), toStop)
    }

    @Test fun noLocalSharingKeepsOriginalClick() {
        // 只是查看对方时本机 sharing 为空：名单为空，点击
        // 保留原行为选成员，不误停查看。
        assertTrue(
            homeGridSharingToStop(
                emptyList(), InteropFeature.CAMERA_FRONT, now,
            ).isEmpty(),
        )
        assertNull(homeGridSharingCaption(emptyList()))
    }

    @Test fun expiredSharingNotCountedNoExpiryKept() {
        val expired = sharing(
            "peer1", "妈妈", ConsentScope.LOCATION_SHARE,
            expiresAtMs = now - 1L,
        )
        val noExpiry = sharing(
            "peer2", "爸爸", ConsentScope.LOCATION_SHARE,
            expiresAtMs = 0L,
        )
        val toStop = homeGridSharingToStop(
            listOf(expired, noExpiry), InteropFeature.LOCATION, now,
        )
        assertEquals(listOf(noExpiry), toStop)
    }

    @Test fun moreFeatureNeverStops() {
        val sharing = listOf(
            sharing("peer1", "妈妈", ConsentScope.SCREEN_LIVE),
        )
        assertTrue(homeGridSharingToStop(sharing, null, now).isEmpty())
        assertTrue(homeGridScopes(null).isEmpty())
    }

    @Test fun captionCountsPeersNotSessions() {
        val samePeerFrontBack = listOf(
            sharing("peer1", "妈妈", ConsentScope.CAMERA_FRONT),
            sharing("peer1", "妈妈", ConsentScope.CAMERA_BACK),
        )
        assertEquals(
            "正在向妈妈共享", homeGridSharingCaption(samePeerFrontBack),
        )
        val twoPeers = samePeerFrontBack +
            sharing("peer2", "爸爸", ConsentScope.CAMERA_FRONT)
        assertEquals(
            "正在向妈妈等2人共享", homeGridSharingCaption(twoPeers),
        )
    }

    @Test fun statusBarActionTextSharingVsViewing() {
        assertEquals("点击关闭共享", sharingStatusBarActionText(true))
        assertEquals("点击停止查看", sharingStatusBarActionText(false))
    }
}
