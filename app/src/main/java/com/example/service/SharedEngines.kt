package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import com.example.asr.EndpointSettings
import com.example.asr.ModelManager
import com.example.asr.SpeechRecognizerEngine
import com.example.asr.VoskModelStore
import com.example.data.AppSettings
import com.example.translate.LocalTranslatorEngine

/**
 * The speech and translation engines and the model stores: one of each per process, because a
 * loaded model takes hundreds of MB and the app, the tile and the capture service share it.
 */
@SuppressLint("StaticFieldLeak") // they hold the application context, which lives as long as the process
object SharedEngines {
    // @Volatile: the tile and the app can ask for them at the same time
    @Volatile private var modelManager: ModelManager? = null
    @Volatile private var voskModelStore: VoskModelStore? = null
    @Volatile private var speechEngine: SpeechRecognizerEngine? = null
    @Volatile private var translatorEngine: LocalTranslatorEngine? = null

    fun models(context: Context): ModelManager = modelManager ?: synchronized(this) {
        modelManager ?: ModelManager(context.applicationContext).also { modelManager = it }
    }

    fun voskModels(context: Context): VoskModelStore = voskModelStore ?: synchronized(this) {
        voskModelStore ?: VoskModelStore(context.applicationContext).also { voskModelStore = it }
    }

    fun speech(context: Context): SpeechRecognizerEngine = speechEngine ?: synchronized(this) {
        speechEngine ?: SpeechRecognizerEngine(context.applicationContext, models(context), voskModels(context)).also { speechEngine = it }
    }

    fun translator(context: Context): LocalTranslatorEngine = translatorEngine ?: synchronized(this) {
        translatorEngine ?: LocalTranslatorEngine(context.applicationContext).also { translatorEngine = it }
    }

    /** Passes the saved recognition settings to the engines. A loaded model uses them from the next Start. */
    fun applySettings(context: Context, settings: AppSettings) {
        speech(context).apply {
            endpointSettings = EndpointSettings(
                settings.silenceEndpointDelay, settings.maxUtteranceWindow, settings.noSpeechRestartDelay, settings.minSentenceLength
            )
            singleCharacterMode = settings.singleCharacterMode
            joinSentencePieces = settings.isSentenceJoiningEnabled
            filterNoiseText = settings.isNoiseTextFilterEnabled
            isAntiFreezeWatchdogEnabled = settings.isAntiFreezeWatchdogEnabled
        }
        translator(context).confidenceThreshold = settings.languageIdConfidence
    }
}
