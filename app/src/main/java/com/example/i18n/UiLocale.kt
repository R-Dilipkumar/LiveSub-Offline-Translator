package com.example.i18n

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import com.example.R
import com.example.translate.SupportedLanguage
import com.example.translate.languageDisplayName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.Collator
import java.util.Locale

class LiveSubApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        UiLocale.initialize(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLocale.refresh()
    }
}

/** App chrome only. Source and target subtitle languages are configured separately. */
enum class UiLanguage(val tag: String) {
    SYSTEM(""), ENGLISH("en"), RUSSIAN("ru");

    companion object {
        fun fromTag(tag: String?): UiLanguage =
            entries.firstOrNull { it.tag == tag?.substringBefore('-') } ?: SYSTEM
    }
}

object UiLocale {
    private const val PREFS = "interface_preferences"
    private const val KEY = "language"
    private lateinit var app: Application
    @Volatile private var selected = UiLanguage.SYSTEM
    @Volatile private var cachedResources: ResourceOverride? = null

    private data class ResourceOverride(
        val locale: Locale,
        val configuration: Configuration,
        val resources: Resources
    )
    private val _revision = MutableStateFlow(0)
    val revision = _revision.asStateFlow()

    internal fun initialize(application: Application) {
        app = application
        selected = get(application)
        cachedResources = null
    }

    fun get(context: Context): UiLanguage = if (Build.VERSION.SDK_INT >= 33) {
        UiLanguage.fromTag(context.getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.toLanguageTag())
    } else {
        UiLanguage.fromTag(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
    }

    fun set(context: Context, language: UiLanguage) {
        if (get(context) == language) return
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                LocaleList.forLanguageTags(language.tag)
        } else {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.tag).apply()
        }
        refresh()
    }

    internal fun refresh() {
        selected = get(app)
        cachedResources = null
        _revision.value += 1
    }

    fun locale(context: Context): Locale {
        val choice = selected
        return if (choice == UiLanguage.SYSTEM) (context.resources.configuration.locales[0] ?: Locale.getDefault())
            else Locale.forLanguageTag(choice.tag)
    }

    private fun resources(context: Context): Resources {
        val base = context.resources
        val language = selected
        if (language == UiLanguage.SYSTEM) return base
        val preferred = Locale.forLanguageTag(language.tag)
        if (base.configuration.locales[0] == preferred) return base
        val configuration = Configuration(base.configuration)
        cachedResources?.let { cached ->
            if (cached.locale == preferred && cached.configuration == configuration) return cached.resources
        }
        val localized = Configuration(configuration).apply { setLocale(preferred) }
        return context.createConfigurationContext(localized).resources.also {
            cachedResources = ResourceOverride(preferred, configuration, it)
        }
    }

    fun text(@StringRes id: Int, vararg args: Any?): String =
        if (args.isEmpty()) resources(app).getString(id) else resources(app).getString(id, *args)

    /** Sorts names the way the app's language does. */
    fun collator(): Collator = Collator.getInstance(locale(app))

    fun languageName(code: String, english: String): String {
        if (code == "auto") return text(R.string.auto_detect)
        val locale = locale(app)
        if (locale.language != "ru") return english
        val language = Locale.forLanguageTag(code)
        val name = if (language.script.isEmpty()) language.getDisplayLanguage(locale) else language.getDisplayName(locale)
        return name.ifBlank { english }
            .replaceFirstChar { it.titlecase(locale) }
    }
}

fun uiText(@StringRes id: Int, vararg args: Any?): String = UiLocale.text(id, *args)

/** Name of a language in the app's own language. */
fun uiLanguageName(code: String): String = UiLocale.languageName(code, languageDisplayName(code))

val SupportedLanguage.uiName: String get() = UiLocale.languageName(code, displayName)
