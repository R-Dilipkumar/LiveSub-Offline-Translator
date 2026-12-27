package com.example

import com.example.asr.HelperModel
import com.example.asr.ModelStorage
import com.example.asr.ModelChoice
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.asr.SpeechText
import com.example.asr.LastExit
import com.example.asr.ModelCatalog
import com.example.asr.ModelManager
import com.example.asr.OfflineFamily
import com.example.asr.RecognitionMode
import com.example.translate.SupportedLanguage
import com.example.ui.languageHelp
import com.example.ui.understands
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.File

/** Whole-phrase ("about 1 second" latency) models: catalog, per-latency selection, file layout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccuracyModeTest {

    private lateinit var context: Context
    private lateinit var modelsDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        modelsDir = File(context.filesDir, "models")
        modelsDir.deleteRecursively()
        context.getSharedPreferences("asr_model_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun ModelManager.model(id: String) = ModelCatalog.models.first { it.id == id }

    private fun writeFile(file: File, bytes: Int) {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes))
    }

    private fun installVad(manager: ModelManager) = writeFile(manager.storage.fileOf(HelperModel.DETECTOR), 650_000)

    @Test
    fun phraseModelsAreConfiguredForTheOfflineEngine() {
        val manager = ModelManager(context)
        val phraseModels = ModelCatalog.modelsFor(RecognitionMode.ACCURACY)
        assertTrue(phraseModels.size >= 10)
        assertTrue(phraseModels.all { it.offlineFamily != null && it.downloadUrl.startsWith(ModelCatalog.RELEASE_URL) })
        assertEquals(phraseModels.size, phraseModels.map { it.id }.toSet().size)
        // Japanese is covered by SenseVoice (default, can be locked to Japanese) and Moonshine
        val senseVoice = manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        assertEquals(OfflineFamily.SENSE_VOICE, senseVoice.offlineFamily)
        assertTrue("ja" in senseVoice.languageHints)
        assertEquals(OfflineFamily.MOONSHINE, manager.model("moonshine_ja").offlineFamily)
        // Streaming models are untouched
        assertTrue(ModelCatalog.modelsFor(RecognitionMode.SPEED).all { it.offlineFamily == null })
    }

    @Test
    fun eachLatencyRemembersItsOwnModel() {
        val manager = ModelManager(context)
        assertEquals(RecognitionMode.SPEED, manager.choice.mode.value)
        assertEquals(ModelChoice.DEFAULT_MODEL_ID, manager.choice.selectedModel.value.id)

        manager.choice.setMode(RecognitionMode.ACCURACY)
        assertEquals(ModelChoice.DEFAULT_ACCURATE_MODEL_ID, manager.choice.selectedModel.value.id)

        // Picking a model of the other kind switches the latency to match
        manager.choice.setMode(RecognitionMode.SPEED)
        manager.choice.selectModel(manager.model("moonshine_ja"))
        assertEquals(RecognitionMode.ACCURACY, manager.choice.mode.value)

        manager.choice.setMode(RecognitionMode.SPEED)
        assertEquals(ModelChoice.DEFAULT_MODEL_ID, manager.choice.selectedModel.value.id)
        manager.choice.setMode(RecognitionMode.ACCURACY)
        assertEquals("moonshine_ja", manager.choice.selectedModel.value.id)

        // Survives a restart
        val again = ModelManager(context)
        assertEquals(RecognitionMode.ACCURACY, again.choice.mode.value)
        assertEquals("moonshine_ja", again.choice.selectedModel.value.id)
    }

    @Test
    fun senseVoiceIsReadyWithOneModelFileAndTheSpeechDetector() {
        val manager = ModelManager(context)
        val senseVoice = manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        val dir = manager.storage.directoryOf(senseVoice)
        writeFile(File(dir, "model.int8.onnx"), 1_200_000)
        writeFile(File(dir, "tokens.txt"), 1_000)
        writeFile(File(dir, "test_wavs/en.wav"), 5_000)

        // Without the speech detector the model can't find phrases, so it is not ready
        assertFalse(manager.storage.isInstalled(senseVoice))

        installVad(manager)
        val resolved = manager.storage.filesOf(senseVoice)
        assertNotNull(resolved)
        assertNull(resolved!!.decoderFile)
        assertNull(resolved.joinerFile)
        assertEquals(manager.storage.fileOf(HelperModel.DETECTOR).canonicalPath, resolved.vadFile!!.canonicalPath)

        // Unused archive files are removed, the loaded ones kept
        manager.storage.pruneUnusedFiles(senseVoice)
        assertFalse(File(dir, "test_wavs/en.wav").exists())
        assertTrue(File(dir, "model.int8.onnx").exists())
    }

    @Test
    fun moonshineUsesEncoderAndMergedDecoder() {
        val manager = ModelManager(context)
        installVad(manager)
        val moonshine = manager.model("moonshine_ja")
        val dir = manager.storage.directoryOf(moonshine)
        writeFile(File(dir, "encoder_model.ort"), 1_200_000)
        writeFile(File(dir, "tokens.txt"), 1_000)
        // Missing decoder: not ready
        assertFalse(manager.storage.isInstalled(moonshine))
        writeFile(File(dir, "decoder_model_merged.ort"), 1_200_000)
        val resolved = manager.storage.filesOf(moonshine)
        assertEquals("decoder_model_merged.ort", resolved!!.decoderFile!!.name)
        assertNull(resolved.joinerFile)
    }

    @Test
    fun speechDetectorFolderSurvivesTheRetiredModelCleanup() {
        val manager = ModelManager(context)
        installVad(manager)
        ModelManager(context).storage.removeRetiredFiles()
        assertTrue(manager.storage.isInstalled(HelperModel.DETECTOR))
    }

    private fun installFakeSenseVoice(manager: ModelManager): File {
        installVad(manager)
        val dir = manager.storage.directoryOf(manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID))
        writeFile(File(dir, "model.int8.onnx"), 1_200_000)
        writeFile(File(dir, "tokens.txt"), 1_000)
        return dir
    }

    @Test
    fun halfUnpackedModelIsNeverSeenAsInstalled() {
        val manager = ModelManager(context)
        installVad(manager)
        val senseVoice = manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        // Unpacking goes into a staging folder first
        val staging = File(modelsDir, "${ModelChoice.DEFAULT_ACCURATE_MODEL_ID}${ModelStorage.STAGING_SUFFIX}")
        writeFile(File(staging, "model.int8.onnx"), 1_200_000)
        writeFile(File(staging, "tokens.txt"), 1_000)
        assertFalse(manager.storage.isInstalled(senseVoice))

        // An install killed part-way is cleaned up on the next start
        ModelManager(context).storage.removeRetiredFiles()
        assertFalse(staging.exists())
    }

    @Test
    fun cantoneseSenseVoiceFromEarlierBuildIsRemoved() {
        // The 2025-09-09 SenseVoice (Cantonese-tuned) was installed as "sensevoice_small"
        val old = File(modelsDir, "sensevoice_small/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09")
        writeFile(File(old, "model.int8.onnx"), 1_200_000)
        ModelManager(context).storage.removeRetiredFiles()
        assertFalse(File(modelsDir, "sensevoice_small").exists())
        assertTrue(
            ModelManager(context).model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID).downloadUrl
                .endsWith("sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2")
        )
    }

    /** A manager whose start-up check (which also clears the crash marker) has finished. */
    private fun startedManager(): ModelManager = ModelManager(context).also { manager ->
        runBlocking { withTimeout(10_000) { manager.hasScannedModels.first { it } } }
    }

    @Test
    fun modelThatLoadedFineIsKept() {
        val manager = startedManager()
        val dir = installFakeSenseVoice(manager)
        manager.crashGuard.begin(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        manager.crashGuard.end(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        assertNull(manager.crashGuard.removeModelThatCrashed())
        assertTrue(manager.storage.isInstalled(manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)))
        assertTrue(dir.exists())
    }

    @Test
    fun modelThatCrashedTheAppWhileLoadingIsRemoved() {
        // Waits for the start-up check, so it can't take the crash marker first
        val manager = startedManager()
        val dir = installFakeSenseVoice(manager)
        // The app died inside the native load: the marker was never cleared
        manager.crashGuard.begin(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        manager.crashGuard.removeModelThatCrashed { LastExit.CRASHED }
        assertFalse(dir.exists())
        assertFalse(manager.storage.isInstalled(manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)))
        // Only once: the marker is gone
        assertNull(manager.crashGuard.removeModelThatCrashed())
    }

    @Test
    fun speechDetectorThatCrashedIsRemovedButTheModelIsKept() {
        val manager = startedManager()
        val dir = installFakeSenseVoice(manager)
        manager.crashGuard.begin(HelperModel.DETECTOR.folder)
        assertNull(manager.crashGuard.removeModelThatCrashed { LastExit.CRASHED })
        assertFalse(manager.storage.fileOf(HelperModel.DETECTOR).exists())
        assertTrue(dir.exists())
    }

    @Test
    fun noiseRemoverCrashTurnsItOffAndKeepsTheSpeechModel() {
        val manager = startedManager()
        val dir = installFakeSenseVoice(manager)
        manager.crashGuard.begin(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        manager.crashGuard.begin(HelperModel.DENOISER.folder)
        assertNull(manager.crashGuard.removeModelThatCrashed { LastExit.CRASHED })
        assertTrue(dir.exists())
        assertFalse(manager.crashGuard.isDenoiserAllowed())
    }

    @Test
    fun modelIsKeptWhenTheAppStoppedForAnotherReasonWhileLoading() {
        val manager = startedManager()
        val dir = installFakeSenseVoice(manager)
        manager.crashGuard.begin(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        assertNull(manager.crashGuard.removeModelThatCrashed { LastExit.ORDINARY })
        assertTrue(dir.exists())
        assertTrue(manager.storage.isInstalled(manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)))
    }

    @Test
    fun withoutAnExitReasonAModelIsRemovedOnlyAfterTwoStoppedLoads() {
        val manager = startedManager()
        val dir = installFakeSenseVoice(manager)
        manager.crashGuard.begin(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        assertNull(manager.crashGuard.removeModelThatCrashed { LastExit.UNKNOWN })
        assertTrue(dir.exists())
        manager.crashGuard.begin(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        assertEquals(ModelChoice.DEFAULT_ACCURATE_MODEL_ID, manager.crashGuard.removeModelThatCrashed { LastExit.UNKNOWN }?.id)
        assertFalse(dir.exists())
    }

    @Test
    fun eachLatencyShowsItsOwnModel() {
        val manager = ModelManager(context)
        manager.choice.selectModel(manager.model("moonshine_ja"))
        assertEquals("moonshine_ja", manager.choice.chosenModelIds.value[RecognitionMode.ACCURACY])
        assertEquals(ModelChoice.DEFAULT_MODEL_ID, manager.choice.chosenModelIds.value[RecognitionMode.SPEED])
        // Switching latency keeps both choices
        manager.choice.setMode(RecognitionMode.SPEED)
        assertEquals("moonshine_ja", manager.choice.chosenModelIds.value[RecognitionMode.ACCURACY])
    }

    @Test
    fun spokenLanguageHelpMatchesWhatTheModelCanDo() {
        val manager = ModelManager(context)
        val japanese = SupportedLanguage("ja", "Japanese")
        val english = SupportedLanguage("en", "English")
        val auto = SupportedLanguage("auto", "Auto-Detect", isAutoDetect = true)

        // A Japanese-only model can't hear English
        assertTrue(languageHelp(english, manager.model("moonshine_ja")).contains("doesn't work for English"))
        assertEquals("Made for Japanese.", languageHelp(japanese, manager.model("moonshine_ja")))
        // SenseVoice is locked to the chosen language
        val senseVoice = manager.model(ModelChoice.DEFAULT_ACCURATE_MODEL_ID)
        assertTrue(languageHelp(japanese, senseVoice).contains("only"))
        // Already told its language: a change waits for the next Start
        assertTrue(languageHelp(english, senseVoice, changeWaitsForStart = true).contains("Stop, then Start"))
        // The multilingual streaming model can't be locked
        val streaming = manager.model(ModelChoice.DEFAULT_MODEL_ID)
        assertTrue(languageHelp(japanese, streaming).contains("Can't be told"))
        assertTrue(languageHelp(auto, streaming).contains("by itself"))
        assertEquals(false, manager.model("moonshine_ja").understands("en"))
    }

    @Test
    fun strayBreaksInsideJapaneseWordsAreRemoved() {
        // Seen on the phone with SenseVoice
        assertEquals("ありがとうございます。", SpeechText.tidyJapanese("ありがとうござ。います。"))
        assertEquals("どこで乗りますか？", SpeechText.tidyJapanese("どこで乗りま すか？"))
        assertEquals("行きました。", SpeechText.tidyJapanese("行き。ました。"))
        assertEquals("付近で爆発しました。", SpeechText.tidyJapanese("付近で爆発しま？した。"))
        assertEquals("分かりません。", SpeechText.tidyJapanese("分かりま。せん。"))
        // Real sentence breaks stay
        assertEquals("そのまま。したがって", SpeechText.tidyJapanese("そのまま。したがって"))
        assertEquals("お姉さま。したいです。", SpeechText.tidyJapanese("お姉さま。したいです。"))
        assertEquals("はい。います。", SpeechText.tidyJapanese("はい。います。"))
        assertEquals("そうです。ですから", SpeechText.tidyJapanese("そうです。ですから"))
        // Spaces between Latin words stay
        assertEquals("Thank you. See you", SpeechText.tidyJapanese("Thank you. See you"))
        assertEquals("駅 station", SpeechText.tidyJapanese("駅 station"))
    }

    @Test
    fun heardLanguageTagsAreNormalized() {
        assertEquals("ja", SpeechText.normalizeLanguageTag("<|ja|>"))
        assertEquals("en", SpeechText.normalizeLanguageTag("en"))
        assertEquals("zh", SpeechText.normalizeLanguageTag("<|yue|>"))
        assertNull(SpeechText.normalizeLanguageTag("<|nospeech|>"))
        assertNull(SpeechText.normalizeLanguageTag(""))
    }

    @Test
    fun whisperHallucinationsAreRecognized() {
        assertTrue(SpeechText.isWhisperHallucination("ご視聴ありがとうございました"))
        assertTrue(SpeechText.isWhisperHallucination("Thank you for watching!"))
        assertTrue(SpeechText.isWhisperHallucination("♪ ♪ ♪"))
        assertFalse(SpeechText.isWhisperHallucination("駅はどこですか"))
        assertFalse(SpeechText.isWhisperHallucination("Thank you very much for your help today, it meant a lot to all of us."))
    }
}
