package com.example.service

import android.util.Log
import com.example.asr.HelperModel
import com.example.asr.ModelManager
import com.example.audio.NoiseReducer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

object NoiseReducerLoader {
    private const val TAG = "AudioCaptureService"

    // Fetched at Start at most once per run, so a bad connection doesn't slow every Start
    @Volatile private var hasTriedDownload = false

    /**
     * Loads the noise remover, fetching its 0.5 MB model first if [mayDownload]. Null when the
     * model is missing or can't be loaded; the audio is then used as it is.
     */
    suspend fun load(models: ModelManager, mayDownload: Boolean): NoiseReducer? {
        if (!models.crashGuard.isDenoiserAllowed()) {
            Log.w(TAG, "Noise removal is off: it crashed on this phone before")
            return null
        }
        if (mayDownload && !hasTriedDownload) {
            hasTriedDownload = true
            try {
                withContext(Dispatchers.IO) { models.installer.ensureInstalled(HelperModel.DENOISER) }
            } catch (e: IOException) {
                Log.w(TAG, "Noise remover download failed; starting without it: ${e.message}")
            }
        }
        if (!models.storage.isInstalled(HelperModel.DENOISER)) return null
        return try {
            models.crashGuard.guard(HelperModel.DENOISER.folder) { NoiseReducer.loadGtcrn(models.storage.fileOf(HelperModel.DENOISER)) }
        } catch (t: Throwable) {
            Log.e(TAG, "Could not load the noise remover; starting without it", t)
            null
        }
    }
}
