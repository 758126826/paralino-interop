package app.paralino.android.interop.crash

import app.paralino.android.utils.L10n

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 崩溃日志落盘 + 界面可看（摄像头/实时屏幕/麦克风闪退排查）。
 *
 * 三路证据，缺一不可：
 * 1. Java/Kotlin 未捕获异常：[install] 装全局 handler，写堆栈到
 *    filesDir/interop-crash.log 后转交原 handler（Sentry/系统），
 *    不吞异常、不假装没崩。
 * 2. Native 崩溃（SIGSEGV 等，Java handler 根本跑不到）：下次启动
 *    读系统 ApplicationExitInfo（API 30+）的历史退出记录，
 *    REASON_CRASH_NATIVE / REASON_CRASH / REASON_ANR 的原因、
 *    信号、描述、系统 trace 一并落盘。旧实现完全没有这条路，
 *    native 闪退后无任何证据，只能猜。
 * 3. 阶段面包屑：进 WebRTC 工厂/EGL/ADM/摄像头 startCapture/
 *    麦克风开轨/屏幕建 VirtualDisplay 等 native 危险点之前同步
 *    落盘「开始：X」，成功后落「完成：X」。进程被 native 崩溃
 *    带走时，最后一条只有开始没有完成的阶段就是崩溃点。
 *
 * 界面：InteropSessionHost 启动时若有未确认崩溃自动弹窗，
 * 另有常驻「崩溃日志」小按钮随时查看/复制/清除。
 * 日志只存本机私有目录，不上传、不含画面/声音/账号内容。
 */
object CrashLog {

    private const val LOG_FILE = "interop-crash.log"
    private const val UNACKED_FILE = "interop-crash-unacked.txt"
    private const val PREFS = "interop_crash_log"
    private const val KEY_LAST_EXIT_SEEN = "last_exit_seen_ms"
    private const val MAX_LOG_BYTES = 256 * 1024
    private const val KEEP_TAIL_BYTES = 128 * 1024
    private const val MAX_TRACE_BYTES = 16 * 1024
    private const val MAX_READ_CHARS = 24_000

    private val installed = AtomicBoolean(false)
    private val lock = Any()

    @Volatile
    private var appContext: Context? = null

    /**
     * 进程启动尽早调用（AppClass.init 第一行，Sentry 之前，
     * 让 Sentry 的 handler 包住本 handler 并最终转交系统）。
     * 幂等：互通管理器启动时再调一次兜底也无副作用。
     */
    fun install(context: Context) {
        appContext = context.applicationContext
        if (!installed.compareAndSet(false, true)) return
        runCatching {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    val text = buildString {
                        appendLine(L10n.t("==== 应用崩溃（Java 异常）===="))
                        appendLine(L10n.tp(L10n.t("时间："), (formatTime(System.currentTimeMillis()))))
                        appendLine(L10n.tp(L10n.t("线程："), (thread.name)))
                        appendLine(deviceLine())
                        appendLine(L10n.tp(L10n.t("异常："), (error.javaClass.name), "：", (error.message)))
                        appendLine(stackTraceText(error))
                        appendLine(L10n.t("崩溃前最后阶段见下方日志尾部（只有「开始」没有「完成」的阶段即崩溃点）"))
                    }
                    appendText(text)
                    writeUnacked(text)
                }
                // 不吞异常：转交原 handler（Sentry 记录 + 系统杀进程）。
                if (previous != null) {
                    previous.uncaughtException(thread, error)
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
        }
        // native 崩溃证据：读系统历史退出记录（上次进程的死因）。
        runCatching { collectPreviousExitInfo(context.applicationContext) }
        breadcrumb(L10n.t("应用启动"))
    }

    /** 进 native 危险点之前同步落盘；进程被带走时这条就是定位证据。 */
    fun breadcrumb(stage: String) {
        appendText(L10n.tp((formatTime(System.currentTimeMillis())), L10n.t(" [阶段] 开始："), (stage)))
    }

    /** 危险点成功走完后落盘，与 [breadcrumb] 配对。 */
    fun stageDone(stage: String) {
        appendText(L10n.tp((formatTime(System.currentTimeMillis())), L10n.t(" [阶段] 完成："), (stage)))
    }

    /** 一般记录（降级、失败原因等），同样落盘供界面查看。 */
    fun note(text: String) {
        appendText(L10n.tp((formatTime(System.currentTimeMillis())), L10n.t(" [记录] "), (text)))
    }

    /** 有未确认的崩溃时返回其摘要文本，界面据此自动弹窗；无则 null。 */
    fun pendingCrashText(context: Context): String? {
        val file = File(context.applicationContext.filesDir, UNACKED_FILE)
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull()?.trim()
        return text?.takeIf { it.isNotEmpty() }
    }

    /** 用户点「知道了」：只清未确认标记，日志本体保留可回看。 */
    fun acknowledge(context: Context) {
        runCatching {
            File(context.applicationContext.filesDir, UNACKED_FILE).delete()
        }
    }

    /** 界面查看：返回日志尾部（最新在后），无日志时明示。 */
    fun readLog(context: Context): String {
        val file = File(context.applicationContext.filesDir, LOG_FILE)
        if (!file.exists() || file.length() == 0L) {
            return L10n.t("暂无崩溃日志。\n摄像头/屏幕/麦克风再闪退后，重新打开应用会自动弹出崩溃记录，") +
                L10n.t("也可点「崩溃日志」查看崩溃前最后走到的阶段。")
        }
        val text = runCatching { file.readText() }.getOrNull()
            ?: return L10n.t("崩溃日志读取失败（文件可能已损坏），可清除后重新记录。")
        return if (text.length > MAX_READ_CHARS) {
            L10n.t("（只显示最近部分）\n") + text.takeLast(MAX_READ_CHARS)
        } else {
            text
        }
    }

    /** 清除日志与未确认标记；系统退出记录的已读水位保留，不重复报旧崩溃。 */
    fun clear(context: Context) {
        synchronized(lock) {
            runCatching {
                File(context.applicationContext.filesDir, LOG_FILE).delete()
            }
            runCatching {
                File(context.applicationContext.filesDir, UNACKED_FILE).delete()
            }
        }
    }

    // ---------------------------------------------------------------- 内部

    private fun collectPreviousExitInfo(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val manager = context.getSystemService(ActivityManager::class.java)
            ?: return
        val exits = runCatching {
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
        }.getOrNull().orEmpty()
        if (exits.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastSeen = prefs.getLong(KEY_LAST_EXIT_SEEN, 0L)
        val newestTimestamp = exits.maxOf { it.timestamp }
        val crash = exits
            .filter { it.timestamp > lastSeen }
            .firstOrNull { info ->
                info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    info.reason == ApplicationExitInfo.REASON_CRASH ||
                    info.reason == ApplicationExitInfo.REASON_ANR
            }
        // 水位推进到本次见到的最新退出，避免同一崩溃每次启动重复弹窗。
        prefs.edit().putLong(KEY_LAST_EXIT_SEEN, newestTimestamp).apply()
        if (crash == null) return
        val trace = runCatching {
            crash.traceInputStream?.use { input ->
                val buffer = ByteArray(MAX_TRACE_BYTES)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                String(buffer, 0, total, Charsets.UTF_8).trim()
            }
        }.getOrNull()
        val lastStages = lastStageLines(context)
        val text = buildString {
            appendLine(L10n.t("==== 上次闪退记录（系统退出记录）===="))
            appendLine(L10n.tp(L10n.t("崩溃时间："), (formatTime(crash.timestamp))))
            appendLine(L10n.tp(L10n.t("类型："), (reasonText(crash.reason))))
            appendLine(L10n.tp(L10n.t("进程："), (crash.processName)))
            appendLine(deviceLine())
            crash.description?.takeIf { it.isNotBlank() }?.let {
                appendLine(L10n.tp(L10n.t("系统描述："), (it)))
            }
            if (crash.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                appendLine(L10n.tp(L10n.t("信号状态码："), (crash.status), L10n.t("（如 11=SIGSEGV 段错误、6=SIGABRT）")))
            }
            if (lastStages.isNotEmpty()) {
                appendLine(L10n.t("崩溃前最后阶段（只有「开始」没有「完成」的就是崩溃点）："))
                lastStages.forEach { appendLine("  $it") }
            }
            if (!trace.isNullOrBlank()) {
                appendLine(L10n.t("---- 系统 trace（节选）----"))
                appendLine(trace)
            }
            appendLine(L10n.t("完整记录在「崩溃日志」里，可复制发给排查的人。"))
        }
        appendText(text)
        writeUnacked(text)
    }

    private fun lastStageLines(context: Context): List<String> {
        val file = File(context.applicationContext.filesDir, LOG_FILE)
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return text.lineSequence()
            .filter { it.contains("[阶段]") }
            .toList()
            .takeLast(6)
    }

    private fun appendText(text: String) {
        val context = appContext ?: return
        synchronized(lock) {
            runCatching {
                val file = File(context.filesDir, LOG_FILE)
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val bytes = file.readBytes()
                    val tail = bytes.copyOfRange(
                        (bytes.size - KEEP_TAIL_BYTES).coerceAtLeast(0),
                        bytes.size,
                    )
                    file.writeBytes(tail)
                }
                FileOutputStream(file, true).use { out ->
                    out.write((text.trimEnd() + "\n").toByteArray(Charsets.UTF_8))
                    out.flush()
                    // 同步落盘：native 崩溃带走进程时，缓冲里的面包屑不能丢。
                    runCatching { out.fd.sync() }
                }
            }
        }
    }

    private fun writeUnacked(text: String) {
        val context = appContext ?: return
        synchronized(lock) {
            runCatching {
                val file = File(context.filesDir, UNACKED_FILE)
                FileOutputStream(file, false).use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                    runCatching { out.fd.sync() }
                }
            }
        }
    }

    private fun reasonText(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH_NATIVE ->
            L10n.t("Native 崩溃（底层库段错误等，Java 层抓不到）")
        ApplicationExitInfo.REASON_CRASH -> L10n.t("Java 崩溃（未捕获异常）")
        ApplicationExitInfo.REASON_ANR -> L10n.t("应用无响应（ANR）被系统杀掉")
        else -> L10n.tp(L10n.t("退出原因码 "), (reason))
    }

    private fun deviceLine(): String =
        L10n.tp(L10n.t("设备："), (Build.MANUFACTURER), " ", (Build.MODEL), "，Android ", (Build.VERSION.RELEASE)) +
            L10n.tp("（API ", (Build.VERSION.SDK_INT), L10n.t("），进程："), (Application.getProcessName()))

    private fun stackTraceText(error: Throwable): String {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        return writer.toString().trim()
    }

    private fun formatTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(ms))
}
