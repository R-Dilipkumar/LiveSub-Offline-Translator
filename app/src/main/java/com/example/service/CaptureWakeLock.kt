package com.example.service

import android.content.Context
import android.os.PowerManager

/** Keeps recognition running while the screen is off or a game is in front. */
class CaptureWakeLock(context: Context) {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiveSub::AudioCaptureWakeLock").apply { setReferenceCounted(false) }

    fun acquire() = lock.acquire(LIMIT_MS)

    fun release() {
        if (lock.isHeld) lock.release()
    }

    private companion object {
        const val LIMIT_MS = 24 * 60 * 60 * 1000L
    }
}
