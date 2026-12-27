package com.example.translate

import android.util.Log
import com.example.logSpeech
import com.example.text.WritingSystem
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/** Auto-Detect: which language a line is in. */
class SourceLanguageDetector(private val packs: LanguagePacks, private val firefox: FirefoxPacks) {
    /** Least confidence for a language guessed from the text to replace the one before. */
    @Volatile var confidenceThreshold: Float = 0.55f

    /** Languages the running speech model can hear; no others are looked for. Empty = any. */
    @Volatile var heardLanguages: Set<String> = emptySet()

    private val gate = LanguageDetectionGate()

    // Low client-side threshold: all candidates are returned and confidenceThreshold is applied
    // per call, so changing the setting takes effect without rebuilding the client.
    private val identifier by lazy {
        LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.01f).build())
    }

    fun reset() = gate.reset()

    /** [heard] is the language the speech model heard, if it says. See [fromText] for the result. */
    suspend fun detect(text: String, heard: String?, target: String): String? {
        val heardCode = heard?.let { TranslateLanguage.fromLanguageTag(it) } ?: return fromText(text, target)
        // The speech model heard the language from the sound: trust it over a guess from the text,
        // unless the letters plainly say otherwise. Whisper can label a short, noisy piece of
        // Korean "en"; trusting that made the line "already English" and showed it untranslated.
        val checked = WritingSystem.checkHeardLanguage(heardCode, text)?.let { TranslateLanguage.fromLanguageTag(it) }
            // Written in another shared script (Latin text heard as Korean): the text decides
            ?: return fromText(text, target)
        if (checked != heardCode) logSpeech(TAG) { "Heard $heardCode, but the text is written in $checked: \"$text\"" }
        if (isUsable(checked, target)) gate.remember(checked)
        return checked
    }

    /**
     * The best language for [text] among those that can be translated and reach
     * [confidenceThreshold], else the last confidently detected one, else null. A line that is
     * confidently in a language without a pack returns that language (so it is reported as
     * missing) without changing the remembered one. A language ML Kit can't translate at all comes
     * back marked with [UNSUPPORTED_PREFIX].
     */
    private suspend fun fromText(text: String, target: String): String? {
        val candidates = candidatesFor(text)
        if (!packs.isKnown) packs.refresh()
        return gate.resolveAmong(candidates, confidenceThreshold, text) { isUsable(it, target) }
    }

    private fun isUsable(code: String, target: String) =
        code == target || code in packs.downloaded.value || firefox.modelFor(code, target) != null

    private suspend fun candidatesFor(text: String): List<Pair<String, Float>> {
        val identified = try {
            withTimeoutOrNull(TIMEOUT_MS) { identifier.identifyPossibleLanguages(text).await() }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Language identification failed: ${e.message}")
            emptyList()
        }
        return identified
            .filter { it.languageTag != "und" && !it.languageTag.contains("-Latn", ignoreCase = true) }
            .map { (toTranslateLanguage(it.languageTag) ?: (UNSUPPORTED_PREFIX + it.languageTag)) to it.confidence }
            .filter { (code, _) -> heardLanguages.isEmpty() || code in heardLanguages }
    }

    // Language ID calls Filipino "fil", the translator calls it "tl" (Tagalog)
    private fun toTranslateLanguage(tag: String): String? = when (val code = tag.substringBefore('-')) {
        "fil" -> TranslateLanguage.TAGALOG
        else -> TranslateLanguage.fromLanguageTag(code)
    }

    companion object {
        private const val TAG = "LocalTranslatorEngine"
        private const val TIMEOUT_MS = 1_000L
        /** Marks a detected language that ML Kit can name but not translate. */
        const val UNSUPPORTED_PREFIX = "x-"
    }
}
