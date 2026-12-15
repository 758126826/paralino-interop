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

/** 设备电量/充电/网络快照（device.status 回传）。 */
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
}

/** 剪贴板载荷。敏感内容发送端先打码预览并二次确认，见 ClipboardGuard。 */
@Serializable
data class ClipboardPayload(
val text: String,
/** 发送端检测到疑似验证码/卡号/身份证等敏感内容。 */
val sensitive: Boolean = false,
val truncated: Boolean = false,
val sentAtMs: Long = 0L,
)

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
