package com.example

import com.example.i18n.UiLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class UiLanguageTest {
    @Test
    fun recognizesSupportedLanguageTagsWithOrWithoutRegion() {
        assertEquals(UiLanguage.ENGLISH, UiLanguage.fromTag("en"))
        assertEquals(UiLanguage.ENGLISH, UiLanguage.fromTag("en-GB"))
        assertEquals(UiLanguage.RUSSIAN, UiLanguage.fromTag("ru"))
        assertEquals(UiLanguage.RUSSIAN, UiLanguage.fromTag("ru-RU"))
    }

    @Test
    fun unknownOrAbsentLanguageFallsBackToSystem() {
        for (tag in listOf(null, "", "de", "auto", "und")) {
            assertEquals(UiLanguage.SYSTEM, UiLanguage.fromTag(tag))
        }
    }
}
