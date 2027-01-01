package com.example.core.execution

/** Routes only explicit action requests to background missions; ordinary conversation stays chat. */
object ChatIntentClassifier {
    private val commandStart = Regex("""(?iu)^\s*(?:please\s+|hey\s+atlas[, ]*\s*)?(?:do|make|build|create|run|execute|fix|test|search|research|download|upload|send|open|install|generate|implement|update|delete|schedule|automate|analyze|analyse|compare|summarize|verify|check|karo|banao|chalao|bhejo|dhundo|jodo|likho)\b""")
    private val requestForm = Regex("""(?iu)^\s*(?:can you|could you|please can you|i want you to|i need you to)\s+(?:please\s+)?(?:do|make|build|create|run|execute|fix|test|search|research|download|upload|send|open|install|generate|implement|update|delete|schedule|automate|analyze|analyse|compare|summarize|verify|check)\b""")
    private val questionLead = Regex("""(?iu)^\s*(?:do you|did you|are you|what can you|how can you|can you tell me|could you tell me)\b""")
    private val hinglishCommandEnd = Regex("""(?iu)\b(?:karo|banao|chalao|bhejo|dhundo|jodo|likho)\s*[.!?]*$""")

    fun isActionRequest(text: String): Boolean {
        val clean = text.trim()
        if (clean.isBlank() || clean.length < 4) return false
        return !questionLead.containsMatchIn(clean) &&
            (commandStart.containsMatchIn(clean) ||
                requestForm.containsMatchIn(clean) ||
                hinglishCommandEnd.containsMatchIn(clean))
    }
}
