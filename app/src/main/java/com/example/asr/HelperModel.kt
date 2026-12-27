package com.example.asr

/**
 * A small model used beside the speech models, stored in models/[folder]/. Only the exact published
 * file is installed (checksums from the releases' checksum.txt): a damaged model can abort the app
 * in native code.
 */
enum class HelperModel(
    val folder: String,
    val fileName: String,
    val url: String,
    val sha256: String,
    val minBytes: Long,
    val label: String
) {
    /** Silero speech detector: finds the phrases for whole-phrase models (under 1 MB). */
    DETECTOR(
        "_vad", "silero_vad.onnx", "${ModelCatalog.RELEASE_URL}/silero_vad.onnx",
        "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6", 100_000L, "Speech detector"
    ),
    /** GTCRN speech enhancement: cleans audio before speech recognition (0.5 MB). */
    DENOISER(
        "_denoiser", "gtcrn_simple.onnx",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx",
        "e77603ac0c23dac3227dd2d7135b3a585cbee2679048aecfa886657d3ae1b534", 400_000L, "Noise remover"
    )
}
