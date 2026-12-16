package app.paralino.android.interop.bind

import app.paralino.android.utils.L10n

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
 * 手机号绑定设备客户端（第十三阶段 B 组）。
 *
 * 与邀请减免严格区分：邀请码（ML 开头，billing/InviteClient）只用于
 * ¥50 付费减免；本客户端的手机号只用于「查找对方设备」，绑定必须经
 * 对方在自己设备上确认（/bind/respond accept=true）才成立。知道对方
 * 手机号不等于能绑上，更不能冒充对方——发起方身份以 Bearer 令牌为准，
 * 服务器不得只信客户端传的 deviceId / phone 声称身份。
 *
 * 服务器契约（A 组并行实现，路径已定；字段容忍别名，联调逐项确认）：
 * - POST /device/bind-phone {phone} → 绑定 / 换绑本机手机号，
 *   返回 {phoneTail?}（容忍 tail / maskedPhone）。服务器只存手机号
 *   哈希、不存完整号码（UI 据此说明，联调确认口径）。
 * - POST /device/lookup-by-phone {phone} →
 *   {devices:[{deviceId, phoneTail, isSelf}]}。任务 46-D 起服务器
 *   不再回设备名与在线状态，陌生人只凭手机号查不到对方资料；
 *   名称缺失时本机显示「对方设备」。
 * - POST /bind/request {targetDeviceId} → {requestId?, status?}
 * - POST /bind/respond {requestId, accept} → 同意 / 拒绝收到的请求
 * - GET /bind/list → {bound:[...], incoming:[...], outgoing:[...]}，
 *   条目含 peerDeviceId / deviceName / phoneTail，请求条目另含
 *   requestId；手机号只回尾号 phoneTail（容忍别名见解析处）。
 * - POST /bind/unbind {peerDeviceId}
 * - POST /bind/block、POST /bind/unblock {peerDeviceId}
 *
 * 隐私：完整手机号只出现在 bind-phone / lookup 的 POST body，
 * 不进 URL、不写日志、不落盘；响应里即使服务器误回完整 phone 字段，
 * 本客户端也只取尾号、丢弃完整号码（见 [tailOf]）。UI 永远只展示尾号。
 *
 * 鉴权与 InviteClient 一致：共用 [BillingHttp]，Bearer 短期令牌经
 * [BillingServerConfig.authTokenProvider] 注入 Authorization 头。
 *
 * 绑定成功不自动开通任何互通授权：常设授权仍由主人单独设置
 * （ui/standing），每次查看仍走互通确认 / 常设授权 / 屏蔽门禁。
 */
class BindClient(
    serverConfig: BillingServerConfig,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
) {
    private val http = BillingHttp(serverConfig, okHttpClient)

    /** 绑定 / 换绑本机手机号。成功返回尾号（服务器回尾号优先，缺失时本地取尾号）。 */
    suspend fun bindMyPhone(rawPhone: String): BindMyPhoneResult {
        val phone = normalizePhone(rawPhone)
        if (!isValidPhone(phone)) {
            return BindMyPhoneResult.Failed(L10n.t("手机号格式不对，请填写 11 位手机号"))
        }
        val response = try {
            http.postJson("/device/bind-phone", buildJsonObject { put("phone", phone) })
        } catch (error: BillingApiException) {
            return BindMyPhoneResult.Failed(mapError(error, L10n.t("手机号绑定失败，请稍后重试")))
        }
        val tail = tailOf(response) ?: phone.takeLast(4)
        return BindMyPhoneResult.Success(phoneTail = tail)
    }

    /**
     * 按对方手机号查找可绑定设备。查不到返回空列表（不是失败）：
     * 对方可能还没绑定手机号，或号码填错，UI 明示两种可能。
     */
    suspend fun lookupByPhone(rawPhone: String): BindLookupResult {
        val phone = normalizePhone(rawPhone)
        if (!isValidPhone(phone)) {
            return BindLookupResult.Failed(L10n.t("手机号格式不对，请填写对方 11 位手机号"))
        }
        val response = try {
            http.postJson(
                "/device/lookup-by-phone",
                buildJsonObject { put("phone", phone) },
            )
        } catch (error: BillingApiException) {
            // 404 视为查不到（空结果），不与网络失败混淆。
            if (error.httpCode == 404 || error.serverCode in NOT_FOUND_CODES) {
                return BindLookupResult.Success(emptyList())
            }
            return BindLookupResult.Failed(mapError(error, L10n.t("查找失败，请稍后重试")))
        }
        val devices = response.arrayOrNull("devices")
            ?: response.arrayOrNull("items")
            ?: response.arrayOrNull("results")
            ?: JsonArray(emptyList())
        return BindLookupResult.Success(
            devices.mapNotNull { element ->
                (element as? JsonObject)?.let { parseDevice(it, fallbackTail = phone.takeLast(4)) }
            },
        )
    }

    /** 向对方设备发起绑定请求；对方确认后才绑上，本方法成功只是「请求已发出」。 */
    suspend fun requestBind(targetDeviceId: String): BindActionResult {
        if (targetDeviceId.isBlank()) {
            return BindActionResult.Failed(L10n.t("设备信息不完整，请重新查找后再试"))
        }
        val response = try {
            http.postJson(
                "/bind/request",
                buildJsonObject { put("targetDeviceId", targetDeviceId) },
            )
        } catch (error: BillingApiException) {
            return BindActionResult.Failed(mapRequestError(error))
        }
        return BindActionResult.Success(
            requestId = response.stringOrNull("requestId") ?: response.stringOrNull("id"),
            status = response.stringOrNull("status"),
        )
    }

    /** 同意 / 拒绝收到的绑定请求。拒绝后对方可否再发由服务器决定（拉黑则不可）。 */
    suspend fun respond(requestId: String, accept: Boolean): BindActionResult {
        if (requestId.isBlank()) {
            return BindActionResult.Failed(L10n.t("请求信息不完整，请刷新列表后再试"))
        }
        val response = try {
            http.postJson(
                "/bind/respond",
                buildJsonObject {
                    put("requestId", requestId)
                    put("accept", accept)
                },
            )
        } catch (error: BillingApiException) {
            return BindActionResult.Failed(mapError(error, L10n.t("处理失败，请刷新后重试")))
        }
        return BindActionResult.Success(
            requestId = response.stringOrNull("requestId") ?: requestId,
            status = response.stringOrNull("status"),
        )
    }

    /** 已绑定 / 收到的请求 / 发出的请求三组列表，手机号只尾号。 */
    suspend fun list(): BindListResult {
        val response = try {
            http.getJson("/bind/list")
        } catch (error: BillingApiException) {
            return BindListResult.Failed(mapError(error, L10n.t("绑定列表加载失败，请稍后重试")))
        }
        return BindListResult.Success(
            BindList(
                bound = parsePeers(
                    response.arrayOrNull("bound")
                        ?: response.arrayOrNull("boundDevices")
                        ?: response.arrayOrNull("devices"),
                ),
                incoming = parseRequests(
                    response.arrayOrNull("incoming")
                        ?: response.arrayOrNull("incomingRequests")
                        ?: response.arrayOrNull("received"),
                    incoming = true,
                ),
                outgoing = parseRequests(
                    response.arrayOrNull("outgoing")
                        ?: response.arrayOrNull("outgoingRequests")
                        ?: response.arrayOrNull("sent"),
                    incoming = false,
                ),
                myPhoneTail = tailOf(response),
            ),
        )
    }

    /** 解绑已绑定设备。解绑不等于拉黑，对方之后仍可重新发起请求。 */
    suspend fun unbind(peerDeviceId: String): BindActionResult =
        peerAction("/bind/unbind", peerDeviceId, L10n.t("解绑失败，请稍后重试"))

    /** 拉黑对方设备：之后对方的绑定请求应被服务器直接拒绝。 */
    suspend fun block(peerDeviceId: String): BindActionResult =
        peerAction("/bind/block", peerDeviceId, L10n.t("拉黑失败，请稍后重试"))

    /** 取消拉黑。取消后不会自动恢复绑定，需要重新走请求 + 对方确认。 */
    suspend fun unblock(peerDeviceId: String): BindActionResult =
        peerAction("/bind/unblock", peerDeviceId, L10n.t("取消拉黑失败，请稍后重试"))

    private suspend fun peerAction(
        path: String,
        peerDeviceId: String,
        fallback: String,
    ): BindActionResult {
        if (peerDeviceId.isBlank()) {
            return BindActionResult.Failed(L10n.t("设备信息不完整，请刷新列表后再试"))
        }
        val response = try {
            http.postJson(path, buildJsonObject { put("peerDeviceId", peerDeviceId) })
        } catch (error: BillingApiException) {
            return BindActionResult.Failed(mapError(error, fallback))
        }
        return BindActionResult.Success(status = response.stringOrNull("status"))
    }

    private fun parseDevice(obj: JsonObject, fallbackTail: String?): BindableDevice? {
        val deviceId = obj.stringOrNull("deviceId")
            ?: obj.stringOrNull("peerDeviceId")
            ?: obj.stringOrNull("id")
            ?: return null
        return BindableDevice(
            deviceId = deviceId,
            deviceName = obj.stringOrNull("deviceName")
                ?: obj.stringOrNull("name")
                ?: L10n.t("对方设备"),
            phoneTail = tailOf(obj) ?: fallbackTail,
            alreadyBound = obj.booleanOrNull("alreadyBound")
                ?: obj.booleanOrNull("bound") ?: false,
            pending = obj.booleanOrNull("pending")
                ?: obj.booleanOrNull("requestPending") ?: false,
            blocked = obj.booleanOrNull("blocked") ?: false,
        )
    }

    private fun parsePeers(array: JsonArray?): List<BoundPeer> =
        array.orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val peerDeviceId = obj.stringOrNull("peerDeviceId")
                ?: obj.stringOrNull("deviceId")
                ?: obj.stringOrNull("id")
                ?: return@mapNotNull null
            BoundPeer(
                peerDeviceId = peerDeviceId,
                deviceName = obj.stringOrNull("deviceName")
                    ?: obj.stringOrNull("peerDeviceName")
                    ?: obj.stringOrNull("name")
                    ?: L10n.t("对方设备"),
                phoneTail = tailOf(obj),
                blocked = obj.booleanOrNull("blocked") ?: false,
                boundAtMs = normalizeEpochMs(
                    obj.longOrNull("boundAt") ?: obj.longOrNull("createdAt"),
                ),
            )
        }

    private fun parseRequests(array: JsonArray?, incoming: Boolean): List<BindRequestItem> =
        array.orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val requestId = obj.stringOrNull("requestId")
                ?: obj.stringOrNull("id")
                ?: return@mapNotNull null
            val peerDeviceId = if (incoming) {
                obj.stringOrNull("fromDeviceId") ?: obj.stringOrNull("peerDeviceId")
            } else {
                obj.stringOrNull("targetDeviceId") ?: obj.stringOrNull("peerDeviceId")
            } ?: obj.stringOrNull("deviceId") ?: ""
            BindRequestItem(
                requestId = requestId,
                peerDeviceId = peerDeviceId,
                deviceName = obj.stringOrNull("deviceName")
                    ?: obj.stringOrNull("fromDeviceName")
                    ?: obj.stringOrNull("targetDeviceName")
                    ?: obj.stringOrNull("peerDeviceName")
                    ?: obj.stringOrNull("name")
                    ?: L10n.t("对方设备"),
                phoneTail = tailOf(obj),
                status = obj.stringOrNull("status") ?: "pending",
                createdAtMs = normalizeEpochMs(
                    obj.longOrNull("createdAt") ?: obj.longOrNull("requestedAt"),
                ),
            )
        }

    /**
     * 只取尾号：优先 phoneTail / tail；服务器若误回完整 phone /
     * maskedPhone，只截最后 4 位数字，完整号码不进模型、不进 UI。
     */
    private fun tailOf(obj: JsonObject): String? {
        val raw = obj.stringOrNull("phoneTail")
            ?: obj.stringOrNull("tail")
            ?: obj.stringOrNull("myPhoneTail")
            ?: obj.stringOrNull("maskedPhone")
            ?: obj.stringOrNull("phone")
            ?: return null
        val digits = raw.filter { it.isDigit() }
        return digits.takeLast(4).takeIf { it.isNotEmpty() }
    }

    private fun mapRequestError(error: BillingApiException): String = when {
        error.isRateLimited -> error.rateLimitMessage()
        error.serverCode in ALREADY_BOUND_CODES || error.httpCode == 409 ->
            L10n.t("这台设备已经和你绑定了，不用重复请求；或已有请求在等对方确认")
        error.serverCode in BLOCKED_CODES ->
            L10n.t("对方已拒绝接收你的绑定请求，无法发送")
        error.serverCode in SELF_BIND_CODES ->
            L10n.t("不能绑定自己的这台设备，请填对方的手机号")
        error.serverCode in NOT_FOUND_CODES || error.httpCode == 404 ->
            L10n.t("没找到这台设备，请重新查找后再试")
        else -> mapError(error, L10n.t("绑定请求发送失败，请稍后重试"))
    }

    private fun mapError(error: BillingApiException, fallback: String): String = when {
        error.isRateLimited -> error.rateLimitMessage()
        error.httpCode == 401 || error.httpCode == 403 ->
            L10n.t("登录状态已失效，请重新登录后重试")
        error.httpCode == 400 -> L10n.t("填写内容格式不对，请检查后重试")
        error.serverCode == "network_error" -> L10n.t("网络连接失败，请检查网络后重试")
        else -> error.userMessage.takeIf { it.isNotBlank() } ?: fallback
    }

    companion object {
        private val NOT_FOUND_CODES = setOf(
            "not_found", "phone_not_found", "device_not_found", "user_not_found",
        )
        private val ALREADY_BOUND_CODES = setOf(
            "already_bound", "bind_already_exists", "request_pending", "already_requested",
        )
        private val BLOCKED_CODES = setOf("blocked", "peer_blocked", "bind_blocked")
        private val SELF_BIND_CODES = setOf("self_bind", "cannot_bind_self", "own_device")

        /** 手机号规范化：只保留数字，去掉空格 / 连字符 / +86 前缀。 */
        fun normalizePhone(raw: String): String {
            var digits = raw.filter { it.isDigit() }
            if (digits.length == 13 && digits.startsWith("86")) {
                digits = digits.drop(2)
            }
            return digits
        }

        /** 大陆 11 位手机号预检：1 开头、第二位 3–9。服务器仍须复核。 */
        fun isValidPhone(normalized: String): Boolean =
            normalized.length == 11 &&
                normalized[0] == '1' &&
                normalized[1] in '3'..'9' &&
                normalized.all { it.isDigit() }

        /** 尾号展示文案，如「尾号 1234」；无尾号时「尾号未知」。 */
        fun phoneTailText(tail: String?): String =
            tail?.takeIf { it.isNotBlank() }?.let { L10n.tp(L10n.t("尾号 "), (it)) } ?: L10n.t("尾号未知")
    }
}

private fun JsonObject.arrayOrNull(name: String): JsonArray? = this[name] as? JsonArray

private fun JsonObject.booleanOrNull(name: String): Boolean? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    return primitive.content.toBooleanStrictOrNull()
}

/** 按手机号查到的可绑定设备（脱敏：只有设备名 + 手机号尾号）。 */
data class BindableDevice(
    val deviceId: String,
    val deviceName: String,
    val phoneTail: String? = null,
    val alreadyBound: Boolean = false,
    val pending: Boolean = false,
    val blocked: Boolean = false,
)

/** 已绑定对方设备（脱敏：只有设备名 + 手机号尾号）。 */
data class BoundPeer(
    val peerDeviceId: String,
    val deviceName: String,
    val phoneTail: String? = null,
    val blocked: Boolean = false,
    val boundAtMs: Long? = null,
)

/** 一条绑定请求（收到 / 发出共用；peer 为对方设备）。 */
data class BindRequestItem(
    val requestId: String,
    val peerDeviceId: String,
    val deviceName: String,
    val phoneTail: String? = null,
    val status: String = "pending",
    val createdAtMs: Long? = null,
)

/** GET /bind/list 视图。[myPhoneTail] 服务器若回带则填，供「我的手机号」区展示。 */
data class BindList(
    val bound: List<BoundPeer> = emptyList(),
    val incoming: List<BindRequestItem> = emptyList(),
    val outgoing: List<BindRequestItem> = emptyList(),
    val myPhoneTail: String? = null,
)

/** 绑定 / 换绑本机手机号结果。 */
sealed interface BindMyPhoneResult {
    data class Success(val phoneTail: String) : BindMyPhoneResult
    data class Failed(val message: String) : BindMyPhoneResult
}

/** 按手机号查找结果；Success 空列表 = 没查到（对方未绑手机号或号码有误）。 */
sealed interface BindLookupResult {
    data class Success(val devices: List<BindableDevice>) : BindLookupResult
    data class Failed(val message: String) : BindLookupResult
}

/** 绑定列表结果。 */
sealed interface BindListResult {
    data class Success(val list: BindList) : BindListResult
    data class Failed(val message: String) : BindListResult
}

/** 发起 / 回应 / 解绑 / 拉黑等动作结果。 */
sealed interface BindActionResult {
    data class Success(
        val requestId: String? = null,
        val status: String? = null,
    ) : BindActionResult

    data class Failed(val message: String) : BindActionResult
}
