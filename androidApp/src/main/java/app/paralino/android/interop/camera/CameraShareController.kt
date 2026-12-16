package app.paralino.android.interop.camera

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import app.paralino.android.interop.audit.AuditLog
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.model.ConsentGrant
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.model.GrantVerifier
import java.util.UUID

/**
 * 摄像头共享发起控制器（被共享方一侧，即摄像头所在设备）。
 *
 * 铁律（全部互通确认，禁止绕过）：
 * - 每次会话都必须有对方明确同意：本机弹窗展示请求方/朝向/理由，用户点同意后
 *   签发短期票据（CAMERA_FRONT 或 CAMERA_BACK，二者独立），无票据或票据过期绝不启动。
 * - 系统 CAMERA 权限必须已授予；未授予时由 UI 层走系统权限弹窗申请，
 *   本类只检查、不代申请，更不做任何绕过。共享期间系统摄像头指示器由系统显示，
 *   本模块不做任何干预。
 * - 共享期间常驻通知可见且带停止按钮（CameraShareService），双方随时可停，
 *   开始/切换/停止/拒绝都写审计，双方各存一份。
 *
 * 时序（必须按此顺序，任一步失败都停止并记审计）：
 * 1. 收到对方 ConsentRequest(CAMERA_FRONT/CAMERA_BACK)，本机弹窗，用户点同意；
 * 2. 本机签发 ConsentGrant 并经信令回传（上层负责）；
 * 3. 检查 CAMERA 权限（[hasCameraPermission]），未授予则 UI 申请或放弃并记 REJECTED；
 * 4. 调用 [start]：校验票据 → 启动 CameraShareService（前台服务+常驻通知）；
 * 5. 停止：通知按钮 / 应用内 [stop] / 对方 session.stop / 票据过期，任一触发都停。
 *
 * 权限申请的 UI 接法（与 ScreenShareController 相同风格）：
 * Compose 用 rememberLauncherForActivityResult(RequestPermission())，
 * Activity/Fragment 用 registerForActivityResult(RequestPermission())，
 * 契约权限名用 [REQUIRED_PERMISSION]。拒绝时记审计 REJECTED 并通知对方，
 * 不得反复弹窗骚扰用户。
 */
class CameraShareController(
    context: Context,
    private val auditLog: AuditLog,
    /** 票据签名校验；接入加密层后必须注入，未注入时仅做时间窗/范围检查（骨架阶段）。 */
    private val grantVerifier: GrantVerifier? = null,
    private val onStateChanged: (state: CameraShareState, peerDeviceId: String?) -> Unit = { _, _ -> },
) {
    private val appContext: Context = context.applicationContext

    @Volatile
    var state: CameraShareState = CameraShareState.IDLE
        private set

    @Volatile
    var currentFacing: CameraFacing? = null
        private set

    @Volatile
    private var peerDeviceId: String? = null

    @Volatile
    private var activeGrant: ConsentGrant? = null

    val isSharing: Boolean
        get() = state == CameraShareState.ACTIVE

    /**
     * 启动摄像头共享。[grant] 必须是本次会话对方同意后签发的票据，
     * 且 scope 与 [facing] 对应（前置票据不能开后置，反之亦然）。
     * [includeMicrophone] 为 true 时同会话带麦克风（需另有 MIC_LIVE 票据，
     * 由 audio/MicShareController 单独校验；本类只负责把前台服务类型带上 microphone，
     * 并额外检查 RECORD_AUDIO 权限已授予）。
     */
    fun start(
        peerDeviceId: String,
        facing: CameraFacing,
        grant: ConsentGrant,
        includeMicrophone: Boolean = false,
    ): Result<Unit> {
        if (isSharing) {
            return Result.failure(IllegalStateException(L10n.t("摄像头共享已在进行中，先停止再重新开始")))
        }
        val now = System.currentTimeMillis()
        if (!grant.isValidAt(now, expectedScope = facing.consentScope)) {
            audit(peerDeviceId, facing.consentScope, AuditAction.REJECTED, L10n.tp(L10n.t("票据无效或已过期，未启动"), (facing.displayName)))
            return Result.failure(SecurityException(L10n.t("授权票据无效或已过期")))
        }
        val verifier = grantVerifier
        if (verifier != null &&
            !runCatching { verifier.verify(grant) }.getOrDefault(false)
        ) {
            audit(peerDeviceId, facing.consentScope, AuditAction.REJECTED, L10n.tp(L10n.t("票据签名校验失败，未启动"), (facing.displayName)))
            return Result.failure(SecurityException(L10n.t("授权票据签名校验失败")))
        }
        if (!hasCameraPermission(appContext)) {
            audit(peerDeviceId, facing.consentScope, AuditAction.REJECTED, L10n.tp(L10n.t("未授予 CAMERA 权限，未启动"), (facing.displayName)))
            return Result.failure(SecurityException(L10n.t("未授予 CAMERA 权限")))
        }
        if (includeMicrophone && !hasRecordAudioPermission(appContext)) {
            audit(peerDeviceId, facing.consentScope, AuditAction.REJECTED, L10n.t("未授予 RECORD_AUDIO 权限，未启动带麦克风的摄像头共享"))
            return Result.failure(SecurityException(L10n.t("未授予 RECORD_AUDIO 权限")))
        }

        // 先启动前台服务（常驻通知）再开始采集，顺序与 ScreenShareService 一致：
        // API 34+ 要求 camera/microphone 类型前台服务在采集前已进入前台。
        // 服务启动被系统拒绝（后台限制等）转失败结果明示，
        // 旧实现异常直接抛回同意/权限回调协程闪退，且状态已置 ACTIVE 卡死。
        val serviceStarted = CameraShareService.start(
            appContext,
            peerDeviceId,
            facing,
            includeMicrophone,
        )
        if (!serviceStarted) {
            audit(
                peerDeviceId,
                facing.consentScope,
                AuditAction.REJECTED,
                L10n.t("摄像头共享服务启动被系统拒绝，未开始共享"),
            )
            return Result.failure(
                IllegalStateException(
                    L10n.t("摄像头共享启动被系统拒绝（请保持应用在前台、") +
                        L10n.t("确认摄像头权限已允许后重新请求）"),
                ),
            )
        }
        this.peerDeviceId = peerDeviceId
        this.currentFacing = facing
        this.activeGrant = grant
        state = CameraShareState.ACTIVE
        audit(
            peerDeviceId,
            facing.consentScope,
            AuditAction.STARTED,
            L10n.tp(L10n.t("开始共享"), (facing.displayName)) + if (includeMicrophone) L10n.t("（含麦克风）") else "",
        )
        runCatching { onStateChanged(state, peerDeviceId) }
        return Result.success(Unit)
    }

    /**
     * 会话中切换前/后置。目标朝向必须有自己的有效票据（[grantForTarget]），
     * 不能凭当前朝向的票据直接切过去；无票据时拒绝切换并记审计，保持原朝向继续。
     */
    fun switchFacing(target: CameraFacing, grantForTarget: ConsentGrant): Result<Unit> {
        val peer = peerDeviceId
        if (!isSharing || peer == null) {
            return Result.failure(IllegalStateException(L10n.t("摄像头共享未在进行中")))
        }
        if (target == currentFacing) return Result.success(Unit)
        val now = System.currentTimeMillis()
        if (!grantForTarget.isValidAt(now, expectedScope = target.consentScope) ||
            (grantVerifier?.let { verifier ->
                !runCatching { verifier.verify(grantForTarget) }
                    .getOrDefault(false)
            } == true)
        ) {
            audit(peer, target.consentScope, AuditAction.REJECTED, L10n.tp(L10n.t("无"), (target.displayName), L10n.t("有效票据，拒绝切换")))
            return Result.failure(SecurityException(L10n.tp(L10n.t("无"), (target.displayName), L10n.t("有效授权票据"))))
        }
        if (!hasCameraPermission(appContext)) {
            // 共享中权限被收回：立即停止整个会话，而不是只拒绝切换。
            stop(L10n.t("CAMERA 权限已被收回"))
            return Result.failure(SecurityException(L10n.t("CAMERA 权限已被收回，已停止共享")))
        }
        if (!CameraShareService.switchFacing(appContext, target)) {
            audit(peer, target.consentScope, AuditAction.REJECTED, L10n.t("切换朝向被系统拒绝，保持原朝向"))
            return Result.failure(
                IllegalStateException(L10n.t("切换摄像头被系统拒绝，已保持原朝向")),
            )
        }
        currentFacing = target
        activeGrant = grantForTarget
        audit(peer, target.consentScope, AuditAction.STARTED, L10n.tp(L10n.t("切换到"), (target.displayName)))
        runCatching { onStateChanged(state, peer) }
        return Result.success(Unit)
    }

    /**
     * 停止共享。停止路径：应用内按钮、常驻通知停止按钮（经 CameraShareRuntime 回调到上层后
     * 调用本方法或直接停服务）、对方 session.stop、票据过期、权限被收回。
     * 重复调用无副作用；无论服务是否还在，都写审计 STOPPED。
     */
    fun stop(reason: String = L10n.t("用户停止")) {
        val peer = peerDeviceId
        val facing = currentFacing
        // 停止路径任何一步失败都不能阻断状态复位，更不能闪退。
        runCatching { CameraShareService.stop(appContext) }
        if (state == CameraShareState.ACTIVE && peer != null && facing != null) {
            audit(peer, facing.consentScope, AuditAction.STOPPED, L10n.tp(L10n.t("停止共享"), (facing.displayName), "：", (reason)))
        }
        state = CameraShareState.IDLE
        currentFacing = null
        peerDeviceId = null
        activeGrant = null
        runCatching { onStateChanged(state, peer) }
    }

    /**
     * 票据是否仍有效；上层应定时调用（或按 grant.expiresAt 设定时器），
     * 过期立即 [stop]，不要等对方发 session.stop。
     */
    fun isGrantStillValid(now: Long = System.currentTimeMillis()): Boolean {
        val grant = activeGrant ?: return false
        val facing = currentFacing ?: return false
        return grant.isValidAt(now, expectedScope = facing.consentScope)
    }

    private fun audit(peerDeviceId: String, scope: ConsentScope, action: AuditAction, detail: String) {
        // 审计落盘失败不能拖垮会话/闪退。
        runCatching {
            auditLog.append(
                AuditEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = System.currentTimeMillis(),
                    peerDeviceId = peerDeviceId,
                    scope = scope,
                    action = action,
                    detail = detail,
                ),
            )
        }
    }

    companion object {
        /** UI 层申请权限时用的契约权限名。 */
        const val REQUIRED_PERMISSION: String = Manifest.permission.CAMERA

        fun hasCameraPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED

        fun hasRecordAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
    }
}

/** 摄像头共享会话状态（本机视角）。 */
enum class CameraShareState {
    IDLE,
    ACTIVE,
}
