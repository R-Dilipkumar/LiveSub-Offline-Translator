package com.example

import com.example.asr.ModelStorage
import com.example.asr.ModelCatalog
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.asr.ModelManager
import com.example.asr.TrialRecords
import com.example.asr.TrialRequest
import com.example.asr.TrialResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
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
import java.io.IOException
import java.net.UnknownHostException

/**
 * Everything that can go wrong while a model is downloaded and installed. After each one the app
 * still opens, says what happened, and the model that was already there can still be loaded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InstallFailureTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val models = File(context.filesDir, "models")

    // The server: what it answers, the version of its file, and what was asked for
    private var answer: (Request) -> ResponseBody = { goodArchive.toResponseBody(BINARY) }
    private var tag = "\"v1\""
    private val asked = mutableListOf<String>()

    private var trial: suspend (TrialRequest) -> TrialResult = { TrialResult.WORKS }
    private var trials = 0

    @Before
    fun setUp() {
        models.deleteRecursively()
        for (prefs in listOf("asr_model_prefs", "model_trials")) {
            context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().clear().commit()
        }
        AppErrors.dismiss()
        freeSpace(gigabytes = 20)
        // The model that is already installed and in use
        val dir = File(models, IN_USE).apply { mkdirs() }
        FILES.forEach { (name, size) -> File(dir, name).writeBytes(ByteArray(size)) }
        context.getSharedPreferences("asr_model_prefs", Context.MODE_PRIVATE).edit().putString("selected_model_id", IN_USE).commit()
    }

    @After
    fun tearDown() = ShadowStatFs.reset()

    private fun freeSpace(gigabytes: Int) {
        val blocks = gigabytes * 262_144
        ShadowStatFs.registerStats(context.filesDir.path, maxOf(blocks, 1), blocks, blocks)
    }

    private val server = Interceptor { chain ->
        val request = chain.request()
        if (!request.url.encodedPath.contains("kroko-2025")) throw UnknownHostException("not part of this test")
        asked += request.method
        val body = if (request.method == "HEAD") "".toResponseBody(BINARY) else answer(request)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("ETag", tag).body(body).build()
    }

    /** What happens when the app is opened. */
    private fun openApp() = ModelManager(
        context, { trials++; trial(it) }, lazyOf(OkHttpClient.Builder().addInterceptor(server).build()), retryDelaysMs = listOf(1L, 1L)
    ).also { manager -> runBlocking { withTimeout(10_000) { manager.hasScannedModels.first { it } } } }

    private fun ModelManager.model(id: String) = ModelCatalog.models.first { it.id == id }

    private fun ModelManager.install(model: AsrModelConfig = model(NEW)): ModelDownloadState = runBlocking {
        withTimeout(30_000) { installer.downloadInBackground(model)!!.join() }
        installer.downloadState.value
    }

    /** The new model is not there, the user was told why, and the app goes on, also after a restart. */
    private fun assertOnlyTheNewModelIsMissing(manager: ModelManager, message: String) {
        val state = manager.installer.downloadState.value
        assertTrue("state is $state", state is ModelDownloadState.Error)
        val shown = (state as ModelDownloadState.Error).errorMsg
        assertTrue("\"$shown\" doesn't say \"$message\"", shown.contains(message))
        for (opened in listOf(manager, openApp())) {
            assertEquals(setOf(IN_USE), opened.readyModelIds.value)
            assertEquals(IN_USE, opened.choice.selectedModel.value.id)
            assertNotNull(opened.selectedModelFiles())
            assertNull(runBlocking { opened.reasonNotToLoad(opened.model(IN_USE)) })
            assertFalse(opened.storage.directoryOf(opened.model(NEW)).exists())
        }
        assertFalse("no unpacked leftovers", File(models, NEW + ModelStorage.STAGING_SUFFIX).exists())
    }

    private fun assertInstalls(manager: ModelManager) {
        val state = manager.install()
        assertTrue("state is $state", state is ModelDownloadState.Ready)
        assertEquals(setOf(IN_USE, NEW), manager.readyModelIds.value)
        assertEquals("nothing is left of the download", emptyList<String>(), models.listFiles()!!.filter { it.isFile }.map { it.name })
    }

    @Test
    fun aGoodModelIsInstalledAfterItsTrial() {
        var wasReadyDuringTrial = true
        val manager = openApp()
        trial = { request ->
            wasReadyDuringTrial = NEW in manager.readyModelIds.value || manager.storage.directoryOf(manager.model(NEW)).exists()
            assertEquals(FILES.keys, request.directory.walk().filter { it.isFile }.map { it.name }.toSet())
            TrialResult.WORKS
        }
        assertInstalls(manager)
        assertFalse("ready only once it works", wasReadyDuringTrial)
        assertEquals(1, trials)
    }

    @Test
    fun noInternet() {
        answer = { throw UnknownHostException("github.com") }
        val manager = openApp()
        manager.install()
        assertOnlyTheNewModelIsMissing(manager, "internet")
        assertEquals(0, trials)
    }

    @Test
    fun aDownloadCutHalfwayIsKeptAndContinued() {
        answer = { cutOff(goodArchive, goodArchive.size / 2) }
        val manager = openApp()
        manager.install()
        assertOnlyTheNewModelIsMissing(manager, "connection")
        answer = { goodArchive.toResponseBody(BINARY) }
        assertInstalls(openApp())
    }

    @Test
    fun aWrongFile() {
        answer = { "<html>Sign in to this Wi-Fi</html>".toResponseBody(BINARY) }
        val manager = openApp()
        manager.install()
        assertTrue(manager.installer.downloadState.value is ModelDownloadState.Error)
        assertOnlyTheNewModelIsMissing(manager, "")
        assertEquals(0, trials)
        assertTrue("a wrong file is not kept", manager.installer.partialDownloads.value.isEmpty())
    }

    @Test
    fun aFileMissingInTheArchive() {
        answer = { archive(FILES - "joiner.onnx").toResponseBody(BINARY) }
        val manager = openApp()
        manager.install()
        assertOnlyTheNewModelIsMissing(manager, "not what this version of LiveSub expects")
        assertEquals("an incomplete model never reaches the speech library", 0, trials)
    }

    @Test
    fun tooLittleStorageBeforeTheDownload() {
        freeSpace(gigabytes = 0)
        val manager = openApp()
        manager.install()
        assertOnlyTheNewModelIsMissing(manager, "MB")
        assertTrue("nothing was downloaded", asked.isEmpty())
    }

    @Test
    fun storageThatFillsUpDuringTheDownload() {
        answer = { failing(IOException("write failed: ENOSPC (No space left on device)")) }
        val manager = openApp()
        manager.install()
        assertOnlyTheNewModelIsMissing(manager, "storage")
    }

    @Test
    fun aModelThatFailsItsTrialIsNotFetchedAgainUntilTheFileChanges() {
        trial = { TrialResult.BROKEN }
        val manager = openApp()
        manager.install()
        assertOnlyTheNewModelIsMissing(manager, "doesn't work here")
        assertEquals(setOf(NEW), manager.failedModelIds.value)

        val reopened = openApp()
        assertEquals("remembered after a restart", setOf(NEW), reopened.failedModelIds.value)
        asked.clear()
        reopened.install()
        assertOnlyTheNewModelIsMissing(reopened, "still has the file")
        assertEquals("only the file's version was asked for", listOf("HEAD"), asked)

        tag = "\"v2\""
        trial = { TrialResult.WORKS }
        assertInstalls(reopened)
        assertTrue(reopened.failedModelIds.value.isEmpty())
    }

    @Test
    fun aTrialThatCouldNotFinishSaysNothingAboutTheModel() {
        trial = { TrialResult.NOT_CHECKED }
        val manager = openApp()
        manager.install()
        assertOnlyTheNewModelIsMissing(manager, "couldn't test")
        assertTrue(manager.failedModelIds.value.isEmpty())

        asked.clear()
        trial = { TrialResult.WORKS }
        assertInstalls(openApp())
        assertTrue("the archive was still here", asked.isEmpty())
    }

    @Test
    fun theAppIsClosedDuringTheTrial() {
        val closed = CompletableDeferred<Unit>()
        trial = { closed.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        openApp().installer.downloadInBackground(openApp().model(NEW))
        runBlocking { withTimeout(30_000) { closed.await() } }
        assertTrue("the files were being tried", File(models, NEW + ModelStorage.STAGING_SUFFIX).exists())

        // The first manager never gets any further, like a closed app
        asked.clear()
        trial = { TrialResult.WORKS }
        val reopened = openApp()
        assertEquals(setOf(IN_USE), reopened.readyModelIds.value)
        assertFalse(File(models, NEW + ModelStorage.STAGING_SUFFIX).exists())
        assertInstalls(reopened)
        assertTrue("not downloaded twice", asked.isEmpty())
    }

    @Test
    fun aModelThatCrashedTheAppIsRememberedByItsFile() {
        val manager = openApp()
        assertInstalls(manager)
        manager.crashGuard.begin(NEW)
        manager.crashGuard.removeModelThatCrashed { com.example.asr.LastExit.CRASHED }
        val reopened = openApp()
        reopened.install()
        assertOnlyTheNewModelIsMissing(reopened, "still has the file")
    }

    @Test
    fun aModelRemovedForAnUnknownReasonMayBeFetchedAgain() {
        val manager = openApp()
        assertInstalls(manager)
        repeat(2) {
            manager.crashGuard.begin(NEW)
            manager.crashGuard.removeModelThatCrashed { com.example.asr.LastExit.UNKNOWN }
        }
        val reopened = openApp()
        assertEquals(setOf(IN_USE), reopened.readyModelIds.value)
        assertInstalls(reopened)
    }

    @Test
    fun aModelThatFailedIsNotSuggested() {
        trial = { TrialResult.BROKEN }
        val manager = openApp()
        assertTrue(NEW in manager.suggestibleModels.map { it.id })
        manager.install()
        assertFalse(NEW in manager.suggestibleModels.map { it.id })
        val english = com.example.translate.SupportedLanguage("en", "English")
        val step = com.example.ui.nextSetupStep(english, manager.model(NEW), manager.suggestibleModels, setOf(IN_USE), null, emptyList())
        assertEquals("the main button leads to Models", com.example.ui.SetupStep.GetModel(manager.model(NEW), isRightChoice = false), step)
    }

    @Test
    fun installedModelsAreTriedAgainAfterTheSpeechLibraryChanged() = runBlocking {
        val before = TrialRecords(context, library = TrialRecords.LIBRARY_BEFORE_TRIALS)
        assertNull("trusted: it has been working", before.reasonNotToLoad(IN_USE, "Model") { error("must not be tried") })

        val after = TrialRecords(context, library = "sherpa 2")
        assertTrue(after.reasonNotToLoad(IN_USE, "Model") { TrialResult.NOT_CHECKED }!!.contains("couldn't test"))
        assertTrue(after.reasonNotToLoad(IN_USE, "Model") { TrialResult.BROKEN }!!.contains("this version of LiveSub"))
        assertNotNull("not tried on every start", after.reasonNotToLoad(IN_USE, "Model") { error("must not be tried") })
        assertNull(after.reasonNotToLoad("other", "Model") { TrialResult.WORKS })
        assertNull(after.reasonNotToLoad("other", "Model") { error("must not be tried") })

        assertNull("the next library may work", TrialRecords(context, library = "sherpa 3").reasonNotToLoad(IN_USE, "Model") { TrialResult.WORKS })
    }

    private companion object {
        const val IN_USE = "kroko_fr"
        const val NEW = "kroko_en"
        val BINARY = "application/octet-stream".toMediaType()
        val FILES = mapOf("encoder.onnx" to 1_200_000, "decoder.onnx" to 150_000, "joiner.onnx" to 20_000, "tokens.txt" to 100)

        fun archive(files: Map<String, Int>): ByteArray = ByteArrayOutputStream().also { bytes ->
            TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
                for ((name, size) in files) {
                    tar.putArchiveEntry(TarArchiveEntry("model/$name").apply { this.size = size.toLong() })
                    tar.write(kotlin.random.Random(size).nextBytes(size))
                    tar.closeArchiveEntry()
                }
            }
        }.toByteArray()

        val goodArchive = archive(FILES)

        /** Promises all of [data], but the connection ends after [bytes]. */
        fun cutOff(data: ByteArray, bytes: Int): ResponseBody =
            Buffer().write(data, 0, bytes).asResponseBody(BINARY, data.size.toLong())

        fun failing(error: IOException): ResponseBody = object : ForwardingSource(Buffer()) {
            override fun read(sink: Buffer, byteCount: Long): Long = throw error
        }.buffer().asResponseBody(BINARY, 1_000)
    }
}
