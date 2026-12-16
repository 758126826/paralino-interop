package app.paralino.android.interop.session

import app.paralino.android.utils.L10n

/**
 * 申请方等待对方首次同意时的状态文案（阶段44-1，纯逻辑可单测）。
 *
 * 口径：把「已发出 / 已送达对方手机 / 提醒已弹出 / 提醒没能
 * 弹出 / 对方划掉未处理 / 已再次提醒 / 超时未处理」分开明示，
 * 对方未点击、可能不知情时明确提醒申请方去提醒对方，
 * 不再一律「等待对方同意」掩盖对方根本没看到。
 *
 * detail 码来自被请求方 WOKEN/TIMED_OUT 回执（见
 * CategoryNotifiers.InteropRequestPresentation.receiptDetail）；
 * 旧版本不带码时如实说「对方旧版本不回告提醒方式」。
 */
object ConsentPromptStatusText {

    /** 未处理提醒申请方的等待门槛：30 秒起明示可能没看到。 */
    const val UNSEEN_HINT_AFTER_MS = 30_000L

    /** 等满 2 分钟仍未处理：加强提醒（有效期共 5 分钟）。 */
    const val STRONG_HINT_AFTER_MS = 120_000L

    /**
     * DELIVERED / WOKEN 阶段文案。[ageMs] 为请求发出至今时长，
     * [screenScope] 为截屏/屏幕（同意后还要点安卓系统确认）。
     */
    fun waitingDetail(
        status: String,
        detail: String?,
        ageMs: Long,
        screenScope: Boolean,
    ): String {
        val waited = waitedText(ageMs)
        val base = when {
            status == "DELIVERED" ->
                L10n.tp(L10n.t("请求已送达对方手机，正在等对方手机弹出确认"), (waited))
            detail == "standing_auto" ->
                L10n.t("对方已长期授权，正在自动开始（免对方确认）…")
            detail?.startsWith("prompt_reminded") == true ->
                L10n.tp(L10n.t("已再次提醒对方，仍在等对方点「同意」"), (waited))
            detail == "prompt_in_app" ->
                L10n.t("对方正在使用 My Love，同意弹窗已直接弹到") +
                    L10n.tp(L10n.t("对方眼前，等待对方点「同意」"), (waited))
            detail == "prompt_fullscreen" ->
                L10n.t("提醒已在对方手机弹出（全屏/横幅），") +
                    L10n.tp(L10n.t("等待对方点「同意」"), (waited))
            detail == "prompt_heads_up" ->
                L10n.t("提醒已发到对方手机（顶部横幅），") +
                    L10n.tp(L10n.t("等待对方点「同意」"), (waited))
            detail == "prompt_suppressed_setting" ->
                L10n.t("对方关了互通请求通知：提醒弹不出来，") +
                    L10n.tp(L10n.t("只有对方打开应用才能看到同意弹窗"), (waited))
            detail == "prompt_no_permission" ->
                L10n.t("对方没给通知权限：提醒发不出去，") +
                    L10n.tp(L10n.t("只有对方打开应用才能看到同意弹窗"), (waited))
            detail == "prompt_channel_low" ->
                L10n.t("对方把互通请求通知调成了不横幅/不响：") +
                    L10n.tp(L10n.t("提醒可能没被注意到"), (waited))
            detail == "prompt_show_failed" ->
                L10n.t("对方手机提醒没能发出，") +
                    L10n.tp(L10n.t("只有对方打开应用才能看到同意弹窗"), (waited))
            detail == "prompt_dismissed" ->
                L10n.t("对方划掉了提醒但还没处理（不等于拒绝），") +
                    L10n.tp(L10n.t("仍在等对方打开应用点「同意」"), (waited))
            detail == "prompt_queued" ->
                L10n.t("对方手机还有上一条请求在等确认，") +
                    L10n.tp(L10n.t("本条已排队，轮到时会自动弹出"), (waited))
            else ->
                L10n.t("对方手机已收到请求，等待对方处理") +
                    L10n.tp(L10n.t("（对方旧版本不回告提醒方式）"), (waited))
        }
        val unseenHint = when {
            detail == "standing_auto" -> ""
            ageMs >= STRONG_HINT_AFTER_MS ->
                L10n.t("；已等较久对方仍未处理，可能没看到或不在手机旁，") +
                    L10n.t("请直接提醒对方打开 My Love 查看，") +
                    L10n.t("有效期内对方暂未同意，请等待；到期后请求过期，可重新发起")
            ageMs >= UNSEEN_HINT_AFTER_MS ->
                L10n.t("；对方可能没看到提醒（在用其他软件/没看手机），") +
                    L10n.t("请提醒对方看手机")
            else -> ""
        }
        val screenHint = if (screenScope) {
            L10n.t("；截屏/屏幕同意后还要对方点安卓系统确认")
        } else {
            ""
        }
        // 对方还没选择时只说暂未同意请等待；只有收到明确
        // REJECTED 回执才说拒绝，等待/超时都不冒充拒绝。
        val pendingPrefix = if (detail == "standing_auto") {
            ""
        } else {
            L10n.t("对方暂未同意，请等待；")
        }
        return pendingPrefix + base + unseenHint + screenHint
    }

    /** TIMED_OUT 终态文案：区分提醒没弹出 / 划掉未处理 / 弹出未处理。 */
    fun timedOutDetail(detail: String?): String = when {
        detail == null -> L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝），请重新发起")
        detail.contains("prompt_suppressed_setting") ->
            L10n.t("对方关了互通请求通知、一直没打开应用处理，") +
                L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝）；请提醒对方打开应用后重新发起")
        detail.contains("prompt_no_permission") ->
            L10n.t("对方没给通知权限、提醒发不出去且一直没处理，") +
                L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝）；请让对方打开应用并允许通知后重新发起")
        detail.contains("prompt_channel_low") ->
            L10n.t("对方通知被调成不横幅/不响、可能没注意到，") +
                L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝）；请提醒对方看手机后重新发起")
        detail.contains("prompt_show_failed") ->
            L10n.t("对方手机提醒没能发出且一直没处理，") +
                L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝）；请提醒对方打开应用后重新发起")
        detail.contains("prompt_dismissed") ->
            L10n.t("对方划掉提醒后暂未同意，请求已过期") +
                L10n.t("（不是对方明确拒绝）")
        detail.contains("queued") ->
            L10n.t("对方上一条请求还没处理完，本条排队到过期，") +
                L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝）；请稍后再发")
        else ->
            L10n.t("对方手机已收到提醒，但没在有效期内处理，") +
                L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝），请重新发起")
    }

    private fun waitedText(ageMs: Long): String {
        val seconds = (ageMs / 1_000L).coerceAtLeast(0L)
        return if (seconds < 10L) {
            ""
        } else if (seconds < 60L) {
            L10n.tp(L10n.t("（已等约 "), (seconds), L10n.t(" 秒）"))
        } else {
            L10n.tp(L10n.t("（已等约 "), (seconds / 60), L10n.t(" 分 "), (seconds % 60), L10n.t(" 秒）"))
        }
    }
}
