package com.example.service

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.asr.ModelManager
import com.example.i18n.uiText
import com.example.translate.LoadedTranslator
import com.example.translate.VoxNexusModel
import com.example.translate.translate
import com.k2fsa.sherpa.onnx.OfflineMachineTranslation

/** Loads VoxNexus when it is installed, chosen, known to work here and fits in memory; says so in the app when it can't. */
class VoxNexusLoader(private val context: Context, private val models: ModelManager) {

    suspend fun load(): LoadedTranslator? {
        if (!models.choice.usesTranslator.value || !models.storage.isInstalled(VoxNexusModel)) return null
        val freeMb = freeMemoryMb()
        if (freeMb < VoxNexusModel.memoryMb) {
            return notUsed(uiText(R.string.error_translator_memory, VoxNexusModel.name, VoxNexusModel.memoryMb, freeMb))
        }
        models.reasonNotToLoad(VoxNexusModel)?.let { return notUsed(it) }
        return try {
            // The first translation belongs to the guarded part: a damaged file can end the app only there
            models.crashGuard.guard(VoxNexusModel.id) {
                val model = VoxNexusModel.load(models.storage.directoryOf(VoxNexusModel))
                model.translate("Hello.", "en", "de")
                Loaded(model)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Loading VoxNexus failed", e)
            notUsed(uiText(R.string.error_translator_load, VoxNexusModel.name))
        }
    }

    private fun notUsed(reason: String): LoadedTranslator? {
        AppErrors.report(context, ErrorKind.ENGINE, uiText(R.string.error_translator_title, VoxNexusModel.name), reason)
        return null
    }

    private fun freeMemoryMb(): Long {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        return (memory.availMem - memory.threshold) / (1024L * 1024L)
    }

    private class Loaded(private val model: OfflineMachineTranslation) : LoadedTranslator {
        override fun translate(text: String, source: String, target: String, prefix: String): String = model.translate(text, source, target, prefix)
        override fun release() = model.release()
    }

    private companion object {
        const val TAG = "LocalTranslatorEngine"
    }
}
