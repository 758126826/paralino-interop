package app.paralino.android.ui.map.maplibre

/**
 * 地图瓦片样式（Young 2026-12-15 指定两图源，均为 GCJ-02 坐标系）。
 *
 * 主源（[TileSource.PRIMARY]，用户截图给定的模板）：
 * - 卫星：谷歌卫星混合图大字体 512px，国内镜像
 *   `http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000&hl=zh-CN&gl=CN
 *   &src=app&x={x}&y={y}&z={z}&s=Galileo&scale=2`，样式 tileSize=512。
 *   用户原模板是 256 瓦片坐标换算 `x={$x/2}&y={$y/2}&z={$z-1}`；MapLibre
 *   tileSize=512 时请求的正是这一级坐标（显示缩放减 1、x 与 y 各减半），
 *   故模板直接写 {x}/{y}/{z} 即等价，返回的 512px 图覆盖 2x2 个 256
 *   瓦片范围，标注字号在屏幕上约为普通 256 瓦片的两倍（大字体）。
 *   影像与中文标注已混合在同一张图里，不再叠标注层。
 * - 标准（及路况底图）：高德大字体
 *   `http://wprd0{1-4}.is.autonavi.com/appmaptile?lang=zh_cn&size=1
 *   &style=7&x={x}&y={y}&z={z}&scl=1&ltype=7`，tileSize=256。
 *   ltype=7 是大字体渲染：同瓦片带 ltype=7 为 36855 字节、不带只有
 *   13072 字节（字更密更大）；scl=2 时 ltype 被忽略（与无 ltype 同
 *   字节数），故大字体必须用用户给的 scl=1。
 * - 路况：保留现有高德实时路况透明层，叠在标准底图上（见下）。
 *
 * 备用源（[TileSource.BACKUP]，探活失败自动切换，见 MapTileProbe）：
 * - 卫星：高德卫星 webst 影像 style=6（256px）加 webst 标注
 *   style=8 scl=2（512px）；
 * - 标准：高德 webrd style=7 scale=1（256px，https）。
 * 卫星主备都失败再自动落标准图，全部失败显示中文重试。
 *
 * 2026-12-15 curl 实测（北京 116.404/39.915、延津 114.19/35.15，
 * 显示缩放 z4/z10/z16 换算瓦片）：
 * - 谷歌镜像六个瓦片全部 200、512x512 JPEG（66KB 到 110KB），中文
 *   大字标注目视确认；z2 与 z19（canonical）同样 200。s=Galileo 与
 *   不带 s 返回同图，保留用户模板写法。https 同端口空回复（不通），
 *   只能 http 明文，靠 network_security_config 只放行该域名。
 *   单瓦片耗时 3.3 到 8.2 秒（本机网络，探活瓦片复测 7.1 秒），明显
 *   慢于高德；探活超时因此对谷歌源放宽到 12 秒（见 [probeTimeoutMs]），
 *   否则会误判失败切走。Young 手机国内网络耗时未验证。
 * - 高德用户模板六个瓦片全部 200、256x256 PNG（22KB 到 60KB），
 *   wprd01 到 04 四个子域全通；https 同模板返回同字节图，但按用户
 *   模板保留 http:80，明文白名单含 wprd01 到 04。
 * - 备用高德卫星与标注、路况瓦片同日复测 200。
 * - 坐标系：谷歌中国（gl=CN）与高德均为 GCJ-02；同一地标（四季民福
 *   烤鸭店）在两源瓦片中的相对位置对应。现有显示层 WGS-84 转 GCJ-02
 *   （Gcj02）保持不变，标记不偏移；切源不换坐标口径。
 * - 路况 tm.amap.com traffictile 在 z6 及以上 200，z4、z5 为 404，
 *   故路况源 minzoom=6，避免中国全境视角（z3.8）刷 404。末尾
 *   t=毫秒时间戳防缓存，切到路况时由调用方传入新的
 *   trafficTimestampMs 拿最新路况。
 *
 * 历史实测（2026-12-14，备用源参数依据）：webrd 标准图 style=7 只有
 * size=1 且 scale=1 返回 200，scale=2、size=2、缺 size、缺 scale 一律
 * 404；webst 卫星 style=6 任何组合都只有 256px；标注 style=8 scl=2
 * 为 512px，填入 tileSize 256 的逻辑瓦片即高分屏高清。
 *
 * 图层三选一（[MapLayer]，共享位置地图顶部按钮组选择并持久化，
 * 默认卫星；主页为卫星与标准二选一，默认卫星）。
 * 展示坐标必须先经 Gcj02 转换，否则偏移数百米。
 *
 * 合规说明（详见 MAP_CHINA.md）：栅格瓦片直连适合验证期；谷歌镜像
 * 为第三方转发源，稳定性与授权均无保证，故保留高德卫星备用并自动
 * 切换。正式商用发布前 Young 需申请官方地图 SDK 与 Key，保留审图号
 * 与版权标注。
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
 * 瓦片源：主源为用户指定的谷歌卫星混合与高德大字体标准图，备用源
 * 为高德卫星与 webrd 标准图。探活失败整源切换（MapLibre 对每个瓦片
 * 只按哈希选一个模板域名，失败不换域名重试，不能只靠子域兜底）。
 */
enum class TileSource {
    /** 主源：卫星谷歌镜像 512 大字体、标准 wprd ltype=7 大字体、路况 tm.amap.com。 */
    PRIMARY,

    /** 备用源：卫星高德 webst 影像加标注、标准 webrd。 */
    BACKUP,
    ;

    fun other(): TileSource = if (this == PRIMARY) BACKUP else PRIMARY
}

object AmapMapStyle {

    // 谷歌卫星混合模板（单主机，tileSize=512，见类注释的坐标换算）。
    private const val GOOGLE_SATELLITE_TILE =
        "\"http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000" +
            "&hl=zh-CN&gl=CN&src=app&x={x}&y={y}&z={z}&s=Galileo&scale=2\""

    // 标准图模板：主源用户指定的 wprd ltype=7 大字体；备用 webrd。
    private fun roadTiles(source: TileSource): String = when (source) {
        TileSource.PRIMARY -> (1..4).joinToString(",") { i ->
            "\"http://wprd0$i.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&style=7&x={x}&y={y}&z={z}&scl=1&ltype=7\""
        }
        TileSource.BACKUP -> (1..4).joinToString(",") { i ->
            "\"https://webrd0$i.is.autonavi.com/appmaptile" +
                "?lang=zh_cn&size=1&scale=1&style=7&x={x}&y={y}&z={z}\""
        }
    }

    // 备用卫星影像模板（高德 webst style=6，只有 256px）。
    private fun backupSatelliteTiles(): String = (1..4).joinToString(",") { i ->
        "\"https://webst0$i.is.autonavi.com/appmaptile" +
            "?lang=zh_cn&size=1&scale=1&style=6&x={x}&y={y}&z={z}\""
    }

    // 备用卫星标注模板（高德 webst style=8 scl=2，512px 填 256 逻辑瓦片）。
    private fun backupLabelTiles(): String = (1..4).joinToString(",") { i ->
        "\"https://webst0$i.is.autonavi.com/appmaptile" +
            "?lang=zh_cn&size=1&scl=2&style=8&x={x}&y={y}&z={z}\""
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
            // 主源卫星：谷歌混合图单层（影像加标注已混合），tileSize=512
            // 使 MapLibre 按显示缩放减 1 请求，等价用户 x/2、y/2、z-1 模板；
            // maxzoom=19 为 canonical 上限（实测 z19 200），再放大靠过采样。
            MapLayer.SATELLITE -> if (source == TileSource.PRIMARY) """
            {"version":8,"name":"MyLove Google Satellite",
             "sources":{
               "google-sat":{"type":"raster","tiles":[$GOOGLE_SATELLITE_TILE],"tileSize":512,"minzoom":0,"maxzoom":19,
                 "attribution":"© Google 地图数据"}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"sat","type":"raster","source":"google-sat","paint":{$paint}}]}
            """.trimIndent() else """
            {"version":8,"name":"MyLove Amap Satellite",
             "sources":{
               "amap-sat":{"type":"raster","tiles":[${backupSatelliteTiles()}],"tileSize":256,"minzoom":0,"maxzoom":18,
                 "attribution":"© 高德地图 AutoNavi"},
               "amap-label":{"type":"raster","tiles":[${backupLabelTiles()}],"tileSize":256,"minzoom":0,"maxzoom":18,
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
     * 加载探活瓦片（中国中心附近单张，高德两个子域并行探、任一通即通；
     * 谷歌镜像只有单主机，只探一张）：地图页加载时请求，失败自动切
     * 备用源，不让用户对着空白等。探活只验连通，不代表全部瓦片都
     * 成功。路况探底图，路况层单独探 [trafficProbeTileUrl]（z4 路况
     * 瓦片本身 404，不能拿它探活）。谷歌探活坐标为 canonical z3
     * x6 y3（显示 z4 的 x/2、y/2、z-1），与样式 tileSize=512 一致。
     */
    fun probeTileUrls(layer: MapLayer, source: TileSource): List<String> =
        when (layer) {
            MapLayer.SATELLITE -> when (source) {
                TileSource.PRIMARY -> listOf(
                    "http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000" +
                        "&hl=zh-CN&gl=CN&src=app&x=6&y=3&z=3&s=Galileo&scale=2",
                )
                TileSource.BACKUP -> listOf(2, 4).map { i ->
                    "https://webst0$i.is.autonavi.com/appmaptile" +
                        "?lang=zh_cn&size=1&scale=1&style=6&x=12&y=6&z=4"
                }
            }
            MapLayer.STANDARD, MapLayer.TRAFFIC -> when (source) {
                TileSource.PRIMARY -> listOf(2, 4).map { i ->
                    "http://wprd0$i.is.autonavi.com/appmaptile" +
                        "?lang=zh_cn&size=1&style=7&x=12&y=6&z=4&scl=1&ltype=7"
                }
                TileSource.BACKUP -> listOf(2, 4).map { i ->
                    "https://webrd0$i.is.autonavi.com/appmaptile" +
                        "?lang=zh_cn&size=1&scale=1&style=7&x=12&y=6&z=4"
                }
            }
        }

    /**
     * 探活总超时：谷歌镜像单瓦片实测 3.3 到 8.2 秒，放宽到 12 秒防
     * 误判切走；高德源 6 秒足够，死源能尽快切备用。
     */
    fun probeTimeoutMs(layer: MapLayer, source: TileSource): Long =
        if (layer == MapLayer.SATELLITE && source == TileSource.PRIMARY) {
            12_000L
        } else {
            6_000L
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
