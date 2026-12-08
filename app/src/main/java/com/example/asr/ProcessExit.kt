package com.example.asr

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log

object ProcessExit {
    private const val TAG = "ProcessExit"

    fun lastExitWasNativeCrash(context: Context): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val activityManager = context.getSystemService(ActivityManager::class.java) ?: return null
            val lastExit = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
                ?: return null
            Log.i(TAG, "Last exit: reason ${lastExit.reason} (${lastExit.description})")
            lastExit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
        } catch (e: Exception) {
            Log.w(TAG, "Could not read why the app last stopped: ${e.message}")
            null
        }
    }
}
