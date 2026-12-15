package app.paralino.android.ui.settings

import app.paralino.android.interop.standing.StandingValidity
import app.paralino.android.interop.ui.standing.StandingGrantStatus
import app.paralino.android.interop.ui.standing.StandingValidityOption
import app.paralino.android.interop.ui.standing.resolveStandingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 G 新增优化纯逻辑锁定（未运行，本阶段不编译）：
 * 字体档位、临时共享时效、更新检查判定与解析。
 */
class AppearanceExtrasTest {

    @Test fun fontScaleDefaultsToStandard() {
        assertEquals(FontScaleOption.STANDARD, FontScaleOption.fromName(null))
        assertEquals(FontScaleOption.STANDARD, FontScaleOption.fromName("bogus"))
        assertEquals(1.0f, FontScaleOption.STANDARD.scale)
        assertTrue(FontScaleOption.EXTRA_LARGE.scale > FontScaleOption.LARGE.scale)
    }

    @Test fun temporaryValidityTiersMatchCoreDurations() {
        assertEquals(
            StandingValidity.HOUR_1.durationMs,
            StandingValidityOption.ONE_HOUR.durationMillis,
        )
        assertEquals(
            StandingValidity.HOURS_24.durationMs,
            StandingValidityOption.ONE_DAY.durationMillis,
        )
        assertEquals(
            StandingValidity.DAYS_7.durationMs,
            StandingValidityOption.SEVEN_DAYS.durationMillis,
        )
    }

    @Test fun temporaryGrantNotExpiringSoonAtStart() {
        val now = 1_000_000L
        val hourMs = 60L * 60 * 1000
        assertEquals(
            StandingGrantStatus.ACTIVE,
            resolveStandingStatus(now + hourMs, null, now, hourMs),
        )
        assertEquals(
            StandingGrantStatus.EXPIRING_SOON,
            resolveStandingStatus(now + 10 * 60 * 1000, null, now, hourMs),
        )
        assertEquals(
            StandingGrantStatus.EXPIRED,
            resolveStandingStatus(now, null, now, hourMs),
        )
    }

    @Test fun updateEvaluation() {
        val info = AppVersionInfo(
            latestVersionCode = 2,
            latestVersionName = "1.1",
            downloadUrl = "https://example.com/app.apk",
            releaseNotes = "修复",
            minSupportedVersionCode = 2,
        )
        val available = evaluateAppUpdate(1, info)
        assertTrue(available is AppUpdateCheckResult.UpdateAvailable)
        assertTrue(
            (available as AppUpdateCheckResult.UpdateAvailable).forceRecommended,
        )
        assertTrue(evaluateAppUpdate(2, info) is AppUpdateCheckResult.UpToDate)
        assertTrue(evaluateAppUpdate(3, info) is AppUpdateCheckResult.UpToDate)
    }

    @Test fun updateParsingRejectsBadPayloadAndHttpUrl() {
        assertNull(parseAppVersionInfo("not json"))
        assertNull(parseAppVersionInfo("{}"))
        val parsed = parseAppVersionInfo(
            """{"latestVersionCode":5,"latestVersionName":"2.0",""" +
                """"downloadUrl":"http://example.com/a.apk",""" +
                """"releaseNotes":null,"minSupportedVersionCode":null}""",
        )
        assertEquals(5, parsed?.latestVersionCode)
        assertNull(parsed?.downloadUrl)
    }
}
