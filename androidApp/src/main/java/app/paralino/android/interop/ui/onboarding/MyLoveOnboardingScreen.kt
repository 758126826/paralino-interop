package app.paralino.android.interop.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.R
import app.paralino.android.interop.onboarding.OnboardingSeenStore
import app.paralino.android.ui.settings.LanguageSelectorButton
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.onboardingContentTransitionSpec
import app.paralino.core.ui.theme.AppColors

/**
 * My Love 详细操作引导页：8 页教学说明（注册登录 / 建群加好友 /
 * 位置地图 / 发起功能 / 对方同意 / 查看内容 / 安全提醒 / 保险库）。
 *
 * 形式（2026-12-15 按用户截图样式重做）：整页深色粉调底
 * （深梅渐变 + 嫩粉光晕），每页一张深色圆角卡片——卡内自上而下：
 * 步骤标签（粉色胶囊）+ 页码、粉色大标题 + 粉色下划线、
 * 界面示意图（圆角面板 + 粉色描边 + 左上角功能图标徽章，
 * 图下三枚要点胶囊）、分隔线、下方 1/2/3 编号步骤说明
 * （粉色渐变数字圆 + 浅色正文）。卡外底部：页码圆点、
 * 上一页圆钮、粉色渐变「下一步 / 开始使用」主按钮、「跳过」；
 * 左右滑动也可翻页（最后一页左滑不误触完成）。顶部保留品牌
 * 标识与语言选择按钮（看不懂中文先在这里改语言，立即生效，
 * 与法律页、设置页「语言」同一份状态）。
 *
 * 示意图沿用 2026-12-15 按 My Love 实际界面与标签重绘的竖版图
 * （drawable-nodpi，onboarding_ 开头，1080×1150，白玉底嫩粉
 * 点缀）：注册登录（邮箱/验证码/密码/游客进入）、建群加好友
 * （创建/加入群组、邀请码、好友搜索）、位置地图（小人、轨迹、
 * 图层、我的位置、导航）、发起功能（功能框八项与主页宫格同名
 * 同序、选家人）、对方同意（逐项开关、长期授权管理关闭说明、
 * 同意/拒绝）、查看内容（相册网格、实时屏幕/摄像头、清晰度
 * 四档、麦克风波形、停止）、安全提醒（SOS、围栏多边形出圈
 * 提醒、群聊未读）、保险库（按保险库实际类型分文件夹、自动
 * 打码、主页/设置页顶部入口）。深色卡上以完整比例居中展示
 * （不裁切，图中标签全部可见），如手机界面截图嵌在教学卡中。
 * 图中人物/邀请码/聊天为示意数据，操作以每页编号步骤为准。
 * 改功能名/宫格顺序/保险库类型时须同步改图。
 *
 * 文案全部复用现有 mylove_guide_* 字符串（中文默认，英文随
 * 语言切换，其他语言回退英文），不新增字符串；步骤正文按
 * 现有 info 的换行拆成编号行展示。引导页不提价格。
 *
 * 展示时机由调用方决定：法律告知同意后，当前详细版未看过
 * 时主门控展示一次；设置/关于可随时重看。看完最后一页或点
 * 「跳过」都会写入已看标记（[OnboardingSeenStore]），之后不
 * 再自动展示；中途杀进程未看完，下次打开仍会先展示。
 */

// 深色教学卡配色：以 AppColors 深色粉调（darkBackground /
// darkSurface）为基底派生，粉色取嫩粉/嫩红系，保证深底可读。
private val GuideBgTop = Color(0xFF24101C)
private val GuideBgBottom = Color(0xFF12070E)
private val GuideCardTop = Color(0xFF38232F)
private val GuideCardBottom = Color(0xFF25141F)
private val GuideText = Color(0xFFF9EDF2)
private val GuideMuted = Color(0xFFDDB9C7)
private val GuideFaint = Color(0xFFB08D9B)

/** info 步骤行首的「1. 」编号前缀，展示时换成粉色数字圆。 */
private val StepPrefixRegex = Regex("^\\d+[.、]\\s*")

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
    val pageCount = MyLoveOnboardingPage.entries.size
    val isLastPage = pageIndex == pageCount - 1

    val finish: () -> Unit = {
        seenStore.markSeen()
        onFinish()
    }
    val goNext: () -> Unit = {
        if (isLastPage) {
            finish()
        } else {
            pageIndex += 1
        }
    }
    val goPrev: () -> Unit = {
        if (pageIndex > 0) {
            pageIndex -= 1
        }
    }

    BackHandler(enabled = pageIndex > 0) {
        pageIndex -= 1
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(GuideBgTop, GuideBgBottom),
                ),
            ),
    ) {
        // 背景嫩粉光晕：右上与左下两团柔光，衬托深色卡。
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 90.dp, y = (-90).dp)
                .size(280.dp)
                .clip(CircleShape)
                .background(AppColors.rose.copy(alpha = 0.16f)),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-110).dp, y = 110.dp)
                .size(300.dp)
                .clip(CircleShape)
                .background(AppColors.accent.copy(alpha = 0.12f)),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 顶部：品牌标识 + 语言选择（保留原入口与状态）。
            Row(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = CoreAppIcons.LauncherLogo.asPainterResource(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppColors.accentDark),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "My ",
                    style = MaterialTheme.typography.h6.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = GuideText,
                )
                Text(
                    text = "Love",
                    style = MaterialTheme.typography.h6.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = AppColors.accent,
                )
                Spacer(Modifier.weight(1f))
                LanguageSelectorButton()
            }

            // 阅读进度条：粉色渐变填充，宽度随页码推进。
            Box(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(Color.White.copy(alpha = 0.10f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(
                            fraction = (pageIndex + 1).toFloat() / pageCount,
                        )
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    AppColors.rose,
                                    AppColors.accent,
                                ),
                            ),
                        ),
                )
            }
            Spacer(Modifier.height(14.dp))

            // 教学卡：翻页时整卡上下滑入滑出（与原引导同款动画）。
            AnimatedContent(
                targetState = pageIndex,
                transitionSpec = onboardingContentTransitionSpec(),
                label = "onboarding guide card",
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .pointerInput(pageIndex, isLastPage) {
                        var totalDragX = 0f
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                when {
                                    // 左滑下一页；最后一页不误触完成。
                                    totalDragX < -90f && !isLastPage ->
                                        pageIndex += 1
                                    totalDragX > 90f && pageIndex > 0 ->
                                        pageIndex -= 1
                                }
                                totalDragX = 0f
                            },
                            onDragCancel = { totalDragX = 0f },
                        ) { _, dragAmount ->
                            totalDragX += dragAmount
                        }
                    },
            ) { index ->
                GuideCard(
                    page = MyLoveOnboardingPage.entries[index],
                    pageIndex = index,
                    pageCount = pageCount,
                )
            }

            Spacer(Modifier.height(16.dp))
            PageDots(pageCount = pageCount, currentIndex = pageIndex)
            Spacer(Modifier.height(14.dp))

            // 底部操作：上一页圆钮（非首页）+ 下一步/开始使用 + 跳过。
            Row(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pageIndex > 0) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.07f))
                            .border(
                                1.dp,
                                AppColors.accent.copy(alpha = 0.35f),
                                CircleShape,
                            )
                            .clickable { goPrev() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "‹",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.accentLight,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .shadow(
                            elevation = 10.dp,
                            shape = RoundedCornerShape(percent = 50),
                            spotColor = AppColors.rose,
                        )
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    AppColors.roseStrong,
                                    AppColors.accentDark,
                                ),
                            ),
                        )
                        .clickable { goNext() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (isLastPage) R.string.mylove_guide_start
                            else R.string.mylove_guide_next
                        ) + if (isLastPage) "" else "  ›",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
                if (!isLastPage) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .height(54.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .clickable { finish() }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.mylove_guide_skip),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GuideMuted,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 单页教学卡：深色渐变卡 + 粉色描边，内含步骤标签/页码、
 * 粉色标题、界面示意图与要点胶囊、编号步骤说明。
 * 内容超高时卡内滚动（第 5 页步骤较长），每页滚动位置独立。
 */
@Composable
private fun GuideCard(
    page: MyLoveOnboardingPage,
    pageIndex: Int,
    pageCount: Int,
) {
    val cardShape = RoundedCornerShape(28.dp)
    val scrollState = remember(pageIndex) { ScrollState(0) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .shadow(
                elevation = 16.dp,
                shape = cardShape,
                spotColor = Color.Black,
            )
            .clip(cardShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(GuideCardTop, GuideCardBottom),
                ),
            )
            .border(
                1.dp,
                AppColors.accent.copy(alpha = 0.28f),
                cardShape,
            )
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 20.dp),
    ) {
        // 步骤标签 + 页码。
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppColors.accent.copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        AppColors.accent.copy(alpha = 0.38f),
                        RoundedCornerShape(percent = 50),
                    )
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stringResource(page.tagRes),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.accentLight,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "${pageIndex + 1} / $pageCount",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = GuideFaint,
            )
        }

        Spacer(Modifier.height(14.dp))

        // 粉色大标题 + 粉色渐变下划线。
        Text(
            text = stringResource(page.titleRes),
            fontSize = 26.sp,
            lineHeight = 34.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.accentLight,
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(AppColors.rose, AppColors.accent),
                    ),
                ),
        )

        Spacer(Modifier.height(18.dp))

        // 界面示意图：完整比例居中，粉色描边面板 + 图标徽章。
        GuideDiagram(page = page)

        Spacer(Modifier.height(14.dp))

        // 要点胶囊：本页三个关键词。
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            page.chipRes.forEach { chipRes ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(
                            1.dp,
                            AppColors.accent.copy(alpha = 0.30f),
                            RoundedCornerShape(percent = 50),
                        )
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(chipRes),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.accentLight,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        // 分隔线：两端渐隐的粉色细线。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            AppColors.accent.copy(alpha = 0.45f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Spacer(Modifier.height(16.dp))

        // 编号步骤说明：复用现有 info，按行拆分展示。
        val steps = stringResource(page.infoRes)
            .split("\n")
            .map { it.trim().replace(StepPrefixRegex, "") }
            .filter { it.isNotEmpty() }
        steps.forEachIndexed { stepIndex, stepText ->
            if (stepIndex > 0) {
                Spacer(Modifier.height(14.dp))
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    AppColors.rose,
                                    AppColors.accentDark,
                                ),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${stepIndex + 1}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stepText,
                    fontSize = 15.sp,
                    lineHeight = 23.sp,
                    color = GuideText,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * 界面示意图面板：竖版示意图（1080×1150）完整比例展示，
 * 宽度取卡内宽的 84%（上限 340dp），圆角 + 粉色描边 +
 * 柔影，左上角压功能图标徽章，深色卡上如界面截图。
 */
@Composable
private fun GuideDiagram(page: MyLoveOnboardingPage) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val diagramWidth =
            if (maxWidth * 0.84f > 340.dp) 340.dp else maxWidth * 0.84f
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(diagramWidth),
        ) {
            val diagramShape = RoundedCornerShape(20.dp)
            Image(
                painter = painterResource(id = page.imageRes),
                contentDescription = stringResource(page.tagRes),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1080f / 1150f)
                    .shadow(
                        elevation = 12.dp,
                        shape = diagramShape,
                        spotColor = AppColors.rose,
                    )
                    .clip(diagramShape)
                    .border(
                        1.dp,
                        AppColors.accent.copy(alpha = 0.45f),
                        diagramShape,
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-10).dp, y = (-10).dp)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(GuideCardTop)
                    .border(
                        1.dp,
                        AppColors.accent.copy(alpha = 0.55f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = onboardingIcon(page),
                    contentDescription = null,
                    tint = AppColors.accentLight,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/**
 * 8 页详细操作流程（文案在 strings_mylove.xml）：注册登录、
 * 建群加好友、位置地图、发起功能、对方同意、查看内容、
 * 安全提醒、保险库与设置。每页配一张按实际界面重绘的
 * 示意图，按 1、2、3 写清点哪里、对方要做什么、怎样停止。
 */
private enum class MyLoveOnboardingPage(
    val tagRes: Int,
    val titleRes: Int,
    val infoRes: Int,
    val chipRes: List<Int>,
    val imageRes: Int,
) {
    START(
        tagRes = R.string.mylove_guide_p1_tag,
        titleRes = R.string.mylove_guide_p1_title,
        infoRes = R.string.mylove_guide_p1_info,
        chipRes = listOf(
            R.string.mylove_guide_p1_chip1,
            R.string.mylove_guide_p1_chip2,
            R.string.mylove_guide_p1_chip3,
        ),
        imageRes = R.drawable.onboarding_start,
    ),
    GROUP(
        tagRes = R.string.mylove_guide_p2_tag,
        titleRes = R.string.mylove_guide_p2_title,
        infoRes = R.string.mylove_guide_p2_info,
        chipRes = listOf(
            R.string.mylove_guide_p2_chip1,
            R.string.mylove_guide_p2_chip2,
            R.string.mylove_guide_p2_chip3,
        ),
        imageRes = R.drawable.onboarding_group,
    ),
    LOCATION(
        tagRes = R.string.mylove_guide_p3_tag,
        titleRes = R.string.mylove_guide_p3_title,
        infoRes = R.string.mylove_guide_p3_info,
        chipRes = listOf(
            R.string.mylove_guide_p3_chip1,
            R.string.mylove_guide_p3_chip2,
            R.string.mylove_guide_p3_chip3,
        ),
        imageRes = R.drawable.onboarding_location,
    ),
    REQUEST(
        tagRes = R.string.mylove_guide_p4_tag,
        titleRes = R.string.mylove_guide_p4_title,
        infoRes = R.string.mylove_guide_p4_info,
        chipRes = listOf(
            R.string.mylove_guide_p4_chip1,
            R.string.mylove_guide_p4_chip2,
            R.string.mylove_guide_p4_chip3,
        ),
        imageRes = R.drawable.onboarding_request,
    ),
    CONSENT(
        tagRes = R.string.mylove_guide_p5_tag,
        titleRes = R.string.mylove_guide_p5_title,
        infoRes = R.string.mylove_guide_p5_info,
        chipRes = listOf(
            R.string.mylove_guide_p5_chip1,
            R.string.mylove_guide_p5_chip2,
            R.string.mylove_guide_p5_chip3,
        ),
        imageRes = R.drawable.onboarding_consent,
    ),
    VIEW(
        tagRes = R.string.mylove_guide_p6_tag,
        titleRes = R.string.mylove_guide_p6_title,
        infoRes = R.string.mylove_guide_p6_info,
        chipRes = listOf(
            R.string.mylove_guide_p6_chip1,
            R.string.mylove_guide_p6_chip2,
            R.string.mylove_guide_p6_chip3,
        ),
        imageRes = R.drawable.onboarding_view,
    ),
    SAFETY(
        tagRes = R.string.mylove_guide_p7_tag,
        titleRes = R.string.mylove_guide_p7_title,
        infoRes = R.string.mylove_guide_p7_info,
        chipRes = listOf(
            R.string.mylove_guide_p7_chip1,
            R.string.mylove_guide_p7_chip2,
            R.string.mylove_guide_p7_chip3,
        ),
        imageRes = R.drawable.onboarding_safety,
    ),
    VAULT(
        tagRes = R.string.mylove_guide_p8_tag,
        titleRes = R.string.mylove_guide_p8_title,
        infoRes = R.string.mylove_guide_p8_info,
        chipRes = listOf(
            R.string.mylove_guide_p8_chip1,
            R.string.mylove_guide_p8_chip2,
            R.string.mylove_guide_p8_chip3,
        ),
        imageRes = R.drawable.onboarding_vault,
    ),
}

/** 每页对应的功能图标（原作者图标库），压在示意图左上角。 */
@Composable
private fun onboardingIcon(page: MyLoveOnboardingPage): Painter =
    when (page) {
        MyLoveOnboardingPage.START -> CoreAppIcons.AccountCircle
        MyLoveOnboardingPage.GROUP -> CoreAppIcons.Groups
        MyLoveOnboardingPage.LOCATION -> CoreAppIcons.ShareLocation
        MyLoveOnboardingPage.REQUEST -> CoreAppIcons.PhoneAndroid
        MyLoveOnboardingPage.CONSENT -> CoreAppIcons.CheckCircle
        MyLoveOnboardingPage.VIEW -> CoreAppIcons.Visibility
        MyLoveOnboardingPage.SAFETY -> CoreAppIcons.Warning
        MyLoveOnboardingPage.VAULT -> CoreAppIcons.ShieldLock
    }.asPainterResource()

/** 页码圆点：当前页嫩红长条，其余嫩粉小点（深底版）。 */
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
                    .width(if (index == currentIndex) 24.dp else 8.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(
                        if (index == currentIndex) {
                            AppColors.rose
                        } else {
                            AppColors.accent.copy(alpha = 0.30f)
                        },
                    ),
            )
        }
    }
}
