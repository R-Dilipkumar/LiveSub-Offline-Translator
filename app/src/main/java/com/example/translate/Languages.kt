package com.example.translate

import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

data class SupportedLanguage(
    val code: String,
    val displayName: String,
    val isAutoDetect: Boolean = false
)

/** Every language ML Kit can translate, sorted by English name. */
fun allTranslatableLanguages(): List<SupportedLanguage> =
    TranslateLanguage.getAllLanguages()
        .map { code -> SupportedLanguage(code, languageDisplayName(code)) }
        .sortedBy { it.displayName }

/**
 * English name of a language code, as shown in the dropdowns. Also used to match the speech
 * model catalog's language names, so a few names newer Java versions changed are pinned here.
 */
fun languageDisplayName(code: String): String = when (code) {
    TranslateLanguage.CHINESE -> "Chinese"
    TranslateLanguage.BENGALI -> "Bengali"
    TranslateLanguage.HAITIAN_CREOLE -> "Haitian Creole"
    TranslateLanguage.TAGALOG -> "Tagalog (Filipino)"
    else -> Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
}

/** The packs ML Kit needs to translate. Between two languages other than English it goes through English. */
fun packsNeeded(source: String, target: String): Set<String> = when {
    // Same spoken and subtitle language (live captions): shown as heard, nothing to translate
    source == target -> emptySet()
    else -> setOf(source, target, TranslateLanguage.ENGLISH)
}
