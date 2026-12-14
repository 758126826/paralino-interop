package app.paralino.android.interop.ui.account

import app.paralino.android.interop.account.AccountClient
import app.paralino.android.interop.account.AccountIdentifierType
import app.paralino.android.interop.account.AccountSession
import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.billing.InviteClient
import app.paralino.android.interop.ui.bind.sanitizePhoneInput

/**
 * 自有账号登录注册 UI 状态（第十五阶段 B 组）。
 *
 * 默认手机号页签（手机号 + 密码），可切换邮箱页签（邮箱 + 密码）；
 * 登录 / 注册切换，注册可选填邀请码（ML 开头，只用于付费减免，
 * 与设备绑定无关——绑定对方设备走手机号查找 + 对方确认）。
 *
 * 无状态 Composable 约定（同 ui/bind、ui/invite）：上层用
 * account/AccountClient 调 relay，结果经本状态回流，动作经
 * [AccountAuthActions] 上报。密码与邮箱验证码只存在于输入框状态，
 * 提交后上层应清空 [AccountAuthUiState.passwordInput] 与
 * [AccountAuthUiState.emailCodeInput]，不落盘、不写日志。
 *
 * 邮箱验证码（第十九阶段，第二十阶段改可选）：邮箱注册验证码
 * 可选——留空可直接提交（邮箱暂未验证，配置后补验），填了须
 * 6 位完整（10 分钟有效、60 秒后可重发）；手机号注册不需要
 * 验证码；邮箱登录不显示验证码。邮箱改动时上层须清旧验证码
 * 与提示防串号。
 */

/** 登录 / 注册模式。 */
enum class AccountAuthMode(val label: String) {
    LOGIN("登录"),
    REGISTER("注册"),
}

/** 提交状态。Success 后上层负责跳转 / 关页，本页只展示结果提示。 */
sealed interface AccountSubmitUiState {
    data object Idle : AccountSubmitUiState
    data object Submitting : AccountSubmitUiState
    data class Success(val message: String) : AccountSubmitUiState
    data class Failed(val message: String) : AccountSubmitUiState
}

data class AccountAuthUiState(
    val mode: AccountAuthMode = AccountAuthMode.LOGIN,
    /** 默认手机号页签。 */
    val identifierType: AccountIdentifierType = AccountIdentifierType.PHONE,
    val phoneInput: String = "",
    val emailInput: String = "",
    val passwordInput: String = "",
    /** 注册可选填邀请码（ML 开头）；登录模式不展示。 */
    val inviteCodeInput: String = "",
    /** 邮箱验证码输入（6 位数字）；只存在于输入框状态，不落盘不记日志。 */
    val emailCodeInput: String = "",
    /** 重发倒计时剩余秒数；>0 时「获取验证码」禁用显示「xx秒后重发」。 */
    val emailCodeCountdownSeconds: Int = 0,
    /** 正在发送验证码（按钮禁用防重复点）。 */
    val emailCodeSending: Boolean = false,
    /**
     * 验证码提示文案（已发送 / 未配置 / 发送太频繁等中文提示）；
     * null 不展示。服务器未配置时上层置未配置文案且按钮禁用
     * （[emailCodeNotConfigured]）。
     */
    val emailCodeNotice: String? = null,
    /** 服务器邮箱验证码未配置：发送按钮禁用（暂未开通）并明示可先注册补验，不挡提交。 */
    val emailCodeNotConfigured: Boolean = false,
    val submitState: AccountSubmitUiState = AccountSubmitUiState.Idle,
) {
    val isRegister: Boolean get() = mode == AccountAuthMode.REGISTER
    val isSubmitting: Boolean get() = submitState is AccountSubmitUiState.Submitting

    /** 当前页签的标识输入。 */
    val identifierInput: String
        get() = when (identifierType) {
            AccountIdentifierType.PHONE -> phoneInput
            AccountIdentifierType.EMAIL -> emailInput
        }

    /** 标识格式是否已填对（驱动输入框下方提示与提交按钮可用性）。 */
    val identifierValid: Boolean
        get() = AccountClient.validateIdentifier(identifierType, identifierInput) == null

    /** 密码是否满足当前模式要求：登录非空，注册 ≥8 位。 */
    val passwordValid: Boolean
        get() = if (isRegister) {
            AccountClient.validateNewPassword(passwordInput) == null
        } else {
            passwordInput.isNotEmpty()
        }

    /** 邀请码：留空合法；填了必须 ML 开头格式正确。 */
    val inviteCodeValid: Boolean
        get() = inviteCodeInput.isBlank() ||
            AccountClient.isWellFormedInviteCode(
                InviteClient.normalizeInviteCode(inviteCodeInput),
            )

    /**
     * 是否展示邮箱验证码行：仅邮箱注册。只控制验证码行显示，
     * 不代表必填（第二十阶段验证码可选）；手机号注册 / 邮箱
     * 登录不显示。
     */
    val needsEmailCode: Boolean
        get() = isRegister && identifierType == AccountIdentifierType.EMAIL

    /**
     * 验证码是否可提交：不需要时恒 true；邮箱注册留空合法
     * （先注册、邮箱暂未验证配置后补验），填了残缺码仍拦截。
     */
    val emailCodeValid: Boolean
        get() = !needsEmailCode || emailCodeInput.isBlank() ||
            AccountClient.isValidEmailCode(emailCodeInput)

    /** 「获取验证码」是否可点：邮箱格式对、未在发送、倒计时结束、服务器已配置。 */
    val canSendEmailCode: Boolean
        get() = needsEmailCode && identifierValid && !emailCodeSending &&
            emailCodeCountdownSeconds <= 0 && !emailCodeNotConfigured &&
            !isSubmitting

    val canSubmit: Boolean
        get() = !isSubmitting && identifierValid && passwordValid &&
            inviteCodeValid && emailCodeValid
}

/** 手机号输入过滤复用绑定页口径：只留数字、最多 11 位。 */
fun sanitizeAccountPhoneInput(raw: String): String = sanitizePhoneInput(raw)

/** 邮箱输入过滤：去空白（粘贴带空格时自动修正），不改大小写展示。 */
fun sanitizeAccountEmailInput(raw: String): String =
    raw.filter { !it.isWhitespace() }.take(254)

/** 验证码输入过滤：只留数字、最多 6 位。 */
fun sanitizeEmailCodeInput(raw: String): String =
    raw.filter { it.isDigit() }.take(AccountClient.EMAIL_CODE_LENGTH)

/** 邀请码输入过滤：只留字母数字与连字符，最多 32 位，展示转大写。 */
fun sanitizeInviteCodeInput(raw: String): String =
    raw.filter { it.isLetterOrDigit() || it == '-' }.uppercase().take(32)

interface AccountAuthActions {
    fun onBack()
    fun onModeChange(mode: AccountAuthMode)
    fun onIdentifierTypeChange(type: AccountIdentifierType)
    fun onPhoneInputChange(raw: String)
    fun onEmailInputChange(raw: String)
    fun onPasswordInputChange(raw: String)
    fun onInviteCodeInputChange(raw: String)
    fun onEmailCodeInputChange(raw: String)

    /**
     * 获取邮箱验证码：上层调 AccountClient.sendEmailCode(email, REGISTER)，
     * 成功提示已发送并启动 60 秒倒计时；未配置 / 太频繁把中文文案
     * 填回 emailCodeNotice（未配置同时置 emailCodeNotConfigured）。
     */
    fun onSendEmailCode()

    /**
     * 提交登录 / 注册：上层调 AccountClient.login / register，
     * 成功后 AccountSessionStore.saveWithResult（含降级保存，明示
     * 降级与诊断码）+ AccountClient.bindDevice 登记本机，
     * 并清空密码输入；失败把中文文案填回 submitState.Failed。
     */
    fun onSubmit()
}

/**
 * 账号入口卡状态（互通面板 / 宿主共用）。
 * 未登录显示「登录 / 注册」；已登录显示脱敏账号 + 退出。
 * 完整手机号 / 邮箱不进本状态，只进脱敏文案。
 */
sealed interface AccountEntryUiState {
    data object LoggedOut : AccountEntryUiState

    data class LoggedIn(
        /** 脱敏账号，如 138****1234 / a***@example.com。 */
        val maskedIdentifier: String,
        val identifierType: AccountIdentifierType = AccountIdentifierType.PHONE,
    ) : AccountEntryUiState

    companion object {
        /** 从加密会话映射；无会话（null）即未登录。 */
        fun fromSession(session: AccountSession?): AccountEntryUiState =
            session?.let {
                LoggedIn(
                    maskedIdentifier = it.maskedIdentifier,
                    identifierType = it.identifierType,
                )
            } ?: LoggedOut
    }
}

/** 绑定手机号预填候选文案校验：候选必须是合法 11 位手机号才预填。 */
fun isBindPhoneCandidateValid(candidate: String?): Boolean =
    candidate != null && BindClient.isValidPhone(BindClient.normalizePhone(candidate))
