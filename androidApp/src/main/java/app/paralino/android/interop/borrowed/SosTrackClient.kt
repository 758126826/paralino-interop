package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.group.GroupClient
import android.util.Base64
import app.paralino.android.interop.crypto.E2eEnvelope
import app.paralino.android.interop.crypto.E2eLocalStore
import app.paralino.android.interop.group.GroupResult
import java.net.URLEncoder
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Request

/**
 * SOS 轨迹拉取（接收方，relay 定版契约）：
 *   GET /group/sos/track?groupId=<群>&sosId=<sosId>&since=<游标>&limit=200
 *   鉴权：设备令牌 Bearer。groupId 必填（relay 做群成员校验，
 *   缺了直接 400），sosId 与 SOS 事件 id 相同。
 *   响应：{ points:[{seq,clientPointId,lat,lng,accuracyMeters,
 *   batteryPercent,speedMps,headingDeg,capturedAt,receivedAt}],
 *   nextCursor, latestSeq, status(active/ended), hasMore,
 *   senderDisplayName, ... }。解析以定版字段为主、保留别名
 *   容错（旧响应形态不崩）。
 *
 * 游标口径（防漏点铁律）：优先服务器 nextCursor；没有就用
 * 本页最大 seq；都没有保持 since 不变靠本机去重——绝不拿
 * 时间戳冒充 seq 游标。
 *
 * 坐标 WGS-84，上图/导航转 GCJ-02。失败映射中文
 * [GroupEventResult.Failed]，界面保留事件自带位置。
 */

/** 一个 SOS 轨迹点（对方求助期间上报）。 */
data class SosTrackPoint(
    val seq: Long? = null,
    val lat: Double,
    val lng: Double,
    val capturedAtMs: Long,
    val accuracyMeters: Float? = null,
    val batteryPercent: Int? = null,
    val speedMps: Float? = null,
) {
    fun isValid(): Boolean =
        lat.isFinite() && lng.isFinite() &&
            lat in -90.0..90.0 && lng in -180.0..180.0 &&
            !(lat == 0.0 && lng == 0.0) && capturedAtMs > 0

    fun toTrackPoint(): TrackPoint = TrackPoint(
        lat = lat,
        lng = lng,
        capturedAtMs = capturedAtMs,
        accuracyMeters = accuracyMeters ?: 0f,
        speedMps = speedMps,
    )
}

/** 一页增量轨迹。 */
data class SosTrackPage(
    val points: List<SosTrackPoint>,
    /** 下一轮 since 游标（relay nextCursor）；null 时保持原游标。 */
    val nextAfter: Long?,
    /** 服务器状态原文（active/ended/...），没给为 null。 */
    val status: String?,
    /** 已结束/取消/过期：界面停轮询并明示。 */
    val ended: Boolean,
    val latestBatteryPercent: Int?,
    val senderDisplayName: String?,
    val hasMore: Boolean,
)

class SosTrackClient(context: Context) {
    private val appContext = context.applicationContext
    private val groupClient: GroupClient = ServerConfig.groupClient(appContext)
    // 共享普通 HTTP 客户端（连接/读写/整单超时齐全）：
    // 旧实现自建无超时配置的 OkHttpClient 且每实例一份。
    private val okHttp = BillingHttp.defaultClient()

    /**
     * 拉一页增量轨迹。[after] 是 since 游标，首轮 0，之后传
     * 上一页 nextAfter（= relay nextCursor）。[groupId] 必填，
     * 缺失直接中文失败不发请求。401 刷新令牌重试一次。
     */
    suspend fun fetchTrack(
        sosId: String,
        after: Long,
        groupId: String? = null,
    ): GroupEventResult<SosTrackPage> {
        if (sosId.isBlank()) return GroupEventResult.Failed(L10n.t("SOS 编号为空"))
        if (groupId.isNullOrBlank()) {
            return GroupEventResult.Failed(L10n.t("缺少群组信息，轨迹暂时拉不到"))
        }
        val token = when (val r = groupClient.deviceToken()) {
            is GroupResult.Success -> r.data
            is GroupResult.Failed -> return GroupEventResult.Failed(r.message)
        }
        val first = fetchOnce(sosId, after, groupId, token)
        if (first !is FetchOutcome.Unauthorized) return first.toResult()
        val refreshed = when (val r = groupClient.refreshedDeviceToken()) {
            is GroupResult.Success -> r.data
            is GroupResult.Failed -> return GroupEventResult.Failed(r.message)
        }
        return fetchOnce(sosId, after, groupId, refreshed).toResult()
    }

    private sealed interface FetchOutcome {
        data class Ok(val page: SosTrackPage) : FetchOutcome
        data class Failed(val message: String) : FetchOutcome
        data object Unauthorized : FetchOutcome

        fun toResult(): GroupEventResult<SosTrackPage> = when (this) {
            is Ok -> GroupEventResult.Success(page)
            is Failed -> GroupEventResult.Failed(message)
            Unauthorized -> GroupEventResult.Failed(L10n.t("设备登录状态失效，请重试"))
        }
    }

    private suspend fun fetchOnce(
        sosId: String,
        after: Long,
        groupId: String?,
        token: String,
    ): FetchOutcome = withContext(Dispatchers.IO) {
        val base = runCatching { ServerConfig.requireBaseUrl() }
            .getOrElse {
                return@withContext FetchOutcome.Failed(L10n.t("服务器地址还没配置好"))
            }
        // 定版参数：groupId + sosId + since 游标 + limit。
        val url = base + "/group/sos/track?groupId=" + enc(groupId.orEmpty()) +
            "&sosId=" + enc(sosId) +
            "&since=" + after.coerceAtLeast(0L) +
            "&limit=200"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $token")
            .build()
        try {
            okHttp.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                when {
                    response.code == 401 -> FetchOutcome.Unauthorized
                    response.code == 404 -> FetchOutcome.Failed(
                        L10n.t("服务器还没有这条 SOS 的轨迹") +
                            L10n.t("（对方可能还没开始上报位置）"),
                    )
                    response.code == 403 -> FetchOutcome.Failed(
                        L10n.t("你不在这个 SOS 所在的群组里，看不到轨迹"),
                    )
                    response.code == 429 -> {
                        BillingHttp.noteRateLimited(
                            BillingHttp.parseRetryAfterSeconds(
                                null,
                                response.header("Retry-After"),
                            ),
                        )
                        FetchOutcome.Failed(
                            L10n.t("轨迹拉得太频繁，稍后自动重试"),
                        )
                    }
                    !response.isSuccessful -> FetchOutcome.Failed(
                        L10n.tp(L10n.t("轨迹暂时拉不到（服务器 "), (response.code), L10n.t("），稍后自动重试")),
                    )
                    else -> {
                        // 第71阶段：密文点先在本机用 SOS 会话钥
                        // 解密成明文点 JSON 再走原解析；解不开的
                        // 点丢弃（不编造坐标），游标照常推进。
                        val page = SosTrackParser.parse(
                            decryptTrackPoints(text, sosId),
                        )
                        if (page == null) {
                            FetchOutcome.Failed(L10n.t("轨迹数据看不懂，稍后自动重试"))
                        } else {
                            FetchOutcome.Ok(page)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            FetchOutcome.Failed(L10n.t("网络连接失败，轨迹稍后自动重试"))
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    /**
     * 把响应里带 ciphertext 的点解密合并回明文字段。没有会话
     * 钥（明文 SOS/还没收到事件信封）时原样返回，解析器会丢
     * 掉无坐标的密文点，下一轮事件到达存钥后再拉。
     */
    private fun decryptTrackPoints(text: String, sosId: String): String {
        val key = E2eLocalStore(appContext).sosSessionKey(sosId)
            ?: return text
        return runCatching {
            val root = Json.parseToJsonElement(text) as? JsonObject
                ?: return text
            val points = root["points"] as? JsonArray ?: return text
            val decrypted = points.map { element ->
                val obj = element as? JsonObject ?: return@map element
                val ciphertext = (obj["ciphertext"] as? JsonPrimitive)
                    ?.contentOrNull ?: return@map element
                val pointId = (obj["clientPointId"] as? JsonPrimitive)
                    ?.contentOrNull ?: return@map element
                val plain = E2eEnvelope.decryptWithKey(
                    key,
                    Base64.decode(ciphertext, Base64.NO_WRAP),
                    "sos-track\n$sosId\n$pointId",
                ) ?: return@map element
                val fields = Json.parseToJsonElement(
                    String(plain, Charsets.UTF_8),
                ) as? JsonObject ?: return@map element
                JsonObject(obj + fields)
            }
            JsonObject(root + ("points" to JsonArray(decrypted))).toString()
        }.getOrDefault(text)
    }
}

/** 纯解析（无 Android 依赖，可 JVM 单测锁定容错口径）。 */
object SosTrackParser {

    private val json = Json { ignoreUnknownKeys = true }

    private val POINT_ARRAY_KEYS = listOf(
        "points", "track", "items", "locations", "records", "list",
    )
    private val WRAPPER_KEYS = listOf("data", "result", "sos", "payload")
    private val ENDED_STATUSES = setOf(
        "ended", "cancelled", "canceled", "resolved", "closed",
        "finished", "stopped", "expired", "done",
    )

    fun parse(text: String): SosTrackPage? {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull()
            ?: return null
        return parseElement(root)
    }

    fun parseElement(root: JsonElement): SosTrackPage? {
        val (pointsArray, meta) = locatePoints(root) ?: return null
        val points = pointsArray
            .mapNotNull { (it as? JsonObject)?.let(::parsePoint) }
            .filter { it.isValid() }
            .sortedWith(compareBy({ it.capturedAtMs }, { it.seq ?: 0L }))
        val status = meta?.firstString("status", "state", "sosStatus")
        val ended = (status?.lowercase()?.let { it in ENDED_STATUSES } == true) ||
            meta?.firstBoolean("ended", "isEnded") == true ||
            meta?.firstBoolean("active", "isActive") == false
        val nextAfter = meta?.firstLong(
            "nextCursor", "nextAfter", "lastSeq", "maxSeq", "cursor",
        ) ?: points.mapNotNull { it.seq }.maxOrNull()
        return SosTrackPage(
            points = points,
            nextAfter = nextAfter,
            status = status,
            ended = ended,
            latestBatteryPercent = meta?.batteryPercent()
                ?: points.lastOrNull()?.batteryPercent,
            senderDisplayName = meta?.firstString(
                "senderDisplayName", "senderName", "displayName", "name",
            )?.takeIf { it.isNotBlank() },
            hasMore = meta?.firstBoolean("hasMore", "more") == true,
        )
    }

    /**
     * 合并增量点：按 seq 去重（没 seq 按 时间+坐标 去重），
     * 时间排序，封顶保留最新 [MAX_POINTS] 个防无限增长。
     */
    fun mergePoints(
        existing: List<SosTrackPoint>,
        incoming: List<SosTrackPoint>,
    ): List<SosTrackPoint> {
        if (incoming.isEmpty()) return existing
        val byKey = LinkedHashMap<String, SosTrackPoint>()
        for (point in existing + incoming) {
            if (!point.isValid()) continue
            val key = point.seq?.let { "seq:$it" }
                ?: "ts:${point.capturedAtMs}:${point.lat}:${point.lng}"
            byKey[key] = point
        }
        return byKey.values
            .sortedWith(compareBy({ it.capturedAtMs }, { it.seq ?: 0L }))
            .takeLast(MAX_POINTS)
    }

    const val MAX_POINTS = 2_000

    // ------------------------------------------------------------ internals

    /** 找到点数组与元信息对象（状态/游标所在层）。 */
    private fun locatePoints(
        root: JsonElement,
    ): Pair<JsonArray, JsonObject?>? {
        if (root is JsonArray) return root to null
        val obj = root as? JsonObject ?: return null
        for (key in POINT_ARRAY_KEYS) {
            (obj[key] as? JsonArray)?.let { return it to obj }
        }
        (obj["data"] as? JsonArray)?.let { return it to obj }
        for (key in WRAPPER_KEYS) {
            val inner = obj[key] as? JsonObject ?: continue
            // 内层元信息优先，外层补缺（状态/游标可能在任一层）。
            val located = locatePoints(inner) ?: continue
            val mergedMeta = JsonObject(
                obj.filterKeys { it !in WRAPPER_KEYS } +
                    (located.second ?: emptyMap<String, JsonElement>()),
            )
            return located.first to mergedMeta
        }
        // 没有点数组但有状态（如刚结束、还没上报）：认作空页，
        // 让界面能显示「已结束」而不是报错重试。
        if (obj.firstString("status", "state", "sosStatus") != null ||
            obj.firstBoolean("ended", "active", "isActive") != null
        ) {
            return JsonArray(emptyList()) to obj
        }
        return null
    }

    private fun parsePoint(obj: JsonObject): SosTrackPoint? {
        val lat = obj.firstDouble("lat", "latitude") ?: return null
        val lng = obj.firstDouble("lng", "lon", "longitude") ?: return null
        val capturedAtMs = obj.firstTimestampMs(
            "capturedAtMs", "capturedAt", "createdAt", "timestamp",
            "time", "ts", "at", "recordedAt", "receivedAt",
        ) ?: return null
        return SosTrackPoint(
            seq = obj.firstLong("seq", "cursor", "offset"),
            lat = lat,
            lng = lng,
            capturedAtMs = capturedAtMs,
            accuracyMeters = obj.firstDouble("accuracyMeters", "accuracy")
                ?.takeIf { it > 0.0 }?.toFloat(),
            batteryPercent = obj.batteryPercent(),
            speedMps = obj.firstDouble("speedMps", "speed")
                ?.takeIf { it >= 0.0 }?.toFloat(),
        )
    }

    /** 电量：0-100 整数，或 batteryLevel 的 0-1 小数。 */
    private fun JsonObject.batteryPercent(): Int? {
        firstDouble("batteryPercent", "battery")?.let { value ->
            if (value in 0.0..100.0) return value.toInt()
        }
        firstDouble("batteryLevel")?.let { value ->
            return when {
                value in 0.0..1.0 -> (value * 100).toInt()
                value in 0.0..100.0 -> value.toInt()
                else -> null
            }
        }
        return null
    }

    private fun JsonObject.firstString(vararg keys: String): String? {
        for (key in keys) {
            (this[key] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun JsonObject.firstBoolean(vararg keys: String): Boolean? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.booleanOrNull?.let { return it }
            when (primitive.contentOrNull?.lowercase()) {
                "true" -> return true
                "false" -> return false
            }
        }
        return null
    }

    private fun JsonObject.firstDouble(vararg keys: String): Double? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.doubleOrNull?.let { return it }
            primitive.contentOrNull?.toDoubleOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.firstLong(vararg keys: String): Long? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.longOrNull?.let { return it }
            primitive.contentOrNull?.toLongOrNull()?.let { return it }
            primitive.doubleOrNull?.let { return it.toLong() }
        }
        return null
    }

    /** 时间戳：毫秒 / 秒（<2001 年的毫秒值按秒算）/ ISO 字符串。 */
    private fun JsonObject.firstTimestampMs(vararg keys: String): Long? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            val numeric = primitive.doubleOrNull
                ?: primitive.contentOrNull?.toDoubleOrNull()
            if (numeric != null && numeric > 0) {
                return if (numeric < 1_000_000_000_000.0) {
                    (numeric * 1000).toLong()
                } else {
                    numeric.toLong()
                }
            }
            val text = primitive.contentOrNull?.takeIf { it.isNotBlank() }
                ?: continue
            runCatching { Instant.parse(text).toEpochMilli() }
                .getOrNull()?.let { return it }
            runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }
                .getOrNull()?.let { return it }
        }
        return null
    }
}
