package app.paralino.android.ui.map.maplibre

import app.paralino.android.utils.L10n

/**
 * 地图瓦片样式（均为 GCJ-02 坐标系，展示坐标先经 Gcj02 转换）。
 *
 * 默认图源（2026-12-15 真机灰空白后改）：高德卫星快速显示，
 * 谷歌镜像只作可选图层（[MapLayer.GOOGLE_SATELLITE]）与卫星备用源，
 * 不再作默认。真机证据：默认谷歌时 10 秒等不到 Idle，提示切高德
 * 后仍灰空白。curl 实测两源瓦片本身都通（见下），问题在默认选了
 * 慢源、探活覆盖与模板子域不一致、切源后超时不再触发（后两项
 * 见 MapTileProbe / GenericMapLibreMapWrapper）。
 *
 * 图层与源（[TileSource.PRIMARY] 为该图层首选，探活/超时失败切
 * [TileSource.BACKUP]，卫星两源仍失败落标准图，见 MapTileProbe）：
 * - 卫星（默认）：主源高德 webst 影像 style=6（256px）加标注
 *   style=8 scl=2（512px）；备用谷歌卫星混合镜像 512px。
 * - 谷歌（可选层，用户点选才用）：主源谷歌镜像；备用高德卫星。
 * - 标准（及路况底图）：主源高德大字体 wprd ltype=7；备用 webrd。
 * - 路况：标准底图叠 tm.amap.com 实时路况透明层。
 *
 * 子域只用 02/04 两个：MapLibre 对每个瓦片只按哈希选一个模板
 * 域名、失败不换域名重试，模板里放探活没覆盖的子域，死子域的
 * 瓦片就永远灰着。探活（[probeTileUrls]）探的正是模板用的两个
 * 子域且两个都必须通（MapTileProbe 要求全部通过），探活通过即
 * 模板每个域名都验证过。两个子域并行加载足够快。
 *
 * 谷歌镜像模板：`http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000
 * &hl=zh-CN&gl=CN&src=app&x={x}&y={y}&z={z}&s=Galileo&scale=2`，
 * tileSize=512 使 MapLibre 按显示缩放减 1 请求，等价用户原模板
 * x/2、y/2、z-1，512px 图覆盖 2x2 个 256 瓦片、标注大字体。
 * 影像与中文标注已混合，不叠标注层。https 同端口空回复，只能
 * http 明文，靠 network_security_config 只放行该域名与 wprd02/04。
 *
 * 高德大字体标准图：`http://wprd0{2,4}.is.autonavi.com/appmaptile
 * ?lang=zh_cn&size=1&style=7&x={x}&y={y}&z={z}&scl=1&ltype=7`，
 * tileSize=256。ltype=7 大字体渲染，scl=2 时 ltype 被忽略，故
 * 必须 scl=1。备用 webrd style=7 scale=1（https）。
 *
 * curl 实测（本机经代理，耗时含代理开销，只作连通与量级证据；
 * 2026-12-15 本轮复测）：
 * - 谷歌镜像：z3 x6y3 200、66805 字节、2.17 秒、512x512 JPEG；
 *   z12 200、115288 字节、2.53 秒；北京 z14 200、117314 字节、
 *   2.24 秒。空 User-Agent 时 403，okhttp UA 正常 200。
 * - 高德卫星 webst02 style=6：z4 200、11270 字节、1.19-2.01 秒、
 *   256x256 JPEG；北京 z15 200、16665 字节、1.59 秒。标注
 *   webst02 style=8 scl=2：200、55765 字节、1.75 秒、512x512 PNG。
 * - webst01 https 曾连续三次超时（20/20/8 秒无响应），随后三次
 *   200（1.06-1.17 秒）：子域会间歇性挂死，正是模板子域必须与
 *   探活覆盖一致的原因。
 * - wprd01-04 大字体：全部 200、33026 字节、0.31-2.17 秒 PNG；
 *   webrd02 北京 z15：200、16533 字节、1.71 秒。
 * - 路况 tm.amap.com z6 及以上 200，z4、z5 为 404，故路况源
 *   minzoom=6；末尾 t=毫秒时间戳防缓存。
 * - 历史实测（2026-12-14）：webrd style=7 只有 size=1 且 scale=1
 *   返回 200，scale=2、size=2、缺 size、缺 scale 一律 404；webst
 *   卫星 style=6 任何组合都只有 256px。
 *
 * 合规说明（详见 MAP_CHINA.md）：栅格瓦片直连适合验证期；谷歌
 * 镜像为第三方转发源，稳定性与授权均无保证，故只作可选/备用。
 * 正式商用发布前 Young 需申请官方地图 SDK 与 Key，保留审图号
 * 与版权标注。
 */

/** 地图可选图层：标准 / 卫星（高德，默认） / 谷歌（可选） / 路况。 */
enum class MapLayer(val label: String, val storageValue: String) {
    STANDARD(L10n.t("标准"), "standard"),
    SATELLITE(L10n.t("卫星"), "satellite"),
    GOOGLE_SATELLITE(L10n.t("谷歌"), "google_satellite"),
    TRAFFIC(L10n.t("路况"), "traffic"),
    ;

    /** 卫星类图层（标记样式、失败落标准图的判断口径）。 */
    val isSatellite: Boolean
        get() = this == SATELLITE || this == GOOGLE_SATELLITE

    companion object {
        /** 持久化值转图层；无记录或未知值默认高德卫星图。 */
        fun fromStorage(value: String?): MapLayer =
            entries.firstOrNull { it.storageValue == value } ?: SATELLITE
    }
}

/**
 * 瓦片源：[PRIMARY] 为当前图层首选（卫星=高德、谷歌层=谷歌镜像、
 * 标准/路况=wprd 大字体），[BACKUP] 为另一家（卫星=谷歌镜像、
 * 谷歌层=高德卫星、标准/路况=webrd）。探活或加载超时失败整源
 * 切换，见 MapTileProbe。
 */
enum class TileSource {
    PRIMARY,
    BACKUP,
    ;

    fun other(): TileSource = if (this == PRIMARY) BACKUP else PRIMARY
}

object AmapMapStyle {

    // 模板与探活共用的高德子域：只用这两个，探活全覆盖，见类注释。
    private val AMAP_HOSTS = listOf(2, 4)

    // 谷歌卫星混合模板（单主机，tileSize=512，见类注释的坐标换算）。
    private const val GOOGLE_SATELLITE_TILE =
        "\"http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000" +
            "&hl=zh-CN&gl=CN&src=app&x={x}&y={y}&z={z}&s=Galileo&scale=2\""

    // 当前图层/源实际用的瓦片源名称，给界面失败原因用。
    fun sourceLabel(layer: MapLayer, source: TileSource): String =
        when (layer) {
            MapLayer.SATELLITE -> when (source) {
                TileSource.PRIMARY -> L10n.t("高德卫星图")
                TileSource.BACKUP -> L10n.t("谷歌卫星图")
            }
            MapLayer.GOOGLE_SATELLITE -> when (source) {
                TileSource.PRIMARY -> L10n.t("谷歌卫星图")
                TileSource.BACKUP -> L10n.t("高德卫星图")
            }
            MapLayer.STANDARD, MapLayer.TRAFFIC -> when (source) {
                TileSource.PRIMARY -> L10n.t("高德标准图")
                TileSource.BACKUP -> L10n.t("高德备用标准图")
            }
        }

    // 该图层/源是否走谷歌镜像（探活超时口径）。
    /** 该图层/源是否走谷歌镜像（探活/加载口径共用）。 */
    fun isGoogle(layer: MapLayer, source: TileSource): Boolean =
        (layer == MapLayer.SATELLITE && source == TileSource.BACKUP) ||
            (layer == MapLayer.GOOGLE_SATELLITE && source == TileSource.PRIMARY)

    // 标准图模板：主源 wprd ltype=7 大字体；备用 webrd。
    private fun roadTiles(source: TileSource): String = when (source) {
        TileSource.PRIMARY -> AMAP_HOSTS.joinToString(",") { i ->
            "\"http://wprd0$i.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&style=7&x={x}&y={y}&z={z}&scl=1&ltype=7\""
        }
        TileSource.BACKUP -> AMAP_HOSTS.joinToString(",") { i ->
            "\"https://webrd0$i.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scale=1&style=7&x={x}&y={y}&z={z}\""
        }
    }

    // 高德卫星影像模板（webst style=6，只有 256px）。
    private fun amapSatelliteTiles(): String = AMAP_HOSTS.joinToString(",") { i ->
        "\"https://webst0$i.is.autonavi.com/appmaptile" +
            "?lang=zh_cn&size=1&scale=1&style=6&x={x}&y={y}&z={z}\""
    }

    // 高德卫星标注模板（webst style=8 scl=2，512px 填 256 逻辑瓦片）。
    private fun amapLabelTiles(): String = AMAP_HOSTS.joinToString(",") { i ->
        "\"https://webst0$i.is.autonavi.com/appmaptile" +
            "?lang=zh_cn&size=1&scl=2&style=8&x={x}&y={y}&z={z}\""
    }

    // 高德实时路况透明瓦片（叠在标准底图上）；时间戳防缓存，见类注释。
    private fun trafficTiles(timestampMs: Long): String =
        "\"https://tm.amap.com/trafficengine/mapabc/traffictile" +
            "?v=1.0&t=1&x={x}&y={y}&z={z}&t=$timestampMs\""

    private fun googleSatelliteStyle(background: String, paint: String): String = """
            {"version":8,"name":"MyLove Google Satellite",
             "sources":{
               "google-sat":{"type":"raster","tiles":[$GOOGLE_SATELLITE_TILE],"tileSize":512,"minzoom":0,"maxzoom":19,
                 "attribution":"${L10n.t("© Google 地图数据")}"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"sat","type":"raster","source":"google-sat","paint":{$paint}}]}
            """.trimIndent()

    private fun amapSatelliteStyle(background: String, paint: String): String = """
            {"version":8,"name":"MyLove Amap Satellite",
             "sources":{
               "amap-sat":{"type":"raster","tiles":[${amapSatelliteTiles()}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi")}"},
               "amap-label":{"type":"raster","tiles":[${amapLabelTiles()}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi")}"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"sat","type":"raster","source":"amap-sat","paint":{$paint}},
               {"id":"label","type":"raster","source":"amap-label","paint":{"raster-opacity":1.0,"raster-resampling":"linear"}}]}
            """.trimIndent()

    /**
     * @param layer 标准、卫星（高德）、谷歌（可选）或路况
     * @param dark 深色模式：底图降亮度与饱和度（路况层不降色，保证红绿可辨）
     * @param trafficTimestampMs 路况防缓存时间戳，切到路况时传当前毫秒数
     * @param source 首选或备用源，探活/超时失败时由页面切换
     */
    fun styleJson(
        layer: MapLayer,
        dark: Boolean,
        trafficTimestampMs: Long = 0L,
        source: TileSource = TileSource.PRIMARY,
    ): String {
        val background = if (dark) "#1A0F14" else "#FAF7F2"
        val paint = if (dark) {
            """"raster-opacity":0.92,"raster-brightness-max":0.72,"raster-saturation":-0.25"""
        } else {
            """"raster-opacity":1.0,"raster-resampling":"linear""""
        }
        return when (layer) {
            // 默认卫星：高德影像加标注；备用才用谷歌镜像。
            MapLayer.SATELLITE -> if (source == TileSource.PRIMARY) {
                amapSatelliteStyle(background, paint)
            } else {
                googleSatelliteStyle(background, paint)
            }

            // 谷歌可选层：用户点选才走镜像，失败自动回高德卫星。
            MapLayer.GOOGLE_SATELLITE -> if (source == TileSource.PRIMARY) {
                googleSatelliteStyle(background, paint)
            } else {
                amapSatelliteStyle(background, paint)
            }

            MapLayer.STANDARD -> """
            {"version":8,"name":"MyLove Amap",
             "sources":{
               "amap-road":{"type":"raster","tiles":[${roadTiles(source)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi")}"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"road","type":"raster","source":"amap-road","paint":{$paint}}]}
            """.trimIndent()

            MapLayer.TRAFFIC -> """
            {"version":8,"name":"MyLove Amap Traffic",
             "sources":{
               "amap-road":{"type":"raster","tiles":[${roadTiles(source)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi")}"},
               "amap-traffic":{"type":"raster","tiles":[${trafficTiles(trafficTimestampMs)}],"tileSize":256,"minzoom":6,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi 实时路况")}"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"road","type":"raster","source":"amap-road","paint":{$paint}},
               {"id":"traffic","type":"raster","source":"amap-traffic","paint":{"raster-opacity":1.0,"raster-resampling":"linear"}}]}
            """.trimIndent()
        }
    }

    /**
     * 加载探活瓦片（中国中心附近）：探的正是样式模板用的每个域名
     * （高德 02/04 两个子域、谷歌单主机一张），MapTileProbe 要求
     * 全部返回 2xx 才算该源可用，避免模板里藏着没探过的死子域。
     * 路况探底图，路况层单独探 [trafficProbeTileUrl]（z4 路况瓦片
     * 本身 404，不能拿它探活）。谷歌探活坐标 canonical z3 x6 y3，
     * 与样式 tileSize=512 一致。
     */
    fun probeTileUrls(layer: MapLayer, source: TileSource): List<String> =
        when {
            isGoogle(layer, source) -> listOf(
                "http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000" +
                    "&hl=zh-CN&gl=CN&src=app&x=6&y=3&z=3&s=Galileo&scale=2",
            )
            layer.isSatellite -> AMAP_HOSTS.map { i ->
                "https://webst0$i.is.autonavi.com/appmaptile" +
                    "?lang=zh_cn&size=1&scale=1&style=6&x=12&y=6&z=4"
            }
            source == TileSource.PRIMARY -> AMAP_HOSTS.map { i ->
                "http://wprd0$i.is.autonavi.com/appmaptile" +
                    "?lang=zh_cn&size=1&style=7&x=12&y=6&z=4&scl=1&ltype=7"
            }
            else -> AMAP_HOSTS.map { i ->
                "https://webrd0$i.is.autonavi.com/appmaptile" +
                    "?lang=zh_cn&size=1&scale=1&style=7&x=12&y=6&z=4"
            }
        }

    /**
     * 探活总超时：谷歌镜像单瓦片实测可达数秒且波动大，放宽到
     * 20 秒防把慢加载误判成连不上；高德源 6 秒足够。
     */
    fun probeTimeoutMs(layer: MapLayer, source: TileSource): Long =
        if (isGoogle(layer, source)) 20_000L else 6_000L

    /**
     * 等地图 Idle 的上限（GenericMapLibreMapWrapper 超时回调口径）：
     * 谷歌镜像瓦片慢，探活放宽到 20 秒，Idle 上限必须明显大于
     * 探活超时（45 秒）：瓦片还在陆续加载时只显示加载态，绝不
     * 提前切源/报加载失败；真等满 45 秒没 Idle 才切备用源。
     * 高德源保持 10 秒，死源仍能较快切备用。
     */
    fun loadTimeoutMs(layer: MapLayer, source: TileSource): Long =
        if (isGoogle(layer, source)) 45_000L else 10_000L

    /** 路况层探活瓦片（北京 z12，z6 以下路况瓦片 404 故不用低 zoom）。 */
    fun trafficProbeTileUrl(timestampMs: Long): String =
        "https://tm.amap.com/trafficengine/mapabc/traffictile" +
            "?v=1.0&t=1&x=3372&y=1552&z=12&t=$timestampMs"

    /**
     * 离线下载单张瓦片：(URL, 本机相对路径)。与样式模板同源，
     * 卫星含影像(.jpg)+标注(.png)两张，标准/路况只下底图
     * （路况是实时层，离线无意义），谷歌一张。下载到
     * filesDir/ovi-offline 后，离线模式用 [offlineStyleJson]
     * 的 file:// 模板渲染本机瓦片（未真机验证，见离线面板说明）。
     */
    fun offlineTileFiles(
        layer: MapLayer,
        z: Int,
        x: Int,
        y: Int,
    ): List<Pair<String, String>> = when (layer) {
        MapLayer.SATELLITE -> listOf(
            "https://webst02.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scale=1&style=6&x=$x&y=$y&z=$z" to
                "satellite/$z/$x/$y.jpg",
            "https://webst02.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scl=2&style=8&x=$x&y=$y&z=$z" to
                "satellite-label/$z/$x/$y.png",
        )
        MapLayer.GOOGLE_SATELLITE -> listOf(
            "http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000" +
                "&hl=zh-CN&gl=CN&src=app&x=$x&y=$y&z=$z&s=Galileo&scale=2" to
                "google/$z/$x/$y.jpg",
        )
        MapLayer.STANDARD, MapLayer.TRAFFIC -> listOf(
            "http://wprd02.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&style=7&x=$x&y=$y&z=$z&scl=1&ltype=7" to
                "standard/$z/$x/$y.png",
        )
    }

    /** 离线样式：file:// 本机瓦片模板，结构与在线样式一致。 */
    fun offlineStyleJson(layer: MapLayer, baseDirPath: String): String {
        val base = "file://$baseDirPath"
        return when (layer) {
            MapLayer.SATELLITE -> """
            {"version":8,"name":"MyLove Offline Satellite",
             "sources":{
               "off-sat":{"type":"raster","tiles":["$base/satellite/{z}/{x}/{y}.jpg"],
                 "tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi（离线）")}"},
               "off-label":{"type":"raster","tiles":["$base/satellite-label/{z}/{x}/{y}.png"],
                 "tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi（离线）")}"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"#FAF7F2"}},
               {"id":"sat","type":"raster","source":"off-sat"},
               {"id":"label","type":"raster","source":"off-label"}]}
            """.trimIndent()
            MapLayer.GOOGLE_SATELLITE -> """
            {"version":8,"name":"MyLove Offline Google",
             "sources":{
               "off-google":{"type":"raster","tiles":["$base/google/{z}/{x}/{y}.jpg"],
                 "tileSize":512,"minzoom":0,"maxzoom":19,
                 "attribution":"${L10n.t("© Google 地图数据（离线）")}"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"#FAF7F2"}},
               {"id":"sat","type":"raster","source":"off-google"}]}
            """.trimIndent()
            MapLayer.STANDARD, MapLayer.TRAFFIC -> """
            {"version":8,"name":"MyLove Offline Standard",
             "sources":{
               "off-road":{"type":"raster","tiles":["$base/standard/{z}/{x}/{y}.png"],
                 "tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"${L10n.t("© 高德地图 AutoNavi（离线）")}"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"#FAF7F2"}},
               {"id":"road","type":"raster","source":"off-road"}]}
            """.trimIndent()
        }
    }

    /** 旧单探活口径兼容：首选源第一个探活地址。 */
    fun probeTileUrl(layer: MapLayer): String =
        probeTileUrls(layer, TileSource.PRIMARY).first()

    /** 旧布尔口径兼容（选点等未接图层的页面）：true 高德卫星，false 标准。 */
    fun styleJson(satellite: Boolean, dark: Boolean): String =
        styleJson(
            layer = if (satellite) MapLayer.SATELLITE else MapLayer.STANDARD,
            dark = dark,
        )
}
