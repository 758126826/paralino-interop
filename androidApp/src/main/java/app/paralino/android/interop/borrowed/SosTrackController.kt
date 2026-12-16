package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * SOS 实时轨迹同步（发送方，第三十五阶段）。
 *
 * 同意/停止口径（界面文案同步明示）：
 * - 用户二次确认发出 SOS 即同意：自动开启实时轨迹记录
 *   （[TrackRecorder.startSos]，SOS 段优先于自动/手动段），轨迹点
 *   每约 15 秒批量同步给群组成员，直到用户点「结束 SOS」。
 * - 点「结束 SOS」立即停止记录（[end]），剩余点补传完后
 *   POST /group/sos/end 通知群组；服务器确认前状态保留并自动
 *   重试，不假装已结束。已同步出去的点不会因结束撤回。
 * - 没网/没群组/服务器还没上线轨迹接口时，点先存本机轨迹段，
 *   联网后按水位自动补传；界面如实显示已同步点数与失败原因。
 * - 状态落本机加密存储（[BorrowedStore]），进程被杀或重开应用后
 *   [resumeIfActive] 恢复记录与补传；常驻通知由 TrackRecorder 明示。
 *
 * 同步目标：与 SOS 事件投递口径一致——发出时用户选的上传
 * 目标。默认全部群组（随已加入群组列表展开，新加入的群自动
 * 纳入）；选了指定群组则轨迹与结束通知只投该群，其它群
 * 收不到这次 SOS、也拉不到轨迹。一批点要全部目标群组都
 * 确认才推进水位，部分失败整批重发，靠服务器按 sosId+ts 去重。
 */
object SosTrackController {

    /** 界面状态：持久状态 + 是否正在同步一轮。null = 没有进行中的 SOS。 */
    data class UiState(
        val track: SosTrackState,
        val syncing: Boolean = false,
    )

    private const val TICK_INTERVAL_MS = 15_000L
    private const val RETRY_INTERVAL_MS = 30_000L
    private const val BATCH_SIZE = 50 // relay 定版每批 1..50 点
    private const val MAX_BATCHES_PER_TICK = 40

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val lock = Any()
    private val _state = MutableStateFlow<UiState?>(null)
    val state: StateFlow<UiState?> = _state.asStateFlow()

    @Volatile
    private var appContext: Context? = null
    private var loopJob: Job? = null

    /**
     * 发出 SOS 后调用：开记录 + 开始同步循环。
     * [targetGroupId] 为 null = 同步到全部群组（默认）；非空 =
     * 只同步到这一个指定群组。[targetGroupName] 是发出时群名
     * 快照，界面明示同步目标用。已有同 sosId 的进行中状态时
     * 只恢复，不重置水位、也不改目标。
     */
    fun start(
        context: Context,
        sosId: String,
        targetGroupId: String?,
        targetGroupName: String? = null,
    ) {
        val ctx = context.applicationContext
        synchronized(lock) {
            appContext = ctx
            val store = BorrowedStore(ctx)
            val existing = store.loadSosTrackState()
            if (existing == null || existing.sosId != sosId) {
                val fresh = SosTrackState(
                    sosId = sosId,
                    // groupIds 由同步循环按目标解析（全部=展开
                    // 全部群组，指定=只该群），解析前先把发件箱
                    // 补投到目标群组，轨迹才不会被 sos_not_found 拒。
                    groupIds = emptyList(),
                    targetGroupId = targetGroupId
                        ?.takeIf { it.isNotBlank() },
                    targetGroupName = targetGroupName
                        ?.takeIf { it.isNotBlank() },
                    startedAtMs = System.currentTimeMillis(),
                )
                store.saveSosTrackState(fresh)
                publish(fresh)
            } else {
                publish(existing)
            }
            if (store.loadSosTrackState()?.pendingEnd != true) {
                TrackRecorder.startSos(ctx)
            }
            ensureLoopLocked()
        }
    }

    /**
     * 应用启动/打开安全卡时调用：有未结束的 SOS 就恢复记录与同步，
     * 待结束确认的只继续补传与结束通知，不再开记录。
     */
    fun resumeIfActive(context: Context) {
        val ctx = context.applicationContext
        synchronized(lock) {
            appContext = ctx
            val existing = BorrowedStore(ctx).loadSosTrackState()
            if (existing == null) {
                _state.value = null
                return
            }
            publish(existing)
            if (!existing.pendingEnd) {
                TrackRecorder.startSos(ctx)
            }
            ensureLoopLocked()
        }
    }

    /**
     * 用户点「结束 SOS」：立即停止记录，标记待结束；
     * 剩余点补传与结束通知由同步循环完成并重试到服务器确认。
     */
    fun end(context: Context) {
        val ctx = context.applicationContext
        synchronized(lock) {
            appContext = ctx
            TrackRecorder.stopSos()
            val store = BorrowedStore(ctx)
            val existing = store.loadSosTrackState() ?: run {
                _state.value = null
                return
            }
            val ending = if (existing.pendingEnd) {
                existing
            } else {
                existing.copy(
                    pendingEnd = true,
                    endedAtMs = System.currentTimeMillis(),
                ).also { store.saveSosTrackState(it) }
            }
            publish(ending)
            ensureLoopLocked()
        }
        retryNow(context)
    }

    /** 立即同步一轮（结束收尾/界面重试按钮），不等下一轮周期。 */
    fun retryNow(context: Context) {
        synchronized(lock) {
            appContext = context.applicationContext
            ensureLoopLocked()
        }
        scope.launch { runCatching { tickOnce() } }
    }

    // ------------------------------------------------------------ 同步循环

    private fun ensureLoopLocked() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (_state.value != null) {
                val ok = runCatching { tickOnce() }.getOrDefault(false)
                if (_state.value == null) break
                delay(if (ok) TICK_INTERVAL_MS else RETRY_INTERVAL_MS)
            }
        }
    }

    /** 同步一轮；返回 false 表示本轮失败、按重试间隔退避。 */
    private suspend fun tickOnce(): Boolean = mutex.withLock {
        val ctx = appContext ?: return@withLock false
        val store = BorrowedStore(ctx)
        var track = store.loadSosTrackState() ?: run {
            _state.value = null
            return@withLock true
        }
        publish(track, syncing = true)
        try {
            // 1) 还没结束：确保 SOS 段在记录（没权限时周期重试，
            //    授权后自动开始），并认领当前段 id。
            if (!track.pendingEnd) {
                synchronized(lock) {
                    val current = store.loadSosTrackState()
                    if (current != null && !current.pendingEnd &&
                        current.sosId == track.sosId
                    ) {
                        TrackRecorder.startSos(ctx)
                    }
                }
                val recorder = TrackRecorder.state.value
                if (recorder.recording &&
                    recorder.source == TrackSource.SOS &&
                    recorder.sessionId != null &&
                    recorder.sessionId != track.sessionId
                ) {
                    // 新段（首次开启/进程重启/轨迹被删后重开）：
                    // 段内水位归零，总已同步数保留。
                    track = track.copy(
                        sessionId = recorder.sessionId,
                        syncedInSession = 0,
                    )
                    track = persist(store, track) ?: return@withLock true
                }
            }

            // 2) 同步目标按发出时选的上传目标解析（与 SOS
            //    事件投递对齐）：指定群组只同步该群，其它群
            //    永不纳入；全部群组随已加入群组列表展开，
            //    新加入的群自动纳入。
            val client = GroupEventClient(ctx)
            run {
                val targetGroupId = track.targetGroupId
                    ?.takeIf { it.isNotBlank() }
                val targetName = track.targetGroupName
                    ?.takeIf { it.isNotBlank() } ?: L10n.t("所选群组")
                when (val r = client.listGroups()) {
                    is GroupEventResult.Success -> {
                        val allGroupIds = r.data.map { it.groupId }
                        if (targetGroupId != null &&
                            targetGroupId !in allGroupIds
                        ) {
                            // 指定群组已退出/解散：轨迹不改投
                            // 其它群。还没结束时留在本机等重新
                            // 加入；已点结束则无处通知结束，清
                            // 状态（记录已停、轨迹段仍存本机），
                            // 不让界面永远卡在「正在结束」。
                            if (track.pendingEnd) {
                                synchronized(lock) {
                                    if (store.loadSosTrackState()
                                            ?.sosId == track.sosId
                                    ) {
                                        store.clearSosTrackState()
                                        _state.value = null
                                    }
                                }
                                return@withLock true
                            }
                            track = track.copy(
                                groupIds = emptyList(),
                                lastError = L10n.tp(L10n.t("指定群组「"), (targetName), L10n.t("」已不在")) +
                                    L10n.t("你的群组里，轨迹先存本机，重新加入") +
                                    L10n.t("该群后自动同步，不会改投其它群组"),
                            )
                            persist(store, track)
                            return@withLock false
                        }
                        if (allGroupIds.isEmpty() && track.pendingEnd) {
                            // 没有群组可通知结束：记录已停，直接清状态，
                            // 不让界面永远卡在「正在结束」。
                            synchronized(lock) {
                                if (store.loadSosTrackState()?.sosId ==
                                    track.sosId
                                ) {
                                    store.clearSosTrackState()
                                    _state.value = null
                                }
                            }
                            return@withLock true
                        }
                        if (allGroupIds.isEmpty()) {
                            track = track.copy(
                                lastError = L10n.t("还没加入群组，轨迹先存本机，") +
                                    L10n.t("加入群组后自动同步"),
                            )
                            persist(store, track)
                            return@withLock false
                        }
                        val resolved = if (targetGroupId != null) {
                            listOf(targetGroupId)
                        } else {
                            allGroupIds
                        }
                        val expanded = !track.groupIds
                            .containsAll(resolved)
                        if (track.groupIds != resolved) {
                            track = track.copy(groupIds = resolved)
                            track = persist(store, track)
                                ?: return@withLock true
                        }
                        if (expanded) {
                            // 新纳入的群还没收到 SOS 本体时轨迹
                            // 上传会被 relay 以 sos_not_found 拒；
                            // 先把发件箱按事件目标补投再传轨迹
                            // （指定群事件只投该群，不会外溢）。
                            runCatching {
                                GroupEventReceiver.flushOutbox(ctx)
                            }
                        }
                    }
                    is GroupEventResult.Failed -> {
                        // 群组列表拉不到但已知目标群组：照常同步
                        // 已知群组，不因一次列表失败停摆。指定
                        // 群组目标本身就是已知群组，直接用它。
                        if (track.groupIds.isEmpty() &&
                            targetGroupId != null
                        ) {
                            track = track.copy(
                                groupIds = listOf(targetGroupId),
                            )
                            track = persist(store, track)
                                ?: return@withLock true
                        }
                        if (track.groupIds.isEmpty()) {
                            track = track.copy(
                                lastError = L10n.t("还没找到要同步的群组，") +
                                    L10n.t("轨迹先存本机，联网后自动重试"),
                            )
                            persist(store, track)
                            return@withLock false
                        }
                    }
                }
            }

            // 3) 批量补传当前段未同步点（全部群组确认才推进水位）。
            val points = track.sessionId?.let { sessionId ->
                store.loadTrackSessions()
                    .firstOrNull { it.id == sessionId }?.points
            }.orEmpty()
            var index = track.syncedInSession.coerceIn(0, points.size)
            var batches = 0
            while (index < points.size &&
                batches < MAX_BATCHES_PER_TICK
            ) {
                val batch = points.subList(
                    index, minOf(index + BATCH_SIZE, points.size),
                )
                var accepted = batch.size
                for (groupId in track.groupIds) {
                    when (
                        val r = client.uploadSosTrack(
                            groupId, track.sosId, batch,
                        )
                    ) {
                        is GroupEventResult.Success ->
                            accepted = minOf(accepted, r.data)
                        is GroupEventResult.Failed -> {
                            track = track.copy(lastError = r.message)
                            persist(store, track)
                            return@withLock false
                        }
                    }
                }
                if (accepted <= 0) {
                    track = track.copy(
                        lastError = L10n.t("服务器没有接收轨迹点，稍后自动重试"),
                    )
                    persist(store, track)
                    return@withLock false
                }
                index += accepted
                batches += 1
                track = track.copy(
                    syncedInSession = index,
                    syncedPointCount = track.syncedPointCount + accepted,
                    lastError = null,
                )
                track = persist(store, track) ?: return@withLock true
                publish(track, syncing = true)
            }
            track = track.copy(
                recordedPointCount = track.syncedPointCount +
                    (points.size - index).coerceAtLeast(0),
            )
            track = persist(store, track) ?: return@withLock true

            // 4) 待结束且点已补传完：通知各群组结束，确认后清状态。
            if (track.pendingEnd && index >= points.size) {
                val endedAt = track.endedAtMs ?: System.currentTimeMillis()
                for (groupId in track.groupIds) {
                    when (
                        val r = client.endSos(
                            groupId, track.sosId, endedAt,
                        )
                    ) {
                        is GroupEventResult.Success -> Unit
                        is GroupEventResult.Failed -> {
                            track = track.copy(lastError = r.message)
                            persist(store, track)
                            return@withLock false
                        }
                    }
                }
                synchronized(lock) {
                    // 期间若已发出新的 SOS，不清新状态。
                    if (store.loadSosTrackState()?.sosId == track.sosId) {
                        store.clearSosTrackState()
                        _state.value = null
                    }
                }
            }
            true
        } finally {
            val current = _state.value
            if (current != null && current.syncing) {
                _state.value = current.copy(syncing = false)
            }
        }
    }

    /**
     * 保存并处理并发：期间发出了新 SOS 则放弃本轮（返回 null）；
     * 期间用户点了结束则把 pendingEnd 合并进来，不复活记录。
     */
    private fun persist(
        store: BorrowedStore,
        track: SosTrackState,
    ): SosTrackState? {
        val persisted = store.loadSosTrackState()
        if (persisted != null && persisted.sosId != track.sosId) {
            return null
        }
        val merged = if (persisted?.pendingEnd == true &&
            !track.pendingEnd
        ) {
            track.copy(
                pendingEnd = true,
                endedAtMs = persisted.endedAtMs ?: track.endedAtMs,
            )
        } else {
            track
        }
        store.saveSosTrackState(merged)
        return merged
    }

    private fun publish(track: SosTrackState, syncing: Boolean = false) {
        _state.value = UiState(track = track, syncing = syncing)
    }
}
