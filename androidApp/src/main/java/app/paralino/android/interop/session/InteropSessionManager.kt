package app.paralino.android.interop.session

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.ContextCompat
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.album.AlbumAccessManager
import app.paralino.android.interop.album.AlbumPermissionState
import app.paralino.android.interop.apps.AppUsageSnapshot
import app.paralino.android.interop.apps.UsageStatsAppUsageProvider
import app.paralino.android.interop.audit.FileAuditLog
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.CaptureQuality
import app.paralino.android.interop.billing.EntitlementStore
import app.paralino.android.interop.billing.EntitlementTokenCodec
import app.paralino.android.interop.billing.ParasodiumEntitlementVerifier
import app.paralino.android.interop.billing.PaywallDecision
import app.paralino.android.interop.billing.PaywallGate
import app.paralino.android.interop.billing.ScreenshotKeyClient
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.camera.CameraFacing
import app.paralino.android.interop.camera.CameraShareController
import app.paralino.android.interop.audio.MicShareController
import app.paralino.android.interop.group.DeviceIdentityStore
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.masking.DefaultMaskingGate
import app.paralino.android.interop.masking.MlKitOcrEngine
import app.paralino.android.interop.masking.SharedPreferencesMaskingSettingsStore
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.model.ConsentGrant
import app.paralino.android.interop.model.ConsentRequest
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.screen.ScreenShareRuntime
import app.paralino.android.interop.screen.ScreenShareService
import app.paralino.android.interop.signaling.InteropMessageType
import app.paralino.android.interop.signaling.RelaySignalingClient
import app.paralino.android.interop.signaling.SignalingEnvelope
import app.paralino.android.interop.standing.FileStandingGrantStore
import app.paralino.android.interop.standing.StandingAuthorizer
import app.paralino.android.interop.standing.StandingCanonical
import app.paralino.android.interop.webrtc.IceCandidateData
import app.paralino.android.interop.webrtc.SdpDescription
import app.paralino.android.interop.webrtc.TurnConfigClient
import app.paralino.android.interop.webrtc.WebRtcPeerConnectionFactory
import app.paralino.android.interop.vault.FileVaultRepository
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.android.interop.vault.VaultItem
import app.paralino.android.interop.vault.VaultItemType
import app.paralino.android.interop.webrtc.WebRtcScreenPeer
import app.paralino.parasodium.ParasodiumAndroid
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPair
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** 发起方会话阶段。拒绝/过期/超时都是终态并明确展示，不静默消失。 */
enum class OutgoingPhase { WAITING, ACTIVE, REJECTED, EXPIRED, FAILED, STOPPED }

data class AlbumPhotoData(
    val id: String,
    val label: String,
    val takenAtText: String? = null,
    val thumbJpeg: ByteArray? = null,
    val fullJpeg: ByteArray? = null,
)

data class OutgoingSessionUi(
    val peerDeviceId: String,
    val peerName: String,
    val scope: ConsentScope,
    val phase: OutgoingPhase,
    val detail: String = "",
    val saveAllowed: Boolean = false,
    val expiresAtMs: Long = 0L,
    val startedAtMs: Long = 0L,
    val screenshotJpeg: ByteArray? = null,
    val screenshotFullPaid: Boolean = false,
    /** 免费半屏 + 同意保存时的完整图密文（密钥托管服务器，付费后解锁）。 */
    val screenshotFullCipher: ByteArray? = null,
    val screenshotId: String? = null,
    val grantNonce: String = "",
    val albumPhotos: List<AlbumPhotoData> = emptyList(),
    val albumLoading: Boolean = false,
    val appsSnapshot: AppUsageSnapshot? = null,
    val appsPermissionGranted: Boolean = true,
    val locationText: String? = null,
    /** WebRTC 连接状态原文（connecting/connected/failed…），如实展示不假装。 */
    val viewerState: String = "",
)

data class IncomingRequestUi(
    val commandId: String,
    val peerDeviceId: String,
    val peerName: String,
    val scope: ConsentScope,
    val reason: String,
    val saveRequested: Boolean,
    val expiresAtMs: Long,
)

data class SharingUi(
    val peerDeviceId: String,
    val peerName: String,
    val scope: ConsentScope,
    val expiresAtMs: Long,
    val saveAllowed: Boolean,
    val startedAtMs: Long = System.currentTimeMillis(),
)

data class InteropUiState(
    val outgoing: Map<String, OutgoingSessionUi> = emptyMap(),
    val incoming: IncomingRequestUi? = null,
    val sharing: List<SharingUi> = emptyList(),
    val notice: String? = null,
)

/** 需要宿主 Activity 承接的系统动作（系统弹窗/权限申请不能绕过）。 */
enum class SystemAction {
    PROJECTION_CAPTURE,
    PROJECTION_LIVE,
    CAMERA_PERMISSION,
    MIC_PERMISSION,
    ALBUM_PERMISSION,
    LOCATION_PERMISSION,
}

data class PendingSystemAction(val action: SystemAction, val sessionKey: String)

/** 请求载荷：经 relay 命令队列送达，EC 签名防冒充（理由只在签名载荷内）。 */
@Serializable
internal data class RequestPayload(
    val request: ConsentRequest,
    val requesterName: String,
    val ephemeralPublicKey: String,
    val signatureBase64: String = "",
) {
    fun canonicalBytes(): ByteArray = (
        "mylove-interop-request-v1\n${request.id}\n${request.fromDeviceId}\n" +
            "${request.toDeviceId}\n${request.scope.wireName}\n${request.reason}\n" +
            "${request.requestedAt}\n${request.expiresAt}\n${request.saveRequested}\n" +
            "$requesterName\n$ephemeralPublicKey"
        ).toByteArray(Charsets.UTF_8)
}

/** 授权回传：票据 + 被请求方临时公钥，EC 签名；之后数据走 ECDH 会话密钥密文。 */
@Serializable
internal data class GrantPayload(
    val commandId: String,
    val ticket: ConsentGrant,
    val ephemeralPublicKey: String,
    val signatureBase64: String = "",
) {
    fun canonicalBytes(): ByteArray = (
        "mylove-interop-grant-v1\n$commandId\n" +
            String(StandingCanonical.consentTicketBytes(ticket), Charsets.UTF_8) +
            "\n$ephemeralPublicKey"
        ).toByteArray(Charsets.UTF_8)
}

@Serializable
internal data class StopPayload(
    val sessionKey: String,
    val scopeWireName: String,
    val reason: String,
    val timestamp: Long,
    val signatureBase64: String = "",
) {
    fun canonicalBytes(): ByteArray =
        "mylove-interop-stop-v1\n$sessionKey\n$scopeWireName\n$reason\n$timestamp"
            .toByteArray(Charsets.UTF_8)
}

/** 会话数据内层消息（AES-GCM 密文内）。二进制走 chunk 分片。 */
@Serializable
internal data class SessionDataMessage(
    val kind: String,
    val sessionKey: String,
    val text: String = "",
    val transferId: String = "",
    val chunkIndex: Int = 0,
    val chunkTotal: Int = 0,
    val chunkBase64: String = "",
)

/**
 * 互通真实流程管理器（第 3 项）：
 * 选成员发起 → relay 命令队列送达对方 → 对方任意界面弹窗同意/拒绝
 * （长期授权命中免弹，系统授权仍需）→ 同意后会话：
 * 截屏（MediaProjection 系统授权后回传，免费半屏/付费完整，敏感打码）、
 * 相册/应用情况/位置回传数据，屏幕/摄像头/麦克风 WebRTC。
 * 请求超时/拒绝/过期经命令回执 + 信令回传发起方；双方各写审计。
 *
 * 身份：本机 DeviceIdentityStore；对方 deviceId/公钥来自群组成员。
 * relay 侧强制设备令牌 + 同群/绑定；本机再验 EC 签名，双重防冒充。
 */
object InteropSessionManager {

    private const val REQUEST_TTL_MS = 5 * 60 * 1000L
    private const val POLL_INTERVAL_MS = 4_000L
    private const val CHUNK_BYTES = 90_000
    private const val MAX_ALBUM_PHOTOS = 60
    private const val MAX_ALBUM_THUMBS = 30

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(InteropUiState())
    val state: StateFlow<InteropUiState> = _state.asStateFlow()

    private val _pendingSystemAction = MutableStateFlow<PendingSystemAction?>(null)
    val pendingSystemAction: StateFlow<PendingSystemAction?> =
        _pendingSystemAction.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var enabled = false

    private var pollJob: Job? = null

    @Volatile
    private var currentDeviceToken: String? = null

    private class Session(
        val key: String,
        val peerDeviceId: String,
        val peerName: String,
        val peerPublicKey: String?,
        val scope: ConsentScope,
        val commandId: String,
        val outgoing: Boolean,
        val ephemeral: KeyPair,
        var sessionKey: SecretKeySpec? = null,
        var ticket: ConsentGrant? = null,
        var saveAllowed: Boolean = false,
        var expiresAtMs: Long = 0L,
        var requestExpiresAtMs: Long = 0L,
        var saveRequested: Boolean = false,
        var reason: String = "",
        var webRtcPeer: WebRtcScreenPeer? = null,
        var started: Boolean = false,
        var locationJob: Job? = null,
    )

    private val sessions = ConcurrentHashMap<String, Session>()
    private val signalingByPeer = ConcurrentHashMap<String, RelaySignalingClient>()
    private val connectedPeers = ConcurrentHashMap.newKeySet<String>()
    private val processedCommandIds = ConcurrentHashMap.newKeySet<String>()
    private val chunkBuffers = ConcurrentHashMap<String, MutableMap<Int, ByteArray>>()
    private val chunkMeta = ConcurrentHashMap<String, SessionDataMessage>()

    @Volatile
    private var webRtcFactory: WebRtcPeerConnectionFactory? = null

    private fun sessionKey(peerDeviceId: String, scope: ConsentScope): String =
        "$peerDeviceId|${scope.wireName}"

    private fun context(): Context =
        checkNotNull(appContext) { "InteropSessionManager 未初始化" }

    // 单例缓存：GroupClient 内含设备令牌缓存，新建会每轮轮询重新注册设备。
    @Volatile
    private var cachedIdentityStore: DeviceIdentityStore? = null
    private val identityStore: DeviceIdentityStore
        get() = cachedIdentityStore
            ?: DeviceIdentityStore(context()).also { cachedIdentityStore = it }

    @Volatile
    private var cachedGroupClient: GroupClient? = null
    private val groupClient: GroupClient
        get() = cachedGroupClient
            ?: ServerConfig.groupClient(context()).also { cachedGroupClient = it }

    @Volatile
    private var cachedAuditLog: FileAuditLog? = null
    private val auditLog: FileAuditLog
        get() = cachedAuditLog ?: FileAuditLog(
            File(context().filesDir, "interop-audit.jsonl"),
        ).also { cachedAuditLog = it }

    private fun audit(peerDeviceId: String, scope: ConsentScope, action: AuditAction, detail: String) {
        runCatching {
            auditLog.append(
                AuditEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = System.currentTimeMillis(),
                    peerDeviceId = peerDeviceId,
                    scope = scope,
                    action = action,
                    detail = detail,
                ),
            )
        }
    }

    /** 宿主（主壳/任意界面）调用：登录后启用轮询拉取请求，游客/退出停用。 */
    fun start(context: Context, loggedIn: Boolean) {
        appContext = context.applicationContext
        if (!loggedIn) {
            enabled = false
            pollJob?.cancel()
            pollJob = null
            return
        }
        if (enabled && pollJob?.isActive == true) return
        enabled = true
        pollJob?.cancel()
        pollJob = managerScope.launch {
            while (enabled) {
                runCatching { pollOnce() }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    private fun notice(text: String) {
        _state.update { it.copy(notice = text) }
    }

    // ---------------------------------------------------------------- HTTP

    private fun http(): BillingHttp = BillingHttp(
        ServerConfig.serverConfig(authTokenProvider = { currentDeviceToken }),
    )

    private suspend fun ensureToken(forceRefresh: Boolean = false): String {
        val client = groupClient
        val result = if (forceRefresh) {
            client.refreshedDeviceToken()
        } else {
            client.deviceToken()
        }
        return when (result) {
            is GroupResult.Success -> result.data.also { currentDeviceToken = it }
            is GroupResult.Failed -> throw IllegalStateException(result.message)
        }
    }

    /** 带设备令牌的 relay 请求；401 时刷新令牌重试一次。 */
    private suspend fun relayPost(path: String, body: JsonObject): JsonObject {
        ensureToken()
        return try {
            http().postJson(path, body)
        } catch (error: BillingApiException) {
            if (error.httpCode != 401) throw error
            ensureToken(forceRefresh = true)
            http().postJson(path, body)
        }
    }

    private suspend fun relayGet(path: String): JsonObject {
        ensureToken()
        return try {
            http().getJson(path)
        } catch (error: BillingApiException) {
            if (error.httpCode != 401) throw error
            ensureToken(forceRefresh = true)
            http().getJson(path)
        }
    }

    /** 查对方在群组里的登记公钥 + 显示名（验签依据，不信消息自带公钥）。 */
    private suspend fun peerIdentity(peerDeviceId: String): Pair<String, String?> {
        val client = groupClient
        val groups = (client.listGroups() as? GroupResult.Success)?.data
            ?: return "家人" to null
        for (group in groups) {
            val members = (client.members(group.groupId) as? GroupResult.Success)?.data
                ?: continue
            val member = members.firstOrNull { it.deviceId == peerDeviceId }
            if (member != null) {
                return (member.displayName ?: "家人") to member.publicKeyBase64
            }
        }
        return "家人" to null
    }

    private fun myDisplayName(): String {
        val session = runCatching { AccountSessionStore(context()).load() }.getOrNull()
        return session?.maskedIdentifier?.takeIf { it.isNotBlank() } ?: "家人"
    }

    private fun entitlementStore(): EntitlementStore = EntitlementStore(
        context(),
        EntitlementTokenCodec(ParasodiumEntitlementVerifier(ParasodiumAndroid())),
    )

    private fun paywallGate(): PaywallGate =
        PaywallGate(entitlementProvider = { entitlementStore().loadEntitlementOrNull() })

    /** 本机是否已付费解锁（面板锁标识与发起前门禁共用同一判定）。 */
    fun paidFeaturesUnlocked(): Boolean {
        if (appContext == null) return false
        val gate = paywallGate()
        return gate.check(ConsentScope.SCREEN_LIVE) is PaywallDecision.Allowed &&
            gate.check(ConsentScope.CAMERA_FRONT) is PaywallDecision.Allowed
    }

    // ---------------------------------------------------------------- 信令

    private suspend fun ensureSignaling(peerDeviceId: String): RelaySignalingClient {
        signalingByPeer[peerDeviceId]?.let { existing ->
            if (connectedPeers.contains(peerDeviceId)) return existing
        }
        val token = ensureToken()
        val client = signalingByPeer.getOrPut(peerDeviceId) {
            RelaySignalingClient(ServerConfig.webSocketBaseUrl())
        }
        client.setListener(RelaySignalingClientListener(peerDeviceId))
        val myId = identityStore.deviceId()
        client.connect(
            roomId = InteropSessionCrypto.roomId(myId, peerDeviceId),
            deviceId = myId,
            authToken = token,
        )
        return client
    }

    private class RelaySignalingClientListener(
        private val peerDeviceId: String,
    ) : app.paralino.android.interop.signaling.InteropSignalingClient.Listener {
        override fun onConnected() {
            connectedPeers.add(peerDeviceId)
        }

        override fun onDisconnected(reason: String?) {
            connectedPeers.remove(peerDeviceId)
        }

        override fun onMessage(envelope: SignalingEnvelope) {
            managerScope.launch { runCatching { handleSignaling(peerDeviceId, envelope) } }
        }

        override fun onError(error: Throwable) {
            // peer not in room 等：对方还没连信令，命令队列仍会送达请求；
            // 会话数据发送失败会在发送处如实报错，这里不弹扰民提示。
        }

        override fun onWakeCommand(commandId: String, typeHint: String?) {
            managerScope.launch { runCatching { pollOnce() } }
        }
    }

    private suspend fun sendSignaling(peerDeviceId: String, type: String, payload: String): Boolean {
        val client = ensureSignaling(peerDeviceId)
        // 给连接一点建立时间（OkHttp 发送队列通常会排队，但不赌）。
        var waited = 0
        while (!connectedPeers.contains(peerDeviceId) && waited < 3_000) {
            delay(100)
            waited += 100
        }
        return client.send(peerDeviceId, type, payload)
    }

    private suspend fun handleSignaling(peerDeviceId: String, envelope: SignalingEnvelope) {
        when (envelope.type) {
            InteropMessageType.SESSION_GRANT -> handleGrant(peerDeviceId, envelope.payloadJson)
            InteropMessageType.SESSION_STOP -> handleRemoteStop(peerDeviceId, envelope.payloadJson)
            InteropMessageType.SESSION_DATA -> handleSessionData(peerDeviceId, envelope.payloadJson)
        }
    }

    // ---------------------------------------------------------------- 发起方

    /**
     * 发起互通请求。付费项先过本机付费门禁（没买不打扰对方）；
     * 请求经命令队列送达，对方同意后才有会话。
     */
    fun sendRequest(
        peerDeviceId: String,
        peerName: String,
        scope: ConsentScope,
        reason: String,
        saveRequested: Boolean,
    ) {
        managerScope.launch {
            try {
                sendRequestInternal(peerDeviceId, peerName, scope, reason, saveRequested)
            } catch (error: Throwable) {
                val key = sessionKey(peerDeviceId, scope)
                updateOutgoing(key) {
                    it.copy(
                        phase = OutgoingPhase.FAILED,
                        detail = error.message ?: "请求发送失败，请检查网络后重试",
                    )
                }
                audit(peerDeviceId, scope, AuditAction.REJECTED, "请求发送失败：${error.message}")
            }
        }
    }

    private suspend fun sendRequestInternal(
        peerDeviceId: String,
        peerName: String,
        scope: ConsentScope,
        reason: String,
        saveRequested: Boolean,
    ) {
        check(ServerConfig.isConfigured) { "服务器地址还没配置好，暂时不能发起互通" }
        val gate = paywallGate()
        when (val decision = gate.check(scope)) {
            is PaywallDecision.Allowed -> Unit
            is PaywallDecision.NeedsPayment ->
                throw IllegalStateException("「${scopeTitle(scope)}」是付费功能，¥50 解锁后才能发起")
            is PaywallDecision.Expired ->
                throw IllegalStateException("付费权益已过期，续费后才能发起")
            is PaywallDecision.Revoked ->
                throw IllegalStateException("付费权益已被撤销，不能发起")
        }
        val myId = identityStore.deviceId()
        require(peerDeviceId != myId) { "不能向自己发起互通" }
        val (_, peerPublicKey) = peerIdentity(peerDeviceId)
        val now = System.currentTimeMillis()
        val request = ConsentRequest(
            id = UUID.randomUUID().toString(),
            fromDeviceId = myId,
            toDeviceId = peerDeviceId,
            scope = scope,
            reason = reason.ifBlank { "想查看你的${scopeTitle(scope)}" },
            requestedAt = now,
            expiresAt = now + REQUEST_TTL_MS,
            saveRequested = saveRequested,
        )
        val ephemeral = InteropSessionCrypto.generateEphemeralKeyPair()
        val unsigned = RequestPayload(
            request = request,
            requesterName = myDisplayName(),
            ephemeralPublicKey = InteropSessionCrypto.encodePublicKey(ephemeral.public),
        )
        val payload = unsigned.copy(
            signatureBase64 = identityStore.signBase64(unsigned.canonicalBytes()),
        )
        val commandId = "cmd-" + UUID.randomUUID().toString().replace("-", "")
        val key = sessionKey(peerDeviceId, scope)
        val session = Session(
            key = key,
            peerDeviceId = peerDeviceId,
            peerName = peerName,
            peerPublicKey = peerPublicKey,
            scope = scope,
            commandId = commandId,
            outgoing = true,
            ephemeral = ephemeral,
            requestExpiresAtMs = request.expiresAt,
            saveRequested = saveRequested,
            reason = request.reason,
        )
        sessions[key] = session
        _state.update { state ->
            state.copy(
                outgoing = state.outgoing + (key to OutgoingSessionUi(
                    peerDeviceId = peerDeviceId,
                    peerName = peerName,
                    scope = scope,
                    phase = OutgoingPhase.WAITING,
                    detail = "请求已发送，等待对方在手机上点「同意」",
                    expiresAtMs = request.expiresAt,
                )),
            )
        }
        // 先连信令房间，对方同意后 grant 能直达；命令队列负责把请求送到对方。
        ensureSignaling(peerDeviceId)
        relayPost(
            "/command",
            buildJsonObject {
                put("commandId", commandId)
                put("type", scope.wireName)
                put("fromDeviceId", myId)
                put("toDeviceId", peerDeviceId)
                put(
                    "encryptedPayload",
                    Base64.encodeToString(
                        json.encodeToString(payload).toByteArray(Charsets.UTF_8),
                        Base64.NO_WRAP,
                    ),
                )
                put("issuedAt", now)
                put("expiresAt", request.expiresAt)
                put("nonce", UUID.randomUUID().toString())
            },
        )
        audit(peerDeviceId, scope, AuditAction.REQUESTED, "发起${scopeTitle(scope)}请求")
    }

    private suspend fun handleGrant(peerDeviceId: String, payloadJson: String) {
        val grant = runCatching { json.decodeFromString<GrantPayload>(payloadJson) }
            .getOrNull() ?: return
        val ticket = grant.ticket
        val key = sessionKey(peerDeviceId, ticket.scope)
        val session = sessions[key]?.takeIf { it.outgoing } ?: return
        if (grant.commandId != session.commandId) return
        val peerPublicKey = session.peerPublicKey
            ?: peerIdentity(peerDeviceId).second
            ?: run {
                failOutgoing(session, "无法核实对方身份（群组里没有对方公钥），会话未开始")
                return
            }
        val verified = InteropSessionCrypto.verifyBase64(
            peerPublicKey,
            grant.copy(signatureBase64 = "").canonicalBytes(),
            grant.signatureBase64,
        )
        val myId = identityStore.deviceId()
        if (!verified || ticket.issuer != peerDeviceId || ticket.subject != myId ||
            !ticket.isValidAt(System.currentTimeMillis(), expectedScope = session.scope)
        ) {
            failOutgoing(session, "对方授权校验失败，会话未开始")
            audit(peerDeviceId, session.scope, AuditAction.REJECTED, "授权票据验签失败")
            return
        }
        session.ticket = ticket
        session.saveAllowed = ticket.saveAllowed
        session.expiresAtMs = ticket.expiresAt
        session.sessionKey = InteropSessionCrypto.deriveSessionKey(
            session.ephemeral,
            grant.ephemeralPublicKey,
            session.commandId,
        )
        audit(
            peerDeviceId, session.scope, AuditAction.GRANTED,
            "对方同意${scopeTitle(session.scope)}，保存${if (ticket.saveAllowed) "已获准" else "未获准（只看不存）"}",
        )
        updateOutgoing(key) {
            it.copy(
                phase = OutgoingPhase.ACTIVE,
                detail = "对方已同意，正在建立会话…",
                saveAllowed = ticket.saveAllowed,
                expiresAtMs = ticket.expiresAt,
                grantNonce = ticket.nonce,
                startedAtMs = System.currentTimeMillis(),
                albumLoading = session.scope == ConsentScope.ALBUM_READ,
            )
        }
        notice("${session.peerName}已同意${scopeTitle(session.scope)}")
        startOutgoingSession(session)
    }

    private suspend fun startOutgoingSession(session: Session) {
        when (session.scope) {
            ConsentScope.SCREEN_LIVE, ConsentScope.CAMERA_FRONT,
            ConsentScope.CAMERA_BACK, ConsentScope.MIC_LIVE,
            -> startWebRtcAsViewer(session)
            ConsentScope.ALBUM_READ, ConsentScope.APPS_USAGE,
            ConsentScope.LOCATION_SHARE, ConsentScope.SCREEN_CAPTURE,
            -> {
                // 数据由对方同意后主动回传；这里发一个 ready 让对方知道可发。
                sendSessionData(
                    session,
                    SessionDataMessage(kind = "ready", sessionKey = session.key),
                )
                updateOutgoing(session.key) {
                    it.copy(detail = "对方已同意，等待对方回传${scopeTitle(session.scope)}…")
                }
            }
            ConsentScope.VAULT_SAVE -> Unit
        }
    }

    // ---------------------------------------------------------------- 被请求方

    private suspend fun pollOnce() {
        if (!enabled || appContext == null || !ServerConfig.isConfigured) return
        fetchIncomingCommands()
        checkOutgoingTimeouts()
        checkSessionExpiry()
    }

    private suspend fun fetchIncomingCommands() {
        val myId = identityStore.deviceId()
        val response = relayGet("/command?device=${encode(myId)}")
        val commands = (response["commands"] as? JsonArray) ?: return
        for (element in commands) {
            val obj = element as? JsonObject ?: continue
            val commandId = obj.stringOrNull("commandId") ?: continue
            if (processedCommandIds.contains(commandId)) continue
            processedCommandIds.add(commandId)
            runCatching { handleIncomingCommand(obj) }
                .onFailure {
                    processedCommandIds.remove(commandId)
                }
        }
    }

    private suspend fun handleIncomingCommand(obj: JsonObject) {
        val commandId = obj.stringOrNull("commandId") ?: return
        val fromDeviceId = obj.stringOrNull("fromDeviceId") ?: return
        val type = obj.stringOrNull("type") ?: return
        val scope = ConsentScope.fromWireName(type) ?: return
        val payloadBase64 = obj.stringOrNull("encryptedPayload") ?: return
        val payloadJson = runCatching {
            String(Base64.decode(payloadBase64, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: run {
            reportReceipt(commandId, "FAILED", "payload decode failed")
            return
        }
        val payload = runCatching { json.decodeFromString<RequestPayload>(payloadJson) }
            .getOrNull() ?: run {
                reportReceipt(commandId, "FAILED", "payload parse failed")
                return
            }
        val request = payload.request
        val myId = identityStore.deviceId()
        val now = System.currentTimeMillis()
        if (request.fromDeviceId != fromDeviceId || request.toDeviceId != myId ||
            request.scope != scope
        ) {
            reportReceipt(commandId, "FAILED", "request mismatch")
            return
        }
        if (request.isExpiredAt(now)) {
            reportReceipt(commandId, "EXPIRED", "request expired")
            audit(fromDeviceId, scope, AuditAction.REJECTED, "收到已过期的${scopeTitle(scope)}请求")
            return
        }
        val (peerName, peerPublicKey) = peerIdentity(fromDeviceId)
        if (peerPublicKey.isNullOrBlank() ||
            !InteropSessionCrypto.verifyBase64(
                peerPublicKey,
                payload.copy(signatureBase64 = "").canonicalBytes(),
                payload.signatureBase64,
            )
        ) {
            // 验签不过绝不弹窗：冒充/篡改的请求直接失败回执。
            reportReceipt(commandId, "FAILED", "signature invalid")
            audit(fromDeviceId, scope, AuditAction.REJECTED, "请求验签失败，未弹窗")
            return
        }
        val key = sessionKey(fromDeviceId, scope)
        val session = Session(
            key = key,
            peerDeviceId = fromDeviceId,
            peerName = peerName,
            peerPublicKey = peerPublicKey,
            scope = scope,
            commandId = commandId,
            outgoing = false,
            ephemeral = InteropSessionCrypto.generateEphemeralKeyPair(),
            requestExpiresAtMs = request.expiresAt,
            saveRequested = request.saveRequested,
            reason = request.reason,
        )
        // 临时保存对方临时公钥到 ticket 占位字段外：用 reason 旁路不合适，
        // 单独存入 map（同意时派生会话密钥）。
        peerEphemeralKeys[key] = payload.ephemeralPublicKey
        sessions[key] = session
        audit(fromDeviceId, scope, AuditAction.REQUESTED, "收到${scopeTitle(scope)}请求")
        reportReceipt(commandId, "WOKEN", "")

        // 长期授权命中免弹（系统授权仍需）；未命中弹同意/拒绝。
        val standingDecision = runCatching {
            standingAuthorizer().evaluate(request, now)
        }.getOrNull()
        if (standingDecision is StandingAuthorizer.Decision.AutoExecute) {
            val ticket = standingDecision.ticket
            approveIncoming(
                session = session,
                durationMs = (ticket.expiresAt - now).coerceAtLeast(60_000),
                saveAllowed = ticket.saveAllowed,
                standingTicket = ticket,
            )
            notice("已按长期授权自动同意${peerName}的${scopeTitle(scope)}请求（系统授权仍需确认）")
            return
        }
        val incomingUi = IncomingRequestUi(
            commandId = commandId,
            peerDeviceId = fromDeviceId,
            peerName = peerName,
            scope = scope,
            reason = request.reason,
            saveRequested = request.saveRequested,
            expiresAtMs = request.expiresAt,
        )
        // 多个请求排队逐个弹，不互相覆盖；过期的在轮询里清掉。
        synchronized(incomingQueue) {
            if (_state.value.incoming == null) {
                _state.update { it.copy(incoming = incomingUi) }
            } else {
                incomingQueue.add(incomingUi)
            }
        }
    }

    private val peerEphemeralKeys = ConcurrentHashMap<String, String>()
    private val incomingQueue = mutableListOf<IncomingRequestUi>()

    /** 当前弹窗处理完后，弹出排队中的下一个未过期请求。 */
    private fun promoteNextIncoming() {
        val now = System.currentTimeMillis()
        synchronized(incomingQueue) {
            incomingQueue.removeAll { it.expiresAtMs <= now }
            val next = incomingQueue.firstOrNull()
            if (next != null) incomingQueue.remove(next)
            _state.update { it.copy(incoming = next) }
        }
    }

    private fun standingAuthorizer(): StandingAuthorizer {
        val myId = identityStore.deviceId()
        return StandingAuthorizer(
            store = FileStandingGrantStore(
                myId,
                File(context().filesDir, "interop-standing-grants.json"),
            ),
            localDeviceId = myId,
            ticketSigner = { ticket ->
                identityStore.signBase64(StandingCanonical.consentTicketBytes(ticket))
            },
            grantVerifier = { grant ->
                // 本机权威存储 + EC 验签防文件篡改；旧 Ed25519 签名验不过
                // 按未命中处理，回到弹窗（fail-closed）。
                val ownPublicKey = runCatching { identityStore.publicKeyBase64() }
                    .getOrNull()
                ownPublicKey != null && InteropSessionCrypto.verifyBase64(
                    ownPublicKey,
                    StandingCanonical.standingGrantBytes(grant),
                    grant.signatureBase64,
                )
            },
            auditLog = auditLog,
        )
    }

    /** 对方弹窗点「同意查看」（保存开关单独决定）。 */
    fun approveIncoming(durationMs: Long, saveAllowed: Boolean) {
        val incoming = _state.value.incoming ?: return
        val key = sessionKey(incoming.peerDeviceId, incoming.scope)
        val session = sessions[key] ?: return
        promoteNextIncoming()
        managerScope.launch {
            runCatching {
                approveIncoming(session, durationMs, saveAllowed, standingTicket = null)
            }.onFailure { error ->
                notice("同意失败：${error.message ?: "请重试"}")
                reportReceipt(session.commandId, "FAILED", "approve failed")
            }
        }
    }

    private suspend fun approveIncoming(
        session: Session,
        durationMs: Long,
        saveAllowed: Boolean,
        standingTicket: ConsentGrant?,
    ) {
        val now = System.currentTimeMillis()
        if (now >= session.requestExpiresAtMs) {
            reportReceipt(session.commandId, "TIMED_OUT", "request expired before approve")
            audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, "请求已过期，未同意")
            sessions.remove(session.key)
            return
        }
        // 付费功能：被查看方也核对请求方权益（防改客户端绕过付费）。
        if (session.scope in setOf(
                ConsentScope.SCREEN_LIVE, ConsentScope.CAMERA_FRONT,
                ConsentScope.CAMERA_BACK,
            ) && !verifyPeerEntitlement(session.peerDeviceId, session.scope)
        ) {
            reportReceipt(session.commandId, "FAILED", "peer entitlement invalid")
            audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, "请求方付费权益校验失败")
            notice("${session.peerName}尚未付费解锁${scopeTitle(session.scope)}，已拒绝本次请求")
            sessions.remove(session.key)
            return
        }
        val effectiveSaveAllowed = saveAllowed && session.saveRequested
        val ticket = standingTicket ?: run {
            val unsigned = ConsentGrant(
                issuer = identityStore.deviceId(),
                subject = session.peerDeviceId,
                scope = session.scope,
                notBefore = now,
                expiresAt = now + durationMs,
                nonce = UUID.randomUUID().toString(),
                signatureBase64 = "",
                saveAllowed = effectiveSaveAllowed,
            )
            unsigned.copy(
                signatureBase64 = identityStore.signBase64(
                    StandingCanonical.consentTicketBytes(unsigned),
                ),
            )
        }
        session.ticket = ticket
        session.saveAllowed = ticket.saveAllowed
        session.expiresAtMs = ticket.expiresAt
        val peerEphemeral = peerEphemeralKeys[session.key]
            ?: throw IllegalStateException("请求缺少会话密钥材料")
        session.sessionKey = InteropSessionCrypto.deriveSessionKey(
            session.ephemeral,
            peerEphemeral,
            session.commandId,
        )
        reportReceipt(session.commandId, "CONSENTED", "")
        audit(
            session.peerDeviceId, session.scope, AuditAction.GRANTED,
            "同意${scopeTitle(session.scope)}，保存${if (ticket.saveAllowed) "已获准" else "未获准（只看不存）"}",
        )
        _state.update { state ->
            state.copy(
                sharing = state.sharing.filterNot {
                    it.peerDeviceId == session.peerDeviceId && it.scope == session.scope
                } + SharingUi(
                    peerDeviceId = session.peerDeviceId,
                    peerName = session.peerName,
                    scope = session.scope,
                    expiresAtMs = ticket.expiresAt,
                    saveAllowed = ticket.saveAllowed,
                ),
            )
        }
        val unsignedGrant = GrantPayload(
            commandId = session.commandId,
            ticket = ticket,
            ephemeralPublicKey = InteropSessionCrypto.encodePublicKey(session.ephemeral.public),
        )
        val grant = unsignedGrant.copy(
            signatureBase64 = identityStore.signBase64(unsignedGrant.canonicalBytes()),
        )
        val sent = sendSignaling(
            session.peerDeviceId,
            InteropMessageType.SESSION_GRANT,
            json.encodeToString(grant),
        )
        if (!sent) {
            notice("已同意，但会话信令没发出去，请检查网络后让对方重新请求")
        }
        startSharingSession(session)
    }

    /** 对方弹窗点「拒绝」/关弹窗。 */
    fun rejectIncoming() {
        val incoming = _state.value.incoming ?: return
        val key = sessionKey(incoming.peerDeviceId, incoming.scope)
        val session = sessions.remove(key)
        peerEphemeralKeys.remove(key)
        promoteNextIncoming()
        managerScope.launch {
            reportReceipt(incoming.commandId, "REJECTED", "user rejected")
            audit(incoming.peerDeviceId, incoming.scope, AuditAction.REJECTED, "拒绝了${scopeTitle(incoming.scope)}请求")
            if (session != null) {
                sendStop(session, "对方已拒绝")
            }
        }
    }

    private suspend fun reportReceipt(commandId: String, status: String, detail: String) {
        runCatching {
            relayPost(
                "/command/${encode(commandId)}/receipt",
                buildJsonObject {
                    put("status", status)
                    put("deviceId", identityStore.deviceId())
                    put("detail", detail)
                },
            )
        }
    }

    /** 核对请求方付费权益：查 relay 状态 + 验令牌签名与设备绑定。 */
    private suspend fun verifyPeerEntitlement(peerDeviceId: String, scope: ConsentScope): Boolean {
        return runCatching {
            val orderClient = ServerConfig.orderClient()
            val status = orderClient.fetchEntitlementStatus(peerDeviceId)
            val token = status.entitlementToken ?: return false
            if (status.kind.name != "ACTIVE") return false
            val store = entitlementStore()
            val publicKey = store.resolvePublicKey(orderClient.fetchPublicKeyEncoded())
                ?: return false
            val codec = EntitlementTokenCodec(
                ParasodiumEntitlementVerifier(ParasodiumAndroid()),
            )
            val result = codec.parseAndVerify(
                token = token,
                publicKeyRaw = publicKey,
                expectedAccountId = null,
                expectedDeviceId = peerDeviceId,
            )
            val entitlement = (result as? app.paralino.android.interop.billing.EntitlementTokenResult.Valid)
                ?.entitlement ?: return false
            !entitlement.isExpiredAt(System.currentTimeMillis()) &&
                entitlement.covers(scope)
        }.getOrDefault(false)
    }

    /** 截屏完整度：请求方付费且令牌含 screen.capture 才完整，否则免费半屏。 */
    private suspend fun captureQualityFor(peerDeviceId: String): CaptureQuality =
        if (verifyPeerEntitlement(peerDeviceId, ConsentScope.SCREEN_CAPTURE)) {
            CaptureQuality.FULL_PAID
        } else {
            CaptureQuality.HALF_FREE
        }

    // ---------------------------------------------------------------- 共享方会话

    private suspend fun startSharingSession(session: Session) {
        when (session.scope) {
            ConsentScope.SCREEN_CAPTURE -> {
                _pendingSystemAction.value =
                    PendingSystemAction(SystemAction.PROJECTION_CAPTURE, session.key)
                notice("已同意截屏，请在系统弹窗中点「立即开始」")
            }
            ConsentScope.SCREEN_LIVE -> {
                _pendingSystemAction.value =
                    PendingSystemAction(SystemAction.PROJECTION_LIVE, session.key)
                notice("已同意屏幕共享，请在系统弹窗中点「立即开始」")
            }
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK -> {
                if (hasPermission(Manifest.permission.CAMERA)) {
                    startCameraSharing(session)
                } else {
                    _pendingSystemAction.value =
                        PendingSystemAction(SystemAction.CAMERA_PERMISSION, session.key)
                }
            }
            ConsentScope.MIC_LIVE -> {
                if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    startMicSharing(session)
                } else {
                    _pendingSystemAction.value =
                        PendingSystemAction(SystemAction.MIC_PERMISSION, session.key)
                }
            }
            ConsentScope.ALBUM_READ -> {
                val manager = AlbumAccessManager(context())
                if (manager.permissionState() == AlbumPermissionState.NONE) {
                    _pendingSystemAction.value =
                        PendingSystemAction(SystemAction.ALBUM_PERMISSION, session.key)
                    notice("已同意相册，请允许读取照片后自动回传")
                } else {
                    sendAlbumIndex(session)
                }
            }
            ConsentScope.APPS_USAGE -> sendAppsSnapshot(session)
            ConsentScope.LOCATION_SHARE -> {
                if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                ) {
                    startLocationSharing(session)
                } else {
                    _pendingSystemAction.value =
                        PendingSystemAction(SystemAction.LOCATION_PERMISSION, session.key)
                }
            }
            ConsentScope.VAULT_SAVE -> Unit
        }
    }

    /** 宿主系统弹窗结果回调（MediaProjection）。 */
    fun onProjectionResult(sessionKey: String, resultCode: Int, data: Intent?) {
        val session = sessions[sessionKey] ?: return
        _pendingSystemAction.value = null
        if (data == null) {
            managerScope.launch {
                audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, "未同意系统屏幕捕获授权")
                sendSessionError(session, "对方未同意系统屏幕捕获授权")
                stopSharing(session, "未同意系统授权")
            }
            return
        }
        managerScope.launch {
            runCatching {
                prepareScreenRuntime(session)
                if (session.scope == ConsentScope.SCREEN_CAPTURE) {
                    ScreenShareRuntime.singleShotCallback = { result ->
                        managerScope.launch {
                            result.fold(
                                onSuccess = { capture ->
                                    audit(
                                        session.peerDeviceId, session.scope,
                                        AuditAction.CAPTURED,
                                        "截屏已回传（${capture.quality.label}，敏感内容已打码）",
                                    )
                                    sendBinary(
                                        session,
                                        kind = "screenshot",
                                        bytes = capture.previewJpeg,
                                        meta = capture.quality.name,
                                    )
                                    // 免费半屏 + 同意保存：完整图密文一并回传，
                                    // 密钥已托管服务器，观看方保存后付费解锁。
                                    if (capture.hasEscrowedFullImage) {
                                        sendBinary(
                                            session,
                                            kind = "screenshot.fullcipher",
                                            bytes = capture.fullImageCiphertext!!,
                                            meta = capture.screenshotId!!,
                                        )
                                    }
                                    stopSharing(session, "截屏完成")
                                },
                                onFailure = { error ->
                                    sendSessionError(
                                        session,
                                        "截屏失败：${error.message ?: "未知错误"}（未发送任何画面）",
                                    )
                                    stopSharing(session, "截屏失败")
                                },
                            )
                        }
                    }
                    ScreenShareService.captureOnce(
                        context(), resultCode, data, session.peerDeviceId,
                    )
                } else {
                    val peer = ensureWebRtcPeer(session)
                    peer.addScreenVideoTrack(720, 1280, 15)
                    ScreenShareRuntime.frameSink = peer
                    ScreenShareRuntime.onSharingStateChanged = { sharing, _, reason ->
                        if (!sharing) {
                            managerScope.launch { stopSharing(session, reason ?: "屏幕共享已停止") }
                        }
                    }
                    ScreenShareService.start(
                        context(), resultCode, data, session.peerDeviceId,
                    )
                    session.started = true
                    audit(session.peerDeviceId, session.scope, AuditAction.STARTED, "开始屏幕共享")
                }
            }.onFailure { error ->
                sendSessionError(session, "屏幕共享启动失败：${error.message}")
                stopSharing(session, "启动失败")
            }
        }
    }

    private suspend fun prepareScreenRuntime(session: Session) {
        val settingsStore = SharedPreferencesMaskingSettingsStore(context())
        ScreenShareRuntime.maskingGate = DefaultMaskingGate(
            settingsStore = settingsStore,
            ocrEngine = MlKitOcrEngine(),
            ownPackageName = context().packageName,
        )
        ScreenShareRuntime.maskingSettingsProvider = { settingsStore.load() }
        val quality = captureQualityFor(session.peerDeviceId)
        ScreenShareRuntime.captureQualityProvider = { quality }
        ScreenShareRuntime.screenshotSaveAllowedProvider = { session.saveAllowed }
        ScreenShareRuntime.screenshotKeyEscrower =
            app.paralino.android.interop.screen.ScreenshotKeyEscrower { screenshotId, requesterDeviceId, key ->
                val token = ensureToken()
                val client = ScreenshotKeyClient(
                    ServerConfig.serverConfig(),
                    deviceTokenProvider = { token },
                )
                client.escrowKey(screenshotId, requesterDeviceId, key)
            }
    }

    /** 宿主运行时权限结果回调。 */
    fun onPermissionResult(sessionKey: String, granted: Boolean) {
        val session = sessions[sessionKey] ?: return
        val action = _pendingSystemAction.value?.action
        _pendingSystemAction.value = null
        managerScope.launch {
            if (!granted) {
                audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, "未授予系统权限")
                sendSessionError(session, "对方未授予${scopeTitle(session.scope)}所需的系统权限")
                stopSharing(session, "未授予系统权限")
                return@launch
            }
            when (action) {
                SystemAction.CAMERA_PERMISSION -> startCameraSharing(session)
                SystemAction.MIC_PERMISSION -> startMicSharing(session)
                SystemAction.ALBUM_PERMISSION -> sendAlbumIndex(session)
                SystemAction.LOCATION_PERMISSION -> startLocationSharing(session)
                else -> Unit
            }
        }
    }

    private suspend fun startCameraSharing(session: Session) {
        val facing = if (session.scope == ConsentScope.CAMERA_FRONT) {
            CameraFacing.FRONT
        } else {
            CameraFacing.BACK
        }
        val controller = CameraShareController(context(), auditLog)
        val ticket = session.ticket ?: return
        val result = controller.start(session.peerDeviceId, facing, ticket)
        if (result.isFailure) {
            sendSessionError(session, result.exceptionOrNull()?.message ?: "摄像头启动失败")
            stopSharing(session, "摄像头启动失败")
            return
        }
        cameraControllers[session.key] = controller
        runCatching {
            val peer = ensureWebRtcPeer(session)
            peer.addCameraVideoTrack(facing, 720, 1280, 24)
            session.started = true
        }.onFailure { error ->
            sendSessionError(session, "摄像头画面启动失败：${error.message}")
            stopSharing(session, "摄像头启动失败")
        }
    }

    private suspend fun startMicSharing(session: Session) {
        val controller = MicShareController(context(), auditLog)
        val ticket = session.ticket ?: return
        val result = controller.start(session.peerDeviceId, ticket)
        if (result.isFailure) {
            sendSessionError(session, result.exceptionOrNull()?.message ?: "麦克风启动失败")
            stopSharing(session, "麦克风启动失败")
            return
        }
        micControllers[session.key] = controller
        runCatching {
            val peer = ensureWebRtcPeer(session)
            peer.addMicrophoneTrack()
            session.started = true
        }.onFailure { error ->
            sendSessionError(session, "麦克风音频启动失败：${error.message}")
            stopSharing(session, "麦克风启动失败")
        }
    }

    private val cameraControllers = ConcurrentHashMap<String, CameraShareController>()
    private val micControllers = ConcurrentHashMap<String, MicShareController>()

    private suspend fun sendAlbumIndex(session: Session) {
        val manager = AlbumAccessManager(context())
        if (manager.permissionState() == AlbumPermissionState.NONE) {
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "album.error",
                    sessionKey = session.key,
                    text = "对方未允许读取相册",
                ),
            )
            return
        }
        val entries = withContext(Dispatchers.IO) { manager.queryIndex(MAX_ALBUM_PHOTOS) }
        // 不发本机 Uri；对方只能凭 id 请求缩略图/原图。
        val indexJson = json.encodeToString(
            entries.map { it.copy(thumbnailRef = "") },
        )
        sendSessionData(
            session,
            SessionDataMessage(kind = "album.index", sessionKey = session.key, text = indexJson),
        )
        audit(session.peerDeviceId, session.scope, AuditAction.VIEWED, "回传相册索引 ${entries.size} 项")
        // 自动回传前若干张缩略图，其余点开时再请求。
        for (entry in entries.take(MAX_ALBUM_THUMBS)) {
            val thumb = withContext(Dispatchers.IO) {
                manager.loadThumbnail(Uri.parse(entry.thumbnailRef), 256, 256)
                    ?.let { bitmapToJpeg(it, 70) }
            } ?: continue
            sendBinary(session, kind = "album.thumb", bytes = thumb, meta = entry.id)
        }
    }

    private suspend fun sendAlbumPhoto(session: Session, photoId: String) {
        val manager = AlbumAccessManager(context())
        val entry = withContext(Dispatchers.IO) {
            manager.queryIndex(MAX_ALBUM_PHOTOS).firstOrNull { it.id == photoId }
        } ?: run {
            sendSessionError(session, "这张照片不在授权范围内")
            return
        }
        val bytes = withContext(Dispatchers.IO) {
            val uri = Uri.parse(entry.thumbnailRef)
            val bitmap = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    android.graphics.ImageDecoder.decodeBitmap(
                        android.graphics.ImageDecoder.createSource(
                            context().contentResolver, uri,
                        ),
                    ) { decoder, info, _ ->
                        val maxSide = 1600
                        val scale = maxOf(info.size.width, info.size.height)
                            .toFloat() / maxSide
                        if (scale > 1f) {
                            decoder.setTargetSize(
                                (info.size.width / scale).toInt(),
                                (info.size.height / scale).toInt(),
                            )
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(context().contentResolver, uri)
                }
            }.getOrNull()
            bitmap?.let { bitmapToJpeg(it, 82) }
        } ?: run {
            sendSessionError(session, "照片读取失败")
            return
        }
        audit(session.peerDeviceId, session.scope, AuditAction.VIEWED, "回传相册照片一张")
        sendBinary(session, kind = "album.photo", bytes = bytes, meta = photoId)
    }

    private suspend fun sendAppsSnapshot(session: Session) {
        val provider = UsageStatsAppUsageProvider(context(), auditLog)
        val ticket = session.ticket ?: return
        if (!provider.hasUsageAccessPermission()) {
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "apps.error",
                    sessionKey = session.key,
                    text = "对方手机还没开启系统「使用情况访问」，请对方在系统设置里开启后重新请求",
                ),
            )
            return
        }
        val begin = provider.beginSession(session.peerDeviceId, ticket)
        if (begin.isFailure) {
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "apps.error",
                    sessionKey = session.key,
                    text = begin.exceptionOrNull()?.message ?: "应用情况会话启动失败",
                ),
            )
            return
        }
        val now = System.currentTimeMillis()
        val snapshot = provider.snapshot(now - 24 * 3600 * 1000L, now, 50)
        provider.endSession("快照已回传")
        snapshot.fold(
            onSuccess = { data ->
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "apps.snapshot",
                        sessionKey = session.key,
                        text = json.encodeToString(data),
                    ),
                )
            },
            onFailure = { error ->
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "apps.error",
                        sessionKey = session.key,
                        text = error.message ?: "应用情况读取失败",
                    ),
                )
            },
        )
    }

    private fun startLocationSharing(session: Session) {
        session.locationJob?.cancel()
        session.locationJob = managerScope.launch {
            while (sessions.containsKey(session.key) &&
                System.currentTimeMillis() < session.expiresAtMs
            ) {
                val text = runCatching { lastKnownLocationText() }.getOrNull()
                    ?: "对方手机暂时没有可用位置（请确认定位已开启）"
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "location",
                        sessionKey = session.key,
                        text = text,
                    ),
                )
                delay(10_000)
            }
        }
        audit(session.peerDeviceId, session.scope, AuditAction.STARTED, "开始位置共享")
    }

    private fun lastKnownLocationText(): String? {
        val manager = context().getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        var best: android.location.Location? = null
        for (provider in providers) {
            val location = runCatching {
                @Suppress("MissingPermission")
                manager.getLastKnownLocation(provider)
            }.getOrNull() ?: continue
            if (best == null || location.time > best.time) best = location
        }
        val location = best ?: return null
        val ageSeconds = (System.currentTimeMillis() - location.time) / 1000
        return "纬度 %.6f，经度 %.6f（%d 秒前，精度约 %.0f 米）".format(
            location.latitude, location.longitude, ageSeconds, location.accuracy,
        )
    }

    // ---------------------------------------------------------------- WebRTC

    private suspend fun ensureWebRtcPeer(session: Session): WebRtcScreenPeer {
        session.webRtcPeer?.let { return it }
        val factory = webRtcFactory ?: WebRtcPeerConnectionFactory(context())
            .also { webRtcFactory = it }
        val iceServers = runCatching {
            TurnConfigClient.fetch(
                ServerConfig.requireBaseUrl(),
                identityStore.deviceId(),
                ensureToken(),
            ).iceServers
        }.getOrDefault(emptyList())
        val peer = factory.createPeer(
            iceServers = iceServers,
            listener = object : app.paralino.android.interop.webrtc.ScreenPeer.Listener {
                override fun onLocalDescription(description: SdpDescription) {
                    managerScope.launch {
                        sendSessionData(
                            session,
                            SessionDataMessage(
                                kind = if (description.type == "offer") {
                                    "webrtc.offer"
                                } else {
                                    "webrtc.answer"
                                },
                                sessionKey = session.key,
                                text = json.encodeToString(
                                    mapOf("type" to description.type, "sdp" to description.sdp),
                                ),
                            ),
                        )
                    }
                }

                override fun onIceCandidate(candidate: IceCandidateData) {
                    managerScope.launch {
                        sendSessionData(
                            session,
                            SessionDataMessage(
                                kind = "webrtc.ice",
                                sessionKey = session.key,
                                text = json.encodeToString(
                                    mapOf(
                                        "sdpMid" to (candidate.sdpMid ?: ""),
                                        "sdpMLineIndex" to candidate.sdpMLineIndex.toString(),
                                        "candidate" to candidate.candidate,
                                    ),
                                ),
                            ),
                        )
                    }
                }

                override fun onConnectionStateChanged(state: String) {
                    if (session.outgoing) {
                        updateOutgoing(session.key) {
                            it.copy(
                                viewerState = state,
                                detail = when (state) {
                                    "connected" -> "正在观看（对方同步可见，可随时停止）"
                                    "failed", "disconnected", "closed" ->
                                        "连接已断开（$state），可停止后重新请求"
                                    else -> "正在建立连接（$state）…"
                                },
                            )
                        }
                    }
                }

                override fun onDataChannelMessage(data: ByteArray) = Unit

                override fun onError(error: Throwable) {
                    if (session.outgoing) {
                        updateOutgoing(session.key) {
                            it.copy(viewerState = "failed", detail = "连接出错：${error.message}")
                        }
                    } else {
                        notice("${scopeTitle(session.scope)}共享出错：${error.message}")
                    }
                }
            },
            maskingHook = if (session.scope == ConsentScope.SCREEN_LIVE) {
                WebRtcPeerConnectionFactory.runtimeMaskingHook()
            } else {
                null
            },
        )
        session.webRtcPeer = peer
        return peer
    }

    private suspend fun startWebRtcAsViewer(session: Session) {
        runCatching {
            val peer = ensureWebRtcPeer(session)
            // 观看端不加本地轨，只收对方轨；offer 由观看端发起，
            // 对方同意并完成系统授权后 addTrack 再 answer。
            peer.createOffer()
            updateOutgoing(session.key) {
                it.copy(detail = "对方已同意，正在建立连接（等待对方系统授权）…")
            }
        }.onFailure { error ->
            failOutgoing(session, "连接建立失败：${error.message}")
        }
    }

    /** 观看端渲染注入：面板把 SurfaceViewRenderer 的 sink 交进来。 */
    fun attachRemoteVideoSink(
        peerDeviceId: String,
        scope: ConsentScope,
        sink: org.webrtc.VideoSink?,
    ) {
        val session = sessions[sessionKey(peerDeviceId, scope)] ?: return
        session.webRtcPeer?.remoteVideoSink = sink
    }

    // ---------------------------------------------------------------- 会话数据

    private suspend fun sendSessionData(session: Session, message: SessionDataMessage) {
        val key = session.sessionKey ?: return
        val cipher = InteropSessionCrypto.encryptToBase64(
            key,
            json.encodeToString(message).toByteArray(Charsets.UTF_8),
        )
        sendSignaling(session.peerDeviceId, InteropMessageType.SESSION_DATA, cipher)
    }

    private suspend fun sendBinary(
        session: Session,
        kind: String,
        bytes: ByteArray,
        meta: String,
    ) {
        val transferId = UUID.randomUUID().toString()
        val total = (bytes.size + CHUNK_BYTES - 1) / CHUNK_BYTES
        for (index in 0 until total) {
            val chunk = bytes.copyOfRange(
                index * CHUNK_BYTES,
                minOf(bytes.size, (index + 1) * CHUNK_BYTES),
            )
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = kind,
                    sessionKey = session.key,
                    text = meta,
                    transferId = transferId,
                    chunkIndex = index,
                    chunkTotal = total,
                    chunkBase64 = Base64.encodeToString(chunk, Base64.NO_WRAP),
                ),
            )
        }
    }

    private suspend fun sendSessionError(session: Session, text: String) {
        sendSessionData(
            session,
            SessionDataMessage(kind = "error", sessionKey = session.key, text = text),
        )
    }

    private suspend fun handleSessionData(peerDeviceId: String, cipherBase64: String) {
        // 找到与该对方的会话（可能多个 scope，逐个试解密，GCM 认证决定归属）。
        val candidates = sessions.values.filter {
            it.peerDeviceId == peerDeviceId && it.sessionKey != null
        }
        for (session in candidates) {
            val plain = runCatching {
                InteropSessionCrypto.decryptFromBase64(session.sessionKey!!, cipherBase64)
            }.getOrNull() ?: continue
            val message = runCatching {
                json.decodeFromString<SessionDataMessage>(String(plain, Charsets.UTF_8))
            }.getOrNull() ?: return
            if (message.sessionKey != session.key) return
            handleSessionMessage(session, message)
            return
        }
    }

    private suspend fun handleSessionMessage(session: Session, message: SessionDataMessage) {
        when (message.kind) {
            "ready" -> {
                // 发起方已就绪：数据类会话在同意时已回传，这里无需动作；
                // 若同意时回传失败，对方重新请求即可。
                Unit
            }
            "error" -> {
                if (session.outgoing) {
                    failOutgoing(session, message.text)
                } else {
                    notice(message.text)
                }
            }
            "album.index" -> {
                val entries = runCatching {
                    json.decodeFromString<List<app.paralino.android.interop.album.AlbumIndexEntry>>(
                        message.text,
                    )
                }.getOrDefault(emptyList())
                updateOutgoing(session.key) {
                    it.copy(
                        albumLoading = false,
                        detail = "对方授权了 ${entries.size} 张照片（仅授权范围内）",
                        albumPhotos = entries.map { entry ->
                            AlbumPhotoData(
                                id = entry.id,
                                label = entry.name.ifBlank { "照片" },
                                takenAtText = entry.takenAt.takeIf { t -> t > 0 }?.let { t ->
                                    java.text.SimpleDateFormat(
                                        "yyyy-MM-dd HH:mm",
                                        java.util.Locale.CHINA,
                                    ).format(java.util.Date(t))
                                },
                            )
                        },
                    )
                }
                audit(session.peerDeviceId, session.scope, AuditAction.VIEWED, "收到相册索引 ${entries.size} 项")
            }
            "album.error" -> updateOutgoing(session.key) {
                it.copy(albumLoading = false, detail = message.text)
            }
            "album.thumb", "album.photo", "screenshot", "screenshot.fullcipher" -> {
                val assembled = assembleChunk(message) ?: return
                when (message.kind) {
                    "screenshot" -> {
                        updateOutgoing(session.key) {
                            it.copy(
                                phase = OutgoingPhase.ACTIVE,
                                detail = if (message.text == CaptureQuality.FULL_PAID.name) {
                                    "完整截屏（敏感内容已打码）"
                                } else {
                                    "免费半屏截屏（左半马赛克，付费后完整；敏感内容已打码）"
                                },
                                screenshotJpeg = assembled,
                                screenshotFullPaid =
                                    message.text == CaptureQuality.FULL_PAID.name,
                            )
                        }
                        audit(session.peerDeviceId, session.scope, AuditAction.CAPTURED, "收到截屏")
                    }
                    "screenshot.fullcipher" -> updateOutgoing(session.key) {
                        it.copy(
                            screenshotFullCipher = assembled,
                            screenshotId = message.text,
                        )
                    }
                    "album.thumb" -> updateOutgoing(session.key) { ui ->
                        ui.copy(
                            albumPhotos = ui.albumPhotos.map { photo ->
                                if (photo.id == message.text) {
                                    photo.copy(thumbJpeg = assembled)
                                } else {
                                    photo
                                }
                            },
                        )
                    }
                    "album.photo" -> updateOutgoing(session.key) { ui ->
                        ui.copy(
                            albumPhotos = ui.albumPhotos.map { photo ->
                                if (photo.id == message.text) {
                                    photo.copy(fullJpeg = assembled)
                                } else {
                                    photo
                                }
                            },
                        )
                    }
                }
            }
            "album.request-photo" -> {
                if (!session.outgoing) sendAlbumPhoto(session, message.text)
            }
            "apps.snapshot" -> {
                val snapshot = runCatching {
                    json.decodeFromString<AppUsageSnapshot>(message.text)
                }.getOrNull()
                updateOutgoing(session.key) {
                    it.copy(
                        appsSnapshot = snapshot,
                        appsPermissionGranted = true,
                        detail = "对方应用情况已回传",
                    )
                }
                audit(session.peerDeviceId, session.scope, AuditAction.VIEWED, "收到应用情况")
            }
            "apps.error" -> updateOutgoing(session.key) {
                it.copy(appsPermissionGranted = false, detail = message.text)
            }
            "location" -> updateOutgoing(session.key) {
                it.copy(locationText = message.text, detail = "对方位置已回传")
            }
            "webrtc.offer" -> {
                if (!session.outgoing) {
                    val peer = ensureWebRtcPeer(session)
                    val description = parseSdp(message.text)
                    if (description != null) peer.handleOffer(description)
                }
            }
            "webrtc.answer" -> {
                if (session.outgoing) {
                    val description = parseSdp(message.text)
                    if (description != null) session.webRtcPeer?.handleAnswer(description)
                }
            }
            "webrtc.ice" -> {
                val candidate = parseIce(message.text)
                if (candidate != null) {
                    // 对方轨还没建时先建 peer 存 ICE，避免丢候选。
                    val peer = session.webRtcPeer ?: ensureWebRtcPeer(session)
                    peer.addIceCandidate(candidate)
                }
            }
        }
    }

    private fun assembleChunk(message: SessionDataMessage): ByteArray? {
        if (message.chunkTotal <= 1) {
            return runCatching { Base64.decode(message.chunkBase64, Base64.DEFAULT) }
                .getOrNull()
        }
        val buffer = chunkBuffers.getOrPut(message.transferId) { mutableMapOf() }
        synchronized(buffer) {
            buffer[message.chunkIndex] =
                Base64.decode(message.chunkBase64, Base64.DEFAULT)
            if (buffer.size < message.chunkTotal) return null
            val out = ByteArrayOutputStream()
            for (index in 0 until message.chunkTotal) {
                out.write(buffer[index] ?: return null)
            }
            chunkBuffers.remove(message.transferId)
            chunkMeta.remove(message.transferId)
            return out.toByteArray()
        }
    }

    private fun parseSdp(text: String): SdpDescription? = runCatching {
        val obj = json.parseToJsonElement(text).jsonObject
        SdpDescription(
            type = obj.stringOrNull("type") ?: return null,
            sdp = obj.stringOrNull("sdp") ?: return null,
        )
    }.getOrNull()

    private fun parseIce(text: String): IceCandidateData? = runCatching {
        val obj = json.parseToJsonElement(text).jsonObject
        IceCandidateData(
            sdpMid = obj.stringOrNull("sdpMid")?.takeIf { it.isNotBlank() },
            sdpMLineIndex = obj.stringOrNull("sdpMLineIndex")?.toIntOrNull() ?: 0,
            candidate = obj.stringOrNull("candidate") ?: return null,
        )
    }.getOrNull()

    /** 发起方点开相册照片：向对方请求原图（授权范围内）。 */
    fun requestAlbumPhoto(peerDeviceId: String, photoId: String) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.ALBUM_READ)] ?: return
        managerScope.launch {
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "album.request-photo",
                    sessionKey = session.key,
                    text = photoId,
                ),
            )
        }
    }

    /**
     * 保存截屏到本机保险库。只有对方同意保存（saveAllowed）才可调用成功；
     * 免费半屏带完整图密文时一并存入，付费后走解锁流程。
     */
    fun saveScreenshotToVault(peerDeviceId: String) {
        val ui = outgoingFor(peerDeviceId, ConsentScope.SCREEN_CAPTURE) ?: return
        val jpeg = ui.screenshotJpeg ?: run {
            notice("还没有截屏图片可保存")
            return
        }
        if (!ui.saveAllowed) {
            notice("对方没有同意保存，只能查看")
            return
        }
        managerScope.launch {
            runCatching {
                val repository = FileVaultRepository(
                    context(), KeystoreVaultCrypto(), auditLog,
                )
                repository.saveWithFullImageCipher(
                    item = VaultItem(
                        id = "shot-" + UUID.randomUUID().toString().replace("-", ""),
                        type = VaultItemType.SCREENSHOT,
                        peerDeviceId = peerDeviceId,
                        peerName = ui.peerName,
                        createdAt = System.currentTimeMillis(),
                        grantNonce = ui.grantNonce,
                        saveAllowed = true,
                        title = "${ui.peerName}的截屏",
                    ),
                    plainBytes = jpeg,
                    fullImageCipher = ui.screenshotFullCipher,
                    screenshotId = ui.screenshotId,
                )
            }.fold(
                onSuccess = {
                    audit(peerDeviceId, ConsentScope.SCREEN_CAPTURE, AuditAction.VAULT_SAVED, "截屏已存入保险库")
                    notice("截屏已保存到保险库")
                },
                onFailure = { error -> notice("保存失败：${error.message}") },
            )
        }
    }

    /** 保存相册原图到保险库（同样要求对方同意保存）。 */
    fun saveAlbumPhotoToVault(peerDeviceId: String, photoId: String) {
        val ui = outgoingFor(peerDeviceId, ConsentScope.ALBUM_READ) ?: return
        val photo = ui.albumPhotos.firstOrNull { it.id == photoId } ?: return
        val jpeg = photo.fullJpeg ?: run {
            notice("先点开照片加载原图，再保存")
            return
        }
        if (!ui.saveAllowed) {
            notice("对方没有同意保存，只能查看")
            return
        }
        managerScope.launch {
            runCatching {
                val repository = FileVaultRepository(
                    context(), KeystoreVaultCrypto(), auditLog,
                )
                repository.save(
                    item = VaultItem(
                        id = "photo-" + UUID.randomUUID().toString().replace("-", ""),
                        type = VaultItemType.ALBUM_PHOTO,
                        peerDeviceId = peerDeviceId,
                        peerName = ui.peerName,
                        createdAt = System.currentTimeMillis(),
                        grantNonce = ui.grantNonce,
                        saveAllowed = true,
                        title = photo.label,
                    ),
                    plainBytes = jpeg,
                )
            }.fold(
                onSuccess = {
                    audit(peerDeviceId, ConsentScope.ALBUM_READ, AuditAction.VAULT_SAVED, "相册照片已存入保险库")
                    notice("照片已保存到保险库")
                },
                onFailure = { error -> notice("保存失败：${error.message}") },
            )
        }
    }

    // ---------------------------------------------------------------- 停止/超时

    /** 发起方停止查看 / 共享方停止共享（任一方一键停止）。 */
    fun stopSession(peerDeviceId: String, scope: ConsentScope) {
        val key = sessionKey(peerDeviceId, scope)
        val session = sessions[key] ?: return
        managerScope.launch {
            sendStop(session, "已停止")
            if (session.outgoing) {
                closeOutgoing(session, OutgoingPhase.STOPPED, "已停止查看")
            } else {
                stopSharing(session, "本机停止")
            }
            audit(peerDeviceId, scope, AuditAction.STOPPED, "本机停止${scopeTitle(scope)}")
        }
    }

    private suspend fun sendStop(session: Session, reason: String) {
        val unsigned = StopPayload(
            sessionKey = session.key,
            scopeWireName = session.scope.wireName,
            reason = reason,
            timestamp = System.currentTimeMillis(),
        )
        val payload = unsigned.copy(
            signatureBase64 = runCatching {
                identityStore.signBase64(unsigned.canonicalBytes())
            }.getOrDefault(""),
        )
        runCatching {
            sendSignaling(
                session.peerDeviceId,
                InteropMessageType.SESSION_STOP,
                json.encodeToString(payload),
            )
        }
    }

    private suspend fun handleRemoteStop(peerDeviceId: String, payloadJson: String) {
        val payload = runCatching { json.decodeFromString<StopPayload>(payloadJson) }
            .getOrNull() ?: return
        val scope = ConsentScope.fromWireName(payload.scopeWireName) ?: return
        val session = sessions[sessionKey(peerDeviceId, scope)] ?: return
        val peerPublicKey = session.peerPublicKey ?: peerIdentity(peerDeviceId).second
        if (peerPublicKey.isNullOrBlank() ||
            !InteropSessionCrypto.verifyBase64(
                peerPublicKey,
                payload.copy(signatureBase64 = "").canonicalBytes(),
                payload.signatureBase64,
            )
        ) {
            return
        }
        audit(peerDeviceId, scope, AuditAction.STOPPED, "对方停止${scopeTitle(scope)}：${payload.reason}")
        if (session.outgoing) {
            val phase = if (payload.reason.contains("拒绝")) {
                OutgoingPhase.REJECTED
            } else {
                OutgoingPhase.STOPPED
            }
            closeOutgoing(session, phase, payload.reason)
        } else {
            stopSharing(session, "对方停止")
            notice("${session.peerName}已停止${scopeTitle(scope)}")
        }
    }

    private fun closeOutgoing(session: Session, phase: OutgoingPhase, detail: String) {
        session.webRtcPeer?.close()
        session.webRtcPeer = null
        session.locationJob?.cancel()
        sessions.remove(session.key)
        peerEphemeralKeys.remove(session.key)
        updateOutgoing(session.key) { it.copy(phase = phase, detail = detail) }
        if (phase == OutgoingPhase.REJECTED || phase == OutgoingPhase.EXPIRED ||
            phase == OutgoingPhase.FAILED
        ) {
            notice("${session.peerName}的${scopeTitle(session.scope)}：$detail")
        }
    }

    private fun failOutgoing(session: Session, detail: String) {
        audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, detail)
        closeOutgoing(session, OutgoingPhase.FAILED, detail)
    }

    private fun stopSharing(session: Session, reason: String) {
        session.locationJob?.cancel()
        when (session.scope) {
            ConsentScope.SCREEN_LIVE, ConsentScope.SCREEN_CAPTURE -> {
                ScreenShareService.stop(context())
                if (ScreenShareRuntime.frameSink === session.webRtcPeer) {
                    ScreenShareRuntime.frameSink = null
                }
            }
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK ->
                cameraControllers.remove(session.key)?.stop(reason)
            ConsentScope.MIC_LIVE ->
                micControllers.remove(session.key)?.stop(reason)
            else -> Unit
        }
        session.webRtcPeer?.close()
        session.webRtcPeer = null
        sessions.remove(session.key)
        peerEphemeralKeys.remove(session.key)
        _state.update { state ->
            state.copy(
                sharing = state.sharing.filterNot {
                    it.peerDeviceId == session.peerDeviceId && it.scope == session.scope
                },
            )
        }
        audit(session.peerDeviceId, session.scope, AuditAction.STOPPED, "停止共享${scopeTitle(session.scope)}：$reason")
    }

    private suspend fun checkOutgoingTimeouts() {
        val now = System.currentTimeMillis()
        // 入coming 弹窗超时：回执 TIMED_OUT 并关弹窗。
        _state.value.incoming?.let { incoming ->
            if (now >= incoming.expiresAtMs) {
                val key = sessionKey(incoming.peerDeviceId, incoming.scope)
                sessions.remove(key)
                peerEphemeralKeys.remove(key)
                promoteNextIncoming()
                reportReceipt(incoming.commandId, "TIMED_OUT", "consent prompt timed out")
                audit(
                    incoming.peerDeviceId, incoming.scope, AuditAction.REJECTED,
                    "${scopeTitle(incoming.scope)}请求超时未处理",
                )
            }
        }
        for (session in sessions.values.filter { it.outgoing }) {
            val ui = _state.value.outgoing[session.key] ?: continue
            if (ui.phase != OutgoingPhase.WAITING) continue
            if (now >= session.requestExpiresAtMs) {
                closeOutgoing(session, OutgoingPhase.EXPIRED, "请求已过期，对方没有在有效期内同意")
                audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, "请求过期")
                continue
            }
            // 查命令回执：拒绝/超时/过期如实回传发起方。
            val status = runCatching {
                relayGet("/command/${encode(session.commandId)}")
                    .stringOrNull("status")
            }.getOrNull()
            when (status) {
                "REJECTED" -> {
                    closeOutgoing(session, OutgoingPhase.REJECTED, "对方已拒绝这次请求")
                    audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, "对方拒绝")
                }
                "TIMED_OUT" -> closeOutgoing(
                    session, OutgoingPhase.EXPIRED, "对方没有在有效期内处理，请求已超时",
                )
                "EXPIRED" -> closeOutgoing(
                    session, OutgoingPhase.EXPIRED, "请求已过期",
                )
                "FAILED" -> closeOutgoing(
                    session, OutgoingPhase.FAILED, "请求处理失败（对方校验未通过）",
                )
                "WOKEN", "DELIVERED" -> updateOutgoing(session.key) {
                    it.copy(detail = "对方手机已收到，等待对方点「同意」")
                }
                "CONSENTED" -> updateOutgoing(session.key) {
                    it.copy(detail = "对方已同意，正在建立会话…")
                }
            }
        }
    }

    private fun checkSessionExpiry() {
        val now = System.currentTimeMillis()
        for (session in sessions.values.toList()) {
            if (session.expiresAtMs in 1..now) {
                managerScope.launch {
                    sendStop(session, "授权已过期")
                    if (session.outgoing) {
                        closeOutgoing(session, OutgoingPhase.EXPIRED, "授权已过期，查看已自动停止")
                    } else {
                        stopSharing(session, "授权过期")
                    }
                    audit(session.peerDeviceId, session.scope, AuditAction.STOPPED, "授权过期自动停止")
                }
            }
        }
    }

    // ---------------------------------------------------------------- 工具

    private fun updateOutgoing(
        key: String,
        transform: (OutgoingSessionUi) -> OutgoingSessionUi,
    ) {
        _state.update { state ->
            val current = state.outgoing[key] ?: return@update state
            state.copy(outgoing = state.outgoing + (key to transform(current)))
        }
    }

    fun outgoingFor(peerDeviceId: String, scope: ConsentScope): OutgoingSessionUi? =
        _state.value.outgoing[sessionKey(peerDeviceId, scope)]

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context(), permission) ==
            PackageManager.PERMISSION_GRANTED

    private fun bitmapToJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    fun scopeTitle(scope: ConsentScope): String = when (scope) {
        ConsentScope.LOCATION_SHARE -> "位置"
        ConsentScope.ALBUM_READ -> "相册"
        ConsentScope.SCREEN_LIVE -> "屏幕"
        ConsentScope.SCREEN_CAPTURE -> "截屏"
        ConsentScope.CAMERA_FRONT -> "前置摄像头"
        ConsentScope.CAMERA_BACK -> "后置摄像头"
        ConsentScope.MIC_LIVE -> "麦克风"
        ConsentScope.APPS_USAGE -> "应用情况"
        ConsentScope.VAULT_SAVE -> "保存"
    }
}
