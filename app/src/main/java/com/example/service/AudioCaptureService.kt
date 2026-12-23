package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.example.AppErrors
import com.example.ErrorKind
import com.example.logSpeech
import com.example.audio.AudioUtils
import com.example.audio.NoiseReducer
import com.example.audio.NoiseReduction
import com.example.asr.ModelManager
import com.example.asr.SpeechRecognizerEngine
import com.example.asr.SpeechValidator
import com.example.audio.StreamingResampler
import com.example.audio.VoiceIsolationProcessor
import com.example.data.AppDatabase
import com.example.data.SettingsRepository
import com.example.data.TranscriptEntity
import com.example.translate.LocalTranslatorEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What is being listened to. */
enum class CaptureSource { PHONE_AUDIO, MICROPHONE }

class AudioCaptureService : Service() {

    private val TAG = "AudioCaptureService"
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var captureJob: Job? = null
    // Counts captures, so a stop requested for an earlier capture never ends a newer one
    @Volatile private var captureGeneration = 0
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    // Unregistered before the projection is stopped, so our own stop doesn't run stopCapture() again
    private var projectionCallback: MediaProjection.Callback? = null
    private var audioRecord: AudioRecord? = null
    @Volatile private var isCapturing = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val pendingDrains = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var stopWhenDrained = false
    // Stopping with the newest id never cancels a Start that Android has accepted but not
    // delivered yet; plain stopSelf() does, and then the app is killed for not showing that
    // Start's notification
    private var lastStartId = 0

    // Audio Pre-processing: Voice isolation (IIR Biquad 150Hz - 3500Hz) & Noise Gate
    private val voiceIsolationProcessor = VoiceIsolationProcessor()
    @Volatile private var isVoiceIsolationActive = true
    @Volatile private var noiseGateLevel = 0f
    @Volatile private var isQuietVoiceBoostActive = true
    @Volatile private var noiseReductionLevel = NoiseReduction.DEFAULT
    @Volatile private var isDebugRecordingActive = false
    // "Open subtitles when starting": the floating window it opened closes again with every stop
    @Volatile private var isAutoOverlayEnabled = true
    private var settingsObserverJob: Job? = null

    companion object {
        const val ACTION_START_INTERNAL_CAPTURE = "com.example.action.START_INTERNAL_CAPTURE"
        const val ACTION_START_MIC_CAPTURE = "com.example.action.START_MIC_CAPTURE"
        const val ACTION_STOP_CAPTURE = "com.example.action.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_MEDIA_PROJECTION_DATA = "extra_media_projection_data"

        // Audio chunks waiting for the recognizer. One chunk is up to 4096 shorts read from
        // AudioRecord (~43 ms at 48 kHz stereo, ~256 ms at 16 kHz mono), so this holds
        // roughly 11-60 s of audio. When full, the oldest chunk is dropped to keep recent audio.
        const val AUDIO_BUFFER_CAPACITY = 256
        // At Stop: how long to wait for the audio thread to end, and for the recognizer to take
        // the audio captured before Stop (beyond that the rest is skipped)
        private const val AUDIO_THREAD_END_WAIT_MS = 3_000L
        private const val DRAIN_WAIT_MS = 5_000L

        // Nothing louder than this for a while means no sound arrives at all (about -66 dBFS)
        private const val SILENCE_PEAK = 0.0005f
        private const val SILENCE_WARNING_SAMPLES = 16_000 * 12

        // Global state for UI to observe
        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _liveAudioDb = MutableStateFlow(0f)
        val liveAudioDb: StateFlow<Float> = _liveAudioDb.asStateFlow()

        // Which source the running capture uses, or null when nothing is captured
        private val _captureSource = MutableStateFlow<CaptureSource?>(null)
        val captureSource: StateFlow<CaptureSource?> = _captureSource.asStateFlow()

        // True from Start until audio really is being listened to (the speech model may still load)
        private val _isPreparing = MutableStateFlow(false)
        val isPreparing: StateFlow<Boolean> = _isPreparing.asStateFlow()

        // True while capturing but only silence arrives (nothing plays, or the app blocks capture)
        private val _hearsNothing = MutableStateFlow(false)
        val hearsNothing: StateFlow<Boolean> = _hearsNothing.asStateFlow()

        // BUG 2 FIX: All shared singleton fields must be @Volatile to prevent instruction-reordering
        // NPE under concurrent access (e.g., Quick Settings tile + main app starting simultaneously).
        // Pattern mirrors AppDatabase.getInstance() which already does this correctly.
        @Volatile private var sharedModelManager: ModelManager? = null
        @Volatile private var sharedVoskModelStore: com.example.asr.VoskModelStore? = null
        // The noise remover is fetched at Start at most once per run, so a bad connection
        // doesn't slow every Start
        @Volatile private var triedDenoiserDownload = false
        @Volatile private var sharedSpeechEngine: SpeechRecognizerEngine? = null
        @Volatile private var sharedTranslatorEngine: LocalTranslatorEngine? = null

        fun getModelManager(context: Context): ModelManager {
            return sharedModelManager ?: synchronized(this) {
                sharedModelManager ?: ModelManager(context.applicationContext).also {
                    sharedModelManager = it
                }
            }
        }

        fun getVoskModelStore(context: Context): com.example.asr.VoskModelStore {
            return sharedVoskModelStore ?: synchronized(this) {
                sharedVoskModelStore ?: com.example.asr.VoskModelStore(context.applicationContext).also {
                    sharedVoskModelStore = it
                }
            }
        }

        fun getSpeechEngine(context: Context): SpeechRecognizerEngine {
            return sharedSpeechEngine ?: synchronized(this) {
                sharedSpeechEngine ?: SpeechRecognizerEngine(
                    context.applicationContext,
                    getModelManager(context),
                    getVoskModelStore(context)
                ).also {
                    sharedSpeechEngine = it
                }
            }
        }

        fun getTranslatorEngine(context: Context): LocalTranslatorEngine {
            return sharedTranslatorEngine ?: synchronized(this) {
                sharedTranslatorEngine ?: LocalTranslatorEngine(context.applicationContext).also {
                    sharedTranslatorEngine = it
                }
            }
        }

        /** Passes the saved recognition settings to the engines (used on the next Start). */
        fun applyRecognitionSettings(
            settings: com.example.data.AppSettings,
            speechEngine: SpeechRecognizerEngine,
            translatorEngine: LocalTranslatorEngine
        ) {
            speechEngine.silenceEndpointDelay = settings.silenceEndpointDelay
            speechEngine.maxUtteranceWindow = settings.maxUtteranceWindow
            speechEngine.noSpeechRestartDelay = settings.noSpeechRestartDelay
            speechEngine.minSentenceLength = settings.minSentenceLength
            speechEngine.singleCharacterMode = settings.singleCharacterMode
            speechEngine.joinSentencePieces = settings.isSentenceJoiningEnabled
            speechEngine.filterNoiseText = settings.isNoiseTextFilterEnabled
            speechEngine.isAntiFreezeWatchdogEnabled = settings.isAntiFreezeWatchdogEnabled
            translatorEngine.confidenceThreshold = settings.languageIdConfidence
        }

        private const val PIPELINE_TAG = "AudioCaptureService"
        private const val PARTIAL_DEBOUNCE_MS = 480L

        // Speech -> translation -> history runs for the whole process, not per capture. The last
        // sentence is flushed after the capture loop ends, and its translation finishes after
        // Stop; collectors tied to one capture were already cancelled by then, so it was lost.
        private val pipelineScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        private val pipelineStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        private val audioFeedScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        private val speechForwardingDispatcher = Dispatchers.Default.limitedParallelism(1)

        /**
         * Starts, once per process, forwarding recognized speech to the translator and saving
         * finished translations to history (also while the app is closed).
         */
        fun ensurePipeline(context: Context) {
            if (!pipelineStarted.compareAndSet(false, true)) return
            val appContext = context.applicationContext
            val speechEngine = getSpeechEngine(appContext)
            val translatorEngine = getTranslatorEngine(appContext)
            val transcriptDao = AppDatabase.getInstance(appContext).transcriptDao()

            // Partial drafts are throttled (~480 ms) and finals sent at once. The translator
            // queue keeps only the newest partial, so a slow translation never builds a backlog.
            pipelineScope.launch(speechForwardingDispatcher) {
                var lastPartialSentAtMs = 0L
                var delayedPartial: Job? = null
                var delayedPartialId = Long.MIN_VALUE
                fun sendPartial(partial: com.example.asr.AsrUtteranceEvent.Partial) {
                    lastPartialSentAtMs = SystemClock.elapsedRealtime()
                    logSpeech(PIPELINE_TAG) { "Forwarding throttled partial draft (epoch=${partial.utteranceId}) to translator: \"${partial.text}\"" }
                    translatorEngine.translateText(partial.text, isFinal = false, utteranceId = partial.utteranceId, languageHint = partial.language)
                }
                speechEngine.utteranceFlow.collect { event ->
                    // One bad event must not stop this collector: it runs once per process
                    try {
                        when (event) {
                            is com.example.asr.AsrUtteranceEvent.Partial -> {
                                if (SpeechValidator.isGenuineSpeech(event.text)) {
                                    delayedPartial?.cancel()
                                    val waitMs = PARTIAL_DEBOUNCE_MS - (SystemClock.elapsedRealtime() - lastPartialSentAtMs)
                                    if (waitMs <= 0) {
                                        sendPartial(event)
                                    } else {
                                        delayedPartialId = event.utteranceId
                                        delayedPartial = launch {
                                            delay(waitMs)
                                            try {
                                                sendPartial(event)
                                            } catch (e: Exception) {
                                                Log.e(PIPELINE_TAG, "Could not forward a draft to the translator", e)
                                            }
                                        }
                                    }
                                }
                            }
                            is com.example.asr.AsrUtteranceEvent.Final -> {
                                if (delayedPartialId <= event.utteranceId) delayedPartial?.cancel()
                                if (SpeechValidator.isGenuineSpeech(event.text) && speechEngine.isConfirmedAsrEvent(event.text)) {
                                    logSpeech(PIPELINE_TAG) { "Forwarding confirmed Final utterance (epoch=${event.utteranceId}) to translator: \"${event.text}\"" }
                                    translatorEngine.translateText(event.text, isFinal = true, utteranceId = event.utteranceId, languageHint = event.language)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(PIPELINE_TAG, "Could not forward speech to the translator", e)
                    }
                }
            }

            // Only committed final translations of confirmed speech are saved, never drafts
            pipelineScope.launch(Dispatchers.IO) {
                translatorEngine.translationFlow.collect { result ->
                    if (result.isFinal &&
                        result.status.isTranslation &&
                        SpeechValidator.isGenuineSpeech(result.originalText) &&
                        SpeechValidator.isGenuineSpeech(result.translatedText) &&
                        speechEngine.isConfirmedAsrEvent(result.originalText)
                    ) {
                        try {
                            transcriptDao.insert(
                                TranscriptEntity(
                                    originalText = result.originalText,
                                    translatedText = result.translatedText,
                                    sourceLanguage = result.sourceLangCode,
                                    targetLanguage = result.targetLangCode,
                                    timestamp = result.timestamp
                                )
                            )
                        } catch (e: Exception) {
                            Log.w(PIPELINE_TAG, "Failed inserting transcript in background: ${e.message}")
                            AppErrors.show(ErrorKind.STORAGE, "Subtitles can't be saved to history. The phone's storage may be full.")
                        }
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val settingsRepo = SettingsRepository(this)
        val speechEngine = getSpeechEngine(this)
        val translatorEngine = getTranslatorEngine(this)
        ensurePipeline(this)

        settingsObserverJob?.cancel()
        settingsObserverJob = serviceScope.launch {
            settingsRepo.applyTunedDefaultsOnce()
            settingsRepo.settingsFlow.collect { settings ->
                applyAudioSettings(settings)
                applyRecognitionSettings(settings, speechEngine, translatorEngine)
            }
        }
    }

    private fun applyAudioSettings(settings: com.example.data.AppSettings) {
        isVoiceIsolationActive = settings.isVoiceIsolationEnabled
        isQuietVoiceBoostActive = settings.isQuietVoiceBoostEnabled
        noiseReductionLevel = NoiseReduction.fromCode(settings.noiseReduction)
        isDebugRecordingActive = settings.isDebugAudioRecordingEnabled
        noiseGateLevel = settings.noiseGateThreshold
        isAutoOverlayEnabled = settings.isAutoOverlayEnabled
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val action = intent?.action
        if (action == null) {
            // System restart with a null intent: the MediaProjection token is gone, so don't idle
            stopSelf(startId)
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_STOP_CAPTURE -> {
                Log.d(TAG, "Stop capture requested via intent")
                stopCapture()
                return START_NOT_STICKY
            }

            ACTION_START_INTERNAL_CAPTURE -> {
                if (isCapturing) return ignoreStart()
                // Android 14 requirement: Promote to foreground service of type MEDIA_PROJECTION FIRST
                startForegroundWithMediaProjection()

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, android.app.Activity.RESULT_OK)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA, Intent::class.java)
                        ?: intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA)
                        ?: @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                val projection = try {
                    resultData?.let { getSystemService(MediaProjectionManager::class.java)?.getMediaProjection(resultCode, it) }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to get MediaProjection token: ${e.message}", e)
                    null
                }

                if (projection == null) {
                    failCapture("Couldn't listen to phone audio", "Android didn't allow capturing the phone's audio. Press Start and choose to share the entire screen.")
                    return START_NOT_STICKY
                }

                mediaProjection = projection

                startInternalPlaybackCaptureWithProjection(projection)
            }

            ACTION_START_MIC_CAPTURE -> {
                // BUG 6 FIX: Use FOREGROUND_SERVICE_TYPE_MICROPHONE for mic capture,
                // NOT FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION (throws SecurityException on Android 14+)
                if (isCapturing) return ignoreStart()
                startForegroundForMic()
                startMicrophoneCapture()
            }
        }

        return START_STICKY
    }

    /** Android still wants startForeground() for this start: repeat the running capture's own. */
    private fun ignoreStart(): Int {
        Log.w(TAG, "Start ignored: a capture is already running")
        if (_captureSource.value == CaptureSource.MICROPHONE) startForegroundForMic() else startForegroundWithMediaProjection()
        return START_STICKY
    }

    /** Shows why a capture can't start or go on, and ends it. */
    private fun failCapture(title: String, message: String, cause: Throwable? = null) {
        Log.e(TAG, message, cause)
        AppErrors.report(this, ErrorKind.CAPTURE, title, message)
        stopCapture()
    }

    private fun startForegroundWithMediaProjection() {
        startForeground(
            NotificationHelper.NOTIFICATION_CAPTURE_ID,
            NotificationHelper.buildCaptureNotification(this, _captureSource.value ?: CaptureSource.PHONE_AUDIO),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
        _isServiceRunning.value = true

        // Requirement 2: Acquire PARTIAL_WAKE_LOCK to prevent battery optimizer from killing ASR during gaming/video sessions
        acquireWakeLock()
    }

    /**
     * BUG 6 FIX: Mic capture must declare FOREGROUND_SERVICE_TYPE_MICROPHONE, NOT
     * FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION. Android 14+ enforces strict type matching
     * and throws SecurityException when the declared type doesn't match actual usage.
     */
    private fun startForegroundForMic() {
        val notification = NotificationHelper.buildCaptureNotification(this, _captureSource.value ?: CaptureSource.MICROPHONE)
        // The microphone type exists from Android 11; Android 10 needs no type for the mic
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NotificationHelper.NOTIFICATION_CAPTURE_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NotificationHelper.NOTIFICATION_CAPTURE_ID, notification)
        }
        _isServiceRunning.value = true
        acquireWakeLock()
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            try {
                val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "LiveSub::AudioCaptureWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                    acquire(24 * 60 * 60 * 1000L) // 24-hour safeguard timeout
                    Log.i(TAG, "PARTIAL_WAKE_LOCK acquired for background audio capture & ASR")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to acquire PARTIAL_WAKE_LOCK: ${e.message}")
            }
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
                Log.i(TAG, "PARTIAL_WAKE_LOCK released")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing WakeLock: ${e.message}")
        } finally {
            wakeLock = null
        }
    }

    private fun startInternalPlaybackCaptureWithProjection(projection: MediaProjection) {
        try {
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    super.onStop()
                    // Newer Android versions do this when the screen locks
                    failCapture("Subtitles stopped", "Android ended the audio capture. This happens when the screen locks, another app captures the screen, or you stop the sharing. Press Start to go on.")
                }
            }
            projectionCallback = callback
            projection.registerCallback(callback, null)

            // Setup AudioPlaybackCaptureConfiguration with USAGE_MEDIA, USAGE_GAME, USAGE_UNKNOWN
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            // Try standard sample rates (48000 Hz, fallback to 44100 Hz, fallback to 16000 Hz)
            val sampleRates = intArrayOf(48000, 44100, 16000)
            var selectedRecord: AudioRecord? = null
            var selectedRate = 48000
            val channelConfig = AudioFormat.CHANNEL_IN_STEREO
            val encoding = AudioFormat.ENCODING_PCM_16BIT

            for (rate in sampleRates) {
                val minBuf = AudioRecord.getMinBufferSize(rate, channelConfig, encoding)
                if (minBuf > 0) {
                    val bufferSize = (minBuf * 2).coerceAtLeast(4096)
                    try {
                        val record = AudioRecord.Builder()
                            .setAudioPlaybackCaptureConfig(captureConfig)
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setEncoding(encoding)
                                    .setSampleRate(rate)
                                    .setChannelMask(channelConfig)
                                    .build()
                            )
                            .setBufferSizeInBytes(bufferSize)
                            .build()

                        if (record.state == AudioRecord.STATE_INITIALIZED) {
                            selectedRecord = record
                            selectedRate = rate
                            Log.i(TAG, "AudioRecord successfully initialized at $rate Hz, buffer: $bufferSize")
                            break
                        } else {
                            record.release()
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed creating AudioRecord for rate $rate: ${e.message}")
                    }
                }
            }

            if (selectedRecord == null || selectedRecord.state != AudioRecord.STATE_INITIALIZED) {
                failCapture("Couldn't listen to phone audio", "This phone refused to record its own audio. Close other apps that record, then press Start again.")
                return
            }

            audioRecord = selectedRecord
            startAudioReadingLoop(selectedRecord, selectedRate, isStereo = true)

        } catch (e: Exception) {
            failCapture("Couldn't listen to phone audio", "Capturing the phone's audio failed (${e.localizedMessage}). Press Start to try again.", e)
        }
    }

    private fun startMicrophoneCapture() {
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.RECORD_AUDIO
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            failCapture("Microphone not allowed", "LiveSub needs the microphone permission to listen. Press Start to allow it.")
            return
        }

        try {
            val sampleRate = 16000
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
            val bufferSize = (minBuf * 2).coerceAtLeast(2048)

            @android.annotation.SuppressLint("MissingPermission")
            val record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                encoding,
                bufferSize
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                failCapture("Couldn't use the microphone", "The microphone couldn't be opened. Another app may be using it. Close it, then press Start again.")
                return
            }

            audioRecord = record
            startAudioReadingLoop(record, sampleRate, isStereo = false)

        } catch (e: Exception) {
            failCapture("Couldn't use the microphone", "The microphone couldn't be started (${e.localizedMessage}). Press Start to try again.", e)
        }
    }

    private fun startAudioReadingLoop(
        record: AudioRecord,
        sampleRate: Int,
        isStereo: Boolean
    ) {
        val speechEngine = getSpeechEngine(this)
        val translatorEngine = getTranslatorEngine(this)
        val settingsRepo = SettingsRepository(this)
        // Translation and history saving run in the process-wide pipeline (see ensurePipeline)
        ensurePipeline(this)

        isCapturing = true
        stopWhenDrained = false
        _captureSource.value = if (isStereo) CaptureSource.PHONE_AUDIO else CaptureSource.MICROPHONE
        _isPreparing.value = true
        _hearsNothing.value = false
        AppErrors.clear(ErrorKind.CAPTURE, ErrorKind.TRANSLATION)
        val generation = ++captureGeneration
        captureJob?.cancel()

        captureJob = serviceScope.launch(Dispatchers.Default) {
            // Apply the saved endpoint settings before the recognizer is built; the settings
            // observer in onCreate() may not have delivered its first value yet.
            settingsRepo.applyTunedDefaultsOnce()
            settingsRepo.settingsFlow.first().let {
                applyAudioSettings(it)
                applyRecognitionSettings(it, speechEngine, translatorEngine)
            }

            if (pendingDrains.get() > 0) Log.i(TAG, "Start: waiting for the previous capture to finish its last speech")
            while (pendingDrains.get() > 0 && isActive) {
                delay(50)
            }

            // Accuracy-mode models can be locked to the chosen spoken language
            speechEngine.spokenLanguageHint = translatorEngine.sourceLanguage.value.takeUnless { it.isAutoDetect }?.code

            // Await speechEngine.initEngine() completion before calling record.startRecording().
            // initEngine() is single-flight and returns at once if the selected model is already loaded.
            Log.i(TAG, "Initializing Sherpa-ONNX speech engine on background dispatcher before audio capture...")
            val isEngineReady = speechEngine.initEngine()
            if (!isEngineReady) {
                // The engine has shown the reason
                try {
                    record.stop()
                    record.release()
                } catch (_: Exception) {}
                audioRecord = null
                isCapturing = false
                mainHandler.post { if (captureGeneration == generation) stopCapture() }
                return@launch
            }
            translatorEngine.beginCapture(speechEngine.heardLanguages)

            // Background noise removal, the first clean-up step (see NoiseReducer). Used and
            // released by the audio thread below; null = audio is used as it is.
            val noiseReducer = createNoiseReducer()
            if (!isActive || captureGeneration != generation) {
                // Stopped while loading: stopCapture() has already released the recording
                noiseReducer?.release()
                return@launch
            }

            // Dedicated High-Priority Audio Buffer:
            // Push raw PCM chunks immediately into a buffered Kotlin Channel<FloatArray>(capacity = AUDIO_BUFFER_CAPACITY).
            // The audio read loop runs on a dedicated high-priority thread (THREAD_PRIORITY_URGENT_AUDIO)
            // and never waits on decoding, translation, or locks.
            val audioBufferChannel = kotlinx.coroutines.channels.Channel<FloatArray>(capacity = AUDIO_BUFFER_CAPACITY)
            var droppedAudioChunks = 0L

            // From here on audio is fed to the recognizer; it must not be rebuilt or released
            // until this capture ends (see SpeechRecognizerEngine.initEngine).
            speechEngine.beginCapture()

            // Consumer coroutine: pulls audio buffers and feeds to SpeechRecognizerEngine. After
            // Stop it still feeds what was captured before it (the channel is closed then, so it
            // ends there), unless a new capture has started meanwhile.
            val decodingConsumerJob = audioFeedScope.launch {
                for (chunk in audioBufferChannel) {
                    if (!isActive || captureGeneration != generation) break
                    speechEngine.feedAudioSamples(chunk)
                }
            }

            val audioCaptureThread = kotlin.concurrent.thread(
                name = "AudioCaptureThread",
                priority = Thread.MAX_PRIORITY,
                start = false
            ) {
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed setting urgent audio thread priority: ${e.message}")
                }

                val shortBuffer = ShortArray(4096)
                // One resampler per capture: it carries filter state across buffers
                val resampler = StreamingResampler(inRate = sampleRate, outRate = 16000)
                voiceIsolationProcessor.reset()
                // Developer option: save what the speech engine receives (files/debug/asr_input.wav)
                val debugRecorder = if (isDebugRecordingActive) {
                    try {
                        val dir = java.io.File(filesDir, "debug").apply { mkdirs() }
                        com.example.audio.WavRecorder(java.io.File(dir, "asr_input.wav")).also {
                            Log.i(TAG, "Recording recognizer input to ${dir.absolutePath}/asr_input.wav")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not start debug recording: ${e.message}")
                        null
                    }
                } else null
                // Input level statistics, logged every 5 seconds
                var statRawSamples = 0
                var statSentSamples = 0
                var statRawSq = 0.0
                var statSentSq = 0.0
                var statPeak = 0f
                var statClipped = 0
                var silentSamples = 0
                try {
                    record.startRecording()
                    _isPreparing.value = false
                    Log.i(TAG, "Audio capture loop started successfully on dedicated thread with initialized ASR engine")

                    while (isCapturing && isActive) {
                        val readShorts = record.read(shortBuffer, 0, shortBuffer.size)
                        if (readShorts < 0) {
                            // ERROR_DEAD_OBJECT (audio service restarted), ERROR_INVALID_OPERATION, ...:
                            // the recording can't continue, and reading again at once would spin
                            // at audio priority. After Stop this is the normal way out (record released).
                            if (isCapturing && isActive) {
                                reportInterrupted("error $readShorts")
                            }
                            break
                        }
                        if (readShorts > 0) {
                            // Downmix stereo to mono floats, then resample to 16 kHz with anti-aliasing
                            val floatSamples = resampler.process(
                                AudioUtils.toMonoFloats(shortBuffer, readShorts, isStereo)
                            )
                            if (floatSamples.isEmpty()) continue
                            var chunkPeak = 0f
                            for (raw in floatSamples) {
                                statRawSq += raw * raw
                                if (kotlin.math.abs(raw) > chunkPeak) chunkPeak = kotlin.math.abs(raw)
                            }
                            if (chunkPeak > statPeak) statPeak = chunkPeak
                            silentSamples = if (chunkPeak > SILENCE_PEAK) 0 else minOf(silentSamples + floatSamples.size, SILENCE_WARNING_SAMPLES)
                            _hearsNothing.value = silentSamples >= SILENCE_WARNING_SAMPLES
                            statRawSamples += floatSamples.size

                            // First: remove background noise, so the boost below lifts the voice and
                            // not the noise. It works in 16 ms steps and may hold back a few samples.
                            val cleanedSamples = noiseReducer?.process(floatSamples, noiseReductionLevel) ?: floatSamples

                            // Optional rumble filter, quiet-voice boost and noise gate (see VoiceIsolationProcessor)
                            val processedSamples = if (cleanedSamples.isEmpty()) cleanedSamples else voiceIsolationProcessor.process(
                                input = cleanedSamples,
                                noiseGateThreshold = noiseGateLevel,
                                isFilterEnabled = isVoiceIsolationActive,
                                boostQuietVoices = isQuietVoiceBoostActive
                            )

                            // Non-blocking push. If the recognizer has fallen behind and the buffer is full,
                            // drop the oldest chunk so the newest audio is kept, and count the drop.
                            if (processedSamples.isNotEmpty() && !audioBufferChannel.trySend(processedSamples).isSuccess) {
                                audioBufferChannel.tryReceive()
                                audioBufferChannel.trySend(processedSamples)
                                droppedAudioChunks++
                                if (droppedAudioChunks == 1L || droppedAudioChunks % 50L == 0L) {
                                    Log.w(TAG, "Audio buffer full: dropped $droppedAudioChunks oldest chunk(s) so far; recognizer is falling behind")
                                }
                            }

                            if (processedSamples.isNotEmpty()) debugRecorder?.write(processedSamples)
                            for (sent in processedSamples) {
                                statSentSq += sent * sent
                                if (kotlin.math.abs(sent) >= 0.98f) statClipped++
                            }
                            statSentSamples += processedSamples.size
                            if (statRawSamples >= 16000 * 5) {
                                fun dbfs(sq: Double, count: Int) = if (sq <= 0.0 || count == 0) -120.0 else 10 * kotlin.math.log10(sq / count)
                                // How much quieter the noise remover made the audio, and its cost
                                val noiseStats = noiseReducer?.takeStats()
                                val noiseText = if (noiseStats == null || noiseReductionLevel == NoiseReduction.OFF) "off"
                                    else String.format(java.util.Locale.US, "%s %.1f dB, %.1f ms per s",
                                        noiseReductionLevel.label, noiseStats.reductionDb, noiseStats.msPerSecond)
                                Log.i(TAG, String.format(java.util.Locale.US,
                                    "Input level (5 s): captured %.1f dBFS (peak %.1f), noise removal %s, sent to recognizer %.1f dBFS, clipped %.2f%%, dropped chunks %d",
                                    dbfs(statRawSq, statRawSamples),
                                    if (statPeak > 0f) 20 * kotlin.math.log10(statPeak.toDouble()) else -120.0,
                                    noiseText,
                                    dbfs(statSentSq, statSentSamples),
                                    if (statSentSamples > 0) 100.0 * statClipped / statSentSamples else 0.0,
                                    droppedAudioChunks))
                                statRawSamples = 0; statSentSamples = 0; statRawSq = 0.0; statSentSq = 0.0; statPeak = 0f; statClipped = 0
                            }

                            // Calculate RMS dB for UI visualizer
                            if (processedSamples.isNotEmpty()) {
                                _liveAudioDb.value = AudioUtils.calculateDbLevel(processedSamples)
                            }
                        }
                    }
                } catch (e: Exception) {
                    // A Stop during start-up releases the recording under this thread
                    if (isCapturing && captureGeneration == generation) reportInterrupted(e.localizedMessage ?: e.javaClass.simpleName)
                    Log.w(TAG, "Audio reading loop ended: ${e.message}")
                } finally {
                    try {
                        record.stop()
                        record.release()
                    } catch (_: Exception) {}
                    try { debugRecorder?.close() } catch (_: Exception) {}
                    noiseReducer?.release()
                    // The last speech is flushed once the consumer has fed everything (below)
                    audioBufferChannel.close()
                    _liveAudioDb.value = 0f
                }
            }

            pendingDrains.incrementAndGet()
            audioCaptureThread.start()

            try {
                // Keep the captureJob coroutine active while capturing
                while (isCapturing && isActive && audioCaptureThread.isAlive) {
                    kotlinx.coroutines.delay(200)
                }
                if (isCapturing && isActive) {
                    // The audio thread ended by itself (read error or exception): end this capture
                    // the way Stop does, instead of staying "running" with no audio and a wake lock
                    Log.w(TAG, "Audio thread ended unexpectedly; stopping capture")
                    mainHandler.post {
                        if (captureGeneration == generation && isCapturing) stopCapture()
                    }
                }
            } finally {
                audioCaptureThread.interrupt()
                // End the capture in order, also when Stop cancelled this job: the audio thread
                // closes the channel, the consumer feeds the audio captured before Stop, then the
                // last sentence is flushed, and only then is the engine told the capture ended.
                // (Flushing from the audio thread while the consumer was still feeding let a
                // chunk in after the flush, into the next capture.) The flush can wait for the
                // model, so it runs on an IO thread.
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        try {
                            audioCaptureThread.join(AUDIO_THREAD_END_WAIT_MS)
                        } catch (_: InterruptedException) {
                        }
                        // Normally already closed by the audio thread; closing again does nothing
                        audioBufferChannel.close()
                        if (withTimeoutOrNull(DRAIN_WAIT_MS) { decodingConsumerJob.join() } == null) {
                            Log.w(TAG, "Recognizer still busy with audio from before Stop; skipping the rest")
                            decodingConsumerJob.cancelAndJoin()
                        }
                        // Must not throw out of this cleanup
                        try {
                            speechEngine.flushCurrentSegment()
                        } catch (t: Throwable) {
                            Log.e(TAG, "Could not flush the last speech", t)
                        }
                        speechEngine.endCapture()
                        if (droppedAudioChunks > 0) {
                            Log.w(TAG, "Capture ended with $droppedAudioChunks dropped audio chunk(s)")
                        }
                    }
                } finally {
                    pendingDrains.decrementAndGet()
                    mainHandler.post { onDrainFinished() }
                }
            }
        }
    }

    private fun stopServiceWhenDrained() {
        if (pendingDrains.get() > 0) {
            stopWhenDrained = true
            Log.i(TAG, "Stop: finishing the speech captured before Stop, then stopping the service")
            return
        }
        releaseWakeLock()
        stopSelf(lastStartId)
    }

    private fun reportInterrupted(reason: String) {
        Log.e(TAG, "Audio capture interrupted: $reason")
        AppErrors.report(this, ErrorKind.CAPTURE, "Subtitles stopped", "Listening was interrupted ($reason). Press Start to go on.")
    }

    private fun onDrainFinished() {
        if (stopWhenDrained && pendingDrains.get() == 0 && !isCapturing) {
            stopWhenDrained = false
            releaseWakeLock()
            stopSelf(lastStartId)
        }
    }

    /**
     * Loads the noise remover for this capture, fetching its 0.5 MB model first if needed.
     * Returns null when its model is missing or can't be loaded; the audio is then used as it
     * is. Loaded also while noise removal is off, so it can be switched on during the capture.
     */
    private suspend fun createNoiseReducer(): NoiseReducer? {
        val modelManager = getModelManager(this)
        if (!modelManager.isDenoiserAllowed()) {
            Log.w(TAG, "Noise removal is off: it crashed on this phone before")
            return null
        }
        if (!modelManager.isDenoiserInstalled() && !triedDenoiserDownload && noiseReductionLevel != NoiseReduction.OFF) {
            triedDenoiserDownload = true
            try {
                withContext(Dispatchers.IO) { modelManager.ensureDenoiserInstalled() }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Noise remover download failed; starting without it: ${e.message}")
            }
        }
        if (!modelManager.isDenoiserInstalled()) return null
        return try {
            // A crash while loading turns noise removal off on the next start (see ModelManager)
            modelManager.beginDenoiserLoad()
            try {
                NoiseReducer.loadGtcrn(modelManager.denoiserModelFile())
            } finally {
                modelManager.endDenoiserLoad()
            }.also { Log.i(TAG, "Noise removal ready (${noiseReductionLevel.label})") }
        } catch (t: Throwable) {
            Log.e(TAG, "Could not load the noise remover; starting without it", t)
            null
        }
    }

    private fun stopCapture(calledFromDestroy: Boolean = false) {
        isCapturing = false
        captureJob?.cancel()
        captureJob = null

        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        try {
            projectionCallback?.let { mediaProjection?.unregisterCallback(it) }
            mediaProjection?.stop()
        } catch (_: Exception) {}
        mediaProjection = null
        projectionCallback = null

        _liveAudioDb.value = 0f
        _isServiceRunning.value = false
        _captureSource.value = null
        _isPreparing.value = false
        _hearsNothing.value = false

        // The floating window that Start opened closes with every kind of stop: the app's Stop,
        // the notification, the tile, a failed start, or the audio ending by itself. Asked
        // while still a foreground service, so the start is never refused as a background start.
        // Not from onDestroy: it comes seconds after Stop, when the window may be open again.
        if (!calledFromDestroy && isAutoOverlayEnabled && com.example.overlay.FloatingSubtitleService.isOverlayActive.value) {
            try {
                startService(Intent(this, com.example.overlay.FloatingSubtitleService::class.java).apply {
                    action = com.example.overlay.FloatingSubtitleService.ACTION_STOP_OVERLAY
                })
            } catch (e: Exception) {
                Log.w(TAG, "Could not close the floating window: ${e.message}")
            }
        }

        stopForeground(STOP_FOREGROUND_REMOVE)

        // BUG 12 FIX: Stop the service so it doesn't linger as an invisible background service.
        // Guard against double-call when invoked from onDestroy() (Android already handles teardown).
        if (calledFromDestroy) {
            releaseWakeLock()
        } else {
            stopServiceWhenDrained()
        }
    }

    override fun onDestroy() {
        stopCapture(calledFromDestroy = true)
        serviceScope.cancel()
        super.onDestroy()
    }
}
