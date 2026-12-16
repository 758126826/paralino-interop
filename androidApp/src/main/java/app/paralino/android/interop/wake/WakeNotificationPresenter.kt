package app.paralino.android.interop.wake

import app.paralino.android.utils.L10n

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.paralino.android.interop.model.ConsentRequest
import app.paralino.android.interop.notification.NotificationCategory
import app.paralino.android.interop.notification.NotificationChannelPrefs

/**
 * 唤醒确认通知：全屏意图通知 + 普通高优先级通知兜底。
 *
 * 铁律：
 * - 唤醒后必须弹确认，对方同意才开始会话。通知上的「查看并确认」只是打开
 *   确认界面（展示请求方/范围/理由/保存申请），不是同意本身；
 *   采集（摄像头/麦克风/屏幕）只能在用户在确认界面明确同意、
 *   且走完系统权限/MediaProjection 弹窗后启动。Android 14+ 后台启动
 *   camera/mic/mediaProjection FGS 本就受限、须用户交互，本设计与之对齐，
 *   不做任何绕过（无无障碍、无悬浮窗、无静默启动）。
 * - 通知文案不泄露内容细节：标题/正文用通用文案，不写请求方昵称、
 *   不写具体范围（不写「对方想看你的摄像头」）、不写理由；
 *   锁屏可见性 VISIBILITY_PRIVATE。细节只在解锁进入确认界面后展示。
 * - 超时自动撤销：setTimeoutAfter + 本地 Handler 兜底，到期回调 TIMED_OUT、
 *   撤通知、回睡；划掉通知（deleteIntent）同样按 TIMED_OUT 处理，
 *   绝不把「没看见/划掉」当同意。
 *
 * 接线现状（阶段44-1 核查）：本类尚未接入实际流程（无实例化
 * 调用），实际首次同意提醒走 CategoryNotifiers.notifyInteropRequest
 * （已挂 fullScreenIntent + 高优先级横幅 + 未处理再次提醒 +
 * 呈现方式回执）。本类划掉即 TIMED_OUT 的口径与实际流程
 * 「划掉未处理、不等于拒绝」不同，接入前须先对齐，勿直接启用。
 *
 * 全屏意图（USE_FULL_SCREEN_INTENT）：
 * - Manifest 须声明该权限（接入时手动加，见 WAKE.md，本骨架未改 Manifest）。
 * - Android 14+ 默认只有来电/闹钟类应用自动获得全屏意图权限，其他应用
 *   须用户在系统设置中手动授予；每次发通知前用
 *   [NotificationManager.canUseFullScreenIntent] 检查（API 34+），
 *   被拒/未授予时自动降级为普通高优先级通知（heads-up），不报错、不重试轰炸。
 * - 引导用户授予时用 [fullScreenIntentSettingsIntent] 跳系统设置页，
 *   只在用户主动开启「唤醒确认」功能时引导一次，不反复弹窗索取。
 * - 不冒充来电类别骗取全屏权限：category 用 MESSAGE，不用 CALL。
 *   Google Play 对 USE_FULL_SCREEN_INTENT 有政策审核，上架前须申报用途。
 */
class WakeNotificationPresenter(
    private val context: Context,
    /**
     * 确认界面 Activity（接入层提供，如 MainActivity 的互通确认页或专用页）。
     * 收到 [EXTRA_COMMAND_ID] 后从 [WakeConsentRuntime] 取待确认请求展示；
     * 用户明确同意/拒绝后调用 [WakeConsentRuntime.resolve]。
     * 该 Activity 须在 Manifest 声明 exported=false（通知 PendingIntent
     * 以本应用身份启动，不需要 exported=true）。
     */
    private val consentActivityClass: Class<*>,
) : WakeConsentPresenter {

    enum class PresentedAs {
        /** 全屏意图已发出（锁屏时直接拉起确认界面）。 */
        FULL_SCREEN_INTENT,

        /** 无全屏权限，降级为高优先级通知（heads-up + 通知栏）。 */
        HIGH_PRIORITY_NOTIFICATION,

        /** 通知权限被拒，通知发不出去；命令将超时/过期，绝不静默开始会话。 */
        NOTIFICATION_PERMISSION_DENIED,

        /**
         * 主人在通知设置关了「互通请求提醒」：不弹通知，
         * 命令照常等超时/过期按拒绝，绝不静默开始会话。
         */
        SUPPRESSED_BY_SETTING,
    }

    override fun present(
        command: WakeCommand,
        request: ConsentRequest,
        onDecision: (WakeConsentDecision) -> Unit,
    ) {
        presentWithResult(command, request, onDecision)
    }

    fun presentWithResult(
        command: WakeCommand,
        request: ConsentRequest,
        onDecision: (WakeConsentDecision) -> Unit,
    ): PresentedAs {
        val now = System.currentTimeMillis()
        val deadline = PowerPolicy.consentDeadline(command, now)
        WakeConsentRuntime.register(command, request, deadline, onDecision)
        scheduleTimeout(command.commandId, deadline)

        if (!NotificationChannelPrefs.isEnabled(
                context, NotificationCategory.INTEROP_REQUEST,
            )
        ) {
            // 主人关了互通请求通知：不弹，等超时按拒绝回执。
            return PresentedAs.SUPPRESSED_BY_SETTING
        }
        if (!hasNotificationPermission()) {
            // 发不出通知就不打扰、更不静默同意：等超时回调 TIMED_OUT 回执。
            return PresentedAs.NOTIFICATION_PERMISSION_DENIED
        }
        ensureChannel()

        val consentIntent = consentPendingIntent(command.commandId, ACTION_OPEN_CONSENT)
        val useFullScreen = canUseFullScreenIntent()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            // 通用文案：不写谁、不写什么范围、不写理由（见类注释）。
            // 第五阶段紧凑化只缩短文案、去时间显示；唤醒确认不是常驻提示，
            // 保留 IMPORTANCE_HIGH/heads-up/全屏意图与醒目确认操作，不弱化。
            .setContentTitle(L10n.t("互通请求 · 待确认"))
            .setContentText(L10n.t("点开确认或拒绝"))
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(consentIntent)
            .apply {
                if (useFullScreen) {
                    // 第二参数 highPriority=true：锁屏/息屏时拉起确认界面，
                    // 解锁使用中则以 heads-up 呈现，系统决定，不强行打断。
                    setFullScreenIntent(consentIntent, true)
                }
            }
            // 「查看并确认」打开确认界面（不是同意本身）；「拒绝」直接回执拒绝。
            .addAction(0, L10n.t("查看并确认"), consentIntent)
            .addAction(
                0,
                L10n.t("拒绝"),
                actionPendingIntent(command.commandId, ACTION_REJECT),
            )
            .setDeleteIntent(actionPendingIntent(command.commandId, ACTION_TIMEOUT))
            .setTimeoutAfter((deadline - now).coerceAtLeast(1_000L))
            .build()

        NotificationManagerCompat.from(context)
            .notify(notificationId(command.commandId), notification)
        return if (useFullScreen) {
            PresentedAs.FULL_SCREEN_INTENT
        } else {
            PresentedAs.HIGH_PRIORITY_NOTIFICATION
        }
    }

    /** 主动撤销某条命令的确认通知（如会话已由其他路径处理）。 */
    fun cancel(commandId: String) {
        NotificationManagerCompat.from(context).cancel(notificationId(commandId))
    }

    /**
     * Android 14+ 检查全屏意图权限；低版本声明了 USE_FULL_SCREEN_INTENT 即授予。
     * 每次发通知前都查：用户可能随时在系统设置里收回。
     */
    fun canUseFullScreenIntent(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.canUseFullScreenIntent()
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            L10n.t("互通请求确认"),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = L10n.t("对方发起互通会话时弹出确认；同意前不会开始任何共享")
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun consentPendingIntent(commandId: String, action: String): PendingIntent {
        val intent = Intent(context, consentActivityClass).apply {
            this.action = action
            putExtra(EXTRA_COMMAND_ID, commandId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode(commandId, action),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionPendingIntent(commandId: String, action: String): PendingIntent {
        val intent = Intent(context, WakeActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_COMMAND_ID, commandId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(commandId, action),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun scheduleTimeout(commandId: String, deadline: Long) {
        val delay = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
        Handler(Looper.getMainLooper()).postDelayed({
            // deleteIntent 可能不触发（通知权限被拒/系统回收），Handler 兜底；
            // 进程被杀则靠中继过期推进 EXPIRED，发起方不会无限等待。
            WakeConsentRuntime.resolve(commandId, WakeConsentDecision.TIMED_OUT)
            cancel(commandId)
        }, delay)
    }

    companion object {
        const val CHANNEL_ID = "interop_wake_consent"
        const val EXTRA_COMMAND_ID = "app.paralino.android.interop.wake.COMMAND_ID"
        const val ACTION_OPEN_CONSENT = "app.paralino.android.interop.wake.OPEN_CONSENT"
        const val ACTION_REJECT = "app.paralino.android.interop.wake.REJECT"
        const val ACTION_TIMEOUT = "app.paralino.android.interop.wake.TIMEOUT"

        fun notificationId(commandId: String): Int =
            NOTIFICATION_ID_BASE + (commandId.hashCode() and 0x0FFF)

        private fun requestCode(commandId: String, action: String): Int =
            commandId.hashCode() * 31 + action.hashCode()

        private const val NOTIFICATION_ID_BASE = 0x574B_0000 // "WK" 前缀避开既有通知 ID 段

        /**
         * Android 14+ 跳「全屏通知」系统设置页的 Intent（用户手动授予）。
         * 低版本返回 null（声明权限即授予，无需引导）。
         */
        fun fullScreenIntentSettingsIntent(context: Context): Intent? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
            return Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }
}

/**
 * 待确认请求运行时注册表：通知动作/确认界面与 WakeCommandClient 回调之间的桥。
 * 只存内存：进程被杀后待确认请求不恢复（命令过期后中继推进 EXPIRED，
 * 发起方重新发起），绝不进程重启后自动同意或自动恢复会话。
 * 正式接入时可换 Koin 单例，接口保持不变。
 */
object WakeConsentRuntime {

    class PendingConsent(
        val command: WakeCommand,
        val request: ConsentRequest,
        val deadline: Long,
        private val onDecision: (WakeConsentDecision) -> Unit,
    ) {
        @Volatile
        var resolved: Boolean = false
            private set

        /** 只回调一次；重复点击/超时竞态时后到者返回 false。 */
        @Synchronized
        fun resolve(decision: WakeConsentDecision): Boolean {
            if (resolved) return false
            resolved = true
            onDecision(decision)
            return true
        }
    }

    private val pending = mutableMapOf<String, PendingConsent>()

    @Synchronized
    fun register(
        command: WakeCommand,
        request: ConsentRequest,
        deadline: Long,
        onDecision: (WakeConsentDecision) -> Unit,
    ): PendingConsent {
        val entry = PendingConsent(command, request, deadline, onDecision)
        pending[command.commandId] = entry
        return entry
    }

    @Synchronized
    fun peek(commandId: String): PendingConsent? = pending[commandId]

    /**
     * 确认界面/通知动作的统一出口。同意前确认界面必须先核对
     * [PendingConsent.deadline] 未过、展示了范围/理由/保存申请明示；
     * 本函数只做一次性回调，不启动任何采集——同意后由接入层走
     * ConsentGrant 签发 + 系统弹窗 + 会话启动。
     */
    fun resolve(commandId: String, decision: WakeConsentDecision): Boolean {
        val entry = synchronized(this) { pending.remove(commandId) } ?: return false
        return entry.resolve(decision)
    }
}

/**
 * 通知「拒绝」/划掉（超时）动作接收器。
 * Manifest 须声明 exported=false（接入时手动加，见 WAKE.md）；
 * 只认本应用 PendingIntent 发出的动作，外部应用发不进来。
 */
class WakeActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val commandId = intent.getStringExtra(WakeNotificationPresenter.EXTRA_COMMAND_ID)
            ?: return
        val decision = when (intent.action) {
            WakeNotificationPresenter.ACTION_REJECT -> WakeConsentDecision.REJECTED
            WakeNotificationPresenter.ACTION_TIMEOUT -> WakeConsentDecision.TIMED_OUT
            else -> return
        }
        WakeConsentRuntime.resolve(commandId, decision)
        NotificationManagerCompat.from(context)
            .cancel(WakeNotificationPresenter.notificationId(commandId))
    }
}

/**
 * WakeLock 限时持有规范实现：acquire 必须带超时、finally 必须释放。
 *
 * 用途仅限「推送唤醒后拉命令→解密→弹确认」这段短时处理
 * （上限 [PowerPolicy.WAKE_LOCK_MAX_MS]），不是保活手段：
 * - acquire(timeout) 双保险：即使 finally 没跑到，系统到期自动释放；
 * - setReferenceCounted(false)：重复 acquire/release 不叠加计数；
 * - 禁止在会话期间长期持有 WakeLock 维持采集——会话靠 FGS 常驻提示，
 *   屏幕/摄像头/麦克风 FGS 本身就是系统认可的运行方式，不需要 WakeLock 续命；
 * - Manifest 须声明 WAKE_LOCK 权限（normal 权限，接入时手动加）。
 */
class WakeLockGuard(context: Context) {

    private val powerManager =
        context.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    /** 在限时 WakeLock 内执行 [block]，无论成功异常都释放。 */
    fun <T> withWakeLock(
        timeoutMs: Long = PowerPolicy.WAKE_LOCK_MAX_MS,
        block: () -> T,
    ): T {
        val capped = timeoutMs.coerceIn(1_000L, PowerPolicy.WAKE_LOCK_MAX_MS)
        val lock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "paralino:interop-wake",
        ).apply { setReferenceCounted(false) }
        lock.acquire(capped)
        try {
            return block()
        } finally {
            if (lock.isHeld) lock.release()
        }
    }
}
