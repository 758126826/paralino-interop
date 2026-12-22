package app.paralino.android.interop.ui.group

import app.paralino.android.utils.L10n

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.group.CreatedOwnGroup
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.group.OwnAccountDevice
import app.paralino.android.interop.group.OwnGroupMember
import app.paralino.core.ui.theme.AppColors
import app.paralino.android.interop.chat.ChatPinStore
import app.paralino.android.interop.chat.ChatPinning
import app.paralino.android.interop.chat.GroupChatStore
import app.paralino.android.interop.chat.GroupChatSync
import app.paralino.android.interop.ui.CopyableText
import app.paralino.android.interop.ui.chat.GroupChatUnreadBadge
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.android.interop.contact.ContactProfileStore
import app.paralino.android.interop.contact.AvatarChange
import app.paralino.android.interop.ui.contact.ContactAvatar
import app.paralino.android.interop.ui.qr.QrCodeImage
import app.paralino.android.interop.ui.qr.QrInviteCodec
import app.paralino.android.interop.ui.qr.QrScanDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import app.paralino.android.interop.ui.contact.ContactProfileEditDialog
import app.paralino.android.interop.ui.standing.StandingGrantHostScreen
import app.paralino.android.ui.map.SharingStatusCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 自有群组页（第二十四阶段）：创建群组、邀请码加入、我的群组、
 * 成员列表、退出群组，全部走 relay /group/（[ServerConfig.groupClient]，
 * 设备令牌由客户端经 /device/register 取得）。
 *
 * 中文 UI、白玉嫩粉（AppColors）。每个按钮都有反馈：忙碌转圈、
 * 成功/失败中文提示条、邀请码可复制；失败不崩溃、可重试。
 * 邀请码只在创建成功时显示一次（服务器只存哈希），页面明示。
 */
@Composable
fun OwnGroupsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // 点成员（非本人）进其互通面板；null 时成员行不可点。
    onMemberClick: ((deviceId: String, memberName: String) -> Unit)? = null,
    // 好友入口（搜索添加/申请/好友列表）；null 时不展示好友卡。
    onFriendsClick: (() -> Unit)? = null,
    // 对方当前状态卡：直接进选择成员；null 时卡点击无动作兜底。
    onPeerStatusClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val client = remember(context) { ServerConfig.groupClient(context.applicationContext) }
    val scope = rememberCoroutineScope()

    var groups by remember { mutableStateOf<List<OwnGroup>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var created by remember { mutableStateOf<CreatedOwnGroup?>(null) }
    var expandedGroupId by remember { mutableStateOf<String?>(null) }
    var membersByGroup by remember {
        mutableStateOf<Map<String, List<OwnGroupMember>>>(emptyMap())
    }
    var membersLoadingGroupId by remember { mutableStateOf<String?>(null) }
    var membersErrorByGroup by remember {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    var leaveTarget by remember { mutableStateOf<OwnGroup?>(null) }
    // 任务 B：我的设备（旧设备清理）状态。
    var accountDevices by remember {
        mutableStateOf<List<OwnAccountDevice>>(emptyList())
    }
    var devicesError by remember { mutableStateOf<String?>(null) }
    var devicesLoading by remember { mutableStateOf(false) }
    var removeDeviceTarget by remember { mutableStateOf<OwnAccountDevice?>(null) }
    var standingTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 群聊未读提示：入口/对话框只在地图主页，本页只在对应群组
    // 卡上提示新消息几条（徽标数字），不挂群聊界面挡操作。
    var chatUnreadByGroup by remember {
        mutableStateOf<Map<String, Int>>(emptyMap())
    }
    val chatStore = remember(context) {
        GroupChatStore(context.applicationContext)
    }
    // 群组置顶（任务 F）：本机顺序，置顶群排列表最前，
    // 与群聊选群列表同一份记录。
    val pinStore = remember(context) {
        ChatPinStore(context.applicationContext)
    }
    var pinnedGroups by remember {
        mutableStateOf(pinStore.pinnedGroups())
    }
    // 本地备注/头像（任务 2）：长期授权入口标题也用备注名。
    val contactStore = remember(context) {
        ContactProfileStore(context.applicationContext)
    }

    fun showMessage(text: String, isError: Boolean) {
        message = text
        messageIsError = isError
    }

    fun refreshDevices() {
        scope.launch {
            devicesLoading = true
            when (val result = client.myAccountDevices()) {
                is GroupResult.Success -> {
                    accountDevices = result.data
                    devicesError = null
                }
                is GroupResult.Failed -> devicesError = result.message
            }
            devicesLoading = false
        }
    }

    fun refreshGroups(showLoading: Boolean = true) {
        scope.launch {
            if (showLoading) loading = true
            when (val result = client.listGroups()) {
                is GroupResult.Success -> {
                    groups = result.data
                    loadError = null
                    loading = false
                    // 任务 B：身份冲突自愈发生过就明示一次，不静默。
                    client.consumeIdentityRecoveryMessage()?.let { recovery ->
                        showMessage(recovery, isError = false)
                        refreshDevices()
                    }
                }
                is GroupResult.Failed -> {
                    loading = false
                    // 列表为空时在列表区明示失败可重试，不误报
                    // 「还没有群组」；已有旧列表则保留并提示条说明。
                    loadError = result.message
                    if (groups.isNotEmpty()) {
                        showMessage(
                            L10n.tp(L10n.t("刷新失败，显示的是上次的列表："), (result.message)),
                            isError = true,
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(client) {
        refreshGroups()
        refreshDevices()
    }

    // 群聊未读同步：每 30 秒增量拉各群消息兜底，每 3 秒读本机
    // 未读数上卡——WS 提示落盘的新消息很快在对应群组卡上
    // 提示新消息几条，不等网络轮询。
    LaunchedEffect(groups) {
        var tick = 0
        while (true) {
            if (tick % 10 == 0) {
                for (group in groups) {
                    GroupChatSync.syncGroup(
                        context.applicationContext, group.groupId,
                    )
                }
            }
            val me = runCatching { client.myDeviceId() }.getOrNull()
            chatUnreadByGroup = groups.associate {
                it.groupId to chatStore.unreadCount(it.groupId, me)
            }
            tick += 1
            delay(3_000L)
        }
    }

    val standing = standingTarget
    if (standing != null) {
        StandingGrantHostScreen(
            peerDeviceId = standing.first,
            peerName = standing.second,
            onBack = { standingTarget = null },
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(L10n.t("← 返回"), fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
            Text(
                text = L10n.t("群组"),
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("创建群组后把邀请码发给家人，对方输入邀请码即可加入。") +
                L10n.t("群组数据只存在自己的服务器上。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(16.dp))

        // 对方当前状态入口（阶段51 补挂）：原先只在功能宫格里，
        // 宫格只出现在主页无群组空状态与群组选择弹层，已有
        // 群组的用户日常走本页根本找不到状态界面。本页是
        // 已登录才进的真实群组页（导航层游客拦截），顶部挂
        // 自订阅版：已授权对方海拔/移动/行为推测/品牌标识
        // 与会话计数实时、点开明细、可一键全部停止；无授权
        // 不显示推测。
        SharingStatusCard(onSelectMember = { onPeerStatusClick?.invoke() })
        Spacer(Modifier.height(14.dp))

        // 好友入口：不用先建群组，搜对方手机号/邮箱添加好友，
        // 对方同意后点好友直接申请共享（仍须对方同意/常设授权）。
        if (onFriendsClick != null) {
            SectionCard(title = L10n.t("好友")) {
                Text(
                    text = L10n.t("搜索对方注册手机号/邮箱添加好友，对方同意后") +
                        L10n.t("点好友就能直接申请共享，不用先建群组。"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onFriendsClick,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = AppColors.accentDark,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(L10n.t("搜索添加好友 / 好友列表"), fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        message?.let { text ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (messageIsError) {
                            AppColors.roseLight
                        } else {
                            AppColors.accent.copy(alpha = 0.16f)
                        },
                    )
                    .border(
                        1.dp,
                        if (messageIsError) AppColors.rose else AppColors.accent,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(text = text, style = MaterialTheme.typography.body2)
            }
            Spacer(Modifier.height(14.dp))
        }

        // ---- 创建群组 ----
        SectionCard(title = L10n.t("创建群组")) {
            OutlinedTextField(
                value = newGroupName,
                onValueChange = { newGroupName = it },
                label = { Text(L10n.t("群组名称")) },
                placeholder = { Text(L10n.t("例如：一家人")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    if (newGroupName.isBlank()) {
                        showMessage(L10n.t("先填群组名称，再点创建"), isError = true)
                    } else {
                        scope.launch {
                            busy = true
                            when (val result = client.createGroup(newGroupName)) {
                                is GroupResult.Success -> {
                                    created = result.data
                                    newGroupName = ""
                                    showMessage(
                                        L10n.tp(L10n.t("群组「"), (result.data.group.name), L10n.t("」创建成功")),
                                        isError = false,
                                    )
                                    refreshGroups(showLoading = false)
                                }
                                is GroupResult.Failed ->
                                    showMessage(result.message, isError = true)
                            }
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(if (busy) L10n.t("处理中…") else L10n.t("创建群组"), fontSize = 15.sp)
            }
            created?.let { createdGroup ->
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AppColors.jadeInset)
                        .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(12.dp))
                        .padding(14.dp),
                ) {
                    Column {
                        Text(
                            text = L10n.tp("「", (createdGroup.group.name), L10n.t("」的邀请码（只显示这一次）")),
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                        Spacer(Modifier.height(6.dp))
                        // 只显示一次的邀请码：长按直接复制，
                        // 与下方按钮同值；未返回时不复制占位文案。
                        CopyableText(
                            text = createdGroup.inviteCode ?: L10n.t("邀请码未返回，请重新创建群组"),
                            copyText = createdGroup.inviteCode.orEmpty(),
                            copyLabel = L10n.t("邀请码"),
                            style = MaterialTheme.typography.h5.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 3.sp,
                            ),
                            color = AppColors.accentDark,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = L10n.t("把邀请码发给家人，对方在下方「用邀请码加入」输入即可。") +
                                L10n.t("邀请码只显示这一次，先复制保存再离开本页。"),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                        )
                        val code = createdGroup.inviteCode
                        if (!code.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    val clipboard = context.getSystemService(
                                        Context.CLIPBOARD_SERVICE,
                                    ) as? ClipboardManager
                                    clipboard?.setPrimaryClip(
                                        ClipData.newPlainText(L10n.t("群组邀请码"), code),
                                    )
                                    showMessage(L10n.tp(L10n.t("邀请码已复制："), (code)), isError = false)
                                },
                                modifier = Modifier.heightIn(min = 44.dp),
                                shape = RoundedCornerShape(10.dp),
                            ) { Text(L10n.t("复制邀请码")) }
                            Spacer(Modifier.height(12.dp))
                            // 群邀请二维码：家人扫码自动填邀请码加入。
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                QrCodeImage(
                                    content = QrInviteCodec
                                        .groupInviteContent(code),
                                    size = 180.dp,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = L10n.t("让家人打开「群组」页点「扫码加入」扫这个码"),
                                    style = MaterialTheme.typography.body2,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.7f),
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- 邀请码加入 ----
        SectionCard(title = L10n.t("用邀请码加入")) {
            OutlinedTextField(
                value = joinCode,
                onValueChange = { joinCode = it.uppercase() },
                label = { Text(L10n.t("8 位邀请码")) },
                placeholder = { Text(L10n.t("例如：ABCD2345")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            var showJoinScanner by remember { mutableStateOf(false) }
            if (showJoinScanner) {
                QrScanDialog(
                    title = L10n.t("扫群邀请二维码"),
                    hint = L10n.t("把家人群组页的邀请二维码放进框里，扫到后自动填邀请码"),
                    onDismiss = { showJoinScanner = false },
                    onScanned = { raw ->
                        showJoinScanner = false
                        val code = QrInviteCodec.extractGroupCode(raw)
                        if (code != null) {
                            joinCode = code
                            showMessage(
                                L10n.tp(L10n.t("已扫到邀请码 "), (code), L10n.t("，点下方「加入群组」")),
                                isError = false,
                            )
                        } else {
                            showMessage(
                                L10n.t("扫到的不是群邀请二维码，请确认后重试，或手动输入邀请码"),
                                isError = true,
                            )
                        }
                    },
                )
            }
            OutlinedButton(
                onClick = { showJoinScanner = true },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text(L10n.t("扫码加入"), fontSize = 15.sp) }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    if (joinCode.isBlank()) {
                        showMessage(L10n.t("先输入家人给你的 8 位邀请码"), isError = true)
                    } else {
                        scope.launch {
                            busy = true
                            when (val result = client.joinGroup(joinCode)) {
                                is GroupResult.Success -> {
                                    joinCode = ""
                                    showMessage(
                                        L10n.tp(L10n.t("已加入群组「"), (result.data.name), "」"),
                                        isError = false,
                                    )
                                    refreshGroups(showLoading = false)
                                }
                                is GroupResult.Failed ->
                                    showMessage(result.message, isError = true)
                            }
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(if (busy) L10n.t("处理中…") else L10n.t("加入群组"), fontSize = 15.sp)
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- 已加入群组 ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = L10n.t("已加入群组"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { refreshGroups() },
                enabled = !loading,
            ) { Text(if (loading) L10n.t("刷新中…") else L10n.t("刷新")) }
        }
        Spacer(Modifier.height(8.dp))

        when {
            loading -> Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = AppColors.accentDark,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(12.dp))
                Text(L10n.t("正在加载群组…"), style = MaterialTheme.typography.body2)
            }
            groups.isEmpty() && loadError != null ->
                SectionCard(title = L10n.t("已加入群组加载失败")) {
                    Text(
                        text = loadError ?: L10n.t("加载失败，请重试。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { refreshGroups() },
                        modifier = Modifier.heightIn(min = 44.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text(L10n.t("重新加载")) }
                }
            groups.isEmpty() -> SectionCard(title = L10n.t("还没有群组")) {
                Text(
                    text = L10n.t("在上方创建第一个群组，或输入家人的邀请码加入。") +
                        L10n.t("加入后群组会显示在这里。"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
            }
            else -> ChatPinning.pinnedFirst(groups, pinnedGroups) {
                it.groupId
            }.forEach { group ->
                GroupCard(
                    group = group,
                    expanded = expandedGroupId == group.groupId,
                    members = membersByGroup[group.groupId],
                    membersError = membersErrorByGroup[group.groupId],
                    membersLoading = membersLoadingGroupId == group.groupId,
                    onToggleMembers = {
                        if (expandedGroupId == group.groupId) {
                            expandedGroupId = null
                        } else {
                            expandedGroupId = group.groupId
                            scope.launch {
                                membersLoadingGroupId = group.groupId
                                when (val result = client.members(group.groupId)) {
                                    is GroupResult.Success -> {
                                        membersByGroup = membersByGroup +
                                            (group.groupId to result.data)
                                        membersErrorByGroup =
                                            membersErrorByGroup - group.groupId
                                    }
                                    is GroupResult.Failed ->
                                        membersErrorByGroup =
                                            membersErrorByGroup +
                                                (group.groupId to result.message)
                                }
                                membersLoadingGroupId = null
                            }
                        }
                    },
                    onRetryMembers = {
                        scope.launch {
                            membersLoadingGroupId = group.groupId
                            when (val result = client.members(group.groupId)) {
                                is GroupResult.Success -> {
                                    membersByGroup = membersByGroup +
                                        (group.groupId to result.data)
                                    membersErrorByGroup =
                                        membersErrorByGroup - group.groupId
                                }
                                is GroupResult.Failed ->
                                    membersErrorByGroup =
                                        membersErrorByGroup +
                                            (group.groupId to result.message)
                            }
                            membersLoadingGroupId = null
                        }
                    },
                    onMemberClick = onMemberClick,
                    chatUnread = chatUnreadByGroup[group.groupId] ?: 0,
                    pinned = group.groupId in pinnedGroups,
                    onTogglePin = {
                        pinnedGroups = pinStore.toggleGroup(group.groupId)
                    },
                    onLeaveClick = { leaveTarget = group },
                    onStandingClick = { member ->
                        standingTarget = member.deviceId to
                            ContactDisplay.resolveName(
                                contactStore.remark(
                                    ContactDisplay.memberKeys(
                                        member.deviceIds,
                                    ),
                                ),
                                member.displayName,
                                fallback = L10n.t("未命名设备"),
                            )
                    },
                    onProfileSaved = { message, isError ->
                        showMessage(message, isError = isError)
                    },
                )
                Spacer(Modifier.height(12.dp))
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- 我的设备（旧设备清理，任务 B） ----
        SectionCard(title = L10n.t("我的设备")) {
            Text(
                text = L10n.t("只有当前登录的这一台算登录中；被顶掉、长期不用") +
                    L10n.t("或未证明归属的都是历史设备，不计登录，可在这里") +
                    L10n.t("清理。移除的设备会被移出所有群组并吊销登录，") +
                    L10n.t("群组里的重复成员随之消失。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
            )
            Spacer(Modifier.height(10.dp))
            when {
                devicesLoading && accountDevices.isEmpty() ->
                    Text(L10n.t("正在加载设备…"), style = MaterialTheme.typography.body2)
                devicesError != null && accountDevices.isEmpty() -> Column {
                    Text(
                        text = devicesError ?: L10n.t("设备列表加载失败"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { refreshDevices() },
                        modifier = Modifier.heightIn(min = 44.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text(L10n.t("重新加载设备")) }
                }
                accountDevices.isEmpty() -> Text(
                    text = L10n.t("暂无设备记录，刷新群组后重试。"),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
                else -> accountDevices.forEach { device ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = listOfNotNull(
                                    device.deviceBrand, device.deviceModel,
                                ).joinToString(" ").ifBlank {
                                    device.displayName ?: L10n.t("未命名设备")
                                } + if (device.isCurrent) L10n.t("（本机）") else "",
                                style = MaterialTheme.typography.body1,
                            )
                            Text(
                                text = listOfNotNull(
                                    device.displayName,
                                    device.lastIp?.let { "IP $it" },
                                    if (device.mergedCount > 1)
                                        L10n.tp(L10n.t("已合并 "), device.mergedCount, L10n.t(" 条历史记录"))
                                    else null,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                            )
                            Text(
                                text = when {
                                    device.isCurrent ||
                                        device.status == "current" ->
                                        L10n.t("本机 · 当前登录设备")
                                    device.status == "unproven" || !device.proven ->
                                        L10n.t("未证明归属 · 历史残留，可清理")
                                    device.status == "stale" || device.stale ->
                                        L10n.t("长期未使用 · 已失效，可清理 · ") +
                                            lastSeenText(device.lastSeenAtMs)
                                    device.status == "signed_out" ->
                                        L10n.t("已被顶掉或未登录 · 历史设备，可清理 · ") +
                                            lastSeenText(device.lastSeenAtMs)
                                    device.online -> L10n.t("在线")
                                    else -> L10n.t("离线 · ") +
                                        lastSeenText(device.lastSeenAtMs)
                                },
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.65f),
                            )
                        }
                        if (!device.isCurrent && device.removable) {
                            TextButton(
                                onClick = { removeDeviceTarget = device },
                                enabled = !busy,
                            ) { Text(L10n.t("移除旧设备")) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = { refreshDevices() },
                enabled = !devicesLoading,
            ) { Text(if (devicesLoading) L10n.t("刷新中…") else L10n.t("刷新设备列表")) }
        }
        Spacer(Modifier.height(24.dp))
    }

    removeDeviceTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { removeDeviceTarget = null },
            title = { Text(L10n.t("移除旧设备")) },
            text = {
                Text(
                    L10n.tp(L10n.t("确定移除「"), (device.displayName ?: L10n.t("未命名设备")), L10n.t("」吗？")) +
                        L10n.t("它会被移出所有群组并吊销登录，群组里的重复成员") +
                        L10n.t("随之消失。如果那台手机还在用，之后需要重新登录") +
                        L10n.t("账号才会恢复。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        removeDeviceTarget = null
                        scope.launch {
                            busy = true
                            when (
                                var result = client.removeAccountDevice(device.deviceId)
                                for (extraId in device.mergedDeviceIds.drop(1)) {
                                    client.removeAccountDevice(extraId)
                                }
                            ) {
                                is GroupResult.Success -> {
                                    showMessage(
                                        L10n.tp(L10n.t("旧设备已移除（移出 "), (result.data), L10n.t(" 个群组），")) +
                                            L10n.t("重复成员已清理"),
                                        isError = false,
                                    )
                                    membersByGroup = emptyMap()
                                    expandedGroupId = null
                                    refreshDevices()
                                    refreshGroups(showLoading = false)
                                }
                                is GroupResult.Failed ->
                                    showMessage(result.message, isError = true)
                            }
                            busy = false
                        }
                    },
                ) { Text(L10n.t("确定移除")) }
            },
            dismissButton = {
                TextButton(onClick = { removeDeviceTarget = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    leaveTarget?.let { group ->
        AlertDialog(
            onDismissRequest = { leaveTarget = null },
            title = { Text(L10n.t("退出群组")) },
            text = {
                Text(
                    L10n.tp(L10n.t("确定退出「"), (group.name), L10n.t("」吗？")) +
                        if (group.role == "owner") {
                            L10n.t("你是群主，退出后群主会自动转给最早加入的成员；") +
                                L10n.t("如果群里只剩你一人，群组会解散。")
                        } else {
                            L10n.t("退出后不再能看到这个群组，需要邀请码才能重新加入。")
                        },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        leaveTarget = null
                        scope.launch {
                            busy = true
                            when (val result = client.leaveGroup(group.groupId)) {
                                is GroupResult.Success -> {
                                    if (expandedGroupId == group.groupId) {
                                        expandedGroupId = null
                                    }
                                    showMessage(
                                        if (result.data) {
                                            L10n.tp(L10n.t("已退出，群组「"), (group.name), L10n.t("」已解散"))
                                        } else {
                                            L10n.tp(L10n.t("已退出群组「"), (group.name), "」")
                                        },
                                        isError = false,
                                    )
                                    refreshGroups(showLoading = false)
                                }
                                is GroupResult.Failed ->
                                    showMessage(result.message, isError = true)
                            }
                            busy = false
                        }
                    },
                ) { Text(L10n.t("确定退出")) }
            },
            dismissButton = {
                TextButton(onClick = { leaveTarget = null }) { Text(L10n.t("取消")) }
            },
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun GroupCard(
    group: OwnGroup,
    expanded: Boolean,
    members: List<OwnGroupMember>?,
    membersError: String? = null,
    membersLoading: Boolean,
    onToggleMembers: () -> Unit,
    onRetryMembers: () -> Unit = {},
    onMemberClick: ((deviceId: String, memberName: String) -> Unit)? = null,
    chatUnread: Int = 0,
    pinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    onLeaveClick: () -> Unit,
    onStandingClick: (OwnGroupMember) -> Unit = {},
    onProfileSaved: (String, Boolean) -> Unit = { _, _ -> },
) {
    // 本地备注/头像（任务 2）：成员行显示备注优先、图片/首字
    // 头像；保存后 version 变化，本行与面板/地图同步刷新。
    val context = LocalContext.current
    val contactStore = remember(context) {
        ContactProfileStore(context.applicationContext)
    }
    val contactVersion by ContactProfileStore.versionFlow.collectAsState()
    var editTarget by remember { mutableStateOf<OwnGroupMember?>(null) }
    // 群头像（修复轮8）：选图压缩上传服务器（家人手机上也
    // 显示这张图），同时存本机一份立刻显示/离线兜底；
    // 旧服务器不支持时明示只存本机。
    val groupAvatarScope = rememberCoroutineScope()
    val groupAvatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            groupAvatarScope.launch {
                // 仅群主可换群头像（修复轮9）：非群主不存
                // 本机、不上传、明确提示，不假成功。
                if (group.role != "owner") {
                    onProfileSaved(
                        L10n.t("只有群主可以换群头像，你不是群主，换不了"),
                        true,
                    )
                    return@launch
                }
                val base64 = app.paralino.android.interop.avatar
                    .imageUriToAvatarBase64(context, uri)
                val uploadResult = if (base64 == null) {
                    null
                } else {
                    ServerConfig.avatarClient(context)
                        .uploadGroupAvatar(
                            group.groupId, base64,
                            isGroupOwner = group.role == "owner",
                        )
                }
                // 非群主被拒（本地角色过期/服务器 403）时
                // 本机也不存，避免只在自己手机上假装换好。
                val notOwner = (uploadResult as?
                    app.paralino.android.interop.avatar
                        .AvatarClient.Result.Failed)?.notOwner == true
                val localError = if (notOwner) {
                    null
                } else {
                    contactStore.save(
                        keys = listOf("group:" + group.groupId),
                        remark = "",
                        avatarChange = AvatarChange.Replace(uri),
                    )
                }
                onProfileSaved(
                    when {
                        localError != null -> localError
                        uploadResult is app.paralino.android.interop
                            .avatar.AvatarClient.Result.Success ->
                            L10n.t("群头像已换好，家人手机上也能看到")
                        uploadResult is app.paralino.android.interop
                            .avatar.AvatarClient.Result.Failed ->
                            uploadResult.message
                        else -> L10n.t("群头像已保存到这台手机")
                    },
                    localError != null ||
                        uploadResult is app.paralino.android.interop
                            .avatar.AvatarClient.Result.Failed,
                )
            }
        }
    }
    fun memberKeys(member: OwnGroupMember): List<String> =
        ContactDisplay.memberKeys(member.deviceIds)
    fun memberDisplayName(member: OwnGroupMember): String {
        check(contactVersion >= 0) // 读版本号，备注改完触发重组
        return ContactDisplay.resolveName(
            contactStore.remark(memberKeys(member)),
            member.displayName,
            fallback = L10n.t("未命名设备"),
        )
    }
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
                    .clickable(onClick = onToggleMembers)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            if (group.role == "owner") {
                                groupAvatarPicker.launch("image/*")
                            } else {
                                onProfileSaved(
                                    L10n.t(
                                        "只有群主可以换群头像，你不是群主，换不了",
                                    ),
                                    true,
                                )
                            }
                        },
                ) {
                    check(contactVersion >= 0)
                    val localGroupAvatar = contactStore.avatarFile(
                        listOf("group:" + group.groupId),
                    )
                    if (localGroupAvatar != null) {
                        ContactAvatar(
                            displayName = group.name,
                            avatarFile = localGroupAvatar,
                            size = 44.dp,
                        )
                    } else {
                        // 本机没存过就显示服务器群头像（缓存），
                        // 没设置回退群名首字。
                        app.paralino.android.interop.ui.contact
                            .ServerAvatar(
                                displayName = group.name,
                                sizeDp = 44,
                                groupId = group.groupId,
                            )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = L10n.tp((group.memberCount), L10n.t(" 位成员 · ")) +
                            (if (group.role == "owner") L10n.t("我是群主") else L10n.t("成员")) +
                            (if (pinned) L10n.t(" · 已置顶") else "") +
                            (if (group.role == "owner") L10n.t(" · 点头像换群头像，点这里看成员") else L10n.t(" · 点这里看成员")),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                    )
                }
                TextButton(onClick = onTogglePin) {
                    Text(if (pinned) L10n.t("取消置顶") else L10n.t("置顶"))
                }
                Text(
                    text = if (expanded) L10n.t("收起") else L10n.t("成员"),
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = AppColors.accentDark,
                )
            }

            // 群聊新消息提示（只提示、不挂入口/对话框）：对方在
            // 本群发消息，这里显示新消息几条 + 未读徽标；看消息
            // 回地图主页点「群聊」。无未读时不占位、不挡操作。
            if (chatUnread > 0) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GroupChatUnreadBadge(chatUnread)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = L10n.tp(L10n.t("本群新消息 "), (chatUnread), L10n.t(" 条，")) +
                            L10n.t("回地图主页点「群聊」查看"),
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = AppColors.roseStrong,
                    )
                }
            }

            if (expanded) {
                Spacer(Modifier.height(12.dp))
                when {
                    membersLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = AppColors.accentDark,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(L10n.t("正在加载成员…"), style = MaterialTheme.typography.body2)
                    }
                    membersError != null && members.isNullOrEmpty() -> Column {
                        Text(
                            text = L10n.tp(L10n.t("成员列表加载失败："), (membersError)),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onRetryMembers,
                            modifier = Modifier.heightIn(min = 44.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) { Text(L10n.t("重新加载成员")) }
                    }
                    members.isNullOrEmpty() -> Text(
                        text = L10n.t("成员列表暂时为空，点上方「刷新」后重试。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                    )
                    else -> members.forEach { member ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .then(
                                    if (!member.isMe && onMemberClick != null) {
                                        Modifier.clickable {
                                            onMemberClick(
                                                member.deviceId,
                                                memberDisplayName(member),
                                            )
                                        }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ContactAvatar(
                                displayName = memberDisplayName(member),
                                avatarFile = contactStore.avatarFile(
                                    memberKeys(member),
                                ),
                                size = 36.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = memberDisplayName(member) +
                                        if (member.isMe) L10n.t("（我）") else "",
                                    style = MaterialTheme.typography.body1,
                                )
                                Text(
                                    text = buildString {
                                        val originalName =
                                            member.displayName
                                                ?.takeIf { it.isNotBlank() }
                                        if (originalName != null &&
                                            originalName !=
                                            memberDisplayName(member)
                                        ) {
                                            append(L10n.tp(L10n.t("原名 "), (originalName), " · "))
                                        }
                                        append(
                                            if (member.role == "owner") {
                                                L10n.t("群主")
                                            } else {
                                                L10n.t("成员")
                                            },
                                        )
                                        if (member.deviceCount > 1) {
                                            append(
                                                L10n.tp(L10n.t(" · 同一账号 "), (member.deviceCount), " ") +
                                                    L10n.t("台设备已合并"),
                                            )
                                        }
                                        append(
                                            if (member.online) {
                                                L10n.t(" · 在线")
                                            } else {
                                                L10n.t(" · 离线（") +
                                                    lastSeenText(
                                                        member.lastSeenAtMs,
                                                    ) + "）"
                                            },
                                        )
                                    },
                                    style = MaterialTheme.typography.body2,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.65f),
                                )
                            }
                            if (!member.isMe) {
                                if (onMemberClick != null) {
                                    Text(
                                        text = L10n.t("互通 ›"),
                                        style = MaterialTheme.typography.body2.copy(
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = AppColors.accentDark,
                                    )
                                }
                                TextButton(
                                    onClick = { editTarget = member },
                                ) { Text(L10n.t("备注/头像")) }
                                TextButton(
                                    onClick = { onStandingClick(member) },
                                ) { Text(L10n.t("长期授权")) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onLeaveClick,
                    modifier = Modifier.heightIn(min = 44.dp),
                    shape = RoundedCornerShape(10.dp),
                ) { Text(L10n.t("退出这个群组")) }
            }
        }
    }
    editTarget?.let { member ->
        ContactProfileEditDialog(
            originalName = member.displayName
                ?.takeIf { it.isNotBlank() } ?: L10n.t("未命名设备"),
            keys = memberKeys(member),
            onDismiss = { editTarget = null },
            onSaved = { message ->
                editTarget = null
                onProfileSaved(message, false)
            },
        )
    }
}


/** 最后活跃时间的人话说法（成员/设备离线诊断用）。 */
private fun lastSeenText(lastSeenMs: Long?): String {
    if (lastSeenMs == null || lastSeenMs <= 0) return L10n.t("最后活跃时间未知")
    val diffMs = System.currentTimeMillis() - lastSeenMs
    return when {
        diffMs < 2 * 60 * 1000 -> L10n.t("刚刚还活跃过")
        diffMs < 60 * 60 * 1000 -> L10n.tp(L10n.t("最后活跃约 "), (diffMs / 60_000), L10n.t(" 分钟前"))
        diffMs < 24 * 60 * 60 * 1000 -> L10n.tp(L10n.t("最后活跃约 "), (diffMs / 3_600_000), L10n.t(" 小时前"))
        else -> L10n.tp(L10n.t("最后活跃约 "), (diffMs / 86_400_000), L10n.t(" 天前"))
    }
}
