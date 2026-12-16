package app.paralino.android.interop.extras

import app.paralino.android.utils.L10n

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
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
 *
 * 对方状态信号（detailVersion=2）门禁分开，不互相推导：
 * - [motionSignal] 只能由调用方在定位同意有效时传入
 *   （海拔/速度/活动），不传即明示未提供；本类不自行
 *   读取定位、不申请定位权限。
 * - [foregroundCategoryConsentGranted] 为 true（APPS_USAGE
 *   同意有效）且系统「使用情况访问」已授权时才用
 *   UsageStats 推断前台应用类别；任一不满足明示未提供
 *   且不做任何 UsageStats 查询。只回类别，不回包名/应用名。
 * - 屏幕方向/媒体声音/品牌映射属 device.status 本身。
 */
object DeviceStatusProvider {

    fun snapshot(
        context: Context,
        motionSignal: PeerMotionSignalInput? = null,
        foregroundCategoryConsentGranted: Boolean = false,
    ): DeviceStatusSnapshot {
        val capturedAtMs = System.currentTimeMillis()
        // ---- 电量 ----
        var percent = -1
        var charging = false
        var pluggedText = L10n.t("未充电")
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
                    BatteryManager.BATTERY_PLUGGED_AC -> L10n.t("交流充电")
                    BatteryManager.BATTERY_PLUGGED_USB -> L10n.t("USB 充电")
                    BatteryManager.BATTERY_PLUGGED_WIRELESS -> L10n.t("无线充电")
                    else -> if (charging) L10n.t("充电中") else L10n.t("未充电")
                }
                val tempTenths = batteryIntent.getIntExtra(
                    BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE,
                )
                if (tempTenths != Int.MIN_VALUE) tempC = tempTenths / 10f
                healthText = when (
                    batteryIntent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
                ) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> L10n.t("良好")
                    BatteryManager.BATTERY_HEALTH_OVERHEAT -> L10n.t("过热")
                    BatteryManager.BATTERY_HEALTH_DEAD -> L10n.t("已损坏")
                    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> L10n.t("电压过高")
                    BatteryManager.BATTERY_HEALTH_COLD -> L10n.t("过冷")
                    BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> L10n.t("异常")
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
        var networkText = L10n.t("无网络")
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
                        L10n.t("移动数据")
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                        L10n.t("有线网络")
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                    else -> L10n.t("其他网络")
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
                    PowerManager.THERMAL_STATUS_NONE -> L10n.t("正常")
                    PowerManager.THERMAL_STATUS_LIGHT -> L10n.t("轻微发热")
                    PowerManager.THERMAL_STATUS_MODERATE -> L10n.t("发热")
                    PowerManager.THERMAL_STATUS_SEVERE -> L10n.t("严重发热")
                    PowerManager.THERMAL_STATUS_CRITICAL,
                    PowerManager.THERMAL_STATUS_EMERGENCY,
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> L10n.t("过热")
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

        // ---- 对方状态信号：方向 / 媒体声音 / 响铃 ----
        var screenOrientation = PeerStatusWire.ORIENTATION_UNKNOWN
        runCatching {
            screenOrientation = PeerStatusWire.orientationOf(
                context.resources.configuration.orientation,
                screenWidth,
                screenHeight,
            )
        }
        var mediaAudioActive: Boolean? = null
        var audioOutputText = ""
        var ringerModeText = ""
        runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE)
                as? AudioManager
            if (audio != null) {
                @Suppress("DEPRECATION")
                mediaAudioActive = audio.isMusicActive
                ringerModeText = when (audio.ringerMode) {
                    AudioManager.RINGER_MODE_NORMAL -> L10n.t("响铃")
                    AudioManager.RINGER_MODE_VIBRATE -> L10n.t("振动")
                    AudioManager.RINGER_MODE_SILENT -> L10n.t("静音")
                    else -> ""
                }
                val outputs = audio.getDevices(
                    AudioManager.GET_DEVICES_OUTPUTS,
                ).map { it.type }
                audioOutputText = when {
                    outputs.any {
                        it == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            it == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    } || (
                        Build.VERSION.SDK_INT >=
                            Build.VERSION_CODES.S &&
                            outputs.any {
                                it == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                                    it == AudioDeviceInfo.TYPE_BLE_SPEAKER
                            }
                        ) -> L10n.t("蓝牙耳机/音箱")
                    outputs.any {
                        it == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it == AudioDeviceInfo.TYPE_USB_HEADSET
                    } -> L10n.t("有线耳机")
                    outputs.contains(
                        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                    ) -> L10n.t("扬声器")
                    else -> ""
                }
            }
        }

        // ---- 对方状态信号：移动/海拔（定位同意内传入） ----
        val motion = PeerMotionSignals.normalize(motionSignal, capturedAtMs)

        // ---- 对方状态信号：前台应用类别（双门禁） ----
        val foreground = collectForegroundCategory(
            context,
            foregroundCategoryConsentGranted,
        )
        val videoBrowsingHint: Boolean? = when {
            foreground.state != PeerStatusWire.FOREGROUND_PROVIDED -> null
            foreground.category == PeerStatusWire.CATEGORY_VIDEO -> true
            foreground.category == PeerStatusWire.CATEGORY_UNKNOWN -> null
            else -> false
        }

        // ---- 品牌 logo 映射 ----
        val brandMapping = BrandLogoMapping.resolve(
            Build.BRAND.orEmpty(),
            Build.MANUFACTURER.orEmpty(),
        )

        return DeviceStatusSnapshot(
            batteryPercent = percent,
            charging = charging,
            pluggedText = pluggedText,
            batteryTempC = tempC,
            networkText = networkText,
            metered = metered,
            downstreamKbps = downstreamKbps,
            capturedAtMs = capturedAtMs,
            detailVersion = 2,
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
            brandLogoKey = brandMapping.logoKey,
            brandDisplayName = brandMapping.displayName,
            motionState = motion.motionState,
            speedMps = motion.speedMps,
            altitudeMeters = motion.altitudeMeters,
            activityText = motion.activityText,
            motionCapturedAtMs = motion.capturedAtMs,
            foregroundState = foreground.state,
            foregroundAppCategory = foreground.category,
            foregroundSinceMs = foreground.sinceMs,
            videoBrowsingHint = videoBrowsingHint,
            screenOrientation = screenOrientation,
            mediaAudioActive = mediaAudioActive,
            audioOutputText = audioOutputText,
            ringerModeText = ringerModeText,
        )
    }

    private data class ForegroundCategory(
        val state: String,
        val category: String,
        val sinceMs: Long,
    )

    /**
     * 前台应用类别采集（双门禁，缺一不查）：
     * 1. [consentGranted]=false（无 APPS_USAGE 同意）→
     *    明示未提供，零 UsageStats 查询；
     * 2. 系统「使用情况访问」未授权 → 明示未提供；
     * 3. 双满足才 queryEvents 推断真前台包（口径与
     *    apps/AppUsageProvider、screen/ScreenMasking 一致：
     *    最近 RESUMED 且其后未 PAUSED，回看 24 小时），
     *    包名只在本机映射成类别，绝不进快照/日志。
     * 推断不出（锁屏/桌面/事件缺失）回未知，不拿最近
     * 使用的应用冒充当前前台。
     */
    private fun collectForegroundCategory(
        context: Context,
        consentGranted: Boolean,
    ): ForegroundCategory {
        if (!consentGranted) {
            return ForegroundCategory(
                PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_CONSENT,
                PeerStatusWire.CATEGORY_NOT_PROVIDED,
                0L,
            )
        }
        if (!hasUsageAccessPermission(context)) {
            return ForegroundCategory(
                PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_USAGE_ACCESS,
                PeerStatusWire.CATEGORY_NOT_PROVIDED,
                0L,
            )
        }
        val inferred = runCatching {
            val manager = context.getSystemService(
                UsageStatsManager::class.java,
            ) ?: return@runCatching null
            val now = System.currentTimeMillis()
            val events = manager.queryEvents(
                now - FOREGROUND_LOOKBACK_MS,
                now,
            ) ?: return@runCatching null
            val event = UsageEvents.Event()
            var foregroundPackage: String? = null
            var foregroundSinceMs = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName ?: continue
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    UsageEvents.Event.MOVE_TO_FOREGROUND,
                    -> {
                        foregroundPackage = pkg
                        foregroundSinceMs = event.timeStamp
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.MOVE_TO_BACKGROUND,
                    -> {
                        if (pkg == foregroundPackage) {
                            foregroundPackage = null
                            foregroundSinceMs = 0L
                        }
                    }
                }
            }
            foregroundPackage?.let { it to foregroundSinceMs }
        }.getOrNull()
        if (inferred == null) {
            return ForegroundCategory(
                PeerStatusWire.FOREGROUND_UNKNOWN,
                PeerStatusWire.CATEGORY_UNKNOWN,
                0L,
            )
        }
        val (packageName, sinceMs) = inferred
        val category = when {
            packageName == context.packageName ->
                PeerStatusWire.CATEGORY_SELF_APP
            else -> ForegroundAppCategories
                .categoryOfPackage(packageName)
                ?: systemCategoryOf(context, packageName)
        }
        return ForegroundCategory(
            PeerStatusWire.FOREGROUND_PROVIDED,
            category,
            sinceMs,
        )
    }

    /**
     * 系统声明类别兜底（ApplicationInfo.category，API 26+，
     * minSdk 29 无需守卫）。包不可见（包可见性过滤）或
     * 未声明类别回未知，不猜。
     */
    private fun systemCategoryOf(
        context: Context,
        packageName: String,
    ): String {
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getApplicationInfo(packageName, 0)
            }
        }.getOrNull() ?: return PeerStatusWire.CATEGORY_UNKNOWN
        return when (appInfo.category) {
            ApplicationInfo.CATEGORY_GAME -> PeerStatusWire.CATEGORY_GAME
            ApplicationInfo.CATEGORY_VIDEO -> PeerStatusWire.CATEGORY_VIDEO
            ApplicationInfo.CATEGORY_AUDIO -> PeerStatusWire.CATEGORY_MUSIC
            ApplicationInfo.CATEGORY_SOCIAL -> PeerStatusWire.CATEGORY_SOCIAL
            ApplicationInfo.CATEGORY_NEWS -> PeerStatusWire.CATEGORY_NEWS
            ApplicationInfo.CATEGORY_MAPS -> PeerStatusWire.CATEGORY_MAPS
            ApplicationInfo.CATEGORY_PRODUCTIVITY ->
                PeerStatusWire.CATEGORY_PRODUCTIVITY
            ApplicationInfo.CATEGORY_IMAGE -> PeerStatusWire.CATEGORY_IMAGE
            ApplicationInfo.CATEGORY_ACCESSIBILITY ->
                PeerStatusWire.CATEGORY_OTHER
            else -> PeerStatusWire.CATEGORY_UNKNOWN
        }
    }

    /** 系统「使用情况访问」是否已由用户在系统设置手动授予。 */
    private fun hasUsageAccessPermission(context: Context): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
            ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** 前台推断回看窗口：与 AppUsageProvider 一致取 24 小时。 */
    private const val FOREGROUND_LOOKBACK_MS: Long =
        24L * 60 * 60 * 1000

    /** Wi-Fi 标准人话（API 30+，旧系统/未知回空不显示该行）。 */
    private fun wifiStandardText(info: WifiInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        // WIFI_STANDARD_* 常量在 ScanResult 上不在 WifiInfo 上，
        // 这里直接用其数值（LEGACY=1、11N=4、11AC=5、11AX=6、
        // 11AD=7、11BE=8），不依赖常量所在类。
        return when (info.wifiStandard) {
            1 -> "802.11 a/b/g"
            4 -> "Wi-Fi 4（802.11n）"
            5 -> "Wi-Fi 5（802.11ac）"
            6 -> "Wi-Fi 6（802.11ax）"
            7 -> "802.11ad"
            8 -> "Wi-Fi 7（802.11be）"
            else -> ""
        }
    }
}
