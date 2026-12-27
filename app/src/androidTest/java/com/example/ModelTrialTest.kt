package com.example

import android.content.Context
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.asr.ModelTrial
import com.example.asr.TrialRequest
import com.example.asr.TrialResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

/**
 * The real speech library on real and damaged model files. Changes nothing outside its own work
 * folder, so it may run on a phone (with adb, not Gradle, which removes the app afterwards).
 * Skipped unless two models are there: unpacked into /data/local/tmp/livesub-models/kroko_en and .../moonshine_es, and
 * silero_vad.onnx beside them.
 */
@RunWith(AndroidJUnit4::class)
class ModelTrialTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val pushed = File("/data/local/tmp/livesub-models")
    private val work = File(context.filesDir, "trial-test")
    private val vad = File(pushed, "silero_vad.onnx")

    @Before
    fun setUp() {
        assumeTrue("No test models on this device", vad.canRead())
        work.deleteRecursively()
    }

    @After
    fun tearDown() {
        work.deleteRecursively()
    }

    private fun copyOf(id: String): File =
        File(work, id).also { File(pushed, id).copyRecursively(it) }

    private fun tryOut(id: String, directory: File, detector: File = vad): TrialResult =
        runBlocking { ModelTrial(context).run(TrialRequest(id, directory, detector)) }

    @Test
    fun goodModelsOfBothKindsWork() {
        assertEquals(TrialResult.WORKS, tryOut("kroko_en", copyOf("kroko_en")))
        assertEquals(TrialResult.WORKS, tryOut("moonshine_es", copyOf("moonshine_es")))
    }

    @Test
    fun aModelWithDamagedBytesIsBrokenAndTheAppGoesOn() {
        val pid = Process.myPid()
        val directory = copyOf("kroko_en")
        RandomAccessFile(File(directory, "encoder.onnx"), "rw").use { it.seek(0); it.write(ByteArray(4_000_000) { 7 }) }
        assertEquals(TrialResult.BROKEN, tryOut("kroko_en", directory))
        assertEquals(pid, Process.myPid())
        assertEquals("a good one still works after it", TrialResult.WORKS, tryOut("moonshine_es", copyOf("moonshine_es")))
    }

    @Test
    fun aModelCutOffHalfwayIsBroken() {
        val directory = copyOf("moonshine_es")
        RandomAccessFile(File(directory, "decoder_model_merged.ort"), "rw").use { it.setLength(it.length() / 2) }
        assertEquals(TrialResult.BROKEN, tryOut("moonshine_es", directory))
    }

    @Test
    fun aFileOfAnotherModelIsBroken() {
        val directory = copyOf("moonshine_es")
        File(pushed, "kroko_en/encoder.onnx").copyTo(File(directory, "encoder_model.ort"), overwrite = true)
        assertEquals(TrialResult.BROKEN, tryOut("moonshine_es", directory))
    }

    @Test
    fun aMissingFileIsBroken() {
        val directory = copyOf("kroko_en")
        File(directory, "joiner.onnx").delete()
        assertEquals(TrialResult.BROKEN, tryOut("kroko_en", directory))
    }
}
