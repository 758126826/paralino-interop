package app.paralino.android.interop.ui.masking

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.masking.MaskReason
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 敏感内容屏蔽的观看端占位 + 被看端小字提示（第五阶段 C 组）。
 *
 * 铁律落地：
 * - 整屏屏蔽时观看端只看到本占位，绝不透出最后一帧真实画面；
 * - 占位明示「已屏蔽」及原因大类，但不泄露具体内容（不写应用名 / 数字）；
 * - 区域打码时画面其余部分照常，顶部提示条明示「部分已打码」；
 * - 被看端（手机主人）状态条小字提示「敏感内容已屏蔽」，让主人知道
 *   屏蔽正在生效，而不是以为对方能看到一切。
 *
 * 无状态：屏蔽与否、原因由上层（A 组 masking 引擎 / B 组信令）传入。
 */

/** 屏蔽原因 → 观看端小字说明。只说大类，不泄露具体内容。 */
internal fun MaskReason.maskedSubtitleZh(): String = when (this) {
    MaskReason.SENSITIVE_APP -> L10n.t("对方正在使用敏感应用，画面已自动屏蔽")
    MaskReason.VERIFICATION_CODE -> L10n.t("画面中有验证码，已自动屏蔽")
    MaskReason.BANK_CARD -> L10n.t("画面中有银行卡信息，已自动屏蔽")
    MaskReason.ID_CARD -> L10n.t("画面中有身份证信息，已自动屏蔽")
    MaskReason.PASSWORD_FIELD -> L10n.t("对方正在输入密码，画面已自动屏蔽")
    MaskReason.PHONE_NUMBER -> L10n.t("画面中有手机号码，已自动屏蔽")
    MaskReason.MONEY_AMOUNT -> L10n.t("画面中有存款/余额金额，已自动屏蔽")
    MaskReason.OCR_UNCERTAIN -> L10n.t("画面内容无法确认安全，已自动屏蔽")
    MaskReason.FREE_TIER_HALF -> L10n.t("旧版半屏截屏，左半边已打码")
}

/** 屏蔽原因 → 图标（CoreAppIcons 近似映射，补专用图标时只改这里）。 */
@Composable
internal fun MaskReason.maskedIconPainter(): Painter = when (this) {
    MaskReason.SENSITIVE_APP -> CoreAppIcons.Lock.asPainterResource()
    MaskReason.VERIFICATION_CODE -> CoreAppIcons.Password.asPainterResource()
    MaskReason.BANK_CARD -> CoreAppIcons.LicenseTicket.asPainterResource()
    MaskReason.ID_CARD -> CoreAppIcons.PrivacyZone.asPainterResource()
    MaskReason.PASSWORD_FIELD -> CoreAppIcons.Key.asPainterResource()
    MaskReason.PHONE_NUMBER -> CoreAppIcons.PrivacyZone.asPainterResource()
    MaskReason.MONEY_AMOUNT -> CoreAppIcons.Lock.asPainterResource()
    MaskReason.OCR_UNCERTAIN -> CoreAppIcons.VisibilityOff.asPainterResource()
    MaskReason.FREE_TIER_HALF -> CoreAppIcons.Lock.asPainterResource()
}

/**
 * 观看端整屏占位：深色底（与 ViewerScreen 全屏深色一致，深浅主题下不变）、
 * 锁图标圆、标题「敏感内容已屏蔽」+ 原因小字。
 *
 * @param reason 屏蔽原因；为 null 时用通用小字。
 * @param subtitleOverride 覆盖原因小字（一般不用，优先用 [reason] 映射，
 *   避免调用方把具体应用名等敏感信息写进占位）。
 */
@Composable
fun MaskedPlaceholder(
    modifier: Modifier = Modifier,
    reason: MaskReason? = null,
    subtitleOverride: String? = null,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.radialGradient(
                    listOf(AppColors.darkSurface, AppColors.darkBackground),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 40.dp, vertical = 24.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(AppColors.accent.copy(alpha = 0.16f))
                    .border(1.5.dp, AppColors.accent.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = reason?.maskedIconPainter()
                        ?: CoreAppIcons.Lock.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = AppColors.accentLight,
                )
            }
            Spacer(Modifier.height(22.dp))
            Text(
                text = L10n.t("敏感内容已屏蔽"),
                style = MaterialTheme.typography.h6.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = subtitleOverride
                    ?: reason?.maskedSubtitleZh()
                    ?: L10n.t("对方正在使用敏感应用，画面已自动屏蔽"),
                style = MaterialTheme.typography.body2.copy(
                    color = Color.White.copy(alpha = 0.72f),
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            // 小字：屏蔽不是断开，共享仍在进行，双方都可停止
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(Color.White.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = CoreAppIcons.ShieldLock.asPainterResource(),
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = AppColors.accentLight,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = L10n.t("共享仍在进行，离开敏感内容后画面自动恢复"),
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 11.5.sp,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 区域打码提示条：画面只有局部被打码时叠在画面上方（或顶部栏下方），
 * 小字明示已打码，不遮挡主体画面。不可点、不可关闭——打码结束由上层撤下。
 *
 * @param darkOverlay true = 叠在视频画面上的深色半透明版；
 *   false = 跟随主题的浅色版（用于普通页面内）。
 */
@Composable
fun MaskedRegionBanner(
    modifier: Modifier = Modifier,
    reason: MaskReason? = null,
    darkOverlay: Boolean = true,
) {
    val bg = if (darkOverlay) {
        AppColors.darkSurface.copy(alpha = 0.78f)
    } else {
        AppColors.accent.copy(alpha = 0.14f)
    }
    val fg = if (darkOverlay) Color.White else MaterialTheme.colors.onSurface
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .then(
                if (darkOverlay) {
                    Modifier.border(
                        1.dp,
                        Color.White.copy(alpha = 0.16f),
                        RoundedCornerShape(percent = 50),
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = CoreAppIcons.VisibilityOff.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = if (darkOverlay) AppColors.accentLight else fg,
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = when (reason) {
                MaskReason.VERIFICATION_CODE -> L10n.t("验证码区域已打码")
                MaskReason.BANK_CARD -> L10n.t("银行卡区域已打码")
                MaskReason.ID_CARD -> L10n.t("身份证区域已打码")
                MaskReason.PASSWORD_FIELD -> L10n.t("密码输入区域已打码")
                MaskReason.PHONE_NUMBER -> L10n.t("手机号码区域已打码")
                MaskReason.MONEY_AMOUNT -> L10n.t("存款/余额金额区域已打码")
                else -> L10n.t("部分敏感内容已打码")
            },
            style = MaterialTheme.typography.caption.copy(
                color = fg.copy(alpha = 0.92f),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 被看端小字提示：嵌在共享状态条 / 通知旁的小字「敏感内容已屏蔽」。
 * 只在屏蔽实际生效时由上层挂载；字号刻意小，不抢状态条主体。
 *
 * @param contentColor 文字与图标色；为 null 时跟随主题次要文字色，
 *   嵌在 accent 渐变状态条里时传 Color.White。
 */
@Composable
fun MaskedStatusHint(
    modifier: Modifier = Modifier,
    text: String = L10n.t("敏感内容已屏蔽"),
    contentColor: Color? = null,
) {
    val fg = contentColor ?: MaterialTheme.colors.onSurface.copy(alpha = 0.72f)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = CoreAppIcons.Lock.asPainterResource(),
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = fg,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.caption.copy(
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Preview(name = L10n.t("屏蔽占位 · 浅色主题"), showBackground = true, heightDp = 640)
@Composable
private fun MaskedPlaceholderPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f)) {
                    MaskedPlaceholder(reason = MaskReason.SENSITIVE_APP)
                }
                Column(modifier = Modifier.padding(20.dp)) {
                    MaskedRegionBanner(reason = MaskReason.VERIFICATION_CODE)
                    Spacer(Modifier.height(12.dp))
                    MaskedStatusHint()
                }
            }
        }
    }
}

@Preview(
    name = L10n.t("屏蔽占位 · 深色主题"),
    showBackground = true,
    heightDp = 640,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun MaskedPlaceholderPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f)) {
                    MaskedPlaceholder(reason = MaskReason.VERIFICATION_CODE)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                ) {
                    MaskedRegionBanner(reason = MaskReason.BANK_CARD, darkOverlay = false)
                    Spacer(Modifier.height(12.dp))
                    MaskedStatusHint()
                }
            }
        }
    }
}
