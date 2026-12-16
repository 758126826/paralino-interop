package app.paralino.android.interop.ui.applock

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 应用锁设置卡：总开关、三种解锁方式、自动上锁四档、导出/删除二次验证、
 * 电池白名单入口。与保存库设置卡同骨架（20dp 圆角 surface 卡 + 图标开关行）。
 *
 * 规则在 UI 层先行把关（核心层仍须复核，不信任 UI）：
 * - 至少保留一种可用方式：关掉最后一种已启用方式的开关被禁用，并说明原因；
 * - 生物识别不能单独使用：没有密码/手势兜底时开关禁用；
 * - 生物识别硬件不可用/未录入时开关禁用，副标题写清原因（不静默隐藏）；
 * - 未设置凭据的方式开关禁用，须先点「设置」走设置页；
 * - 总开关关闭时下方全部禁用（状态保留，重新打开即恢复）。
 *
 * 无状态：[state] 由接入层传入，变更经 [callbacks] 上报后回填。
 *
 * @param showBatteryEntry 是否展示电池白名单入口行（回调走
 *   [AppLockSettingsCallbacks.onOpenBatteryGuideClick]）。
 */
@Composable
fun AppLockSettingsCard(
    state: AppLockSettingsUiState,
    callbacks: AppLockSettingsCallbacks,
    modifier: Modifier = Modifier,
    showBatteryEntry: Boolean = true,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.ShieldLock.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = L10n.t("应用锁"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("打开保存库前先验证身份；导出、删除等重要操作可要求再次验证。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 18.sp,
            ),
        )
        Spacer(Modifier.height(18.dp))

        // 总开关
        AppLockSwitchRow(
            icon = CoreAppIcons.Lock.asPainterResource(),
            title = L10n.t("启用应用锁"),
            subtitle = if (state.enabled) {
                L10n.t("进入保存库需要解锁")
            } else {
                L10n.t("关闭后进入保存库不再验证")
            },
            checked = state.enabled,
            onCheckedChange = callbacks::onEnabledChange,
        )

        if (state.enabled && state.usableMethods.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            AppLockBanner(
                text = L10n.t("应用锁已打开，但还没有可用的解锁方式。请先设置密码或手势图案，") +
                    L10n.t("否则将无法打开保存库。"),
                kind = AppLockBannerKind.WARNING,
            )
        }

        Spacer(Modifier.height(16.dp))
        AppLockDivider()
        Spacer(Modifier.height(16.dp))

        // 密码 / PIN
        MethodSwitchRow(
            method = UnlockMethod.PASSWORD,
            title = state.passwordKind.label + L10n.t("解锁"),
            subtitle = methodSubtitle(
                state = state,
                method = UnlockMethod.PASSWORD,
                set = state.passwordSet,
            ),
            checked = state.passwordEnabled,
            switchEnabled = methodSwitchEnabled(state, UnlockMethod.PASSWORD),
            onCheckedChange = { callbacks.onMethodEnabledChange(UnlockMethod.PASSWORD, it) },
        )
        Spacer(Modifier.height(10.dp))
        CredentialEntryRow(
            label = if (state.passwordSet) {
                L10n.tp(L10n.t("修改"), (state.passwordKind.label))
            } else {
                L10n.tp(L10n.t("设置"), (state.passwordKind.label))
            },
            enabled = state.enabled,
            onClick = callbacks::onSetPasswordClick,
        )
        Spacer(Modifier.height(16.dp))

        // 手势图案
        MethodSwitchRow(
            method = UnlockMethod.PATTERN,
            title = L10n.t("手势图案解锁"),
            subtitle = methodSubtitle(
                state = state,
                method = UnlockMethod.PATTERN,
                set = state.patternSet,
            ),
            checked = state.patternEnabled,
            switchEnabled = methodSwitchEnabled(state, UnlockMethod.PATTERN),
            onCheckedChange = { callbacks.onMethodEnabledChange(UnlockMethod.PATTERN, it) },
        )
        Spacer(Modifier.height(10.dp))
        CredentialEntryRow(
            label = if (state.patternSet) L10n.t("修改手势图案") else L10n.t("设置手势图案"),
            enabled = state.enabled,
            onClick = callbacks::onSetPatternClick,
        )
        Spacer(Modifier.height(16.dp))

        // 人脸 / 指纹
        MethodSwitchRow(
            method = UnlockMethod.BIOMETRIC,
            title = L10n.t("人脸 / 指纹解锁"),
            subtitle = biometricSubtitle(state),
            checked = state.biometricEnabled,
            switchEnabled = methodSwitchEnabled(state, UnlockMethod.BIOMETRIC),
            onCheckedChange = { callbacks.onMethodEnabledChange(UnlockMethod.BIOMETRIC, it) },
        )

        Spacer(Modifier.height(16.dp))
        AppLockDivider()
        Spacer(Modifier.height(16.dp))

        // 自动上锁四档
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colors.background),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.AccessTime.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.66f),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("自动上锁"),
                    style = MaterialTheme.typography.subtitle2.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colors.onSurface.copy(
                            alpha = if (state.enabled) 1f else 0.45f,
                        ),
                    ),
                )
                Text(
                    text = L10n.t("离开保存库多久后重新锁定"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AutoLockOption.entries.forEach { option ->
                AppLockChip(
                    label = option.label,
                    selected = state.autoLock == option,
                    onClick = { callbacks.onAutoLockChange(option) },
                    enabled = state.enabled,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        AppLockDivider()
        Spacer(Modifier.height(16.dp))

        // 二次验证
        AppLockSwitchRow(
            icon = CoreAppIcons.DownloadArrow.asPainterResource(),
            title = L10n.t("导出时再次验证"),
            subtitle = L10n.t("导出内容脱离加密保护前，再验证一次身份"),
            checked = state.requireForExport,
            onCheckedChange = callbacks::onRequireForExportChange,
            enabled = state.enabled,
        )
        Spacer(Modifier.height(16.dp))
        AppLockSwitchRow(
            icon = CoreAppIcons.Delete.asPainterResource(),
            title = L10n.t("删除时再次验证"),
            subtitle = L10n.t("删除保存内容前，再验证一次身份"),
            checked = state.requireForDelete,
            onCheckedChange = callbacks::onRequireForDeleteChange,
            enabled = state.enabled,
        )

        if (showBatteryEntry) {
            Spacer(Modifier.height(16.dp))
            AppLockDivider()
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colors.background)
                    .clickable(onClick = callbacks::onOpenBatteryGuideClick)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(AppColors.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = CoreAppIcons.BatteryFull.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                        tint = interopAccentContent(),
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = L10n.t("电池优化白名单"),
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = L10n.t("不设置可能收不到互通唤醒请求"),
                        style = MaterialTheme.typography.body2.copy(
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                    )
                }
                Icon(
                    painter = CoreAppIcons.ChevronRight.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                )
            }
        }
    }
}

/** 单种方式的开关行（图标走 UnlockMethod.iconPainter 集中映射）。 */
@Composable
private fun MethodSwitchRow(
    method: UnlockMethod,
    title: String,
    subtitle: String,
    checked: Boolean,
    switchEnabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    AppLockSwitchRow(
        icon = method.iconPainter(),
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = switchEnabled,
    )
}

/** 「设置 / 修改凭据」入口行。 */
@Composable
private fun CredentialEntryRow(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colors.background)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) {
                    interopAccentContent()
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.42f)
                },
            ),
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = CoreAppIcons.ChevronRight.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colors.onSurface.copy(alpha = if (enabled) 0.5f else 0.3f),
        )
    }
}

/**
 * 方式开关是否可操作：
 * - 总开关关 → 全部禁用；
 * - 未设置凭据 → 禁用（先设置）；
 * - 生物识别不可用或无兜底方式 → 禁用；
 * - 已启用且是唯一可用方式 → 禁用（防止把自己锁在外面）。
 */
internal fun methodSwitchEnabled(
    state: AppLockSettingsUiState,
    method: UnlockMethod,
): Boolean {
    if (!state.enabled) return false
    when (method) {
        UnlockMethod.PASSWORD -> if (!state.passwordSet) return false
        UnlockMethod.PATTERN -> if (!state.patternSet) return false
        UnlockMethod.BIOMETRIC -> {
            if (state.biometricAvailability != BiometricAvailability.AVAILABLE) return false
            if (!state.biometricEnabled && !state.hasFallbackMethod) return false
        }
    }
    val isOnlyUsable = state.usableMethods == listOf(method)
    return !isOnlyUsable
}

/** 密码/手势行副标题：未设置 / 唯一方式 / 正常说明。 */
internal fun methodSubtitle(
    state: AppLockSettingsUiState,
    method: UnlockMethod,
    set: Boolean,
): String = when {
    !set -> L10n.t("尚未设置，先点下方「设置」")
    state.enabled && state.usableMethods == listOf(method) ->
        L10n.t("当前唯一解锁方式，至少保留一种")
    else -> method.description
}

/** 生物识别行副标题：不可用原因优先，其次无兜底说明，最后正常说明。 */
internal fun biometricSubtitle(state: AppLockSettingsUiState): String = when {
    state.biometricAvailability != BiometricAvailability.AVAILABLE ->
        state.biometricAvailability.reasonZh ?: UnlockMethod.BIOMETRIC.description
    !state.biometricEnabled && !state.hasFallbackMethod ->
        L10n.t("需先启用密码或手势作为备用，才能打开人脸 / 指纹")
    state.enabled && state.usableMethods == listOf(UnlockMethod.BIOMETRIC) ->
        L10n.t("当前唯一解锁方式，至少保留一种")
    else -> UnlockMethod.BIOMETRIC.description
}

private val previewSettingsCallbacks = object : AppLockSettingsCallbacks {
    override fun onEnabledChange(enabled: Boolean) = Unit
    override fun onMethodEnabledChange(method: UnlockMethod, enabled: Boolean) = Unit
    override fun onAutoLockChange(option: AutoLockOption) = Unit
    override fun onRequireForExportChange(required: Boolean) = Unit
    override fun onRequireForDeleteChange(required: Boolean) = Unit
    override fun onSetPasswordClick() = Unit
    override fun onSetPatternClick() = Unit
    override fun onOpenBatteryGuideClick() = Unit
}

@Preview(name = L10n.t("应用锁设置卡 · 浅色"), showBackground = true, heightDp = 1080)
@Composable
private fun AppLockSettingsPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                AppLockSettingsCard(
                    state = AppLockSettingsUiState(
                        enabled = true,
                        passwordSet = true,
                        patternSet = true,
                        passwordEnabled = true,
                        patternEnabled = true,
                        biometricEnabled = true,
                        biometricAvailability = BiometricAvailability.AVAILABLE,
                        passwordKind = PasswordKind.PIN,
                        autoLock = AutoLockOption.FIVE_MINUTES,
                        requireForExport = true,
                        requireForDelete = true,
                    ),
                    callbacks = previewSettingsCallbacks,
                )
            }
        }
    }
}

@Preview(
    name = L10n.t("应用锁设置卡 · 深色（生物识别未录入）"),
    showBackground = true,
    heightDp = 1080,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun AppLockSettingsPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                AppLockSettingsCard(
                    state = AppLockSettingsUiState(
                        enabled = true,
                        passwordSet = true,
                        patternSet = false,
                        passwordEnabled = true,
                        patternEnabled = false,
                        biometricEnabled = false,
                        biometricAvailability = BiometricAvailability.NOT_ENROLLED,
                        passwordKind = PasswordKind.PASSWORD,
                        autoLock = AutoLockOption.IMMEDIATELY,
                        requireForExport = true,
                        requireForDelete = false,
                    ),
                    callbacks = previewSettingsCallbacks,
                )
            }
        }
    }
}
