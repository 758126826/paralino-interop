package app.paralino.android.interop.ui.chat

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.android.interop.chat.ChatPinStore
import app.paralino.android.interop.chat.ChatPinning
import app.paralino.android.interop.chat.ChatSearch
import app.paralino.android.interop.chat.ChatSendState
import app.paralino.android.interop.chat.ConnectivityMonitor
import app.paralino.android.interop.chat.GroupChatClient
import app.paralino.android.interop.chat.GroupChatMessage
import app.paralino.android.interop.chat.GroupChatResult
import app.paralino.android.interop.chat.GroupChatStore
import app.paralino.android.interop.chat.GroupChatSync
import app.paralino.android.interop.chat.QuickReplies
import app.paralino.android.interop.chat.QuickReplyStore
import app.paralino.android.interop.chat.ReadReceiptText
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.notification.CategoryNotifiers
import app.paralino.android.interop.social.SocialFavorite
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.android.interop.ui.CopyableText
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 群聊界面（自研）：入口是地图主页顶部与群组/设置图标同排
 * 的聊天图标（未读徽标数字），点它切换到聊天界面（只有一个
 * 群或只有一个群有未读时直达该群会话，否则先选群），返回
 * 切回地图。会话（文字消息、增量接收、已读/未读）。白玉
 * 嫩粉与全站一致。其它界面不挂入口/对话框，不挡操作
 * （群组页只留未读提示行，见 OwnGroupsScreen）。
 * 点开会话查看即清该群未读：本机水位推进 + 服务器 ack +
 * 撤系统通知，入口/选群/群组页徽标随之清零，不再提示；
 * 查看期间新到的消息直接算已读，不再弹通知。
 *
 * 接收：WS 提示（group.message）先把新消息同步落本机，入口
 * 每 3 秒读本机未读数上徽标（对方在指定群组发消息，本方
 * 入口即提示该群新消息几条），另每 30 秒增量同步全部群组
 * 兜底；选群列表打开期间每 5 秒同步刷新各群未读；会话打开
 * 期间每 5 秒同步当前群并标已读。发送先落本机 pending，
 * 服务器确认转已发送，失败明示可点重试。
 */

/** 未读徽标数字（入口/选群列表/群组页共用同一口径）。 */
@Composable
fun GroupChatUnreadBadge(count: Int) {
    if (count <= 0) return
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(AppColors.roseStrong)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = if (count > 99) "99+" else "$count",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun GroupChatEntryCard(
    modifier: Modifier = Modifier,
    /**
     * 紧凑模式（地图主页顶部同排）：42dp 圆形聊天图标 +
     * 未读徽标，与群组/设置图标同一行；完整卡片仅作兼容保留。
     */
    compact: Boolean = false,
) {
    val context = LocalContext.current
    val store = remember(context) { GroupChatStore(context.applicationContext) }
    val client = remember(context) { GroupChatClient(context.applicationContext) }
    var groups by remember { mutableStateOf<List<OwnGroup>>(emptyList()) }
    var unreadByGroup by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var loadFailed by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    // 本次打开直达的群（null 先选群）：点入口时按未读/群数定。
    var openGroupId by remember { mutableStateOf<String?>(null) }

    val unreadTotal = unreadByGroup.values.sum()
    // 有未读的群（按未读数降序）：入口点名提示指定群组新消息几条。
    val unreadGroups = groups
        .map { it to (unreadByGroup[it.groupId] ?: 0) }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
    val unreadHint = when {
        unreadGroups.size == 1 ->
            L10n.tp("「", (unreadGroups[0].first.name), L10n.t("」新消息 "), (unreadGroups[0].second), L10n.t(" 条"))
        unreadGroups.size > 1 ->
            L10n.tp((unreadGroups.size), L10n.t(" 个群组有新消息，共 "), (unreadTotal), L10n.t(" 条"))
        else -> null
    }

    fun refreshUnread() {
        val me = runCatching { client.myDeviceId() }.getOrNull()
        unreadByGroup = groups.associate {
            it.groupId to store.unreadCount(it.groupId, me)
        }
    }

    // 网络同步兜底：每 30 秒拉群组并增量同步全部群消息。
    LaunchedEffect(Unit) {
        while (true) {
            when (val result = client.listGroups()) {
                is GroupChatResult.Success -> {
                    groups = result.data
                    loadFailed = false
                    for (group in result.data) {
                        GroupChatSync.syncGroup(
                            context.applicationContext, group.groupId,
                        )
                    }
                }
                is GroupChatResult.Failed -> loadFailed = true
            }
            refreshUnread()
            delay(30_000L)
        }
    }

    // 本机未读秒级刷新：WS 提示同步落盘的新消息，3 秒内上徽标，
    // 不等 30 秒网络轮询。
    LaunchedEffect(Unit) {
        while (true) {
            refreshUnread()
            delay(3_000L)
        }
    }

    // 从聊天界面切回地图立刻刷新：看过的群未读已清，徽标
    // 当场消失，不等下一轮 3 秒轮询。
    LaunchedEffect(open) {
        if (!open) refreshUnread()
    }

    // 点顶部聊天图标切换界面：只有一个群有未读直达该群会话
    // 查看清零；只有一个群也直达；多群无未读先选群。
    fun toggleChat() {
        if (open) {
            open = false
            return
        }
        openGroupId = when {
            unreadGroups.size == 1 -> unreadGroups[0].first.groupId
            groups.size == 1 -> groups[0].groupId
            else -> null
        }
        open = true
    }

    if (compact) {
        // 顶部同排聊天图标：与设置图标同尺寸（42dp）同白底圆，
        // 未读时右上角徽标数字 + 图标转深玫红；点它切换到
        // 聊天界面，返回切回地图。
        Box(modifier = modifier.size(42.dp)) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .border(
                        1.dp,
                        if (unreadTotal > 0) {
                            AppColors.roseStrong
                        } else {
                            AppColors.jadeBorder
                        },
                        CircleShape,
                    )
                    .clickable { toggleChat() }
                    .semantics {
                        contentDescription = if (unreadTotal > 0) {
                            L10n.tp(L10n.t("群聊，"), (unreadTotal), L10n.t(" 条未读")) +
                                (unreadHint?.let { "，$it" } ?: "")
                        } else {
                            L10n.t("群聊")
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.Communication
                        .asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = if (unreadTotal > 0) {
                        AppColors.accentDark
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                    },
                )
            }
            if (unreadTotal > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-4).dp),
                ) {
                    GroupChatUnreadBadge(unreadTotal)
                }
            }
        }
        if (open) {
            GroupChatHost(
                initialGroupId = openGroupId,
                onClose = {
                    open = false
                    refreshUnread()
                },
            )
        }
        return
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
            .clickable { toggleChat() },
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("群聊"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        unreadHint != null -> L10n.tp((unreadHint), L10n.t("，点这里查看"))
                        groups.isNotEmpty() ->
                            L10n.tp(L10n.t("和 "), (groups.size), L10n.t(" 个群组的家人文字聊天"))
                        loadFailed -> L10n.t("群组没拉到，点这里重试")
                        else -> L10n.t("加入群组后就能和家人文字聊天")
                    },
                    style = MaterialTheme.typography.body2,
                    color = if (unreadTotal > 0) {
                        AppColors.roseStrong
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.75f)
                    },
                )
            }
            if (unreadTotal > 0) {
                GroupChatUnreadBadge(unreadTotal)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = L10n.t("点这里进入 ›"),
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = AppColors.accentDark,
            )
        }
    }

    if (open) {
        GroupChatHost(
            initialGroupId = openGroupId,
            onClose = {
                open = false
                refreshUnread()
            },
        )
    }
}

/** 群聊全屏宿主：initialGroupId 非空直达该群会话，否则先选群。 */
@Composable
fun GroupChatHost(
    initialGroupId: String?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { GroupChatStore(context.applicationContext) }
    val client = remember(context) { GroupChatClient(context.applicationContext) }
    var groups by remember { mutableStateOf<List<OwnGroup>>(emptyList()) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<OwnGroup?>(null) }
    var unreadByGroup by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    // 群组置顶（任务 F）：本机顺序，置顶群排在选群列表最前。
    val pinStore = remember(context) {
        ChatPinStore(context.applicationContext)
    }
    var pinnedGroups by remember {
        mutableStateOf(pinStore.pinnedGroups())
    }
    // 断网状态条（任务 F）：断网明示，恢复后自动同步。
    val online by ConnectivityMonitor.online.collectAsState()
    LaunchedEffect(Unit) {
        ConnectivityMonitor.start(context.applicationContext)
    }

    fun refreshUnread() {
        val me = runCatching { client.myDeviceId() }.getOrNull()
        unreadByGroup = groups.associate {
            it.groupId to store.unreadCount(it.groupId, me)
        }
    }

    LaunchedEffect(Unit) {
        when (val result = client.listGroups()) {
            is GroupChatResult.Success -> {
                groups = result.data
                loadError = null
                if (initialGroupId != null) {
                    selected = result.data
                        .firstOrNull { it.groupId == initialGroupId }
                }
                // 先用本机未读上徽标，不等网络同步。
                refreshUnread()
                for (group in result.data) {
                    GroupChatSync.syncGroup(
                        context.applicationContext, group.groupId,
                    )
                }
                refreshUnread()
            }
            is GroupChatResult.Failed -> loadError = result.message
        }
        // 对话框打开期间每 5 秒同步全部群组并刷新各群未读徽标：
        // 对方在某群发新消息，选群列表该群徽标随之增加；
        // 当前会话群由会话页标已读，这里同步不 ack 不清未读。
        while (true) {
            delay(5_000L)
            for (group in groups) {
                GroupChatSync.syncGroup(
                    context.applicationContext, group.groupId,
                )
            }
            refreshUnread()
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            val current = selected
            if (current == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onClose,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(L10n.t("← 返回"), fontSize = 15.sp)
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = L10n.t("群聊"),
                        style = MaterialTheme.typography.h6.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (online == false) {
                    OfflineBanner()
                    Spacer(Modifier.height(8.dp))
                }
                when {
                    loadError != null -> Text(
                        text = L10n.tp(L10n.t("群组加载失败："), (loadError)),
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                    groups.isEmpty() -> Text(
                        text = L10n.t("还没有加入群组。先到群组页创建或用邀请码") +
                            L10n.t("加入，之后就能在这里和家人聊天。"),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.75f),
                    )
                    else -> ChatPinning.pinnedFirst(
                        groups, pinnedGroups,
                    ) { it.groupId }.forEach { group ->
                        val unread = unreadByGroup[group.groupId] ?: 0
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    1.dp, AppColors.jadeBorder,
                                    RoundedCornerShape(14.dp),
                                )
                                .clickable { selected = group },
                            shape = RoundedCornerShape(14.dp),
                            elevation = 1.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = 16.dp, vertical = 14.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.name,
                                        style = MaterialTheme.typography
                                            .subtitle1.copy(
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                    )
                                    Text(
                                        text = L10n.tp((group.memberCount), L10n.t(" 位成员")) +
                                            (if (group.groupId in pinnedGroups) {
                                                L10n.t(" · 已置顶")
                                            } else {
                                                ""
                                            }) +
                                            if (unread > 0) {
                                                L10n.tp(L10n.t(" · 新消息 "), (unread), L10n.t(" 条"))
                                            } else {
                                                ""
                                            },
                                        style = MaterialTheme.typography.body2,
                                        color = if (unread > 0) {
                                            AppColors.roseStrong
                                        } else {
                                            MaterialTheme.colors.onSurface
                                                .copy(alpha = 0.7f)
                                        },
                                    )
                                }
                                if (unread > 0) {
                                    GroupChatUnreadBadge(unread)
                                    Spacer(Modifier.width(8.dp))
                                }
                                TextButton(
                                    onClick = {
                                        pinnedGroups = pinStore
                                            .toggleGroup(group.groupId)
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        if (group.groupId in pinnedGroups) {
                                            L10n.t("取消置顶")
                                        } else {
                                            L10n.t("置顶")
                                        },
                                    )
                                }
                                Text(
                                    text = L10n.t("进入 ›"),
                                    style = MaterialTheme.typography.body2
                                        .copy(fontWeight = FontWeight.SemiBold),
                                    color = AppColors.accentDark,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            } else {
                GroupChatConversation(
                    group = current,
                    onBack = {
                        selected = null
                        refreshUnread()
                    },
                )
            }
        }
    }
}

@Composable
private fun GroupChatConversation(
    group: OwnGroup,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { GroupChatStore(context.applicationContext) }
    val client = remember(context) { GroupChatClient(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val myDeviceId = remember(context) {
        runCatching { client.myDeviceId() }.getOrNull()
    }
    var messages by remember(group.groupId) {
        mutableStateOf(store.loadMessages(group.groupId))
    }
    var input by remember(group.groupId) { mutableStateOf("") }
    var status by remember(group.groupId) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    // 消息搜索（任务 F）：只搜本机已存消息，关搜索回全量。
    var searchOpen by remember(group.groupId) { mutableStateOf(false) }
    var searchQuery by remember(group.groupId) { mutableStateOf("") }
    // 快捷回复（任务 F）：点短语直接发送，管理里可增删。
    val quickReplyStore = remember(context) {
        QuickReplyStore(context.applicationContext)
    }
    var quickReplies by remember {
        mutableStateOf(quickReplyStore.phrases())
    }
    var quickManageOpen by remember { mutableStateOf(false) }
    // 已读回执名单对名字：成员表 deviceId 与同账号多设备
    // deviceIds 都映射到显示名；拉不到只报人数不猜人。
    var memberNames by remember(group.groupId) {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    var receiptDetail by remember {
        mutableStateOf<GroupChatMessage?>(null)
    }
    // 消息置顶/收藏（社交合同：本机实现）：置顶条在列表上方，
    // 点气泡旁「⋯」置顶/收藏，收藏进社交专区「我的收藏」。
    val socialLocalStore = remember(context) {
        SocialLocalStore(context.applicationContext)
    }
    var pinnedMessageIds by remember(group.groupId) {
        mutableStateOf(
            socialLocalStore.pinnedMessages("group:${group.groupId}"),
        )
    }
    var menuMessage by remember {
        mutableStateOf<GroupChatMessage?>(null)
    }
    // 断网状态（任务 F）：断网出状态条，恢复自动同步并
    // 重发失败消息（同 clientId 幂等，不会重复两条）。
    val online by ConnectivityMonitor.online.collectAsState()
    var wasOffline by remember(group.groupId) { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        ConnectivityMonitor.start(context.applicationContext)
    }
    LaunchedEffect(group.groupId) {
        when (val result = client.members(group.groupId)) {
            is GroupChatResult.Success -> {
                memberNames = result.data.flatMap { member ->
                    val name = member.displayName
                        ?.takeIf { it.isNotBlank() } ?: L10n.t("家人")
                    (listOf(member.deviceId) + member.deviceIds)
                        .map { it to name }
                }.toMap()
            }
            is GroupChatResult.Failed -> Unit
        }
    }

    fun refreshFromStore() {
        messages = store.loadMessages(group.groupId)
        // 正在看即已读：水位推进清未读，并撤该群系统通知，
        // 入口/选群/群组页徽标随之清零，不再提示。
        store.markRead(group.groupId)
        CategoryNotifiers.cancelGroupChat(
            context.applicationContext, group.groupId,
        )
    }

    // 登记正在查看的群：期间任何一路同步（入口/选群列表的
    // 后台同步）都按已读 ack、不弹新消息通知，防查看中还提示。
    DisposableEffect(group.groupId) {
        GroupChatSync.viewingGroupId = group.groupId
        onDispose {
            // 离开会话前最后一遍落盘已读：查看期间后台同步
            // 合并进来的消息也算看过，下次登录/同步不复活。
            store.markRead(group.groupId)
            CategoryNotifiers.cancelGroupChat(
                context.applicationContext, group.groupId,
            )
            if (GroupChatSync.viewingGroupId == group.groupId) {
                GroupChatSync.viewingGroupId = null
            }
        }
    }

    // 打开先显本机记录并标已读，随后每 5 秒增量同步。
    LaunchedEffect(group.groupId) {
        refreshFromStore()
        while (true) {
            when (
                val result = GroupChatSync.syncGroup(
                    context.applicationContext, group.groupId,
                    ackRead = true,
                )
            ) {
                is GroupChatResult.Success -> {
                    status = null
                    refreshFromStore()
                }
                is GroupChatResult.Failed -> {
                    status = result.message
                    // 同步中途失败时已合并落盘的消息也要显示
                    // 并标已读（人正在看），防离开后未读复活。
                    refreshFromStore()
                }
            }
            delay(5_000L)
        }
    }

    LaunchedEffect(messages.size, searchQuery) {
        if (messages.isNotEmpty() && searchQuery.isBlank()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun sendMessage(text: String, retryOf: GroupChatMessage?) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val clientId = retryOf?.clientId ?: store.newClientId()
        val pending = GroupChatMessage(
            id = retryOf?.id ?: clientId,
            groupId = group.groupId,
            text = trimmed,
            senderDeviceId = myDeviceId,
            createdAtMs = retryOf?.createdAtMs
                ?: System.currentTimeMillis(),
            clientId = clientId,
            state = ChatSendState.PENDING,
        )
        messages = store.upsertLocal(pending)
        scope.launch {
            when (val result = client.send(group.groupId, trimmed, clientId, pending.createdAtMs)) {
                is GroupChatResult.Success -> {
                    val confirmed = result.data
                    messages = if (confirmed != null) {
                        store.mergeIncoming(
                            group.groupId, listOf(confirmed), myDeviceId,
                        )
                    } else {
                        store.upsertLocal(
                            pending.copy(state = ChatSendState.SENT),
                        )
                    }
                    status = null
                    // 立刻增量拉一轮，把服务器序号/他人新消息对齐。
                    GroupChatSync.syncGroup(
                        context.applicationContext, group.groupId,
                        ackRead = true,
                    )
                    refreshFromStore()
                }
                is GroupChatResult.Failed -> {
                    messages = store.upsertLocal(
                        pending.copy(state = ChatSendState.FAILED),
                    )
                    status = result.message
                }
            }
        }
    }

    // 断网恢复自动重连：立刻同步一轮，并把发送失败的消息
    // 按原 clientId 重发（服务器幂等，不会变成两条）。
    LaunchedEffect(online) {
        when (online) {
            false -> wasOffline = true
            true -> if (wasOffline) {
                wasOffline = false
                status = L10n.t("网络已恢复，正在同步…")
                val failed = store.loadMessages(group.groupId)
                    .filter { it.state == ChatSendState.FAILED }
                failed.forEach { sendMessage(it.text, it) }
                when (
                    val result = GroupChatSync.syncGroup(
                        context.applicationContext, group.groupId,
                        ackRead = true,
                    )
                ) {
                    is GroupChatResult.Success -> {
                        status = L10n.t("网络已恢复，已同步")
                        refreshFromStore()
                    }
                    is GroupChatResult.Failed -> {
                        status = L10n.t("网络已恢复但同步没成：") + result.message
                        refreshFromStore()
                    }
                }
            }
            null -> Unit
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onBack,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(L10n.t("← 返回"), fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
            Column {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.h6.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = L10n.tp((group.memberCount), L10n.t(" 位成员 · 群聊")),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) searchQuery = ""
                },
            ) { Text(if (searchOpen) L10n.t("关搜索") else L10n.t("搜索")) }
        }
        if (online == false) {
            Spacer(Modifier.height(6.dp))
            OfflineBanner()
        }
        if (searchOpen) {
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it.take(60) },
                placeholder = { Text(L10n.t("搜本群消息或发送人…")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            val hitCount = ChatSearch.filter(messages, searchQuery).size
            Text(
                text = if (searchQuery.isBlank()) {
                    L10n.t("输入关键词，只搜这台手机上存着的本群消息")
                } else {
                    L10n.tp(L10n.t("找到 "), (hitCount), L10n.t(" 条（只搜本机已存消息）"))
                },
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            )
        }
        status?.let { text ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.body2,
                color = AppColors.roseStrong,
            )
        }
        Spacer(Modifier.height(8.dp))

        val pinnedMessages = messages.filter { it.id in pinnedMessageIds }
        if (pinnedMessages.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppColors.jadeInset)
                    .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = L10n.t("📌 置顶消息（只在这台手机）"),
                    style = MaterialTheme.typography.caption,
                    color = AppColors.accentDark,
                    fontWeight = FontWeight.Bold,
                )
                pinnedMessages.forEach { pinned ->
                    Text(
                        text = pinned.senderName + L10n.t("：") + pinned.text,
                        style = MaterialTheme.typography.body2,
                        maxLines = 1,
                    )
                }
            }
        }
        val visibleMessages = ChatSearch.filter(messages, searchQuery)
        if (visibleMessages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (messages.isEmpty()) {
                        L10n.t("还没有消息，在下方输入第一句和家人打招呼吧。")
                    } else {
                        L10n.tp(L10n.t("本机存着的消息里没搜到「"), (searchQuery), "」，") +
                            L10n.t("换个词试试（更早的消息可能已不在本机）。")
                    },
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visibleMessages, key = { it.id + it.clientId.orEmpty() }) { message ->
                    ChatBubble(
                        pinned = message.id in pinnedMessageIds,
                        onMenu = { menuMessage = message },
                        message = message,
                        // 与未读/通知同一发送方口径：自己发的
                        // 永不算接收提醒（见 GroupChatMessage.isMine）。
                        mine = message.isMine(myDeviceId),
                        onTap = {
                            when {
                                message.state == ChatSendState.FAILED ->
                                    sendMessage(message.text, message)
                                // 点自己已发送消息看已读回执详情。
                                message.isMine(myDeviceId) &&
                                    message.state == ChatSendState.SENT ->
                                    receiptDetail = message
                            }
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        // 快捷回复短语：点一条直接发送；管理里增删自定义。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            quickReplies.forEach { phrase ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(AppColors.jadeInset)
                        .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
                        .clickable { sendMessage(phrase, null) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(text = phrase, fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
            }
            TextButton(onClick = { quickManageOpen = true }) {
                Text(L10n.t("管理快捷语"))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(2000) },
                placeholder = { Text(L10n.t("输入消息…")) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                maxLines = 4,
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val text = input
                    input = ""
                    sendMessage(text, null)
                },
                enabled = input.isNotBlank(),
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) { Text(L10n.t("发送"), fontSize = 15.sp) }
        }
    }

    // 已读回执详情：点自己已发送的消息打开，名单对不上
    // 成员表时只报人数（见 ReadReceiptText.detail）。
    receiptDetail?.let { message ->
        Dialog(onDismissRequest = { receiptDetail = null }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = L10n.t("已读回执"),
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = ReadReceiptText.detail(
                            recipientCount = message.recipientCount,
                            readCount = message.readCount,
                            readByNames = message.readByDeviceIds
                                .mapNotNull { memberNames[it] },
                        ),
                        style = MaterialTheme.typography.body1,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = L10n.t("对方打开群聊看到这条才算已读；") +
                            L10n.t("人数以服务器记录为准。"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.6f),
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { receiptDetail = null },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = AppColors.accentDark,
                            contentColor = Color.White,
                        ),
                    ) { Text(L10n.t("知道了")) }
                }
            }
        }
    }

    // 消息置顶/收藏菜单（本机）：点气泡旁「⋯」打开。
    menuMessage?.let { message ->
        val pinned = message.id in pinnedMessageIds
        val favorited = socialLocalStore.isFavorite("group:${message.id}")
        Dialog(onDismissRequest = { menuMessage = null }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.body1,
                        maxLines = 3,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = {
                        pinnedMessageIds = socialLocalStore.toggleMessagePin(
                            "group:${group.groupId}",
                            message.id,
                        )
                        menuMessage = null
                        status = if (pinned) {
                            L10n.t("已取消置顶")
                        } else {
                            L10n.t("已置顶到群聊顶部（只在这台手机）")
                        }
                    }) {
                        Text(
                            if (pinned) {
                                L10n.t("取消置顶")
                            } else {
                                L10n.t("📌 置顶这条消息")
                            },
                            color = AppColors.accentDark,
                        )
                    }
                    TextButton(onClick = {
                        val nowFavorite = socialLocalStore.toggleFavorite(
                            SocialFavorite(
                                id = "group:${message.id}",
                                kind = "group",
                                title = group.name,
                                body = message.senderName +
                                    L10n.t("：") + message.text,
                            ),
                        )
                        menuMessage = null
                        status = if (nowFavorite) {
                            L10n.t("已收藏（社交专区 → 我 → 我的收藏）")
                        } else {
                            L10n.t("已取消收藏")
                        }
                    }) {
                        Text(
                            if (favorited) {
                                L10n.t("取消收藏")
                            } else {
                                L10n.t("★ 收藏这条消息")
                            },
                            color = AppColors.accentDark,
                        )
                    }
                    TextButton(onClick = { menuMessage = null }) {
                        Text(L10n.t("关闭"))
                    }
                }
            }
        }
    }

    if (quickManageOpen) {
        QuickReplyManageDialog(
            phrases = quickReplies,
            onAdd = { phrase ->
                val next = quickReplyStore.add(phrase)
                if (next != null) quickReplies = next
                next != null
            },
            onRemove = { phrase ->
                quickReplies = quickReplyStore.remove(phrase)
            },
            onReset = { quickReplies = quickReplyStore.reset() },
            onClose = { quickManageOpen = false },
        )
    }
}

/** 断网状态条：明示断网与恢复后自动同步，不冒充已连通。 */
@Composable
private fun OfflineBanner() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.accentLight)
            .border(1.dp, AppColors.accent, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = L10n.t("网络已断开：新消息暂时收不到，发送会留在本机；") +
                L10n.t("网络恢复后自动同步，失败的消息自动重发。"),
            style = MaterialTheme.typography.body2,
            color = AppColors.roseStrong,
        )
    }
}

/** 快捷语管理：增删自定义短语、恢复默认；点短语直接发送。 */
@Composable
private fun QuickReplyManageDialog(
    phrases: List<String>,
    onAdd: (String) -> Boolean,
    onRemove: (String) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onClose) {
        Card(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .heightIn(max = 560.dp),
            ) {
                Text(
                    text = L10n.t("快捷回复短语"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = L10n.t("在群聊里点一条短语就直接发送。") +
                        L10n.tp(L10n.t("最多 "), (QuickReplies.MAX_PHRASES), L10n.t(" 条，每条最多 ")) +
                        L10n.tp((QuickReplies.MAX_PHRASE_LENGTH), L10n.t(" 字，只存在这台手机。")),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(phrases, key = { it }) { phrase ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = phrase,
                                style = MaterialTheme.typography.body1,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onRemove(phrase) }) {
                                Text(L10n.t("删除"))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it.take(QuickReplies.MAX_PHRASE_LENGTH)
                        },
                        placeholder = { Text(L10n.t("写一条自己的短语…")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            note = if (onAdd(draft)) {
                                draft = ""
                                null
                            } else {
                                L10n.t("没加上：短语重复、为空或已满 ") +
                                    L10n.tp((QuickReplies.MAX_PHRASES), L10n.t(" 条"))
                            }
                        },
                        enabled = draft.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = AppColors.accentDark,
                            contentColor = Color.White,
                        ),
                    ) { Text(L10n.t("添加")) }
                }
                note?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = it,
                        style = MaterialTheme.typography.caption,
                        color = AppColors.roseStrong,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row {
                    OutlinedButton(
                        onClick = onReset,
                        shape = RoundedCornerShape(12.dp),
                    ) { Text(L10n.t("恢复默认短语")) }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = onClose,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = AppColors.accentDark,
                            contentColor = Color.White,
                        ),
                    ) { Text(L10n.t("完成")) }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: GroupChatMessage,
    mine: Boolean,
    onTap: () -> Unit,
    pinned: Boolean = false,
    onMenu: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) {
            Arrangement.End
        } else {
            Arrangement.Start
        },
    ) {
        Column(
            modifier = Modifier.widthIn(max = 300.dp),
            horizontalAlignment = if (mine) {
                Alignment.End
            } else {
                Alignment.Start
            },
        ) {
            if (!mine) {
                Text(
                    text = message.senderName,
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                )
                Spacer(Modifier.height(2.dp))
            }
            Box(
                modifier = Modifier
                    .clip(
                        RoundedCornerShape(
                            topStart = 14.dp,
                            topEnd = 14.dp,
                            bottomStart = if (mine) 14.dp else 4.dp,
                            bottomEnd = if (mine) 4.dp else 14.dp,
                        ),
                    )
                    .background(
                        if (mine) AppColors.accentLight else AppColors.jadeInset,
                    )
                    .border(
                        1.dp,
                        if (mine) AppColors.accent else AppColors.jadeBorder,
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(
                        // 失败点重试；自己已发送点看已读回执。
                        enabled = message.state == ChatSendState.FAILED ||
                            (mine && message.state == ChatSendState.SENT),
                        onClick = onTap,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                // 消息长按复制原文；点按仍走原逻辑
                // （失败重试 / 自己已发送看已读回执）。
                CopyableText(
                    text = message.text,
                    copyLabel = L10n.t("消息"),
                    style = MaterialTheme.typography.body1,
                    onClick = onTap,
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatChatTime(message.createdAtMs) +
                    (if (pinned) L10n.t(" · 📌已置顶") else "") + when {
                    message.state == ChatSendState.PENDING -> L10n.t(" · 发送中…")
                    message.state == ChatSendState.FAILED ->
                        L10n.t(" · 发送失败，点消息重试")
                    // 已读回执（任务 F）：全部已读、x/y 人已读、
                    // 还没人看分开明示，点消息看名单。
                    mine -> " · " + (
                        ReadReceiptText.summary(
                            message.recipientCount, message.readCount,
                        ) ?: L10n.t("已发送")
                        )
                    else -> ""
                },
                style = MaterialTheme.typography.caption,
                color = if (message.state == ChatSendState.FAILED) {
                    AppColors.roseStrong
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
                },
            )
            TextButton(
                onClick = onMenu,
                modifier = Modifier.heightIn(min = 32.dp),
            ) {
                Text(
                    text = L10n.t("⋯ 置顶/收藏"),
                    style = MaterialTheme.typography.caption,
                    color = AppColors.accentDark,
                )
            }
            }
        }
    }
}

private fun formatChatTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
