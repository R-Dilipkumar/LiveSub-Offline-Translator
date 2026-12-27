package com.example.text

/**
 * Breaks text into words that keep their trailing spaces, so joining them restores the text.
 * Space-separated languages split per word; Chinese, Japanese and Thai split per character,
 * with punctuation kept on the character before it.
 */
fun splitWords(text: String): List<String> {
    val words = mutableListOf<String>()
    val current = StringBuilder()
    for (c in text) {
        val startsNew = current.isNotEmpty() && !c.isWhitespace() && !WritingSystem.isCombiningMark(c) && (
            current.last().isWhitespace() ||
                isCjkLetter(c) ||
                (isCjkLetter(current.last()) && c.isLetterOrDigit())
            )
        if (startsNew) {
            words.add(current.toString())
            current.clear()
        }
        current.append(c)
    }
    if (current.isNotEmpty()) words.add(current.toString())
    return words
}

fun isCjkLetter(c: Char): Boolean {
    if (c == 'ー') return true
    return when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.THAI -> true
        else -> false
    }
}
