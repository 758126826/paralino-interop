package app.paralino.android.interop.extras

import app.paralino.android.utils.L10n

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.paralino.android.interop.masking.CodePatternDetector
import app.paralino.android.interop.masking.MaskRect
import app.paralino.android.interop.masking.OcrTextBlock

/**
 * 剪贴板同步守卫（clipboard.share）：
 * - 读本机剪贴板只发生在对方已同意的会话内（同意回传、对方点
 *   「立即刷新」、本机剪贴板变化/切回前台时补发当前内容）或本机
 *   用户点「发送我的剪贴板」时；绝不后台偷读。
 * - 安卓 10+（本应用 minSdk 29）只有获得焦点的应用/默认输入法
 *   能读剪贴板：后台时 primaryClip 直接返回 null，与「剪贴板
 *   为空」长得一模一样。旧实现一律当空发给对方，对方看到假
 *   「剪贴板是空的」；现在按本应用是否在前台区分 [ClipboardRead]
 *   的 Empty / Unreadable，如实回传状态。
 * - 发送前用既有敏感检测（验证码/银行卡/身份证/密码样式）扫一遍：
 *   命中则标记 sensitive，自动回传不发原文（只回
 *   sensitive_blocked 状态），UI 必须打码预览 + 二次确认才可
 *   手动发送；接收端默认打码显示，点「查看原文」才展开，
 *   审计只记动作不记内容。
 * - 写入本机剪贴板必须由接收方手动点「复制到剪贴板」，不自动写入。
 */
object ClipboardGuard {

    /** 一次剪贴板读取的结果：文字 / 确实为空 / 非文字 / 系统不让读。 */
    sealed class ClipboardRead {
        data class Text(val text: String) : ClipboardRead()
        object Empty : ClipboardRead()
        object NonText : ClipboardRead()
        object Unreadable : ClipboardRead()
    }

    /** 本应用是否在前台（有可见界面）。后台读剪贴板会被系统拦截。 */
    fun appInForeground(): Boolean = runCatching {
        ProcessLifecycleOwner.get().lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)
    }.getOrDefault(false)

    fun readClipboard(context: Context): ClipboardRead {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as? ClipboardManager ?: return ClipboardRead.Unreadable
        val clip = runCatching { manager.primaryClip }.getOrNull()
        if (clip == null || clip.itemCount == 0) {
            // 前台可读却没 clip = 真空；后台没 clip = 系统拦截，
            // 不能断言对方剪贴板为空。
            return if (appInForeground()) {
                ClipboardRead.Empty
            } else {
                ClipboardRead.Unreadable
            }
        }
        val item = clip.getItemAt(0) ?: return ClipboardRead.Empty
        val description = clip.description
        val hasTextMime = description?.let {
            it.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                it.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        } ?: false
        if (!hasTextMime && item.text == null && item.htmlText == null) {
            // 图片/Uri/文件等：coerceToText 会把 Uri 拼成字符串冒充
            // 文字发过去，明示非文字而不是发一串假文本。
            return ClipboardRead.NonText
        }
        val text = runCatching {
            item.coerceToText(context)?.toString()
        }.getOrNull()
        return if (text.isNullOrBlank()) {
            ClipboardRead.Empty
        } else {
            ClipboardRead.Text(text)
        }
    }

    fun writeClipboardText(
        context: Context,
        text: String,
        label: String = L10n.t("My Love 互通"),
    ) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(label, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // 标记敏感：系统剪贴板预览/历史里打码显示，不明文露出。
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager.setPrimaryClip(clip)
    }

    /** 疑似敏感（验证码/卡号/身份证/密码样式）。误伤偏向多提示。 */
    fun looksSensitive(text: String): Boolean {
        if (text.isBlank()) return false
        val trimmed = text.trim()
        // 整段就是 4-8 位数字（可带空格/连字符分组）：验证码/PIN
        // 本体，OCR 检测器无语境时不报，剪贴板场景必须拦。
        val compact = trimmed.replace(" ", "").replace("-", "")
        if (compact.length in 4..8 && compact.all { it.isDigit() }) {
            return true
        }
        // 13 位以上数字串（卡号/证件号样式，即使 Luhn 不过也拦）
        // 与大陆手机号：长日志里的时间戳/编号误伤可接受，
        // 自动回传只回 sensitive_blocked，本机确认后仍可手动发。
        val digitRun = Regex("""\d(?:[ \-]?\d)*""")
        for (match in digitRun.findAll(text)) {
            val digits = match.value.filter { it.isDigit() }
            if (digits.length >= 13) return true
            if (digits.length == 11 && digits[0] == '1' &&
                digits[1] in '3'..'9'
            ) {
                return true
            }
        }
        val blocks = text.lines().filter { it.isNotBlank() }.map { line ->
            OcrTextBlock(line, MaskRect(0f, 0f, 1f, 1f))
        }
        return runCatching { CodePatternDetector.detect(blocks).isNotEmpty() }
            .getOrDefault(false)
    }

    /**
     * 打码预览：4 位以上数字串整体遮掉（不留首尾位，验证码/卡号
     * 一位不露）；含数字的字母数字串（口令/令牌样式）整体遮掉；
     * 其余长串只留首尾各 2 字保留结构。原文不进日志/审计。
     */
    fun maskForPreview(text: String): String {
        // 先遮含数字的字母数字串（口令样式），再遮纯数字串：
        // 顺序反了口令的字母部分会露出来（如 abc12345 只遮数字）。
        var masked = Regex("""[A-Za-z0-9_\-]{8,}""").replace(text) { match ->
            val raw = match.value
            when {
                raw.any { it.isDigit() } -> "••••"
                raw.length >= 16 -> "${raw.take(2)}••••${raw.takeLast(2)}"
                else -> raw
            }
        }
        masked = Regex("""\d(?:[ \-]?\d){3,}""").replace(masked, "••••")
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
            state = ClipboardPayload.STATE_TEXT,
        )
    }

    /** 无文字可发时的状态载荷（空/不可读/非文字/敏感未自动发）。 */
    fun statePayload(state: String, sensitive: Boolean = false): ClipboardPayload =
        ClipboardPayload(
            text = "",
            sensitive = sensitive,
            sentAtMs = System.currentTimeMillis(),
            state = state,
        )
}
