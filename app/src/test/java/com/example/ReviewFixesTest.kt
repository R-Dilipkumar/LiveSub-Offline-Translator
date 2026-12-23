package com.example

import com.example.asr.NoiseTextFilter
import com.example.asr.OfflinePhraseRecognizer.Companion.tidySpaces
import com.example.asr.SpeechRecognizerEngine.Companion.joinFragments
import com.example.asr.SpeechRecognizerEngine.Companion.lowerCaseShouting
import com.example.audio.VoiceIsolationProcessor
import com.example.overlay.SubtitlePager
import com.example.translate.LanguageDetectionGate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test per fault found in the release review of 2026-12-23. */
class ReviewFixesTest {

    @Test
    fun wordsEndingInAVowelSignKeepTheSpaceAfterThem() {
        assertEquals("यह अच्छा है लेकिन महंगा", joinFragments("यह अच्छा है", "लेकिन महंगा"))
        assertEquals("আমি বাড়ি যাচ্ছি", joinFragments("আমি বাড়ি", "যাচ্ছি"))
        assertEquals("நான் வீட்டுக்கு போகிறேன்", joinFragments("நான் வீட்டுக்கு", "போகிறேன்"))
        assertEquals("วันนี้ อากาศดี", joinFragments("วันนี้", "อากาศดี"))
        assertEquals("Bueno, ¿qué quieres?", joinFragments("Bueno,", "¿qué quieres?"))
        assertEquals("He said \"yes", joinFragments("He said", "\"yes"))
        // Unchanged: no space around Chinese characters or kana
        assertEquals("昨日友達と映画を", joinFragments("昨日友達と", "映画を"))
    }

    @Test
    fun familyWordsAndRepeatedAnswersAreNotSinging() {
        val filter = NoiseTextFilter()
        for (speech in listOf("दादा दादी", "नाना नानी", "দাদা দাদি", "No, no, no, no!", "Go! Go! Go! Go!", "对对对对", "네 네 네 네")) {
            assertNotNull(speech, filter.filter(speech, learn = false))
        }
        for (singing in listOf("la la la la", "啦啦啦啦", "yeah yeah yeah yeah yeah yeah")) {
            assertNull(singing, filter.filter(singing, learn = false))
        }
    }

    @Test
    fun spacesBetweenChineseCharactersAreRemoved() {
        assertEquals("迦南没有大森林，所以木材非常昂贵", tidySpaces("迦 南 没 有 大 森 林 ， 所 以 木 材 非 常 昂 贵"))
        assertEquals("miles away, you are using a satellite.", tidySpaces("miles away , you are using a satellite ."))
        assertEquals("我用 iPhone 拍照", tidySpaces("我 用 iPhone 拍 照"))
        assertEquals("Wait ... what", tidySpaces("Wait ... what"))
    }

    @Test
    fun capitalsOnlyTextIsPutInSmallLetters() {
        assertEquals("when I call you", lowerCaseShouting("WHEN I CALL YOU"))
        assertEquals("они умеют", lowerCaseShouting("ОНИ УМЕЮТ"))
        assertEquals("NASA is here", lowerCaseShouting("NASA is here"))
        assertEquals("駅はどこ", lowerCaseShouting("駅はどこ"))
    }

    @Test
    fun aMissingLatinPackIsReportedNotTakenForEnglish() {
        val gate = LanguageDetectionGate()
        val usable: (String) -> Boolean = { it == "en" || it == "ja" }
        gate.resolveAmong(listOf("en" to 0.95f), 0.5f, "How are you", usable)
        assertEquals("fr", gate.resolveAmong(listOf("fr" to 0.95f), 0.5f, "Je ne sais pas où il est", usable))
        // A language the translator can't handle at all is reported too, not turned into English
        assertEquals("x-ml", gate.resolveAmong(listOf("x-ml" to 0.95f), 0.5f, "എനിക്ക് അറിയില്ല", usable))
        assertEquals("en", gate.lastConfidentLanguage)
    }

    @Test
    fun switchingToMovieStyleAfterHoursIsQuick() {
        val pager = SubtitlePager()
        repeat(5_000) { pager.submit(it.toLong(), "Sentence number $it.", isFinal = true, nowMs = it * 1_000L) }
        var paginations = 0
        val frame = pager.display(5_000_000L) { paginations++; listOf(it) }
        assertTrue("$paginations paginations", paginations < 100)
        assertTrue(frame.text, frame.text.substringAfterLast(' ').trimEnd('.').toInt() > 4_990)
        assertTrue(frame.readableUntilMs > 5_000_000L)
    }

    @Test
    fun theQuietVoiceBoostActsTheSameOnMicrophoneAndPhoneAudio() {
        val quiet = FloatArray(16_000 * 3) { 0.0125f * kotlin.math.sin(it * 0.3f) }
        val loud = FloatArray(16_000) { 0.3f * kotlin.math.sin(it * 0.3f) }
        fun clippedAfterLoudVoice(chunk: Int): Int {
            val processor = VoiceIsolationProcessor()
            fun feed(audio: FloatArray) = (audio.indices step chunk).flatMap { start ->
                processor.process(audio.copyOfRange(start, minOf(start + chunk, audio.size)), isFilterEnabled = false, boostQuietVoices = true).toList()
            }
            feed(quiet)
            return feed(loud).count { kotlin.math.abs(it) >= 0.98f }
        }
        val phone = clippedAfterLoudVoice(640)
        val microphone = clippedAfterLoudVoice(4096)
        assertTrue("phone $phone, microphone $microphone", kotlin.math.abs(phone - microphone) < 1_500)
    }

    @Test
    fun audioIsNotLostWhenItIsProcessedInBlocks() {
        val input = FloatArray(4096) { it / 8192f }
        assertArrayEquals(input, VoiceIsolationProcessor().process(input, isFilterEnabled = false), 0f)
    }

    @Test
    fun theSameErrorTwiceIsShownTwice() {
        AppErrors.show(ErrorKind.ENGINE, "SenseVoice isn't downloaded yet.")
        val first = AppErrors.current.value!!
        AppErrors.dismiss()
        assertNull(AppErrors.current.value)
        AppErrors.show(ErrorKind.ENGINE, "SenseVoice isn't downloaded yet.")
        val second = AppErrors.current.value!!
        assertEquals(first.message, second.message)
        assertNotEquals(first, second)
        // Only the part that recovered clears its own error
        AppErrors.clear(ErrorKind.CAPTURE)
        assertEquals(second, AppErrors.current.value)
        AppErrors.clear(ErrorKind.ENGINE)
        assertNull(AppErrors.current.value)
    }
}
