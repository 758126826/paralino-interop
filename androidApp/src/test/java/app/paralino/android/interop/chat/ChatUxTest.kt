package app.paralino.android.interop.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 F 本机优化纯逻辑锁定：置顶排序与切换、消息搜索、
 * 已读回执文案、快捷语清洗与封顶。存储层走
 * SharedPreferences，不在此测（真机查验清单覆盖）。
 */
class ChatUxTest {

    @Test fun pinnedFirstKeepsOrderWithinGroups() {
        val items = listOf("a", "b", "c", "d")
        assertEquals(
            listOf("c", "a", "b", "d"),
            ChatPinning.pinnedFirst(items, listOf("c", "a")) { it },
        )
        assertEquals(
            items,
            ChatPinning.pinnedFirst(items, emptyList()) { it },
        )
        // 置顶记录里有已退出群组的旧 id：不影响现存顺序。
        assertEquals(
            listOf("b", "a", "c", "d"),
            ChatPinning.pinnedFirst(items, listOf("gone", "b")) { it },
        )
    }

    @Test fun togglePinAddsFrontAndRemoves() {
        assertEquals(listOf("b", "a"), ChatPinning.toggle(listOf("a"), "b"))
        assertEquals(listOf("a"), ChatPinning.toggle(listOf("b", "a"), "b"))
    }

    private fun message(
        id: String,
        text: String,
        sender: String? = null,
    ) = GroupChatMessage(
        id = id,
        seq = id.removePrefix("m").toLongOrNull() ?: 0L,
        groupId = "g1",
        text = text,
        senderDisplayName = sender,
        createdAtMs = 1760000000000L,
    )

    @Test fun searchMatchesTextAndSenderCaseInsensitive() {
        val messages = listOf(
            message("m1", "我到家了", "妈妈"),
            message("m2", "Hello 家人", "爸爸"),
            message("m3", "路上注意安全", "妈妈"),
        )
        assertEquals(3, ChatSearch.filter(messages, "  ").size)
        assertEquals(
            listOf("m1"),
            ChatSearch.filter(messages, "到家").map { it.id },
        )
        assertEquals(
            listOf("m1", "m3"),
            ChatSearch.filter(messages, "妈妈").map { it.id },
        )
        assertEquals(
            listOf("m2"),
            ChatSearch.filter(messages, "hello").map { it.id },
        )
        assertTrue(ChatSearch.filter(messages, "不存在的词").isEmpty())
    }

    @Test fun readReceiptSummaryStates() {
        assertEquals("已发送", ReadReceiptText.summary(null, null))
        assertTrue(
            ReadReceiptText.summary(0, 0)!!.contains("没人能收到"),
        )
        assertTrue(
            ReadReceiptText.summary(3, 0)!!.contains("还没人看"),
        )
        assertEquals(
            "已发送 · 1/3 人已读",
            ReadReceiptText.summary(3, 1),
        )
        assertEquals(
            "全部已读（3 人）",
            ReadReceiptText.summary(3, 3),
        )
        // readCount 超过收件人数（成员变动）仍按全部已读。
        assertEquals(
            "全部已读（2 人）",
            ReadReceiptText.summary(2, 3),
        )
    }

    @Test fun readReceiptDetailListsNamesOnlyWhenKnown() {
        val withNames = ReadReceiptText.detail(
            2, 1, listOf("妈妈", "妈妈", ""),
        )
        assertTrue(withNames.contains("已读：妈妈"))
        val withoutNames = ReadReceiptText.detail(2, 1, emptyList())
        assertEquals("已发送 · 1/2 人已读", withoutNames)
    }

    @Test fun quickRepliesSanitizeAndCap() {
        assertEquals(
            listOf("好的", "收到"),
            QuickReplies.sanitize(listOf(" 好的 ", "", "好的", "收到")),
        )
        val full = (1..QuickReplies.MAX_PHRASES).map { "短语$it" }
        assertNull(QuickReplies.added(full, "再来一条"))
        assertNull(QuickReplies.added(listOf("好的"), " 好的 "))
        assertNull(QuickReplies.added(listOf("好的"), "   "))
        assertEquals(
            listOf("好的", "我到家了"),
            QuickReplies.added(listOf("好的"), " 我到家了 "),
        )
        val long = "长".repeat(QuickReplies.MAX_PHRASE_LENGTH + 10)
        assertEquals(
            QuickReplies.MAX_PHRASE_LENGTH,
            QuickReplies.sanitize(listOf(long)).single().length,
        )
    }
}
