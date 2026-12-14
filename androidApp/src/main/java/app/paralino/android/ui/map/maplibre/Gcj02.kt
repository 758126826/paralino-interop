package app.paralino.android.ui.map.maplibre

import app.paralino.core.models.location.LatLng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * WGS-84（GPS 原始坐标，存储/传输口径）与 GCJ-02（高德/国内地图展示坐标）互转。
 *
 * 铁律：只在地图展示层转换。数据库、服务器、端到端加密载荷里永远存 WGS-84，
 * 标记/相机/轨迹上图前转 GCJ-02，用户点地图选点后转回 WGS-84 再保存。
 * 中国境外坐标原样返回（高德境外瓦片本身即 WGS-84 口径）。
 */
object Gcj02 {
    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323

    /** 默认视角：中国全境中心。 */
    val CHINA_CENTER = LatLng(lat = 35.0, lng = 104.0)
    const val CHINA_ZOOM = 3.8

    fun outOfChina(lat: Double, lng: Double): Boolean =
        lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271

    fun wgs84ToGcj02(lat: Double, lng: Double): LatLng {
        if (outOfChina(lat, lng)) return LatLng(lat, lng)
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = dLat * 180.0 / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = dLng * 180.0 / (A / sqrtMagic * cos(radLat) * PI)
        return LatLng(lat = lat + dLat, lng = lng + dLng)
    }

    /** GCJ-02 → WGS-84：迭代反解，精度优于 1e-7 度。 */
    fun gcj02ToWgs84(lat: Double, lng: Double): LatLng {
        if (outOfChina(lat, lng)) return LatLng(lat, lng)
        var guess = LatLng(lat, lng)
        repeat(5) {
            val converted = wgs84ToGcj02(guess.lat, guess.lng)
            val dLat = lat - converted.lat
            val dLng = lng - converted.lng
            if (abs(dLat) < 1e-9 && abs(dLng) < 1e-9) return guess
            guess = LatLng(guess.lat + dLat, guess.lng + dLng)
        }
        return guess
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}

/** WGS-84 存储坐标 → 高德地图展示坐标。 */
fun LatLng.toMapLatLng(): LatLng = Gcj02.wgs84ToGcj02(lat, lng)

/** 高德地图点选坐标 → WGS-84 存储坐标。 */
fun LatLng.fromMapLatLng(): LatLng = Gcj02.gcj02ToWgs84(lat, lng)
