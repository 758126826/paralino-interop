package app.paralino.android.interop.account

import android.content.Context

/**
 * 游客模式本地标记（第二十二阶段）。
 *
 * 只在本机 SharedPreferences 存一个布尔值：游客进入不创建账号、
 * 不生成任何标识、不向服务器发送/上传任何信息。游客可浏览地图与
 * 功能介绍；绑定 / 邀请 / 付费 / 互通请求一律需先注册或登录。
 * 注册/登录成功后上层调用 [clear] 清除标记，退出游客模式同样清除。
 */
class GuestModeStore(context: Context) {

    private val prefs =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 当前是否为游客模式（本机标记，无会话时门控据此进主界面游客版）。 */
    fun isGuest(): Boolean = prefs.getBoolean(KEY_IS_GUEST, false)

    /** 设为游客模式：只写本机标记，不发任何网络请求。 */
    fun setGuest() {
        prefs.edit().putBoolean(KEY_IS_GUEST, true).apply()
    }

    /** 清除游客标记（注册/登录成功、退出游客模式、退出登录时调用）。 */
    fun clear() {
        prefs.edit().remove(KEY_IS_GUEST).apply()
    }

    private companion object {
        const val PREFS_NAME = "interop_guest_mode"
        const val KEY_IS_GUEST = "is_guest"
    }
}
