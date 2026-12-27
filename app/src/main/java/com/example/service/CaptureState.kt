package com.example.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What is being listened to. */
enum class CaptureSource { PHONE_AUDIO, MICROPHONE }

/** What the capture service is doing, for the screens. Only [AudioCaptureService] changes it. */
object CaptureState {
    internal val running = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = running.asStateFlow()

    internal val currentSource = MutableStateFlow<CaptureSource?>(null)
    /** Which source the running capture uses, or null when nothing is captured. */
    val source: StateFlow<CaptureSource?> = currentSource.asStateFlow()

    internal val preparing = MutableStateFlow(false)
    /** True from Start until audio really is being listened to (the speech model may still load). */
    val isPreparing: StateFlow<Boolean> = preparing.asStateFlow()

    internal val silent = MutableStateFlow(false)
    /** True while capturing but only silence arrives (nothing plays, or the app blocks capture). */
    val hearsNothing: StateFlow<Boolean> = silent.asStateFlow()

    internal val level = MutableStateFlow(0f)
    val levelDb: StateFlow<Float> = level.asStateFlow()

    internal fun reset() {
        running.value = false
        currentSource.value = null
        preparing.value = false
        silent.value = false
        level.value = 0f
    }
}
