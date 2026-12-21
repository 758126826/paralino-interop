package app.paralino.android.interop.ui.masking

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.paralino.android.BuildConfig
import app.paralino.android.interop.masking.MaskingSettings
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 敏感内容屏蔽设置卡（第五阶段 C 组）：总开关 + 三个子开关。
 * 与保存库 / 应用锁设置卡同骨架（20dp 圆角 surface 卡 + 图标开关行）。
 *
 * 铁律落地：
 * - 默认全开（[MaskingSettings] 默认值）；关闭总开关必须二次确认，
 *   弹窗明示验证码等可能被对方看到 / 保存，确认后经审计回调上报；
 * - 识别不是 100%：文案写清，识别不确定时默认整屏屏蔽（failClosed，
 *   不在 UI 暴露关闭入口）；
 * - 只能手机主人调整：[canEdit] 为 false 时全部禁用并明示原因，
 *   观看端 / 对方无权改这台手机的屏蔽设置。
 *
 * 无状态：[settings] 由上层经 MaskingSettingsStore.load() 传入，
 * 变更经 [onSettingsChange] 回报完整新设置（上层 save + 下发引擎）。
 */

/** 屏蔽设置变更的审计回调。接入层实现并写入审计日志，UI 不直接落盘。 */
interface MaskingSettingsAuditCallback {
    /** 主人在二次确认弹窗中确认关闭总开关时调用（关闭生效前）。 */
    fun onMaskingMasterDisabledConfirmed()

    /** 总开关重新打开时调用。 */
    fun onMaskingMasterEnabled() {}

    /** 子开关变更时调用，[option] 为字段名（maskSensitiveApps / ocrEnabled / maskAlbumOnSave）。 */
    fun onMaskingOptionChanged(option: String, enabled: Boolean) {}
}

/**
 * @param canEdit 是否为手机主人本人操作；false 时开关全部禁用（对方不能改）。
 * @param onOpenSecurityExplain 点「为什么要屏蔽？」入口；传 null 不显示入口行。
 */
@Composable
fun MaskingSettingsCard(
    settings: MaskingSettings,
    onSettingsChange: (MaskingSettings) -> Unit,
    modifier: Modifier = Modifier,
    canEdit: Boolean = true,
    auditCallback: MaskingSettingsAuditCallback? = null,
    onOpenSecurityExplain: (() -> Unit)? = null,
) {
    var showDisableConfirm by remember { mutableStateOf(false) }
    val subEnabled = canEdit && settings.enabled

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
                text = L10n.t("敏感内容屏蔽"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            if (settings.enabled) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(AppColors.accent),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = L10n.t("保护中"),
                        style = MaterialTheme.typography.caption.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = interopAccentContent(),
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("共享屏幕 / 相册时，验证码、银行卡、身份证、密码等敏感内容") +
                L10n.t("在离开这台手机之前就被打码，对方看到的是打码后的画面。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 18.sp,
            ),
        )
        if (BuildConfig.fdroidEdition) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("免费版无 OCR 文字识别：为防敏感内容泄露，共享屏幕 / 截屏时整屏屏蔽") +
                    L10n.t("（银行、短信等敏感应用同样整屏），不会发送原文。") +
                    L10n.t("这是免费精简版的功能取舍，不是故障；其余功能不受影响。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                    lineHeight = 18.sp,
                ),
            )
        }
        Spacer(Modifier.height(18.dp))

        // 总开关：关闭需二次确认，不直接生效
        MaskingSwitchRow(
            icon = CoreAppIcons.VisibilityOff.asPainterResource(),
            title = L10n.t("自动屏蔽敏感内容"),
            subtitle = if (settings.enabled) {
                L10n.t("共享时自动打码，默认打开，建议一直开着")
            } else {
                L10n.t("已关闭：验证码等可能被对方看到或保存")
            },
            checked = settings.enabled,
            enabled = canEdit,
            onCheckedChange = { wantEnabled ->
                if (wantEnabled) {
                    onSettingsChange(settings.copy(enabled = true))
                    auditCallback?.onMaskingMasterEnabled()
                } else {
                    showDisableConfirm = true
                }
            },
        )

        if (!settings.enabled) {
            Spacer(Modifier.height(14.dp))
            MaskingBanner(
                text = L10n.t("屏蔽已关闭。共享时验证码、银行卡、密码等内容可能被对方") +
                    L10n.t("直接看到，对方获准保存时还可能被存进其保存库。"),
                danger = true,
            )
        }
        if (!canEdit) {
            Spacer(Modifier.height(14.dp))
            MaskingBanner(
                text = L10n.t("只有这台手机的主人能调整屏蔽设置，观看的一方不能关闭屏蔽。"),
                danger = false,
            )
        }

        Spacer(Modifier.height(16.dp))
        MaskingDivider()
        Spacer(Modifier.height(16.dp))

        MaskingSwitchRow(
            icon = CoreAppIcons.Lock.asPainterResource(),
            title = L10n.t("敏感应用整屏屏蔽"),
            subtitle = L10n.t("打开银行、支付、密码管理等敏感应用时，整屏不给对方看"),
            checked = settings.maskSensitiveApps,
            enabled = subEnabled,
            onCheckedChange = {
                onSettingsChange(settings.copy(maskSensitiveApps = it))
                auditCallback?.onMaskingOptionChanged("maskSensitiveApps", it)
            },
        )
        Spacer(Modifier.height(16.dp))
        MaskingSwitchRow(
            icon = CoreAppIcons.Search.asPainterResource(),
            title = L10n.t("识别验证码等数字"),
            subtitle = L10n.t("自动认出画面里的验证码、卡号、身份证号并局部打码"),
            checked = settings.ocrEnabled,
            enabled = subEnabled,
            onCheckedChange = {
                onSettingsChange(settings.copy(ocrEnabled = it))
                auditCallback?.onMaskingOptionChanged("ocrEnabled", it)
            },
        )
        Spacer(Modifier.height(16.dp))
        MaskingSwitchRow(
            icon = CoreAppIcons.LibraryBooks.asPainterResource(),
            title = L10n.t("相册保存时打码"),
            subtitle = L10n.t("对方保存照片到其保存库前，先把照片里的敏感内容打码"),
            checked = settings.maskAlbumOnSave,
            enabled = subEnabled,
            onCheckedChange = {
                onSettingsChange(settings.copy(maskAlbumOnSave = it))
                auditCallback?.onMaskingOptionChanged("maskAlbumOnSave", it)
            },
        )

        Spacer(Modifier.height(16.dp))
        MaskingSwitchRow(
            icon = CoreAppIcons.VisibilityOff.asPainterResource(),
            title = L10n.t("摄像头画面马赛克遮蔽"),
            subtitle = L10n.t("打开后摄像头共享与录像只发出马赛克画面，对方看不清人脸和纸面文字；") +
                L10n.t("默认关，家人需要看清画面时不要打开。打开立刻对下一次摄像头共享生效。"),
            checked = settings.cameraMosaic,
            enabled = canEdit,
            onCheckedChange = {
                onSettingsChange(settings.copy(cameraMosaic = it))
                auditCallback?.onMaskingOptionChanged("cameraMosaic", it)
            },
        )

        Spacer(Modifier.height(16.dp))
        MaskingDivider()
        Spacer(Modifier.height(14.dp))

        // 诚实说明：识别非 100% + 不确定默认屏蔽 + 只能主人调整
        Text(
            text = L10n.t("说明：自动识别不是百分之百准确，认不准时默认整屏屏蔽（宁可多挡，") +
                L10n.t("不冒险漏放）。屏蔽只能由这台手机的主人在这里调整，对方改不了；") +
                L10n.t("关闭总开关需要主人二次确认并会留下记录。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 18.sp,
            ),
        )

        if (onOpenSecurityExplain != null) {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colors.background)
                    .clickable(onClick = onOpenSecurityExplain)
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
                        painter = CoreAppIcons.InfoCircle.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                        tint = interopAccentContent(),
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = L10n.t("为什么要屏蔽？安全说明"),
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = L10n.t("系统弹窗、验证码打码、谁能看到什么、如何撤销"),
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

    if (showDisableConfirm) {
        MaskingDisableConfirmDialog(
            onConfirm = {
                showDisableConfirm = false
                auditCallback?.onMaskingMasterDisabledConfirmed()
                onSettingsChange(settings.copy(enabled = false))
            },
            onDismiss = { showDisableConfirm = false },
        )
    }
}

/** 关闭总开关二次确认：后果写清，点外侧 / 返回 = 取消，绝不等于确认关闭。 */
@Composable
private fun MaskingDisableConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colors.background,
            elevation = 8.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(AppColors.redMain.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = CoreAppIcons.Warning.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(27.dp),
                        tint = AppColors.redMain,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = L10n.t("关闭敏感内容屏蔽？"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = L10n.t("关闭后，共享屏幕 / 相册时验证码、银行卡号、身份证号、") +
                        L10n.t("密码等内容不再打码，可能被对方直接看到；对方获准保存时，") +
                        L10n.t("还可能把这些内容保存到其手机中随时查看。\n\n") +
                        L10n.t("这次关闭会留下记录。之后可随时在本页重新打开。"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                        lineHeight = 20.sp,
                    ),
                )
                Spacer(Modifier.height(20.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    InteropPrimaryButton(
                        text = L10n.t("保持屏蔽"),
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(AppColors.redMain)
                            .clickable(onClick = onConfirm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = L10n.t("仍要关闭"),
                            style = MaterialTheme.typography.button.copy(
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** 带图标方块的开关行（同保存库 / 应用锁骨架；整行可点，语义为 Switch）。 */
@Composable
private fun MaskingSwitchRow(
    icon: Painter,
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

/** 提示横幅：danger 红 / 提醒金。 */
@Composable
private fun MaskingBanner(text: String, danger: Boolean) {
    val bg = if (danger) {
        AppColors.redMain.copy(alpha = 0.10f)
    } else {
        AppColors.highlightGold.copy(alpha = 0.18f)
    }
    val fg = if (danger) AppColors.redMain else interopGoldContent()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = CoreAppIcons.Warning.asPainterResource(),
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
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MaskingDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colors.onSurface.copy(alpha = 0.08f)),
    )
}

@Preview(name = "屏蔽设置卡 · 浅色（全开）", showBackground = true, heightDp = 860)
@Composable
private fun MaskingSettingsPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                MaskingSettingsCard(
                    settings = MaskingSettings(),
                    onSettingsChange = {},
                    onOpenSecurityExplain = {},
                )
            }
        }
    }
}

@Preview(
    name = "屏蔽设置卡 · 深色（已关闭）",
    showBackground = true,
    heightDp = 860,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun MaskingSettingsPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                MaskingSettingsCard(
                    settings = MaskingSettings(enabled = false),
                    onSettingsChange = {},
                    onOpenSecurityExplain = {},
                )
            }
        }
    }
}
