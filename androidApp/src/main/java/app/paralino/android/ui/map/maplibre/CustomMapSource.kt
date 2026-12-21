package app.paralino.android.ui.map.maplibre

import android.content.Context
import android.content.SharedPreferences
import app.paralino.android.utils.L10n
import org.json.JSONArray
import org.json.JSONObject

/**
 * 用户自定义地图源（奥维式自由设置地图源码）：
 * 用户把瓦片 URL 模板一键粘贴进来即可添加、切换、删除，
 * 与内置标准/卫星/谷歌/路况并列，只影响主页地图，
 * 不影响功能位置地图（位置共享/围栏/轨迹/SOS）。
 *
 * 模板口径（粘贴时自动归一化）：
 * - 标准 XYZ：https://example.com/tiles/{z}/{x}/{y}.png
 * - 奥维式：{$z}/{$x}/{$y} 或 {z}/{x}/{-y}（TMS 翻转 y）
 * - 查询串式：?x={x}&y={y}&z={z}
 * - Quadkey：{q}
 * 粘贴整段文字/JSON 也认：自动抽出其中第一个 http(s) 模板。
 * 校验不过给出中文原因，不保存、不切换，地图保持原样。
 *
 * 只存本机应用私有 SharedPreferences，不上传。坐标系提醒：
 * 本应用主页按 GCJ-02 展示，自定义源若是 WGS-84（如 OSM）
 * 会有几百米偏移，添加界面已明示，用户自行选择。
 */
data class CustomMapSource(
    val id: String,
    val name: String,
    /** 归一化后的瓦片模板，含 {z}/{x}/{y} 或 {q}。 */
    val template: String,
    val tileSize: Int = 256,
    val minZoom: Int = 0,
    val maxZoom: Int = 19,
    /** 瓦片坐标系：选错会有几百米偏移，添加时可选、列表可改。 */
    val coordSystem: MapCoordSystem = MapCoordSystem.GCJ02,
)

sealed interface CustomMapSourceParse {
    data class Ok(val template: String) : CustomMapSourceParse
    data class Failed(val message: String) : CustomMapSourceParse
}

object CustomMapSourceValidator {

    /**
     * 把用户粘贴的任意文本归一化成瓦片模板：
     * 抽 URL、去引号括号、{$x}→{x}、{tileX} 类别名归一。
     * 失败返回中文原因（界面原样显示）。
     */
    fun parse(raw: String): CustomMapSourceParse {
        val text = raw.trim()
        if (text.isEmpty()) {
            return CustomMapSourceParse.Failed(
                L10n.t("还没有粘贴地图源：先复制瓦片地址模板，再点「一键粘贴添加」。"),
            )
        }
        // 整段文字/JSON 里抽第一个 http(s) 串；纯模板则整串就是它。
        val urlMatch = Regex("""https?://[^\s"'<>\[\]{}]*\{[^\s"'<>\[\]]*\}[^\s"'<>\[\]]*""")
            .find(text)
            ?: Regex("""https?://[^\s"'<>\[\]]+""").find(text)
        var template = (urlMatch?.value ?: text)
            .trim()
            .trim('"', '\'', ',', ';')
        // 奥维/其它软件的占位写法归一到 MapLibre 的 {x}/{y}/{z}/{q}。
        template = template
            .replace("{\$x}", "{x}").replace("{\$y}", "{y}")
            .replace("{\$z}", "{z}").replace("{\$q}", "{q}")
            .replace("{tileX}", "{x}").replace("{tileY}", "{y}")
            .replace("{tileZ}", "{z}").replace("{zoom}", "{z}")
            .replace("{col}", "{x}").replace("{row}", "{y}")
            .replace("{level}", "{z}").replace("{quadkey}", "{q}")
        if (!template.startsWith("http://") && !template.startsWith("https://")) {
            return CustomMapSourceParse.Failed(
                L10n.t("地图源地址要以 http:// 或 https:// 开头，请检查粘贴的内容。"),
            )
        }
        if (template.any { it.isWhitespace() }) {
            return CustomMapSourceParse.Failed(
                L10n.t("地图源地址里有空格，请把完整模板重新复制粘贴。"),
            )
        }
        val host = template.removePrefix("http://").removePrefix("https://")
            .substringBefore('/').substringBefore('?')
        if (host.isBlank() || !host.contains('.')) {
            return CustomMapSourceParse.Failed(
                L10n.t("地图源地址不完整：没认出服务器域名，请检查模板。"),
            )
        }
        val hasXyz = "{x}" in template && ("{y}" in template || "{-y}" in template) &&
            "{z}" in template
        val hasQuadkey = "{q}" in template
        if (!hasXyz && !hasQuadkey) {
            return CustomMapSourceParse.Failed(
                L10n.t("模板里要带 {z}/{x}/{y}（或奥维的 {\$z}/{\$x}/{\$y}），") +
                    L10n.t("这样地图才知道取哪一块瓦片。请粘贴完整的瓦片模板。"),
            )
        }
        return CustomMapSourceParse.Ok(template)
    }

    /** 没填名称时从域名生成一个可认的名字。 */
    fun defaultName(template: String): String {
        val host = template.removePrefix("http://").removePrefix("https://")
            .substringBefore('/').substringBefore('?').substringBefore(':')
        return host.ifBlank { L10n.t("自定义地图") }
    }

    /** 探活/预览用的一张具体瓦片地址（中国中心附近 z4）。 */
    fun probeUrl(template: String): String = template
        .replace("{z}", "4").replace("{x}", "12")
        .replace("{-y}", "9").replace("{y}", "6")
        .replace("{q}", "1320")

    /** 自定义源样式 JSON（栅格源，结构与内置样式一致）。 */
    fun styleJson(source: CustomMapSource, dark: Boolean): String {
        val background = if (dark) "#1A0F14" else "#FAF7F2"
        val paint = if (dark) {
            """"raster-opacity":0.92,"raster-brightness-max":0.72,"raster-saturation":-0.25"""
        } else {
            """"raster-opacity":1.0,"raster-resampling":"linear""""
        }
        val tiles = JSONObject.quote(source.template)
        val attribution = JSONObject.quote(source.name)
        return """
            {"version":8,"name":"MyLove Custom Map",
             "sources":{
               "custom":{"type":"raster","tiles":[$tiles],
                 "tileSize":${source.tileSize},
                 "minzoom":${source.minZoom},"maxzoom":${source.maxZoom},
                 "attribution":$attribution}},
             "layers":[
               {"id":"bg","type":"background","paint":{"background-color":"$background"}},
               {"id":"custom","type":"raster","source":"custom","paint":{$paint}}]}
            """.trimIndent()
    }
}

/** 自定义地图源本机存储：列表 + 当前选中（选中为空即用内置图层）。 */
class CustomMapSourceStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(
            "mylove_map", Context.MODE_PRIVATE,
        )

    fun loadAll(): List<CustomMapSource> {
        val raw = prefs.getString(KEY_SOURCES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    val template = item.optString("template")
                    if (id.isBlank() || template.isBlank()) continue
                    add(
                        CustomMapSource(
                            id = id,
                            name = item.optString("name")
                                .ifBlank { CustomMapSourceValidator.defaultName(template) },
                            template = template,
                            tileSize = item.optInt("tileSize", 256)
                                .coerceIn(128, 1024),
                            minZoom = item.optInt("minZoom", 0).coerceIn(0, 22),
                            maxZoom = item.optInt("maxZoom", 19).coerceIn(0, 22),
                            coordSystem = MapCoordSystem.fromName(
                                item.optString("coordSystem"),
                            ),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveAll(sources: List<CustomMapSource>) {
        val array = JSONArray()
        sources.forEach { source ->
            array.put(
                JSONObject()
                    .put("id", source.id)
                    .put("name", source.name)
                    .put("template", source.template)
                    .put("tileSize", source.tileSize)
                    .put("minZoom", source.minZoom)
                    .put("maxZoom", source.maxZoom)
                    .put("coordSystem", source.coordSystem.name),
            )
        }
        prefs.edit().putString(KEY_SOURCES, array.toString()).apply()
    }

    fun loadSelectedId(): String? = prefs.getString(KEY_SELECTED, null)

    fun saveSelectedId(id: String?) {
        prefs.edit().apply {
            if (id == null) remove(KEY_SELECTED) else putString(KEY_SELECTED, id)
        }.apply()
    }

    private companion object {
        const val KEY_SOURCES = "custom_map_sources"
        const val KEY_SELECTED = "custom_map_source_selected"
    }
}
