package com.example

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.asr.AsrModelConfig
import com.example.asr.AsrUtteranceEvent
import com.example.asr.EndpointSettings
import com.example.asr.ModelCatalog
import com.example.asr.ModelFeeding
import com.example.asr.OfflinePhraseRecognizer
import com.example.asr.PhraseSession
import com.example.asr.RecognizerLoader
import com.example.asr.RecognizerSession
import com.example.asr.SherpaPhraseModel
import com.example.asr.SpeechLines
import com.example.asr.StreamingSession
import com.example.asr.findModelFiles
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * One model on the phone at the speed of real speech, through the app's own code. Run by phone.py in a copy of the app
 * with another name. mode "raw": every piece alone, no help from the app. mode "app": as the app does it.
 */
class PhoneModelTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val arguments = InstrumentationRegistry.getArguments()

    private val parakeet = ModelCatalog.models.first { it.id == "parakeet_v3" }
    private val newModels = listOf(
        parakeet.copy(id = "redux_int4", encoderFilename = "encoder.int4.onnx", encoderWeightsFilename = ""),
        ModelCatalog.models.first { it.id == "gigaam_ru" }.copy(id = "gigaam_v4", spokenCodes = listOf("ru", "en")),
        ModelCatalog.models.first { it.id == "xasr_zh_en" }.copy(id = "xasr_960_zh_en")
    ) + listOf("hi", "ta", "te", "ml").map {
        parakeet.copy(id = "indic_$it", encoderFilename = "model.onnx", encoderWeightsFilename = "", decoderFilename = "", joinerFilename = "", hasPunctuation = false, feeding = ModelFeeding(hearAgainSec = 15f), feedingByLanguage = emptyMap())
    }

    @Test
    fun speech() {
        val model = (ModelCatalog.models + newModels).first { it.id == arguments.getString("model") }
        val language = arguments.getString("language")!!
        val isRaw = arguments.getString("mode") == "raw"
        val sound = read(File(FOLDER, "${arguments.getString("clip") ?: language}.wav"))

        val memoryBefore = Debug.getPss()
        val loadStarted = SystemClock.elapsedRealtime()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val lines = SpeechLines(scope) { language }.apply { useModel(model); joinSentencePieces = !isRaw; onCaptureStart() }
        val session = load(model, language, isRaw, lines)
        // The first recognition is part of loading: the library prepares itself then
        session.feed(FloatArray(CHUNK))
        val loadMs = SystemClock.elapsedRealtime() - loadStarted

        val started = SystemClock.elapsedRealtime()
        val finals = JSONArray()
        val firstWordsAt = mutableListOf<Long>()
        scope.launch {
            lines.utteranceFlow.collect { event ->
                val at = SystemClock.elapsedRealtime() - started
                if (event is AsrUtteranceEvent.Final) finals.put(JSONObject().put("at", at).put("text", event.text)) else firstWordsAt += at
            }
        }
        val cpuBefore = Process.getElapsedCpuTime()
        val heatBefore = batteryHeat()
        var memory = 0L
        session.onCaptureStart()
        for ((count, start) in (sound.indices step CHUNK).withIndex()) {
            session.feed(sound.copyOfRange(start, minOf(start + CHUNK, sound.size)))
            if (count % 50 == 0) memory = maxOf(memory, Debug.getPss())
            val ahead = (start + CHUNK) * 1000L / RATE - (SystemClock.elapsedRealtime() - started)
            if (ahead > 0) Thread.sleep(ahead)
        }
        session.finish()
        val cpuMs = Process.getElapsedCpuTime() - cpuBefore
        Thread.sleep(100)
        memory = maxOf(memory, Debug.getPss())
        scope.cancel()
        session.release()

        val result = JSONObject()
            .put("model", model.id).put("language", language).put("mode", arguments.getString("mode"))
            .put("seconds", sound.size / RATE).put("load_ms", loadMs).put("cpu_ms", cpuMs)
            .put("memory_mb", (memory - memoryBefore) / 1024)
            .put("heat_before", heatBefore).put("heat_after", batteryHeat())
            .put("thermal_status", context.getSystemService(PowerManager::class.java).currentThermalStatus)
            .put("drafts_at", JSONArray(firstWordsAt)).put("finals", finals)
        File(context.filesDir, "phone-${model.id}-$language-${arguments.getString("mode")}.json").writeText(result.toString())
    }

    private fun load(model: AsrModelConfig, language: String, isRaw: Boolean, lines: SpeechLines): RecognizerSession {
        val files = findModelFiles(model, File(FOLDER, model.id), File(FOLDER, "silero_vad.onnx")) ?: error("${model.id}: files missing")
        if (model.offlineFamily == null) {
            val endpoints = EndpointSettings()
            val used = if (isRaw) model.copy(replayTailSec = 0f) else model
            return StreamingSession(RecognizerLoader.streaming(files, endpoints.toConfig()), used, lines, endpoints.maxUtterance, { true }) { it() }
        }
        val recognizer = if (model.id.startsWith("indic_")) nemoCtc(files.encoderFile, files.tokensFile!!) else RecognizerLoader.wholePhrase(files, File(FOLDER, "tinyasr_vad.onnx"), language)
        val feeding = if (isRaw) ModelFeeding(hearAgainSec = 0f) else chosenFeeding() ?: model.feedingFor(language)
        val used = model.copy(feeding = feeding, feedingByLanguage = emptyMap())
        val phrases = OfflinePhraseRecognizer.create(used, RecognizerLoader.speechDetector(files.vadFile!!), recognizer, language) { it() }
        return PhraseSession(phrases, lines, {}, { throw it })
    }

    /** "again,earlier,silence" in seconds, to try other settings than the app's. */
    private fun chosenFeeding(): ModelFeeding? = arguments.getString("feeding")?.split(",")?.map { it.toFloat() }?.let { (again, earlier, silence) -> ModelFeeding(again, earlier, keepsEarlierSpeech = true, silenceAfterSec = silence) }

    private fun nemoCtc(model: File, tokens: File): SherpaPhraseModel {
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val config = OfflineModelConfig(nemo = OfflineNemoEncDecCtcModelConfig(model.absolutePath), tokens = tokens.absolutePath, numThreads = threads)
        return SherpaPhraseModel(OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = config)), timesLouder = 1f)
    }

    private fun batteryHeat(): Double =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0

    private fun read(file: File): FloatArray {
        val bytes = file.readBytes()
        val samples = ByteBuffer.wrap(bytes, WAV_HEADER, bytes.size - WAV_HEADER).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(samples.remaining()) { samples[it] / 32768f }
    }

    private companion object {
        const val FOLDER = "/data/local/tmp/livesub-models"
        const val RATE = 16_000
        const val CHUNK = 1_600
        const val WAV_HEADER = 44
    }
}
