package app.paralino.android.ui.map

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
    ConsentScope.LOCATION_SHARE -> "位置"
    ConsentScope.ALBUM_READ -> "相册"
    ConsentScope.SCREEN_CAPTURE -> "截屏"
    ConsentScope.SCREEN_LIVE -> "实时屏幕"
    ConsentScope.CAMERA_FRONT -> "前置摄像头"
    ConsentScope.CAMERA_BACK -> "后置摄像头"
    ConsentScope.MIC_LIVE -> "麦克风"
    ConsentScope.APPS_USAGE -> "应用情况"
    ConsentScope.DEVICE_STATUS -> "设备状态"
    ConsentScope.CLIPBOARD_SHARE -> "剪贴板"
    ConsentScope.FILE_SEND -> "文件"
    ConsentScope.VOICE_MESSAGE -> "语音"
    ConsentScope.CALL_AUDIO -> "语音通话"
    ConsentScope.CALL_VIDEO -> "视频通话"
    ConsentScope.VAULT_SAVE -> "保存"
}

private fun elapsedText(startedAtMs: Long, nowMs: Long): String {
    if (startedAtMs <= 0L) return ""
    val minutes = ((nowMs - startedAtMs) / 60_000L).coerceAtLeast(0L)
    return if (minutes < 1L) " · 刚开始" else " · 已 $minutes 分钟"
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
            "当前无共享/查看"
        } else {
            buildList {
                if (sharing.isNotEmpty()) add("正在共享 ${sharing.size} 项")
                if (viewing.isNotEmpty()) add("正在查看 ${viewing.size} 项")
                if (waiting.isNotEmpty()) add("等待确认 ${waiting.size} 项")
                if (incoming != null) add("待我确认 1 项")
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
                    true -> "移动中"
                    false -> "静止"
                    null -> "移动状态未知"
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
        "${ageMs / 1_000L} 秒前"
    } else {
        "${ageMs / 60_000L} 分钟前"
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
        "samsung" -> "三星 Samsung"
        "xiaomi", "redmi", "poco" -> "小米 Xiaomi"
        "huawei" -> "华为 HUAWEI"
        "honor" -> "荣耀 HONOR"
        "oppo" -> "OPPO"
        "vivo" -> "vivo"
        "iqoo" -> "iQOO"
        "oneplus" -> "一加 OnePlus"
        "realme" -> "真我 realme"
        "meizu" -> "魅族 MEIZU"
        "google" -> "谷歌 Google"
        "sony" -> "索尼 Sony"
        "motorola" -> "摩托罗拉 Motorola"
        "nubia" -> "努比亚 nubia"
        "redmagic" -> "红魔 REDMAGIC"
        "zte" -> "中兴 ZTE"
        "lenovo" -> "联想 Lenovo"
        "asus" -> "华硕 ASUS"
        "nokia" -> "诺基亚 Nokia"
        "apple" -> "苹果 Apple"
        else -> raw.take(24)
    }
}

/**
 * 由一份已门禁的输入算「对方当前状态」（纯逻辑，可单测）。
 *
 * 推测口径（保守、明示）：速度分档与 MotionClassifier 一致
 * （<1 静止、1–7 走路、7–16 跑步、16–35 骑车、35–180
 * 坐车、180–350 高铁、>350 飞机，km/h），但这里只有
 * 单点速度、没有持续确认，所以只说「推测可能…」并写明
 * 依据；精度 >100 米的速度不参与判定（与分类器一致）。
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
        !deviceAuthorized -> "暂未同意查看设备状态，不显示"
        brandLabel != null && model.isNotBlank() ->
            "$brandLabel · 型号 $model"
        brandLabel != null -> brandLabel
        model.isNotBlank() -> "品牌未知 · 型号 $model"
        else -> "对方未提供（旧版未回传或系统未提供）"
    }

    // ---- 海拔（位置授权内；过期只作最后已知值明示） ----
    val altitude = input.altitudeMeters?.takeIf { it.isFinite() }
    val poorAccuracy = input.accuracyMeters
        ?.let { !it.isFinite() || it > 100f } == true
    val altitudeText = when {
        !locationAuthorized -> "暂未同意查看位置，不显示"
        altitude == null -> "暂无数据（对方定位未提供海拔）"
        else -> buildString {
            append("约 ${Math.round(altitude)} 米")
            if (altitude < 0.0) append("（低于海平面）")
            if (poorAccuracy) append("，定位精度较差，仅供参考")
            when {
                locationFresh ->
                    locationAge?.let { append("，$it") }
                locationAge != null ->
                    append("，最后已知值（$locationAge，已过期）")
                else -> append("，采集时间未知")
            }
        }
    }

    // ---- 移动/静止（新鲜位置 + 可用速度才判断） ----
    val speedKmh = input.speedMps
        ?.takeIf { it.isFinite() && it >= 0f }
        ?.let { it * 3.6f }
    val movementKnown = locationFresh && speedKmh != null && !poorAccuracy
    val isMoving = if (movementKnown) speedKmh!! >= 1f else null
    val movementText = when {
        !locationAuthorized -> "暂未同意查看位置，无法判断"
        !locationFresh && locationAge != null ->
            "位置数据已过期（$locationAge），无法判断当前移动/静止"
        !locationFresh -> "暂无新鲜位置数据，无法判断"
        poorAccuracy -> "定位精度较差，无法判断移动/静止"
        speedKmh == null -> "暂无速度数据，无法判断移动/静止"
        isMoving == true ->
            "移动中（速度约 ${"%.1f".format(speedKmh)} km/h）"
        else -> "静止（速度约 ${"%.1f".format(speedKmh)} km/h）"
    }

    // ---- 行为推测（明示推测非确定；无授权/过期/证据不足不推测） ----
    var guess: String? = null
    var basis: String? = null
    if (movementKnown) {
        val speed = speedKmh!!
        when {
            speed >= 350f -> {
                guess = "推测：可能在乘飞机移动"
                basis = "根据速度约 ${"%.0f".format(speed)} km/h 推测，不是确定"
            }
            speed >= 180f -> {
                guess = "推测：可能在乘高铁/火车移动"
                basis = "根据速度约 ${"%.0f".format(speed)} km/h 推测，不是确定"
            }
            speed >= 35f -> {
                guess = "推测：可能在坐车移动"
                basis = "根据速度约 ${"%.0f".format(speed)} km/h 推测，" +
                    "分不清驾车还是乘车，不是确定"
            }
            speed >= 16f -> {
                guess = "推测：可能在骑车"
                basis = "根据速度约 ${"%.1f".format(speed)} km/h 推测，不是确定"
            }
            speed >= 7f -> {
                guess = "推测：可能在跑步"
                basis = "根据速度约 ${"%.1f".format(speed)} km/h 推测，不是确定"
            }
            speed >= 1f -> {
                guess = "推测：可能在走路"
                basis = "根据速度约 ${"%.1f".format(speed)} km/h 推测，不是确定"
            }
            else -> {
                // 静止：结合新鲜设备状态推测用机状态，不推测人的私密状态。
                val deviceGuess = peerDeviceUseGuess(
                    input, deviceFresh, foregroundApp,
                )
                if (deviceGuess != null) {
                    guess = deviceGuess.first
                    basis = "根据速度接近 0 且${deviceGuess.second}推测，不是确定"
                } else {
                    guess = "推测：可能处于静止状态"
                    basis = "根据速度约 ${"%.1f".format(speed)} km/h 推测，不是确定"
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
            basis = "根据${deviceGuess.second}推测（未用位置数据），不是确定"
        }
    }
    val guessUnavailable = if (guess != null) {
        null
    } else {
        when {
            !locationAuthorized && !deviceAuthorized ->
                "暂未同意查看位置/设备状态，不推测"
            locationAuthorized && !locationFresh && !deviceFresh ->
                "数据已过期或暂无新鲜数据，不推测"
            else -> "暂无足够数据，不推测"
        }
    }

    val freshnessText = buildList {
        if (locationAuthorized) {
            add(
                when {
                    locationAge == null -> "位置数据时间未知"
                    locationFresh -> "位置数据 $locationAge"
                    else -> "位置数据 $locationAge（已过期）"
                },
            )
        }
        if (deviceAuthorized) {
            val deviceAge = peerDataAgeText(input.deviceCapturedAtMs, nowMs)
            add(
                when {
                    deviceAge == null -> "设备状态时间未知"
                    deviceFresh -> "设备状态 $deviceAge"
                    else -> "设备状态 $deviceAge（已过期）"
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
            val appPart = foregroundApp?.let { "，前台应用近似为$it" }.orEmpty()
            "推测：可能正在使用手机" to "对方手机亮屏已解锁$appPart"
        }
        input.screenOn == true ->
            "推测：可能未在操作手机" to "对方手机亮屏但已锁屏"
        input.screenOn == false && input.charging == true ->
            "推测：可能手机在充电静置" to "对方手机息屏且充电中"
        input.screenOn == false ->
            "推测：可能未在使用手机" to "对方手机息屏"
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
internal fun SharingStatusCard(modifier: Modifier = Modifier) {
    val sessionState by InteropSessionManager.state
        .collectAsStateWithLifecycle()
    SharingStatusCard(sessionState = sessionState, modifier = modifier)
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
    modifier: Modifier = Modifier,
) {
    // 弹窗开关用 rememberSaveable：本卡在群组选择弹层的
    // LazyColumn 条目里，条目被回收/弹层重组/旋转时普通
    // remember 会丢，点开的明细会自己消失像点击无反应；
    // saveable 随条目键保存，回来仍是打开状态。
    var showDetail by rememberSaveable { mutableStateOf(false) }
    var confirmStopAll by rememberSaveable { mutableStateOf(false) }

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
    // 会话在二次确认打开期间已全部结束/过期：自动收起确认框，
    // 不留一个 saveable 的 true 在下次有会话时自己弹出来。
    LaunchedEffect(snapshot.stoppableTotal) {
        if (snapshot.stoppableTotal == 0) confirmStopAll = false
    }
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
            "${first.briefText} 等 ${peerStatuses.size} 人"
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
                contentDescription = "对方当前状态，$summary" +
                    (peerBrief?.let { "，$it" } ?: "") +
                    "，点开查看明细"
            }
            .clickable(role = Role.Button) {
                nowMs = System.currentTimeMillis()
                showDetail = true
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "对方当前状态",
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
            text = "查看 ›",
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = AppColors.accentDark,
        )
    }

    if (showDetail) {
        AlertDialog(
            onDismissRequest = { showDetail = false },
            title = { Text("对方当前状态") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (peerStatuses.isEmpty()) {
                        // 无授权不显示推测：明示要先经对方同意，
                        // 不拿等待/共享/授权镜像凑对方状态。
                        Text(
                            "暂无对方当前状态可显示。点「位置」或" +
                                "「设备状态」选一位成员，对方同意" +
                                "（或长期授权命中）后，这里才会显示" +
                                "对方海拔高度、移动/静止、品牌标识" +
                                "和行为推测；没有授权时不显示推测。",
                        )
                        Spacer(Modifier.height(10.dp))
                    } else {
                        peerStatuses.forEach { peer ->
                            PeerCurrentStatusDetail(peer)
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                    if (total == 0) {
                        Text(
                            "现在没有正在共享、查看、等待确认或待你确认的功能。",
                        )
                    } else {
                        Text(
                            "共享/查看会话",
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        sharing.forEach { item ->
                            Text(
                                "正在向${item.peerName}共享" +
                                    quickScopeLabel(item.scope) +
                                    elapsedText(item.startedAtMs, nowMs),
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        viewing.forEach { item ->
                            Text(
                                "正在查看${item.peerName}的" +
                                    quickScopeLabel(item.scope) +
                                    elapsedText(item.startedAtMs, nowMs),
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        waiting.forEach { item ->
                            Text(
                                "等待${item.peerName}确认" +
                                    quickScopeLabel(item.scope) +
                                    elapsedText(item.startedAtMs, nowMs),
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        incoming?.let { item ->
                            Text(
                                "${item.peerName}请求查看你的" +
                                    quickScopeLabel(item.scope) +
                                    "，待你确认（在同意弹窗里处理，" +
                                    "全部停止不含这一项）",
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            },
            confirmButton = {
                if (snapshot.stoppableTotal > 0) {
                    TextButton(onClick = { confirmStopAll = true }) {
                        Text("全部停止")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDetail = false }) {
                    Text("知道了")
                }
            },
        )
    }

    if (confirmStopAll) {
        AlertDialog(
            onDismissRequest = { confirmStopAll = false },
            title = { Text("全部停止？") },
            text = {
                Text(
                    "将停止全部 ${snapshot.stoppableTotal} 项共享/查看/等待，" +
                        "对方会收到已停止。之后要再看，重新点功能申请即可。" +
                        if (incoming != null) {
                            "待你确认的请求不在全部停止内。"
                        } else {
                            ""
                        },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        // 与逐项停止同一路径：共享/查看/等待逐条停，
                        // 重复调用无副作用；停完状态卡自动归零。
                        sharing.forEach {
                            InteropSessionManager.stopSession(
                                it.peerDeviceId, it.scope,
                            )
                        }
                        (viewing + waiting).forEach {
                            InteropSessionManager.stopSession(
                                it.peerDeviceId, it.scope,
                            )
                        }
                        confirmStopAll = false
                        showDetail = false
                    },
                ) { Text("全部停止") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStopAll = false }) {
                    Text("先不停止")
                }
            },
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
                "品牌未知"
            } else {
                "品牌暂未同意查看"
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
    Text("海拔高度：${peer.altitudeText}")
    Spacer(Modifier.height(4.dp))
    Text("移动状态：${peer.movementText}")
    Spacer(Modifier.height(4.dp))
    if (peer.behaviorGuessText != null) {
        Text(
            "行为推测：${peer.behaviorGuessText.removePrefix("推测：")}" +
                "（推测，不是确定）",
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
            "行为推测：${peer.behaviorGuessUnavailableText ?: "暂无足够数据，不推测"}",
        )
    }
    Spacer(Modifier.height(4.dp))
    Text("品牌标识：${peer.brandText}")
    peer.freshnessText?.let { freshness ->
        Spacer(Modifier.height(4.dp))
        Text(
            text = freshness,
            fontSize = 13.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
        )
    }
}
