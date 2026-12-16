package app.paralino.android.interop.ui.vault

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.formatInteropDuration
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.vault.VaultItem
import app.paralino.android.interop.vault.VaultItemType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 保存库（Vault）UI 共用件：图标映射、格式化、筛选 chip、开关行、二次确认弹窗。
 *
 * 铁律（与第二阶段一致，不可违背）：
 * - 保存需对方事先同意：只有授权票据里明确同意保存（saveAllowed）的内容才能进保存库，
 *   界面处处明示，不做任何静默保存 / 隐藏入口；
 * - 导出 = 脱离加密保护，必须二次确认并把后果写清；
 * - 删除 / 清空必须二次确认。
 *
 * 风格与第二阶段 UI 完全一致：Material2、AppColors accent 嫩粉 0xFFFF8FAB / 深玫红 0xFFC9184A（白玉底）、
 * Montserrat（经 MaterialTheme.typography）、16–20dp 圆角卡片、胶囊按钮、
 * 深浅色跟随 MaterialTheme、零新增依赖、图标只用原作者 CoreAppIcons。
 * 全部无状态 Composable：状态由参数传入，动作经回调上报。
 */

/**
 * 类型图标集中映射。CoreAppIcons 缺：相册照片 / 截屏 / 录屏 / 摄像头录制 /
 * 录音 / 播放 / 暂停专用图标，用语义最接近的已有图标替代（与第二阶段
 * InteropFeature.iconPainter 的映射保持一致），补图标时只改这里。
 */
@Composable
internal fun VaultItemType.iconPainter(): Painter = when (this) {
    VaultItemType.LOCATION -> CoreAppIcons.ShareLocation.asPainterResource()
    // 无相册/照片图标：LibraryBooks（图册）替代，同第二阶段相册入口
    VaultItemType.ALBUM_PHOTO -> CoreAppIcons.LibraryBooks.asPainterResource()
    // 无截屏图标：Visibility（画面）替代，同第二阶段截屏入口
    VaultItemType.SCREENSHOT -> CoreAppIcons.Visibility.asPainterResource()
    // 无录屏图标：PhoneAndroid（手机屏幕）替代，同第二阶段屏幕入口
    VaultItemType.SCREEN_RECORD -> CoreAppIcons.PhoneAndroid.asPainterResource()
    // 无摄像头图标：CircleWithDot（镜头圆点）替代，同第二阶段后置摄像头
    VaultItemType.CAMERA_RECORD -> CoreAppIcons.CircleWithDot.asPainterResource()
    // 无麦克风/录音图标：Communication（语音沟通）替代，同第二阶段麦克风入口
    VaultItemType.AUDIO_RECORD -> CoreAppIcons.Communication.asPainterResource()
    VaultItemType.APP_USAGE -> CoreAppIcons.BarChartStats.asPainterResource()
}

/** 播放图标：CoreAppIcons 无播放三角，用 ChevronRight 放在圆形按钮里替代；暂停用 StopCircle。 */
@Composable
internal fun vaultPlayPainter(): Painter = CoreAppIcons.ChevronRight.asPainterResource()

@Composable
internal fun vaultPausePainter(): Painter = CoreAppIcons.StopCircle.asPainterResource()

/** 字节数文案：B / KB / MB / GB，保留一位小数（整数不带小数）。 */
internal fun formatVaultBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0)
    if (safe < 1024) return "$safe B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = safe / 1024.0
    var unitIndex = 0
    while (value >= 1024 && unitIndex < units.lastIndex) {
        value /= 1024
        unitIndex++
    }
    val text = if (value >= 100 || value % 1.0 == 0.0) {
        "%.0f".format(Locale.US, value)
    } else {
        "%.1f".format(Locale.US, value)
    }
    return "$text ${units[unitIndex]}"
}

/** 时长文案（毫秒 → m:ss / h:mm:ss），复用第二阶段格式化。 */
internal fun formatVaultDurationMs(durationMs: Long): String =
    formatInteropDuration(durationMs / 1000)

/** 完整时间文案，如「2026年12月14日 09:41」。 */
internal fun formatVaultDateTime(millis: Long): String =
    SimpleDateFormat(if (L10n.isEnglish()) "MMM d, yyyy HH:mm" else "yyyy年M月d日 HH:mm", if (L10n.isEnglish()) Locale.US else Locale.CHINA).format(Date(millis))

/** 列表时间文案：今天只显示时刻，昨天加前缀，更早显示月日。 */
internal fun formatVaultListTime(millis: Long, nowMillis: Long): String {
    val time = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(millis))
    return when (vaultDayGroup(millis, nowMillis)) {
        VaultDayGroup.TODAY -> L10n.tp(L10n.t("今天 "), (time))
        VaultDayGroup.YESTERDAY -> L10n.tp(L10n.t("昨天 "), (time))
        VaultDayGroup.EARLIER ->
            SimpleDateFormat(if (L10n.isEnglish()) "MMM d HH:mm" else "M月d日 HH:mm", if (L10n.isEnglish()) Locale.US else Locale.CHINA).format(Date(millis))
    }
}

internal enum class VaultDayGroup(val label: String) {
    TODAY(L10n.t("今天")),
    YESTERDAY(L10n.t("昨天")),
    EARLIER(L10n.t("更早")),
}

internal fun vaultDayGroup(millis: Long, nowMillis: Long): VaultDayGroup {
    fun startOfDay(value: Long): Long = Calendar.getInstance().apply {
        timeInMillis = value
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val dayMs = 24L * 60 * 60 * 1000
    val diffDays = (startOfDay(nowMillis) - startOfDay(millis)) / dayMs
    return when {
        diffDays <= 0L -> VaultDayGroup.TODAY
        diffDays == 1L -> VaultDayGroup.YESTERDAY
        else -> VaultDayGroup.EARLIER
    }
}

/** 票据 nonce / 哈希只展示尾号，避免整串外露；短串原样返回。 */
internal fun vaultTail(value: String, count: Int = 8): String =
    if (value.length <= count) value else "…" + value.takeLast(count)

/** 筛选 chip：胶囊形，选中 accent 填充白字，未选中 surface 底 + 细描边。 */
@Composable
internal fun VaultFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) {
        if (MaterialTheme.colors.isLight) AppColors.accentDark else AppColors.accent
    } else {
        MaterialTheme.colors.surface
    }
    val fg = if (selected) {
        Color.White
    } else {
        MaterialTheme.colors.onSurface.copy(alpha = 0.78f)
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
            .clickable(onClick = onClick)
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

/** 类型小徽章：图标 + labelZh，accent 淡底。 */
@Composable
internal fun VaultTypePill(
    type: VaultItemType,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(AppColors.accent.copy(alpha = if (MaterialTheme.colors.isLight) 0.14f else 0.22f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = type.iconPainter(),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = interopAccentContent(),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = type.labelZh,
            style = MaterialTheme.typography.caption.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = interopAccentContent(),
            ),
            maxLines = 1,
        )
    }
}

/** 带图标方块的开关行（设置卡 / 录制开关共用骨架）。 */
@Composable
internal fun VaultSwitchRow(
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
                    color = MaterialTheme.colors.onSurface.copy(alpha = if (enabled) 1f else 0.45f),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = if (enabled) 0.62f else 0.42f),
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

/**
 * 二次确认弹窗（删除 / 导出 / 清空共用）：居中卡片，图标 + 标题 + 后果说明 +
 * 取消（次按钮）/ 确认（主按钮，danger 时红色）。点外侧 / 返回 = 取消，绝不等于确认。
 */
@Composable
internal fun VaultConfirmDialog(
    icon: Painter,
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
) {
    Dialog(onDismissRequest = onDismiss) {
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
                        .background(
                            if (danger) {
                                AppColors.redMain.copy(alpha = 0.12f)
                            } else {
                                AppColors.accent.copy(alpha = 0.16f)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = icon,
                        contentDescription = null,
                        modifier = Modifier.size(27.dp),
                        tint = if (danger) AppColors.redMain else interopAccentContent(),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                        lineHeight = 20.sp,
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
                    if (danger) {
                        // 危险确认：红色胶囊，与停止/拒绝同色语义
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
                                text = confirmText,
                                style = MaterialTheme.typography.button.copy(
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            )
                        }
                    } else {
                        InteropPrimaryButton(
                            text = confirmText,
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** 从 detailJson 里粗取字符串字段（无 JSON 依赖的展示兜底；正式接入建议上层解析后传入）。 */
internal fun vaultDetailJsonString(detailJson: String, key: String): String? {
    val pattern = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    val raw = pattern.find(detailJson)?.groupValues?.getOrNull(1) ?: return null
    return raw.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\")
}

/** 从 detailJson 里粗取数字字段。 */
internal fun vaultDetailJsonDouble(detailJson: String, key: String): Double? {
    val pattern = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)")
    return pattern.find(detailJson)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
}

/** 预览假数据（各文件 Preview 共用；时间相对当前时刻，保证今天/昨天/更早分组可见）。 */
internal fun vaultPreviewItems(nowMillis: Long = System.currentTimeMillis()): List<VaultItem> {
    val hour = 60L * 60 * 1000
    val day = 24 * hour
    return listOf(
        VaultItem(
            id = "preview-1",
            type = VaultItemType.SCREEN_RECORD,
            peerDeviceId = "device-mom",
            peerName = L10n.t("妈妈"),
            createdAt = nowMillis - 2 * hour,
            durationMs = 3 * 60 * 1000L + 24 * 1000L,
            sizeBytes = 48L * 1024 * 1024,
            grantNonce = "nonce-8f3ka91mzq",
            saveAllowed = true,
            relativePath = "mom/screen_record_1.mp4",
            thumbnailRelativePath = "mom/screen_record_1.jpg",
            sha256 = "9f2ac41bd807e6f5a1c3d9b27e04f6a8c1d5e7f09a2b4c6d8e0f1a3b5c7d9e2f4",
            title = L10n.t("妈妈的屏幕录制"),
            detailJson = "{}",
        ),
        VaultItem(
            id = "preview-2",
            type = VaultItemType.ALBUM_PHOTO,
            peerDeviceId = "device-mom",
            peerName = L10n.t("妈妈"),
            createdAt = nowMillis - 5 * hour,
            durationMs = null,
            sizeBytes = 3L * 1024 * 1024 + 512 * 1024,
            grantNonce = "nonce-8f3ka91mzq",
            saveAllowed = true,
            relativePath = "mom/album_photo_1.jpg",
            thumbnailRelativePath = "mom/album_photo_1_thumb.jpg",
            sha256 = "1a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c4d5e6f708192a3b4c5d6e7f809",
            title = L10n.t("相册照片 IMG_2041"),
            detailJson = "{}",
        ),
        VaultItem(
            id = "preview-3",
            type = VaultItemType.LOCATION,
            peerDeviceId = "device-dad",
            peerName = L10n.t("爸爸"),
            createdAt = nowMillis - day - 3 * hour,
            durationMs = null,
            sizeBytes = 2 * 1024L,
            grantNonce = "nonce-77qx02kdpl",
            saveAllowed = true,
            relativePath = null,
            thumbnailRelativePath = null,
            sha256 = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
            title = L10n.t("爸爸的位置快照"),
            detailJson = "{\"latitude\":39.9042,\"longitude\":116.4074," +
                L10n.t("\"address\":\"北京市东城区东华门街道\",\"accuracyMeters\":18}"),
        ),
        VaultItem(
            id = "preview-4",
            type = VaultItemType.AUDIO_RECORD,
            peerDeviceId = "device-mom",
            peerName = L10n.t("妈妈"),
            createdAt = nowMillis - day - 6 * hour,
            durationMs = 58 * 1000L,
            sizeBytes = 940 * 1024L,
            grantNonce = "nonce-8f3ka91mzq",
            saveAllowed = true,
            relativePath = "mom/audio_record_1.m4a",
            thumbnailRelativePath = null,
            sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            title = L10n.t("妈妈的麦克风录音"),
            detailJson = "{}",
        ),
        VaultItem(
            id = "preview-5",
            type = VaultItemType.APP_USAGE,
            peerDeviceId = "device-dad",
            peerName = L10n.t("爸爸"),
            createdAt = nowMillis - 3 * day,
            durationMs = null,
            sizeBytes = 6 * 1024L,
            grantNonce = "nonce-77qx02kdpl",
            saveAllowed = true,
            relativePath = null,
            thumbnailRelativePath = null,
            sha256 = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
            title = L10n.t("爸爸的应用情况快照"),
            detailJson = L10n.t("{\"snapshotText\":\"当前正在用：微信\\n最近使用：抖音 42 分钟、") +
                L10n.t("今日头条 18 分钟、地图 6 分钟\"}"),
        ),
        VaultItem(
            id = "preview-6",
            type = VaultItemType.SCREENSHOT,
            peerDeviceId = "device-dad",
            peerName = L10n.t("爸爸"),
            createdAt = nowMillis - 4 * day,
            durationMs = null,
            sizeBytes = 1L * 1024 * 1024 + 200 * 1024,
            grantNonce = "nonce-77qx02kdpl",
            saveAllowed = true,
            relativePath = "dad/screenshot_1.png",
            thumbnailRelativePath = "dad/screenshot_1_thumb.jpg",
            sha256 = "aa11bb22cc33dd44ee55ff66aa11bb22cc33dd44ee55ff66aa11bb22cc33dd44",
            title = L10n.t("爸爸的截屏"),
            detailJson = "{}",
        ),
        VaultItem(
            id = "preview-7",
            type = VaultItemType.CAMERA_RECORD,
            peerDeviceId = "device-mom",
            peerName = L10n.t("妈妈"),
            createdAt = nowMillis - 6 * day,
            durationMs = 65 * 1000L,
            sizeBytes = 22L * 1024 * 1024,
            grantNonce = "nonce-8f3ka91mzq",
            saveAllowed = true,
            relativePath = "mom/camera_record_1.mp4",
            thumbnailRelativePath = "mom/camera_record_1.jpg",
            sha256 = "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef",
            title = L10n.t("妈妈的摄像头录制"),
            detailJson = "{}",
        ),
    )
}
