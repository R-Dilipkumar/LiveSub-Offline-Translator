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
    // Of the archive that was tested. The server's file may be replaced later: a different one is
    // installed only if it passes its trial, like every new model.
    val archiveSha256: String,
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
    fun modelsFor(mode: RecognitionMode): List<AsrModelConfig> = models.filter { it.mode == mode }

    val models: List<AsrModelConfig> = listOf(
        AsrModelConfig(
            id = "zipformer_multilingual_universal",
            name = "Multilingual",
            languageCode = "multi",
            spokenCodes = listOf("ja", "zh", "en", "ru", "ar", "th", "vi", "id"),
            about = R.string.about_multilingual,
            downloadUrl = "$RELEASE_URL/sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10.tar.bz2",
            totalSizeBytes = 259_051_665L,
            archiveSha256 = "7c970c8bbc872a863c92377f79781cbd93cf38c39bf5bbde9c54bcdc9c64054d",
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
            archiveSha256 = "c8676e5ff9ac2a85296e53ee0fd4d5fb1db6770e7a7647166eeafe349ade6834",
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
            archiveSha256 = "fa5f63d618e5a01526e275a358bb7772e403f84808a4769fba52cffd8160bf74",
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
            archiveSha256 = "e346a5882a409650472be17326237e24df7bf409db6b4a8a52e1a61422bf2500",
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
            archiveSha256 = "31b2230a95d23290b308b393da930015a4b2105cb3abb9367aed35f7fcf29cf1",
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
            archiveSha256 = "e6ffd3dc43725cd6c8137b05c739f15607d0df946b9b90eb141e10059efca024",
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
            archiveSha256 = "9e27b783c20e67b0d0f13a258c1861fce199917c969d9176a438bee38df64962",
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
            archiveSha256 = "cc2e99ed0c67cae8801170e7b7539b4cac00b716076af86f974bf5b888d9370c",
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
            archiveSha256 = "1bc89d81ee33ba7ddef8454736aeeb55e3cc1593274272485c6da342202b4b18",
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
            archiveSha256 = "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e",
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
        moonshine("ja", "Japanese", 104_162_109L, "c66eb87d229a52d43bbe3b7c52a1d23f6208c0fd7c2e81802ecbda83b192798a", 140).copy(
            about = R.string.about_moonshine_ja,
            isRetired = true
        ),
        moonshine("en", "English", 111_266_225L, "43232c1d13013d37317163baec3135bd771a186a4356f28c889bab453bb0e891", 140),
        moonshine("zh", "Chinese", 99_905_420L, "6495d4240f66bcdd2bbbbfefaa687c463150d467854001270934e88940b733c1", 140).copy(
            about = R.string.about_moonshine_zh,
            isRetired = true
        ),
        moonshine("es", "Spanish", 50_846_902L, "850c3dcc5dfccc8b1feb10bb221b11d6039b6f5c626241729f46863771016383", 65),
        moonshine("ar", "Arabic", 119_143_068L, "4d3f16fe354d8536d3323d3eaf4c12fafb1976b5dc0a12862ab25934da94285b", 140),
        moonshine("vi", "Vietnamese", 106_719_129L, "97b53f5fb75a2a9dd6327440a34f45fc06c927ed2fa7217e5ebe54058e269416", 140),
        moonshine("uk", "Ukrainian", 111_037_143L, "d8489b159afabf4cfb734002ae8a5361781ff8a381fa18d284d32d1eeb1c0376", 140),
        moonshine("ko", "Korean", 49_153_415L, "d3b6c5390a7859c9ef20ff4f20b0766fcbad1dc06c0f509fe4840a3a302112dc", 71, size = "tiny"),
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
            archiveSha256 = "45894326b0394a80b928be7f80dad937e94275acd0ebbd8de356c95f4d539f9d",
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
            archiveSha256 = "f9620a0099019c6afcee26525ef9ed3297fa50dd5691c1902af0c948fc1a470b",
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
            archiveSha256 = "951b32409aade32bd525310bb39e9666773ba3fc611a39e817f620936d76c631",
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
            archiveSha256 = "911b2083efd7c0dca2ac3b358b75222660dc09fb716d64fbfc417ba6c99ff3de",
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
            archiveSha256 = "486a46afbb7ba798507190ffe02fea2dd726049af212e774537efac6afb210a6",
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
    private fun moonshine(code: String, language: String, archiveBytes: Long, archiveSha256: String, memoryMb: Int, size: String = "base") = AsrModelConfig(
        id = "moonshine_$code",
        name = "Moonshine ($language)",
        languageCode = code,
        spokenCodes = listOf(code),
        about = R.string.about_moonshine,
        downloadUrl = "$RELEASE_URL/sherpa-onnx-moonshine-$size-$code-quantized-2026-02-27.tar.bz2",
        totalSizeBytes = archiveBytes,
        archiveSha256 = archiveSha256,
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
