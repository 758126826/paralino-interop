package app.paralino.android.interop.account

import android.content.Context
import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.BillingServerConfig
import app.paralino.android.interop.billing.InviteClient
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.normalizeEpochMs
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.android.interop.vault.VaultCrypto
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * 自有账号客户端（第十五阶段 B 组）：手机号 / 邮箱 + 密码登录注册。
 *
 * 与原 Appwrite 登录的关系：上游 Appwrite 登录代码全部保留不删
 * （ui/login/LoggedOutScreen、LoginScreen、remote/appwrite/＊），
 * 本客户端是界面默认走的自有账号路径，切换点见 account/ACCOUNT.md。
 * 两套账号不互通、不自动迁移：Appwrite 账号不能登录本接口，反之亦然。
 *
 * 服务器契约（relay 组并行实现，路径已定；字段容忍别名，联调逐项确认）：
 * - POST /account/register {phone? | email?, password, inviteCode?, deviceId?}
 *   → {token, accountId, phone?, email?, phoneTail?, expiresAt?}
 *   （token 容忍 accessToken / authToken；accountId 容忍 id / userId；
 *   inviteCode 为好友邀请码 ML 开头，可选填，只用于付费减免，
 *   与设备绑定无关——绑定设备走 bind/BindClient 手机号查找 + 对方确认）
 * - POST /account/email-code {email, purpose:'register'|'reset'}
 *   → {sent:true, expiresInSeconds:600, resendAfterSeconds:60, emailMasked}
 *   未配置 503 email_code_not_configured；重发太快 / 限速 429
 *   email_code_resend_too_soon / rate_limited（带 retryAfterSeconds）；
 *   发送失败 502 email_send_failed
 * - 邮箱注册 POST /account/register 必须带 emailCode（6 位数字），
 *   错 / 缺 / 过期 400 invalid_email_code；手机号注册不要求、不发送
 * - POST /account/reset-password-by-email-code {email, emailCode, newPassword}
 *   邮箱账号自助重置；手机号账号仍联系作者处理
 * - POST /account/login {phone? | email?, password, deviceId?} → 同上
 * - POST /account/bind-device {deviceId, deviceName?}（Bearer 账号令牌）
 *   → {deviceId?, bound? / status?}，把本机登记到账号名下
 *   （设备注册；与「绑定对方设备」/bind/＊ 是两回事，勿混淆）
 *
 * 服务器地址与现有客户端一致：共用 [BillingServerConfig]（同一 relay host），
 * 共用 [BillingHttp]。注册 / 登录请求不带旧令牌（显式置空 authTokenProvider，
 * 防上一账号令牌串到新账号请求）；bind-device 用本次会话令牌。
 * 登录成功后，上层应把 [AccountSessionStore.authTokenProvider] 接到
 * BillingServerConfig.authTokenProvider，供邀请 / 绑定 / 付费等客户端
 * 以 Bearer 账号令牌鉴权（接线点见 ACCOUNT.md）。
 *
 * 安全：
 * - 密码与邮箱验证码只出现在对应 POST body，不进 URL、不写日志、
 *   不落盘、不进异常文案；本文件不打任何日志。服务器侧必须只存
 *   密码哈希（bcrypt / argon2 等），不得存明文（relay 组负责，联调确认）。
 * - 密码传输依赖 https：[BillingServerConfig] 默认拒绝 http。
 *   当前过渡期风险：ECS 若只有 http + IP、域名证书未就绪，
 *   正式包不得放开 allowInsecureHttpForDebug 上线，否则密码与令牌
 *   在路上可被窃听 / 篡改。详见 ACCOUNT.md 与 BILLING.md 过渡期风险节。
 * - 会话令牌经 Android Keystore AES-256-GCM 加密存储
 *   （[AccountSessionStore]，与 billing/EntitlementStore 同模式，
 *   独立别名 interop_account_key）；账号手机号 / 邮箱一并加密存储，
 *   只用于脱敏展示与绑定手机号预填候选，不明文落盘。
 * - 错误文案不区分「账号不存在 / 密码错误」（防枚举账号），
 *   统一「手机号/邮箱或密码不正确」；重复注册、限速锁定单独映射。
 */

/** 登录标识类型：手机号（默认页签）或邮箱。 */
enum class AccountIdentifierType(val label: String) {
    PHONE("手机号"),
    EMAIL("邮箱"),
}

/**
 * 已登录会话。[token] 是 Bearer 令牌，不得写日志 / 展示 / 进审计；
 * [phone] / [email] 完整值只许加密存储与绑定预填，UI 展示一律用
 * [maskedIdentifier] 脱敏。toString 已脱敏，防误打日志泄露。
 */
data class AccountSession(
    val token: String,
    val accountId: String?,
    val phone: String?,
    val email: String?,
    val phoneTail: String?,
    /** 令牌过期 epoch 毫秒；null = 服务器未给，靠 401 判定失效。 */
    val expiresAtMs: Long?,
    val savedAtMs: Long,
) {
    /** 脱敏展示：手机号 138****1234，邮箱 a***@example.com，都无则「已登录账号」。 */
    val maskedIdentifier: String
        get() = AccountClient.maskPhone(phone ?: phoneTail?.let { "*******$it" })
            ?: AccountClient.maskEmail(email)
            ?: "已登录账号"

    /** 标识类型（脱敏展示旁标注用）；都无时按手机号。 */
    val identifierType: AccountIdentifierType
        get() = if (phone.isNullOrBlank() && !email.isNullOrBlank()) {
            AccountIdentifierType.EMAIL
        } else {
            AccountIdentifierType.PHONE
        }

    fun isExpiredAt(nowMs: Long): Boolean =
        expiresAtMs != null && expiresAtMs in 1..nowMs

    override fun toString(): String =
        "AccountSession(masked=$maskedIdentifier, accountId=${accountId?.take(4)}…, " +
            "expiresAtMs=$expiresAtMs)"
}

/** 注册 / 登录结果。Success 的 session 已由调用方决定是否落盘（见 [AccountClient]）。 */
sealed interface AccountAuthResult {
    data class Success(val session: AccountSession) : AccountAuthResult
    data class Failed(val message: String) : AccountAuthResult
}

/** 邮箱验证码用途（wire 值与服务器契约一致）。 */
enum class EmailCodePurpose(val wireValue: String) {
    REGISTER("register"),
    RESET("reset"),
}

/**
 * 发送邮箱验证码结果。验证码本身服务器不回传、客户端不落盘不记日志；
 * [Failed.retryAfterSeconds] 供 UI 倒计时，[Failed.notConfigured] 供 UI
 * 禁用发送按钮并明示改用手机号注册。
 */
sealed interface EmailCodeSendResult {
    data class Sent(
        val expiresInSeconds: Int,
        val resendAfterSeconds: Int,
        val emailMasked: String?,
    ) : EmailCodeSendResult

    data class Failed(
        val message: String,
        val retryAfterSeconds: Int? = null,
        val notConfigured: Boolean = false,
    ) : EmailCodeSendResult
}

/** 邮箱验证码重置密码结果。成功后用新密码重新登录（服务器不回会话）。 */
sealed interface ResetPasswordResult {
    data class Success(val message: String) : ResetPasswordResult
    data class Failed(
        val message: String,
        val retryAfterSeconds: Int? = null,
        val notConfigured: Boolean = false,
    ) : ResetPasswordResult
}

/** 设备登记到账号（/account/bind-device）结果。 */
sealed interface AccountBindDeviceResult {
    data class Success(val deviceId: String?, val status: String?) : AccountBindDeviceResult
    data class Failed(val message: String) : AccountBindDeviceResult
}

/**
 * 账号客户端。无状态：会话落盘由 [AccountSessionStore] 负责，
 * 上层拿到 [AccountAuthResult.Success] 后 save，再调 [bindDevice]
 * 登记本机（失败不回滚登录，UI 提示稍后重试，见 ACCOUNT.md）。
 */
class AccountClient(
    private val serverConfig: BillingServerConfig,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    // 注册 / 登录不带任何旧令牌。
    private val anonymousHttp = BillingHttp(
        serverConfig.copy(authTokenProvider = { null }),
        okHttpClient,
    )
    private val okHttpClientRef = okHttpClient

    /**
     * 注册。[identifier] 按 [type] 解释；邮箱注册 [emailCode] 必填
     * （6 位数字，本地先验，错 / 缺 / 过期服务器回 invalid_email_code），
     * 手机号注册忽略 [emailCode] 且不发送该字段。[inviteCode] 可选填（ML 开头，
     * 只用于付费减免，与设备绑定无关），填了则本地先验格式，
     * 格式不对直接拦截不发请求（防把整段文字当码提交）。
     */
    suspend fun register(
        type: AccountIdentifierType,
        identifier: String,
        password: String,
        inviteCode: String? = null,
        emailCode: String? = null,
        deviceId: String? = null,
    ): AccountAuthResult {
        validateIdentifier(type, identifier)?.let { return AccountAuthResult.Failed(it) }
        validateNewPassword(password)?.let { return AccountAuthResult.Failed(it) }
        val normalizedEmailCode = if (type == AccountIdentifierType.EMAIL) {
            val code = emailCode?.trim().orEmpty()
            if (!isValidEmailCode(code)) {
                return AccountAuthResult.Failed(
                    "请输入邮箱收到的 6 位数字验证码；没收到可重新获取",
                )
            }
            code
        } else {
            null
        }
        val normalizedInvite = inviteCode?.takeIf { it.isNotBlank() }
            ?.let { InviteClient.normalizeInviteCode(it) }
        if (normalizedInvite != null && !isWellFormedInviteCode(normalizedInvite)) {
            return AccountAuthResult.Failed(
                "邀请码格式不对：邀请码以 ML 开头，请核对好友发你的码；没有邀请码可留空",
            )
        }
        val response = try {
            anonymousHttp.postJson(
                "/account/register",
                buildJsonObject {
                    putIdentifier(type, identifier)
                    put("password", password)
                    if (normalizedEmailCode != null) {
                        put("emailCode", normalizedEmailCode)
                    }
                    if (normalizedInvite != null) put("inviteCode", normalizedInvite)
                    if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
                },
            )
        } catch (error: BillingApiException) {
            return AccountAuthResult.Failed(mapRegisterError(error, type))
        }
        return parseSession(response, type, identifier)
    }

    /** 登录。密码只做非空检查（老账号密码规则可能不同，不本地拦截）。 */
    suspend fun login(
        type: AccountIdentifierType,
        identifier: String,
        password: String,
        deviceId: String? = null,
    ): AccountAuthResult {
        validateIdentifier(type, identifier)?.let { return AccountAuthResult.Failed(it) }
        if (password.isEmpty()) return AccountAuthResult.Failed("请输入密码")
        val response = try {
            anonymousHttp.postJson(
                "/account/login",
                buildJsonObject {
                    putIdentifier(type, identifier)
                    put("password", password)
                    if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
                },
            )
        } catch (error: BillingApiException) {
            return AccountAuthResult.Failed(mapLoginError(error, type))
        }
        return parseSession(response, type, identifier)
    }

    /**
     * 发送邮箱验证码（注册 / 找回密码）。不带旧令牌；
     * 成功回有效期与重发间隔（契约默认 600 / 60 秒，服务器值优先）。
     */
    suspend fun sendEmailCode(
        email: String,
        purpose: EmailCodePurpose,
    ): EmailCodeSendResult {
        validateIdentifier(AccountIdentifierType.EMAIL, email)?.let {
            return EmailCodeSendResult.Failed(it)
        }
        val response = try {
            anonymousHttp.postJson(
                "/account/email-code",
                buildJsonObject {
                    put("email", normalizeEmail(email))
                    put("purpose", purpose.wireValue)
                },
            )
        } catch (error: BillingApiException) {
            val mapped = mapEmailCodeError(error, purpose)
            return EmailCodeSendResult.Failed(
                message = mapped.message,
                retryAfterSeconds = mapped.retryAfterSeconds,
                notConfigured = mapped.notConfigured,
            )
        }
        return EmailCodeSendResult.Sent(
            expiresInSeconds = response.longOrNull("expiresInSeconds")
                ?.toInt()?.takeIf { it > 0 } ?: EMAIL_CODE_EXPIRES_SECONDS,
            resendAfterSeconds = response.longOrNull("resendAfterSeconds")
                ?.toInt()?.takeIf { it > 0 } ?: EMAIL_CODE_RESEND_SECONDS,
            emailMasked = response.stringOrNull("emailMasked"),
        )
    }

    /**
     * 邮箱验证码重置密码（邮箱账号自助找回；手机号账号仍联系作者）。
     * 新密码本地先验；验证码 6 位数字先验；两者都不落盘不记日志。
     */
    suspend fun resetPasswordByEmailCode(
        email: String,
        emailCode: String,
        newPassword: String,
    ): ResetPasswordResult {
        validateIdentifier(AccountIdentifierType.EMAIL, email)?.let {
            return ResetPasswordResult.Failed(it)
        }
        val code = emailCode.trim()
        if (!isValidEmailCode(code)) {
            return ResetPasswordResult.Failed(
                "请输入邮箱收到的 6 位数字验证码；没收到可重新获取",
            )
        }
        validateNewPassword(newPassword)?.let {
            return ResetPasswordResult.Failed(it)
        }
        try {
            anonymousHttp.postJson(
                "/account/reset-password-by-email-code",
                buildJsonObject {
                    put("email", normalizeEmail(email))
                    put("emailCode", code)
                    put("newPassword", newPassword)
                },
            )
        } catch (error: BillingApiException) {
            val mapped = mapEmailCodeError(error, EmailCodePurpose.RESET)
            return ResetPasswordResult.Failed(
                message = mapped.message,
                retryAfterSeconds = mapped.retryAfterSeconds,
                notConfigured = mapped.notConfigured,
            )
        }
        return ResetPasswordResult.Success("密码已重置，请用新密码登录")
    }

    /**
     * 把本机登记到账号名下（设备注册）。用会话令牌鉴权，
     * 不用 serverConfig 里的 provider（登录刚完成时 provider 可能还没接上）。
     * 与「绑定对方设备」（/bind/＊，手机号查找 + 对方确认）无关。
     */
    suspend fun bindDevice(
        session: AccountSession,
        deviceId: String,
        deviceName: String? = null,
    ): AccountBindDeviceResult {
        if (deviceId.isBlank()) {
            return AccountBindDeviceResult.Failed("设备信息不完整，请稍后重试")
        }
        val http = BillingHttp(
            serverConfig.copy(authTokenProvider = { session.token }),
            okHttpClientRef,
        )
        val response = try {
            http.postJson(
                "/account/bind-device",
                buildJsonObject {
                    put("deviceId", deviceId)
                    if (!deviceName.isNullOrBlank()) put("deviceName", deviceName)
                },
            )
        } catch (error: BillingApiException) {
            return AccountBindDeviceResult.Failed(mapBindDeviceError(error))
        }
        return AccountBindDeviceResult.Success(
            deviceId = response.stringOrNull("deviceId") ?: deviceId,
            status = response.stringOrNull("status")
                ?: response.stringOrNull("bound"),
        )
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putIdentifier(
        type: AccountIdentifierType,
        identifier: String,
    ) {
        when (type) {
            AccountIdentifierType.PHONE ->
                put("phone", BindClient.normalizePhone(identifier))
            AccountIdentifierType.EMAIL ->
                put("email", normalizeEmail(identifier))
        }
    }

    private fun parseSession(
        response: JsonObject,
        type: AccountIdentifierType,
        identifier: String,
    ): AccountAuthResult {
        val token = response.stringOrNull("token")
            ?: response.stringOrNull("accessToken")
            ?: response.stringOrNull("authToken")
            ?: return AccountAuthResult.Failed("服务器未返回登录令牌，请稍后重试")
        if (token.isBlank()) {
            return AccountAuthResult.Failed("服务器未返回登录令牌，请稍后重试")
        }
        // 服务器回带的 phone / email 优先；没回带时用本次输入（用户自己填的，
        // 加密存储供脱敏展示与绑定预填）。phoneTail 只取尾号防服务器误回完整号串位。
        val phone = response.stringOrNull("phone")
            ?.let { BindClient.normalizePhone(it) }
            ?.takeIf { BindClient.isValidPhone(it) }
            ?: identifier.takeIf { type == AccountIdentifierType.PHONE }
                ?.let { BindClient.normalizePhone(it) }
        val email = response.stringOrNull("email")
            ?.let { normalizeEmail(it) }
            ?.takeIf { isValidEmail(it) }
            ?: identifier.takeIf { type == AccountIdentifierType.EMAIL }
                ?.let { normalizeEmail(it) }
        val phoneTail = listOf("phoneTail", "tail", "maskedPhone")
            .firstNotNullOfOrNull { response.stringOrNull(it) }
            ?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.isNotEmpty() }
            ?: phone?.takeLast(4)
        return AccountAuthResult.Success(
            AccountSession(
                token = token,
                accountId = response.stringOrNull("accountId")
                    ?: response.stringOrNull("id")
                    ?: response.stringOrNull("userId"),
                phone = phone,
                email = email,
                phoneTail = phoneTail,
                expiresAtMs = normalizeEpochMs(
                    response.longOrNull("expiresAt")
                        ?: response.longOrNull("tokenExpiresAt"),
                ),
                savedAtMs = nowProvider(),
            ),
        )
    }

    private fun mapRegisterError(
        error: BillingApiException,
        type: AccountIdentifierType,
    ): String = when {
        error.serverCode == "invalid_email_code" ->
            "验证码不对或已过期，请重新获取"
        error.serverCode == "email_code_not_configured" || error.httpCode == 503 ->
            "邮箱验证码还没配置好，请先用手机号注册"
        error.isRateLimited || error.serverCode in LOCKED_CODES ->
            "尝试太多次，账号已暂时锁定，请稍后再试"
        error.serverCode in ALREADY_EXISTS_CODES || error.httpCode == 409 ->
            "这个${type.label}已经注册过了，请直接登录；邮箱账号忘记密码可用邮箱验证码重置，手机号账号请联系作者"
        error.serverCode in INVITE_INVALID_CODES ->
            "邀请码无效或已被使用，请核对后重试；没有邀请码可清空后注册"
        error.serverCode in WEAK_PASSWORD_CODES ->
            "密码太简单，请换一个更长的密码（至少 $MIN_PASSWORD_LENGTH 位）"
        error.httpCode == 400 -> "填写内容格式不对，请检查${type.label}和密码后重试"
        error.serverCode == "network_error" -> "网络连接失败，请检查网络后重试"
        else -> "注册失败，请稍后重试"
    }

    private data class EmailCodeError(
        val message: String,
        val retryAfterSeconds: Int? = null,
        val notConfigured: Boolean = false,
    )

    /**
     * 邮箱验证码相关错误中文映射（发送 / 重置共用）。
     * 注意：BillingHttp 当前只透传 code / message，429 的
     * retryAfterSeconds 字段未透传到 BillingApiException；此处先从
     * 服务器 message 里提取秒数，提取不到按契约重发间隔 60 秒兜底，
     * 联调时若 BillingHttp 补透传字段应改读该字段（见 ACCOUNT.md）。
     */
    private fun mapEmailCodeError(
        error: BillingApiException,
        purpose: EmailCodePurpose,
    ): EmailCodeError = when {
        error.serverCode == "email_code_not_configured" || error.httpCode == 503 ->
            EmailCodeError(
                message = if (purpose == EmailCodePurpose.REGISTER) {
                    "邮箱验证码还没配置好，请先用手机号注册"
                } else {
                    "邮箱验证码还没配置好，暂时不能自助重置密码，请联系作者"
                },
                notConfigured = true,
            )
        error.serverCode == "invalid_email_code" ->
            EmailCodeError("验证码不对或已过期，请重新获取")
        error.serverCode == "email_code_resend_too_soon" -> {
            val seconds = retrySecondsFromMessage(error)
                ?: EMAIL_CODE_RESEND_SECONDS
            EmailCodeError(
                message = "发送太频繁，请 ${seconds} 秒后再获取验证码",
                retryAfterSeconds = seconds,
            )
        }
        error.isRateLimited || error.serverCode in LOCKED_CODES -> {
            val seconds = retrySecondsFromMessage(error)
            EmailCodeError(
                message = if (seconds != null) {
                    "尝试太多次，请 ${seconds} 秒后再试"
                } else {
                    "尝试太多次，请稍后再试"
                },
                retryAfterSeconds = seconds,
            )
        }
        error.serverCode == "email_send_failed" || error.httpCode == 502 ->
            EmailCodeError("验证码邮件发送失败，请稍后重试；也可以先用手机号注册")
        error.httpCode == 400 ->
            EmailCodeError("填写内容格式不对，请检查邮箱后重试")
        error.serverCode == "network_error" ->
            EmailCodeError("网络连接失败，请检查网络后重试")
        else -> EmailCodeError("操作失败，请稍后重试")
    }

    /** 从服务器 message 提取重试秒数（形如「60 秒」），无则 null。 */
    private fun retrySecondsFromMessage(error: BillingApiException): Int? =
        Regex("(\\d{1,5})\\s*秒")
            .find(error.userMessage)
            ?.groupValues?.getOrNull(1)
            ?.toIntOrNull()
            ?.takeIf { it > 0 }

    private fun mapLoginError(
        error: BillingApiException,
        type: AccountIdentifierType,
    ): String = when {
        error.isRateLimited || error.serverCode in LOCKED_CODES ->
            "尝试太多次，账号已暂时锁定，请稍后再试"
        // 不区分账号不存在 / 密码错误，防枚举。
        error.serverCode in BAD_CREDENTIAL_CODES ||
            error.httpCode == 401 || error.httpCode == 403 || error.httpCode == 404 ->
            "${type.label}或密码不正确，请检查后重试"
        error.httpCode == 400 -> "填写内容格式不对，请检查${type.label}和密码后重试"
        error.serverCode == "network_error" -> "网络连接失败，请检查网络后重试"
        else -> "登录失败，请稍后重试"
    }

    private fun mapBindDeviceError(error: BillingApiException): String = when {
        error.isRateLimited -> "操作太频繁，请稍后再试"
        error.httpCode == 401 || error.httpCode == 403 ->
            "登录状态已失效，请重新登录后重试"
        error.serverCode == "network_error" -> "网络连接失败，请检查网络后重试"
        else -> "设备登记失败，登录不受影响，请稍后重试"
    }

    companion object {
        /** 新密码最短长度（注册本地预检；服务器规则若更严以服务器文案为准）。 */
        const val MIN_PASSWORD_LENGTH: Int = 8

        /** 新密码最长长度（防误粘贴整段文字；服务器上限联调确认）。 */
        const val MAX_PASSWORD_LENGTH: Int = 128

        /** 邮箱验证码位数（契约固定 6 位数字）。 */
        const val EMAIL_CODE_LENGTH: Int = 6

        /** 验证码有效期秒数兜底（契约 600，服务器返回值优先）。 */
        const val EMAIL_CODE_EXPIRES_SECONDS: Int = 600

        /** 验证码重发间隔秒数兜底（契约 60，服务器返回值优先）。 */
        const val EMAIL_CODE_RESEND_SECONDS: Int = 60

        private val ALREADY_EXISTS_CODES = setOf(
            "account_exists", "already_exists", "phone_exists", "email_exists",
            "user_exists", "duplicate", "already_registered",
        )
        private val BAD_CREDENTIAL_CODES = setOf(
            "invalid_credentials", "wrong_password", "password_mismatch",
            "account_not_found", "user_not_found", "invalid_password",
        )
        private val LOCKED_CODES = setOf(
            "account_locked", "login_locked", "locked", "too_many_attempts",
        )
        private val INVITE_INVALID_CODES = setOf(
            "invite_code_not_found", "invalid_invite_code", "code_not_found",
            "invite_already_bound", "already_bound", "device_already_invited",
        )
        private val WEAK_PASSWORD_CODES = setOf(
            "weak_password", "password_too_short", "password_too_weak",
        )

        /** 标识本地预检；返回中文错误文案，null = 通过。服务器仍须复核。 */
        fun validateIdentifier(type: AccountIdentifierType, identifier: String): String? =
            when (type) {
                AccountIdentifierType.PHONE ->
                    if (BindClient.isValidPhone(BindClient.normalizePhone(identifier))) {
                        null
                    } else {
                        "手机号格式不对，请填写 11 位手机号"
                    }
                AccountIdentifierType.EMAIL ->
                    if (isValidEmail(normalizeEmail(identifier))) {
                        null
                    } else {
                        "邮箱格式不对，请检查后重试"
                    }
            }

        /** 新密码本地预检（仅注册）；返回中文错误文案，null = 通过。 */
        fun validateNewPassword(password: String): String? = when {
            password.length < MIN_PASSWORD_LENGTH ->
                "密码至少 $MIN_PASSWORD_LENGTH 位，请设置更长的密码"
            password.length > MAX_PASSWORD_LENGTH ->
                "密码太长，请控制在 $MAX_PASSWORD_LENGTH 位以内"
            else -> null
        }

        /** 邮箱验证码格式预检：恰好 6 位数字。 */
        fun isValidEmailCode(code: String): Boolean =
            code.length == EMAIL_CODE_LENGTH && code.all { it.isDigit() }

        /** 邮箱规范化：去首尾空白、转小写（域名与本地部分统一小写，联调确认口径）。 */
        fun normalizeEmail(raw: String): String = raw.trim().lowercase()

        /** 邮箱格式预检：一个 @、本地部分非空、域名带点且后缀 ≥2 位、无空白。 */
        fun isValidEmail(normalized: String): Boolean {
            if (normalized.isEmpty() || normalized.length > 254) return false
            if (normalized.any { it.isWhitespace() }) return false
            val parts = normalized.split("@")
            if (parts.size != 2) return false
            val (local, domain) = parts
            if (local.isEmpty() || domain.isEmpty()) return false
            val labels = domain.split(".")
            return labels.size >= 2 &&
                labels.all { it.isNotEmpty() } &&
                labels.last().length >= 2
        }

        /**
         * 邀请码格式预检：规范化后 ML 开头 + 字母数字（与 InviteClient
         * 通用预检叠加 ML 前缀要求，Young 定版邀请码 ML 开头）。
         */
        fun isWellFormedInviteCode(normalized: String): Boolean =
            normalized.startsWith("ML") &&
                InviteClient.isWellFormedInviteCode(normalized)

        /** 手机号脱敏：138****1234；位数不足返回 null（不回显残缺号码）。 */
        fun maskPhone(phone: String?): String? {
            val digits = phone?.filter { it.isDigit() } ?: return null
            if (digits.length < 7) return null
            return digits.take(3) + "****" + digits.takeLast(4)
        }

        /** 邮箱脱敏：a***@example.com；格式不对返回 null。 */
        fun maskEmail(email: String?): String? {
            val normalized = email?.let { normalizeEmail(it) } ?: return null
            if (!isValidEmail(normalized)) return null
            val local = normalized.substringBefore("@")
            val domain = normalized.substringAfter("@")
            return local.take(1) + "***@" + domain
        }
    }
}

/**
 * 会话加密存储：与 billing/EntitlementStore 同模式——
 * Android Keystore AES-256-GCM（复用 vault 的 [KeystoreVaultCrypto]，
 * 独立别名 [KEY_ALIAS]）加密后存 SharedPreferences。
 * 令牌、完整手机号 / 邮箱都不明文落盘；解密失败（篡改 / 密钥失效）
 * 按未登录处理，不抛异常给 UI。退出登录 [clear] 只清本机，
 * 服务器侧令牌失效靠过期 / 撤销（联调确认是否提供登出接口）。
 */
class AccountSessionStore(
    context: Context,
    private val crypto: VaultCrypto = KeystoreVaultCrypto(KEY_ALIAS),
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class StoredSession(
        val token: String,
        val accountId: String? = null,
        val phone: String? = null,
        val email: String? = null,
        val phoneTail: String? = null,
        val expiresAtMs: Long? = null,
        val savedAtMs: Long = 0,
    )

    /** 保存会话（登录 / 注册成功后调用）。写入失败抛错，上层提示重试，不假装已登录。 */
    @Synchronized
    fun save(session: AccountSession) {
        val stored = StoredSession(
            token = session.token,
            accountId = session.accountId,
            phone = session.phone,
            email = session.email,
            phoneTail = session.phoneTail,
            expiresAtMs = session.expiresAtMs,
            savedAtMs = session.savedAtMs,
        )
        val committed = prefs.edit()
            .putString(
                KEY_SESSION,
                Base64.getEncoder().encodeToString(
                    crypto.encrypt(json.encodeToString(stored).toByteArray(Charsets.UTF_8)),
                ),
            )
            .commit()
        check(committed) { "登录状态保存失败（本地存储写入失败）" }
    }

    /** 加载会话；无会话 / 数据损坏 / 已过期（服务器给了 expiresAt）返回 null。 */
    @Synchronized
    fun load(): AccountSession? {
        val encoded = prefs.getString(KEY_SESSION, null) ?: return null
        val plain = runCatching {
            crypto.decrypt(Base64.getDecoder().decode(encoded))
        }.getOrNull() ?: return null
        val stored = runCatching {
            json.decodeFromString<StoredSession>(plain.toString(Charsets.UTF_8))
        }.getOrNull() ?: return null
        if (stored.token.isBlank()) return null
        val session = AccountSession(
            token = stored.token,
            accountId = stored.accountId,
            phone = stored.phone,
            email = stored.email,
            phoneTail = stored.phoneTail,
            expiresAtMs = stored.expiresAtMs,
            savedAtMs = stored.savedAtMs,
        )
        if (session.isExpiredAt(nowProvider())) {
            clear()
            return null
        }
        return session
    }

    fun isLoggedIn(): Boolean = load() != null

    /**
     * 绑定手机号预填候选：账号手机号（完整值）自动作为
     * 「我的手机号」绑定输入候选；邮箱账号或无手机号返回 null。
     * 只作预填，用户仍须点绑定按钮确认，不自动绑定、不自动开通授权。
     */
    fun bindPhoneCandidate(): String? =
        load()?.phone?.takeIf { BindClient.isValidPhone(it) }

    /**
     * 供 BillingServerConfig.authTokenProvider 接线：每次取当前会话令牌，
     * 退出 / 过期后自动返回 null，各客户端随即按未登录处理。
     */
    fun authTokenProvider(): () -> String? = { load()?.token }

    /** 退出登录：清本机加密会话。不清权益令牌（EntitlementStore 独立，换账号流程另行决定）。 */
    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_SESSION).commit()
    }

    companion object {
        private const val PREFS_NAME = "interop_account"
        private const val KEY_SESSION = "account_session_enc"

        /** Keystore 别名，与 vault / billing 密钥分离，互不影响。 */
        const val KEY_ALIAS: String = "interop_account_key"
    }
}
