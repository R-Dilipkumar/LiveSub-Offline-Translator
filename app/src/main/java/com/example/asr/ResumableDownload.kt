package com.example.asr

import android.system.ErrnoException
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** True when a write failed because the phone's storage is full. */
fun Throwable.isStorageFull(): Boolean = generateSequence(this) { it.cause }.any {
    (it is ErrnoException && it.errno == OsConstants.ENOSPC) || it.message?.contains("ENOSPC") == true
}

/**
 * Downloads one big file to [part]. A dropped connection is retried and continues where it
 * stopped; what is already there also survives a failure or an app restart, so the next [run]
 * continues it. The server's ETag, kept next to the file, makes sure both halves come from the
 * same version: if the file changed on the server, the download starts over.
 */
class ResumableDownload(
    private val client: OkHttpClient,
    private val url: String,
    private val part: File,
    private val retryDelaysMs: List<Long> = listOf(1_000L, 3_000L, 8_000L, 15_000L)
) {
    private val etagFile = File(part.path + ETAG_SUFFIX)
    @Volatile private var call: Call? = null
    @Volatile private var cancelled = false

    /** Bytes that the next [run] will not have to download again. */
    fun partialBytes(): Long = if (etagFile.exists()) part.length() else 0L

    fun discard() {
        part.delete()
        etagFile.delete()
    }

    /** Stops a running [run], which then throws [CancellationException]. */
    fun cancel() {
        cancelled = true
        call?.cancel()
    }

    /**
     * Blocking; call it off the main thread. [onWaiting] is called when the connection was lost
     * and it waits to try again. Throws [IOException] once retrying doesn't help.
     */
    suspend fun run(onWaiting: () -> Unit = {}, onProgress: (done: Long, total: Long) -> Unit) {
        var failures = 0
        while (true) {
            val before = part.length()
            try {
                attempt(onProgress)
                etagFile.delete()
                return
            } catch (e: IOException) {
                if (cancelled) throw CancellationException("Download cancelled")
                val isPermanent = e.isStorageFull() || (e is HttpStatusException && e.code in 400..499 && e.code != RANGE_REFUSED)
                if (part.length() > before) failures = 0
                if (isPermanent || failures >= retryDelaysMs.size) throw e
                onWaiting()
                delay(retryDelaysMs[failures])
                failures++
            }
            if (cancelled) throw CancellationException("Download cancelled")
        }
    }

    private fun attempt(onProgress: (Long, Long) -> Unit) {
        val have = partialBytes()
        val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
        if (have > 0) {
            request.header("Range", "bytes=$have-").header("If-Range", etagFile.readText())
        }
        val newCall = client.newCall(request.build())
        call = newCall
        if (cancelled) newCall.cancel()
        newCall.execute().use { response ->
            if (response.code == RANGE_REFUSED) discard()
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val body = response.body ?: throw IOException("Empty response")
            val isContinued = response.code == PARTIAL_CONTENT
            if (!isContinued) startOver(response)
            var done = if (isContinued) have else 0L
            val total = if (body.contentLength() > 0) done + body.contentLength() else 0L
            onProgress(done, total)
            body.byteStream().use { input ->
                FileOutputStream(part, isContinued).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("The download ended early")
        }
    }

    private fun startOver(response: Response) {
        discard()
        // Weak tags don't promise identical bytes, so such a download can't be continued
        val etag = response.header("ETag")?.takeUnless { it.startsWith("W/") }
        if (etag != null) etagFile.writeText(etag)
    }

    companion object {
        const val ETAG_SUFFIX = ".etag"
        private const val BUFFER_BYTES = 64 * 1024
        private const val PARTIAL_CONTENT = 206
        private const val RANGE_REFUSED = 416
    }
}
