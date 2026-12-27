package com.example.audio

import android.util.Log
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10

/** Watches how loud the captured audio is: finds silence, and logs the levels every 5 seconds. */
class InputLevels {
    private var capturedSamples = 0
    private var sentSamples = 0
    private var capturedSquares = 0.0
    private var sentSquares = 0.0
    private var peak = 0f
    private var clippedSamples = 0
    private var silentSamples = 0

    /** Counts audio as captured. True while nothing but silence has arrived for a while. */
    fun addCaptured(samples: FloatArray): Boolean {
        var chunkPeak = 0f
        for (sample in samples) {
            capturedSquares += sample * sample
            chunkPeak = maxOf(chunkPeak, abs(sample))
        }
        peak = maxOf(peak, chunkPeak)
        capturedSamples += samples.size
        silentSamples = if (chunkPeak > SILENCE_PEAK) 0 else minOf(silentSamples + samples.size, SILENCE_WARNING_SAMPLES)
        return silentSamples >= SILENCE_WARNING_SAMPLES
    }

    /** Counts audio as sent to the recognizer, and logs once 5 seconds have been captured. */
    fun addSent(samples: FloatArray, noiseReducer: NoiseReducer?, noiseReduction: NoiseReduction, droppedChunks: Long) {
        for (sample in samples) {
            sentSquares += sample * sample
            if (abs(sample) >= 0.98f) clippedSamples++
        }
        sentSamples += samples.size
        if (capturedSamples < LOG_EVERY_SAMPLES) return
        // How much quieter the noise remover made the audio, and its cost
        val stats = noiseReducer?.takeStats()
        val noiseText = if (stats == null || noiseReduction == NoiseReduction.OFF) "off"
            else String.format(Locale.US, "%s %.1f dB, %.1f ms per s", noiseReduction.name, stats.reductionDb, stats.msPerSecond)
        Log.i("AudioCaptureService", String.format(
            Locale.US,
            "Input level (5 s): captured %.1f dBFS (peak %.1f), noise removal %s, sent to recognizer %.1f dBFS, clipped %.2f%%, dropped chunks %d",
            dbfs(capturedSquares, capturedSamples), if (peak > 0f) 20 * log10(peak.toDouble()) else -120.0, noiseText,
            dbfs(sentSquares, sentSamples), if (sentSamples > 0) 100.0 * clippedSamples / sentSamples else 0.0, droppedChunks
        ))
        capturedSamples = 0
        sentSamples = 0
        capturedSquares = 0.0
        sentSquares = 0.0
        peak = 0f
        clippedSamples = 0
    }

    private fun dbfs(squares: Double, count: Int) = if (squares <= 0.0 || count == 0) -120.0 else 10 * log10(squares / count)

    private companion object {
        // Nothing louder than this for a while means no sound arrives at all (about -66 dBFS)
        const val SILENCE_PEAK = 0.0005f
        const val SILENCE_WARNING_SAMPLES = 16_000 * 12
        const val LOG_EVERY_SAMPLES = 16_000 * 5
    }
}
