package app.paralino.android.interop.group

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.stringOrNull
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
 * - POST /device/register {deviceId, publicKey, displayName?,
 *   accountId?, accountToken?} → {token, expiresAt, ...}
 *   设备令牌 7 天；同 deviceId+同公钥幂等重发。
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
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
) {
    private val appContext = context.applicationContext
    private val identityStore = DeviceIdentityStore(appContext)
    private val sessionStore = AccountSessionStore(appContext)

    /** 内存中的设备令牌与过期时间（epoch 毫秒，0 = 未知）。不落盘。 */
    @Volatile
    private var deviceToken: String? = null

    @Volatile
    private var deviceTokenExpiresAtMs: Long = 0L

    /** 当前设备令牌登记时绑定的账号 id；null = 未绑账号登记。 */
    @Volatile
    private var deviceTokenAccountId: String? = null

    /**
     * 最近一次设备登记时 relay 按账号恢复的群组数（任务 D）：
     * 卸载重装后重新登录同一账号，加入过的群组自动恢复，
     * 此值 >0 表示本次恢复了这么多群组。仅供 UI 提示/诊断。
     */
    @Volatile
    var lastRestoredGroupCount: Int = 0
        private set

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
            GroupResult.Failed("设备登录状态失效，请重试")
        } else {
            GroupResult.Success(token)
        }
    }

    /** 令牌被服务器拒绝（401）后强制重新注册取新令牌。 */
    suspend fun refreshedDeviceToken(): GroupResult<String> {
        deviceToken = null
        deviceTokenExpiresAtMs = 0L
        deviceTokenAccountId = null
        ensureDeviceToken(forceRefresh = true)?.let {
            return GroupResult.Failed(it)
        }
        val token = deviceToken
        return if (token.isNullOrBlank()) {
            GroupResult.Failed("设备登录状态失效，请重试")
        } else {
            GroupResult.Success(token)
        }
    }

    suspend fun createGroup(name: String): GroupResult<CreatedOwnGroup> {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) {
            return GroupResult.Failed("群组名称要填 1–64 个字")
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
                    GroupResult.Failed("服务器返回的群组信息不完整，请刷新列表确认")
                } else {
                    GroupResult.Success(
                        CreatedOwnGroup(group, response.stringOrNull("inviteCode")),
                    )
                }
            },
            fallback = "创建群组失败，请稍后重试",
        )

    suspend fun joinGroup(inviteCode: String): GroupResult<OwnGroup> {
        val code = inviteCode.trim().uppercase().replace("-", "").replace(" ", "")
        if (code.length != 8) {
            return GroupResult.Failed("邀请码是 8 位，请检查后重新输入")
        }
        return request(
            block = {
                http.postJson("/group/join", buildJsonObject { put("inviteCode", code) })
            },
            parse = { response ->
                parseGroup(response)?.let { GroupResult.Success(it) }
                    ?: GroupResult.Failed("加入结果不完整，请刷新群组列表确认")
            },
            fallback = "加入群组失败，请稍后重试",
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
        fallback = "群组列表加载失败，请稍后重试",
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
                    OwnGroupMember(
                        deviceId = deviceId,
                        displayName = obj.stringOrNull("displayName"),
                        role = obj.stringOrNull("role"),
                        joinedAtMs = obj.longOrNull("joinedAt"),
                        isMe = deviceId == myId,
                        publicKeyBase64 = obj.stringOrNull("publicKey"),
                        gender = obj.stringOrNull("gender"),
                    )
                }
                ?: emptyList()
            GroupResult.Success(members)
        },
        fallback = "成员列表加载失败，请稍后重试",
    )

    /** 退出群组；返回是否已解散（最后一人退出时 true）。 */
    suspend fun leaveGroup(groupId: String): GroupResult<Boolean> = request(
        block = {
            http.postJson("/group/leave", buildJsonObject { put("groupId", groupId) })
        },
        parse = { response ->
            GroupResult.Success(response.booleanOrNull("dissolved") ?: false)
        },
        fallback = "退出群组失败，请稍后重试",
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
                deviceToken = null
                deviceTokenExpiresAtMs = 0L
                deviceTokenAccountId = null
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
    private suspend fun ensureDeviceToken(forceRefresh: Boolean): String? {
        val now = System.currentTimeMillis()
        // 换账号检测（任务 D）：同进程内退出旧账号、登录新账号后，
        // 旧设备令牌绑定的是旧账号，必须重新登记绑回新账号，
        // 否则群组列表还是旧账号的。未登录（游客）不触发。
        val currentAccountId = runCatching { sessionStore.load() }
            .getOrNull()?.accountId?.takeIf { it.isNotBlank() }
        val accountSwitched = currentAccountId != null &&
            deviceTokenAccountId != currentAccountId
        if (!forceRefresh && !accountSwitched && !deviceToken.isNullOrBlank() &&
            (deviceTokenExpiresAtMs == 0L || deviceTokenExpiresAtMs > now + 60_000)
        ) {
            return null
        }
        val identity = try {
            identityStore.deviceId() to identityStore.publicKeyBase64()
        } catch (error: DeviceIdentityException) {
            return error.message ?: "本机设备身份不可用，请重启应用后再试"
        }
        val session = runCatching { sessionStore.load() }.getOrNull()
        // 已登录且有 accountId：注册时顺带绑定设备到账号；
        // relay 要求同时带账号令牌证明，缺一不带，避免被拒。
        val bindAccount = session
            ?.takeIf { !it.accountId.isNullOrBlank() && it.token.isNotBlank() }
            ?.accountId
        return try {
            registerDevice(
                identity.first,
                identity.second,
                bindAccount,
                session?.token,
                session?.maskedIdentifier,
            )
            null
        } catch (error: BillingApiException) {
            if (bindAccount != null &&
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
                } catch (retryError: BillingApiException) {
                    mapError(retryError, "设备注册失败，请稍后重试")
                }
            } else {
                mapError(error, "设备注册失败，请稍后重试")
            }
        } catch (error: Exception) {
            "设备注册失败，请检查网络后重试"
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
        val response = http.postJson(
            "/device/register",
            buildJsonObject {
                put("deviceId", deviceId)
                put("publicKey", publicKeyBase64)
                put("displayName", displayName?.takeIf { it.isNotBlank() } ?: "我的手机")
                if (accountId != null && !accountToken.isNullOrBlank()) {
                    put("accountId", accountId)
                    put("accountToken", accountToken)
                }
            },
        )
        val token = response.stringOrNull("token")
        check(!token.isNullOrBlank()) { "device token missing" }
        deviceToken = token
        deviceTokenExpiresAtMs = response.longOrNull("expiresAt") ?: 0L
        deviceTokenAccountId = accountId
        // 按账号恢复的群组数（旧 relay 无此字段时为 0）。
        lastRestoredGroupCount =
            response.longOrNull("restoredGroups")?.toInt() ?: 0
        // 本机记录已绑定账号（覆盖安装保留，换账号检测/诊断用）。
        if (accountId != null) {
            runCatching { identityStore.rememberBoundAccount(accountId) }
        }
    }

    private fun parseGroup(obj: JsonObject): OwnGroup? {
        val groupId = obj.stringOrNull("groupId") ?: return null
        return OwnGroup(
            groupId = groupId,
            name = obj.stringOrNull("name") ?: "未命名群组",
            role = obj.stringOrNull("role"),
            memberCount = obj.longOrNull("memberCount")?.toInt() ?: 0,
            createdAtMs = obj.longOrNull("createdAt"),
        )
    }

    private fun mapError(error: BillingApiException, fallback: String): String =
        when (error.serverCode) {
            "invalid_invite_code" -> "邀请码不对，请核对后重新输入"
            "locked" -> "邀请码输错太多次，已暂时锁定，请过一会儿再试"
            "group_full" -> "这个群组人满了，暂时加不进去"
            "group_limit_reached" -> "你加入的群组太多了，先退出不用的群组再试"
            "invalid_group_name" -> "群组名称要填 1–64 个字"
            "not_group_member" -> "你不在这个群组里了，请刷新列表"
            "group_not_found" -> "这个群组不存在了，请刷新列表"
            "device_public_key_conflict" ->
                "本机设备身份与服务器记录冲突，请重启应用后再试"
            "account_device_limit" -> "这个账号绑定的设备太多了"
            "network_error" -> "网络连接失败，请检查网络后重试"
            else -> when {
                error.httpCode == 401 -> "设备登录状态失效，请重试"
                error.httpCode == 429 -> "操作太频繁，请稍后再试"
                error.httpCode in 500..599 -> "服务器繁忙，请稍后重试"
                else -> fallback
            }
        }

    private fun encodeQueryValue(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun JsonObject.booleanOrNull(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
}
