package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AtlasMonoFont

/**
 * Reusable floating export action bar for exporting Terminal transcripts
 * or Supervisor Execution Logs to AES-256-GCM encrypted (or redacted plaintext)
 * JSON and Markdown archives inside /workspace/exports/.
 */
@Composable
fun FloatingExportActionBar(
    label: String,
    entryCount: Int,
    onExport: (format: String, encrypted: Boolean, redactSecrets: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showOptionsDialog by remember { mutableStateOf(false) }
    var encryptArchive by remember { mutableStateOf(true) }
    var redactSecrets by remember { mutableStateOf(true) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        tonalElevation = 8.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("floating_export_action_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                Icons.Outlined.Lock,
                contentDescription = "Encrypted export",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1
                )
                Text(
                    "$entryCount entries • AES-256-GCM",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            FilledTonalButton(
                onClick = { onExport("json", true, true) },
                enabled = entryCount > 0,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_export_json_btn")
            ) {
                Text("JSON", style = MaterialTheme.typography.labelMedium)
            }
            FilledTonalButton(
                onClick = { onExport("md", true, true) },
                enabled = entryCount > 0,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_export_md_btn")
            ) {
                Text("MD", style = MaterialTheme.typography.labelMedium)
            }
            IconButton(
                onClick = { showOptionsDialog = true },
                modifier = Modifier.testTag("floating_export_options_btn")
            ) {
                Icon(Icons.Outlined.Tune, contentDescription = "Export archive options")
            }
        }
    }

    if (showOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showOptionsDialog = false },
            icon = { Icon(Icons.Outlined.Description, contentDescription = null) },
            title = { Text("Export $label Archive") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Exports are saved inside /workspace/exports/. Encryption uses GuardianVault AES-256-GCM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Encrypt archive (.enc)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = encryptArchive, onCheckedChange = { encryptArchive = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Redact API keys/secrets", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = redactSecrets, onCheckedChange = { redactSecrets = it })
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        onExport("json", encryptArchive, redactSecrets)
                        showOptionsDialog = false
                    }) { Text("Export JSON") }
                    Button(onClick = {
                        onExport("md", encryptArchive, redactSecrets)
                        showOptionsDialog = false
                    }) { Text("Export MD") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showOptionsDialog = false }) { Text("Cancel") }
            }
        )
    }
}
