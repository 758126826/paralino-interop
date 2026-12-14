package app.paralino.android.interop.signaling

import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * 基于 OkHttp WebSocket 的中继信令客户端骨架。
 *
 * 依赖情况：OkHttp 5.5.1 已在 androidApp 中（gradle/libs.versions.toml 的 okhttp，
 * androidApp/build.gradle.kts 已 implementation），无需新增依赖。
 * fork 里同时有 Ktor client core，但没有 ktor-client-websockets，
 * 故优先用已有的 OkHttp WebSocket，不引入新库。
 *
 * 对接中继：wss://<host>/ws?room=<roomId>&device=<deviceId>
 * 鉴权用短期令牌放 Authorization 头，不要把长期密钥放 URL。
 *
 * 线缆格式（与 paralino-relay server.js 一致，勿改字段名）：
 * 发送 {"type":..., "to":<deviceId|null>, "payload":<加密后JSON字符串>, "timestamp":...}
 * 服务器盖章 "from" 与 "room" 后转发；to 为空/null/"*" 时广播给房间内其他人，
 * 定向消息必须带 to，否则一对多时会误广播。服务器系统消息 type 为
 * welcome/join/leave/error，不含 payload，本类内部消化不回调业务层。
 *
 * TODO(接入时)：指数退避重连、心跳超时判定、发送队列（断线期间缓存并在重连后补发
 * session.stop 等关键消息）、TLS 证书校验沿用系统默认即可，不要信任所有证书。
 */
class RelaySignalingClient(
    /** 例如 "wss://relay.example.com"（不带末尾斜杠）。 */
    private val baseUrl: String,
    private val okHttpClient: OkHttpClient = defaultClient(),
) : InteropSignalingClient {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var listener: InteropSignalingClient.Listener? = null

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var roomId: String? = null

    @Volatile
    private var deviceId: String? = null

    override val isConnected: Boolean
        get() = webSocket != null

    override fun setListener(listener: InteropSignalingClient.Listener?) {
        this.listener = listener
    }

    override fun connect(roomId: String, deviceId: String, authToken: String?) {
        disconnect()
        this.roomId = roomId
        this.deviceId = deviceId
        val url = "$baseUrl/ws?room=${encode(roomId)}&device=${encode(deviceId)}"
        val requestBuilder = Request.Builder().url(url)
        if (!authToken.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer $authToken")
        }
        webSocket = okHttpClient.newWebSocket(requestBuilder.build(), socketListener)
    }

    override fun send(toDeviceId: String?, type: String, payloadJson: String): Boolean {
        val socket = webSocket ?: return false
        if (deviceId == null || roomId == null) return false
        val wire = WireEnvelope(
            type = type,
            to = toDeviceId,
            payload = payloadJson,
            timestamp = System.currentTimeMillis(),
        )
        return socket.send(json.encodeToString(wire))
    }

    override fun disconnect() {
        webSocket?.close(NORMAL_CLOSURE, "client disconnect")
        webSocket = null
    }

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            listener?.onConnected()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val wire = runCatching {
                json.decodeFromString<WireEnvelope>(text)
            }.getOrElse { error ->
                listener?.onError(error)
                return
            }
            // 命令队列直达提示：只带 commandId + 类型，业务层拉命令本体。
            if (wire.type == "wake.command") {
                wire.commandId?.let { listener?.onWakeCommand(it, wire.typeHint) }
                return
            }
            // 服务器错误（如 peer not in room）要让业务层知道，不能静默吞。
            if (wire.type == "error") {
                listener?.onError(
                    IllegalStateException(wire.error ?: "信令服务器返回错误"),
                )
                return
            }
            // 服务器系统消息（welcome/join/leave）不含业务 payload，内部消化。
            if (wire.type in SYSTEM_TYPES) return
            val from = wire.from ?: return
            // 忽略自己发出的回声（中继若广播给全房间）。
            if (from == deviceId) return
            listener?.onMessage(
                SignalingEnvelope(
                    type = wire.type,
                    fromDeviceId = from,
                    toDeviceId = wire.to,
                    roomId = wire.room ?: roomId.orEmpty(),
                    payloadJson = wire.payload.orEmpty(),
                    timestamp = wire.timestamp ?: System.currentTimeMillis(),
                ),
            )
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (this@RelaySignalingClient.webSocket === webSocket) {
                this@RelaySignalingClient.webSocket = null
            }
            listener?.onDisconnected(reason.ifBlank { null })
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (this@RelaySignalingClient.webSocket === webSocket) {
                this@RelaySignalingClient.webSocket = null
            }
            listener?.onError(t)
            listener?.onDisconnected(t.message)
        }
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    /** 与 paralino-relay 的线缆信封一一对应；业务层用 [SignalingEnvelope]，转换只在本类内。 */
    @Serializable
    private data class WireEnvelope(
        val type: String,
        val to: String? = null,
        val from: String? = null,
        val room: String? = null,
        val payload: String? = null,
        val timestamp: Long? = null,
        val commandId: String? = null,
        val typeHint: String? = null,
        val error: String? = null,
    )

    companion object {
        private const val NORMAL_CLOSURE = 1000
        private val SYSTEM_TYPES = setOf("welcome", "join", "leave")

        private fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                // WebSocket 心跳：中继与 NAT 都需要保活。
                .pingInterval(25, TimeUnit.SECONDS)
                .build()
    }
}
