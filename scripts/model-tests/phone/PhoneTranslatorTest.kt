package com.example

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/** Google ML Kit on the phone: the lines of a jobs file (from, to, text), with the time each took. Downloads the packs it needs. */
class PhoneTranslatorTest {
    @Test
    fun mlKit() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val jobs = JSONArray(File(InstrumentationRegistry.getArguments().getString("jobs")!!).readText())
        val answers = JSONArray()
        (0 until jobs.length()).map(jobs::getJSONObject).groupBy { it.getString("from") to it.getString("to") }.forEach { (pair, lines) ->
            val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(pair.first).setTargetLanguage(pair.second).build())
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            translator.translate("Hello.").await()
            for (line in lines) {
                val started = SystemClock.elapsedRealtime()
                val out = translator.translate(line.getString("text")).await()
                answers.put(JSONObject(line.toString()).put("out", out).put("ms", SystemClock.elapsedRealtime() - started))
            }
            translator.close()
        }
        File(context.filesDir, "mlkit.json").writeText(answers.toString())
    }
}
