package app.paralino.android.interop.account

import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 第六十七阶段账号找回纯函数锁定（静态新增，未运行，本阶段不编译）：
 * /account/recover 成功响应解析、找回输入校验（旧密码/邮箱码
 * 可都不填、绑定邮箱与验证码成对、新密码 ≥8 且两次一致）、
 * 通过项与把握中文映射（不回显英文原值、不承诺概率数字）。
 */
class AccountRecoverTest {

    @Test
    fun parseRecoverSuccess() {
        val result = AccountClient.parseRecoverResponse(
            buildJsonObject {
                put("recovered", true)
                put("score", 85)
                put("confidence", "high")
                putJsonArray("factors") {
                    add("account")
                    add("old_password")
                    add("known_device")
                }
            },
        )
        val success = result as RecoverAccountResult.Success
        assertEquals(85, success.score)
        assertEquals("high", success.confidence)
        assertEquals(
            listOf("account", "old_password", "known_device"),
            success.factors,
        )
    }

    @Test
    fun parseRecoverNotRecoveredIsGenericFailure() {
        val result = AccountClient.parseRecoverResponse(
            buildJsonObject {
                put("recovered", false)
                put("score", 30)
            },
        )
        val failed = result as RecoverAccountResult.Failed
        // 通用文案：不回分数明细、不说哪一项不对。
        assertEquals(
            AccountClient.RECOVERY_NOT_ENOUGH_MESSAGE,
            failed.message,
        )
        assertNull(failed.retryAfterSeconds)
    }

    @Test
    fun parseRecoverMissingConfidenceFallsBackByScore() {
        val high = AccountClient.parseRecoverResponse(
            buildJsonObject {
                put("recovered", true)
                put("score", 90)
            },
        ) as RecoverAccountResult.Success
        assertEquals("high", high.confidence)
        assertTrue(high.factors.isEmpty())

        val medium = AccountClient.parseRecoverResponse(
            buildJsonObject {
                put("recovered", true)
                put("score", 65)
                put("confidence", "unknown-value")
            },
        ) as RecoverAccountResult.Success
        assertEquals("medium", medium.confidence)
    }

    @Test
    fun validateRecoverAllowsDeviceAndNetworkOnly() {
        // 旧密码与邮箱码都不填：只靠常用设备 + 常用网络可提交。
        assertNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.PHONE,
                identifier = "13800001234",
                boundEmail = null,
                emailCode = null,
                newPassword = "new-password-1",
                confirmPassword = "new-password-1",
            ),
        )
        assertNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.EMAIL,
                identifier = "name@example.com",
                boundEmail = "name@example.com",
                emailCode = "123456",
                newPassword = "new-password-1",
                confirmPassword = "new-password-1",
            ),
        )
    }

    @Test
    fun validateRecoverRejectsUnpairedBoundEmailAndCode() {
        // 填了绑定邮箱没填验证码。
        assertNotNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.PHONE,
                identifier = "13800001234",
                boundEmail = "name@example.com",
                emailCode = "",
                newPassword = "new-password-1",
                confirmPassword = "new-password-1",
            ),
        )
        // 填了验证码没填绑定邮箱。
        assertNotNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.PHONE,
                identifier = "13800001234",
                boundEmail = "",
                emailCode = "123456",
                newPassword = "new-password-1",
                confirmPassword = "new-password-1",
            ),
        )
        // 绑定邮箱格式不对。
        assertNotNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.PHONE,
                identifier = "13800001234",
                boundEmail = "not-an-email",
                emailCode = "123456",
                newPassword = "new-password-1",
                confirmPassword = "new-password-1",
            ),
        )
    }

    @Test
    fun validateRecoverRejectsBadIdentifierAndNewPassword() {
        assertNotNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.PHONE,
                identifier = "12345",
                boundEmail = null,
                emailCode = null,
                newPassword = "new-password-1",
                confirmPassword = "new-password-1",
            ),
        )
        // 新密码不足 8 位。
        assertNotNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.EMAIL,
                identifier = "name@example.com",
                boundEmail = null,
                emailCode = null,
                newPassword = "short",
                confirmPassword = "short",
            ),
        )
        // 两次新密码不一致。
        assertNotNull(
            AccountClient.validateRecoverInputs(
                type = AccountIdentifierType.EMAIL,
                identifier = "name@example.com",
                boundEmail = null,
                emailCode = null,
                newPassword = "new-password-1",
                confirmPassword = "new-password-2",
            ),
        )
    }

    @Test
    fun recoveryFactorLabelsAreChineseAndDeduped() {
        assertEquals(
            listOf("完整账号", "旧密码", "绑定邮箱验证码", "常用设备", "常用网络"),
            AccountClient.recoveryFactorLabels(
                listOf(
                    "account",
                    "old_password",
                    "bound_email_code",
                    "known_device",
                    "previous_device",
                    "known_network",
                ),
            ),
        )
        // 未知标识不回显英文原值。
        assertEquals("其他验证", AccountClient.recoveryFactorLabel("mystery"))
        assertEquals("把握高", AccountClient.recoveryConfidenceLabel("high"))
        assertEquals("把握中", AccountClient.recoveryConfidenceLabel("medium"))
    }
}
