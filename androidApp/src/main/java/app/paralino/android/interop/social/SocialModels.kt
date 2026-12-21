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
    /** 个人页置顶（作者自己置顶，最多 3 条）；频道帖为频道置顶。 */
    val pinned: Boolean = false,
    /** 动态投票（第4轮）；null = 没有投票。 */
    val poll: SocialPoll? = null,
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
    /** 个人主页背景图（第5轮）；null = 没设置。 */
    val coverUrl: String? = null,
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
    /** 文件预览信息（第5轮）：大小/类型，旧服务器为 null。 */
    val fileSize: Long? = null,
    val fileMime: String? = null,
    /** 语音转文字未开通时为 "not_enabled"，明示不假装。 */
    val transcriptStatus: String? = null,
    val voiceUrl: String? = null,
    val voiceMs: Long? = null,
    val sticker: String? = null,
    /** 引用回复指向的消息摘要；null = 不是引用回复。 */
    val quote: DmQuote? = null,
    /** 分享到私信的动态/视频卡片；null = 普通消息。 */
    val shared: DmSharedCard? = null,
    /** 已撤回（内容已被服务器删除，只剩占位）。 */
    val recalled: Boolean = false,
    /** 端到端加密文字（服务器只透传密文）；解密后 text 回填。 */
    val e2e: Boolean = false,
    val ciphertext: String? = null,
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
    /** 第4轮：owner / admin / member / none。 */
    val myRole: String = "none",
    val admins: List<SocialUser> = emptyList(),
    /** 我被禁言（管理员也不能发帖）。 */
    val mutedMe: Boolean = false,
    /** 频道主/管理员且未被禁言。 */
    val canPost: Boolean = false,
    val pinnedPostId: String? = null,
) {
    val isOwnerOrAdmin: Boolean
        get() = myRole == "owner" || myRole == "admin"
}

/** 频道成员（成员管理用，只有频道主/管理员能拉）。 */
data class ChannelMember(
    val accountId: String,
    val name: String,
    val role: String,
    val muted: Boolean = false,
)

/** 频道动态一页 + 置顶消息（单独回，顶部置顶条显示）。 */
data class ChannelPostsPage(
    val channel: SocialChannel?,
    val posts: List<SocialPost>,
    val pinnedPost: SocialPost?,
)

/** 短视频可见范围：发布默认公开；作者发布后可改。 */
enum class VideoVisibility(val wire: String) {
    PUBLIC("public"),
    FRIENDS("friends"),
    PRIVATE("private"),
    HIDDEN("hidden"),
    ;

    val label: String
        get() = when (this) {
            PUBLIC -> L10n.t("公开")
            FRIENDS -> L10n.t("好友可见")
            PRIVATE -> L10n.t("仅自己可见")
            HIDDEN -> L10n.t("隐藏")
        }

    val detail: String
        get() = when (this) {
            PUBLIC -> L10n.t("所有登录用户都能看")
            FRIENDS -> L10n.t("只有好友和你自己能看")
            PRIVATE -> L10n.t("只有你自己能看")
            HIDDEN -> L10n.t("不在公开和好友列表里显示，只有你自己能看")
        }

    companion object {
        fun fromWire(value: String?): VideoVisibility = when (value) {
            "friends" -> FRIENDS
            "private" -> PRIVATE
            "hidden" -> HIDDEN
            else -> PUBLIC
        }
    }
}

/** 一条短视频（抖音式竖屏流）。 */
data class SocialVideo(
    val id: String,
    val authorId: String,
    val authorName: String,
    val caption: String,
    val videoUrl: String?,
    val visibility: VideoVisibility = VideoVisibility.PUBLIC,
    val likeCount: Int = 0,
    val liked: Boolean = false,
    val commentCount: Int = 0,
    /** 封面图（发布时自动截第一帧上传）；null = 无封面。 */
    val coverUrl: String? = null,
    /** 转码后的播放地址（优先 720/480 档）；null = 用 videoUrl 原片。 */
    val playbackUrl: String? = null,
    val transcodeStatus: String? = null,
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

/** 动态投票一个选项。 */
data class PollOption(val text: String, val count: Int = 0)

/** 动态投票：每人一票，可改票；closed 后不能再投。 */
data class SocialPoll(
    val options: List<PollOption>,
    val totalVotes: Int = 0,
    val myVote: Int? = null,
    val endsAtMs: Long? = null,
    val closed: Boolean = false,
)

/** 视频合集（第4轮）：把看得到的视频收进一个合集连着看。 */
data class VideoCollection(
    val id: String,
    val ownerId: String,
    val ownerName: String = "",
    val title: String,
    val desc: String = "",
    val videoCount: Int = 0,
    val coverUrl: String? = null,
    val mine: Boolean = false,
    val videos: List<SocialVideo> = emptyList(),
)

/** 好友分组（第4轮，服务器同步，只有自己能看到）。 */
data class FriendGroup(
    val id: String,
    val name: String,
    val memberIds: List<String> = emptyList(),
)

/** 定时私信（第4轮）：到点服务器自动发出。 */
/** 服务器草稿（第5轮）：多份、换机还在、可定时发布。 */
data class SocialDraft(
    val id: String,
    val text: String,
    val visibility: PostVisibility = PostVisibility.FRIENDS,
    val publishAtMs: Long? = null,
    /** draft / scheduled / published / failed */
    val status: String = "draft",
    val postId: String? = null,
    val updatedAtMs: Long? = null,
)

/** 个人主页信息（第5轮）：背景图 + 计数。 */
data class SocialProfileInfo(
    val user: SocialUser,
    val coverUrl: String? = null,
    val postCount: Int = 0,
    val videoCount: Int = 0,
    val followerCount: Int = 0,
    val followingCount: Int = 0,
)

/** 消息搜索结果一条（第5轮）。 */
data class DmSearchHit(
    val message: DmMessage,
    val peerAccountId: String,
    val peerName: String,
)

data class ScheduledDm(
    val id: String,
    val toAccountId: String,
    val text: String? = null,
    val sticker: String? = null,
    val sendAtMs: Long,
    val status: String = "pending",
)

/** 直播间（大修复A-5，WebRTC 一对多）。 */
data class LiveRoom(
    val roomId: String,
    val title: String,
    val hostAccountId: String,
    val hostName: String,
    val viewerCount: Int = 0,
    val startedAtMs: Long? = null,
    val coverUrl: String? = null,
)

/** 直播信令一条（offer/answer/ice/join/leave/end/chat）。 */
data class LiveSignal(
    val seq: Long,
    val fromAccountId: String,
    val fromName: String = "",
    val toAccountId: String? = null,
    val type: String,
    /** JSON 字符串（SDP/ICE/聊天内容），原样透传。 */
    val payload: String = "",
)

data class LiveSignalPage(
    val signals: List<LiveSignal>,
    val nextSeq: Long,
    val viewerCount: Int? = null,
    val ended: Boolean = false,
)


/** @我的通知（动态/评论/视频评论/频道里 @到我）。 */
data class SocialMention(
    val id: String,
    val kind: String,
    val targetId: String? = null,
    val channelId: String? = null,
    /**
     * 服务器给的深链（修复轮9，如 mylove://post/<id>、
     * mylove://video/<id>、mylove://channel/<id>、
     * mylove://dm/<accountId>）；有它优先按它跳转，
     * 没有再按 kind/targetId 兜底（旧服务器兼容）。
     */
    val deepLink: String? = null,
    val fromAccountId: String = "",
    val fromName: String = "",
    val snippet: String = "",
    val read: Boolean = false,
    val createdAtMs: Long? = null,
)

data class SocialMentionPage(
    val mentions: List<SocialMention>,
    val unreadCount: Int = 0,
    val nextCursor: String? = null,
)
