package app.paralino.android.interop.webrtc

import app.paralino.android.utils.L10n

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.os.Handler
import android.os.Looper
import app.paralino.android.interop.masking.SharedPreferencesMaskingSettingsStore
import app.paralino.android.interop.vault.RemoteAudioTap
import app.paralino.android.interop.camera.CameraFacing
import app.paralino.android.interop.crash.CrashLog
import app.paralino.android.interop.masking.MaskSource
import app.paralino.android.interop.screen.LiveFrameMaskingHook
import app.paralino.android.interop.screen.ScreenShareRuntime
import app.paralino.android.interop.signaling.InteropMessageType
import app.paralino.android.interop.signaling.InteropSignalingClient
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Capturer
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.CapturerObserver
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.RtpSender
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * WebRTC 真实实现骨架（第八阶段 C 组，未编译、未真机验证）。
 *
 * 选型：`org.webrtc:google-webrtc` 已不在 Maven Central（末版 1.0.32006，
 * JCenter 关闭后不可解析），故用维护中的预编译线
 * `io.github.webrtc-sdk:android:150.7871.10`（Maven Central，BSD-3-Clause，
 * 包名仍为 `org.webrtc.*`，本文件 import 与上游一致）。依赖已加到
 * gradle/libs.versions.toml + androidApp/build.gradle.kts。
 *
 * 门禁（接线不得破坏，全部在调用方启动本类之前完成，本类不做也不绕过）：
 * 付费 ¥50（PaywallGate）→ 对方同意或常设授权覆盖 → 系统权限/
 * MediaProjection 弹窗 → 前台服务常驻通知。本类只负责已授权会话的媒体面。
 *
 * 加密：WebRTC 媒体默认 DTLS-SRTP、DataChannel 默认 DTLS，本类不关闭
 * 任何加密选项；信令 payload 仍须上层端到端加密后经 relay WebSocket 转发，
 * TURN 只转发密文。ICE 默认 ALL（直连优先、TURN 兜底）；直连会让对方看到
 * 本机 IP，如需隐藏 IP 传 [relayOnly]=true（只走 TURN，无 TURN 时连不上）。
 *
 * 打码 hook 在编码前：屏幕帧先转 Bitmap → [LiveFrameMaskingHook] 打码 →
 * 转 I420 → VideoSource → 编码器。hook 未注入时 [supportsMasking]=false，
 * ScreenShareService 逐帧丢弃，且本类 onFrame 亦直接丢帧（双重 fail-closed），
 * 原文帧绝不进视频轨。摄像头画面不走屏蔽管线（物理世界，见 masking 模型注释）。
 */
class WebRtcPeerConnectionFactory(
    context: Context,
    /**
     * ADM 录音/播放出错回调（中文明示）。必须注入非抛错实现：
     * JavaAudioDeviceModule 默认错误回调直接抛 RuntimeException，
     * 且发生在 ADM 录音线程，runCatching 兜不住，是打开麦克风
     * 闪退的首要嫌疑。上层据此通知对方并结束会话。
     */
    @Volatile var onAudioError: ((String) -> Unit)? = null,
) : InteropPeerConnectionFactory {

    private val appContext: Context = context.applicationContext
    private val disposed = AtomicBoolean(false)

    /**
     * EGL 上下文：解码器工厂、摄像头 SurfaceTextureHelper、观看端
     * SurfaceViewRenderer 必须共用同一个（见 [eglBaseContext]），
     * 各自 EglBase.create() 时解码纹理在渲染上下文里无效，
     * 轻则黑屏、重则 native 崩溃。创建失败时降级为 null（软件编解码），
     * 不让麦克风等纯音频会话跟着一起死。
     */
    private val eglBase: EglBase?

    /** 观看端渲染器 init 必须传这个上下文，不要再单独 EglBase.create()。 */
    val eglBaseContext: EglBase.Context?
        get() = eglBase?.eglBaseContext

    private val audioDeviceModule: JavaAudioDeviceModule?
    private val factory: PeerConnectionFactory

    init {
        // 顺序铁律：先 initialize() 加载 native 库，再建 ADM/Egl/Factory。
        // 旧实现把 ADM 放在属性初始化里、initialize() 在 init 块，
        // ADM 的 native 构造跑在库加载之前，是双端同意瞬间闪退的首要嫌疑。
        // 每步先落面包屑：native 崩溃带走进程时，崩溃日志能指出死在哪一步。
        CrashLog.breadcrumb(L10n.t("WebRTC 工厂初始化（加载 native 库）"))
        ensureInitialized(appContext)
        CrashLog.stageDone(L10n.t("WebRTC 工厂初始化（加载 native 库）"))
        CrashLog.breadcrumb(L10n.t("创建 EGL 上下文"))
        eglBase = runCatching { EglBase.create() }.getOrNull()
        if (eglBase == null) {
            // EGL 建不出来绝不能让硬件编解码工厂拿 null 上下文硬上：
            // 解码纹理/摄像头纹理在不存在的上下文里用，轻则黑屏重则
            // native 崩溃。降级纯软件编解码（I420 帧），慢但不闪退。
            CrashLog.note(L10n.t("EGL 上下文创建失败，已降级软件编解码（画面可能较慢）"))
        }
        CrashLog.stageDone(L10n.t("创建 EGL 上下文"))
        CrashLog.breadcrumb(L10n.t("创建音频模块 ADM（麦克风/扬声器）"))
        audioDeviceModule = createAudioDeviceModule(appContext) { message ->
            CrashLog.note(L10n.tp(L10n.t("音频模块报错："), (message)))
            runCatching { onAudioError?.invoke(message) }
        }
        CrashLog.stageDone(L10n.t("创建音频模块 ADM（麦克风/扬声器）"))
        if (audioDeviceModule == null) {
            // ADM 建不出来时旧实现让 Factory 用默认音频模块降级，
            // 但默认模块带默认抛错回调，麦克风一开就在录音线程
            // 抛 RuntimeException 闪退（runCatching 兜不住）。
            // 改为整厂中文失败：不闪退，界面明示，重启可重试。
            runCatching { eglBase?.release() }
            CrashLog.note(L10n.t("音频模块 ADM 创建失败，WebRTC 工厂拒绝启动（防默认回调闪退）"))
            throw IllegalStateException(
                L10n.t("声音组件初始化失败，摄像头/屏幕/麦克风暂时不能用") +
                    L10n.t("（请重启应用后重试，仍失败请看「崩溃日志」）"),
            )
        }
        factory = try {
            CrashLog.breadcrumb(L10n.t("创建 PeerConnectionFactory"))
            PeerConnectionFactory.builder()
                .setVideoEncoderFactory(
                    if (eglBase != null) {
                        DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
                    } else {
                        SoftwareVideoEncoderFactory()
                    },
                )
                .setVideoDecoderFactory(
                    if (eglBase != null) {
                        DefaultVideoDecoderFactory(eglBase.eglBaseContext)
                    } else {
                        SoftwareVideoDecoderFactory()
                    },
                )
                .setAudioDeviceModule(audioDeviceModule)
                .createPeerConnectionFactory()
                ?: throw IllegalStateException(L10n.t("PeerConnectionFactory 创建返回空"))
        } catch (error: Throwable) {
            // 工厂建不出来就把已建资源释放干净，异常带中文原因抛给上层明示，
            // 不留半初始化对象被后续会话复用。
            runCatching { audioDeviceModule?.release() }
            runCatching { eglBase?.release() }
            throw IllegalStateException(
                L10n.tp(L10n.t("视频连接组件初始化失败："), (error.message ?: error.javaClass.simpleName)) +
                    L10n.t("（请重启应用后重试）"),
                error,
            )
        }
        CrashLog.stageDone(L10n.t("创建 PeerConnectionFactory"))
    }

    /** 直播等复用同一工厂/EGL/ADM 的入口（大修复A-5）。 */
    fun peerConnectionFactory(): PeerConnectionFactory = factory

    override fun createScreenPeer(
        iceServers: List<IceServerConfig>,
        listener: ScreenPeer.Listener,
    ): ScreenPeer = createPeer(iceServers, listener)

    /** 带打码 hook 的创建入口（屏幕实时共享必须用这个，hook 见 [runtimeMaskingHook]）。 */
    fun createPeer(
        iceServers: List<IceServerConfig>,
        listener: ScreenPeer.Listener,
        maskingHook: LiveFrameMaskingHook? = null,
        foregroundPackageProvider: (() -> String?)? = null,
        relayOnly: Boolean = false,
    ): WebRtcScreenPeer {
        check(!disposed.get()) { L10n.t("视频连接组件已释放，请重新进入后再试") }
        return try {
            WebRtcScreenPeer(
                context = appContext,
                factory = factory,
                eglBase = eglBase,
                iceServers = iceServers,
                listener = listener,
                maskingHook = maskingHook,
                foregroundPackageProvider = foregroundPackageProvider,
                relayOnly = relayOnly,
            )
        } catch (error: Throwable) {
            throw IllegalStateException(
                L10n.tp(L10n.t("建立视频连接失败："), (error.message ?: error.javaClass.simpleName)),
                error,
            )
        }
    }

    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        runCatching { factory.dispose() }
        runCatching { audioDeviceModule?.release() }
        runCatching { eglBase?.release() }
    }

    companion object {
        @Volatile
        private var initialized = false

        /**
         * PeerConnectionFactory.initialize 全进程只跑一次且串行化：
         * 两条会话并发建工厂时重复 initialize / 并发加载 native 库
         * 都可能直接崩进程。失败不置位，允许下次重试并把原因抛给上层。
         *
         * 线程铁律：在主线程、用 applicationContext 加载 native 库。
         * 会话链在 Dispatchers.Default 上跑（InteropSessionManager.
         * managerScope），旧实现直接在该线程 initialize；JNI_OnLoad
         * 的 FindClass 依赖加载方类加载器，非主线程/异常上下文类加载器
         * 下找不到 org.webrtc/org.jni_zero 类时返回 null，native 拿
         * null 调 GetStaticMethodID 直接 SIGABRT（SM-S9080 实测
         * java_class==null，Java 层 catch 不住）。非主线程调用时
         * 投递主线程同步等待；等待方不持任何锁，避免与主线程
         * ensureWebRtcFactory 互等死锁。主线程 5 秒没响应（忙/被堵）
         * 才在本线程兜底加载并记日志，绝不无限等。
         */
        fun ensureInitialized(context: Context) {
            if (initialized) return
            val appContext = context.applicationContext
            preflightNativeClasses()
            if (Looper.myLooper() == Looper.getMainLooper()) {
                initializeOnce(appContext)
                return
            }
            val latch = CountDownLatch(1)
            val failure = AtomicReference<Throwable?>(null)
            Handler(Looper.getMainLooper()).post {
                try {
                    initializeOnce(appContext)
                } catch (error: Throwable) {
                    failure.set(error)
                } finally {
                    latch.countDown()
                }
            }
            val finished = try {
                latch.await(5, TimeUnit.SECONDS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (!finished && !initialized) {
                CrashLog.note(
                    L10n.t("WebRTC 主线程初始化等待超时，改在本线程加载（请看崩溃日志）"),
                )
                initializeOnce(appContext)
                return
            }
            failure.get()?.let { throw it }
        }

        /** 真正加载 native 库：串行、只成功一次、失败抛中文原因。 */
        private fun initializeOnce(appContext: Context) {
            if (initialized) return
            synchronized(WebRtcPeerConnectionFactory::class.java) {
                if (initialized) return
                try {
                    PeerConnectionFactory.initialize(
                        PeerConnectionFactory.InitializationOptions
                            .builder(appContext)
                            .createInitializationOptions(),
                    )
                } catch (error: Throwable) {
                    throw IllegalStateException(
                        L10n.tp(L10n.t("视频组件加载失败："), (error.message ?: error.javaClass.simpleName)) +
                            L10n.t("（设备可能不支持，请重启应用后重试）"),
                        error,
                    )
                }
                initialized = true
            }
        }

        /**
         * 加载 native 库前的 Java 层预检（防 SIGABRT 降级）：
         * JNI_OnLoad 按名 FindClass org.jni_zero.JniZero 等类，
         * 若 R8 keep 规则回归（类被改名/删除），FindClass 返回
         * null 后 native 直接 abort，任何 try/catch 都兜不住。
         * 先用本类类加载器逐个 Class.forName（不触发静态初始化、
         * 不加载 native 库）确认类名原样存在；缺任何一个就抛
         * 中文错误明示、绝不调用 initialize，应用不闪退，
         * 屏幕/摄像头/麦克风会话以失败收场并提示看崩溃日志。
         *
         * 名单铁律：只能写 150 AAR 里真实存在的类。旧名单写了
         * org.jni_zero.JniInit——该类在 io.github.webrtc-sdk
         * 150.7871.10 的 classes.jar 里根本不存在（jni_zero 胶水
         * 类是 JniZero/CommonApis 等 22 个，native .so 里按名
         * 引用的也是 org.jni_zero.JniZero），pkg17 APK 里
         * JniInit 唯一出现处就是旧预检字符串本身。结果预检
         * 永远失败、initialize 从不执行，屏幕/摄像头/麦克风
         * 全部报「视频组件不完整」（WEBRTC_FAILED）——不是
         * keep 规则问题（APK 里 jni_zero 引用 27 处都在）。
         * 改名单前必须先解 AAR 核类名，禁止凭印象写。
         */
        private fun preflightNativeClasses() {
            val loader = WebRtcPeerConnectionFactory::class.java.classLoader
                ?: ClassLoader.getSystemClassLoader()
            // 全部已对照 150.7871.10 AAR classes.jar 核实存在，
            // 且为 native 按名查找或初始化链必需类。
            val required = listOf(
                "org.jni_zero.JniZero",
                "org.jni_zero.CommonApis",
                "org.webrtc.PeerConnectionFactory",
                "org.webrtc.NativeLibrary",
                "org.webrtc.ContextUtils",
                "org.webrtc.SurfaceViewRenderer",
                "org.webrtc.EglBase",
                "org.webrtc.audio.JavaAudioDeviceModule",
            )
            val missing = required.mapNotNull { name ->
                runCatching { Class.forName(name, false, loader) }
                    .exceptionOrNull()
                    ?.let { error ->
                        // 区分真缺失与父类/接口被删的链接错误，
                        // 诊断里带上具体类名+错误类型，不再只报
                        // 一句「组件不完整」让人无从下手。
                        "$name（${error.javaClass.simpleName}）"
                    }
            }
            if (missing.isNotEmpty()) {
                CrashLog.note(
                    L10n.tp(L10n.t("WebRTC native 预检失败，缺失类："), (missing.joinToString())),
                )
                throw IllegalStateException(
                    L10n.tp(L10n.t("视频组件不完整，缺失类："), (missing.joinToString()), "，") +
                        L10n.t("屏幕/摄像头/麦克风暂时不能用") +
                        L10n.t("（请更新或重装应用，仍失败请看「崩溃日志」）"),
                )
            }
        }

        /**
         * ADM 创建兜底：
         * - 必须注入非抛错的录音/播放错误回调。默认回调抛
         *   RuntimeException 且在 ADM 线程，麦克风被占用/权限
         *   被收回/前台服务类型未就绪时直接闪退，任何
         *   runCatching 都兜不住；注入后转中文明示回传对方。
         * - 硬件回声消除/降噪一律不开：部分机型（三星等）
         *   强开硬件 AEC/NS 时 native 构造/录音启动直接崩，
         *   改用 WebRTC 软件处理（addMicrophoneTrack 的
         *   googEchoCancellation 等约束），效果够用且稳。
         * - 整模块建不出来返回 null，由工厂整厂中文失败，
         *   绝不降级默认音频模块（默认抛错回调必闪退）。
         */
        private fun createAudioDeviceModule(
            context: Context,
            onAudioError: (String) -> Unit,
        ): JavaAudioDeviceModule? {
            val recordCallback =
                object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                    override fun onWebRtcAudioRecordInitError(
                        errorMessage: String?,
                    ) = onAudioError(
                        L10n.tp(L10n.t("麦克风初始化失败："), (errorMessage ?: L10n.t("麦克风不可用"))) +
                            L10n.t("（请确认麦克风权限已允许、没被其他应用占用）"),
                    )

                    override fun onWebRtcAudioRecordStartError(
                        errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                        errorMessage: String?,
                    ) = onAudioError(
                        L10n.tp(L10n.t("麦克风启动失败："), (errorMessage ?: errorCode?.name ?: L10n.t("系统拒绝录音"))) +
                            L10n.t("（请保持应用在前台、确认麦克风权限已允许后重新请求）"),
                    )

                    override fun onWebRtcAudioRecordError(
                        errorMessage: String?,
                    ) = onAudioError(
                        L10n.tp(L10n.t("麦克风录音出错："), (errorMessage ?: L10n.t("录音中断"))) +
                            L10n.t("（可能被其他应用占用或权限被收回）"),
                    )
                }
            val trackCallback =
                object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                    override fun onWebRtcAudioTrackInitError(
                        errorMessage: String?,
                    ) = onAudioError(
                        L10n.tp(L10n.t("声音播放初始化失败："), (errorMessage ?: L10n.t("扬声器不可用"))),
                    )

                    override fun onWebRtcAudioTrackStartError(
                        errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                        errorMessage: String?,
                    ) = onAudioError(
                        L10n.tp(L10n.t("声音播放启动失败："), (errorMessage ?: errorCode?.name ?: L10n.t("系统拒绝播放"))),
                    )

                    override fun onWebRtcAudioTrackError(
                        errorMessage: String?,
                    ) = onAudioError(
                        L10n.tp(L10n.t("声音播放出错："), (errorMessage ?: L10n.t("播放中断"))),
                    )
                }
            return runCatching {
                JavaAudioDeviceModule.builder(context)
                    // 通话音源：回声消除/降噪按通话链路工作，
                    // 远端播放也走通话音量流；写死不靠默认值，
                    // 防不同 SDK 预编译线默认值漂移致无声/回声。
                    .setAudioSource(
                        android.media.MediaRecorder.AudioSource
                            .VOICE_COMMUNICATION,
                    )
                    .setUseHardwareAcousticEchoCanceler(false)
                    .setUseHardwareNoiseSuppressor(false)
                    .setAudioRecordErrorCallback(recordCallback)
                    .setAudioTrackErrorCallback(trackCallback)
                    // 远端声音采样旁路（录制带声音/麦克风录音保存）：
                    // 平时无录制器挂载直接丢弃，不存声音；只有观看端
                    // 点录制且对方同意保存时 RemoteAudioTap.sink 才有值。
                    .setPlaybackSamplesReadyCallback { samples ->
                        runCatching {
                            RemoteAudioTap.onPlaybackSamples(
                                samples.sampleRate,
                                samples.channelCount,
                                samples.data,
                            )
                        }
                    }
                    .createAudioDeviceModule()
            }.getOrNull()
        }

        /**
         * 从 ScreenShareRuntime 现有注入点组装打码 hook：
         * 主人关闭屏蔽 → 原样放行（其明确决定）；屏蔽启用而 gate 未注入 →
         * 返回 null 丢帧（fail-closed）；否则走 MaskingGate SCREEN_LIVE。
         */
        fun runtimeMaskingHook(): LiveFrameMaskingHook = LiveFrameMaskingHook { bitmap, pkg ->
            val settings = ScreenShareRuntime.maskingSettings()
            if (!settings.enabled) {
                bitmap
            } else {
                val gate = ScreenShareRuntime.maskingGate
                if (gate == null) {
                    ScreenShareRuntime.onMaskingUnavailable?.invoke(
                        L10n.t("屏蔽不可用，画面已暂停"),
                    )
                    null
                } else {
                    gate.process(bitmap, MaskSource.SCREEN_LIVE, pkg).bitmap
                }
            }
        }
    }
}

class WebRtcScreenPeer internal constructor(
    private val context: Context,
    private val factory: PeerConnectionFactory,
    private val eglBase: EglBase?,
    iceServers: List<IceServerConfig>,
    private val listener: ScreenPeer.Listener,
    private val maskingHook: LiveFrameMaskingHook?,
    private val foregroundPackageProvider: (() -> String?)?,
    relayOnly: Boolean,
) : ScreenPeer {

    override val supportsMasking: Boolean get() = maskingHook != null

    /** 轨道/渲染/信令状态串行锁：回调来自 native 线程、采集线程、UI 线程。 */
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frameBusy = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var audioSender: RtpSender? = null
    private var cameraCapturer: CameraVideoCapturer? = null

    /**
     * 当前清晰度档位参数（查看端选择，采集端执行）。屏幕帧在
     * onFrame 按它限宽/限帧，摄像头按它开/改采集格式，两者都按
     * 它给 sender 设帧率/码率上限。默认 = 旧写死参数。
     */
    @Volatile
    private var videoQualitySpec: VideoQualitySpec =
        VideoQualityTier.DEFAULT.screenSpec

    /** 本地视频轨种类：applyVideoQuality 据此决定改哪条采集链。 */
    @Volatile
    private var videoTrackIsCamera: Boolean = false

    /** 开轨前已收到会话中切换：开轨时以已记档位为准，不被请求档位覆盖。 */
    @Volatile
    private var qualityAppliedBeforeTrack: Boolean = false

    /** 屏幕帧限帧：上次接受帧的时刻（nanoTime），0 = 还没接受过。 */
    @Volatile
    private var lastScreenFrameAcceptedAtNs: Long = 0L
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var remoteAudioTrack: AudioTrack? = null

    /**
     * 已真正 addSink 到 [remoteVideoTrack] 的渲染器。
     * onTrack/onAddTrack/SRD 后扫描三路都会报同一条远端轨，
     * 且每次 receiver.track() 可能是不同 Java 包装对象，
     * 不能靠 === 去重；靠 track.id()+本字段保证同一渲染器
     * 只 addSink 一次（重复 addSink 会重复喂帧/画面叠影）。
     */
    private var boundRemoteVideoSink: VideoSink? = null
    private var dataChannel: DataChannel? = null

    /** 本地轨是否已添加（上层据此决定 offer 是否可立即处理）。 */
    @Volatile
    var hasLocalTrack: Boolean = false
        private set

    @Volatile
    private var remoteDescriptionSet = false
    @Volatile
    private var offerCreated = false
    private val pendingIceCandidates = mutableListOf<IceCandidateData>()

    /**
     * 观看端渲染注入点（ViewerScreen 的 SurfaceViewRenderer）。
     * 换绑/解绑必须 removeSink 旧渲染器：旧实现只 addSink 不解绑，
     * 页面退出后远端轨仍把帧喂给已 release 的渲染器，直接崩观看端。
     * addSink/removeSink 本身也兜底（轨已释放时 native 抛错）。
     */
    @Volatile
    var remoteVideoSink: VideoSink? = null
        set(value) {
            synchronized(lock) {
                val old = field
                if (old === value && boundRemoteVideoSink === value) return
                field = value
                val track = remoteVideoTrack
                if (track != null && !closed.get()) {
                    val bound = boundRemoteVideoSink
                    if (bound != null && bound !== value) {
                        runCatching { track.removeSink(bound) }
                        boundRemoteVideoSink = null
                    }
                    if (value != null && boundRemoteVideoSink !== value) {
                        runCatching { track.addSink(value) }
                            .onSuccess { boundRemoteVideoSink = value }
                            .onFailure { error ->
                                reportError(L10n.tp(L10n.t("画面显示初始化失败："), (error.message ?: L10n.t("渲染器不可用"))))
                            }
                    }
                } else if (value == null) {
                    boundRemoteVideoSink = null
                }
            }
        }

    /** 已真正 addSink 到本地摄像头轨的预览渲染器（视频通话小窗）。 */
    private var boundLocalVideoSink: VideoSink? = null

    /**
     * 本地摄像头预览注入点（视频通话本机小窗）：与远端渲染
     * 同规矩换绑/解绑 removeSink 旧渲染器；本地轨还没开时
     * 先记下，addCameraVideoTrack 开轨后自动接上。只挂
     * 摄像头轨，屏幕共享轨不预览（避免画面套娃）。
     */
    @Volatile
    var localVideoSink: VideoSink? = null
        set(value) {
            synchronized(lock) {
                if (field === value && boundLocalVideoSink === value) {
                    return
                }
                field = value
                val track = videoTrack
                if (track != null && videoTrackIsCamera &&
                    !closed.get()
                ) {
                    val bound = boundLocalVideoSink
                    if (bound != null && bound !== value) {
                        runCatching { track.removeSink(bound) }
                        boundLocalVideoSink = null
                    }
                    if (value != null && boundLocalVideoSink !== value) {
                        runCatching { track.addSink(value) }
                            .onSuccess { boundLocalVideoSink = value }
                    }
                } else if (value == null) {
                    boundLocalVideoSink = null
                }
            }
        }

    /** 已真正 addSink 到 [remoteVideoTrack] 的录制 sink（阶段44-3）。 */
    private var boundRemoteRecordingSink: VideoSink? = null

    /**
     * 观看端录制注入点（阶段44-3 保险库录制）：与渲染 sink 并行的
     * 第二路 sink，同一远端轨同时喂渲染器与录制器，互不影响。
     * 换绑/解绑同样 removeSink 旧录制器；轨还没到时先记下，
     * bindRemoteVideoTrack 时自动接上。null = 不录制。
     * 同意门禁在上层（saveAllowed），本层只管挂/摘 sink。
     */
    @Volatile
    var remoteVideoRecordingSink: VideoSink? = null
        set(value) {
            synchronized(lock) {
                val old = field
                if (old === value && boundRemoteRecordingSink === value) return
                field = value
                val track = remoteVideoTrack
                if (track != null && !closed.get()) {
                    val bound = boundRemoteRecordingSink
                    if (bound != null && bound !== value) {
                        runCatching { track.removeSink(bound) }
                        boundRemoteRecordingSink = null
                    }
                    if (value != null && boundRemoteRecordingSink !== value) {
                        runCatching { track.addSink(value) }
                            .onSuccess { boundRemoteRecordingSink = value }
                            .onFailure { error ->
                                reportError(
                                    L10n.t("录制初始化失败：") +
                                        (error.message ?: L10n.t("录制器不可用")),
                                )
                            }
                    }
                } else if (value == null) {
                    boundRemoteRecordingSink = null
                }
            }
        }

    /** 把录制 sink 挂到指定远端轨（锁内调用，去重）。 */
    private fun bindRecordingSinkLocked(track: VideoTrack) {
        val recordingSink = remoteVideoRecordingSink ?: return
        if (boundRemoteRecordingSink === recordingSink) return
        runCatching { track.addSink(recordingSink) }
            .onSuccess { boundRemoteRecordingSink = recordingSink }
            .onFailure { error ->
                reportError(
                    L10n.t("录制初始化失败：") + (error.message ?: L10n.t("录制器不可用")),
                )
            }
    }

    /**
     * 绑定远端视频轨（三路入口共用，锁内去重）：
     * 1) 观看端 addTransceiver(recvonly) 返回的 receiver.track()
     *    ——轨在发 offer 前就存在，先 addSink，协商完成帧直达
     *    渲染器，不依赖 onAddTrack 是否/何时触发；
     * 2) Unified Plan onTrack（官方推荐，SRD 时触发）；
     * 3) onAddTrack（兼容回调，与 onTrack 同场合触发）；
     * 4) setRemoteDescription 成功后扫描 transceivers 兜底
     *    （ICE 重启重协商时轨已 fired 过、事件不再触发）。
     * 旧实现只有第 3 路且 sink 注入时序一错就永久黑屏
     * （ICE connected、已解密、无画面）。
     */
    private fun bindRemoteVideoTrack(track: VideoTrack) {
        synchronized(lock) {
            if (closed.get()) return
            runCatching { track.setEnabled(true) }
            val old = remoteVideoTrack
            val sameTrack = old != null &&
                runCatching { old.id() == track.id() }.getOrDefault(false)
            if (sameTrack) {
                // 同一条轨的新包装：保留已绑定的旧包装与 sink，
                // 绝不重复 addSink。
                val sink = remoteVideoSink
                if (sink != null && boundRemoteVideoSink !== sink) {
                    runCatching { old.addSink(sink) }
                        .onSuccess { boundRemoteVideoSink = sink }
                        .onFailure { error ->
                            reportError(
                                L10n.t("画面显示初始化失败：") +
                                    (error.message ?: L10n.t("渲染器不可用")),
                            )
                        }
                }
                bindRecordingSinkLocked(old)
                return
            }
            val bound = boundRemoteVideoSink
            if (old != null && bound != null) {
                runCatching { old.removeSink(bound) }
                boundRemoteVideoSink = null
            }
            val boundRecording = boundRemoteRecordingSink
            if (old != null && boundRecording != null) {
                runCatching { old.removeSink(boundRecording) }
                boundRemoteRecordingSink = null
            }
            remoteVideoTrack = track
            val sink = remoteVideoSink
            if (sink != null) {
                runCatching { track.addSink(sink) }
                    .onSuccess { boundRemoteVideoSink = sink }
                    .onFailure { error ->
                        reportError(
                            L10n.t("画面显示初始化失败：") +
                                (error.message ?: L10n.t("渲染器不可用")),
                        )
                    }
            }
            bindRecordingSinkLocked(track)
            CrashLog.note(L10n.t("远端视频轨已绑定（等待帧到达渲染器）"))
        }
    }

    /**
     * 绑定远端音频轨：启用+（确认在接收时）切扬声器路由。
     * 远端音频不经 sink、由 ADM 直接播放；旧实现只在
     * onAddTrack 里切路由且不保存轨，事件漏触发即听筒小声
     * 或无声。recvonly 预建轨先启用不切路由（协商结果可能
     * inactive，如摄像头会话的音频 m-line），SRD 扫描/
     * onTrack 确认 receiving 后再切。
     */
    private fun bindRemoteAudioTrack(
        track: AudioTrack,
        receivingConfirmed: Boolean,
    ) {
        synchronized(lock) {
            if (closed.get()) return
            remoteAudioTrack = track
        }
        runCatching { track.setEnabled(true) }
        if (receivingConfirmed) routeAudioToSpeaker()
    }

    private fun bindRemoteTrack(
        track: MediaStreamTrack?,
        receivingConfirmed: Boolean,
    ) {
        when (track) {
            is VideoTrack -> bindRemoteVideoTrack(track)
            is AudioTrack -> bindRemoteAudioTrack(track, receivingConfirmed)
            else -> runCatching { track?.setEnabled(true) }
        }
    }

    private fun reportError(message: String) {
        runCatching { listener.onError(IllegalStateException(message)) }
    }

    // 音频路由：WebRTC ADM 不改 AudioManager 模式/路由，
    // 全仓此前无人设置，远端声音默认走听筒（小到听不见）、
    // 本地麦克风也可能不在通话模式。首次需要时保存原状态、
    // 切 MODE_IN_COMMUNICATION + 扬声器，close() 时恢复，
    // 不污染其他应用的音频状态。全部兜底，失败只记日志：
    // 路由失败是声音小，不是会话失败，绝不拖垮连接。
    @Volatile
    private var audioRouteApplied = false
    private var previousAudioMode: Int? = null
    private var audioFocusRequest: android.media.AudioFocusRequest? = null

    @Suppress("DEPRECATION")
    private fun routeAudioToSpeaker() {
        if (audioRouteApplied) return
        audioRouteApplied = true
        runCatching {
            val audioManager = context.getSystemService(
                android.media.AudioManager::class.java,
            ) ?: return
            previousAudioMode = audioManager.mode
            audioManager.mode =
                android.media.AudioManager.MODE_IN_COMMUNICATION
            // 通话音频焦点：不申请时部分机型把远端声音压到
            // 听筒/静音或被其他应用抢占；申请失败不阻断会话。
            val focusRequest = android.media.AudioFocusRequest
                .Builder(
                    android.media.AudioManager
                        .AUDIOFOCUS_GAIN_TRANSIENT,
                )
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(
                            android.media.AudioAttributes
                                .USAGE_VOICE_COMMUNICATION,
                        )
                        .setContentType(
                            android.media.AudioAttributes
                                .CONTENT_TYPE_SPEECH,
                        )
                        .build(),
                )
                .build()
            audioFocusRequest = focusRequest
            runCatching { audioManager.requestAudioFocus(focusRequest) }
            if (android.os.Build.VERSION.SDK_INT >=
                android.os.Build.VERSION_CODES.S
            ) {
                audioManager.availableCommunicationDevices
                    .firstOrNull { device ->
                        device.type ==
                            android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    ?.let { speaker ->
                        audioManager.setCommunicationDevice(speaker)
                    }
            } else {
                audioManager.isSpeakerphoneOn = true
            }
        }.onFailure { error ->
            CrashLog.note(
                L10n.tp(L10n.t("扬声器路由设置失败（声音可能走听筒）："), (error.message)),
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreAudioRoute() {
        if (!audioRouteApplied) return
        audioRouteApplied = false
        runCatching {
            val audioManager = context.getSystemService(
                android.media.AudioManager::class.java,
            ) ?: return
            if (android.os.Build.VERSION.SDK_INT >=
                android.os.Build.VERSION_CODES.S
            ) {
                audioManager.clearCommunicationDevice()
            } else {
                audioManager.isSpeakerphoneOn = false
            }
            audioFocusRequest?.let { request ->
                runCatching { audioManager.abandonAudioFocusRequest(request) }
            }
            audioFocusRequest = null
            previousAudioMode?.let { audioManager.mode = it }
            previousAudioMode = null
        }
    }

    @Volatile
    private var lastFrameErrorAtMs: Long = 0L

    /**
     * 逐帧错误节流：帧格式/打码持续失败时旧实现每帧 reportError，
     * 上层每帧弹窗+回传对方，界面被错误刷爆、信令被打满。
     * 5 秒至多报一次，首报带原因，足够明示又不刷屏。
     */
    private fun reportFrameError(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastFrameErrorAtMs < 5_000L) return
        lastFrameErrorAtMs = now
        CrashLog.note(message)
        reportError(message)
    }

    private val dataChannelObserver: DataChannel.Observer by lazy {
        object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() = Unit
            override fun onMessage(buffer: DataChannel.Buffer) {
                runCatching {
                    val bytes = ByteArray(buffer.data.remaining())
                    buffer.data.get(bytes)
                    listener.onDataChannelMessage(bytes)
                }
            }
        }
    }

    private val observer: PeerConnection.Observer by lazy {
        object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                runCatching {
                    listener.onConnectionStateChanged("ice:${state.name.lowercase()}")
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit

            override fun onIceCandidate(candidate: IceCandidate) {
                runCatching {
                    listener.onIceCandidate(
                        IceCandidateData(
                            candidate.sdpMid,
                            candidate.sdpMLineIndex,
                            candidate.sdp,
                        ),
                    )
                }
            }

            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit

            override fun onDataChannel(channel: DataChannel) {
                runCatching {
                    // 对方创建的通道（本端已自建时通常不会触发）：接管为收发通道。
                    synchronized(lock) { dataChannel = channel }
                    channel.registerObserver(dataChannelObserver)
                }
            }

            override fun onRenegotiationNeeded() = Unit

            override fun onAddTrack(receiver: RtpReceiver, streams: Array<MediaStream>) {
                // 兼容回调：与 onTrack 在相同场合触发（Unified
                // Plan 官方推荐 onTrack）。两路都走 bindRemoteTrack
                // 锁内按 track.id() 去重，重复报到不重复 addSink。
                runCatching {
                    bindRemoteTrack(receiver.track(), receivingConfirmed = true)
                }
            }

            override fun onTrack(transceiver: RtpTransceiver) {
                // Unified Plan 正式入口：setRemoteDescription
                // 表明该 transceiver 将接收远端媒体时触发，
                // 观看端（offerer）在 SRD(answer)、共享端
                // （answerer）在 SRD(offer)。旧实现未实现本
                // 回调，只靠兼容的 onAddTrack，事件时序/方向
                // 判定一有偏差就黑屏无声。transceiver 包装由
                // native 自动 dispose，只取 receiver.track()，
                // 绝不保存 transceiver 本身。
                runCatching {
                    bindRemoteTrack(
                        transceiver.receiver?.track(),
                        receivingConfirmed = true,
                    )
                }
            }

            override fun onRemoveTrack(receiver: RtpReceiver) {
                runCatching {
                    val removedId = receiver.track()?.id() ?: return@runCatching
                    synchronized(lock) {
                        val video = remoteVideoTrack
                        if (video != null &&
                            runCatching { video.id() == removedId }
                                .getOrDefault(false)
                        ) {
                            boundRemoteVideoSink?.let { sink ->
                                runCatching { video.removeSink(sink) }
                            }
                            boundRemoteVideoSink = null
                            remoteVideoTrack = null
                        }
                        val audio = remoteAudioTrack
                        if (audio != null &&
                            runCatching { audio.id() == removedId }
                                .getOrDefault(false)
                        ) {
                            remoteAudioTrack = null
                        }
                    }
                }
            }

            override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
                runCatching {
                    listener.onConnectionStateChanged(state.name.lowercase())
                }
            }
        }
    }

    private val peerConnection: PeerConnection

    init {
        val configuredIceServers = iceServers.mapNotNull { config ->
            // 脏 ICE 配置（空 urls 等）逐条跳过，不让一条坏配置崩整个会话。
            runCatching {
                PeerConnection.IceServer.builder(config.urls)
                    .apply {
                        config.username?.let { setUsername(it) }
                        config.credential?.let { setPassword(it) }
                    }
                    .createIceServer()
            }.getOrNull()
        }
        // 中继 /turn/config 未配置 TURN（iceServers 为空）或拉取
        // 失败时兜底公共 STUN：无 STUN 只有 host 候选，同 WiFi
        // 能通、跨网（流量↔WiFi）必失败，表现为一直「正在建立
        // 连接」。STUN 只帮发现公网映射、不转发媒体，媒体仍
        // DTLS-SRTP 直连；代价是 STUN 服务器能看到本机公网 IP。
        // 中继配好自建 coturn（TURN_URLS/TURN_SECRET）后下发
        // 非空列表，此兜底自动不触发。relayOnly 时不兜底：
        // 只走 TURN 是明确的隐藏 IP 决定，不能偷偷直连。
        val effectiveIceServers = if (configuredIceServers.isEmpty() && !relayOnly) {
            CrashLog.note(L10n.t("中继未下发 ICE 服务器，已兜底公共 STUN（跨网直连）"))
            listOf(
                "stun:stun.l.google.com:19302",
                "stun:stun1.l.google.com:19302",
                "stun:stun.cloudflare.com:3478",
            ).mapNotNull { url ->
                runCatching {
                    PeerConnection.IceServer.builder(url).createIceServer()
                }.getOrNull()
            }
        } else {
            configuredIceServers
        }
        val rtcConfig = PeerConnection.RTCConfiguration(
            effectiveIceServers,
        ).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy =
                PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = if (relayOnly) {
                PeerConnection.IceTransportsType.RELAY
            } else {
                PeerConnection.IceTransportsType.ALL
            }
            // 不设置任何关闭 DTLS-SRTP 的选项：媒体加密为 WebRTC 默认行为。
        }
        CrashLog.breadcrumb(L10n.t("创建 PeerConnection"))
        peerConnection = runCatching {
            factory.createPeerConnection(rtcConfig, observer)
        }.getOrNull() ?: throw IllegalStateException(L10n.t("PeerConnection 创建失败（设备可能不支持）"))
        CrashLog.stageDone(L10n.t("创建 PeerConnection"))
        // 文件分片 DataChannel：可靠有序；建不出来只降级文件通道，
        // 不拖垮摄像头/屏幕/麦克风媒体会话。
        dataChannel = runCatching {
            peerConnection.createDataChannel(
                "interop",
                DataChannel.Init().apply { ordered = true },
            )?.also { it.registerObserver(dataChannelObserver) }
        }.getOrNull()
    }

    // ---- 轨道 ------------------------------------------------------------
    // 三类本地轨同规矩：重复添加直接返回（不抛 check 崩会话）；
    // 任一步失败把已建的 capturer/helper/source/track/sender 全部
    // 清理干净再抛中文原因给上层回传对方+界面明示，绝不留半成品
    // （半成品重试时 check 抛错、摄像头被占着不放，都是闪退/卡死源）。

    override fun addScreenVideoTrack(spec: VideoQualitySpec) {
        synchronized(lock) {
            if (closed.get()) throw IllegalStateException(L10n.t("会话已结束，无法添加屏幕画面"))
            // 开轨前收到过 applyVideoQuality 时以最新档位为准：
            // 调用方传的是请求时档位，会话中切换可能已先到。
            if (videoTrack != null) return
            if (!qualityAppliedBeforeTrack) videoQualitySpec = spec
            videoTrackIsCamera = false
            lastScreenFrameAcceptedAtNs = 0L
            CrashLog.breadcrumb(L10n.t("添加屏幕视频轨"))
            try {
                // isScreencast=true：编码器按屏幕内容优化（保文字清晰优先于帧率）。
                val source = factory.createVideoSource(true)
                    ?: throw IllegalStateException(L10n.t("屏幕视频源创建失败"))
                videoSource = source
                val track = factory.createVideoTrack(VIDEO_TRACK_ID, source)
                    ?: throw IllegalStateException(L10n.t("屏幕视频轨创建失败"))
                videoTrack = track
                videoSender = peerConnection.addTrack(track, listOf(STREAM_ID))
                    ?: throw IllegalStateException(L10n.t("屏幕视频轨加入会话失败"))
                applySenderQualityLocked(videoQualitySpec)
                hasLocalTrack = true
                startStaticFrameKeepalive()
                CrashLog.stageDone(L10n.t("添加屏幕视频轨"))
            } catch (error: Throwable) {
                cleanupVideoTrackLocked()
                throw IllegalStateException(
                    L10n.tp(L10n.t("屏幕画面启动失败："), (error.message ?: error.javaClass.simpleName)),
                    error,
                )
            }
        }
    }

    /**
     * 摄像头轨：Camera2Capturer 直连 VideoSource，不经字节拷贝。
     * 调用前上层必须已完成付费/同意（或常设授权）/CAMERA 权限/前台服务；
     * 切换朝向须先校验目标朝向票据（CameraShareController），再调 [switchCamera]。
     * 朝向摄像头不存在时明确失败，绝不偷偷改开另一朝向（授权范围不同）。
     */
    fun addCameraVideoTrack(facing: CameraFacing, spec: VideoQualitySpec) {
        synchronized(lock) {
            if (closed.get()) throw IllegalStateException(L10n.t("会话已结束，无法打开摄像头"))
            if (videoTrack != null) return
            if (!qualityAppliedBeforeTrack) videoQualitySpec = spec
            videoTrackIsCamera = true
            // 开轨前最后一道权限复查（与麦克风同规矩）：无 CAMERA
            // 权限硬开 Camera2，部分机型直接 native 崩，绝不硬开。
            if (context.checkSelfPermission(
                    android.Manifest.permission.CAMERA,
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                throw IllegalStateException(
                    L10n.t("未授予摄像头权限，未打开摄像头") +
                        L10n.t("（请在系统设置里允许后重新请求）"),
                )
            }
            CrashLog.breadcrumb(L10n.tp(L10n.t("打开摄像头（"), (facing.displayName), "）"))
            try {
                val deviceName = findCameraDeviceName(facing)
                    ?: throw IllegalStateException(
                        L10n.tp(L10n.t("这台手机没有可用的"), (facing.displayName), L10n.t("（或被其他应用占用）")),
                    )
                val source = factory.createVideoSource(false)
                    ?: throw IllegalStateException(L10n.t("摄像头视频源创建失败"))
                videoSource = source
                val helper = SurfaceTextureHelper.create(
                    "interop-camera",
                    eglBase?.eglBaseContext,
                ) ?: throw IllegalStateException(L10n.t("摄像头画面通道创建失败"))
                surfaceTextureHelper = helper
                val capturer = Camera2Capturer(context, deviceName, cameraEventsHandler)
                cameraCapturer = capturer
                val track = factory.createVideoTrack(VIDEO_TRACK_ID, source)
                    ?: throw IllegalStateException(L10n.t("摄像头视频轨创建失败"))
                videoTrack = track
                videoSender = peerConnection.addTrack(track, listOf(STREAM_ID))
                    ?: throw IllegalStateException(L10n.t("摄像头视频轨加入会话失败"))
                // 视频通话本地预览：渲染器先就绪时开轨即接上。
                localVideoSink?.let { sink ->
                    runCatching { track.addSink(sink) }
                        .onSuccess { boundLocalVideoSink = sink }
                }
                applySenderQualityLocked(videoQualitySpec)
                // 先加轨再开采集：开采集失败时上面清理路径能把轨一并撤掉。
                // initialize/startCapture 是 native 崩溃高发点，单独面包屑：
                // 闪退后崩溃日志最后一条停在这里即定位到开相机这一步。
                CrashLog.breadcrumb(L10n.t("摄像头采集启动 startCapture"))
                // 摄像头马赛克遮蔽（设置打开时）：采集帧先整帧
                // 马赛克再进视频轨，对方只看到模糊轮廓；关时
                // 原样直通。设置每 2 秒复读，共享中拨动也生效。
                capturer.initialize(
                    helper, context,
                    CameraMosaicObserver(context, source.capturerObserver),
                )
                // 输出格式约束与采集格式同档位：采集器选不到精确
                // 格式时，VideoSource 再按档位缩放/限帧兜底。
                val effectiveSpec = videoQualitySpec
                runCatching {
                    source.adaptOutputFormat(
                        effectiveSpec.width,
                        effectiveSpec.height,
                        effectiveSpec.fps,
                    )
                }
                capturer.startCapture(
                    effectiveSpec.width.coerceIn(160, 2560),
                    effectiveSpec.height.coerceIn(160, 2560),
                    effectiveSpec.fps.coerceIn(1, 30),
                )
                CrashLog.stageDone(L10n.t("摄像头采集启动 startCapture"))
                hasLocalTrack = true
                CrashLog.stageDone(L10n.tp(L10n.t("打开摄像头（"), (facing.displayName), "）"))
            } catch (error: Throwable) {
                cleanupVideoTrackLocked()
                throw IllegalStateException(
                    L10n.tp(L10n.t("摄像头打开失败："), (error.message ?: error.javaClass.simpleName)) +
                        L10n.t("（请确认摄像头权限已允许、没被其他应用占用）"),
                    error,
                )
            }
        }
    }

    /** Camera2 枚举兜底：枚举/查朝向在部分机型会抛错，逐个设备容错。 */
    private fun findCameraDeviceName(facing: CameraFacing): String? {
        val enumerator = runCatching { Camera2Enumerator(context) }.getOrNull()
            ?: return null
        val names = runCatching { enumerator.deviceNames?.toList() }.getOrNull()
            .orEmpty()
        return names.firstOrNull { name ->
            runCatching {
                if (facing == CameraFacing.FRONT) {
                    enumerator.isFrontFacing(name)
                } else {
                    enumerator.isBackFacing(name)
                }
            }.getOrDefault(false)
        }
    }

    /**
     * 会话中切换清晰度（查看端改档位时经加密会话消息到达）：
     * 不换轨、不重协商 SDP，只改采集与编码参数，下一帧起生效。
     * - 屏幕：更新帧宽上限/限帧间隔；静止画面把保留帧按新宽
     *   重缩放后重推，否则静态页要等画面变化才看得出档位变化。
     * - 摄像头：changeCaptureFormat 改采集格式（设备不支持时
     *   保持原格式，只改码率/帧率上限，不中断画面）。
     * - 两者：sender 编码参数改 maxFramerate/maxBitrateBps；
     *   切回默认档时 maxBitrateBps 清回 null（不设上限，旧行为）。
     * 轨还没加（等系统授权/权限中）时只记档位，开轨时生效。
     */
    override fun applyVideoQuality(spec: VideoQualitySpec) {
        if (closed.get()) return
        val retained: Bitmap?
        val source: VideoSource?
        val capturer: CameraVideoCapturer?
        val isCamera: Boolean
        synchronized(lock) {
            videoQualitySpec = spec
            if (videoTrack == null) qualityAppliedBeforeTrack = true
            lastScreenFrameAcceptedAtNs = 0L
            applySenderQualityLocked(spec)
            isCamera = videoTrackIsCamera
            retained = lastMaskedFrame
            source = videoSource
            capturer = cameraCapturer
        }
        if (isCamera) {
            // 改采集格式在锁外做：changeCaptureFormat 内部停/重启
            // 采集会话可能阻塞，持锁会与 close() 清理互等。
            runCatching {
                source?.adaptOutputFormat(spec.width, spec.height, spec.fps)
            }
            runCatching {
                capturer?.changeCaptureFormat(
                    spec.width.coerceIn(160, 2560),
                    spec.height.coerceIn(160, 2560),
                    spec.fps.coerceIn(1, 30),
                )
            }.onFailure { error ->
                CrashLog.note(
                    L10n.t("摄像头改采集格式失败，保持原格式只改码率：") +
                        (error.message ?: error.javaClass.simpleName),
                )
            }
            return
        }
        if (retained == null || source == null) return
        // 屏幕静止画面：保留的打码帧按新档位宽重缩放并重推。
        // 缩放在锁外做（大图拷贝不堵信令/清理路径）。
        scope.launch {
            runCatching {
                if (closed.get() || retained.isRecycled) return@runCatching
                val scaled = downscaleForLive(retained.copy(
                    Bitmap.Config.ARGB_8888, false,
                ) ?: return@runCatching, spec.width)
                synchronized(lock) {
                    if (!closed.get()) lastMaskedFrame = scaled
                }
                if (!closed.get()) {
                    pushBitmap(source, scaled, System.nanoTime())
                    lastFramePushedAtMs = System.currentTimeMillis()
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                CrashLog.note(
                    L10n.t("切换清晰度重推保留帧失败，等下一帧：") +
                        (error.message ?: error.javaClass.simpleName),
                )
            }
        }
    }

    /**
     * 给视频 sender 设帧率/码率上限（锁内调用）。参数对象是
     * 副本，改完必须 setParameters 才生效；失败只记日志不中断
     * 会话（编码器保持原参数，画面照常）。
     */
    private fun applySenderQualityLocked(spec: VideoQualitySpec) {
        val sender = videoSender ?: return
        runCatching {
            val params = sender.parameters ?: return
            params.encodings?.forEach { encoding ->
                encoding.maxFramerate = spec.fps
                encoding.maxBitrateBps = spec.maxBitrateBps
            }
            sender.parameters = params
        }.onFailure { error ->
            CrashLog.note(
                L10n.t("设置编码帧率/码率上限失败，保持原参数：") +
                    (error.message ?: error.javaClass.simpleName),
            )
        }
    }

    fun switchCamera(onError: (String) -> Unit) {
        val capturer = synchronized(lock) { cameraCapturer }
        if (capturer == null || closed.get()) {
            runCatching { onError(L10n.t("摄像头未启动，无法切换朝向")) }
            return
        }
        runCatching {
            capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) = Unit
                override fun onCameraSwitchError(errorDescription: String) {
                    runCatching { onError(L10n.tp(L10n.t("切换摄像头失败："), (errorDescription))) }
                }
            })
        }.onFailure { error ->
            runCatching {
                onError(L10n.tp(L10n.t("切换摄像头失败："), (error.message ?: L10n.t("设备不支持切换"))))
            }
        }
    }

    /** 麦克风轨：JavaAudioDeviceModule 采集 + WebRTC 内置回声消除/降噪。 */
    fun addMicrophoneTrack() {
        synchronized(lock) {
            if (closed.get()) throw IllegalStateException(L10n.t("会话已结束，无法打开麦克风"))
            // 开轨前最后一道权限复查：无 RECORD_AUDIO 时 ADM
            // 录音线程抛错闪退（默认回调），绝不硬开。
            if (context.checkSelfPermission(
                    android.Manifest.permission.RECORD_AUDIO,
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                throw IllegalStateException(
                    L10n.t("未授予麦克风权限，未打开麦克风") +
                        L10n.t("（请在系统设置里允许后重新请求）"),
                )
            }
            if (audioTrack != null) return
            CrashLog.breadcrumb(L10n.t("打开麦克风音频轨"))
            try {
                val constraints = MediaConstraints().apply {
                    mandatory.add(
                        MediaConstraints.KeyValuePair("googEchoCancellation", "true"),
                    )
                    mandatory.add(
                        MediaConstraints.KeyValuePair("googNoiseSuppression", "true"),
                    )
                    mandatory.add(
                        MediaConstraints.KeyValuePair("googAutoGainControl", "true"),
                    )
                }
                val source = factory.createAudioSource(constraints)
                    ?: throw IllegalStateException(L10n.t("麦克风音频源创建失败"))
                audioSource = source
                val track = factory.createAudioTrack(AUDIO_TRACK_ID, source)
                    ?: throw IllegalStateException(L10n.t("麦克风音频轨创建失败"))
                audioTrack = track
                audioSender = peerConnection.addTrack(track, listOf(STREAM_ID))
                    ?: throw IllegalStateException(L10n.t("麦克风音频轨加入会话失败"))
                hasLocalTrack = true
                routeAudioToSpeaker()
                CrashLog.stageDone(L10n.t("打开麦克风音频轨"))
            } catch (error: Throwable) {
                cleanupAudioTrackLocked()
                throw IllegalStateException(
                    L10n.tp(L10n.t("麦克风打开失败："), (error.message ?: error.javaClass.simpleName)) +
                        L10n.t("（请确认麦克风权限已允许）"),
                    error,
                )
            }
        }
    }

    /** 静音：关轨不关会话；静音状态须经信令同步给对方 UI（上层负责）。 */
    fun setMicrophoneMuted(muted: Boolean) {
        runCatching { audioTrack?.setEnabled(!muted) }
    }

    /**
     * 视频通话关/开本机摄像头画面：关轨不关会话、不停采集
     * 服务，对方看到黑屏/静止帧，上层经信令同步「对方已
     * 关闭摄像头」明示；重新打开即恢复发送。
     */
    fun setCameraEnabled(enabled: Boolean) {
        if (!videoTrackIsCamera) return
        runCatching { videoTrack?.setEnabled(enabled) }
    }

    private fun cleanupVideoTrackLocked() {
        // 顺序铁律（开轨失败清理，PeerConnection 还活着）：
        // 先 removeTrack 把 sender/编码器从轨上摘掉，再停采集、
        // 释放 capturer/helper，最后 dispose 轨与源。旧顺序先
        // dispose capturer/helper、轨还挂在 PeerConnection 上，
        // 编码线程仍在用已释放的纹理/源，native 直接 abort
        // （pthread_mutex_lock on destroyed mutex）。
        videoSender?.let { sender ->
            runCatching { peerConnection.removeTrack(sender) }
        }
        videoSender = null
        boundLocalVideoSink?.let { sink ->
            runCatching { videoTrack?.removeSink(sink) }
        }
        boundLocalVideoSink = null
        runCatching { cameraCapturer?.stopCapture() }
        runCatching { cameraCapturer?.dispose() }
        cameraCapturer = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { videoTrack?.dispose() }
        videoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        if (audioTrack == null) hasLocalTrack = false
    }

    private fun cleanupAudioTrackLocked() {
        audioSender?.let { sender ->
            runCatching { peerConnection.removeTrack(sender) }
        }
        audioSender = null
        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        if (videoTrack == null) hasLocalTrack = false
    }

    // ---- 屏幕帧（打码在编码前） -------------------------------------------

    override fun onFrame(image: Image, timestampNs: Long) {
        val hook = maskingHook
        val source = videoSource
        if (closed.get() || hook == null || source == null) {
            // 无 hook = 屏蔽链路没接通：丢帧，原文不进视频轨（fail-closed）。
            return
        }
        // 档位限帧：超过档位 fps 的帧直接丢（默认 15fps 与旧
        // 名义参数一致；旧实现该参数未真正执行，帧率只受打码
        // 处理速度限制）。留 10% 容差防采集抖动把帧率压到档位下。
        val spec = videoQualitySpec
        val nowNs = System.nanoTime()
        val minIntervalNs = 1_000_000_000L / spec.fps.coerceAtLeast(1)
        if (lastScreenFrameAcceptedAtNs != 0L &&
            nowNs - lastScreenFrameAcceptedAtNs < minIntervalNs * 9 / 10
        ) {
            return
        }
        if (!frameBusy.compareAndSet(false, true)) return // 处理不过来丢帧，不阻塞采集
        lastScreenFrameAcceptedAtNs = nowNs
        val bitmap = try {
            imageToBitmap(image, spec.width)
        } catch (error: Throwable) {
            frameBusy.set(false)
            if (!closed.get()) {
                reportFrameError(L10n.tp(L10n.t("屏幕帧处理失败："), (error.message ?: L10n.t("画面解码失败"))))
            }
            return
        }
        // 前台包名查询在部分机型/权限下会抛错，旧实现在 try 外直接崩采集线程。
        val foregroundPackage = runCatching {
            foregroundPackageProvider?.invoke()
        }.getOrNull()
        scope.launch {
            try {
                val masked = hook.maskFrame(bitmap, foregroundPackage)
                if (masked != null && !closed.get()) {
                    retainLastFrame(masked)
                    pushBitmap(source, masked, timestampNs)
                }
                if (masked != null && masked !== bitmap) masked.recycle()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // 打码失败丢帧，绝不回退发原文。
                if (!closed.get()) {
                    reportFrameError(L10n.tp(L10n.t("屏幕画面处理失败："), (error.message ?: L10n.t("打码失败"))))
                }
            } finally {
                runCatching { bitmap.recycle() }
                frameBusy.set(false)
            }
        }
    }

    override fun onStopped(reason: String?) {
        // 采集停止由上层调 close() 收尾；此处不自动关 PeerConnection，
        // 避免停止回调与信令 session.stop 竞态时重复释放。
    }

    // 静止画面保活：VirtualDisplay 只在画面变化时出帧，共享方
    // 停在静态页时只有首帧；首帧若在连接/关键帧就绪前被丢，
    // 观看端永远黑屏（「卡最后一步」）。保留最近一帧打码图，
    // 无新帧超过 1 秒时以新时间戳重推，直到新帧到达或关闭。
    // 保留图是打码后的副本（原文不保留），关闭时回收。
    @Volatile
    private var lastMaskedFrame: Bitmap? = null

    @Volatile
    private var lastFramePushedAtMs: Long = 0L

    @Volatile
    private var lastFrameRetainedAtMs: Long = 0L

    private fun retainLastFrame(masked: Bitmap) {
        val now = System.currentTimeMillis()
        lastFramePushedAtMs = now
        // 保留副本至多每秒拷一次，避免逐帧大图拷贝拖垮采集。
        if (now - lastFrameRetainedAtMs < 1_000L &&
            lastMaskedFrame != null
        ) {
            return
        }
        lastFrameRetainedAtMs = now
        val copy = runCatching {
            masked.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrNull() ?: return
        synchronized(lock) {
            if (closed.get()) {
                copy.recycle()
                return
            }
            // 旧保留图只摘引用不 recycle：保活协程可能正读
            // 它转 I420，recycle 后读像素抛错/读已释放内存。
            // 摘引用后由 GC 回收，一帧 720 宽图可接受。
            lastMaskedFrame = copy
        }
    }

    /** addScreenVideoTrack 后启动；close 时随 scope 一并取消。 */
    private fun startStaticFrameKeepalive() {
        scope.launch {
            while (!closed.get()) {
                kotlinx.coroutines.delay(500L)
                if (closed.get()) break
                val retained = lastMaskedFrame ?: continue
                if (System.currentTimeMillis() - lastFramePushedAtMs <
                    1_000L
                ) {
                    continue
                }
                if (!frameBusy.compareAndSet(false, true)) continue
                try {
                    val source = synchronized(lock) { videoSource }
                    if (source != null && !closed.get() &&
                        !retained.isRecycled
                    ) {
                        pushBitmap(source, retained, System.nanoTime())
                        lastFramePushedAtMs = System.currentTimeMillis()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    if (!closed.get()) {
                        reportFrameError(
                            L10n.t("屏幕画面发送失败：") +
                                (error.message ?: L10n.t("帧发送失败")),
                        )
                    }
                } finally {
                    frameBusy.set(false)
                }
            }
        }
    }

    private fun pushBitmap(source: VideoSource, bitmap: Bitmap, timestampNs: Long) {
        val width = bitmap.width - (bitmap.width % 2)
        val height = bitmap.height - (bitmap.height % 2)
        if (width <= 0 || height <= 0) return
        val buffer = JavaI420Buffer.allocate(width, height)
        var frame: VideoFrame? = null
        try {
            bitmapToI420(bitmap, buffer)
            frame = VideoFrame(buffer, 0, timestampNs)
            // 交付必须与 close()/清理的 dispose 串行：旧实现只在
            // 打码前查 closed，打码（OCR 最长约 1 秒）期间退出
            // 把 videoSource dispose 后，这里仍往已释放的源推帧，
            // native use-after-free 直接 SIGABRT。锁内复查
            // closed 且源仍是当前源，才交付；否则丢帧。
            synchronized(lock) {
                if (!closed.get() && videoSource === source) {
                    source.capturerObserver.onFrameCaptured(frame)
                }
            }
        } catch (error: Throwable) {
            // frame 已建时由 frame.release() 释放 buffer；未建时才直接释放。
            // 旧实现两边都 release，重复释放 native buffer 可直接崩进程。
            if (frame == null) runCatching { buffer.release() }
            throw error
        } finally {
            runCatching { frame?.release() }
        }
    }

    // ---- SDP / ICE --------------------------------------------------------
    // 全部入口兜底：信令来自网络（可能重复/乱序/损坏），
    // 任一异常只经 onError 明示，绝不抛回 native 回调线程或信令线程崩进程。

    @Volatile
    private var receiveTransceiversAdded = false

    override fun createOffer() {
        createOffer(iceRestart = false)
    }

    /**
     * ICE 断开/失败后的重协商入口（观看端发起）：带 IceRestart
     * 约束重新 createOffer，对方 handleOffer 再 answer。
     * 旧实现 offerCreated 一次性闩 + handleAnswer 见
     * remoteDescriptionSet 直接忽略，ICE 一断就永远停在
     * 「正在建立连接」，只能退出重进。
     */
    fun restartIceOffer() {
        createOffer(iceRestart = true)
    }

    private fun createOffer(iceRestart: Boolean) {
        if (closed.get()) return
        synchronized(lock) {
            if (!iceRestart && offerCreated) return
            if (localOfferPending) return
            offerCreated = true
            localOfferPending = true
        }
        runCatching {
            ensureReceiveTransceivers()
            peerConnection.createOffer(
                sdpObserver(isLocal = true),
                offerConstraints(iceRestart),
            )
        }.onFailure { error ->
            synchronized(lock) {
                offerCreated = false
                localOfferPending = false
            }
            reportError(L10n.tp(L10n.t("建立连接失败："), (error.message ?: L10n.t("创建连接请求失败"))))
        }
    }

    /** 本端 offer 已发出、等 answer 中（ICE 重启 answer 也认它）。 */
    @Volatile
    private var localOfferPending = false

    /**
     * 观看端 offer 必须先建 recvonly 音/视频 transceiver：
     * Unified Plan 下 OfferToReceiveAudio/Video 约束是旧
     * Plan-B 遗留、被 native 忽略；观看端不加本地轨直接
     * createOffer，offer 里只有 DataChannel 的 application
     * m-line，对方 addTrack 后 answer 也加不出 offer 里没有
     * 的音/视频 m-line——连接能建、画面声音永远不通。
     * 已有本地轨（采集端发起）时轨自带 m-line，不重复建。
     * 麦克风会话多一条 recvonly 视频 m-line、屏幕会话多一条
     * recvonly 音频 m-line，对方 answer 为 inactive，无害。
     */
    private fun ensureReceiveTransceivers() {
        if (hasLocalTrack || receiveTransceiversAdded) return
        receiveTransceiversAdded = true
        val init = RtpTransceiver.RtpTransceiverInit(
            RtpTransceiver.RtpTransceiverDirection.RECV_ONLY,
        )
        val videoTransceiver = peerConnection.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
            init,
        ) ?: throw IllegalStateException(L10n.t("视频接收通道创建失败"))
        val audioTransceiver = peerConnection.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
            RtpTransceiver.RtpTransceiverInit(
                RtpTransceiver.RtpTransceiverDirection.RECV_ONLY,
            ),
        ) ?: throw IllegalStateException(L10n.t("音频接收通道创建失败"))
        // 关键修复（黑屏根因之一）：recvonly transceiver 的
        // receiver.track() 在 addTransceiver 时就已存在，
        // 立刻绑定并 addSink 当前渲染器；协商完成后解码帧
        // 直接进渲染器。旧实现丢弃返回值、只等 onAddTrack，
        // 而 offerer 的 track 事件要等 SRD(answer) 且方向
        // 判定通过才触发，任一环节偏差即 ICE connected
        // 却永久黑屏。音频轨先启用不切路由，协商确认
        // receiving 后（onTrack/SRD 扫描）再切扬声器，
        // 避免摄像头会话的 inactive 音频 m-line 误切路由。
        runCatching {
            bindRemoteTrack(
                videoTransceiver.receiver?.track(),
                receivingConfirmed = false,
            )
        }
        runCatching {
            bindRemoteTrack(
                audioTransceiver.receiver?.track(),
                receivingConfirmed = false,
            )
        }
    }

    /**
     * SRD 成功后扫描全部 transceiver 兜底绑定：只绑协商
     * 方向确为接收（RECV_ONLY/SEND_RECV）的轨。覆盖
     * onTrack/onAddTrack 漏触发与 ICE 重启重协商（轨已
     * fired 过、事件不再触发）两种情况。注意
     * getTransceivers() 会 dispose 上次返回的包装，故只
     * 在本次扫描内取 receiver.track()，不保存 transceiver。
     */
    private fun scanTransceiversForRemoteTracks() {
        if (closed.get()) return
        runCatching {
            peerConnection.transceivers?.forEach { transceiver ->
                val direction = runCatching {
                    transceiver.currentDirection
                }.getOrNull()
                if (direction ==
                    RtpTransceiver.RtpTransceiverDirection.RECV_ONLY ||
                    direction ==
                    RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                ) {
                    bindRemoteTrack(
                        transceiver.receiver?.track(),
                        receivingConfirmed = true,
                    )
                }
            }
        }.onFailure { error ->
            CrashLog.note(
                L10n.tp(L10n.t("远端轨扫描失败（靠 onTrack 绑定）："), (error.message)),
            )
        }
    }

    override fun handleOffer(offer: SdpDescription) {
        if (closed.get()) return
        if (offer.sdp.isBlank()) {
            reportError(L10n.t("对方连接请求损坏（内容为空），请让对方重新请求"))
            return
        }
        runCatching {
            peerConnection.setRemoteDescription(
                sdpObserver(isLocal = false, afterSet = {
                    onRemoteDescriptionSet()
                    runCatching {
                        peerConnection.createAnswer(
                            sdpObserver(isLocal = true),
                            offerConstraints(),
                        )
                    }.onFailure { error ->
                        reportError(
                            L10n.tp(L10n.t("回应连接失败："), (error.message ?: L10n.t("创建回应失败"))),
                        )
                    }
                }),
                SessionDescription(SessionDescription.Type.OFFER, offer.sdp),
            )
        }.onFailure { error ->
            reportError(L10n.tp(L10n.t("处理对方连接请求失败："), (error.message ?: L10n.t("内容损坏"))))
        }
    }

    override fun handleAnswer(answer: SdpDescription) {
        if (closed.get()) return
        if (answer.sdp.isBlank()) {
            reportError(L10n.t("对方连接回应损坏（内容为空），请停止后重新请求"))
            return
        }
        // 重复 answer 忽略；但 ICE 重启的新 answer 必须收：
        // 以 localOfferPending 区分（旧实现只看
        // remoteDescriptionSet，重启 answer 被吞、永不恢复）。
        if (remoteDescriptionSet && !localOfferPending) return
        localOfferPending = false
        runCatching {
            peerConnection.setRemoteDescription(
                sdpObserver(isLocal = false, afterSet = { onRemoteDescriptionSet() }),
                SessionDescription(SessionDescription.Type.ANSWER, answer.sdp),
            )
        }.onFailure { error ->
            reportError(L10n.tp(L10n.t("处理对方连接回应失败："), (error.message ?: L10n.t("内容损坏"))))
        }
    }

    override fun addIceCandidate(candidate: IceCandidateData) {
        if (closed.get() || candidate.candidate.isBlank()) return
        synchronized(lock) {
            if (!remoteDescriptionSet) {
                // 远端描述还没设时先排队：直接 addIceCandidate 在部分
                // native 版本会失败丢候选，连接就永远建不起来。
                if (pendingIceCandidates.size < MAX_PENDING_ICE) {
                    pendingIceCandidates.add(candidate)
                }
                return
            }
        }
        applyIceCandidate(candidate)
    }

    private fun onRemoteDescriptionSet() {
        val queued: List<IceCandidateData>
        synchronized(lock) {
            remoteDescriptionSet = true
            queued = pendingIceCandidates.toList()
            pendingIceCandidates.clear()
        }
        // 先绑轨再放 ICE：候选一放媒体就可能到达，
        // sink 必须在此之前接好，否则首帧/关键帧后仍黑屏。
        scanTransceiversForRemoteTracks()
        queued.forEach { applyIceCandidate(it) }
    }

    private fun applyIceCandidate(candidate: IceCandidateData) {
        runCatching {
            peerConnection.addIceCandidate(
                IceCandidate(
                    candidate.sdpMid,
                    candidate.sdpMLineIndex,
                    candidate.candidate,
                ),
            )
        }
        // 单个候选失败不报错刷屏：其余候选仍可建连，全失败会走 ICE failed 状态。
    }

    private fun offerConstraints(
        iceRestart: Boolean = false,
    ): MediaConstraints = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        if (iceRestart) {
            mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
    }

    private fun sdpObserver(
        isLocal: Boolean,
        afterSet: (() -> Unit)? = null,
    ): SdpObserver = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) {
            if (closed.get()) return
            runCatching {
                peerConnection.setLocalDescription(
                    sdpObserver(isLocal = true, afterSet = {
                        runCatching {
                            listener.onLocalDescription(
                                SdpDescription(
                                    description.type.canonicalForm(),
                                    description.description,
                                ),
                            )
                        }
                    }),
                    description,
                )
            }.onFailure { error ->
                reportError(L10n.tp(L10n.t("建立连接失败："), (error.message ?: L10n.t("设置本地连接信息失败"))))
            }
        }

        override fun onSetSuccess() {
            runCatching { afterSet?.invoke() }
                .onFailure { error ->
                    reportError(L10n.tp(L10n.t("建立连接失败："), (error.message ?: L10n.t("连接信息处理失败"))))
                }
        }

        override fun onCreateFailure(error: String) {
            // 创建失败清 pending，否则 ICE 重启被闩死永不重试。
            if (isLocal) localOfferPending = false
            if (!closed.get()) reportError(L10n.tp(L10n.t("建立连接失败（SDP 创建失败）："), (error)))
        }

        override fun onSetFailure(error: String) {
            if (isLocal) localOfferPending = false
            if (!closed.get()) {
                reportError(
                    if (isLocal) {
                        L10n.tp(L10n.t("建立连接失败（本地连接信息被拒）："), (error))
                    } else {
                        L10n.tp(L10n.t("建立连接失败（对方连接信息被拒，请两台手机更新到同一版本后重试）："), (error))
                    },
                )
            }
        }
    }

    // ---- DataChannel -------------------------------------------------------

    override fun sendDataChannelMessage(data: ByteArray): Boolean = runCatching {
        val channel = dataChannel ?: return false
        if (closed.get() || channel.state() != DataChannel.State.OPEN) return false
        channel.send(DataChannel.Buffer(ByteBuffer.wrap(data), false))
    }.getOrDefault(false)

    // ---- Observer / 生命周期 ------------------------------------------------

    private val cameraEventsHandler = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String) {
            if (!closed.get()) {
                reportError(
                    L10n.tp(L10n.t("摄像头出错："), (errorDescription)) +
                        L10n.t("（可能被其他应用占用或权限被收回）"),
                )
            }
        }

        override fun onCameraDisconnected() {
            if (!closed.get()) reportError(L10n.t("摄像头已断开，请停止后重新请求"))
        }

        override fun onCameraFreezed(errorDescription: String) {
            if (!closed.get()) reportError(L10n.tp(L10n.t("摄像头画面冻结："), (errorDescription)))
        }

        override fun onCameraOpening(cameraName: String) = Unit
        override fun onFirstFrameAvailable() = Unit
        override fun onCameraClosed() = Unit
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        restoreAudioRoute()
        runCatching { scope.cancel() }
        // 释放顺序铁律（退出不崩，SM-S918B/Android 16 实测
        // SIGABRT destroyed mutex 的根因区）：
        // 1) 先解绑渲染器、摘字段（锁内，与推帧/换绑串行）；
        // 2) stopCapture 停采集（等相机线程停，锁外防互等）；
        // 3) peerConnection.close() 停编码/解码/ICE 线程；
        // 4) DataChannel close/dispose、peerConnection.dispose()；
        // 5) 最后才 dispose capturer/helper/轨/源——它们被
        //    PeerConnection 的 sender/编码器引用着，旧实现在
        //    pc.close() 之前就 dispose 轨与源，编码线程还在用
        //    已销毁对象，pthread_mutex_lock 直接 abort。
        // 工厂/EGL/ADM 是全进程共享单例（管理器缓存），会话
        // 关闭绝不释放它们，否则其他会话/渲染器脚下抽梯。
        var capturer: CameraVideoCapturer? = null
        var helper: SurfaceTextureHelper? = null
        var channel: DataChannel? = null
        var localVideoTrack: VideoTrack? = null
        var localAudioTrack: AudioTrack? = null
        var localVideoSource: VideoSource? = null
        var localAudioSource: AudioSource? = null
        synchronized(lock) {
            val sink = boundRemoteVideoSink ?: remoteVideoSink
            val remoteTrack = remoteVideoTrack
            if (sink != null && remoteTrack != null) {
                runCatching { remoteTrack.removeSink(sink) }
            }
            val recordingSink =
                boundRemoteRecordingSink ?: remoteVideoRecordingSink
            if (recordingSink != null && remoteTrack != null) {
                runCatching { remoteTrack.removeSink(recordingSink) }
            }
            // 直接写 backing field 语义：此处已手动 removeSink，
            // 再走 setter 会重复解绑；setter 锁内复查 closed
            // 已跳过 native 调用，故安全且只解绑一次。
            remoteVideoSink = null
            boundRemoteVideoSink = null
            remoteVideoRecordingSink = null
            boundRemoteRecordingSink = null
            remoteVideoTrack = null
            remoteAudioTrack = null
            pendingIceCandidates.clear()
            capturer = cameraCapturer
            cameraCapturer = null
            helper = surfaceTextureHelper
            surfaceTextureHelper = null
            channel = dataChannel
            dataChannel = null
            localVideoTrack = videoTrack
            videoTrack = null
            videoSender = null
            localAudioTrack = audioTrack
            audioTrack = null
            audioSender = null
            localVideoSource = videoSource
            videoSource = null
            localAudioSource = audioSource
            audioSource = null
            hasLocalTrack = false
            localOfferPending = false
            // 保留图只摘引用（保活协程可能正读，见 retainLastFrame）。
            lastMaskedFrame = null
        }
        runCatching { capturer?.stopCapture() }
        runCatching { peerConnection.close() }
        runCatching { channel?.close() }
        runCatching { channel?.dispose() }
        runCatching { peerConnection.dispose() }
        runCatching { capturer?.dispose() }
        runCatching { helper?.dispose() }
        runCatching { localVideoTrack?.dispose() }
        runCatching { localAudioTrack?.dispose() }
        runCatching { localVideoSource?.dispose() }
        runCatching { localAudioSource?.dispose() }
    }

    private companion object {
        const val STREAM_ID = "interop-stream"
        const val VIDEO_TRACK_ID = "interop-video"
        const val AUDIO_TRACK_ID = "interop-audio"
        const val MAX_PENDING_ICE = 128
    }
}

/**
 * 信令桥：SDP/ICE ↔ relay WebSocket（InteropSignalingClient）。
 * payload 须由上层先端到端加密再发送——本桥只做 JSON 编解码，
 * [encryptPayload]/[decryptPayload] 由接入层注入既有加密体系，
 * 未注入时原样透传仅限本地联调，正式版禁止明文信令上线。
 */
object WebRtcSignalingBridge {

    fun encodeDescription(description: SdpDescription): String =
        JSONObject()
            .put("type", description.type)
            .put("sdp", description.sdp)
            .toString()

    fun decodeDescription(payloadJson: String): SdpDescription {
        val json = runCatching { JSONObject(payloadJson) }.getOrNull()
            ?: throw IllegalArgumentException(L10n.t("连接信息损坏（不是有效数据）"))
        val type = json.optString("type")
        val sdp = json.optString("sdp")
        require(type.isNotBlank() && sdp.isNotBlank()) { L10n.t("连接信息不完整") }
        return SdpDescription(type, sdp)
    }

    fun encodeIce(candidate: IceCandidateData): String =
        JSONObject()
            .put("sdpMid", candidate.sdpMid ?: JSONObject.NULL)
            .put("sdpMLineIndex", candidate.sdpMLineIndex)
            .put("candidate", candidate.candidate)
            .toString()

    fun decodeIce(payloadJson: String): IceCandidateData {
        val json = runCatching { JSONObject(payloadJson) }.getOrNull()
            ?: throw IllegalArgumentException(L10n.t("连接候选信息损坏"))
        val candidate = json.optString("candidate")
        require(candidate.isNotBlank()) { L10n.t("连接候选信息不完整") }
        return IceCandidateData(
            sdpMid = if (json.isNull("sdpMid")) {
                null
            } else {
                json.optString("sdpMid").ifBlank { null }
            },
            sdpMLineIndex = json.optInt("sdpMLineIndex", 0),
            candidate = candidate,
        )
    }

    /** 把本地 SDP/ICE 回调转发到信令；返回的 Listener 供创建 Peer 时传入。 */
    fun forwardingListener(
        signaling: InteropSignalingClient,
        toDeviceId: String?,
        encryptPayload: (String) -> String = { it },
        onState: (String) -> Unit = {},
        onData: (ByteArray) -> Unit = {},
        onError: (Throwable) -> Unit = {},
    ): ScreenPeer.Listener = object : ScreenPeer.Listener {
        override fun onLocalDescription(description: SdpDescription) {
            runCatching {
                val type = if (description.type == "offer") {
                    InteropMessageType.WEBRTC_OFFER
                } else {
                    InteropMessageType.WEBRTC_ANSWER
                }
                signaling.send(
                    toDeviceId,
                    type,
                    encryptPayload(encodeDescription(description)),
                )
            }.onFailure { onError(it) }
        }

        override fun onIceCandidate(candidate: IceCandidateData) {
            runCatching {
                signaling.send(
                    toDeviceId,
                    InteropMessageType.WEBRTC_ICE,
                    encryptPayload(encodeIce(candidate)),
                )
            }
        }

        override fun onConnectionStateChanged(state: String) {
            runCatching { onState(state) }
        }

        override fun onDataChannelMessage(data: ByteArray) {
            runCatching { onData(data) }
        }

        override fun onError(error: Throwable) {
            runCatching { onError(error) }
        }
    }
}

/**
 * TURN 配置拉取：GET {relayBaseUrl}/turn/config?deviceId=<id>。
 * 凭据为 coturn REST 临时凭据，过期前重新拉取；长期密码绝不写进客户端。
 * relayBaseUrl 必须 https（正式版）；[authToken] 为短期令牌，可空。
 */
object TurnConfigClient {

    // 共享普通 HTTP 客户端（超时齐全）：旧实现自建无超时
    // 配置的 OkHttpClient，TURN 拉取可长时间挂住建连。
    private val httpClient =
        app.paralino.android.interop.billing.BillingHttp.defaultClient()

    suspend fun fetch(
        relayBaseUrl: String,
        deviceId: String,
        authToken: String? = null,
    ): TurnConfigResponse = withContext(Dispatchers.IO) {
        val url = relayBaseUrl.trimEnd('/') +
            "/turn/config?deviceId=" + java.net.URLEncoder.encode(deviceId, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .apply { authToken?.let { header("Authorization", "Bearer $it") } }
            .build()
        httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { L10n.tp(L10n.t("TURN 配置拉取失败: HTTP "), (response.code)) }
            val body = response.body?.string() ?: error(L10n.t("TURN 配置响应为空"))
            parse(body)
        }
    }

    internal fun parse(body: String): TurnConfigResponse {
        val json = JSONObject(body)
        val servers = json.optJSONArray("iceServers") ?: JSONArray()
        val configs = buildList {
            for (i in 0 until servers.length()) {
                val server = servers.optJSONObject(i) ?: continue
                val urls = when (val raw = server.opt("urls")) {
                    is JSONArray -> List(raw.length()) { raw.optString(it) }
                        .filter { it.isNotBlank() }
                    is String -> listOf(raw)
                    else -> emptyList()
                }
                if (urls.isNotEmpty()) {
                    add(
                        IceServerConfig(
                            urls = urls,
                            username = server.optString("username").ifEmpty { null },
                            credential = server.optString("credential").ifEmpty { null },
                        ),
                    )
                }
            }
        }
        return TurnConfigResponse(
            iceServers = configs,
            expiresAt = json.optLong("expiresAt", 0L),
        )
    }
}

// ---- 帧格式转换（Image YUV_420_888 → Bitmap → I420） -----------------------
// 骨架实现以正确性优先（NV21 + JPEG 中转、ARGB 逐像素转 I420），
// 帧率/功耗未优化；真机验证后可换 libyuv/RenderScript 替代路径，
// 但打码 hook 在编码前、失败丢帧的语义不得改变。

private fun imageToBitmap(image: Image, maxWidth: Int = 720): Bitmap {
    // 格式必须分支：ScreenShareService 的 ImageReader 是 RGBA_8888
    // 单平面，旧实现无条件走 YUV 三平面路径 require(planes>=3)，
    // 每一帧都抛「平面数不足」——实时屏幕从来没通过一帧，
    // 还逐帧报错刷屏。RGBA 直接 copyPixelsFromBuffer（处理行填充），
    // YUV_420_888 才走 NV21 中转。
    val raw = if (image.format == android.graphics.PixelFormat.RGBA_8888 ||
        image.planes.size == 1
    ) {
        rgbaImageToBitmap(image)
    } else {
        val nv21 = imageToNv21(image)
        val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        val out = ByteArrayOutputStream()
        yuvImage.compressToJpeg(Rect(0, 0, image.width, image.height), 90, out)
        BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
            ?: error(L10n.t("屏幕帧解码失败"))
    }
    return downscaleForLive(raw, maxWidth)
}

/** RGBA_8888 单平面帧转 Bitmap，处理 rowStride 行尾填充。 */
private fun rgbaImageToBitmap(image: Image): Bitmap {
    val plane = image.planes.firstOrNull()
        ?: error(L10n.t("屏幕帧格式不支持（无图像平面）"))
    require(image.width > 0 && image.height > 0 && plane.pixelStride > 0) {
        L10n.t("屏幕帧尺寸无效")
    }
    val rowPadding = plane.rowStride - plane.pixelStride * image.width
    val paddedWidth = image.width + rowPadding / plane.pixelStride
    val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
    padded.copyPixelsFromBuffer(plane.buffer)
    return if (paddedWidth == image.width) {
        padded
    } else {
        Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            .also { padded.recycle() }
    }
}

/**
 * 实时帧降采样到宽 ≤[maxWidth]（查看端所选档位，默认 720 与
 * 旧行为一致）再打码/编码：全分辨率（如 1080x2400）Bitmap +
 * 打码副本 + I420 逐帧分配，内存压力大、编码器负载高，低端机
 * OOM/native 崩溃风险随之上升；高清/超清档是查看端明确选择
 * 后才放宽。只缩小不放大，高度等比、不裁剪。
 * 缩放发生在打码之前不影响屏蔽语义（打码仍在编码前、失败丢帧）。
 */
private fun downscaleForLive(bitmap: Bitmap, maxWidth: Int = 720): Bitmap {
    if (bitmap.width <= maxWidth) return bitmap
    val scaledHeight = (bitmap.height.toLong() * maxWidth / bitmap.width)
        .toInt().coerceAtLeast(2)
    val scaled = Bitmap.createScaledBitmap(bitmap, maxWidth, scaledHeight, true)
    if (scaled !== bitmap) bitmap.recycle()
    return scaled
}

private fun imageToNv21(image: Image): ByteArray {
    val width = image.width
    val height = image.height
    val ySize = width * height
    val nv21 = ByteArray(ySize + ySize / 2)
    val planes = image.planes
    require(planes.size >= 3) { L10n.t("屏幕帧格式不支持（平面数不足）") }
    require(width > 0 && height > 0) { L10n.t("屏幕帧尺寸无效") }
    // Y 平面
    copyPlane(planes[0], width, height, nv21, 0, 1)
    // VU 交错（NV21 顺序 V,U）
    val uPlane = planes[1]
    val vPlane = planes[2]
    val chromaWidth = width / 2
    val chromaHeight = height / 2
    var offset = ySize
    for (row in 0 until chromaHeight) {
        for (col in 0 until chromaWidth) {
            nv21[offset++] = planeByte(vPlane, col, row)
            nv21[offset++] = planeByte(uPlane, col, row)
        }
    }
    return nv21
}

private fun copyPlane(
    plane: Image.Plane,
    width: Int,
    height: Int,
    dst: ByteArray,
    dstOffset: Int,
    dstPixelStride: Int,
) {
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    var out = dstOffset
    for (row in 0 until height) {
        var pos = row * rowStride
        for (col in 0 until width) {
            dst[out] = buffer.get(pos)
            out += dstPixelStride
            pos += pixelStride
        }
    }
}

private fun planeByte(plane: Image.Plane, col: Int, row: Int): Byte =
    plane.buffer.get(row * plane.rowStride + col * plane.pixelStride)

private fun bitmapToI420(bitmap: Bitmap, buffer: JavaI420Buffer) {
    val width = buffer.width
    val height = buffer.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val dataY = buffer.dataY
    val dataU = buffer.dataU
    val dataV = buffer.dataV
    for (y in 0 until height) {
        for (x in 0 until width) {
            val pixel = pixels[y * width + x]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            // BT.601 limited range
            val yValue = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
            dataY.put(y * buffer.strideY + x, yValue.coerceIn(0, 255).toByte())
            if (x % 2 == 0 && y % 2 == 0) {
                val uValue = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val vValue = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                val chromaIndex = (y / 2) * buffer.strideU + x / 2
                dataU.put(chromaIndex, uValue.coerceIn(0, 255).toByte())
                dataV.put((y / 2) * buffer.strideV + x / 2, vValue.coerceIn(0, 255).toByte())
            }
        }
    }
}

/**
 * 摄像头马赛克遮蔽观察者：主人打开「摄像头画面马赛克遮蔽」
 * 时，采集帧转 I420 后按 16px 方块取样填充（整帧马赛克），
 * 再交付视频源；关闭时原帧直通。处理失败时丢帧，绝不把
 * 原文帧放行（遮蔽开着却漏原图比丢帧严重）。
 */
private class CameraMosaicObserver(
    context: Context,
    private val downstream: CapturerObserver,
) : CapturerObserver {

    private val settingsStore =
        SharedPreferencesMaskingSettingsStore(context.applicationContext)
    @Volatile private var mosaicEnabled = false
    @Volatile private var lastCheckMs = 0L

    override fun onCapturerStarted(success: Boolean) =
        downstream.onCapturerStarted(success)

    override fun onCapturerStopped() = downstream.onCapturerStopped()

    override fun onFrameCaptured(frame: VideoFrame) {
        val now = System.currentTimeMillis()
        if (now - lastCheckMs > 2_000L) {
            lastCheckMs = now
            mosaicEnabled = runCatching {
                settingsStore.load().cameraMosaic
            }.getOrDefault(false)
        }
        if (!mosaicEnabled) {
            downstream.onFrameCaptured(frame)
            return
        }
        val i420 = runCatching { frame.buffer.toI420() }.getOrNull()
            ?: return // 拿不到像素时丢帧，不放行原文
        var outFrame: VideoFrame? = null
        try {
            val width = i420.width - i420.width % 2
            val height = i420.height - i420.height % 2
            if (width < 16 || height < 16) return
            val buffer = JavaI420Buffer.allocate(width, height)
            mosaicPlane(i420.dataY, i420.strideY, buffer.dataY, buffer.strideY, width, height, BLOCK)
            mosaicPlane(
                i420.dataU, i420.strideU, buffer.dataU, buffer.strideU,
                width / 2, height / 2, BLOCK / 2,
            )
            mosaicPlane(
                i420.dataV, i420.strideV, buffer.dataV, buffer.strideV,
                width / 2, height / 2, BLOCK / 2,
            )
            outFrame = VideoFrame(buffer, frame.rotation, frame.timestampNs)
            downstream.onFrameCaptured(outFrame)
        } catch (error: Throwable) {
            // 马赛克失败丢帧，不放行原文。
        } finally {
            runCatching { outFrame?.release() }
            runCatching { i420.release() }
        }
    }

    /** 单平面马赛克：每 block×block 方块填左上角采样值。 */
    private fun mosaicPlane(
        src: java.nio.ByteBuffer,
        srcStride: Int,
        dest: java.nio.ByteBuffer,
        destStride: Int,
        width: Int,
        height: Int,
        block: Int,
    ) {
        val srcView = src.duplicate()
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val value = srcView.get(y * srcStride + x)
                val maxY = minOf(y + block, height)
                val maxX = minOf(x + block, width)
                for (yy in y until maxY) {
                    val rowStart = yy * destStride
                    for (xx in x until maxX) {
                        dest.put(rowStart + xx, value)
                    }
                }
                x += block
            }
            y += block
        }
    }

    private companion object {
        const val BLOCK = 16
    }
}
