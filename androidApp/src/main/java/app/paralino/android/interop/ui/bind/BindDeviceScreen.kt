package app.paralino.android.interop.ui.bind

import app.paralino.android.utils.L10n

import android.content.res.Configuration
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.bind.BindRequestItem
import app.paralino.android.interop.bind.BindableDevice
import app.paralino.android.interop.bind.BoundPeer
import app.paralino.android.interop.ui.InteropErrorBanner
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 绑定对方设备页（手机号绑定，第十三阶段 B 组）。
 *
 * 与邀请完全区分（页面顶部明示，防混淆）：
 * - 邀请码（ML 开头）在「邀请好友减免」页，只用于 ¥50 付费减免；
 * - 绑定对方设备不用邀请码，输入对方手机号只是查找设备，
 *   对方在自己设备上点「同意」后才绑上；知道号码不能冒充、不能强绑。
 *
 * 同页四区：我的手机号（绑定 / 换绑，只展示尾号）→ 输入对方手机号
 * 查找并发起请求 → 收到的绑定请求（同意 / 拒绝）→ 已绑定设备
 * （解绑二次确认、拉黑入口）+ 发出的请求状态。
 *
 * 绑定成功不自动开通任何互通授权：第一次使用、首次申请时弹窗
 * 授权，点同意一次开通全部 12 项 + 保存，之后直接进入不再逐项弹
 * 应用同意窗；逐项关闭/撤销后需重新授权；截屏/实时屏幕仍每次安卓
 * 系统确认，通话每次亲手接听；敏感内容屏蔽门禁不变。
 *
 * 无状态 Composable：状态经 [BindUiState] 下发（上层用
 * bind/BindClient 对接服务器），动作经 [BindActions] 上报；
 * 只有解绑 / 拉黑二次确认弹窗与换绑展开是本页本地状态。
 */
@Composable
fun BindDeviceScreen(
    state: BindUiState,
    actions: BindActions,
    modifier: Modifier = Modifier,
    /** 常设授权入口是否已接线；false 时不展示按钮，只保留文字说明。 */
    standingGrantEntryEnabled: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .clickable(onClick = actions::onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                    contentDescription = L10n.t("返回"),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("绑定对方设备"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.t("输入对方手机号查找 · 对方确认后绑定"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .clickable(onClick = actions::onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.Refresh.asPainterResource(),
                    contentDescription = L10n.t("刷新绑定列表"),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        BindDistinctionBanner()

        state.notice?.let { notice ->
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppColors.accent.copy(alpha = 0.14f))
                    .border(
                        1.dp,
                        AppColors.accent.copy(alpha = 0.45f),
                        RoundedCornerShape(16.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = CoreAppIcons.CheckCircle.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = interopAccentContent(),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = notice,
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 19.sp,
                    ),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = actions::onDismissNotice) { Text(L10n.t("知道了")) }
            }
        }

        Spacer(Modifier.height(16.dp))
        MyPhoneBindSection(state = state, actions = actions)
        Spacer(Modifier.height(16.dp))
        LookupBindSection(state = state, actions = actions)
        Spacer(Modifier.height(16.dp))

        when (val list = state.listState) {
            is BindListUiState.Loading -> BindLoadingCard(L10n.t("正在加载绑定列表…"))
            is BindListUiState.Failed -> InteropErrorBanner(
                text = list.message,
                onRetry = actions::onRefresh,
            )
            is BindListUiState.Loaded -> {
                BindRequestsSection(state = state, list = list, actions = actions)
                Spacer(Modifier.height(16.dp))
                BoundDevicesSection(
                    state = state,
                    list = list,
                    actions = actions,
                    standingGrantEntryEnabled = standingGrantEntryEnabled,
                )
            }
        }
    }
}

/** 邀请 / 绑定区分横幅（定版文案，不得弱化）。 */
@Composable
private fun BindDistinctionBanner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                1.dp,
                AppColors.accent.copy(alpha = 0.35f),
                RoundedCornerShape(16.dp),
            )
            .padding(16.dp),
    ) {
        Icon(
            painter = CoreAppIcons.ShieldLock.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = interopAccentContent(),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = L10n.t("绑定设备不用邀请码：手机号只是用来查找对方设备，") +
                L10n.t("对方在自己手机上点「同意」后才绑上，知道号码也不能冒充或强绑。") +
                L10n.t("邀请码（ML 开头）只在「邀请好友减免」里用于付费减免，不能绑定设备。"),
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 20.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
            ),
        )
    }
}

/** 我的手机号区：绑定 / 换绑，尾号展示，说明只存哈希。 */
@Composable
fun MyPhoneBindSection(
    state: BindUiState,
    actions: BindActions,
    modifier: Modifier = Modifier,
) {
    var changing by remember { mutableStateOf(false) }
    val bound = state.myPhoneTail != null
    // 绑定成功后收起换绑输入，回到尾号展示 + 「换绑手机号」按钮。
    LaunchedEffect(state.myPhoneState) {
        if (state.myPhoneState is MyPhoneBindUiState.Success) changing = false
    }
    val showInput = !bound || changing ||
        state.myPhoneState is MyPhoneBindUiState.Failed ||
        state.myPhoneState is MyPhoneBindUiState.Binding

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.PhonelinkSetup.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = L10n.t("我的手机号"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (bound) {
                L10n.tp(L10n.t("已绑定手机号 "), (BindClient.phoneTailText(state.myPhoneTail)), "，") +
                    L10n.t("家人朋友输入你的手机号就能查到这台设备并发起绑定请求，") +
                    L10n.t("是否绑上由你确认。")
            } else {
                L10n.t("先绑定自己的手机号，家人朋友才能按手机号查到这台设备。") +
                    L10n.t("查到不等于绑上，绑定请求要你点「同意」才成立。")
            },
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 19.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("服务器只保存手机号的哈希（加密指纹），不保存完整号码；") +
                L10n.t("别人查找时只能看到尾号，看不到你的完整手机号。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )

        val phoneSuccess = state.myPhoneState as? MyPhoneBindUiState.Success
        if (phoneSuccess != null && !showInput) {
            Spacer(Modifier.height(12.dp))
            BindSuccessRow(
                L10n.tp(L10n.t("手机号已绑定（"), (BindClient.phoneTailText(phoneSuccess.phoneTail)), "）"),
            )
        }

        if (showInput) {
            Spacer(Modifier.height(14.dp))
            PhoneInputField(
                value = state.myPhoneInput,
                onValueChange = { actions.onMyPhoneInputChange(sanitizePhoneInput(it)) },
                label = if (bound) L10n.t("新的手机号") else L10n.t("我的手机号"),
                placeholder = L10n.t("11 位手机号"),
                enabled = state.myPhoneState !is MyPhoneBindUiState.Binding,
            )
            if (state.myPhoneInput.isNotEmpty() && !state.canBindMyPhone &&
                state.myPhoneState !is MyPhoneBindUiState.Binding
            ) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = L10n.t("请填写 11 位手机号（1 开头）。"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
            when (val phoneState = state.myPhoneState) {
                is MyPhoneBindUiState.Failed -> {
                    Spacer(Modifier.height(12.dp))
                    InteropErrorBanner(text = phoneState.message)
                }
                is MyPhoneBindUiState.Binding -> {
                    Spacer(Modifier.height(12.dp))
                    BindBusyRow(L10n.t("正在绑定手机号…"))
                }
                else -> Unit
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InteropPrimaryButton(
                    text = when {
                        state.myPhoneState is MyPhoneBindUiState.Binding -> L10n.t("正在绑定…")
                        bound -> L10n.t("换绑手机号")
                        else -> L10n.t("绑定我的手机号")
                    },
                    onClick = actions::onBindMyPhoneSubmit,
                    enabled = state.canBindMyPhone,
                    modifier = Modifier.weight(1f),
                )
                if (bound && changing) {
                    InteropSecondaryButton(
                        text = L10n.t("取消"),
                        onClick = { changing = false },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (bound) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = L10n.t("换绑后，别人要用新手机号才能查到这台设备；") +
                        L10n.t("已经绑定的设备不受影响。"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        } else {
            Spacer(Modifier.height(14.dp))
            InteropSecondaryButton(
                text = L10n.t("换绑手机号"),
                onClick = { changing = true },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 输入对方手机号查找 + 对方设备脱敏列表 + 发起绑定请求。 */
@Composable
fun LookupBindSection(
    state: BindUiState,
    actions: BindActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.AddLink.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = L10n.t("绑定对方设备"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("输入对方手机号查找他的设备，发起请求后等对方确认。") +
                L10n.t("对方还没绑定手机号时查不到，请先让对方在本页绑定自己的手机号。"),
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 19.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
        Spacer(Modifier.height(14.dp))
        PhoneInputField(
            value = state.lookupInput,
            onValueChange = { actions.onLookupInputChange(sanitizePhoneInput(it)) },
            label = L10n.t("对方手机号"),
            placeholder = L10n.t("对方 11 位手机号"),
            enabled = state.lookupState !is BindLookupUiState.Searching,
        )
        if (state.lookupInput.isNotEmpty() && !state.canLookup &&
            state.lookupState !is BindLookupUiState.Searching
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("请填写对方 11 位手机号（1 开头）。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        }
        Spacer(Modifier.height(12.dp))
        InteropPrimaryButton(
            text = if (state.lookupState is BindLookupUiState.Searching) {
                L10n.t("正在查找…")
            } else {
                L10n.t("查找对方设备")
            },
            onClick = actions::onLookupSubmit,
            enabled = state.canLookup,
            modifier = Modifier.fillMaxWidth(),
            icon = CoreAppIcons.Search.asPainterResource(),
        )

        when (val lookup = state.lookupState) {
            is BindLookupUiState.Idle -> Unit
            is BindLookupUiState.Searching -> {
                Spacer(Modifier.height(14.dp))
                BindBusyRow(L10n.t("正在查找对方设备…"))
            }
            is BindLookupUiState.Empty -> {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = L10n.t("没查到设备：对方可能还没绑定手机号，或号码填错了。") +
                        L10n.t("请核对号码，并让对方先在本页「我的手机号」里完成绑定。"),
                    style = MaterialTheme.typography.body2.copy(
                        lineHeight = 19.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
                    ),
                )
            }
            is BindLookupUiState.Failed -> {
                Spacer(Modifier.height(14.dp))
                InteropErrorBanner(text = lookup.message, onRetry = actions::onLookupSubmit)
            }
            is BindLookupUiState.Found -> {
                Spacer(Modifier.height(6.dp))
                lookup.devices.forEach { device ->
                    Spacer(Modifier.height(10.dp))
                    LookupDeviceRow(
                        device = device,
                        requestState = state.requestStates[device.deviceId],
                        onRequest = { actions.onRequestBind(device) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LookupDeviceRow(
    device: BindableDevice,
    requestState: BindRequestUiState?,
    onRequest: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.background)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.Devices.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.deviceName,
                    style = MaterialTheme.typography.subtitle2.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.tp(L10n.t("手机号"), (BindClient.phoneTailText(device.phoneTail))),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        when {
            device.alreadyBound -> BindSuccessRow(L10n.t("已经和这台设备绑定了"))
            device.blocked -> Text(
                text = L10n.t("对方已拒绝接收绑定请求，无法发送。"),
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.redMain,
                ),
            )
            device.pending || requestState is BindRequestUiState.Sent -> Text(
                text = L10n.t("请求已发出，等待对方确认；对方同意后才算绑上。"),
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = interopAccentContent(),
                ),
            )
            else -> {
                if (requestState is BindRequestUiState.Failed) {
                    InteropErrorBanner(text = requestState.message)
                    Spacer(Modifier.height(10.dp))
                }
                InteropPrimaryButton(
                    text = if (requestState is BindRequestUiState.Sending) {
                        L10n.t("正在发送请求…")
                    } else {
                        L10n.t("发起绑定请求")
                    },
                    onClick = onRequest,
                    enabled = requestState !is BindRequestUiState.Sending,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** 收到的绑定请求确认区 + 发出的请求状态。 */
@Composable
fun BindRequestsSection(
    state: BindUiState,
    list: BindListUiState.Loaded,
    actions: BindActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Text(
            text = L10n.t("收到的绑定请求"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("只有你点「同意」才会绑上；不认识的请求直接拒绝。") +
                L10n.t("同意绑定不等于开通查看权限：第一次申请时还会弹窗授权，") +
                L10n.t("点「同意」一次开通全部 12 项功能和保存，之后对方申请直接") +
                L10n.t("进入、不再逐项弹应用同意窗；逐项关闭或撤销后该项需重新授权。"),
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 19.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
        if (list.incoming.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = L10n.t("暂时没有收到的绑定请求。"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        } else {
            list.incoming.forEach { request ->
                Spacer(Modifier.height(12.dp))
                IncomingRequestRow(
                    request = request,
                    busy = request.requestId in state.respondingRequestIds,
                    onAccept = { actions.onAcceptRequest(request) },
                    onReject = { actions.onRejectRequest(request) },
                )
            }
        }

        if (list.outgoing.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Text(
                text = L10n.t("我发出的请求"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
            list.outgoing.forEach { request ->
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colors.background)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = request.deviceName,
                            style = MaterialTheme.typography.subtitle2.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = L10n.tp(L10n.t("手机号"), (BindClient.phoneTailText(request.phoneTail))),
                            style = MaterialTheme.typography.body2.copy(
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                            ),
                        )
                    }
                    Text(
                        text = L10n.t("等待对方确认"),
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = interopAccentContent(),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun IncomingRequestRow(
    request: BindRequestItem,
    busy: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.background)
            .border(
                1.dp,
                AppColors.accent.copy(alpha = 0.40f),
                RoundedCornerShape(16.dp),
            )
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.Devices.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = request.deviceName,
                    style = MaterialTheme.typography.subtitle2.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.tp(L10n.t("发起方手机号"), (BindClient.phoneTailText(request.phoneTail)), L10n.t(" · 请求绑定你的设备")),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (busy) {
            BindBusyRow(L10n.t("正在处理…"))
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InteropPrimaryButton(
                    text = L10n.t("同意绑定"),
                    onClick = onAccept,
                    modifier = Modifier.weight(1f),
                )
                InteropSecondaryButton(
                    text = L10n.t("拒绝"),
                    onClick = onReject,
                    danger = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 已绑定设备区：尾号展示、解绑二次确认、拉黑入口、授权说明。 */
@Composable
fun BoundDevicesSection(
    state: BindUiState,
    list: BindListUiState.Loaded,
    actions: BindActions,
    modifier: Modifier = Modifier,
    standingGrantEntryEnabled: Boolean = false,
) {
    var unbindTarget by remember { mutableStateOf<BoundPeer?>(null) }
    var blockTarget by remember { mutableStateOf<BoundPeer?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Text(
            text = L10n.t("已绑定设备"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("绑定成功不会自动开通互通授权：第一次使用、首次申请时") +
                L10n.t("弹窗授权，点「同意」一次开通全部 12 项功能和保存；之后对方") +
                L10n.t("申请直接进入功能、不再逐项弹应用同意窗。也可在「常设授权」") +
                L10n.t("里提前设置或逐项关闭；逐项关闭或撤销后，该项需重新授权。") +
                L10n.t("截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。"),
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 19.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            ),
        )
        if (standingGrantEntryEnabled) {
            Spacer(Modifier.height(12.dp))
            InteropSecondaryButton(
                text = L10n.t("去设置常设授权"),
                onClick = actions::onOpenStandingGrant,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (list.bound.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = L10n.t("还没有已绑定的设备。在上方输入对方手机号发起请求，") +
                    L10n.t("或让对方输入你的手机号请求绑定你。"),
                style = MaterialTheme.typography.body2.copy(
                    lineHeight = 19.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        } else {
            list.bound.forEach { peer ->
                Spacer(Modifier.height(12.dp))
                BoundPeerRow(
                    peer = peer,
                    busy = peer.peerDeviceId in state.busyPeerIds,
                    onUnbind = { unbindTarget = peer },
                    onBlock = { blockTarget = peer },
                    onUnblock = { actions.onUnblock(peer) },
                )
            }
        }
    }

    unbindTarget?.let { peer ->
        AlertDialog(
            onDismissRequest = { unbindTarget = null },
            title = { Text(L10n.t("解绑这台设备？")) },
            text = {
                Text(
                    L10n.tp(L10n.t("将解除与「"), (peer.deviceName), L10n.t("」（手机号")) +
                        L10n.tp((BindClient.phoneTailText(peer.phoneTail)), L10n.t("）的绑定。")) +
                        L10n.t("解绑后互通请求不能再发给对方；想重新绑定，") +
                        L10n.t("需要再次发起请求并等对方确认。解绑不等于拉黑。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        unbindTarget = null
                        actions.onUnbind(peer)
                    },
                ) { Text(L10n.t("确认解绑"), color = AppColors.redMain) }
            },
            dismissButton = {
                TextButton(onClick = { unbindTarget = null }) { Text(L10n.t("取消")) }
            },
        )
    }

    blockTarget?.let { peer ->
        AlertDialog(
            onDismissRequest = { blockTarget = null },
            title = { Text(L10n.t("拉黑这台设备？")) },
            text = {
                Text(
                    L10n.tp(L10n.t("拉黑「"), (peer.deviceName), L10n.t("」（手机号")) +
                        L10n.tp((BindClient.phoneTailText(peer.phoneTail)), L10n.t("）后，")) +
                        L10n.t("对方不能再向你发起绑定请求。") +
                        L10n.t("之后可在本页取消拉黑，但不会自动恢复绑定。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        blockTarget = null
                        actions.onBlock(peer)
                    },
                ) { Text(L10n.t("确认拉黑"), color = AppColors.redMain) }
            },
            dismissButton = {
                TextButton(onClick = { blockTarget = null }) { Text(L10n.t("取消")) }
            },
        )
    }
}

@Composable
private fun BoundPeerRow(
    peer: BoundPeer,
    busy: Boolean,
    onUnbind: () -> Unit,
    onBlock: () -> Unit,
    onUnblock: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.background)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.Devices.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = if (peer.blocked) {
                    AppColors.redMain
                } else {
                    interopAccentContent()
                },
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.deviceName,
                    style = MaterialTheme.typography.subtitle2.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.tp(L10n.t("手机号"), (BindClient.phoneTailText(peer.phoneTail))) +
                        if (peer.blocked) L10n.t(" · 已拉黑") else L10n.t(" · 已绑定"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = if (peer.blocked) {
                            AppColors.redMain
                        } else {
                            MaterialTheme.colors.onSurface.copy(alpha = 0.62f)
                        },
                    ),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (busy) {
            BindBusyRow(L10n.t("正在处理…"))
        } else if (peer.blocked) {
            InteropSecondaryButton(
                text = L10n.t("取消拉黑"),
                onClick = onUnblock,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InteropSecondaryButton(
                    text = L10n.t("解绑"),
                    onClick = onUnbind,
                    danger = true,
                    modifier = Modifier.weight(1f),
                )
                InteropSecondaryButton(
                    text = L10n.t("拉黑"),
                    onClick = onBlock,
                    danger = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PhoneInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    enabled: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        enabled = enabled,
        singleLine = true,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.outlinedTextFieldColors(
            focusedBorderColor = interopAccentContent(),
            focusedLabelColor = interopAccentContent(),
            cursorColor = interopAccentContent(),
        ),
        textStyle = MaterialTheme.typography.subtitle1.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
        ),
    )
}

@Composable
private fun BindBusyRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            color = interopAccentContent(),
            strokeWidth = 2.5.dp,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
private fun BindSuccessRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = CoreAppIcons.CheckCircle.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = interopAccentContent(),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
private fun BindLoadingCard(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            color = interopAccentContent(),
            strokeWidth = 3.dp,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}

private val previewBindActions = object : BindActions {
    override fun onBack() = Unit
    override fun onRefresh() = Unit
    override fun onMyPhoneInputChange(raw: String) = Unit
    override fun onBindMyPhoneSubmit() = Unit
    override fun onLookupInputChange(raw: String) = Unit
    override fun onLookupSubmit() = Unit
    override fun onRequestBind(device: BindableDevice) = Unit
    override fun onAcceptRequest(request: BindRequestItem) = Unit
    override fun onRejectRequest(request: BindRequestItem) = Unit
    override fun onUnbind(peer: BoundPeer) = Unit
    override fun onBlock(peer: BoundPeer) = Unit
    override fun onUnblock(peer: BoundPeer) = Unit
}

@Preview(name = L10n.t("绑定设备 · 浅色"), showBackground = true, heightDp = 1600)
@Composable
private fun BindPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            BindDeviceScreen(
                state = BindUiState(
                    myPhoneTail = "1234",
                    lookupInput = "13800005678",
                    lookupState = BindLookupUiState.Found(
                        listOf(
                            BindableDevice(
                                deviceId = "dev-1",
                                deviceName = L10n.t("妈妈的手机"),
                                phoneTail = "5678",
                            ),
                        ),
                    ),
                    listState = BindListUiState.Loaded(
                        bound = listOf(
                            BoundPeer(
                                peerDeviceId = "dev-2",
                                deviceName = L10n.t("爸爸的手机"),
                                phoneTail = "9012",
                            ),
                        ),
                        incoming = listOf(
                            BindRequestItem(
                                requestId = "req-1",
                                peerDeviceId = "dev-3",
                                deviceName = L10n.t("姐姐的手机"),
                                phoneTail = "3456",
                            ),
                        ),
                        outgoing = listOf(
                            BindRequestItem(
                                requestId = "req-2",
                                peerDeviceId = "dev-4",
                                deviceName = L10n.t("弟弟的手机"),
                                phoneTail = "7890",
                            ),
                        ),
                    ),
                ),
                actions = previewBindActions,
                standingGrantEntryEnabled = true,
            )
        }
    }
}

@Preview(
    name = L10n.t("绑定设备 · 未绑手机号深色"),
    showBackground = true,
    heightDp = 1200,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun BindPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            BindDeviceScreen(
                state = BindUiState(
                    lookupState = BindLookupUiState.Empty,
                    listState = BindListUiState.Loaded(),
                ),
                actions = previewBindActions,
            )
        }
    }
}
