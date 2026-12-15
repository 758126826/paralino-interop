package app.paralino.android.interop.borrowed

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * SOS 已读/已处理标记（第三十五阶段，接收方本机状态）。
 *
 * 独立一份 SharedPreferences，不动 BorrowedStore 的既有结构：
 * - 已读：点开 SOS 详情即记，主页卡片「未读」徽标据此消失；
 *   服务器回执在拉取时已回（信箱口径），这里只是本机展示状态。
 * - 已处理（dismissed）：用户在详情里点「已处理，不再显示」后
 *   主页不再挂这条卡、通知撤掉、未读数清零；事件本体另存一份
 *   历史归档（[SosHistoryRecord]），在「消息与 SOS 记录」里可
 *   重新查看详情与轨迹。归档独立于家人动态列表：家人动态被
 *   封顶裁剪或用户清除事件记录，都不会把已处理 SOS 的历史
 *   一起删掉（只删归档本身才消失，而界面不提供该入口）。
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

    // ------------------------------------------------------------ 历史归档

    /** 已处理 SOS 历史（新→旧）。旧版本没有归档时为空，靠回填补。 */
    @Synchronized
    fun historyRecords(): List<SosHistoryRecord> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<SosHistoryRecord>>(raw)
        }.getOrDefault(emptyList())
            .sortedByDescending { it.event.createdAtMs }
    }

    /**
     * 点「已处理」时把事件本体归档（全部群组副本合并成一条，
     * 群名并集）。必须在 [markDismissed] 之前或同轮调用：
     * 先归档后记已处理，中途被杀最坏是红卡还在、可再点一次
     * 已处理（归档按 sosKey 去重不重复）；反序则可能已处理
     * 标记落盘而本体没归档，历史里永远缺这一条。同步落盘。
     */
    @Synchronized
    fun archiveHandled(
        copies: List<BorrowedEvent>,
        handledAtMs: Long = System.currentTimeMillis(),
    ) {
        val sosCopies = copies.filter {
            it.kind == BorrowedEventKind.SOS
        }
        if (sosCopies.isEmpty()) return
        val merged = SosHistoryMerge.merge(
            historyRecords(),
            sosCopies.map { event ->
                SosHistoryRecord(
                    event = event,
                    handledAtMs = handledAtMs,
                    groupNames = listOfNotNull(
                        event.groupName?.takeIf { it.isNotBlank() },
                    ),
                    copyEventIds = listOf(event.id),
                )
            },
        )
        prefs.edit()
            .putString(KEY_HISTORY, json.encodeToString(merged))
            .commit()
    }

    /**
     * 旧版本已处理 SOS 回填：本体还在家人动态里、id 已在
     * 已处理集合中的，补进归档（handledAtMs 记 0 = 旧记录
     * 处理时间未知，界面如实明示）。只在真有新增时写盘，
     * 可安全地在主页启动/打开记录页时反复调用。返回新增条数。
     */
    @Synchronized
    fun backfillHistory(received: List<BorrowedEvent>): Int {
        val dismissed = dismissedIds()
        if (dismissed.isEmpty()) return 0
        val knownKeys = historyRecords()
            .map { SosHistoryMerge.keyOf(it.event) }
            .toSet()
        val candidates = received.filter {
            it.kind == BorrowedEventKind.SOS &&
                (it.id in dismissed ||
                    (it.sosId != null && it.sosId in dismissed)) &&
                SosHistoryMerge.keyOf(it) !in knownKeys
        }
        if (candidates.isEmpty()) return 0
        val merged = SosHistoryMerge.merge(
            historyRecords(),
            candidates.map { event ->
                SosHistoryRecord(
                    event = event,
                    handledAtMs = 0L,
                    groupNames = listOfNotNull(
                        event.groupName?.takeIf { it.isNotBlank() },
                    ),
                    copyEventIds = listOf(event.id),
                )
            },
        )
        prefs.edit()
            .putString(KEY_HISTORY, json.encodeToString(merged))
            .commit()
        return candidates
            .map { SosHistoryMerge.keyOf(it) }
            .distinct().size
    }

    /**
     * 删除一条 SOS 历史归档（用户在记录列表明确删除时）。
     * 已读/已处理标记保留，迟到副本不会让提醒复活。
     */
    @Synchronized
    fun deleteHistory(ids: Collection<String>): Boolean {
        val clean = ids.filter { it.isNotBlank() }.toSet()
        if (clean.isEmpty()) return false
        val current = historyRecords()
        val next = current.filterNot { record ->
            SosHistoryMerge.keyOf(record.event) in clean ||
                record.event.id in clean ||
                record.copyEventIds.any { it in clean }
        }
        if (next.size == current.size) return false
        prefs.edit()
            .putString(KEY_HISTORY, json.encodeToString(next))
            .commit()
        return true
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
        const val KEY_HISTORY = "sos_handled_history_v1"

        // 封顶只淘汰最旧的：一条 SOS 占 sosId + 各群副本 id
        // 数个名额，500 只够约一百条，淘汰掉的已处理记录若
        // 本体还在家人动态 24 小时窗口内会把红卡复活。3000
        // 个短 id 约百 KB 量级，私有目录可承受。
        const val MAX_IDS = 3000
    }
}

/**
 * 一条已处理 SOS 的历史归档：事件本体快照 + 处理时间 +
 * 来源群名并集 + 全部副本事件 id（迟到副本命中任一 id
 * 仍算已处理）。[handledAtMs] 为 0 表示旧版本记录回填、
 * 处理时间未知。只存本机私有目录，不上送。
 */
@Serializable
data class SosHistoryRecord(
    val event: BorrowedEvent,
    val handledAtMs: Long = 0L,
    val groupNames: List<String> = emptyList(),
    val copyEventIds: List<String> = emptyList(),
)

/** 历史归档合并纯口径（可单测）：同 sosKey 合并成一条。 */
object SosHistoryMerge {

    const val MAX_RECORDS = 200

    fun keyOf(event: BorrowedEvent): String =
        event.sosId?.takeIf { it.isNotBlank() } ?: event.id

    /**
     * 合并新旧归档：同 key 取信息更全的事件本体（有位置/
     * 群名者优先）、群名与副本 id 并集、处理时间取已知的
     * 最早一次（重复点已处理不刷新处理时间）；结果新→旧，
     * 封顶只淘汰最旧的。
     */
    fun merge(
        existing: List<SosHistoryRecord>,
        incoming: List<SosHistoryRecord>,
    ): List<SosHistoryRecord> {
        val byKey = LinkedHashMap<String, SosHistoryRecord>()
        for (record in existing + incoming) {
            val key = keyOf(record.event)
            val old = byKey[key]
            byKey[key] = if (old == null) {
                record
            } else {
                SosHistoryRecord(
                    event = richer(old.event, record.event),
                    handledAtMs = when {
                        old.handledAtMs > 0L && record.handledAtMs > 0L ->
                            minOf(old.handledAtMs, record.handledAtMs)
                        else -> maxOf(old.handledAtMs, record.handledAtMs)
                    },
                    groupNames = (old.groupNames + record.groupNames +
                        listOfNotNull(
                            old.event.groupName,
                            record.event.groupName,
                        ))
                        .filter { it.isNotBlank() }
                        .distinct(),
                    copyEventIds = (old.copyEventIds +
                        record.copyEventIds +
                        listOf(old.event.id, record.event.id))
                        .filter { it.isNotBlank() }
                        .distinct(),
                )
            }
        }
        return byKey.values
            .sortedByDescending { it.event.createdAtMs }
            .take(MAX_RECORDS)
    }

    private fun richer(
        a: BorrowedEvent,
        b: BorrowedEvent,
    ): BorrowedEvent {
        fun score(event: BorrowedEvent): Int =
            (if (event.lat != null && event.lng != null) 4 else 0) +
                (if (!event.groupName.isNullOrBlank()) 2 else 0) +
                (if (!event.senderDisplayName.isNullOrBlank()) 1 else 0)
        return if (score(b) > score(a)) b else a
    }
}
