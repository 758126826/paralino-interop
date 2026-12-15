package app.paralino.android.ui.map

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.IncomingRequestUi
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.session.OutgoingSessionUi
import app.paralino.android.interop.session.SharingUi
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.core.ui.theme.AppColors
import kotlinx.coroutines.delay

/**
 * 主页/群组页快捷访问（任务5）：常用功能置顶的本机存储 +
 * 当前共享/查看状态入口。全部只存本机、不上服务器、不改
 * 同意口径：置顶只是少点一次，点开仍先选成员、仍须对方
 * 同意或长期授权命中；状态卡只读现有会话状态，全部停止
 * 复用 [InteropSessionManager.stopSession]（与逐项停止同一
 * 路径，重复调用无副作用）。
 */

/** 置顶上限：宫格一行 4 个，置顶行不换行、不挤占原宫格。 */
internal const val MAX_PINNED_FEATURES = 4

/**
 * 常用功能置顶存储：存功能枚举名（顺序即置顶行顺序）。
 * 只认宫格里有的 7 项，旧版本/手改的未知值读时过滤掉，
 * 不让脏数据把置顶行撑坏。
 */
internal class PinnedFeatureStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): List<InteropFeature> {
        val raw = prefs.getString(KEY_PINNED, null) ?: return emptyList()
        return raw.split(",")
            .mapNotNull { name ->
                InteropFeature.entries.firstOrNull { it.name == name }
            }
            .filter { it in PINNABLE_FEATURES }
            .distinct()
            .take(MAX_PINNED_FEATURES)
    }

    fun save(pinned: List<InteropFeature>) {
        prefs.edit()
            .putString(
                KEY_PINNED,
                pinned.take(MAX_PINNED_FEATURES)
                    .joinToString(",") { it.name },
            )
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mylove_home_quick"
        private const val KEY_PINNED = "pinned_features"

        /** 可置顶的宫格功能（与 HomeFeatureGrid 七项一致）。 */
        val PINNABLE_FEATURES: Set<InteropFeature> = setOf(
            InteropFeature.LOCATION,
            InteropFeature.ALBUM,
            InteropFeature.SCREEN_CAPTURE,
            InteropFeature.SCREEN_LIVE,
            InteropFeature.CAMERA_FRONT,
            InteropFeature.MIC,
            InteropFeature.APPS_USAGE,
        )
    }
}

/** 置顶切换结果，界面据此给一句明示，不静默失败。 */
internal enum class PinToggleResult { PINNED, UNPINNED, FULL, NOT_PINNABLE }

internal fun togglePinned(
    current: List<InteropFeature>,
    feature: InteropFeature,
): Pair<List<InteropFeature>, PinToggleResult> = when {
    feature !in PinnedFeatureStore.PINNABLE_FEATURES ->
        current to PinToggleResult.NOT_PINNABLE
    feature in current ->
        current - feature to PinToggleResult.UNPINNED
    current.size >= MAX_PINNED_FEATURES ->
        current to PinToggleResult.FULL
    else -> current + feature to PinToggleResult.PINNED
}

/** 会话范围的中文名（状态卡/明细共用，未知范围不编造）。 */
internal fun quickScopeLabel(scope: ConsentScope): String = when (scope) {
    ConsentScope.LOCATION_SHARE -> "位置"
    ConsentScope.ALBUM_READ -> "相册"
    ConsentScope.SCREEN_CAPTURE -> "截屏"
    ConsentScope.SCREEN_LIVE -> "实时屏幕"
    ConsentScope.CAMERA_FRONT -> "前置摄像头"
    ConsentScope.CAMERA_BACK -> "后置摄像头"
    ConsentScope.MIC_LIVE -> "麦克风"
    ConsentScope.APPS_USAGE -> "应用情况"
    ConsentScope.DEVICE_STATUS -> "设备状态"
    ConsentScope.CLIPBOARD_SHARE -> "剪贴板"
    ConsentScope.FILE_SEND -> "文件"
    ConsentScope.VOICE_MESSAGE -> "语音"
    ConsentScope.VAULT_SAVE -> "保存"
}

private fun elapsedText(startedAtMs: Long, nowMs: Long): String {
    if (startedAtMs <= 0L) return ""
    val minutes = ((nowMs - startedAtMs) / 60_000L).coerceAtLeast(0L)
    return if (minutes < 1L) " · 刚开始" else " · 已 $minutes 分钟"
}

/**
 * 状态卡一份快照（纯逻辑，可单测）：共享/查看/等待/待我确认
 * 四类分开计数。已过期的条目一律不算——会话表已被看门狗摘掉
 * 时界面状态可能还留着旧条目，旧实现照单全收，卡上计数假活、
 * 点「全部停止」对已不存在的会话又是无副作用，看起来像卡死
 * 不刷新。expiresAtMs<=0 表示未带到期信息（旧条目），保留
 * 显示不误杀。待我确认（对方请求等本机同意）只计数明示，
 * 不进「全部停止」：拒绝对方请求必须走同意弹窗，不静默拒绝。
 */
internal data class SharingStatusSnapshot(
    val sharing: List<SharingUi>,
    val viewing: List<OutgoingSessionUi>,
    val waiting: List<OutgoingSessionUi>,
    val incoming: IncomingRequestUi?,
) {
    /** 卡上总项数（含待我确认）。 */
    val total: Int
        get() = sharing.size + viewing.size + waiting.size +
            if (incoming != null) 1 else 0

    /** 「全部停止」能停的项数（不含待我确认）。 */
    val stoppableTotal: Int
        get() = sharing.size + viewing.size + waiting.size

    val summary: String
        get() = if (total == 0) {
            "当前无共享/查看"
        } else {
            buildList {
                if (sharing.isNotEmpty()) add("正在共享 ${sharing.size} 项")
                if (viewing.isNotEmpty()) add("正在查看 ${viewing.size} 项")
                if (waiting.isNotEmpty()) add("等待确认 ${waiting.size} 项")
                if (incoming != null) add("待我确认 1 项")
            }.joinToString(" · ")
        }
}

internal fun sharingStatusSnapshot(
    sessionState: InteropUiState,
    nowMs: Long,
): SharingStatusSnapshot {
    fun notExpired(expiresAtMs: Long): Boolean =
        expiresAtMs <= 0L || expiresAtMs > nowMs
    return SharingStatusSnapshot(
        sharing = sessionState.sharing.filter { notExpired(it.expiresAtMs) },
        viewing = sessionState.outgoing.values.filter {
            it.phase == OutgoingPhase.ACTIVE && notExpired(it.expiresAtMs)
        },
        waiting = sessionState.outgoing.values.filter {
            it.phase == OutgoingPhase.WAITING && notExpired(it.expiresAtMs)
        },
        incoming = sessionState.incoming?.takeIf {
            notExpired(it.expiresAtMs)
        },
    )
}

/**
 * 当前状态入口卡（自订阅版）：给没有现成会话状态的页面
 * （如真实群组页 OwnGroupsScreen）直接挂。阶段51 只把卡
 * 挂在功能宫格里，而宫格只在主页无群组空状态与群组选择
 * 弹层里出现；已有群组的用户日常走的群组页根本没有这张
 * 卡，界面等于打不开。订阅带生命周期：切后台停收、回前台
 * 立即拿到最新一份，不显示旧计数。
 */
@Composable
internal fun SharingStatusCard(modifier: Modifier = Modifier) {
    val sessionState by InteropSessionManager.state
        .collectAsStateWithLifecycle()
    SharingStatusCard(sessionState = sessionState, modifier = modifier)
}

/**
 * 当前状态入口卡：整行可点，打开明细（谁在共享/查看/等待
 * 什么、已多久），明细里可一键全部停止（二次确认）。
 * 无会话时也保留入口并明示「当前无共享/查看」，让用户
 * 需要时找得到、不用猜现在有没有人在看。游客不挂本卡
 * （由调用方决定），游客没有会话、点了只会误导。
 */
@Composable
internal fun SharingStatusCard(
    sessionState: InteropUiState,
    modifier: Modifier = Modifier,
) {
    // 弹窗开关用 rememberSaveable：本卡在群组选择弹层的
    // LazyColumn 条目里，条目被回收/弹层重组/旋转时普通
    // remember 会丢，点开的明细会自己消失像点击无反应；
    // saveable 随条目键保存，回来仍是打开状态。
    var showDetail by rememberSaveable { mutableStateOf(false) }
    var confirmStopAll by rememberSaveable { mutableStateOf(false) }

    // 时钟每 15 秒走一格：计数滤过期、明细时长都靠它刷新。
    // 旧实现只在会话状态变化时重组，状态不变时时长定格、
    // 已过期条目一直挂着，看起来像数据不刷新。
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val snapshot = sharingStatusSnapshot(sessionState, nowMs)
    // 会话在二次确认打开期间已全部结束/过期：自动收起确认框，
    // 不留一个 saveable 的 true 在下次有会话时自己弹出来。
    LaunchedEffect(snapshot.stoppableTotal) {
        if (snapshot.stoppableTotal == 0) confirmStopAll = false
    }
    val sharing = snapshot.sharing
    val viewing = snapshot.viewing
    val waiting = snapshot.waiting
    val incoming = snapshot.incoming
    val total = snapshot.total
    val summary = snapshot.summary

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = if (total > 0) {
                    AppColors.accentDark.copy(alpha = 0.65f)
                } else {
                    AppColors.accent.copy(alpha = 0.35f)
                },
                shape = RoundedCornerShape(16.dp),
            )
            // 无障碍合并成一个可点节点：旧写法 semantics 与
            // clickable 是两个节点，读屏/无障碍点击落到无
            // 动作的描述节点上就是点击无反应。
            .semantics(mergeDescendants = true) {
                contentDescription = "当前状态，$summary，点开查看明细"
            }
            .clickable(role = Role.Button) {
                nowMs = System.currentTimeMillis()
                showDetail = true
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "当前状态",
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Text(
                text = summary,
                fontSize = 13.sp,
                fontWeight = if (total > 0) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Normal
                },
                color = if (total > 0) {
                    AppColors.accentDark
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.68f)
                },
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = "查看 ›",
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = AppColors.accentDark,
        )
    }

    if (showDetail) {
        AlertDialog(
            onDismissRequest = { showDetail = false },
            title = { Text("当前状态") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (total == 0) {
                        Text(
                            "现在没有正在共享、查看、等待确认或待你确认的功能。" +
                                "点功能选一位成员，对方同意后这里会显示。",
                        )
                    } else {
                        sharing.forEach { item ->
                            Text(
                                "正在向${item.peerName}共享" +
                                    quickScopeLabel(item.scope) +
                                    elapsedText(item.startedAtMs, nowMs),
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        viewing.forEach { item ->
                            Text(
                                "正在查看${item.peerName}的" +
                                    quickScopeLabel(item.scope) +
                                    elapsedText(item.startedAtMs, nowMs),
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        waiting.forEach { item ->
                            Text(
                                "等待${item.peerName}确认" +
                                    quickScopeLabel(item.scope) +
                                    elapsedText(item.startedAtMs, nowMs),
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        incoming?.let { item ->
                            Text(
                                "${item.peerName}请求查看你的" +
                                    quickScopeLabel(item.scope) +
                                    "，待你确认（在同意弹窗里处理，" +
                                    "全部停止不含这一项）",
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            },
            confirmButton = {
                if (snapshot.stoppableTotal > 0) {
                    TextButton(onClick = { confirmStopAll = true }) {
                        Text("全部停止")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDetail = false }) {
                    Text("知道了")
                }
            },
        )
    }

    if (confirmStopAll) {
        AlertDialog(
            onDismissRequest = { confirmStopAll = false },
            title = { Text("全部停止？") },
            text = {
                Text(
                    "将停止全部 ${snapshot.stoppableTotal} 项共享/查看/等待，" +
                        "对方会收到已停止。之后要再看，重新点功能申请即可。" +
                        if (incoming != null) {
                            "待你确认的请求不在全部停止内。"
                        } else {
                            ""
                        },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        // 与逐项停止同一路径：共享/查看/等待逐条停，
                        // 重复调用无副作用；停完状态卡自动归零。
                        sharing.forEach {
                            InteropSessionManager.stopSession(
                                it.peerDeviceId, it.scope,
                            )
                        }
                        (viewing + waiting).forEach {
                            InteropSessionManager.stopSession(
                                it.peerDeviceId, it.scope,
                            )
                        }
                        confirmStopAll = false
                        showDetail = false
                    },
                ) { Text("全部停止") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStopAll = false }) {
                    Text("先不停止")
                }
            },
        )
    }
}
