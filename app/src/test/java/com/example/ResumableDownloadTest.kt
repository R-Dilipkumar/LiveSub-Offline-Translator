package com.example

import com.example.asr.HttpStatusException
import com.example.asr.ResumableDownload
import com.example.asr.downloadErrorMessage
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Against a real HTTP server that drops connections, changes the file, or refuses. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResumableDownloadTest {
    @get:Rule val folder = TemporaryFolder()

    private val content = ByteArray(300_000) { (it * 31).toByte() }
    private val ranges = CopyOnWriteArrayList<String?>()
    private lateinit var server: HttpServer
    private lateinit var part: File

    @Before
    fun setUp() {
        part = File(folder.root, "model.archive")
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    }

    @After
    fun tearDown() = server.stop(0)

    private fun serve(handler: (HttpExchange, attempt: Int) -> Unit) {
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/file") { exchange ->
            ranges.add(exchange.requestHeaders.getFirst("Range"))
            try {
                handler(exchange, ranges.size)
            } catch (_: IOException) {
                // The client went away
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    private fun download() = ResumableDownload(
        OkHttpClient(), "http://127.0.0.1:${server.address.port}/file", part, retryDelaysMs = listOf(1L, 1L)
    )

    /** Sends [data] from the requested position, but only [upTo] bytes of it. */
    private fun HttpExchange.sendFrom(data: ByteArray, etag: String, upTo: Int = Int.MAX_VALUE) {
        val start = requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
            ?.takeIf { requestHeaders.getFirst("If-Range") == etag } ?: 0
        responseHeaders.add("ETag", etag)
        val rest = data.copyOfRange(start, data.size)
        sendResponseHeaders(if (start > 0) 206 else 200, rest.size.toLong())
        responseBody.write(rest, 0, minOf(upTo, rest.size))
        responseBody.flush()
    }

    @Test
    fun aDroppedConnectionContinuesWhereItStopped() = runBlocking {
        serve { exchange, attempt -> exchange.sendFrom(content, "\"v1\"", if (attempt == 1) 100_000 else Int.MAX_VALUE) }
        var last = 0L to 0L
        var waits = 0
        download().run(onWaiting = { waits++ }) { done, total -> last = done to total }
        assertArrayEquals(content, part.readBytes())
        assertEquals("the lost connection is reported once", 1, waits)
        assertEquals(content.size.toLong() to content.size.toLong(), last)
        assertEquals(null, ranges.first())
        assertTrue("second request must ask for the rest, got ${ranges[1]}", ranges[1]!!.startsWith("bytes=") && ranges[1] != "bytes=0-")
    }

    @Test
    fun whatIsLeftAfterAFailureIsContinuedByTheNextRun() = runBlocking {
        var isBroken = true
        serve { exchange, attempt ->
            if (isBroken && attempt > 1) exchange.sendResponseHeaders(503, -1) else exchange.sendFrom(content, "\"v1\"", if (isBroken) 90_000 else Int.MAX_VALUE)
        }
        val error = runCatching { download().run { _, _ -> } }.exceptionOrNull()
        assertEquals(503, (error as HttpStatusException).code)
        val kept = download().partialBytes()
        assertTrue("kept $kept bytes", kept > 0)

        isBroken = false
        download().run { _, _ -> }
        assertArrayEquals(content, part.readBytes())
        assertEquals("bytes=$kept-", ranges.last())
        assertEquals("a finished download is no longer 'partial'", 0L, download().partialBytes())
    }

    @Test
    fun aFileThatChangedOnTheServerIsDownloadedFromTheStart() = runBlocking {
        val newContent = ByteArray(200_000) { 7 }
        serve { exchange, attempt ->
            if (attempt == 1) exchange.sendFrom(content, "\"v1\"", 100_000) else exchange.sendFrom(newContent, "\"v2\"")
        }
        download().run { _, _ -> }
        assertArrayEquals(newContent, part.readBytes())
    }

    @Test
    fun aMissingFileIsNotRetried() = runBlocking {
        serve { exchange, _ -> exchange.sendResponseHeaders(404, -1) }
        val error = runCatching { download().run { _, _ -> } }.exceptionOrNull()
        assertEquals(404, (error as HttpStatusException).code)
        assertEquals(1, ranges.size)
        assertTrue(downloadErrorMessage(error, canContinue = false).contains("no longer on the server"))
    }

    @Test
    fun cancelStopsARunningDownload() = runBlocking {
        serve { exchange, _ ->
            exchange.responseHeaders.add("ETag", "\"v1\"")
            exchange.sendResponseHeaders(200, content.size.toLong())
            exchange.responseBody.write(content, 0, 50_000)
            exchange.responseBody.flush()
            Thread.sleep(5_000)
        }
        val download = download()
        val running = async(Dispatchers.IO) { runCatching { download.run { _, _ -> } }.exceptionOrNull() }
        while (part.length() < 50_000) delay(10)
        val cancelledAt = System.currentTimeMillis()
        download.cancel()
        assertTrue(running.await() is CancellationException)
        assertTrue("took ${System.currentTimeMillis() - cancelledAt} ms", System.currentTimeMillis() - cancelledAt < 2_000)
        download.discard()
        assertFalse(part.exists())
    }

    @Test
    fun errorsAreSaidInPlainWords() {
        assertTrue(downloadErrorMessage(java.net.UnknownHostException("github.com"), true).startsWith("No internet connection."))
        assertTrue(downloadErrorMessage(IOException("write failed: ENOSPC (No space left on device)"), true).contains("storage is full"))
        assertTrue(downloadErrorMessage(java.net.SocketTimeoutException("timeout"), true).contains("tap Continue"))
        assertFalse(downloadErrorMessage(java.net.SocketTimeoutException("timeout"), false).contains("Continue"))
    }
}
