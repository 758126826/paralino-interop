package app.paralino.android.ui.map.maplibre

/**
 * 高德地图瓦片样式（国内直连、无需 VPN、中文标注、GCJ-02 坐标系）。
 *
 * 瓦片参数 size=1&scale=1（2026-12-14 curl 实测：webrd 标准图
 * style=7 用 scale=2 或 size=2 一律 404，标准/路况底图整片空白；
 * webst 卫星 scale=2 返回的仍是 256px 图，并不高清。故统一
 * scale=1，tileSize 256，三图层均实测 200）。图层三选一（[MapLayer]，用户在共享
 * 位置地图顶部按钮组主动选择，选择持久化见 MapLayerStore，默认卫星）：
 * - 标准：webrd style=7（路网+中文标注）；
 * - 卫星：webst 影像 style=6 + 标注 style=8 叠加；
 * - 路况：标准图 style=7 底图 + 高德实时路况透明瓦片叠加
 *   `https://tm.amap.com/trafficengine/mapabc/traffictile?v=1.0&t=1&x={x}&y={y}&z={z}&t={毫秒时间戳}`
 *   （绿畅通/黄缓行/红拥堵/深红严重拥堵）。appmaptile 的 style 只有
 *   6 影像 / 7 街道 / 8 标注，没有路况 style；路况是独立的 tm.amap.com
 *   traffictile 透明层，必须叠在底图上，不能单独当底图。末尾 t=时间戳
 *   是防缓存参数：每次切到路况时由调用方传入新的
 *   [styleJson] trafficTimestampMs，绕过 MapLibre 瓦片缓存拿到最新路况；
 *   停留在路况图层期间不自动刷新，切走再切回即刷新。路况瓦片 tileSize 256（实测 200）。
 * 谷歌卫星国内直连不可靠（境外域名常被墙/超时、需 VPN），不采用，
 * 详见 MAP_CHINA.md。瓦片域名 webrd01-04 / webst01-04.is.autonavi.com
 * 与 tm.amap.com 为高德公开栅格瓦片服务，坐标口径 GCJ-02，展示坐标
 * 必须先经 Gcj02 转换，否则偏移数百米。
 *
 * 合规说明（详见 MAP_CHINA.md）：栅格瓦片直连适合验证期；正式商用发布前
 * Young 需在高德开放平台（lbs.amap.com）注册开发者、创建 Android 应用申请 Key，
 * 替换为官方高德地图 SDK（或经授权的瓦片服务，路况对应 SDK 的
 * setTrafficEnabled），并保留地图审图号与版权标注。
 * 百度地图同理：正式使用须申请百度地图 SDK AK，不得直连抓取其瓦片。
 */

/** 共享位置地图可选图层：标准 / 卫星 / 路况。 */
enum class MapLayer(val label: String, val storageValue: String) {
    STANDARD("标准", "standard"),
    SATELLITE("卫星", "satellite"),
    TRAFFIC("路况", "traffic"),
    ;

    companion object {
        /** 持久化值 → 图层；无记录/未知值默认卫星图。 */
        fun fromStorage(value: String?): MapLayer =
            entries.firstOrNull { it.storageValue == value } ?: SATELLITE
    }
}

object AmapMapStyle {

    private fun roadTiles(style: Int): String =
        (1..4).joinToString(",") { i ->
            "\"https://webrd0$i.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=$style&x={x}&y={y}&z={z}\""
        }

    private fun satelliteTiles(style: Int): String =
        (1..4).joinToString(",") { i ->
            "\"https://webst0$i.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=$style&x={x}&y={y}&z={z}\""
        }

    /** 高德实时路况透明瓦片（叠在标准底图上）；时间戳防缓存，见类注释。 */
    private fun trafficTiles(timestampMs: Long): String =
        "\"https://tm.amap.com/trafficengine/mapabc/traffictile" +
            "?v=1.0&t=1&x={x}&y={y}&z={z}&t=$timestampMs\""

    /**
     * @param layer 标准 / 卫星 / 路况（路况=标准底图+路况透明层）
     * @param dark 深色模式：底图栅格降亮度/饱和度适配粉调深底（路况层不降色，保证红绿可辨）
     * @param trafficTimestampMs 路况防缓存时间戳，切到路况时传当前毫秒数
     */
    fun styleJson(layer: MapLayer, dark: Boolean, trafficTimestampMs: Long = 0L): String {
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
               "amap-sat":{"type":"raster","tiles":[${satelliteTiles(6)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"},
               "amap-label":{"type":"raster","tiles":[${satelliteTiles(8)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"sat","type":"raster","source":"amap-sat","paint":{$paint}},
               {"id":"label","type":"raster","source":"amap-label","paint":{"raster-opacity":1.0,"raster-resampling":"linear"}}]}
            """.trimIndent()

            MapLayer.STANDARD -> """
            {"version":8,"name":"MyLove Amap",
             "sources":{
               "amap-road":{"type":"raster","tiles":[${roadTiles(7)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"road","type":"raster","source":"amap-road","paint":{$paint}}]}
            """.trimIndent()

            MapLayer.TRAFFIC -> """
            {"version":8,"name":"MyLove Amap Traffic",
             "sources":{
               "amap-road":{"type":"raster","tiles":[${roadTiles(7)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"},
               "amap-traffic":{"type":"raster","tiles":[${trafficTiles(trafficTimestampMs)}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi 实时路况"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"road","type":"raster","source":"amap-road","paint":{$paint}},
               {"id":"traffic","type":"raster","source":"amap-traffic","paint":{"raster-opacity":1.0,"raster-resampling":"linear"}}]}
            """.trimIndent()
        }
    }

    /**
     * 加载探活瓦片（中国中心 z4 单张）：地图页加载时请求一次，
     * 失败即显示中文重试，不让用户对着空白等。探活只验连通，
     * 不代表全部瓦片都成功。
     */
    fun probeTileUrl(layer: MapLayer): String = when (layer) {
        MapLayer.SATELLITE ->
            "https://webst02.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scale=1&style=6&x=12&y=6&z=4"
        MapLayer.STANDARD, MapLayer.TRAFFIC ->
            "https://webrd02.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scale=1&style=7&x=12&y=6&z=4"
    }

    /** 旧布尔口径兼容（主页/选点等未接三图层的页面）：true=卫星，false=标准。 */
    fun styleJson(satellite: Boolean, dark: Boolean): String =
        styleJson(
            layer = if (satellite) MapLayer.SATELLITE else MapLayer.STANDARD,
            dark = dark,
        )
}
