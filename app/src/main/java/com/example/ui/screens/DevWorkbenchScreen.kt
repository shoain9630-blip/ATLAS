package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AtlasDestination
import com.example.core.tools.BrowserIntelligence
import com.example.core.tools.DevConsoleMessage
import com.example.core.tools.DomInspectionSnapshot
import com.example.core.tools.WebsiteRiskLevel
import com.example.core.tools.WebsiteSafetyEngine
import com.example.core.tools.WebsiteSafetyVerdict
import com.example.ui.AtlasViewModel
import com.example.ui.components.AtlasCard
import com.example.ui.theme.*

/**
 * Integrated Developer Workbench uniting:
 * 0 -> Sandboxed Developer Terminal (/workspace commands + grep/find/diff/tree)
 * 1 -> Sandboxed WebView Browser (strict scheme filter + page summary)
 * 2 -> Live DevTools (WebChromeClient console logs + DOM inspector + CSS query + JS eval)
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DevWorkbenchScreen(
    viewModel: AtlasViewModel,
    initialTab: Int = 0
) {
    BackHandler { viewModel.navigateTo(AtlasDestination.HOME) }
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab) }

    // Shared browser state across Browser & DevTools tabs
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var urlInput by remember { mutableStateOf("https://developer.android.com") }
    var currentUrl by remember { mutableStateOf("https://developer.android.com") }
    var consoleMessages by remember { mutableStateOf<List<DevConsoleMessage>>(emptyList()) }
    var consoleSeq by remember { mutableLongStateOf(1L) }
    var domSnapshot by remember { mutableStateOf<DomInspectionSnapshot?>(null) }
    var selectorInput by remember { mutableStateOf("h1, h2") }
    var selectorOutput by remember { mutableStateOf("") }
    var jsEvalInput by remember { mutableStateOf("document.title") }
    var jsEvalOutput by remember { mutableStateOf("") }
    val blockedDomains by viewModel.blockedWebsites.collectAsStateWithLifecycle()
    var safetyBanner by remember { mutableStateOf<WebsiteSafetyVerdict?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = activeTab) {
            Tab(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                text = { Text("Terminal") },
                modifier = Modifier.testTag("workbench_tab_terminal")
            )
            Tab(
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                text = { Text("Browser") },
                modifier = Modifier.testTag("workbench_tab_browser")
            )
            Tab(
                selected = activeTab == 2,
                onClick = { activeTab = 2 },
                text = { Text("DevTools (${consoleMessages.size})") },
                modifier = Modifier.testTag("workbench_tab_devtools")
            )
        }

        when (activeTab) {
            0 -> AtlasTerminalScreen(viewModel = viewModel)

            1, 2 -> {
                // Keep WebView alive while switching between Browser and DevTools
                val browserModifier = if (activeTab == 1) {
                    Modifier.weight(1f).fillMaxWidth()
                } else {
                    Modifier.fillMaxWidth().height(0.dp)
                }

                if (activeTab == 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(onClick = { webViewRef?.goBack() }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            placeholder = { Text("HTTPS URL or search") },
                            modifier = Modifier.weight(1f).testTag("browser_url_input")
                        )
                        IconButton(onClick = {
                            BrowserIntelligence.normalizeAndValidateUrl(urlInput)
                                .onSuccess { safe ->
                                    val verdict = WebsiteSafetyEngine.evaluate(safe, blockedDomains)
                                    safetyBanner = if (verdict.level == WebsiteRiskLevel.SAFE) null else verdict
                                    if (verdict.level == WebsiteRiskLevel.BLOCKED) {
                                        viewModel.logBrowserEvent("SAFETY_BLOCKED", safe, verdict.reasons.joinToString("; "))
                                        viewModel.showBanner("Blocked unsafe site: ${verdict.host}")
                                    } else {
                                        currentUrl = safe
                                        webViewRef?.loadUrl(safe)
                                        viewModel.logBrowserEvent("NAVIGATE", safe, "Safety: ${verdict.level.label} (${verdict.score})")
                                    }
                                }
                                .onFailure { viewModel.showBanner(it.localizedMessage ?: "Blocked unsafe URL.") }
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Go")
                        }
                        IconButton(onClick = {
                            webViewRef?.evaluateJavascript("(function(){return document.body ? document.body.innerText.slice(0,8000) : '';})()") { raw ->
                                val decoded = BrowserIntelligence.decodeJsString(raw)
                                if (decoded.isNotBlank()) viewModel.summarizePageInChat(currentUrl, decoded)
                                else viewModel.showBanner("No readable text extracted from page.")
                            }
                        }) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = "Summarize page with QUEEN", tint = MaterialTheme.colorScheme.primary)
                        }
                    }

                    safetyBanner?.let { verdict ->
                        val isBlocked = verdict.level == WebsiteRiskLevel.BLOCKED
                        Surface(
                            color = if (isBlocked) AtlasErrorBg else AtlasDegradedBg,
                            border = BorderStroke(1.dp, (if (isBlocked) AtlasError else AtlasDegraded).copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).testTag("browser_safety_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (isBlocked) Icons.Rounded.GppBad else Icons.Rounded.WarningAmber,
                                    contentDescription = verdict.level.label,
                                    tint = if (isBlocked) AtlasError else AtlasDegraded,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${verdict.level.label} • Risk ${verdict.score}/100 (${verdict.host})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isBlocked) AtlasError else AtlasDegraded
                                    )
                                    Text(
                                        verdict.reasons.joinToString(" "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                TextButton(onClick = { safetyBanner = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Dismiss")
                                }
                            }
                        }
                    }
                }

                AndroidView(
                    modifier = browserModifier,
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                                    if (msg != null) {
                                        val lvl = msg.messageLevel()?.name ?: "LOG"
                                        val entry = DevConsoleMessage(
                                            id = consoleSeq++,
                                            level = lvl,
                                            message = msg.message().orEmpty().take(400),
                                            source = msg.sourceId().orEmpty().substringAfterLast('/'),
                                            lineNumber = msg.lineNumber(),
                                            timestampMs = System.currentTimeMillis()
                                        )
                                        consoleMessages = (listOf(entry) + consoleMessages).take(80)
                                    }
                                    return true
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val next = request?.url?.toString().orEmpty()
                                    if (BrowserIntelligence.normalizeAndValidateUrl(next).isFailure) return true
                                    val verdict = WebsiteSafetyEngine.evaluate(next, blockedDomains)
                                    if (verdict.level == WebsiteRiskLevel.BLOCKED) {
                                        safetyBanner = verdict
                                        viewModel.logBrowserEvent("SAFETY_BLOCKED", next, verdict.reasons.joinToString("; "))
                                        return true
                                    }
                                    if (verdict.level == WebsiteRiskLevel.WARNING) {
                                        safetyBanner = verdict
                                    }
                                    return false
                                }
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (!url.isNullOrBlank()) {
                                        currentUrl = url
                                        urlInput = url
                                        viewModel.logBrowserEvent("LOADED", url, "Page ready")
                                    }
                                }
                            }
                            loadUrl(currentUrl)
                            webViewRef = this
                        }
                    }
                )

                if (activeTab == 2) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // DOM Inspection Panel
                        AtlasCard(contentPadding = 12.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("DOM Inspector", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                FilledTonalButton(
                                    onClick = {
                                        val view = webViewRef
                                        if (view == null) {
                                            viewModel.showBanner("Open the Browser tab first to load a page.")
                                        } else {
                                            view.evaluateJavascript(BrowserIntelligence.DOM_INSPECT_SCRIPT) { raw ->
                                                domSnapshot = BrowserIntelligence.parseDomSnapshot(raw.orEmpty())
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("devtools_inspect_dom_button")
                                ) {
                                    Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Inspect DOM")
                                }
                            }
                            domSnapshot?.let { snap ->
                                Spacer(Modifier.height(6.dp))
                                Text(snap.title.ifBlank { "(untitled)" }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                Text(
                                    "Nodes: ${snap.elementCount} • Links: ${snap.linkCount} • Images: ${snap.imageCount} • Forms: ${snap.formCount} • Scripts: ${snap.scriptCount} • CSS: ${snap.stylesheetCount}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (snap.headings.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text("Heading Outline", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    snap.headings.take(8).forEach {
                                        Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = AtlasMonoFont))
                                    }
                                }
                                if (snap.metaTags.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text("Meta Tags", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    snap.metaTags.take(6).forEach {
                                        Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = {
                                        val report = buildString {
                                            appendLine("URL: ${snap.url}")
                                            appendLine("Title: ${snap.title}")
                                            appendLine("Counts: nodes=${snap.elementCount}, links=${snap.linkCount}, imgs=${snap.imageCount}, forms=${snap.formCount}, scripts=${snap.scriptCount}")
                                            appendLine("Headings:\n${snap.headings.joinToString("\n")}")
                                            val errs = consoleMessages.filter { it.level == "ERROR" }.take(10)
                                            if (errs.isNotEmpty()) appendLine("Console Errors:\n${errs.joinToString("\n") { it.message }}")
                                        }
                                        viewModel.navigateTo(AtlasDestination.HOME)
                                        viewModel.sendMessage("Analyze this live page DOM & DevTools console report for bugs, accessibility, or SEO issues:\n\n$report")
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Text("Send DOM & Console to QUEEN")
                                }
                            }
                        }

                        // CSS Selector Query Tool
                        AtlasCard(contentPadding = 12.dp) {
                            Text("CSS Selector Query", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = selectorInput,
                                    onValueChange = { selectorInput = it },
                                    singleLine = true,
                                    textStyle = LocalTextStyle.current.copy(fontFamily = AtlasMonoFont),
                                    placeholder = { Text("h1, a.btn, meta") },
                                    modifier = Modifier.weight(1f).testTag("devtools_selector_input")
                                )
                                Button(
                                    onClick = {
                                        webViewRef?.evaluateJavascript(BrowserIntelligence.buildSelectorQueryScript(selectorInput)) { raw ->
                                            selectorOutput = BrowserIntelligence.decodeJsString(raw)
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Query") }
                            }
                            if (selectorOutput.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(selectorOutput, style = MaterialTheme.typography.bodySmall.copy(fontFamily = AtlasMonoFont))
                            }
                        }

                        // Live JS Evaluator
                        AtlasCard(contentPadding = 12.dp) {
                            Text("JS Console Eval (Current Page)", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = jsEvalInput,
                                    onValueChange = { jsEvalInput = it },
                                    singleLine = true,
                                    textStyle = LocalTextStyle.current.copy(fontFamily = AtlasMonoFont),
                                    placeholder = { Text("document.title") },
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        webViewRef?.evaluateJavascript(jsEvalInput) { raw ->
                                            jsEvalOutput = raw ?: "null"
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Eval") }
                            }
                            if (jsEvalOutput.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text("> $jsEvalOutput", style = MaterialTheme.typography.bodySmall.copy(fontFamily = AtlasMonoFont), color = MaterialTheme.colorScheme.primary)
                            }
                        }

                        // Console Stream
                        AtlasCard(contentPadding = 12.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Live Console (${consoleMessages.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                TextButton(onClick = { consoleMessages = emptyList() }) { Text("Clear") }
                            }
                            if (consoleMessages.isEmpty()) {
                                Text("No console output captured from $currentUrl yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                consoleMessages.take(25).forEach { msg ->
                                    val clr = when (msg.level) {
                                        "ERROR" -> AtlasError
                                        "WARNING" -> AtlasDegraded
                                        else -> AtlasCyanBright
                                    }
                                    Text(
                                        "[${msg.level}] ${msg.message} (${msg.source}:${msg.lineNumber})",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = AtlasMonoFont),
                                        color = clr,
                                        modifier = Modifier.padding(vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}
