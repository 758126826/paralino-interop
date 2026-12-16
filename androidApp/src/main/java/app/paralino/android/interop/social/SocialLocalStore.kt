package app.paralino.android.interop.social

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 社交专区本机数据（合同：Pin/favorite/draft: client local）。
 * 全部只存应用私有 SharedPreferences，换机不跟随、不上服务器：
 * - 会话置顶：聊天列表里好友会话置顶顺序；
 * - 消息置顶：某个会话/群聊里置顶的消息 id（顶部置顶条展示）；
 * - 收藏：消息/动态摘要快照（原文删了本机快照还在，明示本机）；
 * - 草稿：发帖/评论/私聊/频道帖/视频标题未发先存，回来接着写。
 */
class SocialLocalStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---------------- 会话置顶（聊天列表） ----------------

    fun pinnedConversations(): List<String> = loadIds(KEY_PINNED_CONVERSATIONS)

    fun toggleConversationPin(peerAccountId: String): List<String> =
        saveIds(
            KEY_PINNED_CONVERSATIONS,
            toggle(pinnedConversations(), peerAccountId),
        )

    // ---------------- 消息置顶（会话内） ----------------

    /** conversationKey 例：dm:<accountId>、group:<groupId>、channel:<id>。 */
    fun pinnedMessages(conversationKey: String): List<String> =
        loadIds(KEY_PINNED_MESSAGES_PREFIX + conversationKey)

    fun isMessagePinned(conversationKey: String, messageId: String): Boolean =
        messageId in pinnedMessages(conversationKey)

    fun toggleMessagePin(
        conversationKey: String,
        messageId: String,
    ): List<String> = saveIds(
        KEY_PINNED_MESSAGES_PREFIX + conversationKey,
        toggle(pinnedMessages(conversationKey), messageId),
    )

    // ---------------- 收藏 ----------------

    fun favorites(): List<SocialFavorite> {
        val raw = prefs.getString(KEY_FAVORITES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                SocialFavorite(
                    id = obj.optString("id").takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null,
                    kind = obj.optString("kind"),
                    title = obj.optString("title"),
                    body = obj.optString("body"),
                    savedAtMs = obj.optLong("savedAtMs"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun isFavorite(id: String): Boolean = favorites().any { it.id == id }

    /** 收藏/取消收藏切换，返回切换后是否已收藏。 */
    fun toggleFavorite(favorite: SocialFavorite): Boolean {
        val current = favorites()
        val exists = current.any { it.id == favorite.id }
        val next = if (exists) {
            current.filterNot { it.id == favorite.id }
        } else {
            listOf(favorite) + current
        }
        saveFavorites(next)
        return !exists
    }

    fun removeFavorite(id: String) {
        saveFavorites(favorites().filterNot { it.id == id })
    }

    private fun saveFavorites(list: List<SocialFavorite>) {
        val array = JSONArray()
        list.take(MAX_FAVORITES).forEach { favorite ->
            array.put(
                JSONObject()
                    .put("id", favorite.id)
                    .put("kind", favorite.kind)
                    .put("title", favorite.title)
                    .put("body", favorite.body)
                    .put("savedAtMs", favorite.savedAtMs),
            )
        }
        prefs.edit().putString(KEY_FAVORITES, array.toString()).apply()
    }

    // ---------------- 草稿 ----------------

    /** draftKey 例：post、comment:<postId>、dm:<accountId>、channel:<id>、video。 */
    fun draft(draftKey: String): String =
        prefs.getString(KEY_DRAFT_PREFIX + draftKey, null).orEmpty()

    fun saveDraft(draftKey: String, text: String) {
        val editor = prefs.edit()
        if (text.isBlank()) {
            editor.remove(KEY_DRAFT_PREFIX + draftKey)
        } else {
            editor.putString(KEY_DRAFT_PREFIX + draftKey, text)
        }
        editor.apply()
    }

    fun clearDraft(draftKey: String) = saveDraft(draftKey, "")

    /** 全部草稿（「我」页草稿箱）：key 到正文，按 key 排序稳定展示。 */
    fun allDrafts(): List<Pair<String, String>> =
        prefs.all.entries
            .filter { (key, value) ->
                key.startsWith(KEY_DRAFT_PREFIX) &&
                    value is String && value.isNotBlank()
            }
            .map { (key, value) ->
                key.removePrefix(KEY_DRAFT_PREFIX) to (value as String)
            }
            .sortedBy { it.first }

    // ---------------- 搜索历史（本机） ----------------

    fun searchHistory(): List<String> = loadIds(KEY_SEARCH_HISTORY)

    fun addSearchHistory(keyword: String): List<String> {
        val word = keyword.trim().take(60)
        if (word.isBlank()) return searchHistory()
        return saveIds(
            KEY_SEARCH_HISTORY,
            (listOf(word) + searchHistory().filterNot { it == word })
                .take(MAX_SEARCH_HISTORY),
        )
    }

    fun clearSearchHistory(): List<String> =
        saveIds(KEY_SEARCH_HISTORY, emptyList())

    // ---------------- 视频播放偏好（第5轮，本机记忆） ----------------

    /** 倍速（0.5/1/1.5/2），下次打开短视频还用这个速度。 */
    fun videoSpeed(): Float =
        prefs.getFloat(KEY_VIDEO_SPEED, 1f).coerceIn(0.5f, 2f)

    fun saveVideoSpeed(speed: Float) {
        prefs.edit().putFloat(KEY_VIDEO_SPEED, speed.coerceIn(0.5f, 2f))
            .apply()
    }

    /** 静音记忆：上次静音了，下次打开还是静音。 */
    fun videoMuted(): Boolean = prefs.getBoolean(KEY_VIDEO_MUTED, false)

    fun saveVideoMuted(muted: Boolean) {
        prefs.edit().putBoolean(KEY_VIDEO_MUTED, muted).apply()
    }

    // ---------------- 内部 ----------------

    private fun loadIds(key: String): List<String> =
        prefs.getString(key, null)
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()

    private fun saveIds(key: String, ids: List<String>): List<String> {
        prefs.edit().putString(key, ids.joinToString("\n")).apply()
        return ids
    }

    private fun toggle(ids: List<String>, id: String): List<String> =
        if (id in ids) ids - id else listOf(id) + ids

    private companion object {
        const val PREFS_NAME = "interop_social_local"
        const val KEY_PINNED_CONVERSATIONS = "pinned_conversations"
        const val KEY_PINNED_MESSAGES_PREFIX = "pinned_messages:"
        const val KEY_FAVORITES = "favorites"
        const val KEY_DRAFT_PREFIX = "draft:"
        const val MAX_FAVORITES = 500
        const val KEY_SEARCH_HISTORY = "search_history"
        const val MAX_SEARCH_HISTORY = 12
        const val KEY_VIDEO_SPEED = "video_speed"
        const val KEY_VIDEO_MUTED = "video_muted"
    }
}

/** 一条本机收藏快照。kind：dm/group/post/channel/video。 */
data class SocialFavorite(
    val id: String,
    val kind: String,
    val title: String,
    val body: String,
    val savedAtMs: Long = System.currentTimeMillis(),
)
