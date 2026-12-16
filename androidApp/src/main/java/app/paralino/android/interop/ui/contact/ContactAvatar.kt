package app.paralino.android.interop.ui.contact

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.contact.AvatarChange
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.android.interop.contact.ContactProfileStore
import app.paralino.core.ui.theme.AppColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 联系人头像（任务 2）：本地选的图片优先，其次对方表情头像
 * （好友），都没有就显示显示名（备注优先）首字。好友列表、
 * 群成员列表、互通选人/面板、地图底部卡共用同一口径。
 */
@Composable
fun ContactAvatar(
    displayName: String,
    avatarFile: File?,
    size: Dp,
    modifier: Modifier = Modifier,
    emoji: String? = null,
    previewBitmap: Bitmap? = null,
) {
    val fileBitmap by produceState<Bitmap?>(
        initialValue = null,
        avatarFile?.absolutePath,
        avatarFile?.lastModified(),
    ) {
        value = avatarFile?.let { file ->
            withContext(Dispatchers.IO) { decodeAvatarThumbnail(file) }
        }
    }
    val bitmap = previewBitmap ?: fileBitmap
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                brush = Brush.linearGradient(
                    listOf(AppColors.accent, AppColors.accentDark),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = L10n.tp((displayName), L10n.t("的头像")),
                modifier = Modifier.size(size),
                contentScale = ContentScale.Crop,
            )
            !emoji.isNullOrBlank() -> Text(
                text = emoji,
                fontSize = (size.value * 0.5f).sp,
            )
            else -> Text(
                text = ContactDisplay.initialOf(displayName),
                style = MaterialTheme.typography.subtitle1.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.42f).sp,
                ),
            )
        }
    }
}

/** 头像文件缩略解码（原图已缩到 512，这里再采样防大图占内存）。 */
private fun decodeAvatarThumbnail(file: File): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 256 &&
        bounds.outHeight / (sample * 2) >= 256
    ) {
        sample *= 2
    }
    BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
} catch (error: Exception) {
    null
}

/**
 * 设置备注与头像弹窗：备注输入（清空恢复原名）+ 选图片 /
 * 首字头像二选一。只存本机、不上传、对方看不到，弹窗里
 * 明示。保存成功回调 [onSaved]（调用方关弹窗并提示），
 * 失败留在弹窗里显示原因，不假装已保存。
 */
@Composable
fun ContactProfileEditDialog(
    originalName: String,
    keys: List<String>,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) {
        ContactProfileStore(context.applicationContext)
    }
    val scope = rememberCoroutineScope()
    val existing = remember(keys) { store.profile(keys) }
    var remark by remember(keys) { mutableStateOf(existing.remark ?: "") }
    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var clearAvatar by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            pendingUri = uri
            clearAvatar = false
            errorText = null
        }
    }
    val pendingBitmap by produceState<Bitmap?>(initialValue = null, pendingUri) {
        val uri = pendingUri
        value = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        BitmapFactory.decodeStream(input)
                    }
                } catch (error: Exception) {
                    null
                }
            }
        }
    }

    val previewName = ContactDisplay.resolveName(remark, originalName)
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(L10n.t("备注与头像")) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ContactAvatar(
                        displayName = previewName,
                        avatarFile = if (clearAvatar) {
                            null
                        } else {
                            existing.avatarFile
                        },
                        size = 52.dp,
                        previewBitmap = pendingBitmap,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = previewName,
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Text(
                            text = L10n.tp(L10n.t("原名："), (originalName)),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.65f),
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = remark,
                    onValueChange = {
                        remark = it.take(ContactDisplay.MAX_REMARK_LENGTH)
                    },
                    label = { Text(L10n.t("备注（最多 20 字，清空恢复原名）")) },
                    placeholder = { Text(L10n.t("例如：妈妈")) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(
                        onClick = {
                            picker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts
                                        .PickVisualMedia.ImageOnly,
                                ),
                            )
                        },
                        enabled = !busy,
                    ) { Text(L10n.t("选图片做头像")) }
                    TextButton(
                        onClick = {
                            pendingUri = null
                            clearAvatar = true
                        },
                        enabled = !busy,
                    ) { Text(L10n.t("用首字头像")) }
                }
                Text(
                    text = when {
                        pendingUri != null ->
                            L10n.t("已选图片，点保存后复制到本机做头像（原图不动）。")
                        clearAvatar ->
                            L10n.t("保存后清除本地图片，显示备注/原名首字头像。")
                        existing.avatarFile != null ->
                            L10n.t("当前是本地图片头像，可换图或改回首字头像。")
                        else -> L10n.t("当前是首字头像，可选一张图片换掉。")
                    } + L10n.t("备注和头像只存在这台手机，不上传、对方看不到。"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                    modifier = Modifier.padding(top = 4.dp),
                )
                errorText?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        busy = true
                        errorText = null
                        val change = when {
                            pendingUri != null ->
                                AvatarChange.Replace(pendingUri!!)
                            clearAvatar -> AvatarChange.Clear
                            else -> AvatarChange.Keep
                        }
                        val error = store.save(keys, remark, change)
                        busy = false
                        if (error == null) {
                            onSaved(
                                L10n.tp(L10n.t("已保存「"), (previewName), L10n.t("」的备注与头像")) +
                                    L10n.t("（只存本机）"),
                            )
                        } else {
                            errorText = error
                        }
                    }
                },
                enabled = !busy,
            ) { Text(if (busy) L10n.t("保存中…") else L10n.t("保存")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(L10n.t("取消"))
            }
        },
    )
}
