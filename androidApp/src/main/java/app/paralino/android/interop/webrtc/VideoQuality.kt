package app.paralino.android.interop.webrtc

import app.paralino.android.utils.L10n

import android.content.Context

/**
 * 实时视频清晰度档位（摄像头 / 实时屏幕，查看端选择、采集端执行）。
 *
 * 口径：
 * - [DEFAULT] 与加档位之前的参数完全一致：屏幕帧宽上限 720、名义
 *   15fps；摄像头 720x1280、24fps；两者都不给编码器设码率上限
 *   （[VideoQualitySpec.maxBitrateBps] 为 null，WebRTC 按网络自适应）。
 *   没选过档位的用户行为不变。
 * - 其余档位同时约束三件事：采集分辨率、帧率上限、编码码率上限。
 *   都是「上限」不是保证值：摄像头硬件没有该格式时采集器选最接近
 *   的支持格式，网络差时 WebRTC 自适应还会继续降码率/帧率。
 * - 屏幕档位的 width 是帧宽上限、高度按对方屏幕长宽比等比缩放
 *   不裁剪（与旧 downscaleForLive 宽 ≤720 同口径）；height 只是
 *   16:9 名义值，不拿来裁屏幕帧。摄像头档位 width/height 是
 *   请求采集格式（竖屏口径，横屏时采集器按传感器方向旋转）。
 * - 流畅档摄像头 360x640、10fps、300kbps（阶段47再降：
 *   未付费恒此档，付费后默认 720x1280 起自由选档）。
 * - 超清 1440 宽对采集端内存/发热/流量压力明显（屏幕逐帧
 *   Bitmap 打码 + I420 转换），只在查看端明确选了才用，默认不选。
 */
data class VideoQualitySpec(
    val width: Int,
    val height: Int,
    val fps: Int,
    /** 编码码率上限（bps）；null = 不设上限（默认档，保持旧行为）。 */
    val maxBitrateBps: Int?,
)

/** 档位按功能分组持久化：屏幕（看文字）与摄像头（看人）可各选各的。 */
enum class VideoQualityGroup(val prefKey: String) {
    SCREEN("screen"),
    CAMERA("camera"),
}

enum class VideoQualityTier(
    val wireName: String,
    val label: String,
    val screenSpec: VideoQualitySpec,
    val cameraSpec: VideoQualitySpec,
) {
    SMOOTH(
        wireName = "smooth",
        label = L10n.t("流畅"),
        screenSpec = VideoQualitySpec(540, 960, fps = 10, maxBitrateBps = 600_000),
        cameraSpec = VideoQualitySpec(360, 640, fps = 10, maxBitrateBps = 300_000),
    ),
    DEFAULT(
        wireName = "default",
        label = L10n.t("默认"),
        // 与旧写死参数一致：屏幕 addScreenVideoTrack(720,1280,15) +
        // 帧宽 ≤720；摄像头 addCameraVideoTrack(720,1280,24)；无码率上限。
        screenSpec = VideoQualitySpec(720, 1280, fps = 15, maxBitrateBps = null),
        cameraSpec = VideoQualitySpec(720, 1280, fps = 24, maxBitrateBps = null),
    ),
    HD(
        wireName = "hd",
        label = L10n.t("高清"),
        screenSpec = VideoQualitySpec(1080, 1920, fps = 20, maxBitrateBps = 3_500_000),
        cameraSpec = VideoQualitySpec(1080, 1920, fps = 30, maxBitrateBps = 4_000_000),
    ),
    ULTRA(
        wireName = "ultra",
        label = L10n.t("超清"),
        screenSpec = VideoQualitySpec(1440, 2560, fps = 24, maxBitrateBps = 6_000_000),
        cameraSpec = VideoQualitySpec(1440, 2560, fps = 30, maxBitrateBps = 8_000_000),
    ),
    ;

    fun specFor(group: VideoQualityGroup): VideoQualitySpec = when (group) {
        VideoQualityGroup.SCREEN -> screenSpec
        VideoQualityGroup.CAMERA -> cameraSpec
    }

    companion object {
        /** 未知/空 wireName 一律回默认档（旧版本对方不带字段时同此）。 */
        fun fromWireName(wireName: String?): VideoQualityTier =
            entries.firstOrNull { it.wireName == wireName } ?: DEFAULT
    }
}

/**
 * 查看端档位持久化（本机 SharedPreferences，非敏感设置，明文即可）。
 * 屏幕与摄像头分开记；前/后摄像头共用一份。杀进程/覆盖安装保留，
 * 卸载清除后回默认档。
 */
class VideoQualityStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(group: VideoQualityGroup): VideoQualityTier =
        VideoQualityTier.fromWireName(prefs.getString(group.prefKey, null))

    fun save(group: VideoQualityGroup, tier: VideoQualityTier) {
        prefs.edit().putString(group.prefKey, tier.wireName).apply()
    }

    private companion object {
        const val PREFS_NAME = "interop_video_quality"
    }
}
