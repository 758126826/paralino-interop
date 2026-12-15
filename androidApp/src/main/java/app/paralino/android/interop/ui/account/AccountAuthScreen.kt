package app.paralino.android.interop.ui.account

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
 */
@Composable
fun AccountAuthScreen(
    state: AccountAuthUiState,
    actions: AccountAuthActions,
    modifier: Modifier = Modifier,
) {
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
                    contentDescription = "返回",
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.isRegister) "注册账号" else "登录账号",
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "邮箱或手机号 + 密码 · 登录后绑定与邀请自动关联",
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
                    label = "手机号",
                    placeholder = "11 位手机号",
                    icon = CoreAppIcons.PhoneAndroid.asPainterResource(),
                    keyboardType = KeyboardType.Phone,
                    enabled = !state.isSubmitting,
                )
                AccountIdentifierType.EMAIL -> AccountTextField(
                    value = state.emailInput,
                    onValueChange = {
                        actions.onEmailInputChange(sanitizeAccountEmailInput(it))
                    },
                    label = "邮箱",
                    placeholder = "例如 name@example.com",
                    icon = CoreAppIcons.Email.asPainterResource(),
                    keyboardType = KeyboardType.Email,
                    enabled = !state.isSubmitting,
                )
            }
            if (state.identifierInput.isNotEmpty() && !state.identifierValid) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    when (state.identifierType) {
                        AccountIdentifierType.PHONE -> "请填写 11 位手机号（1 开头）。"
                        AccountIdentifierType.EMAIL -> "邮箱格式不对，请检查 @ 和域名。"
                    },
                )
            }

            if (state.needsEmailCode) {
                Spacer(Modifier.height(14.dp))
                AccountEmailCodeRow(state = state, actions = actions)
                state.emailCodeNotice?.let { notice ->
                    Spacer(Modifier.height(8.dp))
                    AccountFieldHint(notice)
                }
            } else if (state.isRegister &&
                state.identifierType == AccountIdentifierType.PHONE
            ) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint("手机号注册不需要验证码，设置密码即可注册。")
            }

            Spacer(Modifier.height(14.dp))
            AccountPasswordField(state = state, actions = actions)
            if (state.isRegister) {
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    "密码至少 ${AccountClient.MIN_PASSWORD_LENGTH} 位，" +
                        "请不要和其它网站用同一个密码。",
                )
            }

            if (state.isRegister) {
                Spacer(Modifier.height(14.dp))
                AccountTextField(
                    value = state.inviteCodeInput,
                    onValueChange = {
                        actions.onInviteCodeInputChange(sanitizeInviteCodeInput(it))
                    },
                    label = "邀请码（可选填）",
                    placeholder = "ML 开头，没有可留空",
                    icon = CoreAppIcons.PersonAdd.asPainterResource(),
                    keyboardType = KeyboardType.Ascii,
                    enabled = !state.isSubmitting,
                )
                Spacer(Modifier.height(8.dp))
                AccountFieldHint(
                    "邀请码只用于付费减免（邀请一人减 ¥2），与设备绑定无关；" +
                        "绑定对方设备不用邀请码，登录后输入对方手机号、" +
                        "对方确认后绑定。邀请码绑定后不能更改。",
                )
                if (state.inviteCodeInput.isNotBlank() && !state.inviteCodeValid) {
                    Spacer(Modifier.height(8.dp))
                    AccountFieldHint("邀请码以 ML 开头，请核对好友发你的码，或清空后注册。")
                }
            }

            // 记住账号（任务 D）：勾选加密保存账号标识，下次自动
            // 填入/自动登录；取消勾选立即清除（连带记住密码）。
            Spacer(Modifier.height(10.dp))
            RememberCheckboxRow(
                title = "记住账号",
                subtitle = "记住手机号/邮箱，下次自动登录，更新软件也" +
                    "不用重新登录。取消勾选立即清除。",
                checked = state.rememberAccount,
                enabled = !state.isSubmitting,
                onCheckedChange = actions::onRememberAccountChange,
            )
            // 记住密码（任务 A）：勾选才用 Android Keystore 加密
            // 保存密码，退出后自动填入；取消勾选立即清除已存密码。
            // 文案如实说明加密保存，不说「不存密码」。
            RememberCheckboxRow(
                title = "记住密码",
                subtitle = "勾选后密码用系统密钥库加密保存在本机" +
                    "（不存明文），退出登录后自动填入；取消勾选立即" +
                    "清除。勾选记住密码会自动勾选记住账号。",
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
                            text = if (state.isRegister) "正在注册…" else "正在登录…",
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
                        "请等 ${state.submitCooldownSeconds} 秒后再试"
                    state.isRegister -> "注册并登录"
                    else -> "登录"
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
                    text = if (state.isRegister) "已经有账号？" else "还没有账号？",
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
                        text = if (state.isRegister) "去登录" else "去注册",
                        style = MaterialTheme.typography.button.copy(
                            fontWeight = FontWeight.Bold,
                            color = interopAccentContent(),
                        ),
                    )
                }
            }
            if (!state.isRegister) {
                AccountFieldHint("忘记密码：邮箱账号可用邮箱验证码重置；手机号账号请联系作者 JL39023。不要把密码发给任何人。")
            }
        }

        // 忘记密码联系作者：登录态下在表单卡下方放可点击联系行，点 JL39023 才弹窗二维码（注册态不展示，避免堆叠）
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
                    text = "游客进入",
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
                text = "游客可浏览地图与功能介绍，不用注册、不会上传任何信息。" +
                    "绑定对方设备、邀请好友、付费开通和互通请求需要先注册/登录。",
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
                text = "密码只通过加密连接（https）发送，服务器只保存密码的" +
                    "加密指纹、不保存明文；本机只在勾选「记住密码」时用" +
                    "系统密钥库加密保存密码，未勾选不保存，取消勾选立即" +
                    "清除。登录令牌加密保存在本机。登录只是确认身份，不" +
                    "自动开通任何互通授权；第一次申请时对方弹窗授权、同意一次开通全部功能，之后申请直接进入，不再逐项弹窗。",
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
 * 邮箱验证码行（仅邮箱注册，必填）：6 位数字输入框 +「获取验证码」
 * 按钮。倒计时中禁用显示「xx秒后重发」，发送中禁用
 * （提示文案由上层经 emailCodeNotice 明示）。触控 ≥48dp，
 * 嫩粉白玉主题色沿用 interopAccentContent / AppColors.accent。
 */
@Composable
private fun AccountEmailCodeRow(
    state: AccountAuthUiState,
    actions: AccountAuthActions,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = state.emailCodeInput,
            onValueChange = {
                actions.onEmailCodeInputChange(sanitizeEmailCodeInput(it))
            },
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            enabled = !state.isSubmitting,
            singleLine = true,
            label = { Text("邮箱验证码") },
            placeholder = { Text("邮箱收到的 6 位数字") },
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
        val sendEnabled = state.canSendEmailCode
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
                .clickable(enabled = sendEnabled) { actions.onSendEmailCode() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (state.emailCodeSending) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = interopAccentContent(),
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "发送中…",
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
                        state.emailCodeCountdownSeconds > 0 ->
                            "${state.emailCodeCountdownSeconds}秒后重发"
                        else -> "获取验证码"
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
    if (state.emailCodeInput.isNotEmpty() && !state.emailCodeValid) {
        Spacer(Modifier.height(8.dp))
        AccountFieldHint("请填写邮箱收到的 6 位验证码；没收到看垃圾邮件箱，或等倒计时结束重发。")
    }
}

@Composable
private fun AccountPasswordField(
    state: AccountAuthUiState,
    actions: AccountAuthActions,
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = state.passwordInput,
        onValueChange = actions::onPasswordInputChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        enabled = !state.isSubmitting,
        singleLine = true,
        label = { Text("密码") },
        placeholder = {
            Text(
                if (state.isRegister) {
                    "至少 ${AccountClient.MIN_PASSWORD_LENGTH} 位"
                } else {
                    "请输入密码"
                },
            )
        },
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
                    contentDescription = if (visible) "隐藏密码" else "显示密码",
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
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(
            onDone = { if (state.canSubmit) actions.onSubmit() },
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
}

@Preview(name = "登录 · 手机号浅色", showBackground = true, heightDp = 900)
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
    name = "注册 · 邮箱深色大字体",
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
                    emailCodeNotice = "验证码已发到邮箱，10分钟内有效，没收到看垃圾邮件箱",
                    inviteCodeInput = "ML123456",
                ),
                actions = previewAccountActions,
            )
        }
    }
}
