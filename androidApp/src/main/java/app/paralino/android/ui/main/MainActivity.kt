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
import app.paralino.android.interop.ui.account.OwnMainShellScreen
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.android.ui.navigation.MainNavHost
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

        // 主门控（第十七阶段）：只看自有会话。自有会话有效即进主界面，
        // 无会话/已过期进自有账号页；上游账号状态不再决定进出。
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        var ownSession by remember(sessionStore) {
            mutableStateOf<AccountSession?>(sessionStore.load())
        }
        // 会话运行中过期：每分钟复查，过期即清会话回账号页。
        LaunchedEffect(sessionStore) {
            while (true) {
                delay(60_000)
                ownSession = sessionStore.load()
            }
        }
        val onOwnAuthSuccess: () -> Unit = { ownSession = sessionStore.load() }
        val onOwnLogout: () -> Unit = {
            sessionStore.clear()
            ownSession = null
        }

        val session = ownSession
        if (session == null) {
            AppStartScreen(
                scaffoldState = scaffoldState,
                start = AppScreen.LoggedOut.OwnAccount,
                pendingDeeplink = null,
                onDeeplinkComplete = { vm.setDeeplink(null) },
                onAuthSuccess = onOwnAuthSuccess,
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
                // 上游数据层未就绪：中文空状态主壳，不崩溃、不跳上游登录。
                OwnMainShellScreen(
                    maskedIdentifier = session.maskedIdentifier,
                    onLogout = onOwnLogout,
                )
            }
        }

        when (uiState.userState) {
            is Resource.Ready -> {
                uiState.appUpdateDialog?.let { dialog ->
                    dialog.Show {
                        vm.onEvent(MainActivityUiEvent.DialogAction(AlertDialogAction(dialog, it)))
                    }
                }
            }
            else -> {}
        }

        when (val finalState = uiState.appUpdateStatus) {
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

        if (uiState.dataRefreshBlockingLoadingShown) {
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
                entryProvider = entryProvider { loggedOutEntries(appState, onAuthSuccess) }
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