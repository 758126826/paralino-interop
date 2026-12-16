package app.paralino.android.interop.masking

import app.paralino.android.utils.L10n

import android.graphics.Bitmap

/**
 * OCR 引擎不可用/识别失败。DefaultMaskingGate 捕获后按 failClosed 策略处理
 * （默认整帧打码），绝不因为 OCR 挂了就放行原文。
 * 异常信息只写失败类别，不写画面内容。
 */
class OcrUnavailableException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * OCR 引擎接口：输入一帧，输出文本块（文字 + 归一化位置）。
 *
 * 契约：
 * - 识别在被看手机本地完成，画面与识别文本不出手机、不落盘、不进日志。
 * - 失败（模型未就绪、引擎异常、超时由调用方控制）抛 [OcrUnavailableException]，
 *   不得返回空列表冒充「无敏感内容」——空列表只表示「识别成功且无文字」。
 * - 返回的矩形必须归一化 0..1（用 [MaskRect.fromPixels] 换算）；
 *   敏感文本块若拿不到有效矩形，应抛异常走 fail-closed，
 *   而不是丢弃该块假装没看见。
 */
interface OcrEngine {
    suspend fun recognize(bitmap: Bitmap): List<OcrTextBlock>
}

/**
 * 不可用实现：恒抛 [OcrUnavailableException]。
 * 用途：OCR 依赖未接入前的占位、单元测试、以及主人关闭 OCR 时的注入。
 * 配合 failClosed=true，效果是「非敏感应用画面也整帧屏蔽」——
 * 这是安全的退化，但接入真实 OCR 前不要把屏蔽功能宣称为可用。
 */
class UnavailableOcrEngine(
    private val reason: String = L10n.t("OCR 引擎未接入"),
) : OcrEngine {
    override suspend fun recognize(bitmap: Bitmap): List<OcrTextBlock> {
        throw OcrUnavailableException(reason)
    }
}

/**
 * ML Kit 占位实现：本阶段不引入依赖，调用即抛异常并说明接入方式。
 * 真实接入时以 ML Kit 实现替换本类，接口不变。
 *
 * 依赖选型（接入时执行，本组不改 build 文件）：
 * ```kotlin
 * // androidApp/build.gradle.kts
 * implementation("com.google.mlkit:text-recognition:16.0.1")            // 拉丁文模型
 * implementation("com.google.mlkit:text-recognition-chinese:16.0.1")    // 中文模型（含拉丁/数字）
 * ```
 * 验证码场景以数字+中文关键词为主，中文模型是必需的；
 * 只引拉丁模型会漏识「验证码」语境，退化为独立 6 位规则。
 *
 * 两种模型分发方式的取舍（direct 去谷歌版必须注意）：
 * - Play 服务动态下载（默认，`com.google.android.gms:play-services-mlkit-text-recognition`）：
 *   APK 体积小，但依赖 Google Play 服务——国内无 GMS 设备、direct 版
 *   都无法下载模型，OCR 恒不可用 → fail-closed 整帧屏蔽，功能等于半残。
 * - 捆绑模型（上面 `com.google.mlkit:*` 独立 SDK）：模型打进 APK，
 *   无 GMS 依赖、离线可用；代价是体积增加（中文模型约数 MB 至十余 MB，
 *   以接入时实测为准）且模型更新随应用发版。
 *   Paralino 有 direct 分发渠道，推荐捆绑方式，保证所有渠道行为一致。
 *
 * 替代方案评估（接入时若 ML Kit 体积/授权不合意再比选）：
 * - Tesseract（tess-two / Tesseract4Android）：开源、无 GMS 依赖；
 *   中文+数字混合识别率与速度弱于 ML Kit，模型文件（chi_sim+eng）
 *   同样占体积，调参成本高。
 * - PaddleOCR（Paddle Lite 移动端）：中文识别强、开源；
 *   集成复杂度最高（native 库、模型转换、ABI 体积），
 *   且需评估其在低端机上的帧率是否满足实时共享节流策略。
 * - 系统能力：Android 无公开的通用 OCR 系统 API 可依赖
 *   （无障碍节点树不是 OCR，且本项目禁止用无障碍推断画面内容）。
 *
 * ML Kit 实现要点（接入时）：
 * - TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
 * - InputImage.fromBitmap(bitmap, 0)；process() 的 Task 用
 *   kotlinx-coroutines-play-services 的 await() 转协程，
 *   或 suspendCancellableCoroutine 桥接，避免再引依赖二选一。
 * - 结果按 textBlocks → lines 输出 OcrTextBlock（行级粒度优于块级：
 *   整块打码时少盖无关行）；矩形用 boundingBox 经 MaskRect.fromPixels 换算，
 *   boundingBox 为 null 的行若含数字/关键词，抛 OcrUnavailableException。
 * - 识别在后台线程执行；帧率节流与降采样由 DefaultMaskingGate 的
 *   LiveMaskingPolicy 控制，引擎本身不做缓存。
 */
class MlKitOcrEnginePlaceholder : OcrEngine {
    override suspend fun recognize(bitmap: Bitmap): List<OcrTextBlock> {
        throw OcrUnavailableException(
            L10n.t("ML Kit OCR 尚未接入（待引入 com.google.mlkit:text-recognition-chinese 捆绑模型），") +
                L10n.t("按 fail-closed 整帧屏蔽"),
        )
    }
}
