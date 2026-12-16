package app.paralino.android.interop.apps

import app.paralino.android.utils.L10n

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import app.paralino.android.interop.audit.AuditLog
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.model.ConsentGrant
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.model.GrantVerifier
import java.util.UUID

/**
 * 应用情况提供者接口（被查看方一侧）。
 *
 * 铁律（全部互通确认，禁止绕过）：
 * - 数据来源只能是 UsageStatsManager；禁止用无障碍服务推断前台应用，
 *   禁止用任何旁路手段获取应用使用情况。
 * - 「使用情况访问」不是普通运行时权限：对方必须亲自到系统设置里
 *   手动为本应用打开开关（[usageAccessSettingsIntent] 只能跳转引导，
 *   不能代开、不能绕过）。未授予时所有查询返回失败并记审计 REJECTED。
 * - 每次会话都必须有对方明确同意（APPS_USAGE 票据）；会话外查询一律拒绝。
 *   每次查询/开始/停止都写审计，双方各存一份。
 * - 停止路径：[endSession] 后立即拒绝后续查询；对方也可在系统设置随时关掉
 *   「使用情况访问」，下一次查询会因权限检查失败而自动结束并记审计。
 */
interface AppUsageProvider {

    /** 系统「使用情况访问」是否已由用户在系统设置中手动授予。 */
    fun hasUsageAccessPermission(): Boolean

    /**
     * 跳转系统「使用情况访问」设置页的引导 Intent。
     * 只能引导用户手动开启；跳转前 UI 必须说明用途与可见范围，
     * 用户不开也不要反复跳转骚扰。
     */
    fun usageAccessSettingsIntent(): Intent

    /**
     * 开始一次应用情况会话：校验 APPS_USAGE 票据 + 使用情况访问权限，
     * 通过后登记会话并记审计 STARTED。失败记 REJECTED 且不登记。
     */
    fun beginSession(peerDeviceId: String, grant: ConsentGrant): Result<Unit>

    /** 结束会话并记审计 STOPPED；之后所有查询拒绝，直到下一次 [beginSession]。 */
    fun endSession(reason: String = L10n.t("用户停止"))

    val isSessionActive: Boolean

    /**
     * 当前前台应用（近似推断，见实现说明）。推断不出返回 null（成功但无结果），
     * 无会话/无权限返回 failure。每次调用记审计 VIEWED。
     */
    fun currentForegroundApp(): Result<AppUsageInfo?>

    /** 区间内最近使用列表，按最后使用时间倒序。每次调用记审计 VIEWED。 */
    fun recentApps(rangeStartMs: Long, rangeEndMs: Long, limit: Int = 50): Result<List<AppUsageInfo>>

    /**
     * 后台应用近似列表（区间内用过且当前不在前台）。
     * 不是系统进程列表，语义限制见实现与 AppUsageSnapshot 说明。每次调用记审计 VIEWED。
     */
    fun backgroundApproxApps(
        rangeStartMs: Long,
        rangeEndMs: Long,
        limit: Int = 50,
    ): Result<List<AppUsageInfo>>

    /** 一次取齐前台/最近/后台近似的快照，区间语义完整，推荐对外发送用这个。 */
    fun snapshot(rangeStartMs: Long, rangeEndMs: Long, limit: Int = 50): Result<AppUsageSnapshot>
}

/**
 * UsageStatsManager 实现。
 *
 * 平台限制（必须如实告知对方，禁止包装成更强的能力）：
 * - UsageStatsManager 自 API 21 起可用（本项目 minSdk 29，无需额外守卫，
 *   但「使用情况访问」开关在各厂商 ROM 的设置路径略有不同，引导文案需兼容）。
 * - 拿不到完整后台进程列表：ActivityManager 的运行进程查询自 API 22 起
 *   只返回本应用自身进程；普通应用没有任何正规 API 能列出其他应用的后台进程。
 *   [backgroundApproxApps] 只能用使用统计近似（区间内用过、当前不在前台），
 *   其中应用可能早已退出，也可能有正在运行但区间内没用过的应用不在列表里。
 * - 当前前台应用是近似推断：queryEvents 的 ACTIVITY_RESUMED/ACTIVITY_PAUSED
 *   事件可能延迟、合并或缺失（锁屏、厂商省电策略都会影响），
 *   推断结果只代表「最近一次记录到的前台切换」，不是实时精确状态。
 * - queryUsageStats 是聚合统计：区间边界按系统桶（日/周/月）对齐，
 *   totalTimeInForeground 可能与区间不完全吻合；刚用过的应用可能尚未落账。
 * - 部分应用（系统组件、工作资料等）可能不出现在统计里，属系统行为，不要试图补齐。
 *
 * Manifest 声明（接入时手动加，本任务不改现有 Manifest）：
 * ```xml
 * <!-- 使用情况访问：声明后仍须用户在系统设置手动开启，声明本身不产生权限 -->
 * <uses-permission
 *     android:name="android.permission.PACKAGE_USAGE_STATS"
 *     tools:ignore="ProtectedPermissions" />
 * ```
 * Google Play 对 PACKAGE_USAGE_STATS 有专门政策审核（核心功能说明+演示），上架前须申报。
 */
class UsageStatsAppUsageProvider(
    context: Context,
    private val auditLog: AuditLog,
    /** 票据签名校验；接入加密层后必须注入，未注入时仅做时间窗/范围检查（骨架阶段）。 */
    private val grantVerifier: GrantVerifier? = null,
) : AppUsageProvider {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var peerDeviceId: String? = null

    @Volatile
    private var activeGrant: ConsentGrant? = null

    override val isSessionActive: Boolean
        get() = peerDeviceId != null

    override fun hasUsageAccessPermission(): Boolean {
        val appOps = appContext.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // API 29+ 推荐 unsafeCheckOpNoThrow（checkOpNoThrow 已弃用）。
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        }
        if (mode != AppOpsManager.MODE_ALLOWED) return false
        // 双重确认且必须查到其他应用：未授予「使用情况访问」时
        // queryUsageStats 不是返回空，而是只返回本应用自己的
        // 统计。旧实现只判非空，本软件自己一条就误判已授权，
        // 对方看到的永远只有 My Love（电话/微信全被系统过滤）。
        // 探测窗口拉长到 30 天，避免短期没用其他应用误判未授权。
        val manager = usageStatsManager() ?: return false
        val now = System.currentTimeMillis()
        val stats = runCatching {
            manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                now - PERMISSION_PROBE_WINDOW_MS,
                now,
            )
        }.getOrNull()
        return stats.orEmpty().any { it.packageName != appContext.packageName }
    }

    override fun usageAccessSettingsIntent(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    override fun beginSession(peerDeviceId: String, grant: ConsentGrant): Result<Unit> {
        if (isSessionActive) {
            return Result.failure(IllegalStateException(L10n.t("应用情况会话已在进行中，先结束再重新开始")))
        }
        val now = System.currentTimeMillis()
        if (!grant.isValidAt(now, expectedScope = ConsentScope.APPS_USAGE)) {
            audit(peerDeviceId, AuditAction.REJECTED, L10n.t("票据无效或已过期，未开始应用情况会话"))
            return Result.failure(SecurityException(L10n.t("授权票据无效或已过期")))
        }
        if (grantVerifier != null && !grantVerifier.verify(grant)) {
            audit(peerDeviceId, AuditAction.REJECTED, L10n.t("票据签名校验失败，未开始应用情况会话"))
            return Result.failure(SecurityException(L10n.t("授权票据签名校验失败")))
        }
        if (!hasUsageAccessPermission()) {
            audit(peerDeviceId, AuditAction.REJECTED, L10n.t("未授予使用情况访问，未开始应用情况会话"))
            return Result.failure(
                SecurityException(L10n.t("未授予使用情况访问：请引导用户到系统设置手动开启")),
            )
        }
        this.peerDeviceId = peerDeviceId
        this.activeGrant = grant
        audit(peerDeviceId, AuditAction.STARTED, L10n.t("开始应用情况会话"))
        return Result.success(Unit)
    }

    override fun endSession(reason: String) {
        val peer = peerDeviceId
        peerDeviceId = null
        activeGrant = null
        if (peer != null) {
            audit(peer, AuditAction.STOPPED, L10n.tp(L10n.t("结束应用情况会话："), (reason)))
        }
    }

    override fun currentForegroundApp(): Result<AppUsageInfo?> {
        val gate = checkSessionGate(L10n.t("查询当前前台应用"))
        if (gate.isFailure) return Result.failure(gate.exceptionOrNull()!!)
        val foreground = inferForeground()
        val info = foreground?.let { (packageName, isCurrent) ->
            val now = System.currentTimeMillis()
            val stat = queryStats(now - 7 * DAY_MS, now)
                .firstOrNull { it.packageName == packageName }
            toAppUsageInfo(packageName, stat, isCurrentForeground = isCurrent)
        }
        audit(peerDeviceId!!, AuditAction.VIEWED, L10n.t("查询当前前台应用"))
        return Result.success(info)
    }

    override fun recentApps(
        rangeStartMs: Long,
        rangeEndMs: Long,
        limit: Int,
    ): Result<List<AppUsageInfo>> {
        val gate = checkSessionGate(L10n.t("查询最近使用应用"))
        if (gate.isFailure) return Result.failure(gate.exceptionOrNull()!!)
        val foregroundPackage = inferForeground()?.first
        val apps = queryStats(rangeStartMs, rangeEndMs)
            // 排除本软件：同意瞬间本软件必然最近使用，排第一会
            // 挤掉/遮住电话、微信等真正要看的其他应用。
            .filter { it.lastTimeUsed > 0 && it.packageName != appContext.packageName }
            .sortedByDescending { it.lastTimeUsed }
            .take(limit.coerceAtLeast(0))
            .map { stat ->
                toAppUsageInfo(stat.packageName, stat, stat.packageName == foregroundPackage)
            }
        audit(peerDeviceId!!, AuditAction.VIEWED, L10n.tp(L10n.t("查询最近使用应用（"), (apps.size), L10n.t(" 个）")))
        return Result.success(apps)
    }

    override fun backgroundApproxApps(
        rangeStartMs: Long,
        rangeEndMs: Long,
        limit: Int,
    ): Result<List<AppUsageInfo>> {
        val gate = checkSessionGate(L10n.t("查询后台应用近似列表"))
        if (gate.isFailure) return Result.failure(gate.exceptionOrNull()!!)
        val foregroundPackage = inferForeground()?.first
        // 近似定义：区间内用过、且不是当前前台。拿不到真实进程列表，见类注释。
        val apps = queryStats(rangeStartMs, rangeEndMs)
            .filter {
                it.lastTimeUsed > 0 && it.packageName != foregroundPackage &&
                    it.packageName != appContext.packageName
            }
            .sortedByDescending { it.lastTimeUsed }
            .take(limit.coerceAtLeast(0))
            .map { stat -> toAppUsageInfo(stat.packageName, stat, isCurrentForeground = false) }
        audit(peerDeviceId!!, AuditAction.VIEWED, L10n.tp(L10n.t("查询后台应用近似列表（"), (apps.size), L10n.t(" 个）")))
        return Result.success(apps)
    }

    override fun snapshot(
        rangeStartMs: Long,
        rangeEndMs: Long,
        limit: Int,
    ): Result<AppUsageSnapshot> {
        val gate = checkSessionGate(L10n.t("查询应用情况快照"))
        if (gate.isFailure) return Result.failure(gate.exceptionOrNull()!!)
        val foreground = inferForeground()
        val foregroundPackage = foreground?.first
        val stats = queryStats(rangeStartMs, rangeEndMs)
            .filter { it.lastTimeUsed > 0 && it.packageName != appContext.packageName }
            .sortedByDescending { it.lastTimeUsed }
        val recent = stats.take(limit.coerceAtLeast(0)).map { stat ->
            toAppUsageInfo(
                stat.packageName, stat,
                stat.packageName == foregroundPackage && foreground?.second == true,
            )
        }
        val backgroundApprox = stats
            .filter { it.packageName != foregroundPackage }
            .take(limit.coerceAtLeast(0))
            .map { stat -> toAppUsageInfo(stat.packageName, stat, isCurrentForeground = false) }
        val foregroundInfo = foregroundPackage?.let { packageName ->
            val stat = stats.firstOrNull { it.packageName == packageName }
            // isCurrentForeground 只在真前台时为 true；同意瞬间
            // 本软件在前台时回退到最近的其他应用并如实标 false，
            // UI 显示「最近使用的其他应用」不冒充正在使用。
            toAppUsageInfo(
                packageName, stat,
                isCurrentForeground = foreground?.second == true,
            )
        }
        audit(peerDeviceId!!, AuditAction.VIEWED, L10n.tp(L10n.t("查询应用情况快照（最近 "), (recent.size), L10n.t(" 个）")))
        return Result.success(
            AppUsageSnapshot(
                queriedAtMs = System.currentTimeMillis(),
                rangeStartMs = rangeStartMs,
                rangeEndMs = rangeEndMs,
                currentForeground = foregroundInfo,
                recentApps = recent,
                backgroundApproxApps = backgroundApprox,
            ),
        )
    }

    /**
     * 每次查询前的统一门禁：会话存在、票据未过期、使用情况访问仍授予。
     * 任一不满足都结束会话并记审计——尤其是用户在系统设置关掉开关后，
     * 下一次查询必须立即停，而不是继续返回缓存数据（本类不缓存查询结果）。
     */
    private fun checkSessionGate(actionDescription: String): Result<Unit> {
        val peer = peerDeviceId
            ?: return Result.failure(IllegalStateException(L10n.tp(L10n.t("应用情况会话未开始，拒绝"), (actionDescription))))
        val grant = activeGrant
        val now = System.currentTimeMillis()
        if (grant == null || !grant.isValidAt(now, expectedScope = ConsentScope.APPS_USAGE)) {
            endSession(L10n.t("授权票据已过期"))
            return Result.failure(SecurityException(L10n.t("授权票据已过期，已结束应用情况会话")))
        }
        if (!hasUsageAccessPermission()) {
            audit(peer, AuditAction.REJECTED, L10n.tp(L10n.t("使用情况访问已被收回，拒绝"), (actionDescription)))
            endSession(L10n.t("使用情况访问已被收回"))
            return Result.failure(SecurityException(L10n.t("使用情况访问已被收回，已结束应用情况会话")))
        }
        return Result.success(Unit)
    }

    /**
     * 用 queryEvents 推断前台包名，返回 (包名, 是否真在前台)。
     * - 真前台是其他应用：(该包, true)。
     * - 真前台是本软件（同意瞬间必然如此）或已锁屏无前台：
     *   回退到最近一次进入前台的其他应用（电话/微信等），
     *   标 false 如实区分，绝不把 My Love 当结果发给对方。
     * - 事件里只有本软件：返回 null。
     * ACTIVITY_RESUMED/PAUSED 自 API 29 起可用；同时兼容
     * MOVE_TO_FOREGROUND/BACKGROUND（部分 ROM 只报旧事件）。
     */
    private fun inferForeground(): Pair<String, Boolean>? {
        val manager = usageStatsManager() ?: return null
        val now = System.currentTimeMillis()
        val events = runCatching {
            manager.queryEvents(now - FOREGROUND_LOOKBACK_MS, now)
        }.getOrNull() ?: return null
        val event = UsageEvents.Event()
        var foregroundPackage: String? = null
        var lastOtherResumed: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED,
                UsageEvents.Event.MOVE_TO_FOREGROUND,
                -> {
                    foregroundPackage = pkg
                    if (pkg != appContext.packageName) lastOtherResumed = pkg
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.MOVE_TO_BACKGROUND,
                -> {
                    if (pkg == foregroundPackage) foregroundPackage = null
                }
            }
        }
        val current = foregroundPackage
        return when {
            current != null && current != appContext.packageName ->
                current to true
            lastOtherResumed != null -> lastOtherResumed to false
            else -> null
        }
    }

    /**
     * 区间统计并按包名合并。INTERVAL_BEST 在 24 小时区间
     * 可能只落一个日桶、刚用过的应用尚未落账；改
     * INTERVAL_DAILY 后同一包多条（每天一条），必须合并：
     * lastTimeUsed 取最大、totalTimeInForeground 求和，
     * 否则最近列表重复/时长被截断。返回合并后的轻量结构
     * 以 UsageStats 字段语义承载（见 MergedStat）。
     */
    private fun queryStats(rangeStartMs: Long, rangeEndMs: Long): List<MergedStat> {
        val manager = usageStatsManager() ?: return emptyList()
        val raw = runCatching {
            manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                rangeStartMs,
                rangeEndMs,
            )
        }.getOrNull().orEmpty()
        return raw.groupBy { it.packageName }.map { (pkg, list) ->
            MergedStat(
                packageName = pkg,
                lastTimeUsed = list.maxOf { it.lastTimeUsed },
                totalTimeInForeground = list.sumOf { it.totalTimeInForeground },
            )
        }
    }

    private data class MergedStat(
        val packageName: String,
        val lastTimeUsed: Long,
        val totalTimeInForeground: Long,
    )

    private fun toAppUsageInfo(
        packageName: String,
        stat: MergedStat?,
        isCurrentForeground: Boolean,
    ): AppUsageInfo = AppUsageInfo(
        packageName = packageName,
        // 名称为主：QQ/微信/抖音中文映射 > PackageManager label >
        // 包名回退（见 AppDisplayNames），不以包名为主显示。
        appName = AppDisplayNames.resolve(packageName, packageManagerLabel(packageName)),
        lastTimeUsedMs = stat?.lastTimeUsed ?: 0L,
        totalTimeInForegroundMs = stat?.totalTimeInForeground ?: 0L,
        isCurrentForeground = isCurrentForeground,
    )

    /** PackageManager label；包不可见/未安装/为空时返回 null，由映射/包名回退。 */
    private fun packageManagerLabel(packageName: String): String? {
        val packageManager = appContext.packageManager
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // API 33+ 的 ApplicationInfoFlags 重载，旧 int 重载已弃用。
                packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
            packageManager.getApplicationLabel(appInfo).toString()
                .trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun usageStatsManager(): UsageStatsManager? =
        appContext.getSystemService(UsageStatsManager::class.java)

    private fun audit(peerDeviceId: String, action: AuditAction, detail: String) {
        runCatching {
            auditLog.append(
            AuditEntry(
                id = UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                peerDeviceId = peerDeviceId,
                scope = ConsentScope.APPS_USAGE,
                action = action,
                detail = detail,
            )
            )
        }
    }

    private companion object {
        const val DAY_MS: Long = 24L * 60 * 60 * 1000
        /** 权限探测窗口：最近一天有统计记录才认为使用情况访问已授予。 */
        const val PERMISSION_PROBE_WINDOW_MS: Long = 30 * DAY_MS
        /** 前台推断回望窗口：太短会漏掉长时间停留的应用，太长事件量过大。 */
        const val FOREGROUND_LOOKBACK_MS: Long = DAY_MS
    }
}
