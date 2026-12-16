package app.paralino.android.interop.standing

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.group.DeviceIdentityStore
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.model.ConsentScope
import java.io.File
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 长期授权接线层（第二十七阶段 B）：设置 UI ↔ 本机落盘 ↔ relay 同步。
 *
 * - 落盘：[FileStandingGrantStore]（与 InteropSessionManager 判定侧
 *   同一文件 interop-standing-grants.json），主人本机权威写入，
 *   Ed25519 签名（[StandingIdentityStore]）。保存成功即刻生效：
 *   对方下一次请求命中即免弹直接执行（系统弹窗仍需）。
 * - 同步：保存/撤销后 POST relay /standing/verify 或 /standing/revoke
 *   登记版本与撤销状态（辅助登记，判定永远在本机）。
 *   同步失败不回滚本机授权，但必须如实告诉主人（[StandingSyncResult]），
 *   不得假装已同步。
 * - 只能由主人本机设置 UI 调用；远程命令无任何入口走到这里。
 * - 保存/撤销全程持进程级锁（读现行版本→签名→落盘→读回验签）：
 *   界面保存与弹窗同意补齐并发时不再互相版本冲突被拒。
 * - 身份损坏（私钥丢失/包裹密钥失效）时主人重新保存自动重置身份
 *   重签新版本一次，不再永远「签名失败、授权没有保存」。
 */
class StandingGrantRepository(context: Context) {

    private val appContext = context.applicationContext
    private val deviceIdentity = DeviceIdentityStore(appContext)
    private val standingIdentity = StandingIdentityStore(appContext)

    private fun store(): FileStandingGrantStore = FileStandingGrantStore(
        deviceIdentity.deviceId(),
        File(appContext.filesDir, STORE_FILE_NAME),
    )

    /** 本机发出的全部长期授权（设置页管理列表用），含墓碑。 */
    fun listIssued(): List<StandingGrant> =
        store().listIssuedBy(deviceIdentity.deviceId())
            .sortedByDescending { it.issuedAt }

    /** 本机发给 [peerDeviceId] 的现行授权（含已撤销/已过期墓碑）；无记录 null。 */
    fun load(peerDeviceId: String): StandingGrant? =
        store().get(deviceIdentity.deviceId(), peerDeviceId)

    /** 本机发出的全部授权的对方设备尾号（诊断 deviceId 不匹配用，不回全量 ID）。 */
    fun issuedGranteeTails(): List<String> =
        listIssued().map { it.granteeDeviceId.takeLast(6) }

    /** 授权签名是否验得过（与判定侧同一把 Ed25519 身份钥匙）。 */
    fun verify(grant: StandingGrant): Boolean =
        runCatching { standingIdentity.verify(grant) }.getOrDefault(false)

    /** 落盘文件是否可读（损坏时判定侧按无记录 fail-closed，诊断须明示）。 */
    fun storeReadable(): Boolean =
        runCatching { store().loadAll() }.isSuccess

    /**
     * 保存长期授权：十二项开关 + 保存开关 + 有效期 + 可选时间段一次落盘。
     * 无记录新建 v1；已有未撤销记录改版 v+1（换档位或已过期时重算到期，
     * 仅改开关沿用原到期）；已撤销记录重新开通沿用同一 grantId、v+1
     * （墓碑防回放不丢）。至少开一项，[scopes] 为空直接抛错不落盘。
     */
    fun save(
        peerDeviceId: String,
        scopes: Set<ConsentScope>,
        saveAllowed: Boolean,
        validity: StandingValidity,
        timeWindow: AllowedTimeWindow?,
        now: Long = System.currentTimeMillis(),
        forceRenew: Boolean = false,
    ): StandingGrant = synchronized(SAVE_LOCK) {
        saveLocked(
            peerDeviceId, scopes, saveAllowed, validity, timeWindow,
            now, forceRenew,
        )
    }

    private fun saveLocked(
        peerDeviceId: String,
        scopes: Set<ConsentScope>,
        saveAllowed: Boolean,
        validity: StandingValidity,
        timeWindow: AllowedTimeWindow?,
        now: Long,
        forceRenew: Boolean,
    ): StandingGrant {
        require(scopes.isNotEmpty()) { L10n.t("至少打开一项功能，或点「暂不设置，跳过」") }
        require(ConsentScope.VAULT_SAVE !in scopes) { L10n.t("保存是独立开关，不是功能项") }
        val myId = deviceIdentity.deviceId()
        require(peerDeviceId.isNotBlank() && peerDeviceId != myId) {
            L10n.t("对方设备不正确，不能给自己设置长期授权")
        }
        val window = timeWindow?.also {
            require(it.validate().isEmpty()) { L10n.t("时间段不正确：开始和结束不能相同") }
        }
        // 自愈重试（根治「未保存成功」死循环）：版本冲突/授权编号
        // 对不上时重读现行记录改版重签再落盘，不再把「退出重进
        // 再保存」甩给主人；落盘读回验签不过（公私钥对不一致等
        // 身份半损坏）时主人本机重置身份重签新版本一次。最多三轮，
        // 仍失败才抛具体原因供界面明示 + 手动重试。
        var identityResetDone = false
        var lastRejection: StandingPutResult? = null
        repeat(MAX_SAVE_ATTEMPTS) { attempt ->
            val existing = load(peerDeviceId)
            val draft = when {
                existing == null -> StandingGrant.createDraft(
                    grantId = "sg-" + UUID.randomUUID().toString().replace("-", ""),
                    ownerDeviceId = myId,
                    granteeDeviceId = peerDeviceId,
                    scopes = scopes,
                    saveAllowed = saveAllowed,
                    validity = validity,
                    allowedTimeWindow = window,
                    now = now,
                )
                existing.revoked -> StandingGrant(
                    grantId = existing.grantId,
                    ownerDeviceId = myId,
                    granteeDeviceId = peerDeviceId,
                    scopes = scopes.sortedBy { it.ordinal }.toSet(),
                    saveAllowed = saveAllowed,
                    validity = validity,
                    issuedAt = now,
                    expiresAt = validity.durationMs?.let { now + it },
                    allowedTimeWindow = window,
                    version = existing.version + 1,
                    revoked = false,
                    revokedAt = null,
                    signatureBase64 = "",
                )
                else -> existing.revisedDraft(
                    now = now,
                    scopes = scopes,
                    saveAllowed = saveAllowed,
                    validity = validity,
                    allowedTimeWindow = window,
                    clearTimeWindow = window == null,
                    // 已过期再保存 = 重新生效，必须重算到期；未过期仅改开关不顺带续期。
                    renew = forceRenew || existing.isExpiredAt(now),
                )
            }
            val signed = draft.copy(
                signatureBase64 = signWithIdentityRecovery(draft),
            )
            val result = try {
                store().putLocalAuthoritative(signed)
            } catch (error: Exception) {
                throw IllegalStateException(
                    L10n.t("落盘这一步失败，授权没有保存：")
                        + (error.message ?: error.javaClass.simpleName),
                    error,
                )
            }
            when (result) {
                is StandingPutResult.Accepted -> {
                    val accepted = result.grant
                    // 落盘后立即读回 + 验签：读不回或验不过绝不报成功，
                    // 避免「点了开通以为好了、对方请求还是弹确认窗」。
                    val readBack = load(peerDeviceId)
                    check(
                        readBack != null && readBack.grantId == accepted.grantId
                            && readBack.version == accepted.version,
                    ) { L10n.t("授权已写入但读回不一致，请点重试；若反复出现请重启应用再试") }
                    if (standingIdentity.verify(readBack)) return accepted
                    // 验签不过且还没重置过身份：多半公私钥对不一致
                    // （旧版并发建身份残留），重置后下一轮以新身份
                    // 改版重签；已重置仍不过才如实报错。
                    if (!identityResetDone && attempt < MAX_SAVE_ATTEMPTS - 1) {
                        identityResetDone = true
                        standingIdentity.resetIdentity()
                    } else {
                        throw IllegalStateException(
                            L10n.t("授权已保存但签名校验不过，请点重试重新开通；") +
                                L10n.t("若反复出现请重启应用再试"),
                        )
                    }
                }
                is StandingPutResult.RejectedStaleVersion,
                is StandingPutResult.RejectedGrantIdMismatch -> {
                    // 并发改版抢先落盘：下一轮重读现行版本再改版，
                    // 不让主人退出重进。
                    lastRejection = result
                }
                else -> throw IllegalStateException(
                    L10n.t("长期授权保存被拒绝：") + describePutRejection(result),
                )
            }
        }
        throw IllegalStateException(
            L10n.t("长期授权保存被拒绝：") +
                (lastRejection?.let { describePutRejection(it) }
                    ?: L10n.t("重试多次仍未保存成功，请点重试")),
        )
    }

    /**
     * 一键撤销：撤销版本落盘即刻生效（下一次请求回到逐次确认）。
     * 无记录/已撤销返回 null。正在进行的会话由会话层一键停止，
     * 撤销本身只管以后（UI 文案须区分，见 STANDING.md）。
     */
    fun revoke(
        peerDeviceId: String,
        now: Long = System.currentTimeMillis(),
    ): StandingGrant? = synchronized(SAVE_LOCK) {
        try {
            revokeLocked(peerDeviceId, now)
        } catch (error: StandingIdentityCorruptException) {
            // 身份损坏时撤销也要能落盘：重置身份重签撤销版本一次。
            standingIdentity.resetIdentity()
            revokeLocked(peerDeviceId, now)
        }
    }

    private fun revokeLocked(
        peerDeviceId: String,
        now: Long,
    ): StandingGrant? = store().revokeLocal(
        ownerDeviceId = deviceIdentity.deviceId(),
        granteeDeviceId = peerDeviceId,
        now = now,
        signer = { draft ->
            standingIdentity.signBase64(StandingCanonical.standingGrantBytes(draft))
        },
    )

    /**
     * 签名；身份损坏时主人本机重置身份后重签一次（新版本授权以新
     * 身份为准，旧签名授权随本次改版被取代）。其他签名错误如实抛。
     */
    private fun signWithIdentityRecovery(draft: StandingGrant): String {
        fun signOnce(): String = standingIdentity.signBase64(
            StandingCanonical.standingGrantBytes(draft),
        )
        fun verifies(signature: String): Boolean =
            standingIdentity.verify(draft.copy(signatureBase64 = signature))
        val first = try {
            signOnce()
        } catch (error: StandingIdentityCorruptException) {
            // 身份损坏：主人本机重置后重签（新版本以新身份为准）。
            standingIdentity.resetIdentity()
            return try {
                signOnce()
            } catch (retryError: Exception) {
                throw IllegalStateException(
                    L10n.t("签名这一步失败，授权没有保存：") +
                        (retryError.message ?: retryError.javaClass.simpleName),
                    retryError,
                )
            }
        } catch (error: Exception) {
            throw IllegalStateException(
                L10n.t("签名这一步失败，授权没有保存：") +
                    (error.message ?: error.javaClass.simpleName),
                error,
            )
        }
        if (verifies(first)) return first
        // 签得出但验不过 = 公私钥对不一致（半损坏）：旧代码把这种
        // 授权落盘后读回验签必失败、每次同意都「未保存成功」死
        // 循环。现在落盘前就发现，主人本机重置身份重签一次，
        // 重签仍验不过才如实报错。
        standingIdentity.resetIdentity()
        val second = try {
            signOnce()
        } catch (error: Exception) {
            throw IllegalStateException(
                L10n.t("签名这一步失败，授权没有保存：") +
                    (error.message ?: error.javaClass.simpleName),
                error,
            )
        }
        check(verifies(second)) {
            L10n.t("签名校验不过，授权没有保存，请点重试；若反复出现请重启应用再试")
        }
        return second
    }

    /**
     * 同步到 relay：未撤销走 /standing/verify 登记现行版本，
     * 已撤销走 /standing/revoke 登记撤销（版本防重放）。
     * 本机授权不依赖同步结果；失败返回中文原因供 UI 如实展示。
     */
    suspend fun sync(grant: StandingGrant): StandingSyncResult {
        // 先本机验签：签名与本机身份对不上时发给 relay 只会得到
        // SIGNATURE_INVALID，先在本机说清并指引重新开通重签。
        if (!verify(grant)) {
            return recordSync(
                grant,
                StandingSyncResult.Failed(
                    L10n.t("本机签名校验不过，还没同步到服务器；") +
                        L10n.t("请重新开通一次长期授权重签后再同步"),
                ),
            )
        }
        if (!ServerConfig.isConfigured) {
            return recordSync(
                grant,
                StandingSyncResult.Failed(
                    L10n.t("服务器地址还没配置好，长期授权已保存在本机并已生效，") +
                        L10n.t("只是还没同步到服务器"),
                ),
            )
        }
        // 任务 46-D：relay 只认授权主人本机设备令牌登记或撤销，
        // 陌生人拿授权编号和自签签名也不能冒名登记或撤销。
        val deviceToken = when (
            val tokenResult = GroupClient(appContext).deviceToken()
        ) {
            is GroupResult.Success -> tokenResult.data
            is GroupResult.Failed -> null
        } ?: return recordSync(
            grant,
            StandingSyncResult.Failed(
                L10n.t("本机设备登录状态还没就绪，长期授权已保存在本机") +
                    L10n.t("并已生效，只是还没同步到服务器，稍后点重新同步"),
            ),
        )
        val body = buildJsonObject {
            put("grant", grant.toWireJson())
            put("signature", grant.signatureBase64)
            put("ownerPublicKey", standingIdentity.publicKeySpkiBase64())
        }
        val path = if (grant.revoked) "/standing/revoke" else "/standing/verify"
        val response = try {
            withTimeoutOrNull(SYNC_TIMEOUT_MS) {
                BillingHttp(
                    ServerConfig.serverConfig(
                        authTokenProvider = { deviceToken },
                    ),
                ).postJson(path, body)
            } ?: return recordSync(
                grant,
                StandingSyncResult.Failed(
                    L10n.tp(L10n.t("同步到服务器超时（等了 "), (SYNC_TIMEOUT_MS / 1000), L10n.t(" 秒没回应），")) +
                        L10n.t("长期授权已保存在本机并已生效，可稍后点「重新同步」"),
                ),
            )
        } catch (error: BillingApiException) {
            // relay 撤销/冲突用 HTTP 400/409 + code 回复，保留原码说明，
            // 不再只剩「状态冲突，请刷新后重试」无从排查。
            return recordSync(
                grant,
                StandingSyncResult.Failed(
                    L10n.t("同步到服务器失败（") +
                        describeSyncCode(error.serverCode) +
                        L10n.t("），长期授权已保存在本机并已生效"),
                ),
            )
        } catch (error: Exception) {
            return recordSync(
                grant,
                StandingSyncResult.Failed(
                    L10n.tp(L10n.t("同步到服务器失败（"), (error.message ?: error.javaClass.simpleName), "），") +
                        L10n.t("长期授权已保存在本机并已生效"),
                ),
            )
        }
        val ok = if (grant.revoked) {
            (response["revoked"] as? JsonPrimitive)?.content == "true"
        } else {
            (response["valid"] as? JsonPrimitive)?.content == "true"
        }
        if (ok) return recordSync(grant, StandingSyncResult.Synced)
        val code = response.stringOrNull("code") ?: response.stringOrNull("reason")
        return recordSync(
            grant,
            StandingSyncResult.Failed(
                L10n.tp(L10n.t("服务器没接受这次同步（"), (describeSyncCode(code)), "），") +
                    L10n.t("长期授权已保存在本机并已生效"),
            ),
        )
    }

    /** relay 线缆形：scopes 用 wireName，其余字段与 canonical 同名同值。 */
    private fun StandingGrant.toWireJson(): JsonObject = buildJsonObject {
        put("grantId", grantId)
        put("ownerDeviceId", ownerDeviceId)
        put("granteeDeviceId", granteeDeviceId)
        put(
            "scopes",
            JsonArray(scopes.map { it.wireName }.sorted().map { JsonPrimitive(it) }),
        )
        put("saveAllowed", saveAllowed)
        put("validity", validity.name)
        put("issuedAt", issuedAt)
        if (expiresAt == null) put("expiresAt", JsonNull) else put("expiresAt", expiresAt)
        val window = allowedTimeWindow
        if (window == null) {
            put("allowedTimeWindow", JsonNull)
        } else {
            put(
                "allowedTimeWindow",
                buildJsonObject {
                    put("startMinuteOfDay", window.startMinuteOfDay)
                    put("endMinuteOfDay", window.endMinuteOfDay)
                    put("timeZoneId", window.timeZoneId)
                },
            )
        }
        put("version", version)
        put("revoked", revoked)
        if (revokedAt == null) put("revokedAt", JsonNull) else put("revokedAt", revokedAt)
    }

    /** 最近一次同步状态文案（管理页/设置页展示）；从未同步返回 null。 */
    fun lastSyncText(grantId: String): String? {
        val prefs = appContext.getSharedPreferences(
            SYNC_PREFS_NAME, Context.MODE_PRIVATE,
        )
        val raw = prefs.getString("grant:$grantId", null) ?: return null
        val parts = raw.split("|", limit = 3)
        if (parts.size < 2) return null
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
            .format(java.util.Date(parts[1].toLongOrNull() ?: return null))
        return if (parts[0] == "ok") {
            L10n.tp(L10n.t("已同步到服务器 · "), (time))
        } else {
            L10n.tp(L10n.t("还没同步成功 · "), (time)) + (parts.getOrNull(2)?.let { "：$it" } ?: "")
        }
    }

    private fun recordSync(
        grant: StandingGrant,
        result: StandingSyncResult,
    ): StandingSyncResult {
        val now = System.currentTimeMillis()
        val value = when (result) {
            StandingSyncResult.Synced -> "ok|$now|"
            is StandingSyncResult.Failed -> "fail|$now|" + result.message
        }
        appContext.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("grant:${grant.grantId}", value).apply()
        return result
    }

    /** 最近一次自检报告（界面展示）；从未自检返回 null。 */
    fun lastSelfCheck(peerDeviceId: String?): StandingSelfCheckReport? =
        StandingSelfCheckStore.load(appContext, peerDeviceId)

    /**
     * 全链路自检：身份签名/验签 → 本机授权落盘读回 → 授权验签 →
     * 免弹判定干跑 → relay 同步（生效授权真同步登记；无授权只查
     * 服务器连通，不写登记）。逐项给结果并落盘最近一次报告。
     * 干跑用占位票据签名，不签发真票据、不发通知、不执行任何功能。
     */
    suspend fun selfCheck(peerDeviceId: String?): StandingSelfCheckReport {
        val now = System.currentTimeMillis()
        val items = mutableListOf<StandingSelfCheckItem>()

        val probeError = withContextIo { standingIdentity.probeSignVerify() }
        items += StandingSelfCheckItem(
            name = L10n.t("签名/验签"),
            ok = probeError == null,
            detail = probeError ?: L10n.t("本机长期授权身份签名、验签正常"),
        )

        val grant = peerDeviceId?.let { runCatching { load(it) }.getOrNull() }
        if (peerDeviceId == null) {
            items += StandingSelfCheckItem(
                name = L10n.t("本机授权"), ok = true,
                detail = L10n.t("未指定设备，只查身份与服务器"),
            )
        } else if (grant == null) {
            items += StandingSelfCheckItem(
                name = L10n.t("本机授权"), ok = false,
                detail = L10n.t("本机没有这台设备的长期授权记录，请先点「开通常设授权」"),
            )
        } else {
            val problems = grant.validate(requireSignature = true)
            items += StandingSelfCheckItem(
                name = L10n.t("落盘读回"),
                ok = problems.isEmpty(),
                detail = if (problems.isEmpty()) {
                    L10n.tp(L10n.t("已开 "), (grant.scopes.size), L10n.t(" 项 · 版本 v"), (grant.version)) +
                        (if (grant.revoked) L10n.t(" · 已撤销") else "") +
                        (if (grant.allowedTimeWindow == null) {
                            L10n.t(" · 全天")
                        } else {
                            L10n.t(" · 限定时间段")
                        })
                } else {
                    L10n.t("记录不完整：") + problems.joinToString("、")
                },
            )
            val verified = runCatching { standingIdentity.verify(grant) }
                .getOrDefault(false)
            items += StandingSelfCheckItem(
                name = L10n.t("授权验签"),
                ok = verified,
                detail = if (verified) {
                    L10n.t("授权签名有效，对方请求命中时可免弹")
                } else {
                    L10n.t("授权签名验不过，会回到逐次确认窗，请重新开通")
                },
            )
            items += dryRunItem(grant, now)
        }

        items += relayItem(grant)
        val report = StandingSelfCheckReport(
            checkedAtMs = now,
            peerDeviceId = peerDeviceId,
            grantVersion = grant?.version,
            items = items,
        )
        StandingSelfCheckStore.save(appContext, report)
        return report
    }

    /** 免弹判定干跑：拿已开的第一项功能模拟对方请求，看判定结果。 */
    private fun dryRunItem(grant: StandingGrant, now: Long): StandingSelfCheckItem {
        val scope = grant.scopes.minByOrNull { it.ordinal }
            ?: return StandingSelfCheckItem(
                L10n.t("免弹判定"), false, L10n.t("没有已开的功能项，判定必然弹确认窗"),
            )
        val decision = runCatching {
            StandingAuthorizer(
                store = store(),
                localDeviceId = deviceIdentity.deviceId(),
                ticketSigner = { "selfcheck-dry-run" },
                grantVerifier = { standingIdentity.verify(it) },
            ).evaluate(grant.granteeDeviceId, scope, saveRequested = false, now = now)
        }.getOrElse { error ->
            return StandingSelfCheckItem(
                L10n.t("免弹判定"), false,
                L10n.tp(L10n.t("判定出错："), (error.message ?: error.javaClass.simpleName)),
            )
        }
        return when (decision) {
            is StandingAuthorizer.Decision.AutoExecute -> StandingSelfCheckItem(
                L10n.t("免弹判定"), true,
                L10n.tp(L10n.t("模拟对方请求「"), (scope.wireName), L10n.t("」命中授权，会免弹直接执行")) +
                    L10n.t("（屏幕/截屏仍弹系统弹窗）"),
            )
            is StandingAuthorizer.Decision.NeedConfirmation ->
                StandingSelfCheckItem(
                    L10n.t("免弹判定"), false,
                    L10n.t("模拟请求会弹确认窗，原因：") + when (decision.reason) {
                        StandingAuthorizer.Reason.NO_GRANT ->
                            L10n.t("本机查不到有效授权或验签不过")
                        StandingAuthorizer.Reason.NOT_GRANTED ->
                            L10n.t("该功能开关没开")
                        StandingAuthorizer.Reason.SAVE_NOT_ALLOWED ->
                            L10n.t("未允许保存")
                        StandingAuthorizer.Reason.EXPIRED ->
                            L10n.t("授权已过期或还没生效（检查手机时间）")
                        StandingAuthorizer.Reason.OUTSIDE_TIME_WINDOW ->
                            L10n.t("当前不在设置的时间段内，段外弹确认窗属正常")
                        StandingAuthorizer.Reason.REVOKED ->
                            L10n.t("授权已撤销")
                    },
                )
        }
    }

    /** relay 同步自检：有生效授权真登记一次；否则只查连通。 */
    private suspend fun relayItem(grant: StandingGrant?): StandingSelfCheckItem {
        if (!ServerConfig.isConfigured) {
            return StandingSelfCheckItem(
                L10n.t("服务器同步"), false, L10n.t("服务器地址还没配置好"),
            )
        }
        if (grant != null && !grant.revoked
            && !grant.isExpiredAt(System.currentTimeMillis())
        ) {
            return when (val result = sync(grant)) {
                StandingSyncResult.Synced -> StandingSelfCheckItem(
                    L10n.t("服务器同步"), true,
                    L10n.tp(L10n.t("已同步登记到服务器（版本 v"), (grant.version), "）"),
                )
                is StandingSyncResult.Failed -> StandingSelfCheckItem(
                    L10n.t("服务器同步"), false, result.message,
                )
            }
        }
        // 无生效授权：查状态接口连通性（只读，不写登记、不冒充已同步）。
        val probeId = grant?.grantId ?: "selfcheck-probe"
        val deviceToken = when (
            val tokenResult = GroupClient(appContext).deviceToken()
        ) {
            is GroupResult.Success -> tokenResult.data
            is GroupResult.Failed -> null
        }
        val response = try {
            if (deviceToken == null) {
                null
            } else {
                withTimeoutOrNull(SYNC_TIMEOUT_MS) {
                    BillingHttp(
                        ServerConfig.serverConfig(
                            authTokenProvider = { deviceToken },
                        ),
                    ).getJson("/standing/status?grantId=" + probeId)
                }
            }
        } catch (error: Exception) {
            null
        }
        return if (response != null) {
            StandingSelfCheckItem(
                L10n.t("服务器同步"), true,
                L10n.t("服务器连通正常（当前无生效授权，未做登记）"),
            )
        } else {
            StandingSelfCheckItem(
                L10n.t("服务器同步"), false,
                L10n.t("连不上服务器或超时，本机授权不受影响，可稍后再自检"),
            )
        }
    }

    private suspend fun <T> withContextIo(block: () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }

    companion object {
        /** 与 InteropSessionManager 判定侧同一文件，改名必须两处一起改。 */
        const val STORE_FILE_NAME = "interop-standing-grants.json"

        /** 本机时区（设置时间段时存入授权，判定按存下时区）。 */
        fun localTimeZoneId(): String = ZoneId.systemDefault().id

        /** 同步等待上限：超时如实报失败，不让「保存中」无限转。 */
        const val SYNC_TIMEOUT_MS: Long = 15_000

        private const val SYNC_PREFS_NAME = "interop_standing_sync"

        /** 保存自愈重试轮数（版本冲突重读改版 / 身份重置重签）。 */
        private const val MAX_SAVE_ATTEMPTS = 3

        /** 保存/撤销进程级锁（多仓储实例共用，防版本冲突互相覆盖）。 */
        private val SAVE_LOCK = Any()
    }
}

/** 落盘拒绝原因中文说明（不把内部对象原样甩给主人）。 */
private fun describePutRejection(result: StandingPutResult): String =
    when (result) {
        is StandingPutResult.Accepted -> L10n.t("已保存")
        is StandingPutResult.RejectedInvalid ->
            L10n.t("授权内容不完整（") + result.problems.joinToString("、") + "）"
        is StandingPutResult.RejectedStaleVersion ->
            L10n.tp(L10n.t("版本冲突（本机已有 v"), (result.currentVersion), "，") +
                L10n.tp(L10n.t("这次是 v"), (result.attemptedVersion), L10n.t("），请退出重进再保存"))
        is StandingPutResult.RejectedGrantIdMismatch ->
            L10n.t("本机已有另一份授权记录，请退出重进再保存")
        is StandingPutResult.RejectedNotOwner ->
            L10n.t("只能在主人本机设置长期授权")
    }

/** relay 同步拒绝码中文说明，保留原码便于排查。 */
private fun describeSyncCode(code: String?): String = when (code) {
    null -> L10n.t("未知原因")
    "SIGNATURE_INVALID" -> L10n.t("服务器验签不过（SIGNATURE_INVALID），请重新开通")
    "EXPIRED" -> L10n.t("授权已过期（EXPIRED）")
    "REVOKED" -> L10n.t("服务器登记为已撤销（REVOKED），请重新开通")
    "STALE_VERSION" -> L10n.t("服务器已有更新版本（STALE_VERSION）")
    "RATE_LIMITED" -> L10n.t("操作太频繁（RATE_LIMITED），稍后再同步")
    "INVALID_SCOPE" -> L10n.t("服务器不认这份授权的功能项（INVALID_SCOPE），请更新应用后重新开通")
    "INVALID_GRANT_ID", "GRANT_ID_CONFLICT" ->
        L10n.tp(L10n.t("服务器登记的授权编号对不上（"), (code), L10n.t("），请重新开通"))
    "NOT_YET_VALID" -> L10n.t("授权时间还没到（NOT_YET_VALID），检查手机时间后重新同步")
    "MISSING_SIGNATURE", "MISSING_OWNER_PUBLIC_KEY" ->
        L10n.tp(L10n.t("同步缺少签名信息（"), (code), L10n.t("），请重新开通"))
    else -> code
}

/** relay 同步结果；失败不影响本机授权生效，但必须如实展示。 */
sealed interface StandingSyncResult {
    data object Synced : StandingSyncResult
    data class Failed(val message: String) : StandingSyncResult
}
