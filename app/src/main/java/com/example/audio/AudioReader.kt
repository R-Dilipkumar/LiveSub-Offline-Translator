package com.example.audio

import android.os.Process
import android.util.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** How captured audio is cleaned before recognition. */
data class AudioCleanUp(
    val noiseReduction: NoiseReduction = NoiseReduction.DEFAULT,
    val isVoiceIsolationOn: Boolean = true,
    val isQuietVoiceBoostOn: Boolean = true,
    val noiseGate: Float = 0f
)

/**
 * Reads an [AudioInput] on its own high-priority thread, which never waits for recognition or
 * translation: 16 kHz mono, background noise removed, then the rumble filter, boost and noise gate.
 * The cleaned audio comes out of [chunks], which closes when the reading ends.
 *
 * Closes [input] and [noiseReducer] at the end.
 */
class AudioReader(
    private val input: AudioInput,
    // Null: the noise remover is missing or can't be loaded
    private val noiseReducer: NoiseReducer?,
    /** Read for every chunk, so changes apply during a capture. */
    private val cleanUp: () -> AudioCleanUp,
    // Developer option: saves what the speech engine receives
    private val debugFile: File?,
    /** False once this capture was stopped. */
    private val isWanted: () -> Boolean,
    private val onStarted: () -> Unit,
    private val onSilence: (Boolean) -> Unit,
    private val onLevel: (Float) -> Unit,
    /** The recording ended by itself. */
    private val onInterrupted: (reason: String) -> Unit
) {
    private val _chunks = Channel<FloatArray>(BUFFERED_CHUNKS)
    val chunks: ReceiveChannel<FloatArray> = _chunks

    @Volatile var droppedChunks = 0L
        private set

    private val resampler = StreamingResampler(inRate = input.sampleRate, outRate = 16000)
    private val voiceIsolation = VoiceIsolationProcessor()
    private val levels = InputLevels()
    private val thread = thread(name = "AudioCaptureThread", priority = Thread.MAX_PRIORITY, start = false) { read() }

    val isRunning: Boolean get() = thread.isAlive

    fun start() = thread.start()

    /** Waits up to [waitMs] for the reading to end. Blocking. */
    fun stop(waitMs: Long) {
        thread.interrupt()
        thread.join(waitMs)
        // Normally already closed by the thread; closing again does nothing
        _chunks.close()
    }

    private fun read() {
        val debugRecorder = openDebugRecorder()
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            input.record.startRecording()
            onStarted()
            val buffer = ShortArray(4096)
            while (isWanted()) {
                val count = input.record.read(buffer, 0, buffer.size)
                if (count < 0) {
                    // ERROR_DEAD_OBJECT (audio service restarted), ERROR_INVALID_OPERATION, ...: the
                    // recording can't continue, and reading again at once would spin at audio
                    // priority. After Stop this is the normal way out (record released).
                    if (isWanted()) onInterrupted("error $count")
                    break
                }
                val samples = resampler.process(AudioUtils.toMonoFloats(buffer, count, input.isStereo))
                if (samples.isEmpty()) continue
                val cleaned = clean(samples)
                if (cleaned.isEmpty()) continue
                send(cleaned)
                debugRecorder?.write(cleaned)
                onLevel(AudioUtils.calculateDbLevel(cleaned))
            }
        } catch (e: Exception) {
            // A Stop during start-up releases the recording under this thread
            if (isWanted()) onInterrupted(e.localizedMessage ?: e.javaClass.simpleName)
            Log.w(TAG, "Audio reading ended: ${e.message}")
        } finally {
            input.close()
            closeDebugRecorder(debugRecorder)
            noiseReducer?.release()
            _chunks.close()
            onLevel(0f)
        }
    }

    private fun clean(samples: FloatArray): FloatArray {
        val settings = cleanUp()
        onSilence(levels.addCaptured(samples))
        // First the background noise, so the boost lifts the voice and not the noise. It works in
        // 16 ms steps and may hold back a few samples.
        val quieter = noiseReducer?.process(samples, settings.noiseReduction) ?: samples
        val cleaned = if (quieter.isEmpty()) quieter else voiceIsolation.process(
            input = quieter,
            noiseGateThreshold = settings.noiseGate,
            isFilterEnabled = settings.isVoiceIsolationOn,
            boostQuietVoices = settings.isQuietVoiceBoostOn
        )
        levels.addSent(cleaned, noiseReducer, settings.noiseReduction, droppedChunks)
        return cleaned
    }

    /** If the recognizer has fallen behind and the buffer is full, the oldest chunk makes room for the newest. */
    private fun send(samples: FloatArray) {
        if (_chunks.trySend(samples).isSuccess) return
        _chunks.tryReceive()
        _chunks.trySend(samples)
        droppedChunks++
        if (droppedChunks == 1L || droppedChunks % 50L == 0L) {
            Log.w(TAG, "Audio buffer full: dropped $droppedChunks oldest chunk(s) so far; recognizer is falling behind")
        }
    }

    private fun openDebugRecorder(): WavRecorder? {
        if (debugFile == null) return null
        return try {
            debugFile.parentFile?.mkdirs()
            WavRecorder(debugFile)
        } catch (e: IOException) {
            Log.w(TAG, "Could not start debug recording: ${e.message}")
            null
        }
    }

    private fun closeDebugRecorder(recorder: WavRecorder?) {
        try {
            recorder?.close()
        } catch (e: IOException) {
            Log.w(TAG, "Could not finish the debug recording: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "AudioCaptureService"
        // One chunk is up to 4096 shorts read from AudioRecord (~43 ms at 48 kHz stereo, ~256 ms at
        // 16 kHz mono), so this holds roughly 11-60 s of audio
        const val BUFFERED_CHUNKS = 256
    }
}
