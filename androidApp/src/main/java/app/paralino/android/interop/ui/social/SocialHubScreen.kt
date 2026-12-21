package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.core.ui.theme.AppColors

private enum class SocialTab(val icon: String) {
    MESSAGES("💬"),
    CONTACTS("👥"),
    DISCOVER("🧭"),
    PROFILE("👤"),
    ;

    val label: String
        get() = when (this) {
            MESSAGES -> L10n.t("消息")
            CONTACTS -> L10n.t("通讯录")
            DISCOVER -> L10n.t("发现")
            PROFILE -> L10n.t("我")
        }
}

private sealed interface SocialRoute {
    data object Tabs : SocialRoute
    data class Dm(val accountId: String, val name: String) : SocialRoute
    data class Feed(val initialPostId: String? = null) : SocialRoute
    data class Videos(val initialVideoId: String? = null) : SocialRoute
    data class Channels(val initialChannelId: String? = null) :
        SocialRoute
    data object Favorites : SocialRoute
}

/**
 * 社交专区（微信式，独立界面，与家人互通分开）：
 * 底部页签 消息 / 通讯录 / 发现 / 我。
 * - 消息：聊天列表（好友 1v1，置顶/草稿）+ 频道/收藏入口
 * - 通讯录：好友、添加好友、新的朋友
 * - 发现：朋友圈（动态广场）、短视频、频道
 * - 我：账号、关注/粉丝、我的动态、收藏、草稿箱
 * 游客在导航层拦截注册，不进本页。
 */
@Composable
fun SocialHubScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember(context) { ServerConfig.socialClient(context) }
    val localStore = remember(context) { SocialLocalStore(context) }
    val session = remember(context) {
        AccountSessionStore(context.applicationContext).load()
    }
    val myAccountId = session?.accountId
    val maskedIdentifier = session?.maskedIdentifier ?: L10n.t("已登录账号")
    var tab by remember { mutableStateOf(SocialTab.MESSAGES) }
    var route by remember { mutableStateOf<SocialRoute>(SocialRoute.Tabs) }
    var refreshKey by remember { mutableStateOf(0) }
    val friendPending by app.paralino.android.interop.friend
        .FriendRequestBadge.pendingCount.collectAsState()

    fun backToTabs() {
        route = SocialRoute.Tabs
        refreshKey += 1
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .statusBarsPadding(),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            when (val current = route) {
                is SocialRoute.Dm -> DmScreen(
                    client = client,
                    localStore = localStore,
                    myAccountId = myAccountId,
                    peerAccountId = current.accountId,
                    peerName = current.name,
                    onBack = ::backToTabs,
                )
                is SocialRoute.Feed -> FeedScreen(
                    client = client,
                    localStore = localStore,
                    myAccountId = myAccountId,
                    onBack = ::backToTabs,
                    initialPostId = current.initialPostId,
                )
                is SocialRoute.Videos -> VideoFeedScreen(
                    client = client,
                    localStore = localStore,
                    myAccountId = myAccountId,
                    onBack = ::backToTabs,
                    initialVideoId = current.initialVideoId,
                )
                is SocialRoute.Channels -> ChannelsScreen(
                    client = client,
                    localStore = localStore,
                    myAccountId = myAccountId,
                    onBack = ::backToTabs,
                    initialChannelId = current.initialChannelId,
                )
                SocialRoute.Favorites -> FavoritesScreen(
                    localStore = localStore,
                    onBack = ::backToTabs,
                )
                SocialRoute.Tabs -> when (tab) {
                    SocialTab.MESSAGES -> MessagesScreen(
                        client = client,
                        localStore = localStore,
                        onOpenDm = { accountId, name ->
                            route = SocialRoute.Dm(accountId, name)
                        },
                        onOpenChannels = { route = SocialRoute.Channels() },
                        onOpenFavorites = { route = SocialRoute.Favorites },
                        refreshKey = refreshKey,
                        onOpenPost = { postId ->
                            route = SocialRoute.Feed(postId)
                        },
                        onOpenVideo = { videoId ->
                            route = SocialRoute.Videos(videoId)
                        },
                        onOpenChannel = { channelId ->
                            route = SocialRoute.Channels(channelId)
                        },
                    )
                    SocialTab.CONTACTS -> ContactsScreen(
                        client = client,
                        onOpenDm = { accountId, name ->
                            route = SocialRoute.Dm(accountId, name)
                        },
                        refreshKey = refreshKey,
                    )
                    SocialTab.DISCOVER -> DiscoverScreen(
                        onOpenFeed = { route = SocialRoute.Feed() },
                        onOpenVideos = { route = SocialRoute.Videos() },
                        onOpenChannels = { route = SocialRoute.Channels() },
                        onBackHome = onBack,
                    )
                    SocialTab.PROFILE -> ProfileScreen(
                        client = client,
                        localStore = localStore,
                        myAccountId = myAccountId,
                        maskedIdentifier = maskedIdentifier,
                        onOpenChannels = { route = SocialRoute.Channels() },
                        onOpenFavorites = { route = SocialRoute.Favorites },
                        refreshKey = refreshKey,
                    )
                }
            }
        }
        // 微信式底部页签：子页面（聊天/朋友圈/视频…）也保留，
        // 点页签回对应根页；左上角「← 家人」回互通主页，
        // 明示社交与家人是两个界面。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colors.surface)
                .border(1.dp, socialBorderColor())
                .navigationBarsPadding()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(0.8f)
                    .clickable(onClick = onBack)
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("🏠", fontSize = 20.sp)
                Text(
                    text = L10n.t("家人"),
                    fontSize = 11.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                )
            }
            SocialTab.entries.forEach { item ->
                val selected = route == SocialRoute.Tabs && tab == item
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            tab = item
                            route = SocialRoute.Tabs
                            refreshKey += 1
                        }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        Text(item.icon, fontSize = 20.sp)
                        if (item == SocialTab.CONTACTS && friendPending > 0) {
                            Box(
                                modifier = Modifier.align(Alignment.TopEnd)
                                    .size(18.dp).clip(CircleShape)
                                    .background(androidx.compose.ui.graphics.Color.Red),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (friendPending > 99) "99"
                                    else friendPending.toString(),
                                    color = androidx.compose.ui.graphics.Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    Text(
                        text = item.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                        color = if (selected) {
                            AppColors.accentDark
                        } else {
                            MaterialTheme.colors.onSurface.copy(alpha = 0.65f)
                        },
                    )
                    if (selected) {
                        Spacer(Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(width = 18.dp, height = 3.dp)
                                .clip(RoundedCornerShape(50))
                                .background(AppColors.accent),
                        )
                    }
                }
            }
        }
    }
}

/** 发现页签：朋友圈 / 短视频 / 频道三大入口。 */
@Composable
private fun DiscoverScreen(
    onOpenFeed: () -> Unit,
    onOpenVideos: () -> Unit,
    onOpenChannels: () -> Unit,
    onBackHome: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = L10n.t("发现"),
                style = MaterialTheme.typography.h6.copy(
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material.TextButton(onClick = onBackHome) {
                Text(L10n.t("← 回家人"), color = socialAccentTextColor())
            }
        }
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DiscoverEntry(
                icon = "🌸",
                title = L10n.t("朋友圈"),
                subtitle = L10n.t("好友和关注的人的动态，发图文、点赞评论转发"),
                onClick = onOpenFeed,
            )
            DiscoverEntry(
                icon = "🎬",
                title = L10n.t("短视频"),
                subtitle = L10n.t("竖屏上下滑看视频，也能拍一条发出来"),
                onClick = onOpenVideos,
            )
            DiscoverEntry(
                icon = "📣",
                title = L10n.t("频道"),
                subtitle = L10n.t("订阅频道看频道主动态，或创建自己的频道"),
                onClick = onOpenChannels,
            )
            Text(
                text = L10n.t("社交专区和家人互通是两个界面：这里聊天、看动态；") +
                    L10n.t("家人位置、相册、摄像头等在「家人」里，仍须对方同意。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun DiscoverEntry(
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
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(socialSelectedColor())
                .border(1.dp, AppColors.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(icon, fontSize = 24.sp)
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.subtitle1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
        }
        Text(
            text = "›",
            fontSize = 22.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
        )
    }
}
