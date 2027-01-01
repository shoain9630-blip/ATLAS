package com.example.core.ai

enum class IntentLanguageHint {
    ENGLISH,
    HINGLISH,
    MIXED
}

data class ClassifiedIntent(
    val intent: String,
    val complexity: String,
    val preferredAgentName: String,
    val recommendedTools: List<String>,
    val languageHint: IntentLanguageHint,
    val confidence: Float,
    val matchedKeywords: List<String>
)

/**
 * Pure-Kotlin intent classifier supporting both English and Hinglish commands.
 * Used by QUEEN AI and the Supervisor Execution Engine to route prompts to
 * specialist agents, models, and discoverable tools.
 */
object ChatIntentClassifier {

    private data class IntentRule(
        val intent: String,
        val preferredAgent: String,
        val tools: List<String>,
        val englishKeywords: List<String>,
        val hinglishKeywords: List<String>
    )

    private val hinglishMarkers = setOf(
        "karo", "kar", "kardo", "karna", "banao", "batao", "dikhao", "chalu", "band",
        "rakho", "save karo", "yaad", "kya", "kaise", "hai", "hain", "mera", "meri",
        "mere", "hum", "aap", "mujhe", "namaste", "shukriya", "theek", "nahi", "aur",
        "mein", "par", "se", "ko", "bhejo", "dhoondo", "check karo", "fix karo",
        "likho", "padho", "hatao", "safai", "sab", "yeh", "woh", "chahiye", "milega"
    )

    private val rules = listOf(
        IntentRule(
            intent = "SECURITY_AUDIT",
            preferredAgent = "Security Agent",
            tools = listOf("system_diagnostics", "workspace_list"),
            englishKeywords = listOf(
                "security", "vulnerability", "secret", "auth", "encrypt", "permission",
                "audit", "owasp", "leak", "token exposure", "keystore", "firewall"
            ),
            hinglishKeywords = listOf(
                "suraksha", "security check", "security audit", "token leak", "key safe",
                "encrypt karo", "permission check", "audit karo", "secret check"
            )
        ),
        IntentRule(
            intent = "SOFTWARE_ENGINEERING",
            preferredAgent = "Android Developer",
            tools = listOf("workspace_read", "workspace_write", "terminal_command"),
            englishKeywords = listOf(
                "code", "kotlin", "python", "bug", "debug", "refactor", "compile",
                "compose", "api", "sql", "function", "class", "gradle", "unit test",
                "crash", "stacktrace", "build error", "fix error", "algorithm"
            ),
            hinglishKeywords = listOf(
                "code likho", "code banao", "debug karo", "bug fix", "error fix",
                "compile karo", "test likho", "code samjhao", "function banao",
                "refactor karo", "crash fix", "app banao"
            )
        ),
        IntentRule(
            intent = "MEMORY_OPERATION",
            preferredAgent = "Memory Agent",
            tools = listOf("memory_search", "memory_save"),
            englishKeywords = listOf(
                "remember", "save memory", "recall", "what did i tell", "memory vault",
                "forget", "store note", "my preference", "find memory", "vector search"
            ),
            hinglishKeywords = listOf(
                "yaad rakho", "yaad rakhna", "memory save", "memory mein", "kya yaad",
                "save karo note", "purani baat", "memory dikhao", "yaad hai", "dhoondo memory",
                "preference save"
            )
        ),
        IntentRule(
            intent = "GITHUB_OPERATIONS",
            preferredAgent = "GitHub Agent",
            tools = listOf("github_status", "terminal_command"),
            englishKeywords = listOf(
                "github", "pull request", "repo", "repository", "commit", "branch",
                "issue", "ci failure", "workflow run", "merge", "git status"
            ),
            hinglishKeywords = listOf(
                "github repo", "repo dikhao", "repo banao", "issue banao", "commit karo",
                "ci fail", "ci fix", "github check", "branch banao", "pr review"
            )
        ),
        IntentRule(
            intent = "TERMINAL_OPERATIONS",
            preferredAgent = "Terminal Agent",
            tools = listOf("terminal_command", "workspace_list", "workspace_write", "workspace_read"),
            englishKeywords = listOf(
                "terminal", "shell", "command", "mkdir", "script", "create file",
                "list files", "read file", "delete file", "workspace", "directory"
            ),
            hinglishKeywords = listOf(
                "file banao", "file likho", "file padho", "file dikhao", "files dikhao",
                "folder banao", "terminal chalao", "command chalao", "script chalao",
                "workspace dikhao", "terminal status"
            )
        ),
        IntentRule(
            intent = "RESEARCH_ANALYSIS",
            preferredAgent = "Research Agent",
            tools = listOf("browser_validate_url", "memory_search"),
            englishKeywords = listOf(
                "research", "compare", "sources", "summarize", "article", "url",
                "web", "website", "explain", "deep dive", "benchmark"
            ),
            hinglishKeywords = listOf(
                "research karo", "compare karo", "summarize karo", "website summarize",
                "url check", "jaankari do", "jankari do", "batao kya hai", "difference batao",
                "samjhao", "search karo"
            )
        ),
        IntentRule(
            intent = "CREATIVE_DIRECTION",
            preferredAgent = "Video Editor",
            tools = listOf("workspace_write"),
            englishKeywords = listOf(
                "video", "edit brief", "montage", "color grade", "motion",
                "storyboard", "sound design", "reel", "youtube script"
            ),
            hinglishKeywords = listOf(
                "video edit", "reel banao", "script likho", "storyboard banao",
                "editing brief", "sound effect", "color grade karo", "video idea"
            )
        ),
        IntentRule(
            intent = "VISUAL_DESIGN",
            preferredAgent = "Image Designer",
            tools = listOf("workspace_write"),
            englishKeywords = listOf(
                "image", "poster", "logo", "design", "illustration", "concept art",
                "banner", "thumbnail", "ui mockup", "icon"
            ),
            hinglishKeywords = listOf(
                "image banao", "image bana do", "photo banao", "logo banao", "poster banao",
                "banner banao", "thumbnail banao", "design karo", "icon banao"
            )
        ),
        IntentRule(
            intent = "AUTOMATION_PLANNING",
            preferredAgent = "Automation Agent",
            tools = listOf("system_diagnostics", "workspace_write"),
            englishKeywords = listOf(
                "workflow", "schedule", "automate", "recurring", "cron", "trigger",
                "pipeline", "automation"
            ),
            hinglishKeywords = listOf(
                "automation chalu", "automation banao", "workflow banao", "schedule karo",
                "daily chalao", "auto run", "trigger set", "roz chalao"
            )
        ),
        IntentRule(
            intent = "COMPLEX_REASONING",
            preferredAgent = "Software Architect",
            tools = listOf("memory_search", "system_diagnostics"),
            englishKeywords = listOf(
                "plan", "architecture", "roadmap", "mission", "strategy",
                "math", "prove", "orchestrate", "multi-step", "delegate", "supervisor"
            ),
            hinglishKeywords = listOf(
                "plan banao", "mission banao", "roadmap do", "strategy banao",
                "architecture design", "step by step", "poora plan", "multi step",
                "agent delegate", "kaam baant do"
            )
        ),
        IntentRule(
            intent = "MODEL_DIAGNOSTICS",
            preferredAgent = "Model Router",
            tools = listOf("model_health_check", "system_diagnostics"),
            englishKeywords = listOf(
                "model status", "switch model", "fallback model", "local model", "ollama",
                "provider health", "latency", "api status", "diagnostics", "system status"
            ),
            hinglishKeywords = listOf(
                "model badlo", "model switch", "system status batao", "health check karo",
                "kaunsa model", "local model chalao", "server check", "status batao"
            )
        )
    )

    private val greetingKeywords = listOf(
        "hi", "hello", "hey", "namaste", "namaskar", "kaise ho", "kya haal",
        "good morning", "good evening", "shukriya", "thanks", "thank you"
    )

    fun detectLanguageHint(prompt: String): IntentLanguageHint {
        val tokens = tokenize(prompt)
        if (tokens.isEmpty()) return IntentLanguageHint.ENGLISH
        val hinglishHits = tokens.count { it in hinglishMarkers }
        val lower = prompt.lowercase()
        val phraseHits = hinglishMarkers.count { " " in it && it in lower }
        val total = hinglishHits + phraseHits
        return when {
            total == 0 -> IntentLanguageHint.ENGLISH
            total >= 2 || (tokens.size <= 5 && total >= 1) -> IntentLanguageHint.HINGLISH
            else -> IntentLanguageHint.MIXED
        }
    }

    fun classify(prompt: String): ClassifiedIntent {
        val trimmed = prompt.trim()
        val lower = trimmed.lowercase()
        val tokens = tokenize(lower).toSet()
        val languageHint = detectLanguageHint(trimmed)

        if (trimmed.isEmpty()) {
            return ClassifiedIntent(
                intent = "GENERAL_CONVERSATION",
                complexity = "LOW",
                preferredAgentName = "QUEEN AI",
                recommendedTools = emptyList(),
                languageHint = languageHint,
                confidence = 0.3f,
                matchedKeywords = emptyList()
            )
        }

        // Exact token-aware substring matching for higher precision on short words.
        var bestRule: IntentRule? = null
        var bestScore = 0
        var bestMatches = emptyList<String>()

        for (rule in rules) {
            val matches = mutableListOf<String>()
            var score = 0
            for (kw in rule.hinglishKeywords) {
                if (matchesPhrase(lower, tokens, kw)) {
                    matches.add(kw)
                    score += if (" " in kw) 5 else 4
                }
            }
            for (kw in rule.englishKeywords) {
                if (matchesPhrase(lower, tokens, kw)) {
                    matches.add(kw)
                    score += if (" " in kw) 4 else 3
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestRule = rule
                bestMatches = matches.distinct()
            }
        }

        val intent: String
        val preferredAgent: String
        val recommendedTools: List<String>
        val confidence: Float

        if (bestRule != null && bestScore > 0) {
            intent = bestRule.intent
            preferredAgent = when {
                bestRule.intent == "SOFTWARE_ENGINEERING" &&
                    ("debug" in lower || "bug" in lower || "crash" in lower || "error" in lower) -> "Debugging Agent"
                else -> bestRule.preferredAgent
            }
            recommendedTools = bestRule.tools
            confidence = (0.55f + (bestScore.coerceAtMost(12) * 0.035f)).coerceAtMost(0.97f)
        } else if (greetingKeywords.any { matchesPhrase(lower, tokens, it) } && trimmed.length <= 80) {
            intent = "GENERAL_CONVERSATION"
            preferredAgent = "QUEEN AI"
            recommendedTools = emptyList()
            confidence = 0.85f
            bestMatches = greetingKeywords.filter { matchesPhrase(lower, tokens, it) }
        } else {
            intent = "GENERAL_CONVERSATION"
            preferredAgent = "QUEEN AI"
            recommendedTools = emptyList()
            confidence = 0.45f
        }

        val complexity = when {
            trimmed.length > 420 || intent in setOf("SOFTWARE_ENGINEERING", "SECURITY_AUDIT", "COMPLEX_REASONING") -> "HIGH"
            trimmed.length > 140 || intent in setOf("RESEARCH_ANALYSIS", "CREATIVE_DIRECTION", "AUTOMATION_PLANNING", "GITHUB_OPERATIONS") -> "MEDIUM"
            else -> "LOW"
        }

        return ClassifiedIntent(
            intent = intent,
            complexity = complexity,
            preferredAgentName = preferredAgent,
            recommendedTools = recommendedTools,
            languageHint = languageHint,
            confidence = confidence,
            matchedKeywords = bestMatches
        )
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }

    private fun matchesPhrase(lower: String, tokens: Set<String>, phrase: String): Boolean {
        return if (" " in phrase || "-" in phrase) {
            lower.contains(phrase)
        } else if (phrase.length <= 3) {
            phrase in tokens
        } else {
            lower.contains(phrase)
        }
    }
}
