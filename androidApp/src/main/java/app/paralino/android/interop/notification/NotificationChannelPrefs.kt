package app.paralino.android.interop.notification

import android.content.Context

/**
 * 通知渠道逐项开关（通知设置追加）：SOS / 群聊 / 互通请求 /
 * 到达离开 / 低电量 / 群组动态 / 隐私区 / 账号安全，逐项可关，
 * 关后该类通知不再弹出（事件本身照常进应用内列表/主页卡，
 * 不丢数据，只是不弹系统通知）。
 *
 * 数据源口径：
 * - 本机 [NotificationChannelPrefs] 是拦截判定源：各通知发出点
 *   （BorrowedNotifier / GroupChatSync / InteropSessionManager /
 *   原软件 Place/GroupActivity/InfoMessages presenter）在发通知前
 *   同步读这里，关了立刻不弹，不等服务器保存。
 * - 通知设置页保存时同时把同一份开关写到自有服务器
 *   notification-settings 记录（键名即 [NotificationCategory.key]，
 *   旧键 placeEvents/lowBattery/interopRequests/accountSecurity
 *   沿用不变，新增 sos/groupChat/groupActivity/privacyZone），
 *   作备份与换机种子：新机本机无显式值时用服务器值播种
 *   （[NotificationChannelPrefs.seedFromServer]，只补缺不覆盖）。
 *
 * 不可关的例外（不在本枚举内，设置页明示）：共享进行中常驻通知、
 * 长期授权自动执行提示、屏幕/摄像头/麦克风前台服务通知、轨迹
 * 记录常驻通知——这些是「正在共享/记录」的可见性铁律，关掉等于
 * 静默共享，任何开关都不许关。互通请求关掉的只是系统通知，
 * 应用内同意弹窗照常出现；后台没看见按超时拒绝，绝不自动同意。
 */
enum class NotificationCategory(
    /** 服务器 notification-settings 记录与本机 prefs 共用的键名。 */
    val key: String,
    val title: String,
    /** 设置页开关下方小字：关掉后具体不再弹什么、什么仍保留。 */
    val subtitle: String,
) {
    SOS(
        key = "sos",
        title = "SOS 求助提醒",
        subtitle = "关后家人 SOS 与自己发出的确认都不弹通知；" +
            "SOS 仍进主页红卡，打开应用能看到。",
    ),
    GROUP_CHAT(
        key = "groupChat",
        title = "群聊新消息",
        subtitle = "关后群聊新消息不弹通知；未读数与消息照常保留。",
    ),
    INTEROP_REQUEST(
        key = "interopRequests",
        title = "互通请求提醒（只提醒，不带内容）",
        subtitle = "只在首次同意时提醒；已授权直接开始、关闭项" +
            "静默拒绝都不发请求通知。关后首次请求不弹系统通知，" +
            "应用内首次同意弹窗照常，超时按拒绝、不会自动同意。",
    ),
    PLACE_EVENTS(
        key = "placeEvents",
        title = "到达 / 离开地点提醒",
        subtitle = "关后到达、进入、离开地点不弹通知；事件仍进家人动态。",
    ),
    LOW_BATTERY(
        key = "lowBattery",
        title = "成员低电量提醒",
        subtitle = "关后成员低电量不弹通知；设备状态里仍能看到电量。",
    ),
    GROUP_ACTIVITY(
        key = "groupActivity",
        title = "群组动态提醒",
        subtitle = "关后成员加入、开始共享位置等群组动态不弹通知。",
    ),
    PRIVACY_ZONE(
        key = "privacyZone",
        title = "隐私区提醒",
        subtitle = "关后隐私区创建等提醒不弹通知。",
    ),
    ACCOUNT_SECURITY(
        key = "accountSecurity",
        title = "账号安全 / 系统提醒",
        subtitle = "关后账号与系统类提醒不弹通知。",
    ),
    ;

    companion object {
        fun fromKey(key: String): NotificationCategory? =
            entries.firstOrNull { it.key == key }

        /**
         * 原软件推送 presenter 的 loggerTag → 通知类别映射
         * （LowBattery/PlaceActivity/PlaceCreated/
         * GroupMemberAdded/LocationSharingStarted/
         * PrivacyZoneCreated 等 processor 的固定 tag）。
         * 未知 tag 返回 null：调用方按「不拦截」处理，
         * 不把没归类的通知误关。
         */
        fun fromLoggerTag(loggerTag: String?): NotificationCategory? =
            when (loggerTag) {
                "low_battery_notification" -> LOW_BATTERY
                "place_notification" -> PLACE_EVENTS
                "group_activity_notification" -> GROUP_ACTIVITY
                "privacy_zone_notification" -> PRIVACY_ZONE
                else -> null
            }
    }
}

/**
 * 本机通知开关存储（SharedPreferences，应用私有）。
 * 默认全部开启：从未设置过 = 弹，与旧行为一致；
 * 主人在通知设置页拨动开关即刻落盘、即刻生效。
 */
object NotificationChannelPrefs {

    private const val PREFS_NAME = "interop_notification_channels"
    private const val KEY_PREFIX = "notify_"

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 该类通知是否允许弹出。未设置过默认 true。 */
    fun isEnabled(context: Context, category: NotificationCategory): Boolean =
        prefs(context).getBoolean(KEY_PREFIX + category.key, true)

    /** 主人是否在本机显式设置过该项（区分「默认开」与「亲手开」）。 */
    fun hasExplicit(context: Context, category: NotificationCategory): Boolean =
        prefs(context).contains(KEY_PREFIX + category.key)

    /** 设置页拨动开关时调用：落盘即生效，发出点下一次判定就认。 */
    fun setEnabled(
        context: Context,
        category: NotificationCategory,
        enabled: Boolean,
    ) {
        prefs(context).edit()
            .putBoolean(KEY_PREFIX + category.key, enabled)
            .apply()
    }

    /** 全部类别当前值（设置页渲染 / 保存到服务器用）。 */
    fun snapshot(context: Context): Map<NotificationCategory, Boolean> =
        NotificationCategory.entries.associateWith { isEnabled(context, it) }

    /**
     * 用服务器 notification-settings 记录播种：只补本机还没显式
     * 设置过的项（换机/重装后恢复主人上次保存的开关），
     * 本机刚拨动还没保存到服务器的值不被旧服务器值覆盖。
     * [serverValues] 键为 [NotificationCategory.key]，未知键忽略。
     */
    fun seedFromServer(context: Context, serverValues: Map<String, Boolean>) {
        val editor = prefs(context).edit()
        var changed = false
        for ((key, enabled) in serverValues) {
            val category = NotificationCategory.fromKey(key) ?: continue
            if (!hasExplicit(context, category)) {
                editor.putBoolean(KEY_PREFIX + category.key, enabled)
                changed = true
            }
        }
        if (changed) editor.apply()
    }
}
