package app.paralino.android.interop.ui.vault

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.formatInteropDuration
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 观看页「录制并保存」开关（供 ViewerScreen 底部/顶部区域嵌入）。
 *
 * 铁律落地：
 * - 保存需对方事先同意：只有授权票据明确同意保存（saveAllowed=true）时开关才能开启；
 *   未同意保存时开关禁用并明示原因，不提供任何绕过入口；
 * - 录制中红点闪烁 + 计时常驻显示，双方可见（对方端状态条同步提示由上层负责）；
 * - 开关关闭即停止录制并落盘到保存库（上层处理），不静默继续录。
 *
 * 无状态：同意标记、录制状态、已录秒数由参数传入；开关动作经 [onRecordingChange] 上报，
 * 上层真正开始/停止录制后回填 [isRecording] 与 [elapsedSeconds]（每秒刷新）。
 */

/**
 * @param saveAllowed 对方是否已事先同意保存（来自授权票据）；false 时禁用并显示说明。
 * @param isRecording 当前是否正在录制并保存。
 * @param elapsedSeconds 本次已录秒数，录制中显示计时。
 * @param peerName 对方名字，用于未同意说明文案；可空。
 * @param darkOverlay true 时深色半透明底 + 白字，适合叠在观看页视频上；
 *   false 时跟随主题的卡片底，适合放在页面内容区。
 */
@Composable
fun RecordingToggle(
    saveAllowed: Boolean,
    isRecording: Boolean,
    elapsedSeconds: Long,
    onRecordingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    peerName: String? = null,
    darkOverlay: Boolean = false,
) {
    val containerColor = when {
        darkOverlay -> AppColors.darkSurface.copy(alpha = 0.70f) // 同 ViewerScreen 控制栏
        isRecording -> AppColors.redMain.copy(alpha = if (MaterialTheme.colors.isLight) 0.07f else 0.14f)
        else -> MaterialTheme.colors.surface
    }
    val titleColor = if (darkOverlay) Color.White else MaterialTheme.colors.onSurface
    val subtitleColor = if (darkOverlay) {
        Color.White.copy(alpha = 0.75f)
    } else {
        MaterialTheme.colors.onSurface.copy(alpha = 0.62f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(containerColor)
            .then(
                when {
                    isRecording -> Modifier.border(
                        1.dp,
                        AppColors.redMain.copy(alpha = 0.55f),
                        RoundedCornerShape(18.dp),
                    )
                    darkOverlay -> Modifier.border(
                        1.dp,
                        Color.White.copy(alpha = 0.14f),
                        RoundedCornerShape(18.dp),
                    )
                    else -> Modifier
                },
            )
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isRecording) {
                RecordingDot()
                Spacer(Modifier.width(10.dp))
            } else {
                Icon(
                    painter = CoreAppIcons.Save.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = when {
                        !saveAllowed -> subtitleColor.copy(alpha = 0.55f)
                        darkOverlay -> AppColors.accentLight
                        else -> interopAccentContent()
                    },
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isRecording) L10n.t("正在录制并保存") else L10n.t("录制并保存"),
                        style = MaterialTheme.typography.subtitle2.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (saveAllowed || isRecording) {
                                titleColor
                            } else {
                                titleColor.copy(alpha = 0.5f)
                            },
                        ),
                    )
                    if (isRecording) {
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = formatInteropDuration(elapsedSeconds),
                            style = MaterialTheme.typography.body2.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.redMain,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        isRecording ->
                            L10n.t("录制内容将加密存入保存库，对方同步可见录制状态")
                        saveAllowed ->
                            L10n.t("对方已同意保存，开启后录制内容存入保存库")
                        peerName != null ->
                            L10n.tp((peerName), L10n.t("暂未同意保存，不能录制。保存需对方事先同意"))
                        else ->
                            L10n.t("对方暂未同意保存，不能录制。保存需对方事先同意")
                    },
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = if (!saveAllowed && !isRecording) {
                            if (darkOverlay) {
                                AppColors.highlightGold.copy(alpha = 0.95f)
                            } else {
                                interopGoldContent()
                            }
                        } else {
                            subtitleColor
                        },
                        lineHeight = 17.sp,
                    ),
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = isRecording,
                onCheckedChange = onRecordingChange,
                // 未同意保存时禁用开启；录制中始终允许关闭（停止录制不受限）
                enabled = saveAllowed || isRecording,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = AppColors.redMain,
                    uncheckedThumbColor = if (darkOverlay) {
                        Color.White.copy(alpha = 0.9f)
                    } else {
                        MaterialTheme.colors.surface
                    },
                    uncheckedTrackColor = if (darkOverlay) {
                        Color.White.copy(alpha = 0.30f)
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.28f)
                    },
                    disabledCheckedThumbColor = Color.White.copy(alpha = 0.6f),
                    disabledCheckedTrackColor = AppColors.redMain.copy(alpha = 0.4f),
                    disabledUncheckedThumbColor = if (darkOverlay) {
                        Color.White.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colors.surface
                    },
                    disabledUncheckedTrackColor = if (darkOverlay) {
                        Color.White.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.14f)
                    },
                ),
            )
        }
    }
}

/** 录制中红点：呼吸闪烁，明确表示正在录。 */
@Composable
private fun RecordingDot() {
    val transition = rememberInfiniteTransition(label = "vaultRecordingDot")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "vaultRecordingDotAlpha",
    )
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(AppColors.redMain.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(11.dp)
                .clip(CircleShape)
                .background(AppColors.redMain.copy(alpha = alpha)),
        )
    }
}

@Preview(name = L10n.t("录制开关 · 浅色三态"), showBackground = true, heightDp = 430)
@Composable
private fun RecordingTogglePreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(modifier = Modifier.padding(20.dp)) {
                RecordingToggle(
                    saveAllowed = true,
                    isRecording = false,
                    elapsedSeconds = 0,
                    onRecordingChange = {},
                    peerName = L10n.t("妈妈"),
                )
                Spacer(Modifier.height(14.dp))
                RecordingToggle(
                    saveAllowed = true,
                    isRecording = true,
                    elapsedSeconds = 754,
                    onRecordingChange = {},
                    peerName = L10n.t("妈妈"),
                )
                Spacer(Modifier.height(14.dp))
                RecordingToggle(
                    saveAllowed = false,
                    isRecording = false,
                    elapsedSeconds = 0,
                    onRecordingChange = {},
                    peerName = L10n.t("妈妈"),
                )
            }
        }
    }
}

@Preview(
    name = L10n.t("录制开关 · 深色叠加"),
    showBackground = true,
    heightDp = 430,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun RecordingTogglePreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = AppColors.darkBackground) {
            Column(modifier = Modifier.padding(20.dp)) {
                RecordingToggle(
                    saveAllowed = true,
                    isRecording = true,
                    elapsedSeconds = 65,
                    onRecordingChange = {},
                    peerName = L10n.t("妈妈"),
                    darkOverlay = true,
                )
                Spacer(Modifier.height(14.dp))
                RecordingToggle(
                    saveAllowed = false,
                    isRecording = false,
                    elapsedSeconds = 0,
                    onRecordingChange = {},
                    peerName = L10n.t("妈妈"),
                    darkOverlay = true,
                )
            }
        }
    }
}
