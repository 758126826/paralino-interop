package app.paralino.android.interop.notification

import app.paralino.android.utils.L10n

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 按通知类别发出的系统通知（群聊 / 互通请求）：发出前先查
 * [NotificationChannelPrefs]，主人关了该类就直接不弹。
 * SOS / 到达离开走 BorrowedNotifier、原软件推送走各自 presenter，
 * 同样在发出点查同一份开关，口径一致。
 *
 * 隐私口径：互通请求通知只写通用文案（不写谁、不写什么功能），
 * 细节只在解锁进应用内同意弹窗后展示；群聊通知带发送人与
 * 内容摘要但锁屏 VISIBILITY_PRIVATE，锁屏不露正文。
 * 点通知只打开应用，不产生同意/已读等任何副作用。
 */
object CategoryNotifiers {

    private const val CHANNEL_GROUP_CHAT = "interop_group_chat"
    const val CHANNEL_INTEROP_REQUEST = "interop_request"
    private const val CHANNEL_SHARING_STATUS = "interop_sharing_status"
    private const val CHANNEL_SHARING_ACTIVITY = "interop_sharing_activity"
    private const val CHANNEL_PEER_ACTIONS = "interop_peer_actions"

    /** 共享活动常驻通知 ID（前台服务与普通常驻共用同一条，不叠屏）。 */
    const val SHARING_ACTIVITY_NOTIFICATION_ID = 0x1A90

    /**
     * 首次同意提醒实际以什么方式呈现（阶段44-1）。回执 detail 带
     * [receiptDetail] 回告申请方：提醒没能弹出时申请方能明示原因，
     * 不再一律「已送达等待同意」掩盖对方根本没看到。
     */
    enum class InteropRequestPresentation(val receiptDetail: String) {
        /** 已挂 fullScreenIntent：锁屏/息屏系统拉起应用，解锁用其他软件时系统改横幅。 */
        FULL_SCREEN_INTENT("prompt_fullscreen"),

        /** 无全屏权限，普通高优先级横幅（heads-up）+ 通知栏。 */
        HEADS_UP("prompt_heads_up"),

        /** 主人关了互通请求通知：只剩应用内弹窗。 */
        SUPPRESSED_BY_SETTING("prompt_suppressed_setting"),

        /** 系统通知权限未授予/被关：提醒发不出去。 */
        NO_NOTIFICATION_PERMISSION("prompt_no_permission"),

        /** 渠道重要性被主人调低：发了但可能不横幅、不响。 */
        CHANNEL_LOW_IMPORTANCE("prompt_channel_low"),

        /** 发出过程异常：按没提醒到处理，绝不冒充已提醒。 */
        SHOW_FAILED("prompt_show_failed"),

        /** 应用已在前台：应用内同意弹窗直接呈现，不再发系统通知重复打扰。 */
        IN_APP_FOREGROUND("prompt_in_app"),
    }

    /**
     * 群聊新消息通知（一群一条，新消息覆盖旧条，不叠屏）。
     * 调用方（GroupChatSync）负责只在「真有新到的他人消息」时
     * 调用并去重；这里只管开关 + 权限 + 发出。
     */
    fun notifyGroupChat(
        context: Context,
        groupId: String,
        senderName: String,
        text: String,
        unreadCount: Int,
    ) {
        // 逐项开关 + 勿扰时段：时段内不弹，未读数照常保留。
        if (!QuietHoursPrefs.shouldNotify(
                context, NotificationCategory.GROUP_CHAT,
            )
        ) {
            return
        }
        val body = if (unreadCount > 1) {
            L10n.tp((senderName), "：", (text.take(60)), L10n.t("（共 "), (unreadCount), L10n.t(" 条未读）"))
        } else {
            "$senderName：${text.take(80)}"
        }
        show(
            context = context,
            channelId = CHANNEL_GROUP_CHAT,
            channelName = L10n.t("群聊新消息"),
            channelDescription = L10n.t("群组聊天的新消息提醒，可在通知设置逐项关闭"),
            notificationId = groupChatNotificationId(groupId),
            title = L10n.t("群聊新消息"),
            body = body,
            timeoutMs = null,
        )
    }

    /** 该群消息已查看后撤掉群聊通知，不再提示。 */
    fun cancelGroupChat(context: Context, groupId: String) {
        val manager = context.applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        manager.cancel(groupChatNotificationId(groupId))
    }

    private fun groupChatNotificationId(groupId: String): Int =
        ("group_chat_" + groupId).hashCode()

    /**
     * 首次互通请求待确认通知：只有从未授权过、需要主人首次
     * 点同意/拒绝时发出；已授权直接开始、关闭项静默拒绝
     * 都不发。关掉互通请求通知后不弹，应用内首次弹窗照常；
     * 超时未处理按拒绝，绝不因没通知就自动同意。
     * [expiresAtMs] 到期自动撤通知，不留过期提醒误导主人。
     *
     * 阶段44-1 合规呈现（不绕过任何系统权限）：
     * - 有全屏通知权限时挂 fullScreenIntent：锁屏/息屏时系统
     *   拉起应用到同意弹窗；解锁正在用其他软件时系统自动改
     *   顶部横幅（heads-up），不会、也不能强行盖住其他软件
     *   ——真要盖住其他软件须主人另授悬浮窗权限，本应用不
     *   申请、不引导开启，只在通知设置明示这一边界。
     * - 无全屏权限（Android 14+ 默认未授）降级高优先级横幅
     *   + 声音/振动渠道；通知设置页有全屏权限引导入口，
     *   跳系统设置由主人手动开，代码不能代开。
     * - 返回实际呈现方式，调用方写进 WOKEN 回执 detail 回告
     *   申请方（已弹出/被关/没权限/渠道调低），申请方据此
     *   明示「对方可能没看到，请提醒对方」，不冒充已看到。
     * - [reminder]=true 为未处理再次提醒（同 ID 重发、
     *   onlyAlertOnce=false 重新横幅/响铃）；划掉通知走
     *   deleteIntent 回告「划掉未处理」，不等于拒绝、不撤
     *   应用内弹窗，到期仍按超时拒绝。
     */
    fun notifyInteropRequest(
        context: Context,
        commandId: String,
        expiresAtMs: Long,
        reminder: Boolean = false,
    ): InteropRequestPresentation {
        if (!NotificationChannelPrefs.isEnabled(
                context, NotificationCategory.INTEROP_REQUEST,
            )
        ) {
            return InteropRequestPresentation.SUPPRESSED_BY_SETTING
        }
        if (!hasNotificationPermission(context)) {
            return InteropRequestPresentation.NO_NOTIFICATION_PERMISSION
        }
        val timeoutMs = (expiresAtMs - System.currentTimeMillis())
            .coerceAtLeast(1_000L)
        val fullScreen = canUseFullScreenIntent(context)
        val shown = show(
            context = context,
            channelId = CHANNEL_INTEROP_REQUEST,
            channelName = L10n.t("互通请求提醒"),
            channelDescription = L10n.t("对方发起互通请求时提醒确认；") +
                L10n.t("同意前不会开始任何共享，可在通知设置逐项关闭"),
            notificationId = interopRequestNotificationId(commandId),
            title = if (reminder) {
                L10n.t("互通请求 · 仍在等待确认")
            } else {
                L10n.t("互通请求 · 待确认")
            },
            body = if (reminder) {
                L10n.t("对方还在等你确认，点开同意或拒绝；暂未同意请及时处理，到期后请求过期")
            } else {
                L10n.t("点开确认或拒绝")
            },
            timeoutMs = timeoutMs,
            fullScreenIntent = fullScreen,
            alertingChannel = true,
            deleteIntent = dismissPendingIntent(context, commandId),
            // 阶段52：全屏意图/点通知拉专用同意页直接弹同意框
            // （锁屏只露同意框），不再只打开主界面等主人找弹窗。
            openPendingIntent = consentPromptPendingIntent(
                context, commandId,
            ),
        )
        if (!shown) return InteropRequestPresentation.SHOW_FAILED
        val importance = interopRequestChannelImportance(context)
        if (importance != null &&
            importance < NotificationManager.IMPORTANCE_HIGH
        ) {
            return InteropRequestPresentation.CHANNEL_LOW_IMPORTANCE
        }
        return if (fullScreen) {
            InteropRequestPresentation.FULL_SCREEN_INTENT
        } else {
            InteropRequestPresentation.HEADS_UP
        }
    }

    /**
     * 已授权共享因应用在后台被系统拦下、请主人打开应用的提醒
     * （阶段50-4）：常设授权免弹不等于能后台启动——Android 12+
     * 后台启动前台服务受限，Android 14+ 摄像头/麦克风「使用期间」
     * 权限在应用不可见时也不能开采集，屏幕/截屏更要主人亲手点
     * 系统确认。这些都不能、也不绕过：发高优先级提醒（有全屏
     * 通知权限时挂 fullScreenIntent，锁屏/息屏由系统拉起应用；
     * 解锁用其他软件时系统改横幅），主人打开应用后会话自动
     * 继续开始，不用对方重新请求。标题保持通用（锁屏可见），
     * 功能名只写正文（VISIBILITY_PRIVATE 锁屏不露）。
     * 尊重互通请求通知开关与系统通知权限：关了/没权限就如实
     * 返回呈现方式，调用方回告申请方提醒没能弹出。
     * [expiresAtMs] 为等待截止时刻，到期自动撤通知。
     */
    fun notifySharingNeedsForeground(
        context: Context,
        commandId: String,
        scopeTitle: String,
        expiresAtMs: Long,
        reminder: Boolean = false,
    ): InteropRequestPresentation {
        if (!NotificationChannelPrefs.isEnabled(
                context, NotificationCategory.INTEROP_REQUEST,
            )
        ) {
            return InteropRequestPresentation.SUPPRESSED_BY_SETTING
        }
        if (!hasNotificationPermission(context)) {
            return InteropRequestPresentation.NO_NOTIFICATION_PERMISSION
        }
        val timeoutMs = (expiresAtMs - System.currentTimeMillis())
            .coerceAtLeast(1_000L)
        val fullScreen = canUseFullScreenIntent(context)
        val shown = show(
            context = context,
            channelId = CHANNEL_INTEROP_REQUEST,
            channelName = L10n.t("互通请求提醒"),
            channelDescription = L10n.t("对方发起互通请求时提醒确认；") +
                L10n.t("同意前不会开始任何共享，可在通知设置逐项关闭"),
            notificationId = sharingNeedsForegroundNotificationId(commandId),
            title = if (reminder) {
                L10n.t("互通共享 · 还在等你打开应用")
            } else {
                L10n.t("互通共享 · 请打开应用开始")
            },
            body = L10n.tp(L10n.t("对方正在等待查看你的"), (scopeTitle), "。") +
                L10n.t("按系统规则，应用在后台时不能开始这类共享；") +
                L10n.t("打开 My Love 后会自动开始，不打开将超时取消"),
            timeoutMs = timeoutMs,
            fullScreenIntent = fullScreen,
            alertingChannel = true,
            deleteIntent = foregroundDismissPendingIntent(
                context, commandId,
            ),
            // 拉专用唤起页而非主界面：该页 showWhenLocked
            // 锁屏可直接显示、自带系统动作宿主（屏幕确认/
            // 权限弹窗在此承接），且不被主界面的法律告知/
            // 引导页挡住宿主挂载。旧实现拉主界面：锁屏时
            // 主界面不带 showWhenLocked 被钥匙串挡住，
            // 全屏意图拉了个寂寞；法律告知待重读时宿主
            // loggedIn=false，系统弹窗永远拉不起来。
            openPendingIntent = consentPromptPendingIntent(
                context, commandId,
            ),
        )
        if (!shown) return InteropRequestPresentation.SHOW_FAILED
        val importance = interopRequestChannelImportance(context)
        if (importance != null &&
            importance < NotificationManager.IMPORTANCE_HIGH
        ) {
            return InteropRequestPresentation.CHANNEL_LOW_IMPORTANCE
        }
        return if (fullScreen) {
            InteropRequestPresentation.FULL_SCREEN_INTENT
        } else {
            InteropRequestPresentation.HEADS_UP
        }
    }

    /** 主人已打开应用自动继续/会话已结束时撤掉等待提醒。 */
    fun cancelSharingNeedsForeground(context: Context, commandId: String) {
        val manager = context.applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        manager.cancel(sharingNeedsForegroundNotificationId(commandId))
    }

    private fun sharingNeedsForegroundNotificationId(
        commandId: String,
    ): Int = ("sharing_foreground_" + commandId).hashCode()

    /**
     * 后台满 6 分钟自动关闭共享的系统通知：
     * 应用在后台时应用内提示看不到，靠系统通知告知已关闭、
     * 不会自动恢复。尊重互通请求通知开关（关了不弹，应用内
     * 提示回前台仍能看到）；正文只写功能名与对方显示名，
     * 锁屏 VISIBILITY_PRIVATE 不露正文。点通知只打开应用。
     */
    fun notifySharingAutoClosed(context: Context, body: String) {
        if (!NotificationChannelPrefs.isEnabled(
                context, NotificationCategory.INTEROP_REQUEST,
            )
        ) {
            return
        }
        show(
            context = context,
            channelId = CHANNEL_SHARING_STATUS,
            channelName = L10n.t("共享状态提醒"),
            channelDescription = L10n.t("共享因进入后台超过6分钟被自动关闭时提醒，") +
                L10n.t("可在通知设置关互通请求提醒一并关闭"),
            notificationId = "sharing_auto_closed".hashCode(),
            title = L10n.t("共享已自动关闭"),
            body = body,
            timeoutMs = null,
        )
    }

    /**
     * 共享活动常驻通知（后台共享可见性）：解锁后通知栏明示
     * 对方正在查看什么、本机正在查看什么，以及最近一次对方
     * 操作（如保存了哪张照片、保存时间）；锁屏只露通用版
     * （VISIBILITY_PRIVATE + publicVersion），不露对方名字、
     * 文件名。不可划掉（ongoing），点通知只打开应用，不产生
     * 同意/停止等副作用；停止仍走应用内状态条与各采集服务
     * 自己的「停止」action。本通知不带图片/原图，只带文字标识。
     * 由 InteropSharingForegroundService 作前台服务通知，或在
     * 采集类前台服务已保进程时由管理器直接发出同一条。
     */
    fun buildSharingActivityNotification(
        context: Context,
        lines: List<String>,
        latestAction: String?,
    ): android.app.Notification {
        val appContext = context.applicationContext
        ensureSharingActivityChannel(appContext)
        val bodyLines = lines.filter { it.isNotBlank() }.take(8)
            .ifEmpty { listOf(L10n.t("互通共享进行中")) }
        val latest = latestAction?.takeIf { it.isNotBlank() }
        val bigText = (bodyLines + listOfNotNull(latest?.let { L10n.tp(L10n.t("最近操作："), (it)) }))
            .joinToString("\n")
        val publicVersion = NotificationCompat.Builder(
            appContext, CHANNEL_SHARING_ACTIVITY,
        )
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(L10n.t("互通共享进行中"))
            .setContentText(L10n.t("打开应用查看详情"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        return NotificationCompat.Builder(appContext, CHANNEL_SHARING_ACTIVITY)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(L10n.t("互通共享进行中"))
            .setContentText(latest ?: bodyLines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .apply {
                openAppPendingIntent(
                    appContext, SHARING_ACTIVITY_NOTIFICATION_ID,
                )?.let { setContentIntent(it) }
            }
            .build()
    }

    /** 直接发出/更新共享活动常驻通知（无 dataSync 前台服务时用）。 */
    fun showSharingActivity(
        context: Context,
        lines: List<String>,
        latestAction: String?,
    ) {
        val appContext = context.applicationContext
        if (!hasNotificationPermission(appContext)) return
        val manager = appContext.getSystemService(
            Context.NOTIFICATION_SERVICE,
        ) as? NotificationManager ?: return
        manager.notify(
            SHARING_ACTIVITY_NOTIFICATION_ID,
            buildSharingActivityNotification(appContext, lines, latestAction),
        )
    }

    /** 无进行中共享时撤掉共享活动常驻通知。 */
    fun cancelSharingActivity(context: Context) {
        val manager = context.applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        manager.cancel(SHARING_ACTIVITY_NOTIFICATION_ID)
    }

    private fun ensureSharingActivityChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(
            NotificationManager::class.java,
        ) ?: return
        if (manager.getNotificationChannel(CHANNEL_SHARING_ACTIVITY) != null) {
            return
        }
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SHARING_ACTIVITY,
                L10n.t("共享活动"),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = L10n.t("共享进行中常驻显示对方正在查看什么、") +
                    L10n.t("最近保存了什么；锁屏不露详情")
                lockscreenVisibility =
                    android.app.Notification.VISIBILITY_PRIVATE
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    /**
     * 对方保存了本机内容的提醒（透明度铁律，不受互通请求
     * 通知开关控制——关请求提醒不等于允许静默保存）：
     * 正文只写功能、内容标识（文件名/截屏时间等）与保存
     * 时间，绝不带原图/缩略图；锁屏 VISIBILITY_PRIVATE
     * 不露正文。点通知只打开应用，详情在设置→个人授权
     * 信息的本机审计里查。通知权限未授予时发不出，审计
     * 记录照常落盘，回应用仍可查。
     */
    fun notifyPeerSavedContent(context: Context, body: String) {
        val appContext = context.applicationContext
        if (!hasNotificationPermission(appContext)) return
        val manager = appContext.getSystemService(
            Context.NOTIFICATION_SERVICE,
        ) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_PEER_ACTIONS) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PEER_ACTIONS,
                    L10n.t("对方操作提醒"),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = L10n.t("对方保存了你的照片/截屏/录制时提醒，") +
                        L10n.t("只写文件名与时间，不带原图；锁屏不露详情")
                    lockscreenVisibility =
                        android.app.Notification.VISIBILITY_PRIVATE
                },
            )
        }
        val notificationId = ("peer_saved_" + body).hashCode()
        val notification = NotificationCompat.Builder(
            appContext, CHANNEL_PEER_ACTIONS,
        )
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(L10n.t("对方保存了你的内容"))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .apply {
                openAppPendingIntent(appContext, notificationId)
                    ?.let { setContentIntent(it) }
            }
            .build()
        manager.notify(notificationId, notification)
    }

    /** 请求已处理（同意/拒绝/超时）后撤掉对应通知。 */
    fun cancelInteropRequest(context: Context, commandId: String) {
        val manager = context.applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        manager.cancel(interopRequestNotificationId(commandId))
    }

    private fun interopRequestNotificationId(commandId: String): Int =
        ("interop_request_" + commandId).hashCode()

    /**
     * 全屏通知权限是否可用。Android 14+ 须主人在系统设置
     * 手动授予（默认只给来电/闹钟类）；低版本声明
     * USE_FULL_SCREEN_INTENT 即授予。每次发通知前都查，
     * 主人可能随时收回。
     */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return true
        }
        val manager = context.applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return false
        return manager.canUseFullScreenIntent()
    }

    /** 互通请求渠道当前重要性（null=渠道还没建过，发第一条时按高重要性建）。 */
    fun interopRequestChannelImportance(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val manager = context.applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return null
        return manager.getNotificationChannel(CHANNEL_INTEROP_REQUEST)
            ?.importance
    }

    fun hasNotificationPermission(context: Context): Boolean {
        val appContext = context.applicationContext
        val manager = appContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager
        if (manager != null && !manager.areNotificationsEnabled()) {
            return false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** 跳系统「全屏通知」设置页（Android 14+）；低版本返回 null，无需引导。 */
    fun fullScreenIntentSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return null
        }
        return Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
            .apply {
                data = Uri.parse("package:${context.packageName}")
            }
    }

    /** 跳本应用系统通知设置页（通知权限总开关）。 */
    fun appNotificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }

    /** 跳互通请求渠道设置页（重要性/声音/振动被调低时引导调回）。 */
    fun interopRequestChannelSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_INTEROP_REQUEST)
            }
    }

    const val EXTRA_COMMAND_ID =
        "app.paralino.android.interop.notification.COMMAND_ID"
    const val ACTION_DISMISSED =
        "app.paralino.android.interop.notification.REQUEST_DISMISSED"
    const val ACTION_FOREGROUND_DISMISSED =
        "app.paralino.android.interop.notification.FOREGROUND_DISMISSED"

    /**
     * 首次同意专用页 PendingIntent（阶段52）：显式拉
     * ConsentPromptActivity，data 带 commandId 防不同请求
     * PendingIntent 被系统合并成同一个；NEW_TASK 让后台/
     * 锁屏全屏意图能独立拉起，CLEAR_TOP/SINGLE_TOP 复用
     * 已打开的同意页不叠多层。
     */
    private fun consentPromptPendingIntent(
        context: Context,
        commandId: String,
    ): PendingIntent {
        val intent = Intent(
            context.applicationContext,
            app.paralino.android.interop.ui.ConsentPromptActivity::class.java,
        ).apply {
            action = "app.paralino.android.interop.CONSENT_PROMPT"
            data = Uri.parse("mylove://consent/$commandId")
            putExtra(EXTRA_COMMAND_ID, commandId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context.applicationContext,
            ("consent_prompt_" + commandId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** 等待打开应用提醒被划掉的 deleteIntent（回告申请方）。 */
    private fun foregroundDismissPendingIntent(
        context: Context,
        commandId: String,
    ): PendingIntent {
        val intent = Intent(
            context.applicationContext,
            InteropRequestDismissReceiver::class.java,
        ).apply {
            action = ACTION_FOREGROUND_DISMISSED
            putExtra(EXTRA_COMMAND_ID, commandId)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            ("sharing_foreground_dismiss_" + commandId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun dismissPendingIntent(
        context: Context,
        commandId: String,
    ): PendingIntent {
        val intent = Intent(
            context.applicationContext,
            InteropRequestDismissReceiver::class.java,
        ).apply {
            action = ACTION_DISMISSED
            putExtra(EXTRA_COMMAND_ID, commandId)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext,
            ("interop_dismiss_" + commandId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun show(
        context: Context,
        channelId: String,
        channelName: String,
        channelDescription: String,
        notificationId: Int,
        title: String,
        body: String,
        timeoutMs: Long?,
        fullScreenIntent: Boolean = false,
        alertingChannel: Boolean = false,
        deleteIntent: PendingIntent? = null,
        openPendingIntent: PendingIntent? = null,
    ): Boolean {
        val appContext = context.applicationContext
        if (!hasNotificationPermission(appContext)) return false
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(channelId) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    channelName,
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = channelDescription
                    lockscreenVisibility =
                        android.app.Notification.VISIBILITY_PRIVATE
                    if (alertingChannel) {
                        // 首次同意提醒默认响铃+振动，避免后台漏过；
                        // 渠道建好后主人可在系统设置改，代码不强行
                        // 改回（改回须主人去渠道设置，见引导入口）。
                        enableVibration(true)
                        setSound(
                            RingtoneManager.getDefaultUri(
                                RingtoneManager.TYPE_NOTIFICATION,
                            ),
                            AudioAttributes.Builder()
                                .setUsage(
                                    AudioAttributes.USAGE_NOTIFICATION,
                                )
                                .setContentType(
                                    AudioAttributes.CONTENT_TYPE_SONIFICATION,
                                )
                                .build(),
                        )
                    }
                },
            )
        }
        val openIntent = openPendingIntent ?: openAppPendingIntent(appContext, notificationId)
        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            // 再次提醒同 ID 重发时重新横幅/响铃，不被 onlyAlertOnce 吞掉。
            .setOnlyAlertOnce(false)
            .apply {
                if (alertingChannel) {
                    setDefaults(NotificationCompat.DEFAULT_ALL)
                }
                timeoutMs?.let { setTimeoutAfter(it) }
                openIntent?.let { setContentIntent(it) }
                if (fullScreenIntent && openIntent != null) {
                    // highPriority=true：锁屏/息屏拉起应用；
                    // 解锁使用中系统改横幅，不强行打断其他软件。
                    setFullScreenIntent(openIntent, true)
                }
                deleteIntent?.let { setDeleteIntent(it) }
            }
            .build()
        manager.notify(notificationId, notification)
        return true
    }

    private fun openAppPendingIntent(
        context: Context,
        requestCode: Int,
    ): PendingIntent? {
        val launch = context.packageManager
            .getLaunchIntentForPackage(context.packageName) ?: return null
        val intent = Intent(launch).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/**
 * 互通请求提醒被划掉的接收器（deleteIntent）：只回告申请方
 * 「对方划掉了提醒但还没处理」，不等于拒绝、不撤应用内同意
 * 弹窗；未处理再次提醒与到期超时拒绝照常。Manifest 声明
 * exported=false，只认本应用 PendingIntent。
 */
class InteropRequestDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val commandId = intent.getStringExtra(
            CategoryNotifiers.EXTRA_COMMAND_ID,
        ) ?: return
        when (intent.action) {
            CategoryNotifiers.ACTION_DISMISSED ->
                app.paralino.android.interop.session
                    .InteropSessionManager
                    .onInteropRequestNotificationDismissed(commandId)
            CategoryNotifiers.ACTION_FOREGROUND_DISMISSED ->
                app.paralino.android.interop.session
                    .InteropSessionManager
                    .onSharingNeedsForegroundDismissed(commandId)
            else -> Unit
        }
    }
}
