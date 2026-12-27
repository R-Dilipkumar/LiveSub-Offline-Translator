package com.example.asr

import android.content.Context
import android.util.Log
import com.example.translate.VoxNexusModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The models of this phone: which are installed, chosen, being installed, or not working. */
class ModelManager(
    context: Context,
    private val tryOut: suspend (TrialRequest) -> TrialResult = ModelTrial(context)::run,
    // Built on first use, off the main thread: it was most of this class's start-up time
    httpClient: Lazy<OkHttpClient> = lazy {
        OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    },
    retryDelaysMs: List<Long> = ResumableDownload.RETRY_DELAYS_MS
) {
    private val prefs = context.getSharedPreferences("asr_model_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val trials = TrialRecords(context)

    val storage = ModelStorage(context)
    val choice = ModelChoice(prefs)
    val crashGuard = LoadCrashGuard(context, prefs, storage, trials) { choice.setUsesTranslator(false) }
    val installer = ModelInstaller(context, scope, storage, trials, crashGuard, tryOut, httpClient, retryDelaysMs, ::onModelsChanged)

    private val _readyModelIds = MutableStateFlow<Set<String>>(emptySet())
    val readyModelIds: StateFlow<Set<String>> = _readyModelIds.asStateFlow()

    private val _isTranslatorInstalled = MutableStateFlow(false)
    val isTranslatorInstalled: StateFlow<Boolean> = _isTranslatorInstalled.asStateFlow()

    // Whole-phrase models that are complete but can't be used because the small speech detector
    // is missing (it is removed when it crashes): "downloading" one only fetches the detector
    private val _needsDetectorIds = MutableStateFlow<Set<String>>(emptySet())
    val needsDetectorIds: StateFlow<Set<String>> = _needsDetectorIds.asStateFlow()

    // Models whose last downloaded file didn't work on this phone
    private val _failedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val failedModelIds: StateFlow<Set<String>> = _failedModelIds.asStateFlow()

    // True once the startup scan of installed models has finished
    private val _hasScannedModels = MutableStateFlow(false)
    val hasScannedModels: StateFlow<Boolean> = _hasScannedModels.asStateFlow()

    init {
        crashGuard.removeModelThatCrashed()
        scope.launch { scanInstalledModels() }
    }

    private suspend fun scanInstalledModels() {
        storage.removeRetiredFiles()
        storage.removeOrphanedDownloads()
        installer.refreshPartialDownloads()
        if (ModelCatalog.models.any { storage.isOnlyMissingDetector(it) }) {
            try {
                installer.ensureInstalled(HelperModel.DETECTOR)
            } catch (e: IOException) {
                Log.w("ModelManager", "Could not fetch the missing speech detector: ${e.message}")
            }
        }
        val ready = refreshReadyModels()
        // Free space taken by files of earlier installs that are never loaded
        ModelCatalog.models.filter { it.id in ready }.forEach { storage.pruneUnusedFiles(it) }
        storage.refreshAvailableMb()
        choice.chooseFirstIfUnset(ready)
        _hasScannedModels.value = true
    }

    /** The models worth suggesting: not those whose file didn't work here. */
    val suggestibleModels: List<AsrModelConfig>
        get() = ModelCatalog.models.filter { it.id !in _failedModelIds.value || it.id in _readyModelIds.value }

    fun isSelectedModelReady(): Boolean = selectedModelFiles() != null

    /** The files of the selected model, or null when it is not installed, even if others are. */
    fun selectedModelFiles(): ResolvedModelFiles? = storage.filesOf(choice.selectedModel.value)

    /** Why the installed [model] must not be loaded, or null if it may. */
    suspend fun reasonNotToLoad(model: DownloadableModel): String? = trials.reasonNotToLoad(model.id, model.name) {
        tryOut(TrialRequest(model.id, storage.directoryOf(model)))
    }

    suspend fun refreshReadyModels(): Set<String> = withContext(Dispatchers.IO) {
        val ready = ModelCatalog.models.filter { storage.isInstalled(it) }.map { it.id }.toSet()
        _readyModelIds.value = ready
        _needsDetectorIds.value = ModelCatalog.models.filter { storage.isOnlyMissingDetector(it) }.map { it.id }.toSet()
        _isTranslatorInstalled.value = storage.isInstalled(VoxNexusModel)
        _failedModelIds.value = ModelCatalog.downloadable.map { it.id }.filter { trials.hasFailed(it) }.toSet()
        ready
    }

    private suspend fun onModelsChanged(installed: DownloadableModel?) {
        val ready = refreshReadyModels()
        if (installed is AsrModelConfig) choice.onInstalled(installed, ready)
        if (installed == VoxNexusModel) choice.setUsesTranslator(true)
    }

    /** Deletes the files of [model]. If its latency used it, another installed one is used instead. */
    suspend fun deleteModel(model: DownloadableModel): Boolean = withContext(Dispatchers.IO) {
        val isDeleted = installer.delete(model)
        val ready = refreshReadyModels()
        if (model is AsrModelConfig) choice.onDeleted(model, ready)
        storage.refreshAvailableMb()
        isDeleted
    }
}
