package app.paralino.android.interop.masking

import app.paralino.android.utils.L10n

import android.content.Context
import android.content.SharedPreferences

/**
 * 敏感内容屏蔽设置。默认全开——这是铁律的落点：
 * 屏蔽默认开启，只能设备主人（被看方本人）在本机调整；
 * 关闭/弱化任一开关需二次确认并记审计（见 [MaskingSettingsPolicy]）；
 * 对方（查看方）无权关闭，信令层不得暴露远程改设置入口，
 * 本文件也不提供任何远程通道。
 */
data class MaskingSettings(
    /** 总开关。关掉后所有画面原样放行——最危险的开关，二次确认文案必须明示后果。 */
    val enabled: Boolean = true,
    /** 敏感应用整屏屏蔽（短信/银行/支付/验证器/密码管理器）。 */
    val maskSensitiveApps: Boolean = true,
    /** OCR 区域打码（验证码/卡号/身份证/密码/手机号/存款金额）。关掉后只剩整屏层。 */
    val ocrEnabled: Boolean = true,
    /**
     * 相册存库前打码。保存库只存打码版是铁律，此开关默认开；
     * 关掉意味着存库图片可能含原文，二次确认文案必须明示。
     */
    val maskAlbumOnSave: Boolean = true,
    /**
     * OCR 失败/超时时整帧打码（fail-closed）。关掉后 OCR 失败放行原文，
     * 仅供主人排障时临时使用，二次确认 + 审计。
     */
    val failClosed: Boolean = true,
    /**
     * 摄像头画面马赛克遮蔽（可行版）：打开后摄像头共享/录像
     * 发出的整帧先马赛克，对方只看到模糊轮廓，看不清人脸与
     * 纸面文字。默认关（家人看清画面是摄像头共享本意），
     * 主人需要时打开；与总开关无关，打开即生效。
     */
    val cameraMosaic: Boolean = false,
)

/** 设置存储接口。实现只落本机私有存储，不同步、不上传。 */
interface MaskingSettingsStore {
    fun load(): MaskingSettings
    fun save(settings: MaskingSettings)
}

/**
 * SharedPreferences 实现：应用私有 prefs（MODE_PRIVATE），
 * 其他应用不可读；不进备份明文的责任在接入层（backup rules 排除）。
 * 读取时任何缺失/损坏都回落到默认全开——设置读不出来时宁可多屏蔽。
 */
class SharedPreferencesMaskingSettingsStore(context: Context) : MaskingSettingsStore {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): MaskingSettings = MaskingSettings(
        enabled = prefs.getBoolean(KEY_ENABLED, true),
        maskSensitiveApps = prefs.getBoolean(KEY_MASK_SENSITIVE_APPS, true),
        ocrEnabled = prefs.getBoolean(KEY_OCR_ENABLED, true),
        maskAlbumOnSave = prefs.getBoolean(KEY_MASK_ALBUM_ON_SAVE, true),
        failClosed = prefs.getBoolean(KEY_FAIL_CLOSED, true),
        cameraMosaic = prefs.getBoolean(KEY_CAMERA_MOSAIC, false),
    )

    override fun save(settings: MaskingSettings) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
            .putBoolean(KEY_MASK_SENSITIVE_APPS, settings.maskSensitiveApps)
            .putBoolean(KEY_OCR_ENABLED, settings.ocrEnabled)
            .putBoolean(KEY_MASK_ALBUM_ON_SAVE, settings.maskAlbumOnSave)
            .putBoolean(KEY_FAIL_CLOSED, settings.failClosed)
            .putBoolean(KEY_CAMERA_MOSAIC, settings.cameraMosaic)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "interop_masking"
        const val KEY_ENABLED = "enabled"
        const val KEY_MASK_SENSITIVE_APPS = "mask_sensitive_apps"
        const val KEY_OCR_ENABLED = "ocr_enabled"
        const val KEY_MASK_ALBUM_ON_SAVE = "mask_album_on_save"
        const val KEY_FAIL_CLOSED = "fail_closed"
        const val KEY_CAMERA_MOSAIC = "camera_mosaic"
    }
}

/**
 * 设置变更策略：哪些变更算「弱化屏蔽」，必须二次确认 + 审计。
 * UI 层（C 组）流程：用户改开关 → [requiresSecondConfirmation] 为 true 时
 * 弹二次确认（文案明示后果）→ 用户确认后才 save，并按
 * [MaskingAuditEvents.SETTINGS_WEAKENED] 记审计；取消则不保存。
 * 加强屏蔽（关→开）不需要二次确认，直接保存。
 */
object MaskingSettingsPolicy {

    /** 从 [old] 到 [new] 是否弱化了屏蔽（任一开关由开变关）。 */
    fun isWeakening(old: MaskingSettings, new: MaskingSettings): Boolean =
        (old.enabled && !new.enabled) ||
            (old.maskSensitiveApps && !new.maskSensitiveApps) ||
            (old.ocrEnabled && !new.ocrEnabled) ||
            (old.maskAlbumOnSave && !new.maskAlbumOnSave) ||
            (old.failClosed && !new.failClosed)

    /** 弱化变更必须二次确认；加强或无变化不需要。 */
    fun requiresSecondConfirmation(old: MaskingSettings, new: MaskingSettings): Boolean =
        isWeakening(old, new)

    /**
     * 弱化项的人读清单（二次确认弹窗与审计 detail 用）。
     * 只写开关名，不写任何画面内容。
     */
    fun weakenedItems(old: MaskingSettings, new: MaskingSettings): List<String> = buildList {
        if (old.enabled && !new.enabled) add(L10n.t("关闭敏感内容屏蔽总开关"))
        if (old.maskSensitiveApps && !new.maskSensitiveApps) add(L10n.t("关闭敏感应用整屏屏蔽"))
        if (old.ocrEnabled && !new.ocrEnabled) add(L10n.t("关闭验证码/卡号 OCR 打码"))
        if (old.maskAlbumOnSave && !new.maskAlbumOnSave) add(L10n.t("关闭相册存库前打码"))
        if (old.failClosed && !new.failClosed) add(L10n.t("关闭识别失败时整帧屏蔽"))
    }
}

/**
 * 屏蔽审计事件名。现有 AuditAction 枚举无屏蔽专用值（本组不改 model/），
 * 接入层（B 组）把事件名写进 AuditEntry.detail 并映射到最接近的 AuditAction
 * （如 CAPTURED/VIEWED），或在 model 层新增枚举后改映射；事件名本身保持不变，
 * 保证历史审计可检索。审计只记事件类型/来源/数量/原因类别，绝不记原文。
 */
object MaskingAuditEvents {
    /** 一帧被局部打码后放行。detail 记来源 + 区域数 + 原因类别集合。 */
    const val MASKED_REGIONS = "masking.masked_regions"

    /** 一帧被整帧屏蔽（敏感应用或 OCR 不确定）。detail 记来源 + 原因类别。 */
    const val WHOLE_FRAME = "masking.whole_frame"

    /** 一帧未命中放行。仅在屏蔽开启时记；屏蔽关闭时的放行记 [PASSED_DISABLED]。 */
    const val PASSED = "masking.passed"

    /** 屏蔽被主人关闭期间帧被原样放行——必须可审计追溯。 */
    const val PASSED_DISABLED = "masking.passed_disabled"

    /** 主人弱化屏蔽设置（已二次确认）。detail 记 weakenedItems 清单。 */
    const val SETTINGS_WEAKENED = "masking.settings_weakened"

    /** 主人加强/恢复屏蔽设置。 */
    const val SETTINGS_STRENGTHENED = "masking.settings_strengthened"
}
