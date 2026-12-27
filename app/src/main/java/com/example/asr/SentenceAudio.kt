package com.example.asr

import com.example.text.WritingSystem
import kotlin.math.abs

/**
 * The sound of the sentence being spoken. Speech is cut at every short pause so that subtitles
 * come quickly, but a model closes each piece it gets with a full stop, also in mid-sentence. So
 * each new piece is heard together with the unfinished sentence before it: the model then
 * writes a full stop only where a sentence ends, and with more to go on it mishears less.
 *
 * Wrongly split per 100 long sentences, and letters wrong, before and after: Japanese 171 and
 * 11.5% -> 0 and 7.8%, English 207 and 8.0% -> 21 and 3.5% (SenseVoice), German 129 and 11.7% -> 57
 * and 3.1%, Spanish 107 and 6.2% -> 7 and 2.9% (Parakeet). The price: SenseVoice glues the lines of
 * two people in fast dialogue more often, about 1 -> 8 in 100.
 *
 * Used only on the recognizer thread.
 */
class SentenceAudio(private val sampleRate: Int) {
    /** [finished] sentences, and the [waiting] text that may still go on. */
    data class Heard(val finished: List<String>, val waiting: String)

    private class Pause(val atSample: Int, val letters: Int)

    private var audio = FloatArray(0)
    private var waiting = ""
    // The start of a sentence that got too long to hear again: only its text is kept
    private var beginning = ""
    // The model's text for [audio] so far
    private var heardBefore = ""
    // Where the pieces so far ended, and how many letters had been said by then
    private val pauses = mutableListOf<Pause>()

    /** True once the sentence is too long to hear again with every piece. */
    fun isFull(maxSec: Float): Boolean = audio.size > maxSec * sampleRate

    /** The sentence so far with [piece] after it, and between them the silence that was left out (shortened). */
    fun with(piece: FloatArray, samplesSkipped: Long): FloatArray {
        val silence = if (audio.isEmpty()) 0 else minOf(samplesSkipped, (LONGEST_SILENCE_SEC * sampleRate).toLong()).toInt()
        return audio.copyOf(audio.size + silence + piece.size).also { piece.copyInto(it, audio.size + silence) }
    }

    /**
     * What the model made of [heard], the sound that [with] returned. Null if the words it had
     * heard before are gone: with longer sound a model can skip half of it, and Parakeet sometimes
     * goes on in English ("The gastronomy of Mallorca" for "La gastronomía de Mallorca").
     */
    fun onHeard(heard: FloatArray, text: String): Heard? {
        val whole = SentenceEndings.withMissingStops(text, pauses.map { it.letters })
        val letters = lettersIn(whole)
        if (pauses.isNotEmpty() && !stillSays(heardBefore, whole)) return null
        heardBefore = whole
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
        return withBeginning(sentences.take(done), sentences.drop(done).fold("") { all, next -> SpeechText.joinFragments(all, next) })
    }

    private fun withBeginning(finished: List<String>, rest: String): Heard {
        val next = finished.firstOrNull() ?: rest
        val endsBefore = beginning.isNotEmpty() && SentenceEndings.isBetween(beginning, next)
        val whole = when {
            endsBefore -> listOf(SentenceEndings.closed(beginning)) + finished
            finished.isEmpty() -> finished
            else -> listOf(SpeechText.joinFragments(beginning, next)) + finished.drop(1)
        }
        waiting = if (whole.isEmpty()) SpeechText.joinFragments(beginning, rest) else rest
        if (whole.isNotEmpty()) beginning = ""
        return Heard(whole, waiting)
    }

    /** The sentence got too long to hear again with every piece: its text stays, its sound goes. */
    fun forgetSound() {
        val text = SpeechText.trimCutPieceEnding(waiting)
        startNew()
        beginning = text
        waiting = text
    }

    val isTooLongToRead: Boolean get() = waiting.length > MAX_CHARACTERS

    /** True if at least half the words of [before] are still in [now]. */
    private fun stillSays(before: String, now: String): Boolean {
        val words = wordsIn(before)
        // The first word or two are often misheard until more follows
        if (words.size < FEWEST_WORDS_TO_JUDGE) return true
        val left = wordsIn(now).groupingBy { it }.eachCount().toMutableMap()
        val kept = words.count { word -> (left[word] ?: 0).also { if (it > 0) left[word] = it - 1 } > 0 }
        return kept * 2 >= words.size
    }

    /** Pairs of letters in Japanese and Chinese, which don't write spaces. */
    private fun wordsIn(text: String): List<String> {
        val plain = text.lowercase().filter { it == ' ' || WritingSystem.isWordChar(it) }
        return if (plain.any(WritingSystem::isUnspaced)) plain.filter { it != ' ' }.windowed(2) else plain.split(' ').filter { it.isNotEmpty() }
    }

    private fun pauseNear(letters: Int): Pause? =
        pauses.dropLast(1).minByOrNull { abs(it.letters - letters) }?.takeIf { abs(it.letters - letters) <= NEAR_LETTERS }

    private fun startAfter(pause: Pause) {
        audio = audio.copyOfRange(pause.atSample, audio.size)
        val later = pauses.filter { it.atSample > pause.atSample }.map { Pause(it.atSample - pause.atSample, maxOf(0, it.letters - pause.letters)) }
        pauses.clear()
        pauses += later
        heardBefore = heardBefore.dropLetters(pause.letters)
    }

    /** Starts a new sentence and returns the text of the one that was waiting. */
    fun startNew(): String = waiting.also {
        audio = FloatArray(0)
        waiting = ""
        beginning = ""
        heardBefore = ""
        pauses.clear()
    }

    private fun String.dropLetters(count: Int): String {
        var letters = 0
        return dropWhile { letters < count && (!it.isLetterOrDigit() || ++letters <= count) }
    }

    companion object {
        private const val LONGEST_SILENCE_SEC = 0.3f
        // Someone who never ends a sentence still gets a new line now and then
        private const val MAX_CHARACTERS = 300
        private const val FEWEST_WORDS_TO_JUDGE = 4
        // The same words can be heard with a few letters more or less
        private const val NEAR_LETTERS = 4

        fun lettersIn(text: String): Int = text.count { it.isLetterOrDigit() }
    }
}
