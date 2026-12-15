package app.paralino.android.interop.borrowed

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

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
 *
 * 跨版本更新不丢（定版口径）：确认消除后绝不再重复提醒。
 * - 存储名与旧键名冻结，升级直接继承旧版本记录；
 * - 写入一律同步落盘（commit 而非 apply）：apply 的异步写
 *   在点完「已处理」立刻更新版本/进程被杀时可能没落盘，
 *   升级后红卡与通知就会复活；
 * - 有序清单（JSON 数组，旧→新）与旧 StringSet 双写：
 *   StringSet 无序，封顶裁剪会随机丢记录（可能正好丢掉
 *   刚确认的那条）；有序清单只淘汰最旧的。读取取两者
 *   并集，旧版本/降级版本写的记录升级后照样认。
 */
class SosAlertStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun readIds(): Set<String> =
        readOrdered(KEY_READ, KEY_READ_ORDERED).toSet()

    fun dismissedIds(): Set<String> =
        readOrdered(KEY_DISMISSED, KEY_DISMISSED_ORDERED).toSet()

    fun isRead(sosId: String): Boolean = sosId in readIds()

    fun isDismissed(sosId: String): Boolean = sosId in dismissedIds()

    @Synchronized
    fun markRead(sosId: String) = markRead(listOf(sosId))

    /** 已读按 sosId 与事件 id 双口径记，任一副本命中即算读过。 */
    @Synchronized
    fun markRead(ids: Collection<String>) {
        val clean = ids.filter { it.isNotBlank() }
        if (clean.isEmpty()) return
        writeOrdered(
            KEY_READ, KEY_READ_ORDERED,
            appendOrdered(readOrdered(KEY_READ, KEY_READ_ORDERED), clean),
        )
    }

    /** 已处理同时算已读。 */
    @Synchronized
    fun markDismissed(sosId: String) = markDismissed(listOf(sosId))

    /**
     * 已处理（彻底清理口径）：同一条 SOS 发到多个群组会有多份
     * 副本，事件 id 与 sosId 也可能不相等（relay 可生成 sosId），
     * 必须把 sosId 与全部副本事件 id 一起记下，过滤时任一命中
     * 即不再显示——只记一个 id 会让其它副本把红卡重新挂回来。
     * 未处理时绝不调用本方法：关闭/收起只收界面，不清提醒。
     * 同步落盘后才返回：调用方随后撤通知/关详情，紧接着
     * 更新版本也不会丢这条已处理记录。
     */
    @Synchronized
    fun markDismissed(ids: Collection<String>) {
        val clean = ids.filter { it.isNotBlank() }
        if (clean.isEmpty()) return
        val editor = prefs.edit()
        putOrdered(
            editor, KEY_DISMISSED, KEY_DISMISSED_ORDERED,
            appendOrdered(
                readOrdered(KEY_DISMISSED, KEY_DISMISSED_ORDERED), clean,
            ),
        )
        putOrdered(
            editor, KEY_READ, KEY_READ_ORDERED,
            appendOrdered(readOrdered(KEY_READ, KEY_READ_ORDERED), clean),
        )
        editor.commit()
    }

    /** 有序清单 ∪ 旧 StringSet（旧版本记录），保序去重。 */
    private fun readOrdered(
        legacyKey: String,
        orderedKey: String,
    ): List<String> {
        val ordered = prefs.getString(orderedKey, null)?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }
                .getOrDefault(emptyList())
        }.orEmpty()
        val legacy = prefs.getStringSet(legacyKey, emptySet())
            .orEmpty()
        return (ordered + legacy.filter { it !in ordered })
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun appendOrdered(
        current: List<String>,
        add: Collection<String>,
    ): List<String> =
        (current.filter { it !in add } + add.distinct())
            .takeLast(MAX_IDS)

    private fun writeOrdered(
        legacyKey: String,
        orderedKey: String,
        ids: List<String>,
    ) {
        val editor = prefs.edit()
        putOrdered(editor, legacyKey, orderedKey, ids)
        editor.commit()
    }

    /** 双写：有序清单管裁剪顺序，旧 StringSet 供旧版本读取。 */
    private fun putOrdered(
        editor: android.content.SharedPreferences.Editor,
        legacyKey: String,
        orderedKey: String,
        ids: List<String>,
    ) {
        editor.putString(orderedKey, json.encodeToString(ids))
        editor.putStringSet(legacyKey, ids.toSet())
    }

    private companion object {
        // 存储名/旧键名跨版本冻结：改名等于丢弃已处理记录，
        // 升级后已确认消除的 SOS 提醒会全部复活。
        const val PREFS_NAME = "interop_sos_alerts"
        const val KEY_READ = "sos_read_ids_v1"
        const val KEY_DISMISSED = "sos_dismissed_ids_v1"
        const val KEY_READ_ORDERED = "sos_read_ids_ordered_v1"
        const val KEY_DISMISSED_ORDERED = "sos_dismissed_ids_ordered_v1"
        const val MAX_IDS = 500
    }
}
