package app.paralino.android.interop.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.android.interop.chat.ChatSendState
import app.paralino.android.interop.chat.GroupChatClient
import app.paralino.android.interop.chat.GroupChatMessage
import app.paralino.android.interop.chat.GroupChatResult
import app.paralino.android.interop.chat.GroupChatStore
import app.paralino.android.interop.chat.GroupChatSync
import app.paralino.android.interop.group.OwnGroup
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 群聊界面（自研）：主页/群组页入口卡（未读数）→ 选群 →
 * 会话（文字消息、增量接收、已读/未读）。白玉嫩粉与全站一致。
 *
 * 接收：入口卡可见期间每 30 秒增量同步全部群组（未读数实时
 * 更新）；会话打开期间每 5 秒同步当前群并标已读。发送先落
 * 本机 pending，服务器确认转已发送，失败明示可点重试。
 */

@Composable
fun GroupChatEntryCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { GroupChatStore(context.applicationContext) }
    val client = remember(context) { GroupChatClient(context.applicationContext) }
    var groups by remember { mutableStateOf<List<OwnGroup>>(emptyList()) }
    var unreadTotal by remember { mutableStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }

    fun refreshUnread() {
        val me = runCatching { client.myDeviceId() }.getOrNull()
        unreadTotal = groups.sumOf { store.unreadCount(it.groupId, me) }
    }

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

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
            .clickable { open = true },
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "群聊",
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        unreadTotal > 0 -> "有 $unreadTotal 条未读消息，点这里查看"
                        groups.isNotEmpty() ->
                            "和 ${groups.size} 个群组的家人文字聊天"
                        loadFailed -> "群组没拉到，点这里重试"
                        else -> "加入群组后就能和家人文字聊天"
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
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(AppColors.roseStrong)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (unreadTotal > 99) "99+" else "$unreadTotal",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = "点这里进入 ›",
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = AppColors.accentDark,
            )
        }
    }

    if (open) {
        GroupChatHost(
            initialGroupId = null,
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
                for (group in result.data) {
                    GroupChatSync.syncGroup(
                        context.applicationContext, group.groupId,
                    )
                }
                refreshUnread()
            }
            is GroupChatResult.Failed -> loadError = result.message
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
                    TextButton(onClick = onClose) {
                        Text("← 返回", fontSize = 15.sp)
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "群聊",
                        style = MaterialTheme.typography.h6.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
                Spacer(Modifier.height(8.dp))
                when {
                    loadError != null -> Text(
                        text = "群组加载失败：$loadError",
                        style = MaterialTheme.typography.body2,
                        color = AppColors.roseStrong,
                    )
                    groups.isEmpty() -> Text(
                        text = "还没有加入群组。先到群组页创建或用邀请码" +
                            "加入，之后就能在这里和家人聊天。",
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.75f),
                    )
                    else -> groups.forEach { group ->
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
                                        text = "${group.memberCount} 位成员" +
                                            if (unread > 0) {
                                                " · $unread 条未读"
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
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(AppColors.roseStrong)
                                            .padding(
                                                horizontal = 8.dp,
                                                vertical = 2.dp,
                                            ),
                                    ) {
                                        Text(
                                            text = if (unread > 99) {
                                                "99+"
                                            } else {
                                                "$unread"
                                            },
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    text = "进入 ›",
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

    fun refreshFromStore() {
        messages = store.loadMessages(group.groupId)
        store.markRead(group.groupId)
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
                is GroupChatResult.Failed -> status = result.message
            }
            delay(5_000L)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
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

    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回", fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
            Column {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.h6.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = "${group.memberCount} 位成员 · 群聊",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
            }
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

        if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "还没有消息，在下方输入第一句和家人打招呼吧。",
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
                items(messages, key = { it.id + it.clientId.orEmpty() }) { message ->
                    ChatBubble(
                        message = message,
                        mine = message.clientId != null ||
                            (myDeviceId != null &&
                                message.senderDeviceId == myDeviceId),
                        onRetry = {
                            if (message.state == ChatSendState.FAILED) {
                                sendMessage(message.text, message)
                            }
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(2000) },
                placeholder = { Text("输入消息…") },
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
            ) { Text("发送", fontSize = 15.sp) }
        }
    }
}

@Composable
private fun ChatBubble(
    message: GroupChatMessage,
    mine: Boolean,
    onRetry: () -> Unit,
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
                        enabled = message.state == ChatSendState.FAILED,
                        onClick = onRetry,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.body1,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = formatChatTime(message.createdAtMs) + when {
                    message.state == ChatSendState.PENDING -> " · 发送中…"
                    message.state == ChatSendState.FAILED ->
                        " · 发送失败，点消息重试"
                    mine && message.recipientCount == 0 ->
                        " · 已存入信箱，群里只有你，没人能收到"
                    mine && (message.readCount ?: 0) > 0 ->
                        " · 已发送 · ${message.readCount} 人已读"
                    mine -> " · 已发送"
                    else -> ""
                },
                style = MaterialTheme.typography.caption,
                color = if (message.state == ChatSendState.FAILED) {
                    AppColors.roseStrong
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
                },
            )
        }
    }
}

private fun formatChatTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
