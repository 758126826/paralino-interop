package app.paralino.android.interop.ui.extras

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
            text = ui?.detail ?: "等待对方同意…",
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
            else -> Text("该功能不在本页", style = MaterialTheme.typography.body2)
        }

        Spacer(Modifier.height(24.dp))
        Row {
            TextButton(onClick = {
                if (scope != null) {
                    InteropSessionManager.stopSession(memberDeviceId, scope)
                }
                onBack()
            }) { Text("停止") }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack) { Text("返回") }
        }
    }
}

@Composable
private fun DeviceStatusSection(memberDeviceId: String, ui: OutgoingSessionUi?) {
    val status = ui?.deviceStatus
    if (status == null) {
        Text("对方已同意，正在回传电量/充电/网络状态…", style = MaterialTheme.typography.body2)
    } else {
        Text(status.summaryText(), style = MaterialTheme.typography.body1)
        Spacer(Modifier.height(8.dp))
        Text(
            "每 15 秒自动更新；对方停止共享后不再更新。",
            style = MaterialTheme.typography.body2,
        )
    }
    Spacer(Modifier.height(12.dp))
    TextButton(onClick = {
        InteropSessionManager.requestDeviceStatusRefresh(memberDeviceId)
    }) { Text("立即刷新") }
}

@Composable
private fun ClipboardSection(memberDeviceId: String, ui: OutgoingSessionUi?) {
    var reveal by remember { mutableStateOf(false) }
    var confirmSensitive by remember { mutableStateOf<ClipboardPayload?>(null) }
    val received = ui?.clipboard
    Text("对方的剪贴板", style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold))
    Spacer(Modifier.height(8.dp))
    when {
        received == null ->
            Text("等待对方同步剪贴板…", style = MaterialTheme.typography.body2)
        received.text.isEmpty() ->
            Text("对方剪贴板是空的。", style = MaterialTheme.typography.body2)
        else -> {
            if (received.sensitive && !reveal) {
                Text(
                    "含敏感内容（疑似验证码/卡号），已打码：\n" +
                        ClipboardGuard.maskForPreview(received.text),
                    style = MaterialTheme.typography.body2,
                )
                TextButton(onClick = { reveal = true }) { Text("查看原文") }
            } else {
                Text(received.text, style = MaterialTheme.typography.body2)
            }
            if (received.truncated) {
                Text("（内容过长，已截断）", style = MaterialTheme.typography.body2)
            }
            TextButton(onClick = {
                InteropSessionManager.copyTextToLocalClipboard(received.text)
            }) { Text("复制到本机剪贴板") }
        }
    }
    Spacer(Modifier.height(16.dp))
    Text("我的剪贴板", style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold))
    Text(
        "点下面按钮才读取本机剪贴板发送；含敏感内容会先打码预览、确认后才发。",
        style = MaterialTheme.typography.body2,
    )
    TextButton(onClick = {
        val preview = InteropSessionManager.localClipboardPreview()
        when {
            preview == null -> Unit
            preview.sensitive -> confirmSensitive = preview
            else -> InteropSessionManager.sendClipboardToPeer(
                memberDeviceId, confirmedSensitive = false,
            )
        }
    }) { Text("发送我的剪贴板") }

    confirmSensitive?.let { payload ->
        AlertDialog(
            onDismissRequest = { confirmSensitive = null },
            title = { Text("含敏感内容，确认发送？") },
            text = {
                Text(
                    "你的剪贴板疑似含验证码/卡号/身份证等敏感内容，打码预览：\n\n" +
                        ClipboardGuard.maskForPreview(payload.text) +
                        "\n\n发送后对方可查看原文。确认要发送吗？",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSensitive = null
                    InteropSessionManager.sendClipboardToPeer(
                        memberDeviceId, confirmedSensitive = true,
                    )
                }) { Text("确认发送") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSensitive = null }) { Text("取消") }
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
        "选择不超过 ${ExtrasLimits.humanBytes(ExtrasLimits.FILE_MAX_BYTES)} 的文件发给对方，" +
            "对方同意接收后保存在其应用内。",
        style = MaterialTheme.typography.body2,
    )
    Spacer(Modifier.height(12.dp))
    TextButton(onClick = { picker.launch(arrayOf("*/*")) }) {
        Text("选择文件发送")
    }
    ui?.receivedFileName?.let { name ->
        Spacer(Modifier.height(12.dp))
        Text("已收到文件：$name（保存在应用内）", style = MaterialTheme.typography.body2)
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
                .onFailure { errorText = it.message ?: "录音启动失败" }
        } else {
            errorText = "没有录音权限，请在系统设置里允许后重试"
        }
    }

    Text(
        "录最长 ${ExtrasLimits.VOICE_MAX_SECONDS} 秒语音发给对方；录制需要系统录音权限。",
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
                    .onFailure { errorText = it.message ?: "录音启动失败" }
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) { Text("开始录音") }
    } else {
        Text("正在录音 $elapsed 秒…", style = MaterialTheme.typography.body1)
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
            }) { Text("停止并发送") }
            TextButton(onClick = {
                recorder.cancel()
                recording = false
            }) { Text("取消") }
        }
    }
    errorText?.let {
        Spacer(Modifier.height(8.dp))
        Text(it, style = MaterialTheme.typography.body2)
    }
    ui?.receivedVoicePath?.let { path ->
        Spacer(Modifier.height(16.dp))
        Text(
            "已收到语音 ${ui.receivedVoiceSeconds} 秒",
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
                }.onFailure { errorText = "播放失败" }
            }
        }) { Text(if (playing) "停止播放" else "播放") }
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
            "刚收到的",
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        items.forEach { item ->
            Spacer(Modifier.height(8.dp))
            Text(item.title, style = MaterialTheme.typography.body1)
            when (item.scope) {
                ConsentScope.CLIPBOARD_SHARE -> {
                    if (item.sensitive && item.id !in revealedIds) {
                        Text(
                            "含敏感内容，已打码：\n" +
                                ClipboardGuard.maskForPreview(item.body),
                            style = MaterialTheme.typography.body2,
                        )
                        TextButton(onClick = { revealedIds = revealedIds + item.id }) {
                            Text("查看原文")
                        }
                    } else {
                        Text(item.body, style = MaterialTheme.typography.body2)
                    }
                    TextButton(onClick = {
                        InteropSessionManager.copyTextToLocalClipboard(item.body)
                    }) { Text("复制到本机剪贴板") }
                }
                ConsentScope.VOICE_MESSAGE -> {
                    Text(item.body, style = MaterialTheme.typography.body2)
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
                    }) { Text(if (playingId == item.id) "停止播放" else "播放") }
                }
                else -> Text(
                    item.body + (item.filePath?.let { "\n保存在应用内" } ?: ""),
                    style = MaterialTheme.typography.body2,
                )
            }
            TextButton(onClick = {
                InteropSessionManager.dismissInboxItem(item.id)
            }) { Text("关闭这条") }
        }
    }
}
