package app.paralino.android.interop.call

import app.paralino.android.interop.model.ConsentScope

/**
 * 好友语音/视频通话的纯策略（可单测，不依赖 Android）。
 *
 * 口径（与互通确认模式一致，不可违背）：
 * - 通话是双向的：拨打方发出请求，被叫方每次都必须亲手点
 *   「接听」才接通；长期授权（常设授权）永不自动接听，
 *   接听也不开通/补齐任何长期授权、不产生互惠授权；
 * - 通话范围（call.audio / call.video）故意不进长期授权
 *   十二项、不进功能宫格，只从好友入口拨打；
 * - 不申请保存：通话内容不保存到保存库（saveRequested=false，
 *   票据 saveAllowed=false），本功能不提供录制入口；
 * - 响铃超时按未接听处理，拒绝/忙线/挂断都明示对方。
 */
object CallPolicy {

    /** 响铃等待上限：被叫 60 秒未接听按未接听结束。 */
    const val RING_TIMEOUT_MS: Long = 60_000L

    /**
     * 接听后票据有效期：单次通话最长 4 小时，到期双方自动
     * 挂断并明示（票据过期治理与其它互通会话一致）。
     */
    const val CALL_TICKET_MS: Long = 4 * 60 * 60 * 1000L

    fun isCall(scope: ConsentScope): Boolean =
        scope == ConsentScope.CALL_AUDIO ||
            scope == ConsentScope.CALL_VIDEO

    fun isVideo(scope: ConsentScope): Boolean =
        scope == ConsentScope.CALL_VIDEO

    fun scopeFor(video: Boolean): ConsentScope =
        if (video) ConsentScope.CALL_VIDEO else ConsentScope.CALL_AUDIO

    /** 忙线拒绝回执码（经命令回执 detail 回传拨打方明示）。 */
    const val REJECT_CALL_BUSY: String = "call_busy"

    /**
     * 双方同时互拨（glare）裁决：deviceId 较小的一方保留
     * 自己的拨打、拒绝对方来电；较大的一方取消自己的拨打、
     * 改为接听对方来电。两边用同一规则比较，结果必然一致，
     * 不会出现双方都拒绝或双方都等对方接听。
     *
     * 返回 true 表示本机应拒绝这通来电（保留本机拨打）；
     * false 表示本机应取消拨打并呈现来电。
     */
    fun rejectIncomingOnGlare(
        myDeviceId: String,
        peerDeviceId: String,
    ): Boolean = myDeviceId < peerDeviceId

    /** 通话时长文案（mm:ss，满 1 小时 h:mm:ss）。 */
    fun formatCallDuration(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        val seconds = safe % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }
}

/** 是否好友通话范围（语音/视频）。 */
val ConsentScope.isCall: Boolean
    get() = CallPolicy.isCall(this)
