package app.paralino.android.interop.contact

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 任务 2 本地备注/头像纯逻辑锁定：备注优先、清空恢复原名、
 * 首字、好友/群成员查询键顺序。存储与图片复制走
 * SharedPreferences/文件，不在此测（真机查验清单覆盖）。
 */
class ContactDisplayTest {

    @Test fun remarkWinsOverOriginalName() {
        assertEquals(
            "妈妈",
            ContactDisplay.resolveName("妈妈", "小芳"),
        )
        assertEquals(
            "小芳",
            ContactDisplay.resolveName(null, "小芳"),
        )
        assertEquals(
            "小芳",
            ContactDisplay.resolveName("  ", "小芳"),
        )
        assertEquals(
            "未命名设备",
            ContactDisplay.resolveName(null, null, fallback = "未命名设备"),
        )
        assertEquals(
            "未命名设备",
            ContactDisplay.resolveName("", " ", fallback = "未命名设备"),
        )
    }

    @Test fun sanitizeRemarkTrimsCollapsesAndCaps() {
        assertEquals("妈妈", ContactDisplay.sanitizeRemark("  妈妈  "))
        assertEquals("我 妈妈", ContactDisplay.sanitizeRemark("我\n妈妈"))
        assertEquals("", ContactDisplay.sanitizeRemark("   "))
        assertEquals(
            20,
            ContactDisplay.sanitizeRemark("一".repeat(30)).length,
        )
    }

    @Test fun initialOfTakesFirstCodePoint() {
        assertEquals("妈", ContactDisplay.initialOf("妈妈"))
        assertEquals("A", ContactDisplay.initialOf(" Alice"))
        assertEquals("?", ContactDisplay.initialOf("  "))
        assertEquals("😀", ContactDisplay.initialOf("😀笑脸"))
    }

    @Test fun friendKeysDeviceFirstAccountFallback() {
        assertEquals(
            listOf("device:d1", "device:d2", "account:a1"),
            ContactDisplay.friendKeys("a1", listOf("d1", "d2", "d1", "")),
        )
        assertEquals(
            listOf("account:a1"),
            ContactDisplay.friendKeys("a1", emptyList()),
        )
    }

    @Test fun memberKeysCoverAllDevices() {
        assertEquals(
            listOf("device:d1", "device:d2"),
            ContactDisplay.memberKeys(listOf("d1", "d2", "d1")),
        )
        assertEquals(
            emptyList<String>(),
            ContactDisplay.memberKeys(listOf("", " ")),
        )
    }
}
