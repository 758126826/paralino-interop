package app.paralino.android.interop.parity

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import app.paralino.android.utils.L10n
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * 离线队列缓存 + 位置历史上报 + 设备状态自动上报 + 低电量阈值提醒。
 *
 * 此前位置历史只有读取/删除、从不上报（历史永远是空的），设备
 * 状态靠手动点按钮，电量阈值存了不用，断网时 parity 设置保存
 * 直接失败丢弃。本文件把四件事接通：
 * - [LocationHistoryReporter]：位置样本经 [LocationPolicyStore]
 *   变换后 POST /location/report 到每个已加入且允许保存历史的群
 *   （隐私区/假位置/关共享的样本不进历史；模糊设置同样作用于
 *   历史坐标）。60 秒节流，断网进离线队列补发。
 * - [OfflineQueue]：parity 记录上送、位置上报、设备状态上报
 *   断网时落本机队列（上限 200 条，超限丢最旧的位置样本，
 *   设置类不丢），联网/回前台时 [flush] 逐条补发，成功才出队。
 * - [DeviceStatusReporter]：15 分钟节流自动上报本机电量/充电/
 *   网络（共享电量/设备状态开关关时不上报对应项）。
 * - [BatteryAlertChecker]：按用户设的阈值（不是服务器写死的
 *   15%）判定成员低电量并发本机通知，同一成员电量未回升前
 *   只提醒一次，充电或回升后解除。
 */
object OfflineQueue {

    private const val PREFS = "offline_queue"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 200

    /** kind: parity-upsert / location-report / device-status。 */
    data class Item(val kind: String, val bodyJson: String, val queuedAtMs: Long)

    @Synchronized
    fun enqueue(context: Context, kind: String, body: JSONObject) {
        val items = load(context).toMutableList()
        // 同类设置只留最新一条（旧设置补发了也会被新设置覆盖，
        // 留着只会把设置改回去）；位置样本逐条保留。
        if (kind == "parity-upsert") {
            val key = body.optString("kind") + "|" + body.optString("scopeType") +
                "|" + body.optString("groupId") + "|" + body.optString("recordId")
            items.removeAll {
                it.kind == kind && runCatching {
                    val o = JSONObject(it.bodyJson)
                    o.optString("kind") + "|" + o.optString("scopeType") + "|" +
                        o.optString("groupId") + "|" + o.optString("recordId") == key
                }.getOrDefault(false)
            }
        }
        items.add(Item(kind, body.toString(), System.currentTimeMillis()))
        while (items.size > MAX_ITEMS) {
            val dropIndex = items.indexOfFirst { it.kind == "location-report" }
                .takeIf { it >= 0 } ?: 0
            items.removeAt(dropIndex)
        }
        save(context, items)
    }

    @Synchronized
    fun pendingCount(context: Context): Int = load(context).size

    /**
     * 逐条补发。发送函数返回 true 才出队；任一条失败保留整队
     * 剩余项下次再试（多半是没网，继续试只会刷失败）。
     */
    suspend fun flush(
        context: Context,
        send: suspend (Item) -> Boolean,
    ): Int {
        val items = synchronized(this) { load(context) }
        var sent = 0
        for (item in items) {
            val ok = runCatching { send(item) }.getOrDefault(false)
            if (!ok) break
            sent++
            synchronized(this) {
                save(context, load(context).filterNot {
                    it.kind == item.kind && it.bodyJson == item.bodyJson &&
                        it.queuedAtMs == item.queuedAtMs
                })
            }
        }
        return sent
    }

    private fun load(context: Context): List<Item> = runCatching {
        val arr = JSONArray(
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ITEMS, "[]") ?: "[]",
        )
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Item(
                o.optString("kind"), o.optString("body"),
                o.optLong("queuedAtMs"),
            ).takeIf { it.kind.isNotBlank() }
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, items: List<Item>) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(
                KEY_ITEMS,
                JSONArray(items.map {
                    JSONObject().put("kind", it.kind).put("body", it.bodyJson)
                        .put("queuedAtMs", it.queuedAtMs)
                }).toString(),
            )
            .apply()
    }
}

/** 位置历史真上报（POST /location/report），见文件头口径。 */
object LocationHistoryReporter {

    private const val MIN_INTERVAL_MS = 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var lastReportAtMs = 0L
    @Volatile private var lastLat = Double.NaN
    @Volatile private var lastLng = Double.NaN

    /**
     * 收到一个新位置样本时调用（互通位置会话/主页定位）。
     * 节流 + 变换 + 按群分发都在内部；无已加入群组时静默跳过
     * （还没建群，历史无处可存，不是错误）。
     */
    fun onLocationSample(
        context: Context,
        lat: Double,
        lng: Double,
        accuracyMeters: Float?,
        speedMps: Float?,
        altitudeMeters: Double?,
        capturedAtMs: Long,
        provider: String?,
    ) {
        val now = System.currentTimeMillis()
        val moved = lastLat.isNaN() ||
            LocationPolicyStore.distanceMeters(lat, lng, lastLat, lastLng) > 50.0
        if (now - lastReportAtMs < MIN_INTERVAL_MS && !moved) return
        lastReportAtMs = now
        lastLat = lat
        lastLng = lng
        val appContext = context.applicationContext
        scope.launch {
            val client = ParityClient(appContext)
            // 已加入群组以本机记住的为准；没记过先拉一次并记住，
            // 拉不到（断网/未登录）本次跳过，下个样本再试。
            var groupIds = LocationPolicyStore.knownGroups(appContext)
            if (groupIds.isEmpty()) {
                val groups = (client.listGroups() as? ParityResult.Success)?.data
                    ?: return@launch
                groupIds = groups.map { it.groupId }
                LocationPolicyStore.saveKnownGroups(appContext, groupIds)
            }
            for (groupId in groupIds) {
                val contract = LocationPolicyStore.contractForGroup(appContext, groupId)
                // 未设过合同的群按设置页默认值（共享开、存历史开）。
                if (contract != null &&
                    (!contract.enabled || !contract.saveToHistory ||
                        contract.expired(now))
                ) {
                    continue
                }
                val decision = LocationPolicyStore.applyToReport(
                    appContext, contract, lat, lng, accuracyMeters,
                    speedMps, null, altitudeMeters, now,
                )
                val send = decision as? LocationPolicyStore.ReportDecision.Send
                    ?: continue
                // 隐私区样本不进历史：历史里出现区中心点等于把
                // 隐私区位置写进服务器记录，与隐私区口径相悖。
                if (send.maskMessage != null) continue
                val (battery, _) = readBattery(appContext)
                // 修复轮8：位置同时用群成员（含本机）设备加密
                // 公钥加密成 ciphertext 随报文明文一起发，
                // 兼容旧服务器；成员公钥拿不到时只发明文，
                // 不挡上报。加密的是变换后的坐标（模糊/隐私
                // 口径与明文一致，不泄露原始坐标）。
                val locationCiphertext = encryptLocationForGroup(
                    appContext, client, groupId,
                    send.lat, send.lng, send.accuracyMeters,
                    capturedAtMs, send.altitudeMeters, send.speedMps,
                )
                val result = client.reportLocation(
                    groupId = groupId,
                    lat = send.lat, lng = send.lng,
                    accuracyMeters = send.accuracyMeters,
                    capturedAtMs = capturedAtMs,
                    altitudeMeters = send.altitudeMeters,
                    speedMps = send.speedMps,
                    batteryLevel = if (contract?.shareBattery == false) {
                        null
                    } else {
                        battery
                    },
                    provider = provider,
                    ciphertext = locationCiphertext,
                )
                if (result is ParityResult.Failed) {
                    OfflineQueue.enqueue(
                        appContext, "location-report",
                        JSONObject()
                            .put("groupId", groupId)
                            .put("lat", send.lat).put("lng", send.lng)
                            .put("accuracyMeters", send.accuracyMeters ?: JSONObject.NULL)
                            .put("capturedAt", capturedAtMs)
                            .put("altitudeMeters", send.altitudeMeters ?: JSONObject.NULL)
                            .put("speedMps", send.speedMps ?: JSONObject.NULL)
                            .put(
                                "ciphertext",
                                locationCiphertext ?: JSONObject.NULL,
                            ),
                    )
                }
            }
            OfflineSync.flushQueue(appContext)
        }
    }

    // 群成员加密公钥缓存（10 分钟）：位置上报每分钟一次，
    // 不能每报一次就拉一遍成员列表。
    private val memberKeyCache =
        java.util.concurrent.ConcurrentHashMap<
            String,
            Pair<Long, List<app.paralino.android.interop.crypto
                .E2eEnvelope.Recipient>>,
            >()

    /**
     * 用群成员各设备加密公钥加密位置（E2eEnvelope 信封，
     * ctx 绑定群+时间）。收件人含本机（自己看历史能解）。
     * 拿不到任何公钥/加密失败返回 null，调用方只发明文
     * 兼容旧版，不挡上报。
     */
    private suspend fun encryptLocationForGroup(
        context: Context,
        client: ParityClient,
        groupId: String,
        lat: Double,
        lng: Double,
        accuracyMeters: Float?,
        capturedAtMs: Long,
        altitudeMeters: Double?,
        speedMps: Float?,
    ): String? = runCatching {
        val now = System.currentTimeMillis()
        val cached = memberKeyCache[groupId]
        val recipients = if (cached != null &&
            now - cached.first < 10 * 60_000L &&
            cached.second.isNotEmpty()
        ) {
            cached.second
        } else {
            val members = (client.members(groupId)
                as? ParityResult.Success)?.data.orEmpty()
            val list = members.flatMap { member ->
                val perDevice = member.deviceEncPublicKeys
                    .entries.map { (deviceId, key) ->
                        app.paralino.android.interop.crypto
                            .E2eEnvelope.Recipient(deviceId, key)
                    }
                if (perDevice.isNotEmpty()) {
                    perDevice
                } else {
                    member.encPublicKeyBase64?.let { key ->
                        listOf(
                            app.paralino.android.interop.crypto
                                .E2eEnvelope.Recipient(
                                    member.deviceId, key,
                                ),
                        )
                    }.orEmpty()
                }
            }.distinctBy { it.deviceId }
                // 封顶防信封无限膨胀（旧设备堆积时）。
                .take(64)
            memberKeyCache[groupId] = now to list
            list
        }
        if (recipients.isEmpty()) return@runCatching null
        val payload = JSONObject()
            .put("lat", lat).put("lng", lng)
            .put("capturedAt", capturedAtMs)
        if (accuracyMeters != null) {
            payload.put("accuracyMeters", accuracyMeters.toDouble())
        }
        if (altitudeMeters != null) {
            payload.put("altitudeMeters", altitudeMeters)
        }
        if (speedMps != null) {
            payload.put("speedMps", speedMps.toDouble())
        }
        app.paralino.android.interop.crypto.E2eEnvelope.encrypt(
            plain = payload.toString().toByteArray(Charsets.UTF_8),
            recipients = recipients,
            context = "location\n$groupId\n$capturedAtMs",
        )
    }.getOrNull()
}

/** 本机设备状态自动上报（电量/充电/网络），15 分钟节流。 */
object DeviceStatusReporter {

    private const val MIN_INTERVAL_MS = 15 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var lastReportAtMs = 0L

    fun maybeReport(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastReportAtMs < MIN_INTERVAL_MS) return
        lastReportAtMs = now
        val appContext = context.applicationContext
        scope.launch {
            // 任一群合同明确关了共享设备状态且没有群允许时不上报；
            // 未设合同按默认开。共享电量关时电量字段不上送。
            val contracts = LocationPolicyStore.contracts(appContext)
            if (contracts.isNotEmpty() && contracts.none { it.shareDeviceStatus }) {
                return@launch
            }
            val shareBattery = contracts.isEmpty() ||
                contracts.any { it.shareBattery }
            val (level, charging) = readBattery(appContext)
            val result = ParityClient(appContext).reportDeviceStatus(
                batteryLevel = if (shareBattery) level else null,
                isCharging = charging,
                statusType = "ACTIVE",
                network = networkLabel(appContext),
            )
            if (result is ParityResult.Failed) {
                OfflineQueue.enqueue(
                    appContext, "device-status",
                    JSONObject()
                        .put("batteryLevel", if (shareBattery) level else null)
                        .put("isCharging", charging)
                        .put("statusType", "ACTIVE"),
                )
            }
        }
    }

    private fun networkLabel(context: Context): String? = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager ?: return null
        val caps = manager.getNetworkCapabilities(manager.activeNetwork)
            ?: return L10n.t("无网络")
        when {
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ->
                "Wi-Fi"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ->
                L10n.t("移动数据")
            else -> L10n.t("其他网络")
        }
    }.getOrNull()
}

/** 按用户阈值判定成员低电量并发本机通知（去重见文件头）。 */
object BatteryAlertChecker {

    private const val PREFS = "battery_alert_state"
    private const val CHANNEL_ID = "low_battery_alert"

    /** 返回本次新触发提醒的成员 deviceId 列表（界面同步标红用）。 */
    fun check(
        context: Context,
        groupId: String?,
        statuses: List<ParityDeviceStatus>,
        memberNames: Map<String, String>,
        myDeviceId: String,
    ): List<String> {
        val alert = LocationPolicyStore.batteryAlert(context, groupId)
        if (!alert.enabled) return emptyList()
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val triggered = mutableListOf<String>()
        val editor = prefs.edit()
        for (status in statuses) {
            if (status.deviceId == myDeviceId) continue
            val level = status.batteryLevel ?: continue
            val key = "alerted_${status.deviceId}"
            val already = prefs.getBoolean(key, false)
            val low = level <= alert.thresholdPercent && status.isCharging != true
            when {
                low && !already -> {
                    editor.putBoolean(key, true)
                    triggered.add(status.deviceId)
                    notify(
                        context,
                        memberNames[status.deviceId] ?: status.deviceId.take(12),
                        level, alert.thresholdPercent,
                    )
                }
                !low && already &&
                    (status.isCharging == true ||
                        level > alert.thresholdPercent + 5) ->
                    editor.putBoolean(key, false)
            }
        }
        editor.apply()
        return triggered
    }

    /** 阈值口径的低电量判定（界面标红与服务器 lowBattery 解耦）。 */
    fun isLow(context: Context, groupId: String?, status: ParityDeviceStatus): Boolean {
        val alert = LocationPolicyStore.batteryAlert(context, groupId)
        val level = status.batteryLevel ?: return status.lowBattery
        return alert.enabled && level <= alert.thresholdPercent &&
            status.isCharging != true
    }

    private fun notify(context: Context, name: String, level: Int, threshold: Int) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
                ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID, L10n.t("家人低电量提醒"),
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
            val notification = android.app.Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(L10n.t("家人手机电量低"))
                .setContentText(
                    L10n.tp((name), L10n.t(" 的手机电量只剩 "), (level), L10n.t("%（提醒阈值 "),
                        (threshold), L10n.t("%），可能快没电关机了")),
                )
                .setAutoCancel(true)
                .build()
            manager.notify(name.hashCode(), notification)
        }
    }
}

/** 离线队列补发入口（回前台/联网恢复/上报成功后调用）。 */
object OfflineSync {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var flushing = false

    fun flushQueueAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch { flushQueue(appContext) }
    }

    suspend fun flushQueue(context: Context): Int {
        if (flushing) return 0
        flushing = true
        try {
            val client = ParityClient(context)
            return OfflineQueue.flush(context) { item ->
                val body = runCatching { JSONObject(item.bodyJson) }.getOrNull()
                    ?: return@flush true // 脏数据直接出队，不堵整队
                when (item.kind) {
                    "location-report" -> client.reportLocation(
                        groupId = body.optString("groupId"),
                        lat = body.optDouble("lat"), lng = body.optDouble("lng"),
                        accuracyMeters = body.optDouble("accuracyMeters")
                            .takeIf { !it.isNaN() }?.toFloat(),
                        capturedAtMs = body.optLong("capturedAt"),
                        altitudeMeters = body.optDouble("altitudeMeters")
                            .takeIf { !it.isNaN() },
                        speedMps = body.optDouble("speedMps")
                            .takeIf { !it.isNaN() }?.toFloat(),
                        batteryLevel = null, provider = null,
                        queueOnFailure = false,
                        ciphertext = body.optString("ciphertext")
                            .takeIf { it.isNotBlank() },
                    ) is ParityResult.Success
                    "device-status" -> client.reportDeviceStatus(
                        batteryLevel = body.optInt("batteryLevel", -1)
                            .takeIf { it >= 0 },
                        isCharging = if (body.has("isCharging") &&
                            !body.isNull("isCharging")
                        ) {
                            body.optBoolean("isCharging")
                        } else {
                            null
                        },
                        statusType = body.optString("statusType", "ACTIVE"),
                        network = null,
                    ) is ParityResult.Success
                    "parity-upsert" -> client.upsertRecordRaw(
                        kindWire = body.optString("kind"),
                        scopeType = body.optString("scopeType", "personal"),
                        groupId = body.optString("groupId").ifBlank { null },
                        recordId = body.optString("recordId").ifBlank { null },
                        ciphertext = body.optString("ciphertext"),
                        expiresAtMs = body.optLong("expiresAt", 0L)
                            .takeIf { it > 0 },
                    ) is ParityResult.Success
                    else -> true
                }
            }
        } finally {
            flushing = false
        }
    }
}

/** 读本机电量百分比与充电状态（无数据返回 null/null）。 */
fun readBattery(context: Context): Pair<Int?, Boolean?> {
    val intent = context.registerReceiver(
        null, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
    ) ?: return null to null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val percent = if (level >= 0 && scale > 0) level * 100 / scale else null
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    return percent to charging
}
