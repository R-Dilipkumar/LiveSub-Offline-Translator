package com.example

import com.example.overlay.OVERLAY_BACKGROUND_OPACITY_RANGE
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayBackgroundOpacityTest {
    @Test
    fun theBackgroundCanBeRemovedCompletely() {
        val range = OVERLAY_BACKGROUND_OPACITY_RANGE
        assertEquals(0f, 0f.coerceIn(range), 0.0001f)
        assertEquals(0f, (-0.5f).coerceIn(range), 0.0001f)
        assertEquals(0.10f, 0.10f.coerceIn(range), 0.0001f)
        assertEquals(1f, 1.5f.coerceIn(range), 0.0001f)
    }
}
