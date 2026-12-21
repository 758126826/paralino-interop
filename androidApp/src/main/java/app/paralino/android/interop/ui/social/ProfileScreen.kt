package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.android.interop.social.SocialPost
import app.paralino.android.interop.social.SocialResult
import app.paralino.android.interop.social.SocialUser
import app.paralino.android.interop.social.SocialDraft
import app.paralino.android.interop.social.SocialVideo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.launch

/**
 * 微信式「我」页签：账号（脱敏）、关注/粉丝、我的动态、
 * 我的收藏、草稿箱、我的频道入口。收藏与草稿只在本机。
 */
@Composable
fun ProfileScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    myAccountId: String?,
    maskedIdentifier: String,
    onOpenChannels: () -> Unit,
    onOpenFavorites: () -> Unit,
    refreshKey: Int = 0,
) {
    var following by remember { mutableStateOf<List<SocialUser>>(emptyList()) }
    var followers by remember { mutableStateOf<List<SocialUser>>(emptyList()) }
    var myPosts by remember { mutableStateOf<List<SocialPost>>(emptyList()) }
    var myVideos by remember { mutableStateOf<List<SocialVideo>>(emptyList()) }
    var worksTab by remember { mutableStateOf("posts") }
    var visibilityVideo by remember { mutableStateOf<SocialVideo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var listMode by remember { mutableStateOf<String?>(null) } // following|followers|drafts
    val scope = rememberCoroutineScope()
    var draftRefresh by remember { mutableStateOf(0) }
    // 第5轮：背景图 / 服务器草稿 / 数据导出。
    var coverUrl by remember { mutableStateOf<String?>(null) }
    var serverDrafts by remember {
        mutableStateOf<List<SocialDraft>>(emptyList())
    }
    var exporting by remember { mutableStateOf(false) }
    val profileContext = LocalContext.current
    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val dataUrl = imageUriToDataUrl(profileContext, uri)
                if (dataUrl == null) {
                    error = L10n.t("这张图片读不了或太大了，换一张")
                } else {
                    when (val result = client.setProfileCover(dataUrl)) {
                        is SocialResult.Success -> {
                            coverUrl = result.data
                            notice = L10n.t("主页背景图已换好")
                        }
                        is SocialResult.Failed -> error = result.message
                    }
                }
            }
        }
    }
    // 修复轮8：个人头像选图压缩上传服务器，好友列表/动态/
    // 评论里都显示这张图；旧服务器不支持时明示只存本机失败原因。
    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val base64 = app.paralino.android.interop.avatar
                    .imageUriToAvatarBase64(profileContext, uri)
                if (base64 == null) {
                    error = L10n.t("这张图片读不了或太大了，换一张")
                } else {
                    when (
                        val result = app.paralino.android.interop
                            .ServerConfig.avatarClient(profileContext)
                            .uploadProfileAvatar(base64)
                    ) {
                        is app.paralino.android.interop.avatar
                            .AvatarClient.Result.Success ->
                            notice = L10n.t(
                                "头像已换好，好友在列表和动态里都能看到",
                            )
                        is app.paralino.android.interop.avatar
                            .AvatarClient.Result.Failed ->
                            error = result.message
                    }
                }
            }
        }
    }
    val exportSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null && !exporting) {
            exporting = true
            scope.launch {
                when (val result = client.exportSocial()) {
                    is SocialResult.Success -> {
                        val written = runCatching {
                            profileContext.contentResolver
                                .openOutputStream(uri)?.use { out ->
                                    out.write(
                                        result.data.toByteArray(
                                            Charsets.UTF_8,
                                        ),
                                    )
                                } ?: error("no stream")
                        }.isSuccess
                        if (written) {
                            notice = L10n.t("社交数据已导出到你选的文件里")
                        } else {
                            error = L10n.t("文件写不进去，换个位置再试")
                        }
                    }
                    is SocialResult.Failed -> error = result.message
                }
                exporting = false
            }
        }
    }
    val drafts = remember(refreshKey, listMode, draftRefresh) {
        localStore.allDrafts()
    }
    val favoriteCount = remember(refreshKey) { localStore.favorites().size }

    fun refresh() {
        scope.launch {
            when (val result = client.following()) {
                is SocialResult.Success -> following = result.data
                is SocialResult.Failed -> Unit
            }
            when (val result = client.followers()) {
                is SocialResult.Success -> followers = result.data
                is SocialResult.Failed -> Unit
            }
            // 我的动态：个人页接口（置顶在前）；旧服务器无此接口
            // 时回退时间线筛选。
            val mine = myAccountId
            if (mine != null) {
                when (val result = client.userProfile(mine)) {
                    is SocialResult.Success -> coverUrl = result.data.coverUrl
                    is SocialResult.Failed -> Unit
                }
                when (val result = client.drafts()) {
                    is SocialResult.Success -> serverDrafts = result.data
                    is SocialResult.Failed -> Unit
                }
                when (val result = client.userVideos(mine)) {
                    is SocialResult.Success -> myVideos = result.data
                    is SocialResult.Failed -> Unit
                }
            }
            if (mine != null) {
                when (val result = client.userPosts(mine)) {
                    is SocialResult.Success -> myPosts = result.data
                    is SocialResult.Failed ->
                        when (val feed = client.feed(limit = 50)) {
                            is SocialResult.Success -> myPosts =
                                feed.data.posts
                                    .filter { it.authorId == mine }
                            is SocialResult.Failed -> error = feed.message
                        }
                }
            }
        }
    }
    LaunchedEffect(refreshKey) { refresh() }

    fun toggleFollow(accountId: String) {
        val follow = following.none { it.accountId == accountId }
        scope.launch {
            when (val result = client.follow(accountId, follow)) {
                is SocialResult.Success -> {
                    refresh()
                    notice = if (follow) L10n.t("已关注") else L10n.t("已取消关注")
                }
                is SocialResult.Failed -> error = result.message
            }
        }
    }

    // 修复轮8：加密与密钥 / 推送设置子页。
    var showE2eSecurity by remember { mutableStateOf(false) }
    var showPushSettings by remember { mutableStateOf(false) }
    if (showE2eSecurity) {
        E2eSecurityScreen(onBack = { showE2eSecurity = false })
        return
    }
    if (showPushSettings) {
        app.paralino.android.interop.ui.push.PushSettingsScreen(
            onBack = { showPushSettings = false },
        )
        return
    }

    val mode = listMode
    if (mode != null) {
        Column(modifier = Modifier.fillMaxSize()) {
            SocialTopBar(
                title = when (mode) {
                    "following" -> L10n.t("我关注的")
                    "followers" -> L10n.t("关注我的")
                    else -> L10n.t("草稿箱")
                },
                onBack = { listMode = null },
            )
            notice?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.body2,
                    color = socialAccentTextColor(),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            error?.let {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    SocialErrorBar(it)
                }
            }
            when (mode) {
                "drafts" -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                    if (serverDrafts.isNotEmpty()) {
                        Text(
                            L10n.t("服务器草稿（换手机还在，可定时发布）"),
                            fontWeight = FontWeight.Bold,
                            color = socialAccentTextColor(),
                            modifier = Modifier.padding(
                                horizontal = 16.dp, vertical = 6.dp,
                            ),
                        )
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(serverDrafts, key = { it.id }) { draft ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colors.surface)
                                        .border(
                                            1.dp, socialBorderColor(),
                                            RoundedCornerShape(14.dp),
                                        )
                                        .padding(14.dp),
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            when (draft.status) {
                                                "scheduled" -> L10n.tp(
                                                    L10n.t("🕐 定时发布 · "),
                                                    socialTimeText(
                                                        draft.publishAtMs,
                                                    ),
                                                )
                                                "published" ->
                                                    L10n.t("✅ 已发布")
                                                "failed" ->
                                                    L10n.t("⚠ 发布失败（被限制或含违规词）")
                                                else -> L10n.t("📝 草稿")
                                            },
                                            fontWeight = FontWeight.SemiBold,
                                            style = MaterialTheme
                                                .typography.body2,
                                            color = socialAccentTextColor(),
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            draft.text,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (draft.status != "published") {
                                        TextButton(onClick = {
                                            scope.launch {
                                                when (
                                                    val result = client
                                                        .publishDraft(draft.id)
                                                ) {
                                                    is SocialResult.Success -> {
                                                        notice = L10n.t("草稿已发布")
                                                        refresh()
                                                    }
                                                    is SocialResult.Failed ->
                                                        error = result.message
                                                }
                                            }
                                        }) {
                                            Text(
                                                L10n.t("发布"),
                                                color = socialAccentTextColor(),
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            when (
                                                val result = client
                                                    .deleteDraft(draft.id)
                                            ) {
                                                is SocialResult.Success -> {
                                                    notice = L10n.t("草稿已删除")
                                                    refresh()
                                                }
                                                is SocialResult.Failed ->
                                                    error = result.message
                                            }
                                        }
                                    }) {
                                        Text(
                                            L10n.t("删除"),
                                            color = AppColors.roseStrong,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            L10n.t("本机草稿（只在这台手机）"),
                            fontWeight = FontWeight.Bold,
                            color = socialAccentTextColor(),
                            modifier = Modifier.padding(
                                horizontal = 16.dp, vertical = 6.dp,
                            ),
                        )
                    }
                    if (drafts.isEmpty() && serverDrafts.isEmpty()) {
                        SocialEmpty(
                            L10n.t("草稿箱是空的。发动态、评论、聊天时没发完的文字") +
                                L10n.t("会自动存在这里（只在这台手机）。"),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(drafts, key = { it.first }) { (key, text) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colors.surface)
                                        .border(
                                            1.dp,
                                            socialBorderColor(),
                                            RoundedCornerShape(14.dp),
                                        )
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            draftLabel(key),
                                            fontWeight = FontWeight.SemiBold,
                                            style = MaterialTheme.typography.body2,
                                            color = socialAccentTextColor(),
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    TextButton(onClick = {
                                        localStore.clearDraft(key)
                                        draftRefresh += 1
                                        notice = L10n.t("草稿已删除")
                                    }) {
                                        Text(
                                            L10n.t("删除"),
                                            color = AppColors.roseStrong,
                                        )
                                    }
                                }
                            }
                            item { Spacer(Modifier.height(16.dp)) }
                        }
                    }
                    }
                }
                else -> {
                    val users = if (mode == "following") following else followers
                    if (users.isEmpty()) {
                        SocialEmpty(
                            if (mode == "following") {
                                L10n.t("还没关注任何人。在朋友圈点「＋ 关注」即可。")
                            } else {
                                L10n.t("还没有人关注你。发点动态，朋友就能关注你了。")
                            },
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(users, key = { it.accountId }) { user ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colors.surface)
                                        .border(
                                            1.dp,
                                            socialBorderColor(),
                                            RoundedCornerShape(14.dp),
                                        )
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SocialAvatar(user.displayName, sizeDp = 44, accountId = user.accountId)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            user.displayName,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        user.masked?.let {
                                            Text(
                                                it,
                                                style = MaterialTheme.typography.caption,
                                                color = MaterialTheme.colors
                                                    .onSurface.copy(alpha = 0.55f),
                                            )
                                        }
                                    }
                                    if (user.accountId != myAccountId) {
                                        TextButton(onClick = {
                                            toggleFollow(user.accountId)
                                        }) {
                                            Text(
                                                if (following.any {
                                                        it.accountId ==
                                                            user.accountId
                                                    }
                                                ) {
                                                    L10n.t("已关注")
                                                } else {
                                                    L10n.t("＋ 关注")
                                                },
                                                color = socialAccentTextColor(),
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                            item { Spacer(Modifier.height(16.dp)) }
                        }
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                // 第5轮：个人主页背景图（好友和访客都能看到）。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(socialInsetColor())
                        .border(
                            1.dp, socialBorderColor(),
                            RoundedCornerShape(16.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val cover = coverUrl
                    if (cover != null) {
                        SocialRemoteImage(
                            client = client,
                            imageUrl = cover,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout
                                .ContentScale.Crop,
                        )
                    } else {
                        Text(
                            L10n.t("还没有主页背景图"),
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.55f),
                            style = MaterialTheme.typography.body2,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { coverPicker.launch("image/*") }) {
                        Text(
                            L10n.t("🖼 换背景图"),
                            color = socialAccentTextColor(),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (coverUrl != null) {
                        TextButton(onClick = {
                            scope.launch {
                                when (
                                    val result =
                                        client.setProfileCover(null)
                                ) {
                                    is SocialResult.Success -> {
                                        coverUrl = null
                                        notice = L10n.t("背景图已去掉")
                                    }
                                    is SocialResult.Failed ->
                                        error = result.message
                                }
                            }
                        }) {
                            Text(
                                L10n.t("去掉背景图"),
                                color = AppColors.roseStrong,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.clickable {
                            avatarPicker.launch("image/*")
                        },
                    ) {
                        SocialAvatar(
                            L10n.t("我"), sizeDp = 64,
                            accountId = myAccountId,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(
                            text = maskedIdentifier,
                            style = MaterialTheme.typography.h6.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = L10n.t("点头像换头像，好友都能看到"),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.65f),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    StatCell(
                        value = following.size,
                        label = L10n.t("关注"),
                        modifier = Modifier.weight(1f),
                    ) { listMode = "following" }
                    StatCell(
                        value = followers.size,
                        label = L10n.t("粉丝"),
                        modifier = Modifier.weight(1f),
                    ) { listMode = "followers" }
                    StatCell(
                        value = myPosts.size,
                        label = L10n.t("动态"),
                        modifier = Modifier.weight(1f),
                    ) { worksTab = "posts" }
                    StatCell(
                        value = myVideos.size,
                        label = L10n.t("视频"),
                        modifier = Modifier.weight(1f),
                    ) { worksTab = "videos" }
                }
            }
        }
        error?.let { message ->
            item { SocialErrorBar(message) { refresh() } }
        }
        notice?.let { message ->
            item {
                Text(
                    text = message,
                    style = MaterialTheme.typography.body2,
                    color = socialAccentTextColor(),
                )
            }
        }
        item {
            ProfileEntry(
                icon = "★",
                title = L10n.t("我的收藏"),
                subtitle = L10n.tp(
                    favoriteCount,
                    L10n.t(" 条 · 只在这台手机"),
                ),
                onClick = onOpenFavorites,
            )
        }
        item {
            ProfileEntry(
                icon = "📝",
                title = L10n.t("草稿箱"),
                subtitle = L10n.tp(
                    L10n.t("服务器 "),
                    serverDrafts.count { it.status != "published" },
                    L10n.t(" 条 · 本机 "),
                    drafts.size,
                    L10n.t(" 条"),
                ),
                onClick = { listMode = "drafts" },
            )
        }
        item {
            ProfileEntry(
                icon = "⬇",
                title = L10n.t("导出我的社交数据"),
                subtitle = if (exporting) {
                    L10n.t("正在导出…")
                } else {
                    L10n.t("动态/草稿/聊天记录存成一个文件（图片视频只列名字）")
                },
                onClick = {
                    if (!exporting) {
                        exportSaver.launch("mylove-social-export.json")
                    }
                },
            )
        }
        item {
            ProfileEntry(
                icon = "📣",
                title = L10n.t("我的频道"),
                subtitle = L10n.t("创建和订阅的频道"),
                onClick = onOpenChannels,
            )
        }
        item {
            ProfileEntry(
                icon = "🔒",
                title = L10n.t("加密与密钥"),
                subtitle = L10n.t("公钥指纹核验、密钥轮换、换机备份码"),
                onClick = { showE2eSecurity = true },
            )
        }
        item {
            ProfileEntry(
                icon = "🔔",
                title = L10n.t("推送设置"),
                subtitle = L10n.t("各厂商推送通道状态、注册推送"),
                onClick = { showPushSettings = true },
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = L10n.t("我的作品"),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.subtitle1,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 6.dp),
                )
                listOf(
                    "posts" to L10n.t("动态"),
                    "videos" to L10n.t("视频"),
                ).forEach { (tab, label) ->
                    val selected = worksTab == tab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (selected) {
                                    socialSelectedColor()
                                } else {
                                    socialInsetColor()
                                },
                            )
                            .border(
                                1.dp,
                                if (selected) {
                                    AppColors.accent
                                } else {
                                    socialBorderColor()
                                },
                                RoundedCornerShape(50),
                            )
                            .clickable { worksTab = tab }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = label,
                            color = socialAccentTextColor(),
                            fontWeight = if (selected) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
        if (worksTab == "videos") {
            if (myVideos.isEmpty()) {
                item {
                    SocialEmpty(
                        L10n.t("还没发过短视频。去「发现 → 短视频」发第一条吧。"),
                    )
                }
            }
            items(myVideos.chunked(3)) { rowVideos ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowVideos.forEach { video ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colors.surface)
                                .border(
                                    1.dp,
                                    socialBorderColor(),
                                    RoundedCornerShape(12.dp),
                                )
                                .combinedClickable(
                                    onClick = { visibilityVideo = video },
                                    onLongClick = {
                                        visibilityVideo = video
                                    },
                                )
                                .padding(6.dp),
                        ) {
                            if (video.coverUrl != null) {
                                SocialRemoteImage(
                                    client = client,
                                    imageUrl = video.coverUrl,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(120.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                    contentScale =
                                        androidx.compose.ui.layout
                                            .ContentScale.Crop,
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(120.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(socialInsetColor()),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("🎬", fontSize = 32.sp)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = video.caption.ifBlank {
                                    L10n.t("[短视频]")
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.caption,
                            )
                            Text(
                                text = L10n.tp(
                                    L10n.t("♥ "),
                                    video.likeCount,
                                    L10n.t(" · 💬 "),
                                    video.commentCount,
                                ),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.6f),
                            )
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                SocialChip(video.visibility.label)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "⋯",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = socialAccentTextColor(),
                                    modifier = Modifier.clickable {
                                        visibilityVideo = video
                                    }.padding(horizontal = 6.dp),
                                )
                            }
                        }
                    }
                    repeat(3 - rowVideos.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            if (myPosts.isEmpty()) {
                item {
                    SocialEmpty(
                        L10n.t("还没发过动态。去「发现 → 朋友圈」发第一条吧。"),
                    )
                }
            }
            items(myPosts, key = { it.id }) { post ->
                PostCard(
                    client = client,
                    post = post,
                    myAccountId = myAccountId,
                    isFollowing = false,
                    onToggleFollow = {},
                    onOpenDetail = {},
                    onPostChanged = { updated ->
                        myPosts = myPosts.map {
                            if (it.id == updated.id) updated else it
                        }.sortedByDescending { it.pinned }
                    },
                    onPostDeleted = { deletedId ->
                        myPosts = myPosts.filterNot { it.id == deletedId }
                    },
                    onHashtag = {},
                    onError = { error = it },
                    onNotice = { notice = it },
                    localStore = localStore,
                )
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    visibilityVideo?.let { video ->
        VideoVisibilityDialog(
            client = client,
            video = video,
            onDismiss = { visibilityVideo = null },
            onChanged = { updated ->
                myVideos = myVideos.map {
                    if (it.id == updated.id) updated else it
                }
            },
            onNotice = { notice = it },
            onError = { error = it },
        )
    }
}

private fun draftLabel(key: String): String = when {
    key == "post" -> L10n.t("发动态草稿")
    key == "video" -> L10n.t("短视频标题草稿")
    key.startsWith("comment:") -> L10n.t("评论草稿")
    key.startsWith("dm:") -> L10n.t("聊天草稿")
    key.startsWith("channel:") -> L10n.t("频道发帖草稿")
    else -> L10n.t("草稿")
}

@Composable
private fun StatCell(
    value: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(socialInsetColor())
            .border(1.dp, socialBorderColor(), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value.toString(),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = socialAccentTextColor(),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
        )
    }
}

@Composable
private fun ProfileEntry(
    icon: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .border(1.dp, socialBorderColor(), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 20.sp, color = socialAccentTextColor())
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(
                subtitle,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
        }
        Text(
            text = "›",
            fontSize = 20.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
        )
    }
}

/** 我的收藏列表（本机快照，可删）。 */
@Composable
fun FavoritesScreen(
    localStore: SocialLocalStore,
    onBack: () -> Unit,
) {
    var favorites by remember { mutableStateOf(localStore.favorites()) }
    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = L10n.t("我的收藏"), onBack = onBack)
        Text(
            text = L10n.t("收藏只存在这台手机上，原文删了这里还在；换手机不跟随。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (favorites.isEmpty()) {
            SocialEmpty(
                L10n.t("还没有收藏。长按聊天消息、或点动态右下角 ☆ 就能收藏。"),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(favorites, key = { it.id }) { favorite ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colors.surface)
                            .border(
                                1.dp,
                                socialBorderColor(),
                                RoundedCornerShape(14.dp),
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SocialChip(
                                    when (favorite.kind) {
                                        "dm" -> L10n.t("聊天")
                                        "group" -> L10n.t("群聊")
                                        "post" -> L10n.t("动态")
                                        "channel" -> L10n.t("频道")
                                        "video" -> L10n.t("短视频")
                                        else -> L10n.t("收藏")
                                    },
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    favorite.title,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.body2,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    socialTimeText(favorite.savedAtMs),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.55f),
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                favorite.body,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = {
                            localStore.removeFavorite(favorite.id)
                            favorites = localStore.favorites()
                        }) {
                            Text(
                                L10n.t("删除"),
                                color = AppColors.roseStrong,
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}
