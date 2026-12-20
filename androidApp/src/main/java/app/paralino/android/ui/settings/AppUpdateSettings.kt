package app.paralino.android.ui.settings

import app.paralino.android.utils.L10n

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.paralino.android.BuildConfig
import app.paralino.android.interop.ServerConfig
import app.paralino.core.ui.theme.glassCard
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * 版本更新检查提示（任务 G 第 12 条，借鉴热门软件「检查更新」）。
 *
 * 设置页显示当前版本，点「检查更新」向自有 relay 的
 * GET /app/version 问最新版（版本号/版本名/更新说明/下载地址，
 * 由服务器环境变量配置，未配置时服务器回当前基线版）。
 * 有新版明示新版本号+说明，有 https 下载地址才给「去下载」
 * 按钮（跳浏览器下载，不自动安装、不静默更新）；已是最新、
 * 检查失败（无网/服务器未配置/响应异常）都中文明示原因，
 * 不冒充已最新。只手动检查，不后台轮询、不打扰使用。
 */
data class AppVersionInfo(
    val latestVersionCode: Int,
    val latestVersionName: String?,
    val downloadUrl: String?,
    val releaseNotes: String?,
    val minSupportedVersionCode: Int?,
)

sealed interface AppUpdateCheckResult {
    data class UpToDate(val info: AppVersionInfo) : AppUpdateCheckResult
    data class UpdateAvailable(
        val info: AppVersionInfo,
        val forceRecommended: Boolean,
    ) : AppUpdateCheckResult
    data class Failed(val message: String) : AppUpdateCheckResult
}

/** 纯判定：最新版号大于当前才算有新版；低于最低支持版号标强提醒。 */
fun evaluateAppUpdate(
    currentVersionCode: Int,
    info: AppVersionInfo,
): AppUpdateCheckResult = when {
    info.latestVersionCode > currentVersionCode ->
        AppUpdateCheckResult.UpdateAvailable(
            info = info,
            forceRecommended = info.minSupportedVersionCode != null &&
                currentVersionCode < info.minSupportedVersionCode,
        )
    else -> AppUpdateCheckResult.UpToDate(info)
}

/** 解析 relay /app/version 响应；字段缺失/类型不对返回 null（上层明示异常）。 */
fun parseAppVersionInfo(body: String): AppVersionInfo? = runCatching {
    val root: JsonObject = Json.parseToJsonElement(body).jsonObject
    val code = (root["latestVersionCode"] as? JsonPrimitive)?.intOrNull
        ?: return null
    fun stringOrNull(key: String): String? =
        (root[key] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() }
    AppVersionInfo(
        latestVersionCode = code,
        latestVersionName = stringOrNull("latestVersionName"),
        downloadUrl = stringOrNull("downloadUrl")
            ?.takeIf { it.startsWith("https://") || it.startsWith("http://121.43.61.114/mylove/") },
        releaseNotes = stringOrNull("releaseNotes"),
        minSupportedVersionCode =
            (root["minSupportedVersionCode"] as? JsonPrimitive)?.intOrNull,
    )
}.getOrNull()

private suspend fun checkAppUpdate(): AppUpdateCheckResult =
    withContext(Dispatchers.IO) {
        if (!ServerConfig.isConfigured) {
            return@withContext AppUpdateCheckResult.Failed(
                L10n.t("服务器地址还没配置好，暂时没法检查更新。"),
            )
        }
        runCatching {
            val connection = URL(
                ServerConfig.requireBaseUrl() + "/app/version",
            ).openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.requestMethod = "GET"
            val code = connection.responseCode
            val body = if (code in 200..299) {
                connection.inputStream.bufferedReader(Charsets.UTF_8).readText()
            } else {
                connection.errorStream?.bufferedReader(Charsets.UTF_8)?.readText()
                    .orEmpty()
            }
            connection.disconnect()
            if (code !in 200..299) {
                return@runCatching AppUpdateCheckResult.Failed(
                    L10n.tp(L10n.t("服务器暂时没法检查更新（HTTP "), (code), L10n.t("），稍后再试。")),
                )
            }
            val info = parseAppVersionInfo(body)
                ?: return@runCatching AppUpdateCheckResult.Failed(
                    L10n.t("服务器返回的版本信息看不懂，稍后再试或联系管理员。"),
                )
            evaluateAppUpdate(BuildConfig.VERSION_CODE, info)
        }.getOrElse {
            AppUpdateCheckResult.Failed(
                L10n.t("检查更新失败：网络不通或服务器连不上，联网后再试。"),
            )
        }
    }

@Composable
fun AppUpdateSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<AppUpdateCheckResult?>(null) }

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
                    text = L10n.t("版本更新"),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = L10n.tp(L10n.t("当前版本 "), (BuildConfig.VERSION_NAME)) +
                        "（${BuildConfig.VERSION_CODE}）",
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                    ),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(
                enabled = !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        result = checkAppUpdate()
                        checking = false
                    }
                },
            ) {
                Text(text = if (checking) L10n.t("检查中…") else L10n.t("检查更新"))
            }
        }
        when (val current = result) {
            null -> Unit
            is AppUpdateCheckResult.UpToDate -> {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = L10n.t("已是最新版本，不用更新。"),
                    style = MaterialTheme.typography.body2,
                )
            }
            is AppUpdateCheckResult.Failed -> {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = current.message,
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.error,
                    ),
                )
            }
            is AppUpdateCheckResult.UpdateAvailable -> {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = buildString {
                        append(L10n.t("有新版本"))
                        current.info.latestVersionName?.let { append(" $it") }
                        append(L10n.tp("（", (current.info.latestVersionCode), L10n.t("），建议更新。")))
                        if (current.forceRecommended) {
                            append(L10n.t("当前版本太旧，部分功能可能已不能用，请尽快更新。"))
                        }
                        current.info.releaseNotes?.let {
                            append(L10n.t("\n更新说明："))
                            append(it)
                        }
                    },
                    style = MaterialTheme.typography.body2,
                )
                val downloadUrl = current.info.downloadUrl ?: "http://121.43.61.114/mylove/"
                if (downloadUrl != null) {
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)),
                            )
                        }
                    }) {
                        Text(text = L10n.t("去下载新版本"))
                    }
                } else {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = L10n.t("下载地址还没公布，请联系管理员拿新安装包。"),
                        style = MaterialTheme.typography.body2.copy(
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.82f),
                        ),
                    )
                }
            }
        }
    }
}
