package com.example.asr

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** What to try: a catalog model ([modelId]) or an imported Vosk model (null), and where its files are. */
data class TrialRequest(val modelId: String?, val directory: File, val vadFile: File? = null)

enum class TrialResult {
    WORKS,
    /** It ended the trial process, or the speech library refused it. */
    BROKEN,
    /** Out of memory or time: says nothing about the files. */
    NOT_CHECKED
}

/**
 * Loads a model and recognizes a moment of speech in a process of its own (ModelTrialService). The
 * speech library ends the whole process over a bad file, which Kotlin can't catch: this way that
 * process dies and the app stays open.
 */
class ModelTrial(private val context: Context) {

    private sealed interface Answer {
        object Works : Answer
        data class Refused(val error: String) : Answer
        object Died : Answer
    }

    suspend fun run(request: TrialRequest): TrialResult = oneAtATime.withLock {
        attempt(request)
            // Android 10 never says why a process ended: only a second time in a row proves it
            ?: attempt(request)
            ?: TrialResult.BROKEN
    }

    /** Null when the process died and Android has no reason on record. */
    private suspend fun attempt(request: TrialRequest): TrialResult? {
        // One left over from an app that was closed during a trial may still be busy
        endTrialProcess()
        val startedAt = System.currentTimeMillis()
        val answer = CompletableDeferred<Answer>()
        val connection = Connection(request, answer)
        try {
            val isBound = context.bindService(
                Intent(context, ModelTrialService::class.java), connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT
            )
            if (!isBound) return TrialResult.NOT_CHECKED
            return when (val result = withTimeoutOrNull(TIME_LIMIT_MS) { answer.await() }) {
                Answer.Works -> TrialResult.WORKS
                is Answer.Refused -> {
                    Log.e(TAG, "The speech library refused ${request.modelId ?: "a Vosk model"}: ${result.error}")
                    TrialResult.BROKEN
                }
                Answer.Died -> whyItDied(startedAt)
                null -> {
                    Log.w(TAG, "Trying ${request.modelId ?: "a Vosk model"} took too long")
                    TrialResult.NOT_CHECKED
                }
            }
        } finally {
            context.unbindService(connection)
            withContext(NonCancellable) { endTrialProcess() }
        }
    }

    private suspend fun whyItDied(startedAt: Long): TrialResult? {
        // Android writes the reason down a moment after the process is gone
        repeat(EXIT_RECORD_TRIES) {
            when (ProcessExit.last(context, processName, since = startedAt)) {
                LastExit.CRASHED -> return TrialResult.BROKEN
                LastExit.KILLED, LastExit.ORDINARY -> return TrialResult.NOT_CHECKED
                LastExit.UNKNOWN -> delay(POLL_MS)
            }
        }
        return null
    }

    private val processName = context.packageName + PROCESS_SUFFIX

    /** Gives the model's memory back at once, and makes sure the next trial gets a fresh process. */
    private suspend fun endTrialProcess() {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        repeat(END_TRIES) {
            val running = activityManager.runningAppProcesses.orEmpty().firstOrNull { it.processName == processName } ?: return
            Process.killProcess(running.pid)
            delay(POLL_MS)
        }
    }

    private class Connection(private val request: TrialRequest, private val answer: CompletableDeferred<Answer>) : ServiceConnection {
        private val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
            val error = message.data.getString(KEY_ERROR)
            answer.complete(if (error == null) Answer.Works else Answer.Refused(error))
            true
        })

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            // Android restarts the process after a crash, as long as this is bound
            if (answer.isCompleted) return
            val message = Message.obtain().apply {
                replyTo = replies
                data = Bundle().apply {
                    putString(KEY_MODEL_ID, request.modelId)
                    putString(KEY_DIRECTORY, request.directory.path)
                    putString(KEY_VAD_FILE, request.vadFile?.path)
                }
            }
            try {
                Messenger(service).send(message)
            } catch (e: RemoteException) {
                answer.complete(Answer.Died)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            answer.complete(Answer.Died)
        }

        override fun onBindingDied(name: ComponentName) {
            answer.complete(Answer.Died)
        }
    }

    companion object {
        private const val TAG = "ModelTrial"
        // Same as android:process in the manifest
        internal const val PROCESS_SUFFIX = ":modeltrial"
        internal const val KEY_MODEL_ID = "model_id"
        internal const val KEY_DIRECTORY = "directory"
        internal const val KEY_VAD_FILE = "vad_file"
        internal const val KEY_ERROR = "error"

        private const val TIME_LIMIT_MS = 120_000L
        private const val POLL_MS = 200L
        private const val EXIT_RECORD_TRIES = 15
        private const val END_TRIES = 15
        private val oneAtATime = Mutex()
    }
}
