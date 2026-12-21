package app.paralino.android.interop.ui.invite

import app.paralino.android.utils.L10n

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.widget.Toast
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
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.qr.QrCodeImage
import app.paralino.android.interop.ui.qr.QrInviteCodec
import app.paralino.android.interop.ui.qr.QrScanDialog
import app.paralino.android.interop.ui.CopyableText
import app.paralino.android.interop.ui.InteropErrorBanner
import app.paralino.android.interop.ui.InteropPrimaryButton
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.billing.InviteDetailUiItem
import app.paralino.android.interop.ui.billing.PAYWALL_PRICE_TEXT
import app.paralino.android.interop.ui.billing.formatFenText
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.utils.MY_LOVE_DOWNLOAD_URL
import app.paralino.core.utils.myLoveShareText
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 邀请好友减免页（My Love 付费 ¥50 的邀请减免）。
 *
 * 规则定版：邀请一人减 ¥2，减免不封顶，邀满 25 人减 ¥50、应付为 0
 * 免费开通；一机一码；被邀请人完成配对后才计入已邀请人数与减免
 * （只注册未配对不计，防刷）。邀请页显示进度「已邀 N/25 人」。
 * 减免只影响付费金额，不改变对方授权（首次弹窗同意一次开通全部
 * 12 项 + 保存，之后不再逐项弹应用同意窗，关闭/撤销后需重新授权，
 * 截屏/实时屏幕仍每次系统确认、通话每次亲手接听）/ 敏感内容屏蔽。
 * 与手机号绑定设备严格区分：邀请码（ML 开头）只用于减免，
 * 绑定对方设备在 ui/bind/BindDeviceScreen 输入对方手机号、
 * 对方确认后绑定，不用邀请码；本页「绑定邀请码」指绑定减免关系，
 * 不是绑定设备。
 *
 * 无状态 Composable：状态经 [InviteUiState] 下发（上层用 billing/
 * InviteClient 拉 GET /invite/my-code + /invite/status 后映射），
 * 动作经 [InviteActions] 上报；复制 / 系统分享是纯 UI 副作用，
 * 本页内直接完成（同付费墙收款码保存到相册的做法），不经上层。
 *
 * 填写邀请码接线点：fork 内没有 interop 自己的注册页（登录走原作者
 * Appwrite 流程），故本页含「填写邀请码」区供已注册用户补填；
 * 注册 / 配对页接入时复用 [InviteCodeInputSection]，把填好的码经
 * InviteClient.savePendingInviteCode 暂存，注册请求带 inviteCode
 * 字段提交，成功后 clearPendingInviteCode。绑定后不可改，UI 明示。
 */

/** 邀请减免规则文案常量（与 billing/InviteClient 的分值一致，改规则两处同步）。 */
const val INVITE_DISCOUNT_PER_PERSON_TEXT: String = "¥2"

/** 免费开通所需邀请人数：25 人 × ¥2 = ¥50（原价减满）。 */
const val INVITE_FREE_ACTIVATE_COUNT: Int = 25

/** 邀请页加载状态。Loaded 的金额均为分，以服务器返回为准。 */
sealed interface InviteLoadState {
    data object Loading : InviteLoadState

    data class Loaded(
        /** 我的邀请码（服务器原样，复制 / 分享用此值）。 */
        val myCode: String,
        /** 已达标人数（对方完成配对后计入，每人减 ¥2）；进度用此值。 */
        val invitedCount: Int = 0,
        /** 绑定总数（含待配对与不计入）。 */
        val totalInvitedCount: Int = 0,
        /** 已注册待完成配对人数（暂未减免）。 */
        val pendingCount: Int = 0,
        /** 不计入人数。 */
        val disqualifiedCount: Int = 0,
        /** 脱敏邀请明细（新注册在前）。 */
        val details: List<InviteDetailUiItem> = emptyList(),
        /** 可用减免分，0 = 暂无减免。 */
        val availableDiscountFen: Long = 0L,
        /** 应付分（原价 ¥50 减减免，钳制 0..5000；0 = 可免费开通）。 */
        val payableFen: Long = 5000L,
        /** 本机已绑定的好友邀请码；只知已绑不知码时为 null 且 [hasBoundInviter] 为 true。 */
        val boundInviteCode: String? = null,
        val hasBoundInviter: Boolean = false,
    ) : InviteLoadState {
        val hasDiscount: Boolean get() = availableDiscountFen > 0

        /** 进度展示人数钳制到 25。 */
        val progressCount: Int
            get() = invitedCount.coerceIn(0, INVITE_FREE_ACTIVATE_COUNT)

        /** 还差几位达标好友免费开通（按当前应付推算，每人减 ¥2）。 */
        val invitesToFree: Int
            get() = if (payableFen <= 0L) {
                0
            } else {
                ((payableFen + 199L) / 200L).toInt()
            }
    }

    data class Failed(val message: String) : InviteLoadState
}

/** 填写 / 绑定邀请码状态机。 */
sealed interface InviteBindUiState {
    data object Idle : InviteBindUiState
    data object Binding : InviteBindUiState

    /** 绑定成功（随后 loadState 应刷新为已绑，输入区让位给已绑展示）。 */
    data class Bound(val boundCode: String) : InviteBindUiState

    data class Failed(val message: String) : InviteBindUiState
}

data class InviteUiState(
    val loadState: InviteLoadState = InviteLoadState.Loading,
    /** 填写邀请码输入框文本（上层可规范化后回填，也可原样保留粘贴内容）。 */
    val bindInput: String = "",
    val bindState: InviteBindUiState = InviteBindUiState.Idle,
) {
    /** 绑定按钮可用：格式预检通过 + 非绑定中 + 尚未绑定。 */
    val canBind: Boolean
        get() {
            // 注册 / 配对页复用填写区时 loadState 可能不是 Loaded，同样允许提交；
            // 邀请页已绑状态由 hasBoundInviter 拦截。
            val loaded = loadState as? InviteLoadState.Loaded
            return loaded?.hasBoundInviter != true &&
                bindState !is InviteBindUiState.Binding &&
                bindState !is InviteBindUiState.Bound &&
                isWellFormedInviteInput(bindInput)
        }
}

/** 邀请码输入规范化（去空白 / 连字符、转大写），与 billing/InviteClient 口径一致。 */
fun normalizeInviteInput(raw: String): String =
    raw.replace(Regex("[\\s\\u3000\\-]"), "").uppercase()

/** 输入格式预检：规范化后 4–32 位字母数字，只拦明显填错。 */
fun isWellFormedInviteInput(raw: String): Boolean {
    val code = normalizeInviteInput(raw)
    return code.length in 4..32 && code.all { it in 'A'..'Z' || it in '0'..'9' }
}

interface InviteActions {
    fun onBack()

    /** 重新拉取我的邀请码与邀请状态（加载失败重试 / 下拉刷新均走此回调）。 */
    fun onRefresh()

    fun onBindInputChange(raw: String)

    /**
     * 提交绑定邀请码：上层调 InviteClient.bindInviteCode，
     * 结果经 [InviteBindUiState] 回流；成功后刷新 loadState 为已绑。
     */
    fun onBindSubmit()
}

@Composable
fun InviteScreen(
    state: InviteUiState,
    actions: InviteActions,
    modifier: Modifier = Modifier,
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
                    text = L10n.t("邀请好友减免"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.tp(L10n.t("邀请一人减 "), (INVITE_DISCOUNT_PER_PERSON_TEXT), L10n.t(" · 邀满 "), (INVITE_FREE_ACTIVATE_COUNT), L10n.t(" 人免费开通")),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        InviteBindDistinctionBanner()
        Spacer(Modifier.height(16.dp))

        when (val load = state.loadState) {
            is InviteLoadState.Loading -> InviteLoadingCard()
            is InviteLoadState.Failed -> {
                InteropErrorBanner(text = load.message, onRetry = actions::onRefresh)
                Spacer(Modifier.height(16.dp))
                InviteRulesCard()
            }
            is InviteLoadState.Loaded -> {
                MyInviteCodeCard(code = load.myCode)
                Spacer(Modifier.height(16.dp))
                InviteStatsCard(load = load)
                Spacer(Modifier.height(16.dp))
                InviteDetailsCard(load = load)
                Spacer(Modifier.height(16.dp))
                InviteRulesCard()
                Spacer(Modifier.height(16.dp))
                InviteCodeInputSection(state = state, actions = actions)
            }
        }
    }
}

/** 邀请 / 绑定区分横幅（定版文案，不得弱化）：邀请码只减免，绑定用手机号。 */
@Composable
private fun InviteBindDistinctionBanner() {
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
            text = L10n.t("邀请码（ML 开头）只用于付费减免，不能绑定设备；") +
                L10n.t("要绑定对方设备，请到「绑定对方设备」输入对方手机号，") +
                L10n.t("对方确认后才绑上，绑定不用邀请码。"),
            style = MaterialTheme.typography.body2.copy(
                lineHeight = 20.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
            ),
        )
    }
}

/** 我的邀请码卡：大字展示 + 一键复制 + 系统分享 + 下载链接明示可复制。 */
@Composable
private fun MyInviteCodeCard(code: String) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 8.dp, shape = RoundedCornerShape(20.dp), spotColor = AppColors.accent)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.5.dp,
                color = AppColors.accent.copy(alpha = 0.55f),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = CoreAppIcons.PersonAdd.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = L10n.t("我的邀请码"),
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(14.dp))
        // 邀请码大字长按直接复制（与下方按钮同值），
        // 复制失败提示里的「长按手动复制」才真能用。
        CopyableText(
            text = code,
            copyLabel = L10n.t("邀请码"),
            style = MaterialTheme.typography.h4.copy(
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 3.sp,
                color = interopAccentContent(),
            ),
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = L10n.tp(L10n.t("好友注册时填这个 ML 开头的邀请码，完成配对后你减 "), (INVITE_DISCOUNT_PER_PERSON_TEXT), "。") +
                L10n.t("邀请码只算减免，不用来绑定设备。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InteropPrimaryButton(
                text = L10n.t("复制邀请码"),
                onClick = { copyInviteCode(context, code) },
                modifier = Modifier.weight(1f),
                icon = CoreAppIcons.ContentCopy.asPainterResource(),
            )
            InteropSecondaryButton(
                text = L10n.t("分享给好友"),
                onClick = { shareInviteCode(context, code) },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(14.dp))
        // 邀请链接二维码：好友用本应用扫码即可自动填码，
        // 不用手输；二维码内容就是邀请链接（mylove://invite）。
        QrCodeImage(
            content = QrInviteCodec.friendInviteContent(code),
            size = 180.dp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = L10n.t("让好友打开 My Love「邀请好友减免」页扫这个码，邀请码自动填好"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        // 下载链接明示可复制（任务 H）：点按整行复制链接，
        // 与「分享给好友」文案里的链接是同一个。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .border(
                    1.dp,
                    AppColors.accent.copy(alpha = 0.35f),
                    RoundedCornerShape(14.dp),
                )
                .clickable { copyDownloadUrl(context) }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = CoreAppIcons.ContentCopy.asPainterResource(),
                contentDescription = L10n.t("复制下载链接"),
                modifier = Modifier.size(20.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("下载链接（点按复制，分享文案已含此链接）"),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
                // 链接长按复制链接本身；点按整行复制不变。
                CopyableText(
                    text = MY_LOVE_DOWNLOAD_URL,
                    copyLabel = L10n.t("下载链接"),
                    onClick = { copyDownloadUrl(context) },
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = interopAccentContent(),
                    ),
                )
            }
        }
    }
}

/** 已邀请人数 / 可用减免 / 应付金额三格统计。 */
@Composable
private fun InviteStatsCard(load: InviteLoadState.Loaded) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            InviteStatCell(
                label = L10n.t("邀请进度"),
                value = L10n.tp((load.progressCount), " / ", (INVITE_FREE_ACTIVATE_COUNT), L10n.t(" 人")),
                modifier = Modifier.weight(1f),
            )
            InviteStatCell(
                label = L10n.t("可用减免"),
                value = formatFenText(load.availableDiscountFen),
                modifier = Modifier.weight(1f),
            )
            InviteStatCell(
                label = L10n.t("应付金额"),
                value = formatFenText(load.payableFen),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = when {
                load.payableFen <= 0L ->
                    L10n.tp(L10n.t("已邀 "), (load.invitedCount), "/", (INVITE_FREE_ACTIVATE_COUNT), L10n.t(" 人，")) +
                        L10n.tp(L10n.t("已减满 "), (PAYWALL_PRICE_TEXT), L10n.t("，应付 ¥0，去付费墙点「免费开通」即可。"))
                load.hasDiscount ->
                    L10n.tp(L10n.t("已邀达标 "), (load.invitedCount), L10n.t(" 人")) +
                        (if (load.pendingCount > 0) {
                            L10n.tp(L10n.t("，另有 "), (load.pendingCount), L10n.t(" 人已注册待完成配对"))
                        } else {
                            ""
                        }) +
                        L10n.tp(L10n.t("；原价 "), (PAYWALL_PRICE_TEXT), L10n.t("，已减 "), (formatFenText(load.availableDiscountFen)), "，") +
                        L10n.tp(L10n.t("付费时按应付 "), (formatFenText(load.payableFen)), L10n.t(" 付款，")) +
                        L10n.tp(L10n.t("还差 "), (load.invitesToFree), L10n.t(" 人免费开通。"))
                else ->
                    L10n.tp(L10n.t("已邀达标 "), (load.invitedCount), L10n.t(" 人")) +
                        (if (load.pendingCount > 0) {
                            L10n.tp(L10n.t("，另有 "), (load.pendingCount), L10n.t(" 人已注册待完成配对，达标后每人减 "), (INVITE_DISCOUNT_PER_PERSON_TEXT))
                        } else {
                            L10n.t("，暂无减免")
                        }) +
                        L10n.tp(L10n.t("。还差 "), (load.invitesToFree), L10n.t(" 人免费开通。"))
            },
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
    }
}

@Composable
private fun InviteStatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.h6.copy(
                fontWeight = FontWeight.Bold,
                color = interopAccentContent(),
            ),
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
    }
}

/**
 * 脱敏邀请明细：每位通过邀请码注册的好友一行（脱敏标签 + 状态 +
 * 日期），不展示对方账号/设备信息；新注册在前。
 */
@Composable
private fun InviteDetailsCard(load: InviteLoadState.Loaded) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Text(
            text = L10n.tp(L10n.t("邀请明细（脱敏，共 "), (load.totalInvitedCount), L10n.t(" 人）")),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(8.dp))
        if (load.details.isEmpty()) {
            Text(
                text = L10n.t("暂无好友通过你的邀请码注册。好友注册并完成配对后，") +
                    L10n.tp(L10n.t("这里会逐条显示，应付同步减少 "), (INVITE_DISCOUNT_PER_PERSON_TEXT), "。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        } else {
            load.details.forEach { detail ->
                val dateMs = detail.qualifiedAtMs ?: detail.boundAtMs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = detail.maskedLabel,
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                        if (dateMs != null) {
                            Text(
                                text = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                                    .format(Date(dateMs)),
                                style = MaterialTheme.typography.body2.copy(
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                                ),
                            )
                        }
                    }
                    Text(
                        text = detail.statusText,
                        style = MaterialTheme.typography.body2.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = interopAccentContent(),
                        ),
                    )
                }
            }
            if (load.totalInvitedCount > load.details.size) {
                Text(
                    text = L10n.tp(L10n.t("明细只显示最近 "), (load.details.size), L10n.t(" 条，人数与减免以服务器统计为准。")),
                    style = MaterialTheme.typography.body2.copy(
                        fontSize = 12.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
    }
}

/** 规则说明（定版文案，防刷口径与服务器一致，不得弱化）。 */
@Composable
private fun InviteRulesCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Text(
            text = L10n.t("减免规则"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(10.dp))
        listOf(
            L10n.t("邀请码（ML 开头）只用于付费减免，不能绑定设备；绑定对方设备请用手机号查找、对方确认。"),
            L10n.tp(L10n.t("邀请一人减 "), (INVITE_DISCOUNT_PER_PERSON_TEXT), L10n.t("，减免不封顶；")) +
                L10n.tp(L10n.t("邀满 "), (INVITE_FREE_ACTIVATE_COUNT), L10n.t(" 人减 "), (PAYWALL_PRICE_TEXT), L10n.t("，应付为 0，免费开通。")),
            L10n.t("好友填你的邀请码并完成配对后，才计入已邀请人数；只注册、未配对不计。"),
            L10n.t("一台手机只能绑定一个邀请码，绑定后不能更改；不能填自己的邀请码。"),
            L10n.t("同一台手机重复注册、自己邀请自己等刷减免行为不计入，查实将取消减免。"),
            L10n.t("减免只减少付费金额，不等于对方同意查看：对方第一次使用、首次申请时弹窗授权，点「同意」一次开通全部 12 项功能和保存；之后申请直接进入、不再逐项弹应用同意窗。逐项关闭或撤销后该项需重新授权；截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。敏感内容屏蔽照常生效。"),
            L10n.t("截屏免费半屏不受影响，付费后完整显示。"),
        ).forEach { rule ->
            Row(modifier = Modifier.padding(vertical = 3.dp)) {
                Text(
                    text = "·",
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.Bold,
                        color = interopAccentContent(),
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = rule,
                    style = MaterialTheme.typography.body2.copy(
                        lineHeight = 19.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                    ),
                )
            }
        }
    }
}

/**
 * 填写邀请码区（可选填）：邀请页补填与注册 / 配对页接入共用。
 * 已绑定时只展示已绑状态，不再给输入框（绑定后不可改）。
 */
@Composable
fun InviteCodeInputSection(
    state: InviteUiState,
    actions: InviteActions,
    modifier: Modifier = Modifier,
) {
    val load = state.loadState as? InviteLoadState.Loaded
    val bindState = state.bindState
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(20.dp),
    ) {
        Text(
            text = L10n.t("补填好友的邀请码（注册时没填的在这里补）"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = L10n.t("注册时没填邀请码不要紧，现在补填一样算减免，步骤：") +
                L10n.t("① 让邀请你的好友打开他的「邀请好友减免」页；") +
                L10n.t("② 点下方「扫码填邀请码」扫他的二维码，或粘贴他发的 ML 开头邀请码；") +
                L10n.t("③ 核对无误点「绑定邀请码」。绑定后不能更改，一台手机只能绑一个；") +
                L10n.t("没有邀请人可不填。这里填的不是绑定设备的手机号，绑定设备请到「绑定对方设备」。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
        Spacer(Modifier.height(14.dp))

        val boundCode = (bindState as? InviteBindUiState.Bound)?.boundCode
            ?: load?.boundInviteCode
        if (load?.hasBoundInviter == true || bindState is InviteBindUiState.Bound) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = CoreAppIcons.CheckCircle.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = interopAccentContent(),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (boundCode != null) {
                        L10n.tp(L10n.t("已绑定邀请码 "), (boundCode), L10n.t("，不能更改。"))
                    } else {
                        L10n.t("已绑定好友的邀请码，不能更改。")
                    },
                    style = MaterialTheme.typography.body2.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            return@Column
        }

        OutlinedTextField(
            value = state.bindInput,
            onValueChange = actions::onBindInputChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            enabled = bindState !is InviteBindUiState.Binding,
            singleLine = true,
            label = { Text(L10n.t("好友的邀请码")) },
            placeholder = { Text(L10n.t("粘贴好友发你的邀请码")) },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                keyboardType = KeyboardType.Ascii,
                autoCorrect = false,
            ),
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
        Spacer(Modifier.height(12.dp))

        when (bindState) {
            is InviteBindUiState.Binding -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = interopAccentContent(),
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = L10n.t("正在绑定…"),
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
            is InviteBindUiState.Failed -> {
                InteropErrorBanner(text = bindState.message)
                Spacer(Modifier.height(12.dp))
            }
            is InviteBindUiState.Idle, is InviteBindUiState.Bound -> Unit
        }

        var showScanner by remember { mutableStateOf(false) }
        var scanMessage by remember { mutableStateOf<String?>(null) }
        if (showScanner) {
            QrScanDialog(
                title = L10n.t("扫好友的邀请二维码"),
                hint = L10n.t("把好友「邀请好友减免」页的二维码放进框里，扫到后自动填码"),
                onDismiss = { showScanner = false },
                onScanned = { raw ->
                    showScanner = false
                    val code = QrInviteCodec.extractFriendCode(raw)
                    if (code != null) {
                        scanMessage = null
                        actions.onBindInputChange(code)
                    } else {
                        scanMessage =
                            L10n.t("扫到的不是好友邀请码（ML 开头），请确认扫的是好友的邀请二维码，或手动粘贴邀请码。")
                    }
                },
            )
        }
        scanMessage?.let { text ->
            InteropErrorBanner(text = text)
            Spacer(Modifier.height(12.dp))
        }
        InteropSecondaryButton(
            text = L10n.t("扫码填邀请码"),
            onClick = { showScanner = true },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        InteropPrimaryButton(
            text = if (bindState is InviteBindUiState.Binding) L10n.t("正在绑定…") else L10n.t("绑定邀请码"),
            onClick = actions::onBindSubmit,
            enabled = state.canBind,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.bindInput.isNotEmpty() && !isWellFormedInviteInput(state.bindInput)) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("邀请码还没填完整或格式不对，可直接粘贴好友发的整串邀请码。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        }
    }
}

@Composable
private fun InviteLoadingCard() {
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
            text = L10n.t("正在加载邀请码…"),
            style = MaterialTheme.typography.body2.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}

/** 一键复制邀请码到剪贴板并 Toast 反馈（邀请码不是密钥，可明文复制）。 */
private fun copyInviteCode(context: Context, code: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null) {
        Toast.makeText(context, L10n.t("复制失败，请长按邀请码手动复制"), Toast.LENGTH_SHORT).show()
        return
    }
    clipboard.setPrimaryClip(ClipData.newPlainText(L10n.t("My Love 邀请码"), code))
    Toast.makeText(context, L10n.t("邀请码已复制"), Toast.LENGTH_SHORT).show()
}

/** 一键复制下载链接到剪贴板并 Toast 反馈。 */
private fun copyDownloadUrl(context: Context) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null) {
        Toast.makeText(context, L10n.t("复制失败，请长按链接手动复制"), Toast.LENGTH_SHORT).show()
        return
    }
    clipboard.setPrimaryClip(ClipData.newPlainText(L10n.t("My Love 下载链接"), MY_LOVE_DOWNLOAD_URL))
    Toast.makeText(context, L10n.t("下载链接已复制"), Toast.LENGTH_SHORT).show()
}

/** 系统分享邀请文案（含下载链接；只承诺邀请方减免，不虚构被邀请人优惠）。 */
private fun shareInviteCode(context: Context, code: String) {
    val text = myLoveShareText(
        L10n.t("邀请你一起用 My Love（第一次申请时弹窗授权，点「同意」一次开通全部 12 项功能和保存，之后可直接互看位置、屏幕与摄像头，不再逐项弹应用同意窗；逐项关闭或撤销后该项需重新授权，截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听）。") +
            L10n.tp(L10n.t("注册时填写我的邀请码："), (code), L10n.t("（ML 开头，只用于付费减免），")) +
            L10n.t("完成配对后我可获得减免。绑定设备不用邀请码，用手机号查找、对方确认。")
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, L10n.t("分享邀请码")))
    }.onFailure {
        Toast.makeText(context, L10n.t("没有可用的分享应用，请复制邀请码发给好友"), Toast.LENGTH_SHORT).show()
    }
}

private val previewInviteActions = object : InviteActions {
    override fun onBack() = Unit
    override fun onRefresh() = Unit
    override fun onBindInputChange(raw: String) = Unit
    override fun onBindSubmit() = Unit
}

@Preview(name = "邀请页 · 有减免浅色", showBackground = true, heightDp = 1200)
@Composable
private fun InvitePreviewLoaded() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            InviteScreen(
                state = InviteUiState(
                    loadState = InviteLoadState.Loaded(
                        myCode = "ML8K2P9Q",
                        invitedCount = 5,
                        totalInvitedCount = 6,
                        pendingCount = 1,
                        details = listOf(
                            InviteDetailUiItem(
                                maskedLabel = L10n.t("好友 A1B2"),
                                status = "bound",
                                boundAtMs = 1765670400000L,
                            ),
                            InviteDetailUiItem(
                                maskedLabel = L10n.t("好友 C3D4"),
                                status = "qualified",
                                boundAtMs = 1765584000000L,
                                qualifiedAtMs = 1765670400000L,
                                rewardFen = 200L,
                            ),
                        ),
                        availableDiscountFen = 1000L,
                        payableFen = 4000L,
                    ),
                ),
                actions = previewInviteActions,
            )
        }
    }
}

@Preview(
    name = "邀请页 · 已绑定深色",
    showBackground = true,
    heightDp = 1200,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun InvitePreviewBoundDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            InviteScreen(
                state = InviteUiState(
                    loadState = InviteLoadState.Loaded(
                        myCode = "ML8K2P9Q",
                        invitedCount = 0,
                        boundInviteCode = "FRIEND01",
                        hasBoundInviter = true,
                    ),
                ),
                actions = previewInviteActions,
            )
        }
    }
}

@Preview(name = "邀请页 · 加载失败", showBackground = true, heightDp = 800)
@Composable
private fun InvitePreviewFailed() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            InviteScreen(
                state = InviteUiState(
                    loadState = InviteLoadState.Failed(L10n.t("网络连接失败，请检查网络后重试")),
                ),
                actions = previewInviteActions,
            )
        }
    }
}
