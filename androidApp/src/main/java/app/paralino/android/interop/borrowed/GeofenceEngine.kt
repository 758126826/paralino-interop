package app.paralino.android.interop.borrowed

/**
 * 围栏进出判定（自研；概念借鉴 OwnTracks regions / Traccar geofences /
 * Home Assistant zones，见 BORROWED_IDEAS.md，未复制任何上游代码）。
 *
 * 防抖三件套，避免 GPS 漂移刷屏：
 * - 迟滞：进入用半径 r，离开用 r + max(20 米, r 的 15%)；
 * - 精度门：定位精度半径大于围栏半径时不判定（宁可未知，不乱报）；
 * - 状态持久化：每个围栏记住上次在内/在外，重启不重复报进入。
 *
 * 首次判定只建立基线、不发事件（刚打开页面时人已在家，不该报「刚到家」），
 * 除非调用方明确要求 [emitInitial]。
 */
object GeofenceEngine {

    enum class Presence { INSIDE, OUTSIDE, UNKNOWN }

    data class Transition(
        val fence: PlaceFence,
        val presence: Presence,
        val distanceMeters: Double,
        /** true = 这次是进出变化（应提醒）；false = 只是基线/无变化。 */
        val changed: Boolean,
    )

    fun exitRadiusMeters(fence: PlaceFence): Double =
        fence.radiusMeters + maxOf(20.0, fence.radiusMeters * 0.15)

    /** 多边形出界迟滞带宽：已在内时越界不超过此距离仍算在内，防边界抖动。 */
    fun polygonExitBufferMeters(fence: PlaceFence): Double =
        maxOf(20.0, fence.radiusMeters * 0.15)

    /**
     * 对一个围栏判定当前位置。
     * @param previous 上次持久化的状态；null = 从未判定过。
     */
    fun evaluate(
        fence: PlaceFence,
        point: TrackPoint,
        previous: Presence?,
        emitInitial: Boolean = false,
    ): Transition {
        val distance = GeoTrack.distanceMeters(
            fence.lat, fence.lng, point.lat, point.lng,
        )
        if (!fence.enabled) {
            return Transition(fence, Presence.UNKNOWN, distance, changed = false)
        }
        // 精度太差时不判定：精度半径盖过整个围栏，进出结论不可信。
        if (point.accuracyMeters > 0f &&
            point.accuracyMeters > fence.radiusMeters
        ) {
            return Transition(
                fence, previous ?: Presence.UNKNOWN, distance, changed = false,
            )
        }
        val presence = if (fence.isPolygon) {
            // 手画多边形：point-in-polygon 判定；已在内时出界在迟滞带内
            // 仍算在内（与圆形 exitRadius 同口径）。distance 仍报到质心
            // 距离供展示，不参与判定。
            val insideNow = GeoTrack.pointInPolygon(
                point.lat, point.lng, fence.polygon,
            )
            when {
                insideNow -> Presence.INSIDE
                previous == Presence.INSIDE &&
                    GeoTrack.distanceToPolygonEdgeMeters(
                        point.lat, point.lng, fence.polygon,
                    ) <= polygonExitBufferMeters(fence) -> Presence.INSIDE
                else -> Presence.OUTSIDE
            }
        } else {
            when (previous) {
                Presence.INSIDE ->
                    if (distance > exitRadiusMeters(fence)) {
                        Presence.OUTSIDE
                    } else {
                        Presence.INSIDE
                    }
                else ->
                    if (distance <= fence.radiusMeters) {
                        Presence.INSIDE
                    } else {
                        Presence.OUTSIDE
                    }
            }
        }
        val changed = when {
            previous == null || previous == Presence.UNKNOWN -> emitInitial
            else -> presence != previous
        }
        return Transition(fence, presence, distance, changed)
    }

    /** 一次判定全部围栏，返回每个围栏的结果（调用方负责持久化与提醒）。 */
    fun evaluateAll(
        fences: List<PlaceFence>,
        point: TrackPoint,
        previousByRecordId: Map<String, Presence>,
        emitInitial: Boolean = false,
    ): List<Transition> = fences.map { fence ->
        evaluate(fence, point, previousByRecordId[fence.recordId], emitInitial)
    }

    /**
     * 把一次变化转成事件；围栏关了对应方向提醒时返回 null。
     * 常用地点（家/公司…）进入时生成 ARRIVED（到达提醒），其余生成 FENCE_ENTER。
     */
    fun eventFor(
        transition: Transition,
        point: TrackPoint,
        batteryPercent: Int?,
        nowMs: Long,
        eventId: String,
        // 上传目标快照：null = 全部群组，非空 = 只投指定群组。
        targetGroupId: String? = null,
        targetGroupName: String? = null,
    ): BorrowedEvent? {
        if (!transition.changed) return null
        val fence = transition.fence
        val kind = when (transition.presence) {
            Presence.INSIDE -> {
                if (!fence.notifyOnEnter) return null
                if (fence.isArrivalPlace) {
                    BorrowedEventKind.ARRIVED
                } else {
                    BorrowedEventKind.FENCE_ENTER
                }
            }
            Presence.OUTSIDE -> {
                if (!fence.notifyOnExit) return null
                BorrowedEventKind.FENCE_EXIT
            }
            Presence.UNKNOWN -> return null
        }
        return BorrowedEvent(
            id = eventId,
            kind = kind,
            placeName = fence.name,
            // 到达/离开事件不带坐标：对方只需知道到没到，不需要精确位置。
            lat = null,
            lng = null,
            accuracyMeters = point.accuracyMeters.takeIf { it > 0f },
            batteryPercent = batteryPercent,
            createdAtMs = nowMs,
            delivered = false,
            targetGroupId = targetGroupId?.takeIf { it.isNotBlank() },
            targetGroupName = targetGroupName
                ?.takeIf { it.isNotBlank() },
        )
    }
}
