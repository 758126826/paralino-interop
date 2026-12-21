package app.paralino.android.interop.ui.qr

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.paralino.android.utils.L10n
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 邀请二维码生成与扫码内容解析（ZXing core，纯 Java 全 flavor 可用）。
 *
 * 二维码内容口径（本应用扫码页与外部扫码都认）：
 * - 好友邀请（减免）：mylove://invite?code=MLxxxx
 * - 群组邀请：mylove://group?code=ABCD2345
 * 解析同时容忍裸码、整段分享文案、下载链接带 code 参数，
 * 扫到什么就提取什么，提取不到明示不乱填。
 */
object QrInviteCodec {

    fun friendInviteContent(code: String): String =
        "mylove://invite?code=${code.trim().uppercase()}"

    fun groupInviteContent(code: String): String =
        "mylove://group?code=${code.trim().uppercase()}"

    /** 从扫码原文提取好友邀请码（ML 开头），没有返回 null。 */
    fun extractFriendCode(raw: String): String? {
        val text = raw.trim()
        Regex("""(?i)code=([A-Za-z0-9\-]+)""").find(text)?.let { match ->
            val candidate = match.groupValues[1].replace("-", "").uppercase()
            if (candidate.startsWith("ML")) return candidate
        }
        return Regex("""(?i)\bML[A-Z0-9]{4,}\b""").find(text)
            ?.value?.uppercase()
    }

    /** 从扫码原文提取群邀请码（8 位字母数字），没有返回 null。 */
    fun extractGroupCode(raw: String): String? {
        val text = raw.trim()
        Regex("""(?i)mylove://group\?code=([A-Za-z0-9]+)""")
            .find(text)?.let { return it.groupValues[1].uppercase() }
        Regex("""(?i)[?&]groupCode=([A-Za-z0-9]+)""")
            .find(text)?.let { return it.groupValues[1].uppercase() }
        // 裸码：整串就是 6-12 位字母数字且不以 ML 开头（那是好友码）。
        val bare = text.replace(Regex("""[\s\-]"""), "").uppercase()
        if (bare.matches(Regex("""[A-Z0-9]{6,12}""")) &&
            !bare.startsWith("ML")
        ) {
            return bare
        }
        return null
    }

    /** 生成二维码 Bitmap（白底黑码带静区，扫码识别口径）。 */
    fun encodeBitmap(content: String, sizePx: Int = 640): Bitmap? =
        runCatching {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val matrix = QRCodeWriter().encode(
                content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints,
            )
            val bitmap = Bitmap.createBitmap(
                sizePx, sizePx, Bitmap.Config.ARGB_8888,
            )
            for (y in 0 until sizePx) {
                for (x in 0 until sizePx) {
                    bitmap.setPixel(
                        x, y,
                        if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE,
                    )
                }
            }
            bitmap
        }.getOrNull()
}

/** 二维码展示（白底卡片，生成失败明示不放假图）。 */
@Composable
fun QrCodeImage(
    content: String,
    size: Dp = 200.dp,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(content) { QrInviteCodec.encodeBitmap(content) }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(12.dp),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = L10n.t("邀请二维码，用另一台手机扫码"),
                modifier = Modifier
                    .size(size)
                    .background(Color.White),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(
                L10n.t("二维码生成失败，请复制邀请码发给家人"),
                style = MaterialTheme.typography.body2,
                color = Color.Black,
            )
        }
    }
}
