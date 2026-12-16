package app.paralino.android.interop.extras

import app.paralino.android.utils.L10n

import kotlinx.serialization.Serializable

/**
* 第二十七阶段 F 新增功能的数据模型（设备状态/剪贴板/文件/语音）。
* 全部走既有互通同意门禁：先 ConsentRequest→对方弹窗同意→
* ECDH 会话密钥密文回传，双方审计、常驻提示、可随时停止。
* 四个 scope 均进长期授权（standing 共十二项）：一次同意后免弹，
* 设置可逐项关；剪贴板敏感内容打码二次确认不因常设授权免除。
*/
object ExtrasLimits {
/** 文件发送上限 10MB：WS 分片回传，超限请改用相册/网盘。 */
const val FILE_MAX_BYTES = 10L * 1024 * 1024

/** 语音消息最长 60 秒（AAC 约 32kbps，60 秒约 240KB）。 */
const val VOICE_MAX_SECONDS = 60

/** 语音字节上限（防异常文件冒充语音）。 */
const val VOICE_MAX_BYTES = 2L * 1024 * 1024

/** 剪贴板文本上限（字符数），超限截断并明示。 */
const val CLIPBOARD_MAX_CHARS = 8_000

/** 设备状态回传周期（同意后每 15 秒一帧，停止即停）。 */
const val DEVICE_STATUS_INTERVAL_MS = 15_000L

/**
 * 移动/海拔信号最大年龄：定位信号超过 2 分钟视为过期，
 * 速度/海拔一律丢弃并明示未知，不拿旧定位冒充当前状态。
 */
const val MOTION_SIGNAL_MAX_AGE_MS = 120_000L

/**
 * 静止判定上限（米/秒，约 2.5km/h）：低于此值算静止，
 * 容忍室内 GPS 静止漂移（常报 1–2km/h）；与
 * presence/MotionClassifier 静止口径一致，只做二分。
 * 精度大于 65 米的低速样本不判移动（回未知），高速除外。
 */
const val STILL_MAX_SPEED_MPS = 0.7f
const val MOTION_MAX_LOW_SPEED_ACCURACY_M = 65f

fun humanBytes(bytes: Long): String = when {
bytes < 1024 -> "$bytes B"
bytes < 1024 * 1024 -> "${bytes / 1024} KB"
else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
}

/** 文件名清洗：只留安全字符，防路径穿越与超长名。 */
fun sanitizeFileName(raw: String): String {
val base = raw.substringAfterLast('/').substringAfterLast('\\')
.trim().ifBlank { L10n.t("文件")}
val cleaned = base.map { ch ->
if (ch.isLetterOrDigit() || ch in "._- ()（）") ch else '_'
}.joinToString("")
return cleaned.take(80).ifBlank { L10n.t("文件")}
}
}

/**
 * 对方状态信号的线缆取值（detailVersion>=2 新增）。
 *
 * 门禁口径（不可互相推导，与 ConsentScope 一致）：
 * - 移动/海拔来自定位，只能由调用方在 LOCATION_SHARE 同意
 *   有效时以 [PeerMotionSignalInput] 传入；没传即
 *   [MOTION_NOT_PROVIDED]，device.status 同意本身不解锁定位。
 * - 前台应用类别来自 UsageStats，只能在 APPS_USAGE 同意
 *   有效且系统「使用情况访问」已授权时采集；无同意
 *   [FOREGROUND_NOT_PROVIDED_NO_CONSENT]、无系统授权
 *   [FOREGROUND_NOT_PROVIDED_NO_USAGE_ACCESS]，两种未提供
 *   分开明示。只回传类别，不回传包名/应用名——应用名仍
 *   只走 APPS_USAGE 自己的通道。
 * - 品牌/电量/网络/屏幕方向/媒体声音属 device.status 本身。
 */
object PeerStatusWire {
    const val MOTION_NOT_PROVIDED = "not_provided"
    const val MOTION_UNKNOWN = "unknown"
    const val MOTION_STILL = "still"
    const val MOTION_MOVING = "moving"

    const val FOREGROUND_NOT_PROVIDED_NO_CONSENT = "not_provided_no_consent"
    const val FOREGROUND_NOT_PROVIDED_NO_USAGE_ACCESS =
        "not_provided_no_usage_access"
    const val FOREGROUND_PROVIDED = "provided"
    const val FOREGROUND_UNKNOWN = "unknown"

    const val CATEGORY_NOT_PROVIDED = "not_provided"
    const val CATEGORY_UNKNOWN = "unknown"
    const val CATEGORY_VIDEO = "video"
    const val CATEGORY_SOCIAL = "social"
    const val CATEGORY_GAME = "game"
    const val CATEGORY_MUSIC = "music"
    const val CATEGORY_NEWS = "news"
    const val CATEGORY_MAPS = "maps"
    const val CATEGORY_PRODUCTIVITY = "productivity"
    const val CATEGORY_SHOPPING = "shopping"
    const val CATEGORY_IMAGE = "image"
    const val CATEGORY_SELF_APP = "self_app"
    const val CATEGORY_OTHER = "other"

    const val ORIENTATION_PORTRAIT = "portrait"
    const val ORIENTATION_LANDSCAPE = "landscape"
    const val ORIENTATION_UNKNOWN = "unknown"

    /**
     * 屏幕方向纯判定：[configurationOrientation] 为
     * Configuration.ORIENTATION_* 数值（1=竖屏、2=横屏），
     * 未定义时用窗口宽高比兜底，都没有回未知不猜。
     */
    fun orientationOf(
        configurationOrientation: Int,
        widthPx: Int,
        heightPx: Int,
    ): String = when (configurationOrientation) {
        1 -> ORIENTATION_PORTRAIT
        2 -> ORIENTATION_LANDSCAPE
        else -> when {
            widthPx > heightPx && heightPx > 0 -> ORIENTATION_LANDSCAPE
            heightPx > widthPx && widthPx > 0 -> ORIENTATION_PORTRAIT
            else -> ORIENTATION_UNKNOWN
        }
    }
}

/**
 * 调用方传入的移动/海拔信号（定位同意门禁内才允许传入）。
 *
 * [activityText] 为调用方已有的活动判定文案（如
 * MotionClassifier 的「走路/坐车」），可空，空时只显示
 * 静止/移动二分。[capturedAtMs] 为定位样本时间，过期
 * （见 [ExtrasLimits.MOTION_SIGNAL_MAX_AGE_MS]）整组丢弃。
 */
data class PeerMotionSignalInput(
    val speedMps: Float? = null,
    val speedAccuracyMps: Float? = null,
    val accuracyMeters: Float? = null,
    val altitudeMeters: Double? = null,
    val activityText: String = "",
    val capturedAtMs: Long = 0L,
)

/** 移动/海拔信号归一化（纯函数，可单测）。 */
object PeerMotionSignals {

    data class Normalized(
        val motionState: String,
        val speedMps: Float?,
        val altitudeMeters: Double?,
        val activityText: String,
        val capturedAtMs: Long,
    )

    /**
     * [input] 为 null=调用方未提供（无定位同意/无信号）；
     * 样本过期、时间异常（未来超过 60 秒）=未知且数值全丢；
     * 速度非法（NaN/负数/超 300m/s）只丢速度，海拔合法
     * （-500..9000 米）可单独保留，移动状态回未知不猜。
     */
    fun normalize(input: PeerMotionSignalInput?, nowMs: Long): Normalized {
        if (input == null) {
            return Normalized(
                PeerStatusWire.MOTION_NOT_PROVIDED, null, null, "", 0L,
            )
        }
        val ageMs = nowMs - input.capturedAtMs
        if (input.capturedAtMs <= 0L ||
            ageMs > ExtrasLimits.MOTION_SIGNAL_MAX_AGE_MS ||
            ageMs < -60_000L
        ) {
            return Normalized(
                PeerStatusWire.MOTION_UNKNOWN, null, null, "", 0L,
            )
        }
        val speed = input.speedMps?.takeIf {
            it.isFinite() && it >= 0f && it <= 300f
        }?.let { raw ->
            // 扣一倍速度精度：落在误差内的报速按接近 0。
            val uncertainty = input.speedAccuracyMps
                ?.takeIf { it.isFinite() && it > 0f } ?: 0f
            (raw - uncertainty).coerceAtLeast(0f)
        }
        val poorAccuracy = input.accuracyMeters?.let {
            !it.isFinite() || it > ExtrasLimits.MOTION_MAX_LOW_SPEED_ACCURACY_M
        } == true
        val altitude = input.altitudeMeters?.takeIf {
            it.isFinite() && it >= -500.0 && it <= 9_000.0
        }
        val state = when {
            speed == null -> PeerStatusWire.MOTION_UNKNOWN
            // 精度差的低速多半是漂移：不判移动，也不冒充静止。
            poorAccuracy && speed < 35f / 3.6f ->
                PeerStatusWire.MOTION_UNKNOWN
            speed < ExtrasLimits.STILL_MAX_SPEED_MPS ->
                PeerStatusWire.MOTION_STILL
            else -> PeerStatusWire.MOTION_MOVING
        }
        return Normalized(
            motionState = state,
            speedMps = speed,
            altitudeMeters = altitude,
            activityText = input.activityText.trim().take(24),
            capturedAtMs = input.capturedAtMs,
        )
    }
}

/**
 * 品牌 logo 映射数据（纯函数，可单测）：把 Build.BRAND /
 * MANUFACTURER 归一成 UI 可查 logo 的稳定 key + 中文显示名。
 * 子品牌优先于母品牌（Redmi/POCO 先于小米、荣耀先于华为、
 * 一加/realme 先于 OPPO、iQOO 先于 vivo），未知品牌
 * logoKey=unknown、显示名回退原始品牌/厂商，不编造。
 */
object BrandLogoMapping {

    data class Result(val logoKey: String, val displayName: String)

    // logoKey to (显示名, 别名)：顺序即匹配优先级。
    private val known: List<Triple<String, String, List<String>>> = listOf(
        Triple("samsung", L10n.t("三星"), listOf("samsung")),
        Triple("apple", L10n.t("苹果"), listOf("apple", "iphone")),
        Triple("honor", L10n.t("荣耀"), listOf("honor")),
        Triple("huawei", L10n.t("华为"), listOf("huawei")),
        Triple("redmi", "Redmi", listOf("redmi")),
        Triple("poco", "POCO", listOf("poco")),
        Triple("blackshark", L10n.t("黑鲨"), listOf("blackshark")),
        Triple("xiaomi", L10n.t("小米"), listOf("xiaomi")),
        Triple("oneplus", L10n.t("一加"), listOf("oneplus")),
        Triple("realme", "realme", listOf("realme")),
        Triple("oppo", "OPPO", listOf("oppo")),
        Triple("iqoo", "iQOO", listOf("iqoo")),
        Triple("vivo", "vivo", listOf("vivo")),
        Triple("google", "Google", listOf("google", "pixel")),
        Triple("sony", L10n.t("索尼"), listOf("sony")),
        Triple("motorola", L10n.t("摩托罗拉"), listOf("motorola", "moto")),
        Triple("nokia", L10n.t("诺基亚"), listOf("nokia", "hmd")),
        Triple("asus", L10n.t("华硕"), listOf("asus", "rog")),
        Triple("lenovo", L10n.t("联想"), listOf("lenovo")),
        Triple("nubia", L10n.t("努比亚"), listOf("nubia")),
        Triple("zte", L10n.t("中兴"), listOf("zte")),
        Triple("meizu", L10n.t("魅族"), listOf("meizu")),
        Triple("nothing", "Nothing", listOf("nothing")),
        Triple("tecno", L10n.t("传音 TECNO"), listOf("tecno")),
        Triple("infinix", L10n.t("传音 Infinix"), listOf("infinix")),
        Triple("itel", L10n.t("传音 itel"), listOf("itel")),
        Triple("lg", "LG", listOf("lg")),
        Triple("sharp", L10n.t("夏普"), listOf("sharp")),
    )

    fun resolve(brand: String, manufacturer: String = ""): Result {
        val candidates = listOf(brand, manufacturer)
            .map { normalize(it) }
            .filter { it.isNotBlank() }
        for ((logoKey, displayName, aliases) in known) {
            val hit = candidates.any { candidate ->
                aliases.any { alias ->
                    candidate == alias ||
                        (alias.length >= 4 && candidate.contains(alias))
                }
            }
            if (hit) return Result(logoKey, displayName)
        }
        return Result(
            logoKey = "unknown",
            displayName = brand.trim().ifBlank { manufacturer.trim() },
        )
    }

    private fun normalize(raw: String): String =
        raw.lowercase().filter { it.isLetterOrDigit() }
}

/**
 * 前台应用类别映射（纯函数，可单测）。
 *
 * 已知包名表优先（国产视频/社交应用的系统 category 常标
 * 社交或未定义，靠它纠正）；表外应用由采集端用
 * ApplicationInfo.category 兜底（见 DeviceStatusProvider）。
 * 类别只用于状态推测，不回传包名/应用名。
 */
object ForegroundAppCategories {

    private val knownPackages: Map<String, String> = buildMap {
        listOf(
            "com.ss.android.ugc.aweme",
            "com.ss.android.ugc.aweme.lite",
            "com.smile.gifmaker",
            "com.kuaishou.nebula",
            "tv.danmaku.bili",
            "com.bilibili.app.in",
            "com.youku.phone",
            "com.qiyi.video",
            "com.tencent.qqlive",
            "com.hunantv.imgo.activity",
            "com.google.android.youtube",
            "com.netflix.mediaclient",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.disney.disneyplus",
            "com.tencent.weishi",
        ).forEach { put(it, PeerStatusWire.CATEGORY_VIDEO) }
        listOf(
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "com.tencent.tim",
            "com.sina.weibo",
            "com.xingin.xhs",
            "com.instagram.android",
            "com.facebook.katana",
            "com.twitter.android",
            "com.whatsapp",
            "org.telegram.messenger",
            "com.discord",
            "com.snapchat.android",
        ).forEach { put(it, PeerStatusWire.CATEGORY_SOCIAL) }
        listOf(
            "com.netease.cloudmusic",
            "com.tencent.qqmusic",
            "com.kugou.android",
            "cn.kuwo.player",
            "com.spotify.music",
            "com.apple.android.music",
            "com.google.android.apps.youtube.music",
        ).forEach { put(it, PeerStatusWire.CATEGORY_MUSIC) }
        listOf(
            "com.autonavi.minimap",
            "com.baidu.BaiduMap",
            "com.google.android.apps.maps",
            "com.tencent.map",
        ).forEach { put(it, PeerStatusWire.CATEGORY_MAPS) }
        listOf(
            "com.taobao.taobao",
            "com.tmall.wireless",
            "com.jingdong.app.mall",
            "com.xunmeng.pinduoduo",
        ).forEach { put(it, PeerStatusWire.CATEGORY_SHOPPING) }
        listOf(
            "com.ss.android.article.news",
            "com.netease.newsreader.activity",
            "com.tencent.news",
        ).forEach { put(it, PeerStatusWire.CATEGORY_NEWS) }
        listOf(
            "com.alibaba.android.rimet",
            "com.ss.android.lark",
            "com.tencent.wework",
        ).forEach { put(it, PeerStatusWire.CATEGORY_PRODUCTIVITY) }
    }

    /** 已知包名类别；未知返回 null，交采集端系统 category 兜底。 */
    fun categoryOfPackage(packageName: String): String? =
        knownPackages[packageName.trim()]

    fun categoryText(category: String): String = when (category) {
        PeerStatusWire.CATEGORY_VIDEO -> L10n.t("视频类应用")
        PeerStatusWire.CATEGORY_SOCIAL -> L10n.t("社交/聊天类应用")
        PeerStatusWire.CATEGORY_GAME -> L10n.t("游戏类应用")
        PeerStatusWire.CATEGORY_MUSIC -> L10n.t("音乐类应用")
        PeerStatusWire.CATEGORY_NEWS -> L10n.t("新闻资讯类应用")
        PeerStatusWire.CATEGORY_MAPS -> L10n.t("地图导航类应用")
        PeerStatusWire.CATEGORY_PRODUCTIVITY -> L10n.t("办公效率类应用")
        PeerStatusWire.CATEGORY_SHOPPING -> L10n.t("购物类应用")
        PeerStatusWire.CATEGORY_IMAGE -> L10n.t("图片/相册类应用")
        PeerStatusWire.CATEGORY_SELF_APP -> L10n.t("本应用（My Love）")
        PeerStatusWire.CATEGORY_OTHER -> L10n.t("其他类应用")
        PeerStatusWire.CATEGORY_NOT_PROVIDED -> L10n.t("未提供")
        else -> L10n.t("未知类别")
    }
}

/**
 * 行为推测结果：永远是推测、不是事实。[displayText] 固定
 * 带「推测/可能/依据/不是确定事实」，UI 不得剥掉这些字样
 * 单独展示 [label] 冒充确定状态。
 */
data class PeerBehaviorInference(
    val label: String,
    /** 把握：较高/中等/较低。 */
    val confidenceText: String,
    val reasons: List<String>,
) {
    fun displayText(): String =
        L10n.tp(L10n.t("推测："), (label), L10n.t("（把握："), (confidenceText), L10n.t("；依据：")) +
            reasons.joinToString("、") +
            L10n.t("；只是推测，不是确定事实）")
}

/**
 * 行为推测纯函数：只吃一帧 [DeviceStatusSnapshot] 信号，
 * 不读系统状态、不联网。信号缺失（未同意/未授权/旧版）
 * 就降把握并在依据里明示缺什么，不拿缺失当否定证据。
 */
object PeerBehaviorInferer {

    /** 快速移动门槛（米/秒，约 29km/h，乘车量级）。 */
    private const val FAST_SPEED_MPS = 8f

    fun infer(snapshot: DeviceStatusSnapshot): PeerBehaviorInference {
        val s = snapshot
        if (!s.screenOn && s.detailVersion >= 1) {
            val reasons = mutableListOf(L10n.t("屏幕已息屏"))
            if (s.charging) reasons += L10n.t("正在充电")
            return PeerBehaviorInference(
                L10n.t("可能没在用手机"), L10n.t("较高"), reasons,
            )
        }
        if (s.keyguardLocked) {
            return PeerBehaviorInference(
                L10n.t("可能在看锁屏或刚拿起手机"), L10n.t("中等"),
                listOf(L10n.t("亮屏但已锁屏")),
            )
        }
        val still = s.motionState == PeerStatusWire.MOTION_STILL
        val moving = s.motionState == PeerStatusWire.MOTION_MOVING
        val fast = moving && (s.speedMps ?: 0f) >= FAST_SPEED_MPS
        val landscape =
            s.screenOrientation == PeerStatusWire.ORIENTATION_LANDSCAPE
        val mediaAudio = s.mediaAudioActive == true
        val category = s.foregroundAppCategory
        val foregroundKnown =
            s.foregroundState == PeerStatusWire.FOREGROUND_PROVIDED
        val missingForeground = foregroundMissingReason(s)

        fun withMissing(reasons: List<String>): List<String> =
            if (missingForeground == null) reasons
            else reasons + missingForeground

        return when {
            category == PeerStatusWire.CATEGORY_VIDEO &&
                still && landscape -> PeerBehaviorInference(
                L10n.t("可能在看视频"),
                if (mediaAudio) L10n.t("较高") else L10n.t("中等"),
                listOfNotNull(
                    L10n.t("视频类应用在前台"), L10n.t("手机静止"), L10n.t("横屏"),
                    if (mediaAudio) L10n.t("媒体声音播放中") else null,
                ),
            )
            category == PeerStatusWire.CATEGORY_VIDEO && still ->
                PeerBehaviorInference(
                    L10n.t("可能在刷短视频或看视频"),
                    if (mediaAudio) L10n.t("较高") else L10n.t("中等"),
                    listOfNotNull(
                        L10n.t("视频类应用在前台"), L10n.t("手机静止"),
                        if (mediaAudio) L10n.t("媒体声音播放中") else null,
                    ),
                )
            category == PeerStatusWire.CATEGORY_VIDEO && fast ->
                PeerBehaviorInference(
                    L10n.t("可能在乘车途中看视频"), L10n.t("中等"),
                    listOf(L10n.t("视频类应用在前台"), L10n.t("快速移动中")),
                )
            category == PeerStatusWire.CATEGORY_VIDEO && moving ->
                PeerBehaviorInference(
                    L10n.t("可能在移动时使用视频应用"), L10n.t("较低"),
                    listOf(L10n.t("视频类应用在前台"), L10n.t("移动中")),
                )
            category == PeerStatusWire.CATEGORY_VIDEO ->
                PeerBehaviorInference(
                    L10n.t("可能在用视频应用"), L10n.t("较低"),
                    listOf(L10n.t("视频类应用在前台"), L10n.t("移动状态未知")),
                )
            category == PeerStatusWire.CATEGORY_GAME &&
                still && landscape -> PeerBehaviorInference(
                L10n.t("可能在玩游戏"), L10n.t("中等"),
                listOf(L10n.t("游戏类应用在前台"), L10n.t("手机静止"), L10n.t("横屏")),
            )
            category == PeerStatusWire.CATEGORY_GAME ->
                PeerBehaviorInference(
                    L10n.t("可能在玩游戏"), L10n.t("较低"),
                    listOf(L10n.t("游戏类应用在前台")),
                )
            category == PeerStatusWire.CATEGORY_SOCIAL && still ->
                PeerBehaviorInference(
                    L10n.t("可能在聊天或刷社交动态"), L10n.t("中等"),
                    listOf(L10n.t("社交/聊天类应用在前台"), L10n.t("手机静止")),
                )
            category == PeerStatusWire.CATEGORY_SOCIAL && moving ->
                PeerBehaviorInference(
                    L10n.t("可能在移动时看消息或社交应用"), L10n.t("较低"),
                    listOf(L10n.t("社交/聊天类应用在前台"), L10n.t("移动中")),
                )
            category == PeerStatusWire.CATEGORY_MAPS && moving ->
                PeerBehaviorInference(
                    L10n.t("可能在导航或出行中"), L10n.t("中等"),
                    listOf(L10n.t("地图导航类应用在前台"), L10n.t("移动中")),
                )
            category == PeerStatusWire.CATEGORY_MUSIC || mediaAudio ->
                PeerBehaviorInference(
                    L10n.t("可能在听音乐或播放媒体音频"),
                    if (mediaAudio) L10n.t("中等") else L10n.t("较低"),
                    listOfNotNull(
                        if (category == PeerStatusWire.CATEGORY_MUSIC) {
                            L10n.t("音乐类应用在前台")
                        } else {
                            null
                        },
                        if (mediaAudio) L10n.t("媒体声音播放中") else null,
                    ),
                )
            category == PeerStatusWire.CATEGORY_SHOPPING && still ->
                PeerBehaviorInference(
                    L10n.t("可能在逛购物应用"), L10n.t("较低"),
                    listOf(L10n.t("购物类应用在前台"), L10n.t("手机静止")),
                )
            category == PeerStatusWire.CATEGORY_NEWS && still ->
                PeerBehaviorInference(
                    L10n.t("可能在看新闻或资讯"), L10n.t("较低"),
                    listOf(L10n.t("新闻资讯类应用在前台"), L10n.t("手机静止")),
                )
            fast -> PeerBehaviorInference(
                L10n.t("可能在乘车或快速移动中"), L10n.t("中等"),
                withMissing(
                    listOf(
                        s.activityText.ifBlank { L10n.t("快速移动中") },
                    ),
                ),
            )
            moving -> PeerBehaviorInference(
                if (s.activityText.isNotBlank()) {
                    L10n.tp(L10n.t("可能在"), (s.activityText))
                } else {
                    L10n.t("可能在走路或移动中使用手机")
                },
                L10n.t("较低"),
                withMissing(listOf(L10n.t("移动中"))),
            )
            still && !foregroundKnown -> PeerBehaviorInference(
                L10n.t("可能静止休息或把手机放在一边，无法判断在用什么"),
                L10n.t("较低"),
                withMissing(listOf(L10n.t("手机静止"))),
            )
            still -> PeerBehaviorInference(
                L10n.t("可能在静止使用手机"), L10n.t("较低"),
                listOf(
                    L10n.t("手机静止"),
                    L10n.t("前台是") +
                        ForegroundAppCategories.categoryText(category),
                ),
            )
            else -> PeerBehaviorInference(
                L10n.t("暂时无法判断对方在做什么"), L10n.t("较低"),
                withMissing(listOf(L10n.t("移动状态未知"))),
            )
        }
    }

    /** 前台类别缺失原因；已提供返回 null。 */
    private fun foregroundMissingReason(
        s: DeviceStatusSnapshot,
    ): String? = when {
        s.detailVersion < 2 -> L10n.t("前台应用类别未提供（对方旧版本）")
        s.foregroundState ==
            PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_CONSENT ->
            L10n.t("前台应用类别未提供（暂未同意应用情况共享）")
        s.foregroundState ==
            PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_USAGE_ACCESS ->
            L10n.t("前台应用类别未提供（对方暂未开启使用情况访问）")
        s.foregroundState == PeerStatusWire.FOREGROUND_UNKNOWN ->
            L10n.t("前台应用类别未知")
        else -> null
    }
}

/**
 * 对方手机详细信息快照（device.status 回传，任务4扩展）。
 *
 * 门禁：品牌/电量/网络/屏幕方向/媒体声音走
 * ConsentScope.DEVICE_STATUS 一项——对方弹窗同意或常设
 * 授权命中后才采集回传（ECDH 会话密文），设置逐项关即停。
 * 移动/海拔与前台应用类别不由 device.status 解锁，分别
 * 需定位同意信号传入、APPS_USAGE 同意 + 使用情况访问
 * 授权（见 [PeerStatusWire]），缺任一明示未提供。
 * 不新增 scope、不新增系统权限。只读系统公开状态，不采集
 * IMEI/序列号/MAC/BSSID 等硬件标识，不回传前台包名/应用名。
 *
 * 兼容：新字段全部带默认值。旧版对端回传的 JSON 缺新字段时
 * [detailVersion] 为 0，查看页明示旧版只回传电量/网络；
 * detailVersion=1 无对方状态信号，相关行明示旧版本未回传；
 * 新版回传给旧版查看端时未知键被 Json ignoreUnknownKeys 忽略。
 */
@Serializable
data class DeviceStatusSnapshot(
val batteryPercent: Int = -1,
val charging: Boolean = false,
/** 充电方式：交流/无线/USB/未充电。 */
val pluggedText: String = L10n.t("未充电"),
val batteryTempC: Float? = null,
/** 网络：Wi-Fi/移动数据/无网络/其他。 */
val networkText: String = L10n.t("未知"),
val metered: Boolean = false,
/** 下行带宽估计 kbps（系统估计，可能为 0=未知）。 */
val downstreamKbps: Int = 0,
val capturedAtMs: Long = 0L,
// ---- 任务4 详细信息扩展（detailVersion>=1 才有） ----
/** 详细信息版本：0=旧版仅电量/网络，1=手机详细信息，2=加对方状态信号。 */
val detailVersion: Int = 0,
val manufacturer: String = "",
val brand: String = "",
val model: String = "",
val deviceCodename: String = "",
/** 安卓版本如 15；[sdkInt] 如 35。 */
val androidRelease: String = "",
val sdkInt: Int = 0,
val securityPatch: String = "",
val appVersionName: String = "",
val appVersionCode: Long = 0L,
/** 内部存储总量/可用（字节，0=未知）。 */
val storageTotalBytes: Long = 0L,
val storageAvailableBytes: Long = 0L,
/** 运行内存总量/可用（字节，0=未知）。 */
val ramTotalBytes: Long = 0L,
val ramAvailableBytes: Long = 0L,
val lowMemory: Boolean = false,
val batteryHealthText: String = "",
val batteryVoltageMv: Int = 0,
/** 电池剩余电荷 mAh（-1=系统不支持）。 */
val batteryChargeCounterMah: Int = -1,
/** 瞬时电流 mA（符号口径各厂商不一，只作参考；null=不支持）。 */
val batteryCurrentMa: Int? = null,
val batteryTechnology: String = "",
val powerSaveMode: Boolean = false,
val thermalText: String = "",
val screenWidthPx: Int = 0,
val screenHeightPx: Int = 0,
val densityDpi: Int = 0,
val screenOn: Boolean = false,
val keyguardLocked: Boolean = false,
/** Wi-Fi 名称；空=未连 Wi-Fi 或系统未提供（无定位权限时安卓不给）。 */
val wifiSsid: String = "",
/** Wi-Fi 信号 dBm（负数，0=未知）。 */
val wifiSignalDbm: Int = 0,
val wifiLinkSpeedMbps: Int = 0,
val wifiFrequencyMhz: Int = 0,
val wifiStandardText: String = "",
val upstreamKbps: Int = 0,
val networkValidated: Boolean = false,
val vpnActive: Boolean = false,
/** 局域网 IP（无网络时为空）。 */
val localIpText: String = "",
/** 开机运行时长毫秒。 */
val uptimeMs: Long = 0L,
val cpuAbi: String = "",
val cpuCores: Int = 0,
val localeText: String = "",
val timeZoneId: String = "",
// ---- 对方状态信号扩展（detailVersion>=2 才有） ----
/** 品牌 logo 映射 key（见 BrandLogoMapping，未知=unknown）。 */
val brandLogoKey: String = "",
/** 品牌中文显示名（三星/小米等，未知回退原始品牌）。 */
val brandDisplayName: String = "",
/**
 * 移动状态（PeerStatusWire.MOTION_*）：定位同意门禁内由
 * 调用方传入信号归一化；not_provided=未提供（无定位同意
 * 或调用方未传），unknown=信号缺失/过期，不冒充静止。
 */
val motionState: String = PeerStatusWire.MOTION_NOT_PROVIDED,
/** 速度米/秒（null=未提供/未知）。 */
val speedMps: Float? = null,
/** 海拔米（null=未提供/定位未给海拔）。 */
val altitudeMeters: Double? = null,
/** 活动文案（走路/坐车等，调用方判定，可空）。 */
val activityText: String = "",
/** 移动/海拔样本时间（0=未提供）。 */
val motionCapturedAtMs: Long = 0L,
/**
 * 前台应用采集状态（PeerStatusWire.FOREGROUND_*）：
 * 无 APPS_USAGE 同意/无使用情况访问授权时明示未提供，
 * 两种原因分开；只回类别不回包名/应用名。
 */
val foregroundState: String =
    PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_CONSENT,
/** 前台应用类别（PeerStatusWire.CATEGORY_*）。 */
val foregroundAppCategory: String = PeerStatusWire.CATEGORY_NOT_PROVIDED,
/** 前台应用进入前台时间（0=未知/未提供）。 */
val foregroundSinceMs: Long = 0L,
/**
 * 视频浏览迹象：true=视频类应用在前台，false=前台已
 * 提供且不是视频类，null=未提供/无法判断。
 */
val videoBrowsingHint: Boolean? = null,
/** 屏幕方向（PeerStatusWire.ORIENTATION_*）。 */
val screenOrientation: String = PeerStatusWire.ORIENTATION_UNKNOWN,
/** 媒体声音是否播放中（null=未知）。 */
val mediaAudioActive: Boolean? = null,
/** 音频输出（蓝牙耳机/音箱、有线耳机、扬声器，空=未知）。 */
val audioOutputText: String = "",
/** 响铃模式（响铃/振动/静音，空=未知）。 */
val ringerModeText: String = "",
) {
fun summaryText(): String {
val battery = if (batteryPercent in 0..100) {
L10n.tp(L10n.t("电量 "), (batteryPercent), "%") + if (charging) L10n.tp(L10n.t(" · 充电中（"), (pluggedText), "）") else L10n.t(" · 未充电")
} else {
L10n.t("电量未知")
}
val temp = batteryTempC?.let { L10n.t(" · 电池 %.1f℃").format(it)}.orEmpty()
val net = L10n.tp(L10n.t("网络 "), (networkText)) +
(if (metered) L10n.t("（计费流量）") else "") +
(if (downstreamKbps > 0) L10n.tp(L10n.t(" · 约 "), (downstreamKbps / 1000), " Mbps") else "")
return "$battery$temp\n$net"
}

/** 是否带任务4详细信息（旧版对端为 false）。 */
val hasDetail: Boolean get() = detailVersion >= 1

/** 是否带对方状态信号（detailVersion>=2）。 */
val hasPeerStatusSignals: Boolean get() = detailVersion >= 2

/** 移动状态人话：未提供/未知分开明示，不冒充静止。 */
fun motionText(): String = when {
    !hasPeerStatusSignals -> L10n.t("未提供（对方旧版本未回传）")
    motionState == PeerStatusWire.MOTION_STILL ->
        if (activityText.isNotBlank()) L10n.tp(L10n.t("静止（"), (activityText), "）") else L10n.t("静止")
    motionState == PeerStatusWire.MOTION_MOVING ->
        activityText.ifBlank { L10n.t("移动中") }
    motionState == PeerStatusWire.MOTION_UNKNOWN ->
        L10n.t("未知（定位信号缺失或已过期）")
    else -> L10n.t("未提供（对方暂未同意定位共享或暂无定位信号）")
}

/** 海拔人话：未提供与定位未给海拔分开明示。 */
fun altitudeText(): String = when {
    altitudeMeters != null -> L10n.t("约 %.0f 米").format(altitudeMeters)
    !hasPeerStatusSignals -> L10n.t("未提供（对方旧版本未回传）")
    motionState == PeerStatusWire.MOTION_NOT_PROVIDED ->
        L10n.t("未提供（对方暂未同意定位共享或暂无定位信号）")
    else -> L10n.t("未知（定位未提供海拔）")
}

/** 前台应用类别人话：无同意/无系统授权/旧版分开明示。 */
fun foregroundCategoryText(): String = when {
    !hasPeerStatusSignals -> L10n.t("未提供（对方旧版本未回传）")
    foregroundState ==
        PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_CONSENT ->
        L10n.t("未提供（暂未同意应用情况共享）")
    foregroundState ==
        PeerStatusWire.FOREGROUND_NOT_PROVIDED_NO_USAGE_ACCESS ->
        L10n.t("未提供（对方暂未开启使用情况访问）")
    foregroundState == PeerStatusWire.FOREGROUND_UNKNOWN ->
        L10n.t("未知（推断不出当前前台应用）")
    else -> ForegroundAppCategories.categoryText(foregroundAppCategory)
}

/** 视频浏览迹象人话。 */
fun videoBrowsingHintText(): String = when {
    !hasPeerStatusSignals -> L10n.t("未提供（对方旧版本未回传）")
    videoBrowsingHint == true -> L10n.t("有（视频类应用在前台）")
    videoBrowsingHint == false -> L10n.t("无明显迹象（前台不是视频类应用）")
    else -> L10n.t("未提供/无法判断")
}

/** 行为推测（纯函数，见 PeerBehaviorInferer）。 */
fun behaviorInference(): PeerBehaviorInference =
    PeerBehaviorInferer.infer(this)

/**
 * 详细信息分组行（查看页逐组渲染）：组名 -> (标签, 值)。
 * 取不到的值明示「未知/系统未提供」，不留空、不编造。
 */
fun detailSections(): List<Pair<String, List<Pair<String, String>>>> {
val unknown = L10n.t("未知")
fun textOrUnknown(v: String) = v.ifBlank { unknown }
val modelLine = listOf(manufacturer, model)
    .filter { it.isNotBlank() }
    .distinct()
    .joinToString(" ")
    .ifBlank { unknown }
val systemLine = if (androidRelease.isNotBlank()) {
    "Android $androidRelease" +
        if (sdkInt > 0) "（API $sdkInt）" else ""
} else {
    unknown
}
val appLine = if (appVersionName.isNotBlank()) {
    appVersionName +
        if (appVersionCode > 0) "（$appVersionCode）" else ""
} else {
    unknown
}
val screenLine = if (screenWidthPx > 0 && screenHeightPx > 0) {
    "${screenWidthPx}×${screenHeightPx}" +
        if (densityDpi > 0) " · ${densityDpi}dpi" else ""
} else {
    unknown
}
val screenStateLine = when {
    !screenOn -> L10n.t("息屏")
    keyguardLocked -> L10n.t("亮屏 · 已锁屏")
    else -> L10n.t("亮屏 · 已解锁")
}
val cpuLine = listOf(
    cpuAbi,
    if (cpuCores > 0) L10n.tp((cpuCores), L10n.t(" 核")) else "",
).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { unknown }
val localeLine = listOf(localeText, timeZoneId)
    .filter { it.isNotBlank() }
    .joinToString(" · ")
    .ifBlank { unknown }
val batteryLine =
    if (batteryPercent in 0..100) "$batteryPercent%" else unknown
val chargingLine =
    if (charging) L10n.tp(L10n.t("充电中（"), (pluggedText), "）") else L10n.t("未充电")
val connectionLine = networkText +
    (if (metered) L10n.t("（计费流量）") else "") +
    (if (vpnActive) L10n.t(" · VPN 已开启") else "")
val internetLine = when {
    networkText == "无网络" -> L10n.t("无网络")
    networkValidated -> L10n.t("已连通")
    else -> L10n.t("未确认连通（可能无互联网）")
}
val bandwidthLine = if (downstreamKbps > 0 || upstreamKbps > 0) {
    L10n.tp(L10n.t("下行约 "), (downstreamKbps / 1000), " Mbps · ") +
        L10n.tp(L10n.t("上行约 "), (upstreamKbps / 1000), L10n.t(" Mbps（系统估计）"))
} else {
    unknown
}
val storageLine = if (storageTotalBytes > 0) {
    L10n.tp(L10n.t("可用 "), (humanStorage(storageAvailableBytes)), " / ") +
        L10n.tp(L10n.t("共 "), (humanStorage(storageTotalBytes)))
} else {
    unknown
}
val ramLine = if (ramTotalBytes > 0) {
    L10n.tp(L10n.t("可用 "), (humanStorage(ramAvailableBytes)), " / ") +
        L10n.tp(L10n.t("共 "), (humanStorage(ramTotalBytes))) +
        if (lowMemory) L10n.t("（内存紧张）") else ""
} else {
    unknown
}
val uptimeLine = if (uptimeMs > 0) uptimeText(uptimeMs) else unknown

val wifiRows = mutableListOf<Pair<String, String>>()
if (networkText == "Wi-Fi") {
    wifiRows += L10n.t("Wi-Fi 名称") to wifiSsid.ifBlank {
        L10n.t("系统未提供（对方暂未开启定位权限时安卓不给名称）")
    }
    if (wifiStandardText.isNotBlank()) wifiRows += L10n.t("Wi-Fi 标准") to wifiStandardText
    if (wifiFrequencyMhz > 0) {
        wifiRows += L10n.t("频段") to wifiBandText(wifiFrequencyMhz)
    }
    if (wifiSignalDbm < 0) {
        wifiRows += L10n.t("信号") to "$wifiSignalDbm dBm（${wifiSignalText(wifiSignalDbm)}）"
    }
    if (wifiLinkSpeedMbps > 0) {
        wifiRows += L10n.t("连接速度") to "$wifiLinkSpeedMbps Mbps"
    }
}
val batteryRows = mutableListOf<Pair<String, String>>()
batteryRows += L10n.t("电量") to batteryLine
batteryRows += L10n.t("充电") to chargingLine
batteryTempC?.let { batteryRows += L10n.t("电池温度") to "%.1f℃".format(it) }
if (batteryHealthText.isNotBlank()) batteryRows += L10n.t("电池健康") to batteryHealthText
if (batteryVoltageMv > 0) {
    batteryRows += L10n.t("电池电压") to "%.2f V".format(batteryVoltageMv / 1000.0)
}
if (batteryChargeCounterMah >= 0) {
    batteryRows += L10n.t("剩余电荷") to "$batteryChargeCounterMah mAh"
}
batteryCurrentMa?.let { batteryRows += L10n.t("瞬时电流") to L10n.tp((it), L10n.t(" mA（参考）")) }
if (batteryTechnology.isNotBlank()) batteryRows += L10n.t("电池类型") to batteryTechnology
if (powerSaveMode) batteryRows += L10n.t("省电模式") to L10n.t("已开启")
if (thermalText.isNotBlank()) batteryRows += L10n.t("发热状态") to thermalText
val statusRows = mutableListOf<Pair<String, String>>()
statusRows += L10n.t("移动状态") to motionText()
speedMps?.let {
    statusRows += L10n.t("速度") to L10n.t("约 %.1f km/h").format(it * 3.6f)
}
statusRows += L10n.t("海拔") to altitudeText()
statusRows += L10n.t("前台应用类别") to foregroundCategoryText()
statusRows += L10n.t("视频浏览迹象") to videoBrowsingHintText()
statusRows += L10n.t("屏幕方向") to when (screenOrientation) {
    PeerStatusWire.ORIENTATION_LANDSCAPE -> L10n.t("横屏")
    PeerStatusWire.ORIENTATION_PORTRAIT -> L10n.t("竖屏")
    else -> if (hasPeerStatusSignals) unknown else L10n.t("未提供（对方旧版本未回传）")
}
statusRows += L10n.t("媒体声音") to when (mediaAudioActive) {
    true -> L10n.t("播放中")
    false -> L10n.t("未播放")
    null -> if (hasPeerStatusSignals) unknown else L10n.t("未提供（对方旧版本未回传）")
}
if (audioOutputText.isNotBlank()) {
    statusRows += L10n.t("音频输出") to audioOutputText
}
if (ringerModeText.isNotBlank()) {
    statusRows += L10n.t("响铃模式") to ringerModeText
}
statusRows += L10n.t("行为推测") to behaviorInference().displayText()
return listOf(
    L10n.t("手机") to listOf(
        L10n.t("型号") to modelLine,
        L10n.t("品牌") to brandDisplayName.ifBlank { brand }
            .ifBlank { unknown } +
            if (brandLogoKey.isNotBlank() &&
                brandLogoKey != "unknown"
            ) {
                "（logo: $brandLogoKey）"
            } else {
                ""
            },
        L10n.t("设备代号") to textOrUnknown(deviceCodename),
        L10n.t("系统版本") to systemLine,
        L10n.t("安全补丁") to textOrUnknown(securityPatch),
        L10n.t("My Love 版本") to appLine,
        L10n.t("屏幕") to screenLine,
        L10n.t("屏幕状态") to screenStateLine,
        L10n.t("处理器") to cpuLine,
        L10n.t("开机时长") to uptimeLine,
        L10n.t("语言 / 时区") to localeLine,
    ),
    L10n.t("当前状态") to statusRows,
    L10n.t("电量") to batteryRows,
    L10n.t("网络") to (listOf(
        L10n.t("连接") to connectionLine,
        L10n.t("互联网") to internetLine,
        L10n.t("带宽估计") to bandwidthLine,
        L10n.t("局域网 IP") to localIpText.ifBlank { unknown },
    ) + wifiRows),
    L10n.t("存储与内存") to listOf(
        L10n.t("内部存储") to storageLine,
        L10n.t("运行内存") to ramLine,
    ),
)
}

companion object {
/** 存储/内存容量人话（GB 一位小数，<1GB 用 MB）。 */
fun humanStorage(bytes: Long): String = when {
    bytes <= 0L -> L10n.t("未知")
    bytes >= 1024L * 1024 * 1024 ->
        "%.1f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024L * 1024 ->
        "%.0f MB".format(bytes / 1024.0 / 1024.0)
    else -> "${bytes / 1024} KB"
}

/** Wi-Fi 频段人话。 */
fun wifiBandText(frequencyMhz: Int): String = when {
    frequencyMhz in 2400..2500 -> "2.4 GHz（$frequencyMhz MHz）"
    frequencyMhz in 4900..5900 -> "5 GHz（$frequencyMhz MHz）"
    frequencyMhz in 5900..7125 -> "6 GHz（$frequencyMhz MHz）"
    frequencyMhz > 0 -> "$frequencyMhz MHz"
    else -> L10n.t("未知")
}

/** Wi-Fi 信号强弱人话（dBm 越接近 0 越强）。 */
fun wifiSignalText(dbm: Int): String = when {
    dbm >= -50 -> L10n.t("很强")
    dbm >= -60 -> L10n.t("强")
    dbm >= -70 -> L10n.t("一般")
    dbm >= -80 -> L10n.t("弱")
    else -> L10n.t("很弱")
}

/** 开机时长人话。 */
fun uptimeText(uptimeMs: Long): String {
    val totalMinutes = uptimeMs / 60_000L
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> L10n.tp((days), L10n.t(" 天 "), (hours), L10n.t(" 小时"))
        hours > 0 -> L10n.tp((hours), L10n.t(" 小时 "), (minutes), L10n.t(" 分钟"))
        else -> L10n.tp((minutes), L10n.t(" 分钟"))
    }
}
}
}

/**
 * 剪贴板载荷。敏感内容发送端先打码预览并二次确认，见 ClipboardGuard。
 *
 * [state] 区分「读到的结果」而不是只靠 text 是否为空猜：
 * - [STATE_TEXT]：[text] 是对方当前剪贴板文字；
 * - [STATE_EMPTY]：对方剪贴板确实没有文字（前台可读且为空）；
 * - [STATE_UNREADABLE]：安卓 10+ 后台/无焦点时系统不让读，
 *   旧实现把这种情况误报成「剪贴板是空的」；
 * - [STATE_NON_TEXT]：剪贴板里是图片/文件等非文字内容；
 * - [STATE_SENSITIVE_BLOCKED]：含敏感内容未自动发送（[text] 为空，
 *   原文不发出），等对方本机确认后再发。
 * 旧版对端不带 state 时默认 [STATE_TEXT]，空 text 仍按空处理；
 * 新字段对旧版接收端是未知键，Json ignoreUnknownKeys 忽略。
 */
@Serializable
data class ClipboardPayload(
val text: String,
/** 发送端检测到疑似验证码/卡号/身份证等敏感内容。 */
val sensitive: Boolean = false,
val truncated: Boolean = false,
val sentAtMs: Long = 0L,
val state: String = STATE_TEXT,
) {
companion object {
const val STATE_TEXT = "text"
const val STATE_EMPTY = "empty"
const val STATE_UNREADABLE = "unreadable"
const val STATE_NON_TEXT = "non_text"
const val STATE_SENSITIVE_BLOCKED = "sensitive_blocked"
}
}

/** 文件发送元信息（内容走既有分片通道 kind=file.data）。 */
@Serializable
data class FileMeta(
val fileName: String,
val sizeBytes: Long,
val mimeType: String = "application/octet-stream",
)

/** 语音消息元信息（内容走分片通道 kind=voice.data，AAC/M4A）。 */
@Serializable
data class VoiceMeta(
val durationSeconds: Int,
val sizeBytes: Long,
)
