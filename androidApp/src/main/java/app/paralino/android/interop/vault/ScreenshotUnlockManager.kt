package app.paralino.android.interop.vault

import app.paralino.android.interop.billing.BillingApiException
import app.paralino.android.interop.billing.ScreenshotKeyClient
import app.paralino.android.interop.screen.ScreenshotFullImageCrypto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 已保存半屏截图的付费解锁（第十一阶段，观看方本机执行）。
 *
 * 流程：扫描保险库中 [ScreenshotKeyState.ESCROWED] 的截屏条目，逐个
 * 向 relay 申请释放密钥（POST /screenshot/key/release，服务器校验
 * 权益令牌），解密完整图后替换半屏预览为主图、删除完整图密文、
 * 状态置 [ScreenshotKeyState.UNLOCKED]（替换而非双份保留：半屏是
 * 完整图的降级版，保留双份无价值且占空间，删密文也减少攻击面）。
 *
 * 触发时机（接入层负责调用，本类不自启）：
 * - 付费开通成功后（激活码兑换/单号确认/订单开通，权益验签通过）；
 * - App 启动且已付费时（补上次失败/离线遗留）；
 * - 保险库详情页手动重试按钮（[unlockOne]）。
 *
 * fail-closed：
 * - 无验签权益令牌（未付费）直接返回 NotPaid，不向服务器申请；
 * - 服务器 403（未付费/令牌被拒）停止整批，保留全部半屏；
 * - 单条解密失败/密钥不符/密文损坏：保留该条半屏与密文，记 Failed，
 *   继续下一条，可重试；绝不崩溃、绝不删半屏图。
 * - 密钥与解密出的完整图字节用完清零，不写日志、不进审计 detail
 *   （审计由 VaultRepository.replaceWithUnlockedFullImage 写元信息）。
 *
 * @param entitlementTokenProvider 验签通过的权益令牌原文提供者，
 *   接 EntitlementStore.loadRawTokenForServerCall()；未付费返回 null。
 * @param deviceIdProvider 本机设备 ID（与托管时 requesterDeviceId 一致）。
 */
class ScreenshotUnlockManager(
    private val repository: VaultRepository,
    private val keyClient: ScreenshotKeyClient,
    private val entitlementTokenProvider: () -> String?,
    private val deviceIdProvider: () -> String,
) {
    /** 串行化批量/单条解锁，防止开通自动解锁与手动重试并发重复申请。 */
    private val mutex = Mutex()

    /**
     * 批量解锁全部 ESCROWED 截屏。未付费返回 notPaid=true 的汇总
     * （不联网）；单条失败不中断整批（403 除外，见类注释）。
     */
    suspend fun unlockAllEscrowed(): ScreenshotUnlockSummary = mutex.withLock {
        val token = entitlementTokenProvider()?.takeIf { it.isNotBlank() }
            ?: return@withLock ScreenshotUnlockSummary(notPaid = true)
        val escrowed = repository.list(type = VaultItemType.SCREENSHOT)
            .filter { it.screenshotKeyState == ScreenshotKeyState.ESCROWED }
        var unlocked = 0
        var failed = 0
        for (item in escrowed) {
            when (unlockItemLocked(item, token)) {
                ScreenshotUnlockOutcome.Unlocked -> unlocked++
                ScreenshotUnlockOutcome.NotPaid ->
                    // 服务器明确未付费：整批都会被拒，停下保留半屏。
                    return@withLock ScreenshotUnlockSummary(
                        notPaid = true,
                        unlockedCount = unlocked,
                        failedCount = failed,
                        remainingCount = escrowed.size - unlocked - failed,
                    )
                is ScreenshotUnlockOutcome.Failed -> failed++
                ScreenshotUnlockOutcome.NotEscrowed -> Unit
            }
        }
        ScreenshotUnlockSummary(
            unlockedCount = unlocked,
            failedCount = failed,
            remainingCount = escrowed.size - unlocked - failed,
        )
    }

    /** 手动重试单条（保险库详情页按钮）。条目不存在/非托管态返回 NotEscrowed。 */
    suspend fun unlockOne(itemId: String): ScreenshotUnlockOutcome = mutex.withLock {
        val token = entitlementTokenProvider()?.takeIf { it.isNotBlank() }
            ?: return@withLock ScreenshotUnlockOutcome.NotPaid
        val item = repository.get(itemId)
            ?: return@withLock ScreenshotUnlockOutcome.NotEscrowed
        if (item.screenshotKeyState != ScreenshotKeyState.ESCROWED) {
            return@withLock ScreenshotUnlockOutcome.NotEscrowed
        }
        unlockItemLocked(item, token)
    }

    /** 调用方须已持 [mutex]。任何失败都保留半屏，返回 Failed/NotPaid。 */
    private suspend fun unlockItemLocked(
        item: VaultItem,
        entitlementToken: String,
    ): ScreenshotUnlockOutcome {
        val screenshotId = item.screenshotId?.takeIf { it.isNotBlank() }
            ?: return ScreenshotUnlockOutcome.Failed("条目缺少 screenshotId，无法申请密钥")
        val ciphertext = runCatching { repository.readFullImageCipher(item.id) }
            .getOrNull()
            ?: return ScreenshotUnlockOutcome.Failed("完整图密文读取失败，已保留半屏图")
        val key = try {
            keyClient.releaseKey(
                screenshotId = screenshotId,
                deviceId = deviceIdProvider(),
                entitlementToken = entitlementToken,
            )
        } catch (error: BillingApiException) {
            return when {
                // 设备令牌与 body 设备不一致（接线/换机问题，不是没付费）：
                // 保留半屏如实说明，不误导用户去付费。
                error.serverCode == "device_mismatch" ->
                    ScreenshotUnlockOutcome.Failed(
                        "设备校验不一致，完整图暂时无法解锁，已保留半屏图",
                    )
                // 未付费：整批都会被拒，保留半屏提示付费。
                error.httpCode == 403 -> ScreenshotUnlockOutcome.NotPaid
                // 托管过期（410）/服务器无此截图（404）：完整图已无法
                // 解锁，保留半屏如实说明，不再反复重试同一条。
                error.httpCode == 410 ->
                    ScreenshotUnlockOutcome.Failed(
                        "完整图托管已过期，无法再解锁，已保留半屏图",
                    )
                error.httpCode == 404 ->
                    ScreenshotUnlockOutcome.Failed(
                        "服务器没有这张截图的完整图密钥，已保留半屏图",
                    )
                else -> ScreenshotUnlockOutcome.Failed(error.userMessage)
            }
        } catch (error: Exception) {
            return ScreenshotUnlockOutcome.Failed("申请完整图密钥失败，请检查网络后重试")
        }
        var fullPlain: ByteArray? = null
        return try {
            // 密钥不符/密文被篡改在此抛异常：保留半屏与密文，可重试。
            fullPlain = ScreenshotFullImageCrypto.decrypt(screenshotId, ciphertext, key)
            val replaced = repository.replaceWithUnlockedFullImage(item.id, fullPlain)
            if (replaced == null) {
                ScreenshotUnlockOutcome.Failed("完整图写入保险库失败，已保留半屏图")
            } else {
                ScreenshotUnlockOutcome.Unlocked
            }
        } catch (error: Exception) {
            ScreenshotUnlockOutcome.Failed("完整图解密失败，已保留半屏图，可稍后重试")
        } finally {
            key.fill(0)
            fullPlain?.fill(0)
            ciphertext.fill(0)
        }
    }
}

/** 单条解锁结果。UI 据此提示：成功刷新图片、未付费引导付费、失败可重试。 */
sealed interface ScreenshotUnlockOutcome {
    data object Unlocked : ScreenshotUnlockOutcome
    data object NotPaid : ScreenshotUnlockOutcome
    data object NotEscrowed : ScreenshotUnlockOutcome
    data class Failed(val message: String) : ScreenshotUnlockOutcome
}

/** 批量解锁汇总（开通成功提示/启动补解锁日志口径，不含内容与密钥）。 */
data class ScreenshotUnlockSummary(
    val notPaid: Boolean = false,
    val unlockedCount: Int = 0,
    val failedCount: Int = 0,
    val remainingCount: Int = 0,
)
