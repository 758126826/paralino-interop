package app.paralino.android.interop.screen

import app.paralino.android.utils.L10n

import app.paralino.android.interop.billing.CaptureQuality
import app.paralino.android.interop.vault.ScreenshotKeyState
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 旧版半屏截屏的完整图密钥托管（第十一阶段，存量兼容）。
 *
 * 阶段45-A 起新截屏完整显示、不再生成半屏预览与完整图密文；
 * 本文件保留给旧保险库半屏条目解锁。旧方案当时生成两份：
 * - 半屏预览图（左马赛克右清晰）明文传观看方，立即显示、可保存；
 * - 完整图密文：敏感屏蔽后的完整图（验证码等永久屏蔽，付费不恢复）
 *   用随机 AES-256-GCM 密钥加密，密文传观看方存保险库；
 * - 解密密钥由被截手机直接托管到 relay 服务器
 *   （POST /screenshot/key/escrow，见 billing/ScreenshotKeyClient），
 *   不经观看方明文——观看方从头到尾拿不到密钥，只能在付费校验通过后
 *   向服务器申请释放（POST /screenshot/key/release）。选被截方直传的
 *   理由：密钥若经观看方转发，观看方可在转发前留存密钥绕过付费，
 *   托管就失去意义；被截方本就持有完整图明文，直传不增加其暴露面。
 *
 * 铁律：
 * - 敏感屏蔽在加密之前完成且永久生效：完整图密文里也没有验证码原文，
 *   付费解锁打开的仍是屏蔽后的完整图。
 * - 旧条目解锁只认受益设备本身（设备令牌与托管受益方一致），
 *   不再要求付费权益（阶段45-A 截屏从付费限制中移除）。
 * - 新截屏（FULL_PAID）直接完整图，不生成密文、不托管。
 * - 密钥用完即清零（调用方 fill(0)），不写日志、不落盘、不进审计 detail。
 */

/**
 * 一次单帧截屏的结果（被截方产出，经端到端加密通道传观看方）。
 *
 * @param previewJpeg 可直接显示的 JPEG：新截屏为完整图，旧条目为半屏预览。
 * @param fullImageCiphertext 完整图密文（IV 前置，见 [ScreenshotFullImageCrypto]）；
 *   仅旧版半屏截屏可能非空。观看方保存时原样
 *   交保险库（保险库再套一层本机加密存加密区），不得尝试本地解密。
 * @param screenshotId 完整图标识（托管/释放密钥的键），与密文同有同无。
 * @param keyState 密钥状态：ESCROWED = 旧半屏图可申请解锁；
 *   NONE = 无完整图密文（新截屏完整直出）。
 * @param quality 本次截屏完整度（见 CaptureQuality）。
 */
class ScreenshotCaptureResult(
    val previewJpeg: ByteArray,
    val fullImageCiphertext: ByteArray? = null,
    val screenshotId: String? = null,
    val keyState: ScreenshotKeyState = ScreenshotKeyState.NONE,
    val quality: CaptureQuality = CaptureQuality.FULL_PAID,
) {
    /** 是否带可解锁的完整图密文（旧半屏条目）。保存入保险库时据此走托管保存路径。 */
    val hasEscrowedFullImage: Boolean
        get() = keyState == ScreenshotKeyState.ESCROWED &&
            fullImageCiphertext != null && !screenshotId.isNullOrBlank()
}

/**
 * 密钥托管器：被截手机把完整图密钥直传 relay 托管。
 * 接入层用 billing/ScreenshotKeyClient 适配（补 accountId），
 * 经 [ScreenShareRuntime.screenshotKeyEscrower] 或 SingleShotCapture 注入。
 * 实现抛异常 = 托管失败，截屏管线丢弃密文只发预览（fail-closed）。
 * [key] 为 32 字节 AES-256 密钥，调用后管线清零，实现不得留存引用。
 */
fun interface ScreenshotKeyEscrower {
    suspend fun escrow(screenshotId: String, requesterDeviceId: String, key: ByteArray)
}

/**
 * 完整图加解密：AES-256-GCM，随机密钥 + 随机 IV。
 *
 * 密文格式：`IV(12 字节) || GCM 密文+认证标签(16 字节)`，与 vault
 * KeystoreVaultCrypto 同口径。AAD 绑定 screenshotId：密文被换到另一条
 * 保险库条目、或密钥与截图不匹配时，GCM 认证失败抛异常，解锁流程
 * fail-closed 保留半屏，绝不返回脏数据。
 *
 * 观看方持有密文无密钥时，保密性靠 AES-256 强度（见 BILLING.md
 * 第十一阶段安全边界）；密钥只在服务器托管与付费释放时出现。
 */
object ScreenshotFullImageCrypto {

    const val KEY_LENGTH_BYTES: Int = 32

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128

    private val secureRandom = SecureRandom()

    /** 加密结果：[ciphertext] 传观看方，[key] 托管服务器后清零。 */
    class EncryptedFullImage(
        val ciphertext: ByteArray,
        val key: ByteArray,
    )

    fun encrypt(screenshotId: String, fullImageJpeg: ByteArray): EncryptedFullImage {
        require(screenshotId.isNotBlank()) { L10n.t("screenshotId 不能为空") }
        val key = ByteArray(KEY_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_LENGTH_BITS, iv),
        )
        cipher.updateAAD(screenshotId.toByteArray(Charsets.UTF_8))
        return EncryptedFullImage(
            ciphertext = iv + cipher.doFinal(fullImageJpeg),
            key = key,
        )
    }

    /**
     * 解密完整图。密钥不对/密文被篡改/screenshotId 不符时抛异常
     * （AEADBadTagException 等），调用方保留半屏、可重试，不崩溃。
     */
    fun decrypt(screenshotId: String, ciphertext: ByteArray, key: ByteArray): ByteArray {
        require(screenshotId.isNotBlank()) { L10n.t("screenshotId 不能为空") }
        require(key.size == KEY_LENGTH_BYTES) { L10n.t("完整图密钥长度不对") }
        require(ciphertext.size > IV_LENGTH_BYTES) { L10n.t("完整图密文过短，文件可能已损坏") }
        val iv = ciphertext.copyOfRange(0, IV_LENGTH_BYTES)
        val encrypted = ciphertext.copyOfRange(IV_LENGTH_BYTES, ciphertext.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_LENGTH_BITS, iv),
        )
        cipher.updateAAD(screenshotId.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(encrypted)
    }
}

/**
 * 第十一阶段关键文案单一来源：同意弹窗、付费墙、保险库详情共用，
 * fork 与 own-app 两处必须逐字一致（验收 grep 以此为准），改文案只改这里。
 */
object ScreenshotEscrowCopy {

    /**
     * 被截方同意保存文案（截屏场景追加句）：完整显示、敏感
     * 屏蔽永久；同意保存才可保存，不同意只能查看。
     */
    val CONSENT_SAVE_SCREENSHOT: String get() =
        L10n.t("截屏特别说明：截屏完整显示；验证码等敏感内容会自动打码，") +
            L10n.t("打码部分不会恢复。如果你同意保存，对方可以把这张截屏") +
            L10n.t("保存在保险库里；暂未同意保存时只能查看、不能保存。")

    /** 旧半屏截图说明（不再作为付费卖点）。 */
    val PAYWALL_SELLING_POINT: String get() =
        L10n.t("之前保存的旧版半屏截图也可完整打开")

    /** 打开已保存旧版半屏截图时的提示。 */
    val LOCKED_HINT: String get() =
        L10n.t("这是旧版半屏截图，左半边已马赛克。点下方解锁完整图即可完整打开，敏感打码部分不会恢复。")

    /** 完整图尚未解锁（待自动解锁/可手动重试）时的提示。 */
    val UNLOCK_PENDING_HINT: String get() =
        L10n.t("完整图已加密保存在本机，解锁后可完整打开。")

    /** 解锁失败保留半屏时的提示（可重试，不崩溃）。 */
    val UNLOCK_FAILED_HINT: String get() =
        L10n.t("完整图解锁没成功，已保留半屏图，可稍后重试。")
}
