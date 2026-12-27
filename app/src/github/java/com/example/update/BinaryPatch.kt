package com.example.update

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Rebuilds a file from an older one and a patch made by bsdiff ("BSDIFF40"): a 32 byte header, then
 * three bzip2 blocks. The control block says, over and over: add this many bytes of the diff block
 * to the old file, take that many from the extra block, move on in the old file.
 */
object BinaryPatch {
    private const val HEADER_BYTES = 32
    private const val CHUNK = 64 * 1024

    @Throws(IOException::class)
    fun apply(old: File, patch: File, output: OutputStream) {
        val header = ByteArray(HEADER_BYTES)
        DataInputStream(patch.inputStream()).use { it.readFully(header) }
        if (String(header, 0, 8, Charsets.US_ASCII) != "BSDIFF40") throw IOException("Not a patch")
        val controlBytes = number(header, 8)
        val diffBytes = number(header, 16)
        val newSize = number(header, 24)
        if (controlBytes < 0 || diffBytes < 0 || newSize < 0) throw IOException("The patch is damaged")

        block(patch, HEADER_BYTES.toLong()).use { control ->
            block(patch, HEADER_BYTES + controlBytes).use { diff ->
                block(patch, HEADER_BYTES + controlBytes + diffBytes).use { extra ->
                    RandomAccessFile(old, "r").use { source -> rebuild(source, control, diff, extra, newSize, output) }
                }
            }
        }
    }

    private fun rebuild(
        old: RandomAccessFile, control: DataInputStream, diff: DataInputStream, extra: DataInputStream,
        newSize: Long, output: OutputStream
    ) {
        val step = ByteArray(24)
        val added = ByteArray(CHUNK)
        val from = ByteArray(CHUNK)
        val oldSize = old.length()
        var oldPosition = 0L
        var written = 0L
        while (written < newSize) {
            control.readFully(step)
            val toAdd = number(step, 0)
            val toCopy = number(step, 8)
            if (toAdd < 0 || toCopy < 0 || toAdd + toCopy > newSize - written) throw IOException("The patch is damaged")
            if (oldPosition < 0 || toAdd > oldSize - oldPosition) throw IOException("The patch is for another file")
            old.seek(oldPosition)
            inChunks(toAdd) { count ->
                diff.readFully(added, 0, count)
                old.readFully(from, 0, count)
                for (i in 0 until count) added[i] = (added[i] + from[i]).toByte()
                output.write(added, 0, count)
            }
            inChunks(toCopy) { count ->
                extra.readFully(added, 0, count)
                output.write(added, 0, count)
            }
            written += toAdd + toCopy
            oldPosition += toAdd + number(step, 16)
        }
    }

    private inline fun inChunks(bytes: Long, use: (count: Int) -> Unit) {
        var left = bytes
        while (left > 0) {
            val count = minOf(left, CHUNK.toLong()).toInt()
            use(count)
            left -= count
        }
    }

    /** Each bzip2 block ends by itself, so where the next one starts doesn't matter. */
    private fun block(patch: File, start: Long): DataInputStream {
        val input = patch.inputStream().buffered(CHUNK)
        try {
            var left = start
            while (left > 0) left -= input.skip(left).also { if (it <= 0) throw EOFException("The patch is cut off") }
            return DataInputStream(BZip2CompressorInputStream(input))
        } catch (e: IOException) {
            input.close()
            throw e
        }
    }

    /** 8 bytes, lowest first; the top bit is the sign. */
    private fun number(bytes: ByteArray, start: Int): Long {
        var value = (bytes[start + 7].toInt() and 0x7F).toLong()
        for (i in 6 downTo 0) value = (value shl 8) or (bytes[start + i].toInt() and 0xFF).toLong()
        return if (bytes[start + 7] < 0) -value else value
    }
}
