package app.paralino.android.ui.map.maplibre

/**
 * 高德地图瓦片样式（国内直连、无需 VPN、中文标注、GCJ-02 坐标系）。
 *
 * 2026-12-14 curl 实测（北京 z12 瓦片 x3372 y1552，及 z3 到 z19）：
 * - webrd 标准图 style=7 只有 size=1 且 scale=1 返回 200（256px）；
 *   scale=2、size=2、缺 size、缺 scale 一律 404，底图整片空白。
 * - webst 卫星影像 style=6 任何 size、scale 组合都返回同一张 256px
 *   JPEG（34621 字节），没有高清影像；标注 style=8 同理 256px。
 * - 高清正确参数在 wprd 域名族：scl=2 返回 512px。wprd style=7
 *   scl=2 为 512px 标准图（87571 字节），style=8 scl=2 为 512px
 *   标注（94422 字节，webst style=8 scl=2 同样 512px）；wprd
 *   style=6 scl=2 仍是 256px 影像。512px 图填入 tileSize 256 的
 *   逻辑瓦片即高分屏高清，样式 tileSize 保持 256。
 * - webrd 不支持 style=6（404）；webst 与 wprd 三个 style 都支持，
 *   因此两个域名族可互为备用源（见 [TileSource]）。
 * - 路况 tm.amap.com traffictile 在 z6 及以上 200，z4、z5 为 404，
 *   故路况源 minzoom=6，避免中国全境视角（z3.8）刷 404。
 * - 四个子域 01 到 04 实测全部 200；无 UA、MapLibre UA、okhttp UA
 *   均 200，不依赖 UA。腾讯、天地图官方瓦片需申请 key，不采用；
 *   备用源只用高德自家另一域名族加标准图兜底。
 *
 * 图层三选一（[MapLayer]，共享位置地图顶部按钮组选择并持久化，
 * 默认卫星；主页为卫星与标准二选一，默认卫星）：
 * - 标准：wprd style=7 scl=2 高清路网加中文标注；
 * - 卫星：webst 影像 style=6 加 webst 标注 style=8 scl=2 高清标注；
 * - 路况：标准图底图加高德实时路况透明瓦片叠加（绿畅通、黄缓行、
 *   红拥堵、深红严重拥堵）。appmaptile 没有路况 style，路况是独立
 *   透明层，必须叠在底图上。末尾 t=毫秒时间戳防缓存，切到路况时
 *   由调用方传入新的 trafficTimestampMs 拿最新路况。
 * 谷歌卫星国内直连不可靠（境外域名常被墙、超时、需 VPN），不采用。
 * 展示坐标必须先经 Gcj02 转换，否则偏移数百米。
 *
 * 合规说明（详见 MAP_CHINA.md）：栅格瓦片直连适合验证期；正式商用
 * 发布前 Young 需在高德开放平台注册开发者、申请 Key，替换为官方
 * 高德地图 SDK，并保留审图号与版权标注。
 */

/** 共享位置地图可选图层：标准 / 卫星 / 路况。 */
enum class MapLayer(val label: String, val storageValue: String) {
    STANDARD("标准", "standard"),
    SATELLITE("卫星", "satellite"),
    TRAFFIC("路况", "traffic"),
    ;

    companion object {
        /** 持久化值转图层；无记录或未知值默认卫星图。 */
        fun fromStorage(value: String?): MapLayer =
            entries.firstOrNull { it.storageValue == value } ?: SATELLITE
    }
}

/**
 * 瓦片源：主源与备用源用不同域名族，探活失败自动切换。
 * MapLibre 对每个瓦片只按哈希选一个模板域名，失败不换域名重试，
 * 故不能只靠样式里的四个子域兜底，必须整源切换。
 */
enum class TileSource {
    /** 主源：标准 wprd 高清、卫星 webst、路况 tm.amap.com。 */
    PRIMARY,

    /** 备用源：标准 webrd、卫星 wprd，与主源域名族互换。 */
    BACKUP,
    ;

    fun other(): TileSource = if (this == PRIMARY) BACKUP else PRIMARY
}

object AmapMapStyle {

    // 标准图模板：主源 wprd scl=2 高清 512px；备用 webrd scale=1 256px。
    private fun roadTiles(source: TileSource): String = when (source) {
        TileSource.PRIMARY -> (1..4).joinToString(",") { i ->
            "\"https://wprd0$i.is.autonavi.com/appmaptile" +
                "?x={x}&y={y}&z={z}&lang=zh_cn&size=1&scl=2&style=7\""
        }
        TileSource.BACKUP -> (1..4).joinToString(",") { i ->
            "\"https://webrd0$i.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scale=1&style=7&x={x}&y={y}&z={z}\""
        }
    }

    // 卫星影像模板：只有 256px。主源 webst，备用 wprd。
    private fun satelliteTiles(source: TileSource): String = when (source) {
        TileSource.PRIMARY -> (1..4).joinToString(",") { i ->
            "\"https://webst0$i.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scale=1&style=6&x={x}&y={y}&z={z}\""
        }
        TileSource.BACKUP -> (1..4).joinToString(",") { i ->
            "\"https://wprd0$i.is.autonavi.com/appmaptile" +
                "?x={x}&y={y}&z={z}&lang=zh_cn&size=1&scl=1&style=6\""
        }
    }

    // 卫星标注模板：scl=2 高清 512px。主源 webst，备用 wprd。
    private fun labelTiles(source: TileSource): String = when (source) {
        TileSource.PRIMARY -> (1..4).joinToString(",") { i ->
            "\"https://webst0$i.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scl=2&style=8&x={x}&y={y}&z={z}\""
        }
        TileSource.BACKUP -> (1..4).joinToString(",") { i ->
            "\"https://wprd0$i.is.autonavi.com/appmaptile" +
                "?x={x}&y={y}&z={z}&lang=zh_cn&size=1&scl=2&style=8\""
        }
    }

    // 高德实时路况透明瓦片（叠在标准底图上）；时间戳防缓存，见类注释。
    private fun trafficTiles(timestampMs: Long): String =
        "\"https://tm.amap.com/trafficengine/mapabc/traffictile" +
            "?v=1.0&t=1&x={x}&y={y}&z={z}&t=$timestampMs\""

    /**
     * @param layer 标准、卫星或路况（路况为标准底图加路况透明层）
     * @param dark 深色模式：底图降亮度与饱和度（路况层不降色，保证红绿可辨）
     * @param trafficTimestampMs 路况防缓存时间戳，切到路况时传当前毫秒数
     * @param source 主源或备用源，探活失败时由页面切到备用源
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
            """"raster-opacity":1.0,"raster-resampling":"linear"""
        }
        return when (layer) {
            MapLayer.SATELLITE -> """
            {"version":8,"name":"MyLove Amap Satellite",
             "sources":{
               "amap-sat":{"type":"raster","tiles":[${satelliteTiles(source)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"},
               "amap-label":{"type":"raster","tiles":[${labelTiles(source)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"sat","type":"raster","source":"amap-sat","paint":{$paint}},
               {"id":"label","type":"raster","source":"amap-label","paint":{"raster-opacity":1.0,"raster-resampling":"linear"}}]}
            """.trimIndent()

            MapLayer.STANDARD -> """
            {"version":8,"name":"MyLove Amap",
             "sources":{
               "amap-road":{"type":"raster","tiles":[${roadTiles(source)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"road","type":"raster","source":"amap-road","paint":{$paint}}]}
            """.trimIndent()

            MapLayer.TRAFFIC -> """
            {"version":8,"name":"MyLove Amap Traffic",
             "sources":{
               "amap-road":{"type":"raster","tiles":[${roadTiles(source)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"},
               "amap-traffic":{"type":"raster","tiles":[${trafficTiles(trafficTimestampMs)}],"tileSize":256,"minzoom":6,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi 实时路况"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"road","type":"raster","source":"amap-road","paint":{$paint}},
               {"id":"traffic","type":"raster","source":"amap-traffic","paint":{"raster-opacity":1.0,"raster-resampling":"linear"}}]}
            """.trimIndent()
        }
    }

    /**
     * 加载探活瓦片（中国中心 z4 单张，两个子域并行探，任一通即通）：
     * 地图页加载时请求，失败自动切备用源，不让用户对着空白等。
     * 探活只验连通，不代表全部瓦片都成功。路况探底图，路况层单独探
     * [trafficProbeTileUrl]（z4 路况瓦片本身 404，不能拿它探活）。
     */
    fun probeTileUrls(layer: MapLayer, source: TileSource): List<String> =
        listOf(2, 4).map { i ->
            when (layer) {
                MapLayer.SATELLITE -> when (source) {
                    TileSource.PRIMARY ->
                        "https://webst0$i.is.autonavi.com/appmaptile" +
                            "?lang=zh_cn&size=1&scale=1&style=6&x=12&y=6&z=4"
                    TileSource.BACKUP ->
                        "https://wprd0$i.is.autonavi.com/appmaptile" +
                            "?x=12&y=6&z=4&lang=zh_cn&size=1&scl=1&style=6"
                }
                MapLayer.STANDARD, MapLayer.TRAFFIC -> when (source) {
                    TileSource.PRIMARY ->
                        "https://wprd0$i.is.autonavi.com/appmaptile" +
                            "?x=12&y=6&z=4&lang=zh_cn&size=1&scl=2&style=7"
                    TileSource.BACKUP ->
                        "https://webrd0$i.is.autonavi.com/appmaptile" +
                            "?lang=zh_cn&size=1&scale=1&style=7&x=12&y=6&z=4"
                }
            }
        }

    /** 路况层探活瓦片（北京 z12，z6 以下路况瓦片 404 故不用低 zoom）。 */
    fun trafficProbeTileUrl(timestampMs: Long): String =
        "https://tm.amap.com/trafficengine/mapabc/traffictile" +
            "?v=1.0&t=1&x=3372&y=1552&z=12&t=$timestampMs"

    /** 旧单探活口径兼容：主源第一个探活地址。 */
    fun probeTileUrl(layer: MapLayer): String =
        probeTileUrls(layer, TileSource.PRIMARY).first()

    /** 旧布尔口径兼容（选点等未接三图层的页面）：true 卫星，false 标准。 */
    fun styleJson(satellite: Boolean, dark: Boolean): String =
        styleJson(
            layer = if (satellite) MapLayer.SATELLITE else MapLayer.STANDARD,
            dark = dark,
        )
}
