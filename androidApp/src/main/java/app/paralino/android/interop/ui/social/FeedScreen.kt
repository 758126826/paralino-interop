package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Card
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.friend.FriendResult
import app.paralino.android.interop.social.PostVisibility
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialFavorite
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.android.interop.social.SocialPost
import app.paralino.android.interop.social.SocialResult
import app.paralino.android.interop.social.SocialUser
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.launch

/**
 * 发现 · 朋友圈（动态广场）：时间线（自己+关注+好友+公开）、
 * 发帖（图文/可见范围/#话题/@好友）、点赞/评论/转发/关注、
 * 搜索用户与动态、删除自己的动态。草稿本机保存。
 */
@Composable
fun FeedScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    myAccountId: String?,
    onBack: () -> Unit,
) {
    var posts by remember { mutableStateOf<List<SocialPost>>(emptyList()) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var followingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showCompose by remember { mutableStateOf(false) }
    var detailPostId by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = client.feed()) {
                is SocialResult.Success -> {
                    posts = result.data.posts
                    nextCursor = result.data.nextCursor
                    error = null
                }
                is SocialResult.Failed -> error = result.message
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        when (val result = client.following()) {
            is SocialResult.Success ->
                followingIds = result.data.map { it.accountId }.toSet()
            is SocialResult.Failed -> Unit
        }
    }

    fun updatePost(updated: SocialPost) {
        posts = posts.map { if (it.id == updated.id) updated else it }
    }

    fun toggleFollow(authorId: String) {
        val follow = authorId !in followingIds
        scope.launch {
            when (val result = client.follow(authorId, follow)) {
                is SocialResult.Success -> {
                    followingIds = if (follow) {
                        followingIds + authorId
                    } else {
                        followingIds - authorId
                    }
                    notice = if (follow) {
                        L10n.t("已关注，对方的新动态会出现在朋友圈")
                    } else {
                        L10n.t("已取消关注")
                    }
                }
                is SocialResult.Failed -> error = result.message
            }
        }
    }

    val detailId = detailPostId
    if (detailId != null) {
        PostDetailScreen(
            client = client,
            localStore = localStore,
            myAccountId = myAccountId,
            postId = detailId,
            followingIds = followingIds,
            onToggleFollow = ::toggleFollow,
            onBack = { detailPostId = null },
            onPostChanged = ::updatePost,
            onPostDeleted = { deletedId ->
                posts = posts.filterNot { it.id == deletedId }
                detailPostId = null
            },
        )
        return
    }

    val query = searchQuery
    if (query != null) {
        SocialSearchScreen(
            client = client,
            initialQuery = query,
            myAccountId = myAccountId,
            followingIds = followingIds,
            onToggleFollow = ::toggleFollow,
            onOpenPost = { detailPostId = it },
            onHashtag = { searchQuery = it },
            onBack = { searchQuery = null },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = L10n.t("朋友圈"), onBack = onBack) {
            TextButton(onClick = { searchQuery = "" }) {
                Text(L10n.t("搜索"), color = socialAccentTextColor())
            }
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
        Box(modifier = Modifier.weight(1f)) {
            when {
                loading && posts.isEmpty() -> SocialLoading()
                posts.isEmpty() -> SocialEmpty(
                    L10n.t("还没有动态。点右下角「发动态」，发第一条吧；") +
                        L10n.t("关注好友后，对方动态也会出现在这里。"),
                )
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(posts, key = { it.id }) { post ->
                        PostCard(
                            client = client,
                            post = post,
                            myAccountId = myAccountId,
                            isFollowing = post.authorId in followingIds,
                            onToggleFollow = { toggleFollow(post.authorId) },
                            onOpenDetail = { detailPostId = post.id },
                            onPostChanged = ::updatePost,
                            onPostDeleted = { deletedId ->
                                posts = posts.filterNot { it.id == deletedId }
                            },
                            onHashtag = { searchQuery = it },
                            onError = { error = it },
                            onNotice = { notice = it },
                            localStore = localStore,
                        )
                    }
                    if (nextCursor != null) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                TextButton(
                                    enabled = !loadingMore,
                                    onClick = {
                                        loadingMore = true
                                        scope.launch {
                                            when (
                                                val result =
                                                    client.feed(cursor = nextCursor)
                                            ) {
                                                is SocialResult.Success -> {
                                                    val known =
                                                        posts.map { it.id }.toSet()
                                                    posts = posts +
                                                        result.data.posts
                                                            .filterNot {
                                                                it.id in known
                                                            }
                                                    nextCursor =
                                                        result.data.nextCursor
                                                }
                                                is SocialResult.Failed ->
                                                    error = result.message
                                            }
                                            loadingMore = false
                                        }
                                    },
                                ) {
                                    Text(
                                        if (loadingMore) {
                                            L10n.t("加载中…")
                                        } else {
                                            L10n.t("加载更多")
                                        },
                                        color = socialAccentTextColor(),
                                    )
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(72.dp)) }
                }
            }
            SocialPrimaryButton(
                text = L10n.t("＋ 发动态"),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) { showCompose = true }
        }
    }

    if (showCompose) {
        ComposePostDialog(
            client = client,
            localStore = localStore,
            onDismiss = { showCompose = false },
            onPublished = { post ->
                showCompose = false
                posts = listOf(post) + posts.filterNot { it.id == post.id }
                notice = L10n.t("动态已发布")
            },
            onError = { error = it },
            onNotice = { notice = it },
        )
    }
}

/** 一条动态卡（朋友圈/搜索/频道/我的动态共用）。 */
@Composable
fun PostCard(
    client: SocialClient,
    post: SocialPost,
    myAccountId: String?,
    isFollowing: Boolean,
    onToggleFollow: () -> Unit,
    onOpenDetail: () -> Unit,
    onPostChanged: (SocialPost) -> Unit,
    onPostDeleted: (String) -> Unit,
    onHashtag: (String) -> Unit,
    onError: (String) -> Unit,
    onNotice: (String) -> Unit,
    localStore: SocialLocalStore,
    showActions: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var confirmDelete by remember(post.id) { mutableStateOf(false) }
    var showReport by remember(post.id) { mutableStateOf(false) }
    var showShare by remember(post.id) { mutableStateOf(false) }
    var favorited by remember(post.id) {
        mutableStateOf(localStore.isFavorite("post:${post.id}"))
    }
    val mine = myAccountId != null && post.authorId == myAccountId

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SocialAvatar(post.authorName)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = post.authorName,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.body1,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = socialTimeText(post.createdAtMs),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.55f),
                        )
                        Spacer(Modifier.width(6.dp))
                        SocialChip(post.visibility.label)
                        if (post.repostOfId != null) {
                            Spacer(Modifier.width(6.dp))
                            SocialChip(L10n.t("转发"))
                        }
                        if (post.pinned) {
                            Spacer(Modifier.width(6.dp))
                            SocialChip(L10n.t("📌 置顶"))
                        }
                    }
                }
                if (!mine && post.authorId.isNotBlank()) {
                    TextButton(onClick = onToggleFollow) {
                        Text(
                            if (isFollowing) L10n.t("已关注") else L10n.t("＋ 关注"),
                            color = socialAccentTextColor(),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            if (post.text.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                SocialRichText(post.text, onHashtag)
            }
            post.repostOfPost?.let { original ->
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(socialInsetColor())
                        .border(1.dp, socialBorderColor(), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                ) {
                    Text(
                        text = L10n.tp(L10n.t("@"), original.authorName),
                        fontWeight = FontWeight.SemiBold,
                        color = socialAccentTextColor(),
                        style = MaterialTheme.typography.body2,
                    )
                    if (original.text.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        SocialRichText(original.text, onHashtag)
                    }
                    original.imageUrl?.let { url ->
                        Spacer(Modifier.height(6.dp))
                        SocialRemoteImage(
                            client = client,
                            imageUrl = url,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .clip(RoundedCornerShape(10.dp)),
                        )
                    }
                }
            }
            if (post.imageUrls.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                SocialImageGrid(client = client, imageUrls = post.imageUrls)
            }
            post.poll?.let { poll ->
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(socialInsetColor())
                        .border(1.dp, socialBorderColor(), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            L10n.t("🗳 投票"),
                            fontWeight = FontWeight.Bold,
                            color = socialAccentTextColor(),
                            style = MaterialTheme.typography.body2,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = L10n.tp(
                                poll.totalVotes,
                                L10n.t(" 人已投"),
                            ) + when {
                                poll.closed -> L10n.t(" · 已结束")
                                poll.myVote != null ->
                                    L10n.t(" · 你投过了，点别的选项可改票")
                                else -> L10n.t(" · 点一个选项投票")
                            },
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.6f),
                        )
                    }
                    poll.options.forEachIndexed { index, option ->
                        val fraction = if (poll.totalVotes > 0) {
                            option.count.toFloat() / poll.totalVotes
                        } else {
                            0f
                        }
                        val mineVote = poll.myVote == index
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colors.surface)
                                .border(
                                    1.dp,
                                    if (mineVote) {
                                        AppColors.accent
                                    } else {
                                        socialBorderColor()
                                    },
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable(enabled = !poll.closed) {
                                    scope.launch {
                                        when (
                                            val result = client.votePost(
                                                post.id,
                                                index,
                                            )
                                        ) {
                                            is SocialResult.Success ->
                                                onPostChanged(result.data)
                                            is SocialResult.Failed ->
                                                onError(result.message)
                                        }
                                    }
                                },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                    .height(38.dp)
                                    .background(socialSelectedColor()),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(38.dp)
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = (if (mineVote) "✓ " else "") +
                                        option.text,
                                    fontWeight = if (mineVote) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    color = socialAccentTextColor(),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                )
                                Text(
                                    text = L10n.tp(
                                        option.count,
                                        L10n.t(" 票 · "),
                                        (fraction * 100).toInt(),
                                        "%",
                                    ),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.65f),
                                )
                            }
                        }
                    }
                }
            }
            if (showActions) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        val target = !post.liked
                        onPostChanged(
                            post.copy(
                                liked = target,
                                likeCount = (post.likeCount +
                                    if (target) 1 else -1).coerceAtLeast(0),
                            ),
                        )
                        scope.launch {
                            when (val result = client.likePost(post.id, target)) {
                                is SocialResult.Success -> onPostChanged(
                                    post.copy(
                                        liked = result.data.second,
                                        likeCount = result.data.first,
                                    ),
                                )
                                is SocialResult.Failed -> {
                                    onPostChanged(post)
                                    onError(result.message)
                                }
                            }
                        }
                    }) {
                        Text(
                            text = (if (post.liked) "♥ " else "♡ ") + post.likeCount,
                            color = if (post.liked) {
                                AppColors.roseStrong
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    TextButton(onClick = onOpenDetail) {
                        Text(
                            text = L10n.tp(L10n.t("💬 "), post.commentCount),
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                        )
                    }
                    TextButton(onClick = {
                        scope.launch {
                            when (val result = client.repost(post.id)) {
                                is SocialResult.Success -> {
                                    onPostChanged(
                                        post.copy(
                                            repostCount = post.repostCount + 1,
                                        ),
                                    )
                                    onNotice(L10n.t("已转发到你的朋友圈"))
                                }
                                is SocialResult.Failed -> onError(result.message)
                            }
                        }
                    }) {
                        Text(
                            text = L10n.tp(L10n.t("↻ "), post.repostCount),
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                        )
                    }
                    TextButton(onClick = { showShare = true }) {
                        Text(
                            L10n.t("↗ 分享"),
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.7f),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        favorited = localStore.toggleFavorite(
                            SocialFavorite(
                                id = "post:${post.id}",
                                kind = "post",
                                title = post.authorName,
                                body = post.text.ifBlank {
                                    L10n.t("[图片动态]")
                                },
                            ),
                        )
                        onNotice(
                            if (favorited) {
                                L10n.t("已收藏到本机（我 → 我的收藏）")
                            } else {
                                L10n.t("已取消收藏")
                            },
                        )
                    }) {
                        Text(
                            if (favorited) "★" else "☆",
                            color = socialAccentTextColor(),
                            fontSize = 17.sp,
                        )
                    }
                    if (mine && post.replyTo == null &&
                        post.repostOfId == null
                    ) {
                        TextButton(onClick = {
                            val target = !post.pinned
                            scope.launch {
                                when (
                                    val result =
                                        client.pinPost(post.id, target)
                                ) {
                                    is SocialResult.Success -> {
                                        onPostChanged(result.data)
                                        onNotice(
                                            if (target) {
                                                L10n.t("已置顶到个人页")
                                            } else {
                                                L10n.t("已取消置顶")
                                            },
                                        )
                                    }
                                    is SocialResult.Failed ->
                                        onError(result.message)
                                }
                            }
                        }) {
                            Text(
                                if (post.pinned) {
                                    L10n.t("取消置顶")
                                } else {
                                    L10n.t("📌 置顶")
                                },
                                color = socialAccentTextColor(),
                            )
                        }
                    }
                    if (!mine) {
                        TextButton(onClick = { showReport = true }) {
                            Text(
                                L10n.t("举报"),
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.55f),
                            )
                        }
                    }
                    if (mine) {
                        TextButton(onClick = { confirmDelete = true }) {
                            Text(
                                L10n.t("删除"),
                                color = AppColors.roseStrong,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showShare) {
        FriendPickerDialog(
            title = L10n.t("分享这条动态给好友"),
            onDismiss = { showShare = false },
            onPick = { accountId, name ->
                showShare = false
                scope.launch {
                    when (
                        val result = client.sendDm(
                            toAccountId = accountId,
                            sharedPostId = post.id,
                        )
                    ) {
                        is SocialResult.Success -> onNotice(
                            L10n.tp(L10n.t("已分享给 "), name),
                        )
                        is SocialResult.Failed -> onError(result.message)
                    }
                }
            },
        )
    }
    if (showReport) {
        SocialReportDialog(
            client = client,
            targetType = "post",
            targetId = post.id,
            onDismiss = { showReport = false },
            onNotice = onNotice,
            onError = onError,
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(L10n.t("删除这条动态？")) },
            text = { Text(L10n.t("删了就找不回来了，评论也会一起没。")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        when (val result = client.deletePost(post.id)) {
                            is SocialResult.Success -> onPostDeleted(post.id)
                            is SocialResult.Failed -> onError(result.message)
                        }
                    }
                }) { Text(L10n.t("删除"), color = AppColors.roseStrong) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(L10n.t("先不删"))
                }
            },
        )
    }
}

/** 动态详情 + 评论（评论走 replyTo 发帖）。 */
@Composable
fun PostDetailScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    myAccountId: String?,
    postId: String,
    followingIds: Set<String>,
    onToggleFollow: (String) -> Unit,
    onBack: () -> Unit,
    onPostChanged: (SocialPost) -> Unit,
    onPostDeleted: (String) -> Unit,
) {
    var post by remember(postId) { mutableStateOf<SocialPost?>(null) }
    var comments by remember(postId) { mutableStateOf<List<SocialPost>>(emptyList()) }
    var loading by remember(postId) { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var commentText by remember(postId) {
        mutableStateOf(localStore.draft("comment:$postId"))
    }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        scope.launch {
            when (val result = client.postDetail(postId)) {
                is SocialResult.Success -> {
                    post = result.data.post
                    comments = result.data.comments
                    onPostChanged(result.data.post)
                    error = null
                }
                is SocialResult.Failed -> error = result.message
            }
            loading = false
        }
    }
    LaunchedEffect(postId) { refresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = L10n.t("动态详情"), onBack = onBack)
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
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val current = post
            if (loading && current == null) {
                item { SocialLoading() }
            } else if (current != null) {
                item {
                    PostCard(
                        client = client,
                        post = current,
                        myAccountId = myAccountId,
                        isFollowing = current.authorId in followingIds,
                        onToggleFollow = { onToggleFollow(current.authorId) },
                        onOpenDetail = {},
                        onPostChanged = {
                            post = it
                            onPostChanged(it)
                        },
                        onPostDeleted = onPostDeleted,
                        onHashtag = {},
                        onError = { error = it },
                        onNotice = { notice = it },
                        localStore = localStore,
                    )
                }
                item {
                    Text(
                        text = L10n.tp(L10n.t("评论（"), comments.size, L10n.t("）")),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.subtitle1,
                    )
                }
                if (comments.isEmpty()) {
                    item { SocialEmpty(L10n.t("还没有评论，来说第一句吧。")) }
                }
                items(comments, key = { it.id }) { comment ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colors.surface)
                            .border(
                                1.dp,
                                socialBorderColor(),
                                RoundedCornerShape(14.dp),
                            )
                            .padding(12.dp),
                    ) {
                        SocialAvatar(comment.authorName, sizeDp = 36)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = comment.authorName,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.body2,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = socialTimeText(comment.createdAtMs),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.55f),
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            SocialRichText(comment.text)
                        }
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = commentText,
                onValueChange = {
                    commentText = it.take(2000)
                    localStore.saveDraft("comment:$postId", commentText)
                },
                placeholder = { Text(L10n.t("写评论…")) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                maxLines = 3,
            )
            Spacer(Modifier.width(8.dp))
            SocialPrimaryButton(
                text = if (sending) L10n.t("发送中…") else L10n.t("评论"),
                enabled = commentText.isNotBlank() && !sending,
            ) {
                sending = true
                scope.launch {
                    when (
                        val result = client.createPost(
                            text = commentText.trim(),
                            replyTo = postId,
                        )
                    ) {
                        is SocialResult.Success -> {
                            comments = comments + result.data
                            post = post?.copy(
                                commentCount = (post?.commentCount ?: 0) + 1,
                            )
                            commentText = ""
                            localStore.clearDraft("comment:$postId")
                        }
                        is SocialResult.Failed -> error = result.message
                    }
                    sending = false
                }
            }
        }
    }
}

/** 发动态弹窗：图文 + 可见范围 + #话题/@好友 + 草稿。 */
@Composable
fun ComposePostDialog(
    client: SocialClient,
    localStore: SocialLocalStore,
    onDismiss: () -> Unit,
    onPublished: (SocialPost) -> Unit,
    onError: (String) -> Unit,
    onNotice: (String) -> Unit = onError,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(localStore.draft("post")) }
    // 第5轮：定时发布（null=立即发；草稿/定时只存文字）。
    var publishAtMs by remember { mutableStateOf<Long?>(null) }
    var imageDataUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var visibility by remember { mutableStateOf(PostVisibility.FRIENDS) }
    var publishing by remember { mutableStateOf(false) }
    var showMentionPicker by remember { mutableStateOf(false) }
    var friendNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var pollEnabled by remember { mutableStateOf(false) }
    var pollOptions by remember {
        mutableStateOf(listOf("", ""))
    }
    var pollDays by remember { mutableStateOf(3) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val picked = mutableListOf<String>()
                for (uri in uris.take(9 - imageDataUrls.size)) {
                    val dataUrl = imageUriToDataUrl(context, uri)
                    if (dataUrl == null) {
                        onError(L10n.t("有一张图片读不了或太大了，已跳过"))
                    } else {
                        picked += dataUrl
                    }
                }
                imageDataUrls = (imageDataUrls + picked).take(9)
                if (uris.size + imageDataUrls.size > 9) {
                    onError(L10n.t("一次最多发 9 张图片"))
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("发动态")) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it.take(2000)
                        localStore.saveDraft("post", text)
                    },
                    placeholder = {
                        Text(L10n.t("分享新鲜事…（#话题 @好友 都可以写）"))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 110.dp),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 6,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = L10n.tp(text.length, L10n.t(" / 2000")),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        text = (text + L10n.t(" #话题 ")).take(2000)
                        localStore.saveDraft("post", text)
                    }) { Text(L10n.t("# 话题"), color = socialAccentTextColor()) }
                    TextButton(onClick = {
                        showMentionPicker = true
                        scope.launch {
                            when (
                                val result = ServerConfig.friendClient(context)
                                    .list()
                            ) {
                                is FriendResult.Success -> friendNames =
                                    result.data.friends.map { it.displayTitle }
                                is FriendResult.Failed -> friendNames = emptyList()
                            }
                        }
                    }) { Text(L10n.t("@ 好友"), color = socialAccentTextColor()) }
                }
                if (showMentionPicker) {
                    if (friendNames.isEmpty()) {
                        Text(
                            text = L10n.t("还没有好友可 @，也可以直接手写 @昵称。"),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.65f),
                        )
                    } else {
                        friendNames.take(6).forEach { name ->
                            Text(
                                text = "@$name",
                                color = socialAccentTextColor(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        text = (text + "@$name ").take(2000)
                                        localStore.saveDraft("post", text)
                                        showMentionPicker = false
                                    }
                                    .padding(vertical = 6.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = imageDataUrls.size < 9,
                        onClick = { imagePicker.launch("image/*") },
                    ) {
                        Text(
                            if (imageDataUrls.isEmpty()) {
                                L10n.t("🖼 加图片（最多 9 张）")
                            } else {
                                L10n.tp(
                                    L10n.t("🖼 已选 "),
                                    imageDataUrls.size,
                                    L10n.t(" 张（点继续加）"),
                                )
                            },
                            color = socialAccentTextColor(),
                        )
                    }
                    if (imageDataUrls.isNotEmpty()) {
                        TextButton(onClick = { imageDataUrls = emptyList() }) {
                            Text(L10n.t("去掉图片"), color = AppColors.roseStrong)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { pollEnabled = !pollEnabled }) {
                        Text(
                            if (pollEnabled) {
                                L10n.t("🗳 已加投票（点取消）")
                            } else {
                                L10n.t("🗳 加投票")
                            },
                            color = socialAccentTextColor(),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (pollEnabled) {
                        Text(
                            L10n.t("正文就是问题，下面填选项"),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.6f),
                        )
                    }
                }
                if (pollEnabled) {
                    pollOptions.forEachIndexed { index, option ->
                        OutlinedTextField(
                            value = option,
                            onValueChange = { value ->
                                pollOptions = pollOptions.mapIndexed {
                                    i, old ->
                                    if (i == index) value.take(40) else old
                                }
                            },
                            placeholder = {
                                Text(
                                    L10n.tp(
                                        L10n.t("选项 "),
                                        index + 1,
                                    ),
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (pollOptions.size < 6) {
                            TextButton(onClick = {
                                pollOptions = pollOptions + ""
                            }) {
                                Text(
                                    L10n.t("＋ 加选项"),
                                    color = socialAccentTextColor(),
                                )
                            }
                        }
                        if (pollOptions.size > 2) {
                            TextButton(onClick = {
                                pollOptions = pollOptions.dropLast(1)
                            }) {
                                Text(
                                    L10n.t("－ 删选项"),
                                    color = AppColors.roseStrong,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        listOf(1, 3, 7).forEach { days ->
                            TextButton(onClick = { pollDays = days }) {
                                Text(
                                    text = L10n.tp(days, L10n.t("天")),
                                    color = if (pollDays == days) {
                                        AppColors.accentDark
                                    } else {
                                        MaterialTheme.colors.onSurface
                                            .copy(alpha = 0.55f)
                                    },
                                    fontWeight = if (pollDays == days) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            }
                        }
                    }
                    Text(
                        L10n.t("投票时长（到点自动结束）"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.6f),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = text.isNotBlank() && !publishing,
                        onClick = {
                            if (imageDataUrls.isNotEmpty() || pollEnabled) {
                                onError(
                                    L10n.t("草稿箱只存文字，图片和投票请直接发布"),
                                )
                            } else {
                                publishing = true
                                scope.launch {
                                    when (
                                        val result = client.saveDraft(
                                            text = text.trim(),
                                            visibility = visibility,
                                        )
                                    ) {
                                        is SocialResult.Success -> {
                                            localStore.clearDraft("post")
                                            onNotice(
                                                L10n.t("已存进草稿箱（服务器，换手机还在），在「我 → 草稿箱」里发"),
                                            )
                                            onDismiss()
                                        }
                                        is SocialResult.Failed -> {
                                            publishing = false
                                            onError(result.message)
                                        }
                                    }
                                }
                            }
                        },
                    ) {
                        Text(
                            L10n.t("📝 存草稿箱"),
                            color = socialAccentTextColor(),
                        )
                    }
                    Text(
                        L10n.t("草稿/定时只存文字"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.6f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        L10n.t("🕐 定时发布："),
                        style = MaterialTheme.typography.body2,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val nowMs = System.currentTimeMillis()
                    val tomorrow9 = java.util.Calendar.getInstance()
                        .apply {
                            add(java.util.Calendar.DAY_OF_YEAR, 1)
                            set(java.util.Calendar.HOUR_OF_DAY, 9)
                            set(java.util.Calendar.MINUTE, 0)
                            set(java.util.Calendar.SECOND, 0)
                            set(java.util.Calendar.MILLISECOND, 0)
                        }.timeInMillis
                    listOf<Pair<String, Long?>>(
                        L10n.t("立即") to null,
                        L10n.t("10 分钟后") to nowMs + 10 * 60_000L,
                        L10n.t("1 小时后") to nowMs + 3600_000L,
                        L10n.t("明天 9:00") to tomorrow9,
                    ).forEach { (label, at) ->
                        val selected = (publishAtMs == null && at == null) ||
                            (publishAtMs != null && at != null &&
                                kotlin.math.abs((publishAtMs ?: 0L) - at) <
                                120_000L)
                        TextButton(onClick = { publishAtMs = at }) {
                            Text(
                                label,
                                color = if (selected) {
                                    AppColors.accentDark
                                } else {
                                    MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.55f)
                                },
                                fontWeight = if (selected) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                if (publishAtMs != null) {
                    Text(
                        L10n.t("到点服务器自动发布，关掉应用也会发；图片和投票不能定时。"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.6f),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = L10n.t("谁能看"),
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.body2,
                )
                Row {
                    PostVisibility.entries.forEach { option ->
                        val selected = visibility == option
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
                                .clickable { visibility = option }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = option.label,
                                color = socialAccentTextColor(),
                                fontWeight = if (selected) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                }
                Text(
                    text = L10n.t("好友可见：只有你的好友和你自己能看；公开：所有登录用户都能看。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            val cleanPollOptions = pollOptions
                .map { it.trim() }.filter { it.isNotBlank() }
            TextButton(
                enabled = !publishing &&
                    (text.isNotBlank() || imageDataUrls.isNotEmpty()) &&
                    (!pollEnabled ||
                        (text.isNotBlank() &&
                            cleanPollOptions.size >= 2 &&
                            cleanPollOptions.distinct().size ==
                            cleanPollOptions.size)),
                onClick = {
                    val scheduledAt = publishAtMs
                    if (scheduledAt != null &&
                        (imageDataUrls.isNotEmpty() || pollEnabled)
                    ) {
                        onError(L10n.t("定时发布只存文字，图片和投票请立即发布"))
                    } else if (scheduledAt != null) {
                        publishing = true
                        scope.launch {
                            when (
                                val result = client.saveDraft(
                                    text = text.trim(),
                                    visibility = visibility,
                                    publishAtMs = scheduledAt,
                                )
                            ) {
                                is SocialResult.Success -> {
                                    localStore.clearDraft("post")
                                    onNotice(
                                        L10n.t("已定时，到点自动发布（关掉应用也会发）"),
                                    )
                                    onDismiss()
                                }
                                is SocialResult.Failed -> {
                                    publishing = false
                                    onError(result.message)
                                }
                            }
                        }
                    } else {
                    publishing = true
                    scope.launch {
                        when (
                            val result = client.createPost(
                                text = text.trim(),
                                imageDataUrls = imageDataUrls,
                                visibility = visibility,
                                pollOptions = if (pollEnabled) {
                                    cleanPollOptions
                                } else {
                                    emptyList()
                                },
                                pollEndsAtMs = if (pollEnabled) {
                                    System.currentTimeMillis() +
                                        pollDays * 24L * 3600L * 1000L
                                } else {
                                    null
                                },
                            )
                        ) {
                            is SocialResult.Success -> {
                                localStore.clearDraft("post")
                                onPublished(result.data)
                            }
                            is SocialResult.Failed -> {
                                publishing = false
                                onError(result.message)
                            }
                        }
                    }
                    }
                },
            ) {
                Text(
                    when {
                        publishing -> L10n.t("发布中…")
                        publishAtMs != null -> L10n.t("定时发布")
                        else -> L10n.t("发布")
                    },
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(L10n.t("先存草稿"))
            }
        },
    )
}

/** 搜索用户与动态（话题点击也进这里）。 */
@Composable
fun SocialSearchScreen(
    client: SocialClient,
    initialQuery: String,
    myAccountId: String?,
    followingIds: Set<String>,
    onToggleFollow: (String) -> Unit,
    onOpenPost: (String) -> Unit,
    onHashtag: (String) -> Unit,
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf(initialQuery) }
    var users by remember { mutableStateOf<List<SocialUser>>(emptyList()) }
    var posts by remember { mutableStateOf<List<SocialPost>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val searchContext = LocalContext.current
    val localStore = remember(searchContext) {
        SocialLocalStore(searchContext)
    }

    var history by remember { mutableStateOf(localStore.searchHistory()) }
    var hot by remember {
        mutableStateOf<List<app.paralino.android.interop.social.HotTopic>>(
            emptyList(),
        )
    }
    LaunchedEffect(Unit) {
        when (val result = client.hotTopics()) {
            is SocialResult.Success -> hot = result.data
            is SocialResult.Failed -> Unit
        }
    }
    fun runSearch(keyword: String) {
        if (keyword.isBlank()) return
        history = localStore.addSearchHistory(keyword)
        loading = true
        scope.launch {
            when (val result = client.search(keyword)) {
                is SocialResult.Success -> {
                    users = result.data.users
                    posts = result.data.posts
                    error = null
                }
                is SocialResult.Failed -> error = result.message
            }
            loading = false
            searched = true
        }
    }
    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) runSearch(initialQuery)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = L10n.t("搜索"), onBack = onBack)
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(60) },
                placeholder = { Text(L10n.t("搜用户、动态、话题…")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.width(8.dp))
            SocialPrimaryButton(
                text = L10n.t("搜索"),
                enabled = query.isNotBlank() && !loading,
            ) { runSearch(query.trim()) }
        }
        error?.let {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SocialErrorBar(it)
            }
        }
        if (!searched && !loading) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                if (history.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            L10n.t("搜索历史"),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.subtitle1,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            history = localStore.clearSearchHistory()
                        }) {
                            Text(
                                L10n.t("清空"),
                                color = AppColors.roseStrong,
                            )
                        }
                    }
                    history.forEach { word ->
                        Text(
                            text = word,
                            color = socialAccentTextColor(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    query = word
                                    runSearch(word)
                                }
                                .padding(vertical = 7.dp),
                        )
                    }
                }
                if (hot.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        L10n.t("🔥 热门话题"),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.subtitle1,
                    )
                    hot.forEachIndexed { index, topic ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    query = "#" + topic.tag
                                    runSearch("#" + topic.tag)
                                }
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = (index + 1).toString(),
                                fontWeight = FontWeight.Bold,
                                color = if (index < 3) {
                                    AppColors.roseStrong
                                } else {
                                    MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.55f)
                                },
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "#" + topic.tag,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                            Text(
                                text = L10n.tp(
                                    topic.count,
                                    L10n.t(" 条"),
                                ),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.55f),
                            )
                        }
                    }
                }
            }
        }
        when {
            loading -> SocialLoading(L10n.t("搜索中…"))
            searched && users.isEmpty() && posts.isEmpty() ->
                SocialEmpty(L10n.t("没搜到。换个词试试，或检查是不是打错了。"))
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (users.isNotEmpty()) {
                    item {
                        Text(
                            L10n.t("用户"),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.subtitle1,
                        )
                    }
                    items(users, key = { it.accountId }) { user ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colors.surface)
                                .border(
                                    1.dp,
                                    socialBorderColor(),
                                    RoundedCornerShape(14.dp),
                                )
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SocialAvatar(user.nickname, sizeDp = 40)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    user.nickname,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                user.masked?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.caption,
                                        color = MaterialTheme.colors.onSurface
                                            .copy(alpha = 0.55f),
                                    )
                                }
                            }
                            if (user.accountId != myAccountId) {
                                TextButton(
                                    onClick = { onToggleFollow(user.accountId) },
                                ) {
                                    Text(
                                        if (user.accountId in followingIds) {
                                            L10n.t("已关注")
                                        } else {
                                            L10n.t("＋ 关注")
                                        },
                                        color = socialAccentTextColor(),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
                if (posts.isNotEmpty()) {
                    item {
                        Text(
                            L10n.t("动态"),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.subtitle1,
                        )
                    }
                    items(posts, key = { it.id }) { post ->
                        PostCard(
                            client = client,
                            post = post,
                            myAccountId = myAccountId,
                            isFollowing = post.authorId in followingIds,
                            onToggleFollow = { onToggleFollow(post.authorId) },
                            onOpenDetail = { onOpenPost(post.id) },
                            onPostChanged = { updated ->
                                posts = posts.map {
                                    if (it.id == updated.id) updated else it
                                }
                            },
                            onPostDeleted = { deletedId ->
                                posts = posts.filterNot { it.id == deletedId }
                            },
                            onHashtag = onHashtag,
                            onError = { error = it },
                            onNotice = {},
                            localStore = localStore,
                        )
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}
