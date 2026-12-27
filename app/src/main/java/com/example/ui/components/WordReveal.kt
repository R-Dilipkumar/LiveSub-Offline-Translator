package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.overlay.SubtitleLayout
import kotlinx.coroutines.delay

// 30 letters a second: ahead of reading (15 to 20), so it never holds the reader up
private const val MS_PER_LETTER = 33f
// However much arrives at once, its last word is there after this long. A whole sentence of 190
// letters in 1.5 s ran through a 4-line window before its first line could be read.
private const val LONGEST_REVEAL_MS = 5_000f
// About 15 letters a second
private const val READING_MS_PER_LETTER = 66L

/** Up to where the text has been let in: everything before line [id], and [length] of its characters. */
data class RevealPoint(val id: Long, val length: Int)

data class RevealStep(val next: RevealPoint, val letters: Long)

fun endOf(lines: List<RollLine>) = lines.lastOrNull()?.let { RevealPoint(it.id, it.text.length) } ?: RevealPoint(0L, 0)

/** The part of [lines] that has been let in. Words that were already shown never leave again. */
fun revealed(lines: List<RollLine>, upTo: RevealPoint): List<RollLine> = lines.mapNotNull { line ->
    when {
        line.id < upTo.id -> line
        line.id > upTo.id -> null
        else -> line.copy(text = line.text.take(wholeWords(line.text, upTo.length)).trimEnd()).takeIf { it.text.isNotEmpty() }
    }
}

/** The next word to let in; null when everything is shown. */
fun nextWord(lines: List<RollLine>, shown: RevealPoint): RevealStep? {
    val line = lines.firstOrNull { waitingPart(it, shown).isNotEmpty() } ?: return null
    val waiting = waitingPart(line, shown)
    val word = SubtitleLayout.tokenize(waiting).first()
    return RevealStep(RevealPoint(line.id, line.text.length - waiting.length + word.length), SubtitleLayout.readingWeight(word))
}

/** How long each letter that still waits gets. */
fun msPerLetter(lines: List<RollLine>, shown: RevealPoint): Float =
    minOf(MS_PER_LETTER, LONGEST_REVEAL_MS / lettersWaiting(lines, shown).coerceAtLeast(1L))

private fun lettersWaiting(lines: List<RollLine>, shown: RevealPoint): Long = lines.sumOf { SubtitleLayout.readingWeight(waitingPart(it, shown)) }

private fun waitingPart(line: RollLine, shown: RevealPoint): String = when {
    line.id < shown.id -> ""
    line.id > shown.id -> line.text
    else -> line.text.substring(wholeWords(line.text, shown.length))
}

/** A better translation can move the words: a word that is half in is shown whole. */
private fun wholeWords(text: String, length: Int): Int {
    var end = 0
    for (word in SubtitleLayout.tokenize(text)) {
        if (end >= length) break
        end += word.length
    }
    return end
}

/**
 * Lets new words in one after another instead of 7 or 12 at once, so the eye can follow them from
 * left to right.
 */
@Stable
class WordReveal(lines: List<RollLine>) {
    private var shown by mutableStateOf(endOf(lines))

    fun visible(lines: List<RollLine>): List<RollLine> = revealed(lines, shown)

    /** For the words that still wait, at an easy pace. */
    fun readingTimeMs(lines: List<RollLine>): Long = lettersWaiting(lines, shown) * READING_MS_PER_LETTER

    suspend fun run(lines: List<RollLine>) {
        val pace = msPerLetter(lines, shown)
        while (true) {
            val step = nextWord(lines, shown) ?: return
            delay((step.letters * pace).toLong())
            shown = step.next
        }
    }
}

/** [lines] as far as their words have been let in. [onNewWords] hears until when they need to stay to be read. */
@Composable
fun revealWordByWord(lines: List<RollLine>, onNewWords: (readableUntilMs: Long) -> Unit): List<RollLine> {
    val reveal = remember { WordReveal(lines) }
    LaunchedEffect(lines) {
        onNewWords(System.currentTimeMillis() + reveal.readingTimeMs(lines))
        reveal.run(lines)
    }
    return reveal.visible(lines)
}
