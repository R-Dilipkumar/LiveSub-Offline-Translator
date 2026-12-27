package com.example.asr

import android.content.Context
import android.os.StatFs
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** The model files on this phone: each model has its own folder, models/<model id>/. */
class ModelStorage(private val context: Context) {
    private val _availableMb = MutableStateFlow(0L)
    val availableMb: StateFlow<Long> = _availableMb.asStateFlow()

    @Volatile private var retiredFilesRemoved = false
    private val removalLock = Any()

    val modelsDirectory: File get() = File(context.filesDir, "models").apply { mkdirs() }

    fun directoryOf(model: DownloadableModel): File = File(modelsDirectory, model.id)

    /** A model is unpacked here and moved into place only when complete. */
    fun stagingDirectoryOf(model: DownloadableModel): File = File(modelsDirectory, model.id + STAGING_SUFFIX)

    fun archiveOf(model: DownloadableModel): File = File(modelsDirectory, model.id + ARCHIVE_SUFFIX)

    fun fileOf(helper: HelperModel): File = File(File(modelsDirectory, helper.folder), helper.fileName)

    fun isInstalled(helper: HelperModel): Boolean = hasUsableModelFile(fileOf(helper), helper.minBytes)

    fun isInstalled(model: DownloadableModel): Boolean {
        removeRetiredFiles()
        return isComplete(directoryOf(model), model)
    }

    /** True if [dir] holds every file of [model]. */
    fun isComplete(dir: File, model: DownloadableModel): Boolean =
        if (model is AsrModelConfig) filesIn(dir, model) != null else model.fileNames.all { hasUsableModelFile(findFileInDir(dir, it), 1L) }

    /** The files to load for [model], or null when it isn't completely installed. */
    fun filesOf(model: AsrModelConfig): ResolvedModelFiles? {
        removeRetiredFiles()
        return filesIn(directoryOf(model), model)
    }

    /** The files of [model] in [dir], or null if one of them is missing or too small. */
    fun filesIn(dir: File, model: AsrModelConfig): ResolvedModelFiles? {
        if (model.mode == RecognitionMode.SPEED) return findModelFiles(model, dir, null)
        return if (isInstalled(HelperModel.DETECTOR)) findModelFiles(model, dir, fileOf(HelperModel.DETECTOR)) else null
    }

    /** A whole-phrase model that is complete but can't be used because the speech detector is missing. */
    fun isOnlyMissingDetector(model: AsrModelConfig): Boolean =
        model.mode == RecognitionMode.ACCURACY && !isInstalled(HelperModel.DETECTOR) && findModelFiles(model, directoryOf(model), null) != null

    suspend fun refreshAvailableMb(): Long = withContext(Dispatchers.IO) {
        try {
            _availableMb.value = StatFs(context.filesDir.path).availableBytes / (1024L * 1024L)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Could not read the free storage: ${e.message}")
        }
        _availableMb.value
    }

    /**
     * Removes model files that no current catalogue entry can load:
     * - the old flat models/sherpa-onnx folder (it held the retired English 20M model), and
     * - folders of models that were dropped from the catalogue, and unfinished installs.
     * Runs once per process; safe to call from any thread.
     */
    fun removeRetiredFiles() {
        if (retiredFilesRemoved) return
        synchronized(removalLock) {
            if (retiredFilesRemoved) return
            File(context.filesDir, LEGACY_FLAT_DIR).deleteRecursively()
            val known = ModelCatalog.downloadable.map { it.id }.toSet() + HelperModel.entries.map { it.folder }
            modelsDirectory.listFiles { file -> file.isDirectory && file.name !in known }?.forEach { dir ->
                Log.i(TAG, "Deleting the retired or unfinished model folder ${dir.name}")
                dir.deleteRecursively()
            }
            retiredFilesRemoved = true
        }
    }

    /** Deletes temporary files of downloads that can't be continued. */
    fun removeOrphanedDownloads() {
        val archives = ModelCatalog.downloadable.map { archiveOf(it).name }.toSet()
        val notes = listOf(ResumableDownload.ETAG_SUFFIX, ResumableDownload.COMPLETE_SUFFIX)
        modelsDirectory.listFiles { file -> file.isFile }?.forEach { file ->
            val archive = notes.fold(file.path) { path, note -> path.removeSuffix(note) }
            val canContinue = File(archive).name in archives && notes.any { File(archive + it).exists() }
            if (!canContinue) file.delete()
        }
    }

    /**
     * Deletes everything in the model's folder except the files that are loaded and the safe
     * token list (see JniSafeTokens). Archives also ship other precision variants, test audio
     * and scripts.
     */
    fun pruneUnusedFiles(model: AsrModelConfig) {
        val dir = directoryOf(model)
        val files = filesIn(dir, model) ?: return
        val safeTokens = File(files.tokensFile.parentFile, JniSafeTokens.SAFE_TOKENS_FILENAME)
        val keep = listOfNotNull(files.encoderFile, files.encoderWeightsFile, files.decoderFile, files.joinerFile, files.tokensFile, safeTokens)
            .map { it.canonicalPath }
            .toSet()
        var freed = 0L
        dir.walkBottomUp().filter { it != dir }.forEach { file ->
            if (file.isFile && file.canonicalPath !in keep) {
                freed += file.length()
                file.delete()
            } else if (file.isDirectory && file.listFiles().isNullOrEmpty()) {
                file.delete()
            }
        }
        if (freed > 0) Log.i(TAG, "Removed ${freed / (1024 * 1024)} MB of unused files from ${model.id}")
    }

    companion object {
        private const val TAG = "ModelManager"
        private const val ARCHIVE_SUFFIX = "_temp.archive"
        const val STAGING_SUFFIX = ".installing"
        // Old storage layout: one flat folder shared by every model
        const val LEGACY_FLAT_DIR = "models/sherpa-onnx"
    }
}
