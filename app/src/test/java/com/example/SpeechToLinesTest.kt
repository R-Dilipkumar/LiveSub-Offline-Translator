package com.example

import com.example.asr.AsrUtteranceEvent
import com.example.asr.ModelCatalog
import com.example.asr.OfflinePhraseRecognizer
import com.example.asr.SentenceAudio
import com.example.asr.SingleCharacter
import com.example.asr.SpeechLines
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** What SpeechLines makes of the recognizers' text: which drafts and finished lines, under which ids. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeechToLinesTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val events = CopyOnWriteArrayList<String>()
    private val lines = SpeechLines(scope) { null }

    @Before
    fun setUp() {
        scope.launch(Dispatchers.Unconfined) {
            lines.utteranceFlow.collect { event ->
                events += when (event) {
                    is AsrUtteranceEvent.Partial -> "draft ${event.utteranceId}${event.language?.let { " $it" }.orEmpty()}: ${event.text}"
                    is AsrUtteranceEvent.Final -> "line ${event.utteranceId}${event.language?.let { " $it" }.orEmpty()}: ${event.text}"
                }
            }
        }
    }

    @After
    fun tearDown() = scope.cancel()

    private fun useModel(id: String) = lines.useModel(ModelCatalog.models.first { it.id == id })

    private fun draft(text: String, now: Long) = lines.showDraft(lines.clean(text), now)

    /** A streaming recognizer finished a piece; the next one gets a new id. */
    private fun piece(text: String, now: Long) {
        lines.finishPiece(lines.clean(text), now)
        lines.startNextPiece()
    }

    private fun quiet(now: Long) = lines.endAfterPause(now, isSpeaking = false)

    private fun phrase(text: String, now: Long, language: String? = null, isSpeech: Boolean = true, cut: Boolean = false) =
        lines.addPhrase(OfflinePhraseRecognizer.Phrase(text, language, isSpeech, 2f, cutMidSpeech = cut), now)

    private fun stop() = lines.endWaitingSentence()

    private fun shown() = lines.partialTextFlow.value

    private fun assertEvents(vararg expected: String) {
        // Events go through a channel to the flow
        val end = System.currentTimeMillis() + 2_000
        while (events.size < expected.size && System.currentTimeMillis() < end) Thread.sleep(5)
        Thread.sleep(30)
        assertEquals(expected.joinToString("\n"), events.joinToString("\n"))
        events.clear()
    }

    // ---- Streaming ----

    @Test
    fun piecesOfOneSentenceBecomeOneLine() {
        draft("I think", 1_000)
        draft("I think that", 1_100)
        assertEquals("I think that", shown())
        piece("I think that", 1_200)
        draft("we should", 1_500)
        assertEquals("I think that we should", shown())
        piece("we should go.", 1_800)
        assertEvents("draft 1: I think", "draft 1: I think that", "draft 1: I think that", "draft 1: I think that we should", "line 1: I think that we should go.")
    }

    @Test
    fun severalSentencesInOnePieceBecomeSeveralLines() {
        piece("Hello there. How are you? I am", 1_000)
        quiet(1_200)
        quiet(3_000)
        assertEvents("line 1: Hello there.", "line 2: How are you?", "draft 3: I am", "line 3: I am")
    }

    @Test
    fun aLoneCharacterJoinsTheNextSentenceIfItComesSoon() {
        piece("私", 1_000)
        draft("は学生", 1_400)
        piece("は学生です", 1_900)
        piece("え", 3_000)
        piece("今日は晴れです", 6_000)
        assertEvents("draft 2: 私は学生", "line 2: 私は学生です", "line 4: 今日は晴れです")
    }

    @Test
    fun aLoneCharacterCanBeDroppedOrKept() {
        lines.singleCharacterMode = SingleCharacter.DROP
        piece("私", 1_000)
        lines.singleCharacterMode = SingleCharacter.KEEP
        piece("私", 2_000)
        quiet(5_000)
        assertEvents("draft 2: 私", "line 2: 私")
    }

    @Test
    fun anotherWritingSystemStartsItsOwnLine() {
        piece("今日は学校に", 1_000)
        piece("let us go home", 1_300)
        stop()
        assertEvents("draft 1: 今日は学校に", "line 1: 今日は学校に", "draft 2: let us go home", "line 2: let us go home")
    }

    @Test
    fun noiseAndStatusTextsNeverBecomeLines() {
        for ((i, text) in listOf("", "嗯嗯", "la la la la la la la", "Listening...", "[Music]").withIndex()) piece(text, 1_000L + i * 100)
        draft("Listening...", 2_000)
        stop()
        assertEvents()
    }

    @Test
    fun aCapitalsOnlyModelGetsNormalSentences() {
        useModel("zipformer_multilingual_universal")
        draft("HELLO I", 1_000)
        piece("HELLO I AM HERE", 1_200)
        stop()
        assertEvents("draft 1: Hello I", "draft 1: Hello I am here", "line 1: Hello I am here")
    }

    @Test
    fun aOneLanguageModelNamesItsLanguage() {
        useModel("kroko_de")
        piece("Guten Tag.", 1_000)
        assertEvents("line 1 de: Guten Tag.")
    }

    @Test
    fun withoutJoiningEveryPieceIsALine() {
        lines.joinSentencePieces = false
        piece("I think that", 1_000)
        piece("we should go", 1_500)
        assertEvents("line 1: I think that", "line 2: we should go")
    }

    // ---- Whole phrases ----

    @Test
    fun aPieceCutMidSpeechDoesNotEndTheSentence() {
        phrase("The East African islands are.", 1_000, cut = true, language = "en")
        assertEquals("The East African islands are", shown())
        phrase("in the Indian Ocean.", 3_000, language = "en")
        assertEquals("", shown())
        assertEvents("draft 1 en: The East African islands are", "line 1 en: The East African islands are in the Indian Ocean.")
    }

    @Test
    fun aSentenceIsInTheLanguageMostOfItWasHeardIn() {
        phrase("Wir gehen heute alle zusammen", 1_000, cut = true, language = "de")
        phrase("ins Kino.", 2_000, language = "nl")
        assertEvents("draft 1 de: Wir gehen heute alle zusammen", "line 1 de: Wir gehen heute alle zusammen ins Kino.")
    }

    @Test
    fun aFalseFullStopInJapaneseIsNotBelieved() {
        phrase("学校の後に。", 1_000, language = "ja")
        phrase("友達と会いました。", 2_000, language = "ja")
        assertEvents("draft 1 ja: 学校の後に", "line 1 ja: 学校の後に友達と会いました。")
    }

    @Test
    fun musicAndNoiseArePhrasesWithoutLines() {
        phrase("♪", 1_000, isSpeech = false)
        phrase("嗯。", 1_100)
        phrase("", 1_200)
        assertEvents()
    }

    @Test
    fun aRepeatedSentenceIsShownAgain() {
        phrase("はい。", 1_000)
        phrase("はい。", 2_000)
        assertEvents("line 1: はい。", "line 2: はい。")
    }

    // ---- Heard together with the unfinished sentence ----

    private fun heard(waiting: String, now: Long, vararg finished: String) = lines.addPhrase(
        OfflinePhraseRecognizer.Phrase(waiting, "en", isSpeech = true, durationSec = 2f, sentences = SentenceAudio.Heard(finished.toList(), waiting)), now
    )

    @Test
    fun aSentenceThatGoesOnKeepsItsLine() {
        useModel("sensevoice")
        heard("Some festivals have special camping areas.", 1_000)
        lines.endPhraseAfterPause(1_300, isSpeaking = false)
        assertTrue("too soon", lines.isPhraseWaiting)
        heard("Some festivals have special camping areas for families with young children.", 1_500)
        lines.endPhraseAfterPause(2_200, isSpeaking = false)
        assertFalse(lines.isPhraseWaiting)
        assertEvents(
            "draft 1 en: Some festivals have special camping areas.",
            "draft 1 en: Some festivals have special camping areas for families with young children.",
            "line 1 en: Some festivals have special camping areas for families with young children."
        )
    }

    @Test
    fun finishedSentencesBecomeLinesAndTheRestWaits() {
        useModel("sensevoice")
        heard("Nice to see you.", 1_000)
        heard("Business has been good", 2_000, "Nice to see you.")
        heard("", 3_000, "Business has been good?")
        heard("I see. That is good.", 4_000)
        lines.endWaitingPhrase()
        assertEvents(
            "draft 1 en: Nice to see you.", "line 1 en: Nice to see you.", "draft 2 en: Business has been good",
            "line 2 en: Business has been good?", "draft 4 en: I see. That is good.", "line 4 en: I see.", "line 5 en: That is good."
        )
    }
}
