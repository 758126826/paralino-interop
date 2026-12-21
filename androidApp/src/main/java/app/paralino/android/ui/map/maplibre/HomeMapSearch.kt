package app.paralino.android.ui.map.maplibre

import app.paralino.android.utils.L10n

import android.content.Context
import android.location.Address
import android.location.Geocoder
import app.paralino.core.models.location.LatLng
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 主页地图搜索（任务 4）：上方搜索框两种输入——
 * 1. 经纬度：本机解析（[HomeMapCoordinateParser]），不联网；
 * 2. 地名：在线地理编码（[searchHomeMapPlace]），需要联网。
 *
 * 坐标口径（与全图一致，防二次偏移）：
 * - 用户手输的经纬度按「地图坐标」理解，即国内 GCJ-02（从高德
 *   复制的坐标、地图上看到的坐标都是这个口径）；解析结果是
 *   GCJ-02，调用方经 [fromMapLatLng] 转 WGS-84 存标记，渲染再
 *   转回 GCJ-02，标记正好落在输入的数字上；高德导航把 WGS-84
 *   转回同一 GCJ-02，终点不偏。
 * - 地名搜索结果（系统 Geocoder / Nominatim）本身是 WGS-84，
 *   直接作标记坐标，渲染层转 GCJ-02 上图。
 *
 * 隐私：地名搜索只把用户输入的地名发给地理编码服务，不发送
 * 本机位置、不带账号信息；经纬度定位本身在本机解析，粘贴
 * 坐标搜索时还会把该坐标发给地理编码服务反查地址（界面
 * 明示），不带账号信息。
 */

/** 地名搜索一条结果。[latLngWgs] 为 WGS-84 原始坐标。 */
data class HomeMapSearchResult(
    val title: String,
    val subtitle: String?,
    val latLngWgs: LatLng,
)

/** 地名搜索结果：成功带列表（可为空由调用方明示），失败带中文原因。 */
sealed interface HomeMapSearchOutcome {
    data class Results(val results: List<HomeMapSearchResult>) : HomeMapSearchOutcome
    data class Failure(val message: String) : HomeMapSearchOutcome
}

/**
 * 经纬度输入解析（纯函数，可单测）。支持：
 * - `39.9042,116.4074`（纬度,经度）、中文逗号/分号/空格分隔；
 * - `116.4074,39.9042`（经度,纬度，高德复制口径）：第一个数
 *   超出纬度范围（|值|>90）时自动按经纬顺序识别；
 * - 带标签：`纬度39.9042 经度116.4074`、`经度116.4074,纬度39.9042`、
 *   `lat 39.9042 lng 116.4074`；
 * - 半球：北纬/南纬/东经/西经前缀，或数字后 N/S/E/W 后缀；
 * - 全角数字与标点。
 *
 * 不是坐标形状（地名里带数字等）返回 null，调用方按地名搜索。
 * 返回值为地图坐标（国内 GCJ-02），见文件头口径说明。
 * 不支持度分秒（39°54'15"）写法，界面提示用小数格式。
 */
object HomeMapCoordinateParser {

    private val numberRegex = Regex("""[+-]?\d+(?:\.\d+)?""")

    // 去掉数字与标签后，坐标输入只允许剩这些字符；出现其它
    // 汉字/字母说明是地名（如「建国路88号」），不当坐标。
    private val allowedRestRegex =
        Regex("""^[\s,;:/°'′"″北东南西NSEWnsew+\-]*$""")

    fun parse(input: String): LatLng? {
        val normalized = normalize(input).trim()
        if (normalized.isEmpty()) return null

        // 标签顺序决定两个数的含义（经度标签在前 = 经度在前）。
        val latLabelIndex = labelIndex(normalized, LAT_LABELS)
        val lngLabelIndex = labelIndex(normalized, LNG_LABELS)
        val lngFirstByLabel = latLabelIndex >= 0 && lngLabelIndex >= 0 &&
            lngLabelIndex < latLabelIndex

        // 半球符号：南纬/西经为负（与数字本身的负号取或，不叠加）。
        val south = normalized.contains("南纬")
        val west = normalized.contains("西经")

        var stripped = normalized
        for (label in LAT_LABELS + LNG_LABELS + listOf("坐标")) {
            stripped = stripped.replace(label, " ", ignoreCase = true)
        }
        // 北纬/南纬/东经/西经已在上面按标签去掉纬/经部分时处理：
        // 「北纬」含「纬度」? 不含，需单独去掉方向词。
        for (word in listOf("北纬", "南纬", "东经", "西经")) {
            stripped = stripped.replace(word, " ")
        }

        val numbers = numberRegex.findAll(stripped).toList()
        if (numbers.size != 2) return null
        val rest = numberRegex.replace(stripped, " ")
        if (!allowedRestRegex.matches(rest)) return null

        val first = numbers[0].value.toDoubleOrNull() ?: return null
        val second = numbers[1].value.toDoubleOrNull() ?: return null
        // 数字后的半球字母后缀（39.9N 116.4E / 33.8S 151.2E）。
        val firstHemi = hemisphereAfter(stripped, numbers[0].range.last + 1)
        val secondHemi = hemisphereAfter(stripped, numbers[1].range.last + 1)

        var lat: Double
        var lng: Double
        when {
            lngFirstByLabel -> {
                lng = first
                lat = second
            }
            // 第一个数不可能是纬度、第二个数可以：按经度,纬度识别。
            kotlin.math.abs(first) > 90.0 && kotlin.math.abs(second) <= 90.0 -> {
                lng = first
                lat = second
            }
            else -> {
                lat = first
                lng = second
            }
        }
        // 后缀半球优先于方向词；S/W 取负，N/E 取正。
        val hemis = listOfNotNull(firstHemi, secondHemi)
        if (south || hemis.any { it == 'S' }) lat = -kotlin.math.abs(lat)
        if (west || hemis.any { it == 'W' }) lng = -kotlin.math.abs(lng)
        if (hemis.any { it == 'N' }) lat = kotlin.math.abs(lat)
        if (hemis.any { it == 'E' }) lng = kotlin.math.abs(lng)

        if (!lat.isFinite() || !lng.isFinite()) return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        if (lat == 0.0 && lng == 0.0) return null
        return LatLng(lat = lat, lng = lng)
    }

    /**
     * 复制用坐标文本：`纬度,经度` 六位小数（地图坐标 GCJ-02，
     * 与标记卡显示一致）。粘贴回搜索框可被 [parse] 原样识别，
     * 往返不偏移。
     */
    fun formatForCopy(latLngMap: LatLng): String =
        String.format(Locale.US, "%.6f,%.6f", latLngMap.lat, latLngMap.lng)

    private val LAT_LABELS = listOf("纬度", "latitude", "lat")
    private val LNG_LABELS = listOf("经度", "longitude", "lng", "lon")

    private fun labelIndex(text: String, labels: List<String>): Int =
        labels.map { text.indexOf(it, ignoreCase = true) }
            .filter { it >= 0 }
            .minOrNull() ?: -1

    private fun hemisphereAfter(text: String, fromIndex: Int): Char? {
        var i = fromIndex
        while (i < text.length && text[i] == ' ') i++
        if (i >= text.length) return null
        val c = text[i].uppercaseChar()
        return if (c in "NSEW") c else null
    }

    /** 全角数字/标点转半角，方便中文输入法下粘贴的坐标。 */
    private fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(
                when (ch) {
                    in '０'..'９' -> '0' + (ch - '０')
                    '．' -> '.'
                    '，', '、' -> ','
                    '；' -> ';'
                    '：' -> ':'
                    '－', '−' -> '-'
                    '　' -> ' '
                    else -> ch
                },
            )
        }
        return sb.toString()
    }
}

/**
 * 地名地理编码（在线）：先用系统 [Geocoder]（手机自带后端，
 * 无需 Key；国内很多机型后端缺失或返回空），无结果再用
 * OpenStreetMap Nominatim 公共服务兜底（https，无需 Key，
 * 只发地名文本）。两路都失败返回中文原因，不静默、不编造结果。
 *
 * 边界：离线/无网时地名搜索不可用（界面明示），经纬度输入
 * 不受影响；Nominatim 在国内网络可能较慢或连不上，系统
 * Geocoder 可用时优先走它。正式商用如需稳定中文地名搜索，
 * 应申请高德/百度地图 Web 服务 Key 后替换兜底源。
 */
suspend fun searchHomeMapPlace(
    context: Context,
    query: String,
): HomeMapSearchOutcome {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) {
        return HomeMapSearchOutcome.Failure(L10n.t("先输入地名，或直接输入经纬度（纬度,经度）。"))
    }
    val outcome = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
        withContext(Dispatchers.IO) {
            val fromSystem = runCatching { searchWithSystemGeocoder(context, trimmed) }
                .getOrNull()
            if (!fromSystem.isNullOrEmpty()) {
                return@withContext HomeMapSearchOutcome.Results(fromSystem)
            }
            searchWithNominatim(trimmed)
        }
    }
    return outcome ?: HomeMapSearchOutcome.Failure(
        L10n.t("地名搜索超时：网络慢或搜索服务连不上。检查网络后重试，") +
            L10n.t("或直接输入经纬度（纬度,经度）定位，经纬度不用联网。"),
    )
}

private const val SEARCH_TIMEOUT_MS = 15_000L
private const val MAX_RESULTS = 5

/**
 * 系统 Geocoder：后端不存在（[Geocoder.isPresent] 为 false）、
 * 无结果或抛错一律返回空，由调用方走兜底源。同步接口在 IO
 * 线程调用（API 33+ 的异步接口与同步接口结果一致，这里统一
 * 同步写法兼容 minSdk 29）。
 */
@Suppress("DEPRECATION")
private fun searchWithSystemGeocoder(
    context: Context,
    query: String,
): List<HomeMapSearchResult> {
    if (!Geocoder.isPresent()) return emptyList()
    val geocoder = Geocoder(context.applicationContext, Locale.CHINA)
    val addresses: List<Address>? = try {
        geocoder.getFromLocationName(query, MAX_RESULTS)
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
    return addresses.orEmpty().mapNotNull { address ->
        if (!address.hasLatitude() || !address.hasLongitude()) {
            return@mapNotNull null
        }
        val lat = address.latitude
        val lng = address.longitude
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return@mapNotNull null
        }
        val title = listOfNotNull(
            address.featureName,
            address.locality,
            address.subAdminArea,
            address.adminArea,
        ).firstOrNull { it.isNotBlank() } ?: query
        val subtitle = (0..address.maxAddressLineIndex)
            .mapNotNull { address.getAddressLine(it) }
            .firstOrNull { it.isNotBlank() && it != title }
        HomeMapSearchResult(
            title = title,
            subtitle = subtitle,
            latLngWgs = LatLng(lat = lat, lng = lng),
        )
    }
}

/**
 * Nominatim 兜底：https 公共接口，viewbox 只做中国范围排序
 * 偏好（bounded=0，不限制搜国外地名）。失败原因中文明示，
 * 与「没找到」区分开，用户能判断是网络问题还是写法问题。
 */
private fun searchWithNominatim(query: String): HomeMapSearchOutcome {
    val encoded = URLEncoder.encode(query, "UTF-8")
    val url = "https://nominatim.openstreetmap.org/search" +
        "?format=jsonv2&limit=$MAX_RESULTS&accept-language=zh-CN" +
        "&viewbox=72.0,55.8,137.8,0.8&bounded=0&q=$encoded"
    val body = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            // Nominatim 使用政策要求可识别的 User-Agent。
            connection.setRequestProperty("User-Agent", "MyLove Android")
            connection.setRequestProperty("Accept-Language", "zh-CN")
            val code = connection.responseCode
            if (code !in 200..299) {
                return HomeMapSearchOutcome.Failure(
                    L10n.tp(L10n.t("地名搜索服务返回 HTTP "), (code), L10n.t("，稍后再试；")) +
                        L10n.t("或直接输入经纬度（纬度,经度）定位。"),
                )
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        return HomeMapSearchOutcome.Failure(
            L10n.t("地名搜索失败：网络连不上搜索服务（地名搜索需要联网）。") +
                L10n.t("检查网络后重试，或直接输入经纬度（纬度,经度）定位，") +
                L10n.t("经纬度不用联网。"),
        )
    }
    val results = parseNominatimResults(body)
    return if (results.isEmpty()) {
        HomeMapSearchOutcome.Failure(
            L10n.tp(L10n.t("没找到「"), (query), L10n.t("」：换个写法试试（如带上城市名），")) +
                L10n.t("或直接输入经纬度（纬度,经度）定位。"),
        )
    } else {
        HomeMapSearchOutcome.Results(results)
    }
}

/**
 * Nominatim JSON 解析（纯函数，可单测）：lat/lon 是字符串，
 * display_name 逗号分隔，第一段作标题、其余作副标题。
 * 坐标为 WGS-84。格式不对返回空列表，不抛错。
 */
internal fun parseNominatimResults(body: String): List<HomeMapSearchResult> {
    val array = runCatching { Json.parseToJsonElement(body) as? JsonArray }
        .getOrNull() ?: return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val lat = obj["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            ?: return@mapNotNull null
        val lng = obj["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            ?: return@mapNotNull null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return@mapNotNull null
        }
        val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val parts = displayName.split(",").map { it.trim() }
            .filter { it.isNotEmpty() }
        HomeMapSearchResult(
            title = parts.firstOrNull() ?: displayName,
            subtitle = parts.drop(1).joinToString("，").takeIf { it.isNotEmpty() },
            latLngWgs = LatLng(lat = lat, lng = lng),
        )
    }
}

/**
 * 坐标反查地址（粘贴经纬度搜索时显示地址）：先系统 Geocoder
 * `getFromLocation`（WGS-84 入参），无结果再 Nominatim
 * `/reverse` 兜底。查不到/失败返回 null，调用方明示「没查到
 * 地址」，标记与坐标照常显示，不编造地址。
 *
 * 隐私：会把用户搜索的这个坐标发给地理编码服务（界面在搜索
 * 时明示），不发送本机位置、不带账号信息。
 */
suspend fun reverseHomeMapAddress(
    context: Context,
    latLngWgs: LatLng,
): String? = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
    withContext(Dispatchers.IO) {
        val fromSystem = runCatching {
            reverseWithSystemGeocoder(context, latLngWgs)
        }.getOrNull()
        fromSystem ?: reverseWithNominatim(latLngWgs)
    }
}

@Suppress("DEPRECATION")
private fun reverseWithSystemGeocoder(
    context: Context,
    latLngWgs: LatLng,
): String? {
    if (!Geocoder.isPresent()) return null
    val geocoder = Geocoder(context.applicationContext, Locale.CHINA)
    val addresses: List<Address>? = try {
        geocoder.getFromLocation(latLngWgs.lat, latLngWgs.lng, 1)
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
    val address = addresses?.firstOrNull() ?: return null
    val line = (0..address.maxAddressLineIndex)
        .mapNotNull { address.getAddressLine(it) }
        .firstOrNull { it.isNotBlank() }
    if (line != null) return line
    return listOfNotNull(
        address.adminArea,
        address.locality,
        address.subLocality,
        address.thoroughfare,
        address.featureName,
    ).filter { it.isNotBlank() }.distinct()
        .joinToString(" ").takeIf { it.isNotBlank() }
}

private fun reverseWithNominatim(latLngWgs: LatLng): String? {
    val url = "https://nominatim.openstreetmap.org/reverse" +
        "?format=jsonv2&accept-language=zh-CN" +
        "&lat=${latLngWgs.lat}&lon=${latLngWgs.lng}"
    val body = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "MyLove Android")
            connection.setRequestProperty("Accept-Language", "zh-CN")
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        return null
    }
    return parseNominatimReverse(body)
}

/**
 * Nominatim 反查 JSON 解析（纯函数，可单测）：display_name
 * 逗号分隔拼成中文顿号地址；error/坏格式返回 null。
 */
internal fun parseNominatimReverse(body: String): String? {
    val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }
        .getOrNull() ?: return null
    val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull
        ?.takeIf { it.isNotBlank() } ?: return null
    return displayName.split(",").map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("，").takeIf { it.isNotEmpty() }
}

/** POI 周边搜索分类（主页搜索展开区快捷入口）。 */
val HOME_MAP_POI_CATEGORIES: List<String> = listOf(
    L10n.t("医院"), L10n.t("药店"), L10n.t("学校"), L10n.t("超市"),
    L10n.t("加油站"), L10n.t("派出所"), L10n.t("银行"), L10n.t("厕所"),
    L10n.t("充电站"), L10n.t("停车场"),
)

/**
 * POI 周边搜索：以 [centerWgs]（我的位置）为中心约 5 公里内
 * 搜 [category]，结果按距离近到远排，副标题带距离。
 * 先系统 Geocoder 带范围框，无结果再 Nominatim viewbox 限定。
 * 只把分类词与中心点附近范围发给搜索服务（Nominatim 路径会
 * 带中心坐标，明示于界面状态行），不带账号信息。
 */
suspend fun searchNearbyPoi(
    context: Context,
    category: String,
    centerWgs: LatLng,
): HomeMapSearchOutcome {
    val outcome = withTimeoutOrNull(45_000L) {
        withContext(Dispatchers.IO) {
            val fromSystem = runCatching {
                searchPoiWithSystemGeocoder(context, category, centerWgs)
            }.getOrNull()
            if (!fromSystem.isNullOrEmpty()) {
                return@withContext HomeMapSearchOutcome.Results(
                    sortPoiByDistance(fromSystem, centerWgs),
                )
            }
            val fromOverpass = runCatching {
                searchPoiWithOverpass(category, centerWgs)
            }.getOrNull()
            if (!fromOverpass.isNullOrEmpty()) {
                return@withContext HomeMapSearchOutcome.Results(
                    sortPoiByDistance(fromOverpass, centerWgs),
                )
            }
            when (val remote = searchPoiWithNominatim(category, centerWgs)) {
                is HomeMapSearchOutcome.Results -> HomeMapSearchOutcome.Results(
                    sortPoiByDistance(remote.results, centerWgs),
                )
                is HomeMapSearchOutcome.Failure -> remote
            }
        }
    }
    return outcome ?: HomeMapSearchOutcome.Failure(
        L10n.t("周边搜索超时：网络慢或搜索服务连不上，检查网络后重试。"),
    )
}

private fun sortPoiByDistance(
    results: List<HomeMapSearchResult>,
    centerWgs: LatLng,
): List<HomeMapSearchResult> = results
    .map { result ->
        val meters = poiDistanceMeters(centerWgs, result.latLngWgs)
        result to meters
    }
    .sortedBy { it.second }
    .map { (result, meters) ->
        val distanceText = if (meters >= 1000) {
            L10n.tp(L10n.t("距我约 "), ("%.1f".format(meters / 1000)), L10n.t(" 公里"))
        } else {
            L10n.tp(L10n.t("距我约 "), (meters.toInt()), L10n.t(" 米"))
        }
        result.copy(
            subtitle = listOfNotNull(distanceText, result.subtitle)
                .joinToString(" · "),
        )
    }

private fun poiDistanceMeters(a: LatLng, b: LatLng): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = kotlin.math.sin(dLat / 2) * kotlin.math.sin(dLat / 2) +
        kotlin.math.cos(Math.toRadians(a.lat)) *
        kotlin.math.cos(Math.toRadians(b.lat)) *
        kotlin.math.sin(dLng / 2) * kotlin.math.sin(dLng / 2)
    return 6_371_000.0 * 2 * kotlin.math.atan2(
        kotlin.math.sqrt(h), kotlin.math.sqrt(1 - h),
    )
}

@Suppress("DEPRECATION")
private fun searchPoiWithSystemGeocoder(
    context: Context,
    category: String,
    centerWgs: LatLng,
): List<HomeMapSearchResult> {
    if (!Geocoder.isPresent()) return emptyList()
    val geocoder = Geocoder(context.applicationContext, Locale.CHINA)
    // 约 5 公里范围框（纬度 0.045 度，经度按纬度修正）。
    val latDelta = 0.045
    val lngDelta = 0.045 /
        kotlin.math.cos(Math.toRadians(centerWgs.lat)).coerceAtLeast(0.2)
    val addresses: List<Address>? = try {
        geocoder.getFromLocationName(
            category, 10,
            centerWgs.lat - latDelta, centerWgs.lng - lngDelta,
            centerWgs.lat + latDelta, centerWgs.lng + lngDelta,
        )
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
    return addresses.orEmpty().mapNotNull { address ->
        if (!address.hasLatitude() || !address.hasLongitude()) {
            return@mapNotNull null
        }
        val title = listOfNotNull(
            address.featureName, address.locality, address.adminArea,
        ).firstOrNull { it.isNotBlank() } ?: category
        val subtitle = (0..address.maxAddressLineIndex)
            .mapNotNull { address.getAddressLine(it) }
            .firstOrNull { it.isNotBlank() && it != title }
        HomeMapSearchResult(
            title = title, subtitle = subtitle,
            latLngWgs = LatLng(lat = address.latitude, lng = address.longitude),
        )
    }
}

private fun searchPoiWithNominatim(
    category: String,
    centerWgs: LatLng,
): HomeMapSearchOutcome {
    val latDelta = 0.045
    val lngDelta = 0.045 /
        kotlin.math.cos(Math.toRadians(centerWgs.lat)).coerceAtLeast(0.2)
    val viewbox = "${centerWgs.lng - lngDelta},${centerWgs.lat + latDelta}," +
        "${centerWgs.lng + lngDelta},${centerWgs.lat - latDelta}"
    val encoded = URLEncoder.encode(category, "UTF-8")
    val url = "https://nominatim.openstreetmap.org/search" +
        "?format=jsonv2&limit=10&accept-language=zh-CN" +
        "&viewbox=$viewbox&bounded=1&q=$encoded"
    val body = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "MyLove Android")
            connection.setRequestProperty("Accept-Language", "zh-CN")
            val code = connection.responseCode
            if (code !in 200..299) {
                return HomeMapSearchOutcome.Failure(
                    L10n.tp(L10n.t("周边搜索服务返回 HTTP "), (code), L10n.t("，稍后再试。")),
                )
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        return HomeMapSearchOutcome.Failure(
            L10n.t("周边搜索失败：网络连不上搜索服务（周边搜索需要联网），检查网络后重试。"),
        )
    }
    val results = parseNominatimResults(body)
    return if (results.isEmpty()) {
        HomeMapSearchOutcome.Failure(
            L10n.tp(L10n.t("附近 5 公里没找到「"), (category), L10n.t("」，换个分类或移动地图后再搜。")),
        )
    } else {
        HomeMapSearchOutcome.Results(results)
    }
}

/**
 * Overpass 按 OSM 分类标签查周边（不是按名字搜）:乡村 POI 在 OSM
 * 本就稀疏,学校被标得多、药店医院少,旧版只按名字搜 Nominatim
 * 必然除学校外全空。半径 5→10→20 公里逐级放大,双镜像容错。
 */
private fun searchPoiWithOverpass(
    category: String,
    centerWgs: LatLng,
): List<HomeMapSearchResult> {
    val tag = when (category) {
        L10n.t("医院") -> "\""amenity\"~\"hospital|clinic\""
        L10n.t("药店") -> "\""amenity\"=\"pharmacy\""
        L10n.t("学校") -> "\""amenity\"~\"school|college|university|kindergarten\""
        L10n.t("超市") -> "\""shop\"~\"supermarket|convenience|mall\""
        L10n.t("加油站") -> "\""amenity\"=\"fuel\""
        L10n.t("派出所") -> "\""amenity\"=\"police\""
        L10n.t("银行") -> "\""amenity\"~\"bank|atm\""
        L10n.t("厕所") -> "\""amenity\"=\"toilets\""
        L10n.t("充电站") -> "\""amenity\"=\"charging_station\""
        L10n.t("停车场") -> "\""amenity\"=\"parking\""
        else -> return emptyList()
    }
    for (radius in listOf(5_000, 10_000, 20_000)) {
        val query = "[out:json][timeout:15];" +
            "(node[$tag](around:$radius,${centerWgs.lat},${centerWgs.lng});" +
            "way[$tag](around:$radius,${centerWgs.lat},${centerWgs.lng}););" +
            "out center 30;"
        for (host in listOf(
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass-api.de/api/interpreter",
        )) {
            val body = runCatching {
                val conn = URL(host).openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 6_000
                    conn.readTimeout = 18_000
                    conn.doOutput = true
                    conn.setRequestProperty("User-Agent", "MyLove Android")
                    conn.outputStream.use {
                        it.write(("data=" + URLEncoder.encode(query, "UTF-8"))
                            .toByteArray(Charsets.UTF_8))
                    }
                    if (conn.responseCode !in 200..299) null
                    else conn.inputStream.bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                } finally { conn.disconnect() }
            }.getOrNull() ?: continue
            val results = parseOverpassResults(body, category)
            if (results.isNotEmpty()) return results
        }
    }
    return emptyList()
}

private fun parseOverpassResults(
    body: String,
    category: String,
): List<HomeMapSearchResult> {
    val root = runCatching { Json.parseToJsonElement(body).jsonObject }
        .getOrNull() ?: return emptyList()
    val elements = root["elements"]?.jsonArray ?: return emptyList()
    return elements.mapNotNull { el ->
        val obj = el.jsonObject
        val center = obj["center"]?.jsonObject
        val lat = (obj["lat"] ?: center?.get("lat"))
            ?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val lng = (obj["lon"] ?: center?.get("lon"))
            ?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val tags = obj["tags"]?.jsonObject
        val name = tags?.get("name")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: category
        HomeMapSearchResult(
            title = name, subtitle = category,
            latLngWgs = LatLng(lat = lat, lng = lng),
        )
    }.distinctBy { it.title + it.latLngWgs.lat + it.latLngWgs.lng }
}
