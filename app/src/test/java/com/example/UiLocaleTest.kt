package com.example

import android.app.LocaleManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.i18n.UiLanguage
import com.example.i18n.UiLocale
import com.example.i18n.uiText
import com.example.translate.LocalTranslatorEngine
import com.example.translate.languageDisplayName
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 34], qualifiers = "en")
class UiLocaleTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun restoreLocale() {
        UiLocale.set(context, UiLanguage.SYSTEM)
    }

    @Test
    fun russianSelectionPersistsAndCanBeReplacedWithEnglishOrSystem() {
        assertEquals(UiLanguage.SYSTEM, UiLocale.get(context))

        UiLocale.set(context, UiLanguage.RUSSIAN)
        val newContext = context.createConfigurationContext(context.resources.configuration)
        assertEquals(UiLanguage.RUSSIAN, UiLocale.get(newContext))
        assertEquals("Настройки", uiText(R.string.ui_settings))
        assertEquals("На устройстве свободно 256 МБ", uiText(R.string.ui_free_on_this_device, "256 МБ"))
        assertEquals("Живые субтитры", uiText(R.string.tile_label))

        UiLocale.set(context, UiLanguage.ENGLISH)
        assertEquals("Settings", uiText(R.string.ui_settings))
        UiLocale.set(context, UiLanguage.SYSTEM)
        assertEquals(UiLanguage.SYSTEM, UiLocale.get(context))
        assertEquals("Settings", uiText(R.string.ui_settings))
    }

    @Test
    fun appVersionKeepsItsBuildValueInBothLanguages() {
        val version = BuildConfig.VERSION_NAME
        UiLocale.set(context, UiLanguage.RUSSIAN)
        assertEquals("Версия: $version", uiText(R.string.ui_app_version, version))
        UiLocale.set(context, UiLanguage.ENGLISH)
        assertEquals("Version: $version", uiText(R.string.ui_app_version, version))
    }

    @Test
    fun interfaceLanguageDoesNotChangeSpeechAndSubtitleSelections() {
        val translator = LocalTranslatorEngine(context)
        try {
            val english = translator.availableLanguages.first { it.code == "en" }
            val russian = translator.targetAvailableLanguages.first { it.code == "ru" }
            translator.setSourceLanguage(english)
            translator.setTargetLanguage(russian)

            UiLocale.set(context, UiLanguage.RUSSIAN)

            assertEquals("en", translator.sourceLanguage.value.code)
            assertEquals("ru", translator.targetLanguage.value.code)
            assertEquals("English", languageDisplayName("en"))
            assertEquals("Английский", UiLocale.languageName("en", "English"))
        } finally {
            translator.release()
        }
    }

    @Test
    @Config(sdk = [34])
    fun androidAppLocaleMatchesChoice() {
        UiLocale.set(context, UiLanguage.RUSSIAN)
        val manager = requireNotNull(context.getSystemService(LocaleManager::class.java))
        assertEquals("ru", manager.applicationLocales.toLanguageTags())
        UiLocale.set(context, UiLanguage.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
    }
}
