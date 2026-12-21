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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 电池优化白名单引导页。
 *
 * 为什么需要：互通请求靠系统推送通道唤醒应用。部分厂商的省电策略会把
 * 应用放进「休眠/深度休眠」，唤醒被延迟甚至丢弃——对方发起请求后，
 * 本机可能迟迟不弹确认、甚至收不到。本页如实说明后果并给出分厂商路径，
 * 不夸大、不吓唬、不偷偷申请。
 *
 * 耗电说明（文案铁律，如实写）：系统推送通道由手机系统统一维持，
 * 应用平时不在后台常驻运行，推送本身几乎不额外耗电；加入白名单只是
 * 允许应用被唤醒时短暂处理请求，不等于一直后台运行。
 *
 * 状态与动作全部经回调（见 BatteryGuideCallbacks）：检测结果由接入层
 * 用 PowerManager.isIgnoringBatteryOptimizations 回填，跳转系统设置的
 * Intent 由接入层构造；从系统设置返回时接入层应自动复检状态。
 * 厂商默认选中接入层识别的结果（三星优先），用户可手动切换查看其他路径。
 */
@Composable
fun BatteryGuideScreen(
    state: BatteryGuideUiState,
    callbacks: BatteryGuideCallbacks,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    var selectedManufacturer by remember(state.manufacturer) {
        mutableStateOf(state.manufacturer)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                AppLockBackButton(onBack = onBack)
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("电池优化白名单"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                )
                Text(
                    text = L10n.t("保证互通请求能及时唤醒这台手机"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
            Icon(
                painter = CoreAppIcons.BatteryFull.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = interopAccentContent(),
            )
        }
        Spacer(Modifier.height(18.dp))

        BatteryStatusCard(state = state)
        Spacer(Modifier.height(14.dp))

        // 为什么 + 耗电说明
        BatteryGuideCard {
            BatteryGuideSectionTitle(
                icon = CoreAppIcons.NotificationsActive.asPainterResource(),
                title = L10n.t("为什么要设置"),
            )
            Spacer(Modifier.height(10.dp))
            BatteryGuideBullet(
                L10n.t("家人发起互通请求时，手机靠系统推送把应用唤醒，再弹出确认。") +
                    L10n.t("如果应用被省电策略休眠，唤醒可能被延迟几分钟甚至直接丢弃，") +
                    L10n.t("你会收不到或很晚才收到确认请求。"),
            )
            BatteryGuideBullet(
                L10n.t("加入白名单只是允许应用被唤醒时短暂处理请求，") +
                    L10n.t("不是让应用一直后台运行。"),
            )
            BatteryGuideBullet(
                L10n.t("系统推送通道由手机系统统一维持，应用平时不常驻后台，") +
                    L10n.t("推送本身几乎不额外耗电；真正耗电的是共享进行中的屏幕/摄像头传输，") +
                    L10n.t("那只在你点「同意」之后、共享期间发生。"),
            )
            BatteryGuideBullet(
                L10n.t("不设置也能用，只是对方发起请求时可能要等你下次打开应用才看得到。"),
            )
        }
        Spacer(Modifier.height(14.dp))

        // 推送保活现状明示：缺厂商推送凭证是硬边界，不假装已接通。
        BatteryGuideCard {
            BatteryGuideSectionTitle(
                icon = CoreAppIcons.NotificationsActive.asPainterResource(),
                title = L10n.t("推送保活现状（重要）"),
            )
            Spacer(Modifier.height(10.dp))
            BatteryGuideBullet(
                L10n.t("本应用目前没有小米、华为、OPPO、vivo 等厂商推送凭证，") +
                    L10n.t("也没有 FCM 推送配置，所以应用被系统杀掉后，厂商推送通道") +
                    L10n.t("没法把应用唤醒——这是缺凭证，不是设置没开。"),
            )
            BatteryGuideBullet(
                L10n.t("现在的保活靠三件事：应用在前台/后台未被杀时与服务器的") +
                    L10n.t("长连接、共享进行中的前台服务通知、以及本页的电池") +
                    L10n.t("白名单+自启动设置。都设置好后，日常收请求基本及时；") +
                    L10n.t("但长时间不用、系统深度休眠后，仍可能延迟到下次打开应用。"),
            )
            BatteryGuideBullet(
                L10n.t("要做到微信那样杀掉也能秒唤醒，需要作者逐个申请厂商") +
                    L10n.t("推送凭证并接入；在那之前，请按下方路径把白名单、") +
                    L10n.t("自启动、后台活动都打开，并尽量不要手动划掉应用。"),
            )
        }
        Spacer(Modifier.height(14.dp))

        // 厂商选择（三星优先排第一）
        Text(
            text = L10n.t("你的手机品牌"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("已按这台手机自动选中，路径不对时可切换查看。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(10.dp))
        DeviceManufacturer.entries.chunked(3).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { manufacturer ->
                    AppLockChip(
                        label = manufacturer.label,
                        selected = selectedManufacturer == manufacturer,
                        onClick = { selectedManufacturer = manufacturer },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(6.dp))

        // 分厂商步骤
        BatteryGuideCard {
            BatteryGuideSectionTitle(
                icon = CoreAppIcons.Settings.asPainterResource(),
                title = L10n.tp((selectedManufacturer.label), L10n.t("设置路径")),
            )
            Spacer(Modifier.height(12.dp))
            batteryGuideSteps(selectedManufacturer).forEachIndexed { index, step ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(AppColors.accent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.caption.copy(
                                fontWeight = FontWeight.Bold,
                                color = interopAccentContent(),
                            ),
                        )
                    }
                    Spacer(Modifier.width(11.dp))
                    Text(
                        text = step,
                        style = MaterialTheme.typography.body2.copy(
                            lineHeight = 20.sp,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.85f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (index < batteryGuideSteps(selectedManufacturer).lastIndex) {
                    Spacer(Modifier.height(12.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = L10n.t("不同系统版本菜单名称可能略有差别，找不到时在系统设置顶部搜索「电池」或「My Love」。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                    lineHeight = 18.sp,
                ),
            )
        }
        Spacer(Modifier.height(18.dp))

        if (state.status != BatteryWhitelistStatus.GRANTED) {
            InteropPrimaryButton(
                text = L10n.t("打开系统电池设置"),
                onClick = callbacks::onOpenSystemSettings,
                icon = CoreAppIcons.Settings.asPainterResource(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            InteropSecondaryButton(
                text = L10n.t("请求加入白名单"),
                onClick = callbacks::onRequestWhitelist,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("「请求加入白名单」会弹出系统确认框；若系统不弹或被拒绝，") +
                    L10n.t("请按上方路径手动设置。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                    lineHeight = 18.sp,
                ),
            )
            Spacer(Modifier.height(12.dp))
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            InteropSecondaryButton(
                text = if (state.isRefreshing) L10n.t("正在检测…") else L10n.t("重新检测状态"),
                onClick = callbacks::onRefreshStatus,
                enabled = !state.isRefreshing,
                modifier = Modifier.weight(1f),
            )
            if (state.isRefreshing) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(22.dp)
                        .align(Alignment.CenterVertically),
                    color = interopAccentContent(),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

/** 顶部状态卡：已加入（绿）/ 未加入（金，写清后果）/ 未知。 */
@Composable
private fun BatteryStatusCard(state: BatteryGuideUiState) {
    val (bg, fg, icon, title, body) = when (state.status) {
        BatteryWhitelistStatus.GRANTED -> BatteryStatusStyle(
            bg = AppColors.accent.copy(alpha = 0.16f),
            fg = interopAccentContent(),
            icon = CoreAppIcons.CheckCircle.asPainterResource(),
            title = L10n.t("已加入白名单"),
            body = L10n.t("系统允许 My Love 被互通请求及时唤醒。仍建议按下方路径检查厂商的休眠名单，") +
                L10n.t("个别机型会另外把应用放进深度休眠。"),
        )
        BatteryWhitelistStatus.NOT_GRANTED -> BatteryStatusStyle(
            bg = AppColors.highlightGold.copy(alpha = 0.18f),
            fg = if (MaterialTheme.colors.isLight) {
                interopGoldContent()
            } else {
                AppColors.highlightGold
            },
            icon = CoreAppIcons.Warning.asPainterResource(),
            title = L10n.t("尚未加入白名单"),
            body = L10n.t("不设置的话，家人发起互通请求时这台手机可能收不到唤醒，") +
                L10n.t("或要等很久才弹出确认。按下方路径设置一次即可。"),
        )
        BatteryWhitelistStatus.UNKNOWN -> BatteryStatusStyle(
            bg = MaterialTheme.colors.onSurface.copy(alpha = 0.08f),
            fg = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            icon = CoreAppIcons.InfoCircle.asPainterResource(),
            title = L10n.t("状态未知"),
            body = L10n.t("暂时无法确认是否已加入白名单，点下方「重新检测状态」再试，") +
                L10n.t("或直接按路径检查一遍。"),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = icon,
            contentDescription = null,
            modifier = Modifier.size(30.dp),
            tint = fg,
        )
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle2.copy(
                    fontWeight = FontWeight.Bold,
                    color = fg,
                ),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
                    lineHeight = 18.sp,
                ),
            )
        }
    }
}

private data class BatteryStatusStyle(
    val bg: Color,
    val fg: Color,
    val icon: androidx.compose.ui.graphics.painter.Painter,
    val title: String,
    val body: String,
)

/** 白色圆角卡容器（同保存库设置卡）。 */
@Composable
private fun BatteryGuideCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
    ) {
        content()
    }
}

@Composable
private fun BatteryGuideSectionTitle(
    icon: androidx.compose.ui.graphics.painter.Painter,
    title: String,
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
        Text(
            text = title,
            style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun BatteryGuideBullet(text: String) {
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
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                lineHeight = 20.sp,
            ),
        )
    }
    Spacer(Modifier.height(8.dp))
}

/**
 * 分厂商设置路径（文案数据，集中维护；菜单名随系统版本变化，页内已声明）。
 * 三星最详细：应用电池「不受限制」+ 设备维护的后台使用限制两处都要查。
 */
internal fun batteryGuideSteps(manufacturer: DeviceManufacturer): List<String> =
    when (manufacturer) {
        DeviceManufacturer.SAMSUNG -> listOf(
            L10n.t("打开系统「设置 → 应用程序」，找到并点开 My Love。"),
            L10n.t("点「电池」，把使用方式改为「不受限制」。"),
            L10n.t("回到设置，打开「电池和设备维护 → 电池 → 后台使用限制」。"),
            L10n.t("在「从未自动休眠的应用程序」里添加 My Love；") +
                L10n.t("如果它出现在「睡眠的应用程序」或「深度睡眠的应用程序」里，把它移除。"),
            L10n.t("回到本页点「重新检测状态」，确认显示「已加入白名单」。"),
        )
        DeviceManufacturer.XIAOMI -> listOf(
            L10n.t("打开系统「设置 → 应用设置 → 应用管理」，找到 My Love。"),
            L10n.t("点「省电策略」，改为「无限制」。"),
            L10n.t("在同一应用页打开「自启动」，允许 My Love 自启动。"),
            L10n.t("打开最近任务列表，长按 My Love 卡片并锁定（加锁图标），防止一键清理杀掉。"),
            L10n.t("回到本页点「重新检测状态」确认。"),
        )
        DeviceManufacturer.HUAWEI -> listOf(
            L10n.t("打开系统「设置 → 应用 → 应用启动管理」，找到 My Love。"),
            L10n.t("关闭「自动管理」，在弹窗里打开「允许自启动」「允许关联启动」「允许后台活动」。"),
            L10n.t("打开「设置 → 电池 → 更多电池设置（或应用耗电排行）」，") +
                L10n.t("确认 My Love 没有被限制后台耗电。"),
            L10n.t("回到本页点「重新检测状态」确认。"),
        )
        DeviceManufacturer.OPPO -> listOf(
            L10n.t("打开系统「设置 → 电池 → 应用耗电管理」，找到 My Love。"),
            L10n.t("打开「允许后台运行」和「允许自启动」（名称随 ColorOS 版本略有不同）。"),
            L10n.t("打开「设置 → 应用管理 → My Love → 耗电管理」，确认没有开启省电限制。"),
            L10n.t("回到本页点「重新检测状态」确认。"),
        )
        DeviceManufacturer.VIVO -> listOf(
            L10n.t("打开系统「设置 → 电池 → 后台耗电管理」，找到 My Love，改为「允许后台高耗电」或不限制。"),
            L10n.t("打开「设置 → 应用与权限 → 应用管理 → My Love」，打开「自启动」。"),
            L10n.t("回到本页点「重新检测状态」确认。"),
        )
        DeviceManufacturer.OTHER -> listOf(
            L10n.t("打开系统「设置 → 应用」，找到并点开 My Love。"),
            L10n.t("点「电池」（或「应用电池用量」），改为「不受限制」。"),
            L10n.t("若有「特殊应用权限 → 忽略电池优化」，确认 My Love 在允许列表里。"),
            L10n.t("回到本页点「重新检测状态」确认。"),
        )
    }

private val previewBatteryCallbacks = object : BatteryGuideCallbacks {
    override fun onOpenSystemSettings() = Unit
    override fun onRequestWhitelist() = Unit
    override fun onRefreshStatus() = Unit
}

@Preview(name = "电池引导 · 浅色（三星未加入）", showBackground = true, heightDp = 1100)
@Composable
private fun BatteryGuidePreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            BatteryGuideScreen(
                state = BatteryGuideUiState(
                    status = BatteryWhitelistStatus.NOT_GRANTED,
                    manufacturer = DeviceManufacturer.SAMSUNG,
                ),
                callbacks = previewBatteryCallbacks,
                onBack = {},
            )
        }
    }
}

@Preview(
    name = "电池引导 · 深色（已加入）",
    showBackground = true,
    heightDp = 1100,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun BatteryGuidePreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            BatteryGuideScreen(
                state = BatteryGuideUiState(
                    status = BatteryWhitelistStatus.GRANTED,
                    manufacturer = DeviceManufacturer.XIAOMI,
                ),
                callbacks = previewBatteryCallbacks,
                onBack = {},
            )
        }
    }
}
