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

/** Translates with Firefox's models. Keeps those of the last pair of languages loaded. */
class FirefoxTranslator(
    private val scope: CoroutineScope,
    private val keepLoadedMs: Long = KEEP_LOADED_MS,
    /** Null when it can't be loaded here. */
    private val load: (FirefoxModel) -> LoadedTranslator?
) {
    // The engine wants every call from the same thread
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "FirefoxTranslator") }.asCoroutineDispatcher()

    // Only on that thread
    private val loaded = LinkedHashMap<String, LoadedTranslator>()
    @Volatile private var readyIds = emptySet<String>()
    // By model. Not tried again before the next Start
    @Volatile private var failed = emptySet<String>()
    private var unloading: Job? = null

    fun onCaptureStart() {
        failed = emptySet()
    }

    /** One model after the other. Null when it failed or took too long; another translator can do the line then. */
    suspend fun translate(models: List<FirefoxModel>, text: String): String? {
        if (models.any { it.id in failed }) return null
        unloadWhenUnused()
        val translation = scope.async(thread) { translateOrNull(models, text) }
        val limitMs = if (models.all { it.id in readyIds }) TIME_LIMIT_MS else FIRST_TIME_LIMIT_MS
        return withTimeoutOrNull(limitMs) { translation.await() }?.takeUnless { it.isBlank() || (LOOP in it && LOOP !in text) }
    }

    /** Loads [models] before the first speech needs them. */
    fun warmUp(models: List<FirefoxModel>) {
        unloadWhenUnused()
        scope.launch(thread) { translateOrNull(models, "Hello.") }
    }

    private fun translateOrNull(models: List<FirefoxModel>, text: String): String? {
        unload(except = models.map { it.id })
        return models.fold(text) { line, model -> translateOrNull(model, line) ?: return null }
    }

    private fun translateOrNull(model: FirefoxModel, text: String): String? = try {
        val translator = loaded[model.id] ?: load(model)?.also { loaded[model.id] = it }
        readyIds = loaded.keys.toSet()
        if (translator == null) failed = failed + model.id
        val (source, target) = model.id.split('-')
        translator?.translate(text, source, target, prefix = "")
    } catch (e: Exception) {
        Log.e(TAG, "Firefox's ${model.id} model failed", e)
        failed = failed + model.id
        null
    }

    private fun unload(except: Collection<String> = emptyList()) {
        for (id in loaded.keys - except.toSet()) loaded.remove(id)?.release()
        readyIds = loaded.keys.toSet()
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
        // Small models can get stuck: the same word or two, over and over
        val LOOP = Regex("""(\S{2,}|\S+ \S+)(?:[\s,.]*\1){5,}""")
        const val TAG = "LocalTranslatorEngine"
        // Usually 0.03 to 0.1 s a line, and 0.3 s to load
        const val TIME_LIMIT_MS = 3_000L
        const val FIRST_TIME_LIMIT_MS = 10_000L
        const val KEEP_LOADED_MS = 120_000L
    }
}
