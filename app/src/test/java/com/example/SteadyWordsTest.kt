package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppSettings
import com.example.service.paceOf
import com.example.translate.LoadedTranslator
import com.example.translate.LocalTranslatorEngine
import com.example.translate.SteadyWords
import com.example.translate.TranslationPace
import com.example.translate.TranslationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Smooth: a word that has been shown doesn't change any more. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SteadyWordsTest {
    private var now = 0L
    private val steady = SteadyWords(holdMs = 3_000, youngMs = 1_500) { now }

    @Test
    fun aShortSentenceIsNotShownBeforeItIsFinished() {
        assertFalse(steady.isWorthTranslating(1))
        now = 1_600
        assertTrue(steady.isWorthTranslating(1))
        assertNull(steady.settle(1, SPEECH, "en", "I missed my sister"))
        now = 2_900
        assertNull(steady.settle(1, SPEECH, "en", "I missed my sister and"))
        assertEquals("", steady.shownOf(1, SPEECH, "en"))
    }

    @Test
    fun aLongSentenceShowsOnlyWhatTwoTranslationsAgreeOn() {
        steady.isWorthTranslating(1)
        now = 2_000
        assertNull(steady.settle(1, SPEECH, "en", "I missed my sister."))
        now = 4_000
        assertEquals("I missed my sister", steady.settle(1, SPEECH, "en", "I missed my sister and her friend, but there."))
        assertNull("nothing new has settled", steady.settle(1, SPEECH, "en", "I missed my sister while along the way"))
        assertEquals("I missed my sister while along the way", steady.settle(1, SPEECH, "en", "I missed my sister while along the way there were two"))
        assertEquals("I missed my sister while along the way", steady.shownOf(1, SPEECH, "en"))
    }

    @Test
    fun wordsOnScreenNeverChange() {
        steady.isWorthTranslating(1)
        now = 5_000
        steady.settle(1, SPEECH, "en", "Japan has about 70 islands")
        val shown = steady.settle(1, SPEECH, "en", "Japan has about 70 islands and")
        assertEquals("Japan has about 70 islands", shown)
        // Google starts over and puts it in another order: what no longer fits is not shown
        assertNull(steady.settle(1, SPEECH, "en", "There are about 70 islands in Japan"))
        assertNull(steady.settle(1, SPEECH, "en", "There are about 70 islands in Japan and"))
        assertEquals(shown, steady.shownOf(1, SPEECH, "en"))
        steady.isWorthTranslating(2)
        assertEquals("the next sentence starts empty", "", steady.shownOf(2, SPEECH, "en"))
    }

    @Test
    fun languagesWithoutSpacesSettleLetterByLetter() {
        steady.isWorthTranslating(1)
        now = 4_000
        steady.settle(1, SPEECH, "en", "日本には約70の島があります。")
        assertEquals("日本には約70の島があり、", steady.settle(1, SPEECH, "en", "日本には約70の島があり、その最大は本州です。"))
    }

    @Test
    fun aSentenceThatTurnsOutToBeTwoStartsOver() {
        steady.isWorthTranslating(1)
        now = 4_000
        steady.settle(1, "ich ging heim und er rief an", "en", "I went home and he")
        assertEquals("I went home and he", steady.settle(1, "ich ging heim und er rief an", "en", "I went home and he called"))
        assertEquals("", steady.shownOf(1, "ich ging heim.", "en"))
        assertEquals("I went home and he", steady.shownOf(1, "ich ging heim und er rief mich an.", "en"))
    }

    @Test
    fun anotherSubtitleLanguageStartsOver() {
        steady.isWorthTranslating(1)
        now = 4_000
        steady.settle(1, SPEECH, "en", "In many cases")
        steady.settle(1, SPEECH, "en", "In many cases it")
        assertEquals("", steady.shownOf(1, SPEECH, "de"))
        assertNull(steady.settle(1, SPEECH, "de", "In vielen Fällen"))
        assertEquals("In vielen Fällen", steady.settle(1, SPEECH, "de", "In vielen Fällen ist"))
    }

    @Test
    fun theDefaultFollowsTheLatencyUntilOneIsChosen() {
        assertEquals(TranslationPace.SMOOTH, paceOf(AppSettings(), isWordByWord = false))
        assertEquals(TranslationPace.FAST, paceOf(AppSettings(), isWordByWord = true))
        assertEquals(TranslationPace.SMOOTH, paceOf(AppSettings(translationPace = 0), isWordByWord = true))
        assertEquals(TranslationPace.FAST, paceOf(AppSettings(translationPace = 1), isWordByWord = false))
    }

    // ---- In the translator ----

    private val asked = CopyOnWriteArrayList<Pair<String, String>>()
    private val results = CopyOnWriteArrayList<TranslationResult>()

    /** Translates "a b" to "A B", and always goes on from what it is given. */
    private inner class Fake : LoadedTranslator {
        override fun translate(text: String, source: String, target: String, prefix: String): String {
            asked += text to prefix
            return text.uppercase()
        }
        override fun release() = Unit
    }

    private fun engine(pace: TranslationPace): LocalTranslatorEngine {
        val engine = LocalTranslatorEngine(ApplicationProvider.getApplicationContext<Context>()) { Fake() }
        engine.pace = pace
        engine.setSourceLanguage(engine.availableLanguages.first { it.code == "de" })
        CoroutineScope(Dispatchers.Default).launch { engine.translationFlow.collect { results += it } }
        engine.beginCapture(setOf("de"))
        return engine
    }

    private fun waitUntil(condition: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!condition()) delay(10) } }

    @Test
    fun theFinishedSentenceGoesOnFromTheShownWords() = runBlocking {
        val engine = engine(TranslationPace.SMOOTH)
        delay(300)
        engine.translateText("eins", isFinal = false, utteranceId = 1)
        delay(100)
        assertTrue("too young to be translated", asked.isEmpty())
        ShadowSystemClock.advanceBy(Duration.ofMillis(3_500))
        engine.translateText("eins zwei drei", isFinal = false, utteranceId = 1)
        waitUntil { asked.size == 1 }
        delay(100)
        assertTrue("one translation has not settled", results.isEmpty())
        engine.translateText("eins zwei drei vier", isFinal = false, utteranceId = 1)
        waitUntil { results.size == 1 }
        assertEquals("EINS ZWEI DREI", results[0].translatedText)
        assertFalse(results[0].isFinal)
        engine.translateText("eins zwei drei vier fünf", isFinal = true, utteranceId = 1)
        waitUntil { results.size == 2 }
        assertEquals("eins zwei drei vier fünf" to "EINS ZWEI DREI", asked.last())
        assertTrue(results[1].isFinal)
    }

    @Test
    fun fastAsksForFinishedSentencesFromScratch() = runBlocking {
        val engine = engine(TranslationPace.FAST)
        delay(300)
        engine.translateText("eins zwei", isFinal = false, utteranceId = 1)
        delay(100)
        assertTrue("drafts are for ML Kit", asked.isEmpty())
        engine.translateText("eins zwei drei", isFinal = true, utteranceId = 1)
        waitUntil { asked.isNotEmpty() }
        assertEquals("eins zwei drei" to "", asked.single())
    }

    private companion object {
        const val SPEECH = "the same speech each time"
    }
}
