package com.example.asr

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.AppErrors
import com.example.ErrorKind
import com.example.logSpeech
import com.example.text.WritingSystem
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import org.vosk.Model as VoskNativeModel
import org.vosk.Recognizer as VoskNativeRecognizer
import org.json.JSONObject
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

sealed class AsrUtteranceEvent {
    // language: the language a whole-phrase model heard (null for streaming models), so drafts
    // are translated from the right language too, not guessed from the text
    data class Partial(val text: String, val utteranceId: Long = 0L, val timestamp: Long = System.currentTimeMillis(), val language: String? = null) : AsrUtteranceEvent()
    // language: two-letter code of the language the model heard (Accuracy mode), or null
    data class Final(val text: String, val utteranceId: Long = 0L, val timestamp: Long = System.currentTimeMillis(), val language: String? = null) : AsrUtteranceEvent()
}

sealed class RecognizerState {
    object Uninitialized : RecognizerState()
    object NotReady : RecognizerState()
    object Initializing : RecognizerState()
    object Ready : RecognizerState()
    object Listening : RecognizerState()
    data class Error(val message: String) : RecognizerState()
}

class SpeechRecognizerEngine(
    private val context: Context,
    private val modelManager: ModelManager,
    private val voskModelStore: VoskModelStore
) {
    private val TAG = "SpeechRecognizerEngine"
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val _engineState = MutableStateFlow<RecognizerState>(RecognizerState.NotReady)
    val engineState: StateFlow<RecognizerState> = _engineState.asStateFlow()

    // True while the whole-phrase model takes longer to recognize phrases than they last, so
    // subtitles fall behind and audio gets dropped (e.g. Whisper Small on many phones)
    private val _isFallingBehind = MutableStateFlow(false)
    val isFallingBehind: StateFlow<Boolean> = _isFallingBehind.asStateFlow()
    private val slowModelWatch = SlowModelWatch()

    // Structured utterance event stream differentiating Partial (draft) and Final (committed)
    private val _utteranceFlow = MutableSharedFlow<AsrUtteranceEvent>(extraBufferCapacity = 64)
    val utteranceFlow: SharedFlow<AsrUtteranceEvent> = _utteranceFlow.asSharedFlow()

    // Emits live partial recognized text
    private val _partialTextFlow = MutableStateFlow("")
    val partialTextFlow: StateFlow<String> = _partialTextFlow.asStateFlow()

    // Every Partial and Final goes through this one channel and is re-emitted by a single
    // coroutine, so collectors always see events in the order the recognizer produced them.
    private val utteranceEvents = Channel<AsrUtteranceEvent>(Channel.UNLIMITED)

    private var onlineRecognizer: OnlineRecognizer? = null
    private var onlineStream: OnlineStream? = null
    // Accuracy mode: speech detector + whole-phrase model. Set instead of onlineRecognizer.
    private var offlineRecognizer: OfflinePhraseRecognizer? = null
    private var voskModel: VoskNativeModel? = null
    private var voskRecognizer: VoskNativeRecognizer? = null
    private val voskPcmChunk = ByteArray(VOSK_CHUNK_BYTES)
    private var voskPcmChunkSize = 0
    private var lastVoskPartial = ""
    private val recognizerLock = Any()

    /**
     * The language being listened to (two-letter code), or null for auto-detect. Accuracy-mode
     * models that support it (SenseVoice, Whisper) are locked to it, which stops e.g. Japanese
     * being heard as Chinese. Applied the next time the recognizer is built.
     */
    @Volatile var spokenLanguageHint: String? = null

    // Single-flight guard for initEngine(): only one build at a time.
    private val initMutex = Mutex()
    // What the current recognizer was built from. Null when nothing is loaded.
    @Volatile private var loadedConfig: LoadedConfig? = null
    // Number of capture sessions currently feeding audio. The recognizer is never rebuilt
    // or released while this is above zero.
    private val activeCaptureSessions = AtomicInteger(0)

    // Monotonically incrementing utterance epoch tag
    private val utteranceEpochCounter = java.util.concurrent.atomic.AtomicLong(1L)
    @Volatile
    private var currentUtteranceId: Long = 1L

    // Endpoint settings, applied the next time the recognizer is built (initEngine).
    // silenceEndpointDelay -> rule2.minTrailingSilence: seconds of trailing silence after speech
    //   that end an utterance.
    // maxUtteranceWindow -> rule3.minUtteranceLength: in sherpa-onnx, rule3 fires once the
    //   utterance is this many seconds long, with no silence needed. It is the longest a single
    //   subtitle can stay open during continuous speech or music.
    @Volatile var silenceEndpointDelay: Float = DEFAULT_SILENCE_ENDPOINT_DELAY
    @Volatile var maxUtteranceWindow: Float = DEFAULT_MAX_UTTERANCE_WINDOW
    // noSpeechRestartDelay -> rule1.minTrailingSilence: seconds with no recognized words before
    //   a fresh stream starts. Shorter recovers faster after noise; longer avoids cutting slow starts.
    @Volatile var noSpeechRestartDelay: Float = DEFAULT_NO_SPEECH_RESTART_DELAY
    // minSentenceLength -> rule2.minUtteranceLength: a pause only ends a sentence once it is at
    //   least this long, so short fragments are not cut off and translated on their own.
    @Volatile var minSentenceLength: Float = DEFAULT_MIN_SENTENCE_LENGTH
    // What to do with a finished line of a single character: join it to the start of the next
    // sentence (SINGLE_CHAR_JOIN_NEXT), drop it, or keep it as its own line.
    @Volatile var singleCharacterMode: Int = SINGLE_CHAR_JOIN_NEXT

    // A one-character line waiting to be joined to the next sentence, and when it was heard
    private var pendingFragment: String? = null
    private var pendingFragmentTime = 0L
    private var pendingFragmentJoined = false

    // Holds finished pieces until the sentence looks complete, so whole sentences are translated
    private val sentenceAssembler = SentenceAssembler()
    // Accuracy mode: phrases come with punctuation, so most complete at once; the waits only
    // matter for a phrase cut at a comma or without punctuation
    private val phraseAssembler = SentenceAssembler(pauseMs = 600L, continuationPauseMs = 1_200L)
    var joinSentencePieces: Boolean
        get() = sentenceAssembler.isEnabled
        set(value) {
            sentenceAssembler.isEnabled = value
            phraseAssembler.isEnabled = value
        }
    // The recognizer's own text for the piece in progress (partialTextFlow also shows waiting pieces)
    private var currentRawDraft = ""

    // Drops text that is most likely music or noise before it is shown or translated
    private val noiseTextFilter = NoiseTextFilter()
    var filterNoiseText: Boolean
        get() = noiseTextFilter.isEnabled
        set(value) { noiseTextFilter.isEnabled = value }
    @Volatile var isAntiFreezeWatchdogEnabled: Boolean = true

    // Anti-freeze watchdog: time of the last partial change, final, or stream reset.
    private var lastOutputOrResetTime = 0L
    // Watchdog timestamps are initialized on the first real audio frame rather than at
    // construction time, so model-load lag cannot trigger the watchdog.
    private var audioFeedingStarted = false

    // Consistent buffer size of 0.1s (1600 samples at 16kHz 16-bit mono) aligned to 2-byte boundaries
    companion object {
        private const val SAMPLE_RATE = 16000
        private const val VOSK_CHUNK_SAMPLES = 1600
        private const val VOSK_CHUNK_BYTES = VOSK_CHUNK_SAMPLES * 2

        const val CHUNK_SIZE_SAMPLES = 1600
        const val DEFAULT_SILENCE_ENDPOINT_DELAY = 0.8f
        const val DEFAULT_MAX_UTTERANCE_WINDOW = 15.0f
        const val DEFAULT_NO_SPEECH_RESTART_DELAY = 1.2f
        const val DEFAULT_MIN_SENTENCE_LENGTH = 0.0f

        const val SINGLE_CHAR_JOIN_NEXT = 0
        const val SINGLE_CHAR_DROP = 1
        const val SINGLE_CHAR_KEEP = 2
        // A held character is only joined if the next sentence starts within this time.
        // Longer gaps glued stray mishearings onto unrelated lines and changed their meaning
        // (e.g. "N" + "どこで乗りますか" became "N Where do you ride").
        const val PENDING_FRAGMENT_MAX_AGE_MS = 1_200L

        // Marks a word can directly follow, with the space before them
        private val OPENING_MARKS = setOf('(', '[', '{', '"', '“', '‘', '«', '¿', '¡')

        private val CUT_PIECE_ENDINGS = charArrayOf('.', '!', '?', '。', '．', '！', '？', '…', '।', '॥', '۔', '؟', ';', '։', '။')
        private val SPACE_AFTER_MARKS = setOf(',', ';', ':', '.', '!', '?', ')', ']', '}', '”', '’', '»', '…', '%', '،', '؛', '۔', '؟', '।', '॥')

        /** Text of a piece cut mid-speech, without the sentence-ending mark the model added. */
        fun trimCutPieceEnding(text: String): String = text.trimEnd().trimEnd(*CUT_PIECE_ENDINGS).trimEnd()

        /**
         * Joins two pieces of recognized text: no space next to Chinese characters or kana, a
         * space otherwise. Korean writes spaces between words, and Thai writes one between
         * phrases (pieces are cut at pauses), so both get a space. Words in Hindi, Bengali, Tamil
         * and similar often end in a vowel sign, which is not a letter by itself.
         */
        fun joinFragments(first: String, second: String): String {
            if (first.isEmpty()) return second
            if (second.isEmpty()) return first
            val a = first.last()
            val b = second.first()
            val needsSpace = (WritingSystem.isWordChar(a) || a in SPACE_AFTER_MARKS) &&
                (b.isLetterOrDigit() || b in OPENING_MARKS) &&
                !WritingSystem.isUnspaced(a) && !WritingSystem.isUnspaced(b)
            return if (needsSpace) "$first $second" else first + second
        }

        private val STANDALONE_I = Regex("\\bi\\b")

        /** Text of a model that writes only capitals, in small letters ("I" stays). */
        fun lowerCaseShouting(text: String): String =
            if (text.any { it.isLowerCase() }) text else text.lowercase(java.util.Locale.ROOT).replace(STANDALONE_I, "I")

        // If audio keeps flowing but the recognizer produces no new text and no endpoint for
        // this long, the watchdog commits whatever is pending and resets the stream.
        const val ANTI_FREEZE_TIMEOUT_MS = 8_000L
        private const val STOP_TAIL_PADDING_SAMPLES = 8_000

        fun buildEndpointConfig(
            silenceEndpointDelay: Float,
            maxUtteranceWindow: Float,
            noSpeechRestartDelay: Float = DEFAULT_NO_SPEECH_RESTART_DELAY,
            minSentenceLength: Float = DEFAULT_MIN_SENTENCE_LENGTH
        ): EndpointConfig {
            return EndpointConfig(
                // rule1: this long with nothing recognized starts a fresh stream
                rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = noSpeechRestartDelay.coerceIn(0.5f, 5.0f), minUtteranceLength = 0.0f),
                // rule2: after speech, this much trailing silence ends the utterance
                rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = silenceEndpointDelay.coerceIn(0.3f, 3.0f), minUtteranceLength = minSentenceLength.coerceIn(0f, 10f)),
                // rule3: force an endpoint once the utterance is this long, even without silence
                rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0.0f, minUtteranceLength = maxUtteranceWindow.coerceIn(5.0f, 30.0f))
            )
        }
    }

    private data class LoadedConfig(
        val modelId: String,
        val silenceEndpointDelay: Float,
        val maxUtteranceWindow: Float,
        val noSpeechRestartDelay: Float,
        val minSentenceLength: Float,
        // Accuracy mode only: the spoken language the model is locked to (null = detect)
        val languageHint: String? = null,
        // The chosen spoken language, for models that use it without being locked to it
        val expectedLanguage: String? = null
    )

    // The model behind loadedConfig (null for an imported Vosk model). Guarded by recognizerLock.
    private var loadedModel: AsrModelConfig? = null
    // Audio waiting to fill the next 0.1 s chunk for the streaming recognizer
    private val pcmChunk = FloatArray(CHUNK_SIZE_SAMPLES)
    private var pcmChunkSize = 0
    // The newest chunks given to the streaming recognizer (see AsrModelConfig.replayTailSec), and
    // how much audio the current stream has had
    private val recentChunks = ArrayDeque<FloatArray>()
    private var streamSamples = 0L
    // One message per capture is enough: a broken recognizer fails on every chunk
    private var runtimeErrorReported = false

    // Tracks verified native ASR recognitions to ensure events originate from the native recognizer
    private val confirmedAsrEvents = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    /**
     * Confirms that [text] originated from a verified native ASR recognition event
     * and is not an empty string or system diagnostic/status message.
     */
    fun isConfirmedAsrEvent(text: String?): Boolean {
        if (!SpeechValidator.isGenuineSpeech(text)) return false
        val normalized = text!!.trim()
        return synchronized(confirmedAsrEvents) {
            confirmedAsrEvents.contains(normalized)
        }
    }

    init {
        scope.launch {
            for (event in utteranceEvents) {
                _utteranceFlow.emit(event)
            }
        }
    }

    /** Called by the capture service right before it starts feeding audio. */
    fun beginCapture() {
        synchronized(recognizerLock) {
            noiseTextFilter.reset()
            audioFeedingStarted = false
            runtimeErrorReported = false
        }
        slowModelWatch.reset()
        _isFallingBehind.value = false
        activeCaptureSessions.incrementAndGet()
    }

    /** Called by the capture service when it stops feeding audio. */
    fun endCapture() {
        activeCaptureSessions.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    /** Languages the loaded model can hear, to narrow down Auto-Detect. Empty when not known. */
    val heardLanguages: Set<String>
        get() = synchronized(recognizerLock) {
            // Whisper names the language itself, also ones it isn't good at
            loadedModel?.takeUnless { it.offlineFamily == OfflineFamily.WHISPER }?.spokenCodes.orEmpty().toSet()
        }

    /** True when the loaded model is told which language to listen for, once, at Start. */
    val isLockedAtStart: Boolean
        get() = synchronized(recognizerLock) { loadedModel?.languageHints?.isNotEmpty() == true || loadedConfig?.expectedLanguage != null }

    private val isCapturing: Boolean get() = activeCaptureSessions.get() > 0

    /**
     * Loads the selected model into a Sherpa-ONNX online recognizer.
     *
     * Single-flight: concurrent callers (capture service, ViewModel) are serialized.
     * - If a recognizer is already built for the same model and endpoint settings, returns true
     *   without rebuilding.
     * - While audio is being captured the running recognizer is never rebuilt or released;
     *   model or setting changes apply on the next capture start.
     * - A rebuild creates the new recognizer first and swaps it in, so audio feeding never
     *   sees a missing recognizer.
     */
    suspend fun initEngine(): Boolean = withContext(Dispatchers.IO) {
        initMutex.withLock {
            val hasRecognizer = synchronized(recognizerLock) {
                (onlineRecognizer != null && onlineStream != null) || offlineRecognizer != null || voskRecognizer != null
            }

            if (hasRecognizer && isCapturing) {
                Log.d(TAG, "initEngine during capture: keeping the running recognizer (${loadedConfig?.modelId})")
                return@withLock true
            }


            val selectedVosk = voskModelStore.selected()
            if (selectedVosk != null) {
                val wantedVoskId = "vosk_" + selectedVosk.id
                val wantedVosk = LoadedConfig(wantedVoskId, 0f, 0f, 0f, 0f)
                if (hasRecognizer && loadedConfig == wantedVosk) {
                    if (_engineState.value !is RecognizerState.Listening) _engineState.value = RecognizerState.Ready
                    return@withLock true
                }
                _engineState.value = RecognizerState.Initializing
                return@withLock try {
                    val (loaded, recognizer) = voskModelStore.loadGuarded(selectedVosk.id) {
                        val model = VoskNativeModel(selectedVosk.directory.absolutePath)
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
                    val swapped = synchronized(recognizerLock) {
                        if (captureStartedWithRecognizerLocked()) {
                            false
                        } else {
                            releaseRecognizersLocked()
                            voskModel = loaded
                            voskRecognizer = recognizer
                            loadedConfig = wantedVosk
                            loadedModel = null
                            resetUtteranceState()
                            true
                        }
                    }
                    if (!swapped) {
                        recognizer.close()
                        loaded.close()
                        Log.d(TAG, "Capture started during the load: keeping the running recognizer until the next Start")
                        return@withLock true
                    }
                    onEngineReady()
                    Log.i(TAG, "Vosk recognizer ready: " + selectedVosk.name)
                    true
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    reportEngineError("Couldn't load ${selectedVosk.name}", "${selectedVosk.name} couldn't be loaded (${t.localizedMessage}). Delete it in Models and import it again.", t)
                    false
                }
            }

            val resolved = resolveModelForLoad()
            if (resolved == null) {
                if (hasRecognizer) release()
                val modelName = modelManager.selectedModel.value.name
                reportEngineError("Speech model needed", "$modelName isn't downloaded yet. Get it in Models.")
                return@withLock false
            }

            val isAccuracyModel = resolved.model.mode == RecognitionMode.ACCURACY
            val wanted = if (isAccuracyModel) {
                // Endpoint settings don't apply: the speech detector finds the phrases
                LoadedConfig(
                    resolved.modelId, 0f, 0f, 0f, 0f, languageHintFor(resolved.model),
                    spokenLanguageHint?.takeIf { resolved.model.offlineFamily == OfflineFamily.OMNILINGUAL || it in resolved.model.contextCodes }
                )
            } else {
                LoadedConfig(resolved.modelId, silenceEndpointDelay, maxUtteranceWindow, noSpeechRestartDelay, minSentenceLength)
            }
            if (hasRecognizer && loadedConfig == wanted) {
                if (_engineState.value !is RecognizerState.Listening) {
                    _engineState.value = RecognizerState.Ready
                }
                return@withLock true
            }

            _engineState.value = RecognizerState.Initializing
            if (isAccuracyModel) {
                return@withLock try {
                    val phraseRecognizer = OfflinePhraseRecognizer.create(
                        resolved.model,
                        resolved.files,
                        wanted.languageHint,
                        wanted.expectedLanguage,
                        guardVadLoad = { load -> loadNative(ModelManager.VAD_DIR) { load() } },
                        guardModelLoad = { load -> loadNative(resolved.modelId) { load() } }
                    )
                    val swapped = synchronized(recognizerLock) {
                        if (captureStartedWithRecognizerLocked()) {
                            false
                        } else {
                            releaseRecognizersLocked()
                            offlineRecognizer = phraseRecognizer
                            loadedConfig = wanted
                            loadedModel = resolved.model
                            phraseAssembler.maxPieces =
                                if (resolved.model.hasPunctuation) SentenceAssembler.MAX_PIECES else SentenceAssembler.MAX_PIECES_WITHOUT_PUNCTUATION
                            resetUtteranceState()
                            true
                        }
                    }
                    if (!swapped) {
                        phraseRecognizer.release()
                        Log.d(TAG, "Capture started during the load: keeping the running recognizer until the next Start")
                        return@withLock true
                    }
                    onEngineReady()
                    Log.i(TAG, "Accuracy-mode recognizer ready: model=${resolved.modelId} language=${wanted.languageHint ?: "auto"}")
                    true
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    reportLoadFailure(resolved.model, t)
                    false
                }
            }
            try {
                val modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = resolved.encoderFile.absolutePath,
                        decoder = resolved.decoderFile!!.absolutePath,
                        joiner = resolved.joinerFile!!.absolutePath
                    ),
                    tokens = resolved.tokensFile.absolutePath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                    modelType = resolved.modelType
                )

                val recognizerConfig = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                    modelConfig = modelConfig,
                    endpointConfig = buildEndpointConfig(wanted.silenceEndpointDelay, wanted.maxUtteranceWindow, wanted.noSpeechRestartDelay, wanted.minSentenceLength),
                    enableEndpoint = true,
                    decodingMethod = "greedy_search"
                )

                // OnlineRecognizer(config) with absolute file paths rather than OnlineRecognizer(assetManager, config)
                val recognizer = loadNative(resolved.modelId) { OnlineRecognizer(config = recognizerConfig) }
                val stream = recognizer.createStream()

                val swapped = synchronized(recognizerLock) {
                    if (captureStartedWithRecognizerLocked()) {
                        false
                    } else {
                        releaseRecognizersLocked()
                        onlineRecognizer = recognizer
                        onlineStream = stream
                        loadedConfig = wanted
                        loadedModel = resolved.model
                        resetUtteranceState()
                        true
                    }
                }
                if (!swapped) {
                    stream.release()
                    recognizer.release()
                    Log.d(TAG, "Capture started during the load: keeping the running recognizer until the next Start")
                    return@withLock true
                }
                onEngineReady()
                Log.i(TAG, "Sherpa-ONNX recognizer ready: model=${resolved.modelId} type='${resolved.modelType}' " +
                        "silence=${wanted.silenceEndpointDelay}s maxUtterance=${wanted.maxUtteranceWindow}s " +
                        "restartAfterNoWords=${wanted.noSpeechRestartDelay}s minSentence=${wanted.minSentenceLength}s")
                true
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                reportLoadFailure(resolved.model, t)
                false
            }
        }
    }

    private fun onEngineReady() {
        _engineState.value = RecognizerState.Ready
        AppErrors.clear(ErrorKind.ENGINE)
    }

    private fun reportEngineError(title: String, message: String, cause: Throwable? = null) {
        Log.e(TAG, message, cause)
        _engineState.value = RecognizerState.Error(message)
        AppErrors.report(context, ErrorKind.ENGINE, title, message)
    }

    private fun reportLoadFailure(model: AsrModelConfig, cause: Throwable) = reportEngineError(
        "Couldn't load ${model.name}",
        "${model.name} couldn't be loaded (${cause.localizedMessage}). Delete it in Models and download it again, or use another model.",
        cause
    )

    private fun reportRuntimeError(cause: Throwable) {
        Log.e(TAG, "Runtime error in the speech recognizer", cause)
        if (runtimeErrorReported) return
        runtimeErrorReported = true
        reportEngineError(
            "Speech recognition stopped working",
            "Speech recognition ran into a problem (${cause.localizedMessage}). Press Stop, then Start again.",
            cause
        )
    }

    /**
     * Runs a native model load under ModelManager's crash guard: if a damaged file makes the
     * native code abort the app, that model is removed on the next start instead of crashing
     * again on every launch.
     */
    private inline fun <T> loadNative(modelId: String, load: () -> T): T {
        modelManager.beginNativeLoad(modelId)
        try {
            return load()
        } finally {
            modelManager.endNativeLoad(modelId)
        }
    }

    data class LoadedModelFiles(
        val model: AsrModelConfig,
        val files: ModelManager.ResolvedModelFiles
    ) {
        val modelId: String get() = model.id
        val modelType: String get() = model.modelType
        val encoderFile: File get() = files.encoderFile
        val decoderFile: File? get() = files.decoderFile
        val joinerFile: File? get() = files.joinerFile
        val tokensFile: File get() = files.tokensFile
    }

    /** The spoken language to lock [model] to, if it supports locking; null = detect. */
    private fun languageHintFor(model: AsrModelConfig): String? {
        val hint = spokenLanguageHint?.lowercase() ?: return null
        return when {
            // Only a language Whisper knows; otherwise it detects the language itself
            model.languageHints == ModelManager.WHISPER_ANY_LANGUAGE ->
                hint.takeIf { it in ModelManager.WHISPER_LANGUAGE_CODES }
            hint in model.languageHints -> hint
            else -> null
        }
    }

    /**
     * Resolves the files to load: exactly the selected model, from its own folder
     * (models/<model id>/). Returns null if that model is not installed; never falls back
     * to another model. ModelManager's size checks (> 1MB encoder etc.) guard against
     * truncated files that would crash the native loader.
     */
    internal fun resolveModelForLoad(): LoadedModelFiles? {
        val resolved = modelManager.resolveSelectedModelFiles() ?: return null
        return LoadedModelFiles(model = resolved.model, files = resolved)
    }

    /**
     * Releases the recognizer if it was built from [modelId] and no capture is running.
     * Called after a model is deleted so the deleted model is not kept in use.
     */
    fun onModelDeleted(modelId: String) {
        if (loadedConfig?.modelId == modelId && !isCapturing) {
            release()
            _engineState.value = RecognizerState.NotReady
        }
    }

    /**
     * Frees the loaded recognizer when it is no longer the chosen one and the chosen one can't
     * replace it (not installed). Otherwise a deleted or switched-off model stayed in memory.
     */
    fun releaseIfNotSelected() {
        val wanted = voskModelStore.selected()?.let { "vosk_" + it.id } ?: modelManager.selectedModel.value.id
        val loaded = loadedConfig?.modelId ?: return
        if (loaded != wanted) onModelDeleted(loaded)
    }

    /** Must hold [recognizerLock]. */
    private fun resetUtteranceState() {
        slowModelWatch.reset()
        _isFallingBehind.value = false
        _partialTextFlow.value = ""
        currentRawDraft = ""
        sentenceAssembler.clear()
        phraseAssembler.clear()
        noiseTextFilter.reset()
        audioFeedingStarted = false
        voskPcmChunkSize = 0
        lastVoskPartial = ""
        clearStreamAudio()
    }

    /** Must hold [recognizerLock]. */
    private fun clearStreamAudio() {
        pcmChunkSize = 0
        recentChunks.clear()
        streamSamples = 0L
    }

    /** The only language the loaded model hears, or null if it hears several (or we can't know). */
    private fun soleLanguage(): String? = loadedModel?.spokenCodes?.singleOrNull()

    /** The streaming recognizer's text as it should be shown. */
    private fun cleanStreamText(raw: String): String {
        val text = OfflinePhraseRecognizer.tidySpaces(raw.trim())
        if (!SpeechValidator.isGenuineSpeech(text)) return ""
        val cased = if (loadedModel?.writesUpperCase == true) lowerCaseShouting(text) else text
        val language = spokenLanguageHint?.takeIf { loadedModel?.isMultilingual == true } ?: return cased
        return WritingSystem.withoutForeignStart(cased, language)
    }

    /** Must hold [recognizerLock]. Shows the text of the piece being spoken. */
    private fun showDraft(liveText: String, now: Long) {
        // The recognizer's own text: on flush, handleFinishedText adds a held piece itself, so
        // storing it with the piece added doubled that piece
        currentRawDraft = liveText
        // Show a held one-character piece in front of the new sentence, and any finished pieces
        // still waiting for the sentence to end
        val shown = withPendingFragment(liveText, now, consume = false)
        val draft = sentenceAssembler.onDraft(shown, currentUtteranceId)
        if (draft.text != _partialTextFlow.value) {
            lastOutputOrResetTime = now
            _partialTextFlow.value = draft.text
            emitPartialUtterance(draft.text, draft.utteranceId, draft.language ?: soleLanguage())
        }
    }

    /** Must hold [recognizerLock]. Ends the waiting sentence once the speaker was quiet long enough. */
    private fun endSentenceAfterPause(now: Long, isSpeaking: Boolean) {
        sentenceAssembler.onTick(now, isSpeaking)?.let { sentence ->
            logSpeech(TAG) { "Sentence complete after pause (utteranceId=${sentence.utteranceId}): ${sentence.text}" }
            emitFinalUtterance(sentence.text, sentence.utteranceId, sentence.language)
            _partialTextFlow.value = ""
        }
    }

    private fun processVoskChunk(recognizer: VoskNativeRecognizer, length: Int) {
        val now = SystemClock.elapsedRealtime()
        if (recognizer.acceptWaveForm(voskPcmChunk, length)) {
            handleFinishedText(cleanStreamText(JSONObject(recognizer.result).optString("text")), currentUtteranceId, now)
            currentUtteranceId = utteranceEpochCounter.incrementAndGet()
            lastVoskPartial = ""
            _partialTextFlow.value = sentenceAssembler.pendingText()
            currentRawDraft = ""
        } else {
            lastVoskPartial = cleanStreamText(JSONObject(recognizer.partialResult).optString("partial"))
        }
        val liveText = noiseTextFilter.filter(lastVoskPartial, learn = false).orEmpty()
        if (liveText.isNotBlank()) showDraft(liveText, now)
        endSentenceAfterPause(now, isSpeaking = liveText.isNotBlank())
    }

    /** Feeds 16 kHz mono samples to whichever recognizer is loaded. */
    fun feedAudioSamples(samples: FloatArray) {
        synchronized(recognizerLock) {
            val vosk = voskRecognizer
            val phraseRecognizer = offlineRecognizer
            val recognizer = onlineRecognizer
            try {
                when {
                    vosk != null -> feedVosk(vosk, samples)
                    phraseRecognizer != null -> feedPhraseRecognizer(phraseRecognizer, samples)
                    recognizer != null && onlineStream != null -> feedStreaming(recognizer, samples)
                    // Not loaded: initEngine() has reported why, or is still at it
                    else -> return
                }
                if (!runtimeErrorReported) _engineState.value = RecognizerState.Listening
            } catch (t: Throwable) {
                reportRuntimeError(t)
            }
        }
    }

    /** Must hold [recognizerLock]. */
    private fun feedVosk(recognizer: VoskNativeRecognizer, samples: FloatArray) {
        for (sample in samples) {
            val pcm = (sample.coerceIn(-1f, 1f) * 32767f).toInt()
            voskPcmChunk[voskPcmChunkSize++] = (pcm and 0xFF).toByte()
            voskPcmChunk[voskPcmChunkSize++] = ((pcm shr 8) and 0xFF).toByte()
            if (voskPcmChunkSize == VOSK_CHUNK_BYTES) {
                voskPcmChunkSize = 0
                processVoskChunk(recognizer, VOSK_CHUNK_BYTES)
            }
        }
    }

    /** Must hold [recognizerLock]. Decodes in even 0.1 s chunks. */
    private fun feedStreaming(recognizer: OnlineRecognizer, samples: FloatArray) {
        if (!audioFeedingStarted) {
            lastOutputOrResetTime = SystemClock.elapsedRealtime()
            audioFeedingStarted = true
        }
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(CHUNK_SIZE_SAMPLES - pcmChunkSize, samples.size - offset)
            System.arraycopy(samples, offset, pcmChunk, pcmChunkSize, count)
            pcmChunkSize += count
            offset += count
            if (pcmChunkSize == CHUNK_SIZE_SAMPLES) {
                pcmChunkSize = 0
                decodeStreamChunk(recognizer, onlineStream ?: return)
            }
        }
    }

    /** Must hold [recognizerLock]. Decodes the full [pcmChunk]. */
    private fun decodeStreamChunk(recognizer: OnlineRecognizer, stream: OnlineStream) {
        stream.acceptWaveform(pcmChunk, SAMPLE_RATE)
        streamSamples += CHUNK_SIZE_SAMPLES
        val replayChunks = replayChunkCount()
        if (replayChunks > 0) {
            if (recentChunks.size >= replayChunks) recentChunks.removeFirst()
            recentChunks.addLast(pcmChunk.copyOf())
        }
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }

        val text = cleanStreamText(recognizer.getResult(stream).text)
        // Live text without music/noise scraps (finished pieces are filtered in handleFinishedText)
        val liveText = noiseTextFilter.filter(text, learn = false).orEmpty()
        val now = SystemClock.elapsedRealtime()

        if (recognizer.isEndpoint(stream)) {
            handleFinishedText(text, currentUtteranceId, now)
            // A sentence cut only for its length has no pause at its end: its last word would be
            // recognized twice if that audio were replayed
            val cutForLength = streamSamples >= (maxUtteranceWindow * SAMPLE_RATE).toLong()
            finishUtterance(recognizer, stream, now, replayTail = !cutForLength)
        } else if (isAntiFreezeWatchdogEnabled && now - lastOutputOrResetTime >= ANTI_FREEZE_TIMEOUT_MS) {
            Log.w(TAG, "Anti-freeze watchdog: no recognizer output for ${now - lastOutputOrResetTime} ms while audio flows; resetting stream")
            handleFinishedText(text, currentUtteranceId, now)
            finishUtterance(recognizer, stream, now, replayTail = false)
        } else if (liveText.isNotBlank()) {
            showDraft(liveText, now)
        }
        endSentenceAfterPause(now, isSpeaking = liveText.isNotBlank())
    }

    private fun replayChunkCount(): Int =
        ((loadedModel?.replayTailSec ?: 0f) * SAMPLE_RATE / CHUNK_SIZE_SAMPLES).toInt()

    /**
     * Must hold [recognizerLock]. Clears the partial and starts the next utterance on a fresh stream.
     *
     * A fresh stream is used instead of recognizer.reset(stream): with the multilingual model,
     * reset streams often stopped producing any text after a few sentences (checked offline on a
     * recording from a device: reset gave 3 phrases in 33 s, fresh streams gave 7).
     *
     * The old stream still held a little audio it hadn't decoded; with [replayTail] it is given
     * to the new one (see AsrModelConfig.replayTailSec).
     */
    private fun finishUtterance(recognizer: OnlineRecognizer, stream: OnlineStream, now: Long, replayTail: Boolean) {
        // Keep showing pieces that are waiting for the rest of their sentence
        _partialTextFlow.value = sentenceAssembler.pendingText()
        currentRawDraft = ""
        val next = recognizer.createStream()
        onlineStream = next
        streamSamples = 0L
        if (replayTail) recentChunks.forEach { next.acceptWaveform(it, SAMPLE_RATE) }
        recentChunks.clear()
        try {
            stream.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed releasing finished stream: ${t.message}")
        }
        lastOutputOrResetTime = now
        // Advance to next utterance epoch for subsequent speech
        currentUtteranceId = utteranceEpochCounter.incrementAndGet()
    }

    /**
     * Must hold [recognizerLock]. Emits a finished sentence. A one-character result is held and
     * joined to the start of the next sentence (default), dropped, or kept, per [singleCharacterMode].
     * Splitting a sentence after its first character would otherwise change its meaning.
     */
    private fun handleFinishedText(rawText: String, utteranceId: Long, now: Long) {
        if (rawText.isBlank()) return
        val text = noiseTextFilter.filter(rawText, learn = true)
        if (text == null) {
            logSpeech(TAG) { "Dropped likely music/noise text: $rawText" }
            return
        }
        val isSingleCharacter = text.codePointCount(0, text.length) == 1
        if (isSingleCharacter && singleCharacterMode == SINGLE_CHAR_JOIN_NEXT) {
            // Two lone characters in a row are noise, not a split sentence: keep only the newest
            pendingFragment?.let { logSpeech(TAG) { "Dropped one-character result (another followed it): $it" } }
            pendingFragment = text
            pendingFragmentTime = now
            pendingFragmentJoined = false
            logSpeech(TAG) { "Holding one-character result to join with the next sentence: $text" }
            return
        }
        if (isSingleCharacter && singleCharacterMode == SINGLE_CHAR_DROP) {
            logSpeech(TAG) { "Dropped one-character result: $text" }
            return
        }
        val full = withPendingFragment(text, now, consume = true)
        // Models with punctuation (Kroko, X-ASR) can put several sentences in one piece: each
        // becomes its own subtitle, as in Accuracy mode. The first keeps the draft's id, so it
        // replaces the draft line; the others get newer ids.
        for ((index, part) in SentenceAssembler.splitSentences(full).withIndex()) {
            val partId = if (index == 0) utteranceId else utteranceEpochCounter.incrementAndGet()
            // A piece in another writing system (English after Japanese) starts its own sentence
            sentenceAssembler.breakBefore(part)?.let { waiting ->
                logSpeech(TAG) { "Writing system changed: ending the waiting sentence (utteranceId=${waiting.utteranceId}): ${waiting.text}" }
                emitFinalUtterance(waiting.text, waiting.utteranceId, waiting.language)
            }
            val sentence = sentenceAssembler.onPiece(part, partId, now, soleLanguage())
            if (sentence.isFinal) {
                logSpeech(TAG) { "Speech endpoint reached (utteranceId=${sentence.utteranceId}). Emitting Final: ${sentence.text}" }
                emitFinalUtterance(sentence.text, sentence.utteranceId, sentence.language)
            } else {
                logSpeech(TAG) { "Piece held until the sentence ends (utteranceId=${sentence.utteranceId}): ${sentence.text}" }
                emitPartialUtterance(sentence.text, sentence.utteranceId, sentence.language)
            }
        }
    }

    /** Puts a recent held fragment in front of [text]. With [consume], the fragment is used up. */
    private fun withPendingFragment(text: String, now: Long, consume: Boolean): String {
        val fragment = pendingFragment ?: return text
        if (!pendingFragmentJoined && now - pendingFragmentTime > PENDING_FRAGMENT_MAX_AGE_MS) {
            logSpeech(TAG) { "Dropped one-character result (no speech right after it): $fragment" }
            pendingFragment = null
            return text
        }
        if (consume) {
            pendingFragment = null
            pendingFragmentJoined = false
        } else {
            pendingFragmentJoined = true
        }
        return joinFragments(fragment, text)
    }

    /** Capital first letter for models whose text was put into small letters. */
    private fun asSentence(text: String): String =
        if (loadedModel?.writesUpperCase == true) text.trim().replaceFirstChar { it.titlecase(java.util.Locale.ROOT) } else text.trim()

    private fun emitPartialUtterance(draft: String, utteranceId: Long, language: String? = null) {
        val trimmed = asSentence(draft)
        if (!SpeechValidator.isGenuineSpeech(trimmed)) return
        utteranceEvents.trySend(AsrUtteranceEvent.Partial(trimmed, utteranceId = utteranceId, language = language))
    }

    /** Must hold [recognizerLock]. Accuracy mode: detect phrases, recognize, join, emit. */
    private fun feedPhraseRecognizer(phraseRecognizer: OfflinePhraseRecognizer, samples: FloatArray) {
        val phrases = phraseRecognizer.accept(samples)
        val now = SystemClock.elapsedRealtime()
        phrases.forEach {
            _isFallingBehind.value = slowModelWatch.record(it.durationSec, it.decodeSec)
            handlePhrase(it, now)
        }
        // Pieces were skipped because the model is slower than the speech
        if (phraseRecognizer.takeSkippedCount() > 0) _isFallingBehind.value = true
        phraseRecognizer.takeFailure()?.let { reportRuntimeError(it) }
        // A phrase cut at a comma waits briefly for the rest of its sentence
        phraseAssembler.onTick(now, isSpeaking = phraseRecognizer.isSpeaking || phraseRecognizer.hasPiecesInProgress)?.let { sentence ->
            emitFinalUtterance(sentence.text, sentence.utteranceId, sentence.language)
            _partialTextFlow.value = ""
        }
    }

    /** Must hold [recognizerLock]. */
    private fun handlePhrase(phrase: OfflinePhraseRecognizer.Phrase, now: Long) {
        if (!phrase.isSpeech) {
            logSpeech(TAG) { "Dropped music/laughter: ${phrase.text}" }
            return
        }
        if (!SpeechValidator.isGenuineSpeech(phrase.text)) return
        val text = noiseTextFilter.filter(phrase.text, learn = true)
        if (text == null) {
            logSpeech(TAG) { "Dropped likely music/noise text: ${phrase.text}" }
            return
        }
        // A piece cut while the speaker kept talking: its full stop is the model's guess, not
        // the end of the sentence, so it must not end the sentence
        val piece = if (phrase.cutMidSpeech || SentenceAssembler.hasFalseFullStop(text)) trimCutPieceEnding(text) else text
        if (piece.isBlank()) return
        // Each sentence in the piece becomes its own subtitle (line, card and history entry);
        // an unfinished last part waits for the rest of its sentence. A sentence is translated
        // from the language most of it was heard in (see SentenceAssembler).
        for (part in SentenceAssembler.splitSentences(piece)) {
            // A piece in another writing system (English after Korean) starts its own sentence:
            // a mixed sentence can only be translated from one of its languages
            phraseAssembler.breakBefore(part)?.let { waiting ->
                logSpeech(TAG) { "Writing system changed: ending the waiting sentence (utteranceId=${waiting.utteranceId}): ${waiting.text}" }
                emitFinalUtterance(waiting.text, waiting.utteranceId, waiting.language)
            }
            val utteranceId = currentUtteranceId
            currentUtteranceId = utteranceEpochCounter.incrementAndGet()
            val sentence = phraseAssembler.onPiece(part, utteranceId, now, phrase.language ?: soleLanguage())
            if (sentence.isFinal) {
                emitFinalUtterance(sentence.text, sentence.utteranceId, sentence.language)
                _partialTextFlow.value = ""
            } else {
                // Translated right away as a draft, so subtitles show up every few seconds; the
                // whole sentence replaces it once complete (and only that is saved to history)
                _partialTextFlow.value = sentence.text
                emitPartialUtterance(sentence.text, sentence.utteranceId, sentence.language)
            }
        }
    }

    private fun emitFinalUtterance(clause: String, utteranceId: Long, language: String? = null) {
        val trimmed = asSentence(clause)
        if (!SpeechValidator.isGenuineSpeech(trimmed)) return
        synchronized(confirmedAsrEvents) {
            // Re-adding doesn't move an entry in a LinkedHashSet: remove first, so a sentence
            // said again ("はい。") counts as newest and isn't evicted while being translated
            confirmedAsrEvents.remove(trimmed)
            confirmedAsrEvents.add(trimmed)
            if (confirmedAsrEvents.size > 200) {
                val it = confirmedAsrEvents.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
        utteranceEvents.trySend(AsrUtteranceEvent.Final(trimmed, utteranceId = utteranceId, language = language))
    }

    /**
     * Forces flushing the current partial text as an endpoint sentence.
     */
    fun flushCurrentSegment() {
        synchronized(recognizerLock) {
            voskRecognizer?.let { recognizer ->
                try {
                    if (voskPcmChunkSize > 0) {
                        val length = voskPcmChunkSize
                        voskPcmChunkSize = 0
                        processVoskChunk(recognizer, length)
                    }
                    val text = cleanStreamText(JSONObject(recognizer.finalResult).optString("text"))
                    handleFinishedText(text, currentUtteranceId, SystemClock.elapsedRealtime())
                    currentUtteranceId = utteranceEpochCounter.incrementAndGet()
                    recognizer.reset()
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not flush Vosk recognizer: " + t.message)
                }
                lastVoskPartial = ""
                endPendingSentence()
                return
            }
            offlineRecognizer?.let { phraseRecognizer ->
                val now = SystemClock.elapsedRealtime()
                phraseRecognizer.flush().forEach { handlePhrase(it, now) }
                phraseAssembler.flush()?.let { emitFinalUtterance(it.text, it.utteranceId, it.language) }
                _partialTextFlow.value = ""
                return
            }
            val recognizer = onlineRecognizer
            val stream = onlineStream
            if (recognizer != null && stream != null) {
                decodeRemainingAudio(recognizer, stream)?.let { currentRawDraft = it }
            }
            val current = currentRawDraft.trim()
            if (current.isNotEmpty()) {
                val epochId = currentUtteranceId
                handleFinishedText(current, epochId, SystemClock.elapsedRealtime())
                _partialTextFlow.value = ""
            }
            if (recognizer != null && stream != null) {
                try {
                    finishUtterance(recognizer, stream, SystemClock.elapsedRealtime(), replayTail = false)
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not start a fresh stream after Stop: ${t.message}")
                }
            } else if (current.isNotEmpty()) {
                currentUtteranceId = utteranceEpochCounter.incrementAndGet()
            }
            endPendingSentence()
            clearStreamAudio()
        }
    }

    /** Must hold [recognizerLock]. Doesn't leave the last pieces waiting when capture stops. */
    private fun endPendingSentence() {
        sentenceAssembler.flush()?.let { emitFinalUtterance(it.text, it.utteranceId, it.language) }
        // A held one-character piece only joins speech that follows it, and none will now
        // (same rule as withPendingFragment's time limit); don't carry it into the next capture
        pendingFragment?.let { logSpeech(TAG) { "Dropped one-character result (capture stopped): $it" } }
        pendingFragment = null
        pendingFragmentJoined = false
        _partialTextFlow.value = ""
        currentRawDraft = ""
    }

    private fun decodeRemainingAudio(recognizer: OnlineRecognizer, stream: OnlineStream): String? = try {
        if (pcmChunkSize > 0) stream.acceptWaveform(pcmChunk.copyOf(pcmChunkSize), SAMPLE_RATE)
        pcmChunkSize = 0
        stream.acceptWaveform(FloatArray(STOP_TAIL_PADDING_SAMPLES), SAMPLE_RATE)
        stream.inputFinished()
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }
        cleanStreamText(recognizer.getResult(stream).text).ifEmpty { null }
    } catch (t: Throwable) {
        Log.w(TAG, "Could not decode the audio left at Stop: ${t.message}")
        null
    }

    private fun captureStartedWithRecognizerLocked(): Boolean =
        isCapturing && ((onlineRecognizer != null && onlineStream != null) || offlineRecognizer != null || voskRecognizer != null)

    fun release() {
        synchronized(recognizerLock) {
            releaseRecognizersLocked()
            loadedConfig = null
            loadedModel = null
            resetUtteranceState()
            _engineState.value = RecognizerState.Uninitialized
        }
    }

    /** Must hold [recognizerLock]. Frees whichever recognizer is loaded. */
    private fun releaseRecognizersLocked() {
        try {
            onlineStream?.release()
            onlineRecognizer?.release()
        } catch (t: Throwable) {
            Log.e(TAG, "Error releasing recognizer native pointers", t)
        }
        offlineRecognizer?.release()
        try { voskRecognizer?.close() } catch (t: Throwable) { Log.w(TAG, "Error closing Vosk recognizer: " + t.message) }
        try { voskModel?.close() } catch (t: Throwable) { Log.w(TAG, "Error closing Vosk model: " + t.message) }
        onlineStream = null
        onlineRecognizer = null
        offlineRecognizer = null
        voskRecognizer = null
        voskModel = null
    }
}
