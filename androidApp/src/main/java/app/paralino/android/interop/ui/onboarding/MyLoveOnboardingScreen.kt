package app.paralino.android.interop.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.onboarding.OnboardingSeenStore
import app.paralino.core.ui.components.BaseOnboardingHeaderContent
import app.paralino.core.ui.components.BaseOnboardingScreen
import app.paralino.core.ui.theme.AppColors

/**
 * My Love 详细操作引导页：8 页中文说明，复用分页说明骨架
 * （[BaseOnboardingScreen] + [BaseOnboardingHeaderContent]，
 * 顶部双心品牌图标 + 「My Love」），白玉底、嫩粉/嫩红点缀、
 * 深玫红主按钮（主题色）。每页上半部为大插图（Compose Canvas
 * 自绘矢量场景，无图片资源），文案全部为 My Love 自己的功能
 * 口径；引导页不提价格。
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

    BaseOnboardingScreen(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        order = pageIndex,
        title = page.title,
        info = page.info,
        buttonText = page.buttonText,
        skipButtonText = "跳过",
        contentSizeRatio = 0.42f,
        minHeaderSize = 390.dp,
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
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = page.tag,
                            style = MaterialTheme.typography.body2.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = AppColors.accentDark,
                        )
                        Spacer(Modifier.height(10.dp))
                        OnboardingIllustration(
                            page = MyLoveOnboardingPage.entries[index],
                        )
                        Spacer(Modifier.height(14.dp))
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
 * 8 页详细操作流程（中文默认）：注册登录、建群加好友、
 * 位置地图、发起功能、首次同意、查看内容、安全提醒、
 * 保险库与设置。插图为自绘场景，不使用原作者品牌图片；
 * 每页按 1、2、3 写清点哪里、对方要做什么、怎样停止。
 */
private enum class MyLoveOnboardingPage(
    val tag: String,
    val title: String,
    val info: String,
    val buttonText: String,
    val chips: List<String>,
    val scene: Int,
) {
    START(
        tag = "第 1 步 · 注册登录",
        title = "先注册或登录",
        info = "1. 优先用邮箱注册：填邮箱，点获取验证码，再填邮箱收到的 6 位数字和密码。\n" +
            "2. 也可以切换手机号注册，手机号不需要验证码。\n" +
            "3. 只想先看看可点游客进入，但建群、加好友和共享前必须注册登录。",
        buttonText = "下一步",
        chips = listOf("邮箱优先", "记住密码", "游客先看"),
        scene = 5,
    ),
    GROUP(
        tag = "第 2 步 · 建群加好友",
        title = "先把家人加进来",
        info = "1. 进群组页点创建新群组，把邀请码发给家人；家人点加入群组填邀请码。\n" +
            "2. 也可以点好友，搜索对方注册用的手机号或邮箱，发送申请。\n" +
            "3. 对方同意后，就能从群成员或好友里选择这个人。",
        buttonText = "下一步",
        chips = listOf("创建群组", "邀请码", "搜索好友"),
        scene = 4,
    ),
    LOCATION(
        tag = "第 3 步 · 位置地图",
        title = "在地图上看位置",
        info = "1. 回地图主页，点我的位置可回到自己所在处。\n" +
            "2. 点图层可切换标准、卫星、谷歌、路况地图。\n" +
            "3. 对方同意共享位置后，地图会出现对方小人；点导航可跳高德地图找他。",
        buttonText = "下一步",
        chips = listOf("我的位置", "切换图层", "一键导航"),
        scene = 0,
    ),
    REQUEST(
        tag = "第 4 步 · 发起功能",
        title = "点功能，再选人",
        info = "1. 在创建新群组下方找到功能项目：位置、相册、截屏、实时屏幕、摄像头、麦克风等。\n" +
            "2. 点要用的功能，再点家人或好友，申请会直接发过去。\n" +
            "3. 图标变深表示正在使用；退出查看页会自动停止共享。",
        buttonText = "下一步",
        chips = listOf("点功能", "选家人", "退出即停"),
        scene = 1,
    ),
    CONSENT(
        tag = "第 5 步 · 对方同意",
        title = "第一次要对方同意",
        info = "1. 对方手机会弹窗或通知，点同意后全部功能和保存权限一次开通，以后不再反复弹窗。\n" +
            "2. 不想开的项目，去设置里的共享设置逐项关闭；关闭后对方不能再看该项。\n" +
            "3. 屏幕共享时安卓还会弹系统确认，这是系统规定，必须由手机主人点。",
        buttonText = "下一步",
        chips = listOf("一次同意", "逐项关闭", "系统确认"),
        scene = 1,
    ),
    VIEW(
        tag = "第 6 步 · 查看内容",
        title = "相册屏幕这样看",
        info = "1. 相册点照片可全屏，左右滑换照片，上下滑退出，双指可放大。\n" +
            "2. 实时屏幕和摄像头下方可选流畅、默认、高清、超清清晰度。\n" +
            "3. 麦克风接通后从扬声器出声；点停止或返回即可结束。",
        buttonText = "下一步",
        chips = listOf("全屏相册", "选清晰度", "随时停止"),
        scene = 2,
    ),
    SAFETY(
        tag = "第 7 步 · 安全提醒",
        title = "SOS、围栏和群聊",
        info = "1. 遇到急事点 SOS，选全部群组或指定群组确认，家人主页会收到并能看实时轨迹。\n" +
            "2. 地点围栏可在地图标记或手画，选监测的人，出圈会提醒并响警报。\n" +
            "3. 顶部聊天图标进群聊，看过消息后未读数字会清掉。",
        buttonText = "下一步",
        chips = listOf("SOS求助", "出圈警报", "群聊"),
        scene = 0,
    ),
    VAULT(
        tag = "第 8 步 · 保险库设置",
        title = "保存内容在保险库",
        info = "1. 对方同意保存后，截屏、录制屏幕、摄像头录像等按文件夹存在设置里的保险库。\n" +
            "2. 验证码、手机号、银行卡、存款和敏感软件会自动打码。\n" +
            "3. 忘了操作：设置 → 关于 → 重看引导，随时再看一遍。",
        buttonText = "开始使用",
        chips = listOf("保险库", "自动打码", "设置重看"),
        scene = 3,
    ),
}

/**
 * 每页大插图：占页面上半部，白玉嫩粉卡内 Canvas 自绘场景
 * （地图定位针 / 同意双心 / 完整截屏 / 隐私盾牌打码 /
 * 邀请好友 / 开始使用），要点小标签压在插图底部。
 */
@Composable
private fun OnboardingIllustration(page: MyLoveOnboardingPage) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(248.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(AppColors.lightGlassSurface)
            .border(1.dp, AppColors.jadeBorder, RoundedCornerShape(28.dp)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawGuideScene(page.scene)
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

private val ScenePink = AppColors.accent
private val ScenePinkLight = AppColors.accentLight
private val ScenePinkDeep = AppColors.accentDark
private val SceneRose = AppColors.rose
private val SceneRoseStrong = AppColors.roseStrong
private val SceneRoseLight = AppColors.roseLight
private val SceneJadeInset = AppColors.jadeInset
private val SceneWhite = Color.White
private val SceneInk = AppColors.ink
private val SceneMuted = AppColors.inkSecondary

// ---- 自绘插图场景（Compose Canvas 矢量绘制，无图片资源）----
// kind 与页序一一对应：0 位置地图 1 同意双心 2 完整截屏
// 3 隐私盾牌打码 4 邀请好友 5 开始使用。白玉底、嫩粉/嫩红配色。

private fun DrawScope.drawGuideScene(kind: Int) {
    // 背景：白玉嫩粉渐变 + 柔光圆 + 小圆点
    drawRect(
        brush = Brush.verticalGradient(
            listOf(SceneRoseLight, SceneJadeInset, SceneWhite),
        ),
    )
    drawCircle(ScenePink.copy(alpha = 0.20f), size.minDimension * 0.34f,
        Offset(size.width * 0.92f, size.height * 0.08f))
    drawCircle(SceneRose.copy(alpha = 0.14f), size.minDimension * 0.26f,
        Offset(size.width * 0.04f, size.height * 0.94f))
    drawCircle(ScenePinkLight.copy(alpha = 0.35f), size.minDimension * 0.16f,
        Offset(size.width * 0.10f, size.height * 0.16f))
    for (i in 0..4) {
        drawCircle(ScenePink.copy(alpha = 0.45f), 3.5f,
            Offset(size.width * (0.08f + i * 0.05f), size.height * 0.90f))
        drawCircle(SceneRose.copy(alpha = 0.40f), 3.5f,
            Offset(size.width * (0.74f + i * 0.05f), size.height * 0.10f))
    }
    when (kind) {
        0 -> drawMapScene()
        1 -> drawConsentScene()
        2 -> drawCaptureScene()
        3 -> drawPrivacyScene()
        4 -> drawInviteScene()
        else -> drawStartScene()
    }
}

/** 爱心路径：中心 (cx, cy)，s 约为爱心宽度。 */
private fun heartPath(cx: Float, cy: Float, s: Float): Path = Path().apply {
    moveTo(cx, cy + s * 0.40f)
    cubicTo(cx - s * 0.58f, cy + s * 0.06f, cx - s * 0.50f, cy - s * 0.44f,
        cx - s * 0.23f, cy - s * 0.44f)
    cubicTo(cx - s * 0.08f, cy - s * 0.44f, cx, cy - s * 0.32f, cx, cy - s * 0.19f)
    cubicTo(cx, cy - s * 0.32f, cx + s * 0.08f, cy - s * 0.44f,
        cx + s * 0.23f, cy - s * 0.44f)
    cubicTo(cx + s * 0.50f, cy - s * 0.44f, cx + s * 0.58f, cy + s * 0.06f,
        cx, cy + s * 0.40f)
    close()
}

private fun DrawScope.drawHeart(cx: Float, cy: Float, s: Float, color: Color) {
    drawPath(heartPath(cx, cy, s), color)
}

/** 四角星光。 */
private fun DrawScope.drawSparkle(cx: Float, cy: Float, s: Float, color: Color) {
    val path = Path().apply {
        moveTo(cx, cy - s)
        quadraticTo(cx, cy, cx + s, cy)
        quadraticTo(cx, cy, cx, cy + s)
        quadraticTo(cx, cy, cx - s, cy)
        quadraticTo(cx, cy, cx, cy - s)
        close()
    }
    drawPath(path, color)
}

/** 地图定位针：圆头 + 尖角 + 白心小爱心。 */
private fun DrawScope.drawPin(cx: Float, cy: Float, s: Float, color: Color) {
    drawCircle(ScenePinkDeep.copy(alpha = 0.16f), s * 0.30f,
        Offset(cx, cy + s * 0.62f))
    val tail = Path().apply {
        moveTo(cx - s * 0.30f, cy + s * 0.10f)
        lineTo(cx + s * 0.30f, cy + s * 0.10f)
        lineTo(cx, cy + s * 0.66f)
        close()
    }
    drawPath(tail, color)
    drawCircle(color, s * 0.38f, Offset(cx, cy - s * 0.12f))
    drawCircle(SceneWhite, s * 0.27f, Offset(cx, cy - s * 0.12f))
    drawHeart(cx, cy - s * 0.10f, s * 0.34f, color)
}

/** 人物头像：头 + 肩（半圆），白底圆框可选。 */
private fun DrawScope.drawPerson(
    cx: Float, cy: Float, s: Float, color: Color, framed: Boolean = true,
) {
    if (framed) {
        drawCircle(SceneWhite, s * 0.58f, Offset(cx, cy))
        drawCircle(ScenePinkLight, s * 0.58f, Offset(cx, cy),
            style = Stroke(width = s * 0.05f))
    }
    drawCircle(color, s * 0.21f, Offset(cx, cy - s * 0.16f))
    drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = true,
        topLeft = Offset(cx - s * 0.36f, cy + s * 0.02f),
        size = Size(s * 0.72f, s * 0.72f),
    )
}

/** 对勾徽章：深玫红圆 + 白对勾。 */
private fun DrawScope.drawCheckBadge(cx: Float, cy: Float, r: Float) {
    drawCircle(SceneWhite, r * 1.14f, Offset(cx, cy))
    drawCircle(ScenePinkDeep, r, Offset(cx, cy))
    drawLine(SceneWhite, Offset(cx - r * 0.45f, cy + r * 0.02f),
        Offset(cx - r * 0.12f, cy + r * 0.38f),
        strokeWidth = r * 0.22f, cap = StrokeCap.Round)
    drawLine(SceneWhite, Offset(cx - r * 0.12f, cy + r * 0.38f),
        Offset(cx + r * 0.48f, cy - r * 0.34f),
        strokeWidth = r * 0.22f, cap = StrokeCap.Round)
}

private fun DrawScope.dashedLine(from: Offset, to: Offset, color: Color, width: Float) {
    drawLine(
        color = color,
        start = from,
        end = to,
        strokeWidth = width,
        cap = StrokeCap.Round,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 12f)),
    )
}

/** 第 1 页：地图底图（道路/街区）+ 两枚定位针 + 虚线路线。 */
private fun DrawScope.drawMapScene() {
    val w = size.width
    val h = size.height
    val panel = Offset(w * 0.07f, h * 0.10f)
    val panelSize = Size(w * 0.86f, h * 0.72f)
    drawRoundRect(SceneWhite.copy(alpha = 0.82f), panel, panelSize,
        CornerRadius(36f, 36f))
    // 街区色块
    drawRoundRect(SceneRoseLight, Offset(w * 0.12f, h * 0.16f),
        Size(w * 0.24f, h * 0.20f), CornerRadius(18f, 18f))
    drawRoundRect(ScenePinkLight.copy(alpha = 0.55f), Offset(w * 0.62f, h * 0.52f),
        Size(w * 0.24f, h * 0.20f), CornerRadius(18f, 18f))
    drawRoundRect(SceneJadeInset, Offset(w * 0.14f, h * 0.58f),
        Size(w * 0.18f, h * 0.16f), CornerRadius(18f, 18f))
    // 道路
    val road = ScenePinkLight.copy(alpha = 0.85f)
    drawLine(road, Offset(w * 0.08f, h * 0.44f), Offset(w * 0.92f, h * 0.40f),
        strokeWidth = h * 0.055f, cap = StrokeCap.Round)
    drawLine(road, Offset(w * 0.44f, h * 0.11f), Offset(w * 0.50f, h * 0.81f),
        strokeWidth = h * 0.055f, cap = StrokeCap.Round)
    drawLine(SceneWhite, Offset(w * 0.08f, h * 0.70f), Offset(w * 0.92f, h * 0.62f),
        strokeWidth = h * 0.04f, cap = StrokeCap.Round)
    // 路线与定位针
    val a = Offset(w * 0.28f, h * 0.60f)
    val b = Offset(w * 0.72f, h * 0.32f)
    dashedLine(a, Offset(w * 0.50f, h * 0.52f), ScenePinkDeep, 6f)
    dashedLine(Offset(w * 0.50f, h * 0.52f), b, ScenePinkDeep, 6f)
    drawPin(a.x, a.y - h * 0.06f, h * 0.30f, ScenePink)
    drawPin(b.x, b.y - h * 0.06f, h * 0.34f, SceneRoseStrong)
    drawHeart(w * 0.50f, h * 0.30f, h * 0.16f, SceneRose)
    drawSparkle(w * 0.86f, h * 0.20f, h * 0.045f, ScenePink)
    drawSparkle(w * 0.16f, h * 0.26f, h * 0.035f, SceneRose)
}

/** 第 2 页：两人头像 + 交叠双心 + 同意对勾（先同意再互通）。 */
private fun DrawScope.drawConsentScene() {
    val w = size.width
    val h = size.height
    drawCircle(ScenePink.copy(alpha = 0.42f), h * 0.30f, Offset(w * 0.36f, h * 0.44f))
    drawCircle(SceneRose.copy(alpha = 0.40f), h * 0.30f, Offset(w * 0.64f, h * 0.44f))
    drawPerson(w * 0.27f, h * 0.44f, h * 0.34f, ScenePinkDeep)
    drawPerson(w * 0.73f, h * 0.44f, h * 0.34f, SceneRoseStrong)
    // 双心相叠
    drawHeart(w * 0.465f, h * 0.42f, h * 0.34f, ScenePink)
    drawHeart(w * 0.545f, h * 0.47f, h * 0.34f, SceneRoseStrong)
    drawHeart(w * 0.50f, h * 0.44f, h * 0.15f, SceneWhite)
    // 底部交握弧线（两手相握的简化图形）+ 对勾
    drawArc(ScenePinkDeep, 15f, 150f, false,
        Offset(w * 0.34f, h * 0.52f), Size(w * 0.32f, h * 0.34f),
        style = Stroke(width = h * 0.035f, cap = StrokeCap.Round))
    drawCheckBadge(w * 0.50f, h * 0.76f, h * 0.085f)
    drawSparkle(w * 0.14f, h * 0.18f, h * 0.04f, SceneRose)
    drawSparkle(w * 0.87f, h * 0.16f, h * 0.05f, ScenePink)
    drawHeart(w * 0.16f, h * 0.72f, h * 0.09f, ScenePinkLight)
    drawHeart(w * 0.85f, h * 0.70f, h * 0.09f, ScenePinkLight)
}

/** 第 3 页：手机框左半马赛克、右半清楚可见（爱心）。 */
private fun DrawScope.drawCaptureScene() {
    val w = size.width
    val h = size.height
    val phoneW = w * 0.44f
    val phoneH = h * 0.80f
    val left = (w - phoneW) / 2f
    val top = h * 0.06f
    drawRoundRect(SceneInk, Offset(left, top), Size(phoneW, phoneH),
        CornerRadius(40f, 40f))
    val inset = phoneW * 0.045f
    val screenLeft = left + inset
    val screenTop = top + inset
    val screenW = phoneW - inset * 2f
    val screenH = phoneH - inset * 2f
    // 整屏清楚可见（截屏完整显示）
    drawRect(
        brush = Brush.verticalGradient(listOf(ScenePink, SceneRoseStrong)),
        topLeft = Offset(screenLeft, screenTop),
        size = Size(screenW, screenH),
    )
    drawHeart(screenLeft + screenW * 0.50f, screenTop + screenH * 0.42f,
        screenW * 0.34f, SceneWhite)
    drawCircle(SceneWhite.copy(alpha = 0.85f), screenW * 0.05f,
        Offset(screenLeft + screenW * 0.50f, screenTop + screenH * 0.68f))
    drawRoundRect(SceneWhite.copy(alpha = 0.85f),
        Offset(screenLeft + screenW * 0.37f, screenTop + screenH * 0.76f),
        Size(screenW * 0.26f, screenH * 0.035f), CornerRadius(10f, 10f))
    // 听筒
    drawCircle(SceneWhite.copy(alpha = 0.7f), 5f, Offset(w / 2f, top + inset * 0.55f))
    drawSparkle(w * 0.16f, h * 0.24f, h * 0.05f, SceneRose)
    drawSparkle(w * 0.85f, h * 0.30f, h * 0.04f, ScenePink)
    drawHeart(w * 0.17f, h * 0.66f, h * 0.11f, ScenePinkLight)
    drawHeart(w * 0.84f, h * 0.70f, h * 0.11f, ScenePinkLight)
    drawCheckBadge(left + phoneW * 0.98f, top + phoneH * 0.90f, h * 0.07f)
}

/** 盾牌路径。 */
private fun shieldPath(cx: Float, cy: Float, w: Float, h: Float): Path = Path().apply {
    moveTo(cx, cy - h / 2f)
    cubicTo(cx + w * 0.28f, cy - h * 0.38f, cx + w / 2f, cy - h * 0.36f,
        cx + w / 2f, cy - h * 0.30f)
    cubicTo(cx + w / 2f, cy + h * 0.12f, cx + w * 0.30f, cy + h * 0.38f,
        cx, cy + h / 2f)
    cubicTo(cx - w * 0.30f, cy + h * 0.38f, cx - w / 2f, cy + h * 0.12f,
        cx - w / 2f, cy - h * 0.30f)
    cubicTo(cx - w / 2f, cy - h * 0.36f, cx - w * 0.28f, cy - h * 0.38f,
        cx, cy - h / 2f)
    close()
}

/** 第 4 页：隐私盾牌 + 锁 + 验证码打码条。 */
private fun DrawScope.drawPrivacyScene() {
    val w = size.width
    val h = size.height
    val cx = w * 0.40f
    val cy = h * 0.46f
    drawPath(
        shieldPath(cx, cy, w * 0.46f, h * 0.78f),
        brush = Brush.verticalGradient(listOf(SceneRose, ScenePinkDeep)),
    )
    drawPath(
        shieldPath(cx, cy, w * 0.38f, h * 0.66f),
        color = SceneWhite.copy(alpha = 0.55f),
        style = Stroke(width = 4f, join = StrokeJoin.Round),
    )
    // 锁：锁梁 + 锁身 + 锁孔
    drawArc(SceneWhite, 180f, 180f, false,
        Offset(cx - w * 0.075f, cy - h * 0.20f), Size(w * 0.15f, h * 0.20f),
        style = Stroke(width = h * 0.035f, cap = StrokeCap.Round))
    drawRoundRect(SceneWhite, Offset(cx - w * 0.105f, cy - h * 0.09f),
        Size(w * 0.21f, h * 0.24f), CornerRadius(20f, 20f))
    drawCircle(ScenePinkDeep, h * 0.032f, Offset(cx, cy + h * 0.01f))
    drawLine(ScenePinkDeep, Offset(cx, cy + h * 0.02f), Offset(cx, cy + h * 0.08f),
        strokeWidth = h * 0.028f, cap = StrokeCap.Round)
    // 右侧打码卡：圆点 + 马赛克条
    val cardLeft = w * 0.66f
    val cardTop = h * 0.20f
    drawRoundRect(SceneWhite.copy(alpha = 0.92f), Offset(cardLeft, cardTop),
        Size(w * 0.27f, h * 0.44f), CornerRadius(26f, 26f))
    for (i in 0..2) {
        val y = cardTop + h * (0.09f + i * 0.13f)
        drawCircle(SceneRose, h * 0.026f, Offset(cardLeft + w * 0.045f, y))
        val barW = w * (0.16f - i * 0.025f)
        val seg = 4
        for (j in 0 until seg) {
            val shade = if ((i + j) % 2 == 0) {
                ScenePink.copy(alpha = 0.65f)
            } else {
                SceneMuted.copy(alpha = 0.50f)
            }
            drawRoundRect(shade,
                Offset(cardLeft + w * 0.085f + j * (barW / seg), y - h * 0.022f),
                Size(barW / seg - 3f, h * 0.045f), CornerRadius(8f, 8f))
        }
    }
    drawCheckBadge(w * 0.80f, h * 0.76f, h * 0.075f)
    drawSparkle(w * 0.12f, h * 0.16f, h * 0.04f, ScenePink)
    drawHeart(w * 0.90f, h * 0.82f, h * 0.09f, ScenePinkLight)
}

/** 第 5 页：邀请好友——三人头像虚线相连 + 中心爱心 + 加号徽章。 */
private fun DrawScope.drawInviteScene() {
    val w = size.width
    val h = size.height
    val center = Offset(w * 0.50f, h * 0.42f)
    val leftPerson = Offset(w * 0.22f, h * 0.36f)
    val rightPerson = Offset(w * 0.78f, h * 0.36f)
    val bottomPerson = Offset(w * 0.50f, h * 0.76f)
    dashedLine(leftPerson, center, ScenePinkDeep.copy(alpha = 0.65f), 5f)
    dashedLine(rightPerson, center, ScenePinkDeep.copy(alpha = 0.65f), 5f)
    dashedLine(bottomPerson, center, ScenePinkDeep.copy(alpha = 0.65f), 5f)
    drawCircle(SceneWhite, h * 0.20f, center)
    drawCircle(ScenePinkLight, h * 0.20f, center, style = Stroke(width = 5f))
    drawHeart(center.x - h * 0.045f, center.y - h * 0.01f, h * 0.20f, ScenePink)
    drawHeart(center.x + h * 0.05f, center.y + h * 0.03f, h * 0.20f, SceneRoseStrong)
    drawPerson(leftPerson.x, leftPerson.y, h * 0.36f, ScenePinkDeep)
    drawPerson(rightPerson.x, rightPerson.y, h * 0.36f, SceneRoseStrong)
    drawPerson(bottomPerson.x, bottomPerson.y, h * 0.32f, ScenePink)
    // 加号徽章（邀请新朋友）
    val badge = Offset(w * 0.86f, h * 0.68f)
    drawCircle(SceneWhite, h * 0.095f, badge)
    drawCircle(ScenePinkDeep, h * 0.082f, badge)
    drawLine(SceneWhite, Offset(badge.x - h * 0.04f, badge.y),
        Offset(badge.x + h * 0.04f, badge.y),
        strokeWidth = h * 0.026f, cap = StrokeCap.Round)
    drawLine(SceneWhite, Offset(badge.x, badge.y - h * 0.04f),
        Offset(badge.x, badge.y + h * 0.04f),
        strokeWidth = h * 0.026f, cap = StrokeCap.Round)
    drawSparkle(w * 0.13f, h * 0.14f, h * 0.045f, SceneRose)
    drawSparkle(w * 0.88f, h * 0.15f, h * 0.04f, ScenePink)
    drawHeart(w * 0.15f, h * 0.72f, h * 0.09f, ScenePinkLight)
}

/** 第 6 页：开始使用——同心光环 + 大双心 + 对勾与星光。 */
private fun DrawScope.drawStartScene() {
    val w = size.width
    val h = size.height
    val center = Offset(w * 0.50f, h * 0.44f)
    drawCircle(ScenePinkLight.copy(alpha = 0.45f), h * 0.40f, center)
    drawCircle(SceneWhite.copy(alpha = 0.85f), h * 0.32f, center)
    drawCircle(ScenePink.copy(alpha = 0.55f), h * 0.32f, center,
        style = Stroke(width = 5f))
    drawHeart(center.x - h * 0.09f, center.y - h * 0.03f, h * 0.42f, ScenePink)
    drawHeart(center.x + h * 0.10f, center.y + h * 0.05f, h * 0.42f, SceneRoseStrong)
    drawHeart(center.x, center.y, h * 0.17f, SceneWhite)
    // 底部弧线小路（出发）
    drawArc(ScenePinkDeep.copy(alpha = 0.55f), 20f, 140f, false,
        Offset(w * 0.26f, h * 0.52f), Size(w * 0.48f, h * 0.42f),
        style = Stroke(width = 6f, cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 14f))))
    drawCheckBadge(w * 0.50f, h * 0.84f, h * 0.075f)
    drawSparkle(w * 0.16f, h * 0.18f, h * 0.055f, SceneRose)
    drawSparkle(w * 0.85f, h * 0.22f, h * 0.045f, ScenePink)
    drawSparkle(w * 0.80f, h * 0.66f, h * 0.035f, SceneRose)
    drawHeart(w * 0.15f, h * 0.62f, h * 0.10f, ScenePinkLight)
}
