package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialResult
import app.paralino.android.interop.social.SocialVideo
import app.paralino.android.interop.social.VideoVisibility
import app.paralino.core.ui.theme.AppColors
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 社交专区共用件：白玉嫩粉（白卡 + 粉调描边 + 深玫红按钮，
 * 与家人互通同一色板、界面分开）、头像、时间、带鉴权远程图、
 * 话题/@ 高亮、图片/文件转 dataUrl、首页独立入口卡。
 */


/**
 * 第5轮夜间模式适配：社交区浅粉内嵌底/粉描边/深玫红文字是
 * 浅色专用色，深色主题下会变成浅底浅字、深字压深底看不清。
 * 这三个按当前主题取色：浅色保持原样，深色换粉调深底/嫩粉字。
 */
@Composable
fun socialInsetColor(): Color =
    if (MaterialTheme.colors.isLight) {
        // 浅色内嵌底：浅粉。注意此处绝不能写 socialInsetColor()
        // 自调用——第5轮夜间模式批量替换曾把常量替换成函数自身，
        // 浅色下无限递归 StackOverflow，点社交即闪退（2026-12-17
        // 真机日志 SocialCommonKt.r 重复帧）。同类函数一律返回常量。
        AppColors.roseLight
    } else {
        Color(0xFF3A2230)
    }

@Composable
fun socialBorderColor(): Color =
    if (MaterialTheme.colors.isLight) {
        // 浅色粉描边：嫩粉。同样禁止自调用，见上。
        AppColors.accentLight
    } else {
        Color(0xFF5A3A4A)
    }

@Composable
fun socialAccentTextColor(): Color =
    if (MaterialTheme.colors.isLight) {
        AppColors.accentDark
    } else {
        AppColors.accentLight
    }

@Composable
fun socialSelectedColor(): Color =
    if (MaterialTheme.colors.isLight) {
        AppColors.accentLight
    } else {
        AppColors.accentDark
    }

@Composable
fun SocialAvatar(
    name: String,
    sizeDp: Int = 44,
    accountId: String? = null,
    groupId: String? = null,
) {
    // 修复轮8：给了账号/群 id 就显示服务器头像（缓存），
    // 没图回退首字；不给 id 的旧调用保持首字头像不变。
    if (!accountId.isNullOrBlank() || !groupId.isNullOrBlank()) {
        app.paralino.android.interop.ui.contact.ServerAvatar(
            displayName = name,
            sizeDp = sizeDp,
            accountId = accountId,
            groupId = groupId,
        )
        return
    }
    val initial = name.trim().firstOrNull()?.toString() ?: "?"
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(AppColors.accentLight)
            .border(1.dp, AppColors.accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            color = AppColors.accentDark,
            fontWeight = FontWeight.Bold,
            fontSize = (sizeDp / 2.4f).sp,
        )
    }
}

/** 粉调小标签（可见范围/置顶/草稿等）。 */
@Composable
fun SocialChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(socialInsetColor())
            .border(1.dp, socialBorderColor(), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text = text, fontSize = 11.sp, color = socialAccentTextColor())
    }
}

@Composable
fun SocialPrimaryButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            backgroundColor = AppColors.accentDark,
            contentColor = Color.White,
        ),
    ) { Text(text = text, fontSize = 14.sp) }
}

@Composable
fun SocialTopBar(
    title: String,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material.TextButton(onClick = onBack) {
            Text(L10n.t("← 返回"), fontSize = 15.sp, color = socialAccentTextColor())
        }
        Text(
            text = title,
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        trailing()
    }
}

@Composable
fun SocialLoading(text: String = L10n.t("加载中…")) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = socialAccentTextColor())
        Spacer(Modifier.height(10.dp))
        Text(text, color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f))
    }
}

@Composable
fun SocialEmpty(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
        )
    }
}

@Composable
fun SocialErrorBar(message: String, onRetry: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AppColors.roseLight)
            .border(1.dp, socialBorderColor(), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.body2,
            color = AppColors.roseStrong,
            modifier = Modifier.weight(1f),
        )
        if (onRetry != null) {
            androidx.compose.material.TextButton(onClick = onRetry) {
                Text(L10n.t("重试"), color = socialAccentTextColor())
            }
        }
    }
}

/** 相对时间：刚刚/x分钟前/今天 HH:mm/MM-dd HH:mm。 */
fun socialTimeText(createdAtMs: Long?): String {
    if (createdAtMs == null || createdAtMs <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = now - createdAtMs
    return when {
        diff < 60_000L -> L10n.t("刚刚")
        diff < 3_600_000L ->
            L10n.tp((diff / 60_000L), L10n.t(" 分钟前"))
        diff < 86_400_000L && isSameDay(now, createdAtMs) ->
            L10n.tp(
                L10n.t("今天 "),
                SimpleDateFormat("HH:mm", Locale.getDefault())
                    .format(Date(createdAtMs)),
            )
        else -> SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            .format(Date(createdAtMs))
    }
}

private fun isSameDay(aMs: Long, bMs: Long): Boolean {
    val a = Calendar.getInstance().apply { timeInMillis = aMs }
    val b = Calendar.getInstance().apply { timeInMillis = bMs }
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}

/**
 * 动态正文：#话题 与 @昵称 粉色高亮，点话题走搜索（onHashtag）。
 * 点击定位用整段 clickable 分段渲染（话题段单独可点）。
 */
@Composable
fun SocialRichText(
    text: String,
    onHashtag: (String) -> Unit = {},
) {
    val tokenRegex = Regex("""#[^\s#@]{1,30}|@[^\s#@]{1,30}""")
    val annotated = buildAnnotatedString {
        var last = 0
        for (match in tokenRegex.findAll(text)) {
            if (match.range.first > last) {
                append(text.substring(last, match.range.first))
            }
            withStyle(
                SpanStyle(
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.SemiBold,
                ),
            ) { append(match.value) }
            last = match.range.last + 1
        }
        if (last < text.length) append(text.substring(last))
    }
    Text(
        text = annotated,
        style = MaterialTheme.typography.body1,
        modifier = Modifier.clickable {
            tokenRegex.find(text)?.value
                ?.takeIf { it.startsWith("#") }
                ?.let { onHashtag(it.removePrefix("#")) }
        },
    )
}

// ---------------- 带鉴权远程图片（内存缓存） ----------------

private object SocialImageCache {
    private val cache = LinkedHashMap<String, Bitmap>(64, 0.75f, true)

    @Synchronized
    fun get(key: String): Bitmap? = cache[key]

    @Synchronized
    fun put(key: String, bitmap: Bitmap) {
        cache[key] = bitmap
        while (cache.size > 64) {
            val eldest = cache.keys.firstOrNull() ?: break
            cache.remove(eldest)
        }
    }
}

/** 字节采样解码：长边压到约 [maxLongSide]（<=0 不压）。 */
private fun decodeSampledBytes(bytes: ByteArray, maxLongSide: Int): Bitmap? {
    if (maxLongSide <= 0) {
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >=
        maxLongSide
    ) {
        sample *= 2
    }
    return BitmapFactory.decodeByteArray(
        bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
}

@Composable
fun SocialRemoteImage(
    client: SocialClient,
    imageUrl: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    /**
     * 缩略图请求宽（大修复A-7）：默认 1080，网格小图传更小
     * （如 360）。请求带 ?w=&fit=cover，服务器回缩略图省
     * 流量；服务器忽略参数回原图时本机采样解码到约此宽，
     * 不整张原图进内存。传 0 表示要原图（大图查看）。
     */
    thumbWidth: Int = 1080,
    thumbHeight: Int? = null,
) {
    val requestUrl = client.thumbnailUrl(imageUrl, thumbWidth, thumbHeight)
    val bitmap by produceState<Bitmap?>(
        initialValue = SocialImageCache.get(requestUrl),
        requestUrl,
    ) {
        if (value == null) {
            val bytes = client.fetchBytes(requestUrl)
            val decoded = bytes?.let {
                withContext(Dispatchers.Default) {
                    decodeSampledBytes(it, thumbWidth)
                }
            }
            if (decoded != null) {
                SocialImageCache.put(requestUrl, decoded)
                value = decoded
            }
        }
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = L10n.t("图片"),
            modifier = modifier,
            contentScale = contentScale,
        )
    } else {
        Box(
            modifier = modifier.background(socialInsetColor()),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = L10n.t("图片加载中…"),
                fontSize = 12.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            )
        }
    }
}

// ---------------- 本地媒体转 dataUrl ----------------

/**
 * 相册图片转 dataUrl：长边压到 1600、JPEG 逐步降质到 ≤2MB
 * （合同 imageDataUrl 上限）。失败返回 null。
 */
suspend fun imageUriToDataUrl(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (
                maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return@runCatching null
            var quality = 85
            var bytes: ByteArray
            do {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                bytes = out.toByteArray()
                quality -= 15
            } while (bytes.size > 2 * 1024 * 1024 && quality >= 30)
            if (bytes.size > 2 * 1024 * 1024) return@runCatching null
            "data:image/jpeg;base64," +
                Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrNull()
    }

data class PickedFile(val name: String, val dataUrl: String, val sizeBytes: Long)

/** 任意文件转 dataUrl（合同 ≤5MB），超限/失败返回 null 并由调用方明示。 */
suspend fun fileUriToDataUrl(
    context: Context,
    uri: Uri,
    maxBytes: Long = 5L * 1024 * 1024,
): PickedFile? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        var name = L10n.t("文件")
        var size = -1L
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) {
                    cursor.getString(nameIndex)?.let { name = it }
                }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex)
                }
            }
        }
        if (size > maxBytes) return@runCatching null
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return@runCatching null
        if (bytes.size > maxBytes) return@runCatching null
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        PickedFile(
            name = name,
            dataUrl = "data:$mime;base64," +
                Base64.encodeToString(bytes, Base64.NO_WRAP),
            sizeBytes = bytes.size.toLong(),
        )
    }.getOrNull()
}

fun bytesToDataUrl(mime: String, bytes: ByteArray): String =
    "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)

// ---------------- 首页独立入口（不进家人功能网格） ----------------

/**
 * 首页单独一张「社交专区」卡：与家人互通界面分开，
 * 点进微信式社交专区（消息/通讯录/发现/我）。
 */
@Composable
fun SocialEntryCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(AppColors.accentLight)
                    .border(1.dp, AppColors.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "💬", fontSize = 22.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("社交专区"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = L10n.t("消息、通讯录、朋友圈、短视频、频道，和家人互通分开。"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                )
            }
            Text(
                text = L10n.t("点这里进入 ›"),
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = socialAccentTextColor(),
            )
        }
    }
}

/** 地图主页顶部小入口（与群聊图标同排，独立于家人功能网格）。 */
@Composable
fun SocialEntryPill(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(socialSelectedColor())
            .border(1.dp, AppColors.accent, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = L10n.t("💬 社交"),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = socialAccentTextColor(),
        )
    }
}

/**
 * 举报弹窗（动态/视频/频道/用户共用）：选原因即提交，
 * 服务器记录并在多人举报时自动隐藏内容等待管理员处理。
 */
@Composable
fun SocialReportDialog(
    client: SocialClient,
    targetType: String,
    targetId: String,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    val reasons = listOf(
        "spam" to L10n.t("广告刷屏"),
        "fraud" to L10n.t("诈骗/虚假信息"),
        "abuse" to L10n.t("辱骂骚扰"),
        "porn" to L10n.t("色情低俗"),
        "violence" to L10n.t("暴力血腥"),
        "other" to L10n.t("其他违规"),
    )
    androidx.compose.material.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("举报这条内容")) },
        text = {
            Column {
                Text(
                    L10n.t("选择举报原因，提交后管理员会核实处理；多人举报的内容会先自动隐藏。"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
                Spacer(Modifier.height(8.dp))
                reasons.forEach { (wire, label) ->
                    androidx.compose.material.TextButton(
                        enabled = !sending,
                        onClick = {
                            sending = true
                            scope.launch {
                                when (
                                    val result =
                                        client.report(targetType, targetId, wire)
                                ) {
                                    is app.paralino.android.interop.social
                                        .SocialResult.Success ->
                                        onNotice(result.data)
                                    is app.paralino.android.interop.social
                                        .SocialResult.Failed ->
                                        onError(result.message)
                                }
                                sending = false
                                onDismiss()
                            }
                        },
                    ) {
                        Text(label, color = AppColors.roseStrong)
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material.TextButton(onClick = onDismiss) {
                Text(L10n.t("取消"))
            }
        },
    )
}

/** 作者修改已发布短视频可见范围：公开/好友/仅自己/隐藏。 */
@Composable
fun VideoVisibilityDialog(
    client: SocialClient,
    video: SocialVideo,
    onDismiss: () -> Unit,
    onChanged: (SocialVideo) -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    androidx.compose.material.AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(L10n.t("谁能看这条作品")) },
        text = {
            Column {
                VideoVisibility.entries.forEach { option ->
                    val selected = video.visibility == option
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) socialSelectedColor()
                                else socialInsetColor(),
                            )
                            .border(
                                1.dp,
                                if (selected) AppColors.accent
                                else socialBorderColor(),
                                RoundedCornerShape(12.dp),
                            )
                            .clickable(enabled = !saving) {
                                if (selected) {
                                    onDismiss()
                                } else {
                                    saving = true
                                    scope.launch {
                                        when (
                                            val result = client
                                                .setVideoVisibility(
                                                    video.id, option,
                                                )
                                        ) {
                                            is SocialResult.Success -> {
                                                onChanged(result.data)
                                                onNotice(
                                                    L10n.tp(
                                                        L10n.t("已改为"),
                                                        option.label,
                                                    ),
                                                )
                                                onDismiss()
                                            }
                                            is SocialResult.Failed -> {
                                                saving = false
                                                onError(result.message)
                                            }
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                option.label,
                                fontWeight = FontWeight.Bold,
                                color = socialAccentTextColor(),
                            )
                            Text(
                                option.detail,
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.65f),
                            )
                        }
                        if (selected) {
                            Text(
                                "✓",
                                color = socialAccentTextColor(),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (saving) {
                    Text(
                        L10n.t("正在保存…"),
                        style = MaterialTheme.typography.caption,
                    )
                }
            }
        },
        confirmButton = {
            androidx.compose.material.TextButton(
                enabled = !saving,
                onClick = onDismiss,
            ) { Text(L10n.t("取消")) }
        },
    )
}

/**
 * 选好友弹窗（分享动态/视频到私信、多选转发共用）：
 * 列出好友，点一个即回调。好友名单走既有好友接口。
 */
@Composable
fun FriendPickerDialog(
    title: String,
    onDismiss: () -> Unit,
    onPick: (accountId: String, name: String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var friends by remember {
        mutableStateOf<List<Pair<String, String>>?>(null)
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        friends = when (
            val result = app.paralino.android.interop.ServerConfig
                .friendClient(context).list()
        ) {
            is app.paralino.android.interop.friend.FriendResult.Success ->
                result.data.friends.map { it.accountId to it.displayTitle }
            is app.paralino.android.interop.friend.FriendResult.Failed ->
                emptyList()
        }
    }
    androidx.compose.material.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                val list = friends
                when {
                    list == null -> Text(L10n.t("好友加载中…"))
                    list.isEmpty() -> Text(
                        L10n.t("还没有好友。先去通讯录添加好友，对方同意后就能分享了。"),
                        style = MaterialTheme.typography.body2,
                    )
                    else -> list.forEach { (accountId, name) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(accountId, name) }
                                .padding(vertical = 8.dp),
                            verticalAlignment =
                                androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            SocialAvatar(name, sizeDp = 38)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                name,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material.TextButton(onClick = onDismiss) {
                Text(L10n.t("取消"))
            }
        },
    )
}

/** 九宫格多图（1 张大图、2-4 张两列、5-9 张三列，微信式）。 */
@Composable
fun SocialImageGrid(
    client: SocialClient,
    imageUrls: List<String>,
) {
    val urls = imageUrls.take(9)
    if (urls.isEmpty()) return
    if (urls.size == 1) {
        SocialRemoteImage(
            client = client,
            imageUrl = urls[0],
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.FillWidth,
        )
        return
    }
    val columns = if (urls.size <= 4) 2 else 3
    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
        urls.chunked(columns).forEach { rowUrls ->
            Row(
                horizontalArrangement =
                    androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
            ) {
                rowUrls.forEach { url ->
                    SocialRemoteImage(
                        client = client,
                        imageUrl = url,
                        thumbWidth = 540,
                        modifier = Modifier
                            .weight(1f)
                            .height(if (columns == 2) 150.dp else 100.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop,
                    )
                }
                repeat(columns - rowUrls.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
