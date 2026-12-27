package com.example.update

import com.example.BuildConfig
import com.example.toHex
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** A file of a release, with what it must be. */
data class ReleaseFile(val name: String, val size: Long, val sha256: String)

/** One line of what is new in a release. */
data class ReleaseChange(val text: String, val isMajor: Boolean)

/** What scripts/release.py wrote into update.json: the full APK, patches from older ones, and what is new. */
data class ReleaseFiles(
    val version: String,
    val apk: ReleaseFile,
    private val patchesByOldApk: Map<String, ReleaseFile>,
    val changes: List<ReleaseChange>
) {

    /** The patch that turns the installed APK into the new one, or null if there is none. */
    fun patchFor(installedSha256: String): ReleaseFile? = patchesByOldApk[installedSha256]

    companion object {
        @Throws(IOException::class)
        fun parse(json: String): ReleaseFiles = try {
            val root = JSONObject(json)
            if (root.getInt("versionCode") <= BuildConfig.VERSION_CODE) throw IOException("update.json is of an older version")
            val patches = root.getJSONArray("patches")
            val changes = root.optJSONArray("changes") ?: JSONArray()
            ReleaseFiles(
                root.getString("version"),
                fileOf(root.getJSONObject("apk")),
                (0 until patches.length()).map { patches.getJSONObject(it) }.associate { it.getString("fromSha256") to fileOf(it) },
                (0 until changes.length()).map { changes.getJSONObject(it) }.map { ReleaseChange(it.getString("text"), it.getBoolean("major")) }
            )
        } catch (e: JSONException) {
            throw IOException("update.json is damaged", e)
        }

        private fun fileOf(json: JSONObject) = ReleaseFile(json.getString("file"), json.getLong("size"), json.getString("sha256"))
    }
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
