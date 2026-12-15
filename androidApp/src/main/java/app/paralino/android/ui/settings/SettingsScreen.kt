package app.paralino.android.ui.settings

import android.annotation.SuppressLint
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.unit.dp
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import androidx.compose.material.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.ui.InteropEntryCard
import app.paralino.android.interop.ui.account.PersonalAccountSettingsCard
import app.paralino.android.interop.ui.account.PersonalAuthorizationInfoCard
import app.paralino.android.notification.rememberNotificationsPermissionHandler
import app.paralino.android.ui.main.MainAppState
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.android.utils.extensions.share
import app.paralino.core.resources.moko.*
import app.paralino.core.presentation.settings.SettingsViewModel
import app.paralino.core.ui.components.DefaultToolbar
import app.paralino.core.ui.components.ToolbarButtons
import app.paralino.core.ui.settings.SettingsScreenCore
import app.paralino.core.ui.theme.AppTheme
import dev.icerock.moko.resources.compose.stringResource
import org.koin.androidx.compose.koinViewModel

@SuppressLint("UnusedMaterialScaffoldPaddingParameter")
@Composable
fun SettingsScreen(
    appState: MainAppState,
    vm: SettingsViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val notificationPermissionHandler = rememberNotificationsPermissionHandler(
        appState = appState,
        messageDispatcher = vm.messageDispatcher,
        notificationStatusProvider = vm.deviceApiProvider.notificationStatusProvider
    )

    Scaffold(
        modifier = Modifier
            .background(MaterialTheme.colors.background)
            .safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.title_settings),
                navigationIcon = { ToolbarButtons.Close { appState.navController.popBackStack() } }
            )
        },
        // 互通入口嵌入原设置页底部（定版）：进自有互通面板选
        // 成员，账号 / 退出登录也在面板账号卡；游客被导航层
        // 拦截注册。原设置列表本身保持不变。
        bottomBar = {
            InteropEntryCard(
                onClick = {
                    appState.navController.navigate(AppScreen.MainHome.OwnInterop)
                }
            )
        }
    ) {
        // 个人账户（任务 C）：设置根页顶部卡显示当前账号，
        // 已登录进个人账户页（账号信息/账号安全/修改密码），
        // 未登录进自有账号登录页。原设置列表在其下保持不变。
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        Column(modifier = Modifier.fillMaxSize()) {
            // 个人账户在上、个人授权信息紧随其下（对方操作
            // 本机审计可查），原设置列表再在其下保持不变。
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 20.dp),
            ) {
                PersonalAccountSettingsCard(
                    onClick = {
                        if (sessionStore.load() != null) {
                            appState.navController.navigate(
                                AppScreen.Settings.ProfileDetails
                            )
                        } else {
                            appState.navController.navigate(
                                AppScreen.MainHome.OwnAccount
                            )
                        }
                    }
                )
                Box(modifier = Modifier.padding(top = 12.dp)) {
                    PersonalAuthorizationInfoCard()
                }
            }
            Box(modifier = Modifier.weight(1f)) {
        SettingsScreenCore(
            appState = appState,
            viewModel = vm,
            onShareApp = { context.share(it) },
            openProfileDetails = {
                appState.navController.navigate(AppScreen.Settings.ProfileDetails)
            },
            // 个人码改道自有群组页（邀请码走自有 relay）。
            openPersonalCodes = {
                appState.navController.navigate(AppScreen.MainHome.OwnGroups)
            },
            openBlockList = {
                appState.navController.navigate(AppScreen.Settings.BlockList)
            },
            openGeneralInfo = {
                appState.navController.navigate(AppScreen.Settings.GeneralInfo)
            },
            openStatus = {
                appState.navController.navigate(AppScreen.Settings.AppStatus)
            },
            openAppSettings = {
                appState.navController.navigate(AppScreen.Settings.AppSettings)
            },
            openLocationSettings = {
                appState.navController.navigate(AppScreen.Settings.LocationSettings)
            },
            askNotificationPermission = {
                notificationPermissionHandler.askNotificationPermission()
            },
            onShareCode = {
                context.share(it)
            }
        )
            }
        }
    }
}

@Preview(widthDp = 320, heightDp = 600)
@Preview(widthDp = 320, heightDp = 500, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun MainPreview() {
    AppTheme {
        Surface {
        }
    }
}