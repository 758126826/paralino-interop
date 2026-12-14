package app.paralino.android.interop.webrtc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import app.paralino.android.interop.camera.CameraFacing
import app.paralino.android.interop.masking.MaskSource
import app.paralino.android.interop.screen.LiveFrameMaskingHook
import app.paralino.android.interop.screen.ScreenShareRuntime
import app.paralino.android.interop.signaling.InteropMessageType
import app.paralino.android.interop.signaling.InteropSignalingClient
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Capturer
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * WebRTC 真实实现骨架（第八阶段 C 组，未编译、未真机验证）。
 *
 * 选型：`org.webrtc:google-webrtc` 已不在 Maven Central（末版 1.0.32006，
 * JCenter 关闭后不可解析），故用维护中的预编译线
 * `io.github.webrtc-sdk:android:150.7871.10`（Maven Central，BSD-3-Clause，
 * 包名仍为 `org.webrtc.*`，本文件 import 与上游一致）。依赖已加到
 * gradle/libs.versions.toml + androidApp/build.gradle.kts。
 *
 * 门禁（接线不得破坏，全部在调用方启动本类之前完成，本类不做也不绕过）：
 * 付费 ¥50（PaywallGate）→ 对方同意或常设授权覆盖 → 系统权限/
 * MediaProjection 弹窗 → 前台服务常驻通知。本类只负责已授权会话的媒体面。
 *
 * 加密：WebRTC 媒体默认 DTLS-SRTP、DataChannel 默认 DTLS，本类不关闭
 * 任何加密选项；信令 payload 仍须上层端到端加密后经 relay WebSocket 转发，
 * TURN 只转发密文。ICE 默认 ALL（直连优先、TURN 兜底）；直连会让对方看到
 * 本机 IP，如需隐藏 IP 传 [relayOnly]=true（只走 TURN，无 TURN 时连不上）。
 *
 * 打码 hook 在编码前：屏幕帧先转 Bitmap → [LiveFrameMaskingHook] 打码 →
 * 转 I420 → VideoSource → 编码器。hook 未注入时 [supportsMasking]=false，
 * ScreenShareService 逐帧丢弃，且本类 onFrame 亦直接丢帧（双重 fail-closed），
 * 原文帧绝不进视频轨。摄像头画面不走屏蔽管线（物理世界，见 masking 模型注释）。
 */
class WebRtcPeerConnectionFactory(
    context: Context,
) : InteropPeerConnectionFactory {

    private val appContext: Context = context.applicationContext
    private val eglBase: EglBase = EglBase.create()
    private val audioDeviceModule: JavaAudioDeviceModule =
        JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()

    private val factory: PeerConnectionFactory

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .createInitializationOptions(),
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(
                DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true),
            )
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .setAudioDeviceModule(audioDeviceModule)
            .createPeerConnectionFactory()
    }

    override fun createScreenPeer(
        iceServers: List<IceServerConfig>,
        listener: ScreenPeer.Listener,
    ): ScreenPeer = createPeer(iceServers, listener)

    /** 带打码 hook 的创建入口（屏幕实时共享必须用这个，hook 见 [runtimeMaskingHook]）。 */
    fun createPeer(
        iceServers: List<IceServerConfig>,
        listener: ScreenPeer.Listener,
        maskingHook: LiveFrameMaskingHook? = null,
        foregroundPackageProvider: (() -> String?)? = null,
        relayOnly: Boolean = false,
    ): WebRtcScreenPeer = WebRtcScreenPeer(
        context = appContext,
        factory = factory,
        eglBase = eglBase,
        iceServers = iceServers,
        listener = listener,
        maskingHook = maskingHook,
        foregroundPackageProvider = foregroundPackageProvider,
        relayOnly = relayOnly,
    )

    override fun dispose() {
        factory.dispose()
        audioDeviceModule.release()
        eglBase.release()
    }

    companion object {
        /**
         * 从 ScreenShareRuntime 现有注入点组装打码 hook：
         * 主人关闭屏蔽 → 原样放行（其明确决定）；屏蔽启用而 gate 未注入 →
         * 返回 null 丢帧（fail-closed）；否则走 MaskingGate SCREEN_LIVE。
         */
        fun runtimeMaskingHook(): LiveFrameMaskingHook = LiveFrameMaskingHook { bitmap, pkg ->
            val settings = ScreenShareRuntime.maskingSettings()
            if (!settings.enabled) {
                bitmap
            } else {
                val gate = ScreenShareRuntime.maskingGate
                if (gate == null) {
                    ScreenShareRuntime.onMaskingUnavailable?.invoke(
                        "屏蔽不可用，画面已暂停",
                    )
                    null
                } else {
                    gate.process(bitmap, MaskSource.SCREEN_LIVE, pkg).bitmap
                }
            }
        }
    }
}

class WebRtcScreenPeer internal constructor(
    private val context: Context,
    private val factory: PeerConnectionFactory,
    private val eglBase: EglBase,
    iceServers: List<IceServerConfig>,
    private val listener: ScreenPeer.Listener,
    private val maskingHook: LiveFrameMaskingHook?,
    private val foregroundPackageProvider: (() -> String?)?,
    relayOnly: Boolean,
) : ScreenPeer {

    override val supportsMasking: Boolean get() = maskingHook != null

    /** 观看端渲染注入点（ViewerScreen 的 SurfaceViewRenderer）。 */
    @Volatile
    var remoteVideoSink: VideoSink? = null
        set(value) {
            field = value
            remoteVideoTrack?.let { track ->
                value?.let { track.addSink(it) }
            }
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frameBusy = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var cameraCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var dataChannel: DataChannel? = null

    private val dataChannelObserver: DataChannel.Observer by lazy { object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) = Unit
        override fun onStateChange() = Unit
        override fun onMessage(buffer: DataChannel.Buffer) {
            val bytes = ByteArray(buffer.data.remaining())
            buffer.data.get(bytes)
            listener.onDataChannelMessage(bytes)
        }
    } }

    private val observer: PeerConnection.Observer by lazy { object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            listener.onConnectionStateChanged("ice:${state.name.lowercase()}")
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit

        override fun onIceCandidate(candidate: IceCandidate) {
            listener.onIceCandidate(
                IceCandidateData(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp),
            )
        }

        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit

        override fun onDataChannel(channel: DataChannel) {
            // 对方创建的通道（本端已自建时通常不会触发）：接管为收发通道。
            dataChannel = channel
            channel.registerObserver(dataChannelObserver)
        }

        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver, streams: Array<MediaStream>) {
            val track = receiver.track()
            if (track is VideoTrack) {
                remoteVideoTrack = track
                remoteVideoSink?.let { track.addSink(it) }
            }
            track?.setEnabled(true)
        }

        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            listener.onConnectionStateChanged(state.name.lowercase())
        }
    } }

    private val peerConnection: PeerConnection

    init {
        val rtcConfig = PeerConnection.RTCConfiguration(
            iceServers.map { config ->
                PeerConnection.IceServer.builder(config.urls)
                    .apply {
                        config.username?.let { setUsername(it) }
                        config.credential?.let { setPassword(it) }
                    }
                    .createIceServer()
            },
        ).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy =
                PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = if (relayOnly) {
                PeerConnection.IceTransportsType.RELAY
            } else {
                PeerConnection.IceTransportsType.ALL
            }
            // 不设置任何关闭 DTLS-SRTP 的选项：媒体加密为 WebRTC 默认行为。
        }
        peerConnection = factory.createPeerConnection(rtcConfig, observer)
            ?: error("PeerConnection 创建失败")
        // 文件分片 DataChannel：可靠有序；分片本身已由 AlbumTransfer 层加密。
        dataChannel = peerConnection.createDataChannel(
            "interop",
            DataChannel.Init().apply { ordered = true },
        )?.also { it.registerObserver(dataChannelObserver) }
    }

    // ---- 轨道 ------------------------------------------------------------

    override fun addScreenVideoTrack(width: Int, height: Int, fps: Int) {
        check(videoTrack == null) { "视频轨已添加" }
        // isScreencast=true：编码器按屏幕内容优化（保文字清晰优先于帧率）。
        val source = factory.createVideoSource(true)
        videoSource = source
        val track = factory.createVideoTrack(VIDEO_TRACK_ID, source)
        videoTrack = track
        peerConnection.addTrack(track, listOf(STREAM_ID))
    }

    /**
     * 摄像头轨：Camera2Capturer 直连 VideoSource，不经字节拷贝。
     * 调用前上层必须已完成付费/同意（或常设授权）/CAMERA 权限/前台服务；
     * 切换朝向须先校验目标朝向票据（CameraShareController），再调 [switchCamera]。
     */
    fun addCameraVideoTrack(facing: CameraFacing, width: Int, height: Int, fps: Int) {
        check(videoTrack == null) { "视频轨已添加" }
        val enumerator = Camera2Enumerator(context)
        val deviceName = enumerator.deviceNames.firstOrNull { name ->
            if (facing == CameraFacing.FRONT) {
                enumerator.isFrontFacing(name)
            } else {
                enumerator.isBackFacing(name)
            }
        } ?: error("设备无${facing.displayName}")
        val source = factory.createVideoSource(false)
        videoSource = source
        val helper = SurfaceTextureHelper.create("interop-camera", eglBase.eglBaseContext)
        surfaceTextureHelper = helper
        val capturer = Camera2Capturer(context, deviceName, cameraEventsHandler)
        cameraCapturer = capturer
        capturer.initialize(helper, context, source.capturerObserver)
        capturer.startCapture(width, height, fps)
        val track = factory.createVideoTrack(VIDEO_TRACK_ID, source)
        videoTrack = track
        peerConnection.addTrack(track, listOf(STREAM_ID))
    }

    fun switchCamera(onError: (String) -> Unit) {
        val capturer = cameraCapturer ?: run {
            onError("摄像头未启动")
            return
        }
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) = Unit
            override fun onCameraSwitchError(errorDescription: String) =
                onError(errorDescription)
        })
    }

    /** 麦克风轨：JavaAudioDeviceModule 采集 + WebRTC 内置回声消除/降噪。 */
    fun addMicrophoneTrack() {
        check(audioTrack == null) { "音频轨已添加" }
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
        }
        val source = factory.createAudioSource(constraints)
        audioSource = source
        val track = factory.createAudioTrack(AUDIO_TRACK_ID, source)
        audioTrack = track
        peerConnection.addTrack(track, listOf(STREAM_ID))
    }

    /** 静音：关轨不关会话；静音状态须经信令同步给对方 UI（上层负责）。 */
    fun setMicrophoneMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    // ---- 屏幕帧（打码在编码前） -------------------------------------------

    override fun onFrame(image: Image, timestampNs: Long) {
        val hook = maskingHook
        val source = videoSource
        if (closed.get() || hook == null || source == null) {
            // 无 hook = 屏蔽链路没接通：丢帧，原文不进视频轨（fail-closed）。
            return
        }
        if (!frameBusy.compareAndSet(false, true)) return // 处理不过来丢帧，不阻塞采集
        val bitmap = try {
            imageToBitmap(image)
        } catch (e: Exception) {
            frameBusy.set(false)
            listener.onError(e)
            return
        }
        val foregroundPackage = foregroundPackageProvider?.invoke()
        scope.launch {
            try {
                val masked = hook.maskFrame(bitmap, foregroundPackage)
                if (masked != null && !closed.get()) {
                    pushBitmap(source, masked, timestampNs)
                }
                if (masked != null && masked !== bitmap) masked.recycle()
            } catch (e: Exception) {
                // 打码失败丢帧，绝不回退发原文。
                if (!closed.get()) listener.onError(e)
            } finally {
                bitmap.recycle()
                frameBusy.set(false)
            }
        }
    }

    override fun onStopped(reason: String?) {
        // 采集停止由上层调 close() 收尾；此处不自动关 PeerConnection，
        // 避免停止回调与信令 session.stop 竞态时重复释放。
    }

    private fun pushBitmap(source: VideoSource, bitmap: Bitmap, timestampNs: Long) {
        val width = bitmap.width - (bitmap.width % 2)
        val height = bitmap.height - (bitmap.height % 2)
        if (width <= 0 || height <= 0) return
        val buffer = JavaI420Buffer.allocate(width, height)
        try {
            bitmapToI420(bitmap, buffer)
            val frame = VideoFrame(buffer, 0, timestampNs)
            try {
                source.capturerObserver.onFrameCaptured(frame)
            } finally {
                frame.release()
            }
        } catch (e: Exception) {
            buffer.release()
            throw e
        }
    }

    // ---- SDP / ICE --------------------------------------------------------

    override fun createOffer() {
        peerConnection.createOffer(sdpObserver(isLocal = true), offerConstraints())
    }

    override fun handleOffer(offer: SdpDescription) {
        peerConnection.setRemoteDescription(
            sdpObserver(isLocal = false, afterSet = {
                peerConnection.createAnswer(sdpObserver(isLocal = true), offerConstraints())
            }),
            SessionDescription(SessionDescription.Type.OFFER, offer.sdp),
        )
    }

    override fun handleAnswer(answer: SdpDescription) {
        peerConnection.setRemoteDescription(
            sdpObserver(isLocal = false),
            SessionDescription(SessionDescription.Type.ANSWER, answer.sdp),
        )
    }

    override fun addIceCandidate(candidate: IceCandidateData) {
        peerConnection.addIceCandidate(
            IceCandidate(candidate.sdpMid, candidate.sdpMLineIndex, candidate.candidate),
        )
    }

    private fun offerConstraints(): MediaConstraints = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
    }

    private fun sdpObserver(
        isLocal: Boolean,
        afterSet: (() -> Unit)? = null,
    ): SdpObserver = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) {
            peerConnection.setLocalDescription(
                sdpObserver(isLocal = true, afterSet = {
                    listener.onLocalDescription(
                        SdpDescription(description.type.canonicalForm(), description.description),
                    )
                }),
                description,
            )
        }

        override fun onSetSuccess() {
            afterSet?.invoke()
        }

        override fun onCreateFailure(error: String) {
            listener.onError(IllegalStateException("SDP 创建失败: $error"))
        }

        override fun onSetFailure(error: String) {
            listener.onError(IllegalStateException("SDP 设置失败(isLocal=$isLocal): $error"))
        }
    }

    // ---- DataChannel -------------------------------------------------------

    override fun sendDataChannelMessage(data: ByteArray): Boolean {
        val channel = dataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        return channel.send(DataChannel.Buffer(ByteBuffer.wrap(data), false))
    }


    // ---- Observer / 生命周期 ------------------------------------------------

    private val cameraEventsHandler = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String) {
            listener.onError(IllegalStateException("摄像头错误: $errorDescription"))
        }

        override fun onCameraDisconnected() = Unit
        override fun onCameraFreezed(errorDescription: String) {
            listener.onError(IllegalStateException("摄像头冻结: $errorDescription"))
        }

        override fun onCameraOpening(cameraName: String) = Unit
        override fun onFirstFrameAvailable() = Unit
        override fun onCameraClosed() = Unit
    }


    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        try {
            cameraCapturer?.stopCapture()
        } catch (_: Exception) {
            // 停止路径必须走完，采集器异常不阻断释放。
        }
        cameraCapturer?.dispose()
        surfaceTextureHelper?.dispose()
        dataChannel?.close()
        dataChannel?.dispose()
        videoTrack?.dispose()
        audioTrack?.dispose()
        videoSource?.dispose()
        audioSource?.dispose()
        peerConnection.close()
        peerConnection.dispose()
    }

    private companion object {
        const val STREAM_ID = "interop-stream"
        const val VIDEO_TRACK_ID = "interop-video"
        const val AUDIO_TRACK_ID = "interop-audio"
    }
}

/**
 * 信令桥：SDP/ICE ↔ relay WebSocket（InteropSignalingClient）。
 * payload 须由上层先端到端加密再发送——本桥只做 JSON 编解码，
 * [encryptPayload]/[decryptPayload] 由接入层注入既有加密体系，
 * 未注入时原样透传仅限本地联调，正式版禁止明文信令上线。
 */
object WebRtcSignalingBridge {

    fun encodeDescription(description: SdpDescription): String =
        JSONObject()
            .put("type", description.type)
            .put("sdp", description.sdp)
            .toString()

    fun decodeDescription(payloadJson: String): SdpDescription {
        val json = JSONObject(payloadJson)
        return SdpDescription(json.getString("type"), json.getString("sdp"))
    }

    fun encodeIce(candidate: IceCandidateData): String =
        JSONObject()
            .put("sdpMid", candidate.sdpMid ?: JSONObject.NULL)
            .put("sdpMLineIndex", candidate.sdpMLineIndex)
            .put("candidate", candidate.candidate)
            .toString()

    fun decodeIce(payloadJson: String): IceCandidateData {
        val json = JSONObject(payloadJson)
        return IceCandidateData(
            sdpMid = if (json.isNull("sdpMid")) null else json.getString("sdpMid"),
            sdpMLineIndex = json.getInt("sdpMLineIndex"),
            candidate = json.getString("candidate"),
        )
    }

    /** 把本地 SDP/ICE 回调转发到信令；返回的 Listener 供创建 Peer 时传入。 */
    fun forwardingListener(
        signaling: InteropSignalingClient,
        toDeviceId: String?,
        encryptPayload: (String) -> String = { it },
        onState: (String) -> Unit = {},
        onData: (ByteArray) -> Unit = {},
        onError: (Throwable) -> Unit = {},
    ): ScreenPeer.Listener = object : ScreenPeer.Listener {
        override fun onLocalDescription(description: SdpDescription) {
            val type = if (description.type == "offer") {
                InteropMessageType.WEBRTC_OFFER
            } else {
                InteropMessageType.WEBRTC_ANSWER
            }
            signaling.send(toDeviceId, type, encryptPayload(encodeDescription(description)))
        }

        override fun onIceCandidate(candidate: IceCandidateData) {
            signaling.send(
                toDeviceId,
                InteropMessageType.WEBRTC_ICE,
                encryptPayload(encodeIce(candidate)),
            )
        }

        override fun onConnectionStateChanged(state: String) = onState(state)
        override fun onDataChannelMessage(data: ByteArray) = onData(data)
        override fun onError(error: Throwable) = onError(error)
    }
}

/**
 * TURN 配置拉取：GET {relayBaseUrl}/turn/config?deviceId=<id>。
 * 凭据为 coturn REST 临时凭据，过期前重新拉取；长期密码绝不写进客户端。
 * relayBaseUrl 必须 https（正式版）；[authToken] 为短期令牌，可空。
 */
object TurnConfigClient {

    private val httpClient = OkHttpClient()

    suspend fun fetch(
        relayBaseUrl: String,
        deviceId: String,
        authToken: String? = null,
    ): TurnConfigResponse = withContext(Dispatchers.IO) {
        val url = relayBaseUrl.trimEnd('/') +
            "/turn/config?deviceId=" + java.net.URLEncoder.encode(deviceId, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .apply { authToken?.let { header("Authorization", "Bearer $it") } }
            .build()
        httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "TURN 配置拉取失败: HTTP ${response.code}" }
            val body = response.body?.string() ?: error("TURN 配置响应为空")
            parse(body)
        }
    }

    internal fun parse(body: String): TurnConfigResponse {
        val json = JSONObject(body)
        val servers = json.optJSONArray("iceServers") ?: JSONArray()
        val configs = buildList {
            for (i in 0 until servers.length()) {
                val server = servers.getJSONObject(i)
                val urls = when (val raw = server.opt("urls")) {
                    is JSONArray -> List(raw.length()) { raw.getString(it) }
                    is String -> listOf(raw)
                    else -> emptyList()
                }
                if (urls.isNotEmpty()) {
                    add(
                        IceServerConfig(
                            urls = urls,
                            username = server.optString("username").ifEmpty { null },
                            credential = server.optString("credential").ifEmpty { null },
                        ),
                    )
                }
            }
        }
        return TurnConfigResponse(
            iceServers = configs,
            expiresAt = json.optLong("expiresAt", 0L),
        )
    }
}

// ---- 帧格式转换（Image YUV_420_888 → Bitmap → I420） -----------------------
// 骨架实现以正确性优先（NV21 + JPEG 中转、ARGB 逐像素转 I420），
// 帧率/功耗未优化；真机验证后可换 libyuv/RenderScript 替代路径，
// 但打码 hook 在编码前、失败丢帧的语义不得改变。

private fun imageToBitmap(image: Image): Bitmap {
    val nv21 = imageToNv21(image)
    val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
    val out = ByteArrayOutputStream()
    yuvImage.compressToJpeg(Rect(0, 0, image.width, image.height), 90, out)
    return BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
        ?: error("屏幕帧解码失败")
}

private fun imageToNv21(image: Image): ByteArray {
    val width = image.width
    val height = image.height
    val ySize = width * height
    val nv21 = ByteArray(ySize + ySize / 2)
    val planes = image.planes
    // Y 平面
    copyPlane(planes[0], width, height, nv21, 0, 1)
    // VU 交错（NV21 顺序 V,U）
    val uPlane = planes[1]
    val vPlane = planes[2]
    val chromaWidth = width / 2
    val chromaHeight = height / 2
    var offset = ySize
    for (row in 0 until chromaHeight) {
        for (col in 0 until chromaWidth) {
            nv21[offset++] = planeByte(vPlane, col, row)
            nv21[offset++] = planeByte(uPlane, col, row)
        }
    }
    return nv21
}

private fun copyPlane(
    plane: Image.Plane,
    width: Int,
    height: Int,
    dst: ByteArray,
    dstOffset: Int,
    dstPixelStride: Int,
) {
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    var out = dstOffset
    for (row in 0 until height) {
        var pos = row * rowStride
        for (col in 0 until width) {
            dst[out] = buffer.get(pos)
            out += dstPixelStride
            pos += pixelStride
        }
    }
}

private fun planeByte(plane: Image.Plane, col: Int, row: Int): Byte =
    plane.buffer.get(row * plane.rowStride + col * plane.pixelStride)

private fun bitmapToI420(bitmap: Bitmap, buffer: JavaI420Buffer) {
    val width = buffer.width
    val height = buffer.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val dataY = buffer.dataY
    val dataU = buffer.dataU
    val dataV = buffer.dataV
    for (y in 0 until height) {
        for (x in 0 until width) {
            val pixel = pixels[y * width + x]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            // BT.601 limited range
            val yValue = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
            dataY.put(y * buffer.strideY + x, yValue.coerceIn(0, 255).toByte())
            if (x % 2 == 0 && y % 2 == 0) {
                val uValue = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val vValue = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                val chromaIndex = (y / 2) * buffer.strideU + x / 2
                dataU.put(chromaIndex, uValue.coerceIn(0, 255).toByte())
                dataV.put((y / 2) * buffer.strideV + x / 2, vValue.coerceIn(0, 255).toByte())
            }
        }
    }
}
