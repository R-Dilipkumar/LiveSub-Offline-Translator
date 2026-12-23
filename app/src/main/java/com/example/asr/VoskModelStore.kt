package com.example.asr

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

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
            prefs.edit().remove(KEY_LOADING_ID).remove(KEY_STRUCK_ID).commit()
        }
    }

    internal fun switchOffModelThatCrashedOnLoad(lastExit: () -> LastExit = { ProcessExit.last(context) }) {
        val crashedId = prefs.getString(KEY_LOADING_ID, null) ?: return
        prefs.edit().remove(KEY_LOADING_ID).commit()
        val exit = lastExit()
        // Killed or unknown (Android 10) proves nothing the first time; twice in a row does
        val isSecondTime = prefs.getString(KEY_STRUCK_ID, null) == crashedId
        if (exit == LastExit.ORDINARY || (exit != LastExit.CRASHED && !isSecondTime)) {
            Log.w("VoskModelStore", "The app stopped while loading Vosk model $crashedId ($exit); keeping it")
            if (exit != LastExit.ORDINARY) prefs.edit().putString(KEY_STRUCK_ID, crashedId).commit()
            return
        }
        prefs.edit().remove(KEY_STRUCK_ID).commit()
        Log.e("VoskModelStore", "Loading Vosk model $crashedId crashed the app last time; switching it off")
        if (_selectedId.value == crashedId) select(null)
        _error.value = "Loading the imported model made LiveSub close, so it was switched off. It may be too big for this phone."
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
        val staging = File(root, id + ".tmp")
        val destination = File(root, id)
        try {
            staging.mkdirs()
            // Unpacked straight from the chosen file: copying it first needed the space twice
            context.contentResolver.openInputStream(uri)?.use { extractZip(it, staging) }
                ?: throw IOException("The ZIP file could not be opened.")
            val children = staging.listFiles().orEmpty().filterNot { it.name == "__MACOSX" }
            val modelRoot = if (children.size == 1 && children[0].isDirectory) children[0] else staging
            if (!isVoskModel(modelRoot)) throw IOException("This ZIP is not a Vosk model (no final.mdl found).")
            if (modelRoot == staging) {
                if (!staging.renameTo(destination)) throw IOException("Could not install the imported model.")
            } else {
                if (!modelRoot.renameTo(destination)) throw IOException("Could not install the imported model.")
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
            _error.value = when {
                t.isStorageFull() -> "Not enough storage to unpack this model. Free some space and import it again."
                t is IOException -> t.localizedMessage ?: "The model could not be imported."
                else -> "The model could not be imported (${t.localizedMessage ?: t.javaClass.simpleName})."
            }
            Log.e("VoskModelStore", "Vosk ZIP import failed", t)
            false
        } finally {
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

    internal fun extractZip(zip: InputStream, target: File) {
        val canonicalRoot = target.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        ZipInputStream(BufferedInputStream(zip)).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                val outputFile = File(target, entry.name)
                val canonical = outputFile.canonicalPath
                if (!canonical.startsWith(canonicalRoot)) throw SecurityException("Invalid ZIP entry path.")
                if (entry.isDirectory) outputFile.mkdirs() else {
                    outputFile.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(outputFile)).use { output ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            written += count
                            // Leave the phone room to work: a full disk breaks other apps too
                            if (written >= CHECK_SPACE_BYTES) {
                                written = 0L
                                if (target.usableSpace < MIN_FREE_BYTES) throw IOException("ENOSPC")
                            }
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
        const val KEY_STRUCK_ID = "struck_id"
        const val MIN_FREE_BYTES = 100L * 1024 * 1024
        const val CHECK_SPACE_BYTES = 16L * 1024 * 1024
    }
}
