package app.paralino.android.interop.borrowed

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 第二十七阶段 G：借鉴同类开源项目的功能概念后自研的最小模型。
 * 来源与许可见项目根目录 BORROWED_IDEAS.md；本文件不含任何上游代码。
 *
 * 同意口径（与既有互通一致）：
 * - 只处理本机自己的位置；记录轨迹、围栏检测都必须由本机用户显式开启，
 *   可随时停止；绝不静默记录、绝不后台偷偷上报。
 * - SOS / 到达提醒是本机用户主动发出的一次性事件；事件先落本机发件箱，
 *   再经自有 relay 群事件信箱投递给群组成员（见 GroupEventClient 与
 *   GroupEventReceiver）；服务器确认收下前不假装已送达对方。
 * - 轨迹默认只存本机应用私有目录，不上送；清除入口在同一张卡片上。
 */

/** 一个轨迹点（本机记录）。accuracyMeters 为系统估计半径，0 = 未知。 */
@Serializable
data class TrackPoint(
    val lat: Double,
    val lng: Double,
    val capturedAtMs: Long,
    val accuracyMeters: Float = 0f,
    val speedMps: Float? = null,
) {
    fun isValid(): Boolean =
        lat in -90.0..90.0 && lng in -180.0..180.0 && capturedAtMs > 0
}

/** 一个圆形地点围栏（由既有 ParityKind.PLACE 记录在本机解出）。 */
data class PlaceFence(
    val recordId: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusMeters: Int,
    val notifyOnEnter: Boolean = true,
    val notifyOnExit: Boolean = true,
    val enabled: Boolean = true,
) {
    /** 到达提醒的常用地点（家/公司/学校等）：进入时文案用「已到X」。 */
    val isArrivalPlace: Boolean
        get() = ARRIVAL_NAME_HINTS.any { name.contains(it) }

    companion object {
        private val ARRIVAL_NAME_HINTS = listOf(
            "家", "公司", "学校", "单位", "宿舍", "办公室", "home", "work", "school",
        )
    }
}

@Serializable
enum class BorrowedEventKind {
    /** 进入围栏。 */
    FENCE_ENTER,

    /** 离开围栏。 */
    FENCE_EXIT,

    /** 到达常用地点（家/公司等），是 FENCE_ENTER 的到达提醒形态。 */
    ARRIVED,

    /** 本机用户确认发出的 SOS 求助。 */
    SOS,
}

/**
 * 一条事件（围栏进出 / 到达 / SOS）。
 * 本机发出的：[delivered] 只在 relay 群事件信箱确认收下后才置 true，
 * 未确认前 UI 如实显示「待投递」，不得显示「已通知对方」。
 * 从信箱收到的家人事件：[senderDeviceId] 非空，[groupId] 为来源群组。
 */
@Serializable
data class BorrowedEvent(
    val id: String,
    val kind: BorrowedEventKind,
    val placeName: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val accuracyMeters: Float? = null,
    val batteryPercent: Int? = null,
    val createdAtMs: Long,
    val delivered: Boolean = false,
    /** 收到的家人事件才有：发送方设备与昵称（本机事件为 null）。 */
    val senderDeviceId: String? = null,
    val senderDisplayName: String? = null,
    /** 收到的家人事件来源群组（本机事件为 null）。 */
    val groupId: String? = null,
) {
    /** 是否为从信箱收到的家人事件（而非本机发出）。 */
    @Transient
    val isReceived: Boolean
        get() = senderDeviceId != null

    fun titleText(): String = when (kind) {
        BorrowedEventKind.FENCE_ENTER -> "已进入「${placeName ?: "地点"}」"
        BorrowedEventKind.FENCE_EXIT -> "已离开「${placeName ?: "地点"}」"
        BorrowedEventKind.ARRIVED -> "已到${placeName ?: "目的地"}"
        BorrowedEventKind.SOS -> "SOS 求助（我需要帮助）"
    }
}

/** 纯几何计算：haversine 距离、轨迹统计与回放取点。自研实现。 */
object GeoTrack {

    private const val EARTH_RADIUS_METERS = 6_371_000.0

    fun distanceMeters(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double,
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a).coerceIn(0.0, 1.0))
    }

    fun distanceMeters(a: TrackPoint, b: TrackPoint): Double =
        distanceMeters(a.lat, a.lng, b.lat, b.lng)

    /** 按时间排序、去重（同时间同坐标）、滤掉无效点。 */
    fun normalize(points: List<TrackPoint>): List<TrackPoint> =
        points.filter { it.isValid() }
            .sortedBy { it.capturedAtMs }
            .distinctBy { Triple(it.capturedAtMs, it.lat, it.lng) }

    /** 轨迹总长（米）：相邻点距离求和；跳变过大的段仍如实计入，由 UI 标注点数。 */
    fun totalDistanceMeters(points: List<TrackPoint>): Double {
        val sorted = normalize(points)
        var total = 0.0
        for (i in 1 until sorted.size) {
            total += distanceMeters(sorted[i - 1], sorted[i])
        }
        return total
    }

    fun durationMs(points: List<TrackPoint>): Long {
        val sorted = normalize(points)
        if (sorted.size < 2) return 0L
        return sorted.last().capturedAtMs - sorted.first().capturedAtMs
    }

    /**
     * 回放取点：[fraction] 0..1 按时间轴插值到对应位置，
     * 返回插值点（坐标线性插值，时间取目标时刻）。空轨迹返回 null。
     */
    fun pointAtFraction(points: List<TrackPoint>, fraction: Float): TrackPoint? {
        val sorted = normalize(points)
        if (sorted.isEmpty()) return null
        if (sorted.size == 1) return sorted.first()
        val f = fraction.coerceIn(0f, 1f)
        val start = sorted.first().capturedAtMs
        val end = sorted.last().capturedAtMs
        if (end <= start) return sorted.last()
        val target = start + ((end - start) * f).toLong()
        val nextIndex = sorted.indexOfFirst { it.capturedAtMs >= target }
        if (nextIndex <= 0) return sorted.first()
        val prev = sorted[nextIndex - 1]
        val next = sorted[nextIndex]
        val span = (next.capturedAtMs - prev.capturedAtMs).coerceAtLeast(1L)
        val t = (target - prev.capturedAtMs).toDouble() / span.toDouble()
        return TrackPoint(
            lat = prev.lat + (next.lat - prev.lat) * t,
            lng = prev.lng + (next.lng - prev.lng) * t,
            capturedAtMs = target,
            accuracyMeters = next.accuracyMeters,
            speedMps = next.speedMps,
        )
    }

    fun humanDistance(meters: Double): String = when {
        meters < 1000 -> "${meters.toInt()} 米"
        else -> "%.2f 公里".format(meters / 1000.0)
    }

    fun humanDuration(ms: Long): String {
        if (ms <= 0) return "0 分钟"
        val minutes = ms / 60_000
        return when {
            minutes < 1 -> "不到 1 分钟"
            minutes < 60 -> "$minutes 分钟"
            else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        }
    }
}
