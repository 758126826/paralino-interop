package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.social.SocialChannel
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.android.interop.social.SocialPost
import app.paralino.android.interop.social.SocialResult
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.launch

/**
 * 频道（Telegram 式）：创建频道（公开/不公开）、订阅/取消订阅、
 * 频道动态列表、频道主发帖（图文）。发帖草稿本机保存。
 */
@Composable
fun ChannelsScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    myAccountId: String?,
    onBack: () -> Unit,
) {
    var tabMine by remember { mutableStateOf(true) }
    var channels by remember { mutableStateOf<List<SocialChannel>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var openChannel by remember { mutableStateOf<SocialChannel?>(null) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = client.channels(mine = tabMine)) {
                is SocialResult.Success -> {
                    channels = result.data
                    error = null
                }
                is SocialResult.Failed -> error = result.message
            }
            loading = false
        }
    }
    LaunchedEffect(tabMine) { refresh() }

    val channel = openChannel
    if (channel != null) {
        ChannelDetailScreen(
            client = client,
            localStore = localStore,
            myAccountId = myAccountId,
            channel = channel,
            onBack = { openChannel = null },
            onChannelChanged = { updated ->
                openChannel = updated
                channels = channels.map {
                    if (it.id == updated.id) updated else it
                }
            },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = L10n.t("频道"), onBack = onBack) {
            TextButton(onClick = { showCreate = true }) {
                Text(
                    L10n.t("＋ 创建频道"),
                    color = AppColors.accentDark,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            listOf(true to L10n.t("我的频道"), false to L10n.t("发现频道"))
                .forEach { (mine, label) ->
                    val selected = tabMine == mine
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (selected) {
                                    AppColors.accentLight
                                } else {
                                    AppColors.jadeInset
                                },
                            )
                            .border(
                                1.dp,
                                if (selected) {
                                    AppColors.accent
                                } else {
                                    AppColors.jadeBorder
                                },
                                RoundedCornerShape(50),
                            )
                            .clickable { tabMine = mine }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            label,
                            color = AppColors.accentDark,
                            fontWeight = if (selected) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { refresh() }) {
                Text(L10n.t("刷新"), color = AppColors.accentDark)
            }
        }
        notice?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.body2,
                color = AppColors.accentDark,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        error?.let {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SocialErrorBar(it) { refresh() }
            }
        }
        when {
            loading && channels.isEmpty() -> SocialLoading()
            channels.isEmpty() -> SocialEmpty(
                if (tabMine) {
                    L10n.t("还没有频道。点右上角「创建频道」，") +
                        L10n.t("或去「发现频道」订阅别人的。")
                } else {
                    L10n.t("暂时没有公开频道。自己创建一个吧。")
                },
            )
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(channels, key = { it.id }) { item ->
                    ChannelRow(
                        channel = item,
                        mine = myAccountId != null &&
                            item.ownerId == myAccountId,
                        onOpen = { openChannel = item },
                        onToggleSubscribe = {
                            val subscribe = !item.subscribed
                            scope.launch {
                                when (
                                    val result = client.subscribeChannel(
                                        item.id,
                                        subscribe,
                                    )
                                ) {
                                    is SocialResult.Success -> {
                                        channels = channels.map {
                                            if (it.id == item.id) {
                                                it.copy(subscribed = subscribe)
                                            } else {
                                                it
                                            }
                                        }
                                        notice = if (subscribe) {
                                            L10n.t("已订阅，新动态在频道里看")
                                        } else {
                                            L10n.t("已取消订阅")
                                        }
                                    }
                                    is SocialResult.Failed ->
                                        error = result.message
                                }
                            }
                        },
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    if (showCreate) {
        CreateChannelDialog(
            client = client,
            onDismiss = { showCreate = false },
            onCreated = { created ->
                showCreate = false
                tabMine = true
                channels = listOf(created) +
                    channels.filterNot { it.id == created.id }
                notice = L10n.t("频道已创建，你是频道主")
                openChannel = created
            },
            onError = { error = it },
        )
    }
}

@Composable
private fun ChannelRow(
    channel: SocialChannel,
    mine: Boolean,
    onOpen: () -> Unit,
    onToggleSubscribe: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SocialAvatar(channel.name, sizeDp = 48)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    channel.name,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.body1,
                )
                Spacer(Modifier.width(6.dp))
                SocialChip(
                    if (channel.isPublic) L10n.t("公开") else L10n.t("不公开"),
                )
                if (mine) {
                    Spacer(Modifier.width(6.dp))
                    SocialChip(L10n.t("我是频道主"))
                }
            }
            if (channel.desc.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    channel.desc,
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                    maxLines = 2,
                )
            }
            channel.subscriberCount?.let { count ->
                Spacer(Modifier.height(2.dp))
                Text(
                    L10n.tp(count, L10n.t(" 人订阅")),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                )
            }
        }
        if (!mine) {
            TextButton(onClick = onToggleSubscribe) {
                Text(
                    if (channel.subscribed) L10n.t("已订阅") else L10n.t("订阅"),
                    color = AppColors.accentDark,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            text = "›",
            fontSize = 20.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
        )
    }
}

@Composable
private fun CreateChannelDialog(
    client: SocialClient,
    onDismiss: () -> Unit,
    onCreated: (SocialChannel) -> Unit,
    onError: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var isPublic by remember { mutableStateOf(true) }
    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("创建频道")) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    placeholder = { Text(L10n.t("频道名（必填）")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it.take(200) },
                    placeholder = { Text(L10n.t("频道介绍（可不填）")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 3,
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            L10n.t("公开频道"),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            L10n.t("公开：所有登录用户能在「发现频道」看到并订阅；不公开：只有知道的人能进。"),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.6f),
                        )
                    }
                    Switch(
                        checked = isPublic,
                        onCheckedChange = { isPublic = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppColors.accentDark,
                        ),
                    )
                }
                Text(
                    L10n.t("频道里只有频道主能发帖，订阅者看动态。"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !creating,
                onClick = {
                    creating = true
                    scope.launch {
                        when (
                            val result = client.createChannel(
                                name = name.trim(),
                                desc = desc.trim(),
                                isPublic = isPublic,
                            )
                        ) {
                            is SocialResult.Success -> onCreated(result.data)
                            is SocialResult.Failed -> {
                                creating = false
                                onError(result.message)
                            }
                        }
                    }
                },
            ) {
                Text(
                    if (creating) L10n.t("创建中…") else L10n.t("创建"),
                    color = AppColors.accentDark,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(L10n.t("取消")) }
        },
    )
}

/** 频道详情：动态列表 + 订阅 + 频道主发帖（草稿本机）。 */
@Composable
fun ChannelDetailScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    myAccountId: String?,
    channel: SocialChannel,
    onBack: () -> Unit,
    onChannelChanged: (SocialChannel) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var posts by remember(channel.id) {
        mutableStateOf<List<SocialPost>>(emptyList())
    }
    var loading by remember(channel.id) { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var draft by remember(channel.id) {
        mutableStateOf(localStore.draft("channel:${channel.id}"))
    }
    var imageDataUrl by remember(channel.id) { mutableStateOf<String?>(null) }
    var publishing by remember { mutableStateOf(false) }
    // ownerId 缺失时先显示发帖框，服务器会拦非频道主并回错明示。
    val isOwner = channel.ownerId == null ||
        (myAccountId != null && channel.ownerId == myAccountId)

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = client.channelPosts(channel.id)) {
                is SocialResult.Success -> {
                    posts = result.data
                    error = null
                }
                is SocialResult.Failed -> error = result.message
            }
            loading = false
        }
    }
    LaunchedEffect(channel.id) { refresh() }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val dataUrl = imageUriToDataUrl(context, uri)
                if (dataUrl == null) {
                    error = L10n.t("这张图片读不了或太大了，换一张试试")
                } else {
                    imageDataUrl = dataUrl
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = channel.name, onBack = onBack) {
            if (channel.ownerId != myAccountId) {
                TextButton(onClick = {
                    val subscribe = !channel.subscribed
                    scope.launch {
                        when (
                            val result =
                                client.subscribeChannel(channel.id, subscribe)
                        ) {
                            is SocialResult.Success -> {
                                onChannelChanged(
                                    channel.copy(subscribed = subscribe),
                                )
                                notice = if (subscribe) {
                                    L10n.t("已订阅")
                                } else {
                                    L10n.t("已取消订阅")
                                }
                            }
                            is SocialResult.Failed -> error = result.message
                        }
                    }
                }) {
                    Text(
                        if (channel.subscribed) L10n.t("已订阅") else L10n.t("订阅"),
                        color = AppColors.accentDark,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (channel.desc.isNotBlank()) {
            Text(
                text = channel.desc,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        notice?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.body2,
                color = AppColors.accentDark,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        error?.let {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SocialErrorBar(it) { refresh() }
            }
        }
        when {
            loading && posts.isEmpty() -> Box(modifier = Modifier.weight(1f)) {
                SocialLoading()
            }
            posts.isEmpty() -> Box(modifier = Modifier.weight(1f)) {
                SocialEmpty(
                    if (isOwner) {
                        L10n.t("频道里还没有动态，在下方发第一条吧。")
                    } else {
                        L10n.t("频道主还没发动态，过会儿再来看看。")
                    },
                )
            }
            else -> LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(posts, key = { it.id }) { post ->
                    PostCard(
                        client = client,
                        post = post,
                        myAccountId = myAccountId,
                        isFollowing = false,
                        onToggleFollow = {},
                        onOpenDetail = {},
                        onPostChanged = { updated ->
                            posts = posts.map {
                                if (it.id == updated.id) updated else it
                            }
                        },
                        onPostDeleted = { deletedId ->
                            posts = posts.filterNot { it.id == deletedId }
                        },
                        onHashtag = {},
                        onError = { error = it },
                        onNotice = { notice = it },
                        localStore = localStore,
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
        if (isOwner) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it.take(2000)
                            localStore.saveDraft("channel:${channel.id}", draft)
                        },
                        placeholder = { Text(L10n.t("以频道主身份发动态…")) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        maxLines = 3,
                    )
                    Spacer(Modifier.width(8.dp))
                    SocialPrimaryButton(
                        text = if (publishing) {
                            L10n.t("发布中…")
                        } else {
                            L10n.t("发布")
                        },
                        enabled = !publishing &&
                            (draft.isNotBlank() || imageDataUrl != null),
                    ) {
                        publishing = true
                        scope.launch {
                            when (
                                val result = client.postToChannel(
                                    channelId = channel.id,
                                    text = draft.trim(),
                                    imageDataUrl = imageDataUrl,
                                )
                            ) {
                                is SocialResult.Success -> {
                                    posts = listOf(result.data) +
                                        posts.filterNot {
                                            it.id == result.data.id
                                        }
                                    draft = ""
                                    imageDataUrl = null
                                    localStore.clearDraft(
                                        "channel:${channel.id}",
                                    )
                                    notice = L10n.t("已发布到频道")
                                }
                                is SocialResult.Failed ->
                                    error = result.message
                            }
                            publishing = false
                        }
                    }
                }
                TextButton(onClick = { imagePicker.launch("image/*") }) {
                    Text(
                        if (imageDataUrl == null) {
                            L10n.t("🖼 加图片")
                        } else {
                            L10n.t("🖼 已选图片（点换一张）")
                        },
                        color = AppColors.accentDark,
                    )
                }
            }
        } else {
            Text(
                text = L10n.t("只有频道主能发帖，你订阅后就能看新动态。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}
