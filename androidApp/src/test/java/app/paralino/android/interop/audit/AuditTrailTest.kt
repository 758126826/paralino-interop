package app.paralino.android.interop.audit

import app.paralino.android.interop.model.AuditAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 对方操作痕迹口径锁定：结果推导、标识脱敏、本机+中继合并
 * 去重（未运行，本阶段不编译）。
 */
class AuditTrailTest {

    @Test fun resultDerivedFromActionAndDetail() {
        assertEquals(
            "已拒绝",
            AuditTrail.resultOf(AuditAction.REJECTED, "拒绝了相册请求"),
        )
        assertEquals(
            "已保存",
            AuditTrail.resultOf(AuditAction.VAULT_SAVED, "vault.save id=x"),
        )
        assertEquals(
            "失败",
            AuditTrail.resultOf(
                AuditAction.VAULT_SAVED, "vault.save.rejected id=x",
            ),
        )
        assertEquals(
            "等待对方",
            AuditTrail.resultOf(AuditAction.REQUESTED, "发起相册请求"),
        )
        assertEquals(
            "已查看",
            AuditTrail.resultOf(AuditAction.VAULT_VIEWED, "vault.view"),
        )
    }

    @Test fun sanitizeMasksPhoneAndEmailKeepsFileName() {
        val cleaned = AuditTrail.sanitizeText(
            "IMG_20261215.jpg 电话13800138000 邮箱abc@example.com",
        )
        assertFalse(cleaned.contains("13800138000"))
        assertFalse(cleaned.contains("abc@example.com"))
        assertEquals(true, cleaned.contains("IMG_20261215.jpg"))
        assertEquals(true, cleaned.contains("***8000"))
    }

    @Test fun mergeDedupesSameSaveAcrossSources() {
        val local = AuditDisplayEntry(
            id = "1", timestamp = 1_000_000L,
            peerDeviceId = "device-b", scopeWire = "album.read",
            action = AuditAction.VAULT_SAVED, result = "已保存",
            contentRef = "IMG_1.jpg（拍摄 2026-12-15 10:00:00）",
            detail = "对方保存了你的相册内容", source = "local",
        )
        val relay = local.copy(
            id = "2", timestamp = 1_005_000L,
            contentRef = "IMG_1.jpg · 编号尾号abc123",
            detail = "vault.save id=photo-1",
            peerAccountMasked = "手机号 ****8000",
            source = "relay",
        )
        val merged = mergeAuditDisplay(listOf(local), listOf(relay))
        assertEquals(1, merged.size)
        // 保留信息更全的一条（带脱敏账号）。
        assertEquals("手机号 ****8000", merged[0].peerAccountMasked)
    }

    @Test fun mergeKeepsDistinctSaves() {
        fun save(id: String, at: Long, name: String) = AuditDisplayEntry(
            id = id, timestamp = at, peerDeviceId = "device-b",
            scopeWire = "album.read",
            action = AuditAction.VAULT_SAVED, result = "已保存",
            contentRef = name, source = "local",
        )
        val merged = mergeAuditDisplay(
            listOf(
                save("1", 1_000_000L, "IMG_1.jpg"),
                save("2", 1_010_000L, "IMG_2.jpg"),
                save("3", 1_020_000L, "IMG_3.jpg"),
            ),
            emptyList(),
        )
        assertEquals(3, merged.size)
    }

    @Test fun accountMaskedSanitizeKeepsMaskedMasksFull() {
        assertEquals(
            "手机号 ****9023",
            AuditTrail.sanitizeAccountMasked("手机号 ****9023"),
        )
        assertEquals(
            "手机号 ****9023",
            AuditTrail.sanitizeAccountMasked("手机号尾号9023"),
        )
        assertEquals(
            "邮箱 a***@qq.com",
            AuditTrail.sanitizeAccountMasked("a***@qq.com"),
        )
        // 完整标识绝不原样上屏。
        assertEquals(
            "手机号 ****8000",
            AuditTrail.sanitizeAccountMasked("13800138000"),
        )
        assertEquals(
            "邮箱 a***@qq.com",
            AuditTrail.sanitizeAccountMasked("abc@qq.com"),
        )
        assertEquals("", AuditTrail.sanitizeAccountMasked("随便写"))
    }

    @Test fun scopeTitlesCoverRelayExtensions() {
        assertEquals("相册", AuditTrail.scopeTitle("album.read"))
        assertEquals("好友", AuditTrail.scopeTitle("friend"))
        assertEquals("长期授权", AuditTrail.scopeTitle("standing"))
    }
}
