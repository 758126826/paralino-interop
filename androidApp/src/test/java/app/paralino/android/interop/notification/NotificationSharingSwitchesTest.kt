package app.paralino.android.interop.notification

import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.standing.SharingFeatureSwitches
import app.paralino.android.interop.standing.StandingGrant
import app.paralino.android.interop.standing.StandingValidity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通知逐项开关 + 共享功能开关（与长期授权同一数据源）纯逻辑锁定：
 * 类别键名与服务器记录一致、原软件 loggerTag 归类、逐项关闭后
 * 明确关闭判定与同意不重开的前提（hasExplicitClosures）。
 */
class NotificationSharingSwitchesTest {

    private val now = 1_760_000_000_000L

    private fun grant(
        scopes: Set<ConsentScope>,
        revoked: Boolean = false,
        expiresAt: Long? = null,
        saveAllowed: Boolean = true,
    ) = StandingGrant(
        grantId = "sg-test",
        ownerDeviceId = "owner",
        granteeDeviceId = "peer",
        scopes = scopes,
        saveAllowed = saveAllowed,
        validity = if (expiresAt == null) {
            StandingValidity.UNTIL_REVOKED
        } else {
            StandingValidity.DAYS_30
        },
        issuedAt = now - 1_000L,
        expiresAt = expiresAt,
        version = 1L,
        revoked = revoked,
        revokedAt = if (revoked) now - 500L else null,
        signatureBase64 = "sig",
    )

    @Test fun categoryKeysCoverRequiredChannelsAndStayUnique() {
        val keys = NotificationCategory.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        // 任务点名的五类 + 旧服务器键名沿用。
        assertTrue(
            keys.containsAll(
                listOf(
                    "sos", "groupChat", "interopRequests",
                    "placeEvents", "lowBattery",
                ),
            ),
        )
        assertEquals(
            NotificationCategory.SOS,
            NotificationCategory.fromKey("sos"),
        )
        assertNull(NotificationCategory.fromKey("unknown"))
    }

    @Test fun loggerTagMappingForOriginalPresenters() {
        assertEquals(
            NotificationCategory.LOW_BATTERY,
            NotificationCategory.fromLoggerTag("low_battery_notification"),
        )
        assertEquals(
            NotificationCategory.PLACE_EVENTS,
            NotificationCategory.fromLoggerTag("place_notification"),
        )
        assertEquals(
            NotificationCategory.GROUP_ACTIVITY,
            NotificationCategory.fromLoggerTag("group_activity_notification"),
        )
        assertEquals(
            NotificationCategory.PRIVACY_ZONE,
            NotificationCategory.fromLoggerTag("privacy_zone_notification"),
        )
        // 未知类别不拦截。
        assertNull(NotificationCategory.fromLoggerTag("something_else"))
        assertNull(NotificationCategory.fromLoggerTag(null))
    }

    @Test fun activeGrantToggleOffOneKeepsOthers() {
        val active = grant(
            setOf(ConsentScope.CAMERA_FRONT, ConsentScope.ALBUM_READ),
        )
        assertTrue(
            SharingFeatureSwitches.isChecked(
                active, ConsentScope.CAMERA_FRONT, now,
            ),
        )
        assertEquals(
            setOf(ConsentScope.ALBUM_READ),
            SharingFeatureSwitches.nextScopes(
                active, ConsentScope.CAMERA_FRONT, enabled = false, now,
            ),
        )
        // 关掉最后一项 = 空集合，调用方走撤销。
        val single = grant(setOf(ConsentScope.CAMERA_FRONT))
        assertEquals(
            emptySet<ConsentScope>(),
            SharingFeatureSwitches.nextScopes(
                single, ConsentScope.CAMERA_FRONT, enabled = false, now,
            ),
        )
        assertTrue(SharingFeatureSwitches.nextSaveAllowed(active, now))
    }

    @Test fun revokedOrExpiredShowsAllOffAndReopensSingleOnly() {
        val revoked = grant(
            StandingGrant.STANDING_SCOPES.toSet(), revoked = true,
        )
        assertFalse(
            SharingFeatureSwitches.isChecked(
                revoked, ConsentScope.CAMERA_FRONT, now,
            ),
        )
        assertEquals(
            setOf(ConsentScope.CAMERA_FRONT),
            SharingFeatureSwitches.nextScopes(
                revoked, ConsentScope.CAMERA_FRONT, enabled = true, now,
            ),
        )
        assertFalse(SharingFeatureSwitches.nextSaveAllowed(revoked, now))

        val expired = grant(
            setOf(ConsentScope.ALBUM_READ), expiresAt = now - 1L,
        )
        assertFalse(
            SharingFeatureSwitches.isChecked(
                expired, ConsentScope.ALBUM_READ, now,
            ),
        )
        assertEquals(
            setOf(ConsentScope.MIC_LIVE),
            SharingFeatureSwitches.nextScopes(
                expired, ConsentScope.MIC_LIVE, enabled = true, now,
            ),
        )
        // 无记录不凭空创建。
        assertNull(
            SharingFeatureSwitches.nextScopes(
                null, ConsentScope.MIC_LIVE, enabled = true, now,
            ),
        )
    }

    @Test fun explicitlyClosedOnlyForActiveOffOrRevoked() {
        val active = grant(setOf(ConsentScope.ALBUM_READ))
        assertTrue(
            SharingFeatureSwitches.isExplicitlyClosed(
                active, ConsentScope.CAMERA_FRONT, now,
            ),
        )
        assertFalse(
            SharingFeatureSwitches.isExplicitlyClosed(
                active, ConsentScope.ALBUM_READ, now,
            ),
        )
        assertTrue(
            SharingFeatureSwitches.isExplicitlyClosed(
                grant(setOf(ConsentScope.ALBUM_READ), revoked = true),
                ConsentScope.ALBUM_READ, now,
            ),
        )
        // 无记录/已过期不算明确关闭，仍走一次同意开通口径。
        assertFalse(
            SharingFeatureSwitches.isExplicitlyClosed(
                null, ConsentScope.ALBUM_READ, now,
            ),
        )
        assertFalse(
            SharingFeatureSwitches.isExplicitlyClosed(
                grant(setOf(ConsentScope.ALBUM_READ), expiresAt = now - 1L),
                ConsentScope.CAMERA_FRONT, now,
            ),
        )
    }

    @Test fun silentRejectAfterFirstConsentNeverPrompts() {
        // 无记录 = 首次同意弹窗一次，不静默拒绝。
        assertNull(
            SharingFeatureSwitches.silentRejectCode(
                null, ConsentScope.CAMERA_FRONT, now,
            ),
        )
        // 已开的项直接查看（不静默拒绝、走自动执行）。
        val active = grant(setOf(ConsentScope.CAMERA_FRONT))
        assertNull(
            SharingFeatureSwitches.silentRejectCode(
                active, ConsentScope.CAMERA_FRONT, now,
            ),
        )
        // 关闭的项静默拒绝，申请方明示已关闭。
        assertEquals(
            SharingFeatureSwitches.REJECT_FEATURE_CLOSED,
            SharingFeatureSwitches.silentRejectCode(
                active, ConsentScope.ALBUM_READ, now,
            ),
        )
        assertEquals(
            SharingFeatureSwitches.REJECT_STANDING_REVOKED,
            SharingFeatureSwitches.silentRejectCode(
                grant(setOf(ConsentScope.CAMERA_FRONT), revoked = true),
                ConsentScope.CAMERA_FRONT, now,
            ),
        )
        assertEquals(
            SharingFeatureSwitches.REJECT_STANDING_EXPIRED,
            SharingFeatureSwitches.silentRejectCode(
                grant(
                    setOf(ConsentScope.CAMERA_FRONT),
                    expiresAt = now - 1L,
                ),
                ConsentScope.CAMERA_FRONT, now,
            ),
        )
    }

    @Test fun hasExplicitClosuresBlocksExpandAll() {
        assertTrue(
            SharingFeatureSwitches.hasExplicitClosures(
                grant(setOf(ConsentScope.ALBUM_READ)),
            ),
        )
        assertTrue(
            SharingFeatureSwitches.hasExplicitClosures(
                grant(
                    StandingGrant.STANDING_SCOPES.toSet(), revoked = true,
                ),
            ),
        )
        assertFalse(
            SharingFeatureSwitches.hasExplicitClosures(
                grant(StandingGrant.STANDING_SCOPES.toSet()),
            ),
        )
        assertFalse(SharingFeatureSwitches.hasExplicitClosures(null))
    }
}
