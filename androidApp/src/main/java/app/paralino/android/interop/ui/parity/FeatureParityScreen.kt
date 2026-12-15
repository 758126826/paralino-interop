package app.paralino.android.interop.ui.parity

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Slider
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.group.OwnGroup
import app.paralino.android.interop.group.OwnGroupMember
import app.paralino.android.interop.presence.Gender
import app.paralino.android.interop.presence.GenderStore
import app.paralino.android.interop.parity.ParityClient
import app.paralino.android.interop.parity.ParityDeviceStatus
import app.paralino.android.interop.parity.ParityHistoryRecord
import app.paralino.android.interop.parity.ParityKind
import app.paralino.android.interop.parity.ParityRecord
import app.paralino.android.interop.parity.ParityResult
import app.paralino.android.interop.parity.PersonalSpaceSummary
import app.paralino.android.interop.parity.parityBoolean
import app.paralino.android.interop.parity.parityDouble
import app.paralino.android.interop.parity.parityInt
import app.paralino.android.interop.parity.parityString
import app.paralino.android.interop.borrowed.BorrowedStore
import app.paralino.android.interop.borrowed.FencePayload
import app.paralino.android.interop.borrowed.PlaceFence
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.notification.FenceAlarmPrefs
import app.paralino.android.interop.notification.NotificationCategory
import app.paralino.android.interop.notification.NotificationChannelPrefs
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.standing.SharingFeatureSwitches
import app.paralino.android.interop.standing.StandingGrant
import app.paralino.android.interop.standing.StandingGrantRepository
import app.paralino.android.interop.standing.StandingSyncResult
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.borrowed.BorrowedSafetyCard
import app.paralino.android.interop.ui.borrowed.FenceMapEditorDialog
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 原软件功能对照补齐页：位置历史、地点围栏、隐私区、假位置修正、
 * 电量提醒、设备状态、个人空间、通知设置、共享时长/精度、群管理、
 * 头像昵称。全部接自有服务器（[ParityClient]），载荷本机加密后上送，
 * 服务器只存密文。每个按钮都有反馈，失败中文提示可重试。
 *
 * 说明口径（与 FEATURE_PARITY.md 一致）：
 * - 「假位置」是原软件的地点错误定位点修正（忘记 Wi-Fi 误定位点），
 *   不是 GPS 伪造；本页按原义实现。
 * - 位置历史坐标仍是群密文，群密钥体系定版前只显示时间/设备与删除，
 *   不假装能画轨迹。
 */
@Composable
fun FeatureParityScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // 主页/群组页功能宫格下方「设置项目」宫格点图标直达：
    // 进页后自动滚动到该区段；null（点「更多功能」进）停在顶部。
    initialSection: MoreSection? = null,
) {
    val context = LocalContext.current
    val client = remember(context) { ParityClient(context.applicationContext) }
    val scope = rememberCoroutineScope()
    // 顶部「设置项目」图标框的滚动定位：scrollState 供点击图标时
    // animateScrollTo 到对应区段；sectionOffsets 记录各区段顶部
    // 坐标（见 sectionAnchor），selectedSection 高亮刚点过的图标。
    val scrollState = rememberScrollState()
    val sectionOffsets = remember { mutableStateMapOf<MoreSection, Int>() }
    var selectedSection by remember(initialSection) {
        mutableStateOf(initialSection)
    }
    // 直达区段只滚一次：加载完成（群组已判定，群管理才知道
    // 有没有群）且区段坐标已量好后滚动，之后刷新/用户滑动
    // 不再抢滚动位置。
    var initialScrollDone by remember(initialSection) { mutableStateOf(false) }

    var groups by remember { mutableStateOf<List<OwnGroup>>(emptyList()) }
    var selectedGroupId by remember { mutableStateOf<String?>(null) }
    var members by remember { mutableStateOf<List<OwnGroupMember>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }

    var places by remember { mutableStateOf<List<ParityRecord>>(emptyList()) }
    val borrowedStore = remember(context) {
        BorrowedStore(context.applicationContext)
    }
    var localFences by remember {
        mutableStateOf(borrowedStore.loadLocalFences())
    }
    var zones by remember { mutableStateOf<List<ParityRecord>>(emptyList()) }
    var falseLocations by remember { mutableStateOf<List<ParityRecord>>(emptyList()) }
    var history by remember { mutableStateOf<List<ParityHistoryRecord>>(emptyList()) }
    var statuses by remember { mutableStateOf<List<ParityDeviceStatus>>(emptyList()) }
    var summary by remember { mutableStateOf<PersonalSpaceSummary?>(null) }
    var batteryAlert by remember { mutableStateOf<ParityRecord?>(null) }
    var notificationSettings by remember { mutableStateOf<ParityRecord?>(null) }
    var sharingContract by remember { mutableStateOf<ParityRecord?>(null) }
    var personalSettings by remember { mutableStateOf<ParityRecord?>(null) }
    var blocklist by remember { mutableStateOf<ParityRecord?>(null) }

    fun show(text: String, isError: Boolean = false) {
        message = text
        messageIsError = isError
    }

    fun <T> unwrap(result: ParityResult<T>, onOk: (T) -> Unit) {
        when (result) {
            is ParityResult.Success -> onOk(result.data)
            is ParityResult.Failed -> show(result.message, isError = true)
        }
    }

    suspend fun refreshAll() {
        loading = true
        unwrap(client.listGroups()) { list ->
            groups = list
            if (selectedGroupId == null) selectedGroupId = list.firstOrNull()?.groupId
        }
        val gid = selectedGroupId
        if (gid != null) {
            unwrap(client.members(gid)) { members = it }
            unwrap(client.listRecords(ParityKind.PLACE, "group", gid)) { groupPlaces ->
                places = groupPlaces
            }
            unwrap(client.locationHistory(gid)) { history = it }
            unwrap(client.deviceStatuses(gid)) { statuses = it }
            unwrap(client.listRecords(ParityKind.SHARING_CONTRACT, "group", gid)) {
                sharingContract = it.firstOrNull()
            }
            unwrap(client.listRecords(ParityKind.BATTERY_ALERT, "group", gid)) {
                batteryAlert = it.firstOrNull()
            }
        }
        // 个人地点与群组地点合并展示（个人地点只有自己可见）
        unwrap(client.listRecords(ParityKind.PLACE, "personal")) { personalPlaces ->
            places = (places + personalPlaces).distinctBy { it.recordId }
        }
        unwrap(client.listRecords(ParityKind.PRIVACY_ZONE, "personal")) { zones = it }
        unwrap(client.listRecords(ParityKind.FALSE_LOCATION, "personal")) {
            falseLocations = it
        }
        unwrap(client.listRecords(ParityKind.NOTIFICATION_SETTINGS, "personal")) {
            notificationSettings = it.firstOrNull()
            // 通知开关播种：本机还没显式设置过的项用服务器保存值
            // （换机/重装恢复）；本机已拨动的以本机为准不覆盖。
            val payload = notificationSettings?.payload
            if (payload != null) {
                NotificationChannelPrefs.seedFromServer(
                    context.applicationContext,
                    NotificationCategory.entries
                        .filter { payload.containsKey(it.key) }
                        .associate { category ->
                            category.key to
                                payload.parityBoolean(category.key, true)
                        },
                )
            }
        }
        unwrap(client.listRecords(ParityKind.PERSONAL_SPACE_SETTINGS, "personal")) {
            personalSettings = it.firstOrNull()
        }
        unwrap(client.listRecords(ParityKind.BLOCKLIST, "personal")) {
            blocklist = it.firstOrNull()
        }
        unwrap(client.personalSpaceSummary()) { summary = it }
        localFences = borrowedStore.loadLocalFences()
        loading = false
    }

    LaunchedEffect(Unit) { refreshAll() }
    LaunchedEffect(selectedGroupId) {
        if (!loading && selectedGroupId != null) refreshAll()
    }

    fun runBusy(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } finally {
                busy = false
            }
        }
    }

    val gid = selectedGroupId
    val selectedGroup = groups.firstOrNull { it.groupId == gid }
    val isOwner = selectedGroup?.role == "owner"

    // 区段锚点：记录区段顶部在整页中的坐标。positionInParent 含
    // 当前滚动偏移，加回 scrollState.value 后与滚动位置无关；
    // 页面顶部 24dp 内边距让滚到的区段标题不贴屏幕顶。
    // 只写不读（点击时才读），不触发重组；值没变不重复写。
    fun Modifier.sectionAnchor(section: MoreSection): Modifier =
        onGloballyPositioned { coordinates ->
            val top = coordinates.positionInParent().y.toInt() +
                scrollState.value
            if (sectionOffsets[section] != top) {
                sectionOffsets[section] = top
            }
        }

    // 点顶部图标直达对应设置区段（同一页滚动定位，不跳路由，
    // 区段内容与原有设置完全一致）。群管理区没群组时不存在，
    // 不做死点击：提示并定位到「选择群组」。
    fun scrollToSection(section: MoreSection) {
        if (section == MoreSection.GROUP_MANAGE &&
            (gid == null || selectedGroup == null)
        ) {
            show(
                "群管理要先加入群组：先在「选择群组」创建或用邀请码加入，" +
                    "再回来管理成员。",
                isError = true,
            )
            selectedSection = MoreSection.GROUP_SELECT
            sectionOffsets[MoreSection.GROUP_SELECT]?.let { target ->
                scope.launch {
                    scrollState.animateScrollTo(target.coerceAtLeast(0))
                }
            }
            return
        }
        val target = sectionOffsets[section]
        if (target == null) {
            show("「${section.label}」还在加载，稍等一下再点。", isError = true)
            return
        }
        selectedSection = section
        scope.launch { scrollState.animateScrollTo(target.coerceAtLeast(0)) }
    }

    LaunchedEffect(initialSection, loading) {
        val section = initialSection ?: return@LaunchedEffect
        if (loading || initialScrollDone) return@LaunchedEffect
        // 等区段完成布局量到坐标（群管理无群组时落到选择群组）。
        var attempts = 0
        while (sectionOffsets[section] == null &&
            !(section == MoreSection.GROUP_MANAGE &&
                sectionOffsets[MoreSection.GROUP_SELECT] != null) &&
            attempts < 20
        ) {
            delay(50)
            attempts++
        }
        initialScrollDone = true
        scrollToSection(section)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("← 返回", fontSize = 15.sp)
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { runBusy { refreshAll(); show("已刷新") } },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (loading) "刷新中…" else "刷新") }
        }
        Text(
            text = "更多功能",
            style = MaterialTheme.typography.h5.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "位置历史、地点围栏、隐私区、电量提醒、设备状态、个人空间、" +
                "通知与共享设置都在自己的服务器上；坐标与设置在本机加密后上送，" +
                "服务器只存密文。",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        if (loading) {
            Spacer(Modifier.height(16.dp))
            CircularProgressIndicator(color = AppColors.accentDark)
        }
        message?.let { text ->
            Spacer(Modifier.height(12.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.body2,
                color = if (messageIsError) {
                    MaterialTheme.colors.error
                } else {
                    AppColors.accentDark
                },
            )
        }

        // 设置项目宫格：与主页功能宫格下方同一组件，本页顶部
        // 保留一份，点图标滚动直达下方对应设置区段；
        // 从主页点图标进来时已自动滚到该区段并高亮。
        Spacer(Modifier.height(16.dp))
        MoreSettingsGridBox(
            selectedSection = selectedSection,
            onSectionClick = { section -> scrollToSection(section) },
        )

        Spacer(Modifier.height(12.dp))
        SectionCard(
            title = "选择群组",
            modifier = Modifier.sectionAnchor(MoreSection.GROUP_SELECT),
        ) {
            if (groups.isEmpty()) {
                Text(
                    "还没有群组：先到「群组」页创建或用邀请码加入；" +
                        "个人地点、隐私区、通知设置不依赖群组，可直接在下面用。",
                    style = MaterialTheme.typography.body2,
                )
            } else {
                groups.forEach { group ->
                    ChoiceRow(
                        label = group.name + if (group.role == "owner") "（群主）" else "",
                        selected = group.groupId == selectedGroupId,
                        onClick = { selectedGroupId = group.groupId },
                    )
                }
            }
        }

        // ---------------- 位置历史 ----------------
        Spacer(Modifier.height(12.dp))
        SectionCard(
            title = "位置历史",
            modifier = Modifier.sectionAnchor(MoreSection.HISTORY),
        ) {
            if (gid == null) {
                Text("加入群组后，这里显示群内位置上报历史。", style = MaterialTheme.typography.body2)
            } else if (history.isEmpty()) {
                Text(
                    "这个群还没有位置上报记录。成员开启位置共享后，记录会出现在这里。",
                    style = MaterialTheme.typography.body2,
                )
            } else {
                Text(
                    "共 ${history.size} 条（最近在前）。坐标是群密文，群密钥接通前" +
                        "只显示时间和设备，不画假轨迹。",
                    style = MaterialTheme.typography.body2,
                )
                history.take(20).forEach { rec ->
                    val name = members.firstOrNull { it.deviceId == rec.deviceId }
                        ?.displayName ?: rec.deviceId.take(12)
                    Text(
                        "· $name  ${formatTime(rec.capturedAtMs)}",
                        style = MaterialTheme.typography.body2,
                    )
                }
            }
            if (gid != null) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        runBusy {
                            unwrap(client.deleteLocationHistory(gid)) { deleted ->
                                show("已删除我的 $deleted 条位置历史")
                            }
                            refreshAll()
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("删除我的位置历史") }
            }
        }

        // ---------------- 地点围栏 ----------------
        Spacer(Modifier.height(12.dp))
        PlaceSection(
            modifier = Modifier.sectionAnchor(MoreSection.FENCE),
            places = places,
            pendingFences = localFences.filter { local ->
                local.pendingSync &&
                    places.none { it.recordId == local.recordId }
            },
            hasGroup = gid != null,
            busy = busy,
            myDeviceId = client.myDeviceId(),
            groups = groups,
            onLoadMembers = { groupId ->
                when (val result = client.members(groupId)) {
                    is ParityResult.Success -> result.data
                    is ParityResult.Failed ->
                        throw IllegalStateException(result.message)
                }
            },
            onSaveFence = { draft ->
                runBusy {
                    // 编辑已有群组围栏时沿用它原来的群组，不因页面当前
                    // 选中的群不同而把围栏挪到别的群。
                    val fenceGroupId = draft.groupId ?: gid
                    val scopeType =
                        if (draft.scopeType == "group" &&
                            fenceGroupId != null
                        ) {
                            "group"
                        } else {
                            "personal"
                        }
                    val existingId = draft.recordId
                        .takeIf { it.isNotBlank() && !it.startsWith("local-") }
                    when (
                        val result = client.upsertRecord(
                            ParityKind.PLACE,
                            scopeType,
                            if (scopeType == "group") fenceGroupId else null,
                            FencePayload.toPayload(draft),
                            recordId = existingId,
                        )
                    ) {
                        is ParityResult.Success -> {
                            // 服务器 + 本机缓存双存；旧的待同步临时条目清掉。
                            if (draft.recordId.isNotBlank() &&
                                draft.recordId != result.data.recordId
                            ) {
                                borrowedStore.removeLocalFence(draft.recordId)
                            }
                            borrowedStore.upsertLocalFence(
                                draft.copy(
                                    recordId = result.data.recordId,
                                    scopeType = scopeType,
                                    groupId = if (scopeType == "group") {
                                        fenceGroupId
                                    } else {
                                        null
                                    },
                                    pendingSync = false,
                                ),
                            )
                            show("围栏「${draft.name}」已保存到自己的服务器和本机")
                        }
                        is ParityResult.Failed -> {
                            // 断网不丢：先存本机并标待同步，列表可重试。
                            val localId = draft.recordId.ifBlank {
                                "local-" + java.util.UUID.randomUUID()
                                    .toString().replace("-", "")
                            }
                            borrowedStore.upsertLocalFence(
                                draft.copy(
                                    recordId = localId,
                                    scopeType = scopeType,
                                    groupId = if (scopeType == "group") {
                                        fenceGroupId
                                    } else {
                                        null
                                    },
                                    pendingSync = true,
                                ),
                            )
                            show(
                                "围栏「${draft.name}」已先存本机，" +
                                    "同步服务器失败（${result.message}），" +
                                    "联网后在列表点「重试同步」。",
                                isError = true,
                            )
                        }
                    }
                    refreshAll()
                }
            },
            onDelete = { record ->
                runBusy {
                    unwrap(client.deleteRecord(record.recordId)) {
                        borrowedStore.removeLocalFence(record.recordId)
                        show("围栏已删除")
                    }
                    refreshAll()
                }
            },
            onDeletePending = { fence ->
                borrowedStore.removeLocalFence(fence.recordId)
                localFences = borrowedStore.loadLocalFences()
                show("待同步围栏「${fence.name}」已从本机删除")
            },
        )

        // ---------------- 安全与轨迹（阶段 G 借鉴开源） ----------------
        Spacer(Modifier.height(12.dp))
        BorrowedSafetyCard(
            groupId = gid,
            modifier = Modifier.sectionAnchor(MoreSection.SAFETY),
        )

        // ---------------- 隐私区 ----------------
        Spacer(Modifier.height(12.dp))
        PrivacyZoneSection(
            modifier = Modifier.sectionAnchor(MoreSection.PRIVACY_ZONE),
            zones = zones,
            busy = busy,
            onCreate = { name, lat, lng, radius, notifyOthers, zoneMessage, days ->
                runBusy {
                    val payload = buildJsonObject {
                        put("name", name); put("lat", lat); put("lng", lng)
                        put("radiusMeters", radius)
                        put("notifyOthersInZone", notifyOthers)
                        put("inZoneMessage", zoneMessage)
                    }
                    val expires = if (days > 0) {
                        System.currentTimeMillis() + days * 24L * 3600 * 1000
                    } else {
                        null
                    }
                    unwrap(
                        client.upsertRecord(
                            ParityKind.PRIVACY_ZONE, "personal", null, payload,
                            expiresAtMs = expires,
                        ),
                    ) { show("隐私区「$name」已保存，只有你自己能看到它的位置") }
                    refreshAll()
                }
            },
            onDelete = { record ->
                runBusy {
                    unwrap(client.deleteRecord(record.recordId)) { show("隐私区已删除") }
                    refreshAll()
                }
            },
        )

        // ---------------- 假位置修正 ----------------
        Spacer(Modifier.height(12.dp))
        FalseLocationSection(
            modifier = Modifier.sectionAnchor(MoreSection.FALSE_LOCATION),
            records = falseLocations,
            busy = busy,
            onCreate = { label, lat, lng ->
                runBusy {
                    val payload = buildJsonObject {
                        put("label", label); put("lat", lat); put("lng", lng)
                        put("forgotten", true)
                    }
                    unwrap(
                        client.upsertRecord(
                            ParityKind.FALSE_LOCATION, "personal", null, payload,
                        ),
                    ) { show("已记住这个错误定位点，之后判定地点进出时会忽略它") }
                    refreshAll()
                }
            },
            onDelete = { record ->
                runBusy {
                    unwrap(client.deleteRecord(record.recordId)) {
                        show("已取消忽略这个定位点")
                    }
                    refreshAll()
                }
            },
        )

        // ---------------- 电量提醒 + 设备状态 ----------------
        Spacer(Modifier.height(12.dp))
        SectionCard(
            title = "电量提醒与设备状态",
            modifier = Modifier.sectionAnchor(MoreSection.BATTERY),
        ) {
            var alertEnabled by remember(batteryAlert?.recordId) {
                mutableStateOf(batteryAlert?.payload.parityBoolean("enabled", true) ?: true)
            }
            var threshold by remember(batteryAlert?.recordId) {
                mutableStateOf(
                    (batteryAlert?.payload.parityInt("thresholdPercent") ?: 15).toString(),
                )
            }
            SwitchRow("成员低电量时提醒我", alertEnabled) { alertEnabled = it }
            OutlinedTextField(
                value = threshold,
                onValueChange = { threshold = it.filter { c -> c.isDigit() }.take(3) },
                label = { Text("低电量阈值（%，原软件默认 15）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton("保存电量提醒设置", busy) {
                if (gid == null) {
                    show("电量提醒按群设置，请先加入群组", isError = true)
                } else {
                    val value = threshold.toIntOrNull()
                    if (value == null || value !in 1..100) {
                        show("阈值请填 1 到 100 之间的数字", isError = true)
                    } else {
                        runBusy {
                            val payload = buildJsonObject {
                                put("enabled", alertEnabled)
                                put("thresholdPercent", value)
                            }
                            unwrap(
                                client.upsertRecord(
                                    ParityKind.BATTERY_ALERT, "group", gid, payload,
                                    recordId = batteryAlert?.recordId,
                                ),
                            ) { show("电量提醒设置已保存") }
                            refreshAll()
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("群成员设备状态", style = MaterialTheme.typography.subtitle2)
            if (gid == null) {
                Text("加入群组后显示成员电量与在线状态。", style = MaterialTheme.typography.body2)
            } else if (statuses.isEmpty()) {
                Text(
                    "还没有成员上报设备状态。点下面按钮先上报本机状态。",
                    style = MaterialTheme.typography.body2,
                )
            } else {
                statuses.forEach { st ->
                    val name = members.firstOrNull { it.deviceId == st.deviceId }
                        ?.displayName ?: st.deviceId.take(12)
                    val battery = st.batteryLevel?.let { "$it%" } ?: "电量未知"
                    val charging = when (st.isCharging) {
                        true -> "充电中"
                        false -> "未充电"
                        null -> ""
                    }
                    Text(
                        "· $name：$battery $charging ${statusLabel(st.statusType)}" +
                            (if (st.lowBattery) "（低电量）" else "") +
                            "  ${formatTime(st.reportedAtMs)}",
                        style = MaterialTheme.typography.body2,
                        color = if (st.lowBattery) {
                            MaterialTheme.colors.error
                        } else {
                            MaterialTheme.colors.onSurface
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    runBusy {
                        val (level, charging) = readBattery(context)
                        unwrap(
                            client.reportDeviceStatus(level, charging, "ACTIVE", null),
                        ) { show("本机设备状态已上报（电量 ${level ?: "未知"}%）") }
                        refreshAll()
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("上报本机设备状态") }
        }

        // ---------------- 个人空间 + 头像昵称 ----------------
        Spacer(Modifier.height(12.dp))
        SectionCard(
            title = "个人空间与头像昵称",
            modifier = Modifier.sectionAnchor(MoreSection.PROFILE),
        ) {
            val s = summary
            if (s == null) {
                Text("正在加载个人空间…", style = MaterialTheme.typography.body2)
            } else {
                Text(
                    "群组 ${s.groupCount} 个 · 地点 ${s.recordCounts["place"] ?: 0} 个 · " +
                        "隐私区 ${s.recordCounts["privacy-zone"] ?: 0} 个 · " +
                        "错误定位点 ${s.recordCounts["false-location"] ?: 0} 个",
                    style = MaterialTheme.typography.body2,
                )
            }
            var nickname by remember(summary?.deviceId, summary?.displayName) {
                mutableStateOf(summary?.displayName ?: "")
            }
            var avatarEmoji by remember(summary?.deviceId, summary?.avatarEmoji) {
                mutableStateOf(summary?.avatarEmoji ?: "")
            }
            var personalEnabled by remember(personalSettings?.recordId) {
                mutableStateOf(personalSettings?.payload.parityBoolean("enabled", true) ?: true)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it.take(64) },
                label = { Text("昵称（群成员能看到）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = avatarEmoji,
                onValueChange = { avatarEmoji = it.take(8) },
                label = { Text("头像（填一个表情符号，如 🦁）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            // 性别（第三十阶段C）：服务器已有值优先，否则用本机 GenderStore；
            // 保存时本机 + 服务器一起同步，群成员在成员列表能看到。
            var gender by remember(summary?.deviceId, summary?.gender) {
                mutableStateOf(
                    when (summary?.gender) {
                        Gender.MALE.wire -> Gender.MALE
                        Gender.FEMALE.wire -> Gender.FEMALE
                        Gender.UNSPECIFIED.wire -> Gender.UNSPECIFIED
                        else -> GenderStore(context.applicationContext).load()
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("性别", style = MaterialTheme.typography.body2)
            Spacer(Modifier.height(4.dp))
            Row {
                ChoiceChip("男", gender == Gender.MALE) { gender = Gender.MALE }
                ChoiceChip("女", gender == Gender.FEMALE) { gender = Gender.FEMALE }
                ChoiceChip("不设置", gender == Gender.UNSPECIFIED) {
                    gender = Gender.UNSPECIFIED
                }
            }
            Text(
                "性别会同步到服务器，同一群组的成员能看到；选「不设置」则不显示。",
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            )
            SwitchRow("启用个人空间（我的设备与个人地点）", personalEnabled) {
                personalEnabled = it
            }
            PrimaryButton("保存个人空间与资料", busy) {
                runBusy {
                    GenderStore(context.applicationContext).save(gender)
                    unwrap(
                        client.updateProfile(
                            nickname.ifBlank { null },
                            avatarEmoji.ifBlank { null },
                            summary?.avatarColor,
                            gender = gender.wire,
                        ),
                    ) { }
                    unwrap(
                        client.upsertRecord(
                            ParityKind.PERSONAL_SPACE_SETTINGS, "personal", null,
                            buildJsonObject { put("enabled", personalEnabled) },
                            recordId = personalSettings?.recordId,
                        ),
                    ) { show("个人空间与资料已保存") }
                    refreshAll()
                }
            }
        }

        // ---------------- 通知设置 ----------------
        // 逐项渠道开关：SOS/群聊/互通请求/到达离开/低电量/
        // 群组动态/隐私区/账号安全。拨动即落本机
        // NotificationChannelPrefs 立刻生效（关后该类不弹），
        // 「保存」再把同一份开关同步到自己的服务器作备份/换机种子。
        Spacer(Modifier.height(12.dp))
        SectionCard(
            title = "通知设置",
            modifier = Modifier.sectionAnchor(MoreSection.NOTIFICATIONS),
        ) {
            val p = notificationSettings?.payload
            var noticeStates by remember(notificationSettings?.recordId) {
                mutableStateOf(
                    NotificationCategory.entries.associateWith { category ->
                        // 本机显式值优先；没有再认服务器保存值；都没有默认开。
                        if (NotificationChannelPrefs.hasExplicit(
                                context.applicationContext, category,
                            )
                        ) {
                            NotificationChannelPrefs.isEnabled(
                                context.applicationContext, category,
                            )
                        } else {
                            p.parityBoolean(category.key, true)
                        }
                    },
                )
            }
            var grouping by remember(notificationSettings?.recordId) {
                mutableStateOf(p.parityBoolean("grouping", false))
            }
            Text(
                "逐项开关，拨动立刻生效：关掉哪类，哪类就不再弹通知" +
                    "（事件仍进应用内列表）。共享进行中、自动执行、" +
                    "轨迹记录的常驻提示是防静默共享的铁律，不在此关闭。",
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            )
            NotificationCategory.entries.forEach { category ->
                SwitchRow(
                    label = category.title,
                    checked = noticeStates[category] ?: true,
                    subtitle = category.subtitle,
                ) { enabled ->
                    noticeStates = noticeStates + (category to enabled)
                    NotificationChannelPrefs.setEnabled(
                        context.applicationContext, category, enabled,
                    )
                    show(
                        if (enabled) {
                            "「${category.title}」已打开，立刻生效；" +
                                "点保存同步到服务器"
                        } else {
                            "「${category.title}」已关闭，立刻生效，" +
                                "该类通知不再弹出；点保存同步到服务器"
                        },
                    )
                }
            }
            // 出圈警报铃：开关/音量/试听直写本机 FenceAlarmPrefs
            // 立刻生效（不进服务器通知设置备份，换机恢复默认
            // 开+80）。关后出圈只弹通知不响铃；进圈不响铃。
            var fenceAlarmEnabled by remember {
                mutableStateOf(
                    FenceAlarmPrefs.isEnabled(context.applicationContext),
                )
            }
            var fenceAlarmVolume by remember {
                mutableStateOf(
                    FenceAlarmPrefs.volumePercent(
                        context.applicationContext,
                    ).toFloat(),
                )
            }
            val fenceAlarmPlaying by FenceAlarmPrefs.playing.collectAsState()
            SwitchRow(
                label = "出圈警报铃",
                checked = fenceAlarmEnabled,
                subtitle = "自己或家人离开地点围栏时响铃提醒" +
                    "（默认开，最长响 30 秒自动停）；" +
                    "关后只弹通知不响铃，进圈不响铃。",
            ) { enabled ->
                fenceAlarmEnabled = enabled
                FenceAlarmPrefs.setEnabled(context.applicationContext, enabled)
                show(
                    if (enabled) {
                        "出圈警报铃已打开，立刻生效"
                    } else {
                        "出圈警报铃已关闭，出圈只弹通知不响铃"
                    },
                )
            }
            Text(
                "警报音量 ${fenceAlarmVolume.toInt()}%",
                style = MaterialTheme.typography.body2,
            )
            Slider(
                value = fenceAlarmVolume,
                onValueChange = { value ->
                    fenceAlarmVolume = value
                    FenceAlarmPrefs.setVolumePercent(
                        context.applicationContext, value.toInt(),
                    )
                },
                valueRange = 0f..100f,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = {
                    if (fenceAlarmPlaying) {
                        FenceAlarmPrefs.stop()
                    } else if (!FenceAlarmPrefs.preview(
                            context.applicationContext,
                        )
                    ) {
                        show("试听没响起来：系统闹钟铃声不可用", isError = true)
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    if (fenceAlarmPlaying) {
                        "停止试听"
                    } else {
                        "试听警报铃（最长 30 秒自动停）"
                    },
                )
            }
            SwitchRow("通知分组合并", grouping) { grouping = it }
            PrimaryButton("保存通知设置", busy) {
                runBusy {
                    val payload = buildJsonObject {
                        NotificationCategory.entries.forEach { category ->
                            put(category.key, noticeStates[category] ?: true)
                        }
                        put("grouping", grouping)
                    }
                    unwrap(
                        client.upsertRecord(
                            ParityKind.NOTIFICATION_SETTINGS, "personal", null, payload,
                            recordId = notificationSettings?.recordId,
                        ),
                    ) { show("通知设置已保存到自己的服务器") }
                    refreshAll()
                }
            }
        }

        // ---------------- 共享时长 / 精度 ----------------
        Spacer(Modifier.height(12.dp))
        SharingSection(
            modifier = Modifier.sectionAnchor(MoreSection.SHARING),
            contract = sharingContract,
            hasGroup = gid != null,
            busy = busy,
            onSave = { payload ->
                if (gid == null) {
                    show("共享设置按群保存，请先加入群组", isError = true)
                } else {
                    runBusy {
                        unwrap(
                            client.upsertRecord(
                                ParityKind.SHARING_CONTRACT, "group", gid, payload,
                                recordId = sharingContract?.recordId,
                            ),
                        ) { show("共享时长与精度设置已保存") }
                        refreshAll()
                    }
                }
            },
        )

        // ---------------- 互通功能共享开关 ----------------
        // 与长期授权同一数据源：开关直写 StandingGrantRepository，
        // 长期授权管理读同一份记录，两处同步；关后对方请求该项
        // 不再自动共享，直接静默拒绝不弹窗（见 SharingFeatureSwitches）。
        Spacer(Modifier.height(12.dp))
        FeatureSharingSection(
            modifier = Modifier.sectionAnchor(MoreSection.FEATURE_SHARING),
            members = members,
            onMessage = { text, isError -> show(text, isError) },
        )

        // ---------------- 群管理 + 拉黑 ----------------
        if (gid != null && selectedGroup != null) {
            Spacer(Modifier.height(12.dp))
            GroupManageSection(
                modifier = Modifier.sectionAnchor(MoreSection.GROUP_MANAGE),
                group = selectedGroup,
                members = members,
                isOwner = isOwner,
                busy = busy,
                blockedIds = blocklist?.payload.parityString("blockedDeviceIds")
                    ?.split(",")?.filter { it.isNotBlank() }?.toSet().orEmpty(),
                onRename = { name ->
                    runBusy {
                        unwrap(client.renameGroup(gid, name)) { show("群名已改为「$name」") }
                        refreshAll()
                    }
                },
                onRegenerateInvite = { onCode ->
                    runBusy {
                        unwrap(client.regenerateInvite(gid)) { code ->
                            onCode(code)
                            show("新邀请码已生成，旧邀请码已失效")
                        }
                    }
                },
                onRemoveMember = { member ->
                    runBusy {
                        unwrap(client.removeMember(gid, member.deviceId)) {
                            show("已把 ${member.displayName ?: "该成员"} 移出群组")
                        }
                        refreshAll()
                    }
                },
                onDeleteGroup = {
                    runBusy {
                        unwrap(client.deleteGroup(gid)) {
                            selectedGroupId = null
                            show("群组已删除，群内地点与位置记录一并清除")
                        }
                        refreshAll()
                    }
                },
                onToggleBlock = { member, blocked ->
                    runBusy {
                        val current = blocklist?.payload.parityString("blockedDeviceIds")
                            ?.split(",")?.filter { it.isNotBlank() }?.toMutableSet()
                            ?: mutableSetOf()
                        if (blocked) current.remove(member.deviceId)
                        else current.add(member.deviceId)
                        val payload = buildJsonObject {
                            put("blockedDeviceIds", current.joinToString(","))
                        }
                        unwrap(
                            client.upsertRecord(
                                ParityKind.BLOCKLIST, "personal", null, payload,
                                recordId = blocklist?.recordId,
                            ),
                        ) {
                            show(
                                if (blocked) "已解除拉黑" else "已拉黑，对方不能再向你发起绑定/互通",
                            )
                        }
                        refreshAll()
                    }
                },
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------ sections

@Composable
private fun PlaceSection(
    modifier: Modifier = Modifier,
    places: List<ParityRecord>,
    pendingFences: List<PlaceFence>,
    hasGroup: Boolean,
    busy: Boolean,
    myDeviceId: String,
    groups: List<OwnGroup> = emptyList(),
    onLoadMembers: suspend (String) -> List<OwnGroupMember> =
        { emptyList() },
    onSaveFence: (PlaceFence) -> Unit,
    onDelete: (ParityRecord) -> Unit,
    onDeletePending: (PlaceFence) -> Unit,
) {
    var editorInitial by remember { mutableStateOf<PlaceFence?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var editorStartPolygon by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PlaceFence?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingRecord by remember { mutableStateOf<ParityRecord?>(null) }
    var deletingPending by remember { mutableStateOf<PlaceFence?>(null) }
    var showManualForm by remember { mutableStateOf(false) }

    if (editorOpen) {
        FenceMapEditorDialog(
            initial = editorInitial,
            hasGroup = hasGroup,
            startWithPolygon = editorStartPolygon,
            groups = groups,
            onLoadMembers = onLoadMembers,
            onDismiss = { editorOpen = false },
            onSave = { draft ->
                editorOpen = false
                onSaveFence(draft)
            },
        )
    }
    renaming?.let { fence ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("给围栏改名") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(64) },
                    label = { Text("围栏名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val newName = renameText.trim()
                        renaming = null
                        if (newName.isNotBlank() && newName != fence.name) {
                            onSaveFence(fence.copy(name = newName))
                        }
                    },
                    enabled = renameText.isNotBlank() && !busy,
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text("取消") }
            },
        )
    }
    deletingRecord?.let { record ->
        val fenceName = FencePayload.fromRecord(record)?.name ?: "这个围栏"
        AlertDialog(
            onDismissRequest = { deletingRecord = null },
            title = { Text("删除围栏？") },
            text = {
                Text(
                    "将删除「$fenceName」，服务器和本机记录一并清除，" +
                        "之后到达/离开不再提醒。此操作不能撤销。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deletingRecord = null
                    onDelete(record)
                }) {
                    Text("确定删除", color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingRecord = null }) {
                    Text("取消")
                }
            },
        )
    }
    deletingPending?.let { fence ->
        AlertDialog(
            onDismissRequest = { deletingPending = null },
            title = { Text("删除待同步围栏？") },
            text = {
                Text(
                    "「${fence.name}」还没同步到服务器，" +
                        "删除后本机记录一并清除。此操作不能撤销。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deletingPending = null
                    onDeletePending(fence)
                }) {
                    Text("确定删除", color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingPending = null }) {
                    Text("取消")
                }
            },
        )
    }

    SectionCard(title = "地点围栏（到达 / 离开提醒）", modifier = modifier) {
        Text(
            "直接在地图上标记：点地图放标记点、调半径，或手指描出" +
                "多边形范围。围栏存自己的服务器和本机，位置共享时" +
                "自动检测进出并提醒家人。",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        Spacer(Modifier.height(8.dp))
        Row {
            PrimaryButton(
                text = "在地图上标记",
                busy = busy,
                modifier = Modifier.weight(1f),
            ) {
                editorInitial = null
                editorStartPolygon = false
                editorOpen = true
            }
            Spacer(Modifier.padding(horizontal = 4.dp))
            OutlinedButton(
                onClick = {
                    editorInitial = null
                    editorStartPolygon = true
                    editorOpen = true
                },
                enabled = !busy,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("手动画围栏") }
        }
        Spacer(Modifier.height(8.dp))

        if (places.isEmpty() && pendingFences.isEmpty()) {
            Text(
                "还没有围栏。点上面按钮在地图上给家、公司、学校" +
                    "画一个范围。",
                style = MaterialTheme.typography.body2,
            )
        }
        places.forEach { rec ->
            val fence = FencePayload.fromRecord(rec)
            val scope = if (rec.scopeType == "group") "群组围栏" else "个人围栏"
            val mine = rec.ownerDeviceId == myDeviceId
            if (fence == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "· 未命名地点（$scope）",
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.weight(1f),
                    )
                    if (mine) {
                        TextButton(
                            onClick = { deletingRecord = rec },
                            enabled = !busy,
                        ) { Text("删除") }
                    }
                }
                Text(
                    "  这条记录在本机解不开（可能是家人设备创建的），" +
                        "群密钥接通后才能显示详情。",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "· ${fence.name}（$scope，${fence.shapeText()}）",
                            style = MaterialTheme.typography.body2,
                        )
                        Text(
                            "  " + listOfNotNull(
                                fence.watchText(),
                                if (fence.notifyOnEnter) "到达提醒" else null,
                                if (fence.notifyOnExit) "离开提醒" else null,
                                if (!fence.notifyOnEnter &&
                                    !fence.notifyOnExit
                                ) {
                                    "提醒已关"
                                } else {
                                    null
                                },
                                if (!fence.enabled) "已关闭" else null,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.65f),
                        )
                    }
                    if (mine) {
                        Switch(
                            checked = fence.enabled,
                            onCheckedChange = { enabled ->
                                onSaveFence(fence.copy(enabled = enabled))
                            },
                            enabled = !busy,
                        )
                    }
                }
                if (mine) {
                    Row {
                        TextButton(
                            onClick = {
                                renameText = fence.name
                                renaming = fence
                            },
                            enabled = !busy,
                        ) { Text("改名") }
                        TextButton(
                            onClick = {
                                editorInitial = fence
                                editorStartPolygon =
                                    fence.shape ==
                                    app.paralino.android.interop.borrowed
                                        .FenceShape.POLYGON
                                editorOpen = true
                            },
                            enabled = !busy,
                        ) { Text("地图编辑") }
                        TextButton(
                            onClick = { deletingRecord = rec },
                            enabled = !busy,
                        ) {
                            Text(
                                "删除",
                                color = MaterialTheme.colors.error,
                            )
                        }
                    }
                }
            }
        }
        pendingFences.forEach { fence ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "· ${fence.name}（${fence.shapeText()}）",
                        style = MaterialTheme.typography.body2,
                    )
                    Text(
                        "  ${fence.watchText()} · 已存本机，待同步到服务器",
                        style = MaterialTheme.typography.body2,
                        color = AppColors.accentDark,
                    )
                }
                Switch(
                    checked = fence.enabled,
                    onCheckedChange = { enabled ->
                        onSaveFence(fence.copy(enabled = enabled))
                    },
                    enabled = !busy,
                )
            }
            Row {
                TextButton(
                    onClick = { onSaveFence(fence) },
                    enabled = !busy,
                ) { Text("重试同步") }
                TextButton(
                    onClick = {
                        renameText = fence.name
                        renaming = fence
                    },
                    enabled = !busy,
                ) { Text("改名") }
                TextButton(
                    onClick = {
                        editorInitial = fence
                        editorStartPolygon =
                            fence.shape ==
                            app.paralino.android.interop.borrowed
                                .FenceShape.POLYGON
                        editorOpen = true
                    },
                    enabled = !busy,
                ) { Text("地图编辑") }
                TextButton(
                    onClick = { deletingPending = fence },
                    enabled = !busy,
                ) {
                    Text("删除", color = MaterialTheme.colors.error)
                }
            }
        }

        // 备用：手动填写经纬度（地图打不开时也能建圆形围栏）
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { showManualForm = !showManualForm }) {
            Text(
                if (showManualForm) {
                    "收起手动填写"
                } else {
                    "手动填写经纬度（备用）"
                },
            )
        }
        if (showManualForm) {
            var name by remember { mutableStateOf("") }
            var lat by remember { mutableStateOf("") }
            var lng by remember { mutableStateOf("") }
            var radius by remember { mutableStateOf("200") }
            var groupScope by remember { mutableStateOf(false) }
            var notifyEnter by remember { mutableStateOf(true) }
            var notifyExit by remember { mutableStateOf(true) }
            var formError by remember { mutableStateOf<String?>(null) }
            OutlinedTextField(
                name,
                { name = it.take(64) },
                label = { Text("地点名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                OutlinedTextField(
                    lat,
                    { lat = it },
                    label = { Text("纬度") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
                OutlinedTextField(
                    lng,
                    { lng = it },
                    label = { Text("经度") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                radius,
                { radius = it.filter { c -> c.isDigit() }.take(6) },
                label = { Text("半径（米）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (hasGroup) {
                SwitchRow("群组围栏（成员都能看到）", groupScope) {
                    groupScope = it
                }
            }
            SwitchRow("到达时提醒", notifyEnter) { notifyEnter = it }
            SwitchRow("离开时提醒", notifyExit) { notifyExit = it }
            formError?.let {
                Text(
                    it,
                    color = MaterialTheme.colors.error,
                    style = MaterialTheme.typography.body2,
                )
            }
            PrimaryButton("添加地点", busy) {
                val la = lat.toDoubleOrNull()
                val ln = lng.toDoubleOrNull()
                val r = radius.toIntOrNull()
                formError = when {
                    name.isBlank() -> "请填地点名称"
                    la == null || la !in -90.0..90.0 ->
                        "纬度请填 -90 到 90 之间的数字"
                    ln == null || ln !in -180.0..180.0 ->
                        "经度请填 -180 到 180 之间的数字"
                    r == null || r !in 10..100000 ->
                        "半径请填 10 到 100000 米"
                    else -> null
                }
                if (formError == null) {
                    onSaveFence(
                        PlaceFence(
                            recordId = "",
                            name = name.trim(),
                            lat = la!!,
                            lng = ln!!,
                            radiusMeters = r!!,
                            notifyOnEnter = notifyEnter,
                            notifyOnExit = notifyExit,
                            enabled = true,
                            scopeType = if (groupScope && hasGroup) {
                                "group"
                            } else {
                                "personal"
                            },
                        ),
                    )
                    name = ""; lat = ""; lng = ""
                }
            }
        }
    }
}

@Composable
private fun PrivacyZoneSection(
    modifier: Modifier = Modifier,
    zones: List<ParityRecord>,
    busy: Boolean,
    onCreate: (String, Double, Double, Int, Boolean, String, Int) -> Unit,
    onDelete: (ParityRecord) -> Unit,
) {
    SectionCard(title = "隐私区", modifier = modifier) {
        Text(
            "进入隐私区后，家人只会看到你预设的提示语，看不到你的准确位置。" +
                "隐私区位置只有你自己能看到。",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        zones.forEach { rec ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "· ${rec.payload.parityString("name") ?: "未命名隐私区"}" +
                        (rec.expiresAtMs?.let { "（到期 ${formatTime(it)}）" } ?: "（长期）"),
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onDelete(rec) }, enabled = !busy) { Text("删除") }
            }
        }
        var name by remember { mutableStateOf("") }
        var lat by remember { mutableStateOf("") }
        var lng by remember { mutableStateOf("") }
        var radius by remember { mutableStateOf("300") }
        var notifyOthers by remember { mutableStateOf(false) }
        var zoneMessage by remember { mutableStateOf("在隐私区内") }
        var days by remember { mutableStateOf("0") }
        var formError by remember { mutableStateOf<String?>(null) }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(name, { name = it.take(64) }, label = { Text("隐私区名称") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            OutlinedTextField(lat, { lat = it }, label = { Text("纬度") },
                singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.padding(horizontal = 4.dp))
            OutlinedTextField(lng, { lng = it }, label = { Text("经度") },
                singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(radius, { radius = it.filter { c -> c.isDigit() }.take(6) },
            label = { Text("半径（米）") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(zoneMessage, { zoneMessage = it.take(64) },
            label = { Text("家人看到的提示语") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(days, { days = it.filter { c -> c.isDigit() }.take(4) },
            label = { Text("有效天数（0 = 长期）") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        SwitchRow("进入隐私区时通知家人", notifyOthers) { notifyOthers = it }
        formError?.let {
            Text(it, color = MaterialTheme.colors.error,
                style = MaterialTheme.typography.body2)
        }
        PrimaryButton("添加隐私区", busy) {
            val la = lat.toDoubleOrNull()
            val ln = lng.toDoubleOrNull()
            val r = radius.toIntOrNull()
            formError = when {
                name.isBlank() -> "请填隐私区名称"
                la == null || la !in -90.0..90.0 -> "纬度请填 -90 到 90 之间的数字"
                ln == null || ln !in -180.0..180.0 -> "经度请填 -180 到 180 之间的数字"
                r == null || r !in 10..100000 -> "半径请填 10 到 100000 米"
                else -> null
            }
            if (formError == null) {
                onCreate(
                    name.trim(), la!!, ln!!, r!!, notifyOthers,
                    zoneMessage.ifBlank { "在隐私区内" }, days.toIntOrNull() ?: 0,
                )
                name = ""; lat = ""; lng = ""
            }
        }
    }
}

@Composable
private fun FalseLocationSection(
    modifier: Modifier = Modifier,
    records: List<ParityRecord>,
    busy: Boolean,
    onCreate: (String, Double, Double) -> Unit,
    onDelete: (ParityRecord) -> Unit,
) {
    SectionCard(title = "假位置修正（错误定位点）", modifier = modifier) {
        Text(
            "原软件的「假位置」指的是 Wi-Fi 等造成的错误定位点：" +
                "把误定位点记下来，之后判定到达/离开地点时会忽略它，" +
                "避免误报。不是伪造 GPS 位置。",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        records.forEach { rec ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "· ${rec.payload.parityString("label") ?: "错误定位点"}" +
                        "（${rec.payload.parityDouble("lat") ?: "?"}," +
                        " ${rec.payload.parityDouble("lng") ?: "?"}）",
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onDelete(rec) }, enabled = !busy) {
                    Text("取消忽略")
                }
            }
        }
        var label by remember { mutableStateOf("") }
        var lat by remember { mutableStateOf("") }
        var lng by remember { mutableStateOf("") }
        var formError by remember { mutableStateOf<String?>(null) }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(label, { label = it.take(64) },
            label = { Text("备注（如：家里 Wi-Fi 误定位到隔壁小区）") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            OutlinedTextField(lat, { lat = it }, label = { Text("错误点纬度") },
                singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.padding(horizontal = 4.dp))
            OutlinedTextField(lng, { lng = it }, label = { Text("错误点经度") },
                singleLine = true, modifier = Modifier.weight(1f))
        }
        formError?.let {
            Text(it, color = MaterialTheme.colors.error,
                style = MaterialTheme.typography.body2)
        }
        PrimaryButton("记住这个错误定位点", busy) {
            val la = lat.toDoubleOrNull()
            val ln = lng.toDoubleOrNull()
            formError = when {
                la == null || la !in -90.0..90.0 -> "纬度请填 -90 到 90 之间的数字"
                ln == null || ln !in -180.0..180.0 -> "经度请填 -180 到 180 之间的数字"
                else -> null
            }
            if (formError == null) {
                onCreate(label.ifBlank { "错误定位点" }, la!!, ln!!)
                label = ""; lat = ""; lng = ""
            }
        }
    }
}

@Composable
private fun SharingSection(
    modifier: Modifier = Modifier,
    contract: ParityRecord?,
    hasGroup: Boolean,
    busy: Boolean,
    onSave: (kotlinx.serialization.json.JsonObject) -> Unit,
) {
    SectionCard(title = "位置共享开关 / 时长 / 精度", modifier = modifier) {
        if (!hasGroup) {
            Text("加入群组后，按群设置共享开关、时长和精度。",
                style = MaterialTheme.typography.body2)
        }
        val p = contract?.payload
        var enabled by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("enabled", true))
        }
        var durationMinutes by remember(contract?.recordId) {
            mutableStateOf(p.parityInt("durationMinutes") ?: -1)
        }
        var approximateMeters by remember(contract?.recordId) {
            mutableStateOf(p.parityInt("approximateMeters") ?: 0)
        }
        var shareBattery by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("shareBattery", true))
        }
        var shareSpeed by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("shareSpeed", false))
        }
        var shareElevation by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("shareElevation", false))
        }
        var shareNetwork by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("shareNetwork", false))
        }
        var shareDeviceStatus by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("shareDeviceStatus", true))
        }
        var saveHistory by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("saveToHistory", true))
        }
        var notifyOthers by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("notifyOthers", false))
        }
        var realtime by remember(contract?.recordId) {
            mutableStateOf(p.parityBoolean("realtimeUpdates", false))
        }
        SwitchRow("向这个群共享我的位置", enabled) { enabled = it }
        Text("共享时长", style = MaterialTheme.typography.subtitle2)
        listOf(
            15 to "15 分钟", 60 to "1 小时", 240 to "4 小时", 480 to "8 小时",
            1440 to "1 天", 10080 to "7 天", 43200 to "30 天", -1 to "长期",
        ).chunked(4).forEach { row ->
            Row {
                row.forEach { (minutes, label) ->
                    ChoiceChip(label, durationMinutes == minutes) {
                        durationMinutes = minutes
                    }
                }
            }
        }
        Text("位置精度（模糊半径）", style = MaterialTheme.typography.subtitle2)
        listOf(
            0 to "精确", 500 to "约 500 米", 1000 to "约 1 公里",
            2000 to "约 2 公里", 5000 to "约 5 公里", 10000 to "约 10 公里",
        ).chunked(3).forEach { row ->
            Row {
                row.forEach { (meters, label) ->
                    ChoiceChip(label, approximateMeters == meters) {
                        approximateMeters = meters
                    }
                }
            }
        }
        SwitchRow("共享电量", shareBattery) { shareBattery = it }
        SwitchRow("共享速度", shareSpeed) { shareSpeed = it }
        SwitchRow("共享海拔", shareElevation) { shareElevation = it }
        SwitchRow("共享网络状态", shareNetwork) { shareNetwork = it }
        SwitchRow("共享设备状态", shareDeviceStatus) { shareDeviceStatus = it }
        SwitchRow("保存到位置历史", saveHistory) { saveHistory = it }
        SwitchRow("开始共享时通知家人", notifyOthers) { notifyOthers = it }
        SwitchRow("实时更新（更耗电）", realtime) { realtime = it }
        PrimaryButton("保存共享设置", busy) {
            onSave(
                buildJsonObject {
                    put("enabled", enabled)
                    put("durationMinutes", durationMinutes)
                    put("approximateMeters", approximateMeters)
                    put("shareBattery", shareBattery)
                    put("shareSpeed", shareSpeed)
                    put("shareElevation", shareElevation)
                    put("shareNetwork", shareNetwork)
                    put("shareDeviceStatus", shareDeviceStatus)
                    put("saveToHistory", saveHistory)
                    put("notifyOthers", notifyOthers)
                    put("realtimeUpdates", realtime)
                },
            )
        }
    }
}

/**
 * 互通功能共享开关（共享设置追加）：按人（对方设备）逐项开关
 * 十二项互通功能 + 保存开关，与长期授权逐项关闭同一数据源——
 * 开关直接读写 [StandingGrantRepository] 的长期授权记录，
 * 长期授权管理读同一份，任一处改另一处同步，不另存偏好。
 *
 * 拨动即保存落盘并同步 relay（同步失败如实提示，本机已生效）：
 * - 关掉一项：正在向对方共享的该项立刻停止；对方下次请求
 *   该项直接静默拒绝、不弹窗打扰本机，申请方明示对方已关闭
 *   （见 SharingFeatureSwitches）。已开的项对方请求直接查看，
 *   首次同意一次后永不弹窗（截屏系统确认除外）。
 * - 全部关掉 = 撤销该人的长期授权；已撤销/已过期时打开
 *   一项 = 只开通这一项重新生效，不恢复旧的全部项。
 * - 还没有授权记录的人不在此凭空创建：去长期授权管理/
 *   成员页开通，或对方请求时点同意开通，之后这里逐项关。
 * 「位置」项是互通位置查看授权；群位置共享另在上方按群设置。
 */
@Composable
private fun FeatureSharingSection(
    modifier: Modifier = Modifier,
    members: List<OwnGroupMember>,
    onMessage: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val repository = remember(context) {
        StandingGrantRepository(context.applicationContext)
    }
    val scope = rememberCoroutineScope()
    var grants by remember {
        mutableStateOf(
            runCatching { repository.listIssued() }.getOrDefault(emptyList()),
        )
    }
    var savingPeerId by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        grants = runCatching { repository.listIssued() }
            .getOrDefault(emptyList())
    }

    fun memberName(grant: StandingGrant): String =
        members.firstOrNull {
            it.deviceId == grant.granteeDeviceId ||
                grant.granteeDeviceId in it.deviceIds
        }?.displayName?.takeIf { it.isNotBlank() }
            ?: ("成员设备 ···" + grant.granteeDeviceId.takeLast(6))

    fun applyToggle(
        grant: StandingGrant,
        consentScope: ConsentScope?,
        enabled: Boolean,
        featureTitle: String,
    ) {
        if (savingPeerId != null) return
        val now = System.currentTimeMillis()
        val nextScopes = if (consentScope == null) {
            // 保存开关：功能集合不变（仅生效中可拨，见渲染处）。
            grant.scopes
        } else {
            SharingFeatureSwitches.nextScopes(grant, consentScope, enabled, now)
                ?: return
        }
        val wasActive = SharingFeatureSwitches.isActive(grant, now)
        if (!wasActive && nextScopes.isEmpty()) return
        savingPeerId = grant.granteeDeviceId
        scope.launch {
            val result = runCatching {
                val saved = withContext(Dispatchers.IO) {
                    if (nextScopes.isEmpty()) {
                        repository.revoke(grant.granteeDeviceId)
                    } else {
                        repository.save(
                            peerDeviceId = grant.granteeDeviceId,
                            scopes = nextScopes,
                            saveAllowed = if (consentScope == null) {
                                enabled
                            } else {
                                SharingFeatureSwitches.nextSaveAllowed(
                                    grant, now,
                                )
                            },
                            validity = grant.validity,
                            timeWindow = grant.allowedTimeWindow,
                        )
                    }
                }
                saved to saved?.let { repository.sync(it) }
            }
            savingPeerId = null
            refresh()
            result.onSuccess { (saved, sync) ->
                // 关掉的功能正在共享中：立刻停，不等会话自然结束。
                if (!enabled && consentScope != null) {
                    InteropSessionManager.stopSession(
                        grant.granteeDeviceId, consentScope,
                    )
                }
                if (nextScopes.isEmpty()) {
                    grant.scopes.forEach {
                        InteropSessionManager.stopSession(
                            grant.granteeDeviceId, it,
                        )
                    }
                }
                val syncFailMessage =
                    (sync as? StandingSyncResult.Failed)?.message
                onMessage(
                    when {
                        saved == null -> "当前没有生效中的长期授权。"
                        nextScopes.isEmpty() ->
                            "已全部关闭并撤销长期授权，立刻生效；" +
                                "以后对方请求直接静默拒绝、不弹窗打扰你，" +
                                "申请方会看到已关闭。" +
                                (syncFailMessage?.let {
                                    "本机已生效，" + it
                                } ?: "")
                        enabled ->
                            "「$featureTitle」已打开并保存，长期授权管理" +
                                "同步显示；对方请求该项直接开始、不弹窗" +
                                "（截屏/屏幕仍弹安卓系统确认，系统规则）。" +
                                (syncFailMessage?.let {
                                    "本机已生效，" + it
                                } ?: "")
                        else ->
                            "「$featureTitle」已关闭，立刻生效：正在共享" +
                                "的已停止，对方下次请求直接静默拒绝、" +
                                "不弹窗打扰你，申请方会看到已关闭。" +
                                "长期授权管理同步显示。" +
                                (syncFailMessage?.let {
                                    "本机已生效，" + it
                                } ?: "")
                    },
                    false,
                )
            }.onFailure { error ->
                onMessage(
                    "开关没保存成功，授权保持原样：" +
                        (error.message ?: error.javaClass.simpleName),
                    true,
                )
            }
        }
    }

    SectionCard(title = "互通功能共享开关（与长期授权同步）", modifier = modifier) {
        Text(
            "首次同意一次后永不弹窗：已开的项对方请求直接查看。" +
                "不想授权哪项就在这里关闭，关后对方请求直接静默" +
                "拒绝、不弹窗打扰你，申请方明示已关闭；正在共享的" +
                "立刻停止。开关与「长期授权管理」同一份记录、两处同步。" +
                "例外：截屏/屏幕每次仍弹安卓系统确认（系统规则）。" +
                "「位置」是互通位置查看授权，群位置共享在上方按群设置。",
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
        )
        if (grants.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                "还没有长期授权记录。先到「长期授权管理」或成员页" +
                    "开通，或对方首次请求时点同意开通（只弹这一次），" +
                    "之后就能在这里逐项关。",
                style = MaterialTheme.typography.body2,
            )
        }
        val now = System.currentTimeMillis()
        grants.forEach { grant ->
            val active = SharingFeatureSwitches.isActive(grant, now)
            val statusText = when {
                grant.revoked -> "已全部关闭（授权已撤销）"
                grant.isExpiredAt(now) -> "已过期，全部按关闭显示"
                else -> "生效中 · 已开 ${grant.scopes.size} 项"
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "${memberName(grant)} · $statusText",
                style = MaterialTheme.typography.subtitle2.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            if (!active) {
                Text(
                    "打开任意一项只开通这一项重新生效，不会恢复" +
                        "以前的全部项；保存开关重置为关。",
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
            }
            StandingGrant.STANDING_SCOPES.forEach { consentScope ->
                val feature = InteropFeature.fromWireName(consentScope.wireName)
                val title = feature?.title ?: consentScope.wireName
                SwitchRow(
                    label = title,
                    checked = SharingFeatureSwitches.isChecked(
                        grant, consentScope, now,
                    ),
                    subtitle = feature?.description,
                    enabled = savingPeerId == null,
                ) { enabled ->
                    applyToggle(grant, consentScope, enabled, title)
                }
            }
            SwitchRow(
                label = "允许对方保存到其手机",
                checked = active && grant.saveAllowed,
                subtitle = if (active) {
                    "与功能开关独立；关后对方只能看、不能保存。"
                } else {
                    "先打开任意一项功能生效后，才能开保存。"
                },
                enabled = active && savingPeerId == null,
            ) { enabled ->
                applyToggle(grant, null, enabled, "允许对方保存")
            }
            if (savingPeerId == grant.granteeDeviceId) {
                Text(
                    "保存中…",
                    style = MaterialTheme.typography.caption,
                    color = AppColors.accentDark,
                )
            }
        }
    }
}

@Composable
private fun GroupManageSection(
    modifier: Modifier = Modifier,
    group: OwnGroup,
    members: List<OwnGroupMember>,
    isOwner: Boolean,
    busy: Boolean,
    blockedIds: Set<String>,
    onRename: (String) -> Unit,
    onRegenerateInvite: ((String) -> Unit) -> Unit,
    onRemoveMember: (OwnGroupMember) -> Unit,
    onDeleteGroup: () -> Unit,
    onToggleBlock: (OwnGroupMember, Boolean) -> Unit,
) {
    SectionCard(title = "群管理与成员", modifier = modifier) {
        Text(
            "「${group.name}」共 ${members.size} 人" +
                if (isOwner) "，你是群主" else "，群主才能改名/换邀请码/移人/删群",
            style = MaterialTheme.typography.body2,
        )
        members.forEach { member ->
            val blocked = member.deviceId in blockedIds
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "· ${member.displayName ?: member.deviceId.take(12)}" +
                        (if (member.role == "owner") "（群主）" else "") +
                        (if (member.isMe) "（我）" else "") +
                        (if (blocked) "（已拉黑）" else ""),
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                if (!member.isMe) {
                    TextButton(
                        onClick = { onToggleBlock(member, blocked) },
                        enabled = !busy,
                    ) { Text(if (blocked) "解除拉黑" else "拉黑") }
                }
                if (isOwner && !member.isMe) {
                    TextButton(
                        onClick = { onRemoveMember(member) },
                        enabled = !busy,
                    ) { Text("移出") }
                }
            }
        }
        if (isOwner) {
            var newName by remember(group.groupId) { mutableStateOf(group.name) }
            var inviteCode by remember { mutableStateOf<String?>(null) }
            var confirmDelete by remember { mutableStateOf(false) }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(newName, { newName = it.take(64) },
                label = { Text("群组名称") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            PrimaryButton("保存群名", busy) {
                if (newName.isNotBlank()) onRename(newName.trim())
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { onRegenerateInvite { inviteCode = it } },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("重新生成邀请码（旧码失效）") }
            inviteCode?.let { code ->
                Text(
                    "新邀请码：$code（只显示这一次，请发给家人）",
                    style = MaterialTheme.typography.body1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = AppColors.accentDark,
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { confirmDelete = true },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("删除这个群组", color = MaterialTheme.colors.error) }
            if (confirmDelete) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text("删除群组？") },
                    text = {
                        Text("删除后邀请码、群内地点和位置记录都会清除，" +
                            "成员将不再能看到彼此位置。此操作不能撤销。")
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmDelete = false
                            onDeleteGroup()
                        }) { Text("确定删除") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDelete = false }) {
                            Text("取消")
                        }
                    },
                )
            }
        }
    }
}

// ------------------------------------------------------------ 设置项目框

/**
 * 设置区段，与「更多功能」页下方区段一一对应、顺序一致。
 * 主页/群组页功能宫格下方的「设置项目」宫格与本页顶部宫格
 * 共用同一组件（[MoreSettingsGridBox]）：主页点图标带区段名
 * 进本页直达滚动定位，本页点图标同页滚动（见 scrollToSection），
 * 区段本身仍是原有设置界面，不另建路由、不复制设置逻辑。
 */
enum class MoreSection(val label: String) {
    GROUP_SELECT("选择群组"),
    HISTORY("位置历史"),
    FENCE("地点围栏"),
    SAFETY("安全与轨迹"),
    PRIVACY_ZONE("隐私区"),
    FALSE_LOCATION("假位置修正"),
    BATTERY("电量提醒"),
    PROFILE("个人空间"),
    NOTIFICATIONS("通知设置"),
    SHARING("共享设置"),
    FEATURE_SHARING("互通开关"),
    GROUP_MANAGE("群管理"),
    ;

    companion object {
        /** 路由参数（枚举名）还原区段；无效/为空返回 null 停顶部。 */
        fun fromWireName(name: String?): MoreSection? =
            entries.firstOrNull { it.name == name }
    }
}

@Composable
private fun MoreSection.iconPainter(): Painter = when (this) {
    MoreSection.GROUP_SELECT -> CoreAppIcons.Groups.asPainterResource()
    MoreSection.HISTORY -> CoreAppIcons.TimelinePathWithPins.asPainterResource()
    MoreSection.FENCE -> CoreAppIcons.TargetCircles.asPainterResource()
    MoreSection.SAFETY -> CoreAppIcons.Security.asPainterResource()
    MoreSection.PRIVACY_ZONE -> CoreAppIcons.PrivacyZone.asPainterResource()
    MoreSection.FALSE_LOCATION ->
        CoreAppIcons.NotListedLocation.asPainterResource()
    MoreSection.BATTERY -> CoreAppIcons.BatteryFull.asPainterResource()
    MoreSection.PROFILE -> CoreAppIcons.AccountCircle.asPainterResource()
    MoreSection.NOTIFICATIONS ->
        CoreAppIcons.NotificationsActive.asPainterResource()
    MoreSection.SHARING -> CoreAppIcons.ShareLocation.asPainterResource()
    MoreSection.FEATURE_SHARING -> CoreAppIcons.FilterTune.asPainterResource()
    MoreSection.GROUP_MANAGE -> CoreAppIcons.Group.asPainterResource()
}

/**
 * 设置项目宫格：主页/群组页功能宫格下方与「更多功能」页顶部
 * 共用同一组件，样式与功能宫格一致——白玉洁白毛玻璃圆角框、
 * 4 列红色圆形图标 + 图标下小字，两框同宽同圆角同描边、
 * 上下间隔 12dp，整体成套。点任一图标直达对应设置区段；
 * 刚点过的图标变深玫红，回到顶部能看出上次去了哪项
 * （主页那份不传选中态，恒浅色）。
 */
@Composable
fun MoreSettingsGridBox(
    selectedSection: MoreSection?,
    onSectionClick: (MoreSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "设置项目",
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "点图标直达对应设置",
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
            )
        }
        Spacer(Modifier.height(6.dp))
        MoreSection.entries.chunked(4).forEach { rowSections ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                rowSections.forEach { section ->
                    MoreSettingsGridCell(
                        section = section,
                        selected = section == selectedSection,
                        modifier = Modifier.weight(1f),
                        onClick = { onSectionClick(section) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreSettingsGridCell(
    section: MoreSection,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = "打开${section.label}设置"
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MoreSectionGlassIcon(section = section, selected = selected)
        Spacer(Modifier.height(4.dp))
        Text(
            text = section.label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) {
                AppColors.accentDark
            } else {
                MaterialTheme.colors.onSurface
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/**
 * 红色圆形图标，与功能宫格 FeatureStateIcon 同一配色：
 * 未选中浅粉底 + 深玫红图标，已选中深玫红底 + 白图标，
 * 细描边 + 柔和阴影 + 顶部高光。
 * 不直接复用 FeatureStateIcon：它的深浅与无障碍文案是
 * 「未授权/已授权/使用中」的授权状态口径，套到设置导航会误报；
 * 这里只有未选中（浅色）/已选中（深玫红）两档。
 */
@Composable
private fun MoreSectionGlassIcon(section: MoreSection, selected: Boolean) {
    val glassBrush = if (selected) {
        Brush.linearGradient(
            colors = listOf(
                AppColors.accentDark,
                AppColors.accentDark.copy(alpha = 0.92f),
                Color(0xFF7A0E2E),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                AppColors.roseLight,
                AppColors.roseLight.copy(alpha = 0.85f),
                AppColors.accentLight.copy(alpha = 0.55f),
            ),
        )
    }
    Box(
        modifier = Modifier
            .size(38.dp)
            .shadow(
                elevation = 4.dp,
                shape = CircleShape,
                spotColor = AppColors.accentDark.copy(alpha = 0.30f),
            )
            .clip(CircleShape)
            .background(brush = glassBrush)
            .border(
                width = 1.dp,
                color = if (selected) {
                    Color.White.copy(alpha = 0.75f)
                } else {
                    AppColors.accent.copy(alpha = 0.45f)
                },
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.30f),
                            Color.White.copy(alpha = 0.08f),
                            Color.Transparent,
                        ),
                        startY = 0f,
                        endY = Float.POSITIVE_INFINITY,
                    ),
                ),
        )
        Icon(
            painter = section.iconPainter(),
            contentDescription = null,
            modifier = Modifier.size(21.dp),
            tint = if (selected) Color.White else AppColors.accentDark,
        )
    }
}

// ------------------------------------------------------------ small pieces

@Composable
private fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun PrimaryButton(
    text: String,
    busy: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = !busy,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            backgroundColor = AppColors.accentDark,
            contentColor = Color.White,
        ),
    ) { Text(text, fontSize = 15.sp) }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.body2)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) AppColors.accent.copy(alpha = 0.16f) else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.body1.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            ),
            modifier = Modifier.weight(1f),
        )
        if (selected) Text("已选", color = AppColors.accentDark)
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        style = MaterialTheme.typography.body2.copy(
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        ),
        color = if (selected) AppColors.accentDark else MaterialTheme.colors.onSurface,
        modifier = Modifier
            .padding(end = 8.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) AppColors.accent.copy(alpha = 0.18f) else Color.Transparent,
            )
            .border(
                1.dp,
                if (selected) AppColors.accent else MaterialTheme.colors.onSurface.copy(alpha = 0.3f),
                RoundedCornerShape(50),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

private fun statusLabel(statusType: String?): String = when (statusType) {
    "ACTIVE" -> "活跃"
    "IDLE" -> "空闲"
    "INACTIVE" -> "不活跃"
    "NOT_SHARING" -> "未共享"
    "GPS_OFF" -> "定位已关"
    "MISSING_PERMISSIONS" -> "缺权限"
    "BATTERY_SAVER_ON" -> "省电模式"
    "TOO_MANY_REQUESTS" -> "请求太频繁"
    "THROTTLING" -> "限流中"
    "ACTIVE_NO_LOCATION" -> "活跃但无位置"
    "IDLE_NO_LOCATION" -> "空闲且无位置"
    else -> statusType ?: ""
}

private fun formatTime(ms: Long?): String {
    if (ms == null || ms <= 0) return "时间未知"
    return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))
}

private fun readBattery(context: Context): Pair<Int?, Boolean?> {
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
