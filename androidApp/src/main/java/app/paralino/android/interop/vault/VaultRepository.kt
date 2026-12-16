package app.paralino.android.interop.vault

import app.paralino.android.utils.L10n

import app.paralino.android.interop.audit.AuditLog
import app.paralino.android.interop.audit.AuditTrail
import app.paralino.android.interop.audit.PeerAuditReporter
import app.paralino.android.interop.model.AuditAction
import app.paralino.android.interop.model.AuditEntry
import java.util.UUID

/**
 * 本地保存库仓库契约（B 组 UI 按此接口开发，不要绕过它直接读写 vault 文件）。
 *
 * 门禁与审计（实现必须遵守）：
 * - [save] 入口强制检查 `item.saveAllowed`：false 必须抛 IllegalStateException，
 *   且不得写入任何文件/索引。对方未同意保存时只能实时查看。
 * - 保存 / 查看（[readDecrypted]）/ 删除 / 清空 / 保留清理都写 AuditLog。
 * - 审计 detail 不得包含内容本身、坐标明文或绝对路径，只写条目 id/类型/大小等元信息。
 *
 * 审计动作使用 model 包 AuditAction 的 VAULT_SAVED/VAULT_VIEWED/
 * VAULT_DELETED/VAULT_EXPORTED，detail 前缀（vault.save / vault.view /
 * vault.delete / vault.clear / vault.export）保留以便日志可读与细分来源，
 * scope 按 VaultItemType.consentScope 映射。
 */
interface VaultRepository {

    /**
     * 保存一条记录。[plainBytes] 为明文字节（原图/截屏/录制文件等），仓库负责加密落盘，
     * 并回填 relativePath / sizeBytes / sha256 后返回最终索引项；
     * 纯元数据条目（定位快照、应用使用情况）传 null，内容放 item.detailJson。
     *
     * @throws IllegalStateException item.saveAllowed 为 false（对方未同意保存），或 id 已存在。
     * @throws IllegalArgumentException id/peerDeviceId/grantNonce 为空或 id 含非法字符。
     */
    suspend fun save(item: VaultItem, plainBytes: ByteArray?): VaultItem

    /**
     * 保存免费半屏截屏及其完整图密文（第十一阶段）。
     * [plainBytes] 为半屏预览 JPEG 明文（仓库加密落盘同 [save]）；
     * [fullImageCipher] 为被截方产出的完整图密文（AES-256-GCM，
     * 密钥托管在服务器，本机无密钥），仓库再套一层本机加密存加密区，
     * 条目状态置 [ScreenshotKeyState.ESCROWED]。
     * [fullImageCipher] 为 null 时等同 [save]（状态 NONE）。
     * 门禁同 [save]：saveAllowed=false 必须拒绝且不落任何文件——
     * 未同意保存时完整图密文不保存、密钥不托管，只显示半屏预览。
     *
     * @throws IllegalArgumentException 密文非空但 screenshotId 为空、
     *   或条目类型不是 SCREENSHOT。
     */
    suspend fun saveWithFullImageCipher(
        item: VaultItem,
        plainBytes: ByteArray,
        fullImageCipher: ByteArray?,
        screenshotId: String?,
    ): VaultItem

    /**
     * 读取完整图密文（已剥保险库本机加密层，仍是托管密钥加密的密文）。
     * 条目不存在/无完整图返回 null。读密文不等于查看内容，不写查看审计；
     * 解锁成功由 [replaceWithUnlockedFullImage] 写审计。
     */
    suspend fun readFullImageCipher(id: String): ByteArray?

    /**
     * 解锁落盘：以解密出的完整图明文替换半屏预览为主图，删除完整图
     * 密文与旧半屏文件，状态置 [ScreenshotKeyState.UNLOCKED]
     * （替换而非双份保留，理由见 ScreenshotUnlockManager）。
     * 条目不存在或非 ESCROWED 态返回 null，不改动任何文件。
     * 写 vault.screenshot.unlock 审计（元信息，不含内容/密钥）。
     */
    suspend fun replaceWithUnlockedFullImage(id: String, fullPlainBytes: ByteArray): VaultItem?

    /**
     * 列出条目，按 createdAt 倒序（最新在前）。
     * [type]/[peerDeviceId] 非空时过滤；[query] 非空时对 title/peerName/detailJson
     * 做不区分大小写的子串匹配。列出元数据本身不写审计，打开内容走 [readDecrypted] 才记查看。
     */
    suspend fun list(
        type: VaultItemType? = null,
        peerDeviceId: String? = null,
        query: String = "",
    ): List<VaultItem>

    /** 按 id 取元数据，不存在返回 null。不写审计（未打开内容）。 */
    suspend fun get(id: String): VaultItem?

    /**
     * 解密读取条目内容明文字节，并写 vault.view 审计。
     * 条目不存在、或为纯元数据条目（无文件，内容在 detailJson）时返回 null。
     * 解密认证失败或 sha256 复核不一致时抛异常，不返回可能被篡改的数据。
     */
    suspend fun readDecrypted(id: String): ByteArray?

    /** 删除一条（加密文件+缩略图+完整图密文+索引），写 vault.delete 审计。不存在返回 false。 */
    suspend fun delete(id: String): Boolean

    /**
     * 批量清空：[peerDeviceId]/[type] 非空时只清匹配项，两者都空清全部。
     * 每条被删记录各写一条 vault.delete，另写一条 vault.clear 汇总。返回删除条数。
     */
    suspend fun clear(peerDeviceId: String? = null, type: VaultItemType? = null): Int

    /** 全部条目明文字节数之和（容量统计口径，见 VaultItem.sizeBytes）。 */
    suspend fun totalSizeBytes(): Long

    /**
     * 跑一轮保留清理：先删过期（createdAt 早于 now - retentionDays），
     * 再在总量超过 maxTotalBytes 时按最旧优先删，直至回到上限内。
     * 删除文件+索引并写审计。返回删除条数。
     * 本方法被显式调用时总是执行；RetentionPolicy.autoCleanup 只控制
     * save() 后是否自动触发，不影响手动清理。
     */
    suspend fun runRetentionCleanup(now: Long): Int
}

/**
 * vault 审计统一入口。detail 前缀即事件名，格式：
 * `vault.save id=<id> type=<TYPE> size=<bytes>`（不含内容/路径/坐标）。
 * action 用 AuditAction.VAULT_* 专用值。
 */
internal fun AuditLog.appendVaultAudit(
    action: AuditAction,
    item: VaultItem,
    detailPrefix: String,
    extra: String = "",
) {
    val detail = buildString {
        append(detailPrefix)
        append(" id=").append(item.id)
        append(" type=").append(item.type.name)
        append(" size=").append(item.sizeBytes)
        if (extra.isNotEmpty()) append(' ').append(extra)
    }
    val entry = AuditEntry(
        id = UUID.randomUUID().toString(),
        timestamp = System.currentTimeMillis(),
        peerDeviceId = item.peerDeviceId,
        scope = item.type.consentScope,
        action = action,
        detail = detail,
        result = AuditTrail.resultOf(action, detail),
        // 保存内容标识：条目标题 + 编号尾号，只露文字标识。
        contentRef = AuditTrail.sanitizeText(
            item.title.ifBlank { item.type.labelZh } +
                L10n.tp(L10n.t(" · 编号尾号"), (item.id.takeLast(6))),
            maxLen = 120,
            stripPath = true,
        ),
        actor = AuditTrail.ACTOR_SELF,
    )
    append(entry)
    // 对方操作痕迹：保存/查看/导出/删除对方内容都上报中继，
    // 内容主人事后在个人授权信息可查（会话结束也查得到）。
    // 保存被拒（未同意保存）同样上报，结果明示失败。
    PeerAuditReporter.report(entry)
}

/** 无具体条目的汇总审计（clear/cleanup 汇总行）。peer 为空表示跨设备操作。 */
internal fun AuditLog.appendVaultSummaryAudit(
    action: AuditAction,
    peerDeviceId: String?,
    type: VaultItemType?,
    detailPrefix: String,
    extra: String,
) {
    val entry = AuditEntry(
        id = UUID.randomUUID().toString(),
        timestamp = System.currentTimeMillis(),
        peerDeviceId = peerDeviceId ?: "",
        // 无 type 时 scope 无确切映射，暂用 LOCATION_SHARE 占位，
        // 以 action=VAULT_* 与 detail 前缀为准。
        scope = type?.consentScope ?: VaultItemType.LOCATION.consentScope,
        action = action,
        detail = "$detailPrefix $extra",
        result = AuditTrail.resultOf(action, detailPrefix),
        contentRef = type?.labelZh ?: L10n.t("保险库全部内容"),
        actor = AuditTrail.ACTOR_SELF,
    )
    append(entry)
    // 汇总行只在明确针对某位对方时上报（跨设备清空不上报，
    // 逐条删除记录已各自上报）。
    if (!peerDeviceId.isNullOrBlank()) PeerAuditReporter.report(entry)
}
