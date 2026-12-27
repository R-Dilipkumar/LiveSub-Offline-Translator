package com.example.asr

import android.os.SystemClock
import android.util.Log
import com.example.logSpeech
import com.example.text.WritingSystem
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.Vad
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Accuracy mode ("About 1 second" latency): [SpeechCutter] finds speech and cuts it into pieces, and
 * an offline model (SenseVoice, Whisper, Moonshine, Omnilingual, or a NeMo transducer) recognizes
 * each piece at once, with punctuation and far fewer mistakes than streaming models. Pieces cut
 * between words drop the model's full stop, so they don't end the sentence.
 *
 * Pieces are recognized on a background thread while the next one is being recorded, so audio
 * is never held up. If the model is slower than the speech, the oldest waiting piece is skipped
 * to keep subtitles current (see [takeSkippedCount]).
 *
 * [accept] and [flush] must be called from one thread (the speech engine's audio consumer).
 */
class OfflinePhraseRecognizer private constructor(
    vad: Vad,
    private val recognizer: OfflineRecognizer,
    private val family: OfflineFamily,
    private val context: SpeechContext?,
    // Null for a model without punctuation: it can't say where a sentence ends
    private val sentence: SentenceAudio?,
    private val guardFirstRecognition: (() -> Unit) -> Unit
) {
    /**
     * A recognized piece. [language] is the language the model heard (SenseVoice, Whisper), as a
     * two-letter code, or null. [isSpeech] is false for music, laughter or applause.
     */
    data class Phrase(
        val text: String,
        val language: String?,
        val isSpeech: Boolean,
        val durationSec: Float,
        // How long recognizing it took; longer than durationSec means the model can't keep up
        val decodeSec: Float = 0f,
        // Cut while the speaker kept talking, so its end is not a sentence end
        val cutMidSpeech: Boolean = false,
        // Heard together with the unfinished sentence before it: this replaces that one. Null for
        // a piece on its own.
        val sentences: SentenceAudio.Heard? = null
    )

    private class Piece(val samples: FloatArray, val cutMidSpeech: Boolean, val samplesSkipped: Long, val epoch: Int)

    // Sentence-break length and longest piece, learned from this speaker and this model
    private val timing = PieceTiming(initialSpeed = if (family == OfflineFamily.WHISPER) 0.4f else 0.15f)
    private val cutter = SpeechCutter(vad, timing, ::enqueue)

    // Background recognition: pieces waiting, results ready, and pieces not yet finished
    private val waiting = LinkedBlockingDeque<Piece>()
    private val results = ConcurrentLinkedQueue<Phrase>()
    private val unfinished = AtomicInteger(0)
    private val skipped = AtomicInteger(0)
    private val pieceEpoch = AtomicInteger(0)
    private val failure = AtomicReference<Throwable?>(null)
    // Used only on the recognizer thread
    private var failuresInARow = 0
    private var hasRecognized = false
    @Volatile private var closed = false
    @Volatile private var resetContext = false
    @Volatile private var startNewSentence = false
    /** False: every piece is a line of its own (the user's setting). */
    @Volatile var joinsPieces = true
    private val worker = Thread({ recognizeLoop() }, "PhraseRecognizer").apply {
        isDaemon = true
        start()
    }

    /** True while the speech detector hears someone talking. */
    val isSpeaking: Boolean get() = cutter.isSpeaking

    val hasPiecesInProgress: Boolean get() = unfinished.get() > 0 || results.isNotEmpty()

    /** Feeds 16 kHz mono samples. Returns the pieces recognized since the last call. */
    fun accept(samples: FloatArray): List<Phrase> {
        cutter.feed(samples)
        return takeResults()
    }

    /**
     * Ends the speech in progress (capture stopped), waits for the waiting pieces to be
     * recognized (up to [FLUSH_WAIT_MS]) and returns them.
     */
    fun flush(): List<Phrase> {
        cutter.finish()
        resetContext = true
        // Called from the capture thread, which is interrupted when capture ends: keep waiting
        // for the last pieces anyway (an escaping InterruptedException would crash the app),
        // then restore the interrupt for the caller
        val deadline = SystemClock.elapsedRealtime() + FLUSH_WAIT_MS
        var interrupted = false
        while (unfinished.get() > 0 && SystemClock.elapsedRealtime() < deadline) {
            try {
                Thread.sleep(20)
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (unfinished.get() > 0) {
            pieceEpoch.incrementAndGet()
            var droppedWaiting = 0
            while (waiting.pollFirst() != null) {
                unfinished.decrementAndGet()
                droppedWaiting++
            }
            Log.w(TAG, "Recognizer still busy ${FLUSH_WAIT_MS} ms after Stop: dropped $droppedWaiting waiting piece(s) and the one in progress")
        }
        // Not before: the last pieces still belong to the sentence
        endSentence()
        skipped.set(0)
        if (interrupted) Thread.currentThread().interrupt()
        return takeResults()
    }

    /** The waiting sentence was ended by a pause: the next piece doesn't belong to it. */
    fun endSentence() {
        startNewSentence = true
    }

    /** Pieces skipped since the last call because the model couldn't keep up. */
    fun takeSkippedCount(): Int = skipped.getAndSet(0)

    /** Set once recognizing keeps failing, so the user can be told instead of seeing no subtitles. */
    fun takeFailure(): Throwable? = failure.getAndSet(null)

    fun release() {
        closed = true
        worker.interrupt()
        try {
            worker.join(RELEASE_WAIT_MS)
        } catch (e: InterruptedException) {
            Log.w(TAG, "Interrupted while waiting for the recognizer to end: ${e.message}")
        }
        cutter.release()
        if (worker.isAlive) {
            // Still inside the model: freeing its native memory now would crash the app
            Log.w(TAG, "Recognizer still busy after ${RELEASE_WAIT_MS} ms; not freeing it")
            return
        }
        try {
            recognizer.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Error releasing offline recognizer: ${t.message}")
        }
    }

    private fun enqueue(samples: FloatArray, cutMidSpeech: Boolean, samplesSkipped: Long) {
        // The model is slower than the speech: drop the oldest waiting piece so subtitles stay current
        while (waiting.size >= MAX_WAITING_PIECES) {
            if (waiting.pollFirst() != null) {
                unfinished.decrementAndGet()
                skipped.incrementAndGet()
                Log.w(TAG, "Skipped a piece: the model is slower than the speech")
            }
        }
        unfinished.incrementAndGet()
        waiting.addLast(Piece(samples, cutMidSpeech, samplesSkipped, pieceEpoch.get()))
    }

    private fun recognizeLoop() {
        while (!closed) {
            val piece = try {
                waiting.take()
            } catch (_: InterruptedException) {
                continue // release() sets closed first
            }
            if (resetContext) {
                resetContext = false
                context?.reset()
            }
            if (startNewSentence) {
                startNewSentence = false
                sentence?.startNew()
            }
            try {
                recognize(piece)?.let { phrase ->
                    if (piece.epoch == pieceEpoch.get()) {
                        results.add(phrase)
                    } else {
                        Log.w(TAG, "Dropped a piece recognized after Stop stopped waiting for it")
                    }
                }
            } catch (t: Throwable) {
                // Nothing may escape this thread: an uncaught exception would crash the app
                Log.e(TAG, "Recognizing a piece failed", t)
            } finally {
                unfinished.decrementAndGet()
            }
        }
    }

    private fun takeResults(): List<Phrase> = generateSequence { results.poll() }.toList()

    /** Runs on the recognizer thread. */
    private fun recognize(piece: Piece): Phrase? {
        if (sentence == null || !joinsPieces) return decode(piece.samples, piece)
        val sound = sentence.with(piece.samples, piece.samplesSkipped)
        val isFirst = sound.size == piece.samples.size
        val phrase = decode(sound, piece)
        if (phrase != null) {
            // Music or an invented line: the sentence before it stays as it was
            if (!phrase.isSpeech) return phrase.takeIf { isFirst }
            sentence.onHeard(sound, phrase.text)?.let { return phrase.copy(sentences = checked(it, phrase.decodeSec)) }
        }
        if (isFirst) return null
        // The words heard before are gone: keep those as text, and hear the new piece on its own
        sentence.forgetSound()
        val alone = decode(piece.samples, piece)?.takeIf { it.isSpeech } ?: return null
        return sentence.onHeard(piece.samples, alone.text)?.let { alone.copy(sentences = checked(it, alone.decodeSec)) }
    }

    private fun checked(heard: SentenceAudio.Heard, decodeSec: Float): SentenceAudio.Heard {
        val audio = sentence ?: return heard
        val finished = if (family == OfflineFamily.WHISPER) heard.finished.filterNot(SpeechText::isWhisperHallucination) else heard.finished
        if (audio.isTooLongToRead) return SentenceAudio.Heard(finished + audio.startNew(), "")
        // Hearing it again with the next piece would take too long, or the model is already behind
        if (audio.isFull(LONGEST_SENTENCE_SEC) || decodeSec > SLOWEST_DECODE_SEC || waiting.isNotEmpty()) audio.forgetSound()
        return SentenceAudio.Heard(finished, heard.waiting)
    }

    /** [samples]: [piece], or the whole sentence so far with [piece] at its end. */
    private fun decode(samples: FloatArray, piece: Piece): Phrase? {
        val cutMidSpeech = piece.cutMidSpeech
        val started = SystemClock.elapsedRealtime()
        val stream = recognizer.createStream()
        try {
            // A sentence heard again already has its own speech in front
            val lead = if (samples.size == piece.samples.size) context?.lead() ?: FloatArray(0) else FloatArray(0)
            stream.acceptWaveform(if (lead.isEmpty()) samples else lead + samples, SAMPLE_RATE)
            if (hasRecognized) recognizer.decode(stream) else guardFirstRecognition { recognizer.decode(stream) }
            hasRecognized = true
            val result = recognizer.getResult(stream)
            val raw = if (lead.isEmpty()) result.text else SpeechContext.textAfter(result.tokens, result.timestamps, lead.size / SAMPLE_RATE.toFloat())
            val durationSec = samples.size / SAMPLE_RATE.toFloat()
            // Byte markers from the safe token list (Moonshine, Whisper) back into characters
            val decoded = SpeechText.tidyJapanese(JniSafeTokens.decodeText(raw).replace(SpeechText.WORD_MARKS, " ").trim())
            val text = when (family) {
                OfflineFamily.WHISPER -> SpeechText.removeSoundLabels(decoded)
                OfflineFamily.OMNILINGUAL -> decoded.replace(UNKNOWN_TOKEN, "").trim()
                else -> decoded
            }
            val language = SpeechText.normalizeLanguageTag(result.lang)
            val isSpeech = isSpeechResult(text, result.event)
            val elapsedMs = SystemClock.elapsedRealtime() - started
            Log.d(TAG, "Phrase (${"%.1f".format(durationSec)} s audio${if (cutMidSpeech) ", cut" else ""}, $elapsedMs ms, " +
                "lang=$language event=${result.event}, ${text.length} characters)")
            logSpeech(TAG) { "Phrase text: $text" }
            failuresInARow = 0
            context?.onRecognized(piece.samples, text)
            if (text.isEmpty() || context?.isMisread(text) == true) return null
            return Phrase(text, language, isSpeech, durationSec, elapsedMs / 1000f, cutMidSpeech)
        } catch (t: Throwable) {
            Log.e(TAG, "Offline recognition failed", t)
            if (++failuresInARow == FAILURES_TO_REPORT) failure.set(t)
            return null
        } finally {
            stream.release()
            // Everything heard counts toward the model's speed, also sound with no words in it
            timing.recordDecode(samples.size / SAMPLE_RATE.toFloat(), (SystemClock.elapsedRealtime() - started) / 1000f)
        }
    }

    /** Music, laughter or applause with (almost) no words, or a known Whisper hallucination. */
    private fun isSpeechResult(text: String, event: String?): Boolean {
        val tag = event.orEmpty().trim('<', '|', '>', ' ').lowercase()
        if (tag.isNotEmpty() && tag != "speech" && text.length < 4) return false
        if (family == OfflineFamily.WHISPER && SpeechText.isWhisperHallucination(text)) return false
        return true
    }

    companion object {
        private const val TAG = "OfflinePhraseRecognizer"
        private const val SAMPLE_RATE = 16000
        private const val FAILURES_TO_REPORT = 2
        private const val UNKNOWN_TOKEN = "<unk>"
        // Pieces allowed to wait while one is being recognized; beyond that the oldest is skipped
        private const val MAX_WAITING_PIECES = 2
        // At Stop, how long to wait for the last pieces; at release, for a piece being recognized
        private const val FLUSH_WAIT_MS = 15_000L
        private const val RELEASE_WAIT_MS = 60_000L
        // The sound of a sentence is heard again with every new piece until it is this long, or
        // takes this long
        private const val LONGEST_SENTENCE_SEC = 15f
        private const val SLOWEST_DECODE_SEC = 2f

        /**
         * [vad] and [recognizer] now belong to the result, which releases them. [spokenLanguage] is
         * the chosen one, also for models that can't be locked to it; null = detect. A model can
         * load and still crash at its first recognition: [guardFirstRecognition] runs that one.
         */
        fun create(
            model: AsrModelConfig,
            vad: Vad,
            recognizer: OfflineRecognizer,
            spokenLanguage: String?,
            guardFirstRecognition: (() -> Unit) -> Unit
        ): OfflinePhraseRecognizer {
            val family = model.offlineFamily ?: error("${model.id} is not an Accuracy-mode model")
            val needsContext = family == OfflineFamily.OMNILINGUAL || spokenLanguage in model.contextCodes
            val context = if (needsContext) SpeechContext(SAMPLE_RATE, spokenLanguage?.let { WritingSystem.ofLanguage(it) }) else null
            val sentence = if (model.hasPunctuation) SentenceAudio(SAMPLE_RATE) else null
            return OfflinePhraseRecognizer(vad, recognizer, family, context, sentence, guardFirstRecognition)
        }
    }
}
