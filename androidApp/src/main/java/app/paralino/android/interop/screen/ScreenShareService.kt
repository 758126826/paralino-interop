package app.paralino.android.interop.screen

import app.paralino.android.utils.L10n

import android.app.Notification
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
import androidx.core.content.ContextCompat
import app.paralino.android.interop.billing.CaptureQuality
import app.paralino.android.interop.crash.CrashLog
import app.paralino.android.interop.notification.CompactShareNotification
import app.paralino.android.interop.vault.ScreenshotKeyState
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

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
 * - 屏蔽在源头（第五阶段）：截屏帧先停 projection，再经 MaskingGate 打码后
 *   才编码回传；原文不传输、不保存、不进日志。屏蔽启用而 MaskingGate 未注入/
 *   打码失败/超时 → 截屏失败报错，绝不发送原文（fail-closed）。
 * - 阶段45-A：截屏不收费、完整显示，不再半屏、不再产完整图
 *   密文托管；旧保险库半屏图走既有解锁流程。
 *   实时帧同理：屏蔽启用而帧接收端未接入打码时直接丢帧。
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

    /**
     * 采集串行锁：帧回调（采集线程）与 releaseCapture（主线程
     * 停止/销毁、投影回调）必须串行。旧实现停止时直接
     * virtualDisplay.release()+imageReader.close()，采集线程
     * 可能正读 Image 平面缓冲往 WebRTC 推帧，缓冲被关后
     * native 读已释放内存直接崩。锁可重入：单帧路径在帧
     * 回调内调 releaseCapture 不自锁死。
     */
    private val captureLock = Any()

    /** 单帧已取走待打码，防止打码期间后续帧重复触发。 */
    @Volatile
    private var singleShotHandled = false

    /** 屏蔽不可用已通知过（每会话至多回调一次，避免逐帧刷屏）。 */
    @Volatile
    private var maskingUnavailableNotified = false

    /** 屏蔽设置缓存：实时帧路径至多每 ScreenMaskingPolicy.OCR_INTERVAL_MS 刷新一次。 */
    @Volatile
    private var cachedMaskingEnabled: Boolean = true

    @Volatile
    private var maskingSettingsCheckedAtMs: Long = 0L

    /** 截屏打码协程域；onDestroy 时取消（服务被杀则截屏按失败处理，不发送原文）。 */
    private val maskingScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 主线程入口全兜底：startForeground/getMediaProjection/
        // createVirtualDisplay 在授权失效、后台限制下都抛异常，
        // 未捕获直接闪退被看方；失败转明示+停服务。
        try {
            return handleStartCommand(intent)
        } catch (error: Throwable) {
            val reason = L10n.tp(L10n.t("屏幕共享启动失败："), (error.message ?: L10n.t("系统拒绝启动"))) +
                L10n.t("（请保持应用在前台，重新请求并在系统弹窗点「立即开始」）")
            runCatching { failSingleShot(IllegalStateException(reason)) }
            runCatching {
                ScreenShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    reason,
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
                stopSharing(L10n.t("用户点击通知停止"))
                return START_NOT_STICKY
            }
            ACTION_START, ACTION_CAPTURE_ONCE -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val data: Intent? = intent.parcelableExtraCompat(EXTRA_RESULT_DATA)
                peerDeviceId = intent.getStringExtra(EXTRA_PEER_DEVICE_ID)
                singleShot = intent.action == ACTION_CAPTURE_ONCE
                if (resultCode == Int.MIN_VALUE || data == null) {
                    // 没有系统授权结果绝不启动采集。
                    failSingleShot(IllegalStateException(L10n.t("缺少 MediaProjection 授权结果")))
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
        // 重复 ACTION_START（旧会话没停干净就新授权）：先把旧
        // VirtualDisplay/ImageReader/投影/采集线程全释放，
        // 旧实现直接覆盖字段，旧采集线程继续往新会话推帧且
        // 永不释放，退出时双份释放竞态崩溃。
        if (mediaProjection != null || virtualDisplay != null ||
            imageReader != null || captureThread != null
        ) {
            releaseCapture()
        }
        stopping = false
        singleShotHandled = false
        maskingUnavailableNotified = false
        maskingSettingsCheckedAtMs = 0L
        runCatching {
            CompactShareNotification.ensureChannel(
                context = this,
                channelId = CHANNEL_ID,
                channelName = L10n.t("屏幕共享"),
                description = L10n.t("互通屏幕共享进行中时显示，可随时停止"),
                legacyChannelId = LEGACY_CHANNEL_ID,
            )
        }
        // 1) 先进入前台（Android 14+ 顺序要求），通知常驻且带停止 Action。
        // API 29+ 只用 mediaProjection 类型，绝不降无类型：无类型
        // 前台服务拿不到 MediaProjection 资格，后面 getMediaProjection
        // 必抛 SecurityException，假装进入前台只会把失败推迟成闪退嫌疑。
        val notification = buildNotification()
        CrashLog.breadcrumb(L10n.t("屏幕前台服务进入前台"))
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
            CrashLog.note(L10n.t("屏幕前台服务进入前台被系统拒绝"))
            val reason = L10n.t("屏幕共享启动被系统拒绝（请保持应用在前台后重新请求）")
            failSingleShot(IllegalStateException(reason))
            runCatching {
                ScreenShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    reason,
                )
            }
            stopSelf()
            return
        }
        CrashLog.stageDone(L10n.t("屏幕前台服务进入前台"))

        // 2) 再取 MediaProjection 并注册回调（系统收回授权时 onStop 会触发）。
        val manager = getSystemService(MediaProjectionManager::class.java)
        // 授权结果被复用/过期时 getMediaProjection 抛 SecurityException。
        val projection = runCatching {
            manager?.getMediaProjection(resultCode, data)
        }.getOrNull()
        if (projection == null) {
            failSingleShot(IllegalStateException(L10n.t("getMediaProjection 返回 null")))
            stopSharing(L10n.t("无法创建 MediaProjection"))
            return
        }
        mediaProjection = projection
        runCatching {
            projection.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        // 身份守卫：旧投影被我们主动 stop（重复
                        // 启动先释放旧的/单帧取完）时迟到的
                        // onStop 不能误杀已接管的新共享。
                        if (mediaProjection !== projection) return
                        // 用户在系统界面停止共享、或授权被收回时走到这里。
                        runCatching {
                            stopSharing(
                                L10n.t("系统停止了屏幕共享授权"),
                                fromProjectionCallback = true,
                            )
                        }
                    }
                },
                null,
            )
        }.onFailure { error ->
            failSingleShot(
                IllegalStateException(L10n.tp(L10n.t("屏幕共享授权注册失败："), (error.message))),
            )
            stopSharing(L10n.t("屏幕共享授权注册失败"))
            return
        }

        // 3) 最后创建 VirtualDisplay + ImageReader 采集帧。
        val metrics = screenMetrics()
        val width = metrics.first
        val height = metrics.second
        val densityDpi = metrics.third

        val thread = HandlerThread("interop-screen-capture").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)

        val reader = runCatching {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, MAX_IMAGES)
        }.getOrNull()
        if (reader == null) {
            failSingleShot(IllegalStateException(L10n.t("屏幕采集通道创建失败")))
            stopSharing(L10n.t("屏幕采集通道创建失败"))
            return
        }
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            // 与 releaseCapture 串行：停止释放期间不再取帧，
            // 在途帧处理完（Image 已拷贝/已 close）才放行释放。
            synchronized(captureLock) {
                if (stopping || imageReader !== r) {
                    return@setOnImageAvailableListener
                }
                val image = runCatching { r.acquireLatestImage() }
                    .getOrNull()
                    ?: return@setOnImageAvailableListener
                try {
                    runCatching { onCapturedFrame(image) }
                } finally {
                    runCatching { image.close() }
                }
            }
        }, handler)

        CrashLog.breadcrumb(L10n.tp(L10n.t("创建屏幕 VirtualDisplay（"), (width), "x", (height), "）"))
        virtualDisplay = runCatching {
            projection.createVirtualDisplay(
                "interop-screen-share",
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
            CrashLog.note(L10n.t("屏幕 VirtualDisplay 创建失败"))
            failSingleShot(
                IllegalStateException(
                    L10n.t("屏幕共享画面创建失败（系统授权可能已失效，请重新请求）"),
                ),
            )
            stopSharing(L10n.t("屏幕共享画面创建失败"))
            return
        }
        CrashLog.stageDone(L10n.tp(L10n.t("创建屏幕 VirtualDisplay（"), (width), "x", (height), "）"))

        if (!singleShot && ScreenShareRuntime.frameSink == null) {
            // 实时模式无帧接收端（WebRTC Peer 没建好）：旧实现照常
            // 报共享中、逐帧静默丢弃，对方永远黑屏还以为在共享。
            // 明示失败停服务，上层通知对方重新请求。
            CrashLog.note(L10n.t("实时屏幕无帧接收端，拒绝假装共享"))
            stopSharing(L10n.t("屏幕画面连接未就绪，请停止后重新请求"))
            return
        }
        if (!singleShot) {
            runCatching {
                ScreenShareRuntime.onSharingStateChanged?.invoke(true, peerDeviceId, null)
            }
        }
    }

    private fun onCapturedFrame(image: Image) {
        if (stopping) return
        if (singleShot) {
            if (singleShotHandled) return
            singleShotHandled = true
            // 单帧模式：先把帧转 Bitmap 并立即停止 projection（不持续采集），
            // 再异步打码；打码完成前服务保持前台通知，原文只在内存中短暂存在，
            // 不传输、不保存、不进日志。打码失败/超时/屏蔽未注入一律报错不发送。
            val bitmap = runCatching { imageToBitmap(image) }
            releaseCapture()
            maskingScope.launch {
                val result = try {
                    Result.success(maskAndEncodeScreenshot(bitmap.getOrThrow()))
                } catch (e: CancellationException) {
                    // 服务被停/销毁：不回调成功、不发送，取消正常向上传播。
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
                finishSingleShot(result)
            }
        } else {
            val sink = ScreenShareRuntime.frameSink ?: return
            if (maskingEnabled() &&
                (ScreenShareRuntime.maskingGate == null || !sink.supportsMasking)
            ) {
                // fail-closed：屏蔽启用但打码链路未接通，丢帧，原文不进视频轨。
                notifyMaskingUnavailableOnce(
                    L10n.t("屏蔽不可用，实时画面已暂停（未发送未打码画面）"),
                )
                return
            }
            runCatching { sink.onFrame(image, image.timestamp) }
                .onFailure { error ->
                    notifyMaskingUnavailableOnce(
                        L10n.tp(L10n.t("屏幕画面发送失败："), (error.message ?: L10n.t("连接出错"))),
                    )
                }
        }
    }

    /**
     * 截屏打码 + 编码（后台线程）。
     * 顺序不可换：先敏感屏蔽，后编码完整图；
     * 原文 Bitmap 编码前不产生任何字节流。异常向上抛，由调用方转失败结果。
     * 阶段45-A 未付费也完整显示，不产完整图密文、不托管密钥。
     */
    private suspend fun maskAndEncodeScreenshot(raw: Bitmap): ScreenshotCaptureResult {
        val settings = ScreenShareRuntime.maskingSettings()
        val foregroundPackage = runCatching {
            (ScreenShareRuntime.foregroundPackageProvider
                ?: UsageStatsForegroundPackageProvider(this))
                .currentForegroundPackage()
        }.getOrNull()
        // 阶段45-A 截屏恒完整显示，不认付费分档。
        val quality = CaptureQuality.FULL_PAID
        // 保存同意认本次票据；未注入/异常一律未同意，不产完整图密文。
        val saveAllowed = runCatching {
            ScreenShareRuntime.screenshotSaveAllowedProvider?.invoke()
        }.getOrNull() ?: false
        var prepared: PreparedScreenshotBitmaps? = null
        try {
            val bitmaps = withTimeout(ScreenMaskingPolicy.SCREENSHOT_TIMEOUT_MS) {
                prepareScreenshotBitmaps(
                    bitmap = raw,
                    gate = ScreenShareRuntime.maskingGate,
                    settings = settings,
                    foregroundPackage = foregroundPackage,
                    quality = quality,
                    saveAllowed = saveAllowed,
                )
            }
            prepared = bitmaps
            val previewJpeg = bitmapToJpeg(bitmaps.preview)
            val fullMasked = bitmaps.fullMasked
                ?: return ScreenshotCaptureResult(
                    previewJpeg = previewJpeg,
                    quality = quality,
                )
            return escrowFullImage(previewJpeg, fullMasked, quality)
        } finally {
            // 原文与打码图用完即回收（互不相同的每一张只回收一次）。
            val bitmaps = prepared
            listOfNotNull(raw, bitmaps?.preview, bitmaps?.fullMasked)
                .distinct()
                .forEach { bitmap ->
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
        }
    }

    /**
     * 完整图加密 + 密钥托管（旧半屏方案兼容保留，新截屏
     * fullMasked 恒为 null 不会走到这里）。任何失败丢弃密文
     * 只回预览，密钥与完整图明文字节清零。
     */
    private suspend fun escrowFullImage(
        previewJpeg: ByteArray,
        fullMasked: Bitmap,
        quality: CaptureQuality,
    ): ScreenshotCaptureResult {
        val previewOnly = ScreenshotCaptureResult(
            previewJpeg = previewJpeg,
            quality = quality,
        )
        val escrower = ScreenShareRuntime.screenshotKeyEscrower ?: return previewOnly
        val requesterDeviceId = peerDeviceId?.takeIf { it.isNotBlank() }
            ?: return previewOnly
        val screenshotId = UUID.randomUUID().toString()
        var fullJpeg: ByteArray? = null
        var encrypted: ScreenshotFullImageCrypto.EncryptedFullImage? = null
        return try {
            fullJpeg = bitmapToJpeg(fullMasked)
            val enc = ScreenshotFullImageCrypto.encrypt(screenshotId, fullJpeg)
            encrypted = enc
            val escrowed = withTimeoutOrNull(ESCROW_TIMEOUT_MS) {
                escrower.escrow(screenshotId, requesterDeviceId, enc.key)
                true
            } ?: false
            if (!escrowed) {
                previewOnly
            } else {
                ScreenshotCaptureResult(
                    previewJpeg = previewJpeg,
                    fullImageCiphertext = enc.ciphertext,
                    screenshotId = screenshotId,
                    keyState = ScreenshotKeyState.ESCROWED,
                    quality = quality,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 托管失败不拖垮截屏：预览照常回传，完整图不可恢复。
            previewOnly
        } finally {
            encrypted?.key?.fill(0)
            fullJpeg?.fill(0)
        }
    }

    /** 单帧收尾：回调结果（预览 + 可选完整图密文，或失败）并停服务；只执行一次。 */
    private fun finishSingleShot(result: Result<ScreenshotCaptureResult>) {
        val callback = ScreenShareRuntime.singleShotCallback
        ScreenShareRuntime.singleShotCallback = null
        stopping = true
        runCatching {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        runCatching { stopSelf() }
        runCatching { callback?.invoke(result) }
    }

    /** 屏蔽是否启用（带节流缓存，避免逐帧读设置存储）。 */
    private fun maskingEnabled(): Boolean {
        val now = System.currentTimeMillis()
        if (now - maskingSettingsCheckedAtMs >= ScreenMaskingPolicy.OCR_INTERVAL_MS) {
            maskingSettingsCheckedAtMs = now
            cachedMaskingEnabled = runCatching {
                ScreenShareRuntime.maskingSettings().enabled
            }.getOrDefault(true)
        }
        return cachedMaskingEnabled
    }

    private fun notifyMaskingUnavailableOnce(reason: String) {
        if (maskingUnavailableNotified) return
        maskingUnavailableNotified = true
        runCatching { ScreenShareRuntime.onMaskingUnavailable?.invoke(reason) }
    }

    private fun failSingleShot(error: Throwable) {
        if (!singleShot) return
        val callback = ScreenShareRuntime.singleShotCallback
        ScreenShareRuntime.singleShotCallback = null
        runCatching { callback?.invoke(Result.failure(error)) }
    }

    private fun stopSharing(reason: String, fromProjectionCallback: Boolean = false) {
        if (singleShot && singleShotHandled && fromProjectionCallback) {
            // 单帧已取走、我们主动 releaseCapture 触发的 onStop：
            // 打码仍在进行，不要停服务/取消打码，等 finishSingleShot 收尾。
            return
        }
        if (stopping) {
            stopSelf()
            return
        }
        stopping = true
        if (singleShot) {
            // 用户点停止/系统收回：截屏按失败回调，绝不发送未打码画面。
            failSingleShot(IllegalStateException(reason))
        }
        val wasSharing = mediaProjection != null && !singleShot
        runCatching { releaseCapture() }
        if (wasSharing) {
            runCatching { ScreenShareRuntime.frameSink?.onStopped(reason) }
            runCatching {
                ScreenShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    reason,
                )
            }
        }
        runCatching {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        runCatching { stopSelf() }
    }

    private fun releaseCapture() {
        // 幂等 + 串行：stopSharing/onDestroy/投影 onStop/
        // 启动失败多路可并发进来，只释放一次；顺序为先摘
        // 帧监听、再放 VirtualDisplay、关 ImageReader、停
        // 投影、退采集线程。字段先摘空挡住新帧（监听守卫
        // imageReader 身份），stopping 由调用方置位。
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
            // stop() 会触发 Callback.onStop；stopping 标记保证不递归。
            runCatching { projection?.stop() }
            runCatching { thread?.quitSafely() }
        }
    }

    override fun onDestroy() {
        // 先挡新帧再释放（wasSharing 判定在置位前取，见下）。
        val wasSharingBeforeStop = mediaProjection != null && !singleShot
        stopping = true
        runCatching { maskingScope.cancel() }
        // 经 stopService 直接销毁时也要给截屏一个失败结果、给上层停状态，
        // 不能让对方一直等、界面一直挂着共享中。
        if (singleShot && !singleShotHandled) {
            runCatching {
                failSingleShot(IllegalStateException(L10n.t("屏幕截取已停止，未发送任何画面")))
            }
        }
        runCatching { releaseCapture() }
        if (wasSharingBeforeStop) {
            runCatching { ScreenShareRuntime.frameSink?.onStopped(L10n.t("屏幕共享已停止")) }
            runCatching {
                ScreenShareRuntime.onSharingStateChanged?.invoke(
                    false,
                    peerDeviceId,
                    L10n.t("屏幕共享已停止"),
                )
            }
        }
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
        // 紧凑小字：一行标题 + subText 状态；不写对方标识，停止 action 保留。
        return CompactShareNotification.build(
            context = this,
            channelId = CHANNEL_ID,
            smallIconRes = android.R.drawable.ic_menu_share,
            title = if (singleShot) L10n.t("屏幕截取中 · 点击停止") else L10n.t("屏幕共享中 · 点击停止"),
            subText = if (singleShot) L10n.t("截取一帧") else null,
            stopPendingIntent = stopPendingIntent,
        )
    }

    companion object {
        const val ACTION_START = "app.paralino.android.interop.screen.START"
        const val ACTION_CAPTURE_ONCE = "app.paralino.android.interop.screen.CAPTURE_ONCE"
        const val ACTION_STOP = "app.paralino.android.interop.screen.STOP"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val EXTRA_PEER_DEVICE_ID = "extra_peer_device_id"
        private const val CHANNEL_ID = "interop_screen_share_v2"
        private const val LEGACY_CHANNEL_ID = "interop_screen_share"
        private const val NOTIFICATION_ID = 0x1A7E
        private const val REQUEST_STOP = 1
        private const val MAX_IMAGES = 2

        /** 密钥托管网络超时；超时丢弃密文只发预览，不无限等服务器。 */
        private const val ESCROW_TIMEOUT_MS = 20_000L

        /**
         * 启动实时共享。[resultCode]/[data] 必须来自本次
         * createScreenCaptureIntent() 的 ActivityResult，不得复用旧授权。
         */
        /** 后台启动被系统拒绝时返回 false，绝不抛回系统授权回调闪退。 */
        fun start(
            context: Context,
            resultCode: Int,
            data: Intent,
            peerDeviceId: String,
        ): Boolean {
            val intent = Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.isSuccess
        }

        /** 启动单帧截屏（同样需要本次系统授权结果）。 */
        fun captureOnce(
            context: Context,
            resultCode: Int,
            data: Intent,
            peerDeviceId: String,
        ): Boolean {
            val intent = Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_CAPTURE_ONCE)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.isSuccess
        }

        fun stop(context: Context): Boolean {
            // stopService 后台也可调用；startService(ACTION_STOP) 后台必崩。
            val intent = Intent(context, ScreenShareService::class.java)
            return runCatching { context.stopService(intent) }.getOrDefault(false)
        }
    }
}

/**
 * Image（RGBA_8888）转 Bitmap，处理 rowStride 填充。
 * 返回的原文 Bitmap 只许在本机内存中交给 MaskingGate 打码，
 * 不得直接编码发送/保存（见 ScreenShareService.maskAndEncodeScreenshot）。
 */
internal fun imageToBitmap(image: Image): Bitmap {
    val plane = image.planes.firstOrNull()
        ?: throw IllegalStateException(L10n.t("屏幕帧格式不支持（无图像平面）"))
    require(image.width > 0 && image.height > 0 && plane.pixelStride > 0) {
        L10n.t("屏幕帧尺寸无效")
    }
    val buffer = plane.buffer
    val pixelStride = plane.pixelStride
    val rowStride = plane.rowStride
    val rowPadding = rowStride - pixelStride * image.width
    val paddedWidth = image.width + rowPadding / pixelStride
    val paddedBitmap = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
    paddedBitmap.copyPixelsFromBuffer(buffer)
    return if (paddedWidth == image.width) {
        paddedBitmap
    } else {
        Bitmap.createBitmap(paddedBitmap, 0, 0, image.width, image.height)
            .also { paddedBitmap.recycle() }
    }
}

/** 打码后 Bitmap 编码为 JPEG 字节。调用方负责回收 Bitmap。
 * 阶段 F 提速：长边 >1280 先等比缩小、JPEG 质量 75，文字可读且体积大降；
 * 缩放发生在打码之后，不影响敏感屏蔽。 */
internal fun bitmapToJpeg(
    bitmap: Bitmap,
    quality: Int = app.paralino.android.interop.extras.SpeedPolicy.SCREENSHOT_JPEG_QUALITY,
): ByteArray {
    val maxSide =
        app.paralino.android.interop.extras.SpeedPolicy.SCREENSHOT_MAX_LONG_SIDE
    val longSide = maxOf(bitmap.width, bitmap.height)
    val scaled = if (longSide > maxSide) {
        val ratio = maxSide.toFloat() / longSide
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        bitmap
    }
    try {
        return ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }
    } finally {
        if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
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
