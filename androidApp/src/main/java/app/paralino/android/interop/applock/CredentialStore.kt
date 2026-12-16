package app.paralino.android.interop.applock

import app.paralino.android.utils.L10n

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PBKDF2 派生工具（本包内部共用：CredentialStore 存校验哈希，
 * VaultKeyWrapper 用密码派生 KEK 包裹数据密钥）。
 *
 * 算法选型：
 * - 用平台自带的 PBKDF2WithHmacSHA256（API 26+ 提供，minSdk 29 无需守卫），
 *   迭代 [DEFAULT_ITERATIONS] 次。OWASP 对 PBKDF2-HMAC-SHA256 的现行建议
 *   即 600,000 次；中端机上单次派生约数百毫秒，解锁可接受，但必须在
 *   后台线程调用，不能堵主线程。真机若实测过慢，可下调新记录的迭代数
 *   （每条记录自带迭代数字段，旧记录按其存储值校验，不受影响）。
 * - 为何不用 Argon2：Android 平台未内置 Argon2，项目现有依赖里也没有
 *   Argon2 实现；引入 native 库会增加包体积与审计面。为此预留算法字段
 *   （记录中存 algo 标识），将来引入 Argon2id 时可按字段迁移：
 *   旧记录校验成功后用新算法重存即可，无需用户重置密码。
 */
internal object Pbkdf2 {

    /** 当前算法标识，写入每条凭据记录，预留迁移。 */
    const val ALGO_ID: String = "pbkdf2-hmac-sha256"

    /** 新记录的迭代次数（OWASP 现行建议值，见类注释）。 */
    const val DEFAULT_ITERATIONS: Int = 600_000

    /** 派生输出长度：256 位。 */
    const val KEY_LENGTH_BITS: Int = 256

    /** 盐长度：16 字节随机盐，每条记录独立。 */
    const val SALT_LENGTH_BYTES: Int = 16

    private const val FACTORY_ALGORITHM = "PBKDF2WithHmacSHA256"

    /**
     * 用 [password] + [salt] 派生 [KEY_LENGTH_BITS] 位密钥。
     * 不清零入参（所有权归调用方）；返回的 ByteArray 用后须由调用方清零。
     */
    fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_LENGTH_BITS)
        try {
            return SecretKeyFactory.getInstance(FACTORY_ALGORITHM)
                .generateSecret(spec).encoded
                ?: throw IllegalStateException(L10n.t("PBKDF2 派生失败：无编码输出"))
        } finally {
            spec.clearPassword()
        }
    }

    fun newSalt(random: SecureRandom): ByteArray =
        ByteArray(SALT_LENGTH_BYTES).also { random.nextBytes(it) }
}

/**
 * 密码/PIN 与手势图案的校验凭据存储：只存「随机盐 + PBKDF2 慢哈希」，
 * 明文（密码字符、图案轨迹）永不落盘。
 *
 * 存储位置：应用私有 SharedPreferences（MODE_PRIVATE，位于应用沙盒内，
 * 其他应用不可读；不进备份由应用的 allowBackup/备份规则决定，接入时
 * 应把本 prefs 文件排除在云备份与设备迁移之外，见 APPLOCK.md）。
 * 每条记录字段：algo（算法标识，预留迁移）、iterations、salt(Base64)、
 * hash(Base64)。图案先规范化为节点序列字符串再走同一慢哈希（见下）。
 *
 * 图案规范化：3x3 节点编号 0-8（左上到右下逐行），序列须 4-9 个、
 * 不重复。规范化形式为带域分隔前缀的数字字符序列（如节点 0,1,2,5 →
 * "pat:0125"），密码为 "pwd:" + 原文；域分隔防止同一串字符在两种
 * 方式间串用。轨迹的坐标/时间等原始数据一律不保存。
 *
 * 错误限流（在线猜测防护）：连续失败计数与锁定截止时间持久化在同一
 * prefs 中，杀进程/重启应用不能绕过。阶梯：前 4 次失败只提示剩余次数，
 * 第 5 次失败起锁定 30 秒，之后每次失败翻倍（60s、120s、…），上限
 * 15 分钟。锁定期间 verify 直接返回 [AuthResult.LockedOut]，不做哈希
 * 校验（正确输入也拒绝）。验证成功清零计数与锁定。
 * 已知边界：锁定截止用墙钟时间持久化，用户改系统时间可缩短等待——
 * 应用锁的威胁模型是防顺手翻看（见 APPLOCK.md），不防机主本人改时钟；
 * 真要防需引入单调时钟+重启检测，收益与复杂度不成比例，未做。
 *
 * 线程与清零约定：
 * - set/verify 含慢哈希（数百毫秒级），是阻塞调用，必须在后台线程执行。
 * - 入参 CharArray/IntArray 的所有权转移给本类：无论成功失败，返回前
 *   都会清零。UI 若需「两次输入一致」校验，应在交付前完成，或交付副本。
 * - 内部派生出的 ByteArray/CharArray 用后清零；哈希比较用
 *   [MessageDigest.isEqual] 常量时间比较，不用 ==/contentEquals。
 */
class CredentialStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val secureRandom = SecureRandom()

    /** 串行化读写，避免并发 verify 把失败计数写丢。 */
    private val lock = Any()

    // ---------------------------------------------------------------- 设置

    fun hasPassword(): Boolean = synchronized(lock) { prefs.contains(keyHash(KIND_PASSWORD)) }

    fun hasPattern(): Boolean = synchronized(lock) { prefs.contains(keyHash(KIND_PATTERN)) }

    /**
     * 设置/更换密码或 PIN。长度 4-128 个字符（PIN 至少 4 位，建议 6 位以上；
     * 字母密码建议 8 位以上，强度提示由 UI 负责）。
     * 是否允许更换（二次验证）由 AppLockManager 把关，本类只管存储。
     *
     * @throws IllegalArgumentException 长度不合规。
     */
    fun setPassword(password: CharArray) {
        try {
            require(password.size in MIN_PASSWORD_LENGTH..MAX_PASSWORD_LENGTH) {
                L10n.tp(L10n.t("密码长度须为 "), (MIN_PASSWORD_LENGTH), "-", (MAX_PASSWORD_LENGTH), L10n.t(" 个字符"))
            }
            val material = withDomainPrefix(DOMAIN_PASSWORD, password)
            try {
                storeRecord(KIND_PASSWORD, material)
            } finally {
                material.fill('\u0000')
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * 设置/更换手势图案。[nodes] 为 0-8 节点序列，4-9 个且不重复。
     *
     * @throws IllegalArgumentException 节点越界/重复/个数不合规。
     */
    fun setPattern(nodes: IntArray) {
        try {
            val material = normalizePattern(nodes)
            try {
                storeRecord(KIND_PATTERN, material)
            } finally {
                material.fill('\u0000')
            }
        } finally {
            nodes.fill(0)
        }
    }

    /** 删除某一种凭据（关闭该解锁方式时调用；把关在 AppLockManager）。 */
    fun clearPassword() = clearRecord(KIND_PASSWORD)

    fun clearPattern() = clearRecord(KIND_PATTERN)

    // ---------------------------------------------------------------- 验证

    /** 验证密码/PIN。阻塞调用，后台线程执行；入参会被清零。 */
    fun verifyPassword(password: CharArray): AuthResult {
        try {
            val material = withDomainPrefix(DOMAIN_PASSWORD, password)
            try {
                return verifyRecord(KIND_PASSWORD, material)
            } finally {
                material.fill('\u0000')
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /** 验证手势图案。阻塞调用，后台线程执行；入参会被清零。 */
    fun verifyPattern(nodes: IntArray): AuthResult {
        try {
            val material = try {
                normalizePattern(nodes)
            } catch (e: IllegalArgumentException) {
                // 形状不合规（太短/重复）按一次失败计，防止用畸形输入探路；
                // 但若正处于锁定，先回锁定状态。
                return registerFailureOrLockout()
            }
            try {
                return verifyRecord(KIND_PATTERN, material)
            } finally {
                material.fill('\u0000')
            }
        } finally {
            nodes.fill(0)
        }
    }

    /** 当前限流锁定剩余毫秒数；0 表示未锁定。UI 进锁定页时可先查。 */
    fun lockoutRemainingMs(): Long = synchronized(lock) {
        val until = prefs.getLong(KEY_LOCKOUT_UNTIL_MS, 0L)
        (until - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    // ---------------------------------------------------------------- 内部

    private fun storeRecord(kind: String, material: CharArray) {
        val salt = Pbkdf2.newSalt(secureRandom)
        val hash = Pbkdf2.derive(material, salt, Pbkdf2.DEFAULT_ITERATIONS)
        try {
            synchronized(lock) {
                prefs.edit()
                    .putString(keyAlgo(kind), Pbkdf2.ALGO_ID)
                    .putInt(keyIterations(kind), Pbkdf2.DEFAULT_ITERATIONS)
                    .putString(keySalt(kind), Base64.encodeToString(salt, Base64.NO_WRAP))
                    .putString(keyHash(kind), Base64.encodeToString(hash, Base64.NO_WRAP))
                    .apply()
            }
        } finally {
            salt.fill(0)
            hash.fill(0)
        }
    }

    private fun verifyRecord(kind: String, material: CharArray): AuthResult {
        // 先查锁定：锁定期间不做哈希，正确输入也拒绝，避免借校验结果探路。
        lockoutRemainingMs().let { remaining ->
            if (remaining > 0L) return AuthResult.LockedOut(remaining)
        }

        val record = synchronized(lock) {
            val algo = prefs.getString(keyAlgo(kind), null)
            val saltB64 = prefs.getString(keySalt(kind), null)
            val hashB64 = prefs.getString(keyHash(kind), null)
            val iterations = prefs.getInt(keyIterations(kind), 0)
            if (algo == null || saltB64 == null || hashB64 == null || iterations <= 0) {
                null
            } else {
                Record(algo, iterations, saltB64, hashB64)
            }
        } ?: return AuthResult.NotConfigured

        if (record.algo != Pbkdf2.ALGO_ID) {
            // 预留迁移点：将来支持新算法时在此按 algo 分派校验，
            // 校验成功后用新算法重存。当前未知算法一律报错，不放行。
            return AuthResult.Error(L10n.t("凭据算法不受支持，请重置应用锁"))
        }

        val salt: ByteArray
        val expected: ByteArray
        try {
            salt = Base64.decode(record.saltB64, Base64.NO_WRAP)
            expected = Base64.decode(record.hashB64, Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            return AuthResult.Error(L10n.t("凭据数据损坏，请重置应用锁"))
        }

        val actual = Pbkdf2.derive(material, salt, record.iterations)
        val matched = try {
            // 常量时间比较，防逐字节计时侧信道。
            MessageDigest.isEqual(actual, expected)
        } finally {
            actual.fill(0)
            salt.fill(0)
            expected.fill(0)
        }

        return if (matched) {
            resetFailureState()
            AuthResult.Success
        } else {
            registerFailure()
        }
    }

    /** 记一次失败并按阶梯决定返回 Failed 还是 LockedOut。 */
    private fun registerFailure(): AuthResult = synchronized(lock) {
        val failures = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        if (failures < FAILURES_BEFORE_LOCKOUT) {
            prefs.edit().putInt(KEY_FAILED_ATTEMPTS, failures).apply()
            AuthResult.Failed(attemptsLeft = FAILURES_BEFORE_LOCKOUT - failures)
        } else {
            val lockMs = lockoutDurationMs(failures)
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, failures)
                .putLong(KEY_LOCKOUT_UNTIL_MS, System.currentTimeMillis() + lockMs)
                .apply()
            AuthResult.LockedOut(remainingMs = lockMs)
        }
    }

    /** 畸形图案输入：已锁定时回锁定，否则按一次失败计。 */
    private fun registerFailureOrLockout(): AuthResult {
        val remaining = lockoutRemainingMs()
        return if (remaining > 0L) AuthResult.LockedOut(remaining) else registerFailure()
    }

    private fun resetFailureState() {
        synchronized(lock) {
            prefs.edit()
                .remove(KEY_FAILED_ATTEMPTS)
                .remove(KEY_LOCKOUT_UNTIL_MS)
                .apply()
        }
    }

    private fun clearRecord(kind: String) {
        synchronized(lock) {
            prefs.edit()
                .remove(keyAlgo(kind))
                .remove(keyIterations(kind))
                .remove(keySalt(kind))
                .remove(keyHash(kind))
                .apply()
        }
    }

    /**
     * 阶梯锁定时长：第 [FAILURES_BEFORE_LOCKOUT] 次失败锁 30 秒，
     * 之后每次失败翻倍，上限 15 分钟。
     */
    private fun lockoutDurationMs(failures: Int): Long {
        val stepsBeyond = (failures - FAILURES_BEFORE_LOCKOUT).coerceAtLeast(0)
        // 移位前封顶步数，防溢出：30s << 5 = 960s 已超上限。
        val shifted = BASE_LOCKOUT_MS shl stepsBeyond.coerceAtMost(5)
        return shifted.coerceAtMost(MAX_LOCKOUT_MS)
    }

    /** 密码材料加域分隔前缀，返回新数组（调用方清零）。 */
    private fun withDomainPrefix(prefix: String, password: CharArray): CharArray {
        val material = CharArray(prefix.length + password.size)
        prefix.toCharArray(material)
        password.copyInto(material, destinationOffset = prefix.length)
        return material
    }

    /**
     * 图案规范化：校验节点范围/个数/不重复，生成 "pat:" + 数字序列。
     * 只保留节点顺序，轨迹坐标与时序不进入任何存储。
     *
     * @throws IllegalArgumentException 形状不合规。
     */
    private fun normalizePattern(nodes: IntArray): CharArray {
        require(nodes.size in MIN_PATTERN_NODES..MAX_PATTERN_NODES) {
            L10n.tp(L10n.t("图案须连接 "), (MIN_PATTERN_NODES), "-", (MAX_PATTERN_NODES), L10n.t(" 个节点"))
        }
        require(nodes.all { it in 0..8 }) { L10n.t("图案节点编号须为 0-8") }
        require(nodes.toSet().size == nodes.size) { L10n.t("图案节点不可重复") }
        val material = CharArray(DOMAIN_PATTERN.length + nodes.size)
        DOMAIN_PATTERN.toCharArray(material)
        nodes.forEachIndexed { index, node ->
            material[DOMAIN_PATTERN.length + index] = '0' + node
        }
        return material
    }

    private data class Record(
        val algo: String,
        val iterations: Int,
        val saltB64: String,
        val hashB64: String,
    )

    companion object {
        /** 凭据 prefs 文件名（应用私有）。接入时须排除出备份/迁移规则。 */
        const val PREFS_NAME: String = "interop_applock_credentials"

        private const val KIND_PASSWORD = "password"
        private const val KIND_PATTERN = "pattern"

        private const val DOMAIN_PASSWORD = "pwd:"
        private const val DOMAIN_PATTERN = "pat:"

        private const val MIN_PASSWORD_LENGTH = 4
        private const val MAX_PASSWORD_LENGTH = 128
        private const val MIN_PATTERN_NODES = 4
        private const val MAX_PATTERN_NODES = 9

        /** 连续失败达到此数开始阶梯锁定。 */
        private const val FAILURES_BEFORE_LOCKOUT = 5
        private const val BASE_LOCKOUT_MS = 30_000L
        private const val MAX_LOCKOUT_MS = 15 * 60_000L

        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL_MS = "lockout_until_ms"

        private fun keyAlgo(kind: String) = "${kind}_algo"
        private fun keyIterations(kind: String) = "${kind}_iterations"
        private fun keySalt(kind: String) = "${kind}_salt"
        private fun keyHash(kind: String) = "${kind}_hash"
    }
}

/**
 * [AppLockSettings] 的持久化（应用私有 SharedPreferences，与凭据分文件，
 * 便于备份规则分别处理；同样建议排除出云备份/迁移）。
 * 枚举按 name 存储，读到未知值时回退默认值，不崩溃、不放宽为「已关闭」之外的状态：
 * enabled 字段损坏时按开启处理更安全，但 prefs 损坏在实践中只会整文件丢失，
 * 此时 enabled 读为 false——这是「清数据即重置」的预期边界，见 APPLOCK.md。
 */
class AppLockSettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AppLockSettings {
        val defaults = AppLockSettings()
        val methods = prefs.getString(KEY_METHODS, null)
            ?.split(',')
            ?.mapNotNull { name -> UnlockMethod.entries.firstOrNull { it.name == name } }
            ?.toSet()
            ?: defaults.methods
        val autoLock = prefs.getString(KEY_AUTO_LOCK, null)
            ?.let { name -> AutoLockPolicy.entries.firstOrNull { it.name == name } }
            ?: defaults.autoLock
        return AppLockSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, defaults.enabled),
            methods = methods,
            autoLock = autoLock,
            requireAuthForExport = prefs.getBoolean(
                KEY_REQUIRE_EXPORT, defaults.requireAuthForExport,
            ),
            requireAuthForDelete = prefs.getBoolean(
                KEY_REQUIRE_DELETE, defaults.requireAuthForDelete,
            ),
            requireAuthForSettingsChange = prefs.getBoolean(
                KEY_REQUIRE_SETTINGS, defaults.requireAuthForSettingsChange,
            ),
        )
    }

    fun save(settings: AppLockSettings) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
            .putString(KEY_METHODS, settings.methods.joinToString(",") { it.name })
            .putString(KEY_AUTO_LOCK, settings.autoLock.name)
            .putBoolean(KEY_REQUIRE_EXPORT, settings.requireAuthForExport)
            .putBoolean(KEY_REQUIRE_DELETE, settings.requireAuthForDelete)
            .putBoolean(KEY_REQUIRE_SETTINGS, settings.requireAuthForSettingsChange)
            .apply()
    }

    companion object {
        /** 设置 prefs 文件名（应用私有）。 */
        const val PREFS_NAME: String = "interop_applock_settings"

        private const val KEY_ENABLED = "enabled"
        private const val KEY_METHODS = "methods"
        private const val KEY_AUTO_LOCK = "auto_lock"
        private const val KEY_REQUIRE_EXPORT = "require_auth_for_export"
        private const val KEY_REQUIRE_DELETE = "require_auth_for_delete"
        private const val KEY_REQUIRE_SETTINGS = "require_auth_for_settings_change"
    }
}
