package app.paralino.android.interop.chat

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 群聊定版契约解析锁定：POST /group/message
 * {groupId,messageId,text}、GET /group/messages?groupId=&since=
 * &includeOwn=1&includeRead=1&includeUnread=1、POST
 * /group/message/ack。游标只认服务器 seq/nextCursor。
 */
class GroupChatParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test fun standardPageWithNextCursor() {
        val page = GroupChatParser.parsePage(
            json.parseToJsonElement(
                """
                {"groupId":"g1","messages":[
                  {"messageId":"m2","seq":2,"groupId":"g1","text":"第二句",
                   "senderDeviceId":"dev-b","senderDisplayName":"妈妈",
                   "createdAt":1760000010000,"receivedAt":1760000011000,
                   "read":false,"recipientCount":2,"readCount":1},
                  {"messageId":"m1","seq":1,"groupId":"g1","text":"第一句",
                   "senderDeviceId":"dev-a","createdAt":1760000000000,
                   "read":true,"recipientCount":2,"readCount":2}
                ],"nextCursor":2,"unreadCount":1,"hasMore":false}
                """.trimIndent(),
            ),
            "g1",
        )
        assertEquals(2, page.messages.size)
        assertEquals("第一句", page.messages.first().text)
        assertEquals("妈妈", page.messages.last().senderName)
        assertEquals(2, page.messages.last().recipientCount)
        assertEquals(1, page.messages.last().readCount)
        assertEquals(2L, page.nextAfter)
        assertFalse(page.hasMore)
    }

    @Test fun aliasesWrapperSecondsStillTolerated() {
        val page = GroupChatParser.parsePage(
            json.parseToJsonElement(
                """
                {"data":{"items":[
                  {"messageId":"m9","sequence":9,"content":"你好",
                   "fromDeviceId":"dev-c","senderName":"爸爸",
                   "ts":1760000000}
                ],"nextCursor":9,"hasMore":true}}
                """.trimIndent(),
            ),
            "g1",
        )
        assertEquals(1, page.messages.size)
        val message = page.messages.single()
        assertEquals("你好", message.text)
        assertEquals(9L, message.seq)
        assertEquals(1760000000000L, message.createdAtMs)
        assertEquals(9L, page.nextAfter)
        assertTrue(page.hasMore)
    }

    @Test fun sentResponseWithoutTextAssembledLocally() {
        // 定版发送响应不回文本：用本机已知文本组装确认消息。
        val confirmed = GroupChatParser.parseSent(
            json.parseToJsonElement(
                """{"messageId":"chat-abc","seq":3,"groupId":"g1",
                   "duplicate":false,"recipientCount":2,
                   "noRecipients":false,"wsHinted":1}""",
            ),
            groupId = "g1",
            messageId = "chat-abc",
            text = "你好家人",
            senderDeviceId = "dev-a",
            createdAtMs = 1760000000000L,
        )
        assertEquals("chat-abc", confirmed?.id)
        assertEquals(3L, confirmed?.seq)
        assertEquals("你好家人", confirmed?.text)
        assertEquals(2, confirmed?.recipientCount)
        assertEquals("chat-abc", confirmed?.clientId)
    }

    @Test fun sentNoRecipientsAndIdMismatch() {
        val solo = GroupChatParser.parseSent(
            json.parseToJsonElement(
                """{"messageId":"chat-solo","seq":1,"groupId":"g1",
                   "duplicate":false,"recipientCount":0,
                   "noRecipients":true,"wsHinted":0}""",
            ),
            groupId = "g1",
            messageId = "chat-solo",
            text = "有人吗",
            senderDeviceId = "dev-a",
            createdAtMs = 1760000000000L,
        )
        assertEquals(0, solo?.recipientCount)

        // 回执 messageId 对不上：不算确认。
        assertNull(
            GroupChatParser.parseSent(
                json.parseToJsonElement(
                    """{"messageId":"chat-other","seq":9,"groupId":"g1"}""",
                ),
                groupId = "g1",
                messageId = "chat-abc",
                text = "你好",
                senderDeviceId = "dev-a",
                createdAtMs = 1760000000000L,
            ),
        )
    }

    private fun msg(
        seq: Long,
        sender: String?,
        clientId: String? = null,
        state: ChatSendState = ChatSendState.SENT,
    ) = GroupChatMessage(
        id = "m$seq",
        seq = seq,
        groupId = "g1",
        text = "t$seq",
        senderDeviceId = sender,
        createdAtMs = 1760000000000L + seq,
        clientId = clientId,
        state = state,
    )

    @Test fun senderNeverCountsOwnMessagesAsUnread() {
        // 发送方不提示消息数量：自己发的（设备 id 命中或
        // 本机 clientId 标记）永不计未读，只有接收端计
        // 收到的他人消息条数。
        val messages = listOf(
            msg(1, "dev-a", clientId = "chat-1"),
            msg(2, "dev-b"),
            msg(3, "dev-b"),
            msg(4, "dev-a"),
        )
        assertEquals(2, GroupChatUnread.count(messages, 0L, "dev-a"))
        // 身份未就绪（myDeviceId 为空）时 clientId 标记仍
        // 排除自己发的那条，不误报未读。
        assertEquals(3, GroupChatUnread.count(messages, 0L, null))
        // 设备 id 变更后旧 id 发的消息靠 clientId 认回。
        assertTrue(msg(5, "dev-old", clientId = "chat-5").isMine("dev-a"))
        assertFalse(msg(6, "dev-b").isMine("dev-a"))
    }

    @Test fun readWatermarkNeverRevivesUnread() {
        // 确认消除（已读水位推进）后，水位以内永不复活；
        // pending/failed 不计未读。
        val messages = listOf(
            msg(1, "dev-b"),
            msg(2, "dev-b"),
            msg(3, "dev-b", state = ChatSendState.PENDING),
        )
        assertEquals(0, GroupChatUnread.count(messages, 2L, "dev-a"))
        assertEquals(1, GroupChatUnread.count(messages, 1L, "dev-a"))
    }

    @Test fun blankTextAndIdlessDropped() {
        val page = GroupChatParser.parsePage(
            json.parseToJsonElement(
                """
                {"messages":[
                  {"messageId":"m1","seq":1,"text":"  ",
                   "createdAt":1760000000000},
                  {"text":"没 id 没 seq","createdAt":1760000000000},
                  {"seq":5,"text":"只有 seq","createdAt":1760000000000}
                ],"nextCursor":5,"hasMore":false}
                """.trimIndent(),
            ),
            "g1",
        )
        assertEquals(1, page.messages.size)
        assertEquals("seq-5", page.messages.single().id)
        assertEquals(5L, page.nextAfter)
    }
}
