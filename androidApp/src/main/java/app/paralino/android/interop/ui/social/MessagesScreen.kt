package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.friend.FriendList
import app.paralino.android.interop.friend.FriendPeer
import app.paralino.android.interop.friend.FriendRelationship
import app.paralino.android.interop.friend.FriendResult
import app.paralino.android.interop.social.DmSearchHit
import app.paralino.android.interop.social.FriendGroup
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.android.interop.social.SocialMention
import app.paralino.android.interop.social.SocialResult
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.launch

/**
 * 微信式「消息」页签：聊天列表（好友会话，置顶在前、草稿预览、
 * 在线点），顶部独立入口：频道、我的收藏。点好友进 1v1 聊天，
 * 长按会话置顶/取消置顶（本机）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessagesScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    onOpenDm: (accountId: String, name: String) -> Unit,
    onOpenChannels: () -> Unit,
    onOpenFavorites: () -> Unit,
    refreshKey: Int = 0,
    // 修复轮8：@通知点击跳原处（动态/视频/频道）。
    onOpenPost: (postId: String) -> Unit = {},
    onOpenVideo: (videoId: String) -> Unit = {},
    onOpenChannel: (channelId: String) -> Unit = {},
) {
    val context = LocalContext.current
    var friends by remember { mutableStateOf<List<FriendPeer>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var pinned by remember { mutableStateOf(localStore.pinnedConversations()) }
    var menuFriend by remember { mutableStateOf<FriendPeer?>(null) }
    var remarks by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var remarkFriend by remember { mutableStateOf<FriendPeer?>(null) }
    var reportFriend by remember { mutableStateOf<FriendPeer?>(null) }
    var convPrefs by remember {
        mutableStateOf<Map<String, app.paralino.android.interop.social.ConvPref>>(
            emptyMap(),
        )
    }
    var confirmHideFriend by remember { mutableStateOf<FriendPeer?>(null) }
    // 第5轮：消息搜索（搜自己全部聊天记录）。
    var showDmSearch by remember { mutableStateOf(false) }
    // 修复轮7：@我的通知（服务器 /social/mentions）。
    var showMentions by remember { mutableStateOf(false) }
    var mentions by remember { mutableStateOf<List<SocialMention>>(emptyList()) }
    var mentionUnread by remember { mutableStateOf(0) }
    var mentionError by remember { mutableStateOf<String?>(null) }
    // 修复轮9：@通知分页游标 + 加载更多状态。
    var mentionNextCursor by remember { mutableStateOf<String?>(null) }
    var mentionLoadingMore by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = ServerConfig.friendClient(context).list()) {
                is FriendResult.Success -> {
                    friends = result.data.friends
                    error = null
                }
                is FriendResult.Failed -> error = result.message
            }
            // 好友备注（服务器同步，社交区统一显示备注名）。
            when (val result = client.remarks()) {
                is SocialResult.Success -> remarks = result.data
                is SocialResult.Failed -> Unit
            }
            when (val result = client.mentions(limit = 20)) {
                is SocialResult.Success -> {
                    // 首页与已加载的后续页合并（10 秒刷新不
                    // 把翻到的旧通知冲掉），新通知在前去重。
                    val fresh = result.data.mentions
                    val freshIds = fresh.map { it.id }.toSet()
                    val keptOlder = mentions.filter {
                        it.id !in freshIds
                    }
                    mentions = fresh + keptOlder
                    mentionUnread = result.data.unreadCount
                    if (keptOlder.isEmpty()) {
                        mentionNextCursor = result.data.nextCursor
                    }
                    mentionError = null
                }
                is SocialResult.Failed -> mentionError = result.message
            }
            when (val result = client.convPrefs()) {
                is SocialResult.Success -> convPrefs =
                    result.data.associateBy { it.peerAccountId }
                is SocialResult.Failed -> Unit
            }
            loading = false
        }
    }
    LaunchedEffect(refreshKey) {
        refresh()
        while (true) {
            kotlinx.coroutines.delay(10_000)
            refresh()
        }
    }

    val ordered = remember(friends, pinned, convPrefs) {
        val rank = pinned.withIndex().associate { it.value to it.index }
        friends
            .filterNot { convPrefs[it.accountId]?.hidden == true }
            .sortedBy { rank[it.accountId] ?: Int.MAX_VALUE }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = L10n.t("消息"),
                style = MaterialTheme.typography.h6.copy(
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { refresh() }) {
                Text(L10n.t("刷新"), color = socialAccentTextColor())
            }
        }
        error?.let {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SocialErrorBar(it) { refresh() }
            }
        }
        notice?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.body2,
                color = socialAccentTextColor(),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (showDmSearch) {
            DmSearchDialog(
                client = client,
                onDismiss = { showDmSearch = false },
                onOpenDm = { accountId, name ->
                    showDmSearch = false
                    onOpenDm(accountId, name)
                },
            )
        }
        if (showMentions) {
            AlertDialog(
                onDismissRequest = { showMentions = false },
                title = { Text(L10n.t("@我的通知")) },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 480.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        if (mentions.isEmpty()) {
                            Text(
                                mentionError ?: L10n.t(
                                    "还没有人 @你。好友在动态、评论或频道里 @你时会出现在这里。",
                                ),
                            )
                        } else {
                            Text(
                                text = L10n.t("点一条通知，跳到 @你的原处"),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.6f),
                            )
                            mentions.forEach { mention ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .combinedClickable(
                                            onClick = {
                                                showMentions = false
                                                // 单条已读（修复轮9
                                                // 新接口，旧服务器
                                                // 客户端自动回退）。
                                                if (!mention.read) {
                                                    scope.launch {
                                                        when (
                                                            val readResult =
                                                                client
                                                                    .markMentionRead(
                                                                        mention.id,
                                                                    )
                                                        ) {
                                                            is SocialResult
                                                                .Failed ->
                                                                notice =
                                                                    readResult
                                                                        .message
                                                            is SocialResult
                                                                .Success ->
                                                                Unit
                                                        }
                                                    }
                                                }
                                                mentions = mentions.map {
                                                    if (it.id == mention.id) {
                                                        it.copy(read = true)
                                                    } else {
                                                        it
                                                    }
                                                }
                                                mentionUnread =
                                                    mentions.count { !it.read }
                                                openMentionTarget(
                                                    mention = mention,
                                                    onOpenDm = onOpenDm,
                                                    onOpenPost = onOpenPost,
                                                    onOpenVideo = onOpenVideo,
                                                    onOpenChannel =
                                                        onOpenChannel,
                                                    onUnknown = {
                                                        notice = L10n.t(
                                                            "这条通知的原内容找不到了，可能已被删除",
                                                        )
                                                    },
                                                )
                                            },
                                            onLongClick = {},
                                        )
                                        .padding(
                                            horizontal = 8.dp,
                                            vertical = 6.dp,
                                        ),
                                ) {
                                    Text(
                                        text = L10n.tp(
                                            mention.fromName.ifBlank {
                                                L10n.t("好友")
                                            },
                                            L10n.t(" @了你："),
                                            mention.snippet,
                                        ),
                                        style = MaterialTheme.typography
                                            .body2,
                                        fontWeight = if (mention.read) {
                                            FontWeight.Normal
                                        } else {
                                            FontWeight.Bold
                                        },
                                    )
                                    Text(
                                        text = mentionKindLabel(mention),
                                        style = MaterialTheme.typography
                                            .caption,
                                        color = socialAccentTextColor(),
                                    )
                                }
                            }
                            if (mentionNextCursor != null) {
                                TextButton(
                                    enabled = !mentionLoadingMore,
                                    onClick = {
                                        mentionLoadingMore = true
                                        scope.launch {
                                            when (
                                                val result = client
                                                    .mentions(
                                                        cursor =
                                                            mentionNextCursor,
                                                        limit = 20,
                                                    )
                                            ) {
                                                is SocialResult.Success -> {
                                                    val known = mentions
                                                        .map { it.id }
                                                        .toSet()
                                                    mentions = mentions +
                                                        result.data.mentions
                                                            .filter {
                                                                it.id !in known
                                                            }
                                                    mentionNextCursor =
                                                        result.data
                                                            .nextCursor
                                                    mentionError = null
                                                }
                                                is SocialResult.Failed ->
                                                    mentionError =
                                                        result.message
                                            }
                                            mentionLoadingMore = false
                                        }
                                    },
                                ) {
                                    Text(
                                        L10n.t(
                                            if (mentionLoadingMore) {
                                                "加载中…"
                                            } else {
                                                "加载更多通知"
                                            },
                                        ),
                                        color = socialAccentTextColor(),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            mentionError?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography
                                        .caption,
                                    color = socialAccentTextColor(),
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Row {
                        if (mentionUnread > 0) {
                            TextButton(onClick = {
                                scope.launch {
                                    when (
                                        val result =
                                            client.markMentionsRead()
                                    ) {
                                        is SocialResult.Success -> {
                                            mentionUnread = 0
                                            mentions = mentions.map {
                                                it.copy(read = true)
                                            }
                                        }
                                        is SocialResult.Failed ->
                                            mentionError = result.message
                                    }
                                }
                            }) {
                                Text(
                                    L10n.t("全部已读"),
                                    color = socialAccentTextColor(),
                                )
                            }
                        }
                        TextButton(onClick = { showMentions = false }) {
                            Text(L10n.t("知道了"))
                        }
                    }
                },
            )
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                EntryRow(
                    icon = "📣",
                    title = L10n.t("频道"),
                    subtitle = L10n.t("订阅频道，看频道主发的动态"),
                    onClick = onOpenChannels,
                )
            }
            item {
                EntryRow(
                    icon = "🔔",
                    title = if (mentionUnread > 0) {
                        L10n.tp(
                            L10n.t("@我的通知（"),
                            mentionUnread.toString(),
                            L10n.t(" 条未读）"),
                        )
                    } else {
                        L10n.t("@我的通知")
                    },
                    subtitle = mentionError
                        ?: L10n.t("谁在动态/评论/频道里 @了你，在这里看"),
                    // 打开只看，不自动全部已读（修复轮9）：
                    // 点哪条哪条已读，或在弹窗里点全部已读。
                    onClick = { showMentions = true },
                )
            }
            item {
                EntryRow(
                    icon = "🔍",
                    title = L10n.t("搜聊天记录"),
                    subtitle = L10n.t("按关键词搜你和所有好友的聊天（只搜你自己的）"),
                    onClick = { showDmSearch = true },
                )
            }
            item {
                EntryRow(
                    icon = "★",
                    title = L10n.t("我的收藏"),
                    subtitle = L10n.t("收藏的消息和动态（只在这台手机）"),
                    onClick = onOpenFavorites,
                )
            }
            if (loading && friends.isEmpty()) {
                item { SocialLoading() }
            } else if (friends.isEmpty()) {
                item {
                    SocialEmpty(
                        L10n.t("还没有好友。去「通讯录」按手机号/邮箱添加好友，") +
                            L10n.t("对方同意后就能在这里聊天。"),
                    )
                }
            }
            items(ordered, key = { it.accountId }) { friend ->
                val draft = localStore.draft("dm:${friend.accountId}")
                val shownName = remarks[friend.accountId]
                    ?.takeIf { it.isNotBlank() } ?: friend.displayTitle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colors.surface)
                        .border(1.dp, socialBorderColor(), RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = {
                                onOpenDm(friend.accountId, shownName)
                            },
                            onLongClick = { menuFriend = friend },
                        )
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        SocialAvatar(shownName, sizeDp = 48, accountId = friend.accountId)
                        if (friend.online) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .align(Alignment.BottomEnd)
                                    .clip(CircleShape)
                                    .background(Color(0xFF2ECC71))
                                    .border(2.dp, Color.White, CircleShape),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = shownName,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.body1,
                            )
                            if (friend.accountId in pinned) {
                                Spacer(Modifier.width(6.dp))
                                SocialChip(L10n.t("📌 置顶"))
                            }
                            if (convPrefs[friend.accountId]?.muted == true) {
                                Spacer(Modifier.width(6.dp))
                                SocialChip(L10n.t("🔕 免打扰"))
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                draft.isNotBlank() ->
                                    L10n.tp(L10n.t("[草稿] "), draft)
                                friend.online -> L10n.t("在线，点这里聊天")
                                else -> L10n.t("点这里聊天（文字/图片/语音/文件）")
                            },
                            style = MaterialTheme.typography.body2,
                            color = if (draft.isNotBlank()) {
                                AppColors.roseStrong
                            } else {
                                MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.6f)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "›",
                        fontSize = 20.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
                    )
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    menuFriend?.let { friend ->
        val isPinned = friend.accountId in pinned
        AlertDialog(
            onDismissRequest = { menuFriend = null },
            title = { Text(friend.displayTitle) },
            text = {
                Column {
                    TextButton(onClick = {
                        pinned = localStore.toggleConversationPin(friend.accountId)
                        menuFriend = null
                    }) {
                        Text(
                            if (isPinned) {
                                L10n.t("取消置顶")
                            } else {
                                L10n.t("📌 置顶这个聊天")
                            },
                            color = socialAccentTextColor(),
                        )
                    }
                    TextButton(onClick = {
                        menuFriend = null
                        onOpenDm(
                            friend.accountId,
                            remarks[friend.accountId]
                                ?.takeIf { it.isNotBlank() }
                                ?: friend.displayTitle,
                        )
                    }) {
                        Text(L10n.t("发消息"), color = socialAccentTextColor())
                    }
                    TextButton(onClick = {
                        remarkFriend = friend
                        menuFriend = null
                    }) {
                        Text(
                            L10n.t("✏ 设置备注（同步到社交区）"),
                            color = socialAccentTextColor(),
                        )
                    }
                    TextButton(onClick = {
                        val target =
                            convPrefs[friend.accountId]?.muted != true
                        menuFriend = null
                        scope.launch {
                            when (
                                val result = client.setConvPref(
                                    friend.accountId,
                                    muted = target,
                                )
                            ) {
                                is SocialResult.Success -> {
                                    convPrefs = convPrefs +
                                        (friend.accountId to result.data)
                                    notice = if (target) {
                                        L10n.t("已开启免打扰（不再提醒）")
                                    } else {
                                        L10n.t("已关闭免打扰")
                                    }
                                }
                                is SocialResult.Failed ->
                                    error = result.message
                            }
                        }
                    }) {
                        Text(
                            if (convPrefs[friend.accountId]?.muted == true) {
                                L10n.t("🔔 关闭免打扰")
                            } else {
                                L10n.t("🔕 消息免打扰")
                            },
                            color = socialAccentTextColor(),
                        )
                    }
                    TextButton(onClick = {
                        confirmHideFriend = friend
                        menuFriend = null
                    }) {
                        Text(
                            L10n.t("删除这个会话"),
                            color = AppColors.roseStrong,
                        )
                    }
                    TextButton(onClick = {
                        reportFriend = friend
                        menuFriend = null
                    }) {
                        Text(
                            L10n.t("举报这个用户"),
                            color = AppColors.roseStrong,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { menuFriend = null }) {
                    Text(L10n.t("关闭"))
                }
            },
        )
    }
    remarkFriend?.let { friend ->
        var input by remember(friend.accountId) {
            mutableStateOf(remarks[friend.accountId] ?: "")
        }
        AlertDialog(
            onDismissRequest = { remarkFriend = null },
            title = {
                Text(
                    L10n.tp(
                        L10n.t("给「"),
                        friend.displayTitle,
                        L10n.t("」设置备注"),
                    ),
                )
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it.take(30) },
                        placeholder = { Text(L10n.t("备注名（清空=取消备注）")) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                    )
                    Text(
                        L10n.t("备注保存在服务器，消息、朋友圈、短视频里都显示备注名；只有你能看到。"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.6f),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = input.trim()
                    remarkFriend = null
                    scope.launch {
                        when (
                            val result =
                                client.setRemark(friend.accountId, value)
                        ) {
                            is SocialResult.Success -> {
                                remarks = if (value.isBlank()) {
                                    remarks - friend.accountId
                                } else {
                                    remarks + (friend.accountId to value)
                                }
                                notice = if (value.isBlank()) {
                                    L10n.t("备注已清除")
                                } else {
                                    L10n.t("备注已保存")
                                }
                            }
                            is SocialResult.Failed -> error = result.message
                        }
                    }
                }) {
                    Text(L10n.t("保存"), color = socialAccentTextColor())
                }
            },
            dismissButton = {
                TextButton(onClick = { remarkFriend = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }
    confirmHideFriend?.let { friend ->
        AlertDialog(
            onDismissRequest = { confirmHideFriend = null },
            title = { Text(L10n.t("删除这个会话？")) },
            text = {
                Text(
                    L10n.t("你这边的聊天记录会清空，会话从列表消失；对方那边还在。对方再发新消息，会话会重新出现，只显示新消息。"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmHideFriend = null
                    scope.launch {
                        when (
                            val result = client.setConvPref(
                                friend.accountId,
                                hide = true,
                            )
                        ) {
                            is SocialResult.Success -> {
                                convPrefs = convPrefs +
                                    (friend.accountId to result.data)
                                notice = L10n.t("会话已删除")
                            }
                            is SocialResult.Failed ->
                                error = result.message
                        }
                    }
                }) {
                    Text(L10n.t("删除"), color = AppColors.roseStrong)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmHideFriend = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }
    reportFriend?.let { friend ->
        SocialReportDialog(
            client = client,
            targetType = "user",
            targetId = friend.accountId,
            onDismiss = { reportFriend = null },
            onNotice = { notice = it },
            onError = { error = it },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    icon: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(socialInsetColor())
            .border(1.dp, socialBorderColor(), RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(socialSelectedColor())
                .border(1.dp, AppColors.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(icon, fontSize = 20.sp, color = socialAccentTextColor())
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(
                subtitle,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
        }
        Text(
            text = "›",
            fontSize = 20.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
        )
    }
}

/**
 * 微信式「通讯录」页签：好友列表 + 按注册手机号/邮箱添加好友 +
 * 收到的好友申请同意/拒绝。点好友可发消息或关注/取消关注。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(
    client: SocialClient,
    onOpenDm: (accountId: String, name: String) -> Unit,
    refreshKey: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var friendList by remember { mutableStateOf(FriendList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var searchInput by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchHit by remember { mutableStateOf<app.paralino.android.interop.friend.FriendSearchHit?>(null) }
    var followingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actionFriend by remember { mutableStateOf<FriendPeer?>(null) }
    var friendGroups by remember {
        mutableStateOf<List<FriendGroup>>(emptyList())
    }
    var selectedGroupId by remember { mutableStateOf<String?>(null) }
    var showCreateGroup by remember { mutableStateOf(false) }

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = ServerConfig.friendClient(context).list()) {
                is FriendResult.Success -> {
                    friendList = result.data
                    error = null
                }
                is FriendResult.Failed -> error = result.message
            }
            when (val result = client.following()) {
                is SocialResult.Success ->
                    followingIds = result.data.map { it.accountId }.toSet()
                is SocialResult.Failed -> Unit
            }
            when (val result = client.friendGroups()) {
                is SocialResult.Success -> friendGroups = result.data
                is SocialResult.Failed -> Unit
            }
            loading = false
        }
    }
    LaunchedEffect(refreshKey) { refresh() }

    val visibleFriends = selectedGroupId?.let { groupId ->
        val memberIds = friendGroups
            .firstOrNull { it.id == groupId }?.memberIds.orEmpty().toSet()
        friendList.friends.filter { it.accountId in memberIds }
    } ?: friendList.friends

    fun toggleFollow(accountId: String) {
        val follow = accountId !in followingIds
        scope.launch {
            when (val result = client.follow(accountId, follow)) {
                is SocialResult.Success -> {
                    followingIds = if (follow) {
                        followingIds + accountId
                    } else {
                        followingIds - accountId
                    }
                    notice = if (follow) L10n.t("已关注") else L10n.t("已取消关注")
                }
                is SocialResult.Failed -> error = result.message
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = L10n.t("通讯录"),
                style = MaterialTheme.typography.h6.copy(
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { refresh() }) {
                Text(L10n.t("刷新"), color = socialAccentTextColor())
            }
        }
        notice?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.body2,
                color = socialAccentTextColor(),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        error?.let {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SocialErrorBar(it) { refresh() }
            }
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colors.surface)
                        .border(1.dp, socialBorderColor(), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                ) {
                    Text(
                        L10n.t("添加好友"),
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        L10n.t("填对方注册时用的手机号或邮箱，精确搜索，显示对方昵称头像确认本人。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = searchInput,
                            onValueChange = { searchInput = it.take(60) },
                            placeholder = { Text(L10n.t("手机号或邮箱")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        SocialPrimaryButton(
                            text = if (searching) {
                                L10n.t("搜索中…")
                            } else {
                                L10n.t("搜索")
                            },
                            enabled = searchInput.isNotBlank() && !searching,
                        ) {
                            searching = true
                            scope.launch {
                                val friendClient =
                                    ServerConfig.friendClient(context)
                                when (
                                    val result =
                                        friendClient.search(searchInput.trim())
                                ) {
                                    is FriendResult.Success -> {
                                        val hit = result.data.firstOrNull()
                                        when {
                                            hit == null -> notice = L10n.t(
                                                "没找到这个账号：可能没注册、填错了，或对方把你拉黑了。",
                                            )
                                            hit.relationship ==
                                                FriendRelationship.FRIEND ->
                                                notice = L10n.t("你们已经是好友了")
                                            hit.relationship ==
                                                FriendRelationship.SELF ->
                                                notice = L10n.t("这是你自己的账号")
                                            hit.relationship ==
                                                FriendRelationship.OUTGOING_PENDING ->
                                                notice = L10n.t(
                                                    "申请已发出，等对方同意",
                                                )
                                            hit.relationship ==
                                                FriendRelationship.INCOMING_PENDING ->
                                                notice = L10n.t(
                                                    "对方已经向你发了申请，在下方同意即可",
                                                )
                                            else -> searchHit = hit
                                        }
                                    }
                                    is FriendResult.Failed ->
                                        error = result.message
                                }
                                searching = false
                            }
                        }
                    }
                }
            }
            searchHit?.let { hit ->
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(socialInsetColor())
                            .border(1.dp, socialBorderColor(), RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(hit.avatarEmoji?.takeIf { it.isNotBlank() } ?: "🙂", fontSize = 40.sp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(hit.displayTitle, fontWeight = FontWeight.Bold)
                            Text(
                                listOfNotNull(
                                    L10n.tp(L10n.t("账号 "), searchInput.trim()),
                                    if (hit.online) L10n.t("在线") else L10n.t("离线"),
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                            )
                        }
                        SocialPrimaryButton(text = L10n.t("添加好友")) {
                            scope.launch {
                                when (val r = ServerConfig.friendClient(context)
                                    .requestFriend(hit.accountId)) {
                                    is FriendResult.Success -> {
                                        notice = L10n.t("好友申请已发出，等对方同意")
                                        searchHit = null
                                        searchInput = ""
                                        refresh()
                                    }
                                    is FriendResult.Failed -> error = r.message
                                }
                            }
                        }
                    }
                }
            }
            if (friendList.incomingRequests.isNotEmpty()) {
                item {
                    Text(
                        text = L10n.tp(
                            L10n.t("🔴 新的朋友（"),
                            friendList.incomingRequests.size,
                            L10n.t("）"),
                        ),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.subtitle1,
                    )
                }
                items(
                    friendList.incomingRequests,
                    key = { it.requestId },
                ) { request ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(socialInsetColor())
                            .border(
                                1.dp,
                                socialBorderColor(),
                                RoundedCornerShape(16.dp),
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SocialAvatar(request.peer.displayTitle, sizeDp = 44, accountId = request.peer.accountId)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                request.peer.displayTitle,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                request.note?.takeIf { it.isNotBlank() }
                                    ?: L10n.t("想加你为好友"),
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.65f),
                            )
                        }
                        TextButton(onClick = {
                            scope.launch {
                                when (
                                    val result = ServerConfig
                                        .friendClient(context)
                                        .respond(request.requestId, accept = true)
                                ) {
                                    is FriendResult.Success -> {
                                        notice = L10n.t("已同意，现在是好友了")
                                        refresh()
                                    }
                                    is FriendResult.Failed ->
                                        error = result.message
                                }
                            }
                        }) {
                            Text(
                                L10n.t("同意"),
                                color = socialAccentTextColor(),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        TextButton(onClick = {
                            scope.launch {
                                when (
                                    val result = ServerConfig
                                        .friendClient(context)
                                        .respond(request.requestId, accept = false)
                                ) {
                                    is FriendResult.Success -> refresh()
                                    is FriendResult.Failed ->
                                        error = result.message
                                }
                            }
                        }) {
                            Text(L10n.t("拒绝"), color = AppColors.roseStrong)
                        }
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        L10n.t("好友分组"),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.subtitle1,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showCreateGroup = true }) {
                        Text(
                            L10n.t("＋ 新建分组"),
                            color = socialAccentTextColor(),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 4.dp),
                ) {
                    val allSelected = selectedGroupId == null
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (allSelected) {
                                    socialSelectedColor()
                                } else {
                                    socialInsetColor()
                                },
                            )
                            .border(
                                1.dp,
                                if (allSelected) {
                                    AppColors.accent
                                } else {
                                    socialBorderColor()
                                },
                                RoundedCornerShape(50),
                            )
                            .combinedClickable {
                                selectedGroupId = null
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            L10n.t("全部好友"),
                            color = socialAccentTextColor(),
                            fontWeight = if (allSelected) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                    }
                    friendGroups.forEach { group ->
                        val selected = selectedGroupId == group.id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (selected) {
                                        socialSelectedColor()
                                    } else {
                                        socialInsetColor()
                                    },
                                )
                                .border(
                                    1.dp,
                                    if (selected) {
                                        AppColors.accent
                                    } else {
                                        socialBorderColor()
                                    },
                                    RoundedCornerShape(50),
                                )
                                .combinedClickable {
                                    selectedGroupId =
                                        if (selected) null else group.id
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = L10n.tp(
                                    group.name,
                                    L10n.t("（"),
                                    group.memberIds.size,
                                    L10n.t("）"),
                                ),
                                color = socialAccentTextColor(),
                                fontWeight = if (selected) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                            )
                        }
                    }
                }
                if (friendGroups.isEmpty()) {
                    Text(
                        L10n.t("还没有分组。新建分组后，点好友就能把他放进分组（如家人、同事）。"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    )
                }
            }
            item {
                Text(
                    text = L10n.tp(
                        L10n.t("好友（"),
                        visibleFriends.size,
                        L10n.t("）"),
                    ),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.subtitle1,
                )
            }
            if (loading && friendList.friends.isEmpty()) {
                item { SocialLoading() }
            } else if (visibleFriends.isEmpty()) {
                item {
                    SocialEmpty(
                        if (selectedGroupId != null) {
                            L10n.t("这个分组里还没有好友。点好友，在菜单里把他加进分组。")
                        } else {
                            L10n.t("还没有好友。用上方搜索添加，") +
                                L10n.t("对方同意后会出现在这里。")
                        },
                    )
                }
            }
            items(visibleFriends, key = { it.accountId }) { friend ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colors.surface)
                        .border(1.dp, socialBorderColor(), RoundedCornerShape(16.dp))
                        .combinedClickable { actionFriend = friend }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SocialAvatar(friend.displayTitle, sizeDp = 48, accountId = friend.accountId)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            friend.displayTitle,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = (if (friend.online) {
                                L10n.t("在线")
                            } else {
                                friend.maskedIdentifier
                            }) + if (friend.accountId in followingIds) {
                                L10n.t(" · 已关注")
                            } else {
                                ""
                            } + friendGroups
                                .filter {
                                    friend.accountId in it.memberIds
                                }
                                .joinToString("") {
                                    L10n.tp(L10n.t(" · "), it.name)
                                },
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.6f),
                        )
                    }
                    Text(
                        text = "›",
                        fontSize = 20.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
                    )
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    actionFriend?.let { friend ->
        AlertDialog(
            onDismissRequest = { actionFriend = null },
            title = { Text(friend.displayTitle) },
            text = {
                Column {
                    TextButton(onClick = {
                        actionFriend = null
                        onOpenDm(friend.accountId, friend.displayTitle)
                    }) {
                        Text(L10n.t("💬 发消息"), color = socialAccentTextColor())
                    }
                    TextButton(onClick = {
                        toggleFollow(friend.accountId)
                        actionFriend = null
                    }) {
                        Text(
                            if (friend.accountId in followingIds) {
                                L10n.t("取消关注")
                            } else {
                                L10n.t("＋ 关注（看对方朋友圈）")
                            },
                            color = socialAccentTextColor(),
                        )
                    }
                    if (friendGroups.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            L10n.t("好友分组（点一下加入/移出）"),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.6f),
                        )
                        friendGroups.forEach { group ->
                            val inGroup =
                                friend.accountId in group.memberIds
                            TextButton(onClick = {
                                scope.launch {
                                    when (
                                        val result = client
                                            .setFriendGroupMember(
                                                group.id,
                                                friend.accountId,
                                                add = !inGroup,
                                            )
                                    ) {
                                        is SocialResult.Success -> {
                                            friendGroups = friendGroups
                                                .map {
                                                    if (it.id ==
                                                        result.data.id
                                                    ) {
                                                        result.data
                                                    } else {
                                                        it
                                                    }
                                                }
                                            notice = if (inGroup) {
                                                L10n.tp(
                                                    L10n.t("已移出分组「"),
                                                    group.name,
                                                    L10n.t("」"),
                                                )
                                            } else {
                                                L10n.tp(
                                                    L10n.t("已加入分组「"),
                                                    group.name,
                                                    L10n.t("」"),
                                                )
                                            }
                                        }
                                        is SocialResult.Failed ->
                                            error = result.message
                                    }
                                }
                                actionFriend = null
                            }) {
                                Text(
                                    text = (if (inGroup) "✓ " else "＋ ") +
                                        group.name,
                                    color = socialAccentTextColor(),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionFriend = null }) {
                    Text(L10n.t("关闭"))
                }
            },
        )
    }

    if (showCreateGroup) {
        var groupName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateGroup = false },
            title = { Text(L10n.t("好友分组")) },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = groupName,
                            onValueChange = { groupName = it.take(30) },
                            placeholder = {
                                Text(L10n.t("新分组名，如 家人"))
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        SocialPrimaryButton(
                            text = L10n.t("新建"),
                            enabled = groupName.isNotBlank(),
                        ) {
                            scope.launch {
                                when (
                                    val result = client.createFriendGroup(
                                        groupName.trim(),
                                    )
                                ) {
                                    is SocialResult.Success -> {
                                        friendGroups =
                                            friendGroups + result.data
                                        groupName = ""
                                        notice = L10n.t(
                                            "分组已建好，点好友把他加进来",
                                        )
                                    }
                                    is SocialResult.Failed ->
                                        error = result.message
                                }
                            }
                        }
                    }
                    if (friendGroups.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        friendGroups.forEach { group ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = L10n.tp(
                                        group.name,
                                        L10n.t("（"),
                                        group.memberIds.size,
                                        L10n.t(" 人）"),
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    scope.launch {
                                        when (
                                            val result = client
                                                .deleteFriendGroup(group.id)
                                        ) {
                                            is SocialResult.Success -> {
                                                friendGroups = friendGroups
                                                    .filterNot {
                                                        it.id == group.id
                                                    }
                                                if (selectedGroupId ==
                                                    group.id
                                                ) {
                                                    selectedGroupId = null
                                                }
                                                notice = L10n.t(
                                                    "分组已删除，好友关系还在",
                                                )
                                            }
                                            is SocialResult.Failed ->
                                                error = result.message
                                        }
                                    }
                                }) {
                                    Text(
                                        L10n.t("删除分组"),
                                        color = AppColors.roseStrong,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCreateGroup = false }) {
                    Text(L10n.t("关闭"), color = socialAccentTextColor())
                }
            },
        )
    }
}


/** 第5轮：消息搜索弹窗。点结果进对应聊天。 */
@Composable
private fun DmSearchDialog(
    client: SocialClient,
    onDismiss: () -> Unit,
    onOpenDm: (String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<DmSearchHit>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("搜聊天记录")) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(100) },
                    placeholder = { Text(L10n.t("输入关键词，如：地址、发票")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    L10n.t("只搜你自己的聊天，撤回和已删除的不会出现。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
                searchError?.let {
                    Spacer(Modifier.height(6.dp))
                    SocialErrorBar(it)
                }
                if (searched && hits.isEmpty() && !searching) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        L10n.t("没搜到。换个关键词试试。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.65f),
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(hits, key = { it.message.id }) { hit ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(socialInsetColor())
                                .border(
                                    1.dp, socialBorderColor(),
                                    RoundedCornerShape(12.dp),
                                )
                                .combinedClickable(
                                    onClick = {
                                        onOpenDm(
                                            hit.peerAccountId,
                                            hit.peerName,
                                        )
                                    },
                                    onLongClick = {},
                                )
                                .padding(12.dp),
                        ) {
                            Text(
                                text = L10n.tp(
                                    hit.peerName,
                                    L10n.t(" · "),
                                    socialTimeText(hit.message.createdAtMs),
                                ),
                                style = MaterialTheme.typography.caption,
                                color = socialAccentTextColor(),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                hit.message.summary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.body2,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = query.isNotBlank() && !searching,
                onClick = {
                    searching = true
                    searchError = null
                    scope.launch {
                        when (val result = client.searchDm(query.trim())) {
                            is SocialResult.Success -> {
                                hits = result.data
                                searched = true
                            }
                            is SocialResult.Failed ->
                                searchError = result.message
                        }
                        searching = false
                    }
                },
            ) {
                Text(
                    if (searching) L10n.t("搜索中…") else L10n.t("搜索"),
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(L10n.t("关闭")) }
        },
    )
}

/**
 * @通知跳转分发（修复轮8 kind/targetId；修复轮9 优先
 * 服务器 deepLink 深链）：deepLink 容忍
 * mylove://post/<id>、/video/<id>、channel:<id>、
 * dm/<accountId> 等写法，解析出类型+id 就按它跳；
 * 解析不了再按 kind/targetId/channelId 兜底。
 * 目标缺失时明示找不到了，不乱跳。
 */
internal fun parseMentionDeepLink(
    deepLink: String?,
): Pair<String, String>? {
    val raw = deepLink?.trim()?.takeIf { it.isNotBlank() }
        ?: return null
    val path = raw
        .substringAfter("://", raw)
        .substringBefore('?')
        .substringBefore('#')
        .trim('/')
    val segments = path.split('/', ':', limit = 3)
        .map { it.trim() }
        .filter { it.isNotBlank() }
    if (segments.size < 2) return null
    // mylove://post/123 -> [post,123]；带 host 的
    // https://host/post/123 -> [host,post,123] 取后两段。
    val kind = segments[segments.size - 2].lowercase()
    val id = runCatching {
        java.net.URLDecoder.decode(
            segments.last(), Charsets.UTF_8.name(),
        )
    }.getOrDefault(segments.last())
    if (id.isBlank()) return null
    val normalized = when {
        kind.contains("video") -> "video"
        kind.contains("channel") -> "channel"
        kind.contains("dm") || kind.contains("chat") ||
            kind.contains("message") -> "dm"
        kind.contains("post") || kind.contains("comment") ||
            kind.contains("feed") || kind.contains("moment") ->
            "post"
        else -> return null
    }
    return normalized to id
}
private fun openMentionTarget(
    mention: SocialMention,
    onOpenDm: (accountId: String, name: String) -> Unit,
    onOpenPost: (postId: String) -> Unit,
    onOpenVideo: (videoId: String) -> Unit,
    onOpenChannel: (channelId: String) -> Unit,
    onUnknown: () -> Unit,
) {
    // 深链优先（修复轮9）：服务器给了 deepLink 就按它跳。
    parseMentionDeepLink(mention.deepLink)?.let { (linkKind, id) ->
        when (linkKind) {
            "video" -> onOpenVideo(id)
            "channel" -> onOpenChannel(id)
            "dm" -> onOpenDm(
                id,
                mention.fromName.ifBlank { L10n.t("好友") },
            )
            else -> onOpenPost(id)
        }
        return
    }
    val kind = mention.kind.lowercase()
    val targetId = mention.targetId?.takeIf { it.isNotBlank() }
    val channelId = mention.channelId?.takeIf { it.isNotBlank() }
    when {
        kind.contains("video") ->
            if (targetId != null) onOpenVideo(targetId) else onUnknown()
        kind.contains("channel") -> {
            val id = channelId ?: targetId
            if (id != null) onOpenChannel(id) else onUnknown()
        }
        kind.contains("dm") || kind.contains("message") ||
            kind.contains("chat") || kind.contains("private") ->
            if (mention.fromAccountId.isNotBlank()) {
                onOpenDm(
                    mention.fromAccountId,
                    mention.fromName.ifBlank { L10n.t("好友") },
                )
            } else {
                onUnknown()
            }
        // post / comment / reply / feed / 空 kind：有频道 id
        // 先进频道，没有就进动态详情（评论也挂在原动态下）。
        channelId != null -> onOpenChannel(channelId)
        targetId != null -> onOpenPost(targetId)
        else -> onUnknown()
    }
}

/** @通知来源小标签（点之前知道会跳去哪）。 */
private fun mentionKindLabel(mention: SocialMention): String {
    val kind = mention.kind.lowercase()
    return when {
        kind.contains("video") -> L10n.t("短视频评论 · 点开看原视频 ›")
        kind.contains("channel") -> L10n.t("频道里 @你 · 点开进频道 ›")
        kind.contains("dm") || kind.contains("message") ||
            kind.contains("chat") || kind.contains("private") ->
            L10n.t("私聊里 @你 · 点开进聊天 ›")
        kind.contains("comment") || kind.contains("reply") ->
            L10n.t("评论里 @你 · 点开看原动态 ›")
        else -> L10n.t("动态里 @你 · 点开看原动态 ›")
    }
}
