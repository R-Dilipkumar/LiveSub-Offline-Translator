package com.example.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import java.io.OutputStream

/** Hands the new APK to Android, which asks the user and then replaces the app (and closes it). */
class UpdateSession(private val context: Context) {
    private val installer = context.packageManager.packageInstaller

    /** Deletes what an update that never finished left with Android. */
    fun abandonAll() = installer.mySessions.forEach { session ->
        try {
            installer.abandonSession(session.sessionId)
        } catch (e: SecurityException) {
            Log.w(TAG, "Session ${session.sessionId} is already gone", e)
        }
    }

    /**
     * [write] fills in the APK; [mayInstall] is asked last, just before Android takes over. If
     * either throws or refuses, nothing is left behind and the installed app stays as it is.
     */
    @Throws(IOException::class)
    fun install(size: Long, mayInstall: () -> Boolean, write: (OutputStream) -> Unit): Boolean {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        var isHandedOver = false
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, size).use { output ->
                    write(output)
                    session.fsync(output)
                }
                if (mayInstall()) {
                    answer.value = null
                    session.commit(answerTo(id))
                    isHandedOver = true
                }
            }
        } finally {
            if (!isHandedOver) installer.abandonSession(id)
        }
        return isHandedOver
    }

    private fun answerTo(id: Int) = PendingIntent.getBroadcast(
        context, id, Intent(context, UpdateAnswerReceiver::class.java).setPackage(context.packageName),
        // Android adds its answer to the intent, so it can't be immutable
        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    ).intentSender

    sealed interface Answer {
        /** Android wants to ask the user: show [question]. */
        data class Ask(val question: Intent) : Answer
        object Declined : Answer
        data class Refused(val reason: String) : Answer
    }

    companion object {
        private const val TAG = "UpdateSession"
        val answer = MutableStateFlow<Answer?>(null)
    }
}

class UpdateAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i("UpdateAnswerReceiver", "Android's answer: $status $message")
        UpdateSession.answer.value = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> UpdateSession.Answer.Ask(question(intent) ?: return)
            PackageInstaller.STATUS_SUCCESS -> return
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateSession.Answer.Declined
            else -> UpdateSession.Answer.Refused("$status $message")
        }
    }

    private fun question(intent: Intent): Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
    } else {
        @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
    }
}
