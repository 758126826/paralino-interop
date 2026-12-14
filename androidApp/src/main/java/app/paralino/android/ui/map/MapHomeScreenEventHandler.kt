package app.paralino.android.ui.map

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import app.paralino.android.notification.rememberNotificationsPermissionHandler
import app.paralino.android.tracking.rememberLocationPermissionHandler
import app.paralino.android.ui.main.MainAppState
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.android.utils.extensions.share
import app.paralino.core.presentation.common.BottomSheetPickerType
import app.paralino.core.presentation.map.BottomSheetPosition
import app.paralino.core.presentation.map.MapHomeScreenEvent
import app.paralino.core.presentation.map.MapHomeScreenState
import app.paralino.core.presentation.map.MapHomeScreenUiEvent
import app.paralino.core.presentation.map.MapHomeViewModel
import app.paralino.core.ui.map.SwipeableSheetState
import app.paralino.core.ui.map.isFullyExpanded
import app.paralino.core.utils.extensions.openNavigation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun MapHomeScreenEventHandler(
    vm: MapHomeViewModel,
    appState: MainAppState,
    readyState: MapHomeScreenState.Ready?,
    sheetState: SwipeableSheetState,
    showGroupPicker: (BottomSheetPickerType.GroupPickerBottomSheet) -> Unit,
) {
    val context = LocalContext.current

    val notificationPermissionHandler = rememberNotificationsPermissionHandler(
        appState = appState,
        messageDispatcher = vm,
        notificationStatusProvider = vm.deviceApiProvider.notificationStatusProvider
    )

    val locationPermissionHandler = rememberLocationPermissionHandler(
        appState = appState,
        messageDispatcher = vm.messageDispatcher,
        locationStatusProvider = vm.deviceApiProvider.locationStatusProvider
    )

    BackHandler(
        enabled = readyState?.mapHomeScreenFocusType?.isMemberPlaceOrHistoryFocused == true ||
                (sheetState.isFullyExpanded() && readyState != null)
    ) {
        if (readyState?.mapHomeScreenFocusType?.asLocationHistory == null) {
            appState.uiScope.launch {
                sheetState.animateTo(BottomSheetPosition.HALF_EXPANDED)
            }
        }
        vm.onEvent(MapHomeScreenUiEvent.OnBackClicked)
    }

    LifecycleStartEffect(Unit) {
        vm.onEvent(MapHomeScreenUiEvent.UiLifecycleChange(active = true))
        onStopOrDispose {
            vm.onEvent(MapHomeScreenUiEvent.UiLifecycleChange(active = false))
        }
    }

    LaunchedEffect(key1 = Unit) {
        vm.events.collectLatest { event ->
            when (event) {
                // 建群改道自有群组页（relay），不用原作者服务器。
                MapHomeScreenEvent.OpenGroupCreateScreen -> {
                    appState.navController.navigate(AppScreen.MainHome.OwnGroups)
                }

                // 定版全免费：付费墙事件直接忽略，不打开任何付费页。
                is MapHomeScreenEvent.OpenPaywall -> {}

                is MapHomeScreenEvent.OpenCreatePlace -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlaceCreate(
                            groupId = event.groupId,
                            placeId = null,
                            editStep = null,
                            lat = event.location?.lat,
                            lng = event.location?.lng
                        )
                    )
                }

                is MapHomeScreenEvent.OpenCreatePrivacyZone -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PrivacyZoneCreate(
                            groupId = event.groupId,
                            zoneId = null,
                            lat = event.location?.lat,
                            lng = event.location?.lng
                        )
                    )
                }

                is MapHomeScreenEvent.OpenGroupDetails -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.GroupDetails(
                            groupId = event.groupId
                        )
                    )
                }

                is MapHomeScreenEvent.OpenGroupPicker -> {
                    val groupPickerState = vm.getGroupPickerState(showPersonalSpace = event.showPersonalSpace)
                    showGroupPicker(groupPickerState)
                }

                is MapHomeScreenEvent.OpenPlaceDetails -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlaceDetail(
                            groupId = event.groupId,
                            placeId = event.placeId
                        )
                    )
                }

                is MapHomeScreenEvent.OpenPrivacyZoneDetails -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PrivacyZoneDetail(
                            groupId = event.groupId,
                            zoneId = event.zoneId
                        )
                    )
                }

                is MapHomeScreenEvent.OpenPlaces -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlacesList(
                            groupId = event.groupId
                        )
                    )
                }

                is MapHomeScreenEvent.OpenPrivacyZones -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PrivacyZonesList(
                            groupId = event.groupId
                        )
                    )
                }

                // 邀请成员改道自有群组页（邀请码在自有群组内）。
                is MapHomeScreenEvent.OpenMemberInviteScreen -> {
                    appState.navController.navigate(AppScreen.MainHome.OwnGroups)
                }

                MapHomeScreenEvent.OpenSettings -> {
                    appState.navController.navigate(AppScreen.Settings.SettingsRoot)
                }

                MapHomeScreenEvent.OpenMapProviderSettings -> {
                    appState.navController.navigate(AppScreen.Settings.MapsProvider)
                }

                // 位置共享改道自有位置地图（本机定位 + 自有 relay），
                // 不走原作者共享契约。
                is MapHomeScreenEvent.OpenSharingStart -> {
                    appState.navController.navigate(AppScreen.MainHome.OwnMap)
                }

                is MapHomeScreenEvent.OpenExternalNavigation -> {
                    context.openNavigation(event)
                }

                // 定版全免费：套餐上限提示不弹、不进付费页。
                is MapHomeScreenEvent.ShowPlanLimitAlert -> {}

                MapHomeScreenEvent.OpenPersonalSpace -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PersonalSpace
                    )
                }

                is MapHomeScreenEvent.SharePersonalCode -> {
                    context.share(event.content)
                }

                MapHomeScreenEvent.AskNotificationPermission -> {
                    notificationPermissionHandler.askNotificationPermission()
                }

                MapHomeScreenEvent.AskLocationServices -> {
                    locationPermissionHandler.askLocationService()
                }

                MapHomeScreenEvent.AskLocationPermission -> {
                    locationPermissionHandler.askLocationPermission()
                }

                MapHomeScreenEvent.AskBackgroundLocationPermission -> {
                    locationPermissionHandler.askBackgroundLocationPermission()
                }

                // 个人码改道自有群组页（邀请码加入走 relay）。
                MapHomeScreenEvent.OpenPersonalCodes -> {
                    appState.navController.navigate(AppScreen.MainHome.OwnGroups)
                }

                is MapHomeScreenEvent.OpenGroupJoinWelcome -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.GroupJoinWelcome(event.groupId)
                    )
                }

                null -> {}
            }
        }
    }
}
