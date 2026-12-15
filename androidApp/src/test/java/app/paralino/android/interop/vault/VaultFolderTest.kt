package app.paralino.android.interop.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保险库按类型分文件夹口径锁定（阶段44-3，未运行，本阶段不编译）：
 * 文件夹名唯一且只用小写字母/连字符（作目录名安全）；
 * 展示顺序覆盖全部类型且录制类在前。
 */
class VaultFolderTest {

    @Test fun folderNamesAreUniqueAndPathSafe() {
        val names = VaultItemType.entries.map { it.folderName }
        assertEquals(names.size, names.toSet().size)
        names.forEach { name ->
            assertTrue(name, name.matches(Regex("[a-z]+(-[a-z]+)*")))
        }
        assertEquals("screen-record", VaultItemType.SCREEN_RECORD.folderName)
        assertEquals("camera-record", VaultItemType.CAMERA_RECORD.folderName)
        assertEquals("audio", VaultItemType.AUDIO_RECORD.folderName)
        assertEquals("screenshot", VaultItemType.SCREENSHOT.folderName)
        assertEquals("album", VaultItemType.ALBUM_PHOTO.folderName)
    }

    @Test fun displayOrderCoversAllTypesRecordingsFirst() {
        assertEquals(
            VaultItemType.entries.toSet(),
            VaultItemType.DISPLAY_ORDER.toSet(),
        )
        assertEquals(
            VaultItemType.entries.size,
            VaultItemType.DISPLAY_ORDER.size,
        )
        assertEquals(
            listOf(
                VaultItemType.SCREEN_RECORD,
                VaultItemType.CAMERA_RECORD,
                VaultItemType.AUDIO_RECORD,
            ),
            VaultItemType.DISPLAY_ORDER.take(3),
        )
    }
}
