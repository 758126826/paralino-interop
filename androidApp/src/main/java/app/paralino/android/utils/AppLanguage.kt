package app.paralino.android.utils

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import app.paralino.android.BuildConfig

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
 * 默认值：首次启动（备份里无记录）中文直装版默认简体中文
 * zh-CN、英文商店版（-PstoreEnglish=true）默认 English，
 * 并立即生效；有记录后一律尊重用户选择，两版都可在
 * 法律页/引导页/设置页改选。英文版引导图走 drawable-en
 * 英文图，法律/引导文案走 base 英文 strings_mylove。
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
 * My Love 自有界面（法律/引导/设置顶部卡片/互通关闭说明）文案在
 * androidApp 的 strings_mylove.xml：base 英文 + values-zh 中文 +
 * 其余 24 种已打包语言各一份 values-<语言>（bs/ca/cs/da/de/el/es/
 * fi/fr/hr/hu/it/nb/nl/pl/pt/ro/ru/sk/sl/sr/sv/tr/uk），与 moko
 * 上游翻译同语言集，切换后随资源真切换，不再回退英文。
 * locale 映射口径：上游 pt 译文是巴西葡语（você/tela/usuário），
 * 故 tag 用 pt-BR、资源放 values-pt（pt-BR locale 按语言匹配
 * values-pt，与 zh-CN 匹配 values-zh 同理）；nb 是挪威书面语
 * （不是泛称 no），资源 values-nb；sr 上游是西里尔字母，资源
 * values-sr，标签明示 ћирилица。localeFilters 保留裸语言码
 * （pt/nb/sr/zh…），保证上述 values 目录不被打包过滤。
 */
enum class AppLanguage(val tag: String?, val label: String) {
    ZH_CN(tag = "zh-CN", label = L10n.t("简体中文")),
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
    PT_BR(tag = "pt-BR", label = "Português (Brasil)"),
    RO(tag = "ro", label = "Română"),
    RU(tag = "ru", label = "Русский"),
    SK(tag = "sk", label = "Slovenčina"),
    SL(tag = "sl", label = "Slovenščina"),
    SR(tag = "sr", label = "Српски (ћирилица)"),
    SV(tag = "sv", label = "Svenska"),
    TR(tag = "tr", label = "Türkçe"),
    UK(tag = "uk", label = "Українська"),
    SYSTEM(tag = null, label = L10n.t("跟随系统 / Follow system")),
}

object AppLanguageManager {

    private const val PREFS_NAME = "app_language"
    private const val KEY_LANGUAGE = "language_tag"
    private const val VALUE_SYSTEM = "system"

    /** 首次启动默认语言：英文商店版 English，其余简体中文。 */
    private val defaultLanguage: AppLanguage
        get() = if (BuildConfig.storeEnglishEdition) AppLanguage.EN else AppLanguage.ZH_CN

    /**
     * AppClass.onCreate 早期调用：无记录时默认中文；有记录时
     * 校验 AppCompat/系统实际 locale 与记录是否一致，不一致
     * 时按下列口径修复，避免「选了语言、重建/重启后又变回
     * 原样」（旧版只在无记录时写一次，AppCompat 存储丢失或
     * 未生效后永不补写，是切换看似无效的原因之一）：
     * - AppCompat locale 为空但记录是非系统语言：存储丢失，
     *   按记录重新应用；
     * - Android 12 及以下不一致：系统设置改不了 per-app
     *   语言，只可能是未生效，按记录重新应用；
     * - Android 13+ 不一致且非空：视为用户在系统设置里改的，
     *   尊重系统并把记录同步为系统选择，不覆盖。
     */
    fun applyDefaultIfNeeded(context: Context) {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_LANGUAGE)) {
            set(context, defaultLanguage)
            return
        }
        val saved = savedLanguage(context)
        val applied = appliedLanguage()
        if (applied == saved) return
        // 跟随系统且实际为空 = 已生效，不必每次启动重写。
        if (saved == AppLanguage.SYSTEM && applied == null) return
        if (applied == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            set(context, saved)
        } else {
            // Android 13+ 系统设置改过：同步记录，不覆盖系统。
            prefs.edit()
                .putString(KEY_LANGUAGE, applied.tag ?: VALUE_SYSTEM)
                .commit()
        }
    }

    /**
     * 改选时调用：同步落盘（commit，防重建/杀进程丢选择）+
     * 立即生效。setApplicationLocales 本应触发 Activity 重建，
     * 但个别机型/系统版本下重建不发生、界面停留在旧语言
     * （用户实测「切换无效」）；故选择确有变化且当前在
     * Activity 内时显式 recreate 兜底，资源按新 locale
     * 重新加载。法律勾选/引导页码为 rememberSaveable，
     * 重建不丢。系统已重建时对旧实例再 recreate 无副作用。
     */
    fun set(context: Context, language: AppLanguage) {
        // 以实际生效 locale 判断变化：记录与实际不一致时
        // （旧版未生效），重选同一语言也要重建才看得见效果。
        val applied = appliedLanguage()
        val changed = if (language == AppLanguage.SYSTEM) {
            applied != null
        } else {
            applied != language
        }
        prefs(context).edit()
            .putString(KEY_LANGUAGE, language.tag ?: VALUE_SYSTEM)
            .commit()
        AppCompatDelegate.setApplicationLocales(
            if (language.tag == null) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(language.tag)
            }
        )
        if (changed) {
            context.findActivity()?.recreate()
        }
    }

    /**
     * 当前生效选择（展示用）：以 AppCompat/系统实际 locale
     * 为准；实际为空时回退到落盘记录（旧版此处误报「跟随
     * 系统」，与用户实际选择不符），无记录才默认中文。
     */
    fun current(context: Context): AppLanguage {
        appliedLanguage()?.let { return it }
        return if (prefs(context).contains(KEY_LANGUAGE)) {
            savedLanguage(context)
        } else {
            defaultLanguage
        }
    }

    /** AppCompat/系统实际 locale 对应的选择；空列表返回 null。 */
    private fun appliedLanguage(): AppLanguage? {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return null
        val language = locales[0]?.language ?: return null
        return AppLanguage.entries.firstOrNull {
            it.tag?.substringBefore('-') == language
        }
    }

    /**
     * 落盘记录的选择；记录损坏/未知时回退中文默认。
     * 精确 tag 对不上时按语言码兜底匹配：旧版葡语记录是 "pt"，
     * 现 tag 为 "pt-BR"，不兜底会误判损坏而跳回中文默认；
     * 系统同步写入的地区变体（如 de-DE）同理归到对应语言。
     */
    private fun savedLanguage(context: Context): AppLanguage {
        val tag = prefs(context).getString(KEY_LANGUAGE, null)
        if (tag == VALUE_SYSTEM) return AppLanguage.SYSTEM
        return AppLanguage.entries.firstOrNull { it.tag == tag }
            ?: AppLanguage.entries.firstOrNull {
                it.tag?.substringBefore('-') == tag?.substringBefore('-')
            }
            ?: defaultLanguage
    }

    private fun Context.findActivity(): Activity? {
        var ctx: Context? = this
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
