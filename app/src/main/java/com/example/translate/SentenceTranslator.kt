package com.example.translate

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** A loaded translation model. Used by one thread at a time. */
interface LoadedTranslator {
    /** [prefix] is what the translation has to begin with, or empty. */
    fun translate(text: String, source: String, target: String, prefix: String): String
    fun release()
}

/**
 * Translates sentences with the bigger model when it can answer in time. It never holds a
 * line up: while it loads, is busy or fails, [translate] returns null and ML Kit does that line.
 */
class SentenceTranslator(
    private val scope: CoroutineScope,
    private val timeLimitMs: Long = TIME_LIMIT_MS,
    private val keepLoadedMs: Long = KEEP_LOADED_MS,
    /** Loads the model, or returns null when it isn't installed, chosen or allowed. */
    private val load: suspend () -> LoadedTranslator?
) {
    // The native model must never be released while it loads or translates
    private val oneAtATime = Mutex()
    @Volatile private var loaded: LoadedTranslator? = null
    @Volatile private var running: Job? = null
    private var unloading: Job? = null
    /** Fast enough here for drafts too, without making the finished lines wait. */
    @Volatile var isQuick = true
        private set
    // After a failed load, only the next Start tries again: a load takes seconds
    @Volatile private var mayLoad = false

    /** A capture starts. With [loadNow] the model is ready for its first sentence, else the first one that needs it loads it. */
    fun onCaptureStart(loadNow: Boolean) {
        mayLoad = true
        if (loadNow) loadInBackground()
    }

    private fun loadInBackground() {
        unloadWhenUnused()
        if (loaded != null || running?.isActive == true) return
        running = scope.launch(Dispatchers.IO) {
            oneAtATime.withLock {
                if (loaded == null) loaded = loadOrNull()
                mayLoad = loaded != null
            }
        }
    }

    /** With [mayWait], when nothing else can do the line, it waits for the model to load or to finish the line before. */
    suspend fun translate(text: String, source: String, target: String, prefix: String = "", mayWait: Boolean = false): String? {
        if (loaded == null && mayLoad) loadInBackground()
        if (mayWait) withTimeoutOrNull(LOAD_LIMIT_MS) { running?.join() }
        val translator = loaded ?: return null
        if (running?.isActive == true) return null
        val translation = scope.async(Dispatchers.IO) {
            oneAtATime.withLock {
                // Released in the meantime
                if (loaded !== translator) null else translateOrNull(translator, text, source, target, prefix)
            }
        }
        running = translation
        unloadWhenUnused()
        val startedAt = SystemClock.elapsedRealtime()
        return withTimeoutOrNull(timeLimitMs) { translation.await() }?.takeIf { it.isNotBlank() }
            .also { isQuick = SystemClock.elapsedRealtime() - startedAt <= QUICK_MS }
    }

    /** Gives the memory back; the next sentence loads it again if it may. */
    fun release(): Job = scope.launch(Dispatchers.IO) {
        oneAtATime.withLock {
            loaded?.release()
            loaded = null
        }
    }

    @Synchronized
    private fun unloadWhenUnused() {
        unloading?.cancel()
        unloading = scope.launch {
            delay(keepLoadedMs)
            release()
        }
    }

    private suspend fun loadOrNull(): LoadedTranslator? = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Could not load the sentence translator", e)
        null
    }

    private fun translateOrNull(translator: LoadedTranslator, text: String, source: String, target: String, prefix: String): String? = try {
        translator.translate(text, source, target, prefix)
    } catch (e: Exception) {
        Log.w(TAG, "The sentence translator failed ($source to $target): ${e.message}")
        null
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        // Usually 0.5 to 0.7 s a line on a POCO X7 Pro; the next line waits this long at most
        const val TIME_LIMIT_MS = 4_000L
        // Loading takes 2 to 7 s
        const val LOAD_LIMIT_MS = 15_000L
        const val KEEP_LOADED_MS = 120_000L
        const val QUICK_MS = 1_500L
    }
}
