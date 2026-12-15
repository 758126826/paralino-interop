package app.paralino.android.interop.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 高敏感二次确认范围锁定：只有相册/摄像头（前后）/实时
 * 屏幕/截屏第一次申请点同意后还要二次确认；其余功能维持
 * 原口径点同意直接开始，不被误加一层确认。
 */
class HighSensitivitySecondConfirmTest {

    @Test fun highSensitivityFeaturesRequireSecondConfirm() {
        assertTrue(requiresHighSensitivitySecondConfirm(InteropFeature.ALBUM))
        assertTrue(
            requiresHighSensitivitySecondConfirm(InteropFeature.CAMERA_FRONT),
        )
        assertTrue(
            requiresHighSensitivitySecondConfirm(InteropFeature.CAMERA_BACK),
        )
        assertTrue(
            requiresHighSensitivitySecondConfirm(InteropFeature.SCREEN_LIVE),
        )
        assertTrue(
            requiresHighSensitivitySecondConfirm(InteropFeature.SCREEN_CAPTURE),
        )
    }

    @Test fun otherFeaturesKeepOriginalFlow() {
        assertFalse(requiresHighSensitivitySecondConfirm(InteropFeature.LOCATION))
        assertFalse(requiresHighSensitivitySecondConfirm(InteropFeature.MIC))
        assertFalse(
            requiresHighSensitivitySecondConfirm(InteropFeature.APPS_USAGE),
        )
        assertFalse(
            requiresHighSensitivitySecondConfirm(InteropFeature.DEVICE_STATUS),
        )
        assertFalse(
            requiresHighSensitivitySecondConfirm(InteropFeature.CLIPBOARD),
        )
        assertFalse(
            requiresHighSensitivitySecondConfirm(InteropFeature.FILE_SEND),
        )
        assertFalse(
            requiresHighSensitivitySecondConfirm(InteropFeature.VOICE_MESSAGE),
        )
    }
}
