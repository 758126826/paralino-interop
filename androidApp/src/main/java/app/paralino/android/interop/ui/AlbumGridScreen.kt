package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 相册网格页：查看对方授权范围内的照片缩略图。
 *
 * 铁律落地：
 * - 顶部授权范围提示条常驻：写清谁授权、范围、还剩多久，带「停止查看」；
 * - 只能看到授权范围内的照片，范围外不出现、不暗示存在；
 * - 授权过期 / 被收回时由上层切到结果弹窗（ConsentOutcomeDialog），本页不继续展示。
 *
 * 无状态：照片列表由调用方传入。缩略图为占位渐变块，接入时用
 * [AlbumPhotoItem.thumbnailContent] 注入真实图片（Image / AsyncImage 均可，
 * 本文件不引入图片加载依赖）。
 */

/** 相册里的一项。 */
data class AlbumPhotoItem(
    val id: String,
    /** 显示名，如「IMG_2041.jpg」或日期文案。 */
    val label: String,
    /** 拍摄时间文案，如「今天 09:41」，可空。 */
    val takenAtText: String? = null,
    val isVideo: Boolean = false,
    /** 缩略图是否已到达；未到达显示加载中，不再只是粉红占位。 */
    val hasThumbnail: Boolean = true,
    /** 对方明确回传缩略图读取失败。 */
    val thumbnailFailed: Boolean = false,
    /** 视频时长文案，如「0:42」，仅 isVideo 时显示。 */
    val durationText: String? = null,
)

/**
 * @param scopeText 授权范围说明，如「对方授权了最近 30 天的照片」。
 * @param expiresText 授权剩余时间文案，如「还剩 52 分钟」，可空。
 * @param isLoading 索引 / 缩略图加载中。
 * @param thumbnailContent 真实缩略图注入点，参数为当前项；为 null 时用占位渐变块。
 */
@Composable
fun AlbumGridScreen(
    memberName: String,
    photos: List<AlbumPhotoItem>,
    scopeText: String,
    onPhotoClick: (AlbumPhotoItem) -> Unit,
    onStopViewing: () -> Unit,
    modifier: Modifier = Modifier,
    expiresText: String? = null,
    isLoading: Boolean = false,
    /** 加载失败文案，非空时展示错误横幅（与空状态区分）；可空。 */
    errorText: String? = null,
    onRetry: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    /** 手动继续加载缺失缩略图；非空且仍有缺失时底部显示按钮。 */
    onRetryMissingThumbnails: (() -> Unit)? = null,
    /**
     * 未付费分档：true 时网格只含前6张，底部嫩粉按钮提示
     * 解锁后显示全部照片（不写对方只授权了6张、不写金额）；
     * 点按钮才进收费页，未达上限不显示收费提示。
     */
    freeLimitReached: Boolean = false,
    /** 点底部解锁提示时才进收费页；未达上限不显示收费提示。 */
    onUnlockClick: (() -> Unit)? = null,
    thumbnailContent: (@Composable (AlbumPhotoItem) -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        // 顶部栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colors.surface)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                        contentDescription = L10n.t("返回"),
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.tp((memberName), L10n.t("的相册")),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val loadedThumbs = photos.count { it.hasThumbnail }
                Text(
                    text = if (photos.isNotEmpty() &&
                        loadedThumbs < photos.size
                    ) {
                        // 未付费只回传前6张时不写「共6项」，
                        // 避免误读为对方相册只有6张。
                        val countText = if (freeLimitReached) {
                            L10n.tp(L10n.t("已显示 "), (photos.size), L10n.t(" 项"))
                        } else {
                            L10n.tp(L10n.t("共 "), (photos.size), L10n.t(" 项"))
                        }
                        L10n.tp((countText), L10n.t(" · 缩略图已加载 ")) +
                            L10n.tp((loadedThumbs), "/", (photos.size), L10n.t(" · 仅授权范围内"))
                    } else if (freeLimitReached) {
                        L10n.tp(L10n.t("已显示 "), (photos.size), L10n.t(" 项"))
                    } else {
                        L10n.tp(L10n.t("共 "), (photos.size), L10n.t(" 项 · 仅授权范围内"))
                    },
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }

        // 授权范围提示条：常驻，不可关闭，只能停止查看
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.10f else 0.26f))
                .border(1.dp, AppColors.accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = CoreAppIcons.Lock.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = scopeText,
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = interopAccentContent(),
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (expiresText != null) {
                    Text(
                        text = expiresText,
                        style = MaterialTheme.typography.caption.copy(
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppColors.redMain)
                    .clickable(onClick = onStopViewing)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("停止查看"),
                    style = MaterialTheme.typography.button.copy(
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    ),
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        when {
            errorText != null -> {
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    InteropErrorBanner(text = errorText, onRetry = onRetry)
                }
            }
            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = AppColors.accent, strokeWidth = 3.dp)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = L10n.t("正在加载授权范围内的照片…"),
                            style = MaterialTheme.typography.body2.copy(
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                            ),
                        )
                    }
                }
            }
            photos.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 40.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(84.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colors.surface),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = InteropFeature.ALBUM.iconPainter(),
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            text = L10n.t("授权范围内暂无照片"),
                            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = L10n.t("对方授权的范围内目前没有可查看的照片"),
                            style = MaterialTheme.typography.body2.copy(
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                            ),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(photos, key = { it.id }) { photo ->
                        AlbumThumbnailTile(
                            photo = photo,
                            onClick = { onPhotoClick(photo) },
                            thumbnailContent = thumbnailContent,
                        )
                    }
                    val missingThumbs = photos.count {
                        !it.hasThumbnail && !it.thumbnailFailed
                    }
                    if (missingThumbs > 0 &&
                        onRetryMissingThumbnails != null
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(percent = 50))
                                    .background(AppColors.accentDark)
                                    .clickable(
                                        onClick = onRetryMissingThumbnails,
                                    )
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = L10n.t("继续加载未显示的缩略图") +
                                        L10n.tp(L10n.t("（还剩 "), (missingThumbs), L10n.t(" 张）")),
                                    style = MaterialTheme.typography.button
                                        .copy(
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                        ),
                                )
                            }
                        }
                    }
                    if (freeLimitReached) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            // 适当醒目但不喧宾夺主：居中嫩粉胶囊按钮
                            // （嫩粉底+玫红描边/字），不占满整行、
                            // 不写金额；只有达上限才出现这一处。
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(percent = 50))
                                        .background(
                                            AppColors.accentLight.copy(
                                                alpha = if (
                                                    MaterialTheme.colors.isLight
                                                ) {
                                                    0.55f
                                                } else {
                                                    0.28f
                                                },
                                            ),
                                        )
                                        .border(
                                            1.dp,
                                            AppColors.accent.copy(alpha = 0.8f),
                                            RoundedCornerShape(percent = 50),
                                        )
                                        .then(
                                            if (onUnlockClick != null) {
                                                Modifier.clickable(
                                                    onClick = onUnlockClick,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(
                                            horizontal = 20.dp,
                                            vertical = 12.dp,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = L10n.t("解锁后可显示全部照片 · 点此查看"),
                                        style = MaterialTheme.typography.body2
                                            .copy(
                                                color = if (
                                                    MaterialTheme.colors.isLight
                                                ) {
                                                    AppColors.accentDark
                                                } else {
                                                    AppColors.accentLight
                                                },
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 14.sp,
                                            ),
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = L10n.t("每次打开照片都会留下查看记录，对方可以随时收回授权"),
                            style = MaterialTheme.typography.caption.copy(
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                            ),
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumThumbnailTile(
    photo: AlbumPhotoItem,
    onClick: () -> Unit,
    thumbnailContent: (@Composable (AlbumPhotoItem) -> Unit)?,
) {
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(placeholderBrush(photo.id))
            .clickable(onClick = onClick),
    ) {
        if (thumbnailContent != null) {
            Box(modifier = Modifier.fillMaxSize()) { thumbnailContent(photo) }
            if (!photo.hasThumbnail) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (photo.thumbnailFailed) {
                        Text(
                            text = L10n.t("加载失败"),
                            style = MaterialTheme.typography.caption.copy(
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                        Text(
                            text = L10n.t("点开可看原图"),
                            style = MaterialTheme.typography.caption.copy(
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 10.sp,
                            ),
                        )
                    } else {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = L10n.t("加载中…"),
                            style = MaterialTheme.typography.caption.copy(
                                color = Color.White,
                                fontSize = 10.sp,
                            ),
                        )
                    }
                }
            }
        } else {
            Icon(
                painter = InteropFeature.ALBUM.iconPainter(),
                contentDescription = null,
                modifier = Modifier
                    .size(30.dp)
                    .align(Alignment.Center),
                tint = Color.White.copy(alpha = 0.75f),
            )
        }
        // 底部信息渐变条
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    brush = Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                    ),
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = photo.label,
                style = MaterialTheme.typography.caption.copy(
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.5.sp,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (photo.takenAtText != null) {
                Text(
                    text = photo.takenAtText,
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 10.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
        if (photo.isVideo) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "▶ ${photo.durationText ?: ""}".trim(),
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }
    }
}

/** 占位缩略图渐变：按 id 稳定取色，色系与 AppColors accent 家族一致。 */
private fun placeholderBrush(id: String): Brush {
    val palettes = listOf(
        listOf(AppColors.accent, AppColors.accentDark),
        listOf(AppColors.accentLight, AppColors.accent),
        listOf(AppColors.accentLight, AppColors.accentDark),
        listOf(AppColors.accent, AppColors.lightThemePrimary),
        listOf(AppColors.accentLight, AppColors.lightThemePrimary),
        listOf(AppColors.accent, AppColors.darkThemePrimary),
    )
    val colors = palettes[(id.hashCode().mod(palettes.size))]
    return Brush.linearGradient(colors)
}

private fun previewPhotos(): List<AlbumPhotoItem> = listOf(
    AlbumPhotoItem("1", "IMG_2041.jpg", L10n.t("今天 09:41")),
    AlbumPhotoItem("2", "IMG_2040.jpg", L10n.t("今天 09:38")),
    AlbumPhotoItem("3", "VID_1032.mp4", L10n.t("昨天 18:20"), isVideo = true, durationText = "0:42"),
    AlbumPhotoItem("4", "IMG_2036.jpg", L10n.t("昨天 17:05")),
    AlbumPhotoItem("5", "IMG_2031.jpg", L10n.t("昨天 12:44")),
    AlbumPhotoItem("6", "IMG_2028.jpg", L10n.t("周一 20:16")),
    AlbumPhotoItem("7", "IMG_2020.jpg", L10n.t("周一 08:02")),
    AlbumPhotoItem("8", "VID_1027.mp4", L10n.t("周日 19:30"), isVideo = true, durationText = "1:15"),
    AlbumPhotoItem("9", "IMG_2015.jpg", L10n.t("周日 15:47")),
)

@Preview(name = L10n.t("相册网格 · 浅色"), showBackground = true, heightDp = 760)
@Composable
private fun AlbumGridPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            AlbumGridScreen(
                memberName = L10n.t("妈妈"),
                photos = previewPhotos(),
                scopeText = L10n.t("妈妈授权了最近 30 天的照片"),
                expiresText = L10n.t("授权还剩 52 分钟"),
                onPhotoClick = {},
                onStopViewing = {},
                onBack = {},
            )
        }
    }
}

@Preview(
    name = L10n.t("相册网格 · 深色"),
    showBackground = true,
    heightDp = 760,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun AlbumGridPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            AlbumGridScreen(
                memberName = L10n.t("妈妈"),
                photos = previewPhotos(),
                scopeText = L10n.t("妈妈授权了最近 30 天的照片"),
                expiresText = L10n.t("授权还剩 52 分钟"),
                onPhotoClick = {},
                onStopViewing = {},
                onBack = {},
            )
        }
    }
}
