package com.example.service

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.R
import com.example.data.SettingsRepository
import com.example.i18n.uiText
import com.example.overlay.FloatingSubtitleService
import com.example.overlay.hasOverlayPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
            lifecycleScope.launch {
                // Same as Start in the app: open the floating window only if "Open subtitles
                // when starting" is on (and drawing over apps is allowed)
                val activity = this@MediaProjectionTrampolineActivity
                val mayFloat = hasOverlayPermission(activity)
                // Window first: if the capture fails right away, the service can close it again
                if (mayFloat && SettingsRepository(activity).settingsFlow.first().isAutoOverlayEnabled) FloatingSubtitleService.open(activity)
                AudioCaptureService.startPhoneAudio(activity, result.resultCode, result.data)
                Toast.makeText(activity,
                    if (mayFloat) uiText(R.string.toast_on) else uiText(R.string.toast_on_inside),
                    if (mayFloat) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                finish()
            }
        } else {
            Toast.makeText(this, uiText(R.string.toast_not_started), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return

        // Phone-audio capture also needs the record-audio permission. The app asks for it on
        // Start; without it the capture could not start, so send the user there instead.
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            openAppInstead(uiText(R.string.toast_need_permission))
            return
        }
        lifecycleScope.launch {
            // Same check as Start in the app: without a model it would only fail after the prompt
            val hasModel = withContext(Dispatchers.IO) { SharedEngines.voskModels(applicationContext).selected() != null || SharedEngines.models(applicationContext).isSelectedModelReady() }
            if (hasModel) askForCapture() else openAppInstead(uiText(R.string.toast_need_model))
        }
    }

    private fun askForCapture() {
        try {
            mediaProjectionLauncher.launch(getSystemService(MediaProjectionManager::class.java).wholePhoneCaptureIntent())
        } catch (e: Exception) {
            Toast.makeText(this, uiText(R.string.toast_prompt_failed, e.localizedMessage), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun openAppInstead(reason: String) {
        Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
