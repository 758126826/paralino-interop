package app.paralino.android.interop.extras

import kotlinx.serialization.Serializable

/**
* 第二十七阶段 F 新增功能的数据模型（设备状态/剪贴板/文件/语音）。
* 全部走既有互通同意门禁：先 ConsentRequest→对方弹窗同意→
* ECDH 会话密钥密文回传，双方审计、常驻提示、可随时停止。
* 四个 scope 均进长期授权（standing 共十二项）：一次同意后免弹，
* 设置可逐项关；剪贴板敏感内容打码二次确认不因常设授权免除。
*/
object ExtrasLimits {
/** 文件发送上限 10MB：WS 分片回传，超限请改用相册/网盘。 */
const val FILE_MAX_BYTES = 10L * 1024 * 1024

/** 语音消息最长 60 秒（AAC 约 32kbps，60 秒约 240KB）。 */
const val VOICE_MAX_SECONDS = 60

/** 语音字节上限（防异常文件冒充语音）。 */
const val VOICE_MAX_BYTES = 2L * 1024 * 1024

/** 剪贴板文本上限（字符数），超限截断并明示。 */
const val CLIPBOARD_MAX_CHARS = 8_000

/** 设备状态回传周期（同意后每 15 秒一帧，停止即停）。 */
const val DEVICE_STATUS_INTERVAL_MS = 15_000L

fun humanBytes(bytes: Long): String = when {
bytes < 1024 -> "$bytes B"
bytes < 1024 * 1024 -> "${bytes / 1024} KB"
else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
}

/** 文件名清洗：只留安全字符，防路径穿越与超长名。 */
fun sanitizeFileName(raw: String): String {
val base = raw.substringAfterLast('/').substringAfterLast('\\')
.trim().ifBlank { "文件"}
val cleaned = base.map { ch ->
if (ch.isLetterOrDigit() || ch in "._- ()（）") ch else '_'
}.joinToString("")
return cleaned.take(80).ifBlank { "文件"}
}
}

/**
 * 对方手机详细信息快照（device.status 回传，任务4扩展）。
 *
 * 门禁不变：仍走 ConsentScope.DEVICE_STATUS 一项——对方弹窗同意
 * 或常设授权命中后才采集回传（ECDH 会话密文），设置逐项关即停，
 * 不新增 scope、不新增系统权限。只读系统公开状态，不采集
 * IMEI/序列号/MAC/BSSID 等硬件标识。
 *
 * 兼容：新字段全部带默认值。旧版对端回传的 JSON 缺新字段时
 * [detailVersion] 为 0，查看页明示旧版只回传电量/网络；
 * 新版回传给旧版查看端时未知键被 Json ignoreUnknownKeys 忽略。
 */
@Serializable
data class DeviceStatusSnapshot(
val batteryPercent: Int = -1,
val charging: Boolean = false,
/** 充电方式：交流/无线/USB/未充电。 */
val pluggedText: String = "未充电",
val batteryTempC: Float? = null,
/** 网络：Wi-Fi/移动数据/无网络/其他。 */
val networkText: String = "未知",
val metered: Boolean = false,
/** 下行带宽估计 kbps（系统估计，可能为 0=未知）。 */
val downstreamKbps: Int = 0,
val capturedAtMs: Long = 0L,
// ---- 任务4 详细信息扩展（detailVersion>=1 才有） ----
/** 详细信息版本：0=旧版仅电量/网络，1=本版全量。 */
val detailVersion: Int = 0,
val manufacturer: String = "",
val brand: String = "",
val model: String = "",
val deviceCodename: String = "",
/** 安卓版本如 15；[sdkInt] 如 35。 */
val androidRelease: String = "",
val sdkInt: Int = 0,
val securityPatch: String = "",
val appVersionName: String = "",
val appVersionCode: Long = 0L,
/** 内部存储总量/可用（字节，0=未知）。 */
val storageTotalBytes: Long = 0L,
val storageAvailableBytes: Long = 0L,
/** 运行内存总量/可用（字节，0=未知）。 */
val ramTotalBytes: Long = 0L,
val ramAvailableBytes: Long = 0L,
val lowMemory: Boolean = false,
val batteryHealthText: String = "",
val batteryVoltageMv: Int = 0,
/** 电池剩余电荷 mAh（-1=系统不支持）。 */
val batteryChargeCounterMah: Int = -1,
/** 瞬时电流 mA（符号口径各厂商不一，只作参考；null=不支持）。 */
val batteryCurrentMa: Int? = null,
val batteryTechnology: String = "",
val powerSaveMode: Boolean = false,
val thermalText: String = "",
val screenWidthPx: Int = 0,
val screenHeightPx: Int = 0,
val densityDpi: Int = 0,
val screenOn: Boolean = false,
val keyguardLocked: Boolean = false,
/** Wi-Fi 名称；空=未连 Wi-Fi 或系统未提供（无定位权限时安卓不给）。 */
val wifiSsid: String = "",
/** Wi-Fi 信号 dBm（负数，0=未知）。 */
val wifiSignalDbm: Int = 0,
val wifiLinkSpeedMbps: Int = 0,
val wifiFrequencyMhz: Int = 0,
val wifiStandardText: String = "",
val upstreamKbps: Int = 0,
val networkValidated: Boolean = false,
val vpnActive: Boolean = false,
/** 局域网 IP（无网络时为空）。 */
val localIpText: String = "",
/** 开机运行时长毫秒。 */
val uptimeMs: Long = 0L,
val cpuAbi: String = "",
val cpuCores: Int = 0,
val localeText: String = "",
val timeZoneId: String = "",
) {
fun summaryText(): String {
val battery = if (batteryPercent in 0..100) {
"电量 $batteryPercent%" + if (charging) " · 充电中（$pluggedText）" else " · 未充电"
} else {
"电量未知"
}
val temp = batteryTempC?.let { " · 电池 %.1f℃".format(it)}.orEmpty()
val net = "网络 $networkText" +
(if (metered) "（计费流量）" else "") +
(if (downstreamKbps > 0) " · 约 ${downstreamKbps / 1000} Mbps" else "")
return "$battery$temp\n$net"
}

/** 是否带任务4详细信息（旧版对端为 false）。 */
val hasDetail: Boolean get() = detailVersion >= 1

/**
 * 详细信息分组行（查看页逐组渲染）：组名 -> (标签, 值)。
 * 取不到的值明示「未知/系统未提供」，不留空、不编造。
 */
fun detailSections(): List<Pair<String, List<Pair<String, String>>>> {
val unknown = "未知"
fun textOrUnknown(v: String) = v.ifBlank { unknown }
val modelLine = listOf(manufacturer, model)
    .filter { it.isNotBlank() }
    .distinct()
    .joinToString(" ")
    .ifBlank { unknown }
val systemLine = if (androidRelease.isNotBlank()) {
    "Android $androidRelease" +
        if (sdkInt > 0) "（API $sdkInt）" else ""
} else {
    unknown
}
val appLine = if (appVersionName.isNotBlank()) {
    appVersionName +
        if (appVersionCode > 0) "（$appVersionCode）" else ""
} else {
    unknown
}
val screenLine = if (screenWidthPx > 0 && screenHeightPx > 0) {
    "${screenWidthPx}×${screenHeightPx}" +
        if (densityDpi > 0) " · ${densityDpi}dpi" else ""
} else {
    unknown
}
val screenStateLine = when {
    !screenOn -> "息屏"
    keyguardLocked -> "亮屏 · 已锁屏"
    else -> "亮屏 · 已解锁"
}
val cpuLine = listOf(
    cpuAbi,
    if (cpuCores > 0) "${cpuCores} 核" else "",
).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { unknown }
val localeLine = listOf(localeText, timeZoneId)
    .filter { it.isNotBlank() }
    .joinToString(" · ")
    .ifBlank { unknown }
val batteryLine =
    if (batteryPercent in 0..100) "$batteryPercent%" else unknown
val chargingLine =
    if (charging) "充电中（$pluggedText）" else "未充电"
val connectionLine = networkText +
    (if (metered) "（计费流量）" else "") +
    (if (vpnActive) " · VPN 已开启" else "")
val internetLine = when {
    networkText == "无网络" -> "无网络"
    networkValidated -> "已连通"
    else -> "未确认连通（可能无互联网）"
}
val bandwidthLine = if (downstreamKbps > 0 || upstreamKbps > 0) {
    "下行约 ${downstreamKbps / 1000} Mbps · " +
        "上行约 ${upstreamKbps / 1000} Mbps（系统估计）"
} else {
    unknown
}
val storageLine = if (storageTotalBytes > 0) {
    "可用 ${humanStorage(storageAvailableBytes)} / " +
        "共 ${humanStorage(storageTotalBytes)}"
} else {
    unknown
}
val ramLine = if (ramTotalBytes > 0) {
    "可用 ${humanStorage(ramAvailableBytes)} / " +
        "共 ${humanStorage(ramTotalBytes)}" +
        if (lowMemory) "（内存紧张）" else ""
} else {
    unknown
}
val uptimeLine = if (uptimeMs > 0) uptimeText(uptimeMs) else unknown

val wifiRows = mutableListOf<Pair<String, String>>()
if (networkText == "Wi-Fi") {
    wifiRows += "Wi-Fi 名称" to wifiSsid.ifBlank {
        "系统未提供（对方未开启定位权限时安卓不给名称）"
    }
    if (wifiStandardText.isNotBlank()) wifiRows += "Wi-Fi 标准" to wifiStandardText
    if (wifiFrequencyMhz > 0) {
        wifiRows += "频段" to wifiBandText(wifiFrequencyMhz)
    }
    if (wifiSignalDbm < 0) {
        wifiRows += "信号" to "$wifiSignalDbm dBm（${wifiSignalText(wifiSignalDbm)}）"
    }
    if (wifiLinkSpeedMbps > 0) {
        wifiRows += "连接速度" to "$wifiLinkSpeedMbps Mbps"
    }
}
val batteryRows = mutableListOf<Pair<String, String>>()
batteryRows += "电量" to batteryLine
batteryRows += "充电" to chargingLine
batteryTempC?.let { batteryRows += "电池温度" to "%.1f℃".format(it) }
if (batteryHealthText.isNotBlank()) batteryRows += "电池健康" to batteryHealthText
if (batteryVoltageMv > 0) {
    batteryRows += "电池电压" to "%.2f V".format(batteryVoltageMv / 1000.0)
}
if (batteryChargeCounterMah >= 0) {
    batteryRows += "剩余电荷" to "$batteryChargeCounterMah mAh"
}
batteryCurrentMa?.let { batteryRows += "瞬时电流" to "$it mA（参考）" }
if (batteryTechnology.isNotBlank()) batteryRows += "电池类型" to batteryTechnology
if (powerSaveMode) batteryRows += "省电模式" to "已开启"
if (thermalText.isNotBlank()) batteryRows += "发热状态" to thermalText
return listOf(
    "手机" to listOf(
        "型号" to modelLine,
        "品牌" to textOrUnknown(brand),
        "设备代号" to textOrUnknown(deviceCodename),
        "系统版本" to systemLine,
        "安全补丁" to textOrUnknown(securityPatch),
        "My Love 版本" to appLine,
        "屏幕" to screenLine,
        "屏幕状态" to screenStateLine,
        "处理器" to cpuLine,
        "开机时长" to uptimeLine,
        "语言 / 时区" to localeLine,
    ),
    "电量" to batteryRows,
    "网络" to (listOf(
        "连接" to connectionLine,
        "互联网" to internetLine,
        "带宽估计" to bandwidthLine,
        "局域网 IP" to localIpText.ifBlank { unknown },
    ) + wifiRows),
    "存储与内存" to listOf(
        "内部存储" to storageLine,
        "运行内存" to ramLine,
    ),
)
}

companion object {
/** 存储/内存容量人话（GB 一位小数，<1GB 用 MB）。 */
fun humanStorage(bytes: Long): String = when {
    bytes <= 0L -> "未知"
    bytes >= 1024L * 1024 * 1024 ->
        "%.1f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024L * 1024 ->
        "%.0f MB".format(bytes / 1024.0 / 1024.0)
    else -> "${bytes / 1024} KB"
}

/** Wi-Fi 频段人话。 */
fun wifiBandText(frequencyMhz: Int): String = when {
    frequencyMhz in 2400..2500 -> "2.4 GHz（$frequencyMhz MHz）"
    frequencyMhz in 4900..5900 -> "5 GHz（$frequencyMhz MHz）"
    frequencyMhz in 5900..7125 -> "6 GHz（$frequencyMhz MHz）"
    frequencyMhz > 0 -> "$frequencyMhz MHz"
    else -> "未知"
}

/** Wi-Fi 信号强弱人话（dBm 越接近 0 越强）。 */
fun wifiSignalText(dbm: Int): String = when {
    dbm >= -50 -> "很强"
    dbm >= -60 -> "强"
    dbm >= -70 -> "一般"
    dbm >= -80 -> "弱"
    else -> "很弱"
}

/** 开机时长人话。 */
fun uptimeText(uptimeMs: Long): String {
    val totalMinutes = uptimeMs / 60_000L
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> "$days 天 $hours 小时"
        hours > 0 -> "$hours 小时 $minutes 分钟"
        else -> "$minutes 分钟"
    }
}
}
}

/**
 * 剪贴板载荷。敏感内容发送端先打码预览并二次确认，见 ClipboardGuard。
 *
 * [state] 区分「读到的结果」而不是只靠 text 是否为空猜：
 * - [STATE_TEXT]：[text] 是对方当前剪贴板文字；
 * - [STATE_EMPTY]：对方剪贴板确实没有文字（前台可读且为空）；
 * - [STATE_UNREADABLE]：安卓 10+ 后台/无焦点时系统不让读，
 *   旧实现把这种情况误报成「剪贴板是空的」；
 * - [STATE_NON_TEXT]：剪贴板里是图片/文件等非文字内容；
 * - [STATE_SENSITIVE_BLOCKED]：含敏感内容未自动发送（[text] 为空，
 *   原文不发出），等对方本机确认后再发。
 * 旧版对端不带 state 时默认 [STATE_TEXT]，空 text 仍按空处理；
 * 新字段对旧版接收端是未知键，Json ignoreUnknownKeys 忽略。
 */
@Serializable
data class ClipboardPayload(
val text: String,
/** 发送端检测到疑似验证码/卡号/身份证等敏感内容。 */
val sensitive: Boolean = false,
val truncated: Boolean = false,
val sentAtMs: Long = 0L,
val state: String = STATE_TEXT,
) {
companion object {
const val STATE_TEXT = "text"
const val STATE_EMPTY = "empty"
const val STATE_UNREADABLE = "unreadable"
const val STATE_NON_TEXT = "non_text"
const val STATE_SENSITIVE_BLOCKED = "sensitive_blocked"
}
}

/** 文件发送元信息（内容走既有分片通道 kind=file.data）。 */
@Serializable
data class FileMeta(
val fileName: String,
val sizeBytes: Long,
val mimeType: String = "application/octet-stream",
)

/** 语音消息元信息（内容走分片通道 kind=voice.data，AAC/M4A）。 */
@Serializable
data class VoiceMeta(
val durationSeconds: Int,
val sizeBytes: Long,
)
