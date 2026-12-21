package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.paralino.android.interop.social.VideoVisibility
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
    initialVideoId: String? = null,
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
    var showLive by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { videos.size })
    // 多声音根治（大修复A-1）：全屏只允许一个活跃页发声。
    // 活跃 = 已停稳的页（settledPage，不是滑动中的 currentPage）
    // 且不在滚动中、没开任何弹窗（发布/合集/评论）、应用在前台。
    // 其余页一律 pause+静音；prepared 回调不再自行 start，
    // 启停只由 VideoPage 内统一的 shouldPlay 效应决定，
    // 过期回调（滑走后才 prepared）没有机会把旧视频启动。
    val settledPage by remember {
        derivedStateOf { pagerState.settledPage }
    }
    val context = LocalContext.current
    var appResumed by remember { mutableStateOf(true) }
    DisposableEffect(context) {
        val owner = findLifecycleOwner(context)
        if (owner == null) {
            onDispose { }
        } else {
            appResumed = owner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.RESUMED)
            val observer = LifecycleEventObserver { _, event ->
                appResumed = event == Lifecycle.Event.ON_RESUME ||
                    (appResumed &&
                        event != Lifecycle.Event.ON_PAUSE &&
                        event != Lifecycle.Event.ON_STOP)
                if (event == Lifecycle.Event.ON_PAUSE ||
                    event == Lifecycle.Event.ON_STOP
                ) {
                    appResumed = false
                }
            }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
    }
    val overlayOpen = showPublish || showCollections ||
        commentVideo != null || showLive
    val activeVideoId = if (overlayOpen || !appResumed ||
        pagerState.isScrollInProgress
    ) {
        null
    } else {
        videos.getOrNull(settledPage)?.id
    }

    // 修复轮8：@通知跳原视频——首屏有就置顶播放，没有就
    // 向后翻几页找，找到置顶；实在找不到明示可能已删除。
    var initialVideoHandled by remember(initialVideoId) {
        mutableStateOf(false)
    }
    fun refresh() {
        collectionTitle = null
        loading = true
        scope.launch {
            when (
                val result = client.videoFeed(
                    sort = if (feedTab == 1) "recommend" else "latest",
                )
            ) {
                is SocialResult.Success -> {
                    var loaded = if (feedTab == 0) {
                        result.data.videos.filter {
                            it.authorId in followingIds ||
                                it.authorId == myAccountId
                        }
                    } else {
                        result.data.videos
                    }
                    var cursor = result.data.nextCursor
                    val targetId = initialVideoId
                        ?.takeIf { it.isNotBlank() }
                    if (targetId != null && !initialVideoHandled) {
                        var pages = 0
                        while (loaded.none { it.id == targetId } &&
                            cursor != null && pages < 5
                        ) {
                            val more = client.videoFeed(
                                cursor = cursor,
                                sort = "recommend",
                            )
                            if (more !is SocialResult.Success) break
                            val known = loaded.map { it.id }.toSet()
                            loaded = loaded + more.data.videos
                                .filterNot { it.id in known }
                            cursor = more.data.nextCursor
                            pages += 1
                        }
                        val target = loaded.firstOrNull {
                            it.id == targetId
                        }
                        if (target != null) {
                            loaded = listOf(target) +
                                loaded.filterNot { it.id == targetId }
                        } else {
                            notice = L10n.t(
                                "原视频找不到了，可能已被删除或改成仅自己可见",
                            )
                        }
                        initialVideoHandled = true
                    }
                    videos = loaded
                    nextCursor = cursor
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
            when (
                val result = client.videoFeed(
                    cursor = nextCursor,
                    sort = if (feedTab == 1) "recommend" else "latest",
                )
            ) {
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
            TextButton(onClick = { showLive = true }) {
                Text(
                    L10n.t("🔴 直播"),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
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
                    // 按视频 id 作 key：列表刷新/合集切换时页面
                    // 不串位复用旧 VideoView（旧声音串台根源之一）。
                    key = { page -> videos[page].id },
                ) { page ->
                    val video = videos[page]
                    VideoPage(
                        client = client,
                        localStore = localStore,
                        video = video,
                        isActive = activeVideoId == video.id,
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
            onNotice = { notice = it },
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
    if (showLive) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showLive = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
            ),
        ) {
            LiveHubScreen(
                client = client,
                myAccountId = myAccountId,
                onClose = { showLive = false },
            )
        }
    }
}

@Composable
private fun VideoPage(
    client: SocialClient,
    localStore: SocialLocalStore,
    video: SocialVideo,
    /** 全屏唯一活跃页（父级 settledPage+无弹窗+前台统一裁定）。 */
    isActive: Boolean,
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
    var showVisibility by remember(video.id) { mutableStateOf(false) }
    var heartBurst by remember(video.id) { mutableStateOf(false) }
    var progress by remember(video.id) { mutableStateOf(0f) }
    var prepared by remember(video.id) { mutableStateOf(false) }
    // 第5轮：倍速/静音本机记忆，换视频/重开都沿用。
    var speed by remember { mutableStateOf(localStore.videoSpeed()) }
    var muted by remember { mutableStateOf(localStore.videoMuted()) }
    var playerRef by remember(video.id) {
        mutableStateOf<android.media.MediaPlayer?>(null)
    }
    // 本页任一弹窗（分享/举报/合集/谁能看）打开即暂停，
    // 关掉才恢复；与父级弹窗（评论/发布/合集列表）同口径。
    val dialogOpen = showShare || showReport ||
        showAddToCollection || showVisibility
    // 唯一启停裁定：活跃页 + 已 prepared + 未手动暂停 + 无弹窗。
    // prepared 只置状态、不 start；滑走后迟到的 prepared
    // 因 isActive=false 永远进不了这里，旧视频不会复活发声。
    val shouldPlay = isActive && prepared && !paused && !dialogOpen
    fun applyPlaybackPrefs() {
        val player = playerRef ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                player.playbackParams = player.playbackParams
                    .setSpeed(speed)
            }
        }
        runCatching {
            // 非活跃页强制静音（双保险：即使 pause 迟到也不出声）。
            if (muted || !isActive) player.setVolume(0f, 0f)
            else player.setVolume(1f, 1f)
        }
    }
    LaunchedEffect(speed, muted, playerRef, isActive) {
        applyPlaybackPrefs()
    }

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

    // 进度条：只在本页真正在播时每 500ms 读一次位置（省电）。
    LaunchedEffect(shouldPlay, videoView) {
        val view = videoView ?: return@LaunchedEffect
        while (shouldPlay) {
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

    // 唯一启停点。shouldPlay 任一条件变化（滑走/弹窗/切后台/
    // 手动暂停/prepared 到达）都重新裁定；非活跃立即 pause。
    LaunchedEffect(shouldPlay, videoView) {
        val view = videoView ?: return@LaunchedEffect
        if (shouldPlay) {
            applyPlaybackPrefs()
            runCatching { view.start() }
        } else {
            runCatching { view.pause() }
            runCatching { playerRef?.setVolume(0f, 0f) }
        }
    }
    DisposableEffect(video.id) {
        onDispose {
            runCatching { videoView?.pause() }
            runCatching { videoView?.stopPlayback() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // 转码档优先（省流量）；转码档播不了自动回退原片一次。
        var useOriginal by remember(video.id) { mutableStateOf(false) }
        val url = if (useOriginal) {
            video.videoUrl
        } else {
            video.playbackUrl ?: video.videoUrl
        }
        if (url != null) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        tag = video.id
                        val headers = client.authToken()?.let { token ->
                            mapOf("Authorization" to "Bearer $token")
                        } ?: emptyMap()
                        setVideoURI(
                            Uri.parse(client.absoluteUrl(url)),
                            headers,
                        )
                        setOnPreparedListener { player ->
                            // 过期回调拦截：View 已被复用/释放
                            // （tag 不再是本视频）直接丢弃，
                            // 绝不在此 start——启停只归 shouldPlay。
                            if (tag != video.id) return@setOnPreparedListener
                            player.isLooping = true
                            playerRef = player
                            prepared = true
                            applyPlaybackPrefs()
                        }
                        setOnErrorListener { _, _, _ ->
                            if (tag == video.id) {
                                val original = video.videoUrl
                                if (!useOriginal
                                    && video.playbackUrl != null
                                    && original != null
                                    && original != video.playbackUrl
                                ) {
                                    useOriginal = true
                                    val headers = client.authToken()
                                        ?.let { token ->
                                            mapOf(
                                                "Authorization" to
                                                    "Bearer $token",
                                            )
                                        } ?: emptyMap()
                                    runCatching {
                                        videoView?.setVideoURI(
                                            Uri.parse(
                                                client.absoluteUrl(
                                                    original,
                                                ),
                                            ),
                                            headers,
                                        )
                                    }
                                } else {
                                    playError = L10n.t(
                                        "这条视频播不了，上下滑看下一条",
                                    )
                                }
                            }
                            true
                        }
                        videoView = this
                    }
                },
                update = { view ->
                    // key 已按 id 隔离，正常不会走到换源；万一
                    // 复用发生，先停旧源再换，防旧声音残留。
                    if (view.tag != video.id) {
                        runCatching { view.stopPlayback() }
                        view.tag = video.id
                        prepared = false
                        playerRef = null
                        val headers = client.authToken()?.let { token ->
                            mapOf("Authorization" to "Bearer $token")
                        } ?: emptyMap()
                        view.setVideoURI(
                            Uri.parse(client.absoluteUrl(url)),
                            headers,
                        )
                        videoView = view
                    }
                },
                onRelease = { view ->
                    // 离开组合（滑远回收/退出页面）立即停播释放，
                    // 回调先摘掉，迟到 prepared 无处落点。
                    view.setOnPreparedListener(null)
                    view.setOnErrorListener(null)
                    runCatching { view.pause() }
                    runCatching { view.stopPlayback() }
                    if (videoView === view) videoView = null
                    playerRef = null
                    prepared = false
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 封面：视频没准备好前先显示封面图，不黑屏干等。
        if (!prepared && video.coverUrl != null) {
            SocialRemoteImage(
                client = client,
                imageUrl = video.coverUrl,
                thumbWidth = 720,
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
                        onLongPress = {
                            if (mine) showVisibility = true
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
            if (mine) {
                VideoAction(
                    icon = "⋯",
                    label = L10n.t("谁能看"),
                    tint = Color.White,
                    onClick = { showVisibility = true },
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
        if (showVisibility && mine) {
            VideoVisibilityDialog(
                client = client,
                video = video,
                onDismiss = { showVisibility = false },
                onChanged = onVideoChanged,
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
                SocialAvatar(video.authorName, sizeDp = 40, accountId = video.authorId)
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
                    (if (mine) {
                        L10n.tp(
                            L10n.t(" · "),
                            video.visibility.label,
                        )
                    } else {
                        ""
                    }) +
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
                                    SocialAvatar(comment.authorName, sizeDp = 34, accountId = comment.authorId)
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

/**
 * 内置录制页（修复轮5）：CameraX 预览 + 点圆钮开始/停止录制。
 *
 * 原系统相机 Intent 链路在三星上点红圆钮无反应（相机应用不接
 * EXTRA_OUTPUT / 包可见性等），改为应用内直接录：PreviewView
 * 预览、翻转前后摄、计时、录完进发布页。权限/相机被占用/录制
 * 失败都在本页明示原因（旧版错误发到弹窗后面的视频流，看不见，
 * 表现为「点了没反应」），相册入口始终保留。
 */
@SuppressLint("MissingPermission") // 录音只在已授予 RECORD_AUDIO 时开启，见 startRecording
@Composable
private fun BuiltinRecordPage(
    onClose: () -> Unit,
    onAlbum: () -> Unit,
    /**
     * 录完回调带上拍摄时选的美颜/滤镜/配乐：发布页据此
     * 在发布前真处理写入成片（预览色罩只是预览，不再假生效）。
     */
    onRecorded: (Uri, VideoEditSpec) -> Unit,
) {
    val context = LocalContext.current
    var frontCamera by remember { mutableStateOf(false) }
    var beauty by remember { mutableStateOf(true) }
    var filterIndex by remember { mutableStateOf(0) }
    var musicUri by remember { mutableStateOf<Uri?>(null) }
    var musicName by remember { mutableStateOf("") }
    var showMusicLibrary by remember { mutableStateOf(false) }
    val filterNames = VideoFilters.names
    // 预览色罩只作大概预览；真效果发布前由编辑引擎写入成片。
    val filterTints = listOf(
        Color.Transparent,
        Color(0x2233CCFF), Color(0x33FF9933), Color(0x33443322),
        Color(0x55222222), Color(0x22FF99BB),
    )
    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
    var cameraGranted by remember {
        mutableStateOf(hasPermission(Manifest.permission.CAMERA))
    }
    var audioGranted by remember {
        mutableStateOf(hasPermission(Manifest.permission.RECORD_AUDIO))
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var cameraReady by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableStateOf(0) }
    val videoCaptureRef = remember {
        mutableStateOf<VideoCapture<Recorder>?>(null)
    }
    val recordingRef = remember { mutableStateOf<Recording?>(null) }
    val providerRef = remember {
        mutableStateOf<ProcessCameraProvider?>(null)
    }
    // 绑定序号：翻转/退出后旧的异步绑定回调直接作废，不抢新绑定。
    val bindToken = remember { mutableStateOf(0) }
    val disposedRef = remember { mutableStateOf(false) }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // TextureView：弹窗内叠加按钮/滤镜色罩更稳（SurfaceView 易盖层）。
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        cameraGranted = result[Manifest.permission.CAMERA] == true ||
            hasPermission(Manifest.permission.CAMERA)
        audioGranted = result[Manifest.permission.RECORD_AUDIO] == true ||
            hasPermission(Manifest.permission.RECORD_AUDIO)
        cameraError = when {
            !cameraGranted -> L10n.t(
                "没给相机权限，拍不了。点圆钮可再申请，或从相册选视频；" +
                    "也可在系统设置里给本应用打开相机权限。",
            )
            !audioGranted -> L10n.t(
                "没给麦克风权限，录的视频没有声音，可继续拍或从相册选",
            )
            else -> null
        }
    }
    // 进拍摄页就申请（相机+麦克风一起）；已授权则直接开预览。
    LaunchedEffect(Unit) {
        if (!cameraGranted) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO,
                ),
            )
        }
    }

    // 绑定预览+录制；翻转前后摄即重新绑定（录制中禁止翻转）。
    LaunchedEffect(frontCamera, cameraGranted) {
        if (!cameraGranted) return@LaunchedEffect
        val token = bindToken.value + 1
        bindToken.value = token
        cameraReady = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (bindToken.value != token || disposedRef.value) {
                    return@addListener
                }
                runCatching {
                    val provider = future.get()
                    providerRef.value = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val recorder = Recorder.Builder()
                        .setQualitySelector(
                            QualitySelector.from(
                                Quality.HD,
                                FallbackStrategy
                                    .higherQualityOrLowerThan(Quality.HD),
                            ),
                        )
                        // 限码率：10 分钟也尽量压在发布上限 100MB 内。
                        .setTargetVideoEncodingBitRate(2_000_000)
                        .build()
                    val capture = VideoCapture.withOutput(recorder)
                    val selector = if (frontCamera) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        findLifecycleOwner(context)
                            ?: ProcessLifecycleOwner.get(),
                        selector,
                        preview,
                        capture,
                    )
                    videoCaptureRef.value = capture
                    cameraReady = true
                    if (audioGranted) cameraError = null
                }.onFailure {
                    cameraReady = false
                    videoCaptureRef.value = null
                    cameraError = L10n.t(
                        "相机打开失败（可能被其他应用占用，或这个摄像头" +
                            "不可用）。关掉其他相机应用后点翻转重试，" +
                            "或从相册选视频。",
                    )
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            disposedRef.value = true
            bindToken.value += 1
            runCatching { recordingRef.value?.stop() }
            recordingRef.value = null
            runCatching { providerRef.value?.unbindAll() }
            videoCaptureRef.value = null
        }
    }
    // 计时：录满 10 分钟自动停（与发布上限一致）。
    LaunchedEffect(recording) {
        if (!recording) return@LaunchedEffect
        elapsedSec = 0
        while (elapsedSec < 600) {
            delay(1000L)
            elapsedSec += 1
        }
        runCatching { recordingRef.value?.stop() }
    }

    fun startRecording() {
        if (!cameraGranted) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO,
                ),
            )
            return
        }
        val capture = videoCaptureRef.value
        if (!cameraReady || capture == null) {
            cameraError = L10n.t(
                "相机还在准备，稍等一下再点；一直打不开就从相册选视频",
            )
            return
        }
        val dir = File(context.cacheDir, "social-capture")
            .apply { mkdirs() }
        val file = File(dir, "video_${System.currentTimeMillis()}.mp4")
        cameraError = null
        runCatching {
            var pending = capture.output.prepareRecording(
                context,
                FileOutputOptions.Builder(file)
                    .setDurationLimitMillis(600_000L)
                    .setFileSizeLimit(95L * 1024 * 1024)
                    .build(),
            )
            if (audioGranted) pending = pending.withAudioEnabled()
            recordingRef.value = pending.start(
                ContextCompat.getMainExecutor(context),
            ) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        recording = true
                        elapsedSec = 0
                    }
                    is VideoRecordEvent.Finalize -> {
                        recording = false
                        recordingRef.value = null
                        if (disposedRef.value) {
                            file.delete()
                            return@start
                        }
                        // 到时长/大小上限自动停的，文件仍可用，照常进发布页。
                        val usable = file.length() > 0 && (
                            !event.hasError() ||
                                event.error ==
                                VideoRecordEvent.Finalize
                                    .ERROR_DURATION_LIMIT_REACHED ||
                                event.error ==
                                VideoRecordEvent.Finalize
                                    .ERROR_FILE_SIZE_LIMIT_REACHED
                            )
                        if (usable) {
                            onRecorded(
                                Uri.fromFile(file),
                                VideoEditSpec(
                                    filterIndex = filterIndex,
                                    beauty = beauty,
                                    musicUri = musicUri,
                                    musicName = musicName,
                                ),
                            )
                        } else {
                            file.delete()
                            cameraError = when (event.error) {
                                VideoRecordEvent.Finalize
                                    .ERROR_NO_VALID_DATA -> L10n.t(
                                    "录得太短，没有保存。再拍一次，或从相册选视频",
                                )
                                VideoRecordEvent.Finalize
                                    .ERROR_INSUFFICIENT_STORAGE -> L10n.t(
                                    "手机存储空间不够，清理后再拍，或从相册选视频",
                                )
                                else -> L10n.t(
                                    "没有拍成：录制失败，可重试或从相册选视频",
                                )
                            }
                        }
                    }
                }
            }
        }.onFailure {
            recording = false
            recordingRef.value = null
            file.delete()
            cameraError = L10n.t(
                "没有拍成：录制启动失败，可重试或从相册选视频",
            )
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (cameraGranted) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0xFF2A1020), Color.Black),
                    ),
                ),
            )
            Text(
                L10n.t("需要相机权限才能拍摄，点下方圆钮申请，或从相册选视频"),
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.Center)
                    .padding(horizontal = 32.dp),
            )
        }
        if (filterTints[filterIndex] != Color.Transparent) {
            Box(
                Modifier.fillMaxSize()
                    .background(filterTints[filterIndex]),
            )
        }
        TextButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart)
                .padding(12.dp),
        ) { Text("✕", color = Color.White, fontSize = 22.sp) }
        if (recording) {
            Row(
                modifier = Modifier.align(Alignment.TopCenter)
                    .padding(top = 18.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(10.dp).clip(CircleShape)
                        .background(AppColors.rose),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "%d:%02d".format(elapsedSec / 60, elapsedSec % 60),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }
        } else {
            Text(
                L10n.t("拍视频"),
                color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                modifier = Modifier.align(Alignment.TopCenter)
                    .padding(top = 18.dp),
            )
        }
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
                "🎵" to L10n.t("配乐"),
            ).forEachIndexed { idx, (icon, label) ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable {
                        when (idx) {
                            0 -> if (recording) {
                                cameraError = L10n.t(
                                    "录制中不能翻转，先点圆钮停止",
                                )
                            } else {
                                frontCamera = !frontCamera
                            }
                            1 -> beauty = !beauty
                            2 -> filterIndex =
                                (filterIndex + 1) % filterNames.size
                            else -> if (recording) {
                                cameraError = L10n.t(
                                    "录制中不能选配乐，先点圆钮停止",
                                )
                            } else {
                                showMusicLibrary = true
                            }
                        }
                    },
                ) {
                    Text(icon, fontSize = 24.sp)
                    Text(
                        label + when {
                            idx == 0 && frontCamera -> L10n.t("·前")
                            idx == 1 && beauty -> L10n.t("·开")
                            idx == 3 && musicUri != null -> L10n.t("·已选")
                            else -> ""
                        },
                        color = Color.White, fontSize = 11.sp,
                    )
                }
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth().padding(bottom = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            cameraError?.let {
                Text(
                    it,
                    color = Color(0xFFFFC9D6),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(
                        horizontal = 24.dp, vertical = 8.dp,
                    ),
                )
            }
            if (!recording && cameraGranted && !audioGranted &&
                cameraError == null
            ) {
                Text(
                    L10n.t("没给麦克风权限，录的视频没有声音，可继续拍或从相册选"),
                    color = Color(0xFFFFC9D6),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(
                        horizontal = 24.dp, vertical = 8.dp,
                    ),
                )
            }
            if (!recording) {
                Text(
                    L10n.t("点圆钮开始录制，再点一次停止，最长 10 分钟；美颜/滤镜/配乐发布时写入成片"),
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 14.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable {
                        if (recording) {
                            cameraError = L10n.t(
                                "录制中，先点圆钮停止再选相册",
                            )
                        } else {
                            onAlbum()
                        }
                    },
                ) {
                    Text("🖼", fontSize = 28.sp)
                    Text(L10n.t("相册"), color = Color.White, fontSize = 12.sp)
                }
                // 红圆钮：闲置=红圆（开始），录制中=红方块（停止）。
                // 任何状态都可点：没权限申请权限、没准备好明示原因，
                // 不再出现点了没反应。
                Box(
                    modifier = Modifier.size(76.dp)
                        .clip(CircleShape)
                        .border(4.dp, Color.White, CircleShape)
                        .clickable {
                            if (recording) {
                                runCatching {
                                    recordingRef.value?.stop()
                                }
                            } else {
                                startRecording()
                            }
                        }
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(if (recording) 30.dp else 60.dp)
                            .clip(
                                if (recording) {
                                    RoundedCornerShape(8.dp)
                                } else {
                                    CircleShape
                                },
                            )
                            .background(AppColors.rose),
                    )
                }
                Spacer(Modifier.size(48.dp))
            }
        }
    }
    if (showMusicLibrary) {
        MusicLibraryDialog(
            onDismiss = { showMusicLibrary = false },
            onPick = { uri, name ->
                musicUri = uri
                musicName = name
                showMusicLibrary = false
                cameraError = null
            },
        )
    }
}

/** 从弹窗 context 往上找宿主 Activity（LifecycleOwner）。 */
private fun findLifecycleOwner(context: Context): LifecycleOwner? {
    var current: Context? = context
    while (current != null) {
        if (current is LifecycleOwner) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}

/** 抖音/快手式发布：录制页 → 发布页（封面/标题/位置/谁能看/合集/草稿）。 */
@Composable
private fun PublishVideoDialog(
    client: SocialClient,
    localStore: SocialLocalStore,
    onDismiss: () -> Unit,
    onPublished: (SocialVideo) -> Unit,
    onError: (String) -> Unit,
    onNotice: (String) -> Unit = onError,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedDraft = remember {
        runCatching {
            org.json.JSONObject(localStore.draft("videoPublish"))
        }.getOrNull()
    }
    var caption by remember {
        mutableStateOf(
            savedDraft?.optString("caption")?.takeIf { it.isNotBlank() }
                ?: localStore.draft("video"),
        )
    }
    var locationText by remember {
        mutableStateOf(savedDraft?.optString("location").orEmpty())
    }
    var visibility by remember {
        mutableStateOf(
            VideoVisibility.fromWire(savedDraft?.optString("visibility"))
                .takeIf { savedDraft != null } ?: VideoVisibility.PUBLIC,
        )
    }
    var pickedUri by remember {
        mutableStateOf(
            savedDraft?.optString("uri")?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Uri.parse(it) }.getOrNull() },
        )
    }
    var publishing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var coverBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var durationMs by remember { mutableStateOf<Long?>(null) }
    var collections by remember {
        mutableStateOf<List<VideoCollection>>(emptyList())
    }
    var selectedCollectionId by remember {
        mutableStateOf(
            savedDraft?.optString("collectionId")
                ?.takeIf { it.isNotBlank() },
        )
    }
    var showVisibilityPicker by remember { mutableStateOf(false) }
    var showCollectionPicker by remember { mutableStateOf(false) }
    // 编辑规格（裁剪/滤镜/美颜/贴纸/配乐）：拍摄页带入或
    // 编辑器设置；应用编辑立即处理，发布时未处理的先处理。
    var editSpec by remember { mutableStateOf(VideoEditSpec()) }
    var showEditor by remember { mutableStateOf(false) }
    var showMusicLibrary by remember { mutableStateOf(false) }
    var processingLabel by remember { mutableStateOf<String?>(null) }
    var newCollectionTitle by remember { mutableStateOf("") }
    var creatingCollection by remember { mutableStateOf(false) }
    val albumPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            pickedUri = uri
            editSpec = VideoEditSpec()
        }
    }

    LaunchedEffect(Unit) {
        when (val result = client.videoCollections()) {
            is SocialResult.Success -> collections =
                result.data.filter { it.mine }
            is SocialResult.Failed -> Unit
        }
    }
    LaunchedEffect(pickedUri) {
        val uri = pickedUri
        coverBitmap = null
        durationMs = null
        if (uri != null) {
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
                        duration to frame
                    } finally {
                        retriever.release()
                    }
                }.getOrNull()
            }
            durationMs = meta?.first
            coverBitmap = meta?.second
        }
    }

    fun saveDraftAndClose() {
        val json = org.json.JSONObject()
            .put("caption", caption)
            .put("location", locationText)
            .put("visibility", visibility.wire)
            .put("collectionId", selectedCollectionId ?: "")
            .put("uri", pickedUri?.toString() ?: "")
        localStore.saveDraft("videoPublish", json.toString())
        localStore.saveDraft("video", caption)
        onNotice(L10n.t("已存草稿，下次点发布接着发"))
        onDismiss()
    }

    /** 应用编辑：立即处理写入成片，成功替换待发布视频。 */
    fun applyEdit(spec: VideoEditSpec) {
        val uri = pickedUri ?: return
        showEditor = false
        if (!spec.needsProcessing(durationMs)) {
            editSpec = spec
            onNotice(L10n.t("没有需要处理的效果，可直接发布"))
            return
        }
        publishing = true
        progress = 0f
        processingLabel = L10n.t("正在处理视频（滤镜/美颜/配乐写入成片）…")
        scope.launch {
            val result = runCatching {
                processVideoEdit(context, uri, spec) { value ->
                    progress = value
                }
            }
            publishing = false
            processingLabel = null
            result.onSuccess { file ->
                pickedUri = Uri.fromFile(file)
                editSpec = VideoEditSpec()
                onNotice(L10n.t("编辑已写入成片，可预览封面后发布"))
            }.onFailure { error ->
                editSpec = spec
                onError(
                    error.message
                        ?: L10n.t("视频处理失败，原视频保留，可重试或去掉效果"),
                )
            }
        }
    }

    fun publish() {
        var uri = pickedUri ?: return
        publishing = true
        progress = 0f
        scope.launch {
            // 未应用的编辑（拍摄美颜/滤镜/配乐等）发布前先处理。
            if (editSpec.needsProcessing(durationMs)) {
                processingLabel =
                    L10n.t("正在处理视频（滤镜/美颜/配乐写入成片）…")
                val processed = runCatching {
                    processVideoEdit(context, uri, editSpec) { value ->
                        progress = value
                    }
                }
                processingLabel = null
                val file = processed.getOrElse { error ->
                    publishing = false
                    onError(
                        error.message
                            ?: L10n.t("视频处理失败，原视频保留，可重试或去掉效果"),
                    )
                    return@launch
                }
                uri = Uri.fromFile(file)
                pickedUri = uri
                durationMs = (editSpec.trimEndMs ?: durationMs ?: 0L) -
                    editSpec.trimStartMs
                editSpec = VideoEditSpec()
                progress = 0f
            }
            if (durationMs != null && durationMs!! > 600_000L) {
                publishing = false
                onError(L10n.t("视频太长了，最长 10 分钟，剪短一点再发"))
                return@launch
            }
            val coverDataUrl = withContext(Dispatchers.IO) {
                coverBitmap?.let { bmp ->
                    runCatching {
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
                    }.getOrNull()
                }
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
                                val n = stream.read(
                                    buf, filled, buf.size - filled,
                                )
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
                    coverDataUrl = coverDataUrl,
                    collectionId = selectedCollectionId,
                    onProgress = { progress = it },
                )
            ) {
                is SocialResult.Success -> {
                    localStore.clearDraft("video")
                    localStore.clearDraft("videoPublish")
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
                BuiltinRecordPage(
                    onClose = onDismiss,
                    onAlbum = { albumPicker.launch("video/*") },
                    onRecorded = { uri, spec ->
                        pickedUri = uri
                        editSpec = spec
                        if (spec.needsProcessing(null)) {
                            onNotice(
                                L10n.t("已带上拍摄时的美颜/滤镜/配乐，发布时写入成片；也可在「编辑视频」里改"),
                            )
                        }
                    },
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize()
                        .background(MaterialTheme.colors.background),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            enabled = !publishing,
                            onClick = { pickedUri = null },
                        ) { Text("‹", fontSize = 26.sp) }
                        Text(
                            L10n.t("发布作品"),
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !publishing,
                            onClick = { saveDraftAndClose() },
                        ) {
                            Text(
                                L10n.t("存草稿"),
                                color = socialAccentTextColor(),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                    ) {
                        Row {
                            Box(
                                modifier = Modifier.width(96.dp)
                                    .height(128.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black)
                                    .clickable(enabled = !publishing) {
                                        albumPicker.launch("video/*")
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                val cover = coverBitmap
                                if (cover != null) {
                                    androidx.compose.foundation.Image(
                                        bitmap = cover.asImageBitmap(),
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                    )
                                } else {
                                    Text("🎬", fontSize = 34.sp)
                                }
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(
                                            Color.Black.copy(alpha = 0.45f),
                                        )
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment =
                                        Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        L10n.t("▶ 封面预览"),
                                        color = Color.White, fontSize = 11.sp,
                                    )
                                    durationMs?.let { ms ->
                                        Text(
                                            "${ms / 60000}:" +
                                                (ms % 60000 / 1000)
                                                    .toString()
                                                    .padStart(2, '0'),
                                            color = Color.White,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            OutlinedTextField(
                                value = caption,
                                onValueChange = {
                                    caption = it.take(500)
                                    localStore.saveDraft("video", caption)
                                },
                                placeholder = {
                                    Text(
                                        L10n.t("添加标题…用 #话题 @好友"),
                                    )
                                },
                                modifier = Modifier.weight(1f)
                                    .height(128.dp),
                                shape = RoundedCornerShape(12.dp),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("#日常", "#家人", "@好友").forEach { tag ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(socialInsetColor())
                                        .clickable {
                                            caption = (caption + " " + tag)
                                                .take(500)
                                            localStore.saveDraft(
                                                "video", caption,
                                            )
                                        }
                                        .padding(
                                            horizontal = 12.dp,
                                            vertical = 6.dp,
                                        ),
                                ) { Text(tag, fontSize = 13.sp) }
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${caption.length}/500",
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.55f),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        PublishSettingRow(
                            icon = "✂️",
                            title = L10n.t("编辑视频"),
                            value = editSpec.summary(),
                        ) { if (!publishing) showEditor = true }
                        PublishSettingRow(
                            icon = "🎵",
                            title = L10n.t("添加配乐"),
                            value = editSpec.musicName.ifBlank {
                                L10n.t("音乐库选歌")
                            },
                        ) { if (!publishing) showMusicLibrary = true }
                        PublishSettingRow(
                            icon = "📍",
                            title = L10n.t("添加位置"),
                            value = locationText.ifBlank {
                                L10n.t("可不填")
                            },
                        ) { }
                        OutlinedTextField(
                            value = locationText,
                            onValueChange = {
                                locationText = it.take(60)
                            },
                            placeholder = {
                                Text(L10n.t("输入位置名称（可不填）"))
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                                .padding(start = 40.dp, bottom = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                        )
                        PublishSettingRow(
                            icon = "👁",
                            title = L10n.t("谁能看"),
                            value = visibility.label,
                        ) { showVisibilityPicker = true }
                        PublishSettingRow(
                            icon = "🎬",
                            title = L10n.t("加入合集"),
                            value = collections.firstOrNull {
                                it.id == selectedCollectionId
                            }?.title ?: L10n.t("不加入合集"),
                        ) { showCollectionPicker = true }
                        Text(
                            L10n.t("默认公开。发布后还能在作品页或「我的作品」里改成好友可见、仅自己可见或隐藏。视频最长 10 分钟、不超过 100MB，每天最多发 10 条，封面自动截取。"),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.6f),
                            modifier = Modifier.padding(vertical = 14.dp),
                        )
                        if (publishing) {
                            Box(
                                Modifier.fillMaxWidth().height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(socialInsetColor()),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(
                                            progress.coerceIn(0f, 1f),
                                        )
                                        .height(6.dp)
                                        .background(AppColors.rose),
                                )
                            }
                            Text(
                                processingLabel?.let {
                                    L10n.tp(
                                        it, " ",
                                        (progress * 100).toInt(), "%",
                                    )
                                } ?: L10n.tp(
                                    L10n.t("正在上传 "),
                                    (progress * 100).toInt(),
                                    L10n.t("%，别关页面；失败会说明原因可重试"),
                                ),
                                style = MaterialTheme.typography.caption,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .background(MaterialTheme.colors.surface)
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier.weight(1f).height(52.dp)
                                .clip(RoundedCornerShape(50))
                                .background(socialInsetColor())
                                .border(
                                    1.dp, socialBorderColor(),
                                    RoundedCornerShape(50),
                                )
                                .clickable(enabled = !publishing) {
                                    saveDraftAndClose()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                L10n.t("存草稿"),
                                fontWeight = FontWeight.Bold,
                                color = socialAccentTextColor(),
                            )
                        }
                        Box(
                            modifier = Modifier.weight(1.4f).height(52.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (publishing) {
                                        AppColors.accent
                                    } else {
                                        AppColors.rose
                                    },
                                )
                                .clickable(enabled = !publishing) {
                                    publish()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (publishing) {
                                    L10n.tp(
                                        if (processingLabel != null) {
                                            L10n.t("处理中 ")
                                        } else {
                                            L10n.t("发布中 ")
                                        },
                                        (progress * 100).toInt(),
                                        "%",
                                    )
                                } else {
                                    L10n.t("发布")
                                },
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                            )
                        }
                    }
                }
            }
        }
    }
    if (showEditor) {
        VideoEditorDialog(
            durationMs = durationMs,
            initialSpec = editSpec,
            onDismiss = { showEditor = false },
            onApply = { spec -> applyEdit(spec) },
        )
    }
    if (showMusicLibrary) {
        MusicLibraryDialog(
            onDismiss = { showMusicLibrary = false },
            onPick = { uri, name ->
                editSpec = editSpec.copy(musicUri = uri, musicName = name)
                showMusicLibrary = false
                onNotice(
                    L10n.tp(
                        L10n.t("已选配乐「"), name,
                        L10n.t("」，发布时混音写入成片"),
                    ),
                )
            },
        )
    }
    if (showVisibilityPicker) {
        AlertDialog(
            onDismissRequest = { showVisibilityPicker = false },
            title = { Text(L10n.t("谁能看")) },
            text = {
                Column {
                    VideoVisibility.entries.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (visibility == option) {
                                        socialSelectedColor()
                                    } else {
                                        socialInsetColor()
                                    },
                                )
                                .clickable {
                                    visibility = option
                                    showVisibilityPicker = false
                                }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    option.label,
                                    fontWeight = FontWeight.Bold,
                                    color = socialAccentTextColor(),
                                )
                                Text(
                                    option.detail,
                                    style =
                                        MaterialTheme.typography.caption,
                                )
                            }
                            if (visibility == option) Text("✓")
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showVisibilityPicker = false },
                ) { Text(L10n.t("取消")) }
            },
        )
    }
    if (showCollectionPicker) {
        AlertDialog(
            onDismissRequest = { showCollectionPicker = false },
            title = { Text(L10n.t("加入合集")) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(
                        rememberScrollState(),
                    ),
                ) {
                    PublishSettingRow(
                        icon = "○",
                        title = L10n.t("不加入合集"),
                        value = if (selectedCollectionId == null) {
                            "✓"
                        } else {
                            ""
                        },
                    ) {
                        selectedCollectionId = null
                        showCollectionPicker = false
                    }
                    collections.forEach { collection ->
                        PublishSettingRow(
                            icon = "🎬",
                            title = collection.title,
                            value = if (
                                selectedCollectionId == collection.id
                            ) {
                                "✓"
                            } else {
                                L10n.tp(
                                    collection.videoCount,
                                    L10n.t(" 条"),
                                )
                            },
                        ) {
                            selectedCollectionId = collection.id
                            showCollectionPicker = false
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = newCollectionTitle,
                        onValueChange = {
                            newCollectionTitle = it.take(64)
                        },
                        placeholder = { Text(L10n.t("新建合集名")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    SocialPrimaryButton(
                        text = if (creatingCollection) {
                            L10n.t("创建中…")
                        } else {
                            L10n.t("新建并加入")
                        },
                        enabled = !creatingCollection &&
                            newCollectionTitle.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        creatingCollection = true
                        scope.launch {
                            when (
                                val result = client
                                    .createVideoCollection(
                                        newCollectionTitle.trim(),
                                    )
                            ) {
                                is SocialResult.Success -> {
                                    collections = listOf(result.data) +
                                        collections
                                    selectedCollectionId = result.data.id
                                    newCollectionTitle = ""
                                    showCollectionPicker = false
                                    onNotice(L10n.t("合集已创建"))
                                }
                                is SocialResult.Failed ->
                                    onError(result.message)
                            }
                            creatingCollection = false
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showCollectionPicker = false },
                ) { Text(L10n.t("取消")) }
            },
        )
    }
}

@Composable
private fun PublishSettingRow(
    icon: String,
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 18.sp, modifier = Modifier.width(40.dp))
        Text(
            title,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            maxLines = 1,
        )
        Text(
            " ›",
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
            fontSize = 20.sp,
        )
    }
    Box(
        Modifier.fillMaxWidth().height(1.dp)
            .background(socialBorderColor().copy(alpha = 0.55f)),
    )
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
                                        thumbWidth = 216,
                                        thumbHeight = 288,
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
