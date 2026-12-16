package app.paralino.android.interop.billing

import app.paralino.android.BuildConfig

/**
 * 付费功能全局开关（阶段44-2 定版，Young 明确要求启用收费）。
 *
 * 此前口径是「收费先不加、等验证」（第二十七阶段 E 全免费）；
 * 现按新要求启用既有 ¥50 一次性权益（[PaywallGate] / Entitlement
 * 令牌 / 付费页 / 订单与交易号开通全部沿用），入口保持低调：
 * 只在页面下方小卡与受限处小字出现，不占顶部、不弹营销。
 *
 * 启用后的分档（判定统一走 [PaywallGate]，不要在各处散落判断）：
 * - 相册：未付费只显示前 6 张，更多需付费；
 * - 摄像头 / 实时屏幕：未付费只能流畅档（最低像素），
 *   付费后默认清晰度且可自由选择其它档位；
 * - 麦克风：未付费不能发起，付费解锁（硬门禁）；
 * - 截屏：不收费，未付费也完整显示（阶段45-A 取消半屏方案），
 *   敏感内容打码照常，不因免费而放行原文。
 *
 * 注意：付费不等于对方同意。互通确认 / 常设授权 / 系统弹窗 /
 * 敏感内容屏蔽 / 保存同意全部照常，见 [PaywallGate] 铁律。
 * 本开关只管 My Love 自有 ¥50 权益；原软件订阅 / 套餐上限
 * 不随本开关恢复（GroupPickerScreen 已与本开关解耦）。
 */
object BillingFeatureSwitch {

    /**
     * true = 启用 ¥50 分档收费；false = 全免费。
     * 免费上架版构建传 -PstoreFree=true（BuildConfig.storeFreeEdition），
     * 付费分档与个人收款码入口随之关闭；默认构建不变。
     */
    val ENABLED: Boolean = !BuildConfig.storeFreeEdition
}
