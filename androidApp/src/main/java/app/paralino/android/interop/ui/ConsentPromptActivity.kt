package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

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
 * 后台唤起专用页（阶段52 首次同意 + 常设授权后台唤起）：
 * 应用在后台/锁屏/息屏时，互通请求通知与「请打开应用
 * 开始共享」通知的 fullScreenIntent 与点通知都拉起本页，
 * 直接把同意/拒绝弹窗或系统确认承接送到主人眼前，
 * 避免因应用在后台错过。常设授权免弹后摄像头/麦克风/
 * 屏幕/截屏仍须应用在前台才能开始（系统规则），主人
 * 打开本页后挂起会话自动继续，系统弹窗在此承接。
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

    override fun onResume() {
        super.onResume()
        // 补跑挂起会话自动继续：冷启动/锁屏拉起时 ON_START
        // 观察者时序可能错过，回到前台明确再触发一次。
        InteropSessionManager.onForegroundHostVisible()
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
    var seenAny by remember { mutableStateOf(false) }
    var waitedTooLong by remember { mutableStateOf(false) }

    // 正在处理：待确认请求 / 同意在途 / 系统确认待承接 /
    // 已同意共享中。任一存在都不自动关页——旧实现只看
    // incoming，同意后授权投递稍慢就关页回后台，随后
    // 摄像头/屏幕又挂起等再次打开，主人像被晾着。
    val busy = state.incoming != null || pendingAction != null ||
        state.consentProcessing || state.sharing.isNotEmpty()

    // 处理完自动关页：全部清空且无结果提示后宽限 2.5 秒
    // 再 finish，防系统动作异步到达前误关（误关会丢
    // MediaProjection 系统弹窗）。
    LaunchedEffect(busy, state.notice) {
        if (busy) {
            seenAny = true
            return@LaunchedEffect
        }
        if (seenAny && state.notice == null) {
            delay(2_500)
            onClose()
        }
    }
    // 冷启动点通知进来：管理器要先拉命令，请求/挂起会话
    // 可能晚到；等满 10 秒仍什么都没有（已处理/已过期/
    // 旧通知），明示并可手动关闭，不留空白页挂着。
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
        if (state.incoming == null) {
            Column(
                modifier = Modifier.padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = when {
                        pendingAction != null ->
                            L10n.t("请在系统弹窗中点允许\n") +
                                L10n.t("点允许后自动开始，不用重新请求")
                        state.consentProcessing ->
                            L10n.t("已同意，正在开始…\n") +
                                L10n.t("请保持本页打开，系统弹窗出现时点允许")
                        state.sharing.isNotEmpty() ->
                            L10n.t("共享处理中/已开始\n") +
                                L10n.t("可关闭本页，关闭不停止已开始的共享；") +
                                L10n.t("共享状态在通知栏和应用内常驻条明示")
                        waitedTooLong && !seenAny ->
                            L10n.t("没有待确认的互通请求\n") +
                                L10n.t("（可能已处理，或对方暂未同意、请求已过期）")
                        else -> L10n.t("互通请求 · 正在打开确认…")
                    },
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                )
                if (state.sharing.isNotEmpty() ||
                    (waitedTooLong && !seenAny)
                ) {
                    Spacer(modifier = Modifier.height(16.dp))
                    TextButton(onClick = onClose) { Text(L10n.t("关闭")) }
                }
            }
        }
        // 同意弹窗 + 系统授权承接与主界面同一套宿主；
        // loggedIn=true：能收到请求必已登录，游客不拉命令
        // 也不会有通知拉起本页。
        InteropSessionHost(loggedIn = true)
    }
}
