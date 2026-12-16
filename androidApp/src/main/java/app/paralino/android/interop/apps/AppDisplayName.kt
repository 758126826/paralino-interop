package app.paralino.android.interop.apps

import app.paralino.android.utils.L10n

/**
 * 应用情况显示名解析：名称为主，包名只作最后回退/小字辅助。
 *
 * 优先级：
 * 1. 常用应用中文映射（QQ/微信/抖音）：保证中文名，不受对方手机
 *    系统语言、包可见性导致 PackageManager label 取不到/为英文影响。
 * 2. PackageManager label（被查看方本机取，见 AppUsageProvider）。
 * 3. 对方回传的 appName（观看方二次解析时用，兼容旧包回传的
 *    包名占位：映射命中时仍显示中文名）。
 * 4. 包名本身（以上全取不到才回退，UI 不再重复显示一遍包名小字）。
 *
 * 纯逻辑无 Android 依赖，可单测（AppDisplayNamesTest）。
 */
object AppDisplayNames {

    private val knownChineseNames: Map<String, String> = mapOf(
        "com.tencent.mobileqq" to "QQ",
        "com.tencent.mm" to L10n.t("微信"),
        "com.ss.android.ugc.aweme" to L10n.t("抖音"),
    )

    fun resolve(
        packageName: String,
        packageManagerLabel: String? = null,
        sentAppName: String? = null,
    ): String {
        val pkg = packageName.trim()
        knownChineseNames[pkg]?.let { return it }
        packageManagerLabel?.trim()
            ?.takeIf { it.isNotEmpty() && it != pkg }
            ?.let { return it }
        sentAppName?.trim()
            ?.takeIf { it.isNotEmpty() && it != pkg }
            ?.let { return it }
        return pkg
    }
}
