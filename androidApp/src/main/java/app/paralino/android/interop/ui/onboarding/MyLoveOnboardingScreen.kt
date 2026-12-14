package app.paralino.android.interop.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.onboarding.OnboardingSeenStore
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.BaseOnboardingHeaderContent
import app.paralino.core.ui.components.BaseOnboardingScreen
import app.paralino.core.ui.theme.AppColors

/**
 * My Love 功能说明页（第二十五阶段）：6 页中文说明，复用分页
 * 说明骨架（[BaseOnboardingScreen] + [BaseOnboardingHeaderContent]，
 * 顶部双心品牌图标 + 「My Love」），白玉底、嫩粉/嫩红点缀、
 * 深玫红主按钮（主题色）。插图为本页自绘卡片，不引用任何旧
 * 说明页插图组件，文案全部为 My Love 自己的功能口径。
 *
 * 展示时机由调用方决定：首次打开未看过时主门控先展示本页；
 * 主壳「功能说明」与设置/关于可随时重看。看完最后一页或点
 * 「跳过」都会写入已看标记（[OnboardingSeenStore]），之后不
 * 再自动展示；中途杀进程未看完，下次打开仍会先展示。
 */
@Composable
fun MyLoveOnboardingScreen(
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val seenStore = remember(context) {
        OnboardingSeenStore(context.applicationContext)
    }
    var pageIndex by rememberSaveable { mutableStateOf(0) }
    val page = MyLoveOnboardingPage.entries[pageIndex]
    val isLastPage = pageIndex == MyLoveOnboardingPage.entries.lastIndex

    val finish: () -> Unit = {
        seenStore.markSeen()
        onFinish()
    }

    BackHandler(enabled = pageIndex > 0) {
        pageIndex -= 1
    }

    BaseOnboardingScreen(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .background(AppColors.lightBackground),
        order = pageIndex,
        title = page.title,
        info = page.info,
        buttonText = page.buttonText,
        skipButtonText = "跳过",
        contentSizeRatio = 0.34f,
        minHeaderSize = 380.dp,
        onSkip = if (isLastPage) null else finish,
        onNext = {
            if (isLastPage) {
                finish()
            } else {
                pageIndex += 1
            }
        },
        headerContent = {
            BaseOnboardingHeaderContent(
                titleKey = pageIndex,
                animatedContentKey = pageIndex,
                titleTag = "My Love",
                content = { index ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = page.tag,
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = AppColors.accentDark,
                        )
                        Spacer(Modifier.height(14.dp))
                        OnboardingIllustration(
                            page = MyLoveOnboardingPage.entries[index],
                        )
                        Spacer(Modifier.height(18.dp))
                        PageDots(
                            pageCount = MyLoveOnboardingPage.entries.size,
                            currentIndex = index,
                        )
                    }
                },
            )
        },
    )
}

/**
 * 6 页文案（中文默认）：①欢迎与位置共享 ②互通必须同意
 * ③免费半屏截屏 ④¥50 解锁与邀请减免 ⑤隐私与打码
 * ⑥开始使用。收费口径与付费墙一致：¥50 一次付清，
 * 邀请一人减 ¥2、邀满 25 人免费。
 */
private enum class MyLoveOnboardingPage(
    val tag: String,
    val title: String,
    val info: String,
    val buttonText: String,
    val chips: List<String>,
) {
    WELCOME(
        tag = "位置共享",
        title = "欢迎使用 My Love",
        info = "和家人互相确认后，就能在地图上看到彼此的位置。" +
            "地图用的是高德地图，国内直接打开就能用，不用翻墙。",
        buttonText = "下一步",
        chips = listOf("高德地图", "国内直连", "互相确认"),
    ),
    CONSENT(
        tag = "互通同意",
        title = "先同意，再互通",
        info = "相册、屏幕、摄像头、麦克风这些互通功能，必须对方" +
            "同意才能查看。对方随时可以停止，停止后立刻断开。",
        buttonText = "下一步",
        chips = listOf("相册", "屏幕", "摄像头", "麦克风"),
    ),
    FREE_CAPTURE(
        tag = "免费截屏",
        title = "免费截屏看一半",
        info = "免费截屏只显示右半边，左半边是马赛克。保存下来的" +
            "半屏图，付费解锁后可以完整打开，不用重新截。",
        buttonText = "下一步",
        chips = listOf("右半可见", "左半马赛克"),
    ),
    PAID_UNLOCK(
        tag = "付费解锁",
        title = "¥50 一次解锁",
        info = "付 ¥50 解锁完整截屏、摄像头和屏幕功能，一次付清。" +
            "邀请一人减 ¥2，邀满 25 人直接免费。",
        buttonText = "下一步",
        chips = listOf("完整截屏", "摄像头", "屏幕"),
    ),
    PRIVACY(
        tag = "隐私保护",
        title = "隐私有加密保护",
        info = "数据存在自己的服务器上，传输加密。验证码、银行卡号、" +
            "身份证号会自动打码，短信、银行等敏感页面整屏遮挡。",
        buttonText = "下一步",
        chips = listOf("加密传输", "验证码打码", "自己服务器"),
    ),
    START(
        tag = "开始使用",
        title = "准备好了吗？",
        info = "推荐用邮箱注册，注册后就能绑定家人。也可以先以" +
            "游客身份进入看地图和功能，绑定、邀请、付费时再注册。",
        buttonText = "开始使用",
        chips = listOf("邮箱注册优先", "游客先看看"),
    ),
}

/** 每页插图：白卡 + 嫩粉圆底图标（截屏/付费页为自绘示意）。 */
@Composable
private fun OnboardingIllustration(page: MyLoveOnboardingPage) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(248.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(AppColors.lightSurface)
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(24.dp)),
        contentAlignment = Alignment.Center,
    ) {
        // 背景嫩粉光晕（白玉卡内点缀，不抢正文）。
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(120.dp)
                .clip(CircleShape)
                .background(AppColors.accent.copy(alpha = 0.16f)),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(88.dp)
                .clip(CircleShape)
                .background(AppColors.rose.copy(alpha = 0.12f)),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            when (page) {
                MyLoveOnboardingPage.FREE_CAPTURE -> HalfMosaicIllustration()
                MyLoveOnboardingPage.PAID_UNLOCK -> PriceIllustration()
                MyLoveOnboardingPage.START -> BrandIllustration()
                else -> IconIllustration(page = page)
            }
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                page.chips.forEachIndexed { index, chip ->
                    if (index > 0) Spacer(Modifier.width(8.dp))
                    OnboardingChip(text = chip)
                }
            }
        }
    }
}

@Composable
private fun IconIllustration(page: MyLoveOnboardingPage) {
    val icon: Painter = when (page) {
        MyLoveOnboardingPage.WELCOME -> CoreAppIcons.ShareLocation.asPainterResource()
        MyLoveOnboardingPage.CONSENT -> CoreAppIcons.CheckCircle.asPainterResource()
        MyLoveOnboardingPage.PRIVACY -> CoreAppIcons.ShieldLock.asPainterResource()
        else -> CoreAppIcons.Visibility.asPainterResource()
    }
    Box(
        modifier = Modifier
            .size(104.dp)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    listOf(AppColors.roseLight, AppColors.accent.copy(alpha = 0.45f)),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = icon,
            contentDescription = null,
            tint = AppColors.accentDark,
            modifier = Modifier.size(52.dp),
        )
    }
}

/** 免费截屏示意：左半马赛克格、右半嫩粉清楚可见。 */
@Composable
private fun HalfMosaicIllustration() {
    Row(
        modifier = Modifier
            .width(168.dp)
            .height(118.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(16.dp)),
    ) {
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            repeat(5) { row ->
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    repeat(4) { column ->
                        val shade = if ((row + column) % 2 == 0) {
                            AppColors.accent.copy(alpha = 0.35f)
                        } else {
                            AppColors.inkSecondary.copy(alpha = 0.28f)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(shade),
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(
                    Brush.linearGradient(
                        listOf(AppColors.accent, AppColors.rose),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.Visibility.asPainterResource(),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

/** 付费示意：¥50 大字 + 邀请减免一行。 */
@Composable
private fun PriceIllustration() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "¥50",
            fontSize = 56.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.accentDark,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "邀请一人 -¥2 · 邀满 25 人免费",
            style = MaterialTheme.typography.body1.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = AppColors.ink,
            textAlign = TextAlign.Center,
        )
    }
}

/** 最后一页品牌示意：双心图标大图 + My Love。 */
@Composable
private fun BrandIllustration() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Image(
            painter = CoreAppIcons.LauncherLogo.asPainterResource(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(96.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "My Love",
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            color = AppColors.accentDark,
        )
    }
}

@Composable
private fun OnboardingChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(AppColors.jadeInset)
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(percent = 50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = AppColors.accentDark,
        )
    }
}

/** 页码圆点：当前页嫩红长条，其余嫩粉小点。 */
@Composable
private fun PageDots(pageCount: Int, currentIndex: Int) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(pageCount) { index ->
            if (index > 0) Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .height(8.dp)
                    .width(if (index == currentIndex) 22.dp else 8.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(
                        if (index == currentIndex) {
                            AppColors.rose
                        } else {
                            AppColors.accent.copy(alpha = 0.45f)
                        },
                    ),
            )
        }
    }
}
