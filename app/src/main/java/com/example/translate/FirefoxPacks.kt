package com.example.translate

import android.content.Context
import android.os.StatFs
import android.util.Log
import com.example.AppErrors
import com.example.R
import com.example.i18n.uiLanguageName
import com.example.i18n.uiText
import com.example.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/** Firefox's language packs on this phone: which are here, downloading and deleting them. */
class FirefoxPacks(
    private val context: Context,
    private val scope: CoroutineScope,
    val catalog: FirefoxCatalog = FirefoxCatalog.forThisPhone(context),
    httpClient: Lazy<OkHttpClient> = lazy { OkHttpClient() },
    /** False when the engine doesn't work on this phone. */
    val isEngineAllowed: () -> Boolean = { true },
    private val onChanged: suspend () -> Unit
) {
    private val client by httpClient
    // Not in backups: they can be downloaded again
    private val root = File(context.noBackupFilesDir, "firefox")
    // Two packs can share a model
    private val oneAtATime = Mutex()
    @Volatile private var deleting = emptySet<String>()
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _installed = MutableStateFlow(findInstalled())
    /** The languages whose pack is here. */
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    private val _downloading = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** The languages being downloaded, each with the percent that is here. */
    val downloading: StateFlow<Map<String, Int>> = _downloading.asStateFlow()

    // Why the last download failed, by language code
    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    fun directoryOf(model: FirefoxModel) = File(root, model.id)

    /** The models that take [source] to [target], or null when one isn't here or doesn't work here. */
    fun modelsFor(source: String, target: String): List<FirefoxModel>? {
        val needsPacks = setOf(source, target) - ENGLISH
        return catalog.modelsFor(source, target)?.takeIf { _installed.value.containsAll(needsPacks) && isEngineAllowed() }
    }

    /** What is still to be downloaded for [language]. */
    fun bytesToDownload(language: String): Long = missingModels(language).sumOf { it.downloadBytes }

    private fun missingModels(language: String) = catalog.modelsOf(language).filterNot(::isComplete)

    private fun findInstalled(): Set<String> {
        val folders = root.list().orEmpty().toSet()
        return (catalog.languages - deleting).filter { language -> catalog.modelsOf(language).all { it.id in folders && isComplete(it) } }.toSet()
    }

    private fun isComplete(model: FirefoxModel) = model.files.all { File(directoryOf(model), it.name).length() == it.bytes }

    fun download(language: String) {
        if (language !in catalog.languages) return
        // One at a time per language, also for quick double taps
        if (language in _downloading.value) return
        _downloading.update { it + (language to 0) }
        _errors.update { it - language }
        jobs[language] = scope.launch(Dispatchers.IO) {
            try {
                oneAtATime.withLock {
                    install(language)
                    _installed.value = findInstalled()
                }
                onChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.e(TAG, "Could not install Firefox's $language pack", e)
                fail(language, reasonFor(e))
            } finally {
                _downloading.update { it - language }
            }
        }
    }

    fun cancelDownloads() = jobs.values.forEach { it.cancel() }

    private fun reasonFor(error: IOException): String = when {
        !context.hasInternet() -> uiText(R.string.pack_error_offline)
        freeBytes() < MIN_FREE_BYTES -> uiText(R.string.pack_error_storage)
        else -> uiText(R.string.firefox_error_server, error.localizedMessage)
    }

    private fun freeBytes() = StatFs(context.filesDir.path).availableBytes

    private fun fail(language: String, reason: String) {
        _errors.update { it + (language to reason) }
        AppErrors.notifyIfHidden(context, uiText(R.string.pack_error_title, uiLanguageName(language)), reason)
    }

    private suspend fun install(language: String) {
        val models = missingModels(language)
        val total = models.sumOf { model -> model.files.sumOf { it.bytes } }
        var done = 0L
        for (model in models) {
            install(model) { bytes ->
                done += bytes
                val percent = (done * 100 / total).toInt()
                if (_downloading.value[language] != percent) _downloading.update { it + (language to percent) }
            }
        }
    }

    /** Into a folder of its own first, so a cut-off download never looks installed. */
    private suspend fun install(model: FirefoxModel, onWritten: (Int) -> Unit) {
        if (freeBytes() < MIN_FREE_BYTES) throw IOException("Not enough storage")
        val staging = File(root, "${model.id}.installing")
        staging.deleteRecursively()
        try {
            if (!staging.mkdirs()) throw IOException("Could not create a folder")
            for (file in model.files) fetch(model.urlOf(file), file, File(staging, file.name), onWritten)
            val target = directoryOf(model)
            target.deleteRecursively()
            if (!staging.renameTo(target)) throw IOException("Could not move the model into place")
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun fetch(url: String, expected: FirefoxFile, target: File, onWritten: (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty response")
            GZIPInputStream(body.byteStream()).use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        written += count
                        if (written > expected.bytes) throw IOException("${expected.name} is not the expected file")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        onWritten(count)
                    }
                }
            }
        }
        // The engine reads it in native code, so only the exact known file may get there
        if (digest.toHex() != expected.sha256) throw IOException("${expected.name} is not the expected file")
    }

    /** [release] frees the models: nothing can load them again once the pack no longer counts as installed. */
    suspend fun delete(language: String, release: suspend () -> Unit): Boolean = withContext(Dispatchers.IO) {
        // At once, also while another pack is still downloading
        deleting = deleting + language
        _installed.update { it - language }
        oneAtATime.withLock {
            release()
            // Croatian, Bosnian and Serbian share a model
            val stillUsed = _installed.value.flatMap { catalog.modelsOf(it) }.toSet()
            val isDeleted = (catalog.modelsOf(language) - stillUsed).all { directoryOf(it).deleteRecursively() }
            deleting = deleting - language
            onChanged()
            isDeleted
        }
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        const val ENGLISH = "en"
        // The biggest model is 50 MB unpacked
        const val MIN_FREE_BYTES = 120L * 1024 * 1024
    }
}
