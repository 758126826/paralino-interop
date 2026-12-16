package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import android.content.Context
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * 激活码兑换客户端（当前主方案，第六阶段 B 组）。
 *
 * 背景定版：用户无营业执照，微信 / 支付宝官方商户暂不开通，
 * 采用「个人收款码收款 + Young 手动发激活码 + App 内兑换」。
 * 官方支付骨架保留但默认关（[BillingConfig.officialPaymentEnabled] = false），
 * UI 隐藏官方支付入口，只显示激活码兑换 + 购买指引。
 *
 * 契约（A 组服务器实现）：
 * - POST /license/redeem {code, deviceId, accountId}
 *   → 成功 {entitlementToken, ...}，令牌与订单共用格式 / 验签 / 存储，
 *     来源记 [EntitlementSource.LICENSE]；
 * - 失败 {code, message?} + HTTP 状态码，错误码见 [RedeemFailureKind] 映射。
 *
 * 规范化约定（客户端与服务器必须一致，联调确认）：
 * 输入去空格、转大写、去掉连字符后发送与查验，即
 * 「abcd-1234 efgh」与「ABCD1234EFGH」是同一个码。
 * 服务器生成激活码时应使用不易混淆字符集（避开 0/O、1/I/L），
 * 存储只存哈希不存明文码（服务器侧要求，见 BILLING_ANDROID.md）。
 *
 * 安全：
 * - 激活码只放 POST body 走 https，不进 URL、不写日志、不落盘；
 *   兑换成功后 UI 立即清空输入框。
 * - 防爆破以服务器限速为主（按设备 / 账号 / IP 计数、锁定、告警），
 *   客户端退避只是减少无谓请求与给用户明确等待提示，不能替代服务器限速：
 *   攻击者绕过 App 直接调接口时，只有服务器限速有效。
 * - 兑换成功不等于对方同意：权益到账后仍走互通确认 / 常设授权 / 屏蔽门禁。
 */
class LicenseRedeemClient(
    serverConfig: BillingServerConfig,
    private val orderClient: OrderClient,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
    /** 传 Context 时退避状态持久化（重启 App 不清零）；不传为内存态。 */
    context: Context? = null,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val http = BillingHttp(serverConfig, okHttpClient)
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 兑换激活码并保存权益。
     *
     * 流程：本地格式检查 → 客户端退避检查 → POST /license/redeem →
     * 拉公钥 pinning → 令牌验签保存（[OrderClient.saveTokenFromServer]）。
     * 任一步失败都返回通俗文案，不抛异常给 UI（网络异常也映射为 Failed）。
     */
    suspend fun redeem(
        rawCode: String,
        deviceId: String,
        accountId: String,
        store: EntitlementStore,
    ): RedeemResult {
        val code = normalizeCode(rawCode)
        if (!isWellFormed(code)) {
            return RedeemResult.Failed(
                kind = RedeemFailureKind.INVALID_FORMAT,
                message = L10n.t("激活码格式不对，请检查后重新输入（可带连字符和空格）"),
            )
        }
        val waitMs = remainingBackoffMs()
        if (waitMs > 0) {
            return RedeemResult.Failed(
                kind = RedeemFailureKind.RATE_LIMITED,
                message = L10n.tp(L10n.t("尝试太多次，请等 "), (ceilSeconds(waitMs)), L10n.t(" 秒后再试")),
                retryAfterMs = waitMs,
            )
        }
        val response = try {
            http.postJson(
                "/license/redeem",
                buildJsonObject {
                    put("code", code)
                    put("deviceId", deviceId)
                    put("accountId", accountId)
                },
            )
        } catch (error: BillingApiException) {
            recordFailure()
            return mapError(error)
        }
        val token = extractToken(response)
            ?: run {
                recordFailure()
                return RedeemResult.Failed(
                    kind = RedeemFailureKind.SERVER_ERROR,
                    message = L10n.t("服务器未返回权益，请稍后重试或联系客服"),
                )
            }
        return when (
            val restored = orderClient.saveTokenFromServer(
                token = token,
                source = EntitlementSource.LICENSE,
                deviceId = deviceId,
                accountId = accountId,
                store = store,
            )
        ) {
            is RestoreResult.Restored -> {
                resetBackoff()
                RedeemResult.Success(restored.entitlement)
            }
            is RestoreResult.Failed -> {
                // 令牌验签 / 公钥问题不是用户输错码，不计入爆破退避。
                RedeemResult.Failed(
                    kind = RedeemFailureKind.SERVER_ERROR,
                    message = restored.message,
                )
            }
            RestoreResult.NotPurchased, RestoreResult.Revoked ->
                RedeemResult.Failed(
                    kind = RedeemFailureKind.SERVER_ERROR,
                    message = L10n.t("兑换状态异常，请联系客服"),
                )
        }
    }

    /** 距下次可尝试的剩余退避毫秒，0 表示可立即尝试。UI 倒计时用。 */
    fun remainingBackoffMs(): Long {
        val nextAllowedAt = prefs?.getLong(KEY_NEXT_ALLOWED_AT, 0L) ?: memoryNextAllowedAt
        return (nextAllowedAt - nowProvider()).coerceAtLeast(0)
    }

    /** 连续失败次数（展示 / 排查用）。 */
    fun consecutiveFailures(): Int =
        prefs?.getInt(KEY_FAIL_COUNT, 0) ?: memoryFailCount

    private var memoryFailCount: Int = 0
    private var memoryNextAllowedAt: Long = 0

    private fun recordFailure() {
        val count = consecutiveFailures() + 1
        val backoffMs = backoffFor(count)
        val nextAllowedAt = nowProvider() + backoffMs
        memoryFailCount = count
        memoryNextAllowedAt = nextAllowedAt
        prefs?.edit()
            ?.putInt(KEY_FAIL_COUNT, count)
            ?.putLong(KEY_NEXT_ALLOWED_AT, nextAllowedAt)
            ?.apply()
    }

    private fun resetBackoff() {
        memoryFailCount = 0
        memoryNextAllowedAt = 0
        prefs?.edit()
            ?.remove(KEY_FAIL_COUNT)
            ?.remove(KEY_NEXT_ALLOWED_AT)
            ?.apply()
    }

    /**
     * 客户端退避表：前 3 次不等待（容忍输错），之后 5s → 15s → 30s → 60s，
     * 上限 5 分钟。服务器限速锁定通常更严，客户端退避只作配合。
     */
    private fun backoffFor(failureCount: Int): Long = when {
        failureCount <= 3 -> 0
        failureCount == 4 -> 5_000
        failureCount == 5 -> 15_000
        failureCount == 6 -> 30_000
        failureCount == 7 -> 60_000
        else -> 300_000
    }

    private fun mapError(error: BillingApiException): RedeemResult.Failed {
        val kind = when {
            error.isRateLimited -> RedeemFailureKind.RATE_LIMITED
            error.serverCode in NOT_FOUND_CODES || error.httpCode == 404 ->
                RedeemFailureKind.NOT_FOUND
            error.serverCode in ALREADY_REDEEMED_CODES || error.httpCode == 409 ->
                RedeemFailureKind.ALREADY_REDEEMED
            error.serverCode in VOIDED_CODES || error.httpCode == 410 ->
                RedeemFailureKind.VOIDED
            error.serverCode in EXPIRED_CODES ->
                RedeemFailureKind.EXPIRED
            error.serverCode in INVALID_FORMAT_CODES || error.httpCode == 400 ->
                RedeemFailureKind.INVALID_FORMAT
            error.serverCode == "network_error" ->
                RedeemFailureKind.NETWORK
            else -> RedeemFailureKind.SERVER_ERROR
        }
        val message = when (kind) {
            RedeemFailureKind.NOT_FOUND ->
                L10n.t("激活码不存在，请检查是否输错；确认无误请联系发码人核对")
            RedeemFailureKind.ALREADY_REDEEMED ->
                L10n.t("这个激活码已被兑换。如是本人换手机，请用原账号恢复购买，或联系客服重发")
            RedeemFailureKind.VOIDED ->
                L10n.t("这个激活码已作废，请联系客服处理")
            RedeemFailureKind.EXPIRED ->
                L10n.t("这个激活码已过期，请联系客服重新发放")
            RedeemFailureKind.RATE_LIMITED ->
                L10n.t("尝试太多次，已暂时锁定，请稍后再试")
            RedeemFailureKind.INVALID_FORMAT ->
                L10n.t("激活码格式不对，请检查后重新输入")
            RedeemFailureKind.NETWORK ->
                L10n.t("网络连接失败，请检查网络后重试")
            RedeemFailureKind.SERVER_ERROR ->
                error.userMessage
        }
        return RedeemResult.Failed(kind = kind, message = message)
    }

    private fun extractToken(response: JsonObject): String? =
        response.stringOrNull("entitlementToken")
            ?: response.stringOrNull("token")
            ?: (response["entitlement"] as? JsonObject)?.stringOrNull("entitlementToken")
            ?: (response["entitlement"] as? JsonObject)?.stringOrNull("token")

    private fun ceilSeconds(ms: Long): Long = (ms + 999) / 1000

    companion object {
        private const val PREFS_NAME = "interop_billing"
        private const val KEY_FAIL_COUNT = "license_fail_count"
        private const val KEY_NEXT_ALLOWED_AT = "license_next_allowed_at"

        private val NOT_FOUND_CODES = setOf(
            "license_not_found", "code_not_found", "not_found", "invalid_code",
        )
        private val ALREADY_REDEEMED_CODES = setOf(
            "already_redeemed", "code_used", "license_used", "already_used",
        )
        private val VOIDED_CODES = setOf(
            "license_voided", "code_voided", "voided", "license_revoked", "disabled",
        )
        private val EXPIRED_CODES = setOf(
            "license_expired", "code_expired", "expired",
        )
        private val INVALID_FORMAT_CODES = setOf(
            "invalid_format", "bad_format", "malformed_code",
        )

        /**
         * 输入规范化：去全部空白（含全角空格）、转大写、去连字符。
         * UI 输入框可实时用它做展示格式化，但发送一律用规范化结果。
         */
        fun normalizeCode(rawCode: String): String =
            rawCode
                .replace(Regex("[\\s\\u3000\\-]"), "")
                .uppercase()

        /**
         * 本地格式预检：规范化后 8–64 位大写字母数字。
         * 只拦明显输错（如粘贴了整段文字），不预判码是否存在；
         * 服务器若改激活码长度 / 字符集，同步改这里。
         */
        fun isWellFormed(normalizedCode: String): Boolean =
            normalizedCode.length in 8..64 &&
                normalizedCode.all { it in 'A'..'Z' || it in '0'..'9' }

        /** 展示格式化：每 4 位一组连字符，如 ABCD-1234-EFGH。仅展示，不发送。 */
        fun formatForDisplay(rawCode: String): String =
            normalizeCode(rawCode).chunked(4).joinToString("-")
    }
}

/** 兑换失败分类，UI 按类给不同引导（重试 / 恢复购买 / 联系客服）。 */
enum class RedeemFailureKind {
    NOT_FOUND,
    ALREADY_REDEEMED,
    VOIDED,
    EXPIRED,
    RATE_LIMITED,
    INVALID_FORMAT,
    NETWORK,
    SERVER_ERROR,
}

/** 兑换结果。Success 的权益已验签保存，可直接刷新门禁状态。 */
sealed interface RedeemResult {
    data class Success(val entitlement: Entitlement) : RedeemResult

    data class Failed(
        val kind: RedeemFailureKind,
        val message: String,
        /** 限速 / 退避时建议等待毫秒，UI 做倒计时禁用按钮。 */
        val retryAfterMs: Long? = null,
    ) : RedeemResult
}
