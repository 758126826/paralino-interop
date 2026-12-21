package app.paralino.android.interop.ui.social

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.crypto.BackupPasswordPolicy
import app.paralino.android.interop.crypto.DeviceEncryptionKey
import app.paralino.android.interop.group.GroupResult
import app.paralino.android.interop.social.DmE2e
import app.paralino.android.interop.social.E2eVerifiedStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 加密与密钥页（修复轮8）：
 * - 我的公钥指纹（给好友核对用）；
 * - 密钥轮换：30 天自动换新钥、旧钥归档，也可立即轮换；
 * - 换机恢复：导出/导入密码加密的密钥备份码。
 * 私钥永不上服务器；备份码没有密码解不开，密码忘了作废。
 */
@Composable
fun E2eSecurityScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var refresh by remember { mutableStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var exportPasswordConfirm by remember { mutableStateOf("") }
    var exportCode by remember { mutableStateOf<String?>(null) }
    var importCode by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }
    var confirmRotate by remember { mutableStateOf(false) }

    val deviceKey = remember(context, refresh) {
        DeviceEncryptionKey(context.applicationContext)
    }
    val myFingerprint = remember(context, refresh) {
        DmE2e.myFingerprint(context)
    }
    val createdAt = remember(context, refresh) {
        deviceKey.createdAtMs()
    }
    val archivedCount = remember(context, refresh) {
        // 打开页面先清过期旧钥（归档满 30 天删除）。
        deviceKey.pruneExpiredArchivedKeys()
        deviceKey.archivedPublicKeys().size
    }
    val verifiedCount = remember(context, refresh) {
        E2eVerifiedStore.verifiedCount(context)
    }

    fun publishKeyAndReport(successMessage: String) {
        scope.launch {
            // 重新登记设备，把新公钥发给服务器，好友之后
            // 用新钥加密；登记失败明示，不假装已生效。
            when (val result = ServerConfig.groupClient(context)
                .refreshedDeviceToken()
            ) {
                is GroupResult.Success -> notice = successMessage
                is GroupResult.Failed -> error = L10n.tp(
                    L10n.t("新密钥已在本机生效，但发给服务器失败（"),
                    result.message,
                    L10n.t("），联网后打开应用会自动补发"),
                )
            }
            busy = false
            refresh += 1
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = L10n.t("🔒 加密与密钥"), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            notice?.let {
                Text(
                    it,
                    color = socialAccentTextColor(),
                    style = MaterialTheme.typography.body2,
                )
                Spacer(Modifier.height(8.dp))
            }
            error?.let {
                SocialErrorBar(it)
                Spacer(Modifier.height(8.dp))
            }

            E2eSectionTitle(L10n.t("我的公钥指纹"))
            Text(
                text = myFingerprint ?: L10n.t("暂时读不到本机密钥"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(socialInsetColor())
                    .border(1.dp, socialBorderColor(), RoundedCornerShape(12.dp))
                    .padding(14.dp),
            )
            Text(
                text = L10n.t(
                    "好友在和你的聊天里点 🔒 能看到这串指纹。你们当面或打电话对一遍，完全一致就说明服务器没偷换公钥，可以标记已核验。",
                ),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                modifier = Modifier.padding(top = 6.dp),
            )
            Row {
                TextButton(
                    enabled = myFingerprint != null,
                    onClick = {
                        myFingerprint?.let {
                            clipboard.setText(AnnotatedString(it))
                            notice = L10n.t("指纹已复制")
                        }
                    },
                ) {
                    Text(
                        L10n.t("复制指纹"),
                        color = socialAccentTextColor(),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            E2eSectionTitle(L10n.t("密钥轮换（前向保密）"))
            Text(
                text = buildString {
                    append(
                        L10n.t("当前密钥生成于 "),
                    )
                    append(
                        if (createdAt > 0L) {
                            SimpleDateFormat(
                                "yyyy-MM-dd", Locale.getDefault(),
                            ).format(Date(createdAt))
                        } else {
                            L10n.t("旧版本（没记录）")
                        },
                    )
                    append(
                        L10n.tp(
                            L10n.t("，本机保留了 "),
                            archivedCount,
                            L10n.t(" 把旧钥解旧消息，已核验 "),
                            verifiedCount,
                            L10n.t(" 位好友。"),
                        ),
                    )
                },
                style = MaterialTheme.typography.body2,
            )
            Text(
                text = L10n.t(
                    "每 30 天自动换一把新密钥，旧钥只留本机解旧消息，最多留 4 把、归档满 30 天就删除（删掉后那之前的加密旧消息就解不开了，重要内容请提前保存）。换钥之后的新消息，就算旧钥日后泄露也解不开。换钥后好友那边看到的指纹会变，发送前会提醒对方确认。",
                ),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                modifier = Modifier.padding(top = 4.dp),
            )
            TextButton(
                enabled = !busy,
                onClick = { confirmRotate = true },
            ) {
                Text(
                    L10n.t("立即换一把新密钥"),
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(14.dp))
            E2eSectionTitle(L10n.t("换机恢复：导出密钥备份码"))
            Text(
                text = L10n.t(
                    "换新手机前先导出备份码保存好（截图/记事本都行），新手机导入后旧加密消息还能解。备份码用你设的密码加密，没有密码谁都解不开；密码忘了备份码就作废，服务器也找不回。",
                ),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
            OutlinedTextField(
                value = exportPassword,
                onValueChange = { exportPassword = it },
                label = {
                    Text(
                        L10n.t(
                            "备份密码（至少 12 位，大写/小写/数字/符号至少 3 类）",
                        ),
                    )
                },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            OutlinedTextField(
                value = exportPasswordConfirm,
                onValueChange = { exportPasswordConfirm = it },
                label = { Text(L10n.t("再输一遍备份密码")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            val exportWeakness = if (exportPassword.isEmpty()) {
                null
            } else {
                BackupPasswordPolicy.weakness(
                    exportPassword.toCharArray(),
                )
            }
            val exportPasswordOk = exportPassword.isNotEmpty() &&
                exportWeakness == null &&
                exportPassword == exportPasswordConfirm
            Text(
                text = when {
                    exportPassword.isEmpty() -> L10n.t(
                        "密码越长越安全：16 位以上的长句子口令也可以。不要用生日、手机号、123456 这类好猜的。",
                    )
                    exportWeakness ==
                        BackupPasswordPolicy.Weakness.TOO_SHORT ->
                        L10n.tp(
                            L10n.t("还差 "),
                            BackupPasswordPolicy.MIN_LENGTH -
                                exportPassword.length,
                            L10n.t(" 位（至少 12 位）"),
                        )
                    exportWeakness ==
                        BackupPasswordPolicy.Weakness.TOO_FEW_CLASSES ->
                        L10n.t(
                            "种类不够：大写字母、小写字母、数字、符号至少占 3 类（16 位以上可放宽到 2 类）",
                        )
                    exportWeakness ==
                        BackupPasswordPolicy.Weakness.REPEATED_CHAR ->
                        L10n.t("不能全是同一个字符，换一个密码")
                    exportWeakness ==
                        BackupPasswordPolicy.Weakness.SEQUENCE ->
                        L10n.t("不能是 123456… 这样的顺子，换一个密码")
                    exportWeakness ==
                        BackupPasswordPolicy.Weakness.COMMON ->
                        L10n.t("这个密码太常见了，换一个不常见的")
                    exportPasswordConfirm.isNotEmpty() &&
                        exportPassword != exportPasswordConfirm ->
                        L10n.t("两次输入的密码不一样，检查一下")
                    exportPassword == exportPasswordConfirm ->
                        L10n.t("✓ 密码强度合格，两次输入一致")
                    else -> L10n.t("再输一遍确认密码")
                },
                style = MaterialTheme.typography.body2,
                color = socialAccentTextColor(),
                modifier = Modifier.padding(top = 6.dp),
            )
            TextButton(
                enabled = !busy && exportPasswordOk,
                onClick = {
                    busy = true
                    scope.launch {
                        val code = withContext(Dispatchers.Default) {
                            deviceKey.exportBackupCode(
                                exportPassword.toCharArray(),
                            )
                        }
                        busy = false
                        if (code == null) {
                            error = L10n.t(
                                "备份码导出失败：密码强度不够或请重试",
                            )
                        } else {
                            exportCode = code
                            error = null
                            notice = L10n.t(
                                "备份码已生成，复制保存好，不要发给别人",
                            )
                        }
                    }
                },
            ) {
                Text(
                    L10n.t("生成备份码"),
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.Bold,
                )
            }
            exportCode?.let { code ->
                Text(
                    text = code,
                    style = MaterialTheme.typography.caption,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(socialInsetColor())
                        .border(
                            1.dp, socialBorderColor(),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(12.dp),
                )
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(code))
                    notice = L10n.t("备份码已复制，粘贴保存到安全的地方")
                }) {
                    Text(
                        L10n.t("复制备份码"),
                        color = socialAccentTextColor(),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            E2eSectionTitle(L10n.t("换机恢复：导入密钥备份码"))
            OutlinedTextField(
                value = importCode,
                onValueChange = { importCode = it },
                label = { Text(L10n.t("粘贴备份码（MLKEY1: 开头）")) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            OutlinedTextField(
                value = importPassword,
                onValueChange = { importPassword = it },
                label = { Text(L10n.t("备份密码")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            TextButton(
                enabled = !busy && importCode.isNotBlank() &&
                    importPassword.isNotEmpty(),
                onClick = {
                    busy = true
                    scope.launch {
                        val ok = withContext(Dispatchers.Default) {
                            deviceKey.importBackupCode(
                                importCode,
                                importPassword.toCharArray(),
                            )
                        }
                        if (!ok) {
                            busy = false
                            error = L10n.t(
                                "导入失败：备份码不对或密码错了，本机密钥没有改动",
                            )
                        } else {
                            error = null
                            importCode = ""
                            importPassword = ""
                            publishKeyAndReport(
                                L10n.t(
                                    "密钥已恢复，旧加密消息可以解开了",
                                ),
                            )
                        }
                    }
                },
            ) {
                Text(
                    L10n.t("导入并恢复密钥"),
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmRotate) {
        AlertDialog(
            onDismissRequest = { confirmRotate = false },
            title = { Text(L10n.t("立即换一把新密钥？")) },
            text = {
                Text(
                    L10n.t(
                        "换钥后新消息用新钥加密，旧消息仍能解。好友看到的你的指纹会变，已核验标记会提示重新核对。建议先导出一份备份码再换。",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRotate = false
                    busy = true
                    scope.launch {
                        val rotated = withContext(Dispatchers.Default) {
                            deviceKey.rotateIfNeeded(force = true)
                        }
                        if (rotated) {
                            publishKeyAndReport(
                                L10n.t("已换上新密钥并通知服务器"),
                            )
                        } else {
                            busy = false
                            error = L10n.t("换钥失败，请重试")
                        }
                    }
                }) { Text(L10n.t("换钥")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRotate = false }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }
}

@Composable
private fun E2eSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.subtitle1.copy(
            fontWeight = FontWeight.Bold,
        ),
        modifier = Modifier.padding(bottom = 6.dp),
    )
}
