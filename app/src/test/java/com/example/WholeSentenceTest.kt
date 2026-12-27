package com.example

import com.example.asr.SentenceAudio
import com.example.asr.SentenceAudio.Heard
import com.example.asr.SentenceEndings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pieces heard together with the unfinished sentence before them. One "sample" is a tenth of a second here. */
class WholeSentenceTest {
    private val sentence = SentenceAudio(sampleRate = 10)

    /** A piece of [seconds]; the model makes [text] of everything since the last sentence end. */
    private fun hear(seconds: Int, text: String, samplesSkipped: Long = 0): Heard? =
        sentence.onHeard(sentence.with(FloatArray(seconds * 10), samplesSkipped), text)

    @Test
    fun aSentenceWithAPauseInItStaysWhole() {
        assertEquals(Heard(emptyList(), "Some festivals have special camping areas."), hear(3, "Some festivals have special camping areas."))
        assertEquals(
            Heard(emptyList(), "Some festivals have special camping areas for families with young children."),
            hear(2, "Some festivals have special camping areas for families with young children.")
        )
    }

    @Test
    fun aJapaneseSentenceInThreePiecesIsTranslatedWhole() {
        hear(3, "日本には約7000の島々があり。")
        hear(2, "日本には約7000の島々があり、その最大は本州列島で。")
        val whole = "日本には約7000の島々があり、その最大は本州列島で、世界で7番目に大きい島とされています。"
        assertEquals(Heard(emptyList(), whole), hear(3, whole))
    }

    @Test
    fun aFinishedSentenceLeavesAndItsSoundIsNotHeardAgain() {
        hear(3, "Nice to see you as well.")
        assertEquals(Heard(listOf("Nice to see you as well."), "Business has been good?"), hear(2, "Nice to see you as well. Business has been good?"))
        assertEquals("only the second piece and the new one", 30, sentence.with(FloatArray(10), samplesSkipped = 0).size)
    }

    @Test
    fun aSentenceEndInsideAPieceWaitsForAPause() {
        // The sound can't be cut there without losing a word
        assertEquals(Heard(emptyList(), "Yes. I will"), hear(3, "Yes. I will"))
        assertEquals(Heard(emptyList(), "Yes. I will come back later."), hear(2, "Yes. I will come back later."))
    }

    @Test
    fun aModelThatLosesWordsIsNotBelieved() {
        hear(4, "Then he took the lead in singing the songs.")
        assertNull(hear(2, "Then."))
        sentence.forgetSound()
        assertEquals(Heard(emptyList(), "Then he took the lead in singing the songs with his friends."), hear(2, "with his friends."))
    }

    @Test
    fun aModelThatChangesTheLanguageIsNotBelieved() {
        val spanish = "La gastronomía de Mallorca, como la de otras regiones similares del Mediterráneo, se basa en el pan."
        hear(4, "La gastronomía de Mallorca como la de otras regiones similares.")
        assertNull(hear(3, "The gastronomy of Mallorca, as the other similar regions of the Mediterranean, is based on bread."))
        assertEquals(Heard(emptyList(), spanish), hear(3, spanish))
        assertEquals(Heard(listOf(spanish), "Es rica."), hear(2, "$spanish Es rica."))
        assertEquals("compared with the new sentence only", Heard(emptyList(), "Es rica y sana."), hear(1, "Es rica y sana."))
    }

    @Test
    fun aSentenceTooLongToHearAgainStaysOneSentence() {
        hear(6, "Japanese cuisine features an array of.")
        sentence.forgetSound()
        assertEquals("the new piece alone", 20, sentence.with(FloatArray(20), samplesSkipped = 0).size)
        assertEquals(
            Heard(emptyList(), "Japanese cuisine features an array of simply seasoned dishes."),
            hear(2, "simply seasoned dishes.")
        )
        assertEquals(
            Heard(listOf("Japanese cuisine features an array of simply seasoned dishes."), "Sugar is one of them."),
            hear(2, "simply seasoned dishes. Sugar is one of them.")
        )
    }

    @Test
    fun aSentenceThatEndedWhereItsSoundWasDroppedIsClosed() {
        hear(6, "この企業は有名で、質の良い報告を発行しています。")
        sentence.forgetSound()
        assertEquals(Heard(listOf("この企業は有名で、質の良い報告を発行しています。"), "無料でないこともあります。"), hear(2, "無料でないこともあります。"))
    }

    @Test
    fun onlySilenceThatWasLeftOutIsPutBack() {
        assertEquals("nothing before it", 20, sentence.with(FloatArray(20), samplesSkipped = 50).size)
        hear(2, "Hello")
        assertEquals("a long pause is shortened", 20 + 3 + 10, sentence.with(FloatArray(10), samplesSkipped = 50).size)
        assertEquals("the speaker went on", 20 + 10, sentence.with(FloatArray(10), samplesSkipped = 0).size)
    }

    @Test
    fun missingFullStopsAreFoundAtPauses() {
        val pause = SentenceAudio.lettersIn("They typically have accurate data that is trustworthy")
        assertEquals(
            "They typically have accurate data that is trustworthy. What other websites would be good?",
            SentenceEndings.withMissingStops("They typically have accurate data that is trustworthy What other websites would be good?", listOf(pause))
        )
        assertEquals("確認しないといけません。ブログとかはだめですか？", SentenceEndings.withMissingStops("確認しないといけませんブログとかはだめですか？", listOf(11)))
        assertEquals("two pauses, one end", "してみます。ブログ", SentenceEndings.withMissingStops("してみますブログ", listOf(4, 5, 6)))
        assertEquals("no pause there", "It is trustworthy What", SentenceEndings.withMissingStops("It is trustworthy What", emptyList()))
    }

    @Test
    fun aSentenceThatGoesOnIsNotCut() {
        for ((before, after) in listOf(
            "The major religion in Moldova is Orthodox" to "Christian",
            "Hi, this is" to "Bruce",
            "That is what" to "I think",
            "Das ist ein" to "Haus",
            "regiones similares del" to "Mediterráneo",
            "the predominant flavorings, the" to "Japanese favor",
            "The camping areas are" to "for families",
            "お元気でした" to "か？",
            "行きたいです" to "が、時間がありません",
            "島々があり" to "その最大は"
        )) assertFalse("$before | $after", SentenceEndings.isBetween(before, after))
    }

    @Test
    fun aNewSentenceOrLanguageIsFound() {
        for ((before, after) in listOf(
            "we were looking for" to "Can you be more specific",
            "それも含みます" to "まず、出所が",
            "무엇을 도와드릴까요" to "저는 괜찮아요",
            "알겠습니다" to "감사합니다",
            "안녕하세요 여러분" to "Hello everyone"
        )) assertTrue("$before | $after", SentenceEndings.isBetween(before, after))
    }
}
