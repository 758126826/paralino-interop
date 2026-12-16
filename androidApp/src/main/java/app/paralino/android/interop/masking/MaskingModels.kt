package app.paralino.android.interop.masking

import app.paralino.android.utils.L10n

/**
 * 敏感内容屏蔽核心模型（第五阶段 A 组）。
 *
 * 铁律（不可违背）：
 * - 屏蔽在被看手机源头处理：画面离开手机前先打码，原文不传输、不保存、不进日志；
 *   保存库（vault）只存打码版。任何调用方拿到 [MaskResult.bitmap] 之前，
 *   不得把原始帧编码、落盘或经信令发出。
 * - 识别不是 100%：多层 fail-safe（敏感应用整屏 + OCR 区域打码）；
 *   OCR 失败/超时/不确定时 fail-closed——整帧打码或丢弃，绝不放行原文。
 * - 屏蔽默认开启，只能设备主人（被看方本人）在本机调整；关闭/弱化需二次确认
 *   并记审计；对方（查看方）无权关闭，信令层不得暴露任何远程改设置入口。
 * - 本文件为纯逻辑模型，无 Android 依赖，可在 JVM 上单测
 *   （Bitmap 相关契约见 FrameMasker.kt 的 MaskResult / MaskingGate）。
 */

/**
 * 归一化矩形：坐标为相对帧宽/高的比例，范围 0..1，左上角原点。
 * 与具体分辨率无关，OCR 降采样检测得到的区域可直接套回原帧。
 */
data class MaskRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()) {
            L10n.t("MaskRect 坐标必须为有限数")
        }
        require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f) {
            L10n.tp(L10n.t("MaskRect 坐标必须归一化到 0..1: ("), (left), ",", (top), ",", (right), ",", (bottom), ")")
        }
        require(left <= right && top <= bottom) { L10n.t("MaskRect 左上不得大于右下") }
    }

    val width: Float get() = right - left
    val height: Float get() = bottom - top

    /**
     * 按自身宽高比例外扩并钳制到 0..1。
     * OCR 框通常只包住字形本身，打码前必须外扩，盖住描边/阴影/相邻半个字符，
     * 否则边缘残留可能被放大辨认。
     */
    fun expandedByFraction(fractionX: Float = 0.15f, fractionY: Float = 0.35f): MaskRect {
        val padX = maxOf(width * fractionX, MIN_PAD)
        val padY = maxOf(height * fractionY, MIN_PAD)
        return MaskRect(
            left = (left - padX).coerceIn(0f, 1f),
            top = (top - padY).coerceIn(0f, 1f),
            right = (right + padX).coerceIn(0f, 1f),
            bottom = (bottom + padY).coerceIn(0f, 1f),
        )
    }

    /** 与另一矩形是否相交（相邻块判定用）。 */
    fun intersects(other: MaskRect): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top

    companion object {
        /** 外扩最小边距（归一化），避免小字框外扩后仍贴边。 */
        const val MIN_PAD: Float = 0.006f

        val WHOLE_FRAME: MaskRect = MaskRect(0f, 0f, 1f, 1f)

        /**
         * 把 OCR 引擎给出的像素框换算为归一化框并钳制。
         * 引擎返回的框可能越界或退化（宽高为 0），这里统一收口，
         * 退化框返回 null 由调用方丢弃——但注意：丢弃退化框只适用于
         * 「该块无敏感命中」的情形，敏感命中却无有效框时调用方应整帧打码。
         */
        fun fromPixels(
            leftPx: Int,
            topPx: Int,
            rightPx: Int,
            bottomPx: Int,
            frameWidthPx: Int,
            frameHeightPx: Int,
        ): MaskRect? {
            if (frameWidthPx <= 0 || frameHeightPx <= 0) return null
            val l = (leftPx.toFloat() / frameWidthPx).coerceIn(0f, 1f)
            val t = (topPx.toFloat() / frameHeightPx).coerceIn(0f, 1f)
            val r = (rightPx.toFloat() / frameWidthPx).coerceIn(0f, 1f)
            val b = (bottomPx.toFloat() / frameHeightPx).coerceIn(0f, 1f)
            if (r <= l || b <= t) return null
            return MaskRect(l, t, r, b)
        }
    }
}

/** 打码原因。只记类别，审计/日志里绝不出现被打码的原文。 */
enum class MaskReason {
    /** 前台是敏感应用（短信/银行/支付/验证器/密码管理器），整屏屏蔽。 */
    SENSITIVE_APP,

    /** 验证码（语境关键词附近的数字，或独立 6 位数字串）。 */
    VERIFICATION_CODE,

    /** 银行卡号（13-19 位 + Luhn 校验通过）。 */
    BANK_CARD,

    /** 身份证号（18 位 + 校验位通过）。 */
    ID_CARD,

    /** 密码字段（圆点/星号串，或密码标签附近的口令样式文本）。 */
    PASSWORD_FIELD,

    /** 手机号/座机号（大陆手机号式样、座机区号式样，或电话标签附近的号码）。 */
    PHONE_NUMBER,

    /** 存款/余额等金额（金融语境金额，或大额货币金额）。 */
    MONEY_AMOUNT,

    /** OCR 失败/超时/结果不确定，fail-closed 整帧打码。 */
    OCR_UNCERTAIN,

    /** 旧版半屏截屏标记（兼容保留，新截屏不再产生）。 */
    FREE_TIER_HALF,
}

/** 一个待打码区域。[rect] 已外扩，可直接绘制。 */
data class MaskRegion(
    val rect: MaskRect,
    val reason: MaskReason,
)

/**
 * 一帧的屏蔽判定。
 * - [Pass]：未命中任何规则，原帧可放行（仍只是「未识别到」，不是「保证无敏感内容」）。
 * - [Regions]：局部打码后放行。
 * - [WholeFrame]：整帧替换为占位图，原文一像素都不出手机。
 */
sealed interface MaskDecision {
    object Pass : MaskDecision

    data class Regions(val regions: List<MaskRegion>) : MaskDecision

    data class WholeFrame(val reason: MaskReason) : MaskDecision
}

/**
 * 画面来源。不同来源策略不同（见 DefaultMaskingGate）：
 * - [SCREENSHOT] 单帧截屏、[SCREEN_RECORD] 录屏逐帧、[ALBUM_SAVE] 相册存库前：
 *   每帧完整检测，宁可慢不可漏。
 * - [SCREEN_LIVE] 实时共享：检测节流 + 区域复用（LiveMaskingPolicy），
 *   但首帧/切应用/OCR 失败时仍 fail-closed。
 *
 * 注意：摄像头画面不走本管线、不做 OCR（阶段44-5 核查结论，详见 MASKING.md）——
 * 摄像头拍到纸面证件/另一块屏幕时，角度、反光、抖动、遮挡使 OCR 漏识率
 * 远高于屏幕帧；且现采集链是 Camera2Capturer 直连 VideoSource，
 * 没有逐帧拦截点，要 fail-closed 必须先扣帧等 OCR 判定（加延迟/耗电/发热），
 * 区域复用窗口内纸面一移动就可能露出原文。做不到可靠打码就不假装能打：
 * 摄像头共享靠同意弹窗明示「不自动打码、勿对着证件/屏幕」+ 常驻提示 +
 * 随时停止，不靠内容屏蔽。切勿在文案里宣称摄像头画面已打码。
 */
enum class MaskSource {
    SCREENSHOT,
    SCREEN_RECORD,
    SCREEN_LIVE,
    ALBUM_SAVE,
}
