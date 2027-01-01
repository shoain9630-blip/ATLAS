package com.example.core.automation

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R

/**
 * Native Android Notification manager for scheduled multi-agent sequences
 * and approval checkpoints. Respects Android 13+ POST_NOTIFICATIONS permission.
 */
object AtlasNotificationHelper {
    const val CHANNEL_AUTOMATION = "atlas_automation"
    const val CHANNEL_APPROVALS = "atlas_approvals"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val automationChannel = NotificationChannel(
                CHANNEL_AUTOMATION,
                "ATLAS Scheduled Sequences",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Completion and status alerts for scheduled multi-agent tasks."
            }
            val approvalChannel = NotificationChannel(
                CHANNEL_APPROVALS,
                "ATLAS Security & Approvals",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when autonomous tasks pause awaiting operator approval."
            }
            nm.createNotificationChannel(automationChannel)
            nm.createNotificationChannel(approvalChannel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    fun postTaskNotification(
        context: Context,
        title: String,
        body: String,
        channelId: String = CHANNEL_AUTOMATION,
        notificationId: Int = (System.currentTimeMillis() and 0x7FFF).toInt()
    ): Boolean {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return false
        return try {
            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(
                    if (channelId == CHANNEL_APPROVALS) NotificationCompat.PRIORITY_HIGH
                    else NotificationCompat.PRIORITY_DEFAULT
                )
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
