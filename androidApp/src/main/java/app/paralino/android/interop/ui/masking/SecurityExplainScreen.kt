package app.paralino.android.interop.ui.masking

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.android.interop.ui.interopGoldContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 安全说明页（第五阶段 C 组追加）：用通俗中文讲清四件事——
 * 首次弹窗授权一次开通全部 12 项 + 保存、之后不再逐项弹应用同意窗
 * （截屏/实时屏幕仍每次安卓系统确认，通话每次亲手接听）、验证码
 * 如何被屏蔽、谁能看到什么、如何逐项关闭/撤销（关闭后需重新授权）。
 *
 * 放在 ui/masking/ 与屏蔽设置卡同包：设置卡「为什么要屏蔽？」入口直达本页；
 * 常设授权设置页入口接法见 ui/UI_INTEGRATION.md（本页无状态，只需 onBack）。
 *
 * 文案诚实原则：不写「绝对保证 / 百分之百防黑客」；写清手机已被植入木马
 * 或被 root 时，任何软件都防不住。识别不是百分之百准确也明说。
 */
@Composable
fun SecurityExplainScreen(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        // 顶部：返回 + 标题
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colors.surface)
                        .clickable(onClick = onBack),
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
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("安全说明"),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = L10n.t("共享时，你的验证码和密码是怎么被保护的"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(18.dp))

        // 导语卡
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    AppColors.accentDark.copy(
                        alpha = if (MaterialTheme.colors.isLight) 0.10f else 0.26f,
                    ),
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
                text = L10n.t("一句话：第一次使用、首次申请时弹窗授权，点「同意」一次") +
                    L10n.t("开通全部 12 项功能和保存；之后对方申请直接进入功能、") +
                    L10n.t("不再逐项弹应用同意窗。逐项关闭或撤销后，该项需重新授权；") +
                    L10n.t("截屏/实时屏幕仍每次弹安卓系统确认，通话仍每次亲手接听。") +
                    L10n.t("验证码等敏感内容在离开你的手机之前就被打码；你随时可以") +
                    L10n.t("一键停止、随时逐项关闭或撤销授权。"),
                style = MaterialTheme.typography.body2.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = interopAccentContent(),
                    lineHeight = 20.sp,
                ),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(16.dp))

        SecuritySectionCard(
            icon = CoreAppIcons.NotificationsActive.asPainterResource(),
            title = L10n.t("一、授权怎么弹？截屏/实时屏幕为什么每次弹系统窗？"),
            bullets = listOf(
                L10n.t("应用同意窗只在第一次使用、首次申请时弹：点「同意」一次开通") +
                    L10n.t("全部 12 项功能和保存；之后对方申请直接进入功能，不再逐项") +
                    L10n.t("弹应用同意窗。逐项关闭或撤销后，该项需重新授权。通话不") +
                    L10n.t("自动接听，每次都要亲手接听。"),
                L10n.t("截屏/实时屏幕例外：这是安卓系统自带的保护，防止恶意软件在") +
                    L10n.t("你不知道的时候偷看你的屏幕。"),
                L10n.t("每次截屏或开始实时屏幕，系统都会弹窗让你确认，点「允许」") +
                    L10n.t("才开始；这次的允许只管这一次，下次还要重新点。"),
                L10n.t("这个弹窗是系统弹的，任何软件都伪造不了、也绕不过去——") +
                    L10n.t("包括本软件自己。所以它才是保护验证码的第一道门：你不点") +
                    L10n.t("「允许」，截屏/实时屏幕就不会开始。"),
                L10n.t("如果哪天你没在共享，却突然弹出这个窗，千万别点允许，点取消并检查手机。"),
            ),
        )
        Spacer(Modifier.height(14.dp))

        SecuritySectionCard(
            icon = CoreAppIcons.VisibilityOff.asPainterResource(),
            title = L10n.t("二、验证码是怎么被屏蔽的？"),
            bullets = listOf(
                L10n.t("源头打码：画面在你的手机里先打码，再发出去。验证码的原文") +
                    L10n.t("不传输、也不保存，对方收到的从一开始就是打码版。"),
                L10n.t("敏感应用整屏屏蔽：你打开银行、支付、密码管理这类应用时，") +
                    L10n.t("对方整屏只看到「敏感内容已屏蔽」的占位图。"),
                L10n.t("普通画面局部打码：短信、通知里出现验证码、银行卡号、") +
                    L10n.t("身份证号、手机号码、存款/余额金额时，只把那一小块") +
                    L10n.t("打码，其余画面照常。相册照片保存进保存库前同样先打码。"),
                L10n.t("摄像头不打码：摄像头拍的是真实世界，拍到纸面证件、") +
                    L10n.t("银行卡或另一块屏幕时不会自动打码。开摄像头前请把") +
                    L10n.t("敏感物品移出镜头，共享中随时可一键停止。"),
                L10n.t("认不准就整屏打码：自动识别不是百分之百准确。拿不准这块") +
                    L10n.t("内容安不安全时，宁可整屏挡住，也不冒险漏放。"),
                L10n.t("你这边会有小字提示「敏感内容已屏蔽」，让你知道屏蔽正在生效。"),
            ),
        )
        Spacer(Modifier.height(14.dp))

        SecuritySectionCard(
            icon = CoreAppIcons.Lock.asPainterResource(),
            title = L10n.t("三、谁能看到什么？"),
            bullets = listOf(
                L10n.t("对方：只能看到打码后的画面。首次点「同意」即一次开通全部") +
                    L10n.t("12 项功能并包含保存，不再另弹保存同意窗；你逐项关闭保存") +
                    L10n.t("或撤销后，保存需重新授权。保存的也是打码后的内容。"),
                L10n.t("服务器：只负责转发加密后的数据，看不到画面内容，") +
                    L10n.t("也解不开。就像快递员只送密封的箱子，不知道里面是什么。"),
                L10n.t("保存库：保存在对方手机里的内容是加密存放的，") +
                    L10n.t("打开前还要过应用锁（指纹 / 面容 / 密码）。"),
                L10n.t("记录：每次请求、同意、拒绝、停止、保存都会留下记录，") +
                    L10n.t("事后能查是谁在什么时候看的。"),
            ),
        )
        Spacer(Modifier.height(14.dp))

        SecuritySectionCard(
            icon = CoreAppIcons.Block.asPainterResource(),
            title = L10n.t("四、怎么撤销授权？"),
            bullets = listOf(
                L10n.t("共享中一键停止：共享期间两边都有常驻提示条，点红色「停止」") +
                    L10n.t("立刻结束，不用等对方同意。"),
                L10n.t("逐项关闭/撤销随时可做：在共享设置或常设授权管理页逐项关闭、") +
                    L10n.t("或一键撤销全部授权，立即生效；被关闭/撤销的项之后需重新") +
                    L10n.t("授权，不会自动恢复。"),
                L10n.t("点拒绝才算拒绝：首次申请或需重新授权时收到弹窗，亲手点") +
                    L10n.t("拒绝，对方什么都") +
                    L10n.t("看不到；不理会到过期只是请求过期（暂未同意），") +
                    L10n.t("同样不会偷偷开始。"),
                L10n.t("关闭屏蔽要主人二次确认：屏蔽只能由手机主人在设置里调整，") +
                    L10n.t("关闭时还会弹窗提醒并留下记录，对方改不了你的屏蔽设置。"),
            ),
        )
        Spacer(Modifier.height(16.dp))

        // 诚实边界：不夸大
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.highlightGold.copy(alpha = 0.18f))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Icon(
                painter = CoreAppIcons.Warning.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = interopGoldContent(),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = L10n.t("实话实说：以上保护的前提是手机本身干净。如果手机已经") +
                    L10n.t("被植入木马、或被 root（拿到最高权限），对方能在系统层面") +
                    L10n.t("偷看一切，任何软件都防不住——这时要先清理手机、改密码，") +
                    L10n.t("而不是指望某个应用。平时不乱装来路不明的应用、不点陌生") +
                    L10n.t("链接，就是最好的保护。"),
                style = MaterialTheme.typography.body2.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = interopGoldContent(),
                    lineHeight = 19.sp,
                ),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 一节说明卡：图标方块 + 标题 + 条目列表。 */
@Composable
private fun SecuritySectionCard(
    icon: Painter,
    title: String,
    bullets: List<String>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(20.dp), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppColors.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = interopAccentContent(),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))
        bullets.forEachIndexed { index, bullet ->
            if (index > 0) Spacer(Modifier.height(8.dp))
            Row {
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(AppColors.accent),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = bullet,
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.78f),
                        lineHeight = 20.sp,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Preview(name = L10n.t("安全说明 · 浅色"), showBackground = true, heightDp = 1200)
@Composable
private fun SecurityExplainPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            SecurityExplainScreen(onBack = {})
        }
    }
}

@Preview(
    name = L10n.t("安全说明 · 深色"),
    showBackground = true,
    heightDp = 1200,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun SecurityExplainPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            SecurityExplainScreen(onBack = {})
        }
    }
}
