package app.paralino.android.interop.borrowed

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.group.OwnGroup
import java.net.URLEncoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * 群事件信箱客户端（自研，接自有 relay）：SOS / 到达 / 离开事件
 * 跨机投递。服务器契约（字段以 relay server.js 为准）：
 * - 发送：POST 群事件接口，body 含 eventId、groupId、kind
 *   （sos / arrived / left / fence_enter）、placeName、batteryPercent、
 *   createdAt；坐标只允许 SOS 带，到达/离开带坐标会被服务器拒绝。
 *   同一 eventId 重发是幂等的（发件箱重试不重复报警），同一
 *   eventId 可发到多个群组（每个群组各一份）。
 * - 拉取：GET 群事件列表，参数 groupId 与 since 游标；只返回未读
 *   （未回执）的他人事件，响应带 nextCursor 与 hasMore。
 * - 已读：POST 已读回执接口，body 含 groupId 与 eventIds 数组；
 *   幂等，重复回执不报错。
 * - 实时提示：既有信令 WebSocket 会收到 type 为 group.event 的
 *   最小提示（只有 eventId 与 groupId），收到后走拉取拿本体；
 *   离线时事件留在信箱里，下次拉取补收（SOS 存 24 小时，
 *   到达/离开存 7 天，过期自动删）。
 *
 * 鉴权与群组客户端一致：设备令牌 Bearer，发送方由服务器按令牌
 * 盖章，本机不能冒充其他成员。载荷最小化：到达/离开只带地点名
 * 与电量，不带坐标；SOS 坐标只在用户二次确认后才上送。
 * 所有失败映射为中文 [GroupEventResult.Failed]，不抛给 UI。
 */

/** 一条从信箱拉到的家人事件（他人发出）。 */
data class ReceivedGroupEvent(
    val eventId: String,
    val seq: Long,
    val groupId: String,
    val kind: BorrowedEventKind,
    val senderDeviceId: String,
    val senderDisplayName: String?,
    val placeName: String?,
    val lat: Double?,
    val lng: Double?,
    val accuracyMeters: Float?,
    val batteryPercent: Int?,
    val createdAtMs: Long,
) {
    /** 来源成员显示名：没设昵称时用「家人」，不展示 deviceId。 */
    val senderName: String
        get() = senderDisplayName?.takeIf { it.isNotBlank() } ?: "家人"

    fun toBorrowedEvent(): BorrowedEvent = BorrowedEvent(
        id = eventId,
        kind = kind,
        placeName = placeName,
        lat = lat,
        lng = lng,
        accuracyMeters = accuracyMeters,
        batteryPercent = batteryPercent,
        createdAtMs = createdAtMs,
        delivered = true,
        senderDeviceId = senderDeviceId,
        senderDisplayName = senderDisplayName,
        groupId = groupId,
    )
}

/** 一页拉取结果：事件 + 下一页游标。 */
data class GroupEventPage(
    val events: List<ReceivedGroupEvent>,
    val nextCursor: Long,
    val hasMore: Boolean,
)

sealed interface GroupEventResult<out T> {
    data class Success<T>(val data: T) : GroupEventResult<T>
    data class Failed(val message: String) : GroupEventResult<Nothing>
}

class GroupEventClient(context: Context) {
    private val appContext = context.applicationContext
    private val groupClient: GroupClient = ServerConfig.groupClient(appContext)

    fun myDeviceId(): String = groupClient.myDeviceId()

    /** 本机设备令牌（信箱 WebSocket 提示连接鉴权用，只在内存）。 */
    suspend fun deviceToken(): GroupEventResult<String> =
        when (val r = groupClient.deviceToken()) {
            is GroupResult.Success -> GroupEventResult.Success(r.data)
            is GroupResult.Failed -> GroupEventResult.Failed(r.message)
        }

    suspend fun listGroups(): GroupEventResult<List<OwnGroup>> =
        when (val r = groupClient.listGroups()) {
            is GroupResult.Success -> GroupEventResult.Success(r.data)
            is GroupResult.Failed -> GroupEventResult.Failed(r.message)
        }

    /**
     * 把一条本机事件投递到指定群组的信箱。
     * 成功返回 true（含服务器判定为重复投递的幂等成功）。
     */
    suspend fun send(groupId: String, event: BorrowedEvent): GroupEventResult<Boolean> =
        request { http ->
            val body = buildJsonObject {
                put("eventId", event.id)
                put("groupId", groupId)
                put("kind", event.kind.toWire())
                event.placeName?.takeIf { it.isNotBlank() }?.let {
                    put("placeName", it.take(64))
                }
                // 坐标只随 SOS 上送（用户已二次确认）；到达/离开不带。
                if (event.kind == BorrowedEventKind.SOS) {
                    if (event.lat != null && event.lng != null) {
                        put("lat", event.lat)
                        put("lng", event.lng)
                        event.accuracyMeters?.takeIf { it > 0f }?.let {
                            put("accuracyMeters", it.toDouble())
                        }
                    }
                }
                event.batteryPercent?.takeIf { it in 0..100 }?.let {
                    put("batteryPercent", it)
                }
                put("createdAt", event.createdAtMs)
            }
            http.postJson("/group/event", body)
            true
        }

    /** 拉取某群组游标之后的未读事件（一页）。 */
    suspend fun pull(groupId: String, sinceCursor: Long): GroupEventResult<GroupEventPage> =
        request { http ->
            val path = "/group/events?groupId=${enc(groupId)}" +
                "&since=${sinceCursor.coerceAtLeast(0L)}&limit=50"
            val obj = http.getJson(path)
            val events = (obj["events"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.let { e -> parseEvent(e, groupId) } }
            GroupEventPage(
                events = events,
                nextCursor = obj.longOrNull("nextCursor") ?: sinceCursor,
                hasMore = (obj["hasMore"] as? JsonPrimitive)?.content == "true",
            )
        }

    /** 已读回执（批量，幂等）：回执后服务器不再把这些算未读。 */
    suspend fun ack(groupId: String, eventIds: List<String>): GroupEventResult<Boolean> {
        if (eventIds.isEmpty()) return GroupEventResult.Success(true)
        return request { http ->
            http.postJson(
                "/group/event/ack",
                buildJsonObject {
                    put("groupId", groupId)
                    put(
                        "eventIds",
                        kotlinx.serialization.json.JsonArray(
                            eventIds.take(100).map { JsonPrimitive(it) },
                        ),
                    )
                },
            )
            true
        }
    }

    // ------------------------------------------------------------ internals

    private suspend fun <T> request(
        block: suspend (BillingHttp) -> T,
    ): GroupEventResult<T> {
        val token = when (val r = groupClient.deviceToken()) {
            is GroupResult.Success -> r.data
            is GroupResult.Failed -> return GroupEventResult.Failed(r.message)
        }
        return try {
            GroupEventResult.Success(block(httpWith(token)))
        } catch (e: BillingApiException) {
            if (e.httpCode == 401) {
                val refreshed = when (val r = groupClient.refreshedDeviceToken()) {
                    is GroupResult.Success -> r.data
                    is GroupResult.Failed -> return GroupEventResult.Failed(r.message)
                }
                try {
                    GroupEventResult.Success(block(httpWith(refreshed)))
                } catch (e2: BillingApiException) {
                    GroupEventResult.Failed(mapError(e2))
                } catch (e2: Exception) {
                    GroupEventResult.Failed("请求失败，请检查网络后重试")
                }
            } else {
                GroupEventResult.Failed(mapError(e))
            }
        } catch (e: Exception) {
            GroupEventResult.Failed("请求失败，请检查网络后重试")
        }
    }

    private fun httpWith(token: String): BillingHttp = BillingHttp(
        ServerConfig.serverConfig(authTokenProvider = { token }),
    )

    private fun parseEvent(obj: JsonObject, groupId: String): ReceivedGroupEvent? {
        val eventId = obj.stringOrNull("eventId") ?: return null
        val kind = kindFromWire(obj.stringOrNull("kind")) ?: return null
        val senderDeviceId = obj.stringOrNull("senderDeviceId") ?: return null
        return ReceivedGroupEvent(
            eventId = eventId,
            seq = obj.longOrNull("seq") ?: 0L,
            groupId = obj.stringOrNull("groupId") ?: groupId,
            kind = kind,
            senderDeviceId = senderDeviceId,
            senderDisplayName = obj.stringOrNull("senderDisplayName"),
            placeName = obj.stringOrNull("placeName"),
            lat = (obj["lat"] as? JsonPrimitive)?.doubleOrNull,
            lng = (obj["lng"] as? JsonPrimitive)?.doubleOrNull,
            accuracyMeters = (obj["accuracyMeters"] as? JsonPrimitive)
                ?.doubleOrNull?.toFloat(),
            batteryPercent = (obj["batteryPercent"] as? JsonPrimitive)?.intOrNull,
            createdAtMs = obj.longOrNull("createdAt")
                ?: obj.longOrNull("receivedAt")
                ?: System.currentTimeMillis(),
        )
    }

    private fun mapError(error: BillingApiException): String =
        when (error.serverCode) {
            "not_group_member" -> "你不在这个群组里了，事件没能投递"
            "group_not_found" -> "这个群组不存在了，事件没能投递"
            "rate_limited" -> "发送太频繁，请稍后再试"
            "group_event_mailbox_full" -> "群组信箱满了，请稍后再试"
            "network_error" -> "网络连接失败，事件留在本机发件箱，联网后自动重试"
            else -> when {
                error.httpCode == 401 -> "设备登录状态失效，请重试"
                error.httpCode == 429 -> "操作太频繁，请稍后再试"
                error.httpCode in 500..599 -> "服务器繁忙，事件留在发件箱稍后重试"
                else -> "投递失败，事件留在本机发件箱，稍后自动重试"
            }
        }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        fun BorrowedEventKind.toWire(): String = when (this) {
            BorrowedEventKind.SOS -> "sos"
            BorrowedEventKind.ARRIVED -> "arrived"
            BorrowedEventKind.FENCE_EXIT -> "left"
            BorrowedEventKind.FENCE_ENTER -> "fence_enter"
        }

        fun kindFromWire(wire: String?): BorrowedEventKind? = when (wire) {
            "sos" -> BorrowedEventKind.SOS
            "arrived" -> BorrowedEventKind.ARRIVED
            "left" -> BorrowedEventKind.FENCE_EXIT
            "fence_enter" -> BorrowedEventKind.FENCE_ENTER
            else -> null
        }
    }
}
