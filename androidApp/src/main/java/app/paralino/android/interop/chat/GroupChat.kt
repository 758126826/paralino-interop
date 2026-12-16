package app.paralino.android.interop.chat

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.crypto.DeviceEncryptionKey
import app.paralino.android.interop.crypto.E2eEnvelope
import app.paralino.android.interop.crypto.E2eLocalStore
import app.paralino.android.interop.group.OwnGroupMember
import app.paralino.android.interop.notification.CategoryNotifiers
import java.net.URLEncoder
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 群聊（自研，接自有 relay 定版契约）：群组内文字消息交流。
 * - 发送：POST /group/message {groupId, messageId, ciphertext}；
 *   第71阶段三层加密：全群每台设备都登记了加密公钥时，文本
 *   在本机加密成 E2E 信封（内容钥逐设备包裹）才上送，服务器
 *   只存密文；有旧版设备没加密钥时为兼容暂发明文（relay 开
 *   RELAY_REQUIRE_E2E_CONTENT=1 后明文会被拒，须全员升级）。
 *   messageId 是本机稳定幂等键（本机 clientId 即 messageId，
 *   重发同 id 不重复，内容不同 relay 409）。响应
 *   {messageId, seq, groupId, duplicate, recipientCount,
 *   noRecipients, wsHinted}（不回文本，本机用已知文本组装）。
 * - 拉取：GET /group/messages?groupId=&since=&includeOwn=1
 *   &includeRead=1&includeUnread=1，各群独立 seq 游标；
 *   includeUnread 让未 ack 消息无视游标重投，打开会话 ack
 *   后停。响应 {messages, nextCursor, unreadCount, hasMore}，
 *   消息字段 messageId/seq/senderDeviceId/senderDisplayName/
 *   text/createdAt/read/recipientCount/readCount。
 * - 已读：POST /group/message/ack {groupId, upToSeq}。
 * - 鉴权：设备令牌 Bearer，发送方服务器盖章。
 *
 * 本机存储：消息按群组落应用私有 SharedPreferences（上限
 * 500 条/群），已读水位 readSeq 与拉取游标分开；未读数 =
 * seq 大于 readSeq 且不是自己发的。发送先落 pending，
 * 确认转 sent，失败标 failed 可点重试，不假装发出去；
 * recipientCount=0（群里只有自己）明示没人能收到。
 */

@Serializable
enum class ChatSendState { SENT, PENDING, FAILED }

@Serializable
data class GroupChatMessage(
    /** 服务器消息 id；pending/failed 时为 clientId。 */
    val id: String,
    /** 服务器序号（增量游标口径）；未确认时 0。 */
    val seq: Long = 0L,
    val groupId: String,
    val text: String,
    val senderDeviceId: String? = null,
    val senderDisplayName: String? = null,
    val createdAtMs: Long,
    /** 本机发送的幂等键（自己发的才有，即 relay messageId）。 */
    val clientId: String? = null,
    val state: ChatSendState = ChatSendState.SENT,
    /** relay 收件人数（自己发的才有）；0 = 群里只有自己。 */
    val recipientCount: Int? = null,
    /** 已读人数（relay readCount）。 */
    val readCount: Int? = null,
    /**
     * 已读设备名单（relay readBy，只回给发送方；他人消息
     * 为空）。点开自己消息时按群成员表对名字，对不上只
     * 报人数。旧版本存的消息没有此字段，默认空表兼容。
     */
    val readByDeviceIds: List<String> = emptyList(),
    /** 未解密的 E2E 信封（拉取后本机解密填充 text 后清空）。 */
    val ciphertext: String? = null,
) {
    val senderName: String
        get() = senderDisplayName?.takeIf { it.isNotBlank() } ?: L10n.t("家人")

    /**
     * 是否本机发出的消息（发送方口径）：本机 clientId 标记
     * 或发送设备就是本机，任一命中即算自己发的。只认
     * senderDeviceId 时，身份未就绪（myDeviceId 为空）/
     * 设备 id 变更（重装恢复、身份自愈）后自己发的消息会
     * 被当成他人新消息计未读、弹提醒——发送方不提示消息
     * 数量，只有接收端提醒收到了几条，未读/通知一律先
     * 过这一关。clientId 随消息落盘，跨版本更新不丢。
     */
    fun isMine(myDeviceId: String?): Boolean =
        !clientId.isNullOrBlank() ||
            (!myDeviceId.isNullOrBlank() &&
                senderDeviceId == myDeviceId)
}

/**
 * 未读数纯口径（可单测）：seq 超过已读水位、已确认送达、
 * 且不是自己发的，才算接收端未读。发送方自己发的消息
 * 永不计入；已读水位以内的消息确认消除后永不复活。
 */
object GroupChatUnread {
    fun count(
        messages: List<GroupChatMessage>,
        readSeq: Long,
        myDeviceId: String?,
    ): Int = messages.count {
        it.seq > readSeq && it.state == ChatSendState.SENT &&
            !it.isMine(myDeviceId)
    }
}

data class GroupChatPage(
    val messages: List<GroupChatMessage>,
    val nextAfter: Long?,
    val hasMore: Boolean,
)

sealed interface GroupChatResult<out T> {
    data class Success<T>(val data: T) : GroupChatResult<T>
    data class Failed(val message: String) : GroupChatResult<Nothing>
}

/** 容错解析（纯逻辑，可单测）：认常见响应形态与字段别名。 */
object GroupChatParser {

    fun parsePage(root: JsonElement, groupId: String): GroupChatPage {
        val obj = unwrap(root)
        val array = when {
            obj != null -> listOf("messages", "items", "list", "chat")
                .firstNotNullOfOrNull { obj[it] as? JsonArray }
            root is JsonArray -> root
            else -> null
        }.orEmpty()
        val messages = array.mapNotNull {
            (it as? JsonObject)?.let { m -> parseMessage(m, groupId) }
        }.sortedWith(compareBy({ it.seq }, { it.createdAtMs }))
        val nextAfter = obj?.let {
            listOf("nextCursor", "nextAfter", "cursor", "after")
                .firstNotNullOfOrNull { key -> it.longOrNull(key) }
        } ?: messages.maxOfOrNull { it.seq }?.takeIf { it > 0L }
        val hasMore = (obj?.get("hasMore") as? JsonPrimitive)
            ?.contentOrNull == "true"
        return GroupChatPage(messages, nextAfter, hasMore)
    }

    /**
     * 发送响应（定版不回文本）：{messageId, seq, groupId,
     * duplicate, recipientCount, noRecipients, wsHinted}。
     * 用本机已知 [text]/[messageId] 组装确认消息；响应带
     * 文本的旧形态也认。messageId 对不上返回 null。
     */
    fun parseSent(
        root: JsonElement,
        groupId: String,
        messageId: String,
        text: String,
        senderDeviceId: String?,
        createdAtMs: Long,
    ): GroupChatMessage? {
        val obj = unwrap(root) ?: return null
        val inner = (obj["message"] as? JsonObject) ?: obj
        parseMessage(inner, groupId)?.let { parsed ->
            return parsed.copy(
                clientId = parsed.clientId ?: messageId,
                recipientCount = parsed.recipientCount
                    ?: inner.longOrNull("recipientCount")?.toInt(),
                readCount = parsed.readCount
                    ?: inner.longOrNull("readCount")?.toInt(),
            )
        }
        val ackId = inner.stringOrNull("messageId") ?: return null
        if (ackId != messageId) return null
        return GroupChatMessage(
            id = ackId,
            seq = inner.longOrNull("seq") ?: 0L,
            groupId = inner.stringOrNull("groupId") ?: groupId,
            text = text,
            senderDeviceId = senderDeviceId,
            createdAtMs = createdAtMs,
            clientId = messageId,
            state = ChatSendState.SENT,
            recipientCount = inner.longOrNull("recipientCount")?.toInt(),
            readCount = inner.longOrNull("readCount")?.toInt(),
        )
    }

    fun parseMessage(obj: JsonObject, groupId: String): GroupChatMessage? {
        val ciphertext = obj.stringOrNull("ciphertext")
            ?.takeIf { it.isNotBlank() }
        val text = listOf("text", "content", "body", "message")
            .firstNotNullOfOrNull { obj.stringOrNull(it) }
            ?.takeIf { it.isNotBlank() }
            ?: if (ciphertext != null) "" else return null
        val seq = listOf("seq", "sequence", "cursor")
            .firstNotNullOfOrNull { obj.longOrNull(it) } ?: 0L
        val clientId = listOf("clientId", "client_id")
            .firstNotNullOfOrNull { obj.stringOrNull(it) }
        val id = listOf("messageId", "id", "msgId")
            .firstNotNullOfOrNull { obj.stringOrNull(it) }
            ?: clientId
            ?: if (seq > 0L) "seq-$seq" else return null
        val createdRaw = listOf(
            "createdAt", "createdAtMs", "ts", "timestamp", "sentAt",
        ).firstNotNullOfOrNull { obj.longOrNull(it) }
        // 秒级时间戳（< 2100 年的毫秒值量级以下）转毫秒。
        val createdAtMs = when {
            createdRaw == null -> System.currentTimeMillis()
            createdRaw in 1L until 10_000_000_000L -> createdRaw * 1000L
            else -> createdRaw
        }
        return GroupChatMessage(
            id = id,
            seq = seq,
            groupId = obj.stringOrNull("groupId") ?: groupId,
            text = text,
            senderDeviceId = listOf(
                "senderDeviceId", "fromDeviceId", "senderId", "deviceId",
            ).firstNotNullOfOrNull { obj.stringOrNull(it) },
            senderDisplayName = listOf(
                "senderDisplayName", "senderName", "displayName", "name",
            ).firstNotNullOfOrNull { obj.stringOrNull(it) },
            createdAtMs = createdAtMs,
            // clientId 只认显式字段；relay 定版消息 id 就是
            // messageId，自己 pending 的 id 与之相同，靠 id 对齐。
            clientId = clientId,
            state = ChatSendState.SENT,
            recipientCount = obj.longOrNull("recipientCount")?.toInt(),
            readCount = obj.longOrNull("readCount")?.toInt(),
            readByDeviceIds = (obj["readBy"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.filter { it.isNotBlank() }
                .orEmpty(),
            ciphertext = ciphertext,
        )
    }

    private fun unwrap(root: JsonElement): JsonObject? {
        val obj = root as? JsonObject ?: return null
        val data = obj["data"] as? JsonObject
        return data ?: obj
    }
}

class GroupChatClient(context: Context) {
    private val appContext = context.applicationContext
    private val groupClient: GroupClient = ServerConfig.groupClient(appContext)

    fun myDeviceId(): String = groupClient.myDeviceId()

    suspend fun listGroups(): GroupChatResult<List<OwnGroup>> =
        when (val r = groupClient.listGroups()) {
            is GroupResult.Success -> GroupChatResult.Success(r.data)
            is GroupResult.Failed -> GroupChatResult.Failed(r.message)
        }

    /** 群成员表（已读回执名单对名字用，复用群组客户端）。 */
    suspend fun members(
        groupId: String,
    ): GroupChatResult<List<OwnGroupMember>> =
        when (val r = groupClient.members(groupId)) {
            is GroupResult.Success -> GroupChatResult.Success(r.data)
            is GroupResult.Failed -> GroupChatResult.Failed(r.message)
        }

    /**
     * 发送一条：POST /group/message {groupId, messageId, text}，
     * messageId 用本机稳定幂等键。成功返回确认消息（含 seq 与
     * recipientCount）；回执 messageId 对不上按失败处理。
     */
    suspend fun send(
        groupId: String,
        text: String,
        clientId: String,
        createdAtMs: Long = System.currentTimeMillis(),
    ): GroupChatResult<GroupChatMessage?> {
        // 第71阶段：全群设备都有加密公钥才发 E2E 信封；任一台
        // 旧版设备没钥就暂发明文保兼容（不让家人收不到消息），
        // 成员表拉不到同样明文兜底。信封按 clientId 缓存，重试
        // 发逐字节相同密文，relay 幂等判定才认 duplicate。
        val envelope = runCatching {
            val store = E2eLocalStore(appContext)
            store.cachedEnvelope("chat:$clientId") ?: run {
                val members = when (val r = groupClient.members(groupId)) {
                    is GroupResult.Success -> r.data
                    is GroupResult.Failed -> return@run null
                }
                val recipients = mutableListOf<E2eEnvelope.Recipient>()
                for (member in members) {
                    for (deviceId in member.deviceIds) {
                        val encKey = member.deviceEncPublicKeys[deviceId]
                            ?: if (deviceId == member.deviceId) {
                                member.encPublicKeyBase64
                            } else {
                                null
                            }
                            ?: return@run null
                        recipients += E2eEnvelope.Recipient(deviceId, encKey)
                    }
                }
                if (recipients.isEmpty()) return@run null
                E2eEnvelope.encrypt(
                    plain = text.toByteArray(Charsets.UTF_8),
                    recipients = recipients,
                    context = "chat\n$groupId\n$clientId",
                ).also { store.cacheEnvelope("chat:$clientId", it) }
            }
        }.getOrNull()
        return sendInternal(groupId, text, clientId, createdAtMs, envelope)
    }

    private suspend fun sendInternal(
        groupId: String,
        text: String,
        clientId: String,
        createdAtMs: Long,
        envelope: String?,
    ): GroupChatResult<GroupChatMessage?> = request { http ->
        val response = http.postJson(
            "/group/message",
            buildJsonObject {
                put("groupId", groupId)
                put("messageId", clientId)
                if (envelope != null) {
                    put("ciphertext", envelope)
                } else {
                    put("text", text)
                }
            },
        )
        val confirmed = GroupChatParser.parseSent(
            response, groupId, clientId, text,
            runCatching { myDeviceId() }.getOrNull(), createdAtMs,
        )
        if (confirmed == null) {
            throw BillingApiException(
                httpCode = -1,
                serverCode = "bad_response",
                message = L10n.t("服务器回执对不上，消息留在本机可点重试"),
            )
        }
        confirmed
    }

    /**
     * 增量拉取（一页，各群独立游标）：since + includeOwn=1
     * （自己发的也回来对齐 seq）+ includeRead=1 +
     * includeUnread=1（未 ack 无视游标重投，ack 后停）。
     */
    suspend fun pull(
        groupId: String,
        since: Long,
    ): GroupChatResult<GroupChatPage> = request { http ->
        val path = "/group/messages?groupId=${enc(groupId)}" +
            "&since=${since.coerceAtLeast(0L)}" +
            "&includeOwn=1&includeRead=1&includeUnread=1&limit=100"
        val page = GroupChatParser.parsePage(http.getJson(path), groupId)
        page.copy(messages = page.messages.map { decryptMessage(it, groupId) })
    }

    /** 本机解密 E2E 信封；解不开明示占位，绝不把密文当文本展示。 */
    private fun decryptMessage(
        message: GroupChatMessage,
        groupId: String,
    ): GroupChatMessage {
        val ciphertext = message.ciphertext ?: return message
        val plain = runCatching {
            E2eEnvelope.decrypt(
                envelopeBase64 = ciphertext,
                context = "chat\n$groupId\n${message.id}",
                myDeviceId = myDeviceId(),
                myPrivateKey = DeviceEncryptionKey(appContext).privateKey(),
            )
        }.getOrNull()
        return if (plain != null) {
            message.copy(
                text = String(plain, Charsets.UTF_8),
                ciphertext = null,
            )
        } else {
            message.copy(text = L10n.t("（加密消息，当前设备无法解密）"))
        }
    }

    /** 已读回执：ack 到 [upToSeq] 为止，relay 停重投未读。 */
    suspend fun ack(
        groupId: String,
        upToSeq: Long,
    ): GroupChatResult<Boolean> {
        if (upToSeq <= 0L) return GroupChatResult.Success(true)
        return request { http ->
            http.postJson(
                "/group/message/ack",
                buildJsonObject {
                    put("groupId", groupId)
                    put("upToSeq", upToSeq)
                },
            )
            true
        }
    }

    private suspend fun <T> request(
        block: suspend (BillingHttp) -> T,
    ): GroupChatResult<T> {
        val token = when (val r = groupClient.deviceToken()) {
            is GroupResult.Success -> r.data
            is GroupResult.Failed -> return GroupChatResult.Failed(r.message)
        }
        return try {
            GroupChatResult.Success(block(httpWith(token)))
        } catch (e: BillingApiException) {
            if (e.httpCode == 401) {
                val refreshed = when (val r = groupClient.refreshedDeviceToken()) {
                    is GroupResult.Success -> r.data
                    is GroupResult.Failed ->
                        return GroupChatResult.Failed(r.message)
                }
                try {
                    GroupChatResult.Success(block(httpWith(refreshed)))
                } catch (e2: BillingApiException) {
                    GroupChatResult.Failed(mapError(e2))
                } catch (e2: Exception) {
                    GroupChatResult.Failed(L10n.t("请求失败，请检查网络后重试"))
                }
            } else {
                GroupChatResult.Failed(mapError(e))
            }
        } catch (e: Exception) {
            GroupChatResult.Failed(L10n.t("请求失败，请检查网络后重试"))
        }
    }

    private fun httpWith(token: String): BillingHttp = BillingHttp(
        ServerConfig.serverConfig(authTokenProvider = { token }),
    )

    private fun mapError(error: BillingApiException): String =
        when (error.serverCode) {
            "not_group_member" -> L10n.t("你不在这个群组里了，消息没发出去")
            "group_not_found" -> L10n.t("这个群组不存在了")
            "rate_limited" -> error.rateLimitMessage(L10n.t("发送"))
            "invalid_text" -> L10n.t("消息内容不合规（太长或含特殊字符），改一下再发")
            "duplicate_message_id" -> L10n.t("这条消息编号与服务器记录冲突")
            "e2e_required" -> L10n.t("服务器已开启加密要求，请升级应用后再发")
            "bad_response" -> L10n.t("服务器回执对不上，消息留在本机可点重试")
            "network_error" -> L10n.t("网络连接失败，消息留在本机，联网后点重试")
            else -> when {
                error.httpCode == 401 -> L10n.t("设备登录状态失效，请重试")
                error.httpCode == 404 -> L10n.t("服务器还没有群聊功能，请等服务器更新后再试")
                error.httpCode == 429 -> error.rateLimitMessage()
                error.httpCode in 500..599 -> L10n.t("服务器繁忙，稍后重试")
                else -> L10n.t("发送失败，消息留在本机，可点重试")
            }
        }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}

/**
 * 群聊本机存储：消息 / 拉取游标 / 已读水位，按群组分开。
 * 只存应用私有目录；上限封顶防无限增长。
 */
class GroupChatStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun newClientId(): String =
        "chat-" + UUID.randomUUID().toString().replace("-", "")

    @Synchronized
    fun loadMessages(groupId: String): List<GroupChatMessage> {
        val raw = prefs.getString(KEY_MESSAGES_PREFIX + groupId, null)
            ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<GroupChatMessage>>(raw)
        }.getOrDefault(emptyList())
            .sortedWith(compareBy({ it.createdAtMs }, { it.seq }))
    }

    @Synchronized
    fun saveMessages(groupId: String, messages: List<GroupChatMessage>) {
        val trimmed = messages
            .sortedWith(compareBy({ it.createdAtMs }, { it.seq }))
            .takeLast(MAX_MESSAGES_PER_GROUP)
        // 同步落盘（commit 而非 apply）：消息本体（含自己发的
        // clientId 标记）是通知去重与发送方排除的依据，
        // apply 的异步写在确认后立刻更新版本/进程被杀时
        // 可能没落盘，升级后旧消息会被当新消息重复提醒。
        prefs.edit()
            .putString(
                KEY_MESSAGES_PREFIX + groupId,
                json.encodeToString(trimmed),
            )
            .commit()
    }

    /**
     * 合并服务器拉到的消息：按 id/clientId 去重，自己 pending
     * 的消息被服务器版本确认后转 sent（不重复显示两条）。
     * 返回合并后的全量列表。
     */
    @Synchronized
    fun mergeIncoming(
        groupId: String,
        incoming: List<GroupChatMessage>,
        myDeviceId: String? = null,
    ): List<GroupChatMessage> {
        if (incoming.isEmpty()) return loadMessages(groupId)
        val current = loadMessages(groupId).toMutableList()
        for (message in incoming) {
            val index = current.indexOfFirst {
                it.id == message.id ||
                    (message.clientId != null &&
                        it.clientId == message.clientId) ||
                    // relay 不回 clientId 时，自己刚发的消息拉回来
                    // 会成第二条：同发送方+同文本+时间接近按同一条对齐。
                    (myDeviceId != null &&
                        message.senderDeviceId == myDeviceId &&
                        it.clientId != null &&
                        it.text == message.text &&
                        kotlin.math.abs(
                            it.createdAtMs - message.createdAtMs,
                        ) < 10 * 60 * 1000L)
            }
            if (index >= 0) {
                val old = current[index]
                current[index] = message.copy(
                    clientId = message.clientId ?: old.clientId,
                    state = ChatSendState.SENT,
                    recipientCount = message.recipientCount
                        ?: old.recipientCount,
                    readCount = message.readCount ?: old.readCount,
                    readByDeviceIds = message.readByDeviceIds
                        .ifEmpty { old.readByDeviceIds },
                )
            } else {
                current += message
            }
        }
        saveMessages(groupId, current)
        return loadMessages(groupId)
    }

    @Synchronized
    fun upsertLocal(message: GroupChatMessage): List<GroupChatMessage> {
        val current = loadMessages(message.groupId).toMutableList()
        val index = current.indexOfFirst {
            it.id == message.id ||
                (message.clientId != null && it.clientId == message.clientId)
        }
        if (index >= 0) current[index] = message else current += message
        saveMessages(message.groupId, current)
        return loadMessages(message.groupId)
    }

    fun cursor(groupId: String): Long =
        prefs.getLong(KEY_CURSOR_PREFIX + groupId, 0L)

    fun saveCursor(groupId: String, cursor: Long) {
        if (cursor != cursor(groupId)) {
            // 同步落盘：游标丢失会让升级后整段重拉、旧消息
            // 有机会被误判为新消息重复提醒。
            prefs.edit().putLong(KEY_CURSOR_PREFIX + groupId, cursor)
                .commit()
        }
    }

    fun readSeq(groupId: String): Long =
        prefs.getLong(KEY_READ_PREFIX + groupId, 0L)

    /**
     * 打开会话即已读：水位推进到当前最大 seq。同步落盘
     * （commit）：确认消除后立刻更新版本/进程被杀也不丢
     * 已读记录，升级后不再重复提醒同一批消息。存储名与
     * 键名跨版本保持不变（见 companion），升级直接继承。
     */
    @Synchronized
    fun markRead(groupId: String) {
        val maxSeq = loadMessages(groupId).maxOfOrNull { it.seq } ?: 0L
        if (maxSeq > readSeq(groupId)) {
            prefs.edit().putLong(KEY_READ_PREFIX + groupId, maxSeq)
                .commit()
        }
    }

    /**
     * 本机存过消息的群组 id（历史记录页枚举用）：从消息键名
     * 还原，不依赖当前群组列表——已退出群组的历史消息也
     * 能在记录里查到。只读键名，不改任何存储口径。
     */
    fun knownGroupIds(): List<String> = prefs.all.keys
        .filter { it.startsWith(KEY_MESSAGES_PREFIX) }
        .map { it.removePrefix(KEY_MESSAGES_PREFIX) }
        .filter { it.isNotBlank() }
        .sorted()

    /** 未读数：只算接收端收到的他人消息，自己发的不计。 */
    fun unreadCount(groupId: String, myDeviceId: String?): Int =
        GroupChatUnread.count(
            loadMessages(groupId), readSeq(groupId), myDeviceId,
        )

    private companion object {
        // 存储名/键名跨版本冻结：改名等于丢弃已读水位与
        // 消息记录，升级后已确认消除的提醒会全部复活。
        const val PREFS_NAME = "interop_group_chat"
        const val KEY_MESSAGES_PREFIX = "chat_messages_"
        const val KEY_CURSOR_PREFIX = "chat_cursor_"
        const val KEY_READ_PREFIX = "chat_read_seq_"
        const val MAX_MESSAGES_PER_GROUP = 500
    }
}

/**
 * 群聊同步：一轮增量拉取（翻页到 hasMore 为假或游标不动），
 * 合并落盘并推进游标。入口卡与会话页共用；失败返回中文原因，
 * 不清本机已有消息。
 *
 * 新消息通知：非会话打开期间（[GroupChatSync.syncGroup] 的
 * ackRead=false，如 WS 群聊提示/群组页同步）真有新到的他人
 * 消息时弹一条群聊通知（通知设置「群聊新消息」关后不弹，
 * 见 CategoryNotifiers）。去重靠合并前已存消息 id 集合：
 * includeUnread 重投的旧未读已在本地，不重复弹；首次拉取
 * （游标为 0）只建基线不弹，避免历史消息一次刷屏。
 */
object GroupChatSync {

    private const val MAX_PAGES = 10

    /**
     * 当前正在查看会话的群（会话页登记/注销）。查看期间任何
     * 一路同步都按已读处理：ack + 不弹通知，防人正看着还被
     * 入口/选群列表的后台同步提醒、未读徽标反复出现。
     */
    @Volatile
    var viewingGroupId: String? = null

    /**
     * 同步一群：since 游标增量拉取翻页合并。[ackRead] 为 true
     * 时（会话打开期间）同步后标已读并 POST ack upToSeq，
     * relay 停重投未读；入口/群组页同步传 false 保未读数，
     * 但正在查看的群（[viewingGroupId]）一律按已读。
     */
    suspend fun syncGroup(
        context: Context,
        groupId: String,
        ackRead: Boolean = false,
    ): GroupChatResult<List<GroupChatMessage>> {
        // 轮询同步（5s/30s/WS 提示都走这里）：429 冷却期
        // 本地拦截不发网络，额度留给登录/发送。用户主动
        // 发送走 GroupChatClient.send，不受此门影响。
        val waitMs = BillingHttp.rateLimitWaitMs()
        if (waitMs > 0L) {
            val waitSeconds = ((waitMs + 999L) / 1000L).toInt()
            return GroupChatResult.Failed(
                L10n.tp(L10n.t("操作太频繁，请等 "), (waitSeconds), L10n.t(" 秒后再试")),
            )
        }
        val appContext = context.applicationContext
        val client = GroupChatClient(appContext)
        val store = GroupChatStore(appContext)
        var since = store.cursor(groupId)
        // 通知去重基线：合并前已存 id/clientId + 已读水位 +
        // 首次拉取标记。水位以内的消息是已确认消除的，
        // 哪怕本机消息列表被裁剪/升级后重拉，也不再提醒；
        // 自己发的（clientId/发送设备命中）永不提醒发送方，
        // 只有接收端提醒收到了几条。
        val known = store.loadMessages(groupId)
        val knownIds = known.flatMap {
            listOfNotNull(it.id, it.clientId)
        }.toSet()
        val readSeqAtStart = store.readSeq(groupId)
        val firstPull = since <= 0L
        val freshFromOthers = mutableListOf<GroupChatMessage>()
        var failure: String? = null
        var pages = 0
        while (pages < MAX_PAGES) {
            pages += 1
            when (val result = client.pull(groupId, since)) {
                is GroupChatResult.Success -> {
                    val page = result.data
                    val myId = client.myDeviceId()
                    freshFromOthers += page.messages.filter {
                        it.id !in knownIds &&
                            it.clientId !in knownIds &&
                            it.seq > readSeqAtStart &&
                            !it.isMine(myId) &&
                            it.state == ChatSendState.SENT
                    }
                    store.mergeIncoming(
                        groupId, page.messages, myId,
                    )
                    val next = page.nextAfter
                        ?: page.messages.maxOfOrNull { it.seq }
                    val advanced = next != null && next != since
                    if (advanced) {
                        since = next
                        store.saveCursor(groupId, since)
                    }
                    // 游标不动或没有更多：本轮结束（includeUnread
                    // 重投的未 ack 消息已合并，ack 后不再来）。
                    if (!page.hasMore || !advanced) break
                }
                is GroupChatResult.Failed -> {
                    failure = result.message
                    break
                }
            }
        }
        // 正在查看该群时，后台同步也按已读：清未读、ack、
        // 撤通知；查看后徽标清零不再提示。同步中途失败
        // （如翻页第二页断网）时已合并落盘的那批消息用户
        // 正在看，同样必须标已读——只在全成功时标，会让
        // 这批消息在离开会话后以未读徽标复活。ack 失败
        // 无妨：本机水位已落盘，relay 重投被水位挡住，
        // 下一轮查看同步再 ack。
        val effectiveAckRead = ackRead || viewingGroupId == groupId
        if (effectiveAckRead) {
            store.markRead(groupId)
            CategoryNotifiers.cancelGroupChat(appContext, groupId)
            val upToSeq = store.loadMessages(groupId)
                .maxOfOrNull { it.seq } ?: 0L
            client.ack(groupId, upToSeq)
        }
        // 群聊新消息通知：会话打开期间不弹（人就在看），
        // 首次拉取只建基线不弹；开关拦截在 CategoryNotifiers。
        // 通知前按当前已读水位复筛（不用同步开始时快照）：
        // 同步途中用户已进会话看过并离开，水位已推进，
        // 这批消息不得在查看后补弹通知/复活未读提醒。
        val stillUnread = if (effectiveAckRead) {
            emptyList()
        } else {
            val currentReadSeq = store.readSeq(groupId)
            freshFromOthers.filter { it.seq > currentReadSeq }
        }
        if (!effectiveAckRead && !firstPull && failure == null &&
            stillUnread.isNotEmpty()
        ) {
            val latest = stillUnread.maxWithOrNull(
                compareBy({ it.seq }, { it.createdAtMs }),
            )
            val unreadNow = store.unreadCount(
                groupId, client.myDeviceId(),
            )
            if (latest != null && unreadNow > 0) {
                CategoryNotifiers.notifyGroupChat(
                    context = appContext,
                    groupId = groupId,
                    senderName = latest.senderName,
                    text = latest.text,
                    unreadCount = unreadNow,
                )
            }
        }
        return if (failure != null) {
            GroupChatResult.Failed(failure)
        } else {
            GroupChatResult.Success(store.loadMessages(groupId))
        }
    }
}
