package com.example.core.ai

import android.util.Log
import com.example.core.model.AgentDefinition
import com.example.core.model.DefaultCatalog
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "CouncilDeliberation"
private const val TURN_PRIMARY_TIMEOUT_MS = 25_000L
private const val TURN_FALLBACK_TIMEOUT_MS = 35_000L

enum class DeliberationPhase(val label: String) {
    IDLE("IDLE"),
    ROUND_1_OPENING("ROUND 1: OPENING POSITIONS"),
    ROUND_2_CRITIQUE("ROUND 2: PEER DEBATE"),
    ROUND_3_SYNTHESIS("ROUND 3: QUEEN VERDICT"),
    COMPLETED("CONSENSUS READY"),
    ERROR("ERROR")
}

data class CouncilStatement(
    val id: String,
    val round: Int,
    val agentName: String,
    val category: String,
    val stance: String,
    val content: String,
    val modelUsed: String,
    val fallbackUsed: Boolean,
    val timestampMs: Long
)

data class QueenVerdict(
    val consensusSummary: String,
    val confidencePercent: Int,
    val keyAgreements: List<String>,
    val unresolvedTradeoffs: List<String>,
    val actionPlan: List<String>,
    val modelUsed: String
)

data class CouncilSessionState(
    val query: String = "",
    val phase: DeliberationPhase = DeliberationPhase.IDLE,
    val participatingAgents: List<String> = emptyList(),
    val statements: List<CouncilStatement> = emptyList(),
    val activeSpeaker: String = "",
    val verdict: QueenVerdict? = null,
    val errorMessage: String? = null
)

/**
 * Multi-Agent Council Deliberation Room.
 * Coordinates genuine multi-round debate across specialized ATLAS agents
 * (Round 1 opening positions -> Round 2 cross-critique -> Round 3 QUEEN synthesis)
 * using Firebase AI Logic with split-timeout failover.
 */
class CouncilDeliberationEngine(
    private val turnRunner: (suspend (systemPrompt: String, userPrompt: String, modelHint: String) -> Pair<String, Boolean>)? = null,
    private val verdictRunner: (suspend (debateTranscript: String, query: String) -> QueenVerdict)? = null
) {
    private val _state = MutableStateFlow(CouncilSessionState())
    val state: StateFlow<CouncilSessionState> = _state.asStateFlow()

    private val verdictSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "consensusSummary" to Schema.string("Clear synthesized recommendation from QUEEN AI"),
                "confidencePercent" to Schema.integer("Confidence score from 0 to 100"),
                "keyAgreements" to Schema.array(Schema.string(), "Points the council agreed upon"),
                "unresolvedTradeoffs" to Schema.array(Schema.string(), "Remaining risks or dissenting trade-offs"),
                "actionPlan" to Schema.array(Schema.string(), "Ordered concrete next steps")
            )
        )
    }

    private fun buildModel(modelName: String, systemText: String, schema: Schema? = null): GenerativeModel {
        val level = if (modelName == DefaultCatalog.MODEL_GEMINI_FLASH_LITE) ThinkingLevel.MINIMAL else ThinkingLevel.LOW
        return Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content { text(systemText) },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = level }
                if (schema != null) {
                    responseMimeType = "application/json"
                    responseSchema = schema
                    maxOutputTokens = 4096
                }
            }
        )
    }

    private fun isTransient(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || Regex("\\b(?:400|401|403)\\b").containsMatchIn(msg)) return false
            return Regex("\\b(?:429|503|504)\\b").containsMatchIn(msg) ||
                listOf("unavailable", "overloaded", "quota", "rate limit", "resource exhausted").any { it in msg }
        }
        return false
    }

    private suspend fun runLiveAgentTurn(
        systemPrompt: String,
        userPrompt: String,
        preferredModel: String
    ): Pair<String, Boolean> {
        val primary = preferredModel.takeIf {
            it == DefaultCatalog.MODEL_GEMINI_HYDROGEN ||
                it == DefaultCatalog.MODEL_GEMINI_FLASH_LITE ||
                it == DefaultCatalog.MODEL_GEMINI_FLASH
        } ?: DefaultCatalog.MODEL_GEMINI_HYDROGEN
        val fallback = if (primary == DefaultCatalog.MODEL_GEMINI_FLASH_LITE) {
            DefaultCatalog.MODEL_GEMINI_HYDROGEN
        } else DefaultCatalog.MODEL_GEMINI_FLASH_LITE

        suspend fun streamOnce(modelName: String, timeoutMs: Long): String {
            val model = buildModel(modelName, systemPrompt)
            return withTimeout(timeoutMs) {
                val sb = StringBuilder()
                model.generateContentStream(userPrompt).collect { chunk ->
                    chunk.text?.let { sb.append(it) }
                }
                sb.toString().trim()
            }
        }

        return try {
            val text = streamOnce(primary, TURN_PRIMARY_TIMEOUT_MS)
            if (text.isBlank()) throw IllegalStateException("Empty response from $primary")
            text to false
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Council turn timed out on $primary; falling back to $fallback", e)
            streamOnce(fallback, TURN_FALLBACK_TIMEOUT_MS) to true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransient(e)) throw e
            Log.w(TAG, "Council turn transient error on $primary; falling back to $fallback", e)
            streamOnce(fallback, TURN_FALLBACK_TIMEOUT_MS) to true
        }
    }

    private suspend fun runLiveVerdict(transcript: String, query: String): QueenVerdict {
        val sys = "You are QUEEN AI presiding over the ATLAS CORE Multi-Agent Council. Synthesize the debate into balanced, practical JSON consensus without inventing facts."
        val prompt = "Original Query:\n$query\n\nCouncil Debate Transcript:\n$transcript\n\nSynthesize final verdict JSON."

        suspend fun streamJson(modelName: String, timeoutMs: Long): String {
            val model = buildModel(modelName, sys, verdictSchema)
            return withTimeout(timeoutMs) {
                val sb = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    chunk.text?.let { sb.append(it) }
                }
                sb.toString().trim()
            }
        }

        var usedModel = DefaultCatalog.MODEL_GEMINI_HYDROGEN
        val raw = try {
            streamJson(DefaultCatalog.MODEL_GEMINI_HYDROGEN, TURN_PRIMARY_TIMEOUT_MS)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            usedModel = DefaultCatalog.MODEL_GEMINI_FLASH_LITE
            streamJson(DefaultCatalog.MODEL_GEMINI_FLASH_LITE, TURN_FALLBACK_TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransient(e)) throw e
            usedModel = DefaultCatalog.MODEL_GEMINI_FLASH_LITE
            streamJson(DefaultCatalog.MODEL_GEMINI_FLASH_LITE, TURN_FALLBACK_TIMEOUT_MS)
        }

        if (raw.isBlank()) throw IllegalStateException("QUEEN verdict returned empty JSON.")
        return parseVerdictJson(raw, usedModel)
    }

    suspend fun deliberate(
        query: String,
        selectedAgents: List<AgentDefinition>,
        includeCrossCritique: Boolean = true
    ): CouncilSessionState {
        val cleanQuery = query.trim()
        require(cleanQuery.isNotBlank()) { "Enter a complex question or decision for the Council." }
        val agents = selectedAgents.take(5)
        require(agents.size >= 2) { "Select at least 2 specialist agents to deliberate." }

        val collected = mutableListOf<CouncilStatement>()
        _state.value = CouncilSessionState(
            query = cleanQuery,
            phase = DeliberationPhase.ROUND_1_OPENING,
            participatingAgents = agents.map { it.name },
            statements = emptyList(),
            activeSpeaker = agents.first().name
        )

        return try {
            // Round 1: Independent opening positions
            for ((idx, agent) in agents.withIndex()) {
                currentCoroutineContext().ensureActive()
                _state.value = _state.value.copy(
                    phase = DeliberationPhase.ROUND_1_OPENING,
                    activeSpeaker = agent.name
                )
                val sys = "${agent.systemPrompt}\nYou are participating in a Multi-Agent Council debate. Be concise (max 140 words): state your stance, 2 key arguments, and 1 main risk."
                val prompt = "Council Question: $cleanQuery\nProvide your independent specialist perspective."
                val (text, fallback) = if (turnRunner != null) {
                    turnRunner.invoke(sys, prompt, agent.preferredModel)
                } else {
                    runLiveAgentTurn(sys, prompt, agent.preferredModel)
                }
                val stmt = CouncilStatement(
                    id = "r1_${idx}_${System.currentTimeMillis()}",
                    round = 1,
                    agentName = agent.name,
                    category = agent.category,
                    stance = "POSITION",
                    content = text,
                    modelUsed = if (fallback) DefaultCatalog.MODEL_GEMINI_FLASH_LITE else agent.preferredModel,
                    fallbackUsed = fallback,
                    timestampMs = System.currentTimeMillis()
                )
                collected.add(stmt)
                _state.value = _state.value.copy(statements = collected.toList())
            }

            // Round 2: Cross-critique & rebuttal
            if (includeCrossCritique) {
                val r1Digest = collected.joinToString("\n\n") { "[${it.agentName}]: ${it.content}" }
                for ((idx, agent) in agents.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    _state.value = _state.value.copy(
                        phase = DeliberationPhase.ROUND_2_CRITIQUE,
                        activeSpeaker = agent.name
                    )
                    val sys = "${agent.systemPrompt}\nYou are in Round 2 (peer critique) of the Council debate. Be concise (max 110 words): challenge weak assumptions in peer statements, highlight trade-offs, and refine your recommendation."
                    val prompt = "Question: $cleanQuery\n\nRound 1 Statements:\n$r1Digest\n\nCritique peer points from the ${agent.name} lens."
                    val (text, fallback) = if (turnRunner != null) {
                        turnRunner.invoke(sys, prompt, DefaultCatalog.MODEL_GEMINI_FLASH_LITE)
                    } else {
                        runLiveAgentTurn(sys, prompt, DefaultCatalog.MODEL_GEMINI_FLASH_LITE)
                    }
                    val stmt = CouncilStatement(
                        id = "r2_${idx}_${System.currentTimeMillis()}",
                        round = 2,
                        agentName = agent.name,
                        category = agent.category,
                        stance = "CRITIQUE",
                        content = text,
                        modelUsed = DefaultCatalog.MODEL_GEMINI_FLASH_LITE,
                        fallbackUsed = fallback,
                        timestampMs = System.currentTimeMillis()
                    )
                    collected.add(stmt)
                    _state.value = _state.value.copy(statements = collected.toList())
                }
            }

            // Round 3: QUEEN Synthesis Verdict
            currentCoroutineContext().ensureActive()
            _state.value = _state.value.copy(
                phase = DeliberationPhase.ROUND_3_SYNTHESIS,
                activeSpeaker = "QUEEN AI"
            )
            val fullTranscript = collected.joinToString("\n\n") {
                "Round ${it.round} • ${it.agentName} (${it.stance}):\n${it.content}"
            }
            val verdict = if (verdictRunner != null) {
                verdictRunner.invoke(fullTranscript, cleanQuery)
            } else {
                runLiveVerdict(fullTranscript, cleanQuery)
            }

            _state.value = _state.value.copy(
                phase = DeliberationPhase.COMPLETED,
                activeSpeaker = "",
                verdict = verdict,
                errorMessage = null
            )
            _state.value
        } catch (e: CancellationException) {
            _state.value = _state.value.copy(phase = DeliberationPhase.IDLE, activeSpeaker = "")
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Council deliberation failed", e)
            val msg = e.localizedMessage ?: "Council deliberation failed."
            _state.value = _state.value.copy(
                phase = DeliberationPhase.ERROR,
                activeSpeaker = "",
                errorMessage = msg
            )
            _state.value
        }
    }

    fun reset() {
        _state.value = CouncilSessionState()
    }

    fun exportTranscriptMarkdown(): String {
        val s = _state.value
        return buildString {
            appendLine("# ATLAS CORE Council Deliberation")
            appendLine("**Query:** ${s.query}")
            appendLine("**Agents:** ${s.participatingAgents.joinToString(", ")}")
            appendLine()
            s.statements.forEach { st ->
                appendLine("### Round ${st.round} — ${st.agentName} (${st.stance})")
                appendLine(st.content)
                appendLine()
            }
            s.verdict?.let { v ->
                appendLine("## QUEEN Final Verdict (Confidence ${v.confidencePercent}%)")
                appendLine(v.consensusSummary)
                if (v.keyAgreements.isNotEmpty()) {
                    appendLine("\n**Agreements:**")
                    v.keyAgreements.forEach { appendLine("- $it") }
                }
                if (v.unresolvedTradeoffs.isNotEmpty()) {
                    appendLine("\n**Trade-offs / Dissent:**")
                    v.unresolvedTradeoffs.forEach { appendLine("- $it") }
                }
                if (v.actionPlan.isNotEmpty()) {
                    appendLine("\n**Action Plan:**")
                    v.actionPlan.forEachIndexed { idx, step -> appendLine("${idx + 1}. $step") }
                }
            }
        }
    }

    companion object {
        fun parseVerdictJson(rawJson: String, modelUsed: String): QueenVerdict {
            val obj = JSONObject(rawJson)
            fun listOf(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            return QueenVerdict(
                consensusSummary = obj.optString("consensusSummary", "Consensus generated."),
                confidencePercent = obj.optInt("confidencePercent", 75).coerceIn(0, 100),
                keyAgreements = listOf("keyAgreements"),
                unresolvedTradeoffs = listOf("unresolvedTradeoffs"),
                actionPlan = listOf("actionPlan"),
                modelUsed = modelUsed
            )
        }
    }
}
