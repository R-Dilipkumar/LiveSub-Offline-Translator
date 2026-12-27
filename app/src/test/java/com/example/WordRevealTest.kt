package com.example

import com.example.ui.components.RevealPoint
import com.example.ui.components.RollLine
import com.example.ui.components.endOf
import com.example.ui.components.msPerLetter
import com.example.ui.components.nextWord
import com.example.ui.components.revealed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordRevealTest {
    private fun line(id: Long, text: String) = RollLine(id, text, isFinal = true)

    private fun steps(lines: List<RollLine>, from: RevealPoint): List<String> {
        val seen = mutableListOf<String>()
        var at = from
        while (true) {
            at = nextWord(lines, at)?.next ?: return seen
            seen += revealed(lines, at).joinToString(" / ") { it.text }
        }
    }

    @Test
    fun wordsComeOneByOneAndThenTheNextSentence() {
        val lines = listOf(line(1, "Good morning."), line(2, "How are you?"))
        assertEquals(
            listOf("Good morning. / How", "Good morning. / How are", "Good morning. / How are you?"),
            steps(lines, endOf(lines.take(1)))
        )
        assertNull(nextWord(lines, endOf(lines)))
    }

    @Test
    fun aGrowingDraftOnlyAddsItsNewWords() {
        val before = listOf(line(1, "I think"))
        assertEquals(listOf("I think I", "I think I should", "I think I should go."), steps(listOf(line(1, "I think I should go.")), endOf(before)))
    }

    @Test
    fun aBetterTranslationNeverTakesShownWordsAway() {
        val draft = listOf(line(1, "He went to the shop"))
        val better = listOf(line(1, "He walked to the supermarket yesterday"))
        // 19 characters were shown; the word that is there now is shown whole
        assertEquals("He walked to the supermarket", revealed(better, endOf(draft)).single().text)
        assertEquals(listOf("He walked to the supermarket yesterday"), steps(better, endOf(draft)))
        assertEquals("a shorter one is simply there", emptyList<String>(), steps(listOf(line(1, "He went")), endOf(draft)))
    }

    @Test
    fun japaneseComesInCharacterByCharacter() {
        assertEquals(listOf("今", "今日", "今日は。"), steps(listOf(line(1, "今日は。")), RevealPoint(0, 0)))
    }

    @Test
    fun aLongChunkIsFasterSoItNeverFallsBehind() {
        val short = listOf(line(1, "How are you?"))
        val long = listOf(line(1, "word ".repeat(60).trim()))
        val start = RevealPoint(0, 0)
        assertEquals(33f, msPerLetter(short, start), 0.01f)
        val total = msPerLetter(long, start) * long.single().text.length
        assertTrue("took $total ms", total <= 5_001f)
        // More speech while it still comes in: the rest goes faster
        assertTrue(msPerLetter(long + line(2, "word ".repeat(40).trim()), start) < msPerLetter(long, start))
    }
}
