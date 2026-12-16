package app.paralino.android.interop.camera

import app.paralino.android.utils.L10n

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.paralino.android.interop.crash.CrashLog
import app.paralino.android.interop.notification.CompactShareNotification
import kotlinx.coroutines.CompletableDeferred

/**
 * 摄像头（可带麦克风）实时共享的前台服务。
 *
 * 合规要点（全部为互通确认模式，禁止绕过）：
 * - foregroundServiceType = camera（带麦克风时 camera|microphone），常驻通知明示
 *   「正在共享前置/后置摄像头」并带停止、切换朝向按钮，共享期间用户随时可见、随时可停。
 * - 启动前必须已完成：对方本次会话明确同意（票据校验在 CameraShareController）、
 *   系统 CAMERA 权限已授予（带麦克风时还有 RECORD_AUDIO）。本类启动时再复查权限，
 *   无权限直接停服务，绝不开始采集。
 * - 共享期间系统摄像头/麦克风指示器由系统显示，本模块不做任何干预；
 *   用户在系统设置收回权限时采集会报错，经 [VideoFrameSink.onError] 结束会话。
 * - 停止/销毁时释放 VideoSource 并回调审计；被系统杀掉后不自动恢复，
 *   恢复必须重新走对方确认 + 权限检查。
 *
 * Manifest 声明（接入时手动加，本任务不改现有 Manifest）：
 * ```xml
 * <uses-permission android:name="android.permission.CAMERA" />
 * <uses-permission android:name="android.permission.RECORD_AUDIO" />
 * <!-- API 34+ 强制：camera/microphone 类型前台服务各自的类型权限，低版本声明无害 -->
 * <uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA" />
 * <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
 * <service
 *     android:name=".interop.camera.CameraShareService"
 *     android:enabled="true"
 *     android:exported="false"
 *     android:foregroundServiceType="camera|microphone" />
 * ```
 * Google Play 上架时 camera/microphone FGS 需在 Play Console 申报用途并提供演示视频。
 */
class CameraShareService : Service() {

    private var peerDeviceId: String? = null
    private var facing: CameraFacing = CameraFacing.BACK
    private var includeMicrophone: Boolean = false
    private var notificationTitle: String? = null

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 主线程入口全兜底：startForeground 在 Android 14+ 权限/后台
        // 条件不满足时抛 SecurityException，旧实现未捕获直接闪退被看方。
        try {
            return handleStartCommand(intent)
        } catch (error: Throwable) {
            CrashLog.note(L10n.tp(L10n.t("摄像头共享服务启动失败："), (error.message ?: error.javaClass.simpleName)))
            CameraShareRuntime.signalForeground(false)
            runCatching {
                CameraShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.tp(L10n.t("摄像头共享启动失败："), (error.message ?: L10n.t("系统拒绝启动"))) +
                        L10n.t("（请保持应用在前台、确认摄像头权限已允许后重试）"),
                )
            }
            runCatching { stopSelf() }
            return START_NOT_STICKY
        }
    }

    private fun handleStartCommand(intent: Intent?): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSharing(L10n.t("用户点击通知停止"))
                return START_NOT_STICKY
            }
            ACTION_SWITCH_FACING -> {
                val target = CameraFacing.fromNameOrNull(intent.getStringExtra(EXTRA_FACING))
                if (target != null && target != facing) {
                    facing = target
                    // 朝向授权已由 Controller 校验；这里只执行切换并刷新常驻通知文案。
                    runCatching {
                        CameraShareRuntime.videoSource?.switchFacing(target)
                    }.onFailure { error ->
                        runCatching {
                            CameraShareRuntime.onSharingStateChanged?.invoke(
                                false,
                                peerDeviceId,
                                L10n.tp(L10n.t("切换摄像头失败："), (error.message ?: L10n.t("设备不支持"))),
                            )
                        }
                    }
                    refreshNotification()
                }
            }
            ACTION_REQUEST_SWITCH -> {
                // 通知切换按钮：只转交上层做目标朝向票据校验，不直接切换。
                val target = CameraFacing.fromNameOrNull(intent.getStringExtra(EXTRA_FACING))
                if (target != null) {
                    runCatching {
                        CameraShareRuntime.onSwitchFacingRequested?.invoke(target)
                    }
                }
            }
            ACTION_START -> {
                peerDeviceId = intent.getStringExtra(EXTRA_PEER_DEVICE_ID)
                facing = CameraFacing.fromNameOrNull(intent.getStringExtra(EXTRA_FACING))
                    ?: CameraFacing.BACK
                includeMicrophone = intent.getBooleanExtra(EXTRA_INCLUDE_MICROPHONE, false)
                notificationTitle = intent.getStringExtra(EXTRA_NOTIFICATION_TITLE)
                startSharing()
            }
            else -> stopSelf()
        }
        // 共享被系统杀掉后不要自动恢复：恢复必须重新确认授权。
        return START_NOT_STICKY
    }

    private fun startSharing() {
        stopping = false
        // 复查系统权限：无 CAMERA（或带麦克风时无 RECORD_AUDIO）绝不采集。
        if (!hasPermission(Manifest.permission.CAMERA) ||
            (includeMicrophone && !hasPermission(Manifest.permission.RECORD_AUDIO))
        ) {
            CameraShareRuntime.signalForeground(false)
            runCatching {
                CameraShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.t("缺少摄像头/麦克风系统权限，未开始共享（请在系统设置里允许后重新请求）"),
                )
            }
            stopSelf()
            return
        }

        runCatching {
            CompactShareNotification.ensureChannel(
                context = this,
                channelId = CHANNEL_ID,
                channelName = L10n.t("摄像头共享"),
                description = L10n.t("互通摄像头/麦克风共享进行中时显示，可随时停止"),
                legacyChannelId = LEGACY_CHANNEL_ID,
            )
        }
        // 先进入前台（常驻通知）再开始采集；API 34+ 还要求 Manifest 已声明
        // FOREGROUND_SERVICE_CAMERA / FOREGROUND_SERVICE_MICROPHONE 类型权限。
        val notification = buildNotification()
        CrashLog.breadcrumb(L10n.t("摄像头前台服务进入前台"))
        if (!enterForeground(notification)) {
            // 降级提示而不是闪退：多为应用在后台被系统限制 camera 类型
            // 前台服务、或权限刚被收回。回传上层明示并停服务，
            // 上层据此通知发起方并结束会话。
            CrashLog.note(L10n.t("摄像头前台服务进入前台被系统拒绝"))
            CameraShareRuntime.signalForeground(false)
            runCatching {
                CameraShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.t("摄像头共享启动被系统拒绝（请保持应用在前台、") +
                        L10n.t("确认摄像头权限已允许后重新请求）"),
                )
            }
            stopSelf()
            return
        }
        CrashLog.stageDone(L10n.t("摄像头前台服务进入前台"))
        // camera 类型前台已真正进入，上层现在才可开 Camera2 采集。
        // 旧顺序服务异步启动、上层立刻 startCapture，Android 14+
        // 常设授权/后台时摄像头 while-in-use 资格未就绪，
        // Camera2 打开被拒甚至 native 崩（与麦克风同类竞态，
        // 麦克风已加就绪闩、摄像头此前漏了）。
        CameraShareRuntime.signalForeground(true)

        // 再启动采集。VideoSource 未注入（骨架阶段）时只保持常驻通知与停止路径，
        // 不假装在采集；正式接入由上层经 CameraShareRuntime 注入真实实现与帧接收端。
        val source = CameraShareRuntime.videoSource
        val sink = CameraShareRuntime.frameSink
        if (source != null && sink != null) {
            runCatching {
                source.start(facing, CameraShareRuntime.captureConfig, sink)
            }.onFailure { error ->
                runCatching { sink.onError(error) }
                stopSharing(L10n.tp(L10n.t("摄像头采集启动失败："), (error.message ?: L10n.t("摄像头不可用"))))
                return
            }
        }
        runCatching {
            CameraShareRuntime.onSharingStateChanged?.invoke(true, peerDeviceId, null)
        }
    }

    /**
     * 进入前台两级降级：完整类型 → 仅 camera，绝不降无类型。
     * API 34+ 类型权限与运行时权限都必须已授予，否则抛
     * SecurityException；带麦克风时麦克风权限缺失先降为纯摄像头。
     * 无类型前台服务在 Android 14+ 不具备摄像头 while-in-use
     * 资格，上层开 Camera2 后被系统拒绝/崩溃（与麦克风同理），
     * 类型进入失败就明示失败停服务。低版本无类型参数为系统唯一接法。
     */
    private fun enterForeground(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return runCatching {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            }.isSuccess
        }
        val masks = listOf(
            foregroundServiceTypeMask(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
        ).distinct()
        for (mask in masks) {
            if (runCatching {
                    startForeground(NOTIFICATION_ID, notification, mask)
                }.isSuccess
            ) {
                return true
            }
        }
        return false
    }

    private fun foregroundServiceTypeMask(): Int {
        var mask = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (includeMicrophone) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return mask
    }

    private fun stopSharing(reason: String) {
        if (stopping) {
            stopSelf()
            return
        }
        stopping = true
        CameraShareRuntime.signalForeground(false)
        runCatching { CameraShareRuntime.videoSource?.stop() }
        runCatching { CameraShareRuntime.frameSink?.onStopped(reason) }
        runCatching {
            CameraShareRuntime.onSharingStateChanged?.invoke(false, peerDeviceId, reason)
        }
        runCatching {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        runCatching { stopSelf() }
    }

    override fun onDestroy() {
        CameraShareRuntime.signalForeground(false)
        // 兜底释放：无论经哪条路径销毁，都不能让摄像头继续被占用。
        runCatching { CameraShareRuntime.videoSource?.stop() }
        if (!stopping) {
            stopping = true
            runCatching { CameraShareRuntime.frameSink?.onStopped(L10n.t("摄像头共享已停止")) }
            runCatching {
                CameraShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.t("摄像头共享已停止"),
                )
            }
        }
        super.onDestroy()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun refreshNotification() {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, CameraShareService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 通知上的切换按钮只发「请求切换」：目标朝向的票据校验由上层监听
        // CameraShareRuntime.onSwitchFacingRequested 后经 Controller 完成，
        // 校验通过再调 switchFacing() 回到本服务，避免绕过授权直接切换。
        val switchIntent = Intent(this, CameraShareService::class.java)
            .setAction(ACTION_REQUEST_SWITCH)
            .putExtra(EXTRA_FACING, facing.opposite().name)
        val switchPendingIntent = PendingIntent.getService(
            this,
            REQUEST_SWITCH,
            switchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 紧凑小字：一行标题 + subText 状态（朝向/含麦克风）；不写对方标识。
        val subText = if (includeMicrophone) {
            L10n.tp((facing.displayName), L10n.t(" · 含麦克风"))
        } else {
            facing.displayName
        }
        return CompactShareNotification.build(
            context = this,
            channelId = CHANNEL_ID,
            smallIconRes = android.R.drawable.ic_menu_camera,
            title = notificationTitle ?: L10n.t("摄像头共享中 · 点击停止"),
            subText = subText,
            stopPendingIntent = stopPendingIntent,
            extraActions = listOf(
                CompactShareNotification.Action(
                    iconRes = android.R.drawable.ic_menu_revert,
                    title = L10n.tp(L10n.t("切换到"), (facing.opposite().displayName)),
                    pendingIntent = switchPendingIntent,
                ),
            ),
        )
    }

    companion object {
        const val ACTION_START = "app.paralino.android.interop.camera.START"
        const val ACTION_STOP = "app.paralino.android.interop.camera.STOP"
        const val ACTION_SWITCH_FACING = "app.paralino.android.interop.camera.SWITCH_FACING"
        const val ACTION_REQUEST_SWITCH = "app.paralino.android.interop.camera.REQUEST_SWITCH"

        private const val EXTRA_PEER_DEVICE_ID = "extra_peer_device_id"
        private const val EXTRA_FACING = "extra_facing"
        private const val EXTRA_INCLUDE_MICROPHONE = "extra_include_microphone"
        private const val EXTRA_NOTIFICATION_TITLE = "extra_notification_title"
        private const val CHANNEL_ID = "interop_camera_share_v2"
        private const val LEGACY_CHANNEL_ID = "interop_camera_share"
        private const val NOTIFICATION_ID = 0x1A7F
        private const val REQUEST_STOP = 1
        private const val REQUEST_SWITCH = 2

        /**
         * 启动共享。调用前必须已完成对方确认（票据校验）与系统权限授予，
         * 正常路径经 CameraShareController.start() 调用，不要绕过 Controller 直调。
         */
        /**
         * 返回是否成功发出启动请求。Android 12+ 应用在后台时
         * startForegroundService 抛 ForegroundServiceStartNotAllowedException，
         * 必须在这里兜住转成失败结果，绝不抛回同意/权限回调闪退。
         */
        fun start(
            context: Context,
            peerDeviceId: String,
            facing: CameraFacing,
            includeMicrophone: Boolean,
            // 视频通话复用本服务时传通话标题，常驻通知如实
            // 显示「视频通话中」，不冒充摄像头共享。
            notificationTitle: String? = null,
        ): Boolean {
            // 先建就绪闩再发启动：上层 await 它，确认 camera 前台
            // 服务真正进入后才开 Camera2（防竞态闪退，同麦克风）。
            CameraShareRuntime.resetForegroundLatch()
            val intent = Intent(context, CameraShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
                .putExtra(EXTRA_FACING, facing.name)
                .putExtra(EXTRA_INCLUDE_MICROPHONE, includeMicrophone)
                .putExtra(EXTRA_NOTIFICATION_TITLE, notificationTitle)
            val started = runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.isSuccess
            if (!started) CameraShareRuntime.signalForeground(false)
            return started
        }

        /** 执行已通过授权校验的朝向切换（见通知切换按钮的说明）。 */
        fun switchFacing(context: Context, facing: CameraFacing): Boolean {
            val intent = Intent(context, CameraShareService::class.java)
                .setAction(ACTION_SWITCH_FACING)
                .putExtra(EXTRA_FACING, facing.name)
            // 后台 startService 抛 IllegalStateException，兜住转失败结果。
            return runCatching { context.startService(intent) }.isSuccess
        }

        fun stop(context: Context): Boolean {
            // stopService 后台也可调用；旧实现 startService(ACTION_STOP)
            // 在应用切后台后停止必抛 IllegalStateException 闪退。
            val intent = Intent(context, CameraShareService::class.java)
            return runCatching { context.stopService(intent) }.getOrDefault(false)
        }
    }
}

/**
 * Service 与上层之间的运行时注入点（与 screen/ScreenShareRuntime 同风格）。
 * 正式接入时应改为 Koin 注入，这里用静态持有仅为骨架阶段避免改动现有 DI 文件。
 */
object CameraShareRuntime {
    /**
     * camera 前台服务就绪闩：start() 时重建，服务真正
     * startForeground 成功后 complete(true)，任一失败路径
     * complete(false)。上层开 Camera2 前必须 await，
     * 超时/失败明示并通知对方，绝不在前台服务就绪前开相机。
     */
    @Volatile
    var foregroundLatch: CompletableDeferred<Boolean>? = null
        private set

    fun resetForegroundLatch() {
        foregroundLatch = CompletableDeferred()
    }

    fun signalForeground(ready: Boolean) {
        runCatching { foregroundLatch?.complete(ready) }
    }

    /** 真实采集实现（org.webrtc Camera2Capturer 或 CameraX，见 VideoSource TODO）。 */
    @Volatile
    var videoSource: VideoSource? = null

    /** 帧接收端，通常是 WebRTC 视频轨适配层。 */
    @Volatile
    var frameSink: VideoFrameSink? = null

    @Volatile
    var captureConfig: VideoCaptureConfig = VideoCaptureConfig()

    /** 共享开始/停止时回调上层写审计（双方各记一份）并同步 Controller 状态。 */
    @Volatile
    var onSharingStateChanged: ((sharing: Boolean, peerDeviceId: String?, reason: String?) -> Unit)? =
        null

    /**
     * 通知上「切换朝向」被点击时回调；上层须先校验目标朝向票据，
     * 通过后经 CameraShareController.switchFacing() 执行，不通过则保持原朝向。
     */
    @Volatile
    var onSwitchFacingRequested: ((target: CameraFacing) -> Unit)? = null
}
