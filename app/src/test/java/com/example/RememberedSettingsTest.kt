package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppSettings
import com.example.data.SettingKeys
import com.example.data.SettingsRepository
import com.example.overlay.SubtitleAlignment
import com.example.translate.LocalTranslatorEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RememberedSettingsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun firstLaunchListensWithAutoDetectAndShowsEnglish() {
        val engine = LocalTranslatorEngine(context)
        assertEquals("auto", engine.sourceLanguage.value.code)
        assertEquals("en", engine.targetLanguage.value.code)
    }

    @Test
    fun chosenLanguagesAreKeptAfterRestart() {
        val first = LocalTranslatorEngine(context)
        first.setSourceLanguage(first.availableLanguages.first { it.code == "ar" })
        first.setTargetLanguage(first.targetAvailableLanguages.first { it.code == "ar" })

        val second = LocalTranslatorEngine(context)
        assertEquals("ar", second.sourceLanguage.value.code)
        assertEquals("ar", second.targetLanguage.value.code)
    }

    @Test
    fun swappedLanguagesAreKeptAfterRestart() {
        val first = LocalTranslatorEngine(context)
        first.setSourceLanguage(first.availableLanguages.first { it.code == "ja" })
        first.setTargetLanguage(first.targetAvailableLanguages.first { it.code == "zh" })
        first.swapLanguages()

        val second = LocalTranslatorEngine(context)
        assertEquals("zh", second.sourceLanguage.value.code)
        assertEquals("ja", second.targetLanguage.value.code)
    }

    @Test
    fun subtitlePositionStartsOnAutoAndIsSaved() = runBlocking {
        assertEquals(SubtitleAlignment.AUTO, SubtitleAlignment.fromCode(AppSettings().subtitleAlignment))
        val repo = SettingsRepository(context)
        repo.set(SettingKeys.SUBTITLE_ALIGNMENT, SubtitleAlignment.CENTER.code)
        assertEquals(SubtitleAlignment.CENTER, SubtitleAlignment.fromCode(repo.settingsFlow.first().subtitleAlignment))
        repo.set(SettingKeys.SUBTITLE_ALIGNMENT, SubtitleAlignment.RIGHT.code)
        assertEquals(SubtitleAlignment.RIGHT, SubtitleAlignment.fromCode(repo.settingsFlow.first().subtitleAlignment))
    }

    @Test
    fun unknownPositionCodeFallsBackToAuto() {
        assertEquals(SubtitleAlignment.AUTO, SubtitleAlignment.fromCode(42))
    }
}
