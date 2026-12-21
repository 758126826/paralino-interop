package app.paralino.android.ui.map.maplibre

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.models.location.LatLng
import app.paralino.core.ui.theme.AppColors
import java.util.Locale

/**
 * 奥维式工具面板：编辑（标绘/测距测面积/轨迹记录与列表）、
 * 收藏夹、更多（地图源/图层叠加/坐标定位/离线地图/导入导出）、
 * 路线（直线距离方位 + 高德路线规划）。状态在 [OviToolsState]。
 */

@Composable
private fun OviListRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AppColors.jadeInset.copy(alpha = 0.65f))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

@Composable
fun OviEditPanel(
    state: OviToolsState,
    english: Boolean,
    onStartRecording: () -> Unit,
    onStopRecording: (save: Boolean) -> Unit,
    onLocateSketch: (OviSketch) -> Unit,
    onLocateTrack: (OviTrack) -> Unit,
) {
    var editingSketch by remember { mutableStateOf<OviSketch?>(null) }
    OviPanelCard(
        title = L10n.t("编辑 · 标绘与测量"),
        onClose = { state.panel = OviPanel.NONE },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OviToolButton(
                label = L10n.t("标绘点"),
                active = state.editMode == OviEditMode.SKETCH_POINT,
                modifier = Modifier.weight(1f),
            ) { state.switchEditMode(OviEditMode.SKETCH_POINT) }
            OviToolButton(
                label = L10n.t("标绘线"),
                active = state.editMode == OviEditMode.SKETCH_LINE,
                modifier = Modifier.weight(1f),
            ) { state.switchEditMode(OviEditMode.SKETCH_LINE) }
            OviToolButton(
                label = L10n.t("标绘面"),
                active = state.editMode == OviEditMode.SKETCH_POLYGON,
                modifier = Modifier.weight(1f),
            ) { state.switchEditMode(OviEditMode.SKETCH_POLYGON) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OviToolButton(
                label = L10n.t("测距"),
                active = state.editMode == OviEditMode.MEASURE_DISTANCE,
                modifier = Modifier.weight(1f),
            ) { state.switchEditMode(OviEditMode.MEASURE_DISTANCE) }
            OviToolButton(
                label = L10n.t("测面积"),
                active = state.editMode == OviEditMode.MEASURE_AREA,
                modifier = Modifier.weight(1f),
            ) { state.switchEditMode(OviEditMode.MEASURE_AREA) }
            OviToolButton(
                label = L10n.t("取消"),
                modifier = Modifier.weight(1f),
            ) { state.cancelDraft() }
        }
        OviPanelNote(
            L10n.t("选一种后点地图逐个加点，长度/面积实时显示；标绘保存在本机，可在「更多」导出 GPX/KML。"),
        )

        Text(
            text = L10n.t("轨迹记录"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        if (state.recording) {
            val length = OviGeo.pathLengthMeters(
                state.currentTrackPoints.map { it.latLng },
            )
            OviPanelNote(
                L10n.tp(
                    L10n.t("● 记录中："), state.currentTrackPoints.size,
                    L10n.t(" 个点 · "), OviGeo.formatDistance(length, english),
                    L10n.t("（前台记录，切后台可能暂停）"),
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OviToolButton(
                    label = L10n.t("停止并保存"),
                    active = true,
                    modifier = Modifier.weight(1f),
                ) { onStopRecording(true) }
                OviToolButton(
                    label = L10n.t("放弃"),
                    modifier = Modifier.weight(1f),
                ) { onStopRecording(false) }
            }
        } else {
            OviToolButton(
                label = L10n.t("开始记录轨迹"),
                active = true,
                modifier = Modifier.fillMaxWidth(),
            ) { onStartRecording() }
        }

        if (state.data.sketches.isNotEmpty()) {
            Text(
                text = L10n.tp(L10n.t("已标绘（"), state.data.sketches.size, L10n.t("）")),
                fontWeight = FontWeight.Bold,
                color = AppColors.accentDark,
            )
            state.data.sketches.reversed().forEach { sketch ->
                val detail = when (sketch.kind) {
                    OviSketchKind.POINT -> sketch.points.firstOrNull()?.let {
                        val display = it.toMapLatLng()
                        String.format(Locale.US, "%.5f, %.5f", display.lat, display.lng)
                    } ?: ""
                    OviSketchKind.LINE -> L10n.tp(
                        sketch.points.size, L10n.t(" 个点 · "),
                        OviGeo.formatDistance(
                            OviGeo.pathLengthMeters(sketch.points),
                            english,
                        ),
                    )
                    OviSketchKind.POLYGON -> L10n.tp(
                        sketch.points.size, L10n.t(" 个点 · "),
                        OviGeo.formatArea(
                            OviGeo.polygonAreaSqMeters(sketch.points),
                            english,
                        ),
                    )
                }
                OviListRow(
                    title = sketch.name,
                    subtitle = detail,
                    onClick = { onLocateSketch(sketch) },
                ) {
                    Row {
                        TextButton(onClick = { editingSketch = sketch }) {
                            Text(L10n.t("改名/改色"), fontSize = 14.sp)
                        }
                        TextButton(onClick = {
                            state.update {
                                it.copy(sketches = it.sketches.filterNot { s ->
                                    s.id == sketch.id
                                })
                            }
                        }) { Text(L10n.t("删除"), fontSize = 14.sp) }
                    }
                }
            }
        }

        if (state.data.tracks.isNotEmpty()) {
            Text(
                text = L10n.tp(L10n.t("轨迹（"), state.data.tracks.size, L10n.t("）")),
                fontWeight = FontWeight.Bold,
                color = AppColors.accentDark,
            )
            state.data.tracks.reversed().forEach { track ->
                val length = OviGeo.pathLengthMeters(track.points.map { it.latLng })
                OviListRow(
                    title = track.name,
                    subtitle = L10n.tp(
                        track.points.size, L10n.t(" 个点 · "),
                        OviGeo.formatDistance(length, english),
                    ),
                    onClick = { onLocateTrack(track) },
                ) {
                    TextButton(onClick = {
                        state.update {
                            it.copy(tracks = it.tracks.filterNot { t ->
                                t.id == track.id
                            })
                        }
                    }) { Text(L10n.t("删除"), fontSize = 14.sp) }
                }
            }
        }
    }
    editingSketch?.let { sketch ->
        var name by remember(sketch.id) { mutableStateOf(sketch.name) }
        var colorHex by remember(sketch.id) {
            mutableStateOf(sketch.colorHex)
        }
        androidx.compose.material.AlertDialog(
            onDismissRequest = { editingSketch = null },
            title = { Text(L10n.t("标绘改名/改色")) },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(40) },
                        placeholder = { Text(L10n.t("标绘名称")) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = TextFieldDefaults.outlinedTextFieldColors(
                            backgroundColor = Color.White,
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        L10n.t("颜色"),
                        fontWeight = FontWeight.Bold,
                        color = AppColors.accentDark,
                    )
                    Spacer(Modifier.height(6.dp))
                    OVI_SKETCH_COLORS.chunked(4).forEach { rowColors ->
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(10.dp),
                        ) {
                            rowColors.forEach { (hex, label) ->
                                Column(
                                    horizontalAlignment =
                                        androidx.compose.ui.Alignment
                                            .CenterHorizontally,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(oviSketchColor(hex))
                                            .border(
                                                width = if (colorHex == hex) {
                                                    3.dp
                                                } else {
                                                    1.dp
                                                },
                                                color = if (colorHex == hex) {
                                                    AppColors.accentDark
                                                } else {
                                                    AppColors.jadeBorder
                                                },
                                                shape = CircleShape,
                                            )
                                            .clickable { colorHex = hex },
                                    )
                                    Text(
                                        L10n.t(label),
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val newName = name.trim().ifBlank { sketch.name }
                    state.update { data ->
                        data.copy(
                            sketches = data.sketches.map { s ->
                                if (s.id == sketch.id) {
                                    s.copy(
                                        name = newName,
                                        colorHex = colorHex,
                                    )
                                } else {
                                    s
                                }
                            },
                        )
                    }
                    editingSketch = null
                }) {
                    Text(L10n.t("保存"), color = AppColors.accentDark)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSketch = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }
}

@Composable
fun OviFavoritesPanel(
    state: OviToolsState,
    marker: HomeMapMarker?,
    centerWgs: LatLng?,
    myLocation: LatLng?,
    onLocateFavorite: (OviFavorite) -> Unit,
    onNavigateFavorite: (OviFavorite) -> Unit,
) {
    OviPanelCard(
        title = L10n.t("收藏夹"),
        onClose = { state.panel = OviPanel.NONE },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OviToolButton(
                label = L10n.t("收藏标记"),
                enabled = marker != null,
                modifier = Modifier.weight(1f),
            ) {
                marker?.let { state.pendingFavorite = it.latLngWgs to it.title }
            }
            OviToolButton(
                label = L10n.t("收藏中心"),
                enabled = centerWgs != null,
                modifier = Modifier.weight(1f),
            ) {
                centerWgs?.let {
                    state.pendingFavorite = it to L10n.t("地图中心")
                }
            }
            OviToolButton(
                label = L10n.t("收藏我"),
                enabled = myLocation != null,
                modifier = Modifier.weight(1f),
            ) {
                myLocation?.let {
                    state.pendingFavorite = it to L10n.t("我的位置")
                }
            }
        }
        if (state.data.favorites.isEmpty()) {
            OviPanelNote(
                L10n.t("还没有收藏：先在地图上放标记（搜索/长按），再点「收藏标记」；也可以收藏地图中心或我的位置。"),
            )
        }
        state.data.favorites.reversed().forEach { favorite ->
            val display = favorite.latLng.toMapLatLng()
            OviListRow(
                title = "★ " + favorite.name,
                subtitle = String.format(
                    Locale.US,
                    "%.5f, %.5f",
                    display.lat,
                    display.lng,
                ) + if (favorite.note.isNotBlank()) " · " + favorite.note else "",
                onClick = { onLocateFavorite(favorite) },
            ) {
                Row {
                    TextButton(onClick = { onNavigateFavorite(favorite) }) {
                        Text(L10n.t("导航"), fontSize = 14.sp)
                    }
                    TextButton(onClick = {
                        state.update {
                            it.copy(favorites = it.favorites.filterNot { f ->
                                f.id == favorite.id
                            })
                        }
                    }) { Text(L10n.t("删除"), fontSize = 14.sp) }
                }
            }
        }
    }
}

@Composable
fun OviMorePanel(
    state: OviToolsState,
    selectedLayer: MapLayer,
    onSelectLayer: (MapLayer) -> Unit,
    centerWgs: LatLng?,
    centerGcj: LatLng?,
    downloading: Boolean,
    offlineStatus: String?,
    offlineSizeMb: Double,
    onDownloadOffline: (radiusTiles: Int) -> Unit,
    onCancelOffline: () -> Unit,
    onClearOffline: () -> Unit,
    onImport: () -> Unit,
    onExport: (isGpx: Boolean) -> Unit,
    onCoordinateLocate: (latLngWgs: LatLng, title: String) -> Unit,
    // 自定义地图源（奥维式粘贴添加）：列表/选中/添加/删除由主页持有。
    customSources: List<CustomMapSource> = emptyList(),
    selectedCustomId: String? = null,
    onSelectCustom: (CustomMapSource?) -> Unit = {},
    onAddCustom: (name: String, rawTemplate: String, coordSystem: MapCoordSystem) -> String? = { _, _, _ -> null },
    onDeleteCustom: (CustomMapSource) -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    OviPanelCard(
        title = L10n.t("更多 · 地图工具"),
        onClose = { state.panel = OviPanel.NONE },
    ) {
        Text(
            text = L10n.t("地图源"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        HomeMapLayerMenu(
            selectedLayer = selectedLayer,
            onSelectLayer = onSelectLayer,
            customActive = selectedCustomId != null,
        )
        CustomMapSourceSection(
            sources = customSources,
            selectedId = selectedCustomId,
            onSelect = onSelectCustom,
            onAdd = onAddCustom,
            onDelete = onDeleteCustom,
            onStatus = { state.status = it },
        )

        Text(
            text = L10n.t("图层叠加"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        OviToggleRow(L10n.t("收藏星标"), state.showFavorites) {
            state.showFavorites = it
        }
        OviToggleRow(L10n.t("标绘点线面"), state.showSketches) {
            state.showSketches = it
        }
        OviToggleRow(L10n.t("轨迹线"), state.showTracks) {
            state.showTracks = it
        }

        Text(
            text = L10n.t("坐标定位"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        var coordinateInput by remember { mutableStateOf("") }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = coordinateInput,
                onValueChange = { coordinateInput = it },
                placeholder = { Text(L10n.t("纬度,经度 如 39.90,116.40")) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.outlinedTextFieldColors(
                    backgroundColor = Color.White,
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.weight(1f),
            )
            OviToolButton(label = L10n.t("定位"), active = true) {
                val parsed = parseScannedCoordinate(coordinateInput)
                if (parsed != null) {
                    onCoordinateLocate(parsed.fromMapLatLng(), L10n.t("坐标标记"))
                } else {
                    state.status = L10n.t("坐标没认出来：请按「纬度,经度」输入，如 39.90,116.40。")
                }
            }
        }
        if (centerGcj != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = String.format(
                        Locale.US,
                        L10n.t("地图中心 %.6f, %.6f"),
                        centerGcj.lat,
                        centerGcj.lng,
                    ),
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    clipboard.setText(
                        AnnotatedString(
                            String.format(
                                Locale.US,
                                "%.6f,%.6f",
                                centerGcj.lat,
                                centerGcj.lng,
                            ),
                        ),
                    )
                    state.status = L10n.t("已复制地图中心坐标。")
                }) { Text(L10n.t("复制"), fontSize = 14.sp) }
                if (centerWgs != null) {
                    TextButton(onClick = {
                        state.pendingFavorite = centerWgs to L10n.t("地图中心")
                    }) { Text(L10n.t("收藏中心"), fontSize = 14.sp) }
                }
            }
        }

        Text(
            text = L10n.t("离线地图"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        OviPanelNote(
            L10n.tp(
                L10n.t("下载当前区域瓦片到本机（当前缩放上下 2 级），已占 "),
                String.format(Locale.US, "%.1f", offlineSizeMb),
                L10n.t(" MB。离线模式用本机瓦片看图（实验功能，未真机验证；看不到图就关掉离线模式）。"),
            ),
        )
        if (offlineStatus != null) {
            OviPanelNote(offlineStatus)
        }
        // 离线区域范围选择：半径瓦片数越大覆盖越广、下载越多。
        var offlineRadius by remember { mutableStateOf(2) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                1 to L10n.t("小区域"),
                2 to L10n.t("中区域"),
                4 to L10n.t("大区域"),
                6 to L10n.t("超大区域"),
            ).forEach { (radius, label) ->
                OviToolButton(
                    label = label,
                    active = offlineRadius == radius,
                    modifier = Modifier.weight(1f),
                ) { offlineRadius = radius }
            }
        }
        OviPanelNote(
            L10n.t("先把地图移到要下载的区域、缩放到常用级别，再选范围下载；范围越大瓦片越多、占空间越大。"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OviToolButton(
                label = if (downloading) {
                    L10n.t("下载中…")
                } else {
                    L10n.t("下载当前区域")
                },
                active = !downloading,
                enabled = !downloading,
                modifier = Modifier.weight(1f),
            ) { onDownloadOffline(offlineRadius) }
            if (downloading) {
                OviToolButton(
                    label = L10n.t("取消下载"),
                    modifier = Modifier.weight(1f),
                ) { onCancelOffline() }
            } else {
                OviToolButton(
                    label = L10n.t("清除离线"),
                    modifier = Modifier.weight(1f),
                ) { onClearOffline() }
            }
        }
        OviToggleRow(L10n.t("离线模式（本机瓦片）"), state.offlineMode) {
            state.offlineMode = it
            state.status = if (it) {
                L10n.t("已开离线模式：只显示已下载区域的本机瓦片，未下载处为空白。")
            } else {
                L10n.t("已关离线模式，恢复在线地图。")
            }
        }

        Text(
            text = L10n.t("导入 / 导出"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        OviPanelNote(
            L10n.tp(
                L10n.t("收藏 "), state.data.favorites.size, L10n.t(" 个 · 标绘 "),
                state.data.sketches.size, L10n.t(" 个 · 轨迹 "),
                state.data.tracks.size,
                L10n.t(" 条。GPX/KML 与奥维、谷歌地球互通（WGS-84 坐标）。"),
            ),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OviToolButton(
                label = L10n.t("导入 GPX/KML"),
                modifier = Modifier.weight(1f),
            ) { onImport() }
            OviToolButton(
                label = L10n.t("导出 GPX"),
                modifier = Modifier.weight(1f),
            ) { onExport(true) }
            OviToolButton(
                label = L10n.t("导出 KML"),
                modifier = Modifier.weight(1f),
            ) { onExport(false) }
        }
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 1.dp)
                .background(MaterialTheme.colors.onSurface.copy(alpha = 0.08f)),
        )
        OviPanelNote(
            L10n.t("收藏、标绘、轨迹只存在本机，不上传；换手机前请先导出 GPX/KML 备份。"),
        )
    }
}

@Composable
fun OviRoutePanel(
    state: OviToolsState,
    marker: HomeMapMarker?,
    myLocation: LatLng?,
    centerWgs: LatLng?,
    english: Boolean,
    onNavigate: (dest: LatLng, name: String) -> Unit,
) {
    OviPanelCard(
        title = L10n.t("路线"),
        onClose = { state.panel = OviPanel.NONE },
    ) {
        val dest = state.routeDest
            ?: marker?.let { it.latLngWgs to it.title }
        val origin = myLocation ?: centerWgs
        if (dest == null) {
            OviPanelNote(
                L10n.t("先选终点：地图标记、收藏，或把地图移到终点后点「以中心为终点」。"),
            )
        } else {
            Text(
                text = L10n.tp(L10n.t("终点："), dest.second),
                fontWeight = FontWeight.Bold,
            )
            if (origin != null) {
                val distance = OviGeo.distanceMeters(origin, dest.first)
                val bearing = OviGeo.bearingDegrees(origin, dest.first)
                OviPanelNote(
                    L10n.tp(
                        if (myLocation != null) {
                            L10n.t("从我的位置直线 ")
                        } else {
                            L10n.t("从地图中心直线 ")
                        },
                        OviGeo.formatDistance(distance, english),
                        L10n.t(" · 方位 "),
                        String.format(Locale.US, "%.0f°", bearing),
                        L10n.t("（直线距离，实际道路以高德规划为准）"),
                    ),
                )
            }
            OviToolButton(
                label = L10n.t("高德路线规划 / 导航"),
                active = true,
                modifier = Modifier.fillMaxWidth(),
            ) { onNavigate(dest.first, dest.second) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OviToolButton(
                label = L10n.t("以标记为终点"),
                enabled = marker != null,
                modifier = Modifier.weight(1f),
            ) {
                marker?.let { state.routeDest = it.latLngWgs to it.title }
            }
            OviToolButton(
                label = L10n.t("以中心为终点"),
                enabled = centerWgs != null,
                modifier = Modifier.weight(1f),
            ) {
                centerWgs?.let { state.routeDest = it to L10n.t("地图中心") }
            }
        }
        if (state.data.favorites.isNotEmpty()) {
            Text(
                text = L10n.t("从收藏选终点"),
                fontWeight = FontWeight.Bold,
                color = AppColors.accentDark,
            )
            state.data.favorites.reversed().take(8).forEach { favorite ->
                OviListRow(
                    title = "★ " + favorite.name,
                    subtitle = origin?.let {
                        OviGeo.formatDistance(
                            OviGeo.distanceMeters(it, favorite.latLng),
                            english,
                        )
                    } ?: "",
                    onClick = {
                        state.routeDest = favorite.latLng to favorite.name
                    },
                )
            }
        }
    }
}

/**
 * 自定义地图源管理（奥维式）：一键粘贴添加（读剪贴板直接
 * 解析保存并切换）、手动填名称+模板添加、列表切换/删除。
 * 校验失败中文明示且不保存不切换，地图保持原样。
 */
@Composable
private fun CustomMapSourceSection(
    sources: List<CustomMapSource>,
    selectedId: String?,
    onSelect: (CustomMapSource?) -> Unit,
    onAdd: (name: String, rawTemplate: String, coordSystem: MapCoordSystem) -> String?,
    onDelete: (CustomMapSource) -> Unit,
    onStatus: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var nameInput by remember { mutableStateOf("") }
    var templateInput by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var manualExpanded by remember { mutableStateOf(false) }
    var coordSystem by remember { mutableStateOf(MapCoordSystem.GCJ02) }
    val nameFocus = remember { FocusRequester() }
    val templateFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    fun tryAdd(name: String, raw: String) {
        val error = onAdd(name, raw, coordSystem)
        if (error != null) {
            errorText = error
            onStatus(error)
        } else {
            errorText = null
            nameInput = ""
            templateInput = ""
            manualExpanded = false
            focusManager.clearFocus()
        }
    }

    Spacer(Modifier.height(10.dp))
    Text(
        text = L10n.t("自定义地图源"),
        fontWeight = FontWeight.Bold,
        color = AppColors.accentDark,
    )
    OviPanelNote(
        L10n.t("把瓦片模板粘贴进来就能用，如 https://…/{z}/{x}/{y}.png，") +
            L10n.t("奥维的 {\$z}/{\$x}/{\$y} 写法也认。只影响主页地图。") +
            L10n.t("添加时选对图源坐标系（高德/腾讯 GCJ-02、OSM WGS-84、百度 BD-09），") +
            L10n.t("标记与定位会自动纠偏；选错会偏移几百米，可重新添加同一模板改坐标系。") +
            L10n.t("http 图源不加密，只取地图图片。"),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OviToolButton(
            label = L10n.t("一键粘贴添加"),
            active = true,
            modifier = Modifier.weight(1f),
        ) {
            val pasted = clipboard.getText()?.text.orEmpty()
            if (pasted.isBlank()) {
                errorText = L10n.t("剪贴板是空的：先复制瓦片模板，再点一键粘贴添加；也可以点「手动添加」自己填。")
                manualExpanded = true
                onStatus(errorText!!)
            } else {
                templateInput = pasted
                val error = onAdd(nameInput, pasted, coordSystem)
                if (error != null) {
                    // 粘贴内容不对时展开手动表单，填好内容改完再保存。
                    errorText = error
                    manualExpanded = true
                    onStatus(error)
                } else {
                    errorText = null
                    nameInput = ""
                    templateInput = ""
                    manualExpanded = false
                    focusManager.clearFocus()
                }
            }
        }
        OviToolButton(
            label = L10n.t("手动添加"),
            active = manualExpanded,
            modifier = Modifier.weight(1f),
        ) {
            manualExpanded = !manualExpanded
            if (manualExpanded) {
                runCatching { nameFocus.requestFocus() }
            } else {
                focusManager.clearFocus()
            }
        }
    }
    if (manualExpanded) {
        Text(
            text = L10n.t("手动添加地图源"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        OutlinedTextField(
            value = nameInput,
            onValueChange = { nameInput = it.take(40) },
            label = { Text(L10n.t("名称（可不填）")) },
            placeholder = { Text(L10n.t("如 我的卫星图")) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                backgroundColor = Color.White,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(
                onNext = { templateFocus.requestFocus() },
            ),
            modifier = Modifier.fillMaxWidth().focusRequester(nameFocus),
        )
        OutlinedTextField(
            value = templateInput,
            onValueChange = { templateInput = it },
            label = { Text(L10n.t("瓦片模板")) },
            placeholder = {
                Text("https://…/{z}/{x}/{y}.png")
            },
            singleLine = false,
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                backgroundColor = Color.White,
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrect = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = { tryAdd(nameInput, templateInput) },
            ),
            modifier = Modifier.fillMaxWidth().focusRequester(templateFocus),
        )
        Text(
            text = L10n.t("图源坐标系"),
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MapCoordSystem.entries.forEach { system ->
                OviToolButton(
                    label = system.label,
                    active = coordSystem == system,
                    modifier = Modifier.weight(1f),
                ) { coordSystem = system }
            }
        }
        OviPanelNote(
            L10n.t("模板里要有 {z}、{x}、{y}（或奥维的 {\$z}、{\$x}、{\$y}），保存后立即切换到这个地图源。"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OviToolButton(
                label = L10n.t("取消"),
                modifier = Modifier.weight(1f),
            ) {
                manualExpanded = false
                errorText = null
                focusManager.clearFocus()
            }
            OviToolButton(
                label = L10n.t("保存并切换"),
                active = true,
                enabled = templateInput.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) { tryAdd(nameInput, templateInput) }
        }
    }
    if (errorText != null) {
        Text(
            text = errorText!!,
            style = MaterialTheme.typography.body2,
            color = AppColors.roseStrong,
        )
    }
    if (sources.isEmpty()) {
        OviPanelNote(L10n.t("还没有自定义地图源，添加后会出现在这里，可随时切换或删除。"))
    }
    sources.forEach { source ->
        val selected = source.id == selectedId
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (selected) {
                        AppColors.roseLight
                    } else {
                        AppColors.jadeInset.copy(alpha = 0.65f)
                    },
                )
                .clickable { onSelect(source) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = source.name +
                        if (selected) L10n.t(" · 使用中") else "",
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = source.coordSystem.label + " · " + source.template,
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { onSelect(source) }) {
                Text(if (selected) L10n.t("使用中") else L10n.t("切换"))
            }
            TextButton(onClick = { onDelete(source) }) {
                Text(L10n.t("删除"), color = AppColors.roseStrong)
            }
        }
    }
    if (selectedId != null) {
        TextButton(onClick = { onSelect(null) }) {
            Text(L10n.t("不用自定义源，回到内置地图"))
        }
    }
}
