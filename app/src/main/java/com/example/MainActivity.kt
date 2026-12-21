package com.example

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppearanceRepository
import com.example.data.InterfaceAppearance
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.example.i18n.uiText
import com.example.ui.AudioTranslatorViewModel
import com.example.ui.MainScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: AudioTranslatorViewModel by viewModels()

    // Activity result launcher for MediaProjection permission dialog
    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            // Window first: if the capture fails right away, the service can close it again
            openOverlayIfEnabled()
            viewModel.startInternalCapture(result.resultCode, result.data!!)
        } else {
            viewModel.showError(uiText(R.string.ui_audio_capture_permission_was_denied_or_cancelled))
        }
    }

    private var pendingMicCapture = false
    private var pendingMicStart = false
    private var pendingCaptureAfterOverlay: Boolean? = null
    private var overlayCheckJob: Job? = null

    // Permission launcher for RECORD_AUDIO and POST_NOTIFICATIONS
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val recordAudioGranted = permissions[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        if (recordAudioGranted) {
            if (pendingMicCapture) {
                queueMicStart()
            } else {
                launchScreenCaptureIntent()
            }
        } else {
            viewModel.showError(uiText(R.string.ui_audio_recording_permission_is_required_to_capture))
            Toast.makeText(this, uiText(R.string.ui_permission_denied_audio_recording), Toast.LENGTH_SHORT).show()
        }
    }

    // Permission launcher for SYSTEM_ALERT_WINDOW (Floating Window overlay)
    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (hasOverlayPermission()) {
            onOverlayAllowed(quiet = false)
        } else {
            viewModel.showError(uiText(R.string.ui_floating_window_overlay_permission_was_not_granted))
            resumePendingCapture()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            pendingMicCapture = savedInstanceState.getBoolean(STATE_PENDING_MIC_CAPTURE)
            pendingMicStart = savedInstanceState.getBoolean(STATE_PENDING_MIC_START)
            if (savedInstanceState.containsKey(STATE_PENDING_CAPTURE_AFTER_OVERLAY)) {
                pendingCaptureAfterOverlay = savedInstanceState.getBoolean(STATE_PENDING_CAPTURE_AFTER_OVERLAY)
            }
        }
        enableEdgeToEdge()

        val appearanceRepository = AppearanceRepository(this)
        setContent {
            val appearance by appearanceRepository.appearance.collectAsStateWithLifecycle(InterfaceAppearance())
            MyApplicationTheme(appearance = appearance) {
                MainScreen(
                    viewModel = viewModel,
                    onRequestCapturePermission = { isMic -> checkAndRequestPermissions(isMic) },
                    onRequestOverlayPermission = { requestFloatingOverlay() }
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_MIC_CAPTURE, pendingMicCapture)
        outState.putBoolean(STATE_PENDING_MIC_START, pendingMicStart)
        pendingCaptureAfterOverlay?.let { outState.putBoolean(STATE_PENDING_CAPTURE_AFTER_OVERLAY, it) }
    }

    override fun onPostResume() {
        super.onPostResume()
        // Observe RESUMED after Android finishes dispatching the resume callbacks.
        window.decorView.post { startPendingMicIfReady() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) startPendingMicIfReady()
    }

    private fun queueMicStart() {
        pendingMicStart = true
        startPendingMicIfReady()
    }

    private fun startPendingMicIfReady() {
        val decision = micStartDecision(
            pending = pendingMicStart,
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
            focused = hasWindowFocus(),
            hasPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
        if (decision == MicStartDecision.WAIT) return
        pendingMicStart = false
        if (decision == MicStartDecision.REQUEST_PERMISSION) {
            // The grant can change while the activity is waiting to regain focus.
            checkAndRequestPermissions(isMic = true, overlayAlreadyAsked = true)
            return
        }
        try {
            viewModel.startMicCapture()
            openOverlayIfEnabled()
        } catch (e: SecurityException) {
            Log.w("LiveSubMicStart", "Android refused microphone start", e)
            viewModel.showError(uiText(R.string.ui_microphone_capture_error))
        } catch (e: IllegalStateException) {
            Log.w("LiveSubMicStart", "Android refused to start the microphone service", e)
            viewModel.showError(uiText(R.string.ui_microphone_capture_error))
        }
    }

    private fun hasOverlayPermission(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        val appOps = getSystemService(AppOpsManager::class.java) ?: return false
        return appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
            Process.myUid(),
            packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    private fun onOverlayAllowed(quiet: Boolean) {
        viewModel.dismissError()
        if (pendingCaptureAfterOverlay != null) {
            resumePendingCapture()
            return
        }
        viewModel.startFloatingOverlay()
        if (!quiet) Toast.makeText(this, uiText(R.string.ui_floating_subtitles_on), Toast.LENGTH_SHORT).show()
    }

    private fun resumePendingCapture() {
        val isMic = pendingCaptureAfterOverlay ?: return
        pendingCaptureAfterOverlay = null
        checkAndRequestPermissions(isMic, overlayAlreadyAsked = true)
    }

    /** Opens the floating subtitles together with capture, unless turned off in Settings. */
    private fun openOverlayIfEnabled() {
        if (viewModel.appSettings.value.isAutoOverlayEnabled && hasOverlayPermission()) {
            viewModel.startFloatingOverlay()
        }
    }

    fun requestFloatingOverlay(quiet: Boolean = false) {
        if (hasOverlayPermission()) {
            onOverlayAllowed(quiet)
            return
        }
        if (overlayCheckJob?.isActive == true) return
        overlayCheckJob = lifecycleScope.launch {
            repeat(4) {
                delay(250)
                if (hasOverlayPermission()) {
                    onOverlayAllowed(quiet)
                    return@launch
                }
            }
            val explanation = uiText(R.string.ui_allow_display_over_other_apps_so_subtitles)
            Toast.makeText(this@MainActivity, explanation, Toast.LENGTH_LONG).show()
            viewModel.showError(explanation)
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayPermissionLauncher.launch(intent)
            } catch (e: Exception) {
                try {
                    overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                } catch (e: Exception) {
                    viewModel.showError(uiText(R.string.ui_this_phone_has_no_screen_for_display))
                    resumePendingCapture()
                }
            }
        }
    }

    private fun checkAndRequestPermissions(isMic: Boolean = false, overlayAlreadyAsked: Boolean = false) {
        if (!overlayAlreadyAsked && viewModel.appSettings.value.isAutoOverlayEnabled && !hasOverlayPermission()) {
            pendingCaptureAfterOverlay = isMic
            requestFloatingOverlay()
            return
        }

        pendingMicCapture = isMic
        val permissionsToRequest = mutableListOf<String>()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            if (isMic) {
                queueMicStart()
            } else {
                launchScreenCaptureIntent()
            }
        }
    }

    private fun launchScreenCaptureIntent() {
        val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mediaProjectionManager != null) {
            try {
                val captureIntent = mediaProjectionManager.createScreenCaptureIntent()
                mediaProjectionLauncher.launch(captureIntent)
            } catch (e: Exception) {
                viewModel.showError(uiText(R.string.ui_failed_to_initiate_screen_audio_capture, e.localizedMessage))
            }
        } else {
            viewModel.showError(uiText(R.string.ui_mediaprojection_service_unavailable_on_this_device))
        }
    }

    private companion object {
        const val STATE_PENDING_MIC_CAPTURE = "pending_mic_capture"
        const val STATE_PENDING_MIC_START = "pending_mic_start"
        const val STATE_PENDING_CAPTURE_AFTER_OVERLAY = "pending_capture_after_overlay"
    }
}

internal enum class MicStartDecision { WAIT, REQUEST_PERMISSION, START }

internal fun micStartDecision(
    pending: Boolean,
    resumed: Boolean,
    focused: Boolean,
    hasPermission: Boolean,
): MicStartDecision = when {
    !pending || !resumed || !focused -> MicStartDecision.WAIT
    !hasPermission -> MicStartDecision.REQUEST_PERMISSION
    else -> MicStartDecision.START
}
