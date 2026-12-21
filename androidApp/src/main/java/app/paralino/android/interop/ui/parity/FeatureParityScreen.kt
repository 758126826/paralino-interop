package app.paralino.android.interop.ui.parity

import app.paralino.android.utils.L10n

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.NotificationManager
import android.os.BatteryManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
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
import app.paralino.android.interop.contact.AvatarChange
import app.paralino.android.interop.contact.ContactProfileStore
import app.paralino.android.interop.parity.BatteryAlertChecker
import app.paralino.android.interop.ui.contact.ContactAvatar
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import app.paralino.android.interop.parity.DeviceStatusReporter
import app.paralino.android.interop.parity.LocationPolicyStore
import app.paralino.android.interop.parity.OfflineQueue
import app.paralino.android.interop.parity.OfflineSync
import app.paralino.android.interop.parity.ParityClient
import app.paralino.android.interop.parity.readBattery
import app.paralino.android.interop.ui.borrowed.ElevationProfileChart
import app.paralino.android.interop.ui.borrowed.elevationSamples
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
import app.paralino.android.interop.notification.CategoryNotifiers
import app.paralino.android.interop.notification.FenceAlarmPrefs
import app.paralino.android.interop.notification.NotificationCategory
import app.paralino.android.interop.notification.NotificationChannelPrefs
import app.paralino.android.interop.ui.notification.QuietHoursCard
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.standing.SharingFeatureSwitches
import app.paralino.android.interop.standing.StandingGrant
import app.paralino.android.interop.standing.StandingGrantRepository
import app.paralino.android.interop.standing.StandingSyncResult
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.UnifiedRedIcon
import app.paralino.android.interop.ui.borrowed.BorrowedSafetyCard
import app.paralino.android.interop.ui.borrowed.FenceMapEditorDialog
import app.paralino.android.interop.ui.borrowed.MessageSosHistoryEntry
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 原软件功能对照补齐设置：位置历史、地点围栏、隐私区、假位置修正、
 * 电量提醒、设备状态、个人空间、通知设置、共享时长/精度、群管理、
 * 头像昵称。12 项各自独立成页（复用原有设置组件，一页只显示
 * 一项、标题即该项名），不再是「更多功能」长页往下翻找：
 * - 主页/群组页设置项目宫格点图标：带区段名直接进该项独立页，
 *   返回回主页/群组页，不经过「更多功能」页；
 * - 点「更多功能」进目录页（只有设置项目宫格），点图标进该项
 *   独立页，返回（页内返回键与系统返回键）回目录页。
 * 全部接自有服务器（[ParityClient]），载荷本机加密后上送，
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
    // 主页/群组页设置项目宫格点图标直达该项独立页；
    // null（点「更多功能」进）只显示设置项目目录宫格。
    initialSection: MoreSection? = null,
) {
    val context = LocalContext.current
    val client = remember(context) { ParityClient(context.applicationContext) }
    val scope = rememberCoroutineScope()
    // 独立页状态：openSection 非空时只显示该项设置页，
    // 为空时显示「更多功能」目录宫格。openedFromList 区分
    // 返回去向——目录页点图标进来返回目录页；主页/群组页
    // 直达进来返回直接退出本页回原处，不落到目录页。
    // selectedSection 记住刚打开过哪项，回到目录页该图标
    // 加深显示（与功能图标同一套红系加深档）。
    val scrollState = rememberScrollState()
    var openSection by remember(initialSection) {
        mutableStateOf(initialSection)
    }
    var openedFromList by remember(initialSection) { mutableStateOf(false) }
    var selectedSection by remember(initialSection) {
        mutableStateOf(initialSection)
    }

    var groups by remember { mutableStateOf<List<OwnGroup>>(emptyList()) }
    // 所选群组跨独立页记住（本机偏好）：在「选择群组」页选了
    // 哪个群，之后打开群管理/电量提醒/共享设置等按群设置的
    // 独立页都作用于同一个群，不因每项独立成页就重置回第一个
    // 群、改错群。只存群 id，不存任何密钥/令牌；换账号后旧 id
    // 不在新账号群列表里时 refreshAll 会自动落回第一个群。
    val groupSelectionPrefs = remember(context) {
        context.applicationContext.getSharedPreferences(
            "more_settings_selection", Context.MODE_PRIVATE,
        )
    }
    var selectedGroupId by remember {
        mutableStateOf(
            groupSelectionPrefs.getString("selected_group_id", null),
        )
    }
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

    fun selectGroup(groupId: String?) {
        selectedGroupId = groupId
        groupSelectionPrefs.edit().apply {
            if (groupId == null) {
                remove("selected_group_id")
            } else {
                putString("selected_group_id", groupId)
            }
        }.apply()
    }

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

    // 互通开关页数据全在本机（StandingGrantRepository），
    // 直达时只拉群组+成员补名字，不等十几个串行网络请求——
    // 此前整页 refreshAll 串行拉全部记录，弱网下开关页
    // 长时间只有转圈、加载不出来（2026-12-17 真机反馈）。
    suspend fun refreshGroupsOnly() {
        loading = true
        try {
            kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                unwrap(client.listGroups()) { list ->
                    groups = list
                    if (list.none { it.groupId == selectedGroupId }) {
                        selectGroup(list.firstOrNull()?.groupId)
                    }
                }
                val gid = selectedGroupId
                if (gid != null) {
                    unwrap(client.members(gid)) { members = it }
                }
            }
        } catch (error: Exception) {
            // 名字补不上不挡开关：成员名退回设备尾号显示。
            if (error is kotlinx.coroutines.CancellationException) throw error
        } finally {
            loading = false
        }
    }

    suspend fun refreshAll() {
        loading = true
        try {
        // 整体超时兜底：任一请求挂住不再无限转圈，
        // 已拉到的数据照常显示，没拉到的明示刷新重试。
        kotlinx.coroutines.withTimeoutOrNull(30_000L) {
        unwrap(client.listGroups()) { list ->
            groups = list
            // 记住的群已退出/被移除/换了账号：落回第一个群，
            // 没有群则清空，按群设置的独立页会明示先加入群组。
            if (list.none { it.groupId == selectedGroupId }) {
                selectGroup(list.firstOrNull()?.groupId)
            }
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
        }
        // 设置播种本机上报层：服务器记录是备份源，本机镜像才是
        // 上报时真正生效的那份（开关/模糊/到期/隐私区/假位置/
        // 电量阈值/拉黑）。刷新即同步，换机登录后打开本页恢复。
        val appContext = context.applicationContext
        LocationPolicyStore.saveKnownGroups(appContext, groups.map { it.groupId })
        LocationPolicyStore.seedFromRecords(
            appContext, zones, falseLocations, blocklist,
        )
        val gid = selectedGroupId
        if (gid != null) {
            sharingContract?.payload?.let { payload ->
                LocationPolicyStore.saveContract(
                    appContext,
                    LocationPolicyStore.contractFromPayload(
                        gid, payload,
                        members.flatMap { it.deviceIds },
                        sharingContract?.updatedAtMs ?: 0L,
                    ),
                )
            }
            batteryAlert?.payload?.let { payload ->
                LocationPolicyStore.saveBatteryAlert(
                    appContext, gid,
                    LocationPolicyStore.BatteryAlert(
                        enabled = payload.parityBoolean("enabled", true),
                        thresholdPercent = payload.parityInt("thresholdPercent") ?: 15,
                    ),
                )
            }
            // 电量阈值真生效：按用户阈值判定并提醒（去重在 checker 内）。
            BatteryAlertChecker.check(
                appContext, gid, statuses,
                members.associate { it.deviceId to (it.displayName ?: it.deviceId.take(12)) },
                client.myDeviceId(),
            )
        }
        OfflineSync.flushQueueAsync(appContext)
        localFences = borrowedStore.loadLocalFences()
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            show(
                L10n.t("加载没完成：网络可能不稳，已显示拉到的数据，点右上「刷新」重试。"),
                isError = true,
            )
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        if (initialSection == MoreSection.FEATURE_SHARING) {
            refreshGroupsOnly()
        } else {
            refreshAll()
        }
    }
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

    // 目录页点图标：打开该项独立页（同一实例内切换，
    // 已加载数据与所选群组保留，不重新拉取、不闪屏）。
    fun openSectionPage(section: MoreSection) {
        // 上一项的保存/错误提示不带进新页，免得误认是本页结果。
        message = null
        selectedSection = section
        openSection = section
        openedFromList = true
    }

    // 切目录页/独立页都从顶部看起，不停留在上一页的滚动位置。
    LaunchedEffect(openSection) { scrollState.scrollTo(0) }

    // 返回：目录页打开的独立页回目录页；主页/群组页直达的
    // 独立页与目录页本身退出本页回原处。
    fun handleBack() {
        if (openSection != null && openedFromList) {
            openSection = null
            openedFromList = false
        } else {
            onBack()
        }
    }

    // 系统返回键与页内返回键同一去向：目录页打开的独立页
    // 先回目录页，不直接跳过目录页退出。
    BackHandler(enabled = openSection != null && openedFromList) {
        handleBack()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { handleBack() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(L10n.t("← 返回"), fontSize = 15.sp)
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { runBusy { refreshAll(); show(L10n.t("已刷新")) } },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (loading) L10n.t("刷新中…") else L10n.t("刷新")) }
        }
        Text(
            // 独立页标题即该项名；目录页标题「更多功能」。
            text = openSection?.label ?: L10n.t("更多功能"),
            style = MaterialTheme.typography.h5.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (openSection == null) {
                L10n.t("点任意图标直接进入该项设置页修改，返回回到这里；") +
                    L10n.t("全部设置都在自己的服务器上，坐标与设置在本机加密后上送，") +
                    L10n.t("服务器只存密文。")
            } else {
                L10n.t("在本页直接修改，改完点返回；设置保存在自己的服务器上，") +
                    L10n.t("坐标与设置在本机加密后上送，服务器只存密文。")
            },
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        // 按群设置的独立页明示当前作用于哪个群，防改错群；
        // 切换在「选择群组」页，选择跨独立页记住。
        if (openSection?.let { it in groupScopedSections } == true) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = L10n.t("当前群组：") + when {
                    selectedGroup != null -> selectedGroup.name
                    loading -> L10n.t("加载中…")
                    else -> L10n.t("未加入群组")
                } + L10n.t("（在「选择群组」里切换）"),
                style = MaterialTheme.typography.body2,
                color = AppColors.accentDark,
                fontWeight = FontWeight.SemiBold,
            )
        }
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

        // 目录页：只有设置项目宫格（与主页功能框下方同一组件），
        // 点图标打开该项独立页，不再同页往下翻定位。
        // 独立页不显示宫格，一页只改一项。
        if (openSection == null) {
            Spacer(Modifier.height(16.dp))
            MoreSettingsGridBox(
                selectedSection = selectedSection,
                onSectionClick = { section -> openSectionPage(section) },
            )
            // 消息与 SOS 记录入口（任务D，最小挂载）：已处理
            // SOS 弹窗消失后在这里重新查看；不占 12 项宫格。
            Spacer(Modifier.height(12.dp))
            MessageSosHistoryEntry()
        }

        if (openSection == MoreSection.GROUP_SELECT) {
        Spacer(Modifier.height(12.dp))
        SectionCard(title = L10n.t("选择群组")) {
            if (groups.isEmpty()) {
                Text(
                    L10n.t("还没有群组：先到「群组」页创建或用邀请码加入；") +
                        L10n.t("个人地点、隐私区、通知设置不依赖群组，返回后点对应图标即可使用。"),
                    style = MaterialTheme.typography.body2,
                )
            } else {
                groups.forEach { group ->
                    ChoiceRow(
                        label = group.name + if (group.role == "owner") L10n.t("（群主）") else "",
                        selected = group.groupId == selectedGroupId,
                        onClick = { selectGroup(group.groupId) },
                    )
                }
            }
        }

        }
        // ---------------- 位置历史（独立页） ----------------
        if (openSection == MoreSection.HISTORY) {
        Spacer(Modifier.height(12.dp))
        SectionCard(title = L10n.t("位置历史")) {
            if (gid == null) {
                Text(L10n.t("加入群组后，这里显示群内位置上报历史。"), style = MaterialTheme.typography.body2)
            } else if (history.isEmpty()) {
                Text(
                    L10n.t("这个群还没有位置上报记录。成员开启位置共享后，记录会出现在这里。"),
                    style = MaterialTheme.typography.body2,
                )
            } else {
                val withCoords = history.filter { it.lat != null && it.lng != null }
                Text(
                    L10n.tp(L10n.t("共 "), (history.size), L10n.t(" 条（最近在前）")) +
                        if (withCoords.isEmpty()) {
                            L10n.t("。旧记录没有坐标，只显示时间和设备；新上报会带坐标与海拔。")
                        } else {
                            L10n.t("。成员开启位置共享后自动上报（隐私区/假位置不进历史，模糊设置同样生效）。")
                        },
                    style = MaterialTheme.typography.body2,
                )
                history.take(20).forEach { rec ->
                    val name = members.firstOrNull { it.deviceId == rec.deviceId }
                        ?.displayName ?: rec.deviceId.take(12)
                    val coordText = if (rec.lat != null && rec.lng != null) {
                        "  %.5f, %.5f".format(rec.lat, rec.lng) +
                            (rec.altitudeMeters?.let {
                                L10n.tp(L10n.t(" 海拔"), (it.toInt()), L10n.t("米"))
                            } ?: "") +
                            (rec.batteryLevel?.let { "  $it%" } ?: "")
                    } else {
                        ""
                    }
                    Text(
                        "· $name  ${formatTime(rec.capturedAtMs)}$coordText",
                        style = MaterialTheme.typography.body2,
                    )
                }
                // 海拔剖面：按时间正序的带坐标记录算累计距离。
                val samples = elevationSamples(
                    withCoords.sortedBy { it.capturedAtMs ?: 0L }
                        .map { Triple(it.lat!!, it.lng!!, it.altitudeMeters) },
                )
                if (samples.size >= 2) {
                    Spacer(Modifier.height(8.dp))
                    ElevationProfileChart(samples)
                }
            }
            if (gid != null) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        runBusy {
                            unwrap(client.deleteLocationHistory(gid)) { deleted ->
                                show(L10n.tp(L10n.t("已删除我的 "), (deleted), L10n.t(" 条位置历史")))
                            }
                            refreshAll()
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text(L10n.t("删除我的位置历史")) }
            }
        }

        }
        // ---------------- 地点围栏（独立页） ----------------
        if (openSection == MoreSection.FENCE) {
        Spacer(Modifier.height(12.dp))
        PlaceSection(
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
                            show(L10n.tp(L10n.t("围栏「"), (draft.name), L10n.t("」已保存到自己的服务器和本机")))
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
                                L10n.tp(L10n.t("围栏「"), (draft.name), L10n.t("」已先存本机，")) +
                                    L10n.tp(L10n.t("同步服务器失败（"), (result.message), "），") +
                                    L10n.t("联网后在列表点「重试同步」。"),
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
                        show(L10n.t("围栏已删除"))
                    }
                    refreshAll()
                }
            },
            onDeletePending = { fence ->
                borrowedStore.removeLocalFence(fence.recordId)
                localFences = borrowedStore.loadLocalFences()
                show(L10n.tp(L10n.t("待同步围栏「"), (fence.name), L10n.t("」已从本机删除")))
            },
        )

        }
        // ---------------- 安全与轨迹（阶段 G 借鉴开源）（独立页） ----------------
        if (openSection == MoreSection.SAFETY) {
        Spacer(Modifier.height(12.dp))
        BorrowedSafetyCard(groupId = gid)

        }
        // ---------------- 隐私区（独立页） ----------------
        if (openSection == MoreSection.PRIVACY_ZONE) {
        Spacer(Modifier.height(12.dp))
        PrivacyZoneSection(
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
                    ) { show(L10n.tp(L10n.t("隐私区「"), (name), L10n.t("」已保存，只有你自己能看到它的位置"))) }
                    refreshAll()
                }
            },
            onDelete = { record ->
                runBusy {
                    unwrap(client.deleteRecord(record.recordId)) { show(L10n.t("隐私区已删除")) }
                    refreshAll()
                }
            },
        )

        }
        // ---------------- 假位置修正（独立页） ----------------
        if (openSection == MoreSection.FALSE_LOCATION) {
        Spacer(Modifier.height(12.dp))
        FalseLocationSection(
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
                    ) { show(L10n.t("已记住这个错误定位点，之后判定地点进出时会忽略它")) }
                    refreshAll()
                }
            },
            onDelete = { record ->
                runBusy {
                    unwrap(client.deleteRecord(record.recordId)) {
                        show(L10n.t("已取消忽略这个定位点"))
                    }
                    refreshAll()
                }
            },
        )

        }
        // ---------------- 电量提醒 + 设备状态（独立页） ----------------
        if (openSection == MoreSection.BATTERY) {
        Spacer(Modifier.height(12.dp))
        SectionCard(title = L10n.t("电量提醒与设备状态")) {
            var alertEnabled by remember(batteryAlert?.recordId) {
                mutableStateOf(batteryAlert?.payload.parityBoolean("enabled", true) ?: true)
            }
            var threshold by remember(batteryAlert?.recordId) {
                mutableStateOf(
                    (batteryAlert?.payload.parityInt("thresholdPercent") ?: 15).toString(),
                )
            }
            SwitchRow(L10n.t("成员低电量时提醒我"), alertEnabled) { alertEnabled = it }
            OutlinedTextField(
                value = threshold,
                onValueChange = { threshold = it.filter { c -> c.isDigit() }.take(3) },
                label = { Text(L10n.t("低电量阈值（%，原软件默认 15）")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton(L10n.t("保存电量提醒设置"), busy) {
                if (gid == null) {
                    show(L10n.t("电量提醒按群设置，请先加入群组"), isError = true)
                } else {
                    val value = threshold.toIntOrNull()
                    if (value == null || value !in 1..100) {
                        show(L10n.t("阈值请填 1 到 100 之间的数字"), isError = true)
                    } else {
                        // 本机先落阈值立刻生效，再同步服务器备份；
                        // 同步失败进离线队列，阈值在本机照常判定。
                        LocationPolicyStore.saveBatteryAlert(
                            context.applicationContext, gid,
                            LocationPolicyStore.BatteryAlert(alertEnabled, value),
                        )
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
                            ) {
                                show(
                                    L10n.tp(
                                        L10n.t("电量提醒已生效：成员电量≤"),
                                        (value), L10n.t("%且未充电时提醒你"),
                                    ),
                                )
                            }
                            refreshAll()
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(L10n.t("群成员设备状态"), style = MaterialTheme.typography.subtitle2)
            if (gid == null) {
                Text(L10n.t("加入群组后显示成员电量与在线状态。"), style = MaterialTheme.typography.body2)
            } else if (statuses.isEmpty()) {
                Text(
                    L10n.t("还没有成员上报设备状态。点下面按钮先上报本机状态。"),
                    style = MaterialTheme.typography.body2,
                )
            } else {
                statuses.forEach { st ->
                    val name = members.firstOrNull { it.deviceId == st.deviceId }
                        ?.displayName ?: st.deviceId.take(12)
                    val battery = st.batteryLevel?.let { "$it%" } ?: L10n.t("电量未知")
                    val charging = when (st.isCharging) {
                        true -> L10n.t("充电中")
                        false -> L10n.t("未充电")
                        null -> ""
                    }
                    val lowByThreshold = BatteryAlertChecker.isLow(
                        context.applicationContext, gid, st,
                    )
                    Text(
                        "· $name：$battery $charging ${statusLabel(st.statusType)}" +
                            (if (lowByThreshold) L10n.t("（低电量）") else "") +
                            "  ${formatTime(st.reportedAtMs)}",
                        style = MaterialTheme.typography.body2,
                        color = if (lowByThreshold) {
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
                        ) { show(L10n.tp(L10n.t("本机设备状态已上报（电量 "), (level ?: L10n.t("未知")), "%）")) }
                        refreshAll()
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text(L10n.t("上报本机设备状态")) }
        }

        }
        // ---------------- 个人空间 + 头像昵称（独立页） ----------------
        if (openSection == MoreSection.PROFILE) {
        Spacer(Modifier.height(12.dp))
        SectionCard(title = L10n.t("个人空间与头像昵称")) {
            val s = summary
            if (s == null) {
                Text(L10n.t("正在加载个人空间…"), style = MaterialTheme.typography.body2)
            } else {
                Text(
                    L10n.tp(L10n.t("群组 "), (s.groupCount), L10n.t(" 个 · 地点 "), (s.recordCounts["place"] ?: 0), L10n.t(" 个 · ")) +
                        L10n.tp(L10n.t("隐私区 "), (s.recordCounts["privacy-zone"] ?: 0), L10n.t(" 个 · ")) +
                        L10n.tp(L10n.t("错误定位点 "), (s.recordCounts["false-location"] ?: 0), L10n.t(" 个")),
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
                label = { Text(L10n.t("昵称（群成员能看到）")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            // 图片头像：选图存本机立刻显示（与联系人头像同一存储，
            // 键 self:<deviceId>）；服务器资料接口只有表情头像，
            // 图片头像家人手机上看不到，明示不冒充已同步。
            val selfAvatarStore = remember(context) {
                ContactProfileStore(context.applicationContext)
            }
            val selfAvatarVersion by ContactProfileStore.versionFlow
                .collectAsState()
            val selfAvatarScope = rememberCoroutineScope()
            val selfAvatarPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.GetContent(),
            ) { uri ->
                if (uri != null) {
                    selfAvatarScope.launch {
                        val error = selfAvatarStore.save(
                            keys = listOf("self:" + client.myDeviceId()),
                            remark = "",
                            avatarChange = AvatarChange.Replace(uri),
                        )
                        show(
                            error ?: L10n.t("图片头像已保存（只存这台手机；家人看到的是下方表情头像）"),
                            isError = error != null,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                check(selfAvatarVersion >= 0)
                ContactAvatar(
                    displayName = nickname.ifBlank { L10n.t("我") },
                    avatarFile = selfAvatarStore.avatarFile(
                        listOf("self:" + client.myDeviceId()),
                    ),
                    size = 52.dp,
                    emoji = avatarEmoji.ifBlank { null },
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { selfAvatarPicker.launch("image/*") },
                        modifier = Modifier.heightIn(min = 44.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) { Text(L10n.t("选图片做头像")) }
                    Text(
                        L10n.t("图片头像只存这台手机；同步给家人的是下方表情头像。"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = avatarEmoji,
                onValueChange = { avatarEmoji = it.take(8) },
                label = { Text(L10n.t("头像（填一个表情符号，如 🦁）")) },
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
            Text(L10n.t("性别"), style = MaterialTheme.typography.body2)
            Spacer(Modifier.height(4.dp))
            Row {
                ChoiceChip(L10n.t("男"), gender == Gender.MALE) { gender = Gender.MALE }
                ChoiceChip(L10n.t("女"), gender == Gender.FEMALE) { gender = Gender.FEMALE }
                ChoiceChip(L10n.t("不设置"), gender == Gender.UNSPECIFIED) {
                    gender = Gender.UNSPECIFIED
                }
            }
            Text(
                L10n.t("性别会同步到服务器，同一群组的成员能看到；选「不设置」则不显示。"),
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            )
            SwitchRow(L10n.t("启用个人空间（我的设备与个人地点）"), personalEnabled) {
                personalEnabled = it
            }
            PrimaryButton(L10n.t("保存个人空间与资料"), busy) {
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
                    ) { show(L10n.t("个人空间与资料已保存")) }
                    refreshAll()
                }
            }
        }

        }
        if (openSection == MoreSection.PROFILE) {
            // 个人信息页同一记录入口：已处理 SOS/已读消息回看。
            Spacer(Modifier.height(12.dp))
            MessageSosHistoryEntry()
        }
        // ---------------- 通知设置（独立页） ----------------
        // 逐项渠道开关：SOS/群聊/互通请求/到达离开/低电量/
        // 群组动态/隐私区/账号安全。拨动即落本机
        // NotificationChannelPrefs 立刻生效（关后该类不弹），
        // 「保存」再把同一份开关同步到自己的服务器作备份/换机种子。
        if (openSection == MoreSection.NOTIFICATIONS) {
        Spacer(Modifier.height(12.dp))
        SectionCard(title = L10n.t("通知设置")) {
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
                L10n.t("逐项开关，拨动立刻生效：关掉哪类，哪类就不再弹通知") +
                    L10n.t("（事件仍进应用内列表）。共享进行中、自动执行、") +
                    L10n.t("轨迹记录的常驻提示是防静默共享的铁律，不在此关闭。"),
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
                            L10n.tp("「", (category.title), L10n.t("」已打开，立刻生效；")) +
                                L10n.t("点保存同步到服务器")
                        } else {
                            L10n.tp("「", (category.title), L10n.t("」已关闭，立刻生效，")) +
                                L10n.t("该类通知不再弹出；点保存同步到服务器")
                        },
                    )
                }
            }
            // 勿扰时段（任务 F）：拨动即落本机立刻生效，
            // SOS 与互通首次请求豁免，见 QuietHoursCard。
            QuietHoursCard()
            // 首次同意提醒呈现保障（阶段44-1）：全屏通知/通知
            // 权限/渠道重要性状态明示 + 跳系统设置引导。代码
            // 不能代开任何一项，须主人在系统设置手动开；解锁
            // 用其他软件时系统只给顶部横幅，不盖住其他软件
            // （盖住须悬浮窗权限，本应用不申请），未处理会
            // 在 60 秒、180 秒再次提醒，申请方也会收到
            // 「对方可能没看到」的状态回告。
            val interopNotifyAllowed =
                CategoryNotifiers.hasNotificationPermission(context)
            val fullScreenAllowed =
                CategoryNotifiers.canUseFullScreenIntent(context)
            val channelImportance =
                CategoryNotifiers.interopRequestChannelImportance(context)
            Text(
                L10n.t("首次同意提醒：系统通知") +
                    (if (interopNotifyAllowed) L10n.t("已允许") else L10n.t("未允许（提醒发不出去）")) +
                    L10n.t("；全屏通知") +
                    (if (fullScreenAllowed) {
                        L10n.t("已允许（锁屏直接弹出，解锁用其他软件时顶部横幅）")
                    } else {
                        L10n.t("未允许（只有顶部横幅，锁屏不会直接弹出）")
                    }) +
                    L10n.t("；提醒渠道") +
                    (when {
                        channelImportance == null -> L10n.t("尚未建立（首次提醒时自动建）")
                        channelImportance >=
                            NotificationManager.IMPORTANCE_HIGH ->
                            L10n.t("重要性正常（横幅+响铃振动）")
                        else -> L10n.t("重要性被调低（可能不横幅、不响）")
                    }) +
                    L10n.t("。未处理会在 60 秒、180 秒再次提醒。"),
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            )
            if (!interopNotifyAllowed) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                CategoryNotifiers
                                    .appNotificationSettingsIntent(context),
                            )
                        }.onFailure {
                            show(L10n.t("打不开系统通知设置，请到手机设置里手动开启"), isError = true)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(L10n.t("去系统设置允许通知"))
                }
            }
            if (!fullScreenAllowed &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ) {
                OutlinedButton(
                    onClick = {
                        val intent = CategoryNotifiers
                            .fullScreenIntentSettingsIntent(context)
                        if (intent == null) {
                            show(L10n.t("当前系统不需要单独开启全屏通知"))
                        } else {
                            runCatching { context.startActivity(intent) }
                                .onFailure {
                                    show(
                                        L10n.t("打不开全屏通知设置，请到手机设置里手动开启"),
                                        isError = true,
                                    )
                                }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(L10n.t("去系统设置开启全屏通知（锁屏直接弹出同意框）"))
                }
            }
            if (channelImportance != null &&
                channelImportance < NotificationManager.IMPORTANCE_HIGH
            ) {
                OutlinedButton(
                    onClick = {
                        val intent = CategoryNotifiers
                            .interopRequestChannelSettingsIntent(context)
                        if (intent == null) {
                            show(L10n.t("当前系统不支持单独设置提醒渠道"))
                        } else {
                            runCatching { context.startActivity(intent) }
                                .onFailure {
                                    show(
                                        L10n.t("打不开提醒渠道设置，请到手机设置里手动调高"),
                                        isError = true,
                                    )
                                }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(L10n.t("去系统设置把互通请求提醒调回横幅+响铃"))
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
                label = L10n.t("出圈警报铃"),
                checked = fenceAlarmEnabled,
                subtitle = L10n.t("自己或家人离开地点围栏时响铃提醒") +
                    L10n.t("（默认开，最长响 30 秒自动停）；") +
                    L10n.t("关后只弹通知不响铃，进圈不响铃。"),
            ) { enabled ->
                fenceAlarmEnabled = enabled
                FenceAlarmPrefs.setEnabled(context.applicationContext, enabled)
                show(
                    if (enabled) {
                        L10n.t("出圈警报铃已打开，立刻生效")
                    } else {
                        L10n.t("出圈警报铃已关闭，出圈只弹通知不响铃")
                    },
                )
            }
            Text(
                L10n.tp(L10n.t("警报音量 "), (fenceAlarmVolume.toInt()), "%"),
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
                        show(L10n.t("试听没响起来：系统闹钟铃声不可用"), isError = true)
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    if (fenceAlarmPlaying) {
                        L10n.t("停止试听")
                    } else {
                        L10n.t("试听警报铃（最长 30 秒自动停）")
                    },
                )
            }
            SwitchRow(L10n.t("通知分组合并"), grouping) { grouping = it }
            PrimaryButton(L10n.t("保存通知设置"), busy) {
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
                    ) { show(L10n.t("通知设置已保存到自己的服务器")) }
                    refreshAll()
                }
            }
        }

        }
        // ---------------- 共享时长 / 精度（独立页） ----------------
        if (openSection == MoreSection.SHARING) {
        Spacer(Modifier.height(12.dp))
        SharingSection(
            contract = sharingContract,
            hasGroup = gid != null,
            busy = busy,
            onSave = { payload ->
                if (gid == null) {
                    show(L10n.t("共享设置按群保存，请先加入群组"), isError = true)
                } else {
                    // 本机合同立刻生效（上报层读这份），保存时刻
                    // 写进载荷供共享时长到期判定；服务器同步失败
                    // 进离线队列，本机设置不受影响。
                    val savedAt = System.currentTimeMillis()
                    val stamped = buildJsonObject {
                        payload.forEach { (k, v) -> put(k, v) }
                        put("savedAtMs", savedAt.toString())
                    }
                    LocationPolicyStore.saveContract(
                        context.applicationContext,
                        LocationPolicyStore.contractFromPayload(
                            gid, stamped,
                            members.flatMap { it.deviceIds }, savedAt,
                        ),
                    )
                    runBusy {
                        unwrap(
                            client.upsertRecord(
                                ParityKind.SHARING_CONTRACT, "group", gid, stamped,
                                recordId = sharingContract?.recordId,
                            ),
                        ) {
                            show(
                                L10n.t("共享设置已生效：开关/时长/模糊/速度海拔立刻作用于位置上报"),
                            )
                        }
                        refreshAll()
                    }
                }
            },
        )

        }
        // ---------------- 互通功能共享开关（独立页） ----------------
        // 与长期授权同一数据源：开关直写 StandingGrantRepository，
        // 长期授权管理读同一份记录，两处同步；关后对方请求该项
        // 不再自动共享，直接静默拒绝不弹窗（见 SharingFeatureSwitches）。
        if (openSection == MoreSection.FEATURE_SHARING) {
        Spacer(Modifier.height(12.dp))
        FeatureSharingSection(
            members = members,
            onMessage = { text, isError -> show(text, isError) },
        )

        }
        // ---------------- 群管理 + 拉黑（独立页） ----------------
        if (openSection == MoreSection.GROUP_MANAGE) {
        Spacer(Modifier.height(12.dp))
        if (gid != null && selectedGroup != null) {
            GroupManageSection(
                group = selectedGroup,
                members = members,
                isOwner = isOwner,
                busy = busy,
                blockedIds = LocationPolicyStore.blockedIds(
                    context.applicationContext,
                ) + (blocklist?.payload.parityString("blockedDeviceIds")
                    ?.split(",")?.filter { it.isNotBlank() }?.toSet().orEmpty()),
                onRename = { name ->
                    runBusy {
                        unwrap(client.renameGroup(gid, name)) { show(L10n.tp(L10n.t("群名已改为「"), (name), "」")) }
                        refreshAll()
                    }
                },
                onRegenerateInvite = { onCode ->
                    runBusy {
                        unwrap(client.regenerateInvite(gid)) { code ->
                            onCode(code)
                            show(L10n.t("新邀请码已生成，旧邀请码已失效"))
                        }
                    }
                },
                onRemoveMember = { member ->
                    runBusy {
                        unwrap(client.removeMember(gid, member.deviceId)) {
                            show(L10n.tp(L10n.t("已把 "), (member.displayName ?: L10n.t("该成员")), L10n.t(" 移出群组")))
                        }
                        refreshAll()
                    }
                },
                onDeleteGroup = {
                    runBusy {
                        unwrap(client.deleteGroup(gid)) {
                            selectGroup(null)
                            show(L10n.t("群组已删除，群内地点与位置记录一并清除"))
                        }
                        refreshAll()
                    }
                },
                onToggleBlock = { member, blocked ->
                    runBusy {
                        // 统一自有好友拉黑：与绑定页/好友页同一套
                        // 设备拉黑接口（/bind/block），本机名单同步
                        // 落盘供互通请求拦截，parity 记录只作备份。
                        val appContext = context.applicationContext
                        val bindResult = if (blocked) {
                            client.unblockDevice(member.deviceId)
                        } else {
                            client.blockDevice(member.deviceId)
                        }
                        val current = LocationPolicyStore.blockedIds(appContext)
                            .toMutableSet()
                        if (blocked) {
                            current.removeAll(member.deviceIds.toSet())
                            member.deviceIds.forEach {
                                LocationPolicyStore.removeBlocked(appContext, it)
                            }
                        } else {
                            current.addAll(member.deviceIds)
                            member.deviceIds.forEach {
                                LocationPolicyStore.addBlocked(appContext, it)
                            }
                            // 正在共享的立刻停，不等会话结束。
                            ConsentScope.entries.forEach { scope ->
                                InteropSessionManager.stopSession(
                                    member.deviceId, scope,
                                )
                            }
                        }
                        val payload = buildJsonObject {
                            put("blockedDeviceIds", current.joinToString(","))
                        }
                        client.upsertRecord(
                            ParityKind.BLOCKLIST, "personal", null, payload,
                            recordId = blocklist?.recordId,
                        )
                        when (bindResult) {
                            is ParityResult.Success -> show(
                                if (blocked) {
                                    L10n.t("已解除拉黑（与好友/绑定页同一名单）")
                                } else {
                                    L10n.t("已拉黑：对方搜不到你、发不了申请，互通请求静默拒绝")
                                },
                            )
                            is ParityResult.Failed -> show(
                                L10n.tp(
                                    L10n.t("本机拉黑名单已更新并拦截互通请求；服务器同步失败（"),
                                    (bindResult.message), L10n.t("），联网后重试"),
                                ),
                                isError = true,
                            )
                        }
                        refreshAll()
                    }
                },
            )
        } else {
            // 没加入群组点群管理不死点：明示并给直达选择群组的按钮。
            SectionCard(title = L10n.t("群管理与成员")) {
                Text(
                    if (loading) {
                        L10n.t("正在加载群组…")
                    } else {
                        L10n.t("群管理要先加入群组：先在「选择群组」创建或用") +
                            L10n.t("邀请码加入，再回来管理成员。")
                    },
                    style = MaterialTheme.typography.body2,
                )
                if (!loading) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(L10n.t("去选择群组"), busy) {
                        // 替换当前独立页；返回去向不变
                        // （目录页进来回目录页，直达进来回原处）。
                        message = null
                        selectedSection = MoreSection.GROUP_SELECT
                        openSection = MoreSection.GROUP_SELECT
                    }
                }
            }
        }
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
            title = { Text(L10n.t("给围栏改名")) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(64) },
                    label = { Text(L10n.t("围栏名称")) },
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
                ) { Text(L10n.t("保存")) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text(L10n.t("取消")) }
            },
        )
    }
    deletingRecord?.let { record ->
        val fenceName = FencePayload.fromRecord(record)?.name ?: L10n.t("这个围栏")
        AlertDialog(
            onDismissRequest = { deletingRecord = null },
            title = { Text(L10n.t("删除围栏？")) },
            text = {
                Text(
                    L10n.tp(L10n.t("将删除「"), (fenceName), L10n.t("」，服务器和本机记录一并清除，")) +
                        L10n.t("之后到达/离开不再提醒。此操作不能撤销。"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deletingRecord = null
                    onDelete(record)
                }) {
                    Text(L10n.t("确定删除"), color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingRecord = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }
    deletingPending?.let { fence ->
        AlertDialog(
            onDismissRequest = { deletingPending = null },
            title = { Text(L10n.t("删除待同步围栏？")) },
            text = {
                Text(
                    L10n.tp("「", (fence.name), L10n.t("」还没同步到服务器，")) +
                        L10n.t("删除后本机记录一并清除。此操作不能撤销。"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deletingPending = null
                    onDeletePending(fence)
                }) {
                    Text(L10n.t("确定删除"), color = MaterialTheme.colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingPending = null }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    SectionCard(title = L10n.t("地点围栏（到达 / 离开提醒）"), modifier = modifier) {
        Text(
            L10n.t("直接在地图上标记：点地图放标记点、调半径，或手指描出") +
                L10n.t("多边形范围。围栏存自己的服务器和本机，位置共享时") +
                L10n.t("自动检测进出并提醒家人。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        Spacer(Modifier.height(8.dp))
        Row {
            PrimaryButton(
                text = L10n.t("在地图上标记"),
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
            ) { Text(L10n.t("手动画围栏")) }
        }
        Spacer(Modifier.height(8.dp))

        if (places.isEmpty() && pendingFences.isEmpty()) {
            Text(
                L10n.t("还没有围栏。点上面按钮在地图上给家、公司、学校") +
                    L10n.t("画一个范围。"),
                style = MaterialTheme.typography.body2,
            )
        }
        places.forEach { rec ->
            val fence = FencePayload.fromRecord(rec)
            val scope = if (rec.scopeType == "group") L10n.t("群组围栏") else L10n.t("个人围栏")
            val mine = rec.ownerDeviceId == myDeviceId
            if (fence == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        L10n.tp(L10n.t("· 未命名地点（"), (scope), "）"),
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.weight(1f),
                    )
                    if (mine) {
                        TextButton(
                            onClick = { deletingRecord = rec },
                            enabled = !busy,
                        ) { Text(L10n.t("删除")) }
                    }
                }
                Text(
                    L10n.t("  这条记录在本机解不开（可能是家人设备创建的），") +
                        L10n.t("群密钥接通后才能显示详情。"),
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
                                if (fence.notifyOnEnter) L10n.t("到达提醒") else null,
                                if (fence.notifyOnExit) L10n.t("离开提醒") else null,
                                if (!fence.notifyOnEnter &&
                                    !fence.notifyOnExit
                                ) {
                                    L10n.t("提醒已关")
                                } else {
                                    null
                                },
                                if (!fence.enabled) L10n.t("已关闭") else null,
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
                        ) { Text(L10n.t("改名")) }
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
                        ) { Text(L10n.t("地图编辑")) }
                        TextButton(
                            onClick = { deletingRecord = rec },
                            enabled = !busy,
                        ) {
                            Text(
                                L10n.t("删除"),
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
                        L10n.tp("  ", (fence.watchText()), L10n.t(" · 已存本机，待同步到服务器")),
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
                ) { Text(L10n.t("重试同步")) }
                TextButton(
                    onClick = {
                        renameText = fence.name
                        renaming = fence
                    },
                    enabled = !busy,
                ) { Text(L10n.t("改名")) }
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
                ) { Text(L10n.t("地图编辑")) }
                TextButton(
                    onClick = { deletingPending = fence },
                    enabled = !busy,
                ) {
                    Text(L10n.t("删除"), color = MaterialTheme.colors.error)
                }
            }
        }

        // 备用：手动填写经纬度（地图打不开时也能建圆形围栏）
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { showManualForm = !showManualForm }) {
            Text(
                if (showManualForm) {
                    L10n.t("收起手动填写")
                } else {
                    L10n.t("手动填写经纬度（备用）")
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
                label = { Text(L10n.t("地点名称")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                OutlinedTextField(
                    lat,
                    { lat = it },
                    label = { Text(L10n.t("纬度")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
                OutlinedTextField(
                    lng,
                    { lng = it },
                    label = { Text(L10n.t("经度")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                radius,
                { radius = it.filter { c -> c.isDigit() }.take(6) },
                label = { Text(L10n.t("半径（米）")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (hasGroup) {
                SwitchRow(L10n.t("群组围栏（成员都能看到）"), groupScope) {
                    groupScope = it
                }
            }
            SwitchRow(L10n.t("到达时提醒"), notifyEnter) { notifyEnter = it }
            SwitchRow(L10n.t("离开时提醒"), notifyExit) { notifyExit = it }
            formError?.let {
                Text(
                    it,
                    color = MaterialTheme.colors.error,
                    style = MaterialTheme.typography.body2,
                )
            }
            PrimaryButton(L10n.t("添加地点"), busy) {
                val la = lat.toDoubleOrNull()
                val ln = lng.toDoubleOrNull()
                val r = radius.toIntOrNull()
                formError = when {
                    name.isBlank() -> L10n.t("请填地点名称")
                    la == null || la !in -90.0..90.0 ->
                        L10n.t("纬度请填 -90 到 90 之间的数字")
                    ln == null || ln !in -180.0..180.0 ->
                        L10n.t("经度请填 -180 到 180 之间的数字")
                    r == null || r !in 10..100000 ->
                        L10n.t("半径请填 10 到 100000 米")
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
    SectionCard(title = L10n.t("隐私区"), modifier = modifier) {
        Text(
            L10n.t("进入隐私区后，家人只会看到你预设的提示语，看不到你的准确位置。") +
                L10n.t("隐私区位置只有你自己能看到。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        zones.forEach { rec ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "· ${rec.payload.parityString("name") ?: L10n.t("未命名隐私区")}" +
                        (rec.expiresAtMs?.let { L10n.tp(L10n.t("（到期 "), (formatTime(it)), "）") } ?: L10n.t("（长期）")),
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onDelete(rec) }, enabled = !busy) { Text(L10n.t("删除")) }
            }
        }
        var name by remember { mutableStateOf("") }
        var lat by remember { mutableStateOf("") }
        var lng by remember { mutableStateOf("") }
        var radius by remember { mutableStateOf("300") }
        var notifyOthers by remember { mutableStateOf(false) }
        var zoneMessage by remember { mutableStateOf(L10n.t("在隐私区内")) }
        var days by remember { mutableStateOf("0") }
        var formError by remember { mutableStateOf<String?>(null) }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(name, { name = it.take(64) }, label = { Text(L10n.t("隐私区名称")) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            OutlinedTextField(lat, { lat = it }, label = { Text(L10n.t("纬度")) },
                singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.padding(horizontal = 4.dp))
            OutlinedTextField(lng, { lng = it }, label = { Text(L10n.t("经度")) },
                singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(radius, { radius = it.filter { c -> c.isDigit() }.take(6) },
            label = { Text(L10n.t("半径（米）")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(zoneMessage, { zoneMessage = it.take(64) },
            label = { Text(L10n.t("家人看到的提示语")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(days, { days = it.filter { c -> c.isDigit() }.take(4) },
            label = { Text(L10n.t("有效天数（0 = 长期）")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        SwitchRow(L10n.t("进入隐私区时通知家人"), notifyOthers) { notifyOthers = it }
        formError?.let {
            Text(it, color = MaterialTheme.colors.error,
                style = MaterialTheme.typography.body2)
        }
        PrimaryButton(L10n.t("添加隐私区"), busy) {
            val la = lat.toDoubleOrNull()
            val ln = lng.toDoubleOrNull()
            val r = radius.toIntOrNull()
            formError = when {
                name.isBlank() -> L10n.t("请填隐私区名称")
                la == null || la !in -90.0..90.0 -> L10n.t("纬度请填 -90 到 90 之间的数字")
                ln == null || ln !in -180.0..180.0 -> L10n.t("经度请填 -180 到 180 之间的数字")
                r == null || r !in 10..100000 -> L10n.t("半径请填 10 到 100000 米")
                else -> null
            }
            if (formError == null) {
                onCreate(
                    name.trim(), la!!, ln!!, r!!, notifyOthers,
                    zoneMessage.ifBlank { L10n.t("在隐私区内") }, days.toIntOrNull() ?: 0,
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
    SectionCard(title = L10n.t("假位置修正（错误定位点）"), modifier = modifier) {
        Text(
            L10n.t("原软件的「假位置」指的是 Wi-Fi 等造成的错误定位点：") +
                L10n.t("把误定位点记下来，之后判定到达/离开地点时会忽略它，") +
                L10n.t("避免误报。不是伪造 GPS 位置。"),
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.72f),
        )
        records.forEach { rec ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "· ${rec.payload.parityString("label") ?: L10n.t("错误定位点")}" +
                        "（${rec.payload.parityDouble("lat") ?: "?"}," +
                        " ${rec.payload.parityDouble("lng") ?: "?"}）",
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onDelete(rec) }, enabled = !busy) {
                    Text(L10n.t("取消忽略"))
                }
            }
        }
        var label by remember { mutableStateOf("") }
        var lat by remember { mutableStateOf("") }
        var lng by remember { mutableStateOf("") }
        var formError by remember { mutableStateOf<String?>(null) }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(label, { label = it.take(64) },
            label = { Text(L10n.t("备注（如：家里 Wi-Fi 误定位到隔壁小区）")) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            OutlinedTextField(lat, { lat = it }, label = { Text(L10n.t("错误点纬度")) },
                singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.padding(horizontal = 4.dp))
            OutlinedTextField(lng, { lng = it }, label = { Text(L10n.t("错误点经度")) },
                singleLine = true, modifier = Modifier.weight(1f))
        }
        formError?.let {
            Text(it, color = MaterialTheme.colors.error,
                style = MaterialTheme.typography.body2)
        }
        PrimaryButton(L10n.t("记住这个错误定位点"), busy) {
            val la = lat.toDoubleOrNull()
            val ln = lng.toDoubleOrNull()
            formError = when {
                la == null || la !in -90.0..90.0 -> L10n.t("纬度请填 -90 到 90 之间的数字")
                ln == null || ln !in -180.0..180.0 -> L10n.t("经度请填 -180 到 180 之间的数字")
                else -> null
            }
            if (formError == null) {
                onCreate(label.ifBlank { L10n.t("错误定位点") }, la!!, ln!!)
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
    SectionCard(title = L10n.t("位置共享开关 / 时长 / 精度"), modifier = modifier) {
        if (!hasGroup) {
            Text(L10n.t("加入群组后，按群设置共享开关、时长和精度。"),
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
        SwitchRow(L10n.t("向这个群共享我的位置"), enabled) { enabled = it }
        Text(L10n.t("共享时长"), style = MaterialTheme.typography.subtitle2)
        listOf(
            15 to L10n.t("15 分钟"), 60 to L10n.t("1 小时"), 240 to L10n.t("4 小时"), 480 to L10n.t("8 小时"),
            1440 to L10n.t("1 天"), 10080 to L10n.t("7 天"), 43200 to L10n.t("30 天"), -1 to L10n.t("长期"),
        ).chunked(4).forEach { row ->
            Row {
                row.forEach { (minutes, label) ->
                    ChoiceChip(label, durationMinutes == minutes) {
                        durationMinutes = minutes
                    }
                }
            }
        }
        Text(L10n.t("位置精度（模糊半径）"), style = MaterialTheme.typography.subtitle2)
        listOf(
            0 to L10n.t("精确"), 500 to L10n.t("约 500 米"), 1000 to L10n.t("约 1 公里"),
            2000 to L10n.t("约 2 公里"), 5000 to L10n.t("约 5 公里"), 10000 to L10n.t("约 10 公里"),
        ).chunked(3).forEach { row ->
            Row {
                row.forEach { (meters, label) ->
                    ChoiceChip(label, approximateMeters == meters) {
                        approximateMeters = meters
                    }
                }
            }
        }
        SwitchRow(L10n.t("共享电量"), shareBattery) { shareBattery = it }
        SwitchRow(L10n.t("共享速度"), shareSpeed) { shareSpeed = it }
        SwitchRow(L10n.t("共享海拔"), shareElevation) { shareElevation = it }
        SwitchRow(L10n.t("共享网络状态"), shareNetwork) { shareNetwork = it }
        SwitchRow(L10n.t("共享设备状态"), shareDeviceStatus) { shareDeviceStatus = it }
        SwitchRow(L10n.t("保存到位置历史"), saveHistory) { saveHistory = it }
        SwitchRow(L10n.t("开始共享时通知家人"), notifyOthers) { notifyOthers = it }
        SwitchRow(L10n.t("实时更新（更耗电）"), realtime) { realtime = it }
        PrimaryButton(L10n.t("保存共享设置"), busy) {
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
            ?: (L10n.t("成员设备 ···") + grant.granteeDeviceId.takeLast(6))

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
                        saved == null -> L10n.t("当前没有生效中的长期授权。")
                        nextScopes.isEmpty() ->
                            L10n.t("已全部关闭并撤销长期授权，立刻生效；") +
                                L10n.t("以后对方请求直接不开始、不弹窗打扰你，") +
                                L10n.t("申请方会看到已关闭。") +
                                (syncFailMessage?.let {
                                    L10n.t("本机已生效，") + it
                                } ?: "")
                        enabled ->
                            L10n.tp("「", (featureTitle), L10n.t("」已打开并保存，长期授权管理")) +
                                L10n.t("同步显示；对方请求该项直接开始、不弹窗") +
                                L10n.t("（截屏/屏幕仍弹安卓系统确认，系统规则）。") +
                                (syncFailMessage?.let {
                                    L10n.t("本机已生效，") + it
                                } ?: "")
                        else ->
                            L10n.tp("「", (featureTitle), L10n.t("」已关闭，立刻生效：正在共享")) +
                                L10n.t("的已停止，对方下次请求直接不开始、") +
                                L10n.t("不弹窗打扰你，申请方会看到已关闭。") +
                                L10n.t("长期授权管理同步显示。") +
                                (syncFailMessage?.let {
                                    L10n.t("本机已生效，") + it
                                } ?: "")
                    },
                    false,
                )
            }.onFailure { error ->
                onMessage(
                    L10n.t("开关没保存成功，授权保持原样：") +
                        (error.message ?: error.javaClass.simpleName),
                    true,
                )
            }
        }
    }

    SectionCard(title = L10n.t("互通功能共享开关（与长期授权同步）"), modifier = modifier) {
        Text(
            L10n.t("互惠共享授权也在这里管：首次同意或互惠开通后不再逐项弹应用同意窗，") +
                L10n.t("已开的项对方请求直接查看。不想授权哪项就在这里关闭，") +
                L10n.t("关后对方立即不能看该项、请求直接静默") +
                L10n.t("拒绝、不弹窗打扰你，申请方明示已关闭；正在共享的") +
                L10n.t("立刻停止。开关与「长期授权管理」同一份记录、两处同步。") +
                L10n.t("例外：截屏/屏幕每次仍弹安卓系统确认（系统规则）。") +
                L10n.t("「位置」是互通位置查看授权，群位置共享在上方按群设置。"),
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
        )
        if (grants.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                L10n.t("还没有长期授权记录。先到「长期授权管理」或成员页") +
                    L10n.t("开通，或对方首次请求时点同意开通（只弹这一次），") +
                    L10n.t("或你向对方申请且对方同意后互惠自动开通，") +
                    L10n.t("之后就能在这里逐项关，关后对方不能看该项。"),
                style = MaterialTheme.typography.body2,
            )
        }
        val now = System.currentTimeMillis()
        grants.forEach { grant ->
            val active = SharingFeatureSwitches.isActive(grant, now)
            val statusText = when {
                grant.revoked -> L10n.t("已全部关闭（授权已撤销）")
                grant.isExpiredAt(now) -> L10n.t("已过期，全部按关闭显示")
                else -> L10n.tp(L10n.t("生效中 · 已开 "), (grant.scopes.size), L10n.t(" 项"))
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
                    L10n.t("打开任意一项只开通这一项重新生效，不会恢复") +
                        L10n.t("以前的全部项；保存开关重置为关。"),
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
                label = L10n.t("允许对方保存到其手机"),
                checked = active && grant.saveAllowed,
                subtitle = if (active) {
                    L10n.t("与功能开关独立；关后对方只能看、不能保存。")
                } else {
                    L10n.t("先打开任意一项功能生效后，才能开保存。")
                },
                enabled = active && savingPeerId == null,
            ) { enabled ->
                applyToggle(grant, null, enabled, L10n.t("允许对方保存"))
            }
            if (savingPeerId == grant.granteeDeviceId) {
                Text(
                    L10n.t("保存中…"),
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
    SectionCard(title = L10n.t("群管理与成员"), modifier = modifier) {
        Text(
            L10n.tp("「", (group.name), L10n.t("」共 "), (members.size), L10n.t(" 人")) +
                if (isOwner) L10n.t("，你是群主") else L10n.t("，群主才能改名/换邀请码/移人/删群"),
            style = MaterialTheme.typography.body2,
        )
        members.forEach { member ->
            val blocked = member.deviceId in blockedIds
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "· ${member.displayName ?: member.deviceId.take(12)}" +
                        (if (member.role == "owner") L10n.t("（群主）") else "") +
                        (if (member.isMe) L10n.t("（我）") else "") +
                        (if (blocked) L10n.t("（已拉黑）") else ""),
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f),
                )
                if (!member.isMe) {
                    TextButton(
                        onClick = { onToggleBlock(member, blocked) },
                        enabled = !busy,
                    ) { Text(if (blocked) L10n.t("解除拉黑") else L10n.t("拉黑")) }
                }
                if (isOwner && !member.isMe) {
                    TextButton(
                        onClick = { onRemoveMember(member) },
                        enabled = !busy,
                    ) { Text(L10n.t("移出")) }
                }
            }
        }
        if (isOwner) {
            var newName by remember(group.groupId) { mutableStateOf(group.name) }
            var inviteCode by remember { mutableStateOf<String?>(null) }
            var confirmDelete by remember { mutableStateOf(false) }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(newName, { newName = it.take(64) },
                label = { Text(L10n.t("群组名称")) }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            PrimaryButton(L10n.t("保存群名"), busy) {
                if (newName.isNotBlank()) onRename(newName.trim())
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { onRegenerateInvite { inviteCode = it } },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text(L10n.t("重新生成邀请码（旧码失效）")) }
            inviteCode?.let { code ->
                Text(
                    L10n.tp(L10n.t("新邀请码："), (code), L10n.t("（只显示这一次，请发给家人）")),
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
            ) { Text(L10n.t("删除这个群组"), color = MaterialTheme.colors.error) }
            if (confirmDelete) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text(L10n.t("删除群组？")) },
                    text = {
                        Text(L10n.t("删除后邀请码、群内地点和位置记录都会清除，") +
                            L10n.t("成员将不再能看到彼此位置。此操作不能撤销。"))
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmDelete = false
                            onDeleteGroup()
                        }) { Text(L10n.t("确定删除")) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDelete = false }) {
                            Text(L10n.t("取消"))
                        }
                    },
                )
            }
        }
    }
}

// ------------------------------------------------------------ 设置项目框

/**
 * 设置项目 12 项，每项一个独立设置页（复用原有设置组件，
 * 一页只显示一项）。主页/群组页功能框下方的「设置项目」
 * 宫格与「更多功能」目录页宫格共用同一组件
 * （[MoreSettingsGridBox]）：主页点图标带区段名直接进该项
 * 独立页、返回回原处；目录页点图标进该项独立页、返回回
 * 目录页。不再切到「更多功能」长页往下翻定位。
 */
enum class MoreSection(val label: String) {
    GROUP_SELECT(L10n.t("选择群组")),
    HISTORY(L10n.t("位置历史")),
    FENCE(L10n.t("地点围栏")),
    SAFETY(L10n.t("安全与轨迹")),
    PRIVACY_ZONE(L10n.t("隐私区")),
    FALSE_LOCATION(L10n.t("假位置修正")),
    BATTERY(L10n.t("电量提醒")),
    PROFILE(L10n.t("个人空间")),
    NOTIFICATIONS(L10n.t("通知设置")),
    SHARING(L10n.t("共享设置")),
    FEATURE_SHARING(L10n.t("互通开关")),
    GROUP_MANAGE(L10n.t("群管理")),
    ;

    companion object {
        /** 路由参数（枚举名）还原设置项；无效/为空返回 null 显示目录页。 */
        fun fromWireName(name: String?): MoreSection? =
            entries.firstOrNull { it.name == name }
    }
}

/**
 * 按群设置的项：独立页顶部明示当前群组，作用对象与
 * 「选择群组」页的选择一致（跨独立页记住）。
 */
private val groupScopedSections = setOf(
    MoreSection.HISTORY,
    MoreSection.FENCE,
    MoreSection.SAFETY,
    MoreSection.BATTERY,
    MoreSection.SHARING,
    MoreSection.FEATURE_SHARING,
    MoreSection.GROUP_MANAGE,
)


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
 * 设置项目宫格：主页/群组页功能框下方与「更多功能」目录页
 * 共用同一组件，样式与功能宫格一致——白玉洁白毛玻璃圆角框、
 * 4 列红色圆形图标 + 图标下小字，两框同宽同圆角同描边、
 * 上下间隔 12dp，整体成套。点任一图标直接进入该项独立
 * 设置页修改；刚打开过的图标加深（深玫红底白图标，与功能
 * 图标使用中同一加深档，但不呼吸不带角标），回到目录页能
 * 看出上次去了哪项（主页那份不传选中态，恒闲置浅色）。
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
                text = L10n.t("设置项目"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = L10n.t("点图标进入该项设置页"),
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
                contentDescription = L10n.tp(L10n.t("打开"), (section.label), L10n.t("设置"))
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 与功能图标同一组件同一套红系：未选中闲置档
        // （浅粉底深玫红图标），选中加深档（深玫红底白图标）。
        UnifiedRedIcon(
            painter = section.iconPainter(),
            deepened = selected,
            size = 38.dp,
            iconSize = 21.dp,
        )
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
        if (selected) Text(L10n.t("已选"), color = AppColors.accentDark)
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
    "ACTIVE" -> L10n.t("活跃")
    "IDLE" -> L10n.t("空闲")
    "INACTIVE" -> L10n.t("不活跃")
    "NOT_SHARING" -> L10n.t("未共享")
    "GPS_OFF" -> L10n.t("定位已关")
    "MISSING_PERMISSIONS" -> L10n.t("缺权限")
    "BATTERY_SAVER_ON" -> L10n.t("省电模式")
    "TOO_MANY_REQUESTS" -> L10n.t("请求太频繁")
    "THROTTLING" -> L10n.t("限流中")
    "ACTIVE_NO_LOCATION" -> L10n.t("活跃但无位置")
    "IDLE_NO_LOCATION" -> L10n.t("空闲且无位置")
    else -> statusType ?: ""
}

private fun formatTime(ms: Long?): String {
    if (ms == null || ms <= 0) return L10n.t("时间未知")
    return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))
}

