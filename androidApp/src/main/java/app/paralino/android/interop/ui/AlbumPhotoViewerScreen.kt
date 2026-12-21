package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.session.AlbumPhotoData
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 相册大图全屏查看：全屏黑底、左右滑动切换、上下滑动关闭、
 * 双指缩放/放大后拖动浏览、双击放大还原、保存到保险库按钮。
 *
 * 旧实现点图只弹小 AlertDialog（1:1 方框），看不清也滑不了。
 * 原图按页请求：翻到哪张向对方请求哪张原图（[onRequestPhoto]），
 * 未到达先显示缩略图 + 加载提示，不白屏。保存只在对方同意
 * 保存（[saveAllowed]）且原图已到达时可用，否则按钮下方明示。
 */
@Composable
fun AlbumPhotoViewerScreen(
    photos: List<AlbumPhotoData>,
    initialPhotoId: String,
    saveAllowed: Boolean,
    onRequestPhoto: (String) -> Unit,
    onSaveToVault: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (photos.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Text(L10n.t("暂无照片"), color = Color.White)
        }
        return
    }
    val initialIndex = photos.indexOfFirst { it.id == initialPhotoId }
        .coerceAtLeast(0)
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { photos.size },
    )
    // 当前页是否放大：放大时禁用翻页，拖动归缩放手势。
    var currentZoomed by remember { mutableStateOf(false) }

    // 翻到哪张请求哪张原图，首张也不跳过（点图那次请求可能
    // 已丢失；管理器对同图请求去重+自动重试，不会重复传输）。
    // 停留 1.5 秒后预加载左右邻图，快速滑动时不排队一串原图。
    LaunchedEffect(pagerState.currentPage) {
        val page = pagerState.currentPage
        currentZoomed = false
        photos.getOrNull(page)?.let { photo ->
            if (photo.fullJpeg == null) onRequestPhoto(photo.id)
        }
        delay(1_500)
        if (pagerState.currentPage != page) return@LaunchedEffect
        listOf(page + 1, page - 1).forEach { neighbor ->
            photos.getOrNull(neighbor)?.let { photo ->
                // 视频原片可达几十 MB，不预加载邻居，点开才请求。
                if (!photo.isVideo && photo.fullJpeg == null &&
                    !photo.fullFailed
                ) {
                    onRequestPhoto(photo.id)
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !currentZoomed,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val photo = photos[page]
            ZoomablePhotoPage(
                photo = photo,
                isCurrentPage = page == pagerState.currentPage,
                onZoomChanged = { zoomed ->
                    if (page == pagerState.currentPage) {
                        currentZoomed = zoomed
                    }
                },
                onClose = onClose,
                onRetry = { onRequestPhoto(photo.id) },
            )
        }

        val current = photos.getOrNull(pagerState.currentPage)
        // 顶部栏：关闭 + 计数 + 文件名/时间
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                    contentDescription = L10n.t("返回相册"),
                    modifier = Modifier.size(24.dp),
                    tint = Color.White,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = current?.label ?: "",
                    style = MaterialTheme.typography.subtitle1.copy(
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        "${pagerState.currentPage + 1} / ${photos.size}",
                        current?.takenAtText,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.75f),
                    ),
                    maxLines = 1,
                )
            }
        }

        // 底部：保存到保险库（明示不可保存原因，不假装可存）
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val canSave = saveAllowed && current?.fullJpeg != null &&
                current?.isVideo != true
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(
                        if (canSave) {
                            AppColors.accentDark
                        } else {
                            Color.White.copy(alpha = 0.18f)
                        },
                    )
                    .clickable(enabled = canSave) {
                        current?.let { onSaveToVault(it.id) }
                    }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("保存到保险库"),
                    style = MaterialTheme.typography.button.copy(
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
            }
            Text(
                text = when {
                    current?.isVideo == true ->
                        L10n.t("视频在线播放，暂不支持保存到保险库；左右滑动切换")
                    !saveAllowed -> L10n.t("对方只同意查看、暂未同意保存，本图不保存")
                    current?.fullFailed == true ->
                        L10n.t("原图加载失败，点图上的重试按钮再试")
                    current?.fullJpeg == null -> L10n.t("原图加载中，加载完成后可保存")
                    else -> L10n.t("左右滑动切换 · 上下滑动关闭 · 双指缩放")
                },
                style = MaterialTheme.typography.caption.copy(
                    color = Color.White.copy(alpha = 0.75f),
                ),
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ZoomablePhotoPage(
    photo: AlbumPhotoData,
    isCurrentPage: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    var scale by remember(photo.id) { mutableFloatStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var pinching by remember(photo.id) { mutableStateOf(false) }
    // 上下滑动关闭的位移（未放大时）；松手未过阈值动画回弹。
    val dismissOffset = remember(photo.id) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(LocalDensity.current) { 120.dp.toPx() }
    // 翻走后还原，避免回来还停在放大/半关闭状态。
    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) {
            scale = 1f
            offset = Offset.Zero
            pinching = false
            dismissOffset.snapTo(0f)
        }
    }
    // 本地超时兜底（60B）：管理器状态机正常时约 45 秒无进展
    // 即标记 fullFailed；万一任务异常终止/状态没回来，查看器
    // 自己 55 秒后也明示超时+重试，绝不无限「正在加载原图」。
    // 点重试重置计时；原图到达/已失败时不计时。
    var loadTimedOut by remember(photo.id) { mutableStateOf(false) }
    var retryNonce by remember(photo.id) { mutableStateOf(0) }
    LaunchedEffect(
        photo.id, photo.fullJpeg == null, photo.fullFailed,
        isCurrentPage, retryNonce,
    ) {
        loadTimedOut = false
        if (photo.fullJpeg == null && !photo.fullFailed &&
            isCurrentPage
        ) {
            delay(55_000)
            loadTimedOut = true
        }
    }
    // 视频页（大修复A-6）：原片字节落缓存文件用 VideoView 播，
    // 只在当前页播放、翻走/离开立即停（防多声音），点画面暂停。
    val context = LocalContext.current
    var videoPaused by remember(photo.id) { mutableStateOf(false) }
    var videoFile by remember(photo.id) {
        mutableStateOf<java.io.File?>(null)
    }
    var videoViewRef by remember(photo.id) {
        mutableStateOf<android.widget.VideoView?>(null)
    }
    LaunchedEffect(photo.id, photo.isVideo, photo.fullJpeg) {
        val data = photo.fullJpeg
        if (photo.isVideo && data != null && videoFile == null) {
            videoFile = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(
                        context.cacheDir, "album-video",
                    ).apply { mkdirs() }
                    val safeId = photo.id.replace(
                        Regex("[^A-Za-z0-9_-]"), "_",
                    )
                    val file = java.io.File(dir, "$safeId.mp4")
                    if (!file.exists() ||
                        file.length() != data.size.toLong()
                    ) {
                        file.writeBytes(data)
                    }
                    file
                }.getOrNull()
            }
        }
    }
    LaunchedEffect(isCurrentPage, videoPaused, videoFile, videoViewRef) {
        val view = videoViewRef ?: return@LaunchedEffect
        if (isCurrentPage && !videoPaused && videoFile != null) {
            runCatching { view.start() }
        } else {
            runCatching { view.pause() }
        }
    }
    DisposableEffect(photo.id) {
        onDispose {
            runCatching { videoViewRef?.pause() }
            runCatching { videoViewRef?.stopPlayback() }
        }
    }
    val bytes = if (photo.isVideo) {
        photo.thumbJpeg
    } else {
        photo.fullJpeg ?: photo.thumbJpeg
    }
    // 后台解码；原图到达前保留已显示的缩略图，不闪黑。
    var bitmap by remember(photo.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(bytes) {
        val data = bytes ?: return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                BitmapFactory.decodeByteArray(data, 0, data.size)
            }.getOrNull()
        }
        if (decoded != null) bitmap = decoded
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer(
                translationY = dismissOffset.value,
                alpha = 1f - (kotlin.math.abs(dismissOffset.value) /
                    (dismissThresholdPx * 3f)).coerceIn(0f, 0.6f),
            )
            // 未放大时上下拖动关闭。draggable 只认竖直方向，
            // 水平拖动仍归 HorizontalPager 切图，两者不打架。
            .draggable(
                enabled = scale <= 1.01f && !pinching,
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    scope.launch {
                        dismissOffset.snapTo(dismissOffset.value + delta)
                    }
                },
                onDragStopped = {
                    if (!pinching &&
                        kotlin.math.abs(dismissOffset.value) >
                        dismissThresholdPx
                    ) {
                        onClose()
                    } else {
                        scope.launch { dismissOffset.animateTo(0f) }
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val currentBitmap = bitmap
        val readyVideoFile = videoFile
        if (photo.isVideo && readyVideoFile != null) {
            AndroidView(
                factory = { ctx ->
                    android.widget.VideoView(ctx).apply {
                        setVideoPath(readyVideoFile.absolutePath)
                        setOnPreparedListener { player ->
                            player.isLooping = true
                            if (isCurrentPage && !videoPaused) start()
                        }
                        videoViewRef = this
                    }
                },
                update = { view -> videoViewRef = view },
                onRelease = { view ->
                    view.setOnPreparedListener(null)
                    runCatching { view.pause() }
                    runCatching { view.stopPlayback() }
                    if (videoViewRef === view) videoViewRef = null
                },
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier.fillMaxSize()
                    .clickable { videoPaused = !videoPaused },
                contentAlignment = Alignment.Center,
            ) {
                if (videoPaused) {
                    Text("▶", fontSize = 64.sp, color = Color.White)
                }
            }
        } else if (currentBitmap != null) {
            Image(
                bitmap = currentBitmap.asImageBitmap(),
                contentDescription = photo.label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    // 只处理双指捏合、或已放大时的单指拖动浏览。
                    // 旧实现 detectTransformGestures 无条件吞掉单指
                    // 拖动，HorizontalPager 永远收不到滑动、切不了图。
                    .pointerInput(photo.id) {
                        awaitPointerEventScope {
                            var previousCentroid: Offset? = null
                            var previousDistance = 0f
                            var previousCount = 0
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes
                                    .filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    previousCentroid = null
                                    previousDistance = 0f
                                    previousCount = 0
                                    pinching = false
                                    continue
                                }
                                val centroid = pressed
                                    .map { it.position }
                                    .reduce { acc, pos -> acc + pos } /
                                    pressed.size.toFloat()
                                val distance = if (pressed.size >= 2) {
                                    pressed.map {
                                        (it.position - centroid)
                                            .getDistance()
                                    }.average().toFloat() * 2f
                                } else {
                                    0f
                                }
                                val handle = pressed.size >= 2 ||
                                    scale > 1.01f
                                if (handle) {
                                    if (pressed.size >= 2 && !pinching) {
                                        pinching = true
                                        scope.launch {
                                            dismissOffset.snapTo(0f)
                                        }
                                    }
                                    val prev = previousCentroid
                                    if (prev != null &&
                                        previousCount == pressed.size
                                    ) {
                                        val pan = centroid - prev
                                        val zoom = if (
                                            previousDistance > 0f &&
                                            distance > 0f
                                        ) {
                                            distance / previousDistance
                                        } else {
                                            1f
                                        }
                                        scale = (scale * zoom)
                                            .coerceIn(1f, 5f)
                                        offset = if (scale > 1f) {
                                            offset + pan
                                        } else {
                                            Offset.Zero
                                        }
                                        onZoomChanged(scale > 1.01f)
                                    }
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) {
                                            change.consume()
                                        }
                                    }
                                }
                                previousCentroid = centroid
                                previousDistance = distance
                                previousCount = pressed.size
                            }
                        }
                    }
                    .pointerInput(photo.id) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.01f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                    onZoomChanged(false)
                                } else {
                                    scale = 2.5f
                                    onZoomChanged(true)
                                }
                            },
                        )
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )
        } else if (!photo.fullFailed && !loadTimedOut) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 3.dp,
                )
                Text(
                    text = if (photo.isVideo) {
                        L10n.t("正在加载视频…")
                    } else {
                        L10n.t("正在加载照片…")
                    },
                    color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.padding(top = 14.dp),
                )
            }
        }
        if (photo.fullJpeg == null &&
            (photo.fullFailed || loadTimedOut)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 110.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppColors.redMain)
                    .clickable {
                        retryNonce += 1
                        loadTimedOut = false
                        onRetry()
                    }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(
                    text = if (photo.fullFailed) {
                        L10n.t("原图加载失败，点击重试")
                    } else {
                        L10n.t("原图加载超时，点击重试")
                    },
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        } else if (photo.fullJpeg == null && currentBitmap != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 110.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = L10n.t("正在加载原图…"),
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White,
                    ),
                )
            }
        }
    }
}
