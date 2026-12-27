package com.example.asr

import android.content.Context
import android.os.StatFs
import android.util.Log
import com.example.AppErrors
import com.example.BuildConfig
import com.example.ErrorKind
import com.example.R
import com.example.i18n.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What to tell the user about a failed model download. [canContinue]: part of it was kept. */
fun downloadErrorMessage(error: Throwable, canContinue: Boolean): String {
    val next = if (canContinue) uiText(R.string.download_next_continue) else uiText(R.string.download_next_retry)
    return when {
        error.isStorageFull() -> uiText(R.string.download_error_full)
        error is java.net.UnknownHostException || error is java.net.ConnectException || error is java.net.NoRouteToHostException ->
            uiText(R.string.download_error_offline, next)
        error is HttpStatusException && error.code == 404 -> uiText(R.string.download_error_gone)
        error is HttpStatusException -> uiText(R.string.download_error_server, error.code)
        error is IOException -> uiText(R.string.download_error_lost, next)
        else -> uiText(R.string.download_error_other, error.localizedMessage ?: error.javaClass.simpleName, next)
    }
}

sealed class ModelDownloadState {
    object NotDownloaded : ModelDownloadState()
    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progress: Float,
        // The connection was lost; it tries again by itself
        val isWaiting: Boolean = false
    ) : ModelDownloadState()
    data class Extracting(val currentFile: String = "", val progress: Float = 0f) : ModelDownloadState()
    /** Being tried in the trial process; it is installed only if it works. */
    object Testing : ModelDownloadState()
    data class Ready(val modelDir: File) : ModelDownloadState()
    data class Error(val errorMsg: String) : ModelDownloadState()
}

class ModelManager(
    private val context: Context,
    private val tryOut: suspend (TrialRequest) -> TrialResult = ModelTrial(context)::run,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
    private val retryDelaysMs: List<Long> = ResumableDownload.RETRY_DELAYS_MS
) {

    val availableModels: List<AsrModelConfig> get() = ModelCatalog.models

    private val TAG = "ModelManager"

    companion object {
        // Default selection on a fresh install
        const val DEFAULT_MODEL_ID = "zipformer_multilingual_universal"
        const val DEFAULT_ACCURATE_MODEL_ID = "sensevoice"

        // Silero speech detector used by Accuracy mode, stored in models/<VAD_DIR>/
        const val VAD_DIR = "_vad"
        const val VAD_FILENAME = "silero_vad.onnx"
        const val VAD_URL = "${ModelCatalog.RELEASE_URL}/silero_vad.onnx"
        const val VAD_SHA256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

        // Noise remover (GTCRN speech enhancement, 0.5 MB) that cleans audio before speech
        // recognition, stored in models/<DENOISER_DIR>/. The checksum is from the release's
        // checksum.txt: a damaged model can abort the app in native code, so only the exact
        // published file is installed.
        const val DENOISER_DIR = "_denoiser"
        const val DENOISER_FILENAME = "gtcrn_simple.onnx"
        const val DENOISER_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx"
        const val DENOISER_SHA256 = "e77603ac0c23dac3227dd2d7135b3a585cbee2679048aecfa886657d3ae1b534"
        private const val DENOISER_MIN_BYTES = 400_000L

        // Old storage layout: one flat folder shared by every model. Only read by the migration.
        const val LEGACY_FLAT_DIR = "models/sherpa-onnx"

        private const val PREFS_NAME = "asr_model_prefs"
        private const val KEY_SELECTED_MODEL_ID = "selected_model_id"
        private const val KEY_SELECTED_ACCURATE_MODEL_ID = "selected_accurate_model_id"
        private const val KEY_MODE = "recognition_mode"
        // Set while native code loads a model; still set on the next start means that load crashed the app
        private const val KEY_LOADING_MODEL_ID = "loading_model_id"
        // App version whose noise remover crashed on load; it stays off until the app is updated
        private const val KEY_DENOISER_CRASHED_VERSION = "denoiser_crashed_version"
        private const val KEY_LOAD_STRIKES = "load_strikes"
        private const val KEY_LOADING_DENOISER = "loading_denoiser"
        // A model Android killed the app over, twice, while loading it (usually too big for memory)
        private const val KEY_NO_AUTO_LOAD_ID = "no_auto_load_id"
        private const val ARCHIVE_SUFFIX = "_temp.archive"

        // A model is unpacked into models/<id><STAGING_SUFFIX>/ and moved into place only when complete
        const val STAGING_SUFFIX = ".installing"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val selectionLock = Any()
    private val trials = TrialRecords(context)

    // Speed or Accuracy. Each mode remembers its own selected model.
    private val _mode = MutableStateFlow(
        prefs.getString(KEY_MODE, null)?.let { saved -> RecognitionMode.entries.firstOrNull { it.name == saved } }
            ?: RecognitionMode.SPEED
    )
    val mode: StateFlow<RecognitionMode> = _mode.asStateFlow()

    private fun selectionKey(mode: RecognitionMode) =
        if (mode == RecognitionMode.SPEED) KEY_SELECTED_MODEL_ID else KEY_SELECTED_ACCURATE_MODEL_ID

    private fun defaultModelId(mode: RecognitionMode) =
        if (mode == RecognitionMode.SPEED) DEFAULT_MODEL_ID else DEFAULT_ACCURATE_MODEL_ID

    /** The remembered model for [mode], or that mode's default. */
    private fun savedSelection(mode: RecognitionMode): AsrModelConfig {
        val saved = prefs.getString(selectionKey(mode), null)
        return availableModels.firstOrNull { it.id == saved && it.mode == mode }
            ?: availableModels.first { it.id == defaultModelId(mode) }
    }

    private val _selectedModel = MutableStateFlow(savedSelection(_mode.value))
    val selectedModel: StateFlow<AsrModelConfig> = _selectedModel.asStateFlow()

    // The model each latency uses (its remembered choice, or its default), for both latencies
    private val _chosenModelIds = MutableStateFlow(RecognitionMode.entries.associateWith { savedSelection(it).id })
    val chosenModelIds: StateFlow<Map<RecognitionMode, String>> = _chosenModelIds.asStateFlow()

    // The model of the latest download attempt, so a download error shows on that model
    private val _lastDownloadId = MutableStateFlow<String?>(null)
    val lastDownloadId: StateFlow<String?> = _lastDownloadId.asStateFlow()

    private fun refreshChosenModelIds() {
        _chosenModelIds.value = RecognitionMode.entries.associateWith { savedSelection(it).id }
    }

    /** Models offered for [mode]. */
    fun modelsFor(mode: RecognitionMode): List<AsrModelConfig> = availableModels.filter { it.mode == mode }

    /**
     * Switches between Speed and Accuracy. The selection becomes the model last used in that
     * mode (or its default); the speech engine loads it on the next initEngine().
     */
    fun setMode(mode: RecognitionMode) {
        synchronized(selectionLock) {
            if (_mode.value == mode) return
            _mode.value = mode
            prefs.edit().putString(KEY_MODE, mode.name).apply()
            _selectedModel.value = savedSelection(mode)
        }
    }

    // Of the latest download only (lastDownloadId); which models are installed is readyModelIds
    private val _downloadState = MutableStateFlow<ModelDownloadState>(ModelDownloadState.NotDownloaded)
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    // Id of the model being downloaded or unpacked, or null. Only one download runs at a time.
    private val _activeDownloadId = MutableStateFlow<String?>(null)
    val activeDownloadId: StateFlow<String?> = _activeDownloadId.asStateFlow()

    @Volatile private var activeDownload: ResumableDownload? = null
    @Volatile private var activeDownloadJob: Job? = null

    // Bytes already here of downloads that were interrupted, by model id: they can be continued
    private val _partialDownloads = MutableStateFlow<Map<String, Long>>(emptyMap())
    val partialDownloads: StateFlow<Map<String, Long>> = _partialDownloads.asStateFlow()

    // Whole-phrase models that are complete but can't be used because the small speech detector
    // is missing (it is removed when it crashes): "downloading" one only fetches the detector
    private val _needsDetectorIds = MutableStateFlow<Set<String>>(emptySet())
    val needsDetectorIds: StateFlow<Set<String>> = _needsDetectorIds.asStateFlow()

    // True once the startup scan of installed models has finished.
    private val _hasScannedModels = MutableStateFlow(false)
    val hasScannedModels: StateFlow<Boolean> = _hasScannedModels.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _availableStorageMb = MutableStateFlow(0L)
    val availableStorageMb: StateFlow<Long> = _availableStorageMb.asStateFlow()

    // Models whose last downloaded file didn't work on this phone
    private val _failedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val failedModelIds: StateFlow<Set<String>> = _failedModelIds.asStateFlow()

    /** The models worth suggesting: not those whose file didn't work here. */
    val suggestibleModels: List<AsrModelConfig> get() = availableModels.filter { it.id !in _failedModelIds.value || it.id in _readyModelIds.value }

    private val _readyModelIds = MutableStateFlow<Set<String>>(emptySet())
    val readyModelIds: StateFlow<Set<String>> = _readyModelIds.asStateFlow()

    @Volatile private var legacyMigrationDone = false
    private val migrationLock = Any()

    init {
        removeModelThatCrashedOnLoad()
        scope.launch {
            migrateLegacyFlatInstall()
            cleanupOrphanedTempFiles()
            refreshPartialDownloads()
            if (!isVadInstalled() && availableModels.any { isOnlyMissingDetector(it) }) {
                try {
                    ensureVadInstalled()
                } catch (e: IOException) {
                    Log.w(TAG, "Could not fetch the missing speech detector: ${e.message}")
                }
            }
            val ready = refreshReadyModels()
            // Free space taken by files of earlier installs that are never loaded
            availableModels.filter { it.id in ready }.forEach { pruneUnusedFiles(it) }
            refreshAvailableStorage()
            chooseInitialSelectionIfUnset(ready)
            _hasScannedModels.value = true
        }
    }

    // ---- Crash guard for native model loading ----
    // A damaged model file makes the native loader abort the whole app; that can't be caught.
    // So the model id is saved before loading and cleared after. If it is still saved on the
    // next start, that model crashed the app: it is removed instead of crashing on every start.

    /** Call right before native code loads [modelId]. Saved synchronously so it survives a crash. */
    fun beginNativeLoad(modelId: String) {
        prefs.edit().putString(KEY_LOADING_MODEL_ID, modelId).commit()
    }

    /** Call after the native load of [modelId] returned, whether it worked or threw. */
    fun endNativeLoad(modelId: String) {
        val edit = prefs.edit().remove(KEY_LOADING_MODEL_ID)
        clearStrikes(edit, modelId)
        if (prefs.getString(KEY_NO_AUTO_LOAD_ID, null) == modelId) edit.remove(KEY_NO_AUTO_LOAD_ID)
        edit.commit()
    }

    fun beginDenoiserLoad() {
        prefs.edit().putBoolean(KEY_LOADING_DENOISER, true).commit()
    }

    fun endDenoiserLoad() {
        val edit = prefs.edit().remove(KEY_LOADING_DENOISER)
        clearStrikes(edit, DENOISER_DIR)
        edit.commit()
    }

    /** Only the strikes of [modelId]: the detector loading fine says nothing about the model. */
    private fun clearStrikes(edit: android.content.SharedPreferences.Editor, modelId: String) {
        if (prefs.getString(KEY_LOAD_STRIKES, null)?.substringBeforeLast(':') == modelId) edit.remove(KEY_LOAD_STRIKES)
    }

    /** Counts a load that never returned. True from the second time in a row for [modelId]. */
    private fun strikeTwice(modelId: String): Boolean {
        val previous = prefs.getString(KEY_LOAD_STRIKES, null)
        val strikes = if (previous?.substringBeforeLast(':') == modelId) {
            (previous.substringAfterLast(':').toIntOrNull() ?: 0) + 1
        } else {
            1
        }
        if (strikes >= 2) {
            prefs.edit().remove(KEY_LOAD_STRIKES).commit()
            return true
        }
        prefs.edit().putString(KEY_LOAD_STRIKES, "$modelId:$strikes").commit()
        return false
    }

    /** False for a model that got the app killed twice while loading; Start still tries it. */
    fun mayLoadAtLaunch(modelId: String): Boolean = prefs.getString(KEY_NO_AUTO_LOAD_ID, null) != modelId

    private fun damagedModelMessage(model: AsrModelConfig) =
        uiText(R.string.error_model_damaged, model.name)

    /** Removes the model whose load crashed the app last time, if any. Returns it. */
    internal fun removeModelThatCrashedOnLoad(
        lastExit: () -> LastExit = { ProcessExit.last(context) }
    ): AsrModelConfig? {
        val loadingModelId = prefs.getString(KEY_LOADING_MODEL_ID, null)
        val denoiserWasLoading = prefs.getBoolean(KEY_LOADING_DENOISER, false) || loadingModelId == DENOISER_DIR
        if (loadingModelId == null && !denoiserWasLoading) return null
        prefs.edit().remove(KEY_LOADING_MODEL_ID).remove(KEY_LOADING_DENOISER).commit()
        val crashedId = if (denoiserWasLoading) DENOISER_DIR else loadingModelId!!
        val exit = lastExit()
        when (exit) {
            LastExit.CRASHED -> Unit
            LastExit.UNKNOWN -> if (!strikeTwice(crashedId)) {
                Log.w(TAG, "The app stopped while loading $crashedId for an unknown reason; keeping it this time")
                return null
            }
            LastExit.KILLED -> {
                val model = availableModels.firstOrNull { it.id == crashedId }
                if (strikeTwice(crashedId) && model != null) {
                    prefs.edit().putString(KEY_NO_AUTO_LOAD_ID, crashedId).commit()
                    AppErrors.report(
                        context, ErrorKind.ENGINE, uiText(R.string.error_model_too_big_title, model.name),
                        uiText(R.string.error_model_too_big, model.name)
                    )
                }
                return null
            }
            LastExit.ORDINARY -> {
                Log.w(TAG, "The app was closed while loading $crashedId; keeping it")
                return null
            }
        }
        if (crashedId == DENOISER_DIR) {
            // The file was checked against its checksum, so downloading it again would crash
            // again: noise removal stays off until the app is updated
            Log.e(TAG, "Loading the noise remover crashed the app last time; turning it off for this version")
            denoiserModelFile().delete()
            prefs.edit().putInt(KEY_DENOISER_CRASHED_VERSION, BuildConfig.VERSION_CODE).commit()
            AppErrors.report(
                context, ErrorKind.ENGINE,
                uiText(R.string.error_denoiser_title),
                uiText(R.string.error_denoiser)
            )
            return null
        }
        if (crashedId == VAD_DIR) {
            Log.e(TAG, "Loading the speech detector crashed the app last time; removing it so a checked copy is downloaded")
            vadModelFile().delete()
            return null
        }
        val model = availableModels.firstOrNull { it.id == crashedId } ?: return null
        Log.e(TAG, "Loading ${model.id} crashed the app last time; removing its files")
        getModelDirectory(model).deleteRecursively()
        // For an unknown reason it may be fetched again: the file is not proven bad
        if (exit == LastExit.CRASHED) trials.installedFileFailed(model.id) else trials.forget(model.id)
        AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_model_removed), damagedModelMessage(model))
        return model
    }

    /**
     * Removes model files that no current catalogue entry can load:
     * - the old flat models/sherpa-onnx folder (it held the retired English 20M model), and
     * - folders of models that were dropped from the catalogue.
     * Runs once per process; safe to call from any thread.
     */
    fun migrateLegacyFlatInstall() {
        if (legacyMigrationDone) return
        synchronized(migrationLock) {
            if (legacyMigrationDone) return
            try {
                val legacyDir = File(context.filesDir, LEGACY_FLAT_DIR)
                if (legacyDir.exists()) {
                    Log.i(TAG, "Deleting legacy flat model folder (retired model)")
                    legacyDir.deleteRecursively()
                }
                val knownIds = availableModels.map { it.id }.toSet() + VAD_DIR + DENOISER_DIR
                getModelsDirectory().listFiles()?.forEach { dir ->
                    if (dir.isDirectory && dir.name !in knownIds) {
                        if (dir.name.endsWith(STAGING_SUFFIX)) {
                            Log.i(TAG, "Deleting unfinished install ${dir.name}")
                        } else {
                            Log.i(TAG, "Deleting retired model folder ${dir.name}")
                        }
                        dir.deleteRecursively()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Legacy model cleanup failed: ${e.message}")
            } finally {
                legacyMigrationDone = true
            }
        }
    }

    /**
     * When there is no saved selection (first run, or the saved model was retired), prefer the
     * default model if it is installed, otherwise any installed model.
     */
    private fun chooseInitialSelectionIfUnset(ready: Set<String>) {
        synchronized(selectionLock) {
            val mode = _mode.value
            val saved = prefs.getString(selectionKey(mode), null)
            if (saved != null && availableModels.any { it.id == saved && it.mode == mode }) return
            val pick = availableModels.firstOrNull { it.id == defaultModelId(mode) && it.id in ready }
                ?: availableModels.firstOrNull { it.mode == mode && it.id in ready }
                ?: return
            _selectedModel.value = pick
            prefs.edit().putString(selectionKey(mode), pick.id).apply()
            refreshChosenModelIds()
        }
    }

    /**
     * After [model] is downloaded: if its latency has no installed model yet, [model] becomes
     * that latency's model. Downloading is not choosing, so the latency only changes when the
     * current one has no installed model either.
     */
    private fun adoptIfLatencyHasNoInstalledModel(model: AsrModelConfig, ready: Set<String>) {
        synchronized(selectionLock) {
            if (savedSelection(model.mode).id in ready && savedSelection(model.mode).id != model.id) return
            prefs.edit().putString(selectionKey(model.mode), model.id).apply()
            if (_mode.value == model.mode) {
                _selectedModel.value = model
            } else if (_selectedModel.value.id !in ready) {
                // Nothing usable was selected (first download): without this the main screen
                // kept asking for a model although one had just been installed
                _mode.value = model.mode
                prefs.edit().putString(KEY_MODE, model.mode.name).apply()
                _selectedModel.value = model
            }
            refreshChosenModelIds()
        }
    }

    suspend fun refreshAvailableStorage(): Long = withContext(Dispatchers.IO) {
        try {
            val statFs = StatFs(context.filesDir.path)
            val availableBytes = statFs.availableBlocksLong * statFs.blockSizeLong
            val mb = availableBytes / (1024L * 1024L)
            _availableStorageMb.value = mb
            mb
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading StatFs on IO dispatcher: ${e.message}")
            _availableStorageMb.value
        }
    }

    suspend fun refreshReadyModels(): Set<String> = withContext(Dispatchers.IO) {
        val ready = mutableSetOf<String>()
        for (model in availableModels) {
            if (checkModelFilesOnDisk(model)) {
                ready.add(model.id)
            }
        }
        _readyModelIds.value = ready
        _needsDetectorIds.value = availableModels.filter { isOnlyMissingDetector(it) }.map { it.id }.toSet()
        _failedModelIds.value = availableModels.map { it.id }.filter { trials.hasFailed(it) }.toSet()
        ready
    }

    /** Deletes temporary files of downloads that can't be continued. */
    fun cleanupOrphanedTempFiles() {
        val archives = availableModels.map { archiveFile(it).name }.toSet()
        val notes = listOf(ResumableDownload.ETAG_SUFFIX, ResumableDownload.COMPLETE_SUFFIX)
        getModelsDirectory().listFiles()?.filter { it.isFile }?.forEach { file ->
            val archive = notes.fold(file.path) { path, note -> path.removeSuffix(note) }
            val canContinue = File(archive).name in archives && notes.any { File(archive + it).exists() }
            if (!canContinue) file.delete()
        }
    }

    private fun archiveFile(model: AsrModelConfig) = File(getModelsDirectory(), model.id + ARCHIVE_SUFFIX)

    private fun archiveDownload(model: AsrModelConfig) = ResumableDownload(httpClient, model.downloadUrl, archiveFile(model), retryDelaysMs)

    private fun refreshPartialDownloads() {
        _partialDownloads.value = availableModels.associate { it.id to archiveDownload(it).bytesHere() }.filterValues { it > 0 }
    }

    /** Throws away what is left of an interrupted download of [model]. */
    fun discardPartialDownload(model: AsrModelConfig) {
        scope.launch {
            if (_activeDownloadId.value == model.id) return@launch
            archiveDownload(model).discard()
            if (_lastDownloadId.value == model.id) _downloadState.value = ModelDownloadState.NotDownloaded
            refreshPartialDownloads()
            refreshAvailableStorage()
        }
    }

    /** Stops the running download or unpacking and deletes what it had fetched. */
    fun cancelDownload() {
        activeDownload?.cancel()
        activeDownloadJob?.cancel()
    }

    /**
     * Selects [model] as the one the speech engine loads, and remembers it across restarts.
     * The engine loads exactly this model; it never falls back to another installed one.
     */
    fun selectModel(model: AsrModelConfig) {
        synchronized(selectionLock) {
            // Picking a model of the other kind also switches Speed/Accuracy
            if (model.mode != _mode.value) {
                _mode.value = model.mode
                prefs.edit().putString(KEY_MODE, model.mode.name).apply()
            }
            _selectedModel.value = model
            prefs.edit().putString(selectionKey(model.mode), model.id).apply()
            refreshChosenModelIds()
        }
    }

    fun getModelsDirectory(): File {
        val dir = File(context.filesDir, "models")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun getModelDirectory(model: AsrModelConfig): File {
        return File(getModelsDirectory(), model.id)
    }

    /**
     * Checks if all required model files exist and are non-empty.
     * Uses in-memory StateFlow cache to avoid blocking the main UI thread during Compose recomposition.
     */
    fun isModelReady(model: AsrModelConfig): Boolean {
        return _readyModelIds.value.contains(model.id) || checkModelFilesOnDisk(model)
    }

    /**
     * Checks if the currently selected ASR model is installed. Does not change the selection.
     */
    fun isSelectedModelReady(): Boolean = checkModelFilesOnDisk(_selectedModel.value)

    /**
     * Checks disk files for the given model. Strictly called on Dispatchers.IO.
     */
    fun checkModelFilesOnDisk(model: AsrModelConfig): Boolean {
        return resolveFilesForModel(model) != null
    }

    /**
     * Resolves model files for a specific model from its own folder, models/<model id>/.
     */
    fun resolveFilesForModel(model: AsrModelConfig): ResolvedModelFiles? {
        migrateLegacyFlatInstall()
        return resolveFilesInModelDir(model)
    }

    private fun resolveFilesInModelDir(
        model: AsrModelConfig,
        dir: File = getModelDirectory(model),
        requireVad: Boolean = true
    ): ResolvedModelFiles? {
        val needsVad = requireVad && model.mode == RecognitionMode.ACCURACY
        if (needsVad && !isVadInstalled()) return null
        return findModelFiles(model, dir, vadModelFile().takeIf { needsVad })
    }

    // ---- Speech detector (Silero VAD) for Accuracy mode ----

    fun vadModelFile(): File = File(File(getModelsDirectory(), VAD_DIR), VAD_FILENAME)

    fun isVadInstalled(): Boolean = hasUsableModelFile(vadModelFile(), 100_000L)

    private fun isOnlyMissingDetector(model: AsrModelConfig): Boolean =
        model.mode == RecognitionMode.ACCURACY && !isVadInstalled() &&
            resolveFilesInModelDir(model, requireVad = false) != null

    /** Downloads the small speech detector model if it is missing. Throws on failure. */
    private fun ensureVadInstalled() {
        if (isVadInstalled()) return
        downloadSingleFile(VAD_URL, vadModelFile(), minBytes = 100_000L, sha256 = VAD_SHA256, label = "Speech detector")
    }

    // ---- Noise remover (GTCRN) used before speech recognition ----

    fun denoiserModelFile(): File = File(File(getModelsDirectory(), DENOISER_DIR), DENOISER_FILENAME)

    fun isDenoiserInstalled(): Boolean = hasUsableModelFile(denoiserModelFile(), DENOISER_MIN_BYTES)

    /** False after the noise remover crashed the app on load, until the app is updated. */
    fun isDenoiserAllowed(): Boolean =
        prefs.getInt(KEY_DENOISER_CRASHED_VERSION, -1) != BuildConfig.VERSION_CODE

    /**
     * Downloads the noise remover (0.5 MB) if it is missing. Blocking; call it off the main
     * thread. Throws on failure; a short time limit keeps a bad connection from holding up Start.
     */
    fun ensureDenoiserInstalled() {
        if (isDenoiserInstalled() || !isDenoiserAllowed()) return
        downloadSingleFile(
            DENOISER_URL, denoiserModelFile(), minBytes = DENOISER_MIN_BYTES, sha256 = DENOISER_SHA256,
            label = "Noise remover", client = httpClient.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
        )
    }

    /**
     * Downloads one model file to [target]: into a temporary file first, checked (size, and
     * [sha256] when given), then moved into place in one step, so a cut-off or wrong download
     * never looks installed.
     */
    private fun downloadSingleFile(
        url: String,
        target: File,
        minBytes: Long,
        sha256: String?,
        label: String,
        client: OkHttpClient = httpClient
    ) {
        requireHttpsUrl(url)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.download")
        val request = Request.Builder().url(url).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("$label download failed (HTTP ${response.code})")
                val body = response.body ?: throw IOException("Empty response body")
                body.byteStream().use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
            }
            if (temp.length() < minBytes) throw IOException("$label download is incomplete")
            if (sha256 != null && !sha256.equals(sha256Of(temp), ignoreCase = true)) {
                throw IOException("$label download is damaged (checksum mismatch)")
            }
            // rename() replaces an old target file in one step on Android
            if (!temp.renameTo(target)) throw IOException("$label could not be installed")
        } finally {
            // A download cut off part-way leaves no partial file behind
            if (temp.exists()) temp.delete()
        }
        Log.i(TAG, "$label installed (${target.length()} bytes)")
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    /**
     * Deletes everything in the model's folder except the files that are loaded and the safe
     * token list (see JniSafeTokens). Archives also ship other precision variants, test audio
     * and scripts.
     */
    fun pruneUnusedFiles(model: AsrModelConfig, dir: File = getModelDirectory(model)) {
        val resolved = resolveFilesInModelDir(model, dir) ?: return
        val safeTokens = File(resolved.tokensFile.parentFile, JniSafeTokens.SAFE_TOKENS_FILENAME)
        val keep = listOfNotNull(resolved.encoderFile, resolved.encoderWeightsFile, resolved.decoderFile, resolved.joinerFile, resolved.tokensFile, safeTokens)
            .map { it.canonicalPath }
            .toSet()
        var freed = 0L
        dir.walkBottomUp().forEach { file ->
            if (file == dir) return@forEach
            if (file.isFile && file.canonicalPath !in keep) {
                freed += file.length()
                file.delete()
            } else if (file.isDirectory && file.listFiles().isNullOrEmpty()) {
                file.delete()
            }
        }
        if (freed > 0) Log.i(TAG, "Removed ${freed / (1024 * 1024)} MB of unused files from ${model.id}")
    }

    /**
     * Resolves the files of the selected model, and only the selected model.
     * Returns null when it is not installed, even if other models are.
     */
    fun resolveSelectedModelFiles(): ResolvedModelFiles? = resolveFilesForModel(_selectedModel.value)

    /**
     * Downloads and installs [model] into its own folder, models/<model id>/. An interrupted
     * download is continued. Only one runs at a time; null if another one is still running.
     */
    fun downloadModelInBackground(model: AsrModelConfig): Job? {
        synchronized(this) {
            if (_activeDownloadId.value != null) {
                Log.w(TAG, "Download of ${model.id} ignored: ${_activeDownloadId.value} is still downloading")
                return null
            }
            _activeDownloadId.value = model.id
            _lastDownloadId.value = model.id
            _downloadState.value = ModelDownloadState.Downloading(0, model.totalSizeBytes, 0f)
            AppErrors.clear(ErrorKind.DOWNLOAD)
            val job = scope.launch { downloadAndInstall(model) }
            activeDownloadJob = job
            job.invokeOnCompletion {
                activeDownload = null
                activeDownloadJob = null
                _activeDownloadId.value = null
            }
            return job
        }
    }

    /** Why the installed [model] must not be loaded, or null if it may. */
    suspend fun reasonNotToLoad(model: AsrModelConfig): String? = trials.reasonNotToLoad(model.id, model.name) {
        tryOut(TrialRequest(model.id, getModelDirectory(model)))
    }

    private suspend fun downloadAndInstall(model: AsrModelConfig) {
        val targetDir = getModelDirectory(model)
        val download = archiveDownload(model)
        // Unpacked here first, so a half-unpacked model is never seen as installed (loading one
        // crashes the native loader)
        val stagingDir = File(getModelsDirectory(), "${model.id}$STAGING_SUFFIX")
        activeDownload = download

        try {
            if (isOnlyMissingDetector(model)) {
                ensureVadInstalled()
                finishInstall(model)
                return
            }
            requireHttpsUrl(model.downloadUrl)
            if (trials.hasFailed(model.id) && trials.hasFailed(model.id, download.tagOnServer())) {
                fail(model, uiText(R.string.error_not_installed_title), uiText(R.string.error_model_same_file, model.name))
                return
            }
            val requiredMb = requiredStorageMb(model, download.bytesHere())
            val availableMb = refreshAvailableStorage()
            if (availableMb < requiredMb) {
                fail(model, uiText(R.string.error_storage_title), uiText(R.string.error_storage, model.name, requiredMb, availableMb))
                return
            }

            // Accuracy-mode models need the speech detector (under 1 MB) to find phrases
            if (model.mode == RecognitionMode.ACCURACY) ensureVadInstalled()
            // Both latencies use the noise remover; without it, audio is used as it is
            try {
                ensureDenoiserInstalled()
            } catch (e: IOException) {
                Log.w(TAG, "Noise remover download failed: ${e.message}")
            }

            val markWaiting = {
                (_downloadState.value as? ModelDownloadState.Downloading)?.let { _downloadState.value = it.copy(isWaiting = true) }
                Unit
            }
            download.run(onWaiting = markWaiting) { done, total ->
                val size = if (total > 0) total else model.totalSizeBytes
                _downloadState.value = ModelDownloadState.Downloading(done, size, (done.toFloat() / size).coerceIn(0f, 1f))
            }

            _downloadState.value = ModelDownloadState.Extracting("", 0f)
            val unpackStartMs = System.currentTimeMillis()
            val archive = archiveFile(model)
            stagingDir.deleteRecursively()
            stagingDir.mkdirs()
            val job = kotlin.coroutines.coroutineContext
            val sha256 = try {
                extractTarBz2(archive, stagingDir, model.fileNames, { job.ensureActive() }) { entryName, progress ->
                    _downloadState.value = ModelDownloadState.Extracting(entryName, progress)
                }
            } catch (e: IOException) {
                // A damaged archive would fail the same way every time it is continued
                if (!e.isStorageFull()) download.discard()
                throw e
            }
            Log.i(TAG, "Unpacked ${model.id} in ${(System.currentTimeMillis() - unpackStartMs) / 1000} s")
            val isKnownFile = sha256 == model.archiveSha256
            if (!isKnownFile) Log.w(TAG, "The archive of ${model.id} is not the one that was tested: $sha256")

            // Verify, then move the complete model into place in one step
            if (resolveFilesInModelDir(model, stagingDir) == null) {
                download.discard()
                fail(model, uiText(R.string.error_not_installed_title), uiText(R.string.error_not_installed, model.name))
                return
            }
            _downloadState.value = ModelDownloadState.Testing
            when (tryOut(TrialRequest(model.id, stagingDir))) {
                TrialResult.WORKS -> trials.passed(model.id)
                TrialResult.BROKEN -> {
                    trials.failed(model.id, download.tagHere())
                    download.discard()
                    refreshReadyModels()
                    val message = if (isKnownFile) R.string.error_model_does_not_work else R.string.error_model_changed
                    fail(model, uiText(R.string.error_not_installed_title), uiText(message, model.name))
                    return
                }
                // The archive stays, so trying again needs no new download
                TrialResult.NOT_CHECKED -> {
                    fail(model, uiText(R.string.error_not_installed_title), uiText(R.string.error_model_not_tested, model.name))
                    return
                }
            }
            targetDir.deleteRecursively()
            if (!stagingDir.renameTo(targetDir)) throw IOException("Could not move the unpacked model into place")
            trials.installed(model.id, download.tagHere())
            download.discard()
            finishInstall(model)
        } catch (e: CancellationException) {
            download.discard()
            _downloadState.value = ModelDownloadState.NotDownloaded
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Installing ${model.id} failed", e)
            fail(model, uiText(R.string.error_not_downloaded_title), downloadErrorMessage(e, download.bytesHere() > 0))
        } finally {
            stagingDir.deleteRecursively()
            refreshPartialDownloads()
        }
    }

    private suspend fun finishInstall(model: AsrModelConfig) {
        adoptIfLatencyHasNoInstalledModel(model, refreshReadyModels())
        _downloadState.value = ModelDownloadState.Ready(getModelDirectory(model))
        refreshAvailableStorage()
    }

    private fun fail(model: AsrModelConfig, title: String, message: String) {
        _downloadState.value = ModelDownloadState.Error(message)
        AppErrors.report(context, ErrorKind.DOWNLOAD, title, if (model.name in message) message else "${model.name}: $message")
    }

    /** The rest of the archive, plus the unpacked files kept from it, plus some room to breathe. */
    private fun requiredStorageMb(model: AsrModelConfig, alreadyHereBytes: Long): Long =
        ((model.totalSizeBytes - alreadyHereBytes).coerceAtLeast(0L) / (1024L * 1024L)) + (model.memoryMb * 11L / 10L) + 100L

    /**
     * Deletes the model's folder to reclaim storage. This is the only place a model's files live,
     * so a deleted model can no longer be loaded. If the selected model is deleted and another
     * model is installed, that one becomes the selection.
     */
    suspend fun deleteModel(model: AsrModelConfig = _selectedModel.value): Boolean = withContext(Dispatchers.IO) {
        migrateLegacyFlatInstall()
        val dir = getModelDirectory(model)
        val success = if (dir.exists()) dir.deleteRecursively() else true
        archiveDownload(model).discard()
        trials.forget(model.id)
        refreshPartialDownloads()
        val ready = refreshReadyModels()
        // If this was the model kept for its latency (current or not), keep another installed
        // model of that latency instead. The latency itself is not changed.
        synchronized(selectionLock) {
            if (savedSelection(model.mode).id == model.id) {
                availableModels.firstOrNull { it.mode == model.mode && it.id in ready }?.let { fallback ->
                    prefs.edit().putString(selectionKey(model.mode), fallback.id).apply()
                    if (_mode.value == model.mode) _selectedModel.value = fallback
                }
                refreshChosenModelIds()
            }
        }
        refreshAvailableStorage()
        success
    }

    /**
     * Extracted model files are loaded by native code, so only fetch archives over HTTPS.
     * Throws IllegalArgumentException, which the download reports as an error state.
     */
    private fun requireHttpsUrl(url: String) {
        require(url.startsWith("https://", ignoreCase = true)) { "Insecure model download URL (HTTPS required): $url" }
    }

    /**
     * Unpacks only the files in [wanted]; archives also hold test audio and bigger variants.
     * Returns the SHA-256 of the whole archive.
     */
    internal fun extractTarBz2(
        archiveFile: File,
        targetDirectory: File,
        wanted: Set<String>,
        checkActive: () -> Unit = {},
        onProgress: (entryName: String, progress: Float) -> Unit = { _, _ -> }
    ): String {
        val targetRoot = targetDirectory.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        var currentName = ""
        val digest = MessageDigest.getInstance("SHA-256")
        val archiveInput = ProgressInputStream(DigestInputStream(FileInputStream(archiveFile), digest), archiveFile.length(), { percent ->
            checkActive()
            onProgress(currentName, percent / 100f)
        })
        archiveInput.use { input ->
            TarArchiveInputStream(BZip2CompressorInputStream(input)).let { tarIn ->
                while (true) {
                    val entry = tarIn.nextEntry ?: break
                    val newFile = File(targetDirectory, entry.name)
                    // Protect against Zip/Tar Slip vulnerability
                    if (!newFile.canonicalPath.startsWith(targetRoot) && newFile.canonicalPath != targetDirectory.canonicalPath) {
                        throw SecurityException("Archive entry is outside of its folder: ${entry.name}")
                    }
                    if (entry.isDirectory || newFile.name !in wanted) continue
                    newFile.parentFile?.mkdirs()
                    currentName = newFile.name
                    FileOutputStream(newFile).use { output ->
                        while (true) {
                            checkActive()
                            val count = tarIn.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            // The tar ends before its padding does; the checksum needs every byte
            while (input.read(buffer) >= 0) checkActive()
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
