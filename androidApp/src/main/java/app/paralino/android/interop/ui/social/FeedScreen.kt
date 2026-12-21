package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Divider
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    initialPostId: String? = null,
) {
    var posts by remember { mutableStateOf<List<SocialPost>>(emptyList()) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var followingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showCompose by remember { mutableStateOf(false) }
    var detailPostId by remember(initialPostId) {
        mutableStateOf(initialPostId)
    }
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
                SocialAvatar(post.authorName, accountId = post.authorId)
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
                        SocialAvatar(comment.authorName, sizeDp = 36, accountId = comment.authorId)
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

/**
 * 本页新文案的中英对照：词典在 L10nEn.kt，本次只改本文件，
 * 故新文案在此直接给英文，英文版不留中文残留；以后可并入词典。
 */
private fun postText(zh: String, en: String): String =
    if (L10n.isEnglish()) en else zh

/**
 * 发动态全屏编辑页（微信式，修复轮5）：顶部取消/发表、正文无框输入、
 * 九宫格图片预览可删可加、所在位置/谁可以看/提醒谁看列表行；
 * #话题/@好友/投票/草稿箱/定时发布入口全部保留。
 * 函数名保留 ComposePostDialog，调用方不用改。
 */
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
    var friendNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var friendsLoaded by remember { mutableStateOf(false) }
    var remindNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var locationText by remember { mutableStateOf("") }
    // 当前展开的列表行：location/visibility/remind/poll/schedule。
    var expanded by remember { mutableStateOf<String?>(null) }
    var pollEnabled by remember { mutableStateOf(false) }
    var pollOptions by remember {
        mutableStateOf(listOf("", ""))
    }
    var pollDays by remember { mutableStateOf(3) }

    fun toggleSection(section: String) {
        expanded = if (expanded == section) null else section
    }

    fun loadFriends() {
        if (friendsLoaded) return
        scope.launch {
            when (
                val result = ServerConfig.friendClient(context).list()
            ) {
                is FriendResult.Success -> friendNames =
                    result.data.friends.map { it.displayTitle }
                is FriendResult.Failed -> friendNames = emptyList()
            }
            friendsLoaded = true
        }
    }

    // 所在位置没有单独字段，附在正文末尾一起发出（草稿/定时同样）。
    fun finalText(): String {
        val body = text.trim()
        val location = locationText.trim()
        if (location.isEmpty()) return body
        val suffix = "\n📍 $location"
        return if (body.length + suffix.length <= 2000) {
            body + suffix
        } else {
            body.take(2000 - suffix.length).trimEnd() + suffix
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            val alreadyPicked = imageDataUrls.size
            scope.launch {
                val picked = mutableListOf<String>()
                for (uri in uris.take(9 - alreadyPicked)) {
                    val dataUrl = imageUriToDataUrl(context, uri)
                    if (dataUrl == null) {
                        onError(L10n.t("有一张图片读不了或太大了，已跳过"))
                    } else {
                        picked += dataUrl
                    }
                }
                imageDataUrls = (imageDataUrls + picked).take(9)
                if (uris.size > 9 - alreadyPicked) {
                    onError(L10n.t("一次最多发 9 张图片"))
                }
            }
        }
    }

    fun saveToDraftBox() {
        if (imageDataUrls.isNotEmpty() || pollEnabled) {
            onError(L10n.t("草稿箱只存文字，图片和投票请直接发布"))
            return
        }
        publishing = true
        scope.launch {
            when (
                val result = client.saveDraft(
                    text = finalText(),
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

    val cleanPollOptions = pollOptions
        .map { it.trim() }.filter { it.isNotBlank() }
    val canPublish = !publishing &&
        (text.isNotBlank() || imageDataUrls.isNotEmpty()) &&
        (!pollEnabled ||
            (text.isNotBlank() &&
                cleanPollOptions.size >= 2 &&
                cleanPollOptions.distinct().size ==
                cleanPollOptions.size))

    fun publish() {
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
                        text = finalText(),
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
                        text = finalText(),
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
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background)
                .statusBarsPadding()
                .imePadding(),
        ) {
            // 顶部：左取消，右发表（嫩红按钮）。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    enabled = !publishing,
                    onClick = onDismiss,
                ) {
                    Text(
                        L10n.t("取消"),
                        fontSize = 16.sp,
                        color = MaterialTheme.colors.onSurface,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (canPublish) {
                                AppColors.accentDark
                            } else {
                                AppColors.accentDark.copy(alpha = 0.35f)
                            },
                        )
                        .clickable(enabled = canPublish) { publish() }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(
                        when {
                            publishing -> L10n.t("发布中…")
                            publishAtMs != null ->
                                postText("定时发布", "Schedule")
                            else -> postText("发表", "Post")
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                // 正文：无框输入，微信式占位文案。
                BasicTextField(
                    value = text,
                    onValueChange = {
                        text = it.take(2000)
                        localStore.saveDraft("post", text)
                    },
                    textStyle = TextStyle(
                        color = MaterialTheme.colors.onSurface,
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                    ),
                    cursorBrush = SolidColor(AppColors.accentDark),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 110.dp)
                        .padding(top = 8.dp),
                    decorationBox = { innerTextField ->
                        Box {
                            if (text.isEmpty()) {
                                Text(
                                    postText(
                                        "这一刻的想法…",
                                        "Share this moment…",
                                    ),
                                    fontSize = 16.sp,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.4f),
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        text = (text + L10n.t(" #话题 ")).take(2000)
                        localStore.saveDraft("post", text)
                    }) {
                        Text(
                            L10n.t("# 话题"),
                            color = socialAccentTextColor(),
                        )
                    }
                    TextButton(onClick = {
                        expanded = "remind"
                        loadFriends()
                    }) {
                        Text(
                            L10n.t("@ 好友"),
                            color = socialAccentTextColor(),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (text.isNotEmpty()) {
                        Text(
                            text = L10n.tp(text.length, L10n.t(" / 2000")),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.45f),
                        )
                    }
                }
                // 九宫格图片预览：点 ✕ 删一张，点 ＋ 继续加（最多 9 张）。
                val gridCells: List<String?> = imageDataUrls +
                    if (imageDataUrls.size < 9) listOf(null) else emptyList()
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    gridCells.chunked(3).forEachIndexed { rowIndex, rowCells ->
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(6.dp),
                        ) {
                            rowCells.forEachIndexed { columnIndex, dataUrl ->
                                val imageIndex = rowIndex * 3 + columnIndex
                                if (dataUrl == null) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(socialInsetColor())
                                            .clickable {
                                                imagePicker.launch("image/*")
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "＋",
                                            fontSize = 30.sp,
                                            color = MaterialTheme.colors
                                                .onSurface.copy(alpha = 0.45f),
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(4.dp)),
                                    ) {
                                        ComposeImageThumb(
                                            dataUrl = dataUrl,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(20.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    Color.Black
                                                        .copy(alpha = 0.55f),
                                                )
                                                .clickable {
                                                    imageDataUrls =
                                                        imageDataUrls
                                                            .filterIndexed {
                                                                    index, _ ->
                                                                index !=
                                                                    imageIndex
                                                            }
                                                },
                                            contentAlignment =
                                                Alignment.Center,
                                        ) {
                                            Text(
                                                "✕",
                                                fontSize = 11.sp,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(3 - rowCells.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                // 微信式列表行组一：所在位置 / 谁可以看 / 提醒谁看。
                ComposeListGroup {
                    ComposeListRow(
                        icon = "📍",
                        title = postText("所在位置", "Location"),
                        value = locationText.trim().ifEmpty {
                            postText("不显示位置", "No location")
                        },
                        expanded = expanded == "location",
                        onClick = { toggleSection("location") },
                    )
                    if (expanded == "location") {
                        Column(
                            modifier = Modifier.padding(
                                horizontal = 16.dp,
                                vertical = 10.dp,
                            ),
                        ) {
                            OutlinedTextField(
                                value = locationText,
                                onValueChange = {
                                    locationText = it.take(40)
                                },
                                placeholder = {
                                    Text(
                                        postText(
                                            "输入位置名称（如：县城广场）",
                                            "Enter a place name",
                                        ),
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                            )
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                Text(
                                    postText(
                                        "位置会附在正文末尾一起发出。",
                                        "The location is added to " +
                                            "the end of your post.",
                                    ),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.6f),
                                    modifier = Modifier.weight(1f),
                                )
                                if (locationText.isNotBlank()) {
                                    TextButton(
                                        onClick = { locationText = "" },
                                    ) {
                                        Text(
                                            postText(
                                                "清除位置",
                                                "Clear location",
                                            ),
                                            color = AppColors.roseStrong,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    ComposeListDivider()
                    ComposeListRow(
                        icon = "👥",
                        title = postText("谁可以看", "Who can see this"),
                        value = visibility.label,
                        expanded = expanded == "visibility",
                        onClick = { toggleSection("visibility") },
                    )
                    if (expanded == "visibility") {
                        Column(
                            modifier = Modifier.padding(
                                horizontal = 16.dp,
                                vertical = 10.dp,
                            ),
                        ) {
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
                                            .clickable {
                                                visibility = option
                                            }
                                            .padding(
                                                horizontal = 14.dp,
                                                vertical = 7.dp,
                                            ),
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
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.6f),
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                    ComposeListDivider()
                    ComposeListRow(
                        icon = "🔔",
                        title = postText("提醒谁看", "Remind who to see"),
                        value = remindNames.joinToString("、")
                            .ifEmpty { postText("未提醒", "None") },
                        expanded = expanded == "remind",
                        onClick = {
                            toggleSection("remind")
                            loadFriends()
                        },
                    )
                    if (expanded == "remind") {
                        Column(
                            modifier = Modifier.padding(
                                horizontal = 16.dp,
                                vertical = 10.dp,
                            ),
                        ) {
                            Text(
                                postText(
                                    "点好友名字提醒他看（会把 @昵称 写进正文，再点一次取消）。",
                                    "Tap a friend to remind them " +
                                        "(@name is added to your post; " +
                                        "tap again to remove).",
                                ),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.6f),
                            )
                            if (!friendsLoaded) {
                                Text(
                                    L10n.t("加载中…"),
                                    style = MaterialTheme.typography.body2,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.65f),
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            } else if (friendNames.isEmpty()) {
                                Text(
                                    text = L10n.t("还没有好友可 @，也可以直接手写 @昵称。"),
                                    style = MaterialTheme.typography.body2,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.65f),
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            } else {
                                friendNames.take(12).forEach { name ->
                                    val reminded = name in remindNames
                                    Row(
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (reminded) {
                                                    remindNames =
                                                        remindNames - name
                                                    text = text
                                                        .replace("@$name ", "")
                                                        .replace("@$name", "")
                                                } else {
                                                    remindNames =
                                                        remindNames + name
                                                    text = (text + "@$name ")
                                                        .take(2000)
                                                }
                                                localStore.saveDraft(
                                                    "post",
                                                    text,
                                                )
                                            }
                                            .padding(vertical = 8.dp),
                                    ) {
                                        Text(
                                            text = "@$name",
                                            color = socialAccentTextColor(),
                                            fontWeight = if (reminded) {
                                                FontWeight.Bold
                                            } else {
                                                FontWeight.Normal
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (reminded) {
                                            Text(
                                                "✓",
                                                color =
                                                    socialAccentTextColor(),
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                // 列表行组二：投票 / 草稿箱 / 定时发布（原功能入口不丢）。
                ComposeListGroup {
                    ComposeListRow(
                        icon = "🗳",
                        title = postText("投票", "Poll"),
                        value = if (pollEnabled) {
                            postText("已添加", "Added")
                        } else {
                            postText("未添加", "Not added")
                        },
                        expanded = expanded == "poll",
                        onClick = { toggleSection("poll") },
                    )
                    if (expanded == "poll") {
                        Column(
                            modifier = Modifier.padding(
                                horizontal = 16.dp,
                                vertical = 10.dp,
                            ),
                        ) {
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = {
                                        pollEnabled = !pollEnabled
                                    },
                                ) {
                                    Text(
                                        if (pollEnabled) {
                                            postText(
                                                "取消投票",
                                                "Remove poll",
                                            )
                                        } else {
                                            postText("加投票", "Add a poll")
                                        },
                                        color = socialAccentTextColor(),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (pollEnabled) {
                                    Text(
                                        L10n.t("正文就是问题，下面填选项"),
                                        style = MaterialTheme.typography
                                            .caption,
                                        color = MaterialTheme.colors
                                            .onSurface.copy(alpha = 0.6f),
                                    )
                                }
                            }
                            if (pollEnabled) {
                                pollOptions.forEachIndexed { index, option ->
                                    OutlinedTextField(
                                        value = option,
                                        onValueChange = { value ->
                                            pollOptions =
                                                pollOptions.mapIndexed {
                                                        i, old ->
                                                    if (i == index) {
                                                        value.take(40)
                                                    } else {
                                                        old
                                                    }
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
                                Row(
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    if (pollOptions.size < 6) {
                                        TextButton(onClick = {
                                            pollOptions = pollOptions + ""
                                        }) {
                                            Text(
                                                L10n.t("＋ 加选项"),
                                                color =
                                                    socialAccentTextColor(),
                                            )
                                        }
                                    }
                                    if (pollOptions.size > 2) {
                                        TextButton(onClick = {
                                            pollOptions =
                                                pollOptions.dropLast(1)
                                        }) {
                                            Text(
                                                L10n.t("－ 删选项"),
                                                color = AppColors.roseStrong,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    listOf(1, 3, 7).forEach { days ->
                                        TextButton(
                                            onClick = { pollDays = days },
                                        ) {
                                            Text(
                                                text = L10n.tp(
                                                    days,
                                                    L10n.t("天"),
                                                ),
                                                color = if (
                                                    pollDays == days
                                                ) {
                                                    AppColors.accentDark
                                                } else {
                                                    MaterialTheme.colors
                                                        .onSurface
                                                        .copy(alpha = 0.55f)
                                                },
                                                fontWeight = if (
                                                    pollDays == days
                                                ) {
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
                        }
                    }
                    ComposeListDivider()
                    ComposeListRow(
                        icon = "📝",
                        title = postText("存草稿箱", "Save to drafts"),
                        value = postText("只存文字", "Text only"),
                        expanded = false,
                        onClick = {
                            if (text.isNotBlank() && !publishing) {
                                saveToDraftBox()
                            }
                        },
                    )
                    ComposeListDivider()
                    val scheduleValue = when {
                        publishAtMs == null -> L10n.t("立即")
                        (publishAtMs ?: 0L) -
                            System.currentTimeMillis() < 30 * 60_000L ->
                            postText("10 分钟后", "In 10 minutes")
                        (publishAtMs ?: 0L) -
                            System.currentTimeMillis() < 3 * 3600_000L ->
                            postText("1 小时后", "In 1 hour")
                        else -> postText("明天 9:00", "Tomorrow 9:00")
                    }
                    ComposeListRow(
                        icon = "🕐",
                        title = postText("定时发布", "Schedule post"),
                        value = scheduleValue,
                        expanded = expanded == "schedule",
                        onClick = { toggleSection("schedule") },
                    )
                    if (expanded == "schedule") {
                        Column(
                            modifier = Modifier.padding(
                                horizontal = 16.dp,
                                vertical = 10.dp,
                            ),
                        ) {
                            val nowMs = System.currentTimeMillis()
                            val tomorrow9 =
                                java.util.Calendar.getInstance().apply {
                                    add(java.util.Calendar.DAY_OF_YEAR, 1)
                                    set(java.util.Calendar.HOUR_OF_DAY, 9)
                                    set(java.util.Calendar.MINUTE, 0)
                                    set(java.util.Calendar.SECOND, 0)
                                    set(java.util.Calendar.MILLISECOND, 0)
                                }.timeInMillis
                            // 两行排布，英文长标签也不溢出。
                            Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
                            listOf<Pair<String, Long?>>(
                                    L10n.t("立即") to null,
                                    postText(
                                        "10 分钟后",
                                        "In 10 min",
                                    ) to nowMs + 10 * 60_000L,
                                    postText(
                                        "1 小时后",
                                        "In 1 hour",
                                    ) to nowMs + 3600_000L,
                                    postText(
                                        "明天 9:00",
                                        "Tomorrow 9:00",
                                    ) to tomorrow9,
                            ).chunked(2).forEach { rowOptions ->
                                Row {
                                rowOptions.forEach { (label, at) ->
                                    val selected =
                                        (publishAtMs == null && at == null) ||
                                            (publishAtMs != null &&
                                                at != null &&
                                                kotlin.math.abs(
                                                    (publishAtMs ?: 0L) - at,
                                                ) < 120_000L)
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
                                            .clickable {
                                                publishAtMs = at
                                            }
                                            .padding(
                                                horizontal = 11.dp,
                                                vertical = 6.dp,
                                            ),
                                    ) {
                                        Text(
                                            label,
                                            color = socialAccentTextColor(),
                                            fontWeight = if (selected) {
                                                FontWeight.Bold
                                            } else {
                                                FontWeight.Normal
                                            },
                                            fontSize = 13.sp,
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }
                                }
                            }
                            }
                            Text(
                                if (publishAtMs != null) {
                                    L10n.t("到点服务器自动发布，关掉应用也会发；图片和投票不能定时。")
                                } else {
                                    L10n.t("草稿/定时只存文字")
                                },
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.6f),
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(36.dp))
            }
        }
    }
}

/** 微信式列表行组：白卡圆角 + 粉调细边（深色主题自动跟随）。 */
@Composable
private fun ComposeListGroup(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colors.surface)
            .border(1.dp, socialBorderColor(), RoundedCornerShape(12.dp)),
    ) { content() }
}

@Composable
private fun ComposeListDivider() {
    Divider(
        color = socialBorderColor().copy(alpha = 0.6f),
        modifier = Modifier.padding(start = 48.dp),
    )
}

/** 微信式列表行：图标 + 标题 + 右侧当前值 + 箭头，点按展开。 */
@Composable
private fun ComposeListRow(
    icon: String,
    title: String,
    value: String,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(icon, fontSize = 17.sp)
        Spacer(Modifier.width(12.dp))
        Text(
            title,
            fontSize = 15.sp,
            color = MaterialTheme.colors.onSurface,
        )
        Spacer(Modifier.weight(1f))
        Text(
            value,
            fontSize = 14.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (expanded) "⌄" else "›",
            fontSize = 16.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
        )
    }
}

/** 已选图片的本地预览：dataUrl 解码成缩略图（后台线程，采样到约 400px）。 */
@Composable
private fun ComposeImageThumb(
    dataUrl: String,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        dataUrl,
    ) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val bytes = Base64.decode(
                    dataUrl.substringAfter(",", ""),
                    Base64.DEFAULT,
                )
                val bounds = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (
                    maxOf(bounds.outWidth, bounds.outHeight) /
                    (sample * 2) >= 400
                ) {
                    sample *= 2
                }
                BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()
        }
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = postText("图片", "Photo"),
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(modifier.background(socialInsetColor()))
    }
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
                            SocialAvatar(user.nickname, sizeDp = 40, accountId = user.accountId)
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
