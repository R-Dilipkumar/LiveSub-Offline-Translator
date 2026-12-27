package com.example.update

import com.example.BuildConfig
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** A file of a release, with what it must be. */
data class ReleaseFile(val name: String, val size: Long, val sha256: String)

/** What scripts/release.py wrote into update.json: the full APK, and patches from older ones. */
data class ReleaseFiles(val version: String, val apk: ReleaseFile, private val patchesByOldApk: Map<String, ReleaseFile>) {

    /** The patch that turns the installed APK into the new one, or null if there is none. */
    fun patchFor(installedSha256: String): ReleaseFile? = patchesByOldApk[installedSha256]

    companion object {
        @Throws(IOException::class)
        fun parse(json: String): ReleaseFiles = try {
            val root = JSONObject(json)
            if (root.getInt("versionCode") <= BuildConfig.VERSION_CODE) throw IOException("update.json is of an older version")
            val patches = root.getJSONArray("patches")
            ReleaseFiles(
                root.getString("version"),
                fileOf(root.getJSONObject("apk")),
                (0 until patches.length()).map { patches.getJSONObject(it) }.associate { it.getString("fromSha256") to fileOf(it) }
            )
        } catch (e: JSONException) {
            throw IOException("update.json is damaged", e)
        }

        private fun fileOf(json: JSONObject) = ReleaseFile(json.getString("file"), json.getLong("size"), json.getString("sha256"))
    }
}

fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.toHex()
}

/** Writes the new APK to [output]. Throws unless it is exactly the released one. */
@Throws(IOException::class)
fun rebuildApk(installed: File, patch: File, expected: ReleaseFile, output: OutputStream) {
    val digest = MessageDigest.getInstance("SHA-256")
    val checked = DigestOutputStream(output, digest)
    BinaryPatch.apply(installed, patch, checked)
    checked.flush()
    val sha256 = digest.toHex()
    if (sha256 != expected.sha256) throw IOException("The rebuilt app is not the released one: $sha256")
}

private fun MessageDigest.toHex() = digest().joinToString("") { "%02x".format(it) }
