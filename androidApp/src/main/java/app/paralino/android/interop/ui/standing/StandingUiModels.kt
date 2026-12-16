package app.paralino.android.interop.ui.standing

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
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.iconPainter
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 常设授权 UI 侧模型与回调接口（第四阶段追加 F 组）。
 *
 * 文案铁律（所有页面必须明示，不得弱化）：
 * - 常设授权是「一次同意全部功能、长期有效、设置逐项关、随时可撤销」；
 * - 系统硬弹窗无法免除：屏幕共享 / 截屏每次系统弹窗必弹（安卓规则），
 *   摄像头 / 麦克风 / 相册 / 定位 / 使用情况首次授权后不再弹；
 * - 常设授权只免我方确认窗，不免系统弹窗；
 * - 自动执行时必须发通知「XX 正在查看你的屏幕，点击停止」（按功能变文案，
 *   见 [StandingAutoExecNotificationCopy]），不做静默执行。
 *
 * 解耦约定（与核心层并行开发，铁律）：
 * - 本包（interop/ui/standing）不 import 常设授权核心包，也不 import
 *   其它核心包；只复用第二阶段 UI 共用件（[InteropFeature] 十二入口、
 *   InteropPrimaryButton / InteropSecondaryButton / interopAccentContent /
 *   InteropFeature.iconPainter）、原作者 CoreAppIcons 与 AppColors / AppTheme，
 *   零新增依赖，Material2。
 * - 核心层状态由接入方（ViewModel）映射成这里的 UI 模型传入；
 *   用户动作经回调接口上报。UI 不签发 / 不校验授权票据、不判定「本次是否
 *   免确认窗」、不发通知、不拉系统权限弹窗——那些都在核心 / 接入层
 *   （对接点见 STANDING_UI_INTEGRATION.md）。
 * - 十二功能直接复用 [InteropFeature]：名称 / 说明 / scopeWireName 与互通
 *   面板、确认弹窗完全一致，避免两处文案漂移；本包只补充常设语义
 *   （系统弹窗提示、自动执行通知文案）。
 *
 * 风格与应用锁 / 保存库一致：AppColors accent 嫩粉 0xFFFF8FAB / 深玫红 0xFFC9184A（白玉底）、Montserrat
 * （经 MaterialTheme.typography）、16–20dp 圆角卡、胶囊按钮、深浅色跟随
 * MaterialTheme。
 */

// ---------------------------------------------------------------------------
// 系统弹窗提示（按功能分类，文案铁律的落点）
// ---------------------------------------------------------------------------

/** 系统硬弹窗的弹出规律。常设授权只能免我方确认窗，免不了系统弹窗。 */
enum class StandingSystemDialogKind(
    val label: String,
    /** 开关行下方的完整提示，原样展示，不许含糊。 */
    val hint: String,
) {
    /** 屏幕共享 / 截屏：安卓 MediaProjection 规则，每次必弹，无法免除。 */
    EVERY_TIME(
        label = L10n.t("每次弹系统弹窗"),
        hint = L10n.t("每次都会弹系统弹窗（安卓规则，无法免除），你在系统弹窗里点确认后才会开始"),
    ),

    /** 摄像头 / 麦克风 / 相册 / 定位 / 使用情况等：首次授权后不再弹。 */
    FIRST_TIME_ONLY(
        label = L10n.t("首次授权后不再弹"),
        hint = L10n.t("首次授权后不再弹系统弹窗，之后按常设授权自动执行，并发通知，你可点击停止"),
    ),
}

/** 十二功能的系统弹窗分类。屏幕两项每次必弹，其余首次授权后不再弹。 */
val InteropFeature.standingSystemDialogKind: StandingSystemDialogKind
    get() = when (this) {
        InteropFeature.SCREEN_LIVE, InteropFeature.SCREEN_CAPTURE ->
            StandingSystemDialogKind.EVERY_TIME
        InteropFeature.LOCATION, InteropFeature.ALBUM,
        InteropFeature.CAMERA_FRONT, InteropFeature.CAMERA_BACK,
        InteropFeature.MIC, InteropFeature.APPS_USAGE,
        InteropFeature.DEVICE_STATUS, InteropFeature.CLIPBOARD,
        InteropFeature.FILE_SEND, InteropFeature.VOICE_MESSAGE ->
            StandingSystemDialogKind.FIRST_TIME_ONLY
    }

/** 开关行副标题：功能说明 + 系统弹窗提示，一行说清。 */
val InteropFeature.standingSwitchSubtitle: String
    get() = "$description · ${standingSystemDialogKind.hint}"

// ---------------------------------------------------------------------------
// 有效期档位（含临时共享短档）/ 时间段 / 授权状态
// ---------------------------------------------------------------------------

/**
 * 常设授权有效期档位。[durationMillis] 供接入层生成到期时刻；
 * 临时共享短档（1 小时/24 小时/7 天，任务 G 第 9 条）到点自动
 * 过期、回到逐次确认，不用记得手动撤销；UNTIL_REVOKED 为
 * null = 不设到期、直至撤销（「长期有效」的落点，但页面必须
 * 同时明示随时可撤销）。
 */
enum class StandingValidityOption(
    val label: String,
    val description: String,
    val durationMillis: Long?,
    val wireName: String,
) {
    ONE_HOUR(
        label = L10n.t("临时 1 小时"),
        description = L10n.t("临时共享：1 小时后自动过期，过期后对方再请求要重新经你同意"),
        durationMillis = 60L * 60 * 1000,
        wireName = "1h",
    ),
    ONE_DAY(
        label = L10n.t("临时 24 小时"),
        description = L10n.t("临时共享：24 小时后自动过期，过期后对方再请求要重新经你同意"),
        durationMillis = 24L * 60 * 60 * 1000,
        wireName = "24h",
    ),
    SEVEN_DAYS(
        label = L10n.t("临时 7 天"),
        description = L10n.t("临时共享：7 天后自动过期，到期前会提醒续期"),
        durationMillis = 7L * 24 * 60 * 60 * 1000,
        wireName = "7d",
    ),
    THIRTY_DAYS(
        label = L10n.t("30 天"),
        description = L10n.t("30 天后自动过期，到期前会提醒续期"),
        durationMillis = 30L * 24 * 60 * 60 * 1000,
        wireName = "30d",
    ),
    NINETY_DAYS(
        label = L10n.t("90 天"),
        description = L10n.t("90 天后自动过期，到期前会提醒续期"),
        durationMillis = 90L * 24 * 60 * 60 * 1000,
        wireName = "90d",
    ),
    UNTIL_REVOKED(
        label = L10n.t("直至撤销"),
        description = L10n.t("长期有效，不自动过期；你随时可以在设置里一键撤销"),
        durationMillis = null,
        wireName = "until_revoked",
    );

    companion object {
        fun fromWireName(wireName: String): StandingValidityOption? =
            entries.firstOrNull { it.wireName == wireName }
    }
}

/**
 * 每日可自动执行的时间段（可选）。起止为一天内的分钟数（0..1439）。
 * 结束早于开始表示跨夜（如 22:00–07:00）；开始等于结束视为无效，
 * UI 阻止确认、核心层仍须复核。时间段外不自动执行，回到逐次确认窗
 * （判定在核心层，UI 只展示与编辑）。
 */
data class StandingTimeWindow(
    val enabled: Boolean = false,
    val startMinuteOfDay: Int = 8 * 60,
    val endMinuteOfDay: Int = 22 * 60,
) {
    val isValid: Boolean
        get() = !enabled ||
            (startMinuteOfDay in 0..1439 && endMinuteOfDay in 0..1439 &&
                startMinuteOfDay != endMinuteOfDay)

    val isOvernight: Boolean
        get() = enabled && endMinuteOfDay < startMinuteOfDay

    /** 如「每天 08:00–22:00」/「每天 22:00–次日 07:00」/「全天」。 */
    val label: String
        get() = if (!enabled) {
            L10n.t("全天可自动执行")
        } else if (isOvernight) {
            L10n.tp(L10n.t("每天 "), (formatMinuteOfDay(startMinuteOfDay)), L10n.t("–次日 "), (formatMinuteOfDay(endMinuteOfDay)))
        } else {
            L10n.tp(L10n.t("每天 "), (formatMinuteOfDay(startMinuteOfDay)), "–", (formatMinuteOfDay(endMinuteOfDay)))
        }
}

/** 分钟数 →「HH:mm」。 */
fun formatMinuteOfDay(minuteOfDay: Int): String {
    val safe = minuteOfDay.coerceIn(0, 1439)
    return "%02d:%02d".format(Locale.US, safe / 60, safe % 60)
}

/** 授权状态四态。已撤销 / 已过期是终态，必须明确展示，不许悄悄消失。 */
enum class StandingGrantStatus(val label: String) {
    ACTIVE(L10n.t("生效中")),
    EXPIRING_SOON(L10n.t("即将到期")),
    EXPIRED(L10n.t("已过期")),
    REVOKED(L10n.t("已撤销")),
}

/** 「即将到期」阈值：到期前 7 天起标黄提醒续期。核心层口径须与此一致。 */
const val STANDING_EXPIRING_SOON_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

/**
 * 由到期 / 撤销时刻推导状态（纯函数，管理页展示用）。
 * 权威状态在核心层；接入层也可直接填 [StandingGrantSummary.status]，
 * 两者口径不一致时以核心层为准并回填。
 */
fun resolveStandingStatus(
    expiresAtMillis: Long?,
    revokedAtMillis: Long?,
    nowMillis: Long,
    totalDurationMillis: Long? = null,
): StandingGrantStatus {
    // 临时短档（1 小时/24 小时/7 天）「即将到期」按总时长
    // 四分之一封顶，避免一开通就标即将到期；长档仍到期前 7 天。
    val soonThreshold = if (totalDurationMillis != null) {
        minOf(STANDING_EXPIRING_SOON_MILLIS, totalDurationMillis / 4)
    } else {
        STANDING_EXPIRING_SOON_MILLIS
    }
    return when {
        revokedAtMillis != null -> StandingGrantStatus.REVOKED
        expiresAtMillis != null && expiresAtMillis <= nowMillis ->
            StandingGrantStatus.EXPIRED
        expiresAtMillis != null &&
            expiresAtMillis - nowMillis <= soonThreshold ->
            StandingGrantStatus.EXPIRING_SOON
        else -> StandingGrantStatus.ACTIVE
    }
}

/** 到期倒计时文案，如「还剩 23 天」/「还剩 5 小时」/「长期有效」/「已过期」。 */
fun formatStandingCountdown(expiresAtMillis: Long?, nowMillis: Long): String {
    if (expiresAtMillis == null) return L10n.t("长期有效 · 直至撤销")
    val remain = expiresAtMillis - nowMillis
    if (remain <= 0) return L10n.t("已过期")
    val days = remain / (24L * 60 * 60 * 1000)
    val hours = remain / (60L * 60 * 1000)
    val minutes = remain / (60L * 1000)
    return when {
        days >= 1 -> L10n.tp(L10n.t("还剩 "), (days), L10n.t(" 天"))
        hours >= 1 -> L10n.tp(L10n.t("还剩 "), (hours), L10n.t(" 小时"))
        minutes >= 1 -> L10n.tp(L10n.t("还剩 "), (minutes), L10n.t(" 分钟"))
        else -> L10n.t("即将过期")
    }
}

/** 完整日期文案，如「2027年1月13日」。 */
fun formatStandingDate(millis: Long): String =
    SimpleDateFormat(if (L10n.isEnglish()) "MMM d, yyyy" else "yyyy年M月d日", if (L10n.isEnglish()) Locale.US else Locale.CHINA).format(Date(millis))

// ---------------------------------------------------------------------------
// 表单模型（设置页 / 编辑页共用）
// ---------------------------------------------------------------------------

/** 单个功能的常设开关项。名称 / 说明 / 系统弹窗提示由 [feature] 派生。 */
data class StandingFeatureItem(
    val feature: InteropFeature,
    val enabled: Boolean = false,
) {
    val title: String get() = feature.title
    val description: String get() = feature.description
    val systemDialogHint: String get() = feature.standingSystemDialogKind.hint
}

/** 可常设授权的全部十二功能，与核心 StandingGrant.STANDING_SCOPES 对齐。 */
val STANDING_FEATURES: List<InteropFeature> = listOf(
    InteropFeature.LOCATION, InteropFeature.ALBUM,
    InteropFeature.SCREEN_LIVE, InteropFeature.SCREEN_CAPTURE,
    InteropFeature.CAMERA_FRONT, InteropFeature.CAMERA_BACK,
    InteropFeature.MIC, InteropFeature.APPS_USAGE,
    InteropFeature.DEVICE_STATUS, InteropFeature.CLIPBOARD,
    InteropFeature.FILE_SEND, InteropFeature.VOICE_MESSAGE,
)

/**
 * 首次设置的默认开关表：十二项全开。一次同意全部、持续有效，
 * 主人在设置里逐项关掉不想给的项（关掉的项回到逐次确认）。
 * 已有授权进编辑页时按现行授权回填，不用本默认值覆盖逐项设置。
 */
fun defaultStandingFeatureItems(): List<StandingFeatureItem> =
    STANDING_FEATURES.map { StandingFeatureItem(it, enabled = true) }

/**
 * 常设授权表单状态（配对设置与后续编辑共用同一模型）。
 *
 * @param deviceName 对方设备 / 成员显示名，如「妈妈的手机」。
 * @param items 十二功能开关，缺失项按关展示（UI 补齐顺序）。
 * @param saveAllowed 是否允许对方把自动执行的内容保存到其手机。
 *   与查看开关是两个独立决定；首次设置默认开（一次同意全部含保存），
 *   主人可在设置里单独关。
 * @param validity 有效期三档。
 * @param timeWindow 每日时间段（可选，默认全天）。
 * @param version 当前授权版本（编辑模式展示；保存即递增，见编辑页）。
 *   设置模式传 0 / null。
 * @param isSaving 保存中（禁用全部输入与按钮）。
 * @param errorMessage 保存失败等错误文案，可空；失败必须明确展示。
 */
data class StandingGrantFormState(
    val deviceName: String,
    val items: List<StandingFeatureItem> = defaultStandingFeatureItems(),
    val saveAllowed: Boolean = true,
    val validity: StandingValidityOption = StandingValidityOption.UNTIL_REVOKED,
    val timeWindow: StandingTimeWindow = StandingTimeWindow(),
    val version: Int? = null,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
) {
    /** 按 STANDING_FEATURES 序补齐后的十二项（接入层少传也不会错位）。 */
    val orderedItems: List<StandingFeatureItem>
        get() {
            val byFeature = items.associateBy { it.feature }
            return STANDING_FEATURES.map {
                byFeature[it] ?: StandingFeatureItem(it, enabled = false)
            }
        }

    val enabledFeatures: List<InteropFeature>
        get() = orderedItems.filter { it.enabled }.map { it.feature }

    val enabledCount: Int get() = enabledFeatures.size

    /** 确认按钮可用条件：时间段合法 + 不在保存中（全关保存 = 撤销）。 */
    val canConfirm: Boolean
        get() = timeWindow.isValid && !isSaving

    /** 一句话摘要，如「已开 3 项 · 30 天 · 全天可自动执行 · 不允许保存」。 */
    val summaryText: String
        get() = buildString {
            append(L10n.tp(L10n.t("已开 "), (enabledCount), L10n.t(" 项 · "), (validity.label), " · ", (timeWindow.label)))
            append(if (saveAllowed) L10n.t(" · 允许对方保存") else L10n.t(" · 不允许保存"))
        }
}

/** 表单模式：配对 / 添加设备时的首次设置，或设置里的修改。 */
enum class StandingGrantFormMode { SETUP, EDIT }

// ---------------------------------------------------------------------------
// 管理页模型（按设备列表）
// ---------------------------------------------------------------------------

/**
 * 一台设备的常设授权摘要（接入层从核心层映射）。
 *
 * @param grantId 授权标识（回调原样带回，UI 不解析）。
 * @param deviceId 对方设备标识（回调原样带回）。
 * @param deviceName 设备 / 成员显示名。
 * @param deviceSubtitle 副标题，如「家人组 · 在线」，可空。
 * @param status 授权状态四态（核心层权威值）。
 * @param enabledFeatures 已开通的功能（已撤销 / 已过期时展示曾经开通的范围）。
 * @param saveAllowed 是否允许保存。
 * @param validity 有效期档位。
 * @param timeWindow 每日时间段。
 * @param grantedAtMillis 授权时刻。
 * @param expiresAtMillis 到期时刻；直至撤销为 null。
 * @param revokedAtMillis 撤销时刻；未撤销为 null。
 * @param version 当前授权版本（每次修改递增）。
 * @param lastAutoExecText 最近一次自动执行文案，如「今天 09:12 自动查看了位置」，可空。
 */
data class StandingGrantSummary(
    val grantId: String,
    val deviceId: String,
    val deviceName: String,
    val deviceSubtitle: String? = null,
    val status: StandingGrantStatus,
    val enabledFeatures: List<InteropFeature> = emptyList(),
    val saveAllowed: Boolean = false,
    val validity: StandingValidityOption = StandingValidityOption.THIRTY_DAYS,
    val timeWindow: StandingTimeWindow = StandingTimeWindow(),
    val grantedAtMillis: Long? = null,
    val expiresAtMillis: Long? = null,
    val revokedAtMillis: Long? = null,
    val version: Int = 1,
    val lastAutoExecText: String? = null,
) {
    val isTerminal: Boolean
        get() = status == StandingGrantStatus.REVOKED ||
            status == StandingGrantStatus.EXPIRED

    /** 状态行文案：倒计时 / 到期日 / 撤销日，按状态切换。 */
    fun statusDetailText(nowMillis: Long): String = when (status) {
        StandingGrantStatus.ACTIVE, StandingGrantStatus.EXPIRING_SOON -> buildString {
            append(formatStandingCountdown(expiresAtMillis, nowMillis))
            if (expiresAtMillis != null) {
                append(L10n.tp(" · ", (formatStandingDate(expiresAtMillis)), L10n.t("到期")))
            }
        }
        StandingGrantStatus.EXPIRED ->
            if (expiresAtMillis != null) {
                L10n.tp((formatStandingDate(expiresAtMillis)), L10n.t("已过期，不再自动执行"))
            } else {
                L10n.t("已过期，不再自动执行")
            }
        StandingGrantStatus.REVOKED ->
            if (revokedAtMillis != null) {
                L10n.tp((formatStandingDate(revokedAtMillis)), L10n.t("已撤销，不再自动执行"))
            } else {
                L10n.t("已撤销，不再自动执行")
            }
    }
}

// ---------------------------------------------------------------------------
// 自动执行通知文案（核心 / 通知层共用常量，样式说明见集成文档）
// ---------------------------------------------------------------------------

/**
 * 自动执行通知的固定文案。铁律：常设授权自动执行时必须发通知，
 * 标题形如「XX 正在查看你的屏幕，点击停止」，按功能变文案；
 * 通知常驻到本次执行结束，带「停止」动作一键结束。
 * 文案只写谁 + 正在看什么，不写具体内容（不露位置地址、照片内容等）。
 */
object StandingAutoExecNotificationCopy {
    /** 停止动作按钮文案。 */
    val ACTION_STOP: String get() = L10n.t("停止")

    /** 正文：说明这是常设授权自动执行 + 如何停止 / 撤销。 */
    val BODY: String get() = L10n.t("这是你设置的常设授权在自动执行。点「停止」立即结束本次查看；") +
        L10n.t("想长期关闭，去设置里撤销常设授权。")

    /** 十二功能「正在…」动词短语（不含人名）。 */
    fun ongoingPhrase(feature: InteropFeature): String = when (feature) {
        InteropFeature.LOCATION -> L10n.t("正在查看你的位置")
        InteropFeature.ALBUM -> L10n.t("正在查看你的相册")
        InteropFeature.SCREEN_LIVE -> L10n.t("正在查看你的屏幕")
        InteropFeature.SCREEN_CAPTURE -> L10n.t("正在截取你的屏幕画面")
        InteropFeature.CAMERA_FRONT -> L10n.t("正在查看你的前置摄像头画面")
        InteropFeature.CAMERA_BACK -> L10n.t("正在查看你的后置摄像头画面")
        InteropFeature.MIC -> L10n.t("正在收听你的麦克风声音")
        InteropFeature.APPS_USAGE -> L10n.t("正在查看你的应用使用情况")
        InteropFeature.DEVICE_STATUS -> L10n.t("正在查看你的设备状态")
        InteropFeature.CLIPBOARD -> L10n.t("正在与你同步剪贴板")
        InteropFeature.FILE_SEND -> L10n.t("正在给你发送文件")
        InteropFeature.VOICE_MESSAGE -> L10n.t("正在给你发送语音消息")
    }

    /** 通知标题，如「妈妈 正在查看你的屏幕，点击停止」。 */
    fun title(peerName: String, feature: InteropFeature): String =
        L10n.tp((peerName), " ", (ongoingPhrase(feature)), L10n.t("，点击停止"))
}

// ---------------------------------------------------------------------------
// 回调接口（接入层实现；UI 只上报意图，不做核心判定）
// ---------------------------------------------------------------------------

/**
 * 设置 / 编辑表单回调。开关变更由接入层回填新 [StandingGrantFormState]；
 * UI 不本地改状态。时间选择由接入层拉系统时间选择器（UI 不构造弹窗），
 * 选好后回填 timeWindow。
 */
interface StandingGrantFormCallbacks {
    fun onFeatureToggle(feature: InteropFeature, enabled: Boolean)
    fun onSaveAllowedChange(allowed: Boolean)
    fun onValidityChange(option: StandingValidityOption)
    fun onTimeWindowEnabledChange(enabled: Boolean)

    /** 点开始时刻：接入层拉时间选择器，初始值 = 当前 startMinuteOfDay。 */
    fun onPickStartTime()

    /** 点结束时刻：接入层拉时间选择器，初始值 = 当前 endMinuteOfDay。 */
    fun onPickEndTime()

    /** 确认（设置模式 = 开通，编辑模式 = 保存修改并递增版本）。 */
    fun onConfirm()

    /** 明确跳过（仅设置模式展示）：不开通任何常设授权，回到逐次确认。 */
    fun onSkip() {}

    fun onBack() {}
}

/**
 * 管理页回调。撤销 / 续期已在 UI 内做二次确认，回调到达即执行；
 * 核心层仍须校验授权归属与状态，不信任 UI。
 */
interface StandingGrantManageCallbacks {
    /** 修改：接入层打开编辑页（回填该设备当前表单状态）。 */
    fun onEdit(grant: StandingGrantSummary)

    /** 续期：已在 UI 选好新档位并二次确认；从续期时刻起重新计算到期。 */
    fun onRenew(grant: StandingGrantSummary, option: StandingValidityOption)

    /** 一键撤销：已二次确认；撤销后立即生效，不再自动执行。 */
    fun onRevoke(grant: StandingGrantSummary)

    /** 已撤销 / 已过期后重新设置（走设置页流程）；默认同修改入口。 */
    fun onSetupAgain(grant: StandingGrantSummary) = onEdit(grant)

    /** 空状态 / 底部「为新设备设置」入口；默认空实现 = 不展示该入口。 */
    fun onAddDevice() {}

    fun onBack() {}
}

// ---------------------------------------------------------------------------
// 本包共用 UI 件（与应用锁 / 保存库同骨架；独立实现，不依赖那两个包）
// ---------------------------------------------------------------------------

/** 顶部返回圆钮（同互通面板）。 */
@Composable
internal fun StandingBackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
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

/** 设备头像：accent 渐变圆 + 首字（同互通面板成员头像）。 */
@Composable
internal fun StandingDeviceAvatar(deviceName: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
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
            text = deviceName.trim().take(1).ifEmpty { "?" },
            style = MaterialTheme.typography.h6.copy(
                color = Color.White,
                fontWeight = FontWeight.Bold,
            ),
        )
    }
}

/** 胶囊选择 chip（同应用锁 chip：选中 accent 填充白字）。 */
@Composable
internal fun StandingChip(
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
            .padding(horizontal = 14.dp, vertical = 9.dp),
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

/** 带图标方块的开关行（同应用锁 / 保存库开关行骨架）。副标题可多行。 */
@Composable
internal fun StandingSwitchRow(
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

/** 提示横幅：错误红 / 警告金 / 成功 accent / 信息灰，图标 + 文案。 */
internal enum class StandingBannerKind { ERROR, WARNING, SUCCESS, INFO }

@Composable
internal fun StandingBanner(
    text: String,
    kind: StandingBannerKind,
    modifier: Modifier = Modifier,
) {
    val (bg, fg, icon) = when (kind) {
        StandingBannerKind.ERROR -> Triple(
            AppColors.redMain.copy(alpha = 0.12f),
            AppColors.redMain,
            CoreAppIcons.Warning.asPainterResource(),
        )
        StandingBannerKind.WARNING -> Triple(
            AppColors.highlightGold.copy(alpha = 0.18f),
            interopGoldContent(),
            CoreAppIcons.Warning.asPainterResource(),
        )
        StandingBannerKind.SUCCESS -> Triple(
            AppColors.accent.copy(alpha = 0.16f),
            interopAccentContent(),
            CoreAppIcons.CheckCircle.asPainterResource(),
        )
        StandingBannerKind.INFO -> Triple(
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

/** 卡内分隔线。 */
@Composable
internal fun StandingDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colors.onSurface.copy(alpha = 0.08f)),
    )
}

/** 授权状态徽章：圆点 + 文案。绿=生效中，金=即将到期，红=已过期，灰=已撤销。 */
@Composable
internal fun StandingStatusPill(
    status: StandingGrantStatus,
    modifier: Modifier = Modifier,
) {
    val (bg, fg, dot) = when (status) {
        StandingGrantStatus.ACTIVE -> Triple(
            AppColors.accent.copy(alpha = 0.16f), interopAccentContent(), AppColors.accent,
        )
        StandingGrantStatus.EXPIRING_SOON -> Triple(
            AppColors.highlightGold.copy(alpha = 0.20f),
            interopGoldContent(),
            AppColors.highlightGold,
        )
        StandingGrantStatus.EXPIRED -> Triple(
            AppColors.redMain.copy(alpha = 0.12f), AppColors.redMain, AppColors.redMain,
        )
        StandingGrantStatus.REVOKED -> Triple(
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
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dot),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = status.label,
            style = MaterialTheme.typography.caption.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            ),
            maxLines = 1,
        )
    }
}

/**
 * 二次确认弹窗（撤销 / 续期共用，同保存库确认弹窗骨架）：
 * 图标 + 标题 + 后果说明 + 取消 / 确认。点外侧 / 返回 = 取消，绝不等于确认。
 */
@Composable
internal fun StandingConfirmDialog(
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
                        Box(
                            modifier = Modifier
                                .weight(1.2f)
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
                            modifier = Modifier.weight(1.2f),
                        )
                    }
                }
            }
        }
    }
}

/** 功能小徽章：图标 + 名称（管理页已开通范围展示）。 */
@Composable
internal fun StandingFeaturePill(
    feature: InteropFeature,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(
                if (dimmed) {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.08f)
                } else {
                    AppColors.accent.copy(alpha = if (MaterialTheme.colors.isLight) 0.14f else 0.22f)
                },
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = feature.iconPainter(),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = if (dimmed) {
                MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
            } else {
                interopAccentContent()
            },
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = feature.title,
            style = MaterialTheme.typography.caption.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (dimmed) {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
                } else {
                    interopAccentContent()
                },
            ),
            maxLines = 1,
        )
    }
}
