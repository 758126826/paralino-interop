package app.paralino.android.interop.vault

import java.io.File
import kotlinx.serialization.Serializable

/**
 * 会话录制接口（第三阶段骨架）：把已获同意保存的实时会话录成本地文件，
 * 再经 VaultRepository.save() 加密入保存库。
 *
 * 铁律：
 * - 录制只能发生在对方已在确认弹窗中明示同意保存（saveAllowed=true）、
 *   会话处于 ACTIVE 且双方常驻提示可见期间；任一方停止会话必须立即 stop()。
 * - 本接口不做同意校验（契约只传 output 文件），校验责任在调用方（UI/会话层）：
 *   启动录制前核对票据与 saveAllowed，保存入库存时 VaultRepository 再强制复核一次，
 *   双重门禁。未获同意的会话禁止调用 start()，只能实时查看。
 * - 录制产物先写应用私有目录的临时文件，save() 成功后调用方删除临时明文文件，
 *   不得把明文录制文件留在共享存储。
 * - 真实编码随 WebRTC/MediaCodec 接入：屏幕/摄像头为 MP4（H.264 视频 + AAC 音频），
 *   录音为 M4A（AAC）。当前只有占位实现，调用即抛 UnsupportedOperationException，
 *   不假装录制、不生成空文件冒充产物。
 */
interface SessionRecorder {
    /** 是否正在录制。占位实现恒为 false。 */
    val isRecording: Boolean

    /**
     * 开始录制到 [output]（应用私有目录临时文件，扩展名与容器一致）。
     * 调用前置条件见类注释；重复 start 应抛 IllegalStateException。
     */
    fun start(output: File)

    /** 停止录制，返回产物文件；未在录制或无产物返回 null。 */
    fun stop(): File?
}

/** 屏幕录制：MediaProjection 画面（+ 可选系统/麦克风音频）编码为 MP4。 */
interface ScreenRecorder : SessionRecorder {
    /** 产物容器说明：MP4 / H.264 + AAC。 */
    val containerDescription: String get() = "MP4 (H.264 + AAC)"
}

/** 摄像头录制：前置/后置画面编码为 MP4；朝向须与票据 scope 一致，切换朝向须重新确认。 */
interface CameraRecorder : SessionRecorder {
    /** 产物容器说明：MP4 / H.264 + AAC。 */
    val containerDescription: String get() = "MP4 (H.264 + AAC)"
}

/** 麦克风录音：编码为 M4A / AAC。 */
interface AudioRecorder : SessionRecorder {
    /** 产物容器说明：M4A (AAC)。 */
    val containerDescription: String get() = "M4A (AAC)"
}

/**
 * 占位实现基类：真实编码（WebRTC 轨落盘 / MediaCodec 编码管线）未接入前，
 * start() 直接抛 UnsupportedOperationException，UI 据此隐藏或禁用录制入口，
 * 不生成空文件、不假装在录。接入时以真实实现替换并注入，接口不变。
 */
abstract class PlaceholderSessionRecorder(
    private val kindLabelZh: String,
) : SessionRecorder {

    override val isRecording: Boolean = false

    override fun start(output: File) {
        throw UnsupportedOperationException(
            "$kindLabelZh 录制编码尚未接入（待 WebRTC/MediaCodec），不能开始录制",
        )
    }

    override fun stop(): File? = null
}

/** 屏幕录制占位实现，见 [PlaceholderSessionRecorder]。 */
class PlaceholderScreenRecorder : PlaceholderSessionRecorder("屏幕"), ScreenRecorder

/** 摄像头录制占位实现，见 [PlaceholderSessionRecorder]。 */
class PlaceholderCameraRecorder : PlaceholderSessionRecorder("摄像头"), CameraRecorder

/** 录音占位实现，见 [PlaceholderSessionRecorder]。 */
class PlaceholderAudioRecorder : PlaceholderSessionRecorder("音频"), AudioRecorder

/**
 * 录制状态（UI 状态条/录制指示用）。
 * [enabled] 表示本次会话对方已同意保存且录制已开启；[startedAt] 为开始时刻 epoch 毫秒。
 * enabled=true 时双方界面都必须有可见录制指示，与共享常驻提示并列。
 */
@Serializable
data class RecordingState(
    val enabled: Boolean = false,
    val startedAt: Long? = null,
)

/**
 * 快照类保存策略（定位快照、相册原图等非录制保存）。
 *
 * - [MANUAL_CONFIRM]：每次保存前都要在本机再确认一次（默认，最保守）。
 * - [AUTO_IF_ALLOWED]：对方已在确认弹窗中明示同意保存（saveAllowed=true）时
 *   可自动保存，不再逐次弹窗；对方未同意时仍然禁止保存，策略不能越过 saveAllowed 门禁。
 */
@Serializable
enum class SavePolicy {
    MANUAL_CONFIRM,
    AUTO_IF_ALLOWED,
}

/**
 * 保存相关用户设置。默认全部手动确认；自动保存只能在对方明示同意的前提下生效。
 * 持久化由上层设置存储负责（本模型可直接序列化）。
 */
@Serializable
data class VaultSaveSettings(
    val locationPolicy: SavePolicy = SavePolicy.MANUAL_CONFIRM,
    val albumPolicy: SavePolicy = SavePolicy.MANUAL_CONFIRM,
    val retention: RetentionPolicy = RetentionPolicy(),
)
