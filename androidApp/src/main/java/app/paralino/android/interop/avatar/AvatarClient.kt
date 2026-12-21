package app.paralino.android.interop.avatar

import app.paralino.android.utils.L10n

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.stringOrNull
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 服务器头像（修复轮8，relay 同步实现契约）：
 * - POST /profile/avatar {imageBase64}：换自己的头像。
 * - GET /profile/avatar/:accountId：取某账号头像。
 * - POST /groups/:id/avatar {imageBase64}：换群头像。
 * - GET /groups/:id/avatar：取群头像。
 *
 * 鉴权口径与既有接口对齐：个人头像走账号令牌；群头像契约
 * 未明示令牌种类，先账号令牌、401/403 时回退设备令牌重试
 * 一次（群组旧接口 /group/ 只认设备令牌，新接口可能任一）。
 * GET 响应容忍三种形态：二进制图片、JSON 内嵌
 * imageBase64/avatarBase64/dataUrl、JSON 给 avatarUrl/url
 * 再二次拉取。旧服务器 404 = 没设置头像，UI 回退首字头像，
 * 不报错、不假装。
 *
 * 缓存：内存 + 应用私有目录文件双层，均带 6 小时 TTL；
 * 过期先显示旧图、后台刷新下次显示新图（不闪烁、不阻塞
 * 列表）。自己/群换头像成功后 [version] 自增并覆盖缓存，
 * 各列表立刻显示新图；已知失效可调 [invalidate]。
 */
class AvatarClient(
    context: Context,
    private val okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
) {
    private val appContext = context.applicationContext
    private val sessionStore = AccountSessionStore(appContext)

    sealed interface Result {
        data object Success : Result
        data class Failed(
            val message: String,
            /** true=因非群主被拒，调用方不得存本机假装换好。 */
            val notOwner: Boolean = false,
        ) : Result
    }

    /** 换自己的头像；[imageBase64] 为压缩后的 JPEG 纯 base64。 */
    suspend fun uploadProfileAvatar(imageBase64: String): Result =
        postAvatar("/profile/avatar", imageBase64, accountOnly = true)
            .also { result ->
                if (result is Result.Success) {
                    sessionStore.load()?.accountId?.let { accountId ->
                        storeCached(profileKey(accountId), imageBase64)
                    }
                    bumpVersion()
                }
            }

    /**
     * 换群头像（家人群组 id）：仅群主可换。[isGroupOwner]
     * 为 false 时不发请求、不写缓存，直接明示失败，绝不
     * 假成功；服务器回 403 同样明示只有群主可换。
     */
    suspend fun uploadGroupAvatar(
        groupId: String,
        imageBase64: String,
        isGroupOwner: Boolean,
    ): Result {
        if (!isGroupOwner) {
            return Result.Failed(
                L10n.t("只有群主可以换群头像，你不是群主，换不了"),
                notOwner = true,
            )
        }
        return postAvatar(
            "/groups/${encPath(groupId)}/avatar",
            imageBase64,
            accountOnly = false,
            groupAvatar = true,
        ).also { result ->
            if (result is Result.Success) {
                storeCached(groupKey(groupId), imageBase64)
                bumpVersion()
            }
        }
    }

    /** 取账号头像字节；没设置/旧服务器/失败返回 null（回退首字）。 */
    suspend fun profileAvatarBytes(accountId: String): ByteArray? =
        fetchAvatar(profileKey(accountId), "/profile/avatar/${encPath(accountId)}")

    /** 取群头像字节；没设置/旧服务器/失败返回 null（回退首字）。 */
    suspend fun groupAvatarBytes(groupId: String): ByteArray? =
        fetchAvatar(groupKey(groupId), "/groups/${encPath(groupId)}/avatar")

    private suspend fun postAvatar(
        path: String,
        imageBase64: String,
        accountOnly: Boolean,
        groupAvatar: Boolean = false,
    ): Result {
        val body = buildJsonObject { put("imageBase64", imageBase64) }
        val accountToken = sessionStore.load()?.token
        val first = runCatching {
            BillingHttp(
                ServerConfig.serverConfig { accountToken },
                okHttpClient,
            ).postJsonOrEmpty(path, body)
        }
        if (first.isSuccess) return Result.Success
        val error = first.exceptionOrNull()
        val httpCode = (error as? app.paralino.android.interop.billing
            .BillingApiException)?.httpCode
        if (!accountOnly && (httpCode == 401 || httpCode == 403)) {
            val deviceToken = when (
                val tokenResult = GroupClient(appContext).deviceToken()
            ) {
                is GroupResult.Success -> tokenResult.data
                is GroupResult.Failed -> null
            }
            var secondCode: Int? = null
            if (deviceToken != null) {
                val second = runCatching {
                    BillingHttp(
                        ServerConfig.serverConfig { deviceToken },
                        okHttpClient,
                    ).postJsonOrEmpty(path, body)
                }
                if (second.isSuccess) return Result.Success
                secondCode = (second.exceptionOrNull() as?
                    app.paralino.android.interop.billing
                        .BillingApiException)?.httpCode
            }
            if (groupAvatar && (httpCode == 403 || secondCode == 403)) {
                return Result.Failed(
                    L10n.t("只有群主可以换群头像，你不是群主，换不了"),
                    notOwner = true,
                )
            }
        }
        return Result.Failed(
            if (httpCode == 404) {
                L10n.t("服务器还不支持换头像（旧版本），头像先只存这台手机")
            } else {
                L10n.t("头像上传失败，请检查网络后重试")
            },
        )
    }

    private suspend fun fetchAvatar(
        cacheKey: String,
        path: String,
    ): ByteArray? {
        // 群头像可能只认设备令牌：账号令牌之外备一份设备
        // 令牌回退（令牌有进程缓存，列表多头像不重复注册）。
        val tokens = mutableListOf<String?>()
        tokens.add(sessionStore.load()?.token)
        if (cacheKey.startsWith("group_")) {
            val deviceToken = when (
                val tokenResult = GroupClient(appContext).deviceToken()
            ) {
                is GroupResult.Success -> tokenResult.data
                is GroupResult.Failed -> null
            }
            if (deviceToken != null) tokens.add(deviceToken)
        }
        tokens.add(null)
        return withContext(Dispatchers.IO) {
            // 内存缓存同样带 TTL（修复轮9）：过期先回旧图、
            // 后台刷新，不再进程活多久旧头像就显示多久。
            memoryCache[cacheKey]?.let { entry ->
                if (System.currentTimeMillis() - entry.storedAtMs <
                    CACHE_TTL_MS
                ) {
                    return@withContext entry.bytes
                }
                refreshInBackground(cacheKey, path, tokens)
                return@withContext entry.bytes
            }
            val file = cacheFile(cacheKey)
            val invalidatedAt = invalidatedAtMs[cacheKey] ?: 0L
            val fileBytes = runCatching {
                file.takeIf {
                    it.isFile && it.length() > 0 &&
                        it.lastModified() > invalidatedAt
                }?.readBytes()
            }.getOrNull()
            val fresh = fileBytes != null &&
                System.currentTimeMillis() - file.lastModified() < CACHE_TTL_MS
            if (fileBytes != null) {
                memoryCache[cacheKey] = CacheEntry(
                    fileBytes, file.lastModified(),
                )
                if (fresh) return@withContext fileBytes
                // 过期先回旧图，后台刷新下次显示（不阻塞列表）。
                refreshInBackground(cacheKey, path, tokens)
                return@withContext fileBytes
            }
            val fetched = fetchRemote(path, tokens)
            if (fetched != null) {
                memoryCache[cacheKey] =
                    CacheEntry(fetched, System.currentTimeMillis())
                runCatching {
                    file.parentFile?.mkdirs()
                    file.writeBytes(fetched)
                }
            }
            fetched
            }
    }

    private fun refreshInBackground(
        cacheKey: String,
        path: String,
        tokens: List<String?>,
    ) {
        // 同一头像只跑一个后台刷新，列表多行不重复拉。
        if (!refreshing.add(cacheKey)) return
        Thread {
            try {
                val fetched = fetchRemote(path, tokens)
                    ?: return@Thread
                memoryCache[cacheKey] =
                    CacheEntry(fetched, System.currentTimeMillis())
                runCatching {
                    val file = cacheFile(cacheKey)
                    file.parentFile?.mkdirs()
                    file.writeBytes(fetched)
                }
                bumpVersion()
            } finally {
                refreshing.remove(cacheKey)
            }
        }.apply { isDaemon = true }.start()
    }

    /** 拉远端头像并归一为图片字节；任何失败返回 null。 */
    private fun fetchRemote(
        path: String,
        tokens: List<String?>,
    ): ByteArray? {
        var raw: Triple<Int, ByteArray, String?>? = null
        for (token in tokens) {
            raw = rawGet(path, token) ?: raw
            val code = raw?.first
            if (code != null && code != 401 && code != 403) break
        }
        val accountToken = tokens.firstOrNull { !it.isNullOrBlank() }
        val (code, bytes, contentType) = raw ?: return null
        if (code !in 200..299 || bytes.isEmpty()) return null
        if (contentType?.startsWith("image/") == true ||
            isImageMagic(bytes)
        ) {
            return bytes
        }
        val obj = runCatching {
            Json.parseToJsonElement(bytes.toString(Charsets.UTF_8))
                as? JsonObject
        }.getOrNull() ?: return null
        val nested = (obj["avatar"] as? JsonObject) ?: obj
        val base64 = nested.stringOrNull("imageBase64")
            ?: nested.stringOrNull("avatarBase64")
            ?: nested.stringOrNull("dataUrl")
            ?: nested.stringOrNull("imageDataUrl")
        if (!base64.isNullOrBlank()) {
            val pure = base64.substringAfter("base64,", base64)
            return runCatching {
                Base64.decode(pure, Base64.DEFAULT)
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
        val url = nested.stringOrNull("avatarUrl")
            ?: nested.stringOrNull("url")
            ?: nested.stringOrNull("imageUrl")
            ?: return null
        val absolute = if (url.startsWith("http://") ||
            url.startsWith("https://")
        ) {
            url
        } else {
            ServerConfig.requireBaseUrl() + "/" + url.trimStart('/')
        }
        val second = rawGetAbsolute(absolute, accountToken) ?: return null
        return second.second.takeIf {
            second.first in 200..299 && isImageMagic(it)
        }
    }

    private fun rawGet(
        path: String,
        token: String?,
    ): Triple<Int, ByteArray, String?>? =
        rawGetAbsolute(ServerConfig.requireBaseUrl() + path, token)

    private fun rawGetAbsolute(
        url: String,
        token: String?,
    ): Triple<Int, ByteArray, String?>? = runCatching {
        val request = Request.Builder().url(url).apply {
            if (!token.isNullOrBlank()) {
                header("Authorization", "Bearer $token")
            }
        }.build()
        okHttpClient.newCall(request).execute().use { response ->
            Triple(
                response.code,
                response.body?.bytes() ?: ByteArray(0),
                response.header("Content-Type"),
            )
        }
    }.getOrNull()

    private fun storeCached(cacheKey: String, imageBase64: String) {
        val bytes = runCatching {
            Base64.decode(imageBase64, Base64.DEFAULT)
        }.getOrNull() ?: return
        memoryCache[cacheKey] =
            CacheEntry(bytes, System.currentTimeMillis())
        runCatching {
            val file = cacheFile(cacheKey)
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
    }

    private fun cacheFile(cacheKey: String): File =
        File(appContext.filesDir, "avatar-cache/$cacheKey.jpg")

    companion object {
        private const val CACHE_TTL_MS = 6L * 60 * 60 * 1000

        /** 内存缓存条目：字节 + 存入时刻，过期触发后台刷新。 */
        private class CacheEntry(
            val bytes: ByteArray,
            val storedAtMs: Long,
        )

        private val memoryCache =
            java.util.concurrent.ConcurrentHashMap<String, CacheEntry>()
        private val refreshing =
            java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        /**
         * 主动失效某头像缓存（内存清除、文件按时刻作废）：已知对方换了
         * 头像时调用，下次显示重新拉取；[version] 自增
         * 让已显示的列表立刻重拉。
         */
        fun invalidate(cacheKey: String) {
            memoryCache.remove(cacheKey)
            invalidatedAtMs[cacheKey] = System.currentTimeMillis()
            bumpVersion()
        }

        /** 主动失效时刻：早于它的文件缓存一律不读、重拉。 */
        private val invalidatedAtMs =
            java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val versionFlow = MutableStateFlow(0)

        /** 头像变更版本号：UI 收集后重拉，换头像全列表同步。 */
        val version: StateFlow<Int> = versionFlow

        private fun bumpVersion() {
            versionFlow.value += 1
        }

        fun profileKey(accountId: String): String =
            "profile_" + accountId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }

        fun groupKey(groupId: String): String =
            "group_" + groupId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }

        private fun encPath(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun isImageMagic(bytes: ByteArray): Boolean {
            if (bytes.size < 4) return false
            val jpeg = bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xD8.toByte()
            val png = bytes[0] == 0x89.toByte() &&
                bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte()
            val webp = bytes.size >= 12 &&
                bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" &&
                bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == "WEBP"
            val gif = bytes.copyOfRange(0, 3)
                .toString(Charsets.US_ASCII) == "GIF"
            return jpeg || png || webp || gif
        }
    }
}

/**
 * 选图压缩为头像 base64：居中裁方、长边 512、JPEG 逐步降质
 * 到 ≤240KB（头像不需要大图，省流量也防服务器拒收）。
 * 失败返回 null，调用方明示换一张。
 */
suspend fun imageUriToAvatarBase64(
    context: Context,
    uri: Uri,
): String? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        // EXIF 方向校正（修复轮9）：横拍照片的旋转/翻转
        // 只记在 EXIF 里，BitmapFactory 解出来是歪的，
        // 裁方前先按方向摆正，否则头像横躺/镜像。
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return@runCatching null
        }
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) {
            sample *= 2
        }
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(
                it, null,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        } ?: return@runCatching null
        val upright = applyExifOrientation(decoded, orientation)
        val side = minOf(upright.width, upright.height)
        val squared = Bitmap.createBitmap(
            upright,
            (upright.width - side) / 2,
            (upright.height - side) / 2,
            side, side,
        )
        val scaled = if (side > 512) {
            Bitmap.createScaledBitmap(squared, 512, 512, true)
        } else {
            squared
        }
        var quality = 85
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bytes = out.toByteArray()
            quality -= 15
        } while (bytes.size > 240 * 1024 && quality >= 30)
        if (bytes.size > 240 * 1024) return@runCatching null
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }.getOrNull()
}

/** 按 EXIF 方向摆正位图（含转置/横转置两种斜翻转）。 */
private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
            matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL ->
            matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        else -> return bitmap
    }
    return runCatching {
        Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true,
        )
    }.getOrDefault(bitmap)
}
