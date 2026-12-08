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
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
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
            viewModel.showError("Audio capture permission was denied or cancelled.")
        }
    }

    private var pendingMicCapture = false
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
                openOverlayIfEnabled()
                viewModel.startMicCapture()
            } else {
                launchScreenCaptureIntent()
            }
        } else {
            viewModel.showError("Audio recording permission is required to capture sound.")
            Toast.makeText(this, "Permission denied: Audio Recording", Toast.LENGTH_SHORT).show()
        }
    }

    // Permission launcher for SYSTEM_ALERT_WINDOW (Floating Window overlay)
    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (hasOverlayPermission()) {
            onOverlayAllowed(quiet = false)
        } else {
            viewModel.showError("Floating window overlay permission was not granted.")
            resumePendingCapture()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            pendingMicCapture = savedInstanceState.getBoolean(STATE_PENDING_MIC_CAPTURE)
            if (savedInstanceState.containsKey(STATE_PENDING_CAPTURE_AFTER_OVERLAY)) {
                pendingCaptureAfterOverlay = savedInstanceState.getBoolean(STATE_PENDING_CAPTURE_AFTER_OVERLAY)
            }
        }
        enableEdgeToEdge()

        setContent {
            MyApplicationTheme {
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
        pendingCaptureAfterOverlay?.let { outState.putBoolean(STATE_PENDING_CAPTURE_AFTER_OVERLAY, it) }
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
        if (!quiet) Toast.makeText(this, "Floating subtitles on", Toast.LENGTH_SHORT).show()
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
            val explanation = "Allow 'Display over other apps' so subtitles can float over videos and games."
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
                    viewModel.showError("This phone has no screen for \"Display over other apps\", so subtitles can't float over other apps.")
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
                openOverlayIfEnabled()
                viewModel.startMicCapture()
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
                viewModel.showError("Failed to initiate screen/audio capture: ${e.localizedMessage}")
            }
        } else {
            viewModel.showError("MediaProjection service unavailable on this device.")
        }
    }

    private companion object {
        const val STATE_PENDING_MIC_CAPTURE = "pending_mic_capture"
        const val STATE_PENDING_CAPTURE_AFTER_OVERLAY = "pending_capture_after_overlay"
    }
}
