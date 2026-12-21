package app.paralino.android.interop.parity

import app.paralino.android.utils.L10n

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.group.OwnGroupMember
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 原软件功能对照补齐客户端（地点围栏/隐私区/假位置修正/电量提醒/
 * 设备状态/个人空间/通知设置/共享时长精度/位置历史/群管理/资料）。
 *
 * 服务器契约（relay 新增，字段以 server.js 为准）：
 * - POST /parity/record/upsert {kind, scopeType, groupId?, recordId?,
 *   ciphertext, expiresAt?}；GET /parity/record/list?kind&scopeType&groupId；
 *   POST /parity/record/delete {recordId}
 *   kind: place / privacy-zone / false-location / battery-alert /
 *   notification-settings / sharing-contract / blocklist /
 *   personal-space-settings。群组地点成员可见，其余仅本人设备可见。
 * - POST /device/status/report、GET /device/status?groupId=
 * - POST /device/profile {displayName, avatarEmoji, avatarColor, gender}
 *   gender wire: male/female/unspecified（不传=不改，unspecified=清除）
 * - GET /personal-space/summary
 * - POST /group/rename、/group/invite/regenerate、/group/member/remove、
 *   /group/delete（群主）
 * - GET /location/history（已有）、POST /location/history/delete
 *
 * 载荷加密：[ParityPayloadCodec] 用本机 Android Keystore AES-256-GCM
 * 密钥加密 JSON 后 base64 上送，服务器只存密文、看不到坐标/设置；
 * 代价是换设备后旧记录解不开（群密钥体系定版后迁移，见
 * FEATURE_PARITY.md）。绝不降级明文上送。
 */
enum class ParityKind(val wire: String, val title: String) {
    PLACE("place", L10n.t("地点围栏")),
    PRIVACY_ZONE("privacy-zone", L10n.t("隐私区")),
    FALSE_LOCATION("false-location", L10n.t("假位置修正")),
    BATTERY_ALERT("battery-alert", L10n.t("电量提醒")),
    NOTIFICATION_SETTINGS("notification-settings", L10n.t("通知设置")),
    SHARING_CONTRACT("sharing-contract", L10n.t("共享时长/精度")),
    BLOCKLIST("blocklist", L10n.t("拉黑名单")),
    PERSONAL_SPACE_SETTINGS("personal-space-settings", L10n.t("个人空间设置")),
}

data class ParityRecord(
    val recordId: String,
    val kind: String,
    val scopeType: String,
    val groupId: String?,
    val ownerDeviceId: String,
    val ciphertext: String,
    val createdAtMs: Long?,
    val updatedAtMs: Long?,
    val expiresAtMs: Long?,
    /** 本机解出的载荷 JSON；解不开（他人/旧设备记录）为 null。 */
    val payload: JsonObject?,
)

data class ParityDeviceStatus(
    val deviceId: String,
    val batteryLevel: Int?,
    val isCharging: Boolean?,
    val statusType: String?,
    val network: String?,
    val reportedAtMs: Long?,
    val lowBattery: Boolean,
)

data class ParityHistoryRecord(
    val deviceId: String,
    val capturedAtMs: Long?,
    val receivedAtMs: Long?,
    /** 服务器回的坐标（旧服务器/群密文口径可能没有，为 null 时只显示时间）。 */
    val lat: Double? = null,
    val lng: Double? = null,
    val accuracyMeters: Double? = null,
    val altitudeMeters: Double? = null,
    val speedMps: Double? = null,
    val batteryLevel: Int? = null,
    /** 群成员公钥加密的位置密文（修复轮8）；旧记录为 null。 */
    val ciphertext: String? = null,
)

data class PersonalSpaceSummary(
    val deviceId: String,
    val displayName: String?,
    val avatarEmoji: String?,
    val avatarColor: String?,
    /** 性别 wire（male/female/unspecified），未设置/旧服务器为 null。 */
    val gender: String? = null,
    val groupCount: Int,
    val recordCounts: Map<String, Int>,
    val status: ParityDeviceStatus?,
)

sealed interface ParityResult<out T> {
    data class Success<T>(val data: T) : ParityResult<T>
    data class Failed(val message: String) : ParityResult<Nothing>
}

/** 本机 AES-256-GCM 载荷编解码：base64(iv12 || ciphertext+tag)。 */
object ParityPayloadCodec {
    private const val KEY_ALIAS = "mylove_parity_payload_v1"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    fun encode(payload: JsonObject): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val body = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + body, Base64.NO_WRAP)
    }

    fun decode(ciphertext: String): JsonObject? = runCatching {
        val raw = Base64.decode(ciphertext, Base64.NO_WRAP)
        require(raw.size > IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, key(),
            GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, IV_BYTES)),
        )
        val plain = cipher.doFinal(raw.copyOfRange(IV_BYTES, raw.size))
        Json.parseToJsonElement(plain.toString(Charsets.UTF_8)).jsonObject
    }.getOrNull()
}

class ParityClient(context: Context) {
    private val appContext = context.applicationContext
    private val groupClient: GroupClient = ServerConfig.groupClient(appContext)

    fun myDeviceId(): String = groupClient.myDeviceId()

    suspend fun listGroups(): ParityResult<List<OwnGroup>> =
        when (val r = groupClient.listGroups()) {
            is GroupResult.Success -> ParityResult.Success(r.data)
            is GroupResult.Failed -> ParityResult.Failed(r.message)
        }

    suspend fun members(groupId: String): ParityResult<List<OwnGroupMember>> =
        when (val r = groupClient.members(groupId)) {
            is GroupResult.Success -> ParityResult.Success(r.data)
            is GroupResult.Failed -> ParityResult.Failed(r.message)
        }

    suspend fun upsertRecord(
        kind: ParityKind,
        scopeType: String,
        groupId: String?,
        payload: JsonObject,
        recordId: String? = null,
        expiresAtMs: Long? = null,
    ): ParityResult<ParityRecord> {
        val ciphertext = ParityPayloadCodec.encode(payload)
        val result = upsertRecordRaw(
            kind.wire, scopeType, groupId, recordId, ciphertext, expiresAtMs,
        )
        if (result is ParityResult.Failed) {
            // 断网不丢设置：密文进离线队列，联网后自动补发
            // （队列里只有密文，与上送口径一致，不落明文）。
            OfflineQueue.enqueue(
                appContext, "parity-upsert",
                org.json.JSONObject()
                    .put("kind", kind.wire).put("scopeType", scopeType)
                    .put("groupId", groupId ?: "")
                    .put("recordId", recordId ?: "")
                    .put("ciphertext", ciphertext)
                    .put("expiresAt", expiresAtMs ?: 0L),
            )
        }
        return result
    }

    /** 已加密载荷的原始上送（离线队列补发用，不再二次加密/入队）。 */
    suspend fun upsertRecordRaw(
        kindWire: String,
        scopeType: String,
        groupId: String?,
        recordId: String?,
        ciphertext: String,
        expiresAtMs: Long?,
    ): ParityResult<ParityRecord> = request { http ->
        val body = buildJsonObject {
            put("kind", kindWire)
            put("scopeType", scopeType)
            if (groupId != null) put("groupId", groupId)
            if (recordId != null) put("recordId", recordId)
            put("ciphertext", ciphertext)
            if (expiresAtMs != null) put("expiresAt", expiresAtMs)
        }
        parseRecord(http.postJson("/parity/record/upsert", body))
            ?: throw BillingApiException(-1, "bad_response", L10n.t("服务器响应异常，请稍后重试"))
    }

    /**
     * 位置历史真上报：POST /location/report。
     * 坐标须已过 [LocationPolicyStore.applyToReport] 变换
     * （模糊/隐私区/假位置在调用方处理），本函数只负责上送；
     * 失败由调用方入离线队列（[queueOnFailure] 为补发路径标记，
     * 本函数不重复入队）。
     */
    suspend fun reportLocation(
        groupId: String,
        lat: Double,
        lng: Double,
        accuracyMeters: Float?,
        capturedAtMs: Long,
        altitudeMeters: Double?,
        speedMps: Float?,
        batteryLevel: Int?,
        provider: String?,
        queueOnFailure: Boolean = true,
        // 修复轮8：群成员公钥加密的位置密文（E2eEnvelope），
        // 随明文字段一起发兼容旧服务器/旧客户端；服务器
        // 存下密文后，家人新版可只认密文、明文可逐步下线。
        ciphertext: String? = null,
    ): ParityResult<Boolean> = request { http ->
        http.postJson(
            "/location/report",
            buildJsonObject {
                put("groupId", groupId)
                put("lat", lat)
                put("lng", lng)
                if (!ciphertext.isNullOrBlank()) {
                    put("ciphertext", ciphertext)
                }
                if (accuracyMeters != null) put("accuracyMeters", accuracyMeters)
                put("capturedAt", capturedAtMs)
                if (altitudeMeters != null) put("altitudeMeters", altitudeMeters)
                if (speedMps != null) put("speedMps", speedMps)
                if (batteryLevel != null) put("batteryLevel", batteryLevel)
                if (provider != null) put("provider", provider)
            },
        )
        true
    }

    suspend fun listRecords(
        kind: ParityKind,
        scopeType: String,
        groupId: String? = null,
    ): ParityResult<List<ParityRecord>> = request { http ->
        val query = buildString {
            append("/parity/record/list?kind=").append(enc(kind.wire))
            append("&scopeType=").append(enc(scopeType))
            if (groupId != null) append("&groupId=").append(enc(groupId))
        }
        val obj = http.getJson(query)
        (obj["records"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(::parseRecord) }
    }

    suspend fun deleteRecord(recordId: String): ParityResult<Boolean> = request { http ->
        http.postJson(
            "/parity/record/delete",
            buildJsonObject { put("recordId", recordId) },
        )
        true
    }

    suspend fun reportDeviceStatus(
        batteryLevel: Int?,
        isCharging: Boolean?,
        statusType: String,
        network: String?,
        targetGroupId: String? = null,
    ): ParityResult<ParityDeviceStatus> = request { http ->
        val body = buildJsonObject {
            if (batteryLevel != null) put("batteryLevel", batteryLevel)
            if (isCharging != null) put("isCharging", isCharging)
            put("statusType", statusType)
            if (network != null) put("network", network)
            // 空字符串=全部已加入群组可见；指定群组 id=只该群成员可见。
            put("targetGroupId", targetGroupId ?: "")
        }
        parseStatus(http.postJson("/device/status/report", body))
            ?: throw BillingApiException(-1, "bad_response", L10n.t("服务器响应异常，请稍后重试"))
    }

    suspend fun deviceStatuses(groupId: String?): ParityResult<List<ParityDeviceStatus>> =
        request { http ->
            val path = if (groupId == null) {
                "/device/status"
            } else {
                "/device/status?groupId=${enc(groupId)}"
            }
            val obj = http.getJson(path)
            (obj["statuses"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseStatus) }
        }

    /**
     * [gender] 为 wire 值（male/female/unspecified）：null=不传该字段
     * （服务器保持原值），传 "unspecified" 清除为不设置。
     */
    suspend fun updateProfile(
        displayName: String?,
        avatarEmoji: String?,
        avatarColor: String?,
        gender: String? = null,
    ): ParityResult<Boolean> = request { http ->
        http.postJson(
            "/device/profile",
            buildJsonObject {
                if (displayName != null) put("displayName", displayName)
                put("avatarEmoji", avatarEmoji)
                put("avatarColor", avatarColor)
                if (gender != null) put("gender", gender)
            },
        )
        true
    }

    suspend fun personalSpaceSummary(): ParityResult<PersonalSpaceSummary> = request { http ->
        val obj = http.getJson("/personal-space/summary")
        val counts = (obj["recordCounts"] as? JsonObject)?.entries
            ?.mapNotNull { (k, v) ->
                (v as? JsonPrimitive)?.intOrNull?.let { k to it }
            }?.toMap().orEmpty()
        PersonalSpaceSummary(
            deviceId = obj.stringOrNull("deviceId") ?: myDeviceId(),
            displayName = obj.stringOrNull("displayName"),
            avatarEmoji = obj.stringOrNull("avatarEmoji"),
            avatarColor = obj.stringOrNull("avatarColor"),
            gender = obj.stringOrNull("gender"),
            groupCount = (obj["groupCount"] as? JsonPrimitive)?.intOrNull ?: 0,
            recordCounts = counts,
            status = (obj["status"] as? JsonObject)?.let(::parseStatus),
        )
    }

    suspend fun locationHistory(
        groupId: String,
        limit: Int = 50,
    ): ParityResult<List<ParityHistoryRecord>> = request { http ->
        val obj = http.getJson(
            "/location/history?groupId=${enc(groupId)}&limit=$limit",
        )
        (obj["locations"] as? JsonArray).orEmpty().mapNotNull { el ->
            val rec = el as? JsonObject ?: return@mapNotNull null
            ParityHistoryRecord(
                deviceId = rec.stringOrNull("deviceId") ?: return@mapNotNull null,
                capturedAtMs = rec.longOrNull("capturedAt"),
                receivedAtMs = rec.longOrNull("receivedAt"),
                lat = rec.doubleOrNull("lat"),
                lng = rec.doubleOrNull("lng"),
                accuracyMeters = rec.doubleOrNull("accuracyMeters"),
                altitudeMeters = rec.doubleOrNull("altitudeMeters"),
                speedMps = rec.doubleOrNull("speedMps"),
                batteryLevel = (rec["batteryLevel"] as? JsonPrimitive)?.intOrNull,
                ciphertext = rec.stringOrNull("ciphertext"),
            )
        }
    }

    suspend fun deleteLocationHistory(groupId: String): ParityResult<Int> = request { http ->
        val obj = http.postJson(
            "/location/history/delete",
            buildJsonObject { put("groupId", groupId) },
        )
        (obj["deleted"] as? JsonPrimitive)?.intOrNull ?: 0
    }

    /**
     * 统一设备拉黑（与绑定页同一接口 /bind/block、/bind/unblock，
     * 设备令牌鉴权）：群管理拉黑与好友/绑定拉黑共用一份服务器名单，
     * 本机名单另存 LocationPolicyStore 供互通请求拦截。
     */
    suspend fun blockDevice(peerDeviceId: String): ParityResult<Boolean> =
        request { http ->
            http.postJson(
                "/bind/block",
                buildJsonObject { put("peerDeviceId", peerDeviceId) },
            )
            true
        }

    suspend fun unblockDevice(peerDeviceId: String): ParityResult<Boolean> =
        request { http ->
            http.postJson(
                "/bind/unblock",
                buildJsonObject { put("peerDeviceId", peerDeviceId) },
            )
            true
        }

    suspend fun renameGroup(groupId: String, name: String): ParityResult<Boolean> =
        request { http ->
            http.postJson(
                "/group/rename",
                buildJsonObject { put("groupId", groupId); put("name", name) },
            )
            true
        }

    suspend fun regenerateInvite(groupId: String): ParityResult<String> = request { http ->
        val obj = http.postJson(
            "/group/invite/regenerate",
            buildJsonObject { put("groupId", groupId) },
        )
        obj.stringOrNull("inviteCode")
            ?: throw BillingApiException(-1, "bad_response", L10n.t("服务器响应异常，请稍后重试"))
    }

    suspend fun removeMember(groupId: String, deviceId: String): ParityResult<Boolean> =
        request { http ->
            http.postJson(
                "/group/member/remove",
                buildJsonObject { put("groupId", groupId); put("deviceId", deviceId) },
            )
            true
        }

    suspend fun deleteGroup(groupId: String): ParityResult<Boolean> = request { http ->
        http.postJson(
            "/group/delete",
            buildJsonObject { put("groupId", groupId) },
        )
        true
    }

    // ------------------------------------------------------------ internals

    private suspend fun <T> request(block: suspend (BillingHttp) -> T): ParityResult<T> {
        val token = when (val r = groupClient.deviceToken()) {
            is GroupResult.Success -> r.data
            is GroupResult.Failed -> return ParityResult.Failed(r.message)
        }
        return try {
            ParityResult.Success(block(httpWith(token)))
        } catch (e: BillingApiException) {
            if (e.httpCode == 401) {
                val refreshed = when (val r = groupClient.refreshedDeviceToken()) {
                    is GroupResult.Success -> r.data
                    is GroupResult.Failed -> return ParityResult.Failed(r.message)
                }
                try {
                    ParityResult.Success(block(httpWith(refreshed)))
                } catch (e2: BillingApiException) {
                    ParityResult.Failed(e2.message ?: L10n.t("请求失败，请稍后重试"))
                } catch (e2: Exception) {
                    ParityResult.Failed(L10n.t("请求失败，请检查网络后重试"))
                }
            } else {
                ParityResult.Failed(e.message ?: L10n.t("请求失败，请稍后重试"))
            }
        } catch (e: Exception) {
            ParityResult.Failed(L10n.t("请求失败，请检查网络后重试"))
        }
    }

    private fun httpWith(token: String): BillingHttp = BillingHttp(
        ServerConfig.serverConfig(authTokenProvider = { token }),
    )

    private fun parseRecord(obj: JsonObject): ParityRecord? {
        val recordId = obj.stringOrNull("recordId") ?: return null
        val ciphertext = obj.stringOrNull("ciphertext") ?: return null
        return ParityRecord(
            recordId = recordId,
            kind = obj.stringOrNull("kind") ?: "",
            scopeType = obj.stringOrNull("scopeType") ?: "personal",
            groupId = obj.stringOrNull("groupId"),
            ownerDeviceId = obj.stringOrNull("ownerDeviceId") ?: "",
            ciphertext = ciphertext,
            createdAtMs = obj.longOrNull("createdAt"),
            updatedAtMs = obj.longOrNull("updatedAt"),
            expiresAtMs = obj.longOrNull("expiresAt"),
            payload = ParityPayloadCodec.decode(ciphertext),
        )
    }

    private fun parseStatus(obj: JsonObject): ParityDeviceStatus? {
        val deviceId = obj.stringOrNull("deviceId") ?: return null
        return ParityDeviceStatus(
            deviceId = deviceId,
            batteryLevel = (obj["batteryLevel"] as? JsonPrimitive)?.intOrNull,
            isCharging = (obj["isCharging"] as? JsonPrimitive)?.booleanOrNull,
            statusType = obj.stringOrNull("statusType"),
            network = obj.stringOrNull("network"),
            reportedAtMs = obj.longOrNull("reportedAt"),
            lowBattery = (obj["lowBattery"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}

/** 载荷字段读取小工具（UI 展示用，缺字段回默认值不崩溃）。 */
fun JsonObject?.parityString(key: String): String? =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull

fun JsonObject?.parityBoolean(key: String, default: Boolean = false): Boolean =
    (this?.get(key) as? JsonPrimitive)?.booleanOrNull ?: default

fun JsonObject?.parityInt(key: String): Int? =
    (this?.get(key) as? JsonPrimitive)?.intOrNull

fun JsonObject?.parityDouble(key: String): Double? =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

/** JsonObject 数值字段读取（位置历史坐标等，缺失/非数值返回 null）。 */
fun JsonObject.doubleOrNull(key: String): Double? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
