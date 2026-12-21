package app.paralino.android.interop.social

import app.paralino.android.utils.L10n

import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.billing.BillingServerConfig
import app.paralino.android.interop.billing.longOrNull
import app.paralino.android.interop.billing.normalizeEpochMs
import app.paralino.android.interop.billing.stringOrNull
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 社交 + IM 客户端（合同 SOCIAL_IM_CONTRACT.md，relay 并行实现）。
 *
 * 鉴权与好友/账号同一口径：账号令牌 Bearer，经
 * [BillingServerConfig.authTokenProvider] 现读（ServerConfig 工厂注入）。
 * JSON 请求共用 [BillingHttp]；DELETE 与图片/文件/语音二进制
 * 下载 BillingHttp 不支持，本类用同一 baseUrl + 令牌自发 OkHttp，
 * 不写死第二个地址。
 *
 * 解析容忍：字段别名、createdAt 毫秒/秒/ISO 字符串、cursor
 * 数字/字符串、repostOf id/对象、imageUrl 相对/绝对路径。
 * 令牌与正文不进日志（本文件不打日志）。
 */
class SocialClient(
    private val serverConfig: BillingServerConfig,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
) {
    private val http = BillingHttp(serverConfig, okHttpClient)
    private val rawClient = okHttpClient

    // ---------------- 朋友圈动态 ----------------

    suspend fun feed(
        cursor: String? = null,
        limit: Int = 30,
    ): SocialResult<SocialFeedPage> = runSocialRetry(L10n.t("动态加载失败，请稍后重试")) {
        val query = buildString {
            append("?limit=").append(limit)
            if (!cursor.isNullOrBlank()) append("&cursor=").append(enc(cursor))
        }
        val response = http.getJson("/social/feed$query")
        SocialFeedPage(
            posts = response.arrayOrNull("posts").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parsePost) },
            nextCursor = response.cursorOrNull("nextCursor"),
        )
    }

    suspend fun createPost(
        text: String,
        imageDataUrl: String? = null,
        imageDataUrls: List<String> = emptyList(),
        visibility: PostVisibility = PostVisibility.FRIENDS,
        replyTo: String? = null,
        pollOptions: List<String> = emptyList(),
        pollEndsAtMs: Long? = null,
    ): SocialResult<SocialPost> = runSocial(L10n.t("发布失败，请稍后重试")) {
        val response = http.postJson(
            "/social/posts",
            buildJsonObject {
                put("text", text)
                if (imageDataUrl != null) put("imageDataUrl", imageDataUrl)
                if (imageDataUrls.isNotEmpty()) {
                    put(
                        "imageDataUrls",
                        kotlinx.serialization.json.JsonArray(
                            imageDataUrls.take(9).map {
                                kotlinx.serialization.json.JsonPrimitive(it)
                            },
                        ),
                    )
                }
                put("visibility", visibility.wire)
                if (replyTo != null) put("replyTo", replyTo)
                if (pollOptions.size >= 2) {
                    put(
                        "poll",
                        buildJsonObject {
                            put(
                                "options",
                                kotlinx.serialization.json.JsonArray(
                                    pollOptions.take(6).map {
                                        kotlinx.serialization.json
                                            .JsonPrimitive(it)
                                    },
                                ),
                            )
                            if (pollEndsAtMs != null) {
                                put("endsAt", pollEndsAtMs)
                            }
                        },
                    )
                }
            },
        )
        parsePost(response.postObject())
            ?: throw SocialParseException(L10n.t("已发布，但服务器返回不完整，请刷新确认"))
    }

    suspend fun postDetail(postId: String): SocialResult<SocialPostDetail> =
        runSocialRetry(L10n.t("动态加载失败，请稍后重试")) {
            val response = http.getJson("/social/posts/${encPath(postId)}")
            val post = parsePost(response.postObject())
                ?: throw SocialParseException(L10n.t("这条动态不存在或已删除"))
            SocialPostDetail(
                post = post,
                comments = response.arrayOrNull("comments").orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(::parsePost) },
            )
        }

    /** 点赞/取消点赞，返回服务器确认后的计数与状态。 */
    suspend fun likePost(
        postId: String,
        like: Boolean,
    ): SocialResult<Pair<Int, Boolean>> = runSocialRetry(L10n.t("操作失败，请稍后重试")) {
        val response = http.postJson(
            "/social/posts/${encPath(postId)}/like",
            buildJsonObject { put("like", like) },
        )
        val count = response.longOrNull("likeCount")?.toInt()
            ?: throw SocialParseException(L10n.t("操作失败，请刷新后重试"))
        count to (response.booleanOrNull("liked") ?: like)
    }

    suspend fun repost(postId: String): SocialResult<SocialPost> =
        runSocial(L10n.t("转发失败，请稍后重试")) {
            val response = http.postJson(
                "/social/posts/${encPath(postId)}/repost",
                buildJsonObject {},
            )
            parsePost(response.postObject())
                ?: throw SocialParseException(L10n.t("已转发，但服务器返回不完整，请刷新确认"))
        }

    suspend fun deletePost(postId: String): SocialResult<Unit> =
        runSocial(L10n.t("删除失败，请稍后重试")) {
            rawRequest("/social/posts/${encPath(postId)}", method = "DELETE")
            Unit
        }

    suspend fun follow(
        accountId: String,
        follow: Boolean,
    ): SocialResult<Unit> = runSocialRetry(L10n.t("操作失败，请稍后重试")) {
        http.postJson(
            "/social/follow",
            buildJsonObject {
                put("accountId", accountId)
                put("follow", follow)
            },
        )
        Unit
    }

    /** 我关注的人（accountId 集合，动态/视频关注按钮状态用）。 */
    suspend fun following(): SocialResult<List<SocialUser>> =
        runSocialRetry(L10n.t("关注列表加载失败，请稍后重试")) {
            parseUsers(http.getJson("/social/following"), "following")
        }

    suspend fun followers(): SocialResult<List<SocialUser>> =
        runSocialRetry(L10n.t("粉丝列表加载失败，请稍后重试")) {
            parseUsers(http.getJson("/social/followers"), "followers")
        }

    suspend fun search(query: String): SocialResult<SocialSearchResult> =
        runSocialRetry(L10n.t("搜索失败，请稍后重试")) {
            val response = http.getJson("/social/search?q=${enc(query.trim())}")
            SocialSearchResult(
                users = parseUsers(response, "users"),
                posts = response.arrayOrNull("posts").orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(::parsePost) },
            )
        }

    // ---------------- 好友 1v1 ----------------

    suspend fun sendDm(
        toAccountId: String,
        text: String? = null,
        imageDataUrl: String? = null,
        fileName: String? = null,
        fileDataUrl: String? = null,
        voiceDataUrl: String? = null,
        voiceMs: Long? = null,
        sticker: String? = null,
        quoteId: String? = null,
        sharedPostId: String? = null,
        sharedVideoId: String? = null,
        e2eCiphertext: String? = null,
    ): SocialResult<DmMessage> = runSocial(L10n.t("发送失败，请稍后重试")) {
        val response = http.postJson(
            "/im/dm",
            buildJsonObject {
                put("toAccountId", toAccountId)
                if (e2eCiphertext != null) {
                    // 端到端加密：只发密文，绝不带明文 text。
                    put("e2e", true)
                    put("ciphertext", e2eCiphertext)
                    put("e2eAlg", "ECDH-P256+HKDF-SHA256+AES-256-GCM")
                } else if (!text.isNullOrBlank()) {
                    put("text", text)
                }
                if (imageDataUrl != null) put("imageDataUrl", imageDataUrl)
                if (fileName != null) put("fileName", fileName)
                if (fileDataUrl != null) put("fileDataUrl", fileDataUrl)
                if (voiceDataUrl != null) put("voiceDataUrl", voiceDataUrl)
                if (voiceMs != null) put("voiceMs", voiceMs)
                if (sticker != null) put("sticker", sticker)
                if (quoteId != null) put("quoteId", quoteId)
                if (sharedPostId != null) put("sharedPostId", sharedPostId)
                if (sharedVideoId != null) {
                    put("sharedVideoId", sharedVideoId)
                }
            },
        )
        parseDm(response.messageObject())
            ?: throw SocialParseException(L10n.t("已发送，但服务器返回不完整，请刷新确认"))
    }

    suspend fun dmHistory(
        peerAccountId: String,
        cursor: String? = null,
    ): SocialResult<DmPage> = runSocialRetry(L10n.t("消息加载失败，请稍后重试")) {
        val query = if (cursor.isNullOrBlank()) "" else "?cursor=${enc(cursor)}"
        val response = http.getJson("/im/dm/${encPath(peerAccountId)}$query")
        DmPage(
            messages = response.arrayOrNull("messages").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseDm) },
            nextCursor = response.cursorOrNull("nextCursor")
                ?: response.cursorOrNull("cursor"),
        )
    }

    suspend fun markDmRead(
        peerAccountId: String,
        upToId: String,
    ): SocialResult<Unit> = runSocialRetry(L10n.t("已读同步失败")) {
        http.postJson(
            "/im/dm/read",
            buildJsonObject {
                put("peerAccountId", peerAccountId)
                put("upToId", upToId)
            },
        )
        Unit
    }

    // ---------------- 频道 ----------------

    suspend fun createChannel(
        name: String,
        desc: String,
        isPublic: Boolean,
    ): SocialResult<SocialChannel> = runSocial(L10n.t("创建频道失败，请稍后重试")) {
        val response = http.postJson(
            "/im/channels",
            buildJsonObject {
                put("name", name)
                put("desc", desc)
                put("public", isPublic)
            },
        )
        parseChannel(response.channelObject())
            ?: throw SocialParseException(L10n.t("已创建，但服务器返回不完整，请刷新确认"))
    }

    /** mine=true 我的频道（创建+订阅），false 发现公开频道。 */
    suspend fun channels(mine: Boolean): SocialResult<List<SocialChannel>> =
        runSocialRetry(L10n.t("频道加载失败，请稍后重试")) {
            val query = if (mine) "?mine=1" else "?discover=1"
            val response = http.getJson("/im/channels$query")
            response.arrayOrNull("channels").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseChannel) }
        }

    suspend fun subscribeChannel(
        channelId: String,
        subscribe: Boolean,
    ): SocialResult<Unit> = runSocialRetry(L10n.t("操作失败，请稍后重试")) {
        http.postJson(
            "/im/channels/${encPath(channelId)}/subscribe",
            buildJsonObject { put("subscribe", subscribe) },
        )
        Unit
    }

    suspend fun channelPosts(
        channelId: String,
    ): SocialResult<ChannelPostsPage> = runSocialRetry(L10n.t("频道动态加载失败，请稍后重试")) {
        val response = http.getJson("/im/channels/${encPath(channelId)}/posts")
        ChannelPostsPage(
            channel = (response["channel"] as? JsonObject)
                ?.let(::parseChannel),
            posts = response.arrayOrNull("posts").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parsePost) },
            pinnedPost = (response["pinnedPost"] as? JsonObject)
                ?.let(::parsePost),
        )
    }

    suspend fun postToChannel(
        channelId: String,
        text: String,
        imageDataUrl: String? = null,
    ): SocialResult<SocialPost> = runSocial(L10n.t("发布失败，只有频道主和管理员能发帖")) {
        val response = http.postJson(
            "/im/channels/${encPath(channelId)}/posts",
            buildJsonObject {
                put("text", text)
                if (imageDataUrl != null) put("imageDataUrl", imageDataUrl)
            },
        )
        parsePost(response.postObject())
            ?: throw SocialParseException(L10n.t("已发布，但服务器返回不完整，请刷新确认"))
    }

    // ---------------- 短视频 ----------------

    /** [sort] recommend=服务器推荐排序（兴趣/热度/新鲜度），
     * latest=按时间。旧服务器不认 sort 时按原顺序返回。 */
    suspend fun videoFeed(
        cursor: String? = null,
        sort: String = "recommend",
    ): SocialResult<SocialVideoPage> = runSocialRetry(L10n.t("视频加载失败，请稍后重试")) {
        val query = buildString {
            append("?sort=").append(enc(sort))
            if (!cursor.isNullOrBlank()) {
                append("&cursor=").append(enc(cursor))
            }
        }
        val response = http.getJson("/social/videos/feed$query")
        SocialVideoPage(
            videos = response.arrayOrNull("videos").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseVideo) },
            nextCursor = response.cursorOrNull("nextCursor"),
        )
    }

    /**
     * 流式发布短视频（修复轮9）：[openStream] 每次调用返回
     * 一条从头读的新流（哈希一遍、分片/整包发送再一遍），
     * 内存里最多留一个分片（1MB）或一个编码块（48KB），
     * 禁止整包 readBytes / 整包 Base64 字符串。
     * >4MB 走分片接口；旧服务器无分片接口（404）或小视频
     * 走整包 JSON，但请求体在 writeTo 里边读边 Base64
     * 边写 socket，同样不整包进内存。
     * [totalSize] 未知传 -1，哈希遍顺带数出真实大小。
     */
    suspend fun publishVideo(
        caption: String,
        openStream: () -> InputStream?,
        totalSize: Long = -1L,
        mime: String = "video/mp4",
        visibility: VideoVisibility = VideoVisibility.PUBLIC,
        durationMs: Long? = null,
        coverDataUrl: String? = null,
        collectionId: String? = null,
        onProgress: (Float) -> Unit = {},
    ): SocialResult<SocialVideo> = runSocial(L10n.t("发布失败，请稍后重试")) {
        // 第一遍流式哈希 + 数大小（续传键与分片数都要用），
        // 同时把空文件/超 100MB 在上传前拦下明示。
        val (clientUploadKey, countedSize) = withContext(Dispatchers.IO) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            var total = 0L
            val input = openStream() ?: throw BillingApiException(
                httpCode = 0, serverCode = "video_unreadable",
                message = L10n.t("视频读不了：文件可能已被删除，重新选一个"),
            )
            input.use { stream ->
                val buf = ByteArray(STREAM_BUFFER_BYTES)
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    total += n
                    if (total > MAX_VIDEO_BYTES) {
                        throw BillingApiException(
                            httpCode = 413, serverCode = "video_too_large",
                            message = L10n.t(
                                "视频超过 100MB，剪短或压缩后再发",
                            ),
                        )
                    }
                    digest.update(buf, 0, n)
                }
            }
            if (total == 0L) {
                throw BillingApiException(
                    httpCode = 0, serverCode = "video_empty",
                    message = L10n.t("视频是空文件，换一个"),
                )
            }
            digest.digest().joinToString("") { "%02x".format(it) } to total
        }
        // 调用方报的大小（[totalSize]）只作参考：个别相册
        // 提供的大小不准，一律以实际流式数出的为准。
        if (countedSize > CHUNKED_UPLOAD_THRESHOLD) {
            val chunked = publishVideoChunked(
                caption, openStream, countedSize, clientUploadKey, mime,
                visibility, durationMs, coverDataUrl, collectionId,
                onProgress,
            )
            if (chunked != null) return@runSocial chunked
            // 服务器没有分片接口：落到下面流式整包发送。
        }
        publishVideoStreamingJson(
            caption, openStream, countedSize, mime, visibility,
            durationMs, coverDataUrl, collectionId, onProgress,
        )
    }

    /**
     * 整包 JSON 流式发送：writeTo 里边读文件边 Base64
     * （48KB 一块，长度是 3 的倍数，块间不产生填充）
     * 边写 socket；JSON 头尾用 buildJsonObject 生成后
     * 在 videoDataUrl 值中间插入流式编码段。
     */
    private suspend fun publishVideoStreamingJson(
        caption: String,
        openStream: () -> InputStream?,
        totalSize: Long,
        mime: String,
        visibility: VideoVisibility,
        durationMs: Long?,
        coverDataUrl: String?,
        collectionId: String?,
        onProgress: (Float) -> Unit,
    ): SocialVideo {
        val head = buildJsonObject {
            put("caption", caption)
            put("videoDataUrl", "data:$mime;base64,")
            put("visibility", visibility.wire)
            if (durationMs != null) put("durationMs", durationMs)
            if (coverDataUrl != null) put("coverDataUrl", coverDataUrl)
            if (collectionId != null) put("collectionId", collectionId)
        }.toString()
        // head 里 videoDataUrl 的值以 base64, 结尾后紧跟引号；
        // 在该引号前切开，前半 + 流式 base64 + 后半。
        val marker = "base64,\""
        val cut = head.indexOf(marker)
        check(cut >= 0) { "videoDataUrl marker missing" }
        val prefix = head.substring(0, cut + "base64,".length)
            .toByteArray(Charsets.UTF_8)
        val suffix = head.substring(cut + "base64,".length)
            .toByteArray(Charsets.UTF_8)
        val countingBody = object : okhttp3.RequestBody() {
            override fun contentType() =
                okhttp3.MediaType.Companion.run {
                    "application/json; charset=utf-8".toMediaTypeOrNull()
                }
            // 流式编码后长度可算：base64 每 3 字节变 4 字符。
            override fun contentLength(): Long =
                prefix.size + suffix.size +
                    ((totalSize + 2) / 3) * 4
            override fun writeTo(sink: okio.BufferedSink) {
                sink.write(prefix)
                val input = openStream()
                    ?: throw IOException("video stream reopen failed")
                var sent = 0L
                input.use { stream ->
                    val buf = ByteArray(BASE64_CHUNK_BYTES)
                    while (true) {
                        var filled = 0
                        while (filled < buf.size) {
                            val n = stream.read(
                                buf, filled, buf.size - filled,
                            )
                            if (n < 0) break
                            filled += n
                        }
                        if (filled == 0) break
                        sink.writeUtf8(
                            android.util.Base64.encodeToString(
                                buf, 0, filled,
                                android.util.Base64.NO_WRAP,
                            ),
                        )
                        sent += filled
                        if (totalSize > 0) {
                            onProgress(
                                (sent.toFloat() / totalSize)
                                    .coerceIn(0f, 1f),
                            )
                        }
                        if (filled < buf.size) break
                    }
                }
                sink.write(suffix)
            }
        }
        val client = rawClient.newBuilder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(10, java.util.concurrent.TimeUnit.MINUTES)
            .readTimeout(10, java.util.concurrent.TimeUnit.MINUTES)
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder()
            .url(serverConfig.baseUrl.trimEnd('/') + "/social/videos")
            .post(countingBody)
            .apply {
                serverConfig.authTokenProvider()?.let {
                    header("Authorization", "Bearer $it")
                }
            }
            .build()
        val response = withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute()
            } catch (e: java.net.SocketTimeoutException) {
                throw BillingApiException(
                    httpCode = 0, serverCode = "network_error",
                    message = L10n.t("上传超时：网络太慢，换个网络或剪短视频再发"),
                )
            } catch (e: IOException) {
                throw BillingApiException(
                    httpCode = 0, serverCode = "network_error",
                    message = L10n.t("上传中断：网络连接失败，检查网络后重试"),
                )
            }
        }
        return response.use { resp ->
            val text = resp.body.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    val obj = kotlinx.serialization.json.Json
                        .parseToJsonElement(text) as? JsonObject
                    (obj?.get("message") as? JsonPrimitive)?.content
                        ?: (obj?.get("error") as? JsonPrimitive)?.content
                }.getOrNull()
                throw BillingApiException(
                    httpCode = resp.code,
                    serverCode = if (resp.code == 413) {
                        "video_too_large"
                    } else {
                        "http_${resp.code}"
                    },
                    message = when {
                        resp.code == 413 -> L10n.t(
                            "视频超过服务器上限。服务器可能还是旧版（30MB），" +
                                "请先更新服务器，或换 30MB 以内的视频再发",
                        )
                        !msg.isNullOrBlank() -> msg
                        else -> L10n.t("发布失败，请稍后重试")
                    },
                )
            }
            val obj = kotlinx.serialization.json.Json
                .parseToJsonElement(text) as? JsonObject
                ?: throw SocialParseException(
                    L10n.t("已发布，但服务器返回不完整，请刷新确认"),
                )
            parseVideo(obj.videoObject())
                ?: throw SocialParseException(
                    L10n.t("已发布，但服务器返回不完整，请刷新确认"),
                )
        }
    }

    /**
     * 分片上传发布（修复轮8 续传 + 轮9 流式）：POST
     * /uploads/init 带 clientUploadKey=文件 SHA-256（调用方
     * 已流式算好），同一文件重发命中同一上传会话；init 后
     * GET /uploads/:id/status 查已收分片索引并跳过，断网/
     * 杀进程后只补缺片。文件顺序流式读一遍，每片只在内存
     * 留 1MB 缓冲（重试复用同一缓冲，不重读文件）。
     * 返回 null 仅表示服务器没有分片接口（404），调用方
     * 回退流式整包；其它失败抛 BillingApiException 明示。
     */
    private suspend fun publishVideoChunked(
        caption: String,
        openStream: () -> InputStream?,
        totalSize: Long,
        clientUploadKey: String,
        mime: String,
        visibility: VideoVisibility,
        durationMs: Long?,
        coverDataUrl: String?,
        collectionId: String?,
        onProgress: (Float) -> Unit,
    ): SocialVideo? {
        val chunkSize = 1024 * 1024
        val init = try {
            http.postJson(
                "/uploads/init",
                buildJsonObject {
                    put("kind", "video")
                    put("totalSize", totalSize)
                    put("chunkSize", chunkSize)
                    put("mime", mime)
                    put("clientUploadKey", clientUploadKey)
                },
            )
        } catch (error: BillingApiException) {
            if (error.httpCode == 404) return null
            throw error
        }
        val upload = init["upload"] as? JsonObject ?: init
        val uploadId = upload.stringOrNull("uploadId")
            ?: upload.idOrNull()
            ?: throw SocialParseException(
                L10n.t("服务器没给上传编号，请重试"),
            )
        val totalChunks =
            ((totalSize + chunkSize - 1) / chunkSize).toInt()
        fun receivedOf(obj: JsonObject): Set<Int> =
            listOf("received", "receivedChunks", "chunks")
                .flatMap { key -> obj.arrayOrNull(key).orEmpty() }
                .mapNotNull {
                    (it as? JsonPrimitive)?.content?.toIntOrNull()
                }
                .filter { it in 0 until totalChunks }
                .toSet()
        var received = receivedOf(upload) + receivedOf(init)
        runCatching {
            http.getJson("/uploads/${encPath(uploadId)}/status")
        }.getOrNull()?.let { status ->
            val statusUpload = status["upload"] as? JsonObject
            received = received + receivedOf(status) +
                (statusUpload?.let { receivedOf(it) } ?: emptySet())
        }
        var doneChunks = received.size
        onProgress(doneChunks.toFloat() / totalChunks * 0.95f)
        // 顺序流式读一遍：已收分片读过跳过发送，未收分片
        // 用当前 1MB 缓冲发送+重试，全程不整包进内存。
        withContext(Dispatchers.IO) {
            val input = openStream() ?: throw BillingApiException(
                httpCode = 0, serverCode = "video_unreadable",
                message = L10n.t("视频读不了：文件可能已被删除，重新选一个"),
            )
            input.use { stream ->
                val buf = ByteArray(chunkSize)
                for (index in 0 until totalChunks) {
                    var filled = 0
                    while (filled < chunkSize) {
                        val n = stream.read(buf, filled, chunkSize - filled)
                        if (n < 0) break
                        filled += n
                    }
                    if (filled == 0) break
                    if (index in received) continue
                    var lastError: Exception? = null
                    var sent = false
                    for (attempt in 0..2) {
                        try {
                            putChunk(uploadId, index, buf, filled)
                            sent = true
                            break
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            lastError = error
                            if (attempt < 2) delay(800L * (attempt + 1))
                        }
                    }
                    if (!sent) {
                        throw BillingApiException(
                            httpCode = 0,
                            serverCode = "chunk_upload_failed",
                            message = L10n.t(
                                "视频上传中断（网络不稳），再点一次发布会接着传",
                            ),
                        ).also { it.initCause(lastError) }
                    }
                    doneChunks += 1
                    onProgress(
                        doneChunks.toFloat() / totalChunks * 0.95f,
                    )
                }
            }
        }
        val completed = http.postJson(
            "/uploads/$uploadId/complete",
            buildJsonObject {},
        )
        val fileId = completed.stringOrNull("fileId")
            ?: (completed["upload"] as? JsonObject)
                ?.stringOrNull("fileId")
            ?: throw SocialParseException(
                L10n.t("视频传完了但服务器没确认，请刷新看看发出去没有"),
            )
        val response = http.postJson(
            "/social/videos",
            buildJsonObject {
                put("caption", caption)
                put("videoFileId", fileId)
                put("visibility", visibility.wire)
                if (durationMs != null) put("durationMs", durationMs)
                if (coverDataUrl != null) put("coverDataUrl", coverDataUrl)
                if (collectionId != null) put("collectionId", collectionId)
            },
        )
        onProgress(1f)
        return parseVideo(response.videoObject())
            ?: throw SocialParseException(
                L10n.t("已发布，但服务器返回不完整，请刷新确认"),
            )
    }

    private suspend fun putChunk(
        uploadId: String,
        index: Int,
        buffer: ByteArray,
        length: Int,
    ) {
        val body = okhttp3.RequestBody.create(
            okhttp3.MediaType.Companion.run {
                "application/octet-stream".toMediaTypeOrNull()
            },
            buffer, 0, length,
        )
        val client = rawClient.newBuilder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(3, java.util.concurrent.TimeUnit.MINUTES)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder()
            .url(
                serverConfig.baseUrl.trimEnd('/') +
                    "/uploads/$uploadId/chunks/$index",
            )
            .put(body)
            .apply {
                serverConfig.authTokenProvider()?.let {
                    header("Authorization", "Bearer $it")
                }
            }
            .build()
        withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw BillingApiException(
                        httpCode = resp.code,
                        serverCode = "http_${resp.code}",
                        message = L10n.t("视频分片上传失败，请重试"),
                    )
                }
            }
        }
    }

    /** 作者修改已发布短视频的可见范围（公开/好友/仅自己/隐藏）。 */
    suspend fun setVideoVisibility(
        videoId: String,
        visibility: VideoVisibility,
    ): SocialResult<SocialVideo> = runSocial(
        L10n.t("可见范围修改失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/social/videos/${encPath(videoId)}/visibility",
            buildJsonObject { put("visibility", visibility.wire) },
        )
        parseVideo(response.videoObject())
            ?: throw SocialParseException(
                L10n.t("已修改，但服务器返回不完整，请刷新确认"),
            )
    }

    suspend fun likeVideo(
        videoId: String,
        like: Boolean,
    ): SocialResult<Pair<Int, Boolean>> = runSocialRetry(L10n.t("操作失败，请稍后重试")) {
        val response = http.postJson(
            "/social/videos/${encPath(videoId)}/like",
            buildJsonObject { put("like", like) },
        )
        val count = response.longOrNull("likeCount")?.toInt() ?: -1
        count to (response.booleanOrNull("liked") ?: like)
    }

    suspend fun videoComments(
        videoId: String,
    ): SocialResult<List<VideoComment>> = runSocialRetry(L10n.t("评论加载失败，请稍后重试")) {
        val response = http.getJson("/social/videos/${encPath(videoId)}/comments")
        val array = response.arrayOrNull("comments")
            ?: response.arrayOrNull("posts")
        array.orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseVideoComment) }
    }

    suspend fun commentVideo(
        videoId: String,
        text: String,
    ): SocialResult<VideoComment> = runSocial(L10n.t("评论失败，请稍后重试")) {
        val response = http.postJson(
            "/social/videos/${encPath(videoId)}/comments",
            buildJsonObject { put("text", text) },
        )
        val obj = (response["comment"] as? JsonObject)
            ?: (response["post"] as? JsonObject)
            ?: response
        parseVideoComment(obj)
            ?: throw SocialParseException(L10n.t("已评论，但服务器返回不完整，请刷新确认"))
    }


    // ---------------- 第2轮：置顶/举报/备注/撤回/个人页 ----------------

    suspend fun pinPost(
        postId: String,
        pin: Boolean,
    ): SocialResult<SocialPost> =
        runSocialRetry(L10n.t("操作失败，请稍后重试")) {
            val response = http.postJson(
                "/social/posts/${encPath(postId)}/pin",
                buildJsonObject { put("pin", pin) },
            )
            parsePost(response.postObject())
                ?: throw SocialParseException(L10n.t("操作失败，请刷新后重试"))
        }

    /** 某人的动态（个人页，置顶在前）。 */
    suspend fun userPosts(
        accountId: String,
    ): SocialResult<List<SocialPost>> =
        runSocialRetry(L10n.t("动态加载失败，请稍后重试")) {
            val response = http.getJson(
                "/social/users/${encPath(accountId)}/posts?limit=50",
            )
            response.arrayOrNull("posts").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parsePost) }
        }

    /** 举报动态/视频/频道/用户，reason 见服务器枚举。 */
    suspend fun report(
        targetType: String,
        targetId: String,
        reason: String,
    ): SocialResult<String> = runSocial(L10n.t("举报失败，请稍后重试")) {
        val response = http.postJson(
            "/social/report",
            buildJsonObject {
                put("targetType", targetType)
                put("targetId", targetId)
                put("reason", reason)
            },
        )
        response.stringOrNull("message")
            ?: L10n.t("举报已提交，我们会尽快核实处理")
    }

    /** 设置/清除好友备注（空字符串=清除，服务器同步）。 */
    suspend fun setRemark(
        accountId: String,
        remark: String,
    ): SocialResult<Unit> =
        runSocialRetry(L10n.t("备注保存失败，请稍后重试")) {
            http.postJson(
                "/social/remark",
                buildJsonObject {
                    put("accountId", accountId)
                    put("remark", remark)
                },
            )
            Unit
        }

    suspend fun remarks(): SocialResult<Map<String, String>> =
        runSocialRetry(L10n.t("备注加载失败")) {
            val response = http.getJson("/social/remarks")
            response.arrayOrNull("remarks").orEmpty()
                .mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val id = obj.stringOrNull("accountId")
                        ?: return@mapNotNull null
                    val remark = obj.stringOrNull("remark")
                        ?: return@mapNotNull null
                    id to remark
                }.toMap()
        }

    /** 撤回自己发的消息（2 分钟内，服务器删内容）。 */
    suspend fun recallDm(messageId: String): SocialResult<DmMessage> =
        runSocialRetry(L10n.t("撤回失败，请稍后重试")) {
            val response = http.postJson(
                "/im/dm/recall",
                buildJsonObject { put("messageId", messageId) },
            )
            parseDm(response.messageObject())
                ?: throw SocialParseException(L10n.t("撤回失败，请刷新后重试"))
        }

    // ---------------- 第3轮：删本地/会话偏好/作品墙/热门 ----------------

    /** 删除自己这边的消息（对方还在），一次 ≤50 条。 */
    suspend fun deleteDmMessages(
        messageIds: List<String>,
    ): SocialResult<Int> = runSocialRetry(
        L10n.t("删除失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/im/dm/delete",
            buildJsonObject {
                put(
                    "messageIds",
                    kotlinx.serialization.json.JsonArray(
                        messageIds.take(50).map {
                            kotlinx.serialization.json.JsonPrimitive(it)
                        },
                    ),
                )
            },
        )
        response.longOrNull("deleted")?.toInt() ?: messageIds.size
    }

    suspend fun convPrefs(): SocialResult<List<ConvPref>> =
        runSocialRetry(L10n.t("会话设置加载失败")) {
            http.getJson("/im/conversations/prefs")
                .arrayOrNull("prefs").orEmpty()
                .mapNotNull { element ->
                    val obj = element as? JsonObject
                        ?: return@mapNotNull null
                    val peer = obj.stringOrNull("peerAccountId")
                        ?: return@mapNotNull null
                    ConvPref(
                        peerAccountId = peer,
                        muted = obj.booleanOrNull("muted") ?: false,
                        hidden = obj.booleanOrNull("hidden") ?: false,
                    )
                }
        }

    /** 免打扰开关 / 删除会话（hide=true 清空自己这边历史并隐藏）。 */
    suspend fun setConvPref(
        peerAccountId: String,
        muted: Boolean? = null,
        hide: Boolean? = null,
    ): SocialResult<ConvPref> = runSocialRetry(
        L10n.t("操作失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/im/conversations/pref",
            buildJsonObject {
                put("peerAccountId", peerAccountId)
                if (muted != null) put("muted", muted)
                if (hide != null) put("hide", hide)
            },
        )
        val obj = (response["pref"] as? JsonObject) ?: response
        ConvPref(
            peerAccountId = obj.stringOrNull("peerAccountId")
                ?: peerAccountId,
            muted = obj.booleanOrNull("muted") ?: (muted ?: false),
            hidden = obj.booleanOrNull("hidden") ?: (hide ?: false),
        )
    }

    /** 个人主页作品墙：某人的短视频。 */
    suspend fun userVideos(
        accountId: String,
    ): SocialResult<List<SocialVideo>> =
        runSocialRetry(L10n.t("视频加载失败，请稍后重试")) {
            http.getJson(
                "/social/users/${encPath(accountId)}/videos?limit=50",
            ).arrayOrNull("videos").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseVideo) }
        }

    /** 热门话题榜（按你能看到的动态/视频统计）。 */
    suspend fun hotTopics(): SocialResult<List<HotTopic>> =
        runSocialRetry(L10n.t("热门话题加载失败")) {
            http.getJson("/social/hot?limit=20")
                .arrayOrNull("topics").orEmpty()
                .mapNotNull { element ->
                    val obj = element as? JsonObject
                        ?: return@mapNotNull null
                    val tag = obj.stringOrNull("tag")
                        ?: return@mapNotNull null
                    HotTopic(
                        tag = tag,
                        count = obj.longOrNull("count")?.toInt() ?: 0,
                    )
                }
        }


    // ---------------- 第4轮：合集/频道管理/投票/表情收藏/
    // 好友分组/定时发送 ----------------

    suspend fun votePost(
        postId: String,
        optionIndex: Int,
    ): SocialResult<SocialPost> = runSocialRetry(
        L10n.t("投票失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/social/posts/${encPath(postId)}/vote",
            buildJsonObject { put("optionIndex", optionIndex) },
        )
        parsePost(response.postObject())
            ?: throw SocialParseException(L10n.t("投票失败，请刷新后重试"))
    }

    suspend fun videoCollections(
        ownerId: String? = null,
    ): SocialResult<List<VideoCollection>> = runSocialRetry(
        L10n.t("合集加载失败，请稍后重试"),
    ) {
        val query = if (ownerId.isNullOrBlank()) {
            ""
        } else {
            "?ownerId=${enc(ownerId)}"
        }
        http.getJson("/social/video-collections$query")
            .arrayOrNull("collections").orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(::parseCollection) }
    }

    suspend fun createVideoCollection(
        title: String,
        videoId: String? = null,
    ): SocialResult<VideoCollection> = runSocial(
        L10n.t("创建合集失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/social/video-collections",
            buildJsonObject {
                put("title", title)
                if (videoId != null) put("videoId", videoId)
            },
        )
        parseCollection(response["collection"] as? JsonObject)
            ?: throw SocialParseException(L10n.t("已创建，但服务器返回不完整，请刷新确认"))
    }

    suspend fun videoCollection(
        collectionId: String,
    ): SocialResult<VideoCollection> = runSocialRetry(
        L10n.t("合集加载失败，请稍后重试"),
    ) {
        val response = http.getJson(
            "/social/video-collections/${encPath(collectionId)}",
        )
        parseCollection(response["collection"] as? JsonObject)
            ?: throw SocialParseException(L10n.t("这个合集不存在或已删除"))
    }

    suspend fun setCollectionVideo(
        collectionId: String,
        videoId: String,
        add: Boolean,
    ): SocialResult<VideoCollection> = runSocialRetry(
        L10n.t("操作失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/social/video-collections/${encPath(collectionId)}/videos",
            buildJsonObject {
                put("videoId", videoId)
                put("add", add)
            },
        )
        parseCollection(response["collection"] as? JsonObject)
            ?: throw SocialParseException(L10n.t("操作失败，请刷新后重试"))
    }

    suspend fun deleteVideoCollection(
        collectionId: String,
    ): SocialResult<Unit> = runSocialRetry(
        L10n.t("删除失败，请稍后重试"),
    ) {
        http.postJson(
            "/social/video-collections/${encPath(collectionId)}/delete",
            buildJsonObject {},
        )
        Unit
    }

    private fun parseCollection(obj: JsonObject?): VideoCollection? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        return VideoCollection(
            id = id,
            ownerId = obj.stringOrNull("ownerId") ?: "",
            ownerName = obj.stringOrNull("ownerName") ?: "",
            title = obj.stringOrNull("title") ?: L10n.t("视频合集"),
            desc = obj.stringOrNull("desc") ?: "",
            videoCount = obj.longOrNull("videoCount")?.toInt() ?: 0,
            coverUrl = obj.stringOrNull("coverUrl"),
            mine = obj.booleanOrNull("mine") ?: false,
            videos = obj.arrayOrNull("videos").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseVideo) },
        )
    }

    /** 频道成员名单（只有频道主/管理员能拉）。 */
    suspend fun channelMembers(
        channelId: String,
    ): SocialResult<List<ChannelMember>> = runSocialRetry(
        L10n.t("成员名单加载失败"),
    ) {
        http.getJson("/im/channels/${encPath(channelId)}/members")
            .arrayOrNull("members").orEmpty()
            .mapNotNull { element ->
                val obj = element as? JsonObject
                    ?: return@mapNotNull null
                val accountId = obj.stringOrNull("accountId")
                    ?: return@mapNotNull null
                ChannelMember(
                    accountId = accountId,
                    name = obj.stringOrNull("name") ?: L10n.t("家人"),
                    role = obj.stringOrNull("role") ?: "member",
                    muted = obj.booleanOrNull("muted") ?: false,
                )
            }
    }

    /** 设/取消频道管理员（只有频道主能设，对方要先订阅）。 */
    suspend fun setChannelAdmin(
        channelId: String,
        accountId: String,
        admin: Boolean,
    ): SocialResult<SocialChannel?> = runSocialRetry(
        L10n.t("操作失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/im/channels/${encPath(channelId)}/admin",
            buildJsonObject {
                put("accountId", accountId)
                put("admin", admin)
            },
        )
        (response["channel"] as? JsonObject)?.let(::parseChannel)
    }

    /** 频道禁言/解除禁言（频道主/管理员；管理员不能禁言管理员）。 */
    suspend fun setChannelMute(
        channelId: String,
        accountId: String,
        muted: Boolean,
    ): SocialResult<SocialChannel?> = runSocialRetry(
        L10n.t("操作失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/im/channels/${encPath(channelId)}/mute",
            buildJsonObject {
                put("accountId", accountId)
                put("muted", muted)
            },
        )
        (response["channel"] as? JsonObject)?.let(::parseChannel)
    }

    /** 置顶/取消置顶频道消息（一个频道同时只置顶一条）。 */
    suspend fun pinChannelPost(
        channelId: String,
        postId: String,
        pin: Boolean,
    ): SocialResult<ChannelPostsPage> = runSocialRetry(
        L10n.t("操作失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/im/channels/${encPath(channelId)}/posts/" +
                "${encPath(postId)}/pin",
            buildJsonObject { put("pin", pin) },
        )
        ChannelPostsPage(
            channel = (response["channel"] as? JsonObject)
                ?.let(::parseChannel),
            posts = listOfNotNull(
                (response["post"] as? JsonObject)?.let(::parsePost),
            ),
            pinnedPost = (response["pinnedPost"] as? JsonObject)
                ?.let(::parsePost),
        )
    }

    /** 我收藏的表情（服务器同步，换手机还在）。 */
    suspend fun stickerFavorites(): SocialResult<List<String>> =
        runSocialRetry(L10n.t("表情收藏加载失败")) {
            http.getJson("/im/stickers/favorites")
                .stringList("stickers")
        }

    /** 收藏/取消收藏一个表情（也可以自己打字做自定义表情）。 */
    suspend fun setStickerFavorite(
        sticker: String,
        favorite: Boolean,
    ): SocialResult<List<String>> = runSocialRetry(
        L10n.t("操作失败，请稍后重试"),
    ) {
        http.postJson(
            "/im/stickers/favorite",
            buildJsonObject {
                put("sticker", sticker)
                put("favorite", favorite)
            },
        ).stringList("stickers")
    }

    suspend fun friendGroups(): SocialResult<List<FriendGroup>> =
        runSocialRetry(L10n.t("好友分组加载失败")) {
            http.getJson("/friend/groups")
                .arrayOrNull("groups").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseFriendGroup) }
        }

    suspend fun createFriendGroup(
        name: String,
    ): SocialResult<FriendGroup> = runSocial(
        L10n.t("创建分组失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/friend/groups",
            buildJsonObject { put("name", name) },
        )
        parseFriendGroup(response["group"] as? JsonObject)
            ?: throw SocialParseException(L10n.t("已创建，但服务器返回不完整，请刷新确认"))
    }

    suspend fun setFriendGroupMember(
        groupId: String,
        accountId: String,
        add: Boolean,
    ): SocialResult<FriendGroup> = runSocialRetry(
        L10n.t("操作失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/friend/groups/${encPath(groupId)}/members",
            buildJsonObject {
                put("accountId", accountId)
                put("add", add)
            },
        )
        parseFriendGroup(response["group"] as? JsonObject)
            ?: throw SocialParseException(L10n.t("操作失败，请刷新后重试"))
    }

    suspend fun deleteFriendGroup(
        groupId: String,
    ): SocialResult<Unit> = runSocialRetry(
        L10n.t("删除失败，请稍后重试"),
    ) {
        http.postJson(
            "/friend/groups/${encPath(groupId)}/delete",
            buildJsonObject {},
        )
        Unit
    }

    private fun parseFriendGroup(obj: JsonObject?): FriendGroup? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        return FriendGroup(
            id = id,
            name = obj.stringOrNull("name") ?: L10n.t("分组"),
            memberIds = obj.stringList("memberIds"),
        )
    }

    /** 定时发送一条私信（到点服务器自动发，可取消）。 */
    suspend fun scheduleDm(
        toAccountId: String,
        text: String,
        sendAtMs: Long,
    ): SocialResult<ScheduledDm> = runSocial(
        L10n.t("定时发送设置失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/im/dm/schedule",
            buildJsonObject {
                put("toAccountId", toAccountId)
                put("text", text)
                put("sendAt", sendAtMs)
            },
        )
        parseScheduled(response["scheduled"] as? JsonObject)
            ?: throw SocialParseException(L10n.t("已设置，但服务器返回不完整，请刷新确认"))
    }

    suspend fun scheduledDms(
        peerAccountId: String? = null,
    ): SocialResult<List<ScheduledDm>> = runSocialRetry(
        L10n.t("定时消息加载失败"),
    ) {
        val query = if (peerAccountId.isNullOrBlank()) {
            ""
        } else {
            "?peerAccountId=${enc(peerAccountId)}"
        }
        http.getJson("/im/dm/scheduled$query")
            .arrayOrNull("scheduled").orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(::parseScheduled) }
    }

    suspend fun cancelScheduledDm(
        scheduledId: String,
    ): SocialResult<Unit> = runSocialRetry(
        L10n.t("取消失败，请稍后重试"),
    ) {
        http.postJson(
            "/im/dm/scheduled/${encPath(scheduledId)}/cancel",
            buildJsonObject {},
        )
        Unit
    }

    private fun parseScheduled(obj: JsonObject?): ScheduledDm? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        return ScheduledDm(
            id = id,
            toAccountId = obj.stringOrNull("to") ?: "",
            text = obj.stringOrNull("text"),
            sticker = obj.stringOrNull("sticker"),
            sendAtMs = obj.timeMsOrNull("sendAt") ?: 0L,
            status = obj.stringOrNull("status") ?: "pending",
        )
    }


    // ---------------- 第5轮：草稿/背景图/消息搜索/导出 ----------------

    suspend fun saveDraft(
        text: String,
        visibility: PostVisibility = PostVisibility.FRIENDS,
        publishAtMs: Long? = null,
        draftId: String? = null,
    ): SocialResult<SocialDraft> = runSocial(
        L10n.t("草稿保存失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/social/drafts",
            buildJsonObject {
                if (draftId != null) put("id", draftId)
                put("text", text)
                put("visibility", visibility.wire)
                if (publishAtMs != null) put("publishAt", publishAtMs)
            },
        )
        parseDraft(response["draft"] as? JsonObject)
            ?: throw SocialParseException(L10n.t("已保存，但服务器返回不完整，请刷新确认"))
    }

    suspend fun drafts(): SocialResult<List<SocialDraft>> =
        runSocialRetry(L10n.t("草稿箱加载失败")) {
            http.getJson("/social/drafts").arrayOrNull("drafts").orEmpty()
                .mapNotNull { (it as? JsonObject)?.let(::parseDraft) }
        }

    suspend fun deleteDraft(draftId: String): SocialResult<Unit> =
        runSocialRetry(L10n.t("删除失败，请稍后重试")) {
            http.postJson(
                "/social/drafts/${encPath(draftId)}/delete",
                buildJsonObject {},
            )
            Unit
        }

    suspend fun publishDraft(draftId: String): SocialResult<SocialDraft> =
        runSocial(L10n.t("发布失败，请稍后重试")) {
            val response = http.postJson(
                "/social/drafts/${encPath(draftId)}/publish",
                buildJsonObject {},
            )
            parseDraft(response["draft"] as? JsonObject)
                ?: throw SocialParseException(L10n.t("已发布，但服务器返回不完整，请刷新确认"))
        }

    private fun parseDraft(obj: JsonObject?): SocialDraft? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        return SocialDraft(
            id = id,
            text = obj.stringOrNull("text") ?: "",
            visibility = PostVisibility.fromWire(obj.stringOrNull("visibility")),
            publishAtMs = obj.timeMsOrNull("publishAt"),
            status = obj.stringOrNull("status") ?: "draft",
            postId = obj.stringOrNull("postId"),
            updatedAtMs = obj.timeMsOrNull("updatedAt"),
        )
    }

    suspend fun setProfileCover(
        imageDataUrl: String?,
    ): SocialResult<String?> = runSocial(
        L10n.t("背景图保存失败，请稍后重试"),
    ) {
        val response = http.postJson(
            "/social/profile/cover",
            buildJsonObject {
                if (imageDataUrl == null) {
                    put("clear", true)
                } else {
                    put("imageDataUrl", imageDataUrl)
                }
            },
        )
        response.stringOrNull("coverUrl")
    }

    suspend fun userProfile(
        accountId: String,
    ): SocialResult<SocialProfileInfo> = runSocialRetry(
        L10n.t("个人主页加载失败"),
    ) {
        val response = http.getJson(
            "/social/users/${encPath(accountId)}/profile",
        )
        val userObj = response["user"] as? JsonObject
        SocialProfileInfo(
            user = SocialUser(
                accountId = userObj?.stringOrNull("accountId") ?: accountId,
                nickname = userObj?.stringOrNull("nickname")
                    ?: L10n.t("家人"),
                masked = userObj?.stringOrNull("masked"),
                remark = userObj?.stringOrNull("remark"),
                coverUrl = response.stringOrNull("coverUrl"),
            ),
            coverUrl = response.stringOrNull("coverUrl"),
            postCount = response.longOrNull("postCount")?.toInt() ?: 0,
            videoCount = response.longOrNull("videoCount")?.toInt() ?: 0,
            followerCount = response.longOrNull("followerCount")?.toInt() ?: 0,
            followingCount = response.longOrNull("followingCount")?.toInt() ?: 0,
        )
    }

    suspend fun searchDm(
        query: String,
        peerAccountId: String? = null,
    ): SocialResult<List<DmSearchHit>> = runSocialRetry(
        L10n.t("消息搜索失败，请稍后重试"),
    ) {
        val peerQuery = if (peerAccountId.isNullOrBlank()) {
            ""
        } else {
            "&peerAccountId=${enc(peerAccountId)}"
        }
        http.getJson("/im/dm/search?q=${enc(query)}$peerQuery")
            .arrayOrNull("messages").orEmpty()
            .mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val message = parseDm(obj) ?: return@mapNotNull null
                DmSearchHit(
                    message = message,
                    peerAccountId = obj.stringOrNull("peerAccountId") ?: "",
                    peerName = obj.stringOrNull("peerName")
                        ?: L10n.t("家人"),
                )
            }
    }

    /** 导出我的社交数据（JSON 文本，存到手机文件里）。 */
    suspend fun exportSocial(): SocialResult<String> = runSocialRetry(
        L10n.t("数据导出失败，请稍后重试"),
    ) {
        val response = http.getJson("/social/export")
        (response["export"] as? JsonObject)?.toString()
            ?: response.toString()
    }

    // ---------------- 直播（WebRTC 一对多，轮询信令） ----------------
    //
    // 合同（relay 侧需实现，客户端已按此对接；未实现时
    // 接口 404，客户端明示「服务器还没开通直播」不假装）：
    // POST /social/live/start {title} -> {room:{roomId,title,
    //   hostAccountId,hostName,viewerCount,startedAt}}
    // GET  /social/live/list -> {rooms:[room,...]}
    // POST /social/live/{roomId}/join|leave|end|heartbeat -> {}
    // POST /social/live/{roomId}/signal {toAccountId?,type,payload}
    //   type: offer/answer/ice/chat；payload 为 JSON 字符串
    // GET  /social/live/{roomId}/signals?since=<seq> ->
    //   {signals:[{seq,fromAccountId,fromName,toAccountId,type,
    //   payload}], nextSeq, viewerCount, ended}
    // 服务器按登录账号填 fromAccountId，只投递 toAccountId
    // 为空（广播）或等于接收者的信令；join/leave 由服务器
    // 生成广播信令（type=join/leave，from=进出者）。

    private fun liveResultMessage(result: SocialResult<*>): String? =
        (result as? SocialResult.Failed)?.message?.let { message ->
            if (message == L10n.t("内容不存在或已删除")) {
                L10n.t("服务器还没开通直播信令，开不了播/看不了直播（不是你手机的问题）")
            } else {
                message
            }
        }

    private fun <T> SocialResult<T>.mapLiveError(): SocialResult<T> =
        when (this) {
            is SocialResult.Success -> this
            is SocialResult.Failed ->
                SocialResult.Failed(liveResultMessage(this) ?: message)
        }

    suspend fun liveStart(title: String): SocialResult<LiveRoom> =
        runSocial(L10n.t("开播失败，请稍后重试")) {
            val response = http.postJson(
                "/social/live/start",
                buildJsonObject { put("title", title) },
            )
            parseLiveRoom(response["room"] as? JsonObject ?: response)
                ?: throw SocialParseException(
                    L10n.t("已开播，但服务器返回不完整，请刷新确认"),
                )
        }.mapLiveError()

    suspend fun liveList(): SocialResult<List<LiveRoom>> =
        runSocialRetry(L10n.t("直播列表加载失败")) {
            http.getJson("/social/live/list")
                .arrayOrNull("rooms").orEmpty()
                .mapNotNull { parseLiveRoom(it as? JsonObject) }
        }.mapLiveError()

    suspend fun liveJoin(roomId: String): SocialResult<Unit> =
        runSocial(L10n.t("进入直播间失败")) {
            http.postJson(
                "/social/live/${encPath(roomId)}/join",
                buildJsonObject {},
            )
            Unit
        }.mapLiveError()

    suspend fun liveLeave(roomId: String): SocialResult<Unit> =
        runSocial(L10n.t("退出直播间失败")) {
            http.postJson(
                "/social/live/${encPath(roomId)}/leave",
                buildJsonObject {},
            )
            Unit
        }

    suspend fun liveEnd(roomId: String): SocialResult<Unit> =
        runSocial(L10n.t("结束直播失败")) {
            http.postJson(
                "/social/live/${encPath(roomId)}/end",
                buildJsonObject {},
            )
            Unit
        }

    suspend fun liveHeartbeat(roomId: String): SocialResult<Unit> =
        runSocial(L10n.t("直播心跳失败")) {
            http.postJson(
                "/social/live/${encPath(roomId)}/heartbeat",
                buildJsonObject {},
            )
            Unit
        }

    suspend fun liveSignal(
        roomId: String,
        toAccountId: String?,
        type: String,
        payload: String,
    ): SocialResult<Unit> = runSocial(L10n.t("直播信令发送失败")) {
        http.postJson(
            "/social/live/${encPath(roomId)}/signal",
            buildJsonObject {
                if (!toAccountId.isNullOrBlank()) {
                    put("toAccountId", toAccountId)
                }
                put("type", type)
                put("payload", payload)
            },
        )
        Unit
    }.mapLiveError()

    suspend fun liveSignals(
        roomId: String,
        sinceSeq: Long,
    ): SocialResult<LiveSignalPage> =
        runSocialRetry(L10n.t("直播信令拉取失败")) {
            val response = http.getJson(
                "/social/live/${encPath(roomId)}/signals" +
                    "?since=$sinceSeq",
            )
            val signals = response.arrayOrNull("signals").orEmpty()
                .mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val type = obj.stringOrNull("type")
                        ?: return@mapNotNull null
                    LiveSignal(
                        seq = obj.longOrNull("seq") ?: 0L,
                        fromAccountId = obj.stringOrNull("fromAccountId")
                            ?: obj.stringOrNull("from") ?: "",
                        fromName = obj.stringOrNull("fromName") ?: "",
                        toAccountId = obj.stringOrNull("toAccountId")
                            ?: obj.stringOrNull("to"),
                        type = type,
                        payload = obj.stringOrNull("payload") ?: "",
                    )
                }
            LiveSignalPage(
                signals = signals,
                nextSeq = response.longOrNull("nextSeq")
                    ?: signals.maxOfOrNull { it.seq } ?: sinceSeq,
                viewerCount = response.longOrNull("viewerCount")
                    ?.toInt(),
                ended = (response["ended"] as? JsonPrimitive)
                    ?.content?.toBooleanStrictOrNull() ?: false,
            )
        }.mapLiveError()

    private fun parseLiveRoom(obj: JsonObject?): LiveRoom? {
        if (obj == null) return null
        val roomId = obj.stringOrNull("roomId") ?: obj.idOrNull()
            ?: return null
        return LiveRoom(
            roomId = roomId,
            title = obj.stringOrNull("title") ?: L10n.t("直播"),
            hostAccountId = obj.stringOrNull("hostAccountId")
                ?: obj.stringOrNull("hostId") ?: "",
            hostName = obj.stringOrNull("hostName") ?: L10n.t("主播"),
            viewerCount = obj.longOrNull("viewerCount")?.toInt() ?: 0,
            startedAtMs = obj.timeMsOrNull("startedAt"),
            coverUrl = obj.stringOrNull("coverUrl"),
        )
    }


    // ---------------- @我的通知 ----------------

    /**
     * @我的通知分页（修复轮9 约定：GET /social/mentions
     * ?cursor=&limit=，回 {mentions, unreadCount,
     * nextCursor}；每条可带 deepLink 深链）。
     */
    suspend fun mentions(
        cursor: String? = null,
        unreadOnly: Boolean = false,
        limit: Int = 20,
    ): SocialResult<SocialMentionPage> = runSocialRetry(
        L10n.t("通知加载失败，请稍后重试"),
    ) {
        val query = buildString {
            append("?limit=").append(limit.coerceIn(1, 100))
            if (unreadOnly) append("&unread=1")
            if (!cursor.isNullOrBlank()) {
                append("&cursor=").append(enc(cursor))
            }
        }
        val response = http.getJson("/social/mentions$query")
        SocialMentionPage(
            mentions = response.arrayOrNull("mentions").orEmpty()
                .mapNotNull { element ->
                    val obj = element as? JsonObject
                        ?: return@mapNotNull null
                    val id = obj.idOrNull() ?: return@mapNotNull null
                    SocialMention(
                        id = id,
                        kind = obj.stringOrNull("kind") ?: "",
                        targetId = obj.stringOrNull("targetId"),
                        channelId = obj.stringOrNull("channelId"),
                        deepLink = obj.stringOrNull("deepLink")
                            ?: obj.stringOrNull("deeplink")
                            ?: obj.stringOrNull("link"),
                        fromAccountId = obj.stringOrNull("fromAccountId")
                            ?: "",
                        fromName = obj.stringOrNull("fromName") ?: "",
                        snippet = obj.stringOrNull("snippet") ?: "",
                        read = obj.booleanOrNull("read") ?: false,
                        createdAtMs = obj.timeMsOrNull("createdAt"),
                    )
                },
            unreadCount = response.longOrNull("unreadCount")?.toInt() ?: 0,
            nextCursor = response.cursorOrNull("nextCursor")
                ?: response.cursorOrNull("cursor"),
        )
    }

    /**
     * 单条通知已读（修复轮9 约定：POST
     * /social/mentions/:id/read）。旧服务器没这个接口
     * （404/405）时回退旧的批量接口只传这一条，
     * 行为等价，不假装新接口已生效。
     */
    suspend fun markMentionRead(
        id: String,
    ): SocialResult<Unit> = try {
        http.postJson(
            "/social/mentions/${encPath(id)}/read",
            buildJsonObject { },
        )
        SocialResult.Success(Unit)
    } catch (error: BillingApiException) {
        if (error.httpCode == 404 || error.httpCode == 405) {
            markMentionsRead(listOf(id))
        } else {
            SocialResult.Failed(
                mapError(error, L10n.t("通知状态同步失败")),
            )
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        SocialResult.Failed(L10n.t("通知状态同步失败"))
    }

    /** 标记通知已读；[ids] 为空 = 全部已读。 */
    suspend fun markMentionsRead(
        ids: List<String> = emptyList(),
    ): SocialResult<Unit> = runSocialRetry(L10n.t("通知状态同步失败")) {
        http.postJson(
            "/social/mentions/read",
            buildJsonObject {
                if (ids.isNotEmpty()) {
                    put(
                        "ids",
                        JsonArray(ids.map { JsonPrimitive(it) }),
                    )
                }
            },
        )
        Unit
    }

    // ---------------- 二进制（图片/文件/语音，带鉴权） ----------------

    /**
     * 下载受鉴权保护的二进制（动态图、聊天图/文件/语音）。
     * [urlOrPath] 可为服务器回的相对路径或绝对地址；失败返回 null。
     */
    suspend fun fetchBytes(urlOrPath: String): ByteArray? =
        withContext(Dispatchers.IO) {
            // 弱网重试一次（图片/封面/语音都是只读下载，安全）。
            var result: ByteArray? = null
            for (attempt in 0..1) {
                result = runCatching {
                    val request = authedRequest(resolveUrl(urlOrPath)).build()
                    rawClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) null
                        else response.body?.bytes()
                    }
                }.getOrNull()
                if (result != null) break
                if (attempt == 0) delay(700L)
            }
            result
        }

    /** 绝对播放地址（VideoView 带 Authorization 头打开）。 */
    fun absoluteUrl(urlOrPath: String): String = resolveUrl(urlOrPath)

    /**
     * 图片缩略图请求参数（大修复A-7，客户端配合）：
     * 给本站图片地址追加 ?w=<宽>&h=<高>&fit=cover，
     * 服务器支持时只回缩略图省流量；不支持时忽略参数回原图，
     * 客户端再采样解码兜底（见 SocialRemoteImage）。
     * 外站绝对地址不加参数（对方服务器不认、还可能失效签名）。
     */
    fun thumbnailUrl(
        urlOrPath: String,
        width: Int,
        height: Int? = null,
    ): String {
        if (width <= 0) return urlOrPath
        val isOurs = !urlOrPath.startsWith("http://") &&
            !urlOrPath.startsWith("https://") ||
            urlOrPath.startsWith(serverConfig.normalizedBaseUrl)
        if (!isOurs) return urlOrPath
        if (urlOrPath.contains("w=") || urlOrPath.contains("thumb=")) {
            return urlOrPath
        }
        val sep = if (urlOrPath.contains('?')) "&" else "?"
        return buildString {
            append(urlOrPath).append(sep)
                .append("w=").append(width)
            if (height != null && height > 0) {
                append("&h=").append(height)
            }
            append("&fit=cover")
        }
    }

    /** 中继基地址（TURN 配置拉取用）。 */
    fun relayBaseUrl(): String = serverConfig.normalizedBaseUrl

    /** 当前账号令牌（VideoView 请求头用，不落盘不打日志）。 */
    fun authToken(): String? =
        serverConfig.authTokenProvider()?.takeIf { it.isNotBlank() }

    private fun resolveUrl(urlOrPath: String): String = when {
        urlOrPath.startsWith("http://") || urlOrPath.startsWith("https://") ->
            urlOrPath
        urlOrPath.startsWith("/") -> serverConfig.normalizedBaseUrl + urlOrPath
        else -> serverConfig.normalizedBaseUrl + "/" + urlOrPath
    }

    private fun authedRequest(url: String): Request.Builder {
        val builder = Request.Builder().url(url)
        authToken()?.let { builder.header("Authorization", "Bearer $it") }
        return builder
    }

    /** DELETE 等 BillingHttp 不支持的方法；非 2xx 抛 BillingApiException。 */
    private suspend fun rawRequest(path: String, method: String) {
        val request = authedRequest(serverConfig.normalizedBaseUrl + path)
            .method(method, null)
            .build()
        suspendCancellableCoroutine { continuation ->
            val call = rawClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            BillingApiException(
                                httpCode = -1,
                                serverCode = "network_error",
                                message = L10n.t("网络连接失败，请检查网络后重试"),
                                cause = error,
                            ),
                        )
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!continuation.isActive) return
                        if (resp.isSuccessful) {
                            continuation.resume(Unit)
                        } else {
                            continuation.resumeWithException(
                                BillingApiException(
                                    httpCode = resp.code,
                                    serverCode = null,
                                    message = L10n.t("请求失败，请稍后重试"),
                                ),
                            )
                        }
                    }
                }
            })
        }
    }

    // ---------------- 解析 ----------------

    private fun parsePost(obj: JsonObject?): SocialPost? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        val repostRaw = obj["repostOf"]
        val repostPost = (repostRaw as? JsonObject)?.let(::parsePost)
        return SocialPost(
            id = id,
            authorId = obj.stringOrNull("authorId")
                ?: obj.stringOrNull("authorAccountId") ?: "",
            authorName = obj.stringOrNull("authorName")
                ?: obj.stringOrNull("nickname")
                ?: L10n.t("家人"),
            text = obj.stringOrNull("text") ?: "",
            imageUrl = obj.stringOrNull("imageUrl"),
            imageUrls = obj.stringList("imageUrls").ifEmpty {
                listOfNotNull(obj.stringOrNull("imageUrl"))
            },
            visibility = PostVisibility.fromWire(obj.stringOrNull("visibility")),
            likeCount = obj.longOrNull("likeCount")?.toInt() ?: 0,
            liked = obj.booleanOrNull("liked") ?: false,
            commentCount = obj.longOrNull("commentCount")?.toInt() ?: 0,
            repostCount = obj.longOrNull("repostCount")?.toInt() ?: 0,
            repostOfId = repostPost?.id
                ?: (repostRaw as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() },
            repostOfPost = repostPost,
            replyTo = obj.stringOrNull("replyTo"),
            hashtags = obj.stringList("hashtags"),
            mentions = obj.stringList("mentions"),
            pinned = obj.booleanOrNull("pinned") ?: false,
            poll = (obj["poll"] as? JsonObject)?.let { pollObj ->
                val options = pollObj.arrayOrNull("options").orEmpty()
                    .mapNotNull { element ->
                        val opt = element as? JsonObject
                            ?: return@mapNotNull null
                        val text = opt.stringOrNull("text")
                            ?: return@mapNotNull null
                        PollOption(
                            text = text,
                            count = opt.longOrNull("count")?.toInt() ?: 0,
                        )
                    }
                if (options.size < 2) {
                    null
                } else {
                    SocialPoll(
                        options = options,
                        totalVotes = pollObj.longOrNull("totalVotes")
                            ?.toInt() ?: options.sumOf { it.count },
                        myVote = pollObj.longOrNull("myVote")?.toInt(),
                        endsAtMs = pollObj.timeMsOrNull("endsAt"),
                        closed = pollObj.booleanOrNull("closed") ?: false,
                    )
                }
            },
            createdAtMs = obj.timeMsOrNull("createdAt"),
        )
    }

    private fun parseDm(obj: JsonObject?): DmMessage? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        return DmMessage(
            id = id,
            fromAccountId = obj.stringOrNull("from")
                ?: obj.stringOrNull("fromAccountId") ?: "",
            toAccountId = obj.stringOrNull("to")
                ?: obj.stringOrNull("toAccountId") ?: "",
            text = obj.stringOrNull("text"),
            imageUrl = obj.stringOrNull("imageUrl"),
            fileName = obj.stringOrNull("fileName"),
            fileUrl = obj.stringOrNull("fileUrl"),
            fileSize = obj.longOrNull("fileSize"),
            fileMime = obj.stringOrNull("fileMime"),
            transcriptStatus = obj.stringOrNull("transcriptStatus"),
            voiceUrl = obj.stringOrNull("voiceUrl"),
            voiceMs = obj.longOrNull("voiceMs"),
            sticker = obj.stringOrNull("sticker"),
            quote = (obj["quote"] as? JsonObject)?.let { q ->
                q.idOrNull()?.let { quoteId ->
                    DmQuote(
                        id = quoteId,
                        fromAccountId = q.stringOrNull("from"),
                        text = q.stringOrNull("text"),
                        recalled = q.booleanOrNull("recalled") ?: false,
                        hasMedia = q.booleanOrNull("hasMedia") ?: false,
                    )
                }
            },
            shared = (obj["shared"] as? JsonObject)?.let { sh ->
                val sid = sh.idOrNull() ?: return@let null
                DmSharedCard(
                    type = sh.stringOrNull("type") ?: "post",
                    id = sid,
                    available = sh.booleanOrNull("available") ?: true,
                    authorName = sh.stringOrNull("authorName"),
                    text = sh.stringOrNull("text"),
                    imageUrl = sh.stringOrNull("imageUrl"),
                    coverUrl = sh.stringOrNull("coverUrl"),
                )
            },
            recalled = obj.booleanOrNull("recalled") ?: false,
            e2e = obj.booleanOrNull("e2e") ?: false,
            ciphertext = obj.stringOrNull("ciphertext"),
            readAtMs = obj.timeMsOrNull("readAt"),
            createdAtMs = obj.timeMsOrNull("createdAt"),
        )
    }

    private fun parseChannel(obj: JsonObject?): SocialChannel? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        return SocialChannel(
            id = id,
            name = obj.stringOrNull("name") ?: L10n.t("频道"),
            desc = obj.stringOrNull("desc")
                ?: obj.stringOrNull("description") ?: "",
            isPublic = obj.booleanOrNull("public")
                ?: obj.booleanOrNull("isPublic") ?: true,
            ownerId = obj.stringOrNull("ownerId")
                ?: obj.stringOrNull("creatorId")
                ?: obj.stringOrNull("ownerAccountId"),
            ownerName = obj.stringOrNull("ownerName")
                ?: obj.stringOrNull("creatorName"),
            subscribed = obj.booleanOrNull("subscribed")
                ?: obj.booleanOrNull("isSubscribed")
                ?: obj.booleanOrNull("member") ?: false,
            subscriberCount = obj.longOrNull("subscriberCount")?.toInt()
                ?: obj.longOrNull("memberCount")?.toInt(),
            createdAtMs = obj.timeMsOrNull("createdAt"),
            myRole = obj.stringOrNull("myRole") ?: "none",
            admins = obj.arrayOrNull("admins").orEmpty()
                .mapNotNull { element ->
                    val admin = element as? JsonObject
                        ?: return@mapNotNull null
                    val adminId = admin.stringOrNull("accountId")
                        ?: return@mapNotNull null
                    SocialUser(
                        accountId = adminId,
                        nickname = admin.stringOrNull("name")
                            ?: L10n.t("家人"),
                    )
                },
            mutedMe = obj.booleanOrNull("mutedMe") ?: false,
            canPost = obj.booleanOrNull("canPost") ?: false,
            pinnedPostId = obj.stringOrNull("pinnedPostId"),
        )
    }


    /** 转码播放地址：优先不高於 720 的最高档（省流量又清楚），
     * 没有转码档时回 null，播放处用原片 videoUrl。 */
    private fun parsePlaybackUrl(obj: JsonObject): String? {
        val playback = obj["playback"] as? JsonObject ?: return null
        val renditions = playback.arrayOrNull("renditions").orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { r ->
                val url = r.stringOrNull("url") ?: return@mapNotNull null
                (r.longOrNull("height")?.toInt() ?: 0) to url
            }
        if (renditions.isEmpty()) return null
        val atMost720 = renditions.filter { it.first in 1..720 }
        return (atMost720.maxByOrNull { it.first }
            ?: renditions.minByOrNull { it.first })?.second
    }

    private fun parseVideo(obj: JsonObject?): SocialVideo? {
        if (obj == null) return null
        val id = obj.idOrNull() ?: return null
        return SocialVideo(
            id = id,
            authorId = obj.stringOrNull("authorId")
                ?: obj.stringOrNull("authorAccountId") ?: "",
            authorName = obj.stringOrNull("authorName")
                ?: obj.stringOrNull("nickname") ?: L10n.t("家人"),
            caption = obj.stringOrNull("caption")
                ?: obj.stringOrNull("text") ?: "",
            videoUrl = obj.stringOrNull("videoUrl")
                ?: obj.stringOrNull("fileUrl")
                ?: "/social/videos/file/$id",
            visibility = VideoVisibility.fromWire(obj.stringOrNull("visibility")),
            likeCount = obj.longOrNull("likeCount")?.toInt() ?: 0,
            liked = obj.booleanOrNull("liked") ?: false,
            commentCount = obj.longOrNull("commentCount")?.toInt() ?: 0,
            coverUrl = obj.stringOrNull("coverUrl"),
            playbackUrl = parsePlaybackUrl(obj),
            transcodeStatus = obj.stringOrNull("transcodeStatus"),
            durationMs = obj.longOrNull("durationMs"),
            sizeBytes = obj.longOrNull("sizeBytes"),
            createdAtMs = obj.timeMsOrNull("createdAt"),
        )
    }

    private fun parseVideoComment(obj: JsonObject): VideoComment? {
        val id = obj.idOrNull() ?: return null
        return VideoComment(
            id = id,
            authorId = obj.stringOrNull("authorId") ?: "",
            authorName = obj.stringOrNull("authorName")
                ?: obj.stringOrNull("nickname") ?: L10n.t("家人"),
            text = obj.stringOrNull("text") ?: "",
            createdAtMs = obj.timeMsOrNull("createdAt"),
        )
    }

    private fun parseUsers(
        response: JsonObject,
        primaryKey: String,
    ): List<SocialUser> {
        val array = response.arrayOrNull(primaryKey)
            ?: response.arrayOrNull("users")
            ?: response.arrayOrNull("list")
            ?: return emptyList()
        return array.mapNotNull { element ->
            when (element) {
                is JsonObject -> {
                    val accountId = element.stringOrNull("accountId")
                        ?: element.idOrNull() ?: return@mapNotNull null
                    SocialUser(
                        accountId = accountId,
                        nickname = element.stringOrNull("nickname")
                            ?: element.stringOrNull("authorName")
                            ?: element.stringOrNull("displayName")
                            ?: element.stringOrNull("masked")
                            ?: L10n.t("家人"),
                        remark = element.stringOrNull("remark"),
                        masked = element.stringOrNull("masked")
                            ?: element.stringOrNull("emailMasked")
                            ?: element.stringOrNull("phoneTail")
                                ?.let { L10n.tp(L10n.t("手机号尾号 "), it) },
                    )
                }
                is JsonPrimitive -> element.content.takeIf { it.isNotBlank() }
                    ?.let { SocialUser(accountId = it, nickname = L10n.t("家人")) }
                else -> null
            }
        }
    }

    private fun JsonObject.postObject(): JsonObject? =
        (this["post"] as? JsonObject) ?: this

    private fun JsonObject.messageObject(): JsonObject? =
        (this["message"] as? JsonObject) ?: this

    private fun JsonObject.channelObject(): JsonObject? =
        (this["channel"] as? JsonObject) ?: this

    private fun JsonObject.videoObject(): JsonObject? =
        (this["video"] as? JsonObject) ?: this

    private class SocialParseException(message: String) : Exception(message)

    /**
     * 弱网重试：只用于只读/幂等请求（GET、点赞、关注、置顶、
     * 备注、已读、撤回）。断网或 502/503/504 时退避重试 2 次
     * （约 0.8s、1.6s + 抖动）；业务错误（4xx/限流）不重试，
     * 避免重复发布。发送/发布类不走这里，防重复内容。
     */
    private suspend fun <T> runSocialRetry(
        fallback: String,
        block: suspend () -> T,
    ): SocialResult<T> {
        var lastError: BillingApiException? = null
        for (attempt in 0..2) {
            try {
                return SocialResult.Success(block())
            } catch (error: CancellationException) {
                throw error
            } catch (error: SocialParseException) {
                return SocialResult.Failed(error.message ?: fallback)
            } catch (error: BillingApiException) {
                lastError = error
                val retryable = error.serverCode == "network_error"
                    || error.httpCode in setOf(502, 503, 504)
                if (!retryable || attempt == 2) break
                delay((800L shl attempt) + (0..300).random())
            }
        }
        return SocialResult.Failed(
            lastError?.let { mapError(it, fallback) } ?: fallback,
        )
    }

    private suspend fun <T> runSocial(
        fallback: String,
        block: suspend () -> T,
    ): SocialResult<T> = try {
        SocialResult.Success(block())
    } catch (error: SocialParseException) {
        SocialResult.Failed(error.message ?: fallback)
    } catch (error: BillingApiException) {
        SocialResult.Failed(mapError(error, fallback))
    }

    private fun mapError(error: BillingApiException, fallback: String): String =
        when {
            error.isRateLimited -> error.rateLimitMessage()
            error.httpCode == 401 -> L10n.t("登录状态已失效，请重新登录后重试")
            error.serverCode == "network_error" ->
                L10n.t("网络连接失败，请检查网络后重试")
            error.httpCode == 403 ->
                error.userMessage.takeIf { it.isNotBlank() }
                    ?: L10n.t("没有权限这样做（可能不是好友，或不是频道主）")
            error.httpCode == 404 -> L10n.t("内容不存在或已删除")
            error.httpCode == 413 -> error.userMessage.takeIf { it.isNotBlank() } ?: L10n.t("文件太大，换个小一点的再试")
            error.serverCode in setOf(
                "sensitive_word", "account_banned", "video_daily_limit",
                "video_too_long", "pin_limit", "recall_window_expired",
                "cannot_report_self", "share_not_visible",
                "too_many_images",
            ) -> error.userMessage.takeIf { it.isNotBlank() } ?: fallback
            else -> error.userMessage.takeIf { it.isNotBlank() } ?: fallback
        }

    private fun enc(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun encPath(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}

private fun JsonObject.arrayOrNull(name: String): JsonArray? =
    this[name] as? JsonArray

private fun JsonObject.booleanOrNull(name: String): Boolean? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    return primitive.content.toBooleanStrictOrNull()
}

/** id 容忍数字/字符串两种回法。 */
private fun JsonObject.idOrNull(): String? {
    val primitive = this["id"] as? JsonPrimitive ?: return null
    return primitive.content.takeIf { it.isNotBlank() && it != "null" }
}

private fun JsonObject.cursorOrNull(name: String): String? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    return primitive.content.takeIf { it.isNotBlank() && it != "null" }
}

private fun JsonObject.stringList(name: String): List<String> =
    (this[name] as? JsonArray).orEmpty().mapNotNull { element ->
        (element as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }

/** 时间容忍 epoch 毫秒/秒数字与 ISO 字符串。 */
private fun JsonObject.timeMsOrNull(name: String): Long? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    primitive.content.toLongOrNull()?.let { return normalizeEpochMs(it) }
    return runCatching { Instant.parse(primitive.content).toEpochMilli() }
        .getOrNull()
}

/** 超过此大小的视频走分片上传（4MB）。 */
private const val CHUNKED_UPLOAD_THRESHOLD = 4 * 1024 * 1024
private const val MAX_VIDEO_BYTES = 100L * 1024 * 1024
private const val STREAM_BUFFER_BYTES = 64 * 1024
/** 48KB 是 3 的倍数：分块 Base64 块间无填充，可直接拼接。 */
private const val BASE64_CHUNK_BYTES = 48 * 1024
