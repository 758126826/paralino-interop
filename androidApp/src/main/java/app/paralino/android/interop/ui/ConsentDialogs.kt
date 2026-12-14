package app.paralino.android.interop.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 互通确认弹窗：发起请求（底部弹窗）+ 收到请求（确认弹窗）+ 结果告知（拒绝/过期）。
 *
 * 铁律落地：
 * - 发起方必须写明理由，理由原样展示给对方；发送前明确说明「对方同意后才开始」；
 * - 接收方弹窗写清谁请求什么、理由、有效期选择，同意/拒绝同等醒目，拒绝不藏；
 * - 拒绝 / 过期用独立结果弹窗明确告知，不静默消失。
 *
 * 全部无状态：理由文本、有效期选择由调用方持有并传入。
 */

/** 授权有效期选项（接收方在同意前选择）。[durationMillis] 供上层生成 ConsentGrant.expiresAt。 */
enum class ConsentDurationOption(val label: String, val durationMillis: Long) {
    THIS_SESSION("仅本次", 30 * 60 * 1000L),
    FIFTEEN_MINUTES("15 分钟", 15 * 60 * 1000L),
    ONE_HOUR("1 小时", 60 * 60 * 1000L),
    TODAY("今天内", 12 * 60 * 60 * 1000L),
}

/** 弹窗顶部的大图标徽章：accent 渐变圆 + 白色图标。 */
@Composable
private fun ConsentIconBadge(feature: InteropFeature, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(
                brush = androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(AppColors.accent, AppColors.accentDark),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = feature.iconPainter(),
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = Color.White,
        )
    }
}

/** 说明要点行：小圆点 + 文字。 */
@Composable
private fun ConsentBullet(text: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(AppColors.accent),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                lineHeight = 20.sp,
            ),
        )
    }
}

/**
 * 发起请求底部弹窗内容。调用方把它放进 Dialog / ModalBottomSheet 均可；
 * 需要现成底部弹窗时用 [RequestConsentBottomSheet]。
 *
 * 理由必填：空白时发送按钮禁用——理由会原样展示给对方，这是互通确认的一部分。
 */
@Composable
fun RequestConsentSheetContent(
    feature: InteropFeature,
    memberName: String,
    reason: String,
    onReasonChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    isSending: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(MaterialTheme.colors.background)
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(top = 12.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 底部弹窗拖拽把手
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(5.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colors.onSurface.copy(alpha = 0.22f)),
        )
        Spacer(Modifier.height(20.dp))
        ConsentIconBadge(feature = feature)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "请求查看${memberName}的${feature.title}",
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = feature.consentDetail,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConsentBullet("请求会发到${memberName}的手机上，对方点「同意」后才会开始")
            ConsentBullet("共享期间双方都有常驻提示，任何一方都能一键停止")
            ConsentBullet("这次请求、同意或拒绝，都会留下记录")
        }
        Spacer(Modifier.height(18.dp))

        OutlinedTextField(
            value = reason,
            onValueChange = onReasonChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isSending,
            label = { Text("请求理由（对方能看到）") },
            placeholder = { Text("例如：帮你看看手机为什么卡") },
            singleLine = false,
            minLines = 2,
            maxLines = 3,
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                focusedBorderColor = AppColors.accent,
                focusedLabelColor = interopAccentContent(),
                cursorColor = AppColors.accent,
                backgroundColor = MaterialTheme.colors.surface,
            ),
        )
        if (reason.isBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "写一句理由，对方才知道为什么要看",
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(20.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            InteropSecondaryButton(
                text = "取消",
                onClick = onCancel,
                enabled = !isSending,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            if (isSending) {
                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.accentDark.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "发送中…",
                            style = MaterialTheme.typography.button.copy(
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
            } else {
                InteropPrimaryButton(
                    text = "发送请求",
                    onClick = onSend,
                    enabled = reason.isNotBlank(),
                    modifier = Modifier.weight(1.4f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "发送后请等待对方确认，确认前不会看到任何内容",
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
            textAlign = TextAlign.Center,
        )
    }
}

/** 发起请求底部弹窗（Dialog 实现，贴底展示）。 */
@Composable
fun RequestConsentBottomSheet(
    feature: InteropFeature,
    memberName: String,
    reason: String,
    onReasonChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    isSending: Boolean = false,
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            RequestConsentSheetContent(
                feature = feature,
                memberName = memberName,
                reason = reason,
                onReasonChange = onReasonChange,
                onSend = onSend,
                onCancel = onCancel,
                isSending = isSending,
            )
        }
    }
}

/**
 * 收到请求的确认弹窗内容（被请求方一侧）。
 *
 * 同意 / 拒绝同等醒目；有效期在同意前选好；文案写清同意后对方能看到什么、
 * 自己如何随时停止。点弹窗外 / 返回键不应等于同意——调用方应把
 * onDismiss 映射为「稍后再说」或拒绝并记审计，绝不能默认同意。
 */
@Composable
fun IncomingConsentDialogContent(
    feature: InteropFeature,
    requesterName: String,
    reason: String,
    selectedDuration: ConsentDurationOption,
    onDurationChange: (ConsentDurationOption) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
    /** 请求剩余有效时间文案，如「请求将在 4 分 32 秒后过期」，可空。 */
    requestExpiresText: String? = null,
    durationOptions: List<ConsentDurationOption> = ConsentDurationOption.entries,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colors.background)
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ConsentIconBadge(feature = feature)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "${requesterName}请求查看你的${feature.title}",
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "同意后，${requesterName}可以看到你的${feature.title}（${feature.description}）。" +
                "共享期间你的手机上会有常驻提示，你随时可以一键停止。",
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))

        // 对方填写的理由，原样展示
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
                .padding(16.dp),
        ) {
            Text(
                text = "对方的理由",
                style = MaterialTheme.typography.caption.copy(
                    fontWeight = FontWeight.Bold,
                    color = interopAccentContent(),
                ),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = reason.ifBlank { "（对方没有填写理由）" },
                style = MaterialTheme.typography.body1.copy(lineHeight = 22.sp),
            )
        }
        Spacer(Modifier.height(18.dp))

        Text(
            text = "同意多久",
            style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            durationOptions.forEach { option ->
                val selected = option == selectedDuration
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            if (selected) {
                                AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.14f else 0.34f)
                            } else {
                                MaterialTheme.colors.surface
                            },
                        )
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) {
                                AppColors.accent
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.16f)
                            },
                            shape = RoundedCornerShape(percent = 50),
                        )
                        .clickable { onDurationChange(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) {
                                interopAccentContent()
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
                            },
                        ),
                    )
                }
            }
        }
        if (requestExpiresText != null) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = CoreAppIcons.AccessTime.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = requestExpiresText,
                    style = MaterialTheme.typography.caption.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(22.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            InteropSecondaryButton(
                text = "拒绝",
                onClick = onReject,
                danger = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            InteropPrimaryButton(
                text = "同意",
                onClick = onApprove,
                icon = CoreAppIcons.Check.asPainterResource(),
                modifier = Modifier.weight(1.4f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "拒绝不会影响你们的其他共享，对方会收到明确的拒绝通知",
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
            textAlign = TextAlign.Center,
        )
    }
}

/** 收到请求的确认弹窗（Dialog 居中展示）。 */
@Composable
fun IncomingConsentDialog(
    feature: InteropFeature,
    requesterName: String,
    reason: String,
    selectedDuration: ConsentDurationOption,
    onDurationChange: (ConsentDurationOption) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    requestExpiresText: String? = null,
) {
    Dialog(onDismissRequest = onReject) {
        IncomingConsentDialogContent(
            feature = feature,
            requesterName = requesterName,
            reason = reason,
            selectedDuration = selectedDuration,
            onDurationChange = onDurationChange,
            onApprove = onApprove,
            onReject = onReject,
            requestExpiresText = requestExpiresText,
        )
    }
}

/**
 * 结果告知弹窗：拒绝 / 过期 / 已停止必须明确展示，不静默消失。
 * 只接受终态（REJECTED / EXPIRED），其他状态不渲染。
 */
@Composable
fun ConsentOutcomeDialog(
    feature: InteropFeature,
    memberName: String,
    state: InteropConsentState,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null,
    detailText: String? = null,
) {
    if (state != InteropConsentState.REJECTED && state != InteropConsentState.EXPIRED) return
    val isRejected = state == InteropConsentState.REJECTED
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colors.background)
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(AppColors.redMain.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = if (isRejected) {
                        CoreAppIcons.Block.asPainterResource()
                    } else {
                        CoreAppIcons.AccessTime.asPainterResource()
                    },
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = AppColors.redMain,
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = if (isRejected) {
                    "${memberName}拒绝了${feature.title}请求"
                } else {
                    "${feature.title}授权已过期"
                },
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = detailText ?: if (isRejected) {
                    "对方没有同意，这次没有看到任何内容。可以换个时间再请求。"
                } else {
                    "授权时间已结束，查看已自动停止。需要的话可以重新发起请求。"
                },
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                InteropSecondaryButton(
                    text = "知道了",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                if (onRetry != null) {
                    Spacer(Modifier.width(12.dp))
                    InteropPrimaryButton(
                        text = "重新请求",
                        onClick = onRetry,
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }
        }
    }
}

@Preview(name = "发起请求 · 浅色", showBackground = true)
@Composable
private fun RequestConsentPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            RequestConsentSheetContent(
                feature = InteropFeature.SCREEN_LIVE,
                memberName = "妈妈",
                reason = "帮你看看手机为什么卡",
                onReasonChange = {},
                onSend = {},
                onCancel = {},
            )
        }
    }
}

@Preview(
    name = "收到请求 · 深色",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun IncomingConsentPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Box(modifier = Modifier.padding(20.dp)) {
                IncomingConsentDialogContent(
                    feature = InteropFeature.CAMERA_FRONT,
                    requesterName = "小明",
                    reason = "看看你到家没有",
                    selectedDuration = ConsentDurationOption.THIS_SESSION,
                    onDurationChange = {},
                    onApprove = {},
                    onReject = {},
                    requestExpiresText = "请求将在 4 分 32 秒后过期",
                )
            }
        }
    }
}
