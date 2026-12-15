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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.InteropUiState
import app.paralino.android.interop.session.OutgoingPhase
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.core.ui.theme.AppColors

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
    var showDetail by remember { mutableStateOf(false) }
    var confirmStopAll by remember { mutableStateOf(false) }

    val viewing = sessionState.outgoing.values
        .filter { it.phase == OutgoingPhase.ACTIVE }
    val waiting = sessionState.outgoing.values
        .filter { it.phase == OutgoingPhase.WAITING }
    val sharing = sessionState.sharing
    val total = sharing.size + viewing.size + waiting.size

    val summary = if (total == 0) {
        "当前无共享/查看"
    } else {
        buildList {
            if (sharing.isNotEmpty()) add("正在共享 ${sharing.size} 项")
            if (viewing.isNotEmpty()) add("正在查看 ${viewing.size} 项")
            if (waiting.isNotEmpty()) add("等待确认 ${waiting.size} 项")
        }.joinToString(" · ")
    }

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
            .clickable { showDetail = true }
            .semantics { contentDescription = "当前状态，$summary，点开查看明细" }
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
        val nowMs = System.currentTimeMillis()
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
                            "现在没有正在共享、查看或等待确认的功能。" +
                                "点上方功能选一位成员，对方同意后这里会显示。",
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
                    }
                }
            },
            confirmButton = {
                if (total > 0) {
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
                    "将停止全部 $total 项共享/查看/等待，对方会收到" +
                        "已停止。之后要再看，重新点功能申请即可。",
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
