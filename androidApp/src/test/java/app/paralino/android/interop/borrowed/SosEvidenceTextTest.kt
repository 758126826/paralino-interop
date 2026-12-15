package app.paralino.android.interop.borrowed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SOS 警方信息包纯文案锁定（第六十五阶段）：说明必须写清
 * 发送时立即前+后照片、每 5 分钟照片+截图、危险解除亲手
 * 关闭否则继续发送；信息行缺失明示未知不编造。
 */
class SosEvidenceTextTest {

    @Test fun disclosureCoversPhotosScreenshotAndCloseRule() {
        val text = SosEvidenceText.disclosureText("指定群组「家人群」")
        // 去向与目标一致，只发所选群组。
        assertTrue(text.contains("指定群组「家人群」"))
        assertTrue(text.contains("只发到上面选的目标群组"))
        // 发送时立即前+后照片各一张，无视频。
        assertTrue(text.contains("立即自动拍前置、后置照片各一张"))
        assertTrue(text.contains("不录视频"))
        // 每 5 分钟照片+截图，截图需系统授权、拒绝不影响 SOS。
        assertTrue(text.contains("每 5 分钟再拍前置、后置照片各一张"))
        assertTrue(text.contains("截一张手机屏幕"))
        assertTrue(text.contains("系统弹窗里点同意"))
        assertTrue(text.contains("拒绝不影响 SOS 和拍照"))
        // 核心句不弱化：危险解除亲手关闭，否则继续发送。
        assertTrue(text.contains("危险解除后要亲手点「结束 SOS」关闭"))
        assertTrue(
            text.contains(
                "不然 SOS 不关闭期间每隔 5 分钟会继续发送前置、后置照片、" +
                    "屏幕截图和位置等信息",
            ),
        )
        assertTrue(text.contains("用于家人/警方找人"))
        // 用途、保留期、不撤回、失败不阻断、不承诺找到。
        assertTrue(text.contains("必要时提供给警方帮忙找人"))
        assertTrue(text.contains("不能保证一定能找到"))
        assertTrue(text.contains("保留 24 小时后删除"))
        assertTrue(text.contains("已发出的不撤回"))
        assertTrue(text.contains("拍照或截图失败不影响 SOS 本身"))
        // 信息包字段齐全。
        assertTrue(text.contains("当前位置和实时轨迹"))
        assertTrue(text.contains("电量和充电状态"))
        assertTrue(text.contains("网络和 Wi-Fi 名称"))
        assertTrue(text.contains("手机品牌型号和安卓版本"))
        assertTrue(text.contains("脱敏账号和设备尾号"))
    }

    @Test fun infoLinesFullInfo() {
        val lines = SosEvidenceText.infoLines(
            SosInfo(
                deviceBrand = "samsung",
                deviceModel = "SM-S918B",
                androidRelease = "15",
                appVersion = "1.2.3 (45)",
                networkText = "Wi-Fi",
                wifiSsid = "HomeWiFi",
                timeZoneId = "Asia/Shanghai",
                charging = true,
                speedMps = 1.4,
                altitudeMeters = 52.0,
                headingDeg = 90.0,
                locationAgeSec = 12,
                accountMasked = "138****1234",
                deviceTail = "a1b2",
            ),
            batteryPercent = 63,
        )
        val joined = lines.joinToString("\n")
        assertTrue(joined.contains("脱敏账号：138****1234"))
        assertTrue(joined.contains("设备尾号：a1b2"))
        assertTrue(joined.contains("手机：samsung SM-S918B"))
        assertTrue(joined.contains("安卓 15"))
        assertTrue(joined.contains("电量：63% · 充电中"))
        assertTrue(joined.contains("网络：Wi-Fi · Wi-Fi：HomeWiFi"))
        assertTrue(joined.contains("速度：1.4 米/秒"))
        assertTrue(joined.contains("海拔：52 米"))
        assertTrue(joined.contains("方向：90°（正东）"))
        assertTrue(joined.contains("发出时定位点是 12 秒前的"))
        assertTrue(joined.contains("时区：Asia/Shanghai"))
    }

    @Test fun infoLinesMissingFieldsShowUnknownNotFabricated() {
        val lines = SosEvidenceText.infoLines(SosInfo(), batteryPercent = null)
        val joined = lines.joinToString("\n")
        assertTrue(joined.contains("脱敏账号：未知"))
        assertTrue(joined.contains("设备尾号：未知"))
        assertTrue(joined.contains("手机：未知"))
        assertTrue(joined.contains("电量：未知 · 是否充电未知"))
        assertTrue(joined.contains("Wi-Fi：未知"))
        assertTrue(joined.contains("速度：未知"))
        assertTrue(joined.contains("位置年龄：未知"))
    }

    @Test fun infoLinesNullInfoSaysNoPackage() {
        val lines = SosEvidenceText.infoLines(null, batteryPercent = 40)
        assertTrue(lines.first().contains("没带警方信息包"))
        assertTrue(lines.joinToString("\n").contains("电量：40%"))
    }

    @Test fun headingTextEightDirections() {
        assertEquals("正北", SosEvidenceText.headingText(0.0))
        assertEquals("东北", SosEvidenceText.headingText(45.0))
        assertEquals("正东", SosEvidenceText.headingText(90.0))
        assertEquals("正南", SosEvidenceText.headingText(180.0))
        assertEquals("正西", SosEvidenceText.headingText(270.0))
        assertEquals("正北", SosEvidenceText.headingText(359.0))
        assertEquals("正北", SosEvidenceText.headingText(-10.0))
    }

    @Test fun photoButtonTextKindTimeSize() {
        val text = SosEvidenceText.photoButtonText(
            SosEvidencePhoto(
                id = "p1",
                kind = SosEvidenceKind.PHOTO_FRONT,
                sizeBytes = 1536 * 1024,
                sha256 = null,
                capturedAtMs = 1_760_000_000_000,
                uploadedAtMs = null,
            ),
        )
        assertTrue(text.startsWith("看前置照片（"))
        assertTrue(text.contains("1.5 MB"))
        val screenshot = SosEvidenceText.photoButtonText(
            SosEvidencePhoto(
                id = "p2",
                kind = SosEvidenceKind.SCREENSHOT,
                sizeBytes = null,
                sha256 = null,
                capturedAtMs = null,
                uploadedAtMs = null,
            ),
        )
        assertEquals("看屏幕截图（时间未知）", screenshot)
    }

    @Test fun nextRoundAtMsAlignsToStartBoundary() {
        val start = 1_000_000L
        val interval = 5L * 60 * 1000
        // 首轮在发出后 5 分钟。
        assertEquals(start + interval, SosEvidenceText.nextRoundAtMs(start, start, interval))
        assertEquals(
            start + interval,
            SosEvidenceText.nextRoundAtMs(start, start + 60_000, interval),
        )
        // 进程被杀错过轮次：排下一个边界，不补拍旧轮次。
        assertEquals(
            start + 3 * interval,
            SosEvidenceText.nextRoundAtMs(start, start + 2 * interval + 1, interval),
        )
        assertEquals(
            start + 2 * interval,
            SosEvidenceText.nextRoundAtMs(start, start + interval, interval),
        )
    }

    @Test fun sosInfoWireJsonOmitsBlankAndStampedFields() {
        val json = SosInfo(
            deviceBrand = "samsung",
            deviceModel = "",
            charging = false,
            speedMps = 2.0,
            accountMasked = "138****1234",
            deviceTail = "a1b2",
        ).toWireJson()
        assertEquals("samsung", json["deviceBrand"]?.toString()?.trim('"'))
        assertTrue(json["deviceModel"] == null)
        // 服务器盖章字段不回送。
        assertTrue(json["accountMasked"] == null)
        assertTrue(json["deviceTail"] == null)
    }

    @Test fun parseSosInfoTolerantAndEmptyIsNull() {
        assertEquals(null, parseSosInfo(null))
        val parsed = parseSosInfo(
            kotlinx.serialization.json.buildJsonObject {
                put("deviceBrand", kotlinx.serialization.json.JsonPrimitive("xiaomi"))
                put("charging", kotlinx.serialization.json.JsonPrimitive("true"))
                put("speedMps", kotlinx.serialization.json.JsonPrimitive("3.5"))
                put("locationAgeSec", kotlinx.serialization.json.JsonPrimitive(9))
            },
        )
        assertEquals("xiaomi", parsed?.deviceBrand)
        assertEquals(true, parsed?.charging)
        assertEquals(3.5, parsed?.speedMps)
        assertEquals(9L, parsed?.locationAgeSec)
    }
}
