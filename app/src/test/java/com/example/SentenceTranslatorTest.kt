package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.asr.HelperModel
import com.example.asr.LastExit
import com.example.asr.ModelCatalog
import com.example.asr.ModelDownloadState
import com.example.asr.ModelManager
import com.example.asr.TrialResult
import com.example.translate.LoadedTranslator
import com.example.translate.SentenceTranslator
import com.example.translate.VoxNexusModel
import com.example.translate.allTranslatableLanguages
import kotlinx.coroutines.CompletableDeferred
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
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The downloadable translator: it helps when it can and never holds a line up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SentenceTranslatorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var loads = 0
    private var releases = 0
    private var answer: (String) -> String = { "[$it]" }

    private inner class Fake : LoadedTranslator {
        override fun translate(text: String, source: String, target: String, prefix: String) = answer(text)
        override fun release() {
            releases++
        }
    }

    private fun translator(timeLimitMs: Long = 2_000, keepLoadedMs: Long = 60_000, load: suspend () -> LoadedTranslator? = { loads++; Fake() }) =
        SentenceTranslator(scope, timeLimitMs, keepLoadedMs, load)

    private suspend fun SentenceTranslator.untilItAnswers(): String = withTimeout(5_000) {
        var translated = translate("Hi", "en", "de")
        while (translated == null) {
            delay(10)
            translated = translate("Hi", "en", "de")
        }
        translated
    }

    @Before
    fun setUp() {
        File(context.filesDir, "models").deleteRecursively()
        for (prefs in listOf("asr_model_prefs", "model_trials")) {
            context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().clear().commit()
        }
        ShadowStatFs.registerStats(context.filesDir.path, 5_000_000, 5_000_000, 5_000_000)
    }

    @Test
    fun itAnswersOnceLoaded() = runBlocking {
        val sentences = translator()
        assertNull("not loaded yet: ML Kit does this line", sentences.translate("Hi", "en", "de"))
        assertEquals("a line alone doesn't load it", 0, loads)
        sentences.onCaptureStart(loadNow = true)
        assertEquals("[Hi]", sentences.untilItAnswers())
        assertEquals(1, loads)
    }

    @Test
    fun aSlowLineIsGivenUpAndTheNextIsNotHeldBack() = runBlocking {
        val sentences = translator(timeLimitMs = 100)
        sentences.onCaptureStart(loadNow = true)
        sentences.untilItAnswers()
        answer = { Thread.sleep(600); "late" }
        assertNull(sentences.translate("Slow", "en", "de"))
        val startedAt = System.nanoTime()
        assertNull("still busy", sentences.translate("Next", "en", "de"))
        assertTrue((System.nanoTime() - startedAt) / 1_000_000 < 80)
        answer = { "[$it]" }
        delay(700)
        assertEquals("[After]", sentences.translate("After", "en", "de"))
        assertTrue(sentences.isQuick)
    }

    @Test
    fun aFailedOrEmptyTranslationIsLeftToMlKit() = runBlocking {
        val sentences = translator()
        sentences.onCaptureStart(loadNow = true)
        sentences.untilItAnswers()
        answer = { error("not complete") }
        assertNull(sentences.translate("Hi", "en", "de"))
        answer = { " " }
        assertNull(sentences.translate("Hi", "en", "de"))
    }

    @Test
    fun aModelThatDoesNotLoadIsTriedAgainOnlyAtTheNextStart() = runBlocking {
        val sentences = translator { loads++; error("damaged") }
        repeat(2) {
            sentences.onCaptureStart(loadNow = true)
            delay(100)
            repeat(3) { assertNull(sentences.translate("Hi", "en", "de")) }
        }
        assertEquals(2, loads)
    }

    @Test
    fun theMemoryIsGivenBackWhenUnusedAndItLoadsAgain() = runBlocking {
        val sentences = translator(keepLoadedMs = 200)
        sentences.onCaptureStart(loadNow = true)
        sentences.untilItAnswers()
        withTimeout(5_000) { while (releases == 0) delay(20) }
        assertNull(sentences.translate("Hi", "en", "de"))
        assertEquals("[Hi]", sentences.untilItAnswers())
        assertEquals(2, loads)
    }

    @Test
    fun theFirstLineThatNeedsItLoadsItLater() = runBlocking {
        val sentences = translator()
        sentences.onCaptureStart(loadNow = false)
        assertEquals(0, loads)
        assertEquals("[Hi]", sentences.untilItAnswers())
    }

    @Test
    fun releasingDuringALoadStillFreesIt() = runBlocking {
        val mayFinish = CompletableDeferred<Unit>()
        val sentences = translator { loads++; mayFinish.await(); Fake() }
        sentences.onCaptureStart(loadNow = true)
        withTimeout(5_000) { while (loads == 0) delay(5) }
        val released = sentences.release()
        delay(100)
        assertFalse("waits for the load", released.isCompleted)
        mayFinish.complete(Unit)
        withTimeout(5_000) { released.join() }
        assertEquals(1, releases)
    }

    @Test
    fun whereNothingElseCanTranslateItWaitsForTheModel() = runBlocking {
        val sentences = translator { delay(300); Fake() }
        sentences.onCaptureStart(loadNow = true)
        assertNull("others would do this line", sentences.translate("Hi", "en", "de"))
        assertEquals("[Hi]", sentences.translate("Hi", "en", "km", mayWait = true))
    }

    @Test
    fun itsLanguagesAreTheAppsCodes() {
        assertEquals(32, VoxNexusModel.languageCodes.size)
        assertTrue(allTranslatableLanguages().map { it.code }.containsAll(VoxNexusModel.languageCodes))
        assertTrue(VoxNexusModel.translates("ja", "en"))
        assertFalse("Swedish is left to the others", VoxNexusModel.translates("sv", "en"))
        assertFalse(VoxNexusModel.translates("en", "en"))
    }

    // ---- Downloading ----

    private val archive: ByteArray by lazy {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
            for (name in VoxNexusModel.fileNames + "README.md") {
                tar.putArchiveEntry(TarArchiveEntry("voxnexus/$name").apply { size = 10 })
                tar.write(ByteArray(10) { 1 })
                tar.closeArchiveEntry()
            }
        }
        bytes.toByteArray()
    }

    private fun openApp(trial: TrialResult = TrialResult.WORKS): ModelManager {
        val server = Interceptor { chain ->
            if (!chain.request().url.encodedPath.contains("voxnexus")) throw UnknownHostException("not part of this test")
            val body = (if (chain.request().method == "HEAD") ByteArray(0) else archive).toResponseBody("application/octet-stream".toMediaType())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("ETag", "\"v1\"").body(body).build()
        }
        return ModelManager(context, { trial }, lazyOf(OkHttpClient.Builder().addInterceptor(server).build()), listOf(1L)).also { manager ->
            runBlocking { withTimeout(10_000) { manager.hasScannedModels.first { it } } }
        }
    }

    private fun ModelManager.install(): ModelDownloadState = runBlocking {
        withTimeout(30_000) { installer.downloadInBackground(VoxNexusModel)!!.join() }
        installer.downloadState.value
    }

    @Test
    fun itInstallsWithoutTouchingTheSpeechModels() {
        val manager = openApp()
        val selected = manager.choice.selectedModel.value
        val state = manager.install()
        assertTrue("state is $state", state is ModelDownloadState.Ready)
        assertTrue(manager.isTranslatorInstalled.value)
        assertTrue("it isn't a speech model", manager.readyModelIds.value.isEmpty())
        assertEquals(selected, manager.choice.selectedModel.value)
        assertFalse("no speech detector is fetched for it", manager.storage.isInstalled(HelperModel.DETECTOR))
        val files = manager.storage.directoryOf(VoxNexusModel).walk().filter { it.isFile }.map { it.name }.toSet()
        assertEquals(VoxNexusModel.fileNames, files)
        assertTrue("still there after a restart", openApp().isTranslatorInstalled.value)
    }

    @Test
    fun oneThatFailsItsTrialIsNotInstalled() {
        val manager = openApp(TrialResult.BROKEN)
        assertTrue(manager.install() is ModelDownloadState.Error)
        assertFalse(manager.isTranslatorInstalled.value)
        assertTrue(VoxNexusModel.id in manager.failedModelIds.value)
    }

    @Test
    fun aCrashWhileLoadingRemovesItAndLeavesTheSpeechModelAlone() {
        val manager = openApp()
        manager.install()
        manager.crashGuard.begin(ModelCatalog.models.first().id)
        manager.crashGuard.end(ModelCatalog.models.first().id)
        manager.crashGuard.begin(VoxNexusModel.id)
        assertEquals(VoxNexusModel.id, manager.crashGuard.removeModelThatCrashed { LastExit.CRASHED }?.id)
        assertFalse(openApp().isTranslatorInstalled.value)
    }

    @Test
    fun whenAndroidKillsTheAppOverItTwiceItIsSwitchedOffButKept() {
        val manager = openApp()
        manager.install()
        repeat(2) {
            assertTrue(manager.choice.usesTranslator.value)
            manager.crashGuard.begin(VoxNexusModel.id)
            assertNull(manager.crashGuard.removeModelThatCrashed { LastExit.KILLED })
        }
        val reopened = openApp()
        assertFalse(reopened.choice.usesTranslator.value)
        assertTrue(reopened.isTranslatorInstalled.value)
    }

    @Test
    fun aCrashWhileASpeechModelLoadedTooDeletesNeither() {
        val manager = openApp()
        manager.install()
        manager.crashGuard.begin(VoxNexusModel.id)
        manager.crashGuard.begin(ModelCatalog.models.first().id)
        assertNull(manager.crashGuard.removeModelThatCrashed { LastExit.CRASHED })
        val reopened = openApp()
        assertTrue(reopened.isTranslatorInstalled.value)
        assertFalse(reopened.choice.usesTranslator.value)
        assertFalse(VoxNexusModel.id in reopened.failedModelIds.value)
    }
}
