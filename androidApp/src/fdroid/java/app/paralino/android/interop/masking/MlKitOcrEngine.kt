package app.paralino.android.interop.masking

import android.graphics.Bitmap
import app.paralino.android.utils.L10n
import java.io.Closeable

/**
 * F-Droid 免费版 OCR 占位（与收费版 MlKitOcrEngine 同名同包，flavor 二选一）。
 *
 * ML Kit 是 Google 闭源 SDK，F-Droid 主仓不收，故免费版不打包、不引入。
 * 本类恒抛 [OcrUnavailableException]，绝不返回空列表假装「无敏感内容」：
 * DefaultMaskingGate 收到失败后按 fail-closed 整帧屏蔽——敏感应用
 * （银行/短信/支付等）本来就整屏，非敏感画面在免费版也整屏，
 * 原文不传输、不保存。代价明示：免费版实时屏幕/截屏基本只能看到
 * 「敏感内容已屏蔽」占位图，这是功能精简，不是故障；位置、SOS、
 * 群组、相册、摄像头、麦克风等其余功能不受影响。
 * 屏蔽设置卡在免费版有同样明示文案（MaskingSettingsCard）。
 */
class MlKitOcrEngine : OcrEngine, Closeable {

    override suspend fun recognize(bitmap: Bitmap): List<OcrTextBlock> {
        throw OcrUnavailableException(
            L10n.t("免费版无 OCR 文字识别，为防敏感内容泄露整屏屏蔽，未发送原文"),
        )
    }

    override fun close() = Unit
}
