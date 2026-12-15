package app.paralino.android.interop.borrowed

import android.content.Context
import app.paralino.android.interop.parity.ParityPayloadCodec
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 本机存储：轨迹会话、围栏本机缓存、围栏状态、事件发件箱、轨迹设置。
 * 全部在应用私有 SharedPreferences，不上送、不进公共目录；
 * 轨迹与围栏缓存再经本机 Keystore AES-GCM 加密落盘
 * （[ParityPayloadCodec]，与 parity 载荷同一把本机密钥），
 * 旧版明文轨迹首次读取时自动迁移成一段手动记录会话。
 * 用户在卡片上点「删除/清除」即删。容量封顶防无限增长。
 */
class BorrowedStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    // ------------------------------------------------------------ 加密落盘

    /** JSON 文本加密后存；Keystore 异常时退回私有目录明文（旧行为），不丢数据。 */
    private fun putEncrypted(key: String, rawJson: String) {
        val stored = runCatching {
            ENCRYPTED_PREFIX + ParityPayloadCodec.encode(
                buildJsonObject { put("raw", rawJson) },
            )
        }.getOrDefault(rawJson)
        prefs.edit().putString(key, stored).apply()
    }

    private fun getDecrypted(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        if (!stored.startsWith(ENCRYPTED_PREFIX)) return stored
        val payload = ParityPayloadCodec.decode(
            stored.removePrefix(ENCRYPTED_PREFIX),
        ) ?: return null
        return (payload["raw"] as? kotlinx.serialization.json.JsonPrimitive)
            ?.content
    }

    // ------------------------------------------------------------ 轨迹会话

    /** 全部轨迹会话（旧→新）。旧版单列表轨迹在此迁移为一段已结束的手动记录。 */
    @Synchronized
    fun loadTrackSessions(): List<TrackSession> {
        val raw = getDecrypted(KEY_TRACK_SESSIONS)
        if (raw != null) {
            return runCatching {
                json.decodeFromString<List<TrackSession>>(raw)
            }.getOrDefault(emptyList())
                .map { it.copy(points = GeoTrack.normalize(it.points)) }
                .sortedBy { it.startedAtMs }
        }
        val legacyRaw = prefs.getString(KEY_TRACK, null) ?: return emptyList()
        val legacyPoints = runCatching {
            json.decodeFromString<List<TrackPoint>>(legacyRaw)
        }.getOrDefault(emptyList())
        val normalized = GeoTrack.normalize(legacyPoints)
        if (normalized.isEmpty()) return emptyList()
        val migrated = listOf(
            TrackSession(
                id = "track-legacy",
                startedAtMs = normalized.first().capturedAtMs,
                endedAtMs = normalized.last().capturedAtMs,
                source = TrackSource.MANUAL,
                points = normalized,
            ),
        )
        saveTrackSessions(migrated)
        prefs.edit().remove(KEY_TRACK).apply()
        return migrated
    }

    /** 保存会话并限容：最多 [MAX_TRACK_SESSIONS] 段、总点数 [MAX_TRACK_POINTS]，超限丢最旧。 */
    @Synchronized
    fun saveTrackSessions(sessions: List<TrackSession>) {
        var trimmed = sessions
            .sortedBy { it.startedAtMs }
            .map { it.copy(points = GeoTrack.normalize(it.points).takeLast(MAX_POINTS_PER_SESSION)) }
            .takeLast(MAX_TRACK_SESSIONS)
        while (trimmed.sumOf { it.points.size } > MAX_TRACK_POINTS &&
            trimmed.size > 1
        ) {
            trimmed = trimmed.drop(1)
        }
        if (trimmed.size == 1 &&
            trimmed.first().points.size > MAX_TRACK_POINTS
        ) {
            trimmed = listOf(
                trimmed.first().copy(
                    points = trimmed.first().points.takeLast(MAX_TRACK_POINTS),
                ),
            )
        }
        putEncrypted(KEY_TRACK_SESSIONS, json.encodeToString(trimmed))
    }

    /** 开一段新轨迹（先封掉未结束的旧段，避免两段同时打开）。 */
    @Synchronized
    fun startTrackSession(source: TrackSource, nowMs: Long): TrackSession {
        val sessions = loadTrackSessions().map {
            if (it.isOpen) it.copy(endedAtMs = nowMs) else it
        }
        val session = TrackSession(
            id = "track-" + UUID.randomUUID().toString().replace("-", ""),
            startedAtMs = nowMs,
            source = source,
        )
        saveTrackSessions(sessions + session)
        return session
    }

    @Synchronized
    fun closeTrackSession(sessionId: String, nowMs: Long) {
        val sessions = loadTrackSessions()
        if (sessions.none { it.id == sessionId && it.isOpen }) return
        saveTrackSessions(
            sessions.map {
                if (it.id == sessionId && it.isOpen) {
                    it.copy(endedAtMs = maxOf(nowMs, it.startedAtMs))
                } else {
                    it
                }
            },
        )
    }

    /** 进程被杀后遗留的未结束段：下次启动封段（结束时间取最后一点）。 */
    @Synchronized
    fun closeStaleOpenSessions() {
        val sessions = loadTrackSessions()
        if (sessions.none { it.isOpen }) return
        saveTrackSessions(
            sessions.map {
                if (it.isOpen) {
                    it.copy(
                        endedAtMs = it.points.lastOrNull()?.capturedAtMs
                            ?: it.startedAtMs,
                    )
                } else {
                    it
                }
            },
        )
    }

    /**
     * 往一段轨迹追加点，采样去重：
     * - 精度差于 200 米的点不存（漂移点会把里程算假）；
     * - 距上一点 <10 米且间隔 <采样间隔不存；
     * - 静止（<5 米）时 30 秒才存一个心跳点。
     * 返回是否真的存了。
     */
    @Synchronized
    fun appendTrackPointToSession(sessionId: String, point: TrackPoint): Boolean {
        if (!point.isValid()) return false
        if (point.accuracyMeters > 200f) return false
        val sessions = loadTrackSessions()
        val session = sessions.firstOrNull { it.id == sessionId } ?: return false
        val last = session.points.lastOrNull()
        if (last != null) {
            val moved = GeoTrack.distanceMeters(last, point)
            val elapsed = point.capturedAtMs - last.capturedAtMs
            if (elapsed < 0L) return false
            if (moved < 5.0 && elapsed < 30_000L) return false
            if (moved < 10.0 &&
                elapsed < trackSampleIntervalSec() * 1000L
            ) {
                return false
            }
        }
        saveTrackSessions(
            sessions.map {
                if (it.id == sessionId) {
                    it.copy(points = it.points + point)
                } else {
                    it
                }
            },
        )
        return true
    }

    @Synchronized
    fun deleteTrackSession(sessionId: String) {
        saveTrackSessions(loadTrackSessions().filter { it.id != sessionId })
    }

    /** 清除全部轨迹（含旧版单列表）。 */
    @Synchronized
    fun clearTrack() {
        prefs.edit().remove(KEY_TRACK).remove(KEY_TRACK_SESSIONS).apply()
    }

    // ------------------------------------------------------------ 轨迹兼容口径

    /** 全部轨迹点（旧调用方口径）；新界面请用 [loadTrackSessions]。 */
    fun loadTrack(): List<TrackPoint> =
        GeoTrack.normalize(loadTrackSessions().flatMap { it.points })

    /** 追加到当前打开的段；没有打开的段则开一段手动记录。 */
    @Synchronized
    fun appendTrackPoint(point: TrackPoint): Boolean {
        val open = loadTrackSessions().lastOrNull { it.isOpen }
            ?: startTrackSession(TrackSource.MANUAL, point.capturedAtMs)
        return appendTrackPointToSession(open.id, point)
    }

    // ------------------------------------------------------------ 轨迹设置

    /** 位置共享时自动记录轨迹：默认开，设置里可关（关后共享也不记）。 */
    fun autoTrackEnabled(): Boolean =
        prefs.getBoolean(KEY_AUTO_TRACK, true)

    fun setAutoTrackEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_TRACK, enabled).apply()
    }

    /** 采样间隔（秒）：5 / 10 / 30 / 60，默认 10。 */
    fun trackSampleIntervalSec(): Int =
        prefs.getInt(KEY_SAMPLE_INTERVAL_SEC, 10)
            .takeIf { it in SAMPLE_INTERVAL_CHOICES } ?: 10

    fun setTrackSampleIntervalSec(seconds: Int) {
        if (seconds in SAMPLE_INTERVAL_CHOICES) {
            prefs.edit().putInt(KEY_SAMPLE_INTERVAL_SEC, seconds).apply()
        }
    }

    // ------------------------------------------------------------ 上传目标群组

    /**
     * 「安全与轨迹」上传目标（SOS / 实时轨迹 / 到达离开事件）：
     * 默认全部群组；用户选了指定群组后记住上次选择，下次打开
     * 卡片与 SOS 确认框都按上次的来。只存群 id + 群名快照。
     */
    fun safetyUploadTarget(): SafetyUploadTarget {
        val groupId = prefs.getString(KEY_UPLOAD_TARGET_GROUP_ID, null)
            ?.takeIf { it.isNotBlank() } ?: return SafetyUploadTarget.ALL
        return SafetyUploadTarget(
            groupId = groupId,
            groupName = prefs.getString(KEY_UPLOAD_TARGET_GROUP_NAME, null)
                ?.takeIf { it.isNotBlank() },
        )
    }

    fun setSafetyUploadTarget(target: SafetyUploadTarget) {
        val editor = prefs.edit()
        if (target.isAllGroups) {
            editor.remove(KEY_UPLOAD_TARGET_GROUP_ID)
                .remove(KEY_UPLOAD_TARGET_GROUP_NAME)
        } else {
            editor.putString(KEY_UPLOAD_TARGET_GROUP_ID, target.groupId)
            editor.putString(
                KEY_UPLOAD_TARGET_GROUP_NAME,
                target.groupName?.takeIf { it.isNotBlank() },
            )
        }
        editor.apply()
    }

    // ------------------------------------------------------------ 围栏本机缓存

    /**
     * 本机围栏缓存：relay parity 记录的本机副本 + 断网时建/改的
     * 待同步围栏。共享记录期间靠它做进出判定（不依赖每次拉服务器），
     * 列表页拉到服务器记录后回写刷新。
     */
    @Synchronized
    fun loadLocalFences(): List<PlaceFence> {
        val raw = getDecrypted(KEY_LOCAL_FENCES) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<PlaceFence>>(raw)
        }.getOrDefault(emptyList()).filter { it.isValid() }
    }

    @Synchronized
    fun saveLocalFences(fences: List<PlaceFence>) {
        putEncrypted(
            KEY_LOCAL_FENCES,
            json.encodeToString(
                fences.filter { it.isValid() }
                    .distinctBy { it.recordId }
                    .take(MAX_LOCAL_FENCES),
            ),
        )
    }

    @Synchronized
    fun upsertLocalFence(fence: PlaceFence) {
        saveLocalFences(
            loadLocalFences().filter { it.recordId != fence.recordId } + fence,
        )
    }

    @Synchronized
    fun removeLocalFence(recordId: String) {
        saveLocalFences(loadLocalFences().filter { it.recordId != recordId })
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
        // 同步落盘：本机发出的 SOS 事件 id 是发送方排除的依据，
        // apply 异步写丢失后，自己的 SOS 会被当家人求助拉回
        // 本机挂红卡/计未读（发送方不该收到自己的提醒）。
        prefs.edit().putString(KEY_EVENTS, json.encodeToString(next))
            .commit()
    }

    /**
     * 清除本机事件记录与家人动态；游标、已见集合与已处理 SOS
     * 历史归档（SosAlertStore 独立存储）保留：清完立刻更新
     * 版本也不会让已确认消除的提醒复活，历史记录仍可查。
     * 同步落盘，防清除没落盘就被杀进程/升级。
     */
    fun clearEvents() {
        prefs.edit().remove(KEY_EVENTS).remove(KEY_RECEIVED).commit()
    }

    /** 删除本机一条事件记录（只删本机记录，不撤回已投递事件）。 */
    @Synchronized
    fun deleteOwnEvent(eventId: String): Boolean {
        val current = loadEvents()
        val next = current.filterNot { it.id == eventId }
        if (next.size == current.size) return false
        prefs.edit().putString(KEY_EVENTS, json.encodeToString(next)).commit()
        return true
    }

    /**
     * 删除一条家人动态副本。游标与已见记录保留，服务器重拉
     * 不会把已删记录带回来；SOS 还须由调用方记已处理并删
     * 历史归档，防主页红卡/记录页复活。
     */
    @Synchronized
    fun deleteReceivedEvent(eventId: String, groupId: String?): Boolean {
        val current = loadReceived()
        val next = current.filterNot {
            it.id == eventId && (groupId == null || it.groupId == groupId)
        }
        if (next.size == current.size) return false
        prefs.edit().putString(KEY_RECEIVED, json.encodeToString(next)).commit()
        return true
    }

    /**
     * 发件箱里还没投递到目标群组的本机事件（旧到新）。
     * 口径见 [EventOutboxPolicy]：指定群组只投该群，全部群组
     * 部分已确认的只补投缺的群，过期不补投，旧版本已投递不重发。
     */
    fun pendingEvents(currentGroupIds: Collection<String>): List<BorrowedEvent> {
        val nowMs = System.currentTimeMillis()
        return loadEvents()
            .filter { EventOutboxPolicy.needsDelivery(it, currentGroupIds, nowMs) }
            .sortedBy { it.createdAtMs }
    }

    /**
     * relay 扇出响应回写：[groupIds] 是 deliveries 里确认收下
     * 的群组，并入已确认集合；[recipientCount] 大于 0 才置
     * [BorrowedEvent.delivered]，等于 0（群里只有自己）保持
     * false 并记录人数，界面明示没人能收到、不冒充已投递。
     * 已存入全部群组但人数为 0 时不再重试扇出（后来加入的
     * 成员拉信箱能看到已存事件）；新加入别的群组时
     * missingGroups 非空会再补投。
     */
    fun markDelivered(
        eventId: String,
        groupIds: Collection<String>,
        recipientCount: Int?,
        groupNames: Collection<String> = emptyList(),
    ) {
        val current = loadEvents()
        if (current.none { it.id == eventId }) return
        val next = current.map {
            if (it.id == eventId) {
                val mergedRecipients = when {
                    recipientCount == null -> it.recipientCount
                    it.recipientCount == null -> recipientCount
                    else -> maxOf(it.recipientCount, recipientCount)
                }
                it.copy(
                    delivered = (mergedRecipients ?: 0) > 0 ||
                        (recipientCount == null && groupIds.isNotEmpty()),
                    deliveredGroupIds =
                        (it.deliveredGroupIds + groupIds).distinct(),
                    // 群名一并落盘：上传后明示「上传到哪个群」，
                    // 不依赖之后还能拉到群组列表映射 id。
                    deliveredGroupNames =
                        (it.deliveredGroupNames + groupNames)
                            .filter { name -> name.isNotBlank() }
                            .distinct(),
                    recipientCount = mergedRecipients,
                )
            } else {
                it
            }
        }
        prefs.edit().putString(KEY_EVENTS, json.encodeToString(next))
            .commit()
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
        // 裁剪保 SOS：未处理 SOS 本体被围栏/到达事件挤出上限
        // 会让主页红卡无故消失（提醒被吞）；已处理 SOS 本体
        // 是历史回填的依据。SOS 单独封顶，其余事件照常淘汰。
        val next = ReceivedEventTrim.trim(listOf(event) + current)
        // 同步落盘：收到即落盘再记已见/弹通知，确认处理后
        // 立刻更新版本也不丢事件本体与已处理过滤的依据。
        prefs.edit().putString(KEY_RECEIVED, json.encodeToString(next))
            .commit()
    }

    // ------------------------------------------------------------ 信箱游标与防重

    /** 某群组已拉取到的服务器序号游标（0 = 还没拉过）。 */
    fun groupCursor(groupId: String): Long =
        prefs.getLong(KEY_CURSOR_PREFIX + groupId, 0L)

    fun saveGroupCursor(groupId: String, cursor: Long) {
        if (cursor != groupCursor(groupId)) {
            // 服务器游标自愈（存储重置等）时允许回退，避免
            // 卡死漏收。同步落盘：游标丢失会让升级后整段
            // 重拉，已确认的事件有机会被误判为新事件。
            prefs.edit().putLong(KEY_CURSOR_PREFIX + groupId, cursor)
                .commit()
        }
    }

    /**
     * 标记一条家人事件已见；返回 true 表示第一次见（应弹通知），
     * false 表示已见过（重复拉取/回执失败重试时不重复弹）。
     *
     * 跨版本不丢：同步落盘（commit），确认后立刻更新版本/
     * 进程被杀也不丢已见记录，升级后不重复提醒；有序清单
     * （JSON 数组）与旧 StringSet 双写、读取取并集——
     * StringSet 无序，封顶裁剪会随机丢记录（可能正好丢掉
     * 刚确认的那条），有序清单只淘汰最旧的，旧版本写的
     * 记录升级后照样认。
     */
    @Synchronized
    fun markSeen(groupId: String, eventId: String): Boolean {
        val key = groupId + "\n" + eventId
        val seen = seenOrdered()
        if (key in seen) return false
        val next = (seen + key).takeLast(MAX_SEEN)
        prefs.edit()
            .putString(KEY_SEEN_ORDERED, json.encodeToString(next))
            .putStringSet(KEY_SEEN, next.toSet())
            .commit()
        return true
    }

    /** 已见有序清单 ∪ 旧 StringSet（旧版本记录），保序去重。 */
    private fun seenOrdered(): List<String> {
        val ordered = prefs.getString(KEY_SEEN_ORDERED, null)
            ?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }
                    .getOrDefault(emptyList())
            }.orEmpty()
        val legacy = prefs.getStringSet(KEY_SEEN, emptySet()).orEmpty()
        return (ordered + legacy.filter { it !in ordered }).distinct()
    }

    fun newEventId(): String =
        "bev-" + UUID.randomUUID().toString().replace("-", "")

    // ------------------------------------------------------------ SOS 轨迹同步状态

    /** 正在进行的 SOS 同步状态（加密落盘）；没有进行中的 SOS 时 null。 */
    @Synchronized
    fun loadSosTrackState(): SosTrackState? {
        val raw = getDecrypted(KEY_SOS_TRACK) ?: return null
        return runCatching {
            json.decodeFromString<SosTrackState>(raw)
        }.getOrNull()?.takeIf { it.sosId.isNotBlank() }
    }

    @Synchronized
    fun saveSosTrackState(state: SosTrackState) {
        putEncrypted(KEY_SOS_TRACK, json.encodeToString(state))
    }

    /** SOS 结束且服务器已确认后清除；清除后不再记录/同步。 */
    @Synchronized
    fun clearSosTrackState() {
        prefs.edit().remove(KEY_SOS_TRACK).apply()
    }

    private companion object {
        const val PREFS_NAME = "interop_borrowed_safety"
        const val KEY_TRACK = "track_points_v1"
        const val KEY_TRACK_SESSIONS = "track_sessions_v1"
        const val KEY_LOCAL_FENCES = "local_fences_v1"
        const val KEY_AUTO_TRACK = "auto_track_enabled_v1"
        const val KEY_SAMPLE_INTERVAL_SEC = "track_sample_interval_sec_v1"
        const val ENCRYPTED_PREFIX = "enc1:"
        const val KEY_FENCE_STATE = "fence_presence_v1"
        const val KEY_EVENTS = "events_v1"
        const val KEY_RECEIVED = "received_events_v1"
        const val KEY_CURSOR_PREFIX = "group_event_cursor_"
        // 已见键名跨版本冻结：改名等于丢弃已见记录，升级后
        // 已确认消除的事件提醒会全部复活。
        const val KEY_SEEN = "group_event_seen_v1"
        const val KEY_SEEN_ORDERED = "group_event_seen_ordered_v1"
        const val KEY_SOS_TRACK = "sos_track_state_v1"
        const val KEY_UPLOAD_TARGET_GROUP_ID = "safety_upload_target_group_id_v1"
        const val KEY_UPLOAD_TARGET_GROUP_NAME = "safety_upload_target_group_name_v1"

        /** 约 10 秒一个点时可存两天多；超限丢最旧段。 */
        const val MAX_TRACK_POINTS = 20_000
        const val MAX_POINTS_PER_SESSION = 5_000
        const val MAX_TRACK_SESSIONS = 60
        const val MAX_LOCAL_FENCES = 100
        val SAMPLE_INTERVAL_CHOICES = listOf(5, 10, 30, 60)
        const val MAX_EVENTS = 200
        // 已见封顶只淘汰最旧的：1000 条在多群高频事件下
        // 可能淘汰掉仍在 relay 30 天保留期内的记录，升级
        // 重拉时重复弹通知；5000 条短键私有目录可承受。
        const val MAX_SEEN = 5000
    }
}

/**
 * 家人动态裁剪纯口径（可单测）：SOS 事件单独封顶保留，
 * 其余事件按新→旧封顶。入参顺序即新→旧（appendReceived
 * 把新事件放最前），结果保持原顺序。
 */
object ReceivedEventTrim {

    const val MAX_OTHER_EVENTS = 200
    const val MAX_SOS_EVENTS = 300

    fun trim(events: List<BorrowedEvent>): List<BorrowedEvent> {
        var sosKept = 0
        var otherKept = 0
        return events.filter { event ->
            if (event.kind == BorrowedEventKind.SOS) {
                sosKept += 1
                sosKept <= MAX_SOS_EVENTS
            } else {
                otherKept += 1
                otherKept <= MAX_OTHER_EVENTS
            }
        }
    }
}
