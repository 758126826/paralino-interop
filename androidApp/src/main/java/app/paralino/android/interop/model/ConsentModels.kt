package app.paralino.android.interop.model

import kotlinx.serialization.Serializable

/**
 * Interop（互通）协议模型。
 *
 * 设计原则（不可违背）：
 * - 全部为「互通确认模式」：任何查看/共享都必须先有对方明确授权（ConsentGrant），
 *   共享期间常驻提示，双方都可随时停止，双方各存一份审计记录。
 * - 禁止静默/隐藏查看、禁止无障碍静默截屏、禁止绕过系统 MediaProjection 弹窗。
 * - 本文件不依赖任何现有 Paralino 类，避免耦合；接入时由上层把成员/设备 ID 映射进来。
 * - 时间统一用 epoch 毫秒（Long），避免引入日期时间库依赖。
 * - kotlinx.serialization 已在 androidApp 依赖中（见 INTEGRATION.md），故可直接用 @Serializable。
 */

/**
 * 授权范围。每个范围单独授权，不可互相推导（例如有相册授权不等于可看屏幕）。
 *
 * [wireName] 是与中继服务器 /grant/verify 及票据签名 canonical JSON 一致的线缆名
 * （album.read / screen.live / screen.capture / location.share /
 * camera.front / camera.back / mic.live / apps.usage）。
 * 签名与发给服务器时必须用 wireName，不能用枚举名 ALBUM_READ 等。
 */
@Serializable
enum class ConsentScope(val wireName: String) {
    /** 只读查看对方授权范围内的相册（索引 + 缩略图 + 原图分片）。 */
    ALBUM_READ("album.read"),

    /** 实时屏幕共享（MediaProjection + WebRTC 视频轨）。 */
    SCREEN_LIVE("screen.live"),

    /** 单帧截屏（一次授权只截一帧，截完立即停止 projection）。 */
    SCREEN_CAPTURE("screen.capture"),

    /** 位置共享（复用 Paralino 既有位置能力时仍需单独确认）。 */
    LOCATION_SHARE("location.share"),

    /**
     * 前置摄像头实时画面。仍需对方明确同意 + 系统相机权限（CAMERA），
     * 共享期间常驻提示、可随时停止；票据/白名单不能替代系统授权。
     */
    CAMERA_FRONT("camera.front"),

    /**
     * 后置摄像头实时画面。仍需对方明确同意 + 系统相机权限（CAMERA），
     * 共享期间常驻提示、可随时停止；票据/白名单不能替代系统授权。
     */
    CAMERA_BACK("camera.back"),

    /**
     * 实时麦克风音频。仍需对方明确同意 + 系统录音权限（RECORD_AUDIO），
     * 共享期间常驻提示、可随时停止；票据/白名单不能替代系统授权。
     */
    MIC_LIVE("mic.live"),

    /**
     * 应用使用情况（使用时长/前台应用等）。仍需对方明确同意 +
     * 系统「使用情况访问」特殊权限（PACKAGE_USAGE_STATS，需用户在系统设置中手动开启），
     * 常驻提示、可随时停止；票据/白名单不能替代系统授权。
     */
    APPS_USAGE("apps.usage");

    companion object {
        fun fromWireName(wireName: String): ConsentScope? =
            entries.firstOrNull { it.wireName == wireName }
    }
}

/**
 * 一次授权请求。由请求方发出，被请求方在弹窗中看到 [reason] 后同意或拒绝。
 * 请求本身不产生任何访问权限；只有对方签发的 [ConsentGrant] 才有效。
 */
@Serializable
data class ConsentRequest(
    val id: String,
    val fromDeviceId: String,
    val toDeviceId: String,
    val scope: ConsentScope,
    /** 给对方看的理由，必须如实填写，弹窗中原样展示。 */
    val reason: String,
    val requestedAt: Long,
    /** 请求过期时间；过期后对方不应再处理，请求方需重新发起。 */
    val expiresAt: Long,
) {
    fun isExpiredAt(now: Long): Boolean = now >= expiresAt
}

/**
 * 授权票据：被授权方（issuer = 资源所有者设备）签发给请求方（subject）的短期票据。
 *
 * - [signatureBase64] 为 issuer 私钥对票据字段的签名（算法由上层加密层决定，
 *   例如 Ed25519；本模型只承载字符串，不做密码学实现）。
 * - 票据必须短期有效（建议 SCREEN_* 不超过单次会话、ALBUM_READ 不超过数小时），
 *   且 [nonce] 唯一，服务端/接收端应记录已用 nonce 防重放。
 * - 即使票据有效，真正开始共享屏幕时仍必须走系统 MediaProjection 弹窗，
 *   票据不能替代系统授权。
 */
@Serializable
data class ConsentGrant(
    /** 签发者：资源所有者（被查看方）设备 ID。 */
    val issuer: String,
    /** 主体：被授权的请求方设备 ID。 */
    val subject: String,
    val scope: ConsentScope,
    val notBefore: Long,
    val expiresAt: Long,
    val nonce: String,
    val signatureBase64: String,
) {
    /**
     * 仅做时间窗与范围/主体匹配检查；签名校验必须另行调用 [GrantVerifier]，
     * 两者都通过才可视为有效。不要只凭本函数放行。
     */
    fun isValidAt(
        now: Long,
        expectedScope: ConsentScope? = null,
        expectedSubject: String? = null,
    ): Boolean {
        if (now < notBefore || now >= expiresAt) return false
        if (expectedScope != null && scope != expectedScope) return false
        if (expectedSubject != null && subject != expectedSubject) return false
        if (nonce.isBlank() || signatureBase64.isBlank()) return false
        return true
    }
}

/** 票据签名校验接口，由上层用既有加密体系（例如 parasodium）实现并注入。 */
interface GrantVerifier {
    /** 校验 [grant] 的签名确由 issuer 设备签发；实现不得只做格式检查。 */
    fun verify(grant: ConsentGrant): Boolean
}

@Serializable
enum class InteropSessionState {
    REQUESTED,
    GRANTED,
    ACTIVE,
    STOPPED,
    EXPIRED,
    REJECTED,
}

/** 一次互通会话。状态机：REQUESTED → GRANTED/REJECTED → ACTIVE → STOPPED/EXPIRED。 */
@Serializable
data class InteropSession(
    val id: String,
    val peerDeviceId: String,
    val scope: ConsentScope,
    val state: InteropSessionState,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
) {
    val isTerminal: Boolean
        get() = state == InteropSessionState.STOPPED ||
            state == InteropSessionState.EXPIRED ||
            state == InteropSessionState.REJECTED
}

@Serializable
enum class AuditAction {
    REQUESTED,
    GRANTED,
    REJECTED,
    STARTED,
    STOPPED,
    VIEWED,
    CAPTURED,
}

/**
 * 审计记录。双方设备各存一份（append-only），任何一方都不能悄悄删改对方那份。
 * [detail] 只写人可读的简要说明，不要写入照片内容、屏幕内容或密钥。
 */
@Serializable
data class AuditEntry(
    val id: String,
    val timestamp: Long,
    val peerDeviceId: String,
    val scope: ConsentScope,
    val action: AuditAction,
    val detail: String = "",
)
