package app.paralino.android.interop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.account.AccountEntryCard
import app.paralino.android.interop.ui.account.AccountEntryUiState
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
 * 门禁保持：面板传 paidFeaturesUnlocked=false —— 付费四项（屏幕/截屏/
 * 前置/后置摄像头）锁 + ¥50 角标保留，点击只弹说明，不发起请求；
 * 免费项点击同样只弹「对方同意后才能查看」说明。真实发起流程
 * （PaywallGate → consent.request → 对方弹窗/常设授权 → 系统弹窗）
 * 待信令/权益接线后替换 [notice] 弹窗，见 WIRING_STAGE8C.md。
 * 本页不产生任何访问，不绕过同意、付费、屏蔽任一门禁。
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
 */
@Composable
fun InteropPanelHostScreen(
    groupId: String,
    onBack: () -> Unit,
    vm: GroupDetailViewModel = koinViewModel { parametersOf(groupId) },
    accountEntryState: AccountEntryUiState = AccountEntryUiState.LoggedOut,
    onAccountClick: (() -> Unit)? = null,
    onAccountLogoutClick: (() -> Unit)? = null,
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
        guestNotice = "游客模式不能使用「$actionTitle」。绑定对方设备、" +
            "邀请好友、付费开通和互通请求都需要先注册/登录；" +
            "不会为游客创建账号，也不会发送任何注册信息。"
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
            InteropPanelScreen(
                memberName = member.second,
                memberSubtitle = "互通确认 · 对方同意后才能查看",
                statuses = emptyList(),
                paidFeaturesUnlocked = false,
                onPaidFeatureLockedClick = { feature ->
                    if (guestWithoutSession) {
                        guestBlock(feature.title)
                    } else {
                        notice = "「${feature.title}」是付费功能，¥50 一次性解锁后才能发起。" +
                            "买的是本机使用权，对方仍需同意后才能查看。"
                    }
                },
                onFeatureClick = { feature ->
                    if (guestWithoutSession) {
                        guestBlock(feature.title)
                    } else {
                        notice = "「${feature.title}」需要对方同意：${feature.consentDetail}" +
                            "发起请求功能接线中，本页暂不发送请求。"
                    }
                },
                onStopFeature = { },
                // TODO 接线：邀请页（ui/invite/InviteScreen）+ InviteClient 拉
                // /invite/my-code、/invite/status 后替换本说明弹窗为真实跳转，
                // 并把 inviteDiscountText 填为「已减 ¥X · 应付 ¥Y」。
                // 邀请与绑定严格区分：邀请码（ML 开头）只用于减免；
                // 绑定对方设备走 ui/bind/BindDeviceScreen + BindClient，
                // 输入对方手机号查找、对方确认后绑定，不用邀请码。
                onInviteClick = {
                    if (guestWithoutSession) {
                        guestBlock("邀请好友减免")
                    } else notice = "邀请好友减免（邀请码 ML 开头）：邀请一人减 ¥2，" +
                        "邀满 25 人免费开通；好友填你的邀请码并完成配对后计入。" +
                        "邀请码只用于减免，不能绑定设备；绑定设备请用「绑定对方设备」" +
                        "输入对方手机号。邀请页接线中，暂不能打开。"
                },
                // TODO 接线：绑定页（ui/bind/BindDeviceScreen）+ BindClient
                // （/device/bind-phone、/device/lookup-by-phone、/bind/＊）
                // 后替换本说明弹窗为真实跳转，并把 bindDeviceText 填为
                // 「已绑定 N 台设备」等状态文案。
                onBindDeviceClick = {
                    if (guestWithoutSession) {
                        guestBlock("绑定对方设备")
                    } else notice = "绑定对方设备（输入手机号）：不用邀请码，" +
                        "手机号只是查找对方设备，对方在自己手机上点「同意」后才绑上，" +
                        "知道号码也不能冒充。绑定成功不自动开通互通授权，" +
                        "授权在常设授权里设置。绑定页接线中，暂不能打开。"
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
                        notice = "退出登录接线中，暂不能退出。"
                    }
                },
                onBack = { selectedMember = null },
                modifier = Modifier.padding(padding),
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
                    text = "互通",
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "选择一位成员。每一项都要对方点「同意」后才会开始，" +
                        "没有静默查看；屏幕与摄像头为 ¥50 付费功能。",
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        lineHeight = 20.sp,
                    ),
                )
                Spacer(Modifier.height(16.dp))

                if (guestWithoutSession) {
                    InteropHostHint(
                        "游客模式：可浏览互通功能介绍。绑定、邀请、付费和" +
                            "互通请求需先注册/登录，点击时会提示并可跳账号页。",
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
                            notice = "退出登录接线中，暂不能退出。"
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
                            InteropHostHint("这个群组里还没有其他成员，先邀请成员加入。")
                        } else {
                            others.forEach { memberState ->
                                InteropMemberRow(
                                    name = memberState.name,
                                    onClick = {
                                        selectedMember =
                                            memberState.memberId to memberState.name
                                    },
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                    is Payload.Error -> InteropHostHint("成员加载失败，返回后重试。")
                    else -> InteropHostHint("正在加载成员…")
                }
            }
        }
    }

    notice?.let { text ->
        AlertDialog(
            onDismissRequest = { notice = null },
            title = { Text("互通确认") },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { notice = null }) { Text("知道了") }
            },
        )
    }

    guestNotice?.let { text ->
        AlertDialog(
            onDismissRequest = { guestNotice = null },
            title = { Text("先注册/登录") },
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
                ) { Text("去注册/登录") }
            },
            dismissButton = {
                TextButton(onClick = { guestNotice = null }) { Text("返回") }
            },
        )
    }
}

@Composable
private fun InteropMemberRow(name: String, onClick: () -> Unit) {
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
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    brush = androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(AppColors.accent, AppColors.accentDark),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name.trim().take(1).ifEmpty { "?" },
                style = MaterialTheme.typography.subtitle1.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "对方同意后才能查看 · 屏幕/摄像头 ¥50",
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
                text = "互通",
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
            Text(
                text = "对方同意后才能查看 · 屏幕/摄像头 ¥50",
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
        "登录 / 注册（手机号或邮箱 + 密码）：注册可选填邀请码" +
            "（ML 开头，只用于付费减免，与设备绑定无关）。" +
            "登录后账号手机号可自动预填到绑定页。账号页接线中，暂不能打开。"
    is AccountEntryUiState.LoggedIn ->
        "已登录 ${state.maskedIdentifier}。登录只是确认身份，" +
            "不自动开通互通授权，查看对方内容仍要对方同意。"
}
