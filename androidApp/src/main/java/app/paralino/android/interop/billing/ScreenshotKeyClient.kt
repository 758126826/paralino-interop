package app.paralino.android.interop.billing

import app.paralino.android.utils.L10n

import java.util.Base64
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * 完整图密钥托管/释放客户端（第十一阶段），与激活码/订单共用
 * [BillingHttp]（https、Authorization 头、错误映射口径一致）。
 *
 * 服务器契约（relay 组已实现，字段名以此为准）：
 * - 两接口都必须带 Authorization: Bearer <设备令牌>
 *   （/device/register 签发）：escrow 令牌设备 = 托管方（被截方
 *   本机），release 令牌设备 = 受益方（观看方本机）且须与 body
 *   deviceId 一致，否则 401/403 device_mismatch。设备令牌经
 *   [deviceTokenProvider]
 *   注入（未传时用 [BillingServerConfig.authTokenProvider]）；
 *   接线待做：现有网络层尚无 /device/register 令牌的现成注入，
 *   接入层须把本机设备令牌接进来，令牌为空服务器必拒。
 * - POST /screenshot/key/escrow
 *   {screenshotId, requesterDeviceId, escrowerDeviceId?, keyBase64,
 *   accountId?}（escrowerDeviceId 可选、缺省取令牌设备，传了须与
 *   令牌一致否则 403 device_mismatch；本客户端不传）
 *   screenshotId 须匹配 [A-Za-z0-9_-]{8,128}（本客户端用 UUID）；
 *   keyBase64 解码后恰 32 字节。201 新托管 / 200 幂等重复托管，
 *   两者都算成功。被截手机在免费截屏 + 对方同意保存时直传托管密钥；
 *   requesterDeviceId 为观看方设备（申请释放的受益设备）。
 *   已确认契约（relay 已实现）：escrow 令牌设备 = 托管方
 *   （被截方），requesterDeviceId 为受益设备（观看方），两者不
 *   要求一致，被截方直传不会被 device_mismatch 拒绝；release 时
 *   服务器校验令牌设备 = deviceId = 受益方，托管方本人释放被拒
 *   （除非他同时是受益方）。同 screenshotId+同受益方+同密钥幂等
 *   200、同受益方换密钥 409、不同受益方 403。接线给
 *   [deviceTokenProvider] 供本机设备令牌即可（escrow 在被截方
 *   供被截方令牌，release 在观看方供观看方令牌）。
 * - POST /screenshot/key/release {screenshotId, deviceId, entitlementToken?}
 *   阶段45-A 截屏不收费：服务器只校验设备令牌与受益方一致，
 *   不再要求付费权益；entitlementToken 可选带上兼容旧 relay。
 *   通过返回 200 {keyBase64, releasedAt, expiresAt, releaseCount}；
 *   托管过期 410、未知 screenshotId 404、设备不一致
 *   401/403 device_mismatch。本客户端以 [BillingApiException]
 *   抛出（httpCode 区分），调用方据此保留半屏。
 *
 * 安全：
 * - 密钥与权益令牌只放 POST body 走 https，不进 URL、不写日志、不落盘；
 *   释放拿到的密钥用完由调用方清零（见 vault/ScreenshotUnlockManager）。
 * - 托管由被截手机直传，不经观看方明文（理由见 screen/ScreenshotEscrow.kt）；
 *   本客户端 escrowKey 只应在被截方管线调用，releaseKey 只应在观看方调用。
 * - 服务器是密钥托管信任点：服务器被攻破可释放已托管密钥，
 *   已释放密钥无法收回（见 BILLING.md 第十一阶段安全边界）。
 */
class ScreenshotKeyClient(
    serverConfig: BillingServerConfig,
    okHttpClient: OkHttpClient = BillingHttp.defaultClient(),
    /**
     * 设备令牌提供者（/device/register 签发，Authorization: Bearer）。
     * 供本机设备令牌：escrow 时本机为托管方（被截方），release 时
     * 本机为受益方（观看方），见类注释已确认契约。
     * 为 null 时用 [BillingServerConfig.authTokenProvider]；
     * 两者都给不出令牌时服务器返回 401/403，托管/释放必然失败——
     * 接线时必须接上本机设备令牌。
     */
    deviceTokenProvider: (() -> String?)? = null,
) {
    private val http = BillingHttp(
        if (deviceTokenProvider != null) {
            serverConfig.copy(authTokenProvider = deviceTokenProvider)
        } else {
            serverConfig
        },
        okHttpClient,
    )

    /**
     * 托管完整图密钥（旧半屏方案兼容保留）。成功返回 Unit；
     * 失败抛 [BillingApiException]，截屏管线据此丢弃密文只发预览。
     * [accountId] 可空：有账号体系时传观看方账号，服务器据此绑定权益。
     */
    suspend fun escrowKey(
        screenshotId: String,
        requesterDeviceId: String,
        key: ByteArray,
        accountId: String? = null,
    ) {
        require(SCREENSHOT_ID_PATTERN.matches(screenshotId)) {
            L10n.t("screenshotId 须为 8-128 位字母/数字/下划线/连字符")
        }
        require(requesterDeviceId.isNotBlank()) { L10n.t("requesterDeviceId 不能为空") }
        require(key.size == KEY_LENGTH_BYTES) { L10n.t("完整图密钥长度不对") }
        http.postJson(
            "/screenshot/key/escrow",
            buildJsonObject {
                put("screenshotId", screenshotId)
                put("requesterDeviceId", requesterDeviceId)
                put("keyBase64", Base64.getEncoder().encodeToString(key))
                if (!accountId.isNullOrBlank()) put("accountId", accountId)
            },
        )
    }

    /**
     * 申请释放完整图密钥（受益观看方调用，不要求付费）。
     * [entitlementToken] 可空：有验签权益时带上兼容旧 relay，
     * 新 relay 不校验它，只认设备令牌与受益方一致。
     * 成功返回 32 字节密钥，调用方解密后立即清零。
     */
    suspend fun releaseKey(
        screenshotId: String,
        deviceId: String,
        entitlementToken: String? = null,
    ): ByteArray {
        require(SCREENSHOT_ID_PATTERN.matches(screenshotId)) {
            L10n.t("screenshotId 须为 8-128 位字母/数字/下划线/连字符")
        }
        require(deviceId.isNotBlank()) { L10n.t("deviceId 不能为空") }
        val response = http.postJson(
            "/screenshot/key/release",
            buildJsonObject {
                put("screenshotId", screenshotId)
                put("deviceId", deviceId)
                if (!entitlementToken.isNullOrBlank()) {
                    put("entitlementToken", entitlementToken)
                }
            },
        )
        val keyBase64 = response.stringOrNull("keyBase64")
            ?: throw BillingApiException(
                httpCode = 200,
                serverCode = "bad_response",
                message = L10n.t("服务器未返回完整图密钥，请稍后重试"),
            )
        val key = runCatching { Base64.getDecoder().decode(keyBase64) }.getOrNull()
            ?: throw BillingApiException(
                httpCode = 200,
                serverCode = "bad_response",
                message = L10n.t("服务器返回的完整图密钥格式不对，请稍后重试"),
            )
        if (key.size != KEY_LENGTH_BYTES) {
            key.fill(0)
            throw BillingApiException(
                httpCode = 200,
                serverCode = "bad_response",
                message = L10n.t("服务器返回的完整图密钥长度不对，请稍后重试"),
            )
        }
        return key
    }

    companion object {
        /** AES-256 密钥字节数，与 screen/ScreenshotFullImageCrypto 一致。 */
        const val KEY_LENGTH_BYTES: Int = 32

        /** 服务器 screenshotId 格式（UUID 满足）。 */
        private val SCREENSHOT_ID_PATTERN = Regex("[A-Za-z0-9_-]{8,128}")
    }
}
