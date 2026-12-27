package com.example.asr

import kotlin.math.abs

/**
 * The sound of the sentence being spoken. Speech is cut at every short pause so that subtitles
 * come quickly, but a model closes each piece it gets with a full stop, also in mid-sentence. So
 * each new piece is heard together with the unfinished sentence before it: the model then
 * writes a full stop only where a sentence ends, and with more to go on it mishears less.
 *
 * Out of 100 sentences, wrongly split and letters wrong, before and after (SenseVoice): Japanese
 * 129 and 9.3% -> 21 and 6.1%, English 157 and 9.4% -> 43 and 5.3%, Korean 150 and 13.9% -> 29 and 12.8%.
 *
 * Used only on the recognizer thread.
 */
class SentenceAudio(private val sampleRate: Int) {
    /** [finished] sentences, and the [waiting] text that may still go on. */
    data class Heard(val finished: List<String>, val waiting: String)

    private class Pause(val atSample: Int, val letters: Int)

    private var audio = FloatArray(0)
    private var waiting = ""
    // Where the pieces so far ended, and how many letters had been said by then
    private val pauses = mutableListOf<Pause>()

    /** True once the sentence is too long to hear again with every piece. */
    fun isFull(maxSec: Float): Boolean = audio.size > maxSec * sampleRate

    /** The sentence so far with [piece] after it. [afterSilence]: the silence before it wasn't recorded. */
    fun with(piece: FloatArray, afterSilence: Boolean): FloatArray {
        val silence = if (afterSilence && audio.isNotEmpty()) (SILENCE_SEC * sampleRate).toInt() else 0
        return audio.copyOf(audio.size + silence + piece.size).also { piece.copyInto(it, audio.size + silence) }
    }

    /**
     * What the model made of [heard], the sound that [with] returned. Null if it lost words it
     * had heard before: long or unclear sound can make a model skip half of it.
     */
    fun onHeard(heard: FloatArray, text: String): Heard? {
        val whole = SentenceEndings.withMissingStops(text, pauses.map { it.letters })
        val letters = lettersIn(whole)
        if (letters < (pauses.lastOrNull()?.letters ?: 0) * MIN_KEPT) return null
        audio = heard
        pauses += Pause(heard.size, letters)
        val sentences = SentenceAssembler.splitSentences(whole)
        // Only at a pause can the sound be cut without losing a word
        var done = 0
        var end: Pause? = null
        for (count in 1 until sentences.size) {
            end = pauseNear(sentences.take(count).sumOf { lettersIn(it) }) ?: continue
            done = count
        }
        end?.let { startAfter(it) }
        waiting = sentences.drop(done).fold("") { all, next -> SpeechText.joinFragments(all, next) }
        return Heard(sentences.take(done), waiting)
    }

    private fun pauseNear(letters: Int): Pause? =
        pauses.dropLast(1).minByOrNull { abs(it.letters - letters) }?.takeIf { abs(it.letters - letters) <= NEAR_LETTERS }

    private fun startAfter(pause: Pause) {
        audio = audio.copyOfRange(pause.atSample, audio.size)
        val later = pauses.filter { it.atSample > pause.atSample }.map { Pause(it.atSample - pause.atSample, maxOf(0, it.letters - pause.letters)) }
        pauses.clear()
        pauses += later
    }

    /** Starts a new sentence and returns the text of the one that was waiting. */
    fun startNew(): String = waiting.also {
        audio = FloatArray(0)
        waiting = ""
        pauses.clear()
    }

    companion object {
        private const val SILENCE_SEC = 0.3f
        private const val MIN_KEPT = 0.7f
        // The same words can be heard with a few letters more or less
        private const val NEAR_LETTERS = 4

        fun lettersIn(text: String): Int = text.count { it.isLetterOrDigit() }
    }
}
