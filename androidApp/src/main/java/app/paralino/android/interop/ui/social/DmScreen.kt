package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import android.Manifest
import android.content.Intent
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.friend.FriendResult
import app.paralino.android.interop.social.DmE2e
import app.paralino.android.interop.social.DmMessage
import app.paralino.android.interop.social.ScheduledDm
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.social.SocialFavorite
import app.paralino.android.interop.social.SocialLocalStore
import app.paralino.android.interop.social.SocialResult
import app.paralino.core.ui.theme.AppColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DM_STICKERS = listOf(
    "😀", "😂", "🥰", "😍", "😘", "🤗", "😴", "🤔",
    "👍", "👏", "🙏", "💪", "❤️", "🌸", "🎉", "🍰",
    "🐶", "🐱", "🐰", "🌈", "☀️", "🌙", "⭐", "🔥",
)

/**
 * 好友 1v1 聊天：文字/图片/文件/语音录制发送/表情贴纸/已读。
 * 长按消息可置顶（本机顶部置顶条）/收藏/复制；输入草稿本机保存；
 * 每 5 秒拉新消息并同步已读。只能和好友聊（服务器校验）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DmScreen(
    client: SocialClient,
    localStore: SocialLocalStore,
    myAccountId: String?,
    peerAccountId: String,
    peerName: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val conversationKey = "dm:$peerAccountId"
    var messages by remember(peerAccountId) {
        mutableStateOf<List<DmMessage>>(emptyList())
    }
    var nextCursor by remember(peerAccountId) { mutableStateOf<String?>(null) }
    var loading by remember(peerAccountId) { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var input by remember(peerAccountId) {
        mutableStateOf(localStore.draft(conversationKey))
    }
    var sending by remember { mutableStateOf(false) }
    var showStickers by remember { mutableStateOf(false) }
    var pinnedIds by remember(peerAccountId) {
        mutableStateOf(localStore.pinnedMessages(conversationKey))
    }
    var menuMessage by remember { mutableStateOf<DmMessage?>(null) }
    var quoteMessage by remember(peerAccountId) {
        mutableStateOf<DmMessage?>(null)
    }
    var playingId by remember { mutableStateOf<String?>(null) }
    var selectMode by remember(peerAccountId) { mutableStateOf(false) }
    var selectedIds by remember(peerAccountId) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var showForwardPicker by remember { mutableStateOf(false) }
    var favoriteStickers by remember {
        mutableStateOf<List<String>>(emptyList())
    }
    var customSticker by remember { mutableStateOf("") }
    var scheduled by remember(peerAccountId) {
        mutableStateOf<List<ScheduledDm>>(emptyList())
    }
    var showSchedule by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val mediaPlayer = remember { MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { mediaPlayer.stop() }
            mediaPlayer.release()
        }
    }

    // 对方全部设备的加密公钥（好友列表 devices 下发，
    // 修复轮9 多设备：每台独立密钥，发送为每台各加密
    // 一份）；拿不到（对方旧版/未登记）明示并确认后
    // 才走明文，不悄悄降级。
    var peerEncKeys by remember(peerAccountId) {
        mutableStateOf<List<String>>(emptyList())
    }
    // 对方有几台设备没开通加密（这几台看不了加密消息）。
    var peerNoKeyDeviceCount by remember(peerAccountId) {
        mutableStateOf(0)
    }
    var peerKeyChecked by remember(peerAccountId) {
        mutableStateOf(false)
    }
    val peerFingerprints: List<String>
        get() = peerEncKeys.mapNotNull { DmE2e.fingerprint(it) }
    // 发送拦截确认（指纹变化/明文降级）：待发动作先存下，
    // 用户确认才真正发，取消就丢弃（输入框内容保留）。
    var pendingSendConfirm by remember(peerAccountId) {
        mutableStateOf<String?>(null)
    }
    var pendingSendAction by remember(peerAccountId) {
        mutableStateOf<(() -> Unit)?>(null)
    }
    var plaintextConfirmedThisSession by remember(peerAccountId) {
        mutableStateOf(false)
    }
    // 拦截取消时把文字还给输入框，不让用户重打。
    var pendingRestoreText by remember(peerAccountId) {
        mutableStateOf<String?>(null)
    }
    // 修复轮8：打开私聊时检查本机密钥是否到期轮换
    // （30 天），轮换后重新登记发布新公钥；失败不挡聊天，
    // 下次打开再试。
    LaunchedEffect(Unit) {
        val rotated = runCatching {
            app.paralino.android.interop.crypto.DeviceEncryptionKey(
                context.applicationContext,
            ).rotateIfNeeded()
        }.getOrDefault(false)
        if (rotated) {
            ServerConfig.groupClient(context).refreshedDeviceToken()
            notice = L10n.t(
                "本机加密密钥已按周期换新，旧消息仍能解；好友那边会看到新指纹",
            )
        }
    }
    var showE2eInfo by remember { mutableStateOf(false) }
    var verifiedRefresh by remember { mutableStateOf(0) }
    LaunchedEffect(peerAccountId) {
        when (val result = ServerConfig.friendClient(context).list()) {
            is FriendResult.Success -> {
                val peer = result.data.friends
                    .firstOrNull { it.accountId == peerAccountId }
                val deviceKeys = peer?.devices.orEmpty()
                    .mapNotNull {
                        it.encPublicKeyBase64?.takeIf { key ->
                            key.isNotBlank()
                        }
                    }
                    .distinct()
                // 账号级公钥是代表设备的，不在 devices 里时
                // 也算一台收件设备，别漏加密。
                peerEncKeys = if (
                    peer?.encPublicKeyBase64.isNullOrBlank() ||
                    peer?.encPublicKeyBase64 in deviceKeys
                ) {
                    deviceKeys
                } else {
                    deviceKeys + peer!!.encPublicKeyBase64!!
                }
                peerNoKeyDeviceCount = peer?.devices.orEmpty()
                    .count { it.encPublicKeyBase64.isNullOrBlank() }
            }
            is FriendResult.Failed -> Unit
        }
        peerKeyChecked = true
    }

    fun decryptIncoming(list: List<DmMessage>): List<DmMessage> =
        list.map { message ->
            if (message.e2e && message.text.isNullOrBlank()
                && !message.ciphertext.isNullOrBlank()
            ) {
                val plain = DmE2e.decrypt(context, message.ciphertext)
                message.copy(
                    text = plain ?: L10n.t(
                        "🔒 加密消息（这台手机解不开：可能换过手机或重装过）",
                    ),
                )
            } else {
                message
            }
        }

    fun merge(incoming: List<DmMessage>) {
        // 本地已解密/明文回填的版本优先，不被服务器密文覆盖。
        val localById = messages.associateBy { it.id }
        val merged = decryptIncoming(incoming).map { message ->
            val local = localById[message.id]
            if (local != null && !local.text.isNullOrBlank()
                && (message.text.isNullOrBlank()
                    || message.text.startsWith("🔒"))
            ) {
                message.copy(text = local.text)
            } else {
                message
            }
        }
        val byId = (messages + merged).associateBy { it.id }
        messages = byId.values.sortedBy { it.createdAtMs ?: 0L }
    }

    fun markRead(list: List<DmMessage>) {
        val lastPeer = list.lastOrNull { !it.isMine(myAccountId) } ?: return
        scope.launch { client.markDmRead(peerAccountId, lastPeer.id) }
    }

    // 打开拉历史，之后增量刷新。耗电优化：有新消息 5 秒一轮，
    // 无新消息逐步退避到 30 秒，失败退避到 60 秒；新消息一到
    // 立刻回到 5 秒。已读只在有未读时同步，不再每轮都发。
    LaunchedEffect(peerAccountId) {
        var intervalMs = 5_000L
        while (true) {
            when (val result = client.dmHistory(peerAccountId)) {
                is SocialResult.Success -> {
                    val knownIds = messages.map { it.id }.toSet()
                    val hasNew = result.data.messages
                        .any { it.id !in knownIds }
                    merge(result.data.messages)
                    if (nextCursor == null) {
                        nextCursor = result.data.nextCursor
                    }
                    error = null
                    val lastPeer = result.data.messages
                        .lastOrNull { !it.isMine(myAccountId) }
                    if (lastPeer != null && lastPeer.readAtMs == null) {
                        markRead(result.data.messages)
                    }
                    intervalMs = if (hasNew) {
                        5_000L
                    } else {
                        (intervalMs * 2).coerceAtMost(30_000L)
                    }
                }
                is SocialResult.Failed -> {
                    if (messages.isEmpty()) error = result.message
                    intervalMs = (intervalMs * 2).coerceAtMost(60_000L)
                }
            }
            loading = false
            delay(intervalMs)
        }
    }
    // 表情收藏 + 待发的定时消息（服务器同步）。
    LaunchedEffect(peerAccountId) {
        when (val result = client.stickerFavorites()) {
            is SocialResult.Success -> favoriteStickers = result.data
            is SocialResult.Failed -> Unit
        }
        when (val result = client.scheduledDms(peerAccountId)) {
            is SocialResult.Success -> scheduled = result.data
            is SocialResult.Failed -> Unit
        }
    }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun send(
        text: String? = null,
        imageDataUrl: String? = null,
        fileName: String? = null,
        fileDataUrl: String? = null,
        voiceDataUrl: String? = null,
        voiceMs: Long? = null,
        sticker: String? = null,
    ) {
        val plainText = text?.takeIf { it.isNotBlank() }
        val onlyText = plainText != null && imageDataUrl == null
            && fileDataUrl == null && voiceDataUrl == null
            && sticker == null
        if (onlyText && !peerKeyChecked) {
            // 对方设备公钥还没拉回来：等它回来再走加密/
            // 拦截判断，不抢发明文。最多等 5 秒，超时
            // 按没开通加密走确认流程。
            notice = L10n.t("正在确认对方的加密设备，稍等一下…")
            scope.launch {
                var waited = 0L
                while (!peerKeyChecked && waited < 5_000L) {
                    delay(200L)
                    waited += 200L
                }
                if (!peerKeyChecked) peerKeyChecked = true
                send(
                    text, imageDataUrl, fileName, fileDataUrl,
                    voiceDataUrl, voiceMs, sticker,
                )
            }
            return
        }
        if (onlyText && peerKeyChecked) {
            // 修复轮9 拦截一：已核验过的指纹集合变了
            // （对方新增设备/换机/轮换，或公钥被偷换），
            // 先拦下，用户确认后才发，并更新核验集合。
            val status = app.paralino.android.interop.social
                .E2eVerifiedStore.statusForSet(
                    context, peerAccountId, peerFingerprints,
                )
            if (status == app.paralino.android.interop.social
                    .E2eVerifiedStore.Status.CHANGED
            ) {
                pendingRestoreText = text
                pendingSendConfirm = "fingerprint_changed"
                pendingSendAction = {
                    app.paralino.android.interop.social
                        .E2eVerifiedStore.markVerifiedSet(
                            context, peerAccountId, peerFingerprints,
                        )
                    verifiedRefresh += 1
                    doSend(
                        text, imageDataUrl, fileName, fileDataUrl,
                        voiceDataUrl, voiceMs, sticker,
                    )
                }
                return
            }
            // 修复轮9 拦截二：对方没开通加密、只能明文发，
            // 本次聊天第一次要用户确认，不悄悄降级。
            if (peerEncKeys.isEmpty() &&
                !plaintextConfirmedThisSession
            ) {
                pendingRestoreText = text
                pendingSendConfirm = "plaintext_downgrade"
                pendingSendAction = {
                    plaintextConfirmedThisSession = true
                    doSend(
                        text, imageDataUrl, fileName, fileDataUrl,
                        voiceDataUrl, voiceMs, sticker,
                    )
                }
                return
            }
        }
        doSend(
            text, imageDataUrl, fileName, fileDataUrl,
            voiceDataUrl, voiceMs, sticker,
        )
    }

    fun doSend(
        text: String? = null,
        imageDataUrl: String? = null,
        fileName: String? = null,
        fileDataUrl: String? = null,
        voiceDataUrl: String? = null,
        voiceMs: Long? = null,
        sticker: String? = null,
    ) {
        sending = true
        scope.launch {
            // 纯文字 + 对方有加密公钥 -> 端到端加密发送，
            // 对方每台设备各一份（修复轮9 多设备）；
            // 图片/文件/语音/贴纸仍原通道（界面有明示）。
            val plainText = text?.takeIf { it.isNotBlank() }
            val onlyText = plainText != null && imageDataUrl == null
                && fileDataUrl == null && voiceDataUrl == null
                && sticker == null
            val encrypted = if (onlyText && peerEncKeys.isNotEmpty()) {
                // 对方多台时附带本机公钥，自己换设备/刷新后
                // 也能回看；对方只有一台时保持 v1 兼容旧版。
                val recipients = if (peerEncKeys.size >= 2) {
                    val mine = runCatching {
                        app.paralino.android.interop.crypto
                            .DeviceEncryptionKey(
                                context.applicationContext,
                            ).publicKeyBase64()
                    }.getOrNull()
                    peerEncKeys + listOfNotNull(mine)
                } else {
                    peerEncKeys
                }
                DmE2e.encryptForDevicesResult(recipients, plainText!!)
            } else {
                null
            }
            val ciphertext = encrypted?.first
            if (onlyText && peerKeyChecked && ciphertext == null) {
                notice = L10n.t(
                    "对方还没开通加密（旧版本），这条按普通消息发，服务器能看到内容",
                )
            } else if (onlyText && ciphertext != null) {
                val peerCovered = peerFingerprints.count {
                    it in (encrypted?.second ?: emptySet())
                }
                val uncovered = peerNoKeyDeviceCount +
                    (peerEncKeys.size - peerCovered).coerceAtLeast(0)
                if (uncovered > 0) {
                    // 有设备没开通加密/公钥坏掉：明示看不了。
                    notice = L10n.tp(
                        L10n.t("已加密发送，但对方有 "),
                        uncovered,
                        L10n.t(" 台设备没开通加密，这条在那几台上看不了"),
                    )
                }
            }
            when (
                val result = client.sendDm(
                    toAccountId = peerAccountId,
                    text = if (ciphertext != null) null else text,
                    e2eCiphertext = ciphertext,
                    imageDataUrl = imageDataUrl,
                    fileName = fileName,
                    fileDataUrl = fileDataUrl,
                    voiceDataUrl = voiceDataUrl,
                    voiceMs = voiceMs,
                    sticker = sticker,
                    quoteId = quoteMessage?.id,
                )
            ) {
                is SocialResult.Success -> {
                    // 自己发的加密消息服务器只有密文，本地明文回填。
                    val shown = if (ciphertext != null) {
                        result.data.copy(text = plainText)
                    } else {
                        result.data
                    }
                    merge(listOf(shown))
                    quoteMessage = null
                    error = null
                }
                is SocialResult.Failed -> error = result.message
            }
            sending = false
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val dataUrl = imageUriToDataUrl(context, uri)
                if (dataUrl == null) {
                    error = L10n.t("这张图片读不了或太大了，换一张试试")
                } else {
                    send(imageDataUrl = dataUrl)
                }
            }
        }
    }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val picked = fileUriToDataUrl(context, uri)
                if (picked == null) {
                    error = L10n.t("文件读不了或超过 5MB，换个小一点的")
                } else {
                    send(fileName = picked.name, fileDataUrl = picked.dataUrl)
                }
            }
        }
    }

    // 语音录制：点开始、再点结束并发送；最短 1 秒才发。
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var recordStartMs by remember { mutableStateOf(0L) }
    var recording by remember { mutableStateOf(false) }

    fun stopRecording(sendIt: Boolean) {
        val current = recorder
        recorder = null
        recording = false
        val file = recordFile
        recordFile = null
        val durationMs = System.currentTimeMillis() - recordStartMs
        runCatching { current?.stop() }
        runCatching { current?.release() }
        if (!sendIt || file == null) {
            file?.delete()
            return
        }
        if (durationMs < 1_000L) {
            file.delete()
            notice = L10n.t("录音太短了，按住多说一会儿（至少 1 秒）")
            return
        }
        scope.launch {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            file.delete()
            if (bytes == null || bytes.isEmpty()) {
                error = L10n.t("录音没录上，请再试一次")
            } else {
                send(
                    voiceDataUrl = bytesToDataUrl("audio/mp4", bytes),
                    voiceMs = durationMs,
                )
            }
        }
    }

    fun startRecording() {
        val file = File(
            context.cacheDir,
            "dm_voice_${System.currentTimeMillis()}.m4a",
        )
        @Suppress("DEPRECATION")
        val newRecorder = MediaRecorder()
        runCatching {
            newRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            newRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            newRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            newRecorder.setOutputFile(file.absolutePath)
            newRecorder.prepare()
            newRecorder.start()
        }.onSuccess {
            recorder = newRecorder
            recordFile = file
            recordStartMs = System.currentTimeMillis()
            recording = true
            notice = L10n.t("正在录音…再点一次「结束发送」")
        }.onFailure {
            runCatching { newRecorder.release() }
            error = L10n.t("录音启动失败，请检查麦克风权限")
        }
    }

    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startRecording()
        } else {
            error = L10n.t("没有麦克风权限，发不了语音。可在系统设置里打开。")
        }
    }
    // 本地语音转文字（听写）：说的话变文字进输入框，可改再发。
    // 优先离线识别（声音不出手机）；无离线包时系统可能在线
    // 识别，错误文案在 SpeechDictation 内明示。
    var dictating by remember { mutableStateOf(false) }
    var dictationBaseInput by remember { mutableStateOf("") }
    val dictation = remember(context) {
        SpeechDictation(
            context = context.applicationContext,
            onPartial = { text ->
                input = (dictationBaseInput + text).take(2000)
            },
            onFinal = { text ->
                input = (dictationBaseInput + text).take(2000)
                localStore.saveDraft(conversationKey, input)
                notice = L10n.t("已转成文字，检查没错再点发送")
            },
            onError = { message -> error = message },
            onListeningChanged = { listening -> dictating = listening },
        )
    }
    val dictationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            dictationBaseInput = input
            dictation.start()
        } else {
            error = L10n.t("没有麦克风权限，转不了文字。可在系统设置里打开。")
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (recorder != null) stopRecording(sendIt = false)
            dictation.destroy()
        }
    }

    fun playVoice(message: DmMessage) {
        val url = message.voiceUrl ?: return
        if (playingId == message.id) {
            runCatching { mediaPlayer.stop() }
            playingId = null
            return
        }
        scope.launch {
            val bytes = client.fetchBytes(url)
            if (bytes == null) {
                error = L10n.t("语音下载失败，请稍后重试")
                return@launch
            }
            val file = File(context.cacheDir, "dm_play_${message.id}.m4a")
            runCatching { file.writeBytes(bytes) }
            runCatching {
                mediaPlayer.reset()
                mediaPlayer.setDataSource(file.absolutePath)
                mediaPlayer.setOnCompletionListener { playingId = null }
                mediaPlayer.prepare()
                mediaPlayer.start()
                playingId = message.id
            }.onFailure {
                error = L10n.t("这条语音播不了")
                playingId = null
            }
        }
    }

    fun openFile(message: DmMessage) {
        val url = message.fileUrl ?: return
        scope.launch {
            val bytes = client.fetchBytes(url)
            if (bytes == null) {
                error = L10n.t("文件下载失败，请稍后重试")
                return@launch
            }
            val safeName = (message.fileName ?: "file")
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val dir = File(context.cacheDir, "vault-export").apply { mkdirs() }
            val file = File(dir, safeName)
            runCatching { file.writeBytes(bytes) }
            runCatching {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(
                        uri,
                        context.contentResolver.getType(uri)
                            ?: "application/octet-stream",
                    )
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, L10n.t("打开文件")),
                )
            }.onFailure {
                error = L10n.t("手机上没有能打开这个文件的应用")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = peerName, onBack = onBack) {
            if (!selectMode) {
                // 修复轮8：🔒 指纹核验入口；已核验显示 ✓，
                // 指纹变化显示 ⚠ 提醒重新核对。
                val verifiedStatus = remember(
                    peerFingerprints, verifiedRefresh,
                ) {
                    app.paralino.android.interop.social.E2eVerifiedStore
                        .statusForSet(
                            context, peerAccountId, peerFingerprints,
                        )
                }
                TextButton(onClick = { showE2eInfo = true }) {
                    Text(
                        text = when (verifiedStatus) {
                            app.paralino.android.interop.social
                                .E2eVerifiedStore.Status.VERIFIED ->
                                L10n.t("🔒✓")
                            app.paralino.android.interop.social
                                .E2eVerifiedStore.Status.CHANGED ->
                                L10n.t("🔒⚠")
                            else -> L10n.t("🔒")
                        },
                        color = socialAccentTextColor(),
                    )
                }
                TextButton(onClick = {
                    selectMode = true
                    selectedIds = emptySet()
                }) {
                    Text(L10n.t("多选"), color = socialAccentTextColor())
                }
            }
        }
        if (pendingSendConfirm != null) {
            val fingerprintChanged =
                pendingSendConfirm == "fingerprint_changed"
            AlertDialog(
                onDismissRequest = {
                    pendingSendConfirm = null
                    pendingSendAction = null
                    pendingRestoreText?.let {
                        if (input.isBlank()) input = it
                    }
                    pendingRestoreText = null
                },
                title = {
                    Text(
                        L10n.t(
                            if (fingerprintChanged) {
                                "⚠ 对方加密指纹变了，先确认再发"
                            } else {
                                "对方没开通加密，这条只能明文发"
                            },
                        ),
                    )
                },
                text = {
                    Text(
                        L10n.t(
                            if (fingerprintChanged) {
                                "对方的设备指纹和你核验过的不一样：可能是对方新增/换了手机或密钥轮换，也可能是公钥被偷换。建议先打电话对一遍指纹（点 🔒 查看）。确认是对方本人再发送，发送后按新指纹记为已核验。"
                            } else {
                                "对方还没开通端到端加密（旧版本或未登记设备），这条消息服务器能看到内容。确认后本次聊天不再重复提醒；对方升级开通加密后会自动加密。"
                            },
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val action = pendingSendAction
                        pendingSendConfirm = null
                        pendingSendAction = null
                        pendingRestoreText = null
                        action?.invoke()
                    }) {
                        Text(
                            L10n.t(
                                if (fingerprintChanged) {
                                    "我确认是对方，发送"
                                } else {
                                    "知道了，明文发送"
                                },
                            ),
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        pendingSendConfirm = null
                        pendingSendAction = null
                        pendingRestoreText?.let {
                            if (input.isBlank()) input = it
                        }
                        pendingRestoreText = null
                    }) { Text(L10n.t("先不发")) }
                },
            )
        }
        if (showE2eInfo) {
            val myFingerprint = DmE2e.myFingerprint(context)
            val verifiedStatus = app.paralino.android.interop.social
                .E2eVerifiedStore
                .statusForSet(context, peerAccountId, peerFingerprints)
            AlertDialog(
                onDismissRequest = { showE2eInfo = false },
                title = { Text(L10n.t("🔒 加密核验")) },
                text = {
                    Column {
                        Text(
                            text = if (peerEncKeys.isEmpty()) {
                                L10n.t(
                                    "对方还没开通加密（旧版本或未登记），纯文字只能明文发，发送前会提醒你确认。",
                                )
                            } else {
                                L10n.tp(
                                    L10n.t(
                                        "纯文字消息端到端加密，服务器只能看到密文。对方有 ",
                                    ),
                                    peerEncKeys.size,
                                    L10n.t(
                                        " 台设备开通了加密，每台都能解；图片、文件、语音还没加密。",
                                    ),
                                    if (peerNoKeyDeviceCount > 0) {
                                        L10n.tp(
                                            L10n.t("另有 "),
                                            peerNoKeyDeviceCount,
                                            L10n.t(
                                                " 台设备没开通加密，那几台看不了加密消息。",
                                            ),
                                        )
                                    } else {
                                        ""
                                    },
                                )
                            },
                            style = MaterialTheme.typography.body2,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = L10n.tp(
                                peerName,
                                L10n.t(" 的公钥指纹"),
                            ),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.body2,
                        )
                        Text(
                            text = peerFingerprints
                                .joinToString("\n")
                                .ifBlank { L10n.t("（暂无）") },
                            style = MaterialTheme.typography.body1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = L10n.t("我的公钥指纹"),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.body2,
                        )
                        Text(
                            text = myFingerprint ?: L10n.t("（暂无）"),
                            style = MaterialTheme.typography.body1.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = when (verifiedStatus) {
                                app.paralino.android.interop.social
                                    .E2eVerifiedStore.Status.VERIFIED ->
                                    L10n.t(
                                        "✓ 已核验：这串指纹和你核对过的一致。",
                                    )
                                app.paralino.android.interop.social
                                    .E2eVerifiedStore.Status.CHANGED ->
                                    L10n.t(
                                        "⚠ 指纹和上次核验时不一样了：对方可能换了手机或密钥轮换，也可能是公钥被偷换。请当面或打电话重新对一遍再标记。",
                                    )
                                else -> L10n.t(
                                    "还没核验：当面或打电话和对方对一遍指纹，完全一致再点「标记已核验」。",
                                )
                            },
                            style = MaterialTheme.typography.body2,
                            color = socialAccentTextColor(),
                        )
                    }
                },
                confirmButton = {
                    if (peerFingerprints.isNotEmpty() &&
                        verifiedStatus != app.paralino.android.interop
                            .social.E2eVerifiedStore.Status.VERIFIED
                    ) {
                        TextButton(onClick = {
                            app.paralino.android.interop.social
                                .E2eVerifiedStore.markVerifiedSet(
                                    context,
                                    peerAccountId,
                                    peerFingerprints,
                                )
                            verifiedRefresh += 1
                            showE2eInfo = false
                            notice = L10n.t("已标记核验")
                        }) { Text(L10n.t("标记已核验")) }
                    }
                },
                dismissButton = {
                    Row {
                        if (verifiedStatus == app.paralino.android
                                .interop.social.E2eVerifiedStore
                                .Status.VERIFIED
                        ) {
                            TextButton(onClick = {
                                app.paralino.android.interop.social
                                    .E2eVerifiedStore.clearVerified(
                                        context, peerAccountId,
                                    )
                                verifiedRefresh += 1
                                showE2eInfo = false
                            }) { Text(L10n.t("取消核验")) }
                        }
                        TextButton(
                            onClick = { showE2eInfo = false },
                        ) { Text(L10n.t("关闭")) }
                    }
                },
            )
        }
        if (selectMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(socialInsetColor())
                    .border(1.dp, socialBorderColor(), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = L10n.tp(
                        L10n.t("已选 "),
                        selectedIds.size,
                        L10n.t(" 条"),
                    ),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = selectedIds.isNotEmpty(),
                    onClick = { showForwardPicker = true },
                ) { Text(L10n.t("转发"), color = socialAccentTextColor()) }
                TextButton(
                    enabled = selectedIds.isNotEmpty(),
                    onClick = {
                        val ids = selectedIds.toList()
                        scope.launch {
                            when (
                                val result =
                                    client.deleteDmMessages(ids)
                            ) {
                                is SocialResult.Success -> {
                                    messages = messages.filterNot {
                                        it.id in ids
                                    }
                                    notice = L10n.t(
                                        "已删除（只删你这边，对方还在）",
                                    )
                                }
                                is SocialResult.Failed ->
                                    error = result.message
                            }
                            selectMode = false
                            selectedIds = emptySet()
                        }
                    },
                ) { Text(L10n.t("删除"), color = AppColors.roseStrong) }
                TextButton(onClick = {
                    selectMode = false
                    selectedIds = emptySet()
                }) { Text(L10n.t("取消")) }
            }
        }
        // 置顶条：本机置顶的消息摘要，点条跳到该消息附近（列表定位）。
        val pinnedMessages = messages.filter { it.id in pinnedIds }
        if (pinnedMessages.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(socialInsetColor())
                    .border(1.dp, socialBorderColor(), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = L10n.t("📌 置顶消息（只在这台手机）"),
                    style = MaterialTheme.typography.caption,
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.Bold,
                )
                pinnedMessages.forEach { pinned ->
                    Text(
                        text = pinned.summary,
                        style = MaterialTheme.typography.body2,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable {
                                val index = messages.indexOfFirst {
                                    it.id == pinned.id
                                }
                                if (index >= 0) {
                                    scope.launch {
                                        listState.animateScrollToItem(index)
                                    }
                                }
                            }
                            .padding(vertical = 3.dp),
                    )
                }
            }
        }
        error?.let {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                SocialErrorBar(it)
            }
        }
        notice?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.body2,
                color = socialAccentTextColor(),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (nextCursor != null && messages.isNotEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(onClick = {
                    scope.launch {
                        when (
                            val result =
                                client.dmHistory(peerAccountId, nextCursor)
                        ) {
                            is SocialResult.Success -> {
                                merge(result.data.messages)
                                nextCursor = result.data.nextCursor
                            }
                            is SocialResult.Failed -> error = result.message
                        }
                    }
                }) {
                    Text(L10n.t("加载更早的消息"), color = socialAccentTextColor())
                }
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            when {
                loading && messages.isEmpty() -> SocialLoading()
                messages.isEmpty() -> SocialEmpty(
                    L10n.t("还没有聊过。发第一句打个招呼吧，") +
                        L10n.t("图片、文件、语音、贴纸都能发。"),
                )
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                      Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selectMode) {
                            Text(
                                text = if (message.id in selectedIds) {
                                    "☑"
                                } else {
                                    "☐"
                                },
                                fontSize = 22.sp,
                                color = socialAccentTextColor(),
                                modifier = Modifier
                                    .combinedClickable {
                                        selectedIds =
                                            if (message.id in selectedIds) {
                                                selectedIds - message.id
                                            } else {
                                                selectedIds + message.id
                                            }
                                    }
                                    .padding(end = 8.dp),
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                        DmBubble(
                            client = client,
                            message = message,
                            mine = message.isMine(myAccountId),
                            peerName = peerName,
                            peerAccountId = peerAccountId,
                            pinned = message.id in pinnedIds,
                            playing = playingId == message.id,
                            onLongClick = {
                                if (selectMode) {
                                    selectedIds =
                                        if (message.id in selectedIds) {
                                            selectedIds - message.id
                                        } else {
                                            selectedIds + message.id
                                        }
                                } else {
                                    menuMessage = message
                                }
                            },
                            onPlayVoice = { playVoice(message) },
                            onOpenFile = { openFile(message) },
                        )
                        }
                      }
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
        quoteMessage?.let { quoted ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(socialInsetColor())
                    .border(1.dp, socialBorderColor(), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = L10n.tp(
                        L10n.t("引用："),
                        quoted.summary,
                    ),
                    style = MaterialTheme.typography.body2,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { quoteMessage = null }) {
                    Text(L10n.t("取消引用"), color = AppColors.roseStrong)
                }
            }
        }
        if (showStickers) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colors.surface)
                    .border(1.dp, socialBorderColor(), RoundedCornerShape(14.dp))
                    .padding(10.dp),
            ) {
                Text(
                    text = L10n.t("点一个贴纸直接发送；长按可收藏/取消收藏，收藏的在最上面一行"),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
                if (favoriteStickers.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        L10n.t("★ 我的收藏"),
                        style = MaterialTheme.typography.caption,
                        color = socialAccentTextColor(),
                        fontWeight = FontWeight.Bold,
                    )
                    favoriteStickers.chunked(4).forEach { row ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            row.forEach { sticker ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp)
                                        .combinedClickable(
                                            onClick = {
                                                showStickers = false
                                                send(sticker = sticker)
                                            },
                                            onLongClick = {
                                                scope.launch {
                                                    when (
                                                        val result = client
                                                            .setStickerFavorite(
                                                                sticker,
                                                                favorite = false,
                                                            )
                                                    ) {
                                                        is SocialResult
                                                            .Success -> {
                                                            favoriteStickers =
                                                                result.data
                                                            notice = L10n.t(
                                                                "已取消收藏这个表情",
                                                            )
                                                        }
                                                        is SocialResult
                                                            .Failed ->
                                                            error =
                                                                result.message
                                                    }
                                                }
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        sticker,
                                        fontSize = if (sticker.length > 4) {
                                            16.sp
                                        } else {
                                            26.sp
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                DM_STICKERS.chunked(8).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        row.forEach { sticker ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .combinedClickable(
                                        onClick = {
                                            showStickers = false
                                            send(sticker = sticker)
                                        },
                                        onLongClick = {
                                            val favorite =
                                                sticker !in favoriteStickers
                                            scope.launch {
                                                when (
                                                    val result = client
                                                        .setStickerFavorite(
                                                            sticker,
                                                            favorite,
                                                        )
                                                ) {
                                                    is SocialResult
                                                        .Success -> {
                                                        favoriteStickers =
                                                            result.data
                                                        notice = if (favorite) {
                                                            L10n.t(
                                                                "已收藏这个表情，下次在最上面一行",
                                                            )
                                                        } else {
                                                            L10n.t(
                                                                "已取消收藏这个表情",
                                                            )
                                                        }
                                                    }
                                                    is SocialResult
                                                        .Failed ->
                                                        error = result.message
                                                }
                                            }
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(sticker, fontSize = 26.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = customSticker,
                        onValueChange = {
                            customSticker = it.take(64)
                        },
                        placeholder = {
                            Text(L10n.t("自己打一个表情，如 (^_^) 或 🌸🌸🌸"))
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    SocialPrimaryButton(
                        text = L10n.t("收藏"),
                        enabled = customSticker.isNotBlank(),
                    ) {
                        val sticker = customSticker.trim()
                        scope.launch {
                            when (
                                val result = client.setStickerFavorite(
                                    sticker,
                                    favorite = true,
                                )
                            ) {
                                is SocialResult.Success -> {
                                    favoriteStickers = result.data
                                    customSticker = ""
                                    notice = L10n.t(
                                        "自定义表情已收藏，点它就能发",
                                    )
                                }
                                is SocialResult.Failed ->
                                    error = result.message
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { showStickers = !showStickers }) {
                Text("😊", fontSize = 20.sp)
            }
            TextButton(onClick = { imagePicker.launch("image/*") }) {
                Text("🖼", fontSize = 18.sp)
            }
            TextButton(onClick = { filePicker.launch("*/*") }) {
                Text("📎", fontSize = 18.sp)
            }
            TextButton(
                enabled = input.isNotBlank(),
                onClick = { showSchedule = true },
            ) {
                Text(
                    L10n.t("🕐 定时发送"),
                    fontSize = 14.sp,
                    color = if (input.isNotBlank()) {
                        AppColors.accentDark
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.35f)
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
            TextButton(
                onClick = {
                    if (recording) {
                        stopRecording(sendIt = true)
                    } else {
                        micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
            ) {
                Text(
                    if (recording) L10n.t("⏹ 结束发送") else "🎙",
                    fontSize = if (recording) 14.sp else 18.sp,
                    color = if (recording) {
                        AppColors.roseStrong
                    } else {
                        MaterialTheme.colors.onSurface
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
            TextButton(
                onClick = {
                    if (dictating) {
                        dictation.stop()
                    } else {
                        dictationPermission.launch(
                            Manifest.permission.RECORD_AUDIO,
                        )
                    }
                },
            ) {
                Text(
                    if (dictating) {
                        L10n.t("⏹ 正在听…点停")
                    } else {
                        L10n.t("🎤转文字")
                    },
                    fontSize = 14.sp,
                    color = if (dictating) {
                        AppColors.roseStrong
                    } else {
                        MaterialTheme.colors.onSurface
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (scheduled.isNotEmpty()) {
            Text(
                text = L10n.tp(
                    L10n.t("🕐 有 "),
                    scheduled.size,
                    L10n.t(" 条定时消息待发，点「定时发送」可查看/取消"),
                ),
                style = MaterialTheme.typography.caption,
                color = socialAccentTextColor(),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it.take(2000)
                    localStore.saveDraft(conversationKey, input)
                },
                placeholder = { Text(L10n.t("输入消息…")) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                maxLines = 4,
            )
            Spacer(Modifier.width(8.dp))
            SocialPrimaryButton(
                text = if (sending) L10n.t("发送中…") else L10n.t("发送"),
                enabled = input.isNotBlank() && !sending,
            ) {
                val text = input.trim()
                input = ""
                localStore.clearDraft(conversationKey)
                send(text = text)
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    menuMessage?.let { message ->
        val pinned = message.id in pinnedIds
        val favorited = localStore.isFavorite("dm:${message.id}")
        AlertDialog(
            onDismissRequest = { menuMessage = null },
            title = { Text(message.summary) },
            text = {
                Column {
                    TextButton(onClick = {
                        pinnedIds = localStore.toggleMessagePin(
                            conversationKey,
                            message.id,
                        )
                        menuMessage = null
                        notice = if (pinned) {
                            L10n.t("已取消置顶")
                        } else {
                            L10n.t("已置顶到聊天顶部（只在这台手机）")
                        }
                    }) {
                        Text(
                            if (pinned) L10n.t("取消置顶") else L10n.t("📌 置顶这条消息"),
                            color = socialAccentTextColor(),
                        )
                    }
                    TextButton(onClick = {
                        val nowFavorite = localStore.toggleFavorite(
                            SocialFavorite(
                                id = "dm:${message.id}",
                                kind = "dm",
                                title = peerName,
                                body = message.summary,
                            ),
                        )
                        menuMessage = null
                        notice = if (nowFavorite) {
                            L10n.t("已收藏到本机（我 → 我的收藏）")
                        } else {
                            L10n.t("已取消收藏")
                        }
                    }) {
                        Text(
                            if (favorited) {
                                L10n.t("取消收藏")
                            } else {
                                L10n.t("★ 收藏这条消息")
                            },
                            color = socialAccentTextColor(),
                        )
                    }
                    if (!message.sticker.isNullOrBlank() &&
                        !message.recalled
                    ) {
                        TextButton(onClick = {
                            val sticker = message.sticker
                            menuMessage = null
                            scope.launch {
                                when (
                                    val result = client.setStickerFavorite(
                                        sticker,
                                        favorite = true,
                                    )
                                ) {
                                    is SocialResult.Success -> {
                                        favoriteStickers = result.data
                                        notice = L10n.t(
                                            "已收藏这个表情，点😊在最上面一行",
                                        )
                                    }
                                    is SocialResult.Failed ->
                                        error = result.message
                                }
                            }
                        }) {
                            Text(
                                L10n.t("★ 收藏这个表情"),
                                color = socialAccentTextColor(),
                            )
                        }
                    }
                    if (!message.recalled) {
                        TextButton(onClick = {
                            quoteMessage = message
                            menuMessage = null
                            notice = L10n.t("已引用，在下方输入回复")
                        }) {
                            Text(
                                L10n.t("↩ 引用回复"),
                                color = socialAccentTextColor(),
                            )
                        }
                    }
                    if (message.isMine(myAccountId) && !message.recalled) {
                        TextButton(onClick = {
                            menuMessage = null
                            scope.launch {
                                when (
                                    val result =
                                        client.recallDm(message.id)
                                ) {
                                    is SocialResult.Success -> {
                                        merge(listOf(result.data))
                                        notice = L10n.t("消息已撤回")
                                    }
                                    is SocialResult.Failed ->
                                        error = result.message
                                }
                            }
                        }) {
                            Text(
                                L10n.t("撤回这条消息（2 分钟内）"),
                                color = AppColors.roseStrong,
                            )
                        }
                    }
                    TextButton(onClick = {
                        selectMode = true
                        selectedIds = setOf(message.id)
                        menuMessage = null
                        notice = L10n.t("点消息前面的框多选，可转发或删除")
                    }) {
                        Text(L10n.t("☑ 多选"), color = socialAccentTextColor())
                    }
                    TextButton(onClick = {
                        menuMessage = null
                        scope.launch {
                            when (
                                val result = client.deleteDmMessages(
                                    listOf(message.id),
                                )
                            ) {
                                is SocialResult.Success -> {
                                    messages = messages.filterNot {
                                        it.id == message.id
                                    }
                                    notice = L10n.t(
                                        "已删除（只删你这边，对方还在）",
                                    )
                                }
                                is SocialResult.Failed ->
                                    error = result.message
                            }
                        }
                    }) {
                        Text(
                            L10n.t("删除这条（只删我这边）"),
                            color = AppColors.roseStrong,
                        )
                    }
                    if (!message.text.isNullOrBlank()) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(message.text))
                            menuMessage = null
                            notice = L10n.t("已复制")
                        }) {
                            Text(L10n.t("复制文字"), color = socialAccentTextColor())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { menuMessage = null }) {
                    Text(L10n.t("关闭"))
                }
            },
        )
    }
    if (showSchedule) {
        ScheduleDmDialog(
            client = client,
            peerAccountId = peerAccountId,
            peerName = peerName,
            text = input.trim(),
            scheduled = scheduled,
            onDismiss = { showSchedule = false },
            onScheduled = { created ->
                scheduled = (scheduled + created)
                    .sortedBy { it.sendAtMs }
                input = ""
                localStore.clearDraft(conversationKey)
                showSchedule = false
                notice = L10n.tp(
                    L10n.t("已定时，将在 "),
                    scheduleTimeText(created.sendAtMs),
                    L10n.t(" 自动发出（关掉应用也会发）"),
                )
            },
            onCancelled = { cancelledId ->
                scheduled = scheduled.filterNot { it.id == cancelledId }
                notice = L10n.t("定时消息已取消，不会发出了")
            },
            onError = { error = it },
        )
    }
    if (showForwardPicker) {
        FriendPickerDialog(
            title = L10n.t("转发给好友"),
            onDismiss = { showForwardPicker = false },
            onPick = { accountId, name ->
                showForwardPicker = false
                val chosen = messages.filter { it.id in selectedIds }
                scope.launch {
                    var failed: String? = null
                    for (message in chosen) {
                        val shared = message.shared
                        val result = when {
                            shared != null && shared.available &&
                                shared.type == "post" ->
                                client.sendDm(
                                    toAccountId = accountId,
                                    sharedPostId = shared.id,
                                )
                            shared != null && shared.available &&
                                shared.type == "video" ->
                                client.sendDm(
                                    toAccountId = accountId,
                                    sharedVideoId = shared.id,
                                )
                            else -> {
                                // 转发文字同样端到端加密（修复轮9）：
                                // 查收件人全部设备公钥逐台加密；
                                // 指纹已变化就拦下不发，明示先核对。
                                val forwardText = L10n.tp(
                                    L10n.t("[转发] "),
                                    message.summary,
                                )
                                val friendResult = ServerConfig
                                    .friendClient(context).list()
                                val peer = (friendResult as?
                                    FriendResult.Success)?.data?.friends
                                    ?.firstOrNull {
                                        it.accountId == accountId
                                    }
                                val keys = peer?.devices.orEmpty()
                                    .mapNotNull {
                                        it.encPublicKeyBase64
                                            ?.takeIf { k -> k.isNotBlank() }
                                    }.distinct()
                                val fps = keys.mapNotNull {
                                    DmE2e.fingerprint(it)
                                }
                                val changed = app.paralino.android
                                    .interop.social.E2eVerifiedStore
                                    .statusForSet(context, accountId, fps) ==
                                    app.paralino.android.interop.social
                                        .E2eVerifiedStore.Status.CHANGED
                                when {
                                    changed -> SocialResult.Failed(
                                        L10n.t(
                                            "对方加密指纹变了，转发已拦下：先打开和对方的聊天点 🔒 核对指纹再转发",
                                        ),
                                    )
                                    keys.isEmpty() -> client.sendDm(
                                        toAccountId = accountId,
                                        text = forwardText,
                                    )
                                    else -> {
                                        val cipher = DmE2e
                                            .encryptForDevices(
                                                keys, forwardText,
                                            )
                                        client.sendDm(
                                            toAccountId = accountId,
                                            e2eCiphertext = cipher,
                                            // 加密失败才明文兜底，
                                            // 不假装加密成功。
                                            text = if (cipher == null) {
                                                forwardText
                                            } else {
                                                null
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (result is SocialResult.Failed) {
                            failed = result.message
                            break
                        }
                    }
                    if (failed == null) {
                        notice = L10n.tp(
                            L10n.t("已转发给 "),
                            name,
                        )
                    } else {
                        error = failed
                    }
                    selectMode = false
                    selectedIds = emptySet()
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DmBubble(
    client: SocialClient,
    message: DmMessage,
    mine: Boolean,
    peerName: String,
    peerAccountId: String? = null,
    pinned: Boolean,
    playing: Boolean,
    onLongClick: () -> Unit,
    onPlayVoice: () -> Unit,
    onOpenFile: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        if (!mine) {
            SocialAvatar(peerName, sizeDp = 36, accountId = peerAccountId)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier.widthIn(max = 300.dp),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) {
            Box(
                modifier = Modifier
                    .clip(
                        RoundedCornerShape(
                            topStart = 14.dp,
                            topEnd = 14.dp,
                            bottomStart = if (mine) 14.dp else 4.dp,
                            bottomEnd = if (mine) 4.dp else 14.dp,
                        ),
                    )
                    .background(
                        if (mine) socialSelectedColor() else socialInsetColor(),
                    )
                    .border(
                        1.dp,
                        if (mine) AppColors.accent else socialBorderColor(),
                        RoundedCornerShape(14.dp),
                    )
                    .combinedClickable(
                        onClick = {},
                        onLongClick = onLongClick,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Column {
                    if (message.recalled) {
                        Text(
                            text = if (mine) {
                                L10n.t("你撤回了一条消息")
                            } else {
                                L10n.t("对方撤回了一条消息")
                            },
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.55f),
                        )
                    }
                    message.quote?.let { quote ->
                        if (!message.recalled) {
                            Text(
                                text = L10n.tp(
                                    L10n.t("引用："),
                                    when {
                                        quote.recalled ->
                                            L10n.t("[已撤回的消息]")
                                        !quote.text.isNullOrBlank() ->
                                            quote.text
                                        quote.hasMedia ->
                                            L10n.t("[图片/文件/语音]")
                                        else -> L10n.t("[消息]")
                                    },
                                ),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.6f),
                                maxLines = 2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        MaterialTheme.colors.surface
                                            .copy(alpha = 0.55f),
                                    )
                                    .padding(
                                        horizontal = 8.dp,
                                        vertical = 4.dp,
                                    ),
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                    message.shared?.let { shared ->
                        if (!message.recalled) {
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        MaterialTheme.colors.surface
                                            .copy(alpha = 0.65f),
                                    )
                                    .border(
                                        1.dp,
                                        socialBorderColor(),
                                        RoundedCornerShape(10.dp),
                                    )
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = when {
                                        !shared.available ->
                                            L10n.t("[分享的内容已不可见]")
                                        shared.type == "video" ->
                                            L10n.t("🎬 分享的短视频")
                                        else -> L10n.t("🌸 分享的动态")
                                    },
                                    fontWeight = FontWeight.Bold,
                                    color = socialAccentTextColor(),
                                    style = MaterialTheme.typography.body2,
                                )
                                if (shared.available) {
                                    shared.authorName?.let { author ->
                                        Text(
                                            text = L10n.tp(
                                                L10n.t("@"),
                                                author,
                                            ),
                                            style = MaterialTheme
                                                .typography.caption,
                                            color = MaterialTheme.colors
                                                .onSurface.copy(alpha = 0.65f),
                                        )
                                    }
                                    val cover = shared.coverUrl
                                        ?: shared.imageUrl
                                    if (cover != null) {
                                        Spacer(Modifier.height(6.dp))
                                        SocialRemoteImage(
                                            client = client,
                                            imageUrl = cover,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(140.dp)
                                                .clip(
                                                    RoundedCornerShape(8.dp),
                                                ),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                    if (!shared.text.isNullOrBlank()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = shared.text,
                                            style = MaterialTheme
                                                .typography.body2,
                                            maxLines = 3,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                    when {
                        !message.sticker.isNullOrBlank() -> Text(
                            message.sticker,
                            fontSize = 44.sp,
                        )
                        message.imageUrl != null -> SocialRemoteImage(
                            client = client,
                            imageUrl = message.imageUrl,
                            modifier = Modifier
                                .size(width = 200.dp, height = 200.dp)
                                .clip(RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Crop,
                        )
                        message.voiceUrl != null -> Column {
                            Text(
                                text = (if (playing) "⏸ " else "▶ ") +
                                    L10n.tp(
                                        L10n.t("语音 "),
                                        ((message.voiceMs ?: 0L) / 1000L)
                                            .coerceAtLeast(1L),
                                        L10n.t(" 秒"),
                                    ),
                                fontWeight = FontWeight.SemiBold,
                                color = socialAccentTextColor(),
                                modifier = Modifier.combinedClickable {
                                    onPlayVoice()
                                },
                            )
                            // 已收到的语音文件系统识别器转不了，
                            // 明示听原声；自己说话转文字用输入栏
                            // 「🎤转文字」（本地听写）。
                            Text(
                                text = L10n.t("转文字：收到的语音转不了，点上面听原声"),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.55f),
                            )
                        }
                        message.fileUrl != null || message.fileName != null ->
                            Column(
                                modifier = Modifier.combinedClickable {
                                    onOpenFile()
                                },
                            ) {
                                Text(
                                    text = L10n.tp(
                                        L10n.t("📎 "),
                                        message.fileName ?: L10n.t("文件"),
                                    ),
                                    color = socialAccentTextColor(),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                // 文件预览信息：类型/大小，点开前先看清。
                                Text(
                                    text = filePreviewText(message),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.6f),
                                )
                            }
                    }
                    if (!message.text.isNullOrBlank()) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.body1,
                            color = Color.Unspecified,
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = socialTimeText(message.createdAtMs) +
                    (if (pinned) L10n.t(" · 📌已置顶") else "") +
                    if (mine) {
                        if (message.readAtMs != null) {
                            L10n.t(" · 对方已读")
                        } else {
                            L10n.t(" · 已发送")
                        }
                    } else {
                        ""
                    },
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
            )
        }
        if (mine) {
            Spacer(Modifier.width(8.dp))
            SocialAvatar(L10n.t("我"), sizeDp = 36)
        }
    }
}


private fun scheduleTimeText(sendAtMs: Long): String =
    SimpleDateFormat(
        if (L10n.isEnglish()) "MMM d HH:mm" else "M月d日 HH:mm",
        Locale.getDefault(),
    ).format(Date(sendAtMs))

/** 定时发送：选时间（到点服务器自动发），也能看/取消待发的。 */
@Composable
private fun ScheduleDmDialog(
    client: SocialClient,
    peerAccountId: String,
    peerName: String,
    text: String,
    scheduled: List<ScheduledDm>,
    onDismiss: () -> Unit,
    onScheduled: (ScheduledDm) -> Unit,
    onCancelled: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val tonight = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 21)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis
    val tomorrowMorning = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 9)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val options = listOf(
        L10n.t("10 分钟后") to now + 10 * 60 * 1000L,
        L10n.t("1 小时后") to now + 3600 * 1000L,
        L10n.t("今晚 21:00") to tonight,
        L10n.t("明天早上 9:00") to tomorrowMorning,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L10n.t("🕐 定时发送")) },
        text = {
            Column {
                Text(
                    text = L10n.tp(
                        L10n.t("把这条消息定时发给 "),
                        peerName,
                        L10n.t("，到点自动发出，关掉应用也会发。"),
                    ),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
                Text(
                    text = L10n.t(
                        "注意：定时消息存在服务器上到点发送，服务器能看到内容，不走端到端加密。私密内容请直接发送。",
                    ),
                    style = MaterialTheme.typography.body2,
                    color = socialAccentTextColor(),
                )
                if (text.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.body2,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(socialInsetColor())
                            .border(
                                1.dp,
                                socialBorderColor(),
                                RoundedCornerShape(10.dp),
                            )
                            .padding(10.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    options.forEach { (label, sendAt) ->
                        TextButton(
                            enabled = !sending,
                            onClick = {
                                sending = true
                                scope.launch {
                                    when (
                                        val result = client.scheduleDm(
                                            peerAccountId,
                                            text,
                                            sendAt,
                                        )
                                    ) {
                                        is SocialResult.Success ->
                                            onScheduled(result.data)
                                        is SocialResult.Failed -> {
                                            onError(result.message)
                                            sending = false
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = L10n.tp(
                                    label,
                                    L10n.t("（"),
                                    scheduleTimeText(sendAt),
                                    L10n.t("）"),
                                ),
                                color = socialAccentTextColor(),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                if (scheduled.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        L10n.t("待发的定时消息"),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.body2,
                    )
                    scheduled.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.text
                                        ?: item.sticker
                                        ?: L10n.t("[消息]"),
                                    style = MaterialTheme.typography.body2,
                                    maxLines = 1,
                                )
                                Text(
                                    text = scheduleTimeText(item.sendAtMs),
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface
                                        .copy(alpha = 0.6f),
                                )
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    when (
                                        val result = client
                                            .cancelScheduledDm(item.id)
                                    ) {
                                        is SocialResult.Success ->
                                            onCancelled(item.id)
                                        is SocialResult.Failed ->
                                            onError(result.message)
                                    }
                                }
                            }) {
                                Text(
                                    L10n.t("取消"),
                                    color = AppColors.roseStrong,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(L10n.t("关闭"), color = socialAccentTextColor())
            }
        },
    )
}


/** 文件预览一行：类型 · 大小 · 点这里打开（第5轮）。 */
private fun filePreviewText(
    message: app.paralino.android.interop.social.DmMessage,
): String {
    val name = message.fileName.orEmpty()
    val ext = name.substringAfterLast('.', "").lowercase()
    val kind = when (ext) {
        "jpg", "jpeg", "png", "gif", "webp" -> L10n.t("图片")
        "mp4", "mov", "mkv" -> L10n.t("视频")
        "mp3", "m4a", "wav", "ogg" -> L10n.t("音频")
        "pdf" -> "PDF"
        "doc", "docx" -> L10n.t("Word 文档")
        "xls", "xlsx" -> L10n.t("表格")
        "ppt", "pptx" -> L10n.t("幻灯片")
        "zip", "rar", "7z" -> L10n.t("压缩包")
        "txt", "md" -> L10n.t("文本")
        "apk" -> L10n.t("安装包（谨慎打开）")
        else -> message.fileMime ?: L10n.t("文件")
    }
    val size = message.fileSize?.let { bytes ->
        when {
            bytes >= 1024 * 1024 ->
                String.format("%.1f MB", bytes / 1048576.0)
            bytes >= 1024 -> "${bytes / 1024} KB"
            else -> "$bytes B"
        }
    }
    return if (size != null) {
        L10n.tp(kind, L10n.t(" · "), size, L10n.t(" · 点这里打开"))
    } else {
        L10n.tp(kind, L10n.t(" · 点这里打开"))
    }
}
