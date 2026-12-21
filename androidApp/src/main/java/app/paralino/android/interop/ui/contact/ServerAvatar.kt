package app.paralino.android.interop.ui.contact

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 服务器头像（修复轮8）：按账号/群 id 拉服务器头像（内存+文件
 * 缓存，见 AvatarClient），有图显示图、没图/旧服务器回退
 * 首字头像。换头像后版本号变化，本组件自动重拉，全列表同步。
 * [accountId] 与 [groupId] 二选一；都为空只显示首字。
 */
@Composable
fun ServerAvatar(
    displayName: String,
    sizeDp: Int = 44,
    accountId: String? = null,
    groupId: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember(context) {
        ServerConfig.avatarClient(context.applicationContext)
    }
    val version by app.paralino.android.interop.avatar.AvatarClient
        .version.collectAsState()
    val bitmap by produceState<Bitmap?>(
        initialValue = null,
        accountId,
        groupId,
        version,
    ) {
        value = withContext(Dispatchers.IO) {
            val bytes = when {
                !accountId.isNullOrBlank() ->
                    client.profileAvatarBytes(accountId)
                !groupId.isNullOrBlank() ->
                    client.groupAvatarBytes(groupId)
                else -> null
            }
            bytes?.let {
                runCatching {
                    BitmapFactory.decodeByteArray(it, 0, it.size)
                }.getOrNull()
            }
        }
    }
    val current = bitmap
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(AppColors.accentLight)
            .border(1.dp, AppColors.accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = L10n.tp(
                    displayName, L10n.t("的头像"),
                ),
                modifier = Modifier.size(sizeDp.dp),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text(
                text = ContactDisplay.initialOf(
                    displayName.ifBlank { "?" },
                ),
                color = AppColors.accentDark,
                fontWeight = FontWeight.Bold,
                fontSize = (sizeDp / 2.4f).sp,
                style = MaterialTheme.typography.body1,
            )
        }
    }
}
