package app.paralino.android.interop.ui.applock

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 设置 / 修改密码（或 PIN）页。
 *
 * 流程状态（本地步骤机，核心判定经回调/回填）：
 * - [CredentialSetupMode.SET_NEW]：输入新凭据 → 再次输入确认 → 保存回调；
 * - [CredentialSetupMode.CHANGE]：先输入旧凭据并回调
 *   [AppLockCredentialCallbacks.onVerifyOldPassword]，接入层校验后把
 *   [oldCredentialVerified] 置 true 才进入输入新凭据（失败填 [oldVerifyError]）；
 *   新凭据不得与旧凭据相同（本地比对，不外传旧明文）。
 * - 两次输入不一致、长度不足：本地即时提示，不提交；
 * - 保存回调 [AppLockCredentialCallbacks.onSavePassword] 后由接入层
 *   哈希存储并导航离开；[isSaving] 期间禁用输入。
 *
 * 强度提示只做 UI 引导（见 evaluatePasswordStrength），核心层仍须做最终校验；
 * 明文不落盘、不打日志、不进 SavedState（本地 remember，离开页面即释放）。
 *
 * @param kind PIN（数字 4–6 位）或密码（至少 6 位）。
 * @param oldCredentialVerified 修改模式下旧凭据是否已验过（接入层回填；
 *   页面离开/保存完成后接入层须重置为 false，避免下次进入跳过验证）。
 */
@Composable
fun SetPasswordScreen(
    mode: CredentialSetupMode,
    kind: PasswordKind,
    callbacks: AppLockCredentialCallbacks,
    modifier: Modifier = Modifier,
    oldCredentialVerified: Boolean = false,
    oldVerifyError: String? = null,
    isSaving: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    var step by remember(mode) {
        mutableStateOf(
            if (mode == CredentialSetupMode.CHANGE) {
                SetPasswordStep.VERIFY_OLD
            } else {
                SetPasswordStep.ENTER_NEW
            },
        )
    }
    var oldInput by remember { mutableStateOf("") }
    var newInput by remember { mutableStateOf("") }
    var confirmInput by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    // 旧凭据验过 → 进入输入新凭据（接入层回填驱动）
    LaunchedEffect(oldCredentialVerified) {
        if (oldCredentialVerified && step == SetPasswordStep.VERIFY_OLD) {
            step = SetPasswordStep.ENTER_NEW
            localError = null
        }
    }
    LaunchedEffect(oldVerifyError) {
        if (oldVerifyError != null) oldInput = ""
    }

    val title = when (step) {
        SetPasswordStep.VERIFY_OLD -> L10n.tp(L10n.t("先验证旧"), (kind.label))
        SetPasswordStep.ENTER_NEW ->
            if (mode == CredentialSetupMode.CHANGE) L10n.tp(L10n.t("设置新"), (kind.label)) else L10n.tp(L10n.t("设置"), (kind.label))
        SetPasswordStep.CONFIRM_NEW -> L10n.t("再输入一次确认")
    }
    val subtitle = when (step) {
        SetPasswordStep.VERIFY_OLD -> L10n.t("修改前先确认是你本人在操作。")
        SetPasswordStep.ENTER_NEW -> if (kind == PasswordKind.PIN) {
            L10n.tp(L10n.t("设置 "), (kind.minLength), "–", (kind.maxLength), L10n.t(" 位数字 PIN，解锁保存库时使用。"))
        } else {
            L10n.tp(L10n.t("设置至少 "), (kind.minLength), L10n.t(" 位密码，解锁保存库时使用。"))
        }
        SetPasswordStep.CONFIRM_NEW -> L10n.t("两次输入一致才能保存，防止记错。")
    }
    val stepIndex = step.ordinal + 1
    val stepCount = if (mode == CredentialSetupMode.CHANGE) 3 else 2
    val displayStep = if (mode == CredentialSetupMode.CHANGE) stepIndex else stepIndex - 1

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp)
            .padding(top = 20.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) AppLockBackButton(onBack = onBack)
            Spacer(Modifier.weight(1f))
            Text(
                text = L10n.tp(L10n.t("第 "), (displayStep), " / ", (stepCount), L10n.t(" 步")),
                style = MaterialTheme.typography.caption.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
            )
        }
        Spacer(Modifier.height(28.dp))
        AppLockIconBadge(
            icon = CoreAppIcons.Password.asPainterResource(),
            badgeSize = 88.dp,
            iconSize = 40.dp,
        )
        Spacer(Modifier.height(22.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))

        val bannerError = localError ?: if (step == SetPasswordStep.VERIFY_OLD) {
            oldVerifyError
        } else {
            null
        }
        if (bannerError != null) {
            AppLockBanner(text = bannerError, kind = AppLockBannerKind.ERROR)
            Spacer(Modifier.height(16.dp))
        }

        when (step) {
            SetPasswordStep.VERIFY_OLD -> {
                CredentialTextField(
                    kind = kind,
                    value = oldInput,
                    onValueChange = { oldInput = it; localError = null },
                    label = L10n.tp(L10n.t("旧"), (kind.label)),
                    visible = visible,
                    onVisibleChange = { visible = it },
                    enabled = !isSaving,
                    onImeDone = {
                        if (oldInput.length >= kind.minLength) {
                            callbacks.onVerifyOldPassword(oldInput)
                        }
                    },
                )
                Spacer(Modifier.height(16.dp))
                InteropPrimaryButton(
                    text = L10n.t("验证并继续"),
                    onClick = { callbacks.onVerifyOldPassword(oldInput) },
                    enabled = !isSaving && oldInput.length >= kind.minLength,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SetPasswordStep.ENTER_NEW -> {
                CredentialTextField(
                    kind = kind,
                    value = newInput,
                    onValueChange = { newInput = it; localError = null },
                    label = L10n.tp(L10n.t("新"), (kind.label)),
                    visible = visible,
                    onVisibleChange = { visible = it },
                    enabled = !isSaving,
                    onImeDone = {},
                )
                Spacer(Modifier.height(14.dp))
                PasswordStrengthMeter(value = newInput, kind = kind)
                Spacer(Modifier.height(20.dp))
                InteropPrimaryButton(
                    text = L10n.t("下一步"),
                    onClick = {
                        localError = when {
                            newInput.length < kind.minLength ->
                                L10n.tp((kind.label), L10n.t("至少 "), (kind.minLength), L10n.t(" 位。"))
                            mode == CredentialSetupMode.CHANGE && newInput == oldInput ->
                                L10n.tp(L10n.t("新"), (kind.label), L10n.t("不能和旧的一样。"))
                            else -> null
                        }
                        if (localError == null) {
                            confirmInput = ""
                            step = SetPasswordStep.CONFIRM_NEW
                        }
                    },
                    enabled = !isSaving && newInput.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SetPasswordStep.CONFIRM_NEW -> {
                CredentialTextField(
                    kind = kind,
                    value = confirmInput,
                    onValueChange = { confirmInput = it; localError = null },
                    label = L10n.tp(L10n.t("再次输入新"), (kind.label)),
                    visible = visible,
                    onVisibleChange = { visible = it },
                    enabled = !isSaving,
                    onImeDone = {
                        if (confirmInput == newInput && confirmInput.isNotEmpty()) {
                            callbacks.onSavePassword(newInput)
                        }
                    },
                )
                Spacer(Modifier.height(16.dp))
                InteropPrimaryButton(
                    text = if (isSaving) L10n.t("正在保存…") else L10n.tp(L10n.t("保存"), (kind.label)),
                    onClick = {
                        if (confirmInput != newInput) {
                            localError = L10n.t("两次输入不一致，请重新确认。")
                            confirmInput = ""
                        } else {
                            callbacks.onSavePassword(newInput)
                        }
                    },
                    enabled = !isSaving && confirmInput.isNotEmpty(),
                    icon = CoreAppIcons.Check.asPainterResource(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                InteropSecondaryButton(
                    text = L10n.t("重新设置"),
                    onClick = {
                        newInput = ""
                        confirmInput = ""
                        localError = null
                        step = SetPasswordStep.ENTER_NEW
                    },
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (isSaving) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = interopAccentContent(),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = L10n.t("正在保存…"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }

        Spacer(Modifier.height(22.dp))
        Text(
            text = L10n.tp(L10n.t("忘记"), (kind.label), L10n.t("将无法打开保存库，应用里没有找回入口，请记牢或写在安全的地方。")),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                lineHeight = 18.sp,
            ),
            textAlign = TextAlign.Center,
        )
    }
}

private enum class SetPasswordStep { VERIFY_OLD, ENTER_NEW, CONFIRM_NEW }

/** 凭据输入框（设置页与确认步共用；解锁页有自己的同款实现，互不依赖）。 */
@Composable
internal fun CredentialTextField(
    kind: PasswordKind,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onVisibleChange: (Boolean) -> Unit,
    enabled: Boolean,
    onImeDone: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { raw ->
            val filtered = if (kind == PasswordKind.PIN) {
                raw.filter { it.isDigit() }
            } else {
                raw
            }
            onValueChange(filtered.take(kind.maxLength))
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        label = { Text(label) },
        placeholder = {
            Text(
                if (kind == PasswordKind.PIN) {
                    L10n.tp((kind.minLength), "–", (kind.maxLength), L10n.t(" 位数字"))
                } else {
                    L10n.tp(L10n.t("至少 "), (kind.minLength), L10n.t(" 位"))
                },
            )
        },
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (kind == PasswordKind.PIN) {
                KeyboardType.NumberPassword
            } else {
                KeyboardType.Password
            },
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onImeDone() }),
        trailingIcon = {
            IconButton(onClick = { onVisibleChange(!visible) }) {
                Icon(
                    painter = if (visible) {
                        CoreAppIcons.VisibilityOff.asPainterResource()
                    } else {
                        CoreAppIcons.Visibility.asPainterResource()
                    },
                    contentDescription = if (visible) L10n.t("隐藏输入") else L10n.t("显示输入"),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
            }
        },
        shape = RoundedCornerShape(16.dp),
        colors = TextFieldDefaults.outlinedTextFieldColors(
            focusedBorderColor = AppColors.accent,
            focusedLabelColor = interopAccentContent(),
            cursorColor = AppColors.accent,
            backgroundColor = MaterialTheme.colors.surface,
        ),
    )
}

/** 强度条：三段 + 等级文案 + 改进提示（空输入时只显示提示不显示等级）。 */
@Composable
internal fun PasswordStrengthMeter(value: String, kind: PasswordKind) {
    val strength = evaluatePasswordStrength(value, kind)
    val activeColor = when (strength) {
        PasswordStrength.WEAK -> AppColors.redMain
        PasswordStrength.MEDIUM -> AppColors.highlightGold
        PasswordStrength.STRONG -> AppColors.accent
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(3) { index ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            if (value.isNotEmpty() && index < strength.level) {
                                activeColor
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.14f)
                            },
                        ),
                )
                if (index < 2) Spacer(Modifier.width(6.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (value.isEmpty()) L10n.t("强度") else L10n.tp(L10n.t("强度："), (strength.label)),
                style = MaterialTheme.typography.caption.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = if (value.isEmpty()) {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
                    } else {
                        activeColor
                    },
                ),
            )
        }
        Spacer(Modifier.height(8.dp))
        passwordStrengthHints(value, kind).forEach { hint ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(5.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.accent),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        lineHeight = 18.sp,
                    ),
                )
            }
        }
    }
}

private val previewCredentialCallbacks = object : AppLockCredentialCallbacks {
    override fun onVerifyOldPassword(password: String) = Unit
    override fun onVerifyOldPattern(nodes: List<Int>) = Unit
    override fun onSavePassword(newPassword: String) = Unit
    override fun onSavePattern(nodes: List<Int>) = Unit
}

@Preview(name = L10n.t("设置 PIN · 浅色"), showBackground = true, heightDp = 820)
@Composable
private fun SetPasswordPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            SetPasswordScreen(
                mode = CredentialSetupMode.SET_NEW,
                kind = PasswordKind.PIN,
                callbacks = previewCredentialCallbacks,
                onBack = {},
            )
        }
    }
}

@Preview(
    name = L10n.t("修改密码 · 深色（验旧凭据）"),
    showBackground = true,
    heightDp = 820,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun SetPasswordPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            SetPasswordScreen(
                mode = CredentialSetupMode.CHANGE,
                kind = PasswordKind.PASSWORD,
                callbacks = previewCredentialCallbacks,
                oldVerifyError = L10n.t("旧密码不正确，再试一次。"),
                onBack = {},
            )
        }
    }
}
