package app.paralino.android.interop.legal

import android.content.Context

/**
 * 法律告知同意记录（版本化落盘）。
 *
 * 只在本机 SharedPreferences 保存：同意的告知版本、同意时间戳。
 * 不创建账号、不上传服务器。告知内容实质变更时递增
 * [CURRENT_VERSION]，旧版本同意自动失效，下次打开重新展示
 * 法律告知页、必须重新点同意才能进入（个保法第十四条：
 * 处理目的/方式/种类变更应重新取得同意）。
 */
class LegalConsentStore(context: Context) {

    private val prefs =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 当前版本是否已同意。版本不符视为未同意。 */
    fun hasConsentedCurrentVersion(): Boolean =
        prefs.getInt(KEY_VERSION, 0) >= CURRENT_VERSION

    /** 已同意的版本（0=从未同意），供设置页展示。 */
    fun consentedVersion(): Int = prefs.getInt(KEY_VERSION, 0)

    /** 同意时间戳毫秒（0=从未同意）。 */
    fun consentedAtMillis(): Long = prefs.getLong(KEY_TIME, 0L)

    /** 记录同意当前版本。同步落盘，杀进程不丢。 */
    fun recordConsent() {
        prefs.edit()
            .putInt(KEY_VERSION, CURRENT_VERSION)
            .putLong(KEY_TIME, System.currentTimeMillis())
            .commit()
    }

    companion object {
        /**
         * 法律告知版本。内容实质变更时 +1，强制重新同意。
         * v2：补全用户协议/隐私告知十四节（服务、账号、同意、
         * 用途、禁止行为、收集清单、权限、存储安全、保存责任、
         * 未成年人、权利、免责、变更、联系方式 JL39023）。
         * v3：明确不得在手机主人不知情下安装使用、非本人安装
         * 不能使用，私自未告知主人安装偷偷使用承担法律责任。
         * v4：互惠强制同意——发起申请即视为同意对方查看自己，
         * 对方同意后双方可互相查看全部已授权功能并保存，
         * 申请方手机自动签发互惠授权；双方可逐项关闭或撤销，
         * 关闭后对方不能看，系统弹窗仍保留。
         * v5：明示不想被对方查看某些内容时，可在「设置 →
         * 长期授权管理」或共享设置里的「互通开关」逐项关闭
         * 对应功能，关闭后对方立即不能再看该项、全部关闭即
         * 撤销全部授权，关闭不需对方同意或说明理由；法律
         * 正文同时接语言资源（中文/英文随切换）。
         */
        const val CURRENT_VERSION = 5
        private const val PREFS_NAME = "interop_legal_consent"
        private const val KEY_VERSION = "legal_consent_version"
        private const val KEY_TIME = "legal_consent_time"
    }
}
