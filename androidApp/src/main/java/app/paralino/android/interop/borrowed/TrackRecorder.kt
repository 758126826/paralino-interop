package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.paralino.android.interop.extras.DeviceStatusProvider
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 自动轨迹记录（位置共享开启时）+ 手动记录的统一记录器。
 *
 * 口径（不静默）：
 * - 只有本机正在向家人共享位置（InteropSessionManager.sharing 里有
 *   LOCATION_SHARE 且未过期）时才自动开一段记录；共享结束即封段。
 *   共享没开，绝不记录。
 * - 默认开启，「更多功能 → 安全与轨迹」里可关；关后共享也不记，
 *   正在记的自动段立即封段。手动记录不受此开关影响（用户点开的）。
 * - 记录期间常驻一条不可滑走的通知明示「正在记录轨迹」，界面
 *   （安全与轨迹卡）同步显示状态与已记点数。
 * - 轨迹只存本机加密存储（[BorrowedStore]），采样间隔、去重、限容
 *   在 BorrowedStore.appendTrackPointToSession。唯一上送例外是 SOS
 *   段：用户确认发出 SOS 后由 SosTrackController 把本段轨迹点批量
 *   同步给群组成员，点「结束 SOS」即停（见 [startSos] / [stopSos]）。
 * - 记录期间顺带用本机围栏缓存做进出判定（圆形+多边形，
 *   [GeofenceEngine]），事件走既有发件箱/群事件信箱投递，
 *   这样共享开着时到达/离开提醒不用打开页面也能触发。
 *
 * [start] 幂等，由全局宿主（InteropSessionHost）与安全卡共同调用；
 * 进程内一份监听，不新增前台服务（位置共享本身的会话生命周期
 * 即记录生命周期，进程被杀时段在下次启动封口）。
 */
object TrackRecorder {

    data class RecorderState(
        val recording: Boolean = false,
        val sessionId: String? = null,
        val source: TrackSource? = null,
        val startedAtMs: Long = 0L,
        val pointCount: Int = 0,
        /** 没在记录时的原因说明（界面如实展示，不假装在记）。 */
        val idleReason: String = L10n.t("位置共享开启时自动记录"),
    ) {
        fun statusText(): String = if (recording) {
            when (source) {
                TrackSource.SOS ->
                    L10n.t("SOS 进行中，正在记录实时轨迹并同步给群组成员") +
                        L10n.tp(L10n.t(" · 本段已记 "), (pointCount), L10n.t(" 个点"))
                TrackSource.AUTO_SHARING ->
                    L10n.t("位置共享中，正在自动记录轨迹") +
                        L10n.tp(L10n.t(" · 已记 "), (pointCount), L10n.t(" 个点（只存本机）"))
                else ->
                    L10n.tp(L10n.t("正在手动记录轨迹 · 已记 "), (pointCount), L10n.t(" 个点（只存本机）"))
            }
        } else {
            idleReason
        }
    }

    private const val CHANNEL_ID = "interop_track_recording"
    private const val NOTIFICATION_ID = 0x7A11

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    @Volatile
    private var started = false
    private var appContext: Context? = null
    private var store: BorrowedStore? = null
    private var listener: LocationListener? = null
    private var activeSessionId: String? = null
    private var activeSource: TrackSource? = null
    private var sharingActive = false
    private var manualActive = false
    private var sosActive = false
    private var cachedBatteryPercent: Int? = null
    private var cachedBatteryAtMs: Long = 0L

    /** 幂等启动：订阅共享状态，共享位置开/关即自动开/封记录段。 */
    @Synchronized
    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (started) return
        started = true
        val borrowedStore = BorrowedStore(ctx)
        store = borrowedStore
        // 上次进程被杀遗留的未结束段先封口，再按当前共享状态决定新段。
        runCatching { borrowedStore.closeStaleOpenSessions() }
        scope.launch {
            InteropSessionManager.state
                .map { ui ->
                    val now = System.currentTimeMillis()
                    ui.sharing.any {
                        it.scope == ConsentScope.LOCATION_SHARE &&
                            it.expiresAtMs > now
                    }
                }
                .distinctUntilChanged()
                .collect { active ->
                    sharingActive = active
                    reconcile()
                }
        }
    }

    /** 设置开关变化后调用：关掉自动记录立即封自动段，开则按共享状态补开。 */
    fun onAutoTrackSettingChanged(context: Context) {
        start(context)
        reconcile()
    }

    /** 手动记录（安全卡按钮）：与自动段共用监听，手动停不影响自动段。 */
    @Synchronized
    fun startManual(context: Context): Boolean {
        start(context)
        if (!hasLocationPermission()) {
            _state.value = RecorderState(
                idleReason = L10n.t("没有定位权限，不能记录轨迹"),
            )
            return false
        }
        manualActive = true
        reconcile()
        return _state.value.recording
    }

    @Synchronized
    fun stopManual() {
        manualActive = false
        reconcile()
    }

    fun isManualActive(): Boolean = manualActive

    /**
     * SOS 实时轨迹记录（用户确认发出 SOS 后由 SosTrackController 调用）：
     * 优先级最高，正在自动/手动记录时封旧段开 SOS 段，来源不混；
     * SOS 结束后按共享/手动状态恢复。没定位权限时不开段并返回
     * false，调用方周期重试（用户授权后自动开始），不假装在记。
     */
    @Synchronized
    fun startSos(context: Context): Boolean {
        start(context)
        sosActive = true
        reconcile()
        return _state.value.recording &&
            _state.value.source == TrackSource.SOS
    }

    /** 结束 SOS 记录（用户点「结束 SOS」）：封 SOS 段，恢复自动/手动。 */
    @Synchronized
    fun stopSos() {
        sosActive = false
        reconcile()
    }

    fun isSosActive(): Boolean = sosActive

    /**
     * 界面删除了轨迹（单段/全部）后调用：正在记录的段若已被删，
     * 按当前共享/手动状态重开新段，不留指向已删段的僵尸状态。
     */
    @Synchronized
    fun onTracksChangedExternally(context: Context) {
        start(context)
        val borrowedStore = store ?: return
        val activeId = activeSessionId
        if (activeId != null &&
            borrowedStore.loadTrackSessions().none { it.id == activeId }
        ) {
            activeSessionId = null
            activeSource = null
            listener?.let { l ->
                val manager = appContext
                    ?.getSystemService(Context.LOCATION_SERVICE)
                    as? LocationManager
                runCatching { manager?.removeUpdates(l) }
            }
            listener = null
        }
        reconcile()
    }

    // ------------------------------------------------------------ 内部

    @Synchronized
    private fun reconcile() {
        val ctx = appContext ?: return
        val borrowedStore = store ?: return
        val wantAuto = sharingActive && borrowedStore.autoTrackEnabled()
        val wantSource = when {
            sosActive -> TrackSource.SOS
            wantAuto -> TrackSource.AUTO_SHARING
            manualActive -> TrackSource.MANUAL
            else -> null
        }
        if (wantSource == null) {
            stopRecordingLocked(
                idleReason = when {
                    sharingActive && !borrowedStore.autoTrackEnabled() ->
                        L10n.t("位置共享中，但自动记录已在设置里关闭，不记录轨迹")
                    else -> L10n.t("位置共享开启时自动记录轨迹（只存本机）")
                },
            )
            return
        }
        if (!hasLocationPermission()) {
            stopRecordingLocked(
                idleReason = if (sosActive) {
                    L10n.t("SOS 进行中，但没有定位权限，实时轨迹没有在记录")
                } else {
                    L10n.t("没有定位权限，轨迹没有在记录")
                },
            )
            return
        }
        if (activeSessionId != null && activeSource == wantSource) {
            refreshStateLocked()
            return
        }
        // 来源切换（手动→共享自动等）：封旧段开新段，来源不混。
        activeSessionId?.let {
            borrowedStore.closeTrackSession(it, System.currentTimeMillis())
        }
        val session = borrowedStore.startTrackSession(
            wantSource, System.currentTimeMillis(),
        )
        activeSessionId = session.id
        activeSource = wantSource
        startLocationUpdatesLocked(ctx)
        // 立即存一个最近位置，短共享也有轨迹可看。
        lastKnownPoint(ctx)?.let { onPoint(it) }
        refreshStateLocked()
        showRecordingNotification(ctx)
    }

    @Synchronized
    private fun stopRecordingLocked(idleReason: String) {
        val ctx = appContext
        activeSessionId?.let {
            store?.closeTrackSession(it, System.currentTimeMillis())
        }
        activeSessionId = null
        activeSource = null
        listener?.let { l ->
            val manager = ctx?.getSystemService(Context.LOCATION_SERVICE)
                as? LocationManager
            runCatching { manager?.removeUpdates(l) }
        }
        listener = null
        ctx?.let { cancelRecordingNotification(it) }
        _state.value = RecorderState(idleReason = idleReason)
    }

    private fun refreshStateLocked() {
        val sessionId = activeSessionId ?: return
        val session = store?.loadTrackSessions()
            ?.firstOrNull { it.id == sessionId }
        _state.value = RecorderState(
            recording = true,
            sessionId = sessionId,
            source = activeSource,
            startedAtMs = session?.startedAtMs ?: 0L,
            pointCount = session?.points?.size ?: 0,
        )
    }

    private fun startLocationUpdatesLocked(ctx: Context) {
        if (listener != null) return
        val manager = ctx.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager ?: return
        val intervalMs = (store?.trackSampleIntervalSec() ?: 10) * 1000L
        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                onPoint(location.toTrackPoint())
            }

            @Deprecated("旧系统回调，保留空实现兼容")
            override fun onStatusChanged(
                provider: String?,
                status: Int,
                extras: Bundle?,
            ) {
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        listener = locationListener
        listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).forEach { provider ->
            runCatching {
                if (manager.isProviderEnabled(provider) &&
                    hasLocationPermission()
                ) {
                    @Suppress("MissingPermission")
                    // 显式传主线程 Looper：本记录器跑在
                    // Dispatchers.Default（无 Looper），不传
                    // 会抛错被 runCatching 吞掉、轨迹永不更新
                    // （与位置共享同一根因，阶段50-4）。
                    manager.requestLocationUpdates(
                        provider, intervalMs, 5f, locationListener,
                        Looper.getMainLooper(),
                    )
                }
            }
        }
    }

    /** 一个新位置：存轨迹点 + 围栏进出判定（事件入发件箱并投递）。 */
    @Synchronized
    private fun onPoint(point: TrackPoint) {
        val ctx = appContext ?: return
        val borrowedStore = store ?: return
        val sessionId = activeSessionId ?: return
        if (borrowedStore.appendTrackPointToSession(sessionId, point)) {
            refreshStateLocked()
        }
        evaluateFences(ctx, borrowedStore, point)
    }

    private fun evaluateFences(
        ctx: Context,
        borrowedStore: BorrowedStore,
        point: TrackPoint,
    ) {
        // 只判定监测我自己的围栏：成员围栏由 FenceWatchMonitor
        // 用对方位置判定，绝不用本机位置误判对方进出。
        val fences = borrowedStore.loadLocalFences()
            .filter { it.enabled && !it.isWatchingMember }
        if (fences.isEmpty()) return
        val previous = borrowedStore.loadFencePresence()
        val transitions = GeofenceEngine.evaluateAll(fences, point, previous)
        val nextPresence = previous.toMutableMap()
        var newEvents = 0
        val battery = runCatching {
            DeviceStatusProvider.snapshot(ctx).batteryPercent
                .takeIf { it in 0..100 }
        }.getOrNull()
        // 后台检测产生的到达/离开事件同样按用户记住的上传
        // 目标投（默认全部，指定群只投该群），发出时快照。
        val uploadTarget = borrowedStore.safetyUploadTarget()
        transitions.forEach { transition ->
            if (transition.presence != GeofenceEngine.Presence.UNKNOWN) {
                nextPresence[transition.fence.recordId] = transition.presence
            }
            val event = GeofenceEngine.eventFor(
                transition = transition,
                point = point,
                batteryPercent = battery,
                nowMs = System.currentTimeMillis(),
                eventId = borrowedStore.newEventId(),
                targetGroupId = uploadTarget.groupId,
                targetGroupName = uploadTarget.groupName,
            )
            if (event != null) {
                borrowedStore.appendEvent(event)
                BorrowedNotifier.notifyEvent(ctx, event)
                newEvents += 1
            }
        }
        borrowedStore.saveFencePresence(nextPresence)
        if (newEvents > 0) {
            scope.launch {
                runCatching { GroupEventReceiver.flushOutbox(ctx) }
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val ctx = appContext ?: return false
        return ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                ctx, Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("MissingPermission")
    private fun lastKnownPoint(ctx: Context): TrackPoint? {
        if (!hasLocationPermission()) return null
        val manager = ctx.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager ?: return null
        val location = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time } ?: return null
        // 太旧的最近位置不冒充当前轨迹起点。
        if (System.currentTimeMillis() - location.time > 5 * 60_000L) {
            return null
        }
        return location.toTrackPoint()
    }

    private fun Location.toTrackPoint(): TrackPoint = TrackPoint(
        lat = latitude,
        lng = longitude,
        capturedAtMs = if (time > 0) time else System.currentTimeMillis(),
        accuracyMeters = if (hasAccuracy()) accuracy else 0f,
        speedMps = if (hasSpeed()) speed else null,
        altitudeMeters = if (hasAltitude()) altitude else null,
        batteryPercent = currentBatteryPercent(),
    )

    /** 电量快照缓存 30 秒：轨迹点带电量供 SOS 同步，不逐点读系统。 */
    private fun currentBatteryPercent(): Int? {
        val now = System.currentTimeMillis()
        if (now - cachedBatteryAtMs < 30_000L) return cachedBatteryPercent
        cachedBatteryAtMs = now
        cachedBatteryPercent = appContext?.let { ctx ->
            runCatching {
                DeviceStatusProvider.snapshot(ctx).batteryPercent
                    .takeIf { it in 0..100 }
            }.getOrNull()
        }
        return cachedBatteryPercent
    }

    // ------------------------------------------------------------ 常驻通知

    /** 记录期间常驻通知：明示正在记录、只存本机、哪里可关。不可滑走。 */
    private fun showRecordingNotification(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                ctx, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    L10n.t("轨迹记录状态"),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = L10n.t("位置共享/手动记录期间明示正在记录轨迹")
                },
            )
        }
        val what = when (activeSource) {
            TrackSource.SOS -> L10n.t("SOS 进行中，正在记录并同步你的实时轨迹")
            TrackSource.AUTO_SHARING -> L10n.t("位置共享中，正在自动记录你的轨迹")
            else -> L10n.t("正在记录你的轨迹")
        }
        val detail = if (activeSource == TrackSource.SOS) {
            L10n.t("实时轨迹正在同步给群组成员。在「更多功能 → 安全与轨迹」") +
                L10n.t("点「结束 SOS」即停止记录与同步；已同步的轨迹不会撤回。")
        } else {
            L10n.t("轨迹只存本机、不上送。停止位置共享即停止记录；") +
                L10n.t("也可在「更多功能 → 安全与轨迹」关闭自动记录或删除轨迹。")
        }
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        val pendingIntent = launch?.let {
            PendingIntent.getActivity(
                ctx,
                NOTIFICATION_ID,
                Intent(it).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(what)
            .setContentText(detail)
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(detail),
            )
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .apply { pendingIntent?.let { setContentIntent(it) } }
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun cancelRecordingNotification(ctx: Context) {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        manager.cancel(NOTIFICATION_ID)
    }
}
