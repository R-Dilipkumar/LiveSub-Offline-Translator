package com.example.asr

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import com.example.R
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.vosk.Model as VoskNativeModel
import org.vosk.Recognizer as VoskNativeRecognizer

/**
 * The other side of [ModelTrial], in the process ":modeltrial". It may be ended by the speech
 * library at any moment, so it only reads the model and answers: no settings, no ModelManager
 * (two processes must not write the same preferences).
 */
class ModelTrialService : Service() {
    private val thread = HandlerThread("ModelTrial")
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        thread.start()
        messenger = Messenger(Handler(thread.looper) { message ->
            answer(message)
            true
        })
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        thread.quit()
        super.onDestroy()
    }

    private fun answer(message: Message) {
        val error = try {
            tryOut(message.data)
            null
        } catch (t: Throwable) {
            Log.e(TAG, "The model doesn't work", t)
            t.message ?: t.javaClass.simpleName
        }
        try {
            message.replyTo.send(Message.obtain().apply { data = Bundle().apply { putString(ModelTrial.KEY_ERROR, error) } })
        } catch (e: RemoteException) {
            Log.w(TAG, "The app is gone; nobody waits for this trial", e)
        }
    }

    private fun tryOut(request: Bundle) {
        val directory = File(request.getString(ModelTrial.KEY_DIRECTORY)!!)
        val pcm = resources.openRawResource(R.raw.trial_speech).use { it.readBytes() }
        val modelId = request.getString(ModelTrial.KEY_MODEL_ID) ?: return tryVosk(directory, pcm)
        val model = ModelCatalog.models.first { it.id == modelId }
        val files = findModelFiles(model, directory) ?: error("Files are missing or cut off")
        val shorts = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val speech = FloatArray(shorts.remaining()) { shorts[it] / 32768f }
        when (model.mode) {
            RecognitionMode.SPEED -> tryStreaming(files, speech)
            RecognitionMode.ACCURACY -> tryWholePhrase(files, File(request.getString(ModelTrial.KEY_VAD_FILE)!!), speech)
        }
    }

    private fun tryStreaming(files: ResolvedModelFiles, speech: FloatArray) {
        val endpoints = SpeechRecognizerEngine.buildEndpointConfig(
            SpeechRecognizerEngine.DEFAULT_SILENCE_ENDPOINT_DELAY, SpeechRecognizerEngine.DEFAULT_MAX_UTTERANCE_WINDOW
        )
        val recognizer = RecognizerLoader.streaming(files, endpoints)
        val stream = recognizer.createStream()
        stream.acceptWaveform(speech, SAMPLE_RATE)
        stream.inputFinished()
        while (recognizer.isReady(stream)) recognizer.decode(stream)
        recognizer.getResult(stream)
    }

    private fun tryWholePhrase(files: ResolvedModelFiles, vadFile: File, speech: FloatArray) {
        val vad = RecognizerLoader.speechDetector(vadFile)
        for (start in 0..speech.size - RecognizerLoader.VAD_WINDOW step RecognizerLoader.VAD_WINDOW) {
            vad.acceptWaveform(speech.copyOfRange(start, start + RecognizerLoader.VAD_WINDOW))
        }
        val recognizer = RecognizerLoader.wholePhrase(files, languageHint = null)
        val stream = recognizer.createStream()
        stream.acceptWaveform(speech, SAMPLE_RATE)
        recognizer.decode(stream)
        recognizer.getResult(stream)
    }

    private fun tryVosk(directory: File, pcm: ByteArray) {
        val recognizer = VoskNativeRecognizer(VoskNativeModel(directory.absolutePath), SAMPLE_RATE.toFloat())
        recognizer.acceptWaveForm(pcm, pcm.size)
        recognizer.finalResult
    }

    private companion object {
        const val TAG = "ModelTrialService"
        const val SAMPLE_RATE = 16000
    }
}
