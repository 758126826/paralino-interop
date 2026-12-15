package app.paralino.android.interop.extras

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.view.WindowManager
import java.net.Inet4Address
import java.util.Locale
import java.util.TimeZone

/**
 * 本机手机详细信息采集（任务4：型号/系统/电量/Wi-Fi/网络/存储/
 * 内存/屏幕等）。只读系统公开状态，不需要额外权限
 * （ACCESS_NETWORK_STATE / ACCESS_WIFI_STATE 已在清单；
 * Wi-Fi 名称无定位权限时系统不给，如实回空由查看页明示，
 * 不为此新申请权限）。不采集 IMEI/序列号/MAC/BSSID。
 *
 * 仅在对方同意 device.status（弹窗同意或常设授权命中）后由
 * 会话管理器调用，每 15 秒一帧，停止/过期/逐项关闭即停。
 * 每组采集独立 runCatching：一组失败只缺该组，不拖垮整帧。
 */
object DeviceStatusProvider {

    fun snapshot(context: Context): DeviceStatusSnapshot {
        // ---- 电量 ----
        var percent = -1
        var charging = false
        var pluggedText = "未充电"
        var tempC: Float? = null
        var healthText = ""
        var voltageMv = 0
        var technology = ""
        runCatching {
            val batteryIntent = context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            )
            if (batteryIntent != null) {
                val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) percent = level * 100 / scale
                val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                pluggedText = when (
                    batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                ) {
                    BatteryManager.BATTERY_PLUGGED_AC -> "交流充电"
                    BatteryManager.BATTERY_PLUGGED_USB -> "USB 充电"
                    BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线充电"
                    else -> if (charging) "充电中" else "未充电"
                }
                val tempTenths = batteryIntent.getIntExtra(
                    BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE,
                )
                if (tempTenths != Int.MIN_VALUE) tempC = tempTenths / 10f
                healthText = when (
                    batteryIntent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
                ) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
                    BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
                    BatteryManager.BATTERY_HEALTH_DEAD -> "已损坏"
                    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "电压过高"
                    BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
                    BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "异常"
                    else -> ""
                }
                voltageMv = batteryIntent.getIntExtra(
                    BatteryManager.EXTRA_VOLTAGE, 0,
                ).coerceAtLeast(0)
                technology = batteryIntent
                    .getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
                    .orEmpty()
            }
        }
        var chargeCounterMah = -1
        var currentMa: Int? = null
        runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE)
                as? BatteryManager
            if (bm != null) {
                val chargeUah = bm.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER,
                )
                if (chargeUah != Int.MIN_VALUE && chargeUah >= 0) {
                    chargeCounterMah = chargeUah / 1000
                }
                val currentUa = bm.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CURRENT_NOW,
                )
                if (currentUa != Int.MIN_VALUE && currentUa != 0) {
                    currentMa = currentUa / 1000
                }
            }
        }

        // ---- 网络 / Wi-Fi ----
        var networkText = "无网络"
        var metered = false
        var downstreamKbps = 0
        var upstreamKbps = 0
        var networkValidated = false
        var vpnActive = false
        var localIpText = ""
        var wifiSsid = ""
        var wifiSignalDbm = 0
        var wifiLinkSpeedMbps = 0
        var wifiFrequencyMhz = 0
        var wifiStandardText = ""
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = network?.let { cm.getNetworkCapabilities(it) }
            if (cm != null && network != null && caps != null) {
                val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                networkText = when {
                    isWifi -> "Wi-Fi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                        "移动数据"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                        "有线网络"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                    else -> "其他网络"
                }
                vpnActive = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                metered = !caps.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
                )
                networkValidated = caps.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_VALIDATED,
                )
                downstreamKbps = caps.linkDownstreamBandwidthKbps
                upstreamKbps = caps.linkUpstreamBandwidthKbps
                localIpText = cm.getLinkProperties(network)
                    ?.linkAddresses
                    ?.firstOrNull { it.address is Inet4Address }
                    ?.address?.hostAddress.orEmpty()
                if (isWifi) {
                    // API 31+ 优先 transportInfo（新口径），旧系统回退
                    // WifiManager.connectionInfo。SSID 无定位权限时
                    // 系统给 "<unknown ssid>"，归一为空如实明示。
                    val wifiInfo: WifiInfo? = if (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ) {
                        caps.transportInfo as? WifiInfo
                    } else {
                        @Suppress("DEPRECATION")
                        (context.applicationContext
                            .getSystemService(Context.WIFI_SERVICE)
                            as? WifiManager)?.connectionInfo
                    }
                    if (wifiInfo != null) {
                        wifiSsid = wifiInfo.ssid
                            ?.trim()
                            ?.removeSurrounding("\"")
                            ?.takeIf {
                                it.isNotBlank() && it != "<unknown ssid>"
                            }.orEmpty()
                        wifiSignalDbm = wifiInfo.rssi
                            .takeIf { it < 0 && it > -127 } ?: 0
                        wifiLinkSpeedMbps = wifiInfo.linkSpeed
                            .coerceAtLeast(0)
                        wifiFrequencyMhz = wifiInfo.frequency
                            .coerceAtLeast(0)
                        wifiStandardText = wifiStandardText(wifiInfo)
                    }
                }
            }
        }

        // ---- 存储 / 内存 ----
        var storageTotal = 0L
        var storageAvailable = 0L
        runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            storageTotal = stat.totalBytes
            storageAvailable = stat.availableBytes
        }
        var ramTotal = 0L
        var ramAvailable = 0L
        var lowMemory = false
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE)
                as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                ramTotal = info.totalMem
                ramAvailable = info.availMem
                lowMemory = info.lowMemory
            }
        }

        // ---- 屏幕 / 锁屏 / 省电 / 发热 ----
        var screenWidth = 0
        var screenHeight = 0
        var densityDpi = 0
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = context.getSystemService(Context.WINDOW_SERVICE)
                    as? WindowManager
                val bounds = wm?.currentWindowMetrics?.bounds
                if (bounds != null) {
                    screenWidth = bounds.width()
                    screenHeight = bounds.height()
                }
            }
            val metrics = context.resources.displayMetrics
            if (screenWidth <= 0 || screenHeight <= 0) {
                screenWidth = metrics.widthPixels
                screenHeight = metrics.heightPixels
            }
            densityDpi = metrics.densityDpi
        }
        var screenOn = false
        var powerSaveMode = false
        var thermalText = ""
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE)
                as? PowerManager
            if (pm != null) {
                screenOn = pm.isInteractive
                powerSaveMode = pm.isPowerSaveMode
                thermalText = when (pm.currentThermalStatus) {
                    PowerManager.THERMAL_STATUS_NONE -> "正常"
                    PowerManager.THERMAL_STATUS_LIGHT -> "轻微发热"
                    PowerManager.THERMAL_STATUS_MODERATE -> "发热"
                    PowerManager.THERMAL_STATUS_SEVERE -> "严重发热"
                    PowerManager.THERMAL_STATUS_CRITICAL,
                    PowerManager.THERMAL_STATUS_EMERGENCY,
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> "过热"
                    else -> ""
                }
            }
        }
        var keyguardLocked = false
        runCatching {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE)
                as? KeyguardManager
            keyguardLocked = km?.isKeyguardLocked == true
        }

        // ---- 应用版本 ----
        var appVersionName = ""
        var appVersionCode = 0L
        runCatching {
            val info = context.packageManager
                .getPackageInfo(context.packageName, 0)
            appVersionName = info.versionName.orEmpty()
            appVersionCode = info.longVersionCode
        }

        return DeviceStatusSnapshot(
            batteryPercent = percent,
            charging = charging,
            pluggedText = pluggedText,
            batteryTempC = tempC,
            networkText = networkText,
            metered = metered,
            downstreamKbps = downstreamKbps,
            capturedAtMs = System.currentTimeMillis(),
            detailVersion = 1,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            model = Build.MODEL.orEmpty(),
            deviceCodename = Build.DEVICE.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            securityPatch = Build.VERSION.SECURITY_PATCH.orEmpty(),
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            storageTotalBytes = storageTotal,
            storageAvailableBytes = storageAvailable,
            ramTotalBytes = ramTotal,
            ramAvailableBytes = ramAvailable,
            lowMemory = lowMemory,
            batteryHealthText = healthText,
            batteryVoltageMv = voltageMv,
            batteryChargeCounterMah = chargeCounterMah,
            batteryCurrentMa = currentMa,
            batteryTechnology = technology,
            powerSaveMode = powerSaveMode,
            thermalText = thermalText,
            screenWidthPx = screenWidth,
            screenHeightPx = screenHeight,
            densityDpi = densityDpi,
            screenOn = screenOn,
            keyguardLocked = keyguardLocked,
            wifiSsid = wifiSsid,
            wifiSignalDbm = wifiSignalDbm,
            wifiLinkSpeedMbps = wifiLinkSpeedMbps,
            wifiFrequencyMhz = wifiFrequencyMhz,
            wifiStandardText = wifiStandardText,
            upstreamKbps = upstreamKbps,
            networkValidated = networkValidated,
            vpnActive = vpnActive,
            localIpText = localIpText,
            uptimeMs = SystemClock.elapsedRealtime(),
            cpuAbi = Build.SUPPORTED_ABIS?.firstOrNull().orEmpty(),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            localeText = Locale.getDefault().toLanguageTag(),
            timeZoneId = TimeZone.getDefault().id.orEmpty(),
        )
    }

    /** Wi-Fi 标准人话（API 30+，旧系统/未知回空不显示该行）。 */
    private fun wifiStandardText(info: WifiInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        return when (info.wifiStandard) {
            WifiInfo.WIFI_STANDARD_LEGACY -> "802.11 a/b/g"
            WifiInfo.WIFI_STANDARD_11N -> "Wi-Fi 4（802.11n）"
            WifiInfo.WIFI_STANDARD_11AC -> "Wi-Fi 5（802.11ac）"
            WifiInfo.WIFI_STANDARD_11AX -> "Wi-Fi 6（802.11ax）"
            WifiInfo.WIFI_STANDARD_11AD -> "802.11ad"
            WifiInfo.WIFI_STANDARD_11BE -> "Wi-Fi 7（802.11be）"
            else -> ""
        }
    }
}
