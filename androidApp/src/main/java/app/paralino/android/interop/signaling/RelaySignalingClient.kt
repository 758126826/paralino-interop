package app.paralino.android.interop.signaling

import app.paralino.android.utils.L10n

import android.os.Handler
import android.os.Looper
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.extras.SpeedPolicy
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
 * 阶段 F：断线自动重连（指数退避+抖动，见 SpeedPolicy），WS 长连接优先、
 * HTTP 轮询只做兜底。主动 disconnect 不重连。TLS 沿用系统默认校验。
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

    /** 最近一次 connect 参数（仅内存，供断线自动重连；令牌不落盘不打日志）。 */
    @Volatile
    private var authToken: String? = null

    @Volatile
    private var intentionalDisconnect = false

    @Volatile
    private var reconnectAttempt = 0

    private val reconnectHandler = Handler(Looper.getMainLooper())
    private var reconnectRunnable: Runnable? = null

    /** 套接字已真正打开（onOpen）。连接中不算已连接，发送方据此等待。 */
    @Volatile
    var isOpen: Boolean = false
        private set

    /** 正在建连（已发起、未打开未失败）。重复 connect 同房间时不打断。 */
    @Volatile
    var isConnecting: Boolean = false
        private set

    override val isConnected: Boolean
        get() = isOpen

    override fun setListener(listener: InteropSignalingClient.Listener?) {
        this.listener = listener
    }

    override fun connect(roomId: String, deviceId: String, authToken: String?) {
        // 同房间同设备且已连接/正在连接：不重连。旧实现每次发送前
        // 若未标记 connected 就 disconnect+重连，会把刚建好的连接
        // 反复打断，grant 之后的数据消息在重连窗口里丢失。
        if (this.roomId == roomId && this.deviceId == deviceId &&
            (isOpen || isConnecting) && webSocket != null
        ) {
            return
        }
        disconnectInternal()
        this.roomId = roomId
        this.deviceId = deviceId
        this.authToken = authToken
        intentionalDisconnect = false
        reconnectAttempt = 0
        openSocket()
    }

    private fun openSocket() {
        val room = roomId ?: return
        val device = deviceId ?: return
        isConnecting = true
        val url = "$baseUrl/ws?room=${encode(room)}&device=${encode(device)}"
        val requestBuilder = Request.Builder().url(url)
        val token = authToken
        if (!token.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }
        webSocket = okHttpClient.newWebSocket(requestBuilder.build(), socketListener)
    }

    /** 断线退避重连：等待期间 isConnecting=true，管理器不会重复建连。 */
    private fun scheduleReconnect() {
        if (intentionalDisconnect || roomId == null || deviceId == null) return
        reconnectRunnable?.let { reconnectHandler.removeCallbacks(it) }
        isConnecting = true
        // 429 冷却优先：建连被限速时按服务器等待重连，
        // 不按 0.3s 起的快速退避反复打限速桶。
        val delayMs = maxOf(
            SpeedPolicy.reconnectDelayMs(
                reconnectAttempt,
                jitterMs = (0L..400L).random(),
            ),
            BillingHttp.rateLimitWaitMs(),
        )
        reconnectAttempt += 1
        val runnable = Runnable {
            reconnectRunnable = null
            if (!intentionalDisconnect && !isOpen) openSocket()
        }
        reconnectRunnable = runnable
        reconnectHandler.postDelayed(runnable, delayMs)
    }


    override fun send(toDeviceId: String?, type: String, payloadJson: String): Boolean {
        // 未真正打开时不假装发送成功：OkHttp 对已关闭套接字的
        // send 返回 false，但连接中排队的消息在建连失败时会静默
        // 丢弃。调用方（管理器）会等 isOpen 后再发，失败如实报错。
        if (!isOpen) return false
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
        intentionalDisconnect = true
        reconnectRunnable?.let { reconnectHandler.removeCallbacks(it) }
        reconnectRunnable = null
        authToken = null
        disconnectInternal()
    }

    private fun disconnectInternal() {
        val socket = webSocket
        webSocket = null
        isOpen = false
        isConnecting = false
        socket?.close(NORMAL_CLOSURE, "client disconnect")
    }

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            // 旧套接字的迟到回调不能冒充当前连接。
            if (this@RelaySignalingClient.webSocket !== webSocket) return
            isOpen = true
            isConnecting = false
            reconnectAttempt = 0
            listener?.onConnected()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val wire = runCatching {
                json.decodeFromString<WireEnvelope>(text)
            }.getOrElse { error ->
                listener?.onError(error)
                return
            }
            // 命令队列直达（任务 E）：新 relay 带完整命令/grant/
            // stop/回执，业务层直接处理；旧 relay 只带提示时
            // 业务层回退 HTTP 拉取。直推不等于授权，照常验签。
            if (wire.type == "wake.command") {
                wire.commandId?.let {
                    listener?.onWakeCommand(
                        commandId = it,
                        typeHint = wire.typeHint,
                        commandJson = wire.command?.toString(),
                        grantPayload = wire.grantPayload,
                        peerStopPayload = wire.peerStopPayload,
                        receiptStatus = wire.receiptStatus,
                    )
                }
                return
            }
            // 服务器错误（如 peer not in room）要让业务层知道，不能静默吞。
            if (wire.type == "error") {
                listener?.onError(
                    IllegalStateException(wire.error ?: L10n.t("信令服务器返回错误")),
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
            // 只有当前套接字的关闭才算断开；被新连接替换掉的旧
            // 套接字迟到 onClosed 曾把 connected 标记误清，导致
            // 发送方误判未连接并反复重连。
            if (this@RelaySignalingClient.webSocket !== webSocket) return
            this@RelaySignalingClient.webSocket = null
            isOpen = false
            isConnecting = false
            listener?.onDisconnected(reason.ifBlank { null })
            // 非主动关闭（如 relay 重启/NAT 断开）自动退避重连。
            if (code != NORMAL_CLOSURE) scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (this@RelaySignalingClient.webSocket !== webSocket) return
            if (response?.code == 429) {
                BillingHttp.noteRateLimited(
                    BillingHttp.parseRetryAfterSeconds(
                        null,
                        response.header("Retry-After"),
                    ),
                )
            }
            this@RelaySignalingClient.webSocket = null
            isOpen = false
            isConnecting = false
            listener?.onError(t)
            listener?.onDisconnected(t.message)
            scheduleReconnect()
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
        // 任务 E 直推字段（旧 relay 不带，全部可空兼容）。
        val command: kotlinx.serialization.json.JsonElement? = null,
        val grantPayload: String? = null,
        val peerStopPayload: String? = null,
        val receiptStatus: String? = null,
        val receiptDetail: String? = null,
        val serverReceivedAt: Long? = null,
    )

    companion object {
        private const val NORMAL_CLOSURE = 1000
        private val SYSTEM_TYPES = setOf("welcome", "join", "leave")

        /**
         * 全进程共享一个 OkHttpClient（任务 E）：presence 长连接
         * 与每对方一条信令连接共用连接池/调度线程，不再每建
         * 一条连接就新起一套池子；隧道下连接复用也少握手。
         */
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                // WebSocket 心跳：中继与 NAT 都需要保活（阶段 F：25s→20s）。
                .pingInterval(SpeedPolicy.WS_PING_SECONDS, TimeUnit.SECONDS)
                .connectTimeout(SpeedPolicy.HTTP_CONNECT_SECONDS, TimeUnit.SECONDS)
                .build()
        }

        private fun defaultClient(): OkHttpClient = sharedClient
    }
}
