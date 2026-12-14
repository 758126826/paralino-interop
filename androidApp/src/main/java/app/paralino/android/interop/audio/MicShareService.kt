package app.paralino.android.interop.audio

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
 * 纯麦克风实时共享的前台服务（与摄像头同会话时改走 CameraShareService，
 * 类型 camera|microphone，不要同时启动两个前台服务）。
 *
 * 合规要点（全部为互通确认模式，禁止绕过）：
 * - foregroundServiceType = microphone，常驻通知明示「正在共享麦克风」
 *   并带停止、静音/取消静音按钮，共享期间用户随时可见、随时可停。
 * - 启动前必须已完成：对方本次会话明确同意（MIC_LIVE 票据校验在 MicShareController）、
 *   系统 RECORD_AUDIO 权限已授予。本类启动时再复查权限，无权限直接停服务。
 * - 共享期间系统麦克风指示器由系统显示，本模块不做任何干预；
 *   用户在系统设置收回权限时采集会报错，经 [AudioFrameSink.onError] 结束会话。
 * - 停止/销毁时释放 AudioSource 并回调审计；被系统杀掉后不自动恢复，
 *   恢复必须重新走对方确认 + 权限检查。
 *
 * Manifest 声明（接入时手动加，本任务不改现有 Manifest）：
 * ```xml
 * <uses-permission android:name="android.permission.RECORD_AUDIO" />
 * <!-- API 34+ 强制：microphone 类型前台服务的类型权限，低版本声明无害 -->
 * <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
 * <service
 *     android:name=".interop.audio.MicShareService"
 *     android:enabled="true"
 *     android:exported="false"
 *     android:foregroundServiceType="microphone" />
 * ```
 * Google Play 上架时 microphone FGS 需在 Play Console 申报用途并提供演示视频。
 */
class MicShareService : Service() {

    private var peerDeviceId: String? = null
    private var muted: Boolean = false

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSharing("用户点击通知停止")
                return START_NOT_STICKY
            }
            ACTION_SET_MUTED -> {
                muted = intent.getBooleanExtra(EXTRA_MUTED, false)
                MicShareRuntime.audioSource?.setMuted(muted)
                refreshNotification()
            }
            ACTION_REQUEST_TOGGLE_MUTE -> {
                // 通知静音按钮：转交上层经 Controller 切换（同步信令+写审计），
                // 上层再调 setMuted() 回到本服务刷新通知，避免绕过审计直接改状态。
                MicShareRuntime.onToggleMuteRequested?.invoke()
            }
            ACTION_START -> {
                peerDeviceId = intent.getStringExtra(EXTRA_PEER_DEVICE_ID)
                muted = false
                startSharing()
            }
            else -> stopSelf()
        }
        // 共享被系统杀掉后不要自动恢复：恢复必须重新确认授权。
        return START_NOT_STICKY
    }

    private fun startSharing() {
        stopping = false
        // 复查系统权限：无 RECORD_AUDIO 绝不采集。
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            MicShareRuntime.onSharingStateChanged?.invoke(false, peerDeviceId, "缺少 RECORD_AUDIO 系统权限")
            stopSelf()
            return
        }

        createNotificationChannel()
        // 先进入前台（常驻通知）再开始采集；API 34+ 还要求 Manifest 已声明
        // FOREGROUND_SERVICE_MICROPHONE 类型权限。
        val notification = buildNotification()
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                // API 34+：类型权限与运行时权限都必须已授予，否则 startForeground 抛 SecurityException。
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                // API 30~33：FOREGROUND_SERVICE_TYPE_MICROPHONE 常量自 API 30 起可用。
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            }
            else -> {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            }
        }

        // 再启动采集。AudioSource 未注入（骨架阶段）时只保持常驻通知与停止路径，
        // 不假装在采集；正式接入由上层经 MicShareRuntime 注入真实实现与帧接收端。
        val source = MicShareRuntime.audioSource
        val sink = MicShareRuntime.frameSink
        if (source != null && sink != null) {
            runCatching {
                source.start(MicShareRuntime.captureConfig, sink)
            }.onFailure { error ->
                sink.onError(error)
                stopSharing("麦克风采集启动失败：${error.message}")
                return
            }
        }
        MicShareRuntime.onSharingStateChanged?.invoke(true, peerDeviceId, null)
    }

    private fun stopSharing(reason: String) {
        if (stopping) {
            stopSelf()
            return
        }
        stopping = true
        MicShareRuntime.audioSource?.stop()
        MicShareRuntime.frameSink?.onStopped(reason)
        MicShareRuntime.onSharingStateChanged?.invoke(false, peerDeviceId, reason)
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        // 兜底释放：无论经哪条路径销毁，都不能让麦克风继续被占用。
        MicShareRuntime.audioSource?.stop()
        super.onDestroy()
    }

    private fun refreshNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, MicShareService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val muteIntent = Intent(this, MicShareService::class.java)
            .setAction(ACTION_REQUEST_TOGGLE_MUTE)
        val mutePendingIntent = PendingIntent.getService(
            this,
            REQUEST_TOGGLE_MUTE,
            muteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val peerText = peerDeviceId?.let { "正在与 $it 共享麦克风" } ?: "正在共享麦克风"
        val muteText = if (muted) "（已静音）" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("正在共享麦克风$muteText")
            .setContentText("$peerText，点「停止」可随时结束")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(
                android.R.drawable.ic_lock_silent_mode,
                if (muted) "取消静音" else "静音",
                mutePendingIntent,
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
            "麦克风共享",
            // 常驻提示必须可见，不使用低重要性把提示压下去。
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "互通麦克风共享进行中时显示，可随时停止"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "app.paralino.android.interop.audio.START"
        const val ACTION_STOP = "app.paralino.android.interop.audio.STOP"
        const val ACTION_SET_MUTED = "app.paralino.android.interop.audio.SET_MUTED"
        const val ACTION_REQUEST_TOGGLE_MUTE = "app.paralino.android.interop.audio.REQUEST_TOGGLE_MUTE"

        private const val EXTRA_PEER_DEVICE_ID = "extra_peer_device_id"
        private const val EXTRA_MUTED = "extra_muted"
        private const val CHANNEL_ID = "interop_mic_share"
        private const val NOTIFICATION_ID = 0x1A80
        private const val REQUEST_STOP = 1
        private const val REQUEST_TOGGLE_MUTE = 2

        /**
         * 启动纯麦克风共享。调用前必须已完成对方确认（票据校验）与系统权限授予，
         * 正常路径经 MicShareController.start() 调用，不要绕过 Controller 直调。
         */
        fun start(context: Context, peerDeviceId: String) {
            val intent = Intent(context, MicShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
            ContextCompat.startForegroundService(context, intent)
        }

        /** 同步静音状态到常驻通知（已通过 Controller 审计后调用）。 */
        fun setMuted(context: Context, muted: Boolean) {
            val intent = Intent(context, MicShareService::class.java)
                .setAction(ACTION_SET_MUTED)
                .putExtra(EXTRA_MUTED, muted)
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, MicShareService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}

/**
 * Service 与上层之间的运行时注入点（与 screen/ScreenShareRuntime 同风格）。
 * 正式接入时应改为 Koin 注入，这里用静态持有仅为骨架阶段避免改动现有 DI 文件。
 * 摄像头+麦克风同会话时，audioSource 同样经本处注入，采集由上层在
 * CameraShareService 启动后统一 start/stop。
 */
object MicShareRuntime {
    /** 真实采集实现（org.webrtc JavaAudioDeviceModule 或 AudioRecord，见 AudioSource TODO）。 */
    @Volatile
    var audioSource: AudioSource? = null

    /** 帧接收端，通常是 WebRTC 音频轨或编码层适配。 */
    @Volatile
    var frameSink: AudioFrameSink? = null

    @Volatile
    var captureConfig: AudioCaptureConfig = AudioCaptureConfig()

    /** 共享开始/停止时回调上层写审计（双方各记一份）并同步 Controller 状态。 */
    @Volatile
    var onSharingStateChanged: ((sharing: Boolean, peerDeviceId: String?, reason: String?) -> Unit)? =
        null

    /**
     * 通知上「静音/取消静音」被点击时回调；上层须经 MicShareController.setMuted()
     * 切换（写审计+信令同步对方 UI），不要直接改采集状态。
     */
    @Volatile
    var onToggleMuteRequested: (() -> Unit)? = null
}
