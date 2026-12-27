package com.example.asr

import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import org.vosk.Model as VoskNativeModel
import org.vosk.Recognizer as VoskNativeRecognizer
import java.io.File

/**
 * Loads models into the native speech library. A bad file makes that library end the whole
 * process, which can't be caught here: the app only calls this for models that
 * passed ModelTrial, or that worked with this same library before trials existed (see TrialRecords).
 */
object RecognizerLoader {
    private const val SAMPLE_RATE = 16000

    // The detector works on fixed 512-sample windows
    const val VAD_WINDOW = 512
    // Speech detector tuning for subtitles: a pause of 0.5 s ends a phrase (short breaths
    // inside a sentence don't). Long non-stop speech is cut into pieces by OfflinePhraseRecognizer.
    private const val VAD_MIN_SILENCE_SEC = 0.5f
    const val VAD_MIN_SPEECH_SEC = 0.25f
    private const val VAD_MAX_SPEECH_SEC = 8f

    fun speechDetector(file: File) = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = file.absolutePath,
                threshold = 0.5f,
                minSilenceDuration = VAD_MIN_SILENCE_SEC,
                minSpeechDuration = VAD_MIN_SPEECH_SEC,
                windowSize = VAD_WINDOW,
                maxSpeechDuration = VAD_MAX_SPEECH_SEC
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
            provider = "cpu"
        )
    )

    fun vosk(directory: File): Pair<VoskNativeModel, VoskNativeRecognizer> {
        val model = VoskNativeModel(directory.absolutePath)
        try {
            return model to VoskNativeRecognizer(model, SAMPLE_RATE.toFloat()).apply {
                setWords(false)
                setMaxAlternatives(0)
            }
        } catch (t: Throwable) {
            model.close()
            throw t
        }
    }

    fun streaming(files: ResolvedModelFiles, endpoints: EndpointConfig) = OnlineRecognizer(
        // Absolute file paths, so no asset manager
        config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = files.encoderFile.absolutePath,
                    decoder = files.decoderFile!!.absolutePath,
                    joiner = files.joinerFile!!.absolutePath
                ),
                tokens = files.tokensFile.absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu",
                modelType = files.model.modelType
            ),
            endpointConfig = endpoints,
            enableEndpoint = true,
            decodingMethod = "greedy_search"
        )
    )

    /**
     * [languageHint] locks SenseVoice and Whisper to one spoken language (two-letter code); null
     * lets them detect it.
     */
    fun wholePhrase(files: ResolvedModelFiles, languageHint: String?) = OfflineRecognizer(
        config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = wholePhraseConfig(files, languageHint),
            decodingMethod = "greedy_search"
        )
    )

    private fun wholePhraseConfig(files: ResolvedModelFiles, languageHint: String?): OfflineModelConfig {
        val model = files.model
        val family = model.offlineFamily ?: error("${model.id} is not an Accuracy-mode model")
        // Moonshine and Whisper split characters into byte pieces; the safe token list keeps
        // those from crashing the library (see JniSafeTokens)
        val tokens = when (family) {
            OfflineFamily.MOONSHINE, OfflineFamily.WHISPER -> JniSafeTokens.safeTokensFile(files.tokensFile)
            else -> files.tokensFile
        }.absolutePath
        // A phrase is decoded in one go, so more cores finish it sooner (Whisper needs them)
        val numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val config = OfflineModelConfig(tokens = tokens, numThreads = numThreads)
        when (family) {
            OfflineFamily.SENSE_VOICE -> config.senseVoice = OfflineSenseVoiceModelConfig(
                model = files.encoderFile.absolutePath,
                language = languageHint?.takeIf { it in model.languageHints } ?: "auto",
                // Numbers and punctuation written out properly ("3番線" instead of "さんばんせん")
                useInverseTextNormalization = true
            )
            OfflineFamily.WHISPER -> config.whisper = OfflineWhisperModelConfig(
                encoder = files.encoderFile.absolutePath,
                decoder = files.decoderFile!!.absolutePath,
                // Blank = detect the language. Only a language Whisper knows: an unknown
                // one can make the native library exit the app
                language = languageHint?.takeIf { it in ModelCatalog.WHISPER_LANGUAGE_CODES }.orEmpty(),
                task = "transcribe"
            )
            OfflineFamily.MOONSHINE -> config.moonshine = OfflineMoonshineModelConfig(
                encoder = files.encoderFile.absolutePath,
                mergedDecoder = files.decoderFile!!.absolutePath
            )
            OfflineFamily.OMNILINGUAL -> config.omnilingual = OfflineOmnilingualAsrCtcModelConfig(model = files.encoderFile.absolutePath)
            OfflineFamily.TRANSDUCER -> config.transducer = OfflineTransducerModelConfig(
                encoder = files.encoderFile.absolutePath,
                decoder = files.decoderFile!!.absolutePath,
                joiner = files.joinerFile!!.absolutePath
            )
        }
        if (family == OfflineFamily.TRANSDUCER) config.modelType = model.modelType
        return config
    }
}
