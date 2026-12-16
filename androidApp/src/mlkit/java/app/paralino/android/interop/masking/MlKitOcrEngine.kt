package app.paralino.android.interop.masking

import app.paralino.android.utils.L10n

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.Closeable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * ML Kit 文字识别真实实现骨架（第八阶段 C 组，未编译、未真机验证）。
 *
 * 依赖：`com.google.mlkit:text-recognition-chinese:16.0.1`（捆绑模型，
 * 已加到 gradle/libs.versions.toml + androidApp/build.gradle.kts）。
 * - 捆绑版模型打进 APK（约数 MB/ABI），离线可用、不依赖 Google Play 服务，
 *   direct 去谷歌版与 playStore 版行为一致；不要换成
 *   `com.google.android.gms:play-services-mlkit-*` 动态下载版，
 *   无 GMS 设备上模型下不来 → OCR 恒不可用 → 整帧屏蔽，功能半残。
 * - 中文模型同时识别拉丁字母与数字，验证码场景够用，不再叠加拉丁模型省体积。
 * - 识别全在本机：画面与识别文本不出手机、不落盘、不进日志/审计。
 *
 * fail-closed 契约（与 OcrEngine 一致，不得弱化）：
 * - 引擎异常/模型未就绪 → 抛 [OcrUnavailableException]，绝不返回空列表
 *   冒充「无敏感内容」；空列表只表示识别成功且无文字。
 * - 敏感行（数字/验证码关键词）拿不到有效矩形 → 抛异常整帧屏蔽，
 *   不丢弃该行假装没看见。
 * - 超时由调用方（DefaultMaskingGate）控制；本类不做缓存、不做节流。
 */
class MlKitOcrEngine : OcrEngine, Closeable {

    private val recognizer = TextRecognition.getClient(
        ChineseTextRecognizerOptions.Builder().build(),
    )

    @Volatile
    private var closed = false

    override suspend fun recognize(bitmap: Bitmap): List<OcrTextBlock> {
        if (closed) {
            throw OcrUnavailableException(L10n.t("OCR 引擎已关闭"))
        }
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw OcrUnavailableException(L10n.t("OCR 输入帧无效"))
        }
        val image = try {
            InputImage.fromBitmap(bitmap, 0)
        } catch (e: Exception) {
            throw OcrUnavailableException(L10n.t("OCR 输入构造失败"), e)
        }
        val result = suspendCancellableCoroutine { continuation ->
            recognizer.process(image)
                .addOnSuccessListener { text ->
                    if (continuation.isActive) continuation.resume(text)
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            OcrUnavailableException(L10n.t("ML Kit 识别失败"), error),
                        )
                    }
                }
            // ML Kit Task 不可取消：协程取消时只丢弃结果，不中断 native 识别；
            // 调用方超时后按 fail-closed 处理，迟到结果不会被使用。
        }
        val blocks = mutableListOf<OcrTextBlock>()
        for (block in result.textBlocks) {
            // 行级粒度：整块打码会盖掉无关行，行级更准（见 OcrEngine 注释）。
            for (line in block.lines) {
                val text = line.text
                if (text.isBlank()) continue
                val box = line.boundingBox
                val rect = box?.let {
                    MaskRect.fromPixels(
                        leftPx = it.left,
                        topPx = it.top,
                        rightPx = it.right,
                        bottomPx = it.bottom,
                        frameWidthPx = bitmap.width,
                        frameHeightPx = bitmap.height,
                    )
                }
                if (rect == null) {
                    if (looksSensitive(text)) {
                        throw OcrUnavailableException(
                            L10n.t("敏感文本无有效位置，按 fail-closed 整帧屏蔽"),
                        )
                    }
                    continue
                }
                blocks += OcrTextBlock(text = text, rect = rect)
            }
        }
        return blocks
    }

    override fun close() {
        // 幂等：重复 close ML Kit native 识别器可崩，只关一次。
        synchronized(this) {
            if (closed) return
            closed = true
        }
        runCatching { recognizer.close() }
    }

    private fun looksSensitive(text: String): Boolean {
        if (text.any { it.isDigit() }) return true
        val lower = text.lowercase()
        return SENSITIVE_KEYWORDS.any { keyword -> lower.contains(keyword) }
    }

    private companion object {
        val SENSITIVE_KEYWORDS = listOf(
            L10n.t("验证码"), L10n.t("校验码"), L10n.t("动态码"), L10n.t("动态密码"), L10n.t("一次性密码"),
            L10n.t("银行卡"), L10n.t("身份证"), L10n.t("密码"), L10n.t("手机号"), L10n.t("电话"), L10n.t("余额"), L10n.t("存款"), L10n.t("卡号"), L10n.t("账号"),
            "otp", "verification", "passcode", "password",
        )
    }
}
