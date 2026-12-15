package app.paralino.android.interop.borrowed

import app.paralino.android.interop.parity.ParityRecord
import app.paralino.android.interop.parity.parityBoolean
import app.paralino.android.interop.parity.parityDouble
import app.paralino.android.interop.parity.parityInt
import app.paralino.android.interop.parity.parityString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 地点围栏 ↔ relay parity 记录载荷（ParityKind.PLACE）互转。
 *
 * 载荷字段（本机加密后上送，服务器只存密文）：
 * - 通用：name / lat / lng / radiusMeters / notifyOnEnter /
 *   notifyOnExit / enabled（旧圆形记录只有这些，向后兼容）；
 * - 多边形追加：shape="polygon"、polygon=[{lat,lng},…]，
 *   lat/lng 为质心、radiusMeters 为等效半径，老版本读到仍能按
 *   圆形近似判定，不崩、不丢；
 * - 监测对象追加：watchDeviceId / watchName / watchGroupId /
 *   watchGroupName（监测指定群组成员时才写；缺失 = 监测我自己，
 *   旧记录向后兼容）。
 * 坐标一律 WGS-84 存储口径；地图点选/手画回来的坐标已由地图层
 * 转回 WGS-84（见 Gcj02.fromMapLatLng），这里不再转换。
 */
object FencePayload {

    fun toPayload(fence: PlaceFence): JsonObject = buildJsonObject {
        put("name", fence.name)
        put("lat", fence.lat)
        put("lng", fence.lng)
        put("radiusMeters", fence.radiusMeters)
        put("notifyOnEnter", fence.notifyOnEnter)
        put("notifyOnExit", fence.notifyOnExit)
        put("enabled", fence.enabled)
        fence.watchDeviceId?.takeIf { it.isNotBlank() }?.let {
            put("watchDeviceId", it)
        }
        fence.watchName?.takeIf { it.isNotBlank() }?.let {
            put("watchName", it)
        }
        fence.watchGroupId?.takeIf { it.isNotBlank() }?.let {
            put("watchGroupId", it)
        }
        fence.watchGroupName?.takeIf { it.isNotBlank() }?.let {
            put("watchGroupName", it)
        }
        if (fence.isPolygon) {
            put("shape", "polygon")
            put(
                "polygon",
                buildJsonArray {
                    fence.polygon.forEach { v ->
                        add(
                            buildJsonObject {
                                put("lat", v.lat)
                                put("lng", v.lng)
                            },
                        )
                    }
                },
            )
        } else {
            put("shape", "circle")
        }
    }

    /** 从一条 parity 记录解围栏；载荷解不开（家人/旧设备）或字段不全返回 null，不猜。 */
    fun fromRecord(record: ParityRecord): PlaceFence? {
        val payload = record.payload ?: return null
        return fromPayload(
            payload = payload,
            recordId = record.recordId,
            scopeType = record.scopeType,
            groupId = record.groupId,
        )
    }

    fun fromPayload(
        payload: JsonObject,
        recordId: String,
        scopeType: String = "personal",
        groupId: String? = null,
    ): PlaceFence? {
        val name = payload.parityString("name")?.takeIf { it.isNotBlank() }
            ?: return null
        val lat = payload.parityDouble("lat") ?: return null
        val lng = payload.parityDouble("lng") ?: return null
        val radius = payload.parityInt("radiusMeters") ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 ||
            radius !in 10..100_000
        ) {
            return null
        }
        val polygon = parsePolygon(payload)
        val shape = if (payload.parityString("shape") == "polygon" &&
            polygon.size >= 3
        ) {
            FenceShape.POLYGON
        } else {
            FenceShape.CIRCLE
        }
        return PlaceFence(
            recordId = recordId,
            name = name,
            lat = lat,
            lng = lng,
            radiusMeters = radius,
            notifyOnEnter = payload.parityBoolean("notifyOnEnter", true),
            notifyOnExit = payload.parityBoolean("notifyOnExit", true),
            enabled = payload.parityBoolean("enabled", true),
            shape = shape,
            polygon = if (shape == FenceShape.POLYGON) polygon else emptyList(),
            scopeType = scopeType,
            groupId = groupId,
            watchDeviceId = payload.parityString("watchDeviceId")
                ?.takeIf { it.isNotBlank() },
            watchName = payload.parityString("watchName")
                ?.takeIf { it.isNotBlank() },
            watchGroupId = payload.parityString("watchGroupId")
                ?.takeIf { it.isNotBlank() },
            watchGroupName = payload.parityString("watchGroupName")
                ?.takeIf { it.isNotBlank() },
        )
    }

    private fun parsePolygon(payload: JsonObject): List<FenceVertex> {
        val array = payload["polygon"] as? JsonArray ?: return emptyList()
        val vertices = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val lat = (obj["lat"] as? JsonPrimitive)?.contentOrNull
                ?.toDoubleOrNull() ?: return@mapNotNull null
            val lng = (obj["lng"] as? JsonPrimitive)?.contentOrNull
                ?.toDoubleOrNull() ?: return@mapNotNull null
            FenceVertex(lat, lng).takeIf { it.isValid() }
        }
        return GeoTrack.simplifyPolygon(vertices)
    }
}
