package app.paralino.android.ui.map.maplibre

import app.paralino.android.utils.L10n

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.CopyTextButton
import app.paralino.android.interop.ui.CopyableText
import app.paralino.core.models.location.LatLng
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import java.util.Locale
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.VectorSource

/**
 * 主页地图叠加层（任务 4，只主页地图，功能里位置地图不挂）：
 * 上方搜索框 + 旁边的地图切换按钮（点开选地图源）、地名搜索
 * 结果列表、标记卡（标记后直接高德导航）、标记图钉与「标记」
 * 模式按钮。状态与逻辑在 HomeScreenMapLibreMapComposable，
 * 本文件只负责长相，文案中文硬编码与周边主页地图一致。
 */

/** 主页地图上的一个标记。[latLngWgs] 为 WGS-84 原始坐标。 */
data class HomeMapMarker(
    val title: String,
    val latLngWgs: LatLng,
    /** 反查到的地址（粘贴坐标搜索时填），null 表示还没查到。 */
    val address: String? = null,
)

/**
 * 搜索行：搜索框（地名或经纬度）+ 地图切换按钮。
 * 切换按钮显示当前图层名（如「谷歌 ▾」），点开/收起图层菜单
 * （[HomeMapLayerMenu]，由调用方在搜索行下方展开）。
 */
@Composable
fun HomeMapSearchRow(
    query: String,
    onQueryChange: (String) -> Unit,
    searching: Boolean,
    onSearch: () -> Unit,
    selectedLayer: MapLayer,
    layerMenuExpanded: Boolean,
    onLayerButtonClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    fun submitSearch() {
        focusManager.clearFocus()
        onSearch()
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .shadow(elevation = 3.dp, shape = RoundedCornerShape(16.dp)),
            placeholder = {
                Text(
                    text = L10n.t("搜地名，或输入经纬度 39.90,116.40"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                Icon(
                    painter = CoreAppIcons.Search.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = AppColors.accentDark,
                )
            },
            trailingIcon = {
                if (searching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = AppColors.accentDark,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (query.isNotEmpty()) {
                            TextButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier.heightIn(min = 40.dp),
                            ) {
                                Text("✕", fontSize = 15.sp)
                            }
                        }
                        TextButton(
                            onClick = { submitSearch() },
                            modifier = Modifier.heightIn(min = 40.dp),
                        ) {
                            Text(
                                text = L10n.t("搜索"),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.accentDark,
                            )
                        }
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                backgroundColor = MaterialTheme.colors.surface.copy(alpha = 0.96f),
                focusedBorderColor = AppColors.accentDark,
                unfocusedBorderColor = AppColors.accent.copy(alpha = 0.55f),
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
        )
        // 地图切换按钮：当前图层名 + 展开箭头，点开选地图源。
        Button(
            onClick = onLayerButtonClick,
            modifier = Modifier.heightIn(min = 56.dp),
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            border = if (layerMenuExpanded) {
                null
            } else {
                BorderStroke(1.dp, AppColors.accent.copy(alpha = 0.45f))
            },
            elevation = ButtonDefaults.elevation(
                defaultElevation = 3.dp,
                pressedElevation = 3.dp,
            ),
            colors = ButtonDefaults.buttonColors(
                backgroundColor = if (layerMenuExpanded) {
                    AppColors.accentDark
                } else {
                    MaterialTheme.colors.surface.copy(alpha = 0.96f)
                },
                contentColor = if (layerMenuExpanded) {
                    Color.White
                } else {
                    AppColors.accentDark
                },
            ),
        ) {
            Text(
                text = selectedLayer.label + if (layerMenuExpanded) " ▴" else " ▾",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * 地图源菜单（搜索框旁切换按钮点开后展开）：标准 / 卫星（高德）/
 * 谷歌 / 路况，选中高亮，点选立即生效并记住（主页单独持久化，
 * 见 MapLayerStore.loadHome）。已在路况时再点一次「路况」刷新
 * 路况时间戳（调用方处理）。
 */
@Composable
fun HomeMapLayerMenu(
    selectedLayer: MapLayer,
    onSelectLayer: (MapLayer) -> Unit,
    modifier: Modifier = Modifier,
    // 自定义地图源使用中：内置四项都不高亮，免得误认在用内置图。
    customActive: Boolean = false,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = 3.dp,
        backgroundColor = androidx.compose.ui.graphics.Color(0xFFFFFBF7),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = L10n.t("选择地图（只影响主页地图）"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapLayer.entries.forEach { layer ->
                    val selected = !customActive && layer == selectedLayer
                    Button(
                        onClick = { onSelectLayer(layer) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                        elevation = ButtonDefaults.elevation(
                            defaultElevation = 0.dp,
                            pressedElevation = 0.dp,
                        ),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = if (selected) {
                                AppColors.accentDark
                            } else {
                                MaterialTheme.colors.onSurface.copy(alpha = 0.07f)
                            },
                            contentColor = if (selected) {
                                Color.White
                            } else {
                                MaterialTheme.colors.onSurface
                            },
                        ),
                    ) {
                        Text(
                            text = when (layer) {
                                MapLayer.STANDARD -> L10n.t("标准")
                                MapLayer.SATELLITE -> L10n.t("卫星")
                                MapLayer.GOOGLE_SATELLITE -> L10n.t("谷歌")
                                MapLayer.TRAFFIC -> L10n.t("路况")
                            },
                            fontSize = 15.sp,
                            fontWeight = if (selected) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                            maxLines = 1,
                        )
                        if (selected) {
                            Text(" ✓", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = L10n.t("标准/卫星/路况为高德地图，谷歌为谷歌卫星图（加载中请稍候）。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
        }
    }
}

/** 地名搜索结果列表：点一条放标记并把相机移到该处。 */
@Composable
fun HomeMapSearchResults(
    results: List<HomeMapSearchResult>,
    onResultClick: (HomeMapSearchResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = 3.dp,
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            results.forEachIndexed { index, result ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onResultClick(result) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = result.title,
                        style = MaterialTheme.typography.body1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!result.subtitle.isNullOrBlank()) {
                        Text(
                            text = result.subtitle,
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (index < results.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(1.dp)
                            .background(
                                MaterialTheme.colors.onSurface.copy(alpha = 0.08f),
                            ),
                    )
                }
            }
        }
    }
}

/**
 * 标记卡：标记标题 + 地图坐标（GCJ-02，与地图上看到的一致）+
 * 「高德导航」主按钮；建地点/隐私区沿用长按选点的原有入口
 * （无群组时调用方不传），清除标记与收起卡片（图钉保留，
 * 点图钉重新打开）都在卡上。导航结果中文状态显示在卡内。
 */
@Composable
fun HomeMapMarkerCard(
    marker: HomeMapMarker,
    statusText: String?,
    showCreatePlace: Boolean,
    showCreatePrivacyZone: Boolean,
    onNavigate: () -> Unit,
    onAddFavorite: (() -> Unit)? = null,
    onCreatePlace: () -> Unit,
    onCreatePrivacyZone: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val display = marker.latLngWgs.toMapLatLng()
    val clipboard = LocalClipboardManager.current
    var copied by remember(marker.latLngWgs) { mutableStateOf(false) }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        elevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = marker.title,
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 坐标长按直接复制纯坐标 纬度,经度（不依赖
                    // 系统选字工具栏），也可点下方「复制经纬度」；
                    // 地址长按/点「复制地址」只复制地址本身。
                    CopyableText(
                        text = String.format(
                            Locale.US,
                            L10n.t("纬度 %.6f · 经度 %.6f（地图坐标）"),
                            display.lat,
                            display.lng,
                        ),
                        copyText = HomeMapCoordinateParser
                            .formatForCopy(display),
                        copyLabel = L10n.t("经纬度"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.65f),
                    )
                    val markerAddress = marker.address
                    if (!markerAddress.isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CopyableText(
                                text = L10n.t("地址：") + markerAddress,
                                copyText = markerAddress,
                                copyLabel = L10n.t("地址"),
                                style = MaterialTheme.typography.body2,
                                color = AppColors.accentDark,
                                modifier = Modifier.weight(1f),
                            )
                            CopyTextButton(
                                text = L10n.t("复制地址"),
                                copyText = markerAddress,
                                copyLabel = L10n.t("地址"),
                            )
                        }
                    }
                }
                TextButton(onClick = onClose) {
                    Text(L10n.t("收起"), fontSize = 15.sp)
                }
            }
            if (!statusText.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.body2,
                    color = AppColors.accentDark,
                )
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onNavigate,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(L10n.t("高德导航到这里"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row {
                    if (onAddFavorite != null) {
                        TextButton(onClick = onAddFavorite) {
                            Text(
                                text = L10n.t("★ 收藏"),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.accentDark,
                            )
                        }
                    }
                    if (showCreatePlace) {
                        TextButton(onClick = onCreatePlace) {
                            Text(L10n.t("建地点"), fontSize = 15.sp)
                        }
                    }
                    if (showCreatePrivacyZone) {
                        TextButton(onClick = onCreatePrivacyZone) {
                            Text(L10n.t("隐私区"), fontSize = 15.sp)
                        }
                    }
                }
                Row {
                    TextButton(
                        onClick = {
                            clipboard.setText(
                                AnnotatedString(
                                    HomeMapCoordinateParser
                                        .formatForCopy(display),
                                ),
                            )
                            copied = true
                        },
                    ) {
                        Text(
                            text = if (copied) L10n.t("已复制") else L10n.t("复制经纬度"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.accentDark,
                        )
                    }
                    TextButton(onClick = onClear) {
                        Text(L10n.t("清除标记"), fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

/**
 * 「标记」模式按钮：与「我的位置」同款药丸。打开后点地图任意
 * 位置放标记（长按任何时候也能放，见主页地图点击处理）；
 * 打开状态深玫红填充，一眼看出正在标记。
 */
@Composable
fun HomeMarkModeButton(
    active: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .shadow(elevation = 3.dp, shape = RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .background(
                if (active) AppColors.accentDark else MaterialTheme.colors.surface,
            )
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.55f),
                shape = RoundedCornerShape(24.dp),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = if (active) L10n.t("正在标记，点地图放标记") else L10n.t("标记")
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (active) L10n.t("点地图放标记") else L10n.t("标记"),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) Color.White else AppColors.accentDark,
        )
    }
}

/**
 * 标记图钉（自绘嫩红水滴针，白描边+白圆心，卫星图上也看得清）：
 * 锚点在针尖（Bottom），针尖正压标记坐标；点图钉重新打开标记卡。
 */
@Composable
fun HomeMapPinMarker(
    source: VectorSource,
    onClick: () -> Unit,
) {
    SymbolLayer(
        id = "home-map-pin",
        source = source,
        iconImage = image(
            rememberComposeImageBitmap("home-map-pin") {
                HomeMapPinContent()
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
        sortKey = const(21f),
        iconAnchor = const(SymbolAnchor.Bottom),
    )
}

@Composable
private fun HomeMapPinContent() {
    Canvas(modifier = Modifier.size(MAP_MARKER_ICON_SIZE_DP.dp)) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.5f, h * 0.38f)
        val radius = w * 0.30f
        // 水滴针：圆头 + 向下收尖到针尖（底部正中）。
        val pin = Path().apply {
            moveTo(w * 0.5f, h * 0.98f)
            cubicTo(
                w * 0.5f, h * 0.78f,
                center.x - radius, center.y + radius * 0.55f,
                center.x - radius, center.y,
            )
            arcTo(
                rect = androidx.compose.ui.geometry.Rect(
                    left = center.x - radius,
                    top = center.y - radius,
                    right = center.x + radius,
                    bottom = center.y + radius,
                ),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 180f,
                forceMoveTo = false,
            )
            cubicTo(
                center.x + radius, center.y + radius * 0.55f,
                w * 0.5f, h * 0.78f,
                w * 0.5f, h * 0.98f,
            )
            close()
        }
        drawPath(path = pin, color = AppColors.roseStrong)
        drawPath(
            path = pin,
            color = Color.White,
            style = Stroke(width = size.minDimension * 0.05f),
        )
        drawCircle(color = Color.White, radius = radius * 0.45f, center = center)
    }
}
