package app.paralino.android.interop.screen

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import app.paralino.android.interop.billing.BillingFeatureSwitch
import app.paralino.android.interop.billing.CaptureQuality
import app.paralino.android.interop.masking.FrameMasker
import app.paralino.android.interop.masking.MaskSource
import app.paralino.android.interop.masking.MaskingGate
import app.paralino.android.interop.masking.MaskingSettings

/**
 * 屏幕类屏蔽接入点（第五阶段 B 组）：截屏 / 实时屏幕在被看手机源头打码。
 *
 * 铁律：原文 Bitmap 不传输、不保存、不进日志；屏蔽不可用或失败一律
 * fail-closed（截屏报错不发送、实时帧丢弃），绝不回退发送原文。
 * 唯一例外是主人自己在设置里关闭屏蔽（[MaskingSettings.enabled]=false，
 * 关闭须二次确认 + 审计，由 UI 组实现）——那是主人的明确决定，不是降级放行。
 * [MaskingSettings.failClosed]=false 不打开发送路径：它只影响 MaskingGate
 * 内部对 OCR 不确定区域的处理（A 组定义），接入层失败仍拒绝发送/丢帧。
 */

/**
 * 当前前台包名提供者，供屏蔽判断「是否敏感 App（银行/支付/密码管理器等）」。
 *
 * 约束：
 * - 包名只在本机用于屏蔽决策，绝不发送给对方、不写日志、不写审计 detail。
 * - 拿不到（无使用情况访问权限、推断不出）返回 null，屏蔽降级为纯 OCR，
 *   不得因此放行原文——OCR 不确定时由 MaskingGate 整帧屏蔽（fail-closed）。
 * - 禁止用无障碍服务推断前台应用（与 apps/AppUsageProvider 同一铁律）。
 */
fun interface ForegroundPackageProvider {
    fun currentForegroundPackage(): String?
}

/**
 * 基于 UsageStatsManager 的默认实现：推断方法与
 * apps/UsageStatsAppUsageProvider.inferCurrentForegroundPackage 相同
 * （queryEvents 取最近一次 ACTIVITY_RESUMED 且其后未 PAUSED 的包）。
 *
 * 为什么不直接调用 AppUsageProvider.currentForegroundApp()：该接口是
 * APPS_USAGE 授权会话内的对外查询——无会话直接失败、每次调用记审计 VIEWED。
 * 截屏/共享会话通常没有 APPS_USAGE 会话，调用必然失败且污染审计。
 * 本类只复用其「使用情况访问」能力做本机屏蔽决策，不对外发送任何数据；
 * 接入层若已有 AppUsageProvider 会话，可经
 * [ScreenShareRuntime.foregroundPackageProvider] 注入覆盖本实现。
 * 后续建议 apps 组提供无会话/无审计的轻量查询，本类即可删除（见 INTEGRATION.md）。
 */
class UsageStatsForegroundPackageProvider(context: Context) : ForegroundPackageProvider {

    private val appContext: Context = context.applicationContext

    override fun currentForegroundPackage(): String? {
        if (!hasUsageAccessPermission()) return null
        val manager = appContext.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val events = runCatching {
            manager.queryEvents(now - FOREGROUND_LOOKBACK_MS, now)
        }.getOrNull() ?: return null
        val event = UsageEvents.Event()
        var foregroundPackage: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> foregroundPackage = event.packageName
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    if (event.packageName == foregroundPackage) foregroundPackage = null
                }
            }
        }
        // 本应用在前台（如确认弹窗）时不算敏感 App，交给 OCR 判断画面内容。
        return foregroundPackage?.takeIf { it != appContext.packageName }
    }

    private fun hasUsageAccessPermission(): Boolean {
        val appOps = appContext.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private companion object {
        /** 与 AppUsageProvider 一致：回看 24 小时事件，避免长时间停留在同一 App 时推断不到。 */
        const val FOREGROUND_LOOKBACK_MS: Long = 24L * 60 * 60 * 1000
    }
}

/**
 * 实时屏幕帧打码挂钩：WebRTC 帧适配层（[ScreenFrameSink] 实现）调用。
 *
 * 契约：
 * - 输入一帧 Bitmap，返回打码后 Bitmap；返回 null 表示丢弃该帧（fail-closed），
 *   调用方不得改发原帧。
 * - 实现内部走 [MaskingGate.process]（[MaskSource.SCREEN_LIVE]）+
 *   [ScreenMaskingPolicy] 节流；敏感 App / OCR 不确定时返回整帧占位图
 *   （由 MaskingGate 生成），保持视频轨连续而不是发原文或黑屏冒充。
 * - 不得持有/保存原文 Bitmap，处理完即回收（返回图与原图相同时由调用方回收）。
 */
fun interface LiveFrameMaskingHook {
    suspend fun maskFrame(bitmap: Bitmap, foregroundPackage: String?): Bitmap?
}

/**
 * 实时帧打码节流策略（OCR 跑不动每帧，必须节流 + 区间复用）：
 *
 * - OCR/敏感判断至多每 [OCR_INTERVAL_MS] 跑一次；两次判断之间复用上次
 *   MaskDecision 的区域对每帧打码（区域是归一化坐标，与分辨率无关）。
 * - 前台包名变化立即失效旧区间并重新判断；切到敏感 App 立即整帧屏蔽，
 *   不等下一个 OCR 周期。
 * - 判断超时（超过 [DECISION_TIMEOUT_MS]）或失败：该周期内整帧占位/丢帧，
 *   绝不发原文；不阻塞采集线程，处理不过来丢帧。
 * - 通知栏下拉、验证码横幅等瞬时内容靠 OCR 区间覆盖；区间复用窗口内
 *   新出现的敏感内容最长暴露一个 OCR 周期——这是实时路径的已知残余风险，
 *   缩短周期与整帧策略由 A 组在 MaskingGate 内权衡，接入层不放宽。
 */
object ScreenMaskingPolicy {
    /** OCR/敏感判断最小间隔。 */
    const val OCR_INTERVAL_MS: Long = 500L

    /** 单次判断超时：超时按失败处理（整帧占位/丢帧）。 */
    const val DECISION_TIMEOUT_MS: Long = 1_000L

    /** 单帧截屏打码超时：超时截屏失败报错，不发送原文。 */
    const val SCREENSHOT_TIMEOUT_MS: Long = 15_000L
}

/**
 * 截屏打码（源头，发送前）：返回可发送的打码后 Bitmap。
 *
 * fail-closed 行为（[settings] 启用屏蔽时）：
 * - [gate] 未注入（null）→ 抛 [IllegalStateException]，截屏失败、不发送；
 *   绝不把「屏蔽没接上」当作「不用屏蔽」。
 * - gate 抛异常/超时由调用方捕获，同样不发送。
 * - 整帧屏蔽时 gate 返回占位图，照常发送占位图（对方看到「已屏蔽」而非原文）。
 *
 * [settings].enabled=false（主人已关闭屏蔽）时跳过敏感屏蔽，
 * 但 [quality]=HALF_FREE 时左半马赛克照常（付费限制与屏蔽开关独立）。
 * 返回图可能与 [bitmap] 相同（Pass 或关闭屏蔽）或为新图；调用方编码后
 * 负责回收返回图，且当返回图 !== [bitmap] 时回收原文图。
 */
suspend fun maskScreenshotBitmap(
    bitmap: Bitmap,
    gate: MaskingGate?,
    settings: MaskingSettings,
    foregroundPackage: String?,
    quality: CaptureQuality = CaptureQuality.HALF_FREE,
): Bitmap {
    val prepared = prepareScreenshotBitmaps(
        bitmap = bitmap,
        gate = gate,
        settings = settings,
        foregroundPackage = foregroundPackage,
        quality = quality,
        // 旧入口不产完整图：只给可发送图，完整图密文走托管管线。
        saveAllowed = false,
    )
    return prepared.preview
}

/**
 * 第十一阶段截屏产物（编码前）：[preview] 可直接显示/保存；
 * [fullMasked] 为敏感屏蔽后的完整图，仅免费截屏 + 对方同意保存时
 * 非空，调用方加密托管后回收，绝不明文发送/保存。
 * 所有权：调用方负责回收 [preview] 与 [fullMasked] 及原文图中
 * 互不相同的每一张（同一张只回收一次）。
 */
class PreparedScreenshotBitmaps(
    val preview: Bitmap,
    val fullMasked: Bitmap?,
)

/**
 * 截屏源头处理（第十一阶段）：先敏感屏蔽（永久，付费不恢复），再按
 * 完整度与保存同意分流——
 * - FULL_PAID：preview = 完整图，fullMasked = null（无需托管）；
 * - HALF_FREE + saveAllowed：preview = 半屏马赛克图，
 *   fullMasked = 屏蔽后完整图（待加密托管，付费后可解锁）；
 * - HALF_FREE + 未同意保存：只产半屏预览，完整图不保留、不托管。
 * fail-closed 口径同 [maskScreenshotBitmap]：屏蔽启用而 gate 未注入
 * 抛异常，不发送任何画面。
 */
suspend fun prepareScreenshotBitmaps(
    bitmap: Bitmap,
    gate: MaskingGate?,
    settings: MaskingSettings,
    foregroundPackage: String?,
    quality: CaptureQuality = CaptureQuality.HALF_FREE,
    saveAllowed: Boolean = false,
): PreparedScreenshotBitmaps {
    // 顺序不可换：先敏感内容屏蔽，再免费半屏马赛克（第十阶段）。
    // 半屏与屏蔽开关无关：主人关闭屏蔽也不等于免费给完整图。
    val sensitiveMasked: Bitmap = if (!settings.enabled) {
        bitmap
    } else {
        val activeGate = gate ?: throw IllegalStateException(
            "屏蔽不可用（MaskingGate 未注入），截屏已取消，未发送任何画面",
        )
        activeGate.process(bitmap, MaskSource.SCREENSHOT, foregroundPackage).bitmap
    }
    // 定版全免费（BillingFeatureSwitch 关闭）：截屏完整显示，
    // 调用方传入的半屏判定不生效；敏感内容屏蔽已在上面照常完成。
    val effectiveQuality = if (BillingFeatureSwitch.ENABLED) {
        quality
    } else {
        CaptureQuality.FULL_PAID
    }
    if (effectiveQuality == CaptureQuality.FULL_PAID) {
        return PreparedScreenshotBitmaps(preview = sensitiveMasked, fullMasked = null)
    }
    val half = FrameMasker.halfScreenMosaic(sensitiveMasked)
    return if (saveAllowed) {
        // 保留屏蔽后完整图待加密托管；half 是副本，两图互不影响。
        PreparedScreenshotBitmaps(preview = half, fullMasked = sensitiveMasked)
    } else {
        if (half !== sensitiveMasked && sensitiveMasked !== bitmap &&
            !sensitiveMasked.isRecycled
        ) {
            sensitiveMasked.recycle()
        }
        PreparedScreenshotBitmaps(preview = half, fullMasked = null)
    }
}
