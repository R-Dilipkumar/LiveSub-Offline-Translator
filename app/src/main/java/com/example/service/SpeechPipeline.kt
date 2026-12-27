package com.example.service

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.asr.AsrUtteranceEvent
import com.example.data.AppDatabase
import com.example.data.TranscriptDao
import com.example.data.TranscriptEntity
import com.example.i18n.uiText
import com.example.logSpeech
import com.example.translate.LocalTranslatorEngine
import com.example.translate.TranslationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Speech -> translation -> history, for the whole process instead of per capture. The last
 * sentence is flushed after the capture ends, and its translation finishes after Stop;
 * collectors tied to one capture were already cancelled by then, so it was lost.
 */
object SpeechPipeline {
    private const val TAG = "AudioCaptureService"
    private const val DRAFT_INTERVAL_MS = 480L

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val forwardingDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val isStarted = AtomicBoolean(false)

    /** Starts it, once per process. It also runs while the app is closed. */
    fun ensureStarted(context: Context) {
        if (!isStarted.compareAndSet(false, true)) return
        val speechEngine = SharedEngines.speech(context)
        val translator = SharedEngines.translator(context)
        val history = AppDatabase.getInstance(context.applicationContext).transcriptDao()

        scope.launch(forwardingDispatcher) {
            val forwarder = Forwarder(this, translator)
            speechEngine.utteranceFlow.collect { event ->
                keepCollecting {
                    when (event) {
                        is AsrUtteranceEvent.Partial -> forwarder.sendDraft(event)
                        is AsrUtteranceEvent.Final -> forwarder.sendLine(event)
                    }
                }
            }
        }
        // Only finished translations are saved, never drafts
        scope.launch(Dispatchers.IO) {
            translator.translationFlow.collect { if (it.isFinal && it.status.isTranslation) save(it, history) }
        }
    }

    /**
     * Sends speech to the translator: drafts at most every [DRAFT_INTERVAL_MS], finished lines at
     * once. The translator keeps only the newest draft, so a slow translation never builds a backlog.
     */
    private class Forwarder(private val scope: CoroutineScope, private val translator: LocalTranslatorEngine) {
        private var lastDraftAt = 0L
        private var delayedDraft: Job? = null
        private var delayedDraftId = Long.MIN_VALUE

        fun sendDraft(draft: AsrUtteranceEvent.Partial) {
            delayedDraft?.cancel()
            val waitMs = DRAFT_INTERVAL_MS - (SystemClock.elapsedRealtime() - lastDraftAt)
            if (waitMs <= 0) return translate(draft)
            delayedDraftId = draft.utteranceId
            delayedDraft = scope.launch {
                delay(waitMs)
                keepCollecting { translate(draft) }
            }
        }

        private fun translate(draft: AsrUtteranceEvent.Partial) {
            lastDraftAt = SystemClock.elapsedRealtime()
            logSpeech(TAG) { "Draft ${draft.utteranceId} to the translator: \"${draft.text}\"" }
            translator.translateText(draft.text, isFinal = false, utteranceId = draft.utteranceId, languageHint = draft.language)
        }

        fun sendLine(line: AsrUtteranceEvent.Final) {
            if (delayedDraftId <= line.utteranceId) delayedDraft?.cancel()
            logSpeech(TAG) { "Line ${line.utteranceId} to the translator: \"${line.text}\"" }
            translator.translateText(line.text, isFinal = true, utteranceId = line.utteranceId, languageHint = line.language)
        }
    }

    /** One bad event must not stop the collector: it runs once per process. */
    private inline fun keepCollecting(send: () -> Unit) {
        try {
            send()
        } catch (e: Exception) {
            Log.e(TAG, "Could not forward speech to the translator", e)
        }
    }

    private suspend fun save(result: TranslationResult, history: TranscriptDao) {
        try {
            history.insert(
                TranscriptEntity(
                    originalText = result.originalText,
                    translatedText = result.translatedText,
                    sourceLanguage = result.sourceLangCode,
                    targetLanguage = result.targetLangCode,
                    timestamp = result.timestamp
                )
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not save a line to the history: ${e.message}")
            AppErrors.show(ErrorKind.STORAGE, uiText(R.string.error_history_save))
        }
    }
}
