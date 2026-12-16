package app.paralino.android.interop.account

import app.paralino.android.utils.L10n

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
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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
 * - 邮箱注册 POST /account/register 的 emailCode 必填（服务器已
 *   配置发信）：须 6 位数字，错 / 过期 400 invalid_email_code；
 *   手机号注册不要求、不发送。响应 emailVerified（Boolean，
 *   可缺失）解析进 [AccountSession.emailVerified] 并加密落盘
 * - POST /account/reset-password-by-email-code {email, emailCode, newPassword}
 *   邮箱账号自助重置（旧路径保留；登录页找回统一走下面的
 *   /account/recover 多因素评分，手机号账号同样可找回）
 * - POST /account/recover {phone?|email?, oldPassword?, boundEmail?,
 *   emailCode?, newPassword, deviceId?, deviceToken?}（第六十七阶段）
 *   多因素确定性评分找回：完整账号 5 + 旧密码 35 + 绑定邮箱
 *   验证码 40 + 常用设备 40（已登记）/20（曾用）+ 常用网络 20，
 *   满 60 且至少两项通过才重置；成功 200 {recovered:true, score,
 *   confidence:"high"|"medium", factors:[String]}，不回令牌，
 *   用新密码重新登录。失败 400 recovery_not_enough 通用文案
 *   （不区分账号存在与否、不回分数明细，防盗号枚举）；429 锁定
 *   带 retryAfterSeconds；新密码格式不对 400 invalid_password。
 *   deviceId 本机 DeviceIdentityStore，deviceToken 经
 *   GroupClient.deviceToken() 现取（内存缓存、不落盘），
 *   由宿主传入，取不到就不带、照常提交靠其它因素。
 * - POST /account/login {phone? | email?, password, deviceId?} → 同上
 * - GET /account/me（Bearer 账号令牌）→ 账号资料（脱敏标识、注册/
 *   最近登录/本机会话开始时间、已登记设备数、singleSession），
 *   设置页个人账户展示与单设备顶掉校验共用
 * - POST /account/change-password {currentPassword, newPassword}
 *   （Bearer 账号令牌）→ 校验当前密码后改密并回新令牌，本机
 *   会话延续、旧令牌全部失效
 * - POST /account/logout（Bearer 账号令牌）→ 服务器结束本机
 *   会话，令牌不可再用
 * - POST /account/delete {password, confirmText:"注销账号"}
 *   （Bearer 账号令牌）→ 不可恢复注销：服务器校验密码（与登录
 *   共用锁定计数）+ 确认词后删除账号及关联数据（已登记设备、
 *   群组席位、好友、绑定、长期授权撤销、邀请码与减免、已付费
 *   权益），订单/交易流水只保留匿名审计（金额/交易号/时间，
 *   不含账号与设备关联）；成功后上层清本机会话、记住密码与
 *   本地权益令牌并回登录页。同一手机号/邮箱可重新注册为全新
 *   账号，旧数据不恢复
 * - 单设备登录（任务 C）：同一账号后登录顶掉前面登录，旧令牌
 *   下次账号请求回 401 session_replaced，上层须提示「已在其他
 *   设备登录」并清本机会话回登录页；顶掉只失效账号会话，
 *   设备登记/群组/好友/绑定关系不受影响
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
 *   只用于脱敏展示与绑定手机号预填候选，不明文落盘。Keystore 保存
 *   失败时删失效别名重试一次，仍失败降级应用私有目录 AES-256-GCM
 *   （随机密钥存独立私有 prefs、密文 fb1: 前缀），绝不因保存失败
 *   卡死已注册用户；结果经 [AccountSessionSaveResult] 带降级标记
 *   与诊断码（异常类名）回上层明示。
 * - 错误文案不区分「账号不存在 / 密码错误」（防枚举账号），
 *   统一「手机号/邮箱或密码不正确」；重复注册、限速锁定单独映射。
 */

/** 登录标识类型：手机号（默认页签）或邮箱。 */
enum class AccountIdentifierType(val label: String) {
    PHONE(L10n.t("手机号")),
    EMAIL(L10n.t("邮箱")),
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
    /**
     * 邮箱是否已验证：true = 已验证，false = 邮箱注册未带验证码
     * 建号、尚未验证，null = 服务器未给 / 手机号账号。
     */
    val emailVerified: Boolean? = null,
    val savedAtMs: Long,
) {
    /** 脱敏展示：手机号 138****1234，邮箱 a***@example.com，都无则「已登录账号」。 */
    val maskedIdentifier: String
        get() = AccountClient.maskPhone(phone ?: phoneTail?.let { "*******$it" })
            ?: AccountClient.maskEmail(email)
            ?: L10n.t("已登录账号")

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

    /**
     * [retryAfterSeconds] 非空 = 被限速/锁定，UI 须倒计时
     * 禁用提交到点再试；旧实现只给文案、按钮立刻可再点，
     * 用户连点把锁定越续越久。
     */
    data class Failed(
        val message: String,
        val retryAfterSeconds: Int? = null,
    ) : AccountAuthResult
}

/** 邮箱验证码用途（wire 值与服务器契约一致）。 */
enum class EmailCodePurpose(val wireValue: String) {
    REGISTER("register"),
    RESET("reset"),
}

/**
 * 发送邮箱验证码结果。验证码本身服务器不回传、客户端不落盘不记日志；
 * [Failed.retryAfterSeconds] 供 UI 倒计时。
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

/**
 * 多因素评分找回结果（/account/recover，第六十七阶段）。
 * Success 不带令牌：密码已重置，上层切回登录模式预填账号，
 * 让用户用新密码登录；[score]/[confidence]/[factors] 只供
 * 成功提示展示把握与通过项（中文名经
 * [AccountClient.recoveryFactorLabel] 映射）。
 * Failed 文案通用，不区分账号存在与否、不说哪一项不对；
 * [Failed.retryAfterSeconds] 非空 = 429 锁定，UI 倒计时禁用。
 */
sealed interface RecoverAccountResult {
    data class Success(
        val score: Int,
        val confidence: String,
        val factors: List<String>,
    ) : RecoverAccountResult

    data class Failed(
        val message: String,
        val retryAfterSeconds: Int? = null,
    ) : RecoverAccountResult
}

/** 设备登记到账号（/account/bind-device）结果。 */
sealed interface AccountBindDeviceResult {
    data class Success(val deviceId: String?, val status: String?) : AccountBindDeviceResult
    data class Failed(val message: String) : AccountBindDeviceResult
}

/**
 * 服务器账号资料（GET /account/me，设置页个人账户展示用）。
 * 标识只有脱敏形式；时间为 epoch 毫秒，服务器未给为 null。
 */
data class AccountProfile(
    val accountId: String?,
    val kind: AccountIdentifierType?,
    val phoneTail: String?,
    val emailMasked: String?,
    val emailVerified: Boolean?,
    val createdAtMs: Long?,
    val lastLoginAtMs: Long?,
    val passwordChangedAtMs: Long?,
    /** 本机（唯一）会话开始时间；单设备登录下即最近一次登录。 */
    val sessionStartedAtMs: Long?,
    /** 已证明归属本账号的设备数（历史残留不计，任务 46-D）。 */
    val deviceCount: Int?,
    /** 当前实际登录设备数，单设备登录下为 0 或 1。 */
    val currentDeviceCount: Int? = null,
    /** 已失效或未证明归属的历史设备数，可清理，不计登录。 */
    val staleDeviceCount: Int? = null,
    /** 未证明归属的历史残留数，不计入 deviceCount。 */
    val unprovenDeviceCount: Int? = null,
    val singleSession: Boolean,
)

/** 拉取账号资料结果；[SessionReplaced] 单独成类供上层回登录页。 */
sealed interface AccountProfileResult {
    data class Success(val profile: AccountProfile) : AccountProfileResult

    /** 已在其他设备登录，本机令牌被顶掉：提示并回登录页。 */
    data class SessionReplaced(val message: String) : AccountProfileResult
    data class Failed(val message: String) : AccountProfileResult
}

/** 修改密码结果；成功回新会话，上层须落盘替换旧令牌。 */
sealed interface ChangePasswordResult {
    data class Success(val session: AccountSession) : ChangePasswordResult
    data class SessionReplaced(val message: String) : ChangePasswordResult
    data class Failed(val message: String) : ChangePasswordResult
}

/**
 * 注销账号结果。Success 后账号与关联数据已在服务器删除，上层
 * 须清本机会话/记住密码/本地权益并回登录页；Failed 时账号
 * 未注销（网络失败且结果不确定时文案会明示重新登录确认）。
 */
sealed interface DeleteAccountResult {
    data object Success : DeleteAccountResult
    data class SessionReplaced(val message: String) : DeleteAccountResult
    data class Failed(val message: String) : DeleteAccountResult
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
     * 注册。[identifier] 按 [type] 解释；邮箱注册 [emailCode] 必填：
     * 须 6 位数字（本地先验，错 / 过期服务器回 invalid_email_code）；
     * 手机号注册忽略
     * [emailCode] 且不发送该字段。[inviteCode] 可选填（ML 开头，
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
            when {
                !isValidEmailCode(code) -> return AccountAuthResult.Failed(
                    L10n.t("请填写邮箱收到的 6 位验证码，没有就点获取验证码"),
                )
                else -> code
            }
        } else {
            null
        }
        val normalizedInvite = inviteCode?.takeIf { it.isNotBlank() }
            ?.let { InviteClient.normalizeInviteCode(it) }
        if (normalizedInvite != null && !isWellFormedInviteCode(normalizedInvite)) {
            return AccountAuthResult.Failed(
                L10n.t("邀请码格式不对：邀请码以 ML 开头，请核对好友发你的码；没有邀请码可留空"),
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
            return AccountAuthResult.Failed(
                mapRegisterError(error, type),
                retryAfterSeconds = if (error.isRateLimited) {
                    error.retryAfterSeconds?.takeIf { it > 0 } ?: 60
                } else {
                    null
                },
            )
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
        if (password.isEmpty()) return AccountAuthResult.Failed(L10n.t("请输入密码"))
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
            return AccountAuthResult.Failed(
                mapLoginError(error, type),
                retryAfterSeconds = if (error.isRateLimited) {
                    error.retryAfterSeconds?.takeIf { it > 0 } ?: 60
                } else {
                    null
                },
            )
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
     * 邮箱验证码重置密码（旧路径保留；登录页找回走 [recoverAccount]）。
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
                L10n.t("请输入邮箱收到的 6 位数字验证码；没收到可重新获取"),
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
        return ResetPasswordResult.Success(L10n.t("密码已重置，请用新密码登录"))
    }

    /**
     * 多因素评分找回账号（第六十七阶段，POST /account/recover）：
     * 完整账号 + 旧密码 / 绑定邮箱验证码 / 常用设备 / 常用网络
     * 打分，满 60 且至少两项通过才重置为 [newPassword]。
     * [oldPassword] 是以前用过的密码（可选，不做长度预检）；
     * [boundEmail] + [emailCode] 成对可选（填了邮箱必须填
     * 6 位验证码）；两者都可不填，只靠常用设备 + 常用网络试。
     * [deviceId] / [deviceToken] 由宿主自动带本机值（见类注释），
     * 取不到传 null 照常提交。密码与验证码只进 POST body，
     * 不落盘、不记日志；成功不回令牌，用新密码重新登录。
     * 失败文案通用，不区分账号存在与否、不提示哪一项不对。
     */
    suspend fun recoverAccount(
        type: AccountIdentifierType,
        identifier: String,
        oldPassword: String?,
        boundEmail: String?,
        emailCode: String?,
        newPassword: String,
        deviceId: String? = null,
        deviceToken: String? = null,
    ): RecoverAccountResult {
        validateRecoverInputs(
            type = type,
            identifier = identifier,
            boundEmail = boundEmail,
            emailCode = emailCode,
            newPassword = newPassword,
            confirmPassword = newPassword,
        )?.let { return RecoverAccountResult.Failed(it) }
        val normalizedBoundEmail = boundEmail
            ?.takeIf { it.isNotBlank() }?.let { normalizeEmail(it) }
        val normalizedCode = emailCode?.trim()?.takeIf { it.isNotEmpty() }
        val response = try {
            anonymousHttp.postJson(
                "/account/recover",
                buildJsonObject {
                    putIdentifier(type, identifier)
                    if (!oldPassword.isNullOrEmpty()) {
                        put("oldPassword", oldPassword)
                    }
                    if (normalizedBoundEmail != null) {
                        put("boundEmail", normalizedBoundEmail)
                    }
                    if (normalizedCode != null) {
                        put("emailCode", normalizedCode)
                    }
                    put("newPassword", newPassword)
                    if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
                    if (!deviceToken.isNullOrBlank()) {
                        put("deviceToken", deviceToken)
                    }
                },
            )
        } catch (error: BillingApiException) {
            return RecoverAccountResult.Failed(
                message = mapRecoverError(error),
                retryAfterSeconds = if (
                    error.isRateLimited || error.serverCode in LOCKED_CODES
                ) {
                    error.retryAfterSeconds?.takeIf { it > 0 } ?: 60
                } else {
                    null
                },
            )
        }
        return parseRecoverResponse(response)
    }

    private fun mapRecoverError(error: BillingApiException): String = when {
        // 通用失败：不区分账号存在与否、不回分数明细、不说哪项不对。
        error.serverCode == "recovery_not_enough" -> RECOVERY_NOT_ENOUGH_MESSAGE
        error.serverCode == "invalid_password" ->
            L10n.tp(L10n.t("新密码须为 "), (MIN_PASSWORD_LENGTH), "-", (MAX_PASSWORD_LENGTH), L10n.t(" 个字符，请换一个再试"))
        error.isRateLimited || error.serverCode in LOCKED_CODES -> {
            val seconds = error.retryAfterSeconds?.takeIf { it > 0 }
            if (seconds != null) {
                L10n.tp(L10n.t("找回尝试太多次，已暂时锁定，请等 "), (seconds), L10n.t(" 秒后再试"))
            } else {
                L10n.t("找回尝试太多次，已暂时锁定，请稍后再试")
            }
        }
        error.serverCode == "network_error" ->
            L10n.t("网络连接失败，未能确认找回结果；请先回登录页用新密码") +
                L10n.t("试登录，不行再检查网络回来重试")
        error.httpCode in 500..599 || error.httpCode == 503 ->
            L10n.t("服务器繁忙，找回服务暂时异常，请等约 1 分钟后再试")
        error.httpCode == 400 -> RECOVERY_NOT_ENOUGH_MESSAGE
        else -> L10n.t("找回失败，请稍后重试；仍不行请联系作者 JL39023")
    }

    /**
     * 拉取账号资料（设置页个人账户 + 单设备顶掉校验共用）。
     * 被顶掉回 [AccountProfileResult.SessionReplaced]，上层提示
     * 「已在其他设备登录」并清本机会话回登录页；网络错误只回
     * Failed，不得误判被顶掉而踢用户下线。
     */
    suspend fun fetchProfile(session: AccountSession): AccountProfileResult {
        val http = BillingHttp(
            serverConfig.copy(authTokenProvider = { session.token }),
            okHttpClientRef,
        )
        val response = try {
            http.getJson("/account/me")
        } catch (error: BillingApiException) {
            return if (error.serverCode == SESSION_REPLACED_CODE) {
                AccountProfileResult.SessionReplaced(SESSION_REPLACED_MESSAGE)
            } else {
                AccountProfileResult.Failed(mapProfileError(error))
            }
        }
        return AccountProfileResult.Success(
            AccountProfile(
                accountId = response.stringOrNull("accountId"),
                kind = when (response.stringOrNull("kind")) {
                    "phone" -> AccountIdentifierType.PHONE
                    "email" -> AccountIdentifierType.EMAIL
                    else -> null
                },
                phoneTail = response.stringOrNull("phoneTail"),
                emailMasked = response.stringOrNull("emailMasked"),
                emailVerified = response.booleanOrNull("emailVerified"),
                createdAtMs = normalizeEpochMs(response.longOrNull("createdAt")),
                lastLoginAtMs = normalizeEpochMs(
                    response.longOrNull("lastLoginAt"),
                ),
                passwordChangedAtMs = normalizeEpochMs(
                    response.longOrNull("passwordChangedAt"),
                ),
                sessionStartedAtMs = normalizeEpochMs(
                    response.longOrNull("sessionStartedAt"),
                ),
                deviceCount = response.longOrNull("deviceCount")
                    ?.toInt()?.takeIf { it >= 0 },
                currentDeviceCount = response.longOrNull("currentDeviceCount")
                    ?.toInt()?.takeIf { it >= 0 },
                staleDeviceCount = response.longOrNull("staleDeviceCount")
                    ?.toInt()?.takeIf { it >= 0 },
                unprovenDeviceCount = response.longOrNull("unprovenDeviceCount")
                    ?.toInt()?.takeIf { it >= 0 },
                singleSession = response.booleanOrNull("singleSession") ?: true,
            ),
        )
    }

    /**
     * 修改密码（设置页个人账户-账号安全）：校验当前密码，
     * 成功回新会话（本机继续登录、旧令牌失效），上层落盘替换；
     * 当前密码不对、与旧密码相同、格式不对分别中文提示。
     * 密码只进 POST body，不落盘不记日志。
     */
    suspend fun changePassword(
        session: AccountSession,
        currentPassword: String,
        newPassword: String,
    ): ChangePasswordResult {
        if (currentPassword.isEmpty()) {
            return ChangePasswordResult.Failed(L10n.t("请输入当前密码"))
        }
        validateNewPassword(newPassword)?.let {
            return ChangePasswordResult.Failed(it)
        }
        if (newPassword == currentPassword) {
            return ChangePasswordResult.Failed(L10n.t("新密码不能和当前密码相同"))
        }
        val http = BillingHttp(
            serverConfig.copy(authTokenProvider = { session.token }),
            okHttpClientRef,
        )
        val response = try {
            http.postJson(
                "/account/change-password",
                buildJsonObject {
                    put("currentPassword", currentPassword)
                    put("newPassword", newPassword)
                },
            )
        } catch (error: BillingApiException) {
            return if (error.serverCode == SESSION_REPLACED_CODE) {
                ChangePasswordResult.SessionReplaced(SESSION_REPLACED_MESSAGE)
            } else {
                ChangePasswordResult.Failed(mapChangePasswordError(error))
            }
        }
        // 服务器回新令牌但不回完整标识：沿用本机会话标识落盘，
        // 脱敏展示与绑定预填不变。
        return when (
            val parsed = parseSession(
                response,
                session.identifierType,
                session.phone ?: session.email.orEmpty(),
            )
        ) {
            is AccountAuthResult.Success -> ChangePasswordResult.Success(
                parsed.session.copy(
                    phone = parsed.session.phone ?: session.phone,
                    email = parsed.session.email ?: session.email,
                    phoneTail = parsed.session.phoneTail ?: session.phoneTail,
                    emailVerified = parsed.session.emailVerified
                        ?: session.emailVerified,
                ),
            )
            is AccountAuthResult.Failed -> ChangePasswordResult.Failed(
                parsed.message,
            )
        }
    }

    /**
     * 退出登录时通知服务器结束本机会话（令牌不可再用）。
     * 尽力而为：网络失败/已被顶掉都回 false，上层照常清本机
     * 会话回登录页，不因服务器没回话卡住退出。
     */
    suspend fun logout(session: AccountSession): Boolean {
        val http = BillingHttp(
            serverConfig.copy(authTokenProvider = { session.token }),
            okHttpClientRef,
        )
        return try {
            http.postJson("/account/logout", buildJsonObject {})
            true
        } catch (error: BillingApiException) {
            false
        }
    }

    /**
     * 注销账号（设置页个人账户-危险区，不可恢复）：服务器校验
     * 当前密码 + 确认词「注销账号」后删除账号及关联数据
     * （群组/好友/绑定/授权/邀请/付费权益，订单只留匿名审计）。
     * 密码只进 POST body，不落盘不记日志。成功后令牌与账号
     * 一并失效，上层清本机并回登录页；失败账号未注销。
     */
    suspend fun deleteAccount(
        session: AccountSession,
        password: String,
    ): DeleteAccountResult {
        if (password.isEmpty()) {
            return DeleteAccountResult.Failed(L10n.t("请输入当前密码确认注销"))
        }
        val http = BillingHttp(
            serverConfig.copy(authTokenProvider = { session.token }),
            okHttpClientRef,
        )
        return try {
            http.postJson(
                "/account/delete",
                buildJsonObject {
                    put("password", password)
                    put("confirmText", DELETE_CONFIRM_TEXT)
                },
            )
            DeleteAccountResult.Success
        } catch (error: BillingApiException) {
            if (error.serverCode == SESSION_REPLACED_CODE) {
                DeleteAccountResult.SessionReplaced(SESSION_REPLACED_MESSAGE)
            } else {
                DeleteAccountResult.Failed(mapDeleteAccountError(error))
            }
        }
    }

    private fun mapDeleteAccountError(error: BillingApiException): String =
        when {
            error.serverCode == "delete_not_confirmed" ->
                L10n.t("确认词不正确，账号未注销")
            error.serverCode == "store_unavailable" || error.httpCode == 503 ->
                L10n.t("服务器存储暂时异常，账号未注销，请稍后再试")
            error.isRateLimited || error.serverCode in LOCKED_CODES ->
                L10n.t("尝试次数过多，账号未注销，请稍后再试")
            error.serverCode in BAD_CREDENTIAL_CODES ||
                error.httpCode == 401 || error.httpCode == 403 ->
                L10n.t("密码不正确，账号未注销，请检查后重试")
            error.serverCode == "network_error" ->
                L10n.t("网络连接失败，未能确认注销结果；请检查网络后") +
                    L10n.t("重新登录，确认账号是否还在")
            else -> L10n.t("注销失败，账号未注销，请稍后重试")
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
            return AccountBindDeviceResult.Failed(L10n.t("设备信息不完整，请稍后重试"))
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
            ?: return AccountAuthResult.Failed(L10n.t("服务器未返回登录令牌，请稍后重试"))
        if (token.isBlank()) {
            return AccountAuthResult.Failed(L10n.t("服务器未返回登录令牌，请稍后重试"))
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
                emailVerified = response.booleanOrNull("emailVerified"),
                savedAtMs = nowProvider(),
            ),
        )
    }

    private fun mapRegisterError(
        error: BillingApiException,
        type: AccountIdentifierType,
    ): String = when {
        error.serverCode == "invalid_email_code" ->
            L10n.t("验证码不对或已过期，请重新获取")
        error.serverCode == "email_code_not_configured" || error.httpCode == 503 ->
            L10n.t("验证码邮件暂时发不出去，请稍后再试，或改用手机号注册")
        error.serverCode == "invite_rate_limited" ->
            L10n.t("邀请码尝试太多次，请稍后再注册，或清空邀请码先注册")
        error.serverCode == "account_store_full" ->
            L10n.t("注册人数已满，暂时不能注册，请稍后再试")
        error.isRateLimited || error.serverCode in LOCKED_CODES ->
            error.rateLimitMessage(L10n.t("注册尝试"))
        error.httpCode in 500..599 ->
            L10n.t("服务器繁忙，注册服务暂时异常，请等约 1 分钟后再试")
        error.serverCode in ALREADY_EXISTS_CODES || error.httpCode == 409 ->
            L10n.tp(L10n.t("这个"), (type.label), L10n.t("已经注册过了，请直接登录；忘记密码可在登录页点「账号找回」重置"))
        error.serverCode in INVITE_INVALID_CODES ->
            L10n.t("邀请码无效或已被使用，请核对后重试；没有邀请码可清空后注册")
        error.serverCode in WEAK_PASSWORD_CODES ->
            L10n.tp(L10n.t("密码太简单，请换一个更长的密码（至少 "), (MIN_PASSWORD_LENGTH), L10n.t(" 位）"))
        error.serverCode == "invalid_phone" ->
            L10n.t("手机号格式不对，请填写 11 位手机号")
        error.serverCode == "invalid_email" ->
            L10n.t("邮箱格式不对，请检查后重试")
        error.serverCode in IDENTIFIER_CODES ->
            L10n.tp(L10n.t("请填写"), (type.label), L10n.t("后再注册"))
        // 注册失败绝不说「手机号/邮箱或密码不正确」（那是登录文案）：
        // 服务器若回凭据类错误码，注册侧统一按注册失败提示。
        error.serverCode in BAD_CREDENTIAL_CODES ->
            L10n.t("注册失败，请稍后重试")
        error.httpCode == 400 -> L10n.tp(L10n.t("填写内容格式不对，请检查"), (type.label), L10n.t("和密码后重试"))
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> L10n.t("注册失败，请稍后重试")
    }

    private data class EmailCodeError(
        val message: String,
        val retryAfterSeconds: Int? = null,
        val notConfigured: Boolean = false,
    )

    /**
     * 邮箱验证码相关错误中文映射（发送 / 重置共用）。
     * 等待秒数优先读 BillingApiException.retryAfterSeconds
     * （BillingHttp 已透传 body/Retry-After 头），旧实现只从
     * message 正则提取、提取不到一律按 60 秒，服务器给
     * 300 秒时 UI 60 秒就放行、再点再被限速。
     */
    private fun mapEmailCodeError(
        error: BillingApiException,
        purpose: EmailCodePurpose,
    ): EmailCodeError = when {
        error.serverCode == "email_code_not_configured" || error.httpCode == 503 ->
            EmailCodeError(
                message = if (purpose == EmailCodePurpose.REGISTER) {
                    L10n.t("验证码邮件暂时发不出去，请稍后再试，或改用手机号注册")
                } else {
                    L10n.t("验证码邮件暂时发不出去，请稍后再试，或联系作者 JL39023")
                },
                notConfigured = true,
            )
        error.serverCode == "invalid_email_code" ->
            EmailCodeError(L10n.t("验证码不对或已过期，请重新获取"))
        error.serverCode == "email_code_resend_too_soon" -> {
            val seconds = error.retryAfterSeconds?.takeIf { it > 0 }
                ?: retrySecondsFromMessage(error)
                ?: EMAIL_CODE_RESEND_SECONDS
            EmailCodeError(
                message = L10n.tp(L10n.t("发送太频繁，请 "), (seconds), L10n.t(" 秒后再获取验证码")),
                retryAfterSeconds = seconds,
            )
        }
        error.isRateLimited || error.serverCode in LOCKED_CODES -> {
            val seconds = error.retryAfterSeconds?.takeIf { it > 0 }
                ?: retrySecondsFromMessage(error)
            EmailCodeError(
                message = if (seconds != null) {
                    L10n.tp(L10n.t("尝试太多次，请 "), (seconds), L10n.t(" 秒后再试"))
                } else {
                    L10n.t("尝试太多次，请稍后再试")
                },
                retryAfterSeconds = seconds,
            )
        }
        error.serverCode == "email_send_failed" || error.httpCode == 502 ->
            EmailCodeError(
                L10n.t("验证码邮件发送失败，请稍后重试，或改用手机号注册"),
            )
        error.httpCode == 400 ->
            EmailCodeError(L10n.t("填写内容格式不对，请检查邮箱后重试"))
        error.serverCode == "network_error" ->
            EmailCodeError(L10n.t("网络连接失败，请检查网络后重试"))
        else -> EmailCodeError(L10n.t("操作失败，请稍后重试"))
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
            error.rateLimitMessage(L10n.t("登录尝试")) +
                L10n.t("（账号可能已暂时锁定）")
        error.httpCode in 500..599 ->
            L10n.t("服务器繁忙，登录服务暂时异常，请等约 1 分钟后再试")
        // 不区分账号不存在 / 密码错误，防枚举。
        error.serverCode in BAD_CREDENTIAL_CODES ||
            error.httpCode == 401 || error.httpCode == 403 || error.httpCode == 404 ->
            L10n.tp((type.label), L10n.t("或密码不正确，请检查后重试"))
        error.httpCode == 400 -> L10n.tp(L10n.t("填写内容格式不对，请检查"), (type.label), L10n.t("和密码后重试"))
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> L10n.t("登录失败，请稍后重试")
    }

    private fun mapProfileError(error: BillingApiException): String = when {
        error.isRateLimited -> error.rateLimitMessage()
        error.httpCode == 401 || error.httpCode == 403 ->
            L10n.t("登录状态已失效，请重新登录后重试")
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> L10n.t("账号信息加载失败，请稍后重试")
    }

    private fun mapChangePasswordError(error: BillingApiException): String =
        when {
            error.serverCode == "password_unchanged" ->
                L10n.t("新密码不能和当前密码相同")
            error.serverCode == "invalid_password" ->
                L10n.tp(L10n.t("新密码须为 "), (MIN_PASSWORD_LENGTH), "-", (MAX_PASSWORD_LENGTH), L10n.t(" 个字符"))
            error.isRateLimited || error.serverCode in LOCKED_CODES ->
                L10n.t("尝试次数过多，请稍后再试")
            error.serverCode in BAD_CREDENTIAL_CODES ||
                error.httpCode == 401 || error.httpCode == 403 ->
                L10n.t("当前密码不正确，请检查后重试")
            error.serverCode == "network_error" ->
                L10n.t("网络连接失败，请检查网络后重试")
            else -> L10n.t("修改密码失败，请稍后重试")
        }

    private fun mapBindDeviceError(error: BillingApiException): String = when {
        error.serverCode == SESSION_REPLACED_CODE -> SESSION_REPLACED_MESSAGE
        error.isRateLimited -> error.rateLimitMessage()
        error.httpCode == 401 || error.httpCode == 403 ->
            L10n.t("登录状态已失效，请重新登录后重试")
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> L10n.t("设备登记失败，登录不受影响，请稍后重试")
    }

    companion object {
        /** 注销确认词：界面让用户亲手输入，服务器同样校验。 */
        const val DELETE_CONFIRM_TEXT: String = "注销账号"

        /** 单设备顶掉错误码（服务器 401，任务 C）。 */
        const val SESSION_REPLACED_CODE: String = "session_replaced"

        /** 被顶掉统一提示文案，上层弹窗后回登录页。 */
        val SESSION_REPLACED_MESSAGE: String get() =
            L10n.t("该账号已在其他设备登录，本机登录已失效，请重新登录")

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

        /** 找回通用失败文案：不区分账号存在与否、不说哪一项不对。 */
        val RECOVERY_NOT_ENOUGH_MESSAGE: String get() =
            L10n.t("这次提供的信息还不够找回账号（为防盗号，不提示哪一项不对）。") +
                L10n.t("请补充以前用过的旧密码或绑定邮箱验证码，并尽量用以前") +
                L10n.t("登录过的这台手机、在常用网络再试；仍不行请联系作者 ") +
                L10n.t("JL39023。不要把密码发给任何人。")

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
            "self_invite_not_allowed", "self_invite", "invite_bind_too_late",
        )
        // relay 注册实际回 invalid_password（长度不合规），与弱密码同文案。
        private val WEAK_PASSWORD_CODES = setOf(
            "weak_password", "password_too_short", "password_too_weak",
            "invalid_password",
        )
        private val IDENTIFIER_CODES = setOf(
            "identifier_required", "identifier_ambiguous",
        )

        /** 标识本地预检；返回中文错误文案，null = 通过。服务器仍须复核。 */
        fun validateIdentifier(type: AccountIdentifierType, identifier: String): String? =
            when (type) {
                AccountIdentifierType.PHONE ->
                    if (BindClient.isValidPhone(BindClient.normalizePhone(identifier))) {
                        null
                    } else {
                        L10n.t("手机号格式不对，请填写 11 位手机号")
                    }
                AccountIdentifierType.EMAIL ->
                    if (isValidEmail(normalizeEmail(identifier))) {
                        null
                    } else {
                        L10n.t("邮箱格式不对，请检查后重试")
                    }
            }

        /** 新密码本地预检（仅注册）；返回中文错误文案，null = 通过。 */
        fun validateNewPassword(password: String): String? = when {
            password.length < MIN_PASSWORD_LENGTH ->
                L10n.tp(L10n.t("密码至少 "), (MIN_PASSWORD_LENGTH), L10n.t(" 位，请设置更长的密码"))
            password.length > MAX_PASSWORD_LENGTH ->
                L10n.tp(L10n.t("密码太长，请控制在 "), (MAX_PASSWORD_LENGTH), L10n.t(" 位以内"))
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

        /**
         * 找回输入本地预检（纯函数，UI 按钮可用性与提交共用）；
         * 返回中文错误文案，null = 通过。旧密码与邮箱码都可不填
         * （只靠常用设备 + 常用网络也可能满 60），但绑定邮箱与
         * 验证码必须成对：填了邮箱须填 6 位验证码，填了验证码
         * 须填绑定邮箱，防白白消耗一次找回尝试。
         */
        fun validateRecoverInputs(
            type: AccountIdentifierType,
            identifier: String,
            boundEmail: String?,
            emailCode: String?,
            newPassword: String,
            confirmPassword: String,
        ): String? {
            validateIdentifier(type, identifier)?.let { return it }
            val bound = boundEmail?.trim().orEmpty()
            val code = emailCode?.trim().orEmpty()
            if (bound.isNotEmpty() && !isValidEmail(normalizeEmail(bound))) {
                return L10n.t("绑定邮箱格式不对，请检查后重试；没有绑定邮箱可留空")
            }
            if (bound.isNotEmpty() && !isValidEmailCode(code)) {
                return L10n.t("请填写绑定邮箱收到的 6 位验证码；没收到可重新获取")
            }
            if (bound.isEmpty() && code.isNotEmpty()) {
                return L10n.t("请先填写绑定邮箱，再填写邮箱验证码")
            }
            validateNewPassword(newPassword)?.let {
                return it.replace("密码", L10n.t("新密码"))
            }
            if (confirmPassword != newPassword) {
                return L10n.t("两次输入的新密码不一致，请重新输入")
            }
            return null
        }

        /**
         * 解析 /account/recover 成功响应（纯函数，可单测）：
         * recovered 不为 true 按通用失败处理（不回分数明细）；
         * confidence 缺失时按 score 兜底（≥80 把握高，否则把握中）。
         */
        fun parseRecoverResponse(response: JsonObject): RecoverAccountResult {
            if (response.booleanOrNull("recovered") != true) {
                return RecoverAccountResult.Failed(RECOVERY_NOT_ENOUGH_MESSAGE)
            }
            val score = response.longOrNull("score")?.toInt() ?: 0
            val confidence = response.stringOrNull("confidence")
                ?.takeIf { it == "high" || it == "medium" }
                ?: if (score >= 80) "high" else "medium"
            val factors = (response["factors"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            return RecoverAccountResult.Success(
                score = score,
                confidence = confidence,
                factors = factors,
            )
        }

        /** 找回通过项中文名；未知标识归「其他验证」，不回显英文原值。 */
        fun recoveryFactorLabel(factor: String): String {
            val key = factor.lowercase()
            return when {
                "password" in key -> L10n.t("旧密码")
                "email" in key -> L10n.t("绑定邮箱验证码")
                "device" in key -> L10n.t("常用设备")
                "network" in key || "ip" in key -> L10n.t("常用网络")
                "account" in key || "identifier" in key ||
                    "phone" in key -> L10n.t("完整账号")
                else -> L10n.t("其他验证")
            }
        }

        /** 通过项中文名列表（去重保序），成功提示用。 */
        fun recoveryFactorLabels(factors: List<String>): List<String> =
            factors.map { recoveryFactorLabel(it) }.distinct()

        /** 把握中文名：只说把握高/中，不承诺概率数字。 */
        fun recoveryConfidenceLabel(confidence: String): String =
            if (confidence == "high") L10n.t("把握高") else L10n.t("把握中")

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
 * 会话保存结果（第二十阶段）：[saved] 为 true 即登录成立（含降级保存），
 * 上层不得再报保存失败；[degraded] 为 true 表示 Keystore 路径失败后
 * 用备用方式（应用私有目录 AES-256-GCM）保存成功，UI 须明示；
 * [diagnosticCode] 为失败异常类名 simpleName（可多个以 + 连接），
 * 供真机定位，不含令牌 / 账号等敏感值。
 */
data class AccountSessionSaveResult(
    val saved: Boolean,
    val degraded: Boolean,
    val diagnosticCode: String?,
)

/** 响应布尔字段容忍解析：缺失 / 非布尔一律 null，不抛错。 */
private fun JsonObject.booleanOrNull(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

/**
 * 会话加密存储：与 billing/EntitlementStore 同模式——
 * Android Keystore AES-256-GCM（复用 vault 的 [KeystoreVaultCrypto]，
 * 独立别名 [KEY_ALIAS]）加密后存 SharedPreferences。
 * 令牌、完整手机号 / 邮箱都不明文落盘；解密失败（篡改 / 密钥失效）
 * 按未登录处理，不抛异常给 UI。退出登录 [clear] 只清本机，
 * 服务器侧令牌失效靠过期 / 撤销（联调确认是否提供登出接口）。
 *
 * 保存健壮化（第二十阶段，真机证据：服务器注册成功但 Keystore
 * 保存抛异常被吞、用户被卡在「登录状态保存失败」）：[saveWithResult]
 * 先走 Keystore；失败且注入的 crypto 是 [KeystoreVaultCrypto] 时
 * 删失效别名重试一次（会话可重建，删别名无数据损失）；仍失败
 * （或注入的不是 Keystore 实现）降级应用私有目录 AES-256-GCM：
 * 随机 32 字节密钥存独立私有 prefs 文件（与令牌 prefs 分离），
 * 密文加 fb1: 前缀与旧 Keystore 格式区分，[load] 兼容两种格式。
 * 只有两种方式都失败才报失败。降级密钥与密文同在应用私有目录，
 * 防护弱于 Keystore（root / 备份提取可解），故仅作兜底且 UI 明示。
 */
class AccountSessionStore(
    context: Context,
    private val crypto: VaultCrypto = KeystoreVaultCrypto(KEY_ALIAS),
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    // 降级密钥独立私有 prefs，与令牌 prefs（interop_account）分离。
    private val fallbackPrefs =
        context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val secureRandom = SecureRandom()

    @Serializable
    private data class StoredSession(
        val token: String,
        val accountId: String? = null,
        val phone: String? = null,
        val email: String? = null,
        val phoneTail: String? = null,
        val expiresAtMs: Long? = null,
        val emailVerified: Boolean? = null,
        val savedAtMs: Long = 0,
        /**
         * 「记住账号」勾选状态（任务 D）：true（旧版本会话无此
         * 字段时默认 true，覆盖安装更新后保持自动登录不丢）=
         * 冷启动/覆盖安装后自动登录；false = 本次会话只在本次
         * 运行有效，下次冷启动 [loadForColdStart] 清除并回登录页。
         */
        val rememberMe: Boolean = true,
    )

    /**
     * 保存会话并返回结果，永不抛异常：Keystore 加密失败 → 删失效
     * 别名重试一次 → 仍失败降级备用加密保存。降级成功即登录成功，
     * 绝不因保存失败卡死已注册 / 已登录用户。
     */
    @Synchronized
    fun saveWithResult(
        session: AccountSession,
        rememberMe: Boolean = true,
    ): AccountSessionSaveResult {
        val plain = try {
            json.encodeToString(
                StoredSession(
                    token = session.token,
                    accountId = session.accountId,
                    phone = session.phone,
                    email = session.email,
                    phoneTail = session.phoneTail,
                    expiresAtMs = session.expiresAtMs,
                    emailVerified = session.emailVerified,
                    savedAtMs = session.savedAtMs,
                    rememberMe = rememberMe,
                ),
            ).toByteArray(Charsets.UTF_8)
        } catch (error: Exception) {
            return AccountSessionSaveResult(
                saved = false,
                degraded = false,
                diagnosticCode = error.javaClass.simpleName,
            )
        }
        var diagnostic: String? = null
        // 主路径：注入 crypto（默认 Keystore）加密存储，旧格式无前缀。
        try {
            commitSession(
                Base64.getEncoder().encodeToString(crypto.encrypt(plain)),
            )
            return AccountSessionSaveResult(
                saved = true,
                degraded = false,
                diagnosticCode = null,
            )
        } catch (error: Exception) {
            diagnostic = error.javaClass.simpleName
        }
        // Keystore 密钥失效自愈：删别名后重试一次（下次加密自动重建）。
        // 注入的不是 KeystoreVaultCrypto 时跳过，直接降级。
        val keystoreCrypto = crypto as? KeystoreVaultCrypto
        if (keystoreCrypto != null) {
            try {
                keystoreCrypto.deleteKey()
                commitSession(
                    Base64.getEncoder().encodeToString(keystoreCrypto.encrypt(plain)),
                )
                return AccountSessionSaveResult(
                    saved = true,
                    degraded = false,
                    diagnosticCode = diagnostic,
                )
            } catch (error: Exception) {
                diagnostic = "$diagnostic+${error.javaClass.simpleName}"
            }
        }
        // 降级：应用私有目录 AES-256-GCM，fb1: 前缀区分格式。
        return try {
            commitSession(FALLBACK_PREFIX + fallbackEncrypt(plain))
            AccountSessionSaveResult(
                saved = true,
                degraded = true,
                diagnosticCode = diagnostic,
            )
        } catch (error: Exception) {
            AccountSessionSaveResult(
                saved = false,
                degraded = true,
                diagnosticCode = "$diagnostic+${error.javaClass.simpleName}",
            )
        }
    }

    /**
     * 保存会话（兼容旧调用方）：内部走 [saveWithResult]（含降级），
     * 只有两种方式都失败才抛错；新调用方应改用 [saveWithResult]
     * 以便明示降级与诊断码。
     */
    @Synchronized
    fun save(session: AccountSession, rememberMe: Boolean = true) {
        val result = saveWithResult(session, rememberMe)
        check(result.saved) {
            L10n.tp(L10n.t("登录状态保存失败（诊断码 "), (result.diagnosticCode ?: L10n.t("未知")), "）")
        }
    }

    /**
     * 替换会话但保持原「记住账号」勾选状态（修改密码回新令牌
     * 时用）：未勾选的会话不能因改密变成冷启动自动登录。
     */
    @Synchronized
    fun savePreservingRememberMe(
        session: AccountSession,
    ): AccountSessionSaveResult {
        val rememberMe = loadStored()?.second ?: true
        return saveWithResult(session, rememberMe)
    }

    private fun commitSession(encoded: String) {
        val committed = prefs.edit().putString(KEY_SESSION, encoded).commit()
        check(committed) { L10n.t("本地存储写入失败") }
    }

    /** 降级加密：IV(12) || GCM 密文，Base64 后由调用方加 fb1: 前缀。 */
    private fun fallbackEncrypt(plain: ByteArray): String {
        val iv = ByteArray(FALLBACK_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(FALLBACK_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(getOrCreateFallbackKey(), "AES"),
            GCMParameterSpec(FALLBACK_TAG_BITS, iv),
        )
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain))
    }

    private fun fallbackDecrypt(encoded: String): ByteArray {
        val key = loadFallbackKey()
            ?: throw IllegalStateException(L10n.t("备用保存密钥不存在"))
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.size > FALLBACK_IV_BYTES) { L10n.t("备用密文过短") }
        val cipher = Cipher.getInstance(FALLBACK_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(
                FALLBACK_TAG_BITS,
                bytes.copyOfRange(0, FALLBACK_IV_BYTES),
            ),
        )
        return cipher.doFinal(bytes.copyOfRange(FALLBACK_IV_BYTES, bytes.size))
    }

    /** 降级密钥：随机 32 字节，Base64 存独立私有 prefs；损坏则重建。 */
    private fun getOrCreateFallbackKey(): ByteArray {
        loadFallbackKey()?.let { return it }
        val key = ByteArray(FALLBACK_KEY_BYTES).also { secureRandom.nextBytes(it) }
        val committed = fallbackPrefs.edit()
            .putString(KEY_FALLBACK_KEY, Base64.getEncoder().encodeToString(key))
            .commit()
        check(committed) { L10n.t("备用保存密钥写入失败") }
        return key
    }

    private fun loadFallbackKey(): ByteArray? {
        val encoded = fallbackPrefs.getString(KEY_FALLBACK_KEY, null) ?: return null
        val key = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
            ?: return null
        return key.takeIf { it.size == FALLBACK_KEY_BYTES }
    }

    /**
     * 加载会话；无会话 / 数据损坏 / 已过期（服务器给了 expiresAt）
     * 返回 null。兼容旧 Keystore 格式（无前缀）与降级格式（fb1:）。
     */
    @Synchronized
    fun load(): AccountSession? = loadStored()?.first

    /**
     * 冷启动加载（任务 D，门控首次判定用）：勾选「记住账号」的
     * 会话（及旧版本无 rememberMe 字段的会话）直接返回，覆盖
     * 安装更新后自动登录；未勾选的会话在此清除并返回 null，
     * 回登录页重新登录。运行中复查（过期判定等）用 [load]，
     * 不得用本方法，否则未勾选会话会被运行中误清。
     */
    @Synchronized
    fun loadForColdStart(): AccountSession? {
        val (session, rememberMe) = loadStored() ?: return null
        if (!rememberMe) {
            clear()
            return null
        }
        return session
    }

    /** 加载会话 + rememberMe 标记；无会话/损坏/过期返回 null。 */
    @Synchronized
    private fun loadStored(): Pair<AccountSession, Boolean>? {
        val encoded = prefs.getString(KEY_SESSION, null) ?: return null
        val plain = runCatching {
            if (encoded.startsWith(FALLBACK_PREFIX)) {
                fallbackDecrypt(encoded.removePrefix(FALLBACK_PREFIX))
            } else {
                crypto.decrypt(Base64.getDecoder().decode(encoded))
            }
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
            emailVerified = stored.emailVerified,
            savedAtMs = stored.savedAtMs,
        )
        if (session.isExpiredAt(nowProvider())) {
            clear()
            return null
        }
        return session to stored.rememberMe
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

    /**
     * 退出登录：清本机加密会话与降级密钥。不清权益令牌
     * （EntitlementStore 独立，换账号流程另行决定）；也不清
     * 「记住账号」的标识与「记住密码」的密码
     * （[RememberedAccountStore] / [RememberedPasswordStore]
     * 独立，退出后登录页仍自动填入账号+密码；要彻底清除在
     * 登录页取消勾选「记住账号」或「记住密码」）。
     */
    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_SESSION).commit()
        fallbackPrefs.edit().remove(KEY_FALLBACK_KEY).commit()
    }

    companion object {
        private const val PREFS_NAME = "interop_account"
        private const val KEY_SESSION = "account_session_enc"

        /** 降级密钥独立私有 prefs 文件（与令牌 prefs 分离）。 */
        private const val FALLBACK_PREFS_NAME = "interop_account_fallback"
        private const val KEY_FALLBACK_KEY = "fallback_key_b64"

        /** 降级密文格式前缀，与旧 Keystore 格式（无前缀）区分。 */
        private const val FALLBACK_PREFIX = "fb1:"
        private const val FALLBACK_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FALLBACK_KEY_BYTES = 32
        private const val FALLBACK_IV_BYTES = 12
        private const val FALLBACK_TAG_BITS = 128

        /** Keystore 别名，与 vault / billing 密钥分离，互不影响。 */
        const val KEY_ALIAS: String = "interop_account_key"
    }
}
