package com.example.asr

import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineStream

/** When a streaming recognizer ends a piece. Used the next time a model is loaded. */
data class EndpointSettings(
    /** Seconds of silence after speech that end a piece. */
    val silenceDelay: Float = 0.8f,
    /**
     * The longest a piece can stay open during continuous speech or music, in seconds. In
     * sherpa-onnx this rule fires at that length, with no silence needed.
     */
    val maxUtterance: Float = 15.0f,
    /**
     * Seconds with no recognized words before a fresh stream starts. Shorter recovers faster after
     * noise; longer avoids cutting slow starts.
     */
    val noSpeechRestart: Float = 1.2f,
    /** A pause only ends a piece once it is this long, so short fragments aren't translated alone. */
    val minSentence: Float = 0.0f
) {
    fun toConfig() = EndpointConfig(
        rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = noSpeechRestart.coerceIn(0.5f, 5.0f), minUtteranceLength = 0.0f),
        rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = silenceDelay.coerceIn(0.3f, 3.0f), minUtteranceLength = minSentence.coerceIn(0f, 10f)),
        rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0.0f, minUtteranceLength = maxUtterance.coerceIn(5.0f, 30.0f))
    )
}

/** Instant latency: words appear while they are spoken. */
class StreamingSession(
    private val recognizer: OnlineRecognizer,
    model: AsrModelConfig,
    private val lines: SpeechLines,
    private val maxUtteranceSec: Float,
    private val isWatchdogEnabled: () -> Boolean,
    private val guardFirstRecognition: (() -> Unit) -> Unit
) : RecognizerSession {
    private var stream: OnlineStream = recognizer.createStream()

    // Audio waiting to fill the next 0.1 s chunk
    private val chunk = FloatArray(CHUNK_SAMPLES)
    private var chunkSize = 0

    // The newest chunks given to the recognizer (see AsrModelConfig.replayTailSec), and how much
    // audio the current stream has had
    private val replayChunks = (model.replayTailSec * SAMPLE_RATE / CHUNK_SAMPLES).toInt()
    private val recentChunks = ArrayDeque<FloatArray>()
    private var streamSamples = 0L

    // Watchdog: when the text last changed or a piece last ended. Starts with the first audio, so
    // loading the model can't trigger it.
    private var lastOutputAt = 0L
    private var hasAudio = false
    private var hasRecognized = false

    override fun onCaptureStart() {
        hasAudio = false
    }

    override fun feed(samples: FloatArray) {
        if (!hasAudio) {
            lastOutputAt = SystemClock.elapsedRealtime()
            hasAudio = true
        }
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(CHUNK_SAMPLES - chunkSize, samples.size - offset)
            System.arraycopy(samples, offset, chunk, chunkSize, count)
            chunkSize += count
            offset += count
            if (chunkSize == CHUNK_SAMPLES) {
                chunkSize = 0
                recognizeChunk()
            }
        }
    }

    private fun recognizeChunk() {
        stream.acceptWaveform(chunk, SAMPLE_RATE)
        streamSamples += CHUNK_SAMPLES
        if (replayChunks > 0) {
            if (recentChunks.size >= replayChunks) recentChunks.removeFirst()
            recentChunks.addLast(chunk.copyOf())
        }
        decodeWhatIsReady()

        val text = lines.clean(recognizer.getResult(stream).text)
        val draft = lines.withoutNoise(text)
        val now = SystemClock.elapsedRealtime()
        if (recognizer.isEndpoint(stream)) {
            lines.finishPiece(text, now)
            // A sentence cut only for its length has no pause at its end: its last word would be
            // recognized twice if that audio were replayed
            startNextStream(now, replayTail = streamSamples < (maxUtteranceSec * SAMPLE_RATE).toLong())
        } else if (isWatchdogEnabled() && now - lastOutputAt >= WATCHDOG_MS) {
            Log.w(TAG, "Anti-freeze watchdog: no recognizer output for ${now - lastOutputAt} ms while audio flows; resetting stream")
            lines.finishPiece(text, now)
            startNextStream(now, replayTail = false)
        } else if (draft.isNotBlank() && lines.showDraft(draft, now)) {
            lastOutputAt = now
        }
        lines.endAfterPause(now, isSpeaking = draft.isNotBlank())
    }

    private fun decodeWhatIsReady() {
        while (recognizer.isReady(stream)) {
            if (hasRecognized) recognizer.decode(stream) else guardFirstRecognition { recognizer.decode(stream) }
            hasRecognized = true
        }
    }

    /**
     * Starts the next piece on a fresh stream.
     *
     * A fresh stream is used instead of recognizer.reset(stream): with the multilingual model,
     * reset streams often stopped producing any text after a few sentences (checked offline on a
     * recording from a device: reset gave 3 phrases in 33 s, fresh streams gave 7).
     *
     * The old stream still held a little audio it hadn't decoded; with [replayTail] it is given
     * to the new one (see AsrModelConfig.replayTailSec).
     */
    private fun startNextStream(now: Long, replayTail: Boolean) {
        val finished = stream
        stream = recognizer.createStream()
        streamSamples = 0L
        if (replayTail) recentChunks.forEach { stream.acceptWaveform(it, SAMPLE_RATE) }
        recentChunks.clear()
        finished.release()
        lastOutputAt = now
        lines.startNextPiece()
    }

    override fun finish() {
        val now = SystemClock.elapsedRealtime()
        lines.finishDraft(decodeRemainingAudio(), now)
        try {
            startNextStream(now, replayTail = false)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not start a fresh stream after Stop: ${t.message}")
        }
        lines.endWaitingSentence()
        chunkSize = 0
    }

    private fun decodeRemainingAudio(): String? = try {
        if (chunkSize > 0) stream.acceptWaveform(chunk.copyOf(chunkSize), SAMPLE_RATE)
        stream.acceptWaveform(FloatArray(STOP_TAIL_PADDING_SAMPLES), SAMPLE_RATE)
        stream.inputFinished()
        decodeWhatIsReady()
        lines.clean(recognizer.getResult(stream).text).ifEmpty { null }
    } catch (t: Throwable) {
        Log.w(TAG, "Could not decode the audio left at Stop: ${t.message}")
        null
    }

    override fun release() {
        stream.release()
        recognizer.release()
    }

    private companion object {
        const val TAG = "SpeechRecognizerEngine"
        const val SAMPLE_RATE = 16000
        const val CHUNK_SAMPLES = 1600
        const val STOP_TAIL_PADDING_SAMPLES = 8_000
        // If audio keeps flowing but the recognizer writes nothing new and ends no piece for this
        // long, what is pending is finished and the stream starts fresh
        const val WATCHDOG_MS = 8_000L
    }
}
