package com.example.core.ai

import com.example.core.model.MemoryCategory
import com.example.core.model.MemoryRecord
import java.security.MessageDigest

/** Deterministic, offline-first memory policy. Secrets must be rejected by GuardianVault before calling this API. */
object MemoryIntelligence {
    data class Candidate(
        val title: String,
        val content: String,
        val category: String,
        val importance: Long,
        val tags: List<String>,
        val summary: String,
        val fingerprint: String,
        val expiresAtEpochMs: Long = 0L,
        val projectId: String = "",
        val agentId: String = "",
        val privacy: String = "SHARED"
    )

    private val explicitCues = listOf(
        "remember that", "please remember", "remember this", "don't forget", "do not forget",
        "from now on", "i prefer", "my preference is", "always use", "our project uses",
        "project architecture", "for this project", "yaad rakhna", "yaad rakhna ki",
        "hamesha", "mujhe pasand", "meri preference"
    )
    private val temporaryCues = listOf("for now", "temporary", "today only", "this week", "for a week", "filhaal", "abhi ke liye")

    fun extractCandidate(text: String, sourceChatId: String = "", projectId: String = "", agentId: String = ""): Candidate? {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.length < 20 || explicitCues.none { clean.contains(it, ignoreCase = true) }) return null
        val lower = clean.lowercase()
        val category = when {
            listOf("prefer", "preference", "pasand").any { it in lower } -> MemoryCategory.PREFERENCE.name
            listOf("project", "architecture", "our app", "our codebase").any { it in lower } -> MemoryCategory.PROJECT.name
            temporaryCues.any { it in lower } -> MemoryCategory.SHORT_TERM.name
            else -> MemoryCategory.LONG_TERM.name
        }
        val importance = when {
            listOf("critical", "must always", "core architecture", "security rule").any { it in lower } -> 9L
            category == MemoryCategory.PREFERENCE.name || category == MemoryCategory.PROJECT.name -> 8L
            else -> 6L
        }
        val expiry = if (temporaryCues.any { it in lower }) System.currentTimeMillis() + 7L * 24 * 60 * 60 * 1000 else 0L
        val memoryContent = explicitCues.firstOrNull { clean.startsWith(it, ignoreCase = true) }
            ?.let { clean.drop(it.length).trimStart(' ', ':', ',', '-') }
            ?.ifBlank { clean } ?: clean
        val title = memoryContent.take(80).trimEnd('.', ' ', ',')
        val summary = memoryContent.split(Regex("(?<=[.!?])\\s+")).firstOrNull().orEmpty().take(240).ifBlank { memoryContent.take(240) }
        return Candidate(title, memoryContent.take(600), category, importance, listOf("auto", category.lowercase()), summary, fingerprint(memoryContent, projectId, agentId), expiry, projectId, agentId)
    }

    fun fingerprint(text: String, projectId: String = "", agentId: String = ""): String {
        val normalized = "$projectId|$agentId|${normalize(text)}"
        val bytes = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun normalize(text: String): String = text.lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim().replace(Regex("\\s+"), " ")

    fun similarity(a: String, b: String): Double {
        val left = normalize(a).split(" ").filter { it.length > 2 }.toSet()
        val right = normalize(b).split(" ").filter { it.length > 2 }.toSet()
        if (left.isEmpty() || right.isEmpty()) return 0.0
        return left.intersect(right).size.toDouble() / left.union(right).size.toDouble()
    }

    fun findDuplicate(candidate: Candidate, memories: List<MemoryRecord>, nowEpochMs: Long = System.currentTimeMillis()): MemoryRecord? =
        memories.asSequence()
            .filterNot { isExpired(it, nowEpochMs) }
            .filter { it.privacy == candidate.privacy }
            .filter { it.projectId == candidate.projectId && it.agentId == candidate.agentId }
            .map { it to maxOf(if (candidate.fingerprint.isNotBlank() && candidate.fingerprint == it.fingerprint) 1.0 else 0.0, similarity(candidate.content, "${it.title} ${it.content}")) }
            .filter { it.second >= 0.82 }
            .maxByOrNull { it.second }?.first

    fun isExpired(memory: MemoryRecord, nowEpochMs: Long = System.currentTimeMillis()): Boolean =
        memory.expiresAtEpochMs > 0L && memory.expiresAtEpochMs <= nowEpochMs

    /** SHARED is available to QUEEN; PRIVATE stays in the user's vault; AGENT_ONLY is scoped to one agent. */
    fun retrieve(
        prompt: String,
        memories: List<MemoryRecord>,
        limit: Int = 5,
        agentId: String = "",
        projectId: String = "",
        nowEpochMs: Long = System.currentTimeMillis(),
        allowCrossProject: Boolean = false
    ): List<MemoryRecord> {
        val terms = normalize(prompt).split(" ").filter { it.length >= 3 }.toSet()
        return memories.asSequence()
            .filterNot { isExpired(it, nowEpochMs) }
            .filter { memory -> when (memory.privacy) {
                "SHARED" -> true
                "AGENT_ONLY" -> agentId.isNotBlank() && memory.agentId == agentId
                else -> false
            } }
            .filter { memory -> allowCrossProject || memory.projectId.isBlank() || (projectId.isNotBlank() && memory.projectId == projectId) }
            .map { memory ->
                val haystack = normalize("${memory.title} ${memory.content} ${memory.summary} ${memory.tags.joinToString(" ")}")
                val matches = terms.count { term -> haystack.split(" ").any { it == term || it.startsWith(term) } }
                val projectBoost = if (projectId.isNotBlank() && memory.projectId == projectId) 5 else 0
                memory to (matches * 4 + memory.importance.toInt() + projectBoost)
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit.coerceAtLeast(0))
            .map { it.first }
            .toList()
    }
}
