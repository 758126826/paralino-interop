package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.apps.AppDisplayNames
import app.paralino.android.interop.billing.PaidFeatureConfig
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.session.OutgoingSessionUi
import app.paralino.android.interop.webrtc.VideoQualityTier
import app.paralino.android.interop.friend.FriendPeer
import app.paralino.android.interop.friend.FriendResult
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.ui.account.AccountEntryCard
import app.paralino.android.interop.ui.map.OwnMapScreen
import app.paralino.android.interop.ui.map.toPeerMapMarker
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.android.interop.contact.ContactProfileStore
import app.paralino.android.interop.ui.contact.ContactAvatar
import app.paralino.android.interop.ui.contact.ContactProfileEditDialog
import app.paralino.android.interop.ui.account.AccountEntryUiState
import app.paralino.android.interop.ui.billing.PaywallRoute
import app.paralino.android.interop.ui.invite.InviteHostScreen
import app.paralino.android.interop.standing.StandingGrantRepository
import app.paralino.android.interop.ui.standing.StandingGrantHostScreen
import app.paralino.android.interop.ui.extras.ExtrasInboxSection
import app.paralino.android.interop.ui.extras.ExtrasViewerContent
import app.paralino.core.models.Payload
import app.paralino.core.presentation.groups.detail.GroupDetailViewModel
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.DefaultToolbar
import app.paralino.core.ui.components.ToolbarButtons
import app.paralino.core.ui.theme.AppColors
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * 互通入口宿主（第八阶段 C 组接线，未编译、未真机验证）。
 *
 * 路径：群组详情底部「互通」卡 → 本页选成员 → [InteropPanelScreen]。
 * 成员数据复用既有 [GroupDetailViewModel]（与群组详情同一 VM），
 * 不新增数据层；排除自己（互通对象是对方设备）。
 *
 * 付费入口（阶段44-2 启用）：成员选择页与互通面板底部都有低调
 * 小字「完整功能 ¥50 · 点此了解」入口卡（已开通显示低调状态）。
 * 分档：相册未付费前6张、摄像头/实时屏幕未付费流畅档、
 * 截屏不收费完整显示、麦克风未付费锁定点开付费页。paidFeaturesUnlocked
 * 按本机验签权益判定。付费不等于对方同意，本页不绕过同意门禁。
 *
 * 自有账号入口（第十五阶段 B 组）：成员选择页顶部 + 成员面板内各一张
 * 账号卡。默认未登录态、点击弹接线说明（与邀请 / 绑定卡同口径，
 * 不放死入口）；真实接线时由上层传入 [accountEntryState]
 * （AccountSessionStore.load 映射，脱敏展示）、[onAccountClick]
 * （跳 ui/account 登录注册页）、[onAccountLogoutClick]
 * （清 AccountSessionStore 后刷新状态），见 account/ACCOUNT.md。
 * 原 Appwrite 登录保留代码，界面默认走自有账号，切换点见 ACCOUNT.md。
 *
 * 游客拦截（第二十二阶段）：无自有会话（游客/未登录，
 * [accountEntryState] 为 LoggedOut）进入时，绑定 / 邀请 / 付费 /
 * 互通请求点击一律先提示注册/登录，并提供跳账号页路径
 * （[onAccountClick]，无导航条件时中文提示 + 返回）；绝不为游客
 * 创建账号、绝不发送任何注册信息。游客只可浏览功能介绍。
 *
 * 第二十四阶段自有模式：[groupId] 为 null/空时不走上游
 * [GroupDetailViewModel]，成员改从自有服务器群组来
 * （GroupClient /group/list + /group/members，排除本机设备），
 * 主壳互通卡直达此模式；带上游 groupId 时保持原路径。
 * 两种模式选成员后共用同一互通面板（八项+绑定+邀请+付费入口）。
 */
@Composable
fun InteropPanelHostScreen(
    groupId: String?,
    onBack: () -> Unit,
    vm: GroupDetailViewModel? = null,
    accountEntryState: AccountEntryUiState = AccountEntryUiState.LoggedOut,
    onAccountClick: (() -> Unit)? = null,
    onAccountLogoutClick: (() -> Unit)? = null,
    // 群组页功能宫格直达：非空时先选成员，
    // 选完直接发起该功能请求，不再在面板里二次点功能。
    initialFeature: InteropFeature? = null,
    // 已加入群组列表点成员直达：自有模式加载成员后校验该
    // 设备仍在自有群组里，再自动打开其互通面板；不在群组
    // 里则停在选成员页明示，不打开假面板。
    initialMemberDeviceId: String? = null,
    initialMemberName: String? = null,
    // 好友列表点好友直达：自有模式按 accountId 复核好友关系后
    // 打开其互通面板（代表设备以好友列表现查为准）。
    initialFriendAccountId: String? = null,
    // 选人页「搜索添加好友/好友申请」入口；null 时不展示按钮。
    onFriendsClick: (() -> Unit)? = null,
    peerStatusMode: Boolean = false,
) {
    if (groupId.isNullOrBlank()) {
        OwnInteropPanelHostContent(
            onBack = onBack,
            accountEntryState = accountEntryState,
            onAccountClick = onAccountClick,
            onAccountLogoutClick = onAccountLogoutClick,
            initialFeature = initialFeature,
            peerStatusMode = peerStatusMode,
            initialMemberDeviceId = initialMemberDeviceId,
            initialMemberName = initialMemberName,
            initialFriendAccountId = initialFriendAccountId,
            onFriendsClick = onFriendsClick,
        )
    } else if (vm != null) {
        UpstreamInteropPanelHostContent(
            groupId = groupId,
            onBack = onBack,
            vm = vm,
            accountEntryState = accountEntryState,
            onAccountClick = onAccountClick,
            onAccountLogoutClick = onAccountLogoutClick,
            initialFeature = initialFeature,
            peerStatusMode = peerStatusMode,
        )
    } else {
        UpstreamInteropPanelHostContent(
            groupId = groupId,
            onBack = onBack,
            accountEntryState = accountEntryState,
            onAccountClick = onAccountClick,
            onAccountLogoutClick = onAccountLogoutClick,
            initialFeature = initialFeature,
            peerStatusMode = peerStatusMode,
        )
    }
}

@Composable
private fun UpstreamInteropPanelHostContent(
    groupId: String,
    onBack: () -> Unit,
    vm: GroupDetailViewModel = koinViewModel { parametersOf(groupId) },
    accountEntryState: AccountEntryUiState = AccountEntryUiState.LoggedOut,
    onAccountClick: (() -> Unit)? = null,
    onAccountLogoutClick: (() -> Unit)? = null,
    initialFeature: InteropFeature? = null,
    peerStatusMode: Boolean = false,
) {
    val uiState by vm.uiState.collectAsState()
    var selectedMember by remember { mutableStateOf<Pair<String, String>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    // 游客/无会话拦截提示（与普通说明弹窗分开，带跳账号页按钮）。
    var guestNotice by remember { mutableStateOf<String?>(null) }
    val guestWithoutSession =
        accountEntryState is AccountEntryUiState.LoggedOut
    // 游客拦截文案：明示先注册/登录，且不创建账号不发注册信息。
    fun guestBlock(actionTitle: String) {
        guestNotice = L10n.tp(L10n.t("游客模式不能使用「"), (actionTitle), L10n.t("」。绑定对方设备、")) +
            L10n.t("邀请好友、付费开通和互通请求都需要先注册/登录；") +
            L10n.t("不会为游客创建账号，也不会发送任何注册信息。")
    }

    Scaffold(
        modifier = Modifier
            .background(MaterialTheme.colors.background)
            .safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = null,
                navigationIcon = { ToolbarButtons.Close { onBack() } },
            )
        },
    ) { padding ->
        val member = selectedMember
        if (member != null) {
            InteropPanelWithNotices(
                memberDeviceId = null,
                memberName = member.second,
                onBack = { selectedMember = null },
                guestWithoutSession = guestWithoutSession,
                accountEntryState = accountEntryState,
                onAccountClick = onAccountClick,
                onAccountLogoutClick = onAccountLogoutClick,
                modifier = Modifier.padding(padding),
                initialFeature = initialFeature,
            peerStatusMode = peerStatusMode,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp, bottom = 32.dp),
            ) {
                Text(
                    text = if (peerStatusMode) {
                        L10n.t("选择成员 · 对方当前状态")
                    } else if (initialFeature != null) {
                        L10n.tp(L10n.t("选择成员 · "), (initialFeature.title))
                    } else {
                        L10n.t("互通")
                    },
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (peerStatusMode) {
                        L10n.t("点一位成员，选完直接查看对方具体状态") +
                            L10n.t("（设备、电量、Wi-Fi、海拔高度、移动/静止）。") +
                            L10n.t("第一次使用、首次申请时弹窗授权，对方点「同意」一次开通") +
                            L10n.t("全部 12 项功能和保存；之后申请直接进入、不再逐项弹") +
                            L10n.t("应用同意窗。逐项关闭或撤销后该项需重新授权；截屏/") +
                            L10n.t("实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。") +
                            L10n.t("互惠共享：对方同意后也有权查看你。")
                    } else if (initialFeature != null) {
                        L10n.tp(L10n.t("点一位成员，选完直接发起「"), (initialFeature.title), L10n.t("」请求。")) +
                            L10n.t("第一次使用、首次申请时弹窗授权，对方点「同意」一次开通") +
                            L10n.t("全部 12 项功能和保存；之后申请直接进入、不再逐项弹") +
                            L10n.t("应用同意窗。逐项关闭或撤销后该项需重新授权；截屏/") +
                            L10n.t("实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。") +
                            L10n.t("互惠共享：对方同意后也有权查看你。")
                    } else {
                        L10n.t("选择一位成员。第一次使用、首次申请时弹窗授权，对方点「同意」") +
                            L10n.t("一次开通全部 12 项功能和保存；之后申请直接进入、不再") +
                            L10n.t("逐项弹应用同意窗。逐项关闭或撤销后该项需重新授权；") +
                            L10n.t("截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手") +
                            L10n.t("接听。互惠共享：你发起即同意对方查看你，对方同意后") +
                            L10n.t("双方互看。付费不等于对方同意。")
                    },
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        lineHeight = 20.sp,
                    ),
                )
                Spacer(Modifier.height(16.dp))

                if (guestWithoutSession) {
                    InteropHostHint(
                        L10n.t("游客模式：可浏览互通功能介绍。绑定、邀请、付费和") +
                            L10n.t("互通请求需先注册/登录，点击时会提示并可跳账号页。"),
                    )
                    Spacer(Modifier.height(16.dp))
                }

                AccountEntryCard(
                    state = accountEntryState,
                    onAccountClick = {
                        if (onAccountClick != null) {
                            onAccountClick()
                        } else {
                            notice = accountNoticeText(accountEntryState)
                        }
                    },
                    onLogoutClick = {
                        if (onAccountLogoutClick != null) {
                            onAccountLogoutClick()
                        } else {
                            notice = L10n.t("退出登录接线中，暂不能退出。")
                        }
                    },
                )
                Spacer(Modifier.height(16.dp))

                when (val state = uiState) {
                    is Payload.Success -> {
                        val others = state.data.members
                            .map { it.memberState }
                            .filter { !it.isCurrentUser }
                            .distinctBy { it.memberId }
                        if (others.isEmpty()) {
                            InteropHostHint(L10n.t("这个群组里还没有其他成员，先邀请成员加入。"))
                        } else {
                            others.forEach { memberState ->
                                InteropMemberRow(
                                    name = memberState.name,
                                    contactKeys = listOf(
                                        ContactDisplay.deviceKey(
                                            memberState.memberId,
                                        ),
                                    ),
                                    onClick = {
                                        selectedMember =
                                            memberState.memberId to memberState.name
                                    },
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                    is Payload.Error -> InteropHostHint(L10n.t("成员加载失败，返回后重试。"))
                    else -> InteropHostHint(L10n.t("正在加载成员…"))
                }

            }
        }
    }

    notice?.let { text ->
        AlertDialog(
            onDismissRequest = { notice = null },
            title = { Text(L10n.t("互通确认")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { notice = null }) { Text(L10n.t("知道了")) }
            },
        )
    }

    guestNotice?.let { text ->
        AlertDialog(
            onDismissRequest = { guestNotice = null },
            title = { Text(L10n.t("先注册/登录")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestNotice = null
                        if (onAccountClick != null) {
                            onAccountClick()
                        } else {
                            // 无导航条件：中文提示 + 返回，不放死入口。
                            notice = accountNoticeText(accountEntryState)
                        }
                    },
                ) { Text(L10n.t("去注册/登录")) }
            },
            dismissButton = {
                TextButton(onClick = { guestNotice = null }) { Text(L10n.t("返回")) }
            },
        )
    }
}


/**
 * 自有模式成员选择（第二十四阶段）：成员来自自有服务器群组
 * （/group/list + /group/members），排除本机设备、跨群去重。
 * 加载失败中文提示 + 重试；无群组/无其他成员明示先去群组页
 * 创建或加入。选成员后进与上游模式共用的互通面板。
 */
@Composable
private fun OwnInteropPanelHostContent(
    onBack: () -> Unit,
    accountEntryState: AccountEntryUiState,
    onAccountClick: (() -> Unit)?,
    onAccountLogoutClick: (() -> Unit)?,
    initialFeature: InteropFeature? = null,
    initialMemberDeviceId: String? = null,
    initialMemberName: String? = null,
    initialFriendAccountId: String? = null,
    onFriendsClick: (() -> Unit)? = null,
    peerStatusMode: Boolean = false,
) {
    val context = LocalContext.current
    val client = remember(context) {
        ServerConfig.groupClient(context.applicationContext)
    }
    val friendClient = remember(context) {
        ServerConfig.friendClient(context.applicationContext)
    }
    var selectedMember by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var guestNotice by remember { mutableStateOf<String?>(null) }
    var members by remember { mutableStateOf<List<Triple<String, String, String?>>>(emptyList()) }
    // 同账号任一旧 deviceId -> 当前代表 deviceId（直达对齐用）。
    var representativeByAnyId by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // 好友（账号级）：与群组成员并列可选，点好友进同一互通面板；
    // 好友关系只是申请前置，仍须对方同意/常设授权。
    var friends by remember { mutableStateOf<List<FriendPeer>>(emptyList()) }
    var friendsLoaded by remember { mutableStateOf(false) }
    var friendsLoadError by remember { mutableStateOf<String?>(null) }
    var incomingFriendRequests by remember { mutableStateOf(0) }
    var initialFriendHandled by remember { mutableStateOf(false) }
    var hasAnyGroup by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val guestWithoutSession =
        accountEntryState is AccountEntryUiState.LoggedOut

    LaunchedEffect(friendClient, reloadKey, guestWithoutSession) {
        if (guestWithoutSession) {
            friendsLoaded = true
            return@LaunchedEffect
        }
        when (val result = friendClient.list()) {
            is FriendResult.Success -> {
                friends = result.data.friends
                incomingFriendRequests = result.data.incomingRequests.size
                friendsLoadError = null
            }
            is FriendResult.Failed -> friendsLoadError = result.message
        }
        friendsLoaded = true
    }

    LaunchedEffect(client, reloadKey) {
        loading = true
        loadError = null
        when (val groupsResult = client.listGroups()) {
            is GroupResult.Failed -> {
                loading = false
                loadError = groupsResult.message
            }
            is GroupResult.Success -> {
                hasAnyGroup = groupsResult.data.isNotEmpty()
                val collected = linkedMapOf<String, Pair<String, String?>>()
                val representatives = mutableMapOf<String, String>()
                var firstError: String? = null
                for (group in groupsResult.data) {
                    when (val membersResult = client.members(group.groupId)) {
                        is GroupResult.Success -> membersResult.data
                            .filter { !it.isMe }
                            .forEach { member ->
                                member.deviceIds.forEach { anyId ->
                                    representatives[anyId] = member.deviceId
                                }
                                collected.putIfAbsent(
                                    member.deviceId,
                                    (member.displayName ?: L10n.t("未命名设备")) to
                                        member.publicKeyBase64,
                                )
                            }
                        is GroupResult.Failed ->
                            if (firstError == null) firstError = membersResult.message
                    }
                }
                members = collected.entries.map { Triple(it.key, it.value.first, it.value.second) }
                representativeByAnyId = representatives
                loading = false
                if (members.isEmpty() && firstError != null) {
                    loadError = firstError
                }
            }
        }
    }

    // 群组列表点成员直达：成员加载完且该设备仍在自有群组里
    // 才自动打开面板（带回公钥）；已退出群组则明示停在选人页。
    // 只在 members 变化时判定，从面板返回选人页不会被再次拉回。
    LaunchedEffect(members, loading) {
        val targetId = initialMemberDeviceId ?: return@LaunchedEffect
        if (loading || selectedMember != null) return@LaunchedEffect
        // 直达 id 可能是旧代表设备：按同账号 deviceIds 对齐到
        // 当前代表（最近活跃的实际手机），请求/信令房间才对得上。
        val representativeId = representativeByAnyId[targetId] ?: targetId
        val match = members.firstOrNull { it.first == representativeId }
        if (match != null) {
            selectedMember = match
            InteropSessionManager.prewarm(match.first)
        } else if (loadError == null) {
            notice = L10n.tp("「", (initialMemberName ?: L10n.t("该成员")), L10n.t("」已不在你的群组里，")) +
                L10n.t("请从下方成员列表重新选择。")
        }
    }

    // 好友列表点好友直达：好友列表加载完复核仍是好友、且有代表
    // 设备才打开面板；已删好友/暂无设备明示停在选人页，不开假面板。
    // 只处理一次，从面板返回选人页不会被再次拉回。
    LaunchedEffect(friends, friendsLoaded) {
        val targetAccountId = initialFriendAccountId ?: return@LaunchedEffect
        if (!friendsLoaded || initialFriendHandled || selectedMember != null) {
            return@LaunchedEffect
        }
        initialFriendHandled = true
        val friend = friends.firstOrNull { it.accountId == targetAccountId }
        when {
            friend == null -> notice =
                L10n.tp("「", (initialMemberName ?: L10n.t("该好友")), L10n.t("」已不在你的好友列表里，")) +
                    L10n.t("请从下方好友/成员列表重新选择。")
            friend.deviceId == null -> notice =
                L10n.tp("「", (friend.displayTitle), L10n.t("」还没有在这台手机登录过")) +
                    L10n.t("（账号下暂无设备），暂时不能发起共享。") +
                    L10n.t("让对方先打开软件登录一次。")
            else -> {
                selectedMember = Triple(
                    friend.deviceId,
                    friend.displayTitle,
                    friend.publicKeyBase64,
                )
                InteropSessionManager.prewarm(friend.deviceId)
            }
        }
    }

    Scaffold(
        modifier = Modifier
            .background(MaterialTheme.colors.background)
            .safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = null,
                navigationIcon = { ToolbarButtons.Close { onBack() } },
            )
        },
    ) { padding ->
        val member = selectedMember
        if (member != null) {
            InteropPanelWithNotices(
                memberDeviceId = member.first,
                memberName = member.second,
                onBack = { selectedMember = null },
                guestWithoutSession = guestWithoutSession,
                accountEntryState = accountEntryState,
                onAccountClick = onAccountClick,
                onAccountLogoutClick = onAccountLogoutClick,
                modifier = Modifier.padding(padding),
                initialFeature = initialFeature,
            peerStatusMode = peerStatusMode,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp, bottom = 32.dp),
            ) {
                Text(
                    text = if (peerStatusMode) {
                        L10n.t("选择成员 · 对方当前状态")
                    } else if (initialFeature != null) {
                        L10n.tp(L10n.t("选择成员 · "), (initialFeature.title))
                    } else {
                        L10n.t("互通")
                    },
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (peerStatusMode) {
                        L10n.t("点一位成员，选完直接查看对方具体状态") +
                            L10n.t("（设备、电量、Wi-Fi、海拔高度、移动/静止）。") +
                            L10n.t("第一次使用、首次申请时弹窗授权，对方点「同意」一次开通") +
                            L10n.t("全部 12 项功能和保存；之后申请直接进入、不再逐项弹") +
                            L10n.t("应用同意窗。逐项关闭或撤销后该项需重新授权；截屏/") +
                            L10n.t("实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。") +
                            L10n.t("互惠共享：对方同意后也有权查看你。")
                    } else if (initialFeature != null) {
                        L10n.tp(L10n.t("点一位成员，选完直接发起「"), (initialFeature.title), L10n.t("」请求。")) +
                            L10n.t("第一次使用、首次申请时弹窗授权，对方点「同意」一次开通") +
                            L10n.t("全部 12 项功能和保存；之后申请直接进入、不再逐项弹") +
                            L10n.t("应用同意窗。逐项关闭或撤销后该项需重新授权；截屏/") +
                            L10n.t("实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。") +
                            L10n.t("互惠共享：对方同意后也有权查看你。")
                    } else {
                        L10n.t("选择一位好友或群组成员。互惠共享：你发起即同意对方查看你，") +
                            L10n.t("对方同意后双方互看。第一次使用、首次申请时弹窗授权，") +
                            L10n.t("对方点「同意」一次开通全部 12 项功能和保存；之后申请") +
                            L10n.t("直接进入、不再逐项弹应用同意窗。逐项关闭或撤销后该项") +
                            L10n.t("需重新授权；截屏/实时屏幕仍每次弹安卓系统确认，通话") +
                            L10n.t("仍每次亲手接听。付费不等于对方同意。")
                    },
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        lineHeight = 20.sp,
                    ),
                )
                Spacer(Modifier.height(16.dp))

                if (guestWithoutSession) {
                    InteropHostHint(
                        L10n.t("游客模式：可浏览互通功能介绍。绑定、邀请、付费和") +
                            L10n.t("互通请求需先注册/登录，点击时会提示并可跳账号页。"),
                    )
                    Spacer(Modifier.height(16.dp))
                }

                AccountEntryCard(
                    state = accountEntryState,
                    onAccountClick = {
                        if (onAccountClick != null) {
                            onAccountClick()
                        } else {
                            notice = accountNoticeText(accountEntryState)
                        }
                    },
                    onLogoutClick = {
                        if (onAccountLogoutClick != null) {
                            onAccountLogoutClick()
                        } else {
                            notice = L10n.t("退出登录接线中，暂不能退出。")
                        }
                    },
                )
                Spacer(Modifier.height(16.dp))

                when {
                    loading -> InteropHostHint(L10n.t("正在从自己的服务器加载群组成员…"))
                    loadError != null -> {
                        InteropHostHint(loadError ?: L10n.t("成员加载失败，请重试。"))
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { reloadKey += 1 }) {
                            Text(L10n.t("重新加载"))
                        }
                    }
                    members.isEmpty() -> InteropHostHint(
                        if (hasAnyGroup) {
                            L10n.t("你的群组里还没有其他成员。先在「群组」页把邀请码") +
                                L10n.t("发给家人，对方加入后这里就能选人互通；") +
                                L10n.t("也可以在下方选好友直接申请共享。")
                        } else {
                            L10n.t("还没有群组。可以先在下方选好友直接申请共享，") +
                                L10n.t("或回主界面进「群组」创建群组/用邀请码加入。")
                        },
                    )
                    else -> members.forEach { (deviceId, name, publicKey) ->
                        InteropMemberRow(
                            name = name,
                            contactKeys = listOf(
                                ContactDisplay.deviceKey(deviceId),
                            ),
                            onClick = {
                                selectedMember = Triple(deviceId, name, publicKey)
                                // 阶段 F 预连接：提前建 WS+刷新令牌，点功能少等建连。
                                InteropSessionManager.prewarm(deviceId)
                            },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }


                // 好友区：与群组成员并列，点好友进同一互通面板
                // 申请共享（带功能参数时选完直接发起，仍须对方
                // 同意/常设授权）；搜索添加/申请处理进好友页。
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = L10n.t("好友"),
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    if (onFriendsClick != null) {
                        TextButton(onClick = {
                            if (guestWithoutSession) {
                                guestNotice = guestBlockText(L10n.t("好友"))
                            } else {
                                onFriendsClick()
                            }
                        }) {
                            Text(
                                if (incomingFriendRequests > 0) {
                                    L10n.tp(L10n.t("好友申请（"), (incomingFriendRequests), L10n.t("）· 搜索添加"))
                                } else {
                                    L10n.t("搜索添加好友")
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                when {
                    guestWithoutSession -> InteropHostHint(
                        L10n.t("注册/登录后可搜索添加好友，点好友直接申请共享。"),
                    )
                    !friendsLoaded -> InteropHostHint(L10n.t("正在加载好友…"))
                    friendsLoadError != null -> {
                        InteropHostHint(friendsLoadError ?: L10n.t("好友加载失败，请重试。"))
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { reloadKey += 1 }) {
                            Text(L10n.t("重新加载"))
                        }
                    }
                    friends.isEmpty() -> InteropHostHint(
                        L10n.t("还没有好友。点「搜索添加好友」输入对方手机号/邮箱，") +
                            L10n.t("对方同意后这里就能选好友申请共享，不用先建群组。"),
                    )
                    else -> friends.forEach { friend ->
                        InteropMemberRow(
                            name = friend.displayTitle,
                            contactKeys = ContactDisplay.friendKeys(
                                friend.accountId,
                                friend.devices.map { it.deviceId } +
                                    listOfNotNull(friend.deviceId),
                            ),
                            onlineSuffix = friend.online,
                            onClick = {
                                val deviceId = friend.deviceId
                                if (deviceId == null) {
                                    notice = L10n.tp("「", (friend.displayTitle), L10n.t("」还没有")) +
                                        L10n.t("在这台手机登录过（账号下暂无设备），") +
                                        L10n.t("暂时不能发起共享。让对方先打开") +
                                        L10n.t("软件登录一次。")
                                } else {
                                    selectedMember = Triple(
                                        deviceId,
                                        friend.displayTitle,
                                        friend.publicKeyBase64,
                                    )
                                    InteropSessionManager.prewarm(deviceId)
                                }
                            },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }

            }
        }
    }

    notice?.let { text ->
        AlertDialog(
            onDismissRequest = { notice = null },
            title = { Text(L10n.t("互通确认")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { notice = null }) { Text(L10n.t("知道了")) }
            },
        )
    }

    guestNotice?.let { text ->
        AlertDialog(
            onDismissRequest = { guestNotice = null },
            title = { Text(L10n.t("先注册/登录")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestNotice = null
                        if (onAccountClick != null) {
                            onAccountClick()
                        } else {
                            notice = accountNoticeText(accountEntryState)
                        }
                    },
                ) { Text(L10n.t("去注册/登录")) }
            },
            dismissButton = {
                TextButton(onClick = { guestNotice = null }) { Text(L10n.t("返回")) }
            },
        )
    }
}

/** 游客拦截文案（成员页/面板共用口径）。 */
private fun guestBlockText(actionTitle: String): String =
    L10n.tp(L10n.t("游客模式不能使用「"), (actionTitle), L10n.t("」。绑定对方设备、")) +
        L10n.t("邀请好友、付费开通和互通请求都需要先注册/登录；") +
        L10n.t("不会为游客创建账号，也不会发送任何注册信息。")

/**
 * 选成员后的互通面板（第 3 项真实接线）。
 *
 * [memberDeviceId] 为自有群组成员 deviceId 时走真实流程：点功能先填
 * 理由/是否申请保存 → [InteropSessionManager.sendRequest] 经 relay
 * 命令队列送达对方 → 对方任意界面弹窗同意/拒绝 → 状态回本面板，
 * 同意后点卡片进查看界面（截屏图/相册/应用情况/位置/WebRTC 画面）。
 * 分档按真实权益判定；麦克风没买只提示付费、不打扰对方。
 *
 * [memberDeviceId] 为 null（上游群组模式，成员 ID 不是自有 relay
 * deviceId）时明示不能真实互通，不发假请求。
 */
@Composable
private fun InteropPanelWithNotices(
    memberDeviceId: String?,
    memberName: String,
    onBack: () -> Unit,
    guestWithoutSession: Boolean,
    accountEntryState: AccountEntryUiState,
    onAccountClick: (() -> Unit)?,
    onAccountLogoutClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    initialFeature: InteropFeature? = null,
    peerStatusMode: Boolean = false,
) {
    val context = LocalContext.current
    // 本地备注/头像（任务 2）：memberName 是原名，面板标题与
    // 会话提示用备注优先的 displayName；面板里改完立即刷新。
    // 上游模式 memberDeviceId 为空时无设备键，不显示备注入口。
    val contactStore = remember(context) {
        ContactProfileStore(context.applicationContext)
    }
    val contactVersion by ContactProfileStore.versionFlow.collectAsState()
    val contactKeys = memberDeviceId?.let {
        listOf(ContactDisplay.deviceKey(it))
    }.orEmpty()
    val displayName = run {
        check(contactVersion >= 0) // 读版本号，备注改完触发重组
        ContactDisplay.resolveName(
            contactStore.remark(contactKeys),
            memberName,
        )
    }
    var showProfileEdit by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var guestNotice by remember { mutableStateOf<String?>(null) }
    var requestFeature by remember { mutableStateOf<InteropFeature?>(null) }
    var requestReason by remember { mutableStateOf(L10n.t("查看一下")) }
    var showStanding by remember { mutableStateOf(false) }
    var standingRefreshKey by remember { mutableStateOf(0) }
    var requestSave by remember { mutableStateOf(false) }
    var viewingFeature by remember { mutableStateOf<InteropFeature?>(null) }
    // 互惠确认待发送的功能（阶段46-C）：互惠未建立时发起前先弹
    // 确认明示，点同意互惠才真正发送；已建立或已逐项关闭不弹。
    var pendingReciprocalFeature by remember {
        mutableStateOf<InteropFeature?>(null)
    }
    var showPaywall by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var paywallRefreshKey by remember { mutableStateOf(0) }
    fun guestBlock(actionTitle: String) {
        guestNotice = guestBlockText(actionTitle)
    }
    fun openPaywallOrGuestBlock(actionTitle: String) {
        if (guestWithoutSession) guestBlock(actionTitle) else showPaywall = true
    }

    LaunchedEffect(context, guestWithoutSession) {
        InteropSessionManager.start(
            context.applicationContext,
            loggedIn = !guestWithoutSession,
        )
    }
    val sessionState by InteropSessionManager.state.collectAsState()
    val paidUnlocked = remember(guestWithoutSession, sessionState.outgoing, paywallRefreshKey) {
        !guestWithoutSession && InteropSessionManager.paidFeaturesUnlocked()
    }

    fun outgoing(feature: InteropFeature): OutgoingSessionUi? {
        val deviceId = memberDeviceId ?: return null
        val scope = ConsentScope.fromWireName(feature.scopeWireName) ?: return null
        return sessionState.outgoing["$deviceId|${scope.wireName}"]
    }

    // 真正进入功能并发送申请（等待中或查看中不重复发）。
    fun launchFeature(feature: InteropFeature) {
        val deviceId = memberDeviceId ?: return
        viewingFeature = feature
        // 对方当前状态：设备状态页看具体内容，同时带位置
        // 会话供海拔/移动判断；互惠确认后才走到这里，
        // 两项都走同一授权口径：首次申请弹窗同意一次开通全部
        // 12 项 + 保存，之后直接进入；关闭/撤销后需重新授权。
        if (peerStatusMode && feature == InteropFeature.DEVICE_STATUS) {
            val locUi = outgoing(InteropFeature.LOCATION)
            if (locUi?.phase != OutgoingPhase.ACTIVE &&
                locUi?.phase != OutgoingPhase.WAITING
            ) {
                InteropSessionManager.sendRequest(
                    peerDeviceId = deviceId,
                    peerName = displayName,
                    scope = ConsentScope.LOCATION_SHARE,
                    reason = L10n.t("查看一下"),
                    saveRequested = true,
                )
            }
        }
        val ui = outgoing(feature)
        if (ui?.phase != OutgoingPhase.ACTIVE &&
            ui?.phase != OutgoingPhase.WAITING
        ) {
            ConsentScope.fromWireName(feature.scopeWireName)?.let { scope ->
                InteropSessionManager.sendRequest(
                    peerDeviceId = deviceId,
                    peerName = displayName,
                    scope = scope,
                    reason = L10n.t("查看一下"),
                    saveRequested = true,
                )
            }
        }
    }

    // 互惠发起门（阶段46-C）：本次申请将新建或补齐互惠授权时，
    // 先弹确认明示「对方同意后也有权查看你」，申请方点确认才
    // 发送；互惠已建立、机主已逐项关闭或撤销、或会话已在
    // 等待与查看中时直接进入，不重复打扰。
    fun requestFeatureStart(feature: InteropFeature) {
        val deviceId = memberDeviceId ?: return
        val ui = outgoing(feature)
        val needsSend = ui?.phase != OutgoingPhase.ACTIVE &&
            ui?.phase != OutgoingPhase.WAITING
        if (needsSend &&
            InteropSessionManager.reciprocalConfirmNeeded(deviceId)
        ) {
            pendingReciprocalFeature = feature
        } else {
            launchFeature(feature)
        }
    }

    // 群组页功能宫格直达：选完成员直接发起请求（默认理由「查看一下」，
    // 不申请保存；首次申请弹窗同意一次开通全部 12 项 + 保存，
    // 之后直接进入，关闭/撤销后需重新授权）。已在共享中直接进
    // 查看，已在等待不重复发，截屏已有结果图直接看图。游客与
    // 上游群组模式只提示，不发假请求。
    LaunchedEffect(memberDeviceId, initialFeature) {
        val feature = initialFeature ?: return@LaunchedEffect
        if (guestWithoutSession) {
            guestBlock(feature.title)
            return@LaunchedEffect
        }
        val deviceId = memberDeviceId
        if (deviceId == null) {
            notice = L10n.t("当前是上游群组模式，成员不是自有服务器设备，") +
                L10n.t("不能真实互通。请回群组页从功能宫格选自有群组成员。")
            return@LaunchedEffect
        }
        // 阶段44-2：麦克风硬门禁。直达未付费先开付费页，
        // 不发请求、不打扰对方；付费后回来再点即可发起。
        if (feature == InteropFeature.MIC && !paidUnlocked) {
            openPaywallOrGuestBlock(feature.title)
            return@LaunchedEffect
        }
        // 进入功能项即自动开始：已授权直接进入不再逐项弹应用
        // 同意窗，首次申请对方同意一次开通全部 12 项 + 保存；
        // 逐项关闭/撤销后需重新授权。离开查看页自动停止，再进入
        // 自动恢复，不再每次填理由重新申请。互惠未建立时先弹
        // 互惠确认（阶段46-C），确认后才发送。
        requestFeatureStart(feature)
    }

    val statuses = InteropFeature.entries.map { feature ->
        val ui = outgoing(feature)
        InteropFeatureStatus(
            feature = feature,
            state = when (ui?.phase) {
                OutgoingPhase.WAITING -> InteropConsentState.WAITING
                OutgoingPhase.ACTIVE -> InteropConsentState.ACTIVE
                OutgoingPhase.REJECTED -> InteropConsentState.REJECTED
                OutgoingPhase.EXPIRED -> InteropConsentState.EXPIRED
                OutgoingPhase.FAILED -> InteropConsentState.FAILED
                OutgoingPhase.STOPPED, null -> InteropConsentState.IDLE
            },
            detailText = ui?.let {
                listOf(it.detail, it.diagnostics.displayText())
                    .filter { text -> text.isNotBlank() }
                    .joinToString("\n")
            },
            elapsedSeconds = ui?.startedAtMs?.takeIf { it > 0 }?.let {
                ((System.currentTimeMillis() - it) / 1000).coerceAtLeast(0)
            },
            // 对方已授权本项：图标粉红（镜像仅显示，免弹由对方手机判定）。
            authorized = memberDeviceId?.let { deviceId ->
                ConsentScope.fromWireName(feature.scopeWireName)
                    ?.let { it in sessionState.peerStanding[deviceId].orEmpty() }
            } ?: false,
            // 图标下方小字：我正向对方共享 / 我正在查看对方。
            sharingCaption = run {
                val scope = ConsentScope.fromWireName(feature.scopeWireName)
                when {
                    scope != null && sessionState.sharing.any {
                        it.peerDeviceId == memberDeviceId && it.scope == scope
                    } -> L10n.tp(L10n.t("正在向"), (memberName), L10n.t("共享 · 点此停止"))
                    ui?.phase == OutgoingPhase.ACTIVE ->
                        L10n.tp(L10n.t("正在查看"), (memberName), L10n.t(" · 退出即停"))
                    else -> null
                }
            },
        )
    }

    val standingSummary = remember(memberDeviceId, standingRefreshKey, showStanding) {
        val deviceId = memberDeviceId
        if (deviceId == null) {
            null
        } else {
            runCatching {
                val repository =
                    StandingGrantRepository(context.applicationContext)
                repository.load(deviceId)?.let { grant ->
                    grant to repository.verify(grant)
                }
            }.getOrNull()?.let { (grant, verified) ->
                when {
                    grant.revoked -> L10n.t("已撤销 · 点这里可重新设置")
                    grant.isExpiredAt(System.currentTimeMillis()) ->
                        L10n.t("已过期 · 点这里重新设置")
                    !verified ->
                        L10n.t("授权签名验不过（会弹窗）· 对方同意一次自动修复")
                    else -> L10n.tp(L10n.t("已开 "), (grant.scopes.size), L10n.t("/12 项")) +
                        (if (grant.saveAllowed) L10n.t(" · 允许保存") else L10n.t(" · 不允许保存")) +
                        L10n.t(" · 验签通过 · 点这里修改或撤销")
                }
            } ?: L10n.t("互惠授权未建立 · 对方同意后双方互看，这里可逐项关")
        }
    }

    // 退出功能自动停止（省电）：离开查看页停该项查看，离开成员
    // 面板停对该成员的全部发起会话；对方随即停采集/停前台服务。
    // 共享只在申请方查看期间开，不后台持续到票据过期。
    DisposableEffect(memberDeviceId, viewingFeature) {
        val deviceId = memberDeviceId
        val feature = viewingFeature
        onDispose {
            if (deviceId != null && feature != null) {
                ConsentScope.fromWireName(feature.scopeWireName)?.let { scope ->
                    InteropSessionManager.stopSession(deviceId, scope)
                }
            }
        }
    }
    DisposableEffect(memberDeviceId) {
        val deviceId = memberDeviceId
        onDispose {
            if (deviceId != null) {
                InteropSessionManager.stopOutgoingForMember(deviceId)
            }
        }
    }

    val viewing = viewingFeature
    if (showStanding && memberDeviceId != null) {
        StandingGrantHostScreen(
            peerDeviceId = memberDeviceId,
            peerName = memberName,
            onBack = {
                showStanding = false
                standingRefreshKey += 1
            },
            modifier = modifier,
        )
    } else if (showInvite) {
        InviteHostScreen(onBack = { showInvite = false })
    } else if (showPaywall) {
        // 点付费功能/顶部入口卡直达完整付费页，不再只弹说明找不到付款处。
        PaywallRoute(
            onClose = {
                showPaywall = false
                paywallRefreshKey += 1
            },
            onOpenInvite = {
                showPaywall = false
                showInvite = true
            },
            onUnlockedChanged = { paywallRefreshKey += 1 },
            modifier = modifier,
        )
    } else if (viewing != null && memberDeviceId != null) {
        Column(modifier = modifier.fillMaxSize()) {
            SessionDiagnosticsBar(
                diagnostics = outgoing(viewing)?.diagnostics,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            // 查看页状态与真实一致：等待/拒绝/未接通明示原因，
            // 终态可一键重新进入（已授权直接恢复，不再逐项弹窗）。
            outgoing(viewing)?.let { ui ->
                if (ui.phase != OutgoingPhase.ACTIVE || ui.detail.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (ui.phase) {
                                OutgoingPhase.WAITING ->
                                    ui.detail.ifBlank { L10n.t("对方暂未同意，请等待…") }
                                OutgoingPhase.REJECTED ->
                                    ui.detail.ifBlank { L10n.t("对方已拒绝") }
                                OutgoingPhase.FAILED ->
                                    L10n.tp(L10n.t("未接通（不是对方拒绝）。"), (ui.detail))
                                OutgoingPhase.EXPIRED ->
                                    L10n.tp(L10n.t("已过期。"), (ui.detail))
                                OutgoingPhase.STOPPED -> L10n.t("已停止查看")
                                OutgoingPhase.ACTIVE -> ui.detail
                            },
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (ui.phase == OutgoingPhase.REJECTED ||
                            ui.phase == OutgoingPhase.FAILED ||
                            ui.phase == OutgoingPhase.EXPIRED ||
                            ui.phase == OutgoingPhase.STOPPED
                        ) {
                            TextButton(onClick = {
                                requestFeatureStart(viewing)
                            }) { Text(L10n.t("重新开始")) }
                        }
                    }
                }
            }
            sessionState.standingDiag?.let { diag ->
                Text(
                    text = diag,
                    fontSize = 11.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
            StandingRetryButton(sessionState.standingRetryPeerId)
            Box(modifier = Modifier.weight(1f)) {
                InteropViewerContent(
                    feature = viewing,
                    memberDeviceId = memberDeviceId,
                    memberName = displayName,
                    ui = outgoing(viewing),
                    paidFeaturesUnlocked = paidUnlocked,
                    onOpenPaywall = {
                        openPaywallOrGuestBlock(L10n.t("付费开通"))
                    },
                    onBack = { viewingFeature = null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    } else {
        Column(modifier = modifier.fillMaxSize()) {
            // 常设授权命中诊断小字（最近一次判定/开通结果）。
            sessionState.standingDiag?.let { diag ->
                Text(
                    text = diag,
                    fontSize = 11.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.padding(
                        horizontal = 20.dp, vertical = 6.dp,
                    ),
                )
            }
            StandingRetryButton(sessionState.standingRetryPeerId)
            // 阶段 F 收件箱：同意接收的剪贴板/文件/语音嵌在面板顶部。
            ExtrasInboxSection(
                items = sessionState.extrasInbox.filter {
                    memberDeviceId == null || it.peerDeviceId == memberDeviceId
                },
            )
            Box(modifier = Modifier.weight(1f)) {
        InteropPanelScreen(
            memberName = displayName,
            avatarFile = contactStore.avatarFile(contactKeys),
            onProfileEditClick = if (contactKeys.isEmpty()) {
                null
            } else {
                { showProfileEdit = true }
            },
            memberSubtitle = L10n.t("互惠共享 · 对方同意后双方可互相查看"),
            statuses = statuses,
            paidFeaturesUnlocked = paidUnlocked,
            onPaidFeatureLockedClick = { feature ->
                openPaywallOrGuestBlock(feature.title)
            },
            onFeatureClick = { feature ->
                when {
                    guestWithoutSession -> guestBlock(feature.title)
                    memberDeviceId == null -> notice =
                        L10n.t("当前是上游群组模式，成员不是自有服务器设备，") +
                            L10n.t("不能真实互通。请回主界面从「互通」选自有群组成员。")
                    else -> {
                        val scope = ConsentScope.fromWireName(
                            feature.scopeWireName,
                        )
                        val sharingToMember = scope != null &&
                            sessionState.sharing.any {
                                it.peerDeviceId == memberDeviceId &&
                                    it.scope == scope
                            }
                        val ui = outgoing(feature)
                        when {
                            // 我正向对方共享本项：点卡片即停止，
                            // 不再发新请求打扰对方。
                            sharingToMember && scope != null -> {
                                InteropSessionManager.stopSession(
                                    memberDeviceId, scope,
                                )
                                notice = L10n.tp(L10n.t("已停止向"), (memberName), L10n.t("共享")) +
                                    feature.title
                            }
                            // 进入功能项即自动开始共享：已授权免确认，
                            // 未授权对方同意一次后长期有效；等待中
                            // 也进查看页看状态，离开即停、再进恢复。
                            // 互惠未建立时先弹互惠确认（阶段46-C）。
                            else -> requestFeatureStart(feature)
                        }
                    }
                }
            },
            onStopFeature = { feature ->
                val scope = ConsentScope.fromWireName(feature.scopeWireName)
                if (memberDeviceId != null && scope != null) {
                    InteropSessionManager.stopSession(memberDeviceId, scope)
                }
            },
            onStandingClick = {
                when {
                    guestWithoutSession -> guestBlock(L10n.t("长期授权"))
                    memberDeviceId == null -> notice =
                        L10n.t("当前是上游群组模式，成员不是自有服务器设备，") +
                            L10n.t("不能设置长期授权。请回主界面从「互通」选自有群组成员。")
                    else -> showStanding = true
                }
            },
            standingText = standingSummary,
            onInviteClick = {
                if (guestWithoutSession) {
                    guestBlock(L10n.t("邀请好友减免"))
                } else notice = L10n.t("邀请好友减免（邀请码 ML 开头）：邀请一人减 ¥2，") +
                    L10n.t("邀满 25 人免费开通；好友填你的邀请码并完成配对后计入。") +
                    L10n.t("邀请码只用于减免，不能绑定设备；绑定设备请用「绑定对方设备」") +
                    L10n.t("输入对方手机号。")
            },
            onBindDeviceClick = {
                if (guestWithoutSession) {
                    guestBlock(L10n.t("绑定对方设备"))
                } else notice = L10n.t("绑定对方设备（输入手机号）：不用邀请码，") +
                    L10n.t("手机号只是查找对方设备，对方在自己手机上点「同意」后才绑上，") +
                    L10n.t("知道号码也不能冒充。绑定成功不自动开通互通授权：第一次") +
                    L10n.t("申请时弹窗授权，点「同意」一次开通全部 12 项功能和保存；") +
                    L10n.t("之后申请直接进入、不再逐项弹应用同意窗。逐项关闭或撤销后") +
                    L10n.t("该项需重新授权；截屏/实时屏幕仍每次弹安卓系统确认，通话") +
                    L10n.t("仍每次亲手接听。也可在成员页点「长期授权」逐项调整。")
            },
            accountEntryState = accountEntryState,
            onAccountClick = {
                if (onAccountClick != null) {
                    onAccountClick()
                } else {
                    notice = accountNoticeText(accountEntryState)
                }
            },
            onAccountLogoutClick = {
                if (onAccountLogoutClick != null) {
                    onAccountLogoutClick()
                } else {
                    notice = L10n.t("退出登录接线中，暂不能退出。")
                }
            },
            onBack = onBack,
            modifier = Modifier.fillMaxSize(),
        )
            }
        }
    }

    // 发起请求：理由可选预填「查看一下」、保存申请默认关；
    // 对方首次申请弹窗点同意一次开通全部 12 项 + 保存，之后
    // 直接进入不再逐项弹窗，关闭/撤销后需重新授权。
    requestFeature?.let { feature ->
        RequestConsentBottomSheet(
            feature = feature,
            memberName = memberName,
            reason = requestReason,
            onReasonChange = { requestReason = it },
            onSend = {
                val scope = ConsentScope.fromWireName(feature.scopeWireName)
                if (memberDeviceId != null && scope != null) {
                    InteropSessionManager.sendRequest(
                        peerDeviceId = memberDeviceId,
                        peerName = memberName,
                        scope = scope,
                        reason = requestReason,
                        saveRequested = requestSave,
                    )
                }
                requestFeature = null
            },
            onCancel = { requestFeature = null },
            saveRequested = requestSave,
            onSaveRequestedChange = { requestSave = it },
        )
    }

    // 互惠发起确认（阶段46-C）：申请方发起前明示，点确认才发送；
    // 取消不发送、不产生任何授权。
    pendingReciprocalFeature?.let { feature ->
        AlertDialog(
            onDismissRequest = { pendingReciprocalFeature = null },
            title = { Text(L10n.t("互惠共享确认")) },
            text = {
                // 风险告知（任务3）：五类敏感功能逐功能明示对方
                // 同意后可看/可保存/打码边界/撤销边界；文案较长，
                // 限高滚动，避免小屏溢出看不到确认按钮。
                Column(
                    modifier = Modifier
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        L10n.tp(L10n.t("你向"), (memberName), L10n.t("发起申请，即视为同意"), (memberName)) +
                            L10n.tp(L10n.t("查看你。"), (memberName), L10n.t("在首次申请弹窗点「同意」后，一次开通")) +
                            L10n.t("全部 12 项功能和保存，双方可互相查看并保存：你可直接") +
                            L10n.tp(L10n.t("查看"), (memberName), "，", (memberName), L10n.t("也可直接查看你，之后")) +
                            L10n.t("申请直接进入功能、不再逐项弹应用同意窗（截屏/实时屏幕") +
                            L10n.t("仍每次弹安卓系统确认，通话仍每次亲手接听）。双方都可") +
                            L10n.t("在共享设置逐项关闭或撤销，关后对方立即不能看该项，") +
                            L10n.tp(L10n.t("该项需重新授权。"), (memberName), L10n.t("拒绝则")) +
                            L10n.t("互惠不生效。"),
                    )
                    ConsentRiskNotice(
                        feature = feature,
                        peerName = memberName,
                        saveIncluded = true,
                        grantsAllStanding = true,
                        reciprocal = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingReciprocalFeature = null
                    launchFeature(feature)
                }) { Text(L10n.t("同意互惠并发送")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingReciprocalFeature = null
                }) { Text(L10n.t("取消")) }
            },
        )
    }

    notice?.let { text ->
        AlertDialog(
            onDismissRequest = { notice = null },
            title = { Text(L10n.t("互通确认")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { notice = null }) { Text(L10n.t("知道了")) }
            },
        )
    }

    guestNotice?.let { text ->
        AlertDialog(
            onDismissRequest = { guestNotice = null },
            title = { Text(L10n.t("先注册/登录")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestNotice = null
                        if (onAccountClick != null) {
                            onAccountClick()
                        } else {
                            notice = accountNoticeText(accountEntryState)
                        }
                    },
                ) { Text(L10n.t("去注册/登录")) }
            },
            dismissButton = {
                TextButton(onClick = { guestNotice = null }) { Text(L10n.t("返回")) }
            },
        )
    }
    if (showProfileEdit && contactKeys.isNotEmpty()) {
        ContactProfileEditDialog(
            originalName = memberName,
            keys = contactKeys,
            onDismiss = { showProfileEdit = false },
            onSaved = { message ->
                showProfileEdit = false
                notice = message
            },
        )
    }
}

/** 同意后的查看界面：按功能展示对方回传的真实数据/画面。 */
@Composable
private fun InteropViewerContent(
    feature: InteropFeature,
    memberDeviceId: String,
    memberName: String,
    ui: OutgoingSessionUi?,
    paidFeaturesUnlocked: Boolean,
    onOpenPaywall: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = ConsentScope.fromWireName(feature.scopeWireName)
    fun stop() {
        if (scope != null) {
            InteropSessionManager.stopSession(memberDeviceId, scope)
        }
        onBack()
    }
    when (feature) {
        InteropFeature.SCREEN_CAPTURE -> {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colors.background)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp, bottom = 32.dp),
            ) {
                Text(
                    text = L10n.tp((memberName), L10n.t("的截屏")),
                    style = MaterialTheme.typography.h6.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = ui?.detail ?: L10n.t("对方暂未同意，请等待对方同意并完成系统授权…"),
                    style = MaterialTheme.typography.body2,
                )
                Spacer(Modifier.height(16.dp))
                val jpeg = ui?.screenshotJpeg
                if (jpeg != null) {
                    val bitmap = remember(jpeg) {
                        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = L10n.t("对方截屏"),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.FillWidth,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    if (ui.saveAllowed) {
                        TextButton(
                            onClick = {
                                InteropSessionManager
                                    .saveScreenshotToVault(memberDeviceId)
                            },
                        ) { Text(L10n.t("保存到保险库（对方已同意保存）")) }
                    } else {
                        Text(
                            text = L10n.t("对方只同意查看、暂未同意保存，本图不保存。"),
                            style = MaterialTheme.typography.body2,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = onBack) { Text(L10n.t("返回")) }
            }
        }
        InteropFeature.ALBUM -> {
            var selectedPhotoId by remember { mutableStateOf<String?>(null) }
            // 阶段44-2 分档：未付费只显示前6张（对方手机源头
            // 同样只回传前6张；这里再截一次防旧版本对方全量
            // 回传时超限展示）。付费后全量。入口小卡放页面下方。
            val allPhotos = ui?.albumPhotos.orEmpty()
            val visiblePhotos = if (paidFeaturesUnlocked) {
                allPhotos
            } else {
                allPhotos.take(PaidFeatureConfig.FREE_ALBUM_PHOTO_LIMIT)
            }
            Column(modifier = modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
            AlbumGridScreen(
                memberName = memberName,
                photos = visiblePhotos.map { photo ->
                    AlbumPhotoItem(
                        id = photo.id,
                        label = photo.label,
                        takenAtText = photo.takenAtText,
                        isVideo = photo.isVideo,
                        durationText = if (photo.isVideo &&
                            photo.durationMs > 0
                        ) {
                            val totalSec = photo.durationMs / 1000
                            "%d:%02d".format(
                                totalSec / 60, totalSec % 60,
                            )
                        } else {
                            null
                        },
                        hasThumbnail = photo.thumbJpeg != null,
                        thumbnailFailed = photo.thumbFailed,
                    )
                },
                scopeText = ui?.detail ?: L10n.t("对方暂未同意，请等待；同意后回传相册…"),
                onPhotoClick = { item ->
                    selectedPhotoId = item.id
                    InteropSessionManager.requestAlbumPhoto(memberDeviceId, item.id)
                },
                onStopViewing = { stop() },
                modifier = Modifier.fillMaxSize(),
                isLoading = ui?.albumLoading == true,
                freeLimitReached = !paidFeaturesUnlocked &&
                    visiblePhotos.size >=
                    PaidFeatureConfig.FREE_ALBUM_PHOTO_LIMIT,
                onUnlockClick = onOpenPaywall,
                onBack = onBack,
                onRetryMissingThumbnails = {
                    InteropSessionManager
                        .requestMissingAlbumThumbs(memberDeviceId)
                },
                thumbnailContent = { item ->
                    val thumb = ui?.albumPhotos
                        ?.firstOrNull { it.id == item.id }?.thumbJpeg
                    if (thumb != null) {
                        // 后台解码：200 张缩略图在主线程逐张解码会卡网格滑动。
                        val bitmap by androidx.compose.runtime
                            .produceState<android.graphics.Bitmap?>(
                                null, thumb,
                            ) {
                            value = kotlinx.coroutines.withContext(
                                kotlinx.coroutines.Dispatchers.IO,
                            ) {
                                BitmapFactory.decodeByteArray(
                                    thumb, 0, thumb.size,
                                )
                            }
                        }
                        val bmp = bitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = item.label,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                },
            )
            }
            }
            // 点图全屏大图：左右滑动/双指缩放/保存到保险库，
            // 旧实现小弹窗 1:1 看不清（见 AlbumPhotoViewerScreen）。
            if (selectedPhotoId != null && ui != null) {
                AlbumPhotoViewerScreen(
                    // 大图左右滑同样只在可见范围内（未付费前6张）。
                    photos = visiblePhotos,
                    initialPhotoId = selectedPhotoId!!,
                    saveAllowed = ui.saveAllowed,
                    onRequestPhoto = { photoId ->
                        InteropSessionManager.requestAlbumPhoto(
                            memberDeviceId, photoId,
                        )
                    },
                    onSaveToVault = { photoId ->
                        InteropSessionManager.saveAlbumPhotoToVault(
                            memberDeviceId, photoId,
                        )
                    },
                    onClose = { selectedPhotoId = null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        InteropFeature.APPS_USAGE -> {
            val snapshot = ui?.appsSnapshot
            fun item(info: app.paralino.android.interop.apps.AppUsageInfo) =
                AppUsageItem(
                    // 观看方二次解析：对方旧包回传包名占位时，
                    // QQ/微信/抖音仍显示中文名，不以包名为主。
                    appName = AppDisplayNames.resolve(
                        info.packageName,
                        sentAppName = info.appName,
                    ),
                    packageName = info.packageName,
                    lastUsedText = if (info.isCurrentForeground) {
                        L10n.t("正在使用")
                    } else if (info.lastTimeUsedMs > 0) {
                        java.text.SimpleDateFormat(
                            "MM-dd HH:mm",
                            java.util.Locale.CHINA,
                        ).format(java.util.Date(info.lastTimeUsedMs))
                    } else {
                        L10n.t("最近未使用")
                    },
                    usageText = L10n.tp(L10n.t("近 7 天 "), (info.totalTimeInForegroundMs / 60000), L10n.t(" 分钟")),
                    usageFraction = 0f,
                    isCurrentForeground = info.isCurrentForeground,
                )
            val maxUsage = snapshot?.recentApps
                ?.maxOfOrNull { it.totalTimeInForegroundMs } ?: 1L
            AppUsageScreen(
                memberName = memberName,
                hasUsagePermission = ui?.appsPermissionGranted != false,
                currentApp = snapshot?.currentForeground?.let { item(it) },
                recentApps = snapshot?.recentApps.orEmpty().map { info ->
                    item(info).copy(
                        usageFraction = if (maxUsage > 0) {
                            info.totalTimeInForegroundMs.toFloat() / maxUsage
                        } else {
                            0f
                        },
                    )
                },
                onStopViewing = { stop() },
                modifier = modifier,
                onBack = onBack,
                errorText = if (snapshot == null) ui?.detail else null,
                onRequestPermission = {
                    InteropSessionManager.requestAppsPermissionGuide(
                        memberDeviceId,
                    )
                },
            )
        }
        InteropFeature.LOCATION -> {
            // 对方位置上高德地图（原源码 MapLibre 组件）：结构化
            // PeerLocationData → PeerMapMarker 约定见 ui/map/PeerMapMarker.kt。
            // 无数据时地图照常可浏览，顶部诊断条说明卡在哪一步。
            Column(modifier = modifier.fillMaxSize()) {
                // 上方经纬度可复制：长按坐标行或点「复制经纬度」，
                // 复制纯坐标「纬度,经度」（与显示数值一致），
                // 粘贴到主页地图搜索框可直接定位。旧版对端只有
                // 纯文本位置时复制整行文本；还没回传时不显示按钮。
                val locationLine = ui?.locationText ?: ui?.detail
                    ?: L10n.t("对方暂未同意，请等待；同意后回传位置…")
                val locationCopyText = ui?.peerLocation?.let { peer ->
                    String.format(
                        java.util.Locale.US,
                        "%.6f,%.6f",
                        peer.lat,
                        peer.lng,
                    )
                } ?: ui?.locationText
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CopyableText(
                        text = locationLine,
                        copyText = locationCopyText.orEmpty(),
                        copyLabel = L10n.t("经纬度"),
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.weight(1f),
                    )
                    if (!locationCopyText.isNullOrBlank()) {
                        CopyTextButton(
                            text = if (ui?.peerLocation != null) {
                                L10n.t("复制经纬度")
                            } else {
                                L10n.t("复制")
                            },
                            copyText = locationCopyText,
                            copyLabel = L10n.t("经纬度"),
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    OwnMapScreen(
                        onBack = onBack,
                        modifier = Modifier.fillMaxSize(),
                        peerMarkers = listOfNotNull(
                            ui?.peerLocation?.toPeerMapMarker(),
                        ),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    TextButton(onClick = { stop() }) { Text(L10n.t("停止查看")) }
                    Spacer(Modifier.width(12.dp))
                    TextButton(onClick = onBack) { Text(L10n.t("返回")) }
                }
            }
        }
        InteropFeature.DEVICE_STATUS, InteropFeature.CLIPBOARD,
        InteropFeature.FILE_SEND, InteropFeature.VOICE_MESSAGE,
        -> {
            ExtrasViewerContent(
                feature = feature,
                memberDeviceId = memberDeviceId,
                memberName = memberName,
                ui = ui,
                onBack = onBack,
                modifier = modifier,
            )
        }
        InteropFeature.SCREEN_LIVE, InteropFeature.CAMERA_FRONT,
        InteropFeature.CAMERA_BACK, InteropFeature.MIC,
        -> {
            // 横竖屏：仅视频观看页放开横屏（麦克风无画面不放开），
            // 离开自动恢复竖屏锁定，见 OrientationPolicy。
            if (feature != InteropFeature.MIC) {
                VideoViewerOrientationEffect()
            }
            // 清晰度档位：初值取本机持久化选择（屏幕/摄像头分开
            // 记），点选即持久化 + 通知对方采集端即时切换。
            // 未付费恒流畅档；付费后取持久化选择（未选过默认档）。
            // paidFeaturesUnlocked 变化（刚开通回来）重新取档并
            // 通知对方采集端，不用退出重进才生效。
            var videoQuality by remember(feature, paidFeaturesUnlocked) {
                mutableStateOf(
                    scope?.let {
                        InteropSessionManager.videoQualityFor(it)
                    } ?: VideoQualityTier.DEFAULT,
                )
            }
            LaunchedEffect(feature, paidFeaturesUnlocked) {
                if (paidFeaturesUnlocked &&
                    feature != InteropFeature.MIC && scope != null
                ) {
                    val tier =
                        InteropSessionManager.videoQualityFor(scope)
                    videoQuality = tier
                    InteropSessionManager.setVideoQuality(
                        memberDeviceId, scope, tier,
                    )
                }
            }
            val connectionState = when {
                ui == null -> ViewerConnectionState.WAITING_CONSENT
                ui.phase == OutgoingPhase.WAITING ->
                    ViewerConnectionState.WAITING_CONSENT
                ui.phase == OutgoingPhase.REJECTED ->
                    ViewerConnectionState.REJECTED
                ui.phase == OutgoingPhase.EXPIRED ->
                    ViewerConnectionState.EXPIRED
                ui.phase == OutgoingPhase.STOPPED ||
                    ui.phase == OutgoingPhase.FAILED ->
                    ViewerConnectionState.STOPPED
                ui.viewerState == "connected" -> ViewerConnectionState.LIVE
                else -> ViewerConnectionState.CONNECTING
            }
            ViewerScreen(
                feature = feature,
                memberName = memberName,
                connectionState = connectionState,
                elapsedSeconds = ui?.startedAtMs?.takeIf { it > 0 }?.let {
                    ((System.currentTimeMillis() - it) / 1000).coerceAtLeast(0)
                } ?: 0L,
                onStop = { stop() },
                modifier = modifier,
                onBack = onBack,
                videoQuality = if (feature == InteropFeature.MIC) {
                    null
                } else {
                    videoQuality
                },
                onVideoQualityChange = if (
                    feature == InteropFeature.MIC || scope == null
                ) {
                    null
                } else {
                    { tier ->
                        // 未付费高档不切换（ViewerScreen 已带锁
                        // 分流，此处第二道守卫）；付费自由选择。
                        if (!paidFeaturesUnlocked &&
                            tier != VideoQualityTier.SMOOTH
                        ) {
                            onOpenPaywall()
                        } else {
                            videoQuality = tier
                            InteropSessionManager.setVideoQuality(
                                memberDeviceId, scope, tier,
                            )
                        }
                    }
                },
                videoQualityLocked = !paidFeaturesUnlocked,
                onLockedVideoQualityClick = onOpenPaywall,
                // 保险库录制：屏幕/摄像头画面+声音、麦克风录音
                // 保存均已接通。未同意保存时点按由会话层明示拒绝。
                isRecording = ui?.recording == true,
                recordingElapsedSeconds = ui?.recordingStartedAtMs
                    ?.takeIf { it > 0 }?.let {
                        ((System.currentTimeMillis() - it) / 1000)
                            .coerceAtLeast(0)
                    } ?: 0L,
                // 阶段64：传开始时间戳，观看页内部走秒刷新，
                // 摄像头/屏幕录制时长不再停在 00:00。
                sessionStartedAtMs = ui?.startedAtMs ?: 0L,
                recordingStartedAtMs = ui?.recordingStartedAtMs ?: 0L,
                onToggleRecording = if (scope == null) {
                    null
                } else {
                    {
                        if (ui?.recording == true) {
                            InteropSessionManager.stopVaultRecording(
                                memberDeviceId, scope,
                            )
                        } else {
                            InteropSessionManager.startVaultRecording(
                                memberDeviceId, scope,
                            )
                        }
                    }
                },
                videoContent = if (feature == InteropFeature.MIC) {
                    null
                } else {
                    {
                        RemoteVideoView(
                            memberDeviceId = memberDeviceId,
                            scope = scope,
                        )
                    }
                },
            )
        }
    }
}

/**
 * WebRTC 远端画面渲染：SurfaceViewRenderer 注入管理器的远端轨。
 *
 * 闪退防护（观看端）：
 * - EGL 上下文必须与解码器工厂共用（InteropSessionManager.
 *   remoteVideoEglContext），旧实现单独 EglBase.create()，
 *   解码纹理在渲染上下文无效，轻则黑屏重则 native 崩溃；
 * - 渲染器创建/init 全兜底，失败界面中文明示，不在组合期抛错闪退；
 * - 退出时先解绑 sink（removeSink）再 release，旧实现只 attach null
 *   不解绑，远端轨继续把帧喂给已 release 的渲染器直接崩；
 * - Peer 还没建时 sink 由管理器暂存，建好自动接上（不再黑屏）。
 */
@Composable
private fun RemoteVideoView(memberDeviceId: String, scope: ConsentScope?) {
    if (scope == null) return
    val context = LocalContext.current
    val renderer = remember(memberDeviceId, scope) {
        // 渲染器 init 是 native 危险点：先落面包屑，闪退后崩溃
        // 日志能指出死在观看端渲染初始化。EGL 上下文与解码器
        // 共用；为 null 时工厂已降软件解码，渲染器自建上下文
        // 接 I420 帧，不拿硬件纹理硬上。
        app.paralino.android.interop.crash.CrashLog
            .breadcrumb(L10n.t("观看端渲染器初始化"))
        runCatching {
            // 顺序铁律：先取 EGL 上下文（触发 WebRTC 工厂初始化、
            // 主线程加载 native 库、Java 层预检），成功后再建渲染器。
            // 旧实现先建 SurfaceViewRenderer 再在 init 参数里触发
            // native 加载，加载失败/闪退时渲染器已半初始化。
            // 初始化失败在此抛中文原因，走下方 onFailure 明示，不闪退。
            val eglContext = InteropSessionManager.remoteVideoEglContext()
            org.webrtc.SurfaceViewRenderer(context).also { view ->
                view.init(
                    eglContext,
                    // 首帧/分辨率回调落崩溃日志：下次真机若仍
                    // 黑屏，可区分「帧没到渲染器」与「帧到了
                    // 但 Surface 没显示」两类根因，不再盲猜。
                    object : org.webrtc.RendererCommon.RendererEvents {
                        override fun onFirstFrameRendered() {
                            app.paralino.android.interop.crash.CrashLog
                                .note(L10n.t("远端画面首帧已渲染"))
                        }

                        override fun onFrameResolutionChanged(
                            videoWidth: Int,
                            videoHeight: Int,
                            rotation: Int,
                        ) {
                            app.paralino.android.interop.crash.CrashLog
                                .note(
                                    L10n.t("远端画面分辨率 ") +
                                        "${videoWidth}x$videoHeight" +
                                        L10n.tp(L10n.t(" 旋转"), (rotation)),
                                )
                        }
                    },
                )
                view.setEnableHardwareScaler(true)
                if (scope == ConsentScope.CAMERA_FRONT) {
                    view.setMirror(true)
                }
            }
        }.onSuccess {
            app.paralino.android.interop.crash.CrashLog
                .stageDone(L10n.t("观看端渲染器初始化"))
        }.onFailure { error ->
            app.paralino.android.interop.crash.CrashLog.note(
                L10n.tp(L10n.t("观看端渲染器初始化失败："), (error.message ?: error.javaClass.simpleName)),
            )
        }.getOrNull()
    }
    if (renderer == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = L10n.t("画面显示初始化失败（设备可能不支持），") +
                    L10n.t("请停止后重新请求或重启应用"),
                style = MaterialTheme.typography.body2,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        return
    }
    DisposableEffect(memberDeviceId, scope, renderer) {
        InteropSessionManager.attachRemoteVideoSink(
            memberDeviceId,
            scope,
            renderer,
        )
        onDispose {
            // 身份核对解绑：防旧渲染器迟到 dispose 误清
            // 新渲染器绑定；先解绑（removeSink）再 release。
            InteropSessionManager.detachRemoteVideoSink(
                memberDeviceId,
                scope,
                renderer,
            )
            runCatching { renderer.release() }
        }
    }
    AndroidView(
        factory = { renderer },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun InteropMemberRow(
    name: String,
    onClick: () -> Unit,
    contactKeys: List<String> = emptyList(),
    onlineSuffix: Boolean = false,
) {
    // 本地备注/头像（任务 2）：name 是原名，行内显示备注优先。
    val context = LocalContext.current
    val contactStore = remember(context) {
        ContactProfileStore(context.applicationContext)
    }
    val contactVersion by ContactProfileStore.versionFlow.collectAsState()
    val displayName = run {
        check(contactVersion >= 0) // 读版本号，备注改完触发重组
        ContactDisplay.resolveName(contactStore.remark(contactKeys), name)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.08f),
                shape = RoundedCornerShape(20.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContactAvatar(
            displayName = displayName,
            avatarFile = contactStore.avatarFile(contactKeys),
            size = 44.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName +
                    if (onlineSuffix) L10n.t("（在线）") else "",
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = L10n.t("对方同意后才能查看"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = CoreAppIcons.ChevronRight.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
        )
    }
}

@Composable
private fun InteropHostHint(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = CoreAppIcons.ShieldLock.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = interopAccentContent(),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                lineHeight = 20.sp,
            ),
        )
    }
}

/**
 * 群组详情底部「互通」入口卡。风格与互通面板一致（surface 卡、accent 图标块），
 * 文案中文明示对方同意与付费项，不误导为可直接查看。
 */
@Composable
fun InteropEntryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(AppColors.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.Communication.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = interopAccentContent(),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = L10n.t("互通"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
            Text(
                text = L10n.t("对方同意后才能查看"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = CoreAppIcons.ChevronRight.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
        )
    }
}

/** 账号卡未接线时的说明弹窗文案（接线后由 onAccountClick 真实跳转替代）。 */
private fun accountNoticeText(state: AccountEntryUiState): String = when (state) {
    AccountEntryUiState.LoggedOut ->
        L10n.t("登录 / 注册（手机号或邮箱 + 密码）：注册可选填邀请码") +
            L10n.t("（ML 开头，只用于付费减免，与设备绑定无关）。") +
            L10n.t("登录后账号手机号可自动预填到绑定页。账号页接线中，暂不能打开。")
    is AccountEntryUiState.LoggedIn ->
        L10n.tp(L10n.t("已登录 "), (state.maskedIdentifier), L10n.t("。登录只是确认身份，")) +
            L10n.t("不自动开通互通授权：第一次申请时弹窗授权，点「同意」一次") +
            L10n.t("开通全部 12 项功能和保存，之后申请直接进入、不再逐项弹应用") +
            L10n.t("同意窗；逐项关闭或撤销后该项需重新授权。截屏/实时屏幕仍每次") +
            L10n.t("弹安卓系统确认，通话仍每次亲手接听。")
}

/**
 * 长期授权保存失败重试按钮：仅保存失败待重试时出现，
 * 点后重走保存全链路（签名/落盘/同步），成功自动消失。
 */
@Composable
private fun StandingRetryButton(retryPeerId: String?) {
    if (retryPeerId.isNullOrBlank()) return
    TextButton(
        onClick = { InteropSessionManager.retryStandingSave(retryPeerId) },
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        Text(L10n.t("重试保存长期授权"), color = AppColors.accentDark)
    }
}
