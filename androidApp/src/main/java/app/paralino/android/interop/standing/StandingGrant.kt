package app.paralino.android.interop.standing

import app.paralino.android.interop.model.ConsentScope
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.Serializable

/**
 * 常设授权（standing authorization）数据模型（第四阶段追加 D 组）。
 *
 * 定位：设备主人在配对/添加设备时，一次性在本机设置「这个人可以在哪些功能上
 * 不再弹我方确认窗」。覆盖范围内的命令到达后直接执行（见 StandingAuthorizer），
 * 超出范围（未开功能/未同意保存/已过期/不在时间段/已撤销）才弹我方确认窗。
 *
 * 铁律（不可违背）：
 * - 常设授权只免「我方确认窗」，不免系统硬弹窗：
 *   屏幕共享/单帧截屏的 MediaProjection 系统弹窗每次会话必弹，任何常设授权、
 *   票据、白名单都不能绕过（Android 系统强制，应用层无合法绕法）。
 *   摄像头/麦克风/相册/定位/使用情况访问是系统权限：主人首次在系统弹窗授予后，
 *   后续会话系统不再弹；但那是系统权限的状态，不是常设授权免除的——
 *   主人在系统设置里撤掉权限后，常设授权再全也开不了对应功能。
 * - 常设授权只能由设备主人本人在本机设置/修改/撤销。远程命令（唤醒命令、
 *   信令消息、对方发来的任何数据）不得创建或扩大授权；对方与服务器拿到的
 *   只是主人私钥签名的只读副本（镜像），改一个字节签名即失效。
 * - 免确认不等于静默：自动执行的会话照常有共享中常驻通知 + 状态条
 *   （ui/SharingStatusBar）、双方审计、一键停止当前会话、一键撤销常设授权。
 *   禁止借常设授权做隐藏查看/静默采集。
 * - 保存单独开关：[StandingGrant.saveAllowed] 与十二个功能开关互相独立，
 *   开了查看功能不等于允许保存；保存的会话票据口径与 ConsentModels 一致
 *   （票据 saveAllowed = 常设授权 saveAllowed 与本次请求 saveRequested 的交集）。
 *
 * 与 ConsentGrant 的关系：常设授权是时效策略（临时 1 小时/24 小时/7 天、
 * 30 天/90 天/直至撤销），
 * ConsentGrant 是单次会话的短期票据。常设授权只是「免确认签发票据」的来源之一，
 * 每次自动执行仍签发一张新的短期 ConsentGrant（新 nonce、短有效期），
 * 会话层校验口径不变。详见 STANDING.md。
 *
 * 时间统一 epoch 毫秒（Long），与 ConsentModels/WakeModels 一致。
 * kotlinx.serialization 已在 androidApp 依赖中，可直接用 @Serializable。
 */

/**
 * 常设授权有效期档位。到期自动失效（不再自动执行，回到弹确认窗），可续期。
 * 临时共享档（任务 G 第 9 条，借鉴微信位置共享/临时授权时效）：
 * 1 小时 / 24 小时 / 7 天，到点自动过期，不用记得手动撤销；
 * 与长档共用同一套到期判定、签名与 relay 校验，只是时长不同。
 */
@Serializable
enum class StandingValidity {
    /** 临时共享 1 小时。 */
    HOUR_1,

    /** 临时共享 24 小时。 */
    HOURS_24,

    /** 临时共享 7 天。 */
    DAYS_7,

    /** 30 天。 */
    DAYS_30,

    /** 90 天。 */
    DAYS_90,

    /** 长期，直至主人撤销。[StandingGrant.expiresAt] 必须为 null。 */
    UNTIL_REVOKED;

    /** 有效时长毫秒；[UNTIL_REVOKED] 为 null（无到期时间）。 */
    val durationMs: Long?
        get() = when (this) {
            HOUR_1 -> 60L * 60 * 1000
            HOURS_24 -> 24L * 60 * 60 * 1000
            DAYS_7 -> 7L * 24 * 60 * 60 * 1000
            DAYS_30 -> 30L * 24 * 60 * 60 * 1000
            DAYS_90 -> 90L * 24 * 60 * 60 * 1000
            UNTIL_REVOKED -> null
        }
}

/**
 * 可选的每日允许时间段（主人本地时间），如每天 08:00–22:00。
 * 为 null 表示全天允许（不设时间段限制）。
 *
 * - [startMinuteOfDay]/[endMinuteOfDay]：0..1439（00:00..23:59），分钟粒度。
 * - 区间左闭右开：[start, end)。08:00–22:00 表示 08:00:00 起允许、
 *   22:00:00 起不再允许。
 * - 跨夜：start > end 表示跨午夜，如 22:00–06:00 = 当晚 22:00 到次日 06:00。
 *   end = 0 表示到午夜为止（22:00–00:00）。
 * - start == end 不合法（语义含糊：全天还是空集？）：全天请用 null，
 *   完全不允许请撤销授权或关掉全部功能，不要用等值时间段表达。
 * - [timeZoneId] 显式存 IANA 时区（如 "Asia/Shanghai"），以主人设置时的
 *   设备时区为准：主人出差换时区后，时间段仍按存下的时区判定，不随设备
 *   当前时区漂移；要改时区由主人在本机编辑授权（版本递增、重新签名）。
 *   夏令时切换日，墙上时间判定以 java.time 的时区规则为准（跳时/回拨
 *   当天窗口长度会相应增减一小时，属预期行为，见 STANDING.md）。
 */
@Serializable
data class AllowedTimeWindow(
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val timeZoneId: String,
) {
    /** 是否跨夜（start > end）。 */
    val crossesMidnight: Boolean
        get() = startMinuteOfDay > endMinuteOfDay

    /** 结构校验，返回问题列表，空列表 = 合法。 */
    fun validate(): List<String> {
        val problems = mutableListOf<String>()
        if (startMinuteOfDay !in 0..1439) problems += "startMinuteOfDay out of range"
        if (endMinuteOfDay !in 0..1439) problems += "endMinuteOfDay out of range"
        if (startMinuteOfDay == endMinuteOfDay) {
            problems += "start == end ambiguous (use null window for all-day)"
        }
        if (timeZoneId.isBlank() || timeZoneId !in ZoneId.getAvailableZoneIds()) {
            problems += "unknown timeZoneId"
        }
        return problems
    }

    /**
     * [now]（epoch 毫秒）是否落在时间段内。调用前应先 [validate] 通过；
     * 时区非法时按不允许处理（fail-closed，宁可弹确认窗也不自动执行）。
     */
    fun contains(now: Long): Boolean {
        val zone = runCatching { ZoneId.of(timeZoneId) }.getOrNull() ?: return false
        val local = Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
        val minute = local.hour * 60 + local.minute
        return if (crossesMidnight) {
            minute >= startMinuteOfDay || minute < endMinuteOfDay
        } else {
            minute >= startMinuteOfDay && minute < endMinuteOfDay
        }
    }

    /**
     * 假设 [now] 在时间段内，返回本段结束的近似 epoch 毫秒（供会话票据
     * 有效期封顶：票据不能活过时间段结束）。不在段内返回 null。
     *
     * 近似说明：按剩余墙上分钟数换算，夏令时跳变当晚可能差一小时；
     * 会话层在票据到期时重新走 StandingAuthorizer 判定，判定本身用
     * [contains] 精确计算，故近似误差最多让会话提前结束或多跑到下一次
     * 重新判定，不会把「段外」误判成「段内」放行新会话。
     */
    fun windowEndApproxMs(now: Long): Long? {
        if (!contains(now)) return null
        val zone = ZoneId.of(timeZoneId)
        val local = Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
        val minute = local.hour * 60 + local.minute
        val remainingMinutes = (endMinuteOfDay - minute + 24 * 60) % (24 * 60)
        val elapsedInMinuteMs = local.second * 1000L + local.nano / 1_000_000L
        return now + remainingMinutes * 60_000L - elapsedInMinuteMs
    }

    companion object {
        /** 由 "08:00" 形式构造；格式非法抛 [IllegalArgumentException]。 */
        fun of(startHhMm: String, endHhMm: String, timeZoneId: String): AllowedTimeWindow =
            AllowedTimeWindow(
                startMinuteOfDay = parseHhMm(startHhMm),
                endMinuteOfDay = parseHhMm(endHhMm),
                timeZoneId = timeZoneId,
            )

        private fun parseHhMm(value: String): Int {
            val parts = value.split(":")
            require(parts.size == 2) { "expected HH:mm, got '$value'" }
            val hour = parts[0].toIntOrNull() ?: throw IllegalArgumentException("bad hour in '$value'")
            val minute = parts[1].toIntOrNull() ?: throw IllegalArgumentException("bad minute in '$value'")
            require(hour in 0..23 && minute in 0..59) { "HH:mm out of range: '$value'" }
            return hour * 60 + minute
        }
    }
}

/**
 * 一份常设授权：主人设备（[ownerDeviceId]）授予对方设备（[granteeDeviceId]）
 * 的长期免确认策略。每个 (owner, grantee) 设备对最多一份现行授权，
 * 修改/续期/撤销都产生新 [version]（单调递增），旧版本回放一律拒绝
 * （见 StandingGrantStore）。
 *
 * [scopes] 是十二个功能逐项开关的结果，只允许十二个功能 scope
 * （ALBUM_READ/SCREEN_LIVE/SCREEN_CAPTURE/LOCATION_SHARE/CAMERA_FRONT/
 * CAMERA_BACK/MIC_LIVE/APPS_USAGE/DEVICE_STATUS/CLIPBOARD_SHARE/
 * FILE_SEND/VOICE_MESSAGE）。[ConsentScope.VAULT_SAVE] 不得放入
 * [scopes]：保存是独立开关 [saveAllowed]，不是第九个功能开关，
 * 混入会让「开了保存」与「开了某功能」语义打架，校验直接拒绝。
 *
 * [signatureBase64] 为主人设备私钥对本授权 canonical 字节的签名
 * （字段序与中继 canonicalTicket 同约定，见 StandingGrantCrypto）；
 * 签名前的新草稿该字段为空串，落盘/外发前必须已签名。
 * 对方与服务器用配对时钉住的主人公钥验签；本机决策时本地存储即权威，
 * 但仍建议注入验签防本地文件被篡改（见 StandingAuthorizer）。
 */
@Serializable
data class StandingGrant(
    /** 授权 ID，同一设备对的历次版本共用同一 ID（建议 UUID，创建时生成）。 */
    val grantId: String,
    /** 主人设备 ID（被查看方、授权签发者）。只有这台设备本机能创建/修改/撤销。 */
    val ownerDeviceId: String,
    /** 被授权的对方设备 ID（请求方）。 */
    val granteeDeviceId: String,
    /** 十二个功能逐项开关中已开启的集合；不得含 VAULT_SAVE，不得为空。 */
    val scopes: Set<ConsentScope>,
    /** 是否允许对方把自动执行会话的内容保存到其手机保存库（独立开关，默认关）。 */
    val saveAllowed: Boolean = false,
    val validity: StandingValidity,
    /** 本版本签发时间（epoch 毫秒）。修改/续期产生新版本时更新为当时时间。 */
    val issuedAt: Long,
    /**
     * 到期时间（epoch 毫秒）。[StandingValidity.UNTIL_REVOKED] 必须为 null；
     * 30/90 天档必须非 null 且落在 (issuedAt, issuedAt + 档位时长] 内
     * （允许主人手动缩短，不允许超过档位上限）。
     */
    val expiresAt: Long?,
    /** 可选每日时间段；null = 全天。 */
    val allowedTimeWindow: AllowedTimeWindow? = null,
    /** 版本号，从 1 起，每次修改/续期/撤销 +1。防旧版回放的唯一依据。 */
    val version: Long,
    /** 是否已撤销。撤销即时生效：撤销版本落盘后，任何命令都不再自动执行。 */
    val revoked: Boolean = false,
    /** 撤销时间；[revoked] 为 true 时必须非 null，为 false 时必须为 null。 */
    val revokedAt: Long? = null,
    /** 主人私钥签名（Base64），不参与 canonical 本身。草稿为空串。 */
    val signatureBase64: String = "",
) {
    fun isExpiredAt(now: Long): Boolean = expiresAt != null && now >= expiresAt

    /**
     * 此刻是否处于「可自动执行」的大前提：已生效、未撤销、未过期。
     * 功能开关/保存/时间段的细分判定在 StandingAuthorizer，不要只凭本函数放行。
     */
    fun isActiveAt(now: Long): Boolean =
        !revoked && now >= issuedAt && !isExpiredAt(now)

    /**
     * 续期提醒时刻（epoch 毫秒）：到期前 [RENEWAL_REMIND_BEFORE_MS]。
     * 长期授权与已撤销授权返回 null（不提醒）。提醒策略见 STANDING.md。
     */
    fun renewalReminderAt(): Long? {
        if (revoked) return null
        val exp = expiresAt ?: return null
        // 临时短档（1 小时/24 小时/7 天）提醒提前量按总时长
        // 四分之一封顶，避免一开通就「到期前 7 天」误报提醒。
        val duration = validity.durationMs
        val remindBefore = if (duration != null) {
            minOf(RENEWAL_REMIND_BEFORE_MS, duration / 4)
        } else {
            RENEWAL_REMIND_BEFORE_MS
        }
        return exp - remindBefore
    }

    /** 是否已到续期提醒时刻且尚未过期（供 UI/通知层轮询本地状态时判断）。 */
    fun isRenewalReminderDueAt(now: Long): Boolean {
        val at = renewalReminderAt() ?: return false
        return now >= at && !isExpiredAt(now)
    }

    /**
     * 结构校验（不含签名校验，那是 StandingGrantCrypto 的事）。
     * 返回问题列表，空列表 = 合法。落盘、外发、收到镜像时都必须先过本校验，
     * 任一问题都拒绝处理（fail-closed：回到弹确认窗，绝不自动执行）。
     *
     * [requireSignature] 为 true（默认）时签名为空视为非法；
     * 仅主人本机刚构造、尚未签名的草稿可传 false。
     */
    fun validate(requireSignature: Boolean = true): List<String> {
        val problems = mutableListOf<String>()
        if (grantId.isBlank()) problems += "grantId blank"
        if (ownerDeviceId.isBlank()) problems += "ownerDeviceId blank"
        if (granteeDeviceId.isBlank()) problems += "granteeDeviceId blank"
        if (ownerDeviceId == granteeDeviceId) problems += "owner == grantee"
        if (scopes.isEmpty()) problems += "scopes empty (revoke instead of all-off grant)"
        if (ConsentScope.VAULT_SAVE in scopes) {
            problems += "VAULT_SAVE must not be in scopes (use saveAllowed)"
        }
        val unknownScopes = scopes.filter { it !in STANDING_SCOPES }
        if (unknownScopes.isNotEmpty()) {
            problems += "scopes outside standing features: " +
                unknownScopes.joinToString(",") { it.wireName }
        }
        if (version < 1) problems += "version < 1"
        if (issuedAt <= 0) problems += "issuedAt <= 0"
        when (validity) {
            StandingValidity.UNTIL_REVOKED -> {
                if (expiresAt != null) problems += "UNTIL_REVOKED must have null expiresAt"
            }
            StandingValidity.HOUR_1, StandingValidity.HOURS_24,
            StandingValidity.DAYS_7, StandingValidity.DAYS_30,
            StandingValidity.DAYS_90 -> {
                val exp = expiresAt
                if (exp == null) {
                    problems += "$validity must have expiresAt"
                } else {
                    if (exp <= issuedAt) problems += "expiresAt <= issuedAt"
                    val maxExp = issuedAt + (validity.durationMs ?: 0L)
                    if (exp > maxExp) problems += "expiresAt exceeds $validity duration"
                }
            }
        }
        allowedTimeWindow?.let { window ->
            window.validate().forEach { problems += "allowedTimeWindow: $it" }
        }
        if (revoked && revokedAt == null) problems += "revoked but revokedAt null"
        if (!revoked && revokedAt != null) problems += "revokedAt set but not revoked"
        if (revokedAt != null && revokedAt < issuedAt) problems += "revokedAt < issuedAt"
        if (requireSignature && signatureBase64.isBlank()) problems += "signature blank"
        return problems
    }

    /**
     * 生成撤销版本草稿（未签名）：version +1、revoked = true。
     * 调用方须用主人私钥签名后经 StandingGrantStore 落盘才算生效；
     * 仅构造本对象不产生任何效果。已撤销的授权不得重复撤销。
     */
    fun revokedDraft(now: Long): StandingGrant {
        check(!revoked) { "grant $grantId already revoked" }
        return copy(
            version = version + 1,
            revoked = true,
            revokedAt = now,
            signatureBase64 = "",
        )
    }

    /**
     * 生成修改/续期版本草稿（未签名）：version +1、issuedAt = now、
     * 清除撤销标记（已撤销授权不可经修改复活，须由主人重新创建——
     * 见 [createDraft] 与 STANDING.md）。
     * 参数为 null 表示沿用现值（[allowedTimeWindow] 用哨兵区分「不改」与「改全天」，
     * 故单独用 [clearTimeWindow]）。
     *
     * 到期口径：仅改开关/时间段不顺带续期——[validity] 未变且 [renew] 为 false 时
     * 沿用原 expiresAt（避免主人随手改个开关就把 30 天悄悄重置）；
     * 换档位或显式续期（[renew] = true）才按档位时长从 now 重算。
     * 已过期授权续期同样走本函数（过期不是撤销，可续；撤销不可复活）。
     */
    fun revisedDraft(
        now: Long,
        scopes: Set<ConsentScope>? = null,
        saveAllowed: Boolean? = null,
        validity: StandingValidity? = null,
        allowedTimeWindow: AllowedTimeWindow? = null,
        clearTimeWindow: Boolean = false,
        renew: Boolean = false,
    ): StandingGrant {
        check(!revoked) { "revoked grant $grantId cannot be revised; create a new one" }
        val newValidity = validity ?: this.validity
        val recomputeExpiry = renew || newValidity != this.validity
        return copy(
            scopes = (scopes ?: this.scopes).sortedBy { it.ordinal }.toSet(),
            saveAllowed = saveAllowed ?: this.saveAllowed,
            validity = newValidity,
            issuedAt = now,
            expiresAt = if (recomputeExpiry) {
                newValidity.durationMs?.let { now + it }
            } else {
                expiresAt
            },
            allowedTimeWindow = when {
                clearTimeWindow -> null
                allowedTimeWindow != null -> allowedTimeWindow
                else -> this.allowedTimeWindow
            },
            version = version + 1,
            revoked = false,
            revokedAt = null,
            signatureBase64 = "",
        )
    }

    companion object {
        /** 续期提醒提前量：到期前 7 天首次提醒（另有到期前 1 天与到期当天，见 STANDING.md）。 */
        const val RENEWAL_REMIND_BEFORE_MS: Long = 7L * 24 * 60 * 60 * 1000

        /**
         * 十二个可常设授权的功能 scope（不含 VAULT_SAVE，保存走独立开关），
         * UI 逐项开关按此渲染。一次同意即全开、直至撤销；主人可在设置里
         * 逐项关，关掉的项下次请求回到逐次确认窗，其余项继续免弹。
         */
        val STANDING_SCOPES: List<ConsentScope> = listOf(
            ConsentScope.ALBUM_READ,
            ConsentScope.SCREEN_LIVE,
            ConsentScope.SCREEN_CAPTURE,
            ConsentScope.LOCATION_SHARE,
            ConsentScope.CAMERA_FRONT,
            ConsentScope.CAMERA_BACK,
            ConsentScope.MIC_LIVE,
            ConsentScope.APPS_USAGE,
            ConsentScope.DEVICE_STATUS,
            ConsentScope.CLIPBOARD_SHARE,
            ConsentScope.FILE_SEND,
            ConsentScope.VOICE_MESSAGE,
        )

        /**
         * 主人本机新建授权草稿（未签名，version = 1，expiresAt 按档位计算）。
         * 签名与落盘分别走 StandingGrantCrypto / StandingGrantStore；
         * 远程数据永远不得调用本函数生成授权（见类注释铁律）。
         */
        fun createDraft(
            grantId: String,
            ownerDeviceId: String,
            granteeDeviceId: String,
            scopes: Set<ConsentScope>,
            saveAllowed: Boolean,
            validity: StandingValidity,
            allowedTimeWindow: AllowedTimeWindow?,
            now: Long,
        ): StandingGrant = StandingGrant(
            grantId = grantId,
            ownerDeviceId = ownerDeviceId,
            granteeDeviceId = granteeDeviceId,
            // 按枚举序规范化集合顺序，落盘 JSON 与展示稳定（签名 canonical 另按 wireName 排序）。
            scopes = scopes.sortedBy { it.ordinal }.toSet(),
            saveAllowed = saveAllowed,
            validity = validity,
            issuedAt = now,
            expiresAt = validity.durationMs?.let { now + it },
            allowedTimeWindow = allowedTimeWindow,
            version = 1,
            revoked = false,
            revokedAt = null,
            signatureBase64 = "",
        )
    }
}
