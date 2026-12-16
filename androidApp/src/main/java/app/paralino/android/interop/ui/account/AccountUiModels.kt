package app.paralino.android.interop.ui.account

import app.paralino.android.utils.L10n

import app.paralino.android.interop.account.AccountClient
import app.paralino.android.interop.account.AccountIdentifierType
import app.paralino.android.interop.account.AccountSession
import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.billing.InviteClient
import app.paralino.android.interop.ui.bind.sanitizePhoneInput

/**
 * 自有账号登录注册 UI 状态（第十五阶段 B 组）。
 *
 * 默认邮箱页签（邮箱 + 验证码 + 密码），可切换手机号页签；
 * 登录 / 注册切换，注册可选填邀请码（ML 开头，只用于付费减免，
 * 与设备绑定无关——绑定对方设备走手机号查找 + 对方确认）。
 *
 * 无状态 Composable 约定（同 ui/bind、ui/invite）：上层用
 * account/AccountClient 调 relay，结果经本状态回流，动作经
 * [AccountAuthActions] 上报。邮箱验证码只存在于输入框状态，
 * 提交后上层应清空 [AccountAuthUiState.emailCodeInput]，
 * 不落盘、不写日志。密码同理只在输入框状态流转、不写日志；
 * 唯一落盘路径是用户勾选「记住密码」时上层经
 * RememberedPasswordStore 用 Android Keystore 加密保存
 * （见 [AccountAuthUiState.rememberPassword]），未勾选不保存。
 *
 * 邮箱验证码（服务器已配置发信）：邮箱注册必须填写
 * 6 位验证码（10 分钟有效、60 秒后可重发）；手机号注册不需要
 * 验证码；邮箱登录不显示验证码。邮箱改动时上层须清旧验证码
 * 与提示防串号。
 *
 * 账号找回（第六十七阶段）：登录模式下点「忘记密码 / 账号找回」
 * 同页切换到找回界面（[AccountAuthUiState.showRecover] 布尔，
 * 不新增 AccountAuthMode，避免分段控件多一段、isRegister 判断
 * 全面改动）；账号标识复用登录页签与输入，旧密码 / 绑定邮箱
 * 验证码可选，新密码 + 确认必填，常用设备与常用网络由服务器
 * 自动验证。找回的密码与验证码只在输入框状态流转，不落盘
 * 不记日志，成功/退出找回时上层清空。
 */

/** 登录 / 注册模式。 */
enum class AccountAuthMode(val label: String) {
    LOGIN(L10n.t("登录")),
    REGISTER(L10n.t("注册")),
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
    /** 默认邮箱页签（邮箱优先）。 */
    val identifierType: AccountIdentifierType = AccountIdentifierType.EMAIL,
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
    /** 验证码提示文案（已发送 / 发送太频繁等中文提示）；null 不展示。 */
    val emailCodeNotice: String? = null,
    val submitState: AccountSubmitUiState = AccountSubmitUiState.Idle,
    /** 限速冷却剩余秒数；>0 时提交禁用（服务器 429 给的等待）。 */
    val submitCooldownSeconds: Int = 0,
    /**
     * 「记住账号」勾选（任务 D，默认勾选）：勾选时登录/注册成功
     * 后加密保存账号标识 + 会话令牌，下次冷启动/覆盖安装自动
     * 登录，令牌过期/退出后登录页自动填入账号；取消勾选立即
     * 清除已记住账号（连带取消「记住密码」并清除已存密码），
     * 且本次会话下次冷启动失效。
     */
    val rememberAccount: Boolean = true,
    /**
     * 「记住密码」勾选（任务 A）：勾选时登录/注册成功后密码经
     * RememberedPasswordStore 用 Android Keystore 加密保存在
     * 本机（不存明文、不写日志），退出登录后回登录页自动填入
     * 账号+密码；取消勾选立即清除已存密码并记住拒绝，下次进
     * 登录页不再默认勾选。联动：勾选记住密码自动勾选记住账号
     * （密码必须绑定账号标识才回填），取消记住账号连带取消
     * 记住密码。默认值 true 仅是状态缺省，宿主初始化时按
     * 「已存密码 / 是否拒绝过」决定实际勾选。
     */
    val rememberPassword: Boolean = true,
    /** 是否显示账号找回界面（同页切换，mode 仍为 LOGIN）。 */
    val showRecover: Boolean = false,
    /** 找回：以前用过的旧密码（可选）；只在输入框状态，不落盘。 */
    val recoverOldPasswordInput: String = "",
    /** 找回：绑定邮箱（可选，与验证码成对）；账号邮箱打开时预填。 */
    val recoverBoundEmailInput: String = "",
    /** 找回：绑定邮箱验证码（6 位数字）；不落盘不记日志。 */
    val recoverEmailCodeInput: String = "",
    /** 找回验证码重发倒计时剩余秒数；>0 时获取按钮禁用。 */
    val recoverEmailCodeCountdownSeconds: Int = 0,
    /** 找回验证码正在发送（按钮禁用防重复点）。 */
    val recoverEmailCodeSending: Boolean = false,
    /** 找回验证码提示文案；null 不展示。 */
    val recoverEmailCodeNotice: String? = null,
    /** 找回：新密码 + 确认新密码；只在输入框状态，不落盘。 */
    val recoverNewPasswordInput: String = "",
    val recoverConfirmPasswordInput: String = "",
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
     * 邮箱注册必填；手机号注册 / 邮箱
     * 登录不显示。
     */
    val needsEmailCode: Boolean
        get() = isRegister && identifierType == AccountIdentifierType.EMAIL

    /** 验证码是否可提交：不需要时恒 true；邮箱注册必须填满 6 位。 */
    val emailCodeValid: Boolean
        get() = !needsEmailCode || AccountClient.isValidEmailCode(emailCodeInput)

    /** 「获取验证码」是否可点：邮箱格式对、未在发送、倒计时结束。 */
    val canSendEmailCode: Boolean
        get() = needsEmailCode && identifierValid && !emailCodeSending &&
            emailCodeCountdownSeconds <= 0 &&
            !isSubmitting

    val canSubmit: Boolean
        get() = !isSubmitting && submitCooldownSeconds <= 0 &&
            identifierValid && passwordValid &&
            inviteCodeValid && emailCodeValid

    /** 找回：绑定邮箱留空合法，填了必须格式正确。 */
    val recoverBoundEmailValid: Boolean
        get() = recoverBoundEmailInput.isBlank() ||
            AccountClient.isValidEmail(
                AccountClient.normalizeEmail(recoverBoundEmailInput),
            )

    /** 找回「获取验证码」是否可点：绑定邮箱格式对、未发送、倒计时结束。 */
    val canSendRecoverEmailCode: Boolean
        get() = showRecover && recoverBoundEmailInput.isNotBlank() &&
            recoverBoundEmailValid && !recoverEmailCodeSending &&
            recoverEmailCodeCountdownSeconds <= 0 && !isSubmitting

    /**
     * 找回是否可提交：账号完整、新密码 ≥8 且两次一致、绑定邮箱
     * 与验证码成对（校验口径与 AccountClient.validateRecoverInputs
     * 单一来源）；旧密码与邮箱码都可不填，只靠常用设备 + 常用
     * 网络也可能满 60。429 冷却中禁用。
     */
    val canSubmitRecover: Boolean
        get() = showRecover && !isSubmitting &&
            submitCooldownSeconds <= 0 &&
            AccountClient.validateRecoverInputs(
                type = identifierType,
                identifier = identifierInput,
                boundEmail = recoverBoundEmailInput,
                emailCode = recoverEmailCodeInput,
                newPassword = recoverNewPasswordInput,
                confirmPassword = recoverConfirmPasswordInput,
            ) == null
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
     * 「记住账号」勾选变化：取消勾选时上层须立即清除已记住的
     * 账号标识（RememberedAccountStore.clear），不等提交；同时
     * 连带取消「记住密码」并立即清除已存密码（密码绑定账号
     * 标识回填，账号不记了密码也不能留）。
     */
    fun onRememberAccountChange(remember: Boolean)

    /**
     * 「记住密码」勾选变化：勾选时上层须连带勾选「记住账号」
     * 并清除此前的拒绝标记（密码在下次登录/注册成功时才加密
     * 保存）；取消勾选时立即清除已存密码
     * （RememberedPasswordStore.clear）并记拒绝标记，不等提交，
     * 且密码框里已自动填入的密码一并清空。
     */
    fun onRememberPasswordChange(remember: Boolean)

    /**
     * 获取邮箱验证码：上层调 AccountClient.sendEmailCode(email, REGISTER)，
     * 成功提示已发送并启动 60 秒倒计时；发送失败 / 太频繁把中文
     * 文案填回 emailCodeNotice。
     */
    fun onSendEmailCode()

    /**
     * 提交登录 / 注册：上层调 AccountClient.login / register，
     * 成功后 AccountSessionStore.saveWithResult（含降级保存，明示
     * 降级与诊断码）+ AccountClient.bindDevice 登记本机，
     * 并清空密码输入；失败把中文文案填回 submitState.Failed。
     */
    fun onSubmit()

    /**
     * 游客进入：上层只写本机游客标记（GuestModeStore.setGuest）
     * 并回调门控进主界面游客版；不创建账号、不发送任何注册信息。
     * 游客可浏览地图与功能，绑定/邀请/付费/互通需注册/登录。
     */
    fun onGuestEnter()

    /** 打开账号找回界面（登录模式入口）：账号标识保留预填。 */
    fun onOpenRecover()

    /** 关闭找回界面回登录：清空找回密码与验证码输入。 */
    fun onCloseRecover()

    fun onRecoverOldPasswordInputChange(raw: String)

    /** 绑定邮箱改动时上层须清旧验证码与提示防串号（倒计时保留）。 */
    fun onRecoverBoundEmailInputChange(raw: String)
    fun onRecoverEmailCodeInputChange(raw: String)
    fun onRecoverNewPasswordInputChange(raw: String)
    fun onRecoverConfirmPasswordInputChange(raw: String)

    /**
     * 获取找回验证码：上层调 AccountClient.sendEmailCode(
     * boundEmail, RESET)，成功提示已发送并启动 60 秒倒计时。
     */
    fun onSendRecoverEmailCode()

    /**
     * 提交找回：上层自动带本机 deviceId + deviceToken 调
     * AccountClient.recoverAccount；成功清密码/验证码、切回
     * 登录模式预填账号并提示把握与通过项；失败通用文案，
     * 429 倒计时禁用。
     */
    fun onSubmitRecover()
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
