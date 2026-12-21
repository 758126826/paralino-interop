package app.paralino.android.interop.push

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.BillingServerConfig
import app.paralino.android.interop.billing.stringOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 一家推送通道在服务器上的配置状态。 */
data class PushProviderStatus(
    val provider: String,
    val label: String,
    /** 服务器是否已配置该厂商推送（配了密钥才能真推）。 */
    val configured: Boolean,
    /** 本机是否已把 token 注册给服务器（服务器回了才算）。 */
    val registered: Boolean = false,
)

/**
 * 注册结果（修复轮9 防假成功）：token 被服务器收下
 * 不等于能推——[configured] 为 false/null 时服务器
 * 还没配该厂商密钥，现在推不了，界面必须明示，
 * 不许显示「已注册，可以推」。
 */
data class PushRegisterOutcome(
    /** 服务器是否已配置该通道密钥；null=服务器没明说。 */
    val configured: Boolean?,
    /** 服务器是否确认收下了本机 token。 */
    val registered: Boolean,
)

sealed interface PushResult<out T> {
    data class Success<T>(val data: T) : PushResult<T>
    data class Failed(val message: String) : PushResult<Nothing>
}

/**
 * 推送注册/状态（修复轮8，relay 同步实现契约）：
 * - GET /push/status：各厂商 configured 状态。
 * - POST /push/register {provider, token}：注册本机 token。
 *
 * 状态解析容忍多种形态：{providers:{fcm:{configured:true},
 * huawei:false}}、{providers:[{provider,configured}]}、
 * {configured:["fcm"]}、{fcm:{configured:true}} 等。
 * 旧服务器 404 明示未开通，不假装已配置。
 */
class PushClient(
    private val serverConfig: BillingServerConfig,
    private val appContext: Context? = null,
) {
    private val http = BillingHttp(serverConfig)

    /**
     * 账号令牌先行；401/403 且有 Context 时回退设备令牌
     * 重试一次（契约未明示令牌种类，两种都兼容）。
     */
    private suspend fun <T> withTokenFallback(
        block: suspend (BillingHttp) -> T,
    ): T = try {
        block(http)
    } catch (error: BillingApiException) {
        val context = appContext
        if (context == null ||
            (error.httpCode != 401 && error.httpCode != 403)
        ) {
            throw error
        }
        val deviceToken = when (
            val tokenResult = app.paralino.android.interop.group
                .GroupClient(context).deviceToken()
        ) {
            is app.paralino.android.interop.group.GroupResult.Success ->
                tokenResult.data
            is app.paralino.android.interop.group.GroupResult.Failed ->
                throw error
        }
        block(
            BillingHttp(
                app.paralino.android.interop.ServerConfig
                    .serverConfig { deviceToken },
            ),
        )
    }

    suspend fun status(): PushResult<List<PushProviderStatus>> =
        try {
            val response = withTokenFallback {
                it.getJson("/push/status")
            }
            PushResult.Success(parseStatus(response))
        } catch (error: BillingApiException) {
            PushResult.Failed(
                if (error.httpCode == 404) {
                    L10n.t("服务器还没开通推送状态接口（旧版本）")
                } else {
                    L10n.t("推送状态加载失败，请检查网络后重试")
                },
            )
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) {
                throw error
            }
            PushResult.Failed(L10n.t("推送状态加载失败，请检查网络后重试"))
        }

    suspend fun register(
        provider: String,
        token: String,
    ): PushResult<PushRegisterOutcome> = try {
        val response = withTokenFallback { fallbackHttp ->
            fallbackHttp.postJsonOrEmpty(
                "/push/register",
                buildJsonObject {
                    put("provider", provider)
                    put("token", token)
                },
            )
        }
        // 服务器明说失败（ok=false/success=false）不算成功，
        // 哪怕 HTTP 是 200。
        val ok = (response["ok"] as? JsonPrimitive)?.booleanOrNull
            ?: (response["success"] as? JsonPrimitive)?.booleanOrNull
        if (ok == false) {
            PushResult.Failed(
                response.stringOrNull("message")
                    ?: L10n.t("推送注册被服务器拒绝，请稍后重试"),
            )
        } else {
            val providerObj = (response["providers"] as? JsonObject)
                ?.get(provider.lowercase()) as? JsonObject
            val configured = (response["configured"] as? JsonPrimitive)
                ?.booleanOrNull
                ?: (providerObj?.get("configured") as? JsonPrimitive)
                    ?.booleanOrNull
            val registered = (response["registered"] as? JsonPrimitive)
                ?.booleanOrNull
                ?: (providerObj?.get("registered") as? JsonPrimitive)
                    ?.booleanOrNull
                ?: true
            PushResult.Success(
                PushRegisterOutcome(
                    configured = configured,
                    registered = registered,
                ),
            )
        }
    } catch (error: BillingApiException) {
        PushResult.Failed(
            if (error.httpCode == 404) {
                L10n.t("服务器还没开通推送注册（旧版本），暂时注册不了")
            } else {
                L10n.t("推送注册失败，请稍后重试")
            },
        )
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        PushResult.Failed(L10n.t("推送注册失败，请稍后重试"))
    }

    private fun parseStatus(
        response: JsonObject,
    ): List<PushProviderStatus> {
        val configured = mutableMapOf<String, Boolean>()
        val registered = mutableMapOf<String, Boolean>()

        fun readEntry(provider: String, value: Any?) {
            when (value) {
                is JsonPrimitive -> {
                    value.booleanOrNull?.let {
                        configured[provider] = it
                    }
                }
                is JsonObject -> {
                    val flag = (value["configured"] as? JsonPrimitive)
                        ?.booleanOrNull
                        ?: (value["enabled"] as? JsonPrimitive)
                            ?.booleanOrNull
                    if (flag != null) configured[provider] = flag
                    (value["registered"] as? JsonPrimitive)
                        ?.booleanOrNull?.let {
                            registered[provider] = it
                        }
                }
            }
        }

        val providersObj = response["providers"] as? JsonObject
        providersObj?.entries?.forEach { (key, value) ->
            readEntry(key.lowercase(), value)
        }
        (response["providers"] as? JsonArray)?.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val provider = obj.stringOrNull("provider")
                ?: obj.stringOrNull("name") ?: return@forEach
            readEntry(provider.lowercase(), obj)
        }
        (response["configured"] as? JsonArray)?.forEach { element ->
            (element as? JsonPrimitive)?.content?.let {
                configured[it.lowercase()] = true
            }
        }
        (response["registered"] as? JsonArray)?.forEach { element ->
            (element as? JsonPrimitive)?.content?.let {
                registered[it.lowercase()] = true
            }
        }
        // 顶层直挂 {fcm:{configured:true}} 形态。
        KNOWN_PROVIDERS.forEach { (provider, _) ->
            if (provider !in configured) {
                response[provider]?.let { readEntry(provider, it) }
            }
        }

        val known = KNOWN_PROVIDERS.map { (provider, label) ->
            PushProviderStatus(
                provider = provider,
                label = label,
                configured = configured[provider] == true,
                registered = registered[provider] == true,
            )
        }
        val extra = configured.keys
            .filter { key -> KNOWN_PROVIDERS.none { it.first == key } }
            .map { provider ->
                PushProviderStatus(
                    provider = provider,
                    label = provider,
                    configured = configured[provider] == true,
                    registered = registered[provider] == true,
                )
            }
        return known + extra
    }

    companion object {
        /** 已知厂商通道（wire 名 -> 显示名）。 */
        val KNOWN_PROVIDERS: List<Pair<String, String>> = listOf(
            "fcm" to "FCM（谷歌）",
            "huawei" to "华为",
            "xiaomi" to "小米",
            "oppo" to "OPPO",
            "vivo" to "vivo",
            "honor" to "荣耀",
            "meizu" to "魅族",
        )
    }
}

/**
 * FCM token 获取框架（修复轮8）：主代码不直接依赖 Firebase
 * 类（只有 playStore 版带 firebase-messaging，direct/F-Droid
 * 版没有），全部反射调用。没有 google-services.json /
 * Firebase 未初始化 / 类不存在时返回 null 并明示原因，
 * 绝不崩溃。
 */
object FcmTokenProvider {

    sealed interface TokenResult {
        data class Success(val token: String) : TokenResult
        data class Unavailable(val reason: String) : TokenResult
    }

    suspend fun fetchToken(context: Context): TokenResult =
        withContext(Dispatchers.IO) {
            runCatching { fetchTokenBlocking(context) }
                .getOrElse {
                    TokenResult.Unavailable(
                        L10n.t("FCM 暂时不可用，请稍后重试"),
                    )
                }
        }

    private fun fetchTokenBlocking(context: Context): TokenResult {
        val firebaseAppClass = try {
            Class.forName("com.google.firebase.FirebaseApp")
        } catch (error: ClassNotFoundException) {
            return TokenResult.Unavailable(
                L10n.t("这个版本没带 FCM（直装版），推送靠应用保活和打开时补拉"),
            )
        }
        val apps = firebaseAppClass
            .getMethod("getApps", Context::class.java)
            .invoke(null, context.applicationContext) as? List<*>
        if (apps.isNullOrEmpty()) {
            return TokenResult.Unavailable(
                L10n.t(
                    "FCM 还没配置（缺 google-services.json），配置好后这里就能注册",
                ),
            )
        }
        val messagingClass = Class.forName(
            "com.google.firebase.messaging.FirebaseMessaging",
        )
        val messaging = messagingClass
            .getMethod("getInstance").invoke(null)
        val task = messagingClass.getMethod("getToken")
            .invoke(messaging) ?: return TokenResult.Unavailable(
            L10n.t("FCM 暂时不可用，请稍后重试"),
        )
        // Task<String> 成功/失败监听用动态代理接，不引 GMS 类。
        val latch = CountDownLatch(1)
        var token: String? = null
        var failed = false
        val successListenerClass = Class.forName(
            "com.google.android.gms.tasks.OnSuccessListener",
        )
        val failureListenerClass = Class.forName(
            "com.google.android.gms.tasks.OnFailureListener",
        )
        val successProxy = java.lang.reflect.Proxy.newProxyInstance(
            successListenerClass.classLoader,
            arrayOf(successListenerClass),
        ) { _, _, args ->
            token = args?.firstOrNull() as? String
            latch.countDown()
            null
        }
        val failureProxy = java.lang.reflect.Proxy.newProxyInstance(
            failureListenerClass.classLoader,
            arrayOf(failureListenerClass),
        ) { _, _, _ ->
            failed = true
            latch.countDown()
            null
        }
        task.javaClass
            .getMethod("addOnSuccessListener", successListenerClass)
            .invoke(task, successProxy)
        task.javaClass
            .getMethod("addOnFailureListener", failureListenerClass)
            .invoke(task, failureProxy)
        if (!latch.await(15, TimeUnit.SECONDS) || failed ||
            token.isNullOrBlank()
        ) {
            return TokenResult.Unavailable(
                L10n.t("FCM token 没拿到（网络或谷歌服务问题），稍后再试"),
            )
        }
        return TokenResult.Success(token!!)
    }
}
