package app.paralino.android.utils

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/**
 * 应用语言（per-app locale）机制。
 *
 * 实现：AppCompatDelegate.setApplicationLocales（AppCompat 1.8.0）。
 * - Android 13+：写入系统 per-app language，系统设置里也能改；
 * - Android 12 及以下：靠 Manifest 里的 AppLocalesMetadataHolderService
 *   (autoStoreLocales=true) 由 AppCompat 自行持久化并在启动时恢复，
 *   前提是 Activity 为 AppCompatActivity（BaseActivity 已满足）。
 * 另用 SharedPreferences 备份一份用户选择，用于区分「从未设置」
 * 与「明确选择跟随系统」——两者在 AppCompat 里都是空 LocaleList，
 * 不备份就无法做到「首次默认中文、之后尊重跟随系统」。
 *
 * 默认值：首次启动（备份里无记录）默认简体中文 zh-CN 并立即生效；
 * 之后只在用户于设置页改选时才写入，不在每次启动时重申，
 * 避免覆盖用户在系统设置（Android 13+）里改的语言。
 * 升级用户同样视为首次（无记录 → 默认中文一次，可在设置里改回）。
 *
 * moko-resources 选语言方式：Android 上 moko 字符串最终是标准 Android
 * 资源（values / values-xx），stringResource 按当前 Configuration 的
 * locale 取值。因此 per-app locale 切到 zh-CN 后，moko 自动走 zh 资源；
 * 某条字符串在 zh 里缺失时，Android 资源系统回退 base（英文），
 * 不会崩溃、也不会空白。注意：androidApp 的 localeFilters 必须包含
 * "zh"，否则 zh 资源会被打包过滤掉（已加入）。
 */
enum class AppLanguage(val tag: String?, val label: String) {
    ZH_CN(tag = "zh-CN", label = "简体中文"),
    EN(tag = "en", label = "English"),
    BS(tag = "bs", label = "Bosanski"),
    CA(tag = "ca", label = "Català"),
    CS(tag = "cs", label = "Čeština"),
    DA(tag = "da", label = "Dansk"),
    DE(tag = "de", label = "Deutsch"),
    EL(tag = "el", label = "Ελληνικά"),
    ES(tag = "es", label = "Español"),
    FI(tag = "fi", label = "Suomi"),
    FR(tag = "fr", label = "Français"),
    HR(tag = "hr", label = "Hrvatski"),
    HU(tag = "hu", label = "Magyar"),
    IT(tag = "it", label = "Italiano"),
    NB(tag = "nb", label = "Norsk bokmål"),
    NL(tag = "nl", label = "Nederlands"),
    PL(tag = "pl", label = "Polski"),
    PT(tag = "pt", label = "Português"),
    RO(tag = "ro", label = "Română"),
    RU(tag = "ru", label = "Русский"),
    SK(tag = "sk", label = "Slovenčina"),
    SL(tag = "sl", label = "Slovenščina"),
    SR(tag = "sr", label = "Српски"),
    SV(tag = "sv", label = "Svenska"),
    TR(tag = "tr", label = "Türkçe"),
    UK(tag = "uk", label = "Українська"),
    SYSTEM(tag = null, label = "跟随系统"),
}

object AppLanguageManager {

    private const val PREFS_NAME = "app_language"
    private const val KEY_LANGUAGE = "language_tag"
    private const val VALUE_SYSTEM = "system"

    /** AppClass.onCreate 早期调用：无记录时默认中文。 */
    fun applyDefaultIfNeeded(context: Context) {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_LANGUAGE)) {
            set(context, AppLanguage.ZH_CN)
        }
    }

    /** 设置页改选时调用：持久化 + 立即生效（AppCompat 会重建 Activity）。 */
    fun set(context: Context, language: AppLanguage) {
        prefs(context).edit()
            .putString(KEY_LANGUAGE, language.tag ?: VALUE_SYSTEM)
            .apply()
        AppCompatDelegate.setApplicationLocales(
            if (language.tag == null) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(language.tag)
            }
        )
    }

    /**
     * 当前生效选择（设置页展示用）。
     * 以 AppCompat/系统实际 locale 为准（用户可能在系统设置里改过），
     * 备份仅用于区分「未设置」与「跟随系统」。
     */
    fun current(context: Context): AppLanguage {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) {
            return if (prefs(context).contains(KEY_LANGUAGE)) {
                AppLanguage.SYSTEM
            } else {
                AppLanguage.ZH_CN
            }
        }
        val language = locales[0]?.language
        return AppLanguage.entries.firstOrNull {
            it.tag?.substringBefore('-') == language
        } ?: AppLanguage.SYSTEM
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
