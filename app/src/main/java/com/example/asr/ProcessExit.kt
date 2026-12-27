package com.example.asr

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log

/** How the app's last run ended, as far as it matters for a model that was loading then. */
enum class LastExit {
    /** Native code aborted or exited the app: the model can't be loaded. */
    CRASHED,
    /** Android killed the app, usually for memory: the files are fine, but the model may be too big. */
    KILLED,
    /** Closed, updated or stopped by the user: nothing to do with the model. */
    ORDINARY,
    /** Android 10, or no record. */
    UNKNOWN
}

object ProcessExit {
    private const val TAG = "ProcessExit"

    /** Of [processName] only: a model that ends its trial process says nothing about the app itself. */
    fun last(context: Context, processName: String = context.packageName, since: Long = 0L): LastExit {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return LastExit.UNKNOWN
        return try {
            val activityManager = context.getSystemService(ActivityManager::class.java) ?: return LastExit.UNKNOWN
            val exit = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 0)
                .firstOrNull { it.processName == processName && it.timestamp >= since }
                ?: return LastExit.UNKNOWN
            Log.i(TAG, "Last exit of $processName: reason ${exit.reason} (${exit.description})")
            fromReason(exit.reason)
        } catch (e: Exception) {
            Log.w(TAG, "Could not read why the app last stopped: ${e.message}")
            LastExit.UNKNOWN
        }
    }

    internal fun fromReason(reason: Int): LastExit = when (reason) {
        // The speech library calls exit() on some model files instead of crashing
        ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_EXIT_SELF -> LastExit.CRASHED
        ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> LastExit.KILLED
        else -> LastExit.ORDINARY
    }
}
