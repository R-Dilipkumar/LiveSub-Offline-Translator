package com.example.asr

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.example.AppErrors
import com.example.BuildConfig
import com.example.ErrorKind
import com.example.R
import com.example.i18n.uiText
import com.example.translate.VoxNexusModel

/**
 * A damaged model file makes the native loader abort the whole app; that can't be caught. So the
 * model's id is saved before loading and cleared after. If it is still saved on the next start,
 * that model crashed the app: it is removed instead of crashing on every start.
 */
class LoadCrashGuard(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val storage: ModelStorage,
    private val trials: TrialRecords,
    private val stopUsingTranslator: () -> Unit = {}
) {
    /** Runs [load], native code that loads or first uses the model [id] (or a helper's folder). */
    inline fun <T> guard(id: String, load: () -> T): T {
        begin(id)
        try {
            return load()
        } finally {
            end(id)
        }
    }

    /** Saved synchronously so it survives a crash. */
    fun begin(id: String) {
        val edit = prefs.edit()
        val ownKey = ownKeys[id]
        if (ownKey != null) edit.putBoolean(ownKey, true) else edit.putString(KEY_LOADING_MODEL_ID, id)
        edit.commit()
    }

    /** The load of [id] returned, whether it worked or threw. */
    fun end(id: String) {
        val edit = prefs.edit().remove(ownKeys[id] ?: KEY_LOADING_MODEL_ID)
        // Only its own strikes: the detector loading fine says nothing about the model
        if (prefs.getString(KEY_LOAD_STRIKES, null)?.substringBeforeLast(':') == id) edit.remove(KEY_LOAD_STRIKES)
        if (prefs.getString(KEY_NO_AUTO_LOAD_ID, null) == id) edit.remove(KEY_NO_AUTO_LOAD_ID)
        edit.commit()
    }

    /** False for a model that got the app killed twice while loading; Start still tries it. */
    fun mayLoadAtLaunch(modelId: String): Boolean = prefs.getString(KEY_NO_AUTO_LOAD_ID, null) != modelId

    /** False after the noise remover crashed the app on load, until the app is updated. */
    fun isDenoiserAllowed(): Boolean = prefs.getInt(KEY_DENOISER_CRASHED_VERSION, -1) != BuildConfig.VERSION_CODE

    /** False after Firefox's translation engine crashed the app, until the app is updated. */
    fun isFirefoxAllowed(): Boolean = prefs.getInt(KEY_FIREFOX_CRASHED_VERSION, -1) != BuildConfig.VERSION_CODE

    /** Removes the model whose load crashed the app last time, if any. Returns it. */
    fun removeModelThatCrashed(lastExit: () -> LastExit = { ProcessExit.last(context) }): DownloadableModel? {
        val unfinished = takeUnfinishedLoads()
        val id = unfinished.firstOrNull() ?: return null
        val exit = lastExit()
        val crashed = when (exit) {
            LastExit.CRASHED -> true
            LastExit.UNKNOWN -> strikeTwice(id)
            LastExit.KILLED -> {
                if (strikeTwice(id)) stopLoadingAtLaunch(id)
                false
            }
            LastExit.ORDINARY -> false
        }
        if (!crashed) {
            Log.w(TAG, "The app stopped while loading $id ($exit); keeping it")
            return null
        }
        if (VoxNexusModel.id in unfinished && unfinished.size > 1) {
            // Either could be the bad one. Without VoxNexus, the next crash points at the other.
            stopUsingTranslator()
            AppErrors.report(
                context, ErrorKind.ENGINE, uiText(R.string.error_translator_title, VoxNexusModel.name), uiText(R.string.error_translator_off, VoxNexusModel.name)
            )
            return null
        }
        Log.e(TAG, "Loading $id crashed the app last time; removing it")
        when (id) {
            HelperModel.DENOISER.folder -> turnOffDenoiser()
            FIREFOX -> turnOffFirefox()
            // A checked copy is downloaded again
            HelperModel.DETECTOR.folder -> storage.fileOf(HelperModel.DETECTOR).delete()
            else -> return ModelCatalog.downloadable.firstOrNull { it.id == id }?.also { remove(it, isProvenBad = exit == LastExit.CRASHED) }
        }
        return null
    }

    private fun takeUnfinishedLoads(): List<String> {
        val ids = ownKeys.filterValues { prefs.getBoolean(it, false) }.keys.toList() + listOfNotNull(prefs.getString(KEY_LOADING_MODEL_ID, null))
        if (ids.isNotEmpty()) {
            val edit = prefs.edit().remove(KEY_LOADING_MODEL_ID)
            ownKeys.values.forEach { edit.remove(it) }
            edit.commit()
        }
        return ids
    }

    /** Counts a load that never returned. True from the second time in a row for [id]. */
    private fun strikeTwice(id: String): Boolean {
        val previous = prefs.getString(KEY_LOAD_STRIKES, null)
        val isSecond = previous?.substringBeforeLast(':') == id
        val edit = prefs.edit()
        if (isSecond) edit.remove(KEY_LOAD_STRIKES) else edit.putString(KEY_LOAD_STRIKES, "$id:1")
        edit.commit()
        return isSecond
    }

    private fun stopLoadingAtLaunch(id: String) {
        val model = ModelCatalog.downloadable.firstOrNull { it.id == id } ?: return
        if (id == VoxNexusModel.id) {
            stopUsingTranslator()
            return AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_model_too_big_title, model.name), uiText(R.string.error_translator_too_big, model.name))
        }
        prefs.edit().putString(KEY_NO_AUTO_LOAD_ID, id).commit()
        AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_model_too_big_title, model.name), uiText(R.string.error_model_too_big, model.name))
    }

    /** The file matched its checksum, so a new download would crash again: off until the app is updated. */
    private fun turnOffDenoiser() {
        storage.fileOf(HelperModel.DENOISER).delete()
        prefs.edit().putInt(KEY_DENOISER_CRASHED_VERSION, BuildConfig.VERSION_CODE).commit()
        AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_denoiser_title), uiText(R.string.error_denoiser))
    }

    /** Its files match their checksums too: the engine itself doesn't work on this phone. */
    private fun turnOffFirefox() {
        prefs.edit().putInt(KEY_FIREFOX_CRASHED_VERSION, BuildConfig.VERSION_CODE).commit()
        AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_translator_title, "Firefox"), uiText(R.string.error_firefox))
    }

    private fun remove(model: DownloadableModel, isProvenBad: Boolean) {
        // Out of sight at once; removeRetiredFiles deletes it off the main thread
        val directory = storage.directoryOf(model)
        if (!directory.renameTo(storage.stagingDirectoryOf(model))) directory.deleteRecursively()
        // For an unknown reason it may be fetched again: the file is not proven bad
        if (isProvenBad) trials.installedFileFailed(model.id) else trials.forget(model.id)
        AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_model_removed), uiText(R.string.error_model_damaged, model.name))
    }

    companion object {
        /** Id of Firefox's translation engine. */
        const val FIREFOX = "firefox"
        private const val TAG = "ModelManager"
        // Set while native code loads a model; still set on the next start means that load crashed the app
        private const val KEY_LOADING_MODEL_ID = "loading_model_id"
        // These can load at the same time as a speech model, so each has a key of its own
        private const val KEY_LOADING_DENOISER = "loading_denoiser"
        private const val KEY_LOADING_TRANSLATOR = "loading_translator"
        private const val KEY_LOADING_FIREFOX = "loading_firefox"
        private val ownKeys = mapOf(HelperModel.DENOISER.folder to KEY_LOADING_DENOISER, VoxNexusModel.id to KEY_LOADING_TRANSLATOR, FIREFOX to KEY_LOADING_FIREFOX)
        private const val KEY_FIREFOX_CRASHED_VERSION = "firefox_crashed_version"
        // App version whose noise remover crashed on load; it stays off until the app is updated
        private const val KEY_DENOISER_CRASHED_VERSION = "denoiser_crashed_version"
        private const val KEY_LOAD_STRIKES = "load_strikes"
        // A model Android killed the app over, twice, while loading it (usually too big for memory)
        private const val KEY_NO_AUTO_LOAD_ID = "no_auto_load_id"
    }
}
