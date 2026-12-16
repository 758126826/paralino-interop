package app.paralino.android.interop.webrtc

import app.paralino.android.utils.L10n

import app.paralino.android.interop.screen.ScreenFrameSink
import kotlinx.serialization.Serializable

/**
 * WebRTC 接口层（仅抽象，未实现）。
 *
 * TODO(接入时)：引入 org.webrtc:google-webrtc 依赖。版本建议：
 * 使用 Maven Central 上最新的稳定版（接入时核对，历史上常见 1.0.32006 等
 * 以日期为版本号的发布；注意该库体积较大且含多 ABI .so，
 * 需评估 APK 体积与 direct flavor 的 64 位 abiFilters 兼容性）。
 * 在依赖引入前，[PlaceholderScreenPeer] 明确抛错，不假装已实现。
 *
 * 数据通道约定：
 * - 屏幕视频走视频轨（VP8/VP9/H.264 由设备能力协商），只在 SCREEN_LIVE 授权会话内。
 * - 相册原图分片走 DataChannel（可靠有序），分片已由 AlbumTransfer 层加密，
 *   DataChannel 本身的 DTLS 是第二层保护。
 * - ICE 服务器从中继 /turn/config 下发短期凭据，不要把 TURN 长期密码写进客户端。
 */

@Serializable
data class IceServerConfig(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
)

/** 中继 GET /turn/config 的响应体。 */
@Serializable
data class TurnConfigResponse(
    val iceServers: List<IceServerConfig>,
    /** 凭据过期时间（epoch 毫秒），过期前应重新拉取。 */
    val expiresAt: Long,
)

data class SdpDescription(
    /** "offer" 或 "answer"。 */
    val type: String,
    val sdp: String,
)

data class IceCandidateData(
    val sdpMid: String?,
    val sdpMLineIndex: Int,
    val candidate: String,
)

/** PeerConnection 工厂抽象，避免上层直接依赖 org.webrtc 类型。 */
interface InteropPeerConnectionFactory {
    fun createScreenPeer(
        iceServers: List<IceServerConfig>,
        listener: ScreenPeer.Listener,
    ): ScreenPeer

    fun dispose()
}

/**
 * 一次屏幕共享/文件传输的对等连接。
 * 信令（offer/answer/ICE）经 InteropSignalingClient 转发，类型见 InteropMessageType。
 */
interface ScreenPeer : ScreenFrameSink {

    interface Listener {
        fun onLocalDescription(description: SdpDescription)
        fun onIceCandidate(candidate: IceCandidateData)
        fun onConnectionStateChanged(state: String)
        /** DataChannel 收到文件分片（已由上层按 AlbumChunk 解析）。 */
        fun onDataChannelMessage(data: ByteArray)
        fun onError(error: Throwable)
    }

    /** 创建 offer（请求方调用）；结果经 Listener.onLocalDescription 回调。 */
    fun createOffer()

    /** 收到对方 offer 后设置远端描述并创建 answer（被请求方调用）。 */
    fun handleOffer(offer: SdpDescription)

    fun handleAnswer(answer: SdpDescription)

    fun addIceCandidate(candidate: IceCandidateData)

    /**
     * 添加屏幕视频轨；必须在 createOffer/handleOffer 之前调用。
     * [spec] 为查看端所选清晰度档位参数（帧宽上限/帧率/码率上限）。
     */
    fun addScreenVideoTrack(spec: VideoQualitySpec)

    /**
     * 会话中切换清晰度档位：只改采集/编码参数（分辨率、帧率、
     * 码率上限），不换轨不重协商 SDP，下一帧起生效。
     * 轨还没加时先记下，addScreenVideoTrack/addCameraVideoTrack
     * 时按最新档位开轨。
     */
    fun applyVideoQuality(spec: VideoQualitySpec)

    /** 经 DataChannel 发送文件分片；通道未打开时返回 false，上层应排队重试。 */
    fun sendDataChannelMessage(data: ByteArray): Boolean

    /** 停止并释放 PeerConnection；任一方停止共享时都必须调用。 */
    fun close()
}

/**
 * 占位实现：WebRTC 依赖未引入前使用，任何调用都明确失败，
 * 避免上层误以为屏幕共享已可用。
 */
class PlaceholderScreenPeer : ScreenPeer {
    private fun notImplemented(): Nothing = throw NotImplementedError(
        L10n.t("WebRTC 未接入：需先引入 org.webrtc:google-webrtc 并实现 ScreenPeer，见 INTEGRATION.md"),
    )

    override fun createOffer(): Unit = notImplemented()
    override fun handleOffer(offer: SdpDescription): Unit = notImplemented()
    override fun handleAnswer(answer: SdpDescription): Unit = notImplemented()
    override fun addIceCandidate(candidate: IceCandidateData): Unit = notImplemented()
    override fun addScreenVideoTrack(spec: VideoQualitySpec): Unit = notImplemented()
    override fun applyVideoQuality(spec: VideoQualitySpec): Unit = notImplemented()
    override fun sendDataChannelMessage(data: ByteArray): Boolean = notImplemented()
    override fun close() = Unit
    override fun onFrame(image: android.media.Image, timestampNs: Long) = Unit
    override fun onStopped(reason: String?) = Unit
}
