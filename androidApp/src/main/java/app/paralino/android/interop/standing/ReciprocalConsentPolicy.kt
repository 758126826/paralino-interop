package app.paralino.android.interop.standing

/**
 * 互惠强制同意判定（阶段46-C）。
 *
 * 规则：申请方发起互通申请即视为同意对方查看自己；对方同意
 * （弹窗点同意，或长期授权命中自动同意）后，申请方手机在本机
 * 自动签发一份给对方的同等常设授权（十二项全开 + 保存开、
 * 直至撤销、全天，与一次同意全授权同形态），对方之后可直接
 * 查看申请方、不再弹申请方同意窗。截屏与屏幕的安卓系统确认
 * 仍每次必弹，不因互惠免除。
 *
 * 防伪造：互惠授权只能由申请方本机生成——签发走既有
 * StandingGrantRepository，本机 StandingIdentityStore 的
 * Ed25519 私钥签名、落盘本机并同步 relay 验签登记。对方与
 * 服务器都拿不到申请方私钥，无法代签冒充；触发条件是申请方
 * 本机收到并验签通过对方的同意回传（GrantPayload），不是
 * 对方或服务器发来的任何指令。申请方发起前有互惠确认弹窗
 * 明示（互惠已建立后不再弹），法律告知同步明示。
 *
 * 撤销权优先于互惠：机主已在共享设置逐项关闭或全部撤销的，
 * 互惠不得把关掉的项自动重开（[Decision.SKIP_EXPLICIT_CLOSURES]），
 * 关闭后对方不能看该项；想恢复由机主在共享设置手动打开。
 * 这不是不可撤销的暗门：互惠授权与手动开通的长期授权是同一
 * 份记录，共享设置与长期授权管理都可逐项关或一键撤销，
 * 生成与跳过都写审计。
 */
object ReciprocalConsentPolicy {

    enum class Decision {
        /** 本机尚无给对方的授权记录：新建互惠全授权。 */
        CREATE,

        /**
         * 已有记录但不是全量形态（限时、限时间段、保存关、
         * 已过期或验签不过，且无逐项关闭）：补齐为全授权。
         */
        EXPAND,

        /** 已是全量且验签通过：互惠已建立，不重复改版。 */
        ALREADY_FULL,

        /**
         * 机主已逐项关闭或全部撤销：尊重关闭，不自动重开
         * 任何一项，对方只能看仍开着的项（撤销则全不能看）。
         */
        SKIP_EXPLICIT_CLOSURES,
    }

    /**
     * 按本机现存给对方的授权记录判定互惠动作。
     * [existingFullVerified] 为记录是否已是全量形态且本机
     * 验签通过（调用方用 StandingGrantRepository 核对后传入，
     * 本纯逻辑不做密码学）。
     */
    fun decide(
        existing: StandingGrant?,
        existingFullVerified: Boolean,
    ): Decision = when {
        existing == null -> Decision.CREATE
        SharingFeatureSwitches.hasExplicitClosures(existing) ->
            Decision.SKIP_EXPLICIT_CLOSURES
        existingFullVerified -> Decision.ALREADY_FULL
        else -> Decision.EXPAND
    }

    /**
     * 发起申请前是否须弹互惠确认：互惠将新建或补齐时必须先
     * 明示并经申请方点确认；互惠已建立、或机主已关闭（本次
     * 申请不会扩大对方权限）时不再弹，避免每次申请都打扰。
     */
    fun confirmNeededBeforeRequest(
        existing: StandingGrant?,
        existingFullVerified: Boolean,
    ): Boolean = when (decide(existing, existingFullVerified)) {
        Decision.CREATE, Decision.EXPAND -> true
        Decision.ALREADY_FULL, Decision.SKIP_EXPLICIT_CLOSURES -> false
    }
}
