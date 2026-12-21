package app.paralino.android.interop.ui.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 修复轮9 @通知 deepLink 解析口径锁定。 */
class MentionDeepLinkTest {

    @Test fun parsesKnownKinds() {
        assertEquals(
            "post" to "p1",
            parseMentionDeepLink("mylove://post/p1"),
        )
        assertEquals(
            "video" to "v2",
            parseMentionDeepLink("mylove://video/v2"),
        )
        assertEquals(
            "channel" to "c3",
            parseMentionDeepLink("/channel/c3"),
        )
        assertEquals(
            "dm" to "acc4",
            parseMentionDeepLink("mylove://dm/acc4"),
        )
        assertEquals(
            "post" to "p5",
            parseMentionDeepLink("comment:p5"),
        )
        assertEquals(
            "post" to "p6",
            parseMentionDeepLink("https://example.com/post/p6?x=1"),
        )
    }

    @Test fun rejectsUnknownOrBlank() {
        assertNull(parseMentionDeepLink(null))
        assertNull(parseMentionDeepLink(""))
        assertNull(parseMentionDeepLink("mylove://settings/x"))
        assertNull(parseMentionDeepLink("post"))
    }
}
