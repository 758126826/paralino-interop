package app.paralino.android.interop.audio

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
    private var notificationTitle: String? = null

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 主线程入口全兜底：startForeground 权限/后台条件不满足时
        // 抛 SecurityException，未捕获直接闪退。
        try {
            return handleStartCommand(intent)
        } catch (error: Throwable) {
            runCatching {
                MicShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.tp(L10n.t("麦克风共享启动失败："), (error.message ?: L10n.t("系统拒绝启动"))) +
                        L10n.t("（请保持应用在前台、确认麦克风权限已允许后重试）"),
                )
            }
            MicShareRuntime.signalForeground(false)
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
            ACTION_SET_MUTED -> {
                muted = intent.getBooleanExtra(EXTRA_MUTED, false)
                runCatching { MicShareRuntime.audioSource?.setMuted(muted) }
                refreshNotification()
            }
            ACTION_REQUEST_TOGGLE_MUTE -> {
                // 通知静音按钮：转交上层经 Controller 切换（同步信令+写审计），
                // 上层再调 setMuted() 回到本服务刷新通知，避免绕过审计直接改状态。
                runCatching { MicShareRuntime.onToggleMuteRequested?.invoke() }
            }
            ACTION_START -> {
                peerDeviceId = intent.getStringExtra(EXTRA_PEER_DEVICE_ID)
                notificationTitle = intent.getStringExtra(EXTRA_NOTIFICATION_TITLE)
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
            runCatching {
                MicShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.t("缺少麦克风系统权限，未开始共享（请在系统设置里允许后重新请求）"),
                )
            }
            MicShareRuntime.signalForeground(false)
            stopSelf()
            return
        }

        runCatching {
            CompactShareNotification.ensureChannel(
                context = this,
                channelId = CHANNEL_ID,
                channelName = L10n.t("麦克风共享"),
                description = L10n.t("互通麦克风共享进行中时显示，可随时停止"),
                legacyChannelId = LEGACY_CHANNEL_ID,
            )
        }
        // 先进入前台（常驻通知）再开始采集；API 34+ 还要求 Manifest 已声明
        // FOREGROUND_SERVICE_MICROPHONE 类型权限。
        val notification = buildNotification()
        CrashLog.breadcrumb(L10n.t("麦克风前台服务进入前台"))
        if (!enterForeground(notification)) {
            CrashLog.note(L10n.t("麦克风前台服务进入前台被系统拒绝"))
            runCatching {
                MicShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.t("麦克风共享启动被系统拒绝（请保持应用在前台、") +
                        L10n.t("确认麦克风权限已允许后重新请求）"),
                )
            }
            MicShareRuntime.signalForeground(false)
            stopSelf()
            return
        }
        CrashLog.stageDone(L10n.t("麦克风前台服务进入前台"))
        // 前台（microphone 类型）已真正进入，上层现在才可开
        // WebRTC 音频轨。旧顺序服务异步启动、上层立刻开轨，
        // Android 14+ 后台/常设授权时 ADM 在 microphone
        // 前台服务就绪前录音被系统拒绝，录音线程抛错闪退。
        MicShareRuntime.signalForeground(true)

        // 再启动采集。AudioSource 未注入（骨架阶段）时只保持常驻通知与停止路径，
        // 不假装在采集；正式接入由上层经 MicShareRuntime 注入真实实现与帧接收端。
        val source = MicShareRuntime.audioSource
        val sink = MicShareRuntime.frameSink
        if (source != null && sink != null) {
            runCatching {
                source.start(MicShareRuntime.captureConfig, sink)
            }.onFailure { error ->
                runCatching { sink.onError(error) }
                stopSharing(L10n.tp(L10n.t("麦克风采集启动失败："), (error.message ?: L10n.t("麦克风不可用"))))
                return
            }
        }
        runCatching {
            MicShareRuntime.onSharingStateChanged?.invoke(true, peerDeviceId, null)
        }
    }

    /**
     * 进入前台：API 30+ 只用 microphone 类型，绝不降级无类型。
     * 无类型前台服务在 Android 14+ 不具备麦克风 while-in-use
     * 资格，上层开轨后 ADM 录音被拒/抛错闪退；类型进入失败
     * 就明示失败停服务。低版本无类型参数为系统唯一接法。
     */
    private fun enterForeground(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            }.isSuccess
        }
        return runCatching {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }.isSuccess
    }

    private fun stopSharing(reason: String) {
        if (stopping) {
            stopSelf()
            return
        }
        stopping = true
        MicShareRuntime.signalForeground(false)
        runCatching { MicShareRuntime.audioSource?.stop() }
        runCatching { MicShareRuntime.frameSink?.onStopped(reason) }
        runCatching {
            MicShareRuntime.onSharingStateChanged?.invoke(false, peerDeviceId, reason)
        }
        runCatching {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        runCatching { stopSelf() }
    }

    override fun onDestroy() {
        MicShareRuntime.signalForeground(false)
        // 兜底释放：无论经哪条路径销毁，都不能让麦克风继续被占用。
        runCatching { MicShareRuntime.audioSource?.stop() }
        if (!stopping) {
            stopping = true
            runCatching { MicShareRuntime.frameSink?.onStopped(L10n.t("麦克风共享已停止")) }
            runCatching {
                MicShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.t("麦克风共享已停止"),
                )
            }
        }
        super.onDestroy()
    }

    private fun refreshNotification() {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.notify(NOTIFICATION_ID, buildNotification())
        }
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
        // 紧凑小字：一行标题 + subText 状态（静音时显示）；不写对方标识。
        return CompactShareNotification.build(
            context = this,
            channelId = CHANNEL_ID,
            smallIconRes = android.R.drawable.ic_btn_speak_now,
            title = notificationTitle ?: L10n.t("麦克风共享中 · 点击停止"),
            subText = if (muted) L10n.t("已静音") else null,
            stopPendingIntent = stopPendingIntent,
            extraActions = listOf(
                CompactShareNotification.Action(
                    iconRes = android.R.drawable.ic_lock_silent_mode,
                    title = if (muted) L10n.t("取消静音") else L10n.t("静音"),
                    pendingIntent = mutePendingIntent,
                ),
            ),
        )
    }

    companion object {
        const val ACTION_START = "app.paralino.android.interop.audio.START"
        const val ACTION_STOP = "app.paralino.android.interop.audio.STOP"
        const val ACTION_SET_MUTED = "app.paralino.android.interop.audio.SET_MUTED"
        const val ACTION_REQUEST_TOGGLE_MUTE = "app.paralino.android.interop.audio.REQUEST_TOGGLE_MUTE"

        private const val EXTRA_PEER_DEVICE_ID = "extra_peer_device_id"
        private const val EXTRA_MUTED = "extra_muted"
        private const val EXTRA_NOTIFICATION_TITLE = "extra_notification_title"
        private const val CHANNEL_ID = "interop_mic_share_v2"
        private const val LEGACY_CHANNEL_ID = "interop_mic_share"
        private const val NOTIFICATION_ID = 0x1A80
        private const val REQUEST_STOP = 1
        private const val REQUEST_TOGGLE_MUTE = 2

        /**
         * 启动纯麦克风共享。调用前必须已完成对方确认（票据校验）与系统权限授予，
         * 正常路径经 MicShareController.start() 调用，不要绕过 Controller 直调。
         */
        /** 后台启动被系统拒绝时返回 false，绝不抛回同意/权限回调闪退。 */
        fun start(
            context: Context,
            peerDeviceId: String,
            // 语音通话复用本服务时传通话标题（同摄像头服务）。
            notificationTitle: String? = null,
        ): Boolean {
            // 先建就绪闩再发启动：上层 await 它，确认 microphone
            // 前台服务真正进入后才开 WebRTC 音频轨（防竞态闪退）。
            MicShareRuntime.resetForegroundLatch()
            val intent = Intent(context, MicShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
                .putExtra(EXTRA_NOTIFICATION_TITLE, notificationTitle)
            val started = runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.isSuccess
            if (!started) MicShareRuntime.signalForeground(false)
            return started
        }

        /** 同步静音状态到常驻通知（已通过 Controller 审计后调用）。 */
        fun setMuted(context: Context, muted: Boolean): Boolean {
            val intent = Intent(context, MicShareService::class.java)
                .setAction(ACTION_SET_MUTED)
                .putExtra(EXTRA_MUTED, muted)
            return runCatching { context.startService(intent) }.isSuccess
        }

        fun stop(context: Context): Boolean {
            // stopService 后台也可调用；startService(ACTION_STOP) 后台必崩。
            val intent = Intent(context, MicShareService::class.java)
            return runCatching { context.stopService(intent) }.getOrDefault(false)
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
    /**
     * microphone 前台服务就绪闩：start() 时重建，服务真正
     * startForeground 成功后 complete(true)，任一失败路径
     * complete(false)。上层开 WebRTC 音频轨前必须 await，
     * 超时/失败明示并通知对方，绝不在前台服务就绪前录音。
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
