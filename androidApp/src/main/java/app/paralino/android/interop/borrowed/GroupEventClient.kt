package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import android.util.Base64
import app.paralino.android.interop.crypto.DeviceEncryptionKey
import app.paralino.android.interop.crypto.E2eEnvelope
import app.paralino.android.interop.crypto.E2eLocalStore
import app.paralino.android.interop.group.OwnGroup
import java.net.URLEncoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * 群事件信箱客户端（自研，接自有 relay 定版契约）：SOS / 到达 /
 * 离开事件跨机投递。
 * - 发送：POST /group/event，省略 groupId = relay 默认扇出
 *   全部已加入群组；带 groupId = 只投这一个指定群组（用户在
 *   「安全与轨迹」选的上传目标，见 BorrowedEvent.targetGroupId）。
 *   body 含 eventId、kind（sos / arrived /
 *   left / fence_enter）、placeName、batteryPercent、createdAt；
 *   坐标与 sosId 只允许 SOS 带。响应 deliveries[] 逐群确认、
 *   recipientCount（去重收件人数，0 = 群里只有自己，不许
 *   显示已投递）、noRecipients、persisted（SOS 同步落盘）。
 *   同一 eventId 重发幂等，内容不同会被 relay 409 拒绝。
 *   没加入任何群组时 relay 422 no_group_membership。
 * - 拉取：GET /group/events?groupId=&since=&includeUnread=1，
 *   各群独立游标；includeUnread 让未 ack 事件无视游标重投，
 *   ack 后停。响应 events/nextCursor/hasMore/unreadCount。
 * - 已读：POST /group/event/ack {groupId, eventIds}，幂等。
 * - SOS 轨迹：POST /group/sos/track {groupId, sosId, points}
 *   每批 1..50 点，点字段 lat/lng/capturedAt 必填，
 *   accuracyMeters/batteryPercent/speedMps/headingDeg 可选，
 *   clientPointId 稳定幂等键；SOS 还带 sosInfo 警方信息包
 *   （品牌型号/网络/充电等，relay 盖章脱敏账号/设备尾号并在
 *   拉取时回传，证据照片通道见 SosEvidenceClient）；
 *   GET /group/sos/track?groupId=
 *   &sosId=&since=&limit= 响应 points/nextCursor/status；
 *   结束 POST /group/sos/end {groupId, sosId, endedAt}。
 * - 实时提示：信令 WebSocket type=group.event 最小提示，
 *   收到后走拉取拿本体；离线事件留在信箱补收（SOS 24 小时，
 *   到达/离开 7 天）。
 *
 * 鉴权：设备令牌 Bearer，发送方由服务器按令牌盖章。载荷
 * 最小化：到达/离开只带地点名与电量；SOS 坐标只在用户
 * 二次确认后上送。失败映射中文 [GroupEventResult.Failed]。
 */

/** 一条从信箱拉到的家人事件（他人发出）。 */
data class ReceivedGroupEvent(
    val eventId: String,
    val seq: Long,
    val groupId: String,
    val kind: BorrowedEventKind,
    val senderDeviceId: String,
    val senderDisplayName: String?,
    /** 来源群名（relay 回执/拉取带，旧 relay 为 null）。 */
    val groupName: String? = null,
    val placeName: String?,
    val lat: Double?,
    val lng: Double?,
    val accuracyMeters: Float?,
    val batteryPercent: Int?,
    val createdAtMs: Long,
    /** SOS 事件才有：与轨迹点/结束通知相同的求助标识。 */
    val sosId: String? = null,
    /** SOS 事件才有：「警方信息包」信息（含 relay 盖章脱敏账号/设备尾号）。 */
    val sosInfo: SosInfo? = null,
) {
    /** 来源成员显示名：没设昵称时用「家人」，不展示 deviceId。 */
    val senderName: String
        get() = senderDisplayName?.takeIf { it.isNotBlank() } ?: L10n.t("家人")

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
        groupName = groupName,
        sosId = sosId,
        sosInfo = sosInfo,
    )
}

/** 一页拉取结果：事件 + 下一页游标。 */
data class GroupEventPage(
    val events: List<ReceivedGroupEvent>,
    val nextCursor: Long,
    val hasMore: Boolean,
)

/**
 * 一次扇出投递的 relay 回执（定版契约）：[deliveredGroupIds]
 * 是 deliveries 里确认收下的群组，[failedGroups] 是逐群失败
 * （groupId to relay 错误码），[recipientCount] 去重收件人数
 * （0 = 没人能收到，不算已投递），[noGroups] 表示没加入
 * 任何群组（422），[persisted] 是 SOS 同步落盘结果。
 */
data class EventDeliveryReport(
    val deliveredGroupIds: List<String>,
    /** 回执 deliveries 里的群名（与已确认群组对应），上传后明示群名用。 */
    val deliveredGroupNames: List<String> = emptyList(),
    val failedGroups: List<Pair<String, String>>,
    val recipientCount: Int?,
    val noRecipients: Boolean,
    val noGroups: Boolean = false,
    val persisted: Boolean? = null,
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
     * 把一条本机事件投递到它的目标群组：事件没指定群组时
     * 省略 groupId，relay 扇出全部已加入群组（默认全部）；
     * 指定了群组时带 groupId，只投该群、其它群收不到。
     * 回执解析 deliveries（含群名）/recipientCount/
     * noRecipients/persisted；recipientCount=0 时调用方不许
     * 标已投递。没加入任何群组（422）返回 noGroups 报告
     * 而非失败，供界面明示。
     */
    suspend fun sendEvent(
        event: BorrowedEvent,
    ): GroupEventResult<EventDeliveryReport> {
        // 第71阶段三层加密：目标群组每台设备都有加密公钥时，
        // 地点名/坐标/电量/sosInfo 在本机加密成信封上送，SOS
        // 另生成会话钥（随信封包裹给收件人，轨迹/照片共用）。
        // 任一设备没钥或成员表拉不到时暂发明文保投递——SOS
        // 绝不能因加密失败发不出去；relay 开 E2E 门禁后明文
        // 会被拒，须全员升级。信封按 eventId 缓存保幂等重试。
        val envelope = buildEventEnvelope(event)
        val result = request { http ->
            val body = if (envelope != null) {
                buildJsonObject {
                    put("eventId", event.id)
                    event.targetGroupId?.takeIf { it.isNotBlank() }?.let {
                        put("groupId", it)
                    }
                    put("kind", event.kind.toWire())
                    if (event.kind == BorrowedEventKind.SOS) {
                        event.sosId?.takeIf { it.isNotBlank() }?.let {
                            put("sosId", it)
                        }
                    }
                    put("ciphertext", envelope)
                    put("createdAt", event.createdAtMs)
                }
            } else buildJsonObject {
                put("eventId", event.id)
                // 指定群组才带 groupId（只投该群）；省略 =
                // relay 扇出全部已加入群组（默认全部）。
                event.targetGroupId?.takeIf { it.isNotBlank() }?.let {
                    put("groupId", it)
                }
                put("kind", event.kind.toWire())
                event.placeName?.takeIf { it.isNotBlank() }?.let {
                    put("placeName", it.take(64))
                }
                // 坐标与 sosId 只随 SOS 上送（用户已二次确认，
                // 同意开启实时轨迹同步）；到达/离开不带。
                if (event.kind == BorrowedEventKind.SOS) {
                    event.sosId?.takeIf { it.isNotBlank() }?.let {
                        put("sosId", it)
                    }
                    if (event.lat != null && event.lng != null) {
                        put("lat", event.lat)
                        put("lng", event.lng)
                        event.accuracyMeters?.takeIf { it > 0f }?.let {
                            put("accuracyMeters", it.toDouble())
                        }
                    }
                    // 警方信息包随 SOS 上送（品牌型号/网络/充电等，
                    // 见 SosInfo）；脱敏账号/设备尾号由 relay 盖章，
                    // 本机不回送。旧事件没 sosInfo 就不带。
                    event.sosInfo?.let { put("sosInfo", it.toWireJson()) }
                }
                event.batteryPercent?.takeIf { it in 0..100 }?.let {
                    put("batteryPercent", it)
                }
                put("createdAt", event.createdAtMs)
            }
            val response = http.postJson("/group/event", body)
            // 投递判定只认服务器回执：eventId 对不上不算确认，
            // 事件留在发件箱重试，绝不凭 HTTP 2xx 冒充已投递。
            if (response.stringOrNull("eventId") != event.id) {
                throw BillingApiException(
                    httpCode = -1,
                    serverCode = "bad_response",
                    message = L10n.t("服务器回执对不上，事件留在发件箱重试"),
                )
            }
            parseDeliveryReport(response)
        }
        // 422 no_group_membership：没加入任何群组，明示而非报错。
        if (result is GroupEventResult.Failed &&
            result.message == NO_GROUP_MESSAGE
        ) {
            return GroupEventResult.Success(
                EventDeliveryReport(
                    deliveredGroupIds = emptyList(),
                    failedGroups = emptyList(),
                    recipientCount = 0,
                    noRecipients = true,
                    noGroups = true,
                ),
            )
        }
        return result
    }

    /**
     * 生成事件 E2E 信封；条件不齐（旧版设备没加密钥/成员表
     * 拉不到/无收件人）返回 null 走明文兼容路径。
     */
    private suspend fun buildEventEnvelope(
        event: BorrowedEvent,
    ): String? = runCatching {
        val store = E2eLocalStore(appContext)
        store.cachedEnvelope("event:${event.id}")?.let { return@runCatching it }
        val groupIds = event.targetGroupId?.takeIf { it.isNotBlank() }
            ?.let { listOf(it) }
            ?: when (val r = groupClient.listGroups()) {
                is GroupResult.Success -> r.data.map { it.groupId }
                is GroupResult.Failed -> return@runCatching null
            }
        if (groupIds.isEmpty()) return@runCatching null
        val recipients = mutableListOf<E2eEnvelope.Recipient>()
        for (groupId in groupIds) {
            val members = when (val r = groupClient.members(groupId)) {
                is GroupResult.Success -> r.data
                is GroupResult.Failed -> return@runCatching null
            }
            for (member in members) {
                for (deviceId in member.deviceIds) {
                    val encKey = member.deviceEncPublicKeys[deviceId]
                        ?: if (deviceId == member.deviceId) {
                            member.encPublicKeyBase64
                        } else {
                            null
                        }
                        ?: return@runCatching null
                    recipients += E2eEnvelope.Recipient(deviceId, encKey)
                }
            }
        }
        if (recipients.isEmpty()) return@runCatching null
        // SOS 会话钥：已有（重发/补发）复用，没有才生成并落盘，
        // 轨迹点与证据照片随后用同一把钥加密。
        val sosId = event.sosId?.takeIf { it.isNotBlank() }
        val sosKey = if (event.kind == BorrowedEventKind.SOS &&
            sosId != null
        ) {
            store.sosSessionKey(sosId)
                ?: E2eEnvelope.randomContentKey().also {
                    store.putSosSessionKey(sosId, it)
                }
        } else {
            null
        }
        val plain = buildJsonObject {
            event.placeName?.takeIf { it.isNotBlank() }?.let {
                put("placeName", it.take(64))
            }
            if (event.kind == BorrowedEventKind.SOS) {
                if (event.lat != null && event.lng != null) {
                    put("lat", event.lat)
                    put("lng", event.lng)
                    event.accuracyMeters?.takeIf { it > 0f }?.let {
                        put("accuracyMeters", it.toDouble())
                    }
                }
                event.sosInfo?.let { put("sosInfo", it.toWireJson()) }
                sosKey?.let {
                    put(
                        "sosSessionKey",
                        Base64.encodeToString(it, Base64.NO_WRAP),
                    )
                }
            }
            event.batteryPercent?.takeIf { it in 0..100 }?.let {
                put("batteryPercent", it)
            }
        }
        E2eEnvelope.encrypt(
            plain = plain.toString().toByteArray(Charsets.UTF_8),
            recipients = recipients,
            context = "group-event\n${event.id}",
            contentKey = sosKey ?: E2eEnvelope.randomContentKey(),
        ).also { store.cacheEnvelope("event:${event.id}", it) }
    }.getOrNull()

    private fun parseDeliveryReport(
        response: JsonObject,
    ): EventDeliveryReport {
        val deliveries = (response["deliveries"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
        val confirmed = deliveries
            .filter { it.stringOrNull("error") == null }
        val delivered = confirmed.mapNotNull { it.stringOrNull("groupId") }
        // 群名优先认回执（服务器当时的群名），旧 relay 没给
        // 群名时调用方按本机群组列表映射 id 兜底。
        val deliveredNames = confirmed
            .mapNotNull { it.stringOrNull("groupName") }
            .filter { it.isNotBlank() }
            .distinct()
        val failed = deliveries.mapNotNull { delivery ->
            val groupId = delivery.stringOrNull("groupId")
                ?: return@mapNotNull null
            val error = delivery.stringOrNull("error")
                ?: return@mapNotNull null
            groupId to error
        }
        val recipientCount = response.longOrNull("recipientCount")
            ?.toInt()
        return EventDeliveryReport(
            deliveredGroupIds = delivered,
            deliveredGroupNames = deliveredNames,
            failedGroups = failed,
            recipientCount = recipientCount,
            noRecipients = (response["noRecipients"] as? JsonPrimitive)
                ?.content == "true" || recipientCount == 0,
            persisted = (response["persisted"] as? JsonPrimitive)
                ?.content?.toBooleanStrictOrNull(),
        )
    }

    /**
     * 批量上报 SOS 实时轨迹点到一个群组。成功返回服务器确认收下
     * 的点数（响应没给点数时按整批收下，见类注释的容错口径）。
     */
    suspend fun uploadSosTrack(
        groupId: String,
        sosId: String,
        points: List<TrackPoint>,
    ): GroupEventResult<Int> {
        if (points.isEmpty()) return GroupEventResult.Success(0)
        // relay 定版每批 1..50 点，超批整批 400；调用方分批，
        // 这里再截断兜底，确认数按实际送出批计算。
        val batch = points.take(MAX_TRACK_POINTS_PER_BATCH)
        // 第71阶段：有 SOS 会话钥就逐点加密（坐标等只在密文里，
        // capturedAt/clientPointId 是服务器去重/排序元数据）；
        // 没有钥（明文 SOS）保持旧明文点兼容。
        val sosKey = E2eLocalStore(appContext).sosSessionKey(sosId)
        return request { http ->
            val body = buildJsonObject {
                put("groupId", groupId)
                put("sosId", sosId)
                put(
                    "points",
                    JsonArray(batch.map { point ->
                        if (sosKey != null) {
                            val pointId = clientPointId(point)
                            val plain = buildJsonObject {
                                put("lat", point.lat)
                                put("lng", point.lng)
                                point.accuracyMeters.takeIf { it > 0f }
                                    ?.let { put("accuracyMeters", it.toDouble()) }
                                point.speedMps?.takeIf { it in 0f..500f }
                                    ?.let { put("speedMps", it.toDouble()) }
                                point.batteryPercent
                                    ?.takeIf { it in 0..100 }?.let {
                                        put("batteryPercent", it)
                                    }
                            }
                            buildJsonObject {
                                put(
                                    "ciphertext",
                                    Base64.encodeToString(
                                        E2eEnvelope.encryptWithKey(
                                            sosKey,
                                            plain.toString()
                                                .toByteArray(Charsets.UTF_8),
                                            "sos-track\n$sosId\n$pointId",
                                        ),
                                        Base64.NO_WRAP,
                                    ),
                                )
                                put("capturedAt", point.capturedAtMs)
                                put("clientPointId", pointId)
                            }
                        } else buildJsonObject {
                            // 定版字段：lat/lng/capturedAt 必填，
                            // accuracyMeters/batteryPercent/
                            // speedMps 可选（无 headingDeg 来源
                            // 就不带；海拔 relay 不收，不上送）。
                            put("lat", point.lat)
                            put("lng", point.lng)
                            put("capturedAt", point.capturedAtMs)
                            // 稳定幂等键：同一点重试/多群组重发
                            // 同 id 去重，不同点靠时间+坐标区分。
                            put("clientPointId", clientPointId(point))
                            point.accuracyMeters.takeIf { it > 0f }?.let {
                                put("accuracyMeters", it.toDouble())
                            }
                            point.speedMps?.takeIf { it in 0f..500f }
                                ?.let { put("speedMps", it.toDouble()) }
                            point.batteryPercent
                                ?.takeIf { it in 0..100 }?.let {
                                    put("batteryPercent", it)
                                }
                        }
                    }),
                )
            }
            val response = http.postJsonOrEmpty("/group/sos/track", body)
            val accepted = response.longOrNull("accepted")
            // relay 的 accepted 只算新存点，duplicates 是已存过
            // 的（同一批先经群 A 存下、再发群 B 时全是 duplicates）。
            // 两者相加才是「服务器已确认收下」的点数；只认
            // accepted 会让多群组同步在第二个群卡死报 0。
            val duplicates = response.longOrNull("duplicates") ?: 0L
            val confirmed = accepted?.plus(duplicates)
            (confirmed?.toInt() ?: batch.size)
                .coerceIn(0, batch.size)
        }
    }

    /** 通知群组 SOS 结束（记录已在本机停止，剩余点已先补传）。 */
    suspend fun endSos(
        groupId: String,
        sosId: String,
        endedAtMs: Long,
    ): GroupEventResult<Boolean> = request { http ->
        val response = http.postJsonOrEmpty(
            "/group/sos/end",
            buildJsonObject {
                put("groupId", groupId)
                put("sosId", sosId)
                put("endedAt", endedAtMs)
            },
        )
        // 只认 status=ended 回执；空响应按状态码确认（容错）。
        val status = response.stringOrNull("status")
        if (status != null && status != "ended") {
            throw BillingApiException(
                httpCode = -1,
                serverCode = "bad_response",
                message = L10n.t("服务器没确认 SOS 结束，稍后重试"),
            )
        }
        true
    }

    /**
     * 拉取某群组事件（一页，各群独立游标）：includeUnread=1
     * 让未 ack 事件无视游标重投（游标跑过头也不丢 SOS），
     * 本机落盘后 ack，ack 后 relay 停重投。
     */
    suspend fun pull(groupId: String, sinceCursor: Long): GroupEventResult<GroupEventPage> =
        request { http ->
            val path = "/group/events?groupId=${enc(groupId)}" +
                "&since=${sinceCursor.coerceAtLeast(0L)}" +
                "&includeUnread=1&limit=50"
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
                    GroupEventResult.Failed(L10n.t("请求失败，请检查网络后重试"))
                }
            } else {
                GroupEventResult.Failed(mapError(e))
            }
        } catch (e: Exception) {
            GroupEventResult.Failed(L10n.t("请求失败，请检查网络后重试"))
        }
    }

    private fun httpWith(token: String): BillingHttp = BillingHttp(
        ServerConfig.serverConfig(authTokenProvider = { token }),
    )

    private fun parseEvent(obj: JsonObject, groupId: String): ReceivedGroupEvent? {
        val eventId = obj.stringOrNull("eventId") ?: return null
        val kind = kindFromWire(obj.stringOrNull("kind")) ?: return null
        val senderDeviceId = obj.stringOrNull("senderDeviceId") ?: return null
        // 第71阶段：E2E 信封本机解密后覆盖明文字段；SOS 会话钥
        // 顺带落盘，轨迹/照片随后用它解密。解不开保持明文字段
        // （为空）不编造，界面按无位置/无信息包口径显示。
        val decrypted = obj.stringOrNull("ciphertext")
            ?.takeIf { it.isNotBlank() }
            ?.let { envelope ->
                runCatching {
                    val plain = E2eEnvelope.decrypt(
                        envelopeBase64 = envelope,
                        context = "group-event\n$eventId",
                        myDeviceId = myDeviceId(),
                        myPrivateKey = DeviceEncryptionKey(appContext)
                            .privateKey(),
                    ) ?: return@runCatching null
                    Json.parseToJsonElement(
                        String(plain, Charsets.UTF_8),
                    ) as? JsonObject
                }.getOrNull()
            }
        if (decrypted != null) {
            val sosId = obj.stringOrNull("sosId")
            val keyB64 = decrypted.stringOrNull("sosSessionKey")
            if (!sosId.isNullOrBlank() && !keyB64.isNullOrBlank()) {
                runCatching {
                    val key = Base64.decode(keyB64, Base64.NO_WRAP)
                    if (key.size == 32) {
                        E2eLocalStore(appContext)
                            .putSosSessionKey(sosId, key)
                    }
                }
            }
        }
        return ReceivedGroupEvent(
            eventId = eventId,
            seq = obj.longOrNull("seq") ?: 0L,
            groupId = obj.stringOrNull("groupId") ?: groupId,
            kind = kind,
            senderDeviceId = senderDeviceId,
            senderDisplayName = obj.stringOrNull("senderDisplayName"),
            groupName = obj.stringOrNull("groupName")
                ?.takeIf { it.isNotBlank() },
            placeName = decrypted?.stringOrNull("placeName")
                ?: obj.stringOrNull("placeName"),
            lat = (decrypted?.get("lat") as? JsonPrimitive)?.doubleOrNull
                ?: (obj["lat"] as? JsonPrimitive)?.doubleOrNull,
            lng = (decrypted?.get("lng") as? JsonPrimitive)?.doubleOrNull
                ?: (obj["lng"] as? JsonPrimitive)?.doubleOrNull,
            accuracyMeters = (decrypted?.get("accuracyMeters")
                as? JsonPrimitive)?.doubleOrNull?.toFloat()
                ?: (obj["accuracyMeters"] as? JsonPrimitive)
                    ?.doubleOrNull?.toFloat(),
            batteryPercent = (decrypted?.get("batteryPercent")
                as? JsonPrimitive)?.intOrNull
                ?: (obj["batteryPercent"] as? JsonPrimitive)?.intOrNull,
            // 主页 24 小时窗口按服务器收到时间算：发送方时钟
            // 偏慢时只认 createdAt 会把刚到的 SOS 误判过期藏掉。
            createdAtMs = obj.longOrNull("receivedAt")
                ?: obj.longOrNull("createdAt")
                ?: System.currentTimeMillis(),
            sosId = obj.stringOrNull("sosId"),
            sosInfo = parseSosInfo(decrypted?.get("sosInfo") as? JsonObject)
                ?: parseSosInfo(obj["sosInfo"] as? JsonObject),
        )
    }

    private fun mapError(error: BillingApiException): String =
        when (error.serverCode) {
            "not_group_member" -> L10n.t("你不在这个群组里了，事件没能投递")
            "group_not_found" -> L10n.t("这个群组不存在了，事件没能投递")
            "rate_limited" -> error.rateLimitMessage(L10n.t("发送"))
            "group_event_mailbox_full" -> L10n.t("群组信箱满了，请稍后再试")
            "no_group_membership" -> NO_GROUP_MESSAGE
            "e2e_required" -> L10n.t("服务器已开启加密要求，请升级应用后再发")
            "duplicate_event_id", "sos_id_mismatch" ->
                L10n.t("这条事件编号与服务器已有记录冲突，已停止重试这条")
            "sos_not_found" -> L10n.t("服务器还没收到这次 SOS，轨迹先存本机稍后重试")
            "sos_ended" -> L10n.t("这次 SOS 在服务器上已结束")
            "network_error" -> L10n.t("网络连接失败，事件留在本机发件箱，联网后自动重试")
            "bad_response" -> L10n.t("服务器回执对不上，事件留在发件箱重试")
            else -> when {
                error.httpCode == 401 -> L10n.t("设备登录状态失效，请重试")
                error.httpCode == 429 -> error.rateLimitMessage()
                error.httpCode in 500..599 -> L10n.t("服务器繁忙，事件留在发件箱稍后重试")
                else -> L10n.t("投递失败，事件留在本机发件箱，稍后自动重试")
            }
        }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        /** relay 定版：SOS 轨迹每批最多 50 点。 */
        const val MAX_TRACK_POINTS_PER_BATCH = 50

        internal val NO_GROUP_MESSAGE: String get() =
            L10n.t("还没加入任何群组，事件没处可投")

        /**
         * 稳定 clientPointId：同一点重试/多群组重发同 id，
         * relay 按 id 幂等去重；时间+坐标（微度）区分不同点。
         */
        fun clientPointId(point: TrackPoint): String =
            "sospt-${point.capturedAtMs}" +
                "-${(point.lat * 1_000_000).toLong()}" +
                "-${(point.lng * 1_000_000).toLong()}"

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
