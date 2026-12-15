package app.paralino.android.interop.wake

import app.paralino.android.interop.model.ConsentScope
import kotlinx.serialization.Serializable

/**
 * 服务器唤醒 / 低功耗后台模型（第四阶段 B 组）。
 *
 * 铁律（不可违背）：
 * - 唤醒只做一件事：把「有一条待确认的互通请求」送到对方手机并弹确认。
 *   禁止静默唤醒开摄像头 / 麦克风 / 屏幕；对方在确认界面明确同意之前，
 *   不得启动任何采集（camera/mic/mediaProjection 前台服务更不得在后台偷偷启动，
 *   Android 14+ 本就要求用户交互才能启动这类 FGS）。
 * - 平时无常驻轮询、无保活黑科技（双进程 / 无障碍 / 悬浮窗保活全禁）：
 *   只有原有推送通道（UnifiedPush / FCM / direct 版通知 WebSocket）
 *   + 可选的原有定位 FGS。命令到达才短时唤醒，超时回睡（见 PowerPolicy / WAKE.md）。
 * - 推送载荷最小化：推送只带 commandId + 类型提示，不带理由、不带内容、
 *   不带请求方昵称；真正内容在加密载荷里，唤醒后向中继拉取、本地解密、
 *   只在确认界面展示。
 */

/**
 * 可被唤醒发起的命令类型：八个功能 scope + LOCATION_REFRESH。
 *
 * 八个功能与 [ConsentScope] 一一对应（wireName 与中继白名单一致）。
 * [ConsentScope.VAULT_SAVE] 不在其中：保存是会话内的独立同意动作，
 * 不是可唤醒发起的功能，禁止用唤醒命令绕过「先同意查看、再单独同意保存」。
 *
 * [LOCATION_REFRESH] 是「请刷新一次位置」的唤醒请求，仍须对方确认，
 * 确认后按 [ConsentScope.LOCATION_SHARE] 走同一套请求/弹窗/审计；
 * 它不因为「本来就在共享位置」而免确认，更不能静默取一次定位回传。
 */
@Serializable
enum class WakeCommandType(val wireName: String) {
    ALBUM_READ("album.read"),
    SCREEN_LIVE("screen.live"),
    SCREEN_CAPTURE("screen.capture"),
    LOCATION_SHARE("location.share"),
    CAMERA_FRONT("camera.front"),
    CAMERA_BACK("camera.back"),
    MIC_LIVE("mic.live"),
    APPS_USAGE("apps.usage"),

    /** 唤醒后请对方确认刷新一次位置；同意后按 LOCATION_SHARE 处理。 */
    LOCATION_REFRESH("location.refresh");

    /** 对应的授权范围；LOCATION_REFRESH 映射到 LOCATION_SHARE（仍须确认）。 */
    fun toConsentScope(): ConsentScope = when (this) {
        ALBUM_READ -> ConsentScope.ALBUM_READ
        SCREEN_LIVE -> ConsentScope.SCREEN_LIVE
        SCREEN_CAPTURE -> ConsentScope.SCREEN_CAPTURE
        LOCATION_SHARE, LOCATION_REFRESH -> ConsentScope.LOCATION_SHARE
        CAMERA_FRONT -> ConsentScope.CAMERA_FRONT
        CAMERA_BACK -> ConsentScope.CAMERA_BACK
        MIC_LIVE -> ConsentScope.MIC_LIVE
        APPS_USAGE -> ConsentScope.APPS_USAGE
    }

    companion object {
        fun fromWireName(wireName: String): WakeCommandType? =
            entries.firstOrNull { it.wireName == wireName }

        /** VAULT_SAVE 返回 null：保存不可被唤醒发起（见类注释）。 */
        fun fromConsentScope(scope: ConsentScope): WakeCommandType? = when (scope) {
            ConsentScope.ALBUM_READ -> ALBUM_READ
            ConsentScope.SCREEN_LIVE -> SCREEN_LIVE
            ConsentScope.SCREEN_CAPTURE -> SCREEN_CAPTURE
            ConsentScope.LOCATION_SHARE -> LOCATION_SHARE
            ConsentScope.CAMERA_FRONT -> CAMERA_FRONT
            ConsentScope.CAMERA_BACK -> CAMERA_BACK
            ConsentScope.MIC_LIVE -> MIC_LIVE
            ConsentScope.APPS_USAGE -> APPS_USAGE
            // 阶段 F 新功能不走唤醒命令枚举：经 relay 命令队列 type=wireName 直达，
            // 仍须对方弹窗同意；此处返回 null 表示不生成 WakeCommandType。
            ConsentScope.DEVICE_STATUS, ConsentScope.CLIPBOARD_SHARE,
            ConsentScope.FILE_SEND, ConsentScope.VOICE_MESSAGE -> null
            // 通话不走唤醒命令枚举：经 relay 命令队列
            // type=call.audio/call.video 直达，仍须被叫亲手接听。
            ConsentScope.CALL_AUDIO, ConsentScope.CALL_VIDEO -> null
            ConsentScope.VAULT_SAVE -> null
        }
    }
}

/**
 * 一条唤醒命令。由发起设备加密后暂存中继（POST /command），
 * 目标设备被推送唤醒后拉取（GET /command?device=）、本地解密、弹确认。
 *
 * [encryptedPayloadBase64] 对中继不透明：里面应是端到端加密后的
 * ConsentRequest JSON（理由、saveRequested 等只在这里出现，绝不进推送、
 * 绝不进通知文案、绝不进中继日志）。中继只看得到元数据
 * （from/to/type/过期时间），看不到内容。
 *
 * 时间统一 epoch 毫秒。命令必须短期有效（建议 ≤5 分钟，中继上限 10 分钟）：
 * 唤醒确认是即时交互，过期命令直接丢弃并回执 EXPIRED，不补弹、不排队到下次开机。
 */
@Serializable
data class WakeCommand(
    val commandId: String,
    val type: WakeCommandType,
    /** 发起设备 ID。 */
    val fromDeviceId: String,
    /** 目标设备 ID（被唤醒、需确认的一方）。 */
    val toDeviceId: String,
    /** 端到端加密载荷（Base64），中继不透明存储、禁止打印日志。 */
    val encryptedPayloadBase64: String,
    val issuedAt: Long,
    val expiresAt: Long,
    /** 防重放随机数：中继按 (from,to,nonce) 去重，目标设备本地已处理集再拦一道。 */
    val nonce: String,
) {
    fun isExpiredAt(now: Long): Boolean = now >= expiresAt

    /**
     * 结构校验（不含解密与签名校验，那是上层加密层的事）。
     * 返回问题列表，空列表 = 结构合法。拉取后、弹确认前必须先过本校验，
     * 任一问题都丢弃该命令（回执 FAILED），不得带病弹确认。
     */
    fun validate(now: Long, expectedToDeviceId: String? = null): List<String> {
        val problems = mutableListOf<String>()
        if (commandId.isBlank()) problems += "commandId blank"
        if (fromDeviceId.isBlank()) problems += "fromDeviceId blank"
        if (toDeviceId.isBlank()) problems += "toDeviceId blank"
        if (expectedToDeviceId != null && toDeviceId != expectedToDeviceId) {
            problems += "toDeviceId mismatch"
        }
        if (fromDeviceId == toDeviceId) problems += "from == to"
        if (encryptedPayloadBase64.isBlank()) problems += "encrypted payload blank"
        if (nonce.isBlank()) problems += "nonce blank"
        if (expiresAt <= issuedAt) problems += "expiresAt <= issuedAt"
        if (expiresAt - issuedAt > PowerPolicy.MAX_COMMAND_TTL_MS) {
            problems += "ttl exceeds max ${PowerPolicy.MAX_COMMAND_TTL_MS}ms"
        }
        if (isExpiredAt(now)) problems += "expired"
        // 时钟偏差容忍：issuedAt 明显在未来说明伪造或时钟严重错误，拒绝。
        if (issuedAt > now + PowerPolicy.CLOCK_SKEW_TOLERANCE_MS) {
            problems += "issuedAt too far in future"
        }
        return problems
    }
}

/**
 * 命令回执状态机。发起方靠它知道「对方到底看到没有、同意没有」，
 * 目标方每推进一步就向中继上报一次（POST /command/:id/receipt）。
 *
 * 合法迁移（与中继 server.js COMMAND_TRANSITIONS 必须一致）：
 * ```
 * QUEUED    → DELIVERED / EXPIRED / FAILED
 * DELIVERED → WOKEN / EXPIRED / TIMED_OUT / FAILED
 * WOKEN     → CONSENTED / REJECTED / TIMED_OUT / EXPIRED / FAILED
 * CONSENTED / REJECTED / EXPIRED / TIMED_OUT / FAILED → 终态，不可再迁移
 * ```
 * 同状态上报视为幂等重试（网络重试时不报错），不算迁移。
 *
 * 语义：
 * - QUEUED：已暂存中继，目标设备还没拉取。
 * - DELIVERED：目标设备已拉取（中继在 GET 时自动推进，或客户端上报）。
 * - WOKEN：确认通知已弹出（全屏意图或高优先级通知已发出）。
 * - CONSENTED：对方在确认界面明确同意（之后才可走 ConsentGrant/会话启动）。
 * - REJECTED：对方明确拒绝。
 * - TIMED_OUT：确认界面弹出后无人处理直至超时（通知被划掉/超时自动撤销）。
 * - EXPIRED：命令过期仍未完成确认。
 * - FAILED：解密失败、校验失败、本地处理异常等。
 *
 * 注意 CONSENTED 只表示「同意进入授权流程」，不等于已开始采集：
 * 之后仍须签发 ConsentGrant、走系统权限/MediaProjection 弹窗、常驻提示。
 */
@Serializable
enum class CommandReceiptStatus {
    QUEUED,
    DELIVERED,
    WOKEN,
    CONSENTED,
    REJECTED,
    EXPIRED,
    TIMED_OUT,
    FAILED;

    val isTerminal: Boolean
        get() = this == CONSENTED || this == REJECTED || this == EXPIRED ||
            this == TIMED_OUT || this == FAILED

    /** 同状态幂等返回 true；终态迁往任何其他状态都非法。 */
    fun canTransitionTo(next: CommandReceiptStatus): Boolean {
        if (next == this) return true
        return next in LEGAL_TRANSITIONS.getValue(this)
    }

    companion object {
        private val LEGAL_TRANSITIONS: Map<CommandReceiptStatus, Set<CommandReceiptStatus>> =
            mapOf(
                QUEUED to setOf(DELIVERED, EXPIRED, FAILED),
                DELIVERED to setOf(WOKEN, EXPIRED, TIMED_OUT, FAILED),
                WOKEN to setOf(CONSENTED, REJECTED, TIMED_OUT, EXPIRED, FAILED),
                CONSENTED to emptySet(),
                REJECTED to emptySet(),
                EXPIRED to emptySet(),
                TIMED_OUT to emptySet(),
                FAILED to emptySet(),
            )

        fun fromWireName(wireName: String): CommandReceiptStatus? =
            entries.firstOrNull { it.name == wireName }
    }
}

/** 一次回执。 [detail] 只写简短原因（如 "user rejected"），禁止写内容/理由/密钥。 */
@Serializable
data class CommandReceipt(
    val commandId: String,
    val status: CommandReceiptStatus,
    val updatedAt: Long,
    val detail: String = "",
) {
    /**
     * 校验迁移合法后返回新回执；非法迁移抛 [IllegalStateException]，
     * 调用方不得吞掉后强行上报——中继同样会以 409 拒绝。
     */
    fun transitionTo(
        next: CommandReceiptStatus,
        now: Long,
        detail: String = "",
    ): CommandReceipt {
        check(status.canTransitionTo(next)) {
            "illegal receipt transition $status -> $next for command $commandId"
        }
        return copy(status = next, updatedAt = now, detail = detail)
    }
}

/**
 * 推送载荷最小化模型：推送（FCM data / UnifiedPush message / 中继 webhook /
 * direct 版 WS 直达消息）里只允许带这两个字段。
 *
 * - 只带 commandId + 类型提示：不带理由、不带请求方昵称、不带任何内容细节，
 *   锁屏/通知栏/推送服务商都看不到「谁想看什么」。
 * - 类型提示仅供客户端决定拉取优先级与通知渠道，确认界面文案仍须在拉取解密后
 *   才展示具体范围；通知本身用通用文案（见 WakeNotificationPresenter）。
 * - 收到 hint 后客户端向中继拉取命令本体；hint 本身不产生任何授权，
 *   伪造 hint 最多让客户端多拉一次（拉不到/校验不过就丢弃），不能弹假确认。
 */
@Serializable
data class PushWakeHint(
    val commandId: String,
    /** [WakeCommandType.wireName]，未知值时客户端仍应拉取后以命令本体为准。 */
    val typeHint: String,
) {
    val type: WakeCommandType?
        get() = WakeCommandType.fromWireName(typeHint)

    companion object {
        /** 从 FCM data / UnifiedPush 解析出的键值对构造；缺字段返回 null。 */
        fun fromDataMap(data: Map<String, String>): PushWakeHint? {
            val commandId = data["commandId"]?.takeIf { it.isNotBlank() } ?: return null
            val typeHint = data["typeHint"]?.takeIf { it.isNotBlank() } ?: return null
            return PushWakeHint(commandId = commandId, typeHint = typeHint)
        }

        fun of(command: WakeCommand): PushWakeHint =
            PushWakeHint(commandId = command.commandId, typeHint = command.type.wireName)
    }
}
