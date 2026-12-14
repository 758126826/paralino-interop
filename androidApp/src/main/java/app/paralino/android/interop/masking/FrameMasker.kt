package app.paralino.android.interop.masking

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 一帧屏蔽处理结果。
 * - [MaskDecision.Pass]：[bitmap] 是原帧本身（同一引用，未复制），可放行。
 * - [MaskDecision.Regions] / [MaskDecision.WholeFrame]：[bitmap] 是打码后的
 *   新图；调用方必须立即回收/丢弃原帧，绝不编码、落盘或发出原帧。
 * [maskedRegionCount]：局部打码区域数；整帧屏蔽记 1；放行记 0。
 */
data class MaskResult(
    val bitmap: Bitmap,
    val decision: MaskDecision,
    val maskedRegionCount: Int,
)

/**
 * 屏蔽审计回调。只传来源与判定（类型/数量/原因类别），
 * 绝不传画面内容或 OCR 原文。接入层据此写 AuditLog
 * （事件名见 [MaskingAuditEvents]）。
 * 实现不得抛异常；[DefaultMaskingGate] 仍会兜底捕获，
 * 避免审计故障导致调用方走异常分支误放行原帧。
 */
interface MaskingAuditSink {
    fun onMasked(source: MaskSource, decision: MaskDecision)

    /**
     * 屏蔽被主人关闭期间的放行（与「开启但未命中」的 Pass 区分审计）。
     * 默认转发到 [onMasked]，接入层可覆写以记
     * [MaskingAuditEvents.PASSED_DISABLED]。
     */
    fun onPassedWhileDisabled(source: MaskSource) {
        onMasked(source, MaskDecision.Pass)
    }

    companion object {
        /** 空实现：仅测试/预览用，正式接入必须接真实审计。 */
        val NONE: MaskingAuditSink = object : MaskingAuditSink {
            override fun onMasked(source: MaskSource, decision: MaskDecision) = Unit
        }
    }
}

/**
 * 屏蔽门：所有离开被看手机的画面（截屏/录屏/实时/相册存库）
 * 必须先过此门。调用方契约：
 * - 只能使用返回的 [MaskResult.bitmap]；原帧在 Regions/WholeFrame 时立即丢弃。
 * - 本门抛异常（理论上不应发生）时调用方必须丢弃该帧，禁止原样放行兜底。
 * - [foregroundPackage] 为 UsageStatsManager 近似推断的前台包名，
 *   拿不到传 null（整屏层不触发，靠 OCR + fail-closed）。
 * - 摄像头画面不走此门、不做 OCR（见 MASKING.md）。
 */
interface MaskingGate {
    suspend fun process(
        bitmap: Bitmap,
        source: MaskSource,
        foregroundPackage: String?,
    ): MaskResult
}

/**
 * 实时共享（SCREEN_LIVE）的降采样/节流策略。
 * 实时帧率下逐帧全分辨率 OCR 功耗与延迟都不可接受，故：
 * - OCR 输入降采样到长边 [ocrMaxDimension]（归一化区域与分辨率无关，
 *   检测结果可直接套回原帧；代价是小字验证码识别率下降，
 *   靠敏感应用整屏层与独立 6 位规则兜底，取舍写明在此）。
 * - 两次 OCR 至少间隔 [detectionIntervalMs]，间隔内帧复用上次区域打码。
 *   区域复用的风险：画面内容变化（新验证码弹出）到下次检测之间
 *   最多 [detectionIntervalMs] 的窗口内新内容可能未被打码；
 *   缩短间隔降低风险但增加功耗。切应用（前台包名变化）立即失效缓存重检。
 * - 缓存区域最长复用 [regionReuseMs]，超过必须重检；
 *   首帧无缓存时先 OCR 再放行，OCR 失败整帧屏蔽——
 *   实时共享开始的头几帧宁可黑屏，不可裸奔。
 * - OCR 失败后 [failureRetryMs] 内直接整帧屏蔽不重试，避免故障时逐帧空转耗电。
 */
data class LiveMaskingPolicy(
    val detectionIntervalMs: Long = 500L,
    val regionReuseMs: Long = 1_500L,
    val ocrMaxDimension: Int = 720,
    val failureRetryMs: Long = 1_000L,
)

/**
 * 帧打码绘制：区域马赛克 + 半透明遮罩、整屏占位图、OCR 降采样。
 * 全部画在副本上，绝不修改原图（原图由调用方丢弃，
 * 修改原图会让「原帧是否已被污染」变得不可推理）。
 */
object FrameMasker {

    /** 设计系统 accent（Material2 / AppColors）。 */
    private const val ACCENT: Int = 0xFFFF5D73.toInt()
    private const val PLACEHOLDER_BG: Int = 0xFF0F1F1C.toInt()
    private const val OVERLAY: Int = 0x8C0F1F1C.toInt() // 深色半透明

    /**
     * 对 [regions] 逐个打码，返回新图。马赛克（降采样再放大）+ 半透明遮罩
     * 双层：单马赛克在小区域/大字号下仍可能辨认轮廓，
     * 叠遮罩后只剩「这里有一块被屏蔽」的信息。
     */
    fun maskRegions(bitmap: Bitmap, regions: List<MaskRegion>): Bitmap {
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("无法复制帧进行打码")
        if (regions.isEmpty()) return copy
        val canvas = Canvas(copy)
        val overlayPaint = Paint().apply { color = OVERLAY; style = Paint.Style.FILL }
        val borderPaint = Paint().apply {
            color = ACCENT
            style = Paint.Style.STROKE
            alpha = 180
            strokeWidth = maxOf(2f, copy.width * 0.003f)
        }
        val pixelPaint = Paint().apply { isFilterBitmap = false }
        for (region in regions) {
            val dst = region.rect.toPixelRect(copy.width, copy.height)
            if (dst.width() <= 0 || dst.height() <= 0) continue
            // 马赛克：裁出区域 → 缩到约 1/16 → 不插值放大回原尺寸。
            val crop = Bitmap.createBitmap(copy, dst.left, dst.top, dst.width(), dst.height())
            try {
                val smallW = maxOf(1, dst.width() / 16)
                val smallH = maxOf(1, dst.height() / 16)
                val small = Bitmap.createScaledBitmap(crop, smallW, smallH, true)
                try {
                    canvas.drawBitmap(small, null, dst, pixelPaint)
                } finally {
                    if (small !== crop) small.recycle()
                }
            } finally {
                crop.recycle()
            }
            canvas.drawRect(dst, overlayPaint)
            canvas.drawRect(dst, borderPaint)
        }
        return copy
    }

    /**
     * 免费半屏截屏马赛克（第十阶段）：竖着分，左半边强马赛克、右半边原样。
     * 在被截手机源头、敏感内容屏蔽之后调用生成半屏预览；
     * 完整图是否以密文保存由第十一阶段托管管线按保存同意决定。
     * 像素化强度远高于区域打码（缩到约 1/32 再放大 + 深色遮罩），
     * 大字标题也不可读；中线画 accent 分隔线，左半叠小字说明付费解锁完整截屏。
     * 返回新图，不修改原图；调用方回收原图与返回图。
     */
    fun halfScreenMosaic(bitmap: Bitmap): Bitmap {
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("无法复制帧进行半屏马赛克")
        val halfW = copy.width / 2
        if (halfW <= 0) return copy
        val canvas = Canvas(copy)
        val dst = Rect(0, 0, halfW, copy.height)
        val crop = Bitmap.createBitmap(copy, 0, 0, halfW, copy.height)
        try {
            val smallW = maxOf(1, halfW / 32)
            val smallH = maxOf(1, copy.height / 32)
            val small = Bitmap.createScaledBitmap(crop, smallW, smallH, true)
            try {
                canvas.drawBitmap(small, null, dst, Paint().apply { isFilterBitmap = false })
            } finally {
                if (small !== crop) small.recycle()
            }
        } finally {
            crop.recycle()
        }
        // 深色遮罩再压一层，轮廓也看不清
        canvas.drawRect(
            dst,
            Paint().apply { color = 0xB30F1F1C.toInt(); style = Paint.Style.FILL },
        )
        // 中线分隔
        canvas.drawRect(
            halfW.toFloat(), 0f, halfW + maxOf(2f, copy.width * 0.004f), copy.height.toFloat(),
            Paint().apply { color = ACCENT; style = Paint.Style.FILL },
        )
        // 左半说明小字（竖排空间有限，横排两行居中）
        val textPaint = Paint().apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }
        val lines = listOf("免费半屏", "付费解锁完整截屏")
        textPaint.textSize = fitTextSize(
            textPaint, lines.maxByOrNull { it.length } ?: "",
            halfW * 0.88f, minOf(copy.width, copy.height) * 0.045f,
        )
        var y = copy.height / 2f
        for (line in lines) {
            canvas.drawText(line, halfW / 2f, y, textPaint)
            y += textPaint.textSize * 1.45f
        }
        return copy
    }

    /**
     * 整屏占位图：尺寸与原帧一致，深色底 + 通用说明文字。
     * 文案对所有原因一律相同，不区分「在银行应用」还是「OCR 失败」——
     * 占位图本身会传给对方，不能反过来泄露主人正在用什么应用。
     * 具体原因只进本机审计。
     */
    fun wholeFramePlaceholder(width: Int, height: Int): Bitmap {
        val w = maxOf(1, width)
        val h = maxOf(1, height)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(PLACEHOLDER_BG)
        // 顶部 accent 条
        val barPaint = Paint().apply { color = ACCENT; style = Paint.Style.FILL }
        canvas.drawRect(0f, 0f, w.toFloat(), maxOf(4f, h * 0.006f), barPaint)

        val titlePaint = Paint().apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }
        val title = "敏感内容已屏蔽"
        titlePaint.textSize = fitTextSize(titlePaint, title, w * 0.85f, minOf(w, h) * 0.09f)
        val centerY = h / 2f
        canvas.drawText(title, w / 2f, centerY, titlePaint)

        val subPaint = Paint().apply {
            color = 0xFF9DB8B2.toInt()
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }
        val subLines = listOf("为保护验证码、银行等敏感信息", "此画面未传输原文")
        subPaint.textSize = fitTextSize(
            subPaint,
            subLines.maxByOrNull { it.length } ?: "",
            w * 0.85f,
            titlePaint.textSize * 0.42f,
        )
        var y = centerY + titlePaint.textSize * 0.9f
        for (line in subLines) {
            y += subPaint.textSize * 1.35f
            canvas.drawText(line, w / 2f, y, subPaint)
        }
        return bitmap
    }

    /** 把文字大小缩到能放进 [maxWidthPx]，不超过 [preferredPx]。 */
    private fun fitTextSize(paint: Paint, text: String, maxWidthPx: Float, preferredPx: Float): Float {
        var size = maxOf(10f, preferredPx)
        paint.textSize = size
        val measured = paint.measureText(text)
        if (measured > maxWidthPx && measured > 0f) {
            size = maxOf(10f, size * maxWidthPx / measured)
            paint.textSize = size
        }
        return size
    }

    /**
     * OCR 输入降采样：长边超过 [maxDimension] 时返回缩小副本，
     * 否则返回原图本身。返回副本时调用方负责回收；
     * OCR 引擎不得回收或修改输入图。
     */
    fun downscaleForOcr(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (maxDimension <= 0 || longest <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / longest
        val w = maxOf(1, (bitmap.width * scale).toInt())
        val h = maxOf(1, (bitmap.height * scale).toInt())
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private fun MaskRect.toPixelRect(frameWidth: Int, frameHeight: Int): Rect {
        val l = (left * frameWidth).toInt().coerceIn(0, frameWidth - 1)
        val t = (top * frameHeight).toInt().coerceIn(0, frameHeight - 1)
        val r = (right * frameWidth).toInt().coerceIn(l + 1, frameWidth)
        val b = (bottom * frameHeight).toInt().coerceIn(t + 1, frameHeight)
        return Rect(l, t, r, b)
    }
}

/**
 * 默认屏蔽门：敏感应用整屏层 + OCR 区域层 + fail-closed。
 *
 * 策略顺序（每帧）：
 * 1. 设置总开关关 → 原样放行，但记审计（PASSED_DISABLED 路径）。
 *    只有主人能关、关闭已二次确认，门本身不二次质疑设置。
 * 2. 相册存库且主人关了 maskAlbumOnSave → 放行（审计 Pass）。
 * 3. 前台为敏感应用（且 maskSensitiveApps 开）→ 整帧占位图。
 *    本应用自身包名（[ownPackageName]）除外，避免屏蔽自己的界面。
 * 4. OCR 关 → 放行（只剩整屏层，风险已在设置二次确认时明示）。
 * 5. 实时源节流：缓存未过期且前台未变 → 复用上次区域/失败结论。
 * 6. OCR（降采样 + 超时）→ 模式检测 → 无命中放行 / 有命中局部打码。
 * 7. OCR 异常/超时 → failClosed 开则整帧屏蔽（OCR_UNCERTAIN），
 *    关则放行（主人排障模式，审计照记）。
 *
 * 并发：内部 Mutex 串行化 process；实时调用方应单飞（上一帧未返回就丢新帧），
 * 不要排队堆积，否则延迟雪崩。协程取消直接上抛（帧由调用方丢弃），
 * 不把取消误判为 OCR 失败。
 *
 * FLAG_SECURE 说明：银行等应用的 FLAG_SECURE 窗口在 MediaProjection
 * 捕获中由系统直接呈现为空白/黑屏，原文根本进不了帧——这是系统层保护，
 * 本门无需也无法处理；但它只覆盖设了该标志的窗口，
 * 通知栏验证码、未设标志的页面仍靠本门两层兜底。
 */
class DefaultMaskingGate(
    private val settingsStore: MaskingSettingsStore,
    private val ocrEngine: OcrEngine,
    private val sensitiveAppRegistry: SensitiveAppRegistry = SensitiveAppRegistry(),
    private val auditSink: MaskingAuditSink = MaskingAuditSink.NONE,
    private val livePolicy: LiveMaskingPolicy = LiveMaskingPolicy(),
    /** 本应用包名：前台是自己时不整屏（自己的界面含审计/设置，屏蔽会自锁）。 */
    private val ownPackageName: String? = null,
    /** 非实时源 OCR 超时（截屏/录屏/存库宁可等，不可漏）。 */
    private val ocrTimeoutMs: Long = 3_000L,
    /** 实时源 OCR 超时（超时整帧，保帧率下限）。 */
    private val liveOcrTimeoutMs: Long = 1_000L,
    /** 非实时源 OCR 输入长边上限。 */
    private val ocrMaxDimension: Int = 1_920,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : MaskingGate {

    private val mutex = Mutex()

    /** 实时缓存：上次检测结论。regions=null 表示上次 OCR 失败（fail-closed 中）。 */
    private data class LiveCache(
        val foregroundPackage: String?,
        val detectedAtMs: Long,
        val regions: List<MaskRegion>?,
    )

    @Volatile
    private var liveCache: LiveCache? = null

    override suspend fun process(
        bitmap: Bitmap,
        source: MaskSource,
        foregroundPackage: String?,
    ): MaskResult = mutex.withLock {
        val settings = settingsStore.load()

        if (!settings.enabled) {
            audit { it.onPassedWhileDisabled(source) }
            return@withLock MaskResult(bitmap, MaskDecision.Pass, 0)
        }
        if (source == MaskSource.ALBUM_SAVE && !settings.maskAlbumOnSave) {
            audit { it.onMasked(source, MaskDecision.Pass) }
            return@withLock MaskResult(bitmap, MaskDecision.Pass, 0)
        }
        if (settings.maskSensitiveApps &&
            foregroundPackage != null &&
            foregroundPackage != ownPackageName &&
            sensitiveAppRegistry.isSensitive(foregroundPackage)
        ) {
            val decision = MaskDecision.WholeFrame(MaskReason.SENSITIVE_APP)
            audit { it.onMasked(source, decision) }
            return@withLock MaskResult(
                FrameMasker.wholeFramePlaceholder(bitmap.width, bitmap.height),
                decision,
                1,
            )
        }
        if (!settings.ocrEnabled) {
            audit { it.onMasked(source, MaskDecision.Pass) }
            return@withLock MaskResult(bitmap, MaskDecision.Pass, 0)
        }

        // 实时节流：缓存新鲜且前台未变时复用结论，不跑 OCR。
        if (source == MaskSource.SCREEN_LIVE) {
            reuseLiveCache(bitmap, source, foregroundPackage, settings)?.let { return@withLock it }
        }

        val regions = runOcrDetection(bitmap, source)
        if (source == MaskSource.SCREEN_LIVE) {
            liveCache = LiveCache(foregroundPackage, nowMs(), regions)
        }

        when {
            regions == null -> {
                // OCR 失败/超时：fail-closed 整帧，绝不放行原文。
                if (settings.failClosed) {
                    val decision = MaskDecision.WholeFrame(MaskReason.OCR_UNCERTAIN)
                    audit { it.onMasked(source, decision) }
                    MaskResult(
                        FrameMasker.wholeFramePlaceholder(bitmap.width, bitmap.height),
                        decision,
                        1,
                    )
                } else {
                    audit { it.onMasked(source, MaskDecision.Pass) }
                    MaskResult(bitmap, MaskDecision.Pass, 0)
                }
            }

            regions.isEmpty() -> {
                audit { it.onMasked(source, MaskDecision.Pass) }
                MaskResult(bitmap, MaskDecision.Pass, 0)
            }

            else -> {
                val decision = MaskDecision.Regions(regions)
                audit { it.onMasked(source, decision) }
                MaskResult(FrameMasker.maskRegions(bitmap, regions), decision, regions.size)
            }
        }
    }

    /** 实时缓存复用；不可复用返回 null 走正常 OCR。 */
    private fun reuseLiveCache(
        bitmap: Bitmap,
        source: MaskSource,
        foregroundPackage: String?,
        settings: MaskingSettings,
    ): MaskResult? {
        val cache = liveCache ?: return null
        if (cache.foregroundPackage != foregroundPackage) return null
        val ageMs = nowMs() - cache.detectedAtMs
        val regions = cache.regions
        return when {
            regions == null -> {
                // 上次 OCR 失败：重试间隔内直接整帧（或主人关了 failClosed 则放行）。
                if (ageMs >= livePolicy.failureRetryMs) {
                    null
                } else if (settings.failClosed) {
                    val decision = MaskDecision.WholeFrame(MaskReason.OCR_UNCERTAIN)
                    audit { it.onMasked(source, decision) }
                    MaskResult(
                        FrameMasker.wholeFramePlaceholder(bitmap.width, bitmap.height),
                        decision,
                        1,
                    )
                } else {
                    audit { it.onMasked(source, MaskDecision.Pass) }
                    MaskResult(bitmap, MaskDecision.Pass, 0)
                }
            }

            ageMs < minOf(livePolicy.detectionIntervalMs, livePolicy.regionReuseMs) -> {
                if (regions.isEmpty()) {
                    audit { it.onMasked(source, MaskDecision.Pass) }
                    MaskResult(bitmap, MaskDecision.Pass, 0)
                } else {
                    val decision = MaskDecision.Regions(regions)
                    audit { it.onMasked(source, decision) }
                    MaskResult(FrameMasker.maskRegions(bitmap, regions), decision, regions.size)
                }
            }

            else -> null
        }
    }

    /**
     * 跑一次 OCR + 模式检测。成功返回区域列表（可为空）；
     * 失败/超时返回 null（与「识别成功无敏感」严格区分）。
     * OCR 原文只在本函数内短暂存在，不出函数、不进日志。
     */
    private suspend fun runOcrDetection(bitmap: Bitmap, source: MaskSource): List<MaskRegion>? {
        val maxDim = if (source == MaskSource.SCREEN_LIVE) {
            livePolicy.ocrMaxDimension
        } else {
            ocrMaxDimension
        }
        val timeoutMs = if (source == MaskSource.SCREEN_LIVE) liveOcrTimeoutMs else ocrTimeoutMs
        val ocrInput = FrameMasker.downscaleForOcr(bitmap, maxDim)
        try {
            val blocks = withTimeoutOrNull(timeoutMs) {
                ocrEngine.recognize(ocrInput)
            } ?: return null
            return CodePatternDetector.detect(blocks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // OcrUnavailableException 与引擎的任何意外异常同等对待：不确定即 fail-closed。
            return null
        } finally {
            if (ocrInput !== bitmap) ocrInput.recycle()
        }
    }

    /** 审计兜底：审计实现抛异常不能影响屏蔽结论，更不能导致放行原帧。 */
    private inline fun audit(block: (MaskingAuditSink) -> Unit) {
        runCatching { block(auditSink) }
    }
}
