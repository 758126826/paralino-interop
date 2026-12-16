package app.paralino.android.interop.ui.map

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.android.interop.presence.Gender
import java.io.File
import app.paralino.android.interop.presence.MotionState
import app.paralino.android.interop.presence.TransportMode
import app.paralino.android.interop.presence.VerticalMode
import app.paralino.android.ui.map.maplibre.MAP_MARKER_ICON_SIZE_DP
import app.paralino.android.ui.map.maplibre.rememberComposeImageBitmap
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.delay
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.VectorSource
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 地图小人物标记（第三十阶段 B）：对方位置不再是图钉，而是一个
 * 自绘矢量小人——女粉红裙装长发、男蓝短发裤装、未设置灰；
 * 姿态随 MotionClassifier 判定的状态变化：
 * 静止站立、走路摆腿摆臂、跑步大摆+前倾、骑车/坐车/高铁/飞机
 * 在小人旁加对应自绘交通小图标（圆徽章），上下楼/爬山加上下箭头。
 * 图标下方小字为状态 label（画进位图，不依赖地图样式字体，
 * 高德栅格样式无 glyphs 时 SymbolLayer textField 也能显示；
 * 底部状态卡同时显示 label+速度，见 OwnMapScreen）。
 * 不用任何 emoji 图片，全部 Canvas 自绘。
 *
 * 动画实现：帧桶重绘位图。MapLibre SymbolLayer 的图标是静态
 * 位图（[rememberComposeImageBitmap]，androidApp 同模块 internal
 * 可见），所以用 LaunchedEffect 每 125ms（约 8fps，跑步 90ms）
 * 推一帧，frame 桶号进位图 remember 的 key，触发重绘一帧小人
 * （phase=frame%8/8 驱动摆腿摆臂）。静止/过期不推帧、不重绘，
 * 省电也不冒充实时。位置更新（约 5 秒一报）时父层重组会顺带
 * 重绘一帧，属正常。
 *
 * 未验证：真机动画流畅度、位图重绘开销、MapLibre 内容组合里
 * LaunchedEffect 是否按预期运行，均待双机实测（本阶段不编译）。
 */
@Composable
fun PersonPresenceMarker(
    marker: PeerMapMarker,
    motionState: MotionState?,
    source: VectorSource,
    onClick: () -> Unit,
    // 本地头像图片（任务 2）：null 时名字牌头像圆显示首字；
    // marker.title 已是备注优先的显示名（OwnMapScreen 解析）。
    avatarFile: File? = null,
) {
    val avatarBitmap = remember(
        avatarFile?.absolutePath,
        avatarFile?.lastModified(),
    ) {
        avatarFile?.let { file ->
            try {
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = 4 },
                )
            } catch (error: Exception) {
                null
            }
        }
    }
    val pose = poseOf(motionState?.transport)
    val verticalDir = verticalDirOf(motionState?.vertical)
    val label = motionState?.label?.takeIf { it.isNotBlank() } ?: L10n.t("位置")
    val stale = marker.isStale()
    // 只有真正在动且数据新鲜时才推帧；静止/过期冻结在站立帧。
    val animated = !stale && pose != PersonPose.STILL

    var frame by remember(marker.markerId) { mutableIntStateOf(0) }
    LaunchedEffect(marker.markerId, pose, animated) {
        if (!animated) return@LaunchedEffect
        val frameDelayMs = when (pose) {
            PersonPose.RUNNING -> 90L
            PersonPose.WALKING -> 125L
            else -> 250L // 交通工具只轻轻上下浮动，4fps 足够
        }
        while (true) {
            delay(frameDelayMs)
            frame += 1
        }
    }
    val frameBucket = if (animated) frame % FRAMES_PER_CYCLE else 0
    val phase = frameBucket.toFloat() / FRAMES_PER_CYCLE

    SymbolLayer(
        id = "peer-person-${marker.markerId}",
        source = source,
        iconImage = image(
            rememberComposeImageBitmap(
                marker.markerId,
                marker.gender,
                pose,
                verticalDir,
                label,
                stale,
                frameBucket,
                marker.title,
                avatarFile?.absolutePath ?: "",
                avatarFile?.lastModified() ?: 0L,
            ) {
                PersonPresenceContent(
                    gender = marker.gender,
                    pose = pose,
                    verticalDir = verticalDir,
                    label = label,
                    phase = phase,
                    stale = stale,
                    displayName = marker.title,
                    avatarBitmap = avatarBitmap,
                )
            },
        ),
        iconAllowOverlap = const(true),
        textAllowOverlap = const(true),
        iconIgnorePlacement = const(true),
        textIgnorePlacement = const(true),
        onClick = {
            onClick()
            ClickResult.Consume
        },
        sortKey = const(19f),
        // 位图下半是状态小字、上半是小人，中心锚点让小人脚下
        // 大致压在坐标点上（与精度圈同心）。
        iconAnchor = const(SymbolAnchor.Center),
    )
}

private const val FRAMES_PER_CYCLE = 8

/** 小人姿态（由 TransportMode 归一化而来）。 */
internal enum class PersonPose {
    STILL, WALKING, RUNNING, CYCLING, DRIVING, TRAIN, FLIGHT,
}

/** 上下方向（由 VerticalMode 归一化而来）。 */
internal enum class VerticalDir { NONE, UP, DOWN }

/**
 * TransportMode → 姿态。按枚举名别名匹配而非写死条目引用：
 * A 组并行新建、条目命名若微调（如 DRIVING/IN_VEHICLE、
 * TRAIN/HIGH_SPEED_TRAIN），这里仍能对上；认不出按静止画，
 * 不编造状态。label 仍以 MotionState.label 原文展示。
 */
internal fun poseOf(mode: TransportMode?): PersonPose {
    val name = mode?.name?.uppercase() ?: return PersonPose.STILL
    return when {
        name.contains("RUN") || name.contains("JOG") -> PersonPose.RUNNING
        name.contains("WALK") || name.contains("FOOT") -> PersonPose.WALKING
        name.contains("CYCL") || name.contains("BIKE") ||
            name.contains("BICYCLE") -> PersonPose.CYCLING
        name.contains("TRAIN") || name.contains("RAIL") ||
            name.contains("SUBWAY") || name.contains("METRO") ||
            name == "HSR" -> PersonPose.TRAIN
        name.contains("FLIGHT") || name.contains("FLY") ||
            name.contains("PLANE") || name.contains("AIRCRAFT") ||
            name.contains("AIR") -> PersonPose.FLIGHT
        name.contains("DRIV") || name.contains("CAR") ||
            name.contains("VEHICLE") || name.contains("MOTOR") ->
            PersonPose.DRIVING
        else -> PersonPose.STILL
    }
}

/** VerticalMode → 上/下箭头方向；先判下行，避免 STAIRS_DOWN 误判。 */
internal fun verticalDirOf(mode: VerticalMode?): VerticalDir {
    val name = mode?.name?.uppercase() ?: return VerticalDir.NONE
    return when {
        name.contains("DOWN") || name.contains("DESCEND") ||
            name.contains("DOWNHILL") -> VerticalDir.DOWN
        name.contains("UP") || name.contains("ASCEND") ||
            name.contains("CLIMB") || name.contains("UPHILL") ->
            VerticalDir.UP
        else -> VerticalDir.NONE
    }
}

/** 性别配色（按枚举名匹配，理由同 [poseOf]）。 */
private data class PersonPalette(
    val hair: Color,
    val top: Color,
    val bottom: Color,
    val skin: Color,
    val shoes: Color,
    val isFemale: Boolean,
)

private fun paletteOf(gender: Gender): PersonPalette = when (gender.name.uppercase()) {
    "FEMALE" -> PersonPalette(
        hair = Color(0xFF7A4A2B),
        top = AppColors.rose,
        bottom = AppColors.roseStrong,
        skin = Color(0xFFFFD9C4),
        shoes = AppColors.accentDark,
        isFemale = true,
    )
    "MALE" -> PersonPalette(
        hair = Color(0xFF263238),
        top = Color(0xFF2E7CD6),
        bottom = Color(0xFF1D4E89),
        skin = Color(0xFFFFD2A8),
        shoes = Color(0xFF37474F),
        isFemale = false,
    )
    else -> PersonPalette(
        hair = Color(0xFF9E9E9E),
        top = Color(0xFFCFD8DC),
        bottom = Color(0xFF90A4AE),
        skin = Color(0xFFE8E0D8),
        shoes = Color(0xFF757575),
        isFemale = false,
    )
}

/**
 * 小人本体（自绘 Canvas）。图标本体与本人导航箭头同尺寸：
 * 箭头画布 [MAP_MARKER_ICON_SIZE_DP]dp，小人物头顶到脚底
 * 约 47dp（内部设计稿高约 63 单位 × 0.75 缩放），同图出现
 * 大小一致；下方状态小字是文字标注，不计入图标本体。
 * 画布 72x76：白玉圆底小人居中（圆心压坐标点）、右下交通
 * 徽章、左上上下箭头、底部状态小字药丸。[phase] 0..1 驱动
 * 摆动一整周期。
 */
@Composable
internal fun PersonPresenceContent(
    gender: Gender,
    pose: PersonPose,
    verticalDir: VerticalDir,
    label: String,
    phase: Float,
    stale: Boolean,
    displayName: String = "",
    avatarBitmap: Bitmap? = null,
) {
    val palette = paletteOf(gender)
    Canvas(modifier = Modifier.size(72.dp, 76.dp)) {
        val scale = size.width / 72f
        withTransform({ scale(scale, scale, Offset.Zero) }) {
            // 设计稿坐标（cx=42、脚底 y=76）整体缩到箭头同高：
            // 绕轴点 (18,0) 缩放 0.75 恰把 cx 映到画布中心 36、
            // 脚底映到 y=57（单次变换，不依赖变换复合顺序），
            // 白玉圆心随之落在画布中心附近压坐标点。
            withTransform({
                scale(PERSON_SCALE, PERSON_SCALE, Offset(18f, 0f))
            }) {
                // 过期时各元素整体压淡（alpha），与新鲜位置一眼区分。
                drawPerson(palette, pose, phase, stale)
            }
            if (pose == PersonPose.CYCLING || pose == PersonPose.DRIVING ||
                pose == PersonPose.TRAIN || pose == PersonPose.FLIGHT
            ) {
                drawTransportBadge(pose, stale)
            }
            if (verticalDir != VerticalDir.NONE) {
                drawVerticalArrow(verticalDir, stale)
            }
            drawLabelPill(label, stale)
            // 名字牌（任务 2）：头像小圆 + 备注优先的显示名，
            // 压在小人头顶上方，地图上不用点开就知道是谁。
            if (displayName.isNotBlank()) {
                drawNamePlate(displayName, avatarBitmap, stale)
            }
        }
    }
}

/** 顶部名字牌：白底药丸，左侧头像圆（图片或首字），右侧名字。 */
private fun DrawScope.drawNamePlate(
    displayName: String,
    avatarBitmap: Bitmap?,
    stale: Boolean,
) {
    val alpha = if (stale) 0.55f else 1f
    val paint = Paint().apply {
        isAntiAlias = true
        textAlign = Paint.Align.LEFT
        textSize = 10f
        color = android.graphics.Color.argb(
            (255 * alpha).toInt(), 0x33, 0x33, 0x33,
        )
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT,
            android.graphics.Typeface.BOLD,
        )
    }
    var name = displayName.trim()
    while (name.length > 1 && paint.measureText(name) > 38f) {
        name = name.dropLast(1)
    }
    if (name != displayName.trim()) name += "…"
    val plateWidth = (27f + paint.measureText(name)).coerceAtMost(70f)
    val plateLeft = 36f - plateWidth / 2f
    val plateTop = 0.5f
    val plateHeight = 16f
    drawRoundRect(
        color = Color.White.copy(alpha = 0.94f * alpha),
        topLeft = Offset(plateLeft, plateTop),
        size = Size(plateWidth, plateHeight),
        cornerRadius = CornerRadius(8f, 8f),
    )
    drawRoundRect(
        color = AppColors.rose.copy(alpha = alpha),
        topLeft = Offset(plateLeft, plateTop),
        size = Size(plateWidth, plateHeight),
        cornerRadius = CornerRadius(8f, 8f),
        style = Stroke(width = 1.2f),
    )
    val avatarCenter = Offset(plateLeft + 9f, plateTop + plateHeight / 2f)
    val avatarRadius = 6.5f
    if (avatarBitmap != null) {
        val side = minOf(avatarBitmap.width, avatarBitmap.height)
        val src = Rect(
            (avatarBitmap.width - side) / 2,
            (avatarBitmap.height - side) / 2,
            (avatarBitmap.width + side) / 2,
            (avatarBitmap.height + side) / 2,
        )
        val dst = RectF(
            avatarCenter.x - avatarRadius,
            avatarCenter.y - avatarRadius,
            avatarCenter.x + avatarRadius,
            avatarCenter.y + avatarRadius,
        )
        with(drawContext.canvas.nativeCanvas) {
            val saveCount = save()
            val clip = android.graphics.Path().apply {
                addCircle(
                    avatarCenter.x, avatarCenter.y, avatarRadius,
                    android.graphics.Path.Direction.CW,
                )
            }
            clipPath(clip)
            drawBitmap(
                avatarBitmap, src, dst,
                Paint().apply {
                    isAntiAlias = true
                    this.alpha = (255 * alpha).toInt()
                },
            )
            restoreToCount(saveCount)
        }
    } else {
        drawCircle(
            color = AppColors.accentDark.copy(alpha = alpha),
            radius = avatarRadius,
            center = avatarCenter,
        )
        val initialPaint = Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            textSize = 8.5f
            color = android.graphics.Color.argb(
                (255 * alpha).toInt(), 0xFF, 0xFF, 0xFF,
            )
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD,
            )
        }
        drawContext.canvas.nativeCanvas.drawText(
            ContactDisplay.initialOf(displayName),
            avatarCenter.x,
            avatarCenter.y -
                (initialPaint.descent() + initialPaint.ascent()) / 2f,
            initialPaint,
        )
    }
    drawContext.canvas.nativeCanvas.drawText(
        name,
        plateLeft + 19f,
        plateTop + plateHeight / 2f -
            (paint.descent() + paint.ascent()) / 2f,
        paint,
    )
}

/** 小人物缩放：设计稿高约 63 单位 ×0.75 ≈ 47dp，与箭头 48dp 一致。 */
private const val PERSON_SCALE = 0.75f

private fun DrawScope.drawPerson(
    palette: PersonPalette,
    pose: PersonPose,
    phase: Float,
    stale: Boolean,
) {
    val alpha = if (stale) 0.45f else 1f
    fun Color.a(): Color = copy(alpha = alpha)

    val cx = 42f
    val groundY = 76f
    val hipY = 54f
    val shoulderY = 36f
    val headR = 9.5f
    val headCy = 24f

    val angle = phase * 2f * Math.PI.toFloat()
    val swingAmp = when (pose) {
        PersonPose.WALKING -> 9f
        PersonPose.RUNNING -> 14f
        else -> 0f
    }
    val swing = sin(angle) * swingAmp
    val liftAmp = when (pose) {
        PersonPose.WALKING -> 3f
        PersonPose.RUNNING -> 6.5f
        else -> 0f
    }
    val lean = when (pose) {
        PersonPose.RUNNING -> 7f
        PersonPose.WALKING -> 2f
        else -> 0f
    }
    val bob = when (pose) {
        PersonPose.WALKING -> -abs(sin(angle)) * 1.5f
        PersonPose.RUNNING -> -abs(sin(angle)) * 3f
        PersonPose.STILL -> 0f
        else -> sin(angle) * 1.2f // 交通工具轻轻浮动
    }

    // 白玉嫩粉圆底：卫星图（深绿/灰褐）上靠白玉底 + 嫩粉描边
    // 一眼可辨，占地与箭头的白圈+粉晕同量级；外圈柔影
    // 把标记从底图上「抬」起来，脚下小影子定位置。
    drawCircle(
        color = Color.Black.copy(alpha = 0.22f * alpha),
        radius = 30f,
        center = Offset(cx, 48.5f),
    )
    drawCircle(
        color = Color(0xFFFAF7F2).copy(alpha = 0.96f * alpha),
        radius = 29f,
        center = Offset(cx, 47f),
    )
    drawCircle(
        color = AppColors.accent.copy(alpha = alpha),
        radius = 29f,
        center = Offset(cx, 47f),
        style = Stroke(width = 2.6f),
    )
    drawCircle(
        color = AppColors.roseLight.copy(alpha = 0.8f * alpha),
        radius = 25.5f,
        center = Offset(cx, 47f),
        style = Stroke(width = 1.2f),
    )
    drawOval(
        color = Color(0xFF8D6E63).copy(alpha = 0.25f * alpha),
        topLeft = Offset(cx - 13f, groundY - 2.5f),
        size = Size(26f, 5f),
    )

    withTransform({ translate(0f, bob) }) {
        val hip = Offset(cx + lean * 0.35f, hipY)
        val shoulder = Offset(cx + lean * 0.8f, shoulderY)
        val head = Offset(cx + lean, headCy)

        // 腿（裙装露小腿、裤装整条裤腿）
        val legColor = if (palette.isFemale) palette.skin else palette.bottom
        val legWidth = if (palette.isFemale) 5f else 6.5f
        val feetApart = if (swingAmp == 0f) 5f else 0f
        val foot1 = Offset(
            hip.x + swing + feetApart,
            groundY - max(0f, cos(angle)) * liftAmp,
        )
        val foot2 = Offset(
            hip.x - swing - feetApart,
            groundY - max(0f, -cos(angle)) * liftAmp,
        )
        listOf(foot1, foot2).forEach { foot ->
            val knee = Offset(
                (hip.x + foot.x) / 2f + if (pose == PersonPose.RUNNING) 4f else 2f,
                (hip.y + foot.y) / 2f,
            )
            // 贴纸白边：先粗白线打底再压本色，卫星图上轮廓不糊。
            drawLine(Color.White.copy(alpha = alpha), hip, knee, legWidth + 2.4f, StrokeCap.Round)
            drawLine(Color.White.copy(alpha = alpha), knee, foot, legWidth + 2.4f, StrokeCap.Round)
            drawLine(legColor.a(), hip, knee, legWidth, StrokeCap.Round)
            drawLine(legColor.a(), knee, foot, legWidth, StrokeCap.Round)
            // 鞋
            drawLine(
                palette.shoes.a(),
                foot,
                Offset(foot.x + 5.5f, foot.y),
                4f,
                StrokeCap.Round,
            )
        }

        // 裙子（女）：腰到膝的梯形，随摆动轻晃
        if (palette.isFemale) {
            val sway = sin(angle) * 2f
            val skirt = Path().apply {
                moveTo(hip.x - 8f, hipY - 4f)
                lineTo(hip.x + 8f, hipY - 4f)
                lineTo(hip.x + 13f + sway, hipY + 12f)
                lineTo(hip.x - 13f + sway, hipY + 12f)
                close()
            }
            drawPath(
                skirt,
                Brush.verticalGradient(
                    colors = listOf(
                        AppColors.accent.copy(alpha = alpha),
                        palette.bottom.a(),
                    ),
                    startY = hipY - 4f,
                    endY = hipY + 12f,
                ),
            )
            drawPath(
                skirt,
                Color.White.copy(alpha = alpha),
                style = Stroke(width = 2f, join = StrokeJoin.Round),
            )
            // 裙摆白边小花边
            drawLine(
                Color.White.copy(alpha = 0.9f * alpha),
                Offset(hip.x - 11.5f + sway, hipY + 10.5f),
                Offset(hip.x + 11.5f + sway, hipY + 10.5f),
                2f,
                StrokeCap.Round,
            )
        }

        // 躯干：白边打底 + 上浅下深渐变（女嫩粉/男蓝/未设灰）
        drawLine(Color.White.copy(alpha = alpha), hip, shoulder, 15.4f, StrokeCap.Round)
        drawLine(
            Brush.verticalGradient(
                colors = listOf(
                    palette.top.copy(alpha = alpha),
                    palette.bottom.copy(alpha = alpha),
                ),
                startY = shoulderY,
                endY = hipY,
            ),
            hip,
            shoulder,
            13f,
            StrokeCap.Round,
        )
        // 白玉小领口
        drawCircle(Color.White.copy(alpha = alpha), 3.4f, Offset(shoulder.x, shoulderY + 1f))

        // 手臂：与同侧腿反向摆；跑步屈肘抬高
        val armSwing = swing * 0.8f
        val handY = if (pose == PersonPose.RUNNING) 46f else 52f
        val hand1 = Offset(shoulder.x - armSwing, handY)
        val hand2 = Offset(shoulder.x + armSwing, handY)
        listOf(hand1, hand2).forEach { hand ->
            val elbow = Offset(
                (shoulder.x + hand.x) / 2f - if (pose == PersonPose.RUNNING) 3f else 1f,
                (shoulder.y + hand.y) / 2f,
            )
            drawLine(Color.White.copy(alpha = alpha), shoulder, elbow, 7.6f, StrokeCap.Round)
            drawLine(Color.White.copy(alpha = alpha), elbow, hand, 6.6f, StrokeCap.Round)
            drawLine(palette.top.a(), shoulder, elbow, 5.5f, StrokeCap.Round)
            drawLine(palette.skin.a(), elbow, hand, 4.5f, StrokeCap.Round)
            drawCircle(palette.skin.a(), 3f, hand)
        }

        // 长发（女）：先画垂到肩下的发片，再压脸
        if (palette.isFemale) {
            drawRoundRect(
                color = palette.hair.a(),
                topLeft = Offset(head.x - 11f, head.y - 11f),
                size = Size(22f, 34f),
                cornerRadius = CornerRadius(11f, 11f),
            )
        }
        // 头 + 发型
        drawCircle(palette.skin.a(), headR, head)
        drawArc(
            color = palette.hair.a(),
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(head.x - headR, head.y - headR - 1f),
            size = Size(headR * 2f, headR * 2f),
        )
        if (palette.isFemale) {
            // 两侧发束
            drawLine(
                palette.hair.a(),
                Offset(head.x - headR + 1f, head.y - 2f),
                Offset(head.x - headR - 0.5f, head.y + 14f),
                4.5f,
                StrokeCap.Round,
            )
            drawLine(
                palette.hair.a(),
                Offset(head.x + headR - 1f, head.y - 2f),
                Offset(head.x + headR + 0.5f, head.y + 14f),
                4.5f,
                StrokeCap.Round,
            )
        }
        // 发丝高光：左上小弧，头发不闷成一团
        drawArc(
            color = Color.White.copy(alpha = 0.35f * alpha),
            startAngle = 200f,
            sweepAngle = 70f,
            useCenter = false,
            topLeft = Offset(head.x - headR + 1.5f, head.y - headR + 0.5f),
            size = Size(headR * 2f - 3f, headR * 2f - 3f),
            style = Stroke(width = 2f, cap = StrokeCap.Round),
        )
        if (palette.isFemale) {
            // 嫩粉蝴蝶结（右上发侧）：两瓣 + 中心结
            val bow = Offset(head.x + headR - 1f, head.y - headR + 1f)
            val bowColor = AppColors.roseStrong.a()
            drawCircle(bowColor, 3.6f, Offset(bow.x - 3.4f, bow.y))
            drawCircle(bowColor, 3.6f, Offset(bow.x + 3.4f, bow.y))
            drawCircle(Color.White.copy(alpha = alpha), 2.1f, bow)
            drawCircle(bowColor, 1.5f, bow)
        }
        // 腮红：女明显、男/未设淡淡一层，白玉嫩粉气
        val blush = AppColors.accent.copy(
            alpha = (if (palette.isFemale) 0.55f else 0.28f) * alpha,
        )
        drawCircle(blush, 2.6f, Offset(head.x - 5.6f, head.y + 3.4f))
        drawCircle(blush, 2.6f, Offset(head.x + 5.6f, head.y + 3.4f))
        // 脸：眼睛 + 微笑（小尺寸下保持简单）
        val faceColor = Color(0xFF4E342E).copy(alpha = alpha)
        drawCircle(faceColor, 1.3f, Offset(head.x - 3.2f, head.y + 0.5f))
        drawCircle(faceColor, 1.3f, Offset(head.x + 3.2f, head.y + 0.5f))
        drawCircle(Color.White.copy(alpha = alpha), 0.45f, Offset(head.x - 2.8f, head.y + 0.1f))
        drawCircle(Color.White.copy(alpha = alpha), 0.45f, Offset(head.x + 3.6f, head.y + 0.1f))
        drawArc(
            color = faceColor,
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(head.x - 3.5f, head.y + 1f),
            size = Size(7f, 6f),
            style = Stroke(width = 1.4f, cap = StrokeCap.Round),
        )
    }
}

/** 交通徽章：右下白圆 + 自绘小图标（骑车/坐车/高铁/飞机），随小人同比例缩小。 */
private fun DrawScope.drawTransportBadge(pose: PersonPose, stale: Boolean) {
    // 设计稿徽章心 (68,60) 绕轴点 (13,-10) 缩 0.8 恰映到
    // (57,46)，贴白玉圆右下缘（单次变换，顺序无关）。
    withTransform({
        scale(0.8f, 0.8f, Offset(13f, -10f))
    }) {
        drawTransportBadgeBody(pose, stale)
    }
}

private fun DrawScope.drawTransportBadgeBody(pose: PersonPose, stale: Boolean) {
    val alpha = if (stale) 0.45f else 1f
    val center = Offset(68f, 60f)
    val ring = when (pose) {
        PersonPose.CYCLING -> Color(0xFF2E9E5B)
        PersonPose.DRIVING -> Color(0xFF2E7CD6)
        PersonPose.TRAIN -> Color(0xFF7B4FA6)
        else -> Color(0xFF0097A7)
    }.copy(alpha = alpha)
    drawCircle(Color.White.copy(alpha = 0.95f * alpha), 13.5f, center)
    drawCircle(ring, 13.5f, center, style = Stroke(width = 2f))

    val ink = ring
    fun p(dx: Float, dy: Float) = Offset(center.x + dx, center.y + dy)
    when (pose) {
        PersonPose.CYCLING -> {
            // 两轮 + 车架
            drawCircle(ink, 4f, p(-6.5f, 5f), style = Stroke(width = 1.8f))
            drawCircle(ink, 4f, p(6.5f, 5f), style = Stroke(width = 1.8f))
            drawLine(ink, p(-6.5f, 5f), p(-1f, -3f), 1.8f, StrokeCap.Round)
            drawLine(ink, p(-1f, -3f), p(5f, -3f), 1.8f, StrokeCap.Round)
            drawLine(ink, p(5f, -3f), p(6.5f, 5f), 1.8f, StrokeCap.Round)
            drawLine(ink, p(-1f, -3f), p(1.5f, 5f), 1.8f, StrokeCap.Round)
            drawLine(ink, p(-3.5f, -5f), p(0.5f, -5f), 1.8f, StrokeCap.Round)
        }
        PersonPose.DRIVING -> {
            // 车身 + 车舱 + 两轮
            val cabin = Path().apply {
                moveTo(p(-6f, -1f).x, p(-6f, -1f).y)
                lineTo(p(-3.5f, -6f).x, p(-3.5f, -6f).y)
                lineTo(p(3.5f, -6f).x, p(3.5f, -6f).y)
                lineTo(p(6f, -1f).x, p(6f, -1f).y)
                close()
            }
            drawPath(cabin, ink)
            drawRoundRect(
                color = ink,
                topLeft = p(-10f, -1f),
                size = Size(20f, 6.5f),
                cornerRadius = CornerRadius(3f, 3f),
            )
            drawCircle(Color.White.copy(alpha = alpha), 2.6f, p(-6f, 6f))
            drawCircle(Color.White.copy(alpha = alpha), 2.6f, p(6f, 6f))
            drawCircle(ink, 1.6f, p(-6f, 6f))
            drawCircle(ink, 1.6f, p(6f, 6f))
        }
        PersonPose.TRAIN -> {
            // 车头 + 车窗 + 轨道
            drawRoundRect(
                color = ink,
                topLeft = p(-7.5f, -9.5f),
                size = Size(15f, 16f),
                cornerRadius = CornerRadius(4f, 4f),
            )
            drawRoundRect(
                color = Color.White.copy(alpha = alpha),
                topLeft = p(-5f, -7f),
                size = Size(10f, 5.5f),
                cornerRadius = CornerRadius(2f, 2f),
            )
            drawCircle(Color.White.copy(alpha = alpha), 1.7f, p(-3.5f, 3f))
            drawCircle(Color.White.copy(alpha = alpha), 1.7f, p(3.5f, 3f))
            drawLine(ink, p(-8f, 9.5f), p(8f, 9.5f), 1.8f, StrokeCap.Round)
            drawLine(ink, p(-5f, 6.5f), p(-7f, 9.5f), 1.8f, StrokeCap.Round)
            drawLine(ink, p(5f, 6.5f), p(7f, 9.5f), 1.8f, StrokeCap.Round)
        }
        PersonPose.FLIGHT -> {
            // 机身斜向上 + 机翼 + 尾翼
            val body = Path().apply {
                moveTo(p(-9f, 7f).x, p(-9f, 7f).y)
                quadraticTo(
                    p(2f, -2f).x, p(2f, -2f).y,
                    p(9.5f, -7.5f).x, p(9.5f, -7.5f).y,
                )
                quadraticTo(
                    p(3f, 3f).x, p(3f, 3f).y,
                    p(-5f, 9f).x, p(-5f, 9f).y,
                )
                close()
            }
            drawPath(body, ink)
            val wing = Path().apply {
                moveTo(p(-1f, 1f).x, p(-1f, 1f).y)
                lineTo(p(-7f, -4f).x, p(-7f, -4f).y)
                lineTo(p(2.5f, -3f).x, p(2.5f, -3f).y)
                close()
            }
            drawPath(wing, ink)
            val tail = Path().apply {
                moveTo(p(-8f, 6f).x, p(-8f, 6f).y)
                lineTo(p(-10f, 0f).x, p(-10f, 0f).y)
                lineTo(p(-4.5f, 3.5f).x, p(-4.5f, 3.5f).y)
                close()
            }
            drawPath(tail, ink)
        }
        else -> Unit
    }
}

/** 上下楼/爬山箭头：左上双重箭头，上行绿、下行橙，白描边保底。 */
private fun DrawScope.drawVerticalArrow(dir: VerticalDir, stale: Boolean) {
    val alpha = if (stale) 0.45f else 1f
    val color = (if (dir == VerticalDir.UP) {
        Color(0xFF2E9E5B)
    } else {
        Color(0xFFEF7D1A)
    }).copy(alpha = alpha)
    val x = 11f
    val ys = listOf(20f, 29f)
    ys.forEach { y ->
        val tipY = if (dir == VerticalDir.UP) y - 5f else y + 5f
        val baseY = if (dir == VerticalDir.UP) y + 3f else y - 3f
        // 白描边先行，卫星图上也看得清
        drawLine(
            Color.White.copy(alpha = 0.9f * alpha),
            Offset(x - 5f, baseY), Offset(x, tipY), 5.5f, StrokeCap.Round,
        )
        drawLine(
            Color.White.copy(alpha = 0.9f * alpha),
            Offset(x + 5f, baseY), Offset(x, tipY), 5.5f, StrokeCap.Round,
        )
        drawLine(color, Offset(x - 5f, baseY), Offset(x, tipY), 3f, StrokeCap.Round)
        drawLine(color, Offset(x + 5f, baseY), Offset(x, tipY), 3f, StrokeCap.Round)
    }
}

/** 底部状态小字药丸：白底 + 状态 label，长文案自动缩字号。 */
private fun DrawScope.drawLabelPill(label: String, stale: Boolean) {
    val alpha = if (stale) 0.55f else 1f
    val paint = Paint().apply {
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        textSize = 10.5f
        color = android.graphics.Color.argb(
            (255 * alpha).toInt(), 0x33, 0x33, 0x33,
        )
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT,
            android.graphics.Typeface.BOLD,
        )
    }
    while (paint.measureText(label) > 54f && paint.textSize > 8f) {
        paint.textSize -= 0.5f
    }
    val pillWidth = (paint.measureText(label) + 14f).coerceAtMost(68f)
    val pillTop = 59f
    val pillHeight = 15f
    drawRoundRect(
        color = Color.White.copy(alpha = 0.94f * alpha),
        topLeft = Offset(36f - pillWidth / 2f, pillTop),
        size = Size(pillWidth, pillHeight),
        cornerRadius = CornerRadius(8f, 8f),
    )
    drawRoundRect(
        color = AppColors.rose.copy(alpha = alpha),
        topLeft = Offset(36f - pillWidth / 2f, pillTop),
        size = Size(pillWidth, pillHeight),
        cornerRadius = CornerRadius(8f, 8f),
        style = Stroke(width = 1.2f),
    )
    drawContext.canvas.nativeCanvas.drawText(
        label,
        36f,
        pillTop + pillHeight / 2f - (paint.descent() + paint.ascent()) / 2f,
        paint,
    )
}
