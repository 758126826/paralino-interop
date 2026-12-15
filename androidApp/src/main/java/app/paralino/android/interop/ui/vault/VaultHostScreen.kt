package app.paralino.android.interop.ui.vault

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import app.paralino.android.interop.applock.AppLockManager
import app.paralino.android.interop.applock.AuthResult
import app.paralino.android.interop.audit.FileAuditLog
import app.paralino.android.interop.ui.applock.AppLockSettingsUiState
import app.paralino.android.interop.ui.applock.AppLockUnlockCallbacks
import app.paralino.android.interop.ui.applock.AppLockUnlockUiState
import app.paralino.android.interop.ui.applock.BiometricAvailability as UiBiometricAvailability
import app.paralino.android.interop.ui.applock.LockoutState
import app.paralino.android.interop.ui.applock.UnlockScreen
import app.paralino.android.interop.vault.FileVaultExporter
import app.paralino.android.interop.vault.FileVaultRepository
import app.paralino.android.interop.vault.KeystoreVaultCrypto
import app.paralino.android.interop.vault.RetentionPolicy
import app.paralino.android.interop.vault.VaultItem
import app.paralino.android.interop.vault.VaultItemType
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.paralino.android.interop.applock.UnlockMethod as CoreUnlockMethod

/**
 * 保险库宿主（设置入口）：应用锁门禁 → 列表 → 详情（图片解密显示/删除/导出分享）。
 * 保存路径与 InteropSessionManager 一致：FileVaultRepository + KeystoreVaultCrypto
 * （IV 修复后：系统生成 IV），同一 filesDir/interop-vault 目录。
 */
@Composable
fun VaultHostScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val auditLog = remember {
        FileAuditLog(File(context.filesDir, "interop-audit.jsonl"))
    }
    val repository = remember {
        FileVaultRepository(context, KeystoreVaultCrypto(), auditLog)
    }
    val lockManager = remember { AppLockManager(context) }
    var unlocked by remember { mutableStateOf(lockManager.isUnlocked()) }
    var unlockError by remember { mutableStateOf<String?>(null) }
    var failedAttempts by remember { mutableStateOf(0) }

    if (!unlocked) {
        val methods = remember { lockManager.availableMethods() }
        UnlockScreen(
            settings = AppLockSettingsUiState(
                enabled = true,
                passwordSet = CoreUnlockMethod.PASSWORD in methods,
                patternSet = CoreUnlockMethod.PATTERN in methods,
                passwordEnabled = CoreUnlockMethod.PASSWORD in methods,
                patternEnabled = CoreUnlockMethod.PATTERN in methods,
                biometricEnabled = CoreUnlockMethod.BIOMETRIC in methods,
                biometricAvailability = if (CoreUnlockMethod.BIOMETRIC in methods) {
                    UiBiometricAvailability.AVAILABLE
                } else {
                    UiBiometricAvailability.UNKNOWN
                },
            ),
            unlockState = AppLockUnlockUiState(
                errorMessage = unlockError,
                lockout = LockoutState(
                    remainingSeconds = (lockManager.lockoutRemainingMs() / 1000).toInt(),
                    failedAttempts = failedAttempts,
                ),
            ),
            callbacks = object : AppLockUnlockCallbacks {
                override fun onPasswordSubmit(password: String) {
                    scope.launch {
                        val result = withContext(Dispatchers.Default) {
                            lockManager.unlockWithPassword(password.toCharArray())
                        }
                        handleAuth(result) { unlocked = true }
                    }
                }
                override fun onPatternSubmit(nodes: List<Int>) {
                    scope.launch {
                        val result = withContext(Dispatchers.Default) {
                            lockManager.unlockWithPattern(nodes.toIntArray())
                        }
                        handleAuth(result) { unlocked = true }
                    }
                }
                override fun onBiometricClick() {
                    val activity = context.findActivity() ?: run {
                        unlockError = "无法拉起人脸/指纹验证，请用密码或手势"
                        return
                    }
                    lockManager.authenticateWithBiometric(
                        activity = activity,
                        title = "解锁保险库",
                        subtitle = "验证后查看保存的内容",
                    ) { result -> handleAuth(result) { unlocked = true } }
                }
                private fun handleAuth(result: AuthResult, onOk: () -> Unit) {
                    when (result) {
                        is AuthResult.Success -> { unlockError = null; onOk() }
                        is AuthResult.Failed -> {
                            failedAttempts += 1
                            unlockError = "不对，还可试 ${result.attemptsLeft} 次"
                        }
                        is AuthResult.LockedOut -> {
                            failedAttempts += 1
                            unlockError = "尝试过多，请稍后再试"
                        }
                        is AuthResult.Error -> unlockError = result.message
                        is AuthResult.NotConfigured -> unlockError = "应用锁未配置解锁方式"
                    }
                }
            },
            modifier = modifier,
            onBack = onBack,
        )
        return
    }

    var items by remember { mutableStateOf<List<VaultItem>>(emptyList()) }
    var usedBytes by remember { mutableStateOf(0L) }
    var search by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<VaultItemType?>(null) }
    var selectedPeer by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<VaultItem?>(null) }
    var detailBytes by remember { mutableStateOf<ByteArray?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }

    LaunchedEffect(reloadTick) {
        runCatching {
            items = repository.list()
            usedBytes = repository.totalSizeBytes()
        }.onFailure { loadError = "保险库读取失败：${it.message}" }
    }

    val currentDetail = detail
    if (currentDetail != null) {
        LaunchedEffect(currentDetail.id) {
            detailBytes = runCatching { repository.readDecrypted(currentDetail.id) }.getOrNull()
        }
        VaultDetailScreen(
            item = currentDetail,
            onBack = { detail = null; detailBytes = null },
            onDelete = {
                scope.launch {
                    runCatching { repository.delete(currentDetail.id) }
                    detail = null
                    reloadTick += 1
                    Toast.makeText(context, "已删除", Toast.LENGTH_SHORT).show()
                }
            },
            onExport = {
                scope.launch {
                    runCatching {
                        val ext = when (currentDetail.type) {
                            VaultItemType.ALBUM_PHOTO, VaultItemType.SCREENSHOT -> "jpg"
                            VaultItemType.SCREEN_RECORD, VaultItemType.CAMERA_RECORD -> "mp4"
                            VaultItemType.AUDIO_RECORD -> "m4a"
                            else -> "txt"
                        }
                        val dir = File(context.cacheDir, "vault-export").apply { mkdirs() }
                        val target = File(dir, "${currentDetail.id}.$ext")
                        FileVaultExporter(repository, auditLog)
                            .exportDecrypted(currentDetail.id, target)
                        val uri = FileProvider.getUriForFile(
                            context, "${context.packageName}.fileprovider", target,
                        )
                        val mime = when (ext) {
                            "jpg" -> "image/jpeg"
                            "mp4" -> "video/mp4"
                            "m4a" -> "audio/mp4"
                            else -> "text/plain"
                        }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "导出保险库内容"))
                    }.onFailure {
                        Toast.makeText(context, "导出失败：${it.message}", Toast.LENGTH_LONG).show()
                    }
                }
            },
            imageContent = detailBytes?.let { bytes ->
                {
                    val bitmap = remember(bytes) {
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = currentDetail.title,
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.FillWidth,
                        )
                    } else {
                        Text("图片解码失败")
                    }
                }
            },
            modifier = modifier,
        )
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        VaultHomeScreen(
            items = items,
            usedBytes = usedBytes,
            maxTotalBytes = RetentionPolicy.DEFAULT_MAX_TOTAL_BYTES,
            searchQuery = search,
            onSearchQueryChange = { search = it },
            selectedType = selectedType,
            onTypeSelect = { selectedType = it },
            members = items.distinctBy { it.peerDeviceId }
                .map { VaultMemberOption(it.peerDeviceId, it.peerName) },
            selectedPeerDeviceId = selectedPeer,
            onPeerSelect = { selectedPeer = it },
            onItemClick = { detail = it },
            onBack = onBack,
        )
        loadError?.let { Text(it) }
    }
}

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
