package com.momostack.app.feature.screenshotvault.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.momostack.app.MomoStackApp
import com.momostack.app.R
import com.momostack.app.feature.screenshotvault.data.ScreenshotEntity
import com.momostack.app.ui.MainActivity

/**
 * The one place that posts the "text ready, tap Copy Text" notification, shared by
 * share-sheet capture and automatic screenshot capture so both behave identically.
 */
object ScreenshotNotifications {

    private const val TAG = "ScreenshotNotifications"

    fun showCompletion(context: Context, screenshot: ScreenshotEntity) {
        showCompletion(context, (screenshot.id % 10000).toInt() + 1000, screenshot.extractedText)
    }

    fun showCompletion(context: Context, notificationId: Int, text: String) {
        val copyIntent = Intent(context, CopyTextReceiver::class.java).apply {
            action = CopyTextReceiver.ACTION_COPY_TEXT
            putExtra(CopyTextReceiver.EXTRA_TEXT, text)
            putExtra(CopyTextReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val copyPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId,
            copyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_ROUTE, "settings")
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            notificationId + 1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, MomoStackApp.SCREENSHOT_RESULTS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("✨ Transcription Completed")
            .setContentText(if (text.isBlank()) "Screenshot saved to your Vault." else text.take(80))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(text.ifBlank { "Screenshot saved to your Vault." })
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)

        if (text.isNotBlank()) {
            builder.addAction(android.R.drawable.ic_menu_send, "Copy Text", copyPendingIntent)
        }

        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager == null || !manager.areNotificationsEnabled()) {
            Log.w(TAG, "Notifications disabled; screenshot saved but copy-text notification not shown")
            return
        }
        manager.notify(notificationId, builder.build())
    }
}
