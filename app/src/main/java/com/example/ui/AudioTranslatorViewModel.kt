package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AppError
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.DownloadableModel
import com.example.asr.HelperModel
import com.example.asr.ModelCatalog
import com.example.asr.ModelDownloadState
import com.example.asr.ModelManager
import com.example.asr.RecognitionMode
import com.example.asr.SpeechRecognizerEngine
import com.example.asr.VoskModelStore
import com.example.data.AppDatabase
import com.example.data.AppSettings
import com.example.data.SettingsRepository
import com.example.data.TranscriptEntity
import com.example.i18n.uiText
import com.example.overlay.FloatingSubtitleService
import com.example.service.AudioCaptureService
import com.example.service.CaptureSource
import com.example.service.CaptureState
import com.example.service.DownloadService
import com.example.service.SharedEngines
import com.example.translate.FirefoxPacks
import com.example.translate.LocalTranslatorEngine
import com.example.translate.SubtitleOrderGate
import com.example.translate.SupportedLanguage
import com.example.translate.TranslationStatus
import com.example.translate.VoxNexusModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AudioTranslatorViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context get() = getApplication()
    private val modelManager: ModelManager = SharedEngines.models(context)
    val voskModelStore: VoskModelStore = SharedEngines.voskModels(context)
    private val speechEngine: SpeechRecognizerEngine = SharedEngines.speech(context)
    private val translatorEngine: LocalTranslatorEngine = SharedEngines.translator(context)
    private val transcriptDao = AppDatabase.getInstance(context).transcriptDao()
    private val settingsRepository = SettingsRepository(context)

    private fun <T> kotlinx.coroutines.flow.Flow<T>.whileShown(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initial)

    val appSettings: StateFlow<AppSettings> = settingsRepository.settingsFlow.whileShown(AppSettings())

    fun <T> changeSetting(key: Preferences.Key<T>, value: T) {
        viewModelScope.launch { settingsRepository.set(key, value) }
    }

    fun resetUserSettings() {
        viewModelScope.launch { settingsRepository.resetUserDefaults() }
    }

    fun resetDeveloperSettings() {
        viewModelScope.launch { settingsRepository.resetDeveloperDefaults() }
    }

    // ---- Capture ----

    val isCapturing: StateFlow<Boolean> = CaptureState.isRunning
    val isPreparing: StateFlow<Boolean> = CaptureState.isPreparing
    val hearsNothing: StateFlow<Boolean> = CaptureState.hearsNothing
    val audioLevelDb: StateFlow<Float> = CaptureState.levelDb

    private val _wantsMicrophone = MutableStateFlow(false)

    // What is really being recorded comes from the service: it outlives this screen, and the
    // Quick Settings tile can start it too
    val isMicMode: StateFlow<Boolean> = combine(CaptureState.source, _wantsMicrophone) { running, wanted ->
        if (running != null) running == CaptureSource.MICROPHONE else wanted
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CaptureState.source.value == CaptureSource.MICROPHONE)

    // ---- Speech models ----

    val downloadState: StateFlow<ModelDownloadState> = modelManager.installer.downloadState
    val activeDownloadId: StateFlow<String?> = modelManager.installer.activeDownloadId
    val lastDownloadId: StateFlow<String?> = modelManager.installer.lastDownloadId
    val partialDownloads: StateFlow<Map<String, Long>> = modelManager.installer.partialDownloads
    val needsDetectorIds: StateFlow<Set<String>> = modelManager.needsDetectorIds
    val failedModelIds: StateFlow<Set<String>> = modelManager.failedModelIds
    val selectedAsrModel: StateFlow<AsrModelConfig> = modelManager.choice.selectedModel
    val chosenAsrModelIds: StateFlow<Map<RecognitionMode, String>> = modelManager.choice.chosenModelIds
    val readyModelIds: StateFlow<Set<String>> = modelManager.readyModelIds
    val isTranslatorInstalled: StateFlow<Boolean> = modelManager.isTranslatorInstalled
    val usesTranslator: StateFlow<Boolean> = modelManager.choice.usesTranslator
    val availableStorageMb: StateFlow<Long> = modelManager.storage.availableMb
    /** The models worth suggesting: not those whose file didn't work here. */
    val suggestibleModels: List<AsrModelConfig> get() = modelManager.suggestibleModels

    /** Says why noise removal doesn't work (yet), or null when it does. Its model comes with the first download or Start. */
    val noiseRemovalNote: StateFlow<Int?> = combine(modelManager.readyModelIds, CaptureState.isPreparing) { _, _ ->
        when {
            !modelManager.crashGuard.isDenoiserAllowed() -> R.string.noise_removal_off_crash
            !modelManager.storage.isInstalled(HelperModel.DENOISER) -> R.string.noise_removal_not_yet
            else -> null
        }
    }.flowOn(Dispatchers.IO).whileShown(null)

    // Speed (streaming, word by word) or Accuracy (whole phrases). Each remembers its own model.
    val recognitionMode: StateFlow<RecognitionMode> = modelManager.choice.mode

    val selectedSpeechModelName: StateFlow<String> = combine(
        modelManager.choice.selectedModel,
        voskModelStore.models,
        voskModelStore.selectedId
    ) { builtIn, voskModels, voskId ->
        voskModels.firstOrNull { it.id == voskId }?.name ?: builtIn.name
    }.whileShown(modelManager.choice.selectedModel.value.name)

    // The chosen phrase model can't keep up on this phone (shown as a warning while capturing)
    val isSpeechModelTooSlow: StateFlow<Boolean> = speechEngine.isFallingBehind

    // ---- Languages and translation ----

    val sourceLanguage: StateFlow<SupportedLanguage> = translatorEngine.sourceLanguage
    val targetLanguage: StateFlow<SupportedLanguage> = translatorEngine.targetLanguage
    val subtitleLanguages: List<SupportedLanguage> = translatorEngine.targetAvailableLanguages
    val downloadedLanguages: StateFlow<Set<String>> = translatorEngine.packs.downloaded
    val downloadingPacks: StateFlow<Set<String>> = translatorEngine.packs.downloading
    val packErrors: StateFlow<Map<String, String>> = translatorEngine.packs.errors
    val firefoxPacks: FirefoxPacks = translatorEngine.firefoxPacks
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
        val codes = speakableCodes(ModelCatalog.models) + setOfNotNull(ownLanguage?.code)
        return translatorEngine.availableLanguages.filter { it.isAutoDetect || it.code in codes }
    }

    // True after the spoken language changed during a capture whose model was already told
    // which language to listen for: the change waits for the next Start
    private val _languageWaitsForStart = MutableStateFlow(false)
    val languageWaitsForStart: StateFlow<Boolean> = combine(_languageWaitsForStart, isCapturing) { waits, capturing -> waits && capturing }
        .whileShown(false)

    val setupStep: StateFlow<SetupStep?> = combine(
        combine(modelManager.hasScannedModels, modelManager.readyModelIds, modelManager.failedModelIds) { hasScanned, installed, _ -> hasScanned to installed },
        modelManager.choice.selectedModel,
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

    val transcriptHistory: StateFlow<List<TranscriptEntity>> = transcriptDao.getAllTranscripts().whileShown(emptyList())

    init {
        viewModelScope.launch { settingsRepository.applyTunedDefaultsOnce() }

        // Recognized speech is shown from speechEngine.partialTextFlow and translated by the
        // process-wide SpeechPipeline.
        // Only real translations are shown as translated text; the reason a line has none is
        // shown as an error or setup step instead.
        viewModelScope.launch {
            translatorEngine.translationFlow.collect { result ->
                if (!subtitleOrderGate.accept(result)) return@collect
                _liveDraftTranslation.value = if (result.status.isTranslation && !result.isFinal) result.translatedText else ""
                when (result.status) {
                    TranslationStatus.TRANSLATED, TranslationStatus.SAME_LANGUAGE -> AppErrors.clear(ErrorKind.TRANSLATION)
                    TranslationStatus.UNSUPPORTED_LANGUAGE -> if (result.isFinal) {
                        AppErrors.show(ErrorKind.TRANSLATION, uiText(R.string.error_unsupported, result.detectedSourceLanguage))
                    }
                    TranslationStatus.FAILED -> if (result.isFinal) AppErrors.show(ErrorKind.TRANSLATION, uiText(R.string.error_line_late))
                    else -> Unit
                }
            }
        }

        // Loads the recognizer with the right pause settings before the first Start
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { SharedEngines.applySettings(context, it) }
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
                val model = modelManager.choice.selectedModel.value
                if (!modelManager.isSelectedModelReady()) {
                    speechEngine.releaseIfNotSelected()
                    return@launch
                }
                if (isAppLaunch && !modelManager.crashGuard.mayLoadAtLaunch(model.id)) return@launch
            }
            // Single-flight; a no-op if this model is already loaded or a capture is running.
            speechEngine.initEngine()
        }
    }

    fun chooseMicrophone(enabled: Boolean) {
        if (!isCapturing.value) _wantsMicrophone.value = enabled
    }

    fun startPhoneAudioCapture(resultCode: Int, permission: Intent) = AudioCaptureService.startPhoneAudio(context, resultCode, permission)

    fun startMicCapture() = AudioCaptureService.startMicrophone(context)

    fun stopCapture() = AudioCaptureService.stop(context)

    fun downloadModel(model: DownloadableModel) {
        val job = modelManager.installer.downloadInBackground(model) ?: return
        DownloadService.start(context)
        viewModelScope.launch {
            job.join()
            // Load it now if it is the selected model
            initializeSpeechRecognizer()
        }
    }

    fun cancelModelDownload() = modelManager.installer.cancelDownload()

    fun discardPartialDownload(model: DownloadableModel) = modelManager.installer.discardPartialDownload(model)

    fun refreshStorage() {
        viewModelScope.launch { modelManager.storage.refreshAvailableMb() }
    }

    /** From the next Start; until then ML Kit translates everything. */
    fun useTranslator() = modelManager.choice.setUsesTranslator(true)

    fun stopUsingTranslator() = viewModelScope.launch {
        modelManager.choice.setUsesTranslator(false)
        translatorEngine.releaseSentenceTranslator()
    }

    fun deleteModel(model: DownloadableModel) {
        viewModelScope.launch {
            // Off first, or the next line would load it again from files that are being deleted
            if (model == VoxNexusModel) stopUsingTranslator().join()
            if (!modelManager.deleteModel(model)) AppErrors.show(ErrorKind.STORAGE, uiText(R.string.error_model_delete, model.name))
            withContext(Dispatchers.IO) { speechEngine.onModelDeleted(model.id) }
            // deleteModel may have switched the selection to another installed model
            initializeSpeechRecognizer()
        }
    }

    fun setRecognitionMode(mode: RecognitionMode) {
        voskModelStore.select(null)
        modelManager.choice.setMode(mode)
        // Load that mode's model now if installed (no-op during capture; applies on next start)
        initializeSpeechRecognizer()
    }

    fun selectAsrModel(model: AsrModelConfig) {
        voskModelStore.select(null)
        modelManager.choice.selectModel(model)
        // Load the new selection now if it is installed (no-op during capture; it then
        // takes effect on the next start).
        initializeSpeechRecognizer()
    }

    fun importVoskModel(uri: Uri) {
        viewModelScope.launch {
            if (voskModelStore.importZip(uri, voskModelStore.fileNameOf(uri))) {
                listenForVoskLanguage()
                initializeSpeechRecognizer()
            }
            modelManager.storage.refreshAvailableMb()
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
            withContext(Dispatchers.IO) { speechEngine.onModelDeleted(SpeechRecognizerEngine.VOSK_PREFIX + modelId) }
            initializeSpeechRecognizer()
            modelManager.storage.refreshAvailableMb()
        }
    }

    fun downloadPacks(codes: Collection<String>) = codes.forEach { translatorEngine.packs.download(it) }

    fun deleteLanguagePack(langCode: String) = deletePack { translatorEngine.deletePack(langCode) }

    fun deleteFirefoxModel(langCode: String) = deletePack { translatorEngine.deleteFirefoxModel(langCode) }

    private fun deletePack(delete: suspend () -> Boolean) {
        viewModelScope.launch {
            if (!delete()) AppErrors.show(ErrorKind.STORAGE, uiText(R.string.error_pack_delete))
            modelManager.storage.refreshAvailableMb()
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

    fun startFloatingOverlay() = FloatingSubtitleService.open(context)

    fun stopFloatingOverlay() = FloatingSubtitleService.close(context)

    fun dismissError() = AppErrors.dismiss()

    fun showError(message: String, kind: ErrorKind = ErrorKind.CAPTURE) = AppErrors.show(kind, message)
}
