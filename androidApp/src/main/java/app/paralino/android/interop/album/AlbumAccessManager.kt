package app.paralino.android.interop.album

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.serialization.Serializable

/**
 * 相册索引条目。只包含元数据与缩略图引用，不包含原图数据。
 * 索引本身也属于隐私信息，只能在 ALBUM_READ 授权会话内、
 * 经端到端加密通道发送（加密由上层注入，见 AlbumTransfer 的 InteropCipher）。
 */
@Serializable
data class AlbumIndexEntry(
    val id: String,
    val name: String,
    /** 拍摄时间 epoch 毫秒；未知为 0。 */
    val takenAt: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    /** 本机 MediaStore content Uri 字符串；对方只能凭 id 请求，不能直接访问。 */
    val thumbnailRef: String,
)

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34+：先判全量，再判部分授权。
            if (isGranted(Manifest.permission.READ_MEDIA_IMAGES)) {
                return AlbumPermissionState.FULL
            }
            if (isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) {
                return AlbumPermissionState.PARTIAL
            }
            return AlbumPermissionState.NONE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // API 33：READ_MEDIA_IMAGES。
            return if (isGranted(Manifest.permission.READ_MEDIA_IMAGES)) {
                AlbumPermissionState.FULL
            } else {
                AlbumPermissionState.NONE
            }
        }
        // API 29-32：不申请 READ_EXTERNAL_STORAGE，走 Photo Picker。
        return AlbumPermissionState.NONE
    }

    /** 申请全量相册权限时要请求的权限列表（仅 API 33+；其余版本返回空，走 Picker）。 */
    fun permissionsToRequest(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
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
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    }

    /**
     * 查询相册索引（最近 [limit] 张）。无 FULL/PARTIAL 权限时返回空列表，
     * 不尝试绕过。PARTIAL 时系统只返回用户选中的照片，天然符合授权范围。
     */
    fun queryIndex(limit: Int = 200): List<AlbumIndexEntry> {
        if (permissionState() == AlbumPermissionState.NONE) return emptyList()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
        )
        val entries = mutableListOf<AlbumIndexEntry>()
        context.contentResolver.query(
            collection,
            projection,
            null,
            null,
            "${MediaStore.Images.Media.DATE_TAKEN} DESC",
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val takenCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
            while (cursor.moveToNext() && entries.size < limit) {
                val id = cursor.getLong(idCol)
                val uri = ContentUris.withAppendedId(collection, id)
                entries.add(
                    AlbumIndexEntry(
                        id = id.toString(),
                        name = cursor.getString(nameCol) ?: "",
                        takenAt = cursor.getLong(takenCol),
                        sizeBytes = cursor.getLong(sizeCol),
                        width = cursor.getInt(widthCol),
                        height = cursor.getInt(heightCol),
                        thumbnailRef = uri.toString(),
                    ),
                )
            }
        }
        return entries
    }

    /**
     * 生成缩略图。ContentResolver.loadThumbnail 为 API 29+，本项目 minSdk 29 可直接用。
     * Photo Picker 返回的 Uri 不一定支持 loadThumbnail，失败返回 null，
     * 接入时可回退为解码采样（BitmapFactory inSampleSize）。
     */
    fun loadThumbnail(uri: Uri, width: Int = 256, height: Int = 256): Bitmap? =
        runCatching {
            context.contentResolver.loadThumbnail(uri, Size(width, height), CancellationSignal())
        }.getOrNull()
}
