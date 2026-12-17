package com.example.asr

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.R
import com.example.i18n.uiText
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class VoskLocalModel(val id: String, val name: String, val directory: File)

class VoskModelStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("vosk_model_store", Context.MODE_PRIVATE)
    private val root = File(context.filesDir, "vosk_models").apply { mkdirs() }

    private val _models = MutableStateFlow<List<VoskLocalModel>>(emptyList())
    val models: StateFlow<List<VoskLocalModel>> = _models.asStateFlow()
    private val _selectedId = MutableStateFlow(prefs.getString("selected_id", null))
    val selectedId: StateFlow<String?> = _selectedId.asStateFlow()
    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        switchOffModelThatCrashedOnLoad()
        deleteUnfinishedImports()
        refresh()
    }

    private fun deleteUnfinishedImports() {
        root.listFiles()?.filter { it.isDirectory && it.name.endsWith(".tmp") }?.forEach {
            Log.i("VoskModelStore", "Removing an unfinished import: ${it.name}")
            it.deleteRecursively()
        }
        context.cacheDir.listFiles()?.filter { it.name.startsWith("vosk_") && it.name.endsWith(".zip") }?.forEach {
            it.delete()
        }
    }

    fun <T> loadGuarded(id: String, load: () -> T): T {
        prefs.edit().putString(KEY_LOADING_ID, id).commit()
        try {
            return load()
        } finally {
            prefs.edit().remove(KEY_LOADING_ID).commit()
        }
    }

    private fun switchOffModelThatCrashedOnLoad() {
        val crashedId = prefs.getString(KEY_LOADING_ID, null) ?: return
        prefs.edit().remove(KEY_LOADING_ID).commit()
        if (ProcessExit.lastExitWasNativeCrash(context) == false) {
            Log.w("VoskModelStore", "The app stopped while loading Vosk model $crashedId, but not from a crash in native code; keeping it")
            return
        }
        Log.e("VoskModelStore", "Loading Vosk model $crashedId crashed the app last time; switching it off")
        if (_selectedId.value == crashedId) select(null)
        _error.value = uiText(R.string.ui_the_imported_vosk_model_crashed_the_app)
    }

    fun refresh() {
        _models.value = root.listFiles()?.filter { it.isDirectory && !it.name.endsWith(".tmp") }
            ?.map { VoskLocalModel(it.name, prefs.getString("name_" + it.name, it.name) ?: it.name, it) }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        if (_selectedId.value != null && _models.value.none { it.id == _selectedId.value }) {
            select(null)
        }
    }

    fun select(id: String?) {
        _selectedId.value = id
        prefs.edit().putString("selected_id", id).apply()
    }

    fun selected(): VoskLocalModel? = _models.value.firstOrNull { it.id == _selectedId.value }

    suspend fun importZip(uri: Uri, fileName: String?): Boolean = withContext(Dispatchers.IO) {
        if (_importing.value) return@withContext false
        _importing.value = true
        _error.value = null
        val id = "vosk_" + UUID.randomUUID().toString()
        val archive = File(context.cacheDir, id + ".zip")
        val staging = File(root, id + ".tmp")
        val destination = File(root, id)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(archive).use { output -> input.copyTo(output) }
            } ?: throw IOException(uiText(R.string.ui_could_not_open_the_selected_zip_file))
            staging.mkdirs()
            extractZip(archive, staging)
            val children = staging.listFiles().orEmpty().filterNot { it.name == "__MACOSX" }
            val modelRoot = if (children.size == 1 && children[0].isDirectory) children[0] else staging
            if (!isVoskModel(modelRoot)) throw IOException(uiText(R.string.ui_this_zip_is_not_a_vosk_model))
            if (modelRoot == staging) {
                if (!staging.renameTo(destination)) throw IOException(uiText(R.string.ui_could_not_install_the_imported_model))
            } else {
                if (!modelRoot.renameTo(destination)) throw IOException(uiText(R.string.ui_could_not_install_the_imported_model))
                staging.deleteRecursively()
            }
            val displayName = fileName.orEmpty().substringBeforeLast('.').ifBlank { "Vosk model" }
            prefs.edit().putString("name_" + id, displayName).apply()
            refresh()
            select(id)
            true
        } catch (t: Exception) {
            staging.deleteRecursively()
            destination.deleteRecursively()
            _error.value = t.localizedMessage ?: uiText(R.string.ui_could_not_import_vosk_model)
            Log.e("VoskModelStore", "Vosk ZIP import failed", t)
            false
        } finally {
            archive.delete()
            staging.deleteRecursively()
            _importing.value = false
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        File(root, id).deleteRecursively()
        prefs.edit().remove("name_" + id).apply()
        if (_selectedId.value == id) select(null)
        refresh()
    }

    private fun isVoskModel(dir: File): Boolean =
        File(dir, "am/final.mdl").isFile || File(dir, "final.mdl").isFile

    private fun extractZip(zip: File, target: File) {
        val canonicalRoot = target.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        ZipInputStream(BufferedInputStream(FileInputStream(zip))).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                val outputFile = File(target, entry.name)
                val canonical = outputFile.canonicalPath
                if (!canonical.startsWith(canonicalRoot)) throw SecurityException(uiText(R.string.ui_invalid_zip_entry_path))
                if (entry.isDirectory) outputFile.mkdirs() else {
                    outputFile.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(outputFile)).use { output ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
    }

    private companion object {
        const val KEY_LOADING_ID = "loading_id"
    }
}
