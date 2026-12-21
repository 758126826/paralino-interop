package app.paralino.android.interop.ui.social

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import app.paralino.android.utils.L10n
import java.util.Locale

/**
 * 本地语音转文字（听写）：用手机系统语音识别，优先离线
 * （EXTRA_PREFER_OFFLINE；Android 12+ 有端侧识别器时直接用
 * 端侧，声音不出手机）。手机没装离线语音包/无识别服务时
 * 明示不可用，不假装转出来了。
 *
 * 边界：系统识别器只能听麦克风实时说话，不能转录已收到的
 * 语音文件；语音消息的「转文字」仍明示听原声，听写入口在
 * 输入栏（说的话直接变文字进输入框，可改再发）。
 */
class SpeechDictation(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    var listening: Boolean = false
        private set

    fun start() {
        if (listening) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError(
                L10n.t("这台手机没有可用的语音识别服务，转不了文字。") +
                    L10n.t("可在系统设置里安装离线语音包后重试，或直接打字。"),
            )
            return
        }
        val created = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        }.getOrNull()
        if (created == null) {
            onError(L10n.t("语音识别启动失败，请稍后重试或直接打字。"))
            return
        }
        recognizer = created
        created.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
                onListeningChanged(true)
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                stopInternal()
                onError(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            L10n.t("没听清，请靠近手机再说一遍。")
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            L10n.t("没有麦克风权限，转不了文字。可在系统设置里打开。")
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            L10n.t("这台手机的语音识别需要联网且现在连不上；") +
                                L10n.t("装离线语音包后可离线转文字。")
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                            L10n.t("手机没装中文离线语音包，转不了文字。") +
                                L10n.t("可在系统设置里下载后重试。")
                        else -> L10n.t("语音转文字失败，请重试或直接打字。")
                    },
                )
            }

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                stopInternal()
                if (text.isNotBlank()) {
                    onFinal(text)
                } else {
                    onError(L10n.t("没听清，请靠近手机再说一遍。"))
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) onPartial(text)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.CHINA.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // 优先离线：有离线包时声音不出手机；没有时系统可能
            // 走在线识别，界面文案已明示这一口径。
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { created.startListening(intent) }
            .onFailure {
                stopInternal()
                onError(L10n.t("语音识别启动失败，请稍后重试或直接打字。"))
            }
    }

    fun stop() {
        runCatching { recognizer?.stopListening() }
        stopInternal()
    }

    fun destroy() {
        runCatching { recognizer?.destroy() }
        recognizer = null
        if (listening) {
            listening = false
            onListeningChanged(false)
        }
    }

    private fun stopInternal() {
        runCatching { recognizer?.destroy() }
        recognizer = null
        if (listening) {
            listening = false
            onListeningChanged(false)
        }
    }
}
