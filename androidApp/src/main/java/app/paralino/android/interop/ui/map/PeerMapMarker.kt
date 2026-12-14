package app.paralino.android.interop.ui.map

import app.paralino.android.interop.presence.Gender
import app.paralino.android.interop.session.PeerLocationData

/**
 * 地图标记数据结构约定（会话组 ↔ 地图组，第二十七阶段 A；
 * 第三十阶段 B 增加小人物标记字段）。
 *
 * 数据来源：互通位置会话回传的 [PeerLocationData]（端到端加密，
 * 同意后才有），由 [PeerLocationData.toPeerMapMarker] 转成本结构
 * 交给 [OwnMapScreen] 的 peerMarkers 参数渲染；OwnMapScreen 在
 * peerMarkers 为 null 时自动从 InteropSessionManager 状态取
 * 正在查看的位置会话标记，地图页无需额外接线。
 *
 * 约定：
 * - [lat]/[lng]：WGS-84 原始坐标。渲染层统一用 toMapLatLng()
 *   转 GCJ-02 后再打点（高德瓦片），调用方不要预先转换。
 * - [accuracyMeters]：精度半径（米），null/0 表示未知，不画精度圈。
 * - [capturedAtMs]：定位时刻 epoch 毫秒；界面显示「x 秒前」，
 *   超过 60 秒明示过期，不冒充实时位置。
 * - [markerId]：同一设备稳定不变（"peer-<deviceId>"），
 *   地图层据此复用图层、只更新位置，避免闪烁。
 * - [title]：标记点击/底部卡展示名（对方显示名）。
 * - [gender]：对方自报性别，决定小人物形象（女粉红裙装长发 /
 *   男蓝短发裤装 / 未设置灰）；对方没设置时 [Gender.UNSPECIFIED]，
 *   不猜测。
 * - [speedMps]：定位速度（米/秒），null 表示未知；喂给
 *   MotionClassifier 判走路/跑步/骑车/坐车等状态，也用于点击文案。
 * - [altitudeM]：海拔（米），null 表示未知；喂给 MotionClassifier
 *   判上下楼/爬山（看海拔变化趋势，单点海拔本身不展示）。
 */
data class PeerMapMarker(
    val markerId: String,
    val deviceId: String,
    val title: String,
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float? = null,
    val capturedAtMs: Long,
    val provider: String? = null,
    val gender: Gender = Gender.UNSPECIFIED,
    val speedMps: Float? = null,
    val altitudeM: Double? = null,
) {
    fun ageSeconds(nowMs: Long = System.currentTimeMillis()): Long =
        ((nowMs - capturedAtMs) / 1000).coerceAtLeast(0)

    fun isStale(nowMs: Long = System.currentTimeMillis()): Boolean =
        ageSeconds(nowMs) > 60

    /** 速度展示文案（km/h 一位小数）；未知返回 null，界面不编造。 */
    fun speedText(): String? =
        speedMps?.takeIf { it.isFinite() && it >= 0f }
            ?.let { "%.1f km/h".format(it * 3.6f) }
}

fun PeerLocationData.toPeerMapMarker(): PeerMapMarker = PeerMapMarker(
    markerId = "peer-$deviceId",
    deviceId = deviceId,
    title = displayName,
    lat = lat,
    lng = lng,
    accuracyMeters = accuracyMeters,
    capturedAtMs = capturedAtMs,
    provider = provider,
    // C 组定版字段 gender: String?（male/female/unspecified），
    // 未知/缺失由 fromWire 回落 UNSPECIFIED，不猜测。
    gender = Gender.fromWire(gender),
    speedMps = speedMps,
    altitudeM = altitudeMeters,
)
