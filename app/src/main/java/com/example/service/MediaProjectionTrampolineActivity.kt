package com.example.service

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.data.SettingsRepository
import com.example.overlay.FloatingSubtitleService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The system prompt for capturing this phone's audio. Android 14+ would offer "one app" first,
 * and then only that app's sound comes through; subtitles are for whatever is playing.
 */
fun MediaProjectionManager.wholePhoneCaptureIntent(): Intent =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    } else {
        createScreenCaptureIntent()
    }

/**
 * Transparent trampoline Activity to launch MediaProjection permission dialog
 * on behalf of Quick Settings Tile (required on Android 14+).
 */
class MediaProjectionTrampolineActivity : ComponentActivity() {

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            // Start internal capture foreground service with granted MediaProjection token
            val captureIntent = Intent(this, AudioCaptureService::class.java).apply {
                action = AudioCaptureService.ACTION_START_INTERNAL_CAPTURE
                putExtra(AudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(AudioCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            lifecycleScope.launch {
                // Same as Start in the app: open the floating window only if "Open subtitles
                // when starting" is on (and drawing over apps is allowed)
                val openWindow = try {
                    SettingsRepository(this@MediaProjectionTrampolineActivity).settingsFlow.first().isAutoOverlayEnabled
                } catch (e: Exception) {
                    true
                }
                // Window first: if the capture fails right away, the service can close it again
                val mayFloat = android.provider.Settings.canDrawOverlays(this@MediaProjectionTrampolineActivity)
                if (openWindow && mayFloat) {
                    val overlayIntent = Intent(this@MediaProjectionTrampolineActivity, FloatingSubtitleService::class.java).apply {
                        action = FloatingSubtitleService.ACTION_START_OVERLAY
                    }
                    startService(overlayIntent)
                }
                ContextCompat.startForegroundService(this@MediaProjectionTrampolineActivity, captureIntent)
                Toast.makeText(this@MediaProjectionTrampolineActivity,
                    if (mayFloat) "Subtitles are on" else "Subtitles are on, but only inside LiveSub: allow \"Display over other apps\" to float them",
                    if (mayFloat) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                finish()
            }
        } else {
            Toast.makeText(this, "Subtitles not started", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return

        // Phone-audio capture also needs the record-audio permission. The app asks for it on
        // Start; without it the capture could not start, so send the user there instead.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            openAppInstead("Allow audio recording first: press Start in LiveSub once")
            return
        }
        // Same check as Start in the app: without a model it would only fail after the prompt
        val modelManager = AudioCaptureService.getModelManager(this)
        if (AudioCaptureService.getVoskModelStore(this).selected() == null && !modelManager.isSelectedModelReady()) {
            openAppInstead("Download a speech model in LiveSub first")
            return
        }

        val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mediaProjectionManager != null) {
            try {
                mediaProjectionLauncher.launch(mediaProjectionManager.wholePhoneCaptureIntent())
            } catch (e: Exception) {
                Toast.makeText(this, "Android couldn't show its capture prompt (${e.localizedMessage})", Toast.LENGTH_LONG).show()
                finish()
            }
        } else {
            Toast.makeText(this, "This phone can't capture its own audio", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun openAppInstead(reason: String) {
        Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
