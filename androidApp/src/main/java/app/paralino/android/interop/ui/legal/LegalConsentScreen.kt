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
            text = "使用前请先看法律告知",
            style = MaterialTheme.typography.h5.copy(
                fontWeight = FontWeight.Bold,
            ),
            color = AppColors.ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "My Love 是家人互通照顾工具。看完并同意下面内容，" +
                "才能进入软件；不同意请退出，不要使用。特别提醒：" +
                "本软件只能由手机主人本人、或经手机主人当面知情" +
                "同意后安装使用；不得在手机主人不知情的情况下" +
                "安装使用，非本人安装、主人未同意的，一律不能使用。",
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
            LegalSection(
                title = "一、服务说明",
                body = "My Love 是供家人之间互通照顾的工具，主要功能" +
                    "包括：位置共享与轨迹、到达提醒、紧急求助" +
                    "（SOS）、群组与群聊、相册查看、截屏、实时" +
                    "屏幕、摄像头、麦克风、应用使用情况、设备" +
                    "状态、剪贴板同步、文件与语音消息发送，以及" +
                    "保存库（保险库）等。\n" +
                    "部分功能免费，部分功能（如摄像头、实时屏幕、" +
                    "完整截屏）需付费解锁后使用，价格与权益以付费" +
                    "页面当时展示为准。付费解锁的只是你使用这些" +
                    "功能的权利，不等于对方同意被查看；每次查看" +
                    "仍须对方同意（见第三节）。\n" +
                    "服务可能因网络、系统限制、服务器维护等原因" +
                    "中断或延迟，本软件不承诺不间断、无差错运行；" +
                    "紧急情况请直接拨打 110、120 等官方电话，" +
                    "不要只依赖本软件求助。",
            )
            LegalSection(
                title = "二、账号注册与使用",
                body = "注册账号需提供邮箱或手机号并设置密码；邮箱" +
                    "注册需填写发送到邮箱的验证码。游客模式可浏览" +
                    "地图与功能介绍，但绑定对方设备、发起互通请求、" +
                    "付费开通等需要先注册并登录。\n" +
                    "账号只供本人使用，请妥善保管密码，不要把密码、" +
                    "验证码告诉任何人（包括自称客服的人）；因你" +
                    "泄露密码、把手机借给他人使用等自身原因造成的" +
                    "损失，由你自行承担。因账号被盗用等非你本人" +
                    "操作发现异常时，请立即修改密码并联系作者" +
                    "（见第十四节）。\n" +
                    "注册信息应真实、准确；冒用他人邮箱、手机号" +
                    "注册，或一人批量注册账号用于违规用途的，作者" +
                    "有权限制或停止向该账号提供服务。如需注销账号、" +
                    "删除账号相关信息，可联系作者处理；法律法规" +
                    "要求保留的记录除外。",
            )
            LegalSection(
                title = "三、必须双方知情同意（不得偷偷安装使用）",
                body = "【安装红线】本软件只能安装在你自己的手机上，" +
                    "或者经手机主人当面知情、明确同意后，安装到" +
                    "家人手机上。不得在别人不知情的情况下安装" +
                    "使用本软件；非手机主人本人安装、且未经手机" +
                    "主人同意的，不能使用，必须立即卸载。\n" +
                    "私自在未告知手机主人的情况下安装本软件、" +
                    "偷偷开通共享或偷偷查看他人手机的，属于未经" +
                    "同意处理他人个人信息、侵害他人隐私，安装和" +
                    "使用的人要依法承担民事责任（停止侵害、删除" +
                    "取得的信息、赔礼道歉、赔偿损失等）；情节严重" +
                    "的，还可能受到行政处罚或被追究刑事责任" +
                    "（见第五节所列《民法典》《刑法》条款）。" +
                    "以「关心、照顾、查岗」等任何理由，都不能代替" +
                    "手机主人本人的知情同意；家人、配偶、恋人、" +
                    "雇主、同事关系也不例外。\n" +
                    "帮老人、小孩或失能家人安装的，必须当面讲清" +
                    "软件能看什么、谁能看、怎么关闭，并取得本人" +
                    "同意（未成年人与失能人员另见第十节）；对方" +
                    "不同意或中途反悔的，立即关闭共享并卸载，" +
                    "不得继续使用。发现自己手机被他人私自安装" +
                    "本软件的，请立即卸载、修改账号密码，并可向" +
                    "公安机关报案。\n" +
                    "本软件的位置、相册、截屏、实时屏幕、摄像头、" +
                    "麦克风、应用使用情况等功能，都要对方本人在" +
                    "自己手机上明确同意后才能开通。没有对方同意，" +
                    "任何人都不能查看对方手机。替别人偷偷装、偷偷" +
                    "开通、冒充对方点同意、趁对方不注意操作对方" +
                    "手机开通共享，都属于未经同意，禁止这样做。\n" +
                    "（《个人信息保护法》第十三、十四条：处理个人" +
                    "信息应取得个人在充分知情下自愿、明确的同意；" +
                    "行踪轨迹等敏感信息还要单独同意，第二十八、" +
                    "二十九条。）\n" +
                    "对方可以在共享设置里一次同意多项功能（常设" +
                    "授权），之后同类请求不再逐次弹窗；但常设授权" +
                    "仍是对方本人自愿开通的，对方随时可以逐项关闭" +
                    "或撤销全部授权，关闭后对方立即不能再看。" +
                    "撤回同意是法律给你的权利（《个人信息保护法》" +
                    "第十五条）。共享进行时，被查看一方手机上会有" +
                    "提示，双方都可以随时停止；查看方退出功能后" +
                    "共享自动结束，不会在后台一直共享。\n" +
                    "【互惠共享】你向对方发起互通申请，即视为你" +
                    "同意对方查看你；对方点「同意」后，双方可互相" +
                    "查看全部已授权功能并保存，你的手机会自动开通" +
                    "给对方的同等授权，对方之后可直接查看你、不再" +
                    "逐项弹同意窗。发起申请前软件会弹窗明示互惠" +
                    "规则，你点确认才发送；对方拒绝的，互惠不" +
                    "生效。互惠授权不是不可撤销的暗门：你随时可" +
                    "在共享设置逐项关闭或撤销全部授权，关闭后" +
                    "对方立即不能看关闭的项，你之后再向对方申请" +
                    "也不会自动重开已关闭的项，须你手动打开。" +
                    "截屏与实时屏幕每次仍弹安卓系统确认（系统" +
                    "规则，无法免除），摄像头与麦克风等系统权限" +
                    "也照常。后台自动监测类请求（如围栏进出检测" +
                    "自动请求位置）不产生互惠授权。\n" +
                    "同意查看不等于同意保存：保存需要对方另外" +
                    "单独同意（见第九节）；互惠开通的授权包含" +
                    "保存同意，发起确认与同意弹窗都会明示，你可" +
                    "在共享设置关闭保存或任一功能。",
            )
            LegalSection(
                title = "四、用途限制",
                body = "本软件只能用于正当照顾与家人安全，例如照顾" +
                    "老人、小孩、失能或行动不便的家人，家人之间" +
                    "互相报平安、找人、防走失、紧急求助等。\n" +
                    "超出这个范围的使用，请不要使用本软件。即使" +
                    "对方曾经同意，也只能在对方同意的功能范围、" +
                    "时间与目的内查看，不得把查看到的内容用于" +
                    "同意之外的目的。",
            )
            LegalSection(
                title = "五、禁止行为",
                body = "禁止用本软件实施下列行为：\n" +
                    "· 在手机主人不知情、未同意的情况下，把本软件" +
                    "安装到他人手机上偷偷使用（非本人安装、主人" +
                    "未同意即使用，依法承担法律责任，见第三节）；\n" +
                    "· 偷窥、监控、跟踪、窃听、偷拍他人；\n" +
                    "· 未经同意查看他人相册、聊天、账号、密码、" +
                    "验证码等信息；\n" +
                    "· 把看到、听到或保存的内容出售、转发、公开，" +
                    "或用于敲诈、勒索、骚扰、威胁他人；\n" +
                    "· 冒充他人身份注册、绑定设备或发出互通请求；\n" +
                    "· 破解、篡改本软件，绕过对方同意、付费或敏感" +
                    "内容屏蔽等保护措施，或利用漏洞获取他人数据；\n" +
                    "· 传播违法信息，或从事其他违反法律法规、侵害" +
                    "他人合法权益的行为。\n" +
                    "未经同意拍摄、窥视、窃听他人私密活动、处理" +
                    "他人私密信息，侵害他人隐私权（《民法典》" +
                    "第一千零三十二、一千零三十三条）；窃取或非法" +
                    "获取、出售、提供公民个人信息，情节严重的构成" +
                    "侵犯公民个人信息罪（《刑法》第二百五十三条" +
                    "之一）；非法使用窃听、窃照专用器材造成严重" +
                    "后果的，构成犯罪（《刑法》第二百八十四条）；" +
                    "非法侵入他人计算机系统获取数据的，构成犯罪" +
                    "（《刑法》第二百八十五条）。发现违规使用的，" +
                    "作者有权限制或停止相关账号、设备使用本服务，" +
                    "并配合有权机关依法处理。",
            )
            LegalSection(
                title = "六、个人信息收集清单",
                body = "为提供服务，本软件会处理下列信息；只在对应" +
                    "功能被使用、且取得所需同意时才处理：\n" +
                    "· 账号信息：邮箱或手机号、密码（加密校验，" +
                    "不以明文保存）、昵称等你填写的资料、邀请关系；\n" +
                    "· 设备与绑定信息：设备标识、设备型号、系统" +
                    "版本、绑定关系、群组关系；\n" +
                    "· 位置信息：实时位置、轨迹、到达/离开提醒" +
                    "记录（敏感个人信息，单独同意后才共享）；\n" +
                    "· 互通内容：对方同意后共享的相册图片、截屏、" +
                    "实时屏幕画面、摄像头画面、麦克风声音、应用" +
                    "使用情况、设备状态（电量、充电、网络）、" +
                    "剪贴板内容、你发送的文件与语音消息、群聊消息；\n" +
                    "· 操作记录：同意与撤销记录、共享开始/结束、" +
                    "保存/删除/导出等审计记录，用于双方核对与纠纷" +
                    "处理；\n" +
                    "· 付费信息：开通状态、订单与交易号等核对" +
                    "信息（本软件不收集你的银行卡号、支付密码）。\n" +
                    "本软件不以出售个人信息为目的，不把你的个人" +
                    "信息卖给第三方。依法必须提供给有权机关的" +
                    "情形除外。",
            )
            LegalSection(
                title = "七、权限说明",
                body = "本软件申请的系统权限与用途如下，拒绝授予" +
                    "只影响对应功能，不影响其他功能使用；你随时" +
                    "可以在系统设置里关闭已授予的权限：\n" +
                    "· 位置（精确/大致/后台）：位置共享、轨迹、" +
                    "到达提醒；\n" +
                    "· 相机：对方同意后的摄像头共享；\n" +
                    "· 麦克风：对方同意后的语音共享、语音消息；\n" +
                    "· 相册/照片：对方同意后的相册查看；\n" +
                    "· 屏幕共享（系统弹窗授权）：截屏、实时屏幕，" +
                    "每次会话由系统弹窗再次确认；\n" +
                    "· 使用情况访问（系统设置手动开启）：应用使用" +
                    "情况查看，及识别敏感应用以便整屏屏蔽；\n" +
                    "· 通知：互通请求、共享提示、SOS 与到达提醒；\n" +
                    "· 生物识别（指纹/人脸）：应用锁解锁，只调用" +
                    "系统验证，本软件不采集、不保存指纹或人脸模板；\n" +
                    "· 网络、开机自启、忽略电池优化、前台服务、" +
                    "唤醒等：保持连接、及时收到请求与提醒、共享" +
                    "期间持续运行并显示常驻提示。",
            )
            LegalSection(
                title = "八、数据存储与安全",
                body = "账号、绑定关系、群组、消息与互通信令等数据" +
                    "保存在作者运营的服务器上，用于在双方设备之间" +
                    "转发与同步；实时画面、声音等内容在双方设备" +
                    "之间传输。保存库（保险库）内容保存在查看方" +
                    "自己的手机里并加密存储（见第九节）。\n" +
                    "作者会采取与服务规模相适应的技术与管理措施" +
                    "保护数据，如传输与存储加密、访问控制、审计" +
                    "记录等；但任何系统都无法保证绝对安全，如发生" +
                    "个人信息泄露等安全事件，作者将依法采取补救" +
                    "措施并按法律要求告知受影响用户。你也应保管好" +
                    "自己的手机与账号，手机丢失、被盗时及时修改" +
                    "密码并撤销共享授权。\n" +
                    "数据保存期限以实现服务目的所必需为限；账号" +
                    "注销或你要求删除后，作者将删除或匿名化处理" +
                    "相关个人信息，法律法规要求保留的除外。",
            )
            LegalSection(
                title = "九、共享与保存责任",
                body = "开通共享后，对方在你同意的范围内查看。同意" +
                    "里包含保存的，对方可以把看到的内容保存在对方" +
                    "手机的保存库里，保存内容加密存储，并可设置" +
                    "应用锁。\n" +
                    "保存下来的内容由保存方负责保管：不得外传、" +
                    "公开、出售或另作他用；导出到保存库之外后，" +
                    "文件不再受保存库加密与应用锁保护，更要妥善" +
                    "保管。因保存方保管不当、主动外传等造成的" +
                    "后果，由保存方依法承担。被保存一方要求删除" +
                    "的，保存方应及时删除。\n" +
                    "截屏和实时屏幕会自动屏蔽验证码、银行卡号、" +
                    "身份证号等敏感内容，短信、银行、支付等敏感" +
                    "页面整屏屏蔽；屏蔽是保护措施，不代表可以去" +
                    "套取这些信息，屏蔽也可能有识别不到的情况，" +
                    "双方都不要借此查看敏感信息。",
            )
            LegalSection(
                title = "十、未成年人与失能人员",
                body = "被照顾人是不满十四周岁的未成年人时，必须取得" +
                    "其父母或者其他监护人的同意（《个人信息保护法》" +
                    "第三十一条）；十四周岁以上未成年人的，也应" +
                    "取得监护人知情同意，并尊重未成年人本人意愿。" +
                    "未成年人使用本软件应在监护人指导下进行，付费" +
                    "功能须经监护人同意。\n" +
                    "老人、失能人员本人能表达意愿的，应尊重本人" +
                    "意愿；本人无法表达的，应由其监护人或近亲属在" +
                    "照顾必需范围内决定，不得借照顾之名行监控之实。",
            )
            LegalSection(
                title = "十一、你的权利",
                body = "你有权查阅、更正你的账号资料，关闭或撤销" +
                    "任何共享授权，关闭系统权限，退出登录，要求" +
                    "注销账号、删除你的个人信息（法律法规要求" +
                    "保留的除外）。行使这些权利可先在软件设置里" +
                    "操作，设置里没有的，可联系作者（见第十四节）。\n" +
                    "发现有人未经同意监控你，请立即在共享设置里" +
                    "关闭授权、修改账号密码，并可向公安机关报案。",
            )
            LegalSection(
                title = "十二、免责与责任限制（不夸大免责）",
                body = "谁使用、谁负责：因违法或违规使用本软件造成" +
                    "的后果，由实际使用人依法承担。本告知是把规则" +
                    "说清楚，不能免除任何一方依法应承担的责任，" +
                    "也不能保证使用本软件就一定不承担责任；是否" +
                    "违法、承担什么责任，由法律和有权机关认定。\n" +
                    "因不可抗力、网络或系统故障、第三方服务中断等" +
                    "非作者过错原因导致服务中断、数据延迟或丢失" +
                    "的，作者将尽力恢复，但不承担由此产生的间接" +
                    "损失；法律法规另有规定的，从其规定。因作者" +
                    "过错造成你损失的，作者依法承担相应责任，本" +
                    "条不排除或限制依法不能排除或限制的责任。",
            )
            LegalSection(
                title = "十三、协议变更与服务终止",
                body = "本告知内容有实质变化时，作者会递增告知版本，" +
                    "下次打开软件时重新展示，需要你重新同意后才能" +
                    "继续使用；不同意变更的，请停止使用并可联系" +
                    "作者注销账号。文字表述的非实质调整不另行" +
                    "弹窗。\n" +
                    "你随时可以停止使用本软件；严重违反本告知的" +
                    "账号或设备，作者有权限制或终止其使用。服务" +
                    "如需停止运营，作者会提前在软件内公告，并依法" +
                    "处理已收集的个人信息。",
            )
            LegalSection(
                title = "十四、联系方式",
                body = "对本告知、账号、隐私或付费有疑问，或需要" +
                    "注销账号、删除信息、举报违规使用的，请联系" +
                    "作者微信：JL39023。联系时请说明你的账号" +
                    "（邮箱或手机号）与问题，作者会在合理期限内" +
                    "回复处理。",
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
                    text = "我已阅读并同意以上内容，包括互惠共享规则" +
                        "（发起申请即同意对方查看我，对方同意后双方" +
                        "互看全部已授权功能，可逐项关闭）；保证不私自" +
                        "在他人不知情下安装使用，只在手机主人知情同意" +
                        "下、用于正当照顾与家人安全；违规安装偷偷" +
                        "使用的，愿依法承担法律责任。",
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
