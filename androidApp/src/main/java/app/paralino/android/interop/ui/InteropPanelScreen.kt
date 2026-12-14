package app.paralino.android.interop.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme
import app.paralino.android.interop.ui.account.AccountEntryCard
import app.paralino.android.interop.ui.account.AccountEntryUiState
import app.paralino.android.interop.ui.billing.PaidLockBadge
import app.paralino.android.interop.ui.billing.PaywallEntryCard
import app.paralino.android.interop.ui.billing.FreeHalfCaptureBadge
import app.paralino.android.interop.ui.billing.isFreeHalfCapture
import app.paralino.android.interop.ui.billing.isPaidFeature

/**
 * 互通（Interop）UI 层共用类型 + 成员互通面板。
 *
 * 铁律（与 model/ConsentModels.kt 一致，不可违背）：
 * - 全部为「互通确认」：发起请求后必须等对方在弹窗中明确同意，同意前不产生任何访问；
 * - 共享中必须常驻状态条（见 SharingStatusBar.kt），双方一键停止；
 * - 拒绝 / 过期必须明确展示（状态徽章 + 结果弹窗），不静默失败；
 * - 禁止任何静默 / 隐藏式设计。
 *
 * 依赖说明（2026-12-14 核查 gradle/libs.versions.toml + androidApp/build.gradle.kts）：
 * 项目只有 Compose Material2（androidx.compose.material，经 compose-bom 引入），
 * 没有 Material3，也没有 material-icons 依赖；图标统一用原作者的
 * [CoreAppIcons]（core-resources-icons，经 :shared 以 api 暴露）。
 * CoreAppIcons 里没有相册 / 摄像头 / 麦克风专用图标，相关入口用语义最接近的
 * 已有图标替代（见 [InteropFeature.iconPainter] 注释），接入时如补图标只需换映射。
 *
 * 本文件全部为无状态 Composable：状态由调用方传入，动作经回调上报，不接数据层。
 */

/**
 * 八个互通入口。UI 层自有枚举，只通过 [scopeWireName] 与
 * model 层的 ConsentScope 对应（ConsentScope.fromWireName / wireName），
 * 这样 UI 不硬依赖 ConsentScope 的新条目，合并顺序不受影响。
 */
enum class InteropFeature(
    val title: String,
    val description: String,
    /** 对方同意后实际能看到什么，弹窗里原样展示，不许含糊。 */
    val consentDetail: String,
    val scopeWireName: String,
) {
    LOCATION(
        title = "位置",
        description = "实时位置与轨迹",
        consentDetail = "对方同意后，你可以看到对方的实时位置。对方手机上会常驻提示，可随时停止。",
        scopeWireName = "location.share",
    ),
    ALBUM(
        title = "相册",
        description = "查看授权的照片",
        consentDetail = "对方同意后，你只能看到对方授权范围内的照片。对方可随时收回授权。",
        scopeWireName = "album.read",
    ),
    SCREEN_LIVE(
        title = "屏幕",
        description = "实时屏幕画面",
        consentDetail = "对方同意后还要再点系统弹窗确认，你才能看到对方的实时屏幕。对方可随时停止。",
        scopeWireName = "screen.live",
    ),
    SCREEN_CAPTURE(
        title = "截屏",
        description = "完整截屏 · 免费",
        consentDetail = "对方同意后还要再点系统弹窗确认，只截取一帧画面，完整显示，截完立即停止。",
        scopeWireName = "screen.capture",
    ),
    CAMERA_FRONT(
        title = "前置摄像头",
        description = "实时前置画面",
        consentDetail = "对方同意后，你可以看到对方前置摄像头的实时画面。对方手机上会常驻提示，可随时停止。",
        scopeWireName = "camera.front",
    ),
    CAMERA_BACK(
        title = "后置摄像头",
        description = "实时后置画面",
        consentDetail = "对方同意后，你可以看到对方后置摄像头的实时画面。对方手机上会常驻提示，可随时停止。",
        scopeWireName = "camera.back",
    ),
    MIC(
        title = "麦克风",
        description = "实时声音",
        consentDetail = "对方同意后，你可以听到对方麦克风的实时声音。对方手机上会常驻提示，可随时停止。",
        scopeWireName = "mic.live",
    ),
    APPS_USAGE(
        title = "应用情况",
        description = "正在用与常用应用",
        consentDetail = "对方同意后，你可以看到对方当前正在用的应用和最近使用情况。对方可随时停止。",
        scopeWireName = "apps.usage",
    ),
    DEVICE_STATUS(
        title = "设备状态",
        description = "电量 · 充电 · 网络",
        consentDetail = "对方同意后，你可以看到对方的电量、是否充电和网络状态，每 15 秒更新。对方可随时停止。",
        scopeWireName = "device.status",
    ),
    CLIPBOARD(
        title = "剪贴板同步",
        description = "互发复制的文字",
        consentDetail = "对方同意后，双方可以互发剪贴板文字。含验证码/卡号等敏感内容会先打码提示、确认后才发，收到后默认打码显示、手动复制。",
        scopeWireName = "clipboard.share",
    ),
    FILE_SEND(
        title = "文件发送",
        description = "发文件给对方 · ≤10MB",
        consentDetail = "对方同意接收后，你可以选一个不超过 10MB 的文件发给对方，文件保存在对方应用内。",
        scopeWireName = "file.send",
    ),
    VOICE_MESSAGE(
        title = "语音消息",
        description = "录语音发给对方 · ≤60秒",
        consentDetail = "对方同意接收后，你可以录最长 60 秒语音发给对方，录制需要系统录音权限。",
        scopeWireName = "voice.message",
    );

    companion object {
        fun fromWireName(wireName: String): InteropFeature? =
            entries.firstOrNull { it.scopeWireName == wireName }
    }
}

/** 单个入口的确认状态。拒绝 / 过期是终态，必须明确展示，不许悄悄回到「未授权」。 */
enum class InteropConsentState(val label: String) {
    /** 还没发起，或已停止。点击卡片发起请求。 */
    IDLE("未授权"),

    /** 请求已发出，等对方在弹窗中同意或拒绝。 */
    WAITING("等待对方确认"),

    /** 对方已同意，正在共享 / 查看中。必须同时显示常驻状态条。 */
    ACTIVE("共享中"),

    /** 对方明确拒绝。 */
    REJECTED("对方已拒绝"),

    /** 请求或授权已过期，需要重新发起。 */
    EXPIRED("已过期"),
}

/**
 * 面板上一个入口的完整状态，由上层（ViewModel）从 InteropSession / ConsentGrant 映射。
 *
 * @param detailText 补充说明，如「还剩 12 分钟」「今天 14:32 被拒绝」，可空。
 * @param elapsedSeconds ACTIVE 时的已共享秒数，用于卡片上显示时长，可空。
 */
data class InteropFeatureStatus(
    val feature: InteropFeature,
    val state: InteropConsentState = InteropConsentState.IDLE,
    val detailText: String? = null,
    val elapsedSeconds: Long? = null,
)

/** accent 在当前主题下的可读版本：浅色用 accentDark，深色用 accentLight（仿原作者卡片配色）。 */
@Composable
internal fun interopAccentContent(): Color =
    if (MaterialTheme.colors.isLight) AppColors.accentDark else AppColors.accentLight

/**
 * 金色（等待 / 警告）在当前主题下的可读版本：AppColors.highlightGold 在浅色底上
 * 对比度不足，浅色用深金、深色用 highlightGold。全 UI 只在此处写死该色值，
 * 其余文件一律调用本函数（审计结论，见 UI_AUDIT.md）。
 */
@Composable
internal fun interopGoldContent(): Color =
    if (MaterialTheme.colors.isLight) AppColors.highlightGoldDark else AppColors.highlightGold

/** 入口图标。无专用图标的入口用已有图标替代，接入补图标时只改这里。 */
@Composable
internal fun InteropFeature.iconPainter(): Painter = when (this) {
    InteropFeature.LOCATION -> CoreAppIcons.ShareLocation.asPainterResource()
    // 无相册图标：用「书架/图册」语义最接近的 LibraryBooks 替代
    InteropFeature.ALBUM -> CoreAppIcons.LibraryBooks.asPainterResource()
    InteropFeature.SCREEN_LIVE -> CoreAppIcons.PhoneAndroid.asPainterResource()
    InteropFeature.SCREEN_CAPTURE -> CoreAppIcons.Visibility.asPainterResource()
    // 无摄像头图标：前置用人物头像、后置用镜头圆点替代
    InteropFeature.CAMERA_FRONT -> CoreAppIcons.AccountCircle.asPainterResource()
    InteropFeature.CAMERA_BACK -> CoreAppIcons.CircleWithDot.asPainterResource()
    // 无麦克风图标：用「沟通/语音」语义的 Communication 替代
    InteropFeature.MIC -> CoreAppIcons.Communication.asPainterResource()
    InteropFeature.APPS_USAGE -> CoreAppIcons.BarChartStats.asPainterResource()
    InteropFeature.DEVICE_STATUS -> CoreAppIcons.BatteryChargingFull.asPainterResource()
    InteropFeature.CLIPBOARD -> CoreAppIcons.ContentCopy.asPainterResource()
    InteropFeature.FILE_SEND -> CoreAppIcons.DownloadArrow.asPainterResource()
    InteropFeature.VOICE_MESSAGE -> CoreAppIcons.Communication.asPainterResource()
}

internal fun formatInteropDuration(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val seconds = safe % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

/** 状态徽章：圆点 + 文案。颜色语义固定——绿=共享中，金=等待，红=拒绝/过期，灰=未授权。 */
@Composable
internal fun InteropStatusPill(
    state: InteropConsentState,
    modifier: Modifier = Modifier,
) {
    val (bg, fg, dot) = when (state) {
        InteropConsentState.ACTIVE -> Triple(
            AppColors.accent.copy(alpha = 0.16f), interopAccentContent(), AppColors.accent,
        )
        InteropConsentState.WAITING -> Triple(
            AppColors.highlightGold.copy(alpha = 0.20f),
            interopGoldContent(),
            AppColors.highlightGold,
        )
        InteropConsentState.REJECTED, InteropConsentState.EXPIRED -> Triple(
            AppColors.redMain.copy(alpha = 0.12f), AppColors.redMain, AppColors.redMain,
        )
        InteropConsentState.IDLE -> Triple(
            MaterialTheme.colors.onSurface.copy(alpha = 0.08f),
            MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            MaterialTheme.colors.onSurface.copy(alpha = 0.38f),
        )
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state == InteropConsentState.WAITING) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                color = fg,
                strokeWidth = 1.5.dp,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dot),
            )
        }
        Spacer(Modifier.width(5.dp))
        Text(
            text = state.label,
            style = MaterialTheme.typography.caption.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            ),
            maxLines = 1,
        )
    }
}

/** 主按钮：accentDark 填充（深色下 accent），圆角胶囊，仿原作者 ButtonStyle.SMALL。 */
@Composable
internal fun InteropPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Painter? = null,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        elevation = ButtonDefaults.elevation(defaultElevation = 4.dp, pressedElevation = 2.dp),
        colors = ButtonDefaults.buttonColors(
            backgroundColor = AppColors.accentDark, // 深玫红底白字（嫩粉底白字对比度不足）
            contentColor = Color.White,
            disabledBackgroundColor = MaterialTheme.colors.onSurface.copy(alpha = 0.16f),
            disabledContentColor = MaterialTheme.colors.onSurface.copy(alpha = 0.42f),
        ),
    ) {
        if (icon != null) {
            Icon(painter = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text = text, style = MaterialTheme.typography.button.copy(fontWeight = FontWeight.SemiBold))
    }
}

/** 次按钮：描边胶囊。danger=true 时红色描边（拒绝 / 停止类动作）。 */
@Composable
internal fun InteropSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    val content = if (danger) AppColors.redMain else MaterialTheme.colors.onSurface.copy(alpha = 0.82f)
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = content),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            brush = androidx.compose.ui.graphics.SolidColor(content.copy(alpha = 0.45f)),
        ),
    ) {
        Text(text = text, style = MaterialTheme.typography.button.copy(fontWeight = FontWeight.SemiBold))
    }
}

/**
 * 错误横幅：红淡底 + 警告图标 + 文案 + 可选「重试」胶囊（≥48dp）。
 * 加载失败必须明确展示，不与空状态混淆（审计补齐，见 UI_AUDIT.md）。
 */
@Composable
internal fun InteropErrorBanner(
    text: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppColors.redMain.copy(alpha = 0.10f))
            .border(1.dp, AppColors.redMain.copy(alpha = 0.40f), RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = CoreAppIcons.Warning.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = AppColors.redMain,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
                color = AppColors.redMain,
                lineHeight = 19.sp,
            ),
            modifier = Modifier.weight(1f),
        )
        if (onRetry != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppColors.redMain)
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "重试",
                    style = MaterialTheme.typography.button.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 成员互通面板：八个入口卡片网格。
 *
 * 点击行为由调用方决定（建议：IDLE/REJECTED/EXPIRED → 弹发起请求弹窗；
 * WAITING → 展示等待中并可取消；ACTIVE → 进入对应查看页）。
 * ACTIVE 卡片上的「停止」直接回调 [onStopFeature]，一键停止不绕路。
 *
 * @param statuses 八个入口状态，缺失的入口按 IDLE 展示，顺序固定按 [InteropFeature] 枚举序。
 * @param activeSharingCount 正在共享的数量，>0 时顶部显示常驻提示条（详细状态条见 SharingStatusBar）。
 * @param paidFeaturesUnlocked 付费三项（前置 / 后置摄像头、实时屏幕）是否已解锁。
 *   默认 true（保持既有调用方与预览行为不变）；未购时传 false，三张卡右上角显示
 *   锁 + ¥50 角标（见 ui/billing/PaywallLockBadge.kt）。截屏不锁定，未购标注「免费半屏」。
 *   付费解锁的是功能使用权，不等于对方同意查看，授权流程不变。
 * @param onPaidFeatureLockedClick 未购时点击付费卡片的回调（跳付费墙）。
 *   为 null 时回落到 [onFeatureClick]，由调用方自行分流。
 * @param onInviteClick 邀请好友减免入口回调（跳 ui/invite/InviteScreen）。
 *   为 null 时不展示邀请卡（未接线不放死入口）；规则：邀请一人减 ¥2，
 *   减免不封顶，邀满 25 人免费开通，对方完成配对后计入。
 *   邀请码（ML 开头）只用于付费减免，不能绑定设备（与绑定卡严格区分）。
 * @param inviteDiscountText 已有减免时的补充文案，如「已减 ¥10 · 应付 ¥40」，
 *   为 null 时卡片只展示规则文案。
 * @param onBindDeviceClick 绑定对方设备入口回调（跳 ui/bind/BindDeviceScreen，
 *   输入对方手机号查找、对方确认后绑定，不用邀请码）。
 *   为 null 时不展示绑定卡（未接线不放死入口）。
 * @param bindDeviceText 绑定状态补充文案，如「已绑定 2 台设备」，
 *   为 null 时卡片只展示规则文案。
 * @param accountEntryState 自有账号入口状态（第十五阶段 B 组）：
 *   未登录显示「登录 / 注册」，已登录显示脱敏账号 + 退出。
 *   为 null 时不展示账号卡（未接线不放死入口）。
 * @param onAccountClick 账号卡点击（未登录跳 ui/account 登录注册页；
 *   已登录可跳账号页或无动作，由调用方决定）。
 * @param onAccountLogoutClick 退出确认后回调（上层清 AccountSessionStore）。
 */
@Composable
fun InteropPanelScreen(
    memberName: String,
    memberSubtitle: String?,
    statuses: List<InteropFeatureStatus>,
    onFeatureClick: (InteropFeature) -> Unit,
    onStopFeature: (InteropFeature) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    paidFeaturesUnlocked: Boolean = true,
    onPaidFeatureLockedClick: ((InteropFeature) -> Unit)? = null,
    onPaywallClick: (() -> Unit)? = null,
    onInviteClick: (() -> Unit)? = null,
    inviteDiscountText: String? = null,
    onBindDeviceClick: (() -> Unit)? = null,
    bindDeviceText: String? = null,
    onStandingClick: (() -> Unit)? = null,
    standingText: String? = null,
    accountEntryState: AccountEntryUiState? = null,
    onAccountClick: (() -> Unit)? = null,
    onAccountLogoutClick: (() -> Unit)? = null,
) {
    val byFeature = statuses.associateBy { it.feature }
    val ordered = InteropFeature.entries.map { byFeature[it] ?: InteropFeatureStatus(it) }
    val activeCount = ordered.count { it.state == InteropConsentState.ACTIVE }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        // 顶部：返回 + 成员信息
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colors.surface)
                        .clickable(onClick = onBack),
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
            }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(
                        brush = androidx.compose.ui.graphics.Brush.linearGradient(
                            listOf(AppColors.accent, AppColors.accentDark),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = memberName.trim().take(1).ifEmpty { "?" },
                    style = MaterialTheme.typography.h6.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = memberName,
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = memberSubtitle ?: "互通确认 · 对方同意后才能查看",
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // 共享中常驻提示（面板内版本；全局常驻条用 SharingStatusBar 挂在页面顶部）
        if (activeCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.12f else 0.28f))
                    .border(
                        width = 1.dp,
                        color = AppColors.accent.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(AppColors.accent),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "正在共享 $activeCount 项 · 对方手机上同步显示，可随时停止",
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = interopAccentContent(),
                    ),
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        Text(
            text = "选择要查看的内容",
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "每一项都要单独请求，对方点「同意」或长期授权命中后才会开始；拒绝或过期会明确告诉你。",
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(16.dp))

        // 八入口两列网格（用行排布而非 Lazy 网格，方便整页滚动 / 嵌入成员详情页）
        ordered.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rowItems.forEach { status ->
                    val locked = !paidFeaturesUnlocked && status.feature.isPaidFeature()
                    InteropFeatureCard(
                        status = status,
                        locked = locked,
                        freeHalfCapture = status.feature.isFreeHalfCapture(paidFeaturesUnlocked),
                        onClick = {
                            if (locked && onPaidFeatureLockedClick != null) {
                                onPaidFeatureLockedClick(status.feature)
                            } else {
                                onFeatureClick(status.feature)
                            }
                        },
                        onStop = { onStopFeature(status.feature) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }

        // 自有账号入口（第十五阶段 B 组）：未登录登录/注册，已登录脱敏+退出。
        // 登录只是身份确认，不自动开通互通授权；账号手机号可预填绑定页。
        if (accountEntryState != null && onAccountClick != null) {
            AccountEntryCard(
                state = accountEntryState,
                onAccountClick = onAccountClick,
                onLogoutClick = { onAccountLogoutClick?.invoke() },
            )
            Spacer(Modifier.height(12.dp))
        }

        // 长期授权入口（第二十七阶段 B）：一次授权八项+保存+有效期，
        // 命中后免弹直接执行（系统弹窗仍需），随时可撤销。
        if (onStandingClick != null) {
            InteropEntryActionCard(
                icon = CoreAppIcons.ShieldLock.asPainterResource(),
                title = "长期授权（免频繁点确定）",
                subtitle = standingText
                    ?: "一次授权、长期有效、随时可撤销 · 命中后不再弹同意窗",
                onClick = onStandingClick,
            )
            Spacer(Modifier.height(12.dp))
        }

        // 邀请 / 绑定两张入口卡严格区分：邀请码（ML 开头）只用于付费减免，
        // 绑定对方设备输入手机号、对方确认后绑定，不用邀请码。
        if (onInviteClick != null) {
            InteropEntryActionCard(
                icon = CoreAppIcons.PersonAdd.asPainterResource(),
                title = "邀请好友减免（邀请码 ML 开头）",
                subtitle = inviteDiscountText
                    ?: "邀请码只用于减免：邀请一人减 ¥2 · 邀满 25 人免费开通",
                onClick = onInviteClick,
            )
            Spacer(Modifier.height(12.dp))
        }
        if (onBindDeviceClick != null) {
            InteropEntryActionCard(
                icon = CoreAppIcons.AddLink.asPainterResource(),
                title = "绑定对方设备（输入手机号）",
                subtitle = bindDeviceText
                    ?: "不用邀请码：输入对方手机号查找 · 对方确认后绑定",
                onClick = onBindDeviceClick,
            )
            Spacer(Modifier.height(12.dp))
        }

        Spacer(Modifier.height(8.dp))

        // 底部隐私说明
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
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
                text = "没有静默查看：未设置长期授权时每次请求对方都会收到弹窗；" +
                    "设置了长期授权的项目会按授权自动开始并常驻提示，可随时停止或撤销。" +
                    "每次开始、停止、拒绝都会留下记录。",
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                    lineHeight = 20.sp,
                ),
            )
        }

        // 付费入口低调放页面最底部小字卡，不占顶部；点付费功能
        // 未开通仍由 onPaidFeatureLockedClick 直接弹完整付费页。
        if (onPaywallClick != null) {
            Spacer(Modifier.height(12.dp))
            PaywallEntryCard(
                unlocked = paidFeaturesUnlocked,
                onClick = onPaywallClick,
                inviteDiscountText = inviteDiscountText,
            )
        }
    }
}

/** 面板底部入口卡（邀请减免 / 绑定设备共用样式，文案由调用方区分）。 */
@Composable
private fun InteropEntryActionCard(
    icon: Painter,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(AppColors.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = interopAccentContent(),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = CoreAppIcons.ChevronRight.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
        )
    }
}

@Composable
private fun InteropFeatureCard(
    status: InteropFeatureStatus,
    onClick: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    /** 付费未购：右上角锁 + ¥50 角标替代箭头，点击跳付费墙（由面板分流）。 */
    locked: Boolean = false,
    /** 截屏未付费：不锁定，右上角标注「免费半屏」，点击正常发起截屏。 */
    freeHalfCapture: Boolean = false,
) {
    val state = status.state
    val isActive = state == InteropConsentState.ACTIVE
    val isProblem = state == InteropConsentState.REJECTED || state == InteropConsentState.EXPIRED
    val cardBg = when {
        isActive -> AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.10f else 0.24f)
        isProblem -> AppColors.redMain.copy(alpha = 0.06f)
        else -> MaterialTheme.colors.surface
    }
    val iconBg = when {
        isActive -> AppColors.accent.copy(alpha = 0.22f)
        isProblem -> AppColors.redMain.copy(alpha = 0.12f)
        else -> MaterialTheme.colors.background
    }
    val iconTint = when {
        isActive -> interopAccentContent()
        isProblem -> AppColors.redMain
        else -> MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
    }

    Column(
        modifier = modifier
            .shadow(
                elevation = if (isActive) 10.dp else 3.dp,
                shape = RoundedCornerShape(20.dp),
                spotColor = if (isActive) AppColors.accent else Color.Black.copy(alpha = 0.35f),
            )
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.background)
            .background(cardBg)
            .then(
                if (isActive) {
                    Modifier.border(1.5.dp, AppColors.accent.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = status.feature.iconPainter(),
                    contentDescription = null,
                    modifier = Modifier.size(25.dp),
                    tint = iconTint,
                )
            }
            if (locked) {
                PaidLockBadge()
            } else if (freeHalfCapture) {
                FreeHalfCaptureBadge()
            } else {
                Icon(
                    painter = CoreAppIcons.ChevronRight.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = status.feature.title,
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = status.detailText ?: status.feature.description,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.heightIn(min = 34.dp),
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            InteropStatusPill(state = state)
            if (isActive && status.elapsedSeconds != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatInteropDuration(status.elapsedSeconds),
                    style = MaterialTheme.typography.caption.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = interopAccentContent(),
                    ),
                )
            }
        }
        if (isActive) {
            Spacer(Modifier.height(12.dp))
            // 共享中卡片内一键停止，红色明确，不藏进二级菜单
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppColors.redMain)
                    .clickable(onClick = onStop),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = CoreAppIcons.StopCircle.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = Color.White,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "停止共享",
                        style = MaterialTheme.typography.button.copy(
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        ),
                    )
                }
            }
        }
    }
}

private fun previewStatuses(): List<InteropFeatureStatus> = listOf(
    InteropFeatureStatus(InteropFeature.LOCATION, InteropConsentState.ACTIVE, elapsedSeconds = 754),
    InteropFeatureStatus(InteropFeature.ALBUM, InteropConsentState.IDLE),
    InteropFeatureStatus(InteropFeature.SCREEN_LIVE, InteropConsentState.WAITING),
    InteropFeatureStatus(InteropFeature.SCREEN_CAPTURE, InteropConsentState.REJECTED, detailText = "今天 14:32 对方拒绝"),
    InteropFeatureStatus(InteropFeature.CAMERA_FRONT, InteropConsentState.IDLE),
    InteropFeatureStatus(InteropFeature.CAMERA_BACK, InteropConsentState.EXPIRED, detailText = "授权已过期，可重新请求"),
    InteropFeatureStatus(InteropFeature.MIC, InteropConsentState.IDLE),
    InteropFeatureStatus(InteropFeature.APPS_USAGE, InteropConsentState.IDLE),
)

@Preview(name = "互通面板 · 浅色", showBackground = true, heightDp = 900)
@Composable
private fun InteropPanelPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            InteropPanelScreen(
                memberName = "妈妈",
                memberSubtitle = "家人组 · 在线",
                statuses = previewStatuses(),
                onFeatureClick = {},
                onStopFeature = {},
                onBack = {},
            )
        }
    }
}

@Preview(
    name = "互通面板 · 深色",
    showBackground = true,
    heightDp = 900,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun InteropPanelPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            InteropPanelScreen(
                memberName = "妈妈",
                memberSubtitle = "家人组 · 在线",
                statuses = previewStatuses(),
                onFeatureClick = {},
                onStopFeature = {},
                onBack = {},
            )
        }
    }
}

@Preview(name = "互通面板 · 付费未购", showBackground = true, heightDp = 900)
@Composable
private fun InteropPanelPreviewLocked() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            InteropPanelScreen(
                memberName = "妈妈",
                memberSubtitle = "家人组 · 在线",
                statuses = previewStatuses(),
                onFeatureClick = {},
                onStopFeature = {},
                onBack = {},
                paidFeaturesUnlocked = false,
                onPaidFeatureLockedClick = {},
                onPaywallClick = {},
                onInviteClick = {},
                onBindDeviceClick = {},
                inviteDiscountText = "已邀请 5 人 · 已减 ¥10 · 应付 ¥40",
            )
        }
    }
}
