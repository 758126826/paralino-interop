package app.paralino.android.interop.presence

import org.junit.Assert.assertEquals
import org.junit.Test

/** 静止误判回归：室内漂移报速/精度差/坐标圈内打转都判静止。 */
class MotionClassifierTest {

    @Test fun indoorDriftSpeedStaysStill() {
        val c = MotionClassifier()
        var state: MotionState? = null
        // 静止漂移报速 0.4–0.6 m/s（1.4–2.2 km/h）持续 30 秒。
        for (i in 0..6) {
            state = c.update(
                speedMps = 0.4f + (i % 3) * 0.1f,
                altitudeM = null,
                capturedAtMs = i * 5_000L,
                accuracyM = 20f,
            )
        }
        assertEquals(TransportMode.STILL, state!!.transport)
    }

    @Test fun poorAccuracyLowSpeedDoesNotBecomeWalk() {
        val c = MotionClassifier()
        c.update(0.1f, null, 0L, 10f)
        c.update(0.1f, null, 5_000L, 10f)
        var state: MotionState? = null
        // 精度 80 米、报速 1.4 m/s：漂移不可信，保持静止。
        for (i in 1..6) {
            state = c.update(1.4f, null, 5_000L + i * 5_000L, 80f)
        }
        assertEquals(TransportMode.STILL, state!!.transport)
    }

    @Test fun speedAccuracySubtracted() {
        val c = MotionClassifier()
        var state: MotionState? = null
        for (i in 0..6) {
            state = c.update(
                speedMps = 1.2f, altitudeM = null,
                capturedAtMs = i * 5_000L, accuracyM = 15f,
                speedAccuracyMps = 0.8f,
            )
        }
        assertEquals(TransportMode.STILL, state!!.transport)
    }

    @Test fun anchoredCoordinatesOverrideDriftSpeed() {
        val c = MotionClassifier()
        var state: MotionState? = null
        // 坐标在精度圈内打转、报速却有 1.5 m/s：锚点判静止。
        for (i in 0..6) {
            state = c.update(
                speedMps = 1.5f, altitudeM = null,
                capturedAtMs = i * 5_000L, accuracyM = 30f,
                lat = 35.0 + (i % 2) * 0.00005,
                lng = 114.0 + (i % 3) * 0.00005,
            )
        }
        assertEquals(TransportMode.STILL, state!!.transport)
    }

    @Test fun realWalkStillDetected() {
        val c = MotionClassifier()
        var state: MotionState? = null
        // 真走路 1.4 m/s、精度好、坐标持续移动：15 秒后判走路。
        for (i in 0..8) {
            state = c.update(
                speedMps = 1.4f, altitudeM = null,
                capturedAtMs = i * 5_000L, accuracyM = 8f,
                lat = 35.0 + i * 0.00006, lng = 114.0,
            )
        }
        assertEquals(TransportMode.WALK, state!!.transport)
    }
}
