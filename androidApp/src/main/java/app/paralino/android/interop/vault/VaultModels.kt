package app.paralino.android.interop.vault

import app.paralino.android.utils.L10n

import app.paralino.android.interop.model.ConsentScope
import kotlinx.serialization.Serializable

/**
 * 本地保存库（vault）模型：第三阶段。
 *
 * 铁律（不可违背）：
 * - 保存必须对方事先在确认弹窗中明示同意保存（[VaultItem.saveAllowed] = true），
 *   未同意只能实时查看、不能落盘；禁止任何未经同意的录制/保存。
 * - 保存 / 查看 / 删除 / 清空 / 导出都要写审计（见 VaultRepository 实现）。
 * - [VaultItem.relativePath] / [VaultItem.thumbnailRelativePath] 一律是相对 vault
 *   根目录的相对路径，禁止把绝对路径写进索引或对外展示，避免泄露设备目录结构。
 * - 时间统一 epoch 毫秒（Long），与 model 包保持一致。
 */

/**
 * 保存条目类型。[labelZh] 为 UI 展示用中文名；[consentScope] 为审计时的
 * scope 映射；[folderName] 为保险库内按类型分文件存放的子目录名
 * （files/<folderName>/<id>.bin，见 FileVaultRepository），只用小写
 * 字母与连字符，禁止改名——改名会让新旧条目分到两个目录。
 */
@Serializable
enum class VaultItemType(
    val labelZh: String,
    val consentScope: ConsentScope,
    val folderName: String,
) {
    /** 定位快照（坐标等结构化数据存 detailJson，通常无文件）。 */
    LOCATION(L10n.t("定位快照"), ConsentScope.LOCATION_SHARE, "location"),

    /** 相册原图（对方同意保存后落盘的原图文件）。 */
    ALBUM_PHOTO(L10n.t("相册照片"), ConsentScope.ALBUM_READ, "album"),

    /** 单帧截屏图片。 */
    SCREENSHOT(L10n.t("截屏"), ConsentScope.SCREEN_CAPTURE, "screenshot"),

    /** 屏幕录制视频（MP4）。 */
    SCREEN_RECORD(L10n.t("屏幕录制"), ConsentScope.SCREEN_LIVE, "screen-record"),

    /**
     * 摄像头录制视频（MP4）。前置/后置朝向写在 detailJson（如 {"facing":"front"}）；
     * 审计 scope 默认映射后置，朝向为前置时调用方可在 detail 中注明，
     * 待模型组扩展审计枚举时再细分。
     */
    CAMERA_RECORD(L10n.t("摄像头录制"), ConsentScope.CAMERA_BACK, "camera-record"),

    /** 麦克风录音（M4A / AAC）。 */
    AUDIO_RECORD(L10n.t("录音"), ConsentScope.MIC_LIVE, "audio"),

    /** 应用使用情况快照（结构化数据存 detailJson，通常无文件）。 */
    APP_USAGE(L10n.t("应用使用情况"), ConsentScope.APPS_USAGE, "app-usage"),
    ;

    companion object {
        /**
         * 保险库文件夹式分组/筛选的展示顺序：录制类在前（用户最常找），
         * 其次截屏、相册，最后快照类。必须覆盖全部类型（有单测锁定）。
         */
        val DISPLAY_ORDER: List<VaultItemType> = listOf(
            SCREEN_RECORD,
            CAMERA_RECORD,
            AUDIO_RECORD,
            SCREENSHOT,
            ALBUM_PHOTO,
            LOCATION,
            APP_USAGE,
        )
    }
}

/**
 * 截屏完整图密钥状态（第十一阶段，仅 [VaultItemType.SCREENSHOT] 有意义）。
 *
 * - [NONE]：无完整图——付费完整截屏、未同意保存的免费半屏、托管失败、
 *   或第十一阶段之前的旧条目，付费也无法恢复完整图；
 * - [ESCROWED]：完整图密文在本机保险库、密钥托管在 relay 服务器，
 *   付费校验通过后可申请释放密钥解锁；
 * - [UNLOCKED]：已解锁，完整图已替换半屏预览为主图，密文已删除。
 */
@Serializable
enum class ScreenshotKeyState(val labelZh: String) {
    NONE(L10n.t("无完整图")),
    ESCROWED(L10n.t("完整图已加密保存")),
    UNLOCKED(L10n.t("已完整打开")),
}

/**
 * 一条已保存记录的索引项。
 *
 * - [id]：全局唯一，建议 UUID；同时用作加密文件名的一部分，只允许
 *   字母/数字/`.`/`-`/`_`，仓库层会校验，禁止路径穿越。
 * - [grantNonce]：保存所依据的 ConsentGrant 的 nonce，把「这条保存」与
 *   「对方那次同意」绑定，事后审计可追溯；为空视为无依据，仓库拒绝保存。
 * - [saveAllowed]：对方在确认弹窗中是否明示同意保存。false 时仓库 save()
 *   必须抛 IllegalStateException，UI 也不应提供保存入口（双重门禁）。
 * - [relativePath]：加密文件相对 vault 根目录的路径（如 `files/screen-record/<id>.bin`，按类型分文件夹）；
 *   纯元数据条目（定位/应用情况）为 null，内容在 [detailJson]。
 * - [sha256]：明文字节的 SHA-256 十六进制小写；纯元数据条目为 detailJson 的哈希。
 *   读取解密后仓库会复核，不一致视为文件损坏/被篡改并报错，不返回数据。
 * - [sizeBytes]：明文字节数（不含加密 IV/标签开销），容量统计以此为准。
 * - [durationMs]：录制类条目的时长；图片/快照为 null。
 * - [detailJson]：结构化附加信息（坐标、朝向、应用列表等）的 JSON 字符串；
 *   不要往里塞大块二进制或密钥。
 * - [screenshotId] / [fullImageCipherRelativePath] / [screenshotKeyState]：
 *   第十一阶段完整图托管字段（见 [ScreenshotKeyState]）。密文文件存
 *   vault 加密区（`files/screenshot/<id>.fullcipher.bin`，保险库本机加密再套一层），
 *   删除条目连带删除。旧索引无此三字段时按默认值解析（NONE），不报错。
 */
@Serializable
data class VaultItem(
    val id: String,
    val type: VaultItemType,
    val peerDeviceId: String,
    val peerName: String,
    val createdAt: Long,
    val durationMs: Long? = null,
    val sizeBytes: Long = 0L,
    val grantNonce: String,
    val saveAllowed: Boolean,
    val relativePath: String? = null,
    val thumbnailRelativePath: String? = null,
    val sha256: String = "",
    val title: String = "",
    val detailJson: String = "{}",
    /** 完整图标识（密钥托管/释放的键）；无完整图为 null。 */
    val screenshotId: String? = null,
    /** 完整图密文相对路径（vault 加密区）；无完整图/已解锁为 null。 */
    val fullImageCipherRelativePath: String? = null,
    /** 完整图密钥状态，见 [ScreenshotKeyState]。 */
    val screenshotKeyState: ScreenshotKeyState = ScreenshotKeyState.NONE,
)

/**
 * 保留策略。
 *
 * - [retentionDays]：保留天数，超过即过期清理；默认 90 天。<= 0 表示不按时间过期
 *   （不推荐，UI 应给出上限）。
 * - [maxTotalBytes]：容量上限，默认 2 GiB；超限时按最旧优先删除直至回到上限内。
 * - [autoCleanup]：true 时每次 save() 成功后自动跑一轮清理；
 *   false 时只在显式调用 runRetentionCleanup() 时清理（手动清理不受此开关影响）。
 */
@Serializable
data class RetentionPolicy(
    val retentionDays: Int = 90,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val autoCleanup: Boolean = true,
) {
    init {
        require(maxTotalBytes > 0) { L10n.t("maxTotalBytes 必须为正数") }
    }

    companion object {
        /** 2 GiB。 */
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L * 1024L
    }
}
