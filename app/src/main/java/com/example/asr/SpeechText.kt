package com.example.asr

import com.example.text.WritingSystem

/** Small repairs to the text that speech models write. */
object SpeechText {
    // Marks a word can directly follow, with the space before them
    private val OPENING_MARKS = setOf('(', '[', '{', '"', '“', '‘', '«', '¿', '¡')

    private val CUT_PIECE_ENDINGS = charArrayOf('.', '!', '?', '。', '．', '！', '？', '…', '।', '॥', '۔', '؟', ';', '։', '။')
    private val SPACE_AFTER_MARKS = setOf(',', ';', ':', '.', '!', '?', ')', ']', '}', '”', '’', '»', '…', '%', '،', '؛', '۔', '؟', '।', '॥')

    /** Text of a piece cut mid-speech, without the sentence-ending mark the model added. */
    fun trimCutPieceEnding(text: String): String = text.trimEnd().trimEnd(*CUT_PIECE_ENDINGS).trimEnd()

    /**
     * Joins two pieces of recognized text: no space next to Chinese characters or kana, a
     * space otherwise. Korean writes spaces between words, and Thai writes one between
     * phrases (pieces are cut at pauses), so both get a space. Words in Hindi, Bengali, Tamil
     * and similar often end in a vowel sign, which is not a letter by itself.
     */
    fun joinFragments(first: String, second: String): String {
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        val a = first.last()
        val b = second.first()
        val needsSpace = (WritingSystem.isWordChar(a) || a in SPACE_AFTER_MARKS) &&
            (b.isLetterOrDigit() || b in OPENING_MARKS) &&
            !WritingSystem.isUnspaced(a) && !WritingSystem.isUnspaced(b)
        return if (needsSpace) "$first $second" else first + second
    }

    private val STANDALONE_I = Regex("\\bi\\b")

    /** Text of a model that writes only capitals, in small letters ("I" stays). */
    fun lowerCaseShouting(text: String): String =
        if (text.any { it.isLowerCase() }) text else text.lowercase(java.util.Locale.ROOT).replace(STANDALONE_I, "I")

    private val CJK = Regex("[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}ー]")
    // Also around the full-width marks (、。「」！？) of Chinese and Japanese text
    private const val CJK_CHARS = "[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}ー\\u3000-\\u303F\\uFF00-\\uFFEF]"
    private val SPACE_BETWEEN_CJK = Regex("(?<=$CJK_CHARS)\\s+(?=$CJK_CHARS)")
    private val SPACE_BEFORE_COMMA = Regex("\\s+(?=[,.](?:\\s|$))")
    // A full stop or comma inside a word: before ます/ました/ません (which never start a
    // sentence), or inside ございます ("ありがとうござ。います")
    private val BREAK_BEFORE_MASU = Regex("[。、]\\s*(?=ま(?:す|した|せん))")
    private val BREAK_INSIDE_GOZAIMASU = Regex("(?<=ござ)[。、]\\s*(?=い)")

    // Whisper writes sounds as text: "[Music]", "(dramatic music", "*laughs*", "*c"
    private val SOUND_LABEL = Regex("""\[[^\]]*\]?|\([^)]*\)?|\*[^*]*\*?|♪+""")
    private val EXTRA_SPACES = Regex("""\s{2,}""")

    /** Whisper's sound labels removed, leaving only what was said. */
    fun removeSoundLabels(text: String): String =
        text.replace(SOUND_LABEL, " ").replace(EXTRA_SPACES, " ").trim()

    // Some Moonshine models leave their word-start marks in the text
    val WORD_MARKS = Regex("[▁\\s]+")

    /**
     * Removes the spaces some models (X-ASR, Moonshine) write between all Chinese or Japanese
     * characters, and before a comma or full stop.
     */
    fun tidySpaces(text: String): String {
        if (' ' !in text) return text
        val tidy = text.replace(SPACE_BEFORE_COMMA, "")
        return if (CJK.containsMatchIn(tidy)) tidy.replace(SPACE_BETWEEN_CJK, "") else tidy
    }

    // "爆発しま？した。" is one word; "そのまま。したがって" is two sentences
    private val BREAK_INSIDE_MASU = Regex("(?<=[^まさ]ま)[。？ ]+(?=した(?![がいら])|せん|しょう)")

    /** Removes stray spaces and full stops that SenseVoice sometimes puts inside Japanese words. */
    fun tidyJapanese(text: String): String {
        if (!CJK.containsMatchIn(text)) return text
        return tidySpaces(text)
            .replace(BREAK_BEFORE_MASU, "")
            .replace(BREAK_INSIDE_GOZAIMASU, "")
            .replace(BREAK_INSIDE_MASU, "")
    }

    /** "<|ja|>", "ja" or "yue" -> a two-letter translator code ("ja", "zh"), or null. */
    fun normalizeLanguageTag(tag: String?): String? {
        val code = tag.orEmpty().trim('<', '|', '>', ' ').lowercase()
        return when {
            code == "yue" -> "zh" // Cantonese is written in Chinese characters
            code.length == 2 && code.all { it in 'a'..'z' } -> code
            else -> null
        }
    }

    // Whisper often "hears" these during music or silence (it learned them from video subtitles)
    private val WHISPER_HALLUCINATIONS = listOf(
        "thank you for watching", "thanks for watching", "please subscribe", "subtitles by",
        "ご視聴ありがとうございました", "チャンネル登録", "字幕", "請不吝點贊", "订阅"
    )

    fun isWhisperHallucination(text: String): Boolean {
        val normalized = text.lowercase().trim()
        if (normalized.isEmpty()) return true
        // Only music notes, dots and brackets
        if (normalized.none { it.isLetterOrDigit() }) return true
        return WHISPER_HALLUCINATIONS.any { normalized.contains(it) } && normalized.length < 40
    }
}
