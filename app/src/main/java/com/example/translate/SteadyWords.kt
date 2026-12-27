package com.example.translate

import com.example.text.splitWords

/** When a translation goes on screen. The codes are saved on people's phones. */
enum class TranslationPace(val code: Int) {
    /** Finished sentences; of a long one also the words that have settled. Shown words don't change. */
    SMOOTH(0),
    /** Every draft, as soon as it is there. Its words can change until the sentence is finished. */
    FAST(1);

    companion object {
        fun fromCode(code: Int) = entries.firstOrNull { it.code == code } ?: SMOOTH
    }
}

/**
 * Decides which words of a sentence that is still being spoken may be shown, so that none has to
 * change later. Every draft is translated anew and can come out in another order; a word has
 * settled when two translations in a row have the same words up to it.
 */
class SteadyWords(private val holdMs: Long = HOLD_MS, private val youngMs: Long = YOUNG_MS, private val now: () -> Long) {
    private var sentenceId = Long.MIN_VALUE
    private var startedAt = 0L
    private var previous: List<String>? = null
    private var shown = emptyList<String>()
    private var language = ""
    // Length of the speech that the shown words translate
    private var shownFrom = 0

    /**
     * What is on screen of sentence [id]: the translation of [speech] into [target] has to go on from
     * here. Empty when it can't: the sentence can turn out to be two, and then the words belong to both.
     */
    fun shownOf(id: Long, speech: String, target: String): String =
        if (id == sentenceId && target == language && speech.length >= shownFrom * SAME_SPEECH) textOf(shown) else ""

    /** Most sentences are finished before this is true, and are then shown whole. */
    fun isWorthTranslating(id: Long): Boolean {
        if (id != sentenceId) start(id)
        return now() - startedAt >= youngMs
    }

    /** Takes in the translation of a draft of [speech]. Returns the words to show, or null when there is nothing new. */
    fun settle(id: Long, speech: String, target: String, translation: String): String? {
        if (id != sentenceId || target != language) {
            // In another language the sentence starts over, but not its age
            val age = startedAt.takeIf { id == sentenceId }
            start(id)
            if (age != null) startedAt = age
            language = target
        }
        val words = splitWords(translation.trim())
        val agreed = previous?.let { sameWords(it, words) } ?: 0
        previous = words
        val goesOn = agreed > shown.size && sameWords(shown, words) == shown.size
        if (!goesOn || now() - startedAt < holdMs) return null
        shown = words.take(agreed)
        shownFrom = speech.length
        return textOf(shown)
    }

    /** Without the full stop a translator puts after every draft: the sentence goes on. */
    private fun textOf(words: List<String>) = words.joinToString("").trimEnd().trimEnd(*SENTENCE_ENDS)

    private fun start(id: Long) {
        sentenceId = id
        startedAt = now()
        previous = null
        shown = emptyList()
        shownFrom = 0
    }

    private fun sameWords(a: List<String>, b: List<String>): Int {
        var count = 0
        while (count < minOf(a.size, b.size) && lettersOf(a[count]) == lettersOf(b[count])) count++
        return count
    }

    private fun lettersOf(word: String) = word.filter { it.isLetterOrDigit() }.lowercase()

    private companion object {
        // On recordings in three languages: at once showed fragments, and waiting for the end left up
        // to 23 s blank. With 3 s it was 9.5 s, and the finished text was as good as without.
        const val HOLD_MS = 3_000L
        const val YOUNG_MS = 1_500L
        const val SAME_SPEECH = 0.8f
        val SENTENCE_ENDS = charArrayOf('.', '!', '?', '…', '。', '！', '？', '।', '۔', '؟')
    }
}
