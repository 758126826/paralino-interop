package app.paralino.android.interop.ui.invite

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.billing.InviteBindResult
import app.paralino.android.interop.billing.InviteMyCodeResult
import app.paralino.android.interop.billing.InviteStatusResult
import app.paralino.android.interop.group.DeviceIdentityStore
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.ui.billing.InviteDetailUiItem
import app.paralino.android.utils.L10n
import kotlinx.coroutines.launch

/**
 * 邀请好友减免宿主（修复轮7 接线）：设备令牌拉我的邀请码 +
 * 邀请状态，已注册用户补填好友邀请码走 POST /invite/bind。
 * 邀请接口认设备令牌（防冒充），取不到时退回账号令牌，
 * 服务器拒绝会明示，不假装绑定成功。
 */
@Composable
fun InviteHostScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionStore = remember(context) {
        AccountSessionStore(context.applicationContext)
    }
    var deviceToken by remember { mutableStateOf<String?>(null) }
    val client = remember(context) {
        ServerConfig.inviteClient(
            context.applicationContext,
            authTokenProvider = {
                deviceToken ?: sessionStore.load()?.token
            },
        )
    }
    val deviceId = remember(context) {
        runCatching {
            DeviceIdentityStore(context.applicationContext).deviceId()
        }.getOrDefault("")
    }
    val accountId = remember(context) {
        runCatching { sessionStore.load()?.accountId }.getOrNull()
    }
    var state by remember { mutableStateOf(InviteUiState()) }

    fun refresh() {
        state = state.copy(loadState = InviteLoadState.Loading)
        scope.launch {
            if (deviceToken == null) {
                val result = GroupClient(context.applicationContext)
                    .deviceToken()
                if (result is GroupResult.Success) {
                    deviceToken = result.data
                }
            }
            val codeResult = client.fetchMyCode(deviceId, accountId)
            val statusResult = client.fetchStatus(deviceId, accountId)
            state = when {
                codeResult is InviteMyCodeResult.Failed -> state.copy(
                    loadState = InviteLoadState.Failed(codeResult.message),
                )
                statusResult is InviteStatusResult.Failed -> state.copy(
                    loadState = InviteLoadState.Failed(
                        statusResult.message,
                    ),
                )
                else -> {
                    val code = (codeResult as InviteMyCodeResult.Success)
                        .code
                    val status =
                        (statusResult as InviteStatusResult.Success).status
                    state.copy(
                        loadState = InviteLoadState.Loaded(
                            myCode = status.myCode ?: code,
                            invitedCount = status.qualifiedCount,
                            totalInvitedCount = status.invitedCount,
                            pendingCount = status.pendingCount,
                            disqualifiedCount = status.disqualifiedCount,
                            details = status.details.map { detail ->
                                InviteDetailUiItem(
                                    maskedLabel = detail.maskedLabel,
                                    status = detail.status,
                                    boundAtMs = detail.boundAtMs,
                                    qualifiedAtMs = detail.qualifiedAtMs,
                                    rewardFen = detail.rewardFen,
                                )
                            },
                            availableDiscountFen =
                                status.availableDiscountFen,
                            payableFen = status.payableFen,
                            boundInviteCode = status.boundInviteCode,
                            hasBoundInviter = status.hasBoundInviter,
                        ),
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    InviteScreen(
        state = state,
        actions = object : InviteActions {
            override fun onBack() = onBack()
            override fun onRefresh() = refresh()
            override fun onBindInputChange(raw: String) {
                state = state.copy(
                    bindInput = raw,
                    bindState = InviteBindUiState.Idle,
                )
            }

            override fun onBindSubmit() {
                val input = state.bindInput
                state = state.copy(bindState = InviteBindUiState.Binding)
                scope.launch {
                    if (deviceToken == null) {
                        val result = GroupClient(
                            context.applicationContext,
                        ).deviceToken()
                        if (result is GroupResult.Success) {
                            deviceToken = result.data
                        }
                    }
                    when (
                        val result = client.bindInviteCode(
                            input, deviceId, accountId,
                        )
                    ) {
                        is InviteBindResult.Success -> {
                            state = state.copy(
                                bindState = InviteBindUiState.Bound(
                                    result.boundCode,
                                ),
                                bindInput = "",
                            )
                            refresh()
                        }
                        is InviteBindResult.Failed -> {
                            state = state.copy(
                                bindState = InviteBindUiState.Failed(
                                    result.message.ifBlank {
                                        L10n.t("绑定失败，请稍后重试")
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        },
        modifier = modifier,
    )
}
