package com.example.translate

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.AppErrors
import com.example.logSpeech
import com.example.text.WritingSystem
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale


data class SupportedLanguage(
    val code: String,
    val displayName: String,
    val flagEmoji: String,
    val isAutoDetect: Boolean = false
)

data class TranslationResult(
    val originalText: String,
    val translatedText: String,
    val sourceLangCode: String,
    val targetLangCode: String,
    val detectedSourceLanguage: String? = null,
    val isFinal: Boolean = true,
    val utteranceId: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    // TRANSLATED unless translatedText is a status message (pack missing, failed, ...)
    val status: TranslationStatus = TranslationStatus.TRANSLATED
)

/** Every language ML Kit can translate, sorted by English name. */
fun allTranslatableLanguages(): List<SupportedLanguage> =
    TranslateLanguage.getAllLanguages()
        .map { code -> SupportedLanguage(code, languageDisplayName(code), flagFor(code)) }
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

// A country commonly linked to each language, for the flag shown next to it
private val LANGUAGE_COUNTRY = mapOf(
    "af" to "ZA", "ar" to "SA", "be" to "BY", "bg" to "BG", "bn" to "BD", "ca" to "AD", "cs" to "CZ",
    "cy" to "GB", "da" to "DK", "de" to "DE", "el" to "GR", "en" to "US", "es" to "ES", "et" to "EE",
    "fa" to "IR", "fi" to "FI", "fr" to "FR", "ga" to "IE", "gl" to "ES", "gu" to "IN", "he" to "IL",
    "hi" to "IN", "hr" to "HR", "ht" to "HT", "hu" to "HU", "id" to "ID", "is" to "IS", "it" to "IT",
    "ja" to "JP", "ka" to "GE", "kn" to "IN", "ko" to "KR", "lt" to "LT", "lv" to "LV", "mk" to "MK",
    "mr" to "IN", "ms" to "MY", "mt" to "MT", "nl" to "NL", "no" to "NO", "pl" to "PL", "pt" to "BR",
    "ro" to "RO", "ru" to "RU", "sk" to "SK", "sl" to "SI", "sq" to "AL", "sv" to "SE", "sw" to "KE",
    "ta" to "IN", "te" to "IN", "th" to "TH", "tl" to "PH", "tr" to "TR", "uk" to "UA", "ur" to "PK",
    "vi" to "VN", "zh" to "CN"
)

/** Flag emoji for a language (a globe when no single country fits, e.g. Esperanto). */
fun flagFor(code: String): String {
    val country = LANGUAGE_COUNTRY[code] ?: return "🌐"
    return country.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
}

class LocalTranslatorEngine(private val context: Context) {

    companion object {
        // A translation that takes longer than this is abandoned and the offline fallback is used.
        const val TRANSLATE_TIMEOUT_MS = 5_000L
        // The first translation of a language pair also loads its model
        private const val FIRST_TRANSLATE_TIMEOUT_MS = 20_000L
        private const val PACK_MIN_FREE_BYTES = 80L * 1024 * 1024
        // Marks a detected language that ML Kit can name but not translate
        private const val UNSUPPORTED_PREFIX = "x-"
        const val LANGUAGE_ID_TIMEOUT_MS = 1_000L
        private const val PACK_DOWNLOAD_TIMEOUT_MS = 240_000L
        private const val LANGUAGE_PREFS = "translator_languages"
        private const val KEY_SOURCE_LANGUAGE = "source_language"
        private const val KEY_TARGET_LANGUAGE = "target_language"
    }

    private val TAG = "LocalTranslatorEngine"
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val modelManager = try {
        RemoteModelManager.getInstance()
    } catch (e: Exception) {
        Log.w(TAG, "RemoteModelManager unavailable: ${e.message}")
        null
    }
    val autoDetectLanguage = SupportedLanguage("auto", "Auto-Detect", "🌐", isAutoDetect = true)

    // Auto-Detect, then every language ML Kit can translate (Tamil, Telugu, Bengali, ...).
    // Speech models understand fewer; the spoken-language list only offers those (see ModelHelp).
    val availableLanguages: List<SupportedLanguage> = listOf(autoDetectLanguage) + allTranslatableLanguages()

    // Language list excluding Auto-Detect for target language selection
    val targetAvailableLanguages = availableLanguages.filter { !it.isAutoDetect }

    // Minimum language-ID confidence for auto-detect to switch the source language.
    @Volatile var confidenceThreshold: Float = 0.55f

    private val languagePrefs = context.getSharedPreferences(LANGUAGE_PREFS, Context.MODE_PRIVATE)

    private val _sourceLanguage = MutableStateFlow(savedLanguage(KEY_SOURCE_LANGUAGE, availableLanguages) ?: availableLanguages[0]) // Auto-Detect by default
    val sourceLanguage: StateFlow<SupportedLanguage> = _sourceLanguage.asStateFlow()

    private val _targetLanguage = MutableStateFlow(
        savedLanguage(KEY_TARGET_LANGUAGE, targetAvailableLanguages)
            ?: targetAvailableLanguages.first { it.code == TranslateLanguage.ENGLISH }
    )
    val targetLanguage: StateFlow<SupportedLanguage> = _targetLanguage.asStateFlow()

    // The language translated from right now. Follows sourceLanguage, except that a change during
    // a capture waits for the next Start when the speech model is locked to the old language
    // (it keeps writing that language until then).
    @Volatile private var activeSource: SupportedLanguage = _sourceLanguage.value

    // Languages the running speech model can hear; Auto-Detect looks for no others. Empty = any.
    @Volatile private var heardLanguages: Set<String> = emptySet()

    // Packs that must be downloaded before the chosen (or just heard) languages can be translated
    private val _missingPacks = MutableStateFlow<Set<String>>(emptySet())
    val missingPacks: StateFlow<Set<String>> = _missingPacks.asStateFlow()

    private val _lastDetectedLanguage = MutableStateFlow<String?>(null)
    val lastDetectedLanguage: StateFlow<String?> = _lastDetectedLanguage.asStateFlow()

    // Downloaded language codes for individual pack management
    private val _downloadedLanguages = MutableStateFlow<Set<String>>(emptySet())
    val downloadedLanguages: StateFlow<Set<String>> = _downloadedLanguages.asStateFlow()

    // Packs being downloaded. ML Kit doesn't say how far along they are.
    private val _downloadingPacks = MutableStateFlow<Set<String>>(emptySet())
    val downloadingPacks: StateFlow<Set<String>> = _downloadingPacks.asStateFlow()

    // Why the last download of a pack failed, by language code
    private val _packErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val packErrors: StateFlow<Map<String, String>> = _packErrors.asStateFlow()

    // Emits completed translation pairs in real-time
    private val _translationFlow = MutableSharedFlow<TranslationResult>(extraBufferCapacity = 64)
    val translationFlow: SharedFlow<TranslationResult> = _translationFlow.asSharedFlow()


    // Latest translation result as a StateFlow for immediate state sync
    private val _latestTranslation = MutableStateFlow<TranslationResult?>(null)
    val latestTranslation: StateFlow<TranslationResult?> = _latestTranslation.asStateFlow()

    // Translators live only in translatorCache (created on first use by getOrCreateTranslator),
    // so one is never closed while the cache still hands it out
    private val maxCacheSize = 3
    private val cacheLock = Any()
    // LRU cache bounded to max 3 translators (each holds ~30-50MB native RAM).
    // Automatically invokes .close() on evicted instances to prevent native memory leaks and OutOfMemoryError.
    private val translatorCache = object : LinkedHashMap<String, Translator>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Translator>?): Boolean {
            if (size > maxCacheSize) {
                eldest?.key?.let { loadedPairs.remove(it) }
                try {
                    eldest?.value?.close()
                    Log.d(TAG, "Evicted translator for ${eldest?.key} from LRU cache to reclaim native RAM")
                } catch (e: Exception) {
                    Log.w(TAG, "Failed closing evicted translator: ${e.message}")
                }
                return true
            }
            return false
        }
    }

    // Pairs that have translated at least once, so their model is in memory
    private val loadedPairs = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    // True once _downloadedLanguages has been read from ML Kit at least once.
    @Volatile private var downloadedLanguagesLoaded = false

    private val languageDetectionGate = LanguageDetectionGate()

    // Low client-side threshold: all candidates are returned and confidenceThreshold is applied
    // per call, so changing the setting takes effect without rebuilding the client.
    private val languageIdentifier: LanguageIdentifier? by lazy {
        try {
            LanguageIdentification.getClient(
                LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.01f).build()
            )
        } catch (e: Exception) {
            Log.w(TAG, "Language ID unavailable: ${e.message}")
            null
        }
    }

    // All translation requests go through this queue: one consumer, in order.
    private val translationQueue = TranslationQueue(
        scope = scope,
        process = { request ->
            processTranslation(request).also { result ->
                if (request.isFinal) {
                    logSpeech(TAG) { "Final [${result.sourceLangCode}] \"${request.text}\" -> \"${result.translatedText}\" (${result.status})" }
                }
            }
        },
        emit = { result -> emitTranslation(result) }
    )

    init {
        scope.launch {
            refreshDownloadedLanguages()
            checkAndPrepareTranslator()
        }
    }

    suspend fun refreshDownloadedLanguages() = withContext(Dispatchers.IO) {
        try {
            val mm = modelManager ?: return@withContext
            val models = mm.getDownloadedModels(TranslateRemoteModel::class.java).await()
            val codes = models.map { it.language }.toSet()
            _downloadedLanguages.value = codes
            downloadedLanguagesLoaded = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load downloaded models: ${e.message}")
        }
    }

    /** With [appliesNow] false, lines keep being translated from the old language until [beginCapture]. */
    fun setSourceLanguage(language: SupportedLanguage, appliesNow: Boolean = true) {
        if (_sourceLanguage.value != language) {
            _sourceLanguage.value = language
            if (appliesNow) activeSource = language
            languageDetectionGate.reset()
            saveLanguages()
            scope.launch { checkAndPrepareTranslator() }
        }
    }

    /** A capture starts with a speech model that hears [languages] (empty = not known). */
    fun beginCapture(languages: Set<String>) {
        activeSource = _sourceLanguage.value
        heardLanguages = languages
        languageDetectionGate.reset()
        _lastDetectedLanguage.value = null
    }

    fun setTargetLanguage(language: SupportedLanguage) {
        if (_targetLanguage.value != language && !language.isAutoDetect) {
            _targetLanguage.value = language
            languageDetectionGate.reset()
            saveLanguages()
            scope.launch { checkAndPrepareTranslator() }
        }
    }

    fun swapLanguages(appliesNow: Boolean = true) {
        val src = _sourceLanguage.value
        val tgt = _targetLanguage.value
        if (!src.isAutoDetect) {
            _sourceLanguage.value = tgt
            _targetLanguage.value = src
            if (appliesNow) activeSource = tgt
            languageDetectionGate.reset()
            saveLanguages()
            scope.launch { checkAndPrepareTranslator() }
        }
    }

    private fun savedLanguage(key: String, choices: List<SupportedLanguage>): SupportedLanguage? {
        val code = languagePrefs.getString(key, null) ?: return null
        return choices.firstOrNull { it.code == code }
    }

    private fun saveLanguages() {
        languagePrefs.edit()
            .putString(KEY_SOURCE_LANGUAGE, _sourceLanguage.value.code)
            .putString(KEY_TARGET_LANGUAGE, _targetLanguage.value.code)
            .apply()
    }

    /**
     * Identifies the full set of language models required on disk for translating between [srcCode] and [tgtCode].
     * In ML Kit, non-English to non-English translations pivot through English, requiring the English model as well.
     */
    fun getRequiredLanguageCodes(srcCode: String, tgtCode: String): Set<String> {
        // Same spoken and subtitle language (live captions): shown as heard, nothing to translate
        if (srcCode == tgtCode) return emptySet()
        val codes = mutableSetOf(srcCode, tgtCode)
        if (srcCode != TranslateLanguage.ENGLISH && tgtCode != TranslateLanguage.ENGLISH) {
            codes.add(TranslateLanguage.ENGLISH)
        }
        return codes
    }

    /**
     * Packs still to download for the chosen languages, updating [missingPacks]. With
     * Auto-Detect only the subtitle side is known until speech is heard.
     */
    suspend fun checkAndPrepareTranslator() = withContext(Dispatchers.IO) {
        refreshDownloadedLanguages()
        // Not known (ML Kit didn't answer): better no warning than a wrong one
        if (!downloadedLanguagesLoaded) return@withContext
        val source = _sourceLanguage.value
        val target = _targetLanguage.value.code
        val required = if (source.isAutoDetect) setOf(target, TranslateLanguage.ENGLISH) else getRequiredLanguageCodes(source.code, target)
        _missingPacks.value = required - _downloadedLanguages.value
        if (_missingPacks.value.isEmpty() && !source.isAutoDetect && source.code != target) warmUpTranslator(source.code, target)
    }

    private fun hasInternet(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = connectivity.activeNetwork ?: return false
        return connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /** Downloads a language pack. A failure is kept in [packErrors] for the pack's row. */
    private suspend fun downloadPack(langCode: String) {
        _packErrors.update { it - langCode }
        val error = when {
            modelManager == null -> "Translation isn't available on this phone."
            // Asked first: without internet ML Kit just waits, for minutes
            !hasInternet() -> "No internet connection. Connect and try again."
            context.filesDir.usableSpace < PACK_MIN_FREE_BYTES -> "Not enough storage. A pack needs about 80 MB free while it installs."
            else -> fetchPack(modelManager, langCode)
        }
        if (error == null) return
        Log.e(TAG, "Download failed for $langCode: $error")
        _packErrors.update { it + (langCode to error) }
        if (!AppErrors.isAppVisible) {
            com.example.service.NotificationHelper.showErrorNotification(
                context, "${languageDisplayName(langCode)} pack not downloaded", error
            )
        }
    }

    /** Returns why it failed, or null once the pack is installed. */
    private suspend fun fetchPack(manager: RemoteModelManager, langCode: String): String? {
        val download = manager.download(TranslateRemoteModel.Builder(langCode).build(), DownloadConditions.Builder().build())
        try {
            if (withTimeoutOrNull(PACK_DOWNLOAD_TIMEOUT_MS) { download.await() } == null && !download.isComplete) {
                download.addOnSuccessListener {
                    Log.i(TAG, "The $langCode pack finished downloading after the time limit")
                    _packErrors.update { it - langCode }
                    scope.launch { checkAndPrepareTranslator() }
                }
                return "It didn't finish in ${PACK_DOWNLOAD_TIMEOUT_MS / 60_000} minutes. Packs come from Google's servers, so the phone must be able to reach them. Try again."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return if (hasInternet()) "Google's server didn't send it (${e.localizedMessage}). Try again." else "The internet connection was lost. Connect and try again."
        }
        checkAndPrepareTranslator()
        return null
    }

    private fun warmUpTranslator(srcCode: String, tgtCode: String) {
        scope.launch {
            try {
                val startedMs = android.os.SystemClock.elapsedRealtime()
                getOrCreateTranslator(srcCode, tgtCode)?.translate("Hello")?.await() ?: return@launch
                loadedPairs.add("${srcCode}_$tgtCode")
                Log.d(TAG, "Translator ${srcCode}_$tgtCode ready in ${android.os.SystemClock.elapsedRealtime() - startedMs} ms")
            } catch (e: Exception) {
                Log.w(TAG, "Could not prepare the ${srcCode}_$tgtCode translator: ${e.message}")
            }
        }
    }

    fun startLanguagePackDownload(langCode: String) {
        // One at a time per pack, also for quick double taps
        if (langCode in _downloadingPacks.value) return
        _downloadingPacks.update { it + langCode }
        scope.launch {
            try {
                downloadPack(langCode)
            } finally {
                _downloadingPacks.update { it - langCode }
            }
        }
    }

    /**
     * Deletes a language model to free space.
     */
    suspend fun deleteLanguageModel(langCode: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val mm = modelManager ?: return@withContext false
            val model = TranslateRemoteModel.Builder(langCode).build()
            mm.deleteDownloadedModel(model).await()
            synchronized(cacheLock) {
                val iterator = translatorCache.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key.startsWith("${langCode}_") || entry.key.endsWith("_$langCode")) {
                        loadedPairs.remove(entry.key)
                        try {
                            entry.value.close()
                        } catch (_: Exception) {}
                        iterator.remove()
                    }
                }
            }
            checkAndPrepareTranslator()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting model $langCode", e)
            false
        }
    }

    /**
     * Gets or creates a Translator client for a given source and target code.
     */
    private suspend fun getOrCreateTranslator(srcCode: String, tgtCode: String): Translator? = withContext(Dispatchers.IO) {
        val key = "${srcCode}_$tgtCode"
        try {
            synchronized(cacheLock) {
                translatorCache[key] ?: Translation.getClient(
                    TranslatorOptions.Builder().setSourceLanguage(srcCode).setTargetLanguage(tgtCode).build()
                ).also { translatorCache[key] = it }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get translator for $key: ${e.message}")
            null
        }
    }

    /**
     * Queues a translation request. Requests are translated one at a time, in order; only the
     * newest partial is kept, and a partial is dropped once a final for its utterance is queued.
     *
     * [languageHint] is the language the speech model heard (Accuracy mode). With Auto-Detect it
     * is used instead of guessing from the text, which tells Japanese and Chinese apart reliably.
     */
    fun translateText(originalText: String, isFinal: Boolean = true, utteranceId: Long = 0L, languageHint: String? = null) {
        val trimmed = originalText.trim()
        if (trimmed.isEmpty()) return
        translationQueue.submit(TranslationRequest(trimmed, isFinal, utteranceId, languageHint))
    }

    /**
     * Identifies the language of [text] with ML Kit Language ID, choosing only among languages
     * that can be translated. Returns the best of those whose confidence reaches
     * [confidenceThreshold], else the last confidently detected one, else null. A line that is
     * confidently in a language without a pack returns that language (so it is reported as
     * missing) without changing the remembered language. A language ML Kit can't translate at
     * all comes back marked with [UNSUPPORTED_PREFIX].
     */
    private suspend fun detectSourceLanguage(text: String): String? {
        val candidates = try {
            val identifier = languageIdentifier
            if (identifier == null) {
                emptyList()
            } else {
                withTimeoutOrNull(LANGUAGE_ID_TIMEOUT_MS) {
                    identifier.identifyPossibleLanguages(text).await()
                }.orEmpty().mapNotNull { identified ->
                    val tag = identified.languageTag
                    if (tag == "und" || tag.contains("-Latn", ignoreCase = true)) return@mapNotNull null
                    val code = toTranslateLanguage(tag) ?: (UNSUPPORTED_PREFIX + tag)
                    if (heardLanguages.isNotEmpty() && code !in heardLanguages) return@mapNotNull null
                    code to identified.confidence
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Language identification failed: ${e.message}")
            emptyList()
        }

        // Only languages that can actually be translated: pack downloaded, or the target itself
        if (!downloadedLanguagesLoaded) refreshDownloadedLanguages()
        val tgtCode = _targetLanguage.value.code
        val downloaded = _downloadedLanguages.value
        return languageDetectionGate.resolveAmong(candidates, confidenceThreshold, text) { code ->
            code == tgtCode || code in downloaded
        }
    }

    // Language ID calls Filipino "fil", the translator calls it "tl" (Tagalog)
    private fun toTranslateLanguage(tag: String): String? = when (val code = tag.substringBefore('-')) {
        "fil" -> TranslateLanguage.TAGALOG
        else -> TranslateLanguage.fromLanguageTag(code)
    }

    private fun languageName(code: String): String =
        availableLanguages.find { it.code == code }?.displayName ?: languageDisplayName(code)

    /**
     * Checks the pack status from the cached set of downloaded languages. The cache is refreshed
     * on language change, after downloads and after deletes, not once per translation.
     */
    private suspend fun hasRequiredPacks(srcCode: String, tgtCode: String): Boolean {
        if (!downloadedLanguagesLoaded) refreshDownloadedLanguages()
        val downloaded = _downloadedLanguages.value
        return getRequiredLanguageCodes(srcCode, tgtCode).all { it in downloaded }
    }

    private suspend fun processTranslation(request: TranslationRequest): TranslationResult {
        val text = request.text
        val srcLang = activeSource
        val tgtCode = _targetLanguage.value.code

        fun result(translated: String, status: TranslationStatus, srcCode: String, detectedName: String?) =
            TranslationResult(
                originalText = text,
                translatedText = translated,
                sourceLangCode = srcCode,
                targetLangCode = tgtCode,
                detectedSourceLanguage = detectedName,
                isFinal = request.isFinal,
                utteranceId = request.utteranceId,
                status = status
            )

        val heardCode = request.languageHint?.let { TranslateLanguage.fromLanguageTag(it) }
        val detectedCode = when {
            !srcLang.isAutoDetect -> srcLang.code
            // The speech model heard the language from the sound: trust it over a guess from
            // the text, unless the letters plainly say otherwise. Whisper can label a short,
            // noisy piece of Korean "en"; trusting that made the line "already English" and
            // showed it untranslated.
            heardCode != null -> {
                val checked = WritingSystem.checkHeardLanguage(heardCode, text)
                    ?.let { TranslateLanguage.fromLanguageTag(it) }
                if (checked != null) {
                    if (checked != heardCode) logSpeech(TAG) { "Heard $heardCode, but the text is written in $checked: \"$text\"" }
                    checked.also {
                        if (it == _targetLanguage.value.code || it in _downloadedLanguages.value) languageDetectionGate.remember(it)
                    }
                } else {
                    // Written in another shared script (Latin text heard as Korean): let the
                    // text language detector decide
                    detectSourceLanguage(text)
                }
            }
            else -> detectSourceLanguage(text)
        }
        if (detectedCode == null) {
            return result("Detecting language…", TranslationStatus.LANGUAGE_UNKNOWN, "auto", null)
        }
        if (detectedCode.startsWith(UNSUPPORTED_PREFIX)) {
            val name = languageDisplayName(detectedCode.removePrefix(UNSUPPORTED_PREFIX))
            return result("$name can't be translated", TranslationStatus.UNSUPPORTED_LANGUAGE, "auto", name)
        }
        _lastDetectedLanguage.value = detectedCode

        val detectedName = languageName(detectedCode)
        val srcCodeForEmission = if (srcLang.isAutoDetect) "auto ($detectedCode)" else detectedCode

        if (detectedCode == tgtCode) {
            return result(text, TranslationStatus.SAME_LANGUAGE, srcCodeForEmission, detectedName)
        }

        if (!hasRequiredPacks(detectedCode, tgtCode)) {
            _missingPacks.value = getRequiredLanguageCodes(detectedCode, tgtCode) - _downloadedLanguages.value
            val message = "Language pack not downloaded ($detectedName → ${languageName(tgtCode)})"
            return result(message, TranslationStatus.PACK_MISSING, srcCodeForEmission, detectedName)
        }

        val key = "${detectedCode}_$tgtCode"
        val translator = getOrCreateTranslator(detectedCode, tgtCode)
        val timeoutMs = if (key in loadedPairs) TRANSLATE_TIMEOUT_MS else FIRST_TRANSLATE_TIMEOUT_MS

        val (translated, status) = translateWithFallback(
            timeoutMs = timeoutMs,
            translate = {
                translator?.translate(text)?.await() ?: throw IllegalStateException("No translator for $key")
            },
            fallback = {
                fallbackOfflineTranslate(text, detectedCode, tgtCode).takeIf { it != text }
            }
        )
        if (status == TranslationStatus.TRANSLATED) {
            loadedPairs.add(key)
            _missingPacks.value = emptySet()
        } else {
            Log.w(TAG, "ML Kit translation failed or timed out (limit ${timeoutMs}ms, $key); status=$status")
        }
        return result(translated ?: "Translation unavailable", status, srcCodeForEmission, detectedName)
    }

    /**
     * Self-contained offline dictionary fallback when Google Play Services / ML Kit
     * are unavailable on device.
     */
    fun fallbackOfflineTranslate(text: String, sourceLang: String, targetLang: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase()

        val jaToEn = mapOf(
            "こんにちは" to "Hello",
            "ありがとう" to "Thank you",
            "ありがとうございます" to "Thank you very much",
            "さようなら" to "Goodbye",
            "はい" to "Yes",
            "いいえ" to "No",
            "おはよう" to "Good morning",
            "こんばんは" to "Good evening"
        )
        val esToEn = mapOf(
            "gracias" to "Thank you",
            "muchas gracias" to "Thank you very much",
            "hola" to "Hello",
            "adiós" to "Goodbye",
            "adios" to "Goodbye",
            "si" to "Yes",
            "sí" to "Yes",
            "no" to "No",
            "buenos días" to "Good morning",
            "buenas noches" to "Good night"
        )
        val frToEn = mapOf(
            "bonjour" to "Hello",
            "merci" to "Thank you",
            "au revoir" to "Goodbye",
            "oui" to "Yes",
            "non" to "No",
            "salut" to "Hi"
        )
        val deToEn = mapOf(
            "hallo" to "Hello",
            "danke" to "Thank you",
            "auf wiedersehen" to "Goodbye",
            "ja" to "Yes",
            "nein" to "No",
            "guten tag" to "Good day"
        )
        val zhToEn = mapOf(
            "你好" to "Hello",
            "谢谢" to "Thank you",
            "再见" to "Goodbye"
        )

        // Accept the "auto (ja)" label used for Auto-Detect results: use the code inside, not "au"
        val normalizedSource = if (sourceLang.startsWith("auto (", ignoreCase = true)) {
            sourceLang.substringAfter("(").substringBefore(")").trim()
        } else {
            sourceLang.trim()
        }
        val srcCode = normalizedSource.lowercase().take(2)
        val tgtCode = targetLang.trim().lowercase().take(2)

        if (srcCode == tgtCode) return trimmed

        val match = when (srcCode) {
            "ja" -> jaToEn[trimmed] ?: jaToEn[lower]
            "es" -> esToEn[trimmed] ?: esToEn[lower]
            "fr" -> frToEn[trimmed] ?: frToEn[lower]
            "de" -> deToEn[trimmed] ?: deToEn[lower]
            "zh" -> zhToEn[trimmed] ?: zhToEn[lower]
            else -> null
        }

        if (match != null && tgtCode == "en") {
            return match
        }

        val enToOthers = mapOf(
            "hello" to mapOf("es" to "Hola", "ja" to "こんにちは", "fr" to "Bonjour", "de" to "Hallo", "zh" to "你好"),
            "thank you" to mapOf("es" to "Gracias", "ja" to "ありがとう", "fr" to "Merci", "de" to "Danke", "zh" to "谢谢"),
            "goodbye" to mapOf("es" to "Adiós", "ja" to "さようなら", "fr" to "Au revoir", "de" to "Auf Wiedersehen", "zh" to "再见")
        )
        if (srcCode == "en") {
            val tgtMap = enToOthers[lower]
            if (tgtMap != null && tgtMap.containsKey(tgtCode)) {
                return tgtMap[tgtCode] ?: trimmed
            }
        }

        return trimmed
    }

    private val translationLock = Any()

    // Called only by the translation queue's single consumer, so results are emitted in order.
    private suspend fun emitTranslation(result: TranslationResult) {
        synchronized(translationLock) {
            _latestTranslation.value = result
        }
        _translationFlow.emit(result)
    }

    fun release() {
        try {
            scope.cancel()
            languageIdentifier?.close()
            synchronized(cacheLock) {
                translatorCache.values.forEach { 
                    try { it.close() } catch (_: Exception) {}
                }
                translatorCache.clear()
            }
        } catch (_: Exception) {}
    }
}
