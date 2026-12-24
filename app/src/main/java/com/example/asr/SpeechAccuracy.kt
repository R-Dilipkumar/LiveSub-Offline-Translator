package com.example.asr

/**
 * Letters written wrong (%) by each model, for languages more than one model hears. Measured on a
 * PC on 2026-12-24: 10 FLEURS recordings per language, cut into pieces like the app does. Clear
 * read-aloud speech, so only the difference between models of one language means something.
 */
private val MISTAKES: Map<String, Map<String, Double>> = mapOf(
    "ar" to mapOf("zipformer_multilingual_universal" to 4.0, "omnilingual" to 5.4, "moonshine_ar" to 17.7),
    "bg" to mapOf("parakeet_v3" to 5.8, "omnilingual" to 6.8),
    "bn" to mapOf("zipformer_bn" to 4.5, "omnilingual" to 13.1),
    "ca" to mapOf("omnilingual" to 11.1, "whisper_small" to 18.6),
    "cs" to mapOf("parakeet_v3" to 7.3, "omnilingual" to 8.9),
    "da" to mapOf("parakeet_v3" to 11.9, "omnilingual" to 13.7),
    "de" to mapOf("parakeet_v3" to 2.1, "kroko_de" to 3.8, "omnilingual" to 6.0, "whisper_small" to 6.9, "whisper_base" to 15.8),
    "el" to mapOf("omnilingual" to 14.2, "parakeet_v3" to 14.4),
    "en" to mapOf("xasr_zh_en" to 3.5, "sensevoice" to 5.0, "whisper_small" to 5.3, "kroko_en" to 5.6, "moonshine_en" to 6.1, "parakeet_v3" to 6.1, "omnilingual" to 6.5, "whisper_base" to 8.4, "zipformer_multilingual_universal" to 10.5),
    "es" to mapOf("kroko_es" to 1.4, "moonshine_es" to 2.1, "omnilingual" to 2.3, "parakeet_v3" to 4.4, "whisper_small" to 5.2, "whisper_base" to 6.8),
    "et" to mapOf("parakeet_v3" to 4.9, "omnilingual" to 6.5),
    "fi" to mapOf("parakeet_v3" to 4.7, "omnilingual" to 4.8, "whisper_small" to 16.5, "whisper_base" to 26.9),
    "fr" to mapOf("kroko_fr" to 5.9, "parakeet_v3" to 6.6, "omnilingual" to 9.2, "whisper_small" to 11.2, "whisper_base" to 18.9),
    "hr" to mapOf("parakeet_v3" to 9.4, "omnilingual" to 14.9),
    "hu" to mapOf("parakeet_v3" to 8.4, "omnilingual" to 9.0),
    "id" to mapOf("omnilingual" to 8.6, "zipformer_multilingual_universal" to 10.2, "whisper_small" to 12.2, "whisper_base" to 17.0),
    "it" to mapOf("parakeet_v3" to 3.6, "omnilingual" to 4.6, "whisper_small" to 8.7, "whisper_base" to 11.2),
    "ja" to mapOf("zipformer_multilingual_universal" to 14.0, "sensevoice" to 15.4),
    "ko" to mapOf("sensevoice" to 15.6, "omnilingual" to 21.5, "moonshine_ko" to 24.7),
    "lt" to mapOf("parakeet_v3" to 10.2, "omnilingual" to 10.9),
    "lv" to mapOf("omnilingual" to 6.9, "parakeet_v3" to 10.2),
    "ms" to mapOf("omnilingual" to 8.7, "whisper_small" to 11.8),
    "mt" to mapOf("parakeet_v3" to 9.8, "omnilingual" to 10.1),
    "nl" to mapOf("parakeet_v3" to 3.7, "omnilingual" to 8.6, "whisper_small" to 12.0, "whisper_base" to 18.4),
    "no" to mapOf("omnilingual" to 10.3, "whisper_small" to 22.8),
    "pl" to mapOf("parakeet_v3" to 6.0, "omnilingual" to 8.5, "whisper_small" to 11.0),
    "pt" to mapOf("parakeet_v3" to 5.1, "omnilingual" to 6.7, "whisper_small" to 7.4, "whisper_base" to 8.9),
    "ro" to mapOf("omnilingual" to 10.4, "parakeet_v3" to 11.1),
    "ru" to mapOf("gigaam_ru" to 2.8, "parakeet_v3" to 8.4, "omnilingual" to 9.3, "whisper_small" to 9.8, "zipformer_multilingual_universal" to 11.7, "vosk_ru" to 12.2, "whisper_base" to 14.6),
    "sk" to mapOf("parakeet_v3" to 5.4, "omnilingual" to 8.3),
    "sv" to mapOf("parakeet_v3" to 9.8, "omnilingual" to 10.3, "whisper_small" to 14.2),
    "tl" to mapOf("omnilingual" to 7.0, "whisper_base" to 19.4),
    "tr" to mapOf("omnilingual" to 8.6, "whisper_small" to 15.1, "whisper_base" to 23.0),
    "uk" to mapOf("parakeet_v3" to 6.6, "moonshine_uk" to 7.4, "omnilingual" to 9.5, "whisper_small" to 11.8),
    "vi" to mapOf("moonshine_vi" to 11.4, "zipformer_multilingual_universal" to 11.9, "omnilingual" to 16.2),
    "zh" to mapOf("sensevoice" to 3.8, "xasr_zh_en" to 5.2, "zipformer_multilingual_universal" to 22.7)
)

private const val MIN_POINTS_BETTER = 2.0
private const val MAX_SHARE_OF_MISTAKES = 0.75

/**
 * A model with the latency of [current] that hears [code] clearly better than it, or null. Ten
 * recordings can't settle small differences, so near ties suggest nothing. Installed ones first.
 */
fun betterModelFor(code: String, current: AsrModelConfig, models: List<AsrModelConfig>, installed: Set<String>): AsrModelConfig? {
    val mistakes = MISTAKES[code] ?: return null
    val now = mistakes[current.id] ?: return null
    return models
        .filter { !it.isRetired && it.mode == current.mode && code in it.spokenCodes }
        .mapNotNull { model -> mistakes[model.id]?.let { model to it } }
        .filter { (_, theirs) -> now - theirs >= MIN_POINTS_BETTER && theirs <= now * MAX_SHARE_OF_MISTAKES }
        .minWithOrNull(compareBy({ (model, _) -> model.id !in installed }, { (_, theirs) -> theirs }))
        ?.first
}
