package app.paralino.android.interop.parity

import android.content.Context
import app.paralino.android.utils.L10n
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject

/**
 * 位置共享设置/隐私区/假位置/电量阈值/拉黑名单的本机镜像与上报变换层。
 *
 * 此前这些设置只加密存服务器（ParityClient），上报层从不读，等于
 * 设了不生效。本类在保存/刷新时把设置同步落本机私有
 * SharedPreferences，上报层（互通位置会话、位置历史上报）在发出
 * 坐标前统一经 [applyToReport] 变换：
 * - 共享开关关 / 共享时长到期：不发坐标，明示原因；
 * - 模糊半径：坐标吸附到模糊网格中心（不抖动，防多次采样还原），
 *   精度圈同步放大；
 * - 隐私区内：只发隐私区中心 + 半径精度 + 提示语，速度/海拔/
 *   朝向全部剥掉，准确位置不出本机；
 * - 假位置（错误定位点）附近：该样本判定为误定位，直接丢弃；
 * - 共享速度/海拔开关关：对应字段剥掉。
 * 设置只存本机应用私有目录，不新增上传；服务器密文仍是备份源，
 * 刷新设置页时以服务器记录播种本机（换机恢复）。
 */
object LocationPolicyStore {

    private const val PREFS = "location_policy"
    private const val KEY_CONTRACTS = "contracts"
    private const val KEY_ZONES = "privacy_zones"
    private const val KEY_FALSE = "false_locations"
    private const val KEY_BATTERY = "battery_alerts"
    private const val KEY_BLOCKED = "blocked_device_ids"
    private const val KEY_GROUPS = "known_groups"

    data class SharingContract(
        val groupId: String,
        val enabled: Boolean = true,
        /** -1=长期；>0 为自保存时刻起的分钟数，到期自动停共享。 */
        val durationMinutes: Int = -1,
        val approximateMeters: Int = 0,
        val shareBattery: Boolean = true,
        val shareSpeed: Boolean = false,
        val shareElevation: Boolean = false,
        val shareNetwork: Boolean = false,
        val shareDeviceStatus: Boolean = true,
        val saveToHistory: Boolean = true,
        val notifyOthers: Boolean = false,
        val realtimeUpdates: Boolean = false,
        val savedAtMs: Long = 0L,
        /** 保存时该群成员设备 id（会话按对方设备匹配适用合同）。 */
        val memberDeviceIds: List<String> = emptyList(),
    ) {
        fun expired(nowMs: Long): Boolean =
            durationMinutes > 0 && savedAtMs > 0 &&
                nowMs > savedAtMs + durationMinutes * 60_000L
    }

    data class PrivacyZone(
        val name: String,
        val lat: Double,
        val lng: Double,
        val radiusMeters: Double,
        val notifyOthers: Boolean,
        val message: String,
        val expiresAtMs: Long? = null,
    )

    data class FalseLocation(val label: String, val lat: Double, val lng: Double)

    data class BatteryAlert(val enabled: Boolean = true, val thresholdPercent: Int = 15)

    /** 上报变换结果：发变换后坐标，或不发并明示原因。 */
    sealed interface ReportDecision {
        data class Send(
            val lat: Double,
            val lng: Double,
            val accuracyMeters: Float?,
            val speedMps: Float?,
            val bearingDeg: Float?,
            val altitudeMeters: Double?,
            /** 非空=在隐私区内，坐标为区中心，界面只显示提示语。 */
            val maskMessage: String? = null,
            val blurred: Boolean = false,
        ) : ReportDecision

        data class Suppress(val reason: String) : ReportDecision
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------ 写入

    fun saveContract(context: Context, contract: SharingContract) {
        val all = contracts(context).filter { it.groupId != contract.groupId } + contract
        prefs(context).edit()
            .putString(KEY_CONTRACTS, JSONArray(all.map(::contractToJson)).toString())
            .apply()
    }

    fun saveZones(context: Context, zones: List<PrivacyZone>) {
        prefs(context).edit().putString(
            KEY_ZONES,
            JSONArray(zones.map { z ->
                JSONObject()
                    .put("name", z.name).put("lat", z.lat).put("lng", z.lng)
                    .put("radiusMeters", z.radiusMeters)
                    .put("notifyOthers", z.notifyOthers)
                    .put("message", z.message)
                    .put("expiresAtMs", z.expiresAtMs ?: JSONObject.NULL)
            }).toString(),
        ).apply()
    }

    fun saveFalseLocations(context: Context, items: List<FalseLocation>) {
        prefs(context).edit().putString(
            KEY_FALSE,
            JSONArray(items.map { f ->
                JSONObject().put("label", f.label).put("lat", f.lat).put("lng", f.lng)
            }).toString(),
        ).apply()
    }

    fun saveBatteryAlert(context: Context, groupId: String, alert: BatteryAlert) {
        val obj = JSONObject(prefs(context).getString(KEY_BATTERY, "{}") ?: "{}")
        obj.put(
            groupId,
            JSONObject().put("enabled", alert.enabled)
                .put("thresholdPercent", alert.thresholdPercent),
        )
        prefs(context).edit().putString(KEY_BATTERY, obj.toString()).apply()
    }

    fun saveBlocked(context: Context, deviceIds: Set<String>) {
        prefs(context).edit()
            .putString(KEY_BLOCKED, JSONArray(deviceIds.toList()).toString()).apply()
    }

    fun addBlocked(context: Context, deviceId: String) =
        saveBlocked(context, blockedIds(context) + deviceId)

    fun removeBlocked(context: Context, deviceId: String) =
        saveBlocked(context, blockedIds(context) - deviceId)

    /** 记住已加入群组（位置历史上报目标；合同未设的群按默认开）。 */
    fun saveKnownGroups(context: Context, groupIds: List<String>) {
        prefs(context).edit()
            .putString(KEY_GROUPS, JSONArray(groupIds).toString()).apply()
    }

    // ------------------------------------------------------------ 读取

    fun contracts(context: Context): List<SharingContract> = runCatching {
        val arr = JSONArray(prefs(context).getString(KEY_CONTRACTS, "[]") ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            SharingContract(
                groupId = o.optString("groupId").ifBlank { return@mapNotNull null },
                enabled = o.optBoolean("enabled", true),
                durationMinutes = o.optInt("durationMinutes", -1),
                approximateMeters = o.optInt("approximateMeters", 0),
                shareBattery = o.optBoolean("shareBattery", true),
                shareSpeed = o.optBoolean("shareSpeed", false),
                shareElevation = o.optBoolean("shareElevation", false),
                shareNetwork = o.optBoolean("shareNetwork", false),
                shareDeviceStatus = o.optBoolean("shareDeviceStatus", true),
                saveToHistory = o.optBoolean("saveToHistory", true),
                notifyOthers = o.optBoolean("notifyOthers", false),
                realtimeUpdates = o.optBoolean("realtimeUpdates", false),
                savedAtMs = o.optLong("savedAtMs", 0L),
                memberDeviceIds = o.optJSONArray("memberDeviceIds")?.let { a ->
                    (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }
                }.orEmpty(),
            )
        }
    }.getOrDefault(emptyList())

    fun contractForGroup(context: Context, groupId: String): SharingContract? =
        contracts(context).firstOrNull { it.groupId == groupId }

    fun zones(context: Context): List<PrivacyZone> = runCatching {
        val arr = JSONArray(prefs(context).getString(KEY_ZONES, "[]") ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            PrivacyZone(
                name = o.optString("name"),
                lat = o.optDouble("lat"), lng = o.optDouble("lng"),
                radiusMeters = o.optDouble("radiusMeters", 200.0),
                notifyOthers = o.optBoolean("notifyOthers", false),
                message = o.optString("message").ifBlank { L10n.t("在隐私区内") },
                expiresAtMs = o.optLong("expiresAtMs", 0L).takeIf { it > 0 },
            )
        }
    }.getOrDefault(emptyList())

    fun falseLocations(context: Context): List<FalseLocation> = runCatching {
        val arr = JSONArray(prefs(context).getString(KEY_FALSE, "[]") ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            FalseLocation(o.optString("label"), o.optDouble("lat"), o.optDouble("lng"))
        }
    }.getOrDefault(emptyList())

    fun batteryAlert(context: Context, groupId: String?): BatteryAlert {
        if (groupId == null) return BatteryAlert()
        return runCatching {
            val obj = JSONObject(prefs(context).getString(KEY_BATTERY, "{}") ?: "{}")
                .optJSONObject(groupId) ?: return BatteryAlert()
            BatteryAlert(
                enabled = obj.optBoolean("enabled", true),
                thresholdPercent = obj.optInt("thresholdPercent", 15).coerceIn(1, 100),
            )
        }.getOrDefault(BatteryAlert())
    }

    fun blockedIds(context: Context): Set<String> = runCatching {
        val arr = JSONArray(prefs(context).getString(KEY_BLOCKED, "[]") ?: "[]")
        (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }.toSet()
    }.getOrDefault(emptySet())

    fun isBlocked(context: Context, deviceId: String): Boolean =
        deviceId.isNotBlank() && deviceId in blockedIds(context)

    fun knownGroups(context: Context): List<String> = runCatching {
        val arr = JSONArray(prefs(context).getString(KEY_GROUPS, "[]") ?: "[]")
        (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------ 播种（服务器记录 → 本机）

    fun seedFromRecords(
        context: Context,
        zones: List<ParityRecord>?,
        falseLocations: List<ParityRecord>?,
        blocked: ParityRecord?,
    ) {
        zones?.let { records ->
            saveZones(
                context,
                records.mapNotNull { rec ->
                    val p = rec.payload ?: return@mapNotNull null
                    val lat = p.parityDouble("lat") ?: return@mapNotNull null
                    val lng = p.parityDouble("lng") ?: return@mapNotNull null
                    PrivacyZone(
                        name = p.parityString("name") ?: "",
                        lat = lat, lng = lng,
                        radiusMeters = p.parityDouble("radiusMeters") ?: 200.0,
                        notifyOthers = p.parityBoolean("notifyOthersInZone", false),
                        message = p.parityString("inZoneMessage")
                            ?.ifBlank { null } ?: L10n.t("在隐私区内"),
                        expiresAtMs = rec.expiresAtMs,
                    )
                },
            )
        }
        falseLocations?.let { records ->
            saveFalseLocations(
                context,
                records.mapNotNull { rec ->
                    val p = rec.payload ?: return@mapNotNull null
                    val lat = p.parityDouble("lat") ?: return@mapNotNull null
                    val lng = p.parityDouble("lng") ?: return@mapNotNull null
                    FalseLocation(p.parityString("label") ?: "", lat, lng)
                },
            )
        }
        blocked?.payload?.parityString("blockedDeviceIds")?.let { raw ->
            saveBlocked(
                context,
                raw.split(",").filter { it.isNotBlank() }.toSet(),
            )
        }
    }

    fun contractFromPayload(
        groupId: String,
        payload: JsonObject?,
        memberDeviceIds: List<String>,
        savedAtMs: Long,
    ): SharingContract = SharingContract(
        groupId = groupId,
        enabled = payload.parityBoolean("enabled", true),
        durationMinutes = payload.parityInt("durationMinutes") ?: -1,
        approximateMeters = payload.parityInt("approximateMeters") ?: 0,
        shareBattery = payload.parityBoolean("shareBattery", true),
        shareSpeed = payload.parityBoolean("shareSpeed", false),
        shareElevation = payload.parityBoolean("shareElevation", false),
        shareNetwork = payload.parityBoolean("shareNetwork", false),
        shareDeviceStatus = payload.parityBoolean("shareDeviceStatus", true),
        saveToHistory = payload.parityBoolean("saveToHistory", true),
        notifyOthers = payload.parityBoolean("notifyOthers", false),
        realtimeUpdates = payload.parityBoolean("realtimeUpdates", false),
        savedAtMs = payload?.parityString("savedAtMs")?.toLongOrNull()
            ?: savedAtMs,
        memberDeviceIds = memberDeviceIds,
    )

    // ------------------------------------------------------------ 上报变换

    /**
     * 适用于某对方设备的合并合同：对方所在各群合同取最严口径
     * （任一群关共享/到期即停，模糊取最大，速度/海拔须各群都允许）。
     * 对方不在任何已存合同的成员名单里时返回 null（按同意本身
     * 共享，精确坐标——与设设置前行为一致，不凭空拦截家人）。
     */
    fun contractForPeer(context: Context, peerDeviceId: String): SharingContract? {
        val applicable = contracts(context)
            .filter { peerDeviceId in it.memberDeviceIds }
        if (applicable.isEmpty()) return null
        val now = System.currentTimeMillis()
        return SharingContract(
            groupId = applicable.first().groupId,
            enabled = applicable.all { it.enabled },
            durationMinutes = applicable
                .filter { it.durationMinutes > 0 }
                .minOfOrNull { it.durationMinutes } ?: -1,
            approximateMeters = applicable.maxOf { it.approximateMeters },
            shareBattery = applicable.all { it.shareBattery },
            shareSpeed = applicable.all { it.shareSpeed },
            shareElevation = applicable.all { it.shareElevation },
            shareNetwork = applicable.all { it.shareNetwork },
            shareDeviceStatus = applicable.all { it.shareDeviceStatus },
            saveToHistory = applicable.all { it.saveToHistory },
            realtimeUpdates = applicable.any { it.realtimeUpdates },
            savedAtMs = applicable
                .filter { it.durationMinutes > 0 }
                .minOfOrNull { it.savedAtMs } ?: 0L,
            memberDeviceIds = listOf(peerDeviceId),
        ).also { merged ->
            // 到期判定用各合同自身保存时刻：任一到期即视为到期。
            if (applicable.any { it.expired(now) }) {
                return merged.copy(
                    durationMinutes = 1,
                    savedAtMs = now - 120_000L,
                )
            }
        }
    }

    /**
     * 一次位置上报的变换。[contract] 为 null 表示无适用合同
     * （默认精确共享）；隐私区/假位置与合同无关，始终生效。
     */
    fun applyToReport(
        context: Context,
        contract: SharingContract?,
        lat: Double,
        lng: Double,
        accuracyMeters: Float?,
        speedMps: Float?,
        bearingDeg: Float?,
        altitudeMeters: Double?,
        nowMs: Long = System.currentTimeMillis(),
    ): ReportDecision {
        if (contract != null && !contract.enabled) {
            return ReportDecision.Suppress(
                L10n.t("对方已关闭向这个群共享位置"),
            )
        }
        if (contract != null && contract.expired(nowMs)) {
            return ReportDecision.Suppress(
                L10n.t("对方设置的共享时长已到，位置共享已自动停止"),
            )
        }
        // 假位置修正：样本落在已记住的错误定位点附近（定位精度
        // 与 100 米取大）判定为误定位，丢弃不发、不进历史。
        val falseRadius = maxOf(accuracyMeters?.toDouble() ?: 0.0, 100.0)
        if (falseLocations(context).any {
                distanceMeters(lat, lng, it.lat, it.lng) <= falseRadius
            }
        ) {
            return ReportDecision.Suppress(
                L10n.t("当前位置落在已标记的错误定位点附近，已忽略这次定位"),
            )
        }
        // 隐私区：只发区中心 + 提示语，准确坐标/速度/海拔不出本机。
        val zone = zones(context).firstOrNull { z ->
            (z.expiresAtMs == null || z.expiresAtMs > nowMs) &&
                distanceMeters(lat, lng, z.lat, z.lng) <= z.radiusMeters
        }
        if (zone != null) {
            return ReportDecision.Send(
                lat = zone.lat, lng = zone.lng,
                accuracyMeters = zone.radiusMeters.toFloat(),
                speedMps = null, bearingDeg = null, altitudeMeters = null,
                maskMessage = zone.message,
            )
        }
        val blur = contract?.approximateMeters ?: 0
        val (outLat, outLng) = if (blur > 0) {
            blurToGrid(lat, lng, blur.toDouble())
        } else {
            lat to lng
        }
        return ReportDecision.Send(
            lat = outLat, lng = outLng,
            accuracyMeters = if (blur > 0) {
                maxOf(accuracyMeters ?: 0f, blur / 2f)
            } else {
                accuracyMeters
            },
            speedMps = if (contract == null || contract.shareSpeed) speedMps else null,
            bearingDeg = if (contract == null || contract.shareSpeed) bearingDeg else null,
            altitudeMeters = if (contract == null || contract.shareElevation) {
                altitudeMeters
            } else {
                null
            },
            blurred = blur > 0,
        )
    }

    /** 模糊吸附：落到边长 [meters] 的固定网格中心，重复采样不漂移。 */
    fun blurToGrid(lat: Double, lng: Double, meters: Double): Pair<Double, Double> {
        val latStep = meters / 111_320.0
        val lngStep = meters / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        return (round(lat / latStep) * latStep) to (round(lng / lngStep) * lngStep)
    }

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return 6_371_000.0 * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    private fun contractToJson(c: SharingContract): JSONObject = JSONObject()
        .put("groupId", c.groupId).put("enabled", c.enabled)
        .put("durationMinutes", c.durationMinutes)
        .put("approximateMeters", c.approximateMeters)
        .put("shareBattery", c.shareBattery).put("shareSpeed", c.shareSpeed)
        .put("shareElevation", c.shareElevation)
        .put("shareNetwork", c.shareNetwork)
        .put("shareDeviceStatus", c.shareDeviceStatus)
        .put("saveToHistory", c.saveToHistory)
        .put("notifyOthers", c.notifyOthers)
        .put("realtimeUpdates", c.realtimeUpdates)
        .put("savedAtMs", c.savedAtMs)
        .put("memberDeviceIds", JSONArray(c.memberDeviceIds))

    /** 纬度合法性（播种/变换前兜底，防脏数据把坐标发到海上）。 */
    fun isValidLatLng(lat: Double, lng: Double): Boolean =
        abs(lat) <= 90.0 && abs(lng) <= 180.0 && (lat != 0.0 || lng != 0.0)
}
