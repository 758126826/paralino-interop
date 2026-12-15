package app.paralino.android.interop.apps

import kotlinx.serialization.Serializable

/**
 * 单个应用的使用情况（APPS_USAGE 授权范围内对外发送的数据模型）。
 *
 * 数据来源只能是 UsageStatsManager（见 AppUsageProvider），字段语义与系统一致：
 * - [lastTimeUsedMs]：系统记录的最后使用时间（epoch 毫秒），是聚合统计值，
 *   可能有延迟，不要当作精确的实时状态。
 * - [totalTimeInForegroundMs]：统计区间内累计前台时长（毫秒），区间由查询方决定，
 *   发送时必须同时告知对方区间（见 AppUsageSnapshot），否则数字没有意义。
 *
 * 本模型不含应用图标、通知内容、输入内容等任何超出「使用情况」范围的信息；
 * 新增字段前必须重新评估授权范围与隐私声明。
 */
@Serializable
data class AppUsageInfo(
    /** 包名，例如 com.example.app。 */
    val packageName: String,
    /** 应用显示名：QQ/微信/抖音中文映射 > PackageManager 标签 > 包名回退。 */
    val appName: String,
    /** 最后使用时间（epoch 毫秒）；系统无记录时为 0。 */
    val lastTimeUsedMs: Long,
    /** 统计区间内累计前台时长（毫秒）。 */
    val totalTimeInForegroundMs: Long,
    /** 是否为查询时刻推断出的当前前台应用（近似判断，见 AppUsageProvider 说明）。 */
    val isCurrentForeground: Boolean = false,
)

/**
 * 一次应用情况查询的完整快照：数据 + 统计区间 + 查询时间，
 * 保证对方看到的每个数字都有明确的时间语义，不产生误读。
 */
@Serializable
data class AppUsageSnapshot(
    /** 查询时刻（epoch 毫秒）。 */
    val queriedAtMs: Long,
    /** 统计区间起点（epoch 毫秒）。 */
    val rangeStartMs: Long,
    /** 统计区间终点（epoch 毫秒）。 */
    val rangeEndMs: Long,
    /** 当前前台应用（近似推断）；推断不出时为 null，不要用最近使用第一名冒充。 */
    val currentForeground: AppUsageInfo?,
    /** 区间内最近使用列表，按 lastTimeUsedMs 倒序。 */
    val recentApps: List<AppUsageInfo>,
    /**
     * 后台应用近似列表：区间内用过、且当前不在前台的应用。
     * 这不是系统进程列表——安卓不向普通应用提供完整后台进程信息（见 AppUsageProvider），
     * UI 文案必须写「最近用过（近似）」，禁止写成「正在后台运行」。
     */
    val backgroundApproxApps: List<AppUsageInfo>,
)
