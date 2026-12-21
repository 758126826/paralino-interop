package app.paralino.android.interop.ui.borrowed

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.parity.LocationPolicyStore
import app.paralino.android.utils.L10n
import kotlin.math.roundToInt

/** 海拔剖面一个采样点：累计距离（米）+ 海拔（米）。 */
data class ElevationSample(val distanceMeters: Double, val altitudeMeters: Double)

/**
 * 海拔剖面图：横轴累计距离、纵轴海拔，折线 + 面积填充，
 * 标注最高/最低/累计爬升。轨迹回放与位置历史共用；
 * 无海拔数据的点由调用方过滤，少于 2 个点明示无数据不画假线。
 */
@Composable
fun ElevationProfileChart(
    samples: List<ElevationSample>,
    modifier: Modifier = Modifier,
) {
    if (samples.size < 2) {
        Text(
            L10n.t("这段记录没有足够的海拔数据（定位时没取到海拔），画不出海拔剖面。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
            modifier = modifier,
        )
        return
    }
    val minAlt = samples.minOf { it.altitudeMeters }
    val maxAlt = samples.maxOf { it.altitudeMeters }
    val totalDistance = samples.last().distanceMeters
    var climb = 0.0
    var descent = 0.0
    for (i in 1 until samples.size) {
        val diff = samples[i].altitudeMeters - samples[i - 1].altitudeMeters
        // 2 米内视为 GPS 海拔噪声，不计爬升，防数字虚高。
        if (diff > 2.0) climb += diff else if (diff < -2.0) descent -= diff
    }
    val lineColor = MaterialTheme.colors.primary
    val fillColor = lineColor.copy(alpha = 0.18f)
    Column(modifier = modifier) {
        Text(
            L10n.tp(
                L10n.t("海拔剖面：最高 "), (maxAlt.roundToInt()),
                L10n.t(" 米 · 最低 "), (minAlt.roundToInt()),
                L10n.t(" 米 · 累计爬升约 "), (climb.roundToInt()),
                L10n.t(" 米 · 下降约 "), (descent.roundToInt()),
                L10n.t(" 米 · 全程 "),
                (if (totalDistance >= 1000) {
                    "%.1f".format(totalDistance / 1000) + L10n.t(" 公里")
                } else {
                    totalDistance.roundToInt().toString() + L10n.t(" 米")
                }),
            ),
            style = MaterialTheme.typography.body2,
        )
        Spacer(Modifier.height(6.dp))
        Canvas(
            modifier = Modifier.fillMaxWidth().height(120.dp),
        ) {
            val width = size.width
            val height = size.height
            val altRange = (maxAlt - minAlt).coerceAtLeast(10.0)
            val distRange = totalDistance.coerceAtLeast(1.0)
            fun x(distance: Double): Float =
                (distance / distRange * width).toFloat()
            fun y(altitude: Double): Float =
                (height - (altitude - minAlt) / altRange * (height - 8f) - 4f)
                    .toFloat()
            val line = Path()
            samples.forEachIndexed { index, sample ->
                val px = x(sample.distanceMeters)
                val py = y(sample.altitudeMeters)
                if (index == 0) line.moveTo(px, py) else line.lineTo(px, py)
            }
            val area = Path().apply {
                addPath(line)
                lineTo(x(samples.last().distanceMeters), height)
                lineTo(x(samples.first().distanceMeters), height)
                close()
            }
            drawPath(area, fillColor)
            drawPath(line, lineColor, style = Stroke(width = 2.5f))
            // 最高/最低点标记
            val maxSample = samples.maxByOrNull { it.altitudeMeters }
            val minSample = samples.minByOrNull { it.altitudeMeters }
            maxSample?.let {
                drawCircle(lineColor, 4f, Offset(x(it.distanceMeters), y(it.altitudeMeters)))
            }
            minSample?.let {
                drawCircle(lineColor, 4f, Offset(x(it.distanceMeters), y(it.altitudeMeters)))
            }
        }
    }
}

/** 由经纬度+海拔序列算累计距离采样（无海拔点跳过，距离照常累计）。 */
fun elevationSamples(
    points: List<Triple<Double, Double, Double?>>,
): List<ElevationSample> {
    val samples = mutableListOf<ElevationSample>()
    var distance = 0.0
    var previous: Triple<Double, Double, Double?>? = null
    for (point in points) {
        previous?.let {
            distance += LocationPolicyStore.distanceMeters(
                it.first, it.second, point.first, point.second,
            )
        }
        point.third?.let { altitude ->
            samples.add(ElevationSample(distance, altitude))
        }
        previous = point
    }
    return samples
}
