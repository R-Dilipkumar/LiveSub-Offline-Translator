package com.example.ui

import com.example.asr.AsrModelConfig
import com.example.asr.OfflineFamily
import com.example.asr.RecognitionMode
import com.example.translate.SupportedLanguage
import com.example.translate.languageDisplayName

/** Short name of a latency, as shown in Settings → Preferred latency. */
fun latencyLabel(mode: RecognitionMode): String = when (mode) {
    RecognitionMode.SPEED -> "Instant"
    RecognitionMode.ACCURACY -> "About 1 second"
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

/** The model to suggest for hearing [code]: an installed one first, then the current latency's. */
fun suggestModelFor(code: String, models: List<AsrModelConfig>, installed: Set<String>, mode: RecognitionMode): AsrModelConfig? =
    models.filter { it.understands(code) && (!it.isRetired || it.id in installed) }
        .minWithOrNull(
            compareBy({ it.id !in installed }, { it.mode != mode }, { SUGGESTION_ORDER.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } })
        )

/** What still has to happen before subtitles can work. The Start button offers the fix instead. */
sealed interface SetupStep {
    /** [model] is chosen but not installed. [isRightChoice]: it hears the language the user picked. */
    data class GetModel(val model: AsrModelConfig, val isRightChoice: Boolean) : SetupStep
    /** The model in use can't hear [language]; [fix] can, and may already be installed. */
    data class ChangeModel(val language: SupportedLanguage, val current: String, val fix: AsrModelConfig, val isInstalled: Boolean) : SetupStep
    /** These translation packs are not downloaded. */
    data class GetPacks(val languages: List<SupportedLanguage>) : SetupStep
}

/** The first thing missing, or null when Start will work. [usesOwnModel]: an imported Vosk model. */
fun nextSetupStep(
    source: SupportedLanguage,
    selected: AsrModelConfig,
    models: List<AsrModelConfig>,
    installed: Set<String>,
    usesOwnModel: Boolean,
    missingPacks: List<SupportedLanguage>
): SetupStep? {
    if (!usesOwnModel) {
        if (!source.isAutoDetect && !selected.understands(source.code)) {
            suggestModelFor(source.code, models, installed, selected.mode)?.let {
                return SetupStep.ChangeModel(source, selected.name, it, it.id in installed)
            }
        }
        if (selected.id !in installed) return SetupStep.GetModel(selected, isRightChoice = !source.isAutoDetect)
    }
    return if (missingPacks.isEmpty()) null else SetupStep.GetPacks(missingPacks)
}

/** One line explaining what the spoken-language choice does with [model]. */
fun languageHelp(source: SupportedLanguage, model: AsrModelConfig, changeWaitsForStart: Boolean = false): String {
    val name = model.name
    val language = source.displayName
    return when {
        changeWaitsForStart -> "Press Stop, then Start, to listen for ${if (source.isAutoDetect) "any language" else language}."
        source.isAutoDetect && !model.isMultilingual -> "Understands ${model.languages.joinToString(" and ")}."
        source.isAutoDetect -> "Works out the language by itself. If it mixes languages up, pick the spoken language."
        !model.understands(source.code) -> "$name can't understand $language."
        model.languageHints.isNotEmpty() -> "Listens for $language only, so it won't take it for another language."
        model.offlineFamily == OfflineFamily.OMNILINGUAL || source.code in model.contextCodes -> "Listens for $language."
        model.isMultilingual -> "Can't be told to expect $language, so mix-ups can still happen."
        else -> "Made for $language."
    }
}

fun formatMb(mb: Long): String =
    if (mb >= 1024) String.format(java.util.Locale.US, "%.1f GB", mb / 1024f) else "$mb MB"

/** "Japanese → English" for a saved line; Auto-Detect lines are stored as "auto (ja)". */
fun languagePairLabel(source: String, target: String): String {
    val heard = if (source.startsWith("auto (")) source.substringAfter('(').substringBefore(')') else source
    return if (heard == target) languageDisplayName(target) else "${languageDisplayName(heard)} → ${languageDisplayName(target)}"
}
