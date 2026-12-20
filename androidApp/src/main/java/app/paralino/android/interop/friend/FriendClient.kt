package app.paralino.android.interop.friend

import app.paralino.android.utils.L10n

import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.BillingServerConfig
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.normalizeEpochMs
import app.paralino.android.interop.billing.stringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * 好友客户端（账号级）：搜索指定账号（注册手机号/邮箱精确匹配）→
 * 申请添加 → 对方同意/拒绝 → 好友列表 → 点好友进原互通面板申请共享。
 *
 * 服务器契约（relay /friend/，账号令牌 Bearer，字段以 server.js 为准）：
 * - POST /friend/search {phone}|{email} →
 *   {results:[{accountId, kind, phoneTail, emailMasked, relationship,
 *   requestId}], message}。只回脱敏标识；查无此号与拉黑关系统一空
 *   结果同一文案；限速每账号 30 次/小时。
 * - POST /friend/request {targetAccountId, note?} → 申请（7 天过期，
 *   重复申请幂等，被拒 7 天冷却）。
 * - POST /friend/respond {requestId, action:"accept"|"reject"}
 * - POST /friend/request/cancel {requestId} 撤回自己发出的申请。
 * - GET /friend/list → {friends, incomingRequests, outgoingRequests,
 *   blocked}；好友条目带代表 deviceId/publicKey 与全部已证明设备
 *   devices（仅已确认好友下发），申请/拉黑条目不带设备。
 * - POST /friend/remove|block|unblock {targetAccountId}
 *
 * 边界：好友只是申请共享的前置条件（relay 互通门禁认好友账号的
 * 设备对，不必同群），每一项功能仍须对方点同意或常设授权命中；
 * 删除/拉黑立即关闭门禁，但改不了对方手机本地的常设授权记录，
 * 重新加回好友后旧常设授权可能重新生效（UI 删除/拉黑时明示）。
 *
 * 隐私：完整手机号/邮箱只出现在 search 的 POST body，不进 URL、
 * 不写日志、不落盘；响应只取脱敏字段，服务器若误回完整标识也丢弃。
 * 鉴权共用 [BillingHttp]，账号令牌经
 * [BillingServerConfig.authTokenProvider] 注入（见 ServerConfig）。
 */
class FriendClient(
    serverConfig: BillingServerConfig,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
) {
    private val http = BillingHttp(serverConfig, okHttpClient)

    /**
     * 按对方注册手机号/邮箱精确搜索账号。输入含 @ 按邮箱、否则按
     * 手机号。查不到返回空列表（不是失败）：对方可能没注册、标识
     * 填错，或与你有拉黑关系，服务器统一不区分，UI 明示这几种可能。
     */
    suspend fun search(rawIdentifier: String): FriendResult<List<FriendSearchHit>> {
        val input = rawIdentifier.trim()
        val body = if (input.contains('@')) {
            if (!isValidEmail(input)) {
                return FriendResult.Failed(L10n.t("邮箱格式不对，请填写对方注册时用的完整邮箱"))
            }
            buildJsonObject { put("email", input.lowercase()) }
        } else {
            val phone = BindClient.normalizePhone(input)
            if (!BindClient.isValidPhone(phone)) {
                return FriendResult.Failed(
                    L10n.t("请填写对方注册时用的 11 位手机号，或完整邮箱"),
                )
            }
            buildJsonObject { put("phone", phone) }
        }
        val response = try {
            http.postJson("/friend/search", body)
        } catch (error: BillingApiException) {
            return FriendResult.Failed(mapError(error, L10n.t("搜索失败，请稍后重试")))
        }
        val hits = response.arrayOrNull("results").orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val accountId = obj.stringOrNull("accountId") ?: return@mapNotNull null
            FriendSearchHit(
                accountId = accountId,
                kind = obj.stringOrNull("kind"),
                phoneTail = obj.stringOrNull("phoneTail"),
                emailMasked = obj.stringOrNull("emailMasked"),
                relationship = FriendRelationship.fromWire(
                    obj.stringOrNull("relationship"),
                ),
                requestId = obj.stringOrNull("requestId"),
                displayName = obj.stringOrNull("displayName"),
                avatarEmoji = obj.stringOrNull("avatarEmoji"),
                gender = obj.stringOrNull("gender"),
                online = obj.booleanOrNull("online") ?: false,
                deviceCount = obj.longOrNull("deviceCount")?.toInt() ?: 0,
            )
        }
        return FriendResult.Success(hits)
    }

    /** 申请添加好友；对方同意后才成为好友，本方法成功只是「申请已发出」。 */
    suspend fun requestFriend(
        targetAccountId: String,
        note: String? = null,
    ): FriendResult<FriendRequestItem> {
        if (targetAccountId.isBlank()) {
            return FriendResult.Failed(L10n.t("账号信息不完整，请重新搜索后再试"))
        }
        val trimmedNote = note?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedNote != null && trimmedNote.length > 60) {
            return FriendResult.Failed(L10n.t("验证消息最多 60 个字"))
        }
        val response = try {
            http.postJson(
                "/friend/request",
                buildJsonObject {
                    put("targetAccountId", targetAccountId)
                    if (trimmedNote != null) put("note", trimmedNote)
                },
            )
        } catch (error: BillingApiException) {
            return FriendResult.Failed(mapRequestError(error))
        }
        val item = parseRequest(response)
            ?: return FriendResult.Failed(L10n.t("申请已发出，但服务器返回不完整，请刷新列表确认"))
        return FriendResult.Success(item)
    }

    /** 同意 / 拒绝收到的好友申请。 */
    suspend fun respond(
        requestId: String,
        accept: Boolean,
    ): FriendResult<String> {
        if (requestId.isBlank()) {
            return FriendResult.Failed(L10n.t("申请信息不完整，请刷新列表后再试"))
        }
        val response = try {
            http.postJson(
                "/friend/respond",
                buildJsonObject {
                    put("requestId", requestId)
                    put("action", if (accept) "accept" else "reject")
                },
            )
        } catch (error: BillingApiException) {
            return FriendResult.Failed(mapError(error, L10n.t("处理失败，请刷新后重试")))
        }
        return FriendResult.Success(
            response.stringOrNull("status") ?: if (accept) "accepted" else "rejected",
        )
    }

    /** 撤回自己发出的好友申请（幂等）。 */
    suspend fun cancelRequest(requestId: String): FriendResult<String> {
        if (requestId.isBlank()) {
            return FriendResult.Failed(L10n.t("申请信息不完整，请刷新列表后再试"))
        }
        val response = try {
            http.postJson(
                "/friend/request/cancel",
                buildJsonObject { put("requestId", requestId) },
            )
        } catch (error: BillingApiException) {
            return FriendResult.Failed(mapError(error, L10n.t("撤回失败，请刷新后重试")))
        }
        return FriendResult.Success(response.stringOrNull("status") ?: "cancelled")
    }

    /** 好友 / 收到的申请 / 发出的申请 / 已拉黑四组列表。 */
    suspend fun list(): FriendResult<FriendList> {
        val response = try {
            http.getJson("/friend/list")
        } catch (error: BillingApiException) {
            return FriendResult.Failed(mapError(error, L10n.t("好友列表加载失败，请稍后重试")))
        }
        return FriendResult.Success(
            FriendList(
                friends = response.arrayOrNull("friends").orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(::parsePeer) },
                incomingRequests = response.arrayOrNull("incomingRequests")
                    .orEmpty().mapNotNull {
                        (it as? JsonObject)?.let(::parseRequest)
                    },
                outgoingRequests = response.arrayOrNull("outgoingRequests")
                    .orEmpty().mapNotNull {
                        (it as? JsonObject)?.let(::parseRequest)
                    },
                blocked = response.arrayOrNull("blocked").orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(::parsePeer) },
            ),
        )
    }

    /** 删除好友（任一方）。删除不是拉黑，之后可重新申请。 */
    suspend fun removeFriend(targetAccountId: String): FriendResult<Unit> =
        targetAction("/friend/remove", targetAccountId, L10n.t("删除好友失败，请稍后重试"))

    /** 拉黑账号：删好友+取消申请+关闭互通门禁，对方搜索不到你。 */
    suspend fun block(targetAccountId: String): FriendResult<Unit> =
        targetAction("/friend/block", targetAccountId, L10n.t("拉黑失败，请稍后重试"))

    /** 取消拉黑。不恢复好友/申请，须重新申请并经对方同意。 */
    suspend fun unblock(targetAccountId: String): FriendResult<Unit> =
        targetAction("/friend/unblock", targetAccountId, L10n.t("取消拉黑失败，请稍后重试"))

    private suspend fun targetAction(
        path: String,
        targetAccountId: String,
        fallback: String,
    ): FriendResult<Unit> {
        if (targetAccountId.isBlank()) {
            return FriendResult.Failed(L10n.t("账号信息不完整，请刷新列表后再试"))
        }
        return try {
            http.postJson(
                path,
                buildJsonObject { put("targetAccountId", targetAccountId) },
            )
            FriendResult.Success(Unit)
        } catch (error: BillingApiException) {
            FriendResult.Failed(mapError(error, fallback))
        }
    }

    private fun parsePeer(obj: JsonObject): FriendPeer? {
        val accountId = obj.stringOrNull("accountId") ?: return null
        return FriendPeer(
            accountId = accountId,
            kind = obj.stringOrNull("kind"),
            phoneTail = obj.stringOrNull("phoneTail"),
            emailMasked = obj.stringOrNull("emailMasked"),
            displayName = obj.stringOrNull("displayName"),
            avatarEmoji = obj.stringOrNull("avatarEmoji"),
            gender = obj.stringOrNull("gender"),
            online = obj.booleanOrNull("online") ?: false,
            lastSeenAtMs = normalizeEpochMs(obj.longOrNull("lastSeenAt")),
            deviceCount = obj.longOrNull("deviceCount")?.toInt() ?: 0,
            deviceId = obj.stringOrNull("deviceId"),
            publicKeyBase64 = obj.stringOrNull("publicKey"),
            encPublicKeyBase64 = obj.stringOrNull("encPublicKey"),
            devices = obj.arrayOrNull("devices").orEmpty().mapNotNull { element ->
                val device = element as? JsonObject ?: return@mapNotNull null
                val deviceId = device.stringOrNull("deviceId")
                    ?: return@mapNotNull null
                FriendDevice(
                    deviceId = deviceId,
                    displayName = device.stringOrNull("displayName"),
                    publicKeyBase64 = device.stringOrNull("publicKey"),
                    encPublicKeyBase64 = device.stringOrNull("encPublicKey"),
                    online = device.booleanOrNull("online") ?: false,
                    lastSeenAtMs = normalizeEpochMs(
                        device.longOrNull("lastSeenAt"),
                    ),
                )
            },
            friendSinceMs = normalizeEpochMs(obj.longOrNull("friendSince")),
            blockedAtMs = normalizeEpochMs(obj.longOrNull("blockedAt")),
        )
    }

    private fun parseRequest(obj: JsonObject): FriendRequestItem? {
        val requestId = obj.stringOrNull("requestId") ?: return null
        val peerObj = obj["peer"] as? JsonObject
        val peer = peerObj?.let(::parsePeer)
            ?: FriendPeer(
                accountId = obj.stringOrNull("fromAccountId")
                    ?: obj.stringOrNull("toAccountId") ?: "",
            )
        return FriendRequestItem(
            requestId = requestId,
            fromAccountId = obj.stringOrNull("fromAccountId"),
            toAccountId = obj.stringOrNull("toAccountId"),
            peer = peer,
            note = obj.stringOrNull("note"),
            status = obj.stringOrNull("status") ?: "pending",
            createdAtMs = normalizeEpochMs(obj.longOrNull("createdAt")),
            expiresAtMs = normalizeEpochMs(obj.longOrNull("expiresAt")),
        )
    }

    private fun mapRequestError(error: BillingApiException): String = when {
        error.isRateLimited -> error.rateLimitMessage()
        error.serverCode == "already_friend" -> L10n.t("你们已经是好友了，不用重复申请")
        error.serverCode == "friend_request_reverse_pending" ->
            L10n.t("对方已经向你发送了好友申请，请在下方申请列表里处理")
        error.serverCode == "friend_reject_cooldown" ->
            L10n.t("对方不久前拒绝过你的申请，请过段时间再试")
        error.serverCode == "friend_request_not_accepted" ->
            L10n.t("暂时无法向该账号发送好友申请")
        error.serverCode == "cannot_friend_self" -> L10n.t("不能添加自己为好友")
        error.serverCode == "friend_limit" -> L10n.t("好友数量已达上限")
        else -> mapError(error, L10n.t("好友申请发送失败，请稍后重试"))
    }

    private fun mapError(error: BillingApiException, fallback: String): String = when {
        error.isRateLimited -> error.rateLimitMessage()
        error.httpCode == 401 -> L10n.t("登录状态已失效，请重新登录后重试")
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        // 服务器中文 message 优先（relay 好友接口错误都带中文 message，
        // BillingHttp 已把它放进 userMessage）。
        else -> error.userMessage.takeIf { it.isNotBlank() } ?: fallback
    }

    companion object {
        /** 邮箱粗检（与服务器口径一致即可，服务器仍复核）。 */
        fun isValidEmail(raw: String): Boolean {
            val value = raw.trim().lowercase()
            if (value.length !in 3..254) return false
            val at = value.indexOf('@')
            if (at <= 0 || at != value.lastIndexOf('@')) return false
            val domain = value.substring(at + 1)
            return domain.contains('.') &&
                !domain.startsWith('.') && !domain.endsWith('.') &&
                value.none { it.isWhitespace() }
        }
    }
}

private fun JsonObject.arrayOrNull(name: String): JsonArray? =
    this[name] as? JsonArray

private fun JsonObject.booleanOrNull(name: String): Boolean? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    return primitive.content.toBooleanStrictOrNull()
}

/** 与被搜账号的关系（服务器 relationship 字段）。 */
enum class FriendRelationship {
    NONE, FRIEND, OUTGOING_PENDING, INCOMING_PENDING, SELF;

    companion object {
        fun fromWire(value: String?): FriendRelationship = when (value) {
            "friend" -> FRIEND
            "outgoing_pending" -> OUTGOING_PENDING
            "incoming_pending" -> INCOMING_PENDING
            "self" -> SELF
            else -> NONE
        }
    }
}

/** 搜索命中（脱敏：只有尾号/脱敏邮箱与关系，无昵称无设备）。 */
data class FriendSearchHit(
    val accountId: String,
    val kind: String? = null,
    val phoneTail: String? = null,
    val emailMasked: String? = null,
    val relationship: FriendRelationship = FriendRelationship.NONE,
    val requestId: String? = null,
    val displayName: String? = null,
    val avatarEmoji: String? = null,
    val gender: String? = null,
    val online: Boolean = false,
    val deviceCount: Int = 0,
) {
    val displayTitle: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: maskedIdentifier

    /** 脱敏展示：手机号尾号 / 脱敏邮箱。 */
    val maskedIdentifier: String
        get() = emailMasked
            ?: phoneTail?.let { L10n.tp(L10n.t("手机号尾号 "), (it)) }
            ?: L10n.t("账号")
}

/** 好友的一台已证明设备（公钥只用于验签，UI 不展示）。 */
data class FriendDevice(
    val deviceId: String,
    val displayName: String? = null,
    val publicKeyBase64: String? = null,
    /** 设备加密公钥（第71阶段第二层），旧版/旧服务器为 null。 */
    val encPublicKeyBase64: String? = null,
    val online: Boolean = false,
    val lastSeenAtMs: Long? = null,
)

/**
 * 好友/申请对方/已拉黑账号视图（脱敏）。
 * [deviceId] 为代表设备（在线优先），仅已确认好友有值；为 null
 * 表示对方账号还没有已证明设备（没在手机登录过），暂不能共享。
 */
data class FriendPeer(
    val accountId: String,
    val kind: String? = null,
    val phoneTail: String? = null,
    val emailMasked: String? = null,
    val displayName: String? = null,
    val avatarEmoji: String? = null,
    val gender: String? = null,
    val online: Boolean = false,
    val lastSeenAtMs: Long? = null,
    val deviceCount: Int = 0,
    val deviceId: String? = null,
    val publicKeyBase64: String? = null,
    val encPublicKeyBase64: String? = null,
    val devices: List<FriendDevice> = emptyList(),
    val friendSinceMs: Long? = null,
    val blockedAtMs: Long? = null,
) {
    /** 显示名：对方昵称优先，缺失用脱敏标识。 */
    val displayTitle: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: maskedIdentifier

    val maskedIdentifier: String
        get() = emailMasked
            ?: phoneTail?.let { L10n.tp(L10n.t("手机号尾号 "), (it)) }
            ?: L10n.t("账号")
}

/** 一条好友申请（收到/发出共用；peer 为对方账号）。 */
data class FriendRequestItem(
    val requestId: String,
    val fromAccountId: String? = null,
    val toAccountId: String? = null,
    val peer: FriendPeer,
    val note: String? = null,
    val status: String = "pending",
    val createdAtMs: Long? = null,
    val expiresAtMs: Long? = null,
)

/** GET /friend/list 四组列表。 */
data class FriendList(
    val friends: List<FriendPeer> = emptyList(),
    val incomingRequests: List<FriendRequestItem> = emptyList(),
    val outgoingRequests: List<FriendRequestItem> = emptyList(),
    val blocked: List<FriendPeer> = emptyList(),
)

sealed interface FriendResult<out T> {
    data class Success<T>(val data: T) : FriendResult<T>
    data class Failed(val message: String) : FriendResult<Nothing>
}
