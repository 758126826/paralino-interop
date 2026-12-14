package app.paralino.android.ui.map.maplibre

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 地图瓦片探活与自动切备用源状态。
 *
 * 页面把 [effectiveLayer] 与 [source] 传给 rememberMapLibreMapState；
 * 探活失败先换源（卫星：谷歌镜像与高德卫星互切；标准与路况底图：
 * 高德 wprd 大字体与 webrd 互切），卫星两源仍失败再自动落到标准图
 * 兜底（不改用户持久化的图层选择），全部失败才置 [failed] 让页面
 * 显示中文重试。地图已经加载出来（Idle 到达）后探活结果不再切源，
 * 避免把好地图重载掉。
 */
class MapTileFallbackState internal constructor() {
    var source by mutableStateOf(TileSource.PRIMARY)
        internal set
    var effectiveLayer by mutableStateOf(MapLayer.SATELLITE)
        internal set
    var statusText by mutableStateOf<String?>(null)
        internal set
    var failed by mutableStateOf(false)
        internal set

    // 代次：切图层、重试、超时切源后，旧探活结果作废，不回头覆盖。
    internal var generation = 0
    internal var forcePrimaryOnNextProbe = false

    /**
     * 等 Idle 超时（瓦片慢或失败）时由页面调用：还没切过备用源就
     * 立即切，卫星备用源也超时就落标准图，标准图也超时才报失败。
     */
    fun onLoadTimeout(isMapLoaded: Boolean) {
        if (isMapLoaded || failed) return
        generation += 1
        when {
            source == TileSource.PRIMARY -> {
                source = TileSource.BACKUP
                statusText = if (effectiveLayer == MapLayer.SATELLITE) {
                    "谷歌卫星图加载较慢，已自动切换高德卫星图…"
                } else {
                    "地图加载较慢，已自动切换备用地图源…"
                }
            }
            effectiveLayer == MapLayer.SATELLITE -> {
                effectiveLayer = MapLayer.STANDARD
                source = TileSource.PRIMARY
                statusText = "卫星图加载失败，已自动切换标准图。"
            }
            else -> {
                failed = true
                statusText = "地图还没加载出来，可能是网络慢或地图瓦片暂时连不上。"
            }
        }
    }

    /**
     * 地图 Idle 后调用：清掉过程性提示（切备用源、加载较慢、重试中），
     * 保留「已自动切换标准图」这类改变了图层的说明，让用户知道为何
     * 看到的不是卫星图。
     */
    fun clearTransientStatus() {
        val text = statusText ?: return
        if (!text.contains("切换标准图")) {
            statusText = null
        }
    }

    /** 点重试前调用：下一次探活从主源重新试。 */
    fun prepareRetry() {
        generation += 1
        forcePrimaryOnNextProbe = true
        failed = false
        statusText = "正在重新加载地图…"
    }
}

/**
 * @param requestedLayer 用户选的图层（主页由卫星开关换算）
 * @param reloadNonce 页面重试时递增，触发重新探活
 * @param isMapLoaded 地图是否已 Idle，探活完成时再查一次
 */
@Composable
fun rememberMapTileFallback(
    requestedLayer: MapLayer,
    reloadNonce: Int,
    isMapLoaded: () -> Boolean,
): MapTileFallbackState {
    val state = remember { MapTileFallbackState() }
    val currentIsMapLoaded by rememberUpdatedState(isMapLoaded)

    LaunchedEffect(requestedLayer, reloadNonce) {
        val generation = ++state.generation
        state.effectiveLayer = requestedLayer
        state.failed = false
        if (state.forcePrimaryOnNextProbe) {
            state.source = TileSource.PRIMARY
            state.forcePrimaryOnNextProbe = false
        }
        if (reloadNonce == 0 && state.statusText?.startsWith("正在重新加载") != true) {
            state.statusText = null
        }

        fun stale(): Boolean =
            generation != state.generation || currentIsMapLoaded()

        // 先探当前源，不通再探另一源；切图层时沿用已验证能通的源，
        // 避免主源已死时每次切图层都先空白几秒。
        val firstSource = state.source
        if (probeAny(
                AmapMapStyle.probeTileUrls(requestedLayer, firstSource),
                AmapMapStyle.probeTimeoutMs(requestedLayer, firstSource),
            )) {
            if (stale()) return@LaunchedEffect
            state.source = firstSource
            state.statusText = trafficStatusOrNull(requestedLayer, ::stale)
            return@LaunchedEffect
        }
        if (stale()) return@LaunchedEffect

        val secondSource = firstSource.other()
        if (probeAny(
                AmapMapStyle.probeTileUrls(requestedLayer, secondSource),
                AmapMapStyle.probeTimeoutMs(requestedLayer, secondSource),
            )) {
            if (stale()) return@LaunchedEffect
            state.source = secondSource
            state.statusText = if (requestedLayer == MapLayer.SATELLITE &&
                secondSource == TileSource.BACKUP
            ) {
                "谷歌卫星图连接失败，已自动切换高德卫星图。"
            } else {
                "主地图源连接失败，已自动切换备用地图源。"
            }
            return@LaunchedEffect
        }
        if (stale()) return@LaunchedEffect

        // 卫星两个源都不通：落标准图兜底（标准图走另一组域名，可能通）。
        if (requestedLayer == MapLayer.SATELLITE) {
            for (candidate in listOf(TileSource.PRIMARY, TileSource.BACKUP)) {
                if (probeAny(
                        AmapMapStyle.probeTileUrls(MapLayer.STANDARD, candidate),
                        AmapMapStyle.probeTimeoutMs(MapLayer.STANDARD, candidate),
                    )) {
                    if (stale()) return@LaunchedEffect
                    state.effectiveLayer = MapLayer.STANDARD
                    state.source = candidate
                    state.statusText = "卫星图加载失败，已自动切换标准图。"
                    return@LaunchedEffect
                }
                if (stale()) return@LaunchedEffect
            }
        }

        state.failed = true
        state.statusText = "地图还没加载出来，可能是网络慢或地图瓦片暂时连不上。"
    }

    return state
}

// 路况底图通但路况层不通时只提示，不切源：标准底图照常显示。
private suspend fun trafficStatusOrNull(
    layer: MapLayer,
    stale: () -> Boolean,
): String? {
    if (layer != MapLayer.TRAFFIC) return null
    val url = AmapMapStyle.trafficProbeTileUrl(System.currentTimeMillis())
    val reachable = probeAny(listOf(url))
    if (stale()) return null
    return if (reachable) null else "路况层暂时连不上，已先显示标准底图。"
}

// 并行探（高德两个子域、谷歌单主机一张），任一返回 2xx 即通。
// 总超时由 AmapMapStyle.probeTimeoutMs 给：谷歌镜像实测单瓦片可达
// 8 秒，放宽到 12 秒防误判；高德 6 秒。
// 探活是阻塞 IO，协程取消打不断连接，故用独立作用域加结果信号：
// 任一通立即返回，慢的那个在后台自己超时，不拖住切源。
private suspend fun probeAny(urls: List<String>, timeoutMs: Long = 6_000L): Boolean {
    val result = CompletableDeferred<Boolean>()
    val scope = CoroutineScope(Dispatchers.IO)
    val jobs = urls.map { url ->
        scope.launch {
            if (probeTile(url, timeoutMs)) result.complete(true)
        }
    }
    scope.launch {
        jobs.joinAll()
        result.complete(false)
    }
    val reachable = withTimeoutOrNull(timeoutMs) { result.await() } ?: false
    jobs.forEach { it.cancel() }
    return reachable
}

private fun probeTile(url: String, timeoutMs: Long): Boolean = runCatching {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5_000
        // 读超时跟总超时走：谷歌镜像首字节可等数秒，5 秒会误判失败。
        connection.readTimeout = timeoutMs.toInt()
        connection.setRequestProperty("User-Agent", "MyLove Android")
        if (connection.responseCode in 200..299) {
            connection.inputStream.use { it.read(ByteArray(64)) }
            true
        } else {
            false
        }
    } finally {
        connection.disconnect()
    }
}.getOrDefault(false)
