package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.model.AtlasDestination
import com.example.core.model.IntegrationStatus
import com.example.ui.theme.*

@Composable
fun QueenCoreAvatar(size: Dp = 44.dp, modifier: Modifier = Modifier) {
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_queen_core) else null
    AsyncImage(
        model = R.drawable.img_queen_core,
        contentDescription = "QUEEN AI Core",
        placeholder = previewPainter,
        error = previewPainter,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
    )
}

@Composable
fun AtlasHeroImage(
    drawableRes: Int,
    contentDescription: String,
    aspectRatio: Float = 16f / 9f,
    modifier: Modifier = Modifier
) {
    val previewPainter = if (LocalInspectionMode.current) painterResource(drawableRes) else null
    AsyncImage(
        model = drawableRes,
        contentDescription = contentDescription,
        placeholder = previewPainter,
        error = previewPainter,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(16.dp))
    )
}

@Composable
fun StatusPill(status: IntegrationStatus, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        IntegrationStatus.OPERATIONAL, IntegrationStatus.CONNECTED -> AtlasOperationalBg to AtlasOperational
        IntegrationStatus.CONFIGURED -> AtlasCyanSoft to AtlasCyanBright
        IntegrationStatus.DEGRADED, IntegrationStatus.REQUIRES_PERMISSION -> AtlasDegradedBg to AtlasDegraded
        IntegrationStatus.FAILED -> AtlasErrorBg to AtlasError
        IntegrationStatus.NOT_CONFIGURED -> AtlasNeutralBg to AtlasMutedSilver
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, fg.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StatusPillFromString(rawStatus: String, modifier: Modifier = Modifier) {
    val parsed = enumValues<IntegrationStatus>().firstOrNull { it.name == rawStatus }
        ?: IntegrationStatus.NOT_CONFIGURED
    StatusPill(parsed, modifier)
}

@Composable
fun AtlasCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val mod = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }
    Surface(
        modifier = mod,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun EmptyStatePanel(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(actionLabel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AtlasTopBar(
    title: String,
    subtitle: String? = null,
    onMenuClick: () -> Unit,
    onToolsHubClick: () -> Unit,
    onNewChatClick: (() -> Unit)? = null
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface
        ),
        navigationIcon = {
            IconButton(
                onClick = onMenuClick,
                modifier = Modifier.testTag("open_drawer_button")
            ) {
                Icon(Icons.Rounded.Menu, contentDescription = "Open navigation drawer", tint = MaterialTheme.colorScheme.onSurface)
            }
        },
        title = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        actions = {
            if (onNewChatClick != null) {
                IconButton(
                    onClick = onNewChatClick,
                    modifier = Modifier.testTag("topbar_new_chat_button")
                ) {
                    Icon(Icons.Outlined.AddComment, contentDescription = "New Chat", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            IconButton(
                onClick = onToolsHubClick,
                modifier = Modifier.testTag("open_tools_hub_button")
            ) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "Tools Hub", tint = MaterialTheme.colorScheme.primary)
            }
        }
    )
}

@Composable
fun AtlasDrawerContent(
    current: AtlasDestination,
    userEmail: String,
    displayName: String,
    onSelect: (AtlasDestination) -> Unit,
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    ModalDrawerSheet(
        modifier = modifier.width(296.dp),
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        drawerContentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QueenCoreAvatar(size = 42.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("ATLAS CORE", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "ONE BRAIN • UNIFIED OS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onNewChat,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("drawer_new_chat_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("New Chat")
            }

            Spacer(Modifier.height(12.dp))
            DrawerSectionLabel("CONVERSATIONS")
            DrawerNavItem(AtlasDestination.HOME, Icons.Outlined.ChatBubbleOutline, current, onSelect)
            DrawerNavItem(AtlasDestination.HISTORY, Icons.Outlined.History, current, onSelect)
            DrawerNavItem(AtlasDestination.PINNED, Icons.Outlined.PushPin, current, onSelect)
            DrawerNavItem(AtlasDestination.ARCHIVED, Icons.Outlined.Inventory2, current, onSelect)
            DrawerNavItem(AtlasDestination.SEARCH, Icons.Outlined.Search, current, onSelect)

            Spacer(Modifier.height(10.dp))
            DrawerSectionLabel("INTELLIGENCE")
            DrawerNavItem(AtlasDestination.QUEEN_DASHBOARD, Icons.Outlined.Hub, current, onSelect)
            DrawerNavItem(AtlasDestination.ANALYTICS, Icons.Outlined.Analytics, current, onSelect)
            DrawerNavItem(AtlasDestination.MISSIONS, Icons.Outlined.RocketLaunch, current, onSelect)
            DrawerNavItem(AtlasDestination.AGENTS, Icons.Outlined.Groups, current, onSelect)
            DrawerNavItem(AtlasDestination.COUNCIL_ROOM, Icons.Outlined.Forum, current, onSelect)
            DrawerNavItem(AtlasDestination.MODELS, Icons.Outlined.Memory, current, onSelect)
            DrawerNavItem(AtlasDestination.MEMORY, Icons.Outlined.Psychology, current, onSelect)
            DrawerNavItem(AtlasDestination.GENESIS_LAB, Icons.Outlined.Science, current, onSelect)

            Spacer(Modifier.height(10.dp))
            DrawerSectionLabel("WORKSPACE & TOOLS")
            DrawerNavItem(AtlasDestination.PROJECTS, Icons.Outlined.AccountTree, current, onSelect)
            DrawerNavItem(AtlasDestination.FILES, Icons.Outlined.FolderOpen, current, onSelect)
            DrawerNavItem(AtlasDestination.MEDIA_STUDIO, Icons.Outlined.AutoAwesome, current, onSelect)
            DrawerNavItem(AtlasDestination.AUTOMATION, Icons.Outlined.Schedule, current, onSelect)
            DrawerNavItem(AtlasDestination.CONNECTIVITY, Icons.Outlined.Extension, current, onSelect)
            DrawerNavItem(AtlasDestination.GITHUB, Icons.Outlined.Code, current, onSelect)
            DrawerNavItem(AtlasDestination.PHONE_OPERATOR, Icons.Outlined.SettingsVoice, current, onSelect)
            DrawerNavItem(AtlasDestination.TERMINAL, Icons.Outlined.Terminal, current, onSelect)
            DrawerNavItem(AtlasDestination.BROWSER, Icons.Outlined.Language, current, onSelect)

            Spacer(Modifier.height(10.dp))
            DrawerSectionLabel("SYSTEM")
            DrawerNavItem(AtlasDestination.SYSTEM_STATUS, Icons.Outlined.MonitorHeart, current, onSelect)
            DrawerNavItem(AtlasDestination.SETTINGS, Icons.Outlined.Settings, current, onSelect)
            DrawerNavItem(AtlasDestination.PROFILE, Icons.Outlined.PersonOutline, current, onSelect)
            DrawerNavItem(AtlasDestination.SECURITY, Icons.Outlined.Shield, current, onSelect)
            DrawerNavItem(AtlasDestination.HELP, Icons.Outlined.HelpOutline, current, onSelect)

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))
            Text(displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 8.dp))
            Text(
                userEmail.ifBlank { "Google Account" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun DrawerNavItem(
    dest: AtlasDestination,
    icon: ImageVector,
    current: AtlasDestination,
    onSelect: (AtlasDestination) -> Unit
) {
    val selected = current == dest
    NavigationDrawerItem(
        label = { Text(dest.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1) },
        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        selected = selected,
        onClick = { onSelect(dest) },
        shape = RoundedCornerShape(10.dp),
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.primary,
            selectedTextColor = MaterialTheme.colorScheme.onSurface,
            unselectedContainerColor = Color.Transparent,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .padding(vertical = 1.dp)
            .testTag("drawer_item_${dest.route}")
    )
}

data class ToolHubAction(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val destination: AtlasDestination,
    val seedPrompt: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsHubSheet(
    onDismiss: () -> Unit,
    onSelectTool: (ToolHubAction) -> Unit
) {
    val tools = listOf(
        ToolHubAction("QUEEN Dashboard", "Supervisor & approvals", Icons.Outlined.Hub, AtlasDestination.QUEEN_DASHBOARD),
        ToolHubAction("Token & Latency Charts", "Analytics & exports", Icons.Outlined.Analytics, AtlasDestination.ANALYTICS),
        ToolHubAction("Council Debate", "Multi-agent deliberation", Icons.Outlined.Forum, AtlasDestination.COUNCIL_ROOM),
        ToolHubAction("MCP & Composio Hub", "Connectors & Hinglish", Icons.Outlined.Extension, AtlasDestination.CONNECTIVITY),
        ToolHubAction("Image Generation", "Nano Banana / Pro Image", Icons.Outlined.Image, AtlasDestination.MEDIA_STUDIO),
        ToolHubAction("Audio & TTS Studio", "Gemini Flash TTS + WAV", Icons.Outlined.GraphicEq, AtlasDestination.MEDIA_STUDIO),
        ToolHubAction("Video Composer", "Storyboard & keyframes", Icons.Outlined.Movie, AtlasDestination.MEDIA_STUDIO),
        ToolHubAction("DevTools & DOM", "Console, CSS & JS eval", Icons.Outlined.BugReport, AtlasDestination.BROWSER),
        ToolHubAction("Terminal Workbench", "Sandboxed /workspace", Icons.Outlined.Terminal, AtlasDestination.TERMINAL),
        ToolHubAction("Repo Engineer", "GitHub/GitLab/PR & CI", Icons.Outlined.IntegrationInstructions, AtlasDestination.GITHUB),
        ToolHubAction("AutoDev Coding", "Projects & code gen", Icons.Outlined.Code, AtlasDestination.PROJECTS),
        ToolHubAction("File Management", "Workspace files", Icons.Outlined.FolderOpen, AtlasDestination.FILES),
        ToolHubAction("Automation & Cron", "WorkManager & events", Icons.Outlined.Schedule, AtlasDestination.AUTOMATION),
        ToolHubAction("Phone Operator", "EYES • EARS • HANDS • Call", Icons.Outlined.SettingsVoice, AtlasDestination.PHONE_OPERATOR),
        ToolHubAction("Agent Management", "Specialist Council", Icons.Outlined.Groups, AtlasDestination.AGENTS),
        ToolHubAction("Model Management", "Gemini / Qwen / Local", Icons.Outlined.Memory, AtlasDestination.MODELS),
        ToolHubAction("Memory Management", "Memory Universe", Icons.Outlined.Psychology, AtlasDestination.MEMORY)
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("Tools Hub", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Direct access to all ATLAS CORE capabilities without cluttering chat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            tools.chunked(2).forEach { pair ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { tool ->
                        AtlasCard(
                            contentPadding = 12.dp,
                            onClick = { onSelectTool(tool) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tool_hub_${tool.title.lowercase().replace(" ", "_")}")
                        ) {
                            Icon(tool.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.height(8.dp))
                            Text(tool.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tool.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
