package app.paralino.android.interop.notification

import app.paralino.android.utils.L10n

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * 共享中常驻通知的紧凑小字样式（屏幕 / 摄像头 / 麦克风三服务共用）。
 *
 * 样式（第五阶段「通知紧凑化」）：
 * - 一行小标题，如「屏幕共享中 · 点击停止」；状态细节（前置/含麦克风/已静音）
 *   只放 subText 单行。不设 contentText、不设大图标、不展开：
 *   禁止 BigTextStyle / BigPictureStyle / InboxStyle 等展开样式。
 * - 文案只写通用状态，不写对方 deviceId/昵称（隐私 + 紧凑）；
 *   对方是谁在应用内状态条与审计里看，不进通知栏。
 * - setShowWhen(false) 不显示时间；setOnlyAlertOnce(true) 刷新状态不重复提醒。
 *
 * 可见性铁律（紧凑 ≠ 隐藏，禁止绕过前台服务通知要求）：
 * - 渠道 IMPORTANCE_LOW：通知常驻通知栏、状态栏图标可见、无声音/无横幅打扰。
 *   不用 IMPORTANCE_MIN（会被系统折叠到不显眼区域，等于变相隐藏），
 *   也不用 IMPORTANCE_DEFAULT/HIGH（默认带声音/振动，共享期间反复打扰；
 *   且旧版 HIGH 会 heads-up 弹出，与「低调小字」目标相悖）。
 *   LOW 是系统为「持续进行中」类前台服务通知的常规档位（如 VPN/播放器），
 *   可见性与可停止性不受影响。API 25 以下对应 PRIORITY_LOW。
 * - ongoing=true 不可划掉；「停止」action 始终保留且可点（锁屏同样可见，
 *   故 VISIBILITY_PUBLIC——文案为通用状态、不含隐私，锁屏露出无泄露风险，
 *   反而保证主人随时能停）。
 * - 禁止用 setPriority(PRIORITY_MIN)、隐藏渠道、空通知等手段静默共享。
 *
 * 渠道迁移：Android 不允许程序降低已创建渠道的 importance（用户可改、程序不可），
 * 旧版 HIGH 渠道（interop_*_share）若沿用同一 ID，紧凑化对老用户不生效。
 * 因此三服务改用 *_v2 渠道 ID，并在 [ensureChannel] 时删除旧渠道；
 * 代价是用户在旧渠道上的自定义设置被重置一次，接入说明 INTEGRATION.md 已注明。
 */
object CompactShareNotification {

    /** 通知上的附加操作（如切换朝向、静音）；「停止」单独传参保证不被漏掉。 */
    data class Action(
        val iconRes: Int,
        val title: String,
        val pendingIntent: PendingIntent,
    )

    /**
     * 创建紧凑渠道（IMPORTANCE_LOW、无声音/振动/角标）并删除旧版渠道。
     * 已存在则不重复创建（importance 以首次创建为准，后续调用不会改动）。
     */
    fun ensureChannel(
        context: Context,
        channelId: String,
        channelName: String,
        description: String,
        legacyChannelId: String? = null,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (legacyChannelId != null && legacyChannelId != channelId) {
            // 旧 HIGH 渠道删除后，老用户升级即切到 LOW 紧凑渠道（见类注释）。
            manager.deleteNotificationChannel(legacyChannelId)
        }
        if (manager.getNotificationChannel(channelId) != null) return
        val channel = NotificationChannel(
            channelId,
            channelName,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            this.description = description
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * 构建紧凑常驻通知。
     *
     * @param title 一行小标题，如「屏幕共享中 · 点击停止」。
     * @param subText 状态细节单行（如「前置 · 含麦克风」「已静音」），无则传 null。
     * @param stopPendingIntent 「停止」操作，必填——共享通知必须随时可停。
     * @param extraActions 附加操作，排在「停止」之前（如切换朝向/静音）。
     */
    fun build(
        context: Context,
        channelId: String,
        smallIconRes: Int,
        title: String,
        subText: String?,
        stopPendingIntent: PendingIntent,
        extraActions: List<Action> = emptyList(),
    ): Notification {
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(smallIconRes)
            .setContentTitle(title)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
        if (!subText.isNullOrBlank()) {
            builder.setSubText(subText)
        }
        extraActions.forEach { action ->
            builder.addAction(action.iconRes, action.title, action.pendingIntent)
        }
        builder.addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            L10n.t("停止"),
            stopPendingIntent,
        )
        return builder.build()
    }
}
