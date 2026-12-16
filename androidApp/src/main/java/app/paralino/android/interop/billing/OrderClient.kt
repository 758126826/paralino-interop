package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import app.paralino.android.interop.ServerConfig
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 付费服务器客户端：订单（官方支付预留）、权益状态、公钥、恢复购买。
 * 激活码兑换在 LicenseRedeemClient，共用本文件的 [BillingHttp]。
 *
 * 服务器契约（A 组中继实现，字段以此为准，联调差异在报告 / BILLING_ANDROID.md 注明）：
 * - POST /order/create {deviceId, accountId, provider, productId}
 *   → {orderId, amountFen, currency, provider, expiresAt, payParams|null, status}
 * - GET /order/status?orderId=
 *   → {orderId, status, amountFen, provider, entitlementToken?}
 * - GET /entitlement/public-key → {publicKey, keyId?, algorithm?}
 * - GET /entitlement/status?deviceId= → {status, entitlementToken?, ...}
 *
 * 约定与假设（联调时逐项确认）：
 * - 时间字段 epoch 毫秒；若服务器给秒级，本文件对订单 expiresAt 做容错换算，
 *   但令牌 payload 内的时间不容错（签名内容，服务器必须给毫秒）。
 * - payParams 微信字段优先 camelCase（appId/partnerId/prepayId/packageValue/
 *   nonceStr/timeStamp/sign），同时容忍微信官方小写命名；
 *   支付宝为 {orderString}（容忍 orderInfo）。
 * - /entitlement/status 的 status 取值：active / none / revoked / refunded /
 *   expired（容忍 paid = active、not_purchased = none）。
 * - 错误响应 {code?, error?, message?} + HTTP 状态码，客户端映射通俗文案。
 *
 * 安全：
 * - 服务器地址与现有中继一致（同一 ECS 中继 host，https）。
 *   付费 / 激活码接口禁止明文 HTTP：[BillingServerConfig] 默认拒绝 http，
 *   仅本地调试可显式放开。ECS 当前若只有 http，上线前必须先上 https
 *   （域名 + 证书），否则激活码与令牌在路上可被窃听 / 篡改。
 * - 鉴权短期令牌放 Authorization 头（与 RelaySignalingClient 一致），
 *   不把长期密钥放 URL；激活码只放 POST body，不进 URL、不写日志。
 * - 本文件不打日志：payParams 含调起签名、响应含权益令牌，都不得落日志。
 */

/**
 * 付费服务器配置。地址单点：[baseUrl] 默认取
 * [ServerConfig.RELAY_BASE_URL]（与账号/绑定/信令同一 ECS relay），
 * 调用处不要再传别的地址；账号、绑定、邀请、付费、单号、激活码、
 * 截屏密钥全部经本配置取址。https 域名注入只改 ServerConfig 一行。
 * 未注入（空串）时构造直接报错（fail-closed），绝不默认上游地址；
 * 账号页占位构造走 ServerConfig.baseUrlOrPlaceholder()。
 */
data class BillingServerConfig(
    val baseUrl: String = ServerConfig.RELAY_BASE_URL,
    /** 短期鉴权令牌提供者；无鉴权时返回 null。令牌由自有账号登录下发。 */
    val authTokenProvider: () -> String? = { null },
    /** 仅本地调试可 true；正式版必须 false（单点开关，勿在调用处传 true）。 */
    val allowInsecureHttpForDebug: Boolean = ServerConfig.ALLOW_INSECURE_HTTP_FOR_DEBUG,
) {
    init {
        val trimmed = baseUrl.trim()
        require(trimmed.isNotEmpty()) {
            L10n.t("服务器地址还没配置好：请在 interop/ServerConfig.RELAY_BASE_URL 填入 https 域名")
        }
        require(
            trimmed.startsWith("https://") ||
                (allowInsecureHttpForDebug && trimmed.startsWith("http://")),
        ) {
            L10n.t("付费服务器必须用 https（激活码与权益令牌不能明文传输）；") +
                L10n.t("本地调试请显式设置 allowInsecureHttpForDebug")
        }
    }

    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/')
}

/** 付费接口异常。[userMessage] 可直接展示给用户，[serverCode] 供逻辑分流。 */
class BillingApiException(
    val httpCode: Int,
    val serverCode: String?,
    message: String,
    cause: Throwable? = null,
    /** 服务器 429 给出的等待秒数；null 表示服务器没给。 */
    val retryAfterSeconds: Int? = null,
) : Exception(message, cause) {

    /** 限流文案明示等待时长，不再只说稍后再试。 */
    fun rateLimitMessage(action: String = L10n.t("操作")): String {
        val wait = retryAfterSeconds?.takeIf { it > 0 }
        return if (wait != null) {
            L10n.tp((action), L10n.t("太频繁，请等 "), (wait), L10n.t(" 秒后再试"))
        } else {
            L10n.tp((action), L10n.t("太频繁，请等约 1 分钟后再试"))
        }
    }
    val userMessage: String
        get() = message ?: L10n.t("请求失败，请稍后重试")

    /** 是否限速（HTTP 429 或服务器限速错误码），客户端据此退避。 */
    val isRateLimited: Boolean
        get() = httpCode == 429 || serverCode in RATE_LIMIT_CODES

    companion object {
        private val RATE_LIMIT_CODES = setOf(
            "rate_limited", "too_many_requests", "locked", "license_locked",
            // 账号/验证码/邀请侧限速码（旧集合漏了这些，按
            // isRateLimited 退避的代码对它们完全不退避）。
            "account_locked", "login_locked", "too_many_attempts",
            "email_code_resend_too_soon", "invite_rate_limited",
        )
    }
}

/**
 * 共享 HTTP 层：OkHttp 异步执行 + 协程取消联动。
 * 旧实现 withContext(IO) 里同步 execute()：协程取消（离页/
 * 轮询停用）打不断在途请求，请求照样占连接、照样打 relay，
 * 新一轮又叠上去。现改 enqueue + invokeOnCancellation
 * call.cancel()，取消即真取消。
 */
internal class BillingHttp(
    private val config: BillingServerConfig,
    private val okHttpClient: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun postJson(path: String, body: JsonObject): JsonObject =
        execute(path, body.toString(), background = false)

    /**
     * 同 [postJson]，但服务器 2xx 返回空 body / 非 JSON 时按成功
     * 返回空对象（SOS 轨迹/结束等只认状态码的接口容错用）；
     * 非 2xx 仍抛 [BillingApiException]。
     */
    suspend fun postJsonOrEmpty(path: String, body: JsonObject): JsonObject =
        try {
            execute(path, body.toString(), background = false)
        } catch (e: BillingApiException) {
            if (e.httpCode in 200..299 && e.serverCode == "bad_response") {
                JsonObject(emptyMap())
            } else {
                throw e
            }
        }

    /**
     * [background]=true 表示轮询类请求：全进程 429 冷却期内
     * 本地直接抛 429、不发网络请求，把限速额度留给登录等
     * 用户主动操作。用户主动请求传 false，照常发出（服务器
     * 若仍限速会回真 429 并刷新冷却）。
     */
    suspend fun getJson(path: String, background: Boolean = false): JsonObject =
        execute(path, null, background)

    private suspend fun execute(
        path: String,
        bodyJson: String?,
        background: Boolean,
    ): JsonObject {
        if (background) {
            val waitMs = rateLimitWaitMs()
            if (waitMs > 0L) {
                val waitSeconds = ((waitMs + 999L) / 1000L).toInt()
                throw BillingApiException(
                    httpCode = 429,
                    serverCode = "rate_limited",
                    message = L10n.tp(L10n.t("操作太频繁，请等 "), (waitSeconds), L10n.t(" 秒后再试")),
                    retryAfterSeconds = waitSeconds,
                )
            }
        }
        val requestBuilder = Request.Builder()
            .url(config.normalizedBaseUrl + path)
            .header("Accept", "application/json")
        config.authTokenProvider()?.takeIf { it.isNotBlank() }?.let { token ->
            requestBuilder.header("Authorization", "Bearer $token")
        }
        if (bodyJson != null) {
            requestBuilder.post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
        }
        val call = okHttpClient.newCall(requestBuilder.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (!continuation.isActive) return
                    continuation.resumeWith(
                        Result.failure(
                            BillingApiException(
                                httpCode = -1,
                                serverCode = "network_error",
                                message = L10n.t("网络连接失败，请检查网络后重试"),
                                cause = error,
                            ),
                        ),
                    )
                }

                override fun onResponse(
                    call: Call,
                    response: okhttp3.Response,
                ) {
                    val result = runCatching {
                        response.use { resp ->
                            val text = resp.body?.string().orEmpty()
                            val parsed = runCatching {
                                json.parseToJsonElement(text).jsonObject
                            }.getOrNull()
                            if (!resp.isSuccessful) {
                                val retryAfter = parseRetryAfterSeconds(
                                    parsed,
                                    resp.header("Retry-After"),
                                )
                                if (resp.code == 429) {
                                    noteRateLimited(retryAfter)
                                }
                                throw BillingApiException(
                                    httpCode = resp.code,
                                    serverCode = parsed?.stringOrNull("code")
                                        ?: parsed?.stringOrNull("error"),
                                    message = parsed?.stringOrNull("message")
                                        ?: if (resp.code == 429 &&
                                            retryAfter != null
                                        ) {
                                            L10n.tp(L10n.t("操作太频繁，请等 "), (retryAfter), L10n.t(" 秒后再试"))
                                        } else {
                                            defaultMessageFor(resp.code)
                                        },
                                    retryAfterSeconds = retryAfter,
                                )
                            }
                            parsed ?: throw BillingApiException(
                                httpCode = resp.code,
                                serverCode = "bad_response",
                                message = L10n.t("服务器响应异常，请稍后重试"),
                            )
                        }
                    }
                    if (continuation.isActive) {
                        // 读 body 中途断网等非业务异常统一映射
                        // network_error，不把裸 IOException 抛给
                        // 只认 BillingApiException 的调用方。
                        val mapped = result.exceptionOrNull()
                            ?.takeIf { it !is BillingApiException }
                            ?.let { error ->
                                Result.failure(
                                    BillingApiException(
                                        httpCode = -1,
                                        serverCode = "network_error",
                                        message =
                                            L10n.t("网络连接失败，请检查网络后重试"),
                                        cause = error,
                                    ),
                                )
                            } ?: result
                        continuation.resumeWith(mapped)
                    }
                }
            })
        }
    }

    private fun defaultMessageFor(httpCode: Int): String = when (httpCode) {
        400 -> L10n.t("请求参数错误，请检查后重试")
        401, 403 -> L10n.t("登录状态已失效，请重新登录后重试")
        404 -> L10n.t("未找到相关记录")
        409 -> L10n.t("状态冲突，请刷新后重试")
        429 -> L10n.t("操作太频繁，请等约 1 分钟后再试")
        in 500..599 -> L10n.t("服务器繁忙，请稍后重试")
        else -> L10n.tp(L10n.t("请求失败（"), (httpCode), L10n.t("），请稍后重试"))
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * 全进程 429 冷却截止（epoch 毫秒）：任一接口收到真
         * 429 即记录，轮询类请求在此之前本地拦截不发网络。
         * 旧实现各轮询器互不知情：一个被限速、其余照打，
         * 同 IP 限速桶被轮询占满，登录也跟着 429 且越重试
         * 越续命。等待取服务器 retryAfter 夹在 5~300 秒，
         * 服务器没给按 60 秒。
         */
        @Volatile
        private var rateLimitedUntilMs: Long = 0L

        /** 记录一次真 429（非 BillingHttp 路径如 SOS 轨迹/WS 也调）。 */
        fun noteRateLimited(retryAfterSeconds: Int?) {
            val waitSeconds = (retryAfterSeconds ?: 60).coerceIn(5, 300)
            val until = System.currentTimeMillis() + waitSeconds * 1000L
            if (until > rateLimitedUntilMs) rateLimitedUntilMs = until
        }

        /** 429 冷却剩余毫秒，0 = 不在冷却期。轮询器据此停轮。 */
        fun rateLimitWaitMs(): Long =
            (rateLimitedUntilMs - System.currentTimeMillis())
                .coerceAtLeast(0L)

        /**
         * 解析重试等待秒数：body 的 retryAfterSeconds /
         * retryAfterMs / retry_after_seconds 优先，其次
         * Retry-After 头（整数秒或 HTTP 日期两种形态都认，
         * 旧实现只认整数、日期形态直接丢弃）。
         */
        fun parseRetryAfterSeconds(
            parsed: JsonObject?,
            header: String?,
        ): Int? {
            parsed?.longOrNull("retryAfterSeconds")?.let {
                return it.toInt().takeIf { seconds -> seconds > 0 }
            }
            parsed?.longOrNull("retryAfterMs")?.let {
                return ((it + 999L) / 1000L).toInt()
                    .takeIf { seconds -> seconds > 0 }
            }
            parsed?.longOrNull("retry_after_seconds")?.let {
                return it.toInt().takeIf { seconds -> seconds > 0 }
            }
            val raw = header?.trim()?.takeIf { it.isNotEmpty() }
                ?: return null
            raw.toIntOrNull()?.let {
                return it.takeIf { seconds -> seconds > 0 }
            }
            val dateMs = runCatching {
                java.text.SimpleDateFormat(
                    "EEE, dd MMM yyyy HH:mm:ss zzz",
                    java.util.Locale.US,
                ).parse(raw)?.time
            }.getOrNull() ?: return null
            val seconds = (dateMs - System.currentTimeMillis() + 999L) / 1000L
            return seconds.toInt().takeIf { it > 0 }
        }

        /**
         * 全进程共享一个 OkHttpClient（任务 E）：此前每次构造
         * BillingHttp/各客户端都新建 OkHttpClient，连接池随之
         * 丢弃，经隧道到 relay 的每个请求都要重新 TCP+TLS
         * 握手，申请/拉命令/回执每一步都多等一轮握手。
         * 共享后同 host 请求复用 keep-alive 连接，只剩往返本身。
         * 超时：连接 8s/读 12s/写 8s + 整单 30s 封顶
         * （SpeedPolicy.HTTP_CALL_SECONDS）。本客户端只发
         * 普通 HTTP；WebSocket 长连接用各自客户端，绝不能
         * 共用带整单超时的这一个（会被 30s 掐断）。
         */
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(
                    app.paralino.android.interop.extras.SpeedPolicy.HTTP_CONNECT_SECONDS,
                    TimeUnit.SECONDS,
                )
                .readTimeout(
                    app.paralino.android.interop.extras.SpeedPolicy.HTTP_READ_SECONDS,
                    TimeUnit.SECONDS,
                )
                .writeTimeout(
                    app.paralino.android.interop.extras.SpeedPolicy.HTTP_WRITE_SECONDS,
                    TimeUnit.SECONDS,
                )
                .callTimeout(
                    app.paralino.android.interop.extras.SpeedPolicy.HTTP_CALL_SECONDS,
                    TimeUnit.SECONDS,
                )
                .build()
        }

        fun defaultClient(): OkHttpClient = sharedClient
    }
}

internal fun JsonObject.stringOrNull(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.longOrNull(name: String): Long? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    return if (primitive.isString) {
        primitive.content.toLongOrNull()
    } else {
        primitive.content.toLongOrNull()
    }
}

internal fun encodeQuery(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name())

/** epoch 秒 / 毫秒容错：小于 10^11 的按秒换算为毫秒（订单时间字段专用）。 */
internal fun normalizeEpochMs(value: Long?): Long? = when {
    value == null || value <= 0 -> null
    value < 100_000_000_000L -> value * 1000
    else -> value
}

/** 服务器权益状态（/entitlement/status）。 */
data class EntitlementServerStatus(
    val kind: Kind,
    val rawStatus: String?,
    val entitlementToken: String?,
    /** 服务器标注的来源（order / license），无则 UNKNOWN。仅展示用。 */
    val source: EntitlementSource = EntitlementSource.UNKNOWN,
) {
    enum class Kind { ACTIVE, NONE, REVOKED, EXPIRED, UNKNOWN }
}

/** 恢复购买 / 支付后确认结果。 */
sealed interface RestoreResult {
    data class Restored(val entitlement: Entitlement) : RestoreResult
    data object NotPurchased : RestoreResult
    data object Revoked : RestoreResult
    data class Failed(val message: String) : RestoreResult
}

/** 订单轮询结果。 */
sealed interface OrderPollResult {
    /** 到达终态（paid / expired / refunded / revoked）。 */
    data class Final(val order: OrderState) : OrderPollResult

    /** 超时仍未定性（可能仍在处理）。UI 提供「刷新状态」，不要判支付失败。 */
    data class TimedOut(val lastOrder: OrderState?) : OrderPollResult
}

/**
 * 订单与权益客户端。官方支付未开通期间，订单方法不会被 UI 调用，
 * 但权益状态 / 公钥 / 恢复购买是激活码主路径也要用的（换机恢复、撤销校验）。
 */
class OrderClient(
    config: BillingServerConfig,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
    private val billingConfig: BillingConfig = BillingConfig.DEFAULT,
) {
    private val http = BillingHttp(config, okHttpClient)

    /**
     * 创建官方支付订单。开关关时直接抛错拦截，防止 UI 误调生成无用订单。
     * 金额 / 币种 / 渠道与本地商品不一致时拒绝（防服务器配置错误让用户多付钱）。
     */
    suspend fun createOrder(
        deviceId: String,
        accountId: String,
        provider: PayProvider,
        product: Product = billingConfig.product,
    ): OrderState {
        check(billingConfig.officialPaymentEnabled) {
            L10n.t("官方支付暂未开通，请使用激活码兑换")
        }
        val response = http.postJson(
            "/order/create",
            buildJsonObject {
                put("deviceId", deviceId)
                put("accountId", accountId)
                put("provider", provider.wireName)
                put("productId", product.productId)
            },
        )
        val order = parseOrder(response, fallbackProvider = provider, product = product)
        if (order.amountFen != product.amountFen || order.currency != product.currency) {
            throw BillingApiException(
                httpCode = -1,
                serverCode = "amount_mismatch",
                message = L10n.t("订单金额异常，已停止支付，请联系客服"),
            )
        }
        if (order.provider != provider) {
            throw BillingApiException(
                httpCode = -1,
                serverCode = "provider_mismatch",
                message = L10n.t("订单渠道异常，已停止支付，请联系客服"),
            )
        }
        return order
    }

    /**
     * 查订单状态（支付回调后 / 回前台 / 用户点刷新时调用）。
     * 必须带本机 [deviceId]：服务器凭 orderId+deviceId 双匹配才回
     * 订单（含 paid 时的权益令牌），只知道 orderId 查不到（阶段44-4）。
     */
    suspend fun getOrderStatus(orderId: String, deviceId: String): OrderState {
        val response = http.getJson(
            "/order/status?orderId=${encodeQuery(orderId)}" +
                "&deviceId=${encodeQuery(deviceId)}",
        )
        return parseOrder(response, fallbackProvider = null, product = billingConfig.product)
    }

    /**
     * 轮询订单直到终态或超时：初始间隔 2s，指数退避到上限 10s。
     * 网络错误不中断轮询（支付确认期网络抖动常见），超时后返回 TimedOut
     * 让 UI 提示稍后刷新，绝不因超时判支付失败或重复下单。
     */
    suspend fun pollOrderUntilFinal(
        orderId: String,
        deviceId: String,
        timeoutMs: Long = 120_000,
        initialDelayMs: Long = 2_000,
        maxDelayMs: Long = 10_000,
        onUpdate: (OrderState) -> Unit = {},
    ): OrderPollResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        var delayMs = initialDelayMs
        var lastOrder: OrderState? = null
        while (true) {
            var rateLimitWaitMs = 0L
            val order = try {
                getOrderStatus(orderId, deviceId)
            } catch (error: CancellationException) {
                // 取消不是网络抖动：旧 runCatching 把取消也吞了，
                // 离页后轮询还继续打服务器。
                throw error
            } catch (error: BillingApiException) {
                if (error.isRateLimited) {
                    // 429 按服务器给的等待退避（没给按 60s），
                    // 不再 2~10s 照打把限速续命。
                    rateLimitWaitMs =
                        ((error.retryAfterSeconds ?: 60).coerceIn(5, 300)) *
                            1000L
                }
                null
            } catch (error: Exception) {
                null
            }
            if (order != null) {
                lastOrder = order
                onUpdate(order)
                if (order.status.isFinal) return OrderPollResult.Final(order)
            }
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) return OrderPollResult.TimedOut(lastOrder)
            delay(minOf(maxOf(delayMs, rateLimitWaitMs), remaining))
            delayMs = minOf(maxDelayMs, (delayMs * 3) / 2)
        }
    }

    /** 拉取服务器 Ed25519 公钥（原始编码字符串，规范化与 pinning 在 EntitlementStore）。 */
    suspend fun fetchPublicKeyEncoded(): String {
        val response = http.getJson("/entitlement/public-key")
        return response.stringOrNull("publicKey")
            ?: response.stringOrNull("publicKeyBase64Url")
            ?: response.stringOrNull("publicKeyBase64")
            ?: throw BillingApiException(
                httpCode = -1,
                serverCode = "bad_response",
                message = L10n.t("服务器未返回验签公钥，请稍后重试"),
            )
    }

    /**
     * 查服务器权益状态。契约以 deviceId 为键；accountId 有则一并带上
     * （换机恢复时服务器按账号找回权益，见 BILLING_ANDROID.md 换机流程）。
     */
    suspend fun fetchEntitlementStatus(
        deviceId: String,
        accountId: String? = null,
    ): EntitlementServerStatus {
        val path = buildString {
            append("/entitlement/status?deviceId=")
            append(encodeQuery(deviceId))
            if (!accountId.isNullOrBlank()) {
                append("&accountId=")
                append(encodeQuery(accountId))
            }
        }
        val response = http.getJson(path)
        val rawStatus = response.stringOrNull("status")
        val kind = when (rawStatus?.lowercase()) {
            "active", "paid", "redeemed", "confirmed" ->
                EntitlementServerStatus.Kind.ACTIVE
            "none", "not_purchased", "notpurchased" -> EntitlementServerStatus.Kind.NONE
            "revoked", "refunded" -> EntitlementServerStatus.Kind.REVOKED
            "expired" -> EntitlementServerStatus.Kind.EXPIRED
            else -> EntitlementServerStatus.Kind.UNKNOWN
        }
        return EntitlementServerStatus(
            kind = kind,
            rawStatus = rawStatus,
            entitlementToken = response.stringOrNull("entitlementToken"),
            source = when (response.stringOrNull("source")?.lowercase()) {
                "order" -> EntitlementSource.ORDER
                "license" -> EntitlementSource.LICENSE
                "claim" -> EntitlementSource.CLAIM
                "invite_free", "free_activate", "invite" -> EntitlementSource.INVITE_FREE
                else -> EntitlementSource.UNKNOWN
            },
        )
    }

    /**
     * 恢复购买：查服务器权益 → 有令牌则拉公钥、pinning、验签保存。
     * 换机 / 重装 / 清数据后用同账号调用；服务器按账号或设备找回权益。
     * 查到撤销时同步记录本地撤销状态（立即失效）。
     */
    suspend fun restorePurchase(
        deviceId: String,
        accountId: String,
        store: EntitlementStore,
    ): RestoreResult {
        val status = try {
            fetchEntitlementStatus(deviceId, accountId)
        } catch (error: BillingApiException) {
            return RestoreResult.Failed(error.userMessage)
        }
        return when (status.kind) {
            EntitlementServerStatus.Kind.ACTIVE -> {
                val token = status.entitlementToken
                    ?: return RestoreResult.Failed(L10n.t("服务器未返回权益令牌，请稍后重试或联系客服"))
                saveTokenFromServer(token, status.source, deviceId, accountId, store)
            }
            EntitlementServerStatus.Kind.NONE -> RestoreResult.NotPurchased
            EntitlementServerStatus.Kind.REVOKED -> {
                store.recordServerStatus(revoked = true)
                RestoreResult.Revoked
            }
            EntitlementServerStatus.Kind.EXPIRED ->
                RestoreResult.Failed(L10n.t("权益已过期，请重新购买"))
            EntitlementServerStatus.Kind.UNKNOWN ->
                RestoreResult.Failed(L10n.t("服务器权益状态未知，请稍后重试"))
        }
    }

    /**
     * 在线撤销校验（启动 / 进入付费功能前按 EntitlementStore 的节奏调用）：
     * 查到撤销立即记录失效；查到有效更新校验时间；网络失败静默返回 false
     * （离线宽限，不锁用户）。返回 true 表示已完成一次服务器确认。
     */
    suspend fun refreshRevocationStatus(
        deviceId: String,
        accountId: String?,
        store: EntitlementStore,
    ): Boolean {
        val status = runCatching {
            fetchEntitlementStatus(deviceId, accountId)
        }.getOrNull() ?: return false
        when (status.kind) {
            EntitlementServerStatus.Kind.REVOKED -> store.recordServerStatus(revoked = true)
            EntitlementServerStatus.Kind.ACTIVE -> store.recordServerStatus(revoked = false)
            else -> return false
        }
        return true
    }

    /**
     * 官方支付后确认：轮询订单 → paid 后取令牌（订单响应带则用之，
     * 否则查权益状态）→ 验签保存。SDK 回调成功后与回前台恢复都走这里，
     * 不要凭 SDK 回调直接放行。
     */
    suspend fun confirmAfterPayment(
        orderId: String,
        deviceId: String,
        accountId: String,
        store: EntitlementStore,
        onUpdate: (OrderState) -> Unit = {},
    ): RestoreResult {
        val poll = pollOrderUntilFinal(orderId, deviceId, onUpdate = onUpdate)
        val order = when (poll) {
            is OrderPollResult.Final -> poll.order
            is OrderPollResult.TimedOut ->
                return RestoreResult.Failed(L10n.t("订单状态确认超时，如已付款请稍后点「恢复购买」"))
        }
        return when (order.status) {
            OrderStatus.PAID -> {
                val token = order.entitlementToken
                    ?: runCatching {
                        fetchEntitlementStatus(deviceId, accountId).entitlementToken
                    }.getOrNull()
                    ?: return RestoreResult.Failed(L10n.t("已付款但权益未下发，请稍后点「恢复购买」"))
                saveTokenFromServer(token, EntitlementSource.ORDER, deviceId, accountId, store)
            }
            OrderStatus.REFUNDED, OrderStatus.REVOKED -> {
                store.recordServerStatus(revoked = true)
                RestoreResult.Revoked
            }
            OrderStatus.EXPIRED -> RestoreResult.Failed(L10n.t("订单已过期，请重新下单"))
            else -> RestoreResult.Failed(L10n.t("订单状态异常，请稍后重试"))
        }
    }

    /** 拉公钥 → pinning → 验签保存。公钥不一致时明确报错，不降级放行。 */
    internal suspend fun saveTokenFromServer(
        token: String,
        source: EntitlementSource,
        deviceId: String,
        /** 可空：claim 路径 accountId 可选，为空时不校验令牌 accountId（只验签 + deviceId）。 */
        accountId: String?,
        store: EntitlementStore,
    ): RestoreResult {
        val encodedKey = try {
            fetchPublicKeyEncoded()
        } catch (error: BillingApiException) {
            return RestoreResult.Failed(error.userMessage)
        }
        val publicKey = store.resolvePublicKey(encodedKey)
            ?: return RestoreResult.Failed(L10n.t("服务器验签公钥异常，请更新 App 或联系客服"))
        return when (
            val result = store.saveVerifiedToken(
                token = token,
                publicKeyRaw = publicKey,
                source = source,
                expectedAccountId = accountId,
                expectedDeviceId = deviceId,
            )
        ) {
            is EntitlementTokenResult.Valid -> RestoreResult.Restored(result.entitlement)
            is EntitlementTokenResult.Invalid ->
                RestoreResult.Failed(L10n.tp(L10n.t("权益令牌无效（"), (result.reason.label), L10n.t("），请联系客服")))
        }
    }

    private fun parseOrder(
        response: JsonObject,
        fallbackProvider: PayProvider?,
        product: Product,
    ): OrderState {
        val orderId = response.stringOrNull("orderId")
            ?: throw BillingApiException(
                httpCode = -1,
                serverCode = "bad_response",
                message = L10n.t("服务器未返回订单号，请稍后重试"),
            )
        val provider = PayProvider.fromWireName(response.stringOrNull("provider"))
            ?: fallbackProvider
            ?: throw BillingApiException(
                httpCode = -1,
                serverCode = "bad_response",
                message = L10n.t("服务器订单渠道异常，请联系客服"),
            )
        val payParamsElement = response["payParams"]
        val payParams = (payParamsElement as? JsonObject)?.let { params ->
            parsePayParams(provider, params)
        } ?: (payParamsElement as? JsonPrimitive)
            ?.takeIf { it.isString && provider == PayProvider.ALIPAY }
            ?.let { AlipayPayParams(orderString = it.content) }
        return OrderState(
            orderId = orderId,
            provider = provider,
            productId = response.stringOrNull("productId") ?: product.productId,
            amountFen = response.longOrNull("amountFen") ?: product.amountFen,
            currency = response.stringOrNull("currency") ?: product.currency,
            status = OrderStatus.fromWireName(response.stringOrNull("status")),
            expiresAt = normalizeEpochMs(response.longOrNull("expiresAt")),
            payParams = payParams,
            entitlementToken = response.stringOrNull("entitlementToken"),
        )
    }

    private fun parsePayParams(provider: PayProvider, params: JsonObject): PayParams? =
        when (provider) {
            PayProvider.WECHAT -> WechatPayParams(
                appId = params.stringOrNull("appId") ?: params.stringOrNull("appid") ?: "",
                partnerId = params.stringOrNull("partnerId")
                    ?: params.stringOrNull("partnerid")
                    ?: params.stringOrNull("mchId") ?: "",
                prepayId = params.stringOrNull("prepayId")
                    ?: params.stringOrNull("prepayid") ?: "",
                packageValue = params.stringOrNull("packageValue")
                    ?: params.stringOrNull("package") ?: "Sign=WXPay",
                nonceStr = params.stringOrNull("nonceStr")
                    ?: params.stringOrNull("noncestr") ?: "",
                timeStamp = params.stringOrNull("timeStamp")
                    ?: params.stringOrNull("timestamp")
                    ?: params.longOrNull("timeStamp")?.toString()
                    ?: params.longOrNull("timestamp")?.toString() ?: "",
                sign = params.stringOrNull("sign") ?: "",
            )
            PayProvider.ALIPAY -> (params.stringOrNull("orderString")
                ?: params.stringOrNull("orderInfo"))
                ?.let { AlipayPayParams(orderString = it) }
        }
}
