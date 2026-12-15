package app.paralino.android.interop.billing

import app.paralino.android.interop.model.ConsentScope

/**
 * 付费门禁：只管「本机权益」，不管「对方同意」。
 *
 * 铁律：
 * - 付费 ≠ 对方同意。check 返回 [PaywallDecision.Allowed] 只说明不用再付费，
 *   之后必须照常走互通确认 / 常设授权 / 系统弹窗（MediaProjection、CAMERA 等）/
 *   屏蔽 / 保存同意。任何一层都不能因为「已付费」而跳过。
 * - 反过来，对方同意了也不等于免费：付费功能在发起请求前先过本门禁，
 *   没权益就进付费页，不要先打扰对方弹窗、对方点了同意才告诉用户要付费。
 * - 免费功能直接放行，不查令牌、不联网。
 * - 判定依据是验签通过的 [Entitlement]（由 EntitlementStore 每次加载重验签），
 *   本类不读任何明文「已购」标记。
 *
 * 阶段44-2 分档：硬门禁只有麦克风（[check] 拦截）；相册前 10 张、
 * 摄像头/实时屏幕流畅档、截屏半屏是分档限制，不拦截发起，
 * 放开判定走 [hasEntitlement] / [albumPhotoLimit] / [captureQuality]，
 * 且共享方（对方手机）按请求方权益在源头执行同一上限，
 * 改观看端客户端绕不过对方手机的源头限制（对方改机除外，
 * 见清单边界说明）。
 *
 * 拦截点：
 * 1. 互通面板麦克风卡点击时（锁标识）；相册/摄像头/屏幕不拦截；
 * 2. 会话真正启动前复核一次（防付费页返回后状态变化）；
 * 3. 录制开关开启时（按会话 scope 判定，见 [checkRecording]）。
 */
class PaywallGate(
    private val config: PaidFeatureConfig = PaidFeatureConfig.DEFAULT,
    /** 当前权益提供者，通常接 EntitlementStore.loadEntitlementOrNull()。 */
    private val entitlementProvider: () -> Entitlement?,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    /** 付费页要卖的商品（价格 / 标题展示与下单 productId 以此为准）。 */
    val product: Product = Product.PAID_FEATURES_V1,
) {

    /**
     * 该 scope 是否硬门禁付费功能（阶段44-2 只有麦克风）。
     * UI 用它决定卡片是否显示锁标识；相册/摄像头/屏幕是分档限制、
     * 不显示锁，只在受限处小字提示。开关关闭时恒 false。
     */
    fun isPaidFeature(scope: ConsentScope): Boolean =
        BillingFeatureSwitch.ENABLED && config.isPaid(scope)

    /** wireName 版，供 UI 层 InteropFeature.scopeWireName 直接调用。未知 wireName 按免费处理并放行前仍走授权门禁。 */
    fun isPaidFeature(wireName: String): Boolean =
        ConsentScope.fromWireName(wireName)?.let { isPaidFeature(it) } ?: false

    /**
     * 判定一个 scope 现在能不能用（只判付费层）。
     *
     * 顺序：免费 → 放行；付费但无令牌 / 令牌不含该功能 → 需付费；
     * 服务器已确认退款撤销 → 已撤销；令牌过期 → 已过期；
     * 令牌覆盖该功能且有效 → 放行。
     */
    fun check(scope: ConsentScope): PaywallDecision {
        // 开关关闭直接放行，不查令牌、不进付费页。
        // 放行只代表付费层通过，对方同意 / 系统授权 / 屏蔽照常。
        if (!BillingFeatureSwitch.ENABLED) {
            return PaywallDecision.Allowed(scope, paid = false)
        }
        if (!config.isPaid(scope)) return PaywallDecision.Allowed(scope, paid = false)
        val entitlement = entitlementProvider()
            ?: return PaywallDecision.NeedsPayment(scope, product)
        val now = nowProvider()
        return when {
            entitlement.status == EntitlementStatus.REVOKED ->
                PaywallDecision.Revoked(scope, entitlement)
            entitlement.isExpiredAt(now) ->
                PaywallDecision.Expired(scope, entitlement)
            !entitlement.covers(scope) ->
                // 买过别的商品 / 旧版功能集不含此项：仍需付费（付费页应说明是补购 / 升级）。
                PaywallDecision.NeedsPayment(scope, product)
            else -> PaywallDecision.Allowed(scope, paid = true)
        }
    }

    /** wireName 版判定；未知 wireName 返回放行（授权层仍会拦未知 scope，付费层不越权）。 */
    fun check(wireName: String): PaywallDecision {
        val scope = ConsentScope.fromWireName(wireName)
            ?: return PaywallDecision.Allowed(null, paid = false)
        return check(scope)
    }

    /**
     * 录制开关的付费判定：录的是哪路就按哪路 scope 判。
     * 阶段44-2 后摄像头/屏幕录制随会话档位走（未付费流畅档），
     * 不另设硬门禁；与对方保存同意（saveAllowed）仍是两道独立
     * 门禁：saveAllowed=false → 对方未同意保存，不得录制保存。
     */
    fun checkRecording(sessionScope: ConsentScope): PaywallDecision = check(sessionScope)

    /**
     * 截屏完整度：截屏本身免费放行（[check] 对 SCREEN_CAPTURE 返回 Allowed），
     * 未付费为 [CaptureQuality.HALF_FREE]（左半马赛克），
     * 权益令牌含 screen.capture 且有效为 [CaptureQuality.FULL_PAID]。
     * 请求方 UI 用它标注「免费半屏」；被截手机源头处理时，
     * 接入层须以验签通过的请求方权益令牌判定后传入截屏管线，
     * 未能验签一律按 HALF_FREE（fail-safe，不给完整图）。
     */
    fun captureQuality(): CaptureQuality {
        // 开关关闭：截屏完整显示，不走半屏马赛克（敏感屏蔽照常）。
        if (!BillingFeatureSwitch.ENABLED) return CaptureQuality.FULL_PAID
        val entitlement = entitlementProvider() ?: return CaptureQuality.HALF_FREE
        val now = nowProvider()
        return if (entitlement.status != EntitlementStatus.REVOKED &&
            !entitlement.isExpiredAt(now) &&
            entitlement.covers(ConsentScope.SCREEN_CAPTURE)
        ) {
            CaptureQuality.FULL_PAID
        } else {
            CaptureQuality.HALF_FREE
        }
    }

    /**
     * 本机权益是否覆盖 [scope]（分档放开判定：相册全量、
     * 摄像头/屏幕自由选档等）。开关关闭恒 true（全放开）；
     * 开关开时只认验签通过、未撤销未过期的令牌 covers，
     * 无令牌/不含该项一律 false（fail-safe 按未付费受限）。
     * 注意这只判付费层，对方同意门禁另判、不可跳过。
     */
    fun hasEntitlement(scope: ConsentScope): Boolean {
        if (!BillingFeatureSwitch.ENABLED) return true
        val entitlement = entitlementProvider() ?: return false
        return entitlement.status != EntitlementStatus.REVOKED &&
            !entitlement.isExpiredAt(nowProvider()) &&
            entitlement.covers(scope)
    }

    /** 完整功能是否已开通（令牌覆盖全部权益项）：入口小卡状态用。 */
    fun isFullyUnlocked(): Boolean =
        PaidFeatureConfig.ENTITLEMENT_FEATURES.all { hasEntitlement(it) }

    /**
     * 相册可见张数上限：未付费前 [PaidFeatureConfig.FREE_ALBUM_PHOTO_LIMIT]
     * 张；已付费返回 null 表示不限（仍受对方授权范围约束）。
     */
    fun albumPhotoLimit(): Int? =
        if (hasEntitlement(ConsentScope.ALBUM_READ)) {
            null
        } else {
            PaidFeatureConfig.FREE_ALBUM_PHOTO_LIMIT
        }

    /** 当前权益综合状态（付费页 / 设置页展示用；无令牌 = 未购）。 */
    fun currentStatus(): EntitlementStatus {
        val entitlement = entitlementProvider() ?: return EntitlementStatus.NOT_PURCHASED
        return entitlement.statusAt(nowProvider())
    }
}

/** 付费判定结果。UI 按类型分流：放行 / 进付费页 / 过期提示续费 / 撤销提示联系客服。 */
sealed interface PaywallDecision {
    /** 放行（付费层）。[paid] true = 付费功能且权益有效；false = 免费功能。之后仍须走授权门禁。 */
    data class Allowed(val scope: ConsentScope?, val paid: Boolean) : PaywallDecision

    /** 需付费：进付费页卖 [product]。文案须明示买的是本机功能权益，对方仍需同意才能查看。 */
    data class NeedsPayment(val scope: ConsentScope, val product: Product) : PaywallDecision

    /** 权益已过期（订阅预留；买断商品正常不会出现）。提示续费 / 重新购买。 */
    data class Expired(val scope: ConsentScope, val entitlement: Entitlement) : PaywallDecision

    /** 权益已被退款 / 撤销。提示已退款、功能停用；不要引导重复付款刷单，先查订单状态。 */
    data class Revoked(val scope: ConsentScope, val entitlement: Entitlement) : PaywallDecision
}

/** 便捷判断：是否付费层放行。注意这不代表可以开始查看，授权门禁另判。 */
val PaywallDecision.isAllowed: Boolean
    get() = this is PaywallDecision.Allowed
