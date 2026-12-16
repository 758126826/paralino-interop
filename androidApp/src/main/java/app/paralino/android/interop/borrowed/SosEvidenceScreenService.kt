package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.content.ContextCompat
import app.paralino.android.interop.masking.DefaultMaskingGate
import app.paralino.android.interop.masking.MlKitOcrEngine
import app.paralino.android.interop.masking.SharedPreferencesMaskingSettingsStore
import app.paralino.android.interop.notification.CompactShareNotification
import app.paralino.android.interop.screen.UsageStatsForegroundPackageProvider
import app.paralino.android.interop.screen.bitmapToJpeg
import app.paralino.android.interop.screen.imageToBitmap
import app.paralino.android.interop.screen.prepareScreenshotBitmaps
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * SOS 警方信息包截屏前台服务（第六十五阶段）。
 *
 * 合规口径（与既有屏幕共享同一标准，绝不绕过）：
 * - 只能由用户在系统 MediaProjection 弹窗点同意后的授权结果
 *   启动（resultCode + data 一次性使用，不缓存复用）；拒绝就
 *   不启动，SOS 与拍照照常。
 * - foregroundServiceType = mediaProjection，常驻通知明示
 *   「SOS 截图中 · 每 5 分钟截一张」并带停止按钮，用户随时
 *   可停；系统截屏指示不隐藏。先 startForeground 再
 *   getMediaProjection、createVirtualDisplay 前注册回调
 *   （Android 14+ 顺序要求，与 ScreenShareService 一致）。
 * - projection 在 SOS 期间保持（Android 14+ 一份授权只能建
 *   一个 VirtualDisplay，逐轮重建会被系统拒绝）；平时帧直接
 *   丢弃，只有 [captureJpeg] 请求时才取一帧。
 * - 取到的帧先经本机敏感屏蔽门打码（prepareScreenshotBitmaps，
 *   与单帧截屏同一 fail-closed 口径：屏蔽启用而打码失败就
 *   不产出任何字节），再编码 JPEG 交回采集器上传；原文只在
 *   内存短暂存在，不落盘、不进日志。用户自己关了屏蔽则按
 *   其设置发送原图（说明文案已明示）。
 * - 结束 SOS / 用户点通知停止 / 系统回收授权都立即释放
 *   VirtualDisplay、ImageReader 与 projection，并回调采集器
 *   在 status 明示截图已停止。
 */
class SosEvidenceScreenService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null

    @Volatile
    private var stopping = false

    /** 采集串行锁：帧回调与释放必须串行（同 ScreenShareService 口径）。 */
    private val captureLock = Any()

    @Volatile
    private var pendingCapture: CompletableDeferred<ByteArray?>? = null

    private val maskingScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val maskingGate by lazy {
        DefaultMaskingGate(
            settingsStore = SharedPreferencesMaskingSettingsStore(this),
            ocrEngine = MlKitOcrEngine(),
            ownPackageName = packageName,
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            return handleStartCommand(intent)
        } catch (error: Throwable) {
            runCatching {
                SosEvidenceRecorder.onScreenshotProjectionStopped(
                    L10n.tp(L10n.t("截图服务启动失败："), (error.message ?: L10n.t("系统拒绝启动"))),
                )
            }
            runCatching { releaseCapture() }
            runCatching { stopSelf() }
            return START_NOT_STICKY
        }
    }

    private fun handleStartCommand(intent: Intent?): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture(L10n.t("你在通知栏点了停止截图"))
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode =
                    intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val data: Intent? = intent.parcelableExtraCompat(EXTRA_RESULT_DATA)
                if (resultCode == Int.MIN_VALUE || data == null) {
                    // 没有系统授权结果绝不启动采集。
                    SosEvidenceRecorder.onScreenshotProjectionStopped(
                        L10n.t("缺少系统截屏授权"),
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                startCapture(resultCode, data)
            }
            else -> stopSelf()
        }
        // 被系统杀掉后不自动恢复：恢复必须重新弹窗授权。
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        if (mediaProjection != null || virtualDisplay != null ||
            imageReader != null || captureThread != null
        ) {
            releaseCapture()
        }
        stopping = false
        runCatching {
            CompactShareNotification.ensureChannel(
                context = this,
                channelId = CHANNEL_ID,
                channelName = L10n.t("SOS 警方信息包截图"),
                description = L10n.t("SOS 进行中每 5 分钟截一张屏幕时显示，可随时停止"),
            )
        }
        val stopIntent = Intent(this, SosEvidenceScreenService::class.java)
            .setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = CompactShareNotification.build(
            context = this,
            channelId = CHANNEL_ID,
            smallIconRes = android.R.drawable.ic_menu_camera,
            title = L10n.t("SOS 截图中 · 每 5 分钟截一张 · 点击停止"),
            subText = L10n.t("警方信息包"),
            stopPendingIntent = stopPendingIntent,
        )
        val foregroundOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            }.isSuccess
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            }.isSuccess
        }
        if (!foregroundOk) {
            SosEvidenceRecorder.onScreenshotProjectionStopped(
                L10n.t("系统拒绝启动截图服务"),
            )
            stopSelf()
            return
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = runCatching {
            manager?.getMediaProjection(resultCode, data)
        }.getOrNull()
        if (projection == null) {
            SosEvidenceRecorder.onScreenshotProjectionStopped(
                L10n.t("系统截屏授权已失效"),
            )
            stopCapture(L10n.t("系统截屏授权已失效"))
            return
        }
        mediaProjection = projection
        val registered = runCatching {
            projection.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (mediaProjection !== projection) return
                        runCatching {
                            stopCapture(L10n.t("系统停止了截屏授权"))
                        }
                    }
                },
                null,
            )
        }.isSuccess
        if (!registered) {
            stopCapture(L10n.t("截屏授权注册失败"))
            return
        }

        val metrics = screenMetrics()
        val scale = minOf(
            1f,
            MAX_LONG_SIDE.toFloat() /
                maxOf(metrics.first, metrics.second).coerceAtLeast(1),
        )
        val width = (metrics.first * scale).toInt().coerceAtLeast(1)
        val height = (metrics.second * scale).toInt().coerceAtLeast(1)
        val densityDpi = (metrics.third * scale).toInt().coerceAtLeast(1)

        val thread = HandlerThread("sos-evidence-screen").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        val reader = runCatching {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        }.getOrNull()
        if (reader == null) {
            stopCapture(L10n.t("屏幕采集通道创建失败"))
            return
        }
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            synchronized(captureLock) {
                if (stopping || imageReader !== r) {
                    return@setOnImageAvailableListener
                }
                val image = runCatching { r.acquireLatestImage() }
                    .getOrNull()
                    ?: return@setOnImageAvailableListener
                try {
                    val pending = pendingCapture
                    if (pending != null && !pending.isCompleted) {
                        pendingCapture = null
                        val bitmap = runCatching { imageToBitmap(image) }
                            .getOrNull()
                        if (bitmap == null) {
                            pending.complete(null)
                        } else {
                            maskAndComplete(bitmap, pending)
                        }
                    }
                    // 没有截取请求时帧直接丢弃，不保存、不分析。
                } finally {
                    runCatching { image.close() }
                }
            }
        }, handler)

        virtualDisplay = runCatching {
            projection.createVirtualDisplay(
                "sos-evidence-screen",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )
        }.getOrNull()
        if (virtualDisplay == null) {
            stopCapture(L10n.t("屏幕画面创建失败（系统授权可能已失效）"))
            return
        }
        instance = this
    }

    /** 打码后编码 JPEG 交回等待方；打码失败不产出任何字节。 */
    private fun maskAndComplete(
        raw: Bitmap,
        pending: CompletableDeferred<ByteArray?>,
    ) {
        maskingScope.launch {
            var prepared: Bitmap? = null
            try {
                val settings = SharedPreferencesMaskingSettingsStore(
                    this@SosEvidenceScreenService,
                ).load()
                val foregroundPackage = runCatching {
                    UsageStatsForegroundPackageProvider(
                        this@SosEvidenceScreenService,
                    ).currentForegroundPackage()
                }.getOrNull()
                val bitmaps = prepareScreenshotBitmaps(
                    bitmap = raw,
                    gate = maskingGate,
                    settings = settings,
                    foregroundPackage = foregroundPackage,
                )
                prepared = bitmaps.preview
                pending.complete(bitmapToJpeg(bitmaps.preview, JPEG_QUALITY))
            } catch (e: Exception) {
                // fail-closed：屏蔽不可用/打码失败不发送原文。
                pending.complete(null)
            } finally {
                listOfNotNull(raw, prepared).distinct().forEach { bitmap ->
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
        }
    }

    private fun stopCapture(reason: String) {
        val wasActive = mediaProjection != null
        stopping = true
        pendingCapture?.complete(null)
        pendingCapture = null
        if (instance === this) instance = null
        runCatching { releaseCapture() }
        if (wasActive) {
            runCatching {
                SosEvidenceRecorder.onScreenshotProjectionStopped(reason)
            }
        }
        runCatching {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        runCatching { stopSelf() }
    }

    private fun releaseCapture() {
        synchronized(captureLock) {
            val display = virtualDisplay
            val reader = imageReader
            val projection = mediaProjection
            val thread = captureThread
            virtualDisplay = null
            imageReader = null
            mediaProjection = null
            captureThread = null
            if (display == null && reader == null &&
                projection == null && thread == null
            ) {
                return
            }
            runCatching { reader?.setOnImageAvailableListener(null, null) }
            runCatching { display?.release() }
            runCatching { reader?.close() }
            runCatching { projection?.stop() }
            runCatching { thread?.quitSafely() }
        }
    }

    override fun onDestroy() {
        stopping = true
        pendingCapture?.complete(null)
        pendingCapture = null
        if (instance === this) instance = null
        runCatching { maskingScope.cancel() }
        runCatching { releaseCapture() }
        super.onDestroy()
    }

    private fun screenMetrics(): Triple<Int, Int, Int> {
        val windowManager = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            windowManager != null
        ) {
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

    companion object {
        private const val ACTION_START =
            "app.paralino.android.interop.borrowed.SOS_EVIDENCE_SCREEN_START"
        private const val ACTION_STOP =
            "app.paralino.android.interop.borrowed.SOS_EVIDENCE_SCREEN_STOP"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "sos_evidence_screen"
        private const val NOTIFICATION_ID = 0x50_5E
        private const val REQUEST_STOP = 2
        private const val MAX_LONG_SIDE = 1280
        private const val JPEG_QUALITY = 80
        private const val CAPTURE_TIMEOUT_MS = 10_000L

        @Volatile
        private var instance: SosEvidenceScreenService? = null

        /**
         * 用本次系统授权结果启动。后台启动被系统拒绝时返回
         * false，绝不抛回授权回调闪退。
         */
        fun start(context: Context, resultCode: Int, data: Intent): Boolean {
            val intent = Intent(context, SosEvidenceScreenService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.isSuccess
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(
                    Intent(context, SosEvidenceScreenService::class.java),
                )
            }
        }

        /**
         * 截一帧并打码编码为 JPEG；未授权/已停止/打码失败/
         * 超时返回 null，调用方明示跳过，绝不发送原文。
         */
        suspend fun captureJpeg(): ByteArray? {
            val service = instance ?: return null
            if (service.stopping || service.mediaProjection == null) {
                return null
            }
            val deferred = CompletableDeferred<ByteArray?>()
            synchronized(service.captureLock) {
                if (service.pendingCapture?.isCompleted == false) {
                    return null
                }
                service.pendingCapture = deferred
            }
            val result = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
                deferred.await()
            }
            if (result == null) {
                synchronized(service.captureLock) {
                    if (service.pendingCapture === deferred) {
                        service.pendingCapture = null
                    }
                }
            }
            return result
        }
    }
}

private inline fun <reified T : android.os.Parcelable> Intent
    .parcelableExtraCompat(name: String): T? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(name, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(name) as? T
    }
