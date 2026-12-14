package app.paralino.android.interop.standing

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.group.DeviceIdentityStore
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

    /**
     * 保存长期授权：八项开关 + 保存开关 + 有效期 + 可选时间段一次落盘。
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
    ): StandingGrant {
        require(scopes.isNotEmpty()) { "至少打开一项功能，或点「暂不设置，跳过」" }
        require(ConsentScope.VAULT_SAVE !in scopes) { "保存是独立开关，不是功能项" }
        val myId = deviceIdentity.deviceId()
        require(peerDeviceId.isNotBlank() && peerDeviceId != myId) {
            "对方设备不正确，不能给自己设置长期授权"
        }
        val window = timeWindow?.also {
            require(it.validate().isEmpty()) { "时间段不正确：开始和结束不能相同" }
        }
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
            signatureBase64 = standingIdentity.signBase64(
                StandingCanonical.standingGrantBytes(draft),
            ),
        )
        return when (val result = store().putLocalAuthoritative(signed)) {
            is StandingPutResult.Accepted -> result.grant
            else -> throw IllegalStateException("长期授权保存失败：$result")
        }
    }

    /**
     * 一键撤销：撤销版本落盘即刻生效（下一次请求回到逐次确认）。
     * 无记录/已撤销返回 null。正在进行的会话由会话层一键停止，
     * 撤销本身只管以后（UI 文案须区分，见 STANDING.md）。
     */
    fun revoke(
        peerDeviceId: String,
        now: Long = System.currentTimeMillis(),
    ): StandingGrant? = store().revokeLocal(
        ownerDeviceId = deviceIdentity.deviceId(),
        granteeDeviceId = peerDeviceId,
        now = now,
        signer = { draft ->
            standingIdentity.signBase64(StandingCanonical.standingGrantBytes(draft))
        },
    )

    /**
     * 同步到 relay：未撤销走 /standing/verify 登记现行版本，
     * 已撤销走 /standing/revoke 登记撤销（版本防重放）。
     * 本机授权不依赖同步结果；失败返回中文原因供 UI 如实展示。
     */
    suspend fun sync(grant: StandingGrant): StandingSyncResult {
        if (!ServerConfig.isConfigured) {
            return StandingSyncResult.Failed(
                "服务器地址还没配置好，长期授权已保存在本机并已生效，" +
                    "只是还没同步到服务器",
            )
        }
        val body = buildJsonObject {
            put("grant", grant.toWireJson())
            put("signature", grant.signatureBase64)
            put("ownerPublicKey", standingIdentity.publicKeySpkiBase64())
        }
        val path = if (grant.revoked) "/standing/revoke" else "/standing/verify"
        val response = try {
            BillingHttp(ServerConfig.serverConfig()).postJson(path, body)
        } catch (error: BillingApiException) {
            return StandingSyncResult.Failed(
                "同步到服务器失败（${error.serverCode ?: error.httpCode}），" +
                    "长期授权已保存在本机并已生效",
            )
        } catch (error: Exception) {
            return StandingSyncResult.Failed(
                "同步到服务器失败，长期授权已保存在本机并已生效",
            )
        }
        val ok = if (grant.revoked) {
            (response["revoked"] as? JsonPrimitive)?.content == "true"
        } else {
            (response["valid"] as? JsonPrimitive)?.content == "true"
        }
        if (ok) return StandingSyncResult.Synced
        val code = response.stringOrNull("code") ?: response.stringOrNull("reason")
        return StandingSyncResult.Failed(
            "服务器没接受这次同步（${code ?: "未知原因"}），" +
                "长期授权已保存在本机并已生效",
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

    companion object {
        /** 与 InteropSessionManager 判定侧同一文件，改名必须两处一起改。 */
        const val STORE_FILE_NAME = "interop-standing-grants.json"

        /** 本机时区（设置时间段时存入授权，判定按存下时区）。 */
        fun localTimeZoneId(): String = ZoneId.systemDefault().id
    }
}

/** relay 同步结果；失败不影响本机授权生效，但必须如实展示。 */
sealed interface StandingSyncResult {
    data object Synced : StandingSyncResult
    data class Failed(val message: String) : StandingSyncResult
}
