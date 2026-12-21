package app.paralino.android.interop

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.account.AccountClient
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.friend.FriendClient
import app.paralino.android.interop.social.SocialClient
import app.paralino.android.interop.group.GroupClient
import app.paralino.android.interop.billing.BillingServerConfig
import app.paralino.android.interop.billing.ClaimClient
import app.paralino.android.interop.billing.InviteClient
import app.paralino.android.interop.billing.LicenseRedeemClient
import app.paralino.android.interop.billing.OrderClient
import app.paralino.android.interop.billing.ScreenshotKeyClient
import app.paralino.android.interop.avatar.AvatarClient
import app.paralino.android.interop.push.PushClient

/**
 * 服务器地址单点配置（第十六阶段 A 组，与 own-app C 组统一口径）。
 *
 * 全 App 自有业务只有一个服务器地址事实来源：[RELAY_BASE_URL]。
 * 账号、绑定、邀请、付费（¥50）/激活码/单号、截屏密钥全部经
 * [BillingServerConfig]（其 baseUrl 默认指向本常量）从这里取址，
 * 信令 wss 由 https 派生；禁止在各客户端再写死地址，禁止默认
 * 上游（Appwrite / Polar / RevenueCat）地址用于注册/账号/付费。
 *
 * 注入方式（https 域名就绪后，只改下面一行，重新打包）：
 *     const val RELAY_BASE_URL: String = "https://relay.<你的域名>"
 * relay 在用户 ECS 121.43.61.114:8790；要求 https 开头、不带
 * 末尾斜杠、不带路径、不带 8790 端口（443 反代到本机 8790）。
 * 域名/证书未就绪前保持空串：账号页明示「服务器地址还没配置好」
 * 并禁用提交，其余客户端构造时直接报错（fail-closed），
 * 绝不偷偷连上游或别的地址。
 *
 * 过渡期明文 http（禁止正式使用）：仅本地联调可临时同时改两处：
 * 填 http 地址 + [ALLOW_INSECURE_HTTP_FOR_DEBUG] 改 true；
 * 联调完必须改回空串/https + false，不得带着 true 出正式包。
 */
object ServerConfig {

    /**
     * 自有 ECS relay 的 https 地址（待注入占位）。
     * 空串 = 未配置。注入示例见文件头注释，只改这一行。
     */
    const val RELAY_BASE_URL: String = "https://invitation-telecharger-score-lite.trycloudflare.com"

    /**
     * 明文 http/ws 调试开关，正式版必须 false。
     * 各客户端 allowInsecure*ForDebug 参数默认值统一取这里，
     * 不得在调用处单独传 true 绕过（本地联调改这里一处）。
     */
    const val ALLOW_INSECURE_HTTP_FOR_DEBUG: Boolean = false

    /** 地址是否已按正式口径配置（https；调试开关打开时也认 http）。 */
    val isConfigured: Boolean
        get() {
            val url = RELAY_BASE_URL.trim()
            return url.startsWith("https://") ||
                (ALLOW_INSECURE_HTTP_FOR_DEBUG && url.startsWith("http://"))
        }

    /**
     * 取可用地址；未配置/非 https 时抛错并指明注入位置。
     * 付费、邀请、绑定等客户端构造时走这里，宁可报错也不连错地址。
     */
    fun requireBaseUrl(): String {
        check(isConfigured) {
            L10n.t("服务器地址还没配置好：请在 interop/ServerConfig.RELAY_BASE_URL ") +
                L10n.t("填入 https 域名，正式版禁止明文 http")
        }
        return RELAY_BASE_URL.trim().trimEnd('/')
    }

    /**
     * 账号门禁专用：未配置时返回不可达占位地址构造客户端
     * （登录页提交已禁用、不会真发请求，已登录会话可离线恢复）。
     * 占位域名只在此出现一次，其余代码不得复制。
     */
    fun baseUrlOrPlaceholder(): String =
        if (isConfigured) RELAY_BASE_URL.trim().trimEnd('/')
        else "https://relay.invalid"

    /**
     * 信令 WebSocket 地址，由 [RELAY_BASE_URL] 派生（https→wss），
     * 不单独配置第二个地址。未配置时返回空串，信令客户端构造报错。
     */
    fun webSocketBaseUrl(): String {
        if (!isConfigured) return ""
        return RELAY_BASE_URL.trim().trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
    }

    // ---- 客户端工厂：全部从单点取址，调用处不要再传 baseUrl ----

    /** 统一服务器配置；[authTokenProvider] 接自有账号会话令牌。 */
    fun serverConfig(
        authTokenProvider: () -> String? = { null },
    ): BillingServerConfig = BillingServerConfig(
        authTokenProvider = authTokenProvider,
    )

    /** 账号客户端：未配置时占位构造（提交禁用），不真发请求。 */
    fun accountClient(
        authTokenProvider: () -> String? = { null },
    ): AccountClient = AccountClient(
        BillingServerConfig(
            baseUrl = baseUrlOrPlaceholder(),
            authTokenProvider = authTokenProvider,
        ),
    )

    /** 群组客户端：设备令牌由客户端内部经 /device/register 取得。 */
    fun groupClient(context: Context): GroupClient = GroupClient(context)

    fun bindClient(
        authTokenProvider: () -> String? = { null },
    ): BindClient = BindClient(serverConfig(authTokenProvider))

    /**
     * 好友客户端：账号令牌从本机会话取（每次请求现读，登录/退出
     * 后自动跟随）；未登录时令牌为空，服务器回 401，UI 拦截注册。
     */
    fun friendClient(context: Context): FriendClient {
        val sessionStore = AccountSessionStore(context.applicationContext)
        return FriendClient(
            serverConfig(authTokenProvider = { sessionStore.load()?.token }),
        )
    }

    /**
     * 社交专区客户端（朋友圈/私聊/频道/短视频）：与好友同一
     * 账号令牌口径，每次请求现读会话；未登录令牌为空回 401，
     * 导航层已拦截游客。
     */
    fun socialClient(context: Context): SocialClient {
        val sessionStore = AccountSessionStore(context.applicationContext)
        return SocialClient(
            serverConfig(authTokenProvider = { sessionStore.load()?.token }),
        )
    }

    fun inviteClient(
        context: Context? = null,
        authTokenProvider: () -> String? = { null },
    ): InviteClient = InviteClient(serverConfig(authTokenProvider), context = context)

    fun orderClient(
        authTokenProvider: () -> String? = { null },
    ): OrderClient = OrderClient(serverConfig(authTokenProvider))

    fun claimClient(
        context: Context? = null,
        authTokenProvider: () -> String? = { null },
    ): ClaimClient {
        val config = serverConfig(authTokenProvider)
        return ClaimClient(config, OrderClient(config), context = context)
    }

    fun licenseRedeemClient(
        context: Context? = null,
        authTokenProvider: () -> String? = { null },
    ): LicenseRedeemClient {
        val config = serverConfig(authTokenProvider)
        return LicenseRedeemClient(config, OrderClient(config), context = context)
    }

    fun screenshotKeyClient(
        authTokenProvider: () -> String? = { null },
    ): ScreenshotKeyClient = ScreenshotKeyClient(serverConfig(authTokenProvider))

    /** 服务器头像客户端（修复轮8）：账号/设备令牌内部现读。 */
    fun avatarClient(context: Context): AvatarClient =
        AvatarClient(context.applicationContext)

    /** 推送注册/状态客户端（修复轮8）：账号令牌现读。 */
    fun pushClient(context: Context): PushClient {
        val sessionStore = AccountSessionStore(context.applicationContext)
        return PushClient(
            serverConfig(authTokenProvider = { sessionStore.load()?.token }),
            appContext = context.applicationContext,
        )
    }
}
