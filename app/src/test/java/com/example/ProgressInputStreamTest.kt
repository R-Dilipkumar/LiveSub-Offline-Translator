package com.example

import com.example.asr.ProgressInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class ProgressInputStreamTest {

    private val data = Random(7).nextBytes(1_000_003)

    @Test
    fun bulkReadsReturnTheSameBytesAndReachHundredPercent() {
        val percents = mutableListOf<Int>()
        val input = ProgressInputStream(ByteArrayInputStream(data), data.size.toLong(), { percents += it }, bufferSize = 4096)
        val output = ByteArrayOutputStream()
        val chunk = ByteArray(1000)
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            output.write(chunk, 0, count)
        }
        assertArrayEquals(data, output.toByteArray())
        assertEquals(100, percents.last())
        assertTrue(percents.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun singleByteReadsReturnTheSameBytes() {
        val small = data.copyOf(10_000)
        val input = ProgressInputStream(ByteArrayInputStream(small), small.size.toLong(), {}, bufferSize = 333)
        val output = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) break
            output.write(value)
        }
        assertArrayEquals(small, output.toByteArray())
    }

    @Test
    fun unknownSizeReportsNothing() {
        var reported = false
        val input = ProgressInputStream(ByteArrayInputStream(data), 0L, { reported = true })
        input.readBytes()
        assertTrue(!reported)
    }
}
