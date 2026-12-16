package app.paralino.android.interop.ui.standing

import app.paralino.android.utils.L10n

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 常设授权管理页（设置 → 常设授权管理）：按设备列表展示全部常设授权。
 *
 * 文案铁律落地：顶部明示「一次同意、长期有效、随时可撤销」与系统弹窗
 * 无法免除；每台设备卡片明示状态徽章、到期倒计时、已开通范围、
 * 保存 / 时间段 / 版本；已撤销 / 已过期明确展示（灰卡 + 终态文案），
 * 不悄悄消失。
 *
 * 交互规则：
 * - 生效中 / 即将到期：修改、续期、一键撤销；撤销与续期都二次确认，
 *   续期先选新档位再确认；
 * - 已过期：续期（重新生效）或重新设置；已撤销：只能重新设置，
 *   不提供「恢复」捷径（重新同意走完整设置流程）；
 * - 二次确认的待确认对象只存本页瞬时状态，确认后经回调上报，
 *   核心层执行并回填新列表。
 *
 * 无状态（除弹窗瞬时状态）：[grants] 与 [nowMillis] 由接入层传入，
 * 倒计时按 [nowMillis] 计算；接入层宜每分钟刷新 nowMillis。
 *
 * @param showAddDevice 是否展示「为新设备设置常设授权」入口
 *   （回调走 [StandingGrantManageCallbacks.onAddDevice]）。
 */
@Composable
fun StandingGrantManageScreen(
    grants: List<StandingGrantSummary>,
    nowMillis: Long,
    callbacks: StandingGrantManageCallbacks,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
    showAddDevice: Boolean = true,
) {
    var revokeTarget by remember { mutableStateOf<StandingGrantSummary?>(null) }
    var renewTarget by remember { mutableStateOf<StandingGrantSummary?>(null) }

    val activeCount = grants.count {
        it.status == StandingGrantStatus.ACTIVE ||
            it.status == StandingGrantStatus.EXPIRING_SOON
    }
    val expiringCount = grants.count { it.status == StandingGrantStatus.EXPIRING_SOON }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showBack) {
                StandingBackButton(onBack = callbacks::onBack)
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("常设授权管理"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.t("一次同意、长期有效、随时可撤销"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(18.dp))

        StandingIronLawCard(peerName = L10n.t("对方"))
        Spacer(Modifier.height(14.dp))

        if (expiringCount > 0) {
            StandingBanner(
                text = L10n.tp(L10n.t("有 "), (expiringCount), L10n.t(" 台设备的常设授权即将到期，过期后回到逐次确认；")) +
                    L10n.t("需要继续自动执行的，请提前续期。"),
                kind = StandingBannerKind.WARNING,
            )
            Spacer(Modifier.height(14.dp))
        }

        if (grants.isEmpty()) {
            StandingManageEmptyState(
                showAddDevice = showAddDevice,
                onAddDevice = callbacks::onAddDevice,
            )
        } else {
            Text(
                text = L10n.tp(L10n.t("共 "), (grants.size), L10n.t(" 台设备 · "), (activeCount), L10n.t(" 台生效中")),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = L10n.t("撤销立即生效：撤销后对方再请求，一律回到逐次确认窗。"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
            Spacer(Modifier.height(16.dp))

            grants.forEach { grant ->
                StandingGrantCard(
                    grant = grant,
                    nowMillis = nowMillis,
                    onEdit = { callbacks.onEdit(grant) },
                    onRenew = { renewTarget = grant },
                    onRevoke = { revokeTarget = grant },
                    onSetupAgain = { callbacks.onSetupAgain(grant) },
                )
                Spacer(Modifier.height(14.dp))
            }

            if (showAddDevice) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colors.surface)
                        .clickable(onClick = callbacks::onAddDevice)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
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
                            painter = CoreAppIcons.ShieldLock.asPainterResource(),
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                            tint = interopAccentContent(),
                        )
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = L10n.t("为新设备设置常设授权"),
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                        Text(
                            text = L10n.t("新设备配对时也会询问，这里可随时补开"),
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

    // 一键撤销二次确认：后果写清，点外侧 = 取消
    revokeTarget?.let { grant ->
        StandingConfirmDialog(
            icon = CoreAppIcons.Block.asPainterResource(),
            title = L10n.tp(L10n.t("撤销对"), (grant.deviceName), L10n.t("的常设授权？")),
            message = L10n.t("撤销立即生效：之后对方再请求") +
                grant.enabledFeatures.joinToString("、") { it.title } +
                L10n.t("，一律回到逐次确认窗，由你当场决定；正在进行的查看也会被停止。") +
                L10n.t("想恢复需要重新走一遍常设授权设置。"),
            confirmText = L10n.t("确认撤销"),
            danger = true,
            onConfirm = {
                revokeTarget = null
                callbacks.onRevoke(grant)
            },
            onDismiss = { revokeTarget = null },
        )
    }

    // 续期二次确认：先选新档位，再确认
    renewTarget?.let { grant ->
        StandingRenewDialog(
            grant = grant,
            onConfirm = { option ->
                renewTarget = null
                callbacks.onRenew(grant, option)
            },
            onDismiss = { renewTarget = null },
        )
    }
}

/** 单台设备的授权卡片。终态（已撤销 / 已过期）灰显但完整展示。 */
@Composable
private fun StandingGrantCard(
    grant: StandingGrantSummary,
    nowMillis: Long,
    onEdit: () -> Unit,
    onRenew: () -> Unit,
    onRevoke: () -> Unit,
    onSetupAgain: () -> Unit,
) {
    val isTerminal = grant.isTerminal
    val isExpiring = grant.status == StandingGrantStatus.EXPIRING_SOON
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.background)
            .background(
                if (isTerminal) {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.05f)
                } else {
                    MaterialTheme.colors.surface
                },
            )
            .then(
                if (isExpiring) {
                    Modifier.border(
                        1.5.dp,
                        AppColors.highlightGold.copy(alpha = 0.65f),
                        RoundedCornerShape(20.dp),
                    )
                } else {
                    Modifier
                },
            )
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isTerminal) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colors.onSurface.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = grant.deviceName.trim().take(1).ifEmpty { "?" },
                        style = MaterialTheme.typography.h6.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                        ),
                    )
                }
            } else {
                StandingDeviceAvatar(deviceName = grant.deviceName)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = grant.deviceName,
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colors.onSurface.copy(
                            alpha = if (isTerminal) 0.62f else 1f,
                        ),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = grant.deviceSubtitle ?: grant.statusDetailText(nowMillis),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            StandingStatusPill(status = grant.status)
        }
        Spacer(Modifier.height(12.dp))

        // 到期倒计时 / 终态说明行
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.AccessTime.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = when (grant.status) {
                    StandingGrantStatus.EXPIRING_SOON ->
                        interopGoldContent()
                    StandingGrantStatus.EXPIRED -> AppColors.redMain
                    else -> MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
                },
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = grant.statusDetailText(nowMillis) +
                    L10n.tp(L10n.t(" · 有效期 "), (grant.validity.label), L10n.t(" · 版本 v"), (grant.version)),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when (grant.status) {
                        StandingGrantStatus.EXPIRING_SOON ->
                            if (MaterialTheme.colors.isLight) {
                                interopGoldContent()
                            } else {
                                AppColors.highlightGold
                            }
                        StandingGrantStatus.EXPIRED -> AppColors.redMain
                        else -> MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
                    },
                ),
            )
        }
        Spacer(Modifier.height(12.dp))

        // 已开通范围（终态展示曾经开通的范围）
        Text(
            text = if (isTerminal) L10n.t("曾经开通的功能") else L10n.t("已开通的功能"),
            style = MaterialTheme.typography.caption.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
        )
        Spacer(Modifier.height(8.dp))
        if (grant.enabledFeatures.isEmpty()) {
            Text(
                text = L10n.t("未开通任何功能"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        } else {
            // 徽章流式排布：每行最多 3 个，避免引入额外布局依赖
            grant.enabledFeatures.chunked(3).forEach { rowFeatures ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowFeatures.forEach { feature ->
                        StandingFeaturePill(feature = feature, dimmed = isTerminal)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }

        Text(
            text = buildString {
                append(grant.timeWindow.label)
                append(if (grant.saveAllowed) L10n.t(" · 允许对方保存") else L10n.t(" · 不允许保存"))
                if (grant.grantedAtMillis != null) {
                    append(L10n.tp(" · ", (formatStandingDate(grant.grantedAtMillis)), L10n.t("开通")))
                }
            },
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 17.sp,
            ),
        )
        if (grant.lastAutoExecText != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = grant.lastAutoExecText,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    lineHeight = 17.sp,
                ),
            )
        }
        Spacer(Modifier.height(16.dp))

        // 操作按钮：按状态切换
        when (grant.status) {
            StandingGrantStatus.ACTIVE, StandingGrantStatus.EXPIRING_SOON -> {
                Row(modifier = Modifier.fillMaxWidth()) {
                    InteropSecondaryButton(
                        text = L10n.t("修改"),
                        onClick = onEdit,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    InteropSecondaryButton(
                        text = L10n.t("续期"),
                        onClick = onRenew,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    InteropSecondaryButton(
                        text = L10n.t("一键撤销"),
                        onClick = onRevoke,
                        danger = true,
                        modifier = Modifier.weight(1.1f),
                    )
                }
            }
            StandingGrantStatus.EXPIRED -> {
                Row(modifier = Modifier.fillMaxWidth()) {
                    InteropSecondaryButton(
                        text = L10n.t("重新设置"),
                        onClick = onSetupAgain,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    InteropPrimaryButton(
                        text = L10n.t("续期重新生效"),
                        onClick = onRenew,
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }
            StandingGrantStatus.REVOKED -> {
                InteropSecondaryButton(
                    text = L10n.t("重新设置常设授权"),
                    onClick = onSetupAgain,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** 续期弹窗：选新档位 + 二次确认。续期从确认时刻起重新计算到期。 */
@Composable
private fun StandingRenewDialog(
    grant: StandingGrantSummary,
    onConfirm: (StandingValidityOption) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(grant.grantId) { mutableStateOf(grant.validity) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colors.background,
            elevation = 8.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(22.dp)) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(AppColors.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = CoreAppIcons.Refresh.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(27.dp),
                        tint = interopAccentContent(),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = L10n.tp(L10n.t("续期"), (grant.deviceName), L10n.t("的常设授权")),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = L10n.t("续期从现在起重新计算有效期，已开通的功能、保存与时间段设置不变；") +
                        L10n.t("续期后授权版本递增。一次同意、长期有效、随时可撤销——") +
                        L10n.t("续期后你仍可随时一键撤销。"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                        lineHeight = 20.sp,
                    ),
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StandingValidityOption.entries.forEach { option ->
                        StandingChip(
                            label = option.label,
                            selected = selected == option,
                            onClick = { selected = option },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = selected.description,
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
                Spacer(Modifier.height(20.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    InteropSecondaryButton(
                        text = L10n.t("取消"),
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    InteropPrimaryButton(
                        text = L10n.t("确认续期"),
                        onClick = { onConfirm(selected) },
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }
        }
    }
}

/** 空状态：没有常设授权时明确说明当前是逐次确认，不做静默空白。 */
@Composable
private fun StandingManageEmptyState(
    showAddDevice: Boolean,
    onAddDevice: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(AppColors.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.ShieldLock.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = interopAccentContent(),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = L10n.t("还没有常设授权"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = L10n.t("第一次互通申请会弹确认窗，由你当场决定；点同意一次开通全部12项+保存，之后申请直接进入、不再逐项弹窗。") +
                L10n.t("开通常设授权后，已打开的功能一次同意、长期有效、随时可撤销，") +
                L10n.t("自动执行时发通知可点击停止。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                lineHeight = 20.sp,
            ),
        )
        if (showAddDevice) {
            Spacer(Modifier.height(18.dp))
            InteropPrimaryButton(
                text = L10n.t("为设备设置常设授权"),
                onClick = onAddDevice,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

internal val previewStandingManageCallbacks = object : StandingGrantManageCallbacks {
    override fun onEdit(grant: StandingGrantSummary) = Unit
    override fun onRenew(grant: StandingGrantSummary, option: StandingValidityOption) = Unit
    override fun onRevoke(grant: StandingGrantSummary) = Unit
    override fun onSetupAgain(grant: StandingGrantSummary) = Unit
    override fun onAddDevice() = Unit
    override fun onBack() = Unit
}

internal fun previewStandingGrants(nowMillis: Long): List<StandingGrantSummary> {
    val day = 24L * 60 * 60 * 1000
    return listOf(
        StandingGrantSummary(
            grantId = "grant-mom",
            deviceId = "device-mom",
            deviceName = L10n.t("妈妈的手机"),
            deviceSubtitle = L10n.t("家人组 · 在线"),
            status = StandingGrantStatus.ACTIVE,
            enabledFeatures = listOf(
                InteropFeature.LOCATION,
                InteropFeature.SCREEN_LIVE,
                InteropFeature.APPS_USAGE,
            ),
            saveAllowed = false,
            validity = StandingValidityOption.THIRTY_DAYS,
            timeWindow = StandingTimeWindow(
                enabled = true,
                startMinuteOfDay = 8 * 60,
                endMinuteOfDay = 22 * 60,
            ),
            grantedAtMillis = nowMillis - 7 * day,
            expiresAtMillis = nowMillis + 23 * day,
            version = 3,
            lastAutoExecText = L10n.t("最近自动执行：今天 09:12 查看了位置（已发通知）"),
        ),
        StandingGrantSummary(
            grantId = "grant-dad",
            deviceId = "device-dad",
            deviceName = L10n.t("爸爸的手机"),
            deviceSubtitle = L10n.t("家人组 · 离线"),
            status = StandingGrantStatus.EXPIRING_SOON,
            enabledFeatures = listOf(InteropFeature.LOCATION, InteropFeature.ALBUM),
            saveAllowed = true,
            validity = StandingValidityOption.NINETY_DAYS,
            grantedAtMillis = nowMillis - 85 * day,
            expiresAtMillis = nowMillis + 5 * day,
            version = 1,
        ),
        StandingGrantSummary(
            grantId = "grant-old",
            deviceId = "device-old",
            deviceName = L10n.t("旧手机"),
            status = StandingGrantStatus.EXPIRED,
            enabledFeatures = listOf(InteropFeature.CAMERA_FRONT, InteropFeature.MIC),
            validity = StandingValidityOption.THIRTY_DAYS,
            grantedAtMillis = nowMillis - 40 * day,
            expiresAtMillis = nowMillis - 10 * day,
            version = 2,
        ),
        StandingGrantSummary(
            grantId = "grant-revoked",
            deviceId = "device-revoked",
            deviceName = L10n.t("弟弟的手机"),
            status = StandingGrantStatus.REVOKED,
            enabledFeatures = listOf(InteropFeature.SCREEN_CAPTURE),
            validity = StandingValidityOption.UNTIL_REVOKED,
            grantedAtMillis = nowMillis - 60 * day,
            revokedAtMillis = nowMillis - 2 * day,
            version = 4,
        ),
    )
}

@Preview(name = L10n.t("常设授权管理 · 浅色"), showBackground = true, heightDp = 1800)
@Composable
private fun StandingManagePreviewLight() {
    val now = System.currentTimeMillis()
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            StandingGrantManageScreen(
                grants = previewStandingGrants(now),
                nowMillis = now,
                callbacks = previewStandingManageCallbacks,
            )
        }
    }
}

@Preview(
    name = L10n.t("常设授权管理 · 深色"),
    showBackground = true,
    heightDp = 1800,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun StandingManagePreviewDark() {
    val now = System.currentTimeMillis()
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            StandingGrantManageScreen(
                grants = previewStandingGrants(now).take(2),
                nowMillis = now,
                callbacks = previewStandingManageCallbacks,
            )
        }
    }
}
