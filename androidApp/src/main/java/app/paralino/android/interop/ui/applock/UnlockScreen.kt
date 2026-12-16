package app.paralino.android.interop.ui.applock

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.delay

/**
 * 解锁页：密码/PIN、手势、人脸/指纹三种方式按启用状态展示。
 *
 * 与保存库锁屏（VaultLockedScreen）同风格：accent 渐变锁徽章 + 居中排版；
 * 铁律：不展示任何保存库内容信息——连条目数量/容量/成员名都不露，
 * 标题文案只由 [UnlockPurpose] 决定。
 *
 * 状态归属：
 * - 启用了哪些方式、生物识别是否可用：[settings]（接入层映射核心状态）；
 * - 错误提示 / 失败次数 / 锁定倒计时 / 验证中：[unlockState]（核心层判定后回填）；
 * - 本地状态只有：当前选中的方式页签、密码输入框内容、倒计时显示递减。
 *   密码明文只在提交回调瞬间传出，失败后自动清空输入框。
 *
 * 生物识别：按钮只上报 [AppLockUnlockCallbacks.onBiometricClick]，
 * BiometricPrompt 由接入层拉起（本包零新增依赖，不引入 androidx.biometric）。
 *
 * @param purpose 解锁用途，决定标题（保存库 / 导出二次验证 / 删除二次验证等）。
 * @param onBack 返回回调；null 时不显示返回钮（如应用入口锁，不可绕过）。
 */
@Composable
fun UnlockScreen(
    settings: AppLockSettingsUiState,
    unlockState: AppLockUnlockUiState,
    callbacks: AppLockUnlockCallbacks,
    modifier: Modifier = Modifier,
    purpose: UnlockPurpose = UnlockPurpose.VAULT,
    onBack: (() -> Unit)? = null,
) {
    val usable = settings.usableMethods
    val hasPassword = UnlockMethod.PASSWORD in usable
    val hasPattern = UnlockMethod.PATTERN in usable
    val hasBiometric = UnlockMethod.BIOMETRIC in usable

    // 页签只在密码/手势之间切；生物识别是独立按钮，不占页签
    var selectedTab by remember(hasPassword, hasPattern) {
        mutableStateOf(
            when {
                hasPassword -> UnlockMethod.PASSWORD
                hasPattern -> UnlockMethod.PATTERN
                else -> UnlockMethod.BIOMETRIC
            },
        )
    }
    var passwordInput by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var patternErrorTrigger by remember { mutableIntStateOf(0) }

    // 倒计时显示：以核心层回填值为准，本地每秒递减；核心层再次回填时重新同步
    var displayRemaining by remember { mutableIntStateOf(0) }
    LaunchedEffect(unlockState.lockout.remainingSeconds) {
        displayRemaining = unlockState.lockout.remainingSeconds
        while (displayRemaining > 0) {
            delay(1000)
            displayRemaining -= 1
        }
    }
    val lockedOut = displayRemaining > 0
    val inputEnabled = !lockedOut && !unlockState.isVerifying

    // 失败回填时：清密码输入、手势变红抖动
    LaunchedEffect(unlockState.lockout.failedAttempts, unlockState.errorMessage) {
        if (unlockState.errorMessage != null) {
            passwordInput = ""
            if (selectedTab == UnlockMethod.PATTERN) patternErrorTrigger += 1
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        if (onBack != null) {
            AppLockBackButton(
                onBack = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(20.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp)
                .padding(top = 72.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppLockIconBadge(icon = CoreAppIcons.Lock.asPainterResource())
            Spacer(Modifier.height(24.dp))
            Text(
                text = purpose.title,
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = purpose.subtitle,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))

            when {
                lockedOut -> {
                    AppLockBanner(
                        text = L10n.tp(L10n.t("尝试次数过多，请在 "), (formatLockoutCountdown(displayRemaining)), L10n.t(" 后再试。")) +
                            L10n.t("等待期间所有解锁方式都不可用。"),
                        kind = AppLockBannerKind.WARNING,
                    )
                    Spacer(Modifier.height(16.dp))
                }
                unlockState.errorMessage != null -> {
                    AppLockBanner(
                        text = unlockState.errorMessage,
                        kind = AppLockBannerKind.ERROR,
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }

            if (usable.isEmpty()) {
                // 兜底：总开关开着却没有可用方式（接入层应避免此状态，UI 如实说明不假装能解锁）
                AppLockBanner(
                    text = L10n.t("还没有可用的解锁方式。请到设置里先设置密码或手势图案。"),
                    kind = AppLockBannerKind.WARNING,
                )
            } else {
                // 密码 / 手势页签（两者都启用时才显示切换）
                if (hasPassword && hasPattern) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AppLockChip(
                            label = settings.passwordKind.label,
                            selected = selectedTab == UnlockMethod.PASSWORD,
                            onClick = { selectedTab = UnlockMethod.PASSWORD },
                            enabled = inputEnabled,
                            modifier = Modifier.weight(1f),
                        )
                        AppLockChip(
                            label = L10n.t("手势图案"),
                            selected = selectedTab == UnlockMethod.PATTERN,
                            onClick = { selectedTab = UnlockMethod.PATTERN },
                            enabled = inputEnabled,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                }

                when (selectedTab) {
                    UnlockMethod.PASSWORD -> if (hasPassword) {
                        UnlockPasswordInput(
                            kind = settings.passwordKind,
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            visible = passwordVisible,
                            onVisibleChange = { passwordVisible = it },
                            enabled = inputEnabled,
                            isVerifying = unlockState.isVerifying,
                            onSubmit = { callbacks.onPasswordSubmit(passwordInput) },
                        )
                    }
                    UnlockMethod.PATTERN -> if (hasPattern) {
                        PatternLockView(
                            onPatternComplete = { nodes ->
                                if (inputEnabled) callbacks.onPatternSubmit(nodes)
                            },
                            enabled = inputEnabled,
                            errorTrigger = patternErrorTrigger,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = L10n.t("画出你设置的手势图案"),
                            style = MaterialTheme.typography.body2.copy(
                                fontSize = 13.sp,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                            ),
                            textAlign = TextAlign.Center,
                        )
                    }
                    UnlockMethod.BIOMETRIC -> Unit
                }

                // 人脸 / 指纹按钮（启用且可用时展示；不可用时说明原因，不藏着掖着）
                if (settings.biometricEnabled) {
                    Spacer(Modifier.height(22.dp))
                    if (hasBiometric) {
                        InteropSecondaryButton(
                            text = L10n.t("用人脸 / 指纹解锁"),
                            onClick = callbacks::onBiometricClick,
                            enabled = inputEnabled,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        settings.biometricAvailability.reasonZh?.let { reason ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    painter = UnlockMethod.BIOMETRIC.iconPainter(),
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.42f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = reason,
                                    style = MaterialTheme.typography.body2.copy(
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                                        lineHeight = 18.sp,
                                    ),
                                )
                            }
                        }
                    }
                }

                if (unlockState.isVerifying) {
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = interopAccentContent(),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = L10n.t("正在验证…"),
                            style = MaterialTheme.typography.body2.copy(
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                            ),
                        )
                    }
                }
            }
        }
    }
}

/** 密码/PIN 输入区：掩码输入 + 显示/隐藏 + 胶囊解锁按钮。 */
@Composable
private fun UnlockPasswordInput(
    kind: PasswordKind,
    value: String,
    onValueChange: (String) -> Unit,
    visible: Boolean,
    onVisibleChange: (Boolean) -> Unit,
    enabled: Boolean,
    isVerifying: Boolean,
    onSubmit: () -> Unit,
) {
    val canSubmit = enabled && value.length >= kind.minLength
    Column(modifier = Modifier.fillMaxWidth()) {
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
            label = { Text(L10n.tp(L10n.t("输入"), (kind.label))) },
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
            keyboardActions = KeyboardActions(
                onDone = { if (canSubmit) onSubmit() },
            ),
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
        Spacer(Modifier.height(16.dp))
        InteropPrimaryButton(
            text = if (isVerifying) L10n.t("正在验证…") else L10n.t("解锁"),
            onClick = onSubmit,
            enabled = canSubmit,
            icon = CoreAppIcons.LockOpen.asPainterResource(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val previewUnlockCallbacks = object : AppLockUnlockCallbacks {
    override fun onPasswordSubmit(password: String) = Unit
    override fun onPatternSubmit(nodes: List<Int>) = Unit
    override fun onBiometricClick() = Unit
}

@Preview(name = L10n.t("解锁页 · 浅色（密码+生物识别）"), showBackground = true, heightDp = 820)
@Composable
private fun UnlockPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            UnlockScreen(
                settings = AppLockSettingsUiState(
                    enabled = true,
                    passwordSet = true,
                    patternSet = true,
                    passwordEnabled = true,
                    patternEnabled = true,
                    biometricEnabled = true,
                    biometricAvailability = BiometricAvailability.AVAILABLE,
                    passwordKind = PasswordKind.PIN,
                ),
                unlockState = AppLockUnlockUiState(
                    errorMessage = L10n.t("PIN 不正确，还可以再试 2 次。"),
                    lockout = LockoutState(failedAttempts = 3),
                ),
                callbacks = previewUnlockCallbacks,
                purpose = UnlockPurpose.VAULT,
                onBack = {},
            )
        }
    }
}

@Preview(
    name = L10n.t("解锁页 · 深色（锁定倒计时）"),
    showBackground = true,
    heightDp = 820,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun UnlockPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            UnlockScreen(
                settings = AppLockSettingsUiState(
                    enabled = true,
                    patternSet = true,
                    patternEnabled = true,
                    biometricEnabled = true,
                    biometricAvailability = BiometricAvailability.NOT_ENROLLED,
                ),
                unlockState = AppLockUnlockUiState(
                    lockout = LockoutState(remainingSeconds = 95, failedAttempts = 5),
                ),
                callbacks = previewUnlockCallbacks,
                purpose = UnlockPurpose.EXPORT,
                onBack = {},
            )
        }
    }
}
