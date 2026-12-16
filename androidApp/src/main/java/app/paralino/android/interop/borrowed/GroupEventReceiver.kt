package app.paralino.android.interop.borrowed

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.billing.BillingHttp
import app.paralino.android.interop.chat.GroupChatSync
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.coroutines.resume

/**
 * 群事件信箱接收器（自研）：轮询 + WebSocket 双通道。
 *
 * - 轮询：每 60 秒把每个群组的未读事件按游标拉回来；启动时先
 *   立即拉一轮，离线期间的 SOS / 到达在打开应用后补收。
 * - WebSocket：连既有信令通道（房间名固定为 group-mailbox，
 *   设备令牌鉴权），收到 type 为 group.event 的最小提示后立即
 *   拉对应群组，不等下一轮轮询；断线退避重连。
 * - 防重复弹：拉到的事件先过 BorrowedStore 已见集合，第一次见
 *   才弹通知并存入「家人动态」；随后回已读回执并推进游标。
 *   回执失败时游标不推进，下一轮重拉靠已见集合防重复弹、
 *   再重试回执。
 * - 发件箱：同一轮顺带把本机待投递事件投到各自的目标群组
 *   （没指定 = 省略 groupId 扇出全部已加入群组，指定了 =
 *   只投该群）；recipientCount 大于 0
 *   才标记已投递，等于 0（群里只有自己）明示没人能收到；
 *   没群组/没网时留在发件箱，下一轮自动重试。
 * - 拉取带 includeUnread=1：未 ack 事件无视各群独立游标
 *   重投，落盘后 ack，ack 后停。
 *
 * 生命周期：[start] 幂等，进程内只跑一份；不做前台服务常驻，
 * 进程被杀后靠下次打开应用时补收（事件在信箱里保留到过期）。
 */
/**
 * 一轮发件箱投递的真实结果（界面文案据此如实汇报，不冒充）：
 * - [groupsKnown] false = 群组列表没拉到（没网/登录失效），
 *   本轮什么都没投，[failureMessage] 是原因；
 * - [totalGroups] 0 = 还没加入任何群组，事件无处可投；
 * - [deliveredEventIds] 本轮至少一个群组新确认的事件；
 * - [fullyDeliveredEventIds] 本轮后已确认全部目标群组的事件
 *   （指定群组事件只看该群，全部群组事件看全部已加入群组）；
 * - [partialFailures] 逐群失败明细（「群名：原因」），失败的
 *   群组留在发件箱下一轮补投（扇出重发幂等）；
 * - [recipientCountByEvent] relay 回执的去重收件人数，
 *   0 = 群里只有自己，不许显示已投递；
 * - [targetGroupNameByEvent] 指定了目标群组的事件的群名
 *   （没指定 = 全部群组，不在此表里）；
 * - [deliveredGroupNamesByEvent] 已确认收下的群名清单，
 *   上传后明示「上传到哪个群」用，不只报群组个数。
 */
data class OutboxReport(
    val groupsKnown: Boolean,
    val totalGroups: Int,
    val deliveredEventIds: Set<String> = emptySet(),
    val fullyDeliveredEventIds: Set<String> = emptySet(),
    val partialFailures: List<String> = emptyList(),
    val failureMessage: String? = null,
    val recipientCountByEvent: Map<String, Int> = emptyMap(),
    val targetGroupNameByEvent: Map<String, String> = emptyMap(),
    val deliveredGroupNamesByEvent: Map<String, List<String>> = emptyMap(),
) {
    /**
     * 给用户看的一句真实状态（SOS/到达共用口径），上传到
     * 哪个群明示群名：指定群组报该群名，全部群组报已确认
     * 的群名清单。
     * [alreadyDelivered] = 本轮之前已至少一群确认（部分送达）。
     */
    fun userMessage(
        eventId: String,
        what: String,
        alreadyDelivered: Boolean = false,
    ): String {
        val targetName = targetGroupNameByEvent[eventId]
        val deliveredNames = deliveredGroupNamesByEvent[eventId].orEmpty()
        val deliveredText = deliveredNames
            .joinToString("、") { "「$it」" }
        return when {
            !groupsKnown ->
                L10n.tp((what), L10n.t(" 还没上传出去："), (failureMessage ?: L10n.t("群组列表没拉到"))) +
                    L10n.t("，事件留在本机发件箱，联网后自动重试") +
                    (targetName?.let { L10n.tp(L10n.t("（目标是指定群组「"), (it), "」）") }
                        ?: "") + "。"
            totalGroups == 0 && targetName != null ->
                L10n.tp((what), L10n.t(" 还没上传出去：指定群组「"), (targetName), L10n.t("」已不在")) +
                    L10n.t("你的群组里，没人能收到。重新加入该群后会自动") +
                    L10n.t("补投（SOS 24 小时内有效），不会改投其它群组。")
            totalGroups == 0 ->
                L10n.tp((what), L10n.t(" 还没上传出去：你还没加入任何群组，没人能收到。")) +
                    L10n.t("先创建或加入群组，加入后会自动补投（SOS 24 小时内有效）。")
            recipientCountByEvent[eventId] == 0 && targetName != null ->
                L10n.tp((what), L10n.t(" 已上传到指定群组「"), (targetName), L10n.t("」的信箱，但群里")) +
                    L10n.t("只有你一个人，没人能收到。把家人邀请进这个群后，") +
                    L10n.t("对方打开应用就能看到；紧急情况请直接打电话。")
            recipientCountByEvent[eventId] == 0 ->
                L10n.tp((what), L10n.t(" 已上传到全部 "), (totalGroups), L10n.t(" 个群组")) +
                    (if (deliveredText.isNotEmpty()) {
                        "（$deliveredText）"
                    } else {
                        ""
                    }) + L10n.t("的信箱，但群里只有你一个人，没人能收到。") +
                    L10n.t("把家人邀请进群后，对方打开应用就能看到；") +
                    L10n.t("紧急情况请直接打电话。")
            eventId in fullyDeliveredEventIds && targetName != null ->
                L10n.tp((what), L10n.t(" 已上传到指定群组「"), (targetName), "」") +
                    (recipientCountByEvent[eventId]
                        ?.let { L10n.tp(L10n.t("（共 "), (it), L10n.t(" 位收件人）")) } ?: "") +
                    L10n.t("，该群成员联网打开应用后会在主页看到提醒；") +
                    L10n.t("其它群组没有收到。")
            eventId in fullyDeliveredEventIds ->
                L10n.tp((what), L10n.t(" 已上传到全部 "), (totalGroups), L10n.t(" 个群组")) +
                    (if (deliveredText.isNotEmpty()) {
                        "（$deliveredText）"
                    } else {
                        ""
                    }) +
                    (recipientCountByEvent[eventId]
                        ?.let { L10n.tp(L10n.t("（共 "), (it), L10n.t(" 位收件人）")) } ?: "") +
                    L10n.t("，成员联网打开应用后会在主页看到提醒。")
            eventId in deliveredEventIds || alreadyDelivered ->
                L10n.tp((what), L10n.t(" 已上传到")) +
                    (if (deliveredText.isNotEmpty()) {
                        deliveredText
                    } else {
                        L10n.t("部分群组")
                    }) + L10n.t("，还有群组没确认") +
                    partialFailures.firstOrNull()
                        ?.let { "（$it）" }.orEmpty() +
                    L10n.t("，没确认的群组会自动重试。")
            partialFailures.isNotEmpty() ->
                L10n.tp((what), L10n.t(" 还没上传成功："), (partialFailures.first()), "。") +
                    L10n.t("事件留在本机发件箱，稍后自动重试。")
            targetName != null ->
                L10n.tp((what), L10n.t(" 已记录在本机，正在上传到指定群组「"), (targetName), "」…")
            else ->
                L10n.tp((what), L10n.t(" 已记录在本机，正在上传到全部群组…"))
        }
    }
}

object GroupEventReceiver {

    private const val POLL_INTERVAL_MS = 60_000L
    private const val WS_ROOM = "group-mailbox"
    private const val MAX_PAGES_PER_PULL = 10
    private val HINT_TYPES = setOf(
        "group.event", "group.sos.track", "group.sos.ended",
        "group.message",
    )

    private val wsClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .pingInterval(25, TimeUnit.SECONDS)
            .connectTimeout(
                app.paralino.android.interop.extras.SpeedPolicy
                    .HTTP_CONNECT_SECONDS,
                TimeUnit.SECONDS,
            )
            .build()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var started = false

    /** 启动轮询与 WS 提示（重复调用无副作用）。 */
    fun start(context: Context) {
        if (started) return
        started = true
        val appContext = context.applicationContext
        scope.launch {
            while (true) {
                runCatching { syncOnce(appContext) }
                delay(POLL_INTERVAL_MS)
            }
        }
        scope.launch { wsLoop(appContext) }
    }

    /**
     * 立即同步一轮：先投递发件箱，再拉全部群组未读。
     * 返回本轮新收到的家人事件条数（供界面刷新与提示）。
     */
    suspend fun syncOnce(context: Context): Int {
        // 60s 轮询/WS 提示/进页补拉都走这里：429 冷却期
        // 整轮跳过不发网络（发件箱 flushOutbox 是 SOS 等
        // 用户主动投递，不在此门内）。
        if (BillingHttp.rateLimitWaitMs() > 0L) return 0
        return mutex.withLock {
            val appContext = context.applicationContext
            val client = GroupEventClient(appContext)
            val store = BorrowedStore(appContext)
            flushOutboxLocked(client, store)
            pullAllLocked(appContext, client, store)
        }
    }

    /** 只投递发件箱（SOS / 到达刚发出时立即调用，不等轮询）。 */
    suspend fun flushOutbox(context: Context): OutboxReport = mutex.withLock {
        val appContext = context.applicationContext
        flushOutboxLocked(GroupEventClient(appContext), BorrowedStore(appContext))
    }

    // ------------------------------------------------------------ 发件箱

    /**
     * 按每条事件自己的目标群组投递：没指定 = 省略 groupId
     * 扇出全部已加入群组（默认全部）；指定了 = 只投该群，
     * 其它群不投也不补投。按回执 deliveries 逐群记录确认
     * 与群名；recipientCount 大于 0 才算已投递，等于 0
     * 明示没人能收到且不标已投递；SOS persisted=false 不算
     * 确认、留在发件箱重试。指定群组已不在已加入群组里时
     * 不改投其它群，逐条明示原因、留在发件箱等重新加入。
     * 失败逐群记原因供界面明示。
     */
    private suspend fun flushOutboxLocked(
        client: GroupEventClient,
        store: BorrowedStore,
    ): OutboxReport {
        val groups = when (val r = client.listGroups()) {
            is GroupEventResult.Success -> r.data
            is GroupEventResult.Failed -> return OutboxReport(
                groupsKnown = false,
                totalGroups = 0,
                failureMessage = r.message,
                targetGroupNameByEvent = targetNamesOf(store),
                deliveredGroupNamesByEvent = deliveredNamesOf(
                    store, emptyMap(),
                ),
            )
        }
        val groupIds = groups.map { it.groupId }
        val nameById = groups.associate { it.groupId to it.name }
        if (groups.isEmpty()) {
            return OutboxReport(
                groupsKnown = true,
                totalGroups = 0,
                targetGroupNameByEvent = targetNamesOf(store),
                deliveredGroupNamesByEvent = deliveredNamesOf(
                    store, nameById,
                ),
            )
        }
        val pending = store.pendingEvents(groupIds)
        val delivered = mutableSetOf<String>()
        val fully = mutableSetOf<String>()
        val failures = mutableListOf<String>()
        val recipientCounts = mutableMapOf<String, Int>()
        // 指定群组已退出/被解散：事件不改投其它群，明示卡住原因。
        val nowMs = System.currentTimeMillis()
        store.loadEvents()
            .filter { event ->
                !event.isReceived &&
                    !event.targetGroupId.isNullOrBlank() &&
                    groupIds.none { it == event.targetGroupId } &&
                    event.deliveredGroupIds.none {
                        it == event.targetGroupId
                    } &&
                    !EventOutboxPolicy.isExpired(event, nowMs)
            }
            .forEach { event ->
                failures += L10n.tp(L10n.t("指定群组「"), (event.targetGroupName ?: L10n.t("所选群组")), "」") +
                    L10n.t("已不在你的群组里，事件留在本机，重新加入该群后") +
                    L10n.t("自动补投，不会改投其它群组")
            }
        for (event in pending) {
            when (val result = client.sendEvent(event)) {
                is GroupEventResult.Success -> {
                    val report = result.data
                    if (report.noGroups) {
                        return OutboxReport(
                            groupsKnown = true,
                            totalGroups = 0,
                            targetGroupNameByEvent = targetNamesOf(store),
                            deliveredGroupNamesByEvent = deliveredNamesOf(
                                store, nameById,
                            ),
                        )
                    }
                    if (event.kind == BorrowedEventKind.SOS &&
                        report.persisted == false
                    ) {
                        failures += L10n.t("服务器没能把 SOS 落盘，稍后自动重试")
                        continue
                    }
                    report.recipientCount?.let {
                        recipientCounts[event.id] = it
                    }
                    store.markDelivered(
                        event.id,
                        report.deliveredGroupIds,
                        report.recipientCount,
                        // 群名优先认回执，旧 relay 没给时按本机
                        // 群组列表映射 id 兜底。
                        report.deliveredGroupNames.ifEmpty {
                            report.deliveredGroupIds
                                .mapNotNull { nameById[it] }
                        },
                    )
                    val hasRecipients =
                        (report.recipientCount ?: 0) > 0 ||
                            (report.recipientCount == null &&
                                report.deliveredGroupIds.isNotEmpty())
                    if (hasRecipients &&
                        report.deliveredGroupIds.isNotEmpty()
                    ) {
                        delivered += event.id
                    }
                    for ((groupId, error) in report.failedGroups) {
                        failures += "「${nameById[groupId] ?: L10n.t("群组")}」" +
                            deliveryErrorText(error)
                    }
                }
                is GroupEventResult.Failed -> failures +=
                    if (!event.targetGroupId.isNullOrBlank()) {
                        L10n.tp(L10n.t("指定群组「"), (event.targetGroupName ?: L10n.t("所选群组")), "」：") +
                            result.message
                    } else {
                        result.message
                    }
            }
        }
        // 已确认全部目标群组且有人收的事件（本轮或之前）算
        // 全送达口径，供界面重复同步时如实显示并明示群名；
        // recipientCount=0 的不算。指定群组事件只看该群。
        store.loadEvents()
            .filter { event ->
                if (event.isReceived || !event.delivered) {
                    false
                } else if (event.deliveredGroupIds.isEmpty()) {
                    true // 旧版本已投递、无逐群记录
                } else {
                    val targets = EventOutboxPolicy.targetGroups(
                        event, groupIds,
                    )
                    targets.isNotEmpty() &&
                        event.deliveredGroupIds.toSet()
                            .containsAll(targets)
                }
            }
            .forEach { event ->
                fully += event.id
                event.recipientCount?.let {
                    recipientCounts.putIfAbsent(event.id, it)
                }
            }
        // 已存入目标群组但没人能收的事件，人数口径也要带给界面。
        store.loadEvents()
            .filter { !it.isReceived && it.recipientCount == 0 }
            .forEach { recipientCounts.putIfAbsent(it.id, 0) }
        return OutboxReport(
            groupsKnown = true,
            totalGroups = groups.size,
            deliveredEventIds = delivered,
            fullyDeliveredEventIds = fully,
            partialFailures = failures,
            recipientCountByEvent = recipientCounts,
            targetGroupNameByEvent = targetNamesOf(store),
            deliveredGroupNamesByEvent = deliveredNamesOf(
                store, nameById,
            ),
        )
    }

    /** 本机事件里指定了目标群组的：事件 id -> 目标群名快照。 */
    private fun targetNamesOf(
        store: BorrowedStore,
    ): Map<String, String> = store.loadEvents()
        .filter { !it.isReceived && !it.targetGroupId.isNullOrBlank() }
        .associate {
            it.id to (it.targetGroupName?.takeIf { name ->
                name.isNotBlank()
            } ?: L10n.t("所选群组"))
        }

    /**
     * 本机事件已确认收下的群名清单：优先用落盘的群名，
     * 旧事件没存群名时按当前群组列表映射 id。
     */
    private fun deliveredNamesOf(
        store: BorrowedStore,
        nameById: Map<String, String>,
    ): Map<String, List<String>> = store.loadEvents()
        .filter { !it.isReceived }
        .associate { event ->
            event.id to event.deliveredGroupNames.ifEmpty {
                event.deliveredGroupIds.mapNotNull { nameById[it] }
            }
        }
        .filterValues { it.isNotEmpty() }

    private fun deliveryErrorText(code: String): String = when (code) {
        "group_event_mailbox_full" -> L10n.t("群组信箱满了，稍后自动重试")
        "duplicate_event_id", "sos_id_mismatch" ->
            L10n.t("事件编号与服务器记录冲突")
        "sos_ended" -> L10n.t("这次 SOS 在服务器上已结束")
        else -> L10n.tp(L10n.t("投递失败（"), (code), L10n.t("），稍后自动重试"))
    }

    // ------------------------------------------------------------ 拉取

    private suspend fun pullAllLocked(
        context: Context,
        client: GroupEventClient,
        store: BorrowedStore,
    ): Int {
        val groups = when (val r = client.listGroups()) {
            is GroupEventResult.Success -> r.data
            is GroupEventResult.Failed -> return 0
        }
        var received = 0
        for (group in groups) {
            received += pullGroupLocked(context, client, store, group.groupId)
        }
        return received
    }

    private suspend fun pullGroupLocked(
        context: Context,
        client: GroupEventClient,
        store: BorrowedStore,
        groupId: String,
    ): Int {
        var received = 0
        var cursor = store.groupCursor(groupId)
        repeat(MAX_PAGES_PER_PULL) {
            val page = when (val r = client.pull(groupId, cursor)) {
                is GroupEventResult.Success -> r.data
                is GroupEventResult.Failed -> return received
            }
            // 发送方排除口径：发送设备是本机，或事件 id/sosId
            // 在本机发件箱里（设备 id 变更/重装恢复后发送方
            // id 对不上时靠发件箱认），自己发出的 SOS/到达
            // 永不在本机当接收提醒弹数量/挂未读；只有接收端
            // 提醒。跳过的自有事件仍随本页 ack，服务器停重投。
            val ownIds = store.loadEvents()
                .filter { !it.isReceived }
                .flatMap { listOfNotNull(it.id, it.sosId) }
                .toSet()
            val alertStore = SosAlertStore(context)
            val handledSosIds =
                alertStore.dismissedIds() + alertStore.readIds()
            for (event in page.events) {
                if (event.senderDeviceId == client.myDeviceId() ||
                    event.eventId in ownIds ||
                    event.sosId in ownIds
                ) {
                    continue
                }
                // 先落盘再记已见：进程在两步之间被杀时，下一轮
                // 重拉靠 appendReceived 去重、markSeen 仍为首次，
                // 通知照弹、主页卡照挂；反序会把事件吞掉
                // （已见+已回执，主页永远找不到）。
                store.appendReceived(event.toBorrowedEvent())
                if (store.markSeen(groupId, event.eventId)) {
                    // 已读/已处理的 SOS 迟到副本（另一群组后到、
                    // 跨版本更新后重拉）只落盘记已见，不再
                    // 重复弹通知——确认消除后不再提醒。
                    // 通知前现查已读/已处理（不用本页开始时的
                    // 快照）：拉取途中用户刚确认关闭/处理，
                    // 迟到副本不得在关闭后补弹。弹后复查一次，
                    // 极窄竞态下已确认的立刻撤掉。
                    fun handledNow(): Boolean {
                        if (event.kind != BorrowedEventKind.SOS) {
                            return false
                        }
                        val now = alertStore.dismissedIds() +
                            alertStore.readIds()
                        return event.eventId in now ||
                            event.sosId in now ||
                            event.eventId in handledSosIds ||
                            event.sosId in handledSosIds
                    }
                    if (!handledNow()) {
                        BorrowedNotifier.notifyReceived(context, event)
                        if (handledNow()) {
                            BorrowedNotifier.cancelReceivedSos(
                                context,
                                listOf(event.toBorrowedEvent()),
                            )
                        } else {
                            received += 1
                        }
                    }
                }
            }
            // 先回执再推进游标：回执失败就不推进，下一轮重拉重试
            // （已见集合保证不重复弹通知）。
            val acked = client.ack(groupId, page.events.map { it.eventId })
            if (acked is GroupEventResult.Failed) return received
            if (page.nextCursor != cursor) {
                store.saveGroupCursor(groupId, page.nextCursor)
                cursor = page.nextCursor
            }
            if (!page.hasMore) return received
        }
        return received
    }

    // ------------------------------------------------------------ WS 提示

    private suspend fun wsLoop(context: Context) {
        var backoffMs = 5_000L
        while (true) {
            val connected = runCatching { wsOnce(context) }.getOrDefault(false)
            if (connected) backoffMs = 5_000L
            // 429 冷却优先于自身退避，不在限速期反复建连。
            delay(maxOf(backoffMs, BillingHttp.rateLimitWaitMs()))
            backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
        }
    }

    /** 连一次 WS 直到断开；返回是否成功打开过。 */
    private suspend fun wsOnce(context: Context): Boolean {
        val base = ServerConfig.webSocketBaseUrl()
        if (base.isBlank()) return false
        val client = GroupEventClient(context)
        val token = when (val r = client.deviceToken()) {
            is GroupEventResult.Success -> r.data
            is GroupEventResult.Failed -> return false
        }
        val deviceId = runCatching { client.myDeviceId() }.getOrNull()
            ?: return false
        val url = base + "/ws?room=" + enc(WS_ROOM) + "&device=" + enc(deviceId)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .build()
        // 全进程共享 WS 客户端：旧实现每次重连新建 OkHttpClient
        // （新连接池/线程池）。只设 ping+连接超时，绝不套普通
        // HTTP 的整单超时（长连接会被掐断）。
        val okHttp = wsClient
        var opened = false
        suspendCancellableCoroutine<Unit> { continuation ->
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened = true
                    // 连上先补拉一轮：断线期间的事件靠游标补收。
                    scope.launch { runCatching { syncOnce(context) } }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val hint = parseHint(text) ?: return
                    scope.launch {
                        if (hint.first == "group.message") {
                            // 群聊提示：增量同步该群消息（不 ack，
                            // 未读数靠本机已读水位，打开会话才 ack）。
                            runCatching {
                                GroupChatSync.syncGroup(context, hint.second)
                            }
                        } else {
                            mutex.withLock {
                                runCatching {
                                    pullGroupLocked(
                                        context,
                                        GroupEventClient(context),
                                        BorrowedStore(context),
                                        hint.second,
                                    )
                                }
                            }
                        }
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onFailure(
                    webSocket: WebSocket,
                    t: Throwable,
                    response: Response?,
                ) {
                    if (response?.code == 429) {
                        BillingHttp.noteRateLimited(
                            BillingHttp.parseRetryAfterSeconds(
                                null,
                                response.header("Retry-After"),
                            ),
                        )
                    }
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
            val socket = okHttp.newWebSocket(request, listener)
            continuation.invokeOnCancellation { socket.cancel() }
        }
        return opened
    }

    /**
     * 认群事件 / SOS 轨迹 / 结束 / 群聊提示，返回 type to
     * groupId；其余消息忽略。SOS 轨迹提示也触发信箱拉取：
     * 万一事件提示丢了，轨迹提示能把 SOS 本体补拉挂上主页。
     */
    private fun parseHint(text: String): Pair<String, String>? {
        val obj = runCatching {
            json.parseToJsonElement(text) as? JsonObject
        }.getOrNull() ?: return null
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
            ?: return null
        if (type !in HINT_TYPES) return null
        val groupId = (obj["groupId"] as? JsonPrimitive)?.contentOrNull
            ?: return null
        return type to groupId
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
