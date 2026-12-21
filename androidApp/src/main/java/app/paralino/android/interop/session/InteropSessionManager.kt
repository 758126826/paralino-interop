package app.paralino.android.interop.session

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.album.AlbumAccessManager
import app.paralino.android.interop.album.AlbumSaveMasker
import app.paralino.android.interop.album.AlbumPermissionState
import app.paralino.android.interop.apps.AppUsageSnapshot
import app.paralino.android.interop.apps.UsageStatsAppUsageProvider
import app.paralino.android.interop.audit.AuditTrail
import app.paralino.android.interop.audit.FileAuditLog
import app.paralino.android.interop.audit.PeerAuditReporter
import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingFeatureSwitch
import app.paralino.android.interop.billing.PaywallDecision
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.CaptureQuality
import app.paralino.android.interop.billing.EntitlementStore
import app.paralino.android.interop.billing.EntitlementTokenCodec
import app.paralino.android.interop.billing.ParasodiumEntitlementVerifier
import app.paralino.android.interop.billing.PaywallGate
import app.paralino.android.interop.billing.ScreenshotKeyClient
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.camera.CameraFacing
import app.paralino.android.interop.extras.ClipboardGuard
import app.paralino.android.interop.extras.ClipboardPayload
import app.paralino.android.interop.extras.DeviceStatusProvider
import app.paralino.android.interop.extras.DeviceStatusSnapshot
import app.paralino.android.interop.extras.ExtrasLimits
import app.paralino.android.interop.extras.FileMeta
import app.paralino.android.interop.extras.PeerMotionSignalInput
import app.paralino.android.interop.extras.ReceivedFileStore
import app.paralino.android.interop.extras.SpeedPolicy
import app.paralino.android.interop.extras.VoiceMeta
import app.paralino.android.interop.call.CallPolicy
import app.paralino.android.interop.call.isCall
import app.paralino.android.interop.camera.CameraShareController
import app.paralino.android.interop.camera.CameraShareRuntime
import app.paralino.android.interop.camera.CameraShareService
import app.paralino.android.interop.audio.MicShareController
import app.paralino.android.interop.audio.MicShareRuntime
import app.paralino.android.interop.audio.MicShareService
import app.paralino.android.interop.crash.CrashLog
import app.paralino.android.interop.crypto.DeviceEncryptionKey
import app.paralino.android.interop.crypto.E2eEnvelope
import app.paralino.android.interop.group.DeviceIdentityStore
import app.paralino.android.interop.friend.FriendPeer
import app.paralino.android.interop.friend.FriendResult
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.masking.DefaultMaskingGate
import app.paralino.android.interop.masking.MlKitOcrEngine
import app.paralino.android.interop.masking.SharedPreferencesMaskingSettingsStore
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.presence.GenderStore
import app.paralino.android.interop.model.AuditEntry
import app.paralino.android.interop.model.ConsentGrant
import app.paralino.android.interop.model.ConsentRequest
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.notification.CategoryNotifiers
import app.paralino.android.interop.notification.InteropSharingForegroundService
import app.paralino.android.interop.screen.ScreenShareRuntime
import app.paralino.android.interop.screen.ScreenShareService
import app.paralino.android.interop.signaling.InteropMessageType
import app.paralino.android.interop.signaling.RelaySignalingClient
import app.paralino.android.interop.signaling.SignalingEnvelope
import app.paralino.android.interop.standing.FileStandingGrantStore
import app.paralino.android.interop.standing.ReciprocalConsentPolicy
import app.paralino.android.interop.standing.SharingFeatureSwitches
import app.paralino.android.interop.standing.StandingAuthorizer
import app.paralino.android.interop.standing.StandingCanonical
import app.paralino.android.interop.standing.StandingGrant
import app.paralino.android.interop.standing.StandingGrantRepository
import app.paralino.android.interop.standing.StandingIdentityStore
import app.paralino.android.interop.standing.StandingValidity
import app.paralino.android.interop.webrtc.IceCandidateData
import app.paralino.android.interop.webrtc.SdpDescription
import app.paralino.android.interop.webrtc.TurnConfigClient
import app.paralino.android.interop.webrtc.WebRtcPeerConnectionFactory
import app.paralino.android.interop.vault.FileVaultRepository
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.android.interop.vault.RemoteVideoVaultRecorder
import app.paralino.android.interop.vault.VaultItem
import app.paralino.android.interop.parity.DeviceStatusReporter
import app.paralino.android.interop.parity.LocationHistoryReporter
import app.paralino.android.interop.parity.LocationPolicyStore
import app.paralino.android.interop.vault.RemoteAudioTap
import app.paralino.android.interop.vault.RemoteAudioVaultRecorder
import app.paralino.android.interop.vault.mergeVideoWithAudio
import app.paralino.android.interop.vault.VaultItemType
import app.paralino.android.interop.webrtc.VideoQualityGroup
import app.paralino.android.interop.webrtc.VideoQualityStore
import app.paralino.android.interop.webrtc.VideoQualityTier
import app.paralino.android.interop.webrtc.WebRtcScreenPeer
import app.paralino.parasodium.ParasodiumAndroid
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPair
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** 发起方会话阶段。拒绝/过期/超时都是终态并明确展示，不静默消失。 */
enum class OutgoingPhase { WAITING, ACTIVE, REJECTED, EXPIRED, FAILED, STOPPED }

data class AlbumPhotoData(
    val id: String,
    val label: String,
    val takenAtText: String? = null,
    val thumbJpeg: ByteArray? = null,
    /**
     * 原图 JPEG 字节；[isVideo] 时为视频原片字节（同一
     * album.photo 分片通道，查看器落缓存文件播放）。
     */
    val fullJpeg: ByteArray? = null,
    /** 相册含视频（大修复A-6）：true 时网格显示时长、查看器播放。 */
    val isVideo: Boolean = false,
    val durationMs: Long = 0,
    /** 对方明确回传缩略图读取失败：不再无限粉红占位/补发。 */
    val thumbFailed: Boolean = false,
    /** 原图多次请求仍未到达或对方读取失败：查看器显示重试入口。 */
    val fullFailed: Boolean = false,
)

data class OutgoingSessionUi(
    val peerDeviceId: String,
    val peerName: String,
    val scope: ConsentScope,
    val phase: OutgoingPhase,
    /** 本次请求 commandId：旧会话异步收尾不得覆盖新会话的界面状态。 */
    val commandId: String = "",
    val detail: String = "",
    val saveAllowed: Boolean = false,
    val expiresAtMs: Long = 0L,
    val startedAtMs: Long = 0L,
    val screenshotJpeg: ByteArray? = null,
    val screenshotFullPaid: Boolean = false,
    /** 旧版半屏截屏的完整图密文（新截屏完整直出，恒为空）。 */
    val screenshotFullCipher: ByteArray? = null,
    val screenshotId: String? = null,
    val grantNonce: String = "",
    /** 保险库录制中（画面+声音/纯录音）；观看页红点+计时据此显示。 */
    val recording: Boolean = false,
    val recordingStartedAtMs: Long = 0L,
    val albumPhotos: List<AlbumPhotoData> = emptyList(),
    val albumLoading: Boolean = false,
    val appsSnapshot: AppUsageSnapshot? = null,
    val appsPermissionGranted: Boolean = true,
    val locationText: String? = null,
    /** 对方结构化位置（地图标记数据源）；旧版对端纯文本时为 null。 */
    val peerLocation: PeerLocationData? = null,
    /** WebRTC 连接状态原文（connecting/connected/failed…），如实展示不假装。 */
    val viewerState: String = "",
    /** 数据回传诊断阶段（已同意→对方采集→已发送→已收到→已解密→已显示/失败+原因码）。 */
    val diagnostics: SessionDiagnostics = SessionDiagnostics(),
    /** 阶段 F：对方设备状态快照（电量/充电/网络）。 */
    val deviceStatus: DeviceStatusSnapshot? = null,
    /** 阶段 F：对方发来的剪贴板（敏感默认打码显示）。 */
    val clipboard: ClipboardPayload? = null,
    /** 阶段 F：已接收文件（应用私有目录路径+原名）。 */
    val receivedFilePath: String? = null,
    val receivedFileName: String? = null,
    /** 阶段 F：已接收语音（路径+秒数）。 */
    val receivedVoicePath: String? = null,
    val receivedVoiceSeconds: Int = 0,
)

/** 阶段 F 收件箱条目：同意接收方收到的剪贴板/文件/语音（面板内展示）。 */
data class ExtrasInboxItem(
    val id: String,
    val peerDeviceId: String,
    val peerName: String,
    val scope: ConsentScope,
    val title: String,
    val body: String = "",
    val filePath: String? = null,
    val voiceSeconds: Int = 0,
    val sensitive: Boolean = false,
    /** 剪贴板条目的回传状态（ClipboardPayload.STATE_*），非剪贴板为空串。 */
    val clipboardState: String = "",
    val atMs: Long = System.currentTimeMillis(),
)

data class IncomingRequestUi(
    val commandId: String,
    val peerDeviceId: String,
    val peerName: String,
    val scope: ConsentScope,
    val reason: String,
    val saveRequested: Boolean,
    val expiresAtMs: Long,
    /**
     * 首次同意弹窗（只有从未授权过才出现）：点「同意」同时开通
     * 全功能常设授权（十二项全开 + 保存开、直至撤销、全天），
     * 之后对方请求直接查看、永不弹窗；不想授权在共享设置逐项
     * 关闭，关后对方请求静默拒绝、不弹窗打扰本机。截屏/屏幕的
     * 安卓系统确认每次必弹，弹窗内明示。
     */
    val grantsAllStanding: Boolean = true,
    /** 常设授权未命中诊断（原因+本机授权摘要），弹窗小字显示。 */
    val standingDiag: String = "",
    /** 提醒弹出时刻（未处理再次提醒计时，阶段44-1）。 */
    val presentedAtMs: Long = 0L,
    /** 提醒呈现方式回执码（prompt_*，超时回执带上供申请方明示）。 */
    val presentationDetail: String = "",
    /**
     * 本次申请是否互惠（阶段46-C）：申请方手动发起恒为 true，
     * 同意弹窗明示同意即双方互看；后台自动监测请求为 false，
     * 弹窗不承诺互惠。只影响文案与审计，互惠授权是否生成由
     * 申请方本机会话标记决定，不认这份回传字段。
     */
    val reciprocalConsent: Boolean = true,
)

data class SharingUi(
    val peerDeviceId: String,
    val peerName: String,
    val scope: ConsentScope,
    val expiresAtMs: Long,
    val saveAllowed: Boolean,
    val startedAtMs: Long = System.currentTimeMillis(),
    /** 共享方诊断（已同意→采集→已发送→对方已显示/失败+原因码）。 */
    val diagnostics: SessionDiagnostics = SessionDiagnostics(
        stage = DiagStage.CONSENTED,
    ),
)

data class InteropUiState(
    val outgoing: Map<String, OutgoingSessionUi> = emptyMap(),
    val incoming: IncomingRequestUi? = null,
    val sharing: List<SharingUi> = emptyList(),
    val notice: String? = null,
    /** 阶段 F：收到的剪贴板/文件/语音（最新在前）。 */
    val extrasInbox: List<ExtrasInboxItem> = emptyList(),
    /**
     * 对方授权镜像（对方 deviceId → 对方已常设授权给我的功能集合），
     * 只用于功能图标明亮状态显示（粉红=已授权），绝不作为放行依据：
     * 是否免弹永远由对方手机上的常设授权判定，本机镜像过期/被对方
     * 撤销后最多图标还亮着，点下去对方该弹窗还是弹窗。
     * 来源：对方授权回传 [GrantPayload.standingScopes]，落盘 prefs。
     */
    val peerStanding: Map<String, Set<ConsentScope>> = emptyMap(),
    /** 最近一次常设授权判定诊断（命中/未命中+原因），界面小字显示。 */
    val standingDiag: String? = null,
    /**
     * 长期授权保存失败待重试的对方 deviceId；非空时界面在诊断
     * 小字旁显示「重试保存长期授权」按钮，点后重新走保存全链路。
     */
    val standingRetryPeerId: String? = null,
    /**
     * 主人已在同意页点「同意」、授权生成/投递还在途。唤起页
     * 据此不提前 finish：旧实现同意后 incoming 立刻清空，
     * 宽限 2.5 秒一到就关页回后台，grant/ready 随后到达时
     * 应用已在后台，摄像头/屏幕又被挂起等再次打开应用，
     * 主人明明刚同意却像没反应。
     */
    val consentProcessing: Boolean = false,
    /** 通话本机静音（拨打/接听任一侧，通话界面按钮状态）。 */
    val callMuted: Boolean = false,
    /** 视频通话本机摄像头已关闭（关轨不挂断）。 */
    val callCameraOff: Boolean = false,
    /** 对方静音/关摄像头（经加密会话消息 call.state 同步明示）。 */
    val callPeerMuted: Boolean = false,
    val callPeerCameraOff: Boolean = false,
    /** 通话真正接通时刻（ICE connected，0=未接通）；计时据此。 */
    val callConnectedAtMs: Long = 0L,
)

/** 需要宿主 Activity 承接的系统动作（系统弹窗/权限申请不能绕过）。 */
enum class SystemAction {
    PROJECTION_CAPTURE,
    PROJECTION_LIVE,
    CAMERA_PERMISSION,
    MIC_PERMISSION,
    /** 语音通话接听后申请录音权限。 */
    CALL_AUDIO_PERMISSION,
    /** 视频通话接听后一并申请录音+摄像头权限。 */
    CALL_VIDEO_PERMISSION,
    ALBUM_PERMISSION,
    LOCATION_PERMISSION,
    /** 拉起系统「使用情况访问」设置页（只能引导本人手动开启）。 */
    USAGE_ACCESS_SETTINGS,
}

/**
 * 待宿主承接的系统动作。[id] 每次入队/释放重发都不同，
 * 宿主 effect 据此重新触发；[attempt] 为拉起失败后释放
 * 重发的轮次。同一时刻只允许一个前台宿主认领（claim），
 * 主界面宿主与唤起页宿主同时存在时绝不双拉系统弹窗——
 * 旧实现两边各拉一次，一边取消的结果回交后把已同意的
 * 会话误判「未同意系统授权」直接停掉。
 */
data class PendingSystemAction(
    val action: SystemAction,
    val sessionKey: String,
    val id: Long = 0L,
    val attempt: Int = 0,
)

/** 请求载荷：经 relay 命令队列送达，EC 签名防冒充（理由只在签名载荷内）。 */
@Serializable
internal data class RequestPayload(
    val request: ConsentRequest,
    val requesterName: String,
    val ephemeralPublicKey: String,
    val signatureBase64: String = "",
    /**
     * 查看端所选清晰度档位 wireName（仅屏幕/摄像头，见
     * VideoQualityTier）。故意不纳入 canonicalBytes 签名：纳入会让
     * 旧版本对方验签失败整次请求被拒；旧版本解析时忽略未知字段、
     * 按默认档采集。档位只决定采集分辨率/帧率/码率上限，查看端
     * 本来就能在界面里选最高档，篡改不产生额外访问权限；采集端
     * 解析时未知值一律回默认档（fromWireName 钳制）。
     */
    val videoQuality: String = "",
    /**
     * 本次申请是否互惠（阶段46-C）：手动发起为 true，围栏后台
     * 自动监测为 false。故意不纳入 canonicalBytes 签名，理由
     * 同 [videoQuality]（旧版本对方忽略未知字段、验签不受影响）；
     * 它只决定对方弹窗是否明示互惠，互惠授权由申请方本机在
     * 收到同意回传后按本机会话标记自动签发，篡改此字段不能
     * 让申请方生成或免除授权。旧版本请求无此字段按 true 解析
     * （旧版手动发起本就适用互惠规则，法律告知已明示）。
     */
    val reciprocalConsent: Boolean = true,
) {
    fun canonicalBytes(): ByteArray = (
        "mylove-interop-request-v1\n${request.id}\n${request.fromDeviceId}\n" +
            "${request.toDeviceId}\n${request.scope.wireName}\n${request.reason}\n" +
            "${request.requestedAt}\n${request.expiresAt}\n${request.saveRequested}\n" +
            "$requesterName\n$ephemeralPublicKey"
        ).toByteArray(Charsets.UTF_8)
}

/**
 * 授权回传：票据 + 被请求方临时公钥，EC 签名；之后数据走 ECDH 会话密钥密文。
 *
 * [standingScopes]/[standingSaveAllowed] 是被请求方当前常设授权的显示镜像
 * （wireName 列表），供请求方把功能图标点亮成粉红「已授权」。故意不纳入
 * [canonicalBytes] 签名：纳入会让旧版本对方验签失败、整次授权被拒；
 * 且它只影响图标样子、不产生任何访问权限（免弹判定在被请求方本机），
 * 即使被篡改最多图标误亮，点下去仍须对方常设授权命中或弹窗同意。
 * 旧版本对方不带此字段时按空列表解析（图标保持正常色，不假装已授权）。
 */
@Serializable
internal data class GrantPayload(
    val commandId: String,
    val ticket: ConsentGrant,
    val ephemeralPublicKey: String,
    val signatureBase64: String = "",
    val standingScopes: List<String> = emptyList(),
    val standingSaveAllowed: Boolean = false,
    /** 本次是否命中长期授权免弹（显示诊断用，不入签名，理由同上）。 */
    val standingHit: Boolean = false,
    /** 命中/未命中原因人话（显示诊断用，不入签名）。 */
    val standingDiag: String = "",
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

/** 会话数据内层消息（AES-GCM 密文内）。二进制走 chunk 分片。
 * [sessionKey] 字段装的是双方一致的 commandId（线缆会话标识）：
 * 本机 sessions 表的 key 是「对方deviceId|scope」，两端互为对方，
 * 必然不一致，绝不能拿它做跨端校验（第二十七阶段 A 断点根因：
 * 解密成功后因标识对不上被静默丢弃，四项数据全灭）。 */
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
 * 截屏（MediaProjection 系统授权后回传，完整显示，敏感打码）、
 * 相册/应用情况/位置回传数据，屏幕/摄像头/麦克风 WebRTC。
 * 请求超时/拒绝/过期经命令回执 + 信令回传发起方；双方各写审计。
 *
 * 身份：本机 DeviceIdentityStore；对方 deviceId/公钥来自群组成员。
 * relay 侧强制设备令牌 + 同群/绑定；本机再验 EC 签名，双重防冒充。
 */
object InteropSessionManager {

    private const val REQUEST_TTL_MS = 5 * 60 * 1000L

    /**
     * 后台等待主人打开应用的最长等待（阶段50-4）：与请求有效期
     * 同口径 5 分钟。到期仍没打开就明示双方并结束会话，
     * 不无限挂着共享条，也不冒充已开始。
     */
    private const val FOREGROUND_WAIT_MS = 5 * 60 * 1000L

    /** 对方授权镜像 prefs（peerDeviceId → wireName 逗号串），仅图标显示用。 */
    private const val PEER_STANDING_PREFS = "interop_peer_standing_mirror"
    // 阶段 F：WS 长连接优先，轮询兜底——有未决/进行中会话 1.5s，空闲 4s。
    private const val CHUNK_BYTES = SpeedPolicy.CHUNK_BYTES
    // 索引上限 200（最近 200 张）；缩略图不再截断前 30 张，
    // 全部持续回传，缺失的由 album.request-thumbs 补发。
    private const val MAX_ALBUM_PHOTOS = 200
    /** 一条补发请求最多带多少个缺失缩略图 id。 */
    private const val ALBUM_THUMB_REQUEST_BATCH = 50
    /** 自动补发缩略图最多轮数（手动点「继续加载」可重置）。 */
    private const val ALBUM_THUMB_REQUEST_MAX_ROUNDS = 8

    /**
     * 原图请求状态机（60B）：无分片进展时 [ALBUM_PHOTO_DEADLINE_MS]
     * 到期即标记失败明示+重试，绝不无限转圈；分片持续到达时
     * 按最近进展顺延（慢网大图不误杀），但总时长封顶
     * [ALBUM_PHOTO_HARD_CAP_MS]。旧实现固定每 8 秒盲目重发：
     * 传输还没走完就触发对方整图重传，新一轮分片又丢弃上一轮
     * 已收缓冲，慢网下永远拼不齐、一直「正在加载原图」。
     */
    private const val ALBUM_PHOTO_DEADLINE_MS = 45_000L
    private const val ALBUM_PHOTO_HARD_CAP_MS = 150_000L
    /** 无进展多久才重发请求 / 有进展后顺延多久。 */
    private const val ALBUM_PHOTO_NO_PROGRESS_MS = 12_000L
    private const val ALBUM_PHOTO_PROGRESS_EXTEND_MS = 15_000L
    /** 单次请求发送封顶：令牌刷新/建连挂住不能拖死整个状态机。 */
    private const val ALBUM_PHOTO_REQUEST_SEND_TIMEOUT_MS = 6_000L
    /** 共享方读图/解码封顶：超时回 album.photo-error 明示。 */
    private const val ALBUM_PHOTO_DECODE_TIMEOUT_MS = 25_000L
    /** 相册视频原片回传封顶（大修复A-6）。 */
    private const val ALBUM_VIDEO_MAX_BYTES = 48L * 1024 * 1024
    /**
     * 共享方已发出原图的去重窗口：窗口内重复请求不整图重传
     * （对方 ack 到达即清，见 ack 处理）；真丢失时窗口过后
     * 对方重发请求仍可恢复，不永久锁死。
     */
    private const val ALBUM_PHOTO_RESEND_DEDUP_MS = 30_000L

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _state = MutableStateFlow(InteropUiState())
    val state: StateFlow<InteropUiState> = _state.asStateFlow()

    /**
     * 会话协程域带全局异常兜底：旧实现无 handler，权限回调/停止/过期
     * 等任一 launch 里抛错（前台服务启动被拒、native 轨操作失败等）
     * 都直接崩进程。兜底只明示原因，不吞掉会话清理——各入口仍各自
     * runCatching 做回传对方+停会话，这里是最后一道防闪退网。
     */
    private val managerScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
            runCatching {
                _state.update {
                    it.copy(
                        notice = L10n.tp(L10n.t("互通会话出错："), (error.message ?: L10n.t("未知错误"))) +
                            L10n.t("（已阻止闪退，请停止后重新请求）"),
                    )
                }
            }
        },
    )

    /**
     * 待承接系统动作队列（队头经 [pendingSystemAction] 发布）。
     * 旧实现单槽：两个会话先后挂起回前台（或权限后接屏幕
     * 确认）时后者覆盖前者，前者永远等不到系统弹窗、无超时
     * 无提示，申请方只看到干等。现排队逐个承接；认领后进
     * [inFlightSystemActions]，结果回来必须与认领记录对上
     * 才生效，迟到/重复的取消结果不再误杀会话。
     */
    private val _pendingSystemAction = MutableStateFlow<PendingSystemAction?>(null)
    val pendingSystemAction: StateFlow<PendingSystemAction?> =
        _pendingSystemAction.asStateFlow()
    private val pendingSystemActionQueue = ArrayDeque<PendingSystemAction>()
    private val inFlightSystemActions =
        ConcurrentHashMap<String, PendingSystemAction>()
    private val systemActionSeq = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var enabled = false

    private var pollJob: Job? = null

    /** 切回前台补发剪贴板的前台观察者是否已注册（只注册一次）。 */
    @Volatile
    private var clipboardForegroundObserverInstalled = false

    /** 前后台观察者（后台6分钟自动关闭+回前台预热）是否已注册。 */
    @Volatile
    private var appLifecycleObserverInstalled = false

    /** 进入后台时刻（0=在前台），后台自动关闭计时起点。 */
    @Volatile
    private var backgroundSinceMs = 0L

    @Volatile
    private var backgroundAutoStopJob: Job? = null

    /** 最近一次对方操作（保存/录制等），共享活动常驻通知明示用。 */
    @Volatile
    private var latestPeerActionText: String? = null

    /** 上次身份预热时刻（节流用，见 SpeedPolicy 预热间隔）。 */
    @Volatile
    private var lastIdentityWarmAtMs = 0L

    /** 陈旧缓存后台刷新中的对方（防同一对方重复刷新）。 */
    private val identityRefreshing = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var currentDeviceToken: String? = null

    private class Session(
        val key: String,
        /**
         * 对方实际设备 id。发起时是成员代表 deviceId；grant 到达后
         * 对齐为票据 issuer（实际同意的那台），信令房间/数据投递
         * 必须用实际 id，代表 id 可能是同账号旧设备（错房根因）。
         */
        var peerDeviceId: String,
        val peerName: String,
        /**
         * 对方公钥（grant/stop 验签依据）。阶段46-B 起发起时
         * 不再等身份查询才发命令：先空着并行查询回填，grant
         * 到达时仍为空则 handleGrant 现查，验签口径不变。
         */
        @Volatile var peerPublicKey: String?,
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
        /**
         * 本会话是否互惠（阶段46-C）：发起方手动申请为 true，
         * 对方同意回传验签通过后本机自动签发给对方的同等常设
         * 授权；后台自动监测请求为 false，不生成互惠授权。
         * 共享方一侧取请求载荷同名字段，只用于弹窗文案与审计。
         */
        var reciprocalConsent: Boolean = true,
        /**
         * 本会话清晰度档位：发起方取本机持久化选择，共享方取
         * 请求载荷（会话中查看端切换经 video.quality 消息更新）。
         * 非视频功能恒为默认档、不使用。
         */
        @Volatile var videoQuality: VideoQualityTier =
            VideoQualityTier.DEFAULT,
        /**
         * 共享方缓存的请求方付费结论（阶段44-2 源头分档用）：
         * null = 未查；查过后 60 秒内复用，会话中对方刚付费
         * 最多等 60 秒或重进会话即放开，不永久锁死。
         */
        @Volatile var peerEntitledCache: Boolean? = null,
        @Volatile var peerEntitledCheckedAtMs: Long = 0L,
        var webRtcPeer: WebRtcScreenPeer? = null,
        var started: Boolean = false,
        var locationJob: Job? = null,
        var deviceStatusJob: Job? = null,
        /** 应用情况周期刷新（前台应用会变，一次性快照只会拍到本软件）。 */
        var appsJob: Job? = null,
        /** 使用情况访问引导页是否已为本会话拉起过（防反复跳转）。 */
        @Volatile var appsGuideShown: Boolean = false,
        /**
         * 使用情况访问设置页拉起时刻（0=未拉起/已开启）：
         * 主人在系统设置里找开关期间应用在后台，后台满
         * 6 分钟自动关闭不得误杀本会话（5 分钟内豁免，
         * 开启后周期刷新自动回传并清零）。
         */
        @Volatile var usageGuideOpenedAtMs: Long = 0L,
        /** 对方已回 ready（发起方会话密钥就绪，可接收数据）。 */
        @Volatile var peerReady: Boolean = false,
        /** 共享方：对方已 ack 的 kind；发起方：本机已 ack 的 kind。 */
        val ackedKinds: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        /** 一次性数据（相册/应用情况）发送防重入。 */
        val sendingData: AtomicBoolean = AtomicBoolean(false),
        /** 截屏待 ack 的字节（ready 到达或重发时用），ack 后清掉并停会话。 */
        @Volatile var pendingScreenshot: Pair<ByteArray, String>? = null,
        @Volatile var pendingScreenshotCipher: Pair<ByteArray, String>? = null,
        var locationListener: LocationListener? = null,
        @Volatile var lastLocation: PeerLocationData? = null,
        /** 位置被共享设置拦截的原因（开关关/到期/假位置），同因只明示一次。 */
        @Volatile var lastLocationSuppressReason: String? = null,
        /** 保险库音频录制器（麦克风会话录音/录制带声音），非空即录制中。 */
        @Volatile var audioRecorder: RemoteAudioVaultRecorder? = null,
        var readyRetryJob: Job? = null,
        var ackTimeoutJob: Job? = null,
        /** 回执首次变 CONSENTED 的时刻（grant 看门狗）。 */
        @Volatile var consentedReceiptAtMs: Long = 0L,
        /** 任务 E 耗时诊断：本机点发起时刻/服务器收到时刻/分段文案。 */
        @Volatile var requestSentAtMs: Long = 0L,
        @Volatile var serverReceivedAtMs: Long = 0L,
        @Volatile var timingText: String = "",
        /** 被共享方点同意时刻（同意至授权发出分段耗时诊断）。 */
        @Volatile var approveClickedAtMs: Long = 0L,
        /**
         * 观看端 offer 先到、本地轨还没加好时暂存：旧实现立即 answer
         * （answer 里没有视频轨）且不重协商，画面永远过不去；
         * 本地轨加好后由 flushPendingOffer 处理。
         */
        @Volatile var pendingOffer: SdpDescription? = null,
        /**
         * 观看页渲染器先就绪、Peer 还没建时暂存的 sink：
         * 旧实现 attach 时 peer 为 null 直接丢弃，远端轨到了也没处渲染。
         */
        @Volatile var pendingRemoteSink: org.webrtc.VideoSink? = null,
        /**
         * 保险库录制器（阶段44-3，仅发起方屏幕/摄像头会话）：
         * 非空即正在录制；finishVaultRecording 原子摘走后置空，
         * 手动停录/会话结束/失败多路并发只保存一次。
         */
        @Volatile var vaultRecorder: RemoteVideoVaultRecorder? = null,
        @Volatile var vaultRecordingStartedAtMs: Long = 0L,
        /** 共享方：采集是否已真正开始（等申请方进入查看才开始）。 */
        @Volatile var sharingStarted: Boolean = false,
        /**
         * 共享方：已同意但应用在后台、系统不允许后台启动本功能，
         * 正在等主人打开应用后自动继续（阶段50-4）。等待期间
         * 不算正在共享（后台6分钟自动关闭不误杀它，另有
         * [foregroundWaitDeadlineMs] 上限），申请方明示等待中。
         */
        @Volatile var waitingForForeground: Boolean = false,
        @Volatile var foregroundWaitDeadlineMs: Long = 0L,
        var foregroundWaitJob: Job? = null,
        /** 发起方：grant 是否已处理（WS 与邮箱双路到达去重）。 */
        @Volatile var grantHandled: Boolean = false,
        /** 共享方同意时刻（等待对方进入查看的超时判定）。 */
        @Volatile var approvedAtMs: Long = 0L,
        /** 共享方最近收到申请方 ready/心跳/offer 的时刻。 */
        @Volatile var lastViewerSeenMs: Long = 0L,
        var viewerHeartbeatJob: Job? = null,
        var grantResendJob: Job? = null,
        /** 共享方已发出过的缩略图 id：ready 重发只补没发过的，不整批重传。 */
        val sentAlbumThumbIds: MutableSet<String> =
            ConcurrentHashMap.newKeySet(),
        /** 共享方原图正在回传的 id：重试请求不重复排队同一张。 */
        val albumPhotoInFlightIds: MutableSet<String> =
            ConcurrentHashMap.newKeySet(),
        /**
         * 共享方原图已发出时刻（photoId → epoch ms）：去重窗口内
         * 重复请求不整图重传，避免与在途分片互相冲掉组装缓冲；
         * 对方 ack（album.photo:<id>）到达即清除。
         */
        val albumPhotoSentAtMs: ConcurrentHashMap<String, Long> =
            ConcurrentHashMap(),
        /**
         * 相册发送串行锁：缩略图逐张持锁、原图整张持锁。
         * 点开原图时最多等当前一张缩略图发完即插队优先，
         * 不被剩余几十/上百张缩略图堵在后面。
         */
        val albumSendMutex: Mutex = Mutex(),
        /** 发起方自动补发缩略图已用轮数（新索引到达时清零）。 */
        @Volatile var albumThumbRequestRounds: Int = 0,
        /** 剪贴板共享方：本机剪贴板变化监听（停止共享时注销）。 */
        @Volatile var clipboardListener:
            ClipboardManager.OnPrimaryClipChangedListener? = null,
        /** 剪贴板变化补发防抖任务（连续复制只发最后一次）。 */
        @Volatile var clipboardPushJob: Job? = null,
        /**
         * 剪贴板共享方上次已回传内容的指纹（状态+哈希，不存原文）：
         * 变化监听/切前台补发时与当前比对，相同不重复发；
         * 对方点「立即刷新」时强制重发并更新同步时间。
         */
        @Volatile var lastClipboardSentKey: String? = null,
        /**
         * 会话已停止闩：stopSharing/closeOutgoing 只执行一次，
         * 启动在途协程（等前台闩/拉 TURN/系统授权回来）据此
         * 在每个挂起点后复查并放弃启动。旧实现停止与启动
         * 并发时，停止先清完、启动随后把服务/Peer 又拉起来，
         * 形成无人能停的僵尸共享（VirtualDisplay 一直跑、
         * 帧往已关闭 Peer 推），下次退出双份释放崩溃。
         */
        val stopped: AtomicBoolean = AtomicBoolean(false),
        /** 观看端 ICE 重启已尝试轮数（连上后清零，上限 2）。 */
        @Volatile var iceRestartAttempts: Int = 0,
        /** 通话本机静音/关摄像头（与界面状态同步）。 */
        @Volatile var callMuted: Boolean = false,
        @Volatile var callCameraOff: Boolean = false,
    )

    private val sessions = ConcurrentHashMap<String, Session>()

    /**
     * 观看页渲染器暂存表（按 sessionKey，独立于 Session 是否
     * 已创建）。黑屏根因：点功能项时界面先同步进入查看页、
     * RemoteVideoView 立刻 attach，而 sendRequest 是异步的
     * （managerScope.launch + peerIdentity 网络查询后才
     * sessions[key]=session）；旧 attach 查不到 session 直接
     * return 把 sink 丢弃，DisposableEffect 键不变永不重试，
     * 于是 ICE connected、媒体已解密，却从未 addSink、永久
     * 黑屏。「重新开始」同理（新 session、旧渲染器不重挂）。
     * 本表在 attach 时无条件暂存，ensureWebRtcPeer 建 Peer
     * 时取用；观看页退出 detach（身份核对）才清除。
     */
    private val pendingRemoteSinks =
        ConcurrentHashMap<String, org.webrtc.VideoSink>()

    /** 视频通话本地预览渲染器暂存（同远端 sink 口径，Peer 未建先存）。 */
    private val pendingLocalSinks =
        ConcurrentHashMap<String, org.webrtc.VideoSink>()
    private val signalingByPeer = ConcurrentHashMap<String, RelaySignalingClient>()
    private val connectedPeers = ConcurrentHashMap.newKeySet<String>()

    /**
     * 本机 presence 长连接（任务 E）：登录后常驻一条只含本机
     * 的信令连接，relay 据此把申请命令直推到本机在线连接，
     * 对方不用先打开与本机的面板、也不用等轮询才弹窗。
     * 此前只有选人进面板/发起/同意时才建与对方的信令连接，
     * 被申请方空闲时 relay 无处直推，只能靠 4 秒轮询发现，
     * 再串行拉命令+查身份，弹窗自然慢半天。presence 房间
     * 只有本机一台，收不到任何会话信令，只收 wake.command。
     */
    @Volatile
    private var presenceClient: RelaySignalingClient? = null

    @Volatile
    private var presenceJob: Job? = null

    /** 对方身份公钥短缓存（任务 E，见 SpeedPolicy 有效期口径）。 */
    private class CachedPeerIdentity(
        val name: String,
        val publicKey: String,
        val memberDeviceIds: Set<String>,
        val cachedAtMs: Long,
        /** 对方加密公钥（第71阶段第二层），旧版对方为 null。 */
        val encPublicKey: String? = null,
    )

    private val peerIdentityCache =
        ConcurrentHashMap<String, CachedPeerIdentity>()

    /** 同一命令回执串行链：弹窗先行后 WOKEN 回执异步上报，
     *  同意/拒绝回执不得抢先于 WOKEN 到达 relay（状态机拒收）。 */
    private val receiptMutexes = ConcurrentHashMap<String, Mutex>()
    private val processedCommandIds = ConcurrentHashMap.newKeySet<String>()
    private val chunkBuffers = ConcurrentHashMap<String, MutableMap<Int, ByteArray>>()
    private val chunkMeta = ConcurrentHashMap<String, SessionDataMessage>()
    private val pendingFileMeta = ConcurrentHashMap<String, FileMeta>()
    private val pendingVoiceMeta = ConcurrentHashMap<String, VoiceMeta>()

    /** 每对方一条串行处理链：grant 与紧随其后的数据不能并发乱序处理。 */
    private val signalingMutexes = ConcurrentHashMap<String, Mutex>()

    /** grant 到达前先到的数据密文暂存（按对方），grant 后重放，不丢弃。 */
    private val pendingCipherByPeer =
        ConcurrentHashMap<String, MutableList<String>>()

    /** 原图请求重试任务（key=commandId|photoId，防同图重复请求）。 */
    private val albumPhotoRequestJobs = ConcurrentHashMap<String, Job>()

    /**
     * 原图分片最近到达时刻（key=commandId|photoId）：请求状态机
     * 据此判断「正在传输」——有进展不重发、顺延期限；无进展
     * 才重发请求，到期标记失败。组装完成/失败/任务结束清除。
     */
    private val albumPhotoChunkProgressMs =
        ConcurrentHashMap<String, Long>()

    /** 分片组装缓冲起始时刻（transferId → epoch ms），清理残片用。 */
    private val chunkBufferStartedMs = ConcurrentHashMap<String, Long>()
    /** 缩略图缺失看门狗（key=commandId）。 */
    private val albumThumbWatchdogJobs = ConcurrentHashMap<String, Job>()

    private val reconnectJobs = ConcurrentHashMap<String, Job>()
    private val reconnectAttempts = ConcurrentHashMap<String, Int>()

    @Volatile
    private var webRtcFactory: WebRtcPeerConnectionFactory? = null

    /** 工厂创建串行锁：并发建工厂会重复 initialize native 库。 */
    private val webRtcFactoryLock = Any()

    /**
     * 取（必要时创建）WebRTC 工厂。创建失败抛中文原因给调用方明示；
     * 失败不缓存，下次可重试。观看端渲染器与解码器共用其 EGL 上下文。
     */
    private fun ensureWebRtcFactory(): WebRtcPeerConnectionFactory {
        webRtcFactory?.let { return it }
        // native 库先在锁外加载（ensureInitialized 内部切主线程）：
        // 若持 webRtcFactoryLock 等主线程，而主线程观看端正等这把锁，
        // 双方互等死锁。锁内工厂构造再调 ensureInitialized 时已置位、秒回。
        WebRtcPeerConnectionFactory.ensureInitialized(context())
        return synchronized(webRtcFactoryLock) {
            webRtcFactory ?: WebRtcPeerConnectionFactory(
                context(),
                onAudioError = { message -> onWebRtcAudioError(message) },
            ).also { webRtcFactory = it }
        }
    }

    /**
     * 观看端 SurfaceViewRenderer.init 必须用的 EGL 上下文（与解码器
     * 同一个）。返回 null 只表示 EGL 不可用、已降级软件解码；
     * 工厂/native 初始化失败抛中文原因，由观看端界面捕获明示，
     * 不再吞成 null 让渲染器拿空上下文硬上（旧实现闪退路径之一）。
     * 唯一调用方 RemoteVideoView 已 runCatching 兜底。
     */
    fun remoteVideoEglContext(): org.webrtc.EglBase.Context? =
        ensureWebRtcFactory().eglBaseContext

    /**
     * ADM 录音/播放出错（非抛错回调转来）：共享方明示+回传
     * 发起方并结束麦克风会话；观看方只明示。旧实现无此回调，
     * ADM 默认回调在录音线程抛 RuntimeException 直接闪退。
     */
    private fun onWebRtcAudioError(message: String) {
        managerScope.launch {
            runCatching {
                val sharing = sessions.values.firstOrNull {
                    it.scope == ConsentScope.MIC_LIVE && !it.outgoing
                }
                if (sharing != null) {
                    diag(sharing, DiagStage.FAILED, DiagCode.WEBRTC_FAILED, message)
                    notice(L10n.tp((message), L10n.t("（已通知对方）")))
                    runCatching { sendSessionError(sharing, L10n.tp(L10n.t("对方"), (message))) }
                    stopSharing(sharing, L10n.t("麦克风出错"))
                    return@runCatching
                }
                val viewing = sessions.values.firstOrNull {
                    it.scope == ConsentScope.MIC_LIVE && it.outgoing
                }
                if (viewing != null) {
                    setOutgoingDiag(
                        viewing.key, DiagStage.FAILED,
                        DiagCode.WEBRTC_FAILED, message,
                    )
                    updateOutgoing(viewing.key) {
                        it.copy(detail = L10n.tp((message), L10n.t("（可停止后重新请求）")))
                    }
                }
            }
        }
    }

    private fun sessionKey(peerDeviceId: String, scope: ConsentScope): String =
        "$peerDeviceId|${scope.wireName}"

    /** 视频功能对应的档位分组；非视频功能返回 null。 */
    private fun videoQualityGroup(scope: ConsentScope): VideoQualityGroup? =
        when (scope) {
            ConsentScope.SCREEN_LIVE -> VideoQualityGroup.SCREEN
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK,
            ConsentScope.CALL_VIDEO,
            -> VideoQualityGroup.CAMERA
            else -> null
        }

    /**
     * 查看端有效档位（阶段44-2）：未付费恒流畅档（最低像素），
     * 不读持久化选择；付费后取本机持久化选择，未选过回默认档，
     * 之后可自由选择其它档位。未初始化/非视频回默认档。
     */
    fun videoQualityFor(scope: ConsentScope): VideoQualityTier {
        val group = videoQualityGroup(scope) ?: return VideoQualityTier.DEFAULT
        if (BillingFeatureSwitch.ENABLED &&
            appContext != null &&
            !paywallGate().hasEntitlement(scope)
        ) {
            return VideoQualityTier.SMOOTH
        }
        val ctx = appContext ?: return VideoQualityTier.DEFAULT
        return runCatching { VideoQualityStore(ctx).load(group) }
            .getOrDefault(VideoQualityTier.DEFAULT)
    }

    /**
     * 查看端切换清晰度：先持久化（下次会话沿用），再通知采集端
     * 即时生效——会话已建立时经加密会话消息 video.quality 发送，
     * 对方只改采集/编码参数不重协商；还在等待同意时请求载荷已
     * 发出改不了，授权到达后 startOutgoingSession 会补发当前
     * 档位。对方旧版本不认识该消息会忽略（保持请求时档位，
     * 下次会话按新档位请求）。
     */
    fun setVideoQuality(
        peerDeviceId: String,
        scope: ConsentScope,
        tier: VideoQualityTier,
    ) {
        val group = videoQualityGroup(scope) ?: return
        // 阶段44-2：未付费只能流畅档。高档点选不持久化、不通知
        // 对方（UI 层另引导付费页）；付费后默认档起自由选择。
        // 共享方源头还会按请求方权益再钳一次，改客户端绕不过。
        val effectiveTier = if (
            BillingFeatureSwitch.ENABLED &&
            appContext != null &&
            !paywallGate().hasEntitlement(scope)
        ) {
            VideoQualityTier.SMOOTH
        } else {
            tier
        }
        if (effectiveTier == tier) {
            appContext?.let { ctx ->
                runCatching { VideoQualityStore(ctx).save(group, tier) }
            }
        }
        @Suppress("NAME_SHADOWING")
        val tier = effectiveTier
        val session = sessions[sessionKey(peerDeviceId, scope)]
            ?.takeIf { it.outgoing } ?: return
        session.videoQuality = tier
        if (session.sessionKey == null) return
        managerScope.launch {
            runCatching {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "video.quality",
                        sessionKey = session.commandId,
                        text = tier.wireName,
                    ),
                    quiet = true,
                )
            }
        }
    }

    private fun context(): Context =
        checkNotNull(appContext) { L10n.t("InteropSessionManager 未初始化") }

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

    /**
     * 审计统一入口（对方操作痕迹）：每条带结果、内容标识与
     * 方向；[reportToPeer]=true 表示这是本机对对方做的动作，
     * 同步上报中继记到对方名下，对方在个人授权信息可查
     * （查看/保存/停止/拒绝等，会话结束/对方离线也查得到）。
     * 对方对本机的动作只记本机（对方客户端会自行上报）。
     */
    private fun audit(
        peerDeviceId: String,
        scope: ConsentScope,
        action: AuditAction,
        detail: String,
        result: String = "",
        contentRef: String = "",
        actor: String = "",
        reportToPeer: Boolean = false,
    ) {
        runCatching {
            val entry = AuditEntry(
                id = UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                peerDeviceId = peerDeviceId,
                scope = scope,
                action = action,
                detail = detail,
                result = AuditTrail.sanitizeResult(result, action, detail),
                contentRef = AuditTrail.sanitizeText(
                    contentRef, maxLen = 120, stripPath = true,
                ),
                actor = actor,
            )
            auditLog.append(entry)
            if (reportToPeer) PeerAuditReporter.report(entry)
        }
    }

    /** 内容标识清洗：只留文件名尾段、去控制字符、限长，不带路径/原图。 */
    private fun sanitizeContentIdentifier(raw: String): String =
        raw.substringAfterLast('/').substringAfterLast('\\')
            .map { if (it.isISOControl()) ' ' else it }
            .joinToString("").trim().take(80)
            .ifBlank { L10n.t("未命名内容") }

    private fun formatActionTime(ms: Long): String =
        java.text.SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA,
        ).format(java.util.Date(ms))

    /** 记录最近一次对方操作并刷新共享活动常驻通知。 */
    private fun recordPeerAction(text: String) {
        latestPeerActionText = text
        refreshSharingActivityNotification()
    }

    /**
     * 刷新共享活动常驻通知 + 数据传输前台服务（合规后台保障）：
     * 进行中共享逐条明示对方正在查看什么/你正在查看什么，
     * 最近操作（如对方保存了哪张照片）一并显示，锁屏只露
     * 通用版。非采集类共享与查看方接收数据由 dataSync
     * 前台服务承接切后台后的真实传输（须前台启动，后台
     * 启动被系统拒绝时降级普通通知，不保活作弊）；屏幕/
     * 摄像头/麦克风已有各自前台服务时只发同一条汇总通知。
     * 无进行中共享即停服务撤通知，不常驻。
     */
    private fun refreshSharingActivityNotification() {
        val ctx = appContext ?: return
        val active = sessions.values.filter { session ->
            if (session.stopped.get() || session.scope.isCall) {
                return@filter false
            }
            if (session.scope == ConsentScope.FILE_SEND ||
                session.scope == ConsentScope.VOICE_MESSAGE ||
                session.scope == ConsentScope.VAULT_SAVE
            ) {
                return@filter false
            }
            if (session.outgoing) {
                _state.value.outgoing[session.key]?.phase ==
                    OutgoingPhase.ACTIVE
            } else {
                session.approvedAtMs > 0L &&
                    !session.waitingForForeground
            }
        }.sortedBy { it.outgoing }
        if (active.isEmpty()) {
            latestPeerActionText = null
            InteropSharingForegroundService.stop(ctx)
            return
        }
        val lines = active.map { session ->
            if (session.outgoing) {
                L10n.tp(L10n.t("你正在查看"), (session.peerName), L10n.t("的")) +
                    scopeTitle(session.scope)
            } else if (session.sharingStarted) {
                L10n.tp((session.peerName), L10n.t("正在查看你的")) +
                    scopeTitle(session.scope) +
                    if (session.saveAllowed) {
                        L10n.t("（可保存，保存会提醒你）")
                    } else {
                        L10n.t("（只看不存）")
                    }
            } else {
                L10n.tp((session.peerName), L10n.t("已获准查看你的")) +
                    scopeTitle(session.scope) + L10n.t("，等待进入")
            }
        }.toMutableList()
        if (backgroundSinceMs > 0L) {
            lines += L10n.t("应用在后台：满6分钟自动关闭共享，") +
                L10n.t("超时需重新申请")
        }
        val needsDataSyncService = active.any { session ->
            session.outgoing || session.scope in setOf(
                ConsentScope.ALBUM_READ,
                ConsentScope.APPS_USAGE,
                ConsentScope.DEVICE_STATUS,
                ConsentScope.CLIPBOARD_SHARE,
                ConsentScope.LOCATION_SHARE,
            )
        }
        val includeLocation = active.any {
            !it.outgoing && it.scope == ConsentScope.LOCATION_SHARE
        }
        if (needsDataSyncService) {
            // 先发普通通知兜底，再由前台服务以同 ID 接管；
            // 服务启动被系统拒绝时通知仍在，不静默共享。
            CategoryNotifiers.showSharingActivity(
                ctx, lines, latestPeerActionText,
            )
            InteropSharingForegroundService.update(
                ctx, lines, latestPeerActionText, includeLocation,
            )
        } else {
            InteropSharingForegroundService.stop(ctx)
            CategoryNotifiers.showSharingActivity(
                ctx, lines, latestPeerActionText,
            )
        }
    }

    /**
     * 保存成功后经加密会话回告被查看方：只带功能（会话
     * scope）、内容标识（文件名/截屏时间）与保存时间，
     * 绝不带原图/缩略图。对方据此写本机审计、发系统通知
     * 并更新共享活动常驻通知；旧版本对方忽略未知 kind。
     * 会话已结束时发不出，本机审计仍在（边界见清单第60节）。
     */
    private fun notifyPeerContentSaved(
        peerDeviceId: String,
        scope: ConsentScope,
        identifier: String,
        savedAtMs: Long,
    ) {
        val session = sessions[sessionKey(peerDeviceId, scope)] ?: return
        managerScope.launch {
            runCatching {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "vault.saved",
                        sessionKey = session.commandId,
                        text = buildJsonObject {
                            put(
                                "identifier",
                                sanitizeContentIdentifier(identifier),
                            )
                            put("savedAtMs", savedAtMs)
                        }.toString(),
                    ),
                    quiet = true,
                )
            }
        }
    }

    // ---------------------------------------------------------------- 诊断

    private fun setOutgoingDiag(
        key: String,
        stage: DiagStage,
        code: String = "",
        detail: String = "",
    ) {
        updateOutgoing(key) {
            it.copy(
                diagnostics = SessionDiagnostics(
                    stage = stage, code = code, detail = detail,
                ),
            )
        }
    }

    private fun setSharingDiag(
        session: Session,
        stage: DiagStage,
        code: String = "",
        detail: String = "",
    ) {
        _state.update { state ->
            state.copy(
                sharing = state.sharing.map { item ->
                    if (item.peerDeviceId == session.peerDeviceId &&
                        item.scope == session.scope
                    ) {
                        item.copy(
                            diagnostics = SessionDiagnostics(
                                stage = stage, code = code, detail = detail,
                            ),
                        )
                    } else {
                        item
                    }
                },
            )
        }
    }

    /** 按会话方向写诊断：发起方进 outgoing 卡片，共享方进常驻条。 */
    private fun diag(
        session: Session,
        stage: DiagStage,
        code: String = "",
        detail: String = "",
    ) {
        if (session.outgoing) {
            setOutgoingDiag(session.key, stage, code, detail)
        } else {
            setSharingDiag(session, stage, code, detail)
        }
    }

    /** 宿主（主壳/任意界面）调用：登录后启用轮询拉取请求，游客/退出停用。 */
    fun start(context: Context, loggedIn: Boolean) {
        appContext = context.applicationContext
        // 对方操作痕迹上报器（离线队列补发在上报/拉取时触发）。
        PeerAuditReporter.init(context.applicationContext)
        // 崩溃日志兜底安装（AppClass 已装则幂等无副作用）。
        runCatching { CrashLog.install(context.applicationContext) }
        installClipboardForegroundObserver()
        installAppLifecycleObserver()
        // 读回对方授权镜像，重启后已授权图标仍亮粉红（仅显示，见 peerStanding）。
        if (_state.value.peerStanding.isEmpty()) {
            _state.update { it.copy(peerStanding = loadPeerStanding()) }
        }
        if (!loggedIn) {
            enabled = false
            pollJob?.cancel()
            pollJob = null
            presenceJob?.cancel()
            presenceJob = null
            presenceClient?.disconnect()
            presenceClient = null
            peerIdentityCache.clear()
            backgroundAutoStopJob?.cancel()
            backgroundAutoStopJob = null
            backgroundSinceMs = 0L
            latestPeerActionText = null
            InteropSharingForegroundService.stop(context.applicationContext)
            return
        }
        if (enabled && pollJob?.isActive == true) return
        enabled = true
        // 任务 E 预连接：登录即建 presence 长连接等直推，并预热
        // 群成员/好友身份公钥缓存，对方申请到达时验签不用再
        // 串行查群组列表+逐群成员。失败静默，轮询兜底照常。
        ensurePresenceSignaling()
        managerScope.launch {
            runCatching { warmPeerIdentityCache(force = true) }
        }
        pollJob?.cancel()
        pollJob = managerScope.launch {
            var consecutiveFailures = 0
            while (enabled) {
                // 429 冷却期整轮停轮（不发请求）：旧实现被限速
                // 后仍按 1~4s 节拍打 relay，限速被自己续命、
                // 同 IP 登录也跟着 429。冷却剩余逐轮复查，
                // 最长单次睡 60s 以便停用/恢复及时生效。
                val rateLimitWaitMs = BillingHttp.rateLimitWaitMs()
                if (rateLimitWaitMs > 0L) {
                    delay(rateLimitWaitMs.coerceAtMost(60_000L))
                    continue
                }
                // 固定节拍：间隔从本轮开始算，不再是本轮串行
                // 请求耗时 + 间隔（旧实现一轮慢请求能把实际
                // 轮询周期拖到十几秒，弹窗跟着迟到）。
                val roundStartedMs = System.currentTimeMillis()
                val roundOk = runCatching { pollOnce() }
                    .getOrDefault(false)
                if (roundOk) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures += 1
                }
                val busy = sessions.isNotEmpty() ||
                    _state.value.incoming != null
                val intervalMs = when {
                    // 失败退避优先于忙碌节拍：服务器异常时
                    // 1s 一轮只会加重风暴，成功一轮即恢复。
                    !roundOk -> SpeedPolicy.pollFailureDelayMs(
                        consecutiveFailures,
                    )
                    busy -> SpeedPolicy.POLL_ACTIVE_MS
                    presenceClient?.isOpen == true ->
                        SpeedPolicy.POLL_IDLE_MS
                    else -> SpeedPolicy.POLL_IDLE_NO_WS_MS
                }
                val elapsedMs = System.currentTimeMillis() - roundStartedMs
                delay((intervalMs - elapsedMs).coerceAtLeast(200L))
            }
        }
    }

    /**
     * 建/保 presence 长连接。断开后信令客户端自身退避重连
     * （令牌 7 天有效）；这里再兜底一层：连接不在打开/连接中
     * 时隔一小会用新令牌重建，防令牌失效后永远连不上。
     */
    private fun ensurePresenceSignaling() {
        if (!enabled || !ServerConfig.isConfigured) return
        if (presenceJob?.isActive == true) return
        presenceJob = managerScope.launch {
            var notOpenSinceMs = 0L
            while (enabled) {
                val client = presenceClient
                if (client?.isOpen == true) {
                    notOpenSinceMs = 0L
                } else if (notOpenSinceMs == 0L) {
                    notOpenSinceMs = System.currentTimeMillis()
                }
                // 长时间连不上多半是令牌失效后客户端拿旧令牌
                // 反复退避重连：45 秒未打开就换新令牌重建连接，
                // 不让直推通道悄悄死掉只剩轮询。
                val stale = client != null && !client.isOpen &&
                    notOpenSinceMs > 0L &&
                    System.currentTimeMillis() - notOpenSinceMs > 45_000L
                if (client == null || stale ||
                    (!client.isOpen && !client.isConnecting)
                ) {
                    runCatching {
                        if (stale) {
                            client?.disconnect()
                            presenceClient = null
                            notOpenSinceMs = System.currentTimeMillis()
                        }
                        val token = ensureToken(forceRefresh = stale)
                        val myId = identityStore.deviceId()
                        val fresh = presenceClient ?: RelaySignalingClient(
                            ServerConfig.webSocketBaseUrl(),
                        ).also { presenceClient = it }
                        fresh.setListener(PresenceSignalingListener())
                        fresh.connect(
                            roomId = "presence-" + myId,
                            deviceId = myId,
                            authToken = token,
                        )
                    }
                }
                delay(5_000L)
            }
        }
    }

    /** presence 连接只收 wake.command 直推，不处理会话信令。 */
    private class PresenceSignalingListener :
        app.paralino.android.interop.signaling.InteropSignalingClient.Listener {
        override fun onConnected() = Unit
        override fun onDisconnected(reason: String?) = Unit
        override fun onMessage(envelope: SignalingEnvelope) = Unit
        override fun onError(error: Throwable) = Unit
        override fun onWakeCommand(
            commandId: String,
            typeHint: String?,
            commandJson: String?,
            grantPayload: String?,
            peerStopPayload: String?,
            receiptStatus: String?,
        ) {
            handleWakePush(
                commandId, commandJson, grantPayload,
                peerStopPayload, receiptStatus,
            )
        }
    }

    /**
     * wake.command 直推统一入口（presence 与对方信令连接共用）。
     * 带完整命令直接验签处理（零额外往返）；带 grant/stop
     * 直接处理；只带回执状态或旧版只有提示时立刻拉取，
     * 不等下一轮轮询。拉取只拉命令+查未决状态，不跑整轮
     * pollOnce 的邮箱/过期检查，弹窗路径不被无关往返拖住。
     */
    private fun handleWakePush(
        commandId: String,
        commandJson: String?,
        grantPayload: String?,
        peerStopPayload: String?,
        receiptStatus: String?,
    ) {
        if (!enabled) return
        managerScope.launch {
            runCatching {
                when {
                    !commandJson.isNullOrBlank() -> {
                        val obj = json.parseToJsonElement(commandJson)
                            as? JsonObject
                        if (obj != null) {
                            if (processedCommandIds.add(commandId)) {
                                runCatching { handleIncomingCommand(obj) }
                                    .onFailure {
                                        processedCommandIds.remove(commandId)
                                    }
                            }
                        } else {
                            fetchIncomingCommands()
                        }
                    }
                    !grantPayload.isNullOrBlank() -> {
                        val session = sessions.values.firstOrNull {
                            it.outgoing && it.commandId == commandId
                        }
                        if (session != null) {
                            handleGrant(
                                session.peerDeviceId, grantPayload,
                                viaMailbox = true,
                            )
                        } else {
                            checkOutgoingTimeouts()
                        }
                    }
                    !peerStopPayload.isNullOrBlank() -> {
                        val session = sessions.values.firstOrNull {
                            it.commandId == commandId
                        }
                        if (session != null) {
                            handleRemoteStop(
                                session.peerDeviceId, peerStopPayload,
                            )
                        }
                    }
                    else -> coroutineScope {
                        val incoming = async {
                            runCatching { fetchIncomingCommands() }
                        }
                        val outgoing = async {
                            runCatching { checkOutgoingTimeouts() }
                        }
                        incoming.await()
                        outgoing.await()
                    }
                }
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
        // relayGet 全是命令轮询（拉入站/查状态/取邮箱）：
        // 标记 background，429 冷却期内本地拦截不发网络。
        ensureToken()
        return try {
            http().getJson(path, background = true)
        } catch (error: BillingApiException) {
            if (error.httpCode != 401) throw error
            ensureToken(forceRefresh = true)
            http().getJson(path, background = true)
        }
    }

    /**
     * 查对方登记公钥 + 显示名（验签依据，不信消息自带公钥）。
     * 先查共同群组成员；不在同群时查好友列表（好友账号的已证明
     * 设备含各设备公钥，仅已确认好友下发）——好友直接申请共享
     * 不必先建群组。两边都没有则公钥为 null，上层明示无法核实
     * 身份、绝不弹窗/不开始会话。
     */
    private suspend fun peerIdentity(peerDeviceId: String): Pair<String, String?> {
        // 任务 E：60 秒短缓存命中直接返回，申请/弹窗验签零往返。
        // 阶段46-B 陈旧可用：新鲜期过后 10 分钟内先用旧公钥、
        // 后台刷新。旧实现预热只在登录/进面板时跑，应用开着
        // 超过 60 秒后每一次申请/弹窗都要现查身份（群组列表
        // +逐群成员两轮往返），这是预期 0.3-1.5 秒之外最常见
        // 的额外等待。安全口径见 SpeedPolicy 陈旧窗口注释：
        // relay 发起门禁与本机授权判定都不靠这份缓存放行。
        val cached = peerIdentityCache[peerDeviceId]
        if (cached != null) {
            val ageMs = System.currentTimeMillis() - cached.cachedAtMs
            if (ageMs < SpeedPolicy.IDENTITY_CACHE_TTL_MS) {
                return cached.name to cached.publicKey
            }
            if (SpeedPolicy.shouldUseStaleIdentity(ageMs)) {
                refreshPeerIdentityAsync(peerDeviceId)
                return cached.name to cached.publicKey
            }
        }
        val resolved = resolvePeerIdentity(peerDeviceId)
        if (!resolved.publicKey.isNullOrBlank()) {
            peerIdentityCache[peerDeviceId] = CachedPeerIdentity(
                name = resolved.name,
                publicKey = resolved.publicKey,
                memberDeviceIds = resolved.memberDeviceIds,
                cachedAtMs = System.currentTimeMillis(),
                encPublicKey = resolved.encPublicKey,
            )
            // 只缓存这一台设备的公钥：同账号其它设备各有自己的
            // 公钥，拿代表设备公钥冒充会验签失败（预热时按台填）。
        }
        return resolved.name to resolved.publicKey
    }

    /** 陈旧缓存后台刷新（同对方只跑一条，失败保留旧缓存）。 */
    private fun refreshPeerIdentityAsync(peerDeviceId: String) {
        if (!identityRefreshing.add(peerDeviceId)) return
        managerScope.launch {
            try {
                val resolved = resolvePeerIdentity(peerDeviceId)
                if (!resolved.publicKey.isNullOrBlank()) {
                    peerIdentityCache[peerDeviceId] = CachedPeerIdentity(
                        name = resolved.name,
                        publicKey = resolved.publicKey,
                        memberDeviceIds = resolved.memberDeviceIds,
                        cachedAtMs = System.currentTimeMillis(),
                        encPublicKey = resolved.encPublicKey,
                    )
                }
            } catch (error: Throwable) {
                // 刷新失败不影响已返回的陈旧公钥，下次再试。
            } finally {
                identityRefreshing.remove(peerDeviceId)
            }
        }
    }

    /**
     * 并行查身份（任务 E）：旧实现先串行查群组列表、再逐群
     * 串行查成员、最后才查好友，群多时申请/弹窗前要等
     * N+2 次隧道往返。现在群组与好友同时查、各群成员同时查，
     * 总耗时约等于最慢的一次往返。命中口径不变：群成员优先，
     * 按 deviceIds 命中合并成员，验签用实际设备公钥。
     */
    private suspend fun resolvePeerIdentity(
        peerDeviceId: String,
    ): PeerIdentityInfo = coroutineScope {
        val client = groupClient
        val groupsDeferred = async {
            (client.listGroups() as? GroupResult.Success)?.data
        }
        val friendDeferred = async { friendPeerOfDevice(peerDeviceId) }
        val groups = groupsDeferred.await()
        if (groups != null) {
            val memberLists = groups.map { group ->
                async {
                    (client.members(group.groupId)
                        as? GroupResult.Success)?.data
                }
            }.map { it.await() }
            for (members in memberLists) {
                val member = members?.firstOrNull {
                    it.deviceId == peerDeviceId || peerDeviceId in it.deviceIds
                } ?: continue
                val exactKey = member.devicePublicKeys[peerDeviceId]
                    ?: member.publicKeyBase64
                val exactEncKey = member.deviceEncPublicKeys[peerDeviceId]
                    ?: member.encPublicKeyBase64
                return@coroutineScope PeerIdentityInfo(
                    member.displayName ?: L10n.t("家人"),
                    exactKey,
                    member.deviceIds.toSet() + member.deviceId,
                    exactEncKey,
                )
            }
        }
        val friend = friendDeferred.await()
        if (friend != null) {
            val exactDevice = friend.devices
                .firstOrNull { it.deviceId == peerDeviceId }
            val exactKey = exactDevice?.publicKeyBase64
                ?: friend.publicKeyBase64
            val exactEncKey = exactDevice?.encPublicKeyBase64
                ?: friend.encPublicKeyBase64
            return@coroutineScope PeerIdentityInfo(
                friend.displayTitle,
                exactKey,
                friend.devices.map { it.deviceId }.toSet() +
                    setOfNotNull(friend.deviceId, peerDeviceId),
                exactEncKey,
            )
        }
        PeerIdentityInfo(L10n.t("家人"), null, setOf(peerDeviceId), null)
    }

    /** 对方身份解析结果（显示名/签名公钥/同账号设备/加密公钥）。 */
    private data class PeerIdentityInfo(
        val name: String,
        val publicKey: String?,
        val memberDeviceIds: Set<String>,
        val encPublicKey: String?,
    )

    /**
     * 对方加密公钥（第71阶段）：缓存优先，缺失现查。查不到
     * 返回 null，调用方走明文兼容（旧版对方），不阻断互通。
     */
    private suspend fun peerEncPublicKey(peerDeviceId: String): String? {
        peerIdentityCache[peerDeviceId]?.encPublicKey
            ?.takeIf { it.isNotBlank() }?.let { return it }
        val resolved = runCatching { resolvePeerIdentity(peerDeviceId) }
            .getOrNull() ?: return null
        if (!resolved.publicKey.isNullOrBlank()) {
            peerIdentityCache[peerDeviceId] = CachedPeerIdentity(
                name = resolved.name,
                publicKey = resolved.publicKey,
                memberDeviceIds = resolved.memberDeviceIds,
                cachedAtMs = System.currentTimeMillis(),
                encPublicKey = resolved.encPublicKey,
            )
        }
        return resolved.encPublicKey?.takeIf { it.isNotBlank() }
    }

    /**
     * 把互通载荷（请求理由/grant/stop）加密给对方设备：第71
     * 阶段前这些是签名明文经 relay 转发，服务器能看到理由与
     * 票据。对方有加密公钥就发 E2E 信封，没有才明文兼容。
     */
    private suspend fun encryptForPeer(
        peerDeviceId: String,
        plainJson: String,
        context: String,
    ): String {
        val encKey = peerEncPublicKey(peerDeviceId) ?: return plainJson
        return runCatching {
            E2eEnvelope.encrypt(
                plain = plainJson.toByteArray(Charsets.UTF_8),
                recipients = listOf(
                    E2eEnvelope.Recipient(peerDeviceId, encKey),
                ),
                context = context,
            )
        }.getOrDefault(plainJson)
    }

    /**
     * 解对方发来的载荷：是 E2E 信封就本机解密（ctx 前缀必须
     * 匹配用途），不是信封按旧明文 JSON 原样返回；解密失败
     * 返回 null，调用方按解析失败处理，绝不猜测内容。
     */
    private fun decryptFromPeer(
        payload: String,
        contextPrefix: String,
    ): String? {
        if (!E2eEnvelope.isEnvelope(payload)) return payload
        val context = runCatching {
            val root = json.parseToJsonElement(
                String(
                    Base64.decode(payload, Base64.NO_WRAP),
                    Charsets.UTF_8,
                ),
            ) as? kotlinx.serialization.json.JsonObject
            (root?.get("ctx")
                as? kotlinx.serialization.json.JsonPrimitive)
                ?.content
        }.getOrNull() ?: return null
        if (!context.startsWith(contextPrefix)) return null
        val plain = runCatching {
            E2eEnvelope.decrypt(
                envelopeBase64 = payload,
                context = context,
                myDeviceId = identityStore.deviceId(),
                myPrivateKey = DeviceEncryptionKey(context())
                    .privateKey(),
            )
        }.getOrNull() ?: return null
        return String(plain, Charsets.UTF_8)
    }

    /**
     * 预热身份缓存（任务 E）：登录/进面板时把群成员与好友的
     * 设备公钥并行拉一遍填缓存，对方申请直推到达时验签弹窗
     * 不再等身份查询。只填正结果，失败静默，过期自动重查。
     */
    private suspend fun warmPeerIdentityCache(force: Boolean = false) {
        if (!enabled || !ServerConfig.isConfigured) return
        // 节流：回前台/进面板频繁触发时不重复拉群组+好友；
        // 陈旧可用窗口兜底，预热只是把缓存提前刷新鲜。
        val warmNowMs = System.currentTimeMillis()
        if (!force &&
            warmNowMs - lastIdentityWarmAtMs <
            SpeedPolicy.IDENTITY_WARM_MIN_INTERVAL_MS
        ) {
            return
        }
        lastIdentityWarmAtMs = warmNowMs
        val client = groupClient
        val now = System.currentTimeMillis()
        coroutineScope {
            val groupsDeferred = async {
                (client.listGroups() as? GroupResult.Success)?.data
            }
            val friendsDeferred = async {
                runCatching {
                    ServerConfig.friendClient(context()).list()
                }.getOrNull() as? FriendResult.Success
            }
            val groups = groupsDeferred.await().orEmpty()
            val memberLists = groups.map { group ->
                async {
                    (client.members(group.groupId)
                        as? GroupResult.Success)?.data
                }
            }.map { it.await() }
            for (members in memberLists) {
                for (member in members.orEmpty()) {
                    val ids = member.deviceIds.toSet() + member.deviceId
                    for (deviceId in ids) {
                        val key = member.devicePublicKeys[deviceId]
                            ?: member.publicKeyBase64
                        if (!key.isNullOrBlank()) {
                            peerIdentityCache[deviceId] = CachedPeerIdentity(
                                name = member.displayName ?: L10n.t("家人"),
                                publicKey = key,
                                memberDeviceIds = ids,
                                cachedAtMs = now,
                                encPublicKey = member
                                    .deviceEncPublicKeys[deviceId]
                                    ?: member.encPublicKeyBase64,
                            )
                        }
                    }
                }
            }
            val friends = friendsDeferred.await()?.data?.friends.orEmpty()
            for (friend in friends) {
                val ids = friend.devices.map { it.deviceId }.toSet() +
                    setOfNotNull(friend.deviceId)
                for (device in friend.devices) {
                    val key = device.publicKeyBase64
                        ?: friend.publicKeyBase64
                    if (!key.isNullOrBlank()) {
                        peerIdentityCache[device.deviceId] =
                            CachedPeerIdentity(
                                name = friend.displayTitle,
                                publicKey = key,
                                memberDeviceIds = ids,
                                cachedAtMs = now,
                                encPublicKey = device.encPublicKeyBase64
                                    ?: friend.encPublicKeyBase64,
                            )
                    }
                }
            }
        }
    }

    /** 好友列表里拥有该设备的已确认好友；查不到/未登录/失败为 null。 */
    private suspend fun friendPeerOfDevice(peerDeviceId: String): FriendPeer? {
        val result = runCatching {
            ServerConfig.friendClient(context()).list()
        }.getOrNull() as? FriendResult.Success ?: return null
        return result.data.friends.firstOrNull { friend ->
            friend.deviceId == peerDeviceId ||
                friend.devices.any { it.deviceId == peerDeviceId }
        }
    }

    /** 对方同账号全部 deviceIds（群成员或好友，代表+旧设备），grant issuer 对齐校验用。 */
    private suspend fun peerMemberDeviceIds(peerDeviceId: String): Set<String> {
        // 与 peerIdentity 同口径：新鲜或陈旧窗口内直接用缓存，
        // grant 到达不等成员列表往返；陈旧时后台刷新。
        val cached = peerIdentityCache[peerDeviceId]
        if (cached != null) {
            val ageMs = System.currentTimeMillis() - cached.cachedAtMs
            if (ageMs < SpeedPolicy.IDENTITY_CACHE_STALE_MS) {
                if (SpeedPolicy.shouldUseStaleIdentity(ageMs)) {
                    refreshPeerIdentityAsync(peerDeviceId)
                }
                return cached.memberDeviceIds
            }
        }
        return resolvePeerIdentity(peerDeviceId).memberDeviceIds
    }

    private fun myDisplayName(): String {
        val session = runCatching { AccountSessionStore(context()).load() }.getOrNull()
        return session?.maskedIdentifier?.takeIf { it.isNotBlank() } ?: L10n.t("家人")
    }

    private fun entitlementStore(): EntitlementStore = EntitlementStore(
        context(),
        EntitlementTokenCodec(ParasodiumEntitlementVerifier(ParasodiumAndroid())),
    )

    private fun paywallGate(): PaywallGate =
        PaywallGate(entitlementProvider = { entitlementStore().loadEntitlementOrNull() })

    /**
     * 完整功能是否已开通（阶段44-2）：开关关恒 true；开关开按
     * 本机验签权益是否覆盖全部权益项判定（相册全量/自由选档/
     * 完整截屏/麦克风）。面板锁、入口小卡、相册与清晰度分档共用。
     */
    fun paidFeaturesUnlocked(): Boolean {
        if (!BillingFeatureSwitch.ENABLED) return true
        if (appContext == null) return false
        return paywallGate().isFullyUnlocked()
    }

    // ---------------------------------------------------------------- 信令

    private suspend fun ensureSignaling(
        peerDeviceId: String,
        forceReconnect: Boolean = false,
    ): RelaySignalingClient {
        val existing = signalingByPeer[peerDeviceId]
        // 已连接或正在连接就不重连：旧实现每次发送前若 connected
        // 标记不在就 disconnect+重连，把刚建好的连接反复打断，
        // grant 后紧跟的数据消息在重连窗口里被 relay 判
        // peer not in room 或直接丢失。
        // 例外 forceReconnect：grant 经邮箱到达说明 WS 路没通
        // （僵尸连接/错房/旧令牌），必须断开用新令牌重进正确房间，
        // 否则 ready/数据继续发进死房间。
        if (existing != null && (existing.isOpen || existing.isConnecting)) {
            if (!forceReconnect) return existing
            existing.disconnect()
        }
        val token = ensureToken()
        val client = existing ?: RelaySignalingClient(
            ServerConfig.webSocketBaseUrl(),
        ).also { signalingByPeer[peerDeviceId] = it }
        client.setListener(RelaySignalingClientListener(peerDeviceId))
        val myId = identityStore.deviceId()
        client.connect(
            roomId = InteropSessionCrypto.roomId(myId, peerDeviceId),
            deviceId = myId,
            authToken = token,
        )
        return client
    }

    /**
     * 阶段 F 预连接：选成员进面板时调用，提前刷新设备令牌并建 WS 长连接，
     * 点功能发请求时 grant/数据可直达，省掉建连等待。失败静默（正式
     * 发送时还会重试并快速失败提示），不弹同意、不产生任何授权。
     */
    fun prewarm(peerDeviceId: String) {
        if (!enabled || peerDeviceId.isBlank()) return
        ensurePresenceSignaling()
        // 阶段46-B：进面板顺带把全部群成员/好友身份刷新鲜
        // （节流内跳过），对方回申请时弹窗验签零往返。
        managerScope.launch {
            runCatching { warmPeerIdentityCache() }
        }
        managerScope.launch {
            // 任务 E：进面板/选人即并行预连接信令 + 预热对方
            // 身份公钥，点功能发起时两样都已就绪，不串行等待。
            coroutineScope {
                val signaling = async {
                    runCatching { ensureSignaling(peerDeviceId) }
                }
                val identity = async {
                    runCatching { peerIdentity(peerDeviceId) }
                }
                signaling.await()
                identity.await()
            }
        }
    }

    /** 信令断开且仍有会话时自动重连（旧实现断了就永远断着）。 */
    private fun scheduleReconnect(peerDeviceId: String) {
        if (!enabled) return
        if (sessions.values.none { it.peerDeviceId == peerDeviceId }) return
        reconnectJobs[peerDeviceId]?.cancel()
        val attempt = reconnectAttempts.getOrDefault(peerDeviceId, 0)
        reconnectAttempts[peerDeviceId] = attempt + 1
        reconnectJobs[peerDeviceId] = managerScope.launch {
            // 阶段 F：指数退避+抖动（信令客户端自身也会重连，这里兜底刷新令牌）。
            delay(
                SpeedPolicy.reconnectDelayMs(
                    attempt, jitterMs = (0L..400L).random(),
                ),
            )
            if (enabled &&
                sessions.values.any { it.peerDeviceId == peerDeviceId }
            ) {
                runCatching { ensureSignaling(peerDeviceId) }
            }
        }
    }

    private class RelaySignalingClientListener(
        private val peerDeviceId: String,
    ) : app.paralino.android.interop.signaling.InteropSignalingClient.Listener {
        override fun onConnected() {
            connectedPeers.add(peerDeviceId)
            reconnectAttempts.remove(peerDeviceId)
        }

        override fun onDisconnected(reason: String?) {
            connectedPeers.remove(peerDeviceId)
            scheduleReconnect(peerDeviceId)
        }

        override fun onMessage(envelope: SignalingEnvelope) {
            // 同一对方的消息串行处理：旧实现每条消息各起协程并发，
            // grant 与紧随其后的 album.index/location 谁先跑完看
            // 调度，数据先跑时会话密钥还没派生，被静默丢弃且
            // 一次性数据永不重发。
            val mutex = signalingMutexes.getOrPut(peerDeviceId) { Mutex() }
            managerScope.launch {
                mutex.withLock {
                    runCatching { handleSignaling(peerDeviceId, envelope) }
                        .onFailure { error ->
                            sessions.values
                                .filter { it.peerDeviceId == peerDeviceId }
                                .forEach { session ->
                                    diag(
                                        session, DiagStage.FAILED,
                                        DiagCode.PARSE_FAILED,
                                        L10n.tp(L10n.t("信令处理出错："), (error.message ?: L10n.t("未知错误"))),
                                    )
                                }
                        }
                }
            }
        }

        override fun onError(error: Throwable) {
            // peer not in room：对方信令不在房间，这条消息 relay
            // 没送达。旧实现静默吞掉；现在写进诊断并触发重连，
            // 一次性数据靠 ready/ack 重发兜底。
            val message = error.message ?: ""
            if (message.contains("peer not in room")) {
                sessions.values
                    .filter { it.peerDeviceId == peerDeviceId }
                    .forEach { session ->
                        diag(
                            session, DiagStage.FAILED,
                            DiagCode.PEER_NOT_IN_ROOM,
                            L10n.t("对方信令连接不在房间，消息未送达，正在重连等待对方上线"),
                        )
                    }
                scheduleReconnect(peerDeviceId)
            }
        }

        override fun onWakeCommand(
            commandId: String,
            typeHint: String?,
            commandJson: String?,
            grantPayload: String?,
            peerStopPayload: String?,
            receiptStatus: String?,
        ) {
            handleWakePush(
                commandId, commandJson, grantPayload,
                peerStopPayload, receiptStatus,
            )
        }
    }

    private suspend fun sendSignaling(peerDeviceId: String, type: String, payload: String): Boolean {
        val client = ensureSignaling(peerDeviceId)
        // 等套接字真正打开再发（连接中排队的消息建连失败会静默丢）。
        var waited = 0L
        while (!client.isOpen && waited < SpeedPolicy.WS_OPEN_WAIT_MS) {
            delay(50)
            waited += 50
        }
        if (!client.isOpen) return false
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
     *
     * 一次同意全功能：请求一律申请保存（[saveRequested] 入参保留兼容，
     * 实际恒为 true），对方弹窗明示「一次同意全部功能+保存」后点同意，
     * 即同时获得全部功能与保存权限，不再逐项申请/逐项同意。对方在设置里
     * 关掉保存后，常设判定按只看不存执行（票据 saveAllowed 取交集），
     * 申请保存不等于强行保存。
     */
    /**
     * 好友语音/视频通话拨打入口（好友列表按钮）：复用互通
     * 请求/同意/信令全链路——命令经 relay 送达对方响铃弹窗，
     * 对方亲手点接听才签发票据建立 WebRTC 双向音视频；
     * 长期授权不自动接听，接听不开通长期授权/互惠授权，
     * 不申请保存。系统录音（视频另加摄像头）权限须拨打前
     * 已授予（界面先申请），缺失在此明示不发出请求，
     * 不让对方接听后才发现本机没权限。
     */
    fun startCall(peerDeviceId: String, peerName: String, video: Boolean) {
        val scope = CallPolicy.scopeFor(video)
        if (callConflictSession() != null) {
            notice(L10n.t("正在通话或摄像头/麦克风共享中，先挂断/停止后再拨打"))
            return
        }
        if (!hasPermission(Manifest.permission.RECORD_AUDIO) ||
            (video && !hasPermission(Manifest.permission.CAMERA))
        ) {
            notice(
                if (video) {
                    L10n.t("请先允许麦克风和摄像头权限再拨打视频通话")
                } else {
                    L10n.t("请先允许麦克风权限再拨打语音通话")
                },
            )
            return
        }
        sendRequest(
            peerDeviceId = peerDeviceId,
            peerName = peerName,
            scope = scope,
            reason = if (video) L10n.t("视频通话") else L10n.t("语音通话"),
            saveRequested = false,
            reciprocalConsent = false,
        )
    }

    /**
     * 与通话冲突的既有会话：已有通话（拨打中/通话中/来电
     * 未处理）或摄像头/麦克风共享占用同一前台服务与采集
     * 设备时，新通话一律忙线/拦截，不双开采集。
     */
    private fun callConflictSession(exceptCommandId: String? = null): Session? =
        sessions.values.firstOrNull { session ->
            session.commandId != exceptCommandId &&
                !session.stopped.get() &&
                (session.scope.isCall ||
                    session.scope == ConsentScope.CAMERA_FRONT ||
                    session.scope == ConsentScope.CAMERA_BACK ||
                    session.scope == ConsentScope.MIC_LIVE) &&
                // 已结束的发起会话（拒绝/过期/停止）不算占用。
                (!session.outgoing ||
                    _state.value.outgoing[session.key]?.phase in
                    setOf(OutgoingPhase.WAITING, OutgoingPhase.ACTIVE))
        }

    fun sendRequest(
        peerDeviceId: String,
        peerName: String,
        scope: ConsentScope,
        reason: String,
        saveRequested: Boolean,
        reciprocalConsent: Boolean = true,
    ) {
        managerScope.launch {
            try {
                sendRequestInternal(
                    peerDeviceId,
                    peerName,
                    scope,
                    reason,
                    // 通话不保存、不互惠：入参一律钳制，
                    // 防调用方误传把通话变成保存/授权申请。
                    saveRequested = if (scope.isCall) false else true,
                    reciprocalConsent =
                        if (scope.isCall) false else reciprocalConsent,
                )
            } catch (error: Throwable) {
                val key = sessionKey(peerDeviceId, scope)
                // 任务 B 送达诊断：发送失败明示卡在哪一步，不再只剩
                // 英文/笼统报错让用户以为对方手机没反应。
                val detail = sendFailureDetail(error)
                updateOutgoing(key) {
                    it.copy(phase = OutgoingPhase.FAILED, detail = detail)
                }
                audit(peerDeviceId, scope, AuditAction.REJECTED, L10n.tp(L10n.t("请求发送失败："), (detail)))
            }
        }
    }

    private suspend fun sendRequestInternal(
        peerDeviceId: String,
        peerName: String,
        scope: ConsentScope,
        reason: String,
        saveRequested: Boolean,
        reciprocalConsent: Boolean = true,
    ) {
        val sendStartedMs = System.currentTimeMillis()
        check(ServerConfig.isConfigured) { L10n.t("服务器地址还没配置好，暂时不能发起互通") }
        // 阶段44-2 硬门禁只有麦克风：未付费发起麦克风先拦下进
        // 付费页、不打扰对方；相册/摄像头/屏幕/截屏照常发起，
        // 只受分档限制。同意流程不变（付费≠对方同意）。
        if (BillingFeatureSwitch.ENABLED) {
            when (val decision = paywallGate().check(scope)) {
                is PaywallDecision.Allowed -> Unit
                is PaywallDecision.NeedsPayment ->
                    throw IllegalStateException(L10n.tp("「", (scopeTitle(scope)), L10n.t("」是付费功能，解锁后才能发起")))
                is PaywallDecision.Expired ->
                    throw IllegalStateException(L10n.t("付费权益已过期，续费后才能发起"))
                is PaywallDecision.Revoked ->
                    throw IllegalStateException(L10n.t("付费权益已被撤销，不能发起"))
            }
        }
        val myId = identityStore.deviceId()
        require(peerDeviceId != myId) { L10n.t("不能向自己发起互通") }
        // 同项已有等待/查看中会话：不覆盖、不重复申请。旧实现直接
        // sessions[key]=新会话，旧会话的 grant/stop/异步收尾会串到
        // 新会话上（显示拒绝、grant 被丢弃的竞态来源之一）。
        // 进入功能项时界面据此直接进查看页，授权持续有效。
        val existingKey = sessionKey(peerDeviceId, scope)
        val existing = sessions[existingKey]
        if (existing != null && existing.outgoing) {
            val phase = _state.value.outgoing[existingKey]?.phase
            if (phase == OutgoingPhase.WAITING || phase == OutgoingPhase.ACTIVE) {
                return
            }
        }
        // 任务 E 并行：身份查询与信令预连接同时跑，本地组包/
        // 签名不等它们；旧实现身份串行查完、组包、再连信令、
        // 最后才 POST 命令，每一步都等隧道往返。
        val identityStartedMs = System.currentTimeMillis()
        val identityDeferred = managerScope.async {
            runCatching { peerIdentity(peerDeviceId) }
                .getOrDefault(L10n.t("家人") to null)
        }
        managerScope.launch {
            runCatching { ensureSignaling(peerDeviceId) }
        }
        val now = System.currentTimeMillis()
        val request = ConsentRequest(
            id = UUID.randomUUID().toString(),
            fromDeviceId = myId,
            toDeviceId = peerDeviceId,
            scope = scope,
            reason = reason.ifBlank { L10n.t("查看一下") },
            requestedAt = now,
            // 通话响铃 60 秒未接听按未接听结束，不挂 5 分钟。
            expiresAt = now + if (scope.isCall) {
                CallPolicy.RING_TIMEOUT_MS
            } else {
                REQUEST_TTL_MS
            },
            saveRequested = saveRequested,
        )
        val ephemeral = InteropSessionCrypto.generateEphemeralKeyPair()
        val videoQuality = videoQualityFor(scope)
        val unsigned = RequestPayload(
            request = request,
            requesterName = myDisplayName(),
            ephemeralPublicKey = InteropSessionCrypto.encodePublicKey(ephemeral.public),
            videoQuality = if (videoQualityGroup(scope) != null) {
                videoQuality.wireName
            } else {
                ""
            },
            reciprocalConsent = reciprocalConsent,
        )
        val payload = unsigned.copy(
            signatureBase64 = identityStore.signBase64(unsigned.canonicalBytes()),
        )
        val commandId = "cmd-" + UUID.randomUUID().toString().replace("-", "")
        val key = sessionKey(peerDeviceId, scope)
        // 阶段46-B：身份查询不再挡命令发送。对方公钥只在
        // grant 到达验签时才需要，旧实现在这里 await 身份
        // 查询（缓存过期时群组+成员两轮隧道往返）才 POST
        // 命令，对方弹窗被这段纯本地用不到的等待拖住。
        // 现在命令先发、身份并行回填会话；grant 先到而公钥
        // 还没回填时 handleGrant 现查，验签口径不变。
        val localPackMs = System.currentTimeMillis() - sendStartedMs
        val session = Session(
            key = key,
            peerDeviceId = peerDeviceId,
            peerName = peerName,
            peerPublicKey = null,
            scope = scope,
            commandId = commandId,
            outgoing = true,
            ephemeral = ephemeral,
            requestExpiresAtMs = request.expiresAt,
            saveRequested = saveRequested,
            reason = request.reason,
            reciprocalConsent = reciprocalConsent,
        )
        session.videoQuality = videoQuality
        session.requestSentAtMs = sendStartedMs
        sessions[key] = session
        managerScope.launch {
            val (_, resolvedKey) = identityDeferred.await()
            if (!resolvedKey.isNullOrBlank() &&
                session.peerPublicKey.isNullOrBlank()
            ) {
                session.peerPublicKey = resolvedKey
            }
        }
        _state.update { state ->
            state.copy(
                outgoing = state.outgoing + (key to OutgoingSessionUi(
                    peerDeviceId = peerDeviceId,
                    peerName = peerName,
                    scope = scope,
                    phase = OutgoingPhase.WAITING,
                    commandId = commandId,
                    detail = when {
                        scope.isCall -> L10n.t("正在呼叫对方，对方暂未接听，请等待…")
                        scope in _state.value.peerStanding[peerDeviceId]
                            .orEmpty() ->
                            L10n.t("对方已长期授权，正在自动开始（免对方确认）…")
                        else -> L10n.t("正在发送请求到服务器；对方暂未同意，请等待…")
                    },
                    expiresAtMs = request.expiresAt,
                )),
            )
        }
        // 信令预连接已在上方并行发起，不等它打开就发命令：
        // 命令直推走对方 presence 长连接，grant 回程再用信令。
        val postStartedMs = System.currentTimeMillis()
        val plainRequestPayload = Base64.encodeToString(
            json.encodeToString(payload).toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP,
        )
        val encryptedRequestPayload = encryptForPeer(
            peerDeviceId,
            json.encodeToString(payload),
            "interop-request\n$commandId",
        ).let { if (it == json.encodeToString(payload)) plainRequestPayload else it }
        val commandResponse = relayPost(
            "/command",
            buildJsonObject {
                put("commandId", commandId)
                put("type", scope.wireName)
                put("fromDeviceId", myId)
                put("toDeviceId", peerDeviceId)
                put(
                    "encryptedPayload",
                    // 第71阶段：签名载荷（含申请理由）加密给对方
                    // 设备再上送，relay 只存密文；对方旧版没加密
                    // 钥时才回退旧 base64 明文兼容。encryptForPeer
                    // 是 suspend，这里在 buildJsonObject 外先算好
                    // （见上方 encryptedRequestPayload）。
                    encryptedRequestPayload,
                )
                put("issuedAt", now)
                put("expiresAt", request.expiresAt)
                put("nonce", UUID.randomUUID().toString())
            },
        )
        // 任务 B 送达诊断：按 relay 回执明示对方在线/离线排队，
        // 不再一律「已发送等待同意」掩盖对方根本没收到的情况。
        val deliveryHint = commandResponse.stringOrNull("deliveryHint")
        val targetOnline = (commandResponse["targetOnline"]
            as? kotlinx.serialization.json.JsonPrimitive)
            ?.content?.toBooleanStrictOrNull() ?: false
        val targetLastSeenMs = (commandResponse["targetLastSeenAt"]
            as? kotlinx.serialization.json.JsonPrimitive)
            ?.content?.toLongOrNull()
        val serverReceivedAtMs = (commandResponse["serverReceivedAt"]
            as? kotlinx.serialization.json.JsonPrimitive)
            ?.content?.toLongOrNull() ?: 0L
        session.serverReceivedAtMs = serverReceivedAtMs
        // 任务 E 耗时分段（本机时钟段精确，服务器段为约数）：
        // 本地组包签名/身份查询（并行，不挡发送）/命令往返/
        // 点发起至服务器收到。只含毫秒数，不含设备 id 与内容。
        val postMs = System.currentTimeMillis() - postStartedMs
        val identityText = if (identityDeferred.isCompleted) {
            L10n.tp(L10n.t("身份查询 "), (System.currentTimeMillis() - identityStartedMs), L10n.t("ms（并行）"))
        } else {
            L10n.t("身份查询并行中（不挡发送）")
        }
        val timingText = L10n.tp(L10n.t("耗时：本地组包签名 "), (localPackMs), "ms · ") +
            "$identityText · " +
            L10n.tp(L10n.t("发送到服务器往返 "), (postMs), "ms · ") +
            L10n.t("点发起至服务器收到约 ") +
            "${(System.currentTimeMillis() - sendStartedMs)}ms" +
            L10n.t("（服务器收到时刻差约 ") +
            "${(serverReceivedAtMs - sendStartedMs).coerceAtLeast(0)}ms，" +
            L10n.t("两机与服务器时钟可能不同）") +
            if (deliveryHint == "ws") {
                L10n.t("，已直推对方手机，正在等对方弹窗确认")
            } else {
                ""
            }
        session.timingText = timingText
        updateOutgoing(key) {
            it.copy(
                detail = timingText + "。" + when {
                    scope.isCall && (deliveryHint == "ws" || targetOnline) ->
                        L10n.t("对方手机在线，正在响铃；对方暂未接听，请等待…")
                    deliveryHint == "ws" || targetOnline ->
                        L10n.t("对方手机在线，请求已发出；对方暂未同意，请等待对方手机") +
                            L10n.t("确认收到（还不等于对方已看到）")
                    deliveryHint == "webhook" ->
                        L10n.t("请求已发出并已推送提醒对方；对方暂未同意，请等待对方手机") +
                            L10n.t("确认收到（还不等于对方已看到）")
                    scope.isCall ->
                        L10n.tp(L10n.t("对方目前离线（"), (lastSeenText(targetLastSeenMs)), "），") +
                            L10n.t("呼叫已在服务器排队，对方打开应用后会响铃；") +
                            L10n.t("60 秒内没接听将按未接听结束")
                    else ->
                        L10n.tp(L10n.t("对方目前离线（"), (lastSeenText(targetLastSeenMs)), "），") +
                            L10n.t("请求已在服务器排队，对方打开应用后会收到；") +
                            L10n.t("5 分钟内没打开将过期")
                },
            )
        }
        audit(
            peerDeviceId, scope, AuditAction.REQUESTED,
            L10n.tp(L10n.t("发起"), (scopeTitle(scope)), L10n.t("请求")) +
                if (reciprocalConsent) {
                    L10n.t("（互惠申请：对方同意后对方也有权查看我全部已授权功能）")
                } else {
                    L10n.t("（自动监测请求，不产生互惠授权）")
                },
            actor = AuditTrail.ACTOR_SELF,
            reportToPeer = true,
        )
        Log.i(
            "InteropTiming",
            "request scope=${scope.wireName} localPackMs=$localPackMs " +
                "postMs=$postMs delivery=$deliveryHint",
        )
    }

    private suspend fun handleGrant(
        peerDeviceId: String,
        payloadJson: String,
        viaMailbox: Boolean = false,
    ) {
        val plainGrantJson = decryptFromPeer(payloadJson, "interop-grant\n")
        val grant = plainGrantJson?.let {
            runCatching { json.decodeFromString<GrantPayload>(it) }.getOrNull()
        } ?: run {
                // 不再静默丢弃：解析失败明示，否则只剩「对方已同意
                // 但这边显示拒绝」无从排查。
                _state.update {
                    it.copy(standingDiag = L10n.t("授权诊断：收到授权但解析失败") +
                        L10n.t("（双方版本可能不一致），请更新后重新进入功能"))
                }
                return
            }
        val ticket = grant.ticket
        // 会话表 key 用发起时的代表 deviceId；grant 可能经实际设备
        // 的信令房间到达（peerDeviceId=实际 id），两种 key 都找。
        val session = sessions.values.firstOrNull {
            it.outgoing && it.commandId == grant.commandId
        } ?: sessions[sessionKey(peerDeviceId, ticket.scope)]
            ?.takeIf { it.outgoing }
        if (session == null) {
            // 本机已离开/取消，但对方刚同意并开始等待查看：立刻回
            // stop（WS+邮箱），不让对方挂着共享状态计时。旧实现
            // 直接 return，对方共享条一直不消失。
            sendStopPayload(
                peerDeviceId = ticket.issuer,
                commandId = grant.commandId,
                scope = ticket.scope,
                reason = L10n.t("申请方已离开，已自动停止"),
            )
            return
        }
        if (grant.commandId != session.commandId) {
            // 旧请求的迟到 grant：忽略并明示，绝不串到新会话，
            // 也不把新会话打成失败/拒绝。
            setOutgoingDiag(
                session.key, DiagStage.CONSENTED,
                detail = L10n.t("忽略了一条旧请求的迟到授权，等待本次授权"),
            )
            return
        }
        if (session.grantHandled) return // WS 与邮箱双路到达，去重
        // issuer 是实际同意的设备；与代表 id 不同时，必须同属一个
        // 合并成员且用实际设备公钥验签，通过后会话对齐实际 id，
        // 后续信令房间/数据投递才不会发往旧设备/错误房间。
        val issuer = ticket.issuer
        if (issuer != session.peerDeviceId &&
            issuer !in peerMemberDeviceIds(session.peerDeviceId)
        ) {
            failOutgoing(session, L10n.t("对方授权校验失败（授权设备与所选成员不一致），会话未开始"))
            audit(peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("授权 issuer 与成员不一致"))
            return
        }
        val peerPublicKey = (if (issuer == session.peerDeviceId) {
            session.peerPublicKey
        } else {
            null
        }) ?: peerIdentity(issuer).second
            ?: run {
                failOutgoing(session, L10n.t("无法核实对方身份（群组/好友里没有对方公钥），会话未开始"))
                return
            }
        val verified = InteropSessionCrypto.verifyBase64(
            peerPublicKey,
            grant.copy(signatureBase64 = "").canonicalBytes(),
            grant.signatureBase64,
        )
        val myId = identityStore.deviceId()
        if (!verified || ticket.subject != myId ||
            !ticket.isValidAt(System.currentTimeMillis(), expectedScope = session.scope)
        ) {
            failOutgoing(
                session,
                L10n.t("对方授权校验失败，会话未开始") +
                    if (!verified) L10n.t("（签名验不过）") else L10n.t("（票据已过期或对象不对）"),
            )
            audit(peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("授权票据验签失败"))
            return
        }
        session.grantHandled = true
        val representativeId = session.peerDeviceId
        session.peerDeviceId = issuer
        session.ticket = ticket
        session.saveAllowed = ticket.saveAllowed
        session.expiresAtMs = ticket.expiresAt
        // 对方授权镜像：只点亮功能图标（粉红=已授权），不作放行依据。
        // 旧版本对方不带 standingScopes 时不推断、不清旧镜像。
        if (grant.standingScopes.isNotEmpty()) {
            rememberPeerStanding(representativeId, grant.standingScopes)
            if (issuer != representativeId) {
                rememberPeerStanding(issuer, grant.standingScopes)
            }
        }
        // 长期授权命中/未命中诊断同步到申请方界面，不只共享方可见。
        val standingText = grant.standingDiag.ifBlank {
            if (grant.standingHit) {
                L10n.t("授权诊断：已命中对方长期授权，免确认自动开始")
            } else {
                L10n.t("授权诊断：对方本次同意（旧版本未回传长期授权状态）")
            }
        }
        _state.update { it.copy(standingDiag = standingText) }
        session.sessionKey = InteropSessionCrypto.deriveSessionKey(
            session.ephemeral,
            grant.ephemeralPublicKey,
            session.commandId,
        )
        audit(
            issuer, session.scope, AuditAction.GRANTED,
            L10n.tp(L10n.t("对方同意"), (scopeTitle(session.scope)), L10n.t("，保存"), (if (ticket.saveAllowed) L10n.t("已获准") else L10n.t("未获准（只看不存）")), "；", (standingText)),
        )
        // 互惠强制同意（阶段46-C）：对方同意已在本机验签通过，
        // 申请方本机自动签发给对方的同等常设授权（全部功能 +
        // 保存），对方之后可直接查看申请方、无需再弹同意窗。
        // 只在本机签发（本机私钥签名落盘 + 同步 relay），对方
        // 与服务器无法代签；机主已逐项关闭或撤销的不自动重开。
        // 生成失败不挡本次已同意的会话，弹窗明示并留重试入口。
        if (session.reciprocalConsent) {
            ensureReciprocalStanding(issuer, session.peerName, session.scope)
        }
        val grantArrivedMs = if (session.requestSentAtMs > 0L) {
            System.currentTimeMillis() - session.requestSentAtMs
        } else {
            0L
        }
        Log.i(
            "InteropTiming",
            "grant scope=${session.scope.wireName} " +
                "clickToGrantMs=$grantArrivedMs viaMailbox=$viaMailbox",
        )
        updateOutgoing(session.key) {
            it.copy(
                phase = OutgoingPhase.ACTIVE,
                detail = (if (session.scope.isCall) {
                    L10n.t("对方已接听，正在建立通话…")
                } else {
                    L10n.t("对方已同意，正在建立会话…")
                }) +
                    (if (grant.standingHit) L10n.t("（长期授权命中）") else "") +
                    if (grantArrivedMs > 0L) {
                        L10n.tp(L10n.t(" 耗时：点发起至对方同意到达约 "), (grantArrivedMs), "ms") +
                            L10n.t("（含对方点同意的时间）")
                    } else {
                        ""
                    },
                saveAllowed = ticket.saveAllowed,
                expiresAtMs = ticket.expiresAt,
                grantNonce = ticket.nonce,
                startedAtMs = System.currentTimeMillis(),
                albumLoading = session.scope == ConsentScope.ALBUM_READ,
                diagnostics = SessionDiagnostics(
                    stage = DiagStage.CONSENTED,
                    detail = L10n.t("授权已收到，会话密钥已建立，等待对方采集回传"),
                ),
            )
        }
        refreshSharingActivityNotification()
        // grant 经邮箱/直推到达才强制重进与实际设备配对的房间
        // （WS 路可能没通）；grant 本身经 WS 到达说明连接活着，
        // 任务 E 不再无条件断开重连拖慢 ready/数据首帧。
        runCatching {
            ensureSignaling(issuer, forceReconnect = viaMailbox)
        }
        runCatching { startOutgoingSession(session) }
            .onFailure { error ->
                failOutgoing(
                    session,
                    L10n.tp(L10n.t("对方已同意，但会话启动失败："), (error.message ?: L10n.t("未知错误"))) +
                        L10n.t("（请停止后重新请求）"),
                )
            }
        // grant 之前先到的数据密文已暂存，现在密钥就绪，逐条重放。
        val buffered = synchronized(pendingCipherByPeer) {
            (pendingCipherByPeer.remove(peerDeviceId).orEmpty() +
                pendingCipherByPeer.remove(issuer).orEmpty() +
                pendingCipherByPeer.remove(representativeId).orEmpty())
        }
        for (cipher in buffered) {
            runCatching { handleSessionData(issuer, cipher) }
        }
    }

    private suspend fun startOutgoingSession(session: Session) {
        // 查看心跳：共享方据此判定「申请方还在功能项里」。进入即
        // 开始共享、离开停会话心跳随之停；应用被杀/断网心跳消失，
        // 共享方超时自动停采集，不再无限共享计时。
        session.viewerHeartbeatJob?.cancel()
        session.viewerHeartbeatJob = managerScope.launch {
            while (sessions[session.key] === session &&
                !session.stopped.get()
            ) {
                // 单次发送抛错（信令重连/令牌刷新）绝不能杀掉
                // 心跳循环：旧实现异常直接结束 Job，共享方
                // 45 秒看不到心跳就误杀正在观看的共享。
                runCatching {
                    sendSessionData(
                        session,
                        SessionDataMessage(
                            kind = "viewer.heartbeat",
                            sessionKey = session.commandId,
                        ),
                        quiet = true,
                    )
                }
                delay(10_000)
            }
        }
        when (session.scope) {
            ConsentScope.SCREEN_LIVE, ConsentScope.CAMERA_FRONT,
            ConsentScope.CAMERA_BACK, ConsentScope.MIC_LIVE,
            ConsentScope.CALL_AUDIO, ConsentScope.CALL_VIDEO,
            -> {
                // ready 先行：共享方收到才开始采集（进入功能项才
                // 共享），随后 offer 接通画面。等待同意期间改过
                // 档位时请求载荷还是旧档，先补发当前档位再 ready；
                // 没改过时对方收到同档位重复应用，无副作用。
                managerScope.launch {
                    if (videoQualityGroup(session.scope) != null) {
                        runCatching {
                            sendSessionData(
                                session,
                                SessionDataMessage(
                                    kind = "video.quality",
                                    sessionKey = session.commandId,
                                    text = session.videoQuality.wireName,
                                ),
                                quiet = true,
                            )
                        }
                    }
                    repeat(6) {
                        if (sessions[session.key] !== session ||
                            session.stopped.get()
                        ) {
                            return@launch
                        }
                        runCatching {
                            sendSessionData(
                                session,
                                SessionDataMessage(
                                    kind = "ready",
                                    sessionKey = session.commandId,
                                ),
                                quiet = true,
                            )
                        }
                        delay(SpeedPolicy.READY_RETRY_MS)
                    }
                }
                startWebRtcAsViewer(session)
            }
            ConsentScope.ALBUM_READ, ConsentScope.APPS_USAGE,
            ConsentScope.LOCATION_SHARE, ConsentScope.SCREEN_CAPTURE,
            ConsentScope.DEVICE_STATUS, ConsentScope.CLIPBOARD_SHARE,
            -> {
                updateOutgoing(session.key) {
                    it.copy(detail = L10n.tp(L10n.t("对方已同意，等待对方回传"), (scopeTitle(session.scope)), "…"))
                }
                setOutgoingDiag(
                    session.key, DiagStage.COLLECTING,
                    detail = L10n.t("已通知对方可以回传，等待对方采集"),
                )
                // ready 是对方重发一次性数据的触发器：发失败就重试，
                // 直到收到数据（诊断进入已收到之后）或会话结束。
                // 旧实现只发一次且不看结果，ready 丢了对方永不重发。
                session.readyRetryJob?.cancel()
                session.readyRetryJob = managerScope.launch {
                    var attempts = 0
                    while (sessions[session.key] === session && attempts < 30) {
                        val sent = sendSessionData(
                            session,
                            SessionDataMessage(
                                kind = "ready",
                                sessionKey = session.commandId,
                            ),
                            quiet = true,
                        )
                        val stage = _state.value.outgoing[session.key]
                            ?.diagnostics?.stage
                        if (stage == DiagStage.RECEIVED ||
                            stage == DiagStage.DECRYPTED ||
                            stage == DiagStage.DISPLAYED
                        ) {
                            break
                        }
                        if (!sent) {
                            setOutgoingDiag(
                                session.key, DiagStage.FAILED,
                                DiagCode.SEND_FAILED,
                                L10n.tp(L10n.t("就绪通知没发出去，正在重试（第 "), (attempts + 1), L10n.t(" 次）")),
                            )
                        }
                        attempts += 1
                        delay(SpeedPolicy.READY_RETRY_MS)
                    }
                }
            }
            ConsentScope.FILE_SEND, ConsentScope.VOICE_MESSAGE -> {
                // 对方已同意接收：等本机用户在面板选文件/录语音后发送。
                updateOutgoing(session.key) {
                    it.copy(
                        detail = if (session.scope == ConsentScope.FILE_SEND) {
                            L10n.t("对方已同意接收，点「选择文件发送」（上限 10MB）")
                        } else {
                            L10n.t("对方已同意接收，点「开始录音」（最长 60 秒）")
                        },
                    )
                }
                setOutgoingDiag(
                    session.key, DiagStage.CONSENTED,
                    detail = L10n.t("对方已同意接收，等待本机发送"),
                )
            }
            ConsentScope.VAULT_SAVE -> Unit
        }
    }

    // ---------------------------------------------------------------- 被请求方

    /** 一轮轮询；返回入站拉取是否成功，供轮询环失败退避。 */
    private suspend fun pollOnce(): Boolean {
        if (!enabled || appContext == null ||
            !ServerConfig.isConfigured
        ) {
            return true
        }
        // 任务 E：拉入站命令与查未决/邮箱并行，入站弹窗不被
        // 出站状态查询的隧道往返拖住（旧实现整轮串行）。
        val incomingOk = coroutineScope {
            val incoming = async {
                runCatching { fetchIncomingCommands() }.isSuccess
            }
            val rest = async {
                runCatching { checkOutgoingTimeouts() }
                runCatching { pollSessionMailboxes() }
            }
            val ok = incoming.await()
            rest.await()
            ok
        }
        checkViewerPresence()
        checkSessionExpiry()
        return incomingOk
    }

    /**
     * 活跃会话邮箱轮询：对方 stop 经 relay 邮箱到达时在此取到并
     * 停会话（离开功能项同步结束的可靠路，WS 只是加速）。
     * WAITING 的 grant 邮箱在 checkOutgoingTimeouts 里一并取。
     */
    private suspend fun pollSessionMailboxes() {
        for (session in sessions.values.toList()) {
            val phase = _state.value.outgoing[session.key]?.phase
            if (session.outgoing && phase == OutgoingPhase.WAITING) continue
            val statusResponse = runCatching {
                relayGet("/command/${encode(session.commandId)}")
            }.getOrNull() ?: continue
            val peerStop = statusResponse.stringOrNull("peerStopPayload")
            if (!peerStop.isNullOrBlank() &&
                sessions[session.key] === session
            ) {
                handleRemoteStop(session.peerDeviceId, peerStop)
            }
        }
    }

    /**
     * 共享在场判定：同意后申请方 90 秒没进入查看，或进入后心跳
     * 90 秒没到（离开/被杀/断网且 stop 没送达），自动停采集+
     * 停前台服务并回 stop，不无限共享。文件/语音接收不适用。
     * 心跳每 10 秒一发，旧阈值 45 秒只容 4 次丢失：信令重连
     * 退避/令牌刷新/系统弹窗期间心跳延迟就误杀正在观看的
     * 共享（VirtualDisplay 建好约 55 秒被看门狗停掉即此路），
     * 且误杀走的正是释放竞态路径。90 秒仍有界，离开查看的
     * 正常停止走 stop 双路投递，不靠看门狗兜底速度。
     */
    private fun checkViewerPresence() {
        val now = System.currentTimeMillis()
        for (session in sessions.values.toList()) {
            if (session.outgoing) {
                // 拨打方：接听方心跳消失 90 秒（对方应用被杀/
                // 断网且挂断信令没送达）自动挂断明示，
                // 不无限停在通话界面。
                if (session.scope.isCall &&
                    session.lastViewerSeenMs > 0L &&
                    now - session.lastViewerSeenMs > 90_000L &&
                    _state.value.outgoing[session.key]?.phase ==
                    OutgoingPhase.ACTIVE
                ) {
                    managerScope.launch {
                        if (sessions[session.key] !== session) {
                            return@launch
                        }
                        notice(L10n.t("对方已离开通话（心跳消失），已自动挂断"))
                        runCatching {
                            sendStop(session, L10n.t("对方心跳消失，已自动挂断"))
                        }
                        closeOutgoing(
                            session, OutgoingPhase.STOPPED,
                            L10n.t("对方已离开通话，已自动挂断"),
                        )
                    }
                }
                continue
            }
            if (session.scope == ConsentScope.FILE_SEND ||
                session.scope == ConsentScope.VOICE_MESSAGE
            ) {
                continue
            }
            // 等待主人打开应用的挂起会话由自己的 5 分钟
            // 等待上限治理：旧实现 sharingStarted 已置位，
            // 申请方心跳一断 90 秒就被本看门狗误杀，与
            // 「最长等约 5 分钟」明示矛盾。
            if (session.waitingForForeground) continue
            val notEntered = !session.sharingStarted &&
                session.approvedAtMs > 0L &&
                now - session.approvedAtMs > 90_000L
            val heartbeatLost = session.sharingStarted &&
                session.lastViewerSeenMs > 0L &&
                now - session.lastViewerSeenMs > 90_000L
            if (notEntered || heartbeatLost) {
                managerScope.launch {
                    if (sessions[session.key] !== session) return@launch
                    val reason = if (notEntered) {
                        L10n.t("对方未进入查看，已自动停止共享")
                    } else {
                        L10n.t("对方已离开查看，已自动停止共享")
                    }
                    diag(session, DiagStage.FAILED, DiagCode.ACK_TIMEOUT, reason)
                    notice(L10n.tp((session.peerName), L10n.t("的"), (scopeTitle(session.scope)), "：", (reason)))
                    runCatching { sendStop(session, reason) }
                    stopSharing(session, reason)
                }
            }
        }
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
        val receivedAtMs = System.currentTimeMillis()
        val commandId = obj.stringOrNull("commandId") ?: return
        val fromDeviceId = obj.stringOrNull("fromDeviceId") ?: return
        val type = obj.stringOrNull("type") ?: return
        val scope = ConsentScope.fromWireName(type) ?: return
        val payloadBase64 = obj.stringOrNull("encryptedPayload") ?: return
        // 第71阶段：E2E 信封本机解密；旧版 base64 明文兼容。
        val payloadJson = if (E2eEnvelope.isEnvelope(payloadBase64)) {
            decryptFromPeer(payloadBase64, "interop-request\n$commandId")
        } else {
            runCatching {
                String(
                    Base64.decode(payloadBase64, Base64.DEFAULT),
                    Charsets.UTF_8,
                )
            }.getOrNull()
        } ?: run {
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
        // 统一拉黑拦截（好友拉黑/群管理拉黑/绑定页拉黑同一名单）：
        // 已拉黑设备的一切互通请求静默拒绝、不弹窗、不响铃，
        // 申请方只看到未接通，与好友页「搜不到你、发不了申请」口径一致。
        if (LocationPolicyStore.isBlocked(context(), fromDeviceId)) {
            reportReceipt(commandId, "WOKEN", "blocked")
            reportReceipt(commandId, "REJECTED", "blocked")
            audit(
                fromDeviceId, scope, AuditAction.REJECTED,
                L10n.t("已拉黑设备的请求已静默拒绝，未弹窗"),
            )
            return
        }
        if (request.isExpiredAt(now)) {
            reportReceipt(commandId, "EXPIRED", "request expired")
            audit(fromDeviceId, scope, AuditAction.REJECTED, L10n.tp(L10n.t("收到已过期的"), (scopeTitle(scope)), L10n.t("请求")))
            return
        }
        // 任务 E：查身份的同时预连与申请方的信令房间，同意后
        // grant 直达不用再等建连；身份走 60 秒缓存时零往返。
        managerScope.launch {
            runCatching { ensureSignaling(fromDeviceId) }
        }
        val identityStartedMs = System.currentTimeMillis()
        val (peerName, peerPublicKey) = peerIdentity(fromDeviceId)
        val identityMs = System.currentTimeMillis() - identityStartedMs
        if (peerPublicKey.isNullOrBlank() ||
            !InteropSessionCrypto.verifyBase64(
                peerPublicKey,
                payload.copy(signatureBase64 = "").canonicalBytes(),
                payload.signatureBase64,
            )
        ) {
            // 验签不过绝不弹窗：冒充/篡改的请求直接失败回执。
            reportReceipt(commandId, "FAILED", "signature invalid")
            audit(fromDeviceId, scope, AuditAction.REJECTED, L10n.t("请求验签失败，未弹窗"))
            return
        }
        // 可发起的请求只有十二项功能 + 好友通话。VAULT_SAVE
        // 是保存开关不是功能项（保存经 saveRequested 表达）：
        // 旧实现无授权时把它当首次同意弹窗、宿主又找不到
        // 对应功能界面不呈现，弹窗僵尸挂到超时；有授权时
        // 静默拒绝。验签通过后直接失败回执，不建会话。
        if (scope !in StandingGrant.STANDING_SCOPES && !scope.isCall) {
            reportReceipt(commandId, "FAILED", "unsupported scope")
            audit(
                fromDeviceId, scope, AuditAction.REJECTED,
                L10n.tp(L10n.t("收到不支持的请求功能（"), (scope.wireName), L10n.t("），未弹窗")),
            )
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
            reciprocalConsent = payload.reciprocalConsent,
        )
        if (videoQualityGroup(scope) != null) {
            session.videoQuality =
                VideoQualityTier.fromWireName(payload.videoQuality)
        }
        // 同项旧会话还在（对方重新进入/上次没停干净）：先停旧
        // 采集再接新请求，绝不覆盖 sessions[key] 让旧采集挂着
        // 无人管理、共享条持续计时。
        sessions[key]?.let { old ->
            if (old.commandId != commandId) {
                if (old.outgoing) closeOutgoing(old, OutgoingPhase.STOPPED, L10n.t("对方发起了新请求"))
                else stopSharing(old, L10n.t("对方重新请求，旧会话结束"))
            }
        }
        // 临时保存对方临时公钥到 ticket 占位字段外：用 reason 旁路不合适，
        // 单独存入 map（同意时派生会话密钥）。
        peerEphemeralKeys[key] = payload.ephemeralPublicKey
        sessions[key] = session
        // 阶段46-B：麦克风/摄像头/屏幕同意时要核对请求方
        // 付费权益（查状态+验令牌，两次往返）。旧实现等点
        // 同意才查，grant 被这段串行往返拖住；现在请求到达
        // 即并行预取填 60 秒会话缓存，点同意时直接命中。
        // 预取只填缓存、不产生授权，同意判定口径不变。
        if (BillingFeatureSwitch.ENABLED &&
            (scope == ConsentScope.MIC_LIVE ||
                videoQualityGroup(scope) != null)
        ) {
            managerScope.launch {
                runCatching { peerEntitled(session, scope) }
            }
        }
        audit(fromDeviceId, scope, AuditAction.REQUESTED, L10n.tp(L10n.t("收到"), (scopeTitle(scope)), L10n.t("请求")))
        // 好友通话来电：完全绕开长期授权判定——永不自动接听、
        // 永不静默拒绝（已授权/已关闭项都照常响铃），每次都
        // 必须主人亲手点接听；接听也不开通长期授权/互惠授权。
        // 忙线（已在通话或摄像头/麦克风共享占用）直接回忙线
        // 明示拨打方，不响铃打扰；双方同时互拨按 deviceId
        // 大小裁决（见 CallPolicy.rejectIncomingOnGlare），
        // 一边保留拨打、一边取消拨打改接听。
        if (scope.isCall) {
            val glareOutgoing = sessions.values.firstOrNull {
                it.outgoing && it.scope.isCall &&
                    it.peerDeviceId == fromDeviceId &&
                    _state.value.outgoing[it.key]?.phase ==
                    OutgoingPhase.WAITING
            }
            if (glareOutgoing != null &&
                !CallPolicy.rejectIncomingOnGlare(myId, fromDeviceId)
            ) {
                // 本机取消自己的拨打，改呈现对方来电。
                stopSession(
                    glareOutgoing.peerDeviceId, glareOutgoing.scope,
                )
            } else if (callConflictSession(exceptCommandId = commandId)
                != null
            ) {
                sessions.remove(key)
                peerEphemeralKeys.remove(key)
                managerScope.launch {
                    reportReceipt(commandId, "WOKEN", "call_busy")
                    reportReceipt(
                        commandId, "REJECTED",
                        CallPolicy.REJECT_CALL_BUSY,
                    )
                    sendStopPayload(
                        peerDeviceId = fromDeviceId,
                        commandId = commandId,
                        scope = scope,
                        reason = L10n.t("对方忙线中，通话未接通"),
                    )
                }
                audit(
                    fromDeviceId, scope, AuditAction.REJECTED,
                    L10n.tp(L10n.t("忙线拒绝"), (scopeTitle(scope)), L10n.t("（已在通话/共享中）")),
                )
                return
            }
            // 响铃呈现与首次同意同路：前台应用内来电界面，
            // 后台/锁屏高优先级通知+全屏意图拉同意页显示
            // 来电界面（解锁用其他软件改横幅，点横幅接听）。
            val queuedBehindOther = _state.value.incoming != null
            val presentation = if (isAppInForeground()) {
                CategoryNotifiers.InteropRequestPresentation
                    .IN_APP_FOREGROUND
            } else {
                runCatching {
                    CategoryNotifiers.notifyInteropRequest(
                        context(), commandId, request.expiresAt,
                    )
                }.getOrElse {
                    CategoryNotifiers.InteropRequestPresentation
                        .SHOW_FAILED
                }
            }
            val presentationDetail = if (queuedBehindOther) {
                "prompt_queued"
            } else {
                presentation.receiptDetail
            }
            val incomingUi = IncomingRequestUi(
                commandId = commandId,
                peerDeviceId = fromDeviceId,
                peerName = peerName,
                scope = scope,
                reason = request.reason,
                // 通话不保存：对方请求即使带 saveRequested
                // 也一律按不保存呈现与签发。
                saveRequested = false,
                expiresAtMs = request.expiresAt,
                grantsAllStanding = false,
                standingDiag = L10n.t("通话每次须本人接听，") +
                    L10n.t("不走长期授权自动接听，接听不开通任何授权"),
                presentedAtMs = System.currentTimeMillis(),
                presentationDetail = presentationDetail,
                reciprocalConsent = false,
            )
            synchronized(incomingQueue) {
                if (_state.value.incoming == null) {
                    _state.update { it.copy(incoming = incomingUi) }
                } else {
                    // 来电响铃只有 60 秒：排到队首，
                    // 当前弹窗处理完立刻响铃，不被普通
                    // 请求排队拖到超时。
                    incomingQueue.add(0, incomingUi)
                }
            }
            managerScope.launch {
                reportReceipt(commandId, "WOKEN", presentationDetail)
            }
            return
        }
        // WOKEN 不在此提前上报（阶段44-1）：等判定走哪条路后带
        // 真实呈现方式上报（长期授权自动/静默拒绝/提醒已弹出/
        // 提醒没能弹出），申请方才能明示对方是否可能没看到。
        // 注意状态机 DELIVERED 不能直达 CONSENTED/REJECTED，
        // 三条路都须先报 WOKEN 再报终态，下方各分支已保证。

        // 长期授权命中免弹（系统授权仍需）；未命中弹同意/拒绝。
        // 判定异常也记诊断（此前 getOrNull 吞掉原因，只剩「每次弹窗」
        // 无从排查）：异常按未命中弹窗，诊断明示异常类型。
        var standingError: String? = null
        val standingDecision = runCatching {
            standingAuthorizer().evaluate(request, now)
        }.onFailure { error ->
            standingError = error.message ?: error.javaClass.simpleName
        }.getOrNull()
        // 任务 E 耗时分段：对方发出至本机收到为跨机时钟约数，
        // 本机收到至处理（身份验签）为本机精确段。
        val serverReceivedAtMs = (obj["serverReceivedAt"]
            as? kotlinx.serialization.json.JsonPrimitive)
            ?.content?.toLongOrNull()
        val timingText = L10n.t("耗时：对方发出至本机收到约 ") +
            "${(receivedAtMs - request.requestedAt).coerceAtLeast(0)}ms" +
            (if (serverReceivedAtMs != null) {
                L10n.t("（服务器收到至本机约 ") +
                    "${(receivedAtMs - serverReceivedAtMs).coerceAtLeast(0)}ms）"
            } else {
                ""
            }) +
            L10n.tp(L10n.t(" · 身份验签 "), (identityMs), "ms · ") +
            L10n.tp(L10n.t("本机收到至弹窗 "), (System.currentTimeMillis() - receivedAtMs), "ms")
        session.timingText = timingText
        Log.i(
            "InteropTiming",
            "incoming scope=${scope.wireName} identityMs=$identityMs " +
                "localMs=${System.currentTimeMillis() - receivedAtMs}",
        )
        // 阶段46-B 弹窗先呈现：授权诊断文案要读授权文件+
        // 验签+汇总尾号，旧实现算完才放弹窗/发通知，纯诊断
        // 挡在弹窗前面。免弹自动路需要诊断进 grant 载荷，
        // 照常先算；弹窗/静默拒绝路先呈现/先回执，诊断随后
        // 异步补进弹窗小字与审计，内容不变、只是晚几十毫秒。
        fun computeStandingDiag(): String {
            val diagText = standingDiagText(
                peerDeviceId = fromDeviceId,
                scope = scope,
                decision = standingDecision,
                error = standingError,
            ) + "；" + timingText
            _state.update {
                it.copy(
                    standingDiag = diagText,
                    // 已命中免弹：旧的保存失败重试标记作废。
                    standingRetryPeerId = if (
                        standingDecision is
                        StandingAuthorizer.Decision.AutoExecute
                    ) {
                        null
                    } else {
                        it.standingRetryPeerId
                    },
                )
            }
            audit(
                fromDeviceId, scope, AuditAction.REQUESTED,
                "standing:diag $diagText",
            )
            return diagText
        }
        if (standingDecision is StandingAuthorizer.Decision.AutoExecute) {
            val standingDiag = computeStandingDiag()
            // WOKEN 回执异步上报不等往返（回执串行链保序，
            // grant 邮箱本身也会推进到 CONSENTED）。
            managerScope.launch {
                reportReceipt(commandId, "WOKEN", "standing_auto")
            }
            val ticket = standingDecision.ticket
            val autoResult = runCatching {
                approveIncoming(
                    session = session,
                    durationMs = (ticket.expiresAt - now).coerceAtLeast(60_000),
                    saveAllowed = ticket.saveAllowed,
                    standingTicket = ticket,
                    standingGrant = standingDecision.grant,
                    standingHit = true,
                    standingDiag = standingDiag,
                )
            }
            if (autoResult.isSuccess) {
                // 首次同意一次后永不弹窗：已授权直接开始，不弹
                // 同意窗、不弹提示框；共享中常驻状态条+通知明示，
                // 审计照记。唯一例外是安卓系统截屏/屏幕确认
                // （MediaProjection 系统规则，每次必弹）。
                audit(
                    fromDeviceId, scope, AuditAction.GRANTED,
                    L10n.tp(L10n.t("长期授权自动同意"), (scopeTitle(scope)), L10n.t("，直接开始")) +
                        if (scope == ConsentScope.SCREEN_LIVE ||
                            scope == ConsentScope.SCREEN_CAPTURE
                        ) {
                            L10n.t("（安卓系统截屏确认仍需点允许）")
                        } else {
                            ""
                        } +
                        if (request.saveRequested && !ticket.saveAllowed) {
                            L10n.t("；未授权保存，只看不存")
                        } else {
                            ""
                        },
                )
                return
            }
            // 自动执行失败 fail-closed：不降级弹窗重复同意、不静默重试，
            // 明确回执失败，对方重新请求即可。
            sessions.remove(key)
            peerEphemeralKeys.remove(key)
            reportReceipt(commandId, "FAILED", "standing auto-execute failed")
            audit(fromDeviceId, scope, AuditAction.REJECTED, L10n.t("长期授权自动执行失败，未开始"))
            notice(L10n.tp(L10n.t("按长期授权自动同意"), (peerName), L10n.t("的"), (scopeTitle(scope)), L10n.t("失败，请让对方重新请求")))
            return
        }
        // 弹窗口径：无授权记录弹首次同意窗，同意一次开通全部
        // 十二项 + 保存、之后永不弹窗；十二项全开但授权已
        // 过期/未生效/记录非法/验签不过的同样弹窗，同意即
        // 补齐修复（见 SharingFeatureSwitches
        // .shouldPromptForConsent，旧口径一律静默拒绝让过期/
        // 验签失败永久死锁、补齐分支走不到）。已撤销、逐项
        // 关闭、不在允许时间段的静默拒绝：不弹窗打扰本机、
        // 不发请求通知，拒绝码经回执给申请方明示已关闭/
        // 已过期/不在时间段；想恢复由主人在共享设置打开，
        // 补齐绝不重开主人关掉的项。
        val rawGrant = rawStandingGrant(fromDeviceId)
        val promptForConsent = SharingFeatureSwitches
            .shouldPromptForConsent(
                grant = rawGrant,
                now = now,
                grantVerified = rawGrant?.let { grant ->
                    runCatching {
                        StandingGrantRepository(context()).verify(grant)
                    }.getOrDefault(false)
                } ?: false,
            )
        if (rawGrant != null && !promptForConsent) {
            val rejectCode = SharingFeatureSwitches.silentRejectCode(
                rawGrant, scope, now,
            ) ?: SharingFeatureSwitches.REJECT_STANDING_INVALID
            sessions.remove(key)
            peerEphemeralKeys.remove(key)
            // 回执异步：不挡后续命令处理（拉命令是逐条串行
            // 处理的，这里等两次往返会拖住下一条弹窗）。
            managerScope.launch {
                computeStandingDiag()
                reportReceipt(commandId, "WOKEN", "silent_reject")
                reportReceipt(commandId, "REJECTED", rejectCode)
            }
            audit(
                fromDeviceId, scope, AuditAction.REJECTED,
                L10n.tp((scopeTitle(scope)), L10n.t("请求未开始（"), (rejectCode), L10n.t("），未弹窗")),
            )
            return
        }
        // 首次互通请求系统通知（阶段44-1）：有全屏权限挂
        // fullScreenIntent（锁屏拉起、解锁用其他软件改横幅），
        // 无权限高优先级横幅+响铃振动；通知设置关了该类/没给
        // 通知权限则弹不出来，应用内首次同意弹窗照常，超时
        // 未处理按拒绝，绝不自动同意。实际呈现方式写进 WOKEN
        // 回执回告申请方，对方没看到时申请方能明示提醒。
        // 已授权自动开始与关闭静默拒绝都不发请求通知。
        // 同意处理在途（授权尚未落盘）的新请求也排队，晋级
        // 时按最新授权重判定，避免授权落盘前又弹一个同意窗。
        val queuedBehindOther = _state.value.incoming != null ||
            _state.value.consentProcessing
        // 阶段52：应用已在前台时应用内同意弹窗直接呈现，
        // 不再发系统通知重复打扰；应用在后台/锁屏才发通知，
        // 全屏意图拉专用同意页到前台（解锁用其他软件时系统
        // 改横幅，点横幅进同意页），避免后台错过首次授权。
        val presentation = if (isAppInForeground()) {
            CategoryNotifiers.InteropRequestPresentation.IN_APP_FOREGROUND
        } else {
            runCatching {
                CategoryNotifiers.notifyInteropRequest(
                    context(), commandId, request.expiresAt,
                )
            }.getOrElse {
                CategoryNotifiers.InteropRequestPresentation.SHOW_FAILED
            }
        }
        val presentationDetail = if (queuedBehindOther) {
            "prompt_queued"
        } else {
            presentation.receiptDetail
        }
        val incomingUi = IncomingRequestUi(
            commandId = commandId,
            peerDeviceId = fromDeviceId,
            peerName = peerName,
            scope = scope,
            reason = request.reason,
            saveRequested = request.saveRequested,
            expiresAtMs = request.expiresAt,
            // 首次同意即开通全功能+保存（弹窗明示，见
            // ensureAllStanding），之后对方请求直接查看、永不
            // 再弹窗；不想授权在共享设置逐项关闭，关后静默拒绝。
            // 截屏/屏幕的安卓系统确认每次必弹，弹窗内明示。
            grantsAllStanding = true,
            // 先只带耗时小字呈现，授权诊断随后异步补齐（见上）。
            standingDiag = timingText,
            presentedAtMs = System.currentTimeMillis(),
            presentationDetail = presentationDetail,
            reciprocalConsent = payload.reciprocalConsent,
        )
        // 多个请求排队逐个弹，不互相覆盖；同意处理在途的也
        // 排队等晋级重判定。排队过期的在轮询里回执
        // TIMED_OUT 清掉（不再静默丢弃让申请方干等）。
        synchronized(incomingQueue) {
            if (_state.value.incoming == null &&
                !_state.value.consentProcessing
            ) {
                _state.update { it.copy(incoming = incomingUi) }
            } else {
                incomingQueue.add(incomingUi)
            }
        }
        // 任务 E：弹窗已呈现后再异步上报 WOKEN 回执，旧实现
        // 等回执往返完成才把弹窗放进界面状态，白等一轮隧道
        // 往返。回执串行链保证同意/拒绝回执不抢跑 WOKEN。
        managerScope.launch {
            reportReceipt(commandId, "WOKEN", presentationDetail)
        }
        managerScope.launch {
            val fullDiag = computeStandingDiag()
            synchronized(incomingQueue) {
                val current = _state.value.incoming
                if (current?.commandId == commandId) {
                    _state.update {
                        it.copy(
                            incoming = current.copy(
                                standingDiag = fullDiag,
                            ),
                        )
                    }
                } else {
                    val index = incomingQueue.indexOfFirst {
                        it.commandId == commandId
                    }
                    if (index >= 0) {
                        incomingQueue[index] =
                            incomingQueue[index].copy(
                                standingDiag = fullDiag,
                            )
                    }
                }
            }
        }
    }

    /**
     * 提醒被主人划掉（deleteIntent，阶段44-1）：回告申请方
     * 「划掉未处理、不等于拒绝」；应用内同意弹窗保留，
     * 未处理再次提醒与到期超时拒绝照常。
     */
    fun onInteropRequestNotificationDismissed(commandId: String) {
        val known = _state.value.incoming?.commandId == commandId ||
            synchronized(incomingQueue) {
                incomingQueue.any { it.commandId == commandId }
            }
        if (!known) return
        managerScope.launch {
            reportReceipt(commandId, "WOKEN", "prompt_dismissed")
        }
    }

    /** 未处理再次提醒已发阶段（commandId+阶段），防轮询重复轰炸。 */
    private val remindedStages = mutableSetOf<String>()

    private val peerEphemeralKeys = ConcurrentHashMap<String, String>()
    private val incomingQueue = mutableListOf<IncomingRequestUi>()

    /**
     * 当前弹窗处理完后，晋级排队中的下一个未过期请求。
     * 晋级时按最新长期授权重判定（排队期间主人可能刚同意
     * 上一个请求开通/补齐全量，或在设置里关了项）：
     * - 命中长期授权：直接开始，不再弹第二个同意窗
     *   （系统截屏/屏幕/权限确认仍按系统规则）；
     * - 已撤销/逐项关闭/不在时间段：静默拒绝回执，不弹窗；
     * - 无授权或授权失效待补齐：弹同意窗，轮到时重新发
     *   提醒（首发提醒可能已是几分钟前、早被划掉）并回告
     *   申请方提醒已弹出。
     * 通话不走长期授权重判定，照常响铃等亲手接听。
     * 排队过期的由轮询 checkOutgoingTimeouts 回执
     * TIMED_OUT，这里只做兜底过滤。
     * [onlyIfNoCurrent] 为 true 时已有未处理弹窗（同意处理
     * 期间新到的来电等）不覆盖它，排队请求等它处理完再晋级。
     */
    private fun promoteNextIncoming(onlyIfNoCurrent: Boolean = false) {
        if (onlyIfNoCurrent && _state.value.incoming != null) return
        while (true) {
            val now = System.currentTimeMillis()
            // 同意处理在途时非通话排队请求不晋级：授权尚未
            // 落盘，重判定必然未命中又弹窗；等同意处理完的
            // finally 再晋级。通话排队照常响铃不等。
            val headPeek = synchronized(incomingQueue) {
                incomingQueue.firstOrNull { it.expiresAtMs > now }
            }
            if (_state.value.consentProcessing &&
                headPeek != null && !headPeek.scope.isCall
            ) {
                return
            }
            val next = synchronized(incomingQueue) {
                incomingQueue.removeAll { it.expiresAtMs <= now }
                val head = incomingQueue.firstOrNull()
                if (head != null) incomingQueue.remove(head)
                _state.update { it.copy(incoming = null) }
                head
            } ?: return
            if (!next.scope.isCall) {
                val key = sessionKey(next.peerDeviceId, next.scope)
                val session = sessions[key]
                if (session == null ||
                    session.commandId != next.commandId
                ) {
                    // 会话已被同项新请求取代/已停止：旧排队请求
                    // 不再呈现，继续晋级下一个，不留僵尸弹窗。
                    continue
                }
                val decision = runCatching {
                    standingAuthorizer().evaluate(
                        granteeDeviceId = next.peerDeviceId,
                        commandScope = next.scope,
                        saveRequested = next.saveRequested,
                        now = now,
                    )
                }.getOrNull()
                if (decision is StandingAuthorizer.Decision.AutoExecute) {
                    runCatching {
                        CategoryNotifiers.cancelInteropRequest(
                            context(), next.commandId,
                        )
                    }
                    val ticket = decision.ticket
                    managerScope.launch {
                        val result = runCatching {
                            approveIncoming(
                                session = session,
                                durationMs = (ticket.expiresAt - now)
                                    .coerceAtLeast(60_000),
                                saveAllowed = ticket.saveAllowed,
                                standingTicket = ticket,
                                standingGrant = decision.grant,
                                standingHit = true,
                                standingDiag = L10n.t("授权诊断：排队请求晋级时") +
                                    L10n.t("已命中长期授权，免确认自动开始"),
                            )
                        }
                        if (result.isSuccess) {
                            audit(
                                next.peerDeviceId, next.scope,
                                AuditAction.GRANTED,
                                L10n.tp(L10n.t("长期授权自动同意"), (scopeTitle(next.scope))) +
                                    L10n.t("（排队晋级重判定），直接开始"),
                            )
                        } else {
                            sessions.remove(key)
                            peerEphemeralKeys.remove(key)
                            reportReceipt(
                                next.commandId, "FAILED",
                                "standing auto-execute failed",
                            )
                            audit(
                                next.peerDeviceId, next.scope,
                                AuditAction.REJECTED,
                                L10n.t("长期授权自动执行失败，未开始"),
                            )
                        }
                    }
                    continue
                }
                val rawGrant = rawStandingGrant(next.peerDeviceId)
                val promptForConsent = SharingFeatureSwitches
                    .shouldPromptForConsent(
                        grant = rawGrant,
                        now = now,
                        grantVerified = rawGrant?.let { grant ->
                            runCatching {
                                StandingGrantRepository(context())
                                    .verify(grant)
                            }.getOrDefault(false)
                        } ?: false,
                    )
                if (rawGrant != null && !promptForConsent) {
                    val rejectCode = SharingFeatureSwitches
                        .silentRejectCode(rawGrant, next.scope, now)
                        ?: SharingFeatureSwitches.REJECT_STANDING_INVALID
                    sessions.remove(key)
                    peerEphemeralKeys.remove(key)
                    runCatching {
                        CategoryNotifiers.cancelInteropRequest(
                            context(), next.commandId,
                        )
                    }
                    managerScope.launch {
                        reportReceipt(
                            next.commandId, "REJECTED", rejectCode,
                        )
                    }
                    audit(
                        next.peerDeviceId, next.scope,
                        AuditAction.REJECTED,
                        L10n.tp((scopeTitle(next.scope)), L10n.t("请求未开始")) +
                            L10n.tp("（", (rejectCode), L10n.t("，排队晋级重判定），未弹窗")),
                    )
                    continue
                }
            }
            _state.update { it.copy(incoming = next) }
            // 同阶段52口径：前台应用内弹窗已呈现不发通知，
            // 后台才重发提醒拉同意页。
            val presentation = if (isAppInForeground()) {
                CategoryNotifiers.InteropRequestPresentation
                    .IN_APP_FOREGROUND
            } else {
                runCatching {
                    CategoryNotifiers.notifyInteropRequest(
                        context(), next.commandId, next.expiresAtMs,
                        reminder = true,
                    )
                }.getOrElse {
                    CategoryNotifiers.InteropRequestPresentation.SHOW_FAILED
                }
            }
            managerScope.launch {
                reportReceipt(
                    next.commandId, "WOKEN", presentation.receiptDetail,
                )
            }
            return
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
                // 本机权威存储 + Ed25519 验签防文件篡改（与 relay 同步
                // 同一把长期授权身份钥匙）；验不过按未命中回到弹窗
                // （fail-closed），绝不因验签出错自动执行。
                runCatching { StandingIdentityStore(context()).verify(grant) }
                    .getOrDefault(false)
            },
            auditLog = auditLog,
        )
    }

    /**
     * 弹窗点「同意」：无逐项关闭时一次同意全部功能 + 保存，
     * 不再逐项点；已明确关闭的项只同意这一次、不重开（见下）。
     * 先开通/补齐全功能常设授权（十二项全开 + 保存开、直至撤销、全天，
     * 签名落盘 + 同步 relay，复用 StandingGrantRepository；已有部分/
     * 限时/验签不过的旧授权一并补齐修复，见 ensureAllStanding），
     * 之后对方十二项任意功能免弹（系统弹窗仍按系统规则），想关哪项
     * 事后在设置里逐项关。保存随同意一并获准
     * （[saveAllowed] 入参保留兼容，实际恒 true；对方没申请保存的旧版本
     * 请求本次仍只看不存，保存权限从下一次请求起生效）。
     * 常设授权生成失败不挡本次已同意的会话，但必须弹窗如实告知。
     */
    fun approveIncoming(durationMs: Long, saveAllowed: Boolean) {
        val incoming = _state.value.incoming ?: return
        val key = sessionKey(incoming.peerDeviceId, incoming.scope)
        val session = sessions[key] ?: return
        session.approveClickedAtMs = System.currentTimeMillis()
        runCatching {
            CategoryNotifiers.cancelInteropRequest(context(), incoming.commandId)
        }
        // 先清当前弹窗、不立即晋级排队请求：本次同意开通/
        // 补齐的长期授权落盘后，排队请求晋级时按最新授权
        // 重判定（见 promoteNextIncoming），已授权的直接
        // 开始、不再弹第二个同意窗。旧实现立即晋级，排队
        // 请求在授权落盘前就呈现，必然再弹一次。
        // 唤起页据 consentProcessing 不提前 finish（见
        // InteropUiState.consentProcessing）：授权生成/投递
        // 完成前保持前台，grant/ready 到达直接开始，不再
        // 关页回后台又挂起等再次打开。
        _state.update {
            it.copy(incoming = null, consentProcessing = true)
        }
        managerScope.launch {
            try {
            runCatching {
                if (session.scope.isCall) {
                    // 接听通话：只签发本次通话票据（最长 4 小时、
                    // 不保存），不开通/补齐长期授权、不互惠；
                    // 入参 durationMs/saveAllowed 一律不认，
                    // 防界面误传把接听变成授权开通。
                    approveIncoming(
                        session = session,
                        durationMs = CallPolicy.CALL_TICKET_MS,
                        saveAllowed = false,
                        standingTicket = null,
                        standingGrant = null,
                        standingHit = false,
                        standingDiag = L10n.t("已接听通话（每次亲手接听，") +
                            L10n.t("不开通长期授权，不保存通话内容）"),
                    )
                    return@runCatching
                }
                val existingGrant = rawStandingGrant(session.peerDeviceId)
                if (SharingFeatureSwitches.hasExplicitClosures(existingGrant)) {
                    // 防御：弹窗期间主人在共享设置关了项（或已有
                    // 逐项关闭记录）时，只同意这一次，不重新打开、
                    // 不补齐全部授权，开关保持原样；之后关闭项
                    // 请求静默拒绝、不再弹窗。保存只认生效中授权
                    // 的保存开关与本次申请的交集，撤销后不保存。
                    val grant = existingGrant
                    val saveOnce = incoming.saveRequested &&
                        SharingFeatureSwitches.isActive(
                            grant, System.currentTimeMillis(),
                        ) && grant?.saveAllowed == true
                    approveIncoming(
                        session = session,
                        durationMs = durationMs,
                        saveAllowed = saveOnce,
                        standingTicket = null,
                        standingGrant = grant,
                        standingHit = false,
                        standingDiag = L10n.t("授权诊断：本次只同意这一次，你逐项") +
                            L10n.t("关掉的功能保持关闭，没有被补齐打开；之后") +
                            L10n.t("关闭项请求直接不开始、不弹窗"),
                    )
                    return@runCatching
                }
                val ensured = ensureAllStanding(session.peerDeviceId, session.scope)
                // 竞态：先查无关闭、ensure 前主人关了项被中央
                // 拦截时，本次只同意这一次，保存只认现行生效
                // 授权保存开关与本次申请的交集，不借同意扩大。
                val blockedGrant = if (ensured.blockedByExplicitClosures) {
                    rawStandingGrant(session.peerDeviceId)
                } else {
                    null
                }
                approveIncoming(
                    session = session,
                    durationMs = durationMs,
                    saveAllowed = if (ensured.blockedByExplicitClosures) {
                        incoming.saveRequested &&
                            SharingFeatureSwitches.isActive(
                                blockedGrant, System.currentTimeMillis(),
                            ) && blockedGrant?.saveAllowed == true
                    } else {
                        true
                    },
                    standingTicket = null,
                    standingGrant = ensured.grant ?: blockedGrant,
                    standingHit = false,
                    // 失败明示具体原因（签名/落盘/拒绝哪一步），不再
                    // 用通用文案覆盖 ensure 里的具体诊断；界面同时
                    // 显示「重试保存长期授权」按钮（standingRetryPeerId）。
                    standingDiag = when {
                        ensured.grant != null ->
                            L10n.t("授权诊断：本次未命中已手动同意，已开通/补齐长期授权，") +
                                L10n.t("下次进入免确认自动开始")
                        ensured.blockedByExplicitClosures ->
                            L10n.t("授权诊断：本次只同意这一次，你逐项关掉的") +
                                L10n.t("功能保持关闭，没有被补齐打开")
                        else ->
                            L10n.t("授权诊断：本次手动同意，但长期授权未保存成功") +
                                "（${ensured.error ?: L10n.t("未知错误")}），" +
                                L10n.t("下次仍需对方同意；可点「重试保存长期授权」再试")
                    },
                )
            }.onFailure { error ->
                notice(L10n.tp(L10n.t("同意失败："), (error.message ?: L10n.t("请重试"))))
                reportReceipt(session.commandId, "FAILED", "approve failed")
            }
            } finally {
                _state.update { it.copy(consentProcessing = false) }
                // 本次授权已落盘（或已失败）再晋级排队请求，
                // 晋级时按最新授权重判定直接开始/静默拒绝/弹窗；
                // 处理期间新到的未处理弹窗不被覆盖。
                promoteNextIncoming(onlyIfNoCurrent = true)
            }
        }
    }

    /** 本机发给 [peerDeviceId] 的常设授权原始记录（含墓碑）；无记录 null。 */
    private fun rawStandingGrant(peerDeviceId: String): StandingGrant? =
        runCatching { StandingGrantRepository(context()).load(peerDeviceId) }
            .getOrNull()

    /** 授权是否已是「一次同意」全量形态且验签通过（免弹前提）。 */
    private fun isFullStanding(
        repository: StandingGrantRepository,
        grant: StandingGrant,
        now: Long,
    ): Boolean =
        !grant.revoked && !grant.isExpiredAt(now) && now >= grant.issuedAt &&
            grant.scopes.containsAll(StandingGrant.STANDING_SCOPES) &&
            grant.saveAllowed &&
            grant.validity == StandingValidity.UNTIL_REVOKED &&
            grant.allowedTimeWindow == null &&
            grant.validate(requireSignature = true).isEmpty() &&
            repository.verify(grant)

    /**
     * 一次同意开通/补齐全功能常设授权（十二项全开 + 保存开、直至撤销、
     * 全天）。
     *
     * 根因修复：旧实现「已有生效授权直接返回、不扩大」——真机上若先
     * 有一份部分授权（旧版设置只开几项 / 30 天档 / 限时间段 / 保存关 /
     * 签名验不过），未开项每次判定 NOT_GRANTED/EXPIRED/
     * OUTSIDE_TIME_WINDOW/NO_GRANT 弹窗，同意后又原样返回旧授权，
     * 永远补不齐、永远弹窗。现在同意即经 repository.save 改版补齐
     * （version+1、重签名、清时间段、换长期档），
     * 之后十二项全免弹；想关哪项事后在共享设置/长期授权里
     * 逐项关（关掉的项不再自动共享，同意只同意这一次不重开；
     * 其余项继续免弹）。逐项关闭/已撤销在本函数入口中央拦截
     * （不只靠调用方先查）：同意竞态、互惠竞态、以及保存失败
     * 后主人才关项再点「重试保存」都不会把关掉的项补齐重开、
     * 不会复活已撤销授权；想恢复由主人在共享设置手动打开。
     * 已是全量且验签通过才直接返回，不无谓改版。
     * 保存失败返回 null 并弹窗告知，本次会话照常开始。
     */
    /** 一次同意开通结果：成功带授权，失败带具体原因（界面明示+可重试）。 */
    private data class StandingEnsureResult(
        val grant: StandingGrant?,
        val error: String? = null,
        /** 因逐项关闭/已撤销被中央拦截（非保存失败，不留重试按钮）。 */
        val blockedByExplicitClosures: Boolean = false,
    )

    /**
     * 手动重试保存长期授权（诊断小字旁按钮）：不依赖会话，
     * 按对方 deviceId 重走开通/补齐全链路；成功清重试标记，
     * 失败保留按钮并明示新原因。
     */
    fun retryStandingSave(peerDeviceId: String) {
        if (peerDeviceId.isBlank()) return
        managerScope.launch {
            val ensured = ensureAllStanding(peerDeviceId, scope = null)
            if (ensured.grant != null) {
                notice(L10n.t("长期授权已保存成功，下次对方进入免确认自动开始"))
            }
        }
    }

    private fun ensureAllStanding(
        peerDeviceId: String,
        scope: ConsentScope?,
        reciprocal: Boolean = false,
    ): StandingEnsureResult {
        val repository = StandingGrantRepository(context())
        val now = System.currentTimeMillis()
        val existing = rawStandingGrant(peerDeviceId)
        if (SharingFeatureSwitches.hasExplicitClosures(existing)) {
            // 中央防重开（见函数注释）：调用方先查之后主人又
            // 关项/撤销的竞态、保存失败后关项再点重试，都在
            // 这里拦下，不落盘、不留重试按钮，开关保持原样。
            val reason = L10n.t("你已逐项关闭或撤销长期授权，没有自动") +
                L10n.t("重新打开；想恢复请在共享设置手动打开")
            audit(
                peerDeviceId, scope ?: ConsentScope.LOCATION_SHARE,
                AuditAction.GRANTED,
                "standing:" +
                    (if (reciprocal) "reciprocal" else "one-consent") +
                    "-blocked-explicit-closures",
            )
            _state.update {
                it.copy(
                    standingDiag = L10n.tp(L10n.t("授权诊断："), (reason)),
                    standingRetryPeerId = null,
                )
            }
            notice(reason)
            return StandingEnsureResult(
                grant = null,
                error = reason,
                blockedByExplicitClosures = true,
            )
        }
        if (existing != null && isFullStanding(repository, existing, now)) {
            _state.update {
                it.copy(
                    standingDiag = L10n.t("授权诊断：已是全功能授权 ") +
                        L10n.tp("v", (existing.version), L10n.t(" · 已开 ")) +
                        L10n.tp((existing.scopes.size), "/", (StandingGrant.STANDING_SCOPES.size), L10n.t(" 项 · 保存开 · ")) +
                        L10n.t("验签通过，下次请求免弹"),
                    standingRetryPeerId = null,
                )
            }
            return StandingEnsureResult(existing)
        }
        // 保存失败自动再试一轮（仓储内已有版本冲突/身份自愈，
        // 这里兜瞬时落盘失败）；两轮都失败才明示具体原因 +
        // 保留手动重试按钮，绝不只剩通用文案。
        var lastError: String? = null
        repeat(2) { attempt ->
            val grant = runCatching {
                repository.save(
                    peerDeviceId = peerDeviceId,
                    scopes = StandingGrant.STANDING_SCOPES.toSet(),
                    saveAllowed = true,
                    validity = StandingValidity.UNTIL_REVOKED,
                    timeWindow = null,
                )
            }.getOrElse { error ->
                lastError = error.message ?: error.javaClass.simpleName
                audit(
                    peerDeviceId, scope ?: ConsentScope.LOCATION_SHARE,
                    AuditAction.GRANTED,
                    "standing:" +
                        (if (reciprocal) "reciprocal" else "one-consent") +
                        "-create-failed attempt=${attempt + 1} $lastError",
                )
                null
            }
            if (grant != null) {
                audit(
                    peerDeviceId, scope ?: ConsentScope.LOCATION_SHARE,
                    AuditAction.GRANTED,
                    "standing:" +
                        (if (reciprocal) "reciprocal-" else "one-consent-") +
                        (if (existing == null) "created" else "expanded") +
                        " grantId=${grant.grantId} version=${grant.version} " +
                        "scopes=all saveAllowed=true",
                )
                // 落盘后自检：按判定口径核对下次是否命中，结果进诊断，
                // 不等对方下一次请求才发现没生效。
                val hit = isFullStanding(
                    repository, grant, System.currentTimeMillis(),
                ) && (scope == null || scope in grant.scopes)
                _state.update {
                    it.copy(
                        standingDiag = L10n.t("授权诊断：") +
                            (if (reciprocal) L10n.t("互惠") else "") +
                            (if (existing == null) L10n.t("已开通") else L10n.t("已补齐")) +
                            L10n.tp(L10n.t("全功能授权 v"), (grant.version), L10n.t(" · 已开 ")) +
                            L10n.tp((grant.scopes.size), "/", (StandingGrant.STANDING_SCOPES.size), L10n.t(" 项 · 保存开 · ")) +
                            if (hit) {
                                L10n.t("自检命中，下次请求免弹")
                            } else {
                                L10n.t("自检未命中，请点重试保存长期授权")
                            },
                        standingRetryPeerId = if (hit) null else peerDeviceId,
                    )
                }
                // 同步 relay 不挡会话开始；失败如实弹窗（本机已生效，
                // 一次授权持续有效不依赖 relay 同步结果）。
                managerScope.launch {
                    val sync = runCatching { repository.sync(grant) }.getOrNull()
                    if (sync is app.paralino.android.interop.standing.StandingSyncResult.Failed) {
                        notice(L10n.t("全功能授权已保存在本机并生效，但") + sync.message)
                    }
                }
                return StandingEnsureResult(grant)
            }
        }
        val reason = lastError ?: L10n.t("未知错误")
        _state.update {
            it.copy(
                standingDiag = L10n.t("授权诊断：") +
                    (if (reciprocal) L10n.t("互惠") else "") +
                    L10n.tp(L10n.t("全功能授权保存失败（"), (reason), "），") +
                    if (reciprocal) {
                        L10n.t("对方暂时还不能直接查看你；可点「重试保存长期授权」再试")
                    } else {
                        L10n.t("下次还会弹窗；可点「重试保存长期授权」再试")
                    },
                standingRetryPeerId = peerDeviceId,
            )
        }
        notice(
            if (reciprocal) {
                L10n.tp(L10n.t("对方已同意，但互惠授权没保存成功（"), (reason), "），") +
                    L10n.t("对方暂时还不能直接查看你；可在互通页点") +
                    L10n.t("「重试保存长期授权」再试")
            } else {
                L10n.tp(L10n.t("本次已同意，但全功能授权没保存成功（"), (reason), "），") +
                    L10n.t("下次对方请求还会弹窗；可在互通页点「重试保存长期授权」")
            },
        )
        return StandingEnsureResult(grant = null, error = reason)
    }

    /**
     * 发起申请前是否须弹互惠确认（阶段46-C）：互惠将新建或
     * 补齐时为 true，界面先明示「对方同意后也有权查看你」
     * 并经申请方点确认才发送；互惠已建立、或机主已逐项关闭
     * 与撤销（本次申请不扩大对方权限）时为 false，不打扰。
     * 本机无上下文或读取失败按需要确认处理（宁可多明示一次，
     * 不在未明示时扩大授权）。
     */
    fun reciprocalConfirmNeeded(peerDeviceId: String): Boolean {
        if (peerDeviceId.isBlank()) return false
        return runCatching {
            val repository = StandingGrantRepository(context())
            val existing = rawStandingGrant(peerDeviceId)
            val fullVerified = existing != null && isFullStanding(
                repository,
                existing,
                System.currentTimeMillis(),
            )
            ReciprocalConsentPolicy.confirmNeededBeforeRequest(
                existing,
                fullVerified,
            )
        }.getOrDefault(true)
    }

    /**
     * 互惠授权生成（阶段46-C）：对方同意回传已在本机验签
     * 通过后调用，申请方本机自动签发给对方的同等常设授权
     * （十二项全开 + 保存开、直至撤销、全天），与一次同意
     * 全授权同一份记录、同一签名与 relay 同步链路。对方
     * 之后申请查看申请方时长期授权命中免弹（截屏与屏幕的
     * 安卓系统确认仍每次必弹）。
     *
     * 机主已逐项关闭或全部撤销时不生成、不重开任何一项
     * （撤销权优先），只写审计；生成成功弹窗明示对方现在
     * 也可查看自己及关闭入口；失败由 ensureAllStanding
     * 明示原因并留重试入口，本次会话照常。
     */
    private fun ensureReciprocalStanding(
        peerDeviceId: String,
        peerName: String,
        scope: ConsentScope,
    ) {
        val repository = StandingGrantRepository(context())
        val existing = rawStandingGrant(peerDeviceId)
        val fullVerified = existing != null && isFullStanding(
            repository,
            existing,
            System.currentTimeMillis(),
        )
        when (
            ReciprocalConsentPolicy.decide(existing, fullVerified)
        ) {
            ReciprocalConsentPolicy.Decision.SKIP_EXPLICIT_CLOSURES -> {
                audit(
                    peerDeviceId, scope, AuditAction.GRANTED,
                    "standing:reciprocal-skipped-explicit-closures " +
                        L10n.t("机主已逐项关闭或撤销，互惠不自动重开，") +
                        L10n.t("对方只能看仍开着的项"),
                )
            }
            ReciprocalConsentPolicy.Decision.ALREADY_FULL -> {
                audit(
                    peerDeviceId, scope, AuditAction.GRANTED,
                    "standing:reciprocal-already-full " +
                        L10n.t("互惠授权已建立，对方可直接查看我全部已授权功能"),
                )
            }
            ReciprocalConsentPolicy.Decision.CREATE,
            ReciprocalConsentPolicy.Decision.EXPAND -> {
                val ensured = ensureAllStanding(
                    peerDeviceId,
                    scope,
                    reciprocal = true,
                )
                if (ensured.grant != null) {
                    notice(
                        L10n.tp(L10n.t("互惠共享已开通："), (peerName), L10n.t("已同意，")) +
                            L10n.t("同时也有权查看你的全部已授权功能并保存，") +
                            L10n.t("之后可直接查看你、不再弹同意窗") +
                            L10n.t("（截屏与屏幕仍会弹你手机的安卓系统确认）。") +
                            L10n.t("不想让对方看哪项，在共享设置逐项关闭即可，") +
                            L10n.t("关后对方立即不能看该项。"),
                    )
                }
            }
        }
    }

    /**
     * 常设授权判定诊断文案（界面小字 + 审计）：命中/未命中、原因、
     * 本机授权摘要（版本/已开项数/保存/验签/对方设备尾号）。
     * 只露尾号不露完整 deviceId。NO_GRANT 细分：无记录（附本机已有
     * 授权的对方尾号，deviceId 变化一眼可见）/ 记录不完整 / 验签不过 /
     * 落盘文件损坏。
     */
    private fun standingDiagText(
        peerDeviceId: String,
        scope: ConsentScope,
        decision: StandingAuthorizer.Decision?,
        error: String?,
    ): String {
        val tail = peerDeviceId.takeLast(6)
        if (error != null) {
            return L10n.tp(L10n.t("授权诊断：未命中（判定出错："), (error), L10n.t("）· 对方尾号 "), (tail), " · ") +
                L10n.t("本次同意口径以弹窗明示为准")
        }
        val repository = StandingGrantRepository(context())
        val grant = rawStandingGrant(peerDeviceId)
        val summary = if (grant == null) {
            val tails = runCatching { repository.issuedGranteeTails() }
                .getOrDefault(emptyList())
            val readable = runCatching { repository.storeReadable() }
                .getOrDefault(true)
            when {
                !readable -> L10n.t("本机授权文件损坏读不出")
                tails.isEmpty() -> L10n.t("本机无授权记录")
                else -> L10n.t("本机无此设备授权（已有授权对方尾号 ") +
                    tails.joinToString("、") + L10n.t("，可能对方换了设备/重装）")
            }
        } else {
            val problems = grant.validate(requireSignature = true)
            val verified = repository.verify(grant)
            L10n.tp(L10n.t("本机授权 v"), (grant.version), L10n.t(" · 已开 "), (grant.scopes.size), "/") +
                L10n.tp((StandingGrant.STANDING_SCOPES.size), L10n.t(" 项 · ")) +
                L10n.tp(L10n.t("保存"), (if (grant.saveAllowed) L10n.t("开") else L10n.t("关")), " · ") +
                when {
                    problems.isNotEmpty() -> L10n.t("记录不完整")
                    !verified -> L10n.t("验签不过")
                    grant.revoked -> L10n.t("已撤销")
                    grant.isExpiredAt(System.currentTimeMillis()) -> L10n.t("已过期")
                    grant.allowedTimeWindow != null -> L10n.t("限时间段")
                    else -> L10n.t("验签通过")
                }
        }
        return when (decision) {
            is StandingAuthorizer.Decision.AutoExecute ->
                L10n.tp(L10n.t("授权诊断：已命中免弹 · "), (summary), L10n.t(" · 对方尾号 "), (tail))
            is StandingAuthorizer.Decision.NeedConfirmation -> {
                val reason = when (decision.reason) {
                    StandingAuthorizer.Reason.NO_GRANT -> L10n.t("无有效授权")
                    StandingAuthorizer.Reason.NOT_GRANTED ->
                        L10n.tp("「", (scopeTitle(scope)), L10n.t("」已关闭"))
                    StandingAuthorizer.Reason.SAVE_NOT_ALLOWED -> L10n.t("未允许保存")
                    StandingAuthorizer.Reason.EXPIRED ->
                        L10n.t("授权已过期或未生效（检查手机时间）")
                    StandingAuthorizer.Reason.OUTSIDE_TIME_WINDOW ->
                        L10n.t("不在允许时间段内")
                    StandingAuthorizer.Reason.REVOKED ->
                        L10n.t("授权已撤销（全部已关闭）")
                }
                // 已有逐项关闭：未命中静默拒绝不弹窗；无关闭的
                // 首次同意才补齐全开、之后永不弹窗。
                val closed = decision.reason ==
                    StandingAuthorizer.Reason.NOT_GRANTED ||
                    decision.reason == StandingAuthorizer.Reason.REVOKED ||
                    SharingFeatureSwitches.hasExplicitClosures(grant)
                L10n.tp(L10n.t("授权诊断：未命中（"), (reason), "）· ", (summary), L10n.t(" · 对方尾号 "), (tail), " · ") +
                    if (closed) {
                        L10n.t("已关闭项请求直接不开始、不弹窗（申请方明示已关闭）")
                    } else {
                        L10n.t("本次同意将补齐十二项全开")
                    }
            }
            null -> L10n.tp(L10n.t("授权诊断：未命中（判定无结果）· "), (summary), L10n.t(" · 对方尾号 "), (tail))
        }
    }

    /** 对方授权镜像落盘 + 点亮图标状态（仅显示，见 [InteropUiState.peerStanding]）。 */
    private fun rememberPeerStanding(peerDeviceId: String, wireNames: List<String>) {
        val scopes = wireNames.mapNotNull { ConsentScope.fromWireName(it) }.toSet()
        if (scopes.isEmpty()) return
        runCatching {
            context().getSharedPreferences(PEER_STANDING_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(peerDeviceId, scopes.joinToString(",") { it.wireName })
                .apply()
        }
        _state.update { it.copy(peerStanding = it.peerStanding + (peerDeviceId to scopes)) }
    }

    private fun loadPeerStanding(): Map<String, Set<ConsentScope>> = runCatching {
        context().getSharedPreferences(PEER_STANDING_PREFS, Context.MODE_PRIVATE)
            .all
            .mapNotNull { (peerDeviceId, raw) ->
                val scopes = (raw as? String)
                    ?.split(",")
                    ?.mapNotNull { ConsentScope.fromWireName(it.trim()) }
                    ?.toSet()
                    .orEmpty()
                if (scopes.isEmpty()) null else peerDeviceId to scopes
            }
            .toMap()
    }.getOrDefault(emptyMap())

    private suspend fun approveIncoming(
        session: Session,
        durationMs: Long,
        saveAllowed: Boolean,
        standingTicket: ConsentGrant?,
        standingGrant: StandingGrant? = null,
        standingHit: Boolean = false,
        standingDiag: String = "",
    ) {
        val now = System.currentTimeMillis()
        // 长期授权免弹路没有点同意时刻，以开始同意处理计时。
        if (session.approveClickedAtMs == 0L) {
            session.approveClickedAtMs = now
        }
        if (now >= session.requestExpiresAtMs) {
            reportReceipt(session.commandId, "TIMED_OUT", "request expired before approve")
            audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("请求已过期，暂未同意（不是对方明确拒绝）"))
            sessions.remove(session.key)
            return
        }
        // 阶段44-2 共享方源头执行（防改观看端客户端绕过）：
        // - 麦克风硬门禁：请求方未付费直接拒绝，不开始采集；
        // - 摄像头/实时屏幕：未付费不拒绝，但档位钳到流畅档，
        //   请求载荷带高档也不生效；付费后按请求档位（默认起）。
        // 相册 6 张上限在 sendAlbumIndex 源头执行；截屏阶段45-A
        // 起不收费、完整显示。以上都不替代对方同意：
        // 本函数只在已同意/长期授权命中后调用。
        if (BillingFeatureSwitch.ENABLED &&
            session.scope == ConsentScope.MIC_LIVE &&
            !peerEntitled(session, session.scope)
        ) {
            reportReceipt(session.commandId, "FAILED", "peer entitlement invalid")
            audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("请求方未付费解锁麦克风"))
            notice(L10n.tp((session.peerName), L10n.t("尚未付费解锁麦克风，本次请求未开始")))
            sessions.remove(session.key)
            return
        }
        if (BillingFeatureSwitch.ENABLED &&
            videoQualityGroup(session.scope) != null &&
            session.videoQuality != VideoQualityTier.SMOOTH &&
            !peerEntitled(session, session.scope)
        ) {
            session.videoQuality = VideoQualityTier.SMOOTH
            audit(
                session.peerDeviceId, session.scope, AuditAction.STARTED,
                L10n.t("请求方未付费，清晰度按流畅档共享"),
            )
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
            ?: throw IllegalStateException(L10n.t("请求缺少会话密钥材料"))
        session.sessionKey = InteropSessionCrypto.deriveSessionKey(
            session.ephemeral,
            peerEphemeral,
            session.commandId,
        )
        // 阶段46-B：CONSENTED 回执异步上报，grant 不等它
        // 往返。旧实现先等回执到 relay 才组包发 grant，同意
        // 后申请方白等一轮隧道往返。回执串行链保证它排在
        // WOKEN 之后；grant 邮箱投递本身也会推进 CONSENTED，
        // 回执迟到/重复是同状态幂等，不影响状态机。
        managerScope.launch {
            reportReceipt(session.commandId, "CONSENTED", "")
        }
        audit(
            session.peerDeviceId, session.scope, AuditAction.GRANTED,
            if (session.scope.isCall) {
                L10n.tp(L10n.t("接听"), (scopeTitle(session.scope)), L10n.t("（不保存通话内容，")) +
                    L10n.t("不开通长期授权）")
            } else {
                L10n.tp(L10n.t("同意"), (scopeTitle(session.scope)), L10n.t("，保存"), (if (ticket.saveAllowed) L10n.t("已获准") else L10n.t("未获准（只看不存）")))
            } +
                if (session.scope.isCall) {
                    ""
                } else if (session.reciprocalConsent) {
                    L10n.t("；互惠共享：我也有权查看申请方全部已授权功能") +
                        L10n.t("（互惠授权由申请方手机本机自动签发）")
                } else {
                    L10n.t("；本次为自动监测请求，不产生互惠授权")
                },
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
        session.approvedAtMs = System.currentTimeMillis()
        refreshSharingActivityNotification()
        val unsignedGrant = GrantPayload(
            commandId = session.commandId,
            ticket = ticket,
            ephemeralPublicKey = InteropSessionCrypto.encodePublicKey(session.ephemeral.public),
            // 显示镜像：对方据此把已授权功能图标点亮粉红（不作放行依据）。
            standingScopes = standingGrant?.scopes
                ?.map { it.wireName }?.sorted().orEmpty(),
            standingSaveAllowed = standingGrant?.saveAllowed ?: false,
            standingHit = standingHit,
            standingDiag = standingDiag,
        )
        val grant = unsignedGrant.copy(
            signatureBase64 = identityStore.signBase64(unsignedGrant.canonicalBytes()),
        )
        // 第71阶段：grant（含票据）加密给申请方设备，relay
        // 邮箱/信令只见密文；对方旧版没加密钥才明文兼容。
        val grantJson = encryptForPeer(
            session.peerDeviceId,
            json.encodeToString(grant),
            "interop-grant\n${session.commandId}",
        )
        // grant 双路投递：WS 信令 + relay 命令邮箱。旧实现只有 WS
        // 房间一路，房间名由双方 deviceId 派生，代表/实际 id 不一
        // 致、僵尸连接、隧道断开任一发生 grant 就静默丢失：申请方
        // GRANT_NOT_RECEIVED 显示未接通，这边却照常开始采集共享
        // 计时（截图现象）。邮箱按 commandId 投递，不依赖房间，
        // 申请方轮询命令状态即可取到并验签。
        // 任务 E：grant 双路并行投递，旧实现先等 WS（未打开时
        // 最多等 4 秒）再发邮箱，同意后申请方还要干等。
        val (wsSent, mailboxSent) = coroutineScope {
            val wsDeferred = async {
                runCatching {
                    sendSignaling(
                        session.peerDeviceId,
                        InteropMessageType.SESSION_GRANT,
                        grantJson,
                    )
                }.getOrDefault(false)
            }
            val mailboxDeferred = async {
                runCatching {
                    relayPost(
                        "/command/${encode(session.commandId)}/grant",
                        buildJsonObject { put("payload", grantJson) },
                    )
                    true
                }.getOrDefault(false)
            }
            wsDeferred.await() to mailboxDeferred.await()
        }
        if (!wsSent && !mailboxSent) {
            diag(
                session, DiagStage.FAILED, DiagCode.SEND_FAILED,
                L10n.t("授权没发出去（信令与服务器邮箱都失败），已停止共享，请检查网络后让对方重新进入"),
            )
            notice(L10n.t("已同意，但授权没发出去，已停止共享，请检查网络后让对方重新进入"))
            stopSharing(session, L10n.t("授权投递失败"))
            return
        }
        val approveToGrantMs = if (session.approveClickedAtMs > 0L) {
            System.currentTimeMillis() - session.approveClickedAtMs
        } else {
            0L
        }
        Log.i(
            "InteropTiming",
            "approve scope=${session.scope.wireName} " +
                "approveToGrantMs=$approveToGrantMs " +
                "ws=$wsSent mailbox=$mailboxSent",
        )
        diag(
            session, DiagStage.CONSENTED,
            detail = L10n.t("授权已发出（") +
                (if (mailboxSent) L10n.t("服务器邮箱") else L10n.t("信令")) +
                L10n.t("），等待对方进入查看后开始共享") +
                if (approveToGrantMs > 0L) {
                    L10n.tp(L10n.t("。耗时：点同意至授权发出 "), (approveToGrantMs), "ms")
                } else {
                    ""
                },
        )
        // grant 重发兜底：对方 ready/心跳/offer 到达前每 5 秒重发
        // WS grant（邮箱已落盘，申请方轮询也能取），90 秒未进入
        // 由 checkViewerPresence 自动停止，不无限挂共享。
        session.grantResendJob?.cancel()
        session.grantResendJob = managerScope.launch {
            repeat(18) {
                delay(5_000)
                if (sessions[session.key] !== session || session.peerReady ||
                    session.lastViewerSeenMs > 0L
                ) {
                    return@launch
                }
                runCatching {
                    sendSignaling(
                        session.peerDeviceId,
                        InteropMessageType.SESSION_GRANT,
                        grantJson,
                    )
                }
            }
        }
        // 文件/语音是对方发送、本机接收，无采集，立即就绪；
        // 其余功能等申请方进入功能项（ready/心跳/offer）才开始
        // 采集，申请方没进入时本机不共享、不计时采集。
        if (session.scope == ConsentScope.FILE_SEND ||
            session.scope == ConsentScope.VOICE_MESSAGE ||
            // 通话接听后立即开本机采集（权限弹窗紧跟接听出现），
            // 不等对方 ready/offer 才开始；offer 先到已暂存，
            // 轨加好后 flushPendingOffer 接通。
            session.scope.isCall
        ) {
            maybeStartSharing(session)
        }
    }

    /**
     * 申请方已进入功能项（ready/心跳/offer 到达）才真正开始采集。
     * 幂等：重复 ready 只更新在场时间，不重复开采集。
     */
    private fun maybeStartSharing(session: Session) {
        if (session.outgoing || sessions[session.key] !== session ||
            session.stopped.get()
        ) {
            return
        }
        session.lastViewerSeenMs = System.currentTimeMillis()
        if (session.sharingStarted) return
        session.sharingStarted = true
        refreshSharingActivityNotification()
        session.grantResendJob?.cancel()
        startSharingSessionGuarded(session)
    }

    /** 启动采集的统一兜底：失败明示双方并停会话（等待前台除外）。 */
    private fun startSharingSessionGuarded(session: Session) {
        managerScope.launch {
            runCatching { startSharingSession(session) }
                .onFailure { error ->
                    // 等待主人打开应用不是失败：会话已挂起，
                    // 回前台自动继续，绝不回错误打死申请方。
                    if (session.waitingForForeground) {
                        return@launch
                    }
                    // 启动瞬间切后台被系统拒绝（前台服务/系统
                    // 弹窗拉不起）：转挂起等主人打开应用自动
                    // 继续，不回错误打死已授权会话。
                    if (!isAppInForeground() &&
                        needsForegroundToStart(session) &&
                        parkForForeground(session)
                    ) {
                        return@launch
                    }
                    val reason = L10n.tp((scopeTitle(session.scope)), L10n.t("启动失败：")) +
                        (error.message ?: L10n.t("未知错误"))
                    diag(session, DiagStage.FAILED, DiagCode.COLLECT_FAILED, reason)
                    notice(L10n.tp((reason), L10n.t("（已通知对方）")))
                    runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
                    stopSharing(session, L10n.t("启动失败"))
                }
        }
    }

    /** 本机应用是否在前台（有可见界面）。 */
    private fun isAppInForeground(): Boolean = runCatching {
        ProcessLifecycleOwner.get().lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)
    }.getOrDefault(false)

    // ------------------------------------------------ 系统动作队列

    private fun publishPendingSystemActionLocked() {
        _pendingSystemAction.value = pendingSystemActionQueue.firstOrNull()
    }

    /**
     * 系统动作入队（MediaProjection 确认/运行时权限/使用
     * 情况设置）。同会话同动作去重；入队即明示申请方
     * 「对方正在处理系统确认」，不让申请方干等无状态。
     * 看门狗：15 秒仍无人认领（主界面被法律告知/引导页
     * 挡住、宿主未挂载、应用已被切后台等），发唤起通知
     * 拉专用唤起页承接（该页自带宿主），并刷新申请方
     * 等待文案；绝不把「弹窗没拉起来」冒充主人拒绝。
     */
    private fun enqueueSystemAction(session: Session, action: SystemAction) {
        val pending = PendingSystemAction(
            action = action,
            sessionKey = session.key,
            id = systemActionSeq.incrementAndGet(),
        )
        val added = synchronized(pendingSystemActionQueue) {
            val duplicate = pendingSystemActionQueue.any {
                it.sessionKey == session.key && it.action == action
            } || inFlightSystemActions[session.key]?.action == action
            if (!duplicate) {
                pendingSystemActionQueue.addLast(pending)
                publishPendingSystemActionLocked()
            }
            !duplicate
        }
        if (!added) return
        managerScope.launch {
            runCatching {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "session.waiting-foreground",
                        sessionKey = session.commandId,
                        text = L10n.t("对方已同意，正在等待对方在手机上完成") +
                            L10n.tp(L10n.t("系统确认（"), (scopeTitle(session.scope)), "），") +
                            L10n.t("点允许后自动开始，请稍候"),
                    ),
                    quiet = true,
                )
            }
            delay(15_000)
            val stillQueued = synchronized(pendingSystemActionQueue) {
                pendingSystemActionQueue.any { it.id == pending.id }
            }
            if (!stillQueued || sessions[session.key] !== session ||
                session.stopped.get() ||
                // 只是排在另一个系统弹窗后面：宿主正在承接，
                // 轮到即拉起，不发唤起通知打扰主人。
                inFlightSystemActions.isNotEmpty()
            ) {
                return@launch
            }
            // 无人认领：唤起页承接。通知呈现如实回告申请方。
            val presentation = notifyNeedsForeground(
                session, reminder = true,
            )
            sendWaitingForForeground(session, presentation)
        }
    }

    /**
     * 前台宿主认领队头系统动作：只有一个宿主能认领成功，
     * 其余宿主（后台主界面/另一页）拿到 null 直接返回，
     * 不双拉系统弹窗。宿主须先确认自己处于 STARTED
     * 才调用（后台宿主拉弹窗会被系统拦下，旧实现把
     * 拉起失败当主人拒绝停会话）。
     */
    fun claimPendingSystemAction(
        pending: PendingSystemAction,
    ): PendingSystemAction? = synchronized(pendingSystemActionQueue) {
        val head = pendingSystemActionQueue.firstOrNull()
        if (head == null || head.id != pending.id) {
            null
        } else {
            pendingSystemActionQueue.removeFirst()
            inFlightSystemActions[head.sessionKey] = head
            publishPendingSystemActionLocked()
            head
        }
    }

    /**
     * 宿主拉起系统弹窗失败（Activity 已销毁/被系统拦）：
     * 释放认领重新排队等下一个前台宿主，绝不按主人拒绝
     * 处理。重发带新 id，宿主 effect 重新触发；应用已在
     * 后台时同时挂起会话发唤起通知，主人打开后自动继续
     * （系统确认仍须主人亲手点）。
     */
    fun onSystemActionLaunchFailed(pending: PendingSystemAction) {
        val session = sessions[pending.sessionKey]
        synchronized(pendingSystemActionQueue) {
            if (inFlightSystemActions[pending.sessionKey]?.id ==
                pending.id
            ) {
                inFlightSystemActions.remove(pending.sessionKey)
                if (session != null && !session.stopped.get()) {
                    pendingSystemActionQueue.addFirst(
                        pending.copy(
                            id = systemActionSeq.incrementAndGet(),
                            attempt = pending.attempt + 1,
                        ),
                    )
                }
                publishPendingSystemActionLocked()
            }
        }
        if (session != null && !session.stopped.get() &&
            !isAppInForeground()
        ) {
            parkForForeground(session)
        }
    }

    /** 结果回来时摘除认领记录；对不上（迟到/重复）返回 null。 */
    private fun takeInFlightSystemAction(
        sessionKey: String,
        actions: Set<SystemAction>,
    ): PendingSystemAction? {
        val inFlight = inFlightSystemActions[sessionKey]
        if (inFlight == null || inFlight.action !in actions) return null
        inFlightSystemActions.remove(sessionKey)
        return inFlight
    }

    /** 会话结束时清掉其排队/认领中的系统动作，不留僵尸弹窗。 */
    private fun clearSystemActionsFor(sessionKey: String) {
        synchronized(pendingSystemActionQueue) {
            pendingSystemActionQueue.removeAll {
                it.sessionKey == sessionKey
            }
            inFlightSystemActions.remove(sessionKey)
            publishPendingSystemActionLocked()
        }
    }

    private fun hasPendingSystemAction(sessionKey: String): Boolean =
        inFlightSystemActions.containsKey(sessionKey) ||
            synchronized(pendingSystemActionQueue) {
                pendingSystemActionQueue.any { it.sessionKey == sessionKey }
            }

    /**
     * 前台宿主已可见（主界面/唤起页 onResume 或宿主进入
     * STARTED）：补跑挂起会话自动继续，兜底 ON_START
     * 观察者注册竞态/唤起页冷启动时序。
     */
    fun onForegroundHostVisible() {
        resumeWaitingForForegroundSessions()
    }

    /**
     * 本功能开始采集是否必须应用在前台（阶段50-4，系统规则，
     * 不能绕过）：
     * - 摄像头/麦克风：Android 12+ 后台启动前台服务受限，
     *   Android 14+「使用期间」权限在应用不可见时开不了采集，
     *   camera/microphone 类型前台服务也会被系统拒绝——
     *   常设授权免弹只免应用内同意，不免这条系统规则，
     *   旧实现后台直接硬启动，失败回 PEER_ERROR 直接打死会话。
     * - 屏幕/截屏：每次都要主人亲手点系统 MediaProjection
     *   确认，后台拉不起系统弹窗。
     * - 剪贴板：Android 10+ 后台应用读不到剪贴板。
     * - 相册/位置/应用情况缺系统权限时要拉权限/设置界面，
     *   同样需要前台；权限齐全时可在后台回传，不拦。
     * 位置（权限齐全）/相册（权限齐全）/设备状态/文件/语音
     * 不在此列，围栏自动定位等后台请求不被打扰。
     */
    private fun needsForegroundToStart(session: Session): Boolean =
        when (session.scope) {
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK,
            ConsentScope.MIC_LIVE, ConsentScope.SCREEN_LIVE,
            ConsentScope.SCREEN_CAPTURE, ConsentScope.CLIPBOARD_SHARE,
            ConsentScope.CALL_AUDIO, ConsentScope.CALL_VIDEO,
            -> true
            ConsentScope.ALBUM_READ ->
                AlbumAccessManager(context()).permissionState() ==
                    AlbumPermissionState.NONE
            ConsentScope.LOCATION_SHARE ->
                !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
                    !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            ConsentScope.APPS_USAGE ->
                !UsageStatsAppUsageProvider(context(), auditLog)
                    .hasUsageAccessPermission()
            else -> false
        }

    /**
     * 应用在后台、系统不允许后台启动本功能时挂起会话等待主人
     * 打开应用（阶段50-4 合规路径，不绕过系统）：
     * - 不失败、不回 PEER_ERROR；申请方明示「等待对方打开
     *   应用，打开后自动开始」，最长等 [FOREGROUND_WAIT_MS]；
     * - 本机发高优先级/全屏通知唤起主人（尊重通知开关，
     *   提醒没能弹出如实回告申请方）；
     * - 主人打开应用（ON_START）自动继续开始，不用重新请求；
     * - 60 秒仍没打开再提醒一次；到期明示双方并结束。
     * 返回 true 表示已挂起（调用方不要再按失败处理）；
     * 应用已在前台/会话已开始/已停止时返回 false，
     * 调用方按原有成功/失败路径走。
     */
    private fun parkForForeground(session: Session): Boolean {
        if (session.outgoing || session.started || session.stopped.get() ||
            sessions[session.key] !== session
        ) {
            return false
        }
        if (isAppInForeground()) return false
        if (session.waitingForForeground) return true
        val now = System.currentTimeMillis()
        session.waitingForForeground = true
        // 截止时刻只定一次：前后台反复横跳不无限续期。
        if (session.foregroundWaitDeadlineMs <= now) {
            val ticketDeadline = session.expiresAtMs
                .takeIf { it > now } ?: Long.MAX_VALUE
            session.foregroundWaitDeadlineMs =
                minOf(now + FOREGROUND_WAIT_MS, ticketDeadline)
        }
        val title = scopeTitle(session.scope)
        diag(
            session, DiagStage.COLLECTING,
            DiagCode.WAITING_PEER_FOREGROUND,
            L10n.tp(L10n.t("本机应用在后台，系统不允许后台启动"), (title), "，") +
                L10n.t("已提醒主人打开应用，打开后自动开始"),
        )
        audit(
            session.peerDeviceId, session.scope, AuditAction.REQUESTED,
            L10n.tp((title), L10n.t("等待主人打开应用后开始（后台系统限制，未开始采集）")),
        )
        val presentation = notifyNeedsForeground(session, reminder = false)
        managerScope.launch {
            sendWaitingForForeground(session, presentation)
        }
        session.foregroundWaitJob?.cancel()
        session.foregroundWaitJob = managerScope.launch {
            // 60 秒仍没打开：再提醒一次并刷新申请方等待文案。
            delay(60_000)
            if (sessions[session.key] === session &&
                session.waitingForForeground && !isAppInForeground()
            ) {
                val reminded = notifyNeedsForeground(
                    session, reminder = true,
                )
                sendWaitingForForeground(session, reminded)
            }
            val remainMs = session.foregroundWaitDeadlineMs -
                System.currentTimeMillis()
            if (remainMs > 0) delay(remainMs)
            if (sessions[session.key] !== session ||
                !session.waitingForForeground
            ) {
                return@launch
            }
            session.waitingForForeground = false
            runCatching {
                CategoryNotifiers.cancelSharingNeedsForeground(
                    context(), session.commandId,
                )
            }
            val reason = L10n.tp(L10n.t("对方未在 "), (FOREGROUND_WAIT_MS / 60_000), L10n.t(" 分钟内")) +
                L10n.tp(L10n.t("打开应用，"), (title), L10n.t(" 未开始；请提醒对方打开应用后重新请求"))
            diag(
                session, DiagStage.FAILED,
                DiagCode.WAITING_PEER_FOREGROUND, reason,
            )
            notice(
                L10n.tp((session.peerName), L10n.t("等待查看你的"), (title), "，") +
                    L10n.t("因应用一直在后台未开始，已超时取消"),
            )
            audit(
                session.peerDeviceId, session.scope,
                AuditAction.REJECTED, L10n.tp((title), L10n.t("等待打开应用超时，未开始")),
            )
            runCatching { sendSessionError(session, reason) }
            stopSharing(session, L10n.t("等待主人打开应用超时"))
        }
        return true
    }

    /**
     * 发等待提醒。每次新请求挂起都提醒：旧实现同对方同
     * 功能 10 分钟节流，第二次请求起不再弹通知、却回告
     * 申请方「已提醒」，主人根本不知道要打开应用——
     * 反复测试/重新请求时必现「后台无法调用」。同会话
     * 内只在挂起时 + 60 秒提醒一次（parkForForeground
     * 守卫），不会同一请求轰炸。
     */
    private fun notifyNeedsForeground(
        session: Session,
        reminder: Boolean,
    ): CategoryNotifiers.InteropRequestPresentation {
        val now = System.currentTimeMillis()
        // 系统动作看门狗路径没有等待截止时刻：通知至少
        // 保留一个等待窗口，不能 1 秒就过期消失。
        val expiresAtMs = session.foregroundWaitDeadlineMs
            .takeIf { it > now } ?: (now + FOREGROUND_WAIT_MS)
        return runCatching {
            CategoryNotifiers.notifySharingNeedsForeground(
                context = context(),
                commandId = session.commandId,
                scopeTitle = scopeTitle(session.scope),
                expiresAtMs = expiresAtMs,
                reminder = reminder,
            )
        }.getOrElse {
            CategoryNotifiers.InteropRequestPresentation.SHOW_FAILED
        }
    }

    /**
     * 等待提醒被主人划掉（deleteIntent）：回告申请方
     * 「划掉未处理、不等于拒绝」，会话继续挂起等打开
     * 应用，60 秒提醒照常重发。
     */
    fun onSharingNeedsForegroundDismissed(commandId: String) {
        val session = sessions.values.firstOrNull {
            !it.outgoing && it.commandId == commandId &&
                it.waitingForForeground
        } ?: return
        managerScope.launch {
            runCatching {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "session.waiting-foreground",
                        sessionKey = session.commandId,
                        text = L10n.t("对方划掉了打开应用的提醒（不等于拒绝）；") +
                            L10n.t("请提醒对方打开应用，打开后自动开始") +
                            scopeTitle(session.scope),
                    ),
                    quiet = true,
                )
            }
        }
    }

    /** 回告申请方：等待对方打开应用（明示状态，不直接失败）。 */
    private suspend fun sendWaitingForForeground(
        session: Session,
        presentation: CategoryNotifiers.InteropRequestPresentation,
    ) {
        val title = scopeTitle(session.scope)
        val text = when (presentation) {
            CategoryNotifiers.InteropRequestPresentation
                .FULL_SCREEN_INTENT,
            CategoryNotifiers.InteropRequestPresentation.HEADS_UP,
            ->
                L10n.t("对方应用在后台，已提醒对方打开应用；按系统规则") +
                    L10n.tp(L10n.t("打开后才能开始"), (title), L10n.t("，打开后自动开始，")) +
                    L10n.tp(L10n.t("请稍候（最长等约 "), (FOREGROUND_WAIT_MS / 60_000), L10n.t(" 分钟）"))
            CategoryNotifiers.InteropRequestPresentation
                .SUPPRESSED_BY_SETTING ->
                L10n.t("对方应用在后台，且对方关了互通提醒、提醒没能弹出；") +
                    L10n.tp(L10n.t("请提醒对方打开应用，打开后自动开始"), (title))
            CategoryNotifiers.InteropRequestPresentation
                .NO_NOTIFICATION_PERMISSION ->
                L10n.t("对方应用在后台，且对方没给通知权限、提醒没能弹出；") +
                    L10n.tp(L10n.t("请提醒对方打开应用，打开后自动开始"), (title))
            CategoryNotifiers.InteropRequestPresentation
                .CHANNEL_LOW_IMPORTANCE ->
                L10n.t("对方应用在后台，且对方把互通提醒调低了、") +
                    L10n.t("提醒可能没弹出；请提醒对方打开应用，") +
                    L10n.tp(L10n.t("打开后自动开始"), (title))
            else ->
                L10n.t("对方应用在后台，提醒可能没弹出；") +
                    L10n.tp(L10n.t("请提醒对方打开应用，打开后自动开始"), (title))
        }
        sendSessionData(
            session,
            SessionDataMessage(
                kind = "session.waiting-foreground",
                sessionKey = session.commandId,
                text = text,
            ),
            quiet = true,
        )
    }

    /**
     * 主人打开应用（ON_START）：挂起等待的会话自动继续开始，
     * 不用对方重新请求。等窗口真正可见再启动前台服务/系统
     * 弹窗；期间又切后台则重新挂起（截止时刻不续期）。
     */
    private fun resumeWaitingForForegroundSessions() {
        val waiting = sessions.values.filter {
            !it.outgoing && it.waitingForForeground && !it.stopped.get()
        }
        if (waiting.isEmpty()) return
        managerScope.launch {
            // 多轮重试：旧实现只在 350ms 查一次前台，锁屏
            // 全屏意图拉起/解锁动画/窗口未真正可见时查到
            // 非前台就放弃，再无重试，主人打开了也不开始。
            // 仍在后台则保持挂起等下一次 ON_START/宿主可见。
            for (attemptDelayMs in listOf(350L, 1_200L, 2_500L)) {
                delay(attemptDelayMs)
                if (!isAppInForeground()) continue
                resumeWaitingSessionsNow(waiting)
                break
            }
        }
    }

    private fun resumeWaitingSessionsNow(waiting: List<Session>) {
        for (session in waiting) {
            if (sessions[session.key] !== session ||
                !session.waitingForForeground || session.stopped.get()
            ) {
                continue
            }
            if (!isAppInForeground()) continue
            session.waitingForForeground = false
            session.foregroundWaitJob?.cancel()
            session.foregroundWaitJob = null
            runCatching {
                CategoryNotifiers.cancelSharingNeedsForeground(
                    context(), session.commandId,
                )
            }
            session.lastViewerSeenMs = System.currentTimeMillis()
            diag(
                session, DiagStage.COLLECTING,
                detail = L10n.t("主人已打开应用，正在自动开始") +
                    scopeTitle(session.scope),
            )
            audit(
                session.peerDeviceId, session.scope,
                AuditAction.STARTED,
                L10n.tp(L10n.t("主人打开应用，自动开始"), (scopeTitle(session.scope))),
            )
            managerScope.launch {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "session.foreground-resumed",
                        sessionKey = session.commandId,
                        text = L10n.t("对方已打开应用，正在自动开始") +
                            scopeTitle(session.scope) + "…",
                    ),
                    quiet = true,
                )
            }
            startSharingSessionGuarded(session)
        }
    }

    /** 对方弹窗点「拒绝」/关弹窗。 */
    fun rejectIncoming() {
        val incoming = _state.value.incoming ?: return
        runCatching {
            CategoryNotifiers.cancelInteropRequest(context(), incoming.commandId)
        }
        val key = sessionKey(incoming.peerDeviceId, incoming.scope)
        val session = sessions.remove(key)
        peerEphemeralKeys.remove(key)
        // 先清当前弹窗再晋级（同意处理在途时晋级可能暂缓，
        // 不能把已拒绝的弹窗留成僵尸）。
        _state.update { it.copy(incoming = null) }
        promoteNextIncoming(onlyIfNoCurrent = true)
        managerScope.launch {
            reportReceipt(incoming.commandId, "REJECTED", "user rejected")
            audit(
                incoming.peerDeviceId, incoming.scope,
                AuditAction.REJECTED,
                L10n.tp(L10n.t("拒绝了"), (scopeTitle(incoming.scope)), L10n.t("请求")),
                actor = AuditTrail.ACTOR_SELF,
                reportToPeer = true,
            )
            if (session != null) {
                sendStop(
                    session,
                    if (incoming.scope.isCall) {
                        L10n.t("对方已拒绝通话")
                    } else {
                        L10n.t("对方已拒绝")
                    },
                )
            }
        }
    }

    private suspend fun reportReceipt(commandId: String, status: String, detail: String) {
        // 同一命令回执串行（任务 E）：弹窗先行、WOKEN 异步上报
        // 后，同意/拒绝回执排队等 WOKEN 先到 relay，不抢跑
        // 触发状态机 409。不同命令互不阻塞。
        val mutex = receiptMutexes.getOrPut(commandId) { Mutex() }
        mutex.withLock {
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
    }

    /**
     * 共享方核对请求方权益（带 60 秒会话缓存）：结论只认 relay
     * 状态 + 令牌验签（见 [verifyPeerEntitlement]），查不到/验不过
     * 一律按未付费（fail-safe 受限，不误放开）。
     */
    private suspend fun peerEntitled(session: Session, scope: ConsentScope): Boolean {
        if (!BillingFeatureSwitch.ENABLED) return true
        val now = System.currentTimeMillis()
        val cached = session.peerEntitledCache
        if (cached != null && now - session.peerEntitledCheckedAtMs < 60_000L) {
            return cached
        }
        val entitled = verifyPeerEntitlement(session.peerDeviceId, scope)
        session.peerEntitledCache = entitled
        session.peerEntitledCheckedAtMs = now
        return entitled
    }

    /** 核对请求方付费权益：查 relay 状态 + 验令牌签名与设备绑定。 */
    private suspend fun verifyPeerEntitlement(peerDeviceId: String, scope: ConsentScope): Boolean {
        return runCatching {
            // 任务 46-D：权益状态只对本人、互通对方或所属账号
            // 可见，查对方权益必须带本机设备令牌证明互通关系。
            val orderClient = ServerConfig.orderClient(
                authTokenProvider = { currentDeviceToken },
            )
            // 阶段46-B：状态与验签公钥并行查（旧实现串行两次
            // 往返）；配合请求到达时的预取，同意路径通常零等待。
            val (status, publicKeyEncoded) = coroutineScope {
                val statusDeferred = async {
                    orderClient.fetchEntitlementStatus(peerDeviceId)
                }
                val keyDeferred = async {
                    orderClient.fetchPublicKeyEncoded()
                }
                statusDeferred.await() to keyDeferred.await()
            }
            val token = status.entitlementToken ?: return false
            if (status.kind.name != "ACTIVE") return false
            val store = entitlementStore()
            val publicKey = store.resolvePublicKey(publicKeyEncoded)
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

    /** 截屏完整度：阶段45-A 取消半屏，未付费也完整显示，恒完整。 */
    private suspend fun captureQualityFor(peerDeviceId: String): CaptureQuality =
        CaptureQuality.FULL_PAID

    // ---------------------------------------------------------------- 共享方会话

    private suspend fun startSharingSession(session: Session) {
        // 阶段50-4 前台门禁：常设授权免弹后应用在后台时，
        // 摄像头/麦克风/屏幕/剪贴板（及缺权限的相册/位置/
        // 应用情况）不能后台硬启动——旧实现直接 startForeground
        // Service 被系统拒绝后回 PEER_ERROR 打死会话，或把系统
        // 弹窗挂在后台界面上永远不出现。现挂起等待主人打开
        // 应用（全屏/高优先级通知唤起），回前台自动继续；
        // 申请方明示等待状态，不直接失败。
        if (needsForegroundToStart(session) &&
            parkForForeground(session)
        ) {
            return
        }
        diag(
            session, DiagStage.COLLECTING,
            detail = L10n.tp(L10n.t("本机开始采集"), (scopeTitle(session.scope))),
        )
        when (session.scope) {
            ConsentScope.SCREEN_CAPTURE -> {
                diag(
                    session, DiagStage.COLLECTING,
                    DiagCode.PERMISSION_PENDING,
                    L10n.t("等待本机在系统弹窗中点「立即开始」"),
                )
                enqueueSystemAction(session, SystemAction.PROJECTION_CAPTURE)
                // 不弹应用提示框：直接弹安卓系统截屏确认
                // （系统规则保留），点「立即开始」才截。
            }
            ConsentScope.SCREEN_LIVE -> {
                diag(
                    session, DiagStage.COLLECTING,
                    DiagCode.PERMISSION_PENDING,
                    L10n.t("等待本机在安卓系统弹窗中点「立即开始」"),
                )
                enqueueSystemAction(session, SystemAction.PROJECTION_LIVE)
                // 同截屏：只弹安卓系统确认，不弹应用提示框。
            }
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK -> {
                if (hasPermission(Manifest.permission.CAMERA)) {
                    startCameraSharing(session)
                } else {
                    // 权限缺失先申请再开：挂起系统权限弹窗，
                    // 授权结果回来复查通过才开相机（onPermissionResult）。
                    diag(
                        session, DiagStage.COLLECTING,
                        DiagCode.PERMISSION_PENDING,
                        L10n.t("等待本机允许摄像头权限"),
                    )
                    enqueueSystemAction(session, SystemAction.CAMERA_PERMISSION)
                }
            }
            ConsentScope.MIC_LIVE -> {
                if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    startMicSharing(session)
                } else {
                    diag(
                        session, DiagStage.COLLECTING,
                        DiagCode.PERMISSION_PENDING,
                        L10n.t("等待本机允许麦克风权限"),
                    )
                    enqueueSystemAction(session, SystemAction.MIC_PERMISSION)
                }
            }
            ConsentScope.ALBUM_READ -> {
                val manager = AlbumAccessManager(context())
                if (manager.permissionState() == AlbumPermissionState.NONE) {
                    diag(
                        session, DiagStage.COLLECTING,
                        DiagCode.PERMISSION_PENDING,
                        L10n.t("等待本机允许读取照片"),
                    )
                    enqueueSystemAction(session, SystemAction.ALBUM_PERMISSION)
                } else {
                    sendAlbumIndex(session)
                }
            }
            ConsentScope.APPS_USAGE -> startAppsSharing(session)
            ConsentScope.LOCATION_SHARE -> {
                if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                ) {
                    startLocationSharing(session)
                } else {
                    diag(
                        session, DiagStage.COLLECTING,
                        DiagCode.PERMISSION_PENDING,
                        L10n.t("等待本机允许定位权限"),
                    )
                    enqueueSystemAction(session, SystemAction.LOCATION_PERMISSION)
                }
            }
            ConsentScope.DEVICE_STATUS -> startDeviceStatusSharing(session)
            ConsentScope.CLIPBOARD_SHARE -> startClipboardSharing(session)
            ConsentScope.FILE_SEND, ConsentScope.VOICE_MESSAGE -> {
                diag(
                    session, DiagStage.CONSENTED,
                    detail = L10n.tp(L10n.t("已同意接收"), (scopeTitle(session.scope)), L10n.t("，等待对方发送")),
                )
            }
            ConsentScope.CALL_AUDIO, ConsentScope.CALL_VIDEO -> {
                val video = session.scope == ConsentScope.CALL_VIDEO
                val permissionsReady =
                    hasPermission(Manifest.permission.RECORD_AUDIO) &&
                        (!video || hasPermission(Manifest.permission.CAMERA))
                if (permissionsReady) {
                    startCallSharing(session)
                } else {
                    // 接听后缺系统权限：紧跟接听弹系统权限，
                    // 授予后自动开轨接通；拒绝则挂断并明示对方。
                    diag(
                        session, DiagStage.COLLECTING,
                        DiagCode.PERMISSION_PENDING,
                        if (video) {
                            L10n.t("等待本机允许麦克风和摄像头权限")
                        } else {
                            L10n.t("等待本机允许麦克风权限")
                        },
                    )
                    enqueueSystemAction(
                        session,
                        if (video) {
                            SystemAction.CALL_VIDEO_PERMISSION
                        } else {
                            SystemAction.CALL_AUDIO_PERMISSION
                        },
                    )
                }
            }
            ConsentScope.VAULT_SAVE -> Unit
        }
    }

    /** 宿主系统弹窗结果回调（MediaProjection）。 */
    fun onProjectionResult(sessionKey: String, resultCode: Int, data: Intent?) {
        val session = sessions[sessionKey] ?: return
        // 只认认领记录对得上的结果：迟到/重复的取消（旧宿主
        // 双拉、会话已重开）绝不误判主人未同意停掉会话。
        takeInFlightSystemAction(
            sessionKey,
            setOf(
                SystemAction.PROJECTION_CAPTURE,
                SystemAction.PROJECTION_LIVE,
            ),
        ) ?: return
        if (data == null) {
            managerScope.launch {
                diag(
                    session, DiagStage.FAILED, DiagCode.PERMISSION_DENIED,
                    L10n.t("本机暂未同意系统屏幕捕获授权"),
                )
                audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("暂未同意系统屏幕捕获授权"))
                sendSessionError(session, L10n.t("对方暂未同意系统屏幕捕获授权，本次未开始"))
                stopSharing(session, L10n.t("暂未同意系统授权"))
            }
            return
        }
        managerScope.launch {
            runCatching {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "session.foreground-resumed",
                        sessionKey = session.commandId,
                        text = L10n.t("对方已在系统弹窗点允许，正在开始") +
                            scopeTitle(session.scope) + "…",
                    ),
                    quiet = true,
                )
            }
            runCatching {
                prepareScreenRuntime(session)
                // 准备期（拉权益等网络等待）会话可能已被停止：
                // 放弃启动，不拉起服务/Peer 形成僵尸共享。
                if (sessions[session.key] !== session ||
                    session.stopped.get()
                ) {
                    return@runCatching
                }
                if (session.scope == ConsentScope.SCREEN_CAPTURE) {
                    ScreenShareRuntime.singleShotCallback = { result ->
                        managerScope.launch {
                            result.fold(
                                onSuccess = { capture ->
                                    audit(
                                        session.peerDeviceId, session.scope,
                                        AuditAction.CAPTURED,
                                        L10n.tp(L10n.t("截屏已回传（"), (capture.quality.label), L10n.t("，敏感内容已打码）")),
                                    )
                                    // 先存待确认字节：对方 ready/未 ack 时可重发。
                                    // 旧实现发完立刻 stopSharing 删会话，数据
                                    // 一旦丢失无人重发、对方 ack 也无处落。
                                    session.pendingScreenshot =
                                        capture.previewJpeg to capture.quality.name
                                    if (capture.hasEscrowedFullImage) {
                                        session.pendingScreenshotCipher =
                                            capture.fullImageCiphertext!! to
                                                capture.screenshotId!!
                                    }
                                    sendPendingScreenshot(session)
                                    // 等对方 ack 再停；30 秒未 ack 明示并停止，
                                    // 不无限挂着共享条。
                                    session.ackTimeoutJob?.cancel()
                                    session.ackTimeoutJob = managerScope.launch {
                                        delay(SpeedPolicy.SCREENSHOT_ACK_TIMEOUT_MS)
                                        if (sessions[session.key] === session &&
                                            "screenshot" !in session.ackedKinds
                                        ) {
                                            diag(
                                                session, DiagStage.FAILED,
                                                DiagCode.ACK_TIMEOUT,
                                                L10n.tp(L10n.t("截屏已发出但对方 "), (SpeedPolicy.SCREENSHOT_ACK_TIMEOUT_MS / 1000), L10n.t(" 秒未确认收到")),
                                            )
                                            notice(L10n.t("截屏已发出，但对方未确认收到，请让对方检查网络后重新请求"))
                                            stopSharing(session, L10n.t("截屏未确认"))
                                        }
                                    }
                                },
                                onFailure = { error ->
                                    sendSessionError(
                                        session,
                                        L10n.tp(L10n.t("截屏失败："), (error.message ?: L10n.t("未知错误")), L10n.t("（未发送任何画面）")),
                                    )
                                    stopSharing(session, L10n.t("截屏失败"))
                                },
                            )
                        }
                    }
                    val captureStarted = ScreenShareService.captureOnce(
                        context(), resultCode, data, session.peerDeviceId,
                    )
                    if (!captureStarted) {
                        // 点允许后切了后台被系统拒绝：挂起等打开
                        // 应用后重新走系统确认（授权结果不可复用，
                        // 必须重新弹），不打死已授权会话。
                        if (parkForForeground(session)) {
                            return@runCatching
                        }
                        sendSessionError(
                            session,
                            L10n.t("对方截屏启动被系统拒绝（请保持应用在前台后重新请求）"),
                        )
                        notice(L10n.t("截屏启动被系统拒绝，请保持应用在前台后让对方重新请求"))
                        stopSharing(session, L10n.t("截屏启动被系统拒绝"))
                    }
                } else {
                    val peer = ensureWebRtcPeer(session)
                    if (sessions[session.key] !== session ||
                        session.stopped.get()
                    ) {
                        runCatching { peer.close() }
                        if (session.webRtcPeer === peer) {
                            session.webRtcPeer = null
                        }
                        return@runCatching
                    }
                    peer.addScreenVideoTrack(session.videoQuality.screenSpec)
                    ScreenShareRuntime.frameSink = peer
                    ScreenShareRuntime.onSharingStateChanged = { sharing, _, reason ->
                        // 身份守卫：旧会话的迟到停止回调不得误杀新会话
                        // （回调是全局单槽，旧闭包捕获旧 session）。
                        if (!sharing && sessions[session.key] === session) {
                            managerScope.launch { stopSharing(session, reason ?: L10n.t("屏幕共享已停止")) }
                        }
                    }
                    val serviceStarted = ScreenShareService.start(
                        context(), resultCode, data, session.peerDeviceId,
                    )
                    if (!serviceStarted) {
                        throw IllegalStateException(
                            L10n.t("屏幕共享服务启动被系统拒绝") +
                                L10n.t("（请保持应用在前台后重新请求）"),
                        )
                    }
                    if (sessions[session.key] !== session ||
                        session.stopped.get()
                    ) {
                        // 服务拉起瞬间被停止：立刻停服务+关 Peer，
                        // 不留 VirtualDisplay 僵尸采集。
                        if (ScreenShareRuntime.frameSink === peer) {
                            ScreenShareRuntime.frameSink = null
                        }
                        runCatching { ScreenShareService.stop(context()) }
                        runCatching { peer.close() }
                        if (session.webRtcPeer === peer) {
                            session.webRtcPeer = null
                        }
                        return@runCatching
                    }
                    session.started = true
                    // 采集真正开始才刷新在场计时：系统授权弹窗
                    // 等待时间不计入心跳失联判定。
                    session.lastViewerSeenMs = System.currentTimeMillis()
                    flushPendingOffer(session)
                    audit(session.peerDeviceId, session.scope, AuditAction.STARTED, L10n.t("开始屏幕共享"))
                }
            }.onFailure { error ->
                // 已切后台被系统拒绝：挂起等打开应用后重新
                // 走系统确认自动继续，不打死已授权会话。
                if (!session.started && parkForForeground(session)) {
                    return@launch
                }
                val reason = L10n.tp(L10n.t("屏幕共享启动失败："), (error.message ?: L10n.t("未知错误")))
                diag(session, DiagStage.FAILED, DiagCode.COLLECT_FAILED, reason)
                notice(L10n.tp((reason), L10n.t("（已通知对方）")))
                runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
                stopSharing(session, L10n.t("启动失败"))
            }
        }
    }

    /**
     * 全进程共用一个 ML Kit 识别器：旧实现每次截屏/共享都
     * new MlKitOcrEngine 且从不 close，native 识别器逐会话
     * 累积泄漏，回收线程释放时与在途识别竞态可崩进程。
     * 共用后不随会话关闭（进程级单例，与 WebRTC 工厂同规矩）。
     */
    @Volatile
    private var sharedOcrEngine: MlKitOcrEngine? = null

    private fun obtainSharedOcrEngine(): MlKitOcrEngine =
        sharedOcrEngine ?: synchronized(this) {
            sharedOcrEngine ?: MlKitOcrEngine().also {
                sharedOcrEngine = it
            }
        }

    /**
     * 本机屏蔽门（截屏/实时屏幕/相册存库共用同一构造）：
     * 设置读本机 MaskingSettings（默认全开、fail-closed），
     * OCR 用进程级共用识别器。相册存库在保存方手机上执行，
     * 认保存方本机的屏蔽设置（见 AlbumSaveMasker 说明）。
     */
    private fun obtainMaskingGate(
        settingsStore: SharedPreferencesMaskingSettingsStore =
            SharedPreferencesMaskingSettingsStore(context()),
    ): DefaultMaskingGate = DefaultMaskingGate(
        settingsStore = settingsStore,
        ocrEngine = obtainSharedOcrEngine(),
        ownPackageName = context().packageName,
    )

    private suspend fun prepareScreenRuntime(session: Session) {
        val settingsStore = SharedPreferencesMaskingSettingsStore(context())
        ScreenShareRuntime.maskingGate = obtainMaskingGate(settingsStore)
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
        // 只认认领记录对得上的结果（同 onProjectionResult）。
        val action = takeInFlightSystemAction(
            sessionKey,
            setOf(
                SystemAction.CAMERA_PERMISSION,
                SystemAction.MIC_PERMISSION,
                SystemAction.CALL_AUDIO_PERMISSION,
                SystemAction.CALL_VIDEO_PERMISSION,
                SystemAction.ALBUM_PERMISSION,
                SystemAction.LOCATION_PERMISSION,
            ),
        )?.action ?: return
        managerScope.launch {
            // 旧实现此协程无任何兜底：权限刚授予后启动摄像头/麦克风
            // 任一异常（前台服务被拒、native 初始化失败）直接闪退被看方。
            runCatching {
                // granted 只作参考：开采集前按具体权限复查，
                // 防宿主 any{} 判定与实际权限不一致时无权限硬开相机。
                val reallyGranted = granted && when (action) {
                    SystemAction.CAMERA_PERMISSION ->
                        hasPermission(Manifest.permission.CAMERA)
                    SystemAction.MIC_PERMISSION,
                    SystemAction.CALL_AUDIO_PERMISSION,
                    ->
                        hasPermission(Manifest.permission.RECORD_AUDIO)
                    SystemAction.CALL_VIDEO_PERMISSION ->
                        hasPermission(Manifest.permission.RECORD_AUDIO) &&
                            hasPermission(Manifest.permission.CAMERA)
                    SystemAction.ALBUM_PERMISSION ->
                        AlbumAccessManager(context()).permissionState() !=
                            AlbumPermissionState.NONE
                    SystemAction.LOCATION_PERMISSION ->
                        hasPermission(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                        ) || hasPermission(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        )
                    else -> true
                }
                if (!reallyGranted) {
                    diag(
                        session, DiagStage.FAILED, DiagCode.PERMISSION_DENIED,
                        L10n.tp(L10n.t("本机暂未授予"), (scopeTitle(session.scope)), L10n.t("所需的系统权限")),
                    )
                    audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("暂未授予系统权限"))
                    notice(
                        L10n.tp(L10n.t("暂未允许"), (scopeTitle(session.scope)), L10n.t("权限，已通知对方")) +
                            L10n.t("（可在系统设置里允许后让对方重新请求）"),
                    )
                    sendSessionError(
                        session,
                        L10n.tp(L10n.t("对方暂未授予"), (scopeTitle(session.scope)), L10n.t("所需的系统权限，请等待对方完成系统授权")),
                    )
                    stopSharing(session, L10n.t("暂未授予系统权限"))
                    return@runCatching
                }
                when (action) {
                    SystemAction.CAMERA_PERMISSION -> startCameraSharing(session)
                    SystemAction.MIC_PERMISSION -> startMicSharing(session)
                    SystemAction.CALL_AUDIO_PERMISSION,
                    SystemAction.CALL_VIDEO_PERMISSION,
                    -> startCallSharing(session)
                    SystemAction.ALBUM_PERMISSION -> sendAlbumIndex(session)
                    SystemAction.LOCATION_PERMISSION -> startLocationSharing(session)
                    else -> Unit
                }
            }.onFailure { error ->
                // 授权后切后台启动被拒：挂起等打开应用自动
                // 继续，不打死已授权会话。
                if (!session.started && parkForForeground(session)) {
                    return@launch
                }
                val reason = L10n.tp((scopeTitle(session.scope)), L10n.t("启动失败：")) +
                    (error.message ?: L10n.t("未知错误"))
                diag(session, DiagStage.FAILED, DiagCode.COLLECT_FAILED, reason)
                notice(L10n.tp((reason), L10n.t("（已通知对方，请停止后重新请求）")))
                runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
                runCatching { stopSharing(session, L10n.t("启动失败")) }
            }
        }
    }

    private suspend fun startCameraSharing(session: Session) {
        if (session.started || cameraControllers.containsKey(session.key)) return
        val facing = if (session.scope == ConsentScope.CAMERA_FRONT) {
            CameraFacing.FRONT
        } else {
            CameraFacing.BACK
        }
        // 开相机前最后一道权限复查：缺失绝不硬开（系统会抛错/黑屏），
        // 转回权限申请流程，授权回来再开。
        if (!hasPermission(Manifest.permission.CAMERA)) {
            diag(
                session, DiagStage.COLLECTING, DiagCode.PERMISSION_PENDING,
                L10n.t("等待本机允许摄像头权限"),
            )
            enqueueSystemAction(session, SystemAction.CAMERA_PERMISSION)
            notice(L10n.t("请允许摄像头权限后自动开始共享"))
            return
        }
        val ticket = session.ticket
        if (ticket == null) {
            val reason = L10n.t("摄像头授权票据缺失，未开始共享")
            diag(session, DiagStage.FAILED, DiagCode.COLLECT_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方，请让对方重新请求）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("票据缺失"))
            return
        }
        val controller = CameraShareController(context(), auditLog)
        val result = runCatching {
            controller.start(session.peerDeviceId, facing, ticket)
        }.getOrElse { error -> Result.failure(error) }
        if (result.isFailure) {
            // 竞态：门禁时还在前台、启动瞬间切了后台被系统
            // 拒绝——转挂起等待打开应用，不直接失败。
            if (parkForForeground(session)) return
            val reason = result.exceptionOrNull()?.message ?: L10n.t("摄像头启动失败")
            diag(session, DiagStage.FAILED, DiagCode.SERVICE_START_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("摄像头启动失败"))
            return
        }
        cameraControllers[session.key] = controller
        // 服务运行中死亡（被系统杀/权限收回）回调停会话；启动期
        // 失败由下方就绪闩处理，started 前不重复停。身份守卫防
        // 旧会话迟到回调误杀新会话（全局单槽回调）。
        CameraShareRuntime.onSharingStateChanged = { sharing, _, reason ->
            if (!sharing && session.started && sessions[session.key] === session) {
                managerScope.launch {
                    notice(L10n.tp(L10n.t("摄像头共享已停止："), (reason ?: L10n.t("服务被系统停止")), L10n.t("（已通知对方）")))
                    runCatching {
                        sendSessionError(session, L10n.tp(L10n.t("对方摄像头共享已停止："), (reason ?: L10n.t("服务被系统停止"))))
                    }
                    stopSharing(session, reason ?: L10n.t("摄像头服务停止"))
                }
            }
        }
        // 等 camera 前台服务真正进入再开 Camera2：服务异步启动，
        // 立刻 startCapture 时 Android 14+ 常设授权/后台下摄像头
        // while-in-use 资格未就绪，打开被拒甚至 native 崩。
        // 麦克风此前已加就绪闩，摄像头漏了——本次补齐同规矩。
        // 捕获闩实例再 await，防新会话 reset 后等错闩。
        val cameraLatch = CameraShareRuntime.foregroundLatch
        val cameraForegroundReady = withTimeoutOrNull(5_000) {
            cameraLatch?.await()
        } ?: false
        if (sessions[session.key] !== session || session.stopped.get()) {
            // 等前台服务期间已被停止：停控制器，不再开相机。
            runCatching {
                cameraControllers.remove(session.key)?.stop(L10n.t("会话已停止"))
            }
            return
        }
        if (!cameraForegroundReady) {
            // 先摘控制器再挂起：回前台重试时 startCameraSharing
            // 的防重入守卫才不会把重试挡掉。
            runCatching {
                cameraControllers.remove(session.key)?.stop(L10n.t("等待打开应用"))
            }
            if (parkForForeground(session)) return
            val reason = L10n.t("摄像头共享启动被系统拒绝") +
                L10n.t("（请保持应用在前台、确认摄像头权限已允许后重新请求）")
            CrashLog.note(L10n.t("摄像头前台服务未就绪，未开 Camera2"))
            diag(session, DiagStage.FAILED, DiagCode.SERVICE_START_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("摄像头前台服务未就绪"))
            return
        }
        runCatching {
            val peer = ensureWebRtcPeer(session)
            peer.addCameraVideoTrack(facing, session.videoQuality.cameraSpec)
            session.started = true
            session.lastViewerSeenMs = System.currentTimeMillis()
            diag(
                session, DiagStage.COLLECTING,
                detail = L10n.tp(L10n.t("本机"), (facing.displayName), L10n.t("已打开，正在与对方建立画面连接")),
            )
            flushPendingOffer(session)
        }.onFailure { error ->
            val reason = L10n.tp(L10n.t("摄像头画面启动失败："), (error.message ?: L10n.t("未知错误")))
            diag(session, DiagStage.FAILED, DiagCode.WEBRTC_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("摄像头启动失败"))
        }
    }

    private suspend fun startMicSharing(session: Session) {
        if (session.started || micControllers.containsKey(session.key)) return
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            diag(
                session, DiagStage.COLLECTING, DiagCode.PERMISSION_PENDING,
                L10n.t("等待本机允许麦克风权限"),
            )
            enqueueSystemAction(session, SystemAction.MIC_PERMISSION)
            notice(L10n.t("请允许麦克风权限后自动开始共享"))
            return
        }
        val ticket = session.ticket
        if (ticket == null) {
            val reason = L10n.t("麦克风授权票据缺失，未开始共享")
            diag(session, DiagStage.FAILED, DiagCode.COLLECT_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方，请让对方重新请求）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("票据缺失"))
            return
        }
        val controller = MicShareController(context(), auditLog)
        val result = runCatching {
            controller.start(session.peerDeviceId, ticket)
        }.getOrElse { error -> Result.failure(error) }
        if (result.isFailure) {
            if (parkForForeground(session)) return
            val reason = result.exceptionOrNull()?.message ?: L10n.t("麦克风启动失败")
            diag(session, DiagStage.FAILED, DiagCode.SERVICE_START_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("麦克风启动失败"))
            return
        }
        micControllers[session.key] = controller
        // 服务运行中死亡回调停会话（同摄像头，启动期失败走就绪闩）。
        MicShareRuntime.onSharingStateChanged = { sharing, _, reason ->
            if (!sharing && session.started && sessions[session.key] === session) {
                managerScope.launch {
                    notice(L10n.tp(L10n.t("麦克风共享已停止："), (reason ?: L10n.t("服务被系统停止")), L10n.t("（已通知对方）")))
                    runCatching {
                        sendSessionError(session, L10n.tp(L10n.t("对方麦克风共享已停止："), (reason ?: L10n.t("服务被系统停止"))))
                    }
                    stopSharing(session, reason ?: L10n.t("麦克风服务停止"))
                }
            }
        }
        // 等 microphone 前台服务真正进入再开轨：服务异步启动，
        // 立刻开轨时 Android 14+ 后台录音被拒，ADM 录音线程
        // 抛错闪退（摄像头 Camera2 走错误回调故不闪退）。
        val micLatch = MicShareRuntime.foregroundLatch
        val foregroundReady = withTimeoutOrNull(5_000) {
            micLatch?.await()
        } ?: false
        if (sessions[session.key] !== session || session.stopped.get()) {
            runCatching {
                micControllers.remove(session.key)?.stop(L10n.t("会话已停止"))
            }
            return
        }
        if (!foregroundReady) {
            runCatching {
                micControllers.remove(session.key)?.stop(L10n.t("等待打开应用"))
            }
            if (parkForForeground(session)) return
            val reason = L10n.t("麦克风共享启动被系统拒绝") +
                L10n.t("（请保持应用在前台、确认麦克风权限已允许后重新请求）")
            diag(session, DiagStage.FAILED, DiagCode.SERVICE_START_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("麦克风前台服务未就绪"))
            return
        }
        runCatching {
            val peer = ensureWebRtcPeer(session)
            peer.addMicrophoneTrack()
            session.started = true
            session.lastViewerSeenMs = System.currentTimeMillis()
            diag(
                session, DiagStage.COLLECTING,
                detail = L10n.t("本机麦克风已打开，正在与对方建立声音连接"),
            )
            flushPendingOffer(session)
        }.onFailure { error ->
            val reason = L10n.tp(L10n.t("麦克风音频启动失败："), (error.message ?: L10n.t("未知错误")))
            diag(session, DiagStage.FAILED, DiagCode.WEBRTC_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            stopSharing(session, L10n.t("麦克风启动失败"))
        }
    }

    /**
     * 本地轨加好后处理暂存的观看端 offer：answer 必须带上本地轨，
     * 否则对方收不到画面且无重协商。处理失败明示并通知对方。
     */
    private fun flushPendingOffer(session: Session) {
        val offer = session.pendingOffer ?: return
        session.pendingOffer = null
        val peer = session.webRtcPeer
        if (peer == null) {
            session.pendingOffer = offer
            return
        }
        runCatching { peer.handleOffer(offer) }
            .onFailure { error ->
                val reason = L10n.t("与对方建立画面连接失败：") +
                    (error.message ?: L10n.t("未知错误"))
                diag(session, DiagStage.FAILED, DiagCode.WEBRTC_FAILED, reason)
                notice(L10n.tp((reason), L10n.t("（已通知对方）")))
                managerScope.launch {
                    runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
                }
            }
    }

    private val cameraControllers = ConcurrentHashMap<String, CameraShareController>()
    private val micControllers = ConcurrentHashMap<String, MicShareController>()

    /**
     * 相册源头分档（阶段44-2）：请求方未付费时，被查看手机只
     * 回传前 6 张的索引/缩略图/原图，第 7 张起不发 id、不发图，
     * 改观看端客户端也拿不到；付费后全量（仍受授权范围与
     * [MAX_ALBUM_PHOTOS] 索引上限约束）。对方同意门禁不变。
     */
    private suspend fun albumEntriesForPeer(
        session: Session,
        entries: List<app.paralino.android.interop.album.AlbumIndexEntry>,
    ): List<app.paralino.android.interop.album.AlbumIndexEntry> =
        if (peerEntitled(session, ConsentScope.ALBUM_READ)) {
            entries
        } else {
            entries.take(
                app.paralino.android.interop.billing.PaidFeatureConfig
                    .FREE_ALBUM_PHOTO_LIMIT,
            )
        }

    private suspend fun sendAlbumIndex(session: Session) {
        // 防重入：同意时发一次、对方 ready 未 ack 时重发，两路不能并发交错。
        if (!session.sendingData.compareAndSet(false, true)) return
        try {
            val manager = AlbumAccessManager(context())
            if (manager.permissionState() == AlbumPermissionState.NONE) {
                diag(
                    session, DiagStage.FAILED, DiagCode.PERMISSION_DENIED,
                    L10n.t("本机暂未允许读取相册"),
                )
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "album.error",
                        sessionKey = session.commandId,
                        text = L10n.t("对方暂未允许读取相册，请等待对方完成系统授权"),
                    ),
                )
                return
            }
            diag(session, DiagStage.COLLECTING, detail = L10n.t("本机正在读取相册索引"))
            val entries = albumEntriesForPeer(
                session,
                withContext(Dispatchers.IO) {
                    manager.queryIndex(MAX_ALBUM_PHOTOS)
                },
            )
            // 不发本机 Uri；对方只能凭 id 请求缩略图/原图。
            val indexJson = json.encodeToString(
                entries.map { it.copy(thumbnailRef = "") },
            )
            val sent = sendSessionData(
                session,
                SessionDataMessage(
                    kind = "album.index",
                    sessionKey = session.commandId,
                    text = indexJson,
                ),
            )
            if (!sent) {
                diag(
                    session, DiagStage.FAILED, DiagCode.SEND_FAILED,
                    L10n.t("相册索引没发出去，等待对方就绪通知后重发"),
                )
                return
            }
            diag(
                session, DiagStage.SENT,
                detail = L10n.tp(L10n.t("相册索引 "), (entries.size), L10n.t(" 项已发出，正在发缩略图")),
            )
            audit(
                session.peerDeviceId, session.scope,
                AuditAction.VIEWED,
                L10n.tp(L10n.t("对方查看了你的相册索引（"), (entries.size), L10n.t(" 项）")),
                contentRef = L10n.tp(L10n.t("相册索引 "), (entries.size), L10n.t(" 项")),
                actor = AuditTrail.ACTOR_PEER,
            )
            sendAlbumThumbs(session, entries)
        } finally {
            session.sendingData.set(false)
        }
    }

    /**
     * 回传缩略图：索引内全部持续发送，不再只发前 30 张
     * （旧实现 31 张起永远粉红占位、且没有任何补发请求）。
     *
     * [onlyIds] 非空时只发这些 id（对方补发请求）；[force] 为真时
     * 即使本会话发过也重发（对方明确说没收到）。普通重发（ready）
     * 跳过已发过的，避免整批重传堵住原图。
     * 发完发 album.thumbs-done，text="已发数|读取失败id逗号串"，
     * 对方据此只补发真缺失的、失败的不再无限等。
     */
    private suspend fun sendAlbumThumbs(
        session: Session,
        entries: List<app.paralino.android.interop.album.AlbumIndexEntry>? = null,
        onlyIds: Set<String>? = null,
        force: Boolean = false,
    ) {
        val manager = AlbumAccessManager(context())
        val list = albumEntriesForPeer(
            session,
            entries ?: withContext(Dispatchers.IO) {
                manager.queryIndex(MAX_ALBUM_PHOTOS)
            },
        )
        val targets = list.filter { entry ->
            (onlyIds == null || entry.id in onlyIds) &&
                (force || entry.id !in session.sentAlbumThumbIds)
        }
        var sentCount = 0
        val failedIds = mutableListOf<String>()
        for (entry in targets) {
            if (sessions[session.key] !== session) return
            // 逐张持锁：原图请求可在两张缩略图之间插队优先。
            val sent = session.albumSendMutex.withLock {
                if (sessions[session.key] !== session) return@withLock false
                // 两路 sendAlbumThumbs 并发（初始流+ready 重发）时，
                // 锁内再查一次已发集合，同一张不重复传。
                if (!force && entry.id in session.sentAlbumThumbIds) {
                    return@withLock false
                }
                val thumb = withContext(Dispatchers.IO) {
                    val bitmap = manager.loadThumbnail(
                        Uri.parse(entry.thumbnailRef),
                        SpeedPolicy.ALBUM_THUMB_SIDE,
                        SpeedPolicy.ALBUM_THUMB_SIDE,
                    )
                    bitmap?.let {
                        try {
                            bitmapToJpeg(it, SpeedPolicy.ALBUM_THUMB_QUALITY)
                        } finally {
                            it.recycle()
                        }
                    }
                }
                if (thumb == null || thumb.isEmpty()) {
                    failedIds.add(entry.id)
                    return@withLock false
                }
                val ok = sendBinary(
                    session, kind = "album.thumb",
                    bytes = thumb, meta = entry.id,
                )
                if (ok) session.sentAlbumThumbIds.add(entry.id)
                ok
            }
            if (sent) sentCount += 1
        }
        // onlyIds 里本机已不在授权范围的 id 也算失败，别让对方一直等。
        if (onlyIds != null) {
            val known = list.map { it.id }.toSet()
            failedIds.addAll(onlyIds - known)
        }
        sendSessionData(
            session,
            SessionDataMessage(
                kind = "album.thumbs-done",
                sessionKey = session.commandId,
                text = sentCount.toString() + "|" +
                    failedIds.distinct().joinToString(","),
            ),
            quiet = true,
        )
        if ("album.index" !in session.ackedKinds) {
            diag(
                session, DiagStage.SENT,
                detail = L10n.tp(L10n.t("相册索引与 "), (sentCount), L10n.t(" 张缩略图已发出，等待对方确认")),
            )
        }
    }

    private suspend fun sendAlbumPhoto(session: Session, photoId: String) {
        // 同一张已在回传时，发起方的重试请求不重复排队。
        if (!session.albumPhotoInFlightIds.add(photoId)) return
        try {
            // 已发出且在去重窗口内：分片可能还在路上，整图重传
            // 只会与在途分片互相冲掉对方组装缓冲（60B 活锁根因
            // 之一）。对方 ack 到达清记录；真丢失时窗口过后
            // 对方重发请求即可恢复。
            val lastSentAtMs = session.albumPhotoSentAtMs[photoId]
            if (lastSentAtMs != null &&
                System.currentTimeMillis() - lastSentAtMs <
                ALBUM_PHOTO_RESEND_DEDUP_MS
            ) {
                return
            }
            // 整张原图持锁优先于后续缩略图；最多等当前一张缩略图。
            val sent = session.albumSendMutex.withLock {
                sendAlbumPhotoLocked(session, photoId)
            }
            if (sent) {
                session.albumPhotoSentAtMs[photoId] =
                    System.currentTimeMillis()
            }
        } catch (error: kotlin.coroutines.cancellation.CancellationException) {
            throw error
        } catch (error: Throwable) {
            // 旧实现异常被调用方 runCatching 吞掉：不回错误、
            // 对方只能等满重试周期还不知道原因。现在明示回传
            // album.photo-error，对方立即显示失败+重试入口。
            diag(
                session, DiagStage.FAILED, DiagCode.COLLECT_FAILED,
                L10n.tp(L10n.t("相册原图读取失败："), (error.message ?: L10n.t("未知错误"))),
            )
            if (sessions[session.key] === session) {
                runCatching {
                    sendAlbumPhotoError(
                        session, photoId,
                        L10n.tp(L10n.t("照片读取失败："), (error.message ?: L10n.t("未知错误"))),
                    )
                }
            }
        } finally {
            session.albumPhotoInFlightIds.remove(photoId)
        }
    }

    /** 返回原图分片是否全部发出（供去重窗口记录）。 */
    private suspend fun sendAlbumPhotoLocked(
        session: Session,
        photoId: String,
    ): Boolean {
        val manager = AlbumAccessManager(context())
        // 源头分档：第 7 张起未付费不回原图（与索引截断同口径，
        // 防观看端凭猜测 id 直取）。位置按授权索引顺序计。
        val visible = albumEntriesForPeer(
            session,
            withContext(Dispatchers.IO) {
                manager.queryIndex(MAX_ALBUM_PHOTOS)
            },
        )
        val entry = visible.firstOrNull { it.id == photoId } ?: run {
            sendAlbumPhotoError(
                session, photoId,
                L10n.t("这张照片不在当前可查看范围内（解锁完整功能后可显示全部照片）"),
            )
            return false
        }
        // 视频原片：整文件分片回传（同一 album.photo 通道）。
        // 封顶 48MB：再大分片上千、对方组装内存与等待都失控，
        // 超限明示不回传（缩略图/时长照常显示）。
        if (entry.isVideo) {
            if (entry.sizeBytes > ALBUM_VIDEO_MAX_BYTES) {
                sendAlbumPhotoError(
                    session, photoId,
                    L10n.t("这条视频超过 48MB，暂时不能回传原片，只能看封面"),
                )
                return false
            }
            val videoBytes = withTimeoutOrNull(120_000L) {
                withContext(Dispatchers.IO) {
                    manager.readOriginalBytes(
                        Uri.parse(entry.thumbnailRef),
                        ALBUM_VIDEO_MAX_BYTES,
                    )
                }
            }
            if (videoBytes == null || videoBytes.isEmpty()) {
                sendAlbumPhotoError(
                    session, photoId,
                    L10n.t("视频读取失败或超过 48MB，请重试"),
                )
                return false
            }
            audit(
                session.peerDeviceId, session.scope,
                AuditAction.VIEWED,
                L10n.tp(L10n.t("对方查看了你的相册视频「"), (entry.name), "」"),
                contentRef = sanitizeContentIdentifier(entry.name),
                actor = AuditTrail.ACTOR_PEER,
            )
            val sentVideo = sendBinary(
                session, kind = "album.photo",
                bytes = videoBytes, meta = photoId,
            )
            diag(
                session,
                if (sentVideo) DiagStage.SENT else DiagStage.FAILED,
                if (sentVideo) "" else DiagCode.SEND_FAILED,
                if (sentVideo) {
                    L10n.t("相册视频已发出，等待对方确认")
                } else {
                    L10n.t("相册视频没发出去")
                },
            )
            if (!sentVideo) {
                runCatching {
                    sendAlbumPhotoError(
                        session, photoId,
                        L10n.t("视频发送中断，请重试"),
                    )
                }
            }
            return sentVideo
        }
        // 读图/解码封顶：云相册原图拉取、损坏文件解码都可能
        // 长时间挂住 IO 且持着 albumSendMutex 堵住后续缩略图/
        // 原图。超时即回错误明示，不让对方无限等（60B）。
        // 注：超时只放弃等待，底层阻塞读可能在 IO 线程收尾，
        // 不影响状态机与锁的释放。
        val bytes = withTimeoutOrNull(ALBUM_PHOTO_DECODE_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(entry.thumbnailRef)
                val maxSide = SpeedPolicy.ALBUM_FULL_MAX_LONG_SIDE
                // 必须 ALLOCATOR_SOFTWARE：ImageDecoder 默认可能给硬件位图，
                // 硬件位图 compress(JPEG) 读不了像素、产出空字节，
                // 旧实现空字节分片数为 0 还报「已发出」，对方永远加载不出。
                val bitmap = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        android.graphics.ImageDecoder.decodeBitmap(
                            android.graphics.ImageDecoder.createSource(
                                context().contentResolver, uri,
                            ),
                        ) { decoder, info, _ ->
                            decoder.setAllocator(
                                android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE,
                            )
                            val scale = maxOf(info.size.width, info.size.height)
                                .toFloat() / maxSide
                            if (scale > 1f) {
                                decoder.setTargetSize(
                                    (info.size.width / scale).toInt().coerceAtLeast(1),
                                    (info.size.height / scale).toInt().coerceAtLeast(1),
                                )
                            }
                        }
                    } else {
                        null
                    }
                }.getOrNull() ?: manager.decodeSampled(uri, maxSide)
                bitmap?.let {
                    try {
                        bitmapToJpeg(it, SpeedPolicy.ALBUM_FULL_QUALITY)
                    } finally {
                        it.recycle()
                    }
                }
            }
        }
        if (bytes == null || bytes.isEmpty()) {
            // null 含解码超时与读不到两种：统一明示可重试，
            // 对方立即进入失败态，不再干等满请求周期。
            sendAlbumPhotoError(
                session, photoId,
                L10n.t("照片读取失败或超时，请重试"),
            )
            return false
        }
        audit(
            session.peerDeviceId, session.scope, AuditAction.VIEWED,
            L10n.tp(L10n.t("对方查看了你的相册照片「"), (entry.name), "」"),
            contentRef = sanitizeContentIdentifier(entry.name) +
                if (entry.takenAt > 0L) {
                    L10n.tp(L10n.t("（拍摄 "), (formatActionTime(entry.takenAt)), "）")
                } else {
                    ""
                },
            actor = AuditTrail.ACTOR_PEER,
        )
        val sent = sendBinary(session, kind = "album.photo", bytes = bytes, meta = photoId)
        diag(
            session,
            if (sent) DiagStage.SENT else DiagStage.FAILED,
            if (sent) "" else DiagCode.SEND_FAILED,
            if (sent) L10n.t("相册原图已发出，等待对方确认") else L10n.t("相册原图没发出去"),
        )
        if (!sent) {
            // 分片没发全对方必然拼不齐：尽量回错误让对方立即
            // 明示失败+重试（信令已断时这条也发不出，对方靠
            // 请求期限兜底；迟到分片拼齐仍会覆盖失败态）。
            runCatching {
                sendAlbumPhotoError(session, photoId, L10n.t("原图发送中断，请重试"))
            }
        }
        return sent
    }

    /**
     * 单张原图失败只回 album.photo-error（text="photoId|原因"），
     * 不再发通用 error——旧实现一张读失败就把整个相册会话打成失败。
     */
    private suspend fun sendAlbumPhotoError(
        session: Session,
        photoId: String,
        reason: String,
    ) {
        sendSessionData(
            session,
            SessionDataMessage(
                kind = "album.photo-error",
                sessionKey = session.commandId,
                text = "$photoId|$reason",
            ),
            quiet = true,
        )
    }

    /**
     * 应用情况共享：立即发一次 + 每 15 秒刷新到会话结束/过期。
     * 旧实现只在同意瞬间发一次快照，那一刻前台必然是本软件，
     * 对方永远只看到 My Love；周期刷新后对方切到电话/微信
     * 即可看到真实前台与最近使用。无「使用情况访问」时拉起
     * 系统设置引导页（每会话一次），开启后下一轮自动回传，
     * 不必重新请求。停止/过期在 stopSharing 取消本 Job。
     */
    private fun startAppsSharing(session: Session) {
        if (session.appsJob?.isActive == true) return
        session.appsJob = managerScope.launch {
            while (sessions[session.key] === session &&
                System.currentTimeMillis() < session.expiresAtMs
            ) {
                runCatching { sendAppsSnapshot(session) }
                    .onFailure { error ->
                        diag(
                            session, DiagStage.FAILED, DiagCode.COLLECT_FAILED,
                            L10n.tp(L10n.t("应用情况读取失败："), (error.message ?: L10n.t("未知错误"))),
                        )
                    }
                delay(15_000)
            }
        }
    }

    /** 宿主已拉起/尝试拉起使用情况访问设置页，清待办防重复跳转。 */
    fun onUsageAccessGuideShown(sessionKey: String) {
        takeInFlightSystemAction(
            sessionKey,
            setOf(SystemAction.USAGE_ACCESS_SETTINGS),
        ) ?: return
        // 主人去系统设置找开关期间应用在后台：记时刻，
        // 后台 6 分钟自动关闭 5 分钟内豁免本会话，
        // 开启后周期刷新自动回传（sendAppsSnapshotInternal
        // 查到权限即清零）。
        sessions[sessionKey]?.usageGuideOpenedAtMs =
            System.currentTimeMillis()
    }

    /** 发起方点「发送开启引导」：请对方手机拉起系统设置引导页。 */
    fun requestAppsPermissionGuide(peerDeviceId: String) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.APPS_USAGE)]
            ?: return
        managerScope.launch {
            val sent = sendSessionData(
                session,
                SessionDataMessage(
                    kind = "apps.guide",
                    sessionKey = session.commandId,
                    text = L10n.t("请开启系统「使用情况访问」"),
                ),
            )
            notice(
                if (sent) {
                    L10n.t("已发送开启引导，对方开启后应用情况自动回传")
                } else {
                    L10n.t("开启引导没发出去，请检查网络后重试")
                },
            )
        }
    }

    private suspend fun sendAppsSnapshot(session: Session) {
        if (!session.sendingData.compareAndSet(false, true)) return
        try {
            sendAppsSnapshotInternal(session)
        } finally {
            session.sendingData.set(false)
        }
    }

    private suspend fun sendAppsSnapshotInternal(session: Session) {
        val provider = UsageStatsAppUsageProvider(context(), auditLog)
        val ticket = session.ticket ?: return
        diag(session, DiagStage.COLLECTING, detail = L10n.t("本机正在读取应用使用情况"))
        if (!provider.hasUsageAccessPermission()) {
            diag(
                session, DiagStage.FAILED, DiagCode.PERMISSION_DENIED,
                L10n.t("本机还没开启系统「使用情况访问」，已拉起系统设置引导页"),
            )
            if (!session.appsGuideShown) {
                session.appsGuideShown = true
                notice(
                    L10n.t("查看应用情况需要先开启系统「使用情况访问」：") +
                        L10n.t("在打开的设置页找到 My Love 并允许，开启后自动回传"),
                )
                enqueueSystemAction(session, SystemAction.USAGE_ACCESS_SETTINGS)
            }
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "apps.error",
                    sessionKey = session.commandId,
                    text = L10n.t("对方手机还没开启系统「使用情况访问」") +
                        L10n.t("（已在对方手机打开系统设置引导页，开启后自动回传）"),
                ),
            )
            return
        }
        session.usageGuideOpenedAtMs = 0L
        val begin = provider.beginSession(session.peerDeviceId, ticket)
        if (begin.isFailure) {
            diag(
                session, DiagStage.FAILED, DiagCode.COLLECT_FAILED,
                begin.exceptionOrNull()?.message ?: L10n.t("应用情况会话启动失败"),
            )
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "apps.error",
                    sessionKey = session.commandId,
                    text = begin.exceptionOrNull()?.message ?: L10n.t("应用情况会话启动失败"),
                ),
            )
            return
        }
        val now = System.currentTimeMillis()
        // 近 7 天：24 小时日桶常未落账，只剩本软件一条。
        val snapshot = provider.snapshot(now - 7 * 24 * 3600 * 1000L, now, 50)
        provider.endSession(L10n.t("快照已回传"))
        snapshot.fold(
            onSuccess = { data ->
                val sent = sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "apps.snapshot",
                        sessionKey = session.commandId,
                        text = json.encodeToString(data),
                    ),
                )
                diag(
                    session,
                    if (sent) DiagStage.SENT else DiagStage.FAILED,
                    if (sent) "" else DiagCode.SEND_FAILED,
                    if (sent) {
                        L10n.tp(L10n.t("应用情况已发出（其他应用 "), (data.recentApps.size), L10n.t(" 个")) +
                            L10n.tp(L10n.t("，前台/最近："), (data.currentForeground?.appName ?: L10n.t("无")), "）")
                    } else {
                        L10n.t("应用情况没发出去，等待对方就绪通知后重发")
                    },
                )
            },
            onFailure = { error ->
                diag(
                    session, DiagStage.FAILED, DiagCode.COLLECT_FAILED,
                    error.message ?: L10n.t("应用情况读取失败"),
                )
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "apps.error",
                        sessionKey = session.commandId,
                        text = error.message ?: L10n.t("应用情况读取失败"),
                    ),
                )
            },
        )
    }

    /**
     * 位置共享（共享方）：主动请求定位更新（GPS+网络，5 秒一报）
     * + 立即发一次 lastKnown；无可用位置时发 location.unavailable
     * 明示原因，不发假坐标。旧实现只读 lastKnown 且发纯文本，
     * 对方只能看一行字、无法上地图；现在发结构化 PeerLocationData
     * （WGS-84 原始坐标，地图层转 GCJ-02，见 PeerMapMarker 约定）。
     */
    private fun startLocationSharing(session: Session) {
        session.locationJob?.cancel()
        stopLocationUpdates(session)
        val manager = context().getSystemService(LocationManager::class.java)
        if (manager == null) {
            diag(
                session, DiagStage.FAILED, DiagCode.COLLECT_FAILED,
                L10n.t("本机取不到定位服务"),
            )
            managerScope.launch {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "location.unavailable",
                        sessionKey = session.commandId,
                        text = L10n.t("对方手机取不到定位服务"),
                    ),
                )
            }
            return
        }
        diag(session, DiagStage.COLLECTING, detail = L10n.t("本机正在定位"))
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                managerScope.launch { sendPolicyLocation(session, location) }
            }

            @Deprecated("旧系统回调，保留空实现兼容")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }

            override fun onProviderEnabled(provider: String) = Unit

            override fun onProviderDisabled(provider: String) {
                diag(
                    session, DiagStage.COLLECTING, DiagCode.NO_FIX,
                    L10n.tp(L10n.t("本机定位开关或 "), (provider), L10n.t(" 已关闭，等待可用位置")),
                )
            }
        }
        session.locationListener = listener
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).filter { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }
        if (providers.isEmpty()) {
            diag(
                session, DiagStage.COLLECTING, DiagCode.NO_FIX,
                L10n.t("本机定位开关没打开，打开后自动回传"),
            )
            managerScope.launch {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "location.unavailable",
                        sessionKey = session.commandId,
                        text = L10n.t("对方手机定位开关没打开，请对方打开定位后等待自动回传"),
                    ),
                )
            }
        }
        // 阶段50-4 位置停滞根因：本函数跑在 managerScope
        // （Dispatchers.Default，无 Looper 线程）上，旧实现
        // requestLocationUpdates 不传 Looper，系统因当前线程
        // 没有 Looper 直接抛错，又被 runCatching 静默吞掉——
        // 实时定位监听从未注册成功，只剩 lastKnown 每 10 秒
        // 重发同一份旧位置，年龄一路涨到几千秒。现显式传
        // 主线程 Looper 注册，并核对注册结果：全失败明示
        // 双方，不再假装在定位。
        // 共享设置「实时更新」真生效：开=5 秒一报，关=30 秒一报省电。
        val realtime = LocationPolicyStore
            .contractForPeer(context(), session.peerDeviceId)
            ?.realtimeUpdates == true
        val updateIntervalMs = if (realtime) 5_000L else 30_000L
        var registeredProviders = 0
        for (provider in providers) {
            val registered = runCatching {
                @Suppress("MissingPermission")
                manager.requestLocationUpdates(
                    provider, updateIntervalMs, 0f, listener,
                    Looper.getMainLooper(),
                )
            }.isSuccess
            if (registered) registeredProviders += 1
        }
        if (providers.isNotEmpty() && registeredProviders == 0) {
            diag(
                session, DiagStage.FAILED, DiagCode.COLLECT_FAILED,
                L10n.t("本机定位监听启动失败，实时位置无法更新") +
                    L10n.t("（请检查定位权限与定位开关后重新请求）"),
            )
            managerScope.launch {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "location.unavailable",
                        sessionKey = session.commandId,
                        text = L10n.t("对方手机定位监听启动失败，实时位置") +
                            L10n.t("无法更新，请对方检查定位权限与开关"),
                    ),
                )
            }
        }
        // 立即发一次最近位置（标明时刻，对方界面显示「x 秒前」），
        // 之后靠主动更新 + 10 秒兜底重发最近一次（防单条丢失）。
        session.locationJob = managerScope.launch {
            val first = runCatching { lastKnownLocation(manager) }.getOrNull()
            if (first != null) {
                sendPolicyLocation(session, first)
            } else if (providers.isNotEmpty()) {
                diag(
                    session, DiagStage.COLLECTING, DiagCode.NO_FIX,
                    L10n.t("本机正在定位，拿到位置后自动回传"),
                )
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "location.unavailable",
                        sessionKey = session.commandId,
                        text = L10n.t("对方手机正在定位，拿到位置后自动显示"),
                    ),
                )
            }
            var staleNotifiedForMs = 0L
            while (sessions[session.key] === session &&
                System.currentTimeMillis() < session.expiresAtMs
            ) {
                delay(if (realtime) 10_000 else 60_000)
                // 共享开关/时长在会话中被改：每轮复查，被拦截时
                // 明示对方并停发坐标，不等会话自然结束。
                val suppressReason = locationSuppressReason(session)
                if (suppressReason != null) {
                    notifyLocationSuppressed(session, suppressReason)
                    continue
                }
                val latest = session.lastLocation ?: continue
                sendLocation(session, latest)
                // 位置超过 2 分钟没新样本（后台被系统限流/
                // 信号弱/进程被冻）：明示对方这是最后位置，
                // 不让同一份旧位置每 10 秒重发冒充实时。
                // 每个旧样本只提醒一次，新样本到达自动解除。
                if (latest.ageSeconds() > 120 &&
                    staleNotifiedForMs != latest.capturedAtMs
                ) {
                    staleNotifiedForMs = latest.capturedAtMs
                    diag(
                        session, DiagStage.COLLECTING, DiagCode.NO_FIX,
                        L10n.tp(L10n.t("本机位置已 "), (latest.ageSeconds()), L10n.t(" 秒没更新")) +
                            L10n.t("（后台限流或定位信号弱），对方看到的") +
                            L10n.t("是最后位置"),
                    )
                    sendSessionData(
                        session,
                        SessionDataMessage(
                            kind = "location.unavailable",
                            sessionKey = session.commandId,
                            text = L10n.t("对方位置已超过 2 分钟没更新") +
                                L10n.t("（对方可能在后台或定位信号弱），") +
                                L10n.t("地图显示的是最后位置"),
                        ),
                        quiet = true,
                    )
                }
            }
        }
        audit(session.peerDeviceId, session.scope, AuditAction.STARTED, L10n.t("开始位置共享"))
    }

    private suspend fun sendLocation(session: Session, data: PeerLocationData) {
        val sent = sendSessionData(
            session,
            SessionDataMessage(
                kind = "location",
                sessionKey = session.commandId,
                text = json.encodeToString(data),
            ),
            quiet = true,
        )
        diag(
            session,
            if (sent) DiagStage.SENT else DiagStage.FAILED,
            if (sent) "" else DiagCode.SEND_FAILED,
            if (sent) {
                L10n.tp(L10n.t("位置已发出（"), (data.ageSeconds()), L10n.t(" 秒前的位置）"))
            } else {
                L10n.t("位置没发出去，正在重连，下一轮自动重发")
            },
        )
    }

    /**
     * 位置样本上报变换（共享开关/时长到期/模糊/隐私区/假位置/
     * 速度海拔开关，见 LocationPolicyStore）：被拦截时明示对方
     * 原因（同因只发一次）且不发坐标；通过时发变换后坐标，
     * 同时分发位置历史上报与设备状态自动上报。
     */
    private suspend fun sendPolicyLocation(session: Session, location: Location) {
        val contract = LocationPolicyStore
            .contractForPeer(context(), session.peerDeviceId)
        val decision = LocationPolicyStore.applyToReport(
            context(), contract,
            lat = location.latitude, lng = location.longitude,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
            speedMps = if (location.hasSpeed()) location.speed else null,
            bearingDeg = if (location.hasBearing()) location.bearing else null,
            altitudeMeters = if (location.hasAltitude()) location.altitude else null,
        )
        when (decision) {
            is LocationPolicyStore.ReportDecision.Suppress ->
                notifyLocationSuppressed(session, decision.reason)
            is LocationPolicyStore.ReportDecision.Send -> {
                session.lastLocationSuppressReason = null
                val data = PeerLocationData(
                    deviceId = identityStore.deviceId(),
                    displayName = myDisplayName(),
                    lat = decision.lat,
                    lng = decision.lng,
                    accuracyMeters = decision.accuracyMeters,
                    capturedAtMs = location.time,
                    provider = location.provider,
                    speedMps = decision.speedMps,
                    speedAccuracyMps = if (decision.speedMps != null &&
                        location.hasSpeedAccuracy()
                    ) {
                        location.speedAccuracyMetersPerSecond
                    } else {
                        null
                    },
                    bearingDeg = decision.bearingDeg,
                    altitudeMeters = decision.altitudeMeters,
                    gender = GenderStore(context()).load().wire,
                    masked = decision.maskMessage != null,
                    maskMessage = decision.maskMessage,
                    blurred = decision.blurred,
                )
                session.lastLocation = data
                sendLocation(session, data)
                // 位置历史真上报（内部按群合同/节流/离线队列处理，
                // 隐私区与假位置样本在内部被拦，不进历史）。
                LocationHistoryReporter.onLocationSample(
                    context(),
                    lat = location.latitude, lng = location.longitude,
                    accuracyMeters = data.accuracyMeters,
                    speedMps = decision.speedMps,
                    altitudeMeters = decision.altitudeMeters,
                    capturedAtMs = location.time,
                    provider = location.provider,
                )
                DeviceStatusReporter.maybeReport(context())
            }
        }
    }

    /** 当前合同是否拦截共享（开关关/到期），供重发轮复查。 */
    private fun locationSuppressReason(session: Session): String? {
        val contract = LocationPolicyStore
            .contractForPeer(context(), session.peerDeviceId) ?: return null
        return when {
            !contract.enabled -> L10n.t("对方已关闭向这个群共享位置")
            contract.expired(System.currentTimeMillis()) ->
                L10n.t("对方设置的共享时长已到，位置共享已自动停止")
            else -> null
        }
    }

    private suspend fun notifyLocationSuppressed(
        session: Session,
        reason: String,
    ) {
        if (session.lastLocationSuppressReason == reason) return
        session.lastLocationSuppressReason = reason
        session.lastLocation = null
        diag(session, DiagStage.COLLECTING, DiagCode.NO_FIX, reason)
        sendSessionData(
            session,
            SessionDataMessage(
                kind = "location.unavailable",
                sessionKey = session.commandId,
                text = reason,
            ),
            quiet = true,
        )
    }

    private fun stopLocationUpdates(session: Session) {
        val listener = session.locationListener ?: return
        session.locationListener = null
        runCatching {
            context().getSystemService(LocationManager::class.java)
                ?.removeUpdates(listener)
        }
    }

    private fun lastKnownLocation(manager: LocationManager): Location? {
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        var best: Location? = null
        for (provider in providers) {
            val location = runCatching {
                @Suppress("MissingPermission")
                manager.getLastKnownLocation(provider)
            }.getOrNull() ?: continue
            if (best == null || location.time > best.time) best = location
        }
        return best
    }

    // ---------------------------------------------------------------- WebRTC

    private suspend fun ensureWebRtcPeer(session: Session): WebRtcScreenPeer {
        session.webRtcPeer?.let { return it }
        val factory = ensureWebRtcFactory()
        val iceServers = runCatching {
            TurnConfigClient.fetch(
                ServerConfig.requireBaseUrl(),
                identityStore.deviceId(),
                ensureToken(),
            ).iceServers
        }.getOrDefault(emptyList())
        // 创建段串行化：ICE 先到、开轨、观看端发起可能并发进这里，
        // 旧实现无锁双建 Peer，一个泄漏、一个接渲染器、offer 发在
        // 另一个上，画面永远不通且 native 对象重复释放风险上升。
        return synchronized(session) {
            session.webRtcPeer?.let { return@synchronized it }
            // 拉 TURN 期间会话已被停止：不再建 Peer（建了也
            // 无人关闭，native 对象泄漏+迟到帧推已停会话）。
            if (session.stopped.get()) {
                throw IllegalStateException(L10n.t("会话已结束"))
            }
            val peer = factory.createPeer(
            iceServers = iceServers,
            listener = object : app.paralino.android.interop.webrtc.ScreenPeer.Listener {
                override fun onLocalDescription(description: SdpDescription) {
                    managerScope.launch {
                        runCatching {
                        sendSessionData(
                            session,
                            SessionDataMessage(
                                kind = if (description.type == "offer") {
                                    "webrtc.offer"
                                } else {
                                    "webrtc.answer"
                                },
                                sessionKey = session.commandId,
                                text = json.encodeToString(
                                    mapOf("type" to description.type, "sdp" to description.sdp),
                                ),
                            ),
                        )
                        }.onFailure { error ->
                            diag(
                                session, DiagStage.FAILED, DiagCode.SEND_FAILED,
                                L10n.tp(L10n.t("连接信息没发出去："), (error.message ?: L10n.t("信令出错"))),
                            )
                        }
                    }
                }

                override fun onIceCandidate(candidate: IceCandidateData) {
                    managerScope.launch {
                        // ICE 候选很多：发送失败只记诊断不刷屏，
                        // 更不能让令牌刷新等异常在协程里崩进程。
                        runCatching {
                        sendSessionData(
                            session,
                            SessionDataMessage(
                                kind = "webrtc.ice",
                                sessionKey = session.commandId,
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
                }

                override fun onConnectionStateChanged(state: String) {
                    if (session.scope.isCall && state == "connected") {
                        // 双方都记接通时刻，通话界面据此计时；
                        // 只记首次，ICE 重连不重置时长。
                        _state.update { ui ->
                            if (ui.callConnectedAtMs > 0L) {
                                ui
                            } else {
                                ui.copy(
                                    callConnectedAtMs =
                                        System.currentTimeMillis(),
                                )
                            }
                        }
                        if (!session.outgoing) {
                            diag(
                                session, DiagStage.DISPLAYED,
                                detail = L10n.t("通话已接通"),
                            )
                        }
                    }
                    if (!session.outgoing) return
                    if (state == "connected") {
                        session.iceRestartAttempts = 0
                    }
                    updateOutgoing(session.key) {
                        it.copy(
                            viewerState = state,
                            detail = when {
                                state == "connected" &&
                                    session.scope.isCall -> L10n.t("通话中")
                                state == "connected" ->
                                    L10n.t("正在观看（对方同步可见，可随时停止）")
                                state == "failed" ||
                                    state == "disconnected" ->
                                    L10n.tp(L10n.t("连接中断（"), (state), L10n.t("），正在自动重连…"))
                                state == "closed" ->
                                    L10n.tp(L10n.t("连接已断开（"), (state), L10n.t("），可停止后重新请求"))
                                else -> L10n.tp(L10n.t("正在建立连接（"), (state), "）…")
                            },
                        )
                    }
                    // ICE 断开/失败自动重启（最多 2 轮，3s/8s
                    // 退避）：旧实现只显示已断开，画面声音永不
                    // 恢复。重启 offer 经同一信令发对方再 answer。
                    if ((state == "disconnected" || state == "failed") &&
                        session.iceRestartAttempts < 2 &&
                        !session.stopped.get()
                    ) {
                        session.iceRestartAttempts += 1
                        val attempt = session.iceRestartAttempts
                        managerScope.launch {
                            delay(if (attempt == 1) 3_000L else 8_000L)
                            if (sessions[session.key] === session &&
                                !session.stopped.get()
                            ) {
                                runCatching {
                                    session.webRtcPeer?.restartIceOffer()
                                }
                            }
                        }
                    }
                }

                override fun onDataChannelMessage(data: ByteArray) = Unit

                override fun onError(error: Throwable) {
                    val reason = error.message ?: L10n.t("连接出错")
                    diag(session, DiagStage.FAILED, DiagCode.WEBRTC_FAILED, reason)
                    if (session.outgoing) {
                        updateOutgoing(session.key) {
                            it.copy(
                                viewerState = "failed",
                                detail = L10n.tp(L10n.t("连接出错："), (reason), L10n.t("（可停止后重新请求）")),
                            )
                        }
                    } else {
                        notice(L10n.tp((scopeTitle(session.scope)), L10n.t("共享出错："), (reason), L10n.t("（已通知对方）")))
                        // 采集端出错必须回传发起方，旧实现只本地弹窗，
                        // 发起方一直停在「正在建立连接」。
                        managerScope.launch {
                            runCatching {
                                sendSessionError(
                                    session,
                                    L10n.tp(L10n.t("对方"), (scopeTitle(session.scope)), L10n.t("出错："), (reason)),
                                )
                            }
                        }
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
            // 观看页先就绪暂存的渲染器现在接上：优先查独立
            // 暂存表（attach 时 session 可能还不存在），
            // session 内暂存作兼容兜底。
            val pendingSink = pendingRemoteSinks[session.key]
                ?: session.pendingRemoteSink
            pendingSink?.let { sink ->
                session.pendingRemoteSink = sink
                runCatching { peer.remoteVideoSink = sink }
            }
            pendingLocalSinks[session.key]?.let { sink ->
                runCatching { peer.localVideoSink = sink }
            }
            // 录制先于 Peer 创建时（观看页先点录制），新 Peer 接上录制 sink。
            session.vaultRecorder?.let { recorder ->
                runCatching { peer.remoteVideoRecordingSink = recorder }
            }
            peer
        }
    }

    private suspend fun startWebRtcAsViewer(session: Session) {
        runCatching {
            val peer = ensureWebRtcPeer(session)
            if (session.scope.isCall) {
                // 通话拨打方：先开本机前台服务+本地轨再发 offer，
                // offer 带 sendrecv 音/视频 m-line，对方接听开轨
                // 后 answer 双向接通。权限拨打前已校验，这里
                // 再复查，缺失明确失败并通知对方挂断，
                // 不让接听方干等。
                startCallCapture(session, peer)
            }
            // 观看端不加本地轨，只收对方轨；offer 由观看端发起，
            // 对方同意并完成系统授权后 addTrack 再 answer。
            peer.createOffer()
            updateOutgoing(session.key) {
                it.copy(
                    detail = if (session.scope.isCall) {
                        L10n.t("对方已接听，正在建立通话连接…")
                    } else {
                        L10n.t("对方已同意，正在建立连接（等待对方系统授权）…")
                    },
                )
            }
        }.onFailure { error ->
            val reason = L10n.tp(L10n.t("连接建立失败："), (error.message ?: L10n.t("视频组件初始化失败"))) +
                L10n.t("（请重启应用后重新请求）")
            setOutgoingDiag(session.key, DiagStage.FAILED, DiagCode.WEBRTC_FAILED, reason)
            if (session.scope.isCall) {
                // 拨打方本地启动失败必须通知接听方挂断，
                // 否则对方一直停在通话界面等声音。
                runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
                runCatching { sendStop(session, L10n.t("拨打方启动失败，通话已结束")) }
                stopCallForegroundService(session)
            }
            failOutgoing(session, reason)
        }
    }

    /**
     * 通话本机采集启动（拨打/接听共用）：先起对应前台服务
     * （语音=mic 服务，视频=camera|microphone 服务，常驻
     * 通知明示通话中）并等服务真正进入前台，再开本地轨。
     * 顺序与摄像头/麦克风共享一致：Android 14+ 服务未就绪
     * 就开 Camera2/录音会被系统拒绝甚至 native 崩。
     * 权限在此复查，缺失抛中文原因由调用方明示双方。
     */
    private suspend fun startCallCapture(
        session: Session,
        peer: WebRtcScreenPeer,
    ) {
        val video = session.scope == ConsentScope.CALL_VIDEO
        if (!hasPermission(Manifest.permission.RECORD_AUDIO) ||
            (video && !hasPermission(Manifest.permission.CAMERA))
        ) {
            throw IllegalStateException(
                if (video) {
                    L10n.t("未授予麦克风/摄像头权限，未开始通话")
                } else {
                    L10n.t("未授予麦克风权限，未开始通话")
                },
            )
        }
        val serviceStarted = if (video) {
            CameraShareService.start(
                context(), session.peerDeviceId,
                CameraFacing.FRONT, includeMicrophone = true,
                notificationTitle = L10n.t("视频通话中 · 点击挂断"),
            )
        } else {
            MicShareService.start(
                context(), session.peerDeviceId,
                notificationTitle = L10n.t("语音通话中 · 点击挂断"),
            )
        }
        if (!serviceStarted) {
            throw IllegalStateException(
                L10n.t("通话服务启动被系统拒绝（请保持应用在前台后重试）"),
            )
        }
        // 服务运行中死亡（被系统杀/权限收回/通知停止）挂断
        // 本通话并通知对方；身份守卫防旧会话迟到回调误杀。
        val onServiceStopped: (Boolean, String?, String?) -> Unit =
            { sharing, _, reason ->
                if (!sharing && session.started &&
                    sessions[session.key] === session
                ) {
                    managerScope.launch {
                        notice(
                            L10n.tp(L10n.t("通话已结束："), (reason ?: L10n.t("通话服务被系统停止"))) +
                                L10n.t("（已通知对方）"),
                        )
                        runCatching { sendStop(session, L10n.t("对方通话服务已停止")) }
                        if (session.outgoing) {
                            closeOutgoing(
                                session, OutgoingPhase.STOPPED,
                                L10n.t("通话服务被系统停止，已挂断"),
                            )
                        } else {
                            stopSharing(session, reason ?: L10n.t("通话服务停止"))
                        }
                    }
                }
            }
        if (video) {
            CameraShareRuntime.onSharingStateChanged = onServiceStopped
        } else {
            MicShareRuntime.onSharingStateChanged = onServiceStopped
        }
        val latch = if (video) {
            CameraShareRuntime.foregroundLatch
        } else {
            MicShareRuntime.foregroundLatch
        }
        val foregroundReady = withTimeoutOrNull(5_000) {
            latch?.await()
        } ?: false
        if (sessions[session.key] !== session || session.stopped.get()) {
            stopCallForegroundService(session)
            throw IllegalStateException(L10n.t("通话已结束"))
        }
        if (!foregroundReady) {
            stopCallForegroundService(session)
            throw IllegalStateException(
                L10n.t("通话启动被系统拒绝（请保持应用在前台、") +
                    L10n.t("确认权限已允许后重新拨打）"),
            )
        }
        // 本地预览渲染器先就绪时接上（视频通话小窗）。
        pendingLocalSinks[session.key]?.let { sink ->
            runCatching { peer.localVideoSink = sink }
        }
        peer.addMicrophoneTrack()
        if (video) {
            peer.addCameraVideoTrack(
                CameraFacing.FRONT, session.videoQuality.cameraSpec,
            )
        }
        if (session.callMuted) peer.setMicrophoneMuted(true)
        if (session.callCameraOff) peer.setCameraEnabled(false)
        session.started = true
        session.lastViewerSeenMs = System.currentTimeMillis()
    }

    /** 停通话前台服务（身份守卫：同 key 已是新会话不误停）。 */
    private fun stopCallForegroundService(session: Session) {
        val owner = sessions[session.key]
        if (owner != null && owner !== session) return
        if (session.scope == ConsentScope.CALL_VIDEO) {
            runCatching { CameraShareService.stop(context()) }
        } else if (session.scope == ConsentScope.CALL_AUDIO) {
            runCatching { MicShareService.stop(context()) }
        }
    }

    /**
     * 接听方开本机采集：权限齐全才开，失败明示双方并挂断。
     * offer 可能已先到暂存，轨加好后 flushPendingOffer 接通；
     * 同时启动心跳让拨打方能判定本机仍在通话（被杀/断网
     * 90 秒无心跳对方自动挂断，不无限等待）。
     */
    private suspend fun startCallSharing(session: Session) {
        if (session.started) return
        runCatching {
            val peer = ensureWebRtcPeer(session)
            startCallCapture(session, peer)
            diag(
                session, DiagStage.COLLECTING,
                detail = L10n.t("已接听，正在与对方建立通话连接"),
            )
            session.viewerHeartbeatJob?.cancel()
            session.viewerHeartbeatJob = managerScope.launch {
                while (sessions[session.key] === session &&
                    !session.stopped.get()
                ) {
                    runCatching {
                        sendSessionData(
                            session,
                            SessionDataMessage(
                                kind = "viewer.heartbeat",
                                sessionKey = session.commandId,
                            ),
                            quiet = true,
                        )
                    }
                    delay(10_000)
                }
            }
            flushPendingOffer(session)
        }.onFailure { error ->
            if (session.stopped.get()) return@onFailure
            val reason = L10n.tp(L10n.t("通话启动失败："), (error.message ?: L10n.t("未知错误")))
            diag(session, DiagStage.FAILED, DiagCode.COLLECT_FAILED, reason)
            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
            runCatching { sendSessionError(session, L10n.tp(L10n.t("对方"), (reason))) }
            runCatching { sendStop(session, L10n.t("对方通话启动失败，已挂断")) }
            stopSharing(session, L10n.t("通话启动失败"))
        }
    }

    /**
     * 观看端渲染注入：面板把 SurfaceViewRenderer 的 sink 交进来。
     * session/Peer 还没建都先无条件暂存（见 [pendingRemoteSinks]），
     * 绝不因查不到 session 丢弃——那是 ICE 已连接却黑屏的根因。
     * sink=null 为旧解绑入口（无身份信息，直接清暂存+解绑）；
     * 新代码请用 [detachRemoteVideoSink] 做身份核对解绑。
     */
    fun attachRemoteVideoSink(
        peerDeviceId: String,
        scope: ConsentScope,
        sink: org.webrtc.VideoSink?,
    ) {
        val key = sessionKey(peerDeviceId, scope)
        if (sink == null) {
            pendingRemoteSinks.remove(key)
        } else {
            pendingRemoteSinks[key] = sink
        }
        val session = sessions[key] ?: return
        session.pendingRemoteSink = sink
        runCatching { session.webRtcPeer?.remoteVideoSink = sink }
    }

    /**
     * 身份核对解绑：只有暂存/已绑的正是这个 sink 才清，
     * 防旧渲染器迟到 onDispose 把新渲染器的绑定误清
     * （重组/重试时新旧 DisposableEffect 交错）。
     */
    fun detachRemoteVideoSink(
        peerDeviceId: String,
        scope: ConsentScope,
        sink: org.webrtc.VideoSink,
    ) {
        val key = sessionKey(peerDeviceId, scope)
        pendingRemoteSinks.remove(key, sink)
        val session = sessions[key] ?: return
        if (session.pendingRemoteSink === sink) {
            session.pendingRemoteSink = null
        }
        val peer = session.webRtcPeer
        if (peer != null && peer.remoteVideoSink === sink) {
            runCatching { peer.remoteVideoSink = null }
        }
    }

    /** 视频通话本地预览渲染注入（同远端 sink 暂存口径）。 */
    fun attachLocalVideoSink(
        peerDeviceId: String,
        scope: ConsentScope,
        sink: org.webrtc.VideoSink?,
    ) {
        val key = sessionKey(peerDeviceId, scope)
        if (sink == null) {
            pendingLocalSinks.remove(key)
        } else {
            pendingLocalSinks[key] = sink
        }
        val session = sessions[key] ?: return
        runCatching { session.webRtcPeer?.localVideoSink = sink }
    }

    fun detachLocalVideoSink(
        peerDeviceId: String,
        scope: ConsentScope,
        sink: org.webrtc.VideoSink,
    ) {
        val key = sessionKey(peerDeviceId, scope)
        pendingLocalSinks.remove(key, sink)
        val peer = sessions[key]?.webRtcPeer
        if (peer != null && peer.localVideoSink === sink) {
            runCatching { peer.localVideoSink = null }
        }
    }

    // ---------------------------------------------------------------- 会话数据

    /**
     * 发送一条会话数据（加密后经信令）。返回是否真正发出；
     * 失败写诊断（quiet 时不覆盖，如 ack/ready/位置周期重发）。
     * 旧实现不看发送结果，失败静默，对方永远停在「正在建立会话」。
     */
    private suspend fun sendSessionData(
        session: Session,
        message: SessionDataMessage,
        quiet: Boolean = false,
    ): Boolean {
        val key = session.sessionKey
        if (key == null) {
            if (!quiet) {
                diag(
                    session, DiagStage.FAILED, DiagCode.SEND_FAILED,
                    L10n.t("会话密钥还没建立，数据未发出"),
                )
            }
            return false
        }
        val cipher = InteropSessionCrypto.encryptToBase64(
            key,
            json.encodeToString(message).toByteArray(Charsets.UTF_8),
        )
        val sent = sendSignaling(
            session.peerDeviceId,
            InteropMessageType.SESSION_DATA,
            cipher,
        )
        if (!sent && !quiet) {
            diag(
                session, DiagStage.FAILED, DiagCode.SIGNALING_TIMEOUT,
                L10n.t("信令连接未建立，数据未发出，正在重连"),
            )
            scheduleReconnect(session.peerDeviceId)
        }
        return sent
    }

    private suspend fun sendBinary(
        session: Session,
        kind: String,
        bytes: ByteArray,
        meta: String,
    ): Boolean {
        // 空字节旧实现分片数为 0、循环不跑还返回 true（假成功）。
        if (bytes.isEmpty()) return false
        val transferId = UUID.randomUUID().toString()
        val total = (bytes.size + CHUNK_BYTES - 1) / CHUNK_BYTES
        for (index in 0 until total) {
            val chunk = bytes.copyOfRange(
                index * CHUNK_BYTES,
                minOf(bytes.size, (index + 1) * CHUNK_BYTES),
            )
            val sent = sendSessionData(
                session,
                SessionDataMessage(
                    kind = kind,
                    sessionKey = session.commandId,
                    text = meta,
                    transferId = transferId,
                    chunkIndex = index,
                    chunkTotal = total,
                    chunkBase64 = Base64.encodeToString(chunk, Base64.NO_WRAP),
                ),
            )
            // 任一分片没发出去整图必然拼不齐：立即停，不再逐片
            // 等建连/刷令牌把发送锁堵住几十秒（60B），调用方
            // 据 false 明示失败，对方重发请求可整图重传。
            if (!sent) return false
        }
        return true
    }

    /** 发出待确认截屏（完整图）；ack 前可重复调用重发。 */
    private suspend fun sendPendingScreenshot(session: Session) {
        val pending = session.pendingScreenshot ?: return
        val sent = sendBinary(
            session, kind = "screenshot",
            bytes = pending.first, meta = pending.second,
        )
        session.pendingScreenshotCipher?.let { cipher ->
            sendBinary(
                session, kind = "screenshot.fullcipher",
                bytes = cipher.first, meta = cipher.second,
            )
        }
        diag(
            session,
            if (sent) DiagStage.SENT else DiagStage.FAILED,
            if (sent) "" else DiagCode.SEND_FAILED,
            if (sent) L10n.t("截屏已发出，等待对方确认收到") else L10n.t("截屏没发出去，等待对方就绪通知后重发"),
        )
    }

    private suspend fun sendSessionError(session: Session, text: String) {
        sendSessionData(
            session,
            SessionDataMessage(
                kind = "error",
                sessionKey = session.commandId,
                text = text,
            ),
            quiet = true,
        )
    }

    /** 回 ack：告诉对方这项数据已收到并显示，对方据此停重发/停会话。 */
    private fun sendAck(session: Session, kind: String) {
        if (!session.ackedKinds.add(kind)) return
        managerScope.launch {
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "ack",
                    sessionKey = session.commandId,
                    text = kind,
                ),
                quiet = true,
            )
        }
    }

    private suspend fun handleSessionData(peerDeviceId: String, cipherBase64: String) {
        val peerSessions = sessions.values.filter { it.peerDeviceId == peerDeviceId }
        val candidates = peerSessions.filter { it.sessionKey != null }
        if (candidates.isEmpty()) {
            // 数据比 grant 先到（对方同意后立刻回传）：暂存密文，
            // grant 到达派生密钥后重放。旧实现直接丢弃，一次性
            // 数据（相册索引/应用情况/截屏）就此永失。
            val waiting = peerSessions.firstOrNull { it.outgoing }
            if (waiting != null) {
                synchronized(pendingCipherByPeer) {
                    val list = pendingCipherByPeer.getOrPut(peerDeviceId) {
                        mutableListOf()
                    }
                    // 相册索引后紧跟至多 200 张缩略图，128 的旧上限会把后面的丢掉。
                    if (list.size < 640) list.add(cipherBase64)
                }
                diag(
                    waiting, DiagStage.RECEIVED, DiagCode.DATA_BEFORE_GRANT,
                    L10n.t("数据已先到，等待授权到达后解密显示"),
                )
            }
            return
        }
        // 可能多个 scope，逐个试解密，GCM 认证决定归属；
        // 单个候选失败不能放弃其余候选（旧实现 return 退出全循环）。
        var lastFailureCode = DiagCode.DECRYPT_FAILED
        var lastFailureDetail = L10n.t("收到数据但解密失败（密钥不一致或数据损坏）")
        for (session in candidates) {
            val plain = runCatching {
                InteropSessionCrypto.decryptFromBase64(session.sessionKey!!, cipherBase64)
            }.getOrNull() ?: continue
            val message = runCatching {
                json.decodeFromString<SessionDataMessage>(String(plain, Charsets.UTF_8))
            }.getOrNull()
            if (message == null) {
                lastFailureCode = DiagCode.PARSE_FAILED
                lastFailureDetail = L10n.t("数据已解密但内容解析失败")
                continue
            }
            // 线缆会话标识 = commandId（两端一致）。兼容旧版对端：
            // 旧版发的是发送方本机 key「接收方deviceId|scope」，
            // 即本机 deviceId|scope，或发起方 key「对方deviceId|scope」。
            val myId = identityStore.deviceId()
            val acceptedIds = setOf(
                session.commandId,
                session.key,
                "$myId|${session.scope.wireName}",
            )
            if (message.sessionKey !in acceptedIds) {
                lastFailureCode = DiagCode.SESSION_ID_MISMATCH
                lastFailureDetail = L10n.t("数据会话标识对不上，已丢弃（请两台手机都更新到同一版本）")
                continue
            }
            if (session.outgoing && message.kind !in setOf("ack", "ready")) {
                setOutgoingDiag(
                    session.key, DiagStage.DECRYPTED,
                    detail = L10n.tp(L10n.t("已收到并解密对方数据（"), (message.kind), "）"),
                )
            }
            handleSessionMessage(session, message)
            return
        }
        // 全部候选都处理不了：写诊断，不再静默。
        candidates.firstOrNull { it.outgoing }?.let { session ->
            diag(session, DiagStage.FAILED, lastFailureCode, lastFailureDetail)
        } ?: candidates.firstOrNull()?.let { session ->
            diag(session, DiagStage.FAILED, lastFailureCode, lastFailureDetail)
        }
    }

    private suspend fun handleSessionMessage(session: Session, message: SessionDataMessage) {
        when (message.kind) {
            "viewer.heartbeat" -> {
                // 申请方还在功能项里：更新在场并确保采集已开始
                // （ready 丢失时心跳也能触发开始）。
                if (!session.outgoing) {
                    maybeStartSharing(session)
                } else if (session.scope.isCall) {
                    // 接听方心跳：拨打方据此判定对方仍在通话，
                    // 对方被杀/断网 90 秒无心跳自动挂断。
                    session.lastViewerSeenMs = System.currentTimeMillis()
                }
            }
            "call.state" -> {
                // 对方静音/关摄像头状态（加密会话消息同步）：
                // 界面明示「对方已静音/已关闭摄像头」。
                if (session.scope.isCall) {
                    val parts = message.text.split("|")
                    _state.update {
                        it.copy(
                            callPeerMuted = parts.getOrNull(0) == "1",
                            callPeerCameraOff =
                                parts.getOrNull(1) == "1",
                        )
                    }
                }
            }
            "ready" -> {
                // 发起方会话密钥就绪。旧实现此处无动作：同意时若数据
                // 没发出去/对方没收到，就永远没人重发。现在按 ack
                // 状态补发一次性数据（异步，不堵信令串行链）。
                if (session.outgoing) return
                session.peerReady = true
                val wasStarted = session.sharingStarted
                maybeStartSharing(session)
                // 首次 ready 已触发开始采集（初始数据随之回传）；
                // 已开始后的 ready 才走下面的补发逻辑。
                if (!wasStarted) return
                managerScope.launch {
                    runCatching {
                        when (session.scope) {
                            ConsentScope.ALBUM_READ -> {
                                if ("album.index" !in session.ackedKinds) {
                                    sendAlbumIndex(session)
                                } else if ("album.thumbs-done" !in session.ackedKinds) {
                                    sendAlbumThumbs(session)
                                }
                            }
                            ConsentScope.APPS_USAGE -> startAppsSharing(session)
                            ConsentScope.LOCATION_SHARE -> {
                                session.lastLocation?.let { sendLocation(session, it) }
                            }
                            ConsentScope.SCREEN_CAPTURE -> {
                                if ("screenshot" !in session.ackedKinds &&
                                    session.pendingScreenshot != null
                                ) {
                                    sendPendingScreenshot(session)
                                }
                            }
                            ConsentScope.DEVICE_STATUS ->
                                sendDeviceStatusOnce(session)
                            ConsentScope.CLIPBOARD_SHARE -> {
                                if ("clipboard" !in session.ackedKinds) {
                                    // 上一帧没被确认：按当下内容强制重发，
                                    // 不受指纹去重挡住。
                                    sendOwnClipboard(session, force = true)
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
            "ack" -> {
                // 对方确认收到并显示：停重发；截屏到此才停会话。
                // 阶段 F 文件/语音/剪贴板是发起方发送，ack 回到发起方。
                if (session.outgoing) {
                    if (message.text in setOf("file.data", "voice.data", "clipboard")) {
                        session.ackedKinds.add(message.text)
                        setOutgoingDiag(
                            session.key, DiagStage.DISPLAYED,
                            detail = L10n.tp(L10n.t("对方已收到（"), (message.text), "）"),
                        )
                        updateOutgoing(session.key) {
                            it.copy(detail = L10n.t("对方已收到"))
                        }
                    }
                    return
                }
                session.ackedKinds.add(message.text)
                // 原图逐张 ack：清该图发送去重记录，对方再点
                // 同图可立即重传；旧版对端只 ack "album.photo"
                // （不带 id）时清全部，口径兼容（60B）。
                if (message.text.startsWith("album.photo:")) {
                    session.albumPhotoSentAtMs.remove(
                        message.text.removePrefix("album.photo:"),
                    )
                } else if (message.text == "album.photo") {
                    session.albumPhotoSentAtMs.clear()
                }
                diag(
                    session, DiagStage.DISPLAYED,
                    detail = L10n.tp(L10n.t("对方已收到并显示（"), (message.text), "）"),
                )
                if (message.text == "screenshot") {
                    session.ackTimeoutJob?.cancel()
                    session.pendingScreenshot = null
                    session.pendingScreenshotCipher = null
                    stopSharing(session, L10n.t("截屏完成"))
                }
            }
            "session.waiting-foreground" -> {
                // 对方已授权但应用在后台，系统不允许后台开始：
                // 明示等待对方打开应用（打开后自动开始），
                // 不打成失败、不停会话（阶段50-4）。
                if (session.outgoing) {
                    setOutgoingDiag(
                        session.key, DiagStage.COLLECTING,
                        DiagCode.WAITING_PEER_FOREGROUND, message.text,
                    )
                    updateOutgoing(session.key) {
                        it.copy(detail = message.text)
                    }
                }
            }
            "session.foreground-resumed" -> {
                if (session.outgoing) {
                    setOutgoingDiag(
                        session.key, DiagStage.COLLECTING,
                        detail = message.text,
                    )
                    updateOutgoing(session.key) {
                        it.copy(detail = message.text)
                    }
                }
            }
            "error" -> {
                if (session.outgoing) {
                    setOutgoingDiag(
                        session.key, DiagStage.FAILED,
                        DiagCode.PEER_ERROR, message.text,
                    )
                    failOutgoing(session, message.text)
                } else {
                    diag(
                        session, DiagStage.FAILED,
                        DiagCode.PEER_ERROR, message.text,
                    )
                    notice(message.text)
                    // 通话对方启动失败：本机同步挂断，
                    // 不停在通话界面等声音。
                    if (session.scope.isCall) {
                        stopSharing(session, L10n.t("对方通话启动失败"))
                    }
                }
            }
            "album.index" -> {
                val entries = runCatching {
                    json.decodeFromString<List<app.paralino.android.interop.album.AlbumIndexEntry>>(
                        message.text,
                    )
                }.getOrNull()
                if (entries == null) {
                    setOutgoingDiag(
                        session.key, DiagStage.FAILED,
                        DiagCode.PARSE_FAILED, L10n.t("相册索引解析失败"),
                    )
                    return
                }
                updateOutgoing(session.key) { ui ->
                    // 重发索引时保留已收到的缩略图/原图，不清零闪烁。
                    val existing = ui.albumPhotos.associateBy { it.id }
                    ui.copy(
                        albumLoading = false,
                        // 阶段45-A 文案：未付费源头只回传前6张，
                        // 不得写成对方只授权了6张；提示解锁后
                        // 显示全部照片。付费后不提张数限制。
                        detail = if (paidFeaturesUnlocked() ||
                            entries.size < app.paralino.android.interop
                                .billing.PaidFeatureConfig
                                .FREE_ALBUM_PHOTO_LIMIT
                        ) {
                            L10n.t("对方已同意 · 仅显示授权范围内的照片")
                        } else {
                            L10n.t("对方已同意 · 解锁完整功能后可显示全部照片")
                        },
                        albumPhotos = entries.map { entry ->
                            AlbumPhotoData(
                                id = entry.id,
                                label = entry.name.ifBlank {
                                    if (entry.isVideo) {
                                        L10n.t("视频")
                                    } else {
                                        L10n.t("照片")
                                    }
                                },
                                isVideo = entry.isVideo,
                                durationMs = entry.durationMs,
                                takenAtText = entry.takenAt.takeIf { t -> t > 0 }?.let { t ->
                                    java.text.SimpleDateFormat(
                                        "yyyy-MM-dd HH:mm",
                                        java.util.Locale.CHINA,
                                    ).format(java.util.Date(t))
                                },
                                thumbJpeg = existing[entry.id]?.thumbJpeg,
                                fullJpeg = existing[entry.id]?.fullJpeg,
                                thumbFailed = existing[entry.id]?.thumbFailed == true &&
                                    existing[entry.id]?.thumbJpeg == null,
                                fullFailed = existing[entry.id]?.fullFailed == true &&
                                    existing[entry.id]?.fullJpeg == null,
                            )
                        },
                    )
                }
                setOutgoingDiag(
                    session.key, DiagStage.DISPLAYED,
                    detail = L10n.tp(L10n.t("相册索引 "), (entries.size), L10n.t(" 项已显示，缩略图陆续到达")),
                )
                audit(
                    session.peerDeviceId, session.scope,
                    AuditAction.VIEWED,
                    L10n.tp(L10n.t("查看了对方相册索引（"), (entries.size), L10n.t(" 项）")),
                    contentRef = L10n.tp(L10n.t("相册索引 "), (entries.size), L10n.t(" 项")),
                    actor = AuditTrail.ACTOR_SELF,
                    reportToPeer = true,
                )
                sendAck(session, "album.index")
                session.albumThumbRequestRounds = 0
                startAlbumThumbWatchdog(session)
            }
            "album.thumbs-done" -> {
                // text="已发数|读取失败id逗号串"（旧版只有已发数，兼容）。
                val failedIds = message.text.substringAfter("|", "")
                    .split(",").filter { it.isNotBlank() }.toSet()
                if (failedIds.isNotEmpty()) {
                    updateOutgoing(session.key) { ui ->
                        ui.copy(
                            albumPhotos = ui.albumPhotos.map { photo ->
                                if (photo.id in failedIds &&
                                    photo.thumbJpeg == null
                                ) {
                                    photo.copy(thumbFailed = true)
                                } else {
                                    photo
                                }
                            },
                        )
                    }
                }
                val photos = _state.value.outgoing[session.key]
                    ?.albumPhotos.orEmpty()
                val count = photos.count { it.thumbJpeg != null }
                setOutgoingDiag(
                    session.key, DiagStage.DISPLAYED,
                    detail = L10n.tp(L10n.t("缩略图已到达 "), (count), "/", (photos.size), L10n.t(" 张，点开照片看原图")),
                )
                sendAck(session, "album.thumbs-done")
                // 对方说发完了但本地仍缺（分片丢失等）：立刻补发请求，
                // 不再停在粉红占位。轮数上限防两端来回打转。
                if (photos.any { it.thumbJpeg == null && !it.thumbFailed }) {
                    requestMissingAlbumThumbs(session)
                }
            }
            "album.error" -> {
                updateOutgoing(session.key) {
                    it.copy(albumLoading = false, detail = message.text)
                }
                setOutgoingDiag(
                    session.key, DiagStage.FAILED,
                    DiagCode.COLLECT_FAILED, message.text,
                )
            }
            "album.thumb", "album.photo", "screenshot", "screenshot.fullcipher",
            "file.data", "voice.data" -> {
                val assembled = assembleChunk(message)
                if (assembled == null) {
                    // 原图分片进展打点：请求状态机据此顺延期限、
                    // 不在传输中途盲目重发整图（60B）。
                    if (message.kind == "album.photo") {
                        albumPhotoChunkProgressMs[
                            session.commandId + "|" + message.text
                        ] = System.currentTimeMillis()
                    }
                    val received = chunkBuffers[message.transferId]?.size ?: 0
                    diag(
                        session, DiagStage.RECEIVED,
                        DiagCode.CHUNK_INCOMPLETE,
                        L10n.tp(L10n.t("正在接收"), (message.kind), L10n.t("分片 "), (received), "/", (message.chunkTotal)),
                    )
                    return
                }
                when (message.kind) {
                    "screenshot" -> {
                        updateOutgoing(session.key) {
                            it.copy(
                                phase = OutgoingPhase.ACTIVE,
                                // 阶段45-A：截屏完整显示，
                                // 敏感内容打码照常。
                                detail = L10n.t("截屏已回传（完整显示，敏感内容已打码）"),
                                screenshotJpeg = assembled,
                                screenshotFullPaid = true,
                            )
                        }
                        setOutgoingDiag(
                            session.key, DiagStage.DISPLAYED,
                            detail = L10n.tp(L10n.t("截屏已显示（"), (assembled.size / 1024), " KB）"),
                        )
                        audit(
                            session.peerDeviceId, session.scope,
                            AuditAction.CAPTURED,
                            L10n.tp(L10n.t("查看了对方截屏（"), (assembled.size / 1024), " KB）"),
                            contentRef = L10n.t("截屏 ") + formatActionTime(
                                System.currentTimeMillis(),
                            ),
                            actor = AuditTrail.ACTOR_SELF,
                            reportToPeer = true,
                        )
                        sendAck(session, "screenshot")
                    }
                    "screenshot.fullcipher" -> updateOutgoing(session.key) {
                        it.copy(
                            screenshotFullCipher = assembled,
                            screenshotId = message.text,
                        )
                    }
                    "album.thumb" -> {
                        updateOutgoing(session.key) { ui ->
                            ui.copy(
                                albumPhotos = ui.albumPhotos.map { photo ->
                                    if (photo.id == message.text) {
                                        photo.copy(
                                            thumbJpeg = assembled,
                                            thumbFailed = false,
                                        )
                                    } else {
                                        photo
                                    }
                                },
                            )
                        }
                        val album = _state.value.outgoing[session.key]
                            ?.albumPhotos.orEmpty()
                        val count = album.count { it.thumbJpeg != null }
                        // 每张都写诊断会让整页跟着重组 200 次；
                        // 每 10 张或到齐时才更新诊断文案。
                        if (count % 10 == 0 || count >= album.size) {
                            setOutgoingDiag(
                                session.key, DiagStage.DISPLAYED,
                                detail = L10n.t("相册已显示，缩略图已到达 ") +
                                    L10n.tp((count), "/", (album.size), L10n.t(" 张")),
                            )
                        }
                    }
                    "album.photo" -> {
                        updateOutgoing(session.key) { ui ->
                            ui.copy(
                                albumPhotos = ui.albumPhotos.map { photo ->
                                    if (photo.id == message.text) {
                                        photo.copy(
                                            fullJpeg = assembled,
                                            fullFailed = false,
                                        )
                                    } else {
                                        photo
                                    }
                                },
                            )
                        }
                        setOutgoingDiag(
                            session.key, DiagStage.DISPLAYED,
                            detail = L10n.t("相册原图已显示"),
                        )
                        // 查看原图逐张留痕（文件名+拍摄时间），
                        // 上报对方：主人能查哪张被看过。
                        val viewedPhoto = _state.value
                            .outgoing[session.key]?.albumPhotos
                            ?.firstOrNull { it.id == message.text }
                        audit(
                            session.peerDeviceId, session.scope,
                            AuditAction.VIEWED,
                            L10n.t("查看了对方相册照片") +
                                (viewedPhoto?.label
                                    ?.let { "「$it」" } ?: ""),
                            contentRef = sanitizeContentIdentifier(
                                viewedPhoto?.label ?: L10n.t("相册照片"),
                            ) + (viewedPhoto?.takenAtText
                                ?.let { L10n.tp(L10n.t("（拍摄 "), (it), "）") } ?: ""),
                            actor = AuditTrail.ACTOR_SELF,
                            reportToPeer = true,
                        )
                        albumPhotoChunkProgressMs.remove(
                            session.commandId + "|" + message.text,
                        )
                        albumPhotoRequestJobs.remove(
                            session.commandId + "|" + message.text,
                        )?.cancel()
                        // 逐张 ack 带 photoId：共享方据此清该图去重
                        // 记录（旧版只 ack kind 且 ackedKinds 去重，
                        // 第一张之后再无 ack）。旧版对端收到带 id
                        // 的 ack 只记 ackedKinds，无副作用。
                        sendAck(session, "album.photo:" + message.text)
                    }
                    "file.data" -> handleReceivedFile(session, assembled)
                    "voice.data" -> handleReceivedVoice(session, assembled)
                }
            }
            "album.request-photo" -> {
                if (!session.outgoing) {
                    diag(session, DiagStage.COLLECTING, detail = L10n.t("对方点开了照片，本机正在回传原图"))
                    managerScope.launch {
                        runCatching { sendAlbumPhoto(session, message.text) }
                    }
                }
            }
            "album.request-thumbs" -> {
                if (!session.outgoing) {
                    val ids = message.text.split(",")
                        .filter { it.isNotBlank() }.toSet()
                    if (ids.isNotEmpty()) {
                        managerScope.launch {
                            runCatching {
                                sendAlbumThumbs(
                                    session, onlyIds = ids, force = true,
                                )
                            }
                        }
                    }
                }
            }
            "album.photo-error" -> {
                if (session.outgoing) {
                    val photoId = message.text.substringBefore("|")
                    val reason = message.text.substringAfter("|", L10n.t("照片读取失败"))
                    albumPhotoChunkProgressMs.remove(
                        session.commandId + "|" + photoId,
                    )
                    albumPhotoRequestJobs.remove(
                        session.commandId + "|" + photoId,
                    )?.cancel()
                    updateOutgoing(session.key) { ui ->
                        ui.copy(
                            albumPhotos = ui.albumPhotos.map { photo ->
                                if (photo.id == photoId &&
                                    photo.fullJpeg == null
                                ) {
                                    photo.copy(fullFailed = true)
                                } else {
                                    photo
                                }
                            },
                        )
                    }
                    setOutgoingDiag(
                        session.key, DiagStage.FAILED,
                        DiagCode.COLLECT_FAILED,
                        L10n.tp(L10n.t("原图加载失败："), (reason), L10n.t("（可点重试）")),
                    )
                }
            }
            "apps.snapshot" -> {
                val snapshot = runCatching {
                    json.decodeFromString<AppUsageSnapshot>(message.text)
                }.getOrNull()
                if (snapshot == null) {
                    setOutgoingDiag(
                        session.key, DiagStage.FAILED,
                        DiagCode.PARSE_FAILED, L10n.t("应用情况解析失败"),
                    )
                    return
                }
                updateOutgoing(session.key) {
                    it.copy(
                        appsSnapshot = snapshot,
                        appsPermissionGranted = true,
                        detail = L10n.t("对方应用情况已回传"),
                    )
                }
                setOutgoingDiag(
                    session.key, DiagStage.DISPLAYED,
                    detail = L10n.tp(L10n.t("应用情况已显示（"), (snapshot.recentApps.size), L10n.t(" 个应用）")),
                )
                audit(
                    session.peerDeviceId, session.scope,
                    AuditAction.VIEWED,
                    L10n.tp(L10n.t("查看了对方应用情况（最近 "), (snapshot.recentApps.size), L10n.t(" 个）")),
                    contentRef = L10n.t("应用情况快照"),
                    actor = AuditTrail.ACTOR_SELF,
                    // 周期回传只上报首帧，防痕迹刷屏；本机审计逐帧。
                    reportToPeer = "apps.snapshot" !in session.ackedKinds,
                )
                sendAck(session, "apps.snapshot")
            }
            "apps.guide" -> {
                if (!session.outgoing) {
                    session.appsGuideShown = true
                    notice(
                        L10n.t("对方请你开启系统「使用情况访问」：") +
                            L10n.t("在打开的设置页找到 My Love 并允许，开启后自动回传"),
                    )
                    enqueueSystemAction(session, SystemAction.USAGE_ACCESS_SETTINGS)
                }
            }
            "apps.error" -> {
                updateOutgoing(session.key) {
                    it.copy(appsPermissionGranted = false, detail = message.text)
                }
                setOutgoingDiag(
                    session.key, DiagStage.FAILED,
                    DiagCode.COLLECT_FAILED, message.text,
                )
            }
            "location" -> {
                // 新版结构化 JSON；旧版纯文本兼容（只显示文本、无地图标记）。
                val data = if (message.text.trimStart().startsWith("{")) {
                    runCatching {
                        json.decodeFromString<PeerLocationData>(message.text)
                    }.getOrNull()
                } else {
                    null
                }
                if (data != null) {
                    updateOutgoing(session.key) {
                        it.copy(
                            peerLocation = data,
                            locationText = data.summaryText(),
                            detail = L10n.t("对方位置已回传，地图标记已更新"),
                        )
                    }
                    setOutgoingDiag(
                        session.key, DiagStage.DISPLAYED,
                        detail = L10n.tp(L10n.t("位置已显示在地图（"), (data.ageSeconds()), L10n.t(" 秒前，"), (data.provider ?: L10n.t("定位")), "）"),
                    )
                } else {
                    updateOutgoing(session.key) {
                        it.copy(locationText = message.text, detail = L10n.t("对方位置已回传"))
                    }
                    setOutgoingDiag(
                        session.key, DiagStage.DISPLAYED,
                        detail = L10n.t("位置文本已显示（对方为旧版本，无地图标记）"),
                    )
                }
                if ("location" !in session.ackedKinds) {
                    // 位置持续回传只记首帧查看痕迹（不记坐标），
                    // 后续更新以开始/停止痕迹界定查看时段。
                    audit(
                        session.peerDeviceId, session.scope,
                        AuditAction.VIEWED,
                        L10n.t("开始查看对方位置（会话内持续更新）"),
                        contentRef = L10n.t("位置共享"),
                        actor = AuditTrail.ACTOR_SELF,
                        reportToPeer = true,
                    )
                }
                sendAck(session, "location")
            }
            "location.unavailable" -> {
                updateOutgoing(session.key) {
                    it.copy(detail = message.text)
                }
                setOutgoingDiag(
                    session.key, DiagStage.COLLECTING,
                    DiagCode.NO_FIX, message.text,
                )
            }
            "device.status" -> {
                val snapshot = runCatching {
                    json.decodeFromString<DeviceStatusSnapshot>(message.text)
                }.getOrNull()
                if (snapshot == null) {
                    setOutgoingDiag(
                        session.key, DiagStage.FAILED,
                        DiagCode.PARSE_FAILED, L10n.t("设备状态解析失败"),
                    )
                    return
                }
                updateOutgoing(session.key) {
                    it.copy(
                        deviceStatus = snapshot,
                        detail = L10n.t("对方设备状态已回传"),
                    )
                }
                setOutgoingDiag(
                    session.key, DiagStage.DISPLAYED,
                    detail = L10n.tp(L10n.t("设备状态已显示（电量 "), (snapshot.batteryPercent), "%）"),
                )
                audit(
                    session.peerDeviceId, session.scope,
                    AuditAction.VIEWED,
                    L10n.tp(L10n.t("查看了对方设备状态（电量 "), (snapshot.batteryPercent), "%）"),
                    contentRef = L10n.t("设备状态快照"),
                    actor = AuditTrail.ACTOR_SELF,
                    reportToPeer = "device.status" !in session.ackedKinds,
                )
                sendAck(session, "device.status")
            }
            "device.request" -> {
                if (!session.outgoing &&
                    session.scope == ConsentScope.DEVICE_STATUS
                ) {
                    audit(
                        session.peerDeviceId, session.scope,
                        AuditAction.VIEWED,
                        L10n.t("对方刷新查看了你的设备状态"),
                        contentRef = L10n.t("设备状态快照"),
                        actor = AuditTrail.ACTOR_PEER,
                    )
                    managerScope.launch {
                        runCatching { sendDeviceStatusOnce(session) }
                    }
                }
            }
            "clipboard.request" -> {
                // 对方点「立即刷新」：按本机当下剪贴板强制回传一帧
                // （后台读不到时回 unreadable 状态明示，不假报为空）。
                if (!session.outgoing &&
                    session.scope == ConsentScope.CLIPBOARD_SHARE
                ) {
                    audit(
                        session.peerDeviceId, session.scope,
                        AuditAction.VIEWED,
                        L10n.t("对方刷新查看了你的剪贴板"),
                        contentRef = L10n.t("剪贴板"),
                        actor = AuditTrail.ACTOR_PEER,
                    )
                    managerScope.launch {
                        runCatching { sendOwnClipboard(session, force = true) }
                    }
                }
            }
            "clipboard" -> {
                val decoded = runCatching {
                    json.decodeFromString<ClipboardPayload>(message.text)
                }.getOrNull() ?: return
                // 接收端复检敏感：不只信发送端标记（旧版/漏检时
                // 验证码、卡号仍默认打码显示）。
                val sensitive = decoded.sensitive ||
                    (decoded.text.isNotEmpty() &&
                        ClipboardGuard.looksSensitive(decoded.text))
                // 旧版对端不带 state：空 text 按空处理。
                val state = if (decoded.state == ClipboardPayload.STATE_TEXT &&
                    decoded.text.isEmpty()
                ) {
                    ClipboardPayload.STATE_EMPTY
                } else {
                    decoded.state
                }
                val payload = decoded.copy(sensitive = sensitive, state = state)
                // 审计只记动作，绝不记剪贴板内容。
                audit(
                    session.peerDeviceId, session.scope, AuditAction.VIEWED,
                    when (state) {
                        ClipboardPayload.STATE_TEXT ->
                            L10n.tp(L10n.t("收到剪贴板"), (if (sensitive) L10n.t("（含敏感内容，已打码显示）") else ""))
                        ClipboardPayload.STATE_SENSITIVE_BLOCKED ->
                            L10n.t("对方剪贴板含敏感内容，未自动发送")
                        else -> L10n.tp(L10n.t("对方"), (clipboardStateText(state)))
                    },
                    contentRef = L10n.t("剪贴板"),
                    actor = if (session.outgoing) {
                        AuditTrail.ACTOR_SELF
                    } else {
                        AuditTrail.ACTOR_PEER
                    },
                    // 查看方上报首帧；敏感拦截结果明示已拒绝。
                    reportToPeer = session.outgoing &&
                        "clipboard" !in session.ackedKinds,
                )
                if (session.outgoing) {
                    updateOutgoing(session.key) {
                        it.copy(
                            clipboard = payload,
                            detail = when (state) {
                                ClipboardPayload.STATE_TEXT -> L10n.t("对方剪贴板已同步")
                                ClipboardPayload.STATE_SENSITIVE_BLOCKED ->
                                    L10n.tp(L10n.t("对方"), (clipboardStateText(state)))
                                else -> L10n.tp(L10n.t("对方"), (clipboardStateText(state)))
                            },
                        )
                    }
                    setOutgoingDiag(
                        session.key, DiagStage.DISPLAYED,
                        detail = when (state) {
                            ClipboardPayload.STATE_TEXT ->
                                L10n.tp(L10n.t("剪贴板已显示"), (if (sensitive) L10n.t("（敏感内容打码）") else ""))
                            else -> L10n.tp(L10n.t("对方"), (clipboardStateText(state)))
                        },
                    )
                } else {
                    addInbox(
                        session, title = L10n.tp((session.peerName), L10n.t("的剪贴板")),
                        body = payload.text, sensitive = sensitive,
                        clipboardState = state,
                    )
                    notice(
                        if (state == ClipboardPayload.STATE_TEXT) {
                            L10n.tp(L10n.t("收到"), (session.peerName), L10n.t("的剪贴板，在互通面板查看"))
                        } else {
                            "${session.peerName}${clipboardStateText(state)}"
                        },
                    )
                }
                // 每帧都回 ack：清掉上一帧的 ack 记录再发，
                // 对方才能确认本帧已收到（旧实现只 ack 第一帧）。
                session.ackedKinds.remove("clipboard")
                sendAck(session, "clipboard")
            }
            "file.meta" -> {
                val meta = runCatching {
                    json.decodeFromString<FileMeta>(message.text)
                }.getOrNull() ?: return
                if (meta.sizeBytes > ExtrasLimits.FILE_MAX_BYTES) {
                    notice(L10n.t("对方发的文件超过 10MB 上限，已拒绝接收"))
                    audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("文件超限拒绝接收"))
                    return
                }
                pendingFileMeta[session.key] = meta
                diag(
                    session, DiagStage.RECEIVED,
                    detail = L10n.tp(L10n.t("正在接收文件 "), (meta.fileName)) +
                        "（${ExtrasLimits.humanBytes(meta.sizeBytes)}）",
                )
            }
            "voice.meta" -> {
                val meta = runCatching {
                    json.decodeFromString<VoiceMeta>(message.text)
                }.getOrNull() ?: return
                if (meta.sizeBytes > ExtrasLimits.VOICE_MAX_BYTES ||
                    meta.durationSeconds > ExtrasLimits.VOICE_MAX_SECONDS
                ) {
                    notice(L10n.t("对方语音超过上限，已拒绝接收"))
                    return
                }
                pendingVoiceMeta[session.key] = meta
            }
            "vault.saved" -> {
                // 对方保存了本机内容（截屏/相册照片）：回告只带
                // 内容标识（文件名/截屏时间）与保存时间，不带
                // 原图。本机写审计 + 系统通知 + 常驻通知最近
                // 操作，主人在后台也能看到保存了哪张、何时保存；
                // 详情在设置→个人授权信息查本机审计。
                if (!session.outgoing) {
                    val payload = runCatching {
                        json.parseToJsonElement(message.text).jsonObject
                    }.getOrNull()
                    val identifier = sanitizeContentIdentifier(
                        payload?.get("identifier")
                            ?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                    val savedAtMs = payload?.get("savedAtMs")
                        ?.jsonPrimitive?.longOrNull
                        ?.takeIf { it > 0L }
                        ?: System.currentTimeMillis()
                    val savedAtText = formatActionTime(savedAtMs)
                    val text = L10n.tp(L10n.t("对方保存了你的"), (scopeTitle(session.scope))) +
                        L10n.tp(L10n.t("内容「"), (identifier), L10n.t("」到其保险库")) +
                        L10n.tp(L10n.t("（功能："), (scopeTitle(session.scope)), "；") +
                        L10n.tp(L10n.t("保存时间："), (savedAtText), "）")
                    notice(text)
                    diag(session, DiagStage.DISPLAYED, detail = text)
                    audit(
                        session.peerDeviceId, session.scope,
                        AuditAction.VAULT_SAVED, text,
                        result = L10n.t("已保存"),
                        contentRef = identifier,
                        actor = AuditTrail.ACTOR_PEER,
                    )
                    recordPeerAction(
                        L10n.tp((session.peerName), L10n.t("保存了「"), (identifier), "」") +
                            "（${scopeTitle(session.scope)}，" +
                            "$savedAtText）",
                    )
                    runCatching {
                        CategoryNotifiers.notifyPeerSavedContent(
                            context(),
                            text + L10n.t("。详情见设置→个人授权信息"),
                        )
                    }
                }
            }
            "vault.recording" -> {
                // 对方开始/停止把本机画面录制保存到其保险库
                // （阶段44-3）：共享方必须同步可见，不静默录制。
                // 保存本身已由对方票据 saveAllowed 授权，这里只做
                // 明示 + 审计；旧版本对方不会发此消息。
                if (!session.outgoing) {
                    val nowText = formatActionTime(
                        System.currentTimeMillis(),
                    )
                    val text = when (message.text) {
                        "start" -> L10n.tp(L10n.t("对方正在录制并保存你的"), (scopeTitle(session.scope)), L10n.t("到其保险库（画面带声音/录音）"))
                        "saved" -> L10n.tp(L10n.t("对方已把刚才的"), (scopeTitle(session.scope)), L10n.t("录制保存到其保险库")) +
                            L10n.tp(L10n.t("（功能："), (scopeTitle(session.scope)), L10n.t("；保存时间："), (nowText), "）")
                        else -> L10n.tp(L10n.t("对方已停止录制你的"), (scopeTitle(session.scope)), L10n.t("画面"))
                    }
                    notice(text)
                    diag(session, DiagStage.DISPLAYED, detail = text)
                    audit(
                        session.peerDeviceId, session.scope,
                        when (message.text) {
                            "start" -> AuditAction.STARTED
                            "saved" -> AuditAction.VAULT_SAVED
                            else -> AuditAction.STOPPED
                        },
                        text,
                        contentRef = L10n.tp((scopeTitle(session.scope)), L10n.t("录制 "), (nowText)),
                        actor = AuditTrail.ACTOR_PEER,
                    )
                    recordPeerAction(
                        "${session.peerName}$text（$nowText）",
                    )
                    if (message.text == "saved") {
                        runCatching {
                            CategoryNotifiers.notifyPeerSavedContent(
                                context(),
                                text + L10n.t("。详情见设置→个人授权信息"),
                            )
                        }
                    }
                }
            }
            "video.quality" -> {
                // 查看端会话中切换清晰度（加密会话消息，身份已由
                // 会话密钥保证）：更新本会话档位并即时应用到采集/
                // 编码参数，不换轨不重协商。采集还没开始（等系统
                // 授权/权限）时只记档位，开轨时按新档位；Peer 已建
                // 未开轨时 applyVideoQuality 记 pending 档位。
                val group = videoQualityGroup(session.scope)
                if (!session.outgoing && group != null) {
                    // 源头钳制：请求方未付费时高档消息不生效，
                    // 恒流畅档（改观看端客户端绕不过对方手机）。
                    val requested =
                        VideoQualityTier.fromWireName(message.text)
                    val tier = if (
                        BillingFeatureSwitch.ENABLED &&
                        requested != VideoQualityTier.SMOOTH &&
                        !peerEntitled(session, session.scope)
                    ) {
                        VideoQualityTier.SMOOTH
                    } else {
                        requested
                    }
                    if (tier != session.videoQuality) {
                        session.videoQuality = tier
                        runCatching {
                            session.webRtcPeer?.applyVideoQuality(
                                tier.specFor(group),
                            )
                        }
                        audit(
                            session.peerDeviceId, session.scope,
                            AuditAction.STARTED,
                            L10n.tp(L10n.t("对方切换清晰度为"), (tier.label), L10n.t("，已即时应用")),
                        )
                    }
                }
            }
            "webrtc.offer" -> {
                if (!session.outgoing) {
                    maybeStartSharing(session)
                    val description = parseSdp(message.text)
                    if (description == null) {
                        diag(
                            session, DiagStage.FAILED, DiagCode.PARSE_FAILED,
                            L10n.t("对方连接请求损坏，已忽略（请让对方重新请求）"),
                        )
                    } else if (session.started) {
                        runCatching {
                            ensureWebRtcPeer(session).handleOffer(description)
                        }.onFailure { error ->
                            val reason = L10n.t("建立画面连接失败：") +
                                (error.message ?: L10n.t("未知错误"))
                            diag(
                                session, DiagStage.FAILED,
                                DiagCode.WEBRTC_FAILED, reason,
                            )
                            notice(L10n.tp((reason), L10n.t("（已通知对方）")))
                            runCatching {
                                sendSessionError(session, L10n.tp(L10n.t("对方"), (reason)))
                            }
                        }
                    } else {
                        // 本地轨还没加好（等权限/开相机中）：暂存 offer，
                        // 轨加好后 flushPendingOffer 再 answer，
                        // 保证 answer 带视频轨。旧实现立即 answer 无画面。
                        session.pendingOffer = description
                        diag(
                            session, DiagStage.COLLECTING,
                            detail = L10n.t("对方已发起连接，等待本机采集就绪后接通"),
                        )
                    }
                }
            }
            "webrtc.answer" -> {
                if (session.outgoing) {
                    val description = parseSdp(message.text)
                    val peer = session.webRtcPeer
                    when {
                        description == null -> setOutgoingDiag(
                            session.key, DiagStage.FAILED, DiagCode.PARSE_FAILED,
                            L10n.t("对方连接回应损坏，请停止后重新请求"),
                        )
                        peer == null -> setOutgoingDiag(
                            session.key, DiagStage.FAILED, DiagCode.WEBRTC_FAILED,
                            L10n.t("连接尚未建立就收到对方回应，请停止后重新请求"),
                        )
                        else -> runCatching { peer.handleAnswer(description) }
                            .onFailure { error ->
                                setOutgoingDiag(
                                    session.key, DiagStage.FAILED,
                                    DiagCode.WEBRTC_FAILED,
                                    L10n.t("处理对方连接回应失败：") +
                                        (error.message ?: L10n.t("未知错误")),
                                )
                            }
                    }
                }
            }
            "webrtc.ice" -> {
                val candidate = parseIce(message.text)
                if (candidate != null) {
                    // 对方轨还没建时先建 peer 存 ICE，避免丢候选；
                    // 工厂初始化失败只记诊断，不崩信令处理链。
                    runCatching {
                        val peer = session.webRtcPeer ?: ensureWebRtcPeer(session)
                        peer.addIceCandidate(candidate)
                    }.onFailure { error ->
                        diag(
                            session, DiagStage.FAILED, DiagCode.WEBRTC_FAILED,
                            L10n.t("连接组件初始化失败：") +
                                (error.message ?: L10n.t("未知错误")),
                        )
                    }
                }
            }
        }
    }

    private fun assembleChunk(message: SessionDataMessage): ByteArray? {
        if (message.chunkTotal <= 1) {
            return runCatching { Base64.decode(message.chunkBase64, Base64.DEFAULT) }
                .getOrNull()
        }
        if (message.chunkIndex !in 0 until message.chunkTotal ||
            message.chunkTotal > 512
        ) {
            return null
        }
        // 同一对象（kind+meta）的新一轮重传开始时清理旧缓冲。
        // 旧实现无条件丢掉上一轮全部已收分片：慢网下重传与
        // 在途传输交错时，每轮都被下一轮冲掉、永远拼不齐
        // （60B 活锁根因之一）。原图体积有限，保留最近两路
        // 传输并行组装、谁先拼齐谁生效；其余 kind（文件等
        // 大体积）维持只留最新一路，残片另按 3 分钟过期清理。
        if (message.chunkIndex == 0) {
            val nowMs = System.currentTimeMillis()
            val sameObject = chunkMeta.entries.filter { (transferId, meta) ->
                transferId != message.transferId &&
                    meta.kind == message.kind && meta.text == message.text
            }.map { it.key }
                .sortedByDescending { chunkBufferStartedMs[it] ?: 0L }
            val keepCount = if (message.kind == "album.photo") 1 else 0
            sameObject.forEachIndexed { index, transferId ->
                val startedAtMs = chunkBufferStartedMs[transferId] ?: 0L
                if (index >= keepCount || nowMs - startedAtMs > 180_000L) {
                    chunkBuffers.remove(transferId)
                    chunkMeta.remove(transferId)
                    chunkBufferStartedMs.remove(transferId)
                }
            }
            chunkMeta[message.transferId] = message
            chunkBufferStartedMs.putIfAbsent(message.transferId, nowMs)
        }
        val buffer = chunkBuffers.getOrPut(message.transferId) { mutableMapOf() }
        synchronized(buffer) {
            // 分片损坏/Base64 非法不抛错打断信令串行链：本片
            // 作废，等对方重传或请求期限到期明示失败（60B）。
            val decoded = runCatching {
                Base64.decode(message.chunkBase64, Base64.DEFAULT)
            }.getOrNull() ?: return null
            buffer[message.chunkIndex] = decoded
            if (buffer.size < message.chunkTotal) return null
            val out = ByteArrayOutputStream()
            for (index in 0 until message.chunkTotal) {
                out.write(buffer[index] ?: return null)
            }
            chunkBuffers.remove(message.transferId)
            chunkMeta.remove(message.transferId)
            chunkBufferStartedMs.remove(message.transferId)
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

    /**
     * 发起方点开相册照片：向对方请求原图（授权范围内）。
     * 同图已有请求任务或原图已到达时不重复发。状态机（60B）：
     * 无分片进展 [ALBUM_PHOTO_DEADLINE_MS] 到期标记 fullFailed
     * 明示失败+重试，绝不无限加载；分片持续到达时顺延期限
     * （总封顶 [ALBUM_PHOTO_HARD_CAP_MS]）；只有无进展满
     * [ALBUM_PHOTO_NO_PROGRESS_MS] 才重发请求，避免传输中途
     * 盲目重发触发整图重传、与在途分片互相冲掉组装缓冲。
     */
    fun requestAlbumPhoto(peerDeviceId: String, photoId: String) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.ALBUM_READ)]
            ?: run {
                notice(L10n.t("相册会话已结束，请重新进入相册"))
                return
            }
        val albumPhotos = outgoingFor(peerDeviceId, ConsentScope.ALBUM_READ)
            ?.albumPhotos.orEmpty()
        val current = albumPhotos.firstOrNull { it.id == photoId }
        if (current?.fullJpeg != null) return
        // 阶段44-2：未付费第 7 张起不请求原图（对方手机源头
        // 同样截断）；付费后不限。付费不等于对方同意，授权照常。
        val limit = if (appContext != null) {
            paywallGate().albumPhotoLimit()
        } else {
            null
        }
        val position = albumPhotos.indexOfFirst { it.id == photoId }
        if (limit != null && position >= limit) {
            notice(L10n.tp(L10n.t("未付费只显示前"), (limit), L10n.t("张，完整功能开通后可看更多")))
            return
        }
        val jobKey = session.commandId + "|" + photoId
        if (albumPhotoRequestJobs[jobKey]?.isActive == true) return
        updateOutgoing(session.key) { ui ->
            ui.copy(
                albumPhotos = ui.albumPhotos.map { photo ->
                    if (photo.id == photoId) {
                        photo.copy(fullFailed = false)
                    } else {
                        photo
                    }
                },
            )
        }
        setOutgoingDiag(
            session.key, DiagStage.COLLECTING,
            detail = L10n.t("已请求原图，等待对方采集回传"),
        )
        albumPhotoRequestJobs[jobKey] = managerScope.launch {
            try {
                val startedAtMs = System.currentTimeMillis()
                var deadlineMs = startedAtMs + ALBUM_PHOTO_DEADLINE_MS
                var lastRequestAtMs = 0L
                var attempts = 0
                while (true) {
                    if (sessions[session.key] !== session) return@launch
                    val arrived = outgoingFor(
                        peerDeviceId, ConsentScope.ALBUM_READ,
                    )?.albumPhotos?.firstOrNull { it.id == photoId }
                        ?.fullJpeg != null
                    if (arrived) return@launch
                    val nowMs = System.currentTimeMillis()
                    // 分片有进展：顺延期限（慢网大图不误杀），
                    // 但总时长封顶，进展再慢也不无限加载。
                    val progressAtMs =
                        albumPhotoChunkProgressMs[jobKey] ?: 0L
                    if (progressAtMs > 0L) {
                        deadlineMs = maxOf(
                            deadlineMs,
                            minOf(
                                progressAtMs +
                                    ALBUM_PHOTO_PROGRESS_EXTEND_MS,
                                startedAtMs + ALBUM_PHOTO_HARD_CAP_MS,
                            ),
                        )
                    }
                    if (nowMs >= deadlineMs) break
                    // 首次立即发；之后只有无进展满间隔才重发，
                    // 传输中途不触发对方整图重传（60B 活锁修复）。
                    val noProgressSinceMs =
                        maxOf(lastRequestAtMs, progressAtMs)
                    if (attempts == 0 ||
                        nowMs - noProgressSinceMs >=
                        ALBUM_PHOTO_NO_PROGRESS_MS
                    ) {
                        attempts += 1
                        // 单次发送封顶：令牌刷新/建连挂住时本轮
                        // 按失败计，状态机照常推进到期限判定。
                        val sent = withTimeoutOrNull(
                            ALBUM_PHOTO_REQUEST_SEND_TIMEOUT_MS,
                        ) {
                            sendSessionData(
                                session,
                                SessionDataMessage(
                                    kind = "album.request-photo",
                                    sessionKey = session.commandId,
                                    text = photoId,
                                ),
                                quiet = attempts > 1,
                            )
                        } ?: false
                        lastRequestAtMs = System.currentTimeMillis()
                        if (!sent && attempts == 1) {
                            setOutgoingDiag(
                                session.key, DiagStage.FAILED,
                                DiagCode.SEND_FAILED,
                                L10n.t("原图请求没发出去，正在自动重试"),
                            )
                        }
                    }
                    delay(minOf(1_000L, deadlineMs - nowMs).coerceAtLeast(50L))
                }
                // 期限到期仍未到达：明示超时失败，查看器显示
                // 重试入口；迟到分片拼齐时到达处理会覆盖失败态。
                if (sessions[session.key] === session) {
                    val arrived = outgoingFor(
                        peerDeviceId, ConsentScope.ALBUM_READ,
                    )?.albumPhotos?.firstOrNull { it.id == photoId }
                        ?.fullJpeg != null
                    if (!arrived) {
                        updateOutgoing(session.key) { ui ->
                            ui.copy(
                                albumPhotos = ui.albumPhotos.map { photo ->
                                    if (photo.id == photoId &&
                                        photo.fullJpeg == null
                                    ) {
                                        photo.copy(fullFailed = true)
                                    } else {
                                        photo
                                    }
                                },
                            )
                        }
                        setOutgoingDiag(
                            session.key, DiagStage.FAILED,
                            DiagCode.SEND_FAILED,
                            L10n.t("原图加载超时，请点重试或检查双方网络"),
                        )
                    }
                }
            } finally {
                // 只移除自己这条任务，不误删紧接着新建的重试任务；
                // 进展打点一并清，迟到分片到达会重新打点。
                currentCoroutineContext()[Job]?.let { self ->
                    albumPhotoRequestJobs.remove(jobKey, self)
                }
                albumPhotoChunkProgressMs.remove(jobKey)
            }
        }
    }

    /** 手动继续加载缺失缩略图（相册页按钮）：重置自动补发轮数后立即补发。 */
    fun requestMissingAlbumThumbs(peerDeviceId: String) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.ALBUM_READ)]
            ?: run {
                notice(L10n.t("相册会话已结束，请重新进入相册"))
                return
            }
        session.albumThumbRequestRounds = 0
        requestMissingAlbumThumbs(session)
        startAlbumThumbWatchdog(session)
    }

    /**
     * 向对方补发请求本地缺失的缩略图 id（分批，每批一条消息）。
     * 返回是否真的发出了请求。轮数上限防 thumbs-done 来回打转。
     */
    private fun requestMissingAlbumThumbs(session: Session): Boolean {
        if (sessions[session.key] !== session) return false
        val missing = _state.value.outgoing[session.key]
            ?.albumPhotos.orEmpty()
            .filter { it.thumbJpeg == null && !it.thumbFailed }
            .map { it.id }
        if (missing.isEmpty()) return false
        if (session.albumThumbRequestRounds >=
            ALBUM_THUMB_REQUEST_MAX_ROUNDS
        ) {
            return false
        }
        session.albumThumbRequestRounds += 1
        managerScope.launch {
            missing.chunked(ALBUM_THUMB_REQUEST_BATCH).forEach { batch ->
                if (sessions[session.key] !== session) return@launch
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "album.request-thumbs",
                        sessionKey = session.commandId,
                        text = batch.joinToString(","),
                    ),
                    quiet = true,
                )
            }
        }
        return true
    }

    /**
     * 缩略图看门狗：索引到达后每 8 秒检查一次。缩略图还在
     * 持续到达（数量在涨）时不打扰；数量停滞且仍有缺失时
     * 补发请求（覆盖 thumbs-done 本身丢失的情况）。
     * 全部到达/明确失败、会话结束或检查满 40 次（约 5 分钟）停。
     */
    private fun startAlbumThumbWatchdog(session: Session) {
        if (albumThumbWatchdogJobs[session.commandId]?.isActive == true) return
        albumThumbWatchdogJobs[session.commandId] = managerScope.launch {
            try {
                var previousLoaded = -1
                repeat(40) {
                    delay(8_000)
                    if (sessions[session.key] !== session) return@launch
                    val photos = _state.value.outgoing[session.key]
                        ?.albumPhotos.orEmpty()
                    if (photos.isEmpty()) return@launch
                    val loaded = photos.count { it.thumbJpeg != null }
                    val missing = photos.count {
                        it.thumbJpeg == null && !it.thumbFailed
                    }
                    if (missing == 0) return@launch
                    if (loaded == previousLoaded) {
                        requestMissingAlbumThumbs(session)
                    }
                    previousLoaded = loaded
                }
            } finally {
                currentCoroutineContext()[Job]?.let { self ->
                    albumThumbWatchdogJobs.remove(session.commandId, self)
                }
            }
        }
    }

    /**
     * 保存截屏到本机保险库。只有对方同意保存（saveAllowed）才可调用成功；
     * 新截屏为完整图直接保存（旧半屏密文兼容一并存入）。
     */
    fun saveScreenshotToVault(peerDeviceId: String) {
        val ui = outgoingFor(peerDeviceId, ConsentScope.SCREEN_CAPTURE) ?: return
        val jpeg = ui.screenshotJpeg ?: run {
            notice(L10n.t("还没有截屏图片可保存"))
            return
        }
        if (!ui.saveAllowed) {
            notice(L10n.t("对方暂未同意保存，只能查看"))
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
                        title = L10n.tp((ui.peerName), L10n.t("的截屏")),
                    ),
                    plainBytes = jpeg,
                    fullImageCipher = ui.screenshotFullCipher,
                    screenshotId = ui.screenshotId,
                )
            }.fold(
                onSuccess = {
                    val savedAtMs = System.currentTimeMillis()
                    val identifier = L10n.t("截屏 ") +
                        formatActionTime(savedAtMs) +
                        (ui.screenshotId?.takeIf { it.isNotBlank() }
                            ?.let { L10n.tp(L10n.t(" · 编号尾号"), (it.takeLast(6))) }
                            ?: "")
                    audit(
                        peerDeviceId, ConsentScope.SCREEN_CAPTURE,
                        AuditAction.VAULT_SAVED,
                        L10n.tp(L10n.t("截屏已存入保险库「"), (identifier), "」") +
                            L10n.t("（功能：截屏；保存时间：") +
                            "${formatActionTime(savedAtMs)}）",
                        result = L10n.t("已保存"),
                        contentRef = identifier,
                        actor = AuditTrail.ACTOR_SELF,
                    )
                    notice(L10n.t("截屏已保存到保险库"))
                    notifyPeerContentSaved(
                        peerDeviceId, ConsentScope.SCREEN_CAPTURE,
                        identifier, savedAtMs,
                    )
                },
                onFailure = { error -> notice(L10n.tp(L10n.t("保存失败："), (error.message))) },
            )
        }
    }

    /**
     * 保存相册原图到保险库（同样要求对方同意保存）。
     * 阶段44-5 补接线：存库前先经 AlbumSaveMasker 打码（ALBUM_SAVE），
     * 只存打码版；屏蔽启用而打码不可用/失败时取消保存，绝不存原文。
     * 主人本机关闭屏蔽或单独关闭相册存库打码时按其设置原样保存。
     */
    fun saveAlbumPhotoToVault(peerDeviceId: String, photoId: String) {
        val ui = outgoingFor(peerDeviceId, ConsentScope.ALBUM_READ) ?: return
        val photo = ui.albumPhotos.firstOrNull { it.id == photoId } ?: return
        if (photo.isVideo) {
            notice(L10n.t("视频暂不支持保存到保险库，只能在线看"))
            return
        }
        val jpeg = photo.fullJpeg ?: run {
            notice(L10n.t("先点开照片加载原图，再保存"))
            return
        }
        if (!ui.saveAllowed) {
            notice(L10n.t("对方暂未同意保存，只能查看"))
            return
        }
        managerScope.launch {
            runCatching {
                val settingsStore = SharedPreferencesMaskingSettingsStore(context())
                val maskedJpeg = AlbumSaveMasker(
                    maskingGate = obtainMaskingGate(settingsStore),
                    maskingSettingsProvider = { settingsStore.load() },
                ).maskBytesForSave(jpeg)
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
                    plainBytes = maskedJpeg,
                )
            }.fold(
                onSuccess = {
                    val savedAtMs = System.currentTimeMillis()
                    val identifier = sanitizeContentIdentifier(
                        photo.label,
                    ) + (photo.takenAtText
                        ?.let { L10n.tp(L10n.t("（拍摄 "), (it), "）") } ?: "")
                    audit(
                        peerDeviceId, ConsentScope.ALBUM_READ,
                        AuditAction.VAULT_SAVED,
                        L10n.tp(L10n.t("相册照片已存入保险库「"), (identifier), "」") +
                            L10n.t("（功能：相册；保存时间：") +
                            "${formatActionTime(savedAtMs)}）",
                        result = L10n.t("已保存"),
                        contentRef = identifier,
                        actor = AuditTrail.ACTOR_SELF,
                    )
                    notice(L10n.t("照片已保存到保险库"))
                    notifyPeerContentSaved(
                        peerDeviceId, ConsentScope.ALBUM_READ,
                        identifier, savedAtMs,
                    )
                },
                onFailure = { error -> notice(L10n.tp(L10n.t("保存失败："), (error.message))) },
            )
        }
    }


    // ---------------------------------------------------------------- 保险库录制（阶段44-3）

    /**
     * 开始录制并保存到保险库：屏幕/摄像头录画面+声音（远端声音
     * 经 ADM 采样旁路，停录合并），麦克风会话录声音存
     * AUDIO_RECORD。门禁：仅发起方会话 + 对方已同意保存
     * （saveAllowed）+ 票据 nonce 在手；任一不满足明示拒绝。
     * 开始后经会话消息通知对方「正在录制」，单次最长 5 分钟。
     * 声音旁路全局一份：已有录制占用时明示，不抢占。
     */
    fun startVaultRecording(peerDeviceId: String, scope: ConsentScope) {
        val key = sessionKey(peerDeviceId, scope)
        val session = sessions[key]
        val type = when (scope) {
            ConsentScope.SCREEN_LIVE -> VaultItemType.SCREEN_RECORD
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK ->
                VaultItemType.CAMERA_RECORD
            ConsentScope.MIC_LIVE -> VaultItemType.AUDIO_RECORD
            else -> null
        }
        if (session == null || !session.outgoing || type == null) {
            notice(L10n.t("当前没有可录制的屏幕/摄像头/麦克风会话"))
            return
        }
        if (session.vaultRecorder != null || session.audioRecorder != null) {
            notice(L10n.t("已经在录制了"))
            return
        }
        if (RemoteAudioTap.sink != null) {
            notice(L10n.t("另一个会话正在录制声音，请先停止那边再录"))
            return
        }
        if (!session.saveAllowed || session.ticket?.nonce.isNullOrBlank()) {
            notice(L10n.t("对方暂未同意保存，只能观看/收听，不能录制"))
            return
        }
        // 声音录制器（麦克风纯音频 / 画面录制带声音共用）。
        val audioRecorder = RemoteAudioVaultRecorder(
            pcmFile = File(
                File(context().cacheDir, "vault-record-tmp"),
                "audio-${session.commandId.takeLast(8)}-" +
                    "${System.currentTimeMillis()}.pcm",
            ),
            onLimitReached = {
                notice(L10n.t("单次录制已满 5 分钟，自动停止并保存到保险库"))
                finishVaultRecording(session, L10n.t("满 5 分钟自动保存"))
            },
        )
        session.audioRecorder = audioRecorder
        RemoteAudioTap.sink = audioRecorder
        if (type == VaultItemType.AUDIO_RECORD) {
            session.vaultRecordingStartedAtMs = System.currentTimeMillis()
            updateOutgoing(session.key) {
                it.copy(
                    recording = true,
                    recordingStartedAtMs = session.vaultRecordingStartedAtMs,
                )
            }
            audit(
                peerDeviceId, scope, AuditAction.STARTED,
                L10n.t("开始录制麦克风声音到保险库（对方已同意保存）"),
            )
            notifyPeerRecording(session, "start")
            notice(L10n.t("正在录音，停止后保存到保险库（录音文件夹）"))
            return
        }
        val output = File(
            File(context().cacheDir, "vault-record-tmp"),
            "record-${session.commandId.takeLast(8)}-" +
                "${System.currentTimeMillis()}.mp4",
        )
        val recorder = RemoteVideoVaultRecorder(
            outputFile = output,
            onError = { message ->
                // 编码失败：摘录制器、界面明示、通知对方已停止。
                if (session.vaultRecorder != null) {
                    session.vaultRecorder = null
                    session.audioRecorder?.discard()
                    session.audioRecorder = null
                    if (RemoteAudioTap.sink != null) RemoteAudioTap.sink = null
                    runCatching {
                        session.webRtcPeer?.remoteVideoRecordingSink = null
                    }
                    updateOutgoing(session.key) {
                        if (it.commandId == session.commandId) {
                            it.copy(recording = false, recordingStartedAtMs = 0L)
                        } else {
                            it
                        }
                    }
                    notice(message)
                    notifyPeerRecording(session, "stop")
                }
            },
            onLimitReached = {
                notice(L10n.t("单次录制已满 5 分钟，自动停止并保存到保险库"))
                finishVaultRecording(session, L10n.t("满 5 分钟自动保存"))
            },
        )
        session.vaultRecorder = recorder
        session.vaultRecordingStartedAtMs = System.currentTimeMillis()
        runCatching { session.webRtcPeer?.remoteVideoRecordingSink = recorder }
        updateOutgoing(session.key) {
            it.copy(
                recording = true,
                recordingStartedAtMs = session.vaultRecordingStartedAtMs,
            )
        }
        audit(
            peerDeviceId, scope, AuditAction.STARTED,
            L10n.tp(L10n.t("开始录制"), (scopeTitle(scope)), L10n.t("画面和声音到保险库（对方已同意保存）")),
        )
        notifyPeerRecording(session, "start")
        notice(L10n.tp(L10n.t("正在录制"), (scopeTitle(scope)), L10n.t("画面和声音，停止后保存到保险库")))
    }

    /** 手动停止录制并保存到保险库（观看页录制按钮）。 */
    fun stopVaultRecording(peerDeviceId: String, scope: ConsentScope) {
        val session = sessions[sessionKey(peerDeviceId, scope)] ?: return
        finishVaultRecording(session, L10n.t("手动停止"))
    }

    /**
     * 停录入库（手动/满时长/会话结束共用）：原子摘走录制器防多路
     * 并发重复保存；摘 sink → 封口 MP4 → 读字节加密入库（按类型
     * 文件夹）→ 删明文临时文件 → 审计 + 通知对方已保存。
     * 无帧/封口失败明示「没有录到内容」，不生成空条目。
     */
    private fun finishVaultRecording(session: Session, reason: String) {
        val (recorder, audioRecorder) = synchronized(session) {
            val video = session.vaultRecorder
            val audio = session.audioRecorder
            session.vaultRecorder = null
            session.audioRecorder = null
            video to audio
        }
        if (recorder == null && audioRecorder == null) return
        if (RemoteAudioTap.sink === audioRecorder) RemoteAudioTap.sink = null
        val startedAtMs = session.vaultRecordingStartedAtMs
        session.vaultRecordingStartedAtMs = 0L
        runCatching { session.webRtcPeer?.remoteVideoRecordingSink = null }
        updateOutgoing(session.key) {
            if (it.commandId == session.commandId) {
                it.copy(recording = false, recordingStartedAtMs = 0L)
            } else {
                it
            }
        }
        val type = when (session.scope) {
            ConsentScope.SCREEN_LIVE -> VaultItemType.SCREEN_RECORD
            ConsentScope.MIC_LIVE -> VaultItemType.AUDIO_RECORD
            else -> VaultItemType.CAMERA_RECORD
        }
        val grantNonce = session.ticket?.nonce.orEmpty()
        managerScope.launch {
            val videoResult = withContext(Dispatchers.IO) {
                recorder?.let { runCatching { it.stop() }.getOrNull() }
            }
            val audioResult = withContext(Dispatchers.IO) {
                audioRecorder?.let { runCatching { it.stop() }.getOrNull() }
            }
            // 画面+声音合并；合并失败回退只存画面并明示无声音，
            // 麦克风纯音频直接存 m4a。两者都没有才算没录到。
            var hasAudio = false
            val finalFile: File?
            val durationMs: Long
            val width: Int
            val height: Int
            val frameCount: Int
            if (type == VaultItemType.AUDIO_RECORD) {
                finalFile = audioResult?.file
                durationMs = audioResult?.durationMs ?: 0L
                width = 0; height = 0; frameCount = 0
                hasAudio = audioResult != null
            } else if (videoResult != null && audioResult != null) {
                val merged = withContext(Dispatchers.IO) {
                    mergeVideoWithAudio(
                        videoResult.file, audioResult.file,
                        File(
                            videoResult.file.parentFile,
                            videoResult.file.nameWithoutExtension + "-av.mp4",
                        ),
                    )
                }
                if (merged != null) {
                    hasAudio = true
                    finalFile = merged
                    runCatching { videoResult.file.delete() }
                } else {
                    finalFile = videoResult.file
                    notice(L10n.t("声音合并失败，本次只保存画面（无声音）"))
                }
                runCatching { audioResult.file.delete() }
                durationMs = videoResult.durationMs
                width = videoResult.width
                height = videoResult.height
                frameCount = videoResult.frameCount
            } else {
                finalFile = videoResult?.file
                durationMs = videoResult?.durationMs ?: 0L
                width = videoResult?.width ?: 0
                height = videoResult?.height ?: 0
                frameCount = videoResult?.frameCount ?: 0
                audioResult?.let { runCatching { it.file.delete() } }
            }
            if (finalFile == null) {
                notice(
                    if (type == VaultItemType.AUDIO_RECORD) {
                        L10n.t("录音没有录到声音，未保存（对方还没说话或录制出错）")
                    } else {
                        L10n.t("录制没有录到内容，未保存（画面还没到或录制出错）")
                    },
                )
                notifyPeerRecording(session, "stop")
                return@launch
            }
            runCatching {
                val bytes = withContext(Dispatchers.IO) { finalFile.readBytes() }
                val facing = when (session.scope) {
                    ConsentScope.CAMERA_FRONT -> "front"
                    ConsentScope.CAMERA_BACK -> "back"
                    ConsentScope.MIC_LIVE -> "mic"
                    else -> "screen"
                }
                val repository = FileVaultRepository(
                    context(), KeystoreVaultCrypto(), auditLog,
                )
                repository.save(
                    item = VaultItem(
                        id = "record-" +
                            UUID.randomUUID().toString().replace("-", ""),
                        type = type,
                        peerDeviceId = session.peerDeviceId,
                        peerName = session.peerName,
                        createdAt = startedAtMs.takeIf { it > 0 }
                            ?: System.currentTimeMillis(),
                        durationMs = durationMs,
                        grantNonce = grantNonce,
                        saveAllowed = true,
                        title = L10n.tp((session.peerName), L10n.t("的"), (type.labelZh)),
                        detailJson = "{\"facing\":\"$facing\"," +
                            "\"width\":$width," +
                            "\"height\":$height," +
                            "\"frames\":$frameCount," +
                            "\"audio\":$hasAudio}",
                    ),
                    plainBytes = bytes,
                )
            }.fold(
                onSuccess = {
                    audit(
                        session.peerDeviceId, session.scope,
                        AuditAction.VAULT_SAVED,
                        L10n.tp((type.labelZh), L10n.t("已存入保险库")) +
                            "「${type.labelZh} " +
                            formatActionTime(
                                startedAtMs.takeIf { it > 0 }
                                    ?: System.currentTimeMillis(),
                            ) + L10n.tp("」（", (reason), L10n.t("，功能：")) +
                            "${scopeTitle(session.scope)}；" +
                            L10n.tp(
                                L10n.t("时长 "), (durationMs / 1000),
                                if (hasAudio) {
                                    L10n.t(" 秒，带声音）")
                                } else {
                                    L10n.t(" 秒，无声音）")
                                },
                            ),
                    )
                    notice(L10n.tp((type.labelZh), L10n.t("已保存到保险库（设置 → 保险库 → "), (type.labelZh), "）"))
                    notifyPeerRecording(session, "saved")
                },
                onFailure = { error ->
                    notice(L10n.tp(L10n.t("录制保存失败："), (error.message ?: L10n.t("未知错误"))))
                    notifyPeerRecording(session, "stop")
                },
            )
            // 明文临时文件无论入库成败都删，不留未加密录制。
            runCatching { finalFile.delete() }
        }
    }

    /** 通知对方录制状态（start/stop/saved）；旧版本对方忽略未知 kind。 */
    private fun notifyPeerRecording(session: Session, state: String) {
        managerScope.launch {
            runCatching {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "vault.recording",
                        sessionKey = session.commandId,
                        text = state,
                    ),
                    quiet = true,
                )
            }
        }
    }

    // ---------------------------------------------------------------- 阶段 F 新功能

    private fun addInbox(
        session: Session,
        title: String,
        body: String = "",
        filePath: String? = null,
        voiceSeconds: Int = 0,
        sensitive: Boolean = false,
        clipboardState: String = "",
    ) {
        val item = ExtrasInboxItem(
            id = UUID.randomUUID().toString(),
            peerDeviceId = session.peerDeviceId,
            peerName = session.peerName,
            scope = session.scope,
            title = title,
            body = body,
            filePath = filePath,
            voiceSeconds = voiceSeconds,
            sensitive = sensitive,
            clipboardState = clipboardState,
        )
        _state.update { state ->
            state.copy(extrasInbox = (listOf(item) + state.extrasInbox).take(20))
        }
    }

    fun dismissInboxItem(id: String) {
        _state.update { state ->
            state.copy(extrasInbox = state.extrasInbox.filterNot { it.id == id })
        }
    }

    /** 设备状态：同意后立即回传一帧，之后每 15 秒一帧，停止/过期即停。 */
    private fun startDeviceStatusSharing(session: Session) {
        session.deviceStatusJob?.cancel()
        session.deviceStatusJob = managerScope.launch {
            while (sessions[session.key] === session) {
                runCatching { sendDeviceStatusOnce(session) }
                delay(ExtrasLimits.DEVICE_STATUS_INTERVAL_MS)
            }
        }
    }

    /**
     * 按 peer 判定某项同意此刻是否有效（设备状态信号门禁）：
     * 该项正在共享中（对方已同意、本机正在回传）或常设授权
     * 生效中（记录完整、验签通过、未撤销/未过期、该项已开、
     * 在允许时间段内，与 StandingAuthorizer 判定口径一致；
     * 只读判定，不签票、不写审计，避免每 15 秒一帧刷审计）。
     * 任一不满足按未同意处理（fail-closed）：device.status
     * 同意本身不解锁定位/应用情况，两项逐项判定、互不推导。
     */
    private fun peerScopeConsentValid(
        peerDeviceId: String,
        scope: ConsentScope,
        now: Long,
    ): Boolean {
        val active = sessions[sessionKey(peerDeviceId, scope)]
        if (active != null && !active.outgoing &&
            !active.stopped.get() && active.sharingStarted
        ) {
            return true
        }
        val grant = rawStandingGrant(peerDeviceId) ?: return false
        return grant.validate(requireSignature = true).isEmpty() &&
            runCatching {
                StandingGrantRepository(context()).verify(grant)
            }.getOrDefault(false) &&
            SharingFeatureSwitches.isChecked(grant, scope, now) &&
            (grant.allowedTimeWindow?.contains(now) ?: true)
    }

    /**
     * 本机移动/海拔信号（仅定位同意有效时调用）：优先取该
     * peer 位置共享会话的最新样本（正在采集、最鲜）；无位置
     * 会话时取系统 lastKnown（须本机已授予定位权限，不申请
     * 新权限、不主动定位）。样本时间原样传入，过期由
     * PeerMotionSignals 归一化丢弃并明示未知；无样本返回
     * null（明示未提供）。活动文案暂不传（无常驻分类器
     * 实例），查看端按静止/移动二分显示。
     */
    private fun ownMotionSignal(peerDeviceId: String): PeerMotionSignalInput? {
        val locationSession =
            sessions[sessionKey(peerDeviceId, ConsentScope.LOCATION_SHARE)]
        val shared = locationSession
            ?.takeIf { !it.outgoing && !it.stopped.get() }
            ?.lastLocation
        if (shared != null) {
            return PeerMotionSignalInput(
                speedMps = shared.speedMps,
                speedAccuracyMps = shared.speedAccuracyMps,
                accuracyMeters = shared.accuracyMeters,
                altitudeMeters = shared.altitudeMeters,
                capturedAtMs = shared.capturedAtMs,
            )
        }
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            return null
        }
        val manager = runCatching {
            context().getSystemService(LocationManager::class.java)
        }.getOrNull() ?: return null
        val lastKnown = lastKnownLocation(manager) ?: return null
        return PeerMotionSignalInput(
            speedMps = if (lastKnown.hasSpeed()) lastKnown.speed else null,
            speedAccuracyMps = if (lastKnown.hasSpeedAccuracy()) {
                lastKnown.speedAccuracyMetersPerSecond
            } else {
                null
            },
            accuracyMeters = if (lastKnown.hasAccuracy()) {
                lastKnown.accuracy
            } else {
                null
            },
            altitudeMeters = if (lastKnown.hasAltitude()) {
                lastKnown.altitude
            } else {
                null
            },
            capturedAtMs = lastKnown.time,
        )
    }

    private suspend fun sendDeviceStatusOnce(session: Session) {
        val snapshot = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            // 对方状态信号逐项门禁（见 PeerStatusWire）：定位
            // 同意有效才传移动/海拔，应用情况同意有效才允许
            // 回前台应用类别（只回类别，不回应用名/包名）；
            // 未同意分别明示未提供，不因设备状态已同意而解锁。
            val motionSignal = if (
                peerScopeConsentValid(
                    session.peerDeviceId,
                    ConsentScope.LOCATION_SHARE,
                    now,
                )
            ) {
                ownMotionSignal(session.peerDeviceId)
            } else {
                null
            }
            DeviceStatusProvider.snapshot(
                context(),
                motionSignal = motionSignal,
                foregroundCategoryConsentGranted =
                    peerScopeConsentValid(
                        session.peerDeviceId,
                        ConsentScope.APPS_USAGE,
                        now,
                    ),
            )
        }
        val sent = sendSessionData(
            session,
            SessionDataMessage(
                kind = "device.status",
                sessionKey = session.commandId,
                text = json.encodeToString(snapshot),
            ),
            quiet = true,
        )
        if (sent) {
            diag(
                session, DiagStage.SENT,
                detail = L10n.tp(L10n.t("设备状态已回传（电量 "), (snapshot.batteryPercent), "%）"),
            )
        }
    }

    /** 发起方手动刷新对方设备状态（对方立即回一帧）。 */
    fun requestDeviceStatusRefresh(peerDeviceId: String) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.DEVICE_STATUS)]
            ?: return
        managerScope.launch {
            sendSessionData(
                session,
                SessionDataMessage(
                    kind = "device.request",
                    sessionKey = session.commandId,
                ),
                quiet = true,
            )
        }
    }

    /**
     * 本机剪贴板预览（面板点「发送我的剪贴板」时才读，前台用户动作）。
     * 永远返回载荷：无文字时 state 明示空/不可读/非文字，UI 据此
     * 提示，不再用 null 把三种情况混成「是空的」。
     * 敏感时 UI 必须打码预览+二次确认。
     */
    fun localClipboardPreview(): ClipboardPayload =
        when (val read = ClipboardGuard.readClipboard(context())) {
            is ClipboardGuard.ClipboardRead.Text ->
                ClipboardGuard.payloadFor(read.text)
            ClipboardGuard.ClipboardRead.Empty ->
                ClipboardGuard.statePayload(ClipboardPayload.STATE_EMPTY)
            ClipboardGuard.ClipboardRead.NonText ->
                ClipboardGuard.statePayload(ClipboardPayload.STATE_NON_TEXT)
            ClipboardGuard.ClipboardRead.Unreadable ->
                ClipboardGuard.statePayload(ClipboardPayload.STATE_UNREADABLE)
        }

    /** 无文字状态的人话说明（本机提示/诊断共用，不含剪贴板内容）。 */
    private fun clipboardStateText(state: String): String = when (state) {
        ClipboardPayload.STATE_EMPTY -> L10n.t("剪贴板是空的（没有文字）")
        ClipboardPayload.STATE_NON_TEXT -> L10n.t("剪贴板里不是文字（图片/文件等）")
        ClipboardPayload.STATE_UNREADABLE ->
            L10n.t("系统不让后台读取剪贴板（安卓 10+ 限制），") +
                L10n.t("请把 My Love 打开到前台再同步")
        ClipboardPayload.STATE_SENSITIVE_BLOCKED ->
            L10n.t("剪贴板含敏感内容（疑似验证码/卡号），未自动发送")
        else -> L10n.t("剪贴板已同步")
    }

    /**
     * 回传本机当前剪贴板（共享方）：同意后首发、对方点「立即刷新」、
     * 本机剪贴板变化、本机切回前台时调用，读的都是调用当下的内容。
     * 旧实现只在同意时发一次快照且 ack 后永不重发：对方之后复制的
     * 新内容永远同步不过去，界面一直停在旧快照（如之前复制的
     * 崩溃日志），看起来像「同步无效」。
     *
     * [force]=true（首发/对方手动刷新）即使内容没变也重发并更新
     * 对方显示的同步时间；自动补发靠指纹去重，相同不重复发。
     * 敏感内容不自动发原文：只回 sensitive_blocked 状态让对方
     * 明示原因，等本机用户在面板打码确认后手动发送。
     */
    private suspend fun sendOwnClipboard(session: Session, force: Boolean = false) {
        if (sessions[session.key] !== session) return
        val preview = localClipboardPreview()
        val payload = if (preview.sensitive &&
            preview.state == ClipboardPayload.STATE_TEXT
        ) {
            ClipboardGuard.statePayload(
                ClipboardPayload.STATE_SENSITIVE_BLOCKED,
                sensitive = true,
            )
        } else {
            preview
        }
        // 指纹只含状态+哈希，原文不落会话字段/日志。
        val fingerprint = payload.state + "|" +
            preview.text.hashCode() + "|" + preview.text.length
        if (!force && fingerprint == session.lastClipboardSentKey) return
        val changed = fingerprint != session.lastClipboardSentKey
        // 新一轮回传：清掉上一轮 ack，对方 ready 补发与 ack 诊断
        // 才能按本轮重新走，不被旧 ack 挡住。
        session.ackedKinds.remove("clipboard")
        val sent = sendClipboardPayload(session, payload)
        if (!sent) return
        session.lastClipboardSentKey = fingerprint
        when (payload.state) {
            ClipboardPayload.STATE_TEXT -> Unit // sendClipboardPayload 已写诊断
            ClipboardPayload.STATE_SENSITIVE_BLOCKED -> {
                diag(
                    session, DiagStage.CONSENTED,
                    detail = L10n.tp(L10n.t("本机"), (clipboardStateText(payload.state)), "；") +
                        L10n.t("已告知对方，请在面板确认后再发"),
                )
                // 同一份敏感内容被对方反复刷新时不反复弹窗打扰本机。
                if (changed) {
                    notice(L10n.t("你的剪贴板含敏感内容（疑似验证码/卡号），未自动发送"))
                }
            }
            else -> diag(
                session, DiagStage.SENT,
                detail = L10n.tp(L10n.t("本机"), (clipboardStateText(payload.state)), L10n.t("，已告知对方")),
            )
        }
    }

    private suspend fun sendClipboardPayload(
        session: Session,
        payload: ClipboardPayload,
    ): Boolean {
        val sent = sendSessionData(
            session,
            SessionDataMessage(
                kind = "clipboard",
                sessionKey = session.commandId,
                text = json.encodeToString(payload),
            ),
            quiet = payload.state != ClipboardPayload.STATE_TEXT,
        )
        if (sent) {
            audit(
                session.peerDeviceId, session.scope, AuditAction.VIEWED,
                when (payload.state) {
                    ClipboardPayload.STATE_TEXT ->
                        L10n.tp(L10n.t("发送剪贴板"), (if (payload.sensitive) L10n.t("（敏感内容，已确认）") else ""))
                    ClipboardPayload.STATE_SENSITIVE_BLOCKED ->
                        L10n.t("剪贴板含敏感内容，未自动发送")
                    else -> L10n.tp(L10n.t("回传剪贴板状态："), (clipboardStateText(payload.state)))
                },
            )
            if (payload.state == ClipboardPayload.STATE_TEXT) {
                diag(session, DiagStage.SENT, detail = L10n.t("剪贴板已发送，等待对方确认"))
            }
        }
        return sent
    }

    /**
     * 发起方点「立即刷新」：请对方按当下剪贴板重新回传一帧
     * （与 device.request 同路）。对方应用在后台时系统不让读，
     * 对方会回 unreadable 状态明示，而不是假报为空。
     */
    fun requestClipboardRefresh(peerDeviceId: String) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.CLIPBOARD_SHARE)]
            ?: run {
                notice(L10n.t("剪贴板会话还没建立，请先发起并等对方同意"))
                return
            }
        managerScope.launch {
            val sent = sendSessionData(
                session,
                SessionDataMessage(
                    kind = "clipboard.request",
                    sessionKey = session.commandId,
                ),
                quiet = true,
            )
            if (!sent) {
                notice(L10n.t("刷新请求没发出去，请检查网络后重试"))
            }
        }
    }

    /**
     * 剪贴板共享开始：注册本机剪贴板变化监听，本机复制新内容
     * （应用在前台时系统才回调）即自动补发当前内容给对方。
     * 监听注册/注销必须在主线程（回调绑主 Looper），会话协程在
     * Default 线程池，直接注册可能收不到回调。
     */
    private fun startClipboardSharing(session: Session) {
        stopClipboardListener(session)
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            if (sessions[session.key] !== session || !session.sharingStarted) {
                return@OnPrimaryClipChangedListener
            }
            // 防抖：连续复制/应用连写剪贴板只发最后一次的当前内容。
            session.clipboardPushJob?.cancel()
            session.clipboardPushJob = managerScope.launch {
                delay(400)
                runCatching { sendOwnClipboard(session) }
            }
        }
        session.clipboardListener = listener
        Handler(Looper.getMainLooper()).post {
            runCatching {
                val manager = context().getSystemService(
                    Context.CLIPBOARD_SERVICE,
                ) as? ClipboardManager
                manager?.addPrimaryClipChangedListener(listener)
            }
        }
        managerScope.launch {
            runCatching { sendOwnClipboard(session, force = true) }
        }
    }

    /** 注销剪贴板变化监听（停止共享/重新开始前调用，幂等）。 */
    private fun stopClipboardListener(session: Session) {
        session.clipboardPushJob?.cancel()
        session.clipboardPushJob = null
        val listener = session.clipboardListener ?: return
        session.clipboardListener = null
        Handler(Looper.getMainLooper()).post {
            runCatching {
                val manager = appContext?.getSystemService(
                    Context.CLIPBOARD_SERVICE,
                ) as? ClipboardManager
                manager?.removePrimaryClipChangedListener(listener)
            }
        }
    }

    /**
     * 前后台观察者（阶段46-B，只注册一次）：
     * - 进入后台：启动 6 分钟计时。前台不改变任何共享状态；
     *   满 6 分钟仍在后台，自动停止本机正在进行的互通实时
     *   共享/查看会话（被共享方与查看方双侧同口径，任一侧
     *   先到 6 分钟都会停并通知对方）。6 分钟内回前台取消
     *   计时，会话照常。超时关闭后回前台不自动恢复，
     *   必须重新申请。
     * - 回到前台：取消计时，并预热 presence 长连接与身份
     *   缓存（节流），下一次申请/弹窗不等建连与身份查询。
     * 系统弹窗（截屏确认/权限）只暂停不进后台，且有 6 分钟
     * 宽限，不误杀。位置群共享是常设共享、不在此列（见
     * SpeedPolicy 后台时限注释）；文件/语音接收同意不算
     * 实时共享（选文件本就要切后台），不自动关闭。
     * 与既有机制协调：进入功能才共享/离开即停不变；查看
     * 心跳 10 秒、共享方 90 秒看门狗不变——本计时只在本机
     * 应用整体进后台时启动，前台会话永不触发。
     */
    private fun installAppLifecycleObserver() {
        if (appLifecycleObserverInstalled) return
        appLifecycleObserverInstalled = true
        Handler(Looper.getMainLooper()).post {
            runCatching {
                ProcessLifecycleOwner.get().lifecycle.addObserver(
                    LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_STOP ->
                                scheduleBackgroundAutoStop()
                            Lifecycle.Event.ON_START -> {
                                backgroundAutoStopJob?.cancel()
                                backgroundAutoStopJob = null
                                backgroundSinceMs = 0L
                                refreshSharingActivityNotification()
                                // 阶段50-4：主人打开应用，挂起等待
                                // 的已授权共享自动继续开始。
                                resumeWaitingForForegroundSessions()
                                if (enabled) {
                                    ensurePresenceSignaling()
                                    managerScope.launch {
                                        runCatching {
                                            warmPeerIdentityCache()
                                        }
                                    }
                                }
                            }
                            else -> Unit
                        }
                    },
                )
            }.onFailure {
                appLifecycleObserverInstalled = false
            }
        }
    }

    /** 进入后台后启动 6 分钟自动关闭计时（重复进入不重置）。 */
    private fun scheduleBackgroundAutoStop() {
        if (backgroundAutoStopJob?.isActive == true) return
        backgroundSinceMs = System.currentTimeMillis()
        refreshSharingActivityNotification()
        backgroundAutoStopJob = managerScope.launch {
            delay(SpeedPolicy.BACKGROUND_AUTO_STOP_MS)
            // 计时期间回过前台会取消本任务；这里再核对一次
            // 仍在后台且已到期，防竞态误杀前台会话。
            val stillBackground = runCatching {
                !ProcessLifecycleOwner.get().lifecycle.currentState
                    .isAtLeast(Lifecycle.State.STARTED)
            }.getOrDefault(true)
            if (!enabled || !stillBackground ||
                !SpeedPolicy.backgroundAutoStopDue(
                    backgroundSinceMs, System.currentTimeMillis(),
                )
            ) {
                return@launch
            }
            stopRealtimeSessionsForBackground()
        }
    }

    /**
     * 后台满 6 分钟：停掉本机全部互通实时共享/查看会话。
     * 采集、前台服务、Peer 由 stopSharing/closeOutgoing
     * 统一收尾；停止信令双路投递通知对方并写明原因，对方
     * 界面明示已自动关闭。本机发系统通知 + 应用内提示，
     * 回前台能看到已关闭、不会自动恢复。
     */
    private fun stopRealtimeSessionsForBackground() {
        val targets = sessions.values.filter { session ->
            if (session.stopped.get()) return@filter false
            // 文件/语音是接收同意、保险库保存不是实时共享，
            // 不因切后台自动关闭；其余互通会话都算实时共享。
            if (session.scope == ConsentScope.FILE_SEND ||
                session.scope == ConsentScope.VOICE_MESSAGE ||
                session.scope == ConsentScope.VAULT_SAVE ||
                // 通话是双方明确接通的实时通话，前台服务常驻
                // 通知明示，切后台用其他软件不自动挂断；
                // 挂断靠任一方点挂断/通知停止/心跳消失治理。
                session.scope.isCall
            ) {
                return@filter false
            }
            if (session.outgoing) {
                val phase = _state.value.outgoing[session.key]?.phase
                phase == null || phase == OutgoingPhase.WAITING ||
                    phase == OutgoingPhase.ACTIVE
            } else {
                // 尚未同意的入站请求不是正在进行的共享，
                // 留给请求有效期与再次提醒处理，不在此拒绝。
                // 等待主人打开应用的已授权会话同理：还没开始
                // 采集，等待本身就是后台状态，由它自己的
                // 5 分钟等待上限治理，不被 6 分钟误杀。
                // 主人正在系统弹窗/权限/使用情况设置里处理
                // 确认时应用同样在后台，也不得误杀（设置页
                // 5 分钟内豁免，开启后自动回传）。
                session.approvedAtMs > 0L &&
                    !session.waitingForForeground &&
                    !hasPendingSystemAction(session.key) &&
                    !(session.usageGuideOpenedAtMs > 0L &&
                        System.currentTimeMillis() -
                        session.usageGuideOpenedAtMs < 5 * 60_000L)
            }
        }
        if (targets.isEmpty()) return
        val peerReason = L10n.t("对方应用进入后台超过6分钟，已自动关闭共享，需重新申请")
        val localDetail = L10n.t("应用进入后台超过6分钟，已自动关闭共享，需重新申请")
        targets.forEach { session ->
            stopSessionInternal(session, peerReason, localDetail)
        }
        val summary = targets.joinToString("、") { session ->
            L10n.tp((session.peerName), L10n.t("的"), (scopeTitle(session.scope)))
        }
        val text = L10n.t("应用进入后台超过6分钟，已自动关闭共享：") +
            L10n.tp((summary), L10n.t("。回前台不会自动恢复，需要时重新申请；")) +
            L10n.t("位置群共享不受影响。")
        notice(text)
        runCatching {
            CategoryNotifiers.notifySharingAutoClosed(context(), text)
        }
        Log.i(
            "InteropTiming",
            "background auto-stop sessions=${targets.size}",
        )
    }

    /**
     * 本机切回前台时补发当前剪贴板：对方在别的软件里复制后切回
     * My Love，此时应用获得焦点、系统才允许读，自动把当下内容
     * 同步给正在查看的对方（指纹去重，内容没变不重复发）。
     * 只注册一次；无剪贴板共享会话时回调直接返回。
     */
    private fun installClipboardForegroundObserver() {
        if (clipboardForegroundObserverInstalled) return
        clipboardForegroundObserverInstalled = true
        Handler(Looper.getMainLooper()).post {
            runCatching {
                ProcessLifecycleOwner.get().lifecycle.addObserver(
                    LifecycleEventObserver { _, event ->
                        if (event != Lifecycle.Event.ON_START) {
                            return@LifecycleEventObserver
                        }
                        val targets = sessions.values.filter {
                            !it.outgoing &&
                                it.scope == ConsentScope.CLIPBOARD_SHARE &&
                                it.sharingStarted
                        }
                        if (targets.isEmpty()) return@LifecycleEventObserver
                        managerScope.launch {
                            // 等窗口真正拿到焦点再读，太早读仍被系统拦截。
                            delay(350)
                            targets.forEach { session ->
                                runCatching { sendOwnClipboard(session) }
                            }
                        }
                    },
                )
            }.onFailure {
                clipboardForegroundObserverInstalled = false
            }
        }
    }

    /**
     * 面板手动发送本机剪贴板（任一方向会话内）。
     * [confirmedSensitive]=false 且内容敏感时拒绝发送并提示，防误发验证码。
     * [confirmedPayload] 是用户刚在打码预览里确认的那一份：确认后
     * 只发这一份，不重新读——防确认与发送之间剪贴板被换成另一段
     * 敏感内容、没预览就发出去。
     */
    fun sendClipboardToPeer(
        peerDeviceId: String,
        confirmedSensitive: Boolean,
        confirmedPayload: ClipboardPayload? = null,
    ) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.CLIPBOARD_SHARE)]
            ?: run {
                notice(L10n.t("剪贴板会话还没建立，请先发起并等对方同意"))
                return
            }
        val payload = confirmedPayload ?: localClipboardPreview()
        if (payload.state != ClipboardPayload.STATE_TEXT) {
            notice(L10n.tp(L10n.t("本机"), (clipboardStateText(payload.state))))
            return
        }
        if (payload.sensitive && !confirmedSensitive) {
            notice(L10n.t("剪贴板含敏感内容（疑似验证码/卡号），请确认后再发送"))
            return
        }
        managerScope.launch {
            runCatching {
                if (sendClipboardPayload(session, payload)) {
                    // 手动发出的就是当前内容：更新指纹，变化监听/
                    // 切前台补发不把同一份再自动发一遍。
                    session.lastClipboardSentKey = payload.state + "|" +
                        payload.text.hashCode() + "|" + payload.text.length
                }
            }.onFailure {
                notice(
                    L10n.t("剪贴板发送失败：") +
                        SpeedPolicy.friendlyError(it, L10n.t("请检查网络后重试")),
                )
            }
        }
    }

    /** 把收到的剪贴板写入本机（接收方手动点，不自动写入）。 */
    fun copyTextToLocalClipboard(text: String) {
        runCatching { ClipboardGuard.writeClipboardText(context(), text) }
            .onSuccess { notice(L10n.t("已复制到本机剪贴板")) }
            .onFailure { notice(L10n.t("复制失败，请长按文本手动复制")) }
    }

    /** 发送文件（对方已同意接收；≤10MB；先 meta 后分片）。 */
    fun sendFileToPeer(peerDeviceId: String, uri: Uri) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.FILE_SEND)]
            ?: run {
                notice(L10n.t("文件会话还没建立，请先发起并等对方同意接收"))
                return
            }
        managerScope.launch {
            try {
                val resolver = context().contentResolver
                val name = queryDisplayName(uri) ?: L10n.t("文件")
                val mime = resolver.getType(uri) ?: "application/octet-stream"
                val bytes = withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            if (out.size() > ExtrasLimits.FILE_MAX_BYTES) {
                                throw IllegalStateException(
                                    L10n.t("文件超过 10MB 上限，不能发送"),
                                )
                            }
                        }
                        out.toByteArray()
                    } ?: throw IllegalStateException(L10n.t("文件读取失败"))
                }
                require(bytes.isNotEmpty()) { L10n.t("文件是空的，不能发送") }
                val meta = FileMeta(
                    fileName = ExtrasLimits.sanitizeFileName(name),
                    sizeBytes = bytes.size.toLong(),
                    mimeType = mime,
                )
                setOutgoingDiag(
                    session.key, DiagStage.COLLECTING,
                    detail = L10n.tp(L10n.t("正在发送 "), (meta.fileName)) +
                        "（${ExtrasLimits.humanBytes(meta.sizeBytes)}）",
                )
                val metaSent = sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "file.meta",
                        sessionKey = session.commandId,
                        text = json.encodeToString(meta),
                    ),
                )
                val sent = metaSent && sendBinary(
                    session, kind = "file.data", bytes = bytes, meta = meta.fileName,
                )
                audit(
                    peerDeviceId, session.scope, AuditAction.VIEWED,
                    L10n.tp(L10n.t("发送文件 "), (meta.fileName), "（", (ExtrasLimits.humanBytes(meta.sizeBytes)), "）"),
                    result = if (sent) L10n.t("已发送") else L10n.t("失败"),
                    contentRef = meta.fileName,
                    actor = AuditTrail.ACTOR_SELF,
                    reportToPeer = true,
                )
                setOutgoingDiag(
                    session.key,
                    if (sent) DiagStage.SENT else DiagStage.FAILED,
                    if (sent) "" else DiagCode.SEND_FAILED,
                    if (sent) L10n.t("文件已发送，等待对方确认收到") else L10n.t("文件没发出去，请检查网络后重试"),
                )
                updateOutgoing(session.key) {
                    it.copy(detail = if (sent) L10n.t("文件已发送，等待对方确认") else L10n.t("文件发送失败"))
                }
            } catch (error: Throwable) {
                val text = SpeedPolicy.friendlyError(error, L10n.t("文件发送失败，请重试"))
                setOutgoingDiag(session.key, DiagStage.FAILED, DiagCode.SEND_FAILED, text)
                notice(text)
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context().contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    /** 发送语音（对方已同意接收；录制文件由面板 VoiceRecorder 产出）。 */
    fun sendVoiceToPeer(peerDeviceId: String, file: File, durationSeconds: Int) {
        val session = sessions[sessionKey(peerDeviceId, ConsentScope.VOICE_MESSAGE)]
            ?: run {
                notice(L10n.t("语音会话还没建立，请先发起并等对方同意接收"))
                return
            }
        managerScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                require(bytes.size <= ExtrasLimits.VOICE_MAX_BYTES) {
                    L10n.t("语音文件过大，请缩短后重录")
                }
                val meta = VoiceMeta(
                    durationSeconds = durationSeconds
                        .coerceAtMost(ExtrasLimits.VOICE_MAX_SECONDS),
                    sizeBytes = bytes.size.toLong(),
                )
                val metaSent = sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "voice.meta",
                        sessionKey = session.commandId,
                        text = json.encodeToString(meta),
                    ),
                )
                val sent = metaSent && sendBinary(
                    session, kind = "voice.data", bytes = bytes,
                    meta = meta.durationSeconds.toString(),
                )
                audit(
                    peerDeviceId, session.scope, AuditAction.VIEWED,
                    L10n.tp(L10n.t("发送语音消息 "), (meta.durationSeconds), L10n.t(" 秒")),
                    result = if (sent) L10n.t("已发送") else L10n.t("失败"),
                    contentRef = L10n.tp(L10n.t("语音消息 "), (meta.durationSeconds), L10n.t(" 秒")),
                    actor = AuditTrail.ACTOR_SELF,
                    reportToPeer = true,
                )
                setOutgoingDiag(
                    session.key,
                    if (sent) DiagStage.SENT else DiagStage.FAILED,
                    if (sent) "" else DiagCode.SEND_FAILED,
                    if (sent) L10n.t("语音已发送，等待对方确认收到") else L10n.t("语音没发出去，请检查网络后重试"),
                )
                updateOutgoing(session.key) {
                    it.copy(detail = if (sent) L10n.t("语音已发送，等待对方确认") else L10n.t("语音发送失败"))
                }
            } catch (error: Throwable) {
                val text = SpeedPolicy.friendlyError(error, L10n.t("语音发送失败，请重试"))
                setOutgoingDiag(session.key, DiagStage.FAILED, DiagCode.SEND_FAILED, text)
                notice(text)
            } finally {
                runCatching { file.delete() }
            }
        }
    }

    private fun handleReceivedFile(session: Session, assembled: ByteArray) {
        val meta = pendingFileMeta.remove(session.key)
        if (assembled.size > ExtrasLimits.FILE_MAX_BYTES) {
            notice(L10n.t("收到的文件超过 10MB 上限，已丢弃"))
            return
        }
        val name = meta?.fileName ?: L10n.t("文件")
        val saved = runCatching {
            ReceivedFileStore.save(context(), name, assembled)
        }.getOrNull() ?: run {
            notice(L10n.t("文件保存失败"))
            return
        }
        audit(
            session.peerDeviceId, session.scope, AuditAction.VIEWED,
            L10n.tp(L10n.t("收到文件 "), (name), "（", (ExtrasLimits.humanBytes(assembled.size.toLong())), "）"),
            result = L10n.t("已接收"),
            contentRef = name,
            actor = AuditTrail.ACTOR_PEER,
        )
        if (session.outgoing) {
            updateOutgoing(session.key) {
                it.copy(
                    receivedFilePath = saved.absolutePath,
                    receivedFileName = name,
                    detail = L10n.tp(L10n.t("已收到文件 "), (name)),
                )
            }
        } else {
            addInbox(
                session, title = L10n.tp((session.peerName), L10n.t("发来的文件")),
                body = "$name（${ExtrasLimits.humanBytes(assembled.size.toLong())}）",
                filePath = saved.absolutePath,
            )
            notice(L10n.tp(L10n.t("收到"), (session.peerName), L10n.t("的文件 "), (name), L10n.t("，在互通面板查看")))
        }
        diag(session, DiagStage.DISPLAYED, detail = L10n.t("文件已接收并保存到应用内"))
        sendAck(session, "file.data")
    }

    private fun handleReceivedVoice(session: Session, assembled: ByteArray) {
        val meta = pendingVoiceMeta.remove(session.key)
        if (assembled.size > ExtrasLimits.VOICE_MAX_BYTES) {
            notice(L10n.t("收到的语音过大，已丢弃"))
            return
        }
        val seconds = meta?.durationSeconds ?: 0
        val saved = runCatching {
            ReceivedFileStore.saveVoice(context(), assembled)
        }.getOrNull() ?: run {
            notice(L10n.t("语音保存失败"))
            return
        }
        audit(
            session.peerDeviceId, session.scope, AuditAction.VIEWED,
            L10n.tp(L10n.t("收到语音消息 "), (seconds), L10n.t(" 秒")),
            result = L10n.t("已接收"),
            contentRef = L10n.tp(L10n.t("语音消息 "), (seconds), L10n.t(" 秒")),
            actor = AuditTrail.ACTOR_PEER,
        )
        if (session.outgoing) {
            updateOutgoing(session.key) {
                it.copy(
                    receivedVoicePath = saved.absolutePath,
                    receivedVoiceSeconds = seconds,
                    detail = L10n.tp(L10n.t("已收到语音 "), (seconds), L10n.t(" 秒")),
                )
            }
        } else {
            addInbox(
                session, title = L10n.tp((session.peerName), L10n.t("的语音消息")),
                body = L10n.tp((seconds), L10n.t(" 秒，点播放收听")),
                filePath = saved.absolutePath,
                voiceSeconds = seconds,
            )
            notice(L10n.tp(L10n.t("收到"), (session.peerName), L10n.t("的语音消息，在互通面板播放")))
        }
        diag(session, DiagStage.DISPLAYED, detail = L10n.t("语音已接收"))
        sendAck(session, "voice.data")
    }

    // ---------------------------------------------------------------- 停止/超时

    /**
     * 发起方停止查看 / 共享方停止共享（任一方一键停止）。
     * 同步先摘会话表再异步发停止信令：退出查看页的 DisposableEffect
     * 与返回按钮会先后各调一次，第二次必须无副作用、不重复发信令。
     * 共享方收到停止后 stopSharing 停采集/停前台服务/关 Peer/停
     * 位置与状态轮询（无 WakeLock 持有，见各 ShareService）。
     */
    /** 当前通话会话（拨打或接听任一侧）；无通话返回 null。 */
    private fun activeCallSession(): Session? =
        sessions.values.firstOrNull { session ->
            session.scope.isCall && !session.stopped.get() &&
                (!session.outgoing ||
                    _state.value.outgoing[session.key]?.phase in
                    setOf(OutgoingPhase.WAITING, OutgoingPhase.ACTIVE))
        }

    /** 通话结束清界面通话状态（静音/关摄像头/接通计时）。 */
    private fun resetCallUiState() {
        _state.update {
            it.copy(
                callMuted = false,
                callCameraOff = false,
                callPeerMuted = false,
                callPeerCameraOff = false,
                callConnectedAtMs = 0L,
            )
        }
    }

    /** 挂断当前通话（拨打中取消呼叫/通话中挂断，通知对方）。 */
    fun hangUpCall() {
        val session = activeCallSession() ?: return
        stopSession(session.peerDeviceId, session.scope)
    }

    /** 通话静音开关：关本机麦克风轨并同步对方界面明示。 */
    fun toggleCallMute() {
        val session = activeCallSession() ?: return
        session.callMuted = !session.callMuted
        runCatching {
            session.webRtcPeer?.setMicrophoneMuted(session.callMuted)
        }
        _state.update { it.copy(callMuted = session.callMuted) }
        sendCallState(session)
    }

    /** 视频通话关/开本机摄像头画面（不挂断，同步对方明示）。 */
    fun toggleCallCamera() {
        val session = activeCallSession() ?: return
        if (session.scope != ConsentScope.CALL_VIDEO) return
        session.callCameraOff = !session.callCameraOff
        runCatching {
            session.webRtcPeer?.setCameraEnabled(!session.callCameraOff)
        }
        _state.update { it.copy(callCameraOff = session.callCameraOff) }
        sendCallState(session)
    }

    /** 视频通话切换前/后摄像头（通话票据覆盖双朝向，无需再授权）。 */
    fun switchCallCamera() {
        val session = activeCallSession() ?: return
        if (session.scope != ConsentScope.CALL_VIDEO) return
        val peer = session.webRtcPeer
        if (peer == null) {
            notice(L10n.t("摄像头还没启动，稍后再切换"))
            return
        }
        peer.switchCamera { message -> notice(message) }
    }

    private fun sendCallState(session: Session) {
        if (session.sessionKey == null) return
        managerScope.launch {
            runCatching {
                sendSessionData(
                    session,
                    SessionDataMessage(
                        kind = "call.state",
                        sessionKey = session.commandId,
                        text = (if (session.callMuted) "1" else "0") +
                            "|" +
                            (if (session.callCameraOff) "1" else "0"),
                    ),
                    quiet = true,
                )
            }
        }
    }

    fun stopSession(peerDeviceId: String, scope: ConsentScope) {
        val key = sessionKey(peerDeviceId, scope)
        val session = sessions[key] ?: return
        stopSessionInternal(
            session,
            if (session.scope.isCall) L10n.t("对方已挂断") else L10n.t("已停止"),
            when {
                session.scope.isCall -> L10n.t("已挂断")
                session.outgoing -> L10n.t("已停止查看")
                else -> L10n.t("本机停止")
            },
        )
    }

    /**
     * 停止一条会话并通知对方。[peerReason] 是对方看到的
     * 停止原因，[localDetail] 是本机界面/审计口径。同步先
     * 摘会话表再异步发停止信令，重复调用无副作用。
     */
    private fun stopSessionInternal(
        session: Session,
        peerReason: String,
        localDetail: String,
    ) {
        if (!sessions.remove(session.key, session)) return
        refreshSharingActivityNotification()
        managerScope.launch {
            runCatching { sendStop(session, peerReason) }
            runCatching {
                if (session.outgoing) {
                    closeOutgoing(
                        session, OutgoingPhase.STOPPED, localDetail,
                    )
                } else {
                    stopSharing(session, localDetail)
                }
            }
            audit(
                session.peerDeviceId, session.scope,
                AuditAction.STOPPED,
                L10n.tp(L10n.t("本机停止"), (scopeTitle(session.scope)), "：", (localDetail)),
                actor = AuditTrail.ACTOR_SELF,
                reportToPeer = true,
            )
        }
    }

    /**
     * 申请方退出该成员功能/面板：停掉对该成员的全部发起会话
     * （等待中取消请求、查看中停止查看），对方随即停共享。
     * 共享只在申请方查看期间开，不后台持续。
     */
    fun stopOutgoingForMember(peerDeviceId: String) {
        sessions.values
            .filter { it.outgoing && it.peerDeviceId == peerDeviceId }
            .forEach { stopSession(it.peerDeviceId, it.scope) }
    }

    /**
     * 手动停持续型查看（屏幕/摄像头/麦克风/位置/设备状态）。
     * 阶段46-B 起切后台不再立即调用本函数：前台不改变状态，
     * 进入后台满 6 分钟由后台自动关闭统一停双侧实时会话，超时须重新申请
     * （见 installAppLifecycleObserver）。本函数保留作手动
     * 批量停止入口，当前无自动调用方。
     */
    fun stopAllOutgoingContinuous() {
        val continuous = setOf(
            ConsentScope.SCREEN_LIVE, ConsentScope.CAMERA_FRONT,
            ConsentScope.CAMERA_BACK, ConsentScope.MIC_LIVE,
            ConsentScope.LOCATION_SHARE, ConsentScope.DEVICE_STATUS,
        )
        sessions.values
            .filter { it.outgoing && it.scope in continuous }
            .forEach { stopSession(it.peerDeviceId, it.scope) }
    }

    private suspend fun sendStop(session: Session, reason: String) {
        sendStopPayload(session.peerDeviceId, session.commandId, session.scope, reason)
    }

    /**
     * stop 双路投递：WS 信令 + relay 命令邮箱。旧实现只有 WS 一路
     * 且不看发送结果，申请方离开功能项时 stop 丢了，共享方就一直
     * 采集/前台服务/计时到票据过期。邮箱按 commandId 投递，对方
     * 轮询命令状态取到后验签停会话。
     */
    private suspend fun sendStopPayload(
        peerDeviceId: String,
        commandId: String,
        scope: ConsentScope,
        reason: String,
    ) {
        val unsigned = StopPayload(
            sessionKey = commandId,
            scopeWireName = scope.wireName,
            reason = reason,
            timestamp = System.currentTimeMillis(),
        )
        val payload = unsigned.copy(
            signatureBase64 = runCatching {
                identityStore.signBase64(unsigned.canonicalBytes())
            }.getOrDefault(""),
        )
        // 第71阶段：stop 理由加密给对方，relay 只见密文。
        val payloadJson = encryptForPeer(
            peerDeviceId,
            json.encodeToString(payload),
            "interop-stop\n$commandId",
        )
        runCatching {
            sendSignaling(peerDeviceId, InteropMessageType.SESSION_STOP, payloadJson)
        }
        runCatching {
            relayPost(
                "/command/${encode(commandId)}/stop",
                buildJsonObject { put("payload", payloadJson) },
            )
        }
    }

    private suspend fun handleRemoteStop(peerDeviceId: String, payloadJson: String) {
        val plainStopJson = decryptFromPeer(payloadJson, "interop-stop\n")
            ?: return
        val payload = runCatching {
            json.decodeFromString<StopPayload>(plainStopJson)
        }.getOrNull() ?: return
        val scope = ConsentScope.fromWireName(payload.scopeWireName) ?: return
        // 按 commandId 找会话：旧会话的迟到 stop 绝不能杀掉同项
        // 新会话（旧实现只按 peer|scope 找，重新进入后被旧 stop
        // 打成已停止/拒绝）。找不到同 command 会话即忽略。
        val session = sessions.values.firstOrNull {
            it.commandId == payload.sessionKey && it.scope == scope
        } ?: return
        val peerPublicKey = peerIdentity(peerDeviceId).second
            ?: session.peerPublicKey
        if (peerPublicKey.isNullOrBlank() ||
            !InteropSessionCrypto.verifyBase64(
                peerPublicKey,
                payload.copy(signatureBase64 = "").canonicalBytes(),
                payload.signatureBase64,
            )
        ) {
            return
        }
        audit(
            peerDeviceId, scope, AuditAction.STOPPED,
            L10n.tp(L10n.t("对方停止"), (scopeTitle(scope)), "：", (payload.reason)),
            actor = AuditTrail.ACTOR_PEER,
        )
        // 申请方在对方点同意前就退出功能：同意弹窗/排队一并撤掉，
        // 不留一个点了也没会话的僵尸弹窗。撤掉的是当前弹窗时
        // 晋级排队请求并按最新授权重判定（已授权直接开始）。
        val clearedCurrent = synchronized(incomingQueue) {
            incomingQueue.removeAll { it.commandId == session.commandId }
            if (_state.value.incoming?.commandId == session.commandId) {
                _state.update { it.copy(incoming = null) }
                true
            } else {
                false
            }
        }
        if (clearedCurrent) {
            promoteNextIncoming(onlyIfNoCurrent = true)
        }
        if (session.outgoing) {
            // 铁律：只有对方亲手点拒绝的原文才进 REJECTED；
            // 忙线/系统拒绝/自动关闭等一律已停止，不显示已拒绝。
            val phase = if (payload.reason == "对方已拒绝" ||
                payload.reason == "对方已拒绝通话"
            ) {
                OutgoingPhase.REJECTED
            } else {
                OutgoingPhase.STOPPED
            }
            closeOutgoing(session, phase, payload.reason)
            // 后台自动关闭要让查看方明确知道不是故障：
            // 原因进提示框，回前台/重新发起口径一并明示。
            if (payload.reason.contains("自动关闭")) {
                notice(
                    L10n.tp((session.peerName), L10n.t("的"), (scopeTitle(scope)), "：") +
                        payload.reason +
                        L10n.t("。不会自动恢复，需要时重新申请"),
                )
            }
        } else {
            stopSharing(session, L10n.t("对方停止"))
            notice(
                if (payload.reason.contains("自动关闭")) {
                    L10n.tp((session.peerName), L10n.t("的"), (scopeTitle(scope)), "：") +
                        payload.reason +
                        L10n.t("，本机共享已停止，不会自动恢复")
                } else {
                    L10n.tp((session.peerName), L10n.t("已停止"), (scopeTitle(scope)))
                },
            )
        }
    }

    private fun closeOutgoing(session: Session, phase: OutgoingPhase, detail: String) {
        // 只收尾一次：退出页/返回键/对方 stop/看门狗多路并发
        // 时，重复 close Peer 与重复改界面状态都杜绝。
        if (!session.stopped.compareAndSet(false, true)) return
        refreshSharingActivityNotification()
        // 停止/失败收尾每步兜底：任一释放抛错都不能阻断会话清理或闪退。
        // 正在录制时先停录入库（已录部分不丢），再关 Peer 摘 sink。
        runCatching { finishVaultRecording(session, L10n.t("会话结束自动保存")) }
        if (session.scope.isCall) {
            stopCallForegroundService(session)
            resetCallUiState()
        }
        session.pendingRemoteSink = null
        runCatching { session.webRtcPeer?.close() }
        session.webRtcPeer = null
        session.pendingOffer = null
        session.pendingRemoteSink = null
        runCatching { session.locationJob?.cancel() }
        runCatching { session.deviceStatusJob?.cancel() }
        runCatching { session.appsJob?.cancel() }
        runCatching { session.readyRetryJob?.cancel() }
        runCatching { session.ackTimeoutJob?.cancel() }
        runCatching { session.viewerHeartbeatJob?.cancel() }
        runCatching { session.grantResendJob?.cancel() }
        runCatching { stopClipboardListener(session) }
        runCatching { stopLocationUpdates(session) }
        // 身份守卫：只摘自己这条会话、只改自己这条界面状态。
        // 旧实现按 key 摘/改，退出后立刻重新进入时，旧会话异步
        // 收尾会把新会话摘掉并打成已停止，grant 到达无处落。
        sessions.remove(session.key, session)
        if (sessions.values.none { it.peerDeviceId == session.peerDeviceId }) {
            synchronized(pendingCipherByPeer) {
                pendingCipherByPeer.remove(session.peerDeviceId)
            }
        }
        peerEphemeralKeys.remove(session.key)
        val uiCommandId = _state.value.outgoing[session.key]?.commandId
        if (uiCommandId.isNullOrEmpty() || uiCommandId == session.commandId) {
            updateOutgoing(session.key) { it.copy(phase = phase, detail = detail) }
        } else {
            return
        }
        if (phase == OutgoingPhase.REJECTED || phase == OutgoingPhase.EXPIRED ||
            phase == OutgoingPhase.FAILED
        ) {
            notice(L10n.tp((session.peerName), L10n.t("的"), (scopeTitle(session.scope)), "：", (detail)))
        }
    }

    private fun failOutgoing(session: Session, detail: String) {
        audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, detail)
        closeOutgoing(session, OutgoingPhase.FAILED, detail)
    }

    private fun stopSharing(session: Session, reason: String) {
        // 只停一次（同 closeOutgoing）：看门狗/对方 stop/
        // 服务死亡回调/过期并发时不重复停服务、不重复关 Peer。
        if (!session.stopped.compareAndSet(false, true)) return
        refreshSharingActivityNotification()
        // 停止路径全兜底（通知停止/对方停止/过期/启动失败都走这里）：
        // 后台 stopService、控制器、Peer 释放任一抛错只跳过该步，
        // 会话表与界面状态必须清干净，绝不闪退、绝不挂僵尸共享条。
        runCatching { session.locationJob?.cancel() }
        runCatching { session.deviceStatusJob?.cancel() }
        runCatching { session.appsJob?.cancel() }
        runCatching { session.readyRetryJob?.cancel() }
        runCatching { session.ackTimeoutJob?.cancel() }
        runCatching { session.viewerHeartbeatJob?.cancel() }
        runCatching { session.grantResendJob?.cancel() }
        runCatching { session.foregroundWaitJob?.cancel() }
        // 清排队/认领中的系统动作：旧实现不清，会话停了
        // 系统弹窗还会迟到弹出，主人点了也无会话承接。
        clearSystemActionsFor(session.key)
        if (session.waitingForForeground) {
            session.waitingForForeground = false
            runCatching {
                CategoryNotifiers.cancelSharingNeedsForeground(
                    context(), session.commandId,
                )
            }
        }
        runCatching { stopClipboardListener(session) }
        runCatching { stopLocationUpdates(session) }
        when (session.scope) {
            ConsentScope.SCREEN_LIVE, ConsentScope.SCREEN_CAPTURE -> {
                // 只停自己这条会话的服务：旧会话异步收尾时若新会话
                // 已接管 frameSink，无条件 stopService 会把新共享杀掉。
                if (ScreenShareRuntime.frameSink === session.webRtcPeer ||
                    sessions[session.key] === session
                ) {
                    runCatching { ScreenShareService.stop(context()) }
                }
                if (ScreenShareRuntime.frameSink === session.webRtcPeer) {
                    ScreenShareRuntime.frameSink = null
                }
            }
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK ->
                runCatching {
                    // 身份守卫同屏幕：同 key 已是新会话时不误停新控制器。
                    val owner = sessions[session.key]
                    if (owner == null || owner === session) {
                        cameraControllers.remove(session.key)?.stop(reason)
                    }
                }
            ConsentScope.MIC_LIVE ->
                runCatching {
                    val owner = sessions[session.key]
                    if (owner == null || owner === session) {
                        micControllers.remove(session.key)?.stop(reason)
                    }
                }
            ConsentScope.CALL_AUDIO, ConsentScope.CALL_VIDEO ->
                stopCallForegroundService(session)
            else -> Unit
        }
        if (session.scope.isCall) resetCallUiState()
        runCatching { session.webRtcPeer?.close() }
        session.webRtcPeer = null
        session.pendingOffer = null
        session.pendingRemoteSink = null
        session.started = false
        session.sharingStarted = false
        sessions.remove(session.key, session)
        peerEphemeralKeys.remove(session.key)
        _state.update { state ->
            state.copy(
                sharing = state.sharing.filterNot {
                    it.peerDeviceId == session.peerDeviceId && it.scope == session.scope
                },
            )
        }
        audit(session.peerDeviceId, session.scope, AuditAction.STOPPED, L10n.tp(L10n.t("停止共享"), (scopeTitle(session.scope)), "：", (reason)))
    }

    /**
     * 首次同意未处理再次提醒（阶段44-1）：弹出后 60 秒、180 秒
     * 仍未处理且应用不在前台（弹窗没在眼前）时，同 ID 重发
     * 提醒重新横幅/响铃，并回告申请方已再次提醒仍未处理。
     * 主人关了通知/没给权限时重发同样弹不出来，回执如实带
     * 呈现方式，不冒充提醒成功。有效期 5 分钟内最多两次。
     */
    private suspend fun remindIncomingIfUnhandled(
        incoming: IncomingRequestUi,
        now: Long,
    ) {
        // 来电响铃只有 60 秒，60/180 秒再次提醒无意义，
        // 到期按未接听处理即可。
        if (incoming.scope.isCall) return
        if (incoming.presentedAtMs <= 0L) return
        val ageMs = now - incoming.presentedAtMs
        val stage = when {
            ageMs >= 180_000L -> 180
            ageMs >= 60_000L -> 60
            else -> return
        }
        val stageKey = incoming.commandId + ":" + stage
        if (!remindedStages.add(stageKey)) return
        val appInForeground = runCatching {
            ProcessLifecycleOwner.get().lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)
        }.getOrDefault(false)
        if (appInForeground) return
        val presentation = runCatching {
            CategoryNotifiers.notifyInteropRequest(
                context(), incoming.commandId, incoming.expiresAtMs,
                reminder = true,
            )
        }.getOrElse {
            CategoryNotifiers.InteropRequestPresentation.SHOW_FAILED
        }
        reportReceipt(
            incoming.commandId, "WOKEN",
            if (presentation ==
                CategoryNotifiers.InteropRequestPresentation
                    .FULL_SCREEN_INTENT ||
                presentation ==
                CategoryNotifiers.InteropRequestPresentation.HEADS_UP
            ) {
                "prompt_reminded_" + stage + "s"
            } else {
                presentation.receiptDetail
            },
        )
    }

    private suspend fun checkOutgoingTimeouts() {
        val now = System.currentTimeMillis()
        // 排队中的首次同意请求过期：回执 TIMED_OUT 明示排队
        // 过期，不再静默丢弃让申请方干等到自己判过期。
        val expiredQueued = synchronized(incomingQueue) {
            val expired = incomingQueue.filter { now >= it.expiresAtMs }
            incomingQueue.removeAll(expired)
            expired
        }
        for (queued in expiredQueued) {
            runCatching {
                CategoryNotifiers.cancelInteropRequest(
                    context(), queued.commandId,
                )
            }
            val key = sessionKey(queued.peerDeviceId, queued.scope)
            sessions.remove(key)
            peerEphemeralKeys.remove(key)
            reportReceipt(
                queued.commandId, "TIMED_OUT",
                "consent_prompt_queued_timed_out",
            )
            audit(
                queued.peerDeviceId, queued.scope, AuditAction.REJECTED,
                L10n.tp((scopeTitle(queued.scope)), L10n.t("请求排队超时未处理")),
            )
        }
        // 入coming 弹窗超时：回执 TIMED_OUT（带呈现方式，
        // 申请方能区分提醒没弹出/划掉/弹出未处理）并关弹窗。
        _state.value.incoming?.let { incoming ->
            if (now >= incoming.expiresAtMs) {
                runCatching {
                    CategoryNotifiers.cancelInteropRequest(
                        context(), incoming.commandId,
                    )
                }
                val key = sessionKey(incoming.peerDeviceId, incoming.scope)
                sessions.remove(key)
                peerEphemeralKeys.remove(key)
                _state.update { it.copy(incoming = null) }
                promoteNextIncoming(onlyIfNoCurrent = true)
                reportReceipt(
                    incoming.commandId, "TIMED_OUT",
                    "consent_prompt_timed_out:" +
                        incoming.presentationDetail.ifBlank { "prompt_unknown" },
                )
                audit(
                    incoming.peerDeviceId, incoming.scope, AuditAction.REJECTED,
                    L10n.tp((scopeTitle(incoming.scope)), L10n.t("请求超时未处理")),
                )
            } else {
                remindIncomingIfUnhandled(incoming, now)
            }
        }
        for (session in sessions.values.filter { it.outgoing }) {
            val ui = _state.value.outgoing[session.key] ?: continue
            if (ui.phase != OutgoingPhase.WAITING) continue
            if (now >= session.requestExpiresAtMs) {
                closeOutgoing(
                    session, OutgoingPhase.EXPIRED,
                    if (session.scope.isCall) {
                        L10n.t("对方未接听（响铃超时）")
                    } else {
                        L10n.t("对方暂未同意，请求已过期（不是对方明确拒绝），请重新发起")
                    },
                )
                audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("请求过期"))
                continue
            }
            // 查命令回执：拒绝/超时/过期如实回传发起方。
            val statusResponse = runCatching {
                relayGet("/command/${encode(session.commandId)}")
            }.getOrNull()
            val status = statusResponse?.stringOrNull("status")
            // grant 邮箱：WS 没送达时从命令状态取到授权并处理，
            // 不再等到看门狗判 GRANT_NOT_RECEIVED 显示未接通。
            val grantPayload = statusResponse?.stringOrNull("grantPayload")
            if (!grantPayload.isNullOrBlank() && !session.grantHandled) {
                handleGrant(
                    session.peerDeviceId, grantPayload,
                    viaMailbox = true,
                )
                continue
            }
            val peerStop = statusResponse?.stringOrNull("peerStopPayload")
            if (!peerStop.isNullOrBlank()) {
                handleRemoteStop(session.peerDeviceId, peerStop)
                continue
            }
            when (status) {
                // 任务 B：一直排队 = 对方离线/没打开应用，明示原因和
                // 最后活跃时间，不再无限停在「等待对方同意」。
                "QUEUED" -> {
                    val ageMs = now - (session.requestExpiresAtMs - REQUEST_TTL_MS)
                    if (ageMs > 15_000) {
                        val lastSeenMs = (statusResponse?.get("targetLastSeenAt")
                            as? kotlinx.serialization.json.JsonPrimitive)
                            ?.content?.toLongOrNull()
                        updateOutgoing(session.key) {
                            it.copy(
                                detail = L10n.t("对方还没收到：对方离线或没打开应用") +
                                    L10n.tp("（", (lastSeenText(lastSeenMs)), L10n.t("），请求在服务器")) +
                                    L10n.t("排队中，对方暂未同意，请等待；对方打开应用后，已授权的直接开始、") +
                                    L10n.t("关闭的不会开始，只有首次才弹窗同意。过期前") +
                                    L10n.t("请提醒对方打开应用"),
                            )
                        }
                    }
                }
                "REJECTED" -> {
                    // 静默拒绝码明示：对方关闭了该功能就不弹窗，
                    // 申请方这里看清原因，不误以为对方没处理。
                    val (phase, detail) = rejectedOutcome(
                        statusResponse?.stringOrNull("detail"),
                        session.scope,
                    )
                    closeOutgoing(session, phase, detail)
                    audit(
                        session.peerDeviceId, session.scope,
                        AuditAction.REJECTED, detail,
                    )
                }
                "TIMED_OUT" -> closeOutgoing(
                    session, OutgoingPhase.EXPIRED,
                    ConsentPromptStatusText.timedOutDetail(
                        statusResponse?.stringOrNull("detail"),
                    ),
                )
                "EXPIRED" -> closeOutgoing(
                    session, OutgoingPhase.EXPIRED,
                    L10n.t("请求已过期：对方可能一直离线/没打开应用，") +
                        L10n.t("或暂未同意、没在有效期内处理；这不是对方明确拒绝，请提醒对方后重新发起"),
                )
                "FAILED" -> closeOutgoing(
                    session, OutgoingPhase.FAILED,
                    receiptFailureDetail(statusResponse?.stringOrNull("detail")),
                )
                "WOKEN", "DELIVERED" -> updateOutgoing(session.key) {
                    it.copy(
                        detail = (if (session.timingText.isNotBlank()) {
                            session.timingText +
                                L10n.t(" · 点发起至对方手机收到约 ") +
                                "${(now - session.requestSentAtMs).coerceAtLeast(0)}ms。"
                        } else {
                            ""
                        }) + ConsentPromptStatusText.waitingDetail(
                            status = status,
                            detail = statusResponse?.stringOrNull("detail"),
                            ageMs = now -
                                (session.requestExpiresAtMs - REQUEST_TTL_MS),
                            screenScope =
                                session.scope == ConsentScope.SCREEN_LIVE ||
                                    session.scope ==
                                    ConsentScope.SCREEN_CAPTURE,
                        ),
                    )
                }
                "CONSENTED" -> {
                    // 对方已同意但 grant 信令未到：给 25 秒，超时明示
                    // 失败可重发，不再无限停在「正在建立会话」。
                    if (session.consentedReceiptAtMs == 0L) {
                        session.consentedReceiptAtMs = now
                    }
                    if (now - session.consentedReceiptAtMs > SpeedPolicy.GRANT_WATCHDOG_MS) {
                        setOutgoingDiag(
                            session.key, DiagStage.FAILED,
                            DiagCode.GRANT_NOT_RECEIVED,
                            L10n.tp(L10n.t("对方已同意，但授权 "), (SpeedPolicy.GRANT_WATCHDOG_MS / 1000), L10n.t(" 秒未到达")) +
                                L10n.t("（信令与服务器邮箱都没取到，可能是对方旧版本），请重新进入"),
                        )
                        closeOutgoing(
                            session, OutgoingPhase.FAILED,
                            L10n.t("对方已同意，但授权未到达（GRANT_NOT_RECEIVED），请重新进入功能"),
                        )
                        audit(session.peerDeviceId, session.scope, AuditAction.REJECTED, L10n.t("授权信令未到达"))
                    } else {
                        updateOutgoing(session.key) {
                            it.copy(
                                detail = L10n.t("对方已同意，正在建立会话…"),
                                diagnostics = SessionDiagnostics(
                                    stage = DiagStage.CONSENTED,
                                    detail = L10n.t("对方已点同意，等待授权信令到达"),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun checkSessionExpiry() {
        val now = System.currentTimeMillis()
        for (session in sessions.values.toList()) {
            if (session.expiresAtMs in 1..now) {
                managerScope.launch {
                    sendStop(session, L10n.t("授权已过期"))
                    if (session.outgoing) {
                        closeOutgoing(
                            session, OutgoingPhase.EXPIRED,
                            if (session.scope.isCall) {
                                L10n.t("通话已达最长 4 小时，已自动挂断")
                            } else {
                                L10n.t("授权已过期，查看已自动停止")
                            },
                        )
                    } else {
                        if (session.scope.isCall) {
                            notice(L10n.t("通话已达最长 4 小时，已自动挂断"))
                        }
                        stopSharing(session, L10n.t("授权过期"))
                    }
                    audit(session.peerDeviceId, session.scope, AuditAction.STOPPED, L10n.t("授权过期自动停止"))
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
        // 硬件位图读不了像素、compress 产出空字节：先拷成软件位图。
        val software = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            null
        }
        try {
            val out = ByteArrayOutputStream()
            val ok = (software ?: bitmap)
                .compress(Bitmap.CompressFormat.JPEG, quality, out)
            return if (ok) out.toByteArray() else ByteArray(0)
        } finally {
            software?.recycle()
        }
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    /** 任务 B：发送失败原因中文映射（明示卡在哪一步）。 */
    private fun sendFailureDetail(error: Throwable): String {
        val api = error as? BillingApiException
        return when (api?.serverCode) {
            "not_peers" ->
                L10n.t("请求没发出去：你们不在同一群组，或点的是对方的旧设备记录。") +
                    L10n.t("请刷新成员列表，点合并后的成员重新发起")
            "device_mismatch" ->
                L10n.t("请求没发出去：本机设备身份与服务器不一致，请到群组页刷新后重试")
            "network_error" -> L10n.t("请求没发出去：网络连接失败，请检查网络后重试")
            "rate_limited" -> L10n.t("请求没发出去：") + (api?.rateLimitMessage() ?: L10n.t("操作太频繁，请等约 1 分钟后再试"))
            "unauthorized" -> L10n.t("请求没发出去：设备登录状态失效，请重新登录后重试")
            else -> error.message?.takeIf { it.isNotBlank() }
                ?.let { L10n.tp(L10n.t("请求发送失败："), (it)) }
                ?: L10n.t("请求发送失败，请检查网络后重试")
        }
    }

    /**
     * 对方回执 REJECTED 的相位与原因明示（铁律：只有对方
     * 亲手点「拒绝」才进 REJECTED 相位、才显示已拒绝；
     * 关闭/撤销/过期/时段外/忙线/未知码一律 FAILED 未接通，
     * 文案只说真实原因，不冠「拒绝」）。拒绝码见
     * SharingFeatureSwitches。
     */
    private fun rejectedOutcome(
        detail: String?,
        scope: ConsentScope,
    ): Pair<OutgoingPhase, String> = when (detail) {
        "user rejected" ->
            OutgoingPhase.REJECTED to L10n.t("对方已拒绝这次请求")
        CallPolicy.REJECT_CALL_BUSY ->
            OutgoingPhase.FAILED to
                L10n.t("对方忙线中（正在通话或共享中），通话未接通，稍后再拨")
        SharingFeatureSwitches.REJECT_FEATURE_CLOSED ->
            OutgoingPhase.FAILED to
                (L10n.tp(L10n.t("对方已在共享设置关闭「"), (scopeTitle(scope)), "」，") +
                    L10n.t("这次未开始（对方不会弹窗）。") +
                    L10n.t("请对方在共享设置打开该项后再试"))
        SharingFeatureSwitches.REJECT_STANDING_REVOKED ->
            OutgoingPhase.FAILED to
                (L10n.t("对方已关闭全部共享，这次未开始") +
                    L10n.t("（对方不会弹窗）。请对方在共享设置重新打开后再试"))
        SharingFeatureSwitches.REJECT_STANDING_EXPIRED ->
            OutgoingPhase.FAILED to
                (L10n.t("对方的长期授权已过期，这次未开始") +
                    L10n.t("（不是对方明确拒绝）。请对方在共享设置重新打开后再试"))
        SharingFeatureSwitches.REJECT_OUTSIDE_TIME_WINDOW ->
            OutgoingPhase.FAILED to
                (L10n.t("不在对方设置的允许时间段内，这次未开始") +
                    L10n.t("（不是对方明确拒绝）。请在允许时间段内再试"))
        SharingFeatureSwitches.REJECT_STANDING_INVALID ->
            OutgoingPhase.FAILED to
                (L10n.t("对方的授权记录异常，这次未开始") +
                    L10n.t("（不是对方明确拒绝）。请对方在长期授权管理重新开通后再试"))
        else -> OutgoingPhase.FAILED to
            L10n.t("对方暂未同意，这次未开始（不是对方明确拒绝），请重新发起")
    }

    /** 任务 B：对方回执 FAILED 的具体原因中文映射。 */
    private fun receiptFailureDetail(detail: String?): String = when {
        detail.isNullOrBlank() -> L10n.t("请求处理失败（对方校验未通过），请重新请求")
        detail.contains("signature", ignoreCase = true) ->
            L10n.t("对方收到但校验签名失败（对方可能是旧设备记录或刚恢复身份），") +
                L10n.t("请双方刷新群组列表后再重新请求")
        detail.contains("mismatch", ignoreCase = true) ->
            L10n.t("对方收到但请求内容对不上，请重新请求")
        detail.contains("decode", ignoreCase = true) ||
            detail.contains("parse", ignoreCase = true) ->
            L10n.t("对方收到但解析请求失败（双方版本可能不一致），请更新应用后重试")
        else -> L10n.tp(L10n.t("请求处理失败（"), (detail), L10n.t("），请重新请求"))
    }

    /** 最后活跃时间的人话说法（送达诊断用）。 */
    private fun lastSeenText(lastSeenMs: Long?): String {
        if (lastSeenMs == null || lastSeenMs <= 0) return L10n.t("最后活跃时间未知")
        val diffMs = System.currentTimeMillis() - lastSeenMs
        return when {
            diffMs < 2 * 60 * 1000 -> L10n.t("刚刚还活跃过")
            diffMs < 60 * 60 * 1000 -> L10n.tp(L10n.t("最后活跃约 "), (diffMs / 60_000), L10n.t(" 分钟前"))
            diffMs < 24 * 60 * 60 * 1000 ->
                L10n.tp(L10n.t("最后活跃约 "), (diffMs / 3_600_000), L10n.t(" 小时前"))
            else -> L10n.tp(L10n.t("最后活跃约 "), (diffMs / 86_400_000), L10n.t(" 天前"))
        }
    }

    fun scopeTitle(scope: ConsentScope): String = when (scope) {
        ConsentScope.LOCATION_SHARE -> L10n.t("位置")
        ConsentScope.ALBUM_READ -> L10n.t("相册")
        ConsentScope.SCREEN_LIVE -> L10n.t("屏幕")
        ConsentScope.SCREEN_CAPTURE -> L10n.t("截屏")
        ConsentScope.CAMERA_FRONT -> L10n.t("前置摄像头")
        ConsentScope.CAMERA_BACK -> L10n.t("后置摄像头")
        ConsentScope.MIC_LIVE -> L10n.t("麦克风")
        ConsentScope.APPS_USAGE -> L10n.t("应用情况")
        ConsentScope.DEVICE_STATUS -> L10n.t("设备状态")
        ConsentScope.CLIPBOARD_SHARE -> L10n.t("剪贴板同步")
        ConsentScope.FILE_SEND -> L10n.t("文件发送")
        ConsentScope.VOICE_MESSAGE -> L10n.t("语音消息")
        ConsentScope.CALL_AUDIO -> L10n.t("语音通话")
        ConsentScope.CALL_VIDEO -> L10n.t("视频通话")
        ConsentScope.VAULT_SAVE -> L10n.t("保存")
    }
}
