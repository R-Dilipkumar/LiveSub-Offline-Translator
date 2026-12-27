package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.service.NotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("LiveSub", appName)
    }

    @Test
    fun `verify notification helper creates capture notification`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val microphone = NotificationHelper.buildCaptureNotification(context, com.example.service.CaptureSource.MICROPHONE)
        assertEquals("Listening through the microphone", microphone.extras.getString("android.text"))
        val phone = NotificationHelper.buildCaptureNotification(context, com.example.service.CaptureSource.PHONE_AUDIO)
        assertEquals("Listening to this phone's audio", phone.extras.getString("android.text"))
        // An error before the first Start needs its channel too, or Android drops it
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        assertNotNull(manager.getNotificationChannel(NotificationHelper.CHANNEL_ERROR_ID))
    }

    @Test
    fun `verify offline dictionary translation fallback operates without google services`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = com.example.translate.LocalTranslatorEngine(context)
        val translated = engine.fallbackOfflineTranslate("こんにちは", "ja", "en")
        assertEquals("Hello", translated)

        val spanishTranslated = engine.fallbackOfflineTranslate("gracias", "es", "en")
        assertEquals("Thank you", spanishTranslated)
    }

    @Test
    fun `verify speech recognizer engine transitions to error when model not ready`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val modelManager = com.example.asr.ModelManager(context)
        val speechEngine = com.example.asr.SpeechRecognizerEngine(context, modelManager, com.example.asr.VoskModelStore(context))

        val ready = kotlinx.coroutines.runBlocking { speechEngine.initEngine() }
        assertEquals(false, ready)
        val state = speechEngine.engineState.value
        org.junit.Assert.assertTrue(state is com.example.asr.RecognizerState.Error)
        assertEquals(
            "${modelManager.choice.selectedModel.value.name} isn't downloaded yet. Get it in Models.",
            (state as com.example.asr.RecognizerState.Error).message
        )
    }

    @Test
    fun `verify speech recognizer initial state is NotReady before initialization`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val modelManager = com.example.asr.ModelManager(context)
        val speechEngine = com.example.asr.SpeechRecognizerEngine(context, modelManager, com.example.asr.VoskModelStore(context))

        val state = speechEngine.engineState.value
        org.junit.Assert.assertTrue(
            "Speech engine must initialize in NotReady state on boot",
            state is com.example.asr.RecognizerState.NotReady
        )
    }
}

