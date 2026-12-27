package com.example.translate

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

/** Translates with Firefox's models, one language at a time. */
class FirefoxTranslator(
    private val scope: CoroutineScope,
    private val keepLoadedMs: Long = KEEP_LOADED_MS,
    /** Null when it can't be loaded here. */
    private val load: (FirefoxModel) -> LoadedTranslator?
) {
    // The engine wants every call from the same thread
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "FirefoxTranslator") }.asCoroutineDispatcher()

    // Both only on that thread
    private var language: String? = null
    private var loaded: LoadedTranslator? = null
    // Not tried again before the next Start
    @Volatile private var failed = emptySet<String>()
    private var unloading: Job? = null

    fun onCaptureStart() {
        failed = emptySet()
    }

    /** Null when it failed or took too long; ML Kit can do the line then, if its pack is here. */
    suspend fun translate(model: FirefoxModel, text: String): String? {
        if (model.language in failed) return null
        unloadWhenUnused()
        val translation = scope.async(thread) { translateOrNull(model, text) }
        return withTimeoutOrNull(TIME_LIMIT_MS) { translation.await() }?.takeIf { it.isNotBlank() }
    }

    private fun translateOrNull(model: FirefoxModel, text: String): String? = try {
        if (loaded == null || language != model.language) {
            unload()
            loaded = load(model)
            language = model.language
        }
        if (loaded == null) failed = failed + model.language
        loaded?.translate(text, model.language, "en", prefix = "")
    } catch (e: Exception) {
        Log.e(TAG, "Firefox's ${model.language} model failed", e)
        failed = failed + model.language
        null
    }

    private fun unload() {
        loaded?.release()
        loaded = null
        language = null
    }

    /** Before its files are deleted, or to give the memory back. */
    fun release(): Job = scope.launch(thread) { unload() }

    @Synchronized
    private fun unloadWhenUnused() {
        unloading?.cancel()
        unloading = scope.launch {
            delay(keepLoadedMs)
            release()
        }
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        // Usually 0.03 to 0.1 s a line, and 0.3 s to load
        const val TIME_LIMIT_MS = 3_000L
        const val KEEP_LOADED_MS = 120_000L
    }
}
