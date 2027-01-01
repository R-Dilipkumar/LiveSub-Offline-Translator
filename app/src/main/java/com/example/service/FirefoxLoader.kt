package com.example.service

import android.content.Context
import android.util.Log
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.asr.LoadCrashGuard
import com.example.i18n.uiText
import com.example.translate.FirefoxModel
import com.example.translate.LoadedTranslator
import io.github.yinvoker.foxlet.NativeBridge
import java.io.File

/** Loads one of Firefox's models. A crash of its engine switches it off until the app is updated. */
class FirefoxLoader(private val context: Context, private val crashGuard: LoadCrashGuard) {

    fun load(model: FirefoxModel, directory: File): LoadedTranslator? {
        if (!crashGuard.isFirefoxAllowed()) return null
        return try {
            // The first translation belongs to the guarded part
            crashGuard.guard(LoadCrashGuard.FIREFOX) { Loaded(configOf(model, directory)).also { it.translate("Hello.", "", "", prefix = "") } }
        } catch (e: RuntimeException) {
            Log.e(TAG, "Loading Firefox's ${model.id} model failed", e)
            AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_translator_title, FIREFOX), uiText(R.string.error_translator_load, FIREFOX))
            null
        }
    }

    /** Settings of the engine, the same as the Foxlet library uses. */
    private fun configOf(model: FirefoxModel, directory: File): String {
        fun path(name: String) = "\"${File(directory, name).absolutePath}\""
        return """
            models:
              - ${path(model.model.name)}
            vocabs:
              - ${path(model.sourceWords.name)}
              - ${path(model.targetWords.name)}
            shortlist:
              - ${path(model.shortlist.name)}
              - 1
            beam-size: 1
            normalize: 1.0
            word-penalty: 0
            max-length-break: 128
            mini-batch-words: 512
            max-length-factor: 2.0
            skip-cost: true
            gemm-precision: int8shiftAlphaAll
            alignment: soft
            check-bytearray: true
            ssplit-language: "${model.id.substringBefore('-').substringBefore('_')}"
        """.trimIndent()
    }

    // The engine allows one service in a process, for every model together. Only used from the one
    // thread that loads and translates
    private var service = 0L
    private var modelsLoaded = 0

    private inner class Loaded(config: String) : LoadedTranslator {
        private val model: Long

        init {
            if (service == 0L) service = NativeBridge.createService(workers = 1, cacheSize = 0)
            try {
                model = NativeBridge.loadModel(service, config, ssplitPrefix = null)
                modelsLoaded++
            } catch (e: RuntimeException) {
                closeIfUnused()
                throw e
            }
        }

        override fun translate(text: String, source: String, target: String, prefix: String): String =
            NativeBridge.translate(service, model, arrayOf(text), html = false).single().trim()

        override fun release() {
            NativeBridge.releaseModel(service, model)
            modelsLoaded--
            closeIfUnused()
        }
    }

    private fun closeIfUnused() {
        if (modelsLoaded > 0) return
        NativeBridge.destroyService(service)
        service = 0L
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
        const val FIREFOX = "Firefox"
    }
}
