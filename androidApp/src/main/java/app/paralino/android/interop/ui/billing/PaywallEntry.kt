package app.paralino.android.interop.ui.billing

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.billing.ClaimStatus
import app.paralino.android.interop.billing.ClaimStatusResult
import app.paralino.android.interop.billing.ClaimSubmitResult
import app.paralino.android.interop.billing.Entitlement
import app.paralino.android.interop.billing.EntitlementStatus
import app.paralino.android.interop.billing.EntitlementStore
import app.paralino.android.interop.billing.EntitlementTokenCodec
import app.paralino.android.interop.billing.InviteFreeActivateResult
import app.paralino.android.interop.billing.InviteStatusResult
import app.paralino.android.interop.billing.ParasodiumEntitlementVerifier
import app.paralino.android.interop.billing.PayProvider as BillingPayProvider
import app.paralino.android.interop.billing.PaywallDecision
import app.paralino.android.interop.billing.PaywallGate
import app.paralino.android.interop.billing.RedeemFailureKind
import app.paralino.android.interop.billing.RedeemResult
import app.paralino.android.interop.billing.RestoreResult
import app.paralino.android.interop.group.DeviceIdentityStore
import app.paralino.android.interop.model.ConsentScope
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.parasodium.ParasodiumAndroid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 付费入口卡 + 付费页宿主（2026-12-14 补接线）。
 *
 * 此前 [PaywallScreen] 只有预览在调用：互通面板点付费功能只弹说明、
 * 主壳没有任何付费入口，用户找不到付款的地方。本文件补齐：
 * - [PaywallEntryCard]：主壳 / 互通面板顶部 / 成员选择页的显眼入口卡；
 * - [rememberPaidFeaturesUnlockedState]：按本机验签权益判已开通与否，
 *   面板锁标识与入口卡状态共用，不再写死未购；
 * - [PaywallRoute]：把 [PaywallScreen] 接到既有 ClaimClient /
 *   InviteClient / LicenseRedeemClient / OrderClient / EntitlementStore，
 *   点付费功能或入口卡直接打开完整付费页（收款码、交易号提交、
 *   邀请减免、点 JL39023 弹二维码都在付费页内）。
 *
 * 门禁不变：付费只解锁本机功能使用权，每次查看仍须对方同意；
 * 免费半屏截屏不经本页拦截。游客由调用方先拦到注册/登录，
 * 本文件不为游客创建账号、不发送注册信息。
 */

/** 本机权益存储（与 InteropSessionManager 同构造口径）。 */
internal fun paywallEntitlementStore(context: android.content.Context): EntitlementStore =
    EntitlementStore(
        context.applicationContext,
        EntitlementTokenCodec(ParasodiumEntitlementVerifier(ParasodiumAndroid())),
    )

/** 本机是否已付费解锁付费三项（验签权益 + PaywallGate 判定，同步 IO，勿在主线程频繁调用）。 */
internal fun loadPaidFeaturesUnlocked(context: android.content.Context): Boolean {
    val store = paywallEntitlementStore(context)
    val gate = PaywallGate(entitlementProvider = { store.loadEntitlementOrNull() })
    return gate.check(ConsentScope.SCREEN_LIVE) is PaywallDecision.Allowed &&
        gate.check(ConsentScope.CAMERA_FRONT) is PaywallDecision.Allowed &&
        gate.check(ConsentScope.CAMERA_BACK) is PaywallDecision.Allowed
}

/**
 * 已开通状态：null = 正在本机查询（入口卡先按未开通展示、点击仍可进
 * 付费页，付费页内有 Unknown 查询态防重复付款），true/false 为结论。
 * [refreshKey] 变化时重查（付费页关闭 / 开通成功后传新值）。
 */
@Composable
fun rememberPaidFeaturesUnlockedState(refreshKey: Any? = Unit): State<Boolean?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(context, refreshKey) {
        state.value = withContext(Dispatchers.IO) {
            runCatching { loadPaidFeaturesUnlocked(context) }.getOrDefault(false)
        }
    }
    return state
}

/**
 * 显眼付费入口卡：嫩红渐变、白字、锁图标。
 * 未开通写清 ¥50 解锁摄像头/屏幕/完整截屏与邀请减免；
 * 已开通显示「已开通」状态卡（点击进付费页看已购状态，不重复收费）。
 */
@Composable
fun PaywallEntryCard(
    unlocked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    inviteDiscountText: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = if (unlocked) {
                    "完整功能已开通，点这里查看开通状态"
                } else {
                    "¥50 解锁完整功能，点这里去付款开通"
                }
            }
            .shadow(elevation = 8.dp, shape = RoundedCornerShape(20.dp), spotColor = AppColors.accent)
            .clip(RoundedCornerShape(20.dp))
            .background(
                brush = Brush.linearGradient(
                    listOf(Color(0xFFFF5D73), AppColors.accentDark),
                ),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f))
                .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = if (unlocked) {
                    CoreAppIcons.CheckCircle.asPainterResource()
                } else {
                    CoreAppIcons.Lock.asPainterResource()
                },
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = Color.White,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (unlocked) "完整功能已开通" else "¥50 解锁完整功能",
                style = MaterialTheme.typography.subtitle1.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                ),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (unlocked) {
                    "前/后摄像头、实时屏幕、完整截屏已解锁 · 点这里查看开通状态"
                } else {
                    "解锁前/后摄像头、实时屏幕、完整截屏（免费截屏只显示右半边）"
                },
                style = MaterialTheme.typography.body2.copy(
                    color = Color.White.copy(alpha = 0.92f),
                    lineHeight = 19.sp,
                ),
            )
            if (!unlocked) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = inviteDiscountText
                        ?: "邀请好友可减免：邀请一人减 ¥2，邀满 25 人免费开通 · 点这里付款",
                    style = MaterialTheme.typography.body2.copy(
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                    ),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            painter = CoreAppIcons.ChevronRight.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = Color.White,
        )
    }
}

/**
 * 付费页宿主：完整 [PaywallScreen] + 既有客户端接线。
 * 打开时先查本机权益（已开通直接显示已购，不引导重复付款），
 * 再拉邀请减免、刷新未终结的交易号提交记录。
 * [onOpenInvite] 为 null 时付费页内不展示邀请入口按钮（减免明细仍展示）。
 */
@Composable
fun PaywallRoute(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenInvite: (() -> Unit)? = null,
    onUnlockedChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val sessionStore = remember(context) { AccountSessionStore(context.applicationContext) }
    val store = remember(context) { paywallEntitlementStore(context) }
    val deviceId = remember(context) {
        runCatching { DeviceIdentityStore(context.applicationContext).deviceId() }
            .getOrDefault("")
    }
    val accountId = remember(context) {
        runCatching { sessionStore.load()?.accountId }.getOrNull()
    }
    val authTokenProvider = remember(sessionStore) { sessionStore.authTokenProvider() }
    val orderClient = remember(context) { ServerConfig.orderClient(authTokenProvider) }
    val claimClient = remember(context) {
        ServerConfig.claimClient(context.applicationContext, authTokenProvider)
    }
    val inviteClient = remember(context) {
        ServerConfig.inviteClient(context.applicationContext, authTokenProvider)
    }
    val redeemClient = remember(context) {
        ServerConfig.licenseRedeemClient(context.applicationContext, authTokenProvider)
    }

    var state by remember {
        mutableStateOf(
            PaywallUiState(
                config = PaywallConfig(inviteEntryEnabled = onOpenInvite != null),
            ),
        )
    }
    var legalText by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun ownedState(entitlement: Entitlement): PaywallUiState = state.copy(
        entitlement = PaywallEntitlement.Owned(
            order = PaywallOrderInfo(
                orderId = entitlement.orderId,
                provider = PayProvider.WECHAT,
                paidAtText = entitlement.issuedAt.takeIf { it > 0 }?.let {
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(it))
                },
            ),
        ),
    )

    fun applyClaimStatus(result: ClaimStatusResult) {
        state = when (result) {
            is ClaimStatusResult.Confirmed -> {
                onUnlockedChanged(true)
                ownedState(result.entitlement).copy(claimState = ClaimUiState.Confirmed)
            }
            is ClaimStatusResult.Pending -> state.copy(
                claimState = ClaimUiState.Pending(
                    claimId = result.record.claimId,
                    tradeNoMasked = "…" + result.record.tradeNo.takeLast(6),
                ),
            )
            is ClaimStatusResult.Rejected -> state.copy(
                claimState = ClaimUiState.Rejected(
                    result.record.rejectReason ?: "提交未通过，请核对交易单号后重新提交",
                ),
            )
            is ClaimStatusResult.Failed ->
                state.copy(claimState = ClaimUiState.Failed(result.message))
        }
    }

    suspend fun refreshInviteDiscount() {
        state = state.copy(
            inviteDiscount = state.inviteDiscount.copy(isLoading = true, loadFailed = false),
        )
        state = when (val result = inviteClient.fetchStatus(deviceId, accountId)) {
            is InviteStatusResult.Success -> state.copy(
                inviteDiscount = InviteDiscountUiState(
                    invitedCount = result.status.invitedCount,
                    availableDiscountFen = result.status.availableDiscountFen,
                    payableFen = result.status.payableFen,
                    isLoading = false,
                    loadFailed = false,
                ),
            )
            is InviteStatusResult.Failed -> state.copy(
                inviteDiscount = InviteDiscountUiState(isLoading = false, loadFailed = true),
            )
        }
    }

    LaunchedEffect(Unit) {
        // 1) 本机权益：已开通直接已购态；撤销明示；其余未购展示完整付费页。
        val entitlement = withContext(Dispatchers.IO) {
            runCatching { store.loadEntitlementOrNull() }.getOrNull()
        }
        state = when {
            entitlement == null ->
                state.copy(entitlement = PaywallEntitlement.NotOwned)
            entitlement.status == EntitlementStatus.REVOKED ->
                state.copy(
                    entitlement = PaywallEntitlement.Revoked(
                        "权益已被撤销（如退款或虚假交易单号查实封禁），付费功能已停用。" +
                            "如有疑问请联系 JL39023 核对，不要重复付款。",
                    ),
                )
            entitlement.isExpiredAt(System.currentTimeMillis()) ->
                state.copy(entitlement = PaywallEntitlement.NotOwned)
            else -> {
                onUnlockedChanged(true)
                ownedState(entitlement)
            }
        }
        if (state.entitlement is PaywallEntitlement.Owned) return@LaunchedEffect
        // 2) 邀请减免（应付以服务器为准）+ 3) 未终结单号记录自动刷新。
        refreshInviteDiscount()
        val claimResult = runCatching {
            claimClient.refreshSavedClaim(deviceId, accountId, store)
        }.getOrNull()
        if (claimResult != null) applyClaimStatus(claimResult)
    }

    // 回调与 PaywallActions.onClose 同名，先别名避免成员内递归调用自己。
    val closeRoute = onClose
    val actions = remember(state, deviceId, accountId) {
        object : PaywallActions {
            override fun onPay(provider: PayProvider) {
                // 官方商户支付未开通（无营业执照）：不假装能付，引导收款码+单号。
                state = state.copy(
                    orderState = PaywallOrderState.Failed(
                        "微信/支付宝官方支付暂未开通。请扫本页收款码付款后提交交易单号自动开通，或用激活码兑换。",
                        canRetry = false,
                    ),
                )
            }

            override fun onProviderSelected(provider: PayProvider) {
                state = state.copy(selectedProvider = provider, claimChannel = provider)
            }

            override fun onAgreementCheckedChange(checked: Boolean) {
                state = state.copy(agreementChecked = checked)
            }

            override fun onRetry() = onPay(state.selectedProvider)

            override fun onCodeInputChange(raw: String) {
                state = state.copy(
                    codeInput = formatActivationCode(raw),
                    codeState = ActivationCodeState.Idle,
                )
            }

            override fun onRedeemCode() {
                val account = accountId
                if (account.isNullOrBlank()) {
                    state = state.copy(
                        codeState = ActivationCodeState.Failed(
                            "请先登录账号再兑换激活码；已付款可改用交易单号提交开通。",
                        ),
                    )
                    return
                }
                state = state.copy(codeState = ActivationCodeState.Redeeming)
                scope.launch {
                    state = when (val result = redeemClient.redeem(
                        state.codeInput, deviceId, account, store,
                    )) {
                        is RedeemResult.Success -> {
                            onUnlockedChanged(true)
                            ownedState(result.entitlement)
                                .copy(codeState = ActivationCodeState.Success)
                        }
                        is RedeemResult.Failed -> state.copy(
                            codeState = when (result.kind) {
                                RedeemFailureKind.ALREADY_REDEEMED ->
                                    ActivationCodeState.AlreadyRedeemed
                                RedeemFailureKind.RATE_LIMITED ->
                                    ActivationCodeState.RateLimited(
                                        "${((result.retryAfterMs ?: 0) + 999) / 1000} 秒后",
                                    )
                                else -> ActivationCodeState.Failed(result.message)
                            },
                        )
                    }
                }
            }

            override fun onClaimChannelSelected(channel: PayProvider) {
                state = state.copy(claimChannel = channel, selectedProvider = channel)
            }

            override fun onClaimTradeNoChange(raw: String) {
                state = state.copy(
                    claimTradeNoInput = raw,
                    claimState = if (state.claimState is ClaimUiState.Rejected ||
                        state.claimState is ClaimUiState.Failed
                    ) {
                        ClaimUiState.Idle
                    } else {
                        state.claimState
                    },
                )
            }

            override fun onClaimPaidAtChange(paidAtMs: Long) {
                state = state.copy(claimPaidAtMs = paidAtMs)
            }

            override fun onOpenInvite() {
                onOpenInvite?.invoke()
            }

            override fun onFreeActivate() {
                state = state.copy(freeActivateState = FreeActivateUiState.Activating)
                scope.launch {
                    state = when (val result = inviteClient.freeActivate(
                        deviceId, accountId, orderClient, store,
                    )) {
                        is InviteFreeActivateResult.Success -> {
                            onUnlockedChanged(true)
                            ownedState(result.entitlement)
                                .copy(freeActivateState = FreeActivateUiState.Success)
                        }
                        is InviteFreeActivateResult.Failed -> state.copy(
                            freeActivateState = FreeActivateUiState.Failed(result.message),
                        )
                    }
                }
            }

            override fun onSubmitClaim() {
                state = state.copy(claimState = ClaimUiState.Submitting)
                scope.launch {
                    val channel = if (state.claimChannel == PayProvider.ALIPAY) {
                        BillingPayProvider.ALIPAY
                    } else {
                        BillingPayProvider.WECHAT
                    }
                    when (val result = claimClient.submit(
                        channel = channel,
                        rawTradeNo = state.claimTradeNoInput,
                        paidAtMs = state.claimPaidAtMs ?: System.currentTimeMillis(),
                        deviceId = deviceId,
                        accountId = accountId,
                        store = store,
                        amountFen = state.inviteDiscount.clampedPayableFen,
                    )) {
                        is ClaimSubmitResult.Failed ->
                            state = state.copy(claimState = ClaimUiState.Failed(result.message))
                        is ClaimSubmitResult.Submitted -> {
                            val entitlement = result.entitlement
                            state = when {
                                entitlement != null -> {
                                    onUnlockedChanged(true)
                                    ownedState(entitlement)
                                        .copy(claimState = ClaimUiState.Confirmed)
                                }
                                result.record.status == ClaimStatus.REJECTED -> state.copy(
                                    claimState = ClaimUiState.Rejected(
                                        result.record.rejectReason
                                            ?: "提交未通过，请核对交易单号后重新提交",
                                    ),
                                )
                                else -> state.copy(
                                    claimState = ClaimUiState.Pending(
                                        claimId = result.record.claimId,
                                        tradeNoMasked = "…" + result.record.tradeNo.takeLast(6),
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            override fun onRefreshClaimStatus() {
                state = state.copy(claimState = ClaimUiState.Checking)
                scope.launch {
                    val result = runCatching {
                        claimClient.refreshSavedClaim(deviceId, accountId, store)
                    }.getOrNull()
                    if (result != null) {
                        applyClaimStatus(result)
                    } else {
                        state = state.copy(
                            claimState = ClaimUiState.Failed(
                                "本机没有待确认的提交记录；如已付款，请重新提交交易单号或联系 JL39023。",
                            ),
                        )
                    }
                }
            }

            override fun onOpenPurchaseLink(link: PurchaseLink) {
                val url = state.config.urlOf(link)
                if (url.isNullOrBlank()) {
                    Toast.makeText(context, "该购买渠道还没上架", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }.onFailure {
                        Toast.makeText(context, "打不开链接，请稍后重试", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            override fun onCopyContact(kind: ContactKind) {
                val value = when (kind) {
                    ContactKind.WECHAT_ID -> state.config.wechatId
                    ContactKind.QQ -> state.config.qqNumber
                }
                if (!value.isNullOrBlank()) {
                    clipboard.setText(AnnotatedString(value))
                    Toast.makeText(context, "已复制${kind.label}：$value", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onRestorePurchase() {
                val account = accountId
                if (account.isNullOrBlank()) {
                    state = state.copy(
                        restoreMessage = "请先登录账号再恢复权益；本机已开通的权益不受影响。",
                    )
                    return
                }
                state = state.copy(isRestoring = true, restoreMessage = null)
                scope.launch {
                    state = when (val result = orderClient.restorePurchase(deviceId, account, store)) {
                        is RestoreResult.Restored -> {
                            onUnlockedChanged(true)
                            ownedState(result.entitlement).copy(
                                isRestoring = false,
                                restoreMessage = "已恢复开通，完整功能可正常使用。",
                            )
                        }
                        RestoreResult.NotPurchased -> state.copy(
                            isRestoring = false,
                            restoreMessage = "这个账号下没查到已开通记录；如已付款，请提交交易单号或联系 JL39023。",
                        )
                        RestoreResult.Revoked -> state.copy(
                            isRestoring = false,
                            entitlement = PaywallEntitlement.Revoked(
                                "权益已被撤销（如退款或虚假交易单号查实封禁），付费功能已停用。" +
                                    "如有疑问请联系 JL39023 核对，不要重复付款。",
                            ),
                        )
                        is RestoreResult.Failed -> state.copy(
                            isRestoring = false,
                            restoreMessage = result.message,
                        )
                    }
                }
            }

            override fun onOpenTerms() {
                legalText = "用户协议" to
                    "¥50 为一次性解锁本机摄像头、实时屏幕与完整截屏功能使用权，长期有效、无自动续费。" +
                    "付费不等于对方同意查看：每次查看仍须对方在弹窗中同意，敏感内容屏蔽照常生效。" +
                    "提交虚假交易单号查实将封禁权益且不予退款。"
            }

            override fun onOpenPrivacy() {
                legalText = "隐私政策" to
                    "付款交易单号只用于开通与事后核查；权益令牌只存本机加密存储。" +
                    "互通查看内容在对方同意下传输，保存与否由对方的保存同意决定。"
            }

            override fun onStartUsing() = closeRoute()

            override fun onClose() = closeRoute()
        }
    }

    PaywallScreen(state = state, actions = actions, modifier = modifier)

    legalText?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { legalText = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = { legalText = null }) { Text("知道了") }
            },
        )
    }
}
