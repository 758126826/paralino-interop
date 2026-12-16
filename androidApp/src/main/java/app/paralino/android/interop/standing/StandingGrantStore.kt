package app.paralino.android.interop.standing

import app.paralino.android.utils.L10n

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 常设授权本地持久化（第四阶段追加 D 组）。
 *
 * 两类写入，权限天差地别，接口上刻意分开：
 * - [putLocalAuthoritative]：主人本机权威写入。仅当 grant.ownerDeviceId ==
 *   本机设备 ID 时接受——常设授权只能由主人本人在本机设置/修改/撤销，
 *   远程命令永远走不到这条路（调用方也只应从本机设置 UI 调用）。
 * - [putVerifiedMirror]：对方/服务器发来的签名副本镜像，仅供本机展示状态
 *   （「对方已授权我哪些功能/到何时」）与版本防回放。调用方必须先用
 *   StandingGrantCrypto 以配对钉住的主人公钥验签通过才可调用；
 *   镜像永远不产生本机自动执行权（自动执行只发生在主人设备上，
 *   由 StandingAuthorizer 读主人本机权威存储判定）。
 *
 * 版本防回放：每个 (owner, grantee) 设备对只保留一份现行记录（含已撤销/
 * 已过期墓碑），新写入的 version 必须严格大于现行 version，且 grantId
 * 必须与现行一致；旧版、等版、换 ID 的写入一律拒绝。这样撤销后把旧的
 * 未撤销版本重放进来也复活不了授权。墓碑不自动删除——删了墓碑就失去了
 * 防回放依据；重新授权走同一 grantId 的新版本（主人本机操作），
 * 或解除配对时由主人手动清理（接入层处理，本接口不提供删除）。
 *
 * 撤销即时生效：[revokeLocal] 同步落盘后才返回，返回后 StandingAuthorizer
 * 的下一次判定必然看到撤销版本；正在进行的会话由会话层一键停止
 * （撤销不自动杀会话的接线要求见 STANDING.md，UI 撤销按钮应同时停会话）。
 */
interface StandingGrantStore {

    /** 按设备对查询现行记录（含已撤销/已过期墓碑）；无记录返回 null。 */
    fun get(ownerDeviceId: String, granteeDeviceId: String): StandingGrant?

    /** 本机作为主人发出的全部授权（设置页列表用），含墓碑，调用方自行过滤展示。 */
    fun listIssuedBy(ownerDeviceId: String): List<StandingGrant>

    /** 本机作为对方收到的全部授权镜像（状态展示用），含墓碑。 */
    fun listGrantedTo(granteeDeviceId: String): List<StandingGrant>

    /**
     * 主人本机权威写入（创建/修改/续期/撤销版本均走此路，须已签名）。
     * 拒绝情形见 [StandingPutResult]；拒绝时存储不变。
     */
    fun putLocalAuthoritative(grant: StandingGrant): StandingPutResult

    /**
     * 写入已验签的镜像副本。调用方负责验签（见类注释），本方法只做
     * 结构校验与版本防回放。镜像写入不得覆盖本机权威记录：
     * grant.ownerDeviceId == 本机时拒绝（本机发出的授权以本机存储为准，
     * 外部回送的副本再新也不能改本机权威状态）。
     */
    fun putVerifiedMirror(grant: StandingGrant): StandingPutResult

    /**
     * 主人本机一键撤销：构造撤销版本 → [signer] 以主人私钥签名 → 落盘。
     * 同步完成才返回撤销后的授权；无现行记录或已撤销返回 null。
     * [signer] 入参为未签名撤销草稿，返回 Base64 签名
     * （实现见 StandingGrantCrypto.signGrant 的适配，接入层注入）。
     * 签名/落盘失败抛异常且存储不变（撤销未生效，UI 必须如实报错，
     * 不得假装已撤销）。
     */
    fun revokeLocal(
        ownerDeviceId: String,
        granteeDeviceId: String,
        now: Long,
        signer: (StandingGrant) -> String,
    ): StandingGrant?

    /** 现行记录是否已到期（无记录/长期/已撤销均返回 false，到期判定只针对未撤销的限期授权）。 */
    fun isExpired(ownerDeviceId: String, granteeDeviceId: String, now: Long): Boolean {
        val grant = get(ownerDeviceId, granteeDeviceId) ?: return false
        return !grant.revoked && grant.isExpiredAt(now)
    }

    /** 主人发出、已到续期提醒时刻且未过期的授权（续期提醒调度用）。 */
    fun listRenewalDue(ownerDeviceId: String, now: Long): List<StandingGrant> =
        listIssuedBy(ownerDeviceId).filter { it.isRenewalReminderDueAt(now) }
}

/** 写入结果。拒绝不是异常：回放/旧版在网络环境下是预期事件，调用方记录后忽略即可。 */
sealed interface StandingPutResult {
    /** 已接受并落盘。 */
    data class Accepted(val grant: StandingGrant) : StandingPutResult

    /** 结构校验未过（[problems] 同 StandingGrant.validate），或签名为空。 */
    data class RejectedInvalid(val problems: List<String>) : StandingPutResult

    /** version 不大于现行版本：旧版/等版回放，拒绝。 */
    data class RejectedStaleVersion(val currentVersion: Long, val attemptedVersion: Long) :
        StandingPutResult

    /** 同一设备对已有记录但 grantId 不同：防换 ID 绕过版本防回放，拒绝。 */
    data class RejectedGrantIdMismatch(val currentGrantId: String) : StandingPutResult

    /** 写入路径与身份不符（非主人走权威写入 / 镜像覆盖本机权威），拒绝。 */
    data class RejectedNotOwner(val reason: String) : StandingPutResult
}

/**
 * 存储逻辑基类：内存索引 + 持久化钩子。子类只负责把全量记录落盘/读回，
 * 版本防回放与身份检查在此统一实现，避免内存/文件两份逻辑漂移。
 *
 * [localDeviceId] 为本机设备 ID，身份检查的依据。
 */
abstract class AbstractStandingGrantStore(
    protected val localDeviceId: String,
) : StandingGrantStore {

    /** key = ownerDeviceId to granteeDeviceId。 */
    private val records = mutableMapOf<Pair<String, String>, StandingGrant>()
    private var loaded = false

    /** 子类实现：读回全部记录。文件不存在返回空列表；损坏抛异常（见 File 实现的 fail-closed 处理）。 */
    protected abstract fun loadAll(): List<StandingGrant>

    /**
     * 子类实现：全量原子落盘。抛异常表示未落盘，调用方回滚内存。
     * [ownerAuthoritative] 为 true 时（主人本机写入）允许隔离损坏的
     * 旧文件后重写；镜像写入不允许（防外部副本抹掉墓碑防回放）。
     */
    protected abstract fun persistAll(
        grants: List<StandingGrant>,
        ownerAuthoritative: Boolean,
    )

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        // 先置位再加载：加载失败时后续读按「无记录」fail-closed，
        // 写则在 persistAll 处抛错，不会把损坏文件悄悄覆盖成空存储
        // （墓碑丢失 = 防回放失效，宁可报错让主人处理）。
        loaded = true
        val all = runCatching { loadAll() }.getOrElse { return }
        for (grant in all) {
            // 同设备对多条（不应发生）：保留 version 最大者，其余视为损坏残留忽略。
            val key = grant.ownerDeviceId to grant.granteeDeviceId
            val existing = records[key]
            if (existing == null || grant.version > existing.version) {
                records[key] = grant
            }
        }
    }

    // 进程级全局锁：仓储/判定侧/界面各建一份 store 实例，旧代码
    // @Synchronized 只锁单实例，并发保存会互相覆盖全量文件、版本
    // 冲突被拒（「未保存成功」根因之一）。所有实例共用 GLOBAL_LOCK；
    // synchronized 可重入，revokeLocal 内调用 get/put 不死锁。
    override fun get(ownerDeviceId: String, granteeDeviceId: String): StandingGrant? =
        synchronized(GLOBAL_LOCK) {
            ensureLoaded()
            records[ownerDeviceId to granteeDeviceId]
        }

    override fun listIssuedBy(ownerDeviceId: String): List<StandingGrant> =
        synchronized(GLOBAL_LOCK) {
            ensureLoaded()
            records.values.filter { it.ownerDeviceId == ownerDeviceId }
        }

    override fun listGrantedTo(granteeDeviceId: String): List<StandingGrant> =
        synchronized(GLOBAL_LOCK) {
            ensureLoaded()
            records.values.filter { it.granteeDeviceId == granteeDeviceId }
        }

    override fun putLocalAuthoritative(grant: StandingGrant): StandingPutResult =
        synchronized(GLOBAL_LOCK) {
            if (grant.ownerDeviceId != localDeviceId) {
                return@synchronized StandingPutResult.RejectedNotOwner(
                    "authoritative write requires owner == local device",
                )
            }
            putInternal(grant, ownerAuthoritative = true)
        }

    override fun putVerifiedMirror(grant: StandingGrant): StandingPutResult =
        synchronized(GLOBAL_LOCK) {
            if (grant.ownerDeviceId == localDeviceId) {
                return@synchronized StandingPutResult.RejectedNotOwner(
                    "mirror must not overwrite local authoritative record",
                )
            }
            if (grant.granteeDeviceId != localDeviceId) {
                return@synchronized StandingPutResult.RejectedNotOwner(
                    "mirror grant is not addressed to local device",
                )
            }
            putInternal(grant, ownerAuthoritative = false)
        }

    override fun revokeLocal(
        ownerDeviceId: String,
        granteeDeviceId: String,
        now: Long,
        signer: (StandingGrant) -> String,
    ): StandingGrant? = synchronized(GLOBAL_LOCK) {
        check(ownerDeviceId == localDeviceId) {
            "only the owner device can revoke its standing grant"
        }
        val current = get(ownerDeviceId, granteeDeviceId)
            ?: return@synchronized null
        if (current.revoked) return@synchronized null
        val draft = current.revokedDraft(now)
        val signed = draft.copy(signatureBase64 = signer(draft))
        when (val result = putLocalAuthoritative(signed)) {
            is StandingPutResult.Accepted -> result.grant
            else -> throw IllegalStateException("revocation write rejected: $result")
        }
    }

    /** 结构校验 → 版本/ID 防回放 → 落盘 → 更新内存。落盘失败抛异常且内存不变。 */
    private fun putInternal(
        grant: StandingGrant,
        ownerAuthoritative: Boolean,
    ): StandingPutResult {
        ensureLoaded()
        // 规范化 scopes 顺序，保证落盘 JSON 稳定（签名 canonical 不受集合顺序影响）。
        val normalized = grant.copy(scopes = grant.scopes.sortedBy { it.ordinal }.toSet())
        val problems = normalized.validate(requireSignature = true)
        if (problems.isNotEmpty()) return StandingPutResult.RejectedInvalid(problems)

        val key = normalized.ownerDeviceId to normalized.granteeDeviceId
        val current = records[key]
        if (current != null) {
            if (current.grantId != normalized.grantId) {
                return StandingPutResult.RejectedGrantIdMismatch(current.grantId)
            }
            if (normalized.version <= current.version) {
                return StandingPutResult.RejectedStaleVersion(
                    currentVersion = current.version,
                    attemptedVersion = normalized.version,
                )
            }
        }

        val next = records.toMutableMap()
        next[key] = normalized
        // 先落盘后换内存：persistAll 抛异常时内存仍是旧状态，
        // 判定层不会看到「以为已撤销/已修改、实际没落盘」的假状态。
        persistAll(next.values.toList(), ownerAuthoritative)
        records.clear()
        records.putAll(next)
        return StandingPutResult.Accepted(normalized)
    }

    companion object {
        /** 进程级全局锁，所有 store 实例共用（见 get 上方说明）。 */
        val GLOBAL_LOCK = Any()
    }
}

/** 内存实现：仅用于测试/预览，进程结束即丢失，正式版不要用。 */
class InMemoryStandingGrantStore(localDeviceId: String) :
    AbstractStandingGrantStore(localDeviceId) {

    override fun loadAll(): List<StandingGrant> = emptyList()

    override fun persistAll(
        grants: List<StandingGrant>,
        ownerAuthoritative: Boolean,
    ) {
        // 无持久化；内存索引由基类维护。
    }
}

/**
 * 本地文件实现骨架：应用私有目录下单个 JSON 文件，全量原子写
 * （tmp + fsync + rename，与 vault/FileVaultRepository 同口径）。
 *
 * 接入时 [file] 应放在应用私有目录，如 File(context.filesDir, "interop-standing-grants.json")，
 * 并排除出备份/迁移规则（授权状态随设备走，恢复到新设备不应自动生效；
 * 新设备须由主人重新设置）。记录量为「配对设备数」量级，全量写无性能问题。
 *
 * 损坏处理（fail-closed）：文件损坏时读按无记录处理（判定层回到弹确认窗，
 * 绝不自动执行）；镜像写入拒绝覆盖保现场，主人本机权威写入把损坏文件
 * 隔离改名（.corrupt-<时间>）留证后重写，主人重新开通即可恢复，不再死锁。
 */
class FileStandingGrantStore(
    localDeviceId: String,
    private val file: File,
) : AbstractStandingGrantStore(localDeviceId) {

    private val json = Json {
        ignoreUnknownKeys = true
        // saveAllowed/revoked 等带默认值字段必须显式输出，避免「缺省」与
        // 「显式 false」在跨版本解析时语义漂移（与 ConsentGrant 口径一致）。
        encodeDefaults = true
    }

    @Serializable
    private data class StandingGrantFile(
        val formatVersion: Int = 1,
        val grants: List<StandingGrant> = emptyList(),
    )

    // public：诊断侧需试读判文件损坏（基类 protected，显式放宽）。
    public override fun loadAll(): List<StandingGrant> {
        if (!file.exists()) return emptyList()
        val text = file.readText(Charsets.UTF_8)
        if (text.isBlank()) return emptyList()
        return json.decodeFromString<StandingGrantFile>(text).grants
    }

    override fun persistAll(
        grants: List<StandingGrant>,
        ownerAuthoritative: Boolean,
    ) {
        // 现有文件损坏：镜像写入拒绝覆盖保现场；主人本机权威写入则
        // 把损坏文件隔离改名留证后重写——旧实现一律拒绝，主人再怎么
        // 点开通都保存不了（「未保存成功」死锁根因）。隔离只发生在
        // 主人本机操作，外部镜像无权抹掉墓碑。
        if (file.exists() && file.length() > 0) {
            runCatching { loadAll() }.getOrElse { error ->
                if (!ownerAuthoritative) {
                    throw IllegalStateException(
                        "standing grant store file corrupted; " +
                            "refusing to overwrite: ${file.name}",
                        error,
                    )
                }
                val quarantine = File(
                    file.parentFile,
                    file.name + ".corrupt-" + System.currentTimeMillis(),
                )
                // rename 失败（个别 OEM 文件系统）时复制留证再删原
                // 文件兜底，不让损坏文件把保存永久堵死。
                check(moveFile(file, quarantine)) {
                    L10n.t("长期授权文件损坏且隔离失败，请重启应用后再试")
                }
            }
        }
        file.parentFile?.mkdirs()
        // 唯一 tmp 名：并发/残留 tmp 不互相踩踏。
        val tmpFile = File(
            file.parentFile,
            file.name + "." + UUID.randomUUID() + ".tmp",
        )
        val text = json.encodeToString(
            StandingGrantFile(grants = grants.sortedBy { it.grantId }),
        )
        FileOutputStream(tmpFile).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!moveFile(tmpFile, file)) {
            tmpFile.delete()
            throw IllegalStateException(
                L10n.t("长期授权文件写入失败（rename/复制均失败），请检查手机存储空间后重试"),
            )
        }
        // fsync 父目录，保证 rename 本身落盘（进程被杀/断电不丢授权）。
        runCatching {
            file.parentFile?.let { dir ->
                RandomAccessFile(dir, "r").use { it.fd.sync() }
            }
        }
    }

    /**
     * 同目录移动：先 rename（原子），失败则复制 + 删源兜底
     * （个别文件系统 rename 不能覆盖已存在目标）。目标已存在时
     * 先删目标再试。成功返回 true。
     */
    private fun moveFile(source: File, target: File): Boolean {
        if (source.renameTo(target)) return true
        if (target.exists()) target.delete()
        if (source.renameTo(target)) return true
        return runCatching {
            source.inputStream().use { input ->
                FileOutputStream(target).use { out ->
                    input.copyTo(out)
                    out.flush()
                    out.fd.sync()
                }
            }
            check(target.length() == source.length()) { "copy size mismatch" }
            source.delete()
            true
        }.getOrDefault(false)
    }
}
