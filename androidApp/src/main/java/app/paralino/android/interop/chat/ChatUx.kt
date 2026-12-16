package app.paralino.android.interop.chat

import app.paralino.android.utils.L10n

import android.content.Context

/**
 * 群聊体验优化的本机数据层（任务 F，借鉴热门聊天软件）：
 * 群组与好友置顶、快捷回复短语、消息搜索、已读回执文案。
 * 全部本机实现，不新增服务器接口：置顶与快捷语只存应用
 * 私有 SharedPreferences，换机不跟随（与出圈警报铃同口径）；
 * 搜索只搜本机已存消息；已读回执复用 relay 已有的
 * recipientCount、readCount 与发送方专属 readBy 名单。
 */

/** 置顶排序纯逻辑：置顶项按置顶先后排前，其余保持原序。 */
object ChatPinning {

    fun <T> pinnedFirst(
        items: List<T>,
        pinnedIds: List<String>,
        idOf: (T) -> String,
    ): List<T> {
        if (pinnedIds.isEmpty()) return items
        val rank = pinnedIds.withIndex().associate { it.value to it.index }
        return items.sortedBy { rank[idOf(it)] ?: Int.MAX_VALUE }
    }

    /** 点一次置顶、再点取消；新置顶排在置顶区最前。 */
    fun toggle(pinnedIds: List<String>, id: String): List<String> =
        if (id in pinnedIds) {
            pinnedIds - id
        } else {
            listOf(id) + pinnedIds
        }
}

/**
 * 置顶存储：群组按 groupId、好友按 accountId 记，只影响
 * 本机列表顺序，不改服务器上的群组与好友关系。已退出群组
 * 或已删除好友的旧 id 留着无害，列表里没有就不显示。
 */
class ChatPinStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun pinnedGroups(): List<String> = load(KEY_PINNED_GROUPS)

    fun pinnedFriends(): List<String> = load(KEY_PINNED_FRIENDS)

    /** 切换群组置顶，返回切换后的置顶顺序。 */
    fun toggleGroup(groupId: String): List<String> =
        save(KEY_PINNED_GROUPS, ChatPinning.toggle(pinnedGroups(), groupId))

    /** 切换好友置顶，返回切换后的置顶顺序。 */
    fun toggleFriend(accountId: String): List<String> =
        save(KEY_PINNED_FRIENDS, ChatPinning.toggle(pinnedFriends(), accountId))

    private fun load(key: String): List<String> =
        prefs.getString(key, null)
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()

    private fun save(key: String, ids: List<String>): List<String> {
        prefs.edit().putString(key, ids.joinToString("\n")).apply()
        return ids
    }

    private companion object {
        const val PREFS_NAME = "interop_chat_ux"
        const val KEY_PINNED_GROUPS = "pinned_groups"
        const val KEY_PINNED_FRIENDS = "pinned_friends"
    }
}

/** 群聊消息搜索纯逻辑：只搜本机已存消息的正文与发送人。 */
object ChatSearch {

    fun filter(
        messages: List<GroupChatMessage>,
        query: String,
    ): List<GroupChatMessage> {
        val keyword = query.trim()
        if (keyword.isEmpty()) return messages
        return messages.filter {
            it.text.contains(keyword, ignoreCase = true) ||
                it.senderName.contains(keyword, ignoreCase = true)
        }
    }
}

/**
 * 已读回执文案纯逻辑（发送方视角）：recipientCount 是
 * 发送时服务器记下的收件人数，readCount 是已 ack 人数。
 * 旧服务器或旧消息没有这两个数时只说已发送，不编造人数。
 */
object ReadReceiptText {

    /** 气泡下方一行小字；返回 null 表示不显示回执部分。 */
    fun summary(recipientCount: Int?, readCount: Int?): String? = when {
        recipientCount == null -> L10n.t("已发送")
        recipientCount <= 0 -> L10n.t("已存入信箱，群里只有你，没人能收到")
        (readCount ?: 0) >= recipientCount ->
            L10n.tp(L10n.t("全部已读（"), (recipientCount), L10n.t(" 人）"))
        (readCount ?: 0) <= 0 ->
            L10n.tp(L10n.t("已发送 · 还没人看（共 "), (recipientCount), L10n.t(" 人）"))
        else -> L10n.tp(L10n.t("已发送 · "), (readCount), "/", (recipientCount), L10n.t(" 人已读"))
    }

    /**
     * 点开自己消息的详情：已读名单能对上成员名字就列名字，
     * 对不上（对方换设备、旧版本）只报人数，不猜是谁。
     */
    fun detail(
        recipientCount: Int?,
        readCount: Int?,
        readByNames: List<String>,
    ): String {
        val head = summary(recipientCount, readCount) ?: L10n.t("已发送")
        val names = readByNames.filter { it.isNotBlank() }.distinct()
        return when {
            names.isEmpty() -> head
            else -> head + L10n.t("\n已读：") + names.joinToString("、")
        }
    }
}

/** 快捷回复短语纯逻辑：清洗、去重、封顶。 */
object QuickReplies {

    val DEFAULTS: List<String> = listOf(
        L10n.t("好的，知道了"),
        L10n.t("我到家了"),
        L10n.t("路上注意安全"),
        L10n.t("等我一下，马上回"),
        L10n.t("收到，谢谢"),
        L10n.t("今天有点忙，晚点聊"),
    )

    const val MAX_PHRASES = 16
    const val MAX_PHRASE_LENGTH = 60

    fun sanitize(phrases: List<String>): List<String> = phrases
        .map { it.trim().take(MAX_PHRASE_LENGTH) }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_PHRASES)

    /** 新增一条：重复或已满返回 null，调用方明示原因。 */
    fun added(current: List<String>, phrase: String): List<String>? {
        val cleaned = phrase.trim().take(MAX_PHRASE_LENGTH)
        if (cleaned.isEmpty() || cleaned in current) return null
        if (current.size >= MAX_PHRASES) return null
        return current + cleaned
    }
}

/**
 * 快捷回复存储：没改过用默认短语；主人增删后整表落盘，
 * 恢复默认即清掉本机表。点短语直接发送（会话页明示）。
 */
class QuickReplyStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun phrases(): List<String> {
        val raw = prefs.getString(KEY_PHRASES, null) ?: return QuickReplies.DEFAULTS
        return QuickReplies.sanitize(raw.split("\n"))
    }

    /** 新增短语；成功返回新表，重复或已满返回 null。 */
    fun add(phrase: String): List<String>? {
        val next = QuickReplies.added(phrases(), phrase) ?: return null
        save(next)
        return next
    }

    fun remove(phrase: String): List<String> {
        val next = phrases() - phrase
        save(next)
        return next
    }

    fun reset(): List<String> {
        prefs.edit().remove(KEY_PHRASES).apply()
        return QuickReplies.DEFAULTS
    }

    private fun save(phrases: List<String>) {
        prefs.edit()
            .putString(KEY_PHRASES, phrases.joinToString("\n"))
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "interop_chat_ux"
        const val KEY_PHRASES = "quick_replies"
    }
}
