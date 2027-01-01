package com.example

import androidx.test.platform.app.InstrumentationRegistry
import com.example.service.FirefoxLoader
import com.example.service.SharedEngines
import com.example.translate.FirefoxCatalog
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The real engine. Runs only in the ARM build (`adb install --abi arm64-v8a`) and with the models in
 * /data/local/tmp/ff/sv-en and ja-en.
 */
class FirefoxEngineTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun twoModelsWorkSideBySide() {
        val folders = listOf("sv-en", "ja-en").map { File("/data/local/tmp/ff/$it") }
        assumeTrue(FirefoxCatalog.forThisPhone(context).languages.isNotEmpty() && folders.all { it.isDirectory })
        val models = FirefoxCatalog.read(context).associateBy { it.id }
        val loader = FirefoxLoader(context, SharedEngines.models(context).crashGuard)
        // Twice: the service is closed with the last model and opened again
        repeat(2) {
            val (swedish, japanese) = folders.map { folder -> loader.load(models.getValue(folder.name), folder).also { assertNotNull(folder.name, it) }!! }
            assertTrue(japanese.translate("もう遅いから、今日は帰ろうよ。", "", "", "").contains("late"))
            assertTrue(swedish.translate("Varför kom du inte idag?", "", "", "").contains("Why"))
            swedish.release()
            assertTrue("the other one goes on", japanese.translate("もう遅いから、今日は帰ろうよ。", "", "", "").contains("late"))
            japanese.release()
        }
    }
}
