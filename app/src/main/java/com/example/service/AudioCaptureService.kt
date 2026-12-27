package com.example.service

import android.Manifest
import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.IntentCompat
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.audio.AudioCleanUp
import com.example.audio.AudioInput
import com.example.audio.AudioReader
import com.example.audio.NoiseReduction
import com.example.data.AppSettings
import com.example.data.SettingsRepository
import com.example.i18n.uiText
import com.example.overlay.FloatingSubtitleService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Listens to the phone's sound or the microphone, in the foreground, and feeds it to the speech
 * engine. What is recognized goes on through [SpeechPipeline].
 */
class AudioCaptureService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private val settingsRepository by lazy { SettingsRepository(this) }
    private val speechEngine by lazy { SharedEngines.speech(this) }
    private val translator by lazy { SharedEngines.translator(this) }

    @Volatile private var isCapturing = false
    private var captureJob: Job? = null
    // Counts captures, so a stop requested for an earlier capture never ends a newer one
    @Volatile private var captureGeneration = 0
    private var audioInput: AudioInput? = null
    private var mediaProjection: MediaProjection? = null
    // Unregistered before the projection is stopped, so our own stop doesn't run stopCapture() again
    private var projectionCallback: MediaProjection.Callback? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // Captures that were stopped but still finish their last speech
    private val pendingDrains = AtomicInteger(0)
    @Volatile private var stopWhenDrained = false
    // Stopping with the newest id never cancels a Start that Android has accepted but not
    // delivered yet; plain stopSelf() does, and then the app is killed for not showing that
    // Start's notification
    private var lastStartId = 0

    @Volatile private var cleanUp = AudioCleanUp()
    @Volatile private var isDebugRecordingOn = false
    // "Open subtitles when starting": the floating window it opened closes again with every stop
    @Volatile private var isAutoOverlayEnabled = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SpeechPipeline.ensureStarted(this)
        serviceScope.launch {
            settingsRepository.applyTunedDefaultsOnce()
            settingsRepository.settingsFlow.collect(::applySettings)
        }
    }

    private fun applySettings(settings: AppSettings) {
        cleanUp = AudioCleanUp(
            NoiseReduction.fromCode(settings.noiseReduction), settings.isVoiceIsolationEnabled,
            settings.isQuietVoiceBoostEnabled, settings.noiseGateThreshold
        )
        isDebugRecordingOn = settings.isDebugAudioRecordingEnabled
        isAutoOverlayEnabled = settings.isAutoOverlayEnabled
        SharedEngines.applySettings(this, settings)
    }

    // ---- Start ----

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val source = when (intent?.action) {
            ACTION_START_INTERNAL_CAPTURE -> CaptureSource.PHONE_AUDIO
            ACTION_START_MIC_CAPTURE -> CaptureSource.MICROPHONE
            ACTION_STOP_CAPTURE -> {
                stopCapture()
                return START_NOT_STICKY
            }
            else -> {
                // System restart with a null intent: the MediaProjection token is gone, so don't idle
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        // Android wants startForeground() for every start, also one that is ignored because a
        // capture is already running (which then keeps its own type)
        val isIgnored = isCapturing
        showInForeground(CaptureState.source.value ?: source)
        if (isIgnored) {
            Log.w(TAG, "Start ignored: a capture is already running")
            return START_STICKY
        }
        val input = if (source == CaptureSource.PHONE_AUDIO) openPhoneAudio(intent) else openMicrophone()
        if (input == null) return START_NOT_STICKY
        startListening(input, source)
        return START_STICKY
    }

    /** Android 14 throws when the declared type isn't what is really used, or comes after the projection. */
    private fun showInForeground(source: CaptureSource) {
        val notification = NotificationHelper.buildCaptureNotification(this, source)
        if (source == CaptureSource.PHONE_AUDIO) {
            startForeground(NotificationHelper.NOTIFICATION_CAPTURE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NotificationHelper.NOTIFICATION_CAPTURE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            // The microphone type exists from Android 11; Android 10 needs no type for the mic
            startForeground(NotificationHelper.NOTIFICATION_CAPTURE_ID, notification)
        }
        CaptureState.running.value = true
        acquireWakeLock()
    }

    /** The phone's sound, or null after showing why there is none. */
    private fun openPhoneAudio(intent: Intent): AudioInput? {
        try {
            val projection = projectionFrom(intent)
            if (projection == null) {
                failCapture(uiText(R.string.error_phone_audio_title), uiText(R.string.error_phone_audio_denied))
                return null
            }
            mediaProjection = projection
            projectionCallback = object : MediaProjection.Callback() {
                // Newer Android versions do this when the screen locks
                override fun onStop() = failCapture(uiText(R.string.error_stopped_title), uiText(R.string.error_capture_ended))
            }.also { projection.registerCallback(it, null) }
            AudioInput.openPhoneAudio(projection)?.let { return it }
            failCapture(uiText(R.string.error_phone_audio_title), uiText(R.string.error_phone_audio_refused))
        } catch (e: Exception) {
            failCapture(uiText(R.string.error_phone_audio_title), uiText(R.string.error_phone_audio_failed, e.localizedMessage), e)
        }
        return null
    }

    private fun projectionFrom(intent: Intent): MediaProjection? {
        val permission = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java) ?: return null
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_OK)
        return try {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(resultCode, permission)
        } catch (e: Exception) {
            Log.e(TAG, "Android refused the screen capture permission", e)
            null
        }
    }

    /** The microphone, or null after showing why it can't be used. */
    private fun openMicrophone(): AudioInput? {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            failCapture(uiText(R.string.error_mic_permission_title), uiText(R.string.error_mic_permission))
            return null
        }
        try {
            AudioInput.openMicrophone()?.let { return it }
            failCapture(uiText(R.string.error_mic_title), uiText(R.string.error_mic_busy))
        } catch (e: Exception) {
            failCapture(uiText(R.string.error_mic_title), uiText(R.string.error_mic_failed, e.localizedMessage), e)
        }
        return null
    }

    // ---- Listening ----

    private fun startListening(input: AudioInput, source: CaptureSource) {
        audioInput = input
        isCapturing = true
        stopWhenDrained = false
        CaptureState.currentSource.value = source
        CaptureState.preparing.value = true
        CaptureState.silent.value = false
        AppErrors.clear(ErrorKind.CAPTURE, ErrorKind.TRANSLATION)
        val generation = ++captureGeneration
        captureJob?.cancel()
        captureJob = serviceScope.launch {
            if (!prepareEngine()) {
                // The engine has shown the reason
                stopFromBackground(generation)
                return@launch
            }
            // Loaded also while noise removal is off, so it can be switched on during the capture
            val noiseReducer = NoiseReducerLoader.load(SharedEngines.models(this@AudioCaptureService), cleanUp.noiseReduction != NoiseReduction.OFF)
            if (!isActive || captureGeneration != generation) {
                // Stopped while loading: stopCapture() has already released the recording
                noiseReducer?.release()
                return@launch
            }
            val job = this
            listen(generation, AudioReader(
                input, noiseReducer, cleanUp = { cleanUp },
                debugFile = if (isDebugRecordingOn) File(filesDir, "debug/asr_input.wav") else null,
                isWanted = { isCapturing && job.isActive && captureGeneration == generation },
                onStarted = { CaptureState.preparing.value = false },
                onSilence = { CaptureState.silent.value = it },
                onLevel = { CaptureState.level.value = it },
                onInterrupted = { reason ->
                    AppErrors.report(this@AudioCaptureService, ErrorKind.CAPTURE, uiText(R.string.error_stopped_title), uiText(R.string.error_interrupted, reason))
                }
            ))
        }
    }

    /** Loads the speech model with the newest settings. False if that failed. */
    private suspend fun prepareEngine(): Boolean {
        // The settings collector in onCreate() may not have delivered its first value yet
        settingsRepository.applyTunedDefaultsOnce()
        applySettings(settingsRepository.settingsFlow.first())
        // The previous capture still finishes its last speech
        while (pendingDrains.get() > 0) delay(50)
        speechEngine.spokenLanguageHint = translator.sourceLanguage.value.takeUnless { it.isAutoDetect }?.code
        if (!speechEngine.initEngine()) return false
        translator.beginCapture(speechEngine.heardLanguages)
        return true
    }

    /** Runs until the capture is stopped or the recording ends by itself. */
    private suspend fun listen(generation: Int, reader: AudioReader) {
        speechEngine.beginCapture()
        // Not part of the capture job: after Stop it still feeds what was captured before it (the
        // chunks end there), unless a new capture has started meanwhile
        val feeding = feedScope.launch {
            for (chunk in reader.chunks) {
                if (!isActive || captureGeneration != generation) break
                speechEngine.feedAudioSamples(chunk)
            }
        }
        pendingDrains.incrementAndGet()
        reader.start()
        try {
            while (isCapturing && reader.isRunning) delay(200)
            // Ended by itself: stop the way Stop does, instead of staying "running" with no audio
            if (isCapturing) stopFromBackground(generation)
        } finally {
            try {
                withContext(NonCancellable + Dispatchers.IO) { finishSpeech(reader, feeding) }
            } finally {
                pendingDrains.decrementAndGet()
                mainHandler.post { onDrainFinished() }
            }
        }
    }

    /**
     * Ends a capture in order: the reader closes its chunks, the audio captured before Stop is fed,
     * the last sentence is flushed, and only then is the engine told the capture ended. (Flushing
     * while audio was still being fed let a chunk in after the flush, into the next capture.)
     */
    private suspend fun finishSpeech(reader: AudioReader, feeding: Job) {
        reader.stop(AUDIO_THREAD_END_WAIT_MS)
        if (withTimeoutOrNull(DRAIN_WAIT_MS) { feeding.join() } == null) {
            Log.w(TAG, "Recognizer still busy with audio from before Stop; skipping the rest")
            feeding.cancelAndJoin()
        }
        try {
            speechEngine.flushCurrentSegment()
        } catch (t: Throwable) {
            Log.e(TAG, "Could not flush the last speech", t)
        }
        speechEngine.endCapture()
        if (reader.droppedChunks > 0) Log.w(TAG, "Capture ended with ${reader.droppedChunks} dropped audio chunk(s)")
    }

    // ---- Stop ----

    /** Shows why a capture can't start or go on, and ends it. */
    private fun failCapture(title: String, message: String, cause: Throwable? = null) {
        Log.e(TAG, message, cause)
        AppErrors.report(this, ErrorKind.CAPTURE, title, message)
        stopCapture()
    }

    private fun stopFromBackground(generation: Int) {
        mainHandler.post { if (captureGeneration == generation && isCapturing) stopCapture() }
    }

    private fun stopCapture() {
        endCapture()
        // The floating window that Start opened closes with every kind of stop: the app's Stop,
        // the notification, the tile, a failed start, or the audio ending by itself. Asked
        // while still a foreground service, so the start is never refused as a background start.
        // Not from onDestroy: it comes seconds after Stop, when the window may be open again.
        if (isAutoOverlayEnabled && FloatingSubtitleService.isOverlayActive.value) {
            try {
                FloatingSubtitleService.close(this)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Could not close the floating window: ${e.message}")
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (pendingDrains.get() > 0) stopWhenDrained = true else stopService()
    }

    private fun endCapture() {
        isCapturing = false
        captureJob?.cancel()
        captureJob = null
        audioInput?.close()
        audioInput = null
        projectionCallback?.let { mediaProjection?.unregisterCallback(it) }
        projectionCallback = null
        mediaProjection?.stop()
        mediaProjection = null
        CaptureState.reset()
    }

    private fun onDrainFinished() {
        if (stopWhenDrained && pendingDrains.get() == 0 && !isCapturing) {
            stopWhenDrained = false
            stopService()
        }
    }

    private fun stopService() {
        releaseWakeLock()
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        endCapture()
        stopForeground(STOP_FOREGROUND_REMOVE)
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    /** Keeps recognition running while the screen is off or a game is in front. */
    private fun acquireWakeLock() {
        if (wakeLock != null) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiveSub::AudioCaptureWakeLock").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_LIMIT_MS)
            }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    companion object {
        private const val TAG = "AudioCaptureService"
        private const val ACTION_START_INTERNAL_CAPTURE = "com.example.action.START_INTERNAL_CAPTURE"
        private const val ACTION_START_MIC_CAPTURE = "com.example.action.START_MIC_CAPTURE"
        const val ACTION_STOP_CAPTURE = "com.example.action.STOP_CAPTURE"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        // At Stop: how long to wait for the audio thread to end, and for the recognizer to take
        // the audio captured before Stop (beyond that the rest is skipped)
        private const val AUDIO_THREAD_END_WAIT_MS = 3_000L
        private const val DRAIN_WAIT_MS = 5_000L
        private const val WAKE_LOCK_LIMIT_MS = 24 * 60 * 60 * 1000L

        private val feedScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        private fun intent(context: Context, action: String) = Intent(context, AudioCaptureService::class.java).setAction(action)

        /** [permission] is what Android's screen capture prompt returned. */
        fun startPhoneAudio(context: Context, resultCode: Int, permission: Intent?) {
            val intent = intent(context, ACTION_START_INTERNAL_CAPTURE)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, permission)
            context.startForegroundService(intent)
        }

        fun startMicrophone(context: Context) {
            context.startForegroundService(intent(context, ACTION_START_MIC_CAPTURE))
        }

        /**
         * A plain start: a stop never calls startForeground(), so startForegroundService() would
         * crash the app if the service was not already in the foreground (e.g. a second tap).
         */
        fun stop(context: Context) {
            context.startService(intent(context, ACTION_STOP_CAPTURE))
        }
    }
}
