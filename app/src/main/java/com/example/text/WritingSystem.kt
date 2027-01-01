package com.example.text

/**
 * The writing system (script) of recognized text, named after its Unicode script in lowercase
 * ("latin", "hangul", "thai", ...). Chinese characters and Japanese kana count as one, "cjk".
 *
 * Used to join recognized pieces with or without a space, to keep pieces in different scripts
 * out of one sentence, and to check the language a speech model says it heard.
 */
object WritingSystem {
    const val CJK = "cjk"
    const val LATIN = "latin"

    fun ofChar(c: Char): String? = when (val script = Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA -> CJK
        Character.UnicodeScript.COMMON,
        Character.UnicodeScript.INHERITED,
        Character.UnicodeScript.UNKNOWN -> null
        else -> script.name.lowercase()
    }

    /** The script [code] (a translator language code) is written in. */
    fun ofLanguage(code: String): String = when (code) {
        "ja", "zh", "zh-Hant" -> CJK
        "ko" -> "hangul"
        "ru", "uk", "bg", "be", "mk", "sr" -> "cyrillic"
        "ar", "fa", "ur", "ug" -> "arabic"
        "hi", "mr", "ne" -> "devanagari"
        "bn" -> "bengali"
        "gu" -> "gujarati"
        "ta" -> "tamil"
        "te" -> "telugu"
        "kn" -> "kannada"
        "th" -> "thai"
        "el" -> "greek"
        "he" -> "hebrew"
        "ka" -> "georgian"
        "ml" -> "malayalam"
        "km" -> "khmer"
        "my" -> "myanmar"
        else -> LATIN
    }

    /** The script most of the letters in [text] are in, or null without letters. */
    fun majorityOf(text: String): String? =
        text.filter { it.isLetter() }
            .groupingBy { ofChar(it) }
            .eachCount()
            .filterKeys { it != null }
            .maxByOrNull { it.value }
            ?.key

    /**
     * The script a piece of speech is written in: the most used one other than Latin when it
     * has at least two such letters (Korean or Japanese speech is often written with English
     * words in it, "iPhone です"), otherwise Latin. Null when [text] has no letters.
     */
    fun mainOf(text: String): String? {
        val counts = text.filter { it.isLetter() }
            .groupingBy { ofChar(it) }
            .eachCount()
            .filterKeys { it != null }
        val nonLatin = counts.filterKeys { it != LATIN }
        if (nonLatin.values.sum() >= 2) return nonLatin.maxByOrNull { it.value }?.key
        return if (counts.isEmpty()) null else counts.maxByOrNull { it.value }?.key
    }

    /**
     * A vowel sign, tone mark or other combining mark. Hindi, Bengali, Tamil, Thai and similar
     * words often end in one; [Char.isLetterOrDigit] is false for them, so they need asking for.
     */
    fun isCombiningMark(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }

    /** A character that belongs to a word: a letter, a digit, or a mark written on one. */
    fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || isCombiningMark(c)

    /**
     * [text] without a start that can't be [language], which has its own script: "Àn học sinh này
     * ภาษาอิตาลี" during Thai speech. Models for many languages need a moment to tell which one
     * they hear. Plain English letters stay: names and English words are common in any language.
     */
    fun withoutForeignStart(text: String, language: String): String {
        val script = ofLanguage(language)
        if (script == LATIN) return text
        val start = text.indexOfFirst { it.isLetter() && ofChar(it) == script }.let { if (it < 0) text.length else it }
        val isForeign = text.substring(0, start).any { c ->
            c.isLetter() && when (ofChar(c)) {
                null, script -> false
                LATIN -> c.code > 0x7F
                else -> true
            }
        }
        return if (isForeign) text.substring(start) else text
    }

    /**
     * Whether [text] is read from right to left. Most of its letters decide, not the first one: an
     * Arabic sentence can begin with "iPhone", an English one with an Arabic name.
     */
    fun isRightToLeft(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        return letters.count { Character.getDirectionality(it) in RIGHT_TO_LEFT } * 2 > letters.length
    }

    private val RIGHT_TO_LEFT = setOf(Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC)

    /** Number of letters in [text] (for weighing pieces against each other). */
    fun letterCount(text: String): Int = text.count { it.isLetter() }

    fun hasKana(text: String): Boolean = text.any {
        val script = Character.UnicodeScript.of(it.code)
        script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA
    }

    /**
     * The language [text] must be in, judged from its letters alone: kana is Japanese, Hangul is
     * Korean, Thai script is Thai, and so on. Null when the script is shared by several
     * languages (Latin, Cyrillic, Arabic, Devanagari, or Chinese characters without kana).
     */
    fun languageOfScript(text: String): String? {
        if (hasKana(text)) return "ja"
        return when (mainOf(text)) {
            "hangul" -> "ko"
            "thai" -> "th"
            "tamil" -> "ta"
            "telugu" -> "te"
            "kannada" -> "kn"
            "gujarati" -> "gu"
            "bengali" -> "bn"
            "greek" -> "el"
            "hebrew" -> "he"
            "georgian" -> "ka"
            "malayalam" -> "ml"
            "khmer" -> "km"
            "myanmar" -> "my"
            else -> null
        }
    }

    /**
     * The language to translate [text] from, given the language a speech model [heard]:
     * - the text's own language when only one language is written that way (on short, noisy
     *   pieces Whisper can label Korean speech "en" while still writing Hangul);
     * - [heard] when the text is in [heard]'s script (or has no letters);
     * - null when the text is in another, shared script (Latin text labelled Korean): only a
     *   text language detector can tell then.
     */
    fun checkHeardLanguage(heard: String, text: String): String? {
        languageOfScript(text)?.let { return it }
        val main = mainOf(text) ?: return heard
        return if (main == ofLanguage(heard)) heard else null
    }

    /**
     * True for characters written without spaces around them: Chinese characters, kana and
     * their marks (ー, 々), Bopomofo, and the full-width forms used in Chinese and Japanese text.
     * Korean writes spaces between words, and Thai between phrases, so they are not included.
     */
    fun isUnspaced(c: Char): Boolean {
        val code = c.code
        if (code in 0x3000..0x303F || code == 0x30FC || code in 0xFF00..0xFFEF) return true
        return when (Character.UnicodeScript.of(code)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.BOPOMOFO -> true
            else -> false
        }
    }
}
