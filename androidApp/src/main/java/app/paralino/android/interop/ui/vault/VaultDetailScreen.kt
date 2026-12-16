package app.paralino.android.interop.ui.vault

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.screen.ScreenshotEscrowCopy
import app.paralino.android.interop.ui.CopyableText
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.vault.ScreenshotKeyState
import app.paralino.android.interop.vault.VaultItem
import app.paralino.android.interop.vault.VaultItemType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 保存库详情页：按类型展示内容 + 授权信息卡 + 删除 / 导出（均二次确认）。
 *
 * 铁律落地：
 * - 授权信息卡明示：对方是谁、授权票据尾号、是否同意保存、保存时间、文件哈希尾号，
 *   每条保存都能追溯到对方的同意；
 * - 导出二次确认，文案明示「导出后脱离加密保护」；
 * - 删除二次确认，删完不可恢复写清。
 *
 * 播放为接口占位：[VaultPlaybackState] 状态模型 + 播放/暂停、拖动回调，
 * 接入时由上层用 ExoPlayer（视频）/ MediaPlayer（音频）驱动并回填进度；
 * 视频画面经 [videoContent] 注入（PlayerView 的 AndroidView），图片经 [imageContent] 注入，
 * 本文件不引入播放器 / 图片加载依赖。定位地图为占位卡，接入时可换真实地图组件。
 */

/** 播放状态模型（视频/音频共用），由上层播放器回填。 */
data class VaultPlaybackState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    /** 总时长；0 或未知时进度条禁用，文案回退到条目 durationMs。 */
    val durationMs: Long = 0,
    val isBuffering: Boolean = false,
)

/** 定位详情（上层解析 detailJson 后传入；不传则本文件粗解析 detailJson 兜底）。 */
data class VaultLocationDetail(
    val latitude: Double?,
    val longitude: Double?,
    val addressText: String?,
    val accuracyText: String? = null,
)

/**
 * @param playbackState 视频/音频播放状态；图片/定位/应用情况忽略。
 * @param onTogglePlayPause 播放/暂停切换（接 ExoPlayer / MediaPlayer）。
 * @param onSeekToFraction 拖动进度条，参数 0f..1f（接播放器 seekTo）。
 * @param locationDetail 定位详情，null 时粗解析 item.detailJson。
 * @param appUsageSnapshotText 应用情况快照文本，null 时粗解析 detailJson 的 snapshotText。
 * @param imageContent 真实图片注入点（相册照片/截屏）；null 时占位块。
 * @param videoContent 真实视频画面注入点（PlayerView）；null 时占位块。
 * @param onExport 确认导出后回调（上层走系统分享/保存，文件脱离加密保护）。
 * @param onDelete 确认删除后回调（上层删文件+索引并返回列表）。
 * @param screenshotPaid 兼容保留（阶段45-A 旧半屏图解锁不再
 *   要求付费，恒显示解锁入口）。
 * @param screenshotUnlocking 完整图解锁进行中（按钮禁用防重复申请）。
 * @param onRetryScreenshotUnlock 手动重试解锁（接 ScreenshotUnlockManager.unlockOne）；
 *   null 时只显示提示不显示按钮。
 * @param onOpenPaywall 兼容保留，不再用于截屏解锁。
 */
@Composable
fun VaultDetailScreen(
    item: VaultItem,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
    playbackState: VaultPlaybackState = VaultPlaybackState(),
    onTogglePlayPause: (() -> Unit)? = null,
    onSeekToFraction: ((Float) -> Unit)? = null,
    locationDetail: VaultLocationDetail? = null,
    appUsageSnapshotText: String? = null,
    onBack: (() -> Unit)? = null,
    imageContent: (@Composable () -> Unit)? = null,
    videoContent: (@Composable () -> Unit)? = null,
    screenshotPaid: Boolean = false,
    screenshotUnlocking: Boolean = false,
    onRetryScreenshotUnlock: (() -> Unit)? = null,
    onOpenPaywall: (() -> Unit)? = null,
) {
    var showDeleteConfirm by remember(item.id) { mutableStateOf(false) }
    var showExportConfirm by remember(item.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        // 顶部：返回 + 标题 + 类型徽章
        Row(verticalAlignment = Alignment.CenterVertically) {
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
                    text = item.title.ifBlank { item.type.labelZh },
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${item.peerName} · ${formatVaultDateTime(item.createdAt)}",
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            VaultTypePill(type = item.type)
        }
        Spacer(Modifier.height(18.dp))

        // 按类型展示内容区
        when (item.type) {
            VaultItemType.ALBUM_PHOTO, VaultItemType.SCREENSHOT ->
                VaultImageArea(item = item, imageContent = imageContent)
            VaultItemType.SCREEN_RECORD, VaultItemType.CAMERA_RECORD ->
                VaultVideoArea(
                    item = item,
                    playbackState = playbackState,
                    onTogglePlayPause = onTogglePlayPause,
                    onSeekToFraction = onSeekToFraction,
                    videoContent = videoContent,
                )
            VaultItemType.AUDIO_RECORD ->
                VaultAudioArea(
                    item = item,
                    playbackState = playbackState,
                    onTogglePlayPause = onTogglePlayPause,
                    onSeekToFraction = onSeekToFraction,
                )
            VaultItemType.LOCATION ->
                VaultLocationArea(item = item, locationDetail = locationDetail)
            VaultItemType.APP_USAGE ->
                VaultAppUsageArea(item = item, snapshotText = appUsageSnapshotText)
        }
        Spacer(Modifier.height(16.dp))

        // 旧版半屏截图的完整图解锁提示/重试入口（不要求付费）。
        if (item.type == VaultItemType.SCREENSHOT &&
            item.screenshotKeyState == ScreenshotKeyState.ESCROWED
        ) {
            VaultScreenshotEscrowBanner(
                paid = true,
                unlocking = screenshotUnlocking,
                onRetryUnlock = onRetryScreenshotUnlock,
                onOpenPaywall = null,
            )
            Spacer(Modifier.height(16.dp))
        }

        VaultGrantInfoCard(item = item)
        Spacer(Modifier.height(16.dp))

        // 操作：导出（次按钮）+ 删除（红色描边），都先弹二次确认
        Row(modifier = Modifier.fillMaxWidth()) {
            InteropSecondaryButton(
                text = L10n.t("导出"),
                onClick = { showExportConfirm = true },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            InteropSecondaryButton(
                text = L10n.t("删除"),
                onClick = { showDeleteConfirm = true },
                modifier = Modifier.weight(1f),
                danger = true,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                painter = CoreAppIcons.PrivacyTip.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = L10n.t("保存需对方事先同意，这条内容是对方授权时明确同意保存的。") +
                    L10n.t("导出后文件将脱离保存库的加密保护，请妥善保管。"),
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                    lineHeight = 17.sp,
                ),
            )
        }
    }

    if (showDeleteConfirm) {
        VaultConfirmDialog(
            icon = CoreAppIcons.Delete.asPainterResource(),
            title = L10n.t("删除这条保存？"),
            message = L10n.tp("「", (item.title.ifBlank { item.type.labelZh }), L10n.t("」将从保存库中删除，")) +
                L10n.t("加密文件一并清除，删除后无法恢复。"),
            confirmText = L10n.t("删除"),
            danger = true,
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
    if (showExportConfirm) {
        VaultConfirmDialog(
            icon = CoreAppIcons.DownloadArrow.asPainterResource(),
            title = L10n.t("导出这条保存？"),
            message = L10n.t("导出后文件将脱离保存库的加密保护，变成普通文件，") +
                L10n.t("拿到文件的人都能打开。请确认接收方和存放位置安全后再导出。"),
            confirmText = L10n.t("仍要导出"),
            onConfirm = {
                showExportConfirm = false
                onExport()
            },
            onDismiss = { showExportConfirm = false },
        )
    }
}

/**
 * 旧版半屏截图横幅：显示完整图待解锁 + 手动重试入口
 * （不要求付费；失败保留半屏可再试）。
 */
@Composable
private fun VaultScreenshotEscrowBanner(
    paid: Boolean,
    unlocking: Boolean,
    onRetryUnlock: (() -> Unit)?,
    onOpenPaywall: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .padding(16.dp),
    ) {
        Text(
            text = if (paid) {
                ScreenshotEscrowCopy.UNLOCK_PENDING_HINT
            } else {
                ScreenshotEscrowCopy.LOCKED_HINT
            },
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                lineHeight = 20.sp,
            ),
        )
        if (!paid && onOpenPaywall != null) {
            Spacer(Modifier.height(12.dp))
            InteropSecondaryButton(
                text = L10n.t("付费解锁完整截图"),
                onClick = onOpenPaywall,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (paid && onRetryUnlock != null) {
            Spacer(Modifier.height(12.dp))
            InteropSecondaryButton(
                text = if (unlocking) L10n.t("正在解锁完整图…") else L10n.t("重试解锁完整图"),
                onClick = onRetryUnlock,
                modifier = Modifier.fillMaxWidth(),
                enabled = !unlocking,
            )
        }
    }
}

/** 图片查看区：占位渐变块 + 图标，真实图片经 imageContent 注入（建议支持双指缩放）。 */
@Composable
private fun VaultImageArea(
    item: VaultItem,
    imageContent: (@Composable () -> Unit)?,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .shadow(4.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(
                brush = Brush.linearGradient(
                    listOf(
                        AppColors.accent.copy(alpha = if (MaterialTheme.colors.isLight) 0.28f else 0.36f),
                        AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.45f else 0.58f),
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (imageContent != null) {
            Box(modifier = Modifier.fillMaxSize()) { imageContent() }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painter = item.type.iconPainter(),
                    contentDescription = null,
                    modifier = Modifier.size(54.dp),
                    tint = Color.White,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = item.type.labelZh,
                    style = MaterialTheme.typography.subtitle1.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = L10n.t("图片将显示在这里"),
                    style = MaterialTheme.typography.body2.copy(
                        color = Color.White.copy(alpha = 0.8f),
                    ),
                )
            }
        }
    }
}

/** 视频播放区：16:9 深色画面占位 + 底部播放控制（接口占位，接 ExoPlayer）。 */
@Composable
private fun VaultVideoArea(
    item: VaultItem,
    playbackState: VaultPlaybackState,
    onTogglePlayPause: (() -> Unit)?,
    onSeekToFraction: ((Float) -> Unit)?,
    videoContent: (@Composable () -> Unit)?,
) {
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .shadow(4.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.35f))
                .clip(RoundedCornerShape(20.dp))
                .background(
                    brush = Brush.radialGradient(
                        listOf(AppColors.darkSurface, AppColors.darkBackground),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (videoContent != null) {
                Box(modifier = Modifier.fillMaxSize()) { videoContent() }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        painter = item.type.iconPainter(),
                        contentDescription = null,
                        modifier = Modifier.size(46.dp),
                        tint = AppColors.accentLight,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = L10n.tp((item.type.labelZh), L10n.t("画面")),
                        style = MaterialTheme.typography.subtitle1.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = L10n.t("视频将显示在这里"),
                        style = MaterialTheme.typography.body2.copy(
                            color = Color.White.copy(alpha = 0.68f),
                        ),
                    )
                }
            }
            // 中央播放/暂停大按钮（缓冲中转圈）
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(
                        if (onTogglePlayPause != null) {
                            AppColors.accentDark.copy(alpha = 0.92f)
                        } else {
                            Color.White.copy(alpha = 0.18f)
                        },
                    )
                    .then(
                        if (onTogglePlayPause != null) {
                            Modifier.clickable(onClick = onTogglePlayPause)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (playbackState.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        color = Color.White,
                        strokeWidth = 3.dp,
                    )
                } else {
                    Icon(
                        painter = if (playbackState.isPlaying) {
                            vaultPausePainter()
                        } else {
                            vaultPlayPainter()
                        },
                        contentDescription = if (playbackState.isPlaying) L10n.t("暂停") else L10n.t("播放"),
                        modifier = Modifier.size(30.dp),
                        tint = Color.White,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        VaultPlaybackProgress(
            item = item,
            playbackState = playbackState,
            onSeekToFraction = onSeekToFraction,
        )
    }
}

/** 音频播放区：波形占位 + 播放按钮 + 进度（接口占位，接 MediaPlayer）。 */
@Composable
private fun VaultAudioArea(
    item: VaultItem,
    playbackState: VaultPlaybackState,
    onTogglePlayPause: (() -> Unit)?,
    onSeekToFraction: ((Float) -> Unit)?,
) {
    val totalMs = playbackState.durationMs.takeIf { it > 0 } ?: (item.durationMs ?: 0)
    val fraction = if (totalMs > 0) {
        (playbackState.positionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(
                        brush = Brush.linearGradient(
                            listOf(AppColors.accent, AppColors.accentDark),
                        ),
                    )
                    .then(
                        if (onTogglePlayPause != null) {
                            Modifier.clickable(onClick = onTogglePlayPause)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (playbackState.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = Color.White,
                        strokeWidth = 3.dp,
                    )
                } else {
                    Icon(
                        painter = if (playbackState.isPlaying) {
                            vaultPausePainter()
                        } else {
                            vaultPlayPainter()
                        },
                        contentDescription = if (playbackState.isPlaying) L10n.t("暂停") else L10n.t("播放"),
                        modifier = Modifier.size(27.dp),
                        tint = Color.White,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            // 波形占位：固定高度序列，已播部分 accent、未播灰色（真实波形接入时替换）
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val heights = listOf(
                    14, 24, 34, 22, 40, 30, 18, 36, 44, 28, 16, 32,
                    42, 24, 38, 20, 30, 46, 26, 34, 18, 28, 40, 22,
                )
                heights.forEachIndexed { index, heightDp ->
                    val played = index.toFloat() / heights.size <= fraction
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(heightDp.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(
                                if (played) {
                                    AppColors.accent
                                } else {
                                    MaterialTheme.colors.onSurface.copy(alpha = 0.22f)
                                },
                            ),
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        VaultPlaybackProgress(
            item = item,
            playbackState = playbackState,
            onSeekToFraction = onSeekToFraction,
        )
    }
}

/** 播放进度：当前/总时长 + Slider 拖动（回调 fraction，上层 seekTo）。 */
@Composable
private fun VaultPlaybackProgress(
    item: VaultItem,
    playbackState: VaultPlaybackState,
    onSeekToFraction: ((Float) -> Unit)?,
) {
    val totalMs = playbackState.durationMs.takeIf { it > 0 } ?: (item.durationMs ?: 0)
    val fraction = if (totalMs > 0) {
        (playbackState.positionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = formatVaultDurationMs(playbackState.positionMs),
            style = MaterialTheme.typography.caption.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = interopAccentContent(),
            ),
        )
        Slider(
            value = fraction,
            onValueChange = { onSeekToFraction?.invoke(it) },
            enabled = onSeekToFraction != null && totalMs > 0,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            colors = SliderDefaults.colors(
                thumbColor = if (MaterialTheme.colors.isLight) {
                    AppColors.accentDark
                } else {
                    AppColors.accent
                },
                activeTrackColor = AppColors.accent,
                inactiveTrackColor = MaterialTheme.colors.onSurface.copy(alpha = 0.18f),
                disabledThumbColor = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                disabledActiveTrackColor = AppColors.accent.copy(alpha = 0.4f),
                disabledInactiveTrackColor = MaterialTheme.colors.onSurface.copy(alpha = 0.12f),
            ),
        )
        Text(
            text = if (totalMs > 0) formatVaultDurationMs(totalMs) else "--:--",
            style = MaterialTheme.typography.caption.copy(
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            ),
        )
    }
}

/** 定位区：地图占位卡 + 坐标 / 地址 / 时间文本。 */
@Composable
private fun VaultLocationArea(
    item: VaultItem,
    locationDetail: VaultLocationDetail?,
) {
    val detail = locationDetail ?: VaultLocationDetail(
        latitude = vaultDetailJsonDouble(item.detailJson, "latitude"),
        longitude = vaultDetailJsonDouble(item.detailJson, "longitude"),
        addressText = vaultDetailJsonString(item.detailJson, "address"),
        accuracyText = vaultDetailJsonDouble(item.detailJson, "accuracyMeters")
            ?.let { L10n.tp(L10n.t("精度约 "), (it.toInt()), L10n.t(" 米")) },
    )
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .shadow(4.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
                .clip(RoundedCornerShape(20.dp))
                .background(
                    brush = Brush.linearGradient(
                        listOf(
                            AppColors.accent.copy(alpha = if (MaterialTheme.colors.isLight) 0.22f else 0.30f),
                            AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.38f else 0.50f),
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.Map.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(120.dp),
                tint = Color.White.copy(alpha = 0.22f),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painter = CoreAppIcons.LocationOnFilled.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(46.dp),
                    tint = Color.White,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = L10n.t("地图将显示在这里"),
                    style = MaterialTheme.typography.body2.copy(
                        color = Color.White.copy(alpha = 0.9f),
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colors.surface)
                .padding(16.dp),
        ) {
            // 坐标/地址长按复制本身；未知/暂无时不复制占位文案。
            VaultInfoRow(
                label = L10n.t("坐标"),
                value = if (detail.latitude != null && detail.longitude != null) {
                    "%.6f, %.6f".format(detail.latitude, detail.longitude)
                } else {
                    L10n.t("未知")
                },
                monospace = true,
                copyable = detail.latitude != null &&
                    detail.longitude != null,
            )
            VaultInfoRow(
                label = L10n.t("地址"),
                value = detail.addressText ?: L10n.t("暂无地址信息"),
                copyable = !detail.addressText.isNullOrBlank(),
            )
            if (detail.accuracyText != null) {
                VaultInfoRow(label = L10n.t("精度"), value = detail.accuracyText)
            }
            VaultInfoRow(label = L10n.t("记录时间"), value = formatVaultDateTime(item.createdAt), last = true)
        }
    }
}

/** 应用情况快照区：文本卡。 */
@Composable
private fun VaultAppUsageArea(item: VaultItem, snapshotText: String?) {
    val text = snapshotText
        ?: vaultDetailJsonString(item.detailJson, "snapshotText")
        ?: L10n.t("暂无快照文本")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppColors.accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.BarChartStats.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(23.dp),
                    tint = interopAccentContent(),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = L10n.t("应用情况快照"),
                    style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                )
                Text(
                    text = formatVaultDateTime(item.createdAt),
                    style = MaterialTheme.typography.caption.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.85f),
                lineHeight = 21.sp,
            ),
        )
    }
}

/** 授权信息卡：对方 / 保存同意标记 / 票据尾号 / 保存时间 / 大小 / 哈希尾号。 */
@Composable
private fun VaultGrantInfoCard(item: VaultItem) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.LicenseTicket.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = L10n.t("授权信息"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(14.dp))
        VaultInfoRow(label = L10n.t("来自"), value = item.peerName)
        // 保存同意标记：同意=绿勾，未同意=红警告（正常不应出现未同意条目，出现即异常明示）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = L10n.t("保存同意"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
                modifier = Modifier.widthIn(min = 84.dp),
            )
            Icon(
                painter = if (item.saveAllowed) {
                    CoreAppIcons.CheckCircle.asPainterResource()
                } else {
                    CoreAppIcons.Warning.asPainterResource()
                },
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                tint = if (item.saveAllowed) interopAccentContent() else AppColors.redMain,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (item.saveAllowed) {
                    L10n.t("对方已同意保存")
                } else {
                    L10n.t("未记录保存同意（异常，请删除）")
                },
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.saveAllowed) {
                        interopAccentContent()
                    } else {
                        AppColors.redMain
                    },
                ),
            )
        }
        VaultInfoRow(label = L10n.t("授权票据"), value = vaultTail(item.grantNonce), monospace = true)
        VaultInfoRow(label = L10n.t("保存时间"), value = formatVaultDateTime(item.createdAt))
        VaultInfoRow(
            label = L10n.t("文件大小"),
            value = buildString {
                append(formatVaultBytes(item.sizeBytes))
                if (item.durationMs != null) {
                    append(L10n.t(" · 时长 "))
                    append(formatVaultDurationMs(item.durationMs))
                }
            },
        )
        VaultInfoRow(label = L10n.t("文件哈希"), value = vaultTail(item.sha256, 12), monospace = true, last = true)
    }
}

/** 信息行：左标签右值，行间细分隔线。 */
@Composable
private fun VaultInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false,
    last: Boolean = false,
    copyable: Boolean = false,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
                // 比例宽度而非固定 84dp：大字体 / 小屏下标签不截断、值不被挤没
                modifier = Modifier.weight(0.34f),
            )
            Spacer(Modifier.width(10.dp))
            if (copyable) {
                CopyableText(
                    text = value,
                    copyLabel = label,
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = if (monospace) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.Default
                        },
                    ),
                    modifier = Modifier.weight(0.66f),
                )
            } else {
                Text(
                    text = value,
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    ),
                    modifier = Modifier.weight(0.66f),
                )
            }
        }
        if (!last) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colors.onSurface.copy(alpha = 0.07f)),
            )
        }
    }
}

@Preview(name = L10n.t("保存库详情 · 视频浅色"), showBackground = true, heightDp = 920)
@Composable
private fun VaultDetailPreviewLightVideo() {
    val item = vaultPreviewItems().first { it.type == VaultItemType.SCREEN_RECORD }
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            VaultDetailScreen(
                item = item,
                onDelete = {},
                onExport = {},
                playbackState = VaultPlaybackState(
                    isPlaying = true,
                    positionMs = 42_000,
                    durationMs = item.durationMs ?: 0,
                ),
                onTogglePlayPause = {},
                onSeekToFraction = {},
                onBack = {},
            )
        }
    }
}

@Preview(
    name = L10n.t("保存库详情 · 定位深色"),
    showBackground = true,
    heightDp = 920,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun VaultDetailPreviewDarkLocation() {
    val item = vaultPreviewItems().first { it.type == VaultItemType.LOCATION }
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            VaultDetailScreen(
                item = item,
                onDelete = {},
                onExport = {},
                onBack = {},
            )
        }
    }
}

@Preview(name = L10n.t("保存库详情 · 音频浅色"), showBackground = true, heightDp = 820)
@Composable
private fun VaultDetailPreviewLightAudio() {
    val item = vaultPreviewItems().first { it.type == VaultItemType.AUDIO_RECORD }
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            VaultDetailScreen(
                item = item,
                onDelete = {},
                onExport = {},
                playbackState = VaultPlaybackState(
                    isPlaying = false,
                    positionMs = 18_000,
                    durationMs = item.durationMs ?: 0,
                ),
                onTogglePlayPause = {},
                onSeekToFraction = {},
                onBack = {},
            )
        }
    }
}

@Preview(
    name = L10n.t("保存库详情 · 应用情况深色"),
    showBackground = true,
    heightDp = 820,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun VaultDetailPreviewDarkAppUsage() {
    val item = vaultPreviewItems().first { it.type == VaultItemType.APP_USAGE }
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            VaultDetailScreen(
                item = item,
                onDelete = {},
                onExport = {},
                onBack = {},
            )
        }
    }
}
