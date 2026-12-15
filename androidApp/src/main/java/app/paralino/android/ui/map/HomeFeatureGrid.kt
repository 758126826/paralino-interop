package app.paralino.android.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.ui.FeatureIconState
import app.paralino.android.interop.ui.FeatureStateIcon
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.iconPainter
import app.paralino.android.interop.ui.parity.MoreSection
import app.paralino.android.interop.ui.parity.MoreSettingsGridBox
import app.paralino.android.interop.ui.vault.VaultEntryCard
import app.paralino.android.interop.ui.vault.VaultFullScreenDialog
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors

// 功能宫格（4×2 八项）+ 设置项目宫格（4×3 十二项，功能框
// 正下方）：群组页与主页「创建新群组」下方各一份，同一组件
// 同一行为；地图上方不叠放。两框同宽（左右各 20dp）、同
// 白玉洁白毛玻璃圆角框与粉调描边、间隔 12dp，成套协调；
// 设置图标点后直接进入该项独立设置页修改（不切到「更多
// 功能」页往下翻定位），返回回本页原处。
// 点功能先选成员（复用互通面板宿主的成员选择），选完直接
// 发起请求；仍须对方同意，没有静默查看。游客点任一项先弹
// 注册或登录提示，不进路由、不创建账号、不上传信息。
// 摄像头入口默认前置摄像头，后置在互通面板内切换。

private data class HomeGridItem(
    val label: String,
    // null 表示「更多功能」，走功能对照补齐页，不选成员。
    val feature: InteropFeature?,
)

private val homeGridItems = listOf(
    HomeGridItem(label = "位置", feature = InteropFeature.LOCATION),
    HomeGridItem(label = "相册", feature = InteropFeature.ALBUM),
    HomeGridItem(label = "截屏", feature = InteropFeature.SCREEN_CAPTURE),
    HomeGridItem(label = "实时屏幕", feature = InteropFeature.SCREEN_LIVE),
    HomeGridItem(label = "摄像头", feature = InteropFeature.CAMERA_FRONT),
    HomeGridItem(label = "麦克风", feature = InteropFeature.MIC),
    HomeGridItem(label = "应用情况", feature = InteropFeature.APPS_USAGE),
    HomeGridItem(label = "更多功能", feature = null),
)

@Composable
fun HomeFeatureGrid(
    isGuest: Boolean,
    onFeatureClick: (InteropFeature) -> Unit,
    onMoreClick: () -> Unit,
    onSettingsSectionClick: (MoreSection) -> Unit,
    onGuestRegisterLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 游客拦截提示（被点功能名），null 不弹窗。
    var guestBlockedLabel by remember { mutableStateOf<String?>(null) }
    // 保险库入口（功能框与设置宫格之间）：全屏打开，先过应用锁。
    var showVault by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colors.surface)
                .border(
                    width = 1.dp,
                    color = AppColors.accent.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(20.dp),
                )
                .padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "功能",
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (isGuest) {
                        "游客模式 · 点功能先注册/登录"
                    } else {
                        "点功能选成员 · 对方同意后开始"
                    },
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                )
            }
            Spacer(Modifier.height(6.dp))
            homeGridItems.chunked(4).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowItems.forEach { item ->
                        HomeGridCell(
                            item = item,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val feature = item.feature
                                when {
                                    isGuest -> guestBlockedLabel = item.label
                                    feature != null -> onFeatureClick(feature)
                                    else -> onMoreClick()
                                }
                            },
                        )
                    }
                }
            }
        }
        // 保险库明显入口：功能框与设置宫格之间整行卡，存完
        // 录制/截屏/相册不用再去设置里翻；游客先拦截注册/登录。
        VaultEntryCard(
            onClick = {
                if (isGuest) {
                    guestBlockedLabel = "保险库"
                } else {
                    showVault = true
                }
            },
        )
        // 设置项目宫格：功能框正下方，同一组件与「更多功能」
        // 目录页一致；游客与功能项一样先拦截注册/登录。
        MoreSettingsGridBox(
            selectedSection = null,
            onSectionClick = { section ->
                if (isGuest) {
                    guestBlockedLabel = section.label
                } else {
                    onSettingsSectionClick(section)
                }
            },
        )
    }

    if (showVault) {
        VaultFullScreenDialog(onDismiss = { showVault = false })
    }

    guestBlockedLabel?.let { label ->
        AlertDialog(
            onDismissRequest = { guestBlockedLabel = null },
            title = { Text("先注册/登录") },
            text = {
                Text(
                    "游客模式不能使用「$label」。注册或登录后，功能点选" +
                        "一位群组成员就能发起请求（对方同意后才会开始），" +
                        "设置点图标直接进入该项设置页；群组页可以继续浏览，" +
                        "游客浏览不会创建账号，也不会上传任何信息。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestBlockedLabel = null
                        onGuestRegisterLogin()
                    },
                ) { Text("去注册/登录") }
            },
            dismissButton = {
                TextButton(onClick = { guestBlockedLabel = null }) {
                    Text("先看看群组")
                }
            },
        )
    }
}

@Composable
private fun HomeGridCell(
    item: HomeGridItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = item.label }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 图标与设置项目同一套红系（UnifiedRedIcon）：未使用
        // 闲置档（浅粉底深玫红图标，未授权/已授权同色），
        // 使用中加深（深玫红底白图标）+呼吸+角标+下方小字。
        // 宫格未选成员，按任一对方的授权/会话显示；
        // 点图标仍先选成员发起/进入查看。只改图标组件，不动宫格布局。
        val sessionState by InteropSessionManager.state.collectAsState()
        val scopes = when (item.feature) {
            InteropFeature.CAMERA_FRONT -> setOf(
                ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK,
            )
            null -> emptySet()
            else -> setOfNotNull(
                ConsentScope.fromWireName(item.feature.scopeWireName),
            )
        }
        val iconState = when {
            scopes.any { scope ->
                sessionState.outgoing.values.any {
                    it.scope == scope && it.phase == OutgoingPhase.ACTIVE
                } || sessionState.sharing.any { it.scope == scope }
            } -> FeatureIconState.ACTIVE
            scopes.any { scope ->
                sessionState.peerStanding.values.any { scope in it }
            } -> FeatureIconState.AUTHORIZED
            else -> FeatureIconState.NORMAL
        }
        FeatureStateIcon(
            painter = homeGridIconPainter(item),
            state = iconState,
            size = 38.dp,
            iconSize = 21.dp,
            featureTitle = item.label,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = item.label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        // 共享/查看中只在图标下方一行小字，不再横幅占屏。
        val sharingTo = sessionState.sharing.firstOrNull {
            it.scope in scopes
        }
        val viewing = sessionState.outgoing.values.firstOrNull {
            it.scope in scopes && it.phase == OutgoingPhase.ACTIVE
        }
        val caption = when {
            sharingTo != null -> "正在向${sharingTo.peerName}共享"
            viewing != null -> "正在查看${viewing.peerName}"
            else -> null
        }
        if (caption != null) {
            Text(
                text = caption,
                fontSize = 10.sp,
                color = AppColors.accentDark,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun homeGridIconPainter(item: HomeGridItem): Painter {
    val feature = item.feature
    return when (feature) {
        // 宫格里「摄像头」用镜头圆点图标，比面板内前置头像图标更直观。
        InteropFeature.CAMERA_FRONT ->
            CoreAppIcons.CircleWithDot.asPainterResource()
        null -> CoreAppIcons.MoreVert.asPainterResource()
        else -> feature.iconPainter()
    }
}
