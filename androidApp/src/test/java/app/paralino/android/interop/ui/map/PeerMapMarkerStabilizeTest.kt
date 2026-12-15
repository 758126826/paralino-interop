package app.paralino.android.interop.ui.map

import org.junit.Assert.assertEquals
import org.junit.Test

class PeerMapMarkerStabilizeTest {

    private fun marker(lat: Double, lng: Double) = PeerMapMarker(
        markerId = "peer-1", deviceId = "1", title = "家人",
        lat = lat, lng = lng, accuracyMeters = 30f,
        capturedAtMs = 1_000L,
    )

    @Test fun stillMarkerPinnedToAnchorWithinRadius() {
        val anchor = 35.0 to 114.0
        val (display, newAnchor) = stabilizePeerMarker(
            anchor, marker(35.0001, 114.0001), isStill = true,
        )
        assertEquals(35.0, display.lat, 0.0)
        assertEquals(anchor, newAnchor)
    }

    @Test fun movingOrEscapedMarkerFollows() {
        val anchor = 35.0 to 114.0
        val (moving, _) = stabilizePeerMarker(
            anchor, marker(35.0001, 114.0), isStill = false,
        )
        assertEquals(35.0001, moving.lat, 0.0)
        val (escaped, newAnchor) = stabilizePeerMarker(
            anchor, marker(35.002, 114.0), isStill = true,
        )
        assertEquals(35.002, escaped.lat, 0.0)
        assertEquals(35.002 to 114.0, newAnchor)
    }
}
