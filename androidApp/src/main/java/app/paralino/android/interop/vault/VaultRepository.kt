package app.paralino.android.interop.vault

import app.paralino.android.interop.audit.AuditLog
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

    /** 删除一条（加密文件+缩略图+索引），写 vault.delete 审计。不存在返回 false。 */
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
    append(
        AuditEntry(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            peerDeviceId = item.peerDeviceId,
            scope = item.type.consentScope,
            action = action,
            detail = buildString {
                append(detailPrefix)
                append(" id=").append(item.id)
                append(" type=").append(item.type.name)
                append(" size=").append(item.sizeBytes)
                if (extra.isNotEmpty()) append(' ').append(extra)
            },
        ),
    )
}

/** 无具体条目的汇总审计（clear/cleanup 汇总行）。peer 为空表示跨设备操作。 */
internal fun AuditLog.appendVaultSummaryAudit(
    action: AuditAction,
    peerDeviceId: String?,
    type: VaultItemType?,
    detailPrefix: String,
    extra: String,
) {
    append(
        AuditEntry(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            peerDeviceId = peerDeviceId ?: "",
            // 无 type 时 scope 无确切映射，暂用 LOCATION_SHARE 占位，
            // 以 action=VAULT_* 与 detail 前缀为准。
            scope = type?.consentScope ?: VaultItemType.LOCATION.consentScope,
            action = action,
            detail = "$detailPrefix $extra",
        ),
    )
}
