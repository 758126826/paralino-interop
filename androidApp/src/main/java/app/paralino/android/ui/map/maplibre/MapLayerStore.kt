package app.paralino.android.ui.map.maplibre

import android.content.Context
import android.content.SharedPreferences

/**
 * 地图图层选择持久化：用户在共享位置地图选的标准 / 卫星 / 谷歌 / 路况
 * 记在本机应用私有 SharedPreferences，下次进地图恢复上次选择；
 * 从没选过默认高德卫星图（与地图页初始图层一致）。只存图层名，
 * 不存位置、不上传。
 */
class MapLayerStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 上次选择的图层；无记录默认卫星。 */
    fun load(): MapLayer = MapLayer.fromStorage(prefs.getString(KEY_MAP_LAYER, null))

    /** 点图层按钮时立即保存。 */
    fun save(layer: MapLayer) {
        prefs.edit().putString(KEY_MAP_LAYER, layer.storageValue).apply()
    }

    private companion object {
        const val PREFS_NAME = "mylove_map"
        const val KEY_MAP_LAYER = "map_layer"
    }
}
