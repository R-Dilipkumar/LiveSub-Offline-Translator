package com.example.translate

import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

data class SupportedLanguage(
    val code: String,
    val displayName: String,
    val isAutoDetect: Boolean = false
)

// Not in ML Kit. Khmer and Burmese are VoxNexus's, the others Firefox's
private val LANGUAGES_BEYOND_ML_KIT = setOf("eu", "ug", "sr", "bs", "ml", TRADITIONAL_CHINESE, "az", "km", "my")

const val TRADITIONAL_CHINESE = "zh-Hant"

/** Every language that VoxNexus, Firefox or Google can translate, sorted by English name. */
fun allTranslatableLanguages(): List<SupportedLanguage> =
    (TranslateLanguage.getAllLanguages() + LANGUAGES_BEYOND_ML_KIT)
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
    TRADITIONAL_CHINESE -> "Chinese (Traditional)"
    "ug" -> "Uyghur"
    else -> Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
}

/** The app's code for a language tag, or null for a language nothing here translates. Google writes Filipino "fil" or "tl". */
fun translatableCode(tag: String): String? {
    val code = tag.substringBefore('-')
    return if (code == "fil") TranslateLanguage.TAGALOG else TranslateLanguage.fromLanguageTag(code) ?: code.takeIf { it in LANGUAGES_BEYOND_ML_KIT }
}

/** The packs ML Kit needs to translate. Between two languages other than English it goes through English. */
fun packsNeeded(source: String, target: String): Set<String> = when {
    // Same spoken and subtitle language (live captions): shown as heard, nothing to translate
    source == target -> emptySet()
    else -> setOf(source, target, TranslateLanguage.ENGLISH)
}
