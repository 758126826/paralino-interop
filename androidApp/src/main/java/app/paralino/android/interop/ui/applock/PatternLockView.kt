package app.paralino.android.interop.ui.applock

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 3×3 手势图案绘制组件（Compose Canvas + 拖动手势，零新增依赖）。
 *
 * 节点编号（与核心层约定，见 AppLockUiModels.isPatternValid）：
 * ```
 * 0 1 2
 * 3 4 5
 * 6 7 8
 * ```
 * 行为对齐系统手势锁：
 * - 手指划过节点即选中，轨迹连线跟随手指，选中节点高亮；
 * - 直线跳过中间节点时自动补选中间点（如 0→2 补 1、0→8 补 4），
 *   保证同一手势在任何画法下得到同一序列；
 * - 已选节点不重复加入；抬手回调完整节点序列（哪怕不足
 *   [MIN_PATTERN_NODES] 个也回调，由调用方决定提示文案）；
 * - [state] = ERROR 或 [errorTrigger] 变化时变红 + 左右抖动，随后自动清空；
 *   SUCCESS 时变 accent 色保持显示，由调用方决定何时切走/重置。
 *
 * 设置流程的「两次绘制一致校验」在 SetPatternScreen 内完成，
 * 本组件只负责单次绘制与状态呈现。
 *
 * @param onPatternComplete 抬手时回调节点序列（0..8，顺序即绘制顺序）。
 * @param enabled false 时不响应手势（如锁定倒计时 / 验证中），轨迹不更新。
 * @param errorTrigger 调用方每次判定错误时递增，触发变红抖动；
 *   与 [state] 二选一或叠加均可（state 管颜色保持，trigger 管一次性动画）。
 * @param resetTrigger 调用方递增时清空当前轨迹（进入下一步骤时用）。
 */
@Composable
fun PatternLockView(
    onPatternComplete: (List<Int>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    state: PatternDrawState = PatternDrawState.IDLE,
    errorTrigger: Int = 0,
    resetTrigger: Int = 0,
) {
    // 回调可能随父级重组变化，手势协程里始终调用最新一份
    val currentOnPatternComplete by rememberUpdatedState(onPatternComplete)
    val selected = remember { mutableStateListOf<Int>() }
    var fingerPosition by remember { mutableStateOf<Offset?>(null) }
    var showingError by remember { mutableStateOf(false) }
    val shakeOffset = remember { Animatable(0f) }

    val accent = interopAccentContent()
    val idleRing = MaterialTheme.colors.onSurface.copy(alpha = 0.32f)
    val idleDot = MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
    val lineColor = when {
        showingError || state == PatternDrawState.ERROR -> AppColors.redMain
        else -> AppColors.accent
    }
    val nodeColor = when {
        showingError || state == PatternDrawState.ERROR -> AppColors.redMain
        state == PatternDrawState.SUCCESS -> accent
        else -> accent
    }

    LaunchedEffect(resetTrigger) {
        if (resetTrigger > 0) {
            selected.clear()
            fingerPosition = null
            showingError = false
        }
    }

    LaunchedEffect(errorTrigger) {
        if (errorTrigger > 0) {
            showingError = true
            // 左右抖动：小幅快速往返，最后归零
            shakeOffset.animateTo(-14f, tween(durationMillis = 45))
            shakeOffset.animateTo(12f, tween(durationMillis = 70))
            shakeOffset.animateTo(-8f, tween(durationMillis = 60))
            shakeOffset.animateTo(6f, tween(durationMillis = 55))
            shakeOffset.animateTo(0f, tween(durationMillis = 50))
            delay(420)
            selected.clear()
            fingerPosition = null
            showingError = false
        }
    }

    Canvas(
        modifier = modifier
            // 小屏不溢出：宽度随父容器收缩（上限 288dp），保持正方形
            .widthIn(max = 288.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
            .semantics {
                contentDescription = L10n.t("手势图案绘制区，在九个点上滑动连成图案")
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val centers = patternNodeCenters(size.width.toFloat(), size.height.toFloat())
                val hitRadius = size.width / 3f * 0.34f

                fun nodeAt(position: Offset): Int? =
                    centers.indices.firstOrNull { index ->
                        (centers[index] - position).getDistance() <= hitRadius
                    }

                fun selectNode(node: Int) {
                    if (node in selected) return
                    val last = selected.lastOrNull()
                    if (last != null) {
                        // 跳点补选：直线经过的中间节点先加入
                        patternNodesBetween(last, node).forEach { middle ->
                            if (middle !in selected) selected.add(middle)
                        }
                    }
                    selected.add(node)
                }

                detectDragGestures(
                    onDragStart = { offset ->
                        selected.clear()
                        showingError = false
                        fingerPosition = offset
                        nodeAt(offset)?.let { selectNode(it) }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        fingerPosition = change.position
                        nodeAt(change.position)?.let { selectNode(it) }
                    },
                    onDragEnd = {
                        val result = selected.toList()
                        fingerPosition = null
                        if (result.isNotEmpty()) {
                            currentOnPatternComplete(result)
                        } else {
                            selected.clear()
                        }
                    },
                    onDragCancel = {
                        fingerPosition = null
                        selected.clear()
                    },
                )
            },
    ) {
        val centers = patternNodeCenters(size.width, size.height)
        val cell = size.minDimension / 3f

        // 轨迹连线（已选节点依次相连 + 最后一点连到手指）
        val points = selected.map { centers[it] }
        for (index in 0 until points.lastIndex) {
            drawLine(
                color = lineColor.copy(alpha = 0.85f),
                start = points[index],
                end = points[index + 1],
                strokeWidth = 7.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        val finger = fingerPosition
        if (points.isNotEmpty() && finger != null && enabled) {
            drawLine(
                color = lineColor.copy(alpha = 0.55f),
                start = points.last(),
                end = finger,
                strokeWidth = 7.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        // 九个节点：外圈 + 中心点，选中时 accent 淡底 + 实心
        centers.forEachIndexed { index, center ->
            val isSelected = index in selected
            if (isSelected) {
                drawCircle(
                    color = nodeColor.copy(alpha = 0.16f),
                    radius = cell * 0.34f,
                    center = center,
                )
            }
            drawCircle(
                color = if (isSelected) nodeColor else idleRing,
                radius = cell * 0.20f,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = if (isSelected) nodeColor else idleDot,
                radius = if (isSelected) 7.dp.toPx() else 5.dp.toPx(),
                center = center,
            )
        }
    }
}

/** 九个节点中心坐标（行优先 0..8），按画布宽高均分三等份取中心。 */
internal fun patternNodeCenters(width: Float, height: Float): List<Offset> =
    (0..8).map { index ->
        val col = index % 3
        val row = index / 3
        Offset(
            x = width / 3f * (col + 0.5f),
            y = height / 3f * (row + 0.5f),
        )
    }

/**
 * 两节点直线之间被跳过的中间节点（0 或 1 个）。
 * 只有横/竖/斜直线且间隔为 2 时才有中间点（如 0→2 中间 1、2→6 中间 4）；
 * 骑士步（如 0→7）不补点，与系统手势锁行为一致。
 */
internal fun patternNodesBetween(from: Int, to: Int): List<Int> {
    val fromCol = from % 3
    val fromRow = from / 3
    val toCol = to % 3
    val toRow = to / 3
    val colDiff = toCol - fromCol
    val rowDiff = toRow - fromRow
    val isStraightJump =
        (abs(colDiff) == 2 && rowDiff == 0) ||
            (abs(rowDiff) == 2 && colDiff == 0) ||
            (abs(colDiff) == 2 && abs(rowDiff) == 2)
    if (!isStraightJump) return emptyList()
    val middleCol = (fromCol + toCol) / 2
    val middleRow = (fromRow + toRow) / 2
    return listOf(middleRow * 3 + middleCol)
}

@Preview(name = L10n.t("手势绘制 · 浅色"), showBackground = true, heightDp = 420)
@Composable
private fun PatternLockPreviewLight() {
    var lastPattern by remember { mutableStateOf<List<Int>>(emptyList()) }
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = L10n.t("画出手势图案"),
                    style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(16.dp))
                PatternLockView(onPatternComplete = { lastPattern = it })
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (lastPattern.isEmpty()) {
                        L10n.tp(L10n.t("至少连接 "), (MIN_PATTERN_NODES), L10n.t(" 个点"))
                    } else {
                        L10n.tp(L10n.t("已绘制 "), (lastPattern.size), L10n.t(" 个点"))
                    },
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 13.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
    }
}

@Preview(
    name = L10n.t("手势绘制 · 深色（错误态）"),
    showBackground = true,
    heightDp = 420,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PatternLockPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = L10n.t("图案不正确，再试一次"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                        color = AppColors.redMain,
                    ),
                )
                Spacer(Modifier.height(16.dp))
                PatternLockView(
                    onPatternComplete = {},
                    state = PatternDrawState.ERROR,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = L10n.t("错误时轨迹变红并抖动，随后自动清空"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 13.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
    }
}
