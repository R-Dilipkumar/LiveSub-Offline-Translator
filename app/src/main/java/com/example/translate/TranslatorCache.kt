package com.example.translate

import android.os.SystemClock
import android.util.Log
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * The ML Kit translators in use, at most [MAX_TRANSLATORS]: each holds 30 to 50 MB of native
 * memory. They live only here, so one is never closed while it can still be handed out.
 */
class TranslatorCache {
    private class Entry(val translator: Translator) {
        // Has translated at least once, so its model is in memory
        @Volatile var isLoaded = false
    }

    private val entries = object : LinkedHashMap<Pair<String, String>, Entry>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Pair<String, String>, Entry>): Boolean {
            if (size <= MAX_TRANSLATORS) return false
            eldest.value.translator.close()
            return true
        }
    }

    /** Null if it failed or took too long; the first time also loads the model, which takes longer. */
    suspend fun translate(text: String, source: String, target: String): String? {
        val isLoaded = synchronized(entries) { entries[source to target]?.isLoaded == true }
        val timeoutMs = if (isLoaded) TRANSLATE_TIMEOUT_MS else FIRST_TRANSLATE_TIMEOUT_MS
        val translated = translateWithin(timeoutMs) {
            val entry = entryFor(source, target)
            entry.translator.translate(text).await().also { entry.isLoaded = true }
        }
        if (translated == null) Log.w(TAG, "ML Kit translation failed or timed out (limit $timeoutMs ms, $source to $target)")
        return translated
    }

    /** Loads the model of a pair before the first speech needs it. */
    suspend fun warmUp(source: String, target: String) {
        val startedMs = SystemClock.elapsedRealtime()
        try {
            val entry = entryFor(source, target)
            entry.translator.translate("Hello").await()
            entry.isLoaded = true
            Log.d(TAG, "Translator $source to $target ready in ${SystemClock.elapsedRealtime() - startedMs} ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not prepare the $source to $target translator: ${e.message}")
        }
    }

    private suspend fun entryFor(source: String, target: String): Entry = withContext(Dispatchers.IO) {
        synchronized(entries) {
            entries.getOrPut(source to target) {
                Entry(Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()))
            }
        }
    }

    /** The pack of [langCode] was deleted. */
    fun close(langCode: String) = synchronized(entries) {
        val gone = entries.filterKeys { it.first == langCode || it.second == langCode }
        gone.values.forEach { it.translator.close() }
        entries.keys.removeAll(gone.keys)
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        const val MAX_TRANSLATORS = 3
        const val TRANSLATE_TIMEOUT_MS = 5_000L
        const val FIRST_TRANSLATE_TIMEOUT_MS = 20_000L
    }
}
