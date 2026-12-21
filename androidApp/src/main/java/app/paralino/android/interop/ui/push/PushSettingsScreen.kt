package app.paralino.android.interop.ui.push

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.push.FcmTokenProvider
import app.paralino.android.interop.push.PushProviderStatus
import app.paralino.android.interop.push.PushResult
import app.paralino.android.interop.ui.social.SocialErrorBar
import app.paralino.android.interop.ui.social.SocialLoading
import app.paralino.android.interop.ui.social.SocialTopBar
import app.paralino.android.interop.ui.social.socialAccentTextColor
import app.paralino.android.interop.ui.social.socialBorderColor
import app.paralino.android.interop.ui.social.socialInsetColor
import kotlinx.coroutines.launch

/**
 * 推送设置页（修复轮8）：各厂商通道在服务器上配没配
 * （configured）明示，未配置的直说未配置、不假装能推；
 * FCM 提供注册入口（取 token 后 POST /push/register），
 * 没带 FCM/没配 google-services.json 时明示原因不崩。
 * 国内厂商（华为/小米等）需要对应 SDK 与服务器密钥，
 * 未配置前只展示状态，不提供假注册按钮。
 */
@Composable
fun PushSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember(context) { ServerConfig.pushClient(context) }
    var providers by remember {
        mutableStateOf<List<PushProviderStatus>>(emptyList())
    }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var registering by remember { mutableStateOf(false) }
    var fcmRegistered by remember { mutableStateOf(false) }

    fun refresh() {
        loading = true
        scope.launch {
            when (val result = client.status()) {
                is PushResult.Success -> {
                    providers = result.data
                    error = null
                }
                is PushResult.Failed -> error = result.message
            }
            loading = false
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        SocialTopBar(title = L10n.t("🔔 推送设置"), onBack = onBack) {
            TextButton(onClick = { refresh() }) {
                Text(L10n.t("刷新"), color = socialAccentTextColor())
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                text = L10n.t(
                    "推送的作用：应用被系统杀掉后，家人请求、SOS、消息还能通过厂商通道叫醒应用。通道要在服务器上配好密钥才能真推，下面是服务器的真实配置状态。",
                ),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
            Spacer(Modifier.height(12.dp))
            if (!loading && providers.isNotEmpty() &&
                providers.none { it.configured }
            ) {
                // 全通道未配置时把话说死，不给假希望。
                Text(
                    text = L10n.t(
                        "⚠ 服务器目前一个推送通道都没配置好，现在推不了任何消息。注册 token 只是先登记，配好密钥后才能真推；在此之前请把应用加入电池白名单，靠保活和打开时补拉。",
                    ),
                    color = socialAccentTextColor(),
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(Modifier.height(8.dp))
            }
            notice?.let {
                Text(
                    it,
                    color = socialAccentTextColor(),
                    style = MaterialTheme.typography.body2,
                )
                Spacer(Modifier.height(8.dp))
            }
            error?.let {
                SocialErrorBar(it) { refresh() }
                Spacer(Modifier.height(8.dp))
            }
            if (loading && providers.isEmpty()) {
                SocialLoading()
            }
            providers.forEach { provider ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colors.surface)
                        .border(
                            1.dp, socialBorderColor(),
                            RoundedCornerShape(14.dp),
                        )
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = L10n.t(provider.label),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.body1,
                        )
                        Text(
                            text = when {
                                provider.provider == "fcm" &&
                                    fcmRegistered &&
                                    provider.configured ->
                                    L10n.t("本机已注册，服务器可以推到这台手机")
                                provider.provider == "fcm" &&
                                    fcmRegistered ->
                                    L10n.t(
                                        "本机 token 已登记，但服务器还没配置这个通道，现在推不了",
                                    )
                                provider.configured ->
                                    L10n.t("服务器已配置这个通道")
                                else ->
                                    L10n.t(
                                        "服务器未配置这个通道，现在推不了（不是你手机设置的问题）",
                                    )
                            },
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.65f),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    BoxBadge(
                        text = if (provider.configured) {
                            L10n.t("已配置")
                        } else {
                            L10n.t("未配置")
                        },
                        active = provider.configured,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = L10n.t("注册本机 FCM 推送"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Text(
                text = L10n.t(
                    "点下面按钮取这台手机的 FCM token 并注册到服务器。直装版没带 FCM、或还没配 google-services.json 时，会明示原因，不影响其它功能。",
                ),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
                modifier = Modifier.padding(top = 4.dp),
            )
            TextButton(
                enabled = !registering,
                onClick = {
                    registering = true
                    scope.launch {
                        when (
                            val tokenResult =
                                FcmTokenProvider.fetchToken(context)
                        ) {
                            is FcmTokenProvider.TokenResult.Unavailable -> {
                                error = tokenResult.reason
                            }
                            is FcmTokenProvider.TokenResult.Success -> {
                                when (
                                    val result = client.register(
                                        provider = "fcm",
                                        token = tokenResult.token,
                                    )
                                ) {
                                    is PushResult.Success -> {
                                        fcmRegistered =
                                            result.data.registered
                                        error = null
                                        // 防假成功：token 登记了
                                        // 不等于能推，未配置
                                        // 必须明示推不了。
                                        val knownConfigured =
                                            result.data.configured
                                                ?: providers
                                                    .firstOrNull {
                                                        it.provider ==
                                                            "fcm"
                                                    }?.configured
                                        notice = when {
                                            !result.data.registered ->
                                                L10n.t(
                                                    "服务器没确认收下 token，推送还没注册上，请稍后重试",
                                                )
                                            knownConfigured == true ->
                                                L10n.t(
                                                    "FCM 推送已注册，服务器可以推到这台手机",
                                                )
                                            knownConfigured == false ->
                                                L10n.t(
                                                    "token 已登记，但服务器还没配置 FCM 密钥，现在还推不了。配好后不用重新注册就能推。",
                                                )
                                            else ->
                                                L10n.t(
                                                    "token 已登记，但服务器没明说配没配 FCM 密钥，先按还推不了看待，刷新状态确认。",
                                                )
                                        }
                                        refresh()
                                    }
                                    is PushResult.Failed ->
                                        error = result.message
                                }
                            }
                        }
                        registering = false
                    }
                },
            ) {
                Text(
                    text = if (registering) {
                        L10n.t("注册中…")
                    } else {
                        L10n.t("注册 FCM 推送")
                    },
                    color = socialAccentTextColor(),
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = L10n.t(
                    "华为/小米/OPPO/vivo/荣耀/魅族推送需要各自的 SDK 和服务器密钥，配好后这里会显示已配置。在那之前，应用靠保活和打开时补拉消息，请把应用加入电池白名单。",
                ),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun BoxBadge(text: String, active: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.caption.copy(
            fontWeight = FontWeight.Bold,
        ),
        color = socialAccentTextColor(),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (active) socialInsetColor()
                else MaterialTheme.colors.surface,
            )
            .border(1.dp, socialBorderColor(), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
