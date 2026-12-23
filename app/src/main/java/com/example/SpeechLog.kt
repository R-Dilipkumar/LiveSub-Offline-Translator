package com.example

import android.util.Log

/**
 * Logs what was said or translated, only on a phone where it was turned on by hand:
 * `adb shell setprop log.tag.<TAG> DEBUG`. System logs end up in bug reports, so speech must
 * never be written there by default, in any build.
 */
inline fun logSpeech(tag: String, message: () -> String) {
    if (Log.isLoggable(tag, Log.DEBUG)) Log.d(tag, message())
}
