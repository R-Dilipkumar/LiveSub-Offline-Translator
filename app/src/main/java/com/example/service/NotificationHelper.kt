package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import com.example.i18n.uiText

object NotificationHelper {
    const val CHANNEL_CAPTURE_ID = "capture_channel"
    const val CHANNEL_ERROR_ID = "error_channel"
    const val CHANNEL_DOWNLOAD_ID = "download_channel"
    const val NOTIFICATION_CAPTURE_ID = 1001
    const val NOTIFICATION_ERROR_ID = 1002
    const val NOTIFICATION_DOWNLOAD_ID = 1003

    const val INTENT_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), INTENT_FLAGS
    )

    /** Creating a channel that exists does nothing, so every notification makes sure of its own. */
    fun createNotificationChannels(context: Context) {
        val capture = NotificationChannel(CHANNEL_CAPTURE_ID, uiText(R.string.channel_capture_name), NotificationManager.IMPORTANCE_LOW).apply {
            description = uiText(R.string.channel_capture_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val error = NotificationChannel(CHANNEL_ERROR_ID, uiText(R.string.channel_error_name), NotificationManager.IMPORTANCE_HIGH).apply {
            description = uiText(R.string.channel_error_desc)
            enableVibration(true)
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val download = NotificationChannel(CHANNEL_DOWNLOAD_ID, uiText(R.string.channel_download_name), NotificationManager.IMPORTANCE_LOW).apply {
            description = uiText(R.string.channel_download_desc)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(capture, error, download))
    }

    fun buildCaptureNotification(
        context: Context,
        source: CaptureSource
    ): Notification {
        createNotificationChannels(context)
        val stop = PendingIntent.getService(
            context, 1, Intent(context, AudioCaptureService::class.java).setAction(AudioCaptureService.ACTION_STOP_CAPTURE), INTENT_FLAGS
        )
        return NotificationCompat.Builder(context, CHANNEL_CAPTURE_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(uiText(R.string.capture_running))
            .setContentText(uiText(if (source == CaptureSource.MICROPHONE) R.string.capture_microphone else R.string.capture_phone_audio))
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, uiText(R.string.action_stop), stop)
            .build()
    }

    fun update(context: Context, id: Int, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // Android 13+ without POST_NOTIFICATIONS permission
        }
    }

    fun showErrorNotification(context: Context, title: String, message: String) {
        createNotificationChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ERROR_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .build()

        update(context, NOTIFICATION_ERROR_ID, notification)
    }
}
