package app.paralino.android.interop.audit

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 中继审计客户端（对方操作痕迹）：
 * - 上报：本机对对方做的动作（查看/保存/停止/拒绝/保险库
 *   查看导出删除等）经 POST /audit/event 记到对方名下，对方
 *   在个人授权信息里可查，即使会话已结束/对方当时离线。
 *   上报只带功能/动作/结果/内容标识/简要说明，绝不带内容
 *   本身；失败进本机待发队列，下次上报/打开个人授权信息时
 *   补发（eventId 幂等，补发不重复记）。
 * - 拉取：GET /audit/mine 取对方对本机的痕迹，账号只回脱敏
 *   形（手机号尾号/打码邮箱）+ 设备尾号 + 对方昵称。
 * 身份由中继按设备令牌盖章，本机不能冒充他人上报。
 */
class PeerAuditClient(context: Context) {

    private val appContext = context.applicationContext
    private val groupClient = GroupClient(appContext)
    private val prefs = appContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val queueMutex = Mutex()

    /** 上报一条本机动作；失败入队待补发。永不抛错打断主流程。 */
    suspend fun report(entry: AuditEntry) {
        if (entry.peerDeviceId.isBlank()) return
        val payload = buildJsonObject {
            put("eventId", entry.id)
            put("targetDeviceId", entry.peerDeviceId)
            put("scope", entry.scope.wireName)
            put("action", entry.action.name)
            put(
                "result",
                AuditTrail.sanitizeResult(
                    entry.result, entry.action, entry.detail,
                ),
            )
            put(
                "contentRef",
                AuditTrail.sanitizeText(
                    entry.contentRef, maxLen = 120, stripPath = true,
                ),
            )
            put("detail", AuditTrail.sanitizeText(entry.detail))
            put("clientAt", entry.timestamp)
        }
        if (!post(payload)) enqueue(payload.toString())
    }

    /** 补发待发队列（打开个人授权信息/新上报前调用）。 */
    suspend fun flushQueue() {
        val queued = queueMutex.withLock { loadQueue() }
        if (queued.isEmpty()) return
        val remaining = mutableListOf<String>()
        for (item in queued) {
            val payload = runCatching {
                json.decodeFromString<JsonObject>(item)
            }.getOrNull()
            if (payload == null || !post(payload)) {
                if (payload != null) remaining.add(item)
            }
        }
        queueMutex.withLock { saveQueue(remaining) }
    }

    /** 拉取对方对本机的痕迹；失败返回 null（展示层明示拉不到）。 */
    suspend fun fetchMine(limit: Int = 200): List<AuditDisplayEntry>? {
        val token = when (val r = groupClient.deviceToken()) {
            is GroupResult.Success -> r.data
            is GroupResult.Failed -> return null
        }
        val http = BillingHttp(
            ServerConfig.serverConfig(authTokenProvider = { token }),
        )
        val response = runCatching {
            http.getJson("/audit/mine?limit=${limit.coerceIn(1, 500)}")
        }.getOrNull() ?: return null
        val events = response["events"] as? JsonArray ?: return null
        return events.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val action = runCatching {
                AuditAction.valueOf(obj.string("action") ?: "")
            }.getOrNull() ?: return@mapNotNull null
            AuditDisplayEntry(
                id = obj.string("eventId") ?: return@mapNotNull null,
                timestamp = obj.long("clientAt")
                    ?: obj.long("at")
                    ?: return@mapNotNull null,
                peerDeviceId = obj.string("actorDeviceId") ?: "",
                peerAccountId = obj.string("actorAccountId") ?: "",
                peerDisplayName = obj.string("actorDisplayName") ?: "",
                peerAccountMasked = AuditTrail.sanitizeAccountMasked(
                    obj.string("actorAccountMasked") ?: "",
                ),
                scopeWire = obj.string("scope") ?: return@mapNotNull null,
                action = action,
                result = AuditTrail.sanitizeResult(
                    obj.string("result") ?: "", action,
                    obj.string("detail") ?: "",
                ),
                contentRef = obj.string("contentRef") ?: "",
                detail = obj.string("detail") ?: "",
                actor = AuditTrail.ACTOR_PEER,
                source = "relay",
            )
        }
    }

    private suspend fun post(payload: JsonObject): Boolean {
        val token = when (val r = groupClient.deviceToken()) {
            is GroupResult.Success -> r.data
            is GroupResult.Failed -> return false
        }
        val http = BillingHttp(
            ServerConfig.serverConfig(authTokenProvider = { token }),
        )
        return runCatching {
            http.postJson("/audit/event", payload)
            true
        }.getOrDefault(false)
    }

    private suspend fun enqueue(item: String) {
        queueMutex.withLock {
            val queue = loadQueue().toMutableList()
            if (item !in queue) queue.add(item)
            // 队列封顶：只留最近 200 条，旧的丢弃（本机审计仍在）。
            saveQueue(queue.takeLast(MAX_QUEUE))
        }
    }

    private fun loadQueue(): List<String> = runCatching {
        json.decodeFromString<List<String>>(
            prefs.getString(KEY_QUEUE, "[]") ?: "[]",
        )
    }.getOrDefault(emptyList())

    private fun saveQueue(queue: List<String>) {
        prefs.edit()
            .putString(KEY_QUEUE, json.encodeToString(queue))
            .apply()
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content
            ?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull()
            ?.takeIf { it > 0 }

    companion object {
        private const val PREFS_NAME = "interop_peer_audit"
        private const val KEY_QUEUE = "pending_reports"
        private const val MAX_QUEUE = 200
    }
}

/**
 * 全局上报入口：各审计写入点（会话/保险库）只调 [report]，
 * 不关心网络。须先 [init]（会话管理器 start / 个人授权信息
 * 打开时）；未 init 时静默跳过，本机审计照常落盘。
 */
object PeerAuditReporter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var client: PeerAuditClient? = null

    fun init(context: Context) {
        if (client == null) {
            client = PeerAuditClient(context.applicationContext)
        }
    }

    /** 上报本机对对方的动作（entry.peerDeviceId 为对方设备）。 */
    fun report(entry: AuditEntry) {
        val c = client ?: return
        scope.launch {
            runCatching {
                c.flushQueue()
                c.report(entry)
            }
        }
    }

    fun clientOrNull(): PeerAuditClient? = client
}
