package app.paralino.android.interop.contact

import app.paralino.android.utils.L10n

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 好友/群成员本地备注与头像（任务 2）。
 *
 * 口径：备注与头像图片只存这台手机（SharedPreferences +
 * 应用私有目录），不上传服务器、对方看不到、换机不跟随，
 * 因此不需要改 relay。显示名优先级：本地备注 > 对方昵称/
 * 设备名 > 脱敏标识；清空备注即恢复原名。头像优先级：
 * 本地选的图片 > 对方表情头像（好友）> 显示名首字。
 *
 * 同一个人可能以好友（accountId）和群成员（deviceId）两种
 * 身份出现，面板与地图只知道 deviceId，所以保存时把备注/
 * 头像同时记到账号键与该账号全部已知设备键下；查询时设备
 * 键优先于账号键（面板里只按设备键改的备注也要压过旧的
 * 账号键记录）。对方新换的设备不在已知列表里时，好友列表
 * 按账号键仍能对上，面板/地图要等从好友/群列表再保存一次
 * 或该设备进群后保存，才会带上新设备键。
 */
object ContactDisplay {

    const val MAX_REMARK_LENGTH = 20

    fun accountKey(accountId: String): String = "account:$accountId"

    fun deviceKey(deviceId: String): String = "device:$deviceId"

    /** 好友查询键：设备键优先、账号键兜底（见类注释）。 */
    fun friendKeys(
        accountId: String,
        deviceIds: List<String>,
    ): List<String> =
        (deviceIds.filter { it.isNotBlank() }.map(::deviceKey) +
            accountKey(accountId)).distinct()

    /** 群成员查询键：同账号合并的全部设备都记，代表设备换了也对得上。 */
    fun memberKeys(deviceIds: List<String>): List<String> =
        deviceIds.filter { it.isNotBlank() }.map(::deviceKey).distinct()

    /** 备注清洗：去首尾空白与换行，限长；空串表示清空恢复原名。 */
    fun sanitizeRemark(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(MAX_REMARK_LENGTH)

    /** 显示名：本地备注优先，备注为空用原名，原名为空用兜底。 */
    fun resolveName(
        remark: String?,
        originalName: String?,
        fallback: String = L10n.t("未命名"),
    ): String = remark?.takeIf { it.isNotBlank() }
        ?: originalName?.takeIf { it.isNotBlank() }
        ?: fallback

    /** 首字头像文字：显示名第一个字（按码点取，表情不拆半）。 */
    fun initialOf(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "?"
        val end = trimmed.offsetByCodePoints(0, 1)
        return trimmed.substring(0, end)
    }
}

/** 一位联系人在本机的备注与头像文件（都可为空）。 */
data class ContactProfile(
    val remark: String? = null,
    val avatarFile: File? = null,
)

/** 编辑弹窗保存时的头像动作。 */
sealed interface AvatarChange {
    /** 不动现有头像。 */
    data object Keep : AvatarChange

    /** 换成用户刚选的图片（复制进应用私有目录，原图不动）。 */
    data class Replace(val uri: Uri) : AvatarChange

    /** 清除本地图片，回到对方表情/首字头像。 */
    data object Clear : AvatarChange
}

class ContactProfileStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 按键顺序取第一个有备注/头像的记录（设备键优先由调用方排好）。 */
    fun profile(keys: List<String>): ContactProfile {
        val remark = keys.firstNotNullOfOrNull { key ->
            prefs.getString(remarkPrefKey(key), null)
                ?.takeIf { it.isNotBlank() }
        }
        val avatarFile = keys.firstNotNullOfOrNull { key ->
            prefs.getString(avatarPrefKey(key), null)
                ?.takeIf { it.isNotBlank() }
                ?.let { File(avatarDir(), it) }
                ?.takeIf { it.isFile && it.length() > 0 }
        }
        return ContactProfile(remark = remark, avatarFile = avatarFile)
    }

    fun remark(keys: List<String>): String? = profile(keys).remark

    fun avatarFile(keys: List<String>): File? = profile(keys).avatarFile

    /**
     * 保存备注与头像到全部键下。成功返回 null，失败返回中文
     * 原因且不改任何记录（图片先处理成功才落备注）。
     */
    suspend fun save(
        keys: List<String>,
        remark: String,
        avatarChange: AvatarChange,
    ): String? {
        val cleanKeys = keys.filter { it.isNotBlank() }.distinct()
        if (cleanKeys.isEmpty()) return L10n.t("联系人信息不完整，请刷新列表后再试")
        val cleanRemark = ContactDisplay.sanitizeRemark(remark)

        val newAvatarName: String? = when (avatarChange) {
            AvatarChange.Keep -> null
            AvatarChange.Clear -> ""
            is AvatarChange.Replace -> {
                val saved = withContext(Dispatchers.IO) {
                    copyAvatarImage(avatarChange.uri, cleanKeys)
                } ?: return L10n.t("这张图片读不出来，请换一张再试")
                saved
            }
        }

        val editor = prefs.edit()
        cleanKeys.forEach { key ->
            if (cleanRemark.isEmpty()) {
                editor.remove(remarkPrefKey(key))
            } else {
                editor.putString(remarkPrefKey(key), cleanRemark)
            }
            when {
                avatarChange is AvatarChange.Keep -> Unit
                newAvatarName.isNullOrEmpty() ->
                    editor.remove(avatarPrefKey(key))
                else -> editor.putString(avatarPrefKey(key), newAvatarName)
            }
        }
        editor.apply()
        bumpVersion()
        return null
    }

    private fun avatarDir(): File =
        File(appContext.filesDir, AVATAR_DIR).apply { mkdirs() }

    /**
     * 把选中的图片复制为头像文件：按 EXIF 方向摆正、中心裁
     * 方、缩到 512 边、JPEG 落应用私有目录。文件名带内容键
     * 与时间，每次保存都是新文件，列表/地图不会读到旧缓存；
     * 被替换的旧文件留在私有目录（每张几十 KB），不误删
     * 可能仍被其他键引用的文件。
     */
    private fun copyAvatarImage(uri: Uri, keys: List<String>): String? {
        return try {
            val resolver = appContext.contentResolver
            val orientation = resolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= MAX_AVATAR_PX &&
                bounds.outHeight / (sample * 2) >= MAX_AVATAR_PX
            ) {
                sample *= 2
            }
            val decoded = resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(
                    input,
                    null,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            } ?: return null

            val rotated = rotateByExif(decoded, orientation)
            val side = minOf(rotated.width, rotated.height)
            val cropped = Bitmap.createBitmap(
                rotated,
                (rotated.width - side) / 2,
                (rotated.height - side) / 2,
                side,
                side,
            )
            val scaled = if (side > MAX_AVATAR_PX) {
                Bitmap.createScaledBitmap(
                    cropped, MAX_AVATAR_PX, MAX_AVATAR_PX, true,
                )
            } else {
                cropped
            }

            val digest = MessageDigest.getInstance("SHA-256")
                .digest(keys.joinToString("|").toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(16)
            val fileName = "avatar_${digest}_${System.currentTimeMillis()}.jpg"
            val target = File(avatarDir(), fileName)
            target.outputStream().use { output ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, output)
            }
            if (target.isFile && target.length() > 0) fileName else null
        } catch (error: Exception) {
            null
        }
    }

    private fun rotateByExif(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true,
            )
        } catch (error: Exception) {
            bitmap
        }
    }

    private fun remarkPrefKey(key: String): String = "remark_$key"

    private fun avatarPrefKey(key: String): String = "avatar_$key"

    companion object {
        private const val PREFS_NAME = "interop_contact_profile"
        private const val AVATAR_DIR = "contact_avatars"
        private const val MAX_AVATAR_PX = 512

        private val mutableVersion = MutableStateFlow(0L)

        /**
         * 备注/头像变更版本号：列表、面板、地图收集它，
         * 在一处改完，另一处不用重启应用就刷新显示。
         */
        val versionFlow: StateFlow<Long> = mutableVersion.asStateFlow()

        private fun bumpVersion() {
            mutableVersion.value = System.currentTimeMillis()
        }
    }
}
