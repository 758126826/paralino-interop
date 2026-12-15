package app.paralino.android.interop.borrowed

import android.content.Context

/**
 * SOS 已读/已处理标记（第三十五阶段，接收方本机状态）。
 *
 * 独立一份 SharedPreferences，不动 BorrowedStore 的既有结构：
 * - 已读：点开 SOS 详情即记，主页卡片「未读」徽标据此消失；
 *   服务器回执在拉取时已回（信箱口径），这里只是本机展示状态。
 * - 已处理（dismissed）：用户在详情里点「已处理，不再显示」后
 *   主页不再挂这条卡；事件本体仍在「家人动态」里可查。
 * 按 SOS 事件 id 记（同一条 SOS 发到多个群组只算一条），
 * 集合封顶防无限增长，只存 id 不存位置。
 */
class SosAlertStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readIds(): Set<String> =
        prefs.getStringSet(KEY_READ, emptySet())?.toSet() ?: emptySet()

    fun dismissedIds(): Set<String> =
        prefs.getStringSet(KEY_DISMISSED, emptySet())?.toSet() ?: emptySet()

    fun isRead(sosId: String): Boolean = sosId in readIds()

    fun isDismissed(sosId: String): Boolean = sosId in dismissedIds()

    @Synchronized
    fun markRead(sosId: String) {
        if (sosId.isBlank()) return
        val next = (readIds() + sosId).takeLastSet(MAX_IDS)
        prefs.edit().putStringSet(KEY_READ, next).apply()
    }

    /** 已处理同时算已读。 */
    @Synchronized
    fun markDismissed(sosId: String) {
        if (sosId.isBlank()) return
        val next = (dismissedIds() + sosId).takeLastSet(MAX_IDS)
        prefs.edit().putStringSet(KEY_DISMISSED, next).apply()
        markRead(sosId)
    }

    private fun Set<String>.takeLastSet(max: Int): Set<String> =
        if (size <= max) this else drop(size - max).toSet()

    private companion object {
        const val PREFS_NAME = "interop_sos_alerts"
        const val KEY_READ = "sos_read_ids_v1"
        const val KEY_DISMISSED = "sos_dismissed_ids_v1"
        const val MAX_IDS = 500
    }
}
