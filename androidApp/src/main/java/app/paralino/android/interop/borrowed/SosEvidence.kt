package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.crypto.E2eEnvelope
import app.paralino.android.interop.crypto.E2eLocalStore
import app.paralino.android.interop.billing.stringOrNull
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * SOS「警方信息包」证据通道（第六十五阶段，自研接自有 relay 定版契约）。
 *
 * 口径（发送方确认 SOS 前在按钮上方与确认弹窗明示，见
 * [SosEvidenceText.disclosureText]）：
 * - 确认发出后立即拍前置 + 后置照片各一张上传；SOS 未结束期间
 *   每 5 分钟一轮：前置照片 → 后置照片 → 屏幕截图，逐张上传；
 *   点「结束 SOS」立即停周期（正在拍/传的这一张可传完）。
 * - 拍照无闪光灯、长边 ≤1920、JPEG 质量约 80；没摄像头权限/
 *   没这个摄像头/被占用/后台失败只记 status 跳过，绝不阻断 SOS。
 * - 截图必须用户点系统 MediaProjection 弹窗同意（见
 *   [SosEvidenceScreenService]）：授权后保持 projection 在 SOS
 *   期间每轮截一张，先按本机敏感屏蔽设置打码再上传；拒绝/
 *   系统回收只跳过截图，SOS 与拍照照常。绝不静默截图。
 * - 照片/截图只发用户选的目标群组（relay 按 sosId 归属校验，
 *   只有发送者能传、目标群成员能看），服务器保留 24 小时删除，
 *   已发出不撤回。第71阶段：有 SOS 会话钥时照片在本机加密
 *   后上传（服务器只存密文，收件人设备解密）；没有钥（旧版
 *   设备混群）才明文兼容。不承诺警方一定能找到人。
 * - 上传失败重试约 5 次退避共约 60 秒（SOS 事件可能还没投递
 *   到 relay 建 session）；成功删本机文件，失败保留在缓存并
 *   在 status 明示，绝不假装已上传。
 *
 * 进程被杀恢复口径：周期拍照靠 [SosEvidenceRecorder.resumeIfActive]
 * 读本机落盘的 SOS 轨迹状态（sosId + startedAt）恢复，下轮按
 * 发出时刻的 5 分钟边界排，不补拍错过的轮次；截图授权随进程
 * 死亡失效（系统口径，无法恢复），恢复后 status 明示截图需
 * 重新授权、本轮起只拍照片，直到用户重新发出 SOS 时再授权。
 */

// ---------------------------------------------------------------- 契约模型

/** 证据照片种类（relay kind 原样）：前置/后置拍照、屏幕截图。 */
object SosEvidenceKind {
    const val PHOTO_FRONT = "photo-front"
    const val PHOTO_BACK = "photo-back"
    const val SCREENSHOT = "screenshot"

    fun label(kind: String): String = when (kind) {
        PHOTO_FRONT -> L10n.t("前置照片")
        PHOTO_BACK -> L10n.t("后置照片")
        SCREENSHOT -> L10n.t("屏幕截图")
        else -> L10n.t("照片")
    }
}

/** relay 证据元数据里的一张照片（GET /group/sos/evidence 的 photos[]）。 */
data class SosEvidencePhoto(
    val id: String,
    val kind: String,
    val sizeBytes: Long?,
    val sha256: String?,
    val capturedAtMs: Long?,
    val uploadedAtMs: Long?,
    /** 第71阶段：true = 服务器存的是 E2E 密文，下载后本机解密。 */
    val encrypted: Boolean = false,
)

/** relay 证据包元数据：状态、保留期限、sosInfo 与照片清单。 */
data class SosEvidenceMeta(
    val sosId: String?,
    val status: String?,
    val startedAtMs: Long?,
    val expiresAtMs: Long?,
    val sosInfo: SosInfo?,
    val photos: List<SosEvidencePhoto>,
)

// ---------------------------------------------------------------- sosInfo 编解码

/** sosInfo 上送 JSON：只带读到的字段，空值不带（服务器盖章字段不回送）。 */
internal fun SosInfo.toWireJson(): JsonObject = buildJsonObject {
    deviceBrand?.takeIf { it.isNotBlank() }?.let { put("deviceBrand", it.take(64)) }
    deviceModel?.takeIf { it.isNotBlank() }?.let { put("deviceModel", it.take(64)) }
    androidRelease?.takeIf { it.isNotBlank() }?.let {
        put("androidRelease", it.take(32))
    }
    appVersion?.takeIf { it.isNotBlank() }?.let { put("appVersion", it.take(64)) }
    networkText?.takeIf { it.isNotBlank() }?.let { put("networkText", it.take(64)) }
    wifiSsid?.takeIf { it.isNotBlank() }?.let { put("wifiSsid", it.take(64)) }
    timeZoneId?.takeIf { it.isNotBlank() }?.let { put("timeZoneId", it.take(64)) }
    charging?.let { put("charging", it) }
    speedMps?.takeIf { it.isFinite() && it in 0.0..500.0 }?.let {
        put("speedMps", it)
    }
    altitudeMeters?.takeIf { it.isFinite() }?.let { put("altitudeMeters", it) }
    headingDeg?.takeIf { it.isFinite() && it in 0.0..360.0 }?.let {
        put("headingDeg", it)
    }
    locationAgeSec?.takeIf { it >= 0 }?.let { put("locationAgeSec", it) }
}

/** 容错解析 relay 回传的 sosInfo（数字也可能以字符串回来）。 */
internal fun parseSosInfo(obj: JsonObject?): SosInfo? {
    if (obj == null) return null
    fun str(name: String): String? =
        obj.stringOrNull(name)?.takeIf { it.isNotBlank() }
    fun dbl(name: String): Double? {
        val primitive = obj[name] as? JsonPrimitive ?: return null
        return primitive.doubleOrNull
            ?: primitive.content.toDoubleOrNull()
    }
    fun lng(name: String): Long? {
        val primitive = obj[name] as? JsonPrimitive ?: return null
        return primitive.longOrNull ?: primitive.content.toLongOrNull()
    }
    val info = SosInfo(
        deviceBrand = str("deviceBrand"),
        deviceModel = str("deviceModel"),
        androidRelease = str("androidRelease"),
        appVersion = str("appVersion"),
        networkText = str("networkText"),
        wifiSsid = str("wifiSsid"),
        timeZoneId = str("timeZoneId"),
        charging = (obj["charging"] as? JsonPrimitive)?.booleanOrNull
            ?: (obj["charging"] as? JsonPrimitive)?.content
                ?.toBooleanStrictOrNull(),
        speedMps = dbl("speedMps"),
        altitudeMeters = dbl("altitudeMeters"),
        headingDeg = dbl("headingDeg"),
        locationAgeSec = lng("locationAgeSec"),
        accountMasked = str("accountMasked"),
        deviceTail = str("deviceTail"),
    )
    // 全空对象按没带信息包处理，界面走「没带信息包」口径。
    return info.takeIf { it != SosInfo() }
}

// ---------------------------------------------------------------- 纯文案（可单测）

/** 警方信息包纯文案：说明、信息行、照片行。缺失一律明示未知，不编造。 */
object SosEvidenceText {

    /**
     * SOS 按钮上方与确认弹窗共用的发送说明。[targetText] 是用户
     * 选的上传目标（全部群组/指定群组），说明必须与实际去向一致。
     */
    fun disclosureText(targetText: String): String =
        L10n.tp(L10n.t("发出 SOS 会同时发送「警方信息包」到"), (targetText), "：") +
            L10n.t("当前位置和实时轨迹、电量和充电状态、网络和 Wi-Fi 名称、") +
            L10n.t("手机品牌型号和安卓版本、脱敏账号和设备尾号；") +
            L10n.t("确认发出后立即自动拍前置、后置照片各一张（无闪光灯）上传，") +
            L10n.t("SOS 没结束期间每 5 分钟再拍前置、后置照片各一张，") +
            L10n.t("并截一张手机屏幕（截图要你在系统弹窗里点同意，") +
            L10n.t("拒绝不影响 SOS 和拍照；截图会先按本机敏感屏蔽设置打码，") +
            L10n.t("屏蔽关了或没识别到的内容仍可能出现在截图里）。") +
            L10n.t("用途是让家人确认你的安危、必要时提供给警方帮忙找人") +
            L10n.t("（不能保证一定能找到）。照片和信息只发到上面选的目标群组，") +
            L10n.t("存在自己的服务器上、保留 24 小时后删除，已发出的不撤回。") +
            L10n.t("危险解除后要亲手点「结束 SOS」关闭，不然 SOS 不关闭期间") +
            L10n.t("每隔 5 分钟会继续发送前置、后置照片、屏幕截图和位置等信息，") +
            L10n.t("用于家人/警方找人；发送 SOS 时也会立即发前置、后置照片各一张") +
            L10n.t("（不录视频）。拍照或截图失败不影响 SOS 本身，") +
            L10n.t("页面上会明示拍没拍成，系统摄像头/截屏指示也不会隐藏。")

    /**
     * 接收方详情「警方信息包」信息行。[batteryPercent] 走事件既有
     * 字段；[info] 为 null（旧版本 SOS 没带）明示没带，不逐行编未知。
     */
    fun infoLines(info: SosInfo?, batteryPercent: Int?): List<String> {
        val batteryLine = L10n.t("电量：") +
            (batteryPercent?.takeIf { it in 0..100 }?.let { "$it%" } ?: L10n.t("未知")) +
            when (info?.charging) {
                true -> L10n.t(" · 充电中")
                false -> L10n.t(" · 未充电")
                null -> L10n.t(" · 是否充电未知")
            }
        if (info == null) {
            return listOf(
                L10n.t("对方这次 SOS 没带警方信息包（可能是旧版本），") +
                    L10n.t("品牌型号、网络等信息未知。"),
                batteryLine,
            )
        }
        fun unknown(value: String?): String =
            value?.takeIf { it.isNotBlank() } ?: L10n.t("未知")
        val brandModel = listOfNotNull(
            info.deviceBrand?.takeIf { it.isNotBlank() },
            info.deviceModel?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { L10n.t("未知") }
        val network = unknown(info.networkText) +
            " · Wi-Fi：" + unknown(info.wifiSsid)
        val motion = L10n.t("速度：") + (info.speedMps?.let {
            L10n.t("%.1f 米/秒（约 %.0f 公里/小时）").format(
                Locale.US, it, it * 3.6,
            )
        } ?: L10n.t("未知")) +
            L10n.t(" · 海拔：") + (info.altitudeMeters?.let {
                L10n.t("%.0f 米").format(Locale.US, it)
            } ?: L10n.t("未知")) +
            L10n.t(" · 方向：") + (info.headingDeg?.let {
                "%.0f°（%s）".format(Locale.US, it, headingText(it))
            } ?: L10n.t("未知"))
        return listOf(
            L10n.t("脱敏账号：") + unknown(info.accountMasked) +
                L10n.t(" · 设备尾号：") + unknown(info.deviceTail),
            L10n.tp(L10n.t("手机："), (brandModel), L10n.t(" · 安卓 ")) + unknown(info.androidRelease) +
                " · App " + unknown(info.appVersion),
            batteryLine,
            L10n.tp(L10n.t("网络："), (network)),
            motion,
            L10n.t("位置年龄：") + (info.locationAgeSec?.let {
                L10n.tp(L10n.t("发出时定位点是 "), (it), L10n.t(" 秒前的"))
            } ?: L10n.t("未知")) +
                L10n.t(" · 时区：") + unknown(info.timeZoneId),
        )
    }

    /** 方向角转八方位中文（0°=正北，顺时针）。 */
    fun headingText(headingDeg: Double): String {
        val names = listOf(
            L10n.t("正北"), L10n.t("东北"), L10n.t("正东"), L10n.t("东南"), L10n.t("正南"), L10n.t("西南"), L10n.t("正西"), L10n.t("西北"),
        )
        val normalized = ((headingDeg % 360.0) + 360.0) % 360.0
        return names[((normalized + 22.5) / 45.0).toInt() % 8]
    }

    /** 接收方照片按钮文案：种类 + 拍摄时间 + 大小。 */
    fun photoButtonText(photo: SosEvidencePhoto): String {
        val time = photo.capturedAtMs?.let { formatClock(it) } ?: L10n.t("时间未知")
        val size = photo.sizeBytes?.takeIf { it > 0 }
            ?.let { " · " + humanBytes(it) } ?: ""
        return L10n.tp(L10n.t("看"), (SosEvidenceKind.label(photo.kind)), "（", (time), (size), "）")
    }

    fun humanBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.0f KB".format(Locale.US, bytes / 1024.0)
        else -> "%.1f MB".format(Locale.US, bytes / 1024.0 / 1024.0)
    }

    fun formatClock(ms: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

    /** 下一轮周期采集时刻的纯计算：按发出时刻的 5 分钟边界排，不补旧轮次。 */
    fun nextRoundAtMs(startedAtMs: Long, nowMs: Long, intervalMs: Long): Long {
        if (nowMs < startedAtMs + intervalMs) return startedAtMs + intervalMs
        val elapsedRounds = (nowMs - startedAtMs) / intervalMs
        return startedAtMs + (elapsedRounds + 1) * intervalMs
    }
}

// ---------------------------------------------------------------- 客户端

/**
 * 证据通道客户端：OkHttp 直连 relay，设备令牌 Bearer
 * （[GroupEventClient.deviceToken]）。401 不做复杂刷新，
 * 失败返回中文原因，调用方重试/明示，绝不假装成功。
 */
class SosEvidenceClient(context: Context) {
    private val appContext = context.applicationContext

    /** 上传一张照片/截图（原始 JPEG，仅发送者，上限 4MiB）。 */
    suspend fun uploadPhoto(
        sosId: String,
        kind: String,
        capturedAtMs: Long,
        file: File,
    ): GroupEventResult<Boolean> {
        if (!file.isFile || file.length() <= 0L) {
            return GroupEventResult.Failed(L10n.t("照片文件不存在或为空，没上传"))
        }
        if (file.length() > MAX_PHOTO_BYTES) {
            return GroupEventResult.Failed(L10n.t("照片超过 4MiB 上限，没上传"))
        }
        val path = "/group/sos/evidence/photo?sosId=${enc(sosId)}" +
            "&kind=${enc(kind)}&capturedAt=$capturedAtMs"
        // 第71阶段：有 SOS 会话钥就加密后上传（AAD 绑定
        // sosId/kind/capturedAt，防换图），服务器只存密文；
        // 没有钥保持明文 JPEG 兼容旧版收件人。
        val sosKey = E2eLocalStore(appContext).sosSessionKey(sosId)
        return request { baseUrl, token ->
            val builder = Request.Builder()
                .url(baseUrl + path)
                .header("Authorization", "Bearer $token")
            if (sosKey != null) {
                val encrypted = E2eEnvelope.encryptWithKey(
                    sosKey,
                    file.readBytes(),
                    "sos-evidence\n$sosId\n$kind\n$capturedAtMs",
                )
                builder.header("X-Sos-Encrypted", "1")
                    .post(encrypted.toRequestBody(OCTET_MEDIA_TYPE))
            } else {
                builder.post(file.asRequestBody(JPEG_MEDIA_TYPE))
            }
            execute(builder.build()) { true }
        }
    }

    /** 拉证据包元数据（sosInfo + 照片清单）。 */
    suspend fun fetchEvidence(
        groupId: String,
        sosId: String,
    ): GroupEventResult<SosEvidenceMeta> {
        val path = "/group/sos/evidence?groupId=${enc(groupId)}" +
            "&sosId=${enc(sosId)}"
        return request { baseUrl, token ->
            val request = Request.Builder()
                .url(baseUrl + path)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            execute(request) { body -> parseEvidenceMeta(body) }
        }
    }

    /** 下载一张照片到缓存文件，返回文件供解码查看。 */
    suspend fun downloadPhoto(
        groupId: String,
        sosId: String,
        photoId: String,
    ): GroupEventResult<File> {
        val path = "/group/sos/evidence/photo?groupId=${enc(groupId)}" +
            "&sosId=${enc(sosId)}&id=${enc(photoId)}"
        return request { baseUrl, token ->
            val request = Request.Builder()
                .url(baseUrl + path)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw EvidenceHttpException(
                        response.code,
                        response.body?.string(),
                    )
                }
                val dir = File(appContext.cacheDir, "sos-evidence-download")
                dir.mkdirs()
                val file = File(
                    dir,
                    sanitizeFilePart(sosId) + "-" +
                        sanitizeFilePart(photoId) + ".jpg",
                )
                val body = response.body
                    ?: throw IOException(L10n.t("服务器没返回照片内容"))
                val downloaded = body.bytes()
                if (downloaded.size > MAX_PHOTO_BYTES + 1024 * 1024) {
                    file.delete()
                    throw IOException(L10n.t("照片文件异常过大，已停止下载"))
                }
                // 第71阶段：E2E 密文照片用 SOS 会话钥在本机
                // 解密后才落缓存文件；没钥/解不开明示失败，
                // 绝不把密文当图片展示。
                val plain = if (
                    response.header("X-Sos-Encrypted") == "1"
                ) {
                    val sosKey = E2eLocalStore(appContext)
                        .sosSessionKey(sosId)
                        ?: throw IOException(
                            L10n.t("这张照片是加密的，当前设备还没有解密钥匙") +
                                L10n.t("（先打开 SOS 事件再试）"),
                        )
                    val kind = response.header("X-Sos-Kind").orEmpty()
                    val capturedAt = response.header("X-Sos-Captured-At")
                        .orEmpty()
                    E2eEnvelope.decryptWithKey(
                        sosKey,
                        downloaded,
                        "sos-evidence\n$sosId\n$kind\n$capturedAt",
                    ) ?: throw IOException(L10n.t("加密照片解密失败，无法查看"))
                } else {
                    downloaded
                }
                file.writeBytes(plain)
                if (file.length() <= 0L) {
                    file.delete()
                    throw IOException(L10n.t("下载到的照片是空的"))
                }
                file
            }
        }
    }

    // ------------------------------------------------------------ internals

    private class EvidenceHttpException(
        val httpCode: Int,
        val responseBody: String?,
    ) : Exception("http $httpCode")

    private suspend fun <T> request(
        block: (baseUrl: String, token: String) -> T,
    ): GroupEventResult<T> {
        val baseUrl = runCatching { ServerConfig.requireBaseUrl() }
            .getOrElse {
                return GroupEventResult.Failed(
                    L10n.t("服务器地址还没配置好，警方信息包没法上传/查看"),
                )
            }
        val token = when (
            val r = GroupEventClient(appContext).deviceToken()
        ) {
            is GroupEventResult.Success -> r.data
            is GroupEventResult.Failed -> return GroupEventResult.Failed(r.message)
        }
        return withContext(Dispatchers.IO) {
            try {
                GroupEventResult.Success(block(baseUrl, token))
            } catch (e: EvidenceHttpException) {
                GroupEventResult.Failed(mapHttpError(e))
            } catch (e: IOException) {
                GroupEventResult.Failed(
                    e.message?.takeIf { it.isNotBlank() }
                        ?: L10n.t("网络连接失败，请检查网络后重试"),
                )
            } catch (e: Exception) {
                GroupEventResult.Failed(L10n.t("请求失败，请检查网络后重试"))
            }
        }
    }

    private fun <T> execute(
        request: Request,
        parse: (String) -> T,
    ): T = http.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            throw EvidenceHttpException(response.code, body)
        }
        parse(body)
    }

    private fun mapHttpError(error: EvidenceHttpException): String {
        val serverCode = runCatching {
            val obj = Json.parseToJsonElement(error.responseBody.orEmpty())
                as? JsonObject
            obj?.stringOrNull("error") ?: obj?.stringOrNull("code")
        }.getOrNull()
        return when (serverCode) {
            "sos_not_found" ->
                L10n.t("服务器还没收到这次 SOS（可能还没投递到或已过期删除）")
            "not_group_member" -> L10n.t("你不在这个群组里了，看不到这次 SOS 的信息包")
            "not_sender", "forbidden" -> L10n.t("只有发出 SOS 的本人能上传照片")
            "rate_limited" -> L10n.t("操作太频繁，请稍后再试")
            else -> when (error.httpCode) {
                401 -> L10n.t("设备登录状态失效，请重试")
                403 -> L10n.t("没有权限查看/上传这次 SOS 的信息包")
                404 -> L10n.t("服务器上没找到这次 SOS 的信息包（可能还没上传或已过期删除）")
                413 -> L10n.t("照片太大，服务器拒绝接收")
                429 -> L10n.t("操作太频繁，请稍后再试")
                in 500..599 -> L10n.t("服务器繁忙，稍后自动重试")
                else -> L10n.tp(L10n.t("服务器拒绝了这次请求（"), (error.httpCode), "）")
            }
        }
    }

    private fun parseEvidenceMeta(body: String): SosEvidenceMeta {
        val obj = runCatching {
            Json.parseToJsonElement(body) as? JsonObject
        }.getOrNull() ?: throw IOException(L10n.t("服务器返回的信息包格式不对"))
        fun epochMs(name: String, from: JsonObject): Long? {
            val primitive = from[name] as? JsonPrimitive ?: return null
            val raw = primitive.longOrNull
                ?: primitive.content.toLongOrNull()
                ?: runCatching {
                    java.time.Instant.parse(primitive.content).toEpochMilli()
                }.getOrNull()
                ?: return null
            // 秒级时间戳容错换算毫秒（与订单时间口径一致）。
            return if (raw in 1 until 100_000_000_000L) raw * 1000 else raw
        }
        val photos = (obj["photos"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { photo ->
                val id = photo.stringOrNull("id")
                    ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                SosEvidencePhoto(
                    id = id,
                    kind = photo.stringOrNull("kind").orEmpty(),
                    sizeBytes = (photo["sizeBytes"] as? JsonPrimitive)
                        ?.longOrNull
                        ?: (photo["sizeBytes"] as? JsonPrimitive)
                            ?.content?.toLongOrNull(),
                    sha256 = photo.stringOrNull("sha256"),
                    capturedAtMs = epochMs("capturedAt", photo),
                    uploadedAtMs = epochMs("uploadedAt", photo),
                    encrypted = (photo["encrypted"] as? JsonPrimitive)
                        ?.booleanOrNull == true,
                )
            }
            .sortedBy { it.capturedAtMs ?: Long.MAX_VALUE }
        return SosEvidenceMeta(
            sosId = obj.stringOrNull("sosId"),
            status = obj.stringOrNull("status"),
            startedAtMs = epochMs("startedAt", obj),
            expiresAtMs = epochMs("expiresAt", obj),
            sosInfo = parseSosInfo(obj["sosInfo"] as? JsonObject),
            photos = photos,
        )
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        const val MAX_PHOTO_BYTES = 4L * 1024 * 1024
        private val JPEG_MEDIA_TYPE = "image/jpeg".toMediaType()
        private val OCTET_MEDIA_TYPE =
            "application/octet-stream".toMediaType()

        internal fun sanitizeFilePart(value: String): String =
            value.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)
                .ifBlank { "sos" }

        // 证据通道专用客户端：上传照片在弱网下要比普通请求更久，
        // 不共用带 30 秒整单封顶的共享客户端。
        private val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .callTimeout(120, TimeUnit.SECONDS)
                .build()
        }
    }
}

// ---------------------------------------------------------------- 采集调度

/**
 * SOS 警方信息包采集器（发送方单例）：发出后立即前+后照片各一张，
 * 之后每 5 分钟一轮前+后照片+截图，直到结束 SOS。
 * [status] 明示正在拍什么/传没传成/下次大约几点，发送方看得见，
 * 系统摄像头与截屏指示不隐藏。任何失败只记 status，绝不抛崩、
 * 绝不阻断 SOS。
 */
object SosEvidenceRecorder {

    private const val ROUND_INTERVAL_MS = 5L * 60 * 1000
    private const val PHOTO_MAX_LONG_SIDE = 1920
    private const val PHOTO_JPEG_QUALITY = 80
    private const val PHOTO_TIMEOUT_MS = 12_000L

    // 上传重试退避：首传 + 约 5 次重试，共约 60 秒。
    private val UPLOAD_RETRY_DELAYS_MS =
        longArrayOf(2_000, 5_000, 10_000, 20_000, 25_000)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val cameraMutex = Mutex()
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var activeSosId: String? = null

    @Volatile
    private var stopRequested = false

    private var schedulerJob: Job? = null
    private var roundJob: Job? = null

    // status 分段（guarded by lock）：立即照片 / 周期 / 截图。
    private var immediatePart: String? = null
    private var periodicPart: String? = null
    private var screenshotPart: String? = null

    /**
     * SOS 确认发出后调用：立即拍前+后照片各一张并启动 5 分钟
     * 周期。已有同一 sosId 在采集时不重复；新 sosId 顶替旧的
     * （旧周期停掉）。没摄像头权限时只记 status 并照常排周期
     * （授权后下一轮自动恢复拍照），调用方负责申请权限后
     * 再调 [startImmediatePhotos] 补拍立即照片。
     */
    fun start(context: Context, sosId: String) {
        val ctx = context.applicationContext
        synchronized(lock) {
            if (activeSosId == sosId && schedulerJob?.isActive == true) {
                appContext = ctx
                return
            }
            appContext = ctx
            activeSosId = sosId
            stopRequested = false
            immediatePart = null
            periodicPart = null
            // 截图授权由调用方随后申请；先明示还没授权。
            screenshotPart = L10n.t("截图还没授权（等系统弹窗同意）")
            schedulerJob?.cancel()
            schedulerJob = null
        }
        pruneOldEvidenceFiles(ctx)
        startImmediatePhotos(ctx, sosId)
        startScheduler(ctx, sosId, System.currentTimeMillis())
    }

    /**
     * 补拍/首拍立即照片（前+后各一张）。摄像头权限刚授权后
     * 调用方调这里补上；已有立即照片在拍/拍完不重复。
     */
    fun startImmediatePhotos(context: Context, sosId: String) {
        val ctx = context.applicationContext
        synchronized(lock) {
            if (activeSosId != sosId || stopRequested) return
            if (immediatePart != null &&
                !immediatePart!!.contains("没摄像头权限")
            ) {
                return
            }
            immediatePart = L10n.t("正在拍发送时的前置、后置照片…")
            renderStatusLocked()
        }
        scope.launch {
            val results = mutableListOf<String>()
            for (kind in listOf(
                SosEvidenceKind.PHOTO_FRONT,
                SosEvidenceKind.PHOTO_BACK,
            )) {
                if (stopRequested || activeSosId != sosId) break
                results += captureAndUpload(ctx, sosId, kind)
            }
            synchronized(lock) {
                if (activeSosId == sosId) {
                    immediatePart = L10n.t("发送时照片：") + results.joinToString("；")
                    renderStatusLocked()
                }
            }
        }
    }

    /**
     * 进程恢复：本机有未结束 SOS 时恢复周期拍照（不补拍立即
     * 照片、不补错过的轮次）。截图授权已随进程失效，status
     * 明示需重新授权（重新发出 SOS 时再走系统弹窗）。
     */
    fun resumeIfActive(context: Context) {
        val ctx = context.applicationContext
        val track = runCatching {
            BorrowedStore(ctx).loadSosTrackState()
        }.getOrNull() ?: return
        if (track.pendingEnd) return
        synchronized(lock) {
            if (activeSosId == track.sosId &&
                schedulerJob?.isActive == true
            ) {
                appContext = ctx
                return
            }
            appContext = ctx
            activeSosId = track.sosId
            stopRequested = false
            immediatePart = L10n.t("应用重启后已恢复 SOS 警方信息包周期拍照")
            screenshotPart = L10n.t("截图授权已因应用重启失效，") +
                L10n.t("本次 SOS 只拍照片（重新发出 SOS 时可再授权截图）")
            schedulerJob?.cancel()
            schedulerJob = null
        }
        pruneOldEvidenceFiles(ctx)
        startScheduler(ctx, track.sosId, track.startedAtMs)
    }

    /**
     * 点「结束 SOS」调用：立即停周期与截图服务；正在拍/传的
     * 这一张可传完（上传不再重试），未拍的不再拍。
     */
    fun stopEarly() {
        val ctx: Context?
        synchronized(lock) {
            stopRequested = true
            schedulerJob?.cancel()
            schedulerJob = null
            ctx = appContext
            if (activeSosId != null) {
                periodicPart = L10n.t("已结束 SOS，周期拍照和截图已停止")
                screenshotPart = null
                renderStatusLocked()
            }
        }
        // 截图服务立即停（投影回收）；若一轮正在截这一张，
        // 那一张可能失败并在 status 明示，不影响已结束的 SOS。
        ctx?.let { SosEvidenceScreenService.stop(it) }
    }

    /** 调用方外部事件写 status（如摄像头权限被拒、截图被拒）。 */
    fun noteCameraPermissionDenied(sosId: String) {
        synchronized(lock) {
            if (activeSosId != sosId) return
            immediatePart = L10n.t("没摄像头权限，发送时照片没拍成（SOS 已发出，不影响求助）")
            renderStatusLocked()
        }
    }

    fun noteScreenshotDenied(sosId: String) {
        synchronized(lock) {
            if (activeSosId != sosId) return
            screenshotPart = L10n.t("截图没授权，本次 SOS 只拍照片（不影响 SOS）")
            renderStatusLocked()
        }
    }

    /**
     * 用户在系统弹窗同意截图后调用：启动截屏前台服务保持
     * projection，周期轮次里每轮截一张。启动失败只记 status。
     */
    fun attachScreenshotConsent(
        context: Context,
        sosId: String,
        resultCode: Int,
        data: Intent,
    ) {
        val ctx = context.applicationContext
        synchronized(lock) {
            if (activeSosId != sosId || stopRequested) return
            appContext = ctx
        }
        val started = SosEvidenceScreenService.start(ctx, resultCode, data)
        synchronized(lock) {
            if (activeSosId != sosId) return
            screenshotPart = if (started) {
                L10n.t("截图已授权，每 5 分钟截一张（先打码，系统截屏指示会亮）")
            } else {
                L10n.t("截图服务没启动起来，本次 SOS 只拍照片（不影响 SOS）")
            }
            renderStatusLocked()
        }
    }

    /** 截屏服务回调：投影被系统回收/用户点通知停止。 */
    internal fun onScreenshotProjectionStopped(reason: String) {
        synchronized(lock) {
            if (activeSosId == null || stopRequested) return
            screenshotPart = L10n.tp(L10n.t("截图已停止（"), (reason), L10n.t("），本次 SOS 只拍照片"))
            renderStatusLocked()
        }
    }

    // ------------------------------------------------------------ 周期调度

    private fun startScheduler(
        context: Context,
        sosId: String,
        startedAtMs: Long,
    ) {
        val job = scope.launch {
            while (!stopRequested && activeSosId == sosId) {
                val nextAt = SosEvidenceText.nextRoundAtMs(
                    startedAtMs,
                    System.currentTimeMillis(),
                    ROUND_INTERVAL_MS,
                )
                synchronized(lock) {
                    if (activeSosId == sosId && !stopRequested) {
                        periodicPart = L10n.t("每 5 分钟拍前置、后置照片加屏幕截图，") +
                            L10n.tp(L10n.t("下次约 "), (SosEvidenceText.formatClock(nextAt)))
                        renderStatusLocked()
                    }
                }
                val waitMs = (nextAt - System.currentTimeMillis())
                    .coerceAtLeast(1_000L)
                delay(waitMs)
                if (stopRequested || activeSosId != sosId) break
                // 轮次独立 Job：结束 SOS 取消调度不打断正在传的这一张。
                val round = scope.launch { runRound(context, sosId) }
                synchronized(lock) { roundJob = round }
                round.join()
            }
        }
        synchronized(lock) {
            if (activeSosId == sosId && !stopRequested) {
                schedulerJob = job
            } else {
                job.cancel()
            }
        }
    }

    /** 一轮：前置照片 → 后置照片 → 截图，逐张上传，失败跳过不堆积。 */
    private suspend fun runRound(context: Context, sosId: String) {
        val results = mutableListOf<String>()
        for (kind in listOf(
            SosEvidenceKind.PHOTO_FRONT,
            SosEvidenceKind.PHOTO_BACK,
            SosEvidenceKind.SCREENSHOT,
        )) {
            if (stopRequested || activeSosId != sosId) break
            synchronized(lock) {
                if (activeSosId == sosId && !stopRequested) {
                    periodicPart = L10n.tp(L10n.t("正在采集本轮"), (SosEvidenceKind.label(kind)), "…")
                    renderStatusLocked()
                }
            }
            results += captureAndUpload(context, sosId, kind)
        }
        synchronized(lock) {
            if (activeSosId == sosId && !stopRequested) {
                periodicPart = L10n.tp(L10n.t("最近一轮（"), (SosEvidenceText.formatClock(System.currentTimeMillis())), "）：") +
                    results.joinToString("；")
                renderStatusLocked()
            }
        }
    }

    /**
     * 拍/截一张并上传，返回一句结果文案。任何失败都转文案，
     * 绝不抛。成功删本机文件，失败保留并明示。
     */
    private suspend fun captureAndUpload(
        context: Context,
        sosId: String,
        kind: String,
    ): String {
        val label = SosEvidenceKind.label(kind)
        val capturedAtMs = System.currentTimeMillis()
        val file = evidenceFile(context, sosId, kind, capturedAtMs)
        val captureError = try {
            when (kind) {
                SosEvidenceKind.SCREENSHOT -> {
                    val jpeg = SosEvidenceScreenService.captureJpeg()
                        ?: return L10n.tp((label), L10n.t("没截成（截图未授权或已被系统回收）"))
                    file.parentFile?.mkdirs()
                    file.writeBytes(jpeg)
                    null
                }
                else -> capturePhoto(context, kind, file)
            }
        } catch (e: Exception) {
            e.message?.takeIf { it.isNotBlank() } ?: L10n.t("采集失败")
        }
        if (captureError != null) {
            runCatching { file.delete() }
            return L10n.tp((label), L10n.t("没拍成（"), (captureError), "）")
        }
        if (!file.isFile || file.length() <= 0L) {
            runCatching { file.delete() }
            return L10n.tp((label), L10n.t("没拍成（没拿到照片数据）"))
        }
        val client = SosEvidenceClient(context)
        var lastError: String? = null
        var attempt = 0
        while (true) {
            when (
                val result = client.uploadPhoto(sosId, kind, capturedAtMs, file)
            ) {
                is GroupEventResult.Success -> {
                    runCatching { file.delete() }
                    return L10n.tp((label), L10n.t("已上传"))
                }
                is GroupEventResult.Failed -> lastError = result.message
            }
            // 结束 SOS 后正在传的这一张只传完当前尝试，不再重试。
            if (stopRequested || attempt >= UPLOAD_RETRY_DELAYS_MS.size) break
            delay(UPLOAD_RETRY_DELAYS_MS[attempt])
            attempt += 1
            if (stopRequested) break
        }
        return L10n.tp((label), L10n.t("上传没成功（"), (lastError ?: L10n.t("网络问题")), "），") +
            L10n.t("照片先存在本机缓存")
    }

    // ------------------------------------------------------------ Camera2 拍照

    /**
     * Camera2 JPEG 拍照：无闪光灯，长边 ≤1920，质量约 80。
     * 与其它拍照串行（cameraMutex）。返回 null=成功，字符串=失败原因。
     */
    private suspend fun capturePhoto(
        context: Context,
        kind: String,
        outFile: File,
    ): String? = cameraMutex.withLock {
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.CAMERA,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return@withLock L10n.t("没摄像头权限")
        }
        val facing = if (kind == SosEvidenceKind.PHOTO_FRONT) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        val manager = context.getSystemService(Context.CAMERA_SERVICE)
            as? CameraManager ?: return@withLock L10n.t("系统摄像头服务不可用")
        val cameraId = runCatching {
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == facing
            }
        }.getOrNull() ?: return@withLock L10n.t("这台手机没找到这个摄像头")
        val characteristics = runCatching {
            manager.getCameraCharacteristics(cameraId)
        }.getOrNull() ?: return@withLock L10n.t("读不到摄像头信息")
        val size = choosePhotoSize(characteristics)
            ?: return@withLock L10n.t("这个摄像头不支持拍照尺寸")
        val sensorOrientation = characteristics
            .get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val jpegOrientation = jpegOrientation(
            context, sensorOrientation,
            front = facing == CameraCharacteristics.LENS_FACING_FRONT,
        )

        val thread = HandlerThread("sos-evidence-camera").apply { start() }
        val handler = Handler(thread.looper)
        var camera: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var reader: ImageReader? = null
        try {
            val imageReader = ImageReader.newInstance(
                size.width, size.height, ImageFormat.JPEG, 2,
            )
            reader = imageReader
            val device = openCamera(manager, cameraId, handler)
                ?: return@withLock L10n.t("摄像头被占用或打不开")
            camera = device
            val captureSession = createSession(device, imageReader, handler)
                ?: return@withLock L10n.t("摄像头会话创建失败（可能被占用）")
            session = captureSession

            // 先重复预览帧让自动对焦/曝光收敛（帧直接丢弃），
            // 再单张拍摄；无预览界面，画面只进 ImageReader。
            // 监听先挂上持续排空预览帧，武装后才收图，避免
            // 拿到无方向信息的预览帧冒充正式照片。
            val armed = java.util.concurrent.atomic.AtomicBoolean(false)
            val stillBytes =
                kotlinx.coroutines.CompletableDeferred<ByteArray?>()
            imageReader.setOnImageAvailableListener({ r ->
                val image = runCatching { r.acquireLatestImage() }
                    .getOrNull()
                if (image == null) return@setOnImageAvailableListener
                try {
                    if (armed.get() && !stillBytes.isCompleted) {
                        val buffer = image.planes.firstOrNull()?.buffer
                        val data = if (buffer == null) {
                            null
                        } else {
                            ByteArray(buffer.remaining()).also {
                                buffer.get(it)
                            }
                        }
                        stillBytes.complete(data)
                    }
                } finally {
                    runCatching { image.close() }
                }
            }, handler)
            val previewRequest = device.createCaptureRequest(
                CameraDevice.TEMPLATE_PREVIEW,
            ).apply {
                addTarget(imageReader.surface)
                set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                )
                set(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_ON,
                )
                set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }.build()
            runCatching {
                captureSession.setRepeatingRequest(previewRequest, null, handler)
            }
            delay(700)

            val stillRequest = device.createCaptureRequest(
                CameraDevice.TEMPLATE_STILL_CAPTURE,
            ).apply {
                addTarget(imageReader.surface)
                set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                )
                set(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_ON,
                )
                set(
                    CaptureRequest.FLASH_MODE,
                    CaptureRequest.FLASH_MODE_OFF,
                )
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                set(
                    CaptureRequest.JPEG_QUALITY,
                    PHOTO_JPEG_QUALITY.toByte(),
                )
            }.build()
            armed.set(true)
            val captureStarted = runCatching {
                captureSession.capture(stillRequest, null, handler)
            }.isSuccess
            if (!captureStarted) return@withLock L10n.t("拍照请求被系统拒绝")
            val bytes = withTimeoutOrNull(PHOTO_TIMEOUT_MS) {
                stillBytes.await()
            } ?: return@withLock L10n.t("拍照超时")
            if (bytes == null || bytes.isEmpty()) {
                return@withLock L10n.t("没拿到照片数据")
            }
            outFile.parentFile?.mkdirs()
            outFile.writeBytes(bytes)
            null
        } catch (e: SecurityException) {
            L10n.t("没摄像头权限")
        } catch (e: Exception) {
            e.message?.takeIf { it.isNotBlank() } ?: L10n.t("拍照失败")
        } finally {
            runCatching { session?.stopRepeating() }
            runCatching { session?.close() }
            runCatching { camera?.close() }
            runCatching { reader?.close() }
            runCatching { thread.quitSafely() }
        }
    }

    private suspend fun openCamera(
        manager: CameraManager,
        cameraId: String,
        handler: Handler,
    ): CameraDevice? = withTimeoutOrNull(PHOTO_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            try {
                manager.openCamera(
                    cameraId,
                    object : CameraDevice.StateCallback() {
                        override fun onOpened(device: CameraDevice) {
                            if (continuation.isActive) {
                                continuation.resume(device)
                            } else {
                                runCatching { device.close() }
                            }
                        }

                        override fun onDisconnected(device: CameraDevice) {
                            runCatching { device.close() }
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }

                        override fun onError(device: CameraDevice, error: Int) {
                            runCatching { device.close() }
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    },
                    handler,
                )
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private suspend fun createSession(
        device: CameraDevice,
        reader: ImageReader,
        handler: Handler,
    ): CameraCaptureSession? = withTimeoutOrNull(PHOTO_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            try {
                @Suppress("DEPRECATION")
                device.createCaptureSession(
                    listOf(reader.surface),
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(
                            session: CameraCaptureSession,
                        ) {
                            if (continuation.isActive) {
                                continuation.resume(session)
                            } else {
                                runCatching { session.close() }
                            }
                        }

                        override fun onConfigureFailed(
                            session: CameraCaptureSession,
                        ) {
                            runCatching { session.close() }
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    },
                    handler,
                )
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    /** 选长边 ≤1920 的最大 JPEG 尺寸；全超限时选最小的（宁小勿超）。 */
    private fun choosePhotoSize(
        characteristics: CameraCharacteristics,
    ): Size? {
        val sizes = characteristics
            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.JPEG)
            ?.toList()
            .orEmpty()
        if (sizes.isEmpty()) return null
        val within = sizes.filter {
            maxOf(it.width, it.height) <= PHOTO_MAX_LONG_SIDE
        }
        return if (within.isNotEmpty()) {
            within.maxByOrNull { it.width.toLong() * it.height }
        } else {
            sizes.minByOrNull { it.width.toLong() * it.height }
        }
    }

    /** JPEG 方向：传感器方向与当前屏幕旋转合成，前置镜像修正。 */
    private fun jpegOrientation(
        context: Context,
        sensorOrientation: Int,
        front: Boolean,
    ): Int {
        val rotation = runCatching {
            val windowManager = context.getSystemService(
                Context.WINDOW_SERVICE,
            ) as? WindowManager
            @Suppress("DEPRECATION")
            windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        }.getOrDefault(Surface.ROTATION_0)
        val deviceDegrees = when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return if (front) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
    }

    // ------------------------------------------------------------ 文件与 status

    private fun evidenceFile(
        context: Context,
        sosId: String,
        kind: String,
        capturedAtMs: Long,
    ): File {
        val dir = File(context.cacheDir, "sos-evidence")
        return File(
            dir,
            SosEvidenceClient.sanitizeFilePart(sosId) + "-" +
                kind + "-" + capturedAtMs + ".jpg",
        )
    }

    /** 清理超过 24 小时的本机证据缓存（上传失败保留的文件不无限堆积）。 */
    private fun pruneOldEvidenceFiles(context: Context) {
        scope.launch {
            runCatching {
                val cutoff = System.currentTimeMillis() -
                    24L * 60 * 60 * 1000
                listOf("sos-evidence", "sos-evidence-download")
                    .forEach { name ->
                        File(context.cacheDir, name)
                            .listFiles()
                            ?.filter { it.lastModified() < cutoff }
                            ?.forEach { runCatching { it.delete() } }
                    }
            }
        }
    }

    private fun renderStatusLocked() {
        val parts = listOfNotNull(immediatePart, periodicPart, screenshotPart)
            .filter { it.isNotBlank() }
        _status.value = if (parts.isEmpty()) {
            null
        } else {
            L10n.t("SOS 警方信息包：") + parts.joinToString("；") + "。"
        }
    }
}
