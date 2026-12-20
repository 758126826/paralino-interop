package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import app.paralino.android.interop.social.PostVisibility
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialFavorite
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.android.interop.social.SocialResult
import app.paralino.android.interop.social.SocialVideo
import app.paralino.android.interop.social.VideoCollection
import app.paralino.android.interop.social.VideoComment
import app.paralino.core.ui.theme.AppColors
import java.io.File
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 发现 · 短视频（抖音式）：竖屏上下滑视频流（VideoView，
 * 带账号令牌鉴权头，当前页自动播放/循环，点画面暂停/继续）、
 * 点赞/评论/关注/收藏、发布短视频（拍摄或相册上传，≤30MB mp4）。
 */
@Composable
fun VideoFeedScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    myAccountId: String?,
    onBack: () -> Unit,
) {
    var videos by remember { mutableStateOf<List<SocialVideo>>(emptyList()) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var followingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showPublish by remember { mutableStateOf(false) }
    var feedTab by remember { mutableStateOf(1) } // 0关注 1推荐
    var showCollections by remember { mutableStateOf(false) }
    var collectionTitle by remember { mutableStateOf<String?>(null) }
    var commentVideo by remember { mutableStateOf<SocialVideo?>(null) }
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { videos.size })

    fun refresh() {
        collectionTitle = null
        loading = true
        scope.launch {
            when (val result = client.videoFeed()) {
                is SocialResult.Success -> {
                    videos = if (feedTab == 0) {
                        result.data.videos.filter {
                            it.authorId in followingIds ||
                                it.authorId == myAccountId
                        }
                    } else {
                        result.data.videos
                    }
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
    // 滑到倒数第二条预加载下一页。
    LaunchedEffect(pagerState.currentPage, videos.size) {
        if (videos.isNotEmpty() &&
            pagerState.currentPage >= videos.size - 2 &&
            nextCursor != null
        ) {
            when (val result = client.videoFeed(cursor = nextCursor)) {
                is SocialResult.Success -> {
                    val known = videos.map { it.id }.toSet()
                    videos = videos +
                        result.data.videos.filterNot { it.id in known }
                    nextCursor = result.data.nextCursor
                }
                is SocialResult.Failed -> Unit
            }
        }
    }

    fun updateVideo(updated: SocialVideo) {
        videos = videos.map { if (it.id == updated.id) updated else it }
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
                    notice = if (follow) L10n.t("已关注") else L10n.t("已取消关注")
                }
                is SocialResult.Failed -> error = result.message
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // 抖音式顶栏：黑底，左返回，中「关注 / 推荐」，右合集/发布。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text("‹", color = Color.White, fontSize = 26.sp)
            }
            Spacer(Modifier.weight(1f))
            listOf(L10n.t("关注"), L10n.t("推荐")).forEachIndexed { idx, label ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        label,
                        color = if (feedTab == idx) Color.White
                        else Color.White.copy(alpha = 0.55f),
                        fontSize = 17.sp,
                        fontWeight = if (feedTab == idx) FontWeight.Bold
                        else FontWeight.Normal,
                        modifier = Modifier
                            .clickable {
                                feedTab = idx
                                if (idx == 0 && followingIds.isEmpty()) {
                                    notice = L10n.t("还没关注任何人，先在推荐里关注作者")
                                }
                                refresh()
                            }
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                    Box(
                        Modifier
                            .size(width = 28.dp, height = 3.dp)
                            .background(
                                if (feedTab == idx) AppColors.rose
                                else Color.Transparent,
                                RoundedCornerShape(2.dp),
                            ),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { showCollections = true }) {
                Text("🎬", fontSize = 18.sp)
            }
            TextButton(onClick = { showPublish = true }) {
                Text(
                    "＋",
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        collectionTitle?.let {
            Text(
                L10n.tp(L10n.t("合集 · "), it),
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.body2,
            )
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
                loading && videos.isEmpty() -> SocialLoading(
                    L10n.t("视频加载中…"),
                )
                videos.isEmpty() -> SocialEmpty(
                    L10n.t("还没有短视频。点右上角「发布」，") +
                        L10n.t("拍一条或从相册选一条发出来吧。"),
                )
                else -> VerticalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val video = videos[page]
                    VideoPage(
                        client = client,
                        localStore = localStore,
                        video = video,
                        isCurrent = pagerState.currentPage == page,
                        mine = myAccountId != null &&
                            video.authorId == myAccountId,
                        isFollowing = video.authorId in followingIds,
                        favorited = localStore.isFavorite("video:${video.id}"),
                        onToggleFollow = { toggleFollow(video.authorId) },
                        onVideoChanged = ::updateVideo,
                        onOpenComments = { commentVideo = video },
                        onToggleFavorite = {
                            val nowFavorite = localStore.toggleFavorite(
                                SocialFavorite(
                                    id = "video:${video.id}",
                                    kind = "video",
                                    title = video.authorName,
                                    body = video.caption.ifBlank {
                                        L10n.t("[短视频]")
                                    },
                                ),
                            )
                            notice = if (nowFavorite) {
                                L10n.t("已收藏到本机（我 → 我的收藏）")
                            } else {
                                L10n.t("已取消收藏")
                            }
                            updateVideo(video)
                        },
                        onError = { error = it },
                        onNotice = { notice = it },
                    )
                }
            }
        }
    }

    if (showCollections) {
        VideoCollectionsDialog(
            client = client,
            onDismiss = { showCollections = false },
            onOpenCollection = { collection ->
                showCollections = false
                if (collection.videos.isEmpty()) {
                    notice = L10n.t("这个合集里还没有你能看的视频")
                } else {
                    videos = collection.videos
                    nextCursor = null
                    collectionTitle = collection.title
                    notice = L10n.tp(
                        L10n.t("正在看合集「"),
                        collection.title,
                        L10n.t("」，上下滑连着看；点刷新回视频流"),
                    )
                    scope.launch { pagerState.scrollToPage(0) }
                }
            },
            onNotice = { notice = it },
            onError = { error = it },
        )
    }
    if (showPublish) {
        PublishVideoDialog(
            client = client,
            localStore = localStore,
            onDismiss = { showPublish = false },
            onPublished = { video ->
                showPublish = false
                videos = listOf(video) + videos.filterNot { it.id == video.id }
                notice = L10n.t("短视频已发布")
            },
            onError = { error = it },
        )
    }
    commentVideo?.let { video ->
        VideoCommentsDialog(
            client = client,
            video = video,
            onDismiss = { commentVideo = null },
            onCommentCountChanged = { count ->
                updateVideo(video.copy(commentCount = count))
            },
            onError = { error = it },
        )
    }
}

@Composable
private fun VideoPage(
    client: SocialClient,
    localStore: SocialLocalStore,
    video: SocialVideo,
    isCurrent: Boolean,
    mine: Boolean,
    isFollowing: Boolean,
    favorited: Boolean,
    onToggleFollow: () -> Unit,
    onVideoChanged: (SocialVideo) -> Unit,
    onOpenComments: () -> Unit,
    onToggleFavorite: () -> Unit,
    onError: (String) -> Unit,
    onNotice: (String) -> Unit = onError,
) {
    val scope = rememberCoroutineScope()
    var paused by remember(video.id) { mutableStateOf(false) }
    var videoView by remember(video.id) { mutableStateOf<VideoView?>(null) }
    var playError by remember(video.id) { mutableStateOf<String?>(null) }
    var showReport by remember(video.id) { mutableStateOf(false) }
    var showShare by remember(video.id) { mutableStateOf(false) }
    var showAddToCollection by remember(video.id) { mutableStateOf(false) }
    var heartBurst by remember(video.id) { mutableStateOf(false) }
    var progress by remember(video.id) { mutableStateOf(0f) }
    var prepared by remember(video.id) { mutableStateOf(false) }
    // 第5轮：倍速/静音本机记忆，换视频/重开都沿用。
    var speed by remember { mutableStateOf(localStore.videoSpeed()) }
    var muted by remember { mutableStateOf(localStore.videoMuted()) }
    var playerRef by remember(video.id) {
        mutableStateOf<android.media.MediaPlayer?>(null)
    }
    fun applyPlaybackPrefs() {
        val player = playerRef ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                player.playbackParams = player.playbackParams
                    .setSpeed(speed)
            }
        }
        runCatching {
            if (muted) player.setVolume(0f, 0f)
            else player.setVolume(1f, 1f)
        }
    }
    LaunchedEffect(speed, muted, playerRef) { applyPlaybackPrefs() }

    fun setLiked(target: Boolean) {
        if (video.liked == target) return
        onVideoChanged(
            video.copy(
                liked = target,
                likeCount = (video.likeCount +
                    if (target) 1 else -1).coerceAtLeast(0),
            ),
        )
        scope.launch {
            when (val result = client.likeVideo(video.id, target)) {
                is SocialResult.Success -> onVideoChanged(
                    video.copy(
                        liked = result.data.second,
                        likeCount = if (result.data.first >= 0) {
                            result.data.first
                        } else {
                            (video.likeCount +
                                if (target) 1 else -1).coerceAtLeast(0)
                        },
                    ),
                )
                is SocialResult.Failed -> {
                    onVideoChanged(video)
                    onError(result.message)
                }
            }
        }
    }

    // 进度条：只在当前页播放时每 500ms 读一次位置（省电）。
    LaunchedEffect(isCurrent, paused, videoView) {
        val view = videoView ?: return@LaunchedEffect
        while (isCurrent && !paused) {
            val duration = runCatching { view.duration }.getOrDefault(0)
            val position = runCatching { view.currentPosition }
                .getOrDefault(0)
            if (duration > 0) {
                progress = (position.toFloat() / duration)
                    .coerceIn(0f, 1f)
            }
            delay(500L)
        }
    }
    LaunchedEffect(heartBurst) {
        if (heartBurst) {
            delay(650L)
            heartBurst = false
        }
    }

    LaunchedEffect(isCurrent, paused, videoView) {
        val view = videoView ?: return@LaunchedEffect
        if (isCurrent && !paused) {
            runCatching { view.start() }
        } else {
            runCatching { view.pause() }
        }
    }
    DisposableEffect(video.id) {
        onDispose {
            runCatching { videoView?.stopPlayback() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val url = video.videoUrl
        if (url != null) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val headers = client.authToken()?.let { token ->
                            mapOf("Authorization" to "Bearer $token")
                        } ?: emptyMap()
                        setVideoURI(
                            Uri.parse(client.absoluteUrl(url)),
                            headers,
                        )
                        setOnPreparedListener { player ->
                            player.isLooping = true
                            playerRef = player
                            applyPlaybackPrefs()
                            prepared = true
                            if (isCurrent && !paused) start()
                        }
                        setOnErrorListener { _, _, _ ->
                            playError = L10n.t("这条视频播不了，上下滑看下一条")
                            true
                        }
                        videoView = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 封面：视频没准备好前先显示封面图，不黑屏干等。
        if (!prepared && video.coverUrl != null) {
            SocialRemoteImage(
                client = client,
                imageUrl = video.coverUrl,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        // 单击暂停/继续，双击点赞（透明层在视频上、按钮下）。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(video.id) {
                    detectTapGestures(
                        onTap = { paused = !paused },
                        onDoubleTap = {
                            heartBurst = true
                            setLiked(true)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (heartBurst) {
                Text("♥", fontSize = 96.sp, color = AppColors.rose)
            } else if (paused) {
                Text("▶", fontSize = 64.sp, color = Color.White)
            }
            playError?.let {
                Text(
                    text = it,
                    color = Color.White,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
        // 右侧操作列：点赞/评论/收藏/关注。
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            VideoAction(
                icon = if (video.liked) "♥" else "♡",
                label = video.likeCount.toString(),
                tint = if (video.liked) AppColors.rose else Color.White,
            ) { setLiked(!video.liked) }
            VideoAction(
                icon = "💬",
                label = video.commentCount.toString(),
                tint = Color.White,
                onClick = onOpenComments,
            )
            VideoAction(
                icon = "↗",
                label = L10n.t("分享"),
                tint = Color.White,
                onClick = { showShare = true },
            )
            VideoAction(
                icon = "🎬",
                label = L10n.t("合集"),
                tint = Color.White,
                onClick = { showAddToCollection = true },
            )
            VideoAction(
                icon = if (favorited) "★" else "☆",
                label = L10n.t("收藏"),
                tint = if (favorited) AppColors.accent else Color.White,
                onClick = onToggleFavorite,
            )
            VideoAction(
                icon = if (muted) "🔇" else "🔊",
                label = if (muted) L10n.t("已静音") else L10n.t("静音"),
                tint = Color.White,
            ) {
                muted = !muted
                localStore.saveVideoMuted(muted)
                onNotice(
                    if (muted) {
                        L10n.t("已静音，下次打开还是静音")
                    } else {
                        L10n.t("已取消静音")
                    },
                )
            }
            VideoAction(
                icon = "⏩",
                label = when (speed) {
                    0.5f -> "0.5x"
                    1.5f -> "1.5x"
                    2f -> "2x"
                    else -> "1x"
                },
                tint = Color.White,
            ) {
                speed = when (speed) {
                    1f -> 1.5f
                    1.5f -> 2f
                    2f -> 0.5f
                    else -> 1f
                }
                localStore.saveVideoSpeed(speed)
                onNotice(
                    L10n.tp(
                        L10n.t("播放速度 "),
                        when (speed) {
                            0.5f -> "0.5x"
                            1.5f -> "1.5x"
                            2f -> "2x"
                            else -> "1x"
                        },
                        L10n.t("，下次打开还用这个速度"),
                    ),
                )
            }
            if (!mine) {
                VideoAction(
                    icon = "⚑",
                    label = L10n.t("举报"),
                    tint = Color.White,
                    onClick = { showReport = true },
                )
            }
        }
        if (showShare) {
            FriendPickerDialog(
                title = L10n.t("分享这条视频给好友"),
                onDismiss = { showShare = false },
                onPick = { accountId, name ->
                    showShare = false
                    scope.launch {
                        when (
                            val result = client.sendDm(
                                toAccountId = accountId,
                                sharedVideoId = video.id,
                            )
                        ) {
                            is app.paralino.android.interop.social
                                .SocialResult.Success ->
                                onNotice(
                                    L10n.tp(L10n.t("已分享给 "), name),
                                )
                            is app.paralino.android.interop.social
                                .SocialResult.Failed ->
                                onError(result.message)
                        }
                    }
                },
            )
        }
        if (showReport) {
            SocialReportDialog(
                client = client,
                targetType = "video",
                targetId = video.id,
                onDismiss = { showReport = false },
                onNotice = onNotice,
                onError = onError,
            )
        }
        if (showAddToCollection) {
            AddToCollectionDialog(
                client = client,
                video = video,
                onDismiss = { showAddToCollection = false },
                onNotice = onNotice,
                onError = onError,
            )
        }
        // 左下作者 + 标题 + 关注。
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, end = 84.dp, bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SocialAvatar(video.authorName, sizeDp = 40)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = L10n.tp(L10n.t("@"), video.authorName),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
                if (!mine && video.authorId.isNotBlank()) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (isFollowing) {
                                    Color.White.copy(alpha = 0.25f)
                                } else {
                                    AppColors.accentDark
                                },
                            )
                            .clickable(onClick = onToggleFollow)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            if (isFollowing) L10n.t("已关注") else L10n.t("关注"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
            if (video.caption.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = video.caption,
                    color = Color.White,
                    style = MaterialTheme.typography.body1,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = socialTimeText(video.createdAtMs) +
                    L10n.t(" · 上下滑看更多，点画面暂停，双击点赞"),
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.caption,
            )
        }

        // 底部播放进度条（嫩粉）。
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(3.dp)
                .background(Color.White.copy(alpha = 0.25f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress)
                    .background(AppColors.rose),
            )
        }
    }
}

@Composable
private fun VideoAction(
    icon: String,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.35f))
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(icon, fontSize = 24.sp, color = tint)
        }
        Spacer(Modifier.height(3.dp))
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun VideoCommentsDialog(
    client: SocialClient,
    video: SocialVideo,
    onDismiss: () -> Unit,
    onCommentCountChanged: (Int) -> Unit,
    onError: (String) -> Unit,
) {
    var comments by remember(video.id) {
        mutableStateOf<List<VideoComment>>(emptyList())
    }
    var loading by remember(video.id) { mutableStateOf(true) }
    var input by remember(video.id) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(video.id) {
        when (val result = client.videoComments(video.id)) {
            is SocialResult.Success -> {
                comments = result.data
                onCommentCountChanged(result.data.size)
            }
            is SocialResult.Failed -> onError(result.message)
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                L10n.tp(L10n.t("评论（"), comments.size, L10n.t("）")),
            )
        },
        text = {
            Column {
                Box(modifier = Modifier.heightIn(max = 360.dp)) {
                    when {
                        loading -> SocialLoading(L10n.t("评论加载中…"))
                        comments.isEmpty() -> SocialEmpty(
                            L10n.t("还没有评论，来说第一句吧。"),
                        )
                        else -> LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(comments, key = { it.id }) { comment ->
                                Row {
                                    SocialAvatar(comment.authorName, sizeDp = 34)
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                comment.authorName,
                                                fontWeight = FontWeight.SemiBold,
                                                style = MaterialTheme.typography
                                                    .body2,
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                socialTimeText(
                                                    comment.createdAtMs,
                                                ),
                                                style = MaterialTheme.typography
                                                    .caption,
                                                color = MaterialTheme.colors
                                                    .onSurface
                                                    .copy(alpha = 0.55f),
                                            )
                                        }
                                        Text(comment.text)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it.take(500) },
                        placeholder = { Text(L10n.t("写评论…")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    SocialPrimaryButton(
                        text = if (sending) L10n.t("发送中…") else L10n.t("评论"),
                        enabled = input.isNotBlank() && !sending,
                    ) {
                        sending = true
                        scope.launch {
                            when (
                                val result =
                                    client.commentVideo(video.id, input.trim())
                            ) {
                                is SocialResult.Success -> {
                                    comments = comments + result.data
                                    onCommentCountChanged(comments.size)
                                    input = ""
                                }
                                is SocialResult.Failed ->
                                    onError(result.message)
                            }
                            sending = false
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(L10n.t("关闭")) }
        },
    )
}

/** 抖音式发布：全屏拍摄页（翻转/美颜/滤镜/相册）→ 发布页（标题#话题@定位谁能看）。 */
@Composable
private fun PublishVideoDialog(
    client: SocialClient,
    localStore: SocialLocalStore,
    onDismiss: () -> Unit,
    onPublished: (SocialVideo) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var caption by remember { mutableStateOf(localStore.draft("video")) }
    var locationText by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf(PostVisibility.FRIENDS) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var publishing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var frontCamera by remember { mutableStateOf(false) }
    var beauty by remember { mutableStateOf(true) }
    var filterIndex by remember { mutableStateOf(0) }
    val filterNames = listOf(
        L10n.t("原图"), L10n.t("清新"), L10n.t("暖阳"), L10n.t("胶片"),
    )
    val filterTints = listOf(
        Color.Transparent,
        Color(0x2233CCFF), Color(0x33FF9933), Color(0x33443322),
    )

    val albumPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri -> if (uri != null) pickedUri = uri }

    var captureFile by remember { mutableStateOf<File?>(null) }
    // 系统相机全链路：显式 Intent + EXTRA_OUTPUT + ClipData 授权，
    // 并给所有相机应用 grantUriPermission（包可见性已在清单声明）。
    val cameraCapture = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val file = captureFile
        when {
            file != null && file.length() > 0 ->
                pickedUri = Uri.fromFile(file)
            result.resultCode == android.app.Activity.RESULT_OK ->
                onError(L10n.t("相机没把视频写回来，换相册上传或重试拍摄"))
            else -> {
                file?.delete()
                onError(L10n.t("已取消拍摄，可点相册选视频"))
            }
        }
    }
    fun launchCamera() {
        val dir = File(context.cacheDir, "social-capture").apply { mkdirs() }
        val file = File(dir, "video_${System.currentTimeMillis()}.mp4")
        captureFile = file
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file,
        )
        val intent = android.content.Intent(
            android.provider.MediaStore.ACTION_VIDEO_CAPTURE,
        ).apply {
            putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            putExtra(android.provider.MediaStore.EXTRA_VIDEO_QUALITY, 1)
            putExtra(android.provider.MediaStore.EXTRA_DURATION_LIMIT, 600)
            if (frontCamera) {
                putExtra("android.intent.extras.CAMERA_FACING", 1)
                putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
            }
            addFlags(
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            clipData = android.content.ClipData.newRawUri("video", uri)
        }
        runCatching {
            context.packageManager.queryIntentActivities(intent, 0)
                .forEach { info ->
                    context.grantUriPermission(
                        info.activityInfo.packageName, uri,
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            if (intent.resolveActivity(context.packageManager) == null) {
                error("no camera")
            }
            cameraCapture.launch(intent)
        }.onFailure {
            onError(L10n.t("打不开相机：手机没有可用的相机应用，可改从相册选视频"))
        }
    }

    fun publish() {
        val uri = pickedUri ?: return
        publishing = true
        progress = 0f
        scope.launch {
            val meta = withContext(Dispatchers.IO) {
                runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        val duration = retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION,
                        )?.toLongOrNull()
                        val frame = retriever.getFrameAtTime(
                            0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        )
                        val cover = frame?.let { bmp ->
                            val scaled = if (bmp.width > 720) {
                                Bitmap.createScaledBitmap(
                                    bmp, 720,
                                    (bmp.height * 720 / bmp.width)
                                        .coerceAtLeast(1), true,
                                )
                            } else bmp
                            val out = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                            "data:image/jpeg;base64," + Base64.encodeToString(
                                out.toByteArray(), Base64.NO_WRAP,
                            )
                        }
                        duration to cover
                    } finally {
                        retriever.release()
                    }
                }.getOrNull()
            }
            val durationMs = meta?.first
            if (durationMs != null && durationMs > 600_000L) {
                publishing = false
                onError(L10n.t("视频太长了，最长 10 分钟，剪短一点再发"))
                return@launch
            }
            var readError: String? = null
            val dataUrl = withContext(Dispatchers.IO) {
                runCatching {
                    val mime = context.contentResolver.getType(uri)
                        ?: "video/mp4"
                    if (!mime.startsWith("video/") &&
                        uri.scheme != "file"
                    ) {
                        readError = L10n.t("选的不是视频文件，换一个视频")
                        return@runCatching null
                    }
                    val input = context.contentResolver.openInputStream(uri)
                    if (input == null) {
                        readError = L10n.t("视频读不了：文件可能已被删除，重新选一个")
                        return@runCatching null
                    }
                    input.use { stream ->
                        val out = StringBuilder("data:video/mp4;base64,")
                        val buf = ByteArray(3 * 1024 * 1024)
                        var total = 0L
                        while (true) {
                            var filled = 0
                            while (filled < buf.size) {
                                val n = stream.read(buf, filled, buf.size - filled)
                                if (n < 0) break
                                filled += n
                            }
                            if (filled == 0) break
                            total += filled
                            if (total > 100L * 1024 * 1024) {
                                readError = L10n.tp(
                                    L10n.t("视频超过 100MB（约 "),
                                    (total / 1024 / 1024).toString(),
                                    L10n.t("MB），剪短或压缩后再发"),
                                )
                                return@runCatching null
                            }
                            out.append(
                                Base64.encodeToString(
                                    buf, 0, filled, Base64.NO_WRAP,
                                ),
                            )
                            if (filled < buf.size) break
                        }
                        if (total == 0L) {
                            readError = L10n.t("视频是空文件，换一个")
                            return@runCatching null
                        }
                        out.toString()
                    }
                }.getOrElse {
                    readError = L10n.t("视频读取失败，重新选一个再试")
                    null
                }
            }
            if (dataUrl == null) {
                publishing = false
                onError(readError ?: L10n.t("视频读不了，换一个试试"))
                return@launch
            }
            val fullCaption = buildString {
                append(caption.trim())
                if (locationText.isNotBlank()) {
                    if (isNotEmpty()) append(" ")
                    append("📍").append(locationText.trim())
                }
            }
            when (
                val result = client.publishVideo(
                    caption = fullCaption,
                    videoDataUrl = dataUrl,
                    visibility = visibility,
                    durationMs = durationMs,
                    coverDataUrl = meta?.second,
                    onProgress = { progress = it },
                )
            ) {
                is SocialResult.Success -> {
                    localStore.clearDraft("video")
                    onPublished(result.data)
                }
                is SocialResult.Failed -> {
                    publishing = false
                    onError(result.message)
                }
            }
        }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!publishing) onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(
            modifier = Modifier.fillMaxSize()
                .background(Color.Black),
        ) {
            if (pickedUri == null) {
                // ---- 拍摄页 ----
                Box(
                    Modifier.fillMaxSize()
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color(0xFF2A1020), Color.Black),
                            ),
                        ),
                )
                if (filterTints[filterIndex] != Color.Transparent) {
                    Box(Modifier.fillMaxSize().background(filterTints[filterIndex]))
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.TopStart)
                        .padding(12.dp),
                ) { Text("✕", color = Color.White, fontSize = 22.sp) }
                Text(
                    L10n.t("拍视频"),
                    color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(top = 18.dp),
                )
                Column(
                    modifier = Modifier.align(Alignment.CenterEnd)
                        .padding(end = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    listOf(
                        "🔄" to L10n.t("翻转"),
                        "✨" to L10n.t("美颜"),
                        "🎨" to filterNames[filterIndex],
                    ).forEachIndexed { idx, (icon, label) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable {
                                when (idx) {
                                    0 -> frontCamera = !frontCamera
                                    1 -> beauty = !beauty
                                    else -> filterIndex =
                                        (filterIndex + 1) % filterNames.size
                                }
                            },
                        ) {
                            Text(icon, fontSize = 24.sp)
                            Text(
                                label + when {
                                    idx == 0 && frontCamera -> L10n.t("·前")
                                    idx == 1 && beauty -> L10n.t("·开")
                                    else -> ""
                                },
                                color = Color.White, fontSize = 11.sp,
                            )
                        }
                    }
                }
                Text(
                    L10n.t("点下方圆钮打开相机拍摄，最长 10 分钟"),
                    color = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.align(Alignment.Center),
                )
                Row(
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth().padding(bottom = 36.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable {
                            albumPicker.launch("video/*")
                        },
                    ) {
                        Text("🖼", fontSize = 28.sp)
                        Text(L10n.t("相册"), color = Color.White, fontSize = 12.sp)
                    }
                    Box(
                        modifier = Modifier.size(76.dp)
                            .clip(CircleShape)
                            .border(4.dp, Color.White, CircleShape)
                            .clickable { launchCamera() }
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(AppColors.rose),
                    )
                    Spacer(Modifier.size(48.dp))
                }
            } else {
                // ---- 发布页 ----
                Column(
                    modifier = Modifier.fillMaxSize()
                        .background(MaterialTheme.colors.background)
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { pickedUri = null }) {
                            Text("‹", fontSize = 24.sp)
                        }
                        Text(
                            L10n.t("发布"),
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !publishing,
                            onClick = { publish() },
                        ) {
                            Text(
                                if (publishing) {
                                    L10n.tp(
                                        L10n.t("发布中 "),
                                        (progress * 100).toInt().toString(),
                                        "%",
                                    )
                                } else {
                                    L10n.t("发布")
                                },
                                color = AppColors.rose,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (publishing) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            Modifier.fillMaxWidth().height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(socialInsetColor()),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(progress.coerceIn(0f, 1f))
                                    .height(6.dp)
                                    .background(AppColors.rose),
                            )
                        }
                        Text(
                            L10n.t("正在上传，别关页面；失败会说明原因可重试"),
                            style = MaterialTheme.typography.caption,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = caption,
                        onValueChange = {
                            caption = it.take(500)
                            localStore.saveDraft("video", caption)
                        },
                        placeholder = {
                            Text(L10n.t("添加标题…用 #话题 @好友"))
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("#日常", "#家人", "@").forEach { tag ->
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(50))
                                    .background(socialInsetColor())
                                    .clickable {
                                        caption = (caption + " " + tag).take(500)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) { Text(tag, fontSize = 13.sp) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = locationText,
                        onValueChange = { locationText = it.take(60) },
                        placeholder = { Text(L10n.t("📍 添加位置（可不填）")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(L10n.t("谁能看"), fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PostVisibility.entries.forEach { option ->
                            val selected = visibility == option
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(50))
                                    .background(
                                        if (selected) socialSelectedColor()
                                        else socialInsetColor(),
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) AppColors.accent
                                        else socialBorderColor(),
                                        RoundedCornerShape(50),
                                    )
                                    .clickable { visibility = option }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    option.label,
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
                    Text(
                        L10n.t("视频最长 10 分钟、不超过 100MB，每天最多发 10 条，封面自动截取。"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }
    }
}


/** 我的视频合集：新建、打开连看、删除。 */
@Composable
private fun VideoCollectionsDialog(
    client: SocialClient,
    onDismiss: () -> Unit,
    onOpenCollection: (VideoCollection) -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var collections by remember {
        mutableStateOf<List<VideoCollection>>(emptyList())
    }
    var loading by remember { mutableStateOf(true) }
    var newTitle by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = client.videoCollections()) {
                is SocialResult.Success -> collections = result.data
                is SocialResult.Failed -> onError(result.message)
            }
            loading = false
        }
    }
    LaunchedEffect(Unit) { refresh() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("🎬 我的视频合集")) },
        text = {
            Column {
                Text(
                    L10n.t("把喜欢的视频收进合集，点开就能上下滑连着看。合集里的视频还是按原来的可见范围，别人看不到的不会露出来。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it.take(64) },
                        placeholder = { Text(L10n.t("新合集名")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    SocialPrimaryButton(
                        text = if (creating) {
                            L10n.t("创建中…")
                        } else {
                            L10n.t("新建")
                        },
                        enabled = newTitle.isNotBlank() && !creating,
                    ) {
                        creating = true
                        scope.launch {
                            when (
                                val result = client
                                    .createVideoCollection(newTitle.trim())
                            ) {
                                is SocialResult.Success -> {
                                    collections =
                                        listOf(result.data) + collections
                                    newTitle = ""
                                    onNotice(L10n.t("合集已创建"))
                                }
                                is SocialResult.Failed ->
                                    onError(result.message)
                            }
                            creating = false
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                when {
                    loading && collections.isEmpty() -> SocialLoading()
                    collections.isEmpty() -> SocialEmpty(
                        L10n.t("还没有合集。先新建一个，再在视频右侧点「合集」把视频加进来。"),
                    )
                    else -> LazyColumn(
                        modifier = Modifier.heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(collections, key = { it.id }) { collection ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(socialInsetColor())
                                    .border(
                                        1.dp,
                                        socialBorderColor(),
                                        RoundedCornerShape(12.dp),
                                    )
                                    .clickable {
                                        scope.launch {
                                            when (
                                                val result = client
                                                    .videoCollection(
                                                        collection.id,
                                                    )
                                            ) {
                                                is SocialResult.Success ->
                                                    onOpenCollection(
                                                        result.data,
                                                    )
                                                is SocialResult.Failed ->
                                                    onError(result.message)
                                            }
                                        }
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (collection.coverUrl != null) {
                                    SocialRemoteImage(
                                        client = client,
                                        imageUrl = collection.coverUrl,
                                        modifier = Modifier
                                            .size(width = 54.dp, height = 72.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        collection.title,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = L10n.tp(
                                            collection.videoCount,
                                            L10n.t(" 条视频 · 点开连看"),
                                        ),
                                        style = MaterialTheme.typography.caption,
                                        color = MaterialTheme.colors
                                            .onSurface.copy(alpha = 0.6f),
                                    )
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        when (
                                            val result = client
                                                .deleteVideoCollection(
                                                    collection.id,
                                                )
                                        ) {
                                            is SocialResult.Success -> {
                                                collections = collections
                                                    .filterNot {
                                                        it.id == collection.id
                                                    }
                                                onNotice(
                                                    L10n.t("合集已删除，视频本身还在"),
                                                )
                                            }
                                            is SocialResult.Failed ->
                                                onError(result.message)
                                        }
                                    }
                                }) {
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
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(L10n.t("关闭"), color = socialAccentTextColor())
            }
        },
    )
}

/** 把当前视频加入某个合集（或新建合集直接加）。 */
@Composable
private fun AddToCollectionDialog(
    client: SocialClient,
    video: SocialVideo,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var collections by remember {
        mutableStateOf<List<VideoCollection>>(emptyList())
    }
    var loading by remember { mutableStateOf(true) }
    var newTitle by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        when (val result = client.videoCollections()) {
            is SocialResult.Success -> collections = result.data
            is SocialResult.Failed -> onError(result.message)
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("加入合集")) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it.take(64) },
                        placeholder = { Text(L10n.t("新建合集并加入")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    SocialPrimaryButton(
                        text = L10n.t("新建"),
                        enabled = newTitle.isNotBlank(),
                    ) {
                        scope.launch {
                            when (
                                val result = client.createVideoCollection(
                                    newTitle.trim(),
                                    videoId = video.id,
                                )
                            ) {
                                is SocialResult.Success -> {
                                    onNotice(
                                        L10n.tp(
                                            L10n.t("已加入合集「"),
                                            result.data.title,
                                            L10n.t("」"),
                                        ),
                                    )
                                    onDismiss()
                                }
                                is SocialResult.Failed ->
                                    onError(result.message)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                when {
                    loading && collections.isEmpty() -> SocialLoading()
                    collections.isEmpty() -> SocialEmpty(
                        L10n.t("还没有合集，用上方新建一个吧。"),
                    )
                    else -> LazyColumn(
                        modifier = Modifier.heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(collections, key = { it.id }) { collection ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(socialInsetColor())
                                    .border(
                                        1.dp,
                                        socialBorderColor(),
                                        RoundedCornerShape(12.dp),
                                    )
                                    .clickable {
                                        scope.launch {
                                            when (
                                                val result = client
                                                    .setCollectionVideo(
                                                        collection.id,
                                                        video.id,
                                                        add = true,
                                                    )
                                            ) {
                                                is SocialResult.Success -> {
                                                    onNotice(
                                                        L10n.tp(
                                                            L10n.t("已加入合集「"),
                                                            collection.title,
                                                            L10n.t("」"),
                                                        ),
                                                    )
                                                    onDismiss()
                                                }
                                                is SocialResult.Failed ->
                                                    onError(result.message)
                                            }
                                        }
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    collection.title,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                )
                                Text(
                                    text = L10n.tp(
                                        collection.videoCount,
                                        L10n.t(" 条"),
                                    ),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.6f),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(L10n.t("取消"), color = socialAccentTextColor())
            }
        },
    )
}
