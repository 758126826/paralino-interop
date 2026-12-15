package app.paralino.android.interop.standing

import app.paralino.android.interop.model.ConsentScope

/**
 * 共享设置「各功能开关」的纯判定逻辑（与长期授权同一数据源）。
 *
 * 同一数据源口径：共享设置页的逐项开关不另存一份偏好，
 * 直接读写 [StandingGrantRepository] 的长期授权记录
 * （interop-standing-grants.json，与长期授权管理、对方请求
 * 判定侧 InteropSessionManager/StandingAuthorizer 同一文件）。
 * 任一处拨动落盘后，另一处重新读取即同步。
 *
 * 弹窗口径（主人强调）：首次同意一次后永不弹窗——已开的项
 * 对方请求直接查看；不想授权在共享设置关闭，关掉的项对方
 * 请求直接静默拒绝、不弹窗打扰本机，申请方明示对方已关闭
 * （见 [silentRejectCode]）。唯一保留的是安卓系统截屏/屏幕
 * 确认（MediaProjection 系统规则，每次必弹，界面明示）。
 * 例外只有授权本身已失效到无法自动执行、且无逐项关闭时
 * （十二项全开但已过期/未生效/记录非法/验签不过，见
 * [shouldPromptForConsent]）：弹一次同意窗，主人点同意即
 * 补齐修复为全量，之后恢复免弹；静默拒绝会让这种授权
 * 永久死锁、对方永远进不来，与「过期/验签失败补齐」矛盾。
 *
 * 状态口径：
 * - 生效中（未撤销、未过期）：开关状态 = scopes 是否含该项；
 *   拨动即改版保存；全部关掉 = 空集合，调用方走撤销
 *   （授权模型不允许空 scopes 的生效记录）。
 * - 已撤销 / 已过期：全部按「关」显示（旧 scopes 只是墓碑/
 *   历史，不再生效）；此时打开任意一项 = 只开通这一项重新
 *   生效（不把撤销前的全部项悄悄恢复），保存开关重置为关，
 *   主人再逐项打开需要的。
 * - 从未开通（无记录）：共享设置不凭空创建长期授权，
 *   界面引导去长期授权管理/成员页开通，或对方请求时点同意。
 */
object SharingFeatureSwitches {

    /** 授权此刻是否生效（未撤销、已生效、未过期）。 */
    fun isActive(grant: StandingGrant?, now: Long): Boolean =
        grant != null && grant.isActiveAt(now)

    /**
     * 开关显示状态：只有生效中且 scopes 含该项才显示开。
     * 已撤销/已过期一律显示关，避免主人误以为还在共享。
     */
    fun isChecked(grant: StandingGrant?, scope: ConsentScope, now: Long): Boolean =
        isActive(grant, now) && grant != null && scope in grant.scopes

    /**
     * 拨动一项后的新 scopes 集合，调用方据此保存/撤销：
     * - 生效中：增删该项；返回空集合 = 全部关掉，调用方撤销。
     * - 已撤销/已过期打开一项：只含这一项（重新开通单项）。
     * - 已撤销/已过期关一项：本就全关，返回空集合（无变化，
     *   调用方不应重复撤销/保存）。
     * - 无记录：返回 null，共享设置不创建授权，界面引导开通。
     */
    fun nextScopes(
        grant: StandingGrant?,
        scope: ConsentScope,
        enabled: Boolean,
        now: Long,
    ): Set<ConsentScope>? {
        if (grant == null) return null
        if (!isActive(grant, now)) {
            return if (enabled) setOf(scope) else emptySet()
        }
        return if (enabled) grant.scopes + scope else grant.scopes - scope
    }

    /**
     * 保存开关（saveAllowed）在拨动功能项后的取值：
     * 生效中沿用现值（关功能不顺带改保存）；已撤销/已过期
     * 重新开通单项时重置为关（不恢复撤销前的保存许可）。
     */
    fun nextSaveAllowed(grant: StandingGrant?, now: Long): Boolean =
        if (isActive(grant, now)) grant?.saveAllowed == true else false

    /**
     * 对方请求该功能时，是否属于「主人已明确关闭」：
     * - 生效中但该项不在 scopes：逐项关掉的项（或从未打开过
     *   的项，两者在记录上同形，一律尊重为关闭）；
     * - 已撤销：全部关闭。
     * 命中时静默拒绝（见 [silentRejectCode]），不弹窗打扰本机。
     * 无记录不算明确关闭：那是首次同意，弹窗一次开通全部；
     * 已过期/不在时间段另有静默拒绝码，同样不弹窗。
     */
    fun isExplicitlyClosed(
        grant: StandingGrant?,
        scope: ConsentScope,
        now: Long,
    ): Boolean {
        if (grant == null) return false
        if (grant.revoked) return true
        return isActive(grant, now) && scope !in grant.scopes
    }

    /**
     * 这份授权里是否存在主人明确关掉的项（已撤销 = 全部关；
     * scopes 不是十二项全开 = 有逐项关闭）。存在时，任何一次
     * 弹窗同意都不得走「补齐十二项全开」——那会把主人关掉的
     * 其他项一并重新打开；只能只同意这一次，开关保持原样。
     * 无记录或十二项全开（只是过期/时间段/保存关）才允许
     * 一次同意开通/补齐。
     */
    fun hasExplicitClosures(grant: StandingGrant?): Boolean =
        grant != null &&
            (grant.revoked ||
                grant.scopes.size < StandingGrant.STANDING_SCOPES.size)

    /**
     * 未命中自动共享时是否弹同意窗（调用方先走
     * StandingAuthorizer，命中自动执行的不进这里）：
     * - 无记录 = 首次同意，弹窗一次开通全部十二项 + 保存；
     * - 无逐项关闭（十二项全开、未撤销）但授权已失效：
     *   已过期/尚未生效、记录结构非法、或验签不过
     *   （[grantVerified] 为调用方用本机公钥验签结果）——
     *   弹窗，同意即补齐修复（改版重签、换直至撤销、全天、
     *   保存开），之后恢复免弹。旧口径一律静默拒绝会让
     *   过期/验签失败的授权永久死锁，补齐分支永远走不到。
     * - 其余不弹窗、静默拒绝（见 [silentRejectCode]）：
     *   已撤销、逐项关闭（scopes 不满十二项，含旧版部分
     *   授权——记录上与逐项关闭同形，无法区分，一律尊重
     *   为关闭，绝不借补齐重开）、不在允许时间段内
     *   （主人自设的安静时段，段外弹窗等于废掉它）。
     * 保存关/限时档但仍生效的授权能自动执行的照常自动
     * 执行（保存按交集只看不存），不为补齐保存/档位弹窗
     * 打扰；补齐走互惠确认或主人在设置里改。
     */
    fun shouldPromptForConsent(
        grant: StandingGrant?,
        now: Long,
        grantVerified: Boolean,
    ): Boolean {
        if (grant == null) return true
        if (hasExplicitClosures(grant)) return false
        return grant.validate(requireSignature = true).isNotEmpty() ||
            !grantVerified ||
            grant.isExpiredAt(now) ||
            now < grant.issuedAt
    }

    /**
     * 静默拒绝码：不弹同意窗时（见 [shouldPromptForConsent]）
     * 对方请求未命中自动共享的直接拒绝、不弹窗打扰本机，
     * 拒绝码经回执 detail 传给申请方明示原因。返回 null
     * 表示不静默拒绝：
     * - 无记录 = 首次同意，弹窗一次开通全部（之后永不弹窗）；
     * - 生效中、该项已开、在时间段内 = 应已自动执行，
     *   调用方若仍未命中按 [REJECT_STANDING_INVALID]
     *   静默拒绝，不弹窗（无逐项关闭的过期/验签失败已由
     *   [shouldPromptForConsent] 先行分流去弹窗补齐，
     *   走到这里的只剩逐项关闭/撤销/时间段外等情形）。
     * 判定顺序与 StandingAuthorizer 一致：撤销 → 过期 →
     * 逐项关闭 → 时间段外。
     */
    fun silentRejectCode(
        grant: StandingGrant?,
        scope: ConsentScope,
        now: Long,
    ): String? {
        if (grant == null) return null
        if (grant.revoked) return REJECT_STANDING_REVOKED
        if (grant.isExpiredAt(now) || now < grant.issuedAt) {
            return REJECT_STANDING_EXPIRED
        }
        if (scope !in grant.scopes) return REJECT_FEATURE_CLOSED
        val window = grant.allowedTimeWindow
        if (window != null && !window.contains(now)) {
            return REJECT_OUTSIDE_TIME_WINDOW
        }
        return null
    }

    /** 申请方明示：对方已在共享设置关闭该功能。 */
    const val REJECT_FEATURE_CLOSED = "feature_closed"

    /** 申请方明示：对方已关闭全部共享（长期授权已撤销）。 */
    const val REJECT_STANDING_REVOKED = "standing_revoked"

    /** 申请方明示：对方长期授权已过期，需对方在设置重新打开。 */
    const val REJECT_STANDING_EXPIRED = "standing_expired"

    /** 申请方明示：不在对方设置的允许时间段内。 */
    const val REJECT_OUTSIDE_TIME_WINDOW = "outside_time_window"

    /** 申请方明示：对方授权记录异常，需对方在设置重新开通。 */
    const val REJECT_STANDING_INVALID = "standing_invalid"
}
