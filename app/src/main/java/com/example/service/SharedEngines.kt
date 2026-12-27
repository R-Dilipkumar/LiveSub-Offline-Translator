package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import com.example.asr.EndpointSettings
import com.example.asr.ModelManager
import com.example.asr.RecognitionMode
import com.example.asr.SpeechRecognizerEngine
import com.example.asr.VoskModelStore
import com.example.data.AppSettings
import com.example.translate.LocalTranslatorEngine
import com.example.translate.TranslationPace
import kotlinx.coroutines.flow.combine

/**
 * The speech and translation engines and the model stores: one of each per process, because a
 * loaded model takes hundreds of MB and the app, the tile and the capture service share it.
 */
@SuppressLint("StaticFieldLeak") // they hold the application context, which lives as long as the process
object SharedEngines {
    private class Engines(context: Context) {
        val models by lazy { ModelManager(context) }
        val voskModels by lazy { VoskModelStore(context) }
        val speech by lazy { SpeechRecognizerEngine(context, models, voskModels) }
        val translator by lazy {
            LocalTranslatorEngine(
                context, FirefoxLoader(context, models.crashGuard)::load, models.crashGuard::isFirefoxAllowed,
                models.isTranslatorInstalled.combine(models.choice.usesTranslator) { isInstalled, isUsed -> isInstalled && isUsed },
                VoxNexusLoader(context, models)::load
            )
        }
    }

    // @Volatile: the tile and the app can ask for them at the same time
    @Volatile private var engines: Engines? = null

    private fun engines(context: Context): Engines = engines ?: synchronized(this) {
        engines ?: Engines(context.applicationContext).also { engines = it }
    }

    fun models(context: Context): ModelManager = engines(context).models
    fun voskModels(context: Context): VoskModelStore = engines(context).voskModels
    fun speech(context: Context): SpeechRecognizerEngine = engines(context).speech
    fun translator(context: Context): LocalTranslatorEngine = engines(context).translator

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
        translator(context).pace = paceOf(settings, isWordByWord = voskModels(context).selectedId.value != null || models(context).choice.mode.value == RecognitionMode.SPEED)
    }
}

/** The chosen pace. Until one is chosen: who picked a word-by-word model wants the words at once. */
fun paceOf(settings: AppSettings, isWordByWord: Boolean): TranslationPace =
    settings.translationPace?.let(TranslationPace::fromCode) ?: if (isWordByWord) TranslationPace.FAST else TranslationPace.SMOOTH
