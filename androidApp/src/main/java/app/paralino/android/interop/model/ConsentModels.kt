package app.paralino.android.interop.model

import kotlinx.serialization.Serializable

/**
 * Interop（互通）协议模型。
 *
 * 设计原则（不可违背）：
 * - 全部为「互通确认模式」：任何查看/共享都必须先有对方明确授权（ConsentGrant），
 *   共享期间常驻提示，双方都可随时停止，双方各存一份审计记录。
 * - 禁止静默/隐藏查看、禁止无障碍静默截屏、禁止绕过系统 MediaProjection 弹窗。
 * - 保存铁律：查看内容（定位/相册/屏幕/录像/录音）保存到请求方手机（保存库 vault）
 *   必须事先在对方确认弹窗明示「对方可将本次内容保存到其手机中随时查看」，
 *   对方单独同意保存（[ConsentGrant.saveAllowed] = true）才可保存；对方可拒绝保存
 *   但同意查看，未同意保存只看不存。禁止静默录制/保存；保存/查看保存库/删除/导出
 *   都写审计（[AuditAction.VAULT_SAVED] 等），双方审计可见。
 * - 本文件不依赖任何现有 Paralino 类，避免耦合；接入时由上层把成员/设备 ID 映射进来。
 * - 时间统一用 epoch 毫秒（Long），避免引入日期时间库依赖。
 * - kotlinx.serialization 已在 androidApp 依赖中（见 INTEGRATION.md），故可直接用 @Serializable。
 */

/**
 * 授权范围。每个范围单独授权，不可互相推导（例如有相册授权不等于可看屏幕）。
 *
 * [wireName] 是与中继服务器 /grant/verify 及票据签名 canonical JSON 一致的线缆名
 * （album.read / screen.live / screen.capture / location.share /
 * camera.front / camera.back / mic.live / apps.usage / vault.save）。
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
    APPS_USAGE("apps.usage"),

    /**
     * 设备状态（电量/充电/网络）。仍需对方明确同意，常驻提示、可随时停止。
     * 第二十七阶段 F 新增；进长期授权，一次同意后免弹，设置可逐项关。
     */
    DEVICE_STATUS("device.status"),

    /**
     * 剪贴板同步。仍需对方明确同意；敏感内容（验证码/卡号等）发送端
     * 打码预览+二次确认，接收端默认打码、手动复制，不自动写入剪贴板。
     * 进长期授权免逐次弹窗；敏感内容打码二次确认不因常设授权免除。
     */
    CLIPBOARD_SHARE("clipboard.share"),

    /**
     * 文件发送（发起方→对方，≤10MB）。对方同意接收后才可发送，
     * 接收文件存应用私有目录。进长期授权，一次同意后免弹，设置可逐项关。
     */
    FILE_SEND("file.send"),

    /**
     * 语音消息（发起方录制→对方播放，≤60 秒）。对方同意接收后才可录制发送，
     * 录制仍需系统录音权限。进长期授权，一次同意后免弹，设置可逐项关。
     */
    VOICE_MESSAGE("voice.message"),

    /**
     * 好友语音通话（双向，双方麦克风）。每次通话都必须被叫
     * 亲手点「接听」才接通，长期授权永不自动接听，接听也不
     * 开通长期授权/互惠授权；不申请保存、无录制入口。故意
     * 不进长期授权十二项与功能宫格，只从好友入口拨打。
     * 仍需双方系统录音权限（RECORD_AUDIO）。
     */
    CALL_AUDIO("call.audio"),

    /**
     * 好友视频通话（双向，双方麦克风 + 前置摄像头，可切换
     * 朝向/关摄像头）。接听口径同 [CALL_AUDIO]：每次亲手
     * 接听、不走长期授权、不保存。仍需双方系统录音与
     * 摄像头权限（RECORD_AUDIO + CAMERA）。
     */
    CALL_VIDEO("call.video"),

    /**
     * 保存到请求方手机保存库（vault）。这是「保存」这一动作的独立范围，
     * 不可由任何查看范围推导：有相册/屏幕/摄像头/麦克风/定位查看授权，
     * 不等于可以保存。实际保存还必须同时满足票据
     * [ConsentGrant.saveAllowed] = true（对方在确认弹窗单独同意保存）；
     * saveAllowed = false 的会话，任何保存入口（录制、截帧存库、相册存库、
     * 定位轨迹存库等）都必须拒绝，只能查看。禁止静默录制/保存。
     */
    VAULT_SAVE("vault.save");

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
    /**
     * 请求方是否申请把本次查看内容保存到自己手机保存库（默认 false，不申请）。
     * 为 true 时，对方确认弹窗必须明示「对方可将本次内容保存到其手机中随时查看」
     * 并给出与「同意查看」分开的保存开关（默认关）；对方可只同意查看、拒绝保存。
     * 为 false 时不得保存，也不得在会话中途悄悄开启保存——要保存须重新发起请求。
     * 带默认值：旧版本请求 JSON 无此字段时按 false 解析（只看不存），向后兼容。
     */
    val saveRequested: Boolean = false,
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
 * - [saveAllowed] 必须纳入签名 canonical 字段（见该字段注释的兼容约定），
 *   防止请求方把「只看不存」票据篡改成「可保存」。票据校验时
 *   saveAllowed = false 的会话，任何保存入口都必须拒绝（只看不存）；
 *   保存动作本身另记审计 [AuditAction.VAULT_SAVED]，双方可见。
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
    /**
     * 被查看方（issuer）是否同意请求方把本次内容保存到其手机保存库。
     * 默认 false（拒绝保存）：只有对方在确认弹窗单独打开保存开关才为 true；
     * 同意查看不等于同意保存。只有请求 [ConsentRequest.saveRequested] = true
     * 时才允许签发 true，未申请保存不得签发可保存票据。
     *
     * 签名约定（与中继 server.js canonicalTicket 一致）：saveAllowed 必须纳入
     * 签名 canonical JSON，固定键序为
     * `{"issuer":...,"subject":...,"scope":...,"notBefore":...,"expiresAt":...,"nonce":...,"saveAllowed":true|false}`
     * （布尔字面量，无引号）。兼容旧票据：旧票据签名时 canonical 无此字段，
     * 故验签端仅当票据显式带 saveAllowed 字段时才把它纳入 canonical，
     * 缺省按 false 处理（只看不存）且不改变旧 canonical 字节，旧签名仍可验；
     * 新签发一律显式带 saveAllowed（true 或 false 都带），这样事后增删/篡改
     * 该字段都会使 canonical 变化、验签失败。安卓侧序列化发往中继/对方时
     * 必须显式输出 saveAllowed，不能依赖「默认值省略」。
     *
     * 带默认值：旧票据 JSON 无此字段时按 false 解析，向后兼容且默认拒绝保存。
     */
    val saveAllowed: Boolean = false,
) {
    /**
     * 仅做时间窗与范围/主体匹配检查；签名校验必须另行调用 [GrantVerifier]，
     * 两者都通过才可视为有效。不要只凭本函数放行。
     * 本函数不判断保存权限：保存入口必须另行要求 [saveAllowed] = true
     * （且 scope 校验通过），saveAllowed = false 时一律拒绝保存、只看不存。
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

    /** 内容已保存进请求方手机保存库（仅 saveAllowed = true 时才可能发生）。 */
    VAULT_SAVED,

    /** 打开/查看了保存库中的条目。 */
    VAULT_VIEWED,

    /** 删除了保存库条目（含按人清空、过期清理，detail 注明原因）。 */
    VAULT_DELETED,

    /** 把保存库条目导出到应用外（系统分享），导出前须二次确认。 */
    VAULT_EXPORTED,
}

/**
 * 审计记录。双方设备各存一份（append-only），任何一方都不能悄悄删改对方那份。
 * [detail] 只写人可读的简要说明，不要写入照片内容、屏幕内容或密钥。
 * 保存库动作（VAULT_SAVED/VAULT_VIEWED/VAULT_DELETED/VAULT_EXPORTED）同样双方可见：
 * 保存方本地记一份，并经信令把事件同步给被查看方记入其审计；[scope] 记内容来源
 * 范围（如相册内容记 ALBUM_READ）或 VAULT_SAVE，detail 注明条目类型，口径在接入层统一。
 */
@Serializable
data class AuditEntry(
    val id: String,
    val timestamp: Long,
    val peerDeviceId: String,
    val scope: ConsentScope,
    val action: AuditAction,
    val detail: String = "",
    /**
     * 结果（成功/已同意/已拒绝/已停止/失败/等待对方/已保存/
     * 已查看/已删除/已导出/已发送/已接收）。空串为旧记录，
     * 展示时按 action 推导（见 AuditTrail.resultOf）。
     */
    val result: String = "",
    /**
     * 保存/查看内容标识：文件名（拍摄时间）/截屏时间·编号尾号/
     * 录制时间/条目标题等文字标识，绝不含原图、缩略图、剪贴板
     * 内容或完整路径。保存类记录必须带，个人授权信息逐条明示。
     */
    val contentRef: String = "",
    /**
     * 动作方向：peer=对方对本机做的，self=本机对对方做的，
     * system=系统/自动（过期、后台关闭等），空串=旧记录未标注。
     */
    val actor: String = "",
    /**
     * 对方账号脱敏标识快照（手机号尾号1234 / a***@example.com），
     * 只存脱敏形，绝不存完整手机号/邮箱。空串时展示层用中继
     * 审计回填的脱敏账号或设备尾号。
     */
    val peerAccountMasked: String = "",
)
