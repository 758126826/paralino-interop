package app.paralino.android.interop.group

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.normalizeEpochMs
import app.paralino.android.interop.billing.stringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/** 自有群组（relay /group/list、/group/create、/group/join 的群组视图）。 */
data class OwnGroup(
    val groupId: String,
    val name: String,
    /** "owner" / "member"（relay 原值，UI 映射中文）。 */
    val role: String?,
    val memberCount: Int,
    val createdAtMs: Long?,
)

/** 群组成员（relay /group/members）；公钥只用于端到端加密，UI 不展示。 */
data class OwnGroupMember(
    val deviceId: String,
    val displayName: String?,
    val role: String?,
    val joinedAtMs: Long?,
    val isMe: Boolean,
    /** 对方登记的 EC 公钥（SPKI DER Base64）：互通请求/票据验签用，不展示。 */
    val publicKeyBase64: String? = null,
    /** 对方性别 wire（male/female/unspecified），未设置/旧服务器为 null。 */
    val gender: String? = null,
    /** 同账号合并的全部设备 id（任务 B）；旧服务器只有 [deviceId] 本身。 */
    val deviceIds: List<String> = listOf(deviceId),
    /** 同账号设备台数（>1 表示多台旧设备已合并显示为一位成员）。 */
    val deviceCount: Int = 1,
    /** 任一设备信令在线（旧服务器未知为 false）。 */
    val online: Boolean = false,
    /** 最近一次活跃时间（epoch 毫秒），未知为 null。 */
    val lastSeenAtMs: Long? = null,
    /** 各设备自己的公钥：验签必须用实际发送设备的那把，不能用代表设备代替。 */
    val devicePublicKeys: Map<String, String> = emptyMap(),
    /** 代表设备加密公钥（第71阶段第二层）：E2E 包裹内容钥用，旧版为 null。 */
    val encPublicKeyBase64: String? = null,
    /** 各设备自己的加密公钥：逐设备包裹，缺一把该设备就解不开。 */
    val deviceEncPublicKeys: Map<String, String> = emptyMap(),
)

/** 我的账号下的一台设备（/account/devices，旧设备清理用）。 */
data class OwnAccountDevice(
    val deviceId: String,
    val displayName: String?,
    val boundAtMs: Long?,
    val online: Boolean,
    val lastSeenAtMs: Long?,
    val isCurrent: Boolean,
    /** 服务器状态：current、signed_out、stale、unproven 之一。 */
    val status: String? = null,
    val proven: Boolean = true,
    val stale: Boolean = false,
    val removable: Boolean = true,
    val deviceModel: String? = null,
    val deviceBrand: String? = null,
    val lastIp: String? = null,
    val mergedCount: Int = 1,
    val mergedDeviceIds: List<String> = listOf(deviceId),
)

/** 创建群组结果；[inviteCode] 只在创建时显示一次，服务器只存哈希。 */
data class CreatedOwnGroup(
    val group: OwnGroup,
    val inviteCode: String?,
)

sealed interface GroupResult<out T> {
    data class Success<T>(val data: T) : GroupResult<T>
    data class Failed(val message: String) : GroupResult<Nothing>
}

/**
 * 自有群组客户端（第二十四阶段，最小实现）。
 *
 * 服务器契约（relay 已实现，字段以 server.js 为准）：
 * - POST /device/challenge {deviceId} → {nonce, expiresAt}
 *   注册前取一次性挑战（阶段44-4）。
 * - POST /device/register {deviceId, publicKey, displayName?,
 *   accountId?, accountToken?, keyProof:{nonce, signature}}
 *   → {token, expiresAt, ...}
 *   设备令牌 7 天；同 deviceId+同公钥幂等重发，但须带私钥对
 *   挑战的签名证明持有私钥（公钥是公开的，只报公钥不能冒充
 *   本机领令牌）。旧 relay 无 /device/challenge 时回退无证明
 *   注册（服务器 REQUIRE_DEVICE_KEY_PROOF=1 后旧客户端将被拒，
 *   须先升级两台手机再开）。
 * - POST /group/create {name} → 201 {groupId, name, inviteCode
 *   （8 位，只显示一次）, memberCount, role:"owner", ...}
 * - POST /group/join {inviteCode} → 群组视图 + alreadyMember；
 *   码错/格式错统一 404 invalid_invite_code，连错锁定 429 locked。
 * - GET /group/list → {groups:[群组视图]}
 * - GET /group/members?groupId= → {members:[{deviceId,
 *   displayName, publicKey, role, joinedAt}], memberCount}
 * - POST /group/leave {groupId} → {left, dissolved, ...}；
 *   群主退出自动转让，最后一人退出解散群组。
 *
 * 鉴权：/group/ 只认设备令牌（Bearer），账号令牌会被拒。
 * 无令牌/过期/401 时先走 /device/register 取得（身份见
 * [DeviceIdentityStore]）；已登录且会话带 accountId 时注册
 * 顺带把设备绑到账号（accountId + accountToken，relay 校验
 * 账号令牌后才绑），绑定被拒时退回不带账号注册，群组功能
 * 不因此卡死。地址单点 [ServerConfig]，HTTP 层共用
 * [BillingHttp]（与 BindClient/AccountClient 同模式）。
 *
 * 群组以账号为准（任务 D）：覆盖安装保留 deviceId 与账号会话，
 * 群组照常拉取；卸载重装/数据被清生成新 deviceId 后，重新
 * 登录同一账号时设备登记自动绑回账号，relay 把该账号其它
 * 设备已加入的群组恢复到本机（响应 restoredGroups，
 * [lastRestoredGroupCount]），/group/list 随即拉到全部群组，
 * 不用重新输邀请码。同进程内切换账号时强制重新登记设备，
 * 防旧账号设备令牌串到新账号群组列表。
 *
 * 所有失败都映射为中文 [GroupResult.Failed]，不抛异常给 UI。
 */
class GroupClient(
    context: Context,
    private val okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
) {
    private val appContext = context.applicationContext
    private val identityStore = DeviceIdentityStore(appContext)
    private val sessionStore = AccountSessionStore(appContext)

    // 设备令牌/恢复提示等状态在 companion 全进程共享（见文件尾）：
    // 旧实现每实例一份内存令牌，各页面/客户端新建 GroupClient
    // 就重新走 /device/challenge+/device/register，启动时多路
    // 并发各注册一遍；注册被限速后又无负缓存，1~4s 轮询每轮
    // 重打注册，自维持重试风暴并占满限速桶连累账号登录。

    fun consumeIdentityRecoveryMessage(): String? {
        val persisted = runCatching {
            identityStore.consumeRecoveryMessage()
        }.getOrNull()
        return lastIdentityRecoveryMessage
            .also { lastIdentityRecoveryMessage = null } ?: persisted
    }

    private val http = BillingHttp(
        ServerConfig.serverConfig(authTokenProvider = { deviceToken }),
        okHttpClient,
    )

    /** 本机 deviceId（成员列表标「我」用）。 */
    fun myDeviceId(): String = identityStore.deviceId()

    /**
     * 取本机设备令牌（互通命令队列 / 信令 WS 鉴权用）。确保令牌
     * 有效（必要时走 /device/register）；失败返回中文原因。
     * 令牌只在内存，不落盘、不进日志。
     */
    suspend fun deviceToken(): GroupResult<String> {
        ensureDeviceToken(forceRefresh = false)?.let {
            return GroupResult.Failed(it)
        }
        val token = deviceToken
        return if (token.isNullOrBlank()) {
            GroupResult.Failed(L10n.t("设备登录状态失效，请重试"))
        } else {
            GroupResult.Success(token)
        }
    }

    /**
     * 令牌被服务器拒绝（401）后强制重新注册取新令牌。
     * 清理与节流都在 ensureDeviceToken 的锁内做，锁外清令牌
     * 会让并发请求看到空令牌各自再注册一遍。
     */
    suspend fun refreshedDeviceToken(): GroupResult<String> {
        ensureDeviceToken(forceRefresh = true)?.let {
            return GroupResult.Failed(it)
        }
        val token = deviceToken
        return if (token.isNullOrBlank()) {
            GroupResult.Failed(L10n.t("设备登录状态失效，请重试"))
        } else {
            GroupResult.Success(token)
        }
    }

    suspend fun createGroup(name: String): GroupResult<CreatedOwnGroup> {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) {
            return GroupResult.Failed(L10n.t("群组名称要填 1–64 个字"))
        }
        return createGroupRequest(trimmed)
    }

    private suspend fun createGroupRequest(name: String): GroupResult<CreatedOwnGroup> =
        request(
            block = {
                http.postJson("/group/create", buildJsonObject { put("name", name) })
            },
            parse = { response ->
                val group = parseGroup(response)
                if (group == null) {
                    GroupResult.Failed(L10n.t("服务器返回的群组信息不完整，请刷新列表确认"))
                } else {
                    GroupResult.Success(
                        CreatedOwnGroup(group, response.stringOrNull("inviteCode")),
                    )
                }
            },
            fallback = L10n.t("创建群组失败，请稍后重试"),
        )

    suspend fun joinGroup(inviteCode: String): GroupResult<OwnGroup> {
        val code = inviteCode.trim().uppercase().replace("-", "").replace(" ", "")
        if (code.length != 8) {
            return GroupResult.Failed(L10n.t("邀请码是 8 位，请检查后重新输入"))
        }
        return request(
            block = {
                http.postJson("/group/join", buildJsonObject { put("inviteCode", code) })
            },
            parse = { response ->
                parseGroup(response)?.let { GroupResult.Success(it) }
                    ?: GroupResult.Failed(L10n.t("加入结果不完整，请刷新群组列表确认"))
            },
            fallback = L10n.t("加入群组失败，请稍后重试"),
        )
    }

    suspend fun listGroups(): GroupResult<List<OwnGroup>> = request(
        block = { http.getJson("/group/list") },
        parse = { response ->
            val groups = (response["groups"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(::parseGroup) }
                ?: emptyList()
            GroupResult.Success(groups)
        },
        fallback = L10n.t("群组列表加载失败，请稍后重试"),
    )

    suspend fun members(groupId: String): GroupResult<List<OwnGroupMember>> = request(
        block = { http.getJson("/group/members?groupId=${encodeQueryValue(groupId)}") },
        parse = { response ->
            val myId = runCatching { identityStore.deviceId() }.getOrNull()
            val members = (response["members"] as? JsonArray)
                ?.mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val deviceId = obj.stringOrNull("deviceId")
                        ?: return@mapNotNull null
                    // 任务 B：同账号多设备已由 relay 合并为一位成员，
                    // deviceIds 含全部旧设备；「我」按任一设备命中判定，
                    // 代表 deviceId 是最近活跃的那台（请求发给它）。
                    val deviceIds = (obj["deviceIds"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content }
                        ?.filter { it.isNotBlank() }
                        ?.takeIf { it.isNotEmpty() }
                        ?: listOf(deviceId)
                    val devicePublicKeys = (obj["devices"] as? JsonArray)
                        ?.mapNotNull { devElement ->
                            val dev = devElement as? JsonObject
                                ?: return@mapNotNull null
                            val devId = dev.stringOrNull("deviceId")
                                ?: return@mapNotNull null
                            val devKey = dev.stringOrNull("publicKey")
                                ?: return@mapNotNull null
                            devId to devKey
                        }?.toMap() ?: emptyMap()
                    val deviceEncPublicKeys = (obj["devices"] as? JsonArray)
                        ?.mapNotNull { devElement ->
                            val dev = devElement as? JsonObject
                                ?: return@mapNotNull null
                            val devId = dev.stringOrNull("deviceId")
                                ?: return@mapNotNull null
                            val devKey = dev.stringOrNull("encPublicKey")
                                ?: return@mapNotNull null
                            devId to devKey
                        }?.toMap() ?: emptyMap()
                    OwnGroupMember(
                        deviceId = deviceId,
                        displayName = obj.stringOrNull("displayName"),
                        role = obj.stringOrNull("role"),
                        joinedAtMs = obj.longOrNull("joinedAt"),
                        isMe = myId != null && myId in deviceIds,
                        publicKeyBase64 = obj.stringOrNull("publicKey"),
                        gender = obj.stringOrNull("gender"),
                        deviceIds = deviceIds,
                        deviceCount = obj.longOrNull("deviceCount")?.toInt()
                            ?: deviceIds.size,
                        online = obj.booleanOrNull("online") ?: false,
                        lastSeenAtMs = obj.longOrNull("lastSeenAt"),
                        devicePublicKeys = devicePublicKeys,
                        encPublicKeyBase64 = obj.stringOrNull("encPublicKey"),
                        deviceEncPublicKeys = deviceEncPublicKeys,
                    )
                }
                ?: emptyList()
            GroupResult.Success(members)
        },
        fallback = L10n.t("成员列表加载失败，请稍后重试"),
    )

    /** 账号令牌 HTTP（/account/devices 等只认账号令牌，不认设备令牌）。 */
    private fun accountHttp(): BillingHttp = BillingHttp(
        ServerConfig.serverConfig(
            authTokenProvider = { sessionStore.load()?.token },
        ),
        okHttpClient,
    )

    /**
     * 我的账号下全部设备（旧设备清理入口，任务 B）。未登录返回
     * 中文 Failed 说明先登录，不假装空列表。
     */
    suspend fun myAccountDevices(): GroupResult<List<OwnAccountDevice>> {
        if (sessionStore.load()?.token.isNullOrBlank()) {
            return GroupResult.Failed(L10n.t("登录账号后才能查看和清理旧设备"))
        }
        // 先确保本机设备已登记绑回账号，列表里才有本机且标「本机」准。
        ensureDeviceToken(forceRefresh = false)?.let {
            return GroupResult.Failed(it)
        }
        val myId = runCatching { identityStore.deviceId() }.getOrNull()
        return try {
            val response = accountHttp().getJson("/account/devices")
            val devices = (response["devices"] as? JsonArray)
                ?.mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val deviceId = obj.stringOrNull("deviceId")
                        ?: return@mapNotNull null
                    val serverCurrent = obj.booleanOrNull("isCurrentSession")
                        ?: obj.booleanOrNull("isCurrent")
                    OwnAccountDevice(
                        deviceId = deviceId,
                        displayName = obj.stringOrNull("displayName"),
                        boundAtMs = obj.longOrNull("boundAt"),
                        online = obj.booleanOrNull("online") ?: false,
                        lastSeenAtMs = obj.longOrNull("lastSeenAt"),
                        isCurrent = serverCurrent ?: (deviceId == myId),
                        status = obj.stringOrNull("status"),
                        proven = obj.booleanOrNull("proven") ?: true,
                        stale = obj.booleanOrNull("stale") ?: false,
                        removable = obj.booleanOrNull("removable")
                            ?: (deviceId != myId),
                        deviceModel = obj.stringOrNull("deviceModel"),
                        deviceBrand = obj.stringOrNull("deviceBrand"),
                        lastIp = obj.stringOrNull("lastIp"),
                        mergedCount = obj.longOrNull("mergedCount")?.toInt() ?: 1,
                        mergedDeviceIds = (obj["mergedDeviceIds"] as? JsonArray)
                            ?.mapNotNull { (it as? JsonPrimitive)?.content }
                            ?.takeIf { it.isNotEmpty() } ?: listOf(deviceId),
                    )
                } ?: emptyList()
            GroupResult.Success(
                devices.sortedWith(
                    compareByDescending<OwnAccountDevice> { it.isCurrent }
                        .thenByDescending { it.lastSeenAtMs ?: 0L },
                ),
            )
        } catch (error: BillingApiException) {
            GroupResult.Failed(mapError(error, L10n.t("设备列表加载失败，请稍后重试")))
        } catch (error: Exception) {
            GroupResult.Failed(L10n.t("设备列表加载失败，请检查网络后重试"))
        }
    }

    /**
     * 移除账号下的一台旧设备（任务 B）：relay 同时把它移出所有
     * 群组并吊销其令牌，重复成员随之消失。本机设备不许在这里移除
     * （要退出账号请用退出登录），防误操作把自己踢出群组。
     */
    suspend fun removeAccountDevice(deviceId: String): GroupResult<Int> {
        if (deviceId == runCatching { identityStore.deviceId() }.getOrNull()) {
            return GroupResult.Failed(L10n.t("这是本机设备，不能在这里移除"))
        }
        if (sessionStore.load()?.token.isNullOrBlank()) {
            return GroupResult.Failed(L10n.t("登录账号后才能清理旧设备"))
        }
        return try {
            val response = accountHttp().postJson(
                "/account/device/remove",
                buildJsonObject { put("deviceId", deviceId) },
            )
            GroupResult.Success(
                response.longOrNull("removedFromGroups")?.toInt() ?: 0,
            )
        } catch (error: BillingApiException) {
            GroupResult.Failed(
                when (error.serverCode) {
                    "device_not_bound" -> L10n.t("这台设备不在你的账号下，可能已被移除，请刷新")
                    else -> mapError(error, L10n.t("移除旧设备失败，请稍后重试"))
                },
            )
        } catch (error: Exception) {
            GroupResult.Failed(L10n.t("移除旧设备失败，请检查网络后重试"))
        }
    }

    /** 退出群组；返回是否已解散（最后一人退出时 true）。 */
    suspend fun leaveGroup(groupId: String): GroupResult<Boolean> = request(
        block = {
            http.postJson("/group/leave", buildJsonObject { put("groupId", groupId) })
        },
        parse = { response ->
            GroupResult.Success(response.booleanOrNull("dissolved") ?: false)
        },
        fallback = L10n.t("退出群组失败，请稍后重试"),
    )

    /**
     * 统一请求：确保设备令牌 → 发请求；401 时清令牌重新注册再重试一次。
     * 身份/注册失败直接中文 Failed，不崩溃。
     */
    private suspend fun <T> request(
        block: suspend () -> JsonObject,
        parse: (JsonObject) -> GroupResult<T>,
        fallback: String,
    ): GroupResult<T> {
        ensureDeviceToken(forceRefresh = false)?.let { return GroupResult.Failed(it) }
        return try {
            parse(block())
        } catch (error: BillingApiException) {
            if (error.httpCode == 401) {
                ensureDeviceToken(forceRefresh = true)?.let {
                    return GroupResult.Failed(it)
                }
                try {
                    parse(block())
                } catch (retryError: BillingApiException) {
                    GroupResult.Failed(mapError(retryError, fallback))
                }
            } else {
                GroupResult.Failed(mapError(error, fallback))
            }
        } catch (error: Exception) {
            GroupResult.Failed(fallback)
        }
    }

    /**
     * 确保内存里有未过期设备令牌；需要时走 /device/register。
     * 返回 null = 就绪；非 null = 中文失败原因。
     */
    /**
     * 单飞入口：全进程一把锁，并发调用只真正注册一次，
     * 其余等锁后命中缓存/负缓存，不再各打一遍注册。
     * 锁内不回调 ensureDeviceToken（register/recover 只发
     * HTTP），无重入死锁。
     */
    private suspend fun ensureDeviceToken(forceRefresh: Boolean): String? =
        tokenMutex.withLock { ensureDeviceTokenLocked(forceRefresh) }

    private suspend fun ensureDeviceTokenLocked(forceRefresh: Boolean): String? {
        val now = System.currentTimeMillis()
        // 换账号检测（任务 D）：同进程内退出旧账号、登录新账号后，
        // 旧设备令牌绑定的是旧账号，必须重新登记绑回新账号，
        // 否则群组列表还是旧账号的。未登录（游客）不触发。
        val currentAccountId = runCatching { sessionStore.load() }
            .getOrNull()?.accountId?.takeIf { it.isNotBlank() }
        // 绑定节流期内不算换账号：绑定被拒走未绑定回退后
        // deviceTokenAccountId 仍为空，旧判定恒为「已换账号」，
        // 每个请求都重新注册一遍（成功也循环）。
        val accountSwitched = currentAccountId != null &&
            deviceTokenAccountId != currentAccountId &&
            !(lastBindAttemptAccountId == currentAccountId &&
                now < nextBindAttemptAtMs)
        if (!forceRefresh && !accountSwitched && !deviceToken.isNullOrBlank() &&
            (deviceTokenExpiresAtMs == 0L || deviceTokenExpiresAtMs > now + 60_000)
        ) {
            return null
        }
        // 401 强制刷新节流：刚刷过的新令牌仍被拒（吊销/时钟/
        // 服务器异常）时，15s 内不再连环注册，调用方拿到失败
        // 即停本轮重试；换账号不节流（须绑回新账号）。
        if (forceRefresh && !accountSwitched &&
            now - lastForceRefreshAtMs < FORCE_REFRESH_MIN_INTERVAL_MS &&
            lastForceRefreshAtMs > 0L
        ) {
            val waitSeconds = (
                (FORCE_REFRESH_MIN_INTERVAL_MS -
                    (now - lastForceRefreshAtMs) + 999L) / 1000L
                ).toInt().coerceAtLeast(1)
            return L10n.tp(L10n.t("设备登录状态异常，请等 "), (waitSeconds), L10n.t(" 秒后再试"))
        }
        // 注册失败负缓存：冷却期内直接回上次失败、不发网络。
        // 旧实现无负缓存，注册一被限速/断网，1~4s 轮询每轮
        // 都重打 challenge+register 两请求，风暴自维持。
        // 换账号不吃旧账号的负缓存。
        if (now < nextRegisterAttemptAtMs &&
            lastRegisterFailureAccountId == currentAccountId
        ) {
            return lastRegisterFailure ?: L10n.t("设备注册失败，请稍后重试")
        }
        if (forceRefresh) lastForceRefreshAtMs = now
        val identity = try {
            identityStore.deviceId() to identityStore.publicKeyBase64()
        } catch (error: DeviceIdentityException) {
            return error.message ?: L10n.t("本机设备身份不可用，请重启应用后再试")
        }
        val session = runCatching { sessionStore.load() }.getOrNull()
        // 已登录且有 accountId：注册时顺带绑定设备到账号；
        // relay 要求同时带账号令牌证明，缺一不带，避免被拒。
        val bindAccount = session
            ?.takeIf { !it.accountId.isNullOrBlank() && it.token.isNotBlank() }
            ?.accountId
        var registerError: BillingApiException? = null
        val outcome: String? = try {
            registerDevice(
                identity.first,
                identity.second,
                bindAccount,
                session?.token,
                session?.maskedIdentifier,
            )
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: BillingApiException) {
            registerError = error
            if (error.serverCode == "device_public_key_conflict") {
                // 任务 B 自愈：新 relay 已先按账号在原 deviceId 上换钥
                // 恢复；走到这里说明旧设备属于其他账号、未登录或
                // 服务器还是旧版。换新 deviceId 重新登记（只换一次），
                // 已登录则绑回账号按账号恢复群组，绝不死循环提示重启。
                recoverFromIdentityConflict(
                    identity.second,
                    bindAccount,
                    session?.token,
                    session?.maskedIdentifier,
                )
            } else if (bindAccount != null &&
                error.serverCode == "account_binding_requires_account_token"
            ) {
                // 账号绑定被拒不卡群组：不带账号信息重试一次。
                try {
                    registerDevice(
                        identity.first,
                        identity.second,
                        null,
                        null,
                        session?.maskedIdentifier,
                    )
                    null
                } catch (retryError: CancellationException) {
                    throw retryError
                } catch (retryError: BillingApiException) {
                    registerError = retryError
                    if (retryError.serverCode ==
                        "device_public_key_conflict"
                    ) {
                        // 账号令牌已失效走不了账号恢复：同样换新
                        // deviceId 自愈，重新登录后绑回账号恢复群组。
                        recoverFromIdentityConflict(
                            identity.second,
                            null,
                            null,
                            session?.maskedIdentifier,
                        )
                    } else {
                        mapError(retryError, L10n.t("设备注册失败，请稍后重试"))
                    }
                }
            } else {
                mapError(error, L10n.t("设备注册失败，请稍后重试"))
            }
        } catch (error: Exception) {
            L10n.t("设备注册失败，请检查网络后重试")
        }
        if (outcome == null) {
            if (currentAccountId != null &&
                deviceTokenAccountId != currentAccountId
            ) {
                // 本次没绑上账号（被拒回退/会话令牌缺失）：
                // 10 分钟后再尝试绑定，期间用未绑定令牌照常
                // 用群组，不每请求重注册。
                lastBindAttemptAccountId = currentAccountId
                nextBindAttemptAtMs =
                    System.currentTimeMillis() + 10 * 60_000L
            } else {
                lastBindAttemptAccountId = null
                nextBindAttemptAtMs = 0L
            }
            consecutiveRegisterFailures = 0
            nextRegisterAttemptAtMs = 0L
            lastRegisterFailure = null
            lastRegisterFailureAccountId = null
        } else {
            // 失败退避：429 按服务器等待（5~300s，没给 60s）；
            // 其余失败指数退避 5/10/20/40/60s 封顶。
            consecutiveRegisterFailures += 1
            val waitMs = if (registerError?.isRateLimited == true) {
                (registerError?.retryAfterSeconds ?: 60)
                    .coerceIn(5, 300) * 1000L
            } else {
                app.paralino.android.interop.extras.SpeedPolicy
                    .pollFailureDelayMs(consecutiveRegisterFailures)
            }
            nextRegisterAttemptAtMs = System.currentTimeMillis() + waitMs
            lastRegisterFailure = outcome
            lastRegisterFailureAccountId = currentAccountId
        }
        return outcome
    }

    /**
     * 身份冲突自愈（任务 B）：换新 deviceId 重新登记一次。成功返回
     * null 并写 [lastIdentityRecoveryMessage] 供 UI 明示；再失败返回
     * 中文原因（不再提示重启——重启解决不了服务器记录冲突）。
     */
    private suspend fun recoverFromIdentityConflict(
        publicKeyBase64: String,
        accountId: String?,
        accountToken: String?,
        displayName: String?,
    ): String? {
        val newDeviceId = try {
            identityStore.rotateDeviceId()
        } catch (error: Exception) {
            return L10n.t("本机设备身份恢复失败，请到群组页清理旧设备后重新加入")
        }
        return try {
            registerDevice(
                newDeviceId,
                publicKeyBase64,
                accountId,
                accountToken,
                displayName,
            )
            lastIdentityRecoveryMessage = if (accountId != null) {
                L10n.t("本机设备身份已自动恢复并合并到你的账号，群组已按账号找回") +
                    if (lastRestoredGroupCount > 0) {
                        L10n.tp(L10n.t("（恢复 "), (lastRestoredGroupCount), L10n.t(" 个群组）"))
                    } else {
                        ""
                    } +
                    L10n.t("。旧设备记录可在下方「我的设备」里移除。")
            } else {
                L10n.t("本机设备身份已自动恢复为新设备。未登录时旧群组找不回，") +
                    L10n.t("请登录原账号自动恢复，或重新输入邀请码加入。")
            }
            lastIdentityRecoveryMessage?.let { message ->
                runCatching { identityStore.rememberRecoveryMessage(message) }
            }
            null
        } catch (error: BillingApiException) {
            mapError(error, L10n.t("设备身份恢复失败，请登录账号后重试"))
        } catch (error: Exception) {
            L10n.t("设备身份恢复失败，请检查网络后重试")
        }
    }

    private suspend fun registerDevice(
        deviceId: String,
        publicKeyBase64: String,
        accountId: String?,
        accountToken: String?,
        displayName: String?,
    ) {
        // 注册请求不能带旧设备令牌（换钥场景除外，本客户端不换钥）：
        // 先清内存令牌，BillingHttp 的 provider 读到的即为空。
        deviceToken = null
        deviceTokenExpiresAtMs = 0L
        deviceTokenAccountId = null
        // 私钥持有证明（阶段44-4）：取一次性 nonce，用 Keystore
        // 私钥签 canonical 串。旧 relay 无此接口（404）才回退无
        // 证明；签名失败不回退（那是本机身份真出问题，报上去）。
        val keyProof = fetchKeyProof(deviceId, publicKeyBase64)
        val response = http.postJson(
            "/device/register",
            buildJsonObject {
                put("deviceId", deviceId)
                put("publicKey", publicKeyBase64)
                // 第71阶段第二层：登记本机加密公钥（私钥永不出
                // 本机）。生成失败不挡注册——旧口径先能用，E2E
                // 对本机暂不可用，下次注册再补登记。
                runCatching {
                    app.paralino.android.interop.crypto
                        .DeviceEncryptionKey(appContext)
                        .publicKeyBase64()
                }.getOrNull()?.let { put("encPublicKey", it) }
                put("displayName", displayName?.takeIf { it.isNotBlank() } ?: L10n.t("我的手机"))
                put("deviceModel", android.os.Build.MODEL ?: "")
                put("deviceBrand", android.os.Build.BRAND ?: "")
                runCatching {
                    val aid = android.provider.Settings.Secure.getString(
                        appContext.contentResolver,
                        android.provider.Settings.Secure.ANDROID_ID) ?: ""
                    if (aid.isNotBlank()) put("hardwareHash",
                        java.security.MessageDigest.getInstance("SHA-256")
                            .digest(aid.toByteArray())
                            .joinToString("") { "%02x".format(it) })
                }
                if (accountId != null && !accountToken.isNullOrBlank()) {
                    put("accountId", accountId)
                    put("accountToken", accountToken)
                }
                if (keyProof != null) {
                    put("keyProof", buildJsonObject {
                        put("nonce", keyProof.first)
                        put("signature", keyProof.second)
                    })
                }
            },
        )
        val token = response.stringOrNull("token")
        check(!token.isNullOrBlank()) { "device token missing" }
        deviceToken = token
        // 秒/毫秒容错：服务器若给秒级，旧代码按毫秒比对
        // 永远判过期，每个请求都重新注册一遍。
        deviceTokenExpiresAtMs =
            normalizeEpochMs(response.longOrNull("expiresAt")) ?: 0L
        deviceTokenAccountId = accountId
        // 按账号恢复的群组数（旧 relay 无此字段时为 0）。
        lastRestoredGroupCount =
            response.longOrNull("restoredGroups")?.toInt() ?: 0
        // 本机记录已绑定账号（覆盖安装保留，换账号检测/诊断用）。
        if (accountId != null) {
            runCatching { identityStore.rememberBoundAccount(accountId) }
        }
        // relay 按账号在原 deviceId 上换钥恢复（任务 B）：明示一次。
        if (response.booleanOrNull("recoveredViaAccount") == true) {
            lastIdentityRecoveryMessage =
                L10n.t("本机设备身份与服务器记录冲突，已按你的账号自动恢复并合并") +
                    L10n.t("旧设备记录，群组和成员都不受影响，无需重启应用。")
            lastIdentityRecoveryMessage?.let { message ->
                runCatching { identityStore.rememberRecoveryMessage(message) }
            }
        }
    }

    /**
     * 取注册挑战并签名，返回 (nonce, signatureBase64)。
     * canonical 与 relay 逐字节一致：
     * `mylove-device-register-v1\n<deviceId>\n<publicKeyBase64>\n<nonce>`
     * 旧 relay 无 /device/challenge（404）返回 null 回退无证明注册；
     * 其余错误（网络/限速/签名失败）向上抛，不静默降级。
     */
    private suspend fun fetchKeyProof(
        deviceId: String,
        publicKeyBase64: String,
    ): Pair<String, String>? {
        val challenge = try {
            http.postJson(
                "/device/challenge",
                buildJsonObject { put("deviceId", deviceId) },
            )
        } catch (error: BillingApiException) {
            if (error.httpCode == 404) return null
            throw error
        }
        val nonce = challenge.stringOrNull("nonce")
            ?.takeIf { it.isNotBlank() }
            ?: throw BillingApiException(
                httpCode = -1,
                serverCode = "bad_response",
                message = L10n.t("服务器返回的设备验证信息不完整，请重试"),
            )
        val canonical = "mylove-device-register-v1\n$deviceId\n" +
            "$publicKeyBase64\n$nonce"
        val signature = identityStore.signBase64(
            canonical.toByteArray(Charsets.UTF_8),
        )
        return nonce to signature
    }

    private fun parseGroup(obj: JsonObject): OwnGroup? {
        val groupId = obj.stringOrNull("groupId") ?: return null
        return OwnGroup(
            groupId = groupId,
            name = obj.stringOrNull("name") ?: L10n.t("未命名群组"),
            role = obj.stringOrNull("role"),
            memberCount = obj.longOrNull("memberCount")?.toInt() ?: 0,
            createdAtMs = obj.longOrNull("createdAt"),
        )
    }

    private fun mapError(error: BillingApiException, fallback: String): String =
        when (error.serverCode) {
            "invalid_invite_code" -> L10n.t("邀请码不对，请核对后重新输入")
            "locked" -> L10n.t("邀请码输错太多次，已暂时锁定，请过一会儿再试")
            "group_full" -> L10n.t("这个群组人满了，暂时加不进去")
            "group_limit_reached" -> L10n.t("你加入的群组太多了，先退出不用的群组再试")
            "invalid_group_name" -> L10n.t("群组名称要填 1–64 个字")
            "not_group_member" -> L10n.t("你不在这个群组里了，请刷新列表")
            "group_not_found" -> L10n.t("这个群组不存在了，请刷新列表")
            "device_public_key_conflict" ->
                L10n.t("本机设备身份与服务器记录冲突：请登录原账号自动恢复，") +
                    L10n.t("或到群组页清理旧设备后重新加入（重启应用解决不了）")
            "account_device_limit" -> L10n.t("这个账号近期活跃的设备太多了，请在设置里移除不用的旧设备后再试")
            "device_key_proof_invalid" -> L10n.t("设备身份验证失败，请重试")
            "device_key_proof_required" -> L10n.t("应用版本太旧，请更新应用后再试")
            "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
            else -> when {
                error.httpCode == 401 -> L10n.t("设备登录状态失效，请重试")
                error.httpCode == 429 -> error.rateLimitMessage()
                error.httpCode in 500..599 -> L10n.t("服务器繁忙，请稍后重试")
                else -> fallback
            }
        }

    private fun encodeQueryValue(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun JsonObject.booleanOrNull(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

    companion object {
        /**
         * 全进程共享的设备令牌状态：所有 GroupClient 实例共用
         * 一份令牌 + 一把单飞锁。并发 ensure 只真正注册一次，
         * 其余等锁后直接命中缓存。
         */
        private val tokenMutex = Mutex()

        @Volatile
        private var deviceToken: String? = null

        @Volatile
        private var deviceTokenExpiresAtMs: Long = 0L

        /** 当前设备令牌登记时绑定的账号 id；null = 未绑账号登记。 */
        @Volatile
        private var deviceTokenAccountId: String? = null

        /**
         * 最近一次设备登记时 relay 按账号恢复的群组数（任务 D）。
         * 共享后任一实例注册、UI 实例都能读到。仅供提示/诊断。
         */
        @Volatile
        var lastRestoredGroupCount: Int = 0
            internal set

        /**
         * 最近一次设备身份冲突自愈的中文说明（任务 B），UI 展示
         * 一次后调 consumeIdentityRecoveryMessage 清除。
         */
        @Volatile
        var lastIdentityRecoveryMessage: String? = null
            internal set

        /** 注册失败负缓存：冷却截止/上次失败文案/当时账号。 */
        @Volatile
        private var nextRegisterAttemptAtMs: Long = 0L

        @Volatile
        private var lastRegisterFailure: String? = null

        @Volatile
        private var lastRegisterFailureAccountId: String? = null

        @Volatile
        private var consecutiveRegisterFailures: Int = 0

        /** 上次 401 强制刷新时刻，节流防令牌持续被拒时连环注册。 */
        @Volatile
        private var lastForceRefreshAtMs: Long = 0L

        /** 账号绑定失败后的重试节流（防未绑定回退后每请求重注册）。 */
        @Volatile
        private var lastBindAttemptAccountId: String? = null

        @Volatile
        private var nextBindAttemptAtMs: Long = 0L

        /** 401 强制刷新最小间隔。 */
        private const val FORCE_REFRESH_MIN_INTERVAL_MS = 15_000L
    }
}
