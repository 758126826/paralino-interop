package app.paralino.android.interop.ui.account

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.parity.DeviceStatusReporter
import app.paralino.android.interop.parity.OfflineSync
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.billing.PaywallRoute
import app.paralino.android.interop.ui.invite.InviteHostScreen
import app.paralino.android.interop.ui.billing.rememberPaidFeaturesUnlockedState
import app.paralino.android.interop.ui.borrowed.SosHomeSection
import app.paralino.android.interop.ui.parity.FeatureParityScreen
import app.paralino.core.ui.theme.AppColors

/**
 * 自有账号主壳（第十七阶段）：自有会话有效、但上游数据层
 * （群组/位置）尚未就绪时的主界面落点。
 *
 * 门控口径：进不进主界面只看自有会话（AccountSession），
 * 上游账号状态不再决定进出。新用户在自有服务器注册后直接
 * 落到这里，不跳上游登录、不崩溃；群组/位置等功能给中文
 * 空状态说明，等自有数据层接通后替换为真实列表。
 *
 * 游客版（第二十二阶段，[isGuest]=true、无会话）：显示「游客模式」、
 * 地图卡（中国默认浏览说明）、互通功能面板卡（八项功能可见，
 * 点击任一提示先注册/登录并可跳账号页）、「注册/登录」入口与
 * 「退出游客模式」。游客只浏览，不创建账号、不上传任何信息；
 * 绑定/邀请/付费/互通请求一律拦截到注册/登录。
 *
 * 第二十四阶段三卡真实落点：群组卡 → [onGroupsClick]（自有群组页）、
 * 位置共享卡 → [onMapClick]（真实高德地图页）、互通卡 →
 * [onInteropClick]（互通面板宿主）。登录用户三卡直达；游客点
 * 地图直达地图页浏览，点群组/互通（含八项任一）弹注册/登录
 * 提示并可跳账号页。所有卡片可点、有「点这里进入」反馈文案，
 * 不放死按钮；退出登录/退出游客模式保持可用。
 */
@Composable
fun OwnMainShellScreen(
    maskedIdentifier: String,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
    isGuest: Boolean = false,
    onRegisterLoginClick: () -> Unit = {},
    onExitGuestMode: () -> Unit = {},
    onGroupsClick: () -> Unit = {},
    onMapClick: () -> Unit = {},
    onInteropClick: () -> Unit = {},
    onOnboardingClick: () -> Unit = {},
    onSocialClick: () -> Unit = {},
) {
    // 回主壳即补发离线队列（断网时存的设置/位置/状态）并
    // 自动上报本机设备状态（电量/充电，内部节流与开关判定）。
    val shellContext = LocalContext.current
    LaunchedEffect(isGuest) {
        if (!isGuest) {
            OfflineSync.flushQueueAsync(shellContext.applicationContext)
            DeviceStatusReporter.maybeReport(shellContext.applicationContext)
        }
    }
    // 游客点击互通功能时的拦截提示（功能名），null 不弹窗。
    var guestBlockedFeature by remember { mutableStateOf<String?>(null) }
    // 功能对照补齐页（位置历史/地点/隐私区/电量/个人空间等）：
    // 主壳内部切换，不新增导航路由，避免与互通流程文件冲突。
    var showParity by remember { mutableStateOf(false) }
    if (showParity && !isGuest) {
        FeatureParityScreen(onBack = { showParity = false }, modifier = modifier)
        return
    }
    // 主壳底部低调付费入口：已登录直达完整付费页，游客先拦到注册/登录。
    var showPaywall by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    if (showInvite && !isGuest) {
        InviteHostScreen(
            onBack = { showInvite = false },
            modifier = modifier,
        )
        return
    }
    var paywallRefreshKey by remember { mutableStateOf(0) }
    val paidUnlocked by rememberPaidFeaturesUnlockedState(paywallRefreshKey)
    if (showPaywall && !isGuest) {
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
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Text(
            text = "My Love",
            style = MaterialTheme.typography.h5.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        if (isGuest) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.accent.copy(alpha = 0.18f))
                        .border(
                            1.dp,
                            AppColors.accent.copy(alpha = 0.55f),
                            RoundedCornerShape(percent = 50),
                        )
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = L10n.t("游客模式"),
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = L10n.t("未注册 · 只浏览，不上传任何信息"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
            }
            Spacer(Modifier.height(20.dp))

            ClickableShellCard(
                title = L10n.t("群组"),
                body = L10n.t("创建群组、邀请家人加入。游客模式不能使用群组，") +
                    L10n.t("点这里会提示先注册/登录。"),
                actionHint = L10n.t("点这里进入"),
                onClick = { guestBlockedFeature = L10n.t("群组") },
            )
            Spacer(Modifier.height(12.dp))
            ClickableShellCard(
                title = L10n.t("位置共享"),
                body = L10n.t("真实高德地图，默认显示中国范围，可自由浏览。") +
                    L10n.t("游客模式只看地图，不上传你的位置；注册并与家人") +
                    L10n.t("互相确认后，对方位置才会显示在地图上。"),
                actionHint = L10n.t("点这里看地图"),
                onClick = onMapClick,
            )
            Spacer(Modifier.height(12.dp))

            // 互通功能面板卡：八项功能全部可见，游客点击任一拦截提示。
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                elevation = 1.dp,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { guestBlockedFeature = L10n.t("互通") }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = L10n.t("互通"),
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = L10n.t("点这里进入 ›"),
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = AppColors.accentDark,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = L10n.t("绑定对方设备后，在对方同意下使用。游客可先看") +
                            L10n.t("有哪些功能；绑定、邀请、付费和互通请求需先注册/登录。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
                    )
                    Spacer(Modifier.height(12.dp))
                    InteropFeature.entries.chunked(2).forEach { rowFeatures ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            rowFeatures.forEachIndexed { index, feature ->
                                if (index > 0) Spacer(Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            AppColors.accent.copy(alpha = 0.10f),
                                        )
                                        .border(
                                            1.dp,
                                            AppColors.accent.copy(alpha = 0.35f),
                                            RoundedCornerShape(14.dp),
                                        )
                                        .clickable {
                                            guestBlockedFeature = feature.title
                                        }
                                        .padding(
                                            horizontal = 12.dp,
                                            vertical = 10.dp,
                                        ),
                                ) {
                                    Text(
                                        text = feature.title,
                                        style = MaterialTheme.typography.body1.copy(
                                            fontWeight = FontWeight.Bold,
                                        ),
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = feature.description,
                                        style = MaterialTheme.typography.body2,
                                        color = MaterialTheme.colors.onSurface
                                            .copy(alpha = 0.68f),
                                    )
                                }
                            }
                            if (rowFeatures.size == 1) {
                                Spacer(Modifier.width(10.dp))
                                Spacer(Modifier.weight(1f))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // 社交专区独立卡（与家人互通分开）：游客拦截注册。
            ClickableShellCard(
                title = L10n.t("社交专区"),
                body = L10n.t("消息、通讯录、朋友圈、短视频、频道，微信式单独界面。") +
                    L10n.t("游客模式不能使用，点这里会提示先注册/登录。"),
                actionHint = L10n.t("点这里进入"),
                onClick = { guestBlockedFeature = L10n.t("社交专区") },
            )
            Spacer(Modifier.height(12.dp))
            // 功能说明重看（第二十五阶段）：游客也可直接看，不拦截。
            ClickableShellCard(
                title = L10n.t("法律告知"),
                body = L10n.t("详细图文讲清注册、建群、位置、互通同意、") +
                    L10n.t("SOS、围栏、保险库与隐私打码，随时可重看。"),
                actionHint = L10n.t("点这里查看"),
                onClick = onOnboardingClick,
            )
            Spacer(Modifier.height(12.dp))
            ClickableShellCard(
                title = L10n.t("更多功能"),
                body = L10n.t("位置历史、地点围栏、隐私区、假位置修正、电量提醒、") +
                    L10n.t("设备状态、个人空间、通知与共享设置。游客模式不能使用，") +
                    L10n.t("点这里会提示先注册/登录。"),
                actionHint = L10n.t("点这里进入"),
                onClick = { guestBlockedFeature = L10n.t("更多功能") },
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onRegisterLoginClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(text = L10n.t("注册/登录"), fontSize = 15.sp)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onExitGuestMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = L10n.t("退出游客模式"), fontSize = 15.sp)
            }
        } else {
            Text(
                text = L10n.tp(L10n.t("已登录："), (maskedIdentifier)),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
            )
            Spacer(Modifier.height(20.dp))

            // 第三十五阶段：接收方 SOS 红卡 + 主页轨迹入口，
            // 挂主页顶部（群组卡上方）；游客分支不挂。
            SosHomeSection()
            // 群聊入口/对话框只挂地图主页，本页不显示、不挡操作；
            // 新消息未读徽标在地图主页群聊入口与群组页对应群卡。
            Spacer(Modifier.height(12.dp))

            ClickableShellCard(
                title = L10n.t("群组"),
                body = L10n.t("创建群组、把邀请码发给家人，或输入邀请码加入。") +
                    L10n.t("群组与成员都在自己的服务器上。"),
                actionHint = L10n.t("点这里进入"),
                onClick = onGroupsClick,
            )
            Spacer(Modifier.height(12.dp))
            ClickableShellCard(
                title = L10n.t("位置共享"),
                body = L10n.t("真实高德地图，默认显示中国范围，可查看本机位置；") +
                    L10n.t("互相确认的家人位置接通后会显示在地图上。"),
                actionHint = L10n.t("点这里看地图"),
                onClick = onMapClick,
            )
            Spacer(Modifier.height(12.dp))
            ClickableShellCard(
                title = L10n.t("互通"),
                body = L10n.t("选一位群组成员或好友，在对方同意下查看") +
                    L10n.t("相册、屏幕、摄像头等；收费只在点开需要的付费服务时提示。"),
                actionHint = L10n.t("点这里进入"),
                onClick = onInteropClick,
            )
            Spacer(Modifier.height(12.dp))
            // 社交专区独立卡（与家人互通分开，不进功能网格）。
            ClickableShellCard(
                title = L10n.t("社交专区"),
                body = L10n.t("消息、通讯录、朋友圈、短视频、频道，微信式单独界面；") +
                    L10n.t("家人位置、相册、摄像头仍在上方互通里。"),
                actionHint = L10n.t("点这里进入"),
                onClick = onSocialClick,
            )
            Spacer(Modifier.height(12.dp))
            // 功能说明重看（第二十五阶段）：登录用户随时可重看。
            ClickableShellCard(
                title = L10n.t("法律告知"),
                body = L10n.t("详细图文讲清注册、建群、位置、互通同意、") +
                    L10n.t("SOS、围栏、保险库与隐私打码，随时可重看。"),
                actionHint = L10n.t("点这里查看"),
                onClick = onOnboardingClick,
            )
            Spacer(Modifier.height(12.dp))
            ClickableShellCard(
                title = L10n.t("更多功能"),
                body = L10n.t("位置历史、地点围栏（到达/离开提醒）、隐私区、") +
                    L10n.t("假位置修正、电量提醒、设备状态、个人空间、通知设置、") +
                    L10n.t("共享时长/精度、群管理与头像昵称，都在自己的服务器上。"),
                actionHint = L10n.t("点这里进入"),
                onClick = { showParity = true },
            )
            Spacer(Modifier.height(24.dp))
            OutlinedButton(
                onClick = onLogout,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = L10n.t("退出登录"), fontSize = 15.sp)
            }
        }
    }

    guestBlockedFeature?.let { featureTitle ->
        AlertDialog(
            onDismissRequest = { guestBlockedFeature = null },
            title = { Text(L10n.t("先注册/登录")) },
            text = {
                Text(
                    L10n.tp(L10n.t("游客模式不能使用「"), (featureTitle), L10n.t("」。群组、绑定对方设备、")) +
                        L10n.t("邀请好友、付费开通和互通请求都需要先注册/登录；") +
                        L10n.t("注册后第一次申请时对方弹窗授权，同意一次开通全部功能，之后申请直接进入。地图可直接浏览，") +
                        L10n.t("游客浏览不会创建账号，也不会上传任何信息。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestBlockedFeature = null
                        onRegisterLoginClick()
                    },
                ) { Text(L10n.t("去注册/登录")) }
            },
            dismissButton = {
                TextButton(onClick = { guestBlockedFeature = null }) {
                    Text(L10n.t("先看看"))
                }
            },
        )
    }
}

@Composable
private fun ClickableShellCard(
    title: String,
    body: String,
    actionHint: String,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "$actionHint ›",
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = AppColors.accentDark,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
            )
        }
    }
}
