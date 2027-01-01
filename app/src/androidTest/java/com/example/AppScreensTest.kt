package com.example

import com.example.service.SharedEngines
import com.example.asr.ModelCatalog
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.example.asr.RecognitionMode
import com.example.data.AppDatabase
import com.example.data.SettingsRepository
import com.example.data.TranscriptEntity
import com.example.service.AudioCaptureService
import com.example.translate.Translator
import com.example.translate.allTranslatableLanguages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/** Uses the real app the way a person does, without downloads and without starting a capture. */
class AppScreensTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(EmulatorOnly()).around(compose)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val translator get() = SharedEngines.translator(context)
    private val models get() = SharedEngines.models(context)
    private val history get() = AppDatabase.getInstance(context).transcriptDao()
    private val settings get() = SettingsRepository(context)

    private fun language(code: String) = allTranslatableLanguages().first { it.code == code }

    @Before
    fun startFromAKnownState() = runBlocking {
        history.clearAll()
        settings.resetUserDefaults()
        translator.setSourceLanguage(translator.autoDetectLanguage)
        translator.setTargetLanguage(language("en"))
        translator.prefer(null)
        compose.waitForIdle()
    }

    private fun waitFor(what: String, condition: () -> Boolean) = compose.waitUntil(what, 5_000, condition)

    private fun textOf(tag: String): String =
        compose.onNodeWithTag(tag, useUnmergedTree = false).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ")

    private fun pick(buttonTag: String, search: String, code: String) {
        compose.onNodeWithTag(buttonTag).performClick()
        compose.onNodeWithTag("language_search").performTextInput(search)
        compose.onNodeWithTag("language_$code").performClick()
        compose.waitForIdle()
    }

    @Test
    fun onlyLanguagesThatCanBeHeardAreOfferedAsSpoken() {
        compose.onNodeWithTag("source_language_button").performClick()
        compose.onNodeWithTag("language_search").performTextInput("Urdu")
        compose.onNodeWithTag("language_ur").assertDoesNotExist()
        compose.onNodeWithText("No language called", substring = true).assertIsDisplayed()
        pressBack() // the keyboard
        pressBack()
        // As a subtitle language it works, but then the two can't be swapped
        pick("source_language_button", "Hindi", "hi")
        waitFor("Hindi is chosen") { textOf("source_language_button").contains("Hindi") }
        compose.onNodeWithTag("swap_languages_button").assertIsEnabled()
        pick("target_language_button", "Urdu", "ur")
        waitFor("Urdu is chosen") { textOf("target_language_button").contains("Urdu") }
        compose.onNodeWithTag("swap_languages_button").assertIsNotEnabled()
    }

    @Test
    fun eachLanguageSaysWhoHearsAndTranslatesIt() {
        compose.onNodeWithTag("source_language_button").performClick()
        compose.onNodeWithTag("language_search").performTextInput("German")
        val german = textOf("language_de")
        assertTrue(german, german.contains("Parakeet") && german.contains("Omnilingual") && german.contains("Translated by VoxNexus"))
        pressBack() // the keyboard
        pressBack()
        compose.onNodeWithTag("target_language_button").performClick()
        compose.onNodeWithTag("language_search").performTextInput("Swahili")
        assertTrue(textOf("language_sw").contains("Translated by Google"))
    }

    @Test
    fun swappingExchangesTheLanguages() {
        pick("source_language_button", "Japan", "ja")
        waitFor("Japanese is chosen") { textOf("source_language_button").contains("Japanese") }
        compose.onNodeWithTag("swap_languages_button").performClick()
        waitFor("the languages are swapped") { textOf("source_language_button").contains("English") }
        assertTrue(textOf("target_language_button").contains("Japanese"))
    }

    @Test
    fun theMainButtonOffersWhatIsMissing() {
        // Swahili is heard by one model only, which a fresh emulator doesn't have
        val isInstalled = "omnilingual" in models.readyModelIds.value
        pick("source_language_button", "Swahili", "sw")
        waitFor("the button offers the next step") { compose.onNodeWithTag("setup_button").isShown() }
        val button = textOf("setup_button")
        assertTrue(button, if (isInstalled) button.contains("Omnilingual") || button.contains("pack") else button.contains("Get Omnilingual"))
        compose.onNodeWithTag("setup_notice").assertIsDisplayed()
        compose.onNodeWithTag("start_capture_button").assertDoesNotExist()
    }

    @Test
    fun tabsAndBackWork() {
        compose.onNodeWithTag("tab_settings").performClick()
        compose.onNodeWithTag("settings_screen_container").assertIsDisplayed()
        compose.onNodeWithTag("open_developer_settings").performScrollTo().performClick()
        compose.onNodeWithTag("developer_settings_container").assertIsDisplayed()
        // The screen survives a rotation or a theme change
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("developer_settings_container").assertIsDisplayed()
        pressBack()
        compose.onNodeWithTag("settings_screen_container").assertIsDisplayed()
        pressBack()
        compose.onNodeWithTag("source_language_button").assertIsDisplayed()
    }

    @Test
    fun theMicrophoneCanBeChosen() {
        compose.onNodeWithTag("chip_microphone").performClick().assertIsSelected()
        compose.onNodeWithText("Hears people talking around you.").assertExists()
        compose.onNodeWithTag("chip_internal_audio").performClick().assertIsSelected()
    }

    @Test
    fun settingsAreSavedAndResetAsksFirst() {
        fun saved() = runBlocking { settings.settingsFlow.first() }
        compose.onNodeWithTag("tab_settings").performClick()
        compose.onNodeWithTag("chip_subtitle_style_0").performScrollTo().performClick()
        waitFor("Movie is saved") { saved().subtitleStyle == 0 }
        compose.onNodeWithTag("toggle_show_original").performScrollTo().performClick()
        compose.onNodeWithTag("chip_pace_FAST").performScrollTo().performClick()
        compose.onNodeWithText("words can change until the sentence is finished", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("chip_pace_SMOOTH").performScrollTo().performClick()
        compose.onNodeWithText("hardly ever change", substring = true).performScrollTo().assertIsDisplayed()
        waitFor("the switch is saved") { !saved().showOriginalSpeech }

        compose.onNodeWithTag("reset_settings_button").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(0, saved().subtitleStyle)
        compose.onNodeWithTag("reset_settings_button").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_reset_settings_button").performClick()
        waitFor("the defaults are back") { saved().subtitleStyle == 1 && saved().showOriginalSpeech }
    }

    @Test
    fun aBetterModelIsOfferedForTheChosenLanguage() {
        val before = models.choice.selectedModel.value
        try {
            models.choice.selectModel(ModelCatalog.models.first { it.id == "omnilingual" })
            pick("source_language_button", "German", "de")
            waitFor("Parakeet is offered") { compose.onNodeWithTag("better_model_line").isShown() }
            compose.onNodeWithText("Parakeet v3 (European) hears German better.").assertIsDisplayed()
            compose.onNodeWithTag("better_model_button").assertIsEnabled()
            // Only Omnilingual hears Tamil
            pick("source_language_button", "Tamil", "ta")
            waitFor("nothing better is offered") { !compose.onNodeWithTag("better_model_line").isShown() }
        } finally {
            models.choice.selectModel(before)
        }
    }

    @Test
    fun theHeardLanguageCanBePickedAndHasABestModel() {
        repeat(3) { translator.translateText("Guten Morgen, wie geht es dir heute? Das Wetter ist wirklich schön.", isFinal = true, utteranceId = 9_000L + it) }
        waitFor("German is offered") { compose.onNodeWithTag("heard_language_line").isShown() }
        compose.onNodeWithText("Last heard: German.").assertIsDisplayed()
        compose.onNodeWithTag("tab_manage_models").performClick()
        val list = compose.onNodeWithTag("model_management_screen")
        list.performScrollToNode(hasTestTag("best_for_parakeet_v3"))
        compose.onNodeWithTag("tab_translate").performClick()
        compose.onNodeWithTag("heard_language_button").performClick()
        waitFor("German is chosen") { textOf("source_language_button").contains("German") }
        compose.onNodeWithTag("heard_language_line").assertDoesNotExist()
    }

    @Test
    fun onlyTranslatorsWithTheLanguagesAreShown() {
        pick("source_language_button", "Japan", "ja")
        waitFor("VoxNexus has Japanese") { compose.onNodeWithTag("translator_VOXNEXUS").isShown() }
        compose.onNodeWithTag("translator_BEST").assertIsSelected()
        // Only Google has Swahili
        pick("source_language_button", "Swahili", "sw")
        waitFor("VoxNexus doesn't have Swahili") { !compose.onNodeWithTag("translator_VOXNEXUS").isShown() }
        compose.onNodeWithTag("translator_GOOGLE").assertIsDisplayed()
        // Captions in the spoken language need no translator
        pick("source_language_button", "English", "en")
        waitFor("no translator is offered") { !compose.onNodeWithTag("translator_line").isShown() }
    }

    @Test
    fun theTranslatorChosenInModelsIsTheOneOnTheHomeScreen() {
        pick("source_language_button", "Japan", "ja")
        compose.onNodeWithTag("tab_manage_models").performClick()
        val list = compose.onNodeWithTag("model_management_screen")
        list.performScrollToNode(hasTestTag("translator_chooser"))
        compose.onNodeWithTag("choose_translator_GOOGLE").performClick()
        waitFor("Google is chosen") { translator.choice.preferred.value == Translator.GOOGLE }
        compose.onNodeWithTag("choose_translator_GOOGLE").assertIsSelected()
        compose.onNodeWithTag("tab_translate").performClick()
        compose.onNodeWithTag("translator_GOOGLE").assertIsSelected()
        fun left(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot
        assertTrue("VoxNexus stays in front of Google", left("translator_VOXNEXUS").x < left("translator_GOOGLE").x || left("translator_VOXNEXUS").y < left("translator_GOOGLE").y)
        compose.onNodeWithTag("translator_BEST").performClick()
        waitFor("the best one is used again") { translator.choice.preferred.value == null }
    }

    @Test
    fun modelsForTheChosenLanguageComeFirst() {
        pick("source_language_button", "Korean", "ko")
        compose.onNodeWithTag("tab_manage_models").performClick()
        val list = compose.onNodeWithTag("model_management_screen")
        list.performScrollToNode(hasTestTag("asr_card_sensevoice"))
        compose.onNodeWithTag("asr_card_gigaam_ru").assertDoesNotExist()
        list.performScrollToNode(hasTestTag("other_models_accuracy"))
        compose.onNodeWithTag("other_models_accuracy").performClick()
        list.performScrollToNode(hasTestTag("asr_card_gigaam_ru"))
        compose.onNodeWithTag("details_asr_gigaam_ru").performClick()
        compose.onNodeWithText("License: MIT", substring = true).assertExists()
        // Models that don't work well enough are not offered at all
        assertTrue(ModelCatalog.modelsFor(RecognitionMode.SPEED).any { it.id == "zipformer_ko" && it.isRetired })
        compose.onNodeWithTag("asr_card_zipformer_ko").assertDoesNotExist()
        // English comes with the translator and can't be deleted
        list.performScrollToNode(hasTestTag("lang_pack_en"))
        compose.onNodeWithText("Built in").assertExists()
        compose.onNodeWithTag("delete_lang_en").assertDoesNotExist()
        // Other packs are behind a button, with a search
        compose.onNodeWithTag("lang_pack_ur").assertDoesNotExist()
        list.performScrollToNode(hasTestTag("all_packs_button"))
        compose.onNodeWithTag("all_packs_button").performClick()
        list.performScrollToNode(hasTestTag("pack_search"))
        compose.onNodeWithTag("pack_search").performTextInput("Urd")
        waitFor("only Urdu is left") { compose.onNodeWithTag("lang_pack_ur").isShown() }
        compose.onNodeWithTag("lang_pack_en").assertDoesNotExist()
    }

    @Test
    fun withAutoDetectOneLanguageModelsAreBehindAButton() {
        compose.onNodeWithTag("tab_manage_models").performClick()
        val list = compose.onNodeWithTag("model_management_screen")
        list.performScrollToNode(hasTestTag("asr_card_omnilingual"))
        list.performScrollToNode(hasTestTag("other_models_accuracy"))
        compose.onNodeWithTag("asr_card_moonshine_ar").assertDoesNotExist()
        compose.onNodeWithTag("other_models_accuracy").performClick()
        list.performScrollToNode(hasTestTag("asr_card_moonshine_ar"))
    }

    @Test
    fun aHistoryLineCanBeDeletedAndBroughtBack() {
        compose.onNodeWithTag("history_button").performClick()
        compose.onNodeWithText("Nothing saved yet").assertIsDisplayed()
        val id = runBlocking {
            history.insert(TranscriptEntity(originalText = "bonjour", translatedText = "good morning", sourceLanguage = "fr", targetLanguage = "en"))
        }
        waitFor("the line shows") { compose.onNodeWithTag("history_item_$id").isShown() }
        compose.onNodeWithContentDescription("Delete").performClick()
        waitFor("the line is gone") { !compose.onNodeWithTag("history_item_$id").isShown() }
        compose.onNodeWithText("Undo").performClick()
        waitFor("the line is back") { compose.onNodeWithTag("history_item_$id").isShown() }
        compose.onNodeWithTag("clear_all_history_button").performClick()
        compose.onNodeWithText("Delete all history?").assertIsDisplayed()
        compose.onNode(hasText("Delete all") and !hasTestTag("clear_all_history_button")).performClick()
        waitFor("everything is gone") { compose.onNodeWithText("Nothing saved yet").isShown() }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.isShown() = runCatching { assertIsDisplayed() }.isSuccess
}
