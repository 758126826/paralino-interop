package app.paralino.android.ui.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTileProbeTest {

    @Test fun probeVerifiedStandardTimeoutIsNotFailure() {
        // 2026-12-15 真机误报：标准图已显示、当前源探活已通，
        // 只是 Idle 10 秒没等到，不得切源或报「还没加载出来」。
        val state = MapTileFallbackState()
        state.effectiveLayer = MapLayer.STANDARD
        state.source = TileSource.PRIMARY
        state.markProbeVerified(MapLayer.STANDARD, TileSource.PRIMARY)

        val treatedAsLoaded = state.onLoadTimeout()

        assertTrue(treatedAsLoaded)
        assertFalse(state.failed)
        assertEquals(MapLayer.STANDARD, state.effectiveLayer)
        assertEquals(TileSource.PRIMARY, state.source)
        assertNull(state.statusText)
        assertNull(state.failureReason)
    }

    @Test fun unverifiedStandardTimeoutStillFallsBack() {
        // 没探通过时超时链照旧：主源超时切备用源，不直接报失败。
        val state = MapTileFallbackState()
        state.effectiveLayer = MapLayer.STANDARD
        state.source = TileSource.PRIMARY

        val treatedAsLoaded = state.onLoadTimeout()

        assertFalse(treatedAsLoaded)
        assertFalse(state.failed)
        assertEquals(TileSource.BACKUP, state.source)
    }

    @Test fun googleTimeoutSwitchShowsLoadingNotFailure() {
        // 谷歌源 45 秒仍未 Idle 才切备源，切源期间只显示加载态，
        // 不报「连接失败/还没加载出来」；真失败原因只进 failureReason。
        val state = MapTileFallbackState()
        state.effectiveLayer = MapLayer.GOOGLE_SATELLITE
        state.source = TileSource.PRIMARY

        val treatedAsLoaded = state.onLoadTimeout(state.loadTimeoutMs())

        assertFalse(treatedAsLoaded)
        assertFalse(state.failed)
        assertEquals(TileSource.BACKUP, state.source)
        assertTrue(state.statusText!!.contains("正在自动切换高德卫星图加载"))
        assertFalse(state.statusText!!.contains("失败"))
        assertTrue(state.failureReason!!.contains("45 秒"))
    }

    @Test fun googleProbeFailureWhileLoadingShowsLoadingNotFailure() {
        // 谷歌探活先失败、瓦片还在加载：只显示加载态，
        // 不置失败、不切源，等加载超时链判定。
        val state = MapTileFallbackState()
        state.effectiveLayer = MapLayer.GOOGLE_SATELLITE
        state.source = TileSource.PRIMARY

        state.onProbeDeferredToLoadTimeout(
            MapLayer.GOOGLE_SATELLITE, TileSource.PRIMARY,
        )

        assertFalse(state.failed)
        assertEquals(TileSource.PRIMARY, state.source)
        assertTrue(state.statusText!!.contains("正在加载谷歌卫星图"))
        assertFalse(state.statusText!!.contains("失败"))
        assertNull(state.failureReason)
    }

    @Test fun lateIdleClearsFailure() {
        // 探活/超时先置失败、地图随后 Idle 显示：失败卡必须撤掉，
        // 不能压在已显示的地图上。
        val state = MapTileFallbackState()
        state.effectiveLayer = MapLayer.STANDARD
        state.source = TileSource.BACKUP
        state.onLoadTimeout()
        assertTrue(state.failed)

        state.onMapLoaded()

        assertFalse(state.failed)
        assertNull(state.failureReason)
        assertNull(state.statusText)
    }
}
