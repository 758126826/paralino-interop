package app.paralino.android.interop.onboarding

import android.content.Context

/**
 * My Love 功能说明「看过」标记（第二十五阶段）。
 *
 * 只在本机 SharedPreferences 存已看版本，不创建账号、不向
 * 服务器发送/上传任何信息。法律告知同意后，当前详细引导版
 * 本未看过时主门控展示一次，可跳过；看完或跳过后写入版本，
 * 之后不再自动展示，只能从设置里手动重看。游客与登录用户
 * 共用同一标记。旧版 6 页概览标记不算看过本详细版。
 */
class OnboardingSeenStore(context: Context) {

    private val prefs =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 是否已经看过（或跳过）当前详细操作引导。 */
    fun hasSeen(): Boolean =
        prefs.getInt(KEY_SEEN_VERSION, 0) >= CURRENT_VERSION

    /** 标记已看当前版：看完最后一页或点「跳过」时调用。 */
    fun markSeen() {
        prefs.edit()
            .putInt(KEY_SEEN_VERSION, CURRENT_VERSION)
            .putBoolean(KEY_HAS_SEEN, true)
            .commit()
    }

    private companion object {
        const val PREFS_NAME = "interop_onboarding"
        const val KEY_HAS_SEEN = "my_love_onboarding_seen"
        const val KEY_SEEN_VERSION = "my_love_onboarding_seen_version"
        const val CURRENT_VERSION = 2
    }
}
