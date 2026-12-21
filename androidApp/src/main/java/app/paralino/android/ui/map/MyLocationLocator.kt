package app.paralino.android.ui.map

import app.paralino.android.utils.L10n

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Build
import android.os.Looper
import java.util.concurrent.Executors
import androidx.core.content.ContextCompat
import app.paralino.core.models.location.LatLng

/**
 * 一次性「我的位置」定位结果。失败一律带中文说明，调用方直接
 * 显示，不让定位状态无限挂着。
 */
sealed interface MyLocationResult {
    data class Success(
        /** WGS-84 原始坐标，渲染层负责转 GCJ-02（toMapLatLng）。 */
        val latLng: LatLng,
        val accuracyMeters: Float,
        /** 用的是旧位置时明示其年龄；新位置为 null（不弹提示）。 */
        val staleNote: String?,
        /** GPS 海拔（米），设备未提供时 null（奥维式「我在这」显示）。 */
        val altitudeMeters: Double? = null,
    ) : MyLocationResult

    data class Failure(val message: String) : MyLocationResult
}

fun hasMyLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

/**
 * 一次性本机定位（主页地图「我的位置」用，口径与 OwnMapScreen
 * 一致）：2 分钟内的最近位置够新直接返回；否则 GPS+网络谁先到
 * 用谁，15 秒超时回退旧位置并明示年龄，没有旧位置明示失败。
 * 拿到结果、超时或 [cancel] 后立即移除监听，不后台持续定位；
 * 位置只回给调用方在本机显示，本类不上传任何坐标。
 *
 * 回调在主线程触发。同一时刻只跑一次 [fetch]，进行中重复调用
 * 直接忽略（按钮定位中禁用，双保险）。
 */
class OneShotMyLocationLocator(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var listener: LocationListener? = null
    private var timeoutRunnable: Runnable? = null
    private var pendingCallback: ((MyLocationResult) -> Unit)? = null
    private var bestFix: Location? = null

    @SuppressLint("MissingPermission")
    fun fetch(
        onProgress: ((MyLocationResult.Success) -> Unit)? = null,
        onResult: (MyLocationResult) -> Unit,
    ) {
        if (pendingCallback != null) return
        if (!hasMyLocationPermission(appContext)) {
            onResult(
                MyLocationResult.Failure(
                    L10n.t("还没有定位权限，点「我的位置」允许后才能显示本机位置；") +
                        L10n.t("不允许也可以继续浏览地图。"),
                ),
            )
            return
        }
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager
        if (manager == null) {
            onResult(MyLocationResult.Failure(L10n.t("这台手机暂时取不到定位服务，地图仍可浏览。")))
            return
        }

        val lastKnown = PROVIDERS.mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }

        // 2 分钟内的最近位置够新，直接返回，不等新定位。
        if (lastKnown != null &&
            System.currentTimeMillis() - lastKnown.time <= FRESH_LOCATION_MS
        ) {
            onResult(lastKnown.toSuccess(staleNote = null))
            return
        }

        val enabledProviders = PROVIDERS.filter { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }
        if (enabledProviders.isEmpty()) {
            onResult(
                if (lastKnown != null) {
                    lastKnown.toSuccess(staleNote = staleNote(lastKnown))
                } else {
                    MyLocationResult.Failure(
                        L10n.t("手机定位开关没打开，打开后再点「我的位置」。地图仍可浏览。"),
                    )
                },
            )
            return
        }

        pendingCallback = onResult
        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                // 融合/网络先到但粗,GPS 后到但准:精度<=30m 立即收,
                // 否则留最优等窗口结束,不再首个粗定位就定案(与高德不一致主因)。
                val prev = bestFix
                if (prev == null || location.accuracy < prev.accuracy) bestFix = location
                // 首个定位立即上图居中(不等最优),后续更准的静默修正
                onProgress?.invoke(location.toSuccess(staleNote = null))
                if (location.hasAccuracy() && location.accuracy <= 50f) {
                    finish(location.toSuccess(staleNote = null))
                } else if (prev == null) {
                    // 已有粗定位:只再等3秒等更准的,不拖满超时
                    mainHandler.postDelayed({
                        bestFix?.let { finish(it.toSuccess(staleNote = null)) }
                    }, 3_000L)
                }
            }

            @Deprecated("旧系统回调，保留空实现兼容")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }

            override fun onProviderEnabled(provider: String) {
            }

            override fun onProviderDisabled(provider: String) {
                // 还有别的定位源开着就继续等它；全关了才按失败收尾，
                // 不让「定位中…」挂到超时。
                val anyEnabled = PROVIDERS.any { other ->
                    runCatching { manager.isProviderEnabled(other) }
                        .getOrDefault(false)
                }
                if (!anyEnabled) {
                    finish(
                        if (lastKnown != null) {
                            lastKnown.toSuccess(staleNote = staleNote(lastKnown))
                        } else {
                            MyLocationResult.Failure(
                                L10n.t("暂时定不到位：请确认手机定位开关已打开，到窗边再试。") +
                                    L10n.t("地图仍可浏览。"),
                            )
                        },
                    )
                }
            }
        }
        listener = locationListener

        val timeout = Runnable {
            val best = bestFix
            finish(
                if (best != null) {
                    best.toSuccess(staleNote = null)
                } else if (lastKnown != null) {
                    lastKnown.toSuccess(staleNote = staleNote(lastKnown))
                } else {
                    MyLocationResult.Failure(
                        L10n.t("定位超时：请确认手机定位开关已打开，到窗边再点") +
                            L10n.t("「我的位置」重试。地图仍可浏览。"),
                    )
                },
            )
        }
        timeoutRunnable = timeout
        mainHandler.postDelayed(timeout, LOCATE_TIMEOUT_MS)

        var started = false
        if (Build.VERSION.SDK_INT >= 30) {
            val exec = Executors.newSingleThreadExecutor()
            for (provider in enabledProviders) {
                runCatching {
                    manager.getCurrentLocation(provider, null, exec) { loc ->
                        if (loc != null) mainHandler.post {
                            locationListener.onLocationChanged(loc)
                        }
                    }
                    started = true
                }
            }
        }
        for (provider in enabledProviders) {
            runCatching {
                manager.requestLocationUpdates(provider, 0L, 0f, locationListener)
                started = true
            }
        }
        if (!started) {
            finish(MyLocationResult.Failure(L10n.t("定位启动失败，请稍后再试。地图仍可浏览。")))
        }
    }

    /** 页面离开时调用：移除监听与超时，不再回调。 */
    fun cancel() {
        pendingCallback = null
        cleanup()
    }

    private fun finish(result: MyLocationResult) {
        val callback = pendingCallback ?: return
        pendingCallback = null
        cleanup()
        callback(result)
    }

    private fun cleanup() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        val currentListener = listener
        listener = null
        if (currentListener != null) {
            val manager = appContext.getSystemService(Context.LOCATION_SERVICE)
                as? LocationManager
            runCatching { manager?.removeUpdates(currentListener) }
        }
    }

    private fun Location.toSuccess(staleNote: String?): MyLocationResult.Success =
        MyLocationResult.Success(
            latLng = LatLng(latitude, longitude),
            accuracyMeters = if (hasAccuracy()) accuracy else 0f,
            staleNote = staleNote,
            altitudeMeters = if (hasAltitude()) altitude else null,
        )

    private fun staleNote(location: Location): String {
        val ageMin = ((System.currentTimeMillis() - location.time) / 60_000)
            .coerceAtLeast(0)
        return L10n.tp(L10n.t("这是约 "), (ageMin), L10n.t(" 分钟前的位置，暂时定不到新位置；")) +
            L10n.t("到窗边或打开定位开关后再点「我的位置」刷新。")
    }

    private companion object {
        // 融合定位(FUSED,高德同类:WIFI/基站/GPS融合)优先,被动源蹭别的应用定位
        val PROVIDERS: List<String> = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        const val FRESH_LOCATION_MS = 60_000L
        const val LOCATE_TIMEOUT_MS = 10_000L
    }
}
