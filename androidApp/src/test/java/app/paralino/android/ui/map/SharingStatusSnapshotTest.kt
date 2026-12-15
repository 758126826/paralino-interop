package app.paralino.android.ui.map

import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.IncomingRequestUi
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.session.OutgoingSessionUi
import app.paralino.android.interop.session.SharingUi
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 当前状态卡计数纯逻辑锁定（阶段51 失效修复）：已过期条目
 * 不计数（防假活/停不掉）、待我确认计数但不进全部停止、
 * 终态阶段不计数、无到期信息的旧条目保留。
 */
class SharingStatusSnapshotTest {

    private val now = 1_000_000L

    private fun sharing(expiresAtMs: Long) = SharingUi(
        peerDeviceId = "peer1",
        peerName = "家人",
        scope = ConsentScope.SCREEN_LIVE,
        expiresAtMs = expiresAtMs,
        saveAllowed = false,
        startedAtMs = now - 60_000L,
    )

    private fun outgoing(phase: OutgoingPhase, expiresAtMs: Long) =
        OutgoingSessionUi(
            peerDeviceId = "peer1",
            peerName = "家人",
            scope = ConsentScope.CAMERA_FRONT,
            phase = phase,
            expiresAtMs = expiresAtMs,
            startedAtMs = now - 60_000L,
        )

    private fun incoming(expiresAtMs: Long) = IncomingRequestUi(
        commandId = "cmd1",
        peerDeviceId = "peer1",
        peerName = "家人",
        scope = ConsentScope.MIC_LIVE,
        reason = "",
        saveRequested = false,
        expiresAtMs = expiresAtMs,
    )

    @Test fun emptyStateSummary() {
        val snapshot = sharingStatusSnapshot(InteropUiState(), now)
        assertEquals(0, snapshot.total)
        assertEquals(0, snapshot.stoppableTotal)
        assertEquals("当前无共享/查看", snapshot.summary)
    }

    @Test fun expiredEntriesNotCounted() {
        val state = InteropUiState(
            sharing = listOf(sharing(expiresAtMs = now - 1L)),
            outgoing = mapOf(
                "a" to outgoing(OutgoingPhase.ACTIVE, now - 1L),
                "b" to outgoing(OutgoingPhase.WAITING, now),
            ),
            incoming = incoming(expiresAtMs = now - 1L),
        )
        val snapshot = sharingStatusSnapshot(state, now)
        assertEquals(0, snapshot.total)
        assertEquals("当前无共享/查看", snapshot.summary)
    }

    @Test fun liveEntriesCountedByCategory() {
        val state = InteropUiState(
            sharing = listOf(sharing(expiresAtMs = now + 60_000L)),
            outgoing = mapOf(
                "a" to outgoing(OutgoingPhase.ACTIVE, now + 60_000L),
                "b" to outgoing(OutgoingPhase.WAITING, now + 60_000L),
                // 终态不算正在查看/等待。
                "c" to outgoing(OutgoingPhase.STOPPED, now + 60_000L),
                "d" to outgoing(OutgoingPhase.REJECTED, now + 60_000L),
            ),
            incoming = incoming(expiresAtMs = now + 60_000L),
        )
        val snapshot = sharingStatusSnapshot(state, now)
        assertEquals(4, snapshot.total)
        // 待我确认不进全部停止。
        assertEquals(3, snapshot.stoppableTotal)
        assertEquals(
            "正在共享 1 项 · 正在查看 1 项 · 等待确认 1 项 · 待我确认 1 项",
            snapshot.summary,
        )
    }

    @Test fun noExpiryInfoKept() {
        val state = InteropUiState(
            sharing = listOf(sharing(expiresAtMs = 0L)),
            outgoing = mapOf(
                "a" to outgoing(OutgoingPhase.ACTIVE, 0L),
            ),
        )
        val snapshot = sharingStatusSnapshot(state, now)
        assertEquals(2, snapshot.total)
        assertEquals(2, snapshot.stoppableTotal)
    }
}
