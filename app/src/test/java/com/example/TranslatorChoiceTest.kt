package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.translate.FirefoxCatalog
import com.example.translate.FirefoxPacks
import com.example.translate.LanguagePacks
import com.example.translate.MissingPacks
import com.example.translate.Translator
import com.example.translate.Translator.FIREFOX
import com.example.translate.Translator.GOOGLE
import com.example.translate.Translator.VOXNEXUS
import com.example.translate.TranslatorChoice
import com.example.translate.VoxNexusModel
import com.example.translate.allTranslatableLanguages
import com.example.translate.translatableCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile

/** Which of the three translators does which languages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TranslatorChoiceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("choice_test", Context.MODE_PRIVATE)
    private val catalog = FirefoxCatalog(FirefoxCatalog.read(context))
    private var hasVoxNexus = false

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        File(context.noBackupFilesDir, "firefox").deleteRecursively()
    }

    private fun choice(catalog: FirefoxCatalog = this.catalog): TranslatorChoice {
        val scope = CoroutineScope(Dispatchers.Default)
        return TranslatorChoice(prefs, LanguagePacks(context, scope) {}, FirefoxPacks(context, scope, catalog) {}) { hasVoxNexus }
    }

    /** Files of the right size, as after a download. */
    private fun installFirefox(language: String) = catalog.modelsOf(language).forEach { model ->
        val folder = File(context.noBackupFilesDir, "firefox/${model.id}").apply { mkdirs() }
        for (file in model.files) RandomAccessFile(File(folder, file.name), "rw").use { it.setLength(file.bytes) }
    }

    @Test
    fun eachLanguageNamesItsTranslators() {
        val choice = choice()
        assertEquals(listOf(VOXNEXUS, FIREFOX, GOOGLE), choice.inOrder("de", "en"))
        assertEquals(listOf(FIREFOX, GOOGLE), choice.inOrder("sv", "en"))
        assertEquals(listOf(FIREFOX), choice.inOrder("ml", "en"))
        assertEquals(listOf(VOXNEXUS), choice.inOrder("en", "km"))
        assertEquals(listOf(GOOGLE), choice.inOrder("sw", "en"))
        assertEquals("while the spoken language isn't known", listOf(VOXNEXUS, FIREFOX, GOOGLE), choice.inOrder(null, "en"))
        assertEquals(emptyList<Translator>(), choice.inOrder("en", "en"))
        assertEquals("Uyghur isn't in VoxNexus", emptyList<Translator>(), choice.inOrder("ug", "km"))
    }

    @Test
    fun everyOfferedLanguageHasATranslator() {
        val choice = choice()
        for (language in allTranslatableLanguages()) assertTrue(language.displayName, choice.inOrder(null, language.code).isNotEmpty())
        assertTrue(allTranslatableLanguages().map { it.code }.containsAll(VoxNexusModel.languageCodes + catalog.languages))
        val withoutFirefox = choice(FirefoxCatalog(emptyList()))
        assertEquals("a 32-bit phone", emptyList<Translator>(), withoutFirefox.inOrder(null, "ml"))
    }

    @Test
    fun thePreferredOneComesFirstAndIsRemembered() {
        choice().prefer(GOOGLE)
        val choice = choice()
        assertEquals(GOOGLE, choice.preferred.value)
        assertEquals("VoxNexus isn't loaded next to it", listOf(GOOGLE, FIREFOX, VOXNEXUS), choice.inOrder("de", "en"))
        assertEquals("others help where it lacks the language", listOf(FIREFOX), choice.inOrder("ml", "en"))
        choice.prefer(null)
        assertNull(choice().preferred.value)
        assertEquals(VOXNEXUS, choice.inOrder("de", "en").first())
    }

    @Test
    fun aFirefoxPackIsEnoughWithoutGoogles() {
        installFirefox("sv")
        val choice = choice()
        assertTrue(choice.isReady(FIREFOX, "sv", "en"))
        assertTrue(choice.isReady(FIREFOX, "en", "sv"))
        assertFalse(choice.isReady(FIREFOX, "sv", "fi"))
        assertNull(choice.missing("sv", "en"))
        assertTrue(choice.hasPackFor("sv", "en"))
        assertFalse(choice.hasPackFor("fi", "en"))
        assertEquals(MissingPacks(FIREFOX, setOf("ml")), choice.missing("ml", "sv"))
    }

    @Test
    fun aCrashedFirefoxEngineCoversNothing() {
        installFirefox("sv")
        val scope = CoroutineScope(Dispatchers.Default)
        val packs = FirefoxPacks(context, scope, catalog, isEngineAllowed = { false }) {}
        val choice = TranslatorChoice(prefs, LanguagePacks(context, scope) {}, packs) { false }
        assertEquals("Google is offered instead", listOf(GOOGLE), choice.inOrder("sv", "en"))
        assertTrue("it can still be deleted", "sv" in packs.installed.value)
    }

    @Test
    fun aLanguageOnlyVoxNexusHasAsksForIt() {
        val choice = choice()
        assertEquals(MissingPacks(VOXNEXUS, setOf("km")), choice.missing("en", "km"))
        hasVoxNexus = true
        assertNull(choice.missing("en", "km"))
        assertTrue(choice.isReady(VOXNEXUS, "en", "km"))
        assertFalse(choice.isReady(VOXNEXUS, "sv", "km"))
    }

    @Test
    fun whatIsAskedForFollowsThePreference() {
        val choice = choice()
        choice.prefer(FIREFOX)
        assertEquals(MissingPacks(FIREFOX, setOf("sr", "ml")), choice.missing("sr", "ml"))
        assertEquals(MissingPacks(FIREFOX, setOf("ml")), choice.missing(null, "ml"))
        assertEquals(MissingPacks(FIREFOX, setOf("sv", "fi")), choice.missingFor(FIREFOX, "sv", "fi"))
        assertNull("nothing for English alone", choice.missing(null, "en"))
    }

    @Test
    fun languageTagsBecomeTheAppsCodes() {
        assertEquals("tl", translatableCode("fil"))
        assertEquals("zh", translatableCode("zh-CN"))
        assertEquals("ml", translatableCode("ml"))
        assertEquals("sr", translatableCode("sr-Latn"))
        assertNull(translatableCode("la"))
    }
}
