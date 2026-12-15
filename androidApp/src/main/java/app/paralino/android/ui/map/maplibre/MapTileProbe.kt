package app.paralino.android.ui.map.maplibre

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 地图瓦片探活与自动切备用源状态。
 *
 * 页面把 [effectiveLayer] 与 [source] 传给 rememberMapLibreMapState，
 * 并把二者加 reloadNonce 作为 loadAttemptKey 传给
 * GenericMapLibreMapWrapper：每次切源/切图层都重新武装 Idle
 * 超时（高德 10 秒、谷歌慢源 45 秒，见 AmapMapStyle.loadTimeoutMs，
 * 加载中只显示加载态，全部源真失败才报失败）。此前超时只武装一次
 * 且页面 isMapLoaded 首次 Idle 后
 * 永远为 true，切到备用源后备用源再挂死也不会继续切标准图、
 * 不会报失败、没有重试，地图就一直灰空白（2026-12-15 真机）。
 *
 * 失败链：首选源探活失败或加载超时 -> 备用源 -> 卫星类图层再
 * 落标准图（不改用户持久化的图层选择）-> 全部失败置 [failed]，
 * [failureReason] 带具体原因（哪个域名、HTTP 状态码、超时、DNS
 * 解析失败、SSL 失败、明文被拦截等），页面显示原因加重试按钮。
 * 本轮（当前图层）地图已经 Idle 后探活结果不再切源，避免把好
 * 地图重载掉；切图层是新一轮，重新探活、重新计时。
 *
 * Idle 不是「地图已显示」的可靠判据：标准图已正常显示、只是
 * 标记动画/慢瓦片让 Idle 迟迟不来时，10 秒超时曾误报「地图还
 * 没加载出来」（2026-12-15 真机）。故当前源探活已通（模板每个
 * 域名都 2xx）时超时不再切源/报失败；迟到的 Idle 也必须清掉
 * 已置的失败状态，失败卡不能压在已显示的地图上。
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

    /** 最近一次失败的具体原因，给失败卡显示；成功加载后清空。 */
    var failureReason by mutableStateOf<String?>(null)
        internal set

    // 代次：切图层、重试、超时切源后，旧探活结果作废，不回头覆盖。
    internal var generation = 0
    internal var forcePrimaryOnNextProbe = false

    // 已成功 Idle 的代次；只有本代次已加载才忽略迟到的探活结果。
    private var loadedGeneration = -1

    // 探活已通的图层+源：该源瓦片确能取到，地图能显示，
    // Idle 超时只是没等到空闲事件，不切源、不报失败。
    private var probeVerifiedLayer: MapLayer? = null
    private var probeVerifiedSource: TileSource? = null

    internal fun markProbeVerified(layer: MapLayer, source: TileSource) {
        probeVerifiedLayer = layer
        probeVerifiedSource = source
    }

    internal fun clearProbeVerified() {
        probeVerifiedLayer = null
        probeVerifiedSource = null
    }

    private fun isProbeVerifiedCurrent(): Boolean =
        probeVerifiedLayer == effectiveLayer &&
            probeVerifiedSource == source

    internal fun isLoadedFor(generation: Int): Boolean =
        loadedGeneration == generation

    /** 当前图层/源等 Idle 的上限，页面传给 Wrapper 并回传超时回调。 */
    fun loadTimeoutMs(): Long =
        AmapMapStyle.loadTimeoutMs(effectiveLayer, source)

    /**
     * 等 Idle 超时（本轮瓦片慢或失败）时由页面调用：还没切过
     * 备用源就立即切，卫星备用源也超时就落标准图，标准图也
     * 超时才报失败。Wrapper 只在本轮上限（谷歌 45 秒、高德
     * 10 秒）内没等到 Idle 时才
     * 回调，故这里不再用页面 isMapLoaded 拦截——那会让首次
     * 加载成功后所有后续切源的超时都被吞掉。
     *
     * 谷歌源探活先失败也不切源/不报失败（见
     * [onProbeDeferredToLoadTimeout]），等满本超时才切备用。
     *
     * @return true 表示当前源探活已通、按已加载处理（页面据此
     * 置 mapLoaded，相机定位不再干等 Idle）；false 表示已切源
     * 或已报失败，继续等下一轮。失败只在这里（全部源都等满
     * 加载超时）置位，探活失败本身永不报加载失败。
     */
    fun onLoadTimeout(timeoutMs: Long = loadTimeoutMs()): Boolean {
        if (failed) return false
        if (isProbeVerifiedCurrent()) {
            // 当前源探活已通、地图已能显示，只是 Idle 没等到
            // （标记动画、个别慢瓦片都会推迟 Idle）：不切源、
            // 不报「还没加载出来」，清掉过程性提示即可。
            loadedGeneration = generation
            failureReason = null
            val text = statusText
            if (text == null || !text.contains("已自动切换标准图")) {
                statusText = null
            }
            return true
        }
        val reason = AmapMapStyle.sourceLabel(effectiveLayer, source) +
            "瓦片 " + (timeoutMs / 1000) + " 秒内未加载完成"
        generation += 1
        clearProbeVerified()
        when {
            source == TileSource.PRIMARY -> {
                source = TileSource.BACKUP
                failureReason = reason
                statusText = "正在自动切换" +
                    AmapMapStyle.sourceLabel(effectiveLayer, source) +
                    "加载，请稍候…"
            }
            effectiveLayer.isSatellite -> {
                effectiveLayer = MapLayer.STANDARD
                source = TileSource.PRIMARY
                failureReason = reason
                statusText = "正在自动切换标准图加载，请稍候…"
            }
            else -> {
                failed = true
                failureReason = reason
                statusText = "地图还没加载出来：" + reason + "。"
            }
        }
        return false
    }

    /**
     * 地图 Idle 后调用：记下本代次已加载，清掉过程性提示与失败
     * 原因；保留「已自动切换标准图」这类改变了图层的说明，让
     * 用户知道为何看到的不是所选图层。
     */
    fun onMapLoaded() {
        loadedGeneration = generation
        // 迟到的 Idle 说明地图已显示：必须清掉先前探活/超时置的
        // 失败状态，否则失败卡会压在已显示的地图上误报。
        failed = false
        failureReason = null
        val text = statusText ?: return
        when {
            // 超时落标准图后真加载好了：加载态文案转成图层说明保留。
            text.contains("正在自动切换标准图") ->
                statusText = "已自动切换标准图。"
            !text.contains("已自动切换标准图") -> statusText = null
        }
    }

    /**
     * 探活失败但地图还在加载（尤其谷歌慢源：探活单瓦片超时
     * 不等于整图加载失败，瓦片可能正在陆续出来）：只显示
     * 加载态，不切源、不置失败，等加载超时链（onLoadTimeout）
     * 逐源等满后才判定真失败。
     */
    fun onProbeDeferredToLoadTimeout(layer: MapLayer, source: TileSource) {
        if (failed) return
        failureReason = null
        statusText = "正在加载" + AmapMapStyle.sourceLabel(layer, source) +
            "，网络较慢时请稍候…"
    }

    /** 点重试前调用：下一次探活从首选源重新试。 */
    fun prepareRetry() {
        generation += 1
        forcePrimaryOnNextProbe = true
        clearProbeVerified()
        loadedGeneration = -1
        failed = false
        failureReason = null
        statusText = "正在重新加载地图…"
    }
}

/**
 * @param requestedLayer 用户选的图层（主页由卫星开关换算）
 * @param reloadNonce 页面重试时递增，触发重新探活
 */
@Composable
fun rememberMapTileFallback(
    requestedLayer: MapLayer,
    reloadNonce: Int,
): MapTileFallbackState {
    val state = remember { MapTileFallbackState() }

    LaunchedEffect(requestedLayer, reloadNonce) {
        val generation = ++state.generation
        state.effectiveLayer = requestedLayer
        state.clearProbeVerified()
        state.failed = false
        if (state.forcePrimaryOnNextProbe) {
            state.source = TileSource.PRIMARY
            state.forcePrimaryOnNextProbe = false
        }
        if (reloadNonce == 0 && state.statusText?.startsWith("正在重新加载") != true) {
            state.statusText = null
        }

        fun stale(): Boolean =
            generation != state.generation || state.isLoadedFor(generation)

        // 慢加载先显示加载态，不等探活/切源出结果才有提示，更不
        // 提前报失败：3 秒还没探通才显示（快源不闪提示），探活
        // 一出结果（成功/切源/真失败）即被对应文案覆盖或清掉。
        val slowHint = launch {
            delay(3_000L)
            val text = state.statusText
            if (!stale() &&
                (text.isNullOrBlank() || text.startsWith("正在重新加载"))
            ) {
                state.statusText = "正在加载" +
                    AmapMapStyle.sourceLabel(requestedLayer, state.source) +
                    "，网络较慢时请稍候…"
            }
        }
        try {
            // 先探当前源，不通再探另一源；切图层时沿用已验证能通的源，
            // 避免首选源已死时每次切图层都先空白几秒。探活要求模板
            // 用的每个域名都通（见 AmapMapStyle.probeTileUrls）。
            val reasons = mutableListOf<String>()
            val firstSource = state.source
            val first = probeSource(requestedLayer, firstSource)
            if (first == null) {
                if (stale()) return@LaunchedEffect
                state.source = firstSource
                state.markProbeVerified(requestedLayer, firstSource)
                state.statusText = trafficStatusOrNull(requestedLayer, ::stale)
                return@LaunchedEffect
            }
            reasons += first
            if (stale()) return@LaunchedEffect
            // 谷歌慢源探活失败≠加载失败：瓦片可能还在加载，
            // 只显示加载态等满 45 秒加载超时再切备用，不提前
            // 切源、不提示失败（2026-12-16 真机反馈）。
            if (AmapMapStyle.isGoogle(requestedLayer, firstSource)) {
                state.onProbeDeferredToLoadTimeout(
                    requestedLayer, firstSource,
                )
                return@LaunchedEffect
            }

            val secondSource = firstSource.other()
            // 自动切备源期间只显示加载态，备源通了不误报失败原因。
            state.statusText = "正在自动切换" +
                AmapMapStyle.sourceLabel(requestedLayer, secondSource) +
                "加载，请稍候…"
            val second = probeSource(requestedLayer, secondSource)
            if (second == null) {
                if (stale()) return@LaunchedEffect
                state.source = secondSource
                state.markProbeVerified(requestedLayer, secondSource)
                state.failureReason = first
                // 切源加载中只显示加载态，不提示失败/连不上。
                state.statusText = "正在加载" +
                    AmapMapStyle.sourceLabel(requestedLayer, secondSource) +
                    "，请稍候…"
                return@LaunchedEffect
            }
            reasons += second
            if (stale()) return@LaunchedEffect

            // 卫星两个源都不通：落标准图兜底（标准图走另一组域名，可能通）。
            if (requestedLayer.isSatellite) {
                state.statusText = "正在自动切换标准图加载，请稍候…"
                for (candidate in listOf(TileSource.PRIMARY, TileSource.BACKUP)) {
                    val standardReason = probeSource(MapLayer.STANDARD, candidate)
                    if (standardReason == null) {
                        if (stale()) return@LaunchedEffect
                        state.effectiveLayer = MapLayer.STANDARD
                        state.source = candidate
                        state.markProbeVerified(MapLayer.STANDARD, candidate)
                        state.failureReason = reasons.joinToString("；")
                        state.statusText = "正在自动切换标准图加载，请稍候…"
                        return@LaunchedEffect
                    }
                    reasons += standardReason
                    if (stale()) return@LaunchedEffect
                }
            }

            // 探活全失败也不直接报加载失败：地图瓦片可能还在
            // 加载，只显示加载态，等加载超时链逐源等满（真全
            // 失败）才由 onLoadTimeout 置失败卡。
            if (stale()) return@LaunchedEffect
            state.onProbeDeferredToLoadTimeout(
                state.effectiveLayer, state.source,
            )
        } finally {
            slowHint.cancel()
        }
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
    val reason = probeAll(listOf(url), 6_000L)
    if (stale()) return null
    return if (reason == null) {
        null
    } else {
        "正在显示标准底图，路况层加载中（" + reason + "）。"
    }
}

// 探一个源：null 表示可用，否则返回带域名与具体原因的中文说明。
private suspend fun probeSource(layer: MapLayer, source: TileSource): String? {
    val reason = probeAll(
        AmapMapStyle.probeTileUrls(layer, source),
        AmapMapStyle.probeTimeoutMs(layer, source),
    ) ?: return null
    return AmapMapStyle.sourceLabel(layer, source) + "连接失败（" + reason + "）"
}

// 并行探模板用的每个域名，全部 2xx 才算通；任一失败即返回其
// 原因。探活是阻塞 IO，协程取消打不断连接，故用独立作用域：
// 超时后慢连接在后台自己结束，不拖住切源。
private suspend fun probeAll(urls: List<String>, timeoutMs: Long): String? {
    val result = CompletableDeferred<String?>()
    val remaining = AtomicInteger(urls.size)
    val scope = CoroutineScope(Dispatchers.IO)
    urls.forEach { url ->
        scope.launch {
            val reason = probeTile(url, timeoutMs)
            if (reason != null) {
                // 任一域名失败整源不可用，立即返回不等慢的那个。
                result.complete(reason)
            } else if (remaining.decrementAndGet() == 0) {
                result.complete(null)
            }
        }
    }
    return withTimeoutOrNull(timeoutMs) { result.await() }
        ?: "探活超时（" + (timeoutMs / 1000) + " 秒内未返回）"
}

// 单张探活：null 表示 2xx 可用，否则返回具体失败原因。
private fun probeTile(url: String, timeoutMs: Long): String? {
    val host = runCatching { URL(url).host }.getOrDefault(url)
    return try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = timeoutMs.coerceAtMost(8_000L).toInt()
            // 读超时跟总超时走：谷歌镜像首字节可等数秒，5 秒会误判。
            connection.readTimeout = timeoutMs.toInt()
            connection.setRequestProperty("User-Agent", "MyLove Android")
            val code = connection.responseCode
            if (code in 200..299) {
                connection.inputStream.use { it.read(ByteArray(64)) }
                null
            } else {
                host + " 返回 HTTP " + code
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: SocketTimeoutException) {
        host + " 连接超时"
    } catch (e: UnknownHostException) {
        host + " 域名解析失败"
    } catch (e: SSLException) {
        host + " SSL 连接失败（" + (e.message ?: e.javaClass.simpleName) + "）"
    } catch (e: ConnectException) {
        host + " 连接被拒绝"
    } catch (e: IOException) {
        val message = e.message ?: e.javaClass.simpleName
        if (message.contains("Cleartext", ignoreCase = true)) {
            host + " 明文连接被系统拦截"
        } else {
            host + " 网络错误（" + message + "）"
        }
    } catch (e: Exception) {
        host + " 探活异常（" + (e.message ?: e.javaClass.simpleName) + "）"
    }
}
