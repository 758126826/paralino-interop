package app.paralino.android.interop.presence

import android.content.Context

/**
 * 性别本机存储（第三十阶段 A，presence 核心）。
 *
 * 只在本机 SharedPreferences 存一个 wire 字符串，不创建账号、
 * 不向服务器发送或上传任何信息；是否同步给对方由上层决定。
 * 从未设置过时 [load] 返回 [Gender.UNSPECIFIED]（不设置）。
 */
class GenderStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 读取已保存的性别；未设置或存了未知值时返回不设置。 */
    fun load(): Gender = Gender.fromWire(prefs.getString(KEY_GENDER, null))

    /** 保存性别（异步落盘）；保存不设置即回到默认状态。 */
    fun save(g: Gender) {
        prefs.edit().putString(KEY_GENDER, g.wire).apply()
    }

    companion object {
        const val PREFS_NAME = "mylove_presence"
        const val KEY_GENDER = "gender"
    }
}
