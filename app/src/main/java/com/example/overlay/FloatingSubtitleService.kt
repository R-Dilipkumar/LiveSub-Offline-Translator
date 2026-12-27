package com.example.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.asr.RecognitionMode
import com.example.data.SettingKeys
import com.example.data.SettingsRepository
import com.example.i18n.InAppLanguage
import com.example.i18n.uiText
import com.example.service.AudioCaptureService
import com.example.service.CaptureState
import com.example.service.SharedEngines
import com.example.translate.SubtitleOrderGate
import com.example.translate.TranslationResult
import com.example.ui.components.SubtitleOverlay
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.IOException

/** Shows the subtitles in a window over other apps. */
class FloatingSubtitleService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val settingsRepository by lazy { SettingsRepository(applicationContext) }
    private val lifecycleOwner = OverlayLifecycleOwner()
    private val window by lazy { OverlayWindow(this, lifecycleOwner) }
    private var openJob: Job? = null
    // Everything that feeds the open window
    private var windowJob: Job? = null

    // Only results for the same or a newer utterance are shown, and a partial never
    // replaces the final of the same utterance (late partial translations are ignored).
    private val subtitleOrderGate = SubtitleOrderGate()
    private val subtitleEvents = Channel<OverlaySubtitle>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val partialText = MutableStateFlow("")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lifecycleOwner.onCreate()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        openJob?.cancel()
        if (intent?.action != ACTION_START_OVERLAY) {
            closeWindow()
            stopSelf()
        } else if (!hasOverlayPermission(this)) {
            AppErrors.show(ErrorKind.PERMISSION, uiText(R.string.error_overlay_permission))
            stopSelf(startId)
        } else {
            openJob = serviceScope.launch {
                // The saved size and look first, so the window doesn't open with the defaults
                _currentSettings.value = _currentSettings.value.with(settingsRepository.settingsFlow.first())
                openWindow()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window.onScreenChanged(_currentSettings.value.widthDp)
    }

    private fun openWindow() {
        if (window.isOpen) return
        _currentSettings.value = _currentSettings.value.copy(isPaused = false)
        try {
            window.open(_currentSettings.value.widthDp) { MyApplicationTheme { InAppLanguage { Subtitles() } } }
        } catch (e: Exception) {
            // Some phones refuse the window although the permission is on
            Log.e(TAG, "Could not open the subtitle window", e)
            AppErrors.report(this, ErrorKind.PERMISSION, uiText(R.string.error_overlay_title), uiText(R.string.error_overlay_blocked))
            stopSelf()
            return
        }
        _isOverlayActive.value = true
        windowJob?.cancel()
        windowJob = serviceScope.launch { feedWindow() }
    }

    private fun closeWindow() {
        windowJob?.cancel()
        window.close()
        _isOverlayActive.value = false
    }

    private val subtitleFlow = subtitleEvents.receiveAsFlow()

    @Composable
    private fun Subtitles() {
        val partial by partialText.collectAsStateWithLifecycle()
        val settings by _currentSettings.collectAsStateWithLifecycle()
        val isListening by CaptureState.isRunning.collectAsStateWithLifecycle()
        SubtitleOverlay(
            subtitles = subtitleFlow,
            partialText = partial,
            isListening = isListening,
            settings = settings,
            onSettingsChanged = ::changeSettings,
            onClose = {
                AudioCaptureService.stop(this)
                closeWindow()
                stopSelf()
            },
            onMove = { dx, dy -> window.moveBy(dx.toInt(), dy.toInt()) },
            onMoveEnd = window::snapToEdges,
            onResizeWidth = { dx -> window.resizeBy(dx.toInt()) },
            onResizeEnd = ::saveWidth,
            // Keep the subtitles at the same place on screen when the top bar hides or returns
            onControlsVisibilityChanged = { visible, heightPx -> window.moveBy(0, if (visible) -heightPx else heightPx) },
            roomBelowPx = window::roomBelowPx
        )
    }

    /**
     * A slider calls this on every drag frame: it is saved once, shortly after the last change.
     * Saving every frame queued many writes whose older values flowed back into the window and
     * made the slider jump back.
     */
    private fun changeSettings(settings: OverlaySettings) {
        _currentSettings.value = settings
        val repository = settingsRepository
        settingsSaveJob?.cancel()
        settingsSaveJob = settingsSaveScope.launch {
            delay(SETTINGS_SAVE_DELAY_MS)
            try {
                repository.updateOverlaySettings(settings)
            } catch (e: IOException) {
                Log.w(TAG, "Could not save the window's settings", e)
            }
        }
    }

    private fun saveWidth() {
        val widthDp = window.endResize()
        _currentSettings.value = _currentSettings.value.copy(widthDp = widthDp)
        serviceScope.launch { settingsRepository.set(SettingKeys.OVERLAY_WIDTH, widthDp) }
    }

    /** Runs while the window is open: brings it the settings, the subtitles and the live text. */
    private suspend fun feedWindow(): Unit = coroutineScope {
        launch {
            settingsRepository.settingsFlow.collect { saved ->
                _currentSettings.value = _currentSettings.value.with(saved)
                // Not while the user is resizing right now
                if (!window.isResizing && saved.overlayWidthDp > 0) window.setWidthDp(saved.overlayWidthDp)
            }
        }
        launch {
            // An imported Vosk model writes word by word, whatever latency is set
            val context = this@FloatingSubtitleService
            combine(SharedEngines.models(context).choice.mode, SharedEngines.voskModels(context).selectedId) { mode, voskId ->
                voskId == null && mode == RecognitionMode.ACCURACY
            }.collect { _currentSettings.value = _currentSettings.value.copy(isAccuracyMode = it) }
        }
        launch {
            SharedEngines.speech(this@FloatingSubtitleService).partialTextFlow.collect { if (!_currentSettings.value.isPaused) partialText.value = it }
        }
        val translator = SharedEngines.translator(this@FloatingSubtitleService)
        translator.latestTranslation.value?.takeIf { CaptureState.isRunning.value }?.let(::showSubtitle)
        translator.translationFlow.collect { if (!_currentSettings.value.isPaused) showSubtitle(it) }
    }

    /** Status results (pack missing, detecting language, failed) are for the app, not subtitles. */
    private fun showSubtitle(result: TranslationResult) {
        if (!result.status.isTranslation || !subtitleOrderGate.accept(result)) return
        subtitleEvents.trySend(OverlaySubtitle(result.originalText, result.translatedText, result.isFinal, result.utteranceId))
    }

    override fun onDestroy() {
        closeWindow()
        serviceScope.cancel()
        lifecycleOwner.onDestroy()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FloatingSubtitleService"
        private const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        private const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"

        private val _isOverlayActive = MutableStateFlow(false)
        val isOverlayActive: StateFlow<Boolean> = _isOverlayActive.asStateFlow()

        private val _currentSettings = MutableStateFlow(OverlaySettings())

        // Settings saves outlive the window, so a change made just before closing is still saved
        private val settingsSaveScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private var settingsSaveJob: Job? = null
        private const val SETTINGS_SAVE_DELAY_MS = 300L

        fun open(context: Context) = send(context, ACTION_START_OVERLAY)

        fun close(context: Context) = send(context, ACTION_STOP_OVERLAY)

        private fun send(context: Context, action: String) {
            context.startService(Intent(context, FloatingSubtitleService::class.java).setAction(action))
        }
    }
}
