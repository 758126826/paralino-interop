package app.paralino.android.interop.camera

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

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

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSharing("用户点击通知停止")
                return START_NOT_STICKY
            }
            ACTION_SWITCH_FACING -> {
                val target = CameraFacing.fromNameOrNull(intent.getStringExtra(EXTRA_FACING))
                if (target != null && target != facing) {
                    facing = target
                    // 朝向授权已由 Controller 校验；这里只执行切换并刷新常驻通知文案。
                    CameraShareRuntime.videoSource?.switchFacing(target)
                    refreshNotification()
                }
            }
            ACTION_REQUEST_SWITCH -> {
                // 通知切换按钮：只转交上层做目标朝向票据校验，不直接切换。
                val target = CameraFacing.fromNameOrNull(intent.getStringExtra(EXTRA_FACING))
                if (target != null) {
                    CameraShareRuntime.onSwitchFacingRequested?.invoke(target)
                }
            }
            ACTION_START -> {
                peerDeviceId = intent.getStringExtra(EXTRA_PEER_DEVICE_ID)
                facing = CameraFacing.fromNameOrNull(intent.getStringExtra(EXTRA_FACING))
                    ?: CameraFacing.BACK
                includeMicrophone = intent.getBooleanExtra(EXTRA_INCLUDE_MICROPHONE, false)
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
            CameraShareRuntime.onSharingStateChanged?.invoke(false, peerDeviceId, "缺少摄像头/麦克风系统权限")
            stopSelf()
            return
        }

        createNotificationChannel()
        // 先进入前台（常驻通知）再开始采集；API 34+ 还要求 Manifest 已声明
        // FOREGROUND_SERVICE_CAMERA / FOREGROUND_SERVICE_MICROPHONE 类型权限。
        val notification = buildNotification()
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                // API 34+：类型权限与运行时权限都必须已授予，否则 startForeground 抛 SecurityException。
                startForeground(NOTIFICATION_ID, notification, foregroundServiceTypeMask())
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                // API 30~33：FOREGROUND_SERVICE_TYPE_CAMERA/MICROPHONE 常量自 API 30 起可用。
                startForeground(NOTIFICATION_ID, notification, foregroundServiceTypeMask())
            }
            else -> {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            }
        }

        // 再启动采集。VideoSource 未注入（骨架阶段）时只保持常驻通知与停止路径，
        // 不假装在采集；正式接入由上层经 CameraShareRuntime 注入真实实现与帧接收端。
        val source = CameraShareRuntime.videoSource
        val sink = CameraShareRuntime.frameSink
        if (source != null && sink != null) {
            runCatching {
                source.start(facing, CameraShareRuntime.captureConfig, sink)
            }.onFailure { error ->
                sink.onError(error)
                stopSharing("摄像头采集启动失败：${error.message}")
                return
            }
        }
        CameraShareRuntime.onSharingStateChanged?.invoke(true, peerDeviceId, null)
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
        CameraShareRuntime.videoSource?.stop()
        CameraShareRuntime.frameSink?.onStopped(reason)
        CameraShareRuntime.onSharingStateChanged?.invoke(false, peerDeviceId, reason)
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        // 兜底释放：无论经哪条路径销毁，都不能让摄像头继续被占用。
        CameraShareRuntime.videoSource?.stop()
        super.onDestroy()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun refreshNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification())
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
        val peerText = peerDeviceId?.let { "正在与 $it 共享${facing.displayName}" }
            ?: "正在共享${facing.displayName}"
        val micText = if (includeMicrophone) "（含麦克风）" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("正在共享${facing.displayName}$micText")
            .setContentText("$peerText，点「停止」可随时结束")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(
                android.R.drawable.ic_menu_revert,
                "切换到${facing.opposite().displayName}",
                switchPendingIntent,
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "摄像头共享",
            // 常驻提示必须可见，不使用低重要性把提示压下去。
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "互通摄像头/麦克风共享进行中时显示，可随时停止"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "app.paralino.android.interop.camera.START"
        const val ACTION_STOP = "app.paralino.android.interop.camera.STOP"
        const val ACTION_SWITCH_FACING = "app.paralino.android.interop.camera.SWITCH_FACING"
        const val ACTION_REQUEST_SWITCH = "app.paralino.android.interop.camera.REQUEST_SWITCH"

        private const val EXTRA_PEER_DEVICE_ID = "extra_peer_device_id"
        private const val EXTRA_FACING = "extra_facing"
        private const val EXTRA_INCLUDE_MICROPHONE = "extra_include_microphone"
        private const val CHANNEL_ID = "interop_camera_share"
        private const val NOTIFICATION_ID = 0x1A7F
        private const val REQUEST_STOP = 1
        private const val REQUEST_SWITCH = 2

        /**
         * 启动共享。调用前必须已完成对方确认（票据校验）与系统权限授予，
         * 正常路径经 CameraShareController.start() 调用，不要绕过 Controller 直调。
         */
        fun start(
            context: Context,
            peerDeviceId: String,
            facing: CameraFacing,
            includeMicrophone: Boolean,
        ) {
            val intent = Intent(context, CameraShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
                .putExtra(EXTRA_FACING, facing.name)
                .putExtra(EXTRA_INCLUDE_MICROPHONE, includeMicrophone)
            ContextCompat.startForegroundService(context, intent)
        }

        /** 执行已通过授权校验的朝向切换（见通知切换按钮的说明）。 */
        fun switchFacing(context: Context, facing: CameraFacing) {
            val intent = Intent(context, CameraShareService::class.java)
                .setAction(ACTION_SWITCH_FACING)
                .putExtra(EXTRA_FACING, facing.name)
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CameraShareService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}

/**
 * Service 与上层之间的运行时注入点（与 screen/ScreenShareRuntime 同风格）。
 * 正式接入时应改为 Koin 注入，这里用静态持有仅为骨架阶段避免改动现有 DI 文件。
 */
object CameraShareRuntime {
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
