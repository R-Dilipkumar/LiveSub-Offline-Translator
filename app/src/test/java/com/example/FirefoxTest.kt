package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.asr.LastExit
import com.example.asr.LoadCrashGuard
import com.example.asr.ModelManager
import com.example.asr.TrialResult
import com.example.translate.FirefoxFile
import com.example.translate.FirefoxModel
import com.example.translate.FirefoxModels
import com.example.translate.FirefoxPacks
import com.example.translate.FirefoxTranslator
import com.example.translate.LoadedTranslator
import com.example.translate.VoxNexusModel
import com.example.translate.allTranslatableLanguages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/** Firefox's models: only complete, known files get installed, and a broken engine never costs a line. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirefoxTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val contents = mapOf("model" to ByteArray(200_000) { it.toByte() }, "list" to ByteArray(500) { 7 }, "words" to ByteArray(900) { 9 })
    private val swedish = FirefoxModel("sv", "folder", 1, fileOf("model"), fileOf("list"), fileOf("words"))
    private var served: (String) -> ByteArray = { gzip(contents.getValue(it)) }
    private var isAllowed = true
    private var changes = 0

    @Before
    fun setUp() {
        File(context.noBackupFilesDir, "firefox").deleteRecursively()
        ShadowStatFs.registerStats(context.filesDir.path, 1_000_000, 1_000_000, 1_000_000)
    }

    @After
    fun tearDown() = ShadowStatFs.reset()

    private fun fileOf(name: String): FirefoxFile {
        val bytes = contents.getValue(name)
        return FirefoxFile(name, bytes.size.toLong(), MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
    }

    private fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun packs(): FirefoxPacks {
        val server = Interceptor { chain ->
            val name = chain.request().url.pathSegments.last().removeSuffix(".gz")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(served(name).toResponseBody("application/gzip".toMediaType())).build()
        }
        return FirefoxPacks(context, scope, listOf(swedish), lazyOf(OkHttpClient.Builder().addInterceptor(server).build()), { isAllowed }) { changes++ }
    }

    private fun FirefoxPacks.downloadAndWait() = runBlocking {
        download("sv")
        withTimeout(10_000) { downloading.first { it.isEmpty() } }
    }

    private fun foldersLeft() = File(context.noBackupFilesDir, "firefox").list().orEmpty().toSet()

    @Test
    fun aCompleteDownloadIsReadyAndStaysReady() {
        val packs = packs()
        packs.downloadAndWait()
        assertEquals(emptyMap<String, String>(), packs.errors.value)
        assertEquals(setOf("sv"), packs.installed.value)
        assertTrue(contents.getValue("model").contentEquals(File(packs.directoryOf(swedish), "model").readBytes()))
        assertEquals(1, changes)
        assertEquals(setOf("sv"), packs().installed.value)
    }

    @Test
    fun aWrongFileIsNeverInstalled() {
        served = { name -> gzip(contents.getValue(name).copyOf().apply { if (name == "words") this[3] = 1 }) }
        assertNothingInstalled()
    }

    @Test
    fun aFileThatIsTooLongIsNeverInstalled() {
        served = { name -> gzip(contents.getValue(name) + ByteArray(100_000)) }
        assertNothingInstalled()
    }

    @Test
    fun aDownloadCutHalfwayIsNeverInstalled() {
        served = { name -> gzip(contents.getValue(name)).let { it.copyOf(it.size / 2) } }
        assertNothingInstalled()
    }

    @Test
    fun withoutInternetNothingIsInstalled() {
        served = { throw UnknownHostException("offline") }
        assertNothingInstalled()
    }

    @Test
    fun withoutStorageNothingIsInstalled() {
        ShadowStatFs.registerStats(context.filesDir.path, 1_000_000, 10, 10)
        assertNothingInstalled()
    }

    private fun assertNothingInstalled() {
        val packs = packs()
        packs.downloadAndWait()
        assertTrue(packs.installed.value.isEmpty())
        assertNotNull("The reason must be shown", packs.errors.value["sv"])
        assertEquals(emptySet<String>(), foldersLeft())
        assertTrue(packs().installed.value.isEmpty())
    }

    @Test
    fun aFailedDownloadWorksTheNextTime() {
        served = { throw UnknownHostException("offline") }
        val packs = packs()
        packs.downloadAndWait()
        served = { gzip(contents.getValue(it)) }
        packs.downloadAndWait()
        assertEquals(setOf("sv"), packs.installed.value)
        assertTrue(packs.errors.value.isEmpty())
    }

    @Test
    fun deletingFreesTheModelFirst() = runBlocking {
        val packs = packs()
        packs.downloadAndWait()
        var wasThere = false
        assertTrue(packs.delete("sv") { wasThere = packs.directoryOf(swedish).exists() && packs.modelFor("sv", "en") == null })
        assertTrue(wasThere)
        assertFalse(packs.directoryOf(swedish).exists())
    }

    @Test
    fun anEngineThatCrashedIsNotUsed() {
        val packs = packs()
        packs.downloadAndWait()
        assertNotNull(packs.modelFor("sv", "en"))
        assertNull("Only into English", packs.modelFor("sv", "de"))
        isAllowed = false
        assertNull(packs.modelFor("sv", "en"))
    }

    @Test
    fun aCrashWhileLoadingSwitchesTheEngineOff() {
        val guard = ModelManager(context, { TrialResult.WORKS }).crashGuard
        guard.begin(LoadCrashGuard.FIREFOX)
        assertTrue(guard.isFirefoxAllowed())
        assertNull(guard.removeModelThatCrashed { LastExit.CRASHED })
        assertFalse(guard.isFirefoxAllowed())
    }

    @Test
    fun theListHoldsOnlyLanguagesTheAppCanUse() {
        val known = allTranslatableLanguages().map { it.code }.toSet()
        assertEquals(FirefoxModels.all.size, FirefoxModels.all.map { it.language }.toSet().size)
        for (model in FirefoxModels.all) {
            assertTrue(model.language, model.language in known)
            assertFalse(model.language, model.language in VoxNexusModel.languageCodes)
            assertTrue(model.files.all { it.sha256.length == 64 && it.bytes > 0 && model.urlOf(it).startsWith("https://") })
        }
    }

    private var loads = 0
    private var releases = 0
    private var answer: (String) -> String = { "[$it]" }

    private fun translator(keepLoadedMs: Long = 60_000, works: Boolean = true) = FirefoxTranslator(scope, keepLoadedMs) {
        loads++
        if (!works) null else object : LoadedTranslator {
            override fun translate(text: String, source: String, target: String, prefix: String) = answer(text)
            override fun release() {
                releases++
            }
        }
    }

    @Test
    fun oneLanguageIsLoadedAtATime() = runBlocking {
        val translator = translator()
        assertEquals("[Hej]", translator.translate(swedish, "Hej"))
        translator.translate(swedish, "Hej")
        assertEquals(1, loads)
        translator.translate(swedish.copy(language = "fi"), "Hei")
        assertEquals(2 to 1, loads to releases)
    }

    @Test
    fun afterAFailureItIsLeftAloneUntilTheNextStart() = runBlocking {
        val broken = translator(works = false)
        assertNull(broken.translate(swedish, "Hej"))
        assertNull(broken.translate(swedish, "Hej"))
        assertEquals(1, loads)
        broken.onCaptureStart()
        broken.translate(swedish, "Hej")
        assertEquals(2, loads)
        answer = { throw IllegalStateException("broken") }
        assertNull(translator().translate(swedish, "Hej"))
        answer = { "" }
        assertNull("An empty line is no translation", translator().translate(swedish, "Hej"))
    }

    @Test
    fun itsMemoryIsGivenBackWhenUnused() = runBlocking {
        val translator = translator(keepLoadedMs = 50)
        translator.translate(swedish, "Hej")
        withTimeout(5_000) { while (releases == 0) delay(10) }
        assertEquals("[Hej]", translator.translate(swedish, "Hej"))
        assertEquals(2, loads)
    }
}
