package app.paralino.android.interop.apps

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 应用情况显示名口径锁定：QQ/微信/抖音中文映射优先，
 * 其次 PackageManager label / 对方回传名，包名只作最后回退，
 * 不以包名为主显示（未运行，本阶段不编译）。
 */
class AppDisplayNamesTest {

    @Test fun knownAppsUseChineseNames() {
        assertEquals("QQ", AppDisplayNames.resolve("com.tencent.mobileqq"))
        assertEquals("微信", AppDisplayNames.resolve("com.tencent.mm"))
        assertEquals("抖音", AppDisplayNames.resolve("com.ss.android.ugc.aweme"))
    }

    @Test fun chineseMappingBeatsLabelAndSentPackageName() {
        // 对方系统语言英文 label、或旧包回传包名占位，都显示中文名。
        assertEquals(
            "微信",
            AppDisplayNames.resolve(
                "com.tencent.mm",
                packageManagerLabel = "WeChat",
                sentAppName = "com.tencent.mm",
            ),
        )
        assertEquals(
            "抖音",
            AppDisplayNames.resolve("com.ss.android.ugc.aweme", sentAppName = "TikTok"),
        )
    }

    @Test fun otherAppsUsePackageManagerLabel() {
        assertEquals(
            "高德地图",
            AppDisplayNames.resolve(
                "com.autonavi.minimap",
                packageManagerLabel = "高德地图",
            ),
        )
    }

    @Test fun sentNameUsedWhenNoLabel() {
        assertEquals(
            "相机",
            AppDisplayNames.resolve("com.android.camera", sentAppName = "相机"),
        )
    }

    @Test fun packageNameOnlyAsLastFallback() {
        assertEquals(
            "com.example.unknown",
            AppDisplayNames.resolve("com.example.unknown"),
        )
        // label/回传名为空或就是包名时不冒充名称，仍回退包名。
        assertEquals(
            "com.example.unknown",
            AppDisplayNames.resolve(
                "com.example.unknown",
                packageManagerLabel = " ",
                sentAppName = "com.example.unknown",
            ),
        )
    }
}
