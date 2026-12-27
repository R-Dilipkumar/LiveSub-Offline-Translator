package com.example.translate

import com.example.asr.DownloadableModel
import com.k2fsa.sherpa.onnx.OfflineMachineTranslation
import com.k2fsa.sherpa.onnx.OfflineMachineTranslationConfig
import com.k2fsa.sherpa.onnx.OfflineMachineTranslationModelConfig
import com.k2fsa.sherpa.onnx.OfflineMachineTranslationVoxNexusModelConfig
import java.io.File

/** VoxNexus-MT 0.6B: translates finished sentences better than ML Kit, between any two of its languages. */
object VoxNexusModel : DownloadableModel {
    override val id = "voxnexus_mt"
    override val name = "VoxNexus"
    override val downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/mt-models/sherpa-onnx-voxnexus-mt-0.6b-int4.tar.bz2"
    override val totalSizeBytes = 402_992_503L
    override val archiveSha256 = "61e4beb2d6ab530a2eccbf47c247e3a1f8a199c58eaf7e9b8367cf6ffbec513c"
    override val memoryMb = 680
    const val LICENSE = "VoxNexus MT Community License 1.0"
    const val LICENSE_URL = "https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B/blob/main/LICENSE"

    private const val ENCODER = "encoder.onnx"
    private const val DECODER = "decoder.onnx"
    private const val WEIGHTS = "shared_weights.data"
    private const val TOKENIZER = "tokenizer.json"

    // The licence asks for its texts to stay with the model
    override val fileNames = setOf(ENCODER, DECODER, WEIGHTS, TOKENIZER, "LICENSE", "NOTICE", "GEMMA_TERMS")

    /** The codes of its languages that LiveSub offers. It also knows Khmer and Burmese, which ML Kit doesn't. */
    val languageCodes = setOf(
        "ar", "bn", "cs", "de", "en", "es", "fa", "fr", "gu", "he", "hi", "id", "it", "ja", "ko",
        "mr", "ms", "nl", "pl", "pt", "ru", "ta", "te", "th", "tl", "tr", "uk", "ur", "vi", "zh"
    )

    fun translates(source: String, target: String): Boolean = source != target && source in languageCodes && target in languageCodes

    // Room for the longest line (300 letters): split up, each part would be translated without the rest
    private const val MAX_SOURCE_TOKENS = 200
    private const val MAX_NEW_TOKENS = 256
    private const val THREADS = 2

    /** Loads the model from [directory]. A damaged file can end the whole process. */
    fun load(directory: File): OfflineMachineTranslation {
        val files = directory.walkTopDown().filter { it.isFile }.associateBy { it.name }
        fun path(name: String) = files[name]?.path ?: error("$name is missing")
        path(WEIGHTS)
        return OfflineMachineTranslation(
            config = OfflineMachineTranslationConfig(
                model = OfflineMachineTranslationModelConfig(
                    voxnexus = OfflineMachineTranslationVoxNexusModelConfig(path(ENCODER), path(DECODER), path(TOKENIZER)),
                    numThreads = THREADS
                ),
                maxSourceTokens = MAX_SOURCE_TOKENS,
                maxNewTokens = MAX_NEW_TOKENS
            )
        )
    }
}

/** The translation, beginning with [prefix]. Throws when it fails; one that was cut off counts as failed. */
fun OfflineMachineTranslation.translate(text: String, source: String, target: String, prefix: String = ""): String {
    val stream = createStream()
    try {
        stream.setSourceText(text)
        stream.setOption("source_language", source)
        stream.setOption("target_language", target)
        if (prefix.isNotEmpty()) stream.setOption("target_prefix", prefix)
        val result = translateStream(stream)
        check(result.complete) { "Translation is not complete: ${result.error}" }
        return result.text.trim()
    } finally {
        stream.release()
    }
}
