package com.example.core.ai

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/** Platform-neutral Core Intelligence primitives. Provider/network access is injected, never faked. */
data class ContextDocument(val id: String, val title: String, val content: String, val tags: Set<String> = emptySet(), val importance: Int = 5, val updatedAtMs: Long = 0L, val sensitive: Boolean = false)
data class ContextMatch(val document: ContextDocument, val score: Double, val matchedTerms: Set<String>)

class ContextIntelligenceEngine {
    private val stopWords = setOf("the", "and", "for", "that", "with", "this", "from", "have", "what", "when", "where", "how", "can", "you", "your", "are")
    fun rank(query: String, documents: List<ContextDocument>, nowMs: Long = System.currentTimeMillis(), limit: Int = 8): List<ContextMatch> {
        require(limit >= 0)
        val terms = tokenize(query).filterNot { it in stopWords }.toSet()
        if (terms.isEmpty()) return emptyList()
        return documents.asSequence().filterNot { it.sensitive }.mapNotNull { doc ->
            val titleTerms = tokenize(doc.title).toSet()
            val bodyTerms = tokenize(doc.content).toSet()
            val tagTerms = doc.tags.flatMap(::tokenize).toSet()
            val matched = terms.intersect(titleTerms + bodyTerms + tagTerms)
            if (matched.isEmpty()) null else {
                val titleHits = matched.intersect(titleTerms).size
                val tagHits = matched.intersect(tagTerms).size
                val recencyDays = if (doc.updatedAtMs <= 0L) 3650.0 else max(0.0, (nowMs - doc.updatedAtMs).toDouble() / 86_400_000.0)
                val recency = 2.0 / (1.0 + recencyDays / 30.0)
                ContextMatch(doc, matched.size * 2.0 + titleHits * 2.5 + tagHits * 1.5 + doc.importance.coerceIn(0, 10) * 0.25 + recency, matched)
            }
        }.sortedWith(compareByDescending<ContextMatch> { it.score }.thenBy { it.document.id }).take(limit).toList()
    }
    private fun tokenize(value: String): List<String> = value.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }
}

data class ReasoningCheck(val passed: Boolean, val findings: List<String>)
class AdvancedReasoningEngine {
    fun check(answer: String, requiredConstraints: List<String> = emptyList(), forbiddenClaims: List<String> = emptyList()): ReasoningCheck {
        val findings = mutableListOf<String>()
        if (answer.isBlank()) findings += "Answer is empty."
        requiredConstraints.filter { it.isNotBlank() && !answer.contains(it, ignoreCase = true) }.forEach { findings += "Missing required constraint: $it" }
        forbiddenClaims.filter { it.isNotBlank() && answer.contains(it, ignoreCase = true) }.forEach { findings += "Potentially unsupported claim detected: $it" }
        return ReasoningCheck(findings.isEmpty(), findings)
    }
}

data class PlanStep(val id: String, val title: String, val dependsOn: Set<String> = emptySet(), val requiresApproval: Boolean = false)
data class ValidatedPlan(val orderedSteps: List<PlanStep>, val errors: List<String>) { val valid get() = errors.isEmpty() }
class PlanningIntelligenceEngine {
    fun validateAndOrder(steps: List<PlanStep>): ValidatedPlan {
        val errors = mutableListOf<String>()
        if (steps.map { it.id }.distinct().size != steps.size) errors += "Step IDs must be unique."
        val ids = steps.map { it.id }.toSet()
        steps.forEach { step -> if (step.id.isBlank() || step.title.isBlank()) errors += "Step ID and title must not be blank."; (step.dependsOn - ids).forEach { errors += "${step.id} depends on missing step $it." } }
        if (errors.isNotEmpty()) return ValidatedPlan(emptyList(), errors.distinct())
        val remaining = steps.associateBy { it.id }.toMutableMap()
        val completed = linkedSetOf<String>()
        val ordered = mutableListOf<PlanStep>()
        while (remaining.isNotEmpty()) {
            val ready = remaining.values.filter { completed.containsAll(it.dependsOn) }.sortedBy { it.id }
            if (ready.isEmpty()) return ValidatedPlan(emptyList(), listOf("Dependency cycle detected."))
            ready.forEach { ordered += it; completed += it.id; remaining.remove(it.id) }
        }
        return ValidatedPlan(ordered, emptyList())
    }
}

data class ResearchEvidence(val sourceId: String, val title: String, val excerpt: String, val uri: String, val retrievedAtMs: Long, val trust: Double)
data class ResearchFinding(val claim: String, val evidence: List<ResearchEvidence>, val confidence: Double)
fun interface KnowledgeResearchProvider { suspend fun search(query: String, limit: Int): List<ResearchEvidence> }
class KnowledgeResearchEngine(private val provider: KnowledgeResearchProvider) {
    suspend fun research(query: String, limit: Int = 5): Result<List<ResearchFinding>> = runCatching {
        require(query.isNotBlank()) { "Research query must not be blank." }
        require(limit in 1..20) { "Evidence limit must be between 1 and 20." }
        provider.search(query, limit).filter { it.title.isNotBlank() && it.excerpt.isNotBlank() && it.uri.startsWith("https://") && it.trust in 0.0..1.0 }
            .distinctBy { it.uri }.map { ResearchFinding(it.title, listOf(it), it.trust.coerceIn(0.0, 1.0)) }
    }
}

data class EvaluationReport(val score: Double, val passed: Boolean, val issues: List<String>)
class SelfEvaluationEngine {
    fun evaluate(answer: String, requiredTopics: List<String> = emptyList(), maxLength: Int = 12_000): EvaluationReport {
        val issues = mutableListOf<String>()
        if (answer.isBlank()) issues += "empty_output"
        if (answer.length > maxLength) issues += "output_exceeds_limit"
        requiredTopics.filter { it.isNotBlank() && !answer.contains(it, true) }.forEach { issues += "missing_topic:$it" }
        val score = (1.0 - issues.size * 0.25).coerceIn(0.0, 1.0)
        return EvaluationReport(score, issues.isEmpty(), issues)
    }
}

data class UncertaintyAssessment(val score: Double, val level: String, val reasons: List<String>)
class UncertaintyDetectionEngine {
    fun assess(answer: String, evidenceCount: Int = 0, hasCurrentData: Boolean = false, containsExplicitAssumptions: Boolean = false): UncertaintyAssessment {
        val reasons = mutableListOf<String>()
        var score = 0.15
        if (answer.isBlank()) { score += 0.6; reasons += "No answer available." }
        if (evidenceCount == 0) { score += 0.25; reasons += "No independent evidence supplied." }
        if (!hasCurrentData) { score += 0.1; reasons += "Currentness has not been verified." }
        if (containsExplicitAssumptions) { score += 0.1; reasons += "Answer depends on stated assumptions." }
        val bounded = score.coerceIn(0.0, 1.0)
        return UncertaintyAssessment(bounded, when { bounded >= 0.7 -> "HIGH"; bounded >= 0.4 -> "MEDIUM"; else -> "LOW" }, reasons)
    }
}

/** Feedback is bounded, aggregate and in-memory; persistence must be supplied by the app repository. */
class LearningFeedbackEngine(private val maxSignals: Int = 500) {
    private val signals = ConcurrentHashMap<String, Long>()
    init { require(maxSignals > 0) }
    fun record(category: String, helpful: Boolean) {
        require(category.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "Feedback category is invalid." }
        signals.merge(category, if (helpful) 1L else -1L) { old, delta -> (old + delta).coerceIn(-10_000L, 10_000L) }
        if (signals.size > maxSignals) signals.keys.sorted().take(signals.size - maxSignals).forEach(signals::remove)
    }
    fun score(category: String): Long = signals[category] ?: 0L
    fun snapshot(): Map<String, Long> = signals.toSortedMap().toMap()
    fun restore(snapshot: Map<String, Long>) {
        signals.clear()
        snapshot.entries.asSequence()
            .filter { it.key.matches(Regex("[A-Za-z0-9_.-]{1,64}")) }
            .sortedBy { it.key }
            .take(maxSignals)
            .forEach { (key, value) -> signals[key] = value.coerceIn(-10_000L, 10_000L) }
    }
}

enum class ErrorKind { TRANSIENT, AUTHORIZATION, INVALID_INPUT, NOT_FOUND, UNKNOWN }
data class ErrorDiagnosis(val kind: ErrorKind, val retryable: Boolean, val safeAction: String, val message: String)
class ErrorDetectionCorrectionEngine(private val maxRetries: Int = 2) {
    init { require(maxRetries >= 0) }
    fun diagnose(message: String, attempt: Int = 0): ErrorDiagnosis {
        val m = message.lowercase(Locale.ROOT)
        val kind = when { listOf("timeout", "429", "503", "504", "temporar", "unavailable").any(m::contains) -> ErrorKind.TRANSIENT; listOf("401", "403", "unauthorized", "forbidden").any(m::contains) -> ErrorKind.AUTHORIZATION; listOf("400", "invalid", "malformed", "validation").any(m::contains) -> ErrorKind.INVALID_INPUT; listOf("404", "not found").any(m::contains) -> ErrorKind.NOT_FOUND; else -> ErrorKind.UNKNOWN }
        val retry = kind == ErrorKind.TRANSIENT && attempt < maxRetries
        val action = when { retry -> "RETRY_WITH_BACKOFF"; kind == ErrorKind.AUTHORIZATION -> "REQUEST_PERMISSION_OR_REAUTHENTICATE"; kind == ErrorKind.INVALID_INPUT -> "VALIDATE_AND_CORRECT_INPUT"; kind == ErrorKind.NOT_FOUND -> "CHECK_RESOURCE_ID_AND_PATH"; else -> "STOP_AND_REPORT_DIAGNOSTIC" }
        return ErrorDiagnosis(kind, retry, action, message.take(500))
    }
}

class CoreIntelligenceEngine(researchProvider: KnowledgeResearchProvider? = null) {
    val context = ContextIntelligenceEngine()
    val reasoning = AdvancedReasoningEngine()
    val planning = PlanningIntelligenceEngine()
    val research: KnowledgeResearchEngine? = researchProvider?.let(::KnowledgeResearchEngine)
    val evaluation = SelfEvaluationEngine()
    val uncertainty = UncertaintyDetectionEngine()
    val learning = LearningFeedbackEngine()
    val errors = ErrorDetectionCorrectionEngine()
}
