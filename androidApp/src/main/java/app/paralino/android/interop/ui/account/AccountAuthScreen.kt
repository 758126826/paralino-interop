package app.paralino.android.interop.ui.account

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.account.AccountClient
import app.paralino.android.interop.account.AccountIdentifierType
import app.paralino.android.interop.ui.ContactWechatLink
import app.paralino.android.interop.ui.InteropErrorBanner
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 自有账号登录注册页（第十五阶段 B 组）。
 *
 * 默认邮箱页签（邮箱优先），可切换手机号页签；
 * 邮箱注册在邮箱框下加必填 6 位验证码行（获取验证码 + 60 秒倒计时），
 * 手机号注册明示不需要验证码，邮箱登录不显示验证码；
 * 登录 / 注册切换，注册可选填邀请码（ML 开头，页面明示只用于
 * 付费减免、与设备绑定无关）。中文界面，沿用互通模块主题与组件
 * （Material2 + AppColors、InteropPrimaryButton / InteropErrorBanner），
 * 触控目标 ≥48dp、深浅主题、大字体下整页可滚动不截断。
 *
 * 无状态 Composable：状态经 [AccountAuthUiState] 下发（上层用
 * account/AccountClient 对接 relay），动作经 [AccountAuthActions] 上报；
 * 只有密码可见切换是本页本地状态。密码不写日志，提交后上层
 * 清空密码输入；只有勾选「记住密码」时上层才用 Android
 * Keystore 加密保存密码供退出后自动填入，文案如实说明
 * （见 AccountUiModels）。
 *
 * 原 Appwrite 登录保留代码、界面默认走自有账号，切换点见
 * account/ACCOUNT.md；本页不引用 Appwrite 任何类型。
 *
 * 账号找回（第六十七阶段）：登录模式「忘记密码 / 账号找回」
 * 按钮同页切换到 [AccountRecoverScreen]（showRecover 布尔，
 * 不新增 mode）；多因素评分说明、旧密码/绑定邮箱验证码可选、
 * 常用设备与常用网络自动验证，成功切回登录预填账号。
 */
@Composable
fun AccountAuthScreen(
    state: AccountAuthUiState,
    actions: AccountAuthActions,
    modifier: Modifier = Modifier,
) {
    if (state.showRecover) {
        AccountRecoverScreen(state = state, actions = actions, modifier = modifier)
        return
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            // 标题不被状态栏压住（第二十阶段真机证据）。
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .clickable(onClick = actions::onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                    contentDescription = L10n.t("返回"),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.isRegister) L10n.t("注册账号") else L10n.t("登录账号"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.t("邮箱或手机号 + 密码 · 登录后绑定与邀请自动关联"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // 登录 / 注册切换（分段控件，整段 ≥48dp）
        AccountSegmentedControl(
            options = AccountAuthMode.entries.map { it.label },
            selectedIndex = state.mode.ordinal,
            enabled = !state.isSubmitting,
            onSelect = { actions.onModeChange(AccountAuthMode.entries[it]) },
        )

        Spacer(Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colors.surface)
                .padding(20.dp),
        ) {
            // 邮箱 / 手机号页签（邮箱优先，默认选中邮箱）
            AccountSegmentedControl(
                options = listOf(
                    AccountIdentifierType.EMAIL.label,
                    AccountIdentifierType.PHONE.label,
                ),
                selectedIndex = if (
                    state.identifierType == AccountIdentifierType.EMAIL
                ) {
                    0
                } else {
                    1
                },
                enabled = !state.isSubmitting,
                onSelect = {
                    actions.onIdentifierTypeChange(
                        if (it == 0) {
                            AccountIdentifierType.EMAIL
                        } else {
                            AccountIdentifierType.PHONE
                        },
                    )
                },
            )

            Spacer(Modifier.height(16.dp))

            when (state.identifierType) {
                AccountIdentifierType.PHONE -> AccountTextField(
                    value = state.phoneInput,
                    onValueChange = {
                        actions.onPhoneInputChange(sanitizeAccountPhoneInput(it))
                    },
                    label = L10n.t("手机号"),
                    placeholder = L10n.t("11 位手机号"),
                    icon = CoreAppIcons.PhoneAndroid.asPainterResource(),
                    keyboardType = KeyboardType.Phone,
                    enabled = !state.isSubmitting,
                )
                AccountIdentifierType.EMAIL -> AccountTextField(
                    value = state.emailInput,
                    onValueChange = {
                        actions.onEmailInputChange(sanitizeAccountEmailInput(it))
                    },
                    label = L10n.t("邮箱"),
                    placeholder = L10n.t("例如 name@example.com"),
                    icon = CoreAppIcons.Email.asPainterResource(),
                    keyboardType = KeyboardType.Email,
                    enabled = !state.isSubmitting,
                )
            }
            if (state.identifierInput.isNotEmpty() && !state.identifierValid) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    when (state.identifierType) {
                        AccountIdentifierType.PHONE -> L10n.t("请填写 11 位手机号（1 开头）。")
                        AccountIdentifierType.EMAIL -> L10n.t("邮箱格式不对，请检查 @ 和域名。")
                    },
                )
            }

            if (state.needsEmailCode) {
                Spacer(Modifier.height(14.dp))
                AccountEmailCodeRow(
                    value = state.emailCodeInput,
                    onValueChange = actions::onEmailCodeInputChange,
                    sending = state.emailCodeSending,
                    countdownSeconds = state.emailCodeCountdownSeconds,
                    sendEnabled = state.canSendEmailCode,
                    inputEnabled = !state.isSubmitting,
                    showFormatHint = state.emailCodeInput.isNotEmpty() &&
                        !state.emailCodeValid,
                    onSend = actions::onSendEmailCode,
                )
                state.emailCodeNotice?.let { notice ->
                    Spacer(Modifier.height(8.dp))
                    AccountFieldHint(notice)
                }
            } else if (state.isRegister &&
                state.identifierType == AccountIdentifierType.PHONE
            ) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(L10n.t("手机号注册不需要验证码，设置密码即可注册。"))
            }

            Spacer(Modifier.height(14.dp))
            AccountPasswordField(state = state, actions = actions)
            if (state.isRegister) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    L10n.tp(L10n.t("密码至少 "), (AccountClient.MIN_PASSWORD_LENGTH), L10n.t(" 位，")) +
                        L10n.t("请不要和其它网站用同一个密码。"),
                )
            }

            if (state.isRegister) {
                Spacer(Modifier.height(14.dp))
                AccountTextField(
                    value = state.inviteCodeInput,
                    onValueChange = {
                        actions.onInviteCodeInputChange(sanitizeInviteCodeInput(it))
                    },
                    label = L10n.t("邀请码（可选填）"),
                    placeholder = L10n.t("ML 开头，没有可留空"),
                    icon = CoreAppIcons.PersonAdd.asPainterResource(),
                    keyboardType = KeyboardType.Ascii,
                    enabled = !state.isSubmitting,
                )
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    L10n.t("邀请码只用于付费减免（邀请一人减 ¥2），与设备绑定无关；") +
                        L10n.t("绑定对方设备不用邀请码，登录后输入对方手机号、") +
                        L10n.t("对方确认后绑定。邀请码绑定后不能更改。"),
                )
                if (state.inviteCodeInput.isNotBlank() && !state.inviteCodeValid) {
                    Spacer(Modifier.height(8.dp))
                    AccountFieldHint(L10n.t("邀请码以 ML 开头，请核对好友发你的码，或清空后注册。"))
                }
            }

            // 记住账号（任务 D）：勾选加密保存账号标识，下次自动
            // 填入/自动登录；取消勾选立即清除（连带记住密码）。
            Spacer(Modifier.height(10.dp))
            RememberCheckboxRow(
                title = L10n.t("记住账号"),
                subtitle = L10n.t("记住手机号/邮箱，下次自动登录，更新软件也") +
                    L10n.t("不用重新登录。取消勾选立即清除。"),
                checked = state.rememberAccount,
                enabled = !state.isSubmitting,
                onCheckedChange = actions::onRememberAccountChange,
            )
            // 记住密码（任务 A）：勾选才用 Android Keystore 加密
            // 保存密码，退出后自动填入；取消勾选立即清除已存密码。
            // 文案如实说明加密保存，不说「不存密码」。
            RememberCheckboxRow(
                title = L10n.t("记住密码"),
                subtitle = L10n.t("勾选后密码用系统密钥库加密保存在本机") +
                    L10n.t("（不存明文），退出登录后自动填入；取消勾选立即") +
                    L10n.t("清除。勾选记住密码会自动勾选记住账号。"),
                checked = state.rememberPassword,
                enabled = !state.isSubmitting,
                onCheckedChange = actions::onRememberPasswordChange,
            )

            when (val submit = state.submitState) {
                is AccountSubmitUiState.Failed -> {
                    Spacer(Modifier.height(14.dp))
                    InteropErrorBanner(text = submit.message)
                }
                is AccountSubmitUiState.Success -> {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = CoreAppIcons.CheckCircle.asPainterResource(),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = interopAccentContent(),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = submit.message,
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 19.sp,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                AccountSubmitUiState.Submitting -> {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = interopAccentContent(),
                            strokeWidth = 2.5.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (state.isRegister) L10n.t("正在注册…") else L10n.t("正在登录…"),
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
                AccountSubmitUiState.Idle -> Unit
            }

            Spacer(Modifier.height(18.dp))
            InteropPrimaryButton(
                text = when {
                    state.submitCooldownSeconds > 0 ->
                        L10n.tp(L10n.t("请等 "), (state.submitCooldownSeconds), L10n.t(" 秒后再试"))
                    state.isRegister -> L10n.t("注册并登录")
                    else -> L10n.t("登录")
                },
                onClick = actions::onSubmit,
                enabled = state.canSubmit,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (state.isRegister) L10n.t("已经有账号？") else L10n.t("还没有账号？"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
                TextButton(
                    onClick = {
                        actions.onModeChange(
                            if (state.isRegister) {
                                AccountAuthMode.LOGIN
                            } else {
                                AccountAuthMode.REGISTER
                            },
                        )
                    },
                    enabled = !state.isSubmitting,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = if (state.isRegister) L10n.t("去登录") else L10n.t("去注册"),
                        style = MaterialTheme.typography.button.copy(
                            fontWeight = FontWeight.Bold,
                            color = interopAccentContent(),
                        ),
                    )
                }
            }
            if (!state.isRegister) {
                Spacer(Modifier.height(6.dp))
                // 账号找回入口（第六十七阶段）：整行 ≥48dp，白玉底嫩粉描边。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(AppColors.accent.copy(alpha = 0.12f))
                        .border(
                            1.dp,
                            AppColors.accent.copy(alpha = 0.5f),
                            RoundedCornerShape(14.dp),
                        )
                        .clickable(enabled = !state.isSubmitting) {
                            actions.onOpenRecover()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = L10n.t("忘记密码 / 账号找回"),
                        style = MaterialTheme.typography.button.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = interopAccentContent(),
                        ),
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    L10n.t("忘记密码点「账号找回」：填完整账号，再加上旧密码、") +
                        L10n.t("绑定邮箱验证码、常用设备、常用网络等信息，满 60 分") +
                        L10n.t("且至少两项通过就能重置；信息越完整把握越高。") +
                        L10n.t("不要把密码发给任何人。"),
                )
            }
        }

        // 联系作者：登录态下在表单卡下方放可点击联系行，点 JL39023 才弹窗二维码（注册态不展示，避免堆叠）
        if (!state.isRegister) {
            Spacer(Modifier.height(8.dp))
            ContactWechatLink()
        }

        Spacer(Modifier.height(16.dp))

        // 游客进入（第二十二阶段）：白玉底 + 嫩粉描边，按钮 ≥48dp。
        // 只写本机游客标记进主界面游客版，不创建账号、不上传任何信息。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colors.surface)
                .border(
                    1.dp,
                    AppColors.accent.copy(alpha = 0.45f),
                    RoundedCornerShape(20.dp),
                )
                .padding(20.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppColors.accent.copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        AppColors.accent.copy(alpha = 0.55f),
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(enabled = !state.isSubmitting) {
                        actions.onGuestEnter()
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("游客进入"),
                    style = MaterialTheme.typography.button.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = interopAccentContent(),
                    ),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = L10n.t("游客可浏览地图与功能介绍，不用注册、不会上传任何信息。") +
                    L10n.t("绑定对方设备、邀请好友、付费开通和互通请求需要先注册/登录。"),
                style = MaterialTheme.typography.body2.copy(
                    lineHeight = 20.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                ),
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
                .border(
                    1.dp,
                    AppColors.accent.copy(alpha = 0.35f),
                    RoundedCornerShape(16.dp),
                )
                .padding(16.dp),
        ) {
            Icon(
                painter = CoreAppIcons.ShieldLock.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = L10n.t("密码只通过加密连接（https）发送，服务器只保存密码的") +
                    L10n.t("加密指纹、不保存明文；本机只在勾选「记住密码」时用") +
                    L10n.t("系统密钥库加密保存密码，未勾选不保存，取消勾选立即") +
                    L10n.t("清除。登录令牌加密保存在本机。登录只是确认身份，不") +
                    L10n.t("自动开通任何互通授权；第一次申请时对方弹窗授权、同意一次开通全部功能，之后申请直接进入，不再逐项弹窗。"),
                style = MaterialTheme.typography.body2.copy(
                    lineHeight = 20.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                ),
            )
        }
    }
}

/**
 * 账号找回界面（第六十七阶段）：与登录同页切换（showRecover）。
 * 顶部说明多因素确定性评分（满 60 且至少两项通过，信息越完整
 * 把握越高，不承诺概率数字）；账号复用登录页签与输入，旧密码、
 * 绑定邮箱 + 验证码可选（成对），新密码 + 确认必填；常用设备
 * 与常用网络自动验证不用填。失败通用文案不提示哪项不对，
 * 429 倒计时禁用；仍找不回联系 JL39023（可点击行）。
 * 密码与验证码只在输入框状态，不落盘不记日志。
 */
@Composable
private fun AccountRecoverScreen(
    state: AccountAuthUiState,
    actions: AccountAuthActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .clickable(enabled = !state.isSubmitting) {
                        actions.onCloseRecover()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                    contentDescription = L10n.t("返回登录"),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("账号找回"),
                    style = MaterialTheme.typography.h6.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.t("忘记密码时，用你能证明的信息重置新密码"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colors.surface)
                .border(
                    1.dp,
                    AppColors.accent.copy(alpha = 0.35f),
                    RoundedCornerShape(20.dp),
                )
                .padding(20.dp),
        ) {
            Text(
                text = L10n.t("怎么找回：系统按你能证明的信息打分，满 60 分、") +
                    L10n.t("且至少两项通过，才能重置密码。这不是抽奖，信息") +
                    L10n.t("越完整把握越高。"),
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 20.sp,
                ),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("· 完整账号（手机号/邮箱填对）：5 分\n") +
                    L10n.t("· 以前用过的旧密码：35 分\n") +
                    L10n.t("· 绑定邮箱验证码：40 分\n") +
                    L10n.t("· 常用设备：本机是已登记设备 40 分，曾用设备 ") +
                    L10n.t("20 分（自动验证，不用填）\n") +
                    L10n.t("· 常用网络：当前网络是常用网络 20 分") +
                    L10n.t("（自动验证，不用填）"),
                style = MaterialTheme.typography.body2.copy(
                    lineHeight = 20.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                ),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("尽量用以前登录过的这台手机、在家里常用网络操作。") +
                    L10n.t("旧密码和邮箱验证码可以都不填，只靠常用设备 + ") +
                    L10n.t("常用网络也可能够分，但填了把握更高。为防盗号，") +
                    L10n.t("失败时不会提示哪一项不对。仍找不回请联系作者 ") +
                    L10n.t("JL39023，不要把密码发给任何人。"),
                style = MaterialTheme.typography.body2.copy(
                    lineHeight = 20.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                ),
            )
        }

        Spacer(Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colors.surface)
                .padding(20.dp),
        ) {
            AccountSegmentedControl(
                options = listOf(
                    AccountIdentifierType.EMAIL.label,
                    AccountIdentifierType.PHONE.label,
                ),
                selectedIndex = if (
                    state.identifierType == AccountIdentifierType.EMAIL
                ) {
                    0
                } else {
                    1
                },
                enabled = !state.isSubmitting,
                onSelect = {
                    actions.onIdentifierTypeChange(
                        if (it == 0) {
                            AccountIdentifierType.EMAIL
                        } else {
                            AccountIdentifierType.PHONE
                        },
                    )
                },
            )

            Spacer(Modifier.height(16.dp))

            when (state.identifierType) {
                AccountIdentifierType.PHONE -> AccountTextField(
                    value = state.phoneInput,
                    onValueChange = {
                        actions.onPhoneInputChange(sanitizeAccountPhoneInput(it))
                    },
                    label = L10n.t("手机号（完整账号）"),
                    placeholder = L10n.t("注册时用的 11 位手机号"),
                    icon = CoreAppIcons.PhoneAndroid.asPainterResource(),
                    keyboardType = KeyboardType.Phone,
                    enabled = !state.isSubmitting,
                )
                AccountIdentifierType.EMAIL -> AccountTextField(
                    value = state.emailInput,
                    onValueChange = {
                        actions.onEmailInputChange(sanitizeAccountEmailInput(it))
                    },
                    label = L10n.t("邮箱（完整账号）"),
                    placeholder = L10n.t("注册时用的邮箱"),
                    icon = CoreAppIcons.Email.asPainterResource(),
                    keyboardType = KeyboardType.Email,
                    enabled = !state.isSubmitting,
                )
            }
            if (state.identifierInput.isNotEmpty() && !state.identifierValid) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    when (state.identifierType) {
                        AccountIdentifierType.PHONE ->
                            L10n.t("请填写完整的 11 位手机号（1 开头）。")
                        AccountIdentifierType.EMAIL ->
                            L10n.t("邮箱格式不对，请检查 @ 和域名。")
                    },
                )
            }

            Spacer(Modifier.height(14.dp))
            AccountPasswordInput(
                value = state.recoverOldPasswordInput,
                onValueChange = actions::onRecoverOldPasswordInputChange,
                label = L10n.t("旧密码（可选）"),
                placeholder = L10n.t("以前用过的密码，想不起来可留空"),
                enabled = !state.isSubmitting,
            )
            Spacer(Modifier.height(8.dp))
            AccountFieldHint(L10n.t("填你以前在这个账号用过的密码，填对加 35 分；不确定也可留空靠其它信息。"))

            Spacer(Modifier.height(14.dp))
            AccountTextField(
                value = state.recoverBoundEmailInput,
                onValueChange = {
                    actions.onRecoverBoundEmailInputChange(
                        sanitizeAccountEmailInput(it),
                    )
                },
                label = L10n.t("绑定邮箱（可选）"),
                placeholder = L10n.t("注册/绑定时用的邮箱，没有可留空"),
                icon = CoreAppIcons.Email.asPainterResource(),
                keyboardType = KeyboardType.Email,
                enabled = !state.isSubmitting,
            )
            Spacer(Modifier.height(8.dp))
            AccountFieldHint(
                L10n.t("手机号账号如果绑过邮箱也能填；邮箱验证码填对加 40 分。") +
                    L10n.t("填了绑定邮箱就要填验证码，两项都不填也可以提交。"),
            )
            if (state.recoverBoundEmailInput.isNotBlank() &&
                !state.recoverBoundEmailValid
            ) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(L10n.t("绑定邮箱格式不对，请检查 @ 和域名，或清空后靠其它信息找回。"))
            }
            if (state.recoverBoundEmailInput.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                AccountEmailCodeRow(
                    value = state.recoverEmailCodeInput,
                    onValueChange = actions::onRecoverEmailCodeInputChange,
                    sending = state.recoverEmailCodeSending,
                    countdownSeconds = state.recoverEmailCodeCountdownSeconds,
                    sendEnabled = state.canSendRecoverEmailCode,
                    inputEnabled = !state.isSubmitting,
                    showFormatHint = state.recoverEmailCodeInput.isNotEmpty() &&
                        !AccountClient.isValidEmailCode(
                            state.recoverEmailCodeInput,
                        ),
                    onSend = actions::onSendRecoverEmailCode,
                )
                state.recoverEmailCodeNotice?.let { notice ->
                    Spacer(Modifier.height(8.dp))
                    AccountFieldHint(notice)
                }
            }

            Spacer(Modifier.height(14.dp))
            AccountPasswordInput(
                value = state.recoverNewPasswordInput,
                onValueChange = actions::onRecoverNewPasswordInputChange,
                label = L10n.t("新密码"),
                placeholder = L10n.tp(L10n.t("至少 "), (AccountClient.MIN_PASSWORD_LENGTH), L10n.t(" 位")),
                enabled = !state.isSubmitting,
            )
            if (state.recoverNewPasswordInput.isNotEmpty() &&
                AccountClient.validateNewPassword(
                    state.recoverNewPasswordInput,
                ) != null
            ) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    L10n.tp(L10n.t("新密码至少 "), (AccountClient.MIN_PASSWORD_LENGTH), L10n.t(" 位，")) +
                        L10n.t("请不要和其它网站用同一个密码。"),
                )
            }

            Spacer(Modifier.height(14.dp))
            AccountPasswordInput(
                value = state.recoverConfirmPasswordInput,
                onValueChange = actions::onRecoverConfirmPasswordInputChange,
                label = L10n.t("确认新密码"),
                placeholder = L10n.t("再输入一遍新密码"),
                enabled = !state.isSubmitting,
                onDone = {
                    if (state.canSubmitRecover) actions.onSubmitRecover()
                },
            )
            if (state.recoverConfirmPasswordInput.isNotEmpty() &&
                state.recoverConfirmPasswordInput !=
                state.recoverNewPasswordInput
            ) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(L10n.t("两次输入的新密码不一致，请重新输入。"))
            }

            when (val submit = state.submitState) {
                is AccountSubmitUiState.Failed -> {
                    Spacer(Modifier.height(14.dp))
                    InteropErrorBanner(text = submit.message)
                }
                is AccountSubmitUiState.Success -> {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = CoreAppIcons.CheckCircle
                                .asPainterResource(),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = interopAccentContent(),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = submit.message,
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 19.sp,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                AccountSubmitUiState.Submitting -> {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = interopAccentContent(),
                            strokeWidth = 2.5.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = L10n.t("正在验证找回信息…"),
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
                AccountSubmitUiState.Idle -> Unit
            }

            Spacer(Modifier.height(18.dp))
            InteropPrimaryButton(
                text = when {
                    state.submitCooldownSeconds > 0 ->
                        L10n.tp(L10n.t("请等 "), (state.submitCooldownSeconds), L10n.t(" 秒后再试"))
                    else -> L10n.t("重置密码并找回账号")
                },
                onClick = actions::onSubmitRecover,
                enabled = state.canSubmitRecover,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = L10n.t("想起密码了？"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
                TextButton(
                    onClick = actions::onCloseRecover,
                    enabled = !state.isSubmitting,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = L10n.t("返回登录"),
                        style = MaterialTheme.typography.button.copy(
                            fontWeight = FontWeight.Bold,
                            color = interopAccentContent(),
                        ),
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        ContactWechatLink()

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
                .border(
                    1.dp,
                    AppColors.accent.copy(alpha = 0.35f),
                    RoundedCornerShape(16.dp),
                )
                .padding(16.dp),
        ) {
            Icon(
                painter = CoreAppIcons.ShieldLock.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = L10n.t("找回时填的旧密码、新密码和验证码只通过加密连接") +
                    L10n.t("（https）发送，不保存在本机；本机设备与当前网络") +
                    L10n.t("只用于确认是不是常用设备、常用网络。找回成功后") +
                    L10n.t("请用新密码重新登录，旧密码随即失效。"),
                style = MaterialTheme.typography.body2.copy(
                    lineHeight = 20.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                ),
            )
        }
    }
}

/**
 * 「记住账号 / 记住密码」勾选行：整行可点（≥48dp），勾选框与
 * 整行点击走同一回调；说明文案如实写清存什么、怎么存、取消
 * 勾选立即清除。
 */
@Composable
private fun RememberCheckboxRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = CheckboxDefaults.colors(
                checkedColor = interopAccentContent(),
            ),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.body1.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    lineHeight = 18.sp,
                ),
            )
        }
    }
}

/** 分段控件（登录/注册、手机号/邮箱共用）：每段 ≥48dp，选中段 accent 底。 */
@Composable
private fun AccountSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(percent = 50))
            .background(MaterialTheme.colors.onSurface.copy(alpha = 0.07f))
            .padding(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(
                        if (selected) {
                            if (MaterialTheme.colors.isLight) {
                                AppColors.accentDark
                            } else {
                                AppColors.accent
                            }
                        } else {
                            MaterialTheme.colors.surface.copy(alpha = 0f)
                        },
                    )
                    .clickable(enabled = enabled) { onSelect(index) }
                    .semantics {
                        role = Role.Tab
                        this.selected = selected
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.button.copy(
                        fontWeight = FontWeight.Bold,
                        color = if (selected) {
                            androidx.compose.ui.graphics.Color.White
                        } else {
                            MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AccountTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    icon: Painter,
    keyboardType: KeyboardType,
    enabled: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        enabled = enabled,
        singleLine = true,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        leadingIcon = {
            Icon(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            )
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = ImeAction.Next,
        ),
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.outlinedTextFieldColors(
            focusedBorderColor = interopAccentContent(),
            focusedLabelColor = interopAccentContent(),
            cursorColor = interopAccentContent(),
        ),
        textStyle = MaterialTheme.typography.subtitle1.copy(
            fontWeight = FontWeight.SemiBold,
        ),
    )
}

/**
 * 邮箱验证码行（注册必填 / 找回绑定邮箱共用）：6 位数字输入框 +
 * 「获取验证码」按钮。倒计时中禁用显示「xx秒后重发」，发送中
 * 禁用。触控 ≥48dp，嫩粉白玉主题色沿用 interopAccentContent /
 * AppColors.accent。[showFormatHint] 为输入非空且格式不对时
 * 在行下提示。
 */
@Composable
private fun AccountEmailCodeRow(
    value: String,
    onValueChange: (String) -> Unit,
    sending: Boolean,
    countdownSeconds: Int,
    sendEnabled: Boolean,
    inputEnabled: Boolean,
    showFormatHint: Boolean,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { onValueChange(sanitizeEmailCodeInput(it)) },
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            enabled = inputEnabled,
            singleLine = true,
            label = { Text(L10n.t("邮箱验证码")) },
            placeholder = { Text(L10n.t("邮箱收到的 6 位数字")) },
            leadingIcon = {
                Icon(
                    painter = CoreAppIcons.Email.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Next,
            ),
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                focusedBorderColor = interopAccentContent(),
                focusedLabelColor = interopAccentContent(),
                cursorColor = interopAccentContent(),
            ),
            textStyle = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.SemiBold,
            ),
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (sendEnabled) {
                        AppColors.accent.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.07f)
                    },
                )
                .border(
                    1.dp,
                    if (sendEnabled) {
                        AppColors.accent.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.14f)
                    },
                    RoundedCornerShape(14.dp),
                )
                .clickable(enabled = sendEnabled) { onSend() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (sending) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = interopAccentContent(),
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = L10n.t("发送中…"),
                        style = MaterialTheme.typography.button.copy(
                            fontWeight = FontWeight.Bold,
                            color = interopAccentContent(),
                        ),
                        maxLines = 1,
                    )
                }
            } else {
                Text(
                    text = when {
                        countdownSeconds > 0 -> L10n.tp((countdownSeconds), L10n.t("秒后重发"))
                        else -> L10n.t("获取验证码")
                    },
                    style = MaterialTheme.typography.button.copy(
                        fontWeight = FontWeight.Bold,
                        color = if (sendEnabled) {
                            interopAccentContent()
                        } else {
                            MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (showFormatHint) {
        Spacer(Modifier.height(8.dp))
        AccountFieldHint(L10n.t("请填写邮箱收到的 6 位验证码；没收到看垃圾邮件箱，或等倒计时结束重发。"))
    }
}

@Composable
private fun AccountPasswordField(
    state: AccountAuthUiState,
    actions: AccountAuthActions,
) {
    AccountPasswordInput(
        value = state.passwordInput,
        onValueChange = actions::onPasswordInputChange,
        label = L10n.t("密码"),
        placeholder = if (state.isRegister) {
            L10n.tp(L10n.t("至少 "), (AccountClient.MIN_PASSWORD_LENGTH), L10n.t(" 位"))
        } else {
            L10n.t("请输入密码")
        },
        enabled = !state.isSubmitting,
        onDone = { if (state.canSubmit) actions.onSubmit() },
    )
}

/** 密码输入框（登录/注册/找回共用）：掩码展示，眼睛按钮 48dp。 */
@Composable
private fun AccountPasswordInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    enabled: Boolean,
    onDone: (() -> Unit)? = null,
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        enabled = enabled,
        singleLine = true,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        leadingIcon = {
            Icon(
                painter = CoreAppIcons.Lock.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            )
        },
        trailingIcon = {
            IconButton(
                onClick = { visible = !visible },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painter = if (visible) {
                        CoreAppIcons.VisibilityOff.asPainterResource()
                    } else {
                        CoreAppIcons.Visibility.asPainterResource()
                    },
                    contentDescription = if (visible) L10n.t("隐藏密码") else L10n.t("显示密码"),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                )
            }
        },
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next,
        ),
        keyboardActions = KeyboardActions(
            onDone = { onDone?.invoke() },
        ),
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.outlinedTextFieldColors(
            focusedBorderColor = interopAccentContent(),
            focusedLabelColor = interopAccentContent(),
            cursorColor = interopAccentContent(),
        ),
        textStyle = MaterialTheme.typography.subtitle1.copy(
            fontWeight = FontWeight.SemiBold,
        ),
    )
}

@Composable
private fun AccountFieldHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.body2.copy(
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
        ),
    )
}

private val previewAccountActions = object : AccountAuthActions {
    override fun onBack() = Unit
    override fun onModeChange(mode: AccountAuthMode) = Unit
    override fun onIdentifierTypeChange(type: AccountIdentifierType) = Unit
    override fun onPhoneInputChange(raw: String) = Unit
    override fun onEmailInputChange(raw: String) = Unit
    override fun onPasswordInputChange(raw: String) = Unit
    override fun onInviteCodeInputChange(raw: String) = Unit
    override fun onEmailCodeInputChange(raw: String) = Unit
    override fun onRememberAccountChange(remember: Boolean) = Unit
    override fun onRememberPasswordChange(remember: Boolean) = Unit
    override fun onSendEmailCode() = Unit
    override fun onSubmit() = Unit
    override fun onGuestEnter() = Unit
    override fun onOpenRecover() = Unit
    override fun onCloseRecover() = Unit
    override fun onRecoverOldPasswordInputChange(raw: String) = Unit
    override fun onRecoverBoundEmailInputChange(raw: String) = Unit
    override fun onRecoverEmailCodeInputChange(raw: String) = Unit
    override fun onRecoverNewPasswordInputChange(raw: String) = Unit
    override fun onRecoverConfirmPasswordInputChange(raw: String) = Unit
    override fun onSendRecoverEmailCode() = Unit
    override fun onSubmitRecover() = Unit
}

@Preview(name = L10n.t("登录 · 手机号浅色"), showBackground = true, heightDp = 900)
@Composable
private fun AccountLoginPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            AccountAuthScreen(
                state = AccountAuthUiState(phoneInput = "13800001234"),
                actions = previewAccountActions,
            )
        }
    }
}

@Preview(
    name = L10n.t("注册 · 邮箱深色大字体"),
    showBackground = true,
    heightDp = 1100,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    fontScale = 1.5f,
)
@Composable
private fun AccountRegisterPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            AccountAuthScreen(
                state = AccountAuthUiState(
                    mode = AccountAuthMode.REGISTER,
                    identifierType = AccountIdentifierType.EMAIL,
                    emailInput = "name@example.com",
                    emailCodeInput = "123456",
                    emailCodeCountdownSeconds = 42,
                    emailCodeNotice = L10n.t("验证码已发到邮箱，10分钟内有效，没收到看垃圾邮件箱"),
                    inviteCodeInput = "ML123456",
                ),
                actions = previewAccountActions,
            )
        }
    }
}

@Preview(name = L10n.t("账号找回 · 浅色"), showBackground = true, heightDp = 1400)
@Composable
private fun AccountRecoverPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            AccountAuthScreen(
                state = AccountAuthUiState(
                    showRecover = true,
                    identifierType = AccountIdentifierType.PHONE,
                    phoneInput = "13800001234",
                    recoverBoundEmailInput = "name@example.com",
                ),
                actions = previewAccountActions,
            )
        }
    }
}
