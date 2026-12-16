package app.paralino.android.interop.ui.vault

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
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.vault.RetentionPolicy
import app.paralino.android.interop.vault.VaultItemType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 保存库设置卡：保留天数、容量上限、自动清理、应用锁、按人/按类型清空。
 *
 * 铁律落地：
 * - 清空（按人 / 按类型）全部二次确认，删什么、多少项写清，确认按钮红色；
 * - 自动清理说明写清清理规则（过期先删、超容量删最旧），不静默删；
 * - 文案明示保存需对方事先同意，设置只管已保存内容的去留。
 *
 * 无状态：策略与开关由参数传入，变更经回调上报（上层持久化）。
 * 约定：retentionDays = 0 表示不按天数过期（已与 A 组 VaultModels 核对一致）。
 */

/** 按人清空的一项（成员 + 其保存条数）。 */
data class VaultPeerClearOption(
    val peerDeviceId: String,
    val peerName: String,
    val itemCount: Int,
)

/** 保留天数选项：0 = 不限。 */
private val RetentionDayOptions = listOf(7, 30, 90, 180, 365, 0)

/** 容量上限选项（字节）。 */
private val CapacityOptions = listOf(
    200L * 1024 * 1024,
    500L * 1024 * 1024,
    1024L * 1024 * 1024,
    2L * 1024 * 1024 * 1024,
    5L * 1024 * 1024 * 1024,
)

/**
 * @param policy 当前保留策略；变更经 [onPolicyChange] 回报完整新策略。
 * @param appLockEnabled 应用锁开关（不在 RetentionPolicy 内，单独传）。
 * @param peerClearOptions 按人清空列表；空则不显示该入口。
 * @param typeClearCounts 按类型条数（只显示 >0 的类型）；空则不显示该入口。
 * @param onClearByPeer 确认按人清空后回调 peerDeviceId。
 * @param onClearByType 确认按类型清空后回调类型。
 */
@Composable
fun VaultSettingsCard(
    policy: RetentionPolicy,
    onPolicyChange: (RetentionPolicy) -> Unit,
    appLockEnabled: Boolean,
    onAppLockChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    peerClearOptions: List<VaultPeerClearOption> = emptyList(),
    typeClearCounts: Map<VaultItemType, Int> = emptyMap(),
    onClearByPeer: ((String) -> Unit)? = null,
    onClearByType: ((VaultItemType) -> Unit)? = null,
) {
    var peerToClear by remember { mutableStateOf<VaultPeerClearOption?>(null) }
    var typeToClear by remember { mutableStateOf<VaultItemType?>(null) }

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
                painter = CoreAppIcons.Settings.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = L10n.t("保存库设置"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("保存需对方事先同意；这里只管理已保存内容的保留与清理。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(18.dp))

        // 保留天数
        VaultSettingsSectionTitle(
            icon = CoreAppIcons.AccessTime.asPainterResource(),
            title = L10n.t("保留天数"),
            subtitle = if (policy.retentionDays > 0) {
                L10n.tp(L10n.t("保存超过 "), (policy.retentionDays), L10n.t(" 天的内容会被清理"))
            } else {
                L10n.t("不按天数过期，只受容量上限约束")
            },
        )
        Spacer(Modifier.height(10.dp))
        // 小屏 / 大字体：一行最多 3 个 chip，避免 6 个挤一行截断文案
        RetentionDayOptions.chunked(3).forEachIndexed { rowIndex, rowOptions ->
            if (rowIndex > 0) Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowOptions.forEach { days ->
                    VaultFilterChip(
                        label = if (days == 0) L10n.t("不限") else L10n.tp((days), L10n.t(" 天")),
                        selected = policy.retentionDays == days,
                        onClick = { onPolicyChange(policy.copy(retentionDays = days)) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - rowOptions.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(20.dp))

        // 容量上限
        VaultSettingsSectionTitle(
            icon = CoreAppIcons.Save.asPainterResource(),
            title = L10n.t("容量上限"),
            subtitle = L10n.tp(L10n.t("当前上限 "), (formatVaultBytes(policy.maxTotalBytes)), L10n.t("，超限时按清理规则处理")),
        )
        Spacer(Modifier.height(10.dp))
        CapacityOptions.chunked(3).forEachIndexed { rowIndex, rowOptions ->
            if (rowIndex > 0) Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowOptions.forEach { bytes ->
                    VaultFilterChip(
                        label = formatVaultBytes(bytes),
                        selected = policy.maxTotalBytes == bytes,
                        onClick = { onPolicyChange(policy.copy(maxTotalBytes = bytes)) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - rowOptions.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(20.dp))

        // 自动清理
        VaultSwitchRow(
            icon = CoreAppIcons.Delete.asPainterResource(),
            title = L10n.t("自动清理"),
            subtitle = L10n.t("过期内容自动删除；超过容量上限时先删最旧的。关闭后需手动清理。"),
            checked = policy.autoCleanup,
            onCheckedChange = { onPolicyChange(policy.copy(autoCleanup = it)) },
        )
        Spacer(Modifier.height(16.dp))
        VaultSettingsDivider()
        Spacer(Modifier.height(16.dp))

        // 应用锁
        VaultSwitchRow(
            icon = CoreAppIcons.Lock.asPainterResource(),
            title = L10n.t("应用锁"),
            subtitle = L10n.t("打开保存库前先验证指纹 / 面容 / 锁屏密码。"),
            checked = appLockEnabled,
            onCheckedChange = onAppLockChange,
        )

        // 按人清空
        if (peerClearOptions.isNotEmpty() && onClearByPeer != null) {
            Spacer(Modifier.height(16.dp))
            VaultSettingsDivider()
            Spacer(Modifier.height(16.dp))
            VaultSettingsSectionTitle(
                icon = CoreAppIcons.Person.asPainterResource(),
                title = L10n.t("按人清空"),
                subtitle = L10n.t("删除某个成员的全部保存内容"),
            )
            Spacer(Modifier.height(8.dp))
            peerClearOptions.forEach { option ->
                VaultClearRow(
                    label = option.peerName,
                    count = option.itemCount,
                    enabled = option.itemCount > 0,
                    onClick = { peerToClear = option },
                )
            }
        }

        // 按类型清空
        val clearableTypes = VaultItemType.entries.filter { (typeClearCounts[it] ?: 0) > 0 }
        if (clearableTypes.isNotEmpty() && onClearByType != null) {
            Spacer(Modifier.height(16.dp))
            VaultSettingsDivider()
            Spacer(Modifier.height(16.dp))
            VaultSettingsSectionTitle(
                icon = CoreAppIcons.FilterTune.asPainterResource(),
                title = L10n.t("按类型清空"),
                subtitle = L10n.t("删除某一类的全部保存内容"),
            )
            Spacer(Modifier.height(8.dp))
            clearableTypes.forEach { type ->
                VaultClearRow(
                    label = type.labelZh,
                    count = typeClearCounts[type] ?: 0,
                    enabled = true,
                    onClick = { typeToClear = type },
                )
            }
        }
    }

    peerToClear?.let { option ->
        VaultConfirmDialog(
            icon = CoreAppIcons.DeleteForever.asPainterResource(),
            title = L10n.tp(L10n.t("清空"), (option.peerName), L10n.t("的保存？")),
            message = L10n.tp((option.peerName), L10n.t("的 "), (option.itemCount), L10n.t(" 项保存内容将被删除，")) +
                L10n.t("加密文件一并清除，删除后无法恢复。"),
            confirmText = L10n.t("清空"),
            danger = true,
            onConfirm = {
                peerToClear = null
                onClearByPeer?.invoke(option.peerDeviceId)
            },
            onDismiss = { peerToClear = null },
        )
    }
    typeToClear?.let { type ->
        VaultConfirmDialog(
            icon = CoreAppIcons.DeleteForever.asPainterResource(),
            title = L10n.tp(L10n.t("清空全部"), (type.labelZh), "？"),
            message = L10n.tp(L10n.t("保存库里的 "), (typeClearCounts[type] ?: 0), L10n.t(" 项"), (type.labelZh), L10n.t("将被删除，")) +
                L10n.t("加密文件一并清除，删除后无法恢复。"),
            confirmText = L10n.t("清空"),
            danger = true,
            onConfirm = {
                typeToClear = null
                onClearByType?.invoke(type)
            },
            onDismiss = { typeToClear = null },
        )
    }
}

@Composable
private fun VaultSettingsSectionTitle(
    icon: androidx.compose.ui.graphics.painter.Painter,
    title: String,
    subtitle: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colors.background),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.66f),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        }
    }
}

/** 清空入口行：名称 + 条数 + 红色「清空」。 */
@Composable
private fun VaultClearRow(
    label: String,
    count: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colors.background)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(AppColors.redMain.copy(alpha = if (enabled) 0.12f else 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.Delete.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = AppColors.redMain.copy(alpha = if (enabled) 1f else 0.4f),
            )
        }
        Spacer(Modifier.width(11.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colors.onSurface.copy(alpha = if (enabled) 1f else 0.45f),
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = L10n.tp((count), L10n.t(" 项")),
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = L10n.t("清空"),
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.Bold,
                color = AppColors.redMain.copy(alpha = if (enabled) 1f else 0.4f),
            ),
        )
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun VaultSettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colors.onSurface.copy(alpha = 0.08f)),
    )
}

@Preview(name = L10n.t("保存库设置卡 · 浅色"), showBackground = true, heightDp = 980)
@Composable
private fun VaultSettingsPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                VaultSettingsCard(
                    policy = RetentionPolicy(
                        retentionDays = 90,
                        maxTotalBytes = 500L * 1024 * 1024,
                        autoCleanup = true,
                    ),
                    onPolicyChange = {},
                    appLockEnabled = true,
                    onAppLockChange = {},
                    peerClearOptions = listOf(
                        VaultPeerClearOption("device-mom", L10n.t("妈妈"), 4),
                        VaultPeerClearOption("device-dad", L10n.t("爸爸"), 3),
                    ),
                    typeClearCounts = mapOf(
                        VaultItemType.SCREEN_RECORD to 1,
                        VaultItemType.ALBUM_PHOTO to 1,
                        VaultItemType.LOCATION to 1,
                        VaultItemType.AUDIO_RECORD to 1,
                    ),
                    onClearByPeer = {},
                    onClearByType = {},
                )
            }
        }
    }
}

@Preview(
    name = L10n.t("保存库设置卡 · 深色"),
    showBackground = true,
    heightDp = 980,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun VaultSettingsPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                VaultSettingsCard(
                    policy = RetentionPolicy(
                        retentionDays = 0,
                        maxTotalBytes = 1024L * 1024 * 1024,
                        autoCleanup = false,
                    ),
                    onPolicyChange = {},
                    appLockEnabled = false,
                    onAppLockChange = {},
                    peerClearOptions = listOf(
                        VaultPeerClearOption("device-mom", L10n.t("妈妈"), 4),
                    ),
                    typeClearCounts = mapOf(VaultItemType.SCREENSHOT to 2),
                    onClearByPeer = {},
                    onClearByType = {},
                )
            }
        }
    }
}
