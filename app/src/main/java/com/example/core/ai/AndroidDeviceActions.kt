package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** User-confirmed Android actions; opening the dialer never places a call itself. */
object AndroidDeviceActions {
    fun openDialer(context: Context, rawNumber: String): Result<Unit> {
        val number = rawNumber.trim()
        if (!number.matches(Regex("[+0-9*#() .-]{3,24}")) || number.count { it.isDigit() } !in 3..20) {
            return Result.failure(IllegalArgumentException("Enter a valid phone number."))
        }
        return launch(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
    }

    fun openAppSettings(context: Context): Result<Unit> =
        launch(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))

    fun openNotificationSettings(context: Context): Result<Unit> {
        val intent = if (android.os.Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
        }
        return launch(context, intent)
    }

    private fun launch(context: Context, intent: Intent): Result<Unit> = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
