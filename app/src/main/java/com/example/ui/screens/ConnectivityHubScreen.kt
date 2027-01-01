package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AtlasDestination
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.theme.AtlasMonoFont

@Composable
fun ConnectivityHubScreen(viewModel: AtlasViewModel) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    val mcpState by viewModel.mcpServerState.collectAsStateWithLifecycle()
    val composioAccounts by viewModel.composioAccounts.collectAsStateWithLifecycle()
    val composioStatus by viewModel.composioStatus.collectAsStateWithLifecycle()

    var mcpUrl by remember { mutableStateOf("https://") }
    var mcpToken by remember { mutableStateOf("") }
    var mcpToolCallName by remember { mutableStateOf("") }
    var mcpToolArgs by remember { mutableStateOf("{}") }
    var mcpToolOutput by remember { mutableStateOf("") }

    var composioKey by remember { mutableStateOf("") }
    var pluginQuery by remember { mutableStateOf("") }

    val matchedPlugins = remember(pluginQuery) {
        viewModel.connectorHub.discoverConnectorsForQuery(pluginQuery)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        // MCP JSON-RPC 2.0 Bridge
        item {
            AtlasCard(contentPadding = 14.dp) {
                Text("MCP Server Bridge (JSON-RPC 2.0)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Connect remote HTTPS or local loopback MCP endpoints to discover and invoke live tools.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = mcpUrl,
                    onValueChange = { mcpUrl = it },
                    label = { Text("MCP HTTP Endpoint URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("mcp_endpoint_input")
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = mcpToken,
                    onValueChange = { mcpToken = it },
                    label = { Text("Bearer Token (optional, stored in Vault)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        viewModel.connectMcpServer(mcpUrl, mcpToken)
                        mcpToken = ""
                    },
                    enabled = mcpUrl.length > 8,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("mcp_connect_button")
                ) { Text("Probe & Discover MCP Tools") }
                if (mcpState.lastMessage.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(mcpState.lastMessage, style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
                }
                if (mcpState.tools.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Discovered Tools (${mcpState.tools.size})", style = MaterialTheme.typography.labelSmall)
                    mcpState.tools.take(8).forEach { t ->
                        TextButton(
                            onClick = { mcpToolCallName = t.name },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text("${t.name} — ${t.description.take(40)}", maxLines = 1) }
                    }
                    OutlinedTextField(value = mcpToolCallName, onValueChange = { mcpToolCallName = it }, label = { Text("Tool Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(value = mcpToolArgs, onValueChange = { mcpToolArgs = it }, label = { Text("JSON Arguments") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            viewModel.callMcpTool(mcpToolCallName, mcpToolArgs) { res -> mcpToolOutput = res }
                        },
                        enabled = mcpToolCallName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Call MCP Tool") }
                    if (mcpToolOutput.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(mcpToolOutput, style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont))
                    }
                }
            }
        }

        // Composio Aggregator
        item {
            AtlasCard(contentPadding = 14.dp) {
                Text("Composio Tool Aggregator", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Fetch connected OAuth integrations (Slack, Notion, Gmail, etc.) using your Composio API key encrypted in Guardian Vault.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = composioKey,
                    onValueChange = { composioKey = it },
                    label = { Text("Composio API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("composio_key_input")
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        viewModel.connectComposio(composioKey)
                        composioKey = ""
                    },
                    enabled = composioKey.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("composio_connect_button")
                ) { Text("Verify Composio Accounts") }
                if (composioStatus.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(composioStatus, style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
                }
                composioAccounts.forEach { acc ->
                    Text("• ${acc.appName} [${acc.status}]", style = MaterialTheme.typography.bodySmall.copy(fontFamily = AtlasMonoFont))
                }
            }
        }

        // Universal Plugin & Hinglish Discovery
        item {
            AtlasCard(contentPadding = 14.dp) {
                Text("Universal Connectors & Hinglish Discovery", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = pluginQuery,
                    onValueChange = { pluginQuery = it },
                    placeholder = { Text("Search English/Hinglish (e.g. 'cron lagao', 'github dikhao', 'mcp')") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("connector_search_input")
                )
            }
        }
        items(matchedPlugins, key = { it.id }) { plugin ->
            AtlasCard(contentPadding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(plugin.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(plugin.status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                Text(plugin.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Keywords: ${plugin.hinglishKeywords.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}
