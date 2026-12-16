package app.paralino.android.interop.masking.test

import app.paralino.android.utils.L10n

import app.paralino.android.interop.masking.CodePatternDetector
import app.paralino.android.interop.masking.MaskReason
import app.paralino.android.interop.masking.MaskRect
import app.paralino.android.interop.masking.MaskRegion
import app.paralino.android.interop.masking.OcrTextBlock

/**
* CodePatternDetector 纯 JVM 测试（无 Android 依赖）。
*
* 运行方式（CI 或本地有 kotlinc 时）：
* kotlinc MaskingModels.kt CodePatternDetector.kt test/CodePatternDetectorTest.kt \
* -include-runtime -d /tmp/masking-test.jar && java -jar /tmp/masking-test.jar
* 全部通过打印 PASS 并以 0 退出；任一失败抛 AssertionError 并指出用例。
*
* 本机无 kotlinc 时用同目录 mirror_test.py 跑同一批用例验证规则逻辑
* （Python 镜像与本文件用例一一对应，改用例必须两边同步）。
*/
object CodePatternDetectorTest {

private var passed = 0

private fun block(text: String, top: Float = 0.1f): OcrTextBlock =
OcrTextBlock(text, MaskRect(0.1f, top, 0.9f, top + 0.05f))

private fun detect(vararg texts: String): List<MaskRegion> =
CodePatternDetector.detect(texts.mapIndexed { i, t -> block(t, 0.1f + i * 0.08f)})

private fun expectReasons(name: String, expected: List<MaskReason>, vararg texts: String) {
val actual = detect(*texts).map { it.reason}
check(actual == expected) { L10n.tp(L10n.t("用例["), (name), L10n.t("] 期望 "), (expected), L10n.t(" 实际 "), (actual), L10n.t(" 输入="), (texts.toList()))}
passed++
println("ok - $name")
}

private fun expectNone(name: String, vararg texts: String) =
expectReasons(name, emptyList(), *texts)

@JvmStatic
fun main(args: Array<String>) {
// ---- 验证码语境 ----
expectReasons(
L10n.t("中文验证码同块"), listOf(MaskReason.VERIFICATION_CODE),
L10n.t("您的验证码是482913，请勿泄露给他人"),
)
expectReasons(
L10n.t("中文验证码相邻块4位"), listOf(MaskReason.VERIFICATION_CODE),
L10n.t("您的验证码为"), "7392",
)
expectReasons(
L10n.t("动态密码8位"), listOf(MaskReason.VERIFICATION_CODE),
L10n.t("动态密码：12345678，5分钟内有效"),
)
expectReasons(
L10n.t("验证码空格分组"), listOf(MaskReason.VERIFICATION_CODE),
L10n.t("验证码 482 913"),
)
expectReasons(
L10n.t("OTP英文"), listOf(MaskReason.VERIFICATION_CODE),
"Your OTP code is 8841",
)
expectReasons(
L10n.t("verification英文"), listOf(MaskReason.VERIFICATION_CODE),
"Verification code: 102938",
)
expectReasons(
L10n.t("全角数字验证码"), listOf(MaskReason.VERIFICATION_CODE),
L10n.t("验证码：４８２９１３"),
)

// ---- 独立6位 ----
expectReasons(
L10n.t("独立6位整块"), listOf(MaskReason.VERIFICATION_CODE),
"482913",
)
expectReasons(
L10n.t("独立6位短文本"), listOf(MaskReason.VERIFICATION_CODE),
L10n.t("482913 请查收"),
)

// ---- 银行卡 Luhn ----
expectReasons(
L10n.t("银行卡Luhn对(分组)"), listOf(MaskReason.BANK_CARD),
L10n.t("卡号 4242 4242 4242 4242"),
)
expectReasons(
L10n.t("银行卡Luhn对(银联样式)"), listOf(MaskReason.BANK_CARD),
"6222021234567894",
)
expectReasons(
L10n.t("银行卡语境Luhn错也打码"), listOf(MaskReason.BANK_CARD),
L10n.t("卡号 4242 4242 4242 4241"),
)
expectNone(
L10n.t("无语境Luhn错不打码"),
"4242 4242 4242 4241",
)

// ---- 身份证校验位 ----
expectReasons(
L10n.t("身份证校验位对"), listOf(MaskReason.ID_CARD),
L10n.t("身份证号 11010519491231002X"),
)
expectReasons(
L10n.t("身份证语境校验位错也打码"), listOf(MaskReason.ID_CARD),
L10n.t("身份证号 110105194912310021"),
)
expectNone(
L10n.t("无语境身份证校验位错不打码"),
"110105194912310021",
)

// ---- 普通数字不误伤 ----
expectNone(L10n.t("年份日期"), L10n.t("2026年12月14日"))
expectNone(L10n.t("年月YYYYMM"), "202612")
expectNone(L10n.t("价格"), L10n.t("价格 ¥1299.00 元"))
expectReasons(L10n.t("金额语境6位带小数"), listOf(MaskReason.MONEY_AMOUNT), L10n.t("金额 123456.78"))
expectReasons(L10n.t("货币符号大额"), listOf(MaskReason.MONEY_AMOUNT), "¥123456")
expectReasons(L10n.t("电话11位"), listOf(MaskReason.PHONE_NUMBER), L10n.t("电话 13800138000"))
expectReasons(L10n.t("电话分组"), listOf(MaskReason.PHONE_NUMBER), "138 0013 8000")
expectNone(L10n.t("房间号4位无语境"), L10n.t("房间 1208"))
expectNone(L10n.t("普通文本无数字"), L10n.t("今天天气不错，适合出门散步"))
expectNone(L10n.t("空输入"))

// ---- 密码字段 ----
expectReasons(
L10n.t("密码圆点"), listOf(MaskReason.PASSWORD_FIELD),
L10n.t("密码 ••••••••"),
)
expectReasons(
L10n.t("密码星号英文标签"), listOf(MaskReason.PASSWORD_FIELD),
"Password: ********",
)
expectReasons(
L10n.t("密码标签加口令串"), listOf(MaskReason.PASSWORD_FIELD),
L10n.t("密码 Abc12345"),
)
expectNone(L10n.t("仅密码标签无口令"), L10n.t("请输入密码"))


// ---- 手机号/座机（阶段44-5）----
expectReasons(
L10n.t("手机号带国家码"), listOf(MaskReason.PHONE_NUMBER),
"+86 138-0013-8000",
)
expectReasons(
L10n.t("座机区号"), listOf(MaskReason.PHONE_NUMBER),
L10n.t("座机 010-87654321"),
)
expectReasons(
L10n.t("脱敏手机号"), listOf(MaskReason.PHONE_NUMBER),
"138****8000",
)
expectReasons(
L10n.t("电话标签相邻块"), listOf(MaskReason.PHONE_NUMBER),
L10n.t("联系电话"), "87654321",
)
expectNone(L10n.t("非手机号11位"), L10n.t("编号 12345678901"))

// ---- 存款/余额金额（阶段44-5）----
expectReasons(
L10n.t("余额相邻块金额"), listOf(MaskReason.MONEY_AMOUNT),
L10n.t("账户余额"), "12,345.67",
)
expectReasons(
L10n.t("存款万元"), listOf(MaskReason.MONEY_AMOUNT),
L10n.t("定期存款 50万元"),
)
expectReasons(
L10n.t("总资产逗号金额"), listOf(MaskReason.MONEY_AMOUNT),
L10n.t("总资产 ¥1,234,567.89"),
)
expectReasons(
L10n.t("余额脱敏星号"), listOf(MaskReason.MONEY_AMOUNT),
L10n.t("账户余额 ****"),
)
expectReasons(
L10n.t("大额元单位"), listOf(MaskReason.MONEY_AMOUNT),
L10n.t("房价 500万元"),
)
expectNone(L10n.t("小额售价"), L10n.t("售价 99 元"))
expectNone(L10n.t("余额宝年化率"), L10n.t("余额宝7日年化收益率1.85%"))

// ---- 语境补强（阶段44-5）----
expectReasons(
L10n.t("字母数字混合验证码"), listOf(MaskReason.VERIFICATION_CODE),
L10n.t("验证码 Ab3d9F，5分钟内有效"),
)
expectReasons(
L10n.t("支付密码PIN"), listOf(MaskReason.PASSWORD_FIELD),
L10n.t("支付密码 1234"),
)

// ---- 区域外扩 ----
val regions = detect("482913")
check(regions.size == 1) { L10n.t("外扩用例区域数应为1")}
val rect = regions[0].rect
check(rect.left < 0.1f && rect.right > 0.9f && rect.top < 0.1f && rect.bottom > 0.15f) {
L10n.tp(L10n.t("区域应外扩: "), (rect))
}
check(rect.left >= 0f && rect.top >= 0f && rect.right <= 1f && rect.bottom <= 1f) {
L10n.tp(L10n.t("区域应钳制在0..1: "), (rect))
}
passed++
println(L10n.t("ok - 区域外扩且钳制"))

println(L10n.tp("PASS: ", (passed), L10n.t(" 个用例全部通过")))
}
}
