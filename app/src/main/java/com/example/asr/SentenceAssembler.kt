package com.example.asr

import com.example.text.WritingSystem

/**
 * Joins the recognizer's pieces into whole sentences before they are translated.
 *
 * The recognizer ends a piece at every short pause, so one spoken sentence often arrives as
 * two or three pieces ("I think that" / "we should go"). Translating each piece on its own
 * gives broken translations, worst for Japanese, where the verb comes last. Pieces are kept in
 * a buffer until the sentence looks complete:
 * - it ends with sentence punctuation (。？！.?!), or
 * - it ends with a typical Japanese sentence ending (です, ました, よね, ...), or
 * - the speaker stays quiet for [pauseMs] after a piece ([continuationPauseMs] if the piece
 *   clearly continues, e.g. ends in けど / て / "and" / "the"), or
 * - it gets long ([maxPieces] pieces or [maxLength] characters), so subtitles never wait too long.
 *
 * A piece in another writing system than the waiting ones (English after Korean) starts a new
 * sentence instead (see [breakBefore]): one sentence is translated from one language.
 * Each piece may carry the language the speech model heard; the sentence's language is the one
 * most of its letters were heard in, not just the last piece's (a short noisy last piece is
 * often misheard as another language).
 *
 * While a sentence is waiting, its text so far is still shown as a live draft.
 * The whole sentence keeps the utterance id of its first piece, so the display treats it as
 * one growing line. Not thread-safe: the engine calls it while holding its recognizer lock.
 */
class SentenceAssembler(
    // Waits after the recognizer's own end-of-piece (which already needs ~0.8 s of silence).
    // Kept short: longer waits merged separate lines, e.g. a misheard "ここで" with the next
    // "ありがとうございます" became "Thank you here".
    private val pauseMs: Long = 400L,
    private val continuationPauseMs: Long = 900L,
    // Set higher for a model that writes no punctuation: only a pause ends its sentences, and at
    // 4 pieces the last words were left behind as a line of their own
    @Volatile var maxPieces: Int = MAX_PIECES,
    // Weighted: a CJK character counts as 2, a vowel sign or other mark on a letter as 0
    private val maxLength: Int = 160
) {
    data class Sentence(val text: String, val utteranceId: Long, val isFinal: Boolean, val language: String? = null)

    private class Piece(val text: String, val language: String?)

    /** When false, every piece is passed on as a finished sentence (the old behaviour). */
    @Volatile var isEnabled: Boolean = true

    private val pieces = mutableListOf<Piece>()
    private var sentenceId = 0L
    private var lastPieceAtMs = 0L

    /** Text of the waiting pieces, or "" if none. */
    fun pendingText(): String = joinAll(pieces)

    /**
     * Call before [onPiece]. If [text] is in another writing system than the waiting pieces
     * (both with at least two letters), the waiting sentence ends here and is returned, so the
     * new piece starts its own sentence. Returns null otherwise.
     */
    fun breakBefore(text: String): Sentence? {
        if (pieces.isEmpty()) return null
        val waiting = joinAll(pieces)
        if (WritingSystem.letterCount(text) < 2 || WritingSystem.letterCount(waiting) < 2) return null
        val newScript = WritingSystem.mainOf(text) ?: return null
        val waitingScript = WritingSystem.mainOf(waiting) ?: return null
        return if (newScript != waitingScript) takeSentence() else null
    }

    /**
     * A finished piece from the recognizer, with the [language] the speech model heard (null if
     * it doesn't say). Returns the sentence so far, final if complete.
     */
    fun onPiece(text: String, utteranceId: Long, nowMs: Long, language: String? = null): Sentence {
        if (!isEnabled && pieces.isEmpty()) return Sentence(text, utteranceId, isFinal = true, language = language)
        if (pieces.isEmpty()) sentenceId = utteranceId
        pieces.add(Piece(text, language))
        lastPieceAtMs = nowMs
        val joined = joinAll(pieces)
        val complete = !isEnabled ||
            looksComplete(joined) ||
            pieces.size >= maxPieces ||
            weightedLength(joined) >= maxLength
        return if (complete) takeSentence() else Sentence(joined, sentenceId, isFinal = false, language = sentenceLanguage())
    }

    /** Replaces what is waiting with [text], the sentence so far. Only a pause ends it. */
    fun replaceWaiting(text: String, utteranceId: Long, nowMs: Long, language: String?): Sentence {
        pieces.clear()
        pieces.add(Piece(text, language))
        sentenceId = utteranceId
        lastPieceAtMs = nowMs
        return Sentence(text, utteranceId, isFinal = false, language = language)
    }

    /** Forgets the waiting sentence and returns its id, or null if none was waiting. */
    fun dropWaiting(): Long? = sentenceId.takeIf { pieces.isNotEmpty() }.also { pieces.clear() }

    /** The recognizer's live text for the piece in progress, shown after the waiting pieces. */
    fun onDraft(text: String, utteranceId: Long): Sentence {
        if (pieces.isEmpty()) return Sentence(text, utteranceId, isFinal = false)
        return Sentence(SpeechText.joinFragments(joinAll(pieces), text), sentenceId, isFinal = false, language = sentenceLanguage())
    }

    /**
     * Call regularly while audio flows. Ends the waiting sentence once the speaker has been
     * quiet long enough. [isSpeaking] is true while the recognizer has live text.
     */
    fun onTick(nowMs: Long, isSpeaking: Boolean): Sentence? {
        if (pieces.isEmpty() || isSpeaking) return null
        val wait = if (looksUnfinished(pieces.last().text)) continuationPauseMs else pauseMs
        return if (nowMs - lastPieceAtMs >= wait) takeSentence() else null
    }

    /** Ends the waiting sentence now (capture stopped). Returns null if nothing is waiting. */
    fun flush(): Sentence? = if (pieces.isEmpty()) null else takeSentence()

    fun clear() {
        pieces.clear()
    }

    private fun takeSentence(): Sentence {
        val sentence = Sentence(joinAll(pieces), sentenceId, isFinal = true, language = sentenceLanguage())
        pieces.clear()
        return sentence
    }

    // The language most of the waiting letters were heard in (pieces without one don't count)
    private fun sentenceLanguage(): String? =
        pieces.filter { it.language != null }
            .groupBy { it.language }
            .maxByOrNull { (_, heard) -> heard.sumOf { maxOf(1, WritingSystem.letterCount(it.text)) } }
            ?.key

    private fun joinAll(parts: List<Piece>): String =
        parts.fold("") { acc, part -> SpeechText.joinFragments(acc, part.text.trim()) }

    companion object {
        const val MAX_PIECES = 4
        const val MAX_PIECES_WITHOUT_PUNCTUATION = 8

        private val SENTENCE_PUNCTUATION = setOf('.', '!', '?', '。', '！', '？', '…', '।', '॥', '۔', '؟', ';', '։', '။')
        private val CLOSING_MARKS = charArrayOf('"', '\'', '」', '』', ')', '）')

        // Common ways a spoken Japanese sentence ends (polite and casual forms with their final
        // particles), which end a sentence at once. A lone final kana (だ, よ, ね, か, わ, ぞ, ぜ)
        // is left out: many mid-sentence words end in one (まだ, ただ, なんか, 誰か, 静か), so a
        // sentence ending in one waits for the pause instead.
        private val JAPANESE_ENDINGS = listOf(
            "です", "ます", "ました", "でした", "ません", "でしょう", "ましょう", "ください",
            "ですか", "ますか", "ませんか", "ましたか", "でしたか", "でしょうか", "ましょうか",
            "ですね", "ますね", "ですよ", "ますよ", "よね", "かな", "かしら",
            "だった", "だよ", "だね", "だな", "だぞ", "だぜ", "だわ", "のよ", "のね", "わよ", "わね"
        )

        // Endings that mean the sentence goes on: te-form, conjunctions and case particles
        private val JAPANESE_CONTINUATIONS = listOf(
            "て", "で", "けど", "けれど", "けれども", "から", "ので", "のに", "し", "ば", "たら",
            "ながら", "ても", "でも", "って", "が", "と", "に", "を", "は", "も", "へ", "や"
        )

        // English words a sentence rarely ends on
        private val ENGLISH_CONTINUATIONS = setOf(
            "and", "but", "or", "because", "if", "the", "a", "an",
            "to", "of", "for", "with", "from", "my", "your"
        )

        private val SPLIT_MARKS = setOf('.', '!', '?', '。', '！', '？', '．', '।', '॥', '۔', '؟', ';', '։', '။')
        private val STRAY_START_MARKS = setOf('.', ',', '。', '，', '、')
        private val CJK_SPLIT_MARKS = setOf('。', '！', '？', '．')
        // Words that end in a full stop without ending the sentence
        private val ABBREVIATIONS = setOf(
            "mr", "mrs", "ms", "dr", "st", "jr", "sr", "prof", "vs", "etc", "mt", "no", "fig", "approx", "e.g", "i.e"
        )

        /**
         * Splits [piece] after each sentence end (. ! ? 。 ！ ？), so every sentence can be its
         * own subtitle. The last part may be unfinished. Not split: "...", "Mr. Smith", "J. K.",
         * "3.5", "e.g. this", or a full stop followed by a lowercase word.
         */
        fun splitSentences(piece: String): List<String> {
            // ". Then he left": the mark belongs to nothing (Parakeet writes this after a breath)
            val text = piece.trimStart { it.isWhitespace() || it in STRAY_START_MARKS }
            val parts = mutableListOf<String>()
            var start = 0
            var i = 0
            while (i < text.length) {
                val mark = text[i]
                if (mark !in SPLIT_MARKS) {
                    i++
                    continue
                }
                // A run like "?!" goes together, with any closing quote or bracket after it
                var end = i + 1
                while (end < text.length && text[end] in SPLIT_MARKS) end++
                val isEllipsis = text.substring(i, end).count { it == '.' } >= 2
                while (end < text.length && text[end] in CLOSING_MARKS) end++
                val next = text.substring(end).firstOrNull { !it.isWhitespace() }
                val splits = when {
                    next == null -> false // nothing follows
                    isEllipsis -> false // "I am..." trails off into what follows
                    mark in CJK_SPLIT_MARKS -> true
                    !text[end].isWhitespace() -> false // "3.5", "U.S."
                    mark == '.' && endsWithAbbreviation(text.substring(start, i)) -> false
                    else -> !next.isLowerCase()
                }
                if (splits) {
                    parts += text.substring(start, end).trim()
                    start = end
                }
                i = end
            }
            text.substring(start).trim().takeIf { it.isNotEmpty() }?.let { parts += it }
            // A part with no words (a stray "!") stays with the part before it
            return parts.fold(mutableListOf()) { merged, part ->
                if (merged.isNotEmpty() && part.none { it.isLetterOrDigit() }) {
                    merged[merged.lastIndex] = merged.last() + part
                } else {
                    merged += part
                }
                merged
            }
        }

        private fun endsWithAbbreviation(textBeforeMark: String): Boolean {
            val word = textBeforeMark.trimEnd().substringAfterLast(' ').trimStart('(', '"', '\'').lowercase()
            return (word.length == 1 && word[0].isLetter()) || word in ABBREVIATIONS
        }

        fun looksComplete(text: String): Boolean {
            val core = text.trim().trimEnd(*CLOSING_MARKS)
            if (core.isEmpty()) return false
            if (core.last() in SENTENCE_PUNCTUATION) return true
            if (hasKana(core) && !looksUnfinished(core)) {
                return JAPANESE_ENDINGS.any { core.endsWith(it) }
            }
            return false
        }

        // Words that can't end a Japanese, Korean or Chinese sentence. Particles that can (って, から,
        // けど, 的) are left out.
        private val NEVER_LAST = listOf(
            "に", "を", "は", "が", "と", "へ", "として", "による", "において",
            "은", "는", "을", "를", "의", "에", "에서", "에게", "와", "과", "으로", "하고", "이고", "며", "면서", "지만", "야만",
            "称", "和", "把", "被", "与", "及", "让", "从", "但", "而", "或", "因为", "所以", "如果", "并且"
        )

        /**
         * True if [text] ends in a full stop after a word that can't end a sentence ("...後に。").
         * SenseVoice closes every piece it hears with a full stop, also in mid-sentence.
         */
        fun hasFalseFullStop(text: String): Boolean {
            val core = text.trim()
            if (core.isEmpty()) return false
            val words = core.dropLast(1)
            if (core.last() in "。？" && HALF_VERB.containsMatchIn(words)) return true
            if (core.last() !in "。.") return false
            return NEVER_LAST.any { words.endsWith(it) } || NOUN_OR_STEM_GOES_ON.containsMatchIn(words)
        }

        // の or し right after a kanji, katakana or digit joins it to what follows (1978年の, 補佐し).
        // After other kana it can end a casual sentence (行くの, 高いし).
        // Also a number after kana: "村を3。|分ほど".
        private val NOUN_OR_STEM_GOES_ON = Regex("[\\p{IsHan}\\p{IsKatakana}ー0-9０-９](?:の|し)$|\\p{IsHiragana} ?[0-9０-９]+$")

        // The first half of ました, でした, しまった, なかった ("爆発しま。|した。"), but not まま or さま
        private val HALF_VERB = Regex("(?:てしま|でしま|まし|でし|なかっ|[\\p{IsHiragana}&&[^まさ]]ま)$")

        fun looksUnfinished(text: String): Boolean {
            val core = text.trim().trimEnd(*CLOSING_MARKS)
            if (core.isEmpty()) return false
            val last = core.last()
            if (last == ',' || last == '、' || last == '，') return true
            if (hasKana(core)) return JAPANESE_CONTINUATIONS.any { core.endsWith(it) }
            val lastWord = core.substringAfterLast(' ').lowercase()
            return lastWord in ENGLISH_CONTINUATIONS
        }

        private fun hasKana(text: String): Boolean = WritingSystem.hasKana(text)

        private fun weightedLength(text: String): Int = text.sumOf { c -> if (WritingSystem.isCombiningMark(c)) 0 else if (c.code >= 0x2E80) 2 else 1 }
    }
}
