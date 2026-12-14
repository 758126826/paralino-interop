package app.paralino.android.interop.screen

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream

/**
 * 实时屏幕共享 / 单帧截屏的前台服务。
 *
 * 合规要点（全部为互通确认模式，禁止绕过）：
 * - foregroundServiceType = mediaProjection，常驻通知明示「正在共享屏幕」并带停止按钮，
 *   共享期间用户随时可见、随时可停；禁止隐藏通知、禁止静默共享。
 * - 启动必须传入系统 MediaProjection 授权结果（resultCode + data Intent），
 *   该结果只能用一次：Android 14+（targetSdk 34+）要求每次会话重新弹窗授权，
 *   且必须先启动 mediaProjection 类型前台服务、再调用 getMediaProjection()，
 *   并在 createVirtualDisplay() 前注册 MediaProjection.Callback。本类按此顺序实现。
 * - 不使用无障碍服务截屏，不缓存授权结果跨会话复用。
 * - 停止/销毁时释放 VirtualDisplay、ImageReader、MediaProjection，并回调审计。
 *
 * Manifest 声明见 INTEGRATION.md（本任务不改现有 Manifest）。
 */
class ScreenShareService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var peerDeviceId: String? = null
    private var singleShot: Boolean = false

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSharing("用户点击通知停止")
                return START_NOT_STICKY
            }
            ACTION_START, ACTION_CAPTURE_ONCE -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val data: Intent? = intent.parcelableExtraCompat(EXTRA_RESULT_DATA)
                peerDeviceId = intent.getStringExtra(EXTRA_PEER_DEVICE_ID)
                singleShot = intent.action == ACTION_CAPTURE_ONCE
                if (resultCode == Int.MIN_VALUE || data == null) {
                    // 没有系统授权结果绝不启动采集。
                    failSingleShot(IllegalStateException("缺少 MediaProjection 授权结果"))
                    stopSelf()
                    return START_NOT_STICKY
                }
                startSharing(resultCode, data)
            }
            else -> stopSelf()
        }
        // 共享被系统杀掉后不要自动恢复：恢复必须重新弹窗授权。
        return START_NOT_STICKY
    }

    private fun startSharing(resultCode: Int, data: Intent) {
        stopping = false
        createNotificationChannel()
        // 1) 先进入前台（Android 14+ 顺序要求），通知常驻且带停止 Action。
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }

        // 2) 再取 MediaProjection 并注册回调（系统收回授权时 onStop 会触发）。
        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = manager?.getMediaProjection(resultCode, data)
        if (projection == null) {
            failSingleShot(IllegalStateException("getMediaProjection 返回 null"))
            stopSharing("无法创建 MediaProjection")
            return
        }
        mediaProjection = projection
        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    // 用户在系统界面停止共享、或授权被收回时走到这里。
                    stopSharing("系统停止了屏幕共享授权")
                }
            },
            null,
        )

        // 3) 最后创建 VirtualDisplay + ImageReader 采集帧。
        val metrics = screenMetrics()
        val width = metrics.first
        val height = metrics.second
        val densityDpi = metrics.third

        captureThread = HandlerThread("interop-screen-capture").apply { start() }
        val handler = Handler(captureThread!!.looper)

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, MAX_IMAGES)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                onCapturedFrame(image)
            } finally {
                image.close()
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "interop-screen-share",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler,
        )

        if (!singleShot) {
            ScreenShareRuntime.onSharingStateChanged?.invoke(true, peerDeviceId, null)
        }
    }

    private fun onCapturedFrame(image: Image) {
        if (stopping) return
        if (singleShot) {
            // 单帧模式：转 JPEG 后立即停止 projection，不持续采集。
            val result = runCatching { imageToJpeg(image) }
            val callback = ScreenShareRuntime.singleShotCallback
            ScreenShareRuntime.singleShotCallback = null
            stopSharing("单帧截屏完成")
            callback?.invoke(result)
        } else {
            ScreenShareRuntime.frameSink?.onFrame(image, image.timestamp)
        }
    }

    private fun failSingleShot(error: Throwable) {
        if (!singleShot) return
        val callback = ScreenShareRuntime.singleShotCallback
        ScreenShareRuntime.singleShotCallback = null
        callback?.invoke(Result.failure(error))
    }

    private fun stopSharing(reason: String) {
        if (stopping) {
            stopSelf()
            return
        }
        stopping = true
        val wasSharing = mediaProjection != null && !singleShot
        releaseCapture()
        if (wasSharing) {
            ScreenShareRuntime.frameSink?.onStopped(reason)
            ScreenShareRuntime.onSharingStateChanged?.invoke(false, peerDeviceId, reason)
        }
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    private fun releaseCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        // stop() 会触发 Callback.onStop；stopping 标记保证不递归。
        mediaProjection?.stop()
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
    }

    override fun onDestroy() {
        releaseCapture()
        super.onDestroy()
    }

    private fun screenMetrics(): Triple<Int, Int, Int> {
        val windowManager = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Triple(
                bounds.width().coerceAtLeast(1),
                bounds.height().coerceAtLeast(1),
                resources.configuration.densityDpi,
            )
        } else {
            @Suppress("DEPRECATION")
            val metrics = DisplayMetrics().also {
                windowManager?.defaultDisplay?.getRealMetrics(it)
            }
            Triple(
                metrics.widthPixels.coerceAtLeast(1),
                metrics.heightPixels.coerceAtLeast(1),
                metrics.densityDpi,
            )
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val peerText = peerDeviceId?.let { "正在与 $it 共享屏幕" } ?: "正在共享屏幕"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle(if (singleShot) "正在截取一帧屏幕" else "正在共享屏幕")
            .setContentText("$peerText，点「停止」可随时结束")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "屏幕共享",
            // 常驻提示必须可见，不使用 IMPORTANCE_MIN/LOW 把提示藏起来。
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "互通屏幕共享进行中时显示，可随时停止"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "app.paralino.android.interop.screen.START"
        const val ACTION_CAPTURE_ONCE = "app.paralino.android.interop.screen.CAPTURE_ONCE"
        const val ACTION_STOP = "app.paralino.android.interop.screen.STOP"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val EXTRA_PEER_DEVICE_ID = "extra_peer_device_id"
        private const val CHANNEL_ID = "interop_screen_share"
        private const val NOTIFICATION_ID = 0x1A7E
        private const val REQUEST_STOP = 1
        private const val MAX_IMAGES = 2

        /**
         * 启动实时共享。[resultCode]/[data] 必须来自本次
         * createScreenCaptureIntent() 的 ActivityResult，不得复用旧授权。
         */
        fun start(context: Context, resultCode: Int, data: Intent, peerDeviceId: String) {
            val intent = Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
            ContextCompat.startForegroundService(context, intent)
        }

        /** 启动单帧截屏（同样需要本次系统授权结果）。 */
        fun captureOnce(context: Context, resultCode: Int, data: Intent, peerDeviceId: String) {
            val intent = Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_CAPTURE_ONCE)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}

/** Image（RGBA_8888）转 JPEG 字节，处理 rowStride 填充。 */
internal fun imageToJpeg(image: Image, quality: Int = 80): ByteArray {
    val plane = image.planes.first()
    val buffer = plane.buffer
    val pixelStride = plane.pixelStride
    val rowStride = plane.rowStride
    val rowPadding = rowStride - pixelStride * image.width
    val paddedWidth = image.width + rowPadding / pixelStride
    val paddedBitmap = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
    paddedBitmap.copyPixelsFromBuffer(buffer)
    val bitmap = if (paddedWidth == image.width) {
        paddedBitmap
    } else {
        Bitmap.createBitmap(paddedBitmap, 0, 0, image.width, image.height)
            .also { paddedBitmap.recycle() }
    }
    return ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        out.toByteArray()
    }
}

private inline fun <reified T : android.os.Parcelable> Intent.parcelableExtraCompat(
    name: String,
): T? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getParcelableExtra(name, T::class.java)
} else {
    @Suppress("DEPRECATION")
    getParcelableExtra(name) as? T
}
