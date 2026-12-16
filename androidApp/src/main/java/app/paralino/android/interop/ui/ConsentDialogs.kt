package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.paralino.android.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 互通确认弹窗：发起请求（底部弹窗）+ 收到请求（确认弹窗）+ 结果告知（拒绝/过期）。
 *
 * 一次同意全功能（文案精简，不再大段说明）：
 * - 发起：请求一律申请保存；对方点一次「同意」即同意全部功能 + 保存，
 *   之后不再逐项弹窗（设置里可逐项关闭或撤销）；
 * - 互惠（阶段46-C）：发起即视为同意对方查看自己，对方同意后
 *   双方可互相查看全部已授权功能并保存，申请方手机自动签发
 *   互惠授权；发起弹窗、同意弹窗与法律告知三处明示，双方都
 *   可在共享设置逐项关闭或撤销，关后对方立即不能看该项；
 * - 接收：弹窗一句明示「一次同意全部功能+保存，设置可关」，同意/拒绝
 *   同等醒目，拒绝不藏；已有部分/限时/验签不过的旧授权，同意时
 *   一并补齐十二项全开（否则未开项每次弹窗）；未命中原因经
 *   [IncomingConsentDialogContent.standingDiag] 小字明示；
 * - 安卓系统弹窗仍按系统规则：截屏/屏幕每次会话弹系统确认，摄像头/
 *   麦克风等首次弹系统权限——弹窗里一句小字说明，不假装能免；
 * - 风险告知（任务3）：相册/截屏/实时屏幕/摄像头/麦克风五类功能，
 *   发起弹窗、互惠确认与收到请求弹窗都展示 [ConsentRiskNotice]
 *   逐功能差异化文案——对方可看什么、可保存什么、互惠后对方也
 *   可看自己、敏感打码的边界（相册查看/摄像头/麦克风不打码，
 *   屏幕类打码非 100%）、可逐项关闭撤销但已保存副本不自动删除、
 *   软件外拍照录制无法阻止。文案在 strings_mylove.xml 中英双份，
 *   口径须与真实实现一致（相册存库默认打码、摄像头/屏幕录制无
 *   声音、麦克风暂无应用内录音保存入口），不夸大不缩小；
 * - 高敏感二次确认：相册/前置摄像头/后置摄像头/实时屏幕/截屏
 *   第一次申请（进首次同意弹窗）时，即便点「同意」也不立即
 *   开始，先弹二次确认逐项明示对方会获得什么具体内容、可能
 *   保存什么、风险与如何关闭/撤销（复用 [ConsentRiskNotice]
 *   + [InteropOptOutNote]）；二次确认后才走原同意流程（开通/
 *   补齐长期授权口径不变），取消/点外侧/返回只回上一步，
 *   不开始、不开通授权、不回拒绝回执，申请方仍是「暂未同意，
 *   请等待」，到期未处理只算过期。长期授权命中免弹的后续
 *   申请不加二次确认，与首次同意一次开通口径一致；
 * - 拒绝 / 过期用独立结果弹窗明确告知，不静默消失；保存是否获准明示。
 *   禁止静默录制/保存：保存权限来自对方这次明示同意或其设置开关。
 *
 * 全部无状态：理由文本由调用方持有并传入。有效期/保存开关参数保留兼容
 * 旧调用方，界面上不再展示选择（同意即全功能+保存）。
 */

/** 授权有效期选项（接收方在同意前选择）。[durationMillis] 供上层生成 ConsentGrant.expiresAt。 */
enum class ConsentDurationOption(val label: String, val durationMillis: Long) {
    THIS_SESSION(L10n.t("仅本次"), 30 * 60 * 1000L),
    FIFTEEN_MINUTES(L10n.t("15 分钟"), 15 * 60 * 1000L),
    ONE_HOUR(L10n.t("1 小时"), 60 * 60 * 1000L),
    TODAY(L10n.t("今天内"), 12 * 60 * 60 * 1000L),
}

/** 弹窗顶部的大图标徽章：accent 渐变圆 + 白色图标。 */
@Composable
private fun ConsentIconBadge(feature: InteropFeature, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(
                brush = androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(AppColors.accent, AppColors.accentDark),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = feature.iconPainter(),
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = Color.White,
        )
    }
}


/**
 * 互通关闭说明（申请/同意/已同意弹窗共用，文案接
 * strings_mylove.xml 中英随语言切换）：明示不想被对方
 * 查看某些内容时，可在「设置 → 长期授权管理」或共享
 * 设置里的「互通开关」逐项关闭，关后对方立即不能再看。
 */
@Composable
private fun InteropOptOutNote() {
    Spacer(Modifier.height(10.dp))
    Text(
        text = stringResource(R.string.mylove_interop_optout_note),
        style = MaterialTheme.typography.body2.copy(
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            fontWeight = FontWeight.SemiBold,
            lineHeight = 20.sp,
        ),
        textAlign = TextAlign.Center,
    )
}

/**
 * 设备状态类别边界小字（发起/同意弹窗共用）：设备状态只回
 * 前台应用类别，不回应用名/包名（应用名只走「应用情况」
 * 自己的通道）；移动/海拔只在定位同意有效时才带。与
 * PeerStatusWire 门禁口径一致，不夸大不缩小。
 */
@Composable
private fun DeviceStatusCategoryNote() {
    Spacer(Modifier.height(8.dp))
    Text(
        text = L10n.t("设备状态里只回前台应用类别（如视频/社交/游戏），") +
            L10n.t("不回应用名和包名；移动/海拔只在定位同意有效时才带。"),
        style = MaterialTheme.typography.caption.copy(
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
        ),
        textAlign = TextAlign.Center,
    )
}

/**
 * 风险告知块（任务3）：相册/截屏/实时屏幕/摄像头/麦克风五类
 * 功能在授权对话框里逐功能明示点同意/发送后面临的风险——
 * 对方可看什么、可保存什么、互惠、敏感打码边界、可关闭撤销
 * 的边界。其他功能不渲染（返回空），不改变原有文案。
 *
 * [peerName] 为对方名字：接收侧是请求方（他将看我），发起侧
 * 是被请求方（互惠后他也将看我），两种情形风险主体一致，
 * 故共用同一套文案。[saveIncluded] 为本次同意是否包含保存
 * （含互惠开通的保存）；为 false 时明示本次只看不存，麦克风
 * 无应用内录音保存入口的边界则始终明示。[grantsAllStanding]
 * 为本次同意是否一次开通全部十二项；[reciprocal] 为是否产生
 * 互惠授权（自动监测请求为 false，不展示互惠行）。
 *
 * 文案全部走 strings_mylove.xml（中英随语言切换），与
 * [InteropOptOutNote] 同口径；改文案须同步中英两份。
 */
@Composable
fun ConsentRiskNotice(
    feature: InteropFeature,
    peerName: String,
    saveIncluded: Boolean,
    grantsAllStanding: Boolean,
    reciprocal: Boolean,
    modifier: Modifier = Modifier,
) {
    // 逐功能风险文案：可看什么 + 打码边界；保存行单独按
    // saveIncluded 决定展示与否（麦克风保存边界在正文内）。
    val featureRiskRes: Int
    val saveRiskRes: Int?
    when (feature) {
        InteropFeature.ALBUM -> {
            featureRiskRes = R.string.mylove_consent_risk_album
            saveRiskRes = R.string.mylove_consent_risk_album_save
        }
        InteropFeature.SCREEN_CAPTURE -> {
            featureRiskRes = R.string.mylove_consent_risk_screen_capture
            saveRiskRes = R.string.mylove_consent_risk_screen_capture_save
        }
        InteropFeature.SCREEN_LIVE -> {
            featureRiskRes = R.string.mylove_consent_risk_screen_live
            saveRiskRes = R.string.mylove_consent_risk_screen_live_save
        }
        InteropFeature.CAMERA_FRONT -> {
            featureRiskRes = R.string.mylove_consent_risk_camera_front
            saveRiskRes = R.string.mylove_consent_risk_camera_save
        }
        InteropFeature.CAMERA_BACK -> {
            featureRiskRes = R.string.mylove_consent_risk_camera_back
            saveRiskRes = R.string.mylove_consent_risk_camera_save
        }
        InteropFeature.MIC -> {
            featureRiskRes = R.string.mylove_consent_risk_mic
            saveRiskRes = null
        }
        else -> return
    }
    val lines = mutableListOf<String>()
    if (grantsAllStanding) {
        lines.add(stringResource(R.string.mylove_consent_risk_all_features))
    }
    lines.add(stringResource(featureRiskRes, peerName))
    if (saveRiskRes != null) {
        if (saveIncluded) {
            lines.add(stringResource(saveRiskRes, peerName))
        } else {
            lines.add(stringResource(R.string.mylove_consent_risk_no_save))
        }
    }
    if (reciprocal) {
        lines.add(stringResource(R.string.mylove_consent_risk_reciprocal))
    }
    lines.add(stringResource(R.string.mylove_consent_risk_revoke))
    lines.add(stringResource(R.string.mylove_consent_risk_external))
    Spacer(Modifier.height(14.dp))
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppColors.redMain.copy(alpha = 0.08f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = stringResource(R.string.mylove_consent_risk_title),
            style = MaterialTheme.typography.body2.copy(
                color = AppColors.redMain,
                fontWeight = FontWeight.Bold,
                lineHeight = 20.sp,
            ),
        )
        lines.forEach { line ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = line,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                    lineHeight = 20.sp,
                ),
            )
        }
    }
}

/**
 * 发起请求底部弹窗内容。调用方把它放进 Dialog / ModalBottomSheet 均可；
 * 需要现成底部弹窗时用 [RequestConsentBottomSheet]。
 *
 * 理由可选（第二十七阶段 B）：预填「查看一下」，可改可清空；
 * 清空发送时按「查看一下」发出。理由原样展示给对方。
 */
@Composable
fun RequestConsentSheetContent(
    feature: InteropFeature,
    memberName: String,
    reason: String,
    onReasonChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    isSending: Boolean = false,
    /**
     * 是否申请把本次内容保存到我的手机保存库（对应 ConsentRequest.saveRequested）。
     * 默认关；打开后对方弹窗会明示保存并单独决定是否同意保存。
     */
    saveRequested: Boolean = false,
    onSaveRequestedChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(top = 12.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 底部弹窗拖拽把手
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(5.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colors.onSurface.copy(alpha = 0.22f)),
        )
        Spacer(Modifier.height(20.dp))
        ConsentIconBadge(feature = feature)
        Spacer(Modifier.height(16.dp))
        Text(
            text = L10n.tp(L10n.t("请求查看"), (memberName), L10n.t("的"), (feature.title)),
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = L10n.tp(L10n.t("互惠共享："), (memberName), L10n.t("点一次「同意」，即同意全部功能")) +
                L10n.t("并允许保存，之后不再逐项弹窗；同时你发起申请即视为") +
                L10n.tp(L10n.t("同意"), (memberName), L10n.t("查看你，"), (memberName), L10n.t("同意后也有权查看")) +
                L10n.t("你的全部已授权功能并保存，可直接查看你、不再弹同意窗") +
                L10n.t("（截屏与屏幕仍弹安卓系统确认）。双方都可在共享设置") +
                L10n.t("逐项关闭或撤销，关后对方立即不能看该项。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        ConsentRiskNotice(
            feature = feature,
            peerName = memberName,
            saveIncluded = true,
            grantsAllStanding = true,
            reciprocal = true,
        )
        InteropOptOutNote()
        if (feature == InteropFeature.DEVICE_STATUS) {
            DeviceStatusCategoryNote()
        }
        Spacer(Modifier.height(18.dp))

        OutlinedTextField(
            value = reason,
            onValueChange = onReasonChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isSending,
            label = { Text(L10n.t("请求理由（可选，对方能看到）")) },
            placeholder = { Text(L10n.t("查看一下")) },
            singleLine = false,
            minLines = 2,
            maxLines = 3,
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.outlinedTextFieldColors(
                focusedBorderColor = AppColors.accent,
                focusedLabelColor = interopAccentContent(),
                cursorColor = AppColors.accent,
                backgroundColor = MaterialTheme.colors.surface,
            ),
        )
        if (reason.isBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("可不填，发送时按「查看一下」告诉对方"),
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(20.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            InteropSecondaryButton(
                text = L10n.t("取消"),
                onClick = onCancel,
                enabled = !isSending,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            if (isSending) {
                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.accentDark.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = L10n.t("发送中…"),
                            style = MaterialTheme.typography.button.copy(
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
            } else {
                InteropPrimaryButton(
                    text = L10n.t("发送请求"),
                    onClick = onSend,
                    enabled = true,
                    modifier = Modifier.weight(1.4f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = L10n.t("对方同意前不会看到任何内容；对方拒绝则互惠不生效"),
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
            textAlign = TextAlign.Center,
        )
    }
}

/** 发起请求底部弹窗（Dialog 实现，贴底展示）。 */
@Composable
fun RequestConsentBottomSheet(
    feature: InteropFeature,
    memberName: String,
    reason: String,
    onReasonChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    isSending: Boolean = false,
    /** 是否申请保存到我的手机（默认关），见 [RequestConsentSheetContent]。 */
    saveRequested: Boolean = false,
    onSaveRequestedChange: (Boolean) -> Unit = {},
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            RequestConsentSheetContent(
                feature = feature,
                memberName = memberName,
                reason = reason,
                onReasonChange = onReasonChange,
                onSend = onSend,
                onCancel = onCancel,
                isSending = isSending,
                saveRequested = saveRequested,
                onSaveRequestedChange = onSaveRequestedChange,
            )
        }
    }
}

/**
 * 高敏感功能判定：相册/摄像头（前后）/实时屏幕/截屏第一次
 * 申请时，点「同意」后必须再二次确认才开始（见
 * [HighSensitivitySecondConfirmContent]）。其余功能（位置/
 * 麦克风/应用情况/设备状态/剪贴板/文件/语音等）维持原口径，
 * 点同意直接走原流程；长期授权命中免弹的后续申请不进同意
 * 弹窗，也就不弹二次确认。
 */
internal fun requiresHighSensitivitySecondConfirm(
    feature: InteropFeature,
): Boolean = when (feature) {
    InteropFeature.ALBUM,
    InteropFeature.CAMERA_FRONT,
    InteropFeature.CAMERA_BACK,
    InteropFeature.SCREEN_LIVE,
    InteropFeature.SCREEN_CAPTURE,
    -> true
    else -> false
}

/**
 * 首次同意弹窗内容（被请求方一侧，只在从未授权过时出现一次）：
 * 点同意一次开通全部十二项功能 + 保存，之后对方请求直接查看、
 * 永不弹窗；不想授权在共享设置逐项关闭，关后对方请求直接
 * 静默拒绝、不弹窗打扰本机，申请方明示已关闭。同意/拒绝同等
 * 醒目；点弹窗外/返回键按拒绝，绝不能默认同意。
 * 唯一保留：截屏/屏幕的安卓系统确认每次必弹（系统规则），
 * 弹窗内小字明示，不假装能免。
 *
 * [selectedDuration]/[onDurationChange]/[durationOptions]/[saveAllowed]/
 * [onSaveAllowedChange] 保留兼容旧调用方，界面不再展示选择。
 */
@Composable
fun IncomingConsentDialogContent(
    feature: InteropFeature,
    requesterName: String,
    reason: String,
    selectedDuration: ConsentDurationOption,
    onDurationChange: (ConsentDurationOption) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
    /** 请求剩余有效时间文案，如「请求将在 4 分 32 秒后过期」，可空。 */
    requestExpiresText: String? = null,
    durationOptions: List<ConsentDurationOption> = ConsentDurationOption.entries,
    /** 对方是否申请保存；新版请求恒申请，旧版未申请时本次只看不存。 */
    saveRequestedByRequester: Boolean = false,
    saveAllowed: Boolean = false,
    onSaveAllowedChange: (Boolean) -> Unit = {},
    /** 本次同意是否同时开通全功能常设授权，见文件头说明。 */
    grantsAllStanding: Boolean = true,
    /** 常设授权未命中诊断小字（原因+本机授权摘要），空不显示。 */
    standingDiag: String = "",
    /**
     * 本次申请是否互惠（阶段46-C）：手动发起为 true，同意即
     * 双方互看；后台自动监测请求为 false，不承诺互惠。
     */
    reciprocalConsent: Boolean = true,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ConsentIconBadge(feature = feature)
        Spacer(Modifier.height(16.dp))
        Text(
            text = L10n.tp((requesterName), L10n.t("请求查看你的"), (feature.title)),
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = when {
                grantsAllStanding && saveRequestedByRequester ->
                    L10n.t("这是首次同意：点「同意」即一次同意全部功能并允许") +
                        L10n.t("对方保存，之后对方申请直接进入功能、不再逐项弹应用同意窗（截屏/实时屏幕仍每次弹安卓系统确认，通话每次亲手接听）。") +
                        (if (reciprocalConsent) {
                            L10n.t("互惠共享：对方发起申请即已同意你查看他，") +
                                L10n.t("你点同意后也有权查看对方全部已授权功能") +
                                L10n.t("并保存，可直接查看对方、不再弹同意窗") +
                                L10n.t("（截屏与屏幕仍弹对方手机的安卓系统确认）。") +
                                L10n.t("双方都可在共享设置逐项关闭或撤销，关后") +
                                L10n.t("对方立即不能看该项。")
                        } else {
                            L10n.t("本次为自动监测请求，不产生互惠授权。") +
                                L10n.t("不想授权哪项，在共享设置关闭即可，关后") +
                                L10n.t("对方请求直接不开始、不弹窗打扰你。")
                        }) +
                        L10n.t("共享中常驻提示、可随时停止。")
                grantsAllStanding ->
                    L10n.t("这是首次同意：点「同意」即一次同意全部功能，") +
                        L10n.t("之后对方申请直接进入功能、不再逐项弹应用同意窗（截屏/实时屏幕仍每次弹安卓系统确认，通话每次亲手接听）。") +
                        (if (reciprocalConsent) {
                            L10n.t("互惠共享：对方发起即已同意你查看他，你同意") +
                                L10n.t("后也有权查看对方全部已授权功能。双方都可") +
                                L10n.t("在共享设置逐项关闭，关后对方不能看该项。")
                        } else {
                            L10n.t("本次为自动监测请求，不产生互惠授权。") +
                                L10n.t("不想授权哪项，在共享设置关闭即可。")
                        }) +
                        L10n.t("本次对方未申请保存，只看不存。")
                else ->
                    L10n.tp(L10n.t("点「同意」只同意本次"), (feature.title), "。")
            },
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        ConsentRiskNotice(
            feature = feature,
            peerName = requesterName,
            saveIncluded = saveRequestedByRequester,
            grantsAllStanding = grantsAllStanding,
            reciprocal = reciprocalConsent,
        )
        InteropOptOutNote()
        if (reason.isNotBlank()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = L10n.tp(L10n.t("理由："), (reason)),
                style = MaterialTheme.typography.body2.copy(lineHeight = 20.sp),
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(12.dp))
        // 安卓系统弹窗不能免，一句小字说清，不假装全免。
        Text(
            text = when (feature) {
                InteropFeature.SCREEN_LIVE, InteropFeature.SCREEN_CAPTURE ->
                    L10n.t("例外：截屏/屏幕每次还会弹安卓系统确认（系统规则，") +
                        L10n.t("无法免除），点系统弹窗的允许才开始。")
                InteropFeature.CAMERA_FRONT, InteropFeature.CAMERA_BACK ->
                    L10n.t("摄像头首次还会弹安卓系统权限，这是系统规则。")
                InteropFeature.MIC, InteropFeature.VOICE_MESSAGE ->
                    L10n.t("麦克风首次还会弹安卓系统权限，这是系统规则。")
                else -> L10n.t("相关系统权限首次还会弹安卓确认，这是系统规则。")
            },
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
            textAlign = TextAlign.Center,
        )
        if (requestExpiresText != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = requestExpiresText,
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
                textAlign = TextAlign.Center,
            )
        }
        if (feature == InteropFeature.DEVICE_STATUS) {
            DeviceStatusCategoryNote()
        }
        if (feature == InteropFeature.CLIPBOARD) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = L10n.t("剪贴板含验证码/卡号等敏感内容时仍会打码二次确认。"),
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
                textAlign = TextAlign.Center,
            )
        }
        if (standingDiag.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = standingDiag,
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                    fontSize = 11.sp,
                ),
                textAlign = TextAlign.Center,
            )
        }
        if (requiresHighSensitivitySecondConfirm(feature)) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = L10n.tp((feature.title), L10n.t("是高敏感功能：点「同意」后还会")) +
                    L10n.t("再弹一次确认，看清对方会获得什么、可能保存什么、") +
                    L10n.t("有什么风险、怎么关闭撤销，二次确认后才开始。"),
                style = MaterialTheme.typography.body2.copy(
                    color = AppColors.redMain,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(22.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            InteropSecondaryButton(
                text = L10n.t("拒绝"),
                onClick = onReject,
                danger = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            InteropPrimaryButton(
                text = L10n.t("同意"),
                onClick = onApprove,
                icon = CoreAppIcons.Check.asPainterResource(),
                modifier = Modifier.weight(1.4f),
            )
        }
    }
}

/**
 * 高敏感二次确认弹窗内容（被请求方一侧）：相册/摄像头
 * （前后）/实时屏幕/截屏第一次申请时，首次同意弹窗点
 * 「同意」后先到这里，还没有开始、还没有开通任何授权。
 * 逐项明示对方会获得什么具体内容、可能保存什么、风险
 * （[ConsentRiskNotice] 逐功能文案：可看/可保存/互惠/
 * 打码边界/已保存副本不自动删除/软件外拍照录制无法阻止）
 * 与如何关闭撤销（[InteropOptOutNote]：设置→长期授权
 * 管理或共享设置互通开关逐项关闭、全部关闭即撤销）。
 *
 * [onConfirm] 后才走原同意流程（首次同意一次开通全部
 * 十二项 + 保存、之后免弹的口径不变，截屏/实时屏幕仍
 * 弹安卓系统确认）；[onCancel] 只返回上一步同意弹窗，
 * 不开始、不开通授权、不回拒绝回执——申请方仍显示
 * 「暂未同意，请等待」，绝不误报已拒绝；回到上一步可
 * 再点同意（仍会二次确认）或亲手点拒绝，请求到期未
 * 处理只算过期、不算拒绝。
 */
@Composable
fun HighSensitivitySecondConfirmContent(
    feature: InteropFeature,
    requesterName: String,
    saveRequestedByRequester: Boolean,
    grantsAllStanding: Boolean,
    reciprocalConsent: Boolean,
    requestExpiresText: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ConsentIconBadge(feature = feature)
        Spacer(Modifier.height(16.dp))
        Text(
            text = L10n.tp(L10n.t("再次确认：允许"), (requesterName), L10n.t("查看你的"), (feature.title), "？"),
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = L10n.t("你刚才点了「同意」，但还没有开始，也还没有开通") +
                L10n.tp(L10n.t("任何授权。"), (feature.title), L10n.t("是高敏感功能，请再看清")) +
                L10n.t("下面对方会获得什么、可能保存什么、有什么风险、") +
                L10n.t("怎么关闭撤销，确认后才开始。") +
                when {
                    grantsAllStanding && saveRequestedByRequester ->
                        L10n.t("这是首次同意：确认后即一次同意全部功能并") +
                            L10n.t("允许对方保存，之后对方申请直接进入功能、") +
                            L10n.t("不再逐项弹应用同意窗，也不会再弹这个二次") +
                            L10n.t("确认（截屏/实时屏幕仍每次弹安卓系统确认，") +
                            L10n.t("通话每次亲手接听）。")
                    grantsAllStanding ->
                        L10n.t("这是首次同意：确认后即一次同意全部功能，") +
                            L10n.t("之后对方申请直接进入功能、不再逐项弹应用") +
                            L10n.t("同意窗，也不会再弹这个二次确认（截屏/实时") +
                            L10n.t("屏幕仍每次弹安卓系统确认，通话每次亲手") +
                            L10n.t("接听）。本次对方未申请保存，只看不存。")
                    else -> L10n.tp(L10n.t("确认后只同意本次"), (feature.title), "。")
                },
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        ConsentRiskNotice(
            feature = feature,
            peerName = requesterName,
            saveIncluded = saveRequestedByRequester,
            grantsAllStanding = grantsAllStanding,
            reciprocal = reciprocalConsent,
        )
        InteropOptOutNote()
        Spacer(Modifier.height(12.dp))
        Text(
            text = when (feature) {
                InteropFeature.SCREEN_LIVE, InteropFeature.SCREEN_CAPTURE ->
                    L10n.t("确认后还会弹安卓系统确认（系统规则，无法免除），") +
                        L10n.t("你在系统弹窗点允许才真正开始；系统弹窗取消") +
                        L10n.t("则本次不开始。开始后共享中常驻提示，可随时停止。")
                InteropFeature.CAMERA_FRONT, InteropFeature.CAMERA_BACK ->
                    L10n.t("确认后摄像头首次还会弹安卓系统权限，这是系统") +
                        L10n.t("规则；开始后共享中常驻提示，可随时停止。")
                InteropFeature.ALBUM ->
                    L10n.t("确认后相册首次还会弹安卓系统权限，这是系统") +
                        L10n.t("规则；开始后共享中常驻提示，可随时停止。")
                else -> L10n.t("开始后共享中常驻提示，可随时停止。")
            },
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            ),
            textAlign = TextAlign.Center,
        )
        if (requestExpiresText != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = requestExpiresText,
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = L10n.t("点「取消，返回上一步」不会开始、不会开通授权，") +
                L10n.t("也不会告诉对方你拒绝了——对方仍显示暂未同意、") +
                L10n.t("请等待；回到上一步你可以再点同意，或亲手点拒绝。") +
                L10n.t("请求到期未处理只算过期，不算拒绝。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                fontWeight = FontWeight.SemiBold,
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            InteropSecondaryButton(
                text = L10n.t("取消，返回上一步"),
                onClick = onCancel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            InteropPrimaryButton(
                text = L10n.t("确认同意"),
                onClick = onConfirm,
                icon = CoreAppIcons.Check.asPainterResource(),
                modifier = Modifier.weight(1.2f),
            )
        }
    }
}

/**
 * 收到请求的确认弹窗（Dialog 居中展示）。
 *
 * 高敏感功能（相册/摄像头前后/实时屏幕/截屏，见
 * [requiresHighSensitivitySecondConfirm]）点「同意」先切到
 * 二次确认（同一弹窗内换内容，不叠两层），二次确认后才
 * 回调 [onApprove] 走原同意流程；二次确认里点取消/点
 * 弹窗外/返回键只回上一步，绝不回调 [onReject]，不开始、
 * 不开通授权、不误报拒绝。第一步点弹窗外/返回键仍按
 * 原口径回调 [onReject]（亲手关掉同意窗）。
 *
 * [requestKey] 为本次请求唯一标识（宿主传 commandId）：
 * 二次确认状态按它重置，排队下一个请求晋级时不会带着
 * 上一个请求的二次确认状态直接出现，更不会误批下一个。
 */
@Composable
fun IncomingConsentDialog(
    feature: InteropFeature,
    requesterName: String,
    reason: String,
    selectedDuration: ConsentDurationOption,
    onDurationChange: (ConsentDurationOption) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    requestExpiresText: String? = null,
    saveRequestedByRequester: Boolean = false,
    saveAllowed: Boolean = false,
    onSaveAllowedChange: (Boolean) -> Unit = {},
    grantsAllStanding: Boolean = true,
    standingDiag: String = "",
    reciprocalConsent: Boolean = true,
    requestKey: String = "",
) {
    var showSecondConfirm by remember(requestKey, feature, requesterName) {
        mutableStateOf(false)
    }
    Dialog(
        onDismissRequest = {
            if (showSecondConfirm) {
                // 二次确认取消：只回上一步，不拒绝、不开始。
                showSecondConfirm = false
            } else {
                onReject()
            }
        },
    ) {
        if (showSecondConfirm) {
            HighSensitivitySecondConfirmContent(
                feature = feature,
                requesterName = requesterName,
                saveRequestedByRequester = saveRequestedByRequester,
                grantsAllStanding = grantsAllStanding,
                reciprocalConsent = reciprocalConsent,
                requestExpiresText = requestExpiresText,
                onConfirm = {
                    showSecondConfirm = false
                    onApprove()
                },
                onCancel = { showSecondConfirm = false },
            )
        } else {
            IncomingConsentDialogContent(
                feature = feature,
                requesterName = requesterName,
                reason = reason,
                selectedDuration = selectedDuration,
                onDurationChange = onDurationChange,
                onApprove = {
                    if (requiresHighSensitivitySecondConfirm(feature)) {
                        showSecondConfirm = true
                    } else {
                        onApprove()
                    }
                },
                onReject = onReject,
                requestExpiresText = requestExpiresText,
                saveRequestedByRequester = saveRequestedByRequester,
                saveAllowed = saveAllowed,
                onSaveAllowedChange = onSaveAllowedChange,
                grantsAllStanding = grantsAllStanding,
                standingDiag = standingDiag,
                reciprocalConsent = reciprocalConsent,
            )
        }
    }
}

/**
 * 结果告知弹窗：拒绝 / 过期 / 已停止必须明确展示，不静默消失。
 * 只接受终态（REJECTED / EXPIRED），其他状态不渲染。
 */
@Composable
fun ConsentOutcomeDialog(
    feature: InteropFeature,
    memberName: String,
    state: InteropConsentState,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null,
    detailText: String? = null,
    /**
     * 本次保存是否获准（ConsentGrant.saveAllowed），可空：传非空时在结果里
     * 明示。过期场景应传入（说明过期前保存是否获准、过期后不能再保存）；
     * 拒绝场景保存无从谈起，传 null 不展示。
     */
    saveAllowed: Boolean? = null,
) {
    if (state != InteropConsentState.REJECTED && state != InteropConsentState.EXPIRED) return
    val isRejected = state == InteropConsentState.REJECTED
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(AppColors.redMain.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = if (isRejected) {
                        CoreAppIcons.Block.asPainterResource()
                    } else {
                        CoreAppIcons.AccessTime.asPainterResource()
                    },
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = AppColors.redMain,
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = if (isRejected) {
                    L10n.tp((memberName), L10n.t("拒绝了"), (feature.title), L10n.t("请求"))
                } else {
                    L10n.tp((feature.title), L10n.t("授权已过期"))
                },
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = detailText ?: if (isRejected) {
                    L10n.t("对方已明确拒绝，这次没有看到任何内容。可以换个时间再请求。")
                } else {
                    L10n.t("授权时间已结束，查看已自动停止。需要的话可以重新发起请求。")
                },
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
            if (saveAllowed != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (saveAllowed) {
                        L10n.t("保存已获准，可保存到你的手机随时查看")
                    } else {
                        L10n.t("保存未获准，本次只能看、不能保存")
                    },
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = if (saveAllowed) {
                            interopAccentContent()
                        } else {
                            MaterialTheme.colors.onSurface.copy(alpha = 0.78f)
                        },
                        lineHeight = 20.sp,
                    ),
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(22.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                InteropSecondaryButton(
                    text = L10n.t("知道了"),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                if (onRetry != null) {
                    Spacer(Modifier.width(12.dp))
                    InteropPrimaryButton(
                        text = L10n.t("重新请求"),
                        onClick = onRetry,
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }
        }
    }
}

/**
 * 同意结果弹窗（请求方一侧）：对方同意查看后明示保存是否获准，
 * 避免请求方误以为同意查看就等于可以保存。saveAllowed 来自已验签的
 * ConsentGrant；为 false 时保存入口必须保持禁用（只看不存）。
 */
@Composable
fun ConsentGrantedDialog(
    feature: InteropFeature,
    memberName: String,
    saveAllowed: Boolean,
    onDismiss: () -> Unit,
    onStartViewing: (() -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(AppColors.accentDark.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = CoreAppIcons.Check.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = interopAccentContent(),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = L10n.tp((memberName), L10n.t("已同意查看"), (feature.title)),
                style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (saveAllowed) {
                    L10n.t("全部功能已同意并允许保存，之后不再逐项弹窗。") +
                        L10n.t("互惠共享：对方也有权查看你的全部已授权功能，") +
                        L10n.t("可在共享设置逐项关闭，关后对方不能看该项")
                } else {
                    L10n.t("本次只能看、不能保存")
                },
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
            InteropOptOutNote()
            Spacer(Modifier.height(22.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                InteropSecondaryButton(
                    text = L10n.t("知道了"),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                if (onStartViewing != null) {
                    Spacer(Modifier.width(12.dp))
                    InteropPrimaryButton(
                        text = L10n.t("开始查看"),
                        onClick = onStartViewing,
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }
        }
    }
}

@Preview(name = L10n.t("发起请求 · 浅色"), showBackground = true)
@Composable
private fun RequestConsentPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            RequestConsentSheetContent(
                feature = InteropFeature.SCREEN_LIVE,
                memberName = L10n.t("妈妈"),
                reason = L10n.t("帮你看看手机为什么卡"),
                onReasonChange = {},
                onSend = {},
                onCancel = {},
                saveRequested = true,
            )
        }
    }
}

@Preview(
    name = L10n.t("收到请求 · 深色"),
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun IncomingConsentPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Box(modifier = Modifier.padding(20.dp)) {
                IncomingConsentDialogContent(
                    feature = InteropFeature.CAMERA_FRONT,
                    requesterName = L10n.t("小明"),
                    reason = L10n.t("看看你到家没有"),
                    selectedDuration = ConsentDurationOption.THIS_SESSION,
                    onDurationChange = {},
                    onApprove = {},
                    onReject = {},
                    requestExpiresText = L10n.t("请求将在 4 分 32 秒后过期"),
                    saveRequestedByRequester = true,
                    // 预览：一次同意全部功能+保存
                )
            }
        }
    }
}

@Preview(name = L10n.t("高敏感二次确认 · 相册"), showBackground = true)
@Composable
private fun HighSensitivitySecondConfirmPreview() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Box(modifier = Modifier.padding(20.dp)) {
                HighSensitivitySecondConfirmContent(
                    feature = InteropFeature.ALBUM,
                    requesterName = L10n.t("小明"),
                    saveRequestedByRequester = true,
                    grantsAllStanding = true,
                    reciprocalConsent = true,
                    requestExpiresText = L10n.t("请求将在 4 分 32 秒后过期"),
                    onConfirm = {},
                    onCancel = {},
                )
            }
        }
    }
}
