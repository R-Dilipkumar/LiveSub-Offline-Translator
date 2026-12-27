package com.example

import com.example.asr.HelperModel
import com.example.asr.ModelChoice
import com.example.asr.ModelCatalog
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.asr.LastExit
import com.example.asr.ModelManager
import com.example.asr.unpackModelArchive
import com.example.asr.ProcessExit
import com.example.asr.RecognitionMode
import com.example.asr.VoskModelStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Unpacking, the crash guard, and what is selected after a first download. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelInstallTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var context: Context
    private val senseVoiceId = ModelChoice.DEFAULT_ACCURATE_MODEL_ID

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "models").deleteRecursively()
        File(context.filesDir, "vosk_models").deleteRecursively()
        for (prefs in listOf("asr_model_prefs", "vosk_model_store")) {
            context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun manager() = ModelManager(context).also { manager ->
        runBlocking { withTimeout(10_000) { manager.hasScannedModels.first { it } } }
    }

    private fun ModelManager.model(id: String) = ModelCatalog.models.first { it.id == id }

    private fun ModelManager.putFiles(id: String) {
        val model = model(id)
        val dir = storage.directoryOf(model).apply { mkdirs() }
        model.fileNames.forEach { File(dir, it).writeBytes(ByteArray(1_200_000)) }
    }

    private fun ModelManager.putDetector() = storage.fileOf(HelperModel.DETECTOR).apply { parentFile?.mkdirs() }.writeBytes(ByteArray(650_000))

    // ---- Unpacking ----

    private fun archive(vararg entries: Pair<String, ByteArray>): File = folder.newFile().apply {
        TarArchiveOutputStream(BZip2CompressorOutputStream(outputStream())).use { tar ->
            for ((name, data) in entries) {
                tar.putArchiveEntry(TarArchiveEntry(name, true).apply { size = data.size.toLong() })
                tar.write(data)
                tar.closeArchiveEntry()
            }
        }
    }

    @Test
    fun onlyTheFilesTheModelLoadsAreUnpacked() {
        val target = folder.newFolder()
        val file = archive(
            "model/model.int8.onnx" to ByteArray(5_000) { 1 },
            "model/model.onnx" to ByteArray(9_000),
            "model/tokens.txt" to "a 0".toByteArray(),
            "model/test_wavs/en.wav" to ByteArray(4_000)
        )
        val percents = mutableListOf<Float>()
        unpackModelArchive(file, target, setOf("model.int8.onnx", "tokens.txt")) { _, progress -> percents += progress }
        assertEquals(setOf("model.int8.onnx", "tokens.txt"), target.walk().filter { it.isFile }.map { it.name }.toSet())
        assertEquals(5_000L, File(target, "model/model.int8.onnx").length())
        assertEquals(1f, percents.last(), 0.001f)
    }

    @Test
    fun anArchiveCannotWriteOutsideItsFolder() {
        val target = File(folder.newFolder(), "model").apply { mkdirs() }
        for (name in listOf("../tokens.txt", "a/../../tokens.txt")) {
            assertThrows(SecurityException::class.java) {
                unpackModelArchive(archive(name to ByteArray(10)), target, setOf("tokens.txt"))
            }
        }
        assertFalse(File(target.parentFile, "tokens.txt").exists())
    }

    @Test
    fun aCutOffArchiveFails() {
        val whole = archive("tokens.txt" to ByteArray(200_000) { (it * 7 % 251).toByte() }).readBytes()
        val cut = folder.newFile().apply { writeBytes(whole.copyOf(whole.size / 2)) }
        assertThrows(java.io.IOException::class.java) {
            unpackModelArchive(cut, folder.newFolder(), setOf("tokens.txt"))
        }
    }

    @Test
    fun aVoskZipCannotWriteOutsideItsFolder() {
        val zip = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { it.putNextEntry(ZipEntry("../evil.txt")); it.write(1); it.closeEntry() }
        }.toByteArray()
        val target = File(folder.newFolder(), "vosk").apply { mkdirs() }
        assertThrows(SecurityException::class.java) { VoskModelStore(context).extractZip(ByteArrayInputStream(zip), target) }
        assertFalse(File(target.parentFile, "evil.txt").exists())
    }

    // ---- Crash guard ----

    @Test
    fun aGoodDetectorLoadDoesNotSaveACrashingModelForEver() {
        val manager = manager()
        manager.putDetector()
        manager.putFiles(senseVoiceId)
        // Android 10 can't say why the app stopped. Each launch loads the detector, then the model.
        repeat(2) { launch ->
            manager.crashGuard.begin(HelperModel.DETECTOR.folder)
            manager.crashGuard.end(HelperModel.DETECTOR.folder)
            manager.crashGuard.begin(senseVoiceId)
            val removed = manager.crashGuard.removeModelThatCrashed { LastExit.UNKNOWN }
            assertEquals(if (launch == 0) null else senseVoiceId, removed?.id)
        }
        assertFalse(manager.storage.directoryOf(manager.model(senseVoiceId)).exists())
    }

    @Test
    fun aModelTooBigForMemoryIsKeptButNotLoadedAtLaunch() {
        val manager = manager()
        manager.putFiles(senseVoiceId)
        repeat(2) {
            assertTrue(manager.crashGuard.mayLoadAtLaunch(senseVoiceId))
            manager.crashGuard.begin(senseVoiceId)
            assertNull(manager.crashGuard.removeModelThatCrashed { LastExit.KILLED })
        }
        assertFalse(manager.crashGuard.mayLoadAtLaunch(senseVoiceId))
        assertTrue(manager.storage.directoryOf(manager.model(senseVoiceId)).exists())
        // Start still tries it, and a load that works clears the mark
        manager.crashGuard.begin(senseVoiceId)
        manager.crashGuard.end(senseVoiceId)
        assertTrue(manager.crashGuard.mayLoadAtLaunch(senseVoiceId))
    }

    @Test
    fun aLibraryThatExitsTheAppCountsAsACrash() {
        assertEquals(LastExit.CRASHED, ProcessExit.fromReason(android.app.ApplicationExitInfo.REASON_EXIT_SELF))
        assertEquals(LastExit.CRASHED, ProcessExit.fromReason(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals(LastExit.KILLED, ProcessExit.fromReason(android.app.ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals(LastExit.ORDINARY, ProcessExit.fromReason(android.app.ApplicationExitInfo.REASON_USER_REQUESTED))
    }

    @Test
    fun aHealthyVoskModelSurvivesOneKilledLoad() {
        val dir = File(context.filesDir, "vosk_models/vosk_1").apply { mkdirs() }
        File(dir, "final.mdl").writeBytes(ByteArray(10))
        val store = VoskModelStore(context)
        store.select("vosk_1")
        val prefs = context.getSharedPreferences("vosk_model_store", Context.MODE_PRIVATE)
        prefs.edit().putString("loading_id", "vosk_1").commit()
        store.switchOffModelThatCrashedOnLoad { LastExit.UNKNOWN }
        assertEquals("vosk_1", store.selectedId.value)
        prefs.edit().putString("loading_id", "vosk_1").commit()
        store.switchOffModelThatCrashedOnLoad { LastExit.UNKNOWN }
        assertNull(store.selectedId.value)
        assertTrue(dir.exists())
    }

    // ---- Installed or not ----

    private fun ModelManager.putParakeet(encoderBytes: Long, weightsBytes: Long?): File {
        val model = model("parakeet_v3")
        putFiles(model.id)
        val dir = storage.directoryOf(model)
        java.io.RandomAccessFile(File(dir, "encoder.int8.onnx"), "rw").use { it.setLength(encoderBytes) }
        val weights = File(dir, "encoder.int8.weights").apply { delete() }
        if (weightsBytes != null) java.io.RandomAccessFile(weights, "rw").use { it.setLength(weightsBytes) }
        return dir
    }

    @Test
    fun parakeetUnpacksItsWeightsFile() {
        assertTrue("encoder.int8.weights" in manager().model("parakeet_v3").fileNames)
    }

    @Test
    fun parakeetWithoutItsWeightsIsNotInstalled() {
        val manager = manager()
        manager.putDetector()
        val parakeet = manager.model("parakeet_v3")
        manager.putParakeet(42_000_000L, weightsBytes = null)
        assertFalse(manager.storage.isInstalled(parakeet))
        manager.putParakeet(42_000_000L, weightsBytes = 5_000_000L)
        assertFalse(manager.storage.isInstalled(parakeet))
    }

    @Test
    fun parakeetKeepsItsWeightsAfterARestart() {
        val manager = manager()
        manager.putDetector()
        val dir = manager.putParakeet(42_000_000L, weightsBytes = 120_000_000L)
        File(dir, "ort.config").writeBytes(ByteArray(10))
        val restarted = manager()
        assertTrue("parakeet_v3" in restarted.readyModelIds.value)
        assertTrue(File(dir, "encoder.int8.weights").exists())
        assertFalse(File(dir, "ort.config").exists())
    }

    @Test
    fun anOlderParakeetWithOneBigEncoderStaysInstalled() {
        val manager = manager()
        manager.putDetector()
        val dir = manager.putParakeet(653_312_901L, weightsBytes = null)
        val restarted = manager()
        assertTrue("parakeet_v3" in restarted.readyModelIds.value)
        assertEquals(653_312_901L, File(dir, "encoder.int8.onnx").length())
    }

    @Test
    fun aModelThatOnlyLacksTheDetectorIsNotDownloadedAgain() = runBlocking {
        val manager = manager()
        manager.putFiles(senseVoiceId)
        manager.refreshReadyModels()
        assertFalse(senseVoiceId in manager.readyModelIds.value)
        assertEquals(setOf(senseVoiceId), manager.needsDetectorIds.value)
        manager.putDetector()
        manager.refreshReadyModels()
        assertTrue(senseVoiceId in manager.readyModelIds.value)
        assertTrue(manager.needsDetectorIds.value.isEmpty())
    }

    @Test
    fun anUnfinishedDownloadIsOfferedAgainAndRubbishIsRemoved() {
        val models = File(context.filesDir, "models").apply { mkdirs() }
        File(models, "kroko_en_temp.archive").writeBytes(ByteArray(1_000))
        File(models, "kroko_en_temp.archive.etag").writeText("\"v1\"")
        File(models, "kroko_de_temp.archive").writeBytes(ByteArray(1_000)) // no version note: can't be continued
        File(models, "gone_model_temp.archive").writeBytes(ByteArray(1_000))
        val manager = manager()
        assertEquals(mapOf("kroko_en" to 1_000L), manager.installer.partialDownloads.value)
        assertEquals(setOf("kroko_en_temp.archive", "kroko_en_temp.archive.etag"), models.listFiles()!!.filter { it.isFile }.map { it.name }.toSet())
    }

    @Test
    fun modelsNoLongerOfferedKeepWorkingForThoseWhoHaveThem() = runBlocking {
        val manager = manager()
        manager.putFiles("zipformer_ko")
        assertTrue(manager.model("zipformer_ko").isRetired)
        val restarted = manager()
        assertTrue("zipformer_ko" in restarted.readyModelIds.value)
        restarted.choice.selectModel(restarted.model("zipformer_ko"))
        assertTrue(restarted.isSelectedModelReady())
        assertEquals(RecognitionMode.SPEED, restarted.choice.mode.value)
    }
}
