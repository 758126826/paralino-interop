package app.paralino.android.interop.ui.call

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.paralino.android.interop.call.CallPolicy
import app.paralino.android.interop.call.isCall
import app.paralino.android.interop.crash.CrashLog
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.delay

/**
 * 好友语音/视频通话全屏界面（全局宿主挂载，任意界面覆盖）：
 * - 来电：对方名字 + 语音/视频 + 响铃倒计时，接听/拒绝；
 *   接听才开本机麦克风/摄像头，拒绝/超时不接通；
 * - 拨打中：等待对方接听，可取消（挂断）；
 * - 通话中：计时、静音、关/开摄像头、切换摄像头、挂断；
 *   视频通话对方画面全屏 + 本机小窗预览；
 * - 对方静音/关摄像头明示。通话不保存、无录制入口。
 *
 * 状态全部来自 [InteropSessionManager.state]，动作经管理器
 * 公开方法，不在本层持有会话状态。
 */
@Composable
fun CallOverlay() {
    val state by InteropSessionManager.state.collectAsState()
    val incoming = state.incoming?.takeIf { it.scope.isCall }
    val outgoing = state.outgoing.values.firstOrNull {
        it.scope.isCall &&
            (it.phase == OutgoingPhase.WAITING ||
                it.phase == OutgoingPhase.ACTIVE)
    }
    val sharing = state.sharing.firstOrNull { it.scope.isCall }
    when {
        incoming != null -> IncomingCallScreen(
            peerName = incoming.peerName,
            video = incoming.scope == ConsentScope.CALL_VIDEO,
            expiresAtMs = incoming.expiresAtMs,
            onAnswer = {
                InteropSessionManager.approveIncoming(
                    durationMs = CallPolicy.CALL_TICKET_MS,
                    saveAllowed = false,
                )
            },
            onReject = { InteropSessionManager.rejectIncoming() },
        )
        outgoing != null -> ActiveCallScreen(
            state = state,
            peerDeviceId = outgoing.peerDeviceId,
            peerName = outgoing.peerName,
            scope = outgoing.scope,
            statusText = when {
                outgoing.phase == OutgoingPhase.WAITING ->
                    outgoing.detail.ifBlank { L10n.t("正在呼叫对方…") }
                state.callConnectedAtMs > 0L -> L10n.t("通话中")
                else -> outgoing.detail.ifBlank { L10n.t("正在建立通话连接…") }
            },
            ringing = outgoing.phase == OutgoingPhase.WAITING,
        )
        sharing != null -> ActiveCallScreen(
            state = state,
            peerDeviceId = sharing.peerDeviceId,
            peerName = sharing.peerName,
            scope = sharing.scope,
            statusText = if (state.callConnectedAtMs > 0L) {
                L10n.t("通话中")
            } else {
                L10n.t("已接听，正在建立通话连接…")
            },
            ringing = false,
        )
    }
}

@Composable
private fun IncomingCallScreen(
    peerName: String,
    video: Boolean,
    expiresAtMs: Long,
    onAnswer: () -> Unit,
    onReject: () -> Unit,
) {
    var nowMs by remember(expiresAtMs) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(expiresAtMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(500)
        }
    }
    val remainSeconds = ((expiresAtMs - nowMs) / 1000).coerceAtLeast(0)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF2B1A22)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(48.dp))
            CallAvatar(peerName)
            Spacer(Modifier.height(20.dp))
            Text(
                text = peerName,
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (video) {
                    L10n.t("邀请你视频通话（接听后双方麦克风和摄像头打开）")
                } else {
                    L10n.t("邀请你语音通话（接听后双方麦克风打开）")
                },
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = L10n.tp(L10n.t("不接听将在 "), (remainSeconds), L10n.t(" 秒后按未接听结束 · ")) +
                    L10n.t("通话不保存"),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Button(
                        onClick = onReject,
                        modifier = Modifier.size(72.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = Color(0xFFD93A3A),
                            contentColor = Color.White,
                        ),
                    ) { Text(L10n.t("拒绝"), fontSize = 15.sp) }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        L10n.t("拒绝"),
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Button(
                        onClick = onAnswer,
                        modifier = Modifier.size(72.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = Color(0xFF2FA84F),
                            contentColor = Color.White,
                        ),
                    ) { Text(L10n.t("接听"), fontSize = 15.sp) }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        L10n.t("接听"),
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveCallScreen(
    state: InteropUiState,
    peerDeviceId: String,
    peerName: String,
    scope: ConsentScope,
    statusText: String,
    ringing: Boolean,
) {
    val video = scope == ConsentScope.CALL_VIDEO
    var nowMs by remember {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(state.callConnectedAtMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(500)
        }
    }
    val durationText = if (state.callConnectedAtMs > 0L) {
        CallPolicy.formatCallDuration(
            (nowMs - state.callConnectedAtMs) / 1000,
        )
    } else {
        ""
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF2B1A22)),
    ) {
        if (video && !ringing) {
            CallVideoView(
                peerDeviceId = peerDeviceId,
                scope = scope,
                local = false,
                modifier = Modifier.fillMaxSize(),
            )
            if (state.callPeerCameraOff) {
                Text(
                    text = L10n.t("对方已关闭摄像头"),
                    color = Color.White,
                    fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            // 本机小窗预览（右上角）。
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 72.dp, end = 16.dp)
                    .size(width = 104.dp, height = 148.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black),
            ) {
                if (state.callCameraOff) {
                    Text(
                        text = L10n.t("摄像头已关"),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(8.dp),
                    )
                } else {
                    CallVideoView(
                        peerDeviceId = peerDeviceId,
                        scope = scope,
                        local = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!video || ringing) {
                Spacer(Modifier.height(64.dp))
                CallAvatar(peerName)
                Spacer(Modifier.height(20.dp))
            }
            Text(
                text = peerName,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = listOf(statusText, durationText)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
            if (state.callPeerMuted) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = L10n.t("对方已静音"),
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.weight(1f))
            if (!ringing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    CallControlButton(
                        label = if (state.callMuted) L10n.t("取消静音") else L10n.t("静音"),
                        active = state.callMuted,
                        onClick = {
                            InteropSessionManager.toggleCallMute()
                        },
                    )
                    if (video) {
                        CallControlButton(
                            label = if (state.callCameraOff) {
                                L10n.t("开摄像头")
                            } else {
                                L10n.t("关摄像头")
                            },
                            active = state.callCameraOff,
                            onClick = {
                                InteropSessionManager.toggleCallCamera()
                            },
                        )
                        CallControlButton(
                            label = L10n.t("切换摄像头"),
                            active = false,
                            onClick = {
                                InteropSessionManager.switchCallCamera()
                            },
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
            Button(
                onClick = { InteropSessionManager.hangUpCall() },
                modifier = Modifier.size(72.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFFD93A3A),
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    if (ringing) L10n.t("取消") else L10n.t("挂断"),
                    fontSize = 15.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (ringing) L10n.t("取消呼叫") else L10n.t("挂断"),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun CallAvatar(peerName: String) {
    Box(
        modifier = Modifier
            .size(96.dp)
            .clip(CircleShape)
            .background(AppColors.accentDark),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = peerName.trim().firstOrNull()?.toString() ?: L10n.t("友"),
            color = Color.White,
            fontSize = 40.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun CallControlButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            backgroundColor = if (active) {
                Color.White.copy(alpha = 0.9f)
            } else {
                Color.White.copy(alpha = 0.15f)
            },
            contentColor = if (active) {
                Color(0xFF2B1A22)
            } else {
                Color.White
            },
        ),
    ) {
        Text(label, fontSize = 14.sp)
    }
}

/**
 * 通话视频渲染（远端全屏/本机小窗共用）：EGL 上下文与
 * 解码器工厂共用、init 全兜底、退出先解绑再 release，
 * 与观看页 RemoteVideoView 同规矩。本机前置预览镜像。
 */
@Composable
private fun CallVideoView(
    peerDeviceId: String,
    scope: ConsentScope,
    local: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val renderer = remember(peerDeviceId, scope, local) {
        CrashLog.breadcrumb(
            if (local) L10n.t("通话本地预览渲染器初始化") else L10n.t("通话远端渲染器初始化"),
        )
        runCatching {
            val eglContext = InteropSessionManager.remoteVideoEglContext()
            org.webrtc.SurfaceViewRenderer(context).also { view ->
                view.init(eglContext, null)
                view.setEnableHardwareScaler(true)
                if (local) view.setMirror(true)
            }
        }.onFailure { error ->
            CrashLog.note(
                L10n.tp(L10n.t("通话渲染器初始化失败："), (error.message ?: error.javaClass.simpleName)),
            )
        }.getOrNull()
    }
    if (renderer == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = L10n.t("画面显示初始化失败（设备可能不支持）"),
                color = Color.White,
                style = MaterialTheme.typography.body2,
                modifier = Modifier.padding(horizontal = 24.dp),
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    DisposableEffect(peerDeviceId, scope, local, renderer) {
        if (local) {
            InteropSessionManager.attachLocalVideoSink(
                peerDeviceId, scope, renderer,
            )
        } else {
            InteropSessionManager.attachRemoteVideoSink(
                peerDeviceId, scope, renderer,
            )
        }
        onDispose {
            if (local) {
                InteropSessionManager.detachLocalVideoSink(
                    peerDeviceId, scope, renderer,
                )
            } else {
                InteropSessionManager.detachRemoteVideoSink(
                    peerDeviceId, scope, renderer,
                )
            }
            runCatching { renderer.release() }
        }
    }
    AndroidView(factory = { renderer }, modifier = modifier)
}
