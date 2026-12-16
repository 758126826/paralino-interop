package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * 邀请减免客户端（My Love 付费 ¥50 的邀请减免）。
 *
 * 规则定版（Young 2026-12-14 更新）：邀请一人减 ¥2，减免不封顶，
 * 邀满 25 人减 ¥50、应付为 0 免费开通；一机一码（同一设备只能被
 * 邀请一次 / 只能绑定一个邀请码）；被邀请人完成配对后才计入已邀请
 * 人数与减免（只注册未配对不计，防刷）。超过 25 人减免不再增加
 * （应付已为 0，减免不是现金、不可提现 / 转让）。
 * 减免只影响付费金额，不改变互通确认 / 对方同意 / 屏蔽任何门禁。
 *
 * 服务器契约（服务器组实现，路径已定；字段名以下列为准，解析容忍别名，
 * 联调时逐项确认并回填本文档）：
 * - GET /invite/my-code → {inviteCode}（容忍 code / myCode）
 * - GET /invite/status → {invitedCount（绑定总数，含待配对/不计入）,
 *   qualifiedCount（已达标、每人减 ¥2）, pendingCount（已注册待配对）,
 *   disqualifiedCount, availableDiscountFen, payableFen,
 *   invitesToFreeActivate（还差几人免费，按当前应付推算）,
 *   invitees（脱敏明细：maskedLabel/status/boundAt/qualifiedAt/
 *   rewardFen，不含被邀请人设备/账号/IP）, baseFen?,
 *   boundInviteCode? / hasBoundInviter?}
 *   （容忍 discountFen / availableFen、payableAmountFen 等别名，见解析处）
 * - POST /invite/free-activate {deviceId, accountId?} → 应付为 0
 *   （邀满 25 人）时免费开通，成功 {entitlementToken}（容忍 token），
 *   令牌与订单 / 激活码 / 单号共用格式 / 验签 / 存储，来源记
 *   [EntitlementSource.INVITE_FREE]；应付大于 0 时服务器应拒绝，
 *   客户端不得凭本地计数假装开通。见 [freeActivate]。
 * - 注册接口带 inviteCode 字段（被邀请人在注册 / 配对时填写，可选填）；
 *   已注册用户在邀请页补填走 POST /invite/bind {inviteCode, deviceId?,
 *   accountId?} —— 此路径为客户端假设，服务器若只在注册接口收码，
 *   上层改走注册参数 + [savePendingInviteCode] 暂存，不要调 bind。
 *
 * 鉴权：与 ClaimClient / LicenseRedeemClient 一致，共用 [BillingHttp]，
 * Bearer 短期令牌经 [BillingServerConfig.authTokenProvider] 注入
 * Authorization 头，不进 URL、不写日志。deviceId / accountId 仅在
 * 令牌不足以定位账号时作查询参数 / body 补充，服务器以令牌身份为准，
 * 不得只信客户端传的 accountId 给他人加减免。
 *
 * 防刷（服务器为主，客户端配合）：一机一码、自己不能邀请自己、
 * 被邀请人完成配对才计入、减免与应付（可为 0）由服务器复核；
 * 单号提交的应付金额同样由服务器按自身邀请记录复核，
 * 客户端传的金额只是申报（见 ClaimClient.submit 的 amountFen）。
 * 邀请码本身不是密钥（要分享给好友），但绑定关系不可改，
 * 绑定前 UI 必须明示。
 */
class InviteClient(
    serverConfig: BillingServerConfig,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
    /** 传 Context 时待绑邀请码可暂存（注册前填码、注册成功后提交）；不传为内存态。 */
    context: Context? = null,
) {
    private val http = BillingHttp(serverConfig, okHttpClient)
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var memoryPendingCode: String? = null

    /** 我的邀请码（大字展示 / 复制 / 分享用）。失败返回通俗文案，不抛异常给 UI。 */
    suspend fun fetchMyCode(
        deviceId: String? = null,
        accountId: String? = null,
    ): InviteMyCodeResult {
        val response = try {
            http.getJson("/invite/my-code" + identityQuery(deviceId, accountId))
        } catch (error: BillingApiException) {
            return InviteMyCodeResult.Failed(mapError(error, L10n.t("邀请码加载失败，请稍后重试")))
        }
        val code = response.stringOrNull("inviteCode")
            ?: response.stringOrNull("code")
            ?: response.stringOrNull("myCode")
            ?: return InviteMyCodeResult.Failed(L10n.t("服务器未返回邀请码，请稍后重试或联系作者"))
        return InviteMyCodeResult.Success(code.trim())
    }

    /**
     * 邀请状态：已邀请人数、可用减免分、应付分。
     * 应付分以服务器返回为准；服务器未给应付分时按
     * 原价 - 减免（夹在 0 与原价之间）本地推算，仅供展示，
     * 付款 / 单号核对仍以服务器复核为准。
     */
    suspend fun fetchStatus(
        deviceId: String? = null,
        accountId: String? = null,
    ): InviteStatusResult {
        val response = try {
            http.getJson("/invite/status" + identityQuery(deviceId, accountId))
        } catch (error: BillingApiException) {
            return InviteStatusResult.Failed(mapError(error, L10n.t("邀请状态加载失败，请稍后重试")))
        }
        return InviteStatusResult.Success(parseStatus(response))
    }

    /**
     * 免费开通：应付为 0（邀满 25 人减 ¥50）时调
     * POST /invite/free-activate，服务器按自身邀请记录复核应付为 0
     * 后签发权益令牌；本方法走 [OrderClient.saveTokenFromServer]
     * 验签保存（来源 [EntitlementSource.INVITE_FREE]）才算开通。
     * 应付大于 0 时不要调本方法（付费墙只在应付为 0 时展示按钮，
     * 单号提交也不接受金额 0，见 ClaimClient.submit）。
     * 服务器未带令牌 / 验签失败返回 Failed，不假装已开通，可重试。
     */
    suspend fun freeActivate(
        deviceId: String,
        accountId: String?,
        orderClient: OrderClient,
        store: EntitlementStore,
    ): InviteFreeActivateResult {
        val response = try {
            http.postJson(
                "/invite/free-activate",
                buildJsonObject {
                    put("deviceId", deviceId)
                    if (!accountId.isNullOrBlank()) put("accountId", accountId)
                },
            )
        } catch (error: BillingApiException) {
            return InviteFreeActivateResult.Failed(mapFreeActivateError(error))
        }
        val token = response.stringOrNull("entitlementToken")
            ?: response.stringOrNull("token")
            ?: return InviteFreeActivateResult.Failed(
                L10n.t("服务器未返回权益，请稍后重试或联系作者核对邀请人数"),
            )
        return when (
            val restored = orderClient.saveTokenFromServer(
                token = token,
                source = EntitlementSource.INVITE_FREE,
                deviceId = deviceId,
                accountId = accountId?.takeIf { it.isNotBlank() },
                store = store,
            )
        ) {
            is RestoreResult.Restored ->
                InviteFreeActivateResult.Success(restored.entitlement)
            is RestoreResult.Failed ->
                InviteFreeActivateResult.Failed(restored.message)
            RestoreResult.NotPurchased, RestoreResult.Revoked ->
                InviteFreeActivateResult.Failed(L10n.t("免费开通状态异常，请联系作者核对"))
        }
    }

    /**
     * 绑定好友的邀请码（已注册用户补填；注册时填写走注册接口 inviteCode 字段）。
     * 绑定后不可改、不能绑自己的码、一机一码，均由服务器判定，
     * 客户端只做格式预检并把拒绝原因翻成通俗文案。
     * 成功后清待绑暂存。
     */
    suspend fun bindInviteCode(
        rawCode: String,
        deviceId: String? = null,
        accountId: String? = null,
    ): InviteBindResult {
        val code = normalizeInviteCode(rawCode)
        if (!isWellFormedInviteCode(code)) {
            return InviteBindResult.Failed(L10n.t("邀请码格式不对，请检查后重新输入（可带空格和连字符）"))
        }
        val response = try {
            http.postJson(
                "/invite/bind",
                buildJsonObject {
                    put("inviteCode", code)
                    if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
                    if (!accountId.isNullOrBlank()) put("accountId", accountId)
                },
            )
        } catch (error: BillingApiException) {
            return InviteBindResult.Failed(mapBindError(error))
        }
        clearPendingInviteCode()
        val bound = response.stringOrNull("boundInviteCode")
            ?: response.stringOrNull("inviteCode")
            ?: code
        return InviteBindResult.Success(bound.trim())
    }

    /**
     * 暂存待绑邀请码：注册 / 配对页填写后、账号还没建好时先存本机，
     * 注册请求带 inviteCode 字段提交，成功后 [clearPendingInviteCode]。
     * 邀请码不是密钥，可明文存 prefs；不写日志。
     */
    fun savePendingInviteCode(rawCode: String) {
        val code = normalizeInviteCode(rawCode)
        memoryPendingCode = code.takeIf { it.isNotEmpty() }
        prefs?.edit()?.putString(KEY_PENDING_CODE, memoryPendingCode)?.apply()
    }

    /** 待绑邀请码（规范化后），无则 null。注册接线点取此值填 inviteCode。 */
    fun pendingInviteCode(): String? =
        prefs?.getString(KEY_PENDING_CODE, null)?.takeIf { it.isNotBlank() }
            ?: memoryPendingCode

    fun clearPendingInviteCode() {
        memoryPendingCode = null
        prefs?.edit()?.remove(KEY_PENDING_CODE)?.apply()
    }

    private fun identityQuery(deviceId: String?, accountId: String?): String {
        val parts = listOfNotNull(
            deviceId?.takeIf { it.isNotBlank() }?.let { "deviceId=${encodeQuery(it)}" },
            accountId?.takeIf { it.isNotBlank() }?.let { "accountId=${encodeQuery(it)}" },
        )
        return if (parts.isEmpty()) "" else "?" + parts.joinToString("&")
    }

    private fun parseStatus(response: JsonObject): InviteStatus {
        val baseFen = (response.longOrNull("baseFen")
            ?: response.longOrNull("baseAmountFen")
            ?: Product.PAID_FEATURES_V1.amountFen).coerceAtLeast(0L)
        val discountFen = (
            response.longOrNull("availableDiscountFen")
                ?: response.longOrNull("discountFen")
                ?: response.longOrNull("availableFen")
                ?: 0L
            ).coerceIn(0L, MAX_DISCOUNT_FEN)
        val payableFen = (
            response.longOrNull("payableFen")
                ?: response.longOrNull("payableAmountFen")
                ?: (baseFen - discountFen)
            ).coerceIn(MIN_PAYABLE_FEN, baseFen)
        val qualifiedCount = (response.longOrNull("qualifiedCount") ?: 0L)
            .toInt().coerceAtLeast(0)
        val pendingCount = (response.longOrNull("pendingCount") ?: 0L)
            .toInt().coerceAtLeast(0)
        val disqualifiedCount = (response.longOrNull("disqualifiedCount") ?: 0L)
            .toInt().coerceAtLeast(0)
        return InviteStatus(
            invitedCount = (
                response.longOrNull("invitedCount")
                    ?: response.longOrNull("inviteCount")
                    ?: response.longOrNull("invited")
                    ?: (qualifiedCount + pendingCount + disqualifiedCount).toLong()
                ).toInt().coerceAtLeast(0),
            qualifiedCount = qualifiedCount,
            pendingCount = pendingCount,
            disqualifiedCount = disqualifiedCount,
            details = parseDetails(response),
            availableDiscountFen = discountFen,
            payableFen = payableFen,
            baseFen = baseFen,
            boundInviteCode = response.stringOrNull("boundInviteCode")
                ?: response.stringOrNull("inviterCode"),
            hasBoundInviter = response.booleanOrNull("hasBoundInviter")
                ?: response.booleanOrNull("bound")
                ?: (response.stringOrNull("boundInviteCode") != null),
            myCode = response.stringOrNull("inviteCode") ?: response.stringOrNull("myCode"),
        )
    }

    /** 脱敏邀请明细（服务器 invitees 数组）；字段缺失时给空列表，旧服务器兼容。 */
    private fun parseDetails(response: JsonObject): List<InviteDetail> {
        val array = response["invitees"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            InviteDetail(
                maskedLabel = item.stringOrNull("maskedLabel")?.takeIf { it.isNotBlank() }
                    ?: L10n.t("好友"),
                status = item.stringOrNull("status") ?: "bound",
                boundAtMs = item.longOrNull("boundAt")?.takeIf { it > 0 },
                qualifiedAtMs = item.longOrNull("qualifiedAt")?.takeIf { it > 0 },
                rewardFen = (item.longOrNull("rewardFen") ?: 0L).coerceAtLeast(0L),
            )
        }
    }

    private fun mapError(error: BillingApiException, fallback: String): String = when {
        error.isRateLimited -> error.rateLimitMessage()
        error.httpCode == 401 || error.httpCode == 403 -> L10n.t("登录状态已失效，请重新登录后重试")
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> error.userMessage.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun mapFreeActivateError(error: BillingApiException): String = when {
        error.isRateLimited -> error.rateLimitMessage()
        error.serverCode in NOT_ENOUGH_INVITES_CODES ->
            L10n.t("邀请人数还没满 25 人，应付还不是 0，不能免费开通；请刷新邀请状态核对")
        error.serverCode in ALREADY_ACTIVATED_CODES || error.httpCode == 409 ->
            L10n.t("已经开通过了，请点「恢复权益」刷新状态")
        else -> mapError(error, L10n.t("免费开通失败，请稍后重试"))
    }

    private fun mapBindError(error: BillingApiException): String = when {
        error.isRateLimited -> L10n.t("尝试太多次，请稍后再试")
        error.serverCode in ALREADY_BOUND_CODES || error.httpCode == 409 ->
            L10n.t("你已经绑定过邀请码了，绑定后不能更改")
        error.serverCode in SELF_INVITE_CODES ->
            L10n.t("不能填写自己的邀请码，请填邀请你的好友的码")
        error.serverCode in NOT_FOUND_CODES || error.httpCode == 404 ->
            L10n.t("这个邀请码不存在，请核对好友发你的码再填")
        error.serverCode in DEVICE_USED_CODES ->
            L10n.t("这台手机已经用过邀请码了，一台手机只能绑定一次")
        error.httpCode == 400 -> L10n.t("邀请码格式不对，请检查后重新输入")
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> mapError(error, L10n.t("绑定失败，请稍后重试"))
    }

    companion object {
        private const val PREFS_NAME = "interop_billing"
        private const val KEY_PENDING_CODE = "invite_pending_code"

        /** 邀请成功一人减免分：¥2。 */
        const val DISCOUNT_PER_INVITE_FEN: Long = 200L

        /**
         * 可用减免上限分：¥50（= 原价）。减免不封顶，但抵扣到应付为 0
         * 为止，超过部分不是现金、不累计（邀满 25 人即减满 ¥50）。
         */
        const val MAX_DISCOUNT_FEN: Long = 5000L

        /** 最低应付分：0（邀满 25 人免费开通，走 [freeActivate]）。 */
        const val MIN_PAYABLE_FEN: Long = 0L

        /** 免费开通所需邀请人数：25 人 × ¥2 = ¥50。 */
        const val FREE_ACTIVATE_INVITE_COUNT: Int = 25

        private val ALREADY_BOUND_CODES = setOf(
            "already_bound", "invite_already_bound", "bound_exists",
        )
        private val SELF_INVITE_CODES = setOf(
            "self_invite", "cannot_invite_self", "own_code",
        )
        private val NOT_FOUND_CODES = setOf(
            "invite_code_not_found", "code_not_found", "not_found", "invalid_invite_code",
        )
        private val DEVICE_USED_CODES = setOf(
            "device_already_invited", "device_used", "one_device_one_code",
        )
        private val NOT_ENOUGH_INVITES_CODES = setOf(
            "not_enough_invites", "insufficient_discount", "payable_not_zero",
            "invite_not_enough", "not_eligible",
        )
        private val ALREADY_ACTIVATED_CODES = setOf(
            "already_activated", "already_owned", "already_entitled",
        )

        /**
         * 邀请码规范化：去全部空白（含全角）、去连字符、转大写。
         * 与服务器生成 / 查验口径须一致，联调确认；展示与复制用服务器
         * 返回的原样码，输入提交用规范化结果。
         */
        fun normalizeInviteCode(raw: String): String =
            raw.replace(Regex("[\\s\\u3000\\-]"), "").uppercase()

        /**
         * 本地格式预检：规范化后 4–32 位大写字母数字。
         * 服务器码长 / 字符集未定版前放宽，只拦明显填错（整段文字等）；
         * 服务器定版后同步收紧这里。
         */
        fun isWellFormedInviteCode(normalized: String): Boolean =
            normalized.length in 4..32 &&
                normalized.all { it in 'A'..'Z' || it in '0'..'9' }

        /** 应付分推算（展示用）：原价 - 减免，夹在 0 与原价之间。 */
        fun payableFenFor(baseFen: Long, discountFen: Long): Long {
            val base = baseFen.coerceAtLeast(0L)
            return (base - discountFen.coerceIn(0L, MAX_DISCOUNT_FEN))
                .coerceIn(MIN_PAYABLE_FEN, base)
        }
    }
}

private fun JsonObject.booleanOrNull(name: String): Boolean? {
    val primitive = this[name] as? kotlinx.serialization.json.JsonPrimitive ?: return null
    return primitive.content.toBooleanStrictOrNull()
}

/**
 * 邀请状态（GET /invite/status 视图）。
 *
 * @param invitedCount 已邀请成功人数（被邀请人完成配对后计入）。
 * @param availableDiscountFen 当前可用减免分（0 = 无减免）。
 * @param payableFen 应付分（服务器为准；缺失时本地推算，仅展示）。
 * @param boundInviteCode 本机已绑定的好友邀请码，未绑为 null；
 *   服务器只回 hasBoundInviter 时此项为 null、[hasBoundInviter] 为 true。
 */
data class InviteStatus(
    /** 绑定总数（含待配对与不计入），不是减免口径；展示进度用 [qualifiedCount]。 */
    val invitedCount: Int = 0,
    /** 已达标人数（完成配对、每人减 ¥2），充值页「已邀 N/25 人」用此值。 */
    val qualifiedCount: Int = 0,
    /** 已注册绑定、待完成配对人数（暂未减免）。 */
    val pendingCount: Int = 0,
    /** 不计入人数（如已付费后才绑定）。 */
    val disqualifiedCount: Int = 0,
    /** 脱敏邀请明细（新注册在前，服务器最多回 100 条）。 */
    val details: List<InviteDetail> = emptyList(),
    val availableDiscountFen: Long = 0L,
    val payableFen: Long = Product.PAID_FEATURES_V1.amountFen,
    val baseFen: Long = Product.PAID_FEATURES_V1.amountFen,
    val boundInviteCode: String? = null,
    val hasBoundInviter: Boolean = false,
    val myCode: String? = null,
) {
    val hasDiscount: Boolean get() = availableDiscountFen > 0

    /** 应付是否为 0（可免费开通，付费墙据此展示「免费开通」按钮）。 */
    val isFreeActivate: Boolean get() = payableFen <= 0L

    /**
     * 还差几位达标好友可把当前应付减到 0（应付已为 0 时为 0）。
     * 按应付推算而非达标总数：减免已花掉/退款恢复后与服务器应付一致，
     * 无减免时即 25 - 已达标人数。
     */
    val invitesToFreeActivate: Int
        get() = if (payableFen <= 0L) {
            0
        } else {
            ((payableFen + InviteClient.DISCOUNT_PER_INVITE_FEN - 1) /
                InviteClient.DISCOUNT_PER_INVITE_FEN).toInt()
        }

    /** 还差几人减满 ¥50（已减满为 0；与 [invitesToFreeActivate] 同口径）。 */
    val invitesToMaxDiscount: Int
        get() {
            val remainingFen = InviteClient.MAX_DISCOUNT_FEN - availableDiscountFen
            if (remainingFen <= 0) return 0
            return ((remainingFen + InviteClient.DISCOUNT_PER_INVITE_FEN - 1) /
                InviteClient.DISCOUNT_PER_INVITE_FEN).toInt()
        }
}

/**
 * 一条脱敏邀请明细：只含服务器生成的脱敏标签与状态/时间/减免分，
 * 不含被邀请人的设备、账号、手机号或 IP。
 * status 取值 bound（已注册待配对）/ qualified（已达标减 ¥2）/
 * disqualified_paid（不计入）。
 */
data class InviteDetail(
    val maskedLabel: String,
    val status: String,
    val boundAtMs: Long? = null,
    val qualifiedAtMs: Long? = null,
    val rewardFen: Long = 0L,
) {
    val isQualified: Boolean get() = status == "qualified"
    val isPending: Boolean get() = status == "bound"
}

/** 我的邀请码结果。 */
sealed interface InviteMyCodeResult {
    data class Success(val code: String) : InviteMyCodeResult
    data class Failed(val message: String) : InviteMyCodeResult
}

/** 邀请状态结果。 */
sealed interface InviteStatusResult {
    data class Success(val status: InviteStatus) : InviteStatusResult
    data class Failed(val message: String) : InviteStatusResult
}

/** 免费开通结果。Success 的 entitlement 为已验签保存的权益。 */
sealed interface InviteFreeActivateResult {
    data class Success(val entitlement: Entitlement) : InviteFreeActivateResult
    data class Failed(val message: String) : InviteFreeActivateResult
}

/** 绑定邀请码结果。Success 的 boundCode 为已绑定的码（展示用）。 */
sealed interface InviteBindResult {
    data class Success(val boundCode: String) : InviteBindResult
    data class Failed(val message: String) : InviteBindResult
}
