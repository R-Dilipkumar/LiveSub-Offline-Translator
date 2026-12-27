package com.example.asr

import androidx.annotation.StringRes
import com.example.R
import com.example.i18n.uiLanguageName
import com.example.i18n.uiText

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
    @param:StringRes val about: Int,
    val downloadUrl: String,
    val totalSizeBytes: Long,
    val memoryMb: Int,
    val encoderFilename: String,
    val decoderFilename: String,
    val joinerFilename: String,
    val tokensFilename: String = "tokens.txt",
    val encoderWeightsFilename: String = "",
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
        get() = spokenCodes.map { uiLanguageName(it) } + if (offlineFamily == OfflineFamily.SENSE_VOICE) listOf(uiText(R.string.language_cantonese)) else emptyList()

    /** The files of the archive that are loaded; everything else in it is skipped. */
    val fileNames: Set<String>
        get() = setOf(encoderFilename, encoderWeightsFilename, decoderFilename, joinerFilename, tokensFilename).filter { it.isNotBlank() }.toSet()
}

/** Every speech model LiveSub knows. To add one, add an entry to [models]. */
object ModelCatalog {
    // Official sherpa-onnx model release (GitHub)
    const val RELEASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"

    private const val STREAM_REPLAY_SEC = 0.4f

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

    // One streaming model per language: the most accurate streaming Zipformer published for it
    // (k2-fsa/sherpa-onnx "asr-models" release, checked 2026-10-13), plus one multilingual model.
    // Japanese, Thai, Vietnamese, Arabic and Indonesian have no dedicated streaming Zipformer;
    // the multilingual model covers them.
    val models: List<AsrModelConfig> = listOf(
        AsrModelConfig(
            id = "zipformer_multilingual_universal",
            name = "Multilingual",
            languageCode = "multi",
            spokenCodes = listOf("ja", "zh", "en", "ru", "ar", "th", "vi", "id"),
            about = R.string.about_multilingual,
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10.tar.bz2",
            totalSizeBytes = 259_051_665L,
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
            about = R.string.about_kroko,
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
            about = R.string.about_xasr,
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
            about = R.string.about_zipformer_ko,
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
            about = R.string.about_kroko,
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
            about = R.string.about_kroko,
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
            about = R.string.about_kroko,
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
            about = R.string.about_vosk_ru,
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
            about = R.string.about_vosk_bn,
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
            about = R.string.about_sensevoice,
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
            about = R.string.about_moonshine_ja,
            isRetired = true
        ),
        moonshine("en", "English", 111_266_225L, 140),
        moonshine("zh", "Chinese", 99_905_420L, 140).copy(
            about = R.string.about_moonshine_zh,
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
            about = R.string.about_parakeet,
            downloadUrl = "$RELEASE_URL/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            totalSizeBytes = 488_140_948L,
            memoryMb = 670,
            encoderFilename = "encoder.int8.onnx",
            encoderWeightsFilename = "encoder.int8.weights",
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
            about = R.string.about_gigaam,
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
                "hi", "ta", "te", "bn", "mr", "gu", "kn", "ar", "fa", "he", "tr", "id", "ms", "tl", "vi", "sw",
                "ka", "sq", "mk", "bg", "hr", "be", "ca", "gl", "no", "is", "af", "cy", "eo", "ko", "en", "es",
                "fr", "de", "it", "pt", "nl", "pl", "ro", "ru", "uk", "cs", "sk", "sl", "da", "sv", "fi", "et",
                "lv", "lt", "el", "hu", "mt"
            ),
            about = R.string.about_omnilingual,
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
            about = R.string.about_whisper_base,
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
            spokenCodes = listOf(
                "en", "es", "ru", "pt", "de", "it", "fi", "tr", "fr", "nl", "no", "id", "sv", "ca", "ms", "uk", "pl"
            ),
            about = R.string.about_whisper_small,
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
        about = R.string.about_moonshine,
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
}
