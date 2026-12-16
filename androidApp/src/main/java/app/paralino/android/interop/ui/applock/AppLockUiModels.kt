package app.paralino.android.interop.ui.applock

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors

/**
 * 应用锁 + 电池引导 UI 侧模型与回调接口（第四阶段 C 组）。
 *
 * 解耦约定（与 A 组核心层并行开发，铁律）：
 * - 本包（interop/ui/applock）**不 import** `interop.applock` 核心包，
 *   也不 import 保存库核心包；只依赖第二/三阶段 UI 共用件
 *   （InteropPrimaryButton / InteropSecondaryButton / interopAccentContent）、
 *   原作者 CoreAppIcons 与 AppColors / AppTheme，零新增依赖。
 * - 核心层状态由接入方（ViewModel）映射成这里的 UI 模型传入；
 *   用户动作经回调接口上报，UI 不做哈希、不存凭据、不拉生物识别、
 *   不构造系统设置 Intent——那些都在核心/接入层完成（对接点见
 *   APPLOCK_UI_INTEGRATION.md）。
 * - 凭据明文只在提交回调的一瞬间交给接入层：UI 不落盘、不打日志、
 *   不进 SavedState；接入层拿到后应立即哈希比对/存储并丢弃引用。
 *
 * 风格与保存库锁屏/设置卡一致：Material2、AppColors accent 嫩粉 0xFFFF8FAB / 深玫红 0xFFC9184A（白玉底）、
 * Montserrat（经 MaterialTheme.typography）、16–20dp 圆角卡、胶囊按钮、
 * 深浅色跟随 MaterialTheme。
 */

// ---------------------------------------------------------------------------
// 解锁方式
// ---------------------------------------------------------------------------

/** 三种解锁方式。wireName 供接入层与核心层枚举对齐，避免 UI 硬依赖核心枚举。 */
enum class UnlockMethod(val label: String, val description: String, val wireName: String) {
    PASSWORD(L10n.t("密码 / PIN"), L10n.t("输入自己设置的密码或数字 PIN 解锁"), "password"),
    PATTERN(L10n.t("手势图案"), L10n.t("在 3×3 点阵上画出自己设置的手势"), "pattern"),
    BIOMETRIC(L10n.t("人脸 / 指纹"), L10n.t("用手机系统的人脸或指纹验证"), "biometric"),
}

/** 密码形态：数字 PIN 或任意字符密码。由接入层按核心层设置传入。 */
enum class PasswordKind(val label: String, val minLength: Int, val maxLength: Int) {
    PIN("PIN", minLength = 4, maxLength = 6),
    PASSWORD(L10n.t("密码"), minLength = 6, maxLength = 64),
}

/** 生物识别可用性（接入层用 BiometricManager.canAuthenticate 的结果映射）。 */
enum class BiometricAvailability(val reasonZh: String?) {
    AVAILABLE(null),
    NO_HARDWARE(L10n.t("这台手机没有人脸 / 指纹硬件，无法使用此方式。")),
    NOT_ENROLLED(L10n.t("手机系统里还没有录入人脸 / 指纹，请先到系统设置里录入。")),
    TEMPORARILY_UNAVAILABLE(L10n.t("人脸 / 指纹暂时不可用（尝试次数过多或传感器忙），请稍后再试，或用密码 / 手势解锁。")),
    UNKNOWN(L10n.t("暂时无法确认人脸 / 指纹是否可用，请用密码 / 手势解锁。")),
}

/** 自动上锁四档。[delayMillis] 供接入层计时；IMMEDIATELY = 离开即锁。 */
enum class AutoLockOption(val label: String, val delayMillis: Long) {
    IMMEDIATELY(L10n.t("立即"), 0L),
    ONE_MINUTE(L10n.t("1 分钟"), 60_000L),
    FIVE_MINUTES(L10n.t("5 分钟"), 5 * 60_000L),
    THIRTY_MINUTES(L10n.t("30 分钟"), 30 * 60_000L),
}

/**
 * 解锁用途：决定解锁页标题文案。二次验证（导出/删除/改凭据）复用同一解锁页，
 * 标题必须写清「为什么又要验证」，不让用户以为出了故障。
 */
enum class UnlockPurpose(val title: String, val subtitle: String) {
    VAULT(L10n.t("保存库已锁定"), L10n.t("这里保存的是对方同意保存的互通内容，解锁后才能查看。")),
    APP_ENTRY(L10n.t("应用已锁定"), L10n.t("解锁后才能继续使用。")),
    EXPORT(L10n.t("导出前再次验证"), L10n.t("导出的内容将脱离加密保护，确认是你本人在操作。")),
    DELETE(L10n.t("删除前再次验证"), L10n.t("删除后无法恢复，确认是你本人在操作。")),
    CHANGE_CREDENTIAL(L10n.t("修改前先验证"), L10n.t("先确认旧凭据，才能设置新的。")),
}

/** 设置/修改凭据的模式。CHANGE 时 UI 先走「验旧凭据」步骤。 */
enum class CredentialSetupMode { SET_NEW, CHANGE }

/** 手势绘制状态：普通 / 错误（变红+抖动）/ 成功（变 accent 保持一瞬）。 */
enum class PatternDrawState { IDLE, ERROR, SUCCESS }

// ---------------------------------------------------------------------------
// 状态模型
// ---------------------------------------------------------------------------

/**
 * 应用锁设置页的完整 UI 状态（接入层从核心层映射）。
 *
 * @param enabled 总开关。
 * @param passwordSet / patternSet 是否已设置过该凭据（与开关分开：
 *   设置了但关掉开关 = 不可用该方式解锁，但凭据保留）。
 * @param passwordEnabled / patternEnabled / biometricEnabled 各方式开关。
 * @param biometricAvailability 生物识别可用性；非 AVAILABLE 时设置卡禁用其开关并说明原因。
 * @param autoLock 自动上锁档位。
 * @param requireForExport / requireForDelete 导出/删除二次验证开关。
 */
data class AppLockSettingsUiState(
    val enabled: Boolean = false,
    val passwordSet: Boolean = false,
    val patternSet: Boolean = false,
    val passwordEnabled: Boolean = false,
    val patternEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val biometricAvailability: BiometricAvailability = BiometricAvailability.UNKNOWN,
    val passwordKind: PasswordKind = PasswordKind.PIN,
    val autoLock: AutoLockOption = AutoLockOption.IMMEDIATELY,
    val requireForExport: Boolean = true,
    val requireForDelete: Boolean = true,
) {
    /** 当前真正能用的解锁方式（已设置 + 开关开；生物识别还需硬件可用）。 */
    val usableMethods: List<UnlockMethod>
        get() = buildList {
            if (passwordSet && passwordEnabled) add(UnlockMethod.PASSWORD)
            if (patternSet && patternEnabled) add(UnlockMethod.PATTERN)
            if (biometricEnabled &&
                biometricAvailability == BiometricAvailability.AVAILABLE
            ) {
                add(UnlockMethod.BIOMETRIC)
            }
        }

    /** 生物识别不能是唯一方式：必须有密码或手势兜底（人脸/指纹失败时还有路）。 */
    val hasFallbackMethod: Boolean
        get() = (passwordSet && passwordEnabled) || (patternSet && patternEnabled)

    fun isMethodEnabled(method: UnlockMethod): Boolean = when (method) {
        UnlockMethod.PASSWORD -> passwordEnabled
        UnlockMethod.PATTERN -> patternEnabled
        UnlockMethod.BIOMETRIC -> biometricEnabled
    }
}

/**
 * 失败锁定（冷却）状态。由核心层计数：连续失败达到阈值后进入倒计时，
 * 倒计时内 UI 禁用全部输入。UI 只展示并本地递减显示，权威判定在核心层——
 * 即使 UI 倒计时归零，核心层未放行时提交仍应被拒。
 */
data class LockoutState(
    val remainingSeconds: Int = 0,
    val failedAttempts: Int = 0,
) {
    val isLockedOut: Boolean get() = remainingSeconds > 0
}

/** 解锁页的瞬时状态（错误提示 / 验证中 / 锁定倒计时）。 */
data class AppLockUnlockUiState(
    val errorMessage: String? = null,
    val lockout: LockoutState = LockoutState(),
    val isVerifying: Boolean = false,
)

/** 倒计时文案：不足 1 分钟显示秒，超过显示 m:ss。 */
internal fun formatLockoutCountdown(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    return if (safe < 60) {
        L10n.tp((safe), L10n.t(" 秒"))
    } else {
        "%d:%02d".format(safe / 60, safe % 60)
    }
}

// ---------------------------------------------------------------------------
// 密码强度与手势规则（纯函数，UI 提示用；核心层仍须做最终校验）
// ---------------------------------------------------------------------------

enum class PasswordStrength(val label: String, val level: Int) {
    WEAK(L10n.t("弱"), 1),
    MEDIUM(L10n.t("中"), 2),
    STRONG(L10n.t("强"), 3),
}

/** 手势最少连接点数（与系统手势锁一致的下限）。核心层校验须用同一数值。 */
const val MIN_PATTERN_NODES = 4

/** 手势节点编号 0..8，按行优先（左上=0，右下=8）。核心层哈希输入须用同一编号与分隔方式。 */
fun isPatternValid(nodes: List<Int>): Boolean =
    nodes.size >= MIN_PATTERN_NODES &&
        nodes.distinct().size == nodes.size &&
        nodes.all { it in 0..8 }

/**
 * 密码强度粗评（仅 UI 提示，不作安全结论）。
 * PIN：位数 + 是否重复/顺位；密码：长度 + 字符种类。
 */
fun evaluatePasswordStrength(value: String, kind: PasswordKind): PasswordStrength {
    if (value.isEmpty()) return PasswordStrength.WEAK
    return when (kind) {
        PasswordKind.PIN -> {
            val repeated = value.all { it == value.first() }
            val sequential = value.zipWithNext().all { (a, b) -> b - a == 1 } ||
                value.zipWithNext().all { (a, b) -> a - b == 1 }
            when {
                repeated || sequential || value.length <= 4 -> PasswordStrength.WEAK
                value.length == 5 -> PasswordStrength.MEDIUM
                else -> PasswordStrength.STRONG
            }
        }
        PasswordKind.PASSWORD -> {
            var kinds = 0
            if (value.any { it.isLowerCase() }) kinds++
            if (value.any { it.isUpperCase() }) kinds++
            if (value.any { it.isDigit() }) kinds++
            if (value.any { !it.isLetterOrDigit() }) kinds++
            when {
                value.length < 8 || kinds <= 1 -> PasswordStrength.WEAK
                value.length >= 12 && kinds >= 3 -> PasswordStrength.STRONG
                else -> PasswordStrength.MEDIUM
            }
        }
    }
}

/** 强度改进提示（逐条展示；已满足的不出现）。 */
fun passwordStrengthHints(value: String, kind: PasswordKind): List<String> = when (kind) {
    PasswordKind.PIN -> buildList {
        if (value.length < 6) add(L10n.t("6 位 PIN 比 4 位更难猜"))
        if (value.isNotEmpty() && value.all { it == value.first() }) add(L10n.t("不要用同一个数字重复"))
        if (value.length >= 3 &&
            (value.zipWithNext().all { (a, b) -> b - a == 1 } ||
                value.zipWithNext().all { (a, b) -> a - b == 1 })
        ) {
            add(L10n.t("不要用 1234 这样的顺位数字"))
        }
        add(L10n.t("不要用生日、手机号尾号"))
    }
    PasswordKind.PASSWORD -> buildList {
        if (value.length < 12) add(L10n.t("12 位以上更安全"))
        if (value.none { it.isDigit() }) add(L10n.t("加上数字"))
        if (value.none { it.isUpperCase() } || value.none { it.isLowerCase() }) {
            add(L10n.t("大小写字母混用"))
        }
        if (value.none { !it.isLetterOrDigit() }) add(L10n.t("加上符号（如 ! ? .）"))
        add(L10n.t("不要和别的账号用同一个密码"))
    }
}

// ---------------------------------------------------------------------------
// 电池引导模型
// ---------------------------------------------------------------------------

/** 设备厂商（接入层按 Build.MANUFACTURER 映射；三星优先，无法识别用 OTHER）。 */
enum class DeviceManufacturer(val label: String) {
    SAMSUNG(L10n.t("三星")),
    XIAOMI(L10n.t("小米 / 红米")),
    HUAWEI(L10n.t("华为 / 荣耀")),
    OPPO(L10n.t("OPPO / 一加 / realme")),
    VIVO("vivo / iQOO"),
    OTHER(L10n.t("其他安卓")),
}

/** 电池优化白名单状态（接入层用 PowerManager.isIgnoringBatteryOptimizations 检测）。 */
enum class BatteryWhitelistStatus {
    GRANTED,
    NOT_GRANTED,
    UNKNOWN,
}

data class BatteryGuideUiState(
    val status: BatteryWhitelistStatus = BatteryWhitelistStatus.UNKNOWN,
    val manufacturer: DeviceManufacturer = DeviceManufacturer.SAMSUNG,
    val isRefreshing: Boolean = false,
)

// ---------------------------------------------------------------------------
// 唤醒确认通知文案（核心/通知层共用常量，样式说明见集成文档）
// ---------------------------------------------------------------------------

/**
 * 唤醒确认通知的固定文案。铁律：通知不泄露内容——不写谁请求什么、
 * 不写保存库数量、锁屏可见文案只说「有人发起互通请求」；
 * 点开进应用后才在应用锁/确认弹窗里展示详情。
 */
object WakeConfirmNotificationCopy {
    val TITLE: String get() = L10n.t("互通请求待确认")
    val BODY: String get() = L10n.t("有人向你发起互通请求，点开查看并决定是否同意。")
    val ACTION_OPEN: String get() = L10n.t("查看")
    val ACTION_DISMISS: String get() = L10n.t("忽略")
}

// ---------------------------------------------------------------------------
// 回调接口（接入层实现；UI 只上报意图，不做核心判定）
// ---------------------------------------------------------------------------

/**
 * 解锁页回调。提交后接入层更新 [AppLockUnlockUiState]（错误/倒计时）
 * 或在成功后导航离开；UI 不自行判定对错。
 * 生物识别按钮只上报点击，BiometricPrompt 由接入层拉起。
 */
interface AppLockUnlockCallbacks {
    fun onPasswordSubmit(password: String)
    fun onPatternSubmit(nodes: List<Int>)
    fun onBiometricClick()
}

/**
 * 设置/修改凭据回调。修改流程：UI 先回调 onVerifyOld*，接入层校验后
 * 把 oldCredentialVerified 置 true（失败则填 oldVerifyError）驱动 UI 进入下一步；
 * 保存成功后接入层导航离开并重置 oldCredentialVerified 为 false。
 */
interface AppLockCredentialCallbacks {
    fun onVerifyOldPassword(password: String)
    fun onVerifyOldPattern(nodes: List<Int>)
    fun onSavePassword(newPassword: String)
    fun onSavePattern(nodes: List<Int>)
}

/** 设置卡回调。开关变更由接入层持久化并回填新状态；UI 不本地改状态。 */
interface AppLockSettingsCallbacks {
    fun onEnabledChange(enabled: Boolean)
    fun onMethodEnabledChange(method: UnlockMethod, enabled: Boolean)
    fun onAutoLockChange(option: AutoLockOption)
    fun onRequireForExportChange(required: Boolean)
    fun onRequireForDeleteChange(required: Boolean)

    /** 点「设置 / 修改密码」入口（接入层决定先验旧凭据还是直接设置）。 */
    fun onSetPasswordClick()

    /** 点「设置 / 修改手势」入口。 */
    fun onSetPatternClick()

    /** 点电池白名单入口；默认空实现 = 设置卡不展示该行（见 showBatteryEntry）。 */
    fun onOpenBatteryGuideClick() {}
}

/**
 * 电池引导回调。Intent 全部由接入层构造（UI 不碰 android.content.Intent）：
 * - onOpenSystemSettings：建议 ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS，
 *   失败兜底 ACTION_APPLICATION_DETAILS_SETTINGS（本应用详情页）；
 * - onRequestWhitelist：ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
 *   （需 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 权限与商店政策说明，
 *   不满足时接入层应改为只跳设置列表）；
 * - onRefreshStatus：重新检测白名单状态（从系统设置返回时接入层也应自动复检）。
 */
interface BatteryGuideCallbacks {
    fun onOpenSystemSettings()
    fun onRequestWhitelist()
    fun onRefreshStatus()
}

// ---------------------------------------------------------------------------
// 本包共用 UI 件（与保存库设置卡同骨架；独立实现，不依赖 vault 包）
// ---------------------------------------------------------------------------

/** 解锁方式图标。CoreAppIcons 无指纹/人脸专用图标：生物识别用 FocusPersonOn（人脸框）替代。 */
@Composable
internal fun UnlockMethod.iconPainter(): Painter = when (this) {
    UnlockMethod.PASSWORD -> CoreAppIcons.Password.asPainterResource()
    UnlockMethod.PATTERN -> CoreAppIcons.HandSwipeTouch.asPainterResource()
    UnlockMethod.BIOMETRIC -> CoreAppIcons.FocusPersonOn.asPainterResource()
}

/** 顶部返回圆钮（同保存库锁屏 / 面板）。 */
@Composable
internal fun AppLockBackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colors.surface)
            .clickable(onClick = onBack),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = CoreAppIcons.ChevronLeft.asPainterResource(),
            contentDescription = L10n.t("返回"),
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
        )
    }
}

/** accent 渐变圆徽章（同保存库锁屏的大锁徽章）。 */
@Composable
internal fun AppLockIconBadge(
    icon: Painter,
    modifier: Modifier = Modifier,
    badgeSize: androidx.compose.ui.unit.Dp = 104.dp,
    iconSize: androidx.compose.ui.unit.Dp = 48.dp,
) {
    Box(
        modifier = modifier
            .size(badgeSize)
            .clip(CircleShape)
            .background(
                brush = Brush.linearGradient(
                    listOf(AppColors.accent, AppColors.accentDark),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = icon,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            tint = Color.White,
        )
    }
}

/** 胶囊选择 chip（同保存库筛选 chip：选中 accent 填充白字）。 */
@Composable
internal fun AppLockChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val bg = when {
        selected && enabled ->
            if (MaterialTheme.colors.isLight) AppColors.accentDark else AppColors.accent
        selected -> MaterialTheme.colors.onSurface.copy(alpha = 0.24f)
        else -> MaterialTheme.colors.surface
    }
    val fg = when {
        selected -> Color.White
        enabled -> MaterialTheme.colors.onSurface.copy(alpha = 0.78f)
        else -> MaterialTheme.colors.onSurface.copy(alpha = 0.38f)
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .then(
                if (selected) {
                    Modifier
                } else {
                    Modifier.border(
                        1.dp,
                        MaterialTheme.colors.onSurface.copy(alpha = 0.16f),
                        RoundedCornerShape(percent = 50),
                    )
                },
            )
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = fg,
            ),
            maxLines = 1,
        )
    }
}

/** 带图标方块的开关行（同保存库 VaultSwitchRow 骨架）。 */
@Composable
internal fun AppLockSwitchRow(
    icon: Painter,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (checked && enabled) {
                        AppColors.accent.copy(alpha = 0.20f)
                    } else {
                        MaterialTheme.colors.background
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = when {
                    !enabled -> MaterialTheme.colors.onSurface.copy(alpha = 0.32f)
                    checked -> interopAccentContent()
                    else -> MaterialTheme.colors.onSurface.copy(alpha = 0.66f)
                },
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle2.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.onSurface.copy(
                        alpha = if (enabled) 1f else 0.45f,
                    ),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(
                        alpha = if (enabled) 0.62f else 0.42f,
                    ),
                    lineHeight = 17.sp,
                ),
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = if (MaterialTheme.colors.isLight) {
                    AppColors.accentDark
                } else {
                    AppColors.accent
                },
                uncheckedThumbColor = MaterialTheme.colors.surface,
                uncheckedTrackColor = MaterialTheme.colors.onSurface.copy(alpha = 0.28f),
            ),
        )
    }
}

/** 提示横幅：错误红 / 警告金 / 成功 accent，图标 + 文案。 */
internal enum class AppLockBannerKind { ERROR, WARNING, SUCCESS, INFO }

@Composable
internal fun AppLockBanner(
    text: String,
    kind: AppLockBannerKind,
    modifier: Modifier = Modifier,
) {
    val (bg, fg, icon) = when (kind) {
        AppLockBannerKind.ERROR -> Triple(
            AppColors.redMain.copy(alpha = 0.12f),
            AppColors.redMain,
            CoreAppIcons.Warning.asPainterResource(),
        )
        AppLockBannerKind.WARNING -> Triple(
            AppColors.highlightGold.copy(alpha = 0.18f),
            interopGoldContent(),
            CoreAppIcons.Warning.asPainterResource(),
        )
        AppLockBannerKind.SUCCESS -> Triple(
            AppColors.accent.copy(alpha = 0.16f),
            interopAccentContent(),
            CoreAppIcons.CheckCircle.asPainterResource(),
        )
        AppLockBannerKind.INFO -> Triple(
            MaterialTheme.colors.onSurface.copy(alpha = 0.08f),
            MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            CoreAppIcons.InfoCircle.asPainterResource(),
        )
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = icon,
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            tint = fg,
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                lineHeight = 18.sp,
            ),
        )
    }
}

/** 设置卡内分隔线。 */
@Composable
internal fun AppLockDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colors.onSurface.copy(alpha = 0.08f)),
    )
}
