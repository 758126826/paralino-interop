package app.paralino.android.interop.social

import app.paralino.android.utils.L10n

/**
 * 社交 + IM 数据模型（合同 SOCIAL_IM_CONTRACT.md）。
 * 与家人互通完全分开的社交专区：朋友圈动态、好友 1v1、
 * 频道、短视频。字段解析在 [SocialClient] 容忍别名与
 * 缺失，服务器少回字段时 UI 降级展示、不崩。
 */

/** 动态可见范围：friends=好友可见（默认），public=所有登录用户。 */
enum class PostVisibility(val wire: String) {
    FRIENDS("friends"),
    PUBLIC("public"),
    ;

    val label: String
        get() = when (this) {
            FRIENDS -> L10n.t("好友可见")
            PUBLIC -> L10n.t("公开")
        }

    companion object {
        fun fromWire(value: String?): PostVisibility =
            if (value == "public") PUBLIC else FRIENDS
    }
}

/** 一条朋友圈动态（评论也是 post，replyTo 指向原动态）。 */
data class SocialPost(
    val id: String,
    val authorId: String,
    val authorName: String,
    val text: String,
    val imageUrl: String? = null,
    /** 九宫格多图（≤9）；旧服务器只有 imageUrl 时为单图列表。 */
    val imageUrls: List<String> = emptyList(),
    val visibility: PostVisibility = PostVisibility.FRIENDS,
    val likeCount: Int = 0,
    val liked: Boolean = false,
    val commentCount: Int = 0,
    val repostCount: Int = 0,
    /** 转发指向的原动态 id；原动态对象随附时在 [repostOfPost]。 */
    val repostOfId: String? = null,
    val repostOfPost: SocialPost? = null,
    val replyTo: String? = null,
    val hashtags: List<String> = emptyList(),
    val mentions: List<String> = emptyList(),
    /** 个人页置顶（作者自己置顶，最多 3 条）。 */
    val pinned: Boolean = false,
    val createdAtMs: Long? = null,
)

/** 动态流一页；nextCursor 为 null 表示没有更多。 */
data class SocialFeedPage(
    val posts: List<SocialPost>,
    val nextCursor: String?,
)

/** 动态详情：原动态 + 评论列表。 */
data class SocialPostDetail(
    val post: SocialPost,
    val comments: List<SocialPost>,
)

/** 搜索命中的用户（脱敏标识 masked 由服务器给）。 */
data class SocialUser(
    val accountId: String,
    val nickname: String,
    val masked: String? = null,
    /** 我给对方设置的备注（服务器同步，只有我能看到）。 */
    val remark: String? = null,
) {
    val displayName: String get() = remark?.takeIf { it.isNotBlank() } ?: nickname
}

data class SocialSearchResult(
    val users: List<SocialUser>,
    val posts: List<SocialPost>,
)

/** 好友 1v1 消息：文字/图片/文件/语音/贴纸任一或组合。 */
data class DmMessage(
    val id: String,
    val fromAccountId: String,
    val toAccountId: String,
    val text: String? = null,
    val imageUrl: String? = null,
    val fileName: String? = null,
    val fileUrl: String? = null,
    val voiceUrl: String? = null,
    val voiceMs: Long? = null,
    val sticker: String? = null,
    /** 引用回复指向的消息摘要；null = 不是引用回复。 */
    val quote: DmQuote? = null,
    /** 分享到私信的动态/视频卡片；null = 普通消息。 */
    val shared: DmSharedCard? = null,
    /** 已撤回（内容已被服务器删除，只剩占位）。 */
    val recalled: Boolean = false,
    /** 对方已读时间；null = 对方还没看（自己发的才展示）。 */
    val readAtMs: Long? = null,
    val createdAtMs: Long? = null,
) {
    fun isMine(myAccountId: String?): Boolean =
        myAccountId != null && fromAccountId == myAccountId

    /** 收藏/置顶条里的一行摘要。 */
    val summary: String
        get() = when {
            recalled -> L10n.t("[已撤回的消息]")
            shared != null -> when {
                !shared.available -> L10n.t("[分享的内容已不可见]")
                shared.type == "video" -> L10n.t("[分享的短视频]")
                else -> L10n.t("[分享的动态]")
            }
            !text.isNullOrBlank() -> text
            !sticker.isNullOrBlank() -> sticker
            imageUrl != null -> L10n.t("[图片]")
            voiceUrl != null -> L10n.t("[语音]")
            fileName != null -> L10n.tp(L10n.t("[文件] "), fileName)
            else -> L10n.t("[消息]")
        }
}

/** 引用回复里被引用消息的摘要。 */
data class DmQuote(
    val id: String,
    val fromAccountId: String?,
    val text: String?,
    val recalled: Boolean = false,
    val hasMedia: Boolean = false,
)

data class DmPage(
    val messages: List<DmMessage>,
    val nextCursor: String?,
)

/** 频道（Telegram 式：频道主发帖，订阅者看）。 */
data class SocialChannel(
    val id: String,
    val name: String,
    val desc: String = "",
    val isPublic: Boolean = true,
    val ownerId: String? = null,
    val ownerName: String? = null,
    val subscribed: Boolean = false,
    val subscriberCount: Int? = null,
    val createdAtMs: Long? = null,
)

/** 一条短视频（抖音式竖屏流）。 */
data class SocialVideo(
    val id: String,
    val authorId: String,
    val authorName: String,
    val caption: String,
    val videoUrl: String?,
    val visibility: PostVisibility = PostVisibility.FRIENDS,
    val likeCount: Int = 0,
    val liked: Boolean = false,
    val commentCount: Int = 0,
    /** 封面图（发布时自动截第一帧上传）；null = 无封面。 */
    val coverUrl: String? = null,
    val durationMs: Long? = null,
    val sizeBytes: Long? = null,
    val createdAtMs: Long? = null,
)

data class SocialVideoPage(
    val videos: List<SocialVideo>,
    val nextCursor: String?,
)

/** 短视频评论。 */
data class VideoComment(
    val id: String,
    val authorId: String,
    val authorName: String,
    val text: String,
    val createdAtMs: Long? = null,
)

sealed interface SocialResult<out T> {
    data class Success<T>(val data: T) : SocialResult<T>
    data class Failed(val message: String) : SocialResult<Nothing>
}

/** 私信里的分享卡片（动态/短视频）。available=false 时只显占位。 */
data class DmSharedCard(
    val type: String,
    val id: String,
    val available: Boolean = true,
    val authorName: String? = null,
    val text: String? = null,
    val imageUrl: String? = null,
    val coverUrl: String? = null,
)

/** 会话偏好（服务器同步）：免打扰 / 删除会话隐藏。 */
data class ConvPref(
    val peerAccountId: String,
    val muted: Boolean = false,
    val hidden: Boolean = false,
)

/** 热门话题榜一条。 */
data class HotTopic(val tag: String, val count: Int)
