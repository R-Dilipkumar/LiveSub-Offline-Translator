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
import com.example.service.wholePhoneCaptureIntent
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
            viewModel.showError("Subtitles didn't start, because Android's capture prompt was closed. Press Start again and allow it.")
        }
    }

    private var pendingMicCapture = false
    private var pendingCaptureAfterOverlay: Boolean? = null
    // Start asks once for the floating window; after a "no" it goes on without (the subtitles
    // button still asks)
    private var refusedOverlay = false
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
            // After "Don't allow" twice Android no longer asks; the banner then opens the settings
            viewModel.showError("LiveSub can't hear anything without the audio recording permission.", ErrorKind.PERMISSION)
        }
    }

    // Permission launcher for SYSTEM_ALERT_WINDOW (Floating Window overlay)
    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (hasOverlayPermission()) {
            onOverlayAllowed()
        } else {
            if (pendingCaptureAfterOverlay != null) {
                refusedOverlay = true
                Toast.makeText(this, "Without that permission subtitles show only inside LiveSub", Toast.LENGTH_LONG).show()
                viewModel.dismissError()
                resumePendingCapture()
            } else {
                viewModel.showError("Subtitles can't float over other apps without \"Display over other apps\".")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            pendingMicCapture = savedInstanceState.getBoolean(STATE_PENDING_MIC_CAPTURE)
            refusedOverlay = savedInstanceState.getBoolean(STATE_REFUSED_OVERLAY)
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
                    onRequestOverlayPermission = { requestFloatingOverlay() },
                    onOpenAppSettings = { openAppSettings() }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppErrors.isAppVisible = true
        viewModel.refreshStorage()
    }

    override fun onStop() {
        AppErrors.isAppVisible = false
        super.onStop()
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_MIC_CAPTURE, pendingMicCapture)
        outState.putBoolean(STATE_REFUSED_OVERLAY, refusedOverlay)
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

    private fun onOverlayAllowed() {
        viewModel.dismissError()
        if (pendingCaptureAfterOverlay != null) {
            resumePendingCapture()
            return
        }
        viewModel.startFloatingOverlay()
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

    private fun requestFloatingOverlay() {
        if (hasOverlayPermission()) {
            onOverlayAllowed()
            return
        }
        if (overlayCheckJob?.isActive == true) return
        overlayCheckJob = lifecycleScope.launch {
            repeat(4) {
                delay(250)
                if (hasOverlayPermission()) {
                    onOverlayAllowed()
                    return@launch
                }
            }
            Toast.makeText(this@MainActivity, "Tap LiveSub and allow it, so subtitles can float over other apps", Toast.LENGTH_LONG).show()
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
                    Toast.makeText(this@MainActivity, "This phone has no \"Display over other apps\" setting, so subtitles show only inside LiveSub", Toast.LENGTH_LONG).show()
                    resumePendingCapture()
                }
            }
        }
    }

    private fun checkAndRequestPermissions(isMic: Boolean = false, overlayAlreadyAsked: Boolean = false) {
        if (!overlayAlreadyAsked && !refusedOverlay && viewModel.appSettings.value.isAutoOverlayEnabled && !hasOverlayPermission()) {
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
                val captureIntent = mediaProjectionManager.wholePhoneCaptureIntent()
                mediaProjectionLauncher.launch(captureIntent)
            } catch (e: Exception) {
                viewModel.showError("Android couldn't show its capture prompt (${e.localizedMessage}).")
            }
        } else {
            viewModel.showError("This phone can't capture its own audio. The microphone still works.")
        }
    }

    private companion object {
        const val STATE_PENDING_MIC_CAPTURE = "pending_mic_capture"
        const val STATE_REFUSED_OVERLAY = "refused_overlay"
        const val STATE_PENDING_CAPTURE_AFTER_OVERLAY = "pending_capture_after_overlay"
    }
}
