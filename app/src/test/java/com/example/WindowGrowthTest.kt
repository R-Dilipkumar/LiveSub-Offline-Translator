package com.example

import com.example.ui.components.WindowGrowth
import org.junit.Assert.assertEquals
import org.junit.Test

/** The window takes in new lines at the bottom, so the text above stays where it is. */
class WindowGrowthTest {
    private var roomPx = 10_000
    private val growth = WindowGrowth { roomPx }

    /** As when the box has been drawn with its new height. */
    private fun layOut() = growth.onLaidOut(growth.extraLines)

    @Test
    fun itGrowsUntilItIsFullAndThenTurnsThePageOnce() {
        for (line in 1..4) {
            assertEquals("nothing rolls up", 0, growth.grow(1, 50f))
            assertEquals("the text waits for the taller box", 1, growth.pendingLines)
            assertEquals(0, layOut())
            assertEquals(line, growth.extraLines)
        }
        assertEquals("now it rolls", 1, growth.grow(1, 50f))
        assertEquals(0, growth.extraLines)
        assertEquals("and by the lines the box gives back", 4, layOut())
        assertEquals("then it grows again", 0, growth.grow(1, 50f))
    }

    @Test
    fun aSentenceThatWillNotFitTurnsThePageBeforeItStarts() {
        growth.grow(2, 50f)
        layOut()
        growth.prepareFor(2, 50f)
        assertEquals("it fits", 2, growth.extraLines)
        growth.prepareFor(3, 50f)
        assertEquals(0, growth.extraLines)
    }

    @Test
    fun atTheBottomOfTheScreenItRollsAsBefore() {
        roomPx = 60
        assertEquals("room for one of two", 1, growth.grow(2, 50f))
        layOut()
        roomPx = 10
        assertEquals(1, growth.grow(1, 50f))
        assertEquals("the page is turned", 0, growth.extraLines)
        layOut()
        assertEquals("no room at all", 3, growth.grow(3, 50f))
        assertEquals(0, growth.extraLines)
    }
}
