package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import android.content.Context
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * 交易单号提交客户端（第七阶段 B 组，主开通路径）。
 *
 * 背景定版（Young 选定）：个人收款码收款（无营业执照、无官方商户），
 * 个人码没有官方验单接口，服务器无法向微信 / 支付宝核实单号真伪。
 * 采用「先自动开通、事后核查」：用户扫码付 ¥50 → 账单复制交易单号 →
 * 付费墙提交 → 服务器格式 / 防重检查通过即 confirmed 签发令牌自动开通；
 * Young 事后对照账单核查，虚假单号查实封禁权益（服务器撤销权益，
 * 客户端在线校验后失效，见 EntitlementStore 撤销机制）。
 * 文案铁律：如实提示「提交交易单号后自动开通；请勿提交虚假单号，
 * 查实将封禁权益」，不得声称服务器向微信 / 支付宝核实真伪。
 * 激活码兑换（[LicenseRedeemClient]）保留为并行入口。
 *
 * 契约（服务器实现，字段以此为准）：
 * - POST /claim/submit
 *   请求 {channel:"wechat"|"alipay", tradeNo, amountFen:应付分
 *         （原价 5000 减邀请减免，范围 1..5000；应付为 0 时走
 *         InviteClient.freeActivate 免费开通，不走单号提交；
 *         服务器按自身邀请记录复核应付，不得只信客户端申报金额）,
 *         paidAt(epoch 毫秒), deviceId, accountId?}
 *   响应：检查通过即 {claimId, status:"confirmed", entitlementToken}
 *         （提交成功直接开通）；未通过 {claimId, status:"rejected",
 *         rejectReason}；pending 仅异常兜底（如服务器处理中），
 *         客户端显示处理中可刷新，不是正常路径。
 * - GET /claim/status?claimId=&deviceId=
 *   响应同上（pending 兜底刷新 / confirmed 补发令牌时用）；
 *   confirmed 必须带 entitlementToken（与订单 / 激活码共用令牌
 *   格式 / 验签 / 存储，来源记 [EntitlementSource.CLAIM]）。
 *
 * 防重 / 防冒领（服务器为主，客户端配合）：
 * - 同一 tradeNo 全局只能开通一次（服务器唯一约束）；重复提交同一单号
 *   应返回已有 claim（幂等）或明确拒绝，不得重复开通、不得泄露他人 claim。
 * - claim 绑 deviceId（+ accountId 若有）；查状态必须带同一 deviceId，
 *   服务器校验归属，防止拿别人 claimId 查 / 冒领令牌。
 * - 提交接口按 deviceId / IP 限速；单号是付款凭证，日志不得记录完整单号。
 *
 * 本地保存：claimId 等记录存 prefs（重启 / 杀进程不丢），打开付费墙时
 * 上层调 [refreshSavedClaim] 自动查状态；confirmed 后清本地记录
 * （权益已进 [EntitlementStore]，不再依赖 claim）。
 */
class ClaimClient(
    serverConfig: BillingServerConfig,
    private val orderClient: OrderClient,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
    /** 传 Context 时 claim 记录持久化；不传为内存态（测试 / 预览）。 */
    context: Context? = null,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val http = BillingHttp(serverConfig, okHttpClient)
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var memoryRecord: ClaimRecord? = null

    /**
     * 提交交易单号。[amountFen] 为应付分，范围 1..5000：上层只能填
     * 服务器 GET /invite/status 返回的 payableFen（无减免即原价
     * 5000），不接受用户手填金额；应付为 0（邀满 25 人）走
     * [InviteClient.freeActivate] 免费开通，本方法直接拒绝 0。
     * 服务器按自身邀请记录复核应付，客户端金额只是申报。
     * [paidAtMs] 为用户填写的付款时间。
     * 正常成功即 confirmed 带令牌，直接验签保存权益自动开通；
     * pending（异常兜底）/ rejected 保存本地记录供刷新 / 重提。
     */
    suspend fun submit(
        channel: PayProvider,
        rawTradeNo: String,
        paidAtMs: Long,
        deviceId: String,
        accountId: String?,
        store: EntitlementStore,
        amountFen: Long = Product.PAID_FEATURES_V1.amountFen,
    ): ClaimSubmitResult {
        val tradeNo = normalizeTradeNo(rawTradeNo)
        validateLocally(tradeNo, paidAtMs)?.let { return ClaimSubmitResult.Failed(it) }
        if (amountFen == 0L) {
            return ClaimSubmitResult.Failed(
                L10n.t("已邀满 25 人应付为 0，请点「免费开通」，不要提交交易单号"),
            )
        }
        if (amountFen !in 1L..Product.PAID_FEATURES_V1.amountFen) {
            return ClaimSubmitResult.Failed(
                L10n.t("应付金额异常，请刷新邀请减免后重试；已付款请联系作者核对，勿重复付款"),
            )
        }
        val response = try {
            http.postJson(
                "/claim/submit",
                buildJsonObject {
                    put("channel", channel.wireName)
                    put("tradeNo", tradeNo)
                    put("amountFen", amountFen)
                    put("paidAt", paidAtMs)
                    put("deviceId", deviceId)
                    if (!accountId.isNullOrBlank()) put("accountId", accountId)
                },
            )
        } catch (error: BillingApiException) {
            return ClaimSubmitResult.Failed(mapSubmitError(error, amountFen))
        }
        val record = parseRecord(
            response = response,
            fallbackChannel = channel,
            fallbackTradeNo = tradeNo,
            fallbackPaidAtMs = paidAtMs,
            fallbackAmountFen = amountFen,
        ) ?: return ClaimSubmitResult.Failed(L10n.t("服务器未返回受理编号，请稍后重试或联系作者"))
        saveRecord(record)
        return ClaimSubmitResult.Submitted(
            record = record,
            entitlement = maybeSaveToken(response, record, deviceId, accountId, store),
        )
    }

    /**
     * 查 claim 状态（pending 兜底刷新用）。confirmed 时取 entitlementToken 走既有验签保存
     * （[OrderClient.saveTokenFromServer]，来源 CLAIM），保存成功后清本地记录。
     * confirmed 但没带令牌 / 验签失败 → 返回 Failed 并保留本地记录可重试，
     * 不假装已开通。
     */
    suspend fun fetchStatus(
        claimId: String,
        deviceId: String,
        accountId: String?,
        store: EntitlementStore,
    ): ClaimStatusResult {
        val response = try {
            http.getJson(
                "/claim/status?claimId=${encodeQuery(claimId)}" +
                    "&deviceId=${encodeQuery(deviceId)}",
            )
        } catch (error: BillingApiException) {
            return ClaimStatusResult.Failed(
                when {
                    error.httpCode == 404 ->
                        L10n.t("未找到这条提交记录，请重新提交交易单号，或联系作者核对")
                    error.serverCode == "network_error" ->
                        L10n.t("网络连接失败，请检查网络后重试")
                    else -> error.userMessage
                },
            )
        }
        val saved = savedRecord()
        val record = parseRecord(
            response = response,
            fallbackChannel = saved?.channel ?: PayProvider.WECHAT,
            fallbackTradeNo = saved?.tradeNo ?: "",
            fallbackPaidAtMs = saved?.paidAtMs ?: 0L,
            fallbackClaimId = claimId,
        ) ?: return ClaimStatusResult.Failed(L10n.t("服务器返回状态异常，请稍后重试"))
        return when (record.status) {
            ClaimStatus.PENDING -> {
                saveRecord(record)
                ClaimStatusResult.Pending(record)
            }
            ClaimStatus.REJECTED -> {
                saveRecord(record)
                ClaimStatusResult.Rejected(record)
            }
            ClaimStatus.CONFIRMED -> {
                val entitlement = maybeSaveToken(response, record, deviceId, accountId, store)
                if (entitlement != null) {
                    clearRecord()
                    ClaimStatusResult.Confirmed(record, entitlement)
                } else {
                    saveRecord(record)
                    ClaimStatusResult.Failed(
                        L10n.t("已开通但权益下发未完成，请点「刷新状态」重试；") +
                            L10n.t("仍不行请联系作者，不会重复收费"),
                    )
                }
            }
            ClaimStatus.UNKNOWN -> ClaimStatusResult.Failed(L10n.t("服务器返回状态未知，请稍后重试"))
        }
    }

    /**
     * 打开付费墙时自动查状态：本地有未终结 claim（pending 兜底 /
     * rejected）才查，没有返回 null。网络失败返回 Failed，
     * UI 保留「处理中」展示 + 手动刷新，不误报拒绝。
     */
    suspend fun refreshSavedClaim(
        deviceId: String,
        accountId: String?,
        store: EntitlementStore,
    ): ClaimStatusResult? {
        val saved = savedRecord() ?: return null
        if (saved.status == ClaimStatus.CONFIRMED) return null
        return fetchStatus(saved.claimId, deviceId, accountId, store)
    }

    /** 本地保存的 claim 记录（防丢失展示用），无则 null。 */
    fun savedRecord(): ClaimRecord? {
        prefs ?: return memoryRecord
        val claimId = prefs.getString(KEY_CLAIM_ID, null)?.takeIf { it.isNotBlank() }
            ?: return null
        return ClaimRecord(
            claimId = claimId,
            channel = PayProvider.fromWireName(prefs.getString(KEY_CHANNEL, null))
                ?: PayProvider.WECHAT,
            tradeNo = prefs.getString(KEY_TRADE_NO, "").orEmpty(),
            amountFen = prefs.getLong(KEY_AMOUNT_FEN, Product.PAID_FEATURES_V1.amountFen),
            paidAtMs = prefs.getLong(KEY_PAID_AT, 0L),
            status = ClaimStatus.fromWireName(prefs.getString(KEY_STATUS, null)),
            rejectReason = prefs.getString(KEY_REJECT_REASON, null),
            submittedAtMs = prefs.getLong(KEY_SUBMITTED_AT, 0L),
        )
    }

    /** 清本地记录（已开通后调用；用户主动放弃重填时上层也可调）。 */
    fun clearRecord() {
        memoryRecord = null
        prefs?.edit()
            ?.remove(KEY_CLAIM_ID)
            ?.remove(KEY_CHANNEL)
            ?.remove(KEY_TRADE_NO)
            ?.remove(KEY_AMOUNT_FEN)
            ?.remove(KEY_PAID_AT)
            ?.remove(KEY_STATUS)
            ?.remove(KEY_REJECT_REASON)
            ?.remove(KEY_SUBMITTED_AT)
            ?.apply()
    }

    private fun saveRecord(record: ClaimRecord) {
        memoryRecord = record
        prefs?.edit()
            ?.putString(KEY_CLAIM_ID, record.claimId)
            ?.putString(KEY_CHANNEL, record.channel.wireName)
            ?.putString(KEY_TRADE_NO, record.tradeNo)
            ?.putLong(KEY_AMOUNT_FEN, record.amountFen)
            ?.putLong(KEY_PAID_AT, record.paidAtMs)
            ?.putString(KEY_STATUS, record.status.wireName)
            ?.putString(KEY_REJECT_REASON, record.rejectReason)
            ?.putLong(KEY_SUBMITTED_AT, record.submittedAtMs)
            ?.apply()
    }

    /**
     * confirmed 时保存权益令牌。令牌缺失 / 验签失败返回 null（调用方保留
     * claim 记录重试）；非 confirmed 直接返回 null。
     */
    private suspend fun maybeSaveToken(
        response: JsonObject,
        record: ClaimRecord,
        deviceId: String,
        accountId: String?,
        store: EntitlementStore,
    ): Entitlement? {
        if (record.status != ClaimStatus.CONFIRMED) return null
        val token = response.stringOrNull("entitlementToken")
            ?: response.stringOrNull("token")
            ?: return null
        val restored = orderClient.saveTokenFromServer(
            token = token,
            source = EntitlementSource.CLAIM,
            deviceId = deviceId,
            accountId = accountId?.takeIf { it.isNotBlank() },
            store = store,
        )
        return (restored as? RestoreResult.Restored)?.entitlement?.also { clearRecord() }
    }

    private fun parseRecord(
        response: JsonObject,
        fallbackChannel: PayProvider,
        fallbackTradeNo: String,
        fallbackPaidAtMs: Long,
        fallbackClaimId: String? = null,
        fallbackAmountFen: Long = Product.PAID_FEATURES_V1.amountFen,
    ): ClaimRecord? {
        val claimId = response.stringOrNull("claimId") ?: fallbackClaimId ?: return null
        return ClaimRecord(
            claimId = claimId,
            channel = PayProvider.fromWireName(response.stringOrNull("channel"))
                ?: fallbackChannel,
            tradeNo = response.stringOrNull("tradeNo") ?: fallbackTradeNo,
            amountFen = response.longOrNull("amountFen") ?: fallbackAmountFen,
            paidAtMs = normalizeEpochMs(response.longOrNull("paidAt")) ?: fallbackPaidAtMs,
            status = ClaimStatus.fromWireName(response.stringOrNull("status")),
            rejectReason = response.stringOrNull("rejectReason")
                ?: response.stringOrNull("reason"),
            submittedAtMs = normalizeEpochMs(response.longOrNull("submittedAt"))
                ?: savedRecord()?.submittedAtMs?.takeIf { it > 0 }
                ?: nowProvider(),
        )
    }

    private fun validateLocally(tradeNo: String, paidAtMs: Long): String? = when {
        tradeNo.isEmpty() -> L10n.t("请先粘贴交易单号")
        !isWellFormedTradeNo(tradeNo) ->
            L10n.t("交易单号格式不对：请在微信 / 支付宝账单详情里复制完整的交易单号再粘贴")
        paidAtMs <= 0 -> L10n.t("请填写付款时间")
        // 容忍手机时钟误差 10 分钟；明显未来时间多半填错，拦下免作者对不上账。
        paidAtMs > nowProvider() + 10 * 60 * 1000L ->
            L10n.t("付款时间不能晚于现在，请检查后重新填写")
        else -> null
    }

    private fun mapSubmitError(error: BillingApiException, amountFen: Long): String = when {
        error.isRateLimited -> error.rateLimitMessage(L10n.t("提交"))
        error.serverCode in DUPLICATE_CODES || error.httpCode == 409 ->
            L10n.t("这个交易单号已提交过，请勿重复提交；如长时间未开通请联系作者核对")
        error.serverCode in AMOUNT_CODES ->
            L10n.tp(L10n.t("付款金额与当前应付 "), (formatFen(amountFen)), L10n.t(" 不符，无法受理；")) +
                L10n.t("邀请人数变化会让应付同步减少，请刷新邀请减免核对最新应付，") +
                L10n.t("已按旧金额付款的联系作者处理，勿重复付款")
        error.serverCode == "use_free_activation" ->
            L10n.t("邀请减免已抵扣全额，应付为 ¥0，请点「免费开通」，不要提交交易单号")
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> error.userMessage
    }

    companion object {
        private const val PREFS_NAME = "interop_billing"
        private const val KEY_CLAIM_ID = "claim_id"
        private const val KEY_CHANNEL = "claim_channel"
        private const val KEY_TRADE_NO = "claim_trade_no"
        private const val KEY_AMOUNT_FEN = "claim_amount_fen"
        private const val KEY_PAID_AT = "claim_paid_at"
        private const val KEY_STATUS = "claim_status"
        private const val KEY_REJECT_REASON = "claim_reject_reason"
        private const val KEY_SUBMITTED_AT = "claim_submitted_at"

        private val DUPLICATE_CODES = setOf(
            "duplicate_trade_no", "trade_no_used", "claim_exists", "already_submitted",
        )
        private val AMOUNT_CODES = setOf("amount_mismatch", "invalid_amount")

        /**
         * 单号规范化：去全部空白（含全角空格）。不改大小写——
         * 微信 / 支付宝单号以数字为主，含字母时大小写可能是单号的一部分，
         * 原样发送由服务器与账单比对。
         */
        fun normalizeTradeNo(raw: String): String =
            raw.replace(Regex("[\\s\\u3000]"), "")

        /**
         * 本地格式预检：6–64 位字母数字 / 连字符 / 下划线。
         * 只拦明显粘错（如粘了整段文字、中文），不预判单号真伪——
         * 真伪事后由作者对照账单核查，虚假查实封禁权益。
         */
        fun isWellFormedTradeNo(normalized: String): Boolean =
            normalized.length in 6..64 &&
                normalized.all { (it.isLetterOrDigit() && it.code < 128) || it == '-' || it == '_' }

        /** 分转展示文案：整元「¥48」，带角分「¥46.50」（金额不符提示用）。 */
        fun formatFen(fen: Long): String =
            if (fen % 100L == 0L) {
                "¥${fen / 100}"
            } else {
                "¥${fen / 100}.${(fen % 100).toString().padStart(2, '0')}"
            }

        /** 展示打码：只露后 6 位（状态区 / 排查用），完整单号不进日志与截图。 */
        fun maskTradeNo(tradeNo: String): String =
            if (tradeNo.length <= 6) tradeNo else "…" + tradeNo.takeLast(6)
    }
}

/** claim 状态，wireName 与服务器契约 status 字段一致。 */
enum class ClaimStatus(val wireName: String, val label: String) {
    /** 异常兜底：服务器处理中（正常提交直接 CONFIRMED，不经此状态）。 */
    PENDING("pending", L10n.t("处理中")),

    /** 已自动开通，权益令牌已签发（事后核查虚假可撤销封禁）。 */
    CONFIRMED("confirmed", L10n.t("已开通")),

    /** 提交未通过（如单号重复 / 格式不对），带 rejectReason，可改后重提。 */
    REJECTED("rejected", L10n.t("已拒绝")),

    /** 服务器返回了客户端不认识的状态：不放行、不假装成功。 */
    UNKNOWN("unknown", L10n.t("状态未知"));

    companion object {
        fun fromWireName(wireName: String?): ClaimStatus = when (wireName?.lowercase()) {
            "pending", "submitted", "reviewing" -> PENDING
            "confirmed", "approved", "paid" -> CONFIRMED
            "rejected", "denied", "refused" -> REJECTED
            else -> UNKNOWN
        }
    }
}

/**
 * 一条交易单号提交记录（本地保存 + 服务器响应视图）。
 * [tradeNo] 完整值只存本机 prefs 供重提 / 核对，展示用
 * [ClaimClient.maskTradeNo] 打码；不写日志。
 */
data class ClaimRecord(
    val claimId: String,
    val channel: PayProvider,
    val tradeNo: String,
    val amountFen: Long = Product.PAID_FEATURES_V1.amountFen,
    val paidAtMs: Long,
    val status: ClaimStatus = ClaimStatus.PENDING,
    val rejectReason: String? = null,
    val submittedAtMs: Long = 0L,
)

/** 提交结果。Submitted 的 entitlement 非空为正常路径：提交即自动开通。 */
sealed interface ClaimSubmitResult {
    data class Submitted(
        val record: ClaimRecord,
        val entitlement: Entitlement? = null,
    ) : ClaimSubmitResult

    data class Failed(val message: String) : ClaimSubmitResult
}

/** 查状态结果。Confirmed 的权益已验签保存，可直接刷新门禁状态。 */
sealed interface ClaimStatusResult {
    data class Pending(val record: ClaimRecord) : ClaimStatusResult
    data class Confirmed(val record: ClaimRecord, val entitlement: Entitlement) : ClaimStatusResult
    data class Rejected(val record: ClaimRecord) : ClaimStatusResult
    data class Failed(val message: String) : ClaimStatusResult
}
