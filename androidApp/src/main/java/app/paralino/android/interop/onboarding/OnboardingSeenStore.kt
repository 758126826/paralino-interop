package app.paralino.android.interop.onboarding

import android.content.Context

/**
 * My Love 功能说明「看过」标记（第二十五阶段）。
 *
 * 只在本机 SharedPreferences 存一个布尔值，不创建账号、不向
 * 服务器发送/上传任何信息。首次打开（未看过）时主门控先展示
 * 说明页，可跳过；看完或跳过后写入标记，之后不再自动展示，
 * 只能从主壳「功能说明」或设置/关于里手动重看。游客与登录
 * 用户共用同一标记：谁先看过，之后都不再自动弹出。
 */
class OnboardingSeenStore(context: Context) {

    private val prefs =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 是否已经看过（或跳过）My Love 功能说明。 */
    fun hasSeen(): Boolean = prefs.getBoolean(KEY_HAS_SEEN, false)

    /** 标记已看过：说明页看完最后一页或点「跳过」时调用。 */
    fun markSeen() {
        prefs.edit().putBoolean(KEY_HAS_SEEN, true).apply()
    }

    private companion object {
        const val PREFS_NAME = "interop_onboarding"
        const val KEY_HAS_SEEN = "my_love_onboarding_seen"
    }
}
