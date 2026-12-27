package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.AppError
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.asr.ModelManager
import com.example.asr.RecognitionMode
import com.example.asr.SpeechRecognizerEngine
import com.example.asr.SpeechValidator
import com.example.asr.VoskModelStore
import com.example.data.AppDatabase
import com.example.data.AppSettings
import com.example.data.SettingsRepository
import com.example.data.TranscriptEntity
import com.example.i18n.uiText
import com.example.overlay.FloatingSubtitleService
import com.example.service.AudioCaptureService
import com.example.service.CaptureSource
import com.example.service.DownloadService
import com.example.translate.LocalTranslatorEngine
import com.example.translate.SubtitleOrderGate
import com.example.translate.SupportedLanguage
import com.example.translate.TranslationStatus
import com.example.update.AppUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val UPDATE_CHECK_GAP_MS = 30 * 60 * 1000L

class AudioTranslatorViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context get() = getApplication()
    val modelManager: ModelManager = AudioCaptureService.getModelManager(context)
    val voskModelStore: VoskModelStore = AudioCaptureService.getVoskModelStore(context)
    private val speechEngine: SpeechRecognizerEngine = AudioCaptureService.getSpeechEngine(context)
    private val translatorEngine: LocalTranslatorEngine = AudioCaptureService.getTranslatorEngine(context)
    private val transcriptDao = AppDatabase.getInstance(context).transcriptDao()
    val settingsRepository = SettingsRepository(context)

    private fun <T> kotlinx.coroutines.flow.Flow<T>.whileShown(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initial)

    val appSettings: StateFlow<AppSettings> = settingsRepository.settingsFlow.whileShown(AppSettings())

    // ---- Capture ----

    val isCapturing: StateFlow<Boolean> = AudioCaptureService.isServiceRunning
    val isPreparing: StateFlow<Boolean> = AudioCaptureService.isPreparing
    val hearsNothing: StateFlow<Boolean> = AudioCaptureService.hearsNothing
    val audioLevelDb: StateFlow<Float> = AudioCaptureService.liveAudioDb

    private val _wantsMicrophone = MutableStateFlow(false)

    // What is really being recorded comes from the service: it outlives this screen, and the
    // Quick Settings tile can start it too
    val isMicMode: StateFlow<Boolean> = combine(AudioCaptureService.captureSource, _wantsMicrophone) { running, wanted ->
        if (running != null) running == CaptureSource.MICROPHONE else wanted
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AudioCaptureService.captureSource.value == CaptureSource.MICROPHONE)

    // ---- Speech models ----

    val downloadState: StateFlow<ModelDownloadState> = modelManager.downloadState
    val activeDownloadId: StateFlow<String?> = modelManager.activeDownloadId
    val lastDownloadId: StateFlow<String?> = modelManager.lastDownloadId
    val partialDownloads: StateFlow<Map<String, Long>> = modelManager.partialDownloads
    val needsDetectorIds: StateFlow<Set<String>> = modelManager.needsDetectorIds
    val failedModelIds: StateFlow<Set<String>> = modelManager.failedModelIds
    val selectedAsrModel: StateFlow<AsrModelConfig> = modelManager.selectedModel
    val chosenAsrModelIds: StateFlow<Map<RecognitionMode, String>> = modelManager.chosenModelIds
    val readyModelIds: StateFlow<Set<String>> = modelManager.readyModelIds
    val availableStorageMb: StateFlow<Long> = modelManager.availableStorageMb

    // Speed (streaming, word by word) or Accuracy (whole phrases). Each remembers its own model.
    val recognitionMode: StateFlow<RecognitionMode> = modelManager.mode

    val selectedSpeechModelName: StateFlow<String> = combine(
        modelManager.selectedModel,
        voskModelStore.models,
        voskModelStore.selectedId
    ) { builtIn, voskModels, voskId ->
        voskModels.firstOrNull { it.id == voskId }?.name ?: builtIn.name
    }.whileShown(modelManager.selectedModel.value.name)

    // The chosen phrase model can't keep up on this phone (shown as a warning while capturing)
    val isSpeechModelTooSlow: StateFlow<Boolean> = speechEngine.isFallingBehind

    // ---- Languages and translation ----

    val sourceLanguage: StateFlow<SupportedLanguage> = translatorEngine.sourceLanguage
    val targetLanguage: StateFlow<SupportedLanguage> = translatorEngine.targetLanguage
    val subtitleLanguages: List<SupportedLanguage> = translatorEngine.targetAvailableLanguages
    val downloadedLanguages: StateFlow<Set<String>> = translatorEngine.downloadedLanguages
    val downloadingPacks: StateFlow<Set<String>> = translatorEngine.downloadingPacks
    val packErrors: StateFlow<Map<String, String>> = translatorEngine.packErrors
    val lastDetectedLanguage: StateFlow<String?> = translatorEngine.lastDetectedLanguage
    val heardLanguage: StateFlow<String?> = translatorEngine.heardLanguage

    // Only languages a speech model can hear. An imported Vosk model may be for any
    // language, unless its name says which.
    val spokenLanguages: StateFlow<List<SupportedLanguage>> = voskModelStore.selectedId
        .map { spokenLanguagesFor(it) }
        .whileShown(spokenLanguagesFor(voskModelStore.selectedId.value))

    private fun spokenLanguagesFor(voskId: String?): List<SupportedLanguage> {
        val ownLanguage = voskModelStore.models.value.firstOrNull { it.id == voskId }?.let { voskLanguageOf(it.name) }
        if (voskId != null && ownLanguage == null) return translatorEngine.availableLanguages
        val codes = speakableCodes(modelManager.availableModels) + setOfNotNull(ownLanguage?.code)
        return translatorEngine.availableLanguages.filter { it.isAutoDetect || it.code in codes }
    }

    // True after the spoken language changed during a capture whose model was already told
    // which language to listen for: the change waits for the next Start
    private val _languageWaitsForStart = MutableStateFlow(false)
    val languageWaitsForStart: StateFlow<Boolean> = combine(_languageWaitsForStart, isCapturing) { waits, capturing -> waits && capturing }
        .whileShown(false)

    val setupStep: StateFlow<SetupStep?> = combine(
        combine(modelManager.hasScannedModels, modelManager.readyModelIds, modelManager.failedModelIds) { hasScanned, installed, _ -> hasScanned to installed },
        modelManager.selectedModel,
        voskModelStore.selectedId,
        sourceLanguage,
        translatorEngine.missingPacks
    ) { (hasScanned, installed), selected, voskId, source, missing ->
        // Nothing is known before the first scan; don't flash "download a model"
        if (!hasScanned) null else nextSetupStep(
            source, selected, modelManager.suggestibleModels, installed, ownModel = voskModelStore.models.value.firstOrNull { it.id == voskId }?.name,
            missingPacks = subtitleLanguages.filter { it.code in missing }
        )
    }.whileShown(null)

    // Translation of the sentence still being spoken (empty once that sentence is final)
    private val _liveDraftTranslation = MutableStateFlow("")
    val liveDraftTranslation: StateFlow<String> = _liveDraftTranslation.asStateFlow()

    val livePartialSpeech: StateFlow<String> = speechEngine.partialTextFlow

    val isFloatingOverlayActive: StateFlow<Boolean> = FloatingSubtitleService.isOverlayActive

    val error: StateFlow<AppError?> = AppErrors.current

    // Rejects translation results that are older than what is shown, or a partial arriving
    // after the final of the same utterance.
    private val subtitleOrderGate = SubtitleOrderGate()

    // Persisted transcript history from Room (strictly validated to prevent non-speech status items)
    val transcriptHistory: StateFlow<List<TranscriptEntity>> = transcriptDao.getAllTranscripts()
        .map { list ->
            list.filter { item ->
                SpeechValidator.isGenuineSpeech(item.originalText) &&
                SpeechValidator.isGenuineSpeech(item.translatedText)
            }
        }
        .whileShown(emptyList())

    init {
        viewModelScope.launch { settingsRepository.applyTunedDefaultsOnce() }

        // Recognized speech is shown from speechEngine.partialTextFlow and translated by the
        // capture service's process-wide pipeline (AudioCaptureService.ensurePipeline).
        // Only real translations are shown as translated text; the reason a line has none is
        // shown as an error or setup step instead.
        viewModelScope.launch {
            translatorEngine.translationFlow.collect { result ->
                if (!SpeechValidator.isGenuineSpeech(result.originalText) || !subtitleOrderGate.accept(result)) return@collect
                _liveDraftTranslation.value = if (result.status.isTranslation && !result.isFinal) result.translatedText else ""
                when (result.status) {
                    TranslationStatus.TRANSLATED, TranslationStatus.SAME_LANGUAGE -> AppErrors.clear(ErrorKind.TRANSLATION)
                    TranslationStatus.UNSUPPORTED_LANGUAGE -> if (result.isFinal) {
                        AppErrors.show(ErrorKind.TRANSLATION, uiText(R.string.error_unsupported, result.detectedSourceLanguage))
                    }
                    TranslationStatus.FAILED -> if (result.isFinal) {
                        AppErrors.show(ErrorKind.TRANSLATION, uiText(R.string.error_line_late))
                    }
                    else -> Unit
                }
            }
        }

        // Loads the recognizer with the right pause settings before the first Start
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { AudioCaptureService.applyRecognitionSettings(it, speechEngine, translatorEngine) }
        }

        // A language no model can hear (saved by an older version, or picked for a Vosk model
        // that is no longer used) can't stay selected
        viewModelScope.launch {
            combine(spokenLanguages, sourceLanguage, ::Pair).collect { (offered, source) ->
                if (offered.none { it.code == source.code }) setSourceLanguage(translatorEngine.autoDetectLanguage)
            }
        }
    }

    /** Loads the chosen model if it is installed, so the first Start is quick. */
    fun initializeSpeechRecognizer(isAppLaunch: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            speechEngine.spokenLanguageHint = sourceLanguage.value.takeUnless { it.isAutoDetect }?.code
            if (voskModelStore.selected() == null) {
                val model = modelManager.selectedModel.value
                if (!modelManager.isSelectedModelReady()) {
                    speechEngine.releaseIfNotSelected()
                    return@launch
                }
                if (isAppLaunch && !modelManager.mayLoadAtLaunch(model.id)) return@launch
            }
            // Single-flight; a no-op if this model is already loaded or a capture is running.
            speechEngine.initEngine()
        }
    }

    fun chooseMicrophone(enabled: Boolean) {
        if (!isCapturing.value) _wantsMicrophone.value = enabled
    }

    fun startInternalCapture(resultCode: Int, data: Intent) {
        ContextCompat.startForegroundService(context, Intent(context, AudioCaptureService::class.java).apply {
            action = AudioCaptureService.ACTION_START_INTERNAL_CAPTURE
            putExtra(AudioCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(AudioCaptureService.EXTRA_RESULT_DATA, data)
        })
    }

    fun startMicCapture() {
        ContextCompat.startForegroundService(context, Intent(context, AudioCaptureService::class.java).apply {
            action = AudioCaptureService.ACTION_START_MIC_CAPTURE
        })
    }

    fun stopCapture() {
        // A plain start: a stop never calls startForeground(), so startForegroundService() would
        // crash the app if the service was not already in the foreground (e.g. a second tap).
        // The service also closes the window that Start opened.
        context.startService(Intent(context, AudioCaptureService::class.java).setAction(AudioCaptureService.ACTION_STOP_CAPTURE))
    }

    fun downloadAsrModel(model: AsrModelConfig) {
        val job = modelManager.downloadModelInBackground(model) ?: return
        DownloadService.start(context)
        viewModelScope.launch {
            job.join()
            // Load it now if it is the selected model
            initializeSpeechRecognizer()
        }
    }

    fun cancelModelDownload() = modelManager.cancelDownload()

    fun discardPartialDownload(model: AsrModelConfig) = modelManager.discardPartialDownload(model)

    private val _newVersion = MutableStateFlow<String?>(null)
    /** A newer released version to offer, or null. */
    val newVersion: StateFlow<String?> = _newVersion.asStateFlow()
    private var lastUpdateCheck = 0L

    /** Every time the app is opened; coming back after a moment (a permission screen) doesn't count. */
    fun checkForUpdate() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastUpdateCheck != 0L && now - lastUpdateCheck < UPDATE_CHECK_GAP_MS) return
        lastUpdateCheck = now
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _newVersion.value = AppUpdate.newerThan(BuildConfig.VERSION_NAME)
            } catch (e: java.io.IOException) {
                // Offline is normal for this app; asked again the next time it opens
                Log.i("AudioTranslatorViewModel", "Could not look for an update: ${e.message}")
            }
        }
    }

    fun ignoreUpdate() {
        _newVersion.value = null
    }

    fun refreshStorage() {
        viewModelScope.launch { modelManager.refreshAvailableStorage() }
    }

    fun deleteAsrModel(model: AsrModelConfig) {
        viewModelScope.launch {
            if (!modelManager.deleteModel(model)) {
                AppErrors.show(ErrorKind.STORAGE, uiText(R.string.error_model_delete, model.name))
            }
            withContext(Dispatchers.IO) { speechEngine.onModelDeleted(model.id) }
            // deleteModel may have switched the selection to another installed model
            initializeSpeechRecognizer()
        }
    }

    fun setRecognitionMode(mode: RecognitionMode) {
        voskModelStore.select(null)
        modelManager.setMode(mode)
        // Load that mode's model now if installed (no-op during capture; applies on next start)
        initializeSpeechRecognizer()
    }

    fun selectAsrModel(model: AsrModelConfig) {
        voskModelStore.select(null)
        modelManager.selectModel(model)
        // Load the new selection now if it is installed (no-op during capture; it then
        // takes effect on the next start).
        initializeSpeechRecognizer()
    }

    fun importVoskModel(uri: android.net.Uri, fileName: String?) {
        viewModelScope.launch {
            if (voskModelStore.importZip(uri, fileName)) {
                listenForVoskLanguage()
                initializeSpeechRecognizer()
            }
            modelManager.refreshAvailableStorage()
        }
    }

    fun selectVoskModel(modelId: String?) {
        voskModelStore.select(modelId)
        listenForVoskLanguage()
        initializeSpeechRecognizer()
    }

    /** A Vosk model hears one language: with another one selected, its text is translated wrongly. */
    private fun listenForVoskLanguage() {
        voskModelStore.selected()?.let { voskLanguageOf(it.name) }?.let { setSourceLanguage(it) }
    }

    fun deleteVoskModel(modelId: String) {
        viewModelScope.launch {
            voskModelStore.delete(modelId)
            withContext(Dispatchers.IO) { speechEngine.onModelDeleted("vosk_$modelId") }
            initializeSpeechRecognizer()
            modelManager.refreshAvailableStorage()
        }
    }

    fun downloadPacks(codes: Collection<String>) = codes.forEach { translatorEngine.startLanguagePackDownload(it) }

    fun deleteLanguagePack(langCode: String) {
        viewModelScope.launch {
            if (!translatorEngine.deleteLanguageModel(langCode)) {
                AppErrors.show(ErrorKind.STORAGE, uiText(R.string.error_pack_delete))
            }
            modelManager.refreshAvailableStorage()
        }
    }

    // A model that was told its language at Start keeps writing that language, so translating
    // from the new one must wait for the next Start too
    private fun languageAppliesNow(): Boolean {
        val waits = isCapturing.value && speechEngine.isLockedAtStart
        _languageWaitsForStart.value = waits
        return !waits
    }

    fun setSourceLanguage(lang: SupportedLanguage) {
        if (lang == sourceLanguage.value) return
        translatorEngine.setSourceLanguage(lang, languageAppliesNow())
        // Re-lock phrase models to the new spoken language (rebuilt only if it changed)
        initializeSpeechRecognizer()
    }

    fun setTargetLanguage(lang: SupportedLanguage) = translatorEngine.setTargetLanguage(lang)

    fun swapLanguages() {
        translatorEngine.swapLanguages(languageAppliesNow())
        initializeSpeechRecognizer()
    }

    private fun changeHistory(change: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                change()
            } catch (e: android.database.SQLException) {
                Log.e("AudioTranslatorViewModel", "Could not change the history", e)
                AppErrors.show(ErrorKind.STORAGE, uiText(R.string.error_history))
            }
        }
    }

    fun clearHistory() = changeHistory { transcriptDao.clearAll() }

    fun deleteHistoryItem(id: Long) = changeHistory { transcriptDao.deleteById(id) }

    fun restoreHistoryItem(item: TranscriptEntity) = changeHistory { transcriptDao.insert(item) }

    fun startFloatingOverlay() {
        context.startService(Intent(context, FloatingSubtitleService::class.java).setAction(FloatingSubtitleService.ACTION_START_OVERLAY))
    }

    fun stopFloatingOverlay() {
        context.startService(Intent(context, FloatingSubtitleService::class.java).setAction(FloatingSubtitleService.ACTION_STOP_OVERLAY))
    }

    fun dismissError() = AppErrors.dismiss()

    fun showError(message: String, kind: ErrorKind = ErrorKind.CAPTURE) = AppErrors.show(kind, message)
}
