package app.paralino.android.interop.borrowed

import android.content.Context
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 本机存储：轨迹点、围栏状态、事件发件箱。
 * 全部在应用私有 SharedPreferences，不上送、不进公共目录；
 * 用户在卡片上点「清除」即删。容量封顶防无限增长。
 */
class BorrowedStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    // ------------------------------------------------------------ 轨迹

    fun loadTrack(): List<TrackPoint> {
        val raw = prefs.getString(KEY_TRACK, null) ?: return emptyList()
        val points = runCatching {
            json.decodeFromString<List<TrackPoint>>(raw)
        }.getOrDefault(emptyList())
        return GeoTrack.normalize(points)
    }

    /**
     * 追加一个轨迹点。距上一点太近（<5 米）且间隔太短（<10 秒）时跳过，
     * 避免静止时刷出几千个同点。返回是否真的存了。
     */
    fun appendTrackPoint(point: TrackPoint): Boolean {
        if (!point.isValid()) return false
        val current = loadTrack()
        val last = current.lastOrNull()
        if (last != null) {
            val moved = GeoTrack.distanceMeters(last, point)
            val elapsed = point.capturedAtMs - last.capturedAtMs
            if (moved < 5.0 && elapsed < 10_000L) return false
            if (elapsed < 0L) return false
        }
        val next = (current + point).takeLast(MAX_TRACK_POINTS)
        prefs.edit().putString(KEY_TRACK, json.encodeToString(next)).apply()
        return true
    }

    fun clearTrack() {
        prefs.edit().remove(KEY_TRACK).apply()
    }

    // ------------------------------------------------------------ 围栏状态

    fun loadFencePresence(): Map<String, GeofenceEngine.Presence> {
        val raw = prefs.getString(KEY_FENCE_STATE, null) ?: return emptyMap()
        return raw.split('\n').mapNotNull { line ->
            val parts = line.split('=', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val presence = runCatching {
                GeofenceEngine.Presence.valueOf(parts[1])
            }.getOrNull() ?: return@mapNotNull null
            parts[0] to presence
        }.toMap()
    }

    fun saveFencePresence(states: Map<String, GeofenceEngine.Presence>) {
        val raw = states.entries.joinToString("\n") { "${it.key}=${it.value.name}" }
        prefs.edit().putString(KEY_FENCE_STATE, raw).apply()
    }

    // ------------------------------------------------------------ 事件发件箱

    fun loadEvents(): List<BorrowedEvent> {
        val raw = prefs.getString(KEY_EVENTS, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<BorrowedEvent>>(raw)
        }.getOrDefault(emptyList())
            .sortedByDescending { it.createdAtMs }
    }

    fun appendEvent(event: BorrowedEvent) {
        val next = (listOf(event) + loadEvents()).take(MAX_EVENTS)
        prefs.edit().putString(KEY_EVENTS, json.encodeToString(next)).apply()
    }

    /** 清除本机事件记录与家人动态；游标与已见集合保留，防重复弹通知。 */
    fun clearEvents() {
        prefs.edit().remove(KEY_EVENTS).remove(KEY_RECEIVED).apply()
    }

    /** 发件箱里还没投递成功的本机事件（旧到新，逐条重试）。 */
    fun pendingEvents(): List<BorrowedEvent> =
        loadEvents()
            .filter { !it.delivered && !it.isReceived }
            .sortedBy { it.createdAtMs }

    /** relay 信箱确认收下后回写投递状态（至少一个群组收下即算投递）。 */
    fun markDelivered(eventId: String) {
        val current = loadEvents()
        if (current.none { it.id == eventId && !it.delivered }) return
        val next = current.map {
            if (it.id == eventId) it.copy(delivered = true) else it
        }
        prefs.edit().putString(KEY_EVENTS, json.encodeToString(next)).apply()
    }

    // ------------------------------------------------------------ 家人动态

    fun loadReceived(): List<BorrowedEvent> {
        val raw = prefs.getString(KEY_RECEIVED, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<BorrowedEvent>>(raw)
        }.getOrDefault(emptyList())
            .sortedByDescending { it.createdAtMs }
    }

    fun appendReceived(event: BorrowedEvent) {
        val current = loadReceived()
        if (current.any { it.id == event.id && it.groupId == event.groupId }) return
        val next = (listOf(event) + current).take(MAX_EVENTS)
        prefs.edit().putString(KEY_RECEIVED, json.encodeToString(next)).apply()
    }

    // ------------------------------------------------------------ 信箱游标与防重

    /** 某群组已拉取到的服务器序号游标（0 = 还没拉过）。 */
    fun groupCursor(groupId: String): Long =
        prefs.getLong(KEY_CURSOR_PREFIX + groupId, 0L)

    fun saveGroupCursor(groupId: String, cursor: Long) {
        if (cursor > groupCursor(groupId)) {
            prefs.edit().putLong(KEY_CURSOR_PREFIX + groupId, cursor).apply()
        } else if (cursor < groupCursor(groupId)) {
            // 服务器游标自愈（存储重置等）时允许回退，避免卡死漏收。
            prefs.edit().putLong(KEY_CURSOR_PREFIX + groupId, cursor).apply()
        }
    }

    /**
     * 标记一条家人事件已见；返回 true 表示第一次见（应弹通知），
     * false 表示已见过（重复拉取/回执失败重试时不重复弹）。
     */
    @Synchronized
    fun markSeen(groupId: String, eventId: String): Boolean {
        val key = groupId + "\n" + eventId
        val seen = prefs.getStringSet(KEY_SEEN, emptySet())?.toMutableSet()
            ?: mutableSetOf()
        if (key in seen) return false
        seen += key
        val trimmed = if (seen.size > MAX_SEEN) {
            seen.drop(seen.size - MAX_SEEN).toSet()
        } else {
            seen
        }
        prefs.edit().putStringSet(KEY_SEEN, trimmed).apply()
        return true
    }

    fun newEventId(): String =
        "bev-" + UUID.randomUUID().toString().replace("-", "")

    private companion object {
        const val PREFS_NAME = "interop_borrowed_safety"
        const val KEY_TRACK = "track_points_v1"
        const val KEY_FENCE_STATE = "fence_presence_v1"
        const val KEY_EVENTS = "events_v1"
        const val KEY_RECEIVED = "received_events_v1"
        const val KEY_CURSOR_PREFIX = "group_event_cursor_"
        const val KEY_SEEN = "group_event_seen_v1"

        /** 约 10 秒一个点时可存两天多；超限丢最旧。 */
        const val MAX_TRACK_POINTS = 20_000
        const val MAX_EVENTS = 200
        const val MAX_SEEN = 1000
    }
}
