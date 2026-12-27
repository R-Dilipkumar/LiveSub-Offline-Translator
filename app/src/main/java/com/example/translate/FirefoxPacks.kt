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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Firefox's models on this phone, by language code: which are here, downloading and deleting them. */
class FirefoxPacks(
    private val context: Context,
    private val scope: CoroutineScope,
    private val models: List<FirefoxModel> = if (FirefoxModels.isSupported) FirefoxModels.all else emptyList(),
    httpClient: Lazy<OkHttpClient> = lazy { OkHttpClient() },
    /** False when the engine doesn't work on this phone. */
    private val isEngineAllowed: () -> Boolean = { true },
    private val onChanged: suspend () -> Unit
) {
    private val client by httpClient
    // Not in backups: they can be downloaded again
    private val root = File(context.noBackupFilesDir, "firefox")

    /** The languages it is offered for on this phone. */
    val offered: Map<String, FirefoxModel> = models.associateBy { it.language }

    private val _installed = MutableStateFlow(models.filter(::isComplete).map { it.language }.toSet())
    val installed: StateFlow<Set<String>> = _installed.asStateFlow()

    private val _downloading = MutableStateFlow<Set<String>>(emptySet())
    val downloading: StateFlow<Set<String>> = _downloading.asStateFlow()

    // Why the last download failed, by language code
    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    fun directoryOf(model: FirefoxModel) = File(root, "${model.language}-en")

    /** The installed model for this pair, or null when there is none that works here. */
    fun modelFor(source: String, target: String): FirefoxModel? =
        FirefoxModels.forPair(source, target)?.takeIf { it.language in _installed.value && isEngineAllowed() }

    private fun isComplete(model: FirefoxModel) = model.files.all { File(directoryOf(model), it.name).length() == it.bytes }

    fun download(language: String) {
        val model = offered[language] ?: return
        // One at a time per language, also for quick double taps
        if (language in _downloading.value) return
        _downloading.update { it + language }
        _errors.update { it - language }
        scope.launch(Dispatchers.IO) {
            try {
                install(model)
                _installed.update { it + language }
                onChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.e(TAG, "Could not install Firefox's $language model", e)
                fail(language, reasonFor(e))
            } finally {
                _downloading.update { it - language }
            }
        }
    }

    private fun reasonFor(error: IOException): String = when {
        !context.hasInternet() -> uiText(R.string.pack_error_offline)
        isStorageLow() -> uiText(R.string.pack_error_storage)
        else -> uiText(R.string.pack_error_server, error.localizedMessage)
    }

    private fun isStorageLow() = StatFs(context.filesDir.path).availableBytes < MIN_FREE_BYTES

    private fun fail(language: String, reason: String) {
        _errors.update { it + (language to reason) }
        AppErrors.notifyIfHidden(context, uiText(R.string.pack_error_title, uiLanguageName(language)), reason)
    }

    /** Into a folder of its own first, so a cut-off download never looks installed. */
    private suspend fun install(model: FirefoxModel) {
        if (isStorageLow()) throw IOException("Not enough storage")
        val staging = File(root, "${model.language}-en.installing")
        staging.deleteRecursively()
        try {
            if (!staging.mkdirs()) throw IOException("Could not create a folder")
            for (file in model.files) fetch(model.urlOf(file), file, File(staging, file.name))
            val target = directoryOf(model)
            target.deleteRecursively()
            if (!staging.renameTo(target)) throw IOException("Could not move the model into place")
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun fetch(url: String, expected: FirefoxFile, target: File) {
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
                    }
                }
            }
        }
        // The engine reads it in native code, so only the exact known file may get there
        if (digest.toHex() != expected.sha256) throw IOException("${expected.name} is not the expected file")
    }

    /** [release] frees the model: nothing can load it again once it no longer counts as installed. */
    suspend fun delete(language: String, release: suspend () -> Unit): Boolean = withContext(Dispatchers.IO) {
        val model = offered[language] ?: return@withContext false
        _installed.update { it - language }
        release()
        val isDeleted = directoryOf(model).deleteRecursively()
        onChanged()
        isDeleted
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        const val MIN_FREE_BYTES = 120L * 1024 * 1024
    }
}
