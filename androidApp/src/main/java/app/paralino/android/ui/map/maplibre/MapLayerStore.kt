package app.paralino.android.ui.map.maplibre

import android.content.Context
import android.content.SharedPreferences

/**
 * 地图图层选择持久化：用户选的标准 / 卫星 / 谷歌 / 路况记在
 * 本机应用私有 SharedPreferences，下次进地图恢复上次选择。
 * 只存图层名，不存位置、不上传。
 *
 * 两套互不影响（任务 4）：
 * - [load]/[save]：功能里位置地图（位置共享 / 围栏 / 轨迹 /
 *   SOS 地图）共用，从没选过默认高德卫星图，保持不变；
 * - [loadHome]/[saveHome]：只给主页地图用，单独的键，从没
 *   选过默认谷歌地图（[MapLayer.GOOGLE_SATELLITE]）。主页改
 *   图层不影响功能地图，功能地图改图层也不影响主页。
 */
class MapLayerStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 功能位置地图上次选择的图层；无记录默认高德卫星。 */
    fun load(): MapLayer = MapLayer.fromStorage(prefs.getString(KEY_MAP_LAYER, null))

    /** 功能位置地图点图层按钮时立即保存。 */
    fun save(layer: MapLayer) {
        prefs.edit().putString(KEY_MAP_LAYER, layer.storageValue).apply()
    }

    /** 主页地图上次选择的图层；无记录或未知值默认谷歌地图。 */
    fun loadHome(): MapLayer =
        MapLayer.entries.firstOrNull {
            it.storageValue == prefs.getString(KEY_HOME_MAP_LAYER, null)
        } ?: MapLayer.GOOGLE_SATELLITE

    /** 主页地图点图层按钮时立即保存（只写主页的键）。 */
    fun saveHome(layer: MapLayer) {
        prefs.edit().putString(KEY_HOME_MAP_LAYER, layer.storageValue).apply()
    }

    private companion object {
        const val PREFS_NAME = "mylove_map"
        const val KEY_MAP_LAYER = "map_layer"
        const val KEY_HOME_MAP_LAYER = "home_map_layer"
    }
}
