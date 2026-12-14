package app.paralino.android.interop.borrowed

import android.content.Context
import app.paralino.android.interop.ServerConfig
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.coroutines.resume

/**
 * 群事件信箱接收器（自研）：轮询 + WebSocket 双通道。
 *
 * - 轮询：每 60 秒把每个群组的未读事件按游标拉回来；启动时先
 *   立即拉一轮，离线期间的 SOS / 到达在打开应用后补收。
 * - WebSocket：连既有信令通道（房间名固定为 group-mailbox，
 *   设备令牌鉴权），收到 type 为 group.event 的最小提示后立即
 *   拉对应群组，不等下一轮轮询；断线退避重连。
 * - 防重复弹：拉到的事件先过 BorrowedStore 已见集合，第一次见
 *   才弹通知并存入「家人动态」；随后回已读回执并推进游标。
 *   回执失败时游标不推进，下一轮重拉靠已见集合防重复弹、
 *   再重试回执。
 * - 发件箱：同一轮顺带把本机待投递事件发到全部群组信箱，
 *   至少一个群组确认收下即标记已投递；没群组/没网时留在
 *   发件箱，下一轮自动重试。
 *
 * 生命周期：[start] 幂等，进程内只跑一份；不做前台服务常驻，
 * 进程被杀后靠下次打开应用时补收（事件在信箱里保留到过期）。
 */
object GroupEventReceiver {

    private const val POLL_INTERVAL_MS = 60_000L
    private const val WS_ROOM = "group-mailbox"
    private const val MAX_PAGES_PER_PULL = 10

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var started = false

    /** 启动轮询与 WS 提示（重复调用无副作用）。 */
    fun start(context: Context) {
        if (started) return
        started = true
        val appContext = context.applicationContext
        scope.launch {
            while (true) {
                runCatching { syncOnce(appContext) }
                delay(POLL_INTERVAL_MS)
            }
        }
        scope.launch { wsLoop(appContext) }
    }

    /**
     * 立即同步一轮：先投递发件箱，再拉全部群组未读。
     * 返回本轮新收到的家人事件条数（供界面刷新与提示）。
     */
    suspend fun syncOnce(context: Context): Int = mutex.withLock {
        val appContext = context.applicationContext
        val client = GroupEventClient(appContext)
        val store = BorrowedStore(appContext)
        flushOutboxLocked(client, store)
        pullAllLocked(appContext, client, store)
    }

    /** 只投递发件箱（SOS / 到达刚发出时立即调用，不等轮询）。 */
    suspend fun flushOutbox(context: Context): Int = mutex.withLock {
        val appContext = context.applicationContext
        flushOutboxLocked(GroupEventClient(appContext), BorrowedStore(appContext))
    }

    // ------------------------------------------------------------ 发件箱

    /** 返回本轮成功投递的事件条数。 */
    private suspend fun flushOutboxLocked(
        client: GroupEventClient,
        store: BorrowedStore,
    ): Int {
        val pending = store.pendingEvents()
        if (pending.isEmpty()) return 0
        val groups = when (val r = client.listGroups()) {
            is GroupEventResult.Success -> r.data
            is GroupEventResult.Failed -> return 0
        }
        if (groups.isEmpty()) return 0
        var delivered = 0
        for (event in pending) {
            var accepted = false
            for (group in groups) {
                val result = client.send(group.groupId, event)
                if (result is GroupEventResult.Success) accepted = true
            }
            if (accepted) {
                store.markDelivered(event.id)
                delivered += 1
            }
        }
        return delivered
    }

    // ------------------------------------------------------------ 拉取

    private suspend fun pullAllLocked(
        context: Context,
        client: GroupEventClient,
        store: BorrowedStore,
    ): Int {
        val groups = when (val r = client.listGroups()) {
            is GroupEventResult.Success -> r.data
            is GroupEventResult.Failed -> return 0
        }
        var received = 0
        for (group in groups) {
            received += pullGroupLocked(context, client, store, group.groupId)
        }
        return received
    }

    private suspend fun pullGroupLocked(
        context: Context,
        client: GroupEventClient,
        store: BorrowedStore,
        groupId: String,
    ): Int {
        var received = 0
        var cursor = store.groupCursor(groupId)
        repeat(MAX_PAGES_PER_PULL) {
            val page = when (val r = client.pull(groupId, cursor)) {
                is GroupEventResult.Success -> r.data
                is GroupEventResult.Failed -> return received
            }
            for (event in page.events) {
                if (event.senderDeviceId == client.myDeviceId()) continue
                if (store.markSeen(groupId, event.eventId)) {
                    store.appendReceived(event.toBorrowedEvent())
                    BorrowedNotifier.notifyReceived(context, event)
                    received += 1
                }
            }
            // 先回执再推进游标：回执失败就不推进，下一轮重拉重试
            // （已见集合保证不重复弹通知）。
            val acked = client.ack(groupId, page.events.map { it.eventId })
            if (acked is GroupEventResult.Failed) return received
            if (page.nextCursor != cursor) {
                store.saveGroupCursor(groupId, page.nextCursor)
                cursor = page.nextCursor
            }
            if (!page.hasMore) return received
        }
        return received
    }

    // ------------------------------------------------------------ WS 提示

    private suspend fun wsLoop(context: Context) {
        var backoffMs = 5_000L
        while (true) {
            val connected = runCatching { wsOnce(context) }.getOrDefault(false)
            if (connected) backoffMs = 5_000L
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
        }
    }

    /** 连一次 WS 直到断开；返回是否成功打开过。 */
    private suspend fun wsOnce(context: Context): Boolean {
        val base = ServerConfig.webSocketBaseUrl()
        if (base.isBlank()) return false
        val client = GroupEventClient(context)
        val token = when (val r = client.deviceToken()) {
            is GroupEventResult.Success -> r.data
            is GroupEventResult.Failed -> return false
        }
        val deviceId = runCatching { client.myDeviceId() }.getOrNull()
            ?: return false
        val url = base + "/ws?room=" + enc(WS_ROOM) + "&device=" + enc(deviceId)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .build()
        val okHttp = OkHttpClient.Builder()
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
        var opened = false
        suspendCancellableCoroutine<Unit> { continuation ->
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened = true
                    // 连上先补拉一轮：断线期间的事件靠游标补收。
                    scope.launch { runCatching { syncOnce(context) } }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val groupId = parseHintGroupId(text) ?: return
                    scope.launch {
                        mutex.withLock {
                            runCatching {
                                pullGroupLocked(
                                    context,
                                    GroupEventClient(context),
                                    BorrowedStore(context),
                                    groupId,
                                )
                            }
                        }
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onFailure(
                    webSocket: WebSocket,
                    t: Throwable,
                    response: Response?,
                ) {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
            val socket = okHttp.newWebSocket(request, listener)
            continuation.invokeOnCancellation { socket.cancel() }
        }
        return opened
    }

    /** 只认 type 为 group.event 的提示，取 groupId；其余消息忽略。 */
    private fun parseHintGroupId(text: String): String? {
        val obj = runCatching {
            json.parseToJsonElement(text) as? JsonObject
        }.getOrNull() ?: return null
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
        if (type != "group.event") return null
        return (obj["groupId"] as? JsonPrimitive)?.contentOrNull
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
