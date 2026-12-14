package app.paralino.android.interop.extras

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager

/**
 * 本机设备状态采集（电量/充电/网络）。只读系统公开状态，
 * 不需要额外权限（ACCESS_NETWORK_STATE 已在清单）。
 * 仅在对方同意 device.status 后由会话管理器调用，停止即停。
 */
object DeviceStatusProvider {

    fun snapshot(context: Context): DeviceStatusSnapshot {
        val batteryIntent = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )
        var percent = -1
        var charging = false
        var pluggedText = "未充电"
        var tempC: Float? = null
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
        }

        var networkText = "无网络"
        var metered = false
        var downstreamKbps = 0
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (caps != null) {
            networkText = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                else -> "其他网络"
            }
            metered = !caps.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
            )
            downstreamKbps = caps.linkDownstreamBandwidthKbps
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
        )
    }
}
