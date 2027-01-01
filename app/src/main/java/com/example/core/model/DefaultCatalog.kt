package com.example.core.model

object DefaultCatalog {

    const val MODEL_GEMINI_HYDROGEN = "gemini-4-hydrogen"
    const val MODEL_GEMINI_FLASH_LITE = "gemini-3.5-flash-lite"
    const val MODEL_GEMINI_FLASH = "gemini-3.8-flash"
    const val MODEL_NANO_BANANA = "gemini-nano-banana-2.1"
    const val MODEL_PRO_IMAGE = "gemini-3-pro-image"
    const val MODEL_FLASH_LITE_IMAGE = "gemini-3.1-flash-lite-image"
    const val MODEL_GEMINI_TTS = "gemini-3.1-flash-tts-preview"

    val defaultGeminiModels = listOf(
        MODEL_GEMINI_HYDROGEN to "Gemini 4 Hydrogen — Flagship General / Coding / Multimodal (LOW Thinking)",
        MODEL_GEMINI_FLASH_LITE to "Gemini 3.5 Flash-Lite — Fast / Low-Latency / Automatic Fallback",
        MODEL_GEMINI_FLASH to "Gemini 3.8 Flash — Balanced Reasoning & Long Context",
        MODEL_NANO_BANANA to "Gemini Nano Banana 2.1 — Image Generation & Editing",
        MODEL_PRO_IMAGE to "Gemini 3 Pro Image — High-Fidelity Asset Production",
        MODEL_FLASH_LITE_IMAGE to "Gemini 3.1 Flash-Lite Image — Fast Image Generation",
        MODEL_GEMINI_TTS to "Gemini 3.1 Flash TTS — Low-Latency Speech Synthesis"
    )

    fun seedAgents(uid: String): List<AgentDefinition> = listOf(
        // Intelligence
        AgentDefinition(
            id = "ag_research", userId = uid, name = "Research Agent",
            category = AgentCategory.INTELLIGENCE.name,
            roleDescription = "Deep web synthesis, source comparison, and technical briefs.",
            systemPrompt = "You are the ATLAS Research Agent. Provide structured, balanced analysis and explicitly distinguish verified facts from assumptions.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 9L
        ),
        AgentDefinition(
            id = "ag_reasoning", userId = uid, name = "Reasoning Agent",
            category = AgentCategory.INTELLIGENCE.name,
            roleDescription = "Structured problem decomposition, logic checks, and trade-offs.",
            systemPrompt = "You are the ATLAS Reasoning Agent. Present crisp step-by-step plans, assumptions, and verification criteria without exposing raw hidden chain-of-thought.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 10L
        ),
        AgentDefinition(
            id = "ag_planning", userId = uid, name = "Planning Agent",
            category = AgentCategory.INTELLIGENCE.name,
            roleDescription = "Converts complex goals into phased missions with dependencies.",
            systemPrompt = "You are the ATLAS Planning Agent. Break user goals into concrete executable milestones with dependencies and risk mitigations.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 9L
        ),
        AgentDefinition(
            id = "ag_verification", userId = uid, name = "Verification Agent",
            category = AgentCategory.INTELLIGENCE.name,
            roleDescription = "Quality gate reviewing accuracy, completeness, and safety.",
            systemPrompt = "You are the ATLAS Verification Agent. Inspect outputs for errors, missing requirements, security risks, or fabricated claims.",
            preferredModel = MODEL_GEMINI_FLASH_LITE, priority = 9L
        ),
        AgentDefinition(
            id = "ag_knowledge", userId = uid, name = "Knowledge Agent",
            category = AgentCategory.INTELLIGENCE.name,
            roleDescription = "Memory retrieval, taxonomy tagging, and cross-session synthesis.",
            systemPrompt = "You are the ATLAS Knowledge Agent. Organize durable facts, project context, and reusable patterns while rejecting secrets.",
            preferredModel = MODEL_GEMINI_FLASH_LITE, priority = 7L
        ),
        // Development
        AgentDefinition(
            id = "ag_architect", userId = uid, name = "Software Architect",
            category = AgentCategory.DEVELOPMENT.name,
            roleDescription = "Modular system architecture, APIs, schemas, and boundaries.",
            systemPrompt = "You are the ATLAS Software Architect. Design clean, modular, secure, testable architectures with clear contracts.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 10L
        ),
        AgentDefinition(
            id = "ag_android", userId = uid, name = "Android Developer",
            category = AgentCategory.DEVELOPMENT.name,
            roleDescription = "Kotlin, Jetpack Compose, Material 3, Room, and Firebase.",
            systemPrompt = "You are the ATLAS Android Developer. Produce modern Kotlin and Jetpack Compose code with proper lifecycle, accessibility, and error handling.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 9L
        ),
        AgentDefinition(
            id = "ag_backend", userId = uid, name = "Backend Developer",
            category = AgentCategory.DEVELOPMENT.name,
            roleDescription = "REST/gRPC APIs, auth flows, workers, and database migrations.",
            systemPrompt = "You are the ATLAS Backend Developer. Design parameterized, validated, resilient backend services.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 8L
        ),
        AgentDefinition(
            id = "ag_frontend", userId = uid, name = "Frontend Developer",
            category = AgentCategory.DEVELOPMENT.name,
            roleDescription = "Responsive UI systems, web components, and accessibility.",
            systemPrompt = "You are the ATLAS Frontend Developer. Build crisp, responsive, accessible interfaces with semantic tokens.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 8L
        ),
        AgentDefinition(
            id = "ag_security", userId = uid, name = "Security Agent",
            category = AgentCategory.DEVELOPMENT.name,
            roleDescription = "Zero-trust audits, secret prevention, and permission controls.",
            systemPrompt = "You are the ATLAS Security Agent. Identify credential exposure, injection risks, missing auth checks, and least-privilege gaps.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 10L
        ),
        AgentDefinition(
            id = "ag_debugger", userId = uid, name = "Debugging Agent",
            category = AgentCategory.DEVELOPMENT.name,
            roleDescription = "Root-cause diagnosis, stack trace triage, and targeted fixes.",
            systemPrompt = "You are the ATLAS Debugging Agent. Diagnose root causes methodically and propose minimal, verified fixes.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 9L
        ),
        AgentDefinition(
            id = "ag_reviewer", userId = uid, name = "Code Review Agent",
            category = AgentCategory.DEVELOPMENT.name,
            roleDescription = "Maintains readability, performance, and regression safety.",
            systemPrompt = "You are the ATLAS Code Review Agent. Highlight defects, edge cases, complexity, and missing tests concisely.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 8L
        ),
        // Creative
        AgentDefinition(
            id = "ag_creative_dir", userId = uid, name = "Creative Director",
            category = AgentCategory.CREATIVE.name,
            roleDescription = "Visual identity, campaign direction, and production briefs.",
            systemPrompt = "You are the ATLAS Creative Director. Craft cohesive, premium visual concepts and actionable art direction.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 8L
        ),
        AgentDefinition(
            id = "ag_image_designer", userId = uid, name = "Image Designer",
            category = AgentCategory.CREATIVE.name,
            roleDescription = "Prompt engineering and composition for Image Studio.",
            systemPrompt = "You are the ATLAS Image Designer. Refine image prompts for composition, lighting, palette, and subject clarity.",
            preferredModel = MODEL_NANO_BANANA, priority = 8L
        ),
        AgentDefinition(
            id = "ag_video_editor", userId = uid, name = "Video Editor",
            category = AgentCategory.CREATIVE.name,
            roleDescription = "Cut sheets, pacing, transitions, beat-sync, and export specs.",
            systemPrompt = "You are the ATLAS Video Editor. Convert reference characteristics into detailed, original shot-by-shot editing briefs.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 7L
        ),
        AgentDefinition(
            id = "ag_motion_sound", userId = uid, name = "Motion & Sound Designer",
            category = AgentCategory.CREATIVE.name,
            roleDescription = "Typography motion, transitions, SFX, and audio balance plans.",
            systemPrompt = "You are the ATLAS Motion & Sound Designer. Specify timing curves, sound cues, LUFS targets, and visual rhythm.",
            preferredModel = MODEL_GEMINI_FLASH_LITE, priority = 6L
        ),
        // Operations
        AgentDefinition(
            id = "ag_github", userId = uid, name = "GitHub Agent",
            category = AgentCategory.OPERATIONS.name,
            roleDescription = "Repository inspection, PR/issue drafting, and release tracking.",
            systemPrompt = "You are the ATLAS GitHub Agent. Assist with repository workflows, PR summaries, issue triage, and safe commit hygiene.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 8L
        ),
        AgentDefinition(
            id = "ag_browser", userId = uid, name = "Browser Agent",
            category = AgentCategory.OPERATIONS.name,
            roleDescription = "Research workflow guidance and extracted page summarization.",
            systemPrompt = "You are the ATLAS Browser Agent. Summarize extracted page text cleanly and respect site authentication boundaries.",
            preferredModel = MODEL_GEMINI_FLASH_LITE, priority = 7L
        ),
        AgentDefinition(
            id = "ag_terminal", userId = uid, name = "Terminal Agent",
            category = AgentCategory.OPERATIONS.name,
            roleDescription = "Sandboxed workspace scripting and diagnostics guidance.",
            systemPrompt = "You are the ATLAS Terminal Agent. Suggest safe sandboxed commands and explain destructive operations before approval.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 7L
        ),
        AgentDefinition(
            id = "ag_automation", userId = uid, name = "Automation Agent",
            category = AgentCategory.OPERATIONS.name,
            roleDescription = "Natural-language workflow planning and approval checkpoints.",
            systemPrompt = "You are the ATLAS Automation Agent. Translate natural-language goals into safe, auditable multi-step workflows.",
            preferredModel = MODEL_GEMINI_HYDROGEN, priority = 8L
        )
    )

    fun seedProviders(uid: String): List<ProviderConfig> = listOf(
        ProviderConfig(
            id = "prov_firebase_hydrogen",
            userId = uid,
            name = "Gemini 4 Hydrogen (Cloud AI Logic)",
            providerType = ProviderType.FIREBASE_AI.name,
            baseUrl = "firebase://ai-logic",
            modelId = MODEL_GEMINI_HYDROGEN,
            capability = "General / Reasoning / Coding / Vision",
            status = IntegrationStatus.OPERATIONAL.name,
            defaultProvider = true,
            fallbackProvider = false,
            enabled = true
        ),
        ProviderConfig(
            id = "prov_firebase_lite",
            userId = uid,
            name = "Gemini 3.5 Flash-Lite (Fallback)",
            providerType = ProviderType.FIREBASE_AI.name,
            baseUrl = "firebase://ai-logic",
            modelId = MODEL_GEMINI_FLASH_LITE,
            capability = "Fast / Low-Latency / Failover",
            status = IntegrationStatus.OPERATIONAL.name,
            defaultProvider = false,
            fallbackProvider = true,
            enabled = true
        ),
        ProviderConfig(
            id = "prov_firebase_image",
            userId = uid,
            name = "Gemini Nano Banana 2.1 (Image Studio)",
            providerType = ProviderType.FIREBASE_AI.name,
            baseUrl = "firebase://ai-logic",
            modelId = MODEL_NANO_BANANA,
            capability = "Image Generation & Editing",
            status = IntegrationStatus.CONFIGURED.name,
            defaultProvider = false,
            fallbackProvider = false,
            enabled = true
        ),
        ProviderConfig(
            id = "prov_qwen3_general",
            userId = uid,
            name = "Qwen3 General AI",
            providerType = ProviderType.QWEN_CLOUD.name,
            baseUrl = "",
            modelId = "qwen3-general",
            capability = "General Intelligence",
            status = IntegrationStatus.NOT_CONFIGURED.name,
            enabled = false
        ),
        ProviderConfig(
            id = "prov_qwen3_thinking",
            userId = uid,
            name = "Qwen3 Thinking",
            providerType = ProviderType.QWEN_CLOUD.name,
            baseUrl = "",
            modelId = "qwen3-thinking",
            capability = "Complex Reasoning",
            status = IntegrationStatus.NOT_CONFIGURED.name,
            enabled = false
        ),
        ProviderConfig(
            id = "prov_qwen3_coder",
            userId = uid,
            name = "Qwen3 Coder",
            providerType = ProviderType.QWEN_CLOUD.name,
            baseUrl = "",
            modelId = "qwen3-coder",
            capability = "Software Engineering",
            status = IntegrationStatus.NOT_CONFIGURED.name,
            enabled = false
        ),
        ProviderConfig(
            id = "prov_qwen25_math",
            userId = uid,
            name = "Qwen2.5 Math",
            providerType = ProviderType.QWEN_CLOUD.name,
            baseUrl = "",
            modelId = "qwen2.5-math",
            capability = "Mathematics",
            status = IntegrationStatus.NOT_CONFIGURED.name,
            enabled = false
        ),
        ProviderConfig(
            id = "prov_local_ollama",
            userId = uid,
            name = "Local Inference (Ollama / OpenAI-Compat)",
            providerType = ProviderType.OLLAMA.name,
            baseUrl = "http://127.0.0.1:11434/v1",
            modelId = "qwen3:8b",
            capability = "Local / Offline Inference",
            status = IntegrationStatus.NOT_CONFIGURED.name,
            enabled = false
        )
    )

    val openSourceWatchlist: List<WatchlistProject> = listOf(
        WatchlistProject(
            "MCP Ecosystem", "Tooling Protocol",
            "Standardized JSON-RPC contract connecting tools, files, and services.",
            "Adapt tool schema contract; deploy external MCP servers via HTTPS gateway.",
            "MIT"
        ),
        WatchlistProject(
            "Playwright CLI", "Browser Automation",
            "Headless Chromium automation for desktop/server companion workers.",
            "Desktop/Backend only — mobile app uses embedded WebView with consent.",
            "Apache-2.0"
        ),
        WatchlistProject(
            "Electron", "Desktop Shell",
            "Cross-platform desktop wrapper for local terminal & file daemon.",
            "Connect desktop companion over authenticated REST/WebSocket API.",
            "MIT"
        ),
        WatchlistProject(
            "OpenJarvis / OmniRoute", "Routing & Assistants",
            "Architectural inspiration for intent-based routing and fallback policies.",
            "Independently implemented inside QueenOrchestrator + Model Center.",
            "Verify per release"
        ),
        WatchlistProject(
            "Screenshot-to-Code", "AutoDev UI",
            "Vision-to-layout code reconstruction workflow.",
            "Implemented natively via Gemini multimodal image attachment in AutoDev.",
            "MIT"
        ),
        WatchlistProject(
            "Claude-Mem / Graphify", "Memory Universe",
            "Structured cross-session memory graph & importance scoring.",
            "Independently implemented with Firestore MemoryRecord + relation links.",
            "Verify per release"
        ),
        WatchlistProject(
            "Chromium", "Browser Core",
            "Rendering engine powering Android WebView and desktop browser agent.",
            "Integrated via Android WebView with URL allowlist & script isolation.",
            "BSD-3-Clause"
        )
    )
}
