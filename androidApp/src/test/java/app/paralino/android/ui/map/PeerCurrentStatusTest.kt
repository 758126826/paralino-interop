package app.paralino.android.ui.map

import app.paralino.android.interop.apps.AppUsageInfo
import app.paralino.android.interop.apps.AppUsageSnapshot
import app.paralino.android.interop.extras.DeviceStatusSnapshot
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.session.OutgoingSessionUi
import app.paralino.android.interop.session.PeerLocationData
import app.paralino.android.interop.session.SharingUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「对方当前状态」纯逻辑锁定：同意门禁内才显示海拔/移动/
 * 品牌/行为推测；推测必明示「推测/可能 + 依据、不是确定」；
 * 数据过期、精度差、无速度不拿旧数据冒充当前推测；
 * 等待确认/我向对方共享/授权镜像都不产生对方状态。
 */
class PeerCurrentStatusTest {

    private val now = 1_000_000L

    private fun input(
        scopes: Set<ConsentScope>,
        altitudeMeters: Double? = 123.4,
        speedMps: Float? = 1.4f,
        accuracyMeters: Float? = 10f,
        locationCapturedAtMs: Long = now - 5_000L,
        brand: String = "samsung",
        manufacturer: String = "samsung",
        model: String = "SM-S918B",
        screenOn: Boolean? = true,
        keyguardLocked: Boolean? = false,
        charging: Boolean? = false,
        deviceCapturedAtMs: Long = now - 5_000L,
        foregroundAppName: String? = null,
        appsQueriedAtMs: Long = 0L,
    ) = PeerCurrentStatusInput(
        peerDeviceId = "peer1",
        peerName = "家人",
        authorizedScopes = scopes,
        altitudeMeters = altitudeMeters,
        speedMps = speedMps,
        accuracyMeters = accuracyMeters,
        locationCapturedAtMs = locationCapturedAtMs,
        brand = brand,
        manufacturer = manufacturer,
        model = model,
        screenOn = screenOn,
        keyguardLocked = keyguardLocked,
        charging = charging,
        deviceCapturedAtMs = deviceCapturedAtMs,
        foregroundAppName = foregroundAppName,
        appsQueriedAtMs = appsQueriedAtMs,
    )

    @Test fun noAuthorizationShowsNothingAndGuessesNothing() {
        // 输入误带全部字段、无授权范围：逐项门禁不外泄。
        val status = peerCurrentStatus(input(scopes = emptySet()), now)
        assertNull(status.brandLabel)
        assertTrue(status.brandText.contains("未授权"))
        assertTrue(status.altitudeText.contains("未授权"))
        assertTrue(status.movementText.contains("未授权"))
        assertNull(status.isMoving)
        assertNull(status.behaviorGuessText)
        assertTrue(
            status.behaviorGuessUnavailableText!!.contains("不推测"),
        )
    }

    @Test fun authorizedWalkShowsAltitudeMovementAndGuessWithBasis() {
        val status = peerCurrentStatus(
            input(scopes = setOf(ConsentScope.LOCATION_SHARE)),
            now,
        )
        assertTrue(status.altitudeText.contains("约 123 米"))
        assertEquals(true, status.isMoving)
        assertTrue(status.movementText.contains("移动中"))
        // 推测明示：可能 + 依据 + 不是确定。
        assertTrue(status.behaviorGuessText!!.contains("推测"))
        assertTrue(status.behaviorGuessText!!.contains("可能在走路"))
        assertTrue(status.behaviorGuessBasis!!.contains("不是确定"))
        // 没授权设备状态：品牌不显示，哪怕输入带了品牌。
        assertNull(status.brandLabel)
        assertTrue(status.brandText.contains("未授权"))
    }

    @Test fun stillWithScreenOnGuessesUsingPhoneAndShowsBrand() {
        val status = peerCurrentStatus(
            input(
                scopes = setOf(
                    ConsentScope.LOCATION_SHARE,
                    ConsentScope.DEVICE_STATUS,
                    ConsentScope.APPS_USAGE,
                ),
                speedMps = 0.1f,
                foregroundAppName = "微信",
                appsQueriedAtMs = now - 5_000L,
            ),
            now,
        )
        assertEquals(false, status.isMoving)
        assertTrue(status.movementText.contains("静止"))
        assertTrue(status.behaviorGuessText!!.contains("可能正在使用手机"))
        // 前台应用是近似推断，依据里必须带「近似」。
        assertTrue(status.behaviorGuessBasis!!.contains("近似为微信"))
        assertEquals("三星 Samsung", status.brandLabel)
        assertTrue(status.brandText.contains("型号 SM-S918B"))
    }

    @Test fun deviceOnlyScreenOffChargingGuessesChargingIdle() {
        val status = peerCurrentStatus(
            input(
                scopes = setOf(ConsentScope.DEVICE_STATUS),
                screenOn = false,
                keyguardLocked = true,
                charging = true,
            ),
            now,
        )
        // 没授权位置：海拔/移动不显示，推测只凭设备状态并明说。
        assertTrue(status.altitudeText.contains("未授权"))
        assertNull(status.isMoving)
        assertTrue(status.behaviorGuessText!!.contains("充电静置"))
        assertTrue(status.behaviorGuessBasis!!.contains("未用位置数据"))
        assertEquals("三星 Samsung", status.brandLabel)
    }

    @Test fun staleLocationDoesNotGuessCurrentBehavior() {
        val status = peerCurrentStatus(
            input(
                scopes = setOf(ConsentScope.LOCATION_SHARE),
                locationCapturedAtMs = now - 10 * 60_000L,
            ),
            now,
        )
        // 海拔只作最后已知值明示过期，移动/推测不冒充当前。
        assertTrue(status.altitudeText.contains("已过期"))
        assertNull(status.isMoving)
        assertTrue(status.movementText.contains("已过期"))
        assertNull(status.behaviorGuessText)
        assertTrue(
            status.behaviorGuessUnavailableText!!.contains("不推测"),
        )
    }

    @Test fun poorAccuracyAndMissingSpeedDoNotJudgeMovement() {
        val poor = peerCurrentStatus(
            input(
                scopes = setOf(ConsentScope.LOCATION_SHARE),
                accuracyMeters = 200f,
            ),
            now,
        )
        assertNull(poor.isMoving)
        assertTrue(poor.movementText.contains("精度较差"))
        assertNull(poor.behaviorGuessText)

        val noSpeed = peerCurrentStatus(
            input(
                scopes = setOf(ConsentScope.LOCATION_SHARE),
                speedMps = null,
                altitudeMeters = null,
            ),
            now,
        )
        assertNull(noSpeed.isMoving)
        assertTrue(noSpeed.altitudeText.contains("暂无数据"))
        assertNull(noSpeed.behaviorGuessText)
    }

    @Test fun indoorDriftSpeedJudgedStillNotMoving() {
        // 静止漂移报速 0.5 m/s（1.8 km/h）：判静止不判移动。
        val drift = peerCurrentStatus(
            input(
                scopes = setOf(ConsentScope.LOCATION_SHARE),
                speedMps = 0.5f,
            ),
            now,
        )
        assertEquals(false, drift.isMoving)
        assertTrue(drift.movementText.contains("静止"))
        // 精度 80 米的低速不判移动（无法判断）。
        val poor = peerCurrentStatus(
            input(
                scopes = setOf(ConsentScope.LOCATION_SHARE),
                speedMps = 1.4f,
                accuracyMeters = 80f,
            ),
            now,
        )
        assertNull(poor.isMoving)
    }

    @Test fun brandLabelFallbacks() {
        assertEquals("小米 Xiaomi", peerBrandLabel("", "Xiaomi"))
        assertEquals("OPPO", peerBrandLabel("oppo", ""))
        // 未知品牌原样显示，不编造；都空返回 null。
        assertEquals("SomeBrand", peerBrandLabel("SomeBrand", ""))
        assertNull(peerBrandLabel("", ""))
        assertNull(peerBrandLabel("  ", "  "))
    }

    private fun outgoing(
        scope: ConsentScope,
        phase: OutgoingPhase = OutgoingPhase.ACTIVE,
        expiresAtMs: Long = now + 60_000L,
        peerLocation: PeerLocationData? = null,
        deviceStatus: DeviceStatusSnapshot? = null,
        appsSnapshot: AppUsageSnapshot? = null,
    ) = OutgoingSessionUi(
        peerDeviceId = "peer1",
        peerName = "家人",
        scope = scope,
        phase = phase,
        expiresAtMs = expiresAtMs,
        startedAtMs = now - 60_000L,
        peerLocation = peerLocation,
        deviceStatus = deviceStatus,
        appsSnapshot = appsSnapshot,
    )

    @Test fun builderMergesAuthorizedSessionsOfSamePeer() {
        val state = InteropUiState(
            outgoing = mapOf(
                "loc" to outgoing(
                    ConsentScope.LOCATION_SHARE,
                    peerLocation = PeerLocationData(
                        deviceId = "peer1",
                        displayName = "家人",
                        lat = 30.0,
                        lng = 120.0,
                        accuracyMeters = 10f,
                        capturedAtMs = now - 5_000L,
                        speedMps = 0.1f,
                        altitudeMeters = 88.0,
                    ),
                ),
                "dev" to outgoing(
                    ConsentScope.DEVICE_STATUS,
                    deviceStatus = DeviceStatusSnapshot(
                        capturedAtMs = now - 5_000L,
                        detailVersion = 1,
                        brand = "Xiaomi",
                        manufacturer = "Xiaomi",
                        model = "23127PN0CC",
                        screenOn = true,
                        keyguardLocked = false,
                    ),
                ),
                "apps" to outgoing(
                    ConsentScope.APPS_USAGE,
                    appsSnapshot = AppUsageSnapshot(
                        queriedAtMs = now - 5_000L,
                        rangeStartMs = now - 3_600_000L,
                        rangeEndMs = now,
                        currentForeground = AppUsageInfo(
                            packageName = "com.tencent.mm",
                            appName = "微信",
                            lastTimeUsedMs = now - 5_000L,
                            totalTimeInForegroundMs = 60_000L,
                            isCurrentForeground = true,
                        ),
                        recentApps = emptyList(),
                        backgroundApproxApps = emptyList(),
                    ),
                ),
            ),
        )
        val statuses = peerCurrentStatuses(state, now)
        assertEquals(1, statuses.size)
        val status = statuses.single()
        assertTrue(status.altitudeText.contains("约 88 米"))
        assertEquals(false, status.isMoving)
        assertEquals("小米 Xiaomi", status.brandLabel)
        assertTrue(status.behaviorGuessText!!.contains("可能正在使用手机"))
    }

    @Test fun builderIgnoresWaitingSharingMirrorAndExpired() {
        val location = PeerLocationData(
            deviceId = "peer1",
            displayName = "家人",
            lat = 30.0,
            lng = 120.0,
            capturedAtMs = now - 5_000L,
            speedMps = 1.4f,
            altitudeMeters = 88.0,
        )
        val state = InteropUiState(
            // 等待确认不是授权；已过期活跃会话不算。
            outgoing = mapOf(
                "wait" to outgoing(
                    ConsentScope.LOCATION_SHARE,
                    phase = OutgoingPhase.WAITING,
                    peerLocation = location,
                ),
                "expired" to outgoing(
                    ConsentScope.DEVICE_STATUS,
                    expiresAtMs = now - 1L,
                    deviceStatus = DeviceStatusSnapshot(
                        capturedAtMs = now - 5_000L,
                        detailVersion = 1,
                        brand = "samsung",
                    ),
                ),
            ),
            // 我向对方共享不授权我看对方。
            sharing = listOf(
                SharingUi(
                    peerDeviceId = "peer1",
                    peerName = "家人",
                    scope = ConsentScope.LOCATION_SHARE,
                    expiresAtMs = now + 60_000L,
                    saveAllowed = false,
                    startedAtMs = now - 60_000L,
                ),
            ),
            // 授权镜像只亮图标、不是放行依据，不产生对方状态。
            peerStanding = mapOf(
                "peer1" to setOf(
                    ConsentScope.LOCATION_SHARE,
                    ConsentScope.DEVICE_STATUS,
                ),
            ),
        )
        assertTrue(peerCurrentStatuses(state, now).isEmpty())
    }

    @Test fun builderOldDeviceStatusDefaultsDoNotGuess() {
        // 旧版设备状态（detailVersion=0）screenOn 是默认值，
        // 不能拿默认值推测正在用手机；品牌未回传明示未知。
        val state = InteropUiState(
            outgoing = mapOf(
                "dev" to outgoing(
                    ConsentScope.DEVICE_STATUS,
                    deviceStatus = DeviceStatusSnapshot(
                        batteryPercent = 80,
                        charging = false,
                        capturedAtMs = now - 5_000L,
                    ),
                ),
            ),
        )
        val status = peerCurrentStatuses(state, now).single()
        assertNull(status.brandLabel)
        assertTrue(status.brandText.contains("未提供"))
        assertNull(status.behaviorGuessText)
    }
}
