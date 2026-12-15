package app.paralino.android.interop.notification

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * 互通数据传输前台服务（合规后台保障，非保活作弊）：
 *
 * 相册/应用情况/设备状态/剪贴板/位置等非采集类共享，以及
 * 查看方接收数据，本身没有摄像头/麦克风/屏幕那类前台服务；
 * 应用切后台后进程容易被系统回收、网络被 Doze 延迟，共享
 * 在 6 分钟自动关闭前就先断了。本服务在共享进行中（且必须
 * 在应用前台时由管理器启动，见 [update]）以 dataSync 类型
 * 前台服务承接这段真实的数据传输，常驻通知明示对方正在
 * 查看什么、最近保存了什么（锁屏只露通用版，见
 * [CategoryNotifiers.buildSharingActivityNotification]）。
 * 含位置共享时同时声明 location 类型（Manifest 类型为
 * dataSync|location），后台定位仍受系统定位权限约束，
 * 本服务不授予任何权限。
 *
 * 边界（不绕系统）：
 * - 后台启动受 Android 12+ 限制：共享在后台才开始、启动被
 *   系统拒绝时 [update] 返回 false，管理器降级为普通
 *   常驻通知 + 既有「请打开应用」唤起提醒，不重试硬拉、
 *   不用悬浮窗/无障碍/双进程等保活手段。
 * - Android 15+ dataSync 前台服务有系统时长上限，到时
 *   [onTimeout] 主动停服务撤通知；会话本身不因此被冒充
 *   继续——后台满 6 分钟自动关闭口径不变，前台会话回
 *   应用仍可查看/停止。
 * - 共享全部结束管理器即 [stop]，不常驻、不自启、不在
 *   开机时拉起（START_NOT_STICKY，进程被杀不复活空服务）。
 */
class InteropSharingForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val lines = intent
            ?.getStringArrayListExtra(EXTRA_LINES)
            .orEmpty()
        if (lines.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val latestAction = intent?.getStringExtra(EXTRA_LATEST_ACTION)
        val includeLocation = intent?.getBooleanExtra(
            EXTRA_INCLUDE_LOCATION, false,
        ) ?: false
        val notification = CategoryNotifiers
            .buildSharingActivityNotification(this, lines, latestAction)
        val typeMask = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var mask = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (includeLocation) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            mask
        } else {
            0
        }
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                CategoryNotifiers.SHARING_ACTIVITY_NOTIFICATION_ID,
                notification,
                typeMask,
            )
        }.isSuccess
        if (!started) {
            // 类型/权限/后台条件不满足：停服务，不留无通知的
            // 前台服务，也不崩回管理器；管理器已按普通通知兜底。
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    /** Android 15+ dataSync 时长到限：系统要求停前台服务。 */
    override fun onTimeout(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** 同上（带类型版本，API 35+ 系统可能调用此重载）。 */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val EXTRA_LINES = "extra_sharing_lines"
        private const val EXTRA_LATEST_ACTION = "extra_latest_action"
        private const val EXTRA_INCLUDE_LOCATION = "extra_include_location"

        /**
         * 启动/更新前台服务与常驻通知。[lines] 为空等同 [stop]。
         * 返回 false 表示系统拒绝后台启动等，调用方降级普通通知。
         */
        fun update(
            context: Context,
            lines: List<String>,
            latestAction: String?,
            includeLocation: Boolean,
        ): Boolean {
            if (lines.isEmpty()) {
                stop(context)
                return true
            }
            val intent = Intent(
                context.applicationContext,
                InteropSharingForegroundService::class.java,
            ).apply {
                putStringArrayListExtra(
                    EXTRA_LINES, ArrayList(lines.take(8)),
                )
                putExtra(EXTRA_LATEST_ACTION, latestAction)
                putExtra(EXTRA_INCLUDE_LOCATION, includeLocation)
            }
            return runCatching {
                ContextCompat.startForegroundService(
                    context.applicationContext, intent,
                )
            }.isSuccess
        }

        /** 停服务并撤常驻通知（后台也可调用 stopService）。 */
        fun stop(context: Context) {
            runCatching {
                context.applicationContext.stopService(
                    Intent(
                        context.applicationContext,
                        InteropSharingForegroundService::class.java,
                    ),
                )
            }
            CategoryNotifiers.cancelSharingActivity(context)
        }
    }
}
