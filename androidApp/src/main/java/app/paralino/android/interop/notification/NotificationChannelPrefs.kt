package app.paralino.android.interop.notification

import app.paralino.android.utils.L10n

import android.content.Context
import java.util.Calendar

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
        title = L10n.t("SOS 求助提醒"),
        subtitle = L10n.t("关后家人 SOS 与自己发出的确认都不弹通知；") +
            L10n.t("SOS 仍进主页红卡，打开应用能看到。"),
    ),
    GROUP_CHAT(
        key = "groupChat",
        title = L10n.t("群聊新消息"),
        subtitle = L10n.t("关后群聊新消息不弹通知；未读数与消息照常保留。"),
    ),
    INTEROP_REQUEST(
        key = "interopRequests",
        title = L10n.t("互通请求提醒（只提醒，不带内容）"),
        subtitle = L10n.t("只在首次同意时提醒；已授权直接开始、关闭项") +
            L10n.t("不开始的请求都不发请求通知。关后首次请求不弹系统通知，") +
            L10n.t("应用内首次同意弹窗照常；暂未同意到期后请求过期，不会自动同意。"),
    ),
    PLACE_EVENTS(
        key = "placeEvents",
        title = L10n.t("到达 / 离开地点提醒"),
        subtitle = L10n.t("关后到达、进入、离开地点不弹通知；事件仍进家人动态。"),
    ),
    LOW_BATTERY(
        key = "lowBattery",
        title = L10n.t("成员低电量提醒"),
        subtitle = L10n.t("关后成员低电量不弹通知；设备状态里仍能看到电量。"),
    ),
    GROUP_ACTIVITY(
        key = "groupActivity",
        title = L10n.t("群组动态提醒"),
        subtitle = L10n.t("关后成员加入、开始共享位置等群组动态不弹通知。"),
    ),
    PRIVACY_ZONE(
        key = "privacyZone",
        title = L10n.t("隐私区提醒"),
        subtitle = L10n.t("关后隐私区创建等提醒不弹通知。"),
    ),
    ACCOUNT_SECURITY(
        key = "accountSecurity",
        title = L10n.t("账号安全 / 系统提醒"),
        subtitle = L10n.t("关后账号与系统类提醒不弹通知。"),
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

/**
 * 通知勿扰时段（任务 F，借鉴热门软件的夜间免打扰）：
 * 主人设一段每天重复的安静时间（如 22:00 到次日 07:00），
 * 时段内普通通知不弹，事件本身照常进应用内列表与未读数，
 * 过了时段不补弹旧通知（打开应用能看到）。
 *
 * 豁免两类，勿扰时段内照常提醒：SOS 求助（救命优先）、
 * 互通首次同意请求（不提醒就会超时按拒绝，家人干等）。
 * 共享进行中等常驻提示本就不在本枚举内，不受影响。
 * 开始等于结束视为未生效，防误设成全天静音。
 * 本机存储、拨动即生效，不进服务器备份（与出圈警报铃
 * 同口径），换机恢复默认关闭。
 */
data class QuietHours(
    val enabled: Boolean = false,
    /** 开始分钟数（0 到 1439，如 22:00 为 1320）。 */
    val startMinute: Int = DEFAULT_START_MINUTE,
    /** 结束分钟数（0 到 1439，如 07:00 为 420）。 */
    val endMinute: Int = DEFAULT_END_MINUTE,
) {
    /** 某分钟是否落在勿扰时段内（支持跨午夜）。 */
    fun contains(minuteOfDay: Int): Boolean {
        if (!enabled || startMinute == endMinute) return false
        val minute = minuteOfDay.mod(MINUTES_PER_DAY)
        return if (startMinute < endMinute) {
            minute in startMinute until endMinute
        } else {
            minute >= startMinute || minute < endMinute
        }
    }

    companion object {
        const val MINUTES_PER_DAY = 24 * 60
        const val DEFAULT_START_MINUTE = 22 * 60
        const val DEFAULT_END_MINUTE = 7 * 60

        /** 分钟数转 HH:mm 显示。 */
        fun format(minute: Int): String {
            val normalized = minute.mod(MINUTES_PER_DAY)
            return "%02d:%02d".format(normalized / 60, normalized % 60)
        }
    }
}

/** 勿扰时段的本机存储与发出点判定（与逐项开关同一文件）。 */
object QuietHoursPrefs {

    private const val PREFS_NAME = "interop_notification_channels"
    private const val KEY_ENABLED = "quiet_hours_enabled"
    private const val KEY_START = "quiet_hours_start_minute"
    private const val KEY_END = "quiet_hours_end_minute"

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): QuietHours {
        val stored = prefs(context)
        return QuietHours(
            enabled = stored.getBoolean(KEY_ENABLED, false),
            startMinute = stored.getInt(
                KEY_START, QuietHours.DEFAULT_START_MINUTE,
            ).mod(QuietHours.MINUTES_PER_DAY),
            endMinute = stored.getInt(
                KEY_END, QuietHours.DEFAULT_END_MINUTE,
            ).mod(QuietHours.MINUTES_PER_DAY),
        )
    }

    /** 设置页拨动或改时间即落盘，下一次通知判定就认。 */
    fun save(context: Context, quietHours: QuietHours) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, quietHours.enabled)
            .putInt(
                KEY_START,
                quietHours.startMinute.mod(QuietHours.MINUTES_PER_DAY),
            )
            .putInt(
                KEY_END,
                quietHours.endMinute.mod(QuietHours.MINUTES_PER_DAY),
            )
            .apply()
    }

    /** 现在是否在勿扰时段内（按手机本地时间）。 */
    fun isQuietNow(context: Context): Boolean {
        val calendar = Calendar.getInstance()
        val minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 +
            calendar.get(Calendar.MINUTE)
        return load(context).contains(minuteOfDay)
    }

    /**
     * 发出点统一判定：逐项开关开着，且不在勿扰时段内
     * （SOS 与互通首次请求豁免勿扰，只认逐项开关）。
     * 设置页开关状态仍读 isEnabled，不被时段带偏。
     */
    fun shouldNotify(
        context: Context,
        category: NotificationCategory,
    ): Boolean {
        if (!NotificationChannelPrefs.isEnabled(context, category)) {
            return false
        }
        if (category == NotificationCategory.SOS ||
            category == NotificationCategory.INTEROP_REQUEST
        ) {
            return true
        }
        return !isQuietNow(context)
    }
}
