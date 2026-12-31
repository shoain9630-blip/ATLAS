package com.example.core.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** Local Android notifications for user-visible ATLAS mission events. */
object AtlasNotifications {
    const val MISSION_CHANNEL_ID = "atlas_mission_updates"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    MISSION_CHANNEL_ID,
                    "Mission updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Progress and status changes for ATLAS missions."
                }
            )
        }
    }

    fun missionUpdated(context: Context, missionId: String, title: String, status: String, progress: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, MISSION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title.ifBlank { "ATLAS mission updated" })
            .setContentText("$status • ${progress.coerceIn(0L, 100L)}% complete")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(missionId.hashCode(), notification)
        } catch (_: SecurityException) {
            // Permission may be revoked between the check and notify call.
        }
    }
}
