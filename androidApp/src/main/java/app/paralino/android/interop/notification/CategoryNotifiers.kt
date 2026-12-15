package app.paralino.android.interop.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
    private const val CHANNEL_INTEROP_REQUEST = "interop_request"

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
        if (!NotificationChannelPrefs.isEnabled(
                context, NotificationCategory.GROUP_CHAT,
            )
        ) {
            return
        }
        val body = if (unreadCount > 1) {
            "$senderName：${text.take(60)}（共 $unreadCount 条未读）"
        } else {
            "$senderName：${text.take(80)}"
        }
        show(
            context = context,
            channelId = CHANNEL_GROUP_CHAT,
            channelName = "群聊新消息",
            channelDescription = "群组聊天的新消息提醒，可在通知设置逐项关闭",
            notificationId = groupChatNotificationId(groupId),
            title = "群聊新消息",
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
     */
    fun notifyInteropRequest(
        context: Context,
        commandId: String,
        expiresAtMs: Long,
    ) {
        if (!NotificationChannelPrefs.isEnabled(
                context, NotificationCategory.INTEROP_REQUEST,
            )
        ) {
            return
        }
        val timeoutMs = (expiresAtMs - System.currentTimeMillis())
            .coerceAtLeast(1_000L)
        show(
            context = context,
            channelId = CHANNEL_INTEROP_REQUEST,
            channelName = "互通请求提醒",
            channelDescription = "对方发起互通请求时提醒确认；" +
                "同意前不会开始任何共享，可在通知设置逐项关闭",
            notificationId = interopRequestNotificationId(commandId),
            title = "互通请求 · 待确认",
            body = "点开确认或拒绝",
            timeoutMs = timeoutMs,
        )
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

    private fun show(
        context: Context,
        channelId: String,
        channelName: String,
        channelDescription: String,
        notificationId: Int,
        title: String,
        body: String,
        timeoutMs: Long?,
    ) {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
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
                },
            )
        }
        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .apply {
                timeoutMs?.let { setTimeoutAfter(it) }
                openAppPendingIntent(appContext, notificationId)?.let {
                    setContentIntent(it)
                }
            }
            .build()
        manager.notify(notificationId, notification)
    }

    private fun openAppPendingIntent(
        context: Context,
        requestCode: Int,
    ): PendingIntent? {
        val launch = context.packageManager
            .getLaunchIntentForPackage(context.packageName) ?: return null
        val intent = Intent(launch).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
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
