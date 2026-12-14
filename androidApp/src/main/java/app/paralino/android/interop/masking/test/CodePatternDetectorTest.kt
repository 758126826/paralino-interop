package app.paralino.android.interop.masking.test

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
check(actual == expected) { "用例[$name] 期望 $expected 实际 $actual 输入=${texts.toList()}"}
passed++
println("ok - $name")
}

private fun expectNone(name: String, vararg texts: String) =
expectReasons(name, emptyList(), *texts)

@JvmStatic
fun main(args: Array<String>) {
// ---- 验证码语境 ----
expectReasons(
"中文验证码同块", listOf(MaskReason.VERIFICATION_CODE),
"您的验证码是482913，请勿泄露给他人",
)
expectReasons(
"中文验证码相邻块4位", listOf(MaskReason.VERIFICATION_CODE),
"您的验证码为", "7392",
)
expectReasons(
"动态密码8位", listOf(MaskReason.VERIFICATION_CODE),
"动态密码：12345678，5分钟内有效",
)
expectReasons(
"验证码空格分组", listOf(MaskReason.VERIFICATION_CODE),
"验证码 482 913",
)
expectReasons(
"OTP英文", listOf(MaskReason.VERIFICATION_CODE),
"Your OTP code is 8841",
)
expectReasons(
"verification英文", listOf(MaskReason.VERIFICATION_CODE),
"Verification code: 102938",
)
expectReasons(
"全角数字验证码", listOf(MaskReason.VERIFICATION_CODE),
"验证码：４８２９１３",
)

// ---- 独立6位 ----
expectReasons(
"独立6位整块", listOf(MaskReason.VERIFICATION_CODE),
"482913",
)
expectReasons(
"独立6位短文本", listOf(MaskReason.VERIFICATION_CODE),
"482913 请查收",
)

// ---- 银行卡 Luhn ----
expectReasons(
"银行卡Luhn对(分组)", listOf(MaskReason.BANK_CARD),
"卡号 4242 4242 4242 4242",
)
expectReasons(
"银行卡Luhn对(银联样式)", listOf(MaskReason.BANK_CARD),
"6222021234567894",
)
expectNone(
"银行卡Luhn错不打码",
"卡号 4242 4242 4242 4241",
)

// ---- 身份证校验位 ----
expectReasons(
"身份证校验位对", listOf(MaskReason.ID_CARD),
"身份证号 11010519491231002X",
)
expectNone(
"身份证校验位错不打码",
"身份证号 110105194912310021",
)

// ---- 普通数字不误伤 ----
expectNone("年份日期", "2026年12月14日")
expectNone("年月YYYYMM", "202612")
expectNone("价格", "价格 ¥1299.00 元")
expectNone("金额6位带小数", "金额 123456.78")
expectNone("货币符号6位", "¥123456")
expectNone("电话11位", "电话 13800138000")
expectNone("电话分组", "138 0013 8000")
expectNone("房间号4位无语境", "房间 1208")
expectNone("普通文本无数字", "今天天气不错，适合出门散步")
expectNone("空输入")

// ---- 密码字段 ----
expectReasons(
"密码圆点", listOf(MaskReason.PASSWORD_FIELD),
"密码 ••••••••",
)
expectReasons(
"密码星号英文标签", listOf(MaskReason.PASSWORD_FIELD),
"Password: ********",
)
expectReasons(
"密码标签加口令串", listOf(MaskReason.PASSWORD_FIELD),
"密码 Abc12345",
)
expectNone("仅密码标签无口令", "请输入密码")

// ---- 区域外扩 ----
val regions = detect("482913")
check(regions.size == 1) { "外扩用例区域数应为1"}
val rect = regions[0].rect
check(rect.left < 0.1f && rect.right > 0.9f && rect.top < 0.1f && rect.bottom > 0.15f) {
"区域应外扩: $rect"
}
check(rect.left >= 0f && rect.top >= 0f && rect.right <= 1f && rect.bottom <= 1f) {
"区域应钳制在0..1: $rect"
}
passed++
println("ok - 区域外扩且钳制")

println("PASS: $passed 个用例全部通过")
}
}
