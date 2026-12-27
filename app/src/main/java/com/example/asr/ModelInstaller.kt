package com.example.asr

import android.content.Context
import android.util.Log
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.i18n.uiText
import com.example.sha256Of
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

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

/** Downloads a model, unpacks it, tries it, and only then moves it into place. */
class ModelInstaller(
    private val context: Context,
    private val scope: CoroutineScope,
    private val storage: ModelStorage,
    private val trials: TrialRecords,
    private val crashGuard: LoadCrashGuard,
    private val tryOut: suspend (TrialRequest) -> TrialResult,
    lazyHttpClient: Lazy<OkHttpClient>,
    private val retryDelaysMs: List<Long>,
    /** Files were installed, or a file turned out not to work. */
    private val onModelsChanged: suspend (installed: DownloadableModel?) -> Unit
) {
    private val httpClient by lazyHttpClient

    // Of the latest download only (lastDownloadId)
    private val _downloadState = MutableStateFlow<ModelDownloadState>(ModelDownloadState.NotDownloaded)
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    // The model of the latest download attempt, so a download error shows on that model
    private val _lastDownloadId = MutableStateFlow<String?>(null)
    val lastDownloadId: StateFlow<String?> = _lastDownloadId.asStateFlow()

    // Id of the model being downloaded or unpacked, or null. Only one download runs at a time.
    private val _activeDownloadId = MutableStateFlow<String?>(null)
    val activeDownloadId: StateFlow<String?> = _activeDownloadId.asStateFlow()
    @Volatile private var activeDownload: ResumableDownload? = null
    @Volatile private var activeJob: Job? = null

    // Bytes already here of downloads that were interrupted, by model id: they can be continued
    private val _partialDownloads = MutableStateFlow<Map<String, Long>>(emptyMap())
    val partialDownloads: StateFlow<Map<String, Long>> = _partialDownloads.asStateFlow()

    /** Ends an install with a message for the user. */
    private class NotInstalled(val title: String, override val message: String) : Exception(message)

    /**
     * Downloads and installs [model]. An interrupted download is continued. Only one runs at a
     * time; null if another one is still running.
     */
    fun downloadInBackground(model: DownloadableModel): Job? {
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
            activeJob = job
            job.invokeOnCompletion {
                activeDownload = null
                activeJob = null
                _activeDownloadId.value = null
            }
            return job
        }
    }

    /** Stops the running download or unpacking and deletes what it had fetched. */
    fun cancelDownload() {
        activeDownload?.cancel()
        activeJob?.cancel()
    }

    /** Throws away what is left of an interrupted download of [model]. */
    fun discardPartialDownload(model: DownloadableModel) {
        scope.launch {
            if (_activeDownloadId.value == model.id) return@launch
            downloadOf(model).discard()
            if (_lastDownloadId.value == model.id) _downloadState.value = ModelDownloadState.NotDownloaded
            refreshPartialDownloads()
            storage.refreshAvailableMb()
        }
    }

    fun refreshPartialDownloads() {
        _partialDownloads.value = ModelCatalog.downloadable.associate { it.id to downloadOf(it).bytesHere() }.filterValues { it > 0 }
    }

    /** Deletes the files of [model] and what is left of its download. */
    fun delete(model: DownloadableModel): Boolean {
        val dir = storage.directoryOf(model)
        val isDeleted = !dir.exists() || dir.deleteRecursively()
        downloadOf(model).discard()
        trials.forget(model.id)
        refreshPartialDownloads()
        return isDeleted
    }

    private fun downloadOf(model: DownloadableModel) = ResumableDownload(httpClient, model.downloadUrl, storage.archiveOf(model), retryDelaysMs)

    private suspend fun downloadAndInstall(model: DownloadableModel) {
        val download = downloadOf(model)
        // Unpacked here first, so a half-unpacked model is never seen as installed (loading one
        // crashes the native loader)
        val staging = storage.stagingDirectoryOf(model)
        activeDownload = download
        try {
            if (model is AsrModelConfig && storage.isOnlyMissingDetector(model)) {
                ensureInstalled(HelperModel.DETECTOR)
            } else {
                checkBeforeDownload(model, download)
                if (model is AsrModelConfig) fetchHelpers(model)
                fetchArchive(model, download)
                val isKnownFile = unpack(model, download, staging)
                tryBeforeInstall(model, download, staging, isKnownFile)
                moveIntoPlace(model, download, staging)
            }
            // Installed now: a Cancel from here on is too late, and must not leave the lists behind
            withContext(NonCancellable) {
                onModelsChanged(model)
                _downloadState.value = ModelDownloadState.Ready(storage.directoryOf(model))
                storage.refreshAvailableMb()
            }
        } catch (e: CancellationException) {
            download.discard()
            _downloadState.value = ModelDownloadState.NotDownloaded
            throw e
        } catch (e: NotInstalled) {
            fail(model, e.title, e.message)
        } catch (e: Throwable) {
            Log.e(TAG, "Installing ${model.id} failed", e)
            fail(model, uiText(R.string.error_not_downloaded_title), downloadErrorMessage(e, download.bytesHere() > 0))
        } finally {
            staging.deleteRecursively()
            refreshPartialDownloads()
        }
    }

    private suspend fun checkBeforeDownload(model: DownloadableModel, download: ResumableDownload) {
        requireHttpsUrl(model.downloadUrl)
        if (trials.hasFailed(model.id) && trials.hasFailed(model.id, download.tagOnServer())) {
            throw NotInstalled(uiText(R.string.error_not_installed_title), uiText(R.string.error_model_same_file, model.name))
        }
        val requiredMb = requiredStorageMb(model, download.bytesHere())
        val availableMb = storage.refreshAvailableMb()
        if (availableMb < requiredMb) {
            throw NotInstalled(uiText(R.string.error_storage_title), uiText(R.string.error_storage, model.name, requiredMb, availableMb))
        }
    }

    /** The rest of the archive, plus the unpacked files kept from it, plus some room to breathe. */
    private fun requiredStorageMb(model: DownloadableModel, alreadyHereBytes: Long): Long =
        ((model.totalSizeBytes - alreadyHereBytes).coerceAtLeast(0L) / (1024L * 1024L)) + (model.memoryMb * 11L / 10L) + 100L

    private fun fetchHelpers(model: AsrModelConfig) {
        if (model.mode == RecognitionMode.ACCURACY) ensureInstalled(HelperModel.DETECTOR)
        // Both latencies use the noise remover; without it, audio is used as it is
        try {
            ensureInstalled(HelperModel.DENOISER)
        } catch (e: IOException) {
            Log.w(TAG, "Noise remover download failed: ${e.message}")
        }
    }

    private suspend fun fetchArchive(model: DownloadableModel, download: ResumableDownload) {
        val markWaiting = {
            (_downloadState.value as? ModelDownloadState.Downloading)?.let { _downloadState.value = it.copy(isWaiting = true) }
            Unit
        }
        download.run(onWaiting = markWaiting) { done, total ->
            // It comes for every 64 KB, but only whole megabytes are shown
            val shown = _downloadState.value as? ModelDownloadState.Downloading
            if (shown != null && !shown.isWaiting && shown.bytesDownloaded > 0 && shown.bytesDownloaded / BYTES_PER_MB == done / BYTES_PER_MB && done != total) return@run
            val size = if (total > 0) total else model.totalSizeBytes
            _downloadState.value = ModelDownloadState.Downloading(done, size, (done.toFloat() / size).coerceIn(0f, 1f))
        }
    }

    /** True if the archive is the one this app version was tested with. */
    private suspend fun unpack(model: DownloadableModel, download: ResumableDownload, staging: File): Boolean {
        _downloadState.value = ModelDownloadState.Extracting("", 0f)
        staging.deleteRecursively()
        staging.mkdirs()
        val job = currentCoroutineContext()
        val sha256 = try {
            unpackModelArchive(storage.archiveOf(model), staging, model.fileNames, { job.ensureActive() }) { fileName, progress ->
                _downloadState.value = ModelDownloadState.Extracting(fileName, progress)
            }
        } catch (e: IOException) {
            // A damaged archive would fail the same way every time it is continued
            if (!e.isStorageFull()) download.discard()
            throw e
        }
        if (!storage.isComplete(staging, model)) {
            download.discard()
            throw NotInstalled(uiText(R.string.error_not_installed_title), uiText(R.string.error_not_installed, model.name))
        }
        val isKnownFile = sha256 == model.archiveSha256
        if (!isKnownFile) Log.w(TAG, "The archive of ${model.id} is not the one that was tested: $sha256")
        return isKnownFile
    }

    private suspend fun tryBeforeInstall(model: DownloadableModel, download: ResumableDownload, staging: File, isKnownFile: Boolean) {
        _downloadState.value = ModelDownloadState.Testing
        when (tryOut(TrialRequest(model.id, staging))) {
            TrialResult.WORKS -> trials.passed(model.id)
            TrialResult.BROKEN -> {
                trials.failed(model.id, download.tagHere())
                download.discard()
                onModelsChanged(null)
                val message = if (isKnownFile) R.string.error_model_does_not_work else R.string.error_model_changed
                throw NotInstalled(uiText(R.string.error_not_installed_title), uiText(message, model.name))
            }
            // The archive stays, so trying again needs no new download
            TrialResult.NOT_CHECKED ->
                throw NotInstalled(uiText(R.string.error_not_installed_title), uiText(R.string.error_model_not_tested, model.name))
        }
    }

    private fun moveIntoPlace(model: DownloadableModel, download: ResumableDownload, staging: File) {
        val target = storage.directoryOf(model)
        target.deleteRecursively()
        if (!staging.renameTo(target)) throw IOException("Could not move the unpacked model into place")
        trials.installed(model.id, download.tagHere())
        download.discard()
    }

    private fun fail(model: DownloadableModel, title: String, message: String) {
        _downloadState.value = ModelDownloadState.Error(message)
        AppErrors.report(context, ErrorKind.DOWNLOAD, title, if (model.name in message) message else "${model.name}: $message")
    }

    /**
     * Downloads [helper] if it is missing, first into a temporary file, so a cut-off or wrong
     * download never looks installed. Blocking; throws on failure. The noise remover isn't
     * needed for subtitles, so a time limit keeps a bad connection from holding up Start.
     */
    @Synchronized // the start-up scan and a download can need the same one
    fun ensureInstalled(helper: HelperModel) {
        if (storage.isInstalled(helper)) return
        if (helper == HelperModel.DENOISER && !crashGuard.isDenoiserAllowed()) return
        val client = if (helper == HelperModel.DENOISER) httpClient.newBuilder().callTimeout(20, TimeUnit.SECONDS).build() else httpClient
        val target = storage.fileOf(helper)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.download")
        try {
            client.newCall(Request.Builder().url(helper.url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("${helper.label} download failed (HTTP ${response.code})")
                val body = response.body ?: throw IOException("Empty response body")
                body.byteStream().use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
            }
            if (sha256Of(temp) != helper.sha256) throw IOException("${helper.label} download is damaged (checksum mismatch)")
            // rename() replaces an old target file in one step on Android
            if (!temp.renameTo(target)) throw IOException("${helper.label} could not be installed")
        } finally {
            // A download cut off part-way leaves no partial file behind
            temp.delete()
        }
    }

    /** Extracted model files are loaded by native code, so only fetch archives over HTTPS. */
    private fun requireHttpsUrl(url: String) {
        require(url.startsWith("https://", ignoreCase = true)) { "Insecure model download URL (HTTPS required): $url" }
    }

    private companion object {
        const val TAG = "ModelManager"
        const val BYTES_PER_MB = 1024L * 1024L
    }
}
