package app.paralino.android.utils.extensions

import app.paralino.android.utils.L10n

import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Context.BATTERY_SERVICE
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import app.paralino.core.resources.moko.*
import app.paralino.core.models.base.BackendResourceIDs
import app.paralino.core.utils.myLoveShareText


val Context.batterLevel: Int
    get() {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }

val Context.isBatteryCharging: Boolean
    get() {
        val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { ifilter ->
            this.registerReceiver(null, ifilter)
        }
        val status: Int = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }

val Context.isLowPowerMode: Boolean
    get() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isPowerSaveMode
    }

fun Context.isDarkThemeOn(): Boolean {
    return resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == UI_MODE_NIGHT_YES
}

fun Context.shareAndCopy(data: String, copyKey: String = app.paralino.android.BuildConfig.APPLICATION_ID) {
    val text = myLoveShareText(data)
    copy(text, copyKey)
    share(text)
}

// 安卓端系统分享统一出口：设置分享应用、个人码分享、引导页与
// 地图主页的个人码分享都走这里，文案统一补下载链接（已含不重复）。
// 保险库导出等文件分享不走这里，不受影响。
fun Context.share(data: String) {
    val intent = Intent(Intent.ACTION_SEND)
    intent.type = "text/plain"
    intent.putExtra(Intent.EXTRA_TEXT, myLoveShareText(data));
    startActivity(Intent.createChooser(intent, L10n.t("分享 My Love")))
}

fun Context.copy(data: String, copyKey: String = app.paralino.android.BuildConfig.APPLICATION_ID + "_copyKey") {
    ContextCompat.getSystemService(this, ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText(copyKey, data))
}

fun Context.contactSupport() {
    // 原作者邮箱已清除：复制作者本人微信号并提示。
    copy(BackendResourceIDs.supportContact)
    android.widget.Toast.makeText(
        this,
        L10n.t("作者微信已复制：JL39023"),
        android.widget.Toast.LENGTH_SHORT
    ).show()
}

fun Context.openNotificationChannelSettings(channel: String) {
    try {
        val notificationManager = this.getSystemService(Service.NOTIFICATION_SERVICE) as? NotificationManager

        if (notificationManager?.getNotificationChannel(channel) == null) {
            val intent = Intent().apply {
                action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
                putExtra(Settings.EXTRA_APP_PACKAGE, this@openNotificationChannelSettings.packageName)
            }
            this@openNotificationChannelSettings.startActivity(intent)
            return
        }

        val intent = Intent().apply {
            action = Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
            putExtra(Settings.EXTRA_APP_PACKAGE, this@openNotificationChannelSettings.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, channel)
        }
        this@openNotificationChannelSettings.startActivity(intent)
    } catch (e: Exception) {
        val intent = Intent().apply {
            action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            data = Uri.fromParts("package", this@openNotificationChannelSettings.packageName, null)
        }
        this@openNotificationChannelSettings.startActivity(intent)
    }
}