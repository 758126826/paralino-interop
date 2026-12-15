package app.paralino.android.interop.audit

import app.paralino.android.interop.model.AuditEntry
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 审计日志：append-only，双方各存一份。
 * 每次请求/授权/拒绝/开始/停止/查看/截屏都必须记一条，
 * 这样任何一方事后都能查到「谁在什么时候看了什么」。
 */
interface AuditLog {
    fun append(entry: AuditEntry)

    /** 按时间倒序返回最近 [limit] 条；[peerDeviceId] 非空时只查与该设备的记录。 */
    fun query(peerDeviceId: String? = null, limit: Int = 200): List<AuditEntry>
}

/** 内存实现：仅用于测试/预览，进程结束即丢失，正式版不要用。 */
class InMemoryAuditLog : AuditLog {
    private val entries = mutableListOf<AuditEntry>()

    @Synchronized
    override fun append(entry: AuditEntry) {
        entries.add(entry)
    }

    @Synchronized
    override fun query(peerDeviceId: String?, limit: Int): List<AuditEntry> =
        entries.asReversed()
            .filter { peerDeviceId == null || it.peerDeviceId == peerDeviceId }
            .take(limit)
}

/**
 * 本地文件实现骨架：JSON Lines 追加写。
 * TODO(接入时)：文件应放在应用私有目录（filesDir/interop-audit.log），
 * 考虑用既有加密存储保护；做日志轮转（例如按月分文件），
 * 但轮转不能变成「悄悄删除」——删除动作本身也应留审计或由用户手动触发。
 */
class FileAuditLog(private val file: File) : AuditLog {

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun append(entry: AuditEntry) {
        file.parentFile?.mkdirs()
        // 统一补齐结果/清洗标识：摄像头/麦克风/应用情况等直写
        // AuditEntry 的入口也保证个人授权信息里结果不为空、
        // 内容标识不带路径与完整号码。
        val enriched = entry.copy(
            result = AuditTrail.sanitizeResult(
                entry.result, entry.action, entry.detail,
            ),
            contentRef = AuditTrail.sanitizeText(
                entry.contentRef, maxLen = 120, stripPath = true,
            ),
            detail = AuditTrail.sanitizeText(entry.detail, maxLen = 300),
        )
        // append-only：只追加，永不覆写已有行。
        file.appendText(json.encodeToString(enriched) + "\n", Charsets.UTF_8)
    }

    @Synchronized
    override fun query(peerDeviceId: String?, limit: Int): List<AuditEntry> {
        if (!file.exists()) return emptyList()
        // 骨架实现为全量读取；记录量大时接入方应改尾部读取或换 Room 表。
        return file.readLines(Charsets.UTF_8)
            .asReversed()
            .mapNotNull { line ->
                runCatching { json.decodeFromString<AuditEntry>(line) }.getOrNull()
            }
            .filter { peerDeviceId == null || it.peerDeviceId == peerDeviceId }
            .take(limit)
    }
}
