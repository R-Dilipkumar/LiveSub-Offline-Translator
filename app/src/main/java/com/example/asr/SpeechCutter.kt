package com.example.asr

import com.example.audio.AudioUtils.rms
import android.util.Log
import com.example.asr.RecognizerLoader.VAD_MIN_SPEECH_SEC
import com.example.asr.RecognizerLoader.VAD_WINDOW
import com.k2fsa.sherpa.onnx.Vad
import kotlin.math.round

/**
 * Finds speech with the Silero speech detector and cuts it into pieces for a whole-phrase model.
 *
 * A piece ends at a pause, so subtitles come sentence by sentence:
 * - at a sentence break: a quiet gap clearly longer than this speaker's usual gap between
 *   words (shorter than the detector's 0.5 s, which fast speech rarely leaves), once the piece
 *   is at least [CHUNK_MIN_SEC] long;
 * - when someone talks without such a break for longer than this model can keep up with: at
 *   the longest gap between words in that stretch, so a word is never cut in half.
 * [PieceTiming] measures both live (the speaker's rhythm and the model's speed on this phone).
 *
 * Must be used from one thread. Releases [vad].
 */
class SpeechCutter(
    private val vad: Vad,
    private val timing: PieceTiming,
    /**
     * cutMidSpeech: the speaker kept talking, so the piece's end is not a sentence end.
     * samplesSkipped: the silence between the piece before and this one, which is in neither.
     */
    private val onPiece: (samples: FloatArray, cutMidSpeech: Boolean, samplesSkipped: Long) -> Unit
) {
    private val window = FloatArray(VAD_WINDOW)
    private var windowFill = 0

    // The last few seconds given to the speech detector: pieces are cut from it, and a phrase
    // gets a bit of audio from just before the detector noticed it (quiet first sounds, like
    // the "e" of 駅, are otherwise cut off)
    private val recent = FloatArray(RECENT_SAMPLES)
    private var samplesFedToVad = 0L

    // The piece being cut from ongoing speech: where it starts (-1 while nobody is talking), where
    // the last cut was, and the typical loudness of the speech, to find the quiet gaps
    private var pieceStart = -1L
    private var lastCut = -1L
    private var speechLevel = 0f
    private var sentUpTo = -1L
    // The quiet gap going on now (in windows, and where it began), and the longest gap between
    // words in this piece so far (its middle), for when the piece must be cut without a break
    private var quietRun = 0
    private var quietRunStart = 0L
    private var bestGapRun = 0
    private var bestGapMiddle = -1L

    /** True while the speech detector hears someone talking. */
    val isSpeaking: Boolean get() = vad.isSpeechDetected()

    /** Feeds 16 kHz mono samples. */
    fun feed(samples: FloatArray) {
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(VAD_WINDOW - windowFill, samples.size - offset)
            System.arraycopy(samples, offset, window, windowFill, count)
            windowFill += count
            offset += count
            if (windowFill == VAD_WINDOW) {
                remember(window)
                vad.acceptWaveform(window)
                windowFill = 0
                cutLongSpeech(window)
                sendFinishedSpeech()
            }
        }
    }

    /** Sends the speech in progress (capture stopped) and starts fresh. */
    fun finish() {
        vad.flush()
        sendFinishedSpeech()
        vad.reset()
        windowFill = 0
        // The detector counts samples from zero again after a reset
        samplesFedToVad = 0L
        lastCut = -1L
        sentUpTo = -1L
        endPiece()
        // The next capture may be another video, speaker or language
        timing.resetRhythm()
    }

    fun release() {
        try {
            vad.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Error releasing speech detector: ${t.message}")
        }
    }

    /**
     * While someone keeps talking, sends a piece at each sentence break, or once it reaches the
     * longest piece this model keeps up with, at the longest gap between words (see [PieceTiming]).
     */
    private fun cutLongSpeech(window: FloatArray) {
        if (!vad.isSpeechDetected()) {
            quietRun = 0
            return
        }
        val now = samplesFedToVad
        if (pieceStart < 0) {
            endPiece()
            // Speech just began; the detector notices it a little late, so start a bit earlier
            pieceStart = maxOf(0L, lastCut, now - SPEECH_ONSET_SAMPLES - LEAD_IN_SAMPLES)
        }
        val level = rms(window)
        val isQuiet = speechLevel > 0f && level < speechLevel * GAP_LEVEL
        if (isQuiet) {
            if (handledQuietWindow(level, now)) return
        } else {
            // The speaker went on after a gap: part of their rhythm (gaps that ended the
            // phrase are not, they never reach here)
            if (quietRun >= WORD_GAP_WINDOWS) timing.recordWordGap(quietRun * WINDOW_SEC)
            // Only speech sets the usual loudness, so gaps don't pull it down
            speechLevel = if (speechLevel == 0f) level else speechLevel * 0.95f + level * 0.05f
            quietRun = 0
        }
        if (now - pieceStart >= (timing.maxPieceSec * SAMPLE_RATE).toLong()) {
            // No sentence break for as long as this model keeps up with: cut between words,
            // never inside one
            val atWordGap = bestGapRun >= WORD_GAP_WINDOWS
            cutAt(if (atWordGap) bestGapMiddle else now, cutMidSpeech = true,
                reason = if (atWordGap) "longest word gap" else "no gap found")
        }
    }

    /** A quiet moment inside speech. True if it settled what to do, false if the piece goes on. */
    private fun handledQuietWindow(level: Float, now: Long): Boolean {
        if (quietRun == 0) quietRunStart = now - VAD_WINDOW
        quietRun++
        if (quietRun >= windowsFor(SOFT_SPEECH_SEC)) {
            // Longer than any gap the detector accepts inside speech: someone is talking
            // more softly than before. Measured against the louder voice, all of it looked
            // like silence and was cut at random or dropped.
            speechLevel = level
            quietRun = 0
            return true
        }
        val gapMiddle = (quietRunStart + now) / 2
        if (gapMiddle - pieceStart < CHUNK_MIN_SAMPLES) return false
        if (quietRun > bestGapRun) {
            bestGapRun = quietRun
            bestGapMiddle = gapMiddle
        }
        if (quietRun < windowsFor(timing.sentenceBreakSec)) return false
        // A sentence break: keep the model's punctuation
        cutAt(gapMiddle, cutMidSpeech = false, reason = "sentence break")
        return true
    }

    private fun cutAt(position: Long, cutMidSpeech: Boolean, reason: String) {
        Log.d(TAG, "Cut a ${"%.1f".format((position - pieceStart) / SAMPLE_RATE.toFloat())} s piece at $reason " +
            "(break ${"%.2f".format(timing.sentenceBreakSec)} s, longest piece ${"%.1f".format(timing.maxPieceSec)} s, " +
            "speed ${"%.2f".format(timing.speed)})")
        send(pieceStart, copyRecent(pieceStart, position), cutMidSpeech)
        lastCut = position
        pieceStart = position
        bestGapRun = 0
        bestGapMiddle = -1L
    }

    /** Speech that ended at a pause: sends what wasn't already sent as cut pieces. */
    private fun sendFinishedSpeech() {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            val start = segment.start.toLong()
            val end = start + segment.samples.size
            when {
                lastCut >= end -> Unit // all of it already went out in cut pieces
                lastCut > start -> {
                    val rest = segment.samples.copyOfRange((lastCut - start).toInt(), segment.samples.size)
                    // Often just the pause after a sentence break: Whisper invents text for silence
                    val isPause = rest.size < SOFT_SPEECH_SEC * SAMPLE_RATE && speechLevel > 0f && rms(rest) < speechLevel * GAP_LEVEL
                    if (!isPause) send(lastCut, rest, cutMidSpeech = false)
                }
                else -> withLeadIn(segment.start, segment.samples).let { send(end - it.size, it, cutMidSpeech = false) }
            }
            // Everything up to here has been sent. In non-stop speech the detector splits it
            // every few seconds with almost no gap; without this, the next piece's lead-in
            // reached back into audio already sent and repeated its last words.
            lastCut = maxOf(lastCut, end)
            endPiece()
        }
    }

    private fun endPiece() {
        pieceStart = -1L
        speechLevel = 0f
        quietRun = 0
        bestGapRun = 0
        bestGapMiddle = -1L
    }

    private fun send(start: Long, samples: FloatArray, cutMidSpeech: Boolean) {
        if (samples.size < MIN_PIECE_SAMPLES) return
        onPiece(samples, cutMidSpeech, if (sentUpTo < 0) 0L else maxOf(0L, start - sentUpTo))
        sentUpTo = start + samples.size
    }

    private fun remember(samples: FloatArray) {
        for (sample in samples) {
            recent[(samplesFedToVad % RECENT_SAMPLES).toInt()] = sample
            samplesFedToVad++
        }
    }

    /** Samples [from, to) given to the detector (as far back as [recent] reaches). */
    private fun copyRecent(from: Long, to: Long): FloatArray {
        val first = maxOf(from, samplesFedToVad - RECENT_SAMPLES, 0L)
        if (to <= first) return FloatArray(0)
        return FloatArray((to - first).toInt()) { i -> recent[((first + i) % RECENT_SAMPLES).toInt()] }
    }

    /**
     * [samples] (starting at sample [start]) with up to [LEAD_IN_SAMPLES] of audio before them,
     * but none that was already sent (before [lastCut]).
     */
    private fun withLeadIn(start: Int, samples: FloatArray): FloatArray {
        val leadInStart = maxOf(0L, lastCut, start - LEAD_IN_SAMPLES.toLong(), samplesFedToVad - RECENT_SAMPLES)
        return if (leadInStart >= start) samples else copyRecent(leadInStart, start.toLong()) + samples
    }

    /** Whole detector windows covering [seconds], at least one. */
    private fun windowsFor(seconds: Float): Int = maxOf(1, round(seconds / WINDOW_SEC).toInt())

    companion object {
        private const val TAG = "OfflinePhraseRecognizer"
        private const val SAMPLE_RATE = 16000
        // Shorter than 0.25 s is a click or breath, not a phrase
        private const val MIN_PIECE_SAMPLES = SAMPLE_RATE / 4

        // Speech is sent piece by piece. Quiet = below GAP_LEVEL of the speech's usual loudness.
        // A sentence break or the longest piece (both from PieceTiming) ends a piece, once it is
        // at least CHUNK_MIN_SEC long.
        const val CHUNK_MIN_SEC = 1f
        private const val CHUNK_MIN_SAMPLES = (CHUNK_MIN_SEC * SAMPLE_RATE).toLong()
        private const val WINDOW_SEC = VAD_WINDOW / SAMPLE_RATE.toFloat()
        // A dip of two windows (64 ms) is a gap between words: enough to cut there without
        // splitting a word, and the shortest gap counted in the speaker's rhythm
        private const val WORD_GAP_WINDOWS = 2
        private const val GAP_LEVEL = 0.35f
        // "Quiet" for longer than this while the detector still hears speech is soft speech
        private const val SOFT_SPEECH_SEC = 0.65f
        // How late the detector notices speech: two windows plus its minimum speech length
        private const val SPEECH_ONSET_SAMPLES = 2 * VAD_WINDOW + (VAD_MIN_SPEECH_SEC * SAMPLE_RATE).toInt()

        // Audio kept before each phrase: 0.25 s (pauses between phrases are at least 0.5 s)
        private const val LEAD_IN_SAMPLES = SAMPLE_RATE / 4
        // Enough for the longest phrase plus its lead-in and the pause after it
        private const val RECENT_SAMPLES = SAMPLE_RATE * 12
    }
}
