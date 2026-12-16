package app.paralino.android.interop.ui.extras

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.paralino.android.interop.extras.ClipboardGuard
import app.paralino.android.interop.extras.ClipboardPayload
import app.paralino.android.interop.extras.ExtrasLimits
import app.paralino.android.interop.extras.VoicePlayer
import app.paralino.android.interop.extras.VoiceRecorder
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.ExtrasInboxItem
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.OutgoingSessionUi
import app.paralino.android.interop.ui.CopyableText
import app.paralino.android.interop.ui.InteropFeature
import java.io.File
import kotlinx.coroutines.delay

/**
 * 阶段 F 新功能查看/发送页（嵌入原互通面板，白玉嫩粉沿用原主题）：
 * 设备状态 / 剪贴板同步 / 文件发送 / 语音消息。
 * 全部先经对方同意（面板发起→对方弹窗），本页只在会话 ACTIVE 后可达；
 * 停止按钮与原功能一致（任一方一键停止，双方审计）。
 */
@Composable
fun ExtrasViewerContent(
    feature: InteropFeature,
    memberDeviceId: String,
    memberName: String,
    ui: OutgoingSessionUi?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = ConsentScope.fromWireName(feature.scopeWireName)
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        Text(
            text = "${memberName} · ${feature.title}",
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = ui?.detail ?: L10n.t("对方暂未同意，请等待…"),
            style = MaterialTheme.typography.body2,
        )
        Spacer(Modifier.height(16.dp))

        when (feature) {
            InteropFeature.DEVICE_STATUS -> DeviceStatusSection(
                memberDeviceId = memberDeviceId,
                ui = ui,
            )
            InteropFeature.CLIPBOARD -> ClipboardSection(
                memberDeviceId = memberDeviceId,
                ui = ui,
            )
            InteropFeature.FILE_SEND -> FileSendSection(
                memberDeviceId = memberDeviceId,
                ui = ui,
            )
            InteropFeature.VOICE_MESSAGE -> VoiceSection(
                memberDeviceId = memberDeviceId,
                ui = ui,
            )
            else -> Text(L10n.t("该功能不在本页"), style = MaterialTheme.typography.body2)
        }

        Spacer(Modifier.height(24.dp))
        Row {
            TextButton(onClick = {
                if (scope != null) {
                    InteropSessionManager.stopSession(memberDeviceId, scope)
                }
                onBack()
            }) { Text(L10n.t("停止")) }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack) { Text(L10n.t("返回")) }
        }
    }
}

/**
 * 对方手机详细信息（任务4）：型号/系统/电量/Wi-Fi/网络/存储/
 * 内存分组展示。仍在 device.status 同意门禁内（对方弹窗同意
 * 或常设授权），本页只在会话 ACTIVE 后可达；对方逐项关闭/
 * 停止后不再更新。旧版对端只回传电量/网络时明示，不冒充全量。
 */
@Composable
private fun DeviceStatusSection(memberDeviceId: String, ui: OutgoingSessionUi?) {
    val status = ui?.deviceStatus
    if (status == null) {
        Text(
            L10n.t("对方已同意，正在回传手机详细信息（型号/电量/Wi-Fi/存储等）…"),
            style = MaterialTheme.typography.body2,
        )
    } else {
        Text(status.summaryText(), style = MaterialTheme.typography.body1)
        if (!status.hasDetail) {
            Spacer(Modifier.height(8.dp))
            Text(
                L10n.t("对方是旧版本，只回传了电量和网络；对方更新到新版本后") +
                    L10n.t("这里会显示型号、系统版本、Wi-Fi、存储等详细信息。"),
                style = MaterialTheme.typography.body2,
            )
        } else {
            status.detailSections().forEach { (sectionTitle, rows) ->
                Spacer(Modifier.height(16.dp))
                Text(
                    sectionTitle,
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                rows.forEach { (label, value) ->
                    Spacer(Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            label,
                            style = MaterialTheme.typography.body2,
                            modifier = Modifier.weight(0.38f),
                        )
                        Text(
                            value,
                            style = MaterialTheme.typography.body2,
                            modifier = Modifier.weight(0.62f),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val updatedText = if (status.capturedAtMs > 0L) {
            L10n.t("更新于 ") + java.text.SimpleDateFormat(
                "HH:mm:ss",
                java.util.Locale.CHINA,
            ).format(java.util.Date(status.capturedAtMs)) + "；"
        } else {
            ""
        }
        Text(
            updatedText + L10n.t("每 15 秒自动更新；对方停止共享后不再更新。"),
            style = MaterialTheme.typography.body2,
        )
    }
    Spacer(Modifier.height(12.dp))
    TextButton(onClick = {
        InteropSessionManager.requestDeviceStatusRefresh(memberDeviceId)
    }) { Text(L10n.t("立即刷新")) }
}

@Composable
private fun ClipboardSection(memberDeviceId: String, ui: OutgoingSessionUi?) {
    val received = ui?.clipboard
    // 每帧新内容重置「查看原文」：上一帧展开过，下一帧敏感内容
    // 不能跟着直接明文显示。
    var reveal by remember(received?.sentAtMs, received?.text) {
        mutableStateOf(false)
    }
    var confirmSensitive by remember { mutableStateOf<ClipboardPayload?>(null) }
    var myClipboardHint by remember { mutableStateOf<String?>(null) }
    Text(L10n.t("对方的剪贴板"), style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold))
    Spacer(Modifier.height(8.dp))
    when {
        received == null ->
            Text(L10n.t("等待对方同步剪贴板…"), style = MaterialTheme.typography.body2)
        received.state == ClipboardPayload.STATE_EMPTY ||
            (received.text.isEmpty() &&
                received.state != ClipboardPayload.STATE_UNREADABLE &&
                received.state != ClipboardPayload.STATE_NON_TEXT &&
                received.state != ClipboardPayload.STATE_SENSITIVE_BLOCKED) ->
            Text(L10n.t("对方剪贴板是空的（没有文字）。"), style = MaterialTheme.typography.body2)
        received.state == ClipboardPayload.STATE_UNREADABLE ->
            Text(
                L10n.t("对方手机系统不让后台读取剪贴板（安卓 10+ 限制）。") +
                    L10n.t("请对方把 My Love 打开到前台——切回前台会自动同步；") +
                    L10n.t("或对方打开后点下面「立即刷新」。"),
                style = MaterialTheme.typography.body2,
            )
        received.state == ClipboardPayload.STATE_NON_TEXT ->
            Text(
                L10n.t("对方剪贴板里不是文字（图片/文件等），没有可同步的文字。"),
                style = MaterialTheme.typography.body2,
            )
        received.state == ClipboardPayload.STATE_SENSITIVE_BLOCKED ->
            Text(
                L10n.t("对方剪贴板含敏感内容（疑似验证码/卡号），未自动发送。") +
                    L10n.t("请对方在自己手机的剪贴板页确认后再发。"),
                style = MaterialTheme.typography.body2,
            )
        else -> {
            // 接收端复检：发送端标记漏检时仍默认打码。
            val sensitive = received.sensitive ||
                ClipboardGuard.looksSensitive(received.text)
            if (sensitive && !reveal) {
                Text(
                    L10n.t("含敏感内容（疑似验证码/卡号），已打码：\n") +
                        ClipboardGuard.maskForPreview(received.text),
                    style = MaterialTheme.typography.body2,
                )
                TextButton(onClick = { reveal = true }) { Text(L10n.t("查看原文")) }
            } else {
                // 已揭示原文长按复制整段（与下方按钮同值）；
                // 打码预览不挂复制，防误拷打码文本/绕过确认。
                CopyableText(
                    text = received.text,
                    copyLabel = L10n.t("剪贴板内容"),
                    style = MaterialTheme.typography.body2,
                )
            }
            if (received.truncated) {
                Text(L10n.t("（内容过长，已截断）"), style = MaterialTheme.typography.body2)
            }
            TextButton(onClick = {
                InteropSessionManager.copyTextToLocalClipboard(received.text)
            }) { Text(L10n.t("复制到本机剪贴板")) }
        }
    }
    if (received != null && received.sentAtMs > 0L) {
        Text(
            L10n.t("同步于 ") + java.text.SimpleDateFormat(
                "HH:mm:ss",
                java.util.Locale.CHINA,
            ).format(java.util.Date(received.sentAtMs)) +
                L10n.t("；对方复制新内容（My Love 在前台时）或切回 My Love 前台会自动更新。"),
            style = MaterialTheme.typography.body2,
        )
    }
    TextButton(onClick = {
        InteropSessionManager.requestClipboardRefresh(memberDeviceId)
    }) { Text(L10n.t("立即刷新对方剪贴板")) }
    Spacer(Modifier.height(16.dp))
    Text(L10n.t("我的剪贴板"), style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold))
    Text(
        L10n.t("点下面按钮才读取本机剪贴板发送；含敏感内容会先打码预览、确认后才发。"),
        style = MaterialTheme.typography.body2,
    )
    myClipboardHint?.let { hint ->
        Spacer(Modifier.height(4.dp))
        Text(hint, style = MaterialTheme.typography.body2)
    }
    TextButton(onClick = {
        val preview = InteropSessionManager.localClipboardPreview()
        when {
            preview.state == ClipboardPayload.STATE_EMPTY ->
                myClipboardHint = L10n.t("本机剪贴板是空的（没有文字），先复制一段文字再发送。")
            preview.state == ClipboardPayload.STATE_NON_TEXT ->
                myClipboardHint = L10n.t("本机剪贴板里不是文字（图片/文件等），没有可发送的文字。")
            preview.state == ClipboardPayload.STATE_UNREADABLE ->
                myClipboardHint = L10n.t("系统不让后台读取剪贴板，请把 My Love 打开到前台再点发送。")
            preview.sensitive -> {
                myClipboardHint = null
                confirmSensitive = preview
            }
            else -> {
                myClipboardHint = null
                InteropSessionManager.sendClipboardToPeer(
                    memberDeviceId, confirmedSensitive = false,
                )
            }
        }
    }) { Text(L10n.t("发送我的剪贴板")) }

    confirmSensitive?.let { payload ->
        AlertDialog(
            onDismissRequest = { confirmSensitive = null },
            title = { Text(L10n.t("含敏感内容，确认发送？")) },
            text = {
                Text(
                    L10n.t("你的剪贴板疑似含验证码/卡号/身份证等敏感内容，打码预览：\n\n") +
                        ClipboardGuard.maskForPreview(payload.text) +
                        L10n.t("\n\n发送后对方可查看原文。确认要发送吗？"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSensitive = null
                    // 只发刚预览确认的这一份，不重新读剪贴板。
                    InteropSessionManager.sendClipboardToPeer(
                        memberDeviceId,
                        confirmedSensitive = true,
                        confirmedPayload = payload,
                    )
                }) { Text(L10n.t("确认发送")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSensitive = null }) { Text(L10n.t("取消")) }
            },
        )
    }
}

@Composable
private fun FileSendSection(memberDeviceId: String, ui: OutgoingSessionUi?) {
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            InteropSessionManager.sendFileToPeer(memberDeviceId, uri)
        }
    }
    Text(
        L10n.tp(L10n.t("选择不超过 "), (ExtrasLimits.humanBytes(ExtrasLimits.FILE_MAX_BYTES)), L10n.t(" 的文件发给对方，")) +
            L10n.t("对方同意接收后保存在其应用内。"),
        style = MaterialTheme.typography.body2,
    )
    Spacer(Modifier.height(12.dp))
    TextButton(onClick = { picker.launch(arrayOf("*/*")) }) {
        Text(L10n.t("选择文件发送"))
    }
    ui?.receivedFileName?.let { name ->
        Spacer(Modifier.height(12.dp))
        Text(L10n.tp(L10n.t("已收到文件："), (name), L10n.t("（保存在应用内）")), style = MaterialTheme.typography.body2)
    }
}

@Composable
private fun VoiceSection(memberDeviceId: String, ui: OutgoingSessionUi?) {
    val context = LocalContext.current
    val recorder = remember { VoiceRecorder(context.applicationContext) }
    val player = remember { VoicePlayer() }
    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableStateOf(0) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            recorder.cancel()
            player.stop()
        }
    }
    LaunchedEffect(recording) {
        if (recording) {
            elapsed = 0
            while (recording && elapsed < ExtrasLimits.VOICE_MAX_SECONDS) {
                delay(1000)
                elapsed += 1
            }
            if (recording && elapsed >= ExtrasLimits.VOICE_MAX_SECONDS) {
                // 到上限自动停止并发送。
                runCatching { recorder.stop() }
                    .onSuccess { (file, seconds) ->
                        InteropSessionManager.sendVoiceToPeer(
                            memberDeviceId, file, seconds,
                        )
                    }
                    .onFailure { errorText = it.message }
                recording = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            runCatching { recorder.start() }
                .onSuccess { recording = true; errorText = null }
                .onFailure { errorText = it.message ?: L10n.t("录音启动失败") }
        } else {
            errorText = L10n.t("没有录音权限，请在系统设置里允许后重试")
        }
    }

    Text(
        L10n.tp(L10n.t("录最长 "), (ExtrasLimits.VOICE_MAX_SECONDS), L10n.t(" 秒语音发给对方；录制需要系统录音权限。")),
        style = MaterialTheme.typography.body2,
    )
    Spacer(Modifier.height(12.dp))
    if (!recording) {
        TextButton(onClick = {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                runCatching { recorder.start() }
                    .onSuccess { recording = true; errorText = null }
                    .onFailure { errorText = it.message ?: L10n.t("录音启动失败") }
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) { Text(L10n.t("开始录音")) }
    } else {
        Text(L10n.tp(L10n.t("正在录音 "), (elapsed), L10n.t(" 秒…")), style = MaterialTheme.typography.body1)
        Row {
            TextButton(onClick = {
                runCatching { recorder.stop() }
                    .onSuccess { (file, seconds) ->
                        InteropSessionManager.sendVoiceToPeer(
                            memberDeviceId, file, seconds,
                        )
                    }
                    .onFailure { errorText = it.message }
                recording = false
            }) { Text(L10n.t("停止并发送")) }
            TextButton(onClick = {
                recorder.cancel()
                recording = false
            }) { Text(L10n.t("取消")) }
        }
    }
    errorText?.let {
        Spacer(Modifier.height(8.dp))
        Text(it, style = MaterialTheme.typography.body2)
    }
    ui?.receivedVoicePath?.let { path ->
        Spacer(Modifier.height(16.dp))
        Text(
            L10n.tp(L10n.t("已收到语音 "), (ui.receivedVoiceSeconds), L10n.t(" 秒")),
            style = MaterialTheme.typography.body2,
        )
        TextButton(onClick = {
            if (playing) {
                player.stop()
                playing = false
            } else {
                runCatching {
                    player.play(File(path)) { playing = false }
                    playing = true
                }.onFailure { errorText = L10n.t("播放失败") }
            }
        }) { Text(if (playing) L10n.t("停止播放") else L10n.t("播放")) }
    }
}

/**
 * 收件箱：同意接收方收到的剪贴板/文件/语音，嵌在互通面板顶部。
 * 剪贴板敏感默认打码；文件显示保存位置；语音可播放；可逐条关闭。
 */
@Composable
fun ExtrasInboxSection(
    items: List<ExtrasInboxItem>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val player = remember { VoicePlayer() }
    var playingId by remember { mutableStateOf<String?>(null) }
    var revealedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    DisposableEffect(Unit) { onDispose { player.stop() } }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Text(
            L10n.t("刚收到的"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        items.forEach { item ->
            Spacer(Modifier.height(8.dp))
            Text(item.title, style = MaterialTheme.typography.body1)
            when (item.scope) {
                ConsentScope.CLIPBOARD_SHARE -> {
                    when (item.clipboardState) {
                        ClipboardPayload.STATE_EMPTY ->
                            Text(
                                L10n.t("对方剪贴板是空的（没有文字）。"),
                                style = MaterialTheme.typography.body2,
                            )
                        ClipboardPayload.STATE_UNREADABLE ->
                            Text(
                                L10n.t("对方手机系统不让后台读取剪贴板（安卓 10+ 限制），") +
                                    L10n.t("请对方把 My Love 打开到前台后重新同步。"),
                                style = MaterialTheme.typography.body2,
                            )
                        ClipboardPayload.STATE_NON_TEXT ->
                            Text(
                                L10n.t("对方剪贴板里不是文字（图片/文件等）。"),
                                style = MaterialTheme.typography.body2,
                            )
                        ClipboardPayload.STATE_SENSITIVE_BLOCKED ->
                            Text(
                                L10n.t("对方剪贴板含敏感内容（疑似验证码/卡号），") +
                                    L10n.t("未自动发送，请对方确认后再发。"),
                                style = MaterialTheme.typography.body2,
                            )
                        else -> {
                            // 接收端复检：发送端标记漏检时仍默认打码。
                            val sensitive = item.sensitive ||
                                ClipboardGuard.looksSensitive(item.body)
                            if (sensitive && item.id !in revealedIds) {
                                Text(
                                    L10n.t("含敏感内容，已打码：\n") +
                                        ClipboardGuard.maskForPreview(item.body),
                                    style = MaterialTheme.typography.body2,
                                )
                                TextButton(
                                    onClick = { revealedIds = revealedIds + item.id },
                                ) {
                                    Text(L10n.t("查看原文"))
                                }
                            } else {
                                CopyableText(
                                    text = item.body,
                                    copyLabel = L10n.t("剪贴板内容"),
                                    style = MaterialTheme.typography.body2,
                                )
                            }
                            if (item.body.isNotEmpty()) {
                                TextButton(onClick = {
                                    InteropSessionManager
                                        .copyTextToLocalClipboard(item.body)
                                }) { Text(L10n.t("复制到本机剪贴板")) }
                            }
                        }
                    }
                }
                ConsentScope.VOICE_MESSAGE -> {
                    CopyableText(
                        text = item.body,
                        style = MaterialTheme.typography.body2,
                    )
                    TextButton(onClick = {
                        val path = item.filePath ?: return@TextButton
                        if (playingId == item.id) {
                            player.stop()
                            playingId = null
                        } else {
                            runCatching {
                                player.play(File(path)) { playingId = null }
                                playingId = item.id
                            }
                        }
                    }) { Text(if (playingId == item.id) L10n.t("停止播放") else L10n.t("播放")) }
                }
                else -> Text(
                    item.body + (item.filePath?.let { L10n.t("\n保存在应用内") } ?: ""),
                    style = MaterialTheme.typography.body2,
                )
            }
            TextButton(onClick = {
                InteropSessionManager.dismissInboxItem(item.id)
            }) { Text(L10n.t("关闭这条")) }
        }
    }
}
