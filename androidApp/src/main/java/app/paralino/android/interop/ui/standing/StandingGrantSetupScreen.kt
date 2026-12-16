package app.paralino.android.interop.ui.standing

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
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
import androidx.compose.material.CircularProgressIndicator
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
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.iconPainter
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 常设授权设置页：配对 / 添加设备成功后的一步（也可从设置里为新设备开通）。
 *
 * 文案铁律落地：
 * - 顶部明示「一次同意、长期有效、随时可撤销」；
 * - 明示系统硬弹窗无法免除：屏幕共享 / 截屏每次系统弹窗必弹（安卓规则），
 *   摄像头 / 麦克风 / 相册 / 定位 / 使用情况首次授权后不再弹；
 *   常设授权只免我方确认窗；
 * - 明示自动执行时发通知「XX 正在查看你的屏幕，点击停止」；
 * - 底部再次明示随时撤销入口（设置 → 常设授权管理，一键撤销）。
 *
 * 交互规则：
 * - 十二功能逐项开关，首次默认全开；保存开关默认开、可单独关；
 * - 有效期三档单选；时间段可选（默认全天），起止时刻由接入层拉
 *   系统时间选择器回填；
 * - 确认按钮时间段合法即可用，全关保存 = 撤销；不想开通必须点
 *   「暂不设置，跳过」明确跳过，不做默认开通、不做静默跳过。
 *
 * 无状态：[state] 由接入层传入，变更经 [callbacks] 上报后回填。
 * 编辑模式复用本文件的 [StandingGrantForm]，见 StandingGrantEditScreen.kt。
 */
@Composable
fun StandingGrantSetupScreen(
    state: StandingGrantFormState,
    callbacks: StandingGrantFormCallbacks,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
) {
    StandingGrantForm(
        state = state,
        callbacks = callbacks,
        mode = StandingGrantFormMode.SETUP,
        modifier = modifier,
        showBack = showBack,
    )
}

/**
 * 设置 / 编辑共用表单。模式差异只在标题、版本提示与底部按钮：
 * SETUP 有「暂不设置，跳过」；EDIT 显示版本递增提示、无跳过。
 */
@Composable
internal fun StandingGrantForm(
    state: StandingGrantFormState,
    callbacks: StandingGrantFormCallbacks,
    mode: StandingGrantFormMode,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
) {
    val isEdit = mode == StandingGrantFormMode.EDIT
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        // 顶部：返回 + 标题
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showBack) {
                StandingBackButton(onBack = callbacks::onBack)
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isEdit) L10n.t("修改常设授权") else L10n.t("常设授权"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (isEdit) {
                        L10n.t("改完保存即生效，对方设备会收到新版本")
                    } else {
                        L10n.t("配对完成 · 要不要给这台设备开通常设授权")
                    },
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(18.dp))

        // 设备卡
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colors.surface)
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StandingDeviceAvatar(deviceName = state.deviceName)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.deviceName,
                    style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.summaryText,
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        lineHeight = 17.sp,
                    ),
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        // 铁律说明卡：一次同意 / 系统弹窗 / 自动执行通知
        StandingIronLawCard(peerName = state.deviceName)
        Spacer(Modifier.height(14.dp))

        if (isEdit && state.version != null) {
            StandingBanner(
                text = L10n.tp(L10n.t("当前授权版本 v"), (state.version), L10n.t("，保存后递增为 v"), (state.version + 1), "；") +
                    L10n.t("旧版本随即失效，对方只能按新设置自动执行。"),
                kind = StandingBannerKind.INFO,
            )
            Spacer(Modifier.height(14.dp))
        }
        if (state.errorMessage != null) {
            StandingBanner(text = state.errorMessage, kind = StandingBannerKind.ERROR)
            Spacer(Modifier.height(14.dp))
        }

        // 十二功能逐项开关
        StandingSectionCard(
            icon = CoreAppIcons.ShieldLock.asPainterResource(),
            title = L10n.t("允许自动执行的功能"),
            subtitle = L10n.t("打开的项，之后对方请求时不再弹我方确认窗，直接执行并发通知；") +
                L10n.t("没打开的项仍逐次弹确认窗，由你当场决定。"),
        ) {
            state.orderedItems.forEachIndexed { index, item ->
                if (index > 0) {
                    Spacer(Modifier.height(14.dp))
                    StandingDivider()
                    Spacer(Modifier.height(14.dp))
                }
                StandingSwitchRow(
                    icon = item.feature.iconPainter(),
                    title = item.title,
                    subtitle = item.feature.standingSwitchSubtitle,
                    checked = item.enabled,
                    onCheckedChange = { callbacks.onFeatureToggle(item.feature, it) },
                    enabled = !state.isSaving,
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        // 保存开关：独立决定，默认关
        StandingSectionCard(
            icon = CoreAppIcons.Save.asPainterResource(),
            title = L10n.t("允许对方保存"),
            subtitle = L10n.t("与上面的查看开关是两个独立决定，默认关。"),
        ) {
            StandingSwitchRow(
                icon = CoreAppIcons.DownloadArrow.asPainterResource(),
                title = L10n.t("允许保存到对方手机"),
                subtitle = if (state.saveAllowed) {
                    L10n.t("已允许：对方可将自动执行的内容保存到其手机中随时查看，") +
                        L10n.t("保存、查看、删除、导出都会留下双方可见的记录。") +
                        L10n.t("截屏完整显示；验证码等敏感内容在源头已屏蔽，") +
                        L10n.t("保存下来的也是屏蔽后的画面。")
                } else {
                    L10n.t("不允许：对方只能查看，不能把内容保存到其手机中随时查看")
                },
                checked = state.saveAllowed,
                onCheckedChange = callbacks::onSaveAllowedChange,
                enabled = !state.isSaving,
            )
        }
        Spacer(Modifier.height(14.dp))

        // 有效期三档
        StandingSectionCard(
            icon = CoreAppIcons.AccessTime.asPainterResource(),
            title = L10n.t("有效期"),
            subtitle = state.validity.description,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StandingValidityOption.entries.forEach { option ->
                    StandingChip(
                        label = option.label,
                        selected = state.validity == option,
                        onClick = { callbacks.onValidityChange(option) },
                        enabled = !state.isSaving,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // 时间段（可选）
        StandingSectionCard(
            icon = CoreAppIcons.NotificationsActive.asPainterResource(),
            title = L10n.t("每天的时间段"),
            subtitle = L10n.t("可选，不选默认全天、照样能开通。选了则只在时间段内") +
                L10n.t("自动执行；时间段外回到逐次确认窗，由你当场决定。"),
        ) {
            StandingSwitchRow(
                icon = CoreAppIcons.AccessTime.asPainterResource(),
                title = L10n.t("限定时间段"),
                subtitle = state.timeWindow.label,
                checked = state.timeWindow.enabled,
                onCheckedChange = callbacks::onTimeWindowEnabledChange,
                enabled = !state.isSaving,
            )
            if (state.timeWindow.enabled) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StandingTimePickBox(
                        label = L10n.t("开始"),
                        timeText = formatMinuteOfDay(state.timeWindow.startMinuteOfDay),
                        enabled = !state.isSaving,
                        onClick = callbacks::onPickStartTime,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "–",
                        style = MaterialTheme.typography.subtitle1.copy(
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                        ),
                    )
                    StandingTimePickBox(
                        label = if (state.timeWindow.isOvernight) L10n.t("次日结束") else L10n.t("结束"),
                        timeText = formatMinuteOfDay(state.timeWindow.endMinuteOfDay),
                        enabled = !state.isSaving,
                        onClick = callbacks::onPickEndTime,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (!state.timeWindow.isValid) {
                    Spacer(Modifier.height(12.dp))
                    StandingBanner(
                        text = L10n.t("开始和结束不能是同一时刻，请重新选择。"),
                        kind = StandingBannerKind.WARNING,
                    )
                } else if (state.timeWindow.isOvernight) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = L10n.t("结束早于开始，按跨夜计算（如 22:00 到次日 07:00）。"),
                        style = MaterialTheme.typography.body2.copy(
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        // 底部明示：随时撤销 + 系统弹窗（再次出现，不藏）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
                .padding(16.dp),
        ) {
            Icon(
                painter = CoreAppIcons.PrivacyTip.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = L10n.t("随时可撤销：之后在「设置 → 常设授权管理」里一键撤销，立即生效。") +
                    L10n.t("常设授权只免我方确认窗，免不了系统弹窗——屏幕共享 / 截屏每次系统弹窗必弹") +
                    L10n.t("（安卓规则，无法免除）；摄像头 / 麦克风 / 相册 / 定位 / 使用情况首次授权后不再弹。"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                    lineHeight = 20.sp,
                ),
            )
        }
        Spacer(Modifier.height(18.dp))

        if (state.timeWindow.enabled && !state.timeWindow.isValid) {
            Text(
                text = L10n.t("时间段开始和结束不能是同一时刻：改一下时间，") +
                    L10n.t("或关掉「限定时间段」按全天开通。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    lineHeight = 17.sp,
                ),
            )
            Spacer(Modifier.height(10.dp))
        }
        if (state.enabledCount == 0) {
            Text(
                text = if (isEdit) {
                    L10n.t("已全部关闭：点「保存修改」即撤销长期授权，") +
                        L10n.t("以后每次请求都逐次确认。")
                } else {
                    L10n.t("已全部关闭：一项都不想开，就点「暂不设置，跳过」。")
                },
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    lineHeight = 17.sp,
                ),
            )
            Spacer(Modifier.height(10.dp))
        }

        // 底部按钮：跳过（仅设置）+ 确认
        Row(modifier = Modifier.fillMaxWidth()) {
            if (!isEdit) {
                InteropSecondaryButton(
                    text = L10n.t("暂不设置，跳过"),
                    onClick = callbacks::onSkip,
                    enabled = !state.isSaving,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
            }
            if (state.isSaving) {
                Box(
                    modifier = Modifier
                        .weight(1.3f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.accentDark.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = L10n.t("保存中…"),
                            style = MaterialTheme.typography.button.copy(
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
            } else {
                InteropPrimaryButton(
                    text = if (isEdit) {
                        L10n.t("保存修改")
                    } else {
                        L10n.tp(L10n.t("开通常设授权（"), (state.enabledCount), L10n.t(" 项）"))
                    },
                    onClick = callbacks::onConfirm,
                    // 不用 disabled 静默吞点击：没开项/时间段不对时
                    // 点下去由宿主弹窗说清原因（第二十八阶段问题 2）。
                    enabled = !state.isSaving,
                    icon = CoreAppIcons.Check.asPainterResource(),
                    modifier = Modifier.weight(1.3f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (isEdit) {
                L10n.t("保存即递增授权版本并同步给对方设备，旧设置随即失效")
            } else {
                L10n.t("跳过不会影响配对，之后仍可在设置里随时开通；不开通时每次都逐次确认")
            },
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 铁律说明卡：一次同意 / 系统弹窗 / 自动执行通知，三条要点。 */
@Composable
internal fun StandingIronLawCard(peerName: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                AppColors.accentDark.copy(
                    alpha = if (MaterialTheme.colors.isLight) 0.10f else 0.24f,
                ),
            )
            .padding(18.dp),
    ) {
        Text(
            text = L10n.t("一次同意、长期有效、随时可撤销"),
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
                color = interopAccentContent(),
            ),
        )
        Spacer(Modifier.height(10.dp))
        StandingBullet(
            L10n.t("开通后，对方请求已打开的功能时，不再弹我方确认窗，直接执行；") +
                L10n.t("你随时可以在设置里修改或一键撤销，立即生效。"),
        )
        Spacer(Modifier.height(8.dp))
        StandingBullet(
            L10n.t("系统硬弹窗无法免除：屏幕共享 / 截屏每次系统弹窗必弹（安卓规则），") +
                L10n.t("需你在系统弹窗里点确认；摄像头 / 麦克风 / 相册 / 定位 / 使用情况") +
                L10n.t("首次授权后不再弹。常设授权只免我方确认窗。"),
        )
        Spacer(Modifier.height(8.dp))
        StandingBullet(
            L10n.t("自动执行时你的手机会发通知，如「") +
                StandingAutoExecNotificationCopy.title(peerName, InteropFeature.SCREEN_LIVE) +
                L10n.t("」，点「停止」可立即结束本次查看，不会静默执行。"),
        )
    }
}

/** 说明要点行：小圆点 + 文字（同确认弹窗要点行）。 */
@Composable
internal fun StandingBullet(text: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(AppColors.accent),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.80f),
                lineHeight = 20.sp,
            ),
        )
    }
}

/** 分区卡：20dp 圆角 surface 卡 + 图标标题 + 副标题 + 内容。 */
@Composable
internal fun StandingSectionCard(
    icon: androidx.compose.ui.graphics.painter.Painter,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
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
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 18.sp,
            ),
        )
        Spacer(Modifier.height(16.dp))
        content()
    }
}

/** 时间段起止时刻选择框：点击回调接入层拉系统时间选择器。 */
@Composable
private fun StandingTimePickBox(
    label: String,
    timeText: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.background)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = timeText,
            style = MaterialTheme.typography.h6.copy(
                fontWeight = FontWeight.Bold,
                color = if (enabled) {
                    interopAccentContent()
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.42f)
                },
            ),
        )
    }
}

internal val previewStandingFormCallbacks = object : StandingGrantFormCallbacks {
    override fun onFeatureToggle(feature: InteropFeature, enabled: Boolean) = Unit
    override fun onSaveAllowedChange(allowed: Boolean) = Unit
    override fun onValidityChange(option: StandingValidityOption) = Unit
    override fun onTimeWindowEnabledChange(enabled: Boolean) = Unit
    override fun onPickStartTime() = Unit
    override fun onPickEndTime() = Unit
    override fun onConfirm() = Unit
    override fun onSkip() = Unit
    override fun onBack() = Unit
}

internal fun previewStandingFormState(): StandingGrantFormState = StandingGrantFormState(
    deviceName = L10n.t("妈妈的手机"),
    items = defaultStandingFeatureItems().map {
        it.copy(
            enabled = it.feature in listOf(
                InteropFeature.LOCATION,
                InteropFeature.SCREEN_LIVE,
                InteropFeature.APPS_USAGE,
            ),
        )
    },
    saveAllowed = false,
    validity = StandingValidityOption.THIRTY_DAYS,
    timeWindow = StandingTimeWindow(enabled = true, startMinuteOfDay = 8 * 60, endMinuteOfDay = 22 * 60),
)

@Preview(name = L10n.t("常设授权设置 · 浅色"), showBackground = true, heightDp = 1600)
@Composable
private fun StandingSetupPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            StandingGrantSetupScreen(
                state = previewStandingFormState(),
                callbacks = previewStandingFormCallbacks,
            )
        }
    }
}

@Preview(
    name = L10n.t("常设授权设置 · 深色"),
    showBackground = true,
    heightDp = 1600,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun StandingSetupPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            StandingGrantSetupScreen(
                state = previewStandingFormState().copy(
                    items = defaultStandingFeatureItems(),
                    validity = StandingValidityOption.UNTIL_REVOKED,
                    timeWindow = StandingTimeWindow(),
                ),
                callbacks = previewStandingFormCallbacks,
            )
        }
    }
}
