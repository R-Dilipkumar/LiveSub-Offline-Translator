package com.example.ui

import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.RecognitionMode
import com.example.asr.betterModelFor
import com.example.i18n.uiText
import com.example.translate.SupportedLanguage

private const val OTHERS_NAMED = 2

/** Which speech model a spoken language uses, needs or would do better with, and which others hear it too. */
fun speechModelsNote(
    language: SupportedLanguage, model: AsrModelConfig, voskName: String?,
    suggestible: List<AsrModelConfig>, installed: Set<String>, latency: RecognitionMode
): String? {
    if (language.isAutoDetect) return null
    val voskLanguage = voskName?.let(::voskLanguageOf)
    if (voskName != null && (voskLanguage == null || voskLanguage.code == language.code)) return null
    val isHeard = voskName == null && model.understands(language.code)
    val main = (if (isHeard) betterModelFor(language.code, model, suggestible, installed) ?: model else suggestModelFor(language.code, suggestible, installed, latency)) ?: return null
    val note = when {
        main == model -> uiText(R.string.language_uses_model, main.name)
        isHeard -> uiText(R.string.language_better_model, main.name)
        main.id in installed -> uiText(R.string.language_uses_model, main.name)
        else -> uiText(R.string.language_needs_model, main.name)
    }
    val others = modelsHearing(language.code, suggestible).filter { it != main }.map { it.name }
    return if (others.isEmpty()) note else uiText(R.string.language_also, note, shortened(others))
}

private fun shortened(names: List<String>): String {
    val named = names.take(OTHERS_NAMED).joinToString()
    return if (names.size > OTHERS_NAMED) uiText(R.string.language_more, named, names.size - OTHERS_NAMED) else named
}

/** The translators that have both languages; null when nothing has to be translated. */
fun translatorsNote(viewModel: AudioTranslatorViewModel, spoken: String?, target: String): String? =
    viewModel.translators.inOrder(spoken, target).takeIf { it.isNotEmpty() }
        ?.let { able -> uiText(R.string.language_translators, able.joinToString { it.label }) }
