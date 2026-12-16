package app.paralino.android.ui.groups

import app.paralino.android.utils.L10n

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.ContentAlpha
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.MaterialTheme
import androidx.compose.material.ModalBottomSheetLayout
import androidx.compose.material.ModalBottomSheetState
import androidx.compose.material.ModalBottomSheetValue
import androidx.compose.material.ProvideTextStyle
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.group.OwnGroupMember
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.parity.MoreSection
import app.paralino.android.ui.map.HomeFeatureGrid
import app.paralino.core.resources.moko.*
import app.paralino.core.presentation.common.GroupItemState
import app.paralino.core.provider.localizedString
import app.paralino.core.presentation.common.BottomSheetPickerType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.DefaultToolbar
import app.paralino.core.ui.components.FullWidthActionButton
import app.paralino.core.ui.components.PlanLimitCount
import app.paralino.core.ui.components.SettingsSectionHeader
import app.paralino.core.ui.components.ToolbarButtons
import app.paralino.core.ui.groups.components.GroupListItem
import app.paralino.core.ui.theme.AppColors
import dev.icerock.moko.resources.compose.stringResource


@Composable
fun GroupBottomSheetPicker(
    modifier: Modifier = Modifier,
    state: GroupBottomSheetPickerState,
    isGuest: Boolean = false,
    onGuestRegisterLogin: () -> Unit = {},
    onClick: (GroupPickerAction) -> Unit
) {
    ModalBottomSheetLayout(
        modifier = modifier.fillMaxSize(),
        sheetBackgroundColor = MaterialTheme.colors.background,
        sheetShape = RoundedCornerShape(topStartPercent = 5, topEndPercent = 5),
        sheetState = state.bottomSheetState,
        scrimColor = MaterialTheme.colors.surface.copy(alpha = 0.6f),
        sheetContent = {
            Spacer(modifier = Modifier.height(1.dp))
            GroupPickerScreen(
                state = state.state,
                isGuest = isGuest,
                onGuestRegisterLogin = onGuestRegisterLogin,
                onClick = onClick
            )
        },
        content = {}
    )
}

class GroupBottomSheetPickerState(
    val bottomSheetState: ModalBottomSheetState
) {
    var state by mutableStateOf<BottomSheetPickerType.GroupPickerBottomSheet?>(null)

    val isVisible: Boolean get() = bottomSheetState.isVisible

    suspend fun show(state: BottomSheetPickerType.GroupPickerBottomSheet) {
        this.state = state
        bottomSheetState.show()
    }

    suspend fun hide() {
        bottomSheetState.hide()
    }
}

@Composable
fun rememberGroupBottomSheetPickerState(
    initialValue: ModalBottomSheetValue = ModalBottomSheetValue.Hidden
): GroupBottomSheetPickerState {
    val bottomSheetState = rememberModalBottomSheetState(
        initialValue = initialValue,
        skipHalfExpanded = true
    )
    return remember(Unit) {
        GroupBottomSheetPickerState(bottomSheetState)
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupPickerScreen(
    state: BottomSheetPickerType.GroupPickerBottomSheet?,
    isGuest: Boolean = false,
    onGuestRegisterLogin: () -> Unit = {},
    onClick: (GroupPickerAction) -> Unit
) {
    // 群组页（地图入口打开，onlyShowGroups=false）：已加入群组
    // 列表只读自有 ECS relay（GroupClient /group/list），不再
    // 显示上游服务器的群组/个人空间；「创建新群组」入口下方放
    // 功能宫格。邀请/共享内部选群（onlyShowGroups=true）保持
    // 原上游列表，不混入自有群组与宫格。游客不发请求、不注册
    // 设备，宫格与群组都明示登录后使用；失败明示原因可重试，
    // 不崩溃、不假装有群。
    val context = LocalContext.current
    val client = remember(context) { GroupClient(context.applicationContext) }
    val isGroupPage = state?.onlyShowGroups == false
    var ownGroups by remember { mutableStateOf<List<OwnGroup>?>(null) }
    var ownGroupsError by remember { mutableStateOf<String?>(null) }
    var ownGroupsLoading by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }
    var expandedGroupId by remember { mutableStateOf<String?>(null) }
    var membersByGroup by remember {
        mutableStateOf<Map<String, List<OwnGroupMember>>>(emptyMap())
    }
    var membersErrorByGroup by remember {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    var membersLoadingGroupId by remember { mutableStateOf<String?>(null) }
    var membersReloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(isGuest, state, reloadKey) {
        if (isGuest || !isGroupPage) return@LaunchedEffect
        ownGroupsLoading = true
        when (val result = client.listGroups()) {
            is GroupResult.Success -> {
                ownGroups = result.data
                ownGroupsError = null
            }
            // 刷新失败保留旧列表，只在列表上方明示原因可重试。
            is GroupResult.Failed -> ownGroupsError = result.message
        }
        ownGroupsLoading = false
    }

    LaunchedEffect(expandedGroupId, membersReloadKey) {
        val groupId = expandedGroupId ?: return@LaunchedEffect
        membersLoadingGroupId = groupId
        when (val result = client.members(groupId)) {
            is GroupResult.Success -> {
                membersByGroup = membersByGroup + (groupId to result.data)
                membersErrorByGroup = membersErrorByGroup - groupId
            }
            is GroupResult.Failed ->
                membersErrorByGroup = membersErrorByGroup + (groupId to result.message)
        }
        if (membersLoadingGroupId == groupId) membersLoadingGroupId = null
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 30.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        stickyHeader(key = "title") {
            DefaultToolbar(
                modifier = Modifier
                    .padding(bottom = 0.dp, top = 10.dp)
                    .padding(horizontal = 10.dp),
                elevation = 0.dp,
                titleComposable = if (state?.onlyShowGroups == true &&
                    state.personalSpace != null && state.showPersonalSpace
                ) {
                    null
                } else {
                    {
                        GroupTitle(
                            state = state,
                            ownGroupsCount = if (isGroupPage) {
                                ownGroups?.size
                            } else {
                                null
                            },
                        )
                    }
                },
                navigationIcon = { ToolbarButtons.Close(onClick = { onClick(GroupPickerAction.Close) }) },
                actions = {}
            )
        }

        if (state != null) {
            if (state.onlyShowGroups) {
                // 邀请/共享内部选群：原上游列表原样保留。
                if (state.personalSpace != null && state.showPersonalSpace) {
                    item(key = "personal_space") {
                        GroupListItem(
                            modifier = Modifier
                                .padding(horizontal = 20.dp, vertical = 4.dp)
                                .clickable { onClick(GroupPickerAction.GroupPicked(state.personalSpace!!)) },
                            data = state.personalSpace!!,
                            onEdit = { onClick(GroupPickerAction.GroupEditPicked(state.personalSpace!!)) }
                        )
                    }

                    stickyHeader(key = "groups_title") {
                        CompositionLocalProvider(
                            LocalContentAlpha provides ContentAlpha.high,
                            content = {
                                ProvideTextStyle(
                                    value = MaterialTheme.typography.h6.copy(
                                        fontWeight = FontWeight.Bold
                                    )
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 4.dp)
                                            .padding(top = 20.dp, bottom = 8.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        GroupTitle(state = state)
                                    }
                                }
                            }
                        )
                    }
                }

                groupSection(
                    id = "created_groups_section",
                    title = MR.strings.dashboard_groups_title_created.localizedString(),
                    groupsLimit = state.groupsLimit,
                    onlyShowList = false,
                    groups = state.createdGroups,
                    onClick = onClick
                )

                if (state.createdGroups.isNotEmpty()) {
                    item {
                        Spacer(Modifier.size(20.dp))
                    }
                }

                groupSection(
                    id = "joined_groups_section",
                    title = MR.strings.dashboard_groups_title_joined.localizedString(),
                    groupsLimit = null,
                    onlyShowList = false,
                    groups = state.joinedGroups,
                    onClick = onClick
                )
            } else {
                // 群组页：已加入群组（relay）→ 创建/加入入口 →
                // 功能宫格（创建新群组入口下方，地图上方已移除）。
                ownGroupsSection(
                    isGuest = isGuest,
                    groups = ownGroups,
                    error = ownGroupsError,
                    loading = ownGroupsLoading,
                    expandedGroupId = expandedGroupId,
                    membersByGroup = membersByGroup,
                    membersErrorByGroup = membersErrorByGroup,
                    membersLoadingGroupId = membersLoadingGroupId,
                    onRefresh = { reloadKey += 1 },
                    onToggleGroup = { group ->
                        expandedGroupId =
                            if (expandedGroupId == group.groupId) {
                                null
                            } else {
                                group.groupId
                            }
                    },
                    onRetryMembers = { membersReloadKey += 1 },
                    onClick = onClick,
                )

                groupCreateSection(
                    id = "group_create",
                    // 自有 relay 建群上限由服务端判定并中文报错，
                    // 不再用上游套餐额度把入口标红/拦住。
                    canCreateGroup = true,
                    groupsCount = ownGroups?.size ?: 0,
                    groupsLimit = state.groupsLimit,
                    onClick = onClick
                )

                item(key = "feature_grid") {
                    HomeFeatureGrid(
                        isGuest = isGuest,
                        onFeatureClick = { feature ->
                            onClick(GroupPickerAction.FeaturePicked(feature))
                        },
                        onPeerStatusClick = {
                            onClick(GroupPickerAction.PeerStatusPicked)
                        },
                        onMoreClick = {
                            onClick(GroupPickerAction.MoreFeatures)
                        },
                        // 功能框下方设置项目宫格：直接进该项独立设置页。
                        onSettingsSectionClick = { section ->
                            onClick(
                                GroupPickerAction.MoreSectionPicked(section)
                            )
                        },
                        onGuestRegisterLogin = onGuestRegisterLogin,
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupTitle(
    modifier: Modifier = Modifier,
    state: BottomSheetPickerType.GroupPickerBottomSheet?,
    ownGroupsCount: Int? = null,
) {
    Row(
        modifier = Modifier.padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(MR.strings.title_dashboard_groups),
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.size(8.dp))
        if (state != null) {
            PlanLimitCount(
                count = ownGroupsCount
                    ?: (state.createdGroups.size + state.joinedGroups.size),
                limit = null
            )
        }
    }
}

private fun LazyListScope.groupCreateSection(
    id: String,
    canCreateGroup: Boolean,
    groupsCount: Int,
    groupsLimit: Int?,
    onClick: (GroupPickerAction) -> Unit,
) {
    item(id) {
        Column(
            modifier = Modifier.padding(top = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .zIndex(1f)
                    .fillMaxWidth()
                    .padding(vertical = 4.dp, horizontal = 20.dp)
                    .clickable { onClick(GroupPickerAction.NewGroup) }
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colors.background)
                    .background(
                        if (canCreateGroup) {
                            AppColors.accentLight.copy(alpha = 0.2f)
                        } else {
                            AppColors.errorBackground//.copy(alpha = 0.1f)
                        }
                    )
                    .padding(4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = CoreAppIcons.Add.asPainterResource(),
                        modifier = Modifier.size(20.dp),
                        tint = if (isSystemInDarkTheme()) AppColors.accent else AppColors.accentDark,
                        contentDescription = null
                    )
                    Text(
                        text = stringResource(MR.strings.dashboard_groups_add_button),
                        color = if (isSystemInDarkTheme()) AppColors.accent else AppColors.accentDark,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .weight(1f)
                    )
                    // 原软件套餐上限不恢复：与 My Love ¥50 收费开关
                    // 解耦（阶段44-2），群组数量不设付费限制。
                    if (false) {
                        PlanLimitCount(
                            count = groupsCount,
                            limit = groupsLimit,
                            backgroundColor = Color.Transparent,
                            contentColor = if (isSystemInDarkTheme()) AppColors.accent else AppColors.accentDark
                        )
                    }
                }
                if (!canCreateGroup && false) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onClick(GroupPickerAction.OpenSubscriptions) }
                            .clip(RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(MR.strings.dashboard_groups_create_plan_limit),
                            color = AppColors.redMain,
                            fontWeight = FontWeight.Normal,
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            modifier = Modifier.weight(1f)
                        )

                        Icon(
                            modifier = Modifier
                                .size(24.dp)
                                .background(
                                    color = AppColors.lightBackground,
                                    shape = CircleShape
                                )
                                .padding(2.dp),
                            painter = CoreAppIcons.ChevronRight.asPainterResource(),
                            contentDescription = null,
                            tint = MaterialTheme.colors.primary,
                        )
                    }
                }
            }
            FullWidthActionButton(
                modifier = Modifier
                    .zIndex(0f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp),
                startIcon = CoreAppIcons.AddLink.asPainterResource(),
                endIcon = CoreAppIcons.ChevronRight.asPainterResource(),
                text = stringResource(MR.strings.dashboard_groups_join_button),
                onClick = {
                    onClick(GroupPickerAction.JoinGroup)
                }
            )
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.groupSection(
    id: String,
    title: String,
    groupsLimit: Int?,
    onlyShowList: Boolean,
    groups: List<GroupItemState>,
    onClick: (GroupPickerAction) -> Unit
) {
    if (groups.isNotEmpty() && !onlyShowList) {
        stickyHeader(key = id) {
            SettingsSectionHeader(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .fillMaxWidth(),
                name = title,
                count = groups.size,
                limit = groupsLimit
            )
        }
    }

    items(groups, key = { it.id.id }) { group ->
        GroupListItem(
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .clickable { onClick(GroupPickerAction.GroupPicked(group)) },
            data = group,
            onEdit = { onClick(GroupPickerAction.GroupEditPicked(group)) }
        )
    }
}

sealed interface GroupPickerAction {
    object NewGroup : GroupPickerAction
    object JoinGroup : GroupPickerAction
    object Close : GroupPickerAction
    object OpenSubscriptions : GroupPickerAction
    /** 已加入群组展开区「管理群组」：进自有群组页管邀请码 / 退出。 */
    data class OwnGroupPicked(val groupId: String) : GroupPickerAction
    /** 已加入群组列表点成员：直达该成员互通面板。 */
    data class OwnMemberPicked(
        val deviceId: String,
        val memberName: String,
    ) : GroupPickerAction
    /** 群组页功能宫格点功能：先选成员，选完直接发起请求。 */
    data class FeaturePicked(val feature: InteropFeature) : GroupPickerAction
    /** 群组页功能宫格「更多功能」。 */
    object MoreFeatures : GroupPickerAction
    /** 对方当前状态卡：直接进选择成员，选好查看具体状态。 */
    object PeerStatusPicked : GroupPickerAction
    /** 群组页功能框下方设置项目宫格：直接进该项独立设置页。 */
    data class MoreSectionPicked(val section: MoreSection) : GroupPickerAction
    data class GroupPicked(val group: GroupItemState) : GroupPickerAction
    data class GroupEditPicked(val group: GroupItemState) : GroupPickerAction
}
/**
 * 已加入群组列表（relay /group/list 喂原 UI 群组页）：名称、
 * 成员数、群主标记；点群组展开成员列表（/group/members），
 * 点成员（非本人）进其互通面板。刷新、空状态、失败重试、
 * 游客提示齐全，不显示假数据。
 */
private fun LazyListScope.ownGroupsSection(
    isGuest: Boolean,
    groups: List<OwnGroup>?,
    error: String?,
    loading: Boolean,
    expandedGroupId: String?,
    membersByGroup: Map<String, List<OwnGroupMember>>,
    membersErrorByGroup: Map<String, String>,
    membersLoadingGroupId: String?,
    onRefresh: () -> Unit,
    onToggleGroup: (OwnGroup) -> Unit,
    onRetryMembers: () -> Unit,
    onClick: (GroupPickerAction) -> Unit,
) {
    item(key = "own_groups_title") {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = L10n.t("已加入群组"),
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            if (!isGuest) {
                TextButton(
                    onClick = onRefresh,
                    enabled = !loading,
                ) { Text(if (loading) L10n.t("刷新中…") else L10n.t("刷新")) }
            }
        }
    }
    when {
        isGuest -> item(key = "own_groups_guest") {
            OwnGroupsHint(L10n.t("登录后可以创建和加入群组，已加入的群组会显示在这里"))
        }
        groups == null && error == null -> item(key = "own_groups_loading") {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = AppColors.accentDark,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.size(10.dp))
                Text(
                    text = L10n.t("正在加载已加入群组…"),
                    fontSize = 13.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                )
            }
        }
        groups.isNullOrEmpty() && error != null -> item(key = "own_groups_error") {
            Column(modifier = Modifier.fillMaxWidth()) {
                OwnGroupsHint(L10n.tp(L10n.t("已加入群组加载失败："), (error)))
                TextButton(
                    onClick = onRefresh,
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) { Text(L10n.t("重新加载")) }
            }
        }
        groups.isNullOrEmpty() -> item(key = "own_groups_empty") {
            OwnGroupsHint(L10n.t("还没有加入群组，点下方「创建新群组」，或用邀请码加入"))
        }
        else -> {
            if (error != null) {
                item(key = "own_groups_refresh_error") {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = L10n.tp(L10n.t("刷新失败，显示的是上次的列表："), (error)),
                            fontSize = 13.sp,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRefresh) { Text(L10n.t("重试")) }
                    }
                }
            }
            items(groups, key = { "own_" + it.groupId }) { group ->
                OwnGroupCard(
                    group = group,
                    expanded = expandedGroupId == group.groupId,
                    members = membersByGroup[group.groupId],
                    membersError = membersErrorByGroup[group.groupId],
                    membersLoading = membersLoadingGroupId == group.groupId,
                    onToggle = { onToggleGroup(group) },
                    onRetryMembers = onRetryMembers,
                    onClick = onClick,
                )
            }
        }
    }
}

@Composable
private fun OwnGroupCard(
    group: OwnGroup,
    expanded: Boolean,
    members: List<OwnGroupMember>?,
    membersError: String?,
    membersLoading: Boolean,
    onToggle: () -> Unit,
    onRetryMembers: () -> Unit,
    onClick: (GroupPickerAction) -> Unit,
) {
    val isOwner = group.role == "owner"
    Column(
        modifier = Modifier
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colors.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(AppColors.accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = group.name.trim().take(1).ifEmpty { L10n.t("群") },
                    fontWeight = FontWeight.Bold,
                    color = AppColors.accentDark,
                )
            }
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = group.name,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (isOwner) {
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = L10n.t("群主"),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.accentDark,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(AppColors.accent.copy(alpha = 0.20f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = L10n.tp((group.memberCount), L10n.t(" 位成员 · ")) +
                        L10n.tp((if (isOwner) L10n.t("我是群主") else L10n.t("成员")), L10n.t(" · 点看成员")),
                    fontSize = 12.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
            }
            Text(
                text = if (expanded) L10n.t("收起") else L10n.t("成员"),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.accentDark,
            )
        }

        if (expanded) {
            Spacer(Modifier.height(10.dp))
            when {
                membersLoading && members == null -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = AppColors.accentDark,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.size(10.dp))
                    Text(L10n.t("正在加载成员…"), fontSize = 13.sp)
                }
                membersError != null && members.isNullOrEmpty() -> Column {
                    Text(
                        text = L10n.tp(L10n.t("成员列表加载失败："), (membersError)),
                        fontSize = 13.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                    )
                    TextButton(onClick = onRetryMembers) { Text(L10n.t("重新加载成员")) }
                }
                members.isNullOrEmpty() -> Text(
                    text = L10n.t("成员列表暂时为空，点上方「刷新」后重试。"),
                    fontSize = 13.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                )
                else -> {
                    if (membersError != null) {
                        Text(
                            text = L10n.tp(L10n.t("成员刷新失败，显示的是上次的列表："), (membersError)),
                            fontSize = 12.sp,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    members.forEach { member ->
                        OwnMemberRow(
                            member = member,
                            onClick = {
                                onClick(
                                    GroupPickerAction.OwnMemberPicked(
                                        deviceId = member.deviceId,
                                        memberName = member.displayName
                                            ?: L10n.t("未命名设备"),
                                    )
                                )
                            },
                        )
                    }
                    Text(
                        text = L10n.t("点一位成员进互通面板。第一次使用、首次申请时弹窗授权，点「同意」一次开通全部 12 项功能和保存；之后申请直接进入、不再逐项弹应用同意窗。逐项关闭或撤销后该项需重新授权；截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。"),
                        fontSize = 12.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            TextButton(
                onClick = {
                    onClick(GroupPickerAction.OwnGroupPicked(group.groupId))
                },
            ) { Text(L10n.t("管理群组（邀请码 / 退出）")) }
        }
    }
}

@Composable
private fun OwnMemberRow(
    member: OwnGroupMember,
    onClick: () -> Unit,
) {
    val name = member.displayName ?: L10n.t("未命名设备")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (member.isMe) Modifier else Modifier.clickable(onClick = onClick)
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(AppColors.accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name.trim().take(1).ifEmpty { L10n.t("家") },
                fontWeight = FontWeight.Bold,
                color = AppColors.accentDark,
            )
        }
        Spacer(Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name + if (member.isMe) L10n.t("（我）") else "",
                fontSize = 14.sp,
            )
            Text(
                text = if (member.role == "owner") L10n.t("群主") else L10n.t("成员"),
                fontSize = 12.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            )
        }
        if (!member.isMe) {
            Text(
                text = L10n.t("互通 ›"),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.accentDark,
            )
        }
    }
}

@Composable
private fun OwnGroupsHint(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        fontSize = 13.sp,
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
    )
}
