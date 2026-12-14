package app.paralino.android.interop.wake

/**
 * 低功耗后台策略（第四阶段 B 组）。完整说明见同目录 WAKE.md。
 *
 * 总原则：平时不醒、醒了短时、处理完回睡。
 * - 无常驻轮询：不设 AlarmManager 周期唤醒、不做 WorkManager 周期拉命令、
 *   不长连中继 WS 等命令。平时只有原有推送通道
 *   （UnifiedPush 分发器 / FCM / direct 版 NotificationSocketService）
 *   + 可选的原有定位 FGS（那是 Paralino 本来就有的，不是为唤醒新加的）。
 * - 无保活黑科技：双进程互拉、无障碍保活、悬浮窗保活、1 像素 Activity、
 *   播放无声音频等一律禁止。被系统/厂商杀后台时靠推送通道唤醒，
 *   唤不醒就等用户下次打开应用时补拉（命令已过期则丢弃并回执 EXPIRED），
 *   不与系统对抗。
 * - 心跳仅在 WS 已连接时：信令 WS 是会话期间才连的（RelaySignalingClient
 *   pingInterval 25s），会话结束即断开；direct 版通知 WS 是原作者既有实现，
 *   沿用其连接策略，本模块不新增连接、不改其心跳。
 * - 唤醒后短时处理：拉命令 → 解密校验 → 弹确认 → 回执，WakeLock 限时持有
 *   （见 WakeNotificationPresenter.WakeLockGuard），确认超时/拒绝/同意后
 *   立即释放一切唤醒资源；同意后进入正常会话流程，会话结束释放 FGS/WS。
 */
object PowerPolicy {

    /** 命令最长有效期：唤醒确认是即时交互，超过 10 分钟的命令中继直接拒绝。 */
    const val MAX_COMMAND_TTL_MS: Long = 10 * 60 * 1000L

    /** 建议的命令有效期（发起方默认）：5 分钟，够推送延迟 + 用户拿起手机。 */
    const val DEFAULT_COMMAND_TTL_MS: Long = 5 * 60 * 1000L

    /** 确认界面等待上限：弹出后 60 秒无人处理视为 TIMED_OUT 并撤通知回睡。 */
    const val CONSENT_TIMEOUT_MS: Long = 60 * 1000L

    /** 单次唤醒 WakeLock 上限：拉取+解密+弹通知绰绰有余，超时系统自动释放。 */
    const val WAKE_LOCK_MAX_MS: Long = 60 * 1000L

    /** 拉取待处理命令的单次网络超时，避免弱网下长时间持锁等网络。 */
    const val FETCH_TIMEOUT_MS: Long = 15 * 1000L

    /** issuedAt 允许的时钟偏差（见 WakeCommand.validate）。 */
    const val CLOCK_SKEW_TOLERANCE_MS: Long = 2 * 60 * 1000L

    /** 已处理 nonce 本地保留时长：覆盖命令最长有效期 + 余量，过期后可清理。 */
    const val PROCESSED_NONCE_RETENTION_MS: Long = 24 * 60 * 60 * 1000L

    /** 已处理 nonce 本地条数上限，防无限增长（超出淘汰最旧）。 */
    const val PROCESSED_NONCE_MAX_ENTRIES: Int = 512

    /** 明确禁止：周期轮询拉命令。恒为 false，接入时不要改成 true。 */
    const val POLLING_ALLOWED: Boolean = false

    /** 明确禁止：任何保活手段（双进程/无障碍/悬浮窗/无声音频等）。恒为 false。 */
    const val KEEP_ALIVE_TRICKS_ALLOWED: Boolean = false

    /**
     * 是否允许为这条命令唤醒弹确认。
     * 过期、已处理（nonce 重放）、结构非法一律不弹——静默丢弃 + 回执，
     * 不打扰用户。同意与否是用户在确认界面的事，本函数只做前置过滤。
     */
    fun shouldPresent(command: WakeCommand, now: Long, alreadyProcessed: Boolean): Boolean {
        if (alreadyProcessed) return false
        if (command.isExpiredAt(now)) return false
        if (command.validate(now).isNotEmpty()) return false
        return true
    }

    /**
     * 确认等待截止时间：取「弹出后 CONSENT_TIMEOUT_MS」与命令过期时间中较早者，
     * 保证不会在命令已过期后还等用户点同意（点了也无效）。
     */
    fun consentDeadline(command: WakeCommand, presentedAt: Long): Long =
        minOf(presentedAt + CONSENT_TIMEOUT_MS, command.expiresAt)

    /**
     * Doze / App Standby 下的预期行为（文档化常量，逻辑在 WAKE.md）：
     * - FCM 高优先级 data 消息可短暂穿透 Doze 唤醒应用（有配额，滥用会被降级，
     *   ParalinoFcmService 已有 deprioritized 检测与日志）；
     * - UnifiedPush 取决于分发器实现（ntfy 等自有长连接的耗电在分发器侧）；
     * - 普通优先级推送与网络访问会被 Doze 延迟到维护窗口，命令可能因此过期，
     *   这是可接受的失败模式：回执 EXPIRED，发起方重新发起即可，
     *   不得为此申请忽略电池优化之外的对抗手段（忽略电池优化也只引导用户
     *   自愿开启，不默认索取，见 WAKE.md 厂商白名单路径）。
     */
    const val DOZE_BEHAVIOR: String =
        "high-priority push may wake briefly; otherwise deferred to maintenance window; " +
            "expired commands are dropped with EXPIRED receipt, never retried by polling"
}
