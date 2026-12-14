package app.paralino.android.interop.standing

import app.paralino.android.interop.audit.AuditLog
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.model.ConsentGrant
import app.paralino.android.interop.model.ConsentRequest
import app.paralino.android.interop.model.ConsentScope
import java.util.UUID

/**
 * 常设授权决策引擎（第四阶段追加 D 组）：命令到达主人设备后，
 * 判定「免我方确认窗直接执行」还是「弹确认窗」。
 *
 * 只在主人设备上运行，读主人本机权威存储（StandingGrantStore）。
 * 对方设备/服务器无权做此判定——它们发来的任何「已授权」声称都不算数。
 *
 * 判定顺序（先命中先返回，理由供确认窗文案与审计使用）：
 * 1. 无记录 / 记录结构非法 / 验签失败（如注入验签）→ NO_GRANT
 * 2. 已撤销 → REVOKED
 * 3. 已过期（或尚未生效，issuedAt 在未来）→ EXPIRED
 * 4. 功能开关未开（含 VAULT_SAVE 被当作命令功能）→ NOT_GRANTED
 * 5. 不在允许时间段内 → OUTSIDE_TIME_WINDOW
 * 6. 全部通过 → AutoExecute：签发短期会话票据 ConsentGrant
 *    申请保存但常设授权未允许保存时不弹窗：按只看不存自动执行
 *    （票据 saveAllowed = 常设授权与本次申请的交集，fail-closed），
 *    减少频繁点确定又不扩大授权。
 *
 * 铁律：
 * - AutoExecute 只免我方确认窗。屏幕共享/截屏的 MediaProjection 系统弹窗
 *   每次会话照弹；摄像头/麦克风/相册/定位/使用情况访问的系统权限
 *   首次授予后系统不再弹，但权限被主人在系统设置撤掉后照样开不了。
 *   会话层不得把 AutoExecute 解读为「可跳过系统弹窗/权限检查」。
 * - AutoExecute 不等于静默：会话照常挂常驻通知 + 状态条、双方审计、
 *   一键停止。本类每次判定都写主人侧审计（注入 [auditLog] 时）；
 *   对方侧审计由其在收到票据/会话开始时按既有流程写。
 * - 本类永不创建/扩大常设授权，只读判定 + 签发单次票据。
 *   授权的创建/修改/撤销只走主人本机设置 UI → StandingGrantStore。
 *
 * 与 ConsentGrant 的关系：常设授权是长期策略，ConsentGrant 是单次会话票据；
 * 常设授权只是免确认的签发票据来源之一。自动票据与手动确认票据同结构、
 * 同 canonical、同验签路径（见 StandingGrantCrypto.ticketSigner），
 * 区别仅在签发前是否弹过我方确认窗。票据短有效期、新 nonce、
 * saveAllowed 取常设授权与本次请求的交集。
 */
class StandingAuthorizer(
    private val store: StandingGrantStore,
    /** 本机（主人）设备 ID。判定只针对发给本机的命令。 */
    private val localDeviceId: String,
    /**
     * 票据签名 lambda：输入未签名 ConsentGrant，输出 Base64 签名。
     * 接入时用 StandingGrantCrypto.ticketSigner(主人私钥 signer)。
     * 签名抛异常时 evaluate 向上抛——签名坏了弹确认窗也签不出票据，
     * 调用方应按失败回执处理，不得降级为无票据执行。
     */
    private val ticketSigner: (ConsentGrant) -> String,
    /**
     * 可选的常设授权验签（防本地存储文件被篡改）：注入时每次判定都验
     * 主人签名，验不过按 NO_GRANT 处理。接入时用本机公钥验
     * （StandingGrantCrypto.verifyGrant 的适配）。为 null 时只信本地存储。
     */
    private val grantVerifier: ((StandingGrant) -> Boolean)? = null,
    /** 主人侧审计；为 null 时不写（仅测试/预览）。正式接入必须注入。 */
    private val auditLog: AuditLog? = null,
    /** nonce 生成，默认 UUID；注入仅为测试可复现。 */
    private val nonceProvider: () -> String = { UUID.randomUUID().toString() },
    /** 审计条目 ID 生成，默认 UUID。 */
    private val auditIdProvider: () -> String = { UUID.randomUUID().toString() },
) {

    /** 判定结果。 */
    sealed interface Decision {
        /**
         * 免确认直接执行。[ticket] 为本次会话的短期票据，交给既有会话层
         * （仍须走系统弹窗/权限、常驻提示、审计、一键停止，见类注释）。
         * [grant] 为命中的常设授权版本，供状态条/审计标注来源。
         */
        data class AutoExecute(
            val grant: StandingGrant,
            val ticket: ConsentGrant,
        ) : Decision

        /**
         * 弹我方确认窗。[reason] 决定确认窗文案口径（如「常设授权已过期，
         * 本次需确认，可顺带续期」）；[grant] 为现行记录（可能为 null，
         * 如从未设置过常设授权）。确认窗同意后走既有手动签发票据流程，
         * 本次同意不自动改动常设授权（要改由主人在设置页改）。
         */
        data class NeedConfirmation(
            val reason: Reason,
            val grant: StandingGrant?,
        ) : Decision
    }

    /** 需要确认的原因。 */
    enum class Reason {
        /** 从未设置常设授权，或记录非法/验签失败（fail-closed 同等对待）。 */
        NO_GRANT,

        /** 该功能开关未开。 */
        NOT_GRANTED,

        /** 申请保存，但常设授权未允许保存（可只同意查看、拒绝保存）。 */
        SAVE_NOT_ALLOWED,

        /** 常设授权已过期（或尚未生效）。 */
        EXPIRED,

        /** 当前不在主人设置的允许时间段内。 */
        OUTSIDE_TIME_WINDOW,

        /** 常设授权已被主人撤销。 */
        REVOKED,
    }

    /**
     * 核心判定。[commandScope] 为命令功能（八功能之一；传 VAULT_SAVE
     * 恒返回 NOT_GRANTED——保存不是可发起的功能，只经 [saveRequested] 表达）；
     * [saveRequested] 为本次是否申请保存；[now] 为主人设备当前 epoch 毫秒。
     */
    fun evaluate(
        granteeDeviceId: String,
        commandScope: ConsentScope,
        saveRequested: Boolean,
        now: Long,
    ): Decision {
        val grant = store.get(localDeviceId, granteeDeviceId)

        fun need(reason: Reason): Decision {
            audit(
                peerDeviceId = granteeDeviceId,
                scope = commandScope,
                action = AuditAction.REQUESTED,
                detail = "standing:need-confirmation reason=$reason" +
                    (grant?.let { " grantId=${it.grantId} version=${it.version}" } ?: ""),
                now = now,
            )
            return Decision.NeedConfirmation(reason, grant)
        }

        // 1. 无记录/非法/验签失败：fail-closed，回到确认窗。
        if (grant == null) return need(Reason.NO_GRANT)
        if (grant.validate(requireSignature = true).isNotEmpty()) return need(Reason.NO_GRANT)
        if (grantVerifier != null && !runCatching { grantVerifier(grant) }.getOrDefault(false)) {
            return need(Reason.NO_GRANT)
        }
        // 2. 已撤销：即时生效，撤销后任何命令都不自动执行。
        if (grant.revoked) return need(Reason.REVOKED)
        // 3. 已过期/未生效：到期自动失效。issuedAt 在未来说明时钟异常或伪造，
        //    同按 EXPIRED 弹确认（确认窗文案可提示检查时间），不自动执行。
        if (grant.isExpiredAt(now) || now < grant.issuedAt) return need(Reason.EXPIRED)
        // 4. 功能开关：逐项判定，不可互相推导；VAULT_SAVE 永不在 scopes 内，
        //    故以保存为命令功能必然落到这里。
        if (commandScope !in grant.scopes) return need(Reason.NOT_GRANTED)
        // 5. 保存开关：申请保存但常设未允许 → 不弹窗，票据只看不存
        //    （issueTicket 取交集）；查看本身已在授权内，保存绝不扩大。
        // 6. 时间段（含跨夜，时区以授权内存储为准，见 AllowedTimeWindow）。
        val window = grant.allowedTimeWindow
        if (window != null && !window.contains(now)) return need(Reason.OUTSIDE_TIME_WINDOW)

        // 7. 全部通过：签发短期会话票据。
        val ticket = issueTicket(grant, commandScope, saveRequested, now)
        audit(
            peerDeviceId = granteeDeviceId,
            scope = commandScope,
            action = AuditAction.GRANTED,
            detail = "standing:auto-execute grantId=${grant.grantId} " +
                "version=${grant.version} saveAllowed=${ticket.saveAllowed} " +
                "ticketExpiresAt=${ticket.expiresAt}",
            now = now,
        )
        return Decision.AutoExecute(grant, ticket)
    }

    /**
     * 以解密后的 ConsentRequest 判定（唤醒命令路径的便捷入口）。
     * 请求发给的不是本机、或请求本身已过期时不自动执行：
     * 前者按 NO_GRANT（不该由本机处理），后者按 EXPIRED 弹确认窗
     * （与 WakeModels「过期命令丢弃」口径由调用方先行过滤时可不走到这里）。
     */
    fun evaluate(request: ConsentRequest, now: Long): Decision {
        if (request.toDeviceId != localDeviceId) {
            return Decision.NeedConfirmation(Reason.NO_GRANT, null)
        }
        if (request.isExpiredAt(now)) {
            return Decision.NeedConfirmation(
                Reason.EXPIRED,
                store.get(localDeviceId, request.fromDeviceId),
            )
        }
        return evaluate(
            granteeDeviceId = request.fromDeviceId,
            commandScope = request.scope,
            saveRequested = request.saveRequested,
            now = now,
        )
    }

    /**
     * 签发自动执行会话票据：
     * - 有效期 [SESSION_TICKET_TTL_MS]，且不活过常设授权到期与时间段结束
     *   （三者取最早）；会话超票据有效期须重新 evaluate 续票，
     *   续票时授权已被撤销/过期/出时间段则停会话或弹确认（见 STANDING.md）。
     * - saveAllowed = 常设授权 saveAllowed && 本次 saveRequested（交集）：
     *   本次没申请保存，票据就不带保存权，会话中途不得悄悄开启保存。
     * - nonce 每次新生成，防票据重放（服务端/接收端记录已用 nonce）。
     */
    private fun issueTicket(
        grant: StandingGrant,
        scope: ConsentScope,
        saveRequested: Boolean,
        now: Long,
    ): ConsentGrant {
        var expiresAt = now + SESSION_TICKET_TTL_MS
        grant.expiresAt?.let { expiresAt = minOf(expiresAt, it) }
        grant.allowedTimeWindow?.windowEndApproxMs(now)?.let {
            expiresAt = minOf(expiresAt, it)
        }
        // 判定已保证 now 在有效期内，expiresAt 必 > now；仍做下限保护，
        // 避免时间段近似误差把票据压成出生即过期（会话层会立刻续票判定）。
        if (expiresAt <= now) expiresAt = now + MIN_TICKET_TTL_MS

        val unsigned = ConsentGrant(
            issuer = grant.ownerDeviceId,
            subject = grant.granteeDeviceId,
            scope = scope,
            notBefore = now,
            expiresAt = expiresAt,
            nonce = nonceProvider(),
            signatureBase64 = "",
            saveAllowed = grant.saveAllowed && saveRequested,
        )
        return unsigned.copy(signatureBase64 = ticketSigner(unsigned))
    }

    private fun audit(
        peerDeviceId: String,
        scope: ConsentScope,
        action: AuditAction,
        detail: String,
        now: Long,
    ) {
        auditLog?.append(
            AuditEntry(
                id = auditIdProvider(),
                timestamp = now,
                peerDeviceId = peerDeviceId,
                scope = scope,
                action = action,
                detail = detail,
            ),
        )
    }

    companion object {
        /**
         * 自动执行会话票据有效期：30 分钟。够单次会话使用，又短到
         * 撤销/过期/出时间段后最多再跑半小时即被续票判定拦下；
         * 长会话由会话层在到期前重新 evaluate 续票（免确认条件仍满足时
         * 无感续上，不满足则停会话/弹确认）。单帧截屏等短会话同样适用，
         * 票据在会话结束时即作废，不因未到期而可复用（nonce 已用记录拦截）。
         */
        const val SESSION_TICKET_TTL_MS: Long = 30 * 60 * 1000L

        /** 票据有效期下限保护（见 issueTicket）。 */
        const val MIN_TICKET_TTL_MS: Long = 60 * 1000L
    }
}

/**
 * 常设授权审计条目构造（双方各记一份，口径统一）。
 *
 * 现有 AuditAction 无常设授权专用动作（本组不改现有文件），映射如下，
 * detail 统一以 "standing:" 前缀打头供筛选，接入层后续加专用枚举时
 * 按前缀迁移即可：
 * - 创建/修改/续期 → GRANTED（detail 注明 event 与版本）
 * - 撤销/到期失效 → STOPPED
 * - 自动执行 → GRANTED（StandingAuthorizer 内部已写，见 evaluate）
 * - 需确认 → REQUESTED（同上）
 * - 一键停止当前会话 → STOPPED（会话层既有审计，detail 注明 standing 来源）
 *
 * detail 只写 ID/版本/开关摘要，禁止写内容、理由原文、密钥。
 */
object StandingAudit {

    fun created(grant: StandingGrant, now: Long, id: String = UUID.randomUUID().toString()) =
        entry(grant, AuditAction.GRANTED, "standing:created", now, id)

    fun modified(grant: StandingGrant, now: Long, id: String = UUID.randomUUID().toString()) =
        entry(grant, AuditAction.GRANTED, "standing:modified", now, id)

    fun renewed(grant: StandingGrant, now: Long, id: String = UUID.randomUUID().toString()) =
        entry(grant, AuditAction.GRANTED, "standing:renewed", now, id)

    fun revoked(grant: StandingGrant, now: Long, id: String = UUID.randomUUID().toString()) =
        entry(grant, AuditAction.STOPPED, "standing:revoked", now, id)

    /** 到期自动失效：主人设备在判定/提醒调度发现过期时记一条（每版本只记一次，调用方去重）。 */
    fun expired(grant: StandingGrant, now: Long, id: String = UUID.randomUUID().toString()) =
        entry(grant, AuditAction.STOPPED, "standing:expired", now, id)

    /** 一键停止由常设授权自动执行的当前会话。 */
    fun sessionStopped(
        grant: StandingGrant,
        scope: ConsentScope,
        now: Long,
        id: String = UUID.randomUUID().toString(),
    ): AuditEntry = AuditEntry(
        id = id,
        timestamp = now,
        peerDeviceId = grant.granteeDeviceId,
        scope = scope,
        action = AuditAction.STOPPED,
        detail = "standing:session-stopped grantId=${grant.grantId} version=${grant.version}",
    )

    private fun entry(
        grant: StandingGrant,
        action: AuditAction,
        event: String,
        now: Long,
        id: String,
    ): AuditEntry = AuditEntry(
        id = id,
        timestamp = now,
        peerDeviceId = grant.granteeDeviceId,
        // scope 字段无「多功能」取值：以 VAULT_SAVE 占位会误导，故取 scopes 首项，
        // 完整开关摘要在 detail；接入层加专用审计动作时一并修正口径。
        scope = grant.scopes.minByOrNull { it.ordinal } ?: ConsentScope.VAULT_SAVE,
        action = action,
        detail = "$event grantId=${grant.grantId} version=${grant.version} " +
            "scopes=${grant.scopes.map { it.wireName }.sorted().joinToString(",")} " +
            "saveAllowed=${grant.saveAllowed} validity=${grant.validity} " +
            "expiresAt=${grant.expiresAt}",
    )
}
