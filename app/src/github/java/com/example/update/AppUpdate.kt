package com.example.update

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks for a newer release on GitHub. Asks only for the address of the latest release and sends
 * nothing about the user or the phone.
 */
object AppUpdate {
    private const val REPO = "https://github.com/R-Dilipkumar/LiveSub-Offline-Translator"
    private const val TIMEOUT_MS = 8_000

    fun downloadUrl(version: String) = addressOf(version, "LiveSub-v$version.apk")

    fun addressOf(version: String, file: String) = "$REPO/releases/download/v$version/$file"

    /** Sizes, checksums and patches of a release. Fails for releases made before small updates. */
    @Throws(IOException::class)
    fun releaseFiles(version: String): ReleaseFiles =
        ask(addressOf(version, "update.json")) { connection ->
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            ReleaseFiles.parse(connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8))
        }

    /** The newest released version if it is newer than [current], else null. */
    @Throws(IOException::class)
    fun newerThan(current: String): String? = ask("$REPO/releases/latest") { connection ->
        // The page redirects to ".../releases/tag/v1.6.0". GitHub's API would say the same, but
        // allows only 60 questions an hour for everyone behind one mobile network address.
        connection.requestMethod = "HEAD"
        connection.instanceFollowRedirects = false
        val address = connection.getHeaderField("Location") ?: throw IOException("No latest release (HTTP ${connection.responseCode})")
        val latest = versionIn(address) ?: throw IOException("No version in $address")
        latest.takeIf { isNewer(it, current) }
    }

    private fun <T> ask(address: String, read: (HttpURLConnection) -> T): T {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "LiveSub")
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    internal fun versionIn(address: String): String? = Regex("/releases/tag/v(\\d+(?:\\.\\d+)*)$").find(address)?.groupValues?.get(1)

    internal fun isNewer(version: String, current: String): Boolean {
        val (new, old) = listOf(version, current).map { text -> text.split('.').map { it.toIntOrNull() ?: 0 } }
        for (i in 0 until maxOf(new.size, old.size)) {
            val difference = (new.getOrNull(i) ?: 0) - (old.getOrNull(i) ?: 0)
            if (difference != 0) return difference > 0
        }
        return false
    }
}
