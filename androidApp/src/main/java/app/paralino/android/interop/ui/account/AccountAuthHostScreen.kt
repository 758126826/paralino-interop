package app.paralino.android.interop.ui.account

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountAuthResult
import app.paralino.android.interop.account.AccountClient
import app.paralino.android.interop.account.RecoverAccountResult
import app.paralino.android.interop.group.DeviceIdentityStore
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.account.EmailCodePurpose
import app.paralino.android.interop.account.EmailCodeSendResult
import app.paralino.android.interop.account.AccountIdentifierType
import app.paralino.android.interop.account.GuestModeStore
import app.paralino.android.interop.account.RememberedAccountStore
import app.paralino.android.interop.account.RememberedPassword
import app.paralino.android.interop.account.RememberedPasswordStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 自有账号页宿主（第十六阶段 A 组）：首屏默认路由落点。
 *
 * 默认邮箱页签（[AccountAuthUiState] 默认值，邮箱优先），手机号次之；
 * 注册/登录只走自有 ECS relay（[ServerConfig] 单点取址），
 * 不引用上游 Appwrite 登录/注册/邮箱验证任何界面与接口。
 *
 * 服务器 https 地址未注入时（[ServerConfig.isConfigured] 为 false）
 * 顶部明示并禁用提交，绝不把账号密码发到上游或占位域名。
 * 成功后会话加密落盘（[AccountSessionStore]）、清空密码与验证码输入，
 * 经 [onAuthSuccess] 通知导航层；bind-device 登记本机待设备
 * 标识来源接线后补（见 account/ACCOUNT.md 第 4 节），失败不回滚登录。
 *
 * 邮箱验证码（服务器已配置发信）：邮箱注册必须填写验证码，
 * 带 emailCode 提交；获取验证码 60 秒倒计时 LaunchedEffect/delay
 * 递减；邮箱改动清旧验证码输入与提示防串号（倒计时保留，
 * 防换邮箱绕过重发间隔）。验证码不落盘、不记日志。
 *
 * 会话保存（第二十阶段）：saveWithResult 降级保存成功即登录成功，
 * 成功文案明示备用方式与诊断码；两种方式都失败才报失败并带
 * 诊断码。顶部 statusBarsPadding 防标题被状态栏压住。
 *
 * 游客进入（第二十二阶段）：「游客进入」只写本机游客标记
 * （[GuestModeStore]）并经 [onGuestEnter] 回调门控进主界面游客版，
 * 不创建账号、不发送任何注册信息；注册/登录成功清除游客标记。
 *
 * 账号找回（第六十七阶段）：登录模式同页切换找回界面，提交时
 * 自动带本机 deviceId（[DeviceIdentityStore]，与群组/设备登记
 * 同一标识；登录/注册同样补传 deviceId 供服务器记常用设备）
 * 与 deviceToken（[GroupClient.deviceToken] 现取，内存缓存不
 * 落盘；取不到不带、照常提交靠其它因素）。成功清找回密码与
 * 验证码、清已记住的旧密码（已失效，防回填导致登录失败），
 * 切回登录模式预填账号让用户用新密码登录；失败通用文案，
 * 429 倒计时禁用。找回密码与验证码不落盘、不记日志。
 *
 * 记住账号+密码（任务 D/A）：勾选「记住账号」加密保存账号标识，
 * 勾选「记住密码」另经 [RememberedPasswordStore] 用 Android
 * Keystore 加密保存密码（不存明文、不写日志、无降级备用）；
 * 退出登录只清会话不清这两份记录，回登录页自动填账号+密码。
 * 联动：勾选记住密码自动勾选记住账号；取消记住账号连带取消
 * 记住密码并立即清除已存密码；取消记住密码立即清除并记拒绝
 * 标记，下次不再默认勾选。已存密码只回填给它绑定的账号标识，
 * 标识被改成别的账号时自动清空密码框防串号。
 */
@Composable
fun AccountAuthHostScreen(
    onBack: () -> Unit,
    onAuthSuccess: (() -> Unit)? = null,
    onGuestEnter: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionStore = remember(context) {
        AccountSessionStore(context.applicationContext)
    }
    val guestModeStore = remember(context) {
        GuestModeStore(context.applicationContext)
    }
    // 记住账号（任务 D）：加密存账号标识，登录页自动填入；
    // 勾选状态与会话 rememberMe 一起决定自动登录。
    val rememberedStore = remember(context) {
        RememberedAccountStore(context.applicationContext)
    }
    // 记住密码（任务 A）：Keystore 加密存密码（独立存储/别名，
    // 无降级备用），退出登录后与账号一起自动填入。
    val passwordStore = remember(context) {
        RememberedPasswordStore(context.applicationContext)
    }
    val client = remember(sessionStore) {
        ServerConfig.accountClient(sessionStore.authTokenProvider())
    }
    val serverConfigured = ServerConfig.isConfigured
    // 本机 deviceId（DeviceIdentityStore，与设备登记同一标识）：
    // 登录/注册补传供服务器记常用设备，找回自动带上。取不到
    // （异常）传 null，不卡登录/找回。
    val localDeviceId = remember(context) {
        runCatching {
            DeviceIdentityStore(context.applicationContext).deviceId()
        }.getOrNull()
    }
    // 找回时现取 deviceToken 证明本机是已登记设备（内存缓存，
    // 必要时走 /device/register）；取不到照常提交。
    val groupClient = remember(context) {
        GroupClient(context.applicationContext)
    }

    // 已存密码的内存副本（只供回填判定，不写日志）；取消勾选/
    // 保存失败时同步置空，避免已清除的密码又被回填进输入框。
    var savedPassword by remember(passwordStore) {
        mutableStateOf<RememberedPassword?>(passwordStore.load())
    }

    var state by remember(sessionStore, rememberedStore, passwordStore) {
        val existing = sessionStore.load()
        // 已记住账号自动填入（类型 + 标识），勾选保持选中；
        // 没记住过默认勾选、邮箱页签。账号记录缺失但密码记录
        // 还在时（记录损坏等边缘情况）用密码绑定的标识预填，
        // 保证账号+密码成对回填、不串号。
        val remembered = rememberedStore.load()
        val saved = savedPassword
        val prefillType = remembered?.type ?: saved?.type
            ?: AccountIdentifierType.EMAIL
        val prefillIdentifier = remembered?.identifier
            ?: saved?.identifier.orEmpty()
        mutableStateOf(
            AccountAuthUiState(
                identifierType = prefillType,
                phoneInput = prefillIdentifier
                    .takeIf { prefillType == AccountIdentifierType.PHONE }
                    .orEmpty(),
                emailInput = prefillIdentifier
                    .takeIf { prefillType == AccountIdentifierType.EMAIL }
                    .orEmpty(),
                // 已存密码且与预填账号一致才自动填入密码框
                // （退出登录后密码项显示内容，掩码展示可点眼睛查看）。
                passwordInput = saved
                    ?.takeIf { it.matches(prefillType, prefillIdentifier) }
                    ?.password.orEmpty(),
                rememberAccount = true,
                // 记住密码默认勾选（与记住账号一致）；用户取消过
                // 勾选（拒绝标记）则默认不勾选，直到重新勾选。
                rememberPassword = !passwordStore.isOptedOut(),
                submitState = when {
                    !serverConfigured -> AccountSubmitUiState.Failed(
                        L10n.t("服务器地址还没配置好，暂时不能注册/登录，请等正式版更新。"),
                    )
                    existing != null -> AccountSubmitUiState.Success(
                        L10n.tp(L10n.t("已登录："), (existing.maskedIdentifier), L10n.t("，可直接返回使用。")),
                    )
                    else -> AccountSubmitUiState.Idle
                },
            ),
        )
    }

    // 限速冷却倒计时：429 后禁用提交到点，防连点续命锁定。
    LaunchedEffect(state.submitCooldownSeconds) {
        val current = state.submitCooldownSeconds
        if (current > 0) {
            delay(1_000L)
            if (state.submitCooldownSeconds == current) {
                state = state.copy(submitCooldownSeconds = current - 1)
            }
        }
    }

    // 找回验证码重发倒计时（与注册验证码各自独立，防串扰）。
    LaunchedEffect(state.recoverEmailCodeCountdownSeconds) {
        val current = state.recoverEmailCodeCountdownSeconds
        if (current > 0) {
            delay(1_000L)
            if (state.recoverEmailCodeCountdownSeconds == current) {
                state = state.copy(recoverEmailCodeCountdownSeconds = current - 1)
            }
        }
    }

    // 验证码重发倒计时：每秒递减到 0（捕获当秒值防并发发送串扰）。
    LaunchedEffect(state.emailCodeCountdownSeconds) {
        val current = state.emailCodeCountdownSeconds
        if (current > 0) {
            delay(1_000L)
            if (state.emailCodeCountdownSeconds == current) {
                state = state.copy(emailCodeCountdownSeconds = current - 1)
            }
        }
    }

    /**
     * 已存密码回填判定（任务 A）：登录模式 + 勾选记住密码 +
     * 当前标识正是密码绑定的账号时，密码框为空则自动填入；
     * 标识已改成别的账号且密码框里还是已存密码时清空防串号。
     * 用户手输的密码（与已存密码不同）永不被本函数改动。
     */
    fun withSavedPasswordRefill(next: AccountAuthUiState): AccountAuthUiState {
        val saved = savedPassword ?: return next
        if (next.showRecover || next.mode != AccountAuthMode.LOGIN ||
            !next.rememberPassword
        ) {
            return next
        }
        return if (saved.matches(next.identifierType, next.identifierInput)) {
            if (next.passwordInput.isEmpty()) {
                next.copy(passwordInput = saved.password)
            } else {
                next
            }
        } else if (next.passwordInput == saved.password) {
            next.copy(passwordInput = "")
        } else {
            next
        }
    }

    val actions = remember(client, sessionStore, guestModeStore, rememberedStore, passwordStore, serverConfigured, localDeviceId, groupClient, onGuestEnter) {
        object : AccountAuthActions {
            override fun onBack() = onBack()

            override fun onModeChange(mode: AccountAuthMode) {
                if (mode == state.mode) return
                // 切换登录/注册：清上一模式的错误提示、密码与验证码，
                // 防登录失败文案（如「手机号或密码不正确」）残留到注册页；
                // 邀请码若不是 ML 开头（系统自动填充/剪贴板误填的群组码等）
                // 一并清掉，防注册按钮被无效邀请码禁用。账号标识保留。
                // 切回登录模式时，已存密码与当前账号一致则重新
                // 自动填入（误点注册再切回不用重输密码）；切到
                // 注册模式密码框保持清空，注册密码由用户新设。
                state = withSavedPasswordRefill(
                    state.copy(
                        mode = mode,
                        showRecover = false,
                        passwordInput = "",
                        emailCodeInput = "",
                        emailCodeNotice = null,
                        inviteCodeInput = state.inviteCodeInput
                            .takeIf { it.isBlank() || it.startsWith("ML") }
                            .orEmpty(),
                        submitState = AccountSubmitUiState.Idle,
                    ),
                )
            }

            override fun onIdentifierTypeChange(
                type: app.paralino.android.interop.account.AccountIdentifierType,
            ) {
                // 切页签后标识变了：已存密码不匹配则清密码框，
                // 切回匹配页签且密码框为空则重新自动填入。
                state = withSavedPasswordRefill(
                    state.copy(identifierType = type),
                )
            }

            override fun onPhoneInputChange(raw: String) {
                state = withSavedPasswordRefill(state.copy(phoneInput = raw))
            }

            override fun onEmailInputChange(raw: String) {
                // 邮箱改动清旧验证码输入与提示，防把 A 邮箱的码填到 B 邮箱；
                // 倒计时保留（防换邮箱绕过重发间隔）。标识改动同时
                // 做已存密码回填判定，防 A 账号密码留在 B 账号框里。
                state = withSavedPasswordRefill(
                    if (raw != state.emailInput) {
                        state.copy(
                            emailInput = raw,
                            emailCodeInput = "",
                            emailCodeNotice = null,
                        )
                    } else {
                        state.copy(emailInput = raw)
                    },
                )
            }

            override fun onRememberAccountChange(remember: Boolean) {
                if (!remember) {
                    // 取消勾选立即清除已记住账号，不等提交（任务 D）；
                    // 连带取消记住密码：密码绑定账号标识回填，账号
                    // 不记了已存密码也不能留，立即清除并记拒绝标记，
                    // 密码框里已自动填入的密码一并清空。
                    val saved = savedPassword
                    rememberedStore.clear()
                    passwordStore.clear()
                    passwordStore.setOptedOut(true)
                    savedPassword = null
                    state = state.copy(
                        rememberAccount = false,
                        rememberPassword = false,
                        passwordInput = state.passwordInput
                            .takeIf { it != saved?.password }.orEmpty(),
                    )
                } else {
                    // 重新勾选记住账号不自动恢复记住密码，
                    // 密码须用户单独勾选（拒绝标记仍在）。
                    state = state.copy(rememberAccount = true)
                }
            }

            override fun onRememberPasswordChange(remember: Boolean) {
                if (remember) {
                    // 勾选记住密码自动勾选记住账号（密码必须绑定
                    // 账号标识才回填），并清除此前的拒绝标记；
                    // 密码在下次登录/注册成功时才加密保存。已有
                    // 已存密码且与当前账号一致时立即回填密码框。
                    passwordStore.setOptedOut(false)
                    state = withSavedPasswordRefill(
                        state.copy(
                            rememberPassword = true,
                            rememberAccount = true,
                        ),
                    )
                } else {
                    // 取消勾选立即清除已存密码并记拒绝标记，不等
                    // 提交（任务 A）；密码框里已自动填入的密码
                    // 一并清空，用户手输的密码保留。
                    val saved = savedPassword
                    passwordStore.clear()
                    passwordStore.setOptedOut(true)
                    savedPassword = null
                    state = state.copy(
                        rememberPassword = false,
                        passwordInput = state.passwordInput
                            .takeIf { it != saved?.password }.orEmpty(),
                    )
                }
            }

            override fun onPasswordInputChange(raw: String) {
                state = state.copy(passwordInput = raw)
            }

            override fun onInviteCodeInputChange(raw: String) {
                // 邀请码只接受 ML 开头：系统自动填充/键盘剪贴板建议
                // 整串填入的群组码等非 ML 内容直接拒绝（保留原值），
                // 不让它进状态禁用注册按钮；手动输入允许先打 M 再打 L。
                val candidate = raw
                    .filter { it.isLetterOrDigit() || it == '-' }
                    .uppercase().take(32)
                if (candidate.isEmpty() || candidate.startsWith("ML") ||
                    "ML".startsWith(candidate)
                ) {
                    state = state.copy(inviteCodeInput = candidate)
                }
            }

            override fun onEmailCodeInputChange(raw: String) {
                state = state.copy(emailCodeInput = raw)
            }

            override fun onSendEmailCode() {
                if (!serverConfigured) {
                    state = state.copy(
                        emailCodeNotice =
                            L10n.t("服务器地址还没配置好，暂时不能获取验证码。"),
                    )
                    return
                }
                if (!state.canSendEmailCode) return
                val sendingEmail = state.emailInput
                state = state.copy(
                    emailCodeSending = true,
                    emailCodeNotice = null,
                )
                scope.launch {
                    val result = client.sendEmailCode(
                        email = sendingEmail,
                        purpose = EmailCodePurpose.REGISTER,
                    )
                    // 发送期间邮箱已改：结果作废，不把旧邮箱的提示/倒计时
                    // 套到新邮箱（防串号）。
                    if (state.emailInput != sendingEmail) {
                        state = state.copy(emailCodeSending = false)
                        return@launch
                    }
                    state = when (result) {
                        is EmailCodeSendResult.Sent -> state.copy(
                            emailCodeSending = false,
                            emailCodeCountdownSeconds =
                                result.resendAfterSeconds,
                            emailCodeNotice =
                                L10n.t("验证码已发到邮箱，10分钟内有效，没收到看垃圾邮件箱"),
                        )
                        is EmailCodeSendResult.Failed -> state.copy(
                            emailCodeSending = false,
                            emailCodeCountdownSeconds =
                                result.retryAfterSeconds ?: 0,
                            emailCodeNotice = result.message,
                        )
                    }
                }
            }

            override fun onSubmit() {
                if (!serverConfigured) {
                    state = state.copy(
                        submitState = AccountSubmitUiState.Failed(
                            L10n.t("服务器地址还没配置好，暂时不能注册/登录，请等正式版更新。"),
                        ),
                    )
                    return
                }
                if (!state.canSubmit) return
                val submitting = state
                state = submitting.copy(
                    submitState = AccountSubmitUiState.Submitting,
                )
                scope.launch {
                    val result = if (submitting.isRegister) {
                        client.register(
                            type = submitting.identifierType,
                            identifier = submitting.identifierInput,
                            password = submitting.passwordInput,
                            inviteCode = submitting.inviteCodeInput
                                .takeIf { it.isNotBlank() },
                            // 邮箱注册必填验证码，随注册提交。
                            emailCode = submitting.emailCodeInput
                                .takeIf {
                                    submitting.needsEmailCode && it.isNotBlank()
                                },
                            // 补传本机 deviceId，服务器记常用设备
                            // （账号找回的常用设备因素靠它）。
                            deviceId = localDeviceId,
                        )
                    } else {
                        client.login(
                            type = submitting.identifierType,
                            identifier = submitting.identifierInput,
                            password = submitting.passwordInput,
                            // 补传本机 deviceId，服务器记常用设备
                            // （账号找回的常用设备因素靠它）。
                            deviceId = localDeviceId,
                        )
                    }
                    state = when (result) {
                        is AccountAuthResult.Success -> {
                            // 保存含删别名重试 + 降级备用保存，降级成功
                            // 即登录成功，绝不卡死已注册用户。
                            val saveResult = sessionStore.saveWithResult(
                                result.session,
                                rememberMe = submitting.rememberAccount,
                            )
                            if (saveResult.saved) {
                                // 记住账号（任务 D）：勾选才加密保存
                                // 账号标识供下次自动填入；未勾选确保
                                // 旧记录已清除。保存失败只影响下次
                                // 预填，不卡本次登录。
                                if (submitting.rememberAccount) {
                                    rememberedStore.save(
                                        submitting.identifierType,
                                        submitting.identifierInput,
                                    )
                                } else {
                                    rememberedStore.clear()
                                }
                                // 记住密码（任务 A）：勾选才用 Keystore
                                // 加密保存本次已验证通过的密码（登录/
                                // 注册都算），退出后自动填入；未勾选
                                // 确保旧记录已清除。Keystore 保存失败
                                // 只影响下次自动填入，不卡本次登录，
                                // 且存储层已清旧记录防过期密码回填。
                                // 密码不写日志、不进成功文案。
                                if (submitting.rememberPassword &&
                                    submitting.rememberAccount
                                ) {
                                    val passwordSaved = passwordStore.save(
                                        submitting.identifierType,
                                        submitting.identifierInput,
                                        submitting.passwordInput,
                                    )
                                    savedPassword = if (passwordSaved) {
                                        RememberedPassword(
                                            type = submitting.identifierType,
                                            identifier =
                                                RememberedPasswordStore
                                                    .normalizeIdentifier(
                                                        submitting
                                                            .identifierType,
                                                        submitting
                                                            .identifierInput,
                                                    ),
                                            password =
                                                submitting.passwordInput,
                                        )
                                    } else {
                                        null
                                    }
                                } else {
                                    passwordStore.clear()
                                    savedPassword = null
                                }
                                // 注册/登录成功清除游客标记（第二十二阶段）。
                                guestModeStore.clear()
                                onAuthSuccess?.invoke()
                                val baseMessage = if (submitting.isRegister) {
                                    L10n.tp(L10n.t("注册成功，已登录："), (result.session.maskedIdentifier))
                                } else {
                                    L10n.tp(L10n.t("登录成功："), (result.session.maskedIdentifier))
                                }
                                val emailNotice = if (submitting.isRegister &&
                                    result.session.emailVerified == false
                                ) {
                                    L10n.t("。邮箱尚未验证")
                                } else {
                                    ""
                                }
                                val degradedNotice = if (saveResult.degraded) {
                                    L10n.t("。登录状态已用备用方式保存") +
                                        L10n.tp(L10n.t("（诊断码 "), (saveResult.diagnosticCode ?: L10n.t("未知")), "）")
                                } else {
                                    ""
                                }
                                submitting.copy(
                                    passwordInput = "",
                                    emailCodeInput = "",
                                    emailCodeNotice = null,
                                    submitState = AccountSubmitUiState.Success(
                                        baseMessage + emailNotice + degradedNotice,
                                    ),
                                )
                            } else {
                                submitting.copy(
                                    passwordInput = "",
                                    emailCodeInput = "",
                                    submitState = AccountSubmitUiState.Failed(
                                        L10n.t("登录状态保存失败，请重试") +
                                            L10n.tp(L10n.t("（诊断码 "), (saveResult.diagnosticCode ?: L10n.t("未知")), "）。") +
                                            L10n.t("账号本身不受影响，可稍后重新登录。"),
                                    ),
                                )
                            }
                        }
                        is AccountAuthResult.Failed -> submitting.copy(
                            passwordInput = "",
                            submitCooldownSeconds =
                                (result.retryAfterSeconds ?: 0)
                                    .coerceIn(0, 300),
                            submitState = AccountSubmitUiState.Failed(result.message),
                        )
                    }
                }
            }

            override fun onOpenRecover() {
                if (state.showRecover || state.isSubmitting) return
                // 账号标识保留预填；邮箱账号把账号邮箱预填为绑定
                // 邮箱（多数相同，可改）；登录密码框清空，找回
                // 字段从干净状态开始（上次残留不带入）。
                state = state.copy(
                    showRecover = true,
                    mode = AccountAuthMode.LOGIN,
                    passwordInput = "",
                    recoverOldPasswordInput = "",
                    recoverBoundEmailInput = state.recoverBoundEmailInput
                        .takeIf { it.isNotBlank() }
                        ?: state.emailInput.takeIf {
                            state.identifierType ==
                                AccountIdentifierType.EMAIL
                        }.orEmpty(),
                    recoverEmailCodeInput = "",
                    recoverEmailCodeNotice = null,
                    recoverNewPasswordInput = "",
                    recoverConfirmPasswordInput = "",
                    submitState = AccountSubmitUiState.Idle,
                )
            }

            override fun onCloseRecover() {
                if (!state.showRecover || state.isSubmitting) return
                // 回登录：清找回密码与验证码；已存密码与当前账号
                // 一致则重新自动填入。绑定邮箱保留，下次打开续用。
                state = withSavedPasswordRefill(
                    state.copy(
                        showRecover = false,
                        recoverOldPasswordInput = "",
                        recoverEmailCodeInput = "",
                        recoverEmailCodeNotice = null,
                        recoverNewPasswordInput = "",
                        recoverConfirmPasswordInput = "",
                        submitState = AccountSubmitUiState.Idle,
                    ),
                )
            }

            override fun onRecoverOldPasswordInputChange(raw: String) {
                state = state.copy(recoverOldPasswordInput = raw)
            }

            override fun onRecoverBoundEmailInputChange(raw: String) {
                // 绑定邮箱改动清旧验证码与提示防串号；倒计时保留
                // （防换邮箱绕过重发间隔）。
                state = if (raw != state.recoverBoundEmailInput) {
                    state.copy(
                        recoverBoundEmailInput = raw,
                        recoverEmailCodeInput = "",
                        recoverEmailCodeNotice = null,
                    )
                } else {
                    state.copy(recoverBoundEmailInput = raw)
                }
            }

            override fun onRecoverEmailCodeInputChange(raw: String) {
                state = state.copy(recoverEmailCodeInput = raw)
            }

            override fun onRecoverNewPasswordInputChange(raw: String) {
                state = state.copy(recoverNewPasswordInput = raw)
            }

            override fun onRecoverConfirmPasswordInputChange(raw: String) {
                state = state.copy(recoverConfirmPasswordInput = raw)
            }

            override fun onSendRecoverEmailCode() {
                if (!serverConfigured) {
                    state = state.copy(
                        recoverEmailCodeNotice =
                            L10n.t("服务器地址还没配置好，暂时不能获取验证码。"),
                    )
                    return
                }
                if (!state.canSendRecoverEmailCode) return
                val sendingEmail = state.recoverBoundEmailInput
                state = state.copy(
                    recoverEmailCodeSending = true,
                    recoverEmailCodeNotice = null,
                )
                scope.launch {
                    val result = client.sendEmailCode(
                        email = sendingEmail,
                        purpose = EmailCodePurpose.RESET,
                    )
                    // 发送期间绑定邮箱已改：结果作废防串号。
                    if (state.recoverBoundEmailInput != sendingEmail) {
                        state = state.copy(recoverEmailCodeSending = false)
                        return@launch
                    }
                    state = when (result) {
                        is EmailCodeSendResult.Sent -> state.copy(
                            recoverEmailCodeSending = false,
                            recoverEmailCodeCountdownSeconds =
                                result.resendAfterSeconds,
                            recoverEmailCodeNotice =
                                L10n.t("验证码已发到绑定邮箱，10分钟内有效，没收到看垃圾邮件箱"),
                        )
                        is EmailCodeSendResult.Failed -> state.copy(
                            recoverEmailCodeSending = false,
                            recoverEmailCodeCountdownSeconds =
                                result.retryAfterSeconds ?: 0,
                            recoverEmailCodeNotice = result.message,
                        )
                    }
                }
            }

            override fun onSubmitRecover() {
                if (!serverConfigured) {
                    state = state.copy(
                        submitState = AccountSubmitUiState.Failed(
                            L10n.t("服务器地址还没配置好，暂时不能找回账号，请等正式版更新。"),
                        ),
                    )
                    return
                }
                if (!state.canSubmitRecover) {
                    // 按钮已按同一校验禁用；走到这里多半是冷却中
                    // 或键盘提交，把具体原因明示出来不静默。
                    AccountClient.validateRecoverInputs(
                        type = state.identifierType,
                        identifier = state.identifierInput,
                        boundEmail = state.recoverBoundEmailInput,
                        emailCode = state.recoverEmailCodeInput,
                        newPassword = state.recoverNewPasswordInput,
                        confirmPassword = state.recoverConfirmPasswordInput,
                    )?.let {
                        state = state.copy(
                            submitState = AccountSubmitUiState.Failed(it),
                        )
                    }
                    return
                }
                val submitting = state
                state = submitting.copy(
                    submitState = AccountSubmitUiState.Submitting,
                )
                scope.launch {
                    // 自动带本机设备证明：deviceToken 现取（内存
                    // 缓存，必要时走设备注册），取不到不带、照常
                    // 提交靠旧密码/邮箱码/常用网络。deviceId 在
                    // 取令牌后重读，防设备身份自愈换 id 后串旧值。
                    // 令牌不落盘、不记日志、不进文案。
                    val deviceToken = runCatching {
                        when (val tokenResult = groupClient.deviceToken()) {
                            is GroupResult.Success -> tokenResult.data
                            is GroupResult.Failed -> null
                        }
                    }.getOrNull()
                    val deviceId = runCatching {
                        DeviceIdentityStore(
                            context.applicationContext,
                        ).deviceId()
                    }.getOrNull() ?: localDeviceId
                    val result = client.recoverAccount(
                        type = submitting.identifierType,
                        identifier = submitting.identifierInput,
                        oldPassword = submitting.recoverOldPasswordInput
                            .takeIf { it.isNotEmpty() },
                        boundEmail = submitting.recoverBoundEmailInput
                            .takeIf { it.isNotBlank() },
                        emailCode = submitting.recoverEmailCodeInput
                            .takeIf { it.isNotBlank() },
                        newPassword = submitting.recoverNewPasswordInput,
                        deviceId = deviceId,
                        deviceToken = deviceToken,
                    )
                    state = when (result) {
                        is RecoverAccountResult.Success -> {
                            // 旧密码已失效：清已记住的旧密码防回填
                            // 登录失败（勾选保留，下次登录成功后
                            // 保存新密码）；账号标识保留预填。
                            passwordStore.clear()
                            savedPassword = null
                            val factorLabels = AccountClient
                                .recoveryFactorLabels(result.factors)
                            val confidenceLabel = AccountClient
                                .recoveryConfidenceLabel(result.confidence)
                            val scorePart = if (result.score > 0) {
                                L10n.tp(L10n.t("得分 "), (result.score), "，")
                            } else {
                                ""
                            }
                            val factorPart = if (factorLabels.isNotEmpty()) {
                                L10n.t("通过：") +
                                    factorLabels.joinToString("、") + "。"
                            } else {
                                ""
                            }
                            submitting.copy(
                                showRecover = false,
                                mode = AccountAuthMode.LOGIN,
                                passwordInput = "",
                                recoverOldPasswordInput = "",
                                recoverEmailCodeInput = "",
                                recoverEmailCodeNotice = null,
                                recoverNewPasswordInput = "",
                                recoverConfirmPasswordInput = "",
                                submitState = AccountSubmitUiState.Success(
                                    L10n.tp(L10n.t("账号找回成功（"), (scorePart)) +
                                        "${confidenceLabel}）。" +
                                        factorPart +
                                        L10n.t("请用新密码登录。"),
                                ),
                            )
                        }
                        is RecoverAccountResult.Failed -> submitting.copy(
                            submitCooldownSeconds =
                                (result.retryAfterSeconds ?: 0)
                                    .coerceIn(0, 3600),
                            submitState = AccountSubmitUiState.Failed(
                                result.message,
                            ),
                        )
                    }
                }
            }

            override fun onGuestEnter() {
                // 游客进入：只写本机标记并回调门控，不创建账号、
                // 不发送任何注册信息、不上传任何数据。
                guestModeStore.setGuest()
                if (onGuestEnter != null) {
                    onGuestEnter()
                } else {
                    // 无门控回调（如主界面内打开账号页）：返回上一页，
                    // 游客标记已落本机，门控下次判定生效。
                    onBack()
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (!serverConfigured) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colors.error.copy(alpha = 0.12f))
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Text(
                    text = L10n.t("服务器地址还没配置好，暂时不能注册/登录。") +
                        L10n.t("账号只会注册在自己的服务器上，不会发到其他地方。"),
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colors.error,
                    ),
                )
            }
        }
        AccountAuthScreen(
            state = state,
            actions = actions,
            modifier = Modifier.weight(1f),
        )
    }
}
