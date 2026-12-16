package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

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
 * - 只处理本机自己的位置；围栏检测由本机用户建围栏即开启、可逐个关；
 *   轨迹在位置共享开启时自动记录（默认开、设置可关），但绝不静默：
 *   共享没开不记，记录期间常驻通知 + 界面状态明示正在记录。
 * - SOS / 到达提醒是本机用户主动发出的事件；事件先落本机发件箱，
 *   再经自有 relay 群事件信箱投递给群组成员（见 GroupEventClient 与
 *   GroupEventReceiver）；服务器确认收下前不假装已送达对方。
 * - 轨迹默认只存本机应用私有目录，不上送；清除入口在同一张卡片上。
 *   唯一例外是 SOS：用户二次确认发出即同意自动开启实时轨迹记录，
 *   并把轨迹点批量同步给群组成员，直到用户点「结束 SOS」才停止
 *   记录与同步（见 SosTrackController）；已同步的点不因结束撤回。
 */

/**
 * 一个轨迹点（本机记录）。accuracyMeters 为系统估计半径，0 = 未知。
 * [altitudeMeters] / [batteryPercent] 供 SOS 实时轨迹同步带上
 * （定位无海拔、电量读不到时为 null，不编造）；旧数据无此二字段，
 * 默认 null 向后兼容。
 */
@Serializable
data class TrackPoint(
    val lat: Double,
    val lng: Double,
    val capturedAtMs: Long,
    val accuracyMeters: Float = 0f,
    val speedMps: Float? = null,
    val altitudeMeters: Double? = null,
    val batteryPercent: Int? = null,
) {
    fun isValid(): Boolean =
        lat in -90.0..90.0 && lng in -180.0..180.0 && capturedAtMs > 0
}

/** 围栏形状：圆形（点+半径）或手画多边形（顶点按描画顺序，首尾自动闭合）。 */
@Serializable
enum class FenceShape { CIRCLE, POLYGON }

/** 多边形围栏的一个顶点（WGS-84 存储口径，地图展示时才转 GCJ-02）。 */
@Serializable
data class FenceVertex(val lat: Double, val lng: Double) {
    fun isValid(): Boolean = lat in -90.0..90.0 && lng in -180.0..180.0
}

/**
 * 一个地点围栏（由既有 ParityKind.PLACE 记录在本机解出，或本机缓存）。
 * 圆形：[lat]/[lng] 为圆心、[radiusMeters] 为半径。
 * 多边形：[polygon] 为顶点（≥3），[lat]/[lng] 存质心、[radiusMeters]
 * 存等效半径（sqrt(面积/π)，仅作精度门/列表展示，判定走 point-in-polygon）。
 */
@Serializable
data class PlaceFence(
    val recordId: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusMeters: Int,
    val notifyOnEnter: Boolean = true,
    val notifyOnExit: Boolean = true,
    val enabled: Boolean = true,
    val shape: FenceShape = FenceShape.CIRCLE,
    val polygon: List<FenceVertex> = emptyList(),
    /** 来源范围：personal / group（本机缓存与编辑回写用；旧记录默认 personal）。 */
    val scopeType: String = "personal",
    val groupId: String? = null,
    /**
     * 监测对象：null = 监测我自己（旧记录默认）；非空 = 监测指定
     * 群组的这一位成员，他进出围栏时提醒我（检测见任务 B）。
     * [watchName]/[watchGroupName] 是选择时的昵称/群名快照，
     * 群改名、成员改昵称或退出后列表仍能如实显示当时选的是谁。
     */
    val watchDeviceId: String? = null,
    val watchName: String? = null,
    val watchGroupId: String? = null,
    val watchGroupName: String? = null,
    /** true = 已存本机、还没同步到 relay（断网时建/改的），列表明示可重试。 */
    val pendingSync: Boolean = false,
) {
    /** 到达提醒的常用地点（家/公司/学校等）：进入时文案用「已到X」。 */
    val isArrivalPlace: Boolean
        get() = ARRIVAL_NAME_HINTS.any { name.contains(it) }

    val isPolygon: Boolean
        get() = shape == FenceShape.POLYGON && polygon.count { it.isValid() } >= 3

    /** true = 监测指定群组成员；false = 监测我自己。 */
    val isWatchingMember: Boolean
        get() = !watchDeviceId.isNullOrBlank()

    /** 列表/编辑器展示用的一句监测对象说明。 */
    fun watchText(): String = if (!isWatchingMember) {
        L10n.t("监测：我自己")
    } else {
        val group = watchGroupName?.takeIf { it.isNotBlank() } ?: L10n.t("群组")
        val member = watchName?.takeIf { it.isNotBlank() } ?: L10n.t("群成员")
        L10n.tp(L10n.t("监测："), (group), "·", (member))
    }

    /** 列表展示用的一句形状说明。 */
    fun shapeText(): String = if (isPolygon) {
        L10n.tp(L10n.t("手画围栏 · "), (polygon.size), L10n.t(" 个点"))
    } else {
        L10n.tp(L10n.t("半径 "), (radiusMeters), L10n.t(" 米"))
    }

    fun isValid(): Boolean =
        name.isNotBlank() && lat in -90.0..90.0 && lng in -180.0..180.0 &&
            radiusMeters in 10..100_000 &&
            (shape == FenceShape.CIRCLE || isPolygon)

    companion object {
        private val ARRIVAL_NAME_HINTS = listOf(
            L10n.t("家"), L10n.t("公司"), L10n.t("学校"), L10n.t("单位"), L10n.t("宿舍"), L10n.t("办公室"), "home", "work", "school",
        )

        /** 手画多边形建围栏：质心与等效半径由顶点算出，调用方只给顶点。 */
        fun polygonFence(
            recordId: String,
            name: String,
            vertices: List<FenceVertex>,
            notifyOnEnter: Boolean = true,
            notifyOnExit: Boolean = true,
            enabled: Boolean = true,
            scopeType: String = "personal",
            groupId: String? = null,
            watchDeviceId: String? = null,
            watchName: String? = null,
            watchGroupId: String? = null,
            watchGroupName: String? = null,
        ): PlaceFence {
            val clean = GeoTrack.simplifyPolygon(vertices)
            val centroid = GeoTrack.polygonCentroid(clean)
            return PlaceFence(
                recordId = recordId,
                name = name,
                lat = centroid.lat,
                lng = centroid.lng,
                radiusMeters = GeoTrack.polygonEquivalentRadiusMeters(clean)
                    .toInt().coerceIn(10, 100_000),
                notifyOnEnter = notifyOnEnter,
                notifyOnExit = notifyOnExit,
                enabled = enabled,
                shape = FenceShape.POLYGON,
                polygon = clean,
                scopeType = scopeType,
                groupId = groupId,
                watchDeviceId = watchDeviceId,
                watchName = watchName,
                watchGroupId = watchGroupId,
                watchGroupName = watchGroupName,
            )
        }
    }
}

/** 轨迹来源：位置共享自动 / 本机手动 / SOS 求助期间自动开启。 */
@Serializable
enum class TrackSource { AUTO_SHARING, MANUAL, SOS }

/**
 * 一次轨迹记录（一个会话）：共享开启自动开一段、共享结束封段；
 * 手动记录同理。只存本机（加密落盘，见 BorrowedStore），不上送。
 */
@Serializable
data class TrackSession(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val source: TrackSource = TrackSource.MANUAL,
    val points: List<TrackPoint> = emptyList(),
) {
    val isOpen: Boolean get() = endedAtMs == null
    val distanceMeters: Double get() = GeoTrack.totalDistanceMeters(points)
    val durationMs: Long
        get() = when {
            points.size >= 2 -> GeoTrack.durationMs(points)
            endedAtMs != null -> (endedAtMs - startedAtMs).coerceAtLeast(0L)
            else -> 0L
        }

    fun sourceText(): String = when (source) {
        TrackSource.AUTO_SHARING -> L10n.t("位置共享时自动记录")
        TrackSource.MANUAL -> L10n.t("手动记录")
        TrackSource.SOS -> L10n.t("SOS 求助时记录")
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
 * SOS「警方信息包」随事件上送的设备/环境信息（第六十五阶段）：
 * 发送方确认 SOS 时用新鲜设备快照 + 定位点组装，全部可空——
 * 读不到就留 null，接收方明示「未知」，绝不编造。
 * [accountMasked]/[deviceTail] 由 relay 按设备令牌盖章回传，
 * 发送方本地组装时为空；脱敏口径在服务器，本机不拼账号原文。
 * 电量不在此对象里（走事件既有 batteryPercent），充电状态在此。
 */
@Serializable
data class SosInfo(
    val deviceBrand: String? = null,
    val deviceModel: String? = null,
    val androidRelease: String? = null,
    val appVersion: String? = null,
    val networkText: String? = null,
    val wifiSsid: String? = null,
    val timeZoneId: String? = null,
    val charging: Boolean? = null,
    val speedMps: Double? = null,
    val altitudeMeters: Double? = null,
    val headingDeg: Double? = null,
    /** 定位点距发出 SOS 的秒数（位置有多旧，找人时判断可信度）。 */
    val locationAgeSec: Long? = null,
    /** relay 盖章：脱敏账号（如 138****1234 口径由服务器定）。 */
    val accountMasked: String? = null,
    /** relay 盖章：发送设备尾号。 */
    val deviceTail: String? = null,
)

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
    /** 收到的家人事件来源群名快照（界面明示「来自哪个群」用）。 */
    val groupName: String? = null,
    /**
     * SOS 事件才有：本次求助的标识，与事件 [id] 相同；SOS 实时
     * 轨迹点与结束通知都带同一个 sosId，接收方按事件 id 拉轨迹
     * 即可对齐。旧事件为 null。
     */
    val sosId: String? = null,
    /**
     * 本机事件已被 relay 确认收下的群组 id 集合（发送省略
     * groupId，relay 默认扇出全部已加入群组，响应 deliveries
     * 逐群确认）。还没确认的群组留在发件箱下一轮补投（扇出
     * 重发幂等）。旧版本事件此字段为空但 [delivered] 为 true，
     * 按已全部投递处理、不重发（避免过期 SOS 变假警报）。
     */
    val deliveredGroupIds: List<String> = emptyList(),
    /**
     * relay 响应 recipientCount：全部群组去重后的收件人数。
     * 0 = 群里只有自己，事件虽已存入信箱但没人能收到，
     * [delivered] 必须保持 false，界面不许显示已投递。
     * null = 还没投递过/旧版本无此数据。
     */
    val recipientCount: Int? = null,
    /**
     * 本机事件的上传目标群组：null = 全部已加入群组（默认扇出），
     * 非空 = 只投这一个指定群组。发出时快照落盘，之后改上传
     * 目标设置不影响已排队事件的去向；[targetGroupName] 是发出
     * 时的群名快照，上传后明示「上传到哪个群」用，群改名/退出
     * 后仍能如实显示当时投的是哪个群。旧事件为 null（全部）。
     */
    val targetGroupId: String? = null,
    val targetGroupName: String? = null,
    /**
     * 已被 relay 确认收下的群组名（与 [deliveredGroupIds] 对应，
     * 投递回执时按群组列表/回执群名写入）。上传后界面明示
     * 群名靠它，不只报「N 个群组」；旧事件为空，界面退回按
     * 当前群组列表映射 id。
     */
    val deliveredGroupNames: List<String> = emptyList(),
    /**
     * SOS 事件才有：「警方信息包」设备/环境信息（见 [SosInfo]）。
     * 本机发出时快照落盘随事件投递；收到的事件由 relay 回传
     * （含服务器盖章的脱敏账号/设备尾号）。旧事件为 null，
     * 界面明示没带信息包，不编造。
     */
    val sosInfo: SosInfo? = null,
) {
    /** 是否为从信箱收到的家人事件（而非本机发出）。 */
    @Transient
    val isReceived: Boolean
        get() = senderDeviceId != null

    /** 上传目标的一句明示：指定群组带群名，全部群组直说全部。 */
    fun uploadTargetText(): String =
        targetGroupName?.takeIf { it.isNotBlank() }
            ?.let { L10n.tp(L10n.t("指定群组「"), (it), "」") } ?: L10n.t("全部群组")

    fun titleText(): String = when (kind) {
        BorrowedEventKind.FENCE_ENTER -> L10n.tp(L10n.t("已进入「"), (placeName ?: L10n.t("地点")), "」")
        BorrowedEventKind.FENCE_EXIT -> L10n.tp(L10n.t("已离开「"), (placeName ?: L10n.t("地点")), "」")
        BorrowedEventKind.ARRIVED -> L10n.tp(L10n.t("已到"), (placeName ?: L10n.t("目的地")))
        BorrowedEventKind.SOS -> L10n.t("SOS 求助（我需要帮助）")
    }
}

/**
 * 「安全与轨迹」上传目标设置（本机记住上次选择，默认全部）：
 * [groupId] 为 null = 上传到全部已加入群组；非空 = 只上传到
 * 这一个指定群组（SOS 事件、SOS 实时轨迹、到达/离开事件
 * 都按它投，指定群时其它群收不到）。[groupName] 是选择时的
 * 群名快照，群组列表还没拉到时也能明示选的是哪个群。
 */
data class SafetyUploadTarget(
    val groupId: String? = null,
    val groupName: String? = null,
) {
    val isAllGroups: Boolean get() = groupId.isNullOrBlank()

    fun text(): String = if (isAllGroups) {
        L10n.t("全部群组")
    } else {
        L10n.tp(L10n.t("指定群组「"), (groupName?.takeIf { it.isNotBlank() } ?: L10n.t("所选群组")), "」")
    }

    companion object {
        val ALL = SafetyUploadTarget()
    }
}

/**
 * 发件箱投递口径（纯逻辑，可单测）：没选指定群组时省略
 * groupId 默认扇出全部已加入群组；选了指定群组只投该群，
 * 其它群永不补投（哪怕后来新加入别的群）。recipientCount
 * 大于 0 才算已投递（等于 0 是群里只有自己，不冒充）；
 * 部分群失败补投；过期事件不再补投（relay SOS 信箱存
 * 24 小时、其它 7 天，过期重发会变成一条新的假警报）。
 */
object EventOutboxPolicy {

    const val SOS_TTL_MS = 24L * 60L * 60L * 1000L
    const val EVENT_TTL_MS = 7L * 24L * 60L * 60L * 1000L

    fun ttlMs(kind: BorrowedEventKind): Long =
        if (kind == BorrowedEventKind.SOS) SOS_TTL_MS else EVENT_TTL_MS

    fun isExpired(event: BorrowedEvent, nowMs: Long): Boolean =
        nowMs - event.createdAtMs > ttlMs(event.kind)

    /**
     * 这条事件的目标群组集合（在当前已加入群组里取交集）：
     * 指定群组只含该群（已退出该群则为空集，事件留在发件箱
     * 等重新加入，绝不改投其它群）；没指定 = 全部已加入群组。
     */
    fun targetGroups(
        event: BorrowedEvent,
        currentGroupIds: Collection<String>,
    ): List<String> {
        val target = event.targetGroupId?.takeIf { it.isNotBlank() }
            ?: return currentGroupIds.toList()
        return if (target in currentGroupIds) listOf(target) else emptyList()
    }

    /**
     * 这条本机事件还缺哪些群组没确认。空 = 不用再投：
     * 收到的事件、已过期、或旧版本已投递（无逐群记录）都不补投。
     * 指定群组事件只看该群，其它群确认与否与它无关。
     */
    fun missingGroups(
        event: BorrowedEvent,
        currentGroupIds: Collection<String>,
        nowMs: Long,
    ): List<String> {
        if (event.isReceived) return emptyList()
        if (currentGroupIds.isEmpty()) return emptyList()
        if (isExpired(event, nowMs)) return emptyList()
        if (event.delivered && event.deliveredGroupIds.isEmpty()) {
            return emptyList()
        }
        val done = event.deliveredGroupIds.toSet()
        return targetGroups(event, currentGroupIds).filter { it !in done }
    }

    fun needsDelivery(
        event: BorrowedEvent,
        currentGroupIds: Collection<String>,
        nowMs: Long,
    ): Boolean = missingGroups(event, currentGroupIds, nowMs).isNotEmpty()
}

/**
 * 本机正在进行的 SOS 实时轨迹同步状态（发送方，落本机加密存储，
 * 进程被杀/重开应用后据此恢复记录与补传，见 SosTrackController）。
 *
 * 同意/停止口径：用户二次确认发出 SOS 即同意开启记录并同步；
 * 点「结束 SOS」立即停止记录，[pendingEnd] 置 true 后把剩余点
 * 补传完再通知群组结束，服务器确认前状态不清除、自动重试；
 * 已同步出去的点不会因结束撤回。
 */
@Serializable
data class SosTrackState(
    val sosId: String,
    /** 轨迹同步到的群组；发出时还没解析到群组时为空，同步循环里补解析。 */
    val groupIds: List<String> = emptyList(),
    /**
     * 发出 SOS 时选的上传目标：null = 全部群组（[groupIds] 随
     * 群组列表展开），非空 = 只同步到这一个指定群组（轨迹、
     * 结束通知都只投该群，其它群看不到这次 SOS 轨迹）。
     * [targetGroupName] 为发出时群名快照，界面明示同步目标用。
     */
    val targetGroupId: String? = null,
    val targetGroupName: String? = null,
    /** 当前记录段 id（TrackRecorder 的 SOS 段）；没定位权限时为 null。 */
    val sessionId: String? = null,
    val startedAtMs: Long,
    /** 已被 relay 确认收下的轨迹点总数（界面「已同步 X 个点」）。 */
    val syncedPointCount: Int = 0,
    /** 当前段内已同步到的下标（段内点只追加，下标即水位）。 */
    val syncedInSession: Int = 0,
    /** 已记录点总数估计（已同步 + 当前段未同步），结束收尾时展示。 */
    val recordedPointCount: Int = 0,
    /** true = 用户已点结束、记录已停，剩余点补传与结束通知待确认。 */
    val pendingEnd: Boolean = false,
    val endedAtMs: Long? = null,
    /** 最近一次同步失败的中文原因；成功后清掉，界面如实展示。 */
    val lastError: String? = null,
)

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

    // ------------------------------------------------------------ 多边形围栏

    /**
     * 清理手画顶点：滤无效点、去掉与上一点重合/过近（<3 米）的点、
     * 去掉与首点重合的闭合点；上限 [MAX_POLYGON_VERTICES] 个防载荷膨胀。
     */
    fun simplifyPolygon(vertices: List<FenceVertex>): List<FenceVertex> {
        val out = mutableListOf<FenceVertex>()
        for (v in vertices) {
            if (!v.isValid()) continue
            val last = out.lastOrNull()
            if (last != null &&
                distanceMeters(last.lat, last.lng, v.lat, v.lng) < 3.0
            ) {
                continue
            }
            out += v
            if (out.size >= MAX_POLYGON_VERTICES) break
        }
        while (out.size > 3) {
            val first = out.first()
            val last = out.last()
            if (distanceMeters(first.lat, first.lng, last.lat, last.lng) < 3.0) {
                out.removeAt(out.lastIndex)
            } else {
                break
            }
        }
        return out
    }

    /** 多边形质心（顶点平均，围栏尺度下足够；空列表回 0,0 由调用方校验）。 */
    fun polygonCentroid(vertices: List<FenceVertex>): FenceVertex {
        if (vertices.isEmpty()) return FenceVertex(0.0, 0.0)
        return FenceVertex(
            lat = vertices.sumOf { it.lat } / vertices.size,
            lng = vertices.sumOf { it.lng } / vertices.size,
        )
    }

    /** 等效半径：把多边形面积折成同面积圆半径，供精度门与展示。 */
    fun polygonEquivalentRadiusMeters(vertices: List<FenceVertex>): Double {
        val area = polygonAreaSquareMeters(vertices)
        if (area <= 0.0) return 50.0
        return sqrt(area / Math.PI).coerceIn(10.0, 100_000.0)
    }

    /** 鞋带公式面积：先投影到质心附近的米制平面（围栏尺度误差可忽略）。 */
    fun polygonAreaSquareMeters(vertices: List<FenceVertex>): Double {
        if (vertices.size < 3) return 0.0
        val c = polygonCentroid(vertices)
        val pts = vertices.map { toLocalMeters(c, it.lat, it.lng) }
        var sum = 0.0
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            sum += a.first * b.second - b.first * a.second
        }
        return kotlin.math.abs(sum) / 2.0
    }

    /**
     * point-in-polygon（射线法，lng 为 x、lat 为 y）。
     * 点在边上（距边 <1 米）算在内，避免站在边界上反复横跳。
     */
    fun pointInPolygon(lat: Double, lng: Double, vertices: List<FenceVertex>): Boolean {
        if (vertices.size < 3) return false
        if (distanceToPolygonEdgeMeters(lat, lng, vertices) < 1.0) return true
        var inside = false
        var j = vertices.lastIndex
        for (i in vertices.indices) {
            val xi = vertices[i].lng
            val yi = vertices[i].lat
            val xj = vertices[j].lng
            val yj = vertices[j].lat
            if ((yi > lat) != (yj > lat)) {
                val xCross = xi + (lat - yi) / (yj - yi) * (xj - xi)
                if (lng < xCross) inside = !inside
            }
            j = i
        }
        return inside
    }

    /** 点到多边形最近一条边的距离（米），迟滞判定用。 */
    fun distanceToPolygonEdgeMeters(
        lat: Double,
        lng: Double,
        vertices: List<FenceVertex>,
    ): Double {
        if (vertices.isEmpty()) return Double.MAX_VALUE
        val origin = FenceVertex(lat, lng)
        val pts = vertices.map { toLocalMeters(origin, it.lat, it.lng) }
        var best = Double.MAX_VALUE
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            best = minOf(best, pointToSegmentMeters(0.0, 0.0, a, b))
        }
        return best
    }

    /** 经纬度 → 以 [origin] 为原点的本地米制坐标 (东, 北)。 */
    private fun toLocalMeters(
        origin: FenceVertex,
        lat: Double,
        lng: Double,
    ): Pair<Double, Double> {
        val east = Math.toRadians(lng - origin.lng) * EARTH_RADIUS_METERS *
            cos(Math.toRadians(origin.lat))
        val north = Math.toRadians(lat - origin.lat) * EARTH_RADIUS_METERS
        return east to north
    }

    private fun pointToSegmentMeters(
        px: Double,
        py: Double,
        a: Pair<Double, Double>,
        b: Pair<Double, Double>,
    ): Double {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq <= 0.0) {
            0.0
        } else {
            (((px - a.first) * dx + (py - a.second) * dy) / lenSq)
                .coerceIn(0.0, 1.0)
        }
        val cx = a.first + t * dx
        val cy = a.second + t * dy
        return sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy))
    }

    const val MAX_POLYGON_VERTICES = 200

    fun humanDistance(meters: Double): String = when {
        meters < 1000 -> L10n.tp((meters.toInt()), L10n.t(" 米"))
        else -> L10n.t("%.2f 公里").format(meters / 1000.0)
    }

    fun humanDuration(ms: Long): String {
        if (ms <= 0) return L10n.t("0 分钟")
        val minutes = ms / 60_000
        return when {
            minutes < 1 -> L10n.t("不到 1 分钟")
            minutes < 60 -> L10n.tp((minutes), L10n.t(" 分钟"))
            else -> L10n.tp((minutes / 60), L10n.t(" 小时 "), (minutes % 60), L10n.t(" 分钟"))
        }
    }
}
