package app.paralino.android.interop.album

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import app.paralino.android.interop.masking.MaskSource
import app.paralino.android.interop.masking.MaskingGate
import app.paralino.android.interop.masking.MaskingSettings
import kotlinx.serialization.Serializable

/**
 * 相册索引条目。只包含元数据与缩略图引用，不包含原图数据。
 * 索引本身也属于隐私信息，只能在 ALBUM_READ 授权会话内、
 * 经端到端加密通道发送（加密由上层注入，见 AlbumTransfer 的 InteropCipher）。
 */
@Serializable
data class AlbumIndexEntry(
    /**
     * 带类型前缀的 id（"img:<MediaStoreId>" / "vid:<MediaStoreId>"）：
     * 图片与视频的 MediaStore id 空间重叠，不加前缀缩略图/原图
     * 会串台。旧版纯数字 id 仍可解析（按图片处理）。
     */
    val id: String,
    val name: String,
    /** 拍摄时间 epoch 毫秒；未知为 0。 */
    val takenAt: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    /** 本机 MediaStore content Uri 字符串；对方只能凭 id 请求，不能直接访问。 */
    val thumbnailRef: String,
    /** "image" 或 "video"（大修复A-6 相册含视频）；旧版索引缺省图片。 */
    val mediaType: String = "image",
    /** 视频时长毫秒；图片为 0。 */
    val durationMs: Long = 0,
    /** MIME 类型，如 video/mp4；未知为空。 */
    val mimeType: String = "",
) {
    val isVideo: Boolean get() = mediaType == "video"
}

enum class AlbumPermissionState {
    /** API 33+ READ_MEDIA_IMAGES 已授权，可读全部图片。 */
    FULL,

    /** API 34+ 部分授权（READ_MEDIA_VISUAL_USER_SELECTED），只能读用户选中的图片。 */
    PARTIAL,

    /** 无权限：应优先走 Photo Picker 让用户选图，而不是强求全量权限。 */
    NONE,
}

/**
 * 相册访问管理（被查看方一侧）。
 *
 * 原则：只传对方授权范围内的照片。
 * - 首选 Photo Picker（PickVisualMedia）：无需任何存储权限，用户选哪张就共享哪张，
 *   这是最符合「授权范围」的路径，Android 13+ 系统内置、旧版本经 activity 库回退。
 * - 全量/部分媒体权限仅在用户明确选择「共享整个相册」时才申请：
 *   API 33+ READ_MEDIA_IMAGES；API 34+ 另有 READ_MEDIA_VISUAL_USER_SELECTED（部分授权）；
 *   API 32 及以下 READ_EXTERNAL_STORAGE（现有 Manifest 已用 tools:node="remove" 移除，
 *   骨架阶段不要为互通功能重新加回，旧版本一律走 Photo Picker）。
 * - 索引查询与缩略图生成都在本机完成，结果经加密通道发出。
 */
class AlbumAccessManager(private val context: Context) {

    fun permissionState(): AlbumPermissionState {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // API 33+：图片+视频两项都给才是全量；只给一项
            // 按部分授权处理（能读给的那类，另一类索引为空，
            // 不当无权限把整个相册堵死）。
            val images = isGranted(Manifest.permission.READ_MEDIA_IMAGES)
            val videos = isGranted(Manifest.permission.READ_MEDIA_VIDEO)
            if (images && videos) return AlbumPermissionState.FULL
            if (images || videos) return AlbumPermissionState.PARTIAL
            if (Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                isGranted(
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                )
            ) {
                return AlbumPermissionState.PARTIAL
            }
            return AlbumPermissionState.NONE
        }
        // API 29-32：不申请 READ_EXTERNAL_STORAGE，走 Photo Picker。
        return AlbumPermissionState.NONE
    }

    /** 申请全量相册权限时要请求的权限列表（仅 API 33+；其余版本返回空，走 Picker）。 */
    fun permissionsToRequest(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // 图片+视频一起申请；已授予的不重复申请。
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
            ).filterNot { isGranted(it) }.toTypedArray()
        } else {
            emptyArray()
        }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        /**
         * Photo Picker 多选契约。用法：
         * ```
         * val picker = registerForActivityResult(
         *     AlbumAccessManager.pickMultipleImagesContract(maxItems = 50)
         * ) { uris -> /* uris 即用户授权共享的照片范围 */ }
         * picker.launch(AlbumAccessManager.pickImagesRequest())
         * ```
         * 选中 Uri 的读权限由系统授予本应用；不要把 Uri 本身发给对方，
         * 应在本机读取后经加密通道传输。
         */
        fun pickMultipleImagesContract(maxItems: Int = 50) =
            ActivityResultContracts.PickMultipleVisualMedia(maxItems.coerceAtLeast(1))

        fun pickSingleImageContract() = ActivityResultContracts.PickVisualMedia()

        fun pickImagesRequest(): PickVisualMediaRequest =
            PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageAndVideo,
            )

        /** 图片+视频多选请求（与 pickImagesRequest 同口径，含视频）。 */
        fun pickMediaRequest(): PickVisualMediaRequest =
            pickImagesRequest()
    }

    /**
     * 查询相册索引（最近 [limit] 张）。无 FULL/PARTIAL 权限时返回空列表，
     * 不尝试绕过。PARTIAL 时系统只返回用户选中的照片，天然符合授权范围。
     */
    fun queryIndex(limit: Int = 200): List<AlbumIndexEntry> {
        if (permissionState() == AlbumPermissionState.NONE) return emptyList()
        // 图片+视频合并按拍摄时间倒序（大修复A-6）；各自先取
        // limit 条再合并截断，某一类没权限时该类为空不报错。
        val merged = (queryImages(limit) + queryVideos(limit))
            .sortedByDescending { it.takenAt }
        return merged.take(limit)
    }

    private fun queryImages(limit: Int): List<AlbumIndexEntry> {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.MIME_TYPE,
        )
        val entries = mutableListOf<AlbumIndexEntry>()
        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_TAKEN} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Images.Media._ID,
                )
                val nameCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Images.Media.DISPLAY_NAME,
                )
                val takenCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Images.Media.DATE_TAKEN,
                )
                val sizeCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Images.Media.SIZE,
                )
                val widthCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Images.Media.WIDTH,
                )
                val heightCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Images.Media.HEIGHT,
                )
                val mimeCol = cursor.getColumnIndex(
                    MediaStore.Images.Media.MIME_TYPE,
                )
                while (cursor.moveToNext() && entries.size < limit) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    entries.add(
                        AlbumIndexEntry(
                            id = "img:$id",
                            name = cursor.getString(nameCol) ?: "",
                            takenAt = cursor.getLong(takenCol),
                            sizeBytes = cursor.getLong(sizeCol),
                            width = cursor.getInt(widthCol),
                            height = cursor.getInt(heightCol),
                            thumbnailRef = uri.toString(),
                            mediaType = "image",
                            mimeType = if (mimeCol >= 0) {
                                cursor.getString(mimeCol) ?: ""
                            } else {
                                ""
                            },
                        ),
                    )
                }
            }
        }
        return entries
    }

    private fun queryVideos(limit: Int): List<AlbumIndexEntry> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.MIME_TYPE,
        )
        val entries = mutableListOf<AlbumIndexEntry>()
        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_TAKEN} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Video.Media._ID,
                )
                val nameCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Video.Media.DISPLAY_NAME,
                )
                val takenCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Video.Media.DATE_TAKEN,
                )
                val sizeCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Video.Media.SIZE,
                )
                val widthCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Video.Media.WIDTH,
                )
                val heightCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Video.Media.HEIGHT,
                )
                val durationCol = cursor.getColumnIndex(
                    MediaStore.Video.Media.DURATION,
                )
                val mimeCol = cursor.getColumnIndex(
                    MediaStore.Video.Media.MIME_TYPE,
                )
                while (cursor.moveToNext() && entries.size < limit) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    entries.add(
                        AlbumIndexEntry(
                            id = "vid:$id",
                            name = cursor.getString(nameCol) ?: "",
                            takenAt = cursor.getLong(takenCol),
                            sizeBytes = cursor.getLong(sizeCol),
                            width = cursor.getInt(widthCol),
                            height = cursor.getInt(heightCol),
                            thumbnailRef = uri.toString(),
                            mediaType = "video",
                            durationMs = if (durationCol >= 0) {
                                cursor.getLong(durationCol)
                            } else {
                                0L
                            },
                            mimeType = if (mimeCol >= 0) {
                                cursor.getString(mimeCol) ?: ""
                            } else {
                                ""
                            },
                        ),
                    )
                }
            }
        }
        return entries
    }

    /**
     * 读原文件字节（视频原片回传用）。超过 [maxBytes] 返回
     * null 并由调用方明示超限，不整读进内存再发现超限：
     * 先查 SIZE 列/流长度，边读边累计封顶。
     */
    fun readOriginalBytes(uri: Uri, maxBytes: Long): ByteArray? =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(256 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) return@runCatching null
                    out.write(buf, 0, read)
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()

    /**
     * 生成缩略图。ContentResolver.loadThumbnail 为 API 29+，本项目 minSdk 29 可直接用。
     * Photo Picker 返回的 Uri 不一定支持 loadThumbnail，失败返回 null，
     * 接入时可回退为解码采样（BitmapFactory inSampleSize）。
     */
    fun loadThumbnail(uri: Uri, width: Int = 256, height: Int = 256): Bitmap? =
        runCatching {
            context.contentResolver.loadThumbnail(uri, Size(width, height), CancellationSignal())
        }.getOrNull()
            // 视频 loadThumbnail 失败时抽一帧；图片回退采样解码，
            // 否则这张缩略图永远是占位块、对方补发多少次都没用。
            ?: if (context.contentResolver.getType(uri)
                    ?.startsWith("video/") == true
            ) {
                videoFrame(uri, maxOf(width, height))
            } else {
                decodeSampled(uri, maxOf(width, height))
            }

    /** 视频抽帧缩略图（1 秒处，避开黑场片头）。 */
    fun videoFrame(uri: Uri, maxLongSide: Int): Bitmap? = runCatching {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val frame = retriever.getFrameAtTime(
                1_000_000L,
                android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: retriever.getFrameAtTime(
                0L,
                android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: return@runCatching null
            val longSide = maxOf(frame.width, frame.height)
            if (longSide <= maxLongSide) {
                frame
            } else {
                val scale = maxLongSide.toFloat() / longSide
                val scaled = Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== frame) frame.recycle()
                scaled
            }
        } finally {
            retriever.release()
        }
    }.getOrNull()

    /**
     * 采样解码到长边约 [maxLongSide] 的软件位图（可 compress JPEG）。
     * 先读边界算 inSampleSize，避免整张原图进内存；采样后仍超限
     * 再等比缩放。失败返回 null。调用方负责 recycle 返回的位图。
     */
    fun decodeSampled(uri: Uri, maxLongSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >=
            maxLongSide
        ) {
            sample *= 2
        }
        val decoded = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(
                    input, null,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }
        }.getOrNull() ?: return null
        val longSide = maxOf(decoded.width, decoded.height)
        if (longSide <= maxLongSide) return decoded
        val scale = maxLongSide.toFloat() / longSide
        val scaled = runCatching {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        }.getOrNull()
        if (scaled != null && scaled !== decoded) decoded.recycle()
        return scaled ?: decoded
    }
}

/**
 * 相册图片保存打码（第五阶段，[MaskSource.ALBUM_SAVE]）：
 * 相册图保存进保存库（vault）前先打码，只存打码版。
 *
 * 开关语义（[MaskingSettings]）：
 * - enabled=false（主人关闭屏蔽）或 maskAlbumOnSave=false（主人单独关闭
 *   相册保存打码）：原样返回，不打码——这是主人的明确设置，不是降级放行。
 * - 两者都开（默认）：必须经 MaskingGate 打码；gate 未注入、解码失败、
 *   打码抛异常一律抛错拒绝保存（fail-closed），绝不把原文存进保存库。
 *
 * 说明：
 * - 本类只管「保存」路径。相册索引/缩略图/原图传输是主人授权范围内的
 *   实时查看，不在此打码；保存是落盘留存，风险更高，故单独开关默认开。
 * - 保存方手机上前台包名无意义（前台是本应用），传 null 走纯 OCR。
 * - 字节版打码后重新编码为 JPEG：顺带剥离 EXIF（位置等元数据不进保存库）；
 *   格式变化（PNG→JPEG、动图丢帧）须在保存 UI 明示，见 INTEGRATION.md。
 * - 原文 Bitmap/字节不落盘、不进日志；异常信息不含图片内容。
 */
class AlbumSaveMasker(
    private val maskingGate: MaskingGate?,
    private val maskingSettingsProvider: (() -> MaskingSettings)? = null,
) {
    private fun settings(): MaskingSettings =
        maskingSettingsProvider?.invoke() ?: MaskingSettings()

    private fun maskingRequired(): Boolean {
        val settings = settings()
        return settings.enabled && settings.maskAlbumOnSave
    }

    /**
     * 打码后返回可保存的 Bitmap。返回图可能与 [bitmap] 相同
     * （未启用打码或 Pass）或为新图；调用方编码后回收返回图，
     * 且返回图 !== [bitmap] 时回收原文图。
     * @throws IllegalStateException 屏蔽启用但 gate 未注入或打码失败（不保存原文）。
     */
    suspend fun maskForSave(bitmap: Bitmap): Bitmap {
        if (!maskingRequired()) return bitmap
        val gate = maskingGate ?: throw IllegalStateException(
            L10n.t("屏蔽不可用（MaskingGate 未注入），已取消保存，未存入未打码图片"),
        )
        return gate.process(bitmap, MaskSource.ALBUM_SAVE, foregroundPackage = null).bitmap
    }

    /**
     * 字节版：解码 → 打码 → JPEG 编码，返回可存入保存库的字节。
     * 未启用打码时原样返回 [bytes]（不重新编码、不改格式）。
     * @throws IllegalStateException 解码失败或打码不可用/失败（不保存原文）。
     */
    suspend fun maskBytesForSave(bytes: ByteArray, jpegQuality: Int = 90): ByteArray {
        if (!maskingRequired()) return bytes
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IllegalStateException(L10n.t("图片解码失败，已取消保存，未存入未打码图片"))
        val masked = try {
            maskForSave(bitmap)
        } catch (e: Throwable) {
            if (!bitmap.isRecycled) bitmap.recycle()
            throw e
        }
        try {
            val encoded = java.io.ByteArrayOutputStream().use { out ->
                // compress 返回 false/产出空字节时绝不把空图存进保存库冒充成功。
                if (!masked.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)) {
                    throw IllegalStateException(L10n.t("打码图片编码失败，已取消保存，未存入未打码图片"))
                }
                out.toByteArray()
            }
            if (encoded.isEmpty()) {
                throw IllegalStateException(L10n.t("打码图片编码为空，已取消保存，未存入未打码图片"))
            }
            return encoded
        } finally {
            if (masked !== bitmap && !bitmap.isRecycled) bitmap.recycle()
            if (!masked.isRecycled) masked.recycle()
        }
    }
}
