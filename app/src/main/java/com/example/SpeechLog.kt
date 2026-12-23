package com.example

import android.os.Build
import android.util.Log
import com.sun.jna.NativeLibrary

/**
 * Logs what was said or translated, only on a phone where it was turned on by hand:
 * `adb shell setprop log.tag.<TAG> DEBUG`. System logs end up in bug reports, so speech must
 * never be written there by default, in any build.
 */
inline fun logSpeech(tag: String, message: () -> String) {
    if (Log.isLoggable(tag, Log.DEBUG)) Log.d(tag, message())
}

private const val NATIVE_LOG_SWITCH_TAG = "LocalTranslatorEngine"

/**
 * ML Kit's native translator writes every sentence to the system log, at info level, and has no
 * setting for it. This raises the log level of the whole process to warnings, so LiveSub's own
 * info lines are off too. For debugging, turn it all back on before opening the app:
 * adb shell setprop log.tag.LocalTranslatorEngine DEBUG
 * Android 10 doesn't have this switch.
 */
fun silenceNativeSpeechLogs() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Log.isLoggable(NATIVE_LOG_SWITCH_TAG, Log.DEBUG)) return
    try {
        NativeLibrary.getInstance("log").getFunction("__android_log_set_minimum_priority").invokeInt(arrayOf<Any>(Log.WARN))
    } catch (e: LinkageError) {
        Log.w(NATIVE_LOG_SWITCH_TAG, "Could not silence the native log: ${e.message}")
    }
}
