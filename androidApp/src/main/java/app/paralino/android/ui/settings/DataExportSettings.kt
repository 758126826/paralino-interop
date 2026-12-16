package app.paralino.android.ui.settings

import app.paralino.android.utils.L10n

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.audit.FileAuditLog
import app.paralino.android.interop.friend.FriendResult
import app.paralino.android.interop.group.GroupResult
import app.paralino.core.ui.theme.glassCard
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 个人数据导出（任务 G 第 10 条，借鉴微信/谷歌「导出我的数据」）。
 *
 * 点「导出」先二次确认（文件含个人信息、脱离应用保护），再走系统
 * 文件选择器（CreateDocument）由用户自己选保存位置，写一个 JSON
 * 文件：账号（标识/邮箱验证状态，不含密码、不含登录令牌）、
 * 群组与成员（名称/角色/加入时间，不含公钥与邀请码）、好友
 * （脱敏标识/昵称/成为好友时间）、本机审计记录最近 500 条
 * （谁在何时请求/查看了什么）。某一部分拉取失败时在文件里
 * 明示该部分失败原因、其余部分照常导出，不整份失败、不冒充完整。
 * 游客/未登录时明示先登录，不生成空文件冒充导出成功。
 */
@Composable
fun DataExportSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showConfirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var pendingJson by remember { mutableStateOf<String?>(null) }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val json = pendingJson
        pendingJson = null
        if (uri == null || json == null) {
            if (uri == null) statusText = L10n.t("已取消，没有导出文件。")
            busy = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("openOutputStream null")
                }.isSuccess
            }
            busy = false
            statusText = if (ok) {
                L10n.t("导出完成：文件已保存到你选的位置，请妥善保管，不要发给陌生人。")
            } else {
                L10n.t("写入文件失败：换个保存位置再试一次。")
            }
        }
    }

    Column(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("个人数据导出"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = L10n.t("把账号、群组、好友和本机记录导出成一个文件，") +
                        L10n.t("自己选保存位置。不含密码和登录令牌。"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                    ),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(
                enabled = !busy,
                onClick = { showConfirm = true },
            ) {
                Text(text = if (busy) L10n.t("导出中…") else L10n.t("导出"))
            }
        }
        statusText?.let { message ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                ),
            )
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text(text = L10n.t("导出个人数据？")) },
            text = {
                Text(
                    text = L10n.t("文件里有你的账号标识、群组与成员、好友和本机记录，") +
                        L10n.t("保存后脱离本软件保护，拿到文件的人都能打开。") +
                        L10n.t("不含密码、不含登录令牌。请确认保存位置安全。"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirm = false
                    busy = true
                    statusText = null
                    scope.launch {
                        val result = buildPersonalDataExportJson(context)
                        when (result) {
                            is ExportBuildResult.Ready -> {
                                pendingJson = result.json
                                val stamp = SimpleDateFormat(
                                    "yyyyMMdd-HHmm",
                                    Locale.US,
                                ).format(Date())
                                createDocument.launch("mylove-data-$stamp.json")
                            }
                            is ExportBuildResult.Blocked -> {
                                busy = false
                                statusText = result.message
                            }
                        }
                    }
                }) {
                    Text(text = L10n.t("仍要导出"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(text = L10n.t("取消"))
                }
            },
        )
    }
}

private sealed interface ExportBuildResult {
    data class Ready(val json: String) : ExportBuildResult
    data class Blocked(val message: String) : ExportBuildResult
}

private suspend fun buildPersonalDataExportJson(
    context: Context,
): ExportBuildResult = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    val session = AccountSessionStore(appContext).load()
        ?: return@withContext ExportBuildResult.Blocked(
            L10n.t("还没登录账号：先登录后再导出，游客没有可导出的账号数据。"),
        )

    val errors = mutableListOf<String>()

    val groupsJson: JsonArray = when (
        val groupsResult = ServerConfig.groupClient(appContext).listGroups()
    ) {
        is GroupResult.Success -> buildJsonArray {
            val client = ServerConfig.groupClient(appContext)
            for (group in groupsResult.data) {
                val membersJson: JsonArray = when (
                    val membersResult = client.members(group.groupId)
                ) {
                    is GroupResult.Success -> buildJsonArray {
                        for (member in membersResult.data) {
                            add(
                                buildJsonObject {
                                    put("displayName", member.displayName?.let(::JsonPrimitive) ?: JsonNull)
                                    put("role", member.role?.let(::JsonPrimitive) ?: JsonNull)
                                    put("joinedAtMs", member.joinedAtMs?.let(::JsonPrimitive) ?: JsonNull)
                                    put("isMe", member.isMe)
                                },
                            )
                        }
                    }
                    is GroupResult.Failed -> {
                        errors += L10n.tp(L10n.t("群组「"), (group.name), L10n.t("」成员拉取失败："), (membersResult.message))
                        JsonArray(emptyList())
                    }
                }
                add(
                    buildJsonObject {
                        put("groupId", group.groupId)
                        put("name", group.name)
                        put("myRole", group.role?.let(::JsonPrimitive) ?: JsonNull)
                        put("memberCount", group.memberCount)
                        put("createdAtMs", group.createdAtMs?.let(::JsonPrimitive) ?: JsonNull)
                        put("members", membersJson)
                    },
                )
            }
        }
        is GroupResult.Failed -> {
            errors += L10n.tp(L10n.t("群组拉取失败："), (groupsResult.message))
            JsonArray(emptyList())
        }
    }

    val friendsJson: JsonObject = when (
        val friendResult = ServerConfig.friendClient(appContext).list()
    ) {
        is FriendResult.Success -> buildJsonObject {
            put(
                "friends",
                buildJsonArray {
                    for (friend in friendResult.data.friends) {
                        add(
                            buildJsonObject {
                                put("displayName", friend.displayName?.let(::JsonPrimitive) ?: JsonNull)
                                put("maskedIdentifier", friend.maskedIdentifier)
                                put("friendSinceMs", friend.friendSinceMs?.let(::JsonPrimitive) ?: JsonNull)
                            },
                        )
                    }
                },
            )
            put("blockedCount", friendResult.data.blocked.size)
            put("incomingRequestCount", friendResult.data.incomingRequests.size)
            put("outgoingRequestCount", friendResult.data.outgoingRequests.size)
        }
        is FriendResult.Failed -> {
            errors += L10n.tp(L10n.t("好友拉取失败："), (friendResult.message))
            buildJsonObject { put("friends", JsonArray(emptyList())) }
        }
    }

    val auditJson: JsonArray = runCatching {
        val entries = FileAuditLog(
            File(appContext.filesDir, "interop-audit.jsonl"),
        ).query(limit = 500)
        buildJsonArray {
            for (entry in entries) {
                add(
                    buildJsonObject {
                        put("timestampMs", entry.timestamp)
                        put("action", entry.action.name)
                        put("scope", entry.scope.name)
                        put("detail", entry.detail)
                    },
                )
            }
        }
    }.getOrElse {
        errors += L10n.t("本机记录读取失败")
        JsonArray(emptyList())
    }

    val root = buildJsonObject {
        put("exportedAtMs", System.currentTimeMillis())
        put("app", "My Love")
        put(
            "account",
            buildJsonObject {
                put("accountId", session.accountId?.let(::JsonPrimitive) ?: JsonNull)
                put("phone", session.phone?.let(::JsonPrimitive) ?: JsonNull)
                put("email", session.email?.let(::JsonPrimitive) ?: JsonNull)
                put(
                    "emailVerified",
                    session.emailVerified?.let(::JsonPrimitive) ?: JsonNull,
                )
                put("note", L10n.t("不含密码与登录令牌"))
            },
        )
        put("groups", groupsJson)
        put("friends", friendsJson)
        put("localAuditRecords", auditJson)
        put(
            "errors",
            buildJsonArray { errors.forEach { add(JsonPrimitive(it)) } },
        )
    }
    ExportBuildResult.Ready(
        Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), root),
    )
}
