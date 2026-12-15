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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.R
import app.paralino.android.interop.onboarding.OnboardingSeenStore
import app.paralino.android.ui.settings.LanguageSelectorButton
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.BaseOnboardingHeaderContent
import app.paralino.core.ui.components.BaseOnboardingScreen
import app.paralino.core.ui.theme.AppColors

/**
 * My Love 详细操作引导页：8 页中文说明，复用分页说明骨架
 * （[BaseOnboardingScreen] + [BaseOnboardingHeaderContent]，
 * 顶部双心品牌图标 + 「My Love」），白玉底、嫩粉/嫩红点缀、
 * 深玫红主按钮（主题色）。文案全部为 My Love 自己的功能
 * 口径，引导页不提价格。
 *
 * 图片（2026-12-15 重绘）：旧图裁自原作者横幅/航拍/地图
 * 资源，与本页功能多处对不上（同意页是航拍草地、查看页
 * 是设备统计、安全页是高速公路、保险库页是深色地图，
 * 且带原作者英文演示数据）。现 8 页全部按 My Love 实际
 * 界面与标签重绘为示意图（白玉底、嫩粉点缀、页首双心
 * 「My Love」），逐页对应：注册登录（邮箱/验证码/密码/
 * 游客进入）、建群加好友（创建/加入群组、邀请码、好友
 * 搜索）、位置地图（小人、轨迹、图层、我的位置、导航）、
 * 发起功能（功能框八项与主页宫格同名同序、选家人）、
 * 对方同意（逐项开关、长期授权管理关闭说明、同意/拒绝）、
 * 查看内容（相册网格、实时屏幕/摄像头、清晰度四档、
 * 麦克风波形、停止）、安全提醒（SOS、围栏多边形出圈
 * 提醒、群聊未读）、保险库（按保险库实际类型分文件夹、
 * 自动打码、主页/设置页顶部入口）。图片为竖版
 * 1080×1150，接近图片框比例，避免横图 Crop 裁掉两侧；
 * 关键内容避开左上图标徽章与底部要点标签的叠加区。
 * 成品在 drawable-nodpi 目录，文件名为 onboarding_ 开头；
 * 图中人物/邀请码/聊天为示意数据，操作以每页 1、2、3
 * 步骤为准。改功能名/宫格顺序/保险库类型时须同步改图。
 *
 * 展示时机由调用方决定：法律告知同意后，当前详细版未看过
 * 时主门控展示一次；设置/关于可随时重看。看完最后一页或点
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        // 顶部语言选择：看不懂中文先在这里改语言，立即生效，
        // 与法律页、设置页「语言」同一份状态。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            LanguageSelectorButton()
        }
        BaseOnboardingScreen(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        order = pageIndex,
        title = stringResource(page.titleRes),
        info = stringResource(page.infoRes),
        buttonText = stringResource(
            if (isLastPage) R.string.mylove_guide_start
            else R.string.mylove_guide_next
        ),
        skipButtonText = stringResource(R.string.mylove_guide_skip),
        contentSizeRatio = 0.30f,
        minHeaderSize = 520.dp,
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
                            .padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(page.tagRes),
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = AppColors.accentDark,
                        )
                        Spacer(Modifier.height(8.dp))
                        OnboardingPhoto(
                            page = MyLoveOnboardingPage.entries[index],
                        )
                        Spacer(Modifier.height(10.dp))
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
}

/**
 * 8 页详细操作流程（中文默认，文案在 strings_mylove.xml，
 * 中文/英文随语言切换，其他语言回退英文）：注册登录、建群加好友、
 * 位置地图、发起功能、对方同意、查看内容、安全提醒、
 * 保险库与设置。每页配一张按实际界面重绘的示意图，
 * 按 1、2、3 写清点哪里、对方要做什么、怎样停止。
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

/**
 * 每页大图：占页面上半部，示意图铺满圆角卡，
 * 左上角功能图标徽章，要点小标签压在图片底部。
 */
@Composable
private fun OnboardingPhoto(page: MyLoveOnboardingPage) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(392.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(AppColors.lightGlassSurface)
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(28.dp)),
    ) {
        Image(
            painter = painterResource(id = page.imageRes),
            contentDescription = stringResource(page.tagRes),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(14.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(AppColors.lightSurface.copy(alpha = 0.92f))
                .border(1.dp, AppColors.jadeBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = onboardingIcon(page),
                contentDescription = null,
                tint = AppColors.accentDark,
                modifier = Modifier.size(24.dp),
            )
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            page.chipRes.forEachIndexed { index, chipRes ->
                if (index > 0) Spacer(Modifier.width(8.dp))
                OnboardingChip(text = stringResource(chipRes))
            }
        }
    }
}

@Composable
private fun OnboardingChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(AppColors.lightSurface.copy(alpha = 0.92f))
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
