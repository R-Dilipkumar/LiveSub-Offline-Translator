package com.example.update

import com.example.service.CaptureState
import com.example.sha256Of
import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.asr.HttpStatusException
import com.example.asr.ResumableDownload
import com.example.asr.isStorageFull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/** What the update box shows. */
sealed interface UpdateState {
    /** [patch] is the small download, or null when only the full app ([fullSize], if known) fits. */
    data class Offer(
        val version: String,
        val patch: ReleaseFile?,
        val fullSize: Long?,
        val changes: List<ReleaseChange> = emptyList(),
        val problem: UpdateProblem? = null
    ) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    object Preparing : UpdateState
    /** Android has the new app: [question] asks the user, null once it is on screen. */
    data class Confirming(val question: android.content.Intent?) : UpdateState
}

enum class UpdateProblem { SUBTITLES_RUNNING, NO_STORAGE, NO_CONNECTION, FAILED }

class UpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val session = UpdateSession(application)
    private val installedApk = File(application.applicationInfo.sourceDir)
    private val folder = File(application.cacheDir, "update")

    private val _state = MutableStateFlow<UpdateState?>(null)
    val state: StateFlow<UpdateState?> = _state.asStateFlow()

    private var release: ReleaseFiles? = null
    private var offer: UpdateState.Offer? = null
    private var lastCheck = 0L
    private var work: Job? = null

    init {
        viewModelScope.launch {
            UpdateSession.answer.collect { answer ->
                when (answer) {
                    is UpdateSession.Answer.Ask -> if (offer == null || CaptureState.isRunning.value) {
                        // Cancelled, or subtitles were started, while Android was looking at the app
                        giveUp(UpdateProblem.SUBTITLES_RUNNING)
                        session.abandonAll()
                    } else {
                        _state.value = UpdateState.Confirming(answer.question)
                    }
                    // Also the answer to a session that was abandoned here, which has its own message
                    UpdateSession.Answer.Declined -> if (_state.value is UpdateState.Confirming) giveUp(null)
                    is UpdateSession.Answer.Refused -> {
                        Log.e(TAG, "Android refused the update: ${answer.reason}")
                        giveUp(UpdateProblem.FAILED)
                    }
                    null -> Unit
                }
            }
        }
    }

    /** Every time the app is opened; coming back after a moment (a permission screen) doesn't count. */
    fun check() {
        val now = SystemClock.elapsedRealtime()
        if (work?.isActive == true) return
        // Android's question was left with Home: offer it again
        if (_state.value == UpdateState.Confirming(null)) return giveUp(null)
        if (lastCheck != 0L && now - lastCheck < CHECK_GAP_MS) return
        lastCheck = now
        work = viewModelScope.launch(Dispatchers.IO) {
            cleanUp()
            try {
                val version = AppUpdate.newerThan(BuildConfig.VERSION_NAME) ?: return@launch
                val files = filesOf(version)
                release = files
                offer = UpdateState.Offer(version, files?.patchFor(sha256Of(installedApk)), files?.apk?.size, files?.changes.orEmpty())
                _state.value = offer
            } catch (e: IOException) {
                // Offline is normal for this app; asked again the next time it opens
                Log.i(TAG, "Could not look for an update: ${e.message}")
            }
        }
    }

    /** Null for a release without update.json: then only the browser download is offered. */
    private fun filesOf(version: String): ReleaseFiles? = try {
        AppUpdate.releaseFiles(version)
    } catch (e: IOException) {
        Log.w(TAG, "No small update for $version", e)
        null
    }

    fun install() {
        val files = release ?: return
        val patch = offer?.patch ?: return
        if (work?.isActive == true) return
        if (CaptureState.isRunning.value) return giveUp(UpdateProblem.SUBTITLES_RUNNING)
        if (folder.absoluteFile.parentFile!!.usableSpace < files.apk.size + patch.size + SPARE_BYTES) return giveUp(UpdateProblem.NO_STORAGE)
        _state.value = UpdateState.Downloading(0)
        work = viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = try {
                    download(files.version, patch)
                } catch (e: IOException) {
                    if (e is HttpStatusException || e.isStorageFull()) throw e
                    Log.w(TAG, "The connection was lost during the update", e)
                    return@launch giveUp(UpdateProblem.NO_CONNECTION)
                }
                if (sha256Of(file) != patch.sha256) throw IOException("The patch is not the released one")
                ensureActive()
                _state.value = UpdateState.Preparing
                val isHandedOver = session.install(files.apk.size, mayInstall = { isActive && !CaptureState.isRunning.value }) { output ->
                    rebuildApk(installedApk, file, files.apk, output)
                }
                if (!isHandedOver) giveUp(UpdateProblem.SUBTITLES_RUNNING)
            } catch (e: CancellationException) {
                giveUp(null)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "The small update failed; the app stays as it is", e)
                giveUp(UpdateProblem.FAILED)
            } finally {
                folder.deleteRecursively()
            }
        }
    }

    private suspend fun download(version: String, patch: ReleaseFile): File {
        folder.mkdirs()
        val file = File(folder, "patch")
        ResumableDownload(OkHttpClient(), AppUpdate.addressOf(version, patch.name), file).run { done, _ ->
            _state.value = UpdateState.Downloading((done * 100 / patch.size).toInt().coerceIn(0, 100))
        }
        return file
    }

    /** Back to the offer, with what went wrong. */
    private fun giveUp(problem: UpdateProblem?) {
        _state.value = offer?.copy(problem = problem)
    }

    fun questionShown() {
        _state.value = UpdateState.Confirming(null)
    }

    /** Closes the box until the app is opened again; stops an update that is being prepared. */
    fun ignore() {
        offer = null
        work?.cancel()
        _state.value = null
    }

    private fun cleanUp() {
        folder.deleteRecursively()
        session.abandonAll()
    }

    private companion object {
        const val TAG = "UpdateViewModel"
        const val CHECK_GAP_MS = 30 * 60 * 1000L
        const val SPARE_BYTES = 50L * 1024 * 1024
    }
}
