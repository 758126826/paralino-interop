package app.paralino.android.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.paralino.core.ui.theme.AppColors
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 应用背景图：设置里可从相册选一张图作全应用背景（图+遮罩，
 * 整体不透明）；可恢复默认（白玉嫩粉渐变，不透明）。
 * 背景绝不全透明，不透出其下地图界面重合。
 *
 * 持久化：选图时把图片解码缩小后复制进应用私有目录
 * filesDir/app_background/background.jpg（不依赖相册原图权限，
 * 原图被删/权限收回也不丢），SharedPreferences 只记版本号；
 * 恢复默认删文件清记录。重启后自动恢复所选背景。
 * 图片只存本机，不上传。
 */
object AppBackgroundStore {

    private const val PREFS_NAME = "app_background"
    private const val KEY_VERSION = "background_version"
    private const val DIR_NAME = "app_background"
    private const val FILE_NAME = "background.jpg"
    private const val MAX_EDGE_PX = 1920

    /** 当前背景版本号：0 = 默认渐变；>0 = 已选相册图（值即设置时间戳）。 */
    private val _versionFlow = MutableStateFlow(0L)
    val versionFlow: StateFlow<Long> = _versionFlow.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appContext = context.applicationContext
            val version = appContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_VERSION, 0L)
            // 记录在但文件丢了（清缓存等）回落默认，不留假状态。
            _versionFlow.value = if (version > 0L && backgroundFile(appContext).exists()) {
                version
            } else {
                0L
            }
            initialized = true
        }
    }

    fun hasCustomBackground(context: Context): Boolean {
        init(context)
        return _versionFlow.value > 0L
    }

    fun backgroundFile(context: Context): File =
        File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME)

    /**
     * 把相册选中的图存为背景。成功返回 true 并即时生效（flow 更新）；
     * 解码/写入失败返回 false，原背景不变。
     */
    suspend fun setFromUri(context: Context, uri: Uri): Boolean {
        val appContext = context.applicationContext
        init(appContext)
        return withContext(Dispatchers.IO) {
            try {
                val bitmap = decodeDownsampled(appContext, uri) ?: return@withContext false
                val file = backgroundFile(appContext)
                file.parentFile?.mkdirs()
                // 先写临时文件再改名，写一半失败不毁旧背景。
                val tmp = File(file.parentFile, "$FILE_NAME.tmp")
                FileOutputStream(tmp).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    tmp.delete()
                    return@withContext false
                }
                val version = System.currentTimeMillis()
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putLong(KEY_VERSION, version).apply()
                _versionFlow.value = version
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    /** 恢复默认背景：删图、清记录、即时生效。 */
    fun clear(context: Context) {
        val appContext = context.applicationContext
        init(appContext)
        backgroundFile(appContext).delete()
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove(KEY_VERSION).apply()
        _versionFlow.value = 0L
    }

    /** 解码并把长边压到 [MAX_EDGE_PX] 内，防大图占内存/磁盘。 */
    private fun decodeDownsampled(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE_PX) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        }
    }
}

/**
 * 根部背景层：铺满全屏，垫在所有界面之下，整体不透明。
 * 有自定义图显示图（裁剪铺满）+ 白玉遮罩保文字可读；
 * 无图显示默认渐变（浅色白玉→嫩粉，深色粉调深底，均为不透明色）。
 * 主题 background 本身不透明（见 Theme.kt），页面/抽屉/弹窗
 * 压在地图上不透地图；本层只在未自绘页面底的界面透出。
 */
@Composable
fun AppBackgroundLayer(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    AppBackgroundStore.init(context)
    val version by AppBackgroundStore.versionFlow.collectAsState()
    val isLight = MaterialTheme.colors.isLight

    val bitmap by produceState<Bitmap?>(initialValue = null, version) {
        value = if (version > 0L) {
            withContext(Dispatchers.IO) {
                try {
                    BitmapFactory.decodeFile(
                        AppBackgroundStore.backgroundFile(context).absolutePath,
                    )
                } catch (e: Exception) {
                    null
                }
            }
        } else {
            null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 不透明兜底：图片未解码完/渐变之外也不透出下层。
            .background(
                if (isLight) AppColors.lightBackground else AppColors.darkBackground,
            ),
    ) {
        val current = bitmap
        if (version > 0L && current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            // 遮罩：浅色主题压一层白玉、深色压一层深底，
            // 直接压在背景上的文字在任意照片上都可读；
            // 图+遮罩整体不透明，不透出地图。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (isLight) {
                            AppColors.lightBackground.copy(alpha = 0.45f)
                        } else {
                            AppColors.darkBackground.copy(alpha = 0.42f)
                        },
                    ),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        brush = Brush.verticalGradient(
                            colors = if (isLight) {
                                listOf(
                                    AppColors.lightBackgroundSoft,
                                    AppColors.lightBackground,
                                    AppColors.roseLight,
                                )
                            } else {
                                listOf(
                                    AppColors.darkBackground,
                                    AppColors.darkSurface,
                                    AppColors.darkBackground,
                                )
                            },
                        ),
                    ),
            )
        }
    }
}
