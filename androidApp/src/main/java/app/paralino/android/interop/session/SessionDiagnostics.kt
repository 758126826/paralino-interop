package app.paralino.android.interop.session

import app.paralino.android.utils.L10n

import kotlinx.serialization.Serializable

/**
 * 会话数据回传诊断（第二十七阶段 A）。
 *
 * 背景：真机上同意流程能通、共享常驻条正常，但双方看不到内容，
 * 界面只停在「对方已同意，正在建立会话…」，无从判断断在哪一步。
 * 本文件给每条会话一条可展示的诊断状态：阶段（中文）+ 失败
 * 原因码（英文短码，便于对照日志/反馈）+ 一句中文细节。
 *
 * 阶段顺序（发起方视角）：已请求 → 已同意 → 对方采集 → 已发送
 * （对方已发出）→ 已收到 → 已解密 → 已显示。被请求方（共享方）
 * 视角复用同一组阶段：已同意 → 采集（本机）→ 已发送 → 对方
 * 回 ack 后记为已显示（对方已收到并显示）。任一步失败记
 * [DiagStage.FAILED] 并带 [DiagCode] 原因码，不再静默丢弃。
 */
enum class DiagStage(val label: String) {
    REQUESTED(L10n.t("已请求")),
    CONSENTED(L10n.t("已同意")),
    COLLECTING(L10n.t("对方采集")),
    SENT(L10n.t("已发送")),
    RECEIVED(L10n.t("已收到")),
    DECRYPTED(L10n.t("已解密")),
    DISPLAYED(L10n.t("已显示")),
    FAILED(L10n.t("失败")),
}

/** 失败/卡住原因码：界面原样展示，反馈时报这个码即可定位。 */
object DiagCode {
    /** 会话数据里的会话标识与本机会话对不上（旧版两端标识不一致即此码）。 */
    const val SESSION_ID_MISMATCH = "SESSION_ID_MISMATCH"

    /** 密文解密/认证失败（密钥不一致或数据损坏）。 */
    const val DECRYPT_FAILED = "DECRYPT_FAILED"

    /** 解密成功但内层消息解析失败。 */
    const val PARSE_FAILED = "PARSE_FAILED"

    /** 数据比授权（grant）先到，已暂存，授权到达后自动重放。 */
    const val DATA_BEFORE_GRANT = "DATA_BEFORE_GRANT"

    /** 对方已同意（回执 CONSENTED）但授权信令迟迟未到。 */
    const val GRANT_NOT_RECEIVED = "GRANT_NOT_RECEIVED"

    /** 本机信令发送失败（连接未建立/已断开）。 */
    const val SEND_FAILED = "SEND_FAILED"

    /** 等信令连接超时。 */
    const val SIGNALING_TIMEOUT = "SIGNALING_TIMEOUT"

    /** relay 回「peer not in room」：对方信令连接不在房间。 */
    const val PEER_NOT_IN_ROOM = "PEER_NOT_IN_ROOM"

    /** 等待对方系统授权/权限（截屏弹窗、相册/定位权限等）。 */
    const val PERMISSION_PENDING = "PERMISSION_PENDING"

    /** 对方未授予系统权限。 */
    const val PERMISSION_DENIED = "PERMISSION_DENIED"

    /** 对方采集失败（相册读不到、应用情况未开启、截屏失败等）。 */
    const val COLLECT_FAILED = "COLLECT_FAILED"

    /** 对方暂时没有可用定位。 */
    const val NO_FIX = "NO_FIX"

    /** 二进制分片未收齐。 */
    const val CHUNK_INCOMPLETE = "CHUNK_INCOMPLETE"

    /** 已发出但对方长时间未回确认（ack）。 */
    const val ACK_TIMEOUT = "ACK_TIMEOUT"

    /** 对方回传了错误消息。 */
    const val PEER_ERROR = "PEER_ERROR"

    /** WebRTC 初始化/轨道/SDP 出错（摄像头/屏幕/麦克风连接面）。 */
    const val WEBRTC_FAILED = "WEBRTC_FAILED"

    /** 前台服务启动被系统拒绝（后台限制/权限）。 */
    const val SERVICE_START_FAILED = "SERVICE_START_FAILED"

    /** 对方应用在后台，系统不允许后台启动共享，已提醒对方打开应用等待自动开始。 */
    const val WAITING_PEER_FOREGROUND = "WAITING_PEER_FOREGROUND"

    /** 观看端渲染器初始化失败。 */
    const val RENDER_FAILED = "RENDER_FAILED"
}

data class SessionDiagnostics(
    val stage: DiagStage = DiagStage.REQUESTED,
    val code: String = "",
    val detail: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    /** 界面一行展示：「诊断：已同意 · 对方采集中…」失败时带原因码。 */
    fun displayText(): String {
        val base = L10n.tp(L10n.t("诊断："), (stage.label))
        val withCode = if (code.isBlank()) base else "$base（$code）"
        return if (detail.isBlank()) withCode else "$withCode · $detail"
    }
}

/**
 * 对方位置结构化数据（位置会话 kind="location" 的内层 text JSON）。
 *
 * 与地图组的标记数据结构约定（见 ui/map/PeerMapMarker.kt）：
 * - [lat]/[lng] 为 WGS-84 原始坐标（安卓 Location 原值），
 *   地图渲染时由地图层转 GCJ-02（toMapLatLng），发送端不转换，
 *   避免两端重复转换偏移。
 * - [accuracyMeters] 为定位精度半径（米），未知为 null，
 *   地图据此画精度圈；null 时不画圈。
 * - [capturedAtMs] 为定位时刻 epoch 毫秒，界面据此显示「x 秒前」，
 *   超过 60 秒视为过期并明示，不冒充实时。
 * - [provider] 为 gps/network/passive/fused，仅作诊断展示。
 * - [altitudeMeters] 为海拔（米），定位无海拔时 null（旧版不发）。
 * - [gender] 为发送方性别 wire（male/female/unspecified），
 *   旧版不发、接收端按 null 处理；随位置端到端加密传输。
 * 旧版对端发的是纯文本位置，接收端兼容解析（只显示文本、无标记）。
 */
@Serializable
data class PeerLocationData(
    val deviceId: String,
    val displayName: String,
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float? = null,
    val capturedAtMs: Long,
    val provider: String? = null,
    val speedMps: Float? = null,
    /** 速度精度（米每秒）；静止判定扣误差防漂移误判，旧版不发。 */
    val speedAccuracyMps: Float? = null,
    val bearingDeg: Float? = null,
    val altitudeMeters: Double? = null,
    val gender: String? = null,
    /** 隐私区遮蔽：true 时 lat/lng 只是隐私区中心、accuracy 为区半径，
     *  界面只显示 [maskMessage]，不得当准确位置用。旧版不发。 */
    val masked: Boolean = false,
    val maskMessage: String? = null,
    /** 模糊精度：true 时坐标已按共享设置模糊，界面明示约数。 */
    val blurred: Boolean = false,
) {
    fun ageSeconds(nowMs: Long = System.currentTimeMillis()): Long =
        ((nowMs - capturedAtMs) / 1000).coerceAtLeast(0)

    fun summaryText(nowMs: Long = System.currentTimeMillis()): String {
        if (masked) {
            return (maskMessage?.ifBlank { null } ?: L10n.t("在隐私区内")) +
                L10n.tp(L10n.t("（准确位置已遮蔽，"), (ageSeconds(nowMs)), L10n.t(" 秒前）"))
        }
        val accuracy = accuracyMeters?.let { L10n.t("，精度约 %.0f 米").format(it) } ?: ""
        return L10n.t("纬度 %.6f，经度 %.6f（%d 秒前%s）").format(
            lat, lng, ageSeconds(nowMs), accuracy,
        )
    }
}
