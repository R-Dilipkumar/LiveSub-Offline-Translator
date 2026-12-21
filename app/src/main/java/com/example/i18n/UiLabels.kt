package com.example.i18n

import com.example.R
import com.example.asr.AsrModelConfig
import com.example.audio.NoiseReduction
import com.example.overlay.OverlayTheme
import com.example.overlay.SubtitleAlignment
import com.example.translate.SupportedLanguage
import com.example.translate.languageDisplayName

fun SupportedLanguage.uiName(): String = UiLocale.languageName(code, displayName)

fun NoiseReduction.uiLabel(): String = uiText(when (this) {
    NoiseReduction.OFF -> R.string.ui_off
    NoiseReduction.NORMAL -> R.string.ui_normal
    NoiseReduction.STRONG -> R.string.ui_strong
})

fun SubtitleAlignment.uiLabel(): String = uiText(when (this) {
    SubtitleAlignment.AUTO -> R.string.ui_auto
    SubtitleAlignment.LEFT -> R.string.ui_left
    SubtitleAlignment.CENTER -> R.string.ui_center
    SubtitleAlignment.RIGHT -> R.string.ui_right
})

@Suppress("DEPRECATION")
fun OverlayTheme.uiLabel(): String = uiText(when (this) {
    OverlayTheme.CINEMA_DARK -> R.string.ui_cinema_dark
    OverlayTheme.OLED_BLACK -> R.string.ui_oled_black
    OverlayTheme.FROST_CLEAN -> R.string.ui_frost_clean
    OverlayTheme.NEON_CYBER -> R.string.ui_neon_cyber
    OverlayTheme.AMBER_GOLD -> R.string.ui_anime_amber
})

fun AsrModelConfig.uiName(): String = when {
    id.startsWith("moonshine_") -> uiText(R.string.ui_model_moonshine, UiLocale.languageName(languageCode, languages.firstOrNull() ?: languageCode))
    id == "zipformer_multilingual_universal" -> uiText(R.string.ui_model_multilingual)
    id == "parakeet_v3" -> uiText(R.string.ui_model_parakeet)
    id == "gigaam_ru" -> uiText(R.string.ui_model_gigaam)
    languages.size == 1 && name == languages.first() -> UiLocale.languageName(languageCode, name)
    else -> name
}

fun AsrModelConfig.uiDescription(): String {
    val idForDescription = when (id) {
        "zipformer_multilingual_universal" -> R.string.ui_catalog_multi
        "kroko_en", "kroko_es", "kroko_fr", "kroko_de" -> R.string.ui_catalog_kroko
        "xasr_zh_en" -> R.string.ui_catalog_chinese
        "zipformer_ko" -> R.string.ui_catalog_korean
        "vosk_ru" -> R.string.ui_catalog_vosk_ru
        "zipformer_bn" -> R.string.ui_catalog_vosk_bn
        "sensevoice" -> R.string.ui_catalog_sensevoice
        "parakeet_v3" -> R.string.ui_catalog_parakeet
        "gigaam_ru" -> R.string.ui_catalog_gigaam
        "whisper_base" -> R.string.ui_catalog_whisper_base
        "whisper_small" -> R.string.ui_catalog_whisper_small
        else -> null
    }
    return when {
        idForDescription != null -> uiText(idForDescription)
        id.startsWith("moonshine_") -> uiText(
            R.string.ui_catalog_moonshine,
            if (languageCode == "ko") "tiny" else "base",
            UiLocale.languageName(languageCode, languages.firstOrNull() ?: languageCode)
        )
        else -> description
    }
}

fun AsrModelConfig.uiLanguages(): List<String> = languages.map { english ->
    val hint = (languageHints + languageCode).firstOrNull {
        languageDisplayName(it).equals(english, ignoreCase = true)
    } ?: LanguageTags.byEnglishName[english]
    when {
        hint != null -> UiLocale.languageName(hint, english)
        english.startsWith("and ") && english.endsWith(" more") ->
            uiText(R.string.ui_catalog_more, english.removePrefix("and ").removeSuffix(" more"))
        english == "99 languages, incl. Hindi, Tamil, Thai, Indonesian, Turkish" ->
            uiText(R.string.ui_catalog_whisper_languages)
        english.endsWith(" languages") ->
            uiText(R.string.ui_catalog_count, english.removeSuffix(" languages"))
        else -> english
    }
}

private object LanguageTags {
    // Includes every individually named language in the built-in model catalogue.
    val byEnglishName = listOf("ja", "zh", "en", "ru", "ar", "th", "vi", "id", "ko", "yue", "es",
        "fr", "de", "bn", "uk", "it", "pt", "nl", "pl", "sv", "cs", "ro", "el", "bg", "hr", "da", "et",
        "fi", "hu", "lv", "lt", "mt", "sk", "sl").associateBy(::languageDisplayName) + ("Cantonese" to "yue")
}
