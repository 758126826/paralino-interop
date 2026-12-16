package app.paralino.android.interop.audit

import app.paralino.android.utils.L10n

import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.model.ConsentScope

/**
 * 对方操作痕迹的统一口径（个人授权信息展示 + 中继审计上报共用）：
 * - 每条痕迹必须能回答：谁（备注/脱敏账号尾号/设备尾号）、
 *   何时、什么功能、什么动作、什么结果、保存了什么标识。
 * - 标识只用文字（文件名/时间/编号尾号/标题），清洗掉路径、
 *   控制字符与疑似完整手机号/邮箱，绝不带内容本身。
 * - 本机审计与中继审计合并展示：同一动作双侧各记一份时按
 *   （对方设备+功能+动作+内容标识/详情，时间窗内）去重，
 *   保留信息更全的一条（优先带脱敏账号/内容标识的）。
 */
object AuditTrail {

    const val ACTOR_PEER = "peer"
    const val ACTOR_SELF = "self"
    const val ACTOR_SYSTEM = "system"

    /** 结果枚举（与中继 PEER_AUDIT_RESULTS 一致）。 */
    val RESULTS = setOf(
        L10n.t("成功"), L10n.t("已同意"), L10n.t("已拒绝"), L10n.t("已停止"), L10n.t("失败"), L10n.t("等待对方"),
        L10n.t("已保存"), L10n.t("已查看"), L10n.t("已删除"), L10n.t("已导出"), L10n.t("已发送"), L10n.t("已接收"),
    )

    /** 动作默认结果；detail 明示失败/拒绝时以 detail 为准。 */
    fun resultOf(action: AuditAction, detail: String = ""): String {
        val d = detail
        return when {
            action == AuditAction.REJECTED -> L10n.t("已拒绝")
            action == AuditAction.STOPPED -> L10n.t("已停止")
            action == AuditAction.REQUESTED -> L10n.t("等待对方")
            action == AuditAction.GRANTED -> L10n.t("已同意")
            action == AuditAction.VAULT_SAVED ->
                if (d.contains("rejected") || d.contains("拒绝") ||
                    d.contains("失败")
                ) {
                    L10n.t("失败")
                } else {
                    L10n.t("已保存")
                }
            action == AuditAction.VAULT_VIEWED -> L10n.t("已查看")
            action == AuditAction.VAULT_DELETED -> L10n.t("已删除")
            action == AuditAction.VAULT_EXPORTED -> L10n.t("已导出")
            action == AuditAction.VIEWED -> when {
                d.contains("拒绝") || d.contains("未自动发送") -> L10n.t("已拒绝")
                d.contains("失败") || d.contains("没发出去") -> L10n.t("失败")
                d.startsWith("发送") || d.startsWith("回传") -> L10n.t("已发送")
                d.startsWith("收到") -> L10n.t("已接收")
                else -> L10n.t("已查看")
            }
            d.contains("失败") -> L10n.t("失败")
            else -> L10n.t("成功")
        }
    }

    /** 结果清洗：只认枚举内取值，其余按动作推导。 */
    fun sanitizeResult(
        raw: String,
        action: AuditAction,
        detail: String = "",
    ): String = raw.trim().takeIf { it in RESULTS }
        ?: resultOf(action, detail)

    /**
     * 内容标识/详情清洗：只留文件名尾段、去控制字符、把疑似
     * 完整手机号/卡号（11 位以上数字串）与完整邮箱打码到尾号，
     * 限长。保存标识（文件名+拍摄时间）不受影响。
     */
    fun sanitizeText(
        raw: String,
        maxLen: Int = 180,
        stripPath: Boolean = false,
    ): String =
        (if (stripPath) {
            raw.substringAfterLast('/').substringAfterLast('\\')
        } else {
            raw
        })
            .map { if (it.isISOControl()) ' ' else it }
            .joinToString("")
            .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")) { m ->
                val v = m.value
                "${v.first()}***@${v.substringAfter('@')}"
            }
            .replace(Regex("\\d{11,}")) { m -> "***${m.value.takeLast(4)}" }
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLen)

    /**
     * 脱敏账号清洗：只认已掩码形（手机号 ****1234 / 邮箱
     * a***@域名，旧「手机号尾号1234」归一）；完整手机号/邮箱
     * 一律转掩码或丢弃，绝不原样上屏。
     */
    fun sanitizeAccountMasked(raw: String): String {
        val v = raw.trim().take(80)
        return when {
            Regex("^手机号 \\*\\*\\*\\*\\d{4}$").matches(v) -> v
            Regex("^手机号尾号\\d{4}$").matches(v) ->
                L10n.t("手机号 ****") + v.takeLast(4)
            Regex("^邮箱 [A-Za-z0-9]\\*\\*\\*@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
                .matches(v) -> v
            Regex("^[A-Za-z0-9]\\*\\*\\*@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
                .matches(v) -> L10n.tp(L10n.t("邮箱 "), (v))
            Regex("^\\d{11}$").matches(v) -> L10n.t("手机号 ****") + v.takeLast(4)
            Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
                .matches(v) -> L10n.tp(L10n.t("邮箱 "), (v.first()), "***@", (v.substringAfter('@')))
            else -> ""
        }
    }

    /** 功能中文名：互通 scope 用线缆名映射，中继扩展类一并覆盖。 */
    fun scopeTitle(scopeWire: String): String = when (scopeWire) {
        ConsentScope.ALBUM_READ.wireName -> L10n.t("相册")
        ConsentScope.SCREEN_LIVE.wireName -> L10n.t("实时屏幕")
        ConsentScope.SCREEN_CAPTURE.wireName -> L10n.t("截屏")
        ConsentScope.LOCATION_SHARE.wireName -> L10n.t("位置")
        ConsentScope.CAMERA_FRONT.wireName -> L10n.t("前置摄像头")
        ConsentScope.CAMERA_BACK.wireName -> L10n.t("后置摄像头")
        ConsentScope.MIC_LIVE.wireName -> L10n.t("麦克风")
        ConsentScope.APPS_USAGE.wireName -> L10n.t("应用情况")
        ConsentScope.DEVICE_STATUS.wireName -> L10n.t("设备状态")
        ConsentScope.CLIPBOARD_SHARE.wireName -> L10n.t("剪贴板")
        ConsentScope.FILE_SEND.wireName -> L10n.t("文件")
        ConsentScope.VOICE_MESSAGE.wireName -> L10n.t("语音消息")
        ConsentScope.CALL_AUDIO.wireName -> L10n.t("语音通话")
        ConsentScope.CALL_VIDEO.wireName -> L10n.t("视频通话")
        ConsentScope.VAULT_SAVE.wireName -> L10n.t("保险库保存")
        "friend" -> L10n.t("好友")
        "bind" -> L10n.t("设备绑定")
        "group" -> L10n.t("群组")
        "standing" -> L10n.t("长期授权")
        "sos" -> "SOS"
        "chat" -> L10n.t("聊天")
        else -> scopeWire
    }

    fun actionTitle(action: AuditAction): String = when (action) {
        AuditAction.REQUESTED -> L10n.t("发起申请")
        AuditAction.GRANTED -> L10n.t("已同意/已授权")
        AuditAction.REJECTED -> L10n.t("已拒绝")
        AuditAction.STARTED -> L10n.t("开始共享/查看")
        AuditAction.STOPPED -> L10n.t("已停止")
        AuditAction.VIEWED -> L10n.t("查看")
        AuditAction.CAPTURED -> L10n.t("截屏")
        AuditAction.VAULT_SAVED -> L10n.t("保存到保险库")
        AuditAction.VAULT_VIEWED -> L10n.t("查看保险库")
        AuditAction.VAULT_DELETED -> L10n.t("删除保险库内容")
        AuditAction.VAULT_EXPORTED -> L10n.t("导出保险库内容")
    }

    /** 筛选分类：全部/查看/保存/停止/拒绝/申请。 */
    enum class Category(val title: String) {
        ALL(L10n.t("全部")),
        VIEW(L10n.t("查看")),
        SAVE(L10n.t("保存")),
        STOP(L10n.t("停止")),
        REJECT(L10n.t("拒绝")),
        REQUEST(L10n.t("申请")),
    }

    fun categoryOf(action: AuditAction): Category = when (action) {
        AuditAction.VIEWED, AuditAction.STARTED,
        AuditAction.CAPTURED, AuditAction.VAULT_VIEWED,
        -> Category.VIEW
        AuditAction.VAULT_SAVED, AuditAction.VAULT_EXPORTED ->
            Category.SAVE
        AuditAction.STOPPED, AuditAction.VAULT_DELETED ->
            Category.STOP
        AuditAction.REJECTED -> Category.REJECT
        AuditAction.REQUESTED, AuditAction.GRANTED ->
            Category.REQUEST
    }
}

/**
 * 个人授权信息一行展示模型：本机审计与中继审计统一成此形。
 * [peerAccountId] 只用于本机备注查询（账号键），不直接展示；
 * 展示只用备注、[peerAccountMasked] 与设备尾号。
 */
data class AuditDisplayEntry(
    val id: String,
    val timestamp: Long,
    val peerDeviceId: String,
    val peerAccountId: String = "",
    val peerDisplayName: String = "",
    val peerAccountMasked: String = "",
    val scopeWire: String,
    val action: AuditAction,
    val result: String,
    val contentRef: String = "",
    val detail: String = "",
    val actor: String = "",
    /** 来源：local=本机审计，relay=中继审计（对方上报/服务端记录）。 */
    val source: String = "local",
) {
    val scopeTitle: String get() = AuditTrail.scopeTitle(scopeWire)
    val actionTitle: String get() = AuditTrail.actionTitle(action)
    val deviceTail: String
        get() = peerDeviceId.takeLast(6).ifBlank { L10n.t("未知") }

    /** 信息完整度：合并去重时保留更全的一条。 */
    internal fun richness(): Int =
        (if (peerAccountMasked.isNotBlank()) 4 else 0) +
            (if (contentRef.isNotBlank()) 2 else 0) +
            (if (peerDisplayName.isNotBlank()) 1 else 0) +
            (if (detail.isNotBlank()) 1 else 0)
}

fun AuditEntry.toDisplay(): AuditDisplayEntry = AuditDisplayEntry(
    id = id,
    timestamp = timestamp,
    peerDeviceId = peerDeviceId,
    peerAccountMasked = AuditTrail.sanitizeAccountMasked(peerAccountMasked),
    scopeWire = scope.wireName,
    action = action,
    result = AuditTrail.sanitizeResult(result, action, detail),
    contentRef = contentRef,
    detail = detail,
    actor = actor,
    source = "local",
)

/**
 * 合并本机 + 中继痕迹并去重：同一对方设备、同一功能、同一
 * 动作、时间相差 2 分钟内，且内容标识相同/核心相同（如相册
 * 文件名）或详情相同，视为同一动作的双份记录，只留信息更
 * 全的一条。标识对不齐时（如截屏回告标识与保险库标题不同），
 * 本机与中继各一条、相差 30 秒内也按双份合并，但每条最多
 * 吸收一条，避免短时间连存多张时把真痕迹吞掉。
 */
fun mergeAuditDisplay(
    local: List<AuditDisplayEntry>,
    relay: List<AuditDisplayEntry>,
    limit: Int = 200,
): List<AuditDisplayEntry> {
    fun core(ref: String): String =
        ref.substringBefore('·').substringBefore('（').trim()
    val merged = mutableListOf<AuditDisplayEntry>()
    val absorbedCrossSource = mutableListOf<Boolean>()
    for (entry in (local + relay).sortedByDescending { it.timestamp }) {
        var dupIndex = -1
        var crossSourceOnly = false
        for (i in merged.indices) {
            val kept = merged[i]
            if (kept.peerDeviceId.isBlank() ||
                kept.peerDeviceId != entry.peerDeviceId ||
                kept.scopeWire != entry.scopeWire ||
                kept.action != entry.action
            ) {
                continue
            }
            val delta = kotlin.math.abs(kept.timestamp - entry.timestamp)
            if (delta > 120_000L) continue
            val sameRef = kept.contentRef.isNotBlank() &&
                entry.contentRef.isNotBlank() &&
                (kept.contentRef == entry.contentRef ||
                    core(kept.contentRef).let { c ->
                        c.length >= 4 &&
                            (entry.contentRef.contains(c) ||
                                kept.contentRef.contains(
                                    core(entry.contentRef),
                                ))
                    })
            val sameDetail = kept.detail.isNotBlank() &&
                kept.detail == entry.detail
            if (sameRef || sameDetail) {
                dupIndex = i
                crossSourceOnly = false
                break
            }
            if (delta <= 30_000L && kept.source != entry.source &&
                !absorbedCrossSource[i]
            ) {
                dupIndex = i
                crossSourceOnly = true
                break
            }
        }
        if (dupIndex < 0) {
            merged.add(entry)
            absorbedCrossSource.add(false)
        } else {
            if (crossSourceOnly) absorbedCrossSource[dupIndex] = true
            // 双份合并字段互补：本机条目胜出也不能丢中继条目的
            // 脱敏账号/昵称，反之亦然。
            val kept = merged[dupIndex]
            val base = if (entry.richness() > kept.richness()) entry else kept
            val other = if (base === entry) kept else entry
            merged[dupIndex] = base.copy(
                peerAccountId = base.peerAccountId.ifBlank { other.peerAccountId },
                peerDisplayName = base.peerDisplayName
                    .ifBlank { other.peerDisplayName },
                peerAccountMasked = base.peerAccountMasked
                    .ifBlank { other.peerAccountMasked },
                contentRef = base.contentRef.ifBlank { other.contentRef },
                detail = base.detail.ifBlank { other.detail },
            )
        }
        if (merged.size >= limit) break
    }
    return merged
}
