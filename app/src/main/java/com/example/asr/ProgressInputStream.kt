package com.example.asr

import java.io.InputStream

class ProgressInputStream(
    private val source: InputStream,
    private val totalBytes: Long,
    private val onPercent: (Int) -> Unit,
    bufferSize: Int = 256 * 1024
) : InputStream() {
    private val buffer = ByteArray(bufferSize)
    private var position = 0
    private var limit = 0
    private var consumed = 0L
    private var lastPercent = -1

    override fun read(): Int {
        if (position >= limit && !fill()) return -1
        return buffer[position++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (position >= limit && !fill()) return -1
        val count = minOf(len, limit - position)
        System.arraycopy(buffer, position, b, off, count)
        position += count
        return count
    }

    override fun available(): Int = limit - position

    override fun close() = source.close()

    private fun fill(): Boolean {
        val read = source.read(buffer, 0, buffer.size)
        if (read <= 0) return false
        position = 0
        limit = read
        consumed += read
        if (totalBytes > 0) {
            val percent = ((consumed * 100) / totalBytes).toInt().coerceIn(0, 100)
            if (percent != lastPercent) {
                lastPercent = percent
                onPercent(percent)
            }
        }
        return true
    }
}
