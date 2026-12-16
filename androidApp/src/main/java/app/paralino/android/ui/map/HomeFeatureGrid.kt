package app.paralino.android.ui.map

import app.paralino.android.utils.L10n

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.session.SharingUi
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
// 发起请求；仍须对方同意，没有静默查看。例外（阶段61）：
// 本机正向任一对方共享该功能时，图标下明示「点击关闭
// 共享」，点击直接停止该功能全部本机共享会话（摄像头含
// 前后置），不进选成员；只是查看对方时不误停，保留原
// 行为（点开选成员）。置顶行与宫格同一点击逻辑。游客点
// 任一项先弹注册或登录提示，不进路由、不创建账号、不上传信息。
// 摄像头入口默认前置摄像头，后置在互通面板内切换。
// 任务5 快捷访问：长按功能置顶常用（最多 4 个、本机存储，
// 置顶行在功能框顶部，点开仍先选成员、仍须对方同意）；
// 功能框下方「对方当前状态」卡看对方海拔/移动/行为推测/
// 品牌标识与正在共享/查看/等待什么并可
// 一键全部停止（游客不挂）。会话状态在父级只订阅一次
// 再下传各格，不再每格各订阅一份。

private data class HomeGridItem(
    val label: String,
    // null 表示「更多功能」，走功能对照补齐页，不选成员。
    val feature: InteropFeature?,
)

private val homeGridItems = listOf(
    HomeGridItem(label = L10n.t("位置"), feature = InteropFeature.LOCATION),
    HomeGridItem(label = L10n.t("相册"), feature = InteropFeature.ALBUM),
    HomeGridItem(label = L10n.t("截屏"), feature = InteropFeature.SCREEN_CAPTURE),
    HomeGridItem(label = L10n.t("实时屏幕"), feature = InteropFeature.SCREEN_LIVE),
    HomeGridItem(label = L10n.t("摄像头"), feature = InteropFeature.CAMERA_FRONT),
    HomeGridItem(label = L10n.t("麦克风"), feature = InteropFeature.MIC),
    HomeGridItem(label = L10n.t("应用情况"), feature = InteropFeature.APPS_USAGE),
    HomeGridItem(label = L10n.t("更多功能"), feature = null),
)

/**
 * 宫格功能对应的共享范围：摄像头一格含前置+后置（任一
 * 在共享都算摄像头共享中、点击一并关闭），「更多功能」
 * 无范围，其余一格一范围。
 */
internal fun homeGridScopes(feature: InteropFeature?): Set<ConsentScope> =
    when (feature) {
        InteropFeature.CAMERA_FRONT -> setOf(
            ConsentScope.CAMERA_FRONT, ConsentScope.CAMERA_BACK,
        )
        null -> emptySet()
        else -> setOfNotNull(
            ConsentScope.fromWireName(feature.scopeWireName),
        )
    }

/**
 * 点击该功能时要直接停止的本机共享会话（阶段61）：只认
 * 本机正向对方共享的条目（[InteropUiState.sharing]），
 * 查看对方的 outgoing 会话永不进此名单，点击不会误停
 * 查看；已过期条目不算正在共享（与当前状态卡
 * sharingStatusSnapshot 同口径：expiresAtMs<=0 为无到期
 * 信息保留），免得假活条目挡住选成员又停不掉。名单非空
 * 时点击直接逐条 stopSession，不进选成员；为空保留原
 * 行为（选成员发起/查看）。
 */
internal fun homeGridSharingToStop(
    sharing: List<SharingUi>,
    feature: InteropFeature?,
    nowMs: Long,
): List<SharingUi> {
    val scopes = homeGridScopes(feature)
    if (scopes.isEmpty()) return emptyList()
    return sharing.filter {
        it.scope in scopes &&
            (it.expiresAtMs <= 0L || it.expiresAtMs > nowMs)
    }
}

/** 图标下共享小字：多人按对方人数明示，点击关闭的是全部。 */
internal fun homeGridSharingCaption(sharing: List<SharingUi>): String? {
    val first = sharing.firstOrNull() ?: return null
    val peerCount = sharing.map { it.peerDeviceId }.distinct().size
    return if (peerCount > 1) {
        L10n.tp(L10n.t("正在向"), (first.peerName), L10n.t("等"), (peerCount), L10n.t("人共享"))
    } else {
        L10n.tp(L10n.t("正在向"), (first.peerName), L10n.t("共享"))
    }
}

@Composable
fun HomeFeatureGrid(
    isGuest: Boolean,
    onFeatureClick: (InteropFeature) -> Unit,
    onPeerStatusClick: () -> Unit,
    onMoreClick: () -> Unit,
    onSettingsSectionClick: (MoreSection) -> Unit,
    onGuestRegisterLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 游客拦截提示（被点功能名），null 不弹窗。
    var guestBlockedLabel by remember { mutableStateOf<String?>(null) }
    // 保险库入口（功能框与设置宫格之间）：全屏打开，先过应用锁。
    var showVault by remember { mutableStateOf(false) }
    // 会话状态父级订阅一次，宫格各格与状态卡共用（原每格
    // 各订阅一份，状态变化时八格重复订阅）。带生命周期：
    // 本宫格在群组选择弹层里常驻组合、弹层关着也在树上，
    // 普通 collectAsState 会在后台一直收；带生命周期切后台
    // 停收、回前台立即同步最新一份，状态卡计数不留旧值。
    val sessionState by InteropSessionManager.state
        .collectAsStateWithLifecycle()
    // 常用功能置顶：本机存储，长按切换；提示一句明示结果。
    val context = LocalContext.current
    val pinStore = remember(context) { PinnedFeatureStore(context) }
    var pinnedFeatures by remember(pinStore) {
        mutableStateOf(pinStore.load())
    }
    var pinNotice by remember { mutableStateOf<String?>(null) }
    fun onFeatureLongClick(item: HomeGridItem) {
        val feature = item.feature
        when {
            isGuest -> guestBlockedLabel = item.label
            feature == null -> pinNotice =
                L10n.t("「更多功能」不能置顶，长按位置/相册等功能可置顶常用。")
            else -> {
                val (next, result) = togglePinned(pinnedFeatures, feature)
                pinnedFeatures = next
                pinStore.save(next)
                pinNotice = when (result) {
                    PinToggleResult.PINNED ->
                        L10n.tp(L10n.t("已置顶「"), (item.label), L10n.t("」，在功能框顶部点开就能选成员；")) +
                            L10n.t("再长按一次取消置顶。")
                    PinToggleResult.UNPINNED -> L10n.tp(L10n.t("已取消置顶「"), (item.label), "」。")
                    PinToggleResult.FULL ->
                        L10n.tp(L10n.t("常用已置顶 "), (MAX_PINNED_FEATURES), L10n.t(" 个，先长按取消一个再置顶。"))
                    PinToggleResult.NOT_PINNABLE ->
                        L10n.tp("「", (item.label), L10n.t("」不能置顶。"))
                }
            }
        }
    }
    fun onGridItemClick(item: HomeGridItem) {
        val feature = item.feature
        // 阶段61：本机正共享该功能（任一对方、摄像头含前后
        // 置）时点击直接关闭全部本机共享，不进选成员；只是
        // 查看对方时名单为空，保留原行为点开选成员，不误停。
        val sharingToStop = if (isGuest) {
            emptyList()
        } else {
            homeGridSharingToStop(
                sessionState.sharing, feature, System.currentTimeMillis(),
            )
        }
        when {
            isGuest -> guestBlockedLabel = item.label
            sharingToStop.isNotEmpty() -> sharingToStop.forEach {
                InteropSessionManager.stopSession(it.peerDeviceId, it.scope)
            }
            feature != null -> onFeatureClick(feature)
            else -> onMoreClick()
        }
    }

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
                .padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = L10n.t("功能"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (isGuest) {
                        L10n.t("游客模式 · 点功能先注册/登录")
                    } else {
                        L10n.t("点功能选成员 · 长按置顶常用")
                    },
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                )
            }
            // 常用置顶行：有置顶才显示，不占原宫格位置；
            // 点开与下方同功能完全一致（先选成员、对方同意），
            // 长按取消置顶。游客无置顶（长按已被拦截）。
            val pinnedItems = pinnedFeatures.mapNotNull { feature ->
                homeGridItems.firstOrNull { it.feature == feature }
            }
            if (!isGuest && pinnedItems.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = L10n.t("常用置顶 · 长按取消"),
                    style = MaterialTheme.typography.caption.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = AppColors.accentDark,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pinnedItems.forEach { item ->
                        HomeGridCell(
                            item = item,
                            sessionState = sessionState,
                            isGuest = isGuest,
                            modifier = Modifier.weight(1f),
                            onClick = { onGridItemClick(item) },
                            onLongClick = { onFeatureLongClick(item) },
                        )
                    }
                    repeat(MAX_PINNED_FEATURES - pinnedItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            homeGridItems.chunked(4).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { item ->
                        HomeGridCell(
                            item = item,
                            sessionState = sessionState,
                            isGuest = isGuest,
                            modifier = Modifier.weight(1f),
                            onClick = { onGridItemClick(item) },
                            onLongClick = { onFeatureLongClick(item) },
                        )
                    }
                }
            }
        }
        // 对方当前状态入口：已授权对方的海拔/移动/行为推测/
        // 品牌标识与共享/查看/等待一目了然，点开明细可一键
        // 全部停止；无授权不显示推测，游客无会话不挂，避免误导。
        if (!isGuest) {
            SharingStatusCard(
                sessionState = sessionState,
                onSelectMember = onPeerStatusClick,
            )
        }
        // 保险库明显入口：功能框与设置宫格之间整行卡，存完
        // 录制/截屏/相册不用再去设置里翻；游客先拦截注册/登录。
        VaultEntryCard(
            onClick = {
                if (isGuest) {
                    guestBlockedLabel = L10n.t("保险库")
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

    pinNotice?.let { text ->
        AlertDialog(
            onDismissRequest = { pinNotice = null },
            title = { Text(L10n.t("常用置顶")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { pinNotice = null }) { Text(L10n.t("知道了")) }
            },
        )
    }

    guestBlockedLabel?.let { label ->
        AlertDialog(
            onDismissRequest = { guestBlockedLabel = null },
            title = { Text(L10n.t("先注册/登录")) },
            text = {
                Text(
                    L10n.tp(L10n.t("游客模式不能使用「"), (label), L10n.t("」。注册或登录后，功能点选")) +
                        L10n.t("一位群组成员就能发起请求（对方同意后才会开始），") +
                        L10n.t("设置点图标直接进入该项设置页；群组页可以继续浏览，") +
                        L10n.t("游客浏览不会创建账号，也不会上传任何信息。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestBlockedLabel = null
                        onGuestRegisterLogin()
                    },
                ) { Text(L10n.t("去注册/登录")) }
            },
            dismissButton = {
                TextButton(onClick = { guestBlockedLabel = null }) {
                    Text(L10n.t("先看看群组"))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeGridCell(
    item: HomeGridItem,
    sessionState: InteropUiState,
    isGuest: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 图标与设置项目同一套红系（UnifiedRedIcon）：未使用
    // 闲置档（浅粉底深玫红图标，未授权/已授权同色），
    // 使用中加深（深玫红底白图标）+呼吸+角标+下方小字。
    // 宫格未选成员，按任一对方的授权/会话显示。阶段61：
    // 本机正共享该功能时图标下明示「点击关闭共享」，点击
    // 直接停全部本机共享（见 onGridItemClick）；只是查看
    // 对方时保留原行为点开选成员，不误停查看。
    val scopes = homeGridScopes(item.feature)
    // 游客点击走注册/登录拦截，永不显示关闭共享 affordance。
    val sharingNow = if (isGuest) {
        emptyList()
    } else {
        homeGridSharingToStop(
            sessionState.sharing, item.feature, System.currentTimeMillis(),
        )
    }
    val sharingCaption = homeGridSharingCaption(sharingNow)
    val viewing = sessionState.outgoing.values.firstOrNull {
        it.scope in scopes && it.phase == OutgoingPhase.ACTIVE
    }
    val iconState = when {
        sharingNow.isNotEmpty() || viewing != null ->
            FeatureIconState.ACTIVE
        scopes.any { scope ->
            sessionState.peerStanding.values.any { scope in it }
        } -> FeatureIconState.AUTHORIZED
        else -> FeatureIconState.NORMAL
    }
    // 无障碍文案与可见小字/点击结果同步：共享中明示点击
    // 关闭共享（同时在查看对方时注明查看不受影响），查看
    // 中只说正在查看、点击选成员，绝不说关闭共享。
    val cellDescription = when {
        sharingCaption != null -> buildString {
            append(L10n.tp((item.label), "，", (sharingCaption), L10n.t("，点击关闭共享")))
            if (viewing != null) {
                append(L10n.tp(L10n.t("；正在查看"), (viewing.peerName), L10n.t("不受影响")))
            }
            append(L10n.t("，长按置顶或取消置顶"))
        }
        viewing != null ->
            L10n.tp((item.label), L10n.t("，正在查看"), (viewing.peerName), "，") +
                L10n.t("点击选成员，长按置顶或取消置顶")
        else -> L10n.tp((item.label), L10n.t("，长按置顶或取消置顶"))
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = if (sharingNow.isNotEmpty()) {
                    L10n.t("关闭共享")
                } else {
                    null
                },
                onLongClickLabel = L10n.t("置顶或取消置顶"),
            )
            .semantics { contentDescription = cellDescription }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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
        // 共享/查看中只在图标下方小字，不再横幅占屏；共享
        // 中多一行明示「点击关闭共享」，与点击直停一致。
        if (sharingCaption != null) {
            Text(
                text = sharingCaption,
                fontSize = 10.sp,
                color = AppColors.accentDark,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
            Text(
                text = L10n.t("点击关闭共享"),
                fontSize = 10.sp,
                color = AppColors.accentDark,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        } else if (viewing != null) {
            Text(
                text = L10n.tp(L10n.t("正在查看"), (viewing.peerName)),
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
