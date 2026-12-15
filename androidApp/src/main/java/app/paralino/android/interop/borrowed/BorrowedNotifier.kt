package app.paralino.android.interop.borrowed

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
import app.paralino.android.interop.notification.NotificationCategory
import app.paralino.android.interop.notification.NotificationChannelPrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 到达与安全提醒通知（中文）：
 * - [notifyEvent] 本机事件（自己发出 SOS / 到达时在本机确认一条）；
 * - [notifyReceived] 家人事件（从 relay 群事件信箱拉到对方的
 *   SOS / 到达 / 离开后弹，含来源成员与时间，点开进应用）。
 * SOS 走高优先级渠道，其余默认优先级；同一事件用同一通知 id，
 * 重复拉取不叠多条（另有 BorrowedStore 已见集合防重复弹）。
 * 通知设置逐项开关在此拦截：SOS 类关后家人 SOS 与自己发出
 * 确认都不弹、到达/离开类关后不弹；事件本身照常落盘进
 * 主页卡/家人动态，只是不弹系统通知（见 NotificationChannelPrefs）。
 */
object BorrowedNotifier {

    private const val CHANNEL_ID = "interop_borrowed_safety"
    private const val CHANNEL_ID_SOS = "interop_borrowed_safety_sos"

    /** 点通知打开应用时携带的事件标识（供界面定位到对应群组/事件）。 */
    const val EXTRA_GROUP_EVENT_ID = "extra_group_event_id"
    const val EXTRA_GROUP_ID = "extra_group_event_group_id"
    const val EXTRA_GROUP_EVENT_KIND = "extra_group_event_kind"

    fun notifyEvent(context: Context, event: BorrowedEvent) {
        val body = when (event.kind) {
            BorrowedEventKind.SOS ->
                "SOS 已记录在本机发件箱，正在投递给群组成员；" +
                    "实时轨迹记录已开启并同步中，在应用内「安全与轨迹」" +
                    "点「结束 SOS」停止。" +
                    "紧急情况请同时打电话或发微信给家人。"
            BorrowedEventKind.ARRIVED ->
                "到达提醒已记录，正在通知群组成员。"
            BorrowedEventKind.FENCE_EXIT ->
                "离开提醒已记录，正在通知群组成员。"
            BorrowedEventKind.FENCE_ENTER ->
                "进入地点提醒已记录，正在通知群组成员。"
        }
        show(
            context = context,
            notificationId = event.id.hashCode(),
            title = event.titleText(),
            body = body,
            isSos = event.kind == BorrowedEventKind.SOS,
            groupId = event.groupId,
            eventId = event.id,
            kind = event.kind,
        )
    }

    /** 家人事件通知：标题点明谁、什么事，正文带时间和关键细节。 */
    fun notifyReceived(context: Context, event: ReceivedGroupEvent) {
        val time = SimpleDateFormat("HH:mm", Locale.getDefault())
            .format(Date(event.createdAtMs))
        val place = event.placeName?.takeIf { it.isNotBlank() }
        val title = when (event.kind) {
            BorrowedEventKind.SOS -> "${event.senderName} 发出 SOS 求助"
            BorrowedEventKind.ARRIVED ->
                "${event.senderName} 已到${place ?: "目的地"}"
            BorrowedEventKind.FENCE_EXIT ->
                "${event.senderName} 已离开${place ?: "地点"}"
            BorrowedEventKind.FENCE_ENTER ->
                "${event.senderName} 已进入「${place ?: "地点"}」"
        }
        val body = buildString {
            append(event.senderName).append(" · ").append(time)
            event.batteryPercent?.let { append(" · 电量 ").append(it).append("%") }
            if (event.kind == BorrowedEventKind.SOS) {
                if (event.lat != null && event.lng != null) {
                    append(" · 位置 ")
                        .append("%.6f, %.6f".format(event.lat, event.lng))
                } else {
                    append(" · 没取到位置")
                }
                append("。请尽快联系确认平安。")
            }
        }
        show(
            context = context,
            notificationId = (event.groupId + event.eventId).hashCode(),
            title = title,
            body = body,
            isSos = event.kind == BorrowedEventKind.SOS,
            groupId = event.groupId,
            eventId = event.eventId,
            kind = event.kind,
        )
    }

    /**
     * 已处理后彻底清理：撤掉这条 SOS 全部群组副本的通知。
     * 通知 id 与 [notifyReceived] 一致（groupId + eventId）。
     * 未处理时不调用——关闭/收起界面不撤通知，提醒保留。
     */
    fun cancelReceivedSos(context: Context, events: List<BorrowedEvent>) {
        if (events.isEmpty()) return
        val manager = context.applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        events.forEach { event ->
            manager.cancel((event.groupId.orEmpty() + event.id).hashCode())
        }
    }

    private fun show(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        isSos: Boolean,
        groupId: String?,
        eventId: String,
        kind: BorrowedEventKind,
    ) {
        val appContext = context.applicationContext
        // 通知设置逐项开关：SOS 与到达/离开分开判定，关了不弹。
        val category = if (isSos) {
            NotificationCategory.SOS
        } else {
            NotificationCategory.PLACE_EVENTS
        }
        if (!NotificationChannelPrefs.isEnabled(appContext, category)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        val channelId = if (isSos) CHANNEL_ID_SOS else CHANNEL_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                if (isSos) "SOS 求助提醒" else "到达与安全提醒",
                if (isSos) {
                    NotificationManager.IMPORTANCE_HIGH
                } else {
                    NotificationManager.IMPORTANCE_DEFAULT
                },
            ).apply {
                description = "家人 SOS、地点到达/离开提醒"
            }
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(
                if (isSos) {
                    NotificationCompat.PRIORITY_HIGH
                } else {
                    NotificationCompat.PRIORITY_DEFAULT
                },
            )
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .apply {
                openAppPendingIntent(appContext, groupId, eventId, kind)?.let {
                    setContentIntent(it)
                }
            }
            .build()
        manager.notify(notificationId, notification)
    }

    /**
     * 点通知打开应用（启动 Activity），带上群组与事件标识。
     * 界面层可据此跳到对应群组的安全与轨迹卡；未接线时至少打开应用，
     * 家人动态列表里能看到这条事件。
     */
    private fun openAppPendingIntent(
        context: Context,
        groupId: String?,
        eventId: String,
        kind: BorrowedEventKind,
    ): PendingIntent? {
        val launch = context.packageManager
            .getLaunchIntentForPackage(context.packageName) ?: return null
        val intent = Intent(launch).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_GROUP_EVENT_ID, eventId)
            putExtra(EXTRA_GROUP_ID, groupId)
            putExtra(EXTRA_GROUP_EVENT_KIND, kind.name)
        }
        return PendingIntent.getActivity(
            context,
            (groupId.orEmpty() + eventId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
