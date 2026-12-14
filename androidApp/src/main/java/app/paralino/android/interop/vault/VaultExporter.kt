package app.paralino.android.interop.vault

import app.paralino.android.interop.audit.AuditLog
import app.paralino.android.interop.model.AuditAction
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 导出接口：把已保存条目解密写出到 vault 之外（用户选定的文件）。
 *
 * 约束（UI 层与实现共同遵守）：
 * - 导出前 UI 必须二次确认（明示「导出后文件不再受保存库加密与应用锁保护」），
 *   且应用锁开启时须先解锁；本接口不做弹窗，调用方负责。
 * - 目标文件应来自系统文件选择器（SAF CreateDocument）或应用私有缓存目录，
 *   分享走系统分享（FileProvider + ACTION_SEND），不直接写共享存储根目录。
 * - 导出成功后写 vault.export 审计；导出不改变原条目，删除原条目另行操作并审计。
 */
interface VaultExporter {
    /**
     * 解密条目 [id] 并写入 [target]（覆盖已有文件）。
     * 纯元数据条目（定位/应用情况）导出其 detailJson 文本。
     * 条目不存在返回 false；解密/完整性失败抛异常且不写出半成品文件之外的误导产物
     * （先解密校验、后写文件）。
     */
    suspend fun exportDecrypted(id: String, target: File): Boolean
}

/**
 * 基于 VaultRepository 的导出实现：经 readDecrypted 读取（顺带写 vault.view 审计，
 * 与 vault.export 审计并列，事后可区分「看过」与「导出过」）。
 */
class FileVaultExporter(
    private val repository: VaultRepository,
    private val auditLog: AuditLog,
) : VaultExporter {

    override suspend fun exportDecrypted(id: String, target: File): Boolean {
        val item = repository.get(id) ?: return false
        // 先解密（含 sha256 复核）再写文件，校验失败时不产生导出文件。
        val plain = repository.readDecrypted(id)
            ?: item.detailJson.toByteArray(Charsets.UTF_8)
        withContext(Dispatchers.IO) {
            target.parentFile?.mkdirs()
            target.writeBytes(plain)
        }
        auditLog.appendVaultAudit(
            AuditAction.VAULT_EXPORTED, item, "vault.export",
            "bytes=${plain.size}",
        )
        return true
    }
}
