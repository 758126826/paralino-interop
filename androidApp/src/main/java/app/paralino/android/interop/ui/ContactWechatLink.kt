package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.paralino.android.R
import app.paralino.core.ui.theme.AppColors

/** 作者微信号（Young 2026-12-14 提供）。 */
const val CONTACT_WECHAT_ID: String = "JL39023"

/**
 * 联系微信可点击行（可复用）：不常驻显示二维码图片，
 * 页面原有信息保持原样，只多一行「联系微信 JL39023（点击查看二维码）」，
 * 其中 JL39023 嫩粉色加粗带下划线提示可点；整行触控目标 ≥48dp。
 * 点击后弹窗显示微信二维码大图（约 320dp 白底），
 * 弹窗带「复制微信号」按钮（复制 JL39023，Toast「已复制微信号」）和关闭。
 */
@Composable
fun ContactWechatLink(modifier: Modifier = Modifier) {
    var showQrDialog by remember { mutableStateOf(false) }
    val accent = interopAccentContent()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { showQrDialog = true }
            .padding(horizontal = 4.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = buildAnnotatedString {
                append(L10n.t("联系微信 "))
                withStyle(
                    SpanStyle(
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        textDecoration = TextDecoration.Underline,
                    ),
                ) {
                    append(CONTACT_WECHAT_ID)
                }
                withStyle(SpanStyle(color = accent)) {
                    append(L10n.t("（点击查看二维码）"))
                }
            },
            style = MaterialTheme.typography.body2.copy(
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
    }

    if (showQrDialog) {
        ContactWechatQrDialog(onDismiss = { showQrDialog = false })
    }
}

/** 微信二维码弹窗：约 320dp 大图白底完整展示 + 复制微信号 + 关闭；二维码底恒为纯白保证扫码识别。 */
@Composable
private fun ContactWechatQrDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(AppColors.qrCardBackground)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 标题长按只复制微信号，与下方复制按钮同值。
            CopyableText(
                text = L10n.tp(L10n.t("扫码加微信 "), (CONTACT_WECHAT_ID)),
                copyText = CONTACT_WECHAT_ID,
                copyLabel = L10n.t("微信号"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                    color = AppColors.qrCardText,
                ),
            )
            Spacer(Modifier.height(14.dp))
            Image(
                painter = painterResource(R.drawable.contact_wechat_qr),
                contentDescription = L10n.tp(L10n.t("作者微信二维码大图 "), (CONTACT_WECHAT_ID)),
                modifier = Modifier.size(320.dp),
                contentScale = ContentScale.Fit,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("用另一台手机扫码，或截图保存后用微信扫一扫识别。") +
                    L10n.t("也可以点击下方复制微信号，粘贴到微信搜索添加。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = AppColors.qrCardSubText,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppColors.accent.copy(alpha = 0.16f))
                    .border(
                        width = 1.dp,
                        color = AppColors.accent.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .clickable(role = Role.Button) { copyWechatId(context) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.tp(L10n.t("复制微信号 "), (CONTACT_WECHAT_ID)),
                    style = MaterialTheme.typography.button.copy(
                        fontWeight = FontWeight.Bold,
                        color = AppColors.accentDark,
                    ),
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("关闭"),
                    style = MaterialTheme.typography.button.copy(
                        fontWeight = FontWeight.Bold,
                        color = AppColors.qrCardText,
                    ),
                )
            }
        }
    }
}

/** 一键复制微信号到剪贴板并 Toast 反馈；失败明示，不静默。 */
private fun copyWechatId(context: Context) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null) {
        Toast.makeText(context, L10n.tp(L10n.t("复制失败，请手动输入微信号 "), (CONTACT_WECHAT_ID)), Toast.LENGTH_SHORT).show()
        return
    }
    clipboard.setPrimaryClip(ClipData.newPlainText(L10n.t("My Love 作者微信"), CONTACT_WECHAT_ID))
    Toast.makeText(context, L10n.t("已复制微信号"), Toast.LENGTH_SHORT).show()
}
