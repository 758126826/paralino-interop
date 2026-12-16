package app.paralino.android.interop.vault

import app.paralino.android.utils.L10n

import android.content.Context
import app.paralino.android.interop.audit.AuditLog
import app.paralino.android.interop.model.AuditAction
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 文件 + JSON 索引实现。
 *
 * 目录布局（应用私有目录内）：
 * ```
 * filesDir/interop-vault/
 *   index.json          条目索引（VaultItem 列表，kotlinx.serialization）
 *   files/<类型文件夹>/<id>.bin        加密后的内容文件（VaultCrypto 密文）
 *   files/<类型文件夹>/<id>.thumb.bin  加密后的缩略图（可选）
 *   files/screenshot/<id>.fullcipher.bin 完整图密文（第十一阶段，再加密一层）
 *   files/screenshot/<id>.unlocked.bin   解锁后的完整图（替换半屏预览时写入）
 * ```
 * 按类型分文件夹存放（阶段44-3）：screen-record / camera-record / audio /
 * screenshot / album / location / app-usage（见 VaultItemType.folderName），
 * 主文件、缩略图、完整图密文都进所属类型文件夹，一类一个目录互不混放。
 * 阶段44-3 之前的旧条目是扁平 files/<id>.bin：相对路径存在索引里，
 * 读取/删除一律按索引相对路径走，旧条目照常可读可删，不做迁移
 * （迁移要改索引+搬文件，中途崩溃风险大于收益）；新保存一律进类型文件夹。
 * 索引中只存相对路径，禁止绝对路径外泄。
 *
 * 为什么不用 Room：
 * - androidApp 当前无 Room 依赖，为一个私有小索引引入 Room + KSP 编译链不划算；
 * - core-db 是 KMP 共享库，塞安卓私有文件索引会污染跨平台层；
 * - 条目量级小（受 2 GiB 容量与 90 天保留约束，索引通常几百条内），
 *   全量读写 JSON 足够；将来量级上来再迁 Room，接口层不变。
 *
 * 一致性：所有操作经同一把 Mutex 串行化并切到 IO 线程；索引写入走
 * tmp 文件 + fsync + rename 原子替换，崩溃时要么旧索引要么新索引，不会出现半截 JSON。
 * 先写加密文件、再写索引：崩溃最多留下一个无索引的孤儿密文文件（无害，可后续清扫），
 * 不会出现索引指向不存在文件（读取时仍做了存在性检查兜底）。
 * 索引文件损坏（解析失败）时抛 IllegalStateException 并保留原文件供人工恢复，
 * 不静默清空——静默清空等于无声销毁全部保存记录与追溯线索。
 */
class FileVaultRepository(
    private val rootDir: File,
    private val crypto: VaultCrypto,
    private val auditLog: AuditLog,
    private val retention: RetentionPolicy = RetentionPolicy(),
) : VaultRepository {

    /** 正式接入用：根目录固定为 filesDir/interop-vault。 */
    constructor(
        context: Context,
        crypto: VaultCrypto,
        auditLog: AuditLog,
        retention: RetentionPolicy = RetentionPolicy(),
    ) : this(
        rootDir = File(context.filesDir, VAULT_DIR_NAME),
        crypto = crypto,
        auditLog = auditLog,
        retention = retention,
    )

    private val filesDir: File get() = File(rootDir, FILES_DIR_NAME)
    private val indexFile: File get() = File(rootDir, INDEX_FILE_NAME)

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    /** 内存索引缓存，首次操作时从 index.json 懒加载；null 表示尚未加载。 */
    private var cache: MutableList<VaultItem>? = null

    override suspend fun save(item: VaultItem, plainBytes: ByteArray?): VaultItem =
        withContext(Dispatchers.IO) {
            // 门禁第一位：对方未明示同意保存，任何文件/索引都不得落盘。
            if (!item.saveAllowed) {
                runCatching {
                    auditLog.appendVaultAudit(
                        AuditAction.VAULT_SAVED, item, "vault.save.rejected",
                        "reason=save-not-allowed",
                    )
                }
                throw IllegalStateException(
                    L10n.tp(L10n.t("对方暂未同意保存（saveAllowed=false），禁止保存条目 "), (item.id)),
                )
            }
            validateNewItem(item)
            mutex.withLock {
                val items = loadIndexLocked()
                check(items.none { it.id == item.id }) { L10n.tp(L10n.t("条目 id 已存在："), (item.id)) }

                val stored = if (plainBytes != null) {
                    val relativePath = typeFilePath(item.type, "${item.id}.bin")
                    writeEncryptedLocked(relativePath, plainBytes)
                    item.copy(
                        relativePath = relativePath,
                        // 缩略图由 saveThumbnail 单独写入，save 时不接受外部路径，
                        // 防止调用方把任意路径塞进索引。
                        thumbnailRelativePath = null,
                        sizeBytes = plainBytes.size.toLong(),
                        sha256 = sha256Hex(plainBytes),
                        // 完整图托管字段只许 saveWithFullImageCipher 写入，
                        // 普通 save 一律清零，防止伪造 ESCROWED 态。
                        screenshotId = null,
                        fullImageCipherRelativePath = null,
                        screenshotKeyState = ScreenshotKeyState.NONE,
                    )
                } else {
                    // 纯元数据条目：内容在 detailJson，无文件。
                    item.copy(
                        relativePath = null,
                        thumbnailRelativePath = null,
                        sizeBytes = 0L,
                        sha256 = sha256Hex(item.detailJson.toByteArray(Charsets.UTF_8)),
                        screenshotId = null,
                        fullImageCipherRelativePath = null,
                        screenshotKeyState = ScreenshotKeyState.NONE,
                    )
                }
                items.add(stored)
                persistIndexLocked(items)
                auditLog.appendVaultAudit(AuditAction.VAULT_SAVED, stored, "vault.save")
                if (retention.autoCleanup) {
                    runRetentionCleanupLocked(System.currentTimeMillis(), items)
                }
                stored
            }
        }

    override suspend fun saveWithFullImageCipher(
        item: VaultItem,
        plainBytes: ByteArray,
        fullImageCipher: ByteArray?,
        screenshotId: String?,
    ): VaultItem {
        if (fullImageCipher == null) return save(item, plainBytes)
        require(item.type == VaultItemType.SCREENSHOT) {
            L10n.t("完整图密文只适用于截屏条目")
        }
        require(!screenshotId.isNullOrBlank()) {
            L10n.t("保存完整图密文必须带 screenshotId（密钥托管的键）")
        }
        // 门禁与 save 一致：未同意保存，半屏与密文都不落盘。
        if (!item.saveAllowed) {
            runCatching {
                auditLog.appendVaultAudit(
                    AuditAction.VAULT_SAVED, item, "vault.save.rejected",
                    "reason=save-not-allowed",
                )
            }
            throw IllegalStateException(
                L10n.tp(L10n.t("对方暂未同意保存（saveAllowed=false），禁止保存条目 "), (item.id)),
            )
        }
        validateNewItem(item)
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val items = loadIndexLocked()
                check(items.none { it.id == item.id }) { L10n.tp(L10n.t("条目 id 已存在："), (item.id)) }
                val relativePath = typeFilePath(item.type, "${item.id}.bin")
                writeEncryptedLocked(relativePath, plainBytes)
                // 完整图密文存保险库加密区：托管密文外再套本机 VaultCrypto，
                // 拿到文件的人既无托管密钥、也过不了本机加密层。
                val cipherRelativePath = typeFilePath(item.type, "${item.id}.fullcipher.bin")
                writeEncryptedLocked(cipherRelativePath, fullImageCipher)
                val stored = item.copy(
                    relativePath = relativePath,
                    thumbnailRelativePath = null,
                    // 容量口径含完整图密文，避免密文绕过保留策略上限；
                    // sha256 仍为半屏预览明文哈希（主图完整性校验口径不变）。
                    sizeBytes = plainBytes.size.toLong() + fullImageCipher.size.toLong(),
                    sha256 = sha256Hex(plainBytes),
                    screenshotId = screenshotId,
                    fullImageCipherRelativePath = cipherRelativePath,
                    screenshotKeyState = ScreenshotKeyState.ESCROWED,
                )
                items.add(stored)
                persistIndexLocked(items)
                auditLog.appendVaultAudit(
                    AuditAction.VAULT_SAVED, stored, "vault.save",
                    "screenshotKeyState=ESCROWED",
                )
                if (retention.autoCleanup) {
                    runRetentionCleanupLocked(System.currentTimeMillis(), items)
                }
                stored
            }
        }
    }

    override suspend fun readFullImageCipher(id: String): ByteArray? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val item = loadIndexLocked().firstOrNull { it.id == id }
                    ?: return@withLock null
                val relativePath = item.fullImageCipherRelativePath
                    ?: return@withLock null
                val file = resolveInsideVault(relativePath)
                    ?: throw IllegalStateException(L10n.tp(L10n.t("条目路径越界，拒绝读取："), (id)))
                if (!file.isFile) {
                    throw IllegalStateException(L10n.tp(L10n.t("完整图密文文件丢失："), (id)))
                }
                crypto.decrypt(file.readBytes())
            }
        }

    override suspend fun replaceWithUnlockedFullImage(
        id: String,
        fullPlainBytes: ByteArray,
    ): VaultItem? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val items = loadIndexLocked()
            val index = items.indexOfFirst { it.id == id }
            if (index < 0) return@withLock null
            val item = items[index]
            if (item.screenshotKeyState != ScreenshotKeyState.ESCROWED) {
                return@withLock null
            }
            // 先写完整图新文件、再切索引、最后删旧半屏与密文：
            // 中途崩溃最多留孤儿文件，旧条目仍可打开半屏重试。
            val unlockedRelativePath = typeFilePath(item.type, "$id.unlocked.bin")
            writeEncryptedLocked(unlockedRelativePath, fullPlainBytes)
            val updated = item.copy(
                relativePath = unlockedRelativePath,
                sizeBytes = fullPlainBytes.size.toLong(),
                sha256 = sha256Hex(fullPlainBytes),
                fullImageCipherRelativePath = null,
                screenshotKeyState = ScreenshotKeyState.UNLOCKED,
            )
            items[index] = updated
            persistIndexLocked(items)
            listOfNotNull(item.relativePath, item.fullImageCipherRelativePath)
                .filter { it != unlockedRelativePath }
                .forEach { path -> resolveInsideVault(path)?.delete() }
            auditLog.appendVaultAudit(
                AuditAction.VAULT_SAVED, updated, "vault.screenshot.unlock",
            )
            updated
        }
    }

    /**
     * 为已保存条目补写加密缩略图（接口外扩展，UI 生成缩略图后调用）。
     * 缩略图与内容同目录加密存储；条目不存在返回 false。
     * 缩略图不单独审计（保存审计已覆盖），但同样受 saveAllowed 约束——
     * 条目能存在即说明保存时已获同意。
     */
    suspend fun saveThumbnail(id: String, thumbnailPlainBytes: ByteArray): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val items = loadIndexLocked()
                val index = items.indexOfFirst { it.id == id }
                if (index < 0) return@withLock false
                val relativePath = typeFilePath(items[index].type, "$id.thumb.bin")
                writeEncryptedLocked(relativePath, thumbnailPlainBytes)
                items[index] = items[index].copy(thumbnailRelativePath = relativePath)
                persistIndexLocked(items)
                true
            }
        }

    /** 类型文件夹内相对路径：files/<folderName>/<fileName>（阶段44-3 分文件存放）。 */
    private fun typeFilePath(type: VaultItemType, fileName: String): String =
        "$FILES_DIR_NAME/${type.folderName}/$fileName"

    /** 解密读取缩略图明文（列表展示用）。不写查看审计——打开原内容才记 vault.view。 */
    suspend fun readThumbnailDecrypted(id: String): ByteArray? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val item = loadIndexLocked().firstOrNull { it.id == id }
                    ?: return@withLock null
                val relativePath = item.thumbnailRelativePath ?: return@withLock null
                val file = resolveInsideVault(relativePath) ?: return@withLock null
                if (!file.isFile) return@withLock null
                crypto.decrypt(file.readBytes())
            }
        }

    override suspend fun list(
        type: VaultItemType?,
        peerDeviceId: String?,
        query: String,
    ): List<VaultItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val keyword = query.trim()
            loadIndexLocked()
                .filter { type == null || it.type == type }
                .filter { peerDeviceId == null || it.peerDeviceId == peerDeviceId }
                .filter {
                    keyword.isEmpty() ||
                        it.title.contains(keyword, ignoreCase = true) ||
                        it.peerName.contains(keyword, ignoreCase = true) ||
                        it.detailJson.contains(keyword, ignoreCase = true)
                }
                .sortedByDescending { it.createdAt }
        }
    }

    override suspend fun get(id: String): VaultItem? = withContext(Dispatchers.IO) {
        mutex.withLock { loadIndexLocked().firstOrNull { it.id == id } }
    }

    override suspend fun readDecrypted(id: String): ByteArray? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val item = loadIndexLocked().firstOrNull { it.id == id }
                    ?: return@withLock null
                val relativePath = item.relativePath
                    ?: return@withLock null // 纯元数据条目，内容在 detailJson。
                val file = resolveInsideVault(relativePath)
                    ?: throw IllegalStateException(L10n.tp(L10n.t("条目路径越界，拒绝读取："), (id)))
                if (!file.isFile) {
                    throw IllegalStateException(L10n.tp(L10n.t("条目文件丢失："), (id)))
                }
                val plain = crypto.decrypt(file.readBytes())
                if (item.sha256.isNotEmpty() && sha256Hex(plain) != item.sha256) {
                    throw IllegalStateException(L10n.tp(L10n.t("条目完整性校验失败（sha256 不一致）："), (id)))
                }
                auditLog.appendVaultAudit(AuditAction.VAULT_VIEWED, item, "vault.view")
                plain
            }
        }

    override suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val items = loadIndexLocked()
            val item = items.firstOrNull { it.id == id } ?: return@withLock false
            deleteItemFilesLocked(item)
            items.remove(item)
            persistIndexLocked(items)
            auditLog.appendVaultAudit(AuditAction.VAULT_DELETED, item, "vault.delete")
            true
        }
    }

    override suspend fun clear(peerDeviceId: String?, type: VaultItemType?): Int =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val items = loadIndexLocked()
                val targets = items.filter {
                    (peerDeviceId == null || it.peerDeviceId == peerDeviceId) &&
                        (type == null || it.type == type)
                }
                if (targets.isEmpty()) return@withLock 0
                targets.forEach { item ->
                    deleteItemFilesLocked(item)
                    auditLog.appendVaultAudit(
                        AuditAction.VAULT_DELETED, item, "vault.delete", "via=vault.clear",
                    )
                }
                items.removeAll(targets.toSet())
                persistIndexLocked(items)
                auditLog.appendVaultSummaryAudit(
                    AuditAction.VAULT_DELETED, peerDeviceId, type, "vault.clear",
                    "count=${targets.size}",
                )
                targets.size
            }
        }

    override suspend fun totalSizeBytes(): Long = withContext(Dispatchers.IO) {
        mutex.withLock { loadIndexLocked().sumOf { it.sizeBytes } }
    }

    override suspend fun runRetentionCleanup(now: Long): Int =
        withContext(Dispatchers.IO) {
            mutex.withLock { runRetentionCleanupLocked(now, loadIndexLocked()) }
        }

    /**
     * 保留清理核心（调用方须已持锁）：过期优先，其次超容量按最旧删。
     * 删文件+索引+审计；返回删除条数。
     */
    private fun runRetentionCleanupLocked(now: Long, items: MutableList<VaultItem>): Int {
        val toDelete = mutableListOf<VaultItem>()

        if (retention.retentionDays > 0) {
            val cutoff = now - retention.retentionDays.toLong() * MILLIS_PER_DAY
            toDelete += items.filter { it.createdAt < cutoff }
        }

        var remainingBytes = items.filter { it !in toDelete }.sumOf { it.sizeBytes }
        if (remainingBytes > retention.maxTotalBytes) {
            val oldestFirst = items
                .filter { it !in toDelete }
                .sortedBy { it.createdAt }
            for (candidate in oldestFirst) {
                if (remainingBytes <= retention.maxTotalBytes) break
                toDelete += candidate
                remainingBytes -= candidate.sizeBytes
            }
        }

        if (toDelete.isEmpty()) return 0
        toDelete.forEach { item ->
            deleteItemFilesLocked(item)
            auditLog.appendVaultAudit(
                AuditAction.VAULT_DELETED, item, "vault.delete", "via=retention-cleanup",
            )
        }
        items.removeAll(toDelete.toSet())
        persistIndexLocked(items)
        auditLog.appendVaultSummaryAudit(
            AuditAction.VAULT_DELETED, null, null, "vault.clear",
            "via=retention-cleanup count=${toDelete.size}",
        )
        return toDelete.size
    }

    private fun validateNewItem(item: VaultItem) {
        require(item.id.isNotBlank()) { L10n.t("id 不能为空") }
        require(ID_PATTERN.matches(item.id)) {
            L10n.tp(L10n.t("id 只允许字母/数字/./-/_，且不得为 . 或 ..："), (item.id))
        }
        require(item.peerDeviceId.isNotBlank()) { L10n.t("peerDeviceId 不能为空") }
        require(item.grantNonce.isNotBlank()) {
            L10n.t("grantNonce 不能为空：保存必须绑定对方同意的那次授权票据")
        }
    }

    private fun loadIndexLocked(): MutableList<VaultItem> {
        cache?.let { return it }
        val loaded: MutableList<VaultItem> = if (indexFile.isFile) {
            val text = indexFile.readText(Charsets.UTF_8)
            if (text.isBlank()) {
                mutableListOf()
            } else {
                try {
                    json.decodeFromString<VaultIndex>(text).items.toMutableList()
                } catch (e: Exception) {
                    // 不静默清空：保留损坏索引供人工恢复，向上报错。
                    throw IllegalStateException(
                        L10n.tp(L10n.t("vault 索引损坏，已保留原文件待人工恢复："), (indexFile.name)), e,
                    )
                }
            }
        } else {
            mutableListOf()
        }
        cache = loaded
        return loaded
    }

    /** 原子写索引：tmp + fsync + rename，同目录内替换。 */
    private fun persistIndexLocked(items: List<VaultItem>) {
        rootDir.mkdirs()
        val tmpFile = File(rootDir, "$INDEX_FILE_NAME.tmp")
        val text = json.encodeToString(VaultIndex(items = items.toList()))
        FileOutputStream(tmpFile).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmpFile.renameTo(indexFile)) {
            // 极少数文件系统 rename 覆盖失败时兜底：删旧再改名。
            indexFile.delete()
            check(tmpFile.renameTo(indexFile)) { L10n.t("vault 索引写入失败") }
        }
    }

    private fun writeEncryptedLocked(relativePath: String, plainBytes: ByteArray) {
        val file = resolveInsideVault(relativePath)
            ?: throw IllegalStateException(L10n.tp(L10n.t("非法 vault 相对路径："), (relativePath)))
        file.parentFile?.mkdirs()
        val tmpFile = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmpFile).use { out ->
            out.write(crypto.encrypt(plainBytes))
            out.flush()
            out.fd.sync()
        }
        if (!tmpFile.renameTo(file)) {
            file.delete()
            check(tmpFile.renameTo(file)) { L10n.tp(L10n.t("vault 文件写入失败："), (relativePath)) }
        }
    }

    private fun deleteItemFilesLocked(item: VaultItem) {
        listOfNotNull(
            item.relativePath,
            item.thumbnailRelativePath,
            // 删除条目连带删完整图密文（clear/保留清理共用本函数）。
            item.fullImageCipherRelativePath,
        ).forEach { path ->
            // 路径越界的索引项只删索引不删文件，绝不跟随越界路径删 vault 外文件。
            resolveInsideVault(path)?.delete()
        }
    }

    /**
     * 把相对路径解析为 vault 根目录内的文件；绝对路径或含 .. 越界一律返回 null。
     * 索引理论上只由本类写入，此校验防索引被篡改后读/删到 vault 之外。
     */
    private fun resolveInsideVault(relativePath: String): File? {
        if (relativePath.isBlank() || File(relativePath).isAbsolute) return null
        val rootCanonical = rootDir.canonicalFile
        val target = File(rootCanonical, relativePath).canonicalFile
        return if (target.path.startsWith(rootCanonical.path + File.separator)) {
            target
        } else {
            null
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /** index.json 的顶层结构，预留 version 便于将来迁移。 */
    @Serializable
    private data class VaultIndex(
        val version: Int = 1,
        val items: List<VaultItem> = emptyList(),
    )

    companion object {
        const val VAULT_DIR_NAME: String = "interop-vault"
        private const val FILES_DIR_NAME = "files"
        private const val INDEX_FILE_NAME = "index.json"
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

        /** id 同时作文件名：禁路径分隔符，禁纯 . / .. 。 */
        private val ID_PATTERN = Regex("""(?!\.+$)[A-Za-z0-9._-]+""")
    }
}
