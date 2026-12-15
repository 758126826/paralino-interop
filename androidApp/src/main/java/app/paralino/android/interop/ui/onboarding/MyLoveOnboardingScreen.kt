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
 * 深玫红主按钮（主题色）。每页上半部为真实图片（原作者仓库
 * 已有资源裁切，见下方图片来源说明），不再用自绘插图；
 * 文案全部为 My Love 自己的功能口径，引导页不提价格。
 *
 * 图片来源与许可（任务 46-A）：仓库内没有人物照片类资源，
 * 原作者引导图本身是卫星航拍图加标记。所以 8 页改用仓库内
 * 最真实的界面与地图资源组合裁切，全部来自本仓库原作者
 * 资源、随仓库以 AGPL-3.0 发布，未联网下载、未生成图片：
 * 注册/建群/发起/位置/查看 5 页裁自 public 目录的原作者
 * 横幅图 paralino_banner_github.jpg 中的真实手机界面
 * （裁切避开原作者字标）；同意页裁自原作者引导页在用的
 * 卫星航拍图 image_map_satellite_lawn.jpg；安全页裁自
 * 地图类型卫星图 image_map_type_satellite；保险库页裁自
 * 深色地图图 image_map_mockup_dark.jpg。裁切成品放在
 * drawable-nodpi 目录，文件名为 onboarding_ 开头。
 * 界面图里是原作者演示数据（英文界面），只作真实感示意，
 * 操作以每页中文 1、2、3 步骤为准。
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
        title = page.title,
        info = page.info,
        buttonText = page.buttonText,
        skipButtonText = "跳过",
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
                            text = page.tag,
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
 * 8 页详细操作流程（中文默认）：注册登录、建群加好友、
 * 位置地图、发起功能、对方同意、查看内容、安全提醒、
 * 保险库与设置。每页配一张真实界面/航拍/地图图片，
 * 按 1、2、3 写清点哪里、对方要做什么、怎样停止。
 */
private enum class MyLoveOnboardingPage(
    val tag: String,
    val title: String,
    val info: String,
    val buttonText: String,
    val chips: List<String>,
    val imageRes: Int,
) {
    START(
        tag = "第 1 步 · 注册登录",
        title = "先注册或登录",
        info = "1. 优先用邮箱注册：填邮箱，点获取验证码，再填邮箱收到的 6 位数字和密码。\n" +
            "2. 也可以切换手机号注册，手机号不需要验证码。\n" +
            "3. 只想先看看可点游客进入，但建群、加好友和共享前必须注册登录。",
        buttonText = "下一步",
        chips = listOf("邮箱优先", "记住密码", "游客先看"),
        imageRes = R.drawable.onboarding_start,
    ),
    GROUP(
        tag = "第 2 步 · 建群加好友",
        title = "先把家人加进来",
        info = "1. 进群组页点创建新群组，把邀请码发给家人；家人点加入群组填邀请码。\n" +
            "2. 也可以点好友，搜索对方注册用的手机号或邮箱，发送申请。\n" +
            "3. 对方同意后，就能从群成员或好友里选择这个人。",
        buttonText = "下一步",
        chips = listOf("创建群组", "邀请码", "搜索好友"),
        imageRes = R.drawable.onboarding_group,
    ),
    LOCATION(
        tag = "第 3 步 · 位置地图",
        title = "在地图上看位置",
        info = "1. 回地图主页，点我的位置可回到自己所在处。\n" +
            "2. 点图层可切换标准、卫星、谷歌、路况地图。\n" +
            "3. 对方同意共享位置后，地图会出现对方小人；点导航可跳高德地图找他。",
        buttonText = "下一步",
        chips = listOf("我的位置", "切换图层", "一键导航"),
        imageRes = R.drawable.onboarding_location,
    ),
    REQUEST(
        tag = "第 4 步 · 发起功能",
        title = "点功能，再选人",
        info = "1. 在创建新群组下方找到功能项目：位置、相册、截屏、实时屏幕、摄像头、麦克风等。\n" +
            "2. 点要用的功能，再点家人或好友，申请会直接发过去。\n" +
            "3. 图标变深表示正在使用；退出查看页会自动停止共享。",
        buttonText = "下一步",
        chips = listOf("点功能", "选家人", "退出即停"),
        imageRes = R.drawable.onboarding_request,
    ),
    CONSENT(
        tag = "第 5 步 · 对方同意",
        title = "第一次要对方同意",
        info = "1. 对方手机会弹窗或通知，点同意后全部功能和保存权限一次开通，以后不再反复弹窗。\n" +
            "2. 不想开的项目，去设置里的共享设置逐项关闭；关闭后对方不能再看该项。\n" +
            "3. 屏幕共享时安卓还会弹系统确认，这是系统规定，必须由手机主人点。",
        buttonText = "下一步",
        chips = listOf("一次同意", "逐项关闭", "系统确认"),
        imageRes = R.drawable.onboarding_consent,
    ),
    VIEW(
        tag = "第 6 步 · 查看内容",
        title = "相册屏幕这样看",
        info = "1. 相册点照片可全屏，左右滑换照片，上下滑退出，双指可放大。\n" +
            "2. 实时屏幕和摄像头下方可选流畅、默认、高清、超清清晰度。\n" +
            "3. 麦克风接通后从扬声器出声；点停止或返回即可结束。",
        buttonText = "下一步",
        chips = listOf("全屏相册", "选清晰度", "随时停止"),
        imageRes = R.drawable.onboarding_view,
    ),
    SAFETY(
        tag = "第 7 步 · 安全提醒",
        title = "SOS、围栏和群聊",
        info = "1. 遇到急事点 SOS，选全部群组或指定群组确认，家人主页会收到并能看实时轨迹。\n" +
            "2. 地点围栏可在地图标记或手画，选监测的人，出圈会提醒并响警报。\n" +
            "3. 顶部聊天图标进群聊，看过消息后未读数字会清掉。",
        buttonText = "下一步",
        chips = listOf("SOS求助", "出圈警报", "群聊"),
        imageRes = R.drawable.onboarding_safety,
    ),
    VAULT(
        tag = "第 8 步 · 保险库设置",
        title = "保存内容在保险库",
        info = "1. 对方同意保存后，截屏、录制屏幕、摄像头录像等按文件夹存在设置里的保险库。\n" +
            "2. 验证码、手机号、银行卡、存款和敏感软件会自动打码。\n" +
            "3. 忘了操作：设置 → 关于 → 重看引导，随时再看一遍。",
        buttonText = "开始使用",
        chips = listOf("保险库", "自动打码", "设置重看"),
        imageRes = R.drawable.onboarding_vault,
    ),
}

/** 每页对应的功能图标（原作者图标库），压在真实图片左上角。 */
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
 * 每页大图：占页面上半部，真实图片铺满圆角卡，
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
            contentDescription = page.tag,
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
            page.chips.forEachIndexed { index, chip ->
                if (index > 0) Spacer(Modifier.width(8.dp))
                OnboardingChip(text = chip)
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
