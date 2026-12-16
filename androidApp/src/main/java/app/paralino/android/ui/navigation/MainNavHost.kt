package app.paralino.android.ui.navigation

import app.paralino.android.utils.L10n

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.ScaffoldState
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.InteropPanelHostScreen
import app.paralino.android.interop.ui.account.AccountAuthHostScreen
import app.paralino.android.interop.ui.account.AccountEntryUiState
import app.paralino.android.interop.ui.account.OwnMainShellScreen
import app.paralino.android.interop.ui.account.PersonalAccountScreen
import app.paralino.android.interop.ui.friend.FriendsScreen
import app.paralino.android.interop.ui.social.SocialHubScreen
import app.paralino.android.interop.ui.group.OwnGroupsScreen
import app.paralino.android.interop.ui.map.OwnMapScreen
import app.paralino.android.interop.ui.legal.LegalConsentScreen
import app.paralino.android.interop.ui.onboarding.MyLoveOnboardingScreen
import app.paralino.android.interop.ui.parity.FeatureParityScreen
import app.paralino.android.interop.ui.parity.MoreSection
import app.paralino.android.presentation.settings.generic.NotificationSocketSettingsViewModel
import app.paralino.android.ui.groups.BatteryNotificationsScreen
import app.paralino.android.ui.groups.GroupCreateScreen
import app.paralino.android.ui.groups.GroupDetailScreen
import app.paralino.android.ui.groups.GroupSettingsScreen
import app.paralino.android.ui.history.LocationHistoryDeleteScreen
import app.paralino.android.ui.invite.input.MemberInviteScreen
import app.paralino.android.ui.invite.manage.PersonalCodeScreen
import app.paralino.android.ui.main.MainAppState
import app.paralino.android.ui.main.rememberAppState
import app.paralino.android.ui.map.MapHomeScreen
import app.paralino.android.ui.onboarding.GroupJoinWelcomeScreen
import app.paralino.android.ui.personal_space.PersonalSpaceScreen
import app.paralino.android.ui.personal_space.PersonalSpaceSettingsScreen
import app.paralino.android.ui.places.CreatePlaceScreen
import app.paralino.android.ui.places.PlaceAlertsSettingsScreen
import app.paralino.android.ui.places.PlaceDetailScreen
import app.paralino.android.ui.places.PlacesScreen
import app.paralino.android.ui.privacyzones.CreatePrivacyZoneScreen
import app.paralino.android.ui.privacyzones.PrivacyZoneDetailScreen
import app.paralino.android.ui.privacyzones.PrivacyZonesScreen
import app.paralino.android.ui.settings.AppSettingsScreen
import app.paralino.android.ui.settings.AppStatusDebugScreen
import app.paralino.android.ui.settings.AppStatusScreen
import app.paralino.android.ui.settings.BlocklistScreen
import app.paralino.android.ui.settings.GeneralInfoScreen
import app.paralino.android.ui.settings.GenericSettingsScreen
import app.paralino.android.ui.settings.LicencesScreen
import app.paralino.android.ui.settings.LocationSettingsScreen
import app.paralino.android.ui.settings.RawDataScreen
import app.paralino.android.ui.settings.SettingsScreen
import app.paralino.android.ui.settings.profile.EditProfileScreen
import app.paralino.android.ui.settings.profile.UserDevicesScreen
import app.paralino.android.ui.share.SharingStartScreen
import app.paralino.core.presentation.places.detail.FalseLocationsViewModel
import app.paralino.core.presentation.places.detail.PlaceImprovementsViewModel
import app.paralino.core.presentation.places.detail.WifiNetworksViewModel
import app.paralino.core.presentation.places.detail.PlaceSensitivityViewModel
import app.paralino.core.presentation.settings.generic.AppThemeViewModel
import app.paralino.core.presentation.settings.generic.MeasurementSystemViewModel
import app.paralino.core.presentation.settings.generic.NotificationsGroupingViewModel
import app.paralino.core.presentation.settings.generic.PersonalSpaceFeatureSettingsViewModel
import app.paralino.core.presentation.settings.generic.PlaceSearchSettingsViewModel
import app.paralino.core.presentation.settings.generic.maps.MapInteractionsViewModel
import app.paralino.core.presentation.settings.generic.maps.MapsProviderViewModel
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf


@Composable
fun MainNavHost(
    modifier: Modifier = Modifier,
    appState: MainAppState,
    onAppClose: () -> Unit,
    onOwnAccountLogout: () -> Unit = {},
    isGuest: Boolean = false,
    onGuestRegisterLogin: () -> Unit = {},
    onOwnSessionReplaced: (String?) -> Unit = {},
) {
    NavDisplay(
        modifier = modifier,
        backStack = appState.navController.backStack,
        onBack = { appState.navController.popBackStack() },
        entryDecorators = rememberAppEntryDecorators(),
        transitionSpec = { slidePushTransition() },
        popTransitionSpec = { slidePopTransition() },
        predictivePopTransitionSpec = { slidePopTransition() },
        entryProvider = entryProvider {
            homeEntries(appState = appState, onAppClose = onAppClose, onOwnAccountLogout = onOwnAccountLogout, isGuest = isGuest, onGuestRegisterLogin = onGuestRegisterLogin)
            settingsEntries(
                appState,
                onOwnAccountLogout = onOwnAccountLogout,
                onOwnSessionReplaced = onOwnSessionReplaced,
            )
            commonEntries(appState)
        }
    )
}

@Composable
fun rememberAppEntryDecorators(): List<NavEntryDecorator<NavKey>> = listOf(
    rememberSaveableStateHolderNavEntryDecorator(),
    rememberViewModelStoreNavEntryDecorator(),
)

private fun AnimatedContentTransitionScope<*>.slidePushTransition(): ContentTransform =
    slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Start) togetherWith
            slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.Start, targetOffset = { it / 4 })

private fun AnimatedContentTransitionScope<*>.slidePopTransition(): ContentTransform =
    slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Start, initialOffset = { -it / 4 }) togetherWith
            slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.End)

private val slideTransitionMetadata: Map<String, Any> =
    NavDisplay.transitionSpec { slidePushTransition() } +
            NavDisplay.popTransitionSpec { slidePopTransition() } +
            NavDisplay.predictivePopTransitionSpec { slidePopTransition() }

fun EntryProviderScope<NavKey>.homeEntries(
    appState: MainAppState,
    onAppClose: () -> Unit,
    onOwnAccountLogout: () -> Unit = {},
    isGuest: Boolean = false,
    onGuestRegisterLogin: () -> Unit = {},
) {
    entry<AppScreen.MainHome.MainMap> {
        MapHomeScreen(
            appState = appState,
            groupId = it.groupId,
            onClose = onAppClose,
            isGuest = isGuest,
            onGuestRegisterLogin = onGuestRegisterLogin,
        )
    }
    entry<AppScreen.MainHome.GroupDetails> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
        } else {
            GroupDetailScreen(appState = appState, groupId = it.groupId)
        }
    }
    entry<AppScreen.MainHome.InteropPanel> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
            return@entry
        }
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        InteropPanelHostScreen(
            groupId = it.groupId,
            onBack = { appState.navController.popBackStack() },
            accountEntryState = AccountEntryUiState.fromSession(sessionStore.load()),
            onAccountClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnAccount)
            },
            onAccountLogoutClick = { sessionStore.clear(); onOwnAccountLogout() },
        )
    }
    entry<AppScreen.MainHome.OwnAccount> {
        AccountAuthHostScreen(
            onBack = { appState.navController.popBackStack() },
            onAuthSuccess = { appState.navController.popBackStack() },
        )
    }
    // 自有数据页（原 UI 内嵌入口）：群组 / 位置地图 / 互通，
    // 数据走自有 ECS relay。游客只浏览地图，群组 / 互通拦截注册。
    entry<AppScreen.MainHome.OwnGroups> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
        } else {
            OwnGroupsScreen(
                onBack = { appState.navController.popBackStack() },
                onMemberClick = { deviceId, memberName ->
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnInteropMember(deviceId, memberName)
                    )
                },
                onFriendsClick = {
                    appState.navController.navigate(AppScreen.MainHome.OwnFriends)
                },
                onPeerStatusClick = {
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnInteropFeature("peer.status")
                    )
                },
            )
        }
    }
    // 好友页：搜索添加/申请/好友列表；点好友直达其互通面板。
    entry<AppScreen.MainHome.OwnFriends> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
        } else {
            FriendsScreen(
                onBack = { appState.navController.popBackStack() },
                onFriendClick = { accountId, displayTitle ->
                    appState.navController.navigate(
                        AppScreen.MainHome.OwnInteropFriend(accountId, displayTitle)
                    )
                },
            )
        }
    }
    // 社交专区（微信式四页签，与家人互通分开）：游客拦截注册。
    entry<AppScreen.MainHome.OwnSocial> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
        } else {
            SocialHubScreen(
                onBack = { appState.navController.popBackStack() },
            )
        }
    }
    entry<AppScreen.MainHome.OwnInteropFriend> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
            return@entry
        }
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        InteropPanelHostScreen(
            groupId = null,
            onBack = { appState.navController.popBackStack() },
            accountEntryState = AccountEntryUiState.fromSession(sessionStore.load()),
            onAccountClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnAccount)
            },
            onAccountLogoutClick = { sessionStore.clear(); onOwnAccountLogout() },
            initialFriendAccountId = it.accountId,
            initialMemberName = it.memberName,
            onFriendsClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnFriends)
            },
        )
    }
    entry<AppScreen.MainHome.OwnMap> {
        OwnMapScreen(
            onBack = { appState.navController.popBackStack() },
            isGuest = isGuest,
        )
    }
    entry<AppScreen.MainHome.OwnInterop> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
            return@entry
        }
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        InteropPanelHostScreen(
            groupId = null,
            onBack = { appState.navController.popBackStack() },
            accountEntryState = AccountEntryUiState.fromSession(sessionStore.load()),
            onAccountClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnAccount)
            },
            onAccountLogoutClick = { sessionStore.clear(); onOwnAccountLogout() },
            onFriendsClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnFriends)
            },
        )
    }
    // 群组页功能宫格直达：带功能参数进互通
    // 面板宿主先选成员，选完直接发起该功能请求；游客在宫格内
    // 已拦截，这里再兜底拦截注册。功能线名无效时 initialFeature
    // 为空，退回普通选成员面板，不崩溃。
    entry<AppScreen.MainHome.OwnInteropFeature> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
            return@entry
        }
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        InteropPanelHostScreen(
            groupId = null,
            onBack = { appState.navController.popBackStack() },
            accountEntryState = AccountEntryUiState.fromSession(sessionStore.load()),
            onAccountClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnAccount)
            },
            onAccountLogoutClick = { sessionStore.clear(); onOwnAccountLogout() },
            // 对方当前状态：选成员后看设备状态具体内容，
            // 并带位置（海拔/移动）；仍须对方同意。
            initialFeature = if (it.featureWireName == "peer.status") {
                InteropFeature.DEVICE_STATUS
            } else {
                InteropFeature.fromWireName(it.featureWireName)
            },
            peerStatusMode = it.featureWireName == "peer.status",
            onFriendsClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnFriends)
            },
        )
    }
    // 功能宫格「更多功能」：设置项目目录页，游客拦截注册；
    // 点目录图标在页内打开该项独立页，返回回目录页。
    // 旧返回栈带区段名时直接显示该项独立页（兼容，不定位滚动）。
    entry<AppScreen.MainHome.OwnMoreFeatures> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
        } else {
            FeatureParityScreen(
                onBack = { appState.navController.popBackStack() },
                initialSection = MoreSection.fromWireName(it.sectionWireName),
            )
        }
    }
    // 功能框下方设置项目宫格点图标：直接进该项独立设置页，
    // 不经过「更多功能」目录页；游客拦截注册（宫格内已拦，
    // 这里兜底）；返回弹出本路由回主页/群组页原处。
    // 区段名无效时 initialSection 为空，退回目录页不崩溃。
    entry<AppScreen.MainHome.OwnSettingsSection> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
        } else {
            FeatureParityScreen(
                onBack = { appState.navController.popBackStack() },
                initialSection = MoreSection.fromWireName(it.sectionWireName),
            )
        }
    }
    // 已加入群组列表点成员：直达该成员互通面板，游客拦截注册。
    entry<AppScreen.MainHome.OwnInteropMember> {
        if (isGuest) {
            GuestRegisterPromptScreen(
                onRegisterLogin = onGuestRegisterLogin,
                onBack = { appState.navController.popBackStack() },
            )
            return@entry
        }
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        InteropPanelHostScreen(
            groupId = null,
            onBack = { appState.navController.popBackStack() },
            accountEntryState = AccountEntryUiState.fromSession(sessionStore.load()),
            onAccountClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnAccount)
            },
            onAccountLogoutClick = { sessionStore.clear(); onOwnAccountLogout() },
            initialMemberDeviceId = it.deviceId,
            initialMemberName = it.memberName,
            onFriendsClick = {
                appState.navController.navigate(AppScreen.MainHome.OwnFriends)
            },
        )
    }
    entry<AppScreen.MainHome.GroupSettings> {
        GroupSettingsScreen(appState = appState, groupId = it.groupId)
    }
    entry<AppScreen.MainHome.BatteryNotificationSettings> {
        BatteryNotificationsScreen(appState = appState, groupId = it.groupId)
    }
    entry<AppScreen.MainHome.GroupCreate> {
        GroupCreateScreen(appState = appState, groupId = it.groupId)
    }
    entry<AppScreen.MainHome.GroupJoinWelcome> {
        GroupJoinWelcomeScreen(appState = appState, groupId = it.groupId)
    }
    entry<AppScreen.MainHome.GroupMemberAdd> {
        MemberInviteScreen(appState = appState, groupId = it.groupId, code = it.code, isOnboarding = it.isOnboarding)
    }
    entry<AppScreen.MainHome.SharingStart> {
        SharingStartScreen(appState = appState, groupId = it.groupId, presentationType = it.presentation)
    }
    entry<AppScreen.MainHome.PlacesList> {
        PlacesScreen(appState = appState, groupId = it.groupId, isOnboarding = it.isOnboarding)
    }
    entry<AppScreen.MainHome.PrivacyZonesList> {
        PrivacyZonesScreen(appState = appState, groupId = it.groupId, isOnboarding = it.isOnboarding)
    }
    entry<AppScreen.MainHome.PrivacyZoneCreate> {
        CreatePrivacyZoneScreen(
            appState = appState,
            groupId = it.groupId,
            zoneId = it.zoneId,
            editStep = it.editStep,
            lat = it.lat,
            lng = it.lng
        )
    }
    entry<AppScreen.MainHome.PrivacyZoneDetail> {
        PrivacyZoneDetailScreen(
            appState = appState,
            groupId = it.groupId,
            zoneId = it.zoneId
        )
    }
    entry<AppScreen.MainHome.PlaceDetail> {
        PlaceDetailScreen(appState = appState, groupId = it.groupId, placeId = it.placeId)
    }
    entry<AppScreen.MainHome.PlaceAlerts> {
        PlaceAlertsSettingsScreen(appState = appState, groupId = it.groupId, placeId = it.placeId)
    }
    entry<AppScreen.MainHome.PlaceCreate> { key ->
        CreatePlaceScreen(
            appState = appState,
            groupId = key.groupId,
            placeId = key.placeId,
            editStep = key.editStep,
            // both lat & lng have to be valid
            lat = key.lat.takeIf { key.lng != null },
            lng = key.lng.takeIf { key.lat != null }
        )
    }
    // 定版全免费：原免费套餐提示落中性空状态，零付费文案。
    entry<AppScreen.MainHome.FreePlanNoticeScreen> {
        BillingDisabledScreen(onBack = { appState.navController.popBackStack() })
    }
    entry<AppScreen.MainHome.LocationHistoryDelete> {
        LocationHistoryDeleteScreen(
            appState = appState,
            groupId = it.groupId
        )
    }
    entry<AppScreen.MainHome.PersonalSpace> {
        PersonalSpaceScreen(appState = appState)
    }
    entry<AppScreen.MainHome.PersonalSpaceSettings> {
        PersonalSpaceSettingsScreen(appState = appState)
    }
    entry<AppScreen.MainHome.PlaceSensitivity> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<PlaceSensitivityViewModel> { parametersOf(it.groupId, it.placeId) }
        )
    }
    entry<AppScreen.MainHome.PlaceImprovements> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<PlaceImprovementsViewModel> { parametersOf(it.groupId, it.placeId) }
        )
    }
    entry<AppScreen.MainHome.FalseLocations> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<FalseLocationsViewModel> { parametersOf(it.groupId, it.placeId) }
        )
    }
    entry<AppScreen.MainHome.WifiNetworks> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<WifiNetworksViewModel> { parametersOf(it.placeId) }
        )
    }
}

fun EntryProviderScope<NavKey>.settingsEntries(
    appState: MainAppState,
    onOwnAccountLogout: () -> Unit = {},
    onOwnSessionReplaced: (String?) -> Unit = {},
) {
    entry<AppScreen.Settings.SettingsRoot> {
        SettingsScreen(appState)
    }
    // 个人账户（任务 C）：自有账号信息/账号安全/修改密码页，
    // 取代上游资料页（上游账号不再决定进出，其资料为空）。
    entry<AppScreen.Settings.ProfileDetails> {
        PersonalAccountScreen(
            onBack = { appState.navController.popBackStack() },
            onLogout = onOwnAccountLogout,
            onSessionReplaced = onOwnSessionReplaced,
        )
    }
    entry<AppScreen.Settings.PersonalCodes> {
        PersonalCodeScreen(appState)
    }
    entry<AppScreen.Settings.BlockList> {
        BlocklistScreen(appState)
    }
    entry<AppScreen.Settings.UserDevices> {
        UserDevicesScreen(appState)
    }
    entry<AppScreen.Settings.ProfileDetails.EditProfile> {
        EditProfileScreen(appState)
    }
    // 上游改邮箱/改密码/游客转正（含邮箱验证）已屏蔽，统一落自有账号页。
    entry<AppScreen.Settings.ProfileDetails.ChangeEmail> {
        AccountAuthHostScreen(
            onBack = { appState.navController.popBackStack() },
            onAuthSuccess = { appState.navController.popBackStack() },
        )
    }
    // 改密码落个人账户页（任务 C，含当前密码校验与新令牌回存）。
    entry<AppScreen.Settings.ProfileDetails.ChangePassword> {
        PersonalAccountScreen(
            onBack = { appState.navController.popBackStack() },
            onLogout = onOwnAccountLogout,
            onSessionReplaced = onOwnSessionReplaced,
        )
    }
    entry<AppScreen.Settings.ProfileDetails.ConvertAccount> {
        AccountAuthHostScreen(
            onBack = { appState.navController.popBackStack() },
            onAuthSuccess = { appState.navController.popBackStack() },
        )
    }
    entry<AppScreen.Settings.Licences> {
        LicencesScreen(appState)
    }
    // 定版全免费：原授权码入口落中性空状态，零付费文案。
    entry<AppScreen.Settings.LicenceCode> {
        BillingDisabledScreen(onBack = { appState.navController.popBackStack() })
    }
    entry<AppScreen.Settings.AppStatusDebug> {
        AppStatusDebugScreen(appState)
    }
    entry<AppScreen.Settings.AppStatus> {
        AppStatusScreen(appState)
    }
    entry<AppScreen.Settings.LocationSettings> {
        LocationSettingsScreen(appState)
    }
    entry<AppScreen.Settings.GeneralInfo> {
        GeneralInfoScreen(appState)
    }
    // 设置/关于重看详细操作引导（可跳过，返回设置）。
    entry<AppScreen.Settings.WelcomeOnboarding> {
        MyLoveOnboardingScreen(
            onFinish = { appState.navController.popBackStack() },
        )
    }
    // 设置/关于重看法律告知（只看模式，不退出软件）。
    entry<AppScreen.Settings.LegalConsent> {
        LegalConsentScreen(
            reviewOnly = true,
            onConsented = { appState.navController.popBackStack() },
            onDeclineExit = { appState.navController.popBackStack() },
        )
    }
    entry<AppScreen.Settings.AppSettings> {
        AppSettingsScreen(appState)
    }
    entry<AppScreen.Settings.AppTheme> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<AppThemeViewModel>()
        )
    }
    entry<AppScreen.Settings.MeasurementSystem> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<MeasurementSystemViewModel>()
        )
    }
    entry<AppScreen.Settings.NotificationGrouping> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<NotificationsGroupingViewModel>()
        )
    }
    entry<AppScreen.Settings.MapInteractions> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<MapInteractionsViewModel>()
        )
    }
    entry<AppScreen.Settings.PlaceSearch> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<PlaceSearchSettingsViewModel>()
        )
    }
    entry<AppScreen.Settings.PersonalSpaceFeature> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<PersonalSpaceFeatureSettingsViewModel>()
        )
    }
    entry<AppScreen.Settings.NotificationSocket> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<NotificationSocketSettingsViewModel>()
        )
    }
    entry<AppScreen.Settings.MapsProvider> {
        GenericSettingsScreen(
            appState = appState,
            vm = koinViewModel<MapsProviderViewModel>()
        )
    }
}

fun EntryProviderScope<NavKey>.commonEntries(appState: MainAppState) {
    entry<AppScreen.Common.RawDataScreen> {
        RawDataScreen(appState = appState, type = it.type)
    }
    // 定版全免费（BillingFeatureSwitch 关闭）：原订阅 / 付费墙
    // 旧入口统一落中性空状态，不展示价格 / 订阅文案；付费代码
    // 保留，开关恢复时再接回入口。
    entry<AppScreen.Common.Subscriptions> {
        BillingDisabledScreen(onBack = { appState.navController.popBackStack() })
    }
    entry<AppScreen.Common.BillingPaywall> {
        BillingDisabledScreen(onBack = { appState.navController.popBackStack() })
    }
}

/**
 * 未登录导航（第十六阶段 A 组）：首屏默认自有账号页（手机号页签）。
 * 上游 Appwrite 登录/注册/邮箱验证/找回/资料设置界面全部不可达——
 * 旧路由保留定义（深链/旧状态不崩），但一律落自有账号页，
 * 不渲染上游界面、不发上游验证邮件、注册数据只进自有 ECS relay。
 *
 * 第二十二阶段：onAuthSuccess 必须真正回调门控（此前误写成
 * popBackStack，注册/登录成功后门控不刷新）；游客进入经
 * [onGuestEnter] 回调门控进主界面游客版；游客从主壳来时
 * [onAccountBack] 让账号页返回回游客主壳（null 时普通返回）。
 */
fun EntryProviderScope<NavKey>.loggedOutEntries(
    appState: MainAppState,
    onAuthSuccess: () -> Unit = {},
    onGuestEnter: () -> Unit = {},
    onAccountBack: (() -> Unit)? = null,
) {
    entry<AppScreen.LoggedOut.OwnAccount> {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    entry<AppScreen.LoggedOut.Welcome> {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    // 未登录路由同样指向法律告知页，同意后进自有账号页。
    entry<AppScreen.LoggedOut.WelcomeOnboarding> {
        LegalConsentScreen(
            onConsented = {
                appState.navController.navigate(
                    screen = AppScreen.LoggedOut.OwnAccount,
                    popUpTo = AppScreen.LoggedOut.WelcomeOnboarding::class,
                    inclusive = true
                )
            },
            onDeclineExit = { appState.navController.popBackStack() },
        )
    }
    entry<AppScreen.LoggedOut.Login> {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    entry<AppScreen.LoggedOut.ProfileSetup> {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    entry<AppScreen.LoggedOut.AccountRecovery> {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    entry<AppScreen.LoggedOut.PasswordConfirmation> {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    entry<AppScreen.LoggedOut.EmailVerification>(metadata = slideTransitionMetadata) {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    entry<AppScreen.LoggedOut.ChangeEmail>(metadata = slideTransitionMetadata) {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
    entry<AppScreen.LoggedOut.PasswordReset> {
        AccountAuthHostScreen(
            onBack = { onAccountBack?.invoke() ?: appState.navController.popBackStack() },
            onAuthSuccess = onAuthSuccess,
            onGuestEnter = onGuestEnter,
        )
    }
}

/**
 * 定版全免费的中性空状态：原订阅 / 付费墙 / 套餐提示等旧路由
 * 落到这里，明示暂未开放并可返回，不展示任何价格 / 订阅文案，
 * 也不崩溃。付费代码保留在 interop/billing 与 ui/billing，
 * 由 BillingFeatureSwitch 统一关闭。
 */
@Composable
fun BillingDisabledScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = L10n.t("该功能暂未开放"),
            style = MaterialTheme.typography.h6,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = L10n.t("原订阅入口暂未开放；完整功能开通在互通面板下方小卡。"),
            style = MaterialTheme.typography.body2,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onBack) { Text(L10n.t("返回")) }
    }
}

/**
 * 游客拦截页：游客在原 UI 浏览地图，点群组 / 互通等需账号功能
 * 落到这里，引导注册 / 登录（回自有账号页，游客标记保留，
 * 账号页返回仍回游客原 UI），或返回继续浏览。不创建账号、
 * 不上传任何信息。
 */
@Composable
fun GuestRegisterPromptScreen(
    onRegisterLogin: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = L10n.t("注册后就能使用"),
            style = MaterialTheme.typography.h6,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = L10n.t("群组和互通需要先注册或登录，地图可以继续浏览。"),
            style = MaterialTheme.typography.body2,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRegisterLogin) { Text(L10n.t("去注册 / 登录")) }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onBack) { Text(L10n.t("先看看地图")) }
    }
}

/**
 * 自有主壳导航宿主（第二十四阶段）：游客与「自有会话有效但上游
 * 数据层未就绪」的已登录用户走这里，独立 NavDisplay 回退栈，
 * 起点 [AppScreen.MainHome.OwnShell]。
 *
 * 三卡真实落点：群组 → OwnGroups、位置共享 → OwnMap（游客直达
 * 浏览）、互通 → OwnInterop（自有群组成员）。游客点群组/互通在
 * 主壳内先弹注册/登录提示（不进路由），提示里「去注册/登录」
 * 经 [onRegisterLoginClick] 回账号页；登录用户三卡直达。
 * 互通面板账号卡 → OwnAccount 路由；退出登录经
 * [onOwnAccountLogout] 清会话回门控，退出游客经 [onExitGuestMode]。
 */
@Composable
fun OwnShellNavHost(
    scaffoldState: ScaffoldState,
    maskedIdentifier: String,
    isGuest: Boolean,
    onLogout: () -> Unit,
    onRegisterLoginClick: () -> Unit = {},
    onExitGuestMode: () -> Unit = {},
    onOwnAccountLogout: () -> Unit = {},
) {
    val appState = rememberAppState(
        startScreen = AppScreen.MainHome.OwnShell,
        scaffoldState = scaffoldState,
    )
    NavDisplay(
        backStack = appState.navController.backStack,
        onBack = { appState.navController.popBackStack() },
        entryDecorators = rememberAppEntryDecorators(),
        transitionSpec = { slidePushTransition() },
        popTransitionSpec = { slidePopTransition() },
        predictivePopTransitionSpec = { slidePopTransition() },
        entryProvider = entryProvider {
            entry<AppScreen.MainHome.OwnShell> {
                OwnMainShellScreen(
                    maskedIdentifier = maskedIdentifier,
                    onLogout = onLogout,
                    isGuest = isGuest,
                    onRegisterLoginClick = onRegisterLoginClick,
                    onExitGuestMode = onExitGuestMode,
                    onGroupsClick = {
                        appState.navController.navigate(AppScreen.MainHome.OwnGroups)
                    },
                    onMapClick = {
                        appState.navController.navigate(AppScreen.MainHome.OwnMap)
                    },
                    onInteropClick = {
                        appState.navController.navigate(AppScreen.MainHome.OwnInterop)
                    },
                    onOnboardingClick = {
                        appState.navController.navigate(AppScreen.MainHome.OwnOnboarding)
                    },
                    onSocialClick = {
                        appState.navController.navigate(AppScreen.MainHome.OwnSocial)
                    },
                )
            }
            entry<AppScreen.MainHome.OwnOnboarding> {
                LegalConsentScreen(
                    reviewOnly = true,
                    onConsented = { appState.navController.popBackStack() },
                    onDeclineExit = { appState.navController.popBackStack() },
                )
            }
            entry<AppScreen.MainHome.OwnGroups> {
                OwnGroupsScreen(
                    onBack = { appState.navController.popBackStack() },
                    onMemberClick = { deviceId, memberName ->
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnInteropMember(deviceId, memberName)
                        )
                    },
                    onFriendsClick = {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnFriends
                        )
                    },
                    onPeerStatusClick = {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnInteropFeature("peer.status")
                        )
                    },
                )
            }
            entry<AppScreen.MainHome.OwnFriends> {
                if (isGuest) {
                    GuestRegisterPromptScreen(
                        onRegisterLogin = onRegisterLoginClick,
                        onBack = { appState.navController.popBackStack() },
                    )
                } else {
                    FriendsScreen(
                        onBack = { appState.navController.popBackStack() },
                        onFriendClick = { accountId, displayTitle ->
                            appState.navController.navigate(
                                AppScreen.MainHome.OwnInteropFriend(
                                    accountId, displayTitle,
                                )
                            )
                        },
                    )
                }
            }
            entry<AppScreen.MainHome.OwnInteropFriend> {
                if (isGuest) {
                    GuestRegisterPromptScreen(
                        onRegisterLogin = onRegisterLoginClick,
                        onBack = { appState.navController.popBackStack() },
                    )
                    return@entry
                }
                val context = LocalContext.current
                val sessionStore = remember(context) {
                    AccountSessionStore(context.applicationContext)
                }
                InteropPanelHostScreen(
                    groupId = null,
                    onBack = { appState.navController.popBackStack() },
                    accountEntryState = AccountEntryUiState.fromSession(
                        sessionStore.load(),
                    ),
                    onAccountClick = {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnAccount
                        )
                    },
                    onAccountLogoutClick = {
                        sessionStore.clear()
                        onOwnAccountLogout()
                    },
                    initialFriendAccountId = it.accountId,
                    initialMemberName = it.memberName,
                    onFriendsClick = {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnFriends
                        )
                    },
                )
            }
            entry<AppScreen.MainHome.OwnInteropMember> {
                if (isGuest) {
                    GuestRegisterPromptScreen(
                        onRegisterLogin = onRegisterLoginClick,
                        onBack = { appState.navController.popBackStack() },
                    )
                    return@entry
                }
                val context = LocalContext.current
                val sessionStore = remember(context) {
                    AccountSessionStore(context.applicationContext)
                }
                InteropPanelHostScreen(
                    groupId = null,
                    onBack = { appState.navController.popBackStack() },
                    accountEntryState = AccountEntryUiState.fromSession(
                        sessionStore.load(),
                    ),
                    onAccountClick = {
                        appState.navController.navigate(AppScreen.MainHome.OwnAccount)
                    },
                    onAccountLogoutClick = {
                        sessionStore.clear()
                        onOwnAccountLogout()
                    },
                    initialMemberDeviceId = it.deviceId,
                    initialMemberName = it.memberName,
                    onFriendsClick = {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnFriends
                        )
                    },
                )
            }
            entry<AppScreen.MainHome.OwnMap> {
                OwnMapScreen(
                    onBack = { appState.navController.popBackStack() },
                    isGuest = isGuest,
                )
            }
            entry<AppScreen.MainHome.OwnInterop> {
                val context = LocalContext.current
                val sessionStore = remember(context) {
                    AccountSessionStore(context.applicationContext)
                }
                InteropPanelHostScreen(
                    groupId = null,
                    onBack = { appState.navController.popBackStack() },
                    accountEntryState = AccountEntryUiState.fromSession(
                        sessionStore.load(),
                    ),
                    onAccountClick = {
                        appState.navController.navigate(AppScreen.MainHome.OwnAccount)
                    },
                    onAccountLogoutClick = {
                        sessionStore.clear()
                        onOwnAccountLogout()
                    },
                    onFriendsClick = {
                        appState.navController.navigate(
                            AppScreen.MainHome.OwnFriends
                        )
                    },
                )
            }
            entry<AppScreen.MainHome.OwnSocial> {
                if (isGuest) {
                    GuestRegisterPromptScreen(
                        onRegisterLogin = onRegisterLoginClick,
                        onBack = { appState.navController.popBackStack() },
                    )
                } else {
                    SocialHubScreen(
                        onBack = { appState.navController.popBackStack() },
                    )
                }
            }
            entry<AppScreen.MainHome.OwnAccount> {
                AccountAuthHostScreen(
                    onBack = { appState.navController.popBackStack() },
                    onAuthSuccess = { appState.navController.popBackStack() },
                )
            }
        },
    )
}
