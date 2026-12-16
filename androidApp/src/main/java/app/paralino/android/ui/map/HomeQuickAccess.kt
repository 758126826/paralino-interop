package app.paralino.android.ui.map

import app.paralino.android.utils.L10n

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.IncomingRequestUi
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.session.OutgoingSessionUi
import app.paralino.android.interop.session.SharingUi
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.delay

/**
 * 主页/群组页快捷访问（任务5）：常用功能置顶的本机存储 +
 * 「对方当前状态」入口。全部只存本机、不上服务器、不改
 * 同意口径：置顶只是少点一次，点开仍先选成员、仍须对方
 * 同意或长期授权命中；状态卡只读现有会话状态，全部停止
 * 复用 [InteropSessionManager.stopSession]（与逐项停止同一
 * 路径，重复调用无副作用）。对方海拔/移动/品牌/行为推测
 * 只取已同意且正在查看的位置/设备状态/应用情况会话数据，
 * 无授权、等待确认、数据过期时一律不推测（见
 * [peerCurrentStatuses]）。
 */

/** 置顶上限：宫格一行 4 个，置顶行不换行、不挤占原宫格。 */
internal const val MAX_PINNED_FEATURES = 4

/**
 * 常用功能置顶存储：存功能枚举名（顺序即置顶行顺序）。
 * 只认宫格里有的 7 项，旧版本/手改的未知值读时过滤掉，
 * 不让脏数据把置顶行撑坏。
 */
internal class PinnedFeatureStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): List<InteropFeature> {
        val raw = prefs.getString(KEY_PINNED, null) ?: return emptyList()
        return raw.split(",")
            .mapNotNull { name ->
                InteropFeature.entries.firstOrNull { it.name == name }
            }
            .filter { it in PINNABLE_FEATURES }
            .distinct()
            .take(MAX_PINNED_FEATURES)
    }

    fun save(pinned: List<InteropFeature>) {
        prefs.edit()
            .putString(
                KEY_PINNED,
                pinned.take(MAX_PINNED_FEATURES)
                    .joinToString(",") { it.name },
            )
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mylove_home_quick"
        private const val KEY_PINNED = "pinned_features"

        /** 可置顶的宫格功能（与 HomeFeatureGrid 七项一致）。 */
        val PINNABLE_FEATURES: Set<InteropFeature> = setOf(
            InteropFeature.LOCATION,
            InteropFeature.ALBUM,
            InteropFeature.SCREEN_CAPTURE,
            InteropFeature.SCREEN_LIVE,
            InteropFeature.CAMERA_FRONT,
            InteropFeature.MIC,
            InteropFeature.APPS_USAGE,
        )
    }
}

/** 置顶切换结果，界面据此给一句明示，不静默失败。 */
internal enum class PinToggleResult { PINNED, UNPINNED, FULL, NOT_PINNABLE }

internal fun togglePinned(
    current: List<InteropFeature>,
    feature: InteropFeature,
): Pair<List<InteropFeature>, PinToggleResult> = when {
    feature !in PinnedFeatureStore.PINNABLE_FEATURES ->
        current to PinToggleResult.NOT_PINNABLE
    feature in current ->
        current - feature to PinToggleResult.UNPINNED
    current.size >= MAX_PINNED_FEATURES ->
        current to PinToggleResult.FULL
    else -> current + feature to PinToggleResult.PINNED
}

/** 会话范围的中文名（状态卡/明细共用，未知范围不编造）。 */
internal fun quickScopeLabel(scope: ConsentScope): String = when (scope) {
    ConsentScope.LOCATION_SHARE -> L10n.t("位置")
    ConsentScope.ALBUM_READ -> L10n.t("相册")
    ConsentScope.SCREEN_CAPTURE -> L10n.t("截屏")
    ConsentScope.SCREEN_LIVE -> L10n.t("实时屏幕")
    ConsentScope.CAMERA_FRONT -> L10n.t("前置摄像头")
    ConsentScope.CAMERA_BACK -> L10n.t("后置摄像头")
    ConsentScope.MIC_LIVE -> L10n.t("麦克风")
    ConsentScope.APPS_USAGE -> L10n.t("应用情况")
    ConsentScope.DEVICE_STATUS -> L10n.t("设备状态")
    ConsentScope.CLIPBOARD_SHARE -> L10n.t("剪贴板")
    ConsentScope.FILE_SEND -> L10n.t("文件")
    ConsentScope.VOICE_MESSAGE -> L10n.t("语音")
    ConsentScope.CALL_AUDIO -> L10n.t("语音通话")
    ConsentScope.CALL_VIDEO -> L10n.t("视频通话")
    ConsentScope.VAULT_SAVE -> L10n.t("保存")
}

private fun elapsedText(startedAtMs: Long, nowMs: Long): String {
    if (startedAtMs <= 0L) return ""
    val minutes = ((nowMs - startedAtMs) / 60_000L).coerceAtLeast(0L)
    return if (minutes < 1L) L10n.t(" · 刚开始") else L10n.tp(L10n.t(" · 已 "), (minutes), L10n.t(" 分钟"))
}

/**
 * 状态卡一份快照（纯逻辑，可单测）：共享/查看/等待/待我确认
 * 四类分开计数。已过期的条目一律不算——会话表已被看门狗摘掉
 * 时界面状态可能还留着旧条目，旧实现照单全收，卡上计数假活、
 * 点「全部停止」对已不存在的会话又是无副作用，看起来像卡死
 * 不刷新。expiresAtMs<=0 表示未带到期信息（旧条目），保留
 * 显示不误杀。待我确认（对方请求等本机同意）只计数明示，
 * 不进「全部停止」：拒绝对方请求必须走同意弹窗，不静默拒绝。
 */
internal data class SharingStatusSnapshot(
    val sharing: List<SharingUi>,
    val viewing: List<OutgoingSessionUi>,
    val waiting: List<OutgoingSessionUi>,
    val incoming: IncomingRequestUi?,
) {
    /** 卡上总项数（含待我确认）。 */
    val total: Int
        get() = sharing.size + viewing.size + waiting.size +
            if (incoming != null) 1 else 0

    /** 「全部停止」能停的项数（不含待我确认）。 */
    val stoppableTotal: Int
        get() = sharing.size + viewing.size + waiting.size

    val summary: String
        get() = if (total == 0) {
            L10n.t("当前无共享/查看")
        } else {
            buildList {
                if (sharing.isNotEmpty()) add(L10n.tp(L10n.t("正在共享 "), (sharing.size), L10n.t(" 项")))
                if (viewing.isNotEmpty()) add(L10n.tp(L10n.t("正在查看 "), (viewing.size), L10n.t(" 项")))
                if (waiting.isNotEmpty()) add(L10n.tp(L10n.t("等待确认 "), (waiting.size), L10n.t(" 项")))
                if (incoming != null) add(L10n.t("待我确认 1 项"))
            }.joinToString(" · ")
        }
}

internal fun sharingStatusSnapshot(
    sessionState: InteropUiState,
    nowMs: Long,
): SharingStatusSnapshot {
    fun notExpired(expiresAtMs: Long): Boolean =
        expiresAtMs <= 0L || expiresAtMs > nowMs
    return SharingStatusSnapshot(
        sharing = sessionState.sharing.filter { notExpired(it.expiresAtMs) },
        viewing = sessionState.outgoing.values.filter {
            it.phase == OutgoingPhase.ACTIVE && notExpired(it.expiresAtMs)
        },
        waiting = sessionState.outgoing.values.filter {
            it.phase == OutgoingPhase.WAITING && notExpired(it.expiresAtMs)
        },
        incoming = sessionState.incoming?.takeIf {
            notExpired(it.expiresAtMs)
        },
    )
}

/**
 * 「对方当前状态」一份输入（纯逻辑，可单测）：字段全部复用
 * 已有回传——位置会话的海拔/速度/精度/定位时刻、设备状态
 * 会话的品牌/厂商/型号/屏幕/充电、应用情况会话的前台应用
 * （近似）。[authorizedScopes] 只放对方已同意且本机正在
 * 查看（OutgoingPhase.ACTIVE、未过期）的范围；等待确认、
 * 我向对方共享、对方授权镜像（peerStanding，只亮图标、
 * 不是放行依据）都不算授权。纯函数再按范围逐项门禁：
 * 没授权位置就不显示海拔/移动，没授权设备状态就不显示
 * 品牌，没位置也没设备状态就不做行为推测——哪怕输入里
 * 误带了字段也不外泄。后续并行任务补新字段时只往本输入
 * 加字段并在 [peerCurrentStatuses] 接线，推测规则集中在
 * [peerCurrentStatus] 一处。
 */
internal data class PeerCurrentStatusInput(
    val peerDeviceId: String,
    val peerName: String,
    val authorizedScopes: Set<ConsentScope> = emptySet(),
    val altitudeMeters: Double? = null,
    val speedMps: Float? = null,
    val speedAccuracyMps: Float? = null,
    val accuracyMeters: Float? = null,
    val locationCapturedAtMs: Long = 0L,
    val brand: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val screenOn: Boolean? = null,
    val keyguardLocked: Boolean? = null,
    val charging: Boolean? = null,
    val deviceCapturedAtMs: Long = 0L,
    val foregroundAppName: String? = null,
    val appsQueriedAtMs: Long = 0L,
)

/**
 * 「对方当前状态」展示结果：每行都是可直接上屏的文案，
 * 取不到/未授权/已过期都明示原因，不编造、不留空。
 * [behaviorGuessText] 非空时必含「推测/可能」且
 * [behaviorGuessBasis] 写明依据——推测不是确定事实，
 * 界面必须连依据一起显示。null 表示不推测，界面显示
 * [behaviorGuessUnavailableText] 说明为什么。
 */
internal data class PeerCurrentStatus(
    val peerDeviceId: String,
    val peerName: String,
    val authorizedScopes: Set<ConsentScope>,
    /** 品牌标识徽标文案（如「三星 Samsung」）；未授权/未知为 null。 */
    val brandLabel: String?,
    val brandText: String,
    val altitudeText: String,
    val movementText: String,
    /** true=移动中，false=静止，null=无法判断（未授权/过期/精度差/无速度）。 */
    val isMoving: Boolean?,
    val behaviorGuessText: String?,
    val behaviorGuessBasis: String?,
    val behaviorGuessUnavailableText: String?,
    val freshnessText: String?,
) {
    /** 卡面一行简述：名字 · 静止/移动中 · 推测（有才带）。 */
    val briefText: String
        get() = buildList {
            add(peerName)
            add(
                when (isMoving) {
                    true -> L10n.t("移动中")
                    false -> L10n.t("静止")
                    null -> L10n.t("移动状态未知")
                },
            )
            behaviorGuessText?.let { add(it) }
        }.joinToString(" · ")
}

/** 位置新鲜度上限：与地图标记过期口径一致（超过 60 秒明示过期）。 */
internal const val PEER_LOCATION_FRESH_MS = 60_000L

/** 设备状态新鲜度上限：回传周期 15 秒，容忍丢几帧，超过 90 秒不据此推测。 */
internal const val PEER_DEVICE_FRESH_MS = 90_000L

/** 应用情况新鲜度上限：前台应用是近似推断，超过 2 分钟不再用作推测依据。 */
internal const val PEER_APPS_FRESH_MS = 120_000L

private fun peerDataAgeText(capturedAtMs: Long, nowMs: Long): String? {
    if (capturedAtMs <= 0L) return null
    val ageMs = (nowMs - capturedAtMs).coerceAtLeast(0L)
    return if (ageMs < 60_000L) {
        L10n.tp((ageMs / 1_000L), L10n.t(" 秒前"))
    } else {
        L10n.tp((ageMs / 60_000L), L10n.t(" 分钟前"))
    }
}

private fun peerDataFresh(capturedAtMs: Long, nowMs: Long, freshMs: Long): Boolean =
    capturedAtMs > 0L && nowMs - capturedAtMs in 0..freshMs

/**
 * 品牌标识文案（纯逻辑）：优先 brand、缺失用 manufacturer，
 * 常见品牌给中英文标识，未知品牌原样显示（截断防撑版面），
 * 两者都空返回 null（旧版对端未回传/系统未提供，不编造）。
 */
internal fun peerBrandLabel(brand: String, manufacturer: String): String? {
    val raw = brand.trim().ifBlank { manufacturer.trim() }
    if (raw.isBlank()) return null
    return when (raw.lowercase()) {
        "samsung" -> L10n.t("三星 Samsung")
        "xiaomi", "redmi", "poco" -> L10n.t("小米 Xiaomi")
        "huawei" -> L10n.t("华为 HUAWEI")
        "honor" -> L10n.t("荣耀 HONOR")
        "oppo" -> "OPPO"
        "vivo" -> "vivo"
        "iqoo" -> "iQOO"
        "oneplus" -> L10n.t("一加 OnePlus")
        "realme" -> L10n.t("真我 realme")
        "meizu" -> L10n.t("魅族 MEIZU")
        "google" -> L10n.t("谷歌 Google")
        "sony" -> L10n.t("索尼 Sony")
        "motorola" -> L10n.t("摩托罗拉 Motorola")
        "nubia" -> L10n.t("努比亚 nubia")
        "redmagic" -> L10n.t("红魔 REDMAGIC")
        "zte" -> L10n.t("中兴 ZTE")
        "lenovo" -> L10n.t("联想 Lenovo")
        "asus" -> L10n.t("华硕 ASUS")
        "nokia" -> L10n.t("诺基亚 Nokia")
        "apple" -> L10n.t("苹果 Apple")
        else -> raw.take(24)
    }
}

/**
 * 由一份已门禁的输入算「对方当前状态」（纯逻辑，可单测）。
 *
 * 推测口径（保守、明示）：速度分档与 MotionClassifier 一致
 * （<2.5 静止、2.5–7 走路、7–16 跑步、16–35 骑车、35–180
 * 坐车、180–350 高铁、>350 飞机，km/h；2.5 以下多为室内
 * GPS 静止漂移），但这里只有单点速度、没有持续确认，所以
 * 只说「推测可能…」并写明依据；先扣速度精度，定位精度
 * >65 米的低速不参与判定（高速除外，与分类器一致）。
 * 静止时结合新鲜的屏幕/充电/前台应用推测用机状态，只推测
 * 手机状态、不推测睡觉等人的私密状态。位置过期时海拔只
 * 作最后已知值明示、移动与推测不拿旧数据冒充当前。
 */
internal fun peerCurrentStatus(
    input: PeerCurrentStatusInput,
    nowMs: Long,
): PeerCurrentStatus {
    val locationAuthorized =
        ConsentScope.LOCATION_SHARE in input.authorizedScopes
    val deviceAuthorized =
        ConsentScope.DEVICE_STATUS in input.authorizedScopes
    val appsAuthorized =
        ConsentScope.APPS_USAGE in input.authorizedScopes

    val locationFresh = locationAuthorized && peerDataFresh(
        input.locationCapturedAtMs, nowMs, PEER_LOCATION_FRESH_MS,
    )
    val locationAge = if (locationAuthorized) {
        peerDataAgeText(input.locationCapturedAtMs, nowMs)
    } else {
        null
    }
    val deviceFresh = deviceAuthorized && peerDataFresh(
        input.deviceCapturedAtMs, nowMs, PEER_DEVICE_FRESH_MS,
    )
    val foregroundApp = if (
        appsAuthorized && peerDataFresh(
            input.appsQueriedAtMs, nowMs, PEER_APPS_FRESH_MS,
        )
    ) {
        input.foregroundAppName?.trim()?.takeIf { it.isNotBlank() }
    } else {
        null
    }

    // ---- 品牌标识（设备状态授权内；品牌是静态信息，过期也仍可显示） ----
    val brandLabel = if (deviceAuthorized) {
        peerBrandLabel(input.brand, input.manufacturer)
    } else {
        null
    }
    val model = if (deviceAuthorized) input.model.trim() else ""
    val brandText = when {
        !deviceAuthorized -> L10n.t("暂未同意查看设备状态，不显示")
        brandLabel != null && model.isNotBlank() ->
            L10n.tp((brandLabel), L10n.t(" · 型号 "), (model))
        brandLabel != null -> brandLabel
        model.isNotBlank() -> L10n.tp(L10n.t("品牌未知 · 型号 "), (model))
        else -> L10n.t("对方未提供（旧版未回传或系统未提供）")
    }

    // ---- 海拔（位置授权内；过期只作最后已知值明示） ----
    val altitude = input.altitudeMeters?.takeIf { it.isFinite() }
    val poorAccuracy = input.accuracyMeters
        ?.let { !it.isFinite() || it > 100f } == true
    val altitudeText = when {
        !locationAuthorized -> L10n.t("暂未同意查看位置，不显示")
        altitude == null -> L10n.t("暂无数据（对方定位未提供海拔）")
        else -> buildString {
            append(L10n.tp(L10n.t("约 "), (Math.round(altitude)), L10n.t(" 米")))
            if (altitude < 0.0) append(L10n.t("（低于海平面）"))
            if (poorAccuracy) append(L10n.t("，定位精度较差，仅供参考"))
            when {
                locationFresh ->
                    locationAge?.let { append("，$it") }
                locationAge != null ->
                    append(L10n.tp(L10n.t("，最后已知值（"), (locationAge), L10n.t("，已过期）")))
                else -> append(L10n.t("，采集时间未知"))
            }
        }
    }

    // ---- 移动/静止（新鲜位置 + 可用速度才判断） ----
    val speedKmh = input.speedMps
        ?.takeIf { it.isFinite() && it >= 0f }
        ?.let { raw ->
            val uncertainty = input.speedAccuracyMps
                ?.takeIf { it.isFinite() && it > 0f } ?: 0f
            (raw - uncertainty).coerceAtLeast(0f) * 3.6f
        }
    val movementPoorAccuracy = input.accuracyMeters
        ?.let { !it.isFinite() || it > 65f } == true &&
        (speedKmh == null || speedKmh < 35f)
    val movementKnown = locationFresh && speedKmh != null &&
        !movementPoorAccuracy
    val isMoving = if (movementKnown) speedKmh!! >= 2.5f else null
    val movementText = when {
        !locationAuthorized -> L10n.t("暂未同意查看位置，无法判断")
        !locationFresh && locationAge != null ->
            L10n.tp(L10n.t("位置数据已过期（"), (locationAge), L10n.t("），无法判断当前移动/静止"))
        !locationFresh -> L10n.t("暂无新鲜位置数据，无法判断")
        movementPoorAccuracy -> L10n.t("定位精度较差，无法判断移动/静止")
        speedKmh == null -> L10n.t("暂无速度数据，无法判断移动/静止")
        isMoving == true ->
            L10n.tp(L10n.t("移动中（速度约 "), ("%.1f".format(speedKmh)), " km/h）")
        else -> L10n.tp(L10n.t("静止（速度约 "), ("%.1f".format(speedKmh)), " km/h）")
    }

    // ---- 行为推测（明示推测非确定；无授权/过期/证据不足不推测） ----
    var guess: String? = null
    var basis: String? = null
    if (movementKnown) {
        val speed = speedKmh!!
        when {
            speed >= 350f -> {
                guess = L10n.t("推测：可能在乘飞机移动")
                basis = L10n.tp(L10n.t("根据速度约 "), ("%.0f".format(speed)), L10n.t(" km/h 推测，不是确定"))
            }
            speed >= 180f -> {
                guess = L10n.t("推测：可能在乘高铁/火车移动")
                basis = L10n.tp(L10n.t("根据速度约 "), ("%.0f".format(speed)), L10n.t(" km/h 推测，不是确定"))
            }
            speed >= 35f -> {
                guess = L10n.t("推测：可能在坐车移动")
                basis = L10n.tp(L10n.t("根据速度约 "), ("%.0f".format(speed)), L10n.t(" km/h 推测，")) +
                    L10n.t("分不清驾车还是乘车，不是确定")
            }
            speed >= 16f -> {
                guess = L10n.t("推测：可能在骑车")
                basis = L10n.tp(L10n.t("根据速度约 "), ("%.1f".format(speed)), L10n.t(" km/h 推测，不是确定"))
            }
            speed >= 7f -> {
                guess = L10n.t("推测：可能在跑步")
                basis = L10n.tp(L10n.t("根据速度约 "), ("%.1f".format(speed)), L10n.t(" km/h 推测，不是确定"))
            }
            speed >= 2.5f -> {
                guess = L10n.t("推测：可能在走路")
                basis = L10n.tp(L10n.t("根据速度约 "), ("%.1f".format(speed)), L10n.t(" km/h 推测，不是确定"))
            }
            else -> {
                // 静止：结合新鲜设备状态推测用机状态，不推测人的私密状态。
                val deviceGuess = peerDeviceUseGuess(
                    input, deviceFresh, foregroundApp,
                )
                if (deviceGuess != null) {
                    guess = deviceGuess.first
                    basis = L10n.tp(L10n.t("根据速度接近 0 且"), (deviceGuess.second), L10n.t("推测，不是确定"))
                } else {
                    guess = L10n.t("推测：可能处于静止状态")
                    basis = L10n.tp(L10n.t("根据速度约 "), ("%.1f".format(speed)), L10n.t(" km/h 推测，不是确定"))
                }
            }
        }
    } else {
        // 没有可用位置判定（未授权/过期/精度差/无速度）时，
        // 只用新鲜设备状态推测用机状态，依据里明说没用位置。
        val deviceGuess = peerDeviceUseGuess(
            input, deviceFresh, foregroundApp,
        )
        if (deviceGuess != null) {
            guess = deviceGuess.first
            basis = L10n.tp(L10n.t("根据"), (deviceGuess.second), L10n.t("推测（未用位置数据），不是确定"))
        }
    }
    val guessUnavailable = if (guess != null) {
        null
    } else {
        when {
            !locationAuthorized && !deviceAuthorized ->
                L10n.t("暂未同意查看位置/设备状态，不推测")
            locationAuthorized && !locationFresh && !deviceFresh ->
                L10n.t("数据已过期或暂无新鲜数据，不推测")
            else -> L10n.t("暂无足够数据，不推测")
        }
    }

    val freshnessText = buildList {
        if (locationAuthorized) {
            add(
                when {
                    locationAge == null -> L10n.t("位置数据时间未知")
                    locationFresh -> L10n.tp(L10n.t("位置数据 "), (locationAge))
                    else -> L10n.tp(L10n.t("位置数据 "), (locationAge), L10n.t("（已过期）"))
                },
            )
        }
        if (deviceAuthorized) {
            val deviceAge = peerDataAgeText(input.deviceCapturedAtMs, nowMs)
            add(
                when {
                    deviceAge == null -> L10n.t("设备状态时间未知")
                    deviceFresh -> L10n.tp(L10n.t("设备状态 "), (deviceAge))
                    else -> L10n.tp(L10n.t("设备状态 "), (deviceAge), L10n.t("（已过期）"))
                },
            )
        }
    }.joinToString(" · ").takeIf { it.isNotBlank() }

    return PeerCurrentStatus(
        peerDeviceId = input.peerDeviceId,
        peerName = input.peerName,
        authorizedScopes = input.authorizedScopes,
        brandLabel = brandLabel,
        brandText = brandText,
        altitudeText = altitudeText,
        movementText = movementText,
        isMoving = isMoving,
        behaviorGuessText = guess,
        behaviorGuessBasis = basis,
        behaviorGuessUnavailableText = guessUnavailable,
        freshnessText = freshnessText,
    )
}

/**
 * 只凭新鲜设备状态推测用机状态：返回（推测文案，依据短语），
 * 设备状态未授权/过期/屏幕状态未知时返回 null 不推测。
 * 前台应用是近似推断，依据里必须带「近似」。
 */
private fun peerDeviceUseGuess(
    input: PeerCurrentStatusInput,
    deviceFresh: Boolean,
    foregroundApp: String?,
): Pair<String, String>? {
    if (!deviceFresh) return null
    return when {
        input.screenOn == true && input.keyguardLocked == false -> {
            val appPart = foregroundApp?.let { L10n.tp(L10n.t("，前台应用近似为"), (it)) }.orEmpty()
            L10n.t("推测：可能正在使用手机") to L10n.tp(L10n.t("对方手机亮屏已解锁"), (appPart))
        }
        input.screenOn == true ->
            L10n.t("推测：可能未在操作手机") to L10n.t("对方手机亮屏但已锁屏")
        input.screenOn == false && input.charging == true ->
            L10n.t("推测：可能手机在充电静置") to L10n.t("对方手机息屏且充电中")
        input.screenOn == false ->
            L10n.t("推测：可能未在使用手机") to L10n.t("对方手机息屏")
        else -> null
    }
}

/**
 * 从会话状态汇总每位对方的当前状态：只认正在查看
 * （ACTIVE 且未过期）的会话——那是对方已同意（或长期
 * 授权命中）的证据；等待确认、我向对方共享、待我确认、
 * 授权镜像都不产生对方状态，无授权即无推测。同一对方
 * 的位置/设备状态/应用情况会话按 deviceId 合并，字段
 * 只从对应范围的会话取，不串范围。
 */
internal fun peerCurrentStatuses(
    sessionState: InteropUiState,
    nowMs: Long,
): List<PeerCurrentStatus> {
    val viewing = sharingStatusSnapshot(sessionState, nowMs).viewing
    return viewing
        .groupBy { it.peerDeviceId }
        .values
        .map { sessions ->
            val location = sessions.firstOrNull {
                it.scope == ConsentScope.LOCATION_SHARE
            }?.peerLocation
            val device = sessions.firstOrNull {
                it.scope == ConsentScope.DEVICE_STATUS
            }?.deviceStatus
            val apps = sessions.firstOrNull {
                it.scope == ConsentScope.APPS_USAGE
            }?.appsSnapshot
            peerCurrentStatus(
                PeerCurrentStatusInput(
                    peerDeviceId = sessions.first().peerDeviceId,
                    peerName = sessions.first().peerName,
                    authorizedScopes = sessions.map { it.scope }.toSet(),
                    altitudeMeters = location?.altitudeMeters,
                    speedMps = location?.speedMps,
                    speedAccuracyMps = location?.speedAccuracyMps,
                    accuracyMeters = location?.accuracyMeters,
                    locationCapturedAtMs = location?.capturedAtMs ?: 0L,
                    brand = device?.brand.orEmpty(),
                    manufacturer = device?.manufacturer.orEmpty(),
                    model = device?.model.orEmpty(),
                    // 旧版设备状态无详细信息（detailVersion=0）时
                    // screenOn/keyguardLocked 是默认值而非实测，
                    // 不拿默认值推测；charging 旧版也有，保留。
                    screenOn = device?.takeIf { it.hasDetail }?.screenOn,
                    keyguardLocked = device?.takeIf { it.hasDetail }
                        ?.keyguardLocked,
                    charging = device?.charging,
                    deviceCapturedAtMs = device?.capturedAtMs ?: 0L,
                    foregroundAppName = apps?.currentForeground?.appName,
                    appsQueriedAtMs = apps?.queriedAtMs ?: 0L,
                ),
                nowMs,
            )
        }
        .sortedBy { it.peerName }
}

/**
 * 对方当前状态入口卡（自订阅版）：给没有现成会话状态的页面
 * （如真实群组页 OwnGroupsScreen）直接挂。阶段51 只把卡
 * 挂在功能宫格里，而宫格只在主页无群组空状态与群组选择
 * 弹层里出现；已有群组的用户日常走的群组页根本没有这张
 * 卡，界面等于打不开。订阅带生命周期：切后台停收、回前台
 * 立即拿到最新一份，不显示旧计数。
 */
@Composable
internal fun SharingStatusCard(
    onSelectMember: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sessionState by InteropSessionManager.state
        .collectAsStateWithLifecycle()
    SharingStatusCard(
        sessionState = sessionState,
        onSelectMember = onSelectMember,
        modifier = modifier,
    )
}

/**
 * 对方当前状态入口卡：整行可点，打开明细（对方海拔高度、
 * 移动/静止、行为推测、品牌标识，以及谁在共享/查看/等待
 * 什么、已多久），明细里可一键全部停止（二次确认）。
 * 对方状态只来自已同意正在查看的位置/设备状态/应用情况
 * 会话；无授权时卡面只显示会话计数、明细明示不推测，
 * 不拿授权镜像或旧数据冒充对方当前状态。无会话时也保留
 * 入口并明示「当前无共享/查看」，让用户需要时找得到。
 * 游客不挂本卡（由调用方决定），游客没有会话、点了只会误导。
 */
@Composable
internal fun SharingStatusCard(
    sessionState: InteropUiState,
    onSelectMember: () -> Unit,
    modifier: Modifier = Modifier,
) {

    // 时钟每 15 秒走一格：计数滤过期、明细时长都靠它刷新。
    // 旧实现只在会话状态变化时重组，状态不变时时长定格、
    // 已过期条目一直挂着，看起来像数据不刷新。
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val snapshot = sharingStatusSnapshot(sessionState, nowMs)
    val sharing = snapshot.sharing
    val viewing = snapshot.viewing
    val waiting = snapshot.waiting
    val incoming = snapshot.incoming
    val total = snapshot.total
    val summary = snapshot.summary
    // 对方当前状态（已授权正在查看才有；无授权为空，不推测）。
    val peerStatuses = peerCurrentStatuses(sessionState, nowMs)
    val peerBrief = peerStatuses.firstOrNull()?.let { first ->
        if (peerStatuses.size > 1) {
            L10n.tp((first.briefText), L10n.t(" 等 "), (peerStatuses.size), L10n.t(" 人"))
        } else {
            first.briefText
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = if (total > 0) {
                    AppColors.accentDark.copy(alpha = 0.65f)
                } else {
                    AppColors.accent.copy(alpha = 0.35f)
                },
                shape = RoundedCornerShape(16.dp),
            )
            // 无障碍合并成一个可点节点：旧写法 semantics 与
            // clickable 是两个节点，读屏/无障碍点击落到无
            // 动作的描述节点上就是点击无反应。
            .semantics(mergeDescendants = true) {
                contentDescription = L10n.tp(L10n.t("对方当前状态，"), (summary)) +
                    (peerBrief?.let { "，$it" } ?: "") +
                    L10n.t("，点开选择成员查看")
            }
            .clickable(role = Role.Button) {
                // 点卡直接进选择成员，不弹提示；选好成员后
                // 自动查看该成员具体状态（仍须对方同意）。
                onSelectMember()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = L10n.t("对方当前状态"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Text(
                text = summary,
                fontSize = 13.sp,
                fontWeight = if (total > 0) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Normal
                },
                color = if (total > 0) {
                    AppColors.accentDark
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.68f)
                },
            )
            // 已授权对方的一行简述（含推测字样）；无授权不显示，
            // 不让卡面出现无依据的对方状态。
            peerBrief?.let { brief ->
                Text(
                    text = brief,
                    fontSize = 13.sp,
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.78f),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = L10n.t("选成员 ›"),
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = AppColors.accentDark,
        )
    }

}

/**
 * 明细里一位对方的当前状态：名字 + 品牌标识徽标，随后
 * 海拔高度、移动/静止、行为推测（连依据一起显示，明示
 * 推测不是确定；不推测时显示原因）、品牌/型号、数据时间。
 * 文案全部来自 [peerCurrentStatus] 纯函数，本组件只排版。
 */
@Composable
private fun PeerCurrentStatusDetail(peer: PeerCurrentStatus) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = peer.peerName,
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(Modifier.width(8.dp))
        // 品牌标识徽标：有品牌显示品牌，未授权/未知明示，
        // 不用假 Logo、不编造品牌。
        Text(
            text = peer.brandLabel ?: if (
                ConsentScope.DEVICE_STATUS in peer.authorizedScopes
            ) {
                L10n.t("品牌未知")
            } else {
                L10n.t("品牌暂未同意查看")
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (peer.brandLabel != null) {
                AppColors.accentDark
            } else {
                MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
            },
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .border(
                    width = 1.dp,
                    color = if (peer.brandLabel != null) {
                        AppColors.accentDark.copy(alpha = 0.65f)
                    } else {
                        AppColors.accent.copy(alpha = 0.35f)
                    },
                    shape = RoundedCornerShape(999.dp),
                )
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
    Spacer(Modifier.height(4.dp))
    Text(L10n.tp(L10n.t("海拔高度："), (peer.altitudeText)))
    Spacer(Modifier.height(4.dp))
    Text(L10n.tp(L10n.t("移动状态："), (peer.movementText)))
    Spacer(Modifier.height(4.dp))
    if (peer.behaviorGuessText != null) {
        Text(
            L10n.tp(L10n.t("行为推测："), (peer.behaviorGuessText.removePrefix("推测："))) +
                L10n.t("（推测，不是确定）"),
        )
        peer.behaviorGuessBasis?.let { basis ->
            Text(
                text = basis,
                fontSize = 13.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
            )
        }
    } else {
        Text(
            L10n.tp(L10n.t("行为推测："), (peer.behaviorGuessUnavailableText ?: L10n.t("暂无足够数据，不推测"))),
        )
    }
    Spacer(Modifier.height(4.dp))
    Text(L10n.tp(L10n.t("品牌标识："), (peer.brandText)))
    peer.freshnessText?.let { freshness ->
        Spacer(Modifier.height(4.dp))
        Text(
            text = freshness,
            fontSize = 13.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
        )
    }
}
