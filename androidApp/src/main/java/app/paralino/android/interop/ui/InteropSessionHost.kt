package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.Manifest
import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.AlertDialog
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.paralino.android.interop.crash.CrashLog
import app.paralino.android.interop.extras.ClipboardGuard
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.PendingSystemAction
import app.paralino.android.interop.call.isCall
import app.paralino.android.interop.session.SystemAction
import app.paralino.android.interop.ui.call.CallOverlay
import app.paralino.android.interop.ui.vault.VaultFullScreenDialog
import app.paralino.android.interop.ui.vault.vaultSavedLocationText
import app.paralino.android.interop.ui.vault.vaultSavedTypeOfNotice
import app.paralino.android.interop.vault.VaultItemType
import kotlinx.coroutines.delay

/**
 * 互通全局宿主：挂在 App 根部（已登录时），覆盖主壳/面板/任意前台界面。
 *
 * 职责：
 * - 启动 [InteropSessionManager] 轮询：对方发起请求后，本机任意界面
 *   弹出同意/拒绝（功能、时长、是否保存），长期授权命中时管理器
 *   免弹直接进入系统授权；
 * - 承接系统动作：MediaProjection 系统弹窗（截屏/屏幕）、相机/麦克风/
 *   相册/定位运行时权限——系统授权不能绕过，结果回交管理器；
 * - 共享中常驻小指示：图标 ACTIVE 色 + 下方小字「正在向xxx共享」，
 *   点指示停止；任一侧进后台满 6 分钟自动关闭共享（管理器），超时须重新申请；
 * - 结果提示：拒绝/过期/失败/已同意等如实弹窗，不静默。
 *
 * 游客/未登录不启动（[loggedIn]=false 时管理器停用，不拉命令）。
 */
@Composable
fun InteropSessionHost(loggedIn: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(context, loggedIn) {
        InteropSessionManager.start(context.applicationContext, loggedIn)
        // 轨迹自动记录接线（子任务E）：只订阅共享状态，位置共享
        // 开启才记、常驻通知明示；不改同意/会话逻辑。游客不启动。
        if (loggedIn) {
            app.paralino.android.interop.borrowed.TrackRecorder
                .start(context.applicationContext)
            // 未结束的 SOS（进程被杀后重开）恢复实时轨迹记录与同步；
            // 待结束确认的只补传收尾，不再开记录。游客不启动。
            app.paralino.android.interop.borrowed.SosTrackController
                .resumeIfActive(context.applicationContext)
            // 成员围栏监测：已登录才启动（幂等），前台进程内
            // 每 60 秒巡检成员围栏、订阅对方位置判定进出；
            // 登出停掉，不再发起位置请求。游客不启动。
            app.paralino.android.interop.borrowed.FenceWatchMonitor
                .start(context.applicationContext)
        } else {
            app.paralino.android.interop.borrowed.FenceWatchMonitor.stop()
        }
    }
    // 崩溃日志：主界面不放常驻按钮（易误触，Young 2026-12-20），
    // 入口在设置→外观与更多；仅上次闪退未确认时启动自动弹窗一次。
    var showCrashLog by remember {
        mutableStateOf(CrashLog.pendingCrashText(context) != null)
    }
    if (showCrashLog) {
        val pending = remember { CrashLog.pendingCrashText(context) }
        val logText = remember {
            if (pending != null) {
                pending + L10n.t("\n\n---- 完整日志 ----\n") + CrashLog.readLog(context)
            } else {
                CrashLog.readLog(context)
            }
        }
        AlertDialog(
            onDismissRequest = {
                CrashLog.acknowledge(context)
                showCrashLog = false
            },
            title = { Text(if (pending != null) L10n.t("上次闪退记录") else L10n.t("崩溃日志")) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = logText,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    CrashLog.acknowledge(context)
                    showCrashLog = false
                }) { Text(L10n.t("知道了")) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        // 带标签+敏感标记写入：系统剪贴板里能认出这是
                        // 崩溃日志（不是普通复制内容），预览打码显示。
                        ClipboardGuard.writeClipboardText(
                            context, logText, label = L10n.t("My Love 崩溃日志"),
                        )
                    }) { Text(L10n.t("复制")) }
                    TextButton(onClick = {
                        CrashLog.clear(context)
                        showCrashLog = false
                    }) { Text(L10n.t("清除")) }
                }
            },
        )
    }

    // 好友申请明显提醒：15 秒轮询，红点计数 + 新申请弹窗 + 系统通知。
    var friendAlert by remember {
        mutableStateOf<app.paralino.android.interop.friend.FriendRequestItem?>(null)
    }
    LaunchedEffect(loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        val seen = mutableSetOf<String>()
        var first = true
        while (true) {
            val result = runCatching {
                app.paralino.android.interop.ServerConfig
                    .friendClient(context.applicationContext).list()
            }.getOrNull()
            if (result is app.paralino.android.interop.friend.FriendResult.Success) {
                val incoming = result.data.incomingRequests
                app.paralino.android.interop.friend.FriendRequestBadge
                    .pendingCount.value = incoming.size
                val fresh = incoming.filter { it.requestId !in seen }
                seen += incoming.map { it.requestId }
                if (!first && fresh.isNotEmpty()) {
                    friendAlert = fresh.first()
                    notifyFriendRequest(context, fresh.first())
                } else if (first && incoming.isNotEmpty()) {
                    friendAlert = incoming.first()
                }
                first = false
            }
            delay(15_000)
        }
    }
    friendAlert?.let { request ->
        AlertDialog(
            onDismissRequest = { friendAlert = null },
            title = { Text(L10n.t("🔴 新的好友申请")) },
            text = {
                Text(
                    L10n.tp(
                        request.peer.displayTitle,
                        L10n.t(" 想加你为好友"),
                    ) + (request.note?.takeIf { it.isNotBlank() }
                        ?.let { "\n「$it」" } ?: "") +
                        L10n.t("\n到通讯录「新的朋友」里同意或拒绝。"),
                )
            },
            confirmButton = {
                TextButton(onClick = { friendAlert = null }) {
                    Text(L10n.t("知道了"))
                }
            },
        )
    }

    if (!loggedIn) return

    val state by InteropSessionManager.state.collectAsState()
    val pendingAction by InteropSessionManager.pendingSystemAction.collectAsState()

    // 阶段46-B：切后台不再立即停查看。前台不改变共享状态；
    // 任一侧应用进入后台满 6 分钟，由管理器统一自动关闭
    // 双侧互通实时共享/查看会话并通知双方（6 分钟内回前台
    // 取消计时，回前台不自动恢复）。见管理器
    // installAppLifecycleObserver。屏幕共享切到其他软件
    // 展示也算进入后台，满 6 分钟同样自动关闭，属防忘记
    // 关闭的既定口径；6 分钟内切回本应用可续上计时清零，
    // 超时关闭后不自动恢复，必须重新申请。

    // ---- 系统弹窗 / 权限 launcher（Activity 创建期注册，收到请求后拉起）----
    var projectionSessionKey by remember { mutableStateOf<String?>(null) }
    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val key = projectionSessionKey
        projectionSessionKey = null
        if (key != null) {
            InteropSessionManager.onProjectionResult(
                sessionKey = key,
                resultCode = result.resultCode,
                data = if (result.resultCode == Activity.RESULT_OK) {
                    result.data
                } else {
                    null
                },
            )
        }
    }
    var permissionSessionKey by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val key = permissionSessionKey
        permissionSessionKey = null
        if (key != null) {
            InteropSessionManager.onPermissionResult(
                sessionKey = key,
                granted = grants.values.any { it },
            )
        }
    }

    // 本宿主是否在前台（STARTED）：主界面与唤起页各有一份
    // 宿主，后台那份的组合仍活着。旧实现两份都拉系统弹窗，
    // 后台那份拉起失败/被取消后按主人拒绝停会话。现只有
    // 前台宿主认领（管理器原子认领，只一个成功）才拉起；
    // 回到前台时补跑挂起会话自动继续。
    var hostStarted by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        hostStarted = true
        InteropSessionManager.onForegroundHostVisible()
        onStopOrDispose { hostStarted = false }
    }

    LaunchedEffect(pendingAction, hostStarted) {
        val head: PendingSystemAction = pendingAction ?: return@LaunchedEffect
        if (!hostStarted) return@LaunchedEffect
        // 拉起失败释放重排后退避重试，防同一宿主快速循环
        // 反复拉起失败；退避期间切后台 effect 取消不认领。
        if (head.attempt > 0) {
            delay((2_000L * head.attempt).coerceAtMost(10_000L))
        }
        val pending = InteropSessionManager.claimPendingSystemAction(head)
            ?: return@LaunchedEffect
        // 系统弹窗/权限 launcher 拉起失败（Activity 已销毁等）
        // 不能闪退，也不能冒充主人拒绝：释放认领重新排队，
        // 等下一个前台宿主承接（应用在后台则挂起发唤起通知）。
        runCatching {
        when (pending.action) {
            SystemAction.PROJECTION_CAPTURE, SystemAction.PROJECTION_LIVE -> {
                projectionSessionKey = pending.sessionKey
                val manager = context.getSystemService(
                    Context.MEDIA_PROJECTION_SERVICE,
                ) as MediaProjectionManager
                projectionLauncher.launch(manager.createScreenCaptureIntent())
            }
            SystemAction.CAMERA_PERMISSION -> {
                permissionSessionKey = pending.sessionKey
                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
            }
            SystemAction.MIC_PERMISSION -> {
                permissionSessionKey = pending.sessionKey
                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
            SystemAction.CALL_AUDIO_PERMISSION -> {
                permissionSessionKey = pending.sessionKey
                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
            SystemAction.CALL_VIDEO_PERMISSION -> {
                permissionSessionKey = pending.sessionKey
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.CAMERA,
                    ),
                )
            }
            SystemAction.ALBUM_PERMISSION -> {
                permissionSessionKey = pending.sessionKey
                permissionLauncher.launch(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        // 相册含视频：图片+视频一起申请。
                        arrayOf(
                            Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VIDEO,
                        )
                    } else {
                        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                    },
                )
            }
            SystemAction.LOCATION_PERMISSION -> {
                permissionSessionKey = pending.sessionKey
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                )
            }
            SystemAction.USAGE_ACCESS_SETTINGS -> {
                // 使用情况访问只能本人到系统设置手动开启，代码
                // 只跳转引导；开启后管理器周期刷新自动回传，
                // 不走权限结果回调（那会误停会话）。
                context.startActivity(
                    android.content.Intent(
                        android.provider.Settings
                            .ACTION_USAGE_ACCESS_SETTINGS,
                    ),
                )
                InteropSessionManager.onUsageAccessGuideShown(
                    pending.sessionKey,
                )
            }
        }
        }.onFailure {
            projectionSessionKey = null
            permissionSessionKey = null
            InteropSessionManager.onSystemActionLaunchFailed(pending)
        }
    }

    // ---- 共享中小指示（左下角，图标+下方小字，不占屏）----
    if (state.sharing.isNotEmpty()) {
        var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(state.sharing) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000)
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                state.sharing
                    .filterNot { it.scope.isCall }
                    .forEachIndexed { index, sharing ->
                    val feature = InteropFeature.fromWireName(sharing.scope.wireName)
                        ?: return@forEachIndexed
                    if (index > 0) {
                        Spacer(Modifier.width(8.dp))
                    }
                    SharingStatusBar(
                        feature = feature,
                        memberName = sharing.peerName,
                        isOutgoing = true,
                        elapsedSeconds =
                            ((nowMs - sharing.startedAtMs) / 1000).coerceAtLeast(0),
                        onStop = {
                            InteropSessionManager.stopSession(
                                sharing.peerDeviceId,
                                sharing.scope,
                            )
                        },
                    )
                }
            }
        }
    }

    // ---- 好友通话全屏界面（来电/拨打中/通话中，任意界面覆盖）----
    CallOverlay()

    // ---- 对方请求同意/拒绝弹窗（任意界面弹出；通话来电走上方
    // 通话界面接听/拒绝，不进首次同意弹窗、不开通长期授权）----
    state.incoming?.takeIf { !it.scope.isCall }?.let { incoming ->
        val feature = InteropFeature.fromWireName(incoming.scope.wireName)
        if (feature != null) {
            var nowMs by remember(incoming.commandId) {
                mutableLongStateOf(System.currentTimeMillis())
            }
            LaunchedEffect(incoming.commandId) {
                while (true) {
                    nowMs = System.currentTimeMillis()
                    delay(1_000)
                }
            }
            val remainSeconds = ((incoming.expiresAtMs - nowMs) / 1000)
                .coerceAtLeast(0)
            // 首次同意一次全部功能+保存，之后永不弹窗；
            // 已授权直接开始、关闭项静默拒绝，都不进这里。
            // 高敏感功能（相册/摄像头/实时屏幕/截屏）点同意
            // 后弹窗内先二次确认，确认后才回调 approveIncoming
            // 开始；取消只回上一步，incoming 不清空、不回拒绝
            // 回执，申请方仍暂未同意请等待（见 ConsentDialogs）。
            IncomingConsentDialog(
                feature = feature,
                requesterName = incoming.peerName,
                reason = incoming.reason,
                selectedDuration = ConsentDurationOption.THIS_SESSION,
                onDurationChange = {},
                onApprove = {
                    InteropSessionManager.approveIncoming(
                        durationMs = ConsentDurationOption.THIS_SESSION.durationMillis,
                        saveAllowed = true,
                    )
                },
                onReject = { InteropSessionManager.rejectIncoming() },
                requestExpiresText =
                    L10n.tp(L10n.t("请求将在 "), (remainSeconds / 60), L10n.t(" 分 "), (remainSeconds % 60), L10n.t(" 秒后过期，")) +
                        L10n.t("暂未同意请及时处理；到期后请求过期，不会自动同意"),
                saveRequestedByRequester = incoming.saveRequested,
                grantsAllStanding = incoming.grantsAllStanding,
                standingDiag = incoming.standingDiag,
                reciprocalConsent = incoming.reciprocalConsent,
                // 二次确认状态按请求重置，排队晋级不串请求。
                requestKey = incoming.commandId,
            )
        }
    }

    // ---- 结果提示（拒绝/过期/失败/已同意，如实告知）----
    // 保存成功（相册/截屏/录制）额外明示查看位置，并可直达
    // 保险库对应分类，不再存完找不到入口。
    var vaultTypeToOpen by remember { mutableStateOf<VaultItemType?>(null) }
    state.notice?.let { notice ->
        val savedType = vaultSavedTypeOfNotice(notice)
        AlertDialog(
            onDismissRequest = { InteropSessionManager.clearNotice() },
            title = { Text(if (savedType != null) L10n.t("已保存到保险库") else L10n.t("互通")) },
            text = {
                Text(
                    if (savedType != null) {
                        notice + "\n\n" + vaultSavedLocationText(savedType)
                    } else {
                        notice
                    },
                )
            },
            confirmButton = {
                if (savedType != null) {
                    TextButton(
                        onClick = {
                            InteropSessionManager.clearNotice()
                            vaultTypeToOpen = savedType
                        },
                    ) { Text(L10n.t("去保险库查看")) }
                } else {
                    TextButton(
                        onClick = { InteropSessionManager.clearNotice() },
                    ) { Text(L10n.t("知道了")) }
                }
            },
            dismissButton = if (savedType != null) {
                {
                    TextButton(
                        onClick = { InteropSessionManager.clearNotice() },
                    ) { Text(L10n.t("知道了")) }
                }
            } else {
                null
            },
        )
    }
    vaultTypeToOpen?.let { type ->
        VaultFullScreenDialog(
            initialType = type,
            onDismiss = { vaultTypeToOpen = null },
        )
    }
}

/** 设置里的崩溃日志入口卡：查看/复制/清除，主界面不常驻。 */
@Composable
fun CrashLogSettingsCard() {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Column(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(L10n.t("崩溃日志"), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text(
            L10n.t("软件闪退后在这里查看、复制记录，发给排查的人。日志只存本机，不上传。"),
            fontSize = 13.sp,
        )
        TextButton(onClick = { show = true }) { Text(L10n.t("查看崩溃日志")) }
    }
    if (show) {
        val logText = remember { CrashLog.readLog(context) }
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(L10n.t("崩溃日志")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) { Text(logText, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            },
            confirmButton = {
                TextButton(onClick = { show = false }) { Text(L10n.t("知道了")) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        ClipboardGuard.writeClipboardText(context, logText, label = L10n.t("My Love 崩溃日志"))
                    }) { Text(L10n.t("复制")) }
                    TextButton(onClick = { CrashLog.clear(context); show = false }) {
                        Text(L10n.t("清除"))
                    }
                }
            },
        )
    }
}

private fun notifyFriendRequest(
    context: Context,
    request: app.paralino.android.interop.friend.FriendRequestItem,
) {
    runCatching {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as android.app.NotificationManager
        val channelId = "friend_requests"
        if (manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(
                android.app.NotificationChannel(
                    channelId, L10n.t("好友申请"),
                    android.app.NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
        val notification = androidx.core.app.NotificationCompat
            .Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(L10n.t("新的好友申请"))
            .setContentText(
                L10n.tp(request.peer.displayTitle, L10n.t(" 想加你为好友")),
            )
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        manager.notify(request.requestId.hashCode(), notification)
    }
}
