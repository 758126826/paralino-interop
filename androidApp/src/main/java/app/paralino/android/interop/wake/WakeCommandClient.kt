package app.paralino.android.interop.wake

import app.paralino.android.interop.model.ConsentRequest
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 唤醒命令客户端：向中继拉取待处理命令、上报回执、nonce 防重放、过期丢弃，
 * 并把解密后的 [ConsentRequest] 交给确认界面（与 ConsentModels 对接）。
 *
 * 依赖：OkHttp 5.5.1 已在 androidApp 中（与 RelaySignalingClient 同一依赖），
 * 无需新增。本类所有网络方法都是阻塞调用，必须在后台线程执行
 * （推送回调里用 goAsync/协程/既有 Worker 承接，见 WAKE.md 接线说明），
 * 禁止在主线程调用，禁止为拉命令新开常驻线程轮询。
 *
 * 线缆格式（与 paralino-relay server.js /command 端点一致，勿改字段名）：
 * - POST /command            发起方暂存命令 → {commandId,status,pushTriggered,...}
 * - GET  /command?device=<id> 目标方拉取未过期命令（中继顺带把 QUEUED→DELIVERED）
 * - POST /command/:id/receipt 目标方上报回执状态（非法迁移中继返回 409）
 * - GET  /command/:id         发起方查状态（不含加密载荷）
 *
 * 安全边界：
 * - 本类不做加密/解密/验签：载荷加解密由上层注入 [WakePayloadCrypto]
 *   （接 parasodium 既有体系、配对时钉住的对方公钥），本类只搬运密文。
 * - 收到命令 ≠ 授权：解密校验通过后也只是弹确认（[WakeConsentPresenter]），
 *   对方同意（CONSENTED 回执）后才走 ConsentGrant 签发与会话启动；
 *   本类永不直接启动摄像头/麦克风/屏幕采集。
 * - authToken 为短期令牌时放 Authorization 头，不要把长期密钥放 URL。
 *   注意：当前中继 /command 与其他端点一样尚无鉴权（见 WAKE.md 已知限制），
 *   接入时应给中继加设备鉴权后再上线，本类已预留令牌传递。
 */
class WakeCommandClient(
    /** 例如 "https://relay.example.com"（不带末尾斜杠）。 */
    private val baseUrl: String,
    private val localDeviceId: String,
    private val nonceStore: ProcessedNonceStore,
    private val crypto: WakePayloadCrypto,
    private val presenter: WakeConsentPresenter,
    private val authTokenProvider: () -> String? = { null },
    private val okHttpClient: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    // ---------------------------------------------------------------- 发起方

    /**
     * 发起方：暂存一条唤醒命令到中继，中继尽力触发推送
     * （目标 WS 在线直达 / 已配置 webhook 时 POST 最小载荷；都没配则仅暂存，
     * 响应 pushTriggered=false，目标下次打开应用/推送通道恢复时补拉）。
     * [consentRequest] 会经 [WakePayloadCrypto.encrypt] 加密后才上送，
     * 理由等明文绝不进中继。
     */
    @Throws(IOException::class)
    fun enqueueCommand(
        type: WakeCommandType,
        consentRequest: ConsentRequest,
        commandId: String,
        nonce: String,
        now: Long = System.currentTimeMillis(),
        ttlMs: Long = PowerPolicy.DEFAULT_COMMAND_TTL_MS,
    ): EnqueueResult {
        require(consentRequest.fromDeviceId == localDeviceId) { "request not from local device" }
        require(type.toConsentScope() == consentRequest.scope) { "type/scope mismatch" }
        require(ttlMs in 1..PowerPolicy.MAX_COMMAND_TTL_MS) { "ttl out of range" }
        val command = WakeCommand(
            commandId = commandId,
            type = type,
            fromDeviceId = localDeviceId,
            toDeviceId = consentRequest.toDeviceId,
            encryptedPayloadBase64 = crypto.encrypt(consentRequest, consentRequest.toDeviceId),
            issuedAt = now,
            expiresAt = now + ttlMs,
            nonce = nonce,
        )
        val body = json.encodeToString(
            WireCommand(
                commandId = command.commandId,
                type = command.type.wireName,
                fromDeviceId = command.fromDeviceId,
                toDeviceId = command.toDeviceId,
                encryptedPayload = command.encryptedPayloadBase64,
                issuedAt = command.issuedAt,
                expiresAt = command.expiresAt,
                nonce = command.nonce,
            ),
        )
        val response = execute(
            requestBuilder("/command")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
        )
        val wire = json.decodeFromString<WireEnqueueResponse>(response)
        return EnqueueResult(
            commandId = wire.commandId,
            status = CommandReceiptStatus.fromWireName(wire.status)
                ?: CommandReceiptStatus.QUEUED,
            pushTriggered = wire.pushTriggered,
            expiresAt = wire.expiresAt,
        )
    }

    /** 发起方查命令状态（对方看到/同意/拒绝/超时）。查不到返回 null。 */
    @Throws(IOException::class)
    fun queryStatus(commandId: String): CommandReceipt? {
        val response = executeOrNull(requestBuilder("/command/${encode(commandId)}").get().build())
            ?: return null
        val wire = json.decodeFromString<WireStatusResponse>(response)
        val status = CommandReceiptStatus.fromWireName(wire.status) ?: return null
        return CommandReceipt(
            commandId = wire.commandId,
            status = status,
            updatedAt = wire.updatedAt,
            detail = wire.detail.orEmpty(),
        )
    }

    // ---------------------------------------------------------------- 目标方

    /**
     * 推送到达时的入口（UnifiedPush onMessage / FCM onMessageReceived /
     * direct 版 WS 直达消息转交，见 WAKE.md）。只处理 hint 指的那条命令；
     * hint 为 null（推送无载荷、只是「有新消息」信号）时拉取全部待处理。
     *
     * 返回实际弹了确认的命令数。过期/重放/校验失败的命令静默丢弃并回执，
     * 不弹确认、不打扰用户。处理完即返回，调用方随即释放 WakeLock 回睡。
     */
    @Throws(IOException::class)
    fun onPushWake(hint: PushWakeHint?): Int {
        val pending = fetchPending()
        val targets = if (hint == null) {
            pending
        } else {
            pending.filter { it.commandId == hint.commandId }
        }
        var presented = 0
        for (command in targets) {
            if (processCommand(command)) presented += 1
        }
        return presented
    }

    /** 拉取发给本机的未过期命令（中继已过滤过期并推进 DELIVERED）。 */
    @Throws(IOException::class)
    fun fetchPending(): List<WakeCommand> {
        val response = execute(
            requestBuilder("/command?device=${encode(localDeviceId)}").get().build(),
        )
        val wire = json.decodeFromString<WireFetchResponse>(response)
        return wire.commands.mapNotNull { it.toWakeCommand() }
    }

    /**
     * 处理一条已拉取的命令：过期丢弃 → nonce 防重放 → 结构校验 →
     * 解密并核对 ConsentRequest → 标记已处理 → 回执 WOKEN → 弹确认。
     * 确认结果经回调上报 CONSENTED/REJECTED/TIMED_OUT。
     *
     * 返回 true 表示已弹确认。任何一步失败都回执对应终态后返回 false，
     * 绝不带病弹确认，更不直接开始会话。
     */
    fun processCommand(command: WakeCommand, now: Long = System.currentTimeMillis()): Boolean {
        if (command.toDeviceId != localDeviceId) return false
        if (command.isExpiredAt(now)) {
            reportReceiptQuietly(command.commandId, CommandReceiptStatus.EXPIRED, "expired before present")
            return false
        }
        // nonce 防重放：同一 (from, nonce) 只弹一次确认。重放命令直接丢弃，
        // 不上报回执（原命令可能已终态，上报只会触发非法迁移 409）。
        if (nonceStore.isProcessed(command.fromDeviceId, command.nonce)) return false
        val problems = command.validate(now, expectedToDeviceId = localDeviceId)
        if (problems.isNotEmpty()) {
            reportReceiptQuietly(
                command.commandId,
                CommandReceiptStatus.FAILED,
                "validation: ${problems.first()}",
            )
            return false
        }
        val request = runCatching { crypto.decrypt(command) }.getOrNull()
        if (request == null || !requestMatches(command, request, now)) {
            reportReceiptQuietly(command.commandId, CommandReceiptStatus.FAILED, "decrypt/mismatch")
            return false
        }
        // 先落盘标记再弹确认：进程在弹窗期间被杀，重启后也不会重复弹同一条。
        nonceStore.markProcessed(command.fromDeviceId, command.nonce, now)
        reportReceiptQuietly(command.commandId, CommandReceiptStatus.WOKEN, "")
        presenter.present(command, request) { decision ->
            val status = when (decision) {
                WakeConsentDecision.CONSENTED -> CommandReceiptStatus.CONSENTED
                WakeConsentDecision.REJECTED -> CommandReceiptStatus.REJECTED
                WakeConsentDecision.TIMED_OUT -> CommandReceiptStatus.TIMED_OUT
            }
            reportReceiptQuietly(command.commandId, status, "")
        }
        return true
    }

    /** 解密出的请求必须与命令元数据严丝合缝，防张冠李戴/篡改元数据。 */
    private fun requestMatches(command: WakeCommand, request: ConsentRequest, now: Long): Boolean =
        request.fromDeviceId == command.fromDeviceId &&
            request.toDeviceId == command.toDeviceId &&
            request.toDeviceId == localDeviceId &&
            request.scope == command.type.toConsentScope() &&
            !request.isExpiredAt(now)

    // ---------------------------------------------------------------- 回执

    /**
     * 上报回执。非法迁移中继返回 409，本方法抛 [ReceiptRejectedException]；
     * 调用方不得改状态重试绕过（状态机是双方对齐的事实记录）。
     */
    @Throws(IOException::class)
    fun reportReceipt(commandId: String, status: CommandReceiptStatus, detail: String = "") {
        val body = json.encodeToString(
            WireReceiptRequest(status = status.name, deviceId = localDeviceId, detail = detail),
        )
        execute(
            requestBuilder("/command/${encode(commandId)}/receipt")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
        )
    }

    /** 回执上报失败不阻塞主流程（发起方最终会看到 TIMED_OUT/EXPIRED 兜底）。 */
    private fun reportReceiptQuietly(
        commandId: String,
        status: CommandReceiptStatus,
        detail: String,
    ) {
        runCatching { reportReceipt(commandId, status, detail) }
    }

    // ---------------------------------------------------------------- HTTP

    private fun requestBuilder(path: String): Request.Builder {
        val builder = Request.Builder().url(baseUrl + path)
        authTokenProvider()?.takeIf { it.isNotBlank() }?.let {
            builder.header("Authorization", "Bearer $it")
        }
        return builder
    }

    @Throws(IOException::class)
    private fun execute(request: Request): String {
        okHttpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code == 409) throw ReceiptRejectedException(text)
            if (!response.isSuccessful) {
                throw IOException("relay HTTP ${response.code} for ${request.url.encodedPath}")
            }
            return text
        }
    }

    @Throws(IOException::class)
    private fun executeOrNull(request: Request): String? {
        okHttpClient.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("relay HTTP ${response.code} for ${request.url.encodedPath}")
            }
            return text
        }
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    class ReceiptRejectedException(message: String) : IOException(message)

    data class EnqueueResult(
        val commandId: String,
        val status: CommandReceiptStatus,
        /** false = 中继未触发推送（无 WS 在线、无 webhook 配置），仅暂存。 */
        val pushTriggered: Boolean,
        val expiresAt: Long,
    )

    // 线缆 DTO：字段名与 server.js 一致，转换只在本类内。
    @Serializable
    private data class WireCommand(
        val commandId: String,
        val type: String,
        val fromDeviceId: String,
        val toDeviceId: String,
        val encryptedPayload: String,
        val issuedAt: Long,
        val expiresAt: Long,
        val nonce: String,
        val status: String? = null,
    ) {
        fun toWakeCommand(): WakeCommand? {
            val type = WakeCommandType.fromWireName(type) ?: return null
            return WakeCommand(
                commandId = commandId,
                type = type,
                fromDeviceId = fromDeviceId,
                toDeviceId = toDeviceId,
                encryptedPayloadBase64 = encryptedPayload,
                issuedAt = issuedAt,
                expiresAt = expiresAt,
                nonce = nonce,
            )
        }
    }

    @Serializable
    private data class WireFetchResponse(val commands: List<WireCommand> = emptyList())

    @Serializable
    private data class WireEnqueueResponse(
        val commandId: String,
        val status: String,
        val pushTriggered: Boolean = false,
        val expiresAt: Long,
    )

    @Serializable
    private data class WireReceiptRequest(
        val status: String,
        val deviceId: String,
        val detail: String = "",
    )

    @Serializable
    private data class WireStatusResponse(
        val commandId: String,
        val status: String,
        val updatedAt: Long,
        val detail: String? = null,
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                // 短时唤醒：超时即放弃回睡，不持锁等弱网（见 PowerPolicy）。
                .connectTimeout(PowerPolicy.FETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(PowerPolicy.FETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .writeTimeout(PowerPolicy.FETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
    }
}

/**
 * 载荷加解密接口，由上层用既有加密体系（parasodium + 配对钉住的对方公钥）实现。
 * 实现必须做发送方身份认证（签名/认证加密），否则任何人都能伪造唤醒命令弹确认骚扰。
 * 解密失败/验签失败抛异常或返回 null，客户端按 FAILED 回执并丢弃。
 */
interface WakePayloadCrypto {
    /** 把 ConsentRequest 加密给目标设备，返回 Base64 密文。 */
    fun encrypt(request: ConsentRequest, toDeviceId: String): String

    /** 解密命令载荷并校验发送方身份；失败返回 null。 */
    fun decrypt(command: WakeCommand): ConsentRequest?
}

/**
 * 已处理 nonce 持久化接口（防重放）。实现须落盘（如 DataStore/文件），
 * 进程重启后仍有效；按 [PowerPolicy.PROCESSED_NONCE_RETENTION_MS] 与
 * [PowerPolicy.PROCESSED_NONCE_MAX_ENTRIES] 清理。内存实现只可用于测试。
 */
interface ProcessedNonceStore {
    fun isProcessed(fromDeviceId: String, nonce: String): Boolean
    fun markProcessed(fromDeviceId: String, nonce: String, processedAt: Long)
}

/** 确认结果。CONSENTED 只是同意进入授权流程，不等于已开始采集。 */
enum class WakeConsentDecision { CONSENTED, REJECTED, TIMED_OUT }

/**
 * 确认界面呈现接口：实现负责弹全屏意图通知/应用内确认框
 * （见 WakeNotificationPresenter），展示请求方、范围、理由、保存申请明示，
 * 用户同意/拒绝/超时后回调 [onDecision] 且只回调一次。
 * 实现不得在用户同意前启动任何采集或 FGS。
 */
interface WakeConsentPresenter {
    fun present(
        command: WakeCommand,
        request: ConsentRequest,
        onDecision: (WakeConsentDecision) -> Unit,
    )
}
