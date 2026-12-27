package com.example.asr

import android.content.Context
import com.example.BuildConfig
import com.example.R
import com.example.i18n.uiText

/**
 * Which models may be loaded: those that passed their trial with this version of the speech
 * library. Also remembers the exact downloaded file that didn't, so it isn't fetched again.
 */
class TrialRecords(context: Context, private val library: String = BuildConfig.SPEECH_LIBRARIES) {
    private val prefs = context.getSharedPreferences("model_trials", Context.MODE_PRIVATE)

    init {
        // Models installed before trials existed have been working with the library of that time
        if (!prefs.contains(KEY_TRUSTED_LIBRARY)) prefs.edit().putString(KEY_TRUSTED_LIBRARY, library).apply()
    }

    /**
     * Why the installed model [modelId] must not be loaded, or null if it may. After the speech
     * library changed, every model is tried again before its first use.
     */
    suspend fun reasonNotToLoad(modelId: String, name: String, tryOut: suspend () -> TrialResult): String? {
        if (hasStoppedWorking(modelId)) return uiText(R.string.error_model_stopped_working, name)
        if (!needsTrial(modelId)) return null
        return when (tryOut()) {
            TrialResult.WORKS -> {
                passed(modelId)
                null
            }
            TrialResult.BROKEN -> {
                prefs.edit().putString(STOPPED + modelId, library).apply()
                uiText(R.string.error_model_stopped_working, name)
            }
            TrialResult.NOT_CHECKED -> uiText(R.string.error_model_not_tested, name)
        }
    }

    /** True once the speech library has changed since [modelId] last passed. */
    private fun needsTrial(modelId: String): Boolean =
        prefs.getString(KEY_TRUSTED_LIBRARY, null) != library && prefs.getString(PASSED + modelId, null) != library

    fun passed(modelId: String) = prefs.edit().putString(PASSED + modelId, library).remove(STOPPED + modelId).apply()

    /** It is installed but doesn't work with this speech library; the next one may differ. */
    private fun hasStoppedWorking(modelId: String): Boolean = prefs.getString(STOPPED + modelId, null) == library

    /** [serverTag] is the server's name for this version of the file (its ETag), if it gave one. */
    fun installed(modelId: String, serverTag: String?) = prefs.edit().putString(INSTALLED + modelId, serverTag).remove(FAILED + modelId).apply()

    fun failed(modelId: String, serverTag: String?) = prefs.edit().putString(FAILED + modelId, "$library|${serverTag.orEmpty()}").apply()

    /** The installed files of [modelId] made the app close, so the file they came from is bad here. */
    fun installedFileFailed(modelId: String) {
        failed(modelId, prefs.getString(INSTALLED + modelId, null))
        forget(modelId)
    }

    /** True if the last file fetched for [modelId] didn't work here and nothing has changed since. */
    fun hasFailed(modelId: String): Boolean = prefs.getString(FAILED + modelId, null)?.startsWith("$library|") == true

    fun hasFailed(modelId: String, serverTag: String?): Boolean =
        !serverTag.isNullOrEmpty() && prefs.getString(FAILED + modelId, null) == "$library|$serverTag"

    /** [modelId] was deleted. A failed file stays remembered. */
    fun forget(modelId: String) = prefs.edit().remove(PASSED + modelId).remove(STOPPED + modelId).remove(INSTALLED + modelId).apply()

    private companion object {
        const val KEY_TRUSTED_LIBRARY = "trusted_library"
        const val PASSED = "passed_"
        const val STOPPED = "stopped_"
        const val INSTALLED = "installed_"
        const val FAILED = "failed_"
    }
}
