package com.example.translate

import android.content.Context
import android.os.SystemClock
import com.example.i18n.uiLanguageName
import com.example.logSpeech
import com.example.silenceNativeSpeechLogs
import com.example.text.WritingSystem
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class TranslationResult(
    val originalText: String,
    val translatedText: String,
    val sourceLangCode: String,
    val targetLangCode: String,
    val detectedSourceLanguage: String? = null,
    val isFinal: Boolean = true,
    val utteranceId: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    // Not TRANSLATED: why translatedText is empty (pack missing, failed, ...)
    val status: TranslationStatus = TranslationStatus.TRANSLATED
)

/**
 * Translates recognized speech on the phone, between the chosen languages: with VoxNexus
 * ([loadSentenceTranslator]), Firefox's models ([loadFirefox]) or ML Kit, as [choice] says.
 */
class LocalTranslatorEngine(
    context: Context,
    loadFirefox: (FirefoxModel, File) -> LoadedTranslator? = { _, _ -> null },
    isFirefoxAllowed: () -> Boolean = { true },
    /** Installed and not switched off. */
    voxNexusReady: Flow<Boolean> = flowOf(true),
    loadSentenceTranslator: suspend () -> LoadedTranslator? = { null }
) {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val sentences = SentenceTranslator(scope, load = loadSentenceTranslator)
    private val translators = TranslatorCache()
    val packs = LanguagePacks(context, scope, onChanged = ::checkPacks)
    val firefoxPacks = FirefoxPacks(context, scope, isEngineAllowed = isFirefoxAllowed, onChanged = ::checkPacks)
    private val firefox = FirefoxTranslator(scope) { model -> loadFirefox(model, firefoxPacks.directoryOf(model)) }
    private val prefs = context.getSharedPreferences("translator_languages", Context.MODE_PRIVATE)
    private val isVoxNexusReady = voxNexusReady.stateIn(scope, SharingStarted.Eagerly, false)
    val choice = TranslatorChoice(prefs, packs, firefoxPacks) { isVoxNexusReady.value }
    private val detector = SourceLanguageDetector(packs, choice)
    var confidenceThreshold: Float by detector::confidenceThreshold
    /** From the next draft on. */
    @Volatile var pace = TranslationPace.SMOOTH
    private val steady = SteadyWords(now = SystemClock::elapsedRealtime)

    val autoDetectLanguage = SupportedLanguage("auto", "Auto-Detect", isAutoDetect = true)
    // Speech models understand fewer; the spoken-language list only offers those (see ModelHelp)
    val targetAvailableLanguages: List<SupportedLanguage> = allTranslatableLanguages().filter { choice.inOrder(source = null, it.code).isNotEmpty() }
    val availableLanguages: List<SupportedLanguage> = listOf(autoDetectLanguage) + targetAvailableLanguages

    private val _sourceLanguage = MutableStateFlow(savedLanguage(KEY_SOURCE_LANGUAGE) ?: autoDetectLanguage)
    val sourceLanguage: StateFlow<SupportedLanguage> = _sourceLanguage.asStateFlow()
    private val _targetLanguage = MutableStateFlow(
        savedLanguage(KEY_TARGET_LANGUAGE)?.takeUnless { it.isAutoDetect }
            ?: targetAvailableLanguages.first { it.code == TranslateLanguage.ENGLISH }
    )
    val targetLanguage: StateFlow<SupportedLanguage> = _targetLanguage.asStateFlow()

    // The language translated from right now. Follows sourceLanguage, except that a change during
    // a capture waits for the next Start when the speech model is locked to the old language
    // (it keeps writing that language until then).
    @Volatile private var activeSource: SupportedLanguage = _sourceLanguage.value

    // What must be downloaded before the chosen (or just heard) languages can be translated
    private val _missingPacks = MutableStateFlow<MissingPacks?>(null)
    val missingPacks: StateFlow<MissingPacks?> = _missingPacks.asStateFlow()

    private val _lastDetectedLanguage = MutableStateFlow<String?>(null)
    val lastDetectedLanguage: StateFlow<String?> = _lastDetectedLanguage.asStateFlow()

    // The language Auto-Detect last settled on, kept between captures and app starts
    private val settledLanguage = SettledLanguage()
    private val _heardLanguage = MutableStateFlow(savedLanguage(KEY_HEARD_LANGUAGE)?.takeUnless { it.isAutoDetect }?.code)
    val heardLanguage: StateFlow<String?> = _heardLanguage.asStateFlow()

    private val _translationFlow = MutableSharedFlow<TranslationResult>(extraBufferCapacity = 64)
    val translationFlow: SharedFlow<TranslationResult> = _translationFlow.asSharedFlow()
    private val _latestTranslation = MutableStateFlow<TranslationResult?>(null)
    val latestTranslation: StateFlow<TranslationResult?> = _latestTranslation.asStateFlow()

    private val queue = TranslationQueue(scope, process = ::translate) { result ->
        _latestTranslation.value = result
        _translationFlow.emit(result)
    }

    init {
        scope.launch {
            silenceNativeSpeechLogs()
            isVoxNexusReady.collect { checkPacks() }
        }
    }

    // ---- Languages ----

    /** With [appliesNow] false, lines keep being translated from the old language until [beginCapture]. */
    fun setSourceLanguage(language: SupportedLanguage, appliesNow: Boolean = true) = setLanguages(language, _targetLanguage.value, appliesNow)

    fun setTargetLanguage(language: SupportedLanguage) {
        if (!language.isAutoDetect) setLanguages(_sourceLanguage.value, language, appliesNow = false)
    }

    fun swapLanguages(appliesNow: Boolean = true) {
        if (!_sourceLanguage.value.isAutoDetect) setLanguages(_targetLanguage.value, _sourceLanguage.value, appliesNow)
    }

    private fun setLanguages(source: SupportedLanguage, target: SupportedLanguage, appliesNow: Boolean) {
        if (source == _sourceLanguage.value && target == _targetLanguage.value) return
        _sourceLanguage.value = source
        _targetLanguage.value = target
        if (appliesNow) activeSource = source
        detector.reset()
        prefs.edit().putString(KEY_SOURCE_LANGUAGE, source.code).putString(KEY_TARGET_LANGUAGE, target.code).apply()
        scope.launch { checkPacks() }
    }

    private fun savedLanguage(key: String): SupportedLanguage? {
        val code = prefs.getString(key, null) ?: return null
        return availableLanguages.firstOrNull { it.code == code }
    }

    /** A capture starts with a speech model that hears [languages] (empty = not known). */
    fun beginCapture(languages: Set<String>) {
        activeSource = _sourceLanguage.value
        detector.heardLanguages = languages
        detector.reset()
        settledLanguage.reset()
        _lastDetectedLanguage.value = null
        firefox.onCaptureStart()
        val source = activeSource.code.takeUnless { activeSource.isAutoDetect }
        val first = choice.inOrder(source, _targetLanguage.value.code).firstOrNull { it != Translator.VOXNEXUS }
        if (source != null && first == Translator.FIREFOX) firefoxPacks.modelsFor(source, _targetLanguage.value.code)?.let(firefox::warmUp)
        sentences.onCaptureStart(loadNow = choice.inOrder(source, _targetLanguage.value.code).firstOrNull() == Translator.VOXNEXUS)
    }

    /** VoxNexus was switched off or is about to be deleted. Returns once its memory is free. */
    suspend fun releaseSentenceTranslator() = sentences.release().join()

    suspend fun deleteFirefoxPack(language: String): Boolean = firefoxPacks.delete(language) { firefox.release().join() }

    /** From the next line on. Null: the best one that is there. */
    fun prefer(translator: Translator?) {
        choice.prefer(translator)
        // Its memory is needed only by those who want it
        if (translator == Translator.FIREFOX || translator == Translator.GOOGLE) sentences.release()
        scope.launch { checkPacks() }
    }

    /**
     * Updates [missingPacks] for the chosen languages. With Auto-Detect only the subtitle side is
     * known until speech is heard.
     */
    private suspend fun checkPacks() {
        packs.refresh()
        val source = _sourceLanguage.value.takeUnless { it.isAutoDetect }?.code
        val target = _targetLanguage.value.code
        _missingPacks.value = choice.missing(source, target)
        if (source != null && choice.isReady(Translator.GOOGLE, source, target)) scope.launch { translators.warmUp(source, target) }
    }

    suspend fun deletePack(langCode: String): Boolean {
        if (!packs.delete(langCode)) return false
        translators.close(langCode)
        return true
    }

    // ---- Translation ----

    /**
     * Queues a translation request. Requests are translated one at a time, in order; only the
     * newest partial is kept, and a partial is dropped once a final for its utterance is queued.
     *
     * [languageHint] is the language the speech model heard (Accuracy mode). With Auto-Detect it
     * is used instead of guessing from the text, which tells Japanese and Chinese apart reliably.
     */
    fun translateText(originalText: String, isFinal: Boolean = true, utteranceId: Long = 0L, languageHint: String? = null) {
        val text = originalText.trim()
        if (text.isNotEmpty()) queue.submit(TranslationRequest(text, isFinal, utteranceId, languageHint))
    }

    /** Null for a draft that changes nothing on screen. */
    private suspend fun translate(request: TranslationRequest): TranslationResult? {
        val isSmoothDraft = !request.isFinal && pace == TranslationPace.SMOOTH
        if (isSmoothDraft && !steady.isWorthTranslating(request.utteranceId)) return null
        val isAutoDetect = activeSource.isAutoDetect
        val target = _targetLanguage.value.code
        val source = if (isAutoDetect) detector.detect(request.text, request.languageHint, target) else activeSource.code
        val unsupported = source?.takeIf { it != target && choice.inOrder(it, target).isEmpty() }
            ?.let { uiLanguageName(it.removePrefix(SourceLanguageDetector.UNSUPPORTED_PREFIX)) }
        val (answer, status) = when {
            source == null -> "" to TranslationStatus.LANGUAGE_UNKNOWN
            unsupported != null -> "" to TranslationStatus.UNSUPPORTED_LANGUAGE
            else -> {
                _lastDetectedLanguage.value = source
                if (isAutoDetect && request.isFinal) rememberIfSettled(source)
                translateBetween(source, target, request)
            }
        }
        val translated = if (isSmoothDraft && status.isTranslation) steady.settle(request.utteranceId, request.text, target, answer) ?: return null else answer
        val isKnown = source != null && unsupported == null
        if (request.isFinal) logSpeech(TAG) { "Final [$source] \"${request.text}\" -> \"$translated\" ($status)" }
        return TranslationResult(
            originalText = request.text,
            translatedText = translated,
            sourceLangCode = if (!isKnown) "auto" else if (isAutoDetect) "auto ($source)" else source!!,
            targetLangCode = target,
            detectedSourceLanguage = if (isKnown) languageDisplayName(source!!) else unsupported,
            isFinal = request.isFinal,
            utteranceId = request.utteranceId,
            status = status
        )
    }

    private suspend fun translateBetween(source: String, target: String, request: TranslationRequest): Pair<String, TranslationStatus> {
        val text = request.text
        if (source == target) return text to TranslationStatus.SAME_LANGUAGE
        if (source == TranslateLanguage.CHINESE && target == TRADITIONAL_CHINESE) return ChineseWriting.toTraditional(text) to TranslationStatus.SAME_LANGUAGE
        if (!packs.isKnown) packs.refresh()
        val ready = choice.inOrder(source, target).filter { choice.isReady(it, source, target) }
        for (translator in ready) {
            val translated = translateWith(translator, source, target, request) ?: continue
            if (translator != Translator.VOXNEXUS) _missingPacks.value = null
            return translated to statusOf(translated)
        }
        val missing = choice.missing(source, target) ?: return "" to TranslationStatus.FAILED
        _missingPacks.value = missing
        return "" to TranslationStatus.PACK_MISSING
    }

    /** Null when it failed or can't do this line in time. */
    private suspend fun translateWith(translator: Translator, source: String, target: String, request: TranslationRequest): String? {
        val text = request.text
        return when (translator) {
            Translator.FIREFOX -> firefoxPacks.modelsFor(source, target)?.let { firefox.translate(it, text) }
            Translator.GOOGLE -> translators.translate(text, source, target)
            Translator.VOXNEXUS -> {
                val isWanted = request.isFinal || (pace == TranslationPace.SMOOTH && sentences.isQuick)
                val isOnlyOne = choice.inOrder(source, target).size == 1
                // With more lines waiting, the quicker ones catch up
                if (!isWanted || (queue.hasWaitingLines && !isOnlyOne)) return null
                sentences.translate(text, source, target, steady.shownOf(request.utteranceId, text, target), mayWait = isOnlyOne)
            }
        }
    }

    private fun statusOf(translated: String) =
        if (translated.any { WritingSystem.isWordChar(it) }) TranslationStatus.TRANSLATED else TranslationStatus.NO_WORDS

    private fun rememberIfSettled(source: String) {
        val settled = settledLanguage.add(source) ?: return
        if (settled == _heardLanguage.value) return
        _heardLanguage.value = settled
        prefs.edit().putString(KEY_HEARD_LANGUAGE, settled).apply()
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        const val KEY_SOURCE_LANGUAGE = "source_language"
        const val KEY_TARGET_LANGUAGE = "target_language"
        const val KEY_HEARD_LANGUAGE = "heard_language"
    }
}
