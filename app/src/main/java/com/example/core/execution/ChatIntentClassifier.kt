package com.example.core.execution

/** Routes only explicit action requests to background missions; ordinary conversation stays chat. */
object ChatIntentClassifier {
    private val commandStart = Regex("""(?iu)^\s*(?:please\s+|hey\s+atlas[, ]*\s*)?(?:do|make|build|create|run|execute|fix|test|search|research|download|upload|send|open|install|generate|implement|update|delete|schedule|automate|analyze|analyse|compare|summarize|verify|check|karo|banao|chalao|bhejo|dhundo|jodo|likho)\b""")
    private val requestForm = Regex("""(?iu)^\s*(?:can you|could you|please can you|i want you to|i need you to|mujhe .*? (?:kar|bana|chala|bhej|check) do|mere liye .*? kar do)\b""")
    fun isActionRequest(text: String): Boolean {
        val clean = text.trim()
        if (clean.isBlank() || clean.length < 4) return false
        return commandStart.containsMatchIn(clean) || requestForm.containsMatchIn(clean)
    }
}
