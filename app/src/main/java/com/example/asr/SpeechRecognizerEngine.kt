package com.example.asr

import android.content.Context
import android.util.Log
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.i18n.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.vosk.Model as VoskNativeModel
import org.vosk.Recognizer as VoskNativeRecognizer
import java.util.concurrent.atomic.AtomicInteger

sealed class RecognizerState {
    object NotReady : RecognizerState()
    object Initializing : RecognizerState()
    object Ready : RecognizerState()
    object Listening : RecognizerState()
    data class Error(val message: String) : RecognizerState()
}

/** Loads the selected speech model and feeds it audio. What it hears comes out of [utteranceFlow]. */
class SpeechRecognizerEngine(
    private val context: Context,
    private val modelManager: ModelManager,
    private val voskModelStore: VoskModelStore
) {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val _engineState = MutableStateFlow<RecognizerState>(RecognizerState.NotReady)
    val engineState: StateFlow<RecognizerState> = _engineState.asStateFlow()

    // True while the whole-phrase model takes longer to recognize phrases than they last, so
    // subtitles fall behind and audio gets dropped (e.g. Whisper Small on many phones)
    private val _isFallingBehind = MutableStateFlow(false)
    val isFallingBehind: StateFlow<Boolean> = _isFallingBehind.asStateFlow()

    /**
     * The language being listened to (two-letter code), or null for auto-detect. Accuracy-mode
     * models that support it (SenseVoice, Whisper) are locked to it, which stops e.g. Japanese
     * being heard as Chinese. Applied the next time a model is loaded.
     */
    @Volatile var spokenLanguageHint: String? = null
    /** Applied the next time a model is loaded. */
    @Volatile var endpointSettings = EndpointSettings()
    @Volatile var isAntiFreezeWatchdogEnabled: Boolean = true

    private val lines = SpeechLines(scope) { spokenLanguageHint }
    /** Drafts of the sentence being spoken, and finished lines. */
    val utteranceFlow: SharedFlow<AsrUtteranceEvent> get() = lines.utteranceFlow
    /** The sentence being spoken, for display. */
    val partialTextFlow: StateFlow<String> get() = lines.partialTextFlow
    var singleCharacterMode: Int by lines::singleCharacterMode
    var joinSentencePieces: Boolean by lines::joinSentencePieces
    var filterNoiseText: Boolean by lines::filterNoiseText

    /** What a session was loaded from; a change needs a new one. */
    private data class LoadedConfig(
        val modelId: String,
        // Streaming models only
        val endpoints: EndpointSettings? = null,
        // Accuracy mode only: the spoken language the model is locked to (null = detect)
        val languageHint: String? = null,
        // The chosen spoken language, for models that use it without being locked to it
        val expectedLanguage: String? = null
    )

    /** [model] is null for an imported Vosk model. */
    private class Loaded(val config: LoadedConfig, val model: AsrModelConfig?, val session: RecognizerSession)

    // Changed only while holding recognizerLock; every use of the session holds it too
    @Volatile private var loaded: Loaded? = null
    private val recognizerLock = Any()
    // Single-flight guard for initEngine(): only one load at a time
    private val initMutex = Mutex()

    // Capture sessions currently feeding audio. The model is never replaced or released while
    // this is above zero.
    private val activeCaptureSessions = AtomicInteger(0)
    private val isCapturing: Boolean get() = activeCaptureSessions.get() > 0
    // One message per capture is enough: a broken recognizer fails on every chunk
    private var runtimeErrorReported = false

    /** True if [text] is a line this engine finished, not a status message. */
    fun isConfirmedAsrEvent(text: String?): Boolean = lines.isFinishedLine(text)

    /** Languages the loaded model can hear, to narrow down Auto-Detect. Empty when not known. */
    val heardLanguages: Set<String>
        // Whisper names the language itself, also ones it isn't good at
        get() = loaded?.model?.takeUnless { it.offlineFamily == OfflineFamily.WHISPER }?.spokenCodes.orEmpty().toSet()

    /** True when the loaded model is told which language to listen for, once, at Start. */
    val isLockedAtStart: Boolean
        get() = loaded?.let { it.model?.languageHints?.isNotEmpty() == true || it.config.expectedLanguage != null } == true

    // ---- Audio ----

    /** Called by the capture service right before it starts feeding audio. */
    fun beginCapture() {
        synchronized(recognizerLock) {
            lines.onCaptureStart()
            loaded?.session?.onCaptureStart()
            runtimeErrorReported = false
        }
        _isFallingBehind.value = false
        activeCaptureSessions.incrementAndGet()
    }

    /** Called by the capture service when it stops feeding audio. */
    fun endCapture() {
        activeCaptureSessions.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    /** Feeds 16 kHz mono samples to the loaded model. */
    fun feedAudioSamples(samples: FloatArray) {
        synchronized(recognizerLock) {
            // Not loaded: initEngine() has reported why, or is still at it
            val session = loaded?.session ?: return
            try {
                session.feed(samples)
                if (!runtimeErrorReported) _engineState.value = RecognizerState.Listening
            } catch (t: Throwable) {
                reportRuntimeError(t)
            }
        }
    }

    /** Capture stopped: finishes the sentence in progress. Can wait for the model. */
    fun flushCurrentSegment() {
        synchronized(recognizerLock) { loaded?.session?.finish() }
    }

    // ---- Loading ----

    /**
     * Loads the selected model.
     *
     * - Concurrent callers (capture service, screen) wait for each other. If the same model with the
     *   same settings is already loaded, this returns true at once.
     * - While audio is being captured the running model is never replaced; changes apply on the
     *   next capture start.
     * - A new model is loaded first and then swapped in, so audio never sees a missing one.
     */
    suspend fun initEngine(): Boolean = withContext(Dispatchers.IO) {
        initMutex.withLock {
            if (loaded != null && isCapturing) {
                Log.d(TAG, "initEngine during capture: keeping the running recognizer (${loaded?.config?.modelId})")
                return@withLock true
            }
            val vosk = voskModelStore.selected()
            if (vosk != null) loadVosk(vosk) else loadSelected()
        }
    }

    private suspend fun loadVosk(selected: VoskLocalModel): Boolean {
        val config = LoadedConfig(VOSK_PREFIX + selected.id)
        return load(config, model = null, selected.name, R.string.error_load_vosk, { voskModelStore.reasonNotToLoad(selected) }) {
            val (model, recognizer) = voskModelStore.loadGuarded(selected.id) {
                val model = VoskNativeModel(selected.directory.absolutePath)
                try {
                    model to VoskNativeRecognizer(model, 16000.0f).apply {
                        setWords(false)
                        setMaxAlternatives(0)
                    }
                } catch (t: Throwable) {
                    model.close()
                    throw t
                }
            }
            VoskSession(model, recognizer, lines, guardFirstRecognition = { recognize -> voskModelStore.loadGuarded(selected.id, recognize) })
        }
    }

    private suspend fun loadSelected(): Boolean {
        // Exactly the selected model; never another installed one
        val files = modelManager.resolveSelectedModelFiles()
        if (files == null) {
            release()
            reportEngineError(uiText(R.string.error_model_needed), uiText(R.string.error_model_missing, modelManager.selectedModel.value.name))
            return false
        }
        val model = files.model
        val config = if (model.mode == RecognitionMode.SPEED) LoadedConfig(model.id, endpoints = endpointSettings)
            // Endpoint settings don't apply: the speech detector finds the phrases
            else LoadedConfig(
                model.id, languageHint = languageHintFor(model),
                expectedLanguage = spokenLanguageHint?.takeIf { model.offlineFamily == OfflineFamily.OMNILINGUAL || it in model.contextCodes }
            )
        return load(config, model, model.name, R.string.error_load, { modelManager.reasonNotToLoad(model) }) {
            if (config.endpoints != null) streamingSession(files, config.endpoints) else phraseSession(files, config)
        }
    }

    private fun streamingSession(files: ResolvedModelFiles, endpoints: EndpointSettings): RecognizerSession {
        val id = files.model.id
        val recognizer = loadNative(id) { RecognizerLoader.streaming(files, endpoints.toConfig()) }
        return StreamingSession(
            recognizer, files.model, lines, endpoints.maxUtterance,
            isWatchdogEnabled = { isAntiFreezeWatchdogEnabled },
            guardFirstRecognition = { recognize -> loadNative(id, recognize) }
        )
    }

    private fun phraseSession(files: ResolvedModelFiles, config: LoadedConfig): RecognizerSession {
        val vad = loadNative(ModelManager.VAD_DIR) { RecognizerLoader.speechDetector(files.vadFile!!) }
        val recognizer = try {
            loadNative(files.model.id) { RecognizerLoader.wholePhrase(files, config.languageHint) }
        } catch (t: Throwable) {
            vad.release()
            throw t
        }
        val phraseRecognizer = OfflinePhraseRecognizer.create(
            files.model, vad, recognizer, config.expectedLanguage,
            guardFirstRecognition = { recognize -> loadNative(files.model.id, recognize) }
        )
        return PhraseSession(phraseRecognizer, lines, onFallingBehind = { _isFallingBehind.value = it }, onFailure = ::reportRuntimeError)
    }

    private suspend fun load(
        config: LoadedConfig, model: AsrModelConfig?, name: String, failureText: Int,
        reasonNotToLoad: suspend () -> String?, create: () -> RecognizerSession
    ): Boolean {
        if (loaded?.config == config) {
            if (_engineState.value !is RecognizerState.Listening) _engineState.value = RecognizerState.Ready
            return true
        }
        _engineState.value = RecognizerState.Initializing
        reasonNotToLoad()?.let { reason ->
            reportEngineError(uiText(R.string.error_load_title, name), reason)
            return false
        }
        try {
            if (!swapIn(Loaded(config, model, create()))) {
                Log.d(TAG, "Capture started during the load: keeping the running recognizer until the next Start")
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            reportEngineError(uiText(R.string.error_load_title, name), uiText(failureText, name, t.localizedMessage), t)
            return false
        }
        _engineState.value = RecognizerState.Ready
        AppErrors.clear(ErrorKind.ENGINE)
        Log.i(TAG, "Speech recognizer ready: $config")
        return true
    }

    /** False if a capture started on the old model meanwhile: [new] is released, the old one stays. */
    private fun swapIn(new: Loaded): Boolean {
        synchronized(recognizerLock) {
            if (loaded == null || !isCapturing) {
                loaded?.session?.release()
                loaded = new
                lines.useModel(new.model)
                _isFallingBehind.value = false
                return true
            }
        }
        new.session.release()
        return false
    }

    /**
     * Runs native code under ModelManager's crash guard: if it makes the library end the app, that
     * model is removed on the next start instead of crashing again on every launch.
     */
    private inline fun <T> loadNative(modelId: String, load: () -> T): T {
        modelManager.beginNativeLoad(modelId)
        try {
            return load()
        } finally {
            modelManager.endNativeLoad(modelId)
        }
    }

    /** The spoken language to lock [model] to, if it supports locking; null = detect. */
    private fun languageHintFor(model: AsrModelConfig): String? {
        val hint = spokenLanguageHint?.lowercase() ?: return null
        return when {
            // Only a language Whisper knows; otherwise it detects the language itself
            model.languageHints == ModelCatalog.WHISPER_ANY_LANGUAGE ->
                hint.takeIf { it in ModelCatalog.WHISPER_LANGUAGE_CODES }
            hint in model.languageHints -> hint
            else -> null
        }
    }

    // ---- Releasing ----

    /** Frees the model if it is [modelId] and no capture is running, so a deleted one is not kept in use. */
    fun onModelDeleted(modelId: String) {
        if (loaded?.config?.modelId == modelId && !isCapturing) release()
    }

    /**
     * Frees the loaded model when it is no longer the chosen one and the chosen one can't
     * replace it (not installed). Otherwise a deleted or switched-off model stayed in memory.
     */
    fun releaseIfNotSelected() {
        val wanted = voskModelStore.selected()?.let { VOSK_PREFIX + it.id } ?: modelManager.selectedModel.value.id
        val id = loaded?.config?.modelId ?: return
        if (id != wanted) onModelDeleted(id)
    }

    private fun release() {
        synchronized(recognizerLock) {
            loaded?.session?.release()
            loaded = null
            lines.useModel(null)
            _isFallingBehind.value = false
            _engineState.value = RecognizerState.NotReady
        }
    }

    // ---- Errors ----

    private fun reportEngineError(title: String, message: String, cause: Throwable? = null) {
        Log.e(TAG, message, cause)
        _engineState.value = RecognizerState.Error(message)
        AppErrors.report(context, ErrorKind.ENGINE, title, message)
    }

    private fun reportRuntimeError(cause: Throwable) {
        Log.e(TAG, "Runtime error in the speech recognizer", cause)
        if (runtimeErrorReported) return
        runtimeErrorReported = true
        reportEngineError(uiText(R.string.error_recognition_title), uiText(R.string.error_recognition, cause.localizedMessage), cause)
    }

    private companion object {
        const val TAG = "SpeechRecognizerEngine"
        const val VOSK_PREFIX = "vosk_"
    }
}
