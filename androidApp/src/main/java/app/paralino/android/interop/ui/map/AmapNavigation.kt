package app.paralino.android.interop.ui.map

import app.paralino.android.utils.L10n

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.paralino.android.ui.map.maplibre.toMapLatLng
import app.paralino.core.models.location.LatLng

/**
 * 跳转高德地图导航到对方位置（任务 C）。
 *
 * 坐标口径（铁律）：入参 [PeerMapMarker.lat]/[PeerMapMarker.lng] 与
 * 本机位置都是 WGS-84 原始坐标；本文件在拼 URI 前统一经
 * [toMapLatLng] 转 GCJ-02，调用方不要预先转换（防二次偏移）。
 * 高德 URI 里 dev=0 表示坐标已是 GCJ-02（已加偏），不要改成 1，
 * 否则高德会再偏一次、终点差几百米。
 *
 * 回退链（每步失败才走下一步，不静默）：
 * 1. androidamap://navi —— 高德 App 直接进导航；
 * 2. androidamap://route/plan —— 高德 App 路线规划（带起点，
 *    本机位置未知时省略起点、高德用当前定位）；
 * 3. https://uri.amap.com/navigation —— 高德网页导航
 *    （callnative=0，避免网页再试图拉起 App 形成回环）；
 * 4. geo: 系统地图选择器 —— 交给系统选已装的地图 App
 *    （坐标仍传 GCJ-02，与国内地图口径一致）。
 * 全部失败返回 [AmapNavResult.FAILED]，由界面中文明示。
 */
enum class AmapNavResult {
    AMAP_NAVI,
    AMAP_ROUTE,
    AMAP_WEB,
    SYSTEM_CHOOSER,
    FAILED,
}

/** 纯字符串拼 URI（不依赖 Android Uri），便于 JVM 单测锁定参数口径。 */
object AmapNavUris {

    private const val SOURCE_APP = "MyLove"

    /** 高德 App 直接导航。lat/lon 为 GCJ-02，dev=0=已加偏。 */
    fun naviUri(destGcj: LatLng, destName: String): String =
        "androidamap://navi?sourceApplication=$SOURCE_APP" +
            "&poiname=${encode(destName)}" +
            "&lat=${destGcj.lat}&lon=${destGcj.lng}&dev=0&style=0"

    /**
     * 高德 App 路线规划。originGcj 为 null 时省略起点参数，
     * 高德以当前定位为起点。t=0 驾车。
     */
    fun routeUri(destGcj: LatLng, destName: String, originGcj: LatLng?): String {
        val origin = if (originGcj != null) {
            "&slat=${originGcj.lat}&slon=${originGcj.lng}" +
                "&sname=${encode(L10n.t("我的位置"))}"
        } else {
            ""
        }
        return "androidamap://route/plan/?sourceApplication=$SOURCE_APP" +
            origin +
            "&dlat=${destGcj.lat}&dlon=${destGcj.lng}" +
            "&dname=${encode(destName)}&dev=0&t=0"
    }

    /** 高德网页导航。注意 to=经度,纬度,名称（与 navi 的 lat/lon 顺序相反）。 */
    fun webUri(destGcj: LatLng, destName: String): String =
        "https://uri.amap.com/navigation" +
            "?to=${destGcj.lng},${destGcj.lat},${encode(destName)}" +
            "&mode=car&src=$SOURCE_APP&coordinate=gaode&callnative=0"

    /** 系统地图 geo URI（GCJ-02，与国内地图口径一致）。 */
    fun geoUri(destGcj: LatLng, destName: String): String =
        "geo:${destGcj.lat},${destGcj.lng}" +
            "?q=${destGcj.lat},${destGcj.lng}(${encode(destName)})"

    /** UTF-8 百分号编码（空格编 %20 不用 +，高德/geo 都能正确解）。 */
    fun encode(value: String): String {
        val sb = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
                ch == '-' || ch == '_' || ch == '.' || ch == '~'
            ) {
                sb.append(ch)
            } else {
                sb.append('%')
                sb.append("0123456789ABCDEF"[c shr 4])
                sb.append("0123456789ABCDEF"[c and 0x0F])
            }
        }
        return sb.toString()
    }
}

private fun LatLng.isValidCoordinate(): Boolean =
    lat.isFinite() && lng.isFinite() &&
        lat in -90.0..90.0 && lng in -180.0..180.0 &&
        !(lat == 0.0 && lng == 0.0)

/**
 * 导航到对方：WGS-84 入参在此转 GCJ-02 后按回退链拉起。
 * [myLocationWgs] 为本机位置（点过「我的位置」才有），仅作
 * route 的起点；没有也不阻塞导航。
 */
fun navigateToPeerInAmap(
    context: Context,
    marker: PeerMapMarker,
    myLocationWgs: LatLng?,
): AmapNavResult = navigateToLatLngInAmap(
    context = context,
    destWgs = LatLng(marker.lat, marker.lng),
    destName = marker.title.ifBlank { L10n.t("对方位置") },
    originWgs = myLocationWgs,
)

/**
 * 导航到任意标记位置（主页地图搜索/点选标记用，任务 4）：
 * 与导航到对方同一回退链、同一坐标口径——[destWgs] 与
 * [originWgs] 都是 WGS-84 原始坐标，在此统一转 GCJ-02，
 * 调用方不要预先转换（防二次偏移）。[originWgs] 为本机位置，
 * 没有也不阻塞导航（高德用当前定位作起点）。
 */
fun navigateToLatLngInAmap(
    context: Context,
    destWgs: LatLng,
    destName: String,
    originWgs: LatLng?,
): AmapNavResult {
    if (!destWgs.isValidCoordinate()) return AmapNavResult.FAILED
    val destGcj = destWgs.toMapLatLng()
    val originGcj = originWgs
        ?.takeIf { it.isValidCoordinate() }
        ?.toMapLatLng()
    val safeDestName = destName.ifBlank { L10n.t("标记位置") }

    fun tryStart(uri: String, chooserTitle: String? = null): Boolean =
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            context.startActivity(
                if (chooserTitle != null) {
                    Intent.createChooser(intent, chooserTitle)
                } else {
                    intent
                },
            )
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }

    if (tryStart(AmapNavUris.naviUri(destGcj, safeDestName))) {
        return AmapNavResult.AMAP_NAVI
    }
    if (tryStart(AmapNavUris.routeUri(destGcj, safeDestName, originGcj))) {
        return AmapNavResult.AMAP_ROUTE
    }
    if (tryStart(AmapNavUris.webUri(destGcj, safeDestName))) {
        return AmapNavResult.AMAP_WEB
    }
    if (tryStart(AmapNavUris.geoUri(destGcj, safeDestName), L10n.t("选择地图导航"))) {
        return AmapNavResult.SYSTEM_CHOOSER
    }
    return AmapNavResult.FAILED
}
