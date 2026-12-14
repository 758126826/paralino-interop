package app.paralino.android.interop.ui.account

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
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.account.EmailCodePurpose
import app.paralino.android.interop.account.EmailCodeSendResult
import app.paralino.android.interop.account.AccountIdentifierType
import app.paralino.android.interop.account.GuestModeStore
import app.paralino.android.interop.account.RememberedAccountStore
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
    // 记住账号（任务 D）：加密存账号标识（不存密码），登录页
    // 自动填入；勾选状态与会话 rememberMe 一起决定自动登录。
    val rememberedStore = remember(context) {
        RememberedAccountStore(context.applicationContext)
    }
    val client = remember(sessionStore) {
        ServerConfig.accountClient(sessionStore.authTokenProvider())
    }
    val serverConfigured = ServerConfig.isConfigured

    var state by remember(sessionStore, rememberedStore) {
        val existing = sessionStore.load()
        // 已记住账号自动填入（类型 + 标识），勾选保持选中，
        // 用户只需输密码；没记住过默认勾选、邮箱页签。
        val remembered = rememberedStore.load()
        mutableStateOf(
            AccountAuthUiState(
                identifierType = remembered?.type
                    ?: AccountIdentifierType.EMAIL,
                phoneInput = remembered
                    ?.takeIf { it.type == AccountIdentifierType.PHONE }
                    ?.identifier.orEmpty(),
                emailInput = remembered
                    ?.takeIf { it.type == AccountIdentifierType.EMAIL }
                    ?.identifier.orEmpty(),
                rememberAccount = true,
                submitState = when {
                    !serverConfigured -> AccountSubmitUiState.Failed(
                        "服务器地址还没配置好，暂时不能注册/登录，请等正式版更新。",
                    )
                    existing != null -> AccountSubmitUiState.Success(
                        "已登录：${existing.maskedIdentifier}，可直接返回使用。",
                    )
                    else -> AccountSubmitUiState.Idle
                },
            ),
        )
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

    val actions = remember(client, sessionStore, guestModeStore, rememberedStore, serverConfigured, onGuestEnter) {
        object : AccountAuthActions {
            override fun onBack() = onBack()

            override fun onModeChange(mode: AccountAuthMode) {
                if (mode == state.mode) return
                // 切换登录/注册：清上一模式的错误提示、密码与验证码，
                // 防登录失败文案（如「手机号或密码不正确」）残留到注册页；
                // 邀请码若不是 ML 开头（系统自动填充/剪贴板误填的群组码等）
                // 一并清掉，防注册按钮被无效邀请码禁用。账号标识保留。
                state = state.copy(
                    mode = mode,
                    passwordInput = "",
                    emailCodeInput = "",
                    emailCodeNotice = null,
                    inviteCodeInput = state.inviteCodeInput
                        .takeIf { it.isBlank() || it.startsWith("ML") }
                        .orEmpty(),
                    submitState = AccountSubmitUiState.Idle,
                )
            }

            override fun onIdentifierTypeChange(
                type: app.paralino.android.interop.account.AccountIdentifierType,
            ) {
                state = state.copy(identifierType = type)
            }

            override fun onPhoneInputChange(raw: String) {
                state = state.copy(phoneInput = raw)
            }

            override fun onEmailInputChange(raw: String) {
                // 邮箱改动清旧验证码输入与提示，防把 A 邮箱的码填到 B 邮箱；
                // 倒计时保留（防换邮箱绕过重发间隔）。
                state = if (raw != state.emailInput) {
                    state.copy(
                        emailInput = raw,
                        emailCodeInput = "",
                        emailCodeNotice = null,
                    )
                } else {
                    state.copy(emailInput = raw)
                }
            }

            override fun onRememberAccountChange(remember: Boolean) {
                // 取消勾选立即清除已记住账号，不等提交（任务 D）。
                if (!remember) rememberedStore.clear()
                state = state.copy(rememberAccount = remember)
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
                            "服务器地址还没配置好，暂时不能获取验证码。",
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
                                "验证码已发到邮箱，10分钟内有效，没收到看垃圾邮件箱",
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
                            "服务器地址还没配置好，暂时不能注册/登录，请等正式版更新。",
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
                        )
                    } else {
                        client.login(
                            type = submitting.identifierType,
                            identifier = submitting.identifierInput,
                            password = submitting.passwordInput,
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
                                // 账号标识供下次自动填入（不存密码）；
                                // 未勾选确保旧记录已清除。保存失败
                                // 只影响下次预填，不卡本次登录。
                                if (submitting.rememberAccount) {
                                    rememberedStore.save(
                                        submitting.identifierType,
                                        submitting.identifierInput,
                                    )
                                } else {
                                    rememberedStore.clear()
                                }
                                // 注册/登录成功清除游客标记（第二十二阶段）。
                                guestModeStore.clear()
                                onAuthSuccess?.invoke()
                                val baseMessage = if (submitting.isRegister) {
                                    "注册成功，已登录：${result.session.maskedIdentifier}"
                                } else {
                                    "登录成功：${result.session.maskedIdentifier}"
                                }
                                val emailNotice = if (submitting.isRegister &&
                                    result.session.emailVerified == false
                                ) {
                                    "。邮箱尚未验证"
                                } else {
                                    ""
                                }
                                val degradedNotice = if (saveResult.degraded) {
                                    "。登录状态已用备用方式保存" +
                                        "（诊断码 ${saveResult.diagnosticCode ?: "未知"}）"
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
                                        "登录状态保存失败，请重试" +
                                            "（诊断码 ${saveResult.diagnosticCode ?: "未知"}）。" +
                                            "账号本身不受影响，可稍后重新登录。",
                                    ),
                                )
                            }
                        }
                        is AccountAuthResult.Failed -> submitting.copy(
                            passwordInput = "",
                            submitState = AccountSubmitUiState.Failed(result.message),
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
                    text = "服务器地址还没配置好，暂时不能注册/登录。" +
                        "账号只会注册在自己的服务器上，不会发到其他地方。",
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
