package app.paralino.android.interop.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 修复轮9 备份码密码强度口径锁定。 */
class BackupPasswordPolicyTest {

    private fun weakness(password: String) =
        BackupPasswordPolicy.weakness(password.toCharArray())

    @Test fun tooShortRejected() {
        assertEquals(
            BackupPasswordPolicy.Weakness.TOO_SHORT,
            weakness("Abc123!xyz"),
        )
    }

    @Test fun threeClassesAccepted() {
        assertNull(weakness("Abcdef123456"))
        assertNull(weakness("abcDEF123!@#"))
        assertTrue(
            BackupPasswordPolicy.isAcceptable(
                "MyLove-2026-backup".toCharArray(),
            ),
        )
    }

    @Test fun twoClassesNeedLongPassphrase() {
        assertEquals(
            BackupPasswordPolicy.Weakness.TOO_FEW_CLASSES,
            weakness("abcdefgh1234"),
        )
        // 16 位以上长口令放宽到 2 类。
        assertNull(weakness("correct horse battery"))
    }

    @Test fun repeatedSequenceAndCommonRejected() {
        assertEquals(
            BackupPasswordPolicy.Weakness.REPEATED_CHAR,
            weakness("aaaaaaaaaaaa"),
        )
        assertEquals(
            BackupPasswordPolicy.Weakness.SEQUENCE,
            weakness("abcdefghijkl"),
        )
        assertEquals(
            BackupPasswordPolicy.Weakness.COMMON,
            weakness("mylove123456"),
        )
    }
}
