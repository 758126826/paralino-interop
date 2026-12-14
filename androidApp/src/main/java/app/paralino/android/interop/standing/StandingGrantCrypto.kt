package app.paralino.android.interop.standing

import app.paralino.android.interop.model.ConsentGrant
import kotlinx.serialization.Serializable

/**
 * 常设授权签名/验签与撤销通知（第四阶段追加 D 组）。
 *
 * 签名约定与中继 paralino-relay/server.js 的 grant canonical 完全对齐
 * （已读 server.js canonicalTicket 核对）：
 * - canonical = 固定键序的紧凑 JSON（无空格），UTF-8 字节；
 * - scope 用 wireName（album.read 等），不用枚举名；
 * - saveAllowed 为布尔字面量 true/false（无引号），且一律显式出现
 *   （新签发不走旧票据「缺省省略」的兼容路径）；
 * - 时间为 epoch 毫秒数字；签名 Base64 单独承载，不进 canonical；
 * - 算法 Ed25519：中继以 crypto.verify(null, canonical, SPKI DER 公钥, 签名)
 *   验签，公钥为 SPKI DER 的 Base64。安卓侧实现须产出同一算法/编码，
 *   接入既有加密体系（parasodium 等）时以此为准，不得自创格式。
 *
 * 常设授权 canonical 字段序（固定，勿改；改序 = 全部旧签名失效）：
 * ```
 * {"type":"standing-grant","grantId":...,"ownerDeviceId":...,"granteeDeviceId":...,
 *  "scopes":["album.read",...],"saveAllowed":false,"validity":"DAYS_30",
 *  "issuedAt":...,"expiresAt":...|null,
 *  "allowedTimeWindow":{"startMinuteOfDay":480,"endMinuteOfDay":1320,"timeZoneId":"Asia/Shanghai"}|null,
 *  "version":1,"revoked":false,"revokedAt":...|null}
 * ```
 * - scopes 按 wireName 字典序排序后输出，与集合迭代顺序无关；
 * - null 一律显式输出（expiresAt/revokedAt/allowedTimeWindow），
 *   与 JSON.stringify 对 null 的输出一致，杜绝「删字段」篡改；
 * - 首字段 type 做域分隔：常设授权、撤销通知、会话票据三类签名互不可挪用。
 *
 * 现状说明：中继目前只有会话票据的 POST /grant/verify，尚无常设授权端点。
 * 本文件先把 canonical 与消息模型定死，服务器侧按 STANDING.md 的端点建议
 * 实现后即可直接验签；在此之前对方设备验签已足够支撑镜像与撤销通知，
 * 服务器只是辅助（真实执行判定永远在主人设备上）。
 *
 * 铁律：私钥只在主人设备上。签名接口只应被主人本机设置流程调用；
 * 远程命令不得触发签名创建/扩大授权。对方与服务器只验签、不签发。
 */

/** 主人设备私钥签名接口，由上层用既有加密体系实现并注入。 */
interface StandingSigner {
    /** 对 canonical 字节签名，返回 Base64 签名。实现不得把私钥带出安全存储。 */
    fun sign(canonicalBytes: ByteArray): String
}

/** 验签接口：对方设备与服务器用配对时钉住的主人公钥验签。 */
interface StandingVerifier {
    /**
     * 校验 [signatureBase64] 确为 [ownerPublicKeyBase64] 对应私钥对
     * [canonicalBytes] 的签名。公钥编码与中继一致：SPKI DER 的 Base64。
     * 实现不得只做格式检查；任何异常/格式问题返回 false（fail-closed）。
     */
    fun verify(
        canonicalBytes: ByteArray,
        signatureBase64: String,
        ownerPublicKeyBase64: String,
    ): Boolean
}

/** canonical 字节构造。全部手写拼接以保证键序/字面量与中继 JSON.stringify 逐字节一致。 */
object StandingCanonical {

    /** 常设授权 canonical（字段序见文件头注释）。签名/验签都只认这一份字节。 */
    fun standingGrantBytes(grant: StandingGrant): ByteArray {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"type\":\"standing-grant\"")
        sb.append(",\"grantId\":").append(jsonString(grant.grantId))
        sb.append(",\"ownerDeviceId\":").append(jsonString(grant.ownerDeviceId))
        sb.append(",\"granteeDeviceId\":").append(jsonString(grant.granteeDeviceId))
        sb.append(",\"scopes\":[")
        sb.append(
            grant.scopes.map { it.wireName }.sorted()
                .joinToString(",") { jsonString(it) },
        )
        sb.append(']')
        sb.append(",\"saveAllowed\":").append(grant.saveAllowed)
        sb.append(",\"validity\":").append(jsonString(grant.validity.name))
        sb.append(",\"issuedAt\":").append(grant.issuedAt)
        sb.append(",\"expiresAt\":").append(grant.expiresAt?.toString() ?: "null")
        sb.append(",\"allowedTimeWindow\":")
        val window = grant.allowedTimeWindow
        if (window == null) {
            sb.append("null")
        } else {
            sb.append('{')
            sb.append("\"startMinuteOfDay\":").append(window.startMinuteOfDay)
            sb.append(",\"endMinuteOfDay\":").append(window.endMinuteOfDay)
            sb.append(",\"timeZoneId\":").append(jsonString(window.timeZoneId))
            sb.append('}')
        }
        sb.append(",\"version\":").append(grant.version)
        sb.append(",\"revoked\":").append(grant.revoked)
        sb.append(",\"revokedAt\":").append(grant.revokedAt?.toString() ?: "null")
        sb.append('}')
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /** 撤销通知 canonical（字段序固定，见 [StandingRevocationNotice]）。 */
    fun revocationNoticeBytes(notice: StandingRevocationNotice): ByteArray {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"type\":\"standing-revocation\"")
        sb.append(",\"grantId\":").append(jsonString(notice.grantId))
        sb.append(",\"ownerDeviceId\":").append(jsonString(notice.ownerDeviceId))
        sb.append(",\"granteeDeviceId\":").append(jsonString(notice.granteeDeviceId))
        sb.append(",\"version\":").append(notice.version)
        sb.append(",\"revokedAt\":").append(notice.revokedAt)
        sb.append('}')
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * 会话票据 canonical，与中继 server.js canonicalTicket 逐字节一致：
     * `{"issuer":...,"subject":...,"scope":...,"notBefore":...,"expiresAt":...,"nonce":...,"saveAllowed":true|false}`
     * saveAllowed 一律显式输出（新签发口径），scope 用 wireName。
     * StandingAuthorizer 签发自动执行票据时经 [ticketSigner] 走这里，
     * 保证自动票据与手动确认票据同格式、同验签路径。
     */
    fun consentTicketBytes(ticket: ConsentGrant): ByteArray {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"issuer\":").append(jsonString(ticket.issuer))
        sb.append(",\"subject\":").append(jsonString(ticket.subject))
        sb.append(",\"scope\":").append(jsonString(ticket.scope.wireName))
        sb.append(",\"notBefore\":").append(ticket.notBefore)
        sb.append(",\"expiresAt\":").append(ticket.expiresAt)
        sb.append(",\"nonce\":").append(jsonString(ticket.nonce))
        sb.append(",\"saveAllowed\":").append(ticket.saveAllowed)
        sb.append('}')
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * JSON 字符串字面量，转义规则与 JSON.stringify 对齐：
     * 引号/反斜杠转义，控制字符用 \b \f \n \r \t 或 \u00XX，
     * 其余字符（含非 ASCII）原样输出、最终 UTF-8 编码。
     */
    private fun jsonString(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') {
                    sb.append("\\u")
                    sb.append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}

/** 签名/验签门面：结构校验与签名校验绑在一起，调用方不要绕过直接用裸接口放行。 */
object StandingGrantCrypto {

    /**
     * 主人本机签名草稿，返回带签名的授权。草稿结构非法直接抛
     * [IllegalArgumentException]——签一份非法授权只会让各方判定不一致。
     */
    fun signGrant(draft: StandingGrant, signer: StandingSigner): StandingGrant {
        val problems = draft.validate(requireSignature = false)
        require(problems.isEmpty()) { "cannot sign invalid standing grant: $problems" }
        return draft.copy(
            signatureBase64 = signer.sign(StandingCanonical.standingGrantBytes(draft)),
        )
    }

    /**
     * 验签一份收到的常设授权（对方镜像/服务器登记前调用）：
     * 结构合法 + 签名确由主人公钥对应私钥签发，两者都过才 true。
     * [ownerPublicKeyBase64] 必须来自配对时钉住的主人公钥，
     * 不得用消息自带的公钥（自带公钥 = 谁都能自签自验）。
     */
    fun verifyGrant(
        grant: StandingGrant,
        verifier: StandingVerifier,
        ownerPublicKeyBase64: String,
    ): Boolean {
        if (grant.validate(requireSignature = true).isNotEmpty()) return false
        return runCatching {
            verifier.verify(
                StandingCanonical.standingGrantBytes(grant),
                grant.signatureBase64,
                ownerPublicKeyBase64,
            )
        }.getOrDefault(false)
    }

    /** 主人本机签名撤销通知（通知对方与服务器，见 [StandingRevocationNotice]）。 */
    fun signRevocationNotice(
        draft: StandingRevocationNotice,
        signer: StandingSigner,
    ): StandingRevocationNotice {
        require(draft.signatureBase64.isBlank()) { "notice draft already signed" }
        return draft.copy(
            signatureBase64 = signer.sign(StandingCanonical.revocationNoticeBytes(draft)),
        )
    }

    /** 验签撤销通知；公钥口径同 [verifyGrant]（配对钉住，不得自带）。 */
    fun verifyRevocationNotice(
        notice: StandingRevocationNotice,
        verifier: StandingVerifier,
        ownerPublicKeyBase64: String,
    ): Boolean {
        if (notice.validate().isNotEmpty()) return false
        return runCatching {
            verifier.verify(
                StandingCanonical.revocationNoticeBytes(notice),
                notice.signatureBase64,
                ownerPublicKeyBase64,
            )
        }.getOrDefault(false)
    }

    /**
     * 适配 StandingAuthorizer 的票据签名 lambda：
     * 输入未签名票据（signatureBase64 为空），输出 Base64 签名。
     */
    fun ticketSigner(signer: StandingSigner): (ConsentGrant) -> String =
        { ticket -> signer.sign(StandingCanonical.consentTicketBytes(ticket)) }

    /** 适配 StandingGrantStore.revokeLocal 的 signer lambda。 */
    fun grantSigner(signer: StandingSigner): (StandingGrant) -> String =
        { draft -> signGrant(draft, signer).signatureBase64 }
}

/**
 * 撤销通知：主人撤销常设授权后，通知对方设备与服务器的签名消息。
 *
 * - [version] 是撤销后授权的版本号（撤销前 +1），防重放依据：
 *   接收方只接受 version 大于本地已知版本的通知（见 [acceptance]）；
 *   等版视为重复投递（幂等忽略），小版视为旧通知重放（拒绝）。
 * - 通知只表达「撤销」这一件事，不能创建/扩大授权；对方收到后更新镜像
 *   墓碑并停掉相关会话预期，服务器收到后登记撤销、后续票据校验可参考。
 * - 通知丢失不影响安全性：主人本机撤销落盘即时生效，自动执行判定只看
 *   主人本机存储；通知只是让对方/服务器尽快知道，避免对方白发命令。
 * - 建议与完整撤销版 StandingGrant 一并发送（对方可直接 putVerifiedMirror
 *   更新墓碑），通知本身是给服务器的轻量登记消息。
 */
@Serializable
data class StandingRevocationNotice(
    val grantId: String,
    val ownerDeviceId: String,
    val granteeDeviceId: String,
    /** 撤销后授权版本号（严格大于撤销前版本）。 */
    val version: Long,
    val revokedAt: Long,
    val signatureBase64: String = "",
) {
    fun validate(): List<String> {
        val problems = mutableListOf<String>()
        if (grantId.isBlank()) problems += "grantId blank"
        if (ownerDeviceId.isBlank()) problems += "ownerDeviceId blank"
        if (granteeDeviceId.isBlank()) problems += "granteeDeviceId blank"
        if (ownerDeviceId == granteeDeviceId) problems += "owner == grantee"
        if (version < 2) problems += "revocation version < 2 (revoke increments from >=1)"
        if (revokedAt <= 0) problems += "revokedAt <= 0"
        if (signatureBase64.isBlank()) problems += "signature blank"
        return problems
    }

    /** 接收方防重放判定。[lastSeenVersion] 为本地已知该授权的最高版本，无记录传 0。 */
    fun acceptance(lastSeenVersion: Long): Acceptance = when {
        version > lastSeenVersion -> Acceptance.ACCEPT
        version == lastSeenVersion -> Acceptance.DUPLICATE
        else -> Acceptance.STALE_REPLAY
    }

    enum class Acceptance {
        /** 新撤销，更新墓碑。 */
        ACCEPT,

        /** 重复投递，幂等忽略。 */
        DUPLICATE,

        /** 旧通知重放，拒绝（且不应改变任何状态）。 */
        STALE_REPLAY,
    }

    companion object {
        /** 由已撤销的授权版本生成通知草稿（未签名，签名走 StandingGrantCrypto）。 */
        fun draftFrom(revokedGrant: StandingGrant): StandingRevocationNotice {
            check(revokedGrant.revoked && revokedGrant.revokedAt != null) {
                "grant ${revokedGrant.grantId} is not revoked"
            }
            return StandingRevocationNotice(
                grantId = revokedGrant.grantId,
                ownerDeviceId = revokedGrant.ownerDeviceId,
                granteeDeviceId = revokedGrant.granteeDeviceId,
                version = revokedGrant.version,
                revokedAt = revokedGrant.revokedAt,
                signatureBase64 = "",
            )
        }
    }
}
