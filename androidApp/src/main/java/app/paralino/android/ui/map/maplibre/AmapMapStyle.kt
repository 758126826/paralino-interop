package app.paralino.android.ui.map.maplibre

/**
 * 高德地图瓦片样式（国内直连、无需 VPN、中文标注、GCJ-02 坐标系）。
 *
 * 瓦片域名 webrd01-04 / webst01-04.is.autonavi.com 为高德公开栅格瓦片服务，
 * 坐标口径 GCJ-02，展示坐标必须先经 [Gcj02.wgs84ToGcj02] 转换，否则偏移数百米。
 *
 * 合规说明（详见 MAP_CHINA.md）：栅格瓦片直连适合验证期；正式商用发布前
 * Young 需在高德开放平台（lbs.amap.com）注册开发者、创建 Android 应用申请 Key，
 * 替换为官方高德地图 SDK（或经授权的瓦片服务），并保留地图审图号与版权标注。
 * 百度地图同理：正式使用须申请百度地图 SDK AK，不得直连抓取其瓦片。
 */
object AmapMapStyle {

    private fun roadTiles(style: Int): String =
        (1..4).joinToString(",") { i ->
            "\"https://webrd0$i.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=$style&x={x}&y={y}&z={z}\""
        }

    private fun satelliteTiles(style: Int): String =
        (1..4).joinToString(",") { i ->
            "\"https://webst0$i.is.autonavi.com/appmaptile?style=$style&x={x}&y={y}&z={z}\""
        }

    /**
     * @param satellite 卫星图（影像 style=6 + 路网标注 style=8 叠加）
     * @param dark 深色模式：栅格降亮度/饱和度适配粉调深底
     */
    fun styleJson(satellite: Boolean, dark: Boolean): String {
        val background = if (dark) "#1A0F14" else "#FAF7F2"
        val paint = if (dark) {
            """"raster-opacity":0.92,"raster-brightness-max":0.72,"raster-saturation":-0.25"""
        } else {
            """"raster-opacity":0.97,"raster-saturation":-0.08"""
        }
        return if (satellite) {
            """
            {"version":8,"name":"MyLove Amap Satellite",
             "sources":{
               "amap-sat":{"type":"raster","tiles":[${satelliteTiles(6)}],"tileSize":256,"minzoom":3,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"},
               "amap-label":{"type":"raster","tiles":[${satelliteTiles(8)}],"tileSize":256,"minzoom":3,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"sat","type":"raster","source":"amap-sat","paint":{$paint}},
               {"id":"label","type":"raster","source":"amap-label","paint":{"raster-opacity":0.95}}]}
            """.trimIndent()
        } else {
            """
            {"version":8,"name":"MyLove Amap",
             "sources":{
               "amap-road":{"type":"raster","tiles":[${roadTiles(7)}],"tileSize":256,"minzoom":3,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"road","type":"raster","source":"amap-road","paint":{$paint}}]}
            """.trimIndent()
        }
    }
}
