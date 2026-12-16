package app.paralino.android.ui.main

import app.paralino.android.utils.L10n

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
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import androidx.compose.material.ScaffoldState
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.paralino.android.app_rating.AppRatingPresenter
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountClient
import app.paralino.android.interop.account.AccountProfileResult
import app.paralino.android.interop.account.AccountSession
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.account.GuestModeStore
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.legal.LegalConsentStore
import app.paralino.android.interop.onboarding.OnboardingSeenStore
import app.paralino.android.interop.ui.InteropSessionHost
import app.paralino.android.interop.ui.legal.LegalConsentScreen
import app.paralino.android.interop.ui.onboarding.MyLoveOnboardingScreen
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.android.ui.settings.FontScaleStore
import app.paralino.android.ui.settings.ShortcutRequestStore
import app.paralino.android.ui.theme.AppBackgroundLayer
import app.paralino.android.ui.navigation.MainNavHost
import app.paralino.android.ui.navigation.loggedOutEntries
import app.paralino.android.ui.navigation.rememberAppEntryDecorators
import app.paralino.core.resources.moko.*
import app.paralino.core.app_update.AppUpdateStatus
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
        // 桌面快捷方式（任务 G 第 11 条）：只记目标，登录/告知
        // 门控通过后在 MainAppScreen 跳转，SOS 不直接发送。
        ShortcutRequestStore.postFromIntent(intent)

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
        ShortcutRequestStore.postFromIntent(intent)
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
    // 字体大小（任务 G 第 7 条）：设置里选的倍率叠加系统字体
    // 缩放，全应用 sp 文字即时生效；标准档 1.0 与改版前一致。
    val rootContext = LocalContext.current
    FontScaleStore.init(rootContext)
    val fontOption by FontScaleStore.optionFlow.collectAsState()
    val baseDensity = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * fontOption.scale,
        ),
    ) {
    AppTheme {
        // 背景层：默认白玉嫩粉渐变，或设置里选的相册图+遮罩，
        // 整体不透明，垫在最下层。主题 background 不透明、
        // 卡片白玉洁白毛玻璃近不透明，压在地图上不透地图重合。
        AppBackgroundLayer()
        val scaffoldState = rememberScaffoldState()
        val uiScope = rememberCoroutineScope()

        MessageDispatcherEffect(vm, remember(scaffoldState, uiScope) { CoreUiState(scaffoldState, uiScope) })

        val uiState by vm.uiState.collectAsState()

        // 主门控（第十七阶段 + 第二十二阶段游客）：自有会话或游客标记
        // 任一有效即进主界面；都无/会话过期进自有账号页；上游账号
        // 状态不再决定进出。游客进原 UI 浏览地图，
        // 绑定/邀请/付费/互通拦截到注册/登录，不创建账号不上传信息。
        val context = LocalContext.current
        val sessionStore = remember(context) {
            AccountSessionStore(context.applicationContext)
        }
        val guestModeStore = remember(context) {
            GuestModeStore(context.applicationContext)
        }
        // 法律告知同意门控：未同意当前版本先展示法律告知页，
        // 必须勾选点同意才能进软件；不同意/返回直接退出。
        // 同意记录版本化落盘，版本更新后重新展示重新同意。
        // 同意后首次展示详细操作引导，可跳过，设置可重看。
        val legalConsentStore = remember(context) {
            LegalConsentStore(context.applicationContext)
        }
        var showLegalConsent by remember(legalConsentStore) {
            mutableStateOf(!legalConsentStore.hasConsentedCurrentVersion())
        }
        val onboardingSeenStore = remember(context) {
            OnboardingSeenStore(context.applicationContext)
        }
        var showOnboarding by remember(onboardingSeenStore) {
            mutableStateOf(!onboardingSeenStore.hasSeen())
        }
        var ownSession by remember(sessionStore) {
            // 冷启动判定（任务 D）：勾选「记住账号」（含旧版本
            // 会话）覆盖安装/重启后自动登录；未勾选的会话在此
            // 清除回登录页。运行中每分钟复查仍用 load()。
            mutableStateOf<AccountSession?>(sessionStore.loadForColdStart())
        }
        var isGuest by remember(guestModeStore) {
            mutableStateOf(guestModeStore.isGuest())
        }
        // 游客在原 UI 点「注册/登录」：临时回账号页，游客标记保留，
        // 账号页返回即回游客原 UI；注册/登录成功清除游客标记。
        var guestWantsAuth by remember { mutableStateOf(false) }
        // 单设备顶掉提示（任务 C）：非空时弹窗明示已在其他
        // 设备登录，确认后留在登录页重新登录。
        var sessionReplacedMessage by remember {
            mutableStateOf<String?>(null)
        }
        // 被顶掉处理：只清被顶的那份会话（期间若已重新登录
        // 保存了新会话，不误清新登录），回登录页并弹窗提示。
        val onOwnSessionReplaced: (String?) -> Unit = { kickedToken ->
            val stored = sessionStore.load()
            if (kickedToken == null || stored?.token == kickedToken) {
                sessionStore.clear()
                guestModeStore.clear()
                isGuest = false
                guestWantsAuth = false
                ownSession = null
                sessionReplacedMessage =
                    AccountClient.SESSION_REPLACED_MESSAGE
            }
        }
        // 会话运行中复查：启动即查、之后每分钟查一次。过期清
        // 会话回账号页；向服务器校验单设备会话，被其他设备
        // 登录顶掉则提示并回登录页。网络失败不踢下线。
        LaunchedEffect(sessionStore) {
            while (true) {
                val current = sessionStore.load()
                ownSession = current
                // 429 冷却期跳过本轮复查：每分钟一查本身不密，
                // 但限速期再打只会续命；跳过不踢下线（与网络
                // 失败同口径），下轮再查单设备顶掉。
                if (current != null && ServerConfig.isConfigured &&
                    BillingHttp.rateLimitWaitMs() <= 0L
                ) {
                    val client = ServerConfig.accountClient(
                        sessionStore.authTokenProvider(),
                    )
                    if (client.fetchProfile(current)
                        is AccountProfileResult.SessionReplaced
                    ) {
                        onOwnSessionReplaced(current.token)
                    }
                }
                delay(60_000)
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
        // 方向定版（第二十七阶段 E）：自有账号门控保留，门控后
        // 一律落原软件完整 UI（MainAppScreen：地图主页 / 群组 /
        // 设置），不再用自制主壳替代原 UI，上游账号状态不再决定
        // 落点。游客进原 UI 浏览地图，群组 / 互通等需账号功能在
        // 导航层拦截弹注册 / 登录提示；数据走自有 ECS relay
        // （群组选择器喂自有群组，见 GroupPickerScreen），原 UI
        // 未接通的数据页明示空状态、不崩溃。
        if (showLegalConsent) {
            LegalConsentScreen(
                onConsented = { showLegalConsent = false },
                onDeclineExit = onAppClose,
            )
        } else if (showOnboarding) {
            MyLoveOnboardingScreen(
                onFinish = { showOnboarding = false },
            )
        } else if (session == null && !(isGuest && !guestWantsAuth)) {
            AppStartScreen(
                scaffoldState = scaffoldState,
                start = AppScreen.LoggedOut.OwnAccount,
                pendingDeeplink = null,
                onDeeplinkComplete = { vm.setDeeplink(null) },
                onAuthSuccess = onOwnAuthSuccess,
                onGuestEnter = onGuestEnter,
                // 游客从原 UI 来注册/登录时，账号页返回回游客原 UI。
                onAccountBack = if (isGuest) {
                    { guestWantsAuth = false }
                } else {
                    null
                },
            )
        } else {
            MainAppScreen(
                scaffoldState = scaffoldState,
                pendingDeeplink = uiState.pendingDeeplinkType,
                onAppClose = onAppClose,
                onDeeplinkComplete = { vm.setDeeplink(null) },
                onOwnAccountLogout = onOwnLogout,
                isGuest = session == null,
                onGuestRegisterLogin = { guestWantsAuth = true },
                onOwnSessionReplaced = onOwnSessionReplaced,
            )
        }

        // 互通全局宿主（第 3 项）：已登录时覆盖主壳/面板/任意前台界面，
        // 对方发起请求即弹同意/拒绝，共享中常驻条与系统授权都在此承接；
        // 游客/未登录不启动，不拉命令。
        InteropSessionHost(
            loggedIn = session != null && !showLegalConsent && !showOnboarding,
        )

        // 单设备顶掉弹窗（任务 C）：已回登录页，弹窗明示原因，
        // 点「知道了」留在登录页重新登录（重新登录会顶掉对方）。
        sessionReplacedMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { sessionReplacedMessage = null },
                title = { Text(L10n.t("已在其他设备登录")) },
                text = { Text(message) },
                confirmButton = {
                    TextButton(
                        onClick = { sessionReplacedMessage = null },
                    ) { Text(L10n.t("知道了")) }
                },
            )
        }

        // 法律告知/引导页展示期间不叠更新/加载弹窗，完成后恢复。
        if (!showLegalConsent && !showOnboarding) when (uiState.userState) {
            is Resource.Ready -> {
                uiState.appUpdateDialog?.let { dialog ->
                    dialog.Show {
                        vm.onEvent(MainActivityUiEvent.DialogAction(AlertDialogAction(dialog, it)))
                    }
                }
            }
            else -> {}
        }

        if (!showLegalConsent && !showOnboarding) when (val finalState = uiState.appUpdateStatus) {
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

        if (!showLegalConsent && !showOnboarding && uiState.dataRefreshBlockingLoadingShown) {
            LoadingDialog(
                text = stringResource(MR.strings.login_step_generic_loading),
                progress = null
            )
        }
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
            // 根 Scaffold 透明只为透出其下不透明背景层（白玉底/
            // 背景图+遮罩）；各页面/抽屉/弹窗底不透明，不透地图。
            backgroundColor = Color.Transparent,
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
    isGuest: Boolean = false,
    onGuestRegisterLogin: () -> Unit = {},
    onOwnSessionReplaced: (String?) -> Unit = {},
) {
    val appState = rememberAppState(startScreen = AppScreen.MainHome.MainMap(), scaffoldState = scaffoldState)
    // 桌面快捷方式跳转（任务 G 第 11 条）：SOS 只进「安全与轨迹」
    // 页（页内二次确认才发送），好友进好友页；游客由目标页原
    // 拦截弹注册/登录。消费后清空，旋转/重组不重复跳转。
    val shortcutTarget by ShortcutRequestStore.pendingTarget.collectAsState()
    LaunchedEffect(shortcutTarget) {
        when (ShortcutRequestStore.consume()) {
            ShortcutRequestStore.TARGET_SOS ->
                appState.navController.navigate(
                    AppScreen.MainHome.OwnSettingsSection("SAFETY"),
                )
            ShortcutRequestStore.TARGET_FRIENDS ->
                appState.navController.navigate(AppScreen.MainHome.OwnFriends)
        }
    }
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
                // 定版全免费：付费深链直接消费，不进任何付费页。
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
            // 根 Scaffold 透明只为透出其下不透明背景层（白玉底/
            // 背景图+遮罩）；各页面/抽屉/弹窗底不透明，不透地图。
            backgroundColor = Color.Transparent,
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
                isGuest = isGuest,
                onGuestRegisterLogin = onGuestRegisterLogin,
                onOwnSessionReplaced = onOwnSessionReplaced,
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