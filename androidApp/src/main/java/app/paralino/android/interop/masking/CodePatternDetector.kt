package app.paralino.android.interop.masking

/**
 * OCR 文本块：识别出的文字 + 其在帧中的归一化位置。
 * 由 OcrEngine 产出（见 OcrEngine.kt），[CodePatternDetector] 消费。
 * 注意：[text] 是敏感原文的可能载体——只允许在内存中短暂存在供检测，
 * 绝不写入日志、审计、文件或经信令发出；检测完即应释放引用。
 */
data class OcrTextBlock(
    val text: String,
    val rect: MaskRect,
)

/**
 * 敏感文本模式检测器：纯逻辑、无 Android 依赖，可 JVM 单测（见 test/）。
 *
 * 输入 OCR 文本块列表，输出待打码区域列表。区域取整块矩形外扩，
 * 不按字符位置估算子矩形——比例字体下估算不可靠，宁可多盖整行，
 * 不可露出半个数字。
 *
 * 规则（任一命中即打码，误伤方向一律偏向「多打码」，漏检才是事故）：
 * 1. 身份证：18 位（17 数字 + 校验位）+ GB 11643 校验位 + 出生日期合理性。
 * 2. 银行卡：13-19 位数字（允许空格/连字符分组）+ Luhn 校验。
 * 3. 验证码语境：关键词（验证码/校验码/动态码/动态密码/一次性密码/OTP/
 *    verification/passcode/code 等）同块或相邻块内的 4-8 位数字
 *    （允许空格分组，如「482 913」）。
 * 4. 独立 6 位数字串：整块即 6 位、或短文本中的孤立 6 位数字，
 *    带边界与误伤启发（排除 YYYYMM、金额小数、货币符号/量词相邻等）。
 * 5. 密码字段：•/●/* 圆点星号串（≥4），或密码标签附近的字母+数字口令串。
 *
 * 已知边界（如实说明，不包装）：
 * - OCR 本身漏识/错识（把 8 看成 B、把数字拆块）时本层无能为力，
 *   靠敏感应用整屏层兜底；通知栏验证码不在敏感应用内，只能靠本层。
 * - 4-5 位数字无语境时不打码（房间号、年份、价格太常见），
 *   无关键词的短验证码可能漏检——这是误伤与漏检的取舍，写明在此。
 * - 订单号、邮编等 6 位数字会被当验证码打码，属可接受误伤。
 */
object CodePatternDetector {

    /** 中文验证码语境关键词（子串匹配）。 */
    private val CODE_KEYWORDS_ZH = listOf(
        "验证码", "校验码", "动态码", "动态密码", "一次性密码", "一次性口令",
        "短信码", "安全码", "确认码", "登录码", "登陆码", "认证码", "授权码",
        "取件码", "提货码",
    )

    /** 英文验证码语境关键词（词边界匹配，忽略大小写）。code 单独出现也算，偏向多打码。 */
    private val CODE_KEYWORD_EN = Regex(
        """(?i)\b(otp|one[-\s]?time(\s+(password|code|passcode))?|verification|passcode|authentication\s+code|security\s+code|login\s+code|code)\b""",
    )

    /** 密码标签。 */
    private val PASSWORD_LABEL = Regex("""(?i)(密码|口令|password|passwd|pwd)""")

    /** 圆点/星号串：密码框的典型呈现。允许字符间有空格。 */
    private val PASSWORD_DOTS = Regex("""[•●·*](?:\s*[•●·*]){3,}""")

    /** 身份证候选：17 位数字 + 校验位（数字或 X），两侧不得再有数字。 */
    private val ID_CARD_CANDIDATE = Regex("""(?<!\d)(\d{17}[0-9Xx])(?!\d)""")

    /** 数字串（可含空格/连字符分组），首尾必须是数字。银行卡与分组验证码共用扫描。 */
    private val DIGIT_RUN = Regex("""(?<!\d)\d(?:[0-9 \-]*\d)?(?!\d)""")

    /** 孤立 6 位数字：两侧不得是数字或小数点（防金额/版本号截取）。 */
    private val STANDALONE_SIX = Regex("""(?<![\d.])(\d{6})(?![\d.])""")

    /** 4-8 位数字串（验证码语境用）。 */
    private val CODE_DIGITS = Regex("""(?<!\d)(\d{4,8})(?!\d)""")

    /** 口令样式串：6 位以上字母数字符号混合。 */
    private val PASSWORD_TOKEN = Regex("""[A-Za-z0-9!@#$%^&*_\-]{6,}""")

    /** 独立 6 位数字前出现这些符号，多半是金额，不打码。 */
    private val MONEY_PREFIX = setOf('¥', '￥', '$', '€', '£')

    /** 独立 6 位数字后紧跟这些字，多半是日期/数量/金额，不打码。 */
    private val QUANTITY_SUFFIX = setOf(
        '元', '年', '月', '日', '时', '分', '秒', '%', '个', '只', '件', '台', '辆', '套', '人', '次',
    )

    /** 原因优先级：同一块多规则命中时只出一个区域，取优先级最高者记审计类别。 */
    private val PRIORITY = listOf(
        MaskReason.ID_CARD,
        MaskReason.BANK_CARD,
        MaskReason.VERIFICATION_CODE,
        MaskReason.PASSWORD_FIELD,
    )

    /**
     * 检测全部文本块，返回打码区域（按块顺序，矩形已外扩）。
     * 空输入返回空列表——注意这只表示「OCR 没识别到敏感文本」，
     * 调用方不得据此断言画面安全（OCR 失败走 fail-closed，见 DefaultMaskingGate）。
     */
    fun detect(blocks: List<OcrTextBlock>): List<MaskRegion> {
        if (blocks.isEmpty()) return emptyList()
        val normalized = blocks.map { normalize(it.text) }
        // blockIndex -> 命中的最高优先级原因
        val hits = mutableMapOf<Int, MaskReason>()

        fun hit(index: Int, reason: MaskReason) {
            val existing = hits[index]
            if (existing == null || PRIORITY.indexOf(reason) < PRIORITY.indexOf(existing)) {
                hits[index] = reason
            }
        }

        normalized.forEachIndexed { index, text ->
            if (text.isBlank()) return@forEachIndexed

            // 1) 身份证
            for (match in ID_CARD_CANDIDATE.findAll(text)) {
                if (isValidIdCard(match.groupValues[1])) {
                    hit(index, MaskReason.ID_CARD)
                    break
                }
            }

            // 2) 银行卡：扫描数字串，去分隔符后 13-19 位 + Luhn。
            //    身份证号也可能通过 Luhn，靠优先级归 ID_CARD，不重复出区域。
            for (match in DIGIT_RUN.findAll(text)) {
                val digits = match.value.filter { it.isDigit() }
                if (digits.length in 13..19 && digits.any { it != digits[0] } && luhnValid(digits)) {
                    hit(index, MaskReason.BANK_CARD)
                    break
                }
            }

            // 5a) 密码圆点/星号串
            if (PASSWORD_DOTS.containsMatchIn(text)) {
                hit(index, MaskReason.PASSWORD_FIELD)
            }

            // 5b) 密码标签 + 字母数字混合口令串
            if (PASSWORD_LABEL.containsMatchIn(text)) {
                val hasToken = PASSWORD_TOKEN.findAll(text).any { token ->
                    token.value.any { it.isLetter() } && token.value.any { it.isDigit() }
                }
                if (hasToken) hit(index, MaskReason.PASSWORD_FIELD)
            }

            // 4) 独立 6 位数字
            if (isStandaloneSixHit(text)) {
                hit(index, MaskReason.VERIFICATION_CODE)
            }
        }

        // 3) 验证码语境：关键词块同块数字，或相邻块数字。
        normalized.forEachIndexed { index, text ->
            if (!hasCodeKeyword(text)) return@forEachIndexed
            if (containsCodeDigits(text)) {
                hit(index, MaskReason.VERIFICATION_CODE)
            } else {
                // 关键词块本身没数字（如「您的验证码为」一行、「7392」下一行）：
                // 查相邻块（列表相邻或几何相邻），命中则打码那个数字块。
                for (neighbor in neighborIndices(index, blocks)) {
                    if (containsCodeDigits(normalized[neighbor], standaloneOnly = true)) {
                        hit(neighbor, MaskReason.VERIFICATION_CODE)
                    }
                }
            }
        }

        return hits.entries
            .sortedBy { it.key }
            .map { (index, reason) ->
                MaskRegion(rect = blocks[index].rect.expandedByFraction(), reason = reason)
            }
    }

    /** 全角数字/字母/星号转半角，去除零宽字符；不改变语义，只为规则匹配统一。 */
    private fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(
                when (ch) {
                    in '０'..'９' -> '0' + (ch - '０')
                    in 'Ａ'..'Ｚ' -> 'A' + (ch - 'Ａ')
                    in 'ａ'..'ｚ' -> 'a' + (ch - 'ａ')
                    '＊' -> '*'
                    '​', '‌', '‍', '﻿' -> continue
                    else -> ch
                },
            )
        }
        return sb.toString()
    }

    private fun hasCodeKeyword(text: String): Boolean =
        CODE_KEYWORDS_ZH.any { text.contains(it) } || CODE_KEYWORD_EN.containsMatchIn(text)

    /**
     * 文本中是否有 4-8 位验证码样式数字（含空格分组，如「482 913」）。
     * [standaloneOnly] 用于相邻块：要求该块基本就是数字本身（去空格后纯数字
     * 4-8 位，或短文本含孤立数字串），避免把邻居块里的年份/价格误判为验证码。
     */
    private fun containsCodeDigits(text: String, standaloneOnly: Boolean = false): Boolean {
        val trimmed = text.trim()
        if (standaloneOnly) {
            val compact = trimmed.replace(" ", "").replace("-", "")
            if (compact.length in 4..8 && compact.all { it.isDigit() }) return true
            if (trimmed.length > 16) return false
        }
        if (CODE_DIGITS.containsMatchIn(text)) return true
        // 空格/连字符分组的验证码：数字串去分隔符后 4-8 位。
        return DIGIT_RUN.findAll(text).any { match ->
            val digits = match.value.filter { it.isDigit() }
            digits.length in 4..8 && match.value.any { it == ' ' || it == '-' }
        }
    }

    /** 独立 6 位数字规则（含误伤启发）。 */
    private fun isStandaloneSixHit(text: String): Boolean {
        val trimmed = text.trim()
        // 整块即 6 位数字：最典型的验证码大字呈现。YYYYMM 形态除外。
        if (trimmed.length == 6 && trimmed.all { it.isDigit() }) {
            return !looksLikeYearMonth(trimmed)
        }
        // 长段落里的孤立 6 位多半是订单号/编号，不靠本规则（有关键词时语境规则会管）。
        if (trimmed.length > 40) return false
        for (match in STANDALONE_SIX.findAll(text)) {
            val digits = match.groupValues[1]
            if (looksLikeYearMonth(digits)) continue
            val before = text.substring(0, match.range.first).trimEnd().lastOrNull()
            if (before != null && before in MONEY_PREFIX) continue
            val after = text.getOrNull(match.range.last + 1)
            if (after != null && after in QUANTITY_SUFFIX) continue
            return true
        }
        return false
    }

    /** 202612 这类 YYYYMM 不当验证码。 */
    private fun looksLikeYearMonth(sixDigits: String): Boolean {
        val year = sixDigits.substring(0, 4).toIntOrNull() ?: return false
        val month = sixDigits.substring(4, 6).toIntOrNull() ?: return false
        return year in 1900..2099 && month in 1..12
    }

    /** 相邻块：列表前后各一，或几何上贴近（外扩后相交）。 */
    private fun neighborIndices(index: Int, blocks: List<OcrTextBlock>): List<Int> {
        val result = linkedSetOf<Int>()
        if (index > 0) result.add(index - 1)
        if (index < blocks.lastIndex) result.add(index + 1)
        val expanded = blocks[index].rect.expandedByFraction(0.05f, 0.6f)
        blocks.forEachIndexed { i, block ->
            if (i != index && expanded.intersects(block.rect)) result.add(i)
        }
        return result.toList()
    }

    /** Luhn 校验（银行卡号）。 */
    internal fun luhnValid(digits: String): Boolean {
        if (digits.isEmpty() || !digits.all { it.isDigit() }) return false
        var sum = 0
        var doubleIt = false
        for (i in digits.lastIndex downTo 0) {
            var d = digits[i] - '0'
            if (doubleIt) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            doubleIt = !doubleIt
        }
        return sum % 10 == 0
    }

    /**
     * 身份证校验：GB 11643 加权校验位 + 出生日期合理性（年月日范围）。
     * 日期不合理（如月份 13）即使校验位凑巧对上也不判身份证，
     * 降低随机 18 位数字的误伤；真身份证日期必然合理，不会因此漏检。
     */
    internal fun isValidIdCard(candidate: String): Boolean {
        if (candidate.length != 18) return false
        val year = candidate.substring(6, 10).toIntOrNull() ?: return false
        val month = candidate.substring(10, 12).toIntOrNull() ?: return false
        val day = candidate.substring(12, 14).toIntOrNull() ?: return false
        if (year !in 1900..2099 || month !in 1..12) return false
        val daysInMonth = when (month) {
            2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        if (day !in 1..daysInMonth) return false
        val weights = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
        var sum = 0
        for (i in 0 until 17) {
            val d = candidate[i] - '0'
            if (d !in 0..9) return false
            sum += d * weights[i]
        }
        val expected = "10X98765432"[sum % 11]
        return candidate[17].uppercaseChar() == expected
    }
}
