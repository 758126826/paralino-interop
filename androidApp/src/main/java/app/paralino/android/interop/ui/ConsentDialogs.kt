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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.android.interop.screen.ScreenshotEscrowCopy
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
 * - 保存铁律：保存到请求方手机保存库必须事先申请、对方单独同意。发起弹窗有
 *   「申请保存到我的手机」开关（默认关）；收到弹窗明示「对方可将本次内容保存到
 *   其手机中随时查看」，同意查看与同意保存是两个独立决定，保存开关默认关，
 *   对方可以只同意查看、拒绝保存（只看不存）；结果弹窗明示保存是否获准。
 *   禁止静默录制/保存，任何开关都不得预置为开。
 *
 * 全部无状态：理由文本、有效期选择、保存开关状态由调用方持有并传入。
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
 * 保存开关行：标题 + 明示说明 + 开关。发起侧（申请保存）与接收侧（同意保存）
 * 共用，保证两边文案口径一致。开关状态由调用方持有，默认必须为关。
 */
@Composable
private fun SaveConsentRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                    lineHeight = 20.sp,
                ),
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AppColors.accentDark,
                uncheckedThumbColor = MaterialTheme.colors.surface,
                uncheckedTrackColor = MaterialTheme.colors.onSurface.copy(alpha = 0.32f),
            ),
        )
    }
}

/**
 * 发起请求底部弹窗内容。调用方把它放进 Dialog / ModalBottomSheet 均可；
 * 需要现成底部弹窗时用 [RequestConsentBottomSheet]。
 *
 * 理由可选（第二十七阶段 B）：预填「查看一下」，可改可清空；
 * 清空发送时按「查看一下」发出。理由原样展示给对方。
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
    /**
     * 是否申请把本次内容保存到我的手机保存库（对应 ConsentRequest.saveRequested）。
     * 默认关；打开后对方弹窗会明示保存并单独决定是否同意保存。
     */
    saveRequested: Boolean = false,
    onSaveRequestedChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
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
        Spacer(Modifier.height(14.dp))

        SaveConsentRow(
            title = "申请保存到我的手机",
            description = if (saveRequested) {
                "已申请：${memberName}的确认弹窗会明示「对方可将本次内容保存到其手机中随时查看」，" +
                    "对方单独同意保存后你才能保存；对方也可以只同意查看、拒绝保存"
            } else {
                "默认不保存，只能查看。打开后会向${memberName}申请保存，对方单独同意后才能保存到你的手机随时查看"
            },
            checked = saveRequested,
            onCheckedChange = onSaveRequestedChange,
            enabled = !isSending,
        )
        Spacer(Modifier.height(18.dp))

        OutlinedTextField(
            value = reason,
            onValueChange = onReasonChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isSending,
            label = { Text("请求理由（可选，对方能看到）") },
            placeholder = { Text("查看一下") },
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
                text = "可不填，发送时按「查看一下」告诉对方",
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
                        .heightIn(min = 48.dp)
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
                    enabled = true,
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
    /** 是否申请保存到我的手机（默认关），见 [RequestConsentSheetContent]。 */
    saveRequested: Boolean = false,
    onSaveRequestedChange: (Boolean) -> Unit = {},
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
                saveRequested = saveRequested,
                onSaveRequestedChange = onSaveRequestedChange,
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
    /**
     * 对方是否申请保存（ConsentRequest.saveRequested）。为 true 时弹窗明示保存
     * 文案并显示独立保存开关；为 false 时明示本次只看不存、不显示开关，
     * 也绝不能签发可保存票据。
     */
    saveRequestedByRequester: Boolean = false,
    /**
     * 是否同意对方保存（将写入 ConsentGrant.saveAllowed）。与「同意查看」是
     * 两个独立决定，默认关：点「同意」只代表同意查看，保存开关不开就是
     * 只看不存。调用方持有状态，且不得预置为开。
     */
    saveAllowed: Boolean = false,
    onSaveAllowedChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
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
        Spacer(Modifier.height(14.dp))

        // 保存单独决定：同意查看 ≠ 同意保存。保存开关默认关，只同意查看完全可以。
        if (saveRequestedByRequester) {
            SaveConsentRow(
                title = "同意对方保存到其手机",
                description = "对方申请保存：同意后，对方可将本次内容保存到其手机中随时查看。" +
                    "这个开关默认关——你可以只同意查看、拒绝保存，那样对方只能看、不能保存。" +
                    "保存、查看保存内容、删除、导出都会留下双方可见的记录。" +
                    // 第十一阶段：截屏保存追加完整图加密托管说明（被截方知情）。
                    if (feature == InteropFeature.SCREEN_CAPTURE) {
                        ScreenshotEscrowCopy.CONSENT_SAVE_SCREENSHOT
                    } else {
                        ""
                    },
                checked = saveAllowed,
                onCheckedChange = onSaveAllowedChange,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colors.surface)
                    .padding(16.dp),
            ) {
                Text(
                    text = "本次只看不存",
                    style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "对方没有申请保存。即使你同意查看，对方也不能把本次内容保存到其手机中随时查看",
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                        lineHeight = 20.sp,
                    ),
                )
            }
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
                        .heightIn(min = 48.dp)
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
                // 按钮文案与保存开关状态一致，避免误以为点同意就连保存一起同意。
                text = if (saveRequestedByRequester && saveAllowed) "同意查看并保存" else "同意查看",
                onClick = onApprove,
                icon = CoreAppIcons.Check.asPainterResource(),
                modifier = Modifier.weight(1.4f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (saveRequestedByRequester && !saveAllowed) {
                "保存开关没开：点「同意查看」只是同意查看，对方不能保存。拒绝不会影响你们的其他共享"
            } else {
                "拒绝不会影响你们的其他共享，对方会收到明确的拒绝通知"
            },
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
    /** 对方是否申请保存；true 才显示独立保存开关，见 [IncomingConsentDialogContent]。 */
    saveRequestedByRequester: Boolean = false,
    /** 是否同意保存（默认关，与同意查看分开），见 [IncomingConsentDialogContent]。 */
    saveAllowed: Boolean = false,
    onSaveAllowedChange: (Boolean) -> Unit = {},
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
            saveRequestedByRequester = saveRequestedByRequester,
            saveAllowed = saveAllowed,
            onSaveAllowedChange = onSaveAllowedChange,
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
    /**
     * 本次保存是否获准（ConsentGrant.saveAllowed），可空：传非空时在结果里
     * 明示。过期场景应传入（说明过期前保存是否获准、过期后不能再保存）；
     * 拒绝场景保存无从谈起，传 null 不展示。
     */
    saveAllowed: Boolean? = null,
) {
    if (state != InteropConsentState.REJECTED && state != InteropConsentState.EXPIRED) return
    val isRejected = state == InteropConsentState.REJECTED
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colors.background)
                .verticalScroll(rememberScrollState())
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
            if (saveAllowed != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (saveAllowed) {
                        "保存已获准：本次内容可保存到你的手机中随时查看（授权过期后不能再保存新内容）"
                    } else {
                        "保存未获准：对方只同意查看，本次只能看、不能保存到你的手机"
                    },
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = if (saveAllowed) {
                            interopAccentContent()
                        } else {
                            MaterialTheme.colors.onSurface.copy(alpha = 0.78f)
                        },
                        lineHeight = 20.sp,
                    ),
                    textAlign = TextAlign.Center,
                )
            }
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

/**
 * 同意结果弹窗（请求方一侧）：对方同意查看后明示保存是否获准，
 * 避免请求方误以为同意查看就等于可以保存。saveAllowed 来自已验签的
 * ConsentGrant；为 false 时保存入口必须保持禁用（只看不存）。
 */
@Composable
fun ConsentGrantedDialog(
    feature: InteropFeature,
    memberName: String,
    saveAllowed: Boolean,
    onDismiss: () -> Unit,
    onStartViewing: (() -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(AppColors.accentDark.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.Check.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = interopAccentContent(),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = "${memberName}已同意查看${feature.title}",
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (saveAllowed) {
                    "对方也同意保存：本次内容可保存到你的手机中随时查看，保存会留下双方可见的记录"
                } else {
                    "对方只同意查看、没有同意保存：本次只能看，不能保存到你的手机"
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
                if (onStartViewing != null) {
                    Spacer(Modifier.width(12.dp))
                    InteropPrimaryButton(
                        text = "开始查看",
                        onClick = onStartViewing,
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
                saveRequested = true,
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
                    saveRequestedByRequester = true,
                    // saveAllowed 默认关：预览展示「只同意查看、拒绝保存」态
                )
            }
        }
    }
}
