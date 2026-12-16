package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.session.PeerLocationData
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 成员围栏监测（给家人建围栏：盯对方进圈/出圈）：
 * - 每 60 秒读本机围栏缓存里「已启用且盯成员」
 *   （[PlaceFence.isWatchingMember]）的围栏，按被盯成员
 *   [PlaceFence.watchDeviceId] 分组；该成员没有活跃的
 *   LOCATION_SHARE outgoing 会话（等待中/进行中）时，发起
 *   一次位置请求（理由明示「围栏进出检测」）；
 * - 订阅 [InteropSessionManager.state]，对方位置
 *   （peerLocation）出现新的 capturedAtMs 时，用该位置对
 *   该成员的全部围栏做 [GeofenceEngine.evaluate] 判定，
 *   presence 按 recordId 持久化到 [BorrowedStore]（与本机
 *   围栏共用同一份状态表，recordId 不冲突）；进出变化生成
 *   事件（placeName 带成员名）落本机事件记录并弹通知，
 *   出圈由 BorrowedNotifier 走「出圈警报」渠道并响警报铃，
 *   进圈普通提醒不响铃。
 *
 * 诚实边界（不假装全天候）：
 * - 只在应用前台进程内运行：应用切后台后申请方持续会话会被
 *   宿主停掉（省电口径），进程被杀更不监测；回前台后下一轮
 *   60 秒循环会重新发起位置请求、恢复监测。没有前台服务托底。
 * - 对方须已常设授权位置共享才会免弹直接回位置；没授权时
 *   对方会收到同意弹窗，关了该项则静默拒绝——两种情况本机
 *   都拿不到位置、不判定、不误报，只会在冷却后重试请求。
 *   为免弹窗骚扰：请求没跑起来就被拒/失败/过期后，同一成员
 *   至少冷却 [TERMINAL_COOLDOWN_MS] 才再发下一次；正常跑过
 *   的会话到期结束则立即续发，不留监测空窗。
 * - 首次判定只建基线不发事件（刚开始盯时人已在圈外，不报
 *   出圈）；定位精度盖过围栏半径、位置太旧（超过
 *   [MAX_LOCATION_AGE_MS]）时不判定，宁可未知不乱报。
 * - 检测到的成员事件只存本机、只提醒本机：事件带
 *   senderDeviceId（被盯成员），发件箱口径按「收到的事件」
 *   处理、永不上传群组，不把对方的进出广播给全群。
 * - 手动停掉某成员的位置会话后，只要成员围栏还启用着，
 *   下一轮循环会重新发起；要彻底停止监测请关掉/删掉该
 *   成员围栏。
 *
 * [start] 幂等，由 InteropSessionHost 在已登录时调用；
 * 登出时 [stop]。
 */
object FenceWatchMonitor {

    /** 围栏巡检间隔：读缓存、补发缺失的位置会话。 */
    private const val POLL_INTERVAL_MS = 60_000L

    /** 请求被拒/失败/过期后的重试冷却，防对方弹窗被刷屏。 */
    private const val TERMINAL_COOLDOWN_MS = 5 * 60_000L

    /** 位置超过这个年龄不判定（旧位置冒充当前会误报进出）。 */
    private const val MAX_LOCATION_AGE_MS = 5 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var started = false
    private var appContext: Context? = null
    private var pollJob: Job? = null
    private var collectJob: Job? = null

    /** 每位成员已判定过的最新位置时间，同一点不重复判定。 */
    private val lastCapturedAtByDevice = ConcurrentHashMap<String, Long>()

    /** 成员最近一次终态（被拒/失败/过期）的 commandId 与首次见到时间。 */
    private val terminalSeenByDevice =
        ConcurrentHashMap<String, Pair<String, Long>>()

    /** 成员最近一次真正跑起来（ACTIVE）过的 commandId：这类会话
     *  到期结束立即续发；没跑起来就终态的才走冷却防弹窗刷屏。 */
    private val activeCommandIdByDevice = ConcurrentHashMap<String, String>()

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val ctx = context.applicationContext
        appContext = ctx
        pollJob = scope.launch {
            while (isActive) {
                runCatching { ensureWatchSessions(ctx) }
                delay(POLL_INTERVAL_MS)
            }
        }
        collectJob = scope.launch {
            InteropSessionManager.state.collect { state ->
                runCatching { onSessionState(ctx, state) }
            }
        }
    }

    @Synchronized
    fun stop() {
        started = false
        pollJob?.cancel()
        collectJob?.cancel()
        pollJob = null
        collectJob = null
        appContext = null
    }

    /**
     * 一轮巡检：每个被盯成员若无活跃位置会话则补发请求。
     * 活跃 = WAITING（等对方同意/常设授权判定中）或 ACTIVE
     * （位置回传中）；终态（被拒/过期/失败）冷却后才重试；
     * STOPPED（切后台被宿主停 / 手动停）视为无会话、立即补发，
     * 回前台即可恢复监测（停监测的正道是关成员围栏，见类注释）。
     */
    private fun ensureWatchSessions(ctx: Context) {
        val fences = BorrowedStore(ctx).loadLocalFences()
            .filter { it.enabled && it.isWatchingMember }
        if (fences.isEmpty()) return
        val outgoing = InteropSessionManager.state.value.outgoing.values
        val nowMs = System.currentTimeMillis()
        fences.groupBy { it.watchDeviceId.orEmpty() }
            .forEach { (deviceId, memberFences) ->
                if (deviceId.isBlank()) return@forEach
                val session = outgoing.firstOrNull {
                    it.peerDeviceId == deviceId &&
                        it.scope == ConsentScope.LOCATION_SHARE
                }
                val commandId = session?.commandId.orEmpty()
                when (session?.phase) {
                    OutgoingPhase.WAITING, OutgoingPhase.ACTIVE -> {
                        terminalSeenByDevice.remove(deviceId)
                        return@forEach
                    }
                    OutgoingPhase.REJECTED, OutgoingPhase.EXPIRED,
                    OutgoingPhase.FAILED,
                    -> {
                        if (commandId.isNotBlank() &&
                            activeCommandIdByDevice[deviceId] == commandId
                        ) {
                            // 正常跑过的会话到期/结束：立即续发。
                            activeCommandIdByDevice.remove(deviceId)
                            terminalSeenByDevice.remove(deviceId)
                        } else {
                            val seen = terminalSeenByDevice[deviceId]
                            if (seen == null || seen.first != commandId) {
                                terminalSeenByDevice[deviceId] =
                                    commandId to nowMs
                                return@forEach
                            }
                            if (nowMs - seen.second <
                                TERMINAL_COOLDOWN_MS
                            ) {
                                return@forEach
                            }
                            terminalSeenByDevice.remove(deviceId)
                        }
                    }
                    OutgoingPhase.STOPPED, null -> Unit
                }
                val memberName = memberFences
                    .firstNotNullOfOrNull { it.watchName?.takeIf { n -> n.isNotBlank() } }
                    ?: L10n.t("家人")
                InteropSessionManager.sendRequest(
                    peerDeviceId = deviceId,
                    peerName = memberName,
                    scope = ConsentScope.LOCATION_SHARE,
                    reason = L10n.tp(L10n.t("围栏进出检测：你为「"), (memberName), L10n.t("」建了")) +
                        L10n.tp((memberFences.size), L10n.t(" 个地点围栏，")) +
                        L10n.t("需要对方位置判定进圈/出圈"),
                    // 只看不存的本意；sendRequest 内部按「一次同意
                    // 全功能」口径恒申请保存，对方关保存则只看不存。
                    saveRequested = false,
                    // 后台自动监测不是机主当场发起的申请，不产生
                    // 互惠授权（阶段46-C），避免无确认扩大授权。
                    reciprocalConsent = false,
                )
            }
    }

    /** 会话状态变化：有新位置的成员逐个判定其围栏。 */
    private fun onSessionState(
        ctx: Context,
        state: InteropUiState,
    ) {
        state.outgoing.values
            .filter {
                it.scope == ConsentScope.LOCATION_SHARE &&
                    it.phase == OutgoingPhase.ACTIVE
            }
            .forEach {
                activeCommandIdByDevice[it.peerDeviceId] = it.commandId
            }
        state.outgoing.values
            .filter { it.scope == ConsentScope.LOCATION_SHARE }
            .forEach { session ->
                val location = session.peerLocation ?: return@forEach
                val deviceId = location.deviceId
                    .takeIf { it.isNotBlank() } ?: session.peerDeviceId
                val last = lastCapturedAtByDevice[deviceId] ?: 0L
                if (location.capturedAtMs <= last) return@forEach
                // 先记水位再判定：同一位置不因状态重发重复判定，
                // 判定失败/太旧也不回头补判这个点。
                lastCapturedAtByDevice[deviceId] = location.capturedAtMs
                evaluateMemberFences(ctx, deviceId, session.peerName, location)
            }
    }

    private fun evaluateMemberFences(
        ctx: Context,
        deviceId: String,
        sessionPeerName: String,
        location: PeerLocationData,
    ) {
        val nowMs = System.currentTimeMillis()
        // 太旧或明显来自未来（时钟偏差）的点不判定，不误报。
        if (nowMs - location.capturedAtMs > MAX_LOCATION_AGE_MS ||
            location.capturedAtMs - nowMs > MAX_LOCATION_AGE_MS
        ) {
            return
        }
        val store = BorrowedStore(ctx)
        val fences = store.loadLocalFences().filter {
            it.enabled && it.isWatchingMember &&
                it.watchDeviceId == deviceId
        }
        if (fences.isEmpty()) return
        val point = TrackPoint(
            lat = location.lat,
            lng = location.lng,
            capturedAtMs = location.capturedAtMs,
            accuracyMeters = location.accuracyMeters ?: 0f,
            speedMps = location.speedMps,
            altitudeMeters = location.altitudeMeters,
        )
        if (!point.isValid()) return
        val previous = store.loadFencePresence()
        val transitions = GeofenceEngine.evaluateAll(fences, point, previous)
        val presenceUpdates = mutableMapOf<String, GeofenceEngine.Presence>()
        transitions.forEach { transition ->
            if (transition.presence != GeofenceEngine.Presence.UNKNOWN) {
                presenceUpdates[transition.fence.recordId] =
                    transition.presence
            }
            if (!transition.changed) return@forEach
            val fence = transition.fence
            val kind = when (transition.presence) {
                GeofenceEngine.Presence.INSIDE -> {
                    if (!fence.notifyOnEnter) return@forEach
                    BorrowedEventKind.FENCE_ENTER
                }
                GeofenceEngine.Presence.OUTSIDE -> {
                    if (!fence.notifyOnExit) return@forEach
                    BorrowedEventKind.FENCE_EXIT
                }
                GeofenceEngine.Presence.UNKNOWN -> return@forEach
            }
            val memberName = fence.watchName?.takeIf { it.isNotBlank() }
                ?: location.displayName.takeIf { it.isNotBlank() }
                ?: sessionPeerName.takeIf { it.isNotBlank() }
                ?: L10n.t("家人")
            val event = BorrowedEvent(
                id = store.newEventId(),
                kind = kind,
                // placeName 带成员名：列表标题「已离开「妈妈·学校」」、
                // 通知标题「妈妈·学校 出圈」都含成员+围栏。
                placeName = "$memberName·${fence.name}",
                // 进出事件不带坐标：本机只需知道进没进圈，
                // 不把对方精确位置再落一份到事件记录。
                lat = null,
                lng = null,
                accuracyMeters = point.accuracyMeters.takeIf { it > 0f },
                batteryPercent = null,
                createdAtMs = nowMs,
                delivered = false,
                // 带被盯成员标识：发件箱按收到的事件处理、永不
                // 上传群组（见类注释），只提醒本机。
                senderDeviceId = deviceId,
                senderDisplayName = memberName,
                groupId = fence.watchGroupId?.takeIf { it.isNotBlank() },
                groupName = fence.watchGroupName?.takeIf { it.isNotBlank() },
            )
            store.appendEvent(event)
            // 出圈走「出圈警报」渠道并响警报铃、进圈普通提醒，
            // 统一在 BorrowedNotifier 内按 kind 处理。
            BorrowedNotifier.notifyEvent(ctx, event)
        }
        if (presenceUpdates.isNotEmpty()) {
            // 保存前重读再合并，尽量不覆盖本机围栏判定
            // （TrackRecorder / 安全卡）刚写的状态。
            store.saveFencePresence(
                store.loadFencePresence() + presenceUpdates,
            )
        }
    }
}
