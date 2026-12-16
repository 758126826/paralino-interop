package app.paralino.android.interop.ui.vault

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.vault.VaultItem
import app.paralino.android.interop.vault.VaultItemType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 保险库主页：标题 + 容量条 + 搜索 + 类型/成员筛选 + 文件夹式分组列表
 * （阶段44-3：「全部」按类型文件夹分组——屏幕录制/摄像头录制/录音/
 * 截屏/相册照片/定位快照/应用使用情况，含空文件夹与每类数量/容量；
 * 选定某一类后按今天/昨天/更早分组）。物理存放同样按类型分文件夹
 * （files/<folderName>/，见 FileVaultRepository）。
 *
 * 铁律落地：
 * - 保存需对方事先同意：空状态与顶部说明都明示，只有对方在授权时明确同意保存
 *   （saveAllowed）的内容才会出现在这里，没有静默保存；
 * - 应用锁未解锁时整屏锁屏页，不展示任何条目信息（连数量/容量也不露）。
 *
 * 无状态：条目、搜索词、筛选选择、锁定状态均由参数传入；搜索/筛选的过滤与
 * 今天/昨天/更早分组在本文件内纯函数完成，调用方只需传全量条目。
 * 缩略图为占位块，接入时用 [thumbnailContent] 注入真实缩略图（解密后图片），
 * 本文件不引入图片加载依赖。
 */

/** 成员筛选的一项。 */
data class VaultMemberOption(
    val peerDeviceId: String,
    val peerName: String,
)

/**
 * @param usedBytes 保存库已用字节；上限 [maxTotalBytes]（来自 RetentionPolicy.maxTotalBytes）。
 * @param selectedType 类型筛选，null = 全部。
 * @param selectedPeerDeviceId 成员筛选，null = 全部成员。
 * @param isLocked 应用锁未解锁：true 时整屏锁屏页，[onUnlock] 触发系统验证（生物识别/PIN）。
 * @param nowMillis 分组与时间文案的「现在」，默认系统时间；预览/测试可注入固定值。
 * @param thumbnailContent 真实缩略图注入点，参数为当前条目；null 时用类型占位块。
 */
@Composable
fun VaultHomeScreen(
    items: List<VaultItem>,
    usedBytes: Long,
    maxTotalBytes: Long,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedType: VaultItemType?,
    onTypeSelect: (VaultItemType?) -> Unit,
    members: List<VaultMemberOption>,
    selectedPeerDeviceId: String?,
    onPeerSelect: (String?) -> Unit,
    onItemClick: (VaultItem) -> Unit,
    modifier: Modifier = Modifier,
    isLocked: Boolean = false,
    onUnlock: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    nowMillis: Long = System.currentTimeMillis(),
    thumbnailContent: (@Composable (VaultItem) -> Unit)? = null,
) {
    if (isLocked) {
        VaultLockedScreen(onUnlock = onUnlock, onBack = onBack, modifier = modifier)
        return
    }

    val filtered = items
        .filter { selectedType == null || it.type == selectedType }
        .filter { selectedPeerDeviceId == null || it.peerDeviceId == selectedPeerDeviceId }
        .filter {
            val query = searchQuery.trim()
            query.isEmpty() ||
                it.title.contains(query, ignoreCase = true) ||
                it.peerName.contains(query, ignoreCase = true) ||
                it.type.labelZh.contains(query)
        }
        .sortedByDescending { it.createdAt }
    val grouped = VaultDayGroup.entries.mapNotNull { group ->
        val groupItems = filtered.filter { vaultDayGroup(it.createdAt, nowMillis) == group }
        if (groupItems.isEmpty()) null else group to groupItems
    }
    // 文件夹式分组（阶段44-3）：「全部」时按类型文件夹展示；
    // 无搜索/成员筛选时连空文件夹一起显示，用户一眼知道每类存哪、
    // 录制保存后去哪个文件夹找；有筛选时只显示有结果的文件夹。
    val showEmptyFolders = searchQuery.isBlank() &&
        selectedPeerDeviceId == null && items.isNotEmpty()
    val folderGroups = VaultItemType.DISPLAY_ORDER.mapNotNull { type ->
        val typeItems = filtered.filter { it.type == type }
        if (typeItems.isEmpty() && !showEmptyFolders) {
            null
        } else {
            type to typeItems
        }
    }
    // 筛选 chip 计数口径：成员+搜索过滤后、类型过滤前。
    val chipBaseItems = items
        .filter { selectedPeerDeviceId == null || it.peerDeviceId == selectedPeerDeviceId }
        .filter {
            val query = searchQuery.trim()
            query.isEmpty() ||
                it.title.contains(query, ignoreCase = true) ||
                it.peerName.contains(query, ignoreCase = true) ||
                it.type.labelZh.contains(query)
        }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
    ) {
        item {
            // 顶部：返回 + 标题 + 设置入口
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colors.surface)
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                            contentDescription = L10n.t("返回"),
                            modifier = Modifier.size(22.dp),
                            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = L10n.t("保险库"),
                        style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = L10n.tp(L10n.t("共 "), (items.size), L10n.t(" 项 · 加密保存在本机")),
                        style = MaterialTheme.typography.body2.copy(
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                        maxLines = 1,
                    )
                }
                if (onOpenSettings != null) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colors.surface)
                            .clickable(onClick = onOpenSettings),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = CoreAppIcons.Settings.asPainterResource(),
                            contentDescription = L10n.t("保险库设置"),
                            modifier = Modifier.size(21.dp),
                            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            VaultCapacityCard(usedBytes = usedBytes, maxTotalBytes = maxTotalBytes)
            Spacer(Modifier.height(14.dp))

            // 保存需对方事先同意：常驻说明，不可关闭
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        AppColors.accentDark.copy(
                            alpha = if (MaterialTheme.colors.isLight) 0.10f else 0.26f,
                        ),
                    )
                    .border(1.dp, AppColors.accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = CoreAppIcons.ShieldLock.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = interopAccentContent(),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = L10n.t("保存需对方事先同意：只有对方授权时明确同意保存的内容，才会进入保险库。"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = interopAccentContent(),
                        lineHeight = 17.sp,
                    ),
                )
            }
            Spacer(Modifier.height(14.dp))

            // 搜索框
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = L10n.t("搜索标题、对方名字或类型"),
                        style = MaterialTheme.typography.body2.copy(
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = CoreAppIcons.Search.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { onSearchQueryChange("") },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = CoreAppIcons.Close.asPainterResource(),
                                contentDescription = L10n.t("清空搜索"),
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.outlinedTextFieldColors(
                    backgroundColor = MaterialTheme.colors.surface,
                    focusedBorderColor = AppColors.accent,
                    unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.14f),
                    cursorColor = interopAccentContent(),
                ),
            )
            Spacer(Modifier.height(12.dp))

            // 类型筛选：全部 + 七类
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VaultFilterChip(
                    label = L10n.tp(L10n.t("全部 "), (chipBaseItems.size)),
                    selected = selectedType == null,
                    onClick = { onTypeSelect(null) },
                )
                VaultItemType.DISPLAY_ORDER.forEach { type ->
                    VaultFilterChip(
                        label = "${type.labelZh} " +
                            "${chipBaseItems.count { it.type == type }}",
                        selected = selectedType == type,
                        onClick = { onTypeSelect(type) },
                    )
                }
            }

            // 成员筛选：全部成员 + 各成员（只有一名成员时不显示，避免无意义筛选）
            if (members.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = CoreAppIcons.Person.asPainterResource(),
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                    )
                    VaultFilterChip(
                        label = L10n.t("全部成员"),
                        selected = selectedPeerDeviceId == null,
                        onClick = { onPeerSelect(null) },
                    )
                    members.forEach { member ->
                        VaultFilterChip(
                            label = member.peerName,
                            selected = selectedPeerDeviceId == member.peerDeviceId,
                            onClick = { onPeerSelect(member.peerDeviceId) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        if (filtered.isEmpty() && !showEmptyFolders) {
            item {
                VaultEmptyState(hasAnyItem = items.isNotEmpty())
            }
        } else if (selectedType == null) {
            // 文件夹式分组：每类一个文件夹段（图标+类名+数量+容量）。
            folderGroups.forEach { (type, typeItems) ->
                item(key = "folder-${type.name}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    AppColors.accent.copy(
                                        alpha = if (MaterialTheme.colors.isLight) {
                                            0.16f
                                        } else {
                                            0.30f
                                        },
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = type.iconPainter(),
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                                tint = interopAccentContent(),
                            )
                        }
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = type.labelZh,
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = L10n.tp((typeItems.size), L10n.t(" 项 · ")) +
                                formatVaultBytes(typeItems.sumOf { it.sizeBytes }),
                            style = MaterialTheme.typography.caption.copy(
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.5f),
                            ),
                        )
                    }
                }
                if (typeItems.isEmpty()) {
                    item(key = "folder-empty-${type.name}") {
                        Text(
                            text = when (type) {
                                VaultItemType.SCREEN_RECORD ->
                                    L10n.t("暂无 · 观看对方屏幕时点「录制」，停录后存到这里")
                                VaultItemType.CAMERA_RECORD ->
                                    L10n.t("暂无 · 观看对方摄像头时点「录制」，停录后存到这里")
                                VaultItemType.AUDIO_RECORD ->
                                    L10n.t("暂无 · 麦克风录音保存尚未接通")
                                VaultItemType.SCREENSHOT ->
                                    L10n.t("暂无 · 保存截屏后存到这里")
                                VaultItemType.ALBUM_PHOTO ->
                                    L10n.t("暂无 · 保存相册照片后存到这里")
                                else -> L10n.t("暂无内容")
                            },
                            style = MaterialTheme.typography.body2.copy(
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.45f),
                            ),
                            modifier = Modifier.padding(
                                start = 43.dp, bottom = 14.dp,
                            ),
                        )
                    }
                } else {
                    items(typeItems, key = { it.id }) { item ->
                        VaultItemRow(
                            item = item,
                            nowMillis = nowMillis,
                            onClick = { onItemClick(item) },
                            thumbnailContent = thumbnailContent,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    item(key = "folder-spacer-${type.name}") {
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        } else {
            grouped.forEach { (group, groupItems) ->
                item(key = "header-${group.name}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = group.label,
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = L10n.tp((groupItems.size), L10n.t(" 项")),
                            style = MaterialTheme.typography.caption.copy(
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                            ),
                        )
                    }
                }
                items(groupItems, key = { it.id }) { item ->
                    VaultItemRow(
                        item = item,
                        nowMillis = nowMillis,
                        onClick = { onItemClick(item) },
                        thumbnailContent = thumbnailContent,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                item(key = "spacer-${group.name}") {
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/** 容量卡：已用/上限 + 进度条；超过 75% 金色提醒，超过 90% 红色。 */
@Composable
private fun VaultCapacityCard(usedBytes: Long, maxTotalBytes: Long) {
    val fraction = if (maxTotalBytes > 0) {
        (usedBytes.toFloat() / maxTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val barColor = when {
        fraction >= 0.9f -> AppColors.redMain
        fraction >= 0.75f -> AppColors.highlightGold
        else -> AppColors.accent
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = CoreAppIcons.Save.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = interopAccentContent(),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = L10n.t("已用容量"),
                    style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
                )
            }
            Text(
                text = "${formatVaultBytes(usedBytes)} / ${formatVaultBytes(maxTotalBytes)}",
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                ),
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colors.onSurface.copy(alpha = 0.10f)),
        ) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(10.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            brush = Brush.horizontalGradient(
                                listOf(barColor.copy(alpha = 0.75f), barColor),
                            ),
                        ),
                )
            }
        }
        if (fraction >= 0.75f) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = CoreAppIcons.Warning.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (fraction >= 0.9f) AppColors.redMain else AppColors.highlightGold,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (fraction >= 0.9f) {
                        L10n.t("保险库快满了，新的保存可能会失败，请清理或调大上限")
                    } else {
                        L10n.t("保险库已用超过四分之三，可在设置里开启自动清理")
                    },
                    style = MaterialTheme.typography.caption.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.66f),
                    ),
                )
            }
        }
    }
}

/** 单条记录行：缩略图占位 + 类型图标 + 标题/对方/时间 + 大小/时长。 */
@Composable
private fun VaultItemRow(
    item: VaultItem,
    nowMillis: Long,
    onClick: () -> Unit,
    thumbnailContent: (@Composable (VaultItem) -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(18.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colors.surface)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 缩略图占位（真实缩略图经 thumbnailContent 注入）
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    brush = Brush.linearGradient(
                        listOf(
                            AppColors.accent.copy(alpha = if (MaterialTheme.colors.isLight) 0.30f else 0.38f),
                            AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.42f else 0.55f),
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnailContent != null && item.thumbnailRelativePath != null) {
                thumbnailContent(item)
            } else {
                Icon(
                    painter = item.type.iconPainter(),
                    contentDescription = null,
                    modifier = Modifier.size(27.dp),
                    tint = Color.White,
                )
            }
            // 时长角标（录制类）
            if (item.durationMs != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = formatVaultDurationMs(item.durationMs),
                        style = MaterialTheme.typography.caption.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        ),
                    )
                }
            }
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title.ifBlank { item.type.labelZh },
                style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = item.type.iconPainter(),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = interopAccentContent(),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "${item.type.labelZh} · ${item.peerName}",
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.66f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(formatVaultListTime(item.createdAt, nowMillis))
                    append(" · ")
                    append(formatVaultBytes(item.sizeBytes))
                    if (item.durationMs != null) {
                        append(L10n.t(" · 时长 "))
                        append(formatVaultDurationMs(item.durationMs))
                    }
                },
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(
            painter = CoreAppIcons.ChevronRight.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
        )
    }
}

/** 空状态：区分「保存库本来就空」与「筛选无结果」；前者明示保存需对方同意。 */
@Composable
private fun VaultEmptyState(hasAnyItem: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(92.dp)
                .clip(CircleShape)
                .background(AppColors.accent.copy(alpha = 0.14f))
                .border(1.5.dp, AppColors.accent.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = if (hasAnyItem) {
                    CoreAppIcons.Search.asPainterResource()
                } else {
                    CoreAppIcons.Save.asPainterResource()
                },
                contentDescription = null,
                modifier = Modifier.size(42.dp),
                tint = interopAccentContent(),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = if (hasAnyItem) L10n.t("没有符合条件的内容") else L10n.t("保险库还是空的"),
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (hasAnyItem) {
                L10n.t("换个关键词，或清除类型 / 成员筛选再看看。")
            } else {
                L10n.t("保存需对方事先同意：互通时对方明确同意保存的内容") +
                    L10n.t("（位置、相册照片、截屏、录制、应用情况等）会加密保存在这里，") +
                    L10n.t("暂未同意保存的内容不会被保存。")
            },
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
    }
}

/** 应用锁未解锁整屏页：不露任何条目信息，解锁走回调（系统生物识别 / PIN 由上层拉起）。 */
@Composable
fun VaultLockedScreen(
    onUnlock: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(20.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                    contentDescription = L10n.t("返回"),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .clip(CircleShape)
                    .background(
                        brush = Brush.linearGradient(
                            listOf(AppColors.accent, AppColors.accentDark),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.Lock.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = Color.White,
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = L10n.t("保险库已锁定"),
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("这里保存的是对方同意保存的互通内容，解锁后才能查看。"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(26.dp))
            InteropPrimaryButton(
                text = L10n.t("解锁查看"),
                onClick = { onUnlock?.invoke() },
                enabled = onUnlock != null,
                icon = CoreAppIcons.LockOpen.asPainterResource(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Preview(name = L10n.t("保存库主页 · 浅色"), showBackground = true, heightDp = 920)
@Composable
private fun VaultHomePreviewLight() {
    val now = System.currentTimeMillis()
    val items = vaultPreviewItems(now)
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            VaultHomeScreen(
                items = items,
                usedBytes = items.sumOf { it.sizeBytes },
                maxTotalBytes = 500L * 1024 * 1024,
                searchQuery = "",
                onSearchQueryChange = {},
                selectedType = null,
                onTypeSelect = {},
                members = listOf(
                    VaultMemberOption("device-mom", L10n.t("妈妈")),
                    VaultMemberOption("device-dad", L10n.t("爸爸")),
                ),
                selectedPeerDeviceId = null,
                onPeerSelect = {},
                onItemClick = {},
                onBack = {},
                onOpenSettings = {},
                nowMillis = now,
            )
        }
    }
}

@Preview(
    name = L10n.t("保存库主页 · 深色（空状态）"),
    showBackground = true,
    heightDp = 920,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun VaultHomePreviewDarkEmpty() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            VaultHomeScreen(
                items = emptyList(),
                usedBytes = 0,
                maxTotalBytes = 500L * 1024 * 1024,
                searchQuery = "",
                onSearchQueryChange = {},
                selectedType = null,
                onTypeSelect = {},
                members = emptyList(),
                selectedPeerDeviceId = null,
                onPeerSelect = {},
                onItemClick = {},
                onBack = {},
                onOpenSettings = {},
            )
        }
    }
}

@Preview(name = L10n.t("保存库锁屏 · 浅色"), showBackground = true, heightDp = 760)
@Composable
private fun VaultLockedPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            VaultLockedScreen(onUnlock = {}, onBack = {})
        }
    }
}

@Preview(
    name = L10n.t("保存库锁屏 · 深色"),
    showBackground = true,
    heightDp = 760,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun VaultLockedPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            VaultLockedScreen(onUnlock = {}, onBack = {})
        }
    }
}
