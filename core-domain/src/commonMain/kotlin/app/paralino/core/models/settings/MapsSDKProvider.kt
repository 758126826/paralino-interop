package app.paralino.core.models.settings

import app.paralino.core.resources.moko.*
import dev.icerock.moko.resources.StringResource

// 国内直连口径：样式统一由安卓层 AmapMapStyle 内联 JSON 提供（GCJ-02），
// 此处 styleUri 仅保留设置兼容，返回与 AmapMapStyle 主源相同的瓦片模板：
// 标准为高德 wprd 大字体（ltype=7），卫星为谷歌卫星混合国内镜像
// （tileSize=512 口径的 {x}/{y}/{z}，等价用户模板 x/2、y/2、z-1）。
// 2026-12-15 curl 实测两模板均 200，详见 AmapMapStyle 类注释。
private const val AMAP_ROAD_TILE =
    "http://wprd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&style=7&x={x}&y={y}&z={z}&scl=1&ltype=7"
private const val GOOGLE_SATELLITE_TILE =
    "http://ggmap01.bosim.top:8880/vt/lyrs=s,h@900000000&hl=zh-CN&gl=CN&src=app&x={x}&y={y}&z={z}&s=Galileo&scale=2"

sealed interface MapsSDKProvider {
    val key: String
    val title: StringResource
    val description: StringResource
    val tag: StringResource?
    val hasSatelliteMaps: Boolean
    val isPremium: Boolean

    data object GOOGLE : MapsSDKProvider {
        override val key: String = "google_maps"
        override val title = MR.strings.setting_mapsProvider_googleMaps_title
        override val description = MR.strings.setting_mapsProvider_googleMaps_info
        override val tag = null
        override val hasSatelliteMaps = true
        override val isPremium = false
    }

    data object NONE : MapsSDKProvider {
        override val key: String = "none"
        override val title = MR.strings.setting_mapsProvider_none_title
        override val description = MR.strings.setting_mapsProvider_none_info
        override val tag = null
        override val hasSatelliteMaps = false
        override val isPremium = false
    }

    sealed interface MAPLIBRE : MapsSDKProvider {
        val lightStyle: MapStyle.Light
        val darkStyle: MapStyle.Dark

        fun lightStyleUri(isSatelliteMaps: Boolean): String
        fun darkStyleUri(isSatelliteMaps: Boolean): String

        data class MAPLIBRE_FREE(
            override val lightStyle: MapStyle.Light = MapStyle.Light.OPEN_FREE_MAP_LIBERTY,
            override val darkStyle: MapStyle.Dark = MapStyle.Dark.OPEN_FREE_MAP_DARK
        ) : MAPLIBRE {
            override val key: String = "maplibre_free"
            override val title = MR.strings.setting_mapsProvider_mapLibreFree_title
            override val description = MR.strings.setting_mapsProvider_mapLibreFree_info
            override val tag = MR.strings.setting_mapsProvider_mapLibreFree_tag
            // 卫星瓦片国内直连可用：此前 false 会让主页 isSatelliteModeActive
            // 恒为 false，默认卫星与卫星开关被整体关掉（主界面地图问题根因之一）。
            override val hasSatelliteMaps = true
            override val isPremium = false

            override fun lightStyleUri(isSatelliteMaps: Boolean): String {
                return when (lightStyle) {
                    MapStyle.Light.MAPTILER_DATAVIZ_LIGHT,
                    MapStyle.Light.MAPTILER_OUTDOOR_LIGHT,
                    MapStyle.Light.MAPTILER_STREET_LIGHT,
                    MapStyle.Light.MAPTILER_BACKDROP_LIGHT,
                    MapStyle.Light.MAPTILER_BASE_LIGHT,
                    MapStyle.Light.OPEN_FREE_MAP_LIBERTY -> AMAP_ROAD_TILE
                    MapStyle.Light.OPEN_FREE_MAP_BRIGHT -> AMAP_ROAD_TILE
                    MapStyle.Light.OPEN_FREE_MAP_POSITRON -> AMAP_ROAD_TILE
                }
            }

            override fun darkStyleUri(isSatelliteMaps: Boolean): String {
                return when (darkStyle) {
                    MapStyle.Dark.MAPTILER_DATAVIZ_DARK,
                    MapStyle.Dark.MAPTILER_OUTDOOR_DARK,
                    MapStyle.Dark.MAPTILER_STREET_DARK,
                    MapStyle.Dark.MAPTILER_BACKDROP_DARK,
                    MapStyle.Dark.MAPTILER_BASE_DARK,
                    MapStyle.Dark.OPEN_FREE_MAP_DARK -> AMAP_ROAD_TILE
                    MapStyle.Dark.OPEN_FREE_MAP_FIORD -> AMAP_ROAD_TILE
                }
            }
        }

        data class MAPLIBRE_PREMIUM(
            val mapTilerStyleToken: String,
            val mapTilerSatelliteToken: String,
            override val lightStyle: MapStyle.Light = MapStyle.Light.OPEN_FREE_MAP_LIBERTY,
            override val darkStyle: MapStyle.Dark = MapStyle.Dark.OPEN_FREE_MAP_DARK
        ) : MAPLIBRE {
            override val key: String = "maplibre_premium"
            override val title = MR.strings.setting_mapsProvider_mapLibrePremium_title
            override val description = MR.strings.setting_mapsProvider_mapLibrePremium_info
            override val tag = null
            override val hasSatelliteMaps = mapTilerSatelliteToken.isNotBlank()
            override val isPremium = true

            override fun lightStyleUri(isSatelliteMaps: Boolean): String {
                if (isSatelliteMaps) {
                    return GOOGLE_SATELLITE_TILE
                }

                return when (lightStyle) {
                    MapStyle.Light.MAPTILER_DATAVIZ_LIGHT -> GOOGLE_SATELLITE_TILE
                    MapStyle.Light.MAPTILER_OUTDOOR_LIGHT -> GOOGLE_SATELLITE_TILE
                    MapStyle.Light.MAPTILER_STREET_LIGHT -> GOOGLE_SATELLITE_TILE
                    MapStyle.Light.OPEN_FREE_MAP_LIBERTY -> AMAP_ROAD_TILE
                    MapStyle.Light.OPEN_FREE_MAP_BRIGHT -> AMAP_ROAD_TILE
                    MapStyle.Light.OPEN_FREE_MAP_POSITRON -> AMAP_ROAD_TILE
                    MapStyle.Light.MAPTILER_BACKDROP_LIGHT -> GOOGLE_SATELLITE_TILE
                    MapStyle.Light.MAPTILER_BASE_LIGHT -> GOOGLE_SATELLITE_TILE
                }
            }

            override fun darkStyleUri(isSatelliteMaps: Boolean): String {
                if (isSatelliteMaps) {
                    return GOOGLE_SATELLITE_TILE
                }

                return when (darkStyle) {
                    MapStyle.Dark.MAPTILER_DATAVIZ_DARK -> GOOGLE_SATELLITE_TILE
                    MapStyle.Dark.MAPTILER_OUTDOOR_DARK -> GOOGLE_SATELLITE_TILE
                    MapStyle.Dark.MAPTILER_STREET_DARK -> GOOGLE_SATELLITE_TILE
                    MapStyle.Dark.OPEN_FREE_MAP_DARK -> AMAP_ROAD_TILE
                    MapStyle.Dark.OPEN_FREE_MAP_FIORD -> AMAP_ROAD_TILE
                    MapStyle.Dark.MAPTILER_BACKDROP_DARK -> GOOGLE_SATELLITE_TILE
                    MapStyle.Dark.MAPTILER_BASE_DARK -> GOOGLE_SATELLITE_TILE
                }
            }
        }
    }

    companion object {
        fun fromKey(
            key: String,
            mapTilerStyleToken: String,
            mapTilerSatelliteToken: String,
            lightStyle: MapStyle.Light = MapStyle.Light.OPEN_FREE_MAP_LIBERTY,
            darkStyle: MapStyle.Dark = MapStyle.Dark.OPEN_FREE_MAP_DARK
        ): MapsSDKProvider? {
            return when (key) {
                GOOGLE.key -> GOOGLE
                NONE.key -> NONE

                MAPLIBRE.MAPLIBRE_FREE().key -> MAPLIBRE.MAPLIBRE_FREE(
                    lightStyle = lightStyle.takeIf { !it.isPremium }
                        ?: MapStyle.Light.OPEN_FREE_MAP_LIBERTY,
                    darkStyle = darkStyle.takeIf { !it.isPremium }
                        ?: MapStyle.Dark.OPEN_FREE_MAP_DARK
                )

                MAPLIBRE.MAPLIBRE_PREMIUM(
                    mapTilerStyleToken = mapTilerStyleToken,
                    mapTilerSatelliteToken = mapTilerSatelliteToken
                ).key -> {
                    MAPLIBRE.MAPLIBRE_PREMIUM(
                        mapTilerStyleToken = mapTilerStyleToken,
                        mapTilerSatelliteToken = mapTilerSatelliteToken,
                        lightStyle = lightStyle,
                        darkStyle = darkStyle
                    )
                }

                else -> null
            }
        }
    }
}