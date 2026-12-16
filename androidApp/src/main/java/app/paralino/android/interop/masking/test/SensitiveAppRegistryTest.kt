package app.paralino.android.interop.masking.test

import app.paralino.android.utils.L10n

import app.paralino.android.interop.masking.SensitiveAppRegistry
import app.paralino.android.interop.masking.SensitiveCategory

/**
 * SensitiveAppRegistry 纯 JVM 测试（无 Android 依赖，阶段44-5 新增）。
 *
 * 运行方式（CI 或本地有 kotlinc 时）：
 * kotlinc MaskingModels.kt SensitiveAppRegistry.kt \
 *   test/SensitiveAppRegistryTest.kt -include-runtime -d /tmp/registry-test.jar \
 *   && java -jar /tmp/registry-test.jar
 * 全部通过打印 PASS 并以 0 退出；任一失败抛 AssertionError 并指出用例。
 * 本机无 kotlinc 时未运行，靠静态核查（与 CodePatternDetectorTest 同口径）。
 */
object SensitiveAppRegistryTest {

    private var passed = 0

    private fun expect(name: String, expected: SensitiveCategory?, pkg: String?) {
        val actual = SensitiveAppRegistry().categoryOf(pkg)
        check(actual == expected) { L10n.tp(L10n.t("用例["), (name), L10n.t("] 期望 "), (expected), L10n.t(" 实际 "), (actual), L10n.t(" 包名="), (pkg)) }
        passed++
        println("ok - $name")
    }

    private fun expectSensitive(name: String, expected: Boolean, pkg: String?) {
        val actual = SensitiveAppRegistry().isSensitive(pkg)
        check(actual == expected) { L10n.tp(L10n.t("用例["), (name), L10n.t("] 期望整屏="), (expected), L10n.t(" 实际 "), (actual), L10n.t(" 包名="), (pkg)) }
        passed++
        println("ok - $name")
    }

    @JvmStatic
    fun main(args: Array<String>) {
        // ---- 已知清单 ----
        expect(L10n.t("支付宝支付类"), SensitiveCategory.PAYMENT, "com.eg.android.alipaygphone")
        expect(L10n.t("工商银行类"), SensitiveCategory.BANK, "com.icbc")
        expect(L10n.t("系统短信类"), SensitiveCategory.SMS, "com.android.mms")
        expect(L10n.t("Google验证器类"), SensitiveCategory.AUTHENTICATOR,
            "com.google.android.apps.authenticator2")
        expect(L10n.t("Google钱包支付类"), SensitiveCategory.PAYMENT,
            "com.google.android.apps.walletnfcrel")
        expect(L10n.t("SamsungPay支付类"), SensitiveCategory.PAYMENT, "com.samsung.android.spay")
        expect(L10n.t("微信社交类"), SensitiveCategory.SOCIAL, "com.tencent.mm")

        // ---- 整屏判定：敏感类整屏，社交默认不整屏，未知不整屏 ----
        expectSensitive(L10n.t("银行整屏"), true, "com.icbc")
        expectSensitive(L10n.t("短信整屏"), true, "com.google.android.apps.messaging")
        expectSensitive(L10n.t("微信默认不整屏靠OCR"), false, "com.tencent.mm")
        expectSensitive(L10n.t("未知应用不整屏"), false, "com.example.notes")
        expectSensitive(L10n.t("包名未知不整屏靠OCR兜底"), false, null)
        expectSensitive(L10n.t("包名空白不整屏"), false, "  ")

        // ---- 关键词启发（清单漏项的第二道防线，阶段44-5 扩充）----
        expect(L10n.t("mbank启发银行"), SensitiveCategory.BANK, "com.example.mbank")
        expect(L10n.t("mobilebank启发银行"), SensitiveCategory.BANK, "com.example.mobilebank")
        expect(L10n.t("ebank启发银行"), SensitiveCategory.BANK, "com.example.ebank")
        expect(L10n.t("unionpay启发支付"), SensitiveCategory.PAYMENT, "com.example.unionpay")
        expect(L10n.t("totp启发验证器"), SensitiveCategory.AUTHENTICATOR, "com.example.totp")
        expect(L10n.t("passkey启发密码管理"), SensitiveCategory.PASSWORD_MANAGER,
            "com.example.passkey")
        expect(L10n.t("sms段启发短信"), SensitiveCategory.SMS, "com.example.sms")
        expect(L10n.t("mms段启发短信"), SensitiveCategory.SMS, "com.example.mms")
        expect(L10n.t("普通应用无启发命中"), null, "com.example.weather")

        println(L10n.tp("PASS: ", (passed), L10n.t(" 个用例全部通过")))
    }
}
