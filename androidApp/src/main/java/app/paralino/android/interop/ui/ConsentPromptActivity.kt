package app.paralino.android.interop.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.core.ui.theme.AppTheme
import kotlinx.coroutines.delay

/**
 * 首次授权专用同意页（阶段52）：应用在后台/锁屏/息屏时，
 * 互通请求通知的 fullScreenIntent 与点通知都拉起本页，
 * 直接把同意/拒绝弹窗送到主人眼前，避免因应用在后台错过。
 *
 * 合规边界（不绕过任何系统规则）：
 * - 拉起靠系统全屏意图通知：锁屏/息屏由系统拉起本页；
 *   解锁正在用其他软件时系统自动改顶部横幅，点横幅进本页，
 *   不申请悬浮窗、不强行盖住其他软件。
 * - Android 14+ 全屏意图须主人在系统设置手动授予，未授予
 *   时降级横幅（通知设置页有引导入口），代码不能代开。
 * - 本页只展示同意弹窗（复用 [InteropSessionHost] 的同意/
 *   系统授权承接），不展示主界面内容：锁屏时 showWhenLocked
 *   只露同意框，处理完即 finish 回锁屏，不借同意页绕过
 *   锁屏进主软件。同意本身仍须主人亲手点，拉起不等于同意，
 *   超时未处理按拒绝照常。
 * - exported=false：只有本应用通知 PendingIntent 能拉起，
 *   外部软件发不进来。
 */
class ConsentPromptActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 锁屏/息屏被全屏意图拉起时亮屏并显示在锁屏之上
        // （minSdk 29，API 27+ 的 setShowWhenLocked/
        // setTurnScreenOn 可直接用）。只对本页生效，
        // 主界面不带此属性，处理完 finish 回锁屏。
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            AppTheme {
                ConsentPromptContent(onClose = { finish() })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    companion object {
        // 与 CategoryNotifiers.EXTRA_COMMAND_ID 同值：
        // 通知意图带 commandId 进来，本页暂不按 ID 过滤
        // （同意框以管理器当前 incoming 为准，排队逐个弹）。
        const val EXTRA_COMMAND_ID =
            "app.paralino.android.interop.notification.COMMAND_ID"
    }
}

@Composable
private fun ConsentPromptContent(onClose: () -> Unit) {
    val state by InteropSessionManager.state.collectAsState()
    val pendingAction by
        InteropSessionManager.pendingSystemAction.collectAsState()
    var seenIncoming by remember { mutableStateOf(false) }
    var waitedTooLong by remember { mutableStateOf(false) }

    // 处理完自动关页：同意/拒绝/超时后 incoming 清空，等系统
    // 授权动作（截屏/屏幕系统确认、权限弹窗）与结果提示也
    // 处理完再 finish；宽限 2.5 秒防同意后系统动作异步到达
    // 前误关（误关会丢 MediaProjection 系统弹窗）。
    LaunchedEffect(state.incoming?.commandId, pendingAction, state.notice) {
        if (state.incoming != null) {
            seenIncoming = true
            return@LaunchedEffect
        }
        if (seenIncoming && pendingAction == null && state.notice == null) {
            delay(2_500)
            onClose()
        }
    }
    // 冷启动点通知进来：管理器要先拉命令，incoming 可能晚到；
    // 等满 10 秒仍没有待确认请求（已处理/已过期/旧通知），
    // 明示并可手动关闭，不留空白页挂着。
    LaunchedEffect(Unit) {
        delay(10_000)
        waitedTooLong = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFFAF7F2)),
        contentAlignment = Alignment.Center,
    ) {
        if (state.incoming == null && pendingAction == null) {
            Column(
                modifier = Modifier.padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (waitedTooLong && !seenIncoming) {
                        "没有待确认的互通请求\n" +
                            "（可能已处理或已过期，不处理按拒绝）"
                    } else {
                        "互通请求 · 正在打开确认…"
                    },
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                )
                if (waitedTooLong && !seenIncoming) {
                    Spacer(modifier = Modifier.height(16.dp))
                    TextButton(onClick = onClose) { Text("关闭") }
                }
            }
        }
        // 同意弹窗 + 系统授权承接与主界面同一套宿主；
        // loggedIn=true：能收到请求必已登录，游客不拉命令
        // 也不会有通知拉起本页。
        InteropSessionHost(loggedIn = true)
    }
}
