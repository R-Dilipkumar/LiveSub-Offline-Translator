package com.example.service

import com.example.asr.ModelCatalog
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.asr.ModelDownloadState
import com.example.asr.ModelManager
import com.example.i18n.uiLanguageName
import com.example.i18n.uiText
import com.example.translate.Translator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the app alive while a model (up to 610 MB) or a Firefox language pack is downloaded. Without a
 * foreground service Android cuts the connection or closes the app once the user leaves it. The
 * download itself runs in ModelManager or FirefoxPacks; this only shows its progress and a Cancel button.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var isWatching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val modelManager = SharedEngines.models(this)
        startForeground(
            NotificationHelper.NOTIFICATION_DOWNLOAD_ID, buildNotification(modelManager),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        val firefoxPacks = SharedEngines.translator(this).firefoxPacks
        if (intent?.action == ACTION_CANCEL) {
            modelManager.installer.cancelDownload()
            firefoxPacks.cancelDownloads()
        }
        if (!isWatching) {
            isWatching = true
            scope.launch {
                while (modelManager.installer.activeDownloadId.value != null || firefoxPacks.downloading.value.isNotEmpty()) {
                    NotificationHelper.update(this@DownloadService, NotificationHelper.NOTIFICATION_DOWNLOAD_ID, buildNotification(modelManager))
                    delay(UPDATE_INTERVAL_MS)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    // Android 15 allows this kind of service 6 hours a day; the download goes on without it
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    private fun modelProgress(modelManager: ModelManager): Pair<String, Int> {
        val modelName = ModelCatalog.downloadable.firstOrNull { it.id == modelManager.installer.activeDownloadId.value }?.name.orEmpty()
        return when (val state = modelManager.installer.downloadState.value) {
            is ModelDownloadState.Extracting -> uiText(R.string.download_unpacking, modelName) to (state.progress * 100).toInt()
            is ModelDownloadState.Testing -> uiText(R.string.download_testing, modelName) to 100
            is ModelDownloadState.Downloading -> uiText(R.string.download_running, modelName) to (state.progress * 100).toInt()
            else -> uiText(R.string.download_running, modelName) to 0
        }
    }

    private fun packProgress(): Pair<String, Int> {
        val packs = SharedEngines.translator(this).firefoxPacks.downloading.value
        val names = packs.keys.joinToString { uiText(R.string.pack_of, Translator.FIREFOX.label, uiLanguageName(it)) }
        return uiText(R.string.download_running, names) to (packs.values.minOrNull() ?: 0)
    }

    private fun buildNotification(modelManager: ModelManager): Notification {
        NotificationHelper.createNotificationChannels(this)
        val (title, percent) = if (modelManager.installer.activeDownloadId.value != null) modelProgress(modelManager) else packProgress()
        val cancel = PendingIntent.getForegroundService(
            this, 2, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL), NotificationHelper.INTENT_FLAGS
        )
        return NotificationCompat.Builder(this, NotificationHelper.CHANNEL_DOWNLOAD_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText("$percent%")
            .setProgress(100, percent, false)
            .setContentIntent(NotificationHelper.openApp(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, uiText(R.string.action_cancel), cancel)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DownloadService"
        private const val ACTION_CANCEL = "com.example.action.CANCEL_DOWNLOAD"
        private const val UPDATE_INTERVAL_MS = 1_000L

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            } catch (e: IllegalStateException) {
                // Not allowed from the background; the download still runs while the app is open
                Log.w(TAG, "Could not keep the download in the foreground: ${e.message}")
            }
        }
    }
}
