package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.AtlasCyanBright
import com.example.ui.theme.AtlasOperational

enum class MicPermissionMode {
    FOREGROUND_CAPTURE,
    FOREGROUND_TRANSCRIBE,
    BACKGROUND_LISTENER
}

/**
 * Graceful Material 3 permission rationale dialog shown BEFORE triggering Android's
 * runtime RECORD_AUDIO / POST_NOTIFICATIONS system prompt (or offering App Settings
 * after a denial). Clearly explains local processing, privacy, and persistent Stop control.
 */
@Composable
fun MicPermissionRationaleDialog(
    mode: MicPermissionMode,
    wasPreviouslyDenied: Boolean = false,
    onContinue: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isBackground = mode == MicPermissionMode.BACKGROUND_LISTENER
    val title = stringResource(
        if (isBackground) R.string.mic_rationale_title_background
        else R.string.mic_rationale_title_foreground
    )
    val body = when {
        wasPreviouslyDenied -> stringResource(R.string.mic_rationale_denied_body)
        isBackground -> stringResource(R.string.mic_rationale_body_background)
        else -> stringResource(R.string.mic_rationale_body_foreground)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("mic_permission_rationale_dialog"),
        icon = {
            Icon(
                imageVector = if (isBackground) Icons.Outlined.NotificationsActive else Icons.Outlined.Mic,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(body, style = MaterialTheme.typography.bodyMedium)
                if (!wasPreviouslyDenied) {
                    RationaleBullet(
                        icon = Icons.Outlined.Security,
                        text = if (isBackground) "Runs only while enabled with a visible notification & Stop button."
                        else "On-device DSP (BPM, SNR, clipping) runs locally with zero hidden capture."
                    )
                    RationaleBullet(
                        icon = Icons.Outlined.Mic,
                        text = if (isBackground) "Requests RECORD_AUDIO" +
                            " (+ notifications on Android 13+) for continuous energy monitoring."
                        else "You can revoke Microphone access anytime in Android Settings."
                    )
                }
            }
        },
        confirmButton = {
            if (wasPreviouslyDenied) {
                Button(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                        runCatching { context.startActivity(intent) }
                        onDismiss()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("mic_rationale_open_settings_button")
                ) {
                    Text(stringResource(R.string.mic_rationale_open_settings))
                }
            } else {
                Button(
                    onClick = onContinue,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("mic_rationale_continue_button")
                ) {
                    Text(stringResource(R.string.mic_rationale_allow))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("mic_rationale_dismiss_button")
            ) {
                Text(stringResource(R.string.mic_rationale_not_now))
            }
        }
    )
}

@Composable
private fun RationaleBullet(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (icon == Icons.Outlined.Security) AtlasOperational else AtlasCyanBright,
            modifier = Modifier.size(18.dp).padding(top = 2.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
