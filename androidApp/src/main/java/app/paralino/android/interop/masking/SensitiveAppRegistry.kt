package app.paralino.android.interop.masking

/**
 * 敏感应用类别。类别决定默认是否整屏屏蔽（见 [SensitiveAppRegistry]）：
 * - [SMS] 短信、[BANK] 银行、[PAYMENT] 支付、[AUTHENTICATOR] 验证器、
 *   [PASSWORD_MANAGER] 密码管理器：默认整屏屏蔽。这些应用的画面主体
 *   就是验证码/余额/卡号/动态口令，局部打码不可靠，整屏最稳妥。
 * - [SOCIAL] 社交（微信/QQ/Telegram 等）：默认不整屏，靠 OCR 层打码。
 *   理由：社交是共享屏幕时最常停留的画面，整屏屏蔽会让功能基本不可用；
 *   且聊天里的验证码多以文本呈现，OCR 层能覆盖主要风险。
 *   代价如实说明：微信内嵌的微信支付、红包金额等页面与聊天同包名，
 *   包名层无法区分，只能靠 OCR；主人可在设置中把 SOCIAL 改为整屏。
 *   支付宝则不同——其主体就是支付/金融，归 [PAYMENT] 默认整屏。
 */
enum class SensitiveCategory {
    SMS,
    BANK,
    PAYMENT,
    AUTHENTICATOR,
    PASSWORD_MANAGER,
    SOCIAL,
}

/**
 * 敏感应用登记表：已知包名清单 + 包名关键词启发。
 *
 * 维护说明（重要）：包名清单需持续维护——新银行/新支付应用不断出现，
 * 已有应用也可能换包名。清单条目接入时应逐个与应用商店上架信息核对；
 * 关键词启发是清单漏项时的第二道防线，但不能替代清单。
 * 本表只决定「是否整屏」，OCR 层对所有应用一律运行（设置开启时），
 * 清单漏了某个银行应用时仍有 OCR 兜底，反之亦然——多层 fail-safe。
 *
 * 前台包名来源：只能来自 UsageStatsManager 近似推断（见 apps/AppUsageProvider），
 * 推断可能延迟/缺失；拿不到前台包名（null）时本层不整屏，
 * 由 OCR 层 + fail-closed 兜底，绝不能因为「不知道在哪个应用」就放行原文
 * ——OCR 失败时整帧打码正是为此。
 */
class SensitiveAppRegistry(
    /**
     * 哪些类别整屏屏蔽。默认短信/银行/支付/验证器/密码管理器整屏，社交不整屏。
     * 只能由设备主人在本机设置中调整（见 MaskingSettings），对方无权修改。
     */
    private val wholeFrameCategories: Set<SensitiveCategory> = DEFAULT_WHOLE_FRAME_CATEGORIES,
    /** 额外包名→类别（主人手动添加或接入层补充），优先于内置清单与启发。 */
    private val extraPackages: Map<String, SensitiveCategory> = emptyMap(),
    /** 永不整屏的包名（如本应用自身），优先于一切规则。 */
    private val excludedPackages: Set<String> = emptySet(),
) {

    /** 包名所属敏感类别；不敏感或未知返回 null。已知清单优先于关键词启发。 */
    fun categoryOf(packageName: String?): SensitiveCategory? {
        val pkg = packageName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (pkg in excludedPackages) return null
        extraPackages[pkg]?.let { return it }
        KNOWN_PACKAGES[pkg]?.let { return it }
        return heuristicCategory(pkg)
    }

    /**
     * 是否应整屏屏蔽：类别命中且该类别配置为整屏。
     * 社交类默认返回 false（靠 OCR），主人改配置后可为 true。
     */
    fun isSensitive(packageName: String?): Boolean {
        val category = categoryOf(packageName) ?: return false
        return category in wholeFrameCategories
    }

    /**
     * 包名关键词启发：清单未收录时，按包名片段猜测类别。
     * 偏向多屏蔽（误伤一个普通应用整屏，好过漏掉一个银行应用），
     * 但短关键词（pay/otp）要求片段以其开头或整段相等，
     * 避免误伤含子串的普通包名。已知社交包名已在清单层先行返回，
     * 不会被启发误判（例如 Telegram 包名不含敏感词，本就安全）。
     */
    private fun heuristicCategory(pkg: String): SensitiveCategory? {
        val segments = pkg.split('.')
        fun segmentContains(keyword: String): Boolean = segments.any { it.contains(keyword) }
        fun segmentStartsWith(keyword: String): Boolean =
            segments.any { it == keyword || it.startsWith(keyword) }

        return when {
            segmentContains("authenticator") || segmentStartsWith("otp") ||
                segmentContains("totp") ||
                segmentContains("twofactor") || segmentContains("2fa") ->
                SensitiveCategory.AUTHENTICATOR

            segmentContains("password") || segmentContains("passwd") ||
                segmentContains("passkey") ||
                segmentContains("keepass") || segmentContains("bitwarden") ->
                SensitiveCategory.PASSWORD_MANAGER

            segmentContains("bank") || segmentContains("mbank") ||
                segmentContains("mobilebank") || segmentContains("ebank") ||
                segmentContains("netbank") ->
                SensitiveCategory.BANK

            segmentContains("wallet") || segmentContains("payment") ||
                segmentStartsWith("pay") || segmentContains("alipay") ||
                segmentContains("unionpay") ->
                SensitiveCategory.PAYMENT

            segmentStartsWith("sms") || segmentStartsWith("mms") ||
                (segmentContains("messaging") && segmentContains("sms")) ->
                SensitiveCategory.SMS

            else -> null
        }
    }

    companion object {
        val DEFAULT_WHOLE_FRAME_CATEGORIES: Set<SensitiveCategory> = setOf(
            SensitiveCategory.SMS,
            SensitiveCategory.BANK,
            SensitiveCategory.PAYMENT,
            SensitiveCategory.AUTHENTICATOR,
            SensitiveCategory.PASSWORD_MANAGER,
        )

        /**
         * 已知包名清单（小写）。国内外主流，持续维护中；
         * 接入/发版前逐个核对商店包名，勿凭记忆新增未经核对的条目。
         */
        private val KNOWN_PACKAGES: Map<String, SensitiveCategory> = buildMap {
            // ---- 短信 ----
            put("com.android.mms", SensitiveCategory.SMS) // AOSP/多家国产 ROM 系统短信
            put("com.google.android.apps.messaging", SensitiveCategory.SMS) // Google Messages
            put("com.samsung.android.messaging", SensitiveCategory.SMS) // 三星信息
            put("com.huawei.message", SensitiveCategory.SMS) // 华为信息
            put("com.miui.smsextra", SensitiveCategory.SMS) // 小米短信扩展
            put("com.coloros.mms", SensitiveCategory.SMS) // OPPO/一加信息
            put("com.vivo.mms", SensitiveCategory.SMS) // vivo 信息（部分机型）

            // ---- 支付/金融 ----
            put("com.eg.android.alipaygphone", SensitiveCategory.PAYMENT) // 支付宝
            put("com.unionpay", SensitiveCategory.PAYMENT) // 云闪付
            put("com.paypal.android.p2pmobile", SensitiveCategory.PAYMENT) // PayPal
            put("com.venmo", SensitiveCategory.PAYMENT) // Venmo
            put("com.squareup.cash", SensitiveCategory.PAYMENT) // Cash App
            put("com.revolut.revolut", SensitiveCategory.PAYMENT) // Revolut
            put("com.transferwise.android", SensitiveCategory.PAYMENT) // Wise
            put("com.google.android.apps.walletnfcrel", SensitiveCategory.PAYMENT) // Google 钱包
            put("com.samsung.android.spay", SensitiveCategory.PAYMENT) // Samsung Pay

            // ---- 银行（国内主流）----
            put("com.icbc", SensitiveCategory.BANK) // 工商银行
            put("com.chinamworld.main", SensitiveCategory.BANK) // 建设银行
            put("com.android.bankabc", SensitiveCategory.BANK) // 农业银行
            put("com.chinamworld.bocmbci", SensitiveCategory.BANK) // 中国银行
            put("com.bankcomm.bankcomm", SensitiveCategory.BANK) // 交通银行
            put("cmb.pb", SensitiveCategory.BANK) // 招商银行
            put("com.yitong.mbank.psbc", SensitiveCategory.BANK) // 邮储银行
            put("com.spdb.mobilebank.per", SensitiveCategory.BANK) // 浦发银行
            put("cn.com.cmbc.newmbank", SensitiveCategory.BANK) // 民生银行
            put("com.cib.cibmb", SensitiveCategory.BANK) // 兴业银行
            put("com.ecitic.bank.mobile", SensitiveCategory.BANK) // 光大银行
            put("com.pingan.bank", SensitiveCategory.BANK) // 平安银行
            put("com.citicbank.mobilebank", SensitiveCategory.BANK) // 中信银行
            put("com.hxb.mobile.bank", SensitiveCategory.BANK) // 华夏银行

            // ---- 银行（国际主流）----
            put("com.chase.sig.android", SensitiveCategory.BANK) // Chase
            put("com.infonow.bofa", SensitiveCategory.BANK) // Bank of America
            put("com.wf.wellsfargomobile", SensitiveCategory.BANK) // Wells Fargo
            put("com.citi.citimobile", SensitiveCategory.BANK) // Citi
            put("com.konylabs.capitalone", SensitiveCategory.BANK) // Capital One
            put("com.americanexpress.android.acctsvcs.us", SensitiveCategory.BANK) // Amex

            // ---- 验证器 ----
            put("com.google.android.apps.authenticator2", SensitiveCategory.AUTHENTICATOR) // Google Authenticator
            put("com.azure.authenticator", SensitiveCategory.AUTHENTICATOR) // Microsoft Authenticator
            put("com.authy.authy", SensitiveCategory.AUTHENTICATOR) // Authy
            put("com.beemdevelopment.aegis", SensitiveCategory.AUTHENTICATOR) // Aegis
            put("org.liberty.android.freeotpplus", SensitiveCategory.AUTHENTICATOR) // FreeOTP+
            put("com.twofasapp", SensitiveCategory.AUTHENTICATOR) // 2FAS

            // ---- 密码管理器 ----
            put("com.onepassword.android", SensitiveCategory.PASSWORD_MANAGER) // 1Password
            put("com.x8bit.bitwarden", SensitiveCategory.PASSWORD_MANAGER) // Bitwarden
            put("com.lastpass.lpandroid", SensitiveCategory.PASSWORD_MANAGER) // LastPass
            put("com.dashlane", SensitiveCategory.PASSWORD_MANAGER) // Dashlane
            put("com.kunzisoft.keepass.free", SensitiveCategory.PASSWORD_MANAGER) // KeePassDX
            put("io.enpass.app", SensitiveCategory.PASSWORD_MANAGER) // Enpass
            put("com.nordpass.android.app", SensitiveCategory.PASSWORD_MANAGER) // NordPass
            put("proton.android.pass", SensitiveCategory.PASSWORD_MANAGER) // Proton Pass
            put("com.samsung.android.samsungpass", SensitiveCategory.PASSWORD_MANAGER) // Samsung Pass
            // 注意：Google 密码管理器在 com.google.android.gms 内，整屏 GMS 会误伤
            // 大量系统界面，故不收录；其密码列表页靠 OCR 层 + FLAG_SECURE 兜底。

            // ---- 社交（默认不整屏，靠 OCR；主人可改配置整屏）----
            put("com.tencent.mm", SensitiveCategory.SOCIAL) // 微信（含微信支付，包名层无法区分）
            put("com.tencent.mobileqq", SensitiveCategory.SOCIAL) // QQ
            put("com.alibaba.android.rimet", SensitiveCategory.SOCIAL) // 钉钉
            put("com.ss.android.lark", SensitiveCategory.SOCIAL) // 飞书
            put("com.whatsapp", SensitiveCategory.SOCIAL) // WhatsApp
            put("org.telegram.messenger", SensitiveCategory.SOCIAL) // Telegram
            put("org.thoughtcrime.securesms", SensitiveCategory.SOCIAL) // Signal
        }
    }
}
