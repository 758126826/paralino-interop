package app.paralino.android.interop.extras

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务4锁定：对方手机详细信息格式化口径 + 旧版 JSON 兼容
 * （缺新字段 detailVersion=0 明示旧版，不冒充全量）。
 * 对方状态信号锁定：品牌/类别映射、移动归一化、行为推测
 * 纯函数、未同意/未授权明示未提供。
 * 未运行（本阶段不编译），装包前随单测一并跑。
 */
class DeviceStatusSnapshotTest {

    @Test fun oldPeerJsonDefaultsToNoDetail() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString<DeviceStatusSnapshot>(
            """{"batteryPercent":66,"charging":true,"pluggedText":"交流充电",""" +
                """"networkText":"Wi-Fi","capturedAtMs":123}""",
        )
        assertEquals(66, old.batteryPercent)
        assertFalse(old.hasDetail)
        assertFalse(old.hasPeerStatusSignals)
        assertEquals("", old.model)
        assertEquals(0L, old.storageTotalBytes)
        // 旧版缺状态信号：明示旧版本未回传，不冒充未同意/静止。
        assertEquals(
            PeerStatusWire.MOTION_NOT_PROVIDED, old.motionState,
        )
        assertTrue(old.motionText().contains("旧版本"))
        assertTrue(old.altitudeText().contains("旧版本"))
        assertTrue(old.foregroundCategoryText().contains("旧版本"))
        assertNull(old.videoBrowsingHint)
        assertNull(old.altitudeMeters)
    }

    @Test fun newDetailSectionsCoverModelWifiStorage() {
        val snapshot = DeviceStatusSnapshot(
            batteryPercent = 80,
            charging = false,
            networkText = "Wi-Fi",
            detailVersion = 2,
            manufacturer = "samsung",
            brand = "samsung",
            model = "SM-S918B",
            brandLogoKey = "samsung",
            brandDisplayName = "三星",
            screenOn = true,
            motionState = PeerStatusWire.MOTION_STILL,
            speedMps = 0.1f,
            altitudeMeters = 123.4,
            foregroundState = PeerStatusWire.FOREGROUND_PROVIDED,
            foregroundAppCategory = PeerStatusWire.CATEGORY_VIDEO,
            videoBrowsingHint = true,
            screenOrientation = PeerStatusWire.ORIENTATION_LANDSCAPE,
            mediaAudioActive = true,
            androidRelease = "15",
            sdkInt = 35,
            storageTotalBytes = 256L * 1024 * 1024 * 1024,
            storageAvailableBytes = 100L * 1024 * 1024 * 1024,
            ramTotalBytes = 12L * 1024 * 1024 * 1024,
            ramAvailableBytes = 5L * 1024 * 1024 * 1024,
            wifiSsid = "HomeWiFi",
            wifiSignalDbm = -55,
            wifiFrequencyMhz = 5180,
            wifiLinkSpeedMbps = 866,
        )
        assertTrue(snapshot.hasDetail)
        assertTrue(snapshot.hasPeerStatusSignals)
        val sections = snapshot.detailSections()
        assertEquals(
            listOf("手机", "当前状态", "电量", "网络", "存储与内存"),
            sections.map { it.first },
        )
        val flat = sections.flatMap { it.second }.toMap()
        assertEquals("samsung SM-S918B", flat["型号"])
        assertEquals("三星（logo: samsung）", flat["品牌"])
        assertEquals("静止", flat["移动状态"])
        assertEquals("约 123 米", flat["海拔"])
        assertEquals("视频类应用", flat["前台应用类别"])
        assertEquals("有（视频类应用在前台）", flat["视频浏览迹象"])
        assertEquals("横屏", flat["屏幕方向"])
        assertTrue(flat.getValue("行为推测").contains("推测：可能在看视频"))
        assertTrue(flat.getValue("行为推测").contains("不是确定事实"))
        assertEquals("Android 15（API 35）", flat["系统版本"])
        assertEquals("HomeWiFi", flat["Wi-Fi 名称"])
        assertEquals("5 GHz（5180 MHz）", flat["频段"])
        assertEquals("-55 dBm（强）", flat["信号"])
        assertEquals("可用 100.0 GB / 共 256.0 GB", flat["内部存储"])
        assertEquals("可用 5.0 GB / 共 12.0 GB", flat["运行内存"])
    }

    @Test fun wifiSsidMissingIsExplainedNotBlank() {
        val snapshot = DeviceStatusSnapshot(
            networkText = "Wi-Fi",
            detailVersion = 1,
            wifiSsid = "",
        )
        val flat = snapshot.detailSections()
            .flatMap { it.second }.toMap()
        assertTrue(flat.getValue("Wi-Fi 名称").contains("系统未提供"))
    }

    @Test fun formattingHelpers() {
        assertEquals("未知", DeviceStatusSnapshot.humanStorage(0))
        assertEquals(
            "512 MB",
            DeviceStatusSnapshot.humanStorage(512L * 1024 * 1024),
        )
        assertEquals(
            "2.4 GHz（2412 MHz）",
            DeviceStatusSnapshot.wifiBandText(2412),
        )
        assertEquals("很强", DeviceStatusSnapshot.wifiSignalText(-45))
        assertEquals("很弱", DeviceStatusSnapshot.wifiSignalText(-90))
        assertEquals(
            "2 天 3 小时",
            DeviceStatusSnapshot.uptimeText(
                (2L * 24 * 60 + 3L * 60) * 60_000L,
            ),
        )
        assertEquals(
            "45 分钟",
            DeviceStatusSnapshot.uptimeText(45L * 60_000L),
        )
    }

    @Test fun brandLogoMappingPrefersSubBrand() {
        assertEquals(
            BrandLogoMapping.Result("samsung", "三星"),
            BrandLogoMapping.resolve("samsung", "samsung"),
        )
        // 子品牌优先：Redmi 厂商是小米、一加厂商是 OPPO。
        assertEquals(
            "redmi",
            BrandLogoMapping.resolve("Redmi", "Xiaomi").logoKey,
        )
        assertEquals(
            "oneplus",
            BrandLogoMapping.resolve("OnePlus", "OPPO").logoKey,
        )
        assertEquals(
            "honor",
            BrandLogoMapping.resolve("HONOR", "HONOR").logoKey,
        )
        assertEquals(
            "iqoo",
            BrandLogoMapping.resolve("iQOO", "vivo").logoKey,
        )
        val unknown = BrandLogoMapping.resolve("SomeBrand", "")
        assertEquals("unknown", unknown.logoKey)
        assertEquals("SomeBrand", unknown.displayName)
        assertEquals("", BrandLogoMapping.resolve("", "").displayName)
    }

    @Test fun foregroundCategoryKnownPackages() {
        assertEquals(
            PeerStatusWire.CATEGORY_VIDEO,
            ForegroundAppCategories
                .categoryOfPackage("com.ss.android.ugc.aweme"),
        )
        assertEquals(
            PeerStatusWire.CATEGORY_VIDEO,
            ForegroundAppCategories
                .categoryOfPackage("tv.danmaku.bili"),
        )
        assertEquals(
            PeerStatusWire.CATEGORY_SOCIAL,
            ForegroundAppCategories.categoryOfPackage("com.tencent.mm"),
        )
        assertNull(
            ForegroundAppCategories
                .categoryOfPackage("com.example.unknown"),
        )
        assertEquals(
            "视频类应用",
            ForegroundAppCategories
                .categoryText(PeerStatusWire.CATEGORY_VIDEO),
        )
    }

    @Test fun motionSignalNormalization() {
        val now = 1_000_000L
        // 未传入 = 未提供，不冒充静止。
        val notProvided = PeerMotionSignals.normalize(null, now)
        assertEquals(
            PeerStatusWire.MOTION_NOT_PROVIDED, notProvided.motionState,
        )
        assertNull(notProvided.altitudeMeters)
        // 静止/移动二分 + 海拔保留。
        val still = PeerMotionSignals.normalize(
            PeerMotionSignalInput(0.2f, 50.0, "", now - 1_000L), now,
        )
        assertEquals(PeerStatusWire.MOTION_STILL, still.motionState)
        assertEquals(50.0, still.altitudeMeters!!, 0.001)
        val moving = PeerMotionSignals.normalize(
            PeerMotionSignalInput(1.4f, null, "走路", now - 1_000L), now,
        )
        assertEquals(PeerStatusWire.MOTION_MOVING, moving.motionState)
        assertEquals("走路", moving.activityText)
        // 过期整组丢弃。
        val stale = PeerMotionSignals.normalize(
            PeerMotionSignalInput(
                0.1f, 50.0, "",
                now - ExtrasLimits.MOTION_SIGNAL_MAX_AGE_MS - 1L,
            ),
            now,
        )
        assertEquals(PeerStatusWire.MOTION_UNKNOWN, stale.motionState)
        assertNull(stale.speedMps)
        assertNull(stale.altitudeMeters)
        // 速度非法只丢速度，海拔合法保留，状态未知不猜。
        val badSpeed = PeerMotionSignals.normalize(
            PeerMotionSignalInput(Float.NaN, 88.0, "", now), now,
        )
        assertEquals(PeerStatusWire.MOTION_UNKNOWN, badSpeed.motionState)
        assertNull(badSpeed.speedMps)
        assertEquals(88.0, badSpeed.altitudeMeters!!, 0.001)
    }

    @Test fun foregroundNotProvidedReasonsAreDistinct() {
        val noConsent = DeviceStatusSnapshot(detailVersion = 2)
        assertTrue(
            noConsent.foregroundCategoryText().contains("未获应用情况同意"),
        )
        assertTrue(noConsent.videoBrowsingHintText().contains("未提供"))
        val noAccess = DeviceStatusSnapshot(
            detailVersion = 2,
            foregroundState =
                PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_USAGE_ACCESS,
        )
        assertTrue(
            noAccess.foregroundCategoryText()
                .contains("未开启使用情况访问"),
        )
        // 无定位信号传入：移动/海拔明示未提供。
        assertTrue(noConsent.motionText().contains("未提供"))
        assertTrue(noConsent.altitudeText().contains("未提供"))
    }

    @Test fun behaviorInferenceVideoStillLandscape() {
        val snapshot = DeviceStatusSnapshot(
            detailVersion = 2,
            screenOn = true,
            motionState = PeerStatusWire.MOTION_STILL,
            foregroundState = PeerStatusWire.FOREGROUND_PROVIDED,
            foregroundAppCategory = PeerStatusWire.CATEGORY_VIDEO,
            videoBrowsingHint = true,
            screenOrientation = PeerStatusWire.ORIENTATION_LANDSCAPE,
            mediaAudioActive = true,
        )
        val inference = snapshot.behaviorInference()
        assertEquals("可能在看视频", inference.label)
        assertEquals("较高", inference.confidenceText)
        assertTrue(inference.displayText().startsWith("推测："))
        assertTrue(inference.displayText().contains("不是确定事实"))
        // 竖屏静止刷视频、息屏、无前台信号各走各的口径。
        val portrait = snapshot.copy(
            screenOrientation = PeerStatusWire.ORIENTATION_PORTRAIT,
            mediaAudioActive = false,
        ).behaviorInference()
        assertEquals("可能在刷短视频或看视频", portrait.label)
        assertEquals("中等", portrait.confidenceText)
        val screenOff = snapshot.copy(screenOn = false)
            .behaviorInference()
        assertEquals("可能没在用手机", screenOff.label)
        val noForeground = DeviceStatusSnapshot(
            detailVersion = 2,
            screenOn = true,
            motionState = PeerStatusWire.MOTION_STILL,
        ).behaviorInference()
        assertTrue(noForeground.label.contains("无法判断在用什么"))
        assertTrue(
            noForeground.reasons.any { it.contains("未获应用情况同意") },
        )
        val fast = DeviceStatusSnapshot(
            detailVersion = 2,
            screenOn = true,
            motionState = PeerStatusWire.MOTION_MOVING,
            speedMps = 20f,
        ).behaviorInference()
        assertEquals("可能在乘车或快速移动中", fast.label)
    }

    @Test fun orientationOfPure() {
        assertEquals(
            PeerStatusWire.ORIENTATION_LANDSCAPE,
            PeerStatusWire.orientationOf(2, 1080, 2400),
        )
        assertEquals(
            PeerStatusWire.ORIENTATION_PORTRAIT,
            PeerStatusWire.orientationOf(1, 2400, 1080),
        )
        assertEquals(
            PeerStatusWire.ORIENTATION_LANDSCAPE,
            PeerStatusWire.orientationOf(0, 2400, 1080),
        )
        assertEquals(
            PeerStatusWire.ORIENTATION_UNKNOWN,
            PeerStatusWire.orientationOf(0, 0, 0),
        )
    }

    @Test fun peerStatusSignalsRoundTripJson() {
        val json = Json { ignoreUnknownKeys = true }
        val snapshot = DeviceStatusSnapshot(
            detailVersion = 2,
            brandLogoKey = "xiaomi",
            brandDisplayName = "小米",
            motionState = PeerStatusWire.MOTION_MOVING,
            speedMps = 1.4f,
            altitudeMeters = 66.6,
            activityText = "走路",
            foregroundState = PeerStatusWire.FOREGROUND_PROVIDED,
            foregroundAppCategory = PeerStatusWire.CATEGORY_SOCIAL,
            videoBrowsingHint = false,
            screenOrientation = PeerStatusWire.ORIENTATION_PORTRAIT,
            mediaAudioActive = false,
        )
        val decoded = json.decodeFromString<DeviceStatusSnapshot>(
            json.encodeToString(snapshot),
        )
        assertEquals(snapshot, decoded)
    }
}
