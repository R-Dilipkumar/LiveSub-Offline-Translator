package com.example

import com.example.asr.ModelCatalog
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.asr.AsrModelConfig
import com.example.asr.RecognitionMode
import com.example.asr.betterModelFor
import com.example.translate.MissingPacks
import com.example.translate.SupportedLanguage
import com.example.translate.Translator
import com.example.translate.allTranslatableLanguages
import com.example.ui.SetupStep
import com.example.ui.bestModelFor
import com.example.ui.languagePairLabel
import com.example.ui.nextSetupStep
import com.example.ui.speakableCodes
import com.example.ui.suggestModelFor
import com.example.ui.understands
import com.example.ui.voskLanguageOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app never offers a spoken language, or lets a capture start, that can't work. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LanguageSupportTest {

    private lateinit var models: List<AsrModelConfig>
    private val languages = allTranslatableLanguages().associateBy { it.code }
    private val auto = SupportedLanguage("auto", "Auto-Detect", isAutoDetect = true)

    @Before
    fun setUp() {
        models = ModelCatalog.models
    }

    private fun model(id: String) = models.first { it.id == id }
    private fun language(code: String) = languages.getValue(code)

    @Test
    fun onlyLanguagesAModelCanHearAreOffered() {
        val spoken = speakableCodes(models)
        // No model got these right in the tests (Irish 43% and Urdu 35% of letters wrong at best),
        // nor Bosnian (25%) and Khmer (34%); Haitian Creole, Basque and Uyghur couldn't be tested.
        // Traditional Chinese is a way of writing, not of speaking
        assertEquals(setOf("ga", "ur", "ht", "bs", "km", "eu", "ug", "zh-Hant"), languages.keys - spoken)
        // Every code a model lists is one the translator knows, or the picker could never show it
        assertEquals(emptySet<String>(), models.flatMap { it.spokenCodes }.toSet() - languages.keys)
        models.forEach { assertTrue(it.id, it.spokenCodes.isNotEmpty() && it.spokenCodes.toSet().size == it.spokenCodes.size) }
    }

    @Test
    fun everyOfferedLanguageHasAModelToSuggest() {
        for (code in speakableCodes(models)) {
            for (mode in RecognitionMode.entries) {
                val suggested = suggestModelFor(code, models, emptySet(), mode)
                assertTrue("$code in $mode", suggested != null && suggested.understands(code) && !suggested.isRetired)
            }
        }
        // Whisper Base gets nearly every word of these wrong; it must never be the suggestion
        for (code in listOf("hi", "bn", "te", "gu", "kn", "mr", "ka")) {
            assertFalse(code, model("whisper_base").understands(code))
        }
        assertEquals("omnilingual", suggestModelFor("hi", models, emptySet(), RecognitionMode.SPEED)?.id)
        assertEquals("sensevoice", suggestModelFor("ko", models, emptySet(), RecognitionMode.SPEED)?.id)
    }

    @Test
    fun anImportedVoskModelTellsItsLanguage() {
        for ((name, code) in listOf(
            "vosk-model-small-nl-0.22" to "nl", "vosk-model-small-en-us-0.15" to "en", "vosk-model-cn-0.22" to "zh",
            "vosk-model-small-uk-v3-nano" to "uk", "vosk-model-small-vn-0.4" to "vi", "vosk-model-fa-0.5" to "fa"
        )) assertEquals(name, code, voskLanguageOf(name)?.code)
        // Kazakh can't be translated; the other names say nothing
        for (name in listOf("vosk-model-small-kz-0.15", "my-model", "vosk-model-spk-0.4")) assertNull(name, voskLanguageOf(name))
    }

    @Test
    fun anInstalledModelIsSuggestedBeforeADownload() {
        assertEquals("whisper_base", suggestModelFor("tr", models, setOf("whisper_base"), RecognitionMode.SPEED)?.id)
    }

    @Test
    fun aClearlyBetterModelIsSuggestedForTheChosenLanguage() {
        fun better(code: String, current: String, installed: Set<String> = emptySet()) = betterModelFor(code, model(current), models, installed)?.id

        assertEquals("parakeet_v3", better("de", "omnilingual"))
        assertNull(better("de", "parakeet_v3"))
        assertEquals("sensevoice", better("ko", "omnilingual"))
        // Bulgarian: 5.8% and 6.8% is a tie
        assertNull(better("bg", "omnilingual"))
        // Only one model hears Tamil
        assertNull(better("ta", "omnilingual"))
        // Kroko hears German better than most, but it is the other latency
        assertNull(better("de", "kroko_de"))
        assertEquals("xasr_zh_en", better("zh", "zipformer_multilingual_universal"))
        // One that is already there comes before a better one that must be downloaded
        assertEquals("parakeet_v3", better("de", "whisper_base"))
        assertEquals("omnilingual", better("de", "whisper_base", setOf("omnilingual")))
    }

    @Test
    fun aDownloadIsNeverFollowedByABetterSuggestion() {
        for (code in speakableCodes(models)) for (mode in RecognitionMode.entries) {
            val first = suggestModelFor(code, models, emptySet(), mode)!!
            assertNull("$code: ${first.id}", betterModelFor(code, first, models, setOf(first.id)))
        }
        assertEquals("omnilingual", suggestModelFor("lv", models, emptySet(), RecognitionMode.ACCURACY)?.id)
    }

    @Test
    fun everyLanguageHasABestModel() {
        for (code in speakableCodes(models)) {
            val best = RecognitionMode.entries.mapNotNull { mode -> bestModelFor(code, null, models, mode)?.also { assertEquals(mode, it.mode) } }
            assertTrue(code, best.isNotEmpty())
            best.forEach { assertTrue("$code: ${it.id}", it.understands(code) && !it.isRetired && betterModelFor(code, it, models, emptySet()) == null) }
        }
        fun best(code: String, inUse: String? = null) = bestModelFor(code, inUse?.let(::model), models, RecognitionMode.ACCURACY)?.id
        assertEquals("parakeet_v3", best("de"))
        assertEquals("omnilingual", best("ta"))
        assertEquals("sensevoice", best("ko", inUse = "omnilingual"))
        // As good as Moonshine for Ukrainian, so nobody is sent to another download
        assertEquals("parakeet_v3", best("uk", inUse = "parakeet_v3"))
        assertNull(bestModelFor("ta", null, models, RecognitionMode.SPEED))
    }

    @Test
    fun noSuggestionLeadsInACircle() {
        for (code in speakableCodes(models)) for (start in models.filter { it.understands(code) }) {
            var current = start
            val seen = mutableSetOf(start.id)
            while (true) {
                val next = betterModelFor(code, current, models, emptySet()) ?: break
                assertTrue("$code: ${next.id}", next.mode == start.mode && next.understands(code) && !next.isRetired && seen.add(next.id))
                current = next
            }
        }
    }

    @Test
    fun parakeetDoesNotClaimLanguagesOutsideEurope() {
        assertTrue(model("parakeet_v3").understands("sv"))
        assertEquals(24, model("parakeet_v3").spokenCodes.size)
        assertFalse(model("parakeet_v3").understands("ja"))
    }

    @Test
    fun startIsOnlyOfferedWhenItCanWork() {
        fun step(source: SupportedLanguage, modelId: String, installed: Set<String>, ownModel: String? = null, missing: MissingPacks? = null) =
            nextSetupStep(source, model(modelId), models, installed, ownModel, missing)

        // Nothing installed yet
        assertEquals(SetupStep.GetModel(model("sensevoice"), isRightChoice = false), step(auto, "sensevoice", emptySet()))
        assertEquals(SetupStep.GetModel(model("sensevoice"), isRightChoice = true), step(language("ja"), "sensevoice", emptySet()))
        // The model is there but can't hear the language; the fix is one tap away
        val change = step(language("ta"), "sensevoice", setOf("sensevoice")) as SetupStep.ChangeModel
        assertEquals("omnilingual", change.fix.id)
        assertFalse(change.isInstalled)
        assertTrue((step(language("ta"), "sensevoice", setOf("sensevoice", "omnilingual")) as SetupStep.ChangeModel).isInstalled)
        // Then the packs
        val tamil = MissingPacks(Translator.GOOGLE, setOf("ta"))
        assertEquals(SetupStep.GetPacks(tamil), step(language("ta"), "omnilingual", setOf("omnilingual"), missing = tamil))
        assertNull(step(language("ta"), "omnilingual", setOf("omnilingual")))
        assertNull(step(auto, "sensevoice", setOf("sensevoice")))
        // An imported model may be for any language, unless its name says which
        assertNull(step(language("ur"), "sensevoice", emptySet(), ownModel = "my-model"))
        assertNull(step(language("nl"), "sensevoice", emptySet(), ownModel = "vosk-model-small-nl-0.22"))
        val leaveOwn = step(language("ja"), "sensevoice", setOf("sensevoice"), ownModel = "vosk-model-small-nl-0.22") as SetupStep.ChangeModel
        assertEquals("sensevoice", leaveOwn.fix.id)
        assertTrue(leaveOwn.isInstalled)
    }

    @Test
    fun savedLinesShowLanguageNames() {
        assertEquals("Japanese → English", languagePairLabel("auto (ja)", "en"))
        assertEquals("Hindi → Tamil", languagePairLabel("hi", "ta"))
        assertEquals("English", languagePairLabel("auto (en)", "en"))
    }
}
