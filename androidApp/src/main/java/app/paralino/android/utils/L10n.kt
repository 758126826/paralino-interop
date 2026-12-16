package app.paralino.android.utils

import androidx.appcompat.app.AppCompatDelegate
import java.util.Locale

/**
 * 硬编码中文文案的英文出口（第七十阶段：英文版零中文残留）。
 *
 * 背景：互通界面有五千余条硬编码中文字符串，逐条抽
 * strings.xml 不现实，故统一经 [t]/[tp] 出口：中文界面
 * 原样返回（零行为变化）；非中文界面查 [L10nEn] 词典
 * 返回英文。词典由本地 NLLB 模型批量英译 + 术语表校正
 * 生成，键为中文原文（模板字符串按片段拆分后逐段译，
 * 变量原样拼接）。用户输入、备注、对方昵称等不经此
 * 出口，不会被翻译。
 *
 * 判定口径：以 AppCompat per-app locale 为准（与
 * AppLanguageManager 同源）；未设置时看系统 locale。
 * zh 开头走中文，其余语言走英文词典（硬编码文案只有
 * 中英两版，非中文用户看英文好过看中文）。
 *
 * 兜底：词典未命中时做最长片段替换（服务端/旧版本
 * 回传的中文状态文案也能译掉大半）；仍残留的中文
 * 片段逐字剥离，保证英文界面不出现中文——宁可句子
 * 略残缺，也不留中文残留。逻辑型中文（打码关键词、
 * 坐标解析标签、与服务端约定的确认词等）不经此出口，
 * 在调用处保持原文。
 */
object L10n {

    private val hanRegex = Regex("[\\u4e00-\\u9fff]")

    /** 当前是否走英文词典。每次现查，语言切换重建后即生效。 */
    fun isEnglish(): Boolean {
        val locales = AppCompatDelegate.getApplicationLocales()
        val language = if (!locales.isEmpty) {
            locales[0]?.language
        } else {
            Locale.getDefault().language
        }
        return language != "zh"
    }

    /** 单条硬编码文案出口。中文界面原样返回。 */
    fun t(text: String): String {
        if (!isEnglish() || !hanRegex.containsMatchIn(text)) return text
        L10nEn.map[text]?.let { return it }
        return fallback(text)
    }

    /**
     * 模板字符串出口：片段与变量交替传入，中文片段逐段
     * 译、变量原样 toString 拼接。中文界面与原模板等价。
     */
    fun tp(vararg parts: Any?): String =
        parts.joinToString("") { it?.toString() ?: "null" }

    /**
     * 未命中兜底：按词典键长降序做片段替换（只用长度
     * >=2 的键，避免单字误伤），最后剥离仍残留的中文
     * 字符并收拾多余空格/标点。
     */
    private fun fallback(text: String): String {
        var result = text
        for ((zh, en) in L10nEn.byLengthDesc) {
            if (zh.length >= 2 && result.contains(zh)) {
                result = result.replace(zh, en)
            }
        }
        if (hanRegex.containsMatchIn(result)) {
            result = result.replace(hanRegex, "")
                .replace(Regex("[ \\t]{2,}"), " ")
                .replace("()", "")
                .replace("（）", "")
                .trim()
        }
        return result.ifBlank { text.filterNot { hanRegex.matches(it.toString()) }.trim() }
    }
}
