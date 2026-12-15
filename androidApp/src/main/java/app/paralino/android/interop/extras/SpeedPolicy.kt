package app.paralino.android.interop.extras

/**
 * 第二十七阶段 F：回传提速的统一参数（单一事实源，勿在各处散写魔法数）。
 *
 * 原则：
 * - WebSocket 长连接优先：登录后常驻一条本机 presence 长连接，
 *   申请命令由 relay 直推完整命令到对方在线连接（任务 E），
 *   不等轮询、不再多一次拉命令往返；HTTP 轮询只做兜底，
 *   有未决请求/会话时 1 秒，空闲且长连接在时 4 秒省电，
 *   长连接断开时空闲缩到 2 秒补漏（仍在 relay 限速内：
 *   拉命令限速 120 次/分钟/IP，双机同网空闲合计约 60 次/分钟）。
 *   PowerPolicy 仍禁后台常驻轮询，此处只管前台管理器。
 * - 断线重连指数退避 + 抖动，避免两台手机同节奏打 relay。
 * - 截屏长边 ≤1280、JPEG 75：文字仍可读，体积约为原图 1/4~1/6。
 * - 相册先索引、再缩略图（256px/q65），大图（长边 ≤1600/q80）点开才发。
 * - 超时快速失败并给中文原因，不无限转圈。
 */
object SpeedPolicy {
    /** 有未决请求或进行中会话时的兜底轮询间隔（任务 E：1.5s→1s）。 */
    const val POLL_ACTIVE_MS = 1_000L

    /** 空闲且 presence 长连接在时的兜底轮询间隔（只防漏）。 */
    const val POLL_IDLE_MS = 4_000L

    /** 空闲但长连接断开时的兜底轮询间隔（前台短间隔补漏）。 */
    const val POLL_IDLE_NO_WS_MS = 2_000L

    /**
     * 对方身份公钥缓存有效期。只缓存查到的正结果，过期重查；
     * 60 秒内对方被移出群组/删好友，relay 发起门禁仍会拒绝
     * 新命令，本机验签缓存最多多认 60 秒，不作授权依据。
     */
    const val IDENTITY_CACHE_TTL_MS = 60_000L

    /** 等 WS 套接字真正打开的最长等待；超时快速失败提示检查网络。 */
    const val WS_OPEN_WAIT_MS = 4_000L

    /** WS 心跳：25s→20s，NAT 映射更不易过期，流量可忽略。 */
    const val WS_PING_SECONDS = 20L

    /** HTTP 连接/读写超时（快速失败）：连接 8s、读 12s、写 8s。 */
    const val HTTP_CONNECT_SECONDS = 8L
    const val HTTP_READ_SECONDS = 12L
    const val HTTP_WRITE_SECONDS = 8L

    /** 二进制分片明文字节数。Base64 膨胀 4/3 + 加密信封后约 165KB，
     *  仍在 relay WS_MAX_MESSAGE 256KB 内；比旧 90KB 少约 1/4 条消息。 */
    const val CHUNK_BYTES = 120_000

    /** 截屏回传：长边上限与 JPEG 质量（清晰/体积平衡点）。 */
    const val SCREENSHOT_MAX_LONG_SIDE = 1280
    const val SCREENSHOT_JPEG_QUALITY = 75

    /** 相册缩略图：边长与质量（先行小图）。 */
    const val ALBUM_THUMB_SIDE = 256
    const val ALBUM_THUMB_QUALITY = 65

    /** 相册大图（点开按需）：长边上限与质量。 */
    const val ALBUM_FULL_MAX_LONG_SIDE = 1600
    const val ALBUM_FULL_QUALITY = 80

    /** ready 重发间隔（对方同意后催回传）：3s→1.5s，次数不变。 */
    const val READY_RETRY_MS = 1_500L

    /** 对方已同意但 grant 信令未到的看门狗：25s→15s 快速失败可重发。 */
    const val GRANT_WATCHDOG_MS = 15_000L

    /** 截屏等 ack 超时：30s→20s。 */
    const val SCREENSHOT_ACK_TIMEOUT_MS = 20_000L

    /**
     * 重连退避：第 [attempt] 次（从 0 起）等待毫秒。
     * 任务 E 首重试 0.8s→0.3s（隧道抖动多为瞬时，弹窗等不起），
     * 之后 0.8s→1.6s→3.2s→6.4s→12s 封顶，[jitterMs] 0..400 抖动。
     */
    fun reconnectDelayMs(attempt: Int, jitterMs: Long = 0L): Long {
        val base = when {
            attempt <= 0 -> 300L
            attempt == 1 -> 800L
            attempt == 2 -> 1_600L
            attempt == 3 -> 3_200L
            attempt == 4 -> 6_400L
            else -> 12_000L
        }
        return base + jitterMs.coerceIn(0L, 400L)
    }

    /** 把底层异常翻译成用户能懂的中文快速失败提示（不露英文堆栈）。 */
    fun friendlyError(error: Throwable?, fallback: String): String {
        val message = error?.message.orEmpty()
        return when {
            message.contains("Unable to resolve host", ignoreCase = true) ||
                message.contains("No address associated", ignoreCase = true) ->
                "连不上服务器（域名解析失败），请检查网络后重试"
            message.contains("timed out", ignoreCase = true) ||
                message.contains("timeout", ignoreCase = true) ->
                "连接超时，请检查网络后重试"
            message.contains("Connection refused", ignoreCase = true) ->
                "服务器拒绝连接，请稍后再试"
            message.contains("peer not in room", ignoreCase = true) ->
                "对方暂时不在线，消息未送达，正在等待对方上线"
            message.isNotBlank() && message.any { it.code in 0x4E00..0x9FFF } ->
                message
            else -> fallback
        }
    }
}
