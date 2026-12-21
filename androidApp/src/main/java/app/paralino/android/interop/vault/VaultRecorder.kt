package app.paralino.android.interop.vault

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import app.paralino.android.interop.masking.MaskSource
import app.paralino.android.interop.masking.MaskingGate
import app.paralino.android.interop.masking.MaskingSettings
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
 * - 真实编码（阶段44-3 已补接屏幕/摄像头画面）：观看端远端轨帧经
 *   [RemoteVideoVaultRecorder] 编 H.264 MP4 入库，声音旁路合并（见 RemoteAudioVaultRecorder）；
 *   本文件接口/占位实现保留作契约与录音占位——麦克风录音（M4A）仍
 *   未接通，占位 start() 抛 UnsupportedOperationException，
 *   不假装录制、不生成空文件冒充产物。
 * - 屏蔽在源头（第五阶段）：屏幕录制每一帧在进编码器前必须经 MaskingGate
 *   打码（[MaskSource.SCREEN_RECORD]，见 [maskScreenRecordingFrame]）；
 *   原文帧不编码、不落盘、不进日志。屏蔽启用而 gate 未注入/打码失败时
 *   丢帧或拒绝开始录制（fail-closed），绝不录原文。
 *   保存库只接收打码后编码的字节：FileVaultRepository.save() 面对的是
 *   已编码的 opaque ByteArray，无法在该层打码，故打码必须在编码前完成，
 *   保存路径不做二次处理（缩略图同理，生成方先打码再编码传入）。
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

    /**
     * 帧打码门（A 组 masking/ 实现），真实编码实现注入。
     * 默认 null：屏蔽启用（默认）时真实实现必须拒绝 start() 或逐帧丢弃，
     * 不得在无打码情况下录制原文；占位实现 start() 本就抛异常，不受影响。
     */
    val maskingGate: MaskingGate? get() = null

    /** 屏蔽设置读取；默认按 [MaskingSettings] 默认值（启用、fail-closed）。 */
    val maskingSettingsProvider: (() -> MaskingSettings)? get() = null
}

/**
 * 屏幕录制单帧打码（编码前调用）：返回可进编码器的打码后 Bitmap，
 * 返回 null 表示丢弃该帧（fail-closed），调用方不得改录原帧。
 *
 * - 屏蔽关闭（主人设置 enabled=false）：原样返回 [bitmap]。
 * - 屏蔽启用而 [gate] 为 null 或打码抛异常：返回 null 丢帧；
 *   连续丢帧时录制层应暂停并提示「屏蔽不可用」，不要静默录出黑屏文件冒充正常。
 * - 敏感 App / OCR 不确定：gate 返回整帧占位图，录占位图保持时间轴连续。
 * - 节流同实时路径：OCR 判断至多每 300ms 一次、区间复用、前台包名变化
 *   立即重判（见 screen/ScreenMaskingPolicy）；本函数只做单帧决策，
 *   节流状态由录制管线持有。
 * - 返回图可能与 [bitmap] 相同或为新图；编码后调用方回收返回图，
 *   且返回图 !== [bitmap] 时回收原文图。原文不落盘、不进日志。
 */
suspend fun maskScreenRecordingFrame(
    bitmap: Bitmap,
    gate: MaskingGate?,
    settings: MaskingSettings,
    foregroundPackage: String?,
): Bitmap? {
    if (!settings.enabled) return bitmap
    val activeGate = gate ?: return null
    return try {
        activeGate.process(bitmap, MaskSource.SCREEN_RECORD, foregroundPackage).bitmap
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }
}

/**
 * 摄像头录制：前置/后置画面编码为 MP4；朝向须与票据 scope 一致，切换朝向须重新确认。
 *
 * 诚实边界（阶段44-5）：摄像头画面不做 OCR 打码（拍到纸面证件/另一块
 * 屏幕也一样，理由见 masking/MASKING.md 摄像头一节）。真实录制接入时
 * 不得宣称录像已打码；保存同意文案须明示摄像头录像为原文保存。
 * 当前只有占位实现，start() 抛异常，不产生任何录像文件。
 */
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
            L10n.tp((kindLabelZh), L10n.t(" 录制编码尚未接入（待 WebRTC/MediaCodec），不能开始录制")),
        )
    }

    override fun stop(): File? = null
}

/** 屏幕录制占位实现，见 [PlaceholderSessionRecorder]。 */
class PlaceholderScreenRecorder : PlaceholderSessionRecorder(L10n.t("屏幕")), ScreenRecorder

/** 摄像头录制占位实现，见 [PlaceholderSessionRecorder]。 */
class PlaceholderCameraRecorder : PlaceholderSessionRecorder(L10n.t("摄像头")), CameraRecorder

/** 录音占位实现，见 [PlaceholderSessionRecorder]。 */
class PlaceholderAudioRecorder : PlaceholderSessionRecorder(L10n.t("音频")), AudioRecorder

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
