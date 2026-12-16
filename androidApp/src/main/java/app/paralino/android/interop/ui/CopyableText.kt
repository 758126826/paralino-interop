package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow

/**
 * 可复制文本（坐标 / 地址 / 邀请码 / 链接 / 联系方式等）：
 * 长按直接把整串 [copyText] 写入剪贴板并 Toast 明示，不依赖
 * 系统选字工具栏（普通 Text 长按无任何反应，用户无从复制）。
 * [copyText] 与显示文本可不同：如坐标行显示带标签与年龄，
 * 复制只给「纬度,经度」纯坐标，粘贴回搜索框可直接定位；
 * 地址行显示「地址：…」，复制只给地址本身。
 * [copyText] 为空（如坐标未知）时退化为普通 Text，不挂手势、
 * 不复制占位文案。点按默认无动作，[onClick] 可透传原有点按
 * （如聊天气泡点按重试 / 看已读，长按复制消息原文）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CopyableText(
    text: String,
    modifier: Modifier = Modifier,
    copyText: String = text,
    copyLabel: String = "",
    style: TextStyle = TextStyle.Default,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val copyable = copyText.isNotBlank()
    Text(
        text = text,
        style = style,
        color = color,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
        modifier = if (copyable) {
            modifier.combinedClickable(
                onClick = { onClick?.invoke() },
                onLongClick = {
                    copyPlainText(context, copyLabel, copyText, toast = true)
                },
                onLongClickLabel = if (copyLabel.isBlank()) {
                    L10n.t("复制")
                } else {
                    L10n.tp(L10n.t("复制"), (copyLabel))
                },
            )
        } else {
            modifier
        },
    )
}

/**
 * 一键复制按钮：点按复制 [copyText]，按钮文案变「已复制」；
 * 剪贴板不可用时 Toast 明示失败，不假装复制成功。
 * [copyText] 变化（如对方位置刷新）后恢复原文案。
 */
@Composable
fun CopyTextButton(
    text: String,
    copyText: String,
    copyLabel: String = "",
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var copied by remember(copyText) { mutableStateOf(false) }
    TextButton(
        onClick = {
            copied = copyPlainText(
                context,
                copyLabel,
                copyText,
                toast = false,
            )
        },
        modifier = modifier,
    ) {
        Text(text = if (copied) L10n.t("已复制") else text)
    }
}

/** 写剪贴板；成功按需 Toast「已复制X」，失败一律 Toast 明示。 */
internal fun copyPlainText(
    context: Context,
    label: String,
    value: String,
    toast: Boolean,
): Boolean {
    val clipboard = context.getSystemService(
        Context.CLIPBOARD_SERVICE,
    ) as? ClipboardManager
    if (clipboard == null || value.isBlank()) {
        Toast.makeText(
            context,
            L10n.t("复制失败，请再试一次"),
            Toast.LENGTH_SHORT,
        ).show()
        return false
    }
    clipboard.setPrimaryClip(
        ClipData.newPlainText(
            if (label.isBlank()) "My Love" else "My Love $label",
            value,
        ),
    )
    if (toast) {
        Toast.makeText(
            context,
            if (label.isBlank()) L10n.t("已复制") else L10n.tp(L10n.t("已复制"), (label)),
            Toast.LENGTH_SHORT,
        ).show()
    }
    return true
}
