package com.example.ui

import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.ModelManager
import com.example.asr.RecognitionMode
import com.example.i18n.uiLanguages
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.translate.SupportedLanguage
import com.example.translate.languageDisplayName

/** Short name of a latency, as shown in Settings → Preferred latency. */
fun latencyLabel(mode: RecognitionMode): String = when (mode) {
    RecognitionMode.SPEED -> uiText(R.string.ui_instant)
    RecognitionMode.ACCURACY -> uiText(R.string.ui_about_1_second)
}

/**
 * Whether [model] understands the language [code] (two-letter). Null when the catalog does not
 * list all of the model's languages (then it is not flagged).
 */
fun AsrModelConfig.understands(code: String): Boolean? {
    if (languageHints == ModelManager.WHISPER_ANY_LANGUAGE) return code in ModelManager.WHISPER_LANGUAGE_CODES
    if (code in languageHints || languageCode == code) return true
    val name = languageDisplayName(code)
    if (languages.any { it.equals(name, ignoreCase = true) }) return true
    // "and 15 more", "99 languages": the list is not complete
    if (languages.any { it.contains("more") || it.contains("languages") }) return null
    return false
}

/** Whether [model] can be told to listen for one language only (SenseVoice, Whisper). */
fun AsrModelConfig.canLockTo(code: String): Boolean =
    mode == RecognitionMode.ACCURACY &&
        (if (languageHints == ModelManager.WHISPER_ANY_LANGUAGE) code in ModelManager.WHISPER_LANGUAGE_CODES else code in languageHints)

data class LanguageHelp(val text: String, val isWarning: Boolean)

/** One line explaining what the spoken-language choice does with [model]. */
fun languageHelp(source: SupportedLanguage, model: AsrModelConfig): LanguageHelp {
    val name = model.uiName()
    if (source.isAutoDetect) {
        return if (!model.isMultilingual) {
            LanguageHelp(uiText(R.string.ui_only_understands, name, model.uiLanguages().joinToString(uiText(R.string.ui_catalog_and))), isWarning = false)
        } else {
            LanguageHelp(
                uiText(R.string.ui_works_out_the_language_by_itself_if, name),
                isWarning = false
            )
        }
    }
    val language = source.uiName()
    return when {
        model.understands(source.code) == false ->
            LanguageHelp(uiText(R.string.ui_can_t_understand_pick_a_model_in, name, language, language), isWarning = true)
        model.canLockTo(source.code) ->
            LanguageHelp(uiText(R.string.ui_listens_for_only_so_it_won_t, name, language), isWarning = false)
        model.isMultilingual ->
            LanguageHelp(
                uiText(R.string.ui_is_used_for_translation_can_t_be, language, name),
                isWarning = false
            )
        else -> LanguageHelp(uiText(R.string.ui_is_made_for, name, language), isWarning = false)
    }
}
