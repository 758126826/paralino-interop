package app.paralino.android.interop.friend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 好友模型口径锁定：关系 wire 映射、脱敏展示（尾号/脱敏邮箱，
 * 昵称优先）、邮箱粗检（未运行，本阶段不编译）。
 */
class FriendModelsTest {

    @Test fun relationshipWireMapping() {
        assertEquals(
            FriendRelationship.FRIEND,
            FriendRelationship.fromWire("friend"),
        )
        assertEquals(
            FriendRelationship.OUTGOING_PENDING,
            FriendRelationship.fromWire("outgoing_pending"),
        )
        assertEquals(
            FriendRelationship.INCOMING_PENDING,
            FriendRelationship.fromWire("incoming_pending"),
        )
        assertEquals(
            FriendRelationship.SELF,
            FriendRelationship.fromWire("self"),
        )
        assertEquals(FriendRelationship.NONE, FriendRelationship.fromWire("none"))
        assertEquals(FriendRelationship.NONE, FriendRelationship.fromWire(null))
        assertEquals(FriendRelationship.NONE, FriendRelationship.fromWire("junk"))
    }

    @Test fun maskedIdentifierNeverShowsFullIdentifier() {
        assertEquals(
            "手机号尾号 2222",
            FriendSearchHit(accountId = "acct_x", phoneTail = "2222")
                .maskedIdentifier,
        )
        assertEquals(
            "f***@example.com",
            FriendPeer(accountId = "acct_x", emailMasked = "f***@example.com")
                .maskedIdentifier,
        )
        assertEquals(
            "账号",
            FriendPeer(accountId = "acct_x").maskedIdentifier,
        )
    }

    @Test fun displayTitlePrefersNickname() {
        assertEquals(
            "妈妈",
            FriendPeer(
                accountId = "acct_x",
                displayName = "妈妈",
                phoneTail = "2222",
            ).displayTitle,
        )
        assertEquals(
            "手机号尾号 2222",
            FriendPeer(
                accountId = "acct_x",
                displayName = " ",
                phoneTail = "2222",
            ).displayTitle,
        )
    }

    @Test fun emailValidation() {
        assertTrue(FriendClient.isValidEmail("friend.b@example.com"))
        assertTrue(FriendClient.isValidEmail(" FRIEND.B@EXAMPLE.COM "))
        assertFalse(FriendClient.isValidEmail("not-an-email"))
        assertFalse(FriendClient.isValidEmail("a@b"))
        assertFalse(FriendClient.isValidEmail("a@@example.com"))
        assertFalse(FriendClient.isValidEmail("a b@example.com"))
        assertFalse(FriendClient.isValidEmail(""))
    }
}
