package com.example.ui.components

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

// About two long sentences; more would hide too much of the video
private const val MOST_EXTRA_LINES = 4

/**
 * Lets the window get longer at the bottom while text comes in, so the lines being read stay where
 * they are. When it can't get longer it turns the page: the newest lines move to the top once, and
 * it grows again from there.
 */
@Stable
class WindowGrowth(private val roomBelowPx: () -> Int) {
    var extraLines by mutableIntStateOf(0)
        private set
    // With how many extra lines the box was laid out last: one frame behind extraLines
    private var laidOutLines by mutableIntStateOf(0)

    /** Lines that are already there but not in the taller box yet: the text must not move meanwhile. */
    val pendingLines: Int get() = (extraLines - laidOutLines).coerceAtLeast(0)

    private fun possibleLines(linePx: Float): Int {
        val room = roomBelowPx() / linePx - pendingLines
        return minOf(MOST_EXTRA_LINES - extraLines, room.toInt()).coerceAtLeast(0)
    }

    /** [lines] more are needed. Returns how many the window doesn't take: that far the text rolls up. */
    fun grow(lines: Int, linePx: Float): Int {
        val possible = possibleLines(linePx)
        if (lines > possible && extraLines > 0) {
            extraLines = 0
            return lines
        }
        extraLines += minOf(lines, possible)
        return lines - minOf(lines, possible)
    }

    /** [lines] more are coming with this sentence: better to turn the page now than in the middle of it. */
    fun prepareFor(lines: Int, linePx: Float) {
        if (lines > possibleLines(linePx)) reset()
    }

    fun reset() {
        extraLines = 0
    }

    /** The box is laid out with [lines] extra lines. Returns by how many it became shorter. */
    fun onLaidOut(lines: Int): Int {
        val shorterBy = (laidOutLines - lines).coerceAtLeast(0)
        if (laidOutLines != lines) laidOutLines = lines
        return shorterBy
    }
}
