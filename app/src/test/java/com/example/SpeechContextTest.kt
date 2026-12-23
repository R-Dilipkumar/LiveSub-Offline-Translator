package com.example

import com.example.asr.SpeechContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechContextTest {
    private fun speech(seconds: Float, value: Float = 0.1f) = FloatArray((seconds * 16_000).toInt()) { value }

    @Test
    fun onlySpeechInTheChosenLanguageBecomesContext() {
        val context = SpeechContext(16_000, expectedScript = "tamil")
        assertEquals(0, context.lead().size)
        context.onRecognized(speech(2.5f), "मतियरसै") // Tamil speech written in Hindi letters: misleading
        assertEquals(0, context.lead().size)
        context.onRecognized(speech(1f), "அரசு") // too short to help
        assertEquals(0, context.lead().size)
        context.onRecognized(speech(5f, 0.2f), "இந்த விதிகள்")
        // The last 3 s of it, then 0.2 s of silence
        assertEquals((3.2f * 16_000).toInt(), context.lead().size)
        assertEquals(0.2f, context.lead().first(), 0f)
        assertEquals(0f, context.lead().last(), 0f)
        context.reset()
        assertEquals(0, context.lead().size)
    }

    @Test
    fun textInAnImpossibleScriptIsNotShown() {
        val tamil = SpeechContext(16_000, expectedScript = "tamil")
        assertTrue(tamil.isMisread("मतियरसै मिघौ"))
        assertTrue(tamil.isMisread("keta bodo bi"))
        assertTrue(!tamil.isMisread("இந்த விதிகள்") && !tamil.isMisread("okay சூப்பர்") && !tamil.isMisread("123"))
        // Latin-script languages: a stray Greek or Russian word may well have been said
        assertTrue(!SpeechContext(16_000, "latin").isMisread("привет"))
        assertTrue(!SpeechContext(16_000, null).isMisread("मतियरसै"))
    }

    @Test
    fun withAutoDetectTheContextFollowsTheSpeaker() {
        val context = SpeechContext(16_000, expectedScript = null)
        repeat(3) { context.onRecognized(speech(3f, 0.1f), "नमस्ते दुनिया") }
        val hindi = context.lead()
        assertTrue(hindi.isNotEmpty())
        // One piece in another script may be a mistake; a second one is a change of language
        context.onRecognized(speech(3f, 0.3f), "இந்த விதிகள்")
        assertEquals(hindi.first(), context.lead().first(), 0f)
        context.onRecognized(speech(3f, 0.3f), "இந்த விதிகள்")
        assertEquals(0.3f, context.lead().first(), 0f)
    }

    @Test
    fun theContextsOwnTextIsLeftOut() {
        val tokens = arrayOf("▁ab", "c", "▁de", "f", "▁g")
        val times = floatArrayOf(0.5f, 1.2f, 3.19f, 3.4f, 4f)
        assertEquals(" def g", SpeechContext.textAfter(tokens, times, 3.2f))
        assertEquals("", SpeechContext.textAfter(emptyArray(), FloatArray(0), 3.2f))
    }
}
