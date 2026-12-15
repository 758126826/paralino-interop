package app.paralino.android.interop.ui.legal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.legal.LegalConsentStore
import app.paralino.core.ui.theme.AppColors

/**
 * 法律告知同意页（取代原功能说明引导页）。
 *
 * 首次打开（或告知版本更新后）必须先看完本页、勾选并点
 * 「同意并进入」才能进入软件；点「不同意，退出」或按返回键
 * 直接退出软件，不进入任何功能。同意记录版本化落盘
 * （[LegalConsentStore]），之后不再自动展示；设置/关于可重看
 * （[reviewOnly] 模式只看不退出，点返回关闭）。
 *
 * 文案口径：通俗版法律告知，依据《个人信息保护法》
 * 第十三/十四/十五/二十八至三十一条、《民法典》第一千零三十二/
 * 一千零三十三条、《刑法》第二百五十三条之一、第二百八十四/
 * 二百八十五条。只如实告知双方同意、合法用途与责任边界，
 * 不夸大免责：本页不能免除任何一方依法应承担的责任，
 * 违法使用该承担什么责任仍由法律决定。
 */
@Composable
fun LegalConsentScreen(
    onConsented: () -> Unit,
    onDeclineExit: () -> Unit,
    reviewOnly: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = remember(context) {
        LegalConsentStore(context.applicationContext)
    }
    var checked by rememberSaveable { mutableStateOf(reviewOnly) }

    // 门控模式按返回键 = 不同意，退出软件；重看模式返回关闭。
    BackHandler {
        if (reviewOnly) onConsented() else onDeclineExit()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .background(AppColors.lightBackground)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Text(
            text = "使用前请先看法律告知",
            style = MaterialTheme.typography.h5.copy(
                fontWeight = FontWeight.Bold,
            ),
            color = AppColors.ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "My Love 是家人互通照顾工具。看完并同意下面内容，" +
                "才能进入软件；不同意请退出，不要使用。",
            style = MaterialTheme.typography.body2,
            color = AppColors.inkSecondary,
        )
        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.lightSurface)
                .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            LegalSection(
                title = "一、必须双方知情同意",
                body = "本软件的位置、相册、截屏、实时屏幕、摄像头、" +
                    "麦克风、应用使用情况等功能，都要对方本人在自己" +
                    "手机上明确同意后才能开通。没有对方同意，任何人" +
                    "都不能查看对方手机。替别人偷偷装、偷偷开通、" +
                    "冒充对方点同意，都属于未经同意，禁止这样做。" +
                    "（《个人信息保护法》第十三、十四条：处理个人信息" +
                    "应取得个人在充分知情下自愿、明确的同意；" +
                    "行踪轨迹等敏感信息还要单独同意，第二十八、" +
                    "二十九条。）",
            )
            LegalSection(
                title = "二、只能用于正当照顾与家人安全",
                body = "本软件主要用于照顾老人、小孩、失能或行动不便" +
                    "的家人，以及家人之间互相报平安、找人、防走失、" +
                    "紧急求助（SOS）等正当用途。超出这个范围使用，" +
                    "请不要使用本软件。",
            )
            LegalSection(
                title = "三、禁止非法用途",
                body = "禁止用本软件偷窥、监控、跟踪、窃听、偷拍" +
                    "他人，禁止偷看他人相册、聊天、账号、密码、" +
                    "验证码，禁止把看到的内容出售、转发、公开或" +
                    "用于敲诈、骚扰等任何违法事情。未经同意拍摄、" +
                    "窥视、窃听他人私密活动、处理他人私密信息，侵害" +
                    "他人隐私权（《民法典》第一千零三十二、" +
                    "一千零三十三条）；窃取或非法获取、出售、提供" +
                    "公民个人信息，情节严重的构成侵犯公民个人信息罪" +
                    "（《刑法》第二百五十三条之一）；非法使用窃听、" +
                    "窃照专用器材造成严重后果的，构成犯罪（《刑法》" +
                    "第二百八十四条）；非法侵入他人计算机系统获取" +
                    "数据的，构成犯罪（《刑法》第二百八十五条）。",
            )
            LegalSection(
                title = "四、未成年人与失能人员",
                body = "被照顾人是不满十四周岁的未成年人时，必须取得" +
                    "其父母或者其他监护人的同意（《个人信息保护法》" +
                    "第三十一条）。老人、失能人员本人能表达意愿的，" +
                    "应尊重本人意愿；本人无法表达的，应由其监护人" +
                    "或近亲属在照顾必需范围内决定，不得借照顾之名" +
                    "行监控之实。",
            )
            LegalSection(
                title = "五、共享与保存规则",
                body = "开通共享后，对方在你同意的范围内查看；同意" +
                    "里包含保存的，对方可以把看到的内容保存在对方" +
                    "手机的保险库里。保存下来的内容由保存方负责" +
                    "保管，不得外传、公开或另作他用。截屏和实时" +
                    "屏幕会自动屏蔽验证码、银行卡号、身份证号等" +
                    "敏感内容，短信、银行、支付等敏感页面整屏" +
                    "屏蔽；屏蔽是保护措施，不代表可以去套取这些" +
                    "信息。",
            )
            LegalSection(
                title = "六、随时可以关闭和撤销",
                body = "被查看的一方随时可以在共享设置里逐项关闭" +
                    "功能、撤销全部授权，关闭后对方立即不能再看。" +
                    "撤回同意是法律给你的权利（《个人信息保护法》" +
                    "第十五条）。查看方退出功能后，共享自动结束，" +
                    "不会在后台一直共享。",
            )
            LegalSection(
                title = "七、责任说明（不夸大免责）",
                body = "谁使用、谁负责：因违法或违规使用本软件造成" +
                    "的后果，由实际使用人依法承担。本告知是把规则" +
                    "说清楚，不能免除任何一方依法应承担的责任，" +
                    "也不能保证使用本软件就一定不承担责任；是否" +
                    "违法、承担什么责任，由法律和有权机关认定。" +
                    "发现有人未经同意监控你，请立即在共享设置里" +
                    "关闭授权，并可向公安机关报案。",
            )
            Text(
                text = "告知版本：v${LegalConsentStore.CURRENT_VERSION}" +
                    "。内容有实质变化时，下次打开会重新展示，" +
                    "需要重新同意。",
                fontSize = 12.sp,
                color = AppColors.inkSecondary,
            )
        }

        Spacer(Modifier.height(12.dp))
        if (!reviewOnly) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { checked = !checked },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = AppColors.accentDark,
                    ),
                )
                Text(
                    text = "我已阅读并同意以上内容，保证只在对方知情" +
                        "同意下、用于正当照顾与家人安全。",
                    style = MaterialTheme.typography.body2,
                    color = AppColors.ink,
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            if (!reviewOnly) {
                LegalButton(
                    text = "不同意，退出",
                    filled = false,
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    onClick = onDeclineExit,
                )
                Spacer(Modifier.width(12.dp))
            }
            LegalButton(
                text = if (reviewOnly) "知道了" else "同意并进入",
                filled = true,
                enabled = checked,
                modifier = Modifier.weight(1f),
                onClick = {
                    if (!reviewOnly) store.recordConsent()
                    onConsented()
                },
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun LegalSection(title: String, body: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.subtitle1.copy(
            fontWeight = FontWeight.Bold,
        ),
        color = AppColors.accentDark,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = body,
        style = MaterialTheme.typography.body2,
        color = AppColors.ink,
        lineHeight = 22.sp,
    )
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun LegalButton(
    text: String,
    filled: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    val bg = when {
        filled && enabled -> AppColors.accentDark
        filled -> AppColors.accentLight
        else -> AppColors.lightSurface
    }
    val fg = if (filled) {
        AppColors.lightSurface
    } else {
        AppColors.accentDark
    }
    Column(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, AppColors.accentDark, shape)
            .clickable(enabled = enabled) { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Text(
            text = text,
            style = MaterialTheme.typography.button.copy(
                fontWeight = FontWeight.Bold,
            ),
            color = fg,
        )
        Spacer(Modifier.weight(1f))
    }
}
