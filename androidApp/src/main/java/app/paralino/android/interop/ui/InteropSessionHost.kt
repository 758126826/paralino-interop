package app.paralino.android.interop.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.session.PendingSystemAction
import app.paralino.android.interop.session.SystemAction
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
 * - 共享中常驻条：正在共享什么、给谁、可一键停止；
 * - 结果提示：拒绝/过期/失败/已同意等如实弹窗，不静默。
 *
 * 游客/未登录不启动（[loggedIn]=false 时管理器停用，不拉命令）。
 */
@Composable
fun InteropSessionHost(loggedIn: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(context, loggedIn) {
        InteropSessionManager.start(context.applicationContext, loggedIn)
    }
    if (!loggedIn) return

    val state by InteropSessionManager.state.collectAsState()
    val pendingAction by InteropSessionManager.pendingSystemAction.collectAsState()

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

    LaunchedEffect(pendingAction) {
        val pending: PendingSystemAction = pendingAction ?: return@LaunchedEffect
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
            SystemAction.ALBUM_PERMISSION -> {
                permissionSessionKey = pending.sessionKey
                permissionLauncher.launch(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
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
        }
    }

    // ---- 共享中常驻条（任意界面可见，可一键停止）----
    if (state.sharing.isNotEmpty()) {
        var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(state.sharing) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000)
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                state.sharing.forEach { sharing ->
                    val feature = InteropFeature.fromWireName(sharing.scope.wireName)
                        ?: return@forEach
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
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    // 共享方诊断：采集→已发送→对方已显示/失败+原因码。
                    SessionDiagnosticsBar(
                        diagnostics = sharing.diagnostics,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }

    // ---- 对方请求同意/拒绝弹窗（任意界面弹出）----
    state.incoming?.let { incoming ->
        val feature = InteropFeature.fromWireName(incoming.scope.wireName)
        if (feature != null) {
            var duration by remember(incoming.commandId) {
                mutableStateOf(ConsentDurationOption.THIS_SESSION)
            }
            var saveAllowed by remember(incoming.commandId) {
                mutableStateOf(false)
            }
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
            IncomingConsentDialog(
                feature = feature,
                requesterName = incoming.peerName,
                reason = incoming.reason,
                selectedDuration = duration,
                onDurationChange = { duration = it },
                onApprove = {
                    InteropSessionManager.approveIncoming(
                        durationMs = duration.durationMillis,
                        saveAllowed = saveAllowed,
                    )
                },
                onReject = { InteropSessionManager.rejectIncoming() },
                requestExpiresText =
                    "请求将在 ${remainSeconds / 60} 分 ${remainSeconds % 60} 秒后过期，" +
                        "不处理按拒绝",
                saveRequestedByRequester = incoming.saveRequested,
                saveAllowed = saveAllowed,
                onSaveAllowedChange = { saveAllowed = it },
            )
        }
    }

    // ---- 结果提示（拒绝/过期/失败/已同意，如实告知）----
    state.notice?.let { notice ->
        AlertDialog(
            onDismissRequest = { InteropSessionManager.clearNotice() },
            title = { Text("互通") },
            text = { Text(notice) },
            confirmButton = {
                TextButton(onClick = { InteropSessionManager.clearNotice() }) {
                    Text("知道了")
                }
            },
        )
    }
}
