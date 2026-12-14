package app.paralino.android.interop.billing

/**
 * 付费功能全局开关（第二十七阶段 E 定版）。
 *
 * Young 定版：先不添加自己的收费项目。付费入口 / 付费墙 / ¥50 锁
 * 全部隐藏停用，功能全免费开放验证：摄像头 / 屏幕 / 麦克风不拦截，
 * 截屏完整显示。付费代码（[PaywallGate]、权益令牌、付费墙 UI、
 * 订单客户端）全部保留，只由本开关关闭；将来恢复收费只改这里为
 * true，并重新接回入口展示，不要在各处散落判断。
 *
 * 关闭时口径（各接入点统一认本开关）：
 * - [PaywallGate.isPaidFeature] 恒 false，[PaywallGate.check] 恒放行；
 * - [PaywallGate.captureQuality] 恒完整截屏，源头马赛克管线
 *   （screen/ScreenMasking）同样按完整处理，半屏限制不生效；
 * - UI 层 isPaidFeature() 恒 false，面板不显示锁标识 / 价格文案；
 * - 原软件订阅 / 付费墙路由落中性空状态，不展示任何付费文案。
 *
 * 注意：关付费不等于关授权。互通确认 / 常设授权 / 系统弹窗 /
 * 敏感内容屏蔽 / 保存同意全部照常，见 [PaywallGate] 铁律。
 */
object BillingFeatureSwitch {

    /** false = 付费全关、全免费（当前定版）；true = 恢复付费门禁与入口。 */
    const val ENABLED: Boolean = false
}
