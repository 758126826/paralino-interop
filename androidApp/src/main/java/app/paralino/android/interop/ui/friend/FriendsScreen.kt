package app.paralino.android.interop.ui.friend

import app.paralino.android.utils.L10n

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.chat.ChatPinStore
import app.paralino.android.interop.chat.ChatPinning
import app.paralino.android.interop.contact.ContactDisplay
import app.paralino.android.interop.contact.ContactProfileStore
import app.paralino.android.interop.parity.LocationPolicyStore
import app.paralino.android.interop.ui.contact.ContactAvatar
import app.paralino.android.interop.ui.contact.ContactProfileEditDialog
import app.paralino.android.interop.friend.FriendList
import app.paralino.android.interop.friend.FriendPeer
import app.paralino.android.interop.friend.FriendRelationship
import app.paralino.android.interop.friend.FriendRequestItem
import app.paralino.android.interop.friend.FriendResult
import app.paralino.android.interop.friend.FriendSearchHit
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.launch

/**
 * 好友页：搜索添加（对方注册手机号/邮箱精确搜索，只显示脱敏）→
 * 好友申请（收到同意/拒绝、发出撤回）→ 好友列表（点好友进原互通
 * 面板申请共享：首次申请弹窗点同意一次开通全部 12 项 + 保存，
 * 之后直接进入不再逐项弹应用同意窗，逐项关闭/撤销后需重新授权，
 * 截屏/实时屏幕仍每次安卓系统确认、通话每次亲手接听）→ 已拉黑。
 *
 * 入口：群组页「好友」卡、互通选人页「好友」区。游客在导航层拦截
 * 注册，不进本页。好友只是申请共享的前置条件，不自动开通任何
 * 授权；删除/拉黑二次确认明示常设授权记录改不了、重加可能恢复。
 */
@Composable
fun FriendsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // 点好友进其互通面板（宿主按 accountId 复核好友关系与代表设备）；
    // null 时好友行只展示不可点。
    onFriendClick: ((accountId: String, displayTitle: String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val client = remember(context) {
        ServerConfig.friendClient(context.applicationContext)
    }
    val scope = rememberCoroutineScope()

    var list by remember { mutableStateOf(FriendList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var searchInput by remember { mutableStateOf("") }
    var searchNote by remember { mutableStateOf("") }
    var searchHit by remember { mutableStateOf<FriendSearchHit?>(null) }
    var searched by remember { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<FriendPeer?>(null) }
    var blockTarget by remember { mutableStateOf<FriendPeer?>(null) }
    // 好友置顶（任务 F）：本机顺序按 accountId 记，
    // 置顶好友排列表最前，不改服务器好友关系。
    val pinStore = remember(context) {
        ChatPinStore(context.applicationContext)
    }
    var pinnedFriends by remember {
        mutableStateOf(pinStore.pinnedFriends())
    }
    // 本地备注/头像（任务 2）：备注优先显示，只存本机不上传；
    // version 变化时列表立即按新备注/头像重排显示。
    val contactStore = remember(context) {
        ContactProfileStore(context.applicationContext)
    }
    val contactVersion by ContactProfileStore.versionFlow.collectAsState()
    var editTarget by remember { mutableStateOf<FriendPeer?>(null) }
    fun friendKeys(friend: FriendPeer): List<String> =
        ContactDisplay.friendKeys(
            friend.accountId,
            friend.devices.map { it.deviceId } +
                listOfNotNull(friend.deviceId),
        )

    fun friendDisplayName(friend: FriendPeer): String {
        // contactVersion 只作刷新触发，读它保证备注改完重组。
        check(contactVersion >= 0) // 读版本号，备注改完触发重组
        return ContactDisplay.resolveName(
            contactStore.remark(friendKeys(friend)),
            friend.displayTitle,
        )
    }

    fun showMessage(text: String, isError: Boolean) {
        message = text
        messageIsError = isError
    }

    // 好友通话拨打：先申请系统权限（语音=麦克风，视频另加
    // 摄像头），授予后才发出呼叫；对方亲手接听才接通，
    // 长期授权不自动接听。权限被拒明示，不发出请求。
    var pendingCall by remember {
        mutableStateOf<Pair<FriendPeer, Boolean>?>(null)
    }
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val pending = pendingCall
        pendingCall = null
        if (pending != null) {
            val (friend, video) = pending
            val granted = grants[Manifest.permission.RECORD_AUDIO] == true &&
                (!video || grants[Manifest.permission.CAMERA] == true)
            val deviceId = friend.deviceId
            when {
                !granted -> showMessage(
                    if (video) {
                        L10n.t("未允许麦克风/摄像头权限，未拨打视频通话")
                    } else {
                        L10n.t("未允许麦克风权限，未拨打语音通话")
                    },
                    isError = true,
                )
                deviceId == null -> showMessage(
                    L10n.tp("「", (friendDisplayName(friend)), L10n.t("」还没有在这台手机")) +
                        L10n.t("登录过（账号下暂无设备），暂时不能拨打通话"),
                    isError = true,
                )
                else -> InteropSessionManager.startCall(
                    peerDeviceId = deviceId,
                    peerName = friendDisplayName(friend),
                    video = video,
                )
            }
        }
    }
    fun dialFriend(friend: FriendPeer, video: Boolean) {
        if (friend.deviceId == null) {
            showMessage(
                L10n.tp("「", (friendDisplayName(friend)), L10n.t("」还没有在这台手机")) +
                    L10n.t("登录过（账号下暂无设备），暂时不能拨打通话。") +
                    L10n.t("让对方先打开软件登录一次。"),
                isError = true,
            )
            return
        }
        pendingCall = friend to video
        callPermissionLauncher.launch(
            if (video) {
                arrayOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CAMERA,
                )
            } else {
                arrayOf(Manifest.permission.RECORD_AUDIO)
            },
        )
    }

    suspend fun refresh(showLoading: Boolean) {
        if (showLoading) loading = true
        when (val result = client.list()) {
            is FriendResult.Success -> list = result.data
            is FriendResult.Failed -> showMessage(result.message, isError = true)
        }
        loading = false
    }

    LaunchedEffect(client) {
        refresh(showLoading = true)
        // 申请送达靠轮询：对方发来申请后本页 10 秒内自动刷新显示，
        // 不用手动点刷新（服务器无推送通道时的兜底）。
        while (true) {
            kotlinx.coroutines.delay(10_000)
            refresh(showLoading = false)
        }
    }

    fun runAction(
        successText: String,
        action: suspend () -> FriendResult<*>,
    ) {
        scope.launch {
            busy = true
            when (val result = action()) {
                is FriendResult.Success -> {
                    showMessage(successText, isError = false)
                    refresh(showLoading = false)
                }
                is FriendResult.Failed -> showMessage(result.message, isError = true)
            }
            busy = false
        }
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
                text = L10n.t("好友"),
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { scope.launch { refresh(showLoading = false) } },
                enabled = !busy && !loading,
            ) { Text(L10n.t("刷新")) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("输入对方注册时用的手机号或邮箱搜索添加，对方同意后成为好友。") +
                L10n.t("点好友就能进互通面板申请共享（位置/相册/屏幕等）。") +
                L10n.t("第一次使用、首次申请时弹窗授权，对方点「同意」一次开通全部") +
                L10n.t("12 项功能和保存；之后申请直接进入功能、不再逐项弹应用同意窗。") +
                L10n.t("逐项关闭或撤销后，该项需重新授权；截屏/实时屏幕仍每次弹安卓") +
                L10n.t("系统确认。好友行可直接拨打语音/视频通话，每次都要对方亲手") +
                L10n.t("接听才接通。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(16.dp))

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

        // ---- 搜索添加 ----
        FriendSectionCard(title = L10n.t("搜索添加好友")) {
            OutlinedTextField(
                value = searchInput,
                onValueChange = {
                    searchInput = it
                    searched = false
                    searchHit = null
                },
                label = { Text(L10n.t("对方手机号或邮箱")) },
                placeholder = { Text(L10n.t("注册时用的 11 位手机号或完整邮箱")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        searched = false
                        searchHit = null
                        when (val result = client.search(searchInput)) {
                            is FriendResult.Success -> {
                                searched = true
                                searchHit = result.data.firstOrNull()
                                if (searchHit == null) {
                                    showMessage(
                                        L10n.t("没搜到这个账号。可能对方还没注册、") +
                                            L10n.t("手机号/邮箱填错了（一个账号只有") +
                                            L10n.t("手机号或邮箱一种，要填注册的那种），") +
                                            L10n.t("或你们之间有拉黑关系。"),
                                        isError = true,
                                    )
                                }
                            }
                            is FriendResult.Failed ->
                                showMessage(result.message, isError = true)
                        }
                        busy = false
                    }
                },
                enabled = !busy && searchInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(if (busy) L10n.t("处理中…") else L10n.t("搜索"), fontSize = 15.sp)
            }
            val hit = searchHit
            if (searched && hit != null) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = hit.avatarEmoji?.takeIf { it.isNotBlank() }
                            ?: "🙂",
                        fontSize = 40.sp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = hit.displayTitle,
                            style = MaterialTheme.typography.subtitle1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Text(
                            text = listOfNotNull(
                                L10n.tp(L10n.t("账号 "), searchInput.trim()),
                                hit.gender?.let {
                                    when (it) {
                                        "male" -> L10n.t("男")
                                        "female" -> L10n.t("女")
                                        else -> null
                                    }
                                },
                                if (hit.online) L10n.t("在线")
                                else L10n.t("离线"),
                                if (hit.deviceCount > 0) {
                                    L10n.tp(
                                        hit.deviceCount.toString(),
                                        L10n.t(" 台设备"),
                                    )
                                } else {
                                    L10n.t("还没在手机登录过")
                                },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.7f),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when (hit.relationship) {
                        FriendRelationship.SELF -> L10n.t("这是你自己的账号，不能添加自己。")
                        FriendRelationship.FRIEND ->
                            L10n.t("你们已经是好友了，在下方好友列表点他就能申请共享。")
                        FriendRelationship.OUTGOING_PENDING ->
                            L10n.t("申请已发出，等对方同意；可在下方撤回。")
                        FriendRelationship.INCOMING_PENDING ->
                            L10n.t("对方已经向你发送了好友申请，请在下方申请列表处理。")
                        FriendRelationship.NONE ->
                            L10n.t("确认是对方本人后点「添加好友」，对方同意后才成为好友。")
                    },
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
                if (hit.relationship == FriendRelationship.NONE) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = searchNote,
                        onValueChange = { if (it.length <= 60) searchNote = it },
                        label = { Text(L10n.t("验证消息（可选，最多 60 字）")) },
                        placeholder = { Text(L10n.t("例如：我是妈妈")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            runAction(L10n.t("好友申请已发出，等对方同意")) {
                                val result = client.requestFriend(
                                    hit.accountId,
                                    searchNote,
                                )
                                if (result is FriendResult.Success) {
                                    searchHit = hit.copy(
                                        relationship =
                                            FriendRelationship.OUTGOING_PENDING,
                                        requestId = result.data.requestId,
                                    )
                                    searchNote = ""
                                }
                                result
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
                        Text(L10n.t("添加好友"), fontSize = 15.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- 好友申请 ----
        FriendSectionCard(
            title = L10n.t("好友申请") +
                if (list.incomingRequests.isNotEmpty()) {
                    L10n.tp("（", (list.incomingRequests.size), L10n.t(" 条待处理）"))
                } else {
                    ""
                },
        ) {
            when {
                loading -> FriendHint(L10n.t("正在加载…"))
                list.incomingRequests.isEmpty() &&
                    list.outgoingRequests.isEmpty() ->
                    FriendHint(L10n.t("暂无好友申请。搜到对方账号后点「添加好友」，或等对方申请你。"))
                else -> {
                    list.incomingRequests.forEach { request ->
                        IncomingRequestRow(
                            request = request,
                            displayName = friendDisplayName(request.peer),
                            busy = busy,
                            onAccept = {
                                runAction(L10n.t("已添加好友，点下方好友就能申请共享")) {
                                    client.respond(request.requestId, accept = true)
                                }
                            },
                            onReject = {
                                runAction(L10n.t("已拒绝这条好友申请")) {
                                    client.respond(request.requestId, accept = false)
                                }
                            },
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    list.outgoingRequests.forEach { request ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = friendDisplayName(request.peer),
                                    style = MaterialTheme.typography.body1.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                                Text(
                                    text = L10n.t("申请已发出，等对方同意"),
                                    style = MaterialTheme.typography.body2,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.7f),
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    runAction(L10n.t("已撤回好友申请")) {
                                        client.cancelRequest(request.requestId)
                                    }
                                },
                                enabled = !busy,
                                shape = RoundedCornerShape(10.dp),
                            ) { Text(L10n.t("撤回")) }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- 好友列表 ----
        FriendSectionCard(title = L10n.tp(L10n.t("好友列表（"), (list.friends.size), "）")) {
            when {
                loading -> FriendHint(L10n.t("正在加载…"))
                list.friends.isEmpty() ->
                    FriendHint(L10n.t("还没有好友。先在上方搜索对方手机号/邮箱添加，对方同意后出现在这里。"))
                else -> ChatPinning.pinnedFirst(
                    list.friends, pinnedFriends,
                ) { it.accountId }.forEach { friend ->
                    FriendRow(
                        friend = friend,
                        displayName = friendDisplayName(friend),
                        avatarFile = contactStore.avatarFile(
                            friendKeys(friend),
                        ),
                        busy = busy,
                        onEditProfile = { editTarget = friend },
                        onClick = {
                            when {
                                friend.deviceId == null -> showMessage(
                                    L10n.tp("「", (friendDisplayName(friend)), L10n.t("」还没有在这台手机")) +
                                        L10n.t("登录过（账号下暂无设备），暂时不能") +
                                        L10n.t("发起共享。让对方先打开软件登录一次。"),
                                    isError = true,
                                )
                                onFriendClick != null -> onFriendClick(
                                    friend.accountId,
                                    friendDisplayName(friend),
                                )
                                else -> showMessage(
                                    L10n.t("从互通选人页点好友即可申请共享。"),
                                    isError = false,
                                )
                            }
                        },
                        onRemove = { removeTarget = friend },
                        onBlock = { blockTarget = friend },
                        onVoiceCall = { dialFriend(friend, video = false) },
                        onVideoCall = { dialFriend(friend, video = true) },
                        pinned = friend.accountId in pinnedFriends,
                        onTogglePin = {
                            pinnedFriends = pinStore
                                .toggleFriend(friend.accountId)
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
        }

        // ---- 已拉黑 ----
        if (list.blocked.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            FriendSectionCard(title = L10n.tp(L10n.t("已拉黑（"), (list.blocked.size), "）")) {
                list.blocked.forEach { peer ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = friendDisplayName(peer),
                                style = MaterialTheme.typography.body1.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            )
                            Text(
                                text = peer.maskedIdentifier +
                                    L10n.t(" · 对方搜不到你，也发不了申请"),
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.7f),
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                runAction(
                                    L10n.t("已取消拉黑。好友关系不会自动恢复，") +
                                        L10n.t("需要重新申请并经对方同意"),
                                ) {
                                    // 统一拉黑名单：本机拦截同步解除。
                                    (peer.devices.map { it.deviceId } +
                                        listOfNotNull(peer.deviceId))
                                        .forEach {
                                            LocationPolicyStore.removeBlocked(
                                                context.applicationContext, it,
                                            )
                                        }
                                    client.unblock(peer.accountId)
                                }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(10.dp),
                        ) { Text(L10n.t("取消拉黑")) }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    editTarget?.let { friend ->
        ContactProfileEditDialog(
            originalName = friend.displayTitle,
            keys = friendKeys(friend),
            onDismiss = { editTarget = null },
            onSaved = { message ->
                editTarget = null
                showMessage(message, isError = false)
            },
        )
    }
    removeTarget?.let { friend ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text(L10n.t("删除好友")) },
            text = {
                Text(
                    L10n.tp(L10n.t("删除「"), (friendDisplayName(friend)), L10n.t("」后，你们不能再互相申请共享")) +
                        L10n.t("（同群组时仍可按群成员申请）。删除不是拉黑，之后") +
                        L10n.t("可以重新申请。注意：对方手机里已有的长期授权记录") +
                        L10n.t("删不掉，日后重新加回好友时可能重新生效；要彻底") +
                        L10n.t("关闭请让对方在共享设置里逐项关掉或撤销授权；关掉/撤销后该项需重新授权。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        removeTarget = null
                        runAction(L10n.t("已删除好友")) {
                            client.removeFriend(friend.accountId)
                        }
                    },
                ) { Text(L10n.t("删除")) }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text(L10n.t("取消")) }
            },
        )
    }
    blockTarget?.let { friend ->
        AlertDialog(
            onDismissRequest = { blockTarget = null },
            title = { Text(L10n.t("拉黑好友")) },
            text = {
                Text(
                    L10n.tp(L10n.t("拉黑「"), (friendDisplayName(friend)), L10n.t("」后好友关系删除，对方搜不到")) +
                        L10n.t("你、发不了好友申请，也不能再向你申请共享（同群组") +
                        L10n.t("也不行）。注意：对方手机里已有的长期授权记录删不") +
                        L10n.t("掉，取消拉黑并重新加回好友后可能重新生效；要彻底") +
                        L10n.t("关闭请让对方在共享设置里逐项关掉或撤销授权；关掉/撤销后该项需重新授权。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        blockTarget = null
                        runAction(L10n.t("已拉黑")) {
                            // 统一拉黑名单：好友拉黑同步本机设备
                            // 名单，互通请求立刻静默拒绝（与群
                            // 管理/绑定页拉黑同一份）。
                            (friend.devices.map { it.deviceId } +
                                listOfNotNull(friend.deviceId))
                                .forEach {
                                    LocationPolicyStore.addBlocked(
                                        context.applicationContext, it,
                                    )
                                }
                            client.block(friend.accountId)
                        }
                    },
                ) { Text(L10n.t("拉黑")) }
            },
            dismissButton = {
                TextButton(onClick = { blockTarget = null }) { Text(L10n.t("取消")) }
            },
        )
    }
}

@Composable
private fun FriendSectionCard(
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
private fun FriendHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.body2,
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
    )
}

@Composable
private fun IncomingRequestRow(
    request: FriendRequestItem,
    displayName: String,
    busy: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = displayName,
            style = MaterialTheme.typography.body1.copy(
                fontWeight = FontWeight.SemiBold,
            ),
        )
        Text(
            text = request.peer.maskedIdentifier + L10n.t(" 申请添加你为好友") +
                (request.note?.takeIf { it.isNotBlank() }
                    ?.let { "：「$it」" } ?: ""),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onAccept,
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) { Text(L10n.t("同意")) }
            Spacer(Modifier.width(10.dp))
            OutlinedButton(
                onClick = onReject,
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                shape = RoundedCornerShape(10.dp),
            ) { Text(L10n.t("拒绝")) }
        }
    }
}

@Composable
private fun FriendRow(
    friend: FriendPeer,
    displayName: String,
    avatarFile: java.io.File?,
    busy: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onBlock: () -> Unit,
    pinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    onEditProfile: () -> Unit = {},
    onVoiceCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ContactAvatar(
                displayName = displayName,
                avatarFile = avatarFile,
                size = 44.dp,
                emoji = friend.avatarEmoji,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.body1.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Text(
                    text = (if (displayName != friend.displayTitle) {
                        L10n.tp(L10n.t("原名 "), (friend.displayTitle), " · ")
                    } else {
                        ""
                    }) + friend.maskedIdentifier +
                        (if (pinned) L10n.t(" · 已置顶") else "") + " · " + when {
                        friend.deviceId == null -> L10n.t("暂无登录设备")
                        friend.online -> L10n.t("在线")
                        else -> L10n.t("离线（申请会先送到服务器，对方上线后收到）")
                    },
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
            }
            Button(
                onClick = onClick,
                enabled = !busy,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) { Text(L10n.t("申请共享")) }
        }
        Spacer(Modifier.height(6.dp))
        Row {
            TextButton(onClick = onVoiceCall, enabled = !busy) {
                Text(L10n.t("语音通话"))
            }
            TextButton(onClick = onVideoCall, enabled = !busy) {
                Text(L10n.t("视频通话"))
            }
            TextButton(onClick = onTogglePin, enabled = !busy) {
                Text(if (pinned) L10n.t("取消置顶") else L10n.t("置顶"))
            }
            TextButton(onClick = onEditProfile, enabled = !busy) {
                Text(L10n.t("备注/头像"))
            }
            TextButton(onClick = onRemove, enabled = !busy) { Text(L10n.t("删除好友")) }
            TextButton(onClick = onBlock, enabled = !busy) { Text(L10n.t("拉黑")) }
        }
    }
}
