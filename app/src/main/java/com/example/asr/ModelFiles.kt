package com.example.asr

import java.io.File

/** The files of an installed model, found and big enough. */
data class ResolvedModelFiles(
    val model: AsrModelConfig,
    // The main model file (SenseVoice: the only one)
    val encoderFile: File,
    val encoderWeightsFile: File?,
    // Null when the model has no such file
    val decoderFile: File?,
    val joinerFile: File?,
    val tokensFile: File,
    // Speech detector, for Accuracy-mode models
    val vadFile: File? = null
)

private const val ENCODER_WEIGHTS_MIN_BYTES = 100_000_000L

internal fun hasUsableModelFile(file: File?, minBytes: Long): Boolean {
    return file != null && file.exists() && file.length() >= minBytes
}

/** The files of [model] in [dir], or null if one is missing or cut off. */
fun findModelFiles(model: AsrModelConfig, dir: File, vadFile: File? = null): ResolvedModelFiles? {
    if (!dir.isDirectory) return null

    val encoder = findFileInDir(dir, model.encoderFilename) ?: findOnnxByKeyword(dir, "encoder")
    val tokens = findFileInDir(dir, model.tokensFilename) ?: findFileByKeyword(dir, "tokens.txt")
    if (!hasUsableModelFile(encoder, 1_000_000L) || !hasUsableModelFile(tokens, 10L)) return null

    // Installs from before 2026-12-25 have the weights inside the encoder file. Loading the newer,
    // small encoder without its weights file next to it crashes the app.
    val encoderWeights = if (model.encoderWeightsFilename.isBlank() || encoder!!.length() >= ENCODER_WEIGHTS_MIN_BYTES) null
        else File(encoder.parentFile, model.encoderWeightsFilename)
            .takeIf { hasUsableModelFile(it, ENCODER_WEIGHTS_MIN_BYTES) } ?: return null

    // Files a model doesn't have (blank name) are skipped; files it has must be complete
    val decoder = if (model.decoderFilename.isBlank()) null
        else (findFileInDir(dir, model.decoderFilename) ?: findOnnxByKeyword(dir, "decoder"))
            ?.takeIf { hasUsableModelFile(it, 100_000L) } ?: return null
    val joiner = if (model.joinerFilename.isBlank()) null
        else (findFileInDir(dir, model.joinerFilename) ?: findOnnxByKeyword(dir, "joiner"))
            ?.takeIf { hasUsableModelFile(it, 10_000L) } ?: return null

    return ResolvedModelFiles(model, encoder!!, encoderWeights, decoder, joiner, tokens!!, vadFile)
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

private fun findFileInDir(dir: File, fileName: String): File? {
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

private fun findFileByKeyword(dir: File, keyword: String): File? {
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
