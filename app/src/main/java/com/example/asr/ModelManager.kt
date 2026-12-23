package com.example.asr

import android.content.Context
import android.os.StatFs
import android.util.Log
import com.example.AppErrors
import com.example.BuildConfig
import com.example.ErrorKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.translate.languageDisplayName
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Speed: streaming models that show words while they are spoken.
 * Accuracy: whole-phrase models that wait for the end of a phrase, then recognize it at once.
 */
enum class RecognitionMode { SPEED, ACCURACY }

/** How an Accuracy-mode model is loaded (which sherpa-onnx offline model config it uses). */
enum class OfflineFamily { SENSE_VOICE, WHISPER, MOONSHINE, TRANSDUCER, OMNILINGUAL }

/**
 * A speech recognition model for Sherpa-ONNX.
 *
 * totalSizeBytes is the exact archive size on the server (what the download shows).
 * The file names match the files inside the archive; a blank name means the model has no such
 * file (SenseVoice is a single model file, Whisper and Moonshine have no joiner). For Moonshine,
 * encoder/decoder are encoder_model.ort and decoder_model_merged.ort. memoryMb is roughly the
 * size of the loaded files, which is about what the model takes in RAM.
 */
data class AsrModelConfig(
    val id: String,
    val name: String,
    // Main language code ("multi" for the multilingual model)
    val languageCode: String,
    // Languages it hears well enough for subtitles (two-letter translator codes). Only these are
    // offered. Checked on 15 real recordings each, cut into short pieces exactly like the app does: at
    // most a quarter of the letters wrong. "Supported" in a model's own description isn't enough.
    val spokenCodes: List<String>,
    val description: String,
    val downloadUrl: String,
    val totalSizeBytes: Long,
    val memoryMb: Int,
    val encoderFilename: String,
    val decoderFilename: String,
    val joinerFilename: String,
    val tokensFilename: String = "tokens.txt",
    val isMultilingual: Boolean = false,
    // Output includes punctuation and capital letters (better subtitles and translation)
    val hasPunctuation: Boolean = false,
    val license: String = "Apache-2.0",
    // Sherpa-ONNX transducer type. Empty means sherpa-onnx reads the "model_type" entry from the
    // encoder's ONNX metadata, which every model here carries.
    val modelType: String = "",
    val mode: RecognitionMode = RecognitionMode.SPEED,
    // Set for Accuracy-mode models
    val offlineFamily: OfflineFamily? = null,
    // Spoken-language codes the model can be locked to (SenseVoice, Whisper); empty if it can't
    val languageHints: List<String> = emptyList(),
    // Streaming: audio from just before a restart that is fed again to the fresh stream, because
    // the decoder hadn't used it yet. Without it, words after a pause were cut (letters wrong
    // 9.8% -> 3.8% in German, 8.4% -> 4.3% in English). The multilingual model gets worse with it.
    val replayTailSec: Float = 0f,
    // Whole-phrase models that hear many languages can lose track of the language on short pieces.
    // For these languages each piece gets some earlier speech as context (see SpeechContext).
    // Measured per language: it helps small languages a lot and hurts big ones.
    val contextCodes: Set<String> = emptySet(),
    // No longer offered, because it hears too badly; still works for people who have it
    val isRetired: Boolean = false,
    // The model writes only capital letters, which read badly and translate badly
    val writesUpperCase: Boolean = false
) {
    /** Languages it recognizes, for display. */
    val languages: List<String>
        get() = spokenCodes.map { languageDisplayName(it) } + if (offlineFamily == OfflineFamily.SENSE_VOICE) listOf("Cantonese") else emptyList()

    /** The files of the archive that are loaded; everything else in it is skipped. */
    val fileNames: Set<String>
        get() = setOf(encoderFilename, decoderFilename, joinerFilename, tokensFilename).filter { it.isNotBlank() }.toSet()
}

/** What to tell the user about a failed model download. [canContinue]: part of it was kept. */
fun downloadErrorMessage(error: Throwable, canContinue: Boolean): String {
    val next = if (canContinue) "What was downloaded is kept: tap Continue." else "Try again."
    return when {
        error.isStorageFull() -> "The phone's storage is full. Free some space, then try again."
        error is java.net.UnknownHostException || error is java.net.ConnectException || error is java.net.NoRouteToHostException ->
            "No internet connection. $next"
        error is HttpStatusException && error.code == 404 -> "This model is no longer on the server. Check for an app update."
        error is HttpStatusException -> "The download server answered with an error (${error.code}). Try again later."
        error is IOException -> "The connection was lost. $next"
        else -> "Something went wrong (${error.localizedMessage ?: error.javaClass.simpleName}). $next"
    }
}

sealed class ModelDownloadState {
    object NotDownloaded : ModelDownloadState()
    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progress: Float,
        // The connection was lost; it tries again by itself
        val isWaiting: Boolean = false
    ) : ModelDownloadState()
    data class Extracting(val currentFile: String = "", val progress: Float = 0f) : ModelDownloadState()
    data class Ready(val modelDir: File) : ModelDownloadState()
    data class Error(val errorMsg: String) : ModelDownloadState()
}

class ModelManager(private val context: Context) {

    private val TAG = "ModelManager"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // One streaming model per language: the most accurate streaming Zipformer published for it
    // (k2-fsa/sherpa-onnx "asr-models" release, checked 2026-10-13), plus one multilingual model.
    // Japanese, Thai, Vietnamese, Arabic and Indonesian have no dedicated streaming Zipformer;
    // the multilingual model covers them.
    val availableModels: List<AsrModelConfig> = listOf(
        AsrModelConfig(
            id = "zipformer_multilingual_universal",
            name = "Multilingual",
            languageCode = "multi",
            spokenCodes = listOf("ja", "zh", "en", "ru", "ar", "th", "vi", "id"),
            description = "One model for 8 languages, switches automatically. The only streaming Zipformer that covers Japanese. PengChengStarling, 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10.tar.bz2",
            totalSizeBytes = 259_067_783L,
            memoryMb = 340,
            encoderFilename = "encoder-epoch-75-avg-11-chunk-16-left-128.int8.onnx",
            decoderFilename = "decoder-epoch-75-avg-11-chunk-16-left-128.onnx",
            joinerFilename = "joiner-epoch-75-avg-11-chunk-16-left-128.int8.onnx",
            isMultilingual = true,
            writesUpperCase = true
        ),
        AsrModelConfig(
            id = "kroko_en",
            name = "Kroko English",
            languageCode = "en",
            spokenCodes = listOf("en"),
            description = "Kroko community model trained on real-world speech, with punctuation and capitals. 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06.tar.bz2",
            totalSizeBytes = 57_267_600L,
            memoryMb = 70,
            encoderFilename = "encoder.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.onnx",
            hasPunctuation = true,
            license = "CC-BY-SA (Kroko community)",
            replayTailSec = STREAM_REPLAY_SEC
        ),
        AsrModelConfig(
            id = "xasr_zh_en",
            name = "X-ASR Chinese",
            languageCode = "zh",
            spokenCodes = listOf("zh", "en"),
            description = "X-ASR, trained on about 1 million hours. Handles Chinese with English mixed in, with punctuation. 2026.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05.tar.bz2",
            totalSizeBytes = 133_895_136L,
            memoryMb = 160,
            encoderFilename = "encoder.int8.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.int8.onnx",
            hasPunctuation = true,
            replayTailSec = STREAM_REPLAY_SEC
        ),
        AsrModelConfig(
            id = "zipformer_ko",
            name = "Zipformer Korean",
            languageCode = "ko",
            spokenCodes = listOf("ko"),
            description = "Misses whole sentences in our tests. SenseVoice hears Korean far better.",
            isRetired = true,
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-korean-2024-06-16.tar.bz2",
            totalSizeBytes = 418_218_652L,
            memoryMb = 135,
            encoderFilename = "encoder-epoch-99-avg-1.int8.onnx",
            decoderFilename = "decoder-epoch-99-avg-1.onnx",
            joinerFilename = "joiner-epoch-99-avg-1.int8.onnx"
        ),
        AsrModelConfig(
            id = "kroko_es",
            name = "Kroko Spanish",
            languageCode = "es",
            spokenCodes = listOf("es"),
            description = "Kroko community model trained on real-world speech, with punctuation and capitals. 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-es-kroko-2025-08-06.tar.bz2",
            totalSizeBytes = 124_394_665L,
            memoryMb = 150,
            encoderFilename = "encoder.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.onnx",
            hasPunctuation = true,
            license = "CC-BY-SA (Kroko community)",
            replayTailSec = STREAM_REPLAY_SEC
        ),
        AsrModelConfig(
            id = "kroko_fr",
            name = "Kroko French",
            languageCode = "fr",
            spokenCodes = listOf("fr"),
            description = "Kroko community model trained on real-world speech, with punctuation and capitals. 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06.tar.bz2",
            totalSizeBytes = 57_220_361L,
            memoryMb = 70,
            encoderFilename = "encoder.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.onnx",
            hasPunctuation = true,
            license = "CC-BY-SA (Kroko community)",
            replayTailSec = STREAM_REPLAY_SEC
        ),
        AsrModelConfig(
            id = "kroko_de",
            name = "Kroko German",
            languageCode = "de",
            spokenCodes = listOf("de"),
            description = "Kroko community model trained on real-world speech, with punctuation and capitals. 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06.tar.bz2",
            totalSizeBytes = 57_565_698L,
            memoryMb = 70,
            encoderFilename = "encoder.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.onnx",
            hasPunctuation = true,
            license = "CC-BY-SA (Kroko community)",
            replayTailSec = STREAM_REPLAY_SEC
        ),
        AsrModelConfig(
            id = "vosk_ru",
            name = "Vosk Russian",
            languageCode = "ru",
            spokenCodes = listOf("ru"),
            description = "Vosk Russian streaming model (full precision). 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-small-ru-vosk-2025-08-16.tar.bz2",
            totalSizeBytes = 89_653_224L,
            memoryMb = 90,
            encoderFilename = "encoder.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.onnx",
            replayTailSec = STREAM_REPLAY_SEC
        ),
        AsrModelConfig(
            id = "zipformer_bn",
            name = "Vosk Bengali",
            languageCode = "bn",
            spokenCodes = listOf("bn"),
            description = "Vosk Bengali streaming model. 2026.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-bn-vosk-2026-02-09.tar.bz2",
            totalSizeBytes = 87_289_525L,
            memoryMb = 90,
            encoderFilename = "encoder.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.onnx",
            replayTailSec = STREAM_REPLAY_SEC
        ),
        // ---- Accuracy mode: whole-phrase (offline) models ----
        // The speech detector cuts audio into phrases; each phrase is recognized at once.
        // Slower to appear than streaming, but much more accurate, with punctuation.
        AsrModelConfig(
            // The original 2024-07-17 release. Not the 2025-09-09 one: that was retrained on
            // Cantonese, has no punctuation, and writes Japanese speech as Chinese characters.
            // (New id, so an installed 2025 copy is removed as a retired model.)
            id = "sensevoice",
            name = "SenseVoice",
            languageCode = "multi",
            spokenCodes = listOf("ja", "zh", "en", "ko"),
            description = "Alibaba SenseVoice Small. Very accurate for Japanese and Chinese, adds punctuation, tells languages apart by sound and ignores music and laughter. Best choice for anime and dramas. 2024.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
            totalSizeBytes = 163_002_883L,
            memoryMb = 240,
            encoderFilename = "model.int8.onnx",
            decoderFilename = "",
            joinerFilename = "",
            isMultilingual = true,
            hasPunctuation = true,
            license = "FunASR model license",
            mode = RecognitionMode.ACCURACY,
            offlineFamily = OfflineFamily.SENSE_VOICE,
            languageHints = listOf("ja", "zh", "en", "ko")
        ),
        moonshine("ja", "Japanese", 104_162_109L, 140).copy(
            description = "Gets over a quarter of the text wrong in our tests. SenseVoice hears Japanese far better.",
            isRetired = true
        ),
        moonshine("en", "English", 111_266_225L, 140),
        moonshine("zh", "Chinese", 99_905_420L, 140).copy(
            description = "Often repeats made-up text in our tests. SenseVoice hears Chinese far better.",
            isRetired = true
        ),
        moonshine("es", "Spanish", 50_846_902L, 65),
        moonshine("ar", "Arabic", 119_143_068L, 140),
        moonshine("vi", "Vietnamese", 106_719_129L, 140),
        moonshine("uk", "Ukrainian", 111_037_143L, 140),
        moonshine("ko", "Korean", 49_153_415L, 71, size = "tiny"),
        AsrModelConfig(
            id = "parakeet_v3",
            name = "Parakeet v3 (European)",
            languageCode = "multi",
            spokenCodes = listOf(
                "en", "es", "fr", "de", "it", "pt", "ru", "uk", "pl", "nl", "bg", "hr", "cs", "da", "et",
                "fi", "el", "hu", "lv", "lt", "mt", "ro", "sk", "sv"
            ),
            contextCodes = setOf("da", "el", "lv", "lt", "mt", "ro", "sk", "sv", "uk", "cs", "et"),
            description = "NVIDIA Parakeet TDT 0.6B v3. The most accurate choice for most European languages, with punctuation and capitals. Large: needs a recent phone. 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            totalSizeBytes = 488_251_891L,
            memoryMb = 670,
            encoderFilename = "encoder.int8.onnx",
            decoderFilename = "decoder.int8.onnx",
            joinerFilename = "joiner.int8.onnx",
            isMultilingual = true,
            hasPunctuation = true,
            license = "CC-BY-4.0",
            modelType = "nemo_transducer",
            mode = RecognitionMode.ACCURACY,
            offlineFamily = OfflineFamily.TRANSDUCER
        ),
        AsrModelConfig(
            id = "gigaam_ru",
            name = "GigaAM v3 (Russian)",
            languageCode = "ru",
            spokenCodes = listOf("ru"),
            description = "Sber GigaAM v3 with punctuation. The most accurate open Russian model. 2025.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-nemo-transducer-punct-giga-am-v3-russian-2025-12-16.tar.bz2",
            totalSizeBytes = 170_197_019L,
            memoryMb = 232,
            encoderFilename = "encoder.int8.onnx",
            decoderFilename = "decoder.onnx",
            joinerFilename = "joiner.onnx",
            hasPunctuation = true,
            license = "MIT",
            modelType = "nemo_transducer",
            mode = RecognitionMode.ACCURACY,
            offlineFamily = OfflineFamily.TRANSDUCER
        ),
        AsrModelConfig(
            id = "omnilingual",
            name = "Omnilingual",
            languageCode = "multi",
            spokenCodes = listOf(
                "hi", "ta", "te", "bn", "mr", "gu", "kn", "ar", "fa", "he", "tr", "id", "ms", "tl", "vi", "th", "sw",
                "ka", "sq", "mk", "bg", "hr", "be", "ca", "gl", "no", "is", "af", "cy", "eo", "ko", "en", "es",
                "fr", "de", "it", "pt", "nl", "pl", "ro", "ru", "uk", "cs", "sk", "sl", "da", "sv", "fi", "et",
                "lv", "lt", "el", "hu", "mt"
            ),
            description = "Meta Omnilingual ASR, 300M. The only model here for Hindi, Telugu, Persian, Hebrew, Swahili and many others. It writes no punctuation and spells out numbers, so subtitles are rougher. 2026.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-v2-int8-2026-02-05.tar.bz2",
            totalSizeBytes = 292_313_120L,
            memoryMb = 370,
            encoderFilename = "model.int8.onnx",
            decoderFilename = "",
            joinerFilename = "",
            isMultilingual = true,
            mode = RecognitionMode.ACCURACY,
            offlineFamily = OfflineFamily.OMNILINGUAL
        ),
        AsrModelConfig(
            id = "whisper_base",
            name = "Whisper Base",
            languageCode = "multi",
            spokenCodes = listOf(
                "en", "es", "pt", "it", "ru", "de", "tr", "id", "fr", "tl", "nl", "fi"
            ),
            description = "OpenAI Whisper Base, with punctuation. Pick the spoken language for best results. Can invent text during music. 2022.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-whisper-base.tar.bz2",
            totalSizeBytes = 207_557_382L,
            memoryMb = 160,
            encoderFilename = "base-encoder.int8.onnx",
            decoderFilename = "base-decoder.int8.onnx",
            joinerFilename = "",
            tokensFilename = "base-tokens.txt",
            isMultilingual = true,
            hasPunctuation = true,
            license = "MIT",
            mode = RecognitionMode.ACCURACY,
            offlineFamily = OfflineFamily.WHISPER,
            languageHints = WHISPER_ANY_LANGUAGE
        ),
        AsrModelConfig(
            id = "whisper_small",
            name = "Whisper Small",
            languageCode = "multi",
            // Too slow to test like the others: languages with at most 25% word errors in OpenAI's paper
            spokenCodes = listOf(
                "en", "es", "it", "pt", "de", "ru", "ja", "pl", "fr", "tr", "ca", "id", "nl", "ms", "uk",
                "ko", "sv", "zh", "vi", "th", "fi", "no"
            ),
            description = "OpenAI Whisper Small. More accurate than Base, but about three times slower: on many phones it can't keep up with live speech, so subtitles lag. Try Base first. 2022.",
            downloadUrl = "$RELEASE_URL/sherpa-onnx-whisper-small.tar.bz2",
            totalSizeBytes = 639_387_718L,
            memoryMb = 375,
            encoderFilename = "small-encoder.int8.onnx",
            decoderFilename = "small-decoder.int8.onnx",
            joinerFilename = "",
            tokensFilename = "small-tokens.txt",
            isMultilingual = true,
            hasPunctuation = true,
            license = "MIT",
            mode = RecognitionMode.ACCURACY,
            offlineFamily = OfflineFamily.WHISPER,
            languageHints = WHISPER_ANY_LANGUAGE
        )
    )

    /** Useful Moonshine v2 (2026) single-language models: same file layout for every language. */
    private fun moonshine(code: String, language: String, archiveBytes: Long, memoryMb: Int, size: String = "base") = AsrModelConfig(
        id = "moonshine_$code",
        name = "Moonshine ($language)",
        languageCode = code,
        spokenCodes = listOf(code),
        description = "Useful Sensors Moonshine v2 $size, trained only on $language. Small and quick, with punctuation. 2026.",
        downloadUrl = "$RELEASE_URL/sherpa-onnx-moonshine-$size-$code-quantized-2026-02-27.tar.bz2",
        totalSizeBytes = archiveBytes,
        memoryMb = memoryMb,
        encoderFilename = "encoder_model.ort",
        decoderFilename = "decoder_model_merged.ort",
        joinerFilename = "",
        hasPunctuation = true,
        license = "Moonshine Community License",
        mode = RecognitionMode.ACCURACY,
        offlineFamily = OfflineFamily.MOONSHINE
    )

    companion object {
        // Official sherpa-onnx model release (GitHub)
        const val RELEASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"

        private const val STREAM_REPLAY_SEC = 0.4f

        // Default selection on a fresh install
        const val DEFAULT_MODEL_ID = "zipformer_multilingual_universal"
        const val DEFAULT_ACCURATE_MODEL_ID = "sensevoice"

        // Whisper can be locked to any language code it knows; this marker means "any"
        val WHISPER_ANY_LANGUAGE = listOf("*")

        // The languages Whisper knows (its two-letter codes). Some ML Kit languages, like Irish
        // (ga) and Esperanto (eo), are not among them.
        val WHISPER_LANGUAGE_CODES = setOf(
            "en", "zh", "de", "es", "ru", "ko", "fr", "ja", "pt", "tr", "pl", "ca", "nl", "ar", "sv",
            "it", "id", "hi", "fi", "vi", "he", "uk", "el", "ms", "cs", "ro", "da", "hu", "ta", "no",
            "th", "ur", "hr", "bg", "lt", "la", "mi", "ml", "cy", "sk", "te", "fa", "lv", "bn", "sr",
            "az", "sl", "kn", "et", "mk", "br", "eu", "is", "hy", "ne", "mn", "bs", "kk", "sq", "sw",
            "gl", "mr", "pa", "si", "km", "sn", "yo", "so", "af", "oc", "ka", "be", "tg", "sd", "gu",
            "am", "yi", "lo", "uz", "fo", "ht", "ps", "tk", "nn", "mt", "sa", "lb", "my", "bo", "tl",
            "mg", "as", "tt", "haw", "ln", "ha", "ba", "jw", "su"
        )

        // Silero speech detector used by Accuracy mode, stored in models/<VAD_DIR>/
        const val VAD_DIR = "_vad"
        const val VAD_FILENAME = "silero_vad.onnx"
        const val VAD_URL = "$RELEASE_URL/silero_vad.onnx"
        const val VAD_SHA256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

        // Noise remover (GTCRN speech enhancement, 0.5 MB) that cleans audio before speech
        // recognition, stored in models/<DENOISER_DIR>/. The checksum is from the release's
        // checksum.txt: a damaged model can abort the app in native code, so only the exact
        // published file is installed.
        const val DENOISER_DIR = "_denoiser"
        const val DENOISER_FILENAME = "gtcrn_simple.onnx"
        const val DENOISER_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx"
        const val DENOISER_SHA256 = "e77603ac0c23dac3227dd2d7135b3a585cbee2679048aecfa886657d3ae1b534"
        private const val DENOISER_MIN_BYTES = 400_000L

        // Old storage layout: one flat folder shared by every model. Only read by the migration.
        const val LEGACY_FLAT_DIR = "models/sherpa-onnx"

        private const val PREFS_NAME = "asr_model_prefs"
        private const val KEY_SELECTED_MODEL_ID = "selected_model_id"
        private const val KEY_SELECTED_ACCURATE_MODEL_ID = "selected_accurate_model_id"
        private const val KEY_MODE = "recognition_mode"
        // Set while native code loads a model; still set on the next start means that load crashed the app
        private const val KEY_LOADING_MODEL_ID = "loading_model_id"
        // App version whose noise remover crashed on load; it stays off until the app is updated
        private const val KEY_DENOISER_CRASHED_VERSION = "denoiser_crashed_version"
        private const val KEY_LOAD_STRIKES = "load_strikes"
        private const val KEY_LOADING_DENOISER = "loading_denoiser"
        // A model Android killed the app over, twice, while loading it (usually too big for memory)
        private const val KEY_NO_AUTO_LOAD_ID = "no_auto_load_id"
        private const val ARCHIVE_SUFFIX = "_temp.archive"

        // A model is unpacked into models/<id><STAGING_SUFFIX>/ and moved into place only when complete
        const val STAGING_SUFFIX = ".installing"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val selectionLock = Any()

    // Speed or Accuracy. Each mode remembers its own selected model.
    private val _mode = MutableStateFlow(
        prefs.getString(KEY_MODE, null)?.let { saved -> RecognitionMode.entries.firstOrNull { it.name == saved } }
            ?: RecognitionMode.SPEED
    )
    val mode: StateFlow<RecognitionMode> = _mode.asStateFlow()

    private fun selectionKey(mode: RecognitionMode) =
        if (mode == RecognitionMode.SPEED) KEY_SELECTED_MODEL_ID else KEY_SELECTED_ACCURATE_MODEL_ID

    private fun defaultModelId(mode: RecognitionMode) =
        if (mode == RecognitionMode.SPEED) DEFAULT_MODEL_ID else DEFAULT_ACCURATE_MODEL_ID

    /** The remembered model for [mode], or that mode's default. */
    private fun savedSelection(mode: RecognitionMode): AsrModelConfig {
        val saved = prefs.getString(selectionKey(mode), null)
        return availableModels.firstOrNull { it.id == saved && it.mode == mode }
            ?: availableModels.first { it.id == defaultModelId(mode) }
    }

    private val _selectedModel = MutableStateFlow(savedSelection(_mode.value))
    val selectedModel: StateFlow<AsrModelConfig> = _selectedModel.asStateFlow()

    // The model each latency uses (its remembered choice, or its default), for both latencies
    private val _chosenModelIds = MutableStateFlow(RecognitionMode.entries.associateWith { savedSelection(it).id })
    val chosenModelIds: StateFlow<Map<RecognitionMode, String>> = _chosenModelIds.asStateFlow()

    // The model of the latest download attempt, so a download error shows on that model
    private val _lastDownloadId = MutableStateFlow<String?>(null)
    val lastDownloadId: StateFlow<String?> = _lastDownloadId.asStateFlow()

    private fun refreshChosenModelIds() {
        _chosenModelIds.value = RecognitionMode.entries.associateWith { savedSelection(it).id }
    }

    /** Models offered for [mode]. */
    fun modelsFor(mode: RecognitionMode): List<AsrModelConfig> = availableModels.filter { it.mode == mode }

    /**
     * Switches between Speed and Accuracy. The selection becomes the model last used in that
     * mode (or its default); the speech engine loads it on the next initEngine().
     */
    fun setMode(mode: RecognitionMode) {
        synchronized(selectionLock) {
            if (_mode.value == mode) return
            _mode.value = mode
            prefs.edit().putString(KEY_MODE, mode.name).apply()
            _selectedModel.value = savedSelection(mode)
        }
    }

    // Of the latest download only (lastDownloadId); which models are installed is readyModelIds
    private val _downloadState = MutableStateFlow<ModelDownloadState>(ModelDownloadState.NotDownloaded)
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    // Id of the model being downloaded or unpacked, or null. Only one download runs at a time.
    private val _activeDownloadId = MutableStateFlow<String?>(null)
    val activeDownloadId: StateFlow<String?> = _activeDownloadId.asStateFlow()

    @Volatile private var activeDownload: ResumableDownload? = null
    @Volatile private var activeDownloadJob: Job? = null

    // Bytes already here of downloads that were interrupted, by model id: they can be continued
    private val _partialDownloads = MutableStateFlow<Map<String, Long>>(emptyMap())
    val partialDownloads: StateFlow<Map<String, Long>> = _partialDownloads.asStateFlow()

    // Whole-phrase models that are complete but can't be used because the small speech detector
    // is missing (it is removed when it crashes): "downloading" one only fetches the detector
    private val _needsDetectorIds = MutableStateFlow<Set<String>>(emptySet())
    val needsDetectorIds: StateFlow<Set<String>> = _needsDetectorIds.asStateFlow()

    // True once the startup scan of installed models has finished.
    private val _hasScannedModels = MutableStateFlow(false)
    val hasScannedModels: StateFlow<Boolean> = _hasScannedModels.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _availableStorageMb = MutableStateFlow(0L)
    val availableStorageMb: StateFlow<Long> = _availableStorageMb.asStateFlow()

    private val _readyModelIds = MutableStateFlow<Set<String>>(emptySet())
    val readyModelIds: StateFlow<Set<String>> = _readyModelIds.asStateFlow()

    @Volatile private var legacyMigrationDone = false
    private val migrationLock = Any()

    init {
        removeModelThatCrashedOnLoad()
        scope.launch {
            migrateLegacyFlatInstall()
            cleanupOrphanedTempFiles()
            refreshPartialDownloads()
            if (!isVadInstalled() && availableModels.any { isOnlyMissingDetector(it) }) {
                try {
                    ensureVadInstalled()
                } catch (e: IOException) {
                    Log.w(TAG, "Could not fetch the missing speech detector: ${e.message}")
                }
            }
            val ready = refreshReadyModels()
            // Free space taken by files of earlier installs that are never loaded
            availableModels.filter { it.id in ready }.forEach { pruneUnusedFiles(it) }
            refreshAvailableStorage()
            chooseInitialSelectionIfUnset(ready)
            _hasScannedModels.value = true
        }
    }

    // ---- Crash guard for native model loading ----
    // A damaged model file makes the native loader abort the whole app; that can't be caught.
    // So the model id is saved before loading and cleared after. If it is still saved on the
    // next start, that model crashed the app: it is removed instead of crashing on every start.

    /** Call right before native code loads [modelId]. Saved synchronously so it survives a crash. */
    fun beginNativeLoad(modelId: String) {
        prefs.edit().putString(KEY_LOADING_MODEL_ID, modelId).commit()
    }

    /** Call after the native load of [modelId] returned, whether it worked or threw. */
    fun endNativeLoad(modelId: String) {
        val edit = prefs.edit().remove(KEY_LOADING_MODEL_ID)
        clearStrikes(edit, modelId)
        if (prefs.getString(KEY_NO_AUTO_LOAD_ID, null) == modelId) edit.remove(KEY_NO_AUTO_LOAD_ID)
        edit.commit()
    }

    fun beginDenoiserLoad() {
        prefs.edit().putBoolean(KEY_LOADING_DENOISER, true).commit()
    }

    fun endDenoiserLoad() {
        val edit = prefs.edit().remove(KEY_LOADING_DENOISER)
        clearStrikes(edit, DENOISER_DIR)
        edit.commit()
    }

    /** Only the strikes of [modelId]: the detector loading fine says nothing about the model. */
    private fun clearStrikes(edit: android.content.SharedPreferences.Editor, modelId: String) {
        if (prefs.getString(KEY_LOAD_STRIKES, null)?.substringBeforeLast(':') == modelId) edit.remove(KEY_LOAD_STRIKES)
    }

    /** Counts a load that never returned. True from the second time in a row for [modelId]. */
    private fun strikeTwice(modelId: String): Boolean {
        val previous = prefs.getString(KEY_LOAD_STRIKES, null)
        val strikes = if (previous?.substringBeforeLast(':') == modelId) {
            (previous.substringAfterLast(':').toIntOrNull() ?: 0) + 1
        } else {
            1
        }
        if (strikes >= 2) {
            prefs.edit().remove(KEY_LOAD_STRIKES).commit()
            return true
        }
        prefs.edit().putString(KEY_LOAD_STRIKES, "$modelId:$strikes").commit()
        return false
    }

    /** False for a model that got the app killed twice while loading; Start still tries it. */
    fun mayLoadAtLaunch(modelId: String): Boolean = prefs.getString(KEY_NO_AUTO_LOAD_ID, null) != modelId

    private fun damagedModelMessage(model: AsrModelConfig) =
        "${model.name} could not be loaded (its files were damaged), so it was removed. Download it again in Models."

    /** Removes the model whose load crashed the app last time, if any. Returns it. */
    internal fun removeModelThatCrashedOnLoad(
        lastExit: () -> LastExit = { ProcessExit.last(context) }
    ): AsrModelConfig? {
        val loadingModelId = prefs.getString(KEY_LOADING_MODEL_ID, null)
        val denoiserWasLoading = prefs.getBoolean(KEY_LOADING_DENOISER, false) || loadingModelId == DENOISER_DIR
        if (loadingModelId == null && !denoiserWasLoading) return null
        prefs.edit().remove(KEY_LOADING_MODEL_ID).remove(KEY_LOADING_DENOISER).commit()
        val crashedId = if (denoiserWasLoading) DENOISER_DIR else loadingModelId!!
        when (lastExit()) {
            LastExit.CRASHED -> Unit
            LastExit.UNKNOWN -> if (!strikeTwice(crashedId)) {
                Log.w(TAG, "The app stopped while loading $crashedId for an unknown reason; keeping it this time")
                return null
            }
            LastExit.KILLED -> {
                val model = availableModels.firstOrNull { it.id == crashedId }
                if (strikeTwice(crashedId) && model != null) {
                    prefs.edit().putString(KEY_NO_AUTO_LOAD_ID, crashedId).commit()
                    AppErrors.report(
                        context, ErrorKind.ENGINE, "${model.name} is too big for this phone",
                        "Android closed LiveSub twice while ${model.name} was loading, usually because memory ran out. " +
                            "Pick a smaller model in Models."
                    )
                }
                return null
            }
            LastExit.ORDINARY -> {
                Log.w(TAG, "The app was closed while loading $crashedId; keeping it")
                return null
            }
        }
        if (crashedId == DENOISER_DIR) {
            // The file was checked against its checksum, so downloading it again would crash
            // again: noise removal stays off until the app is updated
            Log.e(TAG, "Loading the noise remover crashed the app last time; turning it off for this version")
            denoiserModelFile().delete()
            prefs.edit().putInt(KEY_DENOISER_CRASHED_VERSION, BuildConfig.VERSION_CODE).commit()
            AppErrors.report(
                context, ErrorKind.ENGINE,
                "Noise removal turned off",
                "Loading the noise remover crashed LiveSub on this phone, so noise removal stays off until the next app update."
            )
            return null
        }
        if (crashedId == VAD_DIR) {
            Log.e(TAG, "Loading the speech detector crashed the app last time; removing it so a checked copy is downloaded")
            vadModelFile().delete()
            return null
        }
        val model = availableModels.firstOrNull { it.id == crashedId } ?: return null
        Log.e(TAG, "Loading ${model.id} crashed the app last time; removing its files")
        getModelDirectory(model).deleteRecursively()
        AppErrors.report(context, ErrorKind.ENGINE, "Model removed", damagedModelMessage(model))
        return model
    }

    /**
     * Removes model files that no current catalogue entry can load:
     * - the old flat models/sherpa-onnx folder (it held the retired English 20M model), and
     * - folders of models that were dropped from the catalogue.
     * Runs once per process; safe to call from any thread.
     */
    fun migrateLegacyFlatInstall() {
        if (legacyMigrationDone) return
        synchronized(migrationLock) {
            if (legacyMigrationDone) return
            try {
                val legacyDir = File(context.filesDir, LEGACY_FLAT_DIR)
                if (legacyDir.exists()) {
                    Log.i(TAG, "Deleting legacy flat model folder (retired model)")
                    legacyDir.deleteRecursively()
                }
                val knownIds = availableModels.map { it.id }.toSet() + VAD_DIR + DENOISER_DIR
                getModelsDirectory().listFiles()?.forEach { dir ->
                    if (dir.isDirectory && dir.name !in knownIds) {
                        if (dir.name.endsWith(STAGING_SUFFIX)) {
                            Log.i(TAG, "Deleting unfinished install ${dir.name}")
                        } else {
                            Log.i(TAG, "Deleting retired model folder ${dir.name}")
                        }
                        dir.deleteRecursively()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Legacy model cleanup failed: ${e.message}")
            } finally {
                legacyMigrationDone = true
            }
        }
    }

    /**
     * When there is no saved selection (first run, or the saved model was retired), prefer the
     * default model if it is installed, otherwise any installed model.
     */
    private fun chooseInitialSelectionIfUnset(ready: Set<String>) {
        synchronized(selectionLock) {
            val mode = _mode.value
            val saved = prefs.getString(selectionKey(mode), null)
            if (saved != null && availableModels.any { it.id == saved && it.mode == mode }) return
            val pick = availableModels.firstOrNull { it.id == defaultModelId(mode) && it.id in ready }
                ?: availableModels.firstOrNull { it.mode == mode && it.id in ready }
                ?: return
            _selectedModel.value = pick
            prefs.edit().putString(selectionKey(mode), pick.id).apply()
            refreshChosenModelIds()
        }
    }

    /**
     * After [model] is downloaded: if its latency has no installed model yet, [model] becomes
     * that latency's model. Downloading is not choosing, so the latency only changes when the
     * current one has no installed model either.
     */
    private fun adoptIfLatencyHasNoInstalledModel(model: AsrModelConfig, ready: Set<String>) {
        synchronized(selectionLock) {
            if (savedSelection(model.mode).id in ready && savedSelection(model.mode).id != model.id) return
            prefs.edit().putString(selectionKey(model.mode), model.id).apply()
            if (_mode.value == model.mode) {
                _selectedModel.value = model
            } else if (_selectedModel.value.id !in ready) {
                // Nothing usable was selected (first download): without this the main screen
                // kept asking for a model although one had just been installed
                _mode.value = model.mode
                prefs.edit().putString(KEY_MODE, model.mode.name).apply()
                _selectedModel.value = model
            }
            refreshChosenModelIds()
        }
    }

    suspend fun refreshAvailableStorage(): Long = withContext(Dispatchers.IO) {
        try {
            val statFs = StatFs(context.filesDir.path)
            val availableBytes = statFs.availableBlocksLong * statFs.blockSizeLong
            val mb = availableBytes / (1024L * 1024L)
            _availableStorageMb.value = mb
            mb
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading StatFs on IO dispatcher: ${e.message}")
            _availableStorageMb.value
        }
    }

    suspend fun refreshReadyModels(): Set<String> = withContext(Dispatchers.IO) {
        val ready = mutableSetOf<String>()
        for (model in availableModels) {
            if (checkModelFilesOnDisk(model)) {
                ready.add(model.id)
            }
        }
        _readyModelIds.value = ready
        _needsDetectorIds.value = availableModels.filter { isOnlyMissingDetector(it) }.map { it.id }.toSet()
        ready
    }

    /** Deletes temporary files of downloads that can't be continued. */
    fun cleanupOrphanedTempFiles() {
        val archives = availableModels.map { archiveFile(it).name }.toSet()
        getModelsDirectory().listFiles()?.filter { it.isFile }?.forEach { file ->
            val canContinue = file.name.removeSuffix(ResumableDownload.ETAG_SUFFIX) in archives &&
                File(file.path.removeSuffix(ResumableDownload.ETAG_SUFFIX) + ResumableDownload.ETAG_SUFFIX).exists()
            if (!canContinue) file.delete()
        }
    }

    private fun archiveFile(model: AsrModelConfig) = File(getModelsDirectory(), model.id + ARCHIVE_SUFFIX)

    private fun archiveDownload(model: AsrModelConfig) = ResumableDownload(httpClient, model.downloadUrl, archiveFile(model))

    private fun refreshPartialDownloads() {
        _partialDownloads.value = availableModels.associate { it.id to archiveDownload(it).partialBytes() }.filterValues { it > 0 }
    }

    /** Throws away what is left of an interrupted download of [model]. */
    fun discardPartialDownload(model: AsrModelConfig) {
        scope.launch {
            if (_activeDownloadId.value == model.id) return@launch
            archiveDownload(model).discard()
            if (_lastDownloadId.value == model.id) _downloadState.value = ModelDownloadState.NotDownloaded
            refreshPartialDownloads()
            refreshAvailableStorage()
        }
    }

    /** Stops the running download or unpacking and deletes what it had fetched. */
    fun cancelDownload() {
        activeDownload?.cancel()
        activeDownloadJob?.cancel()
    }

    /**
     * Selects [model] as the one the speech engine loads, and remembers it across restarts.
     * The engine loads exactly this model; it never falls back to another installed one.
     */
    fun selectModel(model: AsrModelConfig) {
        synchronized(selectionLock) {
            // Picking a model of the other kind also switches Speed/Accuracy
            if (model.mode != _mode.value) {
                _mode.value = model.mode
                prefs.edit().putString(KEY_MODE, model.mode.name).apply()
            }
            _selectedModel.value = model
            prefs.edit().putString(selectionKey(model.mode), model.id).apply()
            refreshChosenModelIds()
        }
    }

    fun getModelsDirectory(): File {
        val dir = File(context.filesDir, "models")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun getModelDirectory(model: AsrModelConfig): File {
        return File(getModelsDirectory(), model.id)
    }

    private fun hasUsableModelFile(file: File?, minBytes: Long): Boolean {
        return file != null && file.exists() && file.length() >= minBytes
    }

    /**
     * Data class holding verified ONNX model file pointers on disk.
     */
    data class ResolvedModelFiles(
        val model: AsrModelConfig,
        // The main model file (SenseVoice: the only one)
        val encoderFile: File,
        // Null when the model has no such file
        val decoderFile: File?,
        val joinerFile: File?,
        val tokensFile: File,
        // Speech detector, for Accuracy-mode models
        val vadFile: File? = null
    )

    /**
     * Checks if all required model files exist and are non-empty.
     * Uses in-memory StateFlow cache to avoid blocking the main UI thread during Compose recomposition.
     */
    fun isModelReady(model: AsrModelConfig): Boolean {
        return _readyModelIds.value.contains(model.id) || checkModelFilesOnDisk(model)
    }

    /**
     * Checks if the currently selected ASR model is installed. Does not change the selection.
     */
    fun isSelectedModelReady(): Boolean = checkModelFilesOnDisk(_selectedModel.value)

    /**
     * Checks disk files for the given model. Strictly called on Dispatchers.IO.
     */
    fun checkModelFilesOnDisk(model: AsrModelConfig): Boolean {
        return resolveFilesForModel(model) != null
    }

    /**
     * Resolves model files for a specific model from its own folder, models/<model id>/.
     */
    fun resolveFilesForModel(model: AsrModelConfig): ResolvedModelFiles? {
        migrateLegacyFlatInstall()
        return resolveFilesInModelDir(model)
    }

    private fun resolveFilesInModelDir(
        model: AsrModelConfig,
        dir: File = getModelDirectory(model),
        requireVad: Boolean = true
    ): ResolvedModelFiles? {
        if (!dir.exists() || !dir.isDirectory) return null

        val encoder = findFileInDir(dir, model.encoderFilename) ?: findOnnxByKeyword(dir, "encoder")
        val tokens = findFileInDir(dir, model.tokensFilename) ?: findFileByKeyword(dir, "tokens.txt")
        if (!hasUsableModelFile(encoder, 1_000_000L) || !hasUsableModelFile(tokens, 10L)) return null

        // Files a model doesn't have (blank name) are skipped; files it has must be complete
        val decoder = if (model.decoderFilename.isBlank()) null
            else (findFileInDir(dir, model.decoderFilename) ?: findOnnxByKeyword(dir, "decoder"))
                ?.takeIf { hasUsableModelFile(it, 100_000L) } ?: return null
        val joiner = if (model.joinerFilename.isBlank()) null
            else (findFileInDir(dir, model.joinerFilename) ?: findOnnxByKeyword(dir, "joiner"))
                ?.takeIf { hasUsableModelFile(it, 10_000L) } ?: return null

        // Accuracy-mode models also need the speech detector
        val vad = if (model.mode == RecognitionMode.ACCURACY && requireVad) vadModelFile().takeIf { isVadInstalled() } ?: return null else null
        return ResolvedModelFiles(model, encoder!!, decoder, joiner, tokens!!, vad)
    }

    // ---- Speech detector (Silero VAD) for Accuracy mode ----

    fun vadModelFile(): File = File(File(getModelsDirectory(), VAD_DIR), VAD_FILENAME)

    fun isVadInstalled(): Boolean = hasUsableModelFile(vadModelFile(), 100_000L)

    private fun isOnlyMissingDetector(model: AsrModelConfig): Boolean =
        model.mode == RecognitionMode.ACCURACY && !isVadInstalled() &&
            resolveFilesInModelDir(model, requireVad = false) != null

    /** Downloads the small speech detector model if it is missing. Throws on failure. */
    private fun ensureVadInstalled() {
        if (isVadInstalled()) return
        downloadSingleFile(VAD_URL, vadModelFile(), minBytes = 100_000L, sha256 = VAD_SHA256, label = "Speech detector")
    }

    // ---- Noise remover (GTCRN) used before speech recognition ----

    fun denoiserModelFile(): File = File(File(getModelsDirectory(), DENOISER_DIR), DENOISER_FILENAME)

    fun isDenoiserInstalled(): Boolean = hasUsableModelFile(denoiserModelFile(), DENOISER_MIN_BYTES)

    /** False after the noise remover crashed the app on load, until the app is updated. */
    fun isDenoiserAllowed(): Boolean =
        prefs.getInt(KEY_DENOISER_CRASHED_VERSION, -1) != BuildConfig.VERSION_CODE

    /**
     * Downloads the noise remover (0.5 MB) if it is missing. Blocking; call it off the main
     * thread. Throws on failure; a short time limit keeps a bad connection from holding up Start.
     */
    fun ensureDenoiserInstalled() {
        if (isDenoiserInstalled() || !isDenoiserAllowed()) return
        downloadSingleFile(
            DENOISER_URL, denoiserModelFile(), minBytes = DENOISER_MIN_BYTES, sha256 = DENOISER_SHA256,
            label = "Noise remover", client = httpClient.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
        )
    }

    /**
     * Downloads one model file to [target]: into a temporary file first, checked (size, and
     * [sha256] when given), then moved into place in one step, so a cut-off or wrong download
     * never looks installed.
     */
    private fun downloadSingleFile(
        url: String,
        target: File,
        minBytes: Long,
        sha256: String?,
        label: String,
        client: OkHttpClient = httpClient
    ) {
        requireHttpsUrl(url)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.download")
        val request = Request.Builder().url(url).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("$label download failed (HTTP ${response.code})")
                val body = response.body ?: throw IOException("Empty response body")
                body.byteStream().use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
            }
            if (temp.length() < minBytes) throw IOException("$label download is incomplete")
            if (sha256 != null && !sha256.equals(sha256Of(temp), ignoreCase = true)) {
                throw IOException("$label download is damaged (checksum mismatch)")
            }
            // rename() replaces an old target file in one step on Android
            if (!temp.renameTo(target)) throw IOException("$label could not be installed")
        } finally {
            // A download cut off part-way leaves no partial file behind
            if (temp.exists()) temp.delete()
        }
        Log.i(TAG, "$label installed (${target.length()} bytes)")
    }

    private fun sha256Of(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Fallback when a configured file name is not in the archive: picks an ONNX file containing
     * [keyword] the same way every time, preferring the int8 (smaller) variant.
     */
    private fun findOnnxByKeyword(dir: File, keyword: String): File? {
        return dir.walkTopDown()
            .filter { it.isFile && it.name.contains(keyword, ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true) }
            .sortedWith(compareBy<File>({ !it.name.contains(".int8.", ignoreCase = true) }, { it.name }))
            .firstOrNull()
    }

    /**
     * Deletes everything in the model's folder except the files that are loaded and the safe
     * token list (see JniSafeTokens). Archives also ship other precision variants, test audio
     * and scripts.
     */
    fun pruneUnusedFiles(model: AsrModelConfig, dir: File = getModelDirectory(model)) {
        val resolved = resolveFilesInModelDir(model, dir) ?: return
        val safeTokens = File(resolved.tokensFile.parentFile, JniSafeTokens.SAFE_TOKENS_FILENAME)
        val keep = listOfNotNull(resolved.encoderFile, resolved.decoderFile, resolved.joinerFile, resolved.tokensFile, safeTokens)
            .map { it.canonicalPath }
            .toSet()
        var freed = 0L
        dir.walkBottomUp().forEach { file ->
            if (file == dir) return@forEach
            if (file.isFile && file.canonicalPath !in keep) {
                freed += file.length()
                file.delete()
            } else if (file.isDirectory && file.listFiles().isNullOrEmpty()) {
                file.delete()
            }
        }
        if (freed > 0) Log.i(TAG, "Removed ${freed / (1024 * 1024)} MB of unused files from ${model.id}")
    }

    /**
     * Resolves the files of the selected model, and only the selected model.
     * Returns null when it is not installed, even if other models are.
     */
    fun resolveSelectedModelFiles(): ResolvedModelFiles? = resolveFilesForModel(_selectedModel.value)

    /**
     * Downloads and installs [model] into its own folder, models/<model id>/. An interrupted
     * download is continued. Only one runs at a time; null if another one is still running.
     */
    fun downloadModelInBackground(model: AsrModelConfig): Job? {
        synchronized(this) {
            if (_activeDownloadId.value != null) {
                Log.w(TAG, "Download of ${model.id} ignored: ${_activeDownloadId.value} is still downloading")
                return null
            }
            _activeDownloadId.value = model.id
            _lastDownloadId.value = model.id
            _downloadState.value = ModelDownloadState.Downloading(0, model.totalSizeBytes, 0f)
            AppErrors.clear(ErrorKind.DOWNLOAD)
            val job = scope.launch { downloadAndInstall(model) }
            activeDownloadJob = job
            job.invokeOnCompletion {
                activeDownload = null
                activeDownloadJob = null
                _activeDownloadId.value = null
            }
            return job
        }
    }

    private suspend fun downloadAndInstall(model: AsrModelConfig) {
        val targetDir = getModelDirectory(model)
        val download = archiveDownload(model)
        // Unpacked here first, so a half-unpacked model is never seen as installed (loading one
        // crashes the native loader)
        val stagingDir = File(getModelsDirectory(), "${model.id}$STAGING_SUFFIX")
        activeDownload = download

        try {
            if (isOnlyMissingDetector(model)) {
                ensureVadInstalled()
                finishInstall(model)
                return
            }
            requireHttpsUrl(model.downloadUrl)
            val requiredMb = requiredStorageMb(model, download.partialBytes())
            val availableMb = refreshAvailableStorage()
            if (availableMb < requiredMb) {
                fail(model, "Not enough storage", "${model.name} needs about $requiredMb MB of free space while it installs, and this phone has $availableMb MB. Free some space and try again.")
                return
            }

            // Accuracy-mode models need the speech detector (under 1 MB) to find phrases
            if (model.mode == RecognitionMode.ACCURACY) ensureVadInstalled()
            // Both latencies use the noise remover; without it, audio is used as it is
            try {
                ensureDenoiserInstalled()
            } catch (e: IOException) {
                Log.w(TAG, "Noise remover download failed: ${e.message}")
            }

            val markWaiting = {
                (_downloadState.value as? ModelDownloadState.Downloading)?.let { _downloadState.value = it.copy(isWaiting = true) }
                Unit
            }
            download.run(onWaiting = markWaiting) { done, total ->
                val size = if (total > 0) total else model.totalSizeBytes
                _downloadState.value = ModelDownloadState.Downloading(done, size, (done.toFloat() / size).coerceIn(0f, 1f))
            }

            _downloadState.value = ModelDownloadState.Extracting("", 0f)
            val unpackStartMs = System.currentTimeMillis()
            val archive = archiveFile(model)
            stagingDir.deleteRecursively()
            stagingDir.mkdirs()
            val job = kotlin.coroutines.coroutineContext
            try {
                extractTarBz2(archive, stagingDir, model.fileNames, { job.ensureActive() }) { entryName, progress ->
                    _downloadState.value = ModelDownloadState.Extracting(entryName, progress)
                }
            } catch (e: IOException) {
                // A damaged archive would fail the same way every time it is continued
                if (!e.isStorageFull()) download.discard()
                throw e
            }
            Log.i(TAG, "Unpacked ${model.id} in ${(System.currentTimeMillis() - unpackStartMs) / 1000} s")

            // Verify, then move the complete model into place in one step
            if (resolveFilesInModelDir(model, stagingDir) == null) {
                download.discard()
                fail(model, "Model not installed", "The downloaded files of ${model.name} are not what this version of LiveSub expects. Check for an app update.")
                return
            }
            targetDir.deleteRecursively()
            if (!stagingDir.renameTo(targetDir)) throw IOException("Could not move the unpacked model into place")
            download.discard()
            finishInstall(model)
        } catch (e: CancellationException) {
            download.discard()
            _downloadState.value = ModelDownloadState.NotDownloaded
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Installing ${model.id} failed", e)
            fail(model, "Model not downloaded", downloadErrorMessage(e, download.partialBytes() > 0))
        } finally {
            stagingDir.deleteRecursively()
            refreshPartialDownloads()
        }
    }

    private suspend fun finishInstall(model: AsrModelConfig) {
        adoptIfLatencyHasNoInstalledModel(model, refreshReadyModels())
        _downloadState.value = ModelDownloadState.Ready(getModelDirectory(model))
        refreshAvailableStorage()
    }

    private fun fail(model: AsrModelConfig, title: String, message: String) {
        _downloadState.value = ModelDownloadState.Error(message)
        AppErrors.report(context, ErrorKind.DOWNLOAD, title, "${model.name}: $message")
    }

    /** The rest of the archive, plus the unpacked files kept from it, plus some room to breathe. */
    private fun requiredStorageMb(model: AsrModelConfig, alreadyHereBytes: Long): Long =
        ((model.totalSizeBytes - alreadyHereBytes).coerceAtLeast(0L) / (1024L * 1024L)) + (model.memoryMb * 11L / 10L) + 100L

    /**
     * Deletes the model's folder to reclaim storage. This is the only place a model's files live,
     * so a deleted model can no longer be loaded. If the selected model is deleted and another
     * model is installed, that one becomes the selection.
     */
    suspend fun deleteModel(model: AsrModelConfig = _selectedModel.value): Boolean = withContext(Dispatchers.IO) {
        migrateLegacyFlatInstall()
        val dir = getModelDirectory(model)
        val success = if (dir.exists()) dir.deleteRecursively() else true
        archiveDownload(model).discard()
        refreshPartialDownloads()
        val ready = refreshReadyModels()
        // If this was the model kept for its latency (current or not), keep another installed
        // model of that latency instead. The latency itself is not changed.
        synchronized(selectionLock) {
            if (savedSelection(model.mode).id == model.id) {
                availableModels.firstOrNull { it.mode == model.mode && it.id in ready }?.let { fallback ->
                    prefs.edit().putString(selectionKey(model.mode), fallback.id).apply()
                    if (_mode.value == model.mode) _selectedModel.value = fallback
                }
                refreshChosenModelIds()
            }
        }
        refreshAvailableStorage()
        success
    }

    /**
     * Extracted model files are loaded by native code, so only fetch archives over HTTPS.
     * Throws IllegalArgumentException, which the download reports as an error state.
     */
    private fun requireHttpsUrl(url: String) {
        require(url.startsWith("https://", ignoreCase = true)) { "Insecure model download URL (HTTPS required): $url" }
    }

    /** Unpacks only the files in [wanted]; archives also hold test audio and bigger variants. */
    internal fun extractTarBz2(
        archiveFile: File,
        targetDirectory: File,
        wanted: Set<String>,
        checkActive: () -> Unit = {},
        onProgress: (entryName: String, progress: Float) -> Unit = { _, _ -> }
    ) {
        val targetRoot = targetDirectory.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        var currentName = ""
        val archiveInput = ProgressInputStream(FileInputStream(archiveFile), archiveFile.length(), { percent ->
            checkActive()
            onProgress(currentName, percent / 100f)
        })
        archiveInput.use { input ->
            TarArchiveInputStream(BZip2CompressorInputStream(input)).use { tarIn ->
                while (true) {
                    val entry = tarIn.nextEntry ?: break
                    val newFile = File(targetDirectory, entry.name)
                    // Protect against Zip/Tar Slip vulnerability
                    if (!newFile.canonicalPath.startsWith(targetRoot) && newFile.canonicalPath != targetDirectory.canonicalPath) {
                        throw SecurityException("Archive entry is outside of its folder: ${entry.name}")
                    }
                    if (entry.isDirectory || newFile.name !in wanted) continue
                    newFile.parentFile?.mkdirs()
                    currentName = newFile.name
                    FileOutputStream(newFile).use { output ->
                        while (true) {
                            checkActive()
                            val count = tarIn.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
        }
    }

    fun findFileInDir(dir: File, fileName: String): File? {
        val target = File(dir, fileName)
        if (target.exists()) return target
        dir.listFiles()?.forEach { file ->
            if (file.isDirectory) {
                val found = findFileInDir(file, fileName)
                if (found != null) return found
            } else if (file.name == fileName) {
                return file
            }
        }
        return null
    }

    fun findFileByKeyword(dir: File, keyword: String): File? {
        dir.listFiles()?.forEach { file ->
            if (file.isDirectory) {
                val found = findFileByKeyword(file, keyword)
                if (found != null) return found
            } else if (file.name.contains(keyword, ignoreCase = true)) {
                return file
            }
        }
        return null
    }
}
