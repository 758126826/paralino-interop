package app.paralino.android.interop.extras

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import app.paralino.android.interop.masking.CodePatternDetector
import app.paralino.android.interop.masking.MaskRect
import app.paralino.android.interop.masking.OcrTextBlock

/**
 * 剪贴板同步守卫（clipboard.share）：
 * - 读本机剪贴板只发生在对方已同意的会话内、且由本机用户点「发送我的剪贴板」
 *   或同意回传时；绝不后台偷读（Android 10+ 后台读剪贴板本就被系统拦截）。
 * - 发送前用既有敏感检测（验证码/银行卡/身份证/密码样式）扫一遍：
 *   命中则标记 sensitive，UI 必须打码预览 + 二次确认才可发送；
 *   接收端默认打码显示，点「查看原文」才展开，审计只记动作不记内容。
 * - 写入对方剪贴板必须由接收方手动点「复制到剪贴板」，不自动写入。
 */
object ClipboardGuard {

    fun readClipboardText(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as? ClipboardManager ?: return null
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0)?.coerceToText(context)?.toString()
            ?.takeIf { it.isNotBlank() }
    }

    fun writeClipboardText(context: Context, text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("My Love 互通", text))
    }

    /** 疑似敏感（验证码/卡号/身份证/密码样式）。误伤偏向多提示。 */
    fun looksSensitive(text: String): Boolean {
        if (text.isBlank()) return false
        val blocks = text.lines().filter { it.isNotBlank() }.map { line ->
            OcrTextBlock(line, MaskRect(0f, 0f, 1f, 1f))
        }
        return runCatching { CodePatternDetector.detect(blocks).isNotEmpty() }
            .getOrDefault(false)
    }

    /**
     * 打码预览：数字串只留首尾各 1 位、长串整体遮中间；
     * 非数字文本保留结构但同样遮长 token。原文不进日志/审计。
     */
    fun maskForPreview(text: String): String {
        val digitRun = Regex("""\d[\d \-]{3,}\d""")
        var masked = digitRun.replace(text) { match ->
            val raw = match.value
            if (raw.length <= 4) "••••" else "${raw.first()}••••${raw.last()}"
        }
        val longToken = Regex("""[A-Za-z0-9_\-]{12,}""")
        masked = longToken.replace(masked) { match ->
            val raw = match.value
            "${raw.take(2)}••••${raw.takeLast(2)}"
        }
        return masked
    }

    /** 组装发送载荷：截断超限并标记敏感，原文只在加密通道内传输。 */
    fun payloadFor(text: String): ClipboardPayload {
        val truncated = text.length > ExtrasLimits.CLIPBOARD_MAX_CHARS
        val clipped = if (truncated) {
            text.take(ExtrasLimits.CLIPBOARD_MAX_CHARS)
        } else {
            text
        }
        return ClipboardPayload(
            text = clipped,
            sensitive = looksSensitive(clipped),
            truncated = truncated,
            sentAtMs = System.currentTimeMillis(),
        )
    }
}
