package com.example.asr

import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import org.vosk.Model as VoskNativeModel
import org.vosk.Recognizer as VoskNativeRecognizer

/** A loaded speech model of any kind, writing into [SpeechLines]. The engine calls it while holding its lock. */
interface RecognizerSession {
    /** Feeds 16 kHz mono samples. */
    fun feed(samples: FloatArray)

    /** A capture begins: nothing from the one before counts any more. */
    fun onCaptureStart() = Unit

    /** Capture stopped: finishes the speech in progress. May wait for the model. */
    fun finish()

    fun release()
}

/** About 1 second latency: whole phrases, recognized on a thread of their own. */
class PhraseSession(
    private val recognizer: OfflinePhraseRecognizer,
    private val lines: SpeechLines,
    private val onFallingBehind: (Boolean) -> Unit,
    private val onFailure: (Throwable) -> Unit
) : RecognizerSession {
    private val slowModelWatch = SlowModelWatch()

    override fun onCaptureStart() = slowModelWatch.reset()

    override fun feed(samples: FloatArray) {
        recognizer.joinsPieces = lines.joinSentencePieces
        val phrases = recognizer.accept(samples)
        val now = SystemClock.elapsedRealtime()
        phrases.forEach {
            onFallingBehind(slowModelWatch.record(it.durationSec, it.decodeSec))
            lines.addPhrase(it, now)
        }
        // Pieces were skipped because the model is slower than the speech
        if (recognizer.takeSkippedCount() > 0) onFallingBehind(true)
        recognizer.takeFailure()?.let(onFailure)
        val isSpeaking = recognizer.isSpeaking || recognizer.hasPiecesInProgress
        lines.endPhraseAfterPause(now, isSpeaking)
        if (!isSpeaking && !lines.isPhraseWaiting) recognizer.endSentence()
    }

    override fun finish() {
        val now = SystemClock.elapsedRealtime()
        recognizer.flush().forEach { lines.addPhrase(it, now) }
        lines.endWaitingPhrase()
    }

    override fun release() = recognizer.release()
}

/** An imported Vosk model: words while they are spoken. */
class VoskSession(
    private val model: VoskNativeModel,
    private val recognizer: VoskNativeRecognizer,
    private val lines: SpeechLines,
    private val guardFirstRecognition: (() -> Unit) -> Unit
) : RecognizerSession {
    private val chunk = ByteArray(CHUNK_BYTES)
    private var chunkSize = 0
    private var hasRecognized = false

    override fun feed(samples: FloatArray) {
        for (sample in samples) {
            val pcm = (sample.coerceIn(-1f, 1f) * 32767f).toInt()
            chunk[chunkSize++] = (pcm and 0xFF).toByte()
            chunk[chunkSize++] = ((pcm shr 8) and 0xFF).toByte()
            if (chunkSize == CHUNK_BYTES) recognizeChunk()
        }
    }

    private fun recognizeChunk() {
        val now = SystemClock.elapsedRealtime()
        val length = chunkSize
        chunkSize = 0
        var hasFinished = false
        if (hasRecognized) hasFinished = recognizer.acceptWaveForm(chunk, length)
        else guardFirstRecognition { hasFinished = recognizer.acceptWaveForm(chunk, length) }
        hasRecognized = true
        var draft = ""
        if (hasFinished) {
            lines.finishPiece(lines.clean(textIn(recognizer.result, "text")), now)
            lines.startNextPiece()
        } else {
            draft = lines.withoutNoise(lines.clean(textIn(recognizer.partialResult, "partial")))
        }
        if (draft.isNotBlank()) lines.showDraft(draft, now)
        lines.endAfterPause(now, isSpeaking = draft.isNotBlank())
    }

    override fun finish() {
        try {
            if (chunkSize > 0) recognizeChunk()
            lines.finishPiece(lines.clean(textIn(recognizer.finalResult, "text")), SystemClock.elapsedRealtime())
            lines.startNextPiece()
            recognizer.reset()
        } catch (t: Throwable) {
            Log.w(TAG, "Could not flush Vosk recognizer: " + t.message)
        }
        lines.endWaitingSentence()
    }

    override fun release() {
        try {
            recognizer.close()
            model.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Error closing the Vosk model: " + t.message)
        }
    }

    private fun textIn(json: String, key: String): String = JSONObject(json).optString(key)

    private companion object {
        const val TAG = "SpeechRecognizerEngine"
        // 0.1 s of 16 kHz 16-bit mono
        const val CHUNK_BYTES = 1600 * 2
    }
}
