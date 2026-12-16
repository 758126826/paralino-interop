package app.paralino.android.interop.audio

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import app.paralino.android.interop.audit.AuditLog
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.model.ConsentGrant
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.model.GrantVerifier
import java.util.UUID

/**
 * 麦克风实时共享发起控制器（被共享方一侧，即麦克风所在设备）。
 *
 * 铁律（全部互通确认，禁止绕过）：
 * - 每次会话都必须有对方明确同意：本机弹窗展示请求方/理由，用户点同意后
 *   签发短期 MIC_LIVE 票据；摄像头票据不能顶替麦克风票据，反之亦然。
 * - 系统 RECORD_AUDIO 权限必须已授予；未授予时由 UI 层走系统权限弹窗申请，
 *   本类只检查、不代申请。共享期间系统麦克风指示器由系统显示，本模块不做任何干预。
 * - 共享期间常驻通知可见且带停止/静音按钮（MicShareService；与摄像头同会话时
 *   走 CameraShareService 的 camera|microphone 类型），双方随时可停，
 *   开始/静音切换/停止/拒绝都写审计，双方各存一份。
 *
 * 两种运行形态：
 * - 纯麦克风会话：本类 [start] 启动 MicShareService（microphone 类型前台服务）。
 * - 摄像头+麦克风同会话：CameraShareController.start(includeMicrophone = true)
 *   负责前台服务，本类只做 MIC_LIVE 票据/权限校验与静音/效果控制，
 *   调用 [attachToCameraSession] 登记状态，不要再启动第二个前台服务。
 *
 * 权限申请的 UI 接法与 CameraShareController 相同（RequestPermission 契约，
 * 权限名用 [REQUIRED_PERMISSION]）；拒绝时记审计 REJECTED 并通知对方。
 */
class MicShareController(
    context: Context,
    private val auditLog: AuditLog,
    /** 票据签名校验；接入加密层后必须注入，未注入时仅做时间窗/范围检查（骨架阶段）。 */
    private val grantVerifier: GrantVerifier? = null,
    private val onStateChanged: (state: MicShareState, peerDeviceId: String?) -> Unit = { _, _ -> },
) {
    private val appContext: Context = context.applicationContext

    @Volatile
    var state: MicShareState = MicShareState.IDLE
        private set

    @Volatile
    var isMuted: Boolean = false
        private set

    /** 回声消除开关的期望状态；设备不支持时保持 false 并在 UI 上禁用该开关。 */
    @Volatile
    var echoCancelerEnabled: Boolean = false
        private set

    /** 降噪开关的期望状态；设备不支持时保持 false 并在 UI 上禁用该开关。 */
    @Volatile
    var noiseSuppressorEnabled: Boolean = false
        private set

    @Volatile
    private var peerDeviceId: String? = null

    @Volatile
    private var activeGrant: ConsentGrant? = null

    /** true 表示本会话挂在 CameraShareService 上，停止时不单独停 MicShareService。 */
    @Volatile
    private var attachedToCameraSession: Boolean = false

    val isSharing: Boolean
        get() = state == MicShareState.ACTIVE

    /**
     * 启动纯麦克风共享。[grant] 必须是本次会话对方同意后签发的 MIC_LIVE 票据。
     * 成功后启动 MicShareService（常驻通知+停止/静音按钮），再由服务启动采集。
     */
    fun start(peerDeviceId: String, grant: ConsentGrant): Result<Unit> {
        val check = validateGrantAndPermission(peerDeviceId, grant)
        if (check.isFailure) return check
        if (!MicShareService.start(appContext, peerDeviceId)) {
            audit(peerDeviceId, AuditAction.REJECTED, L10n.t("麦克风共享服务启动被系统拒绝，未开始共享"))
            return Result.failure(
                IllegalStateException(
                    L10n.t("麦克风共享启动被系统拒绝（请保持应用在前台、") +
                        L10n.t("确认麦克风权限已允许后重新请求）"),
                ),
            )
        }
        registerSession(peerDeviceId, grant, attachedToCamera = false)
        audit(peerDeviceId, AuditAction.STARTED, L10n.t("开始共享麦克风"))
        runCatching { onStateChanged(state, peerDeviceId) }
        return Result.success(Unit)
    }

    /**
     * 登记「摄像头+麦克风同会话」：前台服务由 CameraShareController 负责，
     * 本类只校验 MIC_LIVE 票据与 RECORD_AUDIO 权限并管理静音/效果/审计。
     * 调用顺序：先本方法校验通过，再 CameraShareController.start(includeMicrophone = true)；
     * 任一步失败都不要开始采集。
     */
    fun attachToCameraSession(peerDeviceId: String, grant: ConsentGrant): Result<Unit> {
        val check = validateGrantAndPermission(peerDeviceId, grant)
        if (check.isFailure) return check
        registerSession(peerDeviceId, grant, attachedToCamera = true)
        audit(peerDeviceId, AuditAction.STARTED, L10n.t("开始共享麦克风（与摄像头同会话）"))
        runCatching { onStateChanged(state, peerDeviceId) }
        return Result.success(Unit)
    }

    private fun validateGrantAndPermission(
        peerDeviceId: String,
        grant: ConsentGrant,
    ): Result<Unit> {
        if (isSharing) {
            return Result.failure(IllegalStateException(L10n.t("麦克风共享已在进行中，先停止再重新开始")))
        }
        val now = System.currentTimeMillis()
        if (!grant.isValidAt(now, expectedScope = ConsentScope.MIC_LIVE)) {
            audit(peerDeviceId, AuditAction.REJECTED, L10n.t("票据无效或已过期，未启动麦克风"))
            return Result.failure(SecurityException(L10n.t("授权票据无效或已过期")))
        }
        val verifier = grantVerifier
        if (verifier != null &&
            !runCatching { verifier.verify(grant) }.getOrDefault(false)
        ) {
            audit(peerDeviceId, AuditAction.REJECTED, L10n.t("票据签名校验失败，未启动麦克风"))
            return Result.failure(SecurityException(L10n.t("授权票据签名校验失败")))
        }
        if (!hasRecordAudioPermission(appContext)) {
            audit(peerDeviceId, AuditAction.REJECTED, L10n.t("未授予 RECORD_AUDIO 权限，未启动麦克风"))
            return Result.failure(SecurityException(L10n.t("未授予 RECORD_AUDIO 权限")))
        }
        return Result.success(Unit)
    }

    private fun registerSession(peerDeviceId: String, grant: ConsentGrant, attachedToCamera: Boolean) {
        this.peerDeviceId = peerDeviceId
        this.activeGrant = grant
        this.attachedToCameraSession = attachedToCamera
        this.isMuted = false
        this.state = MicShareState.ACTIVE
    }

    /**
     * 静音/取消静音。静音后对方听不到声音，但会话与常驻通知保持；
     * 上层须经信令把静音状态同步给对方 UI。每次切换都记审计。
     */
    fun setMuted(muted: Boolean) {
        if (!isSharing || muted == isMuted) return
        isMuted = muted
        runCatching { MicShareRuntime.audioSource?.setMuted(muted) }
        if (!attachedToCameraSession) {
            runCatching { MicShareService.setMuted(appContext, muted) }
        }
        peerDeviceId?.let { peer ->
            // TODO(模型扩展)：AuditAction 暂无 MUTED/UNMUTED，先用 VIEWED + detail 承载，
            // 模型任务新增枚举后改用专用动作，避免审计语义混淆。
            audit(peer, AuditAction.VIEWED, if (muted) L10n.t("麦克风已静音") else L10n.t("麦克风已取消静音"))
        }
        runCatching { onStateChanged(state, peerDeviceId) }
    }

    /**
     * 回声消除开关。设备不支持（[isEchoCancelerAvailable] 为 false）时返回 false
     * 且不改变状态，UI 应禁用该开关并说明原因，不要假装已开启。
     */
    fun setEchoCancelerEnabled(enabled: Boolean): Boolean {
        if (enabled && !isEchoCancelerAvailable()) return false
        echoCancelerEnabled = enabled
        runCatching { MicShareRuntime.audioSource?.setEchoCancelerEnabled(enabled) }
        return true
    }

    /** 降噪开关，约定同 [setEchoCancelerEnabled]。 */
    fun setNoiseSuppressorEnabled(enabled: Boolean): Boolean {
        if (enabled && !isNoiseSuppressorAvailable()) return false
        noiseSuppressorEnabled = enabled
        runCatching { MicShareRuntime.audioSource?.setNoiseSuppressorEnabled(enabled) }
        return true
    }

    /**
     * 停止共享。停止路径：应用内按钮、常驻通知停止按钮（经 MicShareRuntime 回调到上层后
     * 调用本方法或直接停服务）、对方 session.stop、票据过期、权限被收回。
     * 挂在摄像头会话时只结束麦克风部分并记审计，前台服务由摄像头侧停止；
     * 若摄像头会话仍在继续，上层须同步更新其通知文案去掉「含麦克风」。
     * 重复调用无副作用；无论服务是否还在，都写审计 STOPPED。
     */
    fun stop(reason: String = L10n.t("用户停止")) {
        val peer = peerDeviceId
        runCatching { MicShareRuntime.audioSource?.stop() }
        if (!attachedToCameraSession) {
            runCatching { MicShareService.stop(appContext) }
        }
        if (state == MicShareState.ACTIVE && peer != null) {
            audit(peer, AuditAction.STOPPED, L10n.tp(L10n.t("停止共享麦克风："), (reason)))
        }
        state = MicShareState.IDLE
        isMuted = false
        peerDeviceId = null
        activeGrant = null
        attachedToCameraSession = false
        runCatching { onStateChanged(state, peer) }
    }

    /**
     * 票据是否仍有效；上层应定时调用（或按 grant.expiresAt 设定时器），
     * 过期立即 [stop]，不要等对方发 session.stop。
     */
    fun isGrantStillValid(now: Long = System.currentTimeMillis()): Boolean {
        val grant = activeGrant ?: return false
        return grant.isValidAt(now, expectedScope = ConsentScope.MIC_LIVE)
    }

    private fun audit(peerDeviceId: String, action: AuditAction, detail: String) {
        runCatching {
            auditLog.append(
                AuditEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = System.currentTimeMillis(),
                    peerDeviceId = peerDeviceId,
                    scope = ConsentScope.MIC_LIVE,
                    action = action,
                    detail = detail,
                ),
            )
        }
    }

    companion object {
        /** UI 层申请权限时用的契约权限名。 */
        const val REQUIRED_PERMISSION: String = Manifest.permission.RECORD_AUDIO

        fun hasRecordAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        /**
         * 系统回声消除（AcousticEchoCanceler）是否可用。
         * 注意：走 org.webrtc 路线时优先用 WebRTC 内置处理，不要与系统效果叠加；
         * 本检查主要供 AudioRecord 路线与 UI 开关可用性判断。
         */
        fun isEchoCancelerAvailable(): Boolean =
            runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)

        /** 系统降噪（NoiseSuppressor）是否可用，约定同 [isEchoCancelerAvailable]。 */
        fun isNoiseSuppressorAvailable(): Boolean =
            runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)
    }
}

/** 麦克风共享会话状态（本机视角）；静音是会话内的子状态，见 MicShareController.isMuted。 */
enum class MicShareState {
    IDLE,
    ACTIVE,
}
