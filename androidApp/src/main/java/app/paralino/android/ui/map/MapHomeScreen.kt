package app.paralino.android.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paralino.android.interop.ui.borrowed.SosHomeSection
import app.paralino.android.interop.ui.chat.GroupChatEntryCard
import app.paralino.android.interop.ui.social.SocialEntryCard
import app.paralino.android.interop.ui.social.SocialEntryPill
import app.paralino.android.ui.groups.GroupBottomSheetPicker
import app.paralino.android.ui.groups.GroupPickerAction
import app.paralino.android.ui.groups.rememberGroupBottomSheetPickerState
import app.paralino.android.ui.history.LocationHistoryScreenEventHandler
import app.paralino.android.ui.main.MainAppState
import app.paralino.android.ui.map.google.GoogleMapHomeScreenMapComposable
import app.paralino.android.ui.map.maplibre.HomeScreenMapLibreMapComposable
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.android.utils.L10n
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.models.settings.MapsSDKProvider
import app.paralino.core.presentation.common.AlertDialogAction
import app.paralino.core.presentation.history.LocationHistoryScreenUiState
import app.paralino.core.presentation.history.LocationHistoryUiEvent
import app.paralino.core.presentation.map.BottomSheetPosition
import app.paralino.core.presentation.map.MapHomeScreenState
import app.paralino.core.presentation.map.MapHomeScreenUiEvent
import app.paralino.core.presentation.map.MapHomeViewModel
import app.paralino.core.presentation.map.MapScreenViewSourceType
import app.paralino.core.presentation.map.asReady
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.LargeSeekbarSwitch
import app.paralino.core.ui.components.LargeSeekbarSwitchState
import app.paralino.core.ui.components.LargeSwitchDefaults
import app.paralino.core.ui.components.MessageDispatcherEffect
import app.paralino.core.ui.components.dialogs.Show
import app.paralino.core.ui.history.LocationHistoryMapCardUi
import app.paralino.core.ui.map.MainMapSheet
import app.paralino.core.ui.map.MapHomeElementMainCards
import app.paralino.core.ui.map.MapHomeScreenElements
import app.paralino.core.ui.map.SwipeableSheetState
import app.paralino.core.ui.map.rememberSwipeableSheetState
import app.paralino.core.ui.theme.LocalScreenDimensionType
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.annotation.KoinExperimentalAPI

@Composable
fun MapHomeScreen(
    appState: MainAppState,
    groupId: String?,
    onClose: () -> Unit,
    isGuest: Boolean = false,
    onGuestRegisterLogin: () -> Unit = {},
) {
    // 方向定版（第二十七阶段 E）：门控后直接进原地图主页，
    // 不再走原作者账号 onboarding（通知 / 建群 / 付费引导）挡
    // 地图。自有群组数据经群组选择器喂入（GroupClient / relay），
    // 家人位置未接通时原地图明示空状态；游客同样浏览原地图，
    // 群组 / 互通在导航层拦截注册。
    MapHomeContent(
        appState = appState,
        startGroupId = groupId,
        isGuest = isGuest,
        onGuestRegisterLogin = onGuestRegisterLogin,
    )
}

@Composable
private fun MapHomeContent(
    appState: MainAppState,
    startGroupId: String?,
    isGuest: Boolean = false,
    onGuestRegisterLogin: () -> Unit = {},
    vm: MapHomeViewModel = koinViewModel(),
) {
    MessageDispatcherEffect(vm, appState)

    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val historyUiState = vm.historyUiState.collectAsStateWithLifecycle().value
    val readyState by rememberUpdatedState(newValue = uiState.asReady())
    val density = LocalDensity.current
    val pickerState = rememberGroupBottomSheetPickerState()

    val sheetState = rememberSwipeableSheetState(
        initialValue = BottomSheetPosition.HIDDEN,
        collapsedAnchorBottomPaddingPixels = 0f,
        bottomScreenCornerRadius = vm.deviceApiProvider.deviceCornerRadius(),
        confirmValueChange = {
            it != BottomSheetPosition.HIDDEN
        }
    )

    MapHomeScreenEventHandler(
        vm = vm,
        appState = appState,
        readyState = readyState,
        sheetState = sheetState,
        showGroupPicker = {
            appState.uiScope.launch {
                pickerState.show(it)
            }
        }
    )

    if (historyUiState != null) {
        LocationHistoryScreenEventHandler(
            appState = appState,
            uiState = historyUiState,
            events = vm.historyEvents,
            onDialogEvent = {
                vm.onEvent(it)
            },
            onCloseHistory = {
                vm.onEvent(MapHomeScreenUiEvent.CloseLocationHistory)
            }
        )
    }

    rememberSaveable(startGroupId) {
        vm.onEvent(
            MapHomeScreenUiEvent.SwitchViewSource(
                viewSource = MapScreenViewSourceType.DefaultGroupOrSpace(startGroupId?.asGroupOrSpaceId())
            )
        )
        // have to keep empty state so it keeps it saved and only executed this once
        ""
    }

    val dialog = uiState.alertDialog
    dialog?.Show {
        vm.onEvent(MapHomeScreenUiEvent.DialogAction(AlertDialogAction(dialog, it)))
    }

    val bottomOffset by remember {
        derivedStateOf {
            density.run {
                try {
                    sheetState.offset.toDp()
                } catch (e: Exception) {
                    0.dp
                }
            }
        }
    }

    // 主页无群组空状态顺序：「我的群组」单卡（创建/加入合并，
    // 点进去仍是原群组页创建/邀请码加入内容）→ 社交专区卡 →
    // 功能宫格+设置项目宫格。点功能选成员直接发起、点设置
    // 图标直接进该项独立设置页（不经「更多功能」页），与
    // 群组页同一路由；地图本身整屏，不在地图上方叠宫格。
    MainMapSheet(
        appState = appState,
        swipeableState = sheetState,
        screenPaddingValues = WindowInsets.safeDrawing.asPaddingValues(),
        mapUiState = uiState,
        onEvent = vm::onEvent,
        screenContent = {
            HomeScreenMapWithElements(
                appState = appState,
                uiState = uiState,
                sheetState = sheetState,
                readyState = readyState,
                historyUiState = historyUiState,
                bottomOffset = bottomOffset,
                isGuest = isGuest,
                onMainEvent = vm::onEvent,
                onHistoryEvent = vm::onEvent,
                onGuestRegisterLogin = onGuestRegisterLogin
            )
        },
        // 「加入群组」+「创建新群组」合并为一张「我的群组」卡：
        // 与原两卡同款式，点进去是原群组页（创建群组/用邀请码
        // 加入/已加入群组内容不变）；游客由导航层拦截注册，
        // 与原两卡一致。
        emptyStateGroupsEntryContent = {
            LargeSeekbarSwitch(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .height(LargeSwitchDefaults.minHeight)
                    .fillMaxWidth(1f),
                icon = CoreAppIcons.Groups.asPainterResource(),
                title = L10n.t("我的群组"),
                titleStyle = MaterialTheme.typography.h6.copy(
                    fontWeight = FontWeight.Normal
                ),
                description = null,
                state = LargeSeekbarSwitchState.SeekbarSwitchState(
                    switchState = LargeSeekbarSwitchState.Switch(
                        checkState = false,
                        unCheckedIconRes = CoreAppIcons.ChevronRight
                    ),
                    seekbarState = null
                ),
                onStateChange = {
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnGroups
                    )
                }
            )
        },
        emptyStateExtraContent = {
          Column {
            // 社交专区单独一张卡，位于「我的群组」与「功能」之间
            // （与家人功能网格分开，不混进网格）。
            Spacer(Modifier.height(16.dp))
            Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                SocialEntryCard(
                    onClick = {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnSocial
                        )
                    },
                )
            }
            HomeFeatureGrid(
                isGuest = isGuest,
                onFeatureClick = { feature ->
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnInteropFeature(
                            feature.scopeWireName
                        )
                    )
                },
                onPeerStatusClick = {
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnInteropFeature("peer.status")
                    )
                },
                onMoreClick = {
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnMoreFeatures()
                    )
                },
                // 功能框下方设置项目宫格：直接进该项独立设置页。
                onSettingsSectionClick = { section ->
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnSettingsSection(section.name)
                    )
                },
                onGuestRegisterLogin = onGuestRegisterLogin,
            )
          }
        }
    )

    // SOS 红卡只叠加在地图主页顶部（登录时）：地图页是登录后
    // 真实落点，SOS 接收器在此启动同步，接收方不进更多功能也
    // 能在主页看到 SOS；无 SOS 时红卡不占位。群聊入口已移到
    // 顶部与群组/设置图标同排（见 HomeScreenMapWithElements
    // 的 topHeaderExtra），点图标切换聊天界面。叠加层只占顶部
    // 一列，其余区域不拦截地图触摸。
    if (!isGuest) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.TopStart)
                    .padding(
                        top = WindowInsets.safeDrawing.asPaddingValues()
                            .calculateTopPadding() + 72.dp,
                        start = 12.dp,
                        end = 12.dp,
                    ),
            ) {
                SosHomeSection(compact = true)
            }
        }
    }

    GroupBottomSheetPicker(
        state = pickerState,
        isGuest = isGuest,
        onGuestRegisterLogin = onGuestRegisterLogin,
        onClick = {
            appState.uiScope.launch {
                pickerState.hide()
                when (it) {
                    is GroupPickerAction.GroupPicked -> {
                        vm.onEvent(
                            MapHomeScreenUiEvent.SwitchViewSource(
                                MapScreenViewSourceType.DefaultGroupOrSpace(it.group.id)
                            )
                        )
                    }

                    is GroupPickerAction.GroupEditPicked -> {
                        vm.onEvent(MapHomeScreenUiEvent.OpenGroupDetails(it.group.id))
                    }

                    // 建群 / 加入改道自有群组页（relay /group/），
                    // 不再走原作者服务器的建群 / 个人码流程；
                    // 游客在此被导航层拦截注册。
                    GroupPickerAction.NewGroup,
                    GroupPickerAction.JoinGroup,
                    is GroupPickerAction.OwnGroupPicked -> {
                        appState.navController.navigate(AppScreen.MainHome.OwnGroups)
                    }

                    // 群组页功能宫格：点功能进带功能参数的互通路由
                    // 先选成员，选完直接发起请求（游客已在宫格内
                    // 拦截注册，不会走到这里）。
                    is GroupPickerAction.FeaturePicked -> {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnInteropFeature(
                                it.feature.scopeWireName
                            )
                        )
                    }

                    GroupPickerAction.PeerStatusPicked -> {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnInteropFeature("peer.status")
                        )
                    }

                    GroupPickerAction.MoreFeatures -> {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnMoreFeatures()
                        )
                    }

                    // 群组页功能框下方设置项目宫格：直接进该项
                    // 独立设置页（游客已在宫格内拦截注册）。
                    is GroupPickerAction.MoreSectionPicked -> {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnSettingsSection(
                                it.section.name
                            )
                        )
                    }

                    // 已加入群组列表点成员：直达该成员互通面板。
                    is GroupPickerAction.OwnMemberPicked -> {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnInteropMember(
                                deviceId = it.deviceId,
                                memberName = it.memberName,
                            )
                        )
                    }

                    // 定版全免费：订阅入口不打开任何页面。
                    GroupPickerAction.OpenSubscriptions -> {}

                    GroupPickerAction.Close -> {}
                }
            }
        }
    )
}

@OptIn(KoinExperimentalAPI::class)
@Composable
internal fun HomeScreenMapWithElements(
    appState: MainAppState,
    uiState: MapHomeScreenState,
    historyUiState: LocationHistoryScreenUiState?,
    sheetState: SwipeableSheetState,
    readyState: MapHomeScreenState.Ready?,
    bottomOffset: Dp,
    isGuest: Boolean = false,
    onMainEvent: (MapHomeScreenUiEvent) -> Unit,
    onHistoryEvent: (LocationHistoryUiEvent) -> Unit,
    onGuestRegisterLogin: () -> Unit = {},
) {
    var cardHeight by remember { mutableStateOf(0.dp) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {

        LaunchedEffect(
            this.maxHeight,
            this.maxWidth,
            readyState?.mapHomeScreenFocusType?.asLocationHistory
        ) {
            onMainEvent(
                MapHomeScreenUiEvent.OnScreenDensityChange(
                    maxWidthDp = maxWidth,
                    maxHeightDp = maxHeight
                )
            )
            onHistoryEvent(
                LocationHistoryUiEvent.OnScreenDensityChange(
                    maxWidthDp = maxWidth,
                    maxHeightDp = maxHeight
                )
            )
        }

        val screenAreaPadding = WindowInsets.safeDrawing.asPaddingValues()
        val screenBottomPadding =
            WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
        val sheetProgressTilCollapsed = sheetState.progress(
            from = BottomSheetPosition.COLLAPSED,
            to = BottomSheetPosition.HALF_EXPANDED
        ).coerceIn(0f, 1f)

        val sheetProgressTilMinimized = sheetState.progress(
            from = BottomSheetPosition.COLLAPSED_MINIMISED,
            to = BottomSheetPosition.COLLAPSED
        ).coerceIn(0f, 1f)

        val collapsedHeightDp = with(LocalDensity.current) {
            sheetState.collapsedInfoHeightPixel.toDp()
        }

        val mapContentPadding by remember(
            screenAreaPadding,
            screenBottomPadding,
            sheetState.currentValue,
            readyState?.mapHomeScreenFocusType?.isMemberPlaceOrHistoryFocused,
            uiState.canCollapseMapHeader,
            historyUiState?.canCollapseMapHeader,
            sheetProgressTilCollapsed,
            sheetProgressTilMinimized,
            cardHeight
        ) {
            derivedStateOf {
                val topPadding =
                    if (uiState.canCollapseMapHeader || historyUiState?.canCollapseMapHeader == true) {
                        screenAreaPadding.calculateTopPadding() + 12.dp
                    } else {
                        screenAreaPadding.calculateTopPadding() + 64.dp
                    }

                val bottomPadding =
                    if (readyState?.mapHomeScreenFocusType?.isMemberPlaceOrHistoryFocused == true) {
                        val minPadding = cardHeight + screenBottomPadding
                        minPadding.coerceIn(
                            minimumValue = min(screenBottomPadding, this.maxHeight),
                            maximumValue = this.maxHeight
                        )
                    } else {
                        val range =
                            this.maxHeight * BottomSheetPosition.HALF_EXPANDED.screenHeightPercent
                        val padding = if (sheetProgressTilMinimized < 1f) {
                            collapsedHeightDp.times(sheetProgressTilMinimized)
                        } else {
                            collapsedHeightDp + (range - collapsedHeightDp).times(
                                sheetProgressTilCollapsed
                            )
                        }

                        padding.coerceIn(
                            minimumValue = min(screenBottomPadding, range),
                            maximumValue = range
                        )
                    }

                val horizontalPadding = when (uiState.androidMapSDKProvider) {
                    is MapsSDKProvider.MAPLIBRE -> 8.dp
                    MapsSDKProvider.GOOGLE,
                    MapsSDKProvider.NONE,
                    null -> 4.dp
                }

                PaddingValues(
                    top = topPadding,
                    bottom = bottomPadding,
                    start = horizontalPadding,
                    end = horizontalPadding
                )
            }
        }

        when (uiState.androidMapSDKProvider) {
            MapsSDKProvider.GOOGLE -> {
                GoogleMapHomeScreenMapComposable(
                    modifier = Modifier,
                    uiState = uiState,
                    readyState = readyState,
                    historyUiState = historyUiState,
                    mapContentPadding = mapContentPadding,
                    onMainEvent = onMainEvent,
                    onHistoryEvent = onHistoryEvent
                )
            }

            is MapsSDKProvider.MAPLIBRE -> {
                HomeScreenMapLibreMapComposable(
                    modifier = Modifier,
                    uiState = uiState,
                    readyState = readyState,
                    historyUiState = historyUiState,
                    mapContentPadding = mapContentPadding,
                    onMainEvent = onMainEvent,
                    onHistoryEvent = onHistoryEvent,
                    // 顶部「共享」= 功能按钮里「位置」同一路由：
                    // 选成员后直接发起位置共享，全部功能都在面板里。
                    // 游客先注册登录，与功能宫格口径一致。
                    onShareLocation = {
                        if (isGuest) {
                            onGuestRegisterLogin()
                        } else {
                            appState.navController.navigate(
                                AppScreen.MainHome.OwnInteropFeature(
                                    "location.share"
                                )
                            )
                        }
                    }
                )
            }

            MapsSDKProvider.NONE -> {
                MapUnavailablePlaceholder(modifier = Modifier.fillMaxSize())
            }

            null -> {}
        }

        val screenPadding = WindowInsets.safeDrawing.asPaddingValues()
        val layoutDirection = LocalLayoutDirection.current
        val screenPaddingValues = remember {
            PaddingValues(
                top = screenPadding.calculateTopPadding() + 4.dp,
                bottom = screenPadding.calculateBottomPadding(),
                start = screenPadding.calculateStartPadding(layoutDirection),
                end = screenPadding.calculateEndPadding(layoutDirection),
            )
        }

        val isTopHeaderVisible = if (historyUiState != null) {
            !historyUiState.canCollapseMapHeader
        } else {
            !uiState.canCollapseMapHeader
        }

        MapHomeScreenElements(
            modifier = Modifier,
            state = uiState,
            isTopHeaderControlVisible = isTopHeaderVisible,
            isActionRowControlVisible = sheetState.currentValue.order <= BottomSheetPosition.COLLAPSED.order,
            screenPaddingValues = screenPaddingValues,
            containerHeight = this.maxHeight,
            bottomOffset = bottomOffset,
            isSheetHidden = sheetState.currentValue == BottomSheetPosition.HIDDEN,
            sheetFullProgress = sheetState.progress(
                from = BottomSheetPosition.COLLAPSED,
                to = BottomSheetPosition.EXPANDED
            ),
            onEvent = onMainEvent,
            // 群聊入口：顶部与群组/个人空间、设置图标同排的
            // 聊天图标（未读徽标），点它切换到聊天界面；游客
            // 不挂。这是群聊入口/对话框唯一挂载点。
            topHeaderExtra = {
                Row {
                    if (!isGuest) {
                        GroupChatEntryCard(compact = true)
                        Spacer(Modifier.width(8.dp))
                    }
                    // 社交专区独立入口（微信式单独界面，游客点开拦截注册）。
                    SocialEntryPill(
                        onClick = {
                            appState.navController.navigate(
                                AppScreen.MainHome.OwnSocial
                            )
                        },
                    )
                }
            },
            bottomCards = { sheetPeekHeight ->
                if (historyUiState != null) {
                    LocationHistoryMapCardUi(
                        uiState = historyUiState,
                        isSmallScreenSize = LocalScreenDimensionType.current.maxHeightDp.value < 850,
                        cardHeight = { cardHeight = it },
                        onEvent = onHistoryEvent
                    )
                } else {
                    MapHomeElementMainCards(
                        readyState = readyState,
                        screenPaddingValues = screenPaddingValues,
                        sheetPeekHeight = sheetPeekHeight,
                        cardHeight = { cardHeight = it },
                        onEvent = onMainEvent,
                    )
                }
            }
        )
    }
}