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
 * 1. 身份证：18 位（17 数字 + 校验位）+ GB 11643 校验位 + 出生日期合理性；
 *    或身份证/证件号标签语境下的 15/18 位证件号式样（校验位被 OCR 错识
 *    时不靠校验位放行，语境本身即强信号）。
 * 2. 银行卡：13-19 位数字（允许空格/连字符分组）+ Luhn 校验；
 *    或卡号/账号标签语境下的 13-19 位数字串（同上，Luhn 错识不放行）。
 * 3. 验证码语境：关键词（验证码/校验码/动态码/动态密码/一次性密码/OTP/
 *    verification/passcode/code 等）同块或相邻块内的 4-8 位数字
 *    （允许空格分组，如「482 913」）或字母+数字混合码（如「Ab3d9F」）。
 * 4. 独立 6 位数字串：整块即 6 位、或短文本中的孤立 6 位数字，
 *    带边界与误伤启发（排除 YYYYMM、金额小数、货币符号/量词相邻等）。
 * 5. 密码字段：•/●/＊ 圆点星号串（≥4），或密码标签附近的口令串/纯数字 PIN。
 * 6. 手机号/座机（阶段44-5 新增）：大陆手机号式样（1[3-9] 开头 11 位，
 *    允许 +86/空格/连字符分组）、座机区号式样、400 号码、脱敏手机号式样，
 *    或电话/手机号标签语境下的 7-15 位号码。
 * 7. 存款/余额金额（阶段44-5 新增）：金融语境（余额/存款/总资产/金额/
 *    可用额度/欠款/理财/零钱等）同块或相邻块内的金额数字（含逗号分组、
 *    小数、万/亿单位）；或无语境的大额货币金额（货币符号/元单位且
 *    ≥10000，或逗号分组金额）。小额价格（如 ¥1299.00）无金融语境不打码。
 *
 * 已知边界（如实说明，不包装）：
 * - OCR 本身漏识/错识（把 8 看成 B、把数字拆块）时本层无能为力，
 *   靠敏感应用整屏层兜底；通知栏验证码不在敏感应用内，只能靠本层。
 * - 4-5 位数字无语境时不打码（房间号、年份、价格太常见），
 *   无关键词的短验证码可能漏检——这是误伤与漏检的取舍，写明在此。
 * - 订单号、邮编等 6 位数字、11 位订单号/时间戳、大额房价车价等
 *   会被当验证码/手机号/金额打码，属可接受误伤（宁多打，不漏放）。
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

    /** 密码标签（含支付/交易密码与 PIN）。 */
    private val PASSWORD_LABEL = Regex("""(?i)(密码|口令|password|passwd|pwd|\bpin\b)""")

    /** 银行卡/账号标签：语境命中时 13-19 位数字串不靠 Luhn 放行。 */
    private val BANK_CARD_LABEL = Regex(
        """(?i)(银行卡|借记卡|信用卡号|卡号|账号|账户号|bank\s*card|card\s*(no|number))""",
    )

    /** 身份证/证件标签：语境命中时 15/18 位证件号式样不靠校验位放行。 */
    private val ID_CARD_LABEL = Regex("""(?i)(身份证|证件号|证件号码|id\s*card)""")

    /** 电话标签：语境命中时 7-15 位号码按手机号/座机打码。 */
    private val PHONE_LABEL = Regex(
        """(?i)(手机号|手机号码|联系电话|联系方式|电话|座机|mobile|phone|tel)""",
    )

    /**
     * 金融金额语境关键词（子串匹配）：同块或相邻块出现金额数字即打码。
     * 「金额」本身也算——付款/转账页的金额就是敏感信息；
     * 普通商品价格行通常写「价格/售价」不写「金额」，误伤可控。
     */
    private val FINANCE_KEYWORDS = listOf(
        "余额", "存款", "存单", "活期", "总资产", "净资产", "资产", "负债",
        "可用金额", "账户金额", "金额", "可用额度", "信用额度", "额度",
        "贷款余额", "欠款", "待还", "理财", "零钱", "花呗", "借呗",
        "工资", "市值", "持仓", "存入", "转入金额", "转出金额",
    )

    /** 座机：区号 0 开头 3-4 位 + 7-8 位号码（连字符/空格分隔）。 */
    private val LANDLINE = Regex("""(?<!\d)0\d{2,3}[- ]\d{7,8}(?!\d)""")

    /** 400/800 号码。 */
    private val HOTLINE = Regex("""(?<!\d)(?:400|800)(?:[- ]?\d{3})(?:[- ]?\d{4})(?!\d)""")

    /** 脱敏手机号式样：138****8000。 */
    private val MASKED_PHONE = Regex("""(?<!\d)1[3-9]\d[*•·]{2,}\d{4}(?!\d)""")

    /**
     * 金额数字 token：逗号分组或普通数字，可带小数与万/亿/元单位。
     * 前后不得是数字/小数点，防从长数字串中间截取。
     */
    private val AMOUNT_TOKEN = Regex(
        """(?<![\d.])(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?\s*(万|亿)?\s*(元|块)?(?![\d.])""",
    )

    /** 货币符号金额：¥12,345.67 / ￥50000 / $1,299 等。 */
    private val CURRENCY_AMOUNT = Regex(
        """[¥￥$€£]\s*(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?\s*(万|亿)?""",
    )

    /** 相邻块整块即金额（余额标签下一行的数字）。 */
    private val STANDALONE_AMOUNT = Regex(
        """^[¥￥$€£]?\s*(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?\s*(?:万|亿)?\s*(?:元|块)?$""",
    )

    /** 脱敏金额星号/圆点串（余额 ****）。 */
    private val MASKED_AMOUNT_STARS = Regex("""[*•·]{2,}""")

    /** 金额 token 后紧跟这些字，多半不是金额（收益率/期限/数量）。 */
    private val NON_AMOUNT_SUFFIX = setOf('%', '年', '月', '日', '天', '个', '次')

    /** 字母+数字混合码 token（验证码语境用，如 Ab3d9F）。 */
    private val ALNUM_TOKEN = Regex("""(?<![A-Za-z0-9])([A-Za-z0-9]{4,8})(?![A-Za-z0-9])""")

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
        MaskReason.PHONE_NUMBER,
        MaskReason.VERIFICATION_CODE,
        MaskReason.MONEY_AMOUNT,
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

            // 1b) 身份证语境：标签 + 15 位（旧证）/18 位证件号式样。
            //     OCR 把一位数字错识时校验位必然不过，靠校验位会漏放整号，
            //     故语境命中不查校验位。无标签的随机 18 位仍走 1) 的校验。
            if (ID_CARD_LABEL.containsMatchIn(text)) {
                val hasIdShape = DIGIT_RUN.findAll(text).any { match ->
                    match.value.filter { it.isDigit() }.length in setOf(15, 18)
                } || ID_CARD_CANDIDATE.containsMatchIn(text)
                if (hasIdShape) hit(index, MaskReason.ID_CARD)
            }

            // 2) 银行卡：扫描数字串，去分隔符后 13-19 位 + Luhn。
            //    身份证号也可能通过 Luhn，靠优先级归 ID_CARD，不重复出区域。
            // 2b) 卡号/账号语境：13-19 位数字串不查 Luhn（错识一位不漏放）。
            val bankLabel = BANK_CARD_LABEL.containsMatchIn(text)
            for (match in DIGIT_RUN.findAll(text)) {
                val digits = match.value.filter { it.isDigit() }
                if (digits.length in 13..19 && digits.any { it != digits[0] } &&
                    (luhnValid(digits) || bankLabel)
                ) {
                    hit(index, MaskReason.BANK_CARD)
                    break
                }
            }

            // 6) 手机号/座机：式样命中即打码，不需要语境。
            if (containsPhoneShape(text)) {
                hit(index, MaskReason.PHONE_NUMBER)
            }

            // 7) 金额：金融语境同块金额，或无语境大额货币金额。
            if (containsMoneyAmount(text)) {
                hit(index, MaskReason.MONEY_AMOUNT)
            }

            // 5a) 密码圆点/星号串
            if (PASSWORD_DOTS.containsMatchIn(text)) {
                hit(index, MaskReason.PASSWORD_FIELD)
            }

            // 5b) 密码标签 + 字母数字混合口令串，或纯数字 PIN（4-8 位）。
            if (PASSWORD_LABEL.containsMatchIn(text)) {
                val hasToken = PASSWORD_TOKEN.findAll(text).any { token ->
                    token.value.any { it.isLetter() } && token.value.any { it.isDigit() }
                }
                if (hasToken || CODE_DIGITS.containsMatchIn(text)) {
                    hit(index, MaskReason.PASSWORD_FIELD)
                }
            }

            // 4) 独立 6 位数字
            if (isStandaloneSixHit(text)) {
                hit(index, MaskReason.VERIFICATION_CODE)
            }
        }

        // 3) 验证码语境：关键词块同块数字/混合码，或相邻块数字/混合码。
        normalized.forEachIndexed { index, text ->
            if (!hasCodeKeyword(text)) return@forEachIndexed
            if (containsCodeDigits(text) || containsAlnumCode(text)) {
                hit(index, MaskReason.VERIFICATION_CODE)
            } else {
                // 关键词块本身没数字（如「您的验证码为」一行、「7392」下一行）：
                // 查相邻块（列表相邻或几何相邻），命中则打码那个数字块。
                for (neighbor in neighborIndices(index, blocks)) {
                    if (containsCodeDigits(normalized[neighbor], standaloneOnly = true) ||
                        isStandaloneAlnumCode(normalized[neighbor])
                    ) {
                        hit(neighbor, MaskReason.VERIFICATION_CODE)
                    }
                }
            }
        }

        // 6b/7b) 电话/金融标签语境：标签块本身没号码/金额时，
        // 查相邻块（「账户余额」一行、「12,345.67」下一行是银行 App 常见排版）。
        normalized.forEachIndexed { index, text ->
            if (PHONE_LABEL.containsMatchIn(text) && !containsPhoneShape(text)) {
                if (containsPhoneDigits(text)) {
                    hit(index, MaskReason.PHONE_NUMBER)
                } else {
                    for (neighbor in neighborIndices(index, blocks)) {
                        if (isStandalonePhoneDigits(normalized[neighbor])) {
                            hit(neighbor, MaskReason.PHONE_NUMBER)
                        }
                    }
                }
            }
            if (hasFinanceKeyword(text) && !containsMoneyAmount(text)) {
                for (neighbor in neighborIndices(index, blocks)) {
                    if (STANDALONE_AMOUNT.matches(normalized[neighbor].trim())) {
                        hit(neighbor, MaskReason.MONEY_AMOUNT)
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
                    '＋' -> '+'
                    '，' -> ','
                    '．' -> '.'
                    '​', '‌', '‍', '﻿' -> continue
                    else -> ch
                },
            )
        }
        return sb.toString()
    }

    private fun hasCodeKeyword(text: String): Boolean =
        CODE_KEYWORDS_ZH.any { text.contains(it) } || CODE_KEYWORD_EN.containsMatchIn(text)

    private fun hasFinanceKeyword(text: String): Boolean =
        FINANCE_KEYWORDS.any { text.contains(it) }

    /** 大陆手机号式样：11 位 1[3-9] 开头，允许 86/0086 国家码前缀（分组已去分隔符）。 */
    private fun isMobileDigits(digits: String): Boolean {
        val national = when {
            digits.length == 11 -> digits
            digits.length == 13 && digits.startsWith("86") -> digits.substring(2)
            digits.length == 15 && digits.startsWith("0086") -> digits.substring(4)
            else -> return false
        }
        return national[0] == '1' && national[1] in '3'..'9'
    }

    /** 无语境手机号/座机式样命中（规则 6）。 */
    private fun containsPhoneShape(text: String): Boolean {
        if (MASKED_PHONE.containsMatchIn(text)) return true
        if (LANDLINE.containsMatchIn(text)) return true
        if (HOTLINE.containsMatchIn(text)) return true
        return DIGIT_RUN.findAll(text).any { match ->
            isMobileDigits(match.value.filter { it.isDigit() })
        }
    }

    /** 电话标签同块号码：7-15 位数字串（座机无区号、国际号码等）。 */
    private fun containsPhoneDigits(text: String): Boolean =
        DIGIT_RUN.findAll(text).any { match ->
            match.value.filter { it.isDigit() }.length in 7..15
        }

    /** 相邻块整块即号码（电话标签下一行）。 */
    private fun isStandalonePhoneDigits(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 24) return false
        if (!trimmed.all { it.isDigit() || it == ' ' || it == '-' || it == '+' }) return false
        return trimmed.count { it.isDigit() } in 7..15
    }

    /** 金额 token 的数值（万/亿换算）；解析失败返回 null。 */
    private fun amountValue(intPart: String, unit: String?): Double? {
        val base = intPart.replace(",", "").toDoubleOrNull() ?: return null
        return when (unit) {
            "万" -> base * 10_000.0
            "亿" -> base * 100_000_000.0
            else -> base
        }
    }

    /**
     * 金额命中（规则 7）：
     * - 金融语境同块：任一金额 token（排除 %/年月日等非金额后缀，
     *   排除纯年份式 4 位整数紧跟年/月），或脱敏星号串（余额 ****）。
     * - 无语境：货币符号金额 ≥10000 或逗号分组；「N元/万元」≥10000；
     *   逗号分组带小数金额 ≥10000（如 123,456.78 的账单式写法）。
     * 小额价格（¥1299.00、售价 99 元）无金融语境不命中。
     */
    private fun containsMoneyAmount(text: String): Boolean {
        if (hasFinanceKeyword(text)) {
            if (MASKED_AMOUNT_STARS.containsMatchIn(text)) return true
            for (match in AMOUNT_TOKEN.findAll(text)) {
                val after = text.getOrNull(match.range.last + 1)
                if (after != null && after in NON_AMOUNT_SUFFIX) {
                    continue
                }
                // 金融语境下连「余额 5」也要盖；但标签里的编号式数字
                // （如「理财产品 3 号」）误伤可接受，方向偏多打码。
                return true
            }
            return false
        }
        for (match in CURRENCY_AMOUNT.findAll(text)) {
            val value = amountValue(match.groupValues[1], match.groupValues[3].takeIf { it.isNotEmpty() })
            if (value != null && (value >= 10_000.0 || match.groupValues[1].contains(","))) {
                return true
            }
        }
        for (match in AMOUNT_TOKEN.findAll(text)) {
            val intPart = match.groupValues[1]
            val hasDecimal = match.groupValues[2].isNotEmpty()
            val unit = match.groupValues[3].takeIf { it.isNotEmpty() }
            val yuan = match.groupValues[4].isNotEmpty()
            val value = amountValue(intPart, unit) ?: continue
            if (yuan && value >= 10_000.0) return true
            if (intPart.contains(",") && hasDecimal && value >= 10_000.0) return true
        }
        return false
    }

    /** 验证码语境的字母+数字混合码（如 Ab3d9F）；纯字母词/纯数字不算本规则。 */
    private fun containsAlnumCode(text: String): Boolean =
        ALNUM_TOKEN.findAll(text).any { match ->
            val token = match.groupValues[1]
            token.any { it.isLetter() } && token.any { it.isDigit() }
        }

    /** 相邻块整块即混合码。 */
    private fun isStandaloneAlnumCode(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.length in 4..8 &&
            trimmed.all { it.isLetterOrDigit() } &&
            trimmed.any { it.isLetter() } && trimmed.any { it.isDigit() }
    }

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
