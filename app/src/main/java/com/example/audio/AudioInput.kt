package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.util.Log

/** An open recording: the phone's own sound, or the microphone. */
class AudioInput(val record: AudioRecord, val sampleRate: Int, val isStereo: Boolean) {

    /** Safe to call more than once. */
    fun close() {
        try {
            record.stop()
        } catch (e: IllegalStateException) {
            Log.d(TAG, "The recording was not running: ${e.message}")
        }
        record.release()
    }

    companion object {
        private const val TAG = "AudioCaptureService"
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        /** The sound of videos and games, or null if Android gives no recording for it. */
        fun openPhoneAudio(projection: MediaProjection): AudioInput? {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            return listOf(48000, 44100, 16000).firstNotNullOfOrNull { rate -> openPhoneAudio(captureConfig, rate) }
        }

        @SuppressLint("MissingPermission") // checked before Start
        private fun openPhoneAudio(captureConfig: AudioPlaybackCaptureConfiguration, rate: Int): AudioInput? {
            val channels = AudioFormat.CHANNEL_IN_STEREO
            val minBuffer = AudioRecord.getMinBufferSize(rate, channels, ENCODING)
            if (minBuffer <= 0) return null
            return try {
                val record = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(ENCODING).setSampleRate(rate).setChannelMask(channels).build())
                    .setBufferSizeInBytes((minBuffer * 2).coerceAtLeast(4096))
                    .build()
                usable(record, rate, isStereo = true)
            } catch (e: Exception) {
                Log.w(TAG, "No recording at $rate Hz: ${e.message}")
                null
            }
        }

        /** The microphone, or null if another app holds it. */
        @SuppressLint("MissingPermission") // checked before this is called
        fun openMicrophone(): AudioInput? {
            val rate = 16000
            val channels = AudioFormat.CHANNEL_IN_MONO
            val bufferSize = (AudioRecord.getMinBufferSize(rate, channels, ENCODING) * 2).coerceAtLeast(2048)
            return usable(AudioRecord(MediaRecorder.AudioSource.MIC, rate, channels, ENCODING, bufferSize), rate, isStereo = false)
        }

        private fun usable(record: AudioRecord, rate: Int, isStereo: Boolean): AudioInput? {
            if (record.state == AudioRecord.STATE_INITIALIZED) return AudioInput(record, rate, isStereo)
            record.release()
            return null
        }
    }
}
