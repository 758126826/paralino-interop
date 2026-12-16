package app.paralino.android.interop.audio

import app.paralino.android.utils.L10n

/**
 * 麦克风音频源接口层（仅抽象，未接真实采集）。
 *
 * TODO(接入时，二选一，不要同时引入两套)：
 * 1. org.webrtc 路线（与 webrtc/WebRtcPeer.kt 同一依赖，推荐）：
 *    引入 org.webrtc:google-webrtc 后，用 JavaAudioDeviceModule 采集、
 *    PeerConnectionFactory.createAudioSource/createAudioTrack 进 WebRTC 音频轨；
 *    回声消除/降噪优先用 WebRTC 内置处理（AudioProcessing），
 *    与系统 AcousticEchoCanceler/NoiseSuppressor 不要叠加开启以免互相干扰。
 *    静音用 AudioTrack.setEnabled(false) 或上层停止送帧实现。
 * 2. AudioRecord 路线（无 WebRTC 时的兜底）：
 *    android.media.AudioRecord（VOICE_COMMUNICATION 音源）读 PCM16，
 *    在其 audioSessionId 上挂 AcousticEchoCanceler / NoiseSuppressor / AutomaticGainControl，
 *    编码（Opus 等）后经 DataChannel 或自有通道发送；本骨架不引入编解码依赖。
 *
 * 两条路线都受系统 RECORD_AUDIO 权限与系统麦克风指示器约束，接入时不得做任何绕过处理。
 * 在真实实现接入前，[PlaceholderAudioSource] 明确抛错，不假装已实现。
 */

/** 采集参数。采样率/声道由上层按编解码与设备能力决定，默认值仅为骨架占位。 */
data class AudioCaptureConfig(
    val sampleRateHz: Int = 48_000,
    val channelCount: Int = 1,
    /** 每帧时长（毫秒），WebRTC 常用 10ms。 */
    val frameDurationMs: Int = 10,
)

/**
 * 音频帧接收接口：采集实现把 PCM16 帧交给 WebRTC/编码层。
 *
 * 约定：
 * - [onAudioFrame] 在采集线程同步调用，[pcm16] 为小端 PCM16 字节，
 *   实现必须在返回前完成拷贝/编码，不得持有 [pcm16] 引用跨线程复用。
 * - 静音期间采集实现应送全零帧或停止回调（由实现决定），但绝不能把真实声音送出；
 *   静音状态必须让对方 UI 可见（经信令同步），不要让对方误以为是网络问题。
 * - 帧数据只能送往已授权会话，不得落盘或转发给第三方。
 */
interface AudioFrameSink {
    fun onAudioFrame(pcm16: ByteArray, sampleRateHz: Int, channelCount: Int, timestampNs: Long)

    /** 采集停止（用户点停止、权限被收回、服务销毁）时回调。 */
    fun onStopped(reason: String?)

    /** 采集出错（麦克风被占用、硬件错误等）时回调，上层应结束会话并记审计。 */
    fun onError(error: Throwable)
}

/**
 * 一次麦克风共享的音频源。生命周期：start →（setMuted / 效果开关）→ stop。
 * 任一方停止共享、票据过期、权限被收回时都必须调用 [stop]。
 */
interface AudioSource {

    val isRunning: Boolean

    /** 当前是否静音；未启动时为 false。 */
    val isMuted: Boolean

    /**
     * 开始采集。调用前上层必须已完成：对方本次会话明确同意（MIC_LIVE 票据校验通过）、
     * 系统 RECORD_AUDIO 权限已授予、microphone 类型前台服务已启动
     * （MicShareService，或带麦克风的 CameraShareService）。
     * 本接口的实现不得自行绕过上述任一步。
     */
    fun start(config: AudioCaptureConfig, sink: AudioFrameSink)

    /** 静音/取消静音。静音不等于停止会话：常驻通知与系统指示器保持，审计由 Controller 记录。 */
    fun setMuted(muted: Boolean)

    /**
     * 回声消除开关。设备不支持时（见 MicShareController.isEchoCancelerAvailable）
     * 实现应忽略或经 [AudioFrameSink.onError] 报告，不得假装已开启。
     */
    fun setEchoCancelerEnabled(enabled: Boolean)

    /** 降噪开关，约定同 [setEchoCancelerEnabled]。 */
    fun setNoiseSuppressorEnabled(enabled: Boolean)

    /** 停止采集并释放麦克风；重复调用应无副作用。 */
    fun stop()
}

/**
 * 占位实现：org.webrtc/AudioRecord 未接入前使用，start 明确失败，
 * 避免上层误以为麦克风共享已可用。stop/静音/效果开关为空操作，保证停止路径永远可走。
 */
class PlaceholderAudioSource : AudioSource {
    override val isRunning: Boolean = false
    override val isMuted: Boolean = false

    override fun start(config: AudioCaptureConfig, sink: AudioFrameSink): Unit =
        throw NotImplementedError(
            L10n.t("麦克风采集未接入：需先引入 org.webrtc:google-webrtc（JavaAudioDeviceModule）") +
                L10n.t("或用 AudioRecord 实现 AudioSource，见本文件 TODO 与 INTEGRATION.md"),
        )

    override fun setMuted(muted: Boolean) = Unit
    override fun setEchoCancelerEnabled(enabled: Boolean) = Unit
    override fun setNoiseSuppressorEnabled(enabled: Boolean) = Unit
    override fun stop() = Unit
}
