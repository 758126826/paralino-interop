package app.paralino.android.interop.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.session.AlbumPhotoData
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors

/**
 * 相册大图全屏查看：全屏黑底、左右滑动切换、双指缩放/拖动、
 * 双击放大还原、保存到保险库按钮。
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
            Text("暂无照片", color = Color.White)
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

    LaunchedEffect(pagerState) {
        var firstEmission = true
        snapshotFlow { pagerState.currentPage }.collect { page ->
            currentZoomed = false
            // 首张已由点图时请求过，跳过避免原图重复传输。
            if (firstEmission) {
                firstEmission = false
                return@collect
            }
            photos.getOrNull(page)?.let { photo ->
                if (photo.fullJpeg == null) onRequestPhoto(photo.id)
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
                    contentDescription = "返回相册",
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
            val canSave = saveAllowed && current?.fullJpeg != null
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
                    text = "保存到保险库",
                    style = MaterialTheme.typography.button.copy(
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
            }
            Text(
                text = when {
                    !saveAllowed -> "对方只同意查看、未同意保存，本图不保存"
                    current?.fullJpeg == null -> "原图加载中，加载完成后可保存"
                    else -> "左右滑动切换 · 双指缩放 · 双击放大"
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
) {
    var scale by remember(photo.id) { mutableFloatStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    // 翻走后还原，避免回来还停在放大状态。
    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    val bytes = photo.fullJpeg ?: photo.thumbJpeg
    val bitmap = remember(bytes) {
        bytes?.let {
            runCatching {
                BitmapFactory.decodeByteArray(it, 0, it.size)
            }.getOrNull()
        }
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = photo.label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(photo.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            offset = if (scale > 1f) {
                                offset + pan
                            } else {
                                Offset.Zero
                            }
                            onZoomChanged(scale > 1.01f)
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
        } else {
            Text(
                text = "照片加载失败，左右滑动再回来重试",
                color = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.padding(horizontal = 32.dp),
            )
        }
        if (photo.fullJpeg == null) {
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
                    text = "正在加载原图…",
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White,
                    ),
                )
            }
        }
    }
}
