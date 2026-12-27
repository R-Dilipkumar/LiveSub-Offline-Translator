package com.example.translate

import android.icu.text.Transliterator

/** The speech models write Chinese in simplified characters. */
object ChineseWriting {
    private val converter by lazy { Transliterator.getInstance("Simplified-Traditional") }

    fun toTraditional(text: String): String = synchronized(this) { converter.transliterate(text) }
}
