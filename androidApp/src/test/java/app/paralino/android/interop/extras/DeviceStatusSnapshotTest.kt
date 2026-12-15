package app.paralino.android.interop.extras

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务4锁定：对方手机详细信息格式化口径 + 旧版 JSON 兼容
 * （缺新字段 detailVersion=0 明示旧版，不冒充全量）。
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
        assertEquals("", old.model)
        assertEquals(0L, old.storageTotalBytes)
    }

    @Test fun newDetailSectionsCoverModelWifiStorage() {
        val snapshot = DeviceStatusSnapshot(
            batteryPercent = 80,
            charging = false,
            networkText = "Wi-Fi",
            detailVersion = 1,
            manufacturer = "samsung",
            brand = "samsung",
            model = "SM-S918B",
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
        val sections = snapshot.detailSections()
        assertEquals(
            listOf("手机", "电量", "网络", "存储与内存"),
            sections.map { it.first },
        )
        val flat = sections.flatMap { it.second }.toMap()
        assertEquals("samsung SM-S918B", flat["型号"])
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
}
