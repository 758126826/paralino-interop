package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.paralino.android.interop.social.LiveRoom
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialResult
import app.paralino.android.interop.webrtc.TurnConfigClient
import app.paralino.android.interop.webrtc.WebRtcPeerConnectionFactory
import app.paralino.core.ui.theme.AppColors
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.webrtc.AudioTrack
import org.webrtc.Camera2Capturer
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * 直播（大修复A-5）：WebRTC 一对多最小闭环。
 *
 * 主播：开播建房 → 前置摄像头+麦克风采集 → 每位观众一条
 * PeerConnection（mesh 直连，上限 8 人，超了明示满员）；
 * 观众：进房 → 收到主播 offer → answer → 看画面听声音；
 * 双方经 relay 信令接口轮询交换 SDP/ICE（合同见
 * SocialClient 直播段注释），弹幕聊天走同一信令通道。
 * 服务器未实现直播信令时接口 404，界面明示未开通，
 * 不做假按钮、不假装已开播。
 */

private const val LIVE_MAX_VIEWERS = 8

@Composable
fun LiveHubScreen(
    client: SocialClient,
    myAccountId: String?,
    onClose: () -> Unit,
) {
    var rooms by remember { mutableStateOf<List<LiveRoom>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var showStartDialog by remember { mutableStateOf(false) }
    var liveTitle by remember { mutableStateOf("") }
    var hostingTitle by remember { mutableStateOf<String?>(null) }
    var watchingRoom by remember { mutableStateOf<LiveRoom?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = client.liveList()) {
                is SocialResult.Success -> {
                    rooms = result.data
                    error = null
                }
                is SocialResult.Failed -> error = result.message
            }
            loading = false
        }
    }
    LaunchedEffect(Unit) { refresh() }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result[Manifest.permission.CAMERA] == true &&
            result[Manifest.permission.RECORD_AUDIO] == true
        if (granted) {
            hostingTitle = liveTitle.ifBlank { L10n.t("我的直播") }
        } else {
            error = L10n.t("没给摄像头/麦克风权限，开不了播。可在系统设置里允许后重试")
        }
    }
    fun startHosting() {
        showStartDialog = false
        val cameraOk = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        val audioOk = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (cameraOk && audioOk) {
            hostingTitle = liveTitle.ifBlank { L10n.t("我的直播") }
        } else {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO,
                ),
            )
        }
    }

    val hostTitle = hostingTitle
    val watchRoom = watchingRoom
    when {
        hostTitle != null -> LiveRoomScreen(
            client = client,
            myAccountId = myAccountId,
            hostTitle = hostTitle,
            watchRoom = null,
            onClose = {
                hostingTitle = null
                refresh()
            },
        )
        watchRoom != null -> LiveRoomScreen(
            client = client,
            myAccountId = myAccountId,
            hostTitle = null,
            watchRoom = watchRoom,
            onClose = {
                watchingRoom = null
                refresh()
            },
        )
        else -> Column(
            modifier = Modifier.fillMaxSize()
                .background(MaterialTheme.colors.background),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClose) {
                    Text("‹", fontSize = 26.sp)
                }
                Text(
                    L10n.t("🔴 直播"),
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { refresh() }) {
                    Text(
                        L10n.t("刷新"),
                        color = socialAccentTextColor(),
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(AppColors.rose)
                        .clickable { showStartDialog = true }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        L10n.t("我要开播"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            error?.let {
                Box(
                    modifier = Modifier.padding(
                        horizontal = 16.dp, vertical = 4.dp,
                    ),
                ) {
                    SocialErrorBar(it) { refresh() }
                }
            }
            when {
                loading && rooms.isEmpty() ->
                    SocialLoading(L10n.t("直播列表加载中…"))
                rooms.isEmpty() -> SocialEmpty(
                    L10n.t("现在没人在直播。点右上角「我要开播」，家人就能进来。"),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(rooms, key = { it.roomId }) { room ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(socialInsetColor())
                                .border(
                                    1.dp, socialBorderColor(),
                                    RoundedCornerShape(14.dp),
                                )
                                .clickable { watchingRoom = room }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (room.coverUrl != null) {
                                SocialRemoteImage(
                                    client = client,
                                    imageUrl = room.coverUrl,
                                    thumbWidth = 216,
                                    thumbHeight = 288,
                                    modifier = Modifier
                                        .size(width = 54.dp, height = 72.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    room.title,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                Text(
                                    L10n.tp(
                                        room.hostName,
                                        L10n.t(" · "),
                                        room.viewerCount,
                                        L10n.t(" 人在看"),
                                    ),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.65f),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(AppColors.rose)
                                    .padding(
                                        horizontal = 14.dp, vertical = 6.dp,
                                    ),
                            ) {
                                Text(
                                    L10n.t("🔴 直播中"),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (showStartDialog) {
        AlertDialog(
            onDismissRequest = { showStartDialog = false },
            title = { Text(L10n.t("开播")) },
            text = {
                Column {
                    Text(
                        L10n.t("开播后家人能在直播列表里进来，画面声音实时传过去，最多同时 8 位观众。"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.65f),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = liveTitle,
                        onValueChange = { liveTitle = it.take(40) },
                        placeholder = { Text(L10n.t("直播标题，如：家里聚餐")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { startHosting() }) {
                    Text(
                        L10n.t("开始直播"),
                        color = AppColors.roseStrong,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showStartDialog = false }) {
                    Text(L10n.t("取消"), color = socialAccentTextColor())
                }
            },
        )
    }
}

private data class LiveChatLine(
    val id: String,
    val name: String,
    val text: String,
)

@Composable
private fun LiveRoomScreen(
    client: SocialClient,
    myAccountId: String?,
    hostTitle: String?,
    watchRoom: LiveRoom?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isHost = hostTitle != null
    var room by remember { mutableStateOf(watchRoom) }
    var status by remember {
        mutableStateOf(
            if (isHost) L10n.t("正在开播…") else L10n.t("正在进入直播间…"),
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var viewerCount by remember {
        mutableStateOf(watchRoom?.viewerCount ?: 0)
    }
    var ended by remember { mutableStateOf(false) }
    var chatLines by remember { mutableStateOf<List<LiveChatLine>>(emptyList()) }
    var chatInput by remember { mutableStateOf("") }
    var rendererReady by remember { mutableStateOf(false) }
    var connectedPeers by remember { mutableStateOf(0) }
    val session = remember { LiveSession(context) }
    val seenChatIds = remember { mutableSetOf<String>() }

    fun appendChat(id: String, name: String, text: String) {
        if (text.isBlank() || !seenChatIds.add(id)) return
        chatLines = (chatLines + LiveChatLine(id, name, text)).takeLast(100)
    }

    suspend fun sendSignal(
        toAccountId: String?,
        type: String,
        payload: String,
    ) {
        val roomId = room?.roomId ?: return
        when (val result = client.liveSignal(
            roomId, toAccountId, type, payload,
        )) {
            is SocialResult.Success -> Unit
            is SocialResult.Failed -> error = result.message
        }
    }

    fun sendSignalAsync(toAccountId: String?, type: String, payload: String) {
        scope.launch { sendSignal(toAccountId, type, payload) }
    }

    fun handleSignal(signal: app.paralino.android.interop.social.LiveSignal) {
        if (signal.fromAccountId.isNotBlank() &&
            signal.fromAccountId == myAccountId
        ) {
            return
        }
        when (signal.type) {
            "join" -> if (isHost) {
                val viewerId = signal.fromAccountId
                if (viewerId.isBlank() || session.hasPeer(viewerId)) return
                if (session.peerCount() >= LIVE_MAX_VIEWERS) {
                    sendSignalAsync(viewerId, "full", "{}")
                    status = L10n.tp(
                        L10n.t("观众已满 "), LIVE_MAX_VIEWERS,
                        L10n.t(" 人，新观众暂时进不来"),
                    )
                    return
                }
                runCatching {
                    val peer = session.createPeer(
                        peerId = viewerId,
                        onIceCandidate = { candidate ->
                            sendSignalAsync(
                                viewerId, "ice",
                                JSONObject()
                                    .put("sdpMid", candidate.sdpMid)
                                    .put(
                                        "sdpMLineIndex",
                                        candidate.sdpMLineIndex,
                                    )
                                    .put("candidate", candidate.sdp)
                                    .toString(),
                            )
                        },
                        onRemoteTrack = { },
                        onState = { state ->
                            if (state == "connected") {
                                connectedPeers = session.peerCount()
                            }
                        },
                    )
                    session.addHostTracks(peer)
                    peer.createOffer(
                        SdpCallback(
                            onCreated = { description ->
                                peer.setLocalDescription(
                                    SdpCallback(), description,
                                )
                                sendSignalAsync(
                                    viewerId, "offer",
                                    JSONObject()
                                        .put("type", description.type
                                            .canonicalForm())
                                        .put("sdp", description.description)
                                        .toString(),
                                )
                            },
                            onFailure = { message ->
                                error = L10n.tp(
                                    L10n.t("给观众建立连接失败："), message,
                                )
                            },
                        ),
                        MediaConstraints(),
                    )
                }.onFailure {
                    error = it.message ?: L10n.t("给观众建立连接失败")
                }
            }
            "leave" -> if (isHost) {
                session.closePeer(signal.fromAccountId)
                connectedPeers = session.peerCount()
            }
            "offer" -> if (!isHost) {
                val hostId = signal.fromAccountId
                runCatching {
                    val payload = JSONObject(signal.payload)
                    val description = SessionDescription(
                        SessionDescription.Type.fromCanonicalForm(
                            payload.optString("type", "offer"),
                        ),
                        payload.optString("sdp"),
                    )
                    val peer = session.peerOrCreate(
                        peerId = hostId,
                        onIceCandidate = { candidate ->
                            sendSignalAsync(
                                hostId, "ice",
                                JSONObject()
                                    .put("sdpMid", candidate.sdpMid)
                                    .put(
                                        "sdpMLineIndex",
                                        candidate.sdpMLineIndex,
                                    )
                                    .put("candidate", candidate.sdp)
                                    .toString(),
                            )
                        },
                        onRemoteTrack = { track ->
                            session.attachRemoteTrack(track)
                            status = L10n.t("直播中")
                        },
                        onState = { state ->
                            status = when (state) {
                                "connected" -> L10n.t("直播中")
                                "disconnected", "failed" ->
                                    L10n.t("连接中断，正在等恢复…")
                                else -> status
                            }
                        },
                    )
                    peer.setRemoteDescription(
                        SdpCallback(
                            onSet = {
                                session.flushPendingIce(hostId)
                                peer.createAnswer(
                                    SdpCallback(
                                        onCreated = { answer ->
                                            peer.setLocalDescription(
                                                SdpCallback(), answer,
                                            )
                                            sendSignalAsync(
                                                hostId, "answer",
                                                JSONObject()
                                                    .put(
                                                        "type",
                                                        answer.type
                                                            .canonicalForm(),
                                                    )
                                                    .put(
                                                        "sdp",
                                                        answer.description,
                                                    )
                                                    .toString(),
                                            )
                                        },
                                        onFailure = { message ->
                                            error = L10n.tp(
                                                L10n.t("回应主播连接失败："),
                                                message,
                                            )
                                        },
                                    ),
                                    MediaConstraints(),
                                )
                            },
                            onFailure = { message ->
                                error = L10n.tp(
                                    L10n.t("主播画面连接失败："), message,
                                )
                            },
                        ),
                        description,
                    )
                }.onFailure {
                    error = it.message ?: L10n.t("主播画面连接失败")
                }
            }
            "answer" -> if (isHost) {
                runCatching {
                    val payload = JSONObject(signal.payload)
                    val description = SessionDescription(
                        SessionDescription.Type.fromCanonicalForm(
                            payload.optString("type", "answer"),
                        ),
                        payload.optString("sdp"),
                    )
                    session.peer(signal.fromAccountId)
                        ?.setRemoteDescription(
                            SdpCallback(
                                onSet = {
                                    session.flushPendingIce(
                                        signal.fromAccountId,
                                    )
                                },
                            ),
                            description,
                        )
                }
            }
            "ice" -> runCatching {
                val payload = JSONObject(signal.payload)
                val candidate = IceCandidate(
                    payload.optString("sdpMid").takeIf { it.isNotEmpty() },
                    payload.optInt("sdpMLineIndex", 0),
                    payload.optString("candidate"),
                )
                session.addIce(signal.fromAccountId, candidate)
            }
            "chat" -> runCatching {
                val payload = JSONObject(signal.payload)
                appendChat(
                    id = payload.optString("id")
                        .ifBlank { "seq-${signal.seq}" },
                    name = signal.fromName.ifBlank {
                        if (signal.fromAccountId == room?.hostAccountId) {
                            L10n.t("主播")
                        } else {
                            L10n.t("观众")
                        }
                    },
                    text = payload.optString("text"),
                )
            }
            "full" -> if (!isHost) {
                error = L10n.tp(
                    L10n.t("这个直播间观众已满 "), LIVE_MAX_VIEWERS,
                    L10n.t(" 人，稍后再进"),
                )
                ended = true
            }
            "end" -> if (!isHost) {
                ended = true
                status = L10n.t("主播已结束直播")
            }
        }
    }

    LaunchedEffect(Unit) {
        // 1) 建房/进房（服务器未开通直播信令时在此明示）。
        val activeRoom: LiveRoom = if (isHost) {
            when (val result = client.liveStart(hostTitle!!)) {
                is SocialResult.Success -> result.data
                is SocialResult.Failed -> {
                    error = result.message
                    status = L10n.t("开播失败")
                    return@LaunchedEffect
                }
            }
        } else {
            val target = watchRoom ?: return@LaunchedEffect
            when (val result = client.liveJoin(target.roomId)) {
                is SocialResult.Success -> target
                is SocialResult.Failed -> {
                    error = result.message
                    status = L10n.t("进入直播间失败")
                    return@LaunchedEffect
                }
            }
        }
        room = activeRoom
        // 2) WebRTC 初始化 + 主播采集。
        val iceServers = withContext(Dispatchers.IO) {
            runCatching {
                TurnConfigClient.fetch(
                    client.relayBaseUrl(),
                    myAccountId ?: "live",
                    client.authToken(),
                ).iceServers
            }.getOrNull().orEmpty()
        }
        val initResult = runCatching {
            session.init(iceServers, mirror = isHost)
            if (isHost) session.startHostCapture()
        }
        if (initResult.isFailure) {
            error = initResult.exceptionOrNull()?.message
                ?: L10n.t("直播初始化失败")
            status = if (isHost) L10n.t("开播失败") else L10n.t("观看失败")
            if (isHost) client.liveEnd(activeRoom.roomId)
            else client.liveLeave(activeRoom.roomId)
            return@LaunchedEffect
        }
        rendererReady = session.renderer != null
        status = if (isHost) {
            L10n.t("直播中，等家人进来…")
        } else {
            L10n.t("已进入，等主播画面…")
        }
        // 3) 信令轮询 + 心跳。
        var sinceSeq = 0L
        var pollCount = 0
        while (isActive && !ended) {
            when (val result = client.liveSignals(activeRoom.roomId, sinceSeq)) {
                is SocialResult.Success -> {
                    sinceSeq = maxOf(sinceSeq, result.data.nextSeq)
                    result.data.viewerCount?.let { viewerCount = it }
                    result.data.signals.forEach { handleSignal(it) }
                    if (result.data.ended && !isHost) {
                        ended = true
                        status = L10n.t("主播已结束直播")
                    }
                }
                is SocialResult.Failed -> error = result.message
            }
            pollCount += 1
            if (pollCount % 10 == 0) {
                client.liveHeartbeat(activeRoom.roomId)
            }
            delay(1500L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val roomId = room?.roomId
            session.close()
            if (roomId != null) {
                // 组合已销毁，用独立作用域把结束/离开发出去。
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    if (isHost) client.liveEnd(roomId)
                    else client.liveLeave(roomId)
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black),
    ) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (rendererReady && session.renderer != null) {
                AndroidView(
                    factory = { session.renderer!! },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        status,
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClose) {
                    Text("✕", color = Color.White, fontSize = 20.sp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        room?.title ?: hostTitle ?: L10n.t("直播"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                    )
                    Text(
                        L10n.tp(
                            status, L10n.t(" · "), viewerCount,
                            L10n.t(" 人在看"),
                        ),
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(AppColors.rose)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        if (ended) L10n.t("已结束") else L10n.t("🔴 LIVE"),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            // 弹幕聊天（左下，最近几条）。
            Column(
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(start = 12.dp, end = 80.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                chatLines.takeLast(6).forEach { line ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            L10n.tp(line.name, L10n.t("："), line.text),
                            color = Color.White,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
        error?.let {
            Text(
                it,
                color = Color(0xFFFFC9D6),
                fontSize = 13.sp,
                modifier = Modifier.padding(
                    horizontal = 16.dp, vertical = 6.dp,
                ),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth()
                .background(MaterialTheme.colors.surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = chatInput,
                onValueChange = { chatInput = it.take(200) },
                placeholder = { Text(L10n.t("说点什么…")) },
                singleLine = true,
                enabled = room != null && !ended,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
            )
            Spacer(Modifier.width(8.dp))
            SocialPrimaryButton(
                text = L10n.t("发送"),
                enabled = chatInput.isNotBlank() && room != null && !ended,
            ) {
                val text = chatInput.trim()
                val id = UUID.randomUUID().toString()
                chatInput = ""
                appendChat(
                    id,
                    if (isHost) L10n.t("主播（我）") else L10n.t("我"),
                    text,
                )
                sendSignalAsync(
                    null, "chat",
                    JSONObject().put("id", id).put("text", text).toString(),
                )
            }
            if (isHost) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onClose) {
                    Text(
                        L10n.t("结束直播"),
                        color = AppColors.roseStrong,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

private class SdpCallback(
    private val onCreated: (SessionDescription) -> Unit = {},
    private val onSet: () -> Unit = {},
    private val onFailure: (String) -> Unit = {},
) : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription?) {
        if (description != null) onCreated(description)
    }

    override fun onSetSuccess() = onSet()
    override fun onCreateFailure(error: String?) =
        onFailure(error ?: "SDP create failed")

    override fun onSetFailure(error: String?) =
        onFailure(error ?: "SDP set failed")
}

/** 一次直播的 WebRTC 资源（工厂/采集/轨/连接），统一释放。 */
private class LiveSession(private val context: android.content.Context) {
    private var wrapper: WebRtcPeerConnectionFactory? = null
    private var iceServers: List<PeerConnection.IceServer> = emptyList()
    var renderer: SurfaceViewRenderer? = null
        private set
    private var capturer: Camera2Capturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: org.webrtc.VideoSource? = null
    private var audioSource: org.webrtc.AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private val peers = LinkedHashMap<String, PeerConnection>()
    private val pendingIce = HashMap<String, MutableList<IceCandidate>>()
    private var closed = false

    fun init(
        turnServers: List<app.paralino.android.interop.webrtc.IceServerConfig>,
        mirror: Boolean,
    ) {
        val factoryWrapper = WebRtcPeerConnectionFactory(context)
        wrapper = factoryWrapper
        iceServers = turnServers.mapNotNull { config ->
            if (config.urls.isEmpty()) {
                null
            } else {
                PeerConnection.IceServer.builder(config.urls)
                    .apply {
                        if (!config.username.isNullOrBlank()) {
                            setUsername(config.username)
                        }
                        if (!config.credential.isNullOrBlank()) {
                            setPassword(config.credential)
                        }
                    }
                    .createIceServer()
            }
        }.ifEmpty {
            listOf(
                PeerConnection.IceServer
                    .builder("stun:stun.l.google.com:19302")
                    .createIceServer(),
            )
        }
        renderer = runCatching {
            SurfaceViewRenderer(context).also { view ->
                view.init(factoryWrapper.eglBaseContext, null)
                view.setEnableHardwareScaler(true)
                view.setMirror(mirror)
            }
        }.getOrNull()
    }

    fun startHostCapture() {
        val factory = wrapper?.peerConnectionFactory()
            ?: throw IllegalStateException(L10n.t("直播组件未初始化"))
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.CAMERA,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            throw IllegalStateException(
                L10n.t("没给摄像头权限，开不了播"),
            )
        }
        val enumerator = Camera2Enumerator(context)
        val deviceName = enumerator.deviceNames.firstOrNull { name ->
            runCatching { enumerator.isFrontFacing(name) }
                .getOrDefault(false)
        } ?: enumerator.deviceNames.firstOrNull()
            ?: throw IllegalStateException(
                L10n.t("这台手机没有可用摄像头，开不了播"),
            )
        val source = factory.createVideoSource(false)
            ?: throw IllegalStateException(L10n.t("摄像头画面创建失败"))
        videoSource = source
        val helper = SurfaceTextureHelper.create(
            "live-camera", wrapper?.eglBaseContext,
        ) ?: throw IllegalStateException(L10n.t("摄像头画面通道创建失败"))
        surfaceTextureHelper = helper
        val cameraCapturer = Camera2Capturer(
            context, deviceName,
            object : CameraVideoCapturer.CameraEventsHandler {
                override fun onCameraError(error: String?) = Unit
                override fun onCameraDisconnected() = Unit
                override fun onCameraFreezed(error: String?) = Unit
                override fun onCameraOpening(cameraName: String?) = Unit
                override fun onFirstFrameAvailable() = Unit
                override fun onCameraClosed() = Unit
            },
        )
        capturer = cameraCapturer
        val videoTrack = factory.createVideoTrack("live-video", source)
            ?: throw IllegalStateException(L10n.t("摄像头视频轨创建失败"))
        localVideoTrack = videoTrack
        renderer?.let { runCatching { videoTrack.addSink(it) } }
        cameraCapturer.initialize(helper, context, source.capturerObserver)
        runCatching { source.adaptOutputFormat(720, 1280, 30) }
        cameraCapturer.startCapture(720, 1280, 30)

        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            val constraints = MediaConstraints().apply {
                mandatory.add(
                    MediaConstraints.KeyValuePair(
                        "googEchoCancellation", "true",
                    ),
                )
                mandatory.add(
                    MediaConstraints.KeyValuePair(
                        "googNoiseSuppression", "true",
                    ),
                )
                mandatory.add(
                    MediaConstraints.KeyValuePair(
                        "googAutoGainControl", "true",
                    ),
                )
            }
            val audio = factory.createAudioSource(constraints)
            audioSource = audio
            localAudioTrack = audio?.let {
                factory.createAudioTrack("live-audio", it)
            }
        }
    }

    fun hasPeer(peerId: String): Boolean = peers.containsKey(peerId)
    fun peerCount(): Int = peers.size
    fun peer(peerId: String): PeerConnection? = peers[peerId]

    fun peerOrCreate(
        peerId: String,
        onIceCandidate: (IceCandidate) -> Unit,
        onRemoteTrack: (VideoTrack) -> Unit,
        onState: (String) -> Unit,
    ): PeerConnection = peers[peerId] ?: createPeer(
        peerId, onIceCandidate, onRemoteTrack, onState,
    )

    fun createPeer(
        peerId: String,
        onIceCandidate: (IceCandidate) -> Unit,
        onRemoteTrack: (VideoTrack) -> Unit,
        onState: (String) -> Unit,
    ): PeerConnection {
        val factory = wrapper?.peerConnectionFactory()
            ?: throw IllegalStateException(L10n.t("直播组件未初始化"))
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy =
                PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val peer = factory.createPeerConnection(
            config,
            object : PeerConnection.Observer {
                override fun onSignalingChange(
                    state: PeerConnection.SignalingState?,
                ) = Unit

                override fun onIceConnectionChange(
                    state: PeerConnection.IceConnectionState?,
                ) {
                    onState(state?.name?.lowercase() ?: "")
                }

                override fun onIceConnectionReceivingChange(
                    receiving: Boolean,
                ) = Unit

                override fun onIceGatheringChange(
                    state: PeerConnection.IceGatheringState?,
                ) = Unit

                override fun onIceCandidate(candidate: IceCandidate?) {
                    if (candidate != null) onIceCandidate(candidate)
                }

                override fun onIceCandidatesRemoved(
                    candidates: Array<out IceCandidate>?,
                ) = Unit

                override fun onAddStream(stream: MediaStream?) {
                    stream?.videoTracks?.firstOrNull()
                        ?.let { onRemoteTrack(it) }
                }

                override fun onRemoveStream(stream: MediaStream?) = Unit
                override fun onDataChannel(channel: DataChannel?) = Unit
                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(
                    receiver: RtpReceiver?,
                    streams: Array<out MediaStream>?,
                ) {
                    (receiver?.track() as? VideoTrack)
                        ?.let { onRemoteTrack(it) }
                }

                override fun onTrack(transceiver: RtpTransceiver?) {
                    (transceiver?.receiver?.track() as? VideoTrack)
                        ?.let { onRemoteTrack(it) }
                }

                override fun onConnectionChange(
                    state: PeerConnection.PeerConnectionState?,
                ) {
                    onState(state?.name?.lowercase() ?: "")
                }
            },
        ) ?: throw IllegalStateException(L10n.t("直播连接创建失败"))
        peers[peerId] = peer
        return peer
    }

    fun addHostTracks(peer: PeerConnection) {
        localVideoTrack?.let { peer.addTrack(it, listOf("live-stream")) }
        localAudioTrack?.let { peer.addTrack(it, listOf("live-stream")) }
    }

    fun attachRemoteTrack(track: VideoTrack) {
        renderer?.let { view ->
            runCatching { track.addSink(view) }
        }
    }

    fun addIce(peerId: String, candidate: IceCandidate) {
        val peer = peers[peerId]
        if (peer == null || peer.remoteDescription == null) {
            pendingIce.getOrPut(peerId) { mutableListOf() }.add(candidate)
        } else {
            runCatching { peer.addIceCandidate(candidate) }
        }
    }

    fun flushPendingIce(peerId: String) {
        val peer = peers[peerId] ?: return
        pendingIce.remove(peerId)?.forEach { candidate ->
            runCatching { peer.addIceCandidate(candidate) }
        }
    }

    fun closePeer(peerId: String) {
        peers.remove(peerId)?.let { peer ->
            runCatching { peer.close() }
            runCatching { peer.dispose() }
        }
        pendingIce.remove(peerId)
    }

    fun close() {
        if (closed) return
        closed = true
        peers.keys.toList().forEach { closePeer(it) }
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        capturer = null
        runCatching { localVideoTrack?.dispose() }
        runCatching { localAudioTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { renderer?.release() }
        renderer = null
        runCatching { wrapper?.dispose() }
        wrapper = null
    }
}
