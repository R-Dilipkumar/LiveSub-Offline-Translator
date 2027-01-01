package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.asr.LastExit
import com.example.asr.LoadCrashGuard
import com.example.asr.ModelManager
import com.example.asr.TrialResult
import com.example.translate.FirefoxCatalog
import com.example.translate.FirefoxFile
import com.example.translate.FirefoxModel
import com.example.translate.FirefoxPacks
import com.example.translate.FirefoxTranslator
import com.example.translate.LoadedTranslator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    private val contents = listOf("a", "b", "c", "d").associateWith { name -> ByteArray(100_000) { (it + name[0].code).toByte() } }
    private val swedish = model("sv-en", "a")
    private val catalog = FirefoxCatalog(listOf(swedish, model("en-sv", "b"), model("hbs-en", "c"), model("en-hr", "d"), model("en-sr", "a"), model("en-bs", "b"), model("en-az", "b")))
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

    private fun model(id: String, content: String): FirefoxModel {
        val bytes = contents.getValue(content)
        val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return FirefoxModel(id, "models/$id", downloadBytes = 50_000, listOf("model.$content", "lex.$content", "vocab.$content").map { FirefoxFile(it, bytes.size.toLong(), sha256) })
    }

    private fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun packs(): FirefoxPacks {
        val server = Interceptor { chain ->
            val name = chain.request().url.pathSegments.last().removeSuffix(".gz").substringAfter('.')
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(served(name).toResponseBody("application/gzip".toMediaType())).build()
        }
        return FirefoxPacks(context, scope, catalog, lazyOf(OkHttpClient.Builder().addInterceptor(server).build()), { isAllowed }) { changes++ }
    }

    private fun FirefoxPacks.downloadAndWait(vararg languages: String = arrayOf("sv")) = runBlocking {
        languages.forEach { download(it) }
        withTimeout(10_000) { downloading.first { it.isEmpty() } }
    }

    private fun foldersLeft() = File(context.noBackupFilesDir, "firefox").list().orEmpty().toSet()

    @Test
    fun aCompleteDownloadIsReadyAndStaysReady() {
        val packs = packs()
        packs.downloadAndWait()
        assertEquals(emptyMap<String, String>(), packs.errors.value)
        assertEquals(setOf("sv"), packs.installed.value)
        assertEquals(setOf("sv-en", "en-sv"), foldersLeft())
        assertEquals(0, packs.bytesToDownload("sv"))
        assertTrue(contents.getValue("a").contentEquals(File(packs.directoryOf(swedish), "model.a").readBytes()))
        assertEquals(1, changes)
        assertEquals(setOf("sv"), packs().installed.value)
    }

    @Test
    fun aWrongFileIsNeverInstalled() {
        served = { name -> gzip(contents.getValue(name).copyOf().apply { this[3] = 1 }) }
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
        assertTrue(packs.delete("sv") { wasThere = packs.directoryOf(swedish).exists() && packs.modelsFor("sv", "en") == null })
        assertTrue(wasThere)
        assertFalse(packs.directoryOf(swedish).exists())
    }

    @Test
    fun onePackWorksInBothDirectionsAndThroughEnglish() {
        val packs = packs()
        packs.downloadAndWait("sv", "hr")
        fun ids(source: String, target: String) = packs.modelsFor(source, target)?.map { it.id }
        assertEquals(listOf("sv-en"), ids("sv", "en"))
        assertEquals(listOf("en-sv"), ids("en", "sv"))
        assertEquals(listOf("sv-en", "en-hr"), ids("sv", "hr"))
        assertNull("not downloaded", ids("sv", "sr"))
        assertNull("no such model", ids("az", "en"))
        assertNull(ids("sv", "sv"))
        isAllowed = false
        assertNull("the engine crashed here", ids("sv", "en"))
    }

    @Test
    fun aSharedModelStaysWhileAnotherLanguageNeedsIt() = runBlocking {
        val packs = packs()
        packs.downloadAndWait("hr", "sr")
        assertEquals(setOf("hbs-en", "en-hr", "en-sr"), foldersLeft())
        assertTrue(packs.delete("hr") {})
        assertEquals(setOf("hbs-en", "en-sr"), foldersLeft())
        assertEquals(setOf("sr"), packs.installed.value)
        assertTrue(packs.delete("sr") {})
        assertEquals(emptySet<String>(), foldersLeft())
    }

    @Test
    fun aPackDeletedDuringAnotherDownloadStaysDeleted() = runBlocking {
        val packs = packs()
        packs.downloadAndWait("sv")
        val mayGoOn = java.util.concurrent.CountDownLatch(1)
        served = { name -> mayGoOn.await(); gzip(contents.getValue(name)) }
        packs.download("hr")
        val deleted = scope.async { packs.delete("sv") {} }
        withTimeout(5_000) { packs.installed.first { it.isEmpty() } }
        mayGoOn.countDown()
        assertTrue(withTimeout(10_000) { deleted.await() })
        withTimeout(10_000) { packs.downloading.first { it.isEmpty() } }
        assertEquals(setOf("hr"), packs.installed.value)
        assertEquals(setOf("hbs-en", "en-hr"), foldersLeft())
    }

    @Test
    fun aCancelledDownloadLeavesNothing() = runBlocking {
        val packs = packs()
        served = { name -> packs.cancelDownloads(); gzip(contents.getValue(name)) }
        packs.downloadAndWait()
        assertTrue(packs.installed.value.isEmpty() && packs.errors.value.isEmpty())
        assertEquals(emptySet<String>(), foldersLeft())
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
    fun everyReleasedModelIsInTheListAndUsed() {
        val models = FirefoxCatalog.read(context)
        val full = FirefoxCatalog(models)
        assertEquals(112, models.size)
        assertEquals("no model is left out", models.toSet(), full.languages.flatMap { full.modelsOf(it) }.toSet())
        assertTrue(full.languages.containsAll(setOf("ml", "eu", "ug", "sr", "bs", "az", "hr", "no", "zh", "zh-Hant", "ja", "sv")))
        assertEquals("both directions for all", emptyList<String>(), full.languages.filter { full.modelsOf(it).size != 2 })
        assertEquals(listOf("hbs-en", "en-bs"), full.modelsFor("sr", "bs")?.map { it.id })
        for (model in models) {
            assertTrue(model.id, model.files.size in 3..4 && model.files.all { it.sha256.length == 64 && it.bytes > 0 && model.urlOf(it).startsWith("https://") })
            // Every file has its role in the engine's settings
            assertEquals(model.files.toSet(), setOf(model.model, model.shortlist, model.sourceWords, model.targetWords))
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
    fun onlyTheLanguagesInUseStayLoaded() = runBlocking {
        val translator = translator()
        val (intoEnglish, intoSwedish) = catalog.modelsOf("sv")
        assertEquals("[Hej]", translator.translate(listOf(intoEnglish), "Hej"))
        assertEquals("one after the other", "[[Hej]]", translator.translate(listOf(intoEnglish, intoSwedish), "Hej"))
        assertEquals(2 to 0, loads to releases)
        translator.translate(catalog.modelsOf("hr"), "Bok")
        assertEquals(4 to 2, loads to releases)
    }

    @Test
    fun afterAFailureItIsLeftAloneUntilTheNextStart() = runBlocking {
        val broken = translator(works = false)
        assertNull(broken.translate(listOf(swedish), "Hej"))
        assertNull(broken.translate(listOf(swedish), "Hej"))
        assertEquals(1, loads)
        broken.onCaptureStart()
        broken.translate(listOf(swedish), "Hej")
        assertEquals(2, loads)
        answer = { throw IllegalStateException("broken") }
        assertNull(translator().translate(listOf(swedish), "Hej"))
        answer = { "I think that that that that that that that is it" }
        assertNull("A model stuck on a word", translator().translate(listOf(swedish), "Hej"))
        answer = { "No, no, no, no, no, no, no!" }
        assertEquals("said like that", "No, no, no, no, no, no, no!", translator().translate(listOf(swedish), "Nej, nej, nej, nej, nej, nej, nej!"))
        answer = { "" }
        assertNull("An empty line is no translation", translator().translate(listOf(swedish), "Hej"))
    }

    @Test
    fun theFirstLineWaitsForASlowLoad() = runBlocking {
        val slow = FirefoxTranslator(scope) {
            Thread.sleep(3_500)
            object : LoadedTranslator {
                override fun translate(text: String, source: String, target: String, prefix: String) = "[$text]"
                override fun release() = Unit
            }
        }
        slow.warmUp(listOf(swedish))
        assertEquals("[Hej]", slow.translate(listOf(swedish), "Hej"))
    }

    @Test
    fun itsMemoryIsGivenBackWhenUnused() = runBlocking {
        val translator = translator(keepLoadedMs = 50)
        translator.translate(listOf(swedish), "Hej")
        withTimeout(5_000) { while (releases == 0) delay(10) }
        assertEquals("[Hej]", translator.translate(listOf(swedish), "Hej"))
        assertEquals(2, loads)
    }
}
