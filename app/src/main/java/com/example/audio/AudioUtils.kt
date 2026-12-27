package com.example.audio

import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sqrt

object AudioUtils {

    /**
     * Converts interleaved stereo (or mono) 16-bit PCM to mono floats in [-1, 1] at the original
     * sample rate. Resampling is done separately by a [StreamingResampler] that keeps its state
     * across buffers.
     */
    fun toMonoFloats(buffer: ShortArray, readShorts: Int, isStereo: Boolean): FloatArray {
        val validRead = min(readShorts, buffer.size)
        if (validRead <= 0) return FloatArray(0)
        return if (isStereo) {
            val frames = validRead / 2
            FloatArray(frames) { i -> (buffer[i * 2] + buffer[i * 2 + 1]) / 65536.0f }
        } else {
            FloatArray(validRead) { i -> buffer[i] / 32768.0f }
        }
    }

    fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (sample in samples) sum += sample * sample
        return sqrt(sum / samples.size).toFloat()
    }

    /**
     * Calculates the Root Mean Square (RMS) in decibels (0 to 100 dB normalized scale)
     * from a float PCM buffer for live visualizer meters.
     */
    fun calculateDbLevel(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSquares = 0.0
        for (s in samples) {
            val v = s.toDouble()
            if (!v.isNaN() && !v.isInfinite()) {
                sumSquares += (v * v)
            }
        }
        if (sumSquares <= 0.0 || sumSquares.isNaN() || sumSquares.isInfinite()) return 0f
        val rms = sqrt(sumSquares / samples.size)
        if (rms < 0.0001 || rms.isNaN() || rms.isInfinite()) return 0f
        val db = 20.0 * log10(rms) // Typically -60dB to 0dB
        if (db.isNaN() || db.isInfinite()) return 0f
        // Normalize -60dB -> 0%, 0dB -> 100%
        val normalized = ((db + 60.0) / 60.0).toFloat().coerceIn(0f, 1f)
        return normalized * 100f
    }
}
