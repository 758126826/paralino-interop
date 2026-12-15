package app.paralino.android.interop.standing

import app.paralino.android.interop.model.ConsentScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 互惠强制同意判定锁定（阶段46-C）：无记录新建、无逐项关闭的
 * 非全量记录补齐、已全量不重复、逐项关闭与撤销绝不自动重开；
 * 发起前互惠确认只在将新建或补齐时弹。
 */
class ReciprocalConsentPolicyTest {

    private val now = 1_760_000_000_000L
    private val allScopes = StandingGrant.STANDING_SCOPES.toSet()

    private fun grant(
        scopes: Set<ConsentScope> = allScopes,
        revoked: Boolean = false,
        expiresAt: Long? = null,
        saveAllowed: Boolean = true,
    ) = StandingGrant(
        grantId = "sg-reciprocal-test",
        ownerDeviceId = "requester",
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
        signatureBase64 = "test-signature",
    )

    @Test
    fun noRecordCreatesAndConfirms() {
        assertEquals(
            ReciprocalConsentPolicy.Decision.CREATE,
            ReciprocalConsentPolicy.decide(null, false),
        )
        assertTrue(
            ReciprocalConsentPolicy.confirmNeededBeforeRequest(null, false),
        )
    }

    @Test
    fun limitedRecordWithoutClosuresExpands() {
        val limited = grant(
            expiresAt = now + 30L * 24 * 3600 * 1000,
            saveAllowed = false,
        )
        assertEquals(
            ReciprocalConsentPolicy.Decision.EXPAND,
            ReciprocalConsentPolicy.decide(limited, false),
        )
        assertTrue(
            ReciprocalConsentPolicy.confirmNeededBeforeRequest(
                limited,
                false,
            ),
        )
    }

    @Test
    fun expiredFullRecordExpands() {
        val expired = grant(expiresAt = now - 1_000L)
        assertEquals(
            ReciprocalConsentPolicy.Decision.EXPAND,
            ReciprocalConsentPolicy.decide(expired, false),
        )
    }

    @Test
    fun alreadyFullSkipsAndDoesNotConfirm() {
        val full = grant()
        assertEquals(
            ReciprocalConsentPolicy.Decision.ALREADY_FULL,
            ReciprocalConsentPolicy.decide(full, true),
        )
        assertFalse(
            ReciprocalConsentPolicy.confirmNeededBeforeRequest(full, true),
        )
    }

    @Test
    fun unverifiedFullRecordExpandsToRepair() {
        assertEquals(
            ReciprocalConsentPolicy.Decision.EXPAND,
            ReciprocalConsentPolicy.decide(grant(), false),
        )
    }

    @Test
    fun explicitClosureNeverReopened() {
        val closedOne = grant(
            scopes = allScopes - ConsentScope.CAMERA_FRONT,
        )
        assertEquals(
            ReciprocalConsentPolicy.Decision.SKIP_EXPLICIT_CLOSURES,
            ReciprocalConsentPolicy.decide(closedOne, false),
        )
        assertFalse(
            ReciprocalConsentPolicy.confirmNeededBeforeRequest(
                closedOne,
                false,
            ),
        )
    }

    @Test
    fun revokedNeverResurrected() {
        val revoked = grant(revoked = true)
        assertEquals(
            ReciprocalConsentPolicy.Decision.SKIP_EXPLICIT_CLOSURES,
            ReciprocalConsentPolicy.decide(revoked, false),
        )
        assertFalse(
            ReciprocalConsentPolicy.confirmNeededBeforeRequest(
                revoked,
                false,
            ),
        )
    }
}
