package app.paralino.android.interop.presence

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 运动状态分类器（第三十阶段 A，presence 核心）。
 *
 * 纯逻辑、无 Android 依赖：上层把定位样本的速度、海拔、采集
 * 时间和水平精度喂进来，拿回 [MotionState] 直接展示。阈值、
 * 迟滞、持续确认和误判边界见同目录 PRESENCE.md。
 *
 * 水平判定按速度分档（公里每小时）：小于 1 静止，1 至 7 走路，
 * 7 至 16 跑步，16 至 35 骑车，35 至 180 坐车，180 至 350
 * 高铁，大于 350 飞机。候选档位必须持续一段时间才切换
 * （静止、走路、跑步、骑车 10 秒，坐车 15 秒，高铁、飞机
 * 30 秒），且跨档有百分之十迟滞，防临界速度来回跳。
 * 速度缺失、为负、非有限值，或精度大于 100 米时，本次样本
 * 不参与水平判定，保持上一次档位（从未判定过则为未知）。
 *
 * 垂直判定看最近 60 秒海拔窗口：窗口跨度至少 20 秒，头尾
 * 平均海拔差至少 4 米，升降率在每秒 0.06 至 0.6 米之间且
 * 线性回归斜率同号，才认定持续升降。静止或走路时记上楼或
 * 下楼，跑步或骑车时记爬山或下山，坐车及以上不判垂直。
 * 海拔缺失或跳变异常时不判断。
 *
 * 一个实例对应一部设备的一条定位流；停止定位、切换设备或
 * 长时间无样本后上层应调用 [reset]。方法已同步，可跨线程调用。
 */
class MotionClassifier {

    private var current: TransportMode = TransportMode.UNKNOWN
    private var candidate: TransportMode? = null
    private var candidateSinceMs: Long = 0L
    private var lastValidSpeedMs: Long? = null
    private var lastSampleMs: Long? = null
    private var currentVertical: VerticalMode = VerticalMode.NONE

    private val altitudeWindow = ArrayDeque<AltitudeSample>()
    private var lastAcceptedAltitude: AltitudeSample? = null
    private val jumpSamples = mutableListOf<AltitudeSample>()

    private data class AltitudeSample(val atMs: Long, val altitudeM: Double)

    /**
     * 喂入一个定位样本并返回当前运动状态。
     *
     * [speedMps] 速度（米每秒），缺失传 null；[altitudeM] 海拔
     * （米），缺失传 null；[capturedAtMs] 样本采集时间（毫秒，
     * 同一条流内应单调递增）；[accuracyM] 水平精度（米），
     * 不知道传 null，精度大于 100 米的样本整体不参与判定。
     */
    @Synchronized
    fun update(
        speedMps: Float?,
        altitudeM: Double?,
        capturedAtMs: Long,
        accuracyM: Float? = null,
    ): MotionState {
        handleClockRollback(capturedAtMs)
        lastSampleMs = capturedAtMs

        val accuracyUsable = accuracyM == null ||
            (accuracyM.isFinite() && accuracyM >= 0f && accuracyM <= MAX_ACCURACY_M)
        val speedKmh = if (
            accuracyUsable && speedMps != null && speedMps.isFinite() && speedMps >= 0f
        ) {
            speedMps * MPS_TO_KMH
        } else {
            null
        }

        if (speedKmh != null) {
            updateTransport(speedKmh, capturedAtMs)
            lastValidSpeedMs = capturedAtMs
        } else {
            expireCandidate(capturedAtMs)
        }

        if (accuracyUsable && altitudeM != null && altitudeM.isFinite()) {
            acceptAltitude(capturedAtMs, altitudeM)
        }
        pruneAltitudeWindow(capturedAtMs)

        val vertical = evaluateVertical(capturedAtMs)
        return MotionState(
            transport = current,
            vertical = vertical,
            speedKmh = speedKmh,
            label = buildLabel(current, vertical, speedKmh),
        )
    }

    /** 清空全部判定状态，回到未知；停止定位或切换设备时调用。 */
    @Synchronized
    fun reset() {
        current = TransportMode.UNKNOWN
        candidate = null
        candidateSinceMs = 0L
        lastValidSpeedMs = null
        lastSampleMs = null
        currentVertical = VerticalMode.NONE
        altitudeWindow.clear()
        lastAcceptedAltitude = null
        jumpSamples.clear()
    }

    // 时间倒退说明样本流已换源或时钟被改：候选与海拔证据作废，
    // 但保留当前档位，避免界面闪回未知。
    private fun handleClockRollback(capturedAtMs: Long) {
        val last = lastSampleMs ?: return
        if (capturedAtMs < last) {
            candidate = null
            currentVertical = VerticalMode.NONE
            altitudeWindow.clear()
            lastAcceptedAltitude = null
            jumpSamples.clear()
        }
    }

    private fun updateTransport(speedKmh: Float, capturedAtMs: Long) {
        // 与上一个有效速度样本间隔太久，候选的持续证据已过期。
        val lastValid = lastValidSpeedMs
        if (lastValid != null && capturedAtMs - lastValid > MAX_SAMPLE_GAP_MS) {
            candidate = null
        }
        val next = classifyWithHysteresis(speedKmh)
        when {
            next == current -> candidate = null
            candidate == next -> {
                if (capturedAtMs - candidateSinceMs >= requiredDurationMs(next)) {
                    current = next
                    candidate = null
                }
            }
            else -> {
                candidate = next
                candidateSinceMs = capturedAtMs
            }
        }
    }

    // 无效样本不推进也不重置候选计时，但间隔太久后候选过期。
    private fun expireCandidate(capturedAtMs: Long) {
        val lastValid = lastValidSpeedMs ?: return
        if (capturedAtMs - lastValid > MAX_SAMPLE_GAP_MS) {
            candidate = null
        }
    }

    // 原始分档后再套迟滞：升档要越过目标档下限的 1.1 倍，
    // 降档要跌破目标档上限的 0.9 倍，否则维持当前档位。
    private fun classifyWithHysteresis(speedKmh: Float): TransportMode {
        val raw = rawClassify(speedKmh)
        if (current == TransportMode.UNKNOWN || raw == current) return raw
        return if (raw.ordinal > current.ordinal) {
            if (speedKmh >= lowerBoundKmh(raw) * HYSTERESIS_UP) raw else current
        } else {
            if (speedKmh < upperBoundKmh(raw) * HYSTERESIS_DOWN) raw else current
        }
    }

    private fun rawClassify(speedKmh: Float): TransportMode = when {
        speedKmh < 1f -> TransportMode.STILL
        speedKmh < 7f -> TransportMode.WALK
        speedKmh < 16f -> TransportMode.RUN
        speedKmh < 35f -> TransportMode.BIKE
        speedKmh < 180f -> TransportMode.CAR
        speedKmh <= 350f -> TransportMode.RAIL
        else -> TransportMode.PLANE
    }

    private fun lowerBoundKmh(mode: TransportMode): Float = when (mode) {
        TransportMode.STILL -> 0f
        TransportMode.WALK -> 1f
        TransportMode.RUN -> 7f
        TransportMode.BIKE -> 16f
        TransportMode.CAR -> 35f
        TransportMode.RAIL -> 180f
        TransportMode.PLANE -> 350f
        TransportMode.UNKNOWN -> 0f
    }

    private fun upperBoundKmh(mode: TransportMode): Float = when (mode) {
        TransportMode.STILL -> 1f
        TransportMode.WALK -> 7f
        TransportMode.RUN -> 16f
        TransportMode.BIKE -> 35f
        TransportMode.CAR -> 180f
        TransportMode.RAIL -> 350f
        TransportMode.PLANE -> Float.POSITIVE_INFINITY
        TransportMode.UNKNOWN -> 0f
    }

    private fun requiredDurationMs(mode: TransportMode): Long = when (mode) {
        TransportMode.STILL,
        TransportMode.WALK,
        TransportMode.RUN,
        TransportMode.BIKE -> 10_000L
        TransportMode.CAR -> 15_000L
        TransportMode.RAIL,
        TransportMode.PLANE -> 30_000L
        TransportMode.UNKNOWN -> 0L
    }

    // 海拔跳变（相对上一个已接受样本升降率超过每秒 3 米）先扣下
    // 不入窗；连续 3 个跳变样本彼此一致，说明是定位重获后的
    // 新基准，整窗作废后以新海拔重新起窗，不把跳变算成升降。
    private fun acceptAltitude(capturedAtMs: Long, altitudeM: Double) {
        val sample = AltitudeSample(capturedAtMs, altitudeM)
        val last = lastAcceptedAltitude
        if (last != null) {
            if (capturedAtMs <= last.atMs) return
            val dtSec = (capturedAtMs - last.atMs) / 1000.0
            val rate = abs(altitudeM - last.altitudeM) / dtSec
            if (rate > MAX_ALTITUDE_JUMP_RATE_MPS) {
                acceptJumpSample(sample)
                return
            }
        }
        jumpSamples.clear()
        lastAcceptedAltitude = sample
        altitudeWindow.addLast(sample)
    }

    private fun acceptJumpSample(sample: AltitudeSample) {
        val previousJump = jumpSamples.lastOrNull()
        val consistent = previousJump != null &&
            sample.atMs > previousJump.atMs &&
            abs(sample.altitudeM - previousJump.altitudeM) /
            ((sample.atMs - previousJump.atMs) / 1000.0) <= JUMP_CONSISTENT_RATE_MPS
        if (!consistent) jumpSamples.clear()
        jumpSamples.add(sample)
        if (jumpSamples.size >= JUMP_REBASELINE_COUNT) {
            altitudeWindow.clear()
            currentVertical = VerticalMode.NONE
            lastAcceptedAltitude = sample
            altitudeWindow.addLast(sample)
            jumpSamples.clear()
        }
    }

    private fun pruneAltitudeWindow(nowMs: Long) {
        while (true) {
            val first = altitudeWindow.firstOrNull() ?: return
            if (nowMs - first.atMs <= ALTITUDE_WINDOW_MS) return
            altitudeWindow.removeFirst()
        }
    }

    private fun evaluateVertical(nowMs: Long): VerticalMode {
        // 坐车及以上不判垂直（盘山公路与飞行爬升不是爬山）；
        // 档位未知时也不判，等水平档位先定下来。
        val stairsBand = current == TransportMode.STILL ||
            current == TransportMode.WALK
        val climbingBand = current == TransportMode.RUN ||
            current == TransportMode.BIKE
        if (!stairsBand && !climbingBand) {
            currentVertical = VerticalMode.NONE
            return VerticalMode.NONE
        }
        // 最近 30 秒内没有有效速度，水平状态已不可信，不判垂直。
        val lastValid = lastValidSpeedMs
        if (lastValid == null || nowMs - lastValid > MAX_SAMPLE_GAP_MS) {
            currentVertical = VerticalMode.NONE
            return VerticalMode.NONE
        }
        val rising = sustainedRiseDirection(nowMs) ?: run {
            currentVertical = VerticalMode.NONE
            return VerticalMode.NONE
        }
        val vertical = when {
            rising && stairsBand -> VerticalMode.UP_STAIRS
            rising -> VerticalMode.CLIMBING
            stairsBand -> VerticalMode.DOWN_STAIRS
            else -> VerticalMode.DESCENDING
        }
        currentVertical = vertical
        return vertical
    }

    // 返回 true 表示持续上升，false 表示持续下降，null 表示
    // 证据不足。已在垂直状态中时门槛放宽（迟滞），防临界闪烁；
    // 升降率过高（电梯、车辆）一律不认定。
    private fun sustainedRiseDirection(nowMs: Long): Boolean? {
        val samples = altitudeWindow.toList()
        if (samples.size < MIN_ALTITUDE_SAMPLES) return null
        // 最后一个海拔样本太旧，窗口证据已过期，不再维持垂直状态。
        if (nowMs - samples.last().atMs > MAX_SAMPLE_GAP_MS) return null
        val spanMs = samples.last().atMs - samples.first().atMs
        if (spanMs < MIN_ALTITUDE_SPAN_MS) return null

        val edgeCount = minOf(EDGE_SAMPLE_COUNT, samples.size / 2)
        val head = samples.take(edgeCount)
        val tail = samples.takeLast(edgeCount)
        val headAlt = head.sumOf { it.altitudeM } / edgeCount
        val tailAlt = tail.sumOf { it.altitudeM } / edgeCount
        val headAtMs = head.sumOf { it.atMs } / edgeCount
        val tailAtMs = tail.sumOf { it.atMs } / edgeCount
        val centerDtSec = (tailAtMs - headAtMs) / 1000.0
        if (centerDtSec <= 0.0) return null

        val deltaM = tailAlt - headAlt
        val rateMps = deltaM / centerDtSec
        if (abs(rateMps) > MAX_VERTICAL_RATE_MPS) return null
        val slopeMps = regressionSlopeMps(samples)
        if ((deltaM > 0.0) != (slopeMps > 0.0)) return null

        val continuing = currentVertical != VerticalMode.NONE &&
            (currentVertical == VerticalMode.UP_STAIRS ||
                currentVertical == VerticalMode.CLIMBING) == (deltaM > 0.0)
        val minDelta = if (continuing) CONTINUE_MIN_DELTA_M else ENTER_MIN_DELTA_M
        val minRate = if (continuing) CONTINUE_MIN_RATE_MPS else ENTER_MIN_RATE_MPS
        val minSlope = if (continuing) CONTINUE_MIN_SLOPE_MPS else ENTER_MIN_SLOPE_MPS
        if (abs(deltaM) < minDelta) return null
        if (abs(rateMps) < minRate) return null
        if (abs(slopeMps) < minSlope) return null
        return deltaM > 0.0
    }

    private fun regressionSlopeMps(samples: List<AltitudeSample>): Double {
        val originMs = samples.first().atMs
        val timesSec = samples.map { (it.atMs - originMs) / 1000.0 }
        val meanTime = timesSec.average()
        val meanAlt = samples.sumOf { it.altitudeM } / samples.size
        var numerator = 0.0
        var denominator = 0.0
        for (index in samples.indices) {
            val dt = timesSec[index] - meanTime
            numerator += dt * (samples[index].altitudeM - meanAlt)
            denominator += dt * dt
        }
        return if (denominator <= 0.0) 0.0 else numerator / denominator
    }

    private fun buildLabel(
        transport: TransportMode,
        vertical: VerticalMode,
        speedKmh: Float?,
    ): String {
        val builder = StringBuilder(transport.label)
        if (vertical != VerticalMode.NONE) {
            builder.append('·').append(vertical.label)
        }
        if (speedKmh != null) {
            builder.append(' ').append(formatSpeedKmh(speedKmh)).append("km/h")
        }
        return builder.toString()
    }

    // 小于 10 显示一位小数（整数时省略小数点），其余四舍五入取整。
    private fun formatSpeedKmh(speedKmh: Float): String {
        if (speedKmh >= 10f) return speedKmh.roundToInt().toString()
        val rounded = (speedKmh * 10f).roundToInt() / 10f
        return if (rounded == rounded.roundToInt().toFloat()) {
            rounded.roundToInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }

    private companion object {
        const val MPS_TO_KMH = 3.6f
        const val MAX_ACCURACY_M = 100f
        const val HYSTERESIS_UP = 1.1f
        const val HYSTERESIS_DOWN = 0.9f
        const val MAX_SAMPLE_GAP_MS = 30_000L

        const val ALTITUDE_WINDOW_MS = 60_000L
        const val MIN_ALTITUDE_SAMPLES = 4
        const val MIN_ALTITUDE_SPAN_MS = 20_000L
        const val EDGE_SAMPLE_COUNT = 3
        const val MAX_ALTITUDE_JUMP_RATE_MPS = 3.0
        const val JUMP_CONSISTENT_RATE_MPS = 1.0
        const val JUMP_REBASELINE_COUNT = 3

        const val ENTER_MIN_DELTA_M = 4.0
        const val ENTER_MIN_RATE_MPS = 0.06
        const val ENTER_MIN_SLOPE_MPS = 0.05
        const val CONTINUE_MIN_DELTA_M = 2.5
        const val CONTINUE_MIN_RATE_MPS = 0.04
        const val CONTINUE_MIN_SLOPE_MPS = 0.03
        const val MAX_VERTICAL_RATE_MPS = 0.6
    }
}
