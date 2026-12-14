package app.paralino.android.interop.borrowed

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 本机通知：围栏进出 / 到达 / SOS 事件发生时在本机弹一条。
 * 这是「本机提醒」，不是「已通知对方」——跨机投递见 BORROWED_IDEAS.md
 * 第 4 节 relay 事件契约，接口接通前 UI 不得混淆两者。
 */
object BorrowedNotifier {

    private const val CHANNEL_ID = "interop_borrowed_safety"

    fun notifyEvent(context: Context, event: BorrowedEvent) {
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "到达与安全提醒",
                if (event.kind == BorrowedEventKind.SOS) {
                    NotificationManager.IMPORTANCE_HIGH
                } else {
                    NotificationManager.IMPORTANCE_DEFAULT
                },
            ).apply {
                description = "地点到达/离开与 SOS 事件的本机提醒"
            }
            manager.createNotificationChannel(channel)
        }
        val body = when (event.kind) {
            BorrowedEventKind.SOS ->
                "SOS 已记录在本机；跨机投递接口接通前，请同时用电话或微信联系家人。"
            BorrowedEventKind.ARRIVED ->
                "到达提醒已记录；通知对方的投递接口接通前只在本机显示。"
            else -> "围栏事件已记录在本机。"
        }
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(event.titleText())
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(
                if (event.kind == BorrowedEventKind.SOS) {
                    NotificationCompat.PRIORITY_HIGH
                } else {
                    NotificationCompat.PRIORITY_DEFAULT
                },
            )
            .setAutoCancel(true)
            .build()
        // 同一事件 id 哈希作通知 id，重复判定不叠多条。
        manager.notify(event.id.hashCode(), notification)
    }
}
