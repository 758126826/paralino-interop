package app.paralino.android.ui.map.maplibre

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import app.paralino.core.models.location.LatLng
import app.paralino.core.presentation.map.MapMarkerStyle
import app.paralino.core.presentation.map.MapPinData
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.ui.components.MapMarkerContent
import app.paralino.core.ui.theme.AppColors
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.VectorSource
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Position


@Composable
fun MapLibreMarkerComposable(
    state: MapPinData,
    source: VectorSource,
    canTapOnMarker: Boolean,
    zIndex: Float,
    onClick: (MapPinData) -> Unit
) {
    SymbolLayer(
        id = "map-marker-${state.markerId}",
        source = source,
        iconImage = image(mapMarkerIcon(state)),
        iconAllowOverlap = const(true),
        textAllowOverlap = const(true),
        iconIgnorePlacement = const(true),
        textIgnorePlacement = const(true),
        onClick = if (canTapOnMarker) {
            {
                onClick(state)
                ClickResult.Consume
            }
        } else {
            null
        },
        sortKey = const(zIndex),
        iconAnchor = when (state.markerStyle) {
            MapMarkerStyle.PIN -> const(SymbolAnchor.Bottom)
            MapMarkerStyle.CIRCLE -> const(SymbolAnchor.Center)
        }
    )
}

/**
 * 地图标记图标统一尺寸（dp）：本人导航箭头与对方小人物本体同高，
 * 两者同图出现时大小一致，不再一个大一个小。小人物下方状态小字
 * 是文字标注，不计入图标本体尺寸。
 */
internal const val MAP_MARKER_ICON_SIZE_DP = 48

/**
 * 「我的位置」导航箭头标记（自绘，替代旧无头像时的 ⚠ 感叹号占位图）：
 * 嫩红导航箭头（白描边）+ 嫩粉光晕，锚点居中压在精度圈中心。
 * 精度圈由 [MapLibreMapCircle]（MEMBER）单独绘制。
 */
@Composable
fun MapLibreMyLocationMarker(
    source: VectorSource,
    onClick: () -> Unit,
) {
    SymbolLayer(
        id = "map-my-location-arrow",
        source = source,
        iconImage = image(
            rememberComposeImageBitmap("my-location-arrow") {
                MyLocationArrowContent()
            }
        ),
        iconAllowOverlap = const(true),
        textAllowOverlap = const(true),
        iconIgnorePlacement = const(true),
        textIgnorePlacement = const(true),
        onClick = {
            onClick()
            ClickResult.Consume
        },
        sortKey = const(20f),
        iconAnchor = const(SymbolAnchor.Center)
    )
}

@Composable
private fun MyLocationArrowContent() {
    Canvas(modifier = Modifier.size(MAP_MARKER_ICON_SIZE_DP.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        // 嫩粉光晕 + 白底圈，卫星图上也看得清
        drawCircle(color = AppColors.accent.copy(alpha = 0.35f), radius = size.minDimension * 0.48f, center = center)
        drawCircle(color = Color.White, radius = size.minDimension * 0.34f, center = center)
        // 导航箭头：尖朝上、尾部内凹（纸飞机式），嫩红填充 + 白描边
        val w = size.width
        val h = size.height
        val arrow = Path().apply {
            moveTo(w * 0.50f, h * 0.16f) // 尖
            lineTo(w * 0.78f, h * 0.80f) // 右下
            lineTo(w * 0.50f, h * 0.64f) // 尾凹
            lineTo(w * 0.22f, h * 0.80f) // 左下
            close()
        }
        drawPath(path = arrow, color = AppColors.roseStrong)
        drawPath(path = arrow, color = Color.White, style = Stroke(width = size.minDimension * 0.045f))
    }
}

@Composable
fun MapLibreMapCircle(
    markerId: String,
    lat: Double,
    lng: Double,
    accuracy: Float,
//    canTapOnMarker: Boolean,
    pinType: MapPinType,
    isFocused: Boolean,
    isSatelliteMode: Boolean,
    onClick: () -> Unit
) {
    val circlePolygon = remember(lat, lng, accuracy) {
        buildAccuracyCirclePolygon(
            center = LatLng(lat = lat, lng = lng).toMapLatLng(),
            radiusMeters = accuracy.toDouble()
        )
    }

    val circleSource = circlePolygon?.let {
        rememberGeoJsonSource(
            data = GeoJsonData.Features(it)
        )
    }

    val fillColor = when (pinType) {
        MapPinType.MEMBER -> AppColors.rose.copy(alpha = 0.18f) // 精度圈：嫩红淡填

        MapPinType.PLACE -> {
            if (isSatelliteMode) {
                Color.Blue.copy(alpha = 0.2f)
            } else {
                if (isSystemInDarkTheme()) {
                    AppColors.accent.copy(alpha = 0.15f)
                } else {
                    Color.Blue.copy(alpha = 0.15f)
                }
            }
        }

        MapPinType.PRIVACY_ZONE -> {
            if (isSatelliteMode) {
                Color.Black.copy(alpha = 0.4f)
            } else {
                if (isSystemInDarkTheme()) {
                    AppColors.accentDark.copy(alpha = 0.25f)
                } else {
                    Color.Black.copy(alpha = 0.25f)
                }
            }
        }
    }

    val strokeColor = when (pinType) {
        MapPinType.MEMBER -> AppColors.roseStrong // 精度圈描边：嫩红
        MapPinType.PLACE -> Color.Blue
        MapPinType.PRIVACY_ZONE -> {
            if (isSystemInDarkTheme() || isSatelliteMode) {
                AppColors.redMain
            } else {
                Color.Black
            }
        }
    }

    val strokeWidth = when (pinType) {
        MapPinType.MEMBER -> 2.dp
        MapPinType.PLACE -> 0.dp
        MapPinType.PRIVACY_ZONE -> 4.dp
    }

    val strokeDash = when (pinType) {
        MapPinType.MEMBER -> null
        MapPinType.PLACE -> null
        MapPinType.PRIVACY_ZONE -> const(listOf(2.5f, 1.5f))
    }

    val circleSortKey = const(if (isFocused) 11f else 10f)

    if (circleSource != null) {
        FillLayer(
            id = "circle-fill-${markerId}",
            source = circleSource,
            color = const(fillColor),
            outlineColor = const(Color.Transparent),
            sortKey = circleSortKey,
            onClick = {
                onClick()
                ClickResult.Consume
            }
        )

        if (strokeWidth > 0.dp) {
            LineLayer(
                id = "circle-stroke-${markerId}",
                source = circleSource,
                color = const(strokeColor),
                width = const(strokeWidth),
                dasharray = strokeDash,
                cap = const(LineCap.Round),
                sortKey = circleSortKey,
                onClick = {
                    onClick()
                    ClickResult.Consume
                }
            )
        }
    }
}

@Composable
private fun mapMarkerIcon(
    state: MapPinData,
): ImageBitmap {
    val keys = listOfNotNull(
        state.active,
        state.focused,
        state.image,
        state.markerStyle
    ).toTypedArray()

    return rememberComposeImageBitmap(*keys) {
        MapMarkerContent(state = state)
    }
}

@Composable
internal fun rememberComposeImageBitmap(
    vararg keys: Any,
    content: @Composable () -> Unit,
): ImageBitmap {
    val parent = LocalView.current as ViewGroup
    val compositionContext = rememberCompositionContext()
    val currentContent by rememberUpdatedState(content)

    return remember(parent, compositionContext, currentContent, *keys) {
        renderComposableToBitmapDescriptor(parent, compositionContext, currentContent)
    }
}

private fun renderComposableToBitmapDescriptor(
    parent: ViewGroup,
    compositionContext: CompositionContext,
    content: @Composable () -> Unit,
): ImageBitmap {
    val fakeCanvas = Canvas()
    val composeView =
        ComposeView(parent.context)
            .apply {
                setParentCompositionContext(compositionContext)
                setContent(content)
            }
            .also(parent::addView)

    composeView.draw(fakeCanvas)

    composeView.measure(
        View.MeasureSpec.makeMeasureSpec(parent.width, View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(parent.height, View.MeasureSpec.AT_MOST),
    )

    composeView.layout(0, 0, composeView.measuredWidth, composeView.measuredHeight)

    val bitmap = createBitmap(
        width = composeView.measuredWidth,
        height = composeView.measuredHeight,
        config = Bitmap.Config.ARGB_8888
    )

    bitmap.applyCanvas { composeView.draw(this) }

    parent.removeView(composeView)
    return bitmap.asImageBitmap()
}

private fun buildAccuracyCirclePolygon(
    center: LatLng,
    radiusMeters: Double,
    points: Int = 64
): Polygon? {
    if (radiusMeters <= 0 || points < 3) return null
    val angleStep = 360.0 / points
    val ring = mutableListOf<Position>()

    repeat(points) { index ->
        val heading = index * angleStep
        val target = MapLibreMapUtils.computeOffset(center, radiusMeters, heading)
        ring.add(Position(longitude = target.lng, latitude = target.lat))
    }

    // Close the ring by repeating the first coordinate
    ring.add(ring.first())

    return Polygon(coordinates = listOf(ring))
}