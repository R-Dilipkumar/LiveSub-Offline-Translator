package com.example.translate

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.AppErrors
import com.example.R
import com.example.i18n.uiLanguageName
import com.example.i18n.uiText
import com.example.service.NotificationHelper
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** ML Kit's language packs on this phone: which are here, downloading and deleting them. */
class LanguagePacks(private val context: Context, private val scope: CoroutineScope, private val onChanged: suspend () -> Unit) {
    private val modelManager = try {
        RemoteModelManager.getInstance()
    } catch (e: Exception) {
        Log.w(TAG, "RemoteModelManager unavailable: ${e.message}")
        null
    }

    private val _downloaded = MutableStateFlow<Set<String>>(emptySet())
    val downloaded: StateFlow<Set<String>> = _downloaded.asStateFlow()

    /** False until ML Kit has said at least once which packs are here. */
    @Volatile var isKnown = false
        private set

    // ML Kit doesn't say how far along a download is
    private val _downloading = MutableStateFlow<Set<String>>(emptySet())
    val downloading: StateFlow<Set<String>> = _downloading.asStateFlow()

    // Why the last download of a pack failed, by language code
    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        try {
            val models = modelManager?.getDownloadedModels(TranslateRemoteModel::class.java)?.await() ?: return@withContext
            _downloaded.value = models.map { it.language }.toSet()
            isKnown = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load downloaded models: ${e.message}")
        }
    }

    /**
     * Asks ML Kit only the first time: the answer is refreshed on language change, after downloads
     * and after deletes, not once per translation.
     */
    suspend fun has(codes: Set<String>): Boolean {
        if (!isKnown) refresh()
        return _downloaded.value.containsAll(codes)
    }

    fun download(langCode: String) {
        // One at a time per pack, also for quick double taps
        if (langCode in _downloading.value) return
        _downloading.update { it + langCode }
        scope.launch {
            try {
                fetchAndReport(langCode)
            } finally {
                _downloading.update { it - langCode }
            }
        }
    }

    /** A failure is kept in [errors] for the pack's row. */
    private suspend fun fetchAndReport(langCode: String) {
        _errors.update { it - langCode }
        val error = when {
            modelManager == null -> uiText(R.string.pack_error_unavailable)
            // Asked first: without internet ML Kit just waits, for minutes
            !hasInternet() -> uiText(R.string.pack_error_offline)
            context.filesDir.usableSpace < MIN_FREE_BYTES -> uiText(R.string.pack_error_storage)
            else -> fetch(modelManager, langCode)
        }
        if (error == null) return
        Log.e(TAG, "Download failed for $langCode: $error")
        _errors.update { it + (langCode to error) }
        if (!AppErrors.isAppVisible) {
            NotificationHelper.showErrorNotification(context, uiText(R.string.pack_error_title, uiLanguageName(langCode)), error)
        }
    }

    /** Returns why it failed, or null once the pack is installed. */
    private suspend fun fetch(manager: RemoteModelManager, langCode: String): String? {
        val download = manager.download(TranslateRemoteModel.Builder(langCode).build(), DownloadConditions.Builder().build())
        try {
            if (withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) { download.await() } == null && !download.isComplete) {
                download.addOnSuccessListener {
                    Log.i(TAG, "The $langCode pack finished downloading after the time limit")
                    _errors.update { it - langCode }
                    scope.launch { onChanged() }
                }
                return uiText(R.string.pack_error_timeout, DOWNLOAD_TIMEOUT_MS / 60_000)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return if (hasInternet()) uiText(R.string.pack_error_server, e.localizedMessage) else uiText(R.string.pack_error_lost)
        }
        onChanged()
        return null
    }

    suspend fun delete(langCode: String): Boolean {
        try {
            val manager = modelManager ?: return false
            manager.deleteDownloadedModel(TranslateRemoteModel.Builder(langCode).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting the $langCode pack", e)
            return false
        }
        onChanged()
        return true
    }

    private fun hasInternet(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = connectivity.activeNetwork ?: return false
        return connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        const val MIN_FREE_BYTES = 80L * 1024 * 1024
        const val DOWNLOAD_TIMEOUT_MS = 240_000L
    }
}
