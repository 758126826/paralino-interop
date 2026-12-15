package app.paralino.android.interop.borrowed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 发件箱投递口径锁定：默认全部已加入群组、逐群确认、
 * 部分失败只补缺群、过期不重发、旧版已投递不重发。
 */
class EventOutboxPolicyTest {

    private val now = 1_760_000_000_000L

    private fun sos(
        createdAtMs: Long = now,
        delivered: Boolean = false,
        deliveredGroupIds: List<String> = emptyList(),
        senderDeviceId: String? = null,
    ) = BorrowedEvent(
        id = "bev-test",
        kind = BorrowedEventKind.SOS,
        createdAtMs = createdAtMs,
        delivered = delivered,
        senderDeviceId = senderDeviceId,
        deliveredGroupIds = deliveredGroupIds,
    )

    @Test fun freshEventGoesToAllGroups() {
        assertEquals(
            listOf("g1", "g2", "g3"),
            EventOutboxPolicy.missingGroups(
                sos(), listOf("g1", "g2", "g3"), now,
            ),
        )
    }

    @Test fun partialDeliveryOnlyRetriesMissingGroups() {
        val event = sos(delivered = true, deliveredGroupIds = listOf("g1"))
        assertEquals(
            listOf("g2"),
            EventOutboxPolicy.missingGroups(event, listOf("g1", "g2"), now),
        )
        assertTrue(
            EventOutboxPolicy.needsDelivery(event, listOf("g1", "g2"), now),
        )
    }

    @Test fun fullyDeliveredNeedsNothing() {
        val event = sos(
            delivered = true,
            deliveredGroupIds = listOf("g1", "g2"),
        )
        assertFalse(
            EventOutboxPolicy.needsDelivery(event, listOf("g1", "g2"), now),
        )
    }

    @Test fun newGroupJoinedLaterGetsBackfillWithinTtl() {
        val event = sos(delivered = true, deliveredGroupIds = listOf("g1"))
        assertEquals(
            listOf("g-new"),
            EventOutboxPolicy.missingGroups(
                event, listOf("g1", "g-new"), now + 60_000L,
            ),
        )
    }

    @Test fun expiredSosNeverResent() {
        val old = sos(createdAtMs = now - 25L * 60L * 60L * 1000L)
        assertFalse(
            EventOutboxPolicy.needsDelivery(old, listOf("g1"), now),
        )
    }

    @Test fun legacyDeliveredWithoutGroupRecordNotResent() {
        val legacy = sos(delivered = true, deliveredGroupIds = emptyList())
        assertFalse(
            EventOutboxPolicy.needsDelivery(legacy, listOf("g1"), now),
        )
    }

    @Test fun receivedEventAndNoGroupsNeedNothing() {
        assertFalse(
            EventOutboxPolicy.needsDelivery(
                sos(senderDeviceId = "dev-b"), listOf("g1"), now,
            ),
        )
        assertFalse(
            EventOutboxPolicy.needsDelivery(sos(), emptyList(), now),
        )
    }
}
