package com.example.ui

import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.OfflineFamily
import com.example.asr.RecognitionMode
import com.example.asr.betterModelFor
import com.example.i18n.uiLanguageName
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.translate.MissingPacks
import com.example.translate.SupportedLanguage
import com.example.translate.allTranslatableLanguages

/** Short name of a latency, as shown in Settings → Preferred latency. */
fun latencyLabel(mode: RecognitionMode): String = when (mode) {
    RecognitionMode.SPEED -> uiText(R.string.latency_instant)
    RecognitionMode.ACCURACY -> uiText(R.string.latency_second)
}

/** Whether [this] model hears the language [code] (two-letter) well enough to offer it. */
fun AsrModelConfig.understands(code: String): Boolean = code in spokenCodes

/** Languages at least one offered speech model hears: the only ones offered as spoken language. */
fun speakableCodes(models: List<AsrModelConfig>): Set<String> =
    models.filterNot { it.isRetired }.flatMap { it.spokenCodes }.toSet()

// Best first, from the measured accuracy per language and the download size
private val SUGGESTION_ORDER = listOf(
    "sensevoice", "gigaam_ru", "xasr_zh_en", "kroko_en", "kroko_es", "kroko_fr", "kroko_de", "zipformer_bn", "vosk_ru",
    "moonshine_es", "moonshine_uk", "moonshine_vi", "zipformer_multilingual_universal", "parakeet_v3", "omnilingual",
    "moonshine_en", "moonshine_ko", "moonshine_ar", "whisper_base", "whisper_small"
)

/** Every offered model that hears [code], best first. */
fun modelsHearing(code: String, models: List<AsrModelConfig>): List<AsrModelConfig> =
    models.filter { it.understands(code) && !it.isRetired }.sortedBy { SUGGESTION_ORDER.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }

/** The model to suggest for hearing [code]: an installed one first, then the current latency's. */
fun suggestModelFor(code: String, models: List<AsrModelConfig>, installed: Set<String>, mode: RecognitionMode): AsrModelConfig? =
    models.filter { it.understands(code) && (!it.isRetired || it.id in installed) }
        .minWithOrNull(
            compareBy({ it.id !in installed }, { it.mode != mode }, { SUGGESTION_ORDER.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } })
        )
        ?.let { if (it.id in installed) it else betterModelFor(code, it, models, installed) ?: it }

/**
 * The model to mark as best for [code] at latency [mode], or null if none there hears it. The one
 * the user already has ([inUse]) stays the best unless another is clearly better.
 */
fun bestModelFor(code: String, inUse: AsrModelConfig?, models: List<AsrModelConfig>, mode: RecognitionMode): AsrModelConfig? {
    val start = inUse?.takeIf { it.mode == mode && !it.isRetired && it.understands(code) }
        ?: suggestModelFor(code, models, emptySet(), mode)?.takeIf { it.mode == mode }
        ?: return null
    return betterModelFor(code, start, models, emptySet()) ?: start
}

/** What still has to happen before subtitles can work. The Start button offers the fix instead. */
sealed interface SetupStep {
    /** [model] is chosen but not installed. [isRightChoice]: it hears the language the user picked. */
    data class GetModel(val model: AsrModelConfig, val isRightChoice: Boolean) : SetupStep
    /** The model in use can't hear [language]; [fix] can, and may already be installed. */
    data class ChangeModel(val language: SupportedLanguage, val current: String, val fix: AsrModelConfig, val isInstalled: Boolean) : SetupStep
    /** What the translation needs is not downloaded. */
    data class GetPacks(val missing: MissingPacks) : SetupStep
}

/**
 * The first thing missing, or null when Start will work. [models] are the ones to suggest. [ownModel] is the name of the imported
 * Vosk model in use, if any; its language is known only when its name says so.
 */
fun nextSetupStep(
    source: SupportedLanguage,
    selected: AsrModelConfig,
    models: List<AsrModelConfig>,
    installed: Set<String>,
    ownModel: String?,
    missingPacks: MissingPacks?
): SetupStep? {
    if (ownModel != null) {
        val hears = voskLanguageOf(ownModel)
        if (hears != null && !source.isAutoDetect && source.code != hears.code) {
            suggestModelFor(source.code, models, installed, selected.mode)?.let {
                return SetupStep.ChangeModel(source, ownModel, it, it.id in installed)
            }
        }
    } else {
        if (!source.isAutoDetect && !selected.understands(source.code)) {
            suggestModelFor(source.code, models, installed, selected.mode)?.let {
                return SetupStep.ChangeModel(source, selected.name, it, it.id in installed)
            }
        }
        if (selected.id !in installed) return SetupStep.GetModel(selected, isRightChoice = !source.isAutoDetect && selected in models)
    }
    return missingPacks?.let { SetupStep.GetPacks(it) }
}

/** One line explaining what the spoken-language choice does with [model]. */
fun languageHelp(source: SupportedLanguage, model: AsrModelConfig, changeWaitsForStart: Boolean = false): String {
    val name = model.name
    val language = source.uiName
    return when {
        changeWaitsForStart && source.isAutoDetect -> uiText(R.string.help_restart_any)
        changeWaitsForStart -> uiText(R.string.help_restart, language)
        source.isAutoDetect && !model.isMultilingual -> uiText(R.string.help_understands, model.languages.joinToString(uiText(R.string.list_and)))
        source.isAutoDetect -> uiText(R.string.help_auto)
        !model.understands(source.code) -> uiText(R.string.help_wrong, name, language)
        model.languageHints.isNotEmpty() -> uiText(R.string.help_only, language)
        model.offlineFamily == OfflineFamily.OMNILINGUAL || source.code in model.contextCodes -> uiText(R.string.help_listens, language)
        model.isMultilingual -> uiText(R.string.help_cannot_lock, language)
        else -> uiText(R.string.help_made_for, language)
    }
}

private val VOSK_NAME = Regex("vosk-model-(?:small-|big-)?([a-z]{2})(?:-.*)?")

/**
 * The language of an imported Vosk model, from its official name ("vosk-model-small-nl-0.22"), or
 * null when the name doesn't say or the language can't be translated.
 */
fun voskLanguageOf(modelName: String): SupportedLanguage? {
    val code = when (val inName = VOSK_NAME.matchEntire(modelName.lowercase())?.groupValues?.get(1)) {
        "cn" -> "zh"
        "ua" -> "uk"
        "vn" -> "vi"
        else -> inName
    }
    return allTranslatableLanguages().firstOrNull { it.code == code }
}

fun formatMb(mb: Long): String =
    if (mb >= 1024) uiText(R.string.size_gb, String.format(java.util.Locale.US, "%.1f", mb / 1024f)) else uiText(R.string.size_mb, mb)

fun formatSize(bytes: Long): String = formatMb(bytes / (1024L * 1024L))

/** "Japanese → English" for a saved line; Auto-Detect lines are stored as "auto (ja)". */
fun languagePairLabel(source: String, target: String): String {
    val heard = if (source.startsWith("auto (")) source.substringAfter('(').substringBefore(')') else source
    return if (heard == target) uiLanguageName(target) else "${uiLanguageName(heard)} → ${uiLanguageName(target)}"
}
