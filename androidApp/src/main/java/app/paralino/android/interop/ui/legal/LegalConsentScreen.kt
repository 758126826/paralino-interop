package app.paralino.android.interop.ui.legal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.res.stringResource
import app.paralino.android.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.legal.LegalConsentStore
import app.paralino.android.ui.settings.LanguageSelectorButton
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
 * 文案口径：自写的通俗版用户协议与隐私告知（结构参考同类
 * 软件通行写法，文字为本项目自拟，未抄录他人协议）。依据
 * 《个人信息保护法》第十三/十四/十五/二十八至三十一条、
 * 《民法典》第一千零三十二/一千零三十三条、《刑法》
 * 第二百五十三条之一、第二百八十四/二百八十五条。只如实
 * 告知双方同意、合法用途与责任边界，不夸大免责：本页不能
 * 免除任何一方依法应承担的责任，违法使用该承担什么责任
 * 仍由法律决定。
 *
 * 按钮尺寸：固定 44dp 高、两按钮并排等宽。禁止再用
 * Column + Spacer(weight) 撑高——weight 会吃满父布局剩余
 * 高度，曾导致按钮异常过大。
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
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        // 顶部语言选择：看不懂中文先在这里改语言，立即生效，
        // 与设置页「语言」同一份状态；不必先进软件找设置。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            LanguageSelectorButton()
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.mylove_legal_title),
            style = MaterialTheme.typography.h5.copy(
                fontWeight = FontWeight.Bold,
            ),
            color = AppColors.ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.mylove_legal_intro),
            style = MaterialTheme.typography.body2,
            color = AppColors.inkSecondary,
        )
        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.lightGlassSurface)
                .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            // 正文接 strings_mylove.xml（中文默认/英文），切换
            // 语言后本页正文随资源真切换；其他语言回退英文。
            val sectionRes = listOf(
                R.string.mylove_legal_s1_title to R.string.mylove_legal_s1_body,
                R.string.mylove_legal_s2_title to R.string.mylove_legal_s2_body,
                R.string.mylove_legal_s3_title to R.string.mylove_legal_s3_body,
                R.string.mylove_legal_s4_title to R.string.mylove_legal_s4_body,
                R.string.mylove_legal_s5_title to R.string.mylove_legal_s5_body,
                R.string.mylove_legal_s6_title to R.string.mylove_legal_s6_body,
                R.string.mylove_legal_s7_title to R.string.mylove_legal_s7_body,
                R.string.mylove_legal_s8_title to R.string.mylove_legal_s8_body,
                R.string.mylove_legal_s9_title to R.string.mylove_legal_s9_body,
                R.string.mylove_legal_s10_title to R.string.mylove_legal_s10_body,
                R.string.mylove_legal_s11_title to R.string.mylove_legal_s11_body,
                R.string.mylove_legal_s12_title to R.string.mylove_legal_s12_body,
                R.string.mylove_legal_s13_title to R.string.mylove_legal_s13_body,
                R.string.mylove_legal_s14_title to R.string.mylove_legal_s14_body,
            )
            sectionRes.forEach { (titleRes, bodyRes) ->
                LegalSection(
                    title = stringResource(titleRes),
                    body = stringResource(bodyRes),
                )
            }
            Text(
                text = stringResource(
                    R.string.mylove_legal_version,
                    LegalConsentStore.CURRENT_VERSION,
                ),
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
                    text = stringResource(R.string.mylove_legal_checkbox),
                    style = MaterialTheme.typography.body2,
                    color = AppColors.ink,
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        // 正常尺寸并排：固定 44dp 高，两按钮等宽（重看模式单个）。
        Row(modifier = Modifier.fillMaxWidth()) {
            if (!reviewOnly) {
                LegalButton(
                    text = stringResource(R.string.mylove_legal_decline),
                    filled = false,
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    onClick = onDeclineExit,
                )
                Spacer(Modifier.width(12.dp))
            }
            LegalButton(
                text = stringResource(
                    if (reviewOnly) {
                        R.string.mylove_legal_got_it
                    } else {
                        R.string.mylove_legal_agree
                    }
                ),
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

/** 固定 44dp 高的正常尺寸按钮，文字居中，不随父布局撑高。 */
@Composable
private fun LegalButton(
    text: String,
    filled: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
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
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, AppColors.accentDark, shape)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.button.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            ),
            color = fg,
        )
    }
}
