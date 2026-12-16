package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.content.res.Configuration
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.masking.MaskReason
import app.paralino.android.interop.webrtc.VideoQualityTier
import app.paralino.android.interop.ui.masking.MaskedPlaceholder
import app.paralino.android.interop.ui.masking.MaskedRegionBanner
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme
import kotlinx.coroutines.delay

/**
 * 摄像头 / 屏幕 / 麦克风观看页。
 *
 * 全屏视频区由调用方通过 [videoContent] 注入（WebRTC SurfaceViewRenderer 等），
 * 本文件只负责占位、顶部信息、底部控制栏与终态展示。
 *
 * 铁律落地：
 * - 顶部常驻成员名 + 状态（连接中 / 共享中 + 时长），不做成可隐藏的浮层；
 * - 底部红色停止按钮始终可见，一键停止；
 * - 对方拒绝 / 授权过期 / 已停止时整屏明确展示原因并给出返回，不黑屏装死。
 *
 * 静音、连接状态由调用方传入；时长以调用方传入的开始时间戳
 * 为准，本页内部每 250ms 走秒刷新（阶段64：旧版只在重组时
 * 现算一次，摄像头/屏幕录制时长永远停在 00:00）。
 */

/** 观看页连接状态。REJECTED / EXPIRED / STOPPED 为终态，整屏展示。 */
enum class ViewerConnectionState(val label: String) {
    /** 请求已发出，等对方在弹窗中确认。 */
    WAITING_CONSENT(L10n.t("暂未同意，请等待")),

    /** 对方已同意，正在建立连接。 */
    CONNECTING(L10n.t("连接中")),

    /** 正在观看。 */
    LIVE(L10n.t("共享中")),

    REJECTED(L10n.t("对方已拒绝")),
    EXPIRED(L10n.t("授权已过期")),
    STOPPED(L10n.t("已停止")),
}

private val ViewerControlBarColor = AppColors.darkSurface.copy(alpha = 0.70f) // 半透明深色控制栏
private val ViewerBackground = AppColors.darkBackground // 观看页全屏深色底（深浅主题下一致）

/**
 * 由开始时间戳算已过秒数（阶段64 纯函数，可单测）：
 * 时间戳未知（<=0）用兜底值；时钟回拨/未来时间戳不显示负数。
 */
internal fun elapsedSecondsSince(
    startedAtMs: Long,
    nowMs: Long,
    fallbackSeconds: Long,
): Long = if (startedAtMs > 0L) {
    ((nowMs - startedAtMs) / 1000).coerceAtLeast(0L)
} else {
    fallbackSeconds.coerceAtLeast(0L)
}

/**
 * @param feature 正在观看的入口（CAMERA_FRONT / CAMERA_BACK / SCREEN_LIVE / MIC）。
 * @param onSwitchCamera 切换前/后摄像头，仅摄像头类入口显示该按钮；传 null 不显示。
 * @param onToggleMute 静音切换（本地播放静音），传 null 不显示。
 * @param onScreenshot 截取当前画面一帧，传 null 不显示。
 * @param videoContent 真实视频画面注入点；为 null 时显示占位区。
 * @param maskedReason 整屏屏蔽原因（第五阶段）：非空且 LIVE 时整屏显示
 *   [MaskedPlaceholder]，即使 [videoContent] 非空也不渲染真实画面
 *   （绝不透出最后一帧）；连接状态仍为 LIVE，屏蔽解除传 null 即恢复。
 *   选参数而非新枚举值：屏蔽是 LIVE 的子状态，不是终态，停止/时长照常。
 * @param regionMaskReason 区域打码原因：非空且 LIVE 且未整屏屏蔽时，
 *   画面上方叠 [MaskedRegionBanner] 小字提示条。
 */
@Composable
fun ViewerScreen(
    feature: InteropFeature,
    memberName: String,
    connectionState: ViewerConnectionState,
    elapsedSeconds: Long,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    isMuted: Boolean = false,
    onSwitchCamera: (() -> Unit)? = null,
    onToggleMute: (() -> Unit)? = null,
    onScreenshot: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    videoContent: (@Composable () -> Unit)? = null,
    maskedReason: MaskReason? = null,
    regionMaskReason: MaskReason? = null,
    /**
     * 清晰度档位（屏幕/摄像头）：非空时底部控制栏上方显示
     * 流畅/默认/高清/超清选择条，切换即时通知对方采集端并
     * 持久化（接线在调用方）；麦克风页传 null 不显示。
     */
    videoQuality: VideoQualityTier? = null,
    onVideoQualityChange: ((VideoQualityTier) -> Unit)? = null,
    /**
     * 阶段44-2 未付费：只有流畅档可选，其余档位小字带锁、
     * 点选走 [onLockedVideoQualityClick]（低调进付费页），
     * 不切换档位；付费后默认档起自由选择。
     */
    videoQualityLocked: Boolean = false,
    onLockedVideoQualityClick: (() -> Unit)? = null,
    /**
     * 保险库录制（阶段44-3，屏幕/摄像头画面、无声音）：非空时底部
     * 控制栏显示录制按钮；[isRecording] 时红点+计时、点按停录保存。
     * 对方未同意保存时按钮仍可点，由上层明示不能录（不静默无反应）。
     * 麦克风页传 null 不显示（录音未接通，见清单诚实标注）。
     */
    isRecording: Boolean = false,
    recordingElapsedSeconds: Long = 0L,
    onToggleRecording: (() -> Unit)? = null,
    /**
     * 会话/录制开始时间戳（epoch ms，0=未知）：非 0 时本页内部
     * 走秒计时显示，[elapsedSeconds]/[recordingElapsedSeconds]
     * 只作未知时间戳时的兜底值。摄像头与屏幕共用本页，一并生效。
     */
    sessionStartedAtMs: Long = 0L,
    recordingStartedAtMs: Long = 0L,
) {
    val isTerminal = connectionState == ViewerConnectionState.REJECTED ||
        connectionState == ViewerConnectionState.EXPIRED ||
        connectionState == ViewerConnectionState.STOPPED
    val isCamera = feature == InteropFeature.CAMERA_FRONT || feature == InteropFeature.CAMERA_BACK
    val isMasked = maskedReason != null &&
        connectionState == ViewerConnectionState.LIVE && !isTerminal
    // 横屏（仅视频观看页放开，见 OrientationPolicy）：高度紧，
    // 顶部/底部栏收紧内边距与按钮尺寸，画面占比优先。
    val isLandscape = LocalConfiguration.current.orientation ==
        Configuration.ORIENTATION_LANDSCAPE
    // 走秒计时（阶段64）：共享中或录制中时每 250ms 刷新当前
    // 时间，显示时长随之逐秒增加；终态/未连接不空转。开始
    // 时间戳变化（新会话/新一轮录制）时立即对齐，不沿用旧值。
    val tickerActive = connectionState == ViewerConnectionState.LIVE ||
        isRecording
    var nowMs by remember(sessionStartedAtMs, recordingStartedAtMs) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(tickerActive, sessionStartedAtMs, recordingStartedAtMs) {
        if (!tickerActive) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(250)
        }
    }
    val displayElapsedSeconds = elapsedSecondsSince(
        startedAtMs = sessionStartedAtMs,
        nowMs = nowMs,
        fallbackSeconds = elapsedSeconds,
    )
    val displayRecordingElapsedSeconds = if (isRecording) {
        elapsedSecondsSince(
            startedAtMs = recordingStartedAtMs,
            nowMs = nowMs,
            fallbackSeconds = recordingElapsedSeconds,
        )
    } else {
        recordingElapsedSeconds
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ViewerBackground),
    ) {
        // 全屏视频区 / 占位区；整屏屏蔽优先于真实画面，绝不透出最后一帧
        if (isMasked) {
            MaskedPlaceholder(reason = maskedReason)
        } else if (videoContent != null && !isTerminal) {
            Box(modifier = Modifier.fillMaxSize()) { videoContent() }
        } else {
            ViewerPlaceholder(
                feature = feature,
                memberName = memberName,
                connectionState = connectionState,
            )
        }

        // 顶部信息栏：半透明深色，成员名 + 状态常驻
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent),
                    ),
                )
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = if (isLandscape) 6.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(ViewerControlBarColor)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                        contentDescription = L10n.t("返回"),
                        modifier = Modifier.size(22.dp),
                        tint = Color.White,
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        brush = androidx.compose.ui.graphics.Brush.linearGradient(
                            listOf(AppColors.accent, AppColors.accentDark),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = memberName.trim().take(1).ifEmpty { "?" },
                    style = MaterialTheme.typography.subtitle1.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${memberName} · ${feature.title}",
                    style = MaterialTheme.typography.subtitle1.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        isMasked ->
                            L10n.tp(L10n.t("敏感内容已屏蔽 "), (formatInteropDuration(displayElapsedSeconds)), L10n.t(" · 对方同步可见"))
                        connectionState == ViewerConnectionState.LIVE && isRecording ->
                            L10n.tp(L10n.t("共享中 "), (formatInteropDuration(displayElapsedSeconds)), L10n.t(" · 正在录制画面（无声音）")) +
                                L10n.tp(" ", (formatInteropDuration(displayRecordingElapsedSeconds)), L10n.t(" · 对方同步可见"))
                        connectionState == ViewerConnectionState.LIVE ->
                            L10n.tp(L10n.t("共享中 "), (formatInteropDuration(displayElapsedSeconds)), L10n.t(" · 对方同步可见"))
                        else -> connectionState.label
                    },
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.78f),
                        fontFamily = if (connectionState == ViewerConnectionState.LIVE) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.Default
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isMasked) {
                // 已屏蔽徽章替代 LIVE：金底锁图标，小字明示
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.highlightGold)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = CoreAppIcons.Lock.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = Color.Black.copy(alpha = 0.78f),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = L10n.t("已屏蔽"),
                        style = MaterialTheme.typography.caption.copy(
                            color = Color.Black.copy(alpha = 0.78f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                        ),
                        maxLines = 1,
                    )
                }
            } else if (connectionState == ViewerConnectionState.LIVE) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.redMain)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "LIVE",
                        style = MaterialTheme.typography.caption.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                        ),
                    )
                }
            }
        }

        // 区域打码提示条：叠在画面上方小字明示，不遮主体
        if (!isMasked && regionMaskReason != null &&
            connectionState == ViewerConnectionState.LIVE && !isTerminal
        ) {
            MaskedRegionBanner(
                reason = regionMaskReason,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 76.dp, start = 16.dp, end = 16.dp),
            )
        }

        // 清晰度档位选择条：底部控制栏上方居中胶囊，四档点选。
        // 切换即时生效（对方采集端改分辨率/帧率/码率上限，
        // 不重连），并记住选择下次沿用；默认档 = 原清晰度。
        if (!isTerminal && videoQuality != null &&
            onVideoQualityChange != null
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        horizontal = 12.dp,
                        vertical = if (isLandscape) 102.dp else 140.dp,
                    )
                    .clip(RoundedCornerShape(percent = 50))
                    .background(ViewerControlBarColor)
                    .border(
                        1.dp, Color.White.copy(alpha = 0.14f),
                        RoundedCornerShape(percent = 50),
                    )
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = L10n.t("清晰度"),
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                    ),
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                VideoQualityTier.entries.forEach { tier ->
                    val selected = tier == videoQuality
                    val lockedTier = videoQualityLocked &&
                        tier != VideoQualityTier.SMOOTH
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(percent = 50))
                            .background(
                                if (selected) AppColors.accent
                                else Color.White.copy(alpha = 0.12f),
                            )
                            .clickable {
                                if (lockedTier) {
                                    onLockedVideoQualityClick?.invoke()
                                } else {
                                    onVideoQualityChange(tier)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (lockedTier) {
                                tier.label + " 🔒"
                            } else {
                                tier.label
                            },
                            style = MaterialTheme.typography.caption.copy(
                                color = Color.White.copy(
                                    alpha = if (lockedTier) 0.55f else 1f,
                                ),
                                fontWeight = if (selected) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                                fontSize = 12.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // 底部控制栏：半透明深色胶囊，停止按钮红色居中放大
        if (!isTerminal) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        horizontal = 12.dp,
                        vertical = if (isLandscape) 8.dp else 20.dp,
                    )
                    .clip(RoundedCornerShape(28.dp))
                    .background(ViewerControlBarColor)
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                    .padding(
                        horizontal = 14.dp,
                        vertical = if (isLandscape) 8.dp else 14.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isCamera && onSwitchCamera != null) {
                    ViewerControlButton(
                        icon = CoreAppIcons.Refresh.asPainterResource(),
                        label = L10n.t("切换"),
                        onClick = onSwitchCamera,
                    )
                }
                if (onToggleMute != null) {
                    // 无静音专用图标：用文字标签为主，图标用 Communication / VisibilityOff 区分状态
                    ViewerControlButton(
                        icon = if (isMuted) {
                            CoreAppIcons.VisibilityOff.asPainterResource()
                        } else {
                            CoreAppIcons.Communication.asPainterResource()
                        },
                        label = if (isMuted) L10n.t("已静音") else L10n.t("静音"),
                        highlighted = isMuted,
                        onClick = onToggleMute,
                    )
                }
                // 停止：一键停止，红色大圆钮
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(if (isLandscape) 50.dp else 62.dp)
                            .clip(CircleShape)
                            .background(AppColors.redMain)
                            .clickable(onClick = onStop),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = CoreAppIcons.StopCircle.asPainterResource(),
                            contentDescription = L10n.t("停止"),
                            modifier = Modifier.size(30.dp),
                            tint = Color.White,
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = L10n.t("停止"),
                        style = MaterialTheme.typography.caption.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
                if (onScreenshot != null) {
                    ViewerControlButton(
                        icon = CoreAppIcons.Visibility.asPainterResource(),
                        label = L10n.t("截屏"),
                        onClick = onScreenshot,
                    )
                }
                if (onToggleRecording != null) {
                    // 录制并保存到保险库：红点=可录，录制中变方块+计时。
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(if (isLandscape) 44.dp else 52.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isRecording) {
                                        AppColors.redMain
                                    } else {
                                        Color.White.copy(alpha = 0.14f)
                                    },
                                )
                                .border(
                                    1.dp, Color.White.copy(alpha = 0.25f),
                                    CircleShape,
                                )
                                .clickable(onClick = onToggleRecording),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isRecording) 16.dp else 18.dp)
                                    .clip(
                                        if (isRecording) {
                                            RoundedCornerShape(4.dp)
                                        } else {
                                            CircleShape
                                        },
                                    )
                                    .background(
                                        if (isRecording) {
                                            Color.White
                                        } else {
                                            AppColors.redMain
                                        },
                                    ),
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = if (isRecording) {
                                L10n.tp(L10n.t("停录 "), (formatInteropDuration(displayRecordingElapsedSeconds)))
                            } else {
                                L10n.t("录制")
                            },
                            style = MaterialTheme.typography.caption.copy(
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        } else {
            // 终态：明确原因 + 返回，不黑屏
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 24.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                InteropPrimaryButton(
                    text = L10n.t("返回"),
                    onClick = onBack ?: onStop,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ViewerControlButton(
    icon: Painter,
    label: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(
                    if (highlighted) AppColors.accent.copy(alpha = 0.85f)
                    else Color.White.copy(alpha = 0.14f),
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = icon,
                contentDescription = label,
                modifier = Modifier.size(24.dp),
                tint = Color.White,
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.caption.copy(
                color = Color.White.copy(alpha = 0.88f),
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

/** 无画面时的占位区：按状态给出明确文案，拒绝/过期用红色图标。 */
@Composable
private fun ViewerPlaceholder(
    feature: InteropFeature,
    memberName: String,
    connectionState: ViewerConnectionState,
) {
    val isProblem = connectionState == ViewerConnectionState.REJECTED ||
        connectionState == ViewerConnectionState.EXPIRED
    val (title, subtitle) = when (connectionState) {
        ViewerConnectionState.WAITING_CONSENT ->
            L10n.tp(L10n.t("等待"), (memberName), L10n.t("确认")) to L10n.t("请求已发送，对方点「同意」后画面才会出现")
        ViewerConnectionState.CONNECTING ->
            L10n.t("正在连接") to L10n.tp(L10n.t("对方已同意，正在建立"), (feature.title), L10n.t("连接…"))
        ViewerConnectionState.LIVE ->
            L10n.tp((feature.title), L10n.t("画面")) to L10n.t("视频画面将显示在这里")
        ViewerConnectionState.REJECTED ->
            L10n.tp((memberName), L10n.t("拒绝了请求")) to L10n.t("对方已明确拒绝，这次没有看到任何内容")
        ViewerConnectionState.EXPIRED ->
            L10n.t("授权已过期") to L10n.t("查看已自动停止，需要的话重新发起请求")
        ViewerConnectionState.STOPPED ->
            L10n.t("已停止") to L10n.tp(L10n.t("本次"), (feature.title), L10n.t("共享已结束"))
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(AppColors.darkSurface, ViewerBackground),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 40.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(
                        if (isProblem) AppColors.redMain.copy(alpha = 0.16f)
                        else AppColors.accent.copy(alpha = 0.16f),
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (isProblem) {
                            AppColors.redMain.copy(alpha = 0.5f)
                        } else {
                            AppColors.accent.copy(alpha = 0.5f)
                        },
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (connectionState == ViewerConnectionState.WAITING_CONSENT ||
                    connectionState == ViewerConnectionState.CONNECTING
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(40.dp),
                        color = AppColors.accentLight,
                        strokeWidth = 3.dp,
                    )
                } else {
                    Icon(
                        painter = when {
                            connectionState == ViewerConnectionState.REJECTED ->
                                CoreAppIcons.Block.asPainterResource()
                            connectionState == ViewerConnectionState.EXPIRED ->
                                CoreAppIcons.AccessTime.asPainterResource()
                            else -> feature.iconPainter()
                        },
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = if (isProblem) AppColors.redMain else AppColors.accentLight,
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.h6.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2.copy(
                    color = Color.White.copy(alpha = 0.68f),
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Preview(name = L10n.t("观看页 · 共享中"), showBackground = true, heightDp = 760)
@Composable
private fun ViewerPreviewLive() {
    AppTheme(useDarkTheme = true) {
        ViewerScreen(
            feature = InteropFeature.CAMERA_FRONT,
            memberName = L10n.t("妈妈"),
            connectionState = ViewerConnectionState.LIVE,
            elapsedSeconds = 754,
            onStop = {},
            onSwitchCamera = {},
            onToggleMute = {},
            onScreenshot = {},
            onBack = {},
        )
    }
}

@Preview(
    name = L10n.t("观看页 · 被拒绝"),
    showBackground = true,
    heightDp = 760,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun ViewerPreviewRejected() {
    AppTheme(useDarkTheme = false) {
        ViewerScreen(
            feature = InteropFeature.SCREEN_LIVE,
            memberName = L10n.t("妈妈"),
            connectionState = ViewerConnectionState.REJECTED,
            elapsedSeconds = 0,
            onStop = {},
            onBack = {},
        )
    }
}

@Preview(name = L10n.t("观看页 · 敏感内容已屏蔽"), showBackground = true, heightDp = 760)
@Composable
private fun ViewerPreviewMasked() {
    AppTheme(useDarkTheme = true) {
        ViewerScreen(
            feature = InteropFeature.SCREEN_LIVE,
            memberName = L10n.t("妈妈"),
            connectionState = ViewerConnectionState.LIVE,
            elapsedSeconds = 754,
            onStop = {},
            onToggleMute = {},
            onBack = {},
            maskedReason = MaskReason.SENSITIVE_APP,
        )
    }
}
