package app.paralino.android.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import androidx.compose.material.ScaffoldState
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.paralino.android.app_rating.AppRatingPresenter
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import app.paralino.android.interop.account.AccountSession
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.account.GuestModeStore
import app.paralino.android.interop.onboarding.OnboardingSeenStore
import app.paralino.android.interop.ui.InteropSessionHost
import app.paralino.android.interop.ui.onboarding.MyLoveOnboardingScreen
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.android.ui.navigation.MainNavHost
import app.paralino.android.ui.navigation.OwnShellNavHost
import app.paralino.android.ui.navigation.loggedOutEntries
import app.paralino.android.ui.navigation.rememberAppEntryDecorators
import app.paralino.core.resources.moko.*
import app.paralino.core.app_update.AppUpdateStatus
import app.paralino.core.domain.user.AppAccountState
import app.paralino.core.logg
import app.paralino.core.models.Resource
import app.paralino.core.presentation.main.MainActivityUiEvent
import app.paralino.core.presentation.main.MainViewModel
import app.paralino.core.ui.CoreUiState
import app.paralino.core.ui.components.AppSnackbar
import app.paralino.core.ui.components.MessageDispatcherEffect
import app.paralino.core.presentation.common.AlertDialogAction
import app.paralino.core.ui.components.dialogs.LoadingDialog
import app.paralino.core.ui.components.dialogs.Show
import app.paralino.core.utils.DeeplinkType
import app.paralino.core.presentation.billing.BillingScreenSourceType
import app.paralino.core.ui.theme.AppTheme
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : AppCompatActivity() {

    private val vm: MainViewModel by viewModel()
    private val appRatingPresenter: AppRatingPresenter by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            RootApp(
                vm = vm,
                onAppClose = { finishAffinity() }
            )
        }
        handleExtraDeeplink(intent?.data)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appRatingPresenter.ratingEvent.collectLatest {
                    if (it != null) {
                        appRatingPresenter.triggerAppRatingDialog(this@MainActivity)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleExtraDeeplink(intent.data)
    }

    private fun handleExtraDeeplink(deeplinkUri: Uri?) {
        vm.setDeeplink(DeeplinkType.parse(deeplinkUri?.toString()))
    }
}

@Composable
fun RootApp(
    vm: MainViewModel,
    onAppClose: () -> Unit
) {
    AppTheme {
        val scaffoldState = rememberScaffoldState()
        val uiScope = rememberCoroutineScope()

        MessageDispatcherEffect(vm, remember(scaffoldState, uiScope) { CoreUiState(scaffoldState, uiScope) })

        val uiState by vm.uiState.collectAsState()

        // 主门控（第十七阶段 + 第二十二阶段游客）：自有会话或游客标记
        // 任一有效即进主界面；都无/会话过期进自有账号页；上游账号
        // 状态不再决定进出。游客只进主壳游客版（浏览地图与功能），
        // 绑定/邀请/付费/互通拦截到注册/登录，不创建账号不上传信息。
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        val guestModeStore = remember(context) {
            GuestModeStore(context.applicationContext)
        }
        // 首次打开功能说明（第二十五阶段）：未看过先展示 My Love
        // 说明页（可跳过），看完/跳过写入已看标记后进原门控；
        // 看过不再自动展示。游客与登录用户同一标记、都可看，
        // 重看入口在主壳「功能说明」与设置/关于。
        val onboardingSeenStore = remember(context) {
            OnboardingSeenStore(context.applicationContext)
        }
        var showOnboarding by remember(onboardingSeenStore) {
            mutableStateOf(!onboardingSeenStore.hasSeen())
        }
        var ownSession by remember(sessionStore) {
            mutableStateOf<AccountSession?>(sessionStore.load())
        }
        var isGuest by remember(guestModeStore) {
            mutableStateOf(guestModeStore.isGuest())
        }
        // 游客从主壳点「注册/登录」：临时回账号页，游客标记保留，
        // 账号页返回即回游客主壳；注册/登录成功清除游客标记。
        var guestWantsAuth by remember { mutableStateOf(false) }
        // 会话运行中过期：每分钟复查，过期即清会话回账号页。
        LaunchedEffect(sessionStore) {
            while (true) {
                delay(60_000)
                ownSession = sessionStore.load()
            }
        }
        val onOwnAuthSuccess: () -> Unit = {
            // 注册/登录成功清除游客标记，进已登录主界面。
            guestModeStore.clear()
            isGuest = false
            guestWantsAuth = false
            ownSession = sessionStore.load()
        }
        val onGuestEnter: () -> Unit = {
            guestModeStore.setGuest()
            isGuest = true
            guestWantsAuth = false
        }
        val onExitGuestMode: () -> Unit = {
            guestModeStore.clear()
            isGuest = false
            guestWantsAuth = false
        }
        val onOwnLogout: () -> Unit = {
            sessionStore.clear()
            guestModeStore.clear()
            isGuest = false
            guestWantsAuth = false
            ownSession = null
        }

        val session = ownSession
        if (showOnboarding) {
            MyLoveOnboardingScreen(
                onFinish = { showOnboarding = false },
            )
        } else if (session == null && isGuest && !guestWantsAuth) {
            // 游客主界面（第二十四阶段三卡落点）：群组/互通点击拦截
            // 弹注册/登录提示，位置共享直达真实高德地图浏览。
            OwnShellNavHost(
                scaffoldState = scaffoldState,
                maskedIdentifier = "",
                isGuest = true,
                onLogout = onExitGuestMode,
                onRegisterLoginClick = { guestWantsAuth = true },
                onExitGuestMode = onExitGuestMode,
                onOwnAccountLogout = onOwnLogout,
            )
        } else if (session == null) {
            AppStartScreen(
                scaffoldState = scaffoldState,
                start = AppScreen.LoggedOut.OwnAccount,
                pendingDeeplink = null,
                onDeeplinkComplete = { vm.setDeeplink(null) },
                onAuthSuccess = onOwnAuthSuccess,
                onGuestEnter = onGuestEnter,
                // 游客从主壳来注册/登录时，账号页返回回游客主壳。
                onAccountBack = if (isGuest) {
                    { guestWantsAuth = false }
                } else {
                    null
                },
            )
        } else {
            val upstreamReady = (uiState.userState as? Resource.Ready)
                ?.data is AppAccountState.USER_READY
            if (upstreamReady) {
                MainAppScreen(
                    scaffoldState = scaffoldState,
                    pendingDeeplink = uiState.pendingDeeplinkType,
                    onAppClose = onAppClose,
                    onDeeplinkComplete = { vm.setDeeplink(null) },
                    onOwnAccountLogout = onOwnLogout,
                )
            } else {
                // 上游数据层未就绪：自有主壳三卡直达群组/高德地图/
                // 互通（自有服务器），不崩溃、不跳上游登录。
                OwnShellNavHost(
                    scaffoldState = scaffoldState,
                    maskedIdentifier = session.maskedIdentifier,
                    isGuest = false,
                    onLogout = onOwnLogout,
                    onOwnAccountLogout = onOwnLogout,
                )
            }
        }

        // 互通全局宿主（第 3 项）：已登录时覆盖主壳/面板/任意前台界面，
        // 对方发起请求即弹同意/拒绝，共享中常驻条与系统授权都在此承接；
        // 游客/未登录不启动，不拉命令。
        InteropSessionHost(loggedIn = session != null && !showOnboarding)

        // 说明页展示期间不叠更新/加载弹窗，看完进原门控后再恢复。
        if (!showOnboarding) when (uiState.userState) {
            is Resource.Ready -> {
                uiState.appUpdateDialog?.let { dialog ->
                    dialog.Show {
                        vm.onEvent(MainActivityUiEvent.DialogAction(AlertDialogAction(dialog, it)))
                    }
                }
            }
            else -> {}
        }

        if (!showOnboarding) when (val finalState = uiState.appUpdateStatus) {
            AppUpdateStatus.Idle -> {}
            is AppUpdateStatus.Downloading -> {
                LoadingDialog(
                    text = listOfNotNull("Downloading...", finalState.mb).joinToString(separator = "\n"),
                    progress = finalState.progress,
                    isCircular = false
                )
            }

            AppUpdateStatus.Installing -> {
                LoadingDialog(text = "Installing...")
            }
        }

        if (!showOnboarding && uiState.dataRefreshBlockingLoadingShown) {
            LoadingDialog(
                text = stringResource(MR.strings.login_step_generic_loading),
                progress = null
            )
        }
    }
}

@Composable
fun AppStartScreen(
    scaffoldState: ScaffoldState,
    start: AppScreen,
    pendingDeeplink: DeeplinkType?,
    onDeeplinkComplete: () -> Unit,
    onAuthSuccess: () -> Unit = {},
    onGuestEnter: () -> Unit = {},
    onAccountBack: (() -> Unit)? = null,
) {
    // new back stack when start screen changes
    val appState = key(start) { rememberAppState(startScreen = start, scaffoldState = scaffoldState) }
    LaunchedEffect(pendingDeeplink) {
        delay(500)
        when (pendingDeeplink) {
            // 上游密码重置深链已屏蔽：不进上游流程，留在自有账号页。
            is DeeplinkType.PasswordReset -> onDeeplinkComplete()
            else -> {}
        }
    }
    RootAppScreen(appState) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            scaffoldState = appState.scaffoldState,
            snackbarHost = {
                AppSnackbar(
                    drawingPaddingValues = WindowInsets.navigationBars.asPaddingValues(),
                    snackbarHostState = it
                )
            }
        ) { innerPadding ->
            NavDisplay(
                modifier = Modifier.padding(innerPadding),
                backStack = appState.navController.backStack,
                onBack = { appState.navController.popBackStack() },
                entryDecorators = rememberAppEntryDecorators(),
                entryProvider = entryProvider {
                    loggedOutEntries(appState, onAuthSuccess, onGuestEnter, onAccountBack)
                }
            )
        }
    }
}

@Composable
fun MainAppScreen(
    scaffoldState: ScaffoldState,
    pendingDeeplink: DeeplinkType?,
    onDeeplinkComplete: () -> Unit,
    onAppClose: () -> Unit,
    onOwnAccountLogout: () -> Unit = {},
) {
    val appState = rememberAppState(startScreen = AppScreen.MainHome.MainMap(), scaffoldState = scaffoldState)
    LaunchedEffect(pendingDeeplink) {
        delay(500)
        when (pendingDeeplink) {
            is DeeplinkType.ParalinoID -> {
                appState.navController.navigate(
                    AppScreen.MainHome.GroupMemberAdd(
                        groupId = null,
                        code = pendingDeeplink.paralinoID,
                        isOnboarding = false
                    )
                )
                onDeeplinkComplete()
            }

            is DeeplinkType.PaywallScreen -> {
                logg.w("billing", "Open billing deeplink -> type: ${pendingDeeplink.type} - action: ${pendingDeeplink.action}")
                appState.navController.navigate(
                    AppScreen.Common.BillingPaywall(
                        groupId = null,
                        type = BillingScreenSourceType.NORMAL
                    )
                )
                onDeeplinkComplete()
            }

            is DeeplinkType.PushNotificationServiceScreen -> {
                appState.navController.navigate(
                    AppScreen.Settings.NotificationSocket
                )
                onDeeplinkComplete()
            }

            else -> {}
        }
    }
    RootAppScreen(appState) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            scaffoldState = appState.scaffoldState,
            snackbarHost = {
                AppSnackbar(
                    drawingPaddingValues = WindowInsets.navigationBars.asPaddingValues(),
                    snackbarHostState = it
                )
            }
        ) { innerPadding ->
            MainNavHost(
                modifier = Modifier.padding(innerPadding),
                appState = appState,
                onAppClose = onAppClose,
                onOwnAccountLogout = onOwnAccountLogout,
            )
        }
    }
}

@Composable
fun RootAppScreen(
    appState: MainAppState,
    content: @Composable () -> Unit,
) {
    content()
}