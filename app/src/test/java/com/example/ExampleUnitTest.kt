package com.example

import com.example.audio.AudioUtils
import com.example.audio.VoiceIsolationProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun testDbLevelCalculation() {
        assertEquals(0f, AudioUtils.calculateDbLevel(FloatArray(160) { 0f }), 0.001f)
        assertTrue(AudioUtils.calculateDbLevel(FloatArray(160) { 0.8f }) > 50f)
        // What a blocked app delivers: near-digital silence
        assertTrue(AudioUtils.calculateDbLevel(FloatArray(160) { 0.00001f }) < 5.0f)
    }

    @Test
    fun testAudioUtilsCalculateDbLevelRobustness() {
        assertEquals(0f, AudioUtils.calculateDbLevel(FloatArray(0)), 0.0001f)
        val db = AudioUtils.calculateDbLevel(floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, 0.5f, Float.NEGATIVE_INFINITY))
        assertTrue(!db.isNaN() && !db.isInfinite() && db >= 0f)
    }

    @Test
    fun testVoiceIsolationEmptyInput() {
        assertEquals(0, VoiceIsolationProcessor().process(FloatArray(0)).size)
    }
}
