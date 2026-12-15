package app.paralino.android.interop.notification

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 出圈警报铃设置与播放（成员围栏 / 本机围栏离开时响铃）：
 * - 开关默认开、音量 0-100 默认 80，本机 prefs 立刻生效，
 *   设置入口在通知设置页（FeatureParityScreen 通知设置区）；
 * - 播放用系统闹钟铃声（[RingtoneManager.TYPE_ALARM]，取不到时
 *   退回通知铃声）+ [AudioAttributes.USAGE_ALARM]，走闹钟音量
 *   通道，音量按设置百分比缩放（[Ringtone.setVolume]）；
 * - 循环播放、最长 30 秒自动停，[stop] 可提前停（试听按钮 /
 *   关开关时）；重复触发（多条出圈事件）只重启计时，不叠多份铃声。
 *
 * 口径：[ring] 是正式警报，开关关时不响（只弹通知由
 * BorrowedNotifier 负责）；[preview] 是用户在设置页主动点
 * 「试听」，开关关时也响，方便先调音量再决定开不开。
 * 进程被杀 / 应用不在前台进程时铃声不会响（无前台服务托底），
 * 通知渠道的 alarm 声音是那时的兜底，见 BorrowedNotifier。
 */
object FenceAlarmPrefs {

    private const val PREFS_NAME = "interop_fence_alarm"
    private const val KEY_ENABLED = "fence_alarm_enabled_v1"
    private const val KEY_VOLUME_PERCENT = "fence_alarm_volume_percent_v1"

    const val DEFAULT_VOLUME_PERCENT = 80

    /** 铃声最长播放时长：到点自动停，不无限响。 */
    const val AUTO_STOP_MS = 30_000L

    private val _playing = MutableStateFlow(false)

    /** 当前是否正在响铃（设置页试听/停止按钮据此切换文案）。 */
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var ringtone: Ringtone? = null

    /** 播放代次：旧的自动停回调不得停掉后来新触发的铃声。 */
    private var playGeneration = 0

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 出圈警报铃开关，默认开。 */
    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        // 关开关时正在响的铃声立即停，不留尾巴。
        if (!enabled) stop()
    }

    /** 警报音量百分比 0-100，默认 [DEFAULT_VOLUME_PERCENT]。 */
    fun volumePercent(context: Context): Int =
        prefs(context).getInt(KEY_VOLUME_PERCENT, DEFAULT_VOLUME_PERCENT)
            .coerceIn(0, 100)

    fun setVolumePercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        prefs(context).edit().putInt(KEY_VOLUME_PERCENT, clamped).apply()
        // 正在响（试听/正式警报）时拖滑杆立刻听见音量变化。
        synchronized(this) {
            ringtone?.volume = clamped / 100f
        }
    }

    /**
     * 正式出圈警报：开关开才响，返回是否真的开始播放。
     * 开关关返回 false，调用方只弹通知不响铃。
     */
    fun ring(context: Context): Boolean {
        if (!isEnabled(context)) return false
        return play(context)
    }

    /** 设置页试听：用户主动点按，开关关也响（调音量用）。 */
    fun preview(context: Context): Boolean = play(context)

    /** 立即停止铃声（没在响时无操作）。 */
    @Synchronized
    fun stop() {
        playGeneration += 1
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { ringtone?.stop() }
        ringtone = null
        _playing.value = false
    }

    @Synchronized
    private fun play(context: Context): Boolean {
        val appContext = context.applicationContext
        // 先停旧的：多条出圈事件 / 重复试听不叠铃声，只重启计时。
        playGeneration += 1
        val generation = playGeneration
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { ringtone?.stop() }
        ringtone = null
        _playing.value = false

        val uri: Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return false
        val next = runCatching {
            RingtoneManager.getRingtone(appContext, uri)
        }.getOrNull() ?: return false
        next.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        next.isLooping = true
        next.volume = volumePercent(appContext) / 100f
        val started = runCatching { next.play() }.isSuccess
        if (!started) return false
        ringtone = next
        _playing.value = true
        mainHandler.postDelayed(
            {
                synchronized(this@FenceAlarmPrefs) {
                    // 代次变了说明已有新播放/已手动停，旧回调不插手。
                    if (playGeneration == generation) stop()
                }
            },
            AUTO_STOP_MS,
        )
        return true
    }
}
