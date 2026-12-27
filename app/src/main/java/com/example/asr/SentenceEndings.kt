package com.example.asr

import com.example.text.WritingSystem
import kotlin.math.abs

/**
 * Finds sentence ends that a speech model left out when it heard two sentences together
 * ("...is trustworthy What other websites"). Only looks where the speaker paused.
 */
object SentenceEndings {
    // Finished verb forms. Casual ones that also occur in mid-sentence (だ, よ, ね, た) are left out.
    private val JAPANESE_ENDS = Regex("(?:です|ます|でした|ました|ません|でしょう|ましょう|ください|下さい)(?:か|ね|よ|よね|かね)?$|(?:だよ|だね|だよね|るよ|たよ|いよ|るね|たね|いね|かい|んだ|かな|かしら)$")
    private val KOREAN_ENDS = Regex("(?:니다|니까|세요|네요|어요|아요|해요|에요|예요|지요|죠|군요|는데요|까요)$")
    // が, と, けど and so on after a finished verb carry the sentence on
    private val JAPANESE_CARRIES_ON = Regex("^(?:が|けど|けれど|から|ので|のに|し|と|ように|という|(?:か|よ|ね|な|わ|よね|かね|っけ)(?:[^\\p{L}]|$))")

    // German writes every noun with a capital, so there it says nothing about sentences
    private val GERMAN = Regex("(?:^| )(?:der|die|das|den|dem|und|ist|nicht|ein|eine|ich|sie|wir|zu|mit)(?: |$)", RegexOption.IGNORE_CASE)

    // No sentence ends on these: a name follows ("off the | Eastern coast")
    private val NEVER_LAST = setOf(
        "the", "and", "our", "his", "her", "its", "los", "las", "del", "una", "por", "con", "que", "les", "des", "une", "par", "sur", "dos", "das", "uma", "com", "gli", "della", "для", "что", "как"
    )

    private val MARKS = charArrayOf(',', '、', '，', ' ')

    /** True if a sentence ends between [before] and [after], which were said with a pause between them. */
    fun isBetween(before: String, after: String): Boolean {
        val said = before.trimEnd(*MARKS)
        val next = after.trimStart(*MARKS)
        if (said.isEmpty() || next.isEmpty()) return false
        if (WritingSystem.hasKana(said) && WritingSystem.hasKana(next)) return JAPANESE_ENDS.containsMatchIn(said) && !JAPANESE_CARRIES_ON.containsMatchIn(next)
        if (KOREAN_ENDS.containsMatchIn(said)) return true
        if (saysItInAnotherScript(said, next)) return true
        // A capital starts a sentence, unless it is a name ("Orthodox Christian") or "I"
        val lastWord = said.substringAfterLast(' ')
        val nextWord = next.substringBefore(' ')
        return next.first().isUpperCase() && !GERMAN.containsMatchIn(said) && !lastWord.first().isUpperCase() && lastWord.length > SHORTEST_LAST_WORD && lastWord !in NEVER_LAST && nextWord.substringBefore('\'') != "I" && nextWord.drop(1).none { it.isUpperCase() }
    }

    // One sentence is translated from one language, so another writing system starts a new one
    private fun saysItInAnotherScript(said: String, next: String): Boolean =
        WritingSystem.letterCount(said) >= MIN_SCRIPT_LETTERS && WritingSystem.letterCount(next) >= MIN_SCRIPT_LETTERS && WritingSystem.mainOf(said) != WritingSystem.mainOf(next)

    /** [text] with the full stops that are missing at [pauses] (how many letters were said before each). */
    fun withMissingStops(text: String, pauses: List<Int>): String {
        val out = StringBuilder(text)
        // Two pauses close together can point at the same place
        val ends = pauses.mapNotNull { pause -> wordStartsNear(text, pause).firstOrNull { isBetween(text.substring(0, it), text.substring(it)) } }
        for (at in ends.distinct().sortedDescending()) {
            val said = text.substring(0, at).trimEnd(*MARKS)
            if (said.last().isLetterOrDigit()) out.replace(said.length, at, stopAfter(said).let { if (it == '.') ". " else "$it" })
        }
        return out.toString()
    }

    /** [sentence] with a full stop at its end. */
    fun closed(sentence: String): String = sentence.trimEnd(*MARKS).let { if (it.last().isLetterOrDigit()) it + stopAfter(it) else it }

    private fun stopAfter(said: String): Char = if (WritingSystem.isUnspaced(said.last())) '。' else '.'

    /** Where a new word may begin close to [letters] letters into [text], nearest first. */
    private fun wordStartsNear(text: String, letters: Int): List<Int> {
        var count = 0
        val starts = mutableListOf<Pair<Int, Int>>()
        for (i in text.indices) {
            if (!text[i].isLetterOrDigit()) continue
            val isStart = i > 0 && (!WritingSystem.isWordChar(text[i - 1]) || WritingSystem.isUnspaced(text[i]))
            if (isStart && abs(count - letters) <= NEAR) starts += i to abs(count - letters)
            count++
        }
        return starts.sortedBy { it.second }.map { it.first }
    }

    // "is", "of", "in", "la", "de": a name follows them more often than a new sentence
    private const val SHORTEST_LAST_WORD = 2

    // A pause is found by counting letters, and the same words can be heard with a few more or less
    private const val NEAR = 6
    private const val MIN_SCRIPT_LETTERS = 4
}
