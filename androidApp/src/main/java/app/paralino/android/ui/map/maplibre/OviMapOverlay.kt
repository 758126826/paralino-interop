package app.paralino.android.ui.map.maplibre

import app.paralino.android.utils.L10n

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Card
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import org.jetbrains.compose.resources.DrawableResource

/**
 * 奥维式主页地图外壳（参考图：卫星全屏 + 上下半透明栏）：
 * 顶部 个人/搜索/共享/路线/主页，底部 定位/编辑/收藏/我在这/更多，
 * 右下比例尺、左下图层与缩放、左侧指南针。深梅半透明底 + 白字，
 * 选中态嫩粉点缀，与白玉嫩粉主题一致；上下栏五等分左右对齐。
 * 本文件只负责长相与通用面板件，状态与逻辑在
 * HomeScreenMapLibreMapComposable。
 */

/** 奥维工具面板：编辑（标绘/测量/轨迹）、收藏夹、更多（图层等）、路线。 */
enum class OviPanel { NONE, EDIT, FAVORITES, MORE, ROUTE }

/** 地图点选模式：标绘点/线/面、测距、测面积；NONE 为普通浏览。 */
enum class OviEditMode {
    NONE, SKETCH_POINT, SKETCH_LINE, SKETCH_POLYGON, MEASURE_DISTANCE, MEASURE_AREA,
}

private val OviBarBackground = Color(0xFF2B1A20).copy(alpha = 0.58f)
private val OviBarBackgroundBottom = Color(0xFF2B1A20).copy(alpha = 0.66f)

@Composable
private fun OviBarItem(
    label: String,
    icon: DrawableResource?,
    active: Boolean,
    badgeDot: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            if (icon != null) {
                Icon(
                    painter = icon.asPainterResource(),
                    contentDescription = null,
                    tint = if (active) AppColors.accentLight else Color.White,
                    modifier = Modifier.size(23.dp),
                )
            } else {
                // 扫一扫：自绘取景框（四角 + 中线），无现成图标资源。
                Canvas(modifier = Modifier.size(23.dp)) {
                    val color = if (active) AppColors.accentLight else Color.White
                    val w = size.width
                    val h = size.height
                    val arm = w * 0.30f
                    val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
                    // 四个角
                    drawLine(color, Offset(0f, arm), Offset(0f, 0f), stroke.width)
                    drawLine(color, Offset(0f, 0f), Offset(arm, 0f), stroke.width)
                    drawLine(color, Offset(w - arm, 0f), Offset(w, 0f), stroke.width)
                    drawLine(color, Offset(w, 0f), Offset(w, arm), stroke.width)
                    drawLine(color, Offset(w, h - arm), Offset(w, h), stroke.width)
                    drawLine(color, Offset(w, h), Offset(w - arm, h), stroke.width)
                    drawLine(color, Offset(arm, h), Offset(0f, h), stroke.width)
                    drawLine(color, Offset(0f, h), Offset(0f, h - arm), stroke.width)
                    drawLine(
                        AppColors.rose,
                        Offset(w * 0.12f, h / 2f),
                        Offset(w * 0.88f, h / 2f),
                        stroke.width,
                    )
                }
            }
            if (badgeDot) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(AppColors.roseStrong)
                        .border(1.dp, Color.White, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) AppColors.accentLight else Color.White,
            maxLines = 1,
        )
    }
}

/** 顶部半透明栏：个人 / 搜索 / 共享 / 路线 / 主页，五等分。共享直达功能按钮里「位置」的全部功能（原扫一扫不管用，已改）。 */
@Composable
fun OviTopBar(
    searchActive: Boolean,
    routeActive: Boolean,
    onPersonal: () -> Unit,
    onSearch: () -> Unit,
    onShare: () -> Unit,
    onRoute: () -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(OviBarBackground)
            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OviBarItem(
            label = L10n.t("个人"),
            icon = CoreAppIcons.Person,
            active = false,
            modifier = Modifier.weight(1f),
            onClick = onPersonal,
        )
        OviBarItem(
            label = L10n.t("搜索"),
            icon = CoreAppIcons.Search,
            active = searchActive,
            modifier = Modifier.weight(1f),
            onClick = onSearch,
        )
        OviBarItem(
            label = L10n.t("共享"),
            icon = CoreAppIcons.ShareLocation,
            active = false,
            modifier = Modifier.weight(1f),
            onClick = onShare,
        )
        OviBarItem(
            label = L10n.t("路线"),
            icon = CoreAppIcons.RouteLineWithDotsOnEnds,
            active = routeActive,
            modifier = Modifier.weight(1f),
            onClick = onRoute,
        )
        OviBarItem(
            label = L10n.t("主页"),
            icon = CoreAppIcons.Home,
            active = false,
            modifier = Modifier.weight(1f),
            onClick = onHome,
        )
    }
}

/** 底部半透明栏：定位 / 编辑 / 收藏 / 我在这 / 更多，五等分。 */
@Composable
fun OviBottomBar(
    locating: Boolean,
    panel: OviPanel,
    recording: Boolean,
    onLocate: () -> Unit,
    onEdit: () -> Unit,
    onFavorites: () -> Unit,
    onImHere: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 4.dp, shape = RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(OviBarBackgroundBottom)
            .border(1.dp, AppColors.accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OviBarItem(
            label = if (locating) L10n.t("定位中…") else L10n.t("定位"),
            icon = CoreAppIcons.TargetCircles,
            active = locating,
            modifier = Modifier.weight(1f),
            onClick = onLocate,
        )
        OviBarItem(
            label = L10n.t("编辑"),
            icon = CoreAppIcons.Edit,
            active = panel == OviPanel.EDIT,
            badgeDot = recording,
            modifier = Modifier.weight(1f),
            onClick = onEdit,
        )
        OviBarItem(
            label = L10n.t("收藏"),
            icon = CoreAppIcons.Star,
            active = panel == OviPanel.FAVORITES,
            modifier = Modifier.weight(1f),
            onClick = onFavorites,
        )
        OviBarItem(
            label = L10n.t("我在这"),
            icon = CoreAppIcons.LocationOnFilled,
            active = false,
            modifier = Modifier.weight(1f),
            onClick = onImHere,
        )
        OviBarItem(
            label = L10n.t("更多"),
            icon = CoreAppIcons.MoreVert,
            active = panel == OviPanel.MORE,
            modifier = Modifier.weight(1f),
            onClick = onMore,
        )
    }
}

/**
 * 比例尺（右下，奥维同款）：刻度线 + 距离文字，白字描边感靠
 * 半透明深底衬托，卫星图上可读。
 */
@Composable
fun OviScaleBar(scale: OviGeo.ScaleBar?, modifier: Modifier = Modifier) {
    if (scale == null) return
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF2B1A20).copy(alpha = 0.45f))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            text = scale.label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
        )
        Canvas(
            modifier = Modifier
                .width(scale.widthDp.dp)
                .height(7.dp),
        ) {
            val y = size.height - 1.5f
            val tick = size.height
            drawLine(Color.White, Offset(0f, y), Offset(size.width, y), 2.5f)
            drawLine(Color.White, Offset(0f, y - tick + 2f), Offset(0f, y), 2.5f)
            drawLine(
                Color.White,
                Offset(size.width / 2f, y - tick / 2f),
                Offset(size.width / 2f, y),
                2f,
            )
            drawLine(
                Color.White,
                Offset(size.width, y - tick + 2f),
                Offset(size.width, y),
                2.5f,
            )
        }
    }
}

/**
 * 左下读数：当前图层 + 缩放级 + 地图中心经纬度（对应参考图左下
 * Custom(207) 位）。[onClick] 非空时整条可点（复制经纬度），
 * 为空（地图还没加载出中心坐标）时只是普通读数。
 */
@Composable
fun OviMapReadout(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF2B1A20).copy(alpha = 0.45f))
            .then(
                if (onClick != null) {
                    Modifier
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics {
                            contentDescription = L10n.t("复制经纬度")
                        }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/**
 * 指南针：红针指北，随手机朝向（或地图旋转）转动，点按回正北。
 * [headingDegrees] 为手机朝向（0=北），无传感器时传地图 bearing。
 */
@Composable
fun OviCompass(
    headingDegrees: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .shadow(elevation = 3.dp, shape = CircleShape)
            .clip(CircleShape)
            .background(Color(0xFF2B1A20).copy(alpha = 0.58f))
            .border(1.dp, AppColors.accent.copy(alpha = 0.45f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = L10n.t("指南针，点按回正北")
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(38.dp)
                .rotate(-headingDegrees),
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = size.minDimension * 0.42f
            // 北针（嫩红）+ 南针（白玉）
            val north = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + r * 0.28f, cy)
                lineTo(cx - r * 0.28f, cy)
                close()
            }
            val south = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx, cy + r)
                lineTo(cx + r * 0.28f, cy)
                lineTo(cx - r * 0.28f, cy)
                close()
            }
            drawPath(north, AppColors.roseStrong)
            drawPath(south, Color(0xFFFAF7F2))
            drawCircle(Color.White, radius = r * 0.14f, center = Offset(cx, cy))
        }
        Text(
            text = L10n.t("北"),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 2.dp),
        )
    }
}

/** 工具面板卡：白玉底、嫩粉描边，内容可滚动，标题行带关闭。 */
@Composable
fun OviPanelCard(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        elevation = 5.dp,
        backgroundColor = MaterialTheme.colors.surface.copy(alpha = 0.97f),
    ) {
        Column(
            modifier = Modifier
                .border(
                    1.dp,
                    AppColors.accent.copy(alpha = 0.40f),
                    RoundedCornerShape(20.dp),
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = AppColors.accentDark,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = L10n.t("关闭"),
                    fontSize = 14.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onClose)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                content()
            }
        }
    }
}

/** 面板内工具按钮：选中深玫红填充，未选嫩粉内嵌底。 */
@Composable
fun OviToolButton(
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    !enabled -> MaterialTheme.colors.onSurface.copy(alpha = 0.06f)
                    active -> AppColors.accentDark
                    else -> AppColors.jadeInset
                },
            )
            .border(
                1.dp,
                if (active) AppColors.accentDark else AppColors.accent.copy(alpha = 0.35f),
                RoundedCornerShape(12.dp),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = when {
                !enabled -> MaterialTheme.colors.onSurface.copy(alpha = 0.35f)
                active -> Color.White
                else -> AppColors.accentDark
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 图层叠加开关行。 */
@Composable
fun OviToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AppColors.accentDark,
            ),
        )
    }
}

/** 面板内说明小字。 */
@Composable
fun OviPanelNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.body2,
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
    )
}
