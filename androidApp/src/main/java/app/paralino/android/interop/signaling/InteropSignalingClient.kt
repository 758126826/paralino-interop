package app.paralino.android.interop.signaling

import kotlinx.serialization.Serializable

/**
 * 信令消息类型常量。信令只传控制消息与 WebRTC 协商信息；
 * 屏幕帧、照片原图等大流量数据走 WebRTC / 端到端加密通道，不走信令。
 */
object InteropMessageType {
    const val CONSENT_REQUEST = "consent.request"
    const val CONSENT_GRANT = "consent.grant"
    const val CONSENT_REJECT = "consent.reject"
    const val SESSION_START = "session.start"
    const val SESSION_STOP = "session.stop"
    const val WEBRTC_OFFER = "webrtc.offer"
    const val WEBRTC_ANSWER = "webrtc.answer"
    const val WEBRTC_ICE = "webrtc.ice"
    const val ALBUM_INDEX = "album.index"
    const val ALBUM_REQUEST = "album.request"
    const val ALBUM_CHUNK = "album.chunk"
    const val SCREEN_CAPTURE_REQUEST = "screen.capture.request"
    const val SCREEN_CAPTURE_RESULT = "screen.capture.result"

    // 互通会话（session 层）：grant/reject 为签名明文（建立会话密钥前），
    // data 为 ECDH+AES-GCM 密文信封，stop 为签名明文。
    const val SESSION_GRANT = "session.grant"
    const val SESSION_REJECT = "session.reject"
    // SESSION_STOP 已在上方定义（"session.stop"），此处不重复。
    const val SESSION_DATA = "session.data"
}

/**
 * 信令信封。[payloadJson] 是业务对象的 JSON 字符串（例如 ConsentRequest 的序列化结果），
 * 信令层不解析业务字段。注意：payload 本身应由上层端到端加密后再放入，
 * 中继服务器只负责按 [toDeviceId] 转发，不应能读懂内容。
 */
@Serializable
data class SignalingEnvelope(
    val type: String,
    val fromDeviceId: String,
    /** null 表示发给房间内除自己外的成员（双人房间时即对方）。 */
    val toDeviceId: String? = null,
    val roomId: String,
    val payloadJson: String,
    val timestamp: Long,
)

/**
 * 信令客户端接口。
 *
 * 用回调接口而不是 Flow，是为了让本模块不强绑协程的收集方式；
 * kotlinx.coroutines 已在 androidApp 依赖中，上层如需 Flow 可自行用 callbackFlow 包装。
 * 回调可能在任意线程触发，实现方/调用方需自行切到主线程更新 UI。
 */
interface InteropSignalingClient {

    interface Listener {
        fun onConnected()
        fun onDisconnected(reason: String?)
        fun onMessage(envelope: SignalingEnvelope)
        fun onError(error: Throwable)

        /** 中继命令队列直达提示（只带 commandId + 类型）：收到后去拉命令本体。 */
        fun onWakeCommand(commandId: String, typeHint: String?) {}
    }

    fun setListener(listener: Listener?)

    /**
     * 连接到中继房间。同一对设备/同一个群组使用同一 [roomId]。
     * [authToken] 应为短期令牌（由中继 /pair 流程下发），不要传长期密钥。
     */
    fun connect(roomId: String, deviceId: String, authToken: String? = null)

    /** 发送一条信令。[payloadJson] 必须已是（加密后的）JSON 字符串。 */
    fun send(toDeviceId: String?, type: String, payloadJson: String): Boolean

    fun disconnect()

    val isConnected: Boolean
}
